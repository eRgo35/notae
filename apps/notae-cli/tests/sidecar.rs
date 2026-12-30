//! Tests of the sidecar tool over a fixture library and a fake renderer.

use std::cell::RefCell;
use std::fs;
use std::path::{Path, PathBuf};

use notae_cli::{PageCounter, Renderer, Report, ToolError, read_index, run as run_with};
use notae_domain::SidecarFile;
use sha2::{Digest, Sha256};

struct FakeRenderer {
    calls: RefCell<Vec<PathBuf>>,
    fail: bool,
    /// Renders this many PDFs, then fails.
    ok_budget: usize,
}

impl FakeRenderer {
    fn new() -> Self {
        Self {
            calls: RefCell::new(Vec::new()),
            fail: false,
            ok_budget: usize::MAX,
        }
    }
}

impl Renderer for FakeRenderer {
    fn render(&self, pdf: &Path, out_png: &Path) -> Result<(), String> {
        self.calls.borrow_mut().push(pdf.to_path_buf());
        if self.fail || self.calls.borrow().len() > self.ok_budget {
            return Err("boom".to_owned());
        }
        fs::write(out_png, b"png").map_err(|e| e.to_string())
    }
}

/// Every PDF has this many pages, unless it is told otherwise; counts the PDFs it is asked about.
struct FakePages {
    pages: u32,
    asked: RefCell<Vec<PathBuf>>,
}

impl FakePages {
    fn new(pages: u32) -> Self {
        Self {
            pages,
            asked: RefCell::new(Vec::new()),
        }
    }
}

impl PageCounter for FakePages {
    fn pages(&self, pdf: &Path) -> Result<u32, String> {
        self.asked.borrow_mut().push(pdf.to_path_buf());
        Ok(self.pages)
    }

    fn page_widths(&self, _pdf: &Path) -> Result<Vec<f64>, String> {
        Ok(Vec::new())
    }
}

fn run(library: &Path, renderer: &dyn Renderer) -> Result<Report, ToolError> {
    run_with(library, renderer, &FakePages::new(4), None)
}

fn fixture(dir: &Path) {
    let src = Path::new(env!("CARGO_MANIFEST_DIR")).join("tests/fixtures/library");
    for entry in fs::read_dir(src).expect("read fixture") {
        let entry = entry.expect("entry");
        fs::copy(entry.path(), dir.join(entry.file_name())).expect("copy");
    }
}

fn load(dir: &Path) -> SidecarFile {
    let json = fs::read_to_string(dir.join(".notae/library.json")).expect("library.json");
    serde_json::from_str(&json).expect("parses as SidecarFile")
}

#[test]
fn writes_library_json_from_pdfs_and_csv() {
    let dir = tempfile::tempdir().expect("tmp");
    fixture(dir.path());
    let report = run(dir.path(), &FakeRenderer::new()).expect("run");
    assert!(report.errors.is_empty() && report.warnings.is_empty());

    let file = load(dir.path());
    assert_eq!(file.version, 1);
    assert!(file.generator.starts_with("notae "));
    let paths: Vec<_> = file.scores.iter().map(|s| s.path.as_str()).collect();
    assert_eq!(paths, ["001 - Adeste Fideles.pdf", "Plain Title.pdf"]);

    let bytes = fs::read(dir.path().join("001 - Adeste Fideles.pdf")).expect("pdf");
    let e = &file.scores[0];
    assert_eq!(e.size, bytes.len() as u64);
    assert_eq!(
        e.sha256,
        Sha256::digest(&bytes)
            .iter()
            .map(|b| format!("{b:02x}"))
            .collect::<String>()
    );
    assert_eq!(e.number, Some(1));
    assert_eq!(e.title.as_deref(), Some("Adeste Fideles"));
    assert_eq!(e.composer.as_deref(), Some("Anon"));
    assert_eq!(e.tags, ["Boże Narodzenie", "Komunia"]);
    assert!(
        dir.path()
            .join(format!(".notae/thumbnails/{}.png", e.sha256))
            .is_file()
    );
}

