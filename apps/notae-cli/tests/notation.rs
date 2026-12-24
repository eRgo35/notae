//! Tests of native notation over small libraries and a fake engraver.

use std::fs;
use std::path::{Path, PathBuf};
use std::sync::Mutex;

use notae_cli::clean;
use notae_cli::{
    Engraver, FontChecker, FontsError, Format, PageCounter, Programs, Renderer, Report, check_with,
    pack_with, run, unpack,
};
use notae_domain::{BarMap, NOTATION_WIDTHS, Notation, SidecarEntry, SidecarFile};

struct Fakes;

impl Renderer for Fakes {
    fn render(&self, _pdf: &Path, out_png: &Path) -> Result<(), String> {
        fs::write(out_png, b"png").map_err(|e| e.to_string())
    }
}

impl PageCounter for Fakes {
    fn pages(&self, _pdf: &Path) -> Result<u32, String> {
        Ok(4)
    }

    /// One page, 7 mm wider than the width in the file's name (`…-<width>.pdf`), or 50 mm when
    /// the drawing says "wide at <width>".
    fn page_widths(&self, pdf: &Path) -> Result<Vec<f64>, String> {
        let name = pdf.file_stem().expect("name").to_string_lossy();
        let width: f64 = name
            .rsplit('-')
            .next()
            .expect("width")
            .parse()
            .expect("number");
        let text = fs::read_to_string(pdf).map_err(|e| e.to_string())?;
        let wide = text.contains(&format!("wide at {width}"));
        Ok(vec![width + if wide { 50.0 } else { 7.0 }])
    }
}

impl FontChecker for Fakes {
    fn without_unicode(&self, _pdf: &Path) -> Result<Vec<String>, FontsError> {
        Ok(Vec::new())
    }
}

/// Writes the program's name and the source as the "PDF", and for LilyPond a bar map when the
/// source says "bars"; fails for a source that says "broken".
#[derive(Default)]
struct FakeEngraver {
    drawn: Mutex<Vec<String>>,
    missing: Option<&'static str>,
    /// The drawings compressed, by the text in them when they were.
    compressed: Mutex<Vec<String>>,
    /// Whether qpdf is missing.
    no_qpdf: bool,
}

impl FakeEngraver {
    /// Writes `<program> <width>: <source>`; counts a source once, at the first width.
    fn draw(&self, program: &str, source: &Path, width: u32, out: &Path) -> Result<(), String> {
        if width == NOTATION_WIDTHS[0] {
            let name = source.file_name().expect("name").to_string_lossy();
            self.drawn.lock().expect("lock").push(name.into_owned());
        }
        let text = fs::read_to_string(source).map_err(|e| e.to_string())?;
        let program = if width == NOTATION_WIDTHS[0] {
            program.to_owned()
        } else {
            format!("{program} {width}")
        };
        fs::write(out, format!("{program}: {text}")).map_err(|e| e.to_string())?;
        // A bar map beside the drawing, when the source asks for one.
        if program.starts_with("lilypond") && text.contains("bars") {
            let map = format!(r#"{{"lines":[[{{"bar":1,"from":0.1,"to":0.{}}}]]}}"#, width);
            fs::write(out.with_extension("bars.json"), map).map_err(|e| e.to_string())?;
        }
        if text.contains("broken") {
            return Err("boom".to_owned());
        }
        Ok(())
    }

    /// The sources drawn since the last call, sorted.
    fn drawn(&self) -> Vec<String> {
        let mut drawn = std::mem::take(&mut *self.drawn.lock().expect("lock"));
        drawn.sort();
        drawn
    }
}

impl Engraver for FakeEngraver {
    fn lilypond(&self, source: &Path, width: u32, out: &Path) -> Result<(), String> {
        self.draw("lilypond", source, width, out)
    }

    fn musicxml(&self, source: &Path, width: u32, out: &Path) -> Result<(), String> {
        self.draw("musicxml", source, width, out)
    }

    fn gregorio(&self, source: &Path, width: u32, out: &Path) -> Result<(), String> {
        self.draw("gregorio", source, width, out)
    }

    fn missing(&self, _format: Format) -> Option<&'static str> {
        self.missing
    }

    fn compress(&self, pdf: &Path) -> Result<(), String> {
        assert!(!self.no_qpdf, "compressed without qpdf");
        let text = fs::read_to_string(pdf).map_err(|e| e.to_string())?;
        if text.contains("unsqueezable") {
            return Err("qpdf failed: squeezed".to_owned());
        }
        self.compressed.lock().expect("lock").push(text);
        Ok(())
    }

    fn can_compress(&self) -> bool {
        !self.no_qpdf
    }
}

const CHANT_STYLE: (&str, &str) = ("sources/choral.sty", "\\RequirePackage{gregoriotex}");
const CHANT: &str = "\\usepackage{choral}\n\\spiew{Kyrie}{kyrie}";

fn write(dir: &Path, files: &[(&str, &str)]) {
    for (name, content) in files {
        let path = dir.join(name);
        fs::create_dir_all(path.parent().expect("parent")).expect("mkdir");
        fs::write(path, content).expect("write");
    }
}

/// A library folder with these files and an index of its PDFs, not built.
fn library(files: &[(&str, &str)]) -> tempfile::TempDir {
    let dir = tempfile::tempdir().expect("tmp");
    write(dir.path(), files);
    let mut csv = String::from("ID,Nazwa pliku\n");
    for (i, (name, _)) in files.iter().enumerate() {
        if name.ends_with(".pdf") {
            csv.push_str(&format!("{},\"{name}\"\n", i + 1));
        }
    }
    write(dir.path(), &[("Indeks.csv", &csv)]);
    dir
}

fn build(dir: &Path, engraver: Option<&FakeEngraver>) -> Report {
    let engraver = engraver.map(|e| e as &dyn Engraver);
    let report = run(dir, &Fakes, &Fakes, engraver).expect("build");
    assert!(!dir.join(".notae-staging").exists());
    report
}

fn scores(dir: &Path) -> Vec<SidecarEntry> {
    let json = fs::read(dir.join(".notae/library.json")).expect("library.json");
    let file: SidecarFile = serde_json::from_slice(&json).expect("json");
    file.scores
}

fn notation(dir: &Path, path: &str) -> Notation {
    let entry = scores(dir).into_iter().find(|e| e.path == path);
    entry.expect("score").notation.unwrap_or_default()
}

/// The folder of a score's notation files.
fn folder(dir: &Path, path: &str) -> PathBuf {
    let entry = scores(dir).into_iter().find(|e| e.path == path);
    let sha = entry.expect("score").sha256;
    dir.join(format!(".notae/notation/{sha}"))
}

/// Where a score's notation file at the narrowest width belongs.
fn pdf(dir: &Path, path: &str, kind: &str) -> PathBuf {
    folder(dir, path).join(format!("{kind}-{}.pdf", NOTATION_WIDTHS[0]))
}

/// The files in a score's notation folder, sorted.
fn listed(dir: &Path, path: &str) -> Vec<String> {
    let mut names: Vec<String> = fs::read_dir(folder(dir, path))
        .expect("list")
        .map(|item| {
            item.expect("item")
                .file_name()
                .to_string_lossy()
                .into_owned()
        })
        .collect();
    names.sort();
    names
}

