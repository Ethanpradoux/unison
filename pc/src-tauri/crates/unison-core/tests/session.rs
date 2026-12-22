use unison_core::clock_sync::ClockSync;
use unison_core::model::*;
use unison_core::protocol::*;
use unison_core::session_logic::SessionLogic;
use unison_core::sync_policy::{decide, SyncAction};
use std::sync::atomic::{AtomicI64, Ordering};
use std::sync::Arc;

fn track(id: &str) -> Track {
    Track { id: id.into(), title: id.into(), artist: "a".into(), duration_ms: 200_000, ..Default::default() }
}

fn logic() -> SessionLogic {
    let n = Arc::new(AtomicI64::new(0));
    let c = n.clone();
    SessionLogic::new()
        .with_now(|| 1_000)
        .with_uid(move || format!("u{}", c.fetch_add(1, Ordering::SeqCst)))
        .with_shuffler(|mut v| {
            v.reverse();
            v
        })
        .with_random(|_| 0)
}

fn ids(q: &[QueueItem]) -> Vec<&str> {
    q.iter().map(|i| i.track.id.as_str()).collect()
}

#[test]
fn first_add_starts_playback_then_queues() {
    let l = logic();
    let s = l.apply(&SessionSnapshot::default(), &Cmd::AddMany { tracks: vec![track("a"), track("b"), track("c")], play_next: false, auto: false }, "me");
    assert_eq!(s.anchor.item.as_ref().unwrap().track.id, "a");
    assert_eq!(ids(&s.queue), ["b", "c"]);
    assert!(s.anchor.playing);
}

#[test]
fn skip_and_previous() {
    let l = logic();
    let s = l.apply(&SessionSnapshot::default(), &Cmd::PlayAll { tracks: vec![track("a"), track("b"), track("c")], index: 0, shuffle: false }, "me");
    let s = l.apply(&s, &Cmd::Skip, "me");
    assert_eq!(s.anchor.item.as_ref().unwrap().track.id, "b");
    assert_eq!(ids(&s.history), ["a"]);
    let s = l.apply(&s, &Cmd::Previous, "me");
    assert_eq!(s.anchor.item.as_ref().unwrap().track.id, "a");
    assert_eq!(ids(&s.queue), ["b", "c"]);
}

#[test]
fn shuffle_on_off_restores_order() {
    let l = logic();
    let s = l.apply(&SessionSnapshot::default(), &Cmd::PlayAll { tracks: vec![track("a"), track("b"), track("c"), track("d")], index: 0, shuffle: false }, "me");
    let s = l.apply(&s, &Cmd::Shuffle { on: true }, "me");
    assert_eq!(ids(&s.queue), ["d", "c", "b"]);
    let s = l.apply(&s, &Cmd::Shuffle { on: false }, "me");
    assert_eq!(ids(&s.queue), ["b", "c", "d"]);
    assert!(s.queue_order.is_empty());
}

#[test]
fn repeat_all_restarts_queue() {
    let l = logic();
    let mut s = l.apply(&SessionSnapshot::default(), &Cmd::PlayAll { tracks: vec![track("a"), track("b")], index: 0, shuffle: false }, "me");
    s = l.apply(&s, &Cmd::Repeat { mode: RepeatMode::All }, "me");
    s = l.advance(&s, false);
    s = l.advance(&s, false);
    assert_eq!(s.anchor.item.as_ref().unwrap().track.id, "a");
    assert_eq!(ids(&s.queue), ["b"]);
}

fn end(l: &SessionLogic, s: &SessionSnapshot) -> SessionSnapshot {
    l.ended(s, &s.anchor.item.as_ref().unwrap().uid)
}

fn now_playing(s: &SessionSnapshot) -> &str {
    s.anchor.item.as_ref().map(|i| i.track.id.as_str()).unwrap_or("")
}

#[test]
fn repeat_all_replays_the_whole_long_playlist() {
    // Plus de titres que l'historique n'en garde (50) : le tour suivant repart quand même du premier.
    let l = logic();
    let tracks: Vec<Track> = (0..120).map(|i| track(&format!("t{i}"))).collect();
    let mut s = l.apply(&SessionSnapshot::default(), &Cmd::PlayAll { tracks, index: 0, shuffle: false }, "me");
    s = l.apply(&s, &Cmd::Repeat { mode: RepeatMode::All }, "me");
    for _ in 0..119 {
        s = end(&l, &s);
    }
    assert_eq!(now_playing(&s), "t119");
    s = end(&l, &s);
    assert_eq!(now_playing(&s), "t0");
    let rest: Vec<String> = (1..120).map(|i| format!("t{i}")).collect();
    assert_eq!(ids(&s.queue), rest);
}

