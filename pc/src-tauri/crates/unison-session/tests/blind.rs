use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};
use unison_audio::Sink;
use unison_core::model::*;
use unison_core::protocol::Cmd;
use unison_library::Library;
use unison_session::{Config, Controller, UiEvent};

/// WAV mono silencieux, rangé comme un téléchargement.
fn wav(path: &std::path::Path, secs: u32) {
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

fn track(id: &str) -> Track {
    Track { id: id.into(), title: format!("secret {id}"), artist: "mystère".into(), duration_ms: 30_000, ..Default::default() }
}

fn wait(f: impl Fn() -> bool) -> bool {
    let end = Instant::now() + Duration::from_secs(5);
    while Instant::now() < end {
        if f() {
            return true;
        }
        std::thread::sleep(Duration::from_millis(20));
    }
    false
}

#[test]
fn clip_is_hidden_not_recorded_and_queue_comes_back() {
    let dir = std::env::temp_dir().join(format!("unison-blind-{}", std::process::id()));
    std::fs::create_dir_all(&dir).unwrap();
    for id in ["a", "b", "x"] {
        wav(&dir.join(format!("{id}.m4a")), 30);
    }
    let rt = tokio::runtime::Runtime::new().unwrap();
    let shown: Arc<Mutex<Vec<String>>> = Default::default();
    let seen = shown.clone();
    let lib = Arc::new(Library::in_memory().unwrap());
    let c = Controller::start(
        Config { sources: Arc::new(|_| None), me: Member { id: "me".into(), name: "Moi".into(), color: 1, is_host: true }, yt_dlp: "false".into(), downloads_dir: Some(dir.clone()), sink: Sink::Discard { rate: 48_000 } },
        lib.clone(),
        Arc::new(move |e| {
            if let UiEvent::State { snapshot } = e {
                seen.lock().unwrap().extend(snapshot.anchor.item.map(|i| format!("{} {} {}", i.track.id, i.track.title, i.track.artist)));
            }
        }),
        rt.handle().clone(),
    )
    .unwrap();

    c.dispatch(Cmd::Autoplay { on: false });
    c.dispatch(Cmd::PlayAll { tracks: vec![track("a"), track("b")], index: 0, shuffle: false });
    assert!(wait(|| c.current_position().is_some_and(|p| p.1 > 200)));
    assert!(wait(|| lib.history(10).unwrap().len() == 1));
    shown.lock().unwrap().clear();

    assert!(c.blind_clip(track("x"), 0).is_err(), "extrait sans partie");
    assert!(!c.in_blind_test());
    c.blind_start().unwrap();
    // Other devices of the account (remote control, resume) must not see or drive the game.
    assert!(c.in_blind_test());
    let uid = c.blind_clip(track("x"), 10_000).unwrap();
    assert!(wait(|| c.current_position().is_some_and(|(u, ms)| u == uid && ms > 10_200)), "l'extrait ne démarre pas au bon endroit");

    // Les touches média ne peuvent pas sauter l'extrait, ni une reprise venue d'un autre appareil le remplacer.
    c.dispatch(Cmd::Skip);
    assert_eq!(c.snapshot().anchor.item.unwrap().uid, uid);
    c.play_at(track("b"), 0);
    assert_eq!(c.snapshot().anchor.item.unwrap().uid, uid);
    assert_eq!(c.snapshot_for_ui().anchor.item.unwrap().track.title, "Blind test");

    let during = shown.lock().unwrap().clone();
    assert!(!during.is_empty() && during.iter().all(|s| !s.contains("secret") && !s.contains("mystère") && !s.starts_with('x')), "titre visible : {during:?}");
    assert_eq!(lib.history(10).unwrap().len(), 1, "l'extrait est dans l'historique");

    c.blind_end();
    assert!(!c.in_blind_test());
    let s = c.snapshot();
    assert_eq!(s.anchor.item.unwrap().track.id, "a");
    assert!(!s.anchor.playing);
    assert!(s.anchor.position_ms > 0);
    assert_eq!(s.queue.len(), 1);
    // Et la lecture repart.
    c.dispatch(Cmd::Resume);
    assert!(wait(|| c.snapshot().anchor.playing && c.current_position().is_some()));
    let _ = std::fs::remove_dir_all(dir);
}

/// Un invité PC masque le titre et ne compte pas les extraits comme des écoutes.
#[test]
fn a_blind_test_from_an_android_host_stays_hidden() {
    let dir = std::env::temp_dir().join(format!("unison-blind-guest-{}", std::process::id()));
    std::fs::create_dir_all(&dir).unwrap();
    wav(&dir.join("x.m4a"), 30);
    let rt = tokio::runtime::Runtime::new().unwrap();
    let shown: Arc<Mutex<Vec<String>>> = Default::default();
    let seen = shown.clone();
    let lib = Arc::new(Library::in_memory().unwrap());
    let c = Controller::start(
        Config { sources: Arc::new(|_| None), me: Member { id: "me".into(), name: "Moi".into(), color: 1, is_host: false }, yt_dlp: "false".into(), downloads_dir: Some(dir.clone()), sink: Sink::Discard { rate: 48_000 } },
        lib.clone(),
        Arc::new(move |e| {
            if let UiEvent::State { snapshot } = e {
                seen.lock().unwrap().extend(snapshot.anchor.item.map(|i| format!("{} {} {}", i.track.id, i.track.title, i.track.artist)));
            }
        }),
        rt.handle().clone(),
    )
    .unwrap();

    // Ce que l'hôte Android envoie : le titre (pour le jouer) et la partie.
    let snap: SessionSnapshot = serde_json::from_value(serde_json::json!({
        "sessionId": "s", "hostName": "Téléphone", "version": 3,
        "anchor": { "item": { "uid": "r1", "track": { "id": "x", "title": "secret x", "artist": "mystère", "durationMs": 30000 }, "addedBy": "blind" },
                    "positionMs": 0, "hostTimeMs": 0, "playing": true },
        "blind": { "round": 0, "phase": "GUESS", "rounds": [] }
    }))
    .unwrap();
    assert!(snap.blind.is_some());
    c.adopt(snap);
    assert!(c.in_blind_test());
    assert_eq!(c.snapshot_for_ui().anchor.item.unwrap().track.artist, "Devine le titre");
    std::thread::sleep(Duration::from_secs(3));
    let during = shown.lock().unwrap().clone();
    assert!(!during.is_empty() && during.iter().all(|s| !s.contains("secret") && !s.contains("mystère")), "titre visible : {during:?}");
    assert!(lib.history(10).unwrap().is_empty(), "l'extrait est dans l'historique");
    let _ = std::fs::remove_dir_all(dir);
}

#[test]
fn shared_expert_and_impostor_across_desktop_clients() {
    use unison_core::blind::{Config as Rules, Phase, Round};
    let rt = tokio::runtime::Runtime::new().unwrap();
    let dir = std::env::temp_dir().join(format!("unison-shared-blind-{}",std::process::id()));
    std::fs::create_dir_all(&dir).unwrap();
    for id in ["a", "b", "x"] { wav(&dir.join(format!("{id}.m4a")),30); }
    let peer = |id:&str| Controller::start(
        Config { sources: Arc::new(|_| None), me: Member { id: id.into(), name:id.into(), color:1, is_host:true }, yt_dlp:"false".into(), downloads_dir:Some(dir.clone()), sink:Sink::Discard{rate:48_000} },
        Arc::new(Library::in_memory().unwrap()), Arc::new(|_| {}), rt.handle().clone(),
    ).unwrap();
    let host=peer("pc");
    let guest=peer("guest");
    host.dispatch(Cmd::Autoplay { on:false });
    host.dispatch(Cmd::PlayAll { tracks:vec![track("a"),track("b")],index:0,shuffle:false });
    let uri=rt.block_on(unison_session::host_start(&host)).unwrap().to_uri();
    rt.block_on(unison_session::join(&guest,&uri)).unwrap();
    let rounds=vec![Round{prompt:String::new(),track:track("x"),choices:vec!["a".into(),"b".into(),"c".into(),"secret x".into()],correct:3,offset_ms:5000}];
    let rules=Rules{expert:true,rounds:1,..Default::default()};
    assert!(guest.shared_blind_start(rules.clone(),rounds.clone()).is_err());
    host.shared_blind_start(rules,rounds).unwrap();
    assert!(wait(||guest.snapshot().blind.is_some()));
    let shown=guest.snapshot_for_ui().blind.unwrap();
    assert_eq!(shown.rounds[0].correct,-1);
    assert!(shown.rounds[0].track.title.is_empty());
    assert!(wait(||guest.snapshot().anchor.playing));
    let answer=|text:&str|Cmd::BlindAnswer{round:0,choice:-1,text:Some(text.into())};
    guest.dispatch(answer("secret X"));
    guest.dispatch(answer("wrong"));
    assert!(wait(||host.snapshot().blind.unwrap().guesses.len()==1));
    host.dispatch(answer("wrong"));
    assert!(wait(||guest.snapshot().blind.unwrap().phase==Phase::Reveal));
    let g=guest.snapshot().blind.unwrap();
    assert_eq!(g.scores, host.snapshot().blind.unwrap().scores);
    assert!(g.scores.iter().any(|s|s.member_id=="guest" && s.points>0));
    guest.shared_blind_end();
    assert!(guest.in_blind_test());
    host.shared_blind_end();
    assert!(wait(||guest.snapshot().blind.is_none()));
    let s=guest.snapshot();
    assert_eq!(s.anchor.item.unwrap().track.id,"a");
    assert!(!s.anchor.playing);
    assert_eq!(s.queue[0].track.id,"b");

    // Each peer receives its own clip over the session transport, including the host.
    let third = peer("third");
    rt.block_on(unison_session::join(&third, &uri)).unwrap();
    let rounds = ["x", "b"].map(|id| Round {
        track: track(id),
        choices: vec!["a".into(), "b".into(), "c".into(), "d".into()],
        ..Default::default()
    });
    host.shared_blind_start(Rules { impostor: true, rounds: 2, ..Default::default() }, rounds.into()).unwrap();
    assert!(wait(|| guest.in_blind_test() && third.in_blind_test()));
    let ids = [&host, &guest, &third].map(|c| c.snapshot().anchor.item.unwrap().track.id);
    assert_eq!(ids.iter().filter(|id| *id == "x").count(), 2);
    assert_eq!(ids.iter().filter(|id| *id == "b").count(), 1);
    for c in [&host, &guest, &third] {
        let q = c.snapshot_for_ui().blind.unwrap().rounds.remove(0);
        assert_eq!(q.correct, -1);
        assert_eq!(q.choices.len(), 3);
        assert!(!q.prompt.is_empty());
    }
    host.shared_blind_end();
    unison_session::leave(&third);
    unison_session::leave(&guest);
    unison_session::host_stop(&host);
    std::fs::remove_dir_all(dir).ok();
}