#[test]
fn quoted_multiline_csv_and_bom_parse() {
    let dir = tempfile::tempdir().expect("tmp");
    fixture(dir.path());
    let rows = read_index(&dir.path().join("Indeks.csv")).expect("read");
    let row = &rows["001 - Adeste Fideles.pdf"];
    assert_eq!(
        row.text.as_deref(),
        Some("Line one, with comma\nline \"two\"")
    );
    run(dir.path(), &FakeRenderer::new()).expect("run");
    assert_eq!(
        load(dir.path()).scores[0].text.as_deref(),
        Some("Line one, with comma\nline \"two\"")
    );
}

#[test]
fn empty_id_gives_null_number() {
    let dir = tempfile::tempdir().expect("tmp");
    fixture(dir.path());
    // A numbered file name does not fill in the row's empty `ID`.
    fs::write(dir.path().join("009 - Numbered.pdf"), b"%PDF numbered").expect("write");
    let mut csv = fs::read_to_string(dir.path().join("Indeks.csv")).expect("csv");
    csv.push_str(",Numbered,,,,009 - Numbered.pdf,,,\n");
    fs::write(dir.path().join("Indeks.csv"), csv).expect("write csv");
    run(dir.path(), &FakeRenderer::new()).expect("run");
    let scores = load(dir.path()).scores;
    assert_eq!(scores[1].path, "009 - Numbered.pdf");
    assert_eq!(scores[1].number, None);
    let e = &scores[2];
    assert_eq!(e.number, None);
    assert_eq!(e.composer, None);
    assert!(e.tags.is_empty());
    assert_eq!(e.text, None);
}

#[test]
fn pdf_without_row_is_a_warning() {
    let dir = tempfile::tempdir().expect("tmp");
    fixture(dir.path());
    fs::write(dir.path().join("007 - Extra.pdf"), b"%PDF extra").expect("write");
    let report = run(dir.path(), &FakeRenderer::new()).expect("run");
    assert!(report.errors.is_empty());
    assert_eq!(report.warnings.len(), 1);
    let e = &load(dir.path()).scores[1];
    assert_eq!(e.path, "007 - Extra.pdf");
    assert_eq!(e.number, Some(7));
    assert_eq!(e.title.as_deref(), Some("Extra"));
    assert_eq!(e.composer, None);
}

#[test]
fn row_without_pdf_writes_nothing() {
    let dir = tempfile::tempdir().expect("tmp");
    fixture(dir.path());
    fs::remove_file(dir.path().join("Plain Title.pdf")).expect("rm");
    let renderer = FakeRenderer::new();
    let report = run(dir.path(), &renderer).expect("run");
    assert_eq!(report.errors.len(), 1);
    assert!(!dir.path().join(".notae").exists());
    assert!(renderer.calls.borrow().is_empty());
}

#[test]
fn renderer_failure_writes_nothing() {
    let dir = tempfile::tempdir().expect("tmp");
    fixture(dir.path());
    let renderer = FakeRenderer {
        fail: true,
        ..FakeRenderer::new()
    };
    let report = run(dir.path(), &renderer).expect("run");
    assert!(!report.errors.is_empty());
    assert!(!dir.path().join(".notae/library.json").exists());
}

#[test]
fn rerun_is_byte_identical_and_renders_only_missing() {
    let dir = tempfile::tempdir().expect("tmp");
    fixture(dir.path());
    run(dir.path(), &FakeRenderer::new()).expect("first");
    let first = fs::read(dir.path().join(".notae/library.json")).expect("read");

    let renderer = FakeRenderer::new();
    run(dir.path(), &renderer).expect("second");
    assert_eq!(
        fs::read(dir.path().join(".notae/library.json")).expect("read"),
        first
    );
    assert!(renderer.calls.borrow().is_empty());

    let gone = load(dir.path()).scores[1].sha256.clone();
    fs::remove_file(dir.path().join("Plain Title.pdf")).expect("rm");
    let csv = fs::read_to_string(dir.path().join("Indeks.csv")).expect("csv");
    let kept: Vec<_> = csv.lines().take(3).collect(); // header + the two-line first row
    fs::write(dir.path().join("Indeks.csv"), kept.join("\n")).expect("csv");
    run(dir.path(), &FakeRenderer::new()).expect("third");
    assert!(
        !dir.path()
            .join(format!(".notae/thumbnails/{gone}.png"))
            .exists()
    );
    assert_eq!(load(dir.path()).scores.len(), 1);
}

