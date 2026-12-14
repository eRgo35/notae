//! Tests of `notae check`, `pack` and `unpack` over small libraries and hand-made ZIPs.

use std::collections::BTreeMap;
use std::fs;
use std::io::{Cursor, Read, Write};
use std::path::{Path, PathBuf};
use std::process::Command;

use notae_cli::{
    FontChecker, FontsError, PageCounter, Renderer, Report, check_with, pack_with, run, unpack,
};
use notae_domain::SidecarFile;
use sha2::Digest;
use zip::write::SimpleFileOptions;
use zip::{CompressionMethod, ZipArchive, ZipWriter};

struct FakeRenderer;

impl Renderer for FakeRenderer {
    fn render(&self, _pdf: &Path, out_png: &Path) -> Result<(), String> {
        fs::write(out_png, b"png").map_err(|e| e.to_string())
    }
}

struct FakePages(u32);

impl PageCounter for FakePages {
    fn pages(&self, _pdf: &Path) -> Result<u32, String> {
        Ok(self.0)
    }

    fn page_widths(&self, _pdf: &Path) -> Result<Vec<f64>, String> {
        Ok(Vec::new())
    }
}

/// Reports a font with no Unicode map for a PDF whose content says "nounicode".
struct FakeFonts;

impl FontChecker for FakeFonts {
    fn without_unicode(&self, pdf: &Path) -> Result<Vec<String>, FontsError> {
        let bytes = fs::read(pdf).map_err(|e| FontsError::Failed(e.to_string()))?;
        let bad = bytes.windows(9).any(|w| w == b"nounicode");
        Ok(if bad {
            vec!["Broken-Font".to_owned()]
        } else {
            Vec::new()
        })
    }
}

/// A `pdffonts` that is not installed.
struct NoFonts;

impl FontChecker for NoFonts {
    fn without_unicode(&self, _pdf: &Path) -> Result<Vec<String>, FontsError> {
        Err(FontsError::Missing("cannot run pdffonts".to_owned()))
    }
}

fn write(dir: &Path, files: &[(&str, &str)]) {
    for (name, content) in files {
        let path = dir.join(name);
        if let Some(parent) = path.parent() {
            fs::create_dir_all(parent).expect("mkdir");
        }
        fs::write(path, content).expect("write");
    }
}

/// A library folder with these files, not built.
fn library(files: &[(&str, &str)]) -> tempfile::TempDir {
    let dir = tempfile::tempdir().expect("tmp");
    write(dir.path(), files);
    dir
}

/// A library folder with these files, built with four pages per PDF.
fn built(files: &[(&str, &str)]) -> tempfile::TempDir {
    let dir = library(files);
    if !files.iter().any(|(name, _)| *name == "Indeks.csv") {
        // `build` needs a catalogue: one row per PDF, numbered like its file name.
        let mut csv = String::from("ID,Nazwa pliku\n");
        for (name, _) in files.iter().filter(|(n, _)| n.ends_with(".pdf")) {
            let base = name.rsplit('/').next().unwrap_or(name);
            let id: String = base.chars().take_while(char::is_ascii_digit).collect();
            csv.push_str(&format!("{id},{name}\n"));
        }
        write(dir.path(), &[("Indeks.csv", &csv)]);
    }
    let report = run(dir.path(), &FakeRenderer, &FakePages(4), None).expect("build");
    assert!(report.errors.is_empty(), "{:?}", report.errors);
    dir
}

fn pack_to(dir: &Path, out: &Path, exclude: &[(u32, u32)]) -> Report {
    pack_with(dir, out, exclude, &FakeFonts, &FakePages(4)).expect("pack")
}

fn check_dir(dir: &Path) -> Report {
    check_with(dir, &FakeFonts, &FakePages(4)).expect("check")
}

fn has(list: &[String], part: &str) -> bool {
    list.iter().any(|m| m.contains(part))
}

fn entries(zip: &Path) -> Vec<String> {
    let mut archive = ZipArchive::new(fs::File::open(zip).expect("open")).expect("zip");
    (0..archive.len())
        .map(|i| {
            archive
                .by_index(i)
                .expect("entry")
                .name()
                .expect("utf-8")
                .into_owned()
        })
        .collect()
}

fn zip_of(entries: &[(&str, &[u8])]) -> Vec<u8> {
    let mut zip = ZipWriter::new(Cursor::new(Vec::new()));
    let options = SimpleFileOptions::default().compression_method(CompressionMethod::Stored);
    for (name, content) in entries {
        zip.start_file(*name, options).expect("start");
        zip.write_all(content).expect("write");
    }
    zip.finish().expect("finish").into_inner()
}

fn zip_file(dir: &Path, name: &str, bytes: &[u8]) -> PathBuf {
    let path = dir.join(name);
    fs::write(&path, bytes).expect("write zip");
    path
}

fn sidecar(dir: &Path) -> SidecarFile {
    let json = fs::read_to_string(dir.join(".notae/library.json")).expect("library.json");
    serde_json::from_str(&json).expect("parses")
}

fn tree(dir: &Path) -> BTreeMap<String, Vec<u8>> {
    fn walk(root: &Path, dir: &Path, out: &mut BTreeMap<String, Vec<u8>>) {
        for item in fs::read_dir(dir).expect("list") {
            let path = item.expect("item").path();
            if path.is_dir() {
                walk(root, &path, out);
            } else {
                let rel = path.strip_prefix(root).expect("prefix");
                out.insert(
                    rel.to_string_lossy().into_owned(),
                    fs::read(&path).expect("read"),
                );
            }
        }
    }
    let mut out = BTreeMap::new();
    walk(dir, dir, &mut out);
    out
}

const BASIC: [(&str, &str); 3] = [
    ("001 - Alpha.pdf", "pdf alpha"),
    ("sub/002 - Beta.pdf", "pdf beta"),
    ("Gamma.pdf", "pdf gamma"),
];

#[test]
fn pack_twice_is_byte_identical() {
    let dir = built(&BASIC);
    let out = tempfile::tempdir().expect("tmp");
    let (a, b) = (out.path().join("a.ntz"), out.path().join("b.ntz"));
    let first = pack_to(dir.path(), &a, &[]);
    assert!(first.errors.is_empty(), "{:?}", first.errors);
    // Nothing about the files' times or the run may reach the bytes.
    let later = std::time::UNIX_EPOCH + std::time::Duration::from_secs(2_000_000_000);
    for path in tree(dir.path()).keys() {
        let file = fs::File::options()
            .write(true)
            .open(dir.path().join(path))
            .expect("open");
        file.set_modified(later).expect("set mtime");
    }
    pack_to(dir.path(), &b, &[]);
    assert_eq!(fs::read(&a).expect("a"), fs::read(&b).expect("b"));
}

#[test]
fn pack_stores_pdfs_and_deflates_json() {
    let dir = built(&BASIC);
    let out = tempfile::tempdir().expect("tmp");
    let path = out.path().join("a.ntz");
    pack_to(dir.path(), &path, &[]);
    let mut archive = ZipArchive::new(fs::File::open(&path).expect("open")).expect("zip");
    let mut seen = 0;
    for i in 0..archive.len() {
        let entry = archive.by_index(i).expect("entry");
        let name = entry.name().expect("utf-8").into_owned();
        let expected = if name.ends_with(".json") {
            CompressionMethod::Deflated
        } else {
            CompressionMethod::Stored
        };
        assert_eq!(entry.compression(), expected, "{name}");
        seen += 1;
    }
    assert!(seen >= 7, "{seen} entries");
}

