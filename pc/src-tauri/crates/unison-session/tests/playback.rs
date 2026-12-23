//! Lecture réelle de fichiers locaux, dont l'ouverture peut être retardée ou échouer à la demande.
use std::path::{Path, PathBuf};
use std::sync::Arc;
use std::time::{Duration, Instant};
use unison_audio::Sink;
use unison_core::model::*;
use unison_core::protocol::Cmd;
use unison_library::Library;
use unison_session::{Config, Controller};

/// WAV mono 16 bits silencieux. Les « téléchargements » sont lus d'après leur contenu, pas leur extension.
fn wav(path: &Path, secs: u32) {
    let rate = 8_000u32;
    let len = rate * secs * 2;
    let mut b = Vec::new();
    b.extend_from_slice(b"RIFF");
    b.extend_from_slice(&(36 + len).to_le_bytes());
    b.extend_from_slice(b"WAVEfmt ");
    b.extend_from_slice(&16u32.to_le_bytes());
    b.extend_from_slice(&1u16.to_le_bytes());
    b.extend_from_slice(&1u16.to_le_bytes());
    b.extend_from_slice(&rate.to_le_bytes());
    b.extend_from_slice(&(rate * 2).to_le_bytes());
    b.extend_from_slice(&2u16.to_le_bytes());
    b.extend_from_slice(&16u16.to_le_bytes());
    b.extend_from_slice(b"data");
    b.extend_from_slice(&len.to_le_bytes());
    b.resize(b.len() + len as usize, 0);
    std::fs::write(path, b).unwrap();
}

struct Dir(PathBuf);
impl Drop for Dir {
    fn drop(&mut self) {
        let _ = std::fs::remove_dir_all(&self.0);
    }
}

/// Titres du dossier de test : l'ouverture de « local:… » attend que le fichier `go` existe.
fn start(rt: &tokio::runtime::Runtime, name: &str) -> (Controller, Dir) {
    let dir = Dir(std::env::temp_dir().join(format!("unison-playback-{name}-{}", std::process::id())));
    std::fs::create_dir_all(&dir.0).unwrap();
    let me = Member { id: "me".into(), name: "Moi".into(), color: 1, is_host: true };
    let c = Controller::start(
        Config { sources: Arc::new(|_| None), me, yt_dlp: "false".into(), downloads_dir: Some(dir.0.clone()), sink: Sink::Discard { rate: 48_000 } },
        Arc::new(Library::in_memory().unwrap()),
        Arc::new(|_| {}),
        rt.handle().clone(),
    )
    .unwrap();
    let base = dir.0.clone();
    c.set_local_files(Arc::new(move |id, _| {
        while !base.join("go").exists() {
            std::thread::sleep(Duration::from_millis(10));
        }
        Some(base.join(format!("{}.wav", id.strip_prefix("local:")?)))
    }));
    c.dispatch(Cmd::Autoplay { on: false });
    (c, dir)
}

fn t(id: &str, secs: i64) -> Track {
    Track { id: id.into(), title: id.into(), artist: "x".into(), duration_ms: secs * 1_000, ..Default::default() }
}

fn wait(f: impl Fn() -> bool, secs: u64) -> bool {
    let end = Instant::now() + Duration::from_secs(secs);
    while Instant::now() < end {
        if f() {
            return true;
        }
        std::thread::sleep(Duration::from_millis(20));
    }
    false
}

fn position(c: &Controller) -> i64 {
    c.current_position().map_or(-1, |p| p.1)
}

/// Un saut demandé pendant le chargement est gardé ; une pause pendant le chargement ne déplace rien.
#[test]
fn seek_while_loading_is_kept() {
    let rt = tokio::runtime::Runtime::new().unwrap();
    let (c, d) = start(&rt, "seek");
    wav(&d.0.join("a.wav"), 60);
    c.dispatch(Cmd::PlayAll { tracks: vec![t("local:a", 60)], index: 0, shuffle: false });
    c.dispatch(Cmd::Seek { position_ms: 30_000 });
    std::thread::sleep(Duration::from_millis(400));
    c.dispatch(Cmd::Pause);
    std::fs::write(d.0.join("go"), "").unwrap();
    assert!(wait(|| position(&c) >= 0, 5), "titre jamais chargé");
    let p = position(&c);
    assert!((29_900..30_200).contains(&p), "position {p}");
}

/// Un titre passé tout de suite n'est pas une écoute ; un titre écouté compte une fois, au bon endroit.
#[test]
fn only_heard_tracks_are_counted() {
    let rt = tokio::runtime::Runtime::new().unwrap();
    let (c, d) = start(&rt, "listen");
    std::fs::write(d.0.join("go"), "").unwrap();
    for id in ["a", "b"] {
        wav(&d.0.join(format!("{id}.wav")), 60);
    }
    // Durée annoncée courte : la moitié suffit pour le Wrapped.
    c.dispatch(Cmd::PlayAll { tracks: vec![t("local:a", 60), t("local:b", 6)], index: 0, shuffle: false });
    assert!(wait(|| position(&c) > 300, 5));
    // Un saut n'est pas de la musique entendue.
    c.dispatch(Cmd::Seek { position_ms: 40_000 });
    assert!(wait(|| position(&c) > 40_300, 5));
    c.dispatch(Cmd::Skip);
    assert!(wait(|| !c.lib.history(10).unwrap().is_empty(), 10), "titre écouté absent");
    let ids: Vec<String> = c.lib.history(10).unwrap().into_iter().map(|h| h.track.id).collect();
    assert_eq!(ids, ["local:b"]);
    assert!(c.lib.play_events().unwrap().is_empty(), "compté trop tôt dans le Wrapped");
    assert!(wait(|| !c.lib.play_events().unwrap().is_empty(), 10), "absent du Wrapped");
    std::thread::sleep(Duration::from_millis(300));
    assert_eq!(c.lib.play_events().unwrap().len(), 1);
    assert_eq!(c.lib.history(10).unwrap()[0].plays, 1);
}