#[test]
fn skips_notae_sources_scans_and_other_and_leaves_old_files() {
    let dir = tempfile::tempdir().expect("tmp");
    fixture(dir.path());
    for sub in [".notae", "sources", "skany", "inne"] {
        fs::create_dir_all(dir.path().join(sub)).expect("mkdir");
    }
    fs::write(dir.path().join(".notae/old.pdf"), b"x").expect("w");
    fs::write(dir.path().join("sources/scan.pdf"), b"y").expect("w");
    fs::write(dir.path().join("skany/001 - Scan.pdf"), b"y").expect("w");
    fs::write(dir.path().join("inne/Exercises.pdf"), b"y").expect("w");
    fs::write(dir.path().join(".notae/index.sqlite"), b"sqlite").expect("w");
    let report = run(dir.path(), &FakeRenderer::new()).expect("run");
    assert!(report.warnings.is_empty());
    assert_eq!(load(dir.path()).scores.len(), 2);
    assert_eq!(
        fs::read(dir.path().join(".notae/index.sqlite")).expect("r"),
        b"sqlite"
    );
}

#[test]
fn missing_csv_is_an_error() {
    let dir = tempfile::tempdir().expect("tmp");
    fixture(dir.path());
    fs::remove_file(dir.path().join("Indeks.csv")).expect("rm");
    let report = run(dir.path(), &FakeRenderer::new()).expect("run");
    assert_eq!(report.errors.len(), 1);
    assert!(!dir.path().join(".notae").exists());
}

#[test]
fn duplicate_file_name_rows_are_an_error() {
    let dir = tempfile::tempdir().expect("tmp");
    fixture(dir.path());
    let csv = fs::read_to_string(dir.path().join("Indeks.csv")).expect("csv");
    let last = csv.lines().last().expect("row").to_owned();
    fs::write(dir.path().join("Indeks.csv"), format!("{csv}{last}\n")).expect("csv");
    let report = run(dir.path(), &FakeRenderer::new()).expect("run");
    assert_eq!(report.errors.len(), 1);
    assert!(report.errors[0].contains("duplicate"));
    assert!(!dir.path().join(".notae").exists());
}

#[test]
fn a_catalogue_number_used_twice_is_an_error() {
    let dir = tempfile::tempdir().expect("tmp");
    fixture(dir.path());
    // No row, so its number comes from the file name: 1, as Adeste Fideles' row.
    fs::copy(
        dir.path().join("001 - Adeste Fideles.pdf"),
        dir.path().join("001 - Another.pdf"),
    )
    .expect("copy");
    let report = run(dir.path(), &FakeRenderer::new()).expect("run");
    assert_eq!(report.errors.len(), 1, "{:?}", report.errors);
    assert!(report.errors[0].contains("number 1"));
    assert!(!dir.path().join(".notae").exists());
}

#[test]
fn foreign_files_in_thumbnails_survive() {
    let dir = tempfile::tempdir().expect("tmp");
    fixture(dir.path());
    let thumbs = dir.path().join(".notae/thumbnails");
    fs::create_dir_all(thumbs.join("dir.png")).expect("mkdir");
    fs::write(thumbs.join("keep.png"), b"mine").expect("w");
    let stale = format!("{}.png", "0".repeat(64));
    fs::write(thumbs.join(&stale), b"old").expect("w");
    run(dir.path(), &FakeRenderer::new()).expect("run");
    assert_eq!(fs::read(thumbs.join("keep.png")).expect("r"), b"mine");
    assert!(thumbs.join("dir.png").is_dir());
    assert!(!thumbs.join(stale).exists());
}

