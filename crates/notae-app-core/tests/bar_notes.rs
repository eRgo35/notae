//! Bar notes: setting, listing, loading, saving and relinking the notes on bars.

use notae_app_core::bar_notes::{BarNote, BarNotes};
use notae_app_core::favorites::PieceRef;

fn key(c: char) -> String {
    c.to_string().repeat(64)
}

fn piece(c: char, path: &str) -> PieceRef {
    PieceRef {
        key: key(c),
        path: path.to_owned(),
    }
}

/// The bars and texts of a score's notes, in the order they are listed.
fn listed(notes: &BarNotes, c: char) -> Vec<(u32, String)> {
    notes
        .of(&key(c))
        .into_iter()
        .map(|note| (note.bar, note.text.clone()))
        .collect()
}

#[test]
fn one_note_per_bar_trimmed_and_blank_removes_it() {
    let mut notes = BarNotes::default();
    assert!(notes.set(piece('a', "a.pdf"), 5, "  Breathe before Venite \n", 10));
    assert!(notes.set(piece('a', "a.pdf"), 11, "Tenors", 20));
    assert!(notes.set(piece('b', "b.pdf"), 5, "Other score", 30));
    // The same text again changes nothing; a new one replaces it and its time.
    assert!(!notes.set(piece('a', "a.pdf"), 5, "Breathe before Venite", 40));
    assert!(notes.set(piece('a', "a.pdf"), 5, "Breathe, altos softer", 50));
    assert!(!notes.set(piece('a', "a.pdf"), 7, "   ", 60));
    // Bar 0 is no bar.
    assert!(!notes.set(piece('a', "a.pdf"), 0, "none", 60));
    assert_eq!(
        listed(&notes, 'a'),
        [
            (5, "Breathe, altos softer".to_owned()),
            (11, "Tenors".to_owned())
        ]
    );
    assert_eq!(notes.of(&key('a'))[0].modified, 50);
    assert!(notes.set(piece('a', "a.pdf"), 5, " ", 70));
    assert!(notes.remove(&key('a'), 11));
    assert!(!notes.remove(&key('a'), 11));
    assert!(listed(&notes, 'a').is_empty());
    assert_eq!(listed(&notes, 'b'), [(5, "Other score".to_owned())]);
}

#[test]
fn the_list_is_by_bar() {
    let mut notes = BarNotes::default();
    for bar in [19, 5, 11] {
        notes.set(piece('a', "a.pdf"), bar, &format!("bar {bar}"), 1);
    }
    let bars: Vec<u32> = listed(&notes, 'a')
        .into_iter()
        .map(|(bar, _)| bar)
        .collect();
    assert_eq!(bars, [5, 11, 19]);
}

#[test]
fn round_trips_json_and_drops_what_is_bad() {
    let mut notes = BarNotes::default();
    notes.set(piece('a', "a.pdf"), 3, "one", 1);
    notes.set(piece('b', "b.pdf"), 4, "two", 2);
    let json = notes.to_json();
    assert!(
        json.starts_with(r#"{"schema_version":1,"notes":["#),
        "{json}"
    );
    assert_eq!(BarNotes::from_json(&json), notes);
    let bad = format!(
        r#"{{"schema_version":1,"notes":[
            {{"key":"x","path":"x.pdf","bar":1,"text":"bad key","modified":1}},
            {{"key":"{a}","path":"a.pdf","bar":0,"text":"no bar","modified":1}},
            {{"key":"{a}","path":"a.pdf","bar":2,"text":"  ","modified":1}},
            {{"key":"{a}","path":"a.pdf","bar":2,"text":"kept","modified":1}},
            {{"key":"{a}","path":"a.pdf","bar":2,"text":"twice","modified":1}}
        ]}}"#,
        a = key('a')
    );
    assert_eq!(
        BarNotes::from_json(&bad).items(),
        [BarNote {
            key: key('a'),
            path: "a.pdf".to_owned(),
            bar: 2,
            text: "kept".to_owned(),
            modified: 1,
        }]
    );
    assert_eq!(BarNotes::from_json("{}"), BarNotes::default());
    assert_eq!(
        BarNotes::from_json(r#"{"schema_version":2,"notes":[]}"#),
        BarNotes::default()
    );
}

#[test]
fn merge_replaces_the_note_on_the_same_bar() {
    let mut notes = BarNotes::default();
    notes.set(piece('a', "a.pdf"), 1, "mine", 1);
    notes.set(piece('a', "a.pdf"), 2, "mine too", 1);
    let mut other = BarNotes::default();
    other.set(piece('a', "a.pdf"), 2, "theirs", 5);
    other.set(piece('a', "a.pdf"), 3, "new", 5);
    notes.merge(other);
    assert_eq!(
        listed(&notes, 'a'),
        [
            (1, "mine".to_owned()),
            (2, "theirs".to_owned()),
            (3, "new".to_owned())
        ]
    );
}

#[test]
fn relink_follows_a_replaced_pdf_and_joins_notes_on_one_bar() {
    let mut notes = BarNotes::default();
    notes.set(piece('a', "a.pdf"), 1, "old one", 1);
    notes.set(piece('a', "a.pdf"), 2, "old two", 1);
    notes.set(piece('c', "c.pdf"), 2, "new two", 2);
    // a.pdf now has the key c; c.pdf is gone.
    let library = vec![(key('c'), "a.pdf".to_owned())];
    assert!(notes.relink(&library));
    assert_eq!(
        listed(&notes, 'c'),
        [
            (1, "old one".to_owned()),
            (2, "old two\n\nnew two".to_owned())
        ]
    );
    assert!(!notes.relink(&library));
}