#[test]
fn pack_leaves_out_index_notae_json_and_sources() {
    let mut files = BASIC.to_vec();
    files.extend([
        (
            "Indeks.csv",
            "ID,Tytuł,Nazwa pliku\n1,Alpha,001 - Alpha.pdf\n",
        ),
        ("notae.json", r#"{"name":"L"}"#),
        ("sources/001.ly", "ly"),
        ("skany/scan.pdf", "scan"),
        ("inne/other.pdf", "other"),
        ("notes.txt", "text"),
    ]);
    let dir = built(&files);
    let out = tempfile::tempdir().expect("tmp");
    let path = out.path().join("a.ntz");
    let report = pack_to(dir.path(), &path, &[]);
    assert!(report.errors.is_empty(), "{:?}", report.errors);
    let names = entries(&path);
    let mut sorted = names.clone();
    sorted.sort();
    assert_eq!(names, sorted, "entries are sorted by path");
    assert!(names.contains(&".notae/library.json".to_owned()));
    assert!(names.contains(&"sub/002 - Beta.pdf".to_owned()));
    assert_eq!(
        names.iter().filter(|n| n.ends_with(".png")).count(),
        3,
        "{names:?}"
    );
    for gone in ["Indeks.csv", "notae.json", "notes.txt"] {
        assert!(!names.contains(&gone.to_owned()), "{gone}");
    }
    assert!(
        names.iter().all(|n| !n.starts_with("sources/")
            && !n.starts_with("skany/")
            && !n.starts_with("inne/")),
        "{names:?}"
    );
}

#[test]
fn pack_refuses_on_errors_and_leaves_an_old_file_alone() {
    let dir = built(&BASIC);
    // A row with no PDF is an error in check.
    write(
        dir.path(),
        &[("Indeks.csv", "ID,Nazwa pliku\n9,missing.pdf\n")],
    );
    let out = tempfile::tempdir().expect("tmp");
    let path = out.path().join("a.ntz");
    fs::write(&path, b"old").expect("old");
    let report = pack_to(dir.path(), &path, &[]);
    assert!(has(&report.errors, "row without a PDF"), "{report:?}");
    assert_eq!(fs::read(&path).expect("old"), b"old");
    let left: Vec<_> = fs::read_dir(out.path()).expect("list").collect();
    assert_eq!(left.len(), 1, "no temporary file stays");
}

#[test]
fn pack_without_a_sidecar_says_to_build() {
    let dir = library(&BASIC);
    let out = tempfile::tempdir().expect("tmp");
    let path = out.path().join("a.ntz");
    let report = pack_to(dir.path(), &path, &[]);
    assert!(has(&report.errors, "notae build"), "{report:?}");
    assert!(!path.exists());
}

#[test]
fn pack_never_writes_where_it_would_be_read_as_a_score() {
    let dir = built(&BASIC);
    let inside = dir.path().join("sub/out.pdf");
    assert!(pack_with(dir.path(), &inside, &[], &FakeFonts, &FakePages(4)).is_err());
    assert!(!inside.exists());
    let score = dir.path().join("Gamma.pdf");
    assert!(pack_with(dir.path(), &score, &[], &FakeFonts, &FakePages(4)).is_err());
    assert_eq!(fs::read(&score).expect("score"), b"pdf gamma");
}

#[test]
fn exclude_drops_entries_thumbnails_and_empty_sections() {
    let layout = r#"{"name":"L","sections":[
        {"from":300,"to":399,"name":"Keep"},
        {"from":600,"to":699,"name":"Gone"},
        {"from":700,"to":899,"name":"Gone too"}]}"#;
    let dir = built(&[
        ("310 - Keep.pdf", "pdf keep"),
        ("650 - Out.pdf", "pdf out"),
        ("700 - Out Too.pdf", "pdf out too"),
        ("950 - Odd.pdf", "pdf odd"),
        ("Unnumbered.pdf", "pdf none"),
        ("notae.json", layout),
    ]);
    let before = sidecar(dir.path());
    let out_hash = |name: &str| {
        before
            .scores
            .iter()
            .find(|s| s.path == name)
            .map(|s| s.sha256.clone())
            .expect("entry")
    };
    let (gone_a, gone_b) = (out_hash("650 - Out.pdf"), out_hash("700 - Out Too.pdf"));
    let out = tempfile::tempdir().expect("tmp");
    let path = out.path().join("a.ntz");
    let report = pack_to(dir.path(), &path, &[(600, 899), (950, 950)]);
    assert!(report.errors.is_empty(), "{:?}", report.errors);

    let names = entries(&path);
    assert!(names.contains(&"310 - Keep.pdf".to_owned()));
    assert!(
        names.contains(&"Unnumbered.pdf".to_owned()),
        "no number stays"
    );
    for gone in ["650 - Out.pdf", "700 - Out Too.pdf", "950 - Odd.pdf"] {
        assert!(!names.contains(&gone.to_owned()), "{gone}");
    }
    for hash in [&gone_a, &gone_b] {
        assert!(
            !names.iter().any(|n| n.contains(hash.as_str())),
            "thumbnail of an excluded score"
        );
    }
    assert_eq!(names.iter().filter(|n| n.ends_with(".png")).count(), 2);

    let unpacked = tempfile::tempdir().expect("tmp");
    let target = unpacked.path().join("t");
    unpack(&path, &target).expect("unpack");
    let file = sidecar(&target);
    let paths: Vec<_> = file.scores.iter().map(|s| s.path.as_str()).collect();
    assert_eq!(paths, ["310 - Keep.pdf", "Unnumbered.pdf"]);
    let kept = file.layout().expect("layout").expect("some layout");
    assert_eq!(kept.name.as_deref(), Some("L"));
    let sections: Vec<_> = kept.sections.iter().map(|s| s.name.as_str()).collect();
    assert_eq!(sections, ["Keep"]);

    // No section left: the rest of the layout stays.
    let all = tempfile::tempdir().expect("tmp");
    let bare = pack_to(dir.path(), &all.path().join("b.ntz"), &[(1, 10_000)]);
    assert!(bare.errors.is_empty(), "{:?}", bare.errors);
    let t2 = all.path().join("t");
    unpack(&all.path().join("b.ntz"), &t2).expect("unpack");
    let layout = sidecar(&t2).layout().expect("layout").expect("some layout");
    assert_eq!(layout.name.as_deref(), Some("L"));
    assert!(layout.sections.is_empty());
}

#[test]
fn unpack_round_trips() {
    let dir = built(&BASIC);
    let out = tempfile::tempdir().expect("tmp");
    let path = out.path().join("a.ntz");
    pack_to(dir.path(), &path, &[]);
    let target = out.path().join("new/folder");
    unpack(&path, &target).expect("unpack");
    let mut expected: BTreeMap<_, _> = tree(dir.path());
    expected.remove("Indeks.csv"); // a package does not carry it
    assert_eq!(tree(&target), expected);
    let report = check_dir(&target);
    assert!(
        report.errors.is_empty() && report.warnings.is_empty(),
        "{report:?}"
    );
    // An existing empty folder is fine too.
    let empty = out.path().join("empty");
    fs::create_dir(&empty).expect("mkdir");
    unpack(&path, &empty).expect("unpack");
    assert_eq!(tree(&empty), expected);
}