#[test]
fn partial_render_failure_leaves_no_trace() {
    let dir = tempfile::tempdir().expect("tmp");
    fixture(dir.path());
    let renderer = FakeRenderer {
        ok_budget: 1,
        ..FakeRenderer::new()
    };
    let report = run(dir.path(), &renderer).expect("run");
    assert_eq!(report.errors.len(), 1);
    assert!(!dir.path().join(".notae").exists());
    let names: Vec<_> = fs::read_dir(dir.path())
        .expect("ls")
        .map(|e| e.expect("e").file_name())
        .collect();
    assert_eq!(names.len(), 3, "no staging leftovers: {names:?}");

    fs::create_dir_all(dir.path().join(".notae")).expect("mkdir");
    fs::write(dir.path().join(".notae/index.sqlite"), b"sqlite").expect("w");
    let renderer = FakeRenderer {
        ok_budget: 1,
        ..FakeRenderer::new()
    };
    run(dir.path(), &renderer).expect("run");
    let left: Vec<_> = fs::read_dir(dir.path().join(".notae"))
        .expect("ls")
        .map(|e| e.expect("e").file_name())
        .collect();
    assert_eq!(left, ["index.sqlite"]);
}

#[test]
fn every_render_failure_is_reported() {
    let dir = tempfile::tempdir().expect("tmp");
    fixture(dir.path());
    let renderer = FakeRenderer {
        fail: true,
        ..FakeRenderer::new()
    };
    let report = run(dir.path(), &renderer).expect("run");
    assert_eq!(report.errors.len(), 2);
}

#[test]
fn renderer_without_output_is_an_error() {
    struct Silent;
    impl Renderer for Silent {
        fn render(&self, _: &Path, _: &Path) -> Result<(), String> {
            Ok(())
        }
    }
    let dir = tempfile::tempdir().expect("tmp");
    fixture(dir.path());
    let report = run(dir.path(), &Silent).expect("run");
    assert_eq!(report.errors.len(), 2);
    assert!(!dir.path().join(".notae").exists());
}

#[test]
fn csv_split_column_reaches_entry() {
    let dir = tempfile::tempdir().expect("tmp");
    fixture(dir.path());
    run(dir.path(), &FakeRenderer::new()).expect("run");
    let scores = load(dir.path()).scores;
    assert_eq!(scores[0].modern_from_page, Some(3));
    assert_eq!(scores[1].modern_from_page, None);
}

#[test]
fn csv_bad_split_is_an_error() {
    let dir = tempfile::tempdir().expect("tmp");
    fixture(dir.path());
    let csv = fs::read_to_string(dir.path().join("Indeks.csv")).expect("csv");
    fs::write(dir.path().join("Indeks.csv"), csv.replace(",3\n", ",abc\n")).expect("csv");
    let err = read_index(&dir.path().join("Indeks.csv")).expect_err("bad split");
    assert!(err.to_string().contains("Indeks.csv"), "{err}");
    assert!(
        err.to_string().contains("Zapis współczesny od strony"),
        "{err}"
    );

    fs::write(dir.path().join("Indeks.csv"), csv.replace(",3\n", ",0\n")).expect("csv");
    let err = read_index(&dir.path().join("Indeks.csv")).expect_err("zero split");
    assert!(
        err.to_string().contains("Zapis współczesny od strony"),
        "{err}"
    );
}

fn set_csv(dir: &Path, chant: &str, modern: &str, old_split: &str) {
    let csv = format!(
        "ID,Tytuł,Nazwa pliku,Strony chorałowe,Strony współczesne,Zapis współczesny od strony\n\
         1,Adeste Fideles,001 - Adeste Fideles.pdf,\"{chant}\",\"{modern}\",{old_split}\n"
    );
    fs::write(dir.join("Indeks.csv"), csv).expect("csv");
    fs::remove_file(dir.join("Plain Title.pdf")).expect("rm");
}

fn library_with_sets(chant: &str, modern: &str) -> tempfile::TempDir {
    let dir = tempfile::tempdir().expect("tmp");
    fixture(dir.path());
    set_csv(dir.path(), chant, modern, "");
    dir
}