#[test]
fn ly_gives_modern_and_gregorio_tex_gives_chant() {
    let name = "001 - Ojcze nasz (wersja II), o! d'Arezzo $x_1$ 50%";
    let dir = library(&[
        (&format!("{name}.pdf"), "a"),
        (&format!("sources/{name}.ly"), "c'4"),
        (&format!("sources/{name}.tex"), CHANT),
        ("2 - B.pdf", "b"),
        ("sources/2 - B.tex", "\\usepackage {gregoriotex}"),
        ("3 - C.pdf", "c"),
        ("sources/3 - C.tex", "\\gregorioscore{x}"),
        ("4 - D.pdf", "d"),
        CHANT_STYLE,
    ]);
    let report = build(dir.path(), Some(&FakeEngraver::default()));
    assert!(report.errors.is_empty() && report.warnings.is_empty());
    let path = format!("{name}.pdf");
    let both = notation(dir.path(), &path);
    for value in [&both.chant, &both.modern] {
        let value = value.as_deref().expect("drawn");
        assert!(value.len() == 64 && value.bytes().all(|b| b.is_ascii_hexdigit()));
    }
    let read = |kind| fs::read_to_string(pdf(dir.path(), &path, kind)).expect("file");
    assert_eq!(read("modern"), "lilypond: c'4");
    assert_eq!(read("chant"), format!("gregorio: {CHANT}"));
    for path in ["2 - B.pdf", "3 - C.pdf"] {
        let n = notation(dir.path(), path);
        assert!(n.chant.is_some() && n.modern.is_none(), "{path}");
    }
    assert_eq!(notation(dir.path(), "4 - D.pdf"), Notation::default());
}

#[test]
fn every_source_is_drawn_at_every_width() {
    let dir = library(&[
        ("1 - A.pdf", "a"),
        ("sources/1 - A.ly", "c'4"),
        ("sources/1 - A.tex", CHANT),
        CHANT_STYLE,
    ]);
    build(dir.path(), Some(&FakeEngraver::default()));
    assert_eq!(notation(dir.path(), "1 - A.pdf").widths, NOTATION_WIDTHS);
    assert_eq!(
        listed(dir.path(), "1 - A.pdf"),
        [
            "chant-110.pdf",
            "chant-165.pdf",
            "chant-270.pdf",
            "chant-60.pdf",
            "chant-75.pdf",
            "chant-90.pdf",
            "modern-110.pdf",
            "modern-165.pdf",
            "modern-270.pdf",
            "modern-60.pdf",
            "modern-75.pdf",
            "modern-90.pdf",
        ]
    );
    let wide = folder(dir.path(), "1 - A.pdf").join("modern-270.pdf");
    assert_eq!(fs::read_to_string(wide).expect("file"), "lilypond 270: c'4");
}

#[test]
fn a_modern_drawing_with_bar_maps_lists_them_and_keeps_them() {
    let dir = library(&[
        ("1 - A.pdf", "a"),
        ("sources/1 - A.ly", "c'4 bars"),
        ("sources/1 - A.tex", CHANT),
        ("2 - B.pdf", "b"),
        ("sources/2 - B.ly", "c'4"),
        CHANT_STYLE,
    ]);
    let report = build(dir.path(), Some(&FakeEngraver::default()));
    assert!(report.warnings.is_empty(), "{:?}", report.warnings);
    let with = notation(dir.path(), "1 - A.pdf");
    assert!(with.bars);
    let files = listed(dir.path(), "1 - A.pdf");
    for width in NOTATION_WIDTHS {
        assert!(
            files.contains(&format!("modern-{width}.bars.json")),
            "{files:?}"
        );
        assert!(
            !files.contains(&format!("chant-{width}.bars.json")),
            "{files:?}"
        );
    }
    let map = folder(dir.path(), "1 - A.pdf").join("modern-90.bars.json");
    assert_eq!(
        fs::read_to_string(&map).expect("map"),
        r#"{"lines":[[{"bar":1,"from":0.1,"to":0.90}]]}"#
    );
    // A drawing without bar maps says so.
    assert!(!notation(dir.path(), "2 - B.pdf").bars);
    assert!(
        !listed(dir.path(), "2 - B.pdf")
            .iter()
            .any(|f| f.ends_with(".json"))
    );

    // Kept without the flag; drawn again when a bar map is gone.
    build(dir.path(), None);
    assert!(notation(dir.path(), "1 - A.pdf").bars);
    assert!(map.is_file());
    fs::remove_file(&map).expect("remove");
    let engraver = FakeEngraver::default();
    build(dir.path(), Some(&engraver));
    assert_eq!(engraver.drawn(), ["1 - A.ly"]);
    assert!(map.is_file());
}

#[test]
fn pack_and_clean_take_the_bar_maps_too() {
    let dir = library(&[("1 - A.pdf", "a"), ("sources/1 - A.ly", "bars")]);
    build(dir.path(), Some(&FakeEngraver::default()));
    let out = tempfile::tempdir().expect("tmp");
    let package = out.path().join("a.ntz");
    let report = pack_with(dir.path(), &package, &[(3, 3)], &Fakes, &Fakes).expect("pack");
    assert!(report.errors.is_empty(), "{:?}", report.errors);
    let copy = out.path().join("copy");
    unpack(&package, &copy).expect("unpack");
    assert!(
        folder(&copy, "1 - A.pdf")
            .join("modern-60.bars.json")
            .is_file()
    );
    clean(dir.path()).expect("clean");
    assert!(!dir.path().join(".notae").exists());
}

/// A library built by 0.17.0: one drawing of `1 - A.ly`, in `modern.pdf`, without widths.
fn drawn_by_0_17() -> tempfile::TempDir {
    let dir = library(&[("1 - A.pdf", "a"), ("sources/1 - A.ly", "c'4")]);
    build(dir.path(), Some(&FakeEngraver::default()));
    let folder = folder(dir.path(), "1 - A.pdf");
    for name in listed(dir.path(), "1 - A.pdf") {
        fs::remove_file(folder.join(name)).expect("remove");
    }
    fs::write(folder.join("modern.pdf"), "old").expect("write");
    let json = dir.path().join(".notae/library.json");
    let mut file: SidecarFile =
        serde_json::from_slice(&fs::read(&json).expect("json")).expect("parse");
    if let Some(notation) = file.scores[0].notation.as_mut() {
        notation.widths.clear();
    }
    fs::write(json, serde_json::to_vec_pretty(&file).expect("json")).expect("write");
    dir
}

#[test]
fn a_drawing_of_one_width_is_kept_until_it_is_drawn_again() {
    let dir = drawn_by_0_17();
    let report = build(dir.path(), None);
    assert!(report.warnings.is_empty(), "{:?}", report.warnings);
    let old = notation(dir.path(), "1 - A.pdf");
    assert!(old.modern.is_some() && old.widths.is_empty());
    assert_eq!(listed(dir.path(), "1 - A.pdf"), ["modern.pdf"]);
    let check = check_with(dir.path(), &Fakes, &Fakes).expect("check");
    assert!(
        check.errors.is_empty() && check.warnings.is_empty(),
        "{check:?}"
    );

    // Packed as it is.
    let out = tempfile::tempdir().expect("tmp");
    let package = out.path().join("a.ntz");
    let report = pack_with(dir.path(), &package, &[], &Fakes, &Fakes).expect("pack");
    assert!(report.errors.is_empty(), "{:?}", report.errors);
    let copy = out.path().join("copy");
    unpack(&package, &copy).expect("unpack");
    assert_eq!(listed(&copy, "1 - A.pdf"), ["modern.pdf"]);

    // Drawn again at every width, and the old file goes.
    let engraver = FakeEngraver::default();
    build(dir.path(), Some(&engraver));
    assert_eq!(engraver.drawn(), ["1 - A.ly"]);
    assert_eq!(notation(dir.path(), "1 - A.pdf").widths, NOTATION_WIDTHS);
    assert_eq!(listed(dir.path(), "1 - A.pdf").len(), NOTATION_WIDTHS.len());
    assert!(!listed(dir.path(), "1 - A.pdf").contains(&"modern.pdf".to_owned()));
}

