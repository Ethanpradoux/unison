use unison_core::model::Track;
use unison_net::matcher::{alternate_ids, base_title, best, queries, score};

fn t(title: &str, artist: &str, secs: i64) -> Track {
    Track { id: title.into(), title: title.into(), artist: artist.into(), duration_ms: secs * 1000, ..Default::default() }
}

#[test]
fn matches_same_recording_only() {
    let want = t("Bohemian Rhapsody", "Queen", 354);
    assert!(score(&want, &t("Bohemian Rhapsody (Remastered 2011)", "Queen", 355)).is_some());
    assert!(score(&want, &t("Bohemian Rhapsody - Live", "Queen", 354)).is_none());
    assert!(score(&want, &t("Bohemian Rhapsody (Remix)", "Queen", 354)).is_none());
    assert!(score(&want, &t("Bohemian Rhapsody", "Panic! At The Disco", 354)).is_none());
    assert!(score(&want, &t("Bohemian Rhapsody", "Queen", 200)).is_none());
    assert!(score(&t("Déjà vu", "Beyoncé", 0), &t("Deja Vu", "Beyonce & Jay-Z", 240)).is_some());
    assert!(score(&t("Song (Radio Edit)", "A", 200), &t("Song", "A", 200)).is_some());
}

#[test]
fn picks_closest_candidate() {
    let want = t("Song", "A", 200);
    let found = best(&want, vec![t("Song", "A", 203), t("Song", "A", 200), t("Other", "A", 200)]).unwrap();
    assert_eq!(found.duration_ms, 200_000);
    assert!(best(&want, vec![t("Other", "A", 200)]).is_none());
}

#[test]
fn builds_fallback_query() {
    assert_eq!(queries(&t("Titre (feat. B)", "Jul, SCH & Naps", 0)), vec!["Titre (feat. B) Jul, SCH & Naps", "Jul Titre"]);
    assert_eq!(queries(&t("Song", "A", 0)), vec!["Song A", "A Song"]);
    assert_eq!(queries(&t("Song", "", 0)), vec!["Song"]);
}

#[test]
fn keeps_titles_that_start_with_or_contain_avec() {
    assert_eq!(base_title("Avec le temps"), "Avec le temps");
    assert_eq!(base_title("Dis-moi avec qui"), "Dis-moi avec qui");
    assert_eq!(base_title("Ma chanson - avec Jul"), "Ma chanson");
    assert_eq!(base_title("Ma chanson, avec Jul"), "Ma chanson");
    assert_eq!(base_title("Song feat. Someone"), "Song");
    assert_eq!(base_title("Song (feat. Someone)"), "Song");
    assert_eq!(base_title("Feat of Strength"), "Feat of Strength");
    assert!(score(&t("Avec le temps", "Léo Ferré", 160), &t("Avec le temps", "Léo Ferré", 161)).is_some());
}

#[test]
fn public_alternatives_exclude_the_original_and_wrong_recordings() {
    let artist = "Bring Me The Horizon";
    let mut original = t("Fuck (avec Josh Franceschi)", artist, 296);
    original.id = "original".into();
    let candidate = |id: &str, title, who, seconds| Track { id: id.into(), ..t(title, who, seconds) };
    let hits = vec![
        original.clone(),
        candidate("live", "Fuck (Live)", artist, 296),
        candidate("other", "Fuck", "Another artist", 296),
        candidate("unknown", "Fuck", artist, 0),
        candidate("short", "Fuck", artist, 245),
        candidate("second", "Fuck", artist, 298),
        candidate("first", "Fuck (feat. Josh Franceschi)", artist, 296),
        candidate("first", "Fuck", artist, 296),
    ];
    assert_eq!(alternate_ids(&original, hits.into_iter()), ["first", "second"]);
}