#[test]
fn layout_from_notae_json_reaches_library_json() {
    let dir = tempfile::tempdir().expect("tmp");
    fixture(dir.path());
    fs::write(
        dir.path().join("notae.json"),
        r#"{"name":"Schola","scrollbar_step":10,"sections":[{"from":1,"to":99,"name":"Advent"}]}"#,
    )
    .expect("notae.json");
    let report = run(dir.path(), &FakeRenderer::new()).expect("run");
    assert!(report.errors.is_empty(), "{:?}", report.errors);
    let layout = load(dir.path()).layout().expect("valid").expect("present");
    assert_eq!(layout.name.as_deref(), Some("Schola"));
    assert_eq!(layout.scrollbar_step, Some(10));
    assert_eq!(layout.sections[0].name, "Advent");
    assert_eq!(
        notae_cli::read_layout(dir.path()).expect("read"),
        Some(notae_domain::Layout {
            release: None,
            ..layout
        })
    );
}

#[test]
fn english_names_from_notae_json_reach_library_json() {
    let dir = tempfile::tempdir().expect("tmp");
    fixture(dir.path());
    fs::write(
        dir.path().join("notae.json"),
        r#"{"sections":[{"from":1,"to":99,"name":"Adwent","name_en":"Advent"}],"tags_en":{"Z katalogu":"From the catalogue"}}"#,
    )
    .expect("notae.json");
    let report = run(dir.path(), &FakeRenderer::new()).expect("run");
    assert!(report.errors.is_empty(), "{:?}", report.errors);
    let layout = load(dir.path()).layout().expect("valid").expect("present");
    assert_eq!(layout.sections[0].name_en.as_deref(), Some("Advent"));
    assert_eq!(layout.tags_en["Z katalogu"], "From the catalogue");
}

#[test]
fn no_notae_json_means_no_layout() {
    let dir = tempfile::tempdir().expect("tmp");
    fixture(dir.path());
    run(dir.path(), &FakeRenderer::new()).expect("run");
    assert_eq!(load(dir.path()).layout, None);
    assert_eq!(notae_cli::read_layout(dir.path()).expect("read"), None);
}

#[test]
fn an_invalid_layout_is_an_error_and_writes_nothing() {
    let dir = tempfile::tempdir().expect("tmp");
    fixture(dir.path());
    fs::write(
        dir.path().join("notae.json"),
        r#"{"sections":[{"from":5,"to":9,"name":"a"},{"from":8,"to":12,"name":"b"}]}"#,
    )
    .expect("notae.json");
    let report = run(dir.path(), &FakeRenderer::new()).expect("run");
    assert_eq!(report.errors.len(), 1, "{:?}", report.errors);
    assert!(
        report.errors[0].contains("notae.json"),
        "{:?}",
        report.errors
    );
    assert!(!dir.path().join(".notae").exists());
}

#[test]
fn page_set_columns_reach_the_entry() {
    let dir = library_with_sets("1-2,4", "3");
    let report = run(dir.path(), &FakeRenderer::new()).expect("run");
    assert!(report.errors.is_empty(), "{:?}", report.errors);
    let e = &load(dir.path()).scores[0];
    assert_eq!(e.chant_pages, Some(vec![(1, 2), (4, 4)]));
    assert_eq!(e.modern_pages, Some(vec![(3, 3)]));
    assert_eq!(e.modern_from_page, None);
}

#[test]
fn only_scores_with_sets_are_counted() {
    let dir = tempfile::tempdir().expect("tmp");
    fixture(dir.path());
    let pages = FakePages::new(4);
    run_with(dir.path(), &FakeRenderer::new(), &pages, None).expect("run");
    assert!(pages.asked.borrow().is_empty());
}

#[test]
fn one_page_set_without_the_other_is_an_error() {
    for (chant, modern, column) in [
        ("1-2", "", "Strony współczesne"),
        ("", "3", "Strony chorałowe"),
    ] {
        let dir = library_with_sets(chant, modern);
        let report = run(dir.path(), &FakeRenderer::new()).expect("run");
        assert_eq!(report.errors.len(), 1, "{:?}", report.errors);
        assert!(
            report.errors[0].contains("001 - Adeste Fideles.pdf"),
            "{:?}",
            report.errors
        );
        assert!(report.errors[0].contains(column), "{:?}", report.errors);
        assert!(!dir.path().join(".notae").exists());
    }
}