#[test]
fn unpack_refuses_unsafe_names_and_a_full_folder() {
    let scratch = tempfile::tempdir().expect("tmp");
    let bad_names = [
        "/abs.pdf",
        "../escape.pdf",
        "a/../../escape.pdf",
        "a\\b.pdf",
        "C:/drive.pdf",
        "c:evil.pdf",
        "a/C:evil.pdf",
        "a/./x.pdf",
        "a//x.pdf",
    ];
    for (i, bad) in bad_names.iter().enumerate() {
        let bytes = zip_of(&[("ok.pdf", b"fine"), (bad, b"evil")]);
        let package = zip_file(scratch.path(), &format!("p{i}.ntz"), &bytes);
        let target = scratch.path().join(format!("t{i}"));
        let err = unpack(&package, &target).expect_err(bad);
        assert!(err.to_string().contains("unsafe"), "{bad}: {err}");
        assert!(!target.exists(), "{bad}: nothing is written");
    }
    assert!(!scratch.path().join("escape.pdf").exists());

    // A colon in the middle of a title is fine.
    let colon = zip_file(
        scratch.path(),
        "colon.ntz",
        &zip_of(&[("sub/Psalm 18: Ty słyszysz.pdf", b"ok")]),
    );
    let target = scratch.path().join("tc");
    unpack(&colon, &target).expect("a colon is allowed");
    assert!(target.join("sub/Psalm 18: Ty słyszysz.pdf").is_file());

    // A symlink.
    let mut zip = ZipWriter::new(Cursor::new(Vec::new()));
    zip.start_file(
        "ok.pdf",
        SimpleFileOptions::default().compression_method(CompressionMethod::Stored),
    )
    .expect("start");
    zip.write_all(b"fine").expect("write");
    zip.add_symlink("link.pdf", "/etc/passwd", SimpleFileOptions::default())
        .expect("symlink");
    let package = zip_file(
        scratch.path(),
        "link.ntz",
        &zip.finish().expect("finish").into_inner(),
    );
    let target = scratch.path().join("tl");
    assert!(unpack(&package, &target).is_err());
    assert!(!target.exists());

    // A duplicate: two names of the same length, one patched into the other.
    let bytes = zip_of(&[("aa.pdf", b"one"), ("ab.pdf", b"two")]);
    let patched = replace_all(&bytes, b"ab.pdf", b"aa.pdf");
    let package = zip_file(scratch.path(), "dup.ntz", &patched);
    let target = scratch.path().join("td");
    let err = unpack(&package, &target).expect_err("duplicate");
    assert!(err.to_string().contains("twice"), "{err}");
    assert!(!target.exists());

    // A folder that has something in it.
    let good = zip_file(scratch.path(), "good.ntz", &zip_of(&[("a.pdf", b"x")]));
    let full = scratch.path().join("full");
    fs::create_dir(&full).expect("mkdir");
    fs::write(full.join("mine.txt"), b"mine").expect("write");
    assert!(unpack(&good, &full).is_err());
    assert_eq!(fs::read(full.join("mine.txt")).expect("mine"), b"mine");
    assert!(!full.join("a.pdf").exists());
}

fn replace_all(bytes: &[u8], from: &[u8], to: &[u8]) -> Vec<u8> {
    assert_eq!(from.len(), to.len());
    let mut out = bytes.to_vec();
    let mut i = 0;
    while i + from.len() <= out.len() {
        if &out[i..i + from.len()] == from {
            out[i..i + from.len()].copy_from_slice(to);
            i += from.len();
        } else {
            i += 1;
        }
    }
    out
}

/// Sets the uncompressed size field of every local and central header of `bytes`.
fn declare_size(bytes: &[u8], size: u32) -> Vec<u8> {
    let mut out = bytes.to_vec();
    for i in 0..out.len().saturating_sub(30) {
        let offset = match out[i..i + 4] {
            [0x50, 0x4b, 0x03, 0x04] => 22,
            [0x50, 0x4b, 0x01, 0x02] => 24,
            _ => continue,
        };
        out[i + offset..i + offset + 4].copy_from_slice(&size.to_le_bytes());
    }
    out
}

#[test]
fn unpack_stops_at_the_declared_size() {
    let scratch = tempfile::tempdir().expect("tmp");
    let mut zip = ZipWriter::new(Cursor::new(Vec::new()));
    zip.start_file(
        "big.pdf",
        SimpleFileOptions::default().compression_method(CompressionMethod::Deflated),
    )
    .expect("start");
    zip.write_all(&vec![0u8; 200_000]).expect("write");
    let bytes = zip.finish().expect("finish").into_inner();
    let package = zip_file(scratch.path(), "bomb.ntz", &declare_size(&bytes, 10));
    let target = scratch.path().join("t");
    let err = unpack(&package, &target)
        .expect_err("more than declared")
        .to_string();
    // The zip crate or `copy_declared` stops it; either way it names the entry and the declared size.
    assert!(err.contains("big.pdf") && err.contains("declare"), "{err}");
    assert!(!target.exists(), "what the run created is removed");
    // The honest package is fine.
    let ok = zip_file(scratch.path(), "ok.ntz", &bytes);
    unpack(&ok, &scratch.path().join("t2")).expect("honest");
}

#[test]
fn a_failed_unpack_removes_only_what_it_created() {
    let scratch = tempfile::tempdir().expect("tmp");
    let mut zip = ZipWriter::new(Cursor::new(Vec::new()));
    let stored = SimpleFileOptions::default().compression_method(CompressionMethod::Stored);
    zip.start_file("a/first.pdf", stored).expect("start");
    zip.write_all(b"first").expect("write");
    zip.start_file(
        "z.pdf",
        SimpleFileOptions::default().compression_method(CompressionMethod::Deflated),
    )
    .expect("start");
    zip.write_all(&vec![0u8; 100_000]).expect("write");
    let bytes = declare_size(&zip.finish().expect("finish").into_inner(), 10);
    let package = zip_file(scratch.path(), "p.ntz", &bytes);
    // The folder exists and is empty: it stays, and its content goes.
    let target = scratch.path().join("t");
    fs::create_dir(&target).expect("mkdir");
    assert!(unpack(&package, &target).is_err());
    assert!(target.is_dir());
    assert_eq!(fs::read_dir(&target).expect("list").count(), 0);
}

