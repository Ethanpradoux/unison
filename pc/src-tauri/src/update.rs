//! Commandes de mise à jour. L'AppImage se remplace elle-même, sous Windows l'installateur de la nouvelle version
//! s'exécute puis relance Unison, et un paquet deb ou rpm est installé par apt / dnf après une demande de mot de passe
//! (pkexec). Les autres installations (Arch…) renvoient vers la page de la release.
use serde::Serialize;
use tokio::sync::Mutex;
use tauri::{AppHandle, Emitter};
use unison_net::update::{self, Method};

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Available {
    pub version: String,
    pub notes: String,
    pub page: String,
    /// Peut s'installer depuis l'application.
    pub installable: bool,
}

/// Fichier AppImage en cours d'exécution, si c'est ainsi qu'Unison a été lancé.
#[cfg(not(windows))]
fn appimage() -> Option<std::path::PathBuf> {
    let var = |name| std::env::var_os(name).map(std::path::PathBuf::from);
    own_appimage(var("APPIMAGE")?, &var("APPDIR")?, &std::env::current_exe().ok()?).filter(|p| p.is_file())
}

/// `image`, si `exe` est bien dans son dossier monté : ces variables passent aussi aux programmes lancés par une autre
/// AppImage, dont le fichier serait alors remplacé par Unison.
#[cfg(not(windows))]
fn own_appimage(image: std::path::PathBuf, mounted: &std::path::Path, exe: &std::path::Path) -> Option<std::path::PathBuf> {
    let real = |p: &std::path::Path| p.canonicalize().unwrap_or_else(|_| p.into());
    real(exe).starts_with(real(mounted)).then_some(image)
}

/// Vrai si `cmd args` réussit (sortie ignorée).
#[cfg(not(windows))]
fn succeeds(cmd: &str, args: &[&std::ffi::OsStr]) -> bool {
    std::process::Command::new(cmd).args(args).stdout(std::process::Stdio::null()).stderr(std::process::Stdio::null()).status().map(|s| s.success()).unwrap_or(false)
}

fn method() -> Option<Method> {
    #[cfg(windows)]
    return std::env::current_exe().ok().and_then(|e| Some(e.parent()?.join("uninstall.exe").is_file())).unwrap_or(false).then_some(Method::Windows);
    #[cfg(not(windows))]
    {
        if appimage().is_some() {
            return Some(Method::AppImage);
        }
        // Un paquet : le système sait à quel paquet appartient l'exécutable, et pkexec peut demander le mot de passe.
        let exe = std::env::current_exe().ok()?.canonicalize().ok()?;
        let exe = exe.as_os_str();
        if !exe.to_string_lossy().starts_with("/usr/") {
            return None;
        }
        if succeeds("dpkg", &["-S".as_ref(), exe]) {
            Some(Method::Deb)
        } else if succeeds("rpm", &["-qf".as_ref(), exe]) {
            Some(Method::Rpm)
        } else {
            None
        }
    }
}

/// Dossier neuf, à nous seuls, où télécharger le paquet. Il ne doit pas exister avant : sous Linux le paquet est
/// ensuite installé en root, et un dossier de /tmp créé à l'avance par un autre compte lui permettrait de remplacer
/// le fichier entre la vérification de l'empreinte et l'installation.
fn private_dir() -> std::io::Result<std::path::PathBuf> {
    let mut builder = std::fs::DirBuilder::new();
    #[cfg(unix)]
    std::os::unix::fs::DirBuilderExt::mode(&mut builder, 0o700);
    let stamp = std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map(|d| d.as_nanos()).unwrap_or(0);
    let mut last = None;
    for attempt in 0..16u32 {
        let dir = std::env::temp_dir().join(format!("unison-update-{}-{stamp:x}-{attempt}", std::process::id()));
        // create (et non create_dir_all) échoue si le dossier existe déjà : on essaie alors un autre nom.
        match builder.create(&dir) {
            Ok(()) => return Ok(dir),
            Err(e) if e.kind() == std::io::ErrorKind::AlreadyExists => last = Some(e),
            Err(e) => return Err(e),
        }
    }
    Err(last.unwrap_or_else(|| std::io::Error::other("aucun nom libre")))
}

#[cfg(not(windows))]
fn manager(method: Method) -> Option<&'static [&'static str]> {
    let available = |name: &str| succeeds("which", &[name.as_ref()]);
    if !available("pkexec") {
        return None;
    }
    match method {
        Method::Deb if available("apt-get") => Some(&["apt-get", "install", "-y"]),
        Method::Rpm if available("dnf") => Some(&["dnf", "install", "-y"]),
        Method::Rpm if available("zypper") => Some(&["zypper", "--non-interactive", "install", "--allow-unsigned-rpm"]),
        _ => None,
    }
}