#[test]
fn clean_removes_drawings_of_every_width() {
    let dir = drawn_by_0_17();
    let folder = folder(dir.path(), "1 - A.pdf");
    fs::write(folder.join("chant-120.pdf"), "x").expect("write");
    let report = clean(dir.path()).expect("clean");
    assert!(report.notes[0].contains("2 drawings"), "{report:?}");
    assert!(!dir.path().join(".notae").exists());
}

#[test]
fn a_lyrics_only_tex_is_skipped() {
    let dir = library(&[
        ("1 - A.pdf", "a"),
        (
            "sources/1 - A.tex",
            "\\usepackage{lyrics} % not \\gregorioscore or \\usepackage{choral}",
        ),
        ("sources/lyrics.sty", "\\RequirePackage{multicol}"),
        CHANT_STYLE,
    ]);
    let engraver = FakeEngraver::default();
    let report = build(dir.path(), Some(&engraver));
    assert!(report.errors.is_empty() && report.warnings.is_empty());
    assert!(engraver.drawn().is_empty());
    assert_eq!(scores(dir.path())[0].notation, None);
    assert_eq!(
        report.notes,
        [
            "notation: 0 drawn, 0 unchanged, 1 without notes, 0 failed",
            "without notes: \"1 - A.tex\"",
        ]
    );
}

#[test]
fn unchanged_sources_are_not_rendered_again() {
    let dir = library(&[
        ("1 - A.pdf", "a"),
        ("sources/1 - A.ly", "a"),
        ("sources/1 - A.tex", CHANT),
        CHANT_STYLE,
    ]);
    let engraver = FakeEngraver::default();
    build(dir.path(), Some(&engraver));
    assert_eq!(engraver.drawn(), ["1 - A.ly", "1 - A.tex"]);
    let json = fs::read(dir.path().join(".notae/library.json")).expect("json");
    build(dir.path(), Some(&engraver));
    assert!(engraver.drawn().is_empty());
    assert_eq!(
        json,
        fs::read(dir.path().join(".notae/library.json")).expect("json")
    );
    assert!(pdf(dir.path(), "1 - A.pdf", "chant").is_file());

    // A file that went missing is drawn again.
    fs::remove_file(pdf(dir.path(), "1 - A.pdf", "modern")).expect("remove");
    build(dir.path(), Some(&engraver));
    assert_eq!(engraver.drawn(), ["1 - A.ly"]);
}

/// Builds, makes one change and builds again; returns what the second build drew.
fn drawn_after(files: &[(&str, &str)], change: impl FnOnce(&Path)) -> Vec<String> {
    let dir = library(files);
    let engraver = FakeEngraver::default();
    build(dir.path(), Some(&engraver));
    assert!(!engraver.drawn().is_empty());
    change(dir.path());
    build(dir.path(), Some(&engraver));
    engraver.drawn()
}

#[test]
fn a_changed_source_is_rendered_again() {
    let files = [
        ("1 - A.pdf", "a"),
        ("sources/1 - A.ly", "a"),
        ("2 - B.pdf", "b"),
        ("sources/2 - B.tex", CHANT),
        ("sources/house.ily", "wide"),
        ("sources/gabc/kyrie.gabc", "(c4)"),
        ("sources/gabc/other.gabc", "(c4)"),
        CHANT_STYLE,
    ];
    let after = |name: &str, text: &str| drawn_after(&files, |dir| write(dir, &[(name, text)]));
    assert_eq!(after("sources/1 - A.ly", "new"), ["1 - A.ly"]);
    assert_eq!(after("sources/gabc/kyrie.gabc", "(c3)"), ["2 - B.tex"]);
    assert!(after("sources/gabc/other.gabc", "(c3)").is_empty());
    let all = ["1 - A.ly", "2 - B.tex"];
    assert_eq!(after("sources/house.ily", "narrow"), all);
    assert_eq!(after("sources/choral.sty", "gregoriotex 2"), all);

    let dir = library(&files);
    build(dir.path(), Some(&FakeEngraver::default()));
    write(dir.path(), &[("sources/1 - A.ly", "new")]);
    build(dir.path(), Some(&FakeEngraver::default()));
    let text = fs::read_to_string(pdf(dir.path(), "1 - A.pdf", "modern")).expect("file");
    assert_eq!(text, "lilypond: new");
}

const INCLUDES: [(&str, &str); 6] = [
    ("1 - A.pdf", "a"),
    ("sources/1 - A.ly", "\\include \"gr/kyrie.ly\""),
    ("sources/gr/kyrie.ly", "\\include \"gr/tune.ly\""),
    // Back to the first: a cycle must not hang.
    ("sources/gr/tune.ly", "% for gr/kyrie.ly"),
    ("sources/gr/deep/shared.ily", "x"),
    ("sources/gr/gloria.ly", "g"),
];

#[test]
fn a_changed_included_file_is_rendered_again() {
    let after = |name: &str| drawn_after(&INCLUDES, |dir| write(dir, &[(name, "new")]));
    assert_eq!(after("sources/gr/kyrie.ly"), ["1 - A.ly"]);
    assert_eq!(after("sources/gr/deep/shared.ily"), ["1 - A.ly"]);
    assert!(after("sources/gr/gloria.ly").is_empty());
}

#[test]
fn a_makefile_that_names_every_chant_does_not_tie_them_together() {
    let files = [
        ("1 - A.pdf", "a"),
        ("sources/1 - A.ly", "\\include \"gr/kyrie.ly\""),
        ("2 - B.pdf", "b"),
        ("sources/2 - B.ly", "\\include \"gr/gloria.ly\""),
        ("sources/gr/common.ily", "% the Makefile sets the clef"),
        ("sources/gr/Makefile", "all: kyrie.ly gloria.ly"),
        ("sources/gr/kyrie.ly", "k"),
        ("sources/gr/gloria.ly", "g"),
    ];
    let drawn = drawn_after(&files, |dir| write(dir, &[("sources/gr/kyrie.ly", "new")]));
    assert_eq!(drawn, ["1 - A.ly"]);
}

#[test]
fn a_file_reached_through_another_counts_and_so_does_its_name() {
    let drawn = drawn_after(&INCLUDES, |dir| {
        write(dir, &[("sources/gr/tune.ly", "new")]);
    });
    assert_eq!(drawn, ["1 - A.ly"]);
    let drawn = drawn_after(&INCLUDES, |dir| {
        let gr = dir.join("sources/gr");
        fs::rename(gr.join("tune.ly"), gr.join("tune.ily")).expect("rename");
    });
    assert_eq!(drawn, ["1 - A.ly"]);
}

#[test]
fn without_the_flag_current_files_are_kept_and_outdated_ones_dropped() {
    let dir = library(&[
        ("1 - A.pdf", "a"),
        ("sources/1 - A.ly", "a"),
        ("2 - B.pdf", "b"),
        ("sources/2 - B.ly", "b"),
        ("3 - C.pdf", "c"),
        ("sources/3 - C.ly", "c"),
    ]);
    build(dir.path(), Some(&FakeEngraver::default()));
    let kept = notation(dir.path(), "1 - A.pdf");
    let files = ["1 - A.pdf", "2 - B.pdf", "3 - C.pdf"].map(|p| pdf(dir.path(), p, "modern"));
    assert!(files.iter().all(|f| f.is_file()));

    write(
        dir.path(),
        &[("sources/2 - B.ly", "new"), ("3 - C.pdf", "new")],
    );
    let report = build(dir.path(), None);
    assert!(report.notes.is_empty(), "{:?}", report.notes);
    assert!(kept.modern.is_some());
    assert_eq!(notation(dir.path(), "1 - A.pdf"), kept);
    assert_eq!(scores(dir.path())[1].notation, None);
    assert_eq!(scores(dir.path())[2].notation, None);
    assert!(files[0].is_file());
    for gone in &files[1..] {
        assert!(!gone.parent().expect("folder").exists());
    }
}