#[test]
fn check_reports_each_error_and_warning_of_the_spec() {
    // Error: a row without a PDF.
    let dir = library(&[
        ("1 - A.pdf", "pdf"),
        ("Indeks.csv", "ID,Nazwa pliku\n1,1 - A.pdf\n7,gone.pdf\n"),
    ]);
    let report = check_dir(dir.path());
    assert!(
        has(&report.errors, "row without a PDF: \"gone.pdf\""),
        "{report:?}"
    );

    // Error: duplicate numbers.
    let dir = library(&[("5 - A.pdf", "a"), ("005 - B.pdf", "b")]);
    assert!(has(&check_dir(dir.path()).errors, "number 5 used by"));

    // Error: an invalid layout, in notae.json and in library.json.
    let dir = library(&[
        ("1 - A.pdf", "a"),
        (
            "notae.json",
            r#"{"sections":[{"from":1,"to":9,"name":"a"},{"from":5,"to":20,"name":"b"}]}"#,
        ),
    ]);
    assert!(has(&check_dir(dir.path()).errors, "notae.json"));
    let dir = built(&[("1 - A.pdf", "a")]);
    let path = dir.path().join(".notae/library.json");
    let mut value: serde_json::Value =
        serde_json::from_str(&fs::read_to_string(&path).expect("read")).expect("json");
    value["layout"] = serde_json::json!({"scrollbar_step": 500});
    fs::write(&path, value.to_string()).expect("write");
    assert!(has(&check_dir(dir.path()).errors, "layout"));

    // Error: page sets, one filled in only, and one past the end.
    let dir = library(&[
        ("1 - A.pdf", "a"),
        (
            "Indeks.csv",
            "ID,Nazwa pliku,Strony chorałowe\n1,1 - A.pdf,1-2\n",
        ),
    ]);
    assert!(has(&check_dir(dir.path()).errors, "Strony współczesne"));
    let dir = library(&[
        ("1 - A.pdf", "a"),
        (
            "Indeks.csv",
            "ID,Nazwa pliku,Strony chorałowe,Strony współczesne\n1,1 - A.pdf,1-2,3-9\n",
        ),
    ]);
    assert!(has(&check_dir(dir.path()).errors, "past the end"));
    // The same in a built library's page sets.
    let dir = built(&[("1 - A.pdf", "a")]);
    let path = dir.path().join(".notae/library.json");
    let mut value: serde_json::Value =
        serde_json::from_str(&fs::read_to_string(&path).expect("read")).expect("json");
    value["scores"][0]["chant_pages"] = serde_json::json!([[1, 2]]);
    value["scores"][0]["modern_pages"] = serde_json::json!([[3, 9]]);
    fs::write(&path, value.to_string()).expect("write");
    assert!(has(&check_dir(dir.path()).errors, "past the end"));

    // A notation or a split that is not one.
    value["scores"][0]["notation"] = serde_json::json!("chant");
    value["scores"][0]["modern_from_page"] = serde_json::json!(-1);
    fs::write(&path, value.to_string()).expect("write");
    let report = check_dir(dir.path());
    assert!(has(&report.errors, "\"1 - A.pdf\": notation"), "{report:?}");
    assert!(
        has(&report.errors, "\"1 - A.pdf\": modern_from_page"),
        "{report:?}"
    );

    // Error: unsafe names in an archive.
    let scratch = tempfile::tempdir().expect("tmp");
    let package = zip_file(
        scratch.path(),
        "bad.zip",
        &zip_of(&[("ok.pdf", b"a"), ("../x.pdf", b"b")]),
    );
    let report = check_with(&package, &FakeFonts, &FakePages(4)).expect("check");
    assert!(has(&report.errors, "unsafe"), "{report:?}");

    // Error: a sidecar that does not match its files.
    let dir = built(&[("1 - A.pdf", "a"), ("2 - B.pdf", "b"), ("3 - C.pdf", "c")]);
    write(dir.path(), &[("1 - A.pdf", "changed")]);
    fs::remove_file(dir.path().join("2 - B.pdf")).expect("rm");
    write(dir.path(), &[("4 - D.pdf", "new")]);
    let report = check_dir(dir.path());
    assert!(
        has(&report.errors, "\"1 - A.pdf\": does not match"),
        "{report:?}"
    );
    assert!(
        has(&report.errors, "\"2 - B.pdf\": listed in"),
        "{report:?}"
    );
    assert!(has(&report.errors, "\"4 - D.pdf\": not in"), "{report:?}");

    // Warning: a PDF without a row.
    let dir = library(&[
        ("1 - A.pdf", "a"),
        ("2 - B.pdf", "b"),
        ("Indeks.csv", "ID,Nazwa pliku\n1,1 - A.pdf\n"),
    ]);
    let report = check_dir(dir.path());
    assert!(report.errors.is_empty(), "{report:?}");
    assert!(has(&report.warnings, "\"2 - B.pdf\": no row"), "{report:?}");

    // Warning: a page in neither set (four pages, sets cover 1-3 and 2).
    let dir = library(&[
        ("1 - A.pdf", "a"),
        (
            "Indeks.csv",
            "ID,Nazwa pliku,Strony chorałowe,Strony współczesne\n1,1 - A.pdf,1-2,2-3\n",
        ),
    ]);
    let report = check_dir(dir.path());
    assert!(report.errors.is_empty(), "{report:?}");
    assert!(has(&report.warnings, "neither set: 4"), "{report:?}");

    // Warning: a missing thumbnail.
    let dir = built(&[("1 - A.pdf", "a")]);
    let thumbs = dir.path().join(".notae/thumbnails");
    for item in fs::read_dir(&thumbs).expect("list") {
        fs::remove_file(item.expect("item").path()).expect("rm");
    }
    let report = check_dir(dir.path());
    assert!(report.errors.is_empty(), "{report:?}");
    assert!(has(&report.warnings, "thumbnail"), "{report:?}");

    // Warning: a font with no Unicode map; and a missing pdffonts is one warning.
    let dir = built(&[("1 - A.pdf", "nounicode"), ("2 - B.pdf", "b")]);
    let report = check_dir(dir.path());
    assert!(report.errors.is_empty(), "{report:?}");
    assert!(
        has(&report.warnings, "1 score has fonts with no Unicode map"),
        "{report:?}"
    );
    let report = check_with(dir.path(), &NoFonts, &FakePages(4)).expect("check");
    let named: Vec<_> = report
        .warnings
        .iter()
        .filter(|w| w.contains("pdffonts"))
        .collect();
    assert_eq!(named.len(), 1, "{report:?}");
}

#[test]
fn check_works_on_a_packed_archive_without_unpacking_it() {
    let dir = built(&[("1 - A.pdf", "nounicode"), ("2 - B.pdf", "b")]);
    let out = tempfile::tempdir().expect("tmp");
    let path = out.path().join("a.ntz");
    pack_to(dir.path(), &path, &[]);
    let report = check_with(&path, &FakeFonts, &FakePages(4)).expect("check");
    assert!(report.errors.is_empty(), "{report:?}");
    assert!(
        has(&report.warnings, "fonts with no Unicode map"),
        "{report:?}"
    );
    // Damage a stored PDF: its hash no longer matches.
    let bytes = replace_all(&fs::read(&path).expect("read"), b"nounicode", b"nounicodX");
    let hurt = zip_file(out.path(), "hurt.ntz", &bytes);
    let report = check_with(&hurt, &FakeFonts, &FakePages(4)).expect("check");
    assert!(!report.errors.is_empty(), "{report:?}");
}

#[test]
fn check_of_a_plain_zip_without_a_sidecar_is_clean() {
    let scratch = tempfile::tempdir().expect("tmp");
    let package = zip_file(
        scratch.path(),
        "plain.zip",
        &zip_of(&[("001 - Alpha.pdf", b"a"), ("sub/002 - Beta.pdf", b"b")]),
    );
    let report = check_with(&package, &FakeFonts, &FakePages(4)).expect("check");
    assert!(
        report.errors.is_empty() && report.warnings.is_empty(),
        "{report:?}"
    );
    // So is a folder that was never built.
    let dir = library(&BASIC);
    let report = check_dir(dir.path());
    assert!(
        report.errors.is_empty() && report.warnings.is_empty(),
        "{report:?}"
    );
}

fn notae(args: &[&Path]) -> (Option<i32>, String) {
    let output = Command::new(env!("CARGO_BIN_EXE_notae"))
        .args(args)
        .output()
        .expect("run notae");
    (
        output.status.code(),
        String::from_utf8_lossy(&output.stderr).into_owned(),
    )
}

#[test]
fn exit_codes_are_0_for_warnings_and_1_for_errors() {
    let clean = built(&BASIC);
    let (code, _) = notae(&[Path::new("check"), clean.path()]);
    assert_eq!(code, Some(0));

    let bad = library(&[
        ("1 - A.pdf", "a"),
        ("Indeks.csv", "ID,Nazwa pliku\n7,gone.pdf\n"),
    ]);
    let (code, stderr) = notae(&[Path::new("check"), bad.path()]);
    assert_eq!(code, Some(1), "{stderr}");
    assert!(stderr.contains("row without a PDF"), "{stderr}");

    let out = bad.path().join("x.ntz");
    let (code, _) = notae(&[Path::new("pack"), bad.path(), Path::new("-o"), &out]);
    assert_eq!(code, Some(1));
    assert!(!out.exists());

    let out = clean.path().join("x.ntz");
    let (code, stderr) = notae(&[Path::new("pack"), clean.path(), Path::new("-o"), &out]);
    assert_eq!(code, Some(0), "{stderr}");
    let elsewhere = tempfile::tempdir().expect("tmp");
    let target = elsewhere.path().join("unpacked");
    let (code, _) = notae(&[Path::new("unpack"), &out, &target]);
    assert_eq!(code, Some(0));
    let (code, _) = notae(&[Path::new("unpack"), &out, clean.path()]);
    assert_eq!(code, Some(1), "a full folder is refused");

    let (code, _) = notae(&[
        Path::new("pack"),
        clean.path(),
        Path::new("-o"),
        &out,
        Path::new("--exclude"),
        Path::new("9-1"),
    ]);
    assert_ne!(code, Some(0));
}