#[test]
fn a_page_past_the_end_is_an_error() {
    let dir = library_with_sets("1-2", "3-5");
    let report = run(dir.path(), &FakeRenderer::new()).expect("run");
    assert_eq!(report.errors.len(), 1, "{:?}", report.errors);
    assert!(
        report.errors[0].contains("001 - Adeste Fideles.pdf"),
        "{:?}",
        report.errors
    );
    assert!(
        report.errors[0].contains("Strony współczesne"),
        "{:?}",
        report.errors
    );
    assert!(!dir.path().join(".notae").exists());
}

#[test]
fn old_split_column_still_works() {
    let dir = tempfile::tempdir().expect("tmp");
    fixture(dir.path());
    let pages = FakePages::new(4);
    run_with(dir.path(), &FakeRenderer::new(), &pages, None).expect("run");
    let e = &load(dir.path()).scores[0];
    assert_eq!(e.modern_from_page, Some(3));
    assert_eq!(e.chant_pages, None);
    assert_eq!(e.modern_pages, None);
    assert!(pages.asked.borrow().is_empty());
}

#[test]
fn plain_split_sets_also_write_modern_from_page() {
    let dir = library_with_sets("1-2", "3-4");
    run(dir.path(), &FakeRenderer::new()).expect("run");
    let e = &load(dir.path()).scores[0];
    assert_eq!(e.chant_pages, Some(vec![(1, 2)]));
    assert_eq!(e.modern_pages, Some(vec![(3, 4)]));
    assert_eq!(e.modern_from_page, Some(3));

    let dir = library_with_sets("1-3", "3-4");
    run(dir.path(), &FakeRenderer::new()).expect("run");
    let e = &load(dir.path()).scores[0];
    assert_eq!(e.modern_pages, Some(vec![(3, 4)]));
    assert_eq!(e.modern_from_page, None);
}

/// The `scores` of the fixture as `notae-sidecar 0.16.0` wrote them (v0.16.0 built and run on
/// this fixture), so adding fields must not change a library that does not use them.
const SCORES_0_16_0: &str = r#"  "scores": [
    {
      "path": "001 - Adeste Fideles.pdf",
      "size": 25,
      "sha256": "82a4caf58e578edb71f647084a9e7179c044aa232b45b524b8a4bd0386dc504b",
      "number": 1,
      "title": "Adeste Fideles",
      "composer": "Anon",
      "tags": [
        "Boże Narodzenie",
        "Komunia"
      ],
      "text": "Line one, with comma\nline \"two\"",
      "modern_from_page": 3
    },
    {
      "path": "Plain Title.pdf",
      "size": 37,
      "sha256": "c2fd3497506cde46e71569717a589de201ba224f96ee702835d66f55089363cc",
      "number": null,
      "title": "Plain Title",
      "composer": null,
      "tags": [],
      "text": null
    }
  ]
}
"#;

#[test]
fn an_unchanged_library_builds_byte_identical_scores() {
    let dir = tempfile::tempdir().expect("tmp");
    fixture(dir.path());
    run(dir.path(), &FakeRenderer::new()).expect("run");
    let json = fs::read_to_string(dir.path().join(".notae/library.json")).expect("read");
    assert!(json.ends_with(SCORES_0_16_0), "{json}");
    assert!(!json.contains("layout"), "{json}");
}

#[test]
fn building_twice_gives_the_same_file() {
    let dir = library_with_sets("1-2,4", "3");
    fs::write(
        dir.path().join("notae.json"),
        r#"{"name":"Schola","sections":[{"from":1,"to":9,"name":"A"}]}"#,
    )
    .expect("notae.json");
    run(dir.path(), &FakeRenderer::new()).expect("first");
    let first = fs::read(dir.path().join(".notae/library.json")).expect("read");
    run(dir.path(), &FakeRenderer::new()).expect("second");
    assert_eq!(
        fs::read(dir.path().join(".notae/library.json")).expect("read"),
        first
    );
}

#[test]
fn empty_new_columns_leave_the_old_column_in_charge() {
    let dir = tempfile::tempdir().expect("tmp");
    fixture(dir.path());
    set_csv(dir.path(), "", "", "3");
    let pages = FakePages::new(4);
    run_with(dir.path(), &FakeRenderer::new(), &pages, None).expect("run");
    let e = &load(dir.path()).scores[0];
    assert_eq!(e.modern_from_page, Some(3));
    assert_eq!(e.chant_pages, None);
    assert_eq!(e.modern_pages, None);
    assert!(pages.asked.borrow().is_empty());
}