fn installable(method: Method) -> bool {
    match method {
        #[cfg(not(windows))]
        Method::Deb | Method::Rpm => manager(method).is_some(),
        _ => true,
    }
}

/// Version plus récente que celle-ci, ou `None` si Unison est à jour.
#[tauri::command]
pub async fn check_update(app: AppHandle) -> Result<Option<Available>, String> {
    let current = app.package_info().version.to_string();
    let method = method();
    Ok(update::latest(method.unwrap_or_default()).await?.filter(|r| update::is_newer(&r.version, &current)).map(|r| Available {
        installable: method.is_some_and(installable),
        version: r.version,
        notes: r.notes,
        page: r.page,
    }))
}

static INSTALLING: Mutex<()> = Mutex::const_new(());

/// Télécharge la dernière version, remplace l'AppImage (ou lance l'installateur Windows) et relance Unison.
#[tauri::command]
pub async fn install_update(app: AppHandle) -> Result<(), String> {
    let _guard = INSTALLING.try_lock().map_err(|_| "Mise à jour déjà en cours")?;
    let method = method().ok_or("Cette installation ne peut pas se mettre à jour toute seule")?;
    #[cfg(not(windows))]
    let command = match method {
        Method::Deb | Method::Rpm => manager(method).ok_or("Gestionnaire de paquets introuvable")?,
        _ => &[] as &[&str],
    };
    let current = app.package_info().version.to_string();
    let release = update::latest(method).await?.filter(|r| update::is_newer(&r.version, &current)).ok_or("Unison est déjà à jour")?;
    let asset = release.installer(method).ok_or("Cette version n'a pas de paquet pour cet ordinateur")?;
    let target = match method {
        #[cfg(not(windows))]
        Method::AppImage => appimage().ok_or("Cette installation ne peut pas se mettre à jour toute seule")?,
        _ => {
            let dir = private_dir().map_err(|e| format!("Écriture impossible : {e}"))?;
            let name = asset.url.rsplit('/').next().unwrap_or("unison-update");
            dir.join(name)
        }
    };
    let events = app.clone();
    let download = update::replace_with(asset, &target, move |p| {
        let _ = events.emit("update-progress", p);
    })
    .await;
    if let Err(error) = download {
        if method != Method::AppImage {
            if let Some(dir) = target.parent() {
                let _ = std::fs::remove_dir(dir);
            }
        }
        return Err(error);
    }
    match method {
        #[cfg(windows)]
        Method::Windows => {
            // Mode passif (/P : une barre de progression, aucune question), mise à jour de l'installation existante
            // (/UPDATE), puis l'installateur relance Unison (/R). Unison se ferme tout de suite pour que ses fichiers
            // puissent être remplacés.
            std::process::Command::new(&target).args(["/P", "/R", "/UPDATE"]).spawn().map_err(|e| format!("Installateur impossible à lancer : {e}"))?;
            app.exit(0);
            Ok(())
        }
        #[cfg(not(windows))]
        Method::Deb | Method::Rpm => {
            // pkexec ouvre la fenêtre d'authentification du système ; le paquet remplace l'ancienne version, puis on relance.
            let status = tokio::process::Command::new("pkexec").args(command).arg(&target).status().await;
            let _ = std::fs::remove_dir_all(target.parent().unwrap_or(&target));
            match status {
                Ok(s) if s.code() == Some(126) || s.code() == Some(127) => Err("Installation annulée".into()),
                Ok(s) if s.success() => app.restart(),
                Ok(s) => Err(format!("L'installation a échoué ({s})")),
                Err(e) => Err(format!("pkexec impossible à lancer : {e}")),
            }
        }
        #[cfg(not(windows))]
        _ => app.restart(),
        #[cfg(windows)]
        _ => Ok(()),
    }
}

#[cfg(all(test, not(windows)))]
mod tests {
    use super::own_appimage;

    #[test]
    fn an_inherited_appimage_is_not_ours() {
        let own = |exe: &str| own_appimage("/home/u/App.AppImage".into(), "/tmp/.mount_App".as_ref(), exe.as_ref());
        assert!(own("/tmp/.mount_App/usr/bin/unison").is_some());
        assert!(own("/usr/bin/unison").is_none());
        assert!(own("/tmp/.mount_Apple/usr/bin/unison").is_none());
    }
}