#[test]
fn read_entry_text_is_what_was_packed() {
    // The sidecar inside a package is the one library.json wrote, byte for byte.
    let dir = built(&BASIC);
    let out = tempfile::tempdir().expect("tmp");
    let path = out.path().join("a.ntz");
    pack_to(dir.path(), &path, &[]);
    let mut archive = ZipArchive::new(fs::File::open(&path).expect("open")).expect("zip");
    let mut text = String::new();
    archive
        .by_name(".notae/library.json")
        .expect("entry")
        .read_to_string(&mut text)
        .expect("read");
    assert_eq!(
        text,
        fs::read_to_string(dir.path().join(".notae/library.json")).expect("file")
    );
}

// ---- fix round 1 ----

use std::os::unix::fs::symlink;

fn sidecar_edit(dir: &Path, edit: impl FnOnce(&mut serde_json::Value)) {
    let path = dir.join(".notae/library.json");
    let mut value: serde_json::Value =
        serde_json::from_str(&fs::read_to_string(&path).expect("read")).expect("json");
    edit(&mut value);
    fs::write(&path, value.to_string()).expect("write");
}

fn sha_of(dir: &Path, name: &str) -> String {
    sidecar(dir)
        .scores
        .iter()
        .find(|s| s.path == name)
        .map(|s| s.sha256.clone())
        .expect("entry")
}

#[test]
fn check_reads_the_index_beside_a_library_json() {
    let dir = built(&[("1 - A.pdf", "a"), ("2 - B.pdf", "b")]);
    write(
        dir.path(),
        &[("Indeks.csv", "ID,Nazwa pliku\n1,1 - A.pdf\n1,2 - B.pdf\n")],
    );
    let report = check_dir(dir.path());
    assert!(has(&report.errors, "number 1 used by"), "{report:?}");

    let dir = built(&[("1 - A.pdf", "a")]);
    write(
        dir.path(),
        &[(
            "Indeks.csv",
            "ID,Nazwa pliku,Strony chorałowe,Strony współczesne\n1,1 - A.pdf,1-2,9-9\n",
        )],
    );
    let report = check_dir(dir.path());
    assert!(has(&report.errors, "past the end"), "{report:?}");
}