#[test]
fn repeat_all_leaves_out_what_played_before_the_playlist() {
    let l = logic();
    let mut s = l.apply(&SessionSnapshot::default(), &Cmd::Add { track: track("x"), play_next: false }, "me");
    s = l.apply(&s, &Cmd::PlayAll { tracks: vec![track("a"), track("b")], index: 0, shuffle: false }, "me");
    s = l.apply(&s, &Cmd::Repeat { mode: RepeatMode::All }, "me");
    s = l.apply(&s, &Cmd::Skip, "me");
    assert_eq!(ids(&s.history), ["x", "a"]);
    s = end(&l, &s);
    assert_eq!(now_playing(&s), "a");
    assert_eq!(ids(&s.queue), ["b"]);
}

#[test]
fn repeat_all_keeps_the_tracks_before_the_one_touched() {
    let l = logic();
    let tracks = vec![track("a"), track("b"), track("c"), track("d")];
    let mut s = l.apply(&SessionSnapshot::default(), &Cmd::PlayAll { tracks, index: 2, shuffle: false }, "me");
    s = l.apply(&s, &Cmd::Repeat { mode: RepeatMode::All }, "me");
    s = l.apply(&s, &Cmd::Skip, "me");
    assert_eq!(now_playing(&s), "d");
    assert_eq!(unison_core::gapless::upcoming(&s).unwrap().track.id, "a");
    s = end(&l, &s);
    assert_eq!(now_playing(&s), "a");
    assert_eq!(ids(&s.queue), ["b", "c", "d"]);
}

#[test]
fn previous_takes_the_track_back_out_of_the_round() {
    let l = logic();
    let mut s = l.apply(&SessionSnapshot::default(), &Cmd::PlayAll { tracks: vec![track("a"), track("b"), track("c")], index: 0, shuffle: false }, "me");
    s = l.apply(&s, &Cmd::Repeat { mode: RepeatMode::All }, "me");
    s = l.apply(&s, &Cmd::Skip, "me");
    s = l.apply(&s, &Cmd::Previous, "me");
    assert_eq!(now_playing(&s), "a");
    assert!(s.round.is_empty());
    s = l.apply(&s, &Cmd::Skip, "me");
    s = l.apply(&s, &Cmd::Skip, "me");
    s = end(&l, &s);
    assert_eq!(now_playing(&s), "a");
    assert_eq!(ids(&s.queue), ["b", "c"]);
}

#[test]
fn a_finished_queue_starts_a_new_round() {
    let l = logic();
    let mut s = l.apply(&SessionSnapshot::default(), &Cmd::PlayAll { tracks: vec![track("a"), track("b")], index: 0, shuffle: false }, "me");
    s = l.apply(&s, &Cmd::Skip, "me");
    s = end(&l, &s);
    assert!(s.anchor.item.is_none());
    assert!(s.round.is_empty());
    s = l.apply(&s, &Cmd::Add { track: track("c"), play_next: false }, "me");
    s = l.apply(&s, &Cmd::Repeat { mode: RepeatMode::All }, "me");
    s = end(&l, &s);
    assert_eq!(now_playing(&s), "c");
    assert!(s.queue.is_empty());
}

#[test]
fn pause_and_resume_keep_position() {
    let l = logic();
    let mut s = l.apply(&SessionSnapshot::default(), &Cmd::Add { track: track("a"), play_next: false }, "me");
    s.anchor.host_time_ms = 0;
    let s = l.apply(&s, &Cmd::Pause, "me");
    assert_eq!(s.anchor.position_ms, 1_000);
    assert!(!s.anchor.playing);
}

