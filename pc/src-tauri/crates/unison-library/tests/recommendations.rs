use unison_library::Library;

#[test]
fn feedback_is_reversible_and_independent_from_favorites() {
    let lib = Library::in_memory().unwrap();
    lib.set_hidden_recommendation("song", true).unwrap();
    lib.set_hidden_recommendation("song", true).unwrap();
    assert_eq!(lib.hidden_recommendations().unwrap(), vec!["song"]);
    assert!(lib.favorite_ids().unwrap().is_empty());
    lib.set_hidden_recommendation("song", false).unwrap();
    assert!(lib.hidden_recommendations().unwrap().is_empty());
}