#[test]
fn check_says_to_build_again_when_the_index_or_layout_changed() {
    let dir = built(&[("1 - A.pdf", "a")]);
    let clean = check_dir(dir.path());
    assert!(clean.errors.is_empty(), "{clean:?}");
    write(
        dir.path(),
        &[(
            "Indeks.csv",
            "ID,Tytuł,Nazwa pliku\n1,New title,1 - A.pdf\n",
        )],
    );
    let report = check_dir(dir.path());
    assert!(has(&report.errors, "notae build"), "{report:?}");

    let dir = built(&[("1 - A.pdf", "a")]);
    write(dir.path(), &[("notae.json", r#"{"name":"New"}"#)]);
    let report = check_dir(dir.path());
    assert!(has(&report.errors, "notae build"), "{report:?}");
}

#[test]
fn exclude_keeps_a_section_it_did_not_touch() {
    let layout = r#"{"sections":[
        {"from":300,"to":399,"name":"Keep"},
        {"from":600,"to":699,"name":"Gone"},
        {"from":1000,"to":1099,"name":"No scores"}]}"#;
    let dir = built(&[
        ("310 - Keep.pdf", "k"),
        ("650 - Out.pdf", "o"),
        ("notae.json", layout),
    ]);
    let out = tempfile::tempdir().expect("tmp");
    let path = out.path().join("a.ntz");
    let report = pack_to(dir.path(), &path, &[(600, 699)]);
    assert!(report.errors.is_empty(), "{:?}", report.errors);
    let target = out.path().join("t");
    unpack(&path, &target).expect("unpack");
    let layout = sidecar(&target).layout().expect("ok").expect("some");
    let names: Vec<_> = layout.sections.iter().map(|s| s.name.as_str()).collect();
    assert_eq!(names, ["Keep", "No scores"]);
}

#[test]
fn a_listed_path_that_is_not_a_score_is_an_error_and_is_not_packed() {
    let outside = tempfile::tempdir().expect("tmp");
    fs::write(outside.path().join("secret.pdf"), "secret").expect("write");
    let template = sidecar(built(&[("1 - A.pdf", "a")]).path()).scores[0].clone();
    for listed in ["sources/s.pdf", "Indeks.csv", "link.pdf"] {
        let again = built(&[("1 - A.pdf", "a")]);
        if listed == "sources/s.pdf" {
            write(again.path(), &[("sources/s.pdf", "source")]);
        }
        if listed == "link.pdf" {
            symlink(
                outside.path().join("secret.pdf"),
                again.path().join("link.pdf"),
            )
            .expect("link");
        }
        sidecar_edit(again.path(), |v| {
            let mut extra = serde_json::to_value(&template).expect("value");
            let content = fs::read(again.path().join(listed)).expect("listed file");
            extra["path"] = serde_json::json!(listed);
            extra["number"] = serde_json::Value::Null;
            extra["size"] = serde_json::json!(content.len());
            extra["sha256"] = serde_json::json!(
                sha2::Sha256::digest(&content)
                    .iter()
                    .map(|b| format!("{b:02x}"))
                    .collect::<String>()
            );
            v["scores"].as_array_mut().expect("scores").push(extra);
        });
        let report = check_dir(again.path());
        assert!(has(&report.errors, "not a score"), "{listed}: {report:?}");
        let out = tempfile::tempdir().expect("tmp");
        let path = out.path().join("a.ntz");
        let report = pack_to(again.path(), &path, &[]);
        assert!(!report.errors.is_empty(), "{listed}");
        assert!(!path.exists(), "{listed}");
    }
}

#[test]
fn only_chant_and_modern_pdfs_come_from_a_notation_folder() {
    let dir = built(&[("1 - A.pdf", "a")]);
    let sha = sha_of(dir.path(), "1 - A.pdf");
    let folder = format!(".notae/notation/{sha}");
    write(
        dir.path(),
        &[
            (&format!("{folder}/chant.pdf"), "c"),
            (&format!("{folder}/modern.pdf"), "m"),
            (&format!("{folder}/other.txt"), "x"),
            (&format!("{folder}/deeper/chant.pdf"), "x"),
        ],
    );
    let out = tempfile::tempdir().expect("tmp");
    let path = out.path().join("a.ntz");
    let packed = || {
        let report = pack_to(dir.path(), &path, &[]);
        assert!(report.errors.is_empty(), "{:?}", report.errors);
        let names = entries(&path).into_iter();
        names.filter(|n| n.contains("notation")).collect::<Vec<_>>()
    };
    assert!(packed().is_empty(), "library.json lists none");
    let chant = format!("{folder}/chant.pdf");
    let modern = format!("{folder}/modern.pdf");
    sidecar_edit(dir.path(), |json| {
        json["scores"][0]["notation"] = serde_json::json!({ "modern": "ab" });
    });
    assert_eq!(packed(), std::slice::from_ref(&modern));
    sidecar_edit(dir.path(), |json| {
        json["scores"][0]["notation"] = serde_json::json!({ "chant": "ab", "modern": "ab" });
    });
    assert_eq!(packed(), [chant, modern]);
}

#[test]
fn a_package_never_brings_sources() {
    let dir = tempfile::tempdir().expect("tmp");
    for name in [
        "sources/1 - A.tex",
        "Sources/gr/x.ly",
        "sources/",
        "sources./x.ly",
        "SOURCES . ./x.ly",
        "sources ",
    ] {
        let zip = zip_file(
            dir.path(),
            "a.ntz",
            &zip_of(&[("1 - A.pdf", b"a"), (name, b"")]),
        );
        let folder = dir.path().join("lib");
        let error = unpack(&zip, &folder).expect_err(name).to_string();
        assert!(error.contains(&format!("{name:?}")), "{error}");
        assert!(!folder.exists(), "{name}");
    }
    // So pack does not write one that unpack refuses.
    let dir = built(&[("Sources/1 - A.pdf", "a")]);
    let path = dir.path().join("a.ntz");
    let report = pack_to(dir.path(), &path, &[]);
    assert!(has(&report.errors, "Sources/1 - A.pdf"), "{report:?}");
    assert!(!path.exists());
}

#[test]
fn check_refuses_a_package_with_sources_as_unpack_does() {
    let dir = library(&[("1 - A.pdf", "a"), ("sources/1 - A.ly", "ly")]);
    assert!(check_dir(dir.path()).errors.is_empty(), "a folder has them");
    for name in ["sources/1 - A.ly", "Sources./x.ly"] {
        let zip = zip_file(
            dir.path(),
            "a.ntz",
            &zip_of(&[("1 - A.pdf", b"a"), (name, b"")]),
        );
        let report = check_with(&zip, &FakeFonts, &FakePages(4)).expect("check");
        let problem = format!("unsafe name {name:?}: a package must not bring sources/");
        assert_eq!(report.errors, [problem.as_str()]);
        let error = unpack(&zip, &dir.path().join("lib")).expect_err(name);
        assert!(error.to_string().contains(&problem), "{error}");
    }
}

/// A library of one score with this value in a column for page sets or the start of the modern
/// notation, and its sidecar with the fields `entry`.
fn with_pages(columns: &str, cells: &str, entry: serde_json::Value) -> [tempfile::TempDir; 2] {
    let csv = format!("ID,Nazwa pliku,{columns}\n1,1 - A.pdf,{cells}\n");
    let index = library(&[("1 - A.pdf", "a"), ("Indeks.csv", &csv)]);
    let sidecar = built(&[("1 - A.pdf", "a")]);
    fs::remove_file(sidecar.path().join("Indeks.csv")).expect("remove");
    sidecar_edit(sidecar.path(), |value| {
        for (key, field) in entry.as_object().expect("object") {
            value["scores"][0][key] = field.clone();
        }
    });
    [index, sidecar]
}

#[test]
fn check_finds_a_modern_start_the_viewer_ignores() {
    let column = "Zapis współczesny od strony";
    for (page, problem) in [(1, true), (2, false), (4, false), (5, true)] {
        let entry = serde_json::json!({ "modern_from_page": page });
        for dir in with_pages(column, &page.to_string(), entry) {
            let expected =
                format!("\"1 - A.pdf\": {column}: page {page} is not from 2 to the last (4 pages)");
            let expected = problem.then_some(expected);
            assert_eq!(check_dir(dir.path()).errors, Vec::from_iter(expected));
        }
    }
    // Page sets win over it.
    let entry = serde_json::json!({
        "modern_from_page": 9, "chant_pages": [[1, 2]], "modern_pages": [[2, 4]]
    });
    let columns = format!("{column},Strony chorałowe,Strony współczesne");
    for dir in with_pages(&columns, "9,1-2,2-4", entry) {
        assert_eq!(check_dir(dir.path()).errors, [""; 0]);
    }
}

#[test]
fn check_finds_a_page_set_too_long_for_the_viewer() {
    for (times, problem) in [(2500, false), (2501, true)] {
        let columns = "Strony chorałowe,Strony współczesne";
        let cells = format!("\"{}\",1", vec!["1-4"; times].join(","));
        let entry = serde_json::json!({
            "chant_pages": vec![[1, 4]; times], "modern_pages": [[1, 1]]
        });
        for dir in with_pages(columns, &cells, entry) {
            let expected = "\"1 - A.pdf\": Strony chorałowe: over 10000 pages, repeats counted";
            let expected = problem.then(|| expected.to_owned());
            assert_eq!(check_dir(dir.path()).errors, Vec::from_iter(expected));
        }
    }
}

/// PDFs that both apps leave out of a library, and two they keep.
const HIDDEN: [&str; 5] = [
    ".2 - B.pdf",
    ".Trash-1000/files/2 - B.pdf",
    "Psalmy/._3 - C.pdf",
    "Psalmy/.old/3 - C.pdf",
    "__MACOSX/4 - D.pdf",
];
const SHOWN: [&str; 2] = ["1 - A.pdf", "Psalmy/__MACOSX/5 - E.pdf"];

#[test]
fn hidden_pdfs_are_not_scores_of_a_folder() {
    let files: Vec<_> = SHOWN
        .iter()
        .chain(&HIDDEN)
        .map(|name| (*name, *name))
        .collect();
    let dir = library(&files);
    notae_cli::init(dir.path()).expect("init");
    let index = fs::read_to_string(dir.path().join("Indeks.csv")).expect("index");
    let rows: Vec<_> = index.lines().skip(1).collect();
    assert_eq!(rows.len(), SHOWN.len(), "{index}");

    let report = run(dir.path(), &FakeRenderer, &FakePages(4), None).expect("build");
    assert!(report.warnings.is_empty(), "{report:?}");
    let paths: Vec<_> = sidecar(dir.path())
        .scores
        .into_iter()
        .map(|e| e.path)
        .collect();
    assert_eq!(paths, SHOWN);
    let report = check_dir(dir.path());
    assert!(
        report.errors.is_empty() && report.warnings.is_empty(),
        "{report:?}"
    );
    let out = tempfile::tempdir().expect("tmp");
    let package = out.path().join("a.ntz");
    pack_to(dir.path(), &package, &[]);
    let names = entries(&package);
    assert!(
        HIDDEN
            .iter()
            .all(|hidden| !names.iter().any(|n| n == hidden)),
        "{names:?}"
    );
}

#[test]
fn hidden_pdfs_are_not_scores_of_a_package() {
    let dir = built(&SHOWN.map(|name| (name, name)));
    let sidecar = fs::read(dir.path().join(".notae/library.json")).expect("read");
    let mut files: Vec<(&str, &[u8])> = vec![(".notae/library.json", &sidecar)];
    files.extend(
        SHOWN
            .iter()
            .chain(&HIDDEN)
            .map(|name| (*name, name.as_bytes())),
    );
    let package = zip_file(dir.path(), "a.zip", &zip_of(&files));
    let report = check_with(&package, &FakeFonts, &FakePages(4)).expect("check");
    assert_eq!(report.errors, [""; 0]);
}

#[test]
fn a_folder_of_hidden_pdfs_is_not_a_library() {
    for name in HIDDEN {
        let dir = library(&[(name, "x")]);
        let error = check_with(dir.path(), &FakeFonts, &FakePages(4)).expect_err(name);
        assert!(error.to_string().contains("is not a library"), "{error}");
    }
}

#[test]
fn names_that_conflict_are_refused_by_check_and_unpack() {
    let scratch = tempfile::tempdir().expect("tmp");
    type Case<'a> = (&'a str, Vec<(&'a str, &'a [u8])>);
    let cases: Vec<Case> = vec![
        (
            "file as folder",
            vec![("x.pdf", b"a"), ("x.pdf/y.pdf", b"b")],
        ),
        ("folder then file", vec![("x.pdf/", b""), ("x.pdf", b"b")]),
        ("nul", vec![("a\0b.pdf", b"a")]),
        ("newline", vec![("a\nb.pdf", b"a")]),
        ("escape", vec![("a\u{1b}[2Jb.pdf", b"a")]),
        ("same lowercase", vec![("A.pdf", b"a"), ("a.pdf", b"b")]),
        (
            "folder in other case",
            vec![("x.pdf", b"a"), ("X.pdf/y.pdf", b"b")],
        ),
    ];
    for (i, (what, entries)) in cases.iter().enumerate() {
        let package = zip_file(scratch.path(), &format!("c{i}.ntz"), &zip_of(entries));
        let report = check_with(&package, &FakeFonts, &FakePages(4)).expect("check");
        assert!(!report.errors.is_empty(), "{what}: check");
        let target = scratch.path().join(format!("t{i}"));
        assert!(unpack(&package, &target).is_err(), "{what}: unpack");
        assert!(!target.exists(), "{what}: nothing written");
    }
}