#[test]
fn wire_format_matches_android() {
    let msg = Msg::decode(r#"{"t":"hello","deviceId":"d","name":"n","color":5,"secret":"k","v":3}"#).unwrap();
    assert_eq!(msg, Msg::Hello { device_id: "d".into(), name: "n".into(), color: 5, secret: "k".into(), v: 3 });
    let skip = Msg::Command { cmd: Cmd::Skip }.encode();
    assert_eq!(skip, r#"{"t":"cmd","cmd":{"t":"skip"}}"#);
    let c = Msg::decode(r#"{"t":"cmd","cmd":{"t":"playAll","tracks":[{"id":"x","title":"t","artist":"a"}],"index":2}}"#).unwrap();
    assert!(matches!(c, Msg::Command { cmd: Cmd::PlayAll { index: 2, shuffle: false, .. } }));
    let state = Msg::decode(r#"{"t":"state","snapshot":{"sessionId":"s","transport":"LAN","repeat":"ALL","unknown":1}}"#).unwrap();
    match state {
        Msg::State { snapshot } => {
            assert_eq!(snapshot.transport, TransportKind::Lan);
            assert_eq!(snapshot.repeat, RepeatMode::All);
            assert!(snapshot.autoplay);
        }
        _ => panic!(),
    }
    assert_eq!(Msg::decode(r#"{"t":"bye"}"#), Some(Msg::Bye));
}

#[test]
fn join_uri_roundtrip() {
    let info = JoinInfo { session_id: "abcd2345".into(), secret: "k".repeat(16), host_name: "Lulu & Co".into(), transport: TransportKind::Lan, host: Some("192.168.1.4".into()), port: Some(4242) };
    assert_eq!(JoinInfo::parse(&info.to_uri()), Some(info));
    assert_eq!(JoinInfo::inspect("unison://join?v=2&s=a&k=b&h=1&p=2"), Parsed::Outdated);
    assert_eq!(JoinInfo::inspect("http://x"), Parsed::Invalid);
}

#[test]
fn clock_sync_picks_min_rtt() {
    let mut c = ClockSync::new();
    c.add_sample(0, 1_050, 100);
    c.add_sample(0, 1_010, 20);
    assert_eq!(c.rtt_ms(), Some(20));
    assert_eq!(c.offset_ms(), 1_000);
    assert_eq!(c.host_now(5), 1_005);
}

#[test]
fn sync_policy_bands() {
    assert_eq!(decide(10, false), SyncAction::Hold);
    assert_eq!(decide(10, true), SyncAction::Nudge(0.97));
    assert_eq!(decide(-60, false), SyncAction::Nudge(1.03));
    assert_eq!(decide(400, false), SyncAction::Jump);
}

#[test]
fn large_playlists_are_never_truncated() {
    let tracks: Vec<_> = (0..1500).map(|i| track(&i.to_string())).collect();
    let l = logic();
    let run = |cmd| l.apply(&SessionSnapshot::default(), &cmd, "me");
    for shuffle in [false, true] {
        let s = run(Cmd::PlayAll { tracks: tracks.clone(), index: 0, shuffle });
        assert_eq!(s.queue.len(), 1499);
        assert_eq!(s.queue_order.len(), if shuffle { 1500 } else { 0 });
    }
    let late = run(Cmd::PlayAll { tracks: tracks.clone(), index: 1300, shuffle: false });
    assert_eq!(late.round.len(), 1300);
    assert_eq!(late.queue.len(), 199);
    let added = run(Cmd::AddMany { tracks, play_next: false, auto: false });
    assert_eq!(added.queue.len(), 1499);
    assert_eq!(added.queue.last().unwrap().track.id, "1499");
}

#[test]
fn reanchoring_follows_the_player_only_when_alone() {
    let l = logic();
    let mut s = l.apply(&SessionSnapshot::default(), &Cmd::Add { track: track("a"), play_next: false }, "me");
    let (uid, version) = (s.anchor.item.as_ref().unwrap().uid.clone(), s.version);
    assert!(!l.reanchor(&mut s, "other", 5_000));
    assert!(l.reanchor(&mut s, &uid, 5_000));
    assert_eq!((s.anchor.position_ms, s.anchor.host_time_ms, s.version), (5_000, 1_000, version + 1));
    let member = |id: &str| Member { id: id.into(), name: id.into(), color: 0, is_host: id == "me" };
    s.members = vec![member("me"), member("guest")];
    assert!(!l.reanchor(&mut s, &uid, 9_000));
    assert_eq!(s.anchor.position_ms, 5_000);
}

#[test]
fn play_next_from_search_preserves_playlist_and_resumes_it() {
    for shuffle in [false, true] {
        let l = logic();
        let playlist = Cmd::PlayAll {
            tracks: vec![track("a"), track("b"), track("c")],
            index: 0,
            shuffle,
        };
        let playing = l.apply(&SessionSnapshot::default(), &playlist, "me");
        let add: Cmd = serde_json::from_str(r#"{"t":"add","track":{"id":"x","title":"X","artist":"Artist"},"playNext":true}"#).unwrap();
        let queued = l.apply(&playing, &add, "me");
        assert_eq!(queued.anchor, playing.anchor);
        let next = l.advance(&queued, false);
        assert_eq!(next.anchor.item.as_ref().unwrap().track.id, "x");
        assert_eq!(next.queue, playing.queue);
        let resumed = l.advance(&next, false);
        assert_eq!(resumed.anchor.item.as_ref(), playing.queue.first());
    }
}
