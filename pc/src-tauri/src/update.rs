//! Commandes de mise à jour. L'AppImage se remplace elle-même, sous Windows l'installateur de la nouvelle version
//! s'exécute puis relance Unison, et un paquet deb ou rpm est installé par apt / dnf après une demande de mot de passe
//! (pkexec). Les autres installations (Arch…) renvoient vers la page de la release.
use serde::Serialize;
use std::sync::atomic::{AtomicBool, Ordering};
use tauri::{AppHandle, Emitter};
use unison_net::update;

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
    std::env::var_os("APPIMAGE").map(std::path::PathBuf::from).filter(|p| p.is_file())
}

/// Comment cette installation se met à jour.
#[derive(Clone, Copy, PartialEq)]
#[cfg_attr(not(windows), allow(dead_code))]
enum Method {
    /// L'AppImage se remplace elle-même.
    AppImage,
    /// Installateur Windows, pour une installation faite par l'installateur (qui laisse `uninstall.exe` à côté du
    /// programme ; une copie isolée de l'exécutable ne l'a pas).
    Windows,
    /// Paquet installé par apt.
    Deb,
    /// Paquet installé par dnf / zypper.
    Rpm,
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
        if !exe.to_string_lossy().starts_with("/usr/") || !succeeds("which", &["pkexec".as_ref()]) {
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

/// Fichier de la release qui met à jour cette installation.
fn asset_for(release: &update::Release, method: Method) -> Option<&update::Asset> {
    match method {
        Method::AppImage => release.appimage.as_ref(),
        Method::Windows => release.windows.as_ref(),
        Method::Deb => release.deb.as_ref(),
        Method::Rpm => release.rpm.as_ref(),
    }
}

/// Version plus récente que celle-ci, ou `None` si Unison est à jour.
#[tauri::command]
pub async fn check_update(app: AppHandle) -> Result<Option<Available>, String> {
    let current = app.package_info().version.to_string();
    let method = method();
    Ok(update::latest().await?.filter(|r| update::is_newer(&r.version, &current)).map(|r| Available {
        installable: method.is_some_and(|m| asset_for(&r, m).is_some()),
        version: r.version,
        notes: r.notes,
        page: r.page,
    }))
}

static INSTALLING: AtomicBool = AtomicBool::new(false);

/// Télécharge la dernière version, remplace l'AppImage (ou lance l'installateur Windows) et relance Unison.
#[tauri::command]
pub async fn install_update(app: AppHandle) -> Result<(), String> {
    if INSTALLING.swap(true, Ordering::SeqCst) {
        return Err("Mise à jour déjà en cours".into());
    }
    let result = async {
        let method = method().ok_or("Cette installation ne peut pas se mettre à jour toute seule")?;
        let current = app.package_info().version.to_string();
        let release = update::latest().await?.filter(|r| update::is_newer(&r.version, &current)).ok_or("Unison est déjà à jour")?;
        let asset = asset_for(&release, method).ok_or("Cette version n'a pas de paquet pour cet ordinateur")?;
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
        update::replace_with(asset, &target, move |p| {
            let _ = events.emit("update-progress", p);
        })
        .await?;
        Ok::<_, String>((method, target))
    }
    .await;
    INSTALLING.store(false, Ordering::SeqCst);
    let (method, target) = result?;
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
            let manager: &[&str] = if method == Method::Deb {
                &["apt-get", "install", "-y"]
            } else if succeeds("which", &["dnf".as_ref()]) {
                &["dnf", "install", "-y"]
            } else {
                &["zypper", "--non-interactive", "install", "--allow-unsigned-rpm"]
            };
            let status = tokio::process::Command::new("pkexec").args(manager).arg(&target).status().await;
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
