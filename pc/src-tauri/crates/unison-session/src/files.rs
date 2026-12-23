//! Fichiers des titres téléchargés, nommés d'après leur identifiant.
use std::path::{Path, PathBuf};

/// JioSaavn, source intégrée des versions d'avant : ses titres restent dans les bibliothèques.
const SAAVN: &str = "saavn";

/// Vrai si le titre peut être enregistré : pas un fichier déjà sur le disque, ni celui d'une source ajoutée, dont on ne
/// sait pas télécharger l'adresse. Un ancien titre JioSaavn s'enregistre depuis YouTube Music.
pub fn downloadable(id: &str) -> bool {
    !id.is_empty() && !unison_library::local::is_local(id) && unison_net::addon::split_id(id).is_none_or(|(source, _)| source == SAAVN)
}

/// Où écrire le fichier `ext` du titre `id`. Windows refuse « : » dans un nom : les identifiants des autres sources
/// (« src:saavn::… ») sont encodés, ceux de YouTube restent tels quels.
pub fn new_path(dir: &Path, id: &str, ext: &str) -> PathBuf {
    let name: String = id
        .bytes()
        .map(|b| if b.is_ascii_alphanumeric() || matches!(b, b'-' | b'_') { char::from(b).to_string() } else { format!("%{b:02X}") })
        .collect();
    dir.join(format!("{name}.{ext}"))
}

/// Le fichier du titre `id`, sous le nom d'avant s'il a été enregistré par une version plus ancienne.
pub fn path(dir: &Path, id: &str, ext: &str) -> PathBuf {
    old_path(dir, id, ext).filter(|p| p.exists()).unwrap_or_else(|| new_path(dir, id, ext))
}

pub fn remove(dir: &Path, id: &str, ext: &str) {
    for p in old_path(dir, id, ext).into_iter().chain([new_path(dir, id, ext)]) {
        let _ = std::fs::remove_file(p);
    }
}

fn old_path(dir: &Path, id: &str, ext: &str) -> Option<PathBuf> {
    (!id.contains(['/', '\\'])).then(|| dir.join(format!("{id}.{ext}")))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn names_are_valid_everywhere_and_old_files_are_still_found() {
        let dir = std::env::temp_dir().join(format!("unison-files-{}", std::process::id()));
        std::fs::create_dir_all(&dir).unwrap();
        assert_eq!(path(&dir, "dQw4w9_-gXc", "m4a"), dir.join("dQw4w9_-gXc.m4a"));
        let id = "src:saavn::a/b";
        assert_eq!(path(&dir, id, "m4a"), dir.join("src%3Asaavn%3A%3Aa%2Fb.m4a"));
        #[cfg(not(windows))]
        {
            let old = dir.join("src:saavn::ab.m4a");
            std::fs::write(&old, "x").unwrap();
            assert_eq!(path(&dir, "src:saavn::ab", "m4a"), old);
            remove(&dir, "src:saavn::ab", "m4a");
            assert!(!old.exists());
        }
        let _ = std::fs::remove_dir_all(&dir);
    }

    #[test]
    fn only_youtube_and_saavn_tracks_can_be_saved() {
        assert!(downloadable("dQw4w9WgXcQ") && downloadable("src:saavn::x"));
        assert!(!downloadable("src:perso::x") && !downloadable("local:x") && !downloadable(""));
    }
}