#[test]
fn a_split_that_leaves_a_page_out_is_not_plain() {
    let dir = library_with_sets("1-2", "3");
    run(dir.path(), &FakeRenderer::new()).expect("run");
    let e = &load(dir.path()).scores[0];
    assert_eq!(e.modern_pages, Some(vec![(3, 3)]));
    assert_eq!(e.modern_from_page, None);
}

fn versions_csv(dir: &Path, versions: &str, old_split: &str) {
    let csv = format!(
        "ID,Tytuł,Nazwa pliku,Wersje,Zapis współczesny od strony\n\
         1,Adeste Fideles,001 - Adeste Fideles.pdf,\"{versions}\",{old_split}\n"
    );
    fs::write(dir.join("Indeks.csv"), csv).expect("csv");
    fs::remove_file(dir.join("Plain Title.pdf")).expect("rm");
}

#[test]
fn wersje_become_versions() {
    let dir = tempfile::tempdir().expect("tmp");
    fixture(dir.path());
    versions_csv(dir.path(), "Cyfrowa: 1-2; Skan: 3-4", "");
    let report = run(dir.path(), &FakeRenderer::new()).expect("run");
    assert!(report.errors.is_empty(), "{:?}", report.errors);
    let e = &load(dir.path()).scores[0];
    let versions = e.versions.as_ref().expect("versions");
    let names: Vec<_> = versions.iter().map(|v| v.name.as_str()).collect();
    assert_eq!(names, ["Cyfrowa", "Skan"]);
    assert_eq!(versions[1].pages, vec![(3, 4)]);
    assert_eq!(
        (&e.chant_pages, &e.modern_pages, e.modern_from_page),
        (&None, &None, None)
    );
}

#[test]
fn wersje_and_an_old_column_together_are_an_error() {
    let dir = tempfile::tempdir().expect("tmp");
    fixture(dir.path());
    versions_csv(dir.path(), "Chorał: 1-2; Współczesny: 3-4", "3");
    let report = run(dir.path(), &FakeRenderer::new()).expect("run");
    assert_eq!(report.errors.len(), 1, "{:?}", report.errors);
    assert!(report.errors[0].contains("Wersje"), "{:?}", report.errors);
    assert!(!dir.path().join(".notae").exists());
}

#[test]
fn a_version_past_the_end_or_named_twice_is_an_error() {
    for versions in ["A: 1-2; B: 3-5", "A: 1-2; A: 3-4", ": 1"] {
        let dir = tempfile::tempdir().expect("tmp");
        fixture(dir.path());
        versions_csv(dir.path(), versions, "");
        let report = run(dir.path(), &FakeRenderer::new()).expect("run");
        assert_eq!(report.errors.len(), 1, "{versions}: {:?}", report.errors);
        assert!(
            report.errors[0].contains("001 - Adeste Fideles.pdf"),
            "{:?}",
            report.errors
        );
        assert!(!dir.path().join(".notae").exists());
    }
}

#[test]
fn a_changed_library_gets_the_next_release_number_and_an_unchanged_one_keeps_its_own() {
    let dir = tempfile::tempdir().expect("tmp");
    fixture(dir.path());
    let name = |name: &str| {
        fs::write(
            dir.path().join("notae.json"),
            format!(r#"{{"name":"{name}"}}"#),
        )
        .expect("notae.json");
    };
    let release = || {
        run(dir.path(), &FakeRenderer::new()).expect("build");
        let layout = load(dir.path()).layout().expect("valid").expect("layout");
        layout.release.expect("a release number")
    };
    name("Schola");
    let first = release();
    assert_eq!(first % 100, 1, "the day's first: {first}");
    assert!(first > 2_026_000_000, "starts with the date: {first}");
    assert_eq!(release(), first, "nothing changed");
    name("Chór");
    let second = release();
    assert!(second > first, "{first} -> {second}");
}