#[test]
fn a_package_over_the_limits_is_refused_before_anything_is_read() {
    let scratch = tempfile::tempdir().expect("tmp");
    // One entry that declares more than 1 GiB.
    let bytes = declare_size(&zip_of(&[("big.pdf", b"x")]), 0x8000_0000);
    let package = zip_file(scratch.path(), "big.ntz", &bytes);
    let report = check_with(&package, &FakeFonts, &FakePages(4)).expect("check");
    assert!(has(&report.errors, "limit"), "{report:?}");
    let target = scratch.path().join("t");
    assert!(unpack(&package, &target).is_err());
    assert!(!target.exists());

    // Nine entries of 1 GiB each are over 8 GiB in all.
    let names: Vec<String> = (0..9).map(|i| format!("{i}.pdf")).collect();
    let list: Vec<(&str, &[u8])> = names.iter().map(|n| (n.as_str(), &b"x"[..])).collect();
    let bytes = declare_size(&zip_of(&list), 1 << 30);
    let package = zip_file(scratch.path(), "total.ntz", &bytes);
    let report = check_with(&package, &FakeFonts, &FakePages(4)).expect("check");
    assert!(has(&report.errors, "limit"), "{report:?}");

    // More than 100 000 entries.
    let names: Vec<String> = (0..100_001).map(|i| format!("{i}.pdf")).collect();
    let list: Vec<(&str, &[u8])> = names.iter().map(|n| (n.as_str(), &b""[..])).collect();
    let package = zip_file(scratch.path(), "many.ntz", &zip_of(&list));
    let report = check_with(&package, &FakeFonts, &FakePages(4)).expect("check");
    assert!(has(&report.errors, "limit"), "{report:?}");

    // Metadata that declares more than 64 MiB is not read into memory.
    let bytes = declare_size(&zip_of(&[(".notae/library.json", b"{}")]), 70_000_000);
    let package = zip_file(scratch.path(), "meta.ntz", &bytes);
    let report = check_with(&package, &FakeFonts, &FakePages(4)).expect("check");
    assert!(has(&report.errors, "limit"), "{report:?}");
}

#[test]
fn symlinks_among_what_would_be_packed_are_errors() {
    let outside = tempfile::tempdir().expect("tmp");
    fs::write(outside.path().join("o.png"), "outside").expect("write");
    // A thumbnail that is a link.
    let dir = built(&[("1 - A.pdf", "a")]);
    let sha = sha_of(dir.path(), "1 - A.pdf");
    let thumb = dir.path().join(format!(".notae/thumbnails/{sha}.png"));
    fs::remove_file(&thumb).expect("rm");
    symlink(outside.path().join("o.png"), &thumb).expect("link");
    let report = check_dir(dir.path());
    assert!(has(&report.errors, "symbolic link"), "{report:?}");
    let out = tempfile::tempdir().expect("tmp");
    let path = out.path().join("a.ntz");
    let report = pack_to(dir.path(), &path, &[]);
    assert!(has(&report.errors, "symbolic link"), "{report:?}");
    assert!(!path.exists());

    // The thumbnails folder, and a notation file, are links.
    let dir = built(&[("1 - A.pdf", "a")]);
    let moved = dir.path().join(".notae/real");
    fs::rename(dir.path().join(".notae/thumbnails"), &moved).expect("mv");
    symlink(&moved, dir.path().join(".notae/thumbnails")).expect("link");
    assert!(has(&check_dir(dir.path()).errors, "symbolic link"));
    let dir = built(&[("1 - A.pdf", "a")]);
    let sha = sha_of(dir.path(), "1 - A.pdf");
    let folder = dir.path().join(format!(".notae/notation/{sha}"));
    fs::create_dir_all(&folder).expect("mkdir");
    symlink(outside.path().join("o.png"), folder.join("chant.pdf")).expect("link");
    assert!(has(&check_dir(dir.path()).errors, "symbolic link"));

    // The library folder itself may be a link.
    let dir = built(&[("1 - A.pdf", "a")]);
    let holder = tempfile::tempdir().expect("tmp");
    let link = holder.path().join("lib");
    symlink(dir.path(), &link).expect("link");
    let out = holder.path().join("a.ntz");
    let report = pack_to(&link, &out, &[]);
    assert!(report.errors.is_empty(), "{:?}", report.errors);
    assert!(out.exists());
}

#[test]
fn a_wrong_version_and_a_path_listed_twice_are_errors() {
    let dir = built(&[("1 - A.pdf", "a")]);
    sidecar_edit(dir.path(), |v| v["version"] = serde_json::json!(2));
    let report = check_dir(dir.path());
    assert!(has(&report.errors, "version"), "{report:?}");

    let dir = built(&[("1 - A.pdf", "a")]);
    sidecar_edit(dir.path(), |v| {
        let first = v["scores"][0].clone();
        v["scores"].as_array_mut().expect("scores").push(first);
    });
    let report = check_dir(dir.path());
    assert!(has(&report.errors, "listed twice"), "{report:?}");
}

#[test]
fn a_folder_with_no_sidecar_gets_the_name_checks_too() {
    let dir = library(&[("1 - A.pdf", "a"), ("b\\c.pdf", "b"), ("d\ne.pdf", "c")]);
    let report = check_dir(dir.path());
    let unsafe_count = report
        .errors
        .iter()
        .filter(|e| e.contains("unsafe name"))
        .count();
    assert_eq!(unsafe_count, 2, "{report:?}");
}

#[test]
fn csv_errors_from_an_archive_name_the_file_not_a_temporary_path() {
    let scratch = tempfile::tempdir().expect("tmp");
    let package = zip_file(
        scratch.path(),
        "p.zip",
        &zip_of(&[("1 - A.pdf", b"a"), ("Indeks.csv", b"ID,Tytul\n1,x\n")]),
    );
    let report = check_with(&package, &FakeFonts, &FakePages(4)).expect("check");
    assert!(has(&report.errors, "Indeks.csv"), "{report:?}");
    assert!(
        !report.errors.iter().any(|e| e.contains("notae-check")),
        "{report:?}"
    );
}

#[test]
fn names_in_messages_cannot_fake_output() {
    // A score whose name has a line break and an escape, with a catalogue that lacks it.
    let dir = library(&[
        ("1 - A.pdf", "a"),
        ("Indeks.csv", "ID,Nazwa pliku\n1,1 - A.pdf\n"),
    ]);
    fs::write(dir.path().join("2 - B\nerror: fake.pdf"), "b").expect("write");
    let report = check_dir(dir.path());
    assert!(!report.warnings.is_empty() || !report.errors.is_empty());
    for line in report.warnings.iter().chain(&report.errors) {
        assert!(!line.chars().any(char::is_control), "{line:?}");
    }
}