#[test]
fn a_failed_render_is_a_warning_and_leaves_no_file() {
    let dir = library(&[
        ("1 - A.pdf", "a"),
        ("sources/1 - A.ly", "a"),
        ("2 - B.pdf", "b"),
        ("sources/2 - B.ly", "b"),
    ]);
    build(dir.path(), Some(&FakeEngraver::default()));
    let old = pdf(dir.path(), "1 - A.pdf", "modern");
    assert!(old.is_file());

    write(dir.path(), &[("sources/1 - A.ly", "broken")]);
    let report = build(dir.path(), Some(&FakeEngraver::default()));
    assert!(report.errors.is_empty());
    assert_eq!(
        report.warnings,
        ["\"1 - A.pdf\": the modern notation was not drawn: boom"]
    );
    assert!(!old.exists());
    assert_eq!(scores(dir.path())[0].notation, None);
    assert!(pdf(dir.path(), "2 - B.pdf", "modern").is_file());
}

#[test]
fn a_drawing_wider_than_its_width_is_left_out_at_that_width() {
    let dir = library(&[
        ("1 - A.pdf", "a"),
        ("sources/1 - A.ly", "wide at 60"),
        ("sources/1 - A.tex", CHANT),
        ("2 - B.pdf", "b"),
        (
            "sources/2 - B.ly",
            "wide at 60, wide at 75, wide at 90, wide at 110, wide at 165, wide at 270",
        ),
        CHANT_STYLE,
    ]);
    let report = build(dir.path(), Some(&FakeEngraver::default()));
    assert!(report.errors.is_empty(), "{:?}", report.errors);
    assert_eq!(
        report.warnings,
        [
            "\"1 - A.pdf\": the modern notation is left out at 60 mm: a page is 110 mm wide",
            "\"2 - B.pdf\": the modern notation is left out at 60 mm: a page is 110 mm wide",
            "\"2 - B.pdf\": the modern notation is left out at 75 mm: a page is 125 mm wide",
            "\"2 - B.pdf\": the modern notation is left out at 90 mm: a page is 140 mm wide",
            "\"2 - B.pdf\": the modern notation is left out at 110 mm: a page is 160 mm wide",
            "\"2 - B.pdf\": the modern notation is left out at 165 mm: a page is 215 mm wide",
            "\"2 - B.pdf\": the modern notation is left out at 270 mm: a page is 320 mm wide",
        ]
    );
    // A score lists one set of widths, so its chant goes without 60 mm too.
    let a = notation(dir.path(), "1 - A.pdf");
    assert_eq!(a.widths, NOTATION_WIDTHS[1..]);
    assert!(a.chant.is_some() && a.modern.is_some());
    assert_eq!(
        listed(dir.path(), "1 - A.pdf"),
        [
            "chant-110.pdf",
            "chant-165.pdf",
            "chant-270.pdf",
            "chant-75.pdf",
            "chant-90.pdf",
            "modern-110.pdf",
            "modern-165.pdf",
            "modern-270.pdf",
            "modern-75.pdf",
            "modern-90.pdf",
        ]
    );
    assert_eq!(scores(dir.path())[1].notation, None);
    assert!(
        !dir.path()
            .join(".notae/notation")
            .join(&scores(dir.path())[1].sha256)
            .exists()
    );
    let check = check_with(dir.path(), &Fakes, &Fakes).expect("check");
    assert!(
        check.errors.is_empty() && check.warnings.is_empty(),
        "{check:?}"
    );
}

#[test]
fn check_warns_about_a_drawing_wider_than_its_width() {
    let dir = library(&[("1 - A.pdf", "a"), ("sources/1 - A.ly", "a")]);
    build(dir.path(), Some(&FakeEngraver::default()));
    let file = folder(dir.path(), "1 - A.pdf").join("modern-110.pdf");
    fs::write(&file, "wide at 110").expect("write");
    let report = check_with(dir.path(), &Fakes, &Fakes).expect("check");
    assert!(report.errors.is_empty(), "{:?}", report.errors);
    assert_eq!(
        report.warnings,
        [
            "\"1 - A.pdf\": modern-110.pdf is 160 mm wide, too wide for 110 mm lines; run `notae build --notation`"
        ]
    );
}

#[test]
fn a_missing_program_is_one_error_only_when_a_score_needs_it() {
    let engraver = FakeEngraver {
        missing: Some("lilypond"),
        ..FakeEngraver::default()
    };
    let dir = library(&[("1 - A.pdf", "a"), ("2 - B.pdf", "b")]);
    assert!(build(dir.path(), Some(&engraver)).errors.is_empty());
    let json = fs::read(dir.path().join(".notae/library.json")).expect("json");

    write(
        dir.path(),
        &[("sources/1 - A.ly", "a"), ("sources/2 - B.ly", "b")],
    );
    let report = build(dir.path(), Some(&engraver));
    assert_eq!(
        report.errors,
        ["lilypond is not installed; --notation needs it"]
    );
    assert!(engraver.drawn().is_empty());
    assert_eq!(
        json,
        fs::read(dir.path().join(".notae/library.json")).expect("json")
    );
}

