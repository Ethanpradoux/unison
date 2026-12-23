use unison_core::{
    blind::*,
    model::*,
    protocol::{Cmd, Msg},
};

#[test]
fn android_wire_defaults_and_expert_answer() {
    // Generated with Android ProtocolJson, which omits defaults.
    let mut lines = include_str!("fixtures/android-blind.jsonl").lines();
    let Msg::State { snapshot } = Msg::decode(lines.next().unwrap()).unwrap() else {
        panic!()
    };
    let game = snapshot.blind.as_ref().unwrap();
    assert_eq!(game.phase, Phase::Guess);
    assert_eq!(game.config.clip_seconds, 20);
    assert_eq!(game.rounds[0].correct, -1);
    let msg = Msg::decode(lines.next().unwrap()).unwrap();
    assert_eq!(
        msg,
        Msg::Command {
            cmd: Cmd::BlindAnswer {
                round: 0,
                choice: -1,
                text: Some("Title 1".into())
            }
        }
    );
    assert_eq!(Msg::decode(&msg.encode()), Some(msg));
}

fn session() -> SessionSnapshot {
    SessionSnapshot {
        members: (0..4)
            .map(|i| Member {
                id: i.to_string(),
                name: i.to_string(),
                color: 1,
                is_host: i == 0,
            })
            .collect(),
        ..Default::default()
    }
}
fn round() -> Round {
    Round {
        track: Track {
            id: "song".into(),
            title: "Été (Live) [2026]".into(),
            ..Default::default()
        },
        correct: 2,
        choices: vec!["a".into(), "b".into(), "c".into(), "d".into()],
        offset_ms: 0,
        prompt: String::new(),
    }
}

#[test]
fn host_controls_timing_scoring_and_visibility() {
    let mut s = session();
    start(
        &mut s,
        Config {
            teams: true,
            faster: true,
            rounds: 2,
            ..Default::default()
        },
        vec![round(), round()],
        0,
    )
    .unwrap();
    let mut wire = s.clone();
    wire.blind.as_mut().unwrap().redact(false);
    let g = wire.blind.as_ref().unwrap();
    assert!(g.rounds[1].track.id.is_empty());
    assert_eq!(g.rounds[0].correct, -1);
    for (who, i, at) in [
        ("0", 0, 3999),
        ("1", 1, 5000),
        ("other", 0, 5000),
        ("2", 0, 24000),
    ] {
        answer(&mut s, who, i, 2, None, at);
    }
    assert!(s.blind.as_ref().unwrap().guesses.is_empty());
    answer(&mut s, "0", 0, 2, None, 4000);
    answer(&mut s, "0", 0, 1, None, 4001);
    answer(&mut s, "1", 0, 2, None, 14000);
    tick(&mut s, 24000, false);
    let g = s.blind.as_ref().unwrap();
    assert_eq!(g.phase, Phase::Reveal);
    assert_eq!(
        g.scores.iter().map(|s| s.points).collect::<Vec<_>>(),
        [1000, 550, 0, 0]
    );
    tick(&mut s, 31000, false);
    let g = s.blind.as_ref().unwrap();
    assert_eq!(g.round_start_ms, 34000);
    assert_eq!(g.deadline_ms, 52000);
    tick(&mut s, 35000, true);
    assert_eq!(s.blind.as_ref().unwrap().phase, Phase::Done);
    assert_eq!(s.blind.as_ref().unwrap().scores[0].history, [true]);
}

#[test]
fn expert_lyrics_accept_the_missing_word_instead_of_the_title() {
    let mut s = session();
    let mut r = round();
    r.prompt = "La nuit porte ____".into();
    r.choices[2] = "conseil".into();
    start(&mut s, Config { expert: true, ..Default::default() }, vec![r], 0).unwrap();
    answer(&mut s, "0", 0, -1, Some("Conseil"), 4010);
    answer(&mut s, "1", 0, -1, Some("été"), 4020);
    tick(&mut s, 24000, false);
    let g = s.blind.unwrap();
    assert_eq!(g.scores[0].correct, 1);
    assert_eq!(g.scores[1].correct, 0);
}

