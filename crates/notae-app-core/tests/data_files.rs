//! The `DataFiles` contract, run against the file and SQLite implementations.

use std::io::ErrorKind;

use notae_app_core::data_files::{DataFiles, FsDataFiles, SqliteDataFiles};

fn both(test: impl Fn(&dyn DataFiles)) {
    let dir = tempfile::tempdir().unwrap();
    test(&FsDataFiles::new(dir.path().join("fs")).unwrap());
    let db = dir.path().join("data.sqlite");
    test(&SqliteDataFiles::open(db.to_str().unwrap()).unwrap());
}

#[test]
fn missing_reads_none() {
    both(|f| assert_eq!(f.read("a.json").unwrap(), None));
}

#[test]
fn write_then_read_round_trips() {
    both(|f| {
        f.write("a.json", b"x").unwrap();
        assert_eq!(f.read("a.json").unwrap(), Some(b"x".to_vec()));
        f.write("a.json", b"y").unwrap();
        assert_eq!(f.read("a.json").unwrap(), Some(b"y".to_vec()));
    });
}

#[test]
fn nested_names_list_by_directory() {
    both(|f| {
        f.write("overlays/s1/i1.json", b"1").unwrap();
        f.write("overlays/s1/i2.json", b"2").unwrap();
        f.write("overlays/s2/i1.json", b"3").unwrap();
        f.write("top.json", b"4").unwrap();
        assert_eq!(f.list("overlays/s1").unwrap(), ["i1.json", "i2.json"]);
        assert_eq!(f.list("").unwrap(), ["top.json"]);
    });
}

#[test]
fn remove_all_removes_a_directory() {
    both(|f| {
        f.write("overlays/s1/i1.json", b"1").unwrap();
        f.write("overlays/s2/i1.json", b"3").unwrap();
        f.write("overlays/s10/i1.json", b"4").unwrap();
        f.remove_all("overlays/s1").unwrap();
        assert!(f.list("overlays/s1").unwrap().is_empty());
        assert_eq!(f.list("overlays/s2").unwrap(), ["i1.json"]);
        assert_eq!(f.list("overlays/s10").unwrap(), ["i1.json"]);
        f.remove_all("overlays/missing").unwrap();
    });
}

#[test]
fn exists_tells_files_from_missing_names() {
    both(|f| {
        assert!(!f.exists("a.json").unwrap());
        f.write("a.json", b"x").unwrap();
        assert!(f.exists("a.json").unwrap());
        f.remove("a.json").unwrap();
        assert!(!f.exists("a.json").unwrap());
        assert!(f.exists("../x").is_err());
    });
}

#[test]
fn remove_missing_is_ok() {
    both(|f| f.remove("nope.json").unwrap());
}

#[test]
fn removed_file_reads_none() {
    both(|f| {
        f.write("a.json", b"x").unwrap();
        f.remove("a.json").unwrap();
        assert_eq!(f.read("a.json").unwrap(), None);
    });
}

#[test]
fn unsafe_names_are_refused() {
    both(|f| {
        for n in ["", "/a", "../a", "a/../b", "a\\b", "a//b", "./a"] {
            assert_eq!(
                f.write(n, b"x").unwrap_err().kind(),
                ErrorKind::InvalidInput,
                "{n:?}"
            );
            assert_eq!(
                f.read(n).unwrap_err().kind(),
                ErrorKind::InvalidInput,
                "{n:?}"
            );
            assert_eq!(
                f.remove(n).unwrap_err().kind(),
                ErrorKind::InvalidInput,
                "{n:?}"
            );
        }
    });
}

#[test]
fn fs_locator_is_the_absolute_path_and_sqlite_locator_is_the_name() {
    let dir = tempfile::tempdir().unwrap();
    let fs = FsDataFiles::new(dir.path().join("fs")).unwrap();
    let expected = dir.path().join("fs").join("a").join("b.png");
    assert_eq!(fs.locator("a/b.png"), expected.to_string_lossy());
    assert_eq!(fs.path("a/b.png"), Some(expected));
    let db = dir.path().join("d.sqlite");
    let sql = SqliteDataFiles::open(db.to_str().unwrap()).unwrap();
    assert_eq!(sql.locator("a/b.png"), "a/b.png");
    assert_eq!(sql.path("a/b.png"), None);
}

#[test]
fn sqlite_data_survives_reopen() {
    let dir = tempfile::tempdir().unwrap();
    let db = dir.path().join("d.sqlite");
    let db = db.to_str().unwrap();
    SqliteDataFiles::open(db)
        .unwrap()
        .write("a.json", b"x")
        .unwrap();
    let again = SqliteDataFiles::open(db).unwrap();
    assert_eq!(again.read("a.json").unwrap(), Some(b"x".to_vec()));
}