#[cfg(unix)]
#[test]
fn a_write_failure_after_a_clean_check_leaves_the_old_output_alone() {
    use std::os::unix::fs::PermissionsExt;
    let dir = built(&BASIC);
    let out = tempfile::tempdir().expect("tmp");
    let path = out.path().join("a.ntz");
    fs::write(&path, b"old").expect("old");
    // No new file can be made beside the output.
    fs::set_permissions(out.path(), fs::Permissions::from_mode(0o555)).expect("chmod");
    let blocked = fs::File::create(out.path().join("probe")).is_err();
    let result = pack_with(dir.path(), &path, &[], &FakeFonts, &FakePages(4));
    fs::set_permissions(out.path(), fs::Permissions::from_mode(0o755)).expect("chmod");
    if blocked {
        assert!(result.is_err(), "the write failed");
        assert_eq!(fs::read(&path).expect("old"), b"old");
    }
}

#[test]
fn a_temporary_file_that_is_not_ours_is_left_alone() {
    let dir = built(&BASIC);
    let out = tempfile::tempdir().expect("tmp");
    let path = out.path().join("a.ntz");
    let taken = out
        .path()
        .join(format!(".a.ntz.{}.tmp", std::process::id()));
    fs::write(&taken, b"not ours").expect("write");
    let report = pack_to(dir.path(), &path, &[]);
    assert!(report.errors.is_empty(), "{:?}", report.errors);
    assert_eq!(fs::read(&taken).expect("kept"), b"not ours");
    assert!(path.exists());
}

// ---- fix round 2 ----

#[test]
fn a_linked_notation_folder_is_an_error_and_is_not_packed() {
    let outside = tempfile::tempdir().expect("tmp");
    fs::write(outside.path().join("chant.pdf"), "outside").expect("write");
    let dir = built(&[("1 - A.pdf", "a")]);
    let sha = sha_of(dir.path(), "1 - A.pdf");
    fs::create_dir_all(dir.path().join(".notae/notation")).expect("mkdir");
    symlink(
        outside.path(),
        dir.path().join(format!(".notae/notation/{sha}")),
    )
    .expect("link");
    let report = check_dir(dir.path());
    assert!(has(&report.errors, "symbolic link"), "{report:?}");
    let out = tempfile::tempdir().expect("tmp");
    let path = out.path().join("a.ntz");
    let report = pack_to(dir.path(), &path, &[]);
    assert!(has(&report.errors, "symbolic link"), "{report:?}");
    assert!(!path.exists());
}

#[test]
fn pack_never_writes_a_package_that_check_refuses() {
    let dir = built(&[("A.pdf", "one"), ("a.pdf", "two")]);
    let out = tempfile::tempdir().expect("tmp");
    let path = out.path().join("a.ntz");
    let report = pack_to(dir.path(), &path, &[]);
    assert!(has(&report.errors, "differ only in case"), "{report:?}");
    assert!(!path.exists(), "nothing under the output name");
    assert_eq!(
        fs::read_dir(out.path()).expect("list").count(),
        0,
        "no temporary file"
    );
}

#[test]
fn a_layout_error_in_library_json_is_one_line() {
    let dir = built(&[("1 - A.pdf", "a")]);
    sidecar_edit(dir.path(), |v| {
        v["layout"] = serde_json::json!({"sections": [{"from": 5, "to": 1, "name": "a\nb"}]});
    });
    let report = check_dir(dir.path());
    assert!(has(&report.errors, "layout"), "{report:?}");
    for line in &report.errors {
        assert!(!line.chars().any(char::is_control), "{line:?}");
    }
}

#[test]
fn a_linked_score_is_a_warning_not_a_silent_gap() {
    let outside = tempfile::tempdir().expect("tmp");
    fs::write(outside.path().join("o.pdf"), "outside").expect("write");
    let dir = library(&[("1 - A.pdf", "a")]);
    symlink(
        outside.path().join("o.pdf"),
        dir.path().join("2 - Linked.pdf"),
    )
    .expect("link");
    let report = check_dir(dir.path());
    assert!(report.errors.is_empty(), "{report:?}");
    assert!(
        has(
            &report.warnings,
            "\"2 - Linked.pdf\": is a link, not packed"
        ),
        "{report:?}"
    );
}

#[test]
fn fonts_without_unicode_are_one_warning_in_all() {
    let files: Vec<(String, &str)> = (1..=5)
        .map(|i| (format!("{i} - S.pdf"), "nounicode"))
        .collect();
    let refs: Vec<(&str, &str)> = files.iter().map(|(n, c)| (n.as_str(), *c)).collect();
    let dir = built(&refs);
    let report = check_dir(dir.path());
    let fonts: Vec<_> = report
        .warnings
        .iter()
        .filter(|w| w.contains("no Unicode map"))
        .collect();
    assert_eq!(fonts.len(), 1, "{report:?}");
    assert!(fonts[0].contains("5 scores have"), "{fonts:?}");
    assert!(fonts[0].contains("search"), "{fonts:?}");
    assert!(
        fonts[0].contains("1 - S.pdf") && fonts[0].contains("3 - S.pdf"),
        "{fonts:?}"
    );
    assert!(
        !fonts[0].contains("4 - S.pdf"),
        "only the first three: {fonts:?}"
    );
}

#[test]
fn check_finds_versions_past_the_end_unnamed_or_too_long() {
    let long = vec!["1-4"; 2501].join(",");
    for (cell, entry, expected) in [
        (
            "A: 1-2; B: 3-4".to_owned(),
            serde_json::json!([{"name": "A", "pages": [[1, 2]]}, {"name": "B", "pages": [[3, 4]]}]),
            None,
        ),
        (
            "A: 1-2; B: 3-9".to_owned(),
            serde_json::json!([{"name": "A", "pages": [[1, 2]]}, {"name": "B", "pages": [[3, 9]]}]),
            Some(
                "\"1 - A.pdf\": Wersje: version \"B\": page 9 is past the end of the PDF (4 pages)",
            ),
        ),
        (
            format!("A: {long}"),
            serde_json::json!([{"name": "A", "pages": vec![[1, 4]; 2501]}]),
            Some(
                "\"1 - A.pdf\": Wersje: version \"A\": over 10000 pages, repeats counted (4 pages)",
            ),
        ),
    ] {
        let entry = serde_json::json!({ "versions": entry });
        for dir in with_pages("Wersje", &format!("\"{cell}\""), entry.clone()) {
            let expected = expected.map(str::to_owned);
            assert_eq!(check_dir(dir.path()).errors, Vec::from_iter(expected));
        }
    }
    // A name given twice, in library.json alone: the index refuses it when read.
    let entry = serde_json::json!({ "versions": [
        {"name": "A", "pages": [[1, 2]]}, {"name": "A", "pages": [[3, 4]]}
    ]});
    let [_, sidecar] = with_pages("Wersje", "\"A: 1-2; B: 3-4\"", entry);
    let report = check_dir(sidecar.path());
    assert!(has(&report.errors, "named twice"), "{report:?}");
}

#[test]
fn check_warns_about_pages_in_no_version() {
    let entry = serde_json::json!({ "versions": [
        {"name": "A", "pages": [[1, 2]]}, {"name": "B", "pages": [[2, 3]]}
    ]});
    for dir in with_pages("Wersje", "\"A: 1-2; B: 2-3\"", entry) {
        let report = check_dir(dir.path());
        assert!(report.errors.is_empty(), "{report:?}");
        assert!(
            has(&report.warnings, "pages in no version: 4"),
            "{report:?}"
        );
    }
}