#[test]
fn typed_answers_are_hidden_until_reveal() {
    let mut s = session();
    start(
        &mut s,
        Config {
            expert: true,
            ..Default::default()
        },
        vec![round()],
        0,
    )
    .unwrap();
    answer(&mut s, "0", 0, 2, None, 4000);
    answer(&mut s, "0", 0, -1, Some("ete"), 4010);
    answer(&mut s, "1", 0, -1, Some("ete [2026]"), 4020);
    let mut visible = s.blind.clone().unwrap();
    visible.redact(true);
    assert_eq!(visible.guesses[0].choice, -1);
    assert!(visible.rounds[0].track.id.is_empty());
    tick(&mut s, 24000, false);
    assert_eq!(s.blind.as_ref().unwrap().scores[1].correct, 1);
    assert_eq!(s.blind.unwrap().scores[0].correct, 1);
}

#[test]
fn one_different_clip_even_when_the_host_is_selected() {
    let mut s = session();
    let mut other = round();
    other.track.id = "different".into();
    let config = Config { impostor: true, ..Default::default() };
    assert!(start(&mut s, config.clone(), vec![round()], 0).is_err());
    start(&mut s, config, vec![round(), other], 0).unwrap();
    let g = s.blind.as_ref().unwrap();
    let correct = g.rounds[0].correct;
    assert_eq!(s.anchor.item.as_ref().unwrap().track, *g.track_for("0"));
    for m in &s.members {
        assert_eq!(g.track_for(&m.id).id == "different", m.id == correct.to_string());
    }
    let mut hidden = g.clone();
    hidden.redact(false);
    assert_eq!(hidden.rounds[0].correct, -1);
    assert!(hidden.impostor_id.is_none());
    answer(&mut s, "0", 0, correct, None, 4100);
    tick(&mut s, 24000, false);
    assert_eq!(s.blind.unwrap().scores[0].correct, 1);
}

#[test]
fn blitz_counts_only_guess_time_and_cycles_short_playlists() {
    let mut s = session();
    s.members.truncate(1);
    let config = Config { challenge: "blitz".into(), ..Default::default() };
    start(&mut s, config, vec![round(); 4], 0).unwrap();
    answer(&mut s, "0", 0, 2, None, 5200);
    assert_eq!(s.blind.as_ref().unwrap().blitz_used_ms, 1200);
    for expected in [5000, 5000, 5000, 5000, 5000, 3800] {
        let next = s.blind.as_ref().unwrap().deadline_ms;
        tick(&mut s, next, false);
        let g = s.blind.as_ref().unwrap();
        assert_eq!(g.deadline_ms - g.round_start_ms, expected);
        let end = g.deadline_ms;
        tick(&mut s, end, false);
    }
    let next = s.blind.as_ref().unwrap().deadline_ms;
    tick(&mut s, next, false);
    assert_eq!(s.blind.unwrap().phase, Phase::Done);
}

#[test]
fn eliminated_players_cannot_answer_or_delay_survivors() {
    let mut s = session();
    s.members.truncate(2);
    let config = Config { challenge: "survival".into(), ..Default::default() };
    start(&mut s, config, vec![round(); 5], 0).unwrap();
    for i in 0..3 {
        let g = s.blind.as_ref().unwrap();
        assert_eq!(g.deadline_ms - g.round_start_ms, 20000 - 2000 * i as i64);
        let t = g.round_start_ms;
        answer(&mut s, "0", i, 0, None, t);
        answer(&mut s, "1", i, 2, None, t);
        tick(&mut s, t + 7000, false);
    }
    let t = s.blind.as_ref().unwrap().round_start_ms;
    answer(&mut s, "0", 3, 2, None, t);
    assert!(s.blind.as_ref().unwrap().guesses.is_empty());
    answer(&mut s, "1", 3, 2, None, t);
    let g = s.blind.unwrap();
    assert_eq!(g.phase, Phase::Reveal);
    assert_eq!(g.scores[0].history.len(), 3);
}

#[test]
fn pixel_keeps_only_the_artwork_in_the_ui() {
    let mut s = session();
    let mut r = round();
    r.track.album = "Secret".into();
    r.track.cover = "art".into();
    let config = Config { challenge: "pixel".into(), ..Default::default() };
    start(&mut s, config, vec![r], 0).unwrap();
    let mut g = s.blind.unwrap();
    g.redact(true);
    assert_eq!(g.rounds[0].track.cover, "art");
    assert!(g.rounds[0].track.album.is_empty());
    assert_eq!(g.rounds[0].correct, -1);
}