#[test]
fn entries_without_notation_keep_their_bytes() {
    let dir = library(&[("1 - A.pdf", "a")]);
    build(dir.path(), Some(&FakeEngraver::default()));
    let mut entry = scores(dir.path()).remove(0);
    let sha = entry.sha256.clone();
    // 0.16.0 wrote exactly this, and its digest depends on the bytes.
    assert_eq!(
        serde_json::to_string(&entry).expect("json"),
        format!(
            r#"{{"path":"1 - A.pdf","size":1,"sha256":"{sha}","number":1,"title":"A","composer":null,"tags":[],"text":null}}"#
        )
    );
    entry.notation = Some(Notation {
        chant: None,
        modern: Some("ab".to_owned()),
        widths: Vec::new(),
        bars: false,
    });
    let json = serde_json::to_string(&entry).expect("json");
    assert!(json.ends_with(r#","notation":{"modern":"ab"}}"#), "{json}");
}

#[test]
fn check_reports_a_missing_notation_file() {
    let dir = library(&[("1 - A.pdf", "a"), ("sources/1 - A.ly", "a")]);
    build(dir.path(), Some(&FakeEngraver::default()));
    let check = || check_with(dir.path(), &Fakes, &Fakes).expect("check");
    let report = check();
    assert!(report.errors.is_empty() && report.warnings.is_empty());
    fs::remove_file(pdf(dir.path(), "1 - A.pdf", "modern")).expect("remove");
    let report = check();
    assert!(report.errors.is_empty(), "{:?}", report.errors);
    assert_eq!(
        report.warnings,
        ["\"1 - A.pdf\": no modern-60.pdf notation"]
    );
}

#[test]
fn pack_takes_the_notation_of_kept_scores() {
    let dir = library(&[
        ("1 - A.pdf", "a"),
        ("sources/1 - A.ly", "a"),
        ("2 - B.pdf", "b"),
        ("sources/2 - B.ly", "b"),
    ]);
    // `library` numbers a score by its place in the list.
    build(dir.path(), Some(&FakeEngraver::default()));
    let out = tempfile::tempdir().expect("tmp");
    let package = out.path().join("a.ntz");
    let report = pack_with(dir.path(), &package, &[(3, 3)], &Fakes, &Fakes).expect("pack");
    assert!(report.errors.is_empty(), "{:?}", report.errors);
    let copy = out.path().join("copy");
    unpack(&package, &copy).expect("unpack");
    assert!(notation(&copy, "1 - A.pdf").modern.is_some());
    assert!(pdf(&copy, "1 - A.pdf", "modern").is_file());
    let folders = fs::read_dir(copy.join(".notae/notation")).expect("list");
    assert_eq!(folders.count(), 1);
    assert!(!copy.join("sources").exists());
}

#[test]
fn a_file_without_an_extension_counts_when_it_is_a_whole_argument() {
    let files = [
        ("1 - A.pdf", "a"),
        ("sources/1 - A.ly", "\\include \"tuneb\""),
        ("2 - B.pdf", "b"),
        ("sources/2 - B.tex", "\\gregorioscore{gr/tunec}"),
        ("3 - C.pdf", "c"),
        (
            "sources/3 - C.ly",
            "% tuneb and \"a tunec\" are only words here",
        ),
        ("sources/tuneb", "b"),
        ("sources/gr/tunec", "c"),
    ];
    let after = |name: &str| drawn_after(&files, |dir| write(dir, &[(name, "new")]));
    assert_eq!(after("sources/tuneb"), ["1 - A.ly"]);
    assert_eq!(after("sources/gr/tunec"), ["2 - B.tex"]);
}

#[cfg(unix)]
#[test]
fn a_linked_folder_is_followed_and_a_cycle_ends() {
    use std::os::unix::fs::symlink;
    let outside = tempfile::tempdir().expect("tmp");
    write(outside.path(), &[("kyrie.ly", "old")]);
    let dir = library(&[
        ("1 - A.pdf", "a"),
        ("sources/1 - A.ly", "\\include \"gr/kyrie.ly\""),
    ]);
    symlink(outside.path(), dir.path().join("sources/gr")).expect("link");
    symlink(dir.path().join("sources"), outside.path().join("back")).expect("link");
    let engraver = FakeEngraver::default();
    build(dir.path(), Some(&engraver));
    assert_eq!(engraver.drawn(), ["1 - A.ly"]);
    write(outside.path(), &[("kyrie.ly", "new")]);
    build(dir.path(), Some(&engraver));
    assert_eq!(engraver.drawn(), ["1 - A.ly"]);
}

#[test]
fn pdfs_left_by_an_interrupted_run_are_not_scores() {
    let dir = library(&[("1 - A.pdf", "a")]);
    let left = [(".notae-staging/x.work/lines.pdf", "half")];
    write(dir.path(), &left);
    let report = build(dir.path(), None);
    assert!(report.errors.is_empty() && report.warnings.is_empty());
    assert_eq!(scores(dir.path()).len(), 1);
    write(dir.path(), &left);
    let report = check_with(dir.path(), &Fakes, &Fakes).expect("check");
    assert!(report.errors.is_empty(), "{:?}", report.errors);
}

/// Panics while it draws.
struct Panics;

impl Engraver for Panics {
    fn lilypond(&self, _source: &Path, _width: u32, _out: &Path) -> Result<(), String> {
        panic!("on purpose")
    }

    fn musicxml(&self, _source: &Path, _width: u32, _out: &Path) -> Result<(), String> {
        panic!("on purpose")
    }

    fn gregorio(&self, _source: &Path, _width: u32, _out: &Path) -> Result<(), String> {
        panic!("on purpose")
    }

    fn missing(&self, _format: Format) -> Option<&'static str> {
        None
    }

    fn compress(&self, _pdf: &Path) -> Result<(), String> {
        panic!("on purpose")
    }

    fn can_compress(&self) -> bool {
        true
    }
}

#[test]
fn a_panic_leaves_no_staging_folder() {
    let dir = library(&[("1 - A.pdf", "a"), ("sources/1 - A.ly", "a")]);
    let path = dir.path().to_owned();
    let result = std::panic::catch_unwind(|| run(&path, &Fakes, &Fakes, Some(&Panics)));
    assert!(result.is_err());
    assert!(!dir.path().join(".notae-staging").exists());
}

#[cfg(unix)]
#[test]
fn a_closed_stderr_does_not_stop_the_build() {
    use std::os::unix::fs::PermissionsExt;
    use std::process::{Command, Stdio};
    let dir = library(&[("1 - A.pdf", "a"), ("sources/1 - A.ly", "a")]);
    let bin = tempfile::tempdir().expect("tmp");
    let programs = [
        ("pdftoppm", "for a; do :; done; echo png > \"$a.png\""),
        (
            "lilypond",
            "sleep 0.3; echo line > lines.pdf; : > line-sizes; : > line-bars",
        ),
        ("pdfinfo", "echo 'Page    1 size: 100 x 50 pts'"),
    ];
    for (name, script) in programs {
        let path = bin.path().join(name);
        write(bin.path(), &[(name, &format!("#!/bin/sh\n{script}\n"))]);
        fs::set_permissions(&path, fs::Permissions::from_mode(0o755)).expect("chmod");
    }
    let path = format!("{}:/usr/bin:/bin", bin.path().display());
    let mut child = Command::new(env!("CARGO_BIN_EXE_notae"))
        .arg("build")
        .arg(dir.path())
        .arg("--notation")
        .env("PATH", path)
        // `--version` of the fake lilypond writes here, not into the crate.
        .current_dir(bin.path())
        .stderr(Stdio::piped())
        .spawn()
        .expect("spawn");
    drop(child.stderr.take());
    assert_eq!(child.wait().expect("wait").code(), Some(0));
    assert!(pdf(dir.path(), "1 - A.pdf", "modern").is_file());
    assert!(!dir.path().join(".notae-staging").exists());
}

#[test]
fn check_warns_about_a_drawing_older_than_its_source() {
    let dir = library(&[
        ("1 - A.pdf", "a"),
        ("sources/1 - A.ly", "a"),
        ("2 - B.pdf", "b"),
        ("sources/2 - B.ly", "b"),
    ]);
    build(dir.path(), Some(&FakeEngraver::default()));
    write(dir.path(), &[("sources/2 - B.ly", "new")]);
    let wanted = [
        "\"2 - B.pdf\": the modern drawing is older than its source; run `notae build --notation`",
    ];
    let report = check_with(dir.path(), &Fakes, &Fakes).expect("check");
    assert!(report.errors.is_empty());
    assert_eq!(report.warnings, wanted);
    let out = tempfile::tempdir().expect("tmp");
    let report =
        pack_with(dir.path(), &out.path().join("a.ntz"), &[], &Fakes, &Fakes).expect("pack");
    assert_eq!(report.warnings, wanted);
}

#[cfg(unix)]
#[test]
fn an_unreadable_source_stops_nothing_and_keeps_its_drawing() {
    use std::os::unix::fs::PermissionsExt;
    let dir = library(&[
        ("1 - A.pdf", "a"),
        ("sources/1 - A.ly", "a"),
        ("2 - B.pdf", "b"),
        ("sources/2 - B.ly", "b"),
        ("sources/private/x.ly", "x"),
    ]);
    build(dir.path(), Some(&FakeEngraver::default()));
    let before = scores(dir.path());
    for (locked, named) in [
        ("sources/1 - A.ly", "1 - A.ly"),
        ("sources/private", "sources"),
    ] {
        let locked = dir.path().join(locked);
        let mode = fs::metadata(&locked).expect("metadata").permissions();
        fs::set_permissions(&locked, fs::Permissions::from_mode(0o000)).expect("chmod");
        // Root reads everything, so there is nothing to test.
        let readable = fs::read(&locked).is_ok() || fs::read_dir(&locked).is_ok();
        let report = build(dir.path(), None);
        fs::set_permissions(&locked, mode).expect("chmod");
        if readable {
            return;
        }
        assert!(report.errors.is_empty());
        assert_eq!(report.warnings.len(), 1, "{:?}", report.warnings);
        assert!(report.warnings[0].contains(named), "{:?}", report.warnings);
        assert_eq!(scores(dir.path()), before);
    }
}

#[test]
fn musicxml_draws_modern_notation() {
    let dir = library(&[
        ("1 - A.pdf", "a"),
        ("sources/1 - A.musicxml", "plain"),
        ("sub/2 - B.pdf", "b"),
        ("sources/2 - B.MXL", "compressed"),
        ("3 - C.pdf", "c"),
        ("sources/3 - C.xml", "not taken"),
    ]);
    let engraver = FakeEngraver::default();
    let report = build(dir.path(), Some(&engraver));
    assert!(report.warnings.is_empty(), "{:?}", report.warnings);
    assert_eq!(
        report.notes.last().map(String::as_str),
        Some("notation: 2 drawn, 0 unchanged, 0 without notes, 0 failed")
    );
    for (score, drawn) in [
        ("1 - A.pdf", "musicxml: plain"),
        ("sub/2 - B.pdf", "musicxml: compressed"),
    ] {
        let file = pdf(dir.path(), score, "modern");
        assert_eq!(fs::read_to_string(file).expect("pdf"), drawn);
        let notation = notation(dir.path(), score);
        assert!(notation.modern.is_some() && notation.chant.is_none());
    }
    assert_eq!(notation(dir.path(), "3 - C.pdf"), Notation::default());
    assert_eq!(engraver.drawn(), ["1 - A.musicxml", "2 - B.MXL"]);
    build(dir.path(), Some(&engraver));
    assert!(engraver.drawn().is_empty());
}

#[test]
fn every_drawing_is_compressed_at_every_width() {
    let dir = library(&[
        ("1 - A.pdf", "a"),
        ("sources/1 - A.ly", "c'4"),
        ("sources/1 - A.tex", CHANT),
        CHANT_STYLE,
    ]);
    let engraver = FakeEngraver::default();
    let report = build(dir.path(), Some(&engraver));
    assert!(report.warnings.is_empty(), "{:?}", report.warnings);
    let mut compressed = std::mem::take(&mut *engraver.compressed.lock().expect("lock"));
    compressed.sort();
    let mut wanted: Vec<String> = ["gregorio", "lilypond"]
        .into_iter()
        .flat_map(|program| {
            NOTATION_WIDTHS.map(|width| {
                let text = if program == "lilypond" { "c'4" } else { CHANT };
                if width == NOTATION_WIDTHS[0] {
                    format!("{program}: {text}")
                } else {
                    format!("{program} {width}: {text}")
                }
            })
        })
        .collect();
    wanted.sort();
    assert_eq!(compressed, wanted);
}

#[test]
fn a_drawing_qpdf_cannot_compress_is_kept_as_drawn() {
    let dir = library(&[
        ("1 - A.pdf", "a"),
        ("sources/1 - A.ly", "unsqueezable"),
        ("2 - B.pdf", "b"),
        ("sources/2 - B.ly", "b"),
    ]);
    let report = build(dir.path(), Some(&FakeEngraver::default()));
    assert!(report.errors.is_empty(), "{:?}", report.errors);
    assert_eq!(
        report.warnings,
        ["\"1 - A.pdf\": the modern notation is not compressed: qpdf failed: squeezed"]
    );
    assert_eq!(
        notation(dir.path(), "1 - A.pdf").widths,
        NOTATION_WIDTHS,
        "drawn at every width"
    );
    assert_eq!(
        fs::read_to_string(pdf(dir.path(), "1 - A.pdf", "modern")).expect("pdf"),
        "lilypond: unsqueezable"
    );
}

#[test]
fn without_qpdf_the_drawings_are_kept_as_drawn_with_one_warning() {
    let dir = library(&[
        ("1 - A.pdf", "a"),
        ("sources/1 - A.ly", "a"),
        ("2 - B.pdf", "b"),
        ("sources/2 - B.ly", "b"),
    ]);
    let engraver = FakeEngraver {
        no_qpdf: true,
        ..FakeEngraver::default()
    };
    let report = build(dir.path(), Some(&engraver));
    assert!(report.errors.is_empty(), "{:?}", report.errors);
    assert_eq!(
        report.warnings,
        ["qpdf is not installed; the drawings are not compressed"]
    );
    assert_eq!(
        report.notes.last().map(String::as_str),
        Some("notation: 2 drawn, 0 unchanged, 0 without notes, 0 failed, not compressed: no qpdf")
    );
    assert_eq!(
        fs::read_to_string(pdf(dir.path(), "2 - B.pdf", "modern")).expect("pdf"),
        "lilypond: b"
    );
    // Nothing to draw, nothing to say.
    let report = build(dir.path(), Some(&engraver));
    assert!(report.warnings.is_empty(), "{:?}", report.warnings);
}

#[test]
fn ly_wins_over_musicxml() {
    let dir = library(&[
        ("1 - A.pdf", "a"),
        ("sources/1 - A.ly", "a"),
        ("sources/1 - A.MusicXML", "a"),
        ("sources/1 - A.mxl", "a"),
        ("2 - B.pdf", "b"),
        ("sources/2 - B.musicxml", "b"),
        ("sources/2 - B.mxl", "b"),
    ]);
    let engraver = FakeEngraver::default();
    let report = build(dir.path(), Some(&engraver));
    assert_eq!(engraver.drawn(), ["1 - A.ly", "2 - B.musicxml"]);
    assert!(report.warnings.is_empty(), "{:?}", report.warnings);
    assert_eq!(
        report.notes.last().map(String::as_str),
        Some(
            "not used, as the score has a better source: \
             \"1 - A.MusicXML\", \"1 - A.mxl\", \"2 - B.mxl\""
        )
    );
}

#[test]
fn a_changed_musicxml_is_drawn_again() {
    let files = [
        ("1 - A.pdf", "a"),
        ("sources/1 - A.musicxml", "first, other"),
        ("sources/style.ily", "style"),
        ("sources/other.ly", "other"),
    ];
    let change = |name: &'static str| move |dir: &Path| write(dir, &[(name, "new")]);
    assert_eq!(
        drawn_after(&files, change("sources/1 - A.musicxml")),
        ["1 - A.musicxml"]
    );
    assert!(drawn_after(&files, change("sources/style.ily")).is_empty());
    assert!(drawn_after(&files, change("sources/other.ly")).is_empty());

    let dir = library(&files);
    build(dir.path(), Some(&FakeEngraver::default()));
    write(dir.path(), &[("sources/1 - A.musicxml", "new")]);
    let report = check_with(dir.path(), &Fakes, &Fakes).expect("check");
    assert_eq!(
        report.warnings,
        [
            "\"1 - A.pdf\": the modern drawing is older than its source; run `notae build --notation`"
        ]
    );
}

#[test]
fn a_broken_musicxml_is_a_warning() {
    let dir = library(&[("1 - A.pdf", "a"), ("sources/1 - A.mxl", "a")]);
    build(dir.path(), Some(&FakeEngraver::default()));
    let old = pdf(dir.path(), "1 - A.pdf", "modern");
    assert!(old.is_file());
    write(dir.path(), &[("sources/1 - A.mxl", "broken")]);
    let report = build(dir.path(), Some(&FakeEngraver::default()));
    assert!(report.errors.is_empty());
    assert_eq!(
        report.warnings,
        ["\"1 - A.pdf\": the modern notation was not drawn: boom"]
    );
    assert!(!old.exists());
    assert_eq!(scores(dir.path())[0].notation, None);
}

/// Needs lualatex with Gregorio and poppler: `cargo test -p notae-cli -- --ignored`.
#[test]
#[ignore = "runs LuaLaTeX and Gregorio"]
fn renders_a_real_chant_line_by_line() {
    let dir = tempfile::tempdir().expect("tmp");
    let gabc = format!(
        "name: Kyrie;\n%%\n(c4) KY(f)ri(gf)e(d) *() {}(::)",
        "e(f)lé(gh)i(g)son.(f) (,) ".repeat(12)
    );
    write(
        dir.path(),
        &[
            (
                "sources/1 - It's, (ą)!.tex",
                "\\documentclass{article}\n\\usepackage{gregoriotex}\n\\begin{document}\n\
                 \\section*{Title}\n\\gregorioscore[a]{gabc/kyrie.gabc}\n\nThe end.\n\\end{document}\n",
            ),
            ("sources/gabc/kyrie.gabc", &gabc),
        ],
    );
    let source = dir.path().join("sources/1 - It's, (ą)!.tex");
    let out = dir.path().join("chant.pdf");
    Programs.gregorio(&source, 120, &out).expect("draws");
    let again = dir.path().join("again.pdf");
    Programs.gregorio(&source, 120, &again).expect("draws");
    assert_eq!(fs::read(&out).expect("pdf"), fs::read(&again).expect("pdf"));

    let pages = notae_cli::Pdfinfo.pages(&out).expect("pages");
    let text = |page: u32| {
        let page = page.to_string();
        let output = std::process::Command::new("pdftotext")
            .args(["-f", &page, "-l", &page])
            .arg(&out)
            .arg("-")
            .output()
            .expect("pdftotext");
        String::from_utf8_lossy(&output.stdout).trim().to_owned()
    };
    assert!(pages >= 4, "{pages}");
    assert_eq!(text(1), "Title");
    assert_eq!(text(pages), "The end.");
    assert!((1..=pages).all(|page| !text(page).is_empty()));
    let left = fs::read_dir(dir.path().join("sources/gabc")).expect("list");
    assert_eq!(left.count(), 1, "nothing is written into sources/");
    assert_eq!(fs::read_dir(dir.path()).expect("list").count(), 3);

    // Narrow lines are more lines, on narrower pages.
    Programs.gregorio(&source, 60, &out).expect("draws");
    let narrow = widths(&out);
    Programs.gregorio(&source, 270, &again).expect("draws");
    let wide = widths(&again);
    assert!(
        narrow.len() > wide.len() && narrow[0] < wide[0] / 3.0,
        "{narrow:?} {wide:?}"
    );
}

/// The width of each page in points.
fn widths(pdf: &Path) -> Vec<f64> {
    let info = std::process::Command::new("pdfinfo")
        .args(["-f", "1", "-l", "99"])
        .arg(pdf)
        .output()
        .expect("pdfinfo");
    String::from_utf8_lossy(&info.stdout)
        .lines()
        .filter(|line| line.starts_with("Page ") && line.contains("size:"))
        .filter_map(|line| line.split_whitespace().nth(3)?.parse().ok())
        .collect()
}

/// Needs LilyPond and poppler: `cargo test -p notae-cli -- --ignored`.
#[test]
#[ignore = "runs LilyPond"]
fn renders_a_real_score_with_no_blank_page_and_one_width() {
    let dir = tempfile::tempdir().expect("tmp");
    write(
        dir.path(),
        &[
            (
                "sources/1 - It's, (ą)!.ly",
                "\\version \"2.24.0\"\n\\include \"gr/tune.ily\"\n\\markup \"Title\"\n\
                 \\markup \\vspace #2\n\\score { { \\tune \\break \\tune } }\n\\markup \"The end.\"\n",
            ),
            ("sources/gr/tune.ily", "tune = { c'1 d' }"),
        ],
    );
    let source = dir.path().join("sources/1 - It's, (ą)!.ly");
    let out = dir.path().join("modern.pdf");
    Programs.lilypond(&source, 120, &out).expect("draws");

    // The source's break is for its paper: both tunes fit on one line.
    let widths = widths(&out);
    assert_eq!(widths.len(), 3, "{widths:?}");
    assert!(widths.iter().all(|w| *w == widths[0]), "{widths:?}");
    // The sources, the drawing and its bar map.
    assert_eq!(fs::read_dir(dir.path()).expect("list").count(), 3);

    // A long tune takes more lines, on narrower pages, when the lines are narrow.
    let long = format!("tune = {{ {} }}", "c'4 d' e' f' ".repeat(24));
    write(dir.path(), &[("sources/gr/tune.ily", &long)]);
    let pages_at = |width: u32| {
        Programs.lilypond(&source, width, &out).expect("draws");
        let widths = self::widths(&out);
        assert!(
            widths.iter().all(|w| *w == widths[0]),
            "{width}: {widths:?}"
        );
        (widths.len(), widths[0])
    };
    let (narrow, wide) = (pages_at(60), pages_at(270));
    assert!(
        narrow.0 > wide.0 + 2 && narrow.1 < wide.1 / 3.0,
        "{narrow:?} {wide:?}"
    );
}

/// Needs LilyPond and poppler: `cargo test -p notae-cli -- --ignored`.
#[test]
#[ignore = "runs LilyPond"]
fn a_real_score_gets_a_bar_map_of_its_lines() {
    let dir = tempfile::tempdir().expect("tmp");
    let first = "c'4 d' e' f' ".repeat(24);
    let second = "g'2 a' ".repeat(4);
    write(
        dir.path(),
        &[(
            "sources/1 - A.ly",
            &format!(
                "\\version \"2.24.0\"\n\\markup \"Title\"\n\\score {{ {{ {first} }} }}\n\
                 \\markup \"Verse 2\"\n\\score {{ {{ {second} }} }}\n"
            ),
        )],
    );
    let source = dir.path().join("sources/1 - A.ly");
    for width in [60, 270] {
        let out = dir.path().join(format!("modern-{width}.pdf"));
        Programs.lilypond(&source, width, &out).expect("draws");
        let text = fs::read_to_string(dir.path().join(format!("modern-{width}.bars.json")))
            .expect("bar map");
        let map = BarMap::from_json(&text).expect("parses");
        assert_eq!(map.lines.len(), widths(&out).len(), "{width}: {text}");
        // Words have no bars.
        assert!(map.lines[0].is_empty(), "{width}: {text}");
        // Every bar once, in order, through both pieces.
        let mut bars: Vec<u32> = map.lines.iter().flatten().map(|span| span.bar).collect();
        bars.dedup();
        assert_eq!(bars, (1..=28).collect::<Vec<_>>(), "{width}: {text}");
        for line in map.lines.iter().filter(|line| !line.is_empty()) {
            // The bars run left to right, one after another, across the line inside its margins.
            for pair in line.windows(2) {
                assert!(
                    (pair[0].to - pair[1].from).abs() < 0.001,
                    "{width}: {line:?}"
                );
            }
            assert!(
                line.iter().all(|span| span.from < span.to),
                "{width}: {line:?}"
            );
            let (first, last) = (line[0], line[line.len() - 1]);
            assert!(first.from > 0.01 && first.from < 0.2, "{width}: {line:?}");
            assert!(last.to > 0.3 && last.to < 0.99, "{width}: {line:?}");
        }
    }
}

/// Needs LilyPond, qpdf and poppler: `cargo test -p notae-cli -- --ignored`.
#[test]
#[ignore = "runs LilyPond and qpdf"]
fn qpdf_makes_a_real_drawing_smaller_the_same_each_time() {
    let dir = tempfile::tempdir().expect("tmp");
    let tune = format!("{{ {} }}", "c'4 d' e' f' ".repeat(24));
    write(dir.path(), &[("sources/1 - A.ly", &tune)]);
    let source = dir.path().join("sources/1 - A.ly");
    let out = dir.path().join("modern-60.pdf");
    Programs.lilypond(&source, 60, &out).expect("draws");
    let drawn = fs::read(&out).expect("pdf");
    let pages = widths(&out);
    Programs.compress(&out).expect("compresses");
    let small = fs::read(&out).expect("pdf");
    assert!(
        small.len() < drawn.len(),
        "{} → {}",
        drawn.len(),
        small.len()
    );
    assert_eq!(widths(&out), pages);
    assert_eq!(fs::read_dir(dir.path()).expect("list").count(), 3);
    fs::write(&out, &drawn).expect("write");
    Programs.compress(&out).expect("compresses");
    assert_eq!(fs::read(&out).expect("pdf"), small);
}

/// Needs LilyPond and poppler: `cargo test -p notae-cli -- --ignored`.
#[test]
#[ignore = "runs LilyPond"]
fn a_real_score_that_keeps_its_own_breaks_still_fits_every_width() {
    let dir = tempfile::tempdir().expect("tmp");
    let bars = "c'4 d' e' f' ".repeat(40);
    let score = format!(
        "\\version \"2.24.0\"\n\\paper {{ line-width = 250\\mm }}\n\
         \\header {{ title = \"A title much wider than sixty millimetres, as some are\" }}\n\
         \\bookpart {{ \\paper {{ left-margin = 30\\mm }}\n\
         \\score {{ \\new Staff \\with {{ instrumentName = \"Soprani\" }} {{ \\autoLineBreaksOff {bars} }}\n\
         \\layout {{ \\context {{ \\Score \\override NonMusicalPaperColumn.line-break-permission = ##f }} }} }} }}\n\
         \\markup \\column {{ \"Words that do not wrap and are much wider than the line\" }}\n"
    );
    write(dir.path(), &[("sources/1.ly", &score)]);
    let source = dir.path().join("sources/1.ly");
    let out = dir.path().join("modern.pdf");
    for width in NOTATION_WIDTHS {
        Programs.lilypond(&source, width, &out).expect("draws");
        let widths = widths(&out);
        let mm = |points: f64| points * 25.4 / 72.0;
        // The width and 3.5 mm on each side.
        assert!(
            widths
                .iter()
                .all(|w| (mm(*w) - f64::from(width) - 7.0).abs() < 1.0),
            "{width}: {widths:?}"
        );
        assert!(widths.len() > 3, "{width}: {widths:?}");
    }
}

/// Needs LilyPond and poppler: `cargo test -p notae-cli -- --ignored`.
#[test]
#[ignore = "runs LilyPond"]
fn a_real_score_in_parts_without_a_paper_of_their_own_is_drawn() {
    let dir = tempfile::tempdir().expect("tmp");
    let part = format!("\\bookpart {{ {{ {} }} }}\n", "c'4 d' e' f' ".repeat(20));
    let score = format!("\\version \"2.24.0\"\n{part}{part}");
    write(dir.path(), &[("sources/1.ly", &score)]);
    let source = dir.path().join("sources/1.ly");
    let out = dir.path().join("modern.pdf");
    Programs.lilypond(&source, 60, &out).expect("draws");
    let widths = widths(&out);
    assert!(widths.len() > 3, "{widths:?}");
    assert!(
        widths.iter().all(|w| (w * 25.4 / 72.0 - 67.0).abs() < 1.0),
        "{widths:?}"
    );
}

const MELODY: &str = include_str!("fixtures/musicxml/melody.musicxml");
const PIANO: &str = include_str!("fixtures/musicxml/piano.musicxml");

/// A compressed MusicXML file, as MuseScore writes it.
fn mxl(score: &str) -> Vec<u8> {
    use std::io::Write;
    let container = "<?xml version=\"1.0\" encoding=\"UTF-8\"?><container><rootfiles>\
        <rootfile full-path=\"score.xml\"/></rootfiles></container>";
    let mut zip = zip::ZipWriter::new(std::io::Cursor::new(Vec::new()));
    for (name, text) in [("META-INF/container.xml", container), ("score.xml", score)] {
        zip.start_file(name, zip::write::SimpleFileOptions::default())
            .expect("entry");
        zip.write_all(text.as_bytes()).expect("write");
    }
    zip.finish().expect("zip").into_inner()
}

/// Needs LilyPond and poppler: `cargo test -p notae-cli -- --ignored`.
#[test]
#[ignore = "runs musicxml2ly and LilyPond"]
fn renders_real_musicxml_at_the_width_it_is_asked_for() {
    let dir = tempfile::tempdir().expect("tmp");
    let out = dir.path().join("modern.pdf");
    let text = || {
        let output = std::process::Command::new("pdftotext")
            .arg(&out)
            .arg("-")
            .output()
            .expect("pdftotext");
        String::from_utf8_lossy(&output.stdout).into_owned()
    };
    // The lines must not depend on the paper the file was laid out for.
    let small_paper = MELODY.replace("<page-width>1200", "<page-width>700");
    assert_ne!(small_paper, MELODY);
    for (name, score, pages, words) in [
        (
            "1 - It's, (ą)!.musicxml",
            small_paper.into_bytes(),
            5,
            [
                "Żółty księżyc",
                "Łucja Święcicka",
                "źdźbła",
                "płaszcz",
                "zmę",
                "Em",
            ]
            .as_slice(),
        ),
        (
            "2.MXL",
            mxl(PIANO),
            3,
            &["Mała etiuda", "Józef Gąska", "Fortepian"],
        ),
    ] {
        let source = dir.path().join(name);
        fs::write(&source, score).expect("write");
        Programs.musicxml(&source, 120, &out).expect("draws");
        let widths = widths(&out);
        assert_eq!(widths.len(), pages, "{name}: {widths:?}");
        assert!(widths.iter().all(|w| *w == widths[0]), "{name}: {widths:?}");
        // A 120 mm line and 3.5 mm on each side, in points.
        assert!((358.0..362.0).contains(&widths[0]), "{name}: {widths:?}");
        let text = text();
        for word in words {
            assert!(text.contains(word), "{name}: no {word:?} in {text}");
        }
        fs::remove_file(&source).expect("remove");
        fs::remove_file(&out).expect("remove");
        // A MusicXML drawing has a bar map too.
        fs::remove_file(out.with_extension("bars.json")).expect("bar map");
    }
    for (name, content, why) in [
        ("empty.musicxml", "", "musicxml2ly failed"),
        ("cut.musicxml", &MELODY[..2000], "musicxml2ly failed"),
        (
            "no-music.musicxml",
            "<score-partwise/>",
            "musicxml2ly failed",
        ),
        ("by-time.musicxml", "<score-timewise/>", "score-timewise"),
        ("plain.mxl", MELODY, "not a compressed MusicXML file"),
    ] {
        let source = dir.path().join(name);
        fs::write(&source, content).expect("write");
        let error = Programs.musicxml(&source, 120, &out).expect_err(name);
        assert!(error.contains(why), "{name}: {error}");
        assert!(!out.exists(), "{name}");
        fs::remove_file(&source).expect("remove");
    }
    assert_eq!(fs::read_dir(dir.path()).expect("list").count(), 0);
}
