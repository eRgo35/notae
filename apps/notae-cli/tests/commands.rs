//! Tests of the commands that start, describe and clean a library, and of the folder they use.

use std::collections::BTreeMap;
use std::fs;
use std::path::Path;
use std::process::Command;

use notae_cli::{
    Engraver, FontChecker, FontsError, Format, PageCounter, PageReader, ReadError, Renderer,
    Report, check_with, clean, info, init, ocr, pack, read_index, run,
};

/// Stands for every external program; a PDF has four pages and good fonts.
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

    fn page_widths(&self, _pdf: &Path) -> Result<Vec<f64>, String> {
        Ok(Vec::new())
    }
}

impl FontChecker for Fakes {
    fn without_unicode(&self, _pdf: &Path) -> Result<Vec<String>, FontsError> {
        Ok(Vec::new())
    }
}

impl Engraver for Fakes {
    fn lilypond(&self, _source: &Path, _width: u32, out: &Path) -> Result<(), String> {
        fs::write(out, b"lines").map_err(|e| e.to_string())
    }

    fn musicxml(&self, source: &Path, _width: u32, out: &Path) -> Result<(), String> {
        self.lilypond(source, 120, out)
    }

    fn gregorio(&self, source: &Path, _width: u32, out: &Path) -> Result<(), String> {
        self.lilypond(source, 120, out)
    }

    fn missing(&self, _format: Format) -> Option<&'static str> {
        None
    }

    fn compress(&self, _pdf: &Path) -> Result<(), String> {
        Ok(())
    }

    fn can_compress(&self) -> bool {
        true
    }
}

/// Reads the same text from every PDF.
impl PageReader for Fakes {
    fn check_lang(&self, _lang: &str) -> Result<(), String> {
        Ok(())
    }

    /// A PDF has text when its content says so.
    fn has_text(&self, pdf: &Path) -> Result<bool, ReadError> {
        let content = fs::read_to_string(pdf).map_err(|e| ReadError::Failed(e.to_string()))?;
        if content == "broken" {
            return Err(ReadError::Failed("broken".to_owned()));
        }
        Ok(content == "has text")
    }

    fn text(&self, _pdf: &Path, _lang: &str) -> Result<String, ReadError> {
        Ok("Ave, Maria".to_owned())
    }
}

/// A `pdftotext` that is not installed.
struct NoReader;

impl PageReader for NoReader {
    fn check_lang(&self, _lang: &str) -> Result<(), String> {
        Ok(())
    }

    fn has_text(&self, _pdf: &Path) -> Result<bool, ReadError> {
        Err(ReadError::Missing("cannot run pdftotext".to_owned()))
    }

    fn text(&self, pdf: &Path, _lang: &str) -> Result<String, ReadError> {
        self.has_text(pdf).map(|_| String::new())
    }
}

/// Three scores: two in a section, one with text, one with a source to draw.
const INDEX: &str = "ID,Tytuł,Nazwa pliku,Tekst OCR\n\
    301,A,301 - A.pdf,tekst\n302,B,302 - B.pdf,\n7,C,inne pieśni/7 - C.pdf,\n";
const LAYOUT: &str = r#"{"name":"Schola","sections":[{"from":300,"to":399,"name":"Adwent"},{"from":400,"to":499,"name":"Post"}]}"#;
const LIBRARY: [(&str, &str); 6] = [
    ("301 - A.pdf", "aaa"),
    ("302 - B.pdf", "bbb"),
    ("inne pieśni/7 - C.pdf", "cccc"),
    ("sources/301 - A.ly", "ly"),
    ("Indeks.csv", INDEX),
    ("notae.json", LAYOUT),
];

fn write(dir: &Path, files: &[(&str, &str)]) {
    for (name, content) in files {
        let path = dir.join(name);
        if let Some(parent) = path.parent() {
            fs::create_dir_all(parent).expect("mkdir");
        }
        fs::write(path, content).expect("write");
    }
}

fn folder(files: &[(&str, &str)]) -> tempfile::TempDir {
    let dir = tempfile::tempdir().expect("tmp");
    write(dir.path(), files);
    dir
}

fn build(dir: &Path) -> Report {
    run(dir, &Fakes, &Fakes, Some(&Fakes)).expect("build")
}

fn check(source: &Path) -> Report {
    check_with(source, &Fakes, &Fakes).expect("check")
}

/// [`LIBRARY`], built.
fn built() -> tempfile::TempDir {
    let dir = folder(&LIBRARY);
    assert!(build(dir.path()).errors.is_empty());
    dir
}

/// Every file below `dir` with its content.
fn tree(dir: &Path) -> BTreeMap<String, Vec<u8>> {
    let mut files = BTreeMap::new();
    for item in fs::read_dir(dir).expect("list") {
        let path = item.expect("item").path();
        let name = path
            .file_name()
            .expect("name")
            .to_string_lossy()
            .into_owned();
        if path.is_dir() {
            files.insert(format!("{name}/"), Vec::new());
            for (below, content) in tree(&path) {
                files.insert(format!("{name}/{below}"), content);
            }
        } else {
            files.insert(name, fs::read(&path).expect("read"));
        }
    }
    files
}

/// Runs the tool in `dir` with no external programs: its exit code, stdout and stderr.
fn notae(dir: &Path, args: &[&str]) -> (Option<i32>, String, String) {
    let no_programs = tempfile::tempdir().expect("tmp");
    notae_with(dir, args, no_programs.path())
}

fn notae_with(dir: &Path, args: &[&str], programs: &Path) -> (Option<i32>, String, String) {
    let output = Command::new(env!("CARGO_BIN_EXE_notae"))
        .args(args)
        .current_dir(dir)
        .env("PATH", programs)
        .output()
        .expect("run notae");
    let text = |bytes| String::from_utf8_lossy(bytes).into_owned();
    (
        output.status.code(),
        text(&output.stdout),
        text(&output.stderr),
    )
}

#[test]
fn build_outside_a_library_points_to_init() {
    for command in ["build", "check", "pack", "ocr", "info", "clean"] {
        let dir = folder(&[("notes.txt", "x")]);
        let before = tree(dir.path());
        let (code, _, stderr) = notae(dir.path(), &[command]);
        assert_eq!(code, Some(1), "{command}: {stderr}");
        let errors: Vec<_> = stderr.lines().filter(|l| l.starts_with("error")).collect();
        assert_eq!(errors.len(), 1, "{command}: {stderr}");
        let name = fs::canonicalize(dir.path()).expect("path");
        assert!(
            errors[0].contains(&name.display().to_string()),
            "{command}: {stderr}"
        );
        assert!(errors[0].contains("notae init"), "{command}: {stderr}");
        assert_eq!(tree(dir.path()), before, "{command}");
    }
}

#[test]
fn build_without_an_index_points_to_init() {
    let dir = folder(&[("1 - A.pdf", "a")]);
    let report = build(dir.path());
    assert_eq!(report.errors.len(), 1);
    assert!(report.errors[0].contains("no Indeks.csv"), "{report:?}");
    assert!(report.errors[0].contains("notae init"), "{report:?}");
}

#[test]
fn every_command_works_in_the_current_folder() {
    let dir = folder(&[]);
    for command in ["init", "build", "check", "pack", "ocr", "info", "clean"] {
        let (code, _, stderr) = notae(dir.path(), &[command]);
        assert_eq!(code, Some(0), "{command}: {stderr}");
    }
    assert!(!dir.path().join(".notae").exists(), "cleaned");
}

#[test]
fn the_help_lists_every_command_and_ends_with_an_example() {
    let dir = folder(&[]);
    let (code, help, _) = notae(dir.path(), &["--help"]);
    assert_eq!(code, Some(0));
    for command in [
        "init", "build", "check", "pack", "unpack", "ocr", "info", "doctor", "clean",
    ] {
        let line = |l: &&str| l.trim_start().starts_with(&format!("{command} "));
        assert_eq!(help.lines().filter(line).count(), 1, "{command}: {help}");
    }
    assert!(
        help.trim_end().ends_with("  cd my-library\n  notae build"),
        "{help}"
    );
}

#[test]
fn pack_names_the_package_after_the_folder() {
    let dir = tempfile::tempdir().expect("tmp");
    let library = dir.path().join("Moja schola 1.2");
    write(&library, &LIBRARY);
    build(&library);

    // In the library itself, twice: the first package is no part of the second.
    let package = library.join("Moja schola 1.2.ntz");
    let (code, _, stderr) = notae(&library, &["pack"]);
    assert_eq!(code, Some(0), "{stderr}");
    let first = fs::read(&package).expect("package");
    assert_eq!(check(&library).errors, Vec::<String>::new());
    assert_eq!(check(&library).warnings, Vec::<String>::new());
    let (code, _, stderr) = notae(&library, &["pack"]);
    assert_eq!(code, Some(0), "{stderr}");
    assert_eq!(fs::read(&package).expect("package"), first);

    // From elsewhere: in the current folder.
    let elsewhere = folder(&[]);
    let path = library.display().to_string();
    let (code, _, stderr) = notae(elsewhere.path(), &["pack", &path]);
    assert_eq!(code, Some(0), "{stderr}");
    let there = elsewhere.path().join("Moja schola 1.2.ntz");
    assert_eq!(fs::read(there).expect("package"), first);
}

#[test]
fn pack_without_a_name_never_replaces_a_foreign_file() {
    let dir = tempfile::tempdir().expect("tmp");
    let library = dir.path().join("schola");
    write(&library, &LIBRARY);
    build(&library);
    let package = library.join("schola.ntz");
    let zip = |name: &str, content: &[u8]| {
        let mut zip = zip::ZipWriter::new(std::io::Cursor::new(Vec::new()));
        zip.start_file(name, zip::write::SimpleFileOptions::default())
            .expect("start");
        std::io::Write::write_all(&mut zip, content).expect("write");
        zip.finish().expect("finish").into_inner()
    };
    for foreign in [
        b"my notes".to_vec(),
        zip("photo.png", b"x"),
        zip(".notae/library.json", b"not ours"),
    ] {
        fs::write(&package, &foreign).expect("write");
        let (code, _, stderr) = notae(&library, &["pack"]);
        assert_eq!(code, Some(1), "{stderr}");
        assert!(stderr.contains("schola.ntz"), "{stderr}");
        assert!(stderr.contains("-o"), "{stderr}");
        assert_eq!(fs::read(&package).expect("kept"), foreign);
    }
    // Named, it is replaced as before.
    let (code, _, stderr) = notae(&library, &["pack", "-o", "schola.ntz"]);
    assert_eq!(code, Some(0), "{stderr}");
    assert_eq!(notae(&library, &["pack"]).0, Some(0));

    #[cfg(unix)]
    {
        let real = dir.path().join("real.ntz");
        fs::rename(&package, &real).expect("move");
        std::os::unix::fs::symlink(&real, &package).expect("link");
        assert_eq!(notae(&library, &["pack"]).0, Some(1), "a link is not ours");
        assert!(fs::symlink_metadata(&package).expect("there").is_symlink());
    }
}

#[test]
fn init_then_build_then_check_is_clean() {
    let dir = folder(&[
        ("001 - Ave, \"Maria\".pdf", "a"),
        ("pieśni/012 - Bóg.PDF", "b"),
        ("bez numeru.pdf", "c"),
        ("1200 - =2+3.pdf", "d"),
        ("1201 - - @ plus+.pdf", "g"),
        // The same number again, which `build` would refuse.
        ("pieśni/1 - Inna.pdf", "e"),
        ("sources/99 - Not a score.pdf", "f"),
    ]);
    let report = init(dir.path()).expect("init");
    assert_eq!(report.warnings.len(), 1, "{report:?}");
    assert!(report.warnings[0].contains("number 1 "), "{report:?}");

    let csv = fs::read_to_string(dir.path().join("Indeks.csv")).expect("csv");
    assert_eq!(
        csv,
        "\u{feff}ID,Tytuł,Autor,Rodzaj,Tagi,Nazwa pliku,Tekst OCR,Wersje\n\
         1,\"Ave, \"\"Maria\"\"\",,,,\"001 - Ave, \"\"Maria\"\".pdf\",,\n\
         1200,2+3,,,,1200 - =2+3.pdf,,\n\
         1201,plus+,,,,1201 - - @ plus+.pdf,,\n\
         ,bez numeru,,,,bez numeru.pdf,,\n\
         12,Bóg,,,,pieśni/012 - Bóg.PDF,,\n\
         ,Inna,,,,pieśni/1 - Inna.pdf,,\n"
    );
    let layout = notae_cli::read_layout(dir.path())
        .expect("valid")
        .expect("there");
    let name = fs::canonicalize(dir.path()).expect("path");
    let name = name.file_name().expect("name").to_string_lossy();
    assert_eq!(layout.name.as_deref(), Some(&*name));
    assert_eq!(layout.scrollbar_step, Some(10));
    assert!(layout.sections.is_empty());

    for report in [build(dir.path()), check(dir.path())] {
        assert!(report.errors.is_empty(), "{report:?}");
        assert!(report.warnings.is_empty(), "{report:?}");
    }
}

#[test]
fn ocr_fills_an_index_that_init_made() {
    let dir = folder(&[("1 - A.pdf", "a")]);
    init(dir.path()).expect("init");
    ocr(dir.path(), "pol", &Fakes).expect("ocr");
    let rows = read_index(&dir.path().join("Indeks.csv")).expect("valid");
    assert_eq!(rows["1 - A.pdf"].text.as_deref(), Some("Ave, Maria"));
    assert_eq!(rows["1 - A.pdf"].id, Some(1));
}

#[test]
fn init_leaves_out_a_name_the_index_cannot_hold() {
    for (name, refused_by_check) in [
        // Cells are trimmed when read, so this row would name a file that is not there.
        (" 1 - A.pdf", false),
        // A spreadsheet would read these as formulas.
        ("=x.pdf", false),
        ("-a/1 - A.pdf", false),
        ("1 - A\nB.pdf", true),
        ("\t1 - A.pdf", true),
    ] {
        // The score with a row must not take the number that `build` gives the one without.
        let dir = folder(&[(name, "a"), ("z/1 - B.pdf", "b")]);
        let report = init(dir.path()).expect("init");
        assert!(!report.warnings.is_empty(), "{name:?}");
        assert!(
            report.warnings[0].contains(&format!("{name:?}")),
            "{report:?}"
        );
        assert!(report.warnings[0].contains("rename"), "{report:?}");
        let rows = read_index(&dir.path().join("Indeks.csv")).expect("valid");
        assert_eq!(rows.keys().collect::<Vec<_>>(), ["z/1 - B.pdf"]);

        let built = build(dir.path());
        assert!(built.errors.is_empty(), "{name:?}: {built:?}");
        assert_eq!(built.warnings, [format!("{name}: no row in Indeks.csv")]);
        let checked = check(dir.path());
        assert_eq!(
            checked.warnings,
            [format!("{name:?}: no row in Indeks.csv")]
        );
        assert_eq!(!checked.errors.is_empty(), refused_by_check, "{checked:?}");
        assert_eq!(
            checked
                .errors
                .iter()
                .any(|e| e.contains("control character")),
            refused_by_check,
            "{checked:?}"
        );
    }
}

#[test]
fn init_never_changes_existing_files() {
    for existing in ["Indeks.csv", "notae.json"] {
        let dir = folder(&[("1 - A.pdf", "a"), (existing, "mine\r\n")]);
        let report = init(dir.path()).expect("init");
        assert!(
            report
                .notes
                .iter()
                .any(|n| n.contains(existing) && n.contains("exists")),
            "{report:?}"
        );
        let kept = fs::read(dir.path().join(existing)).expect("kept");
        assert_eq!(kept, b"mine\r\n");
        assert!(dir.path().join("Indeks.csv").is_file());
        assert!(dir.path().join("notae.json").is_file());
        let before = tree(dir.path());
        init(dir.path()).expect("again");
        assert_eq!(tree(dir.path()), before);
    }
}

/// The line of `info` under this label, without the label.
fn line<'a>(text: &'a str, label: &str) -> &'a str {
    text.lines()
        .find_map(|line| line.strip_prefix(label))
        .unwrap_or_else(|| panic!("no {label} in:\n{text}"))
        .trim()
}

#[test]
fn info_counts_match_the_library() {
    let dir = built();
    let before = tree(dir.path());
    let text = info(dir.path(), &Fakes, &Fakes).expect("info");
    assert_eq!(line(&text, "Name"), "Schola");
    assert_eq!(line(&text, "Scores"), "3 (0.0 kB of PDFs)");
    assert_eq!(line(&text, "Sections"), "300-399 Adwent: 2");
    assert!(text.contains(" 400-499 Post: 0\n"), "{text}");
    assert!(text.contains(" outside them: 1\n"), "{text}");
    assert_eq!(line(&text, "No text"), "2, for `notae ocr` to read");
    assert_eq!(line(&text, "Drawings"), "0 chant, 1 modern");
    assert_eq!(line(&text, "Versions"), "0 scores");
    assert_eq!(line(&text, ".notae/"), "up to date");
    assert_eq!(tree(dir.path()), before, "reads only");
}

#[test]
fn info_counts_only_what_ocr_would_read() {
    let dir = built();
    let no_text = |reader: &(dyn PageReader + Sync)| {
        let text = info(dir.path(), &Fakes, reader).expect("info");
        line(&text, "No text").to_owned()
    };
    assert_eq!(no_text(&NoReader), "unknown: cannot run pdftotext");
    // One with text of its own, one that cannot be read, and one that has no row.
    write(
        dir.path(),
        &[
            ("302 - B.pdf", "has text"),
            ("inne pieśni/7 - C.pdf", "broken"),
            ("8 - D.pdf", "d"),
        ],
    );
    assert_eq!(
        no_text(&Fakes),
        "0, for `notae ocr` to read; 1 PDF could not be read"
    );
}

#[test]
fn info_shows_an_index_it_cannot_read() {
    for dir in [built(), folder(&LIBRARY)] {
        write(
            dir.path(),
            &[("Indeks.csv", "ID,Nazwa pliku\nx,301 - A.pdf\n")],
        );
        let (code, stdout, stderr) = notae(dir.path(), &["info"]);
        assert_eq!(code, Some(1), "{stdout}");
        assert!(stderr.contains("Indeks.csv: bad ID `x`"), "{stderr}");
    }
}

#[test]
fn info_says_when_the_sidecar_is_old_or_missing() {
    let edits: [fn(&Path); 4] = [
        |dir| write(dir, &[("Indeks.csv", &INDEX.replace("301,A", "301,Z"))]),
        |dir| write(dir, &[("302 - B.pdf", "new")]),
        |dir| fs::remove_dir_all(dir.join(".notae/thumbnails")).expect("rm"),
        |dir| fs::remove_file(dir.join("notae.json")).expect("rm"),
    ];
    for (i, edit) in edits.iter().enumerate() {
        let dir = built();
        edit(dir.path());
        let text = info(dir.path(), &Fakes, &Fakes).expect("info");
        assert!(
            line(&text, ".notae/").starts_with("not up to date"),
            "{i}: {text}"
        );
    }
    let dir = folder(&LIBRARY);
    let text = info(dir.path(), &Fakes, &Fakes).expect("info");
    assert!(line(&text, ".notae/").starts_with("missing"), "{text}");
    assert_eq!(line(&text, "Sections"), "300-399 Adwent: 2");
}

#[test]
fn info_reads_a_package() {
    let dir = built();
    let out = folder(&[]);
    let package = out.path().join("a.ntz");
    assert!(
        pack(dir.path(), &package, &[])
            .expect("pack")
            .errors
            .is_empty()
    );
    let text = info(&package, &Fakes, &Fakes).expect("info");
    assert_eq!(line(&text, "Sections"), "300-399 Adwent: 2");
    let wanted = "2 without text in library.json; a PDF may have text of its own";
    assert_eq!(line(&text, "No text"), wanted);
    let rest = |text: &str| {
        let lines = text.lines().filter(|l| !l.starts_with("No text"));
        lines.map(str::to_owned).collect::<Vec<_>>()
    };
    let folder = info(dir.path(), &Fakes, &Fakes).expect("info");
    assert_eq!(rest(&text), rest(&folder));
}

#[test]
fn info_refuses_an_unsafe_package() {
    let dir = folder(&[]);
    let package = dir.path().join("a.ntz");
    let mut zip = zip::ZipWriter::new(fs::File::create(&package).expect("create"));
    zip.start_file("../a.pdf", zip::write::SimpleFileOptions::default())
        .expect("start");
    zip.finish().expect("finish");
    let error = info(&package, &Fakes, &Fakes)
        .expect_err("unsafe")
        .to_string();
    assert!(error.contains("unsafe name"), "{error}");
}

#[cfg(unix)]
#[test]
fn doctor_names_a_missing_program_and_its_commands() {
    let dir = folder(&[]);
    let (code, text, _) = notae(dir.path(), &["doctor"]);
    assert_eq!(code, Some(1), "build always needs pdftoppm");
    for (program, command) in [
        ("pdftoppm", "build"),
        ("pdfinfo", "page sets"),
        ("pdfinfo", "start page"),
        ("pdffonts", "check"),
        ("pdftotext", "ocr"),
        ("tesseract", "ocr"),
        ("lilypond", "build --notation"),
        ("musicxml2ly", "build --notation (MusicXML)"),
        ("lualatex", "build --notation"),
        ("gregorio", "build --notation"),
    ] {
        let line = line(&text, program);
        assert!(line.starts_with("not found"), "{text}");
        assert!(line.contains(command), "{text}");
    }

    // A shell answers `-v` too; the others may be missing.
    std::os::unix::fs::symlink("/bin/sh", dir.path().join("pdftoppm")).expect("link");
    let (code, text, _) = notae_with(dir.path(), &["doctor"], dir.path());
    assert_eq!(code, Some(0), "{text}");
    assert!(!line(&text, "pdftoppm").contains("not found"), "{text}");
    assert!(line(&text, "lilypond").starts_with("not found"), "{text}");
}

/// A folder of shell scripts that stand for the external programs.
#[cfg(unix)]
fn programs(scripts: &[(&str, &str)]) -> tempfile::TempDir {
    use std::os::unix::fs::PermissionsExt;
    let dir = tempfile::tempdir().expect("tmp");
    for (name, script) in scripts {
        let path = dir.path().join(name);
        fs::write(&path, format!("#!/bin/sh\nPATH=/usr/bin:/bin\n{script}\n")).expect("write");
        fs::set_permissions(&path, fs::Permissions::from_mode(0o755)).expect("chmod");
    }
    dir
}

/// `pdftoppm` for the thumbnails, a LilyPond that passes its input on, and a
/// `pdfinfo` that finds a drawing as wide as the width in its name (`…-<width>.pdf`).
#[cfg(unix)]
const DRAWING: [(&str, &str); 3] = [
    ("pdftoppm", "for out; do :; done; echo png > \"$out.png\""),
    (
        "lilypond",
        "[ \"$1\" = --version ] || { cp source.ly lines.pdf; : > line-sizes; : > line-bars; }",
    ),
    (
        "pdfinfo",
        "for pdf; do :; done; w=${pdf##*-}; echo \"Page    1 size: $((${w%.pdf} * 72 / 25)) x 50 pts\"",
    ),
];

#[cfg(unix)]
#[test]
fn musicxml2ly_is_named_only_when_a_score_needs_it() {
    let dir = folder(&LIBRARY);
    let programs = programs(&DRAWING);
    let build = || notae_with(dir.path(), &["build", "--notation"], programs.path());
    let (code, _, text) = build();
    assert_eq!(code, Some(0), "{text}");
    write(dir.path(), &[("sources/302 - B.MusicXML", "xml")]);
    let (code, _, text) = build();
    assert_eq!(code, Some(1), "{text}");
    let wanted = "musicxml2ly is not installed; --notation needs it";
    assert_eq!(text.matches("is not installed").count(), 1, "{text}");
    assert!(text.contains(wanted), "{text}");
}

#[cfg(unix)]
#[test]
fn an_error_that_musicxml2ly_only_prints_is_a_warning() {
    let dir = folder(&LIBRARY);
    write(
        dir.path(),
        &[
            ("sources/302 - B.MusicXML", "good"),
            ("sources/7 - C.musicxml", "bad"),
        ],
    );
    let sources = tree(&dir.path().join("sources"));
    // Takes the last argument as its input. Writes a file and ends well in any case.
    let convert = "[ \"$1\" = --version ] && exit\nfor in; do :; done\ncp \"$in\" source.ly\n\
        echo \"from $in\" >> source.ly\n\
        grep -q bad \"$in\" && echo 'musicxml2ly: error: bad note' >&2\nexit 0";
    let mut scripts = DRAWING.to_vec();
    scripts.push(("musicxml2ly", convert));
    let programs = programs(&scripts);
    let (code, _, text) = notae_with(dir.path(), &["build", "--notation"], programs.path());
    assert_eq!(code, Some(0), "{text}");
    let wanted = "\"inne pieśni/7 - C.pdf\": the modern notation was not drawn: \
        musicxml2ly failed: musicxml2ly: error: bad note";
    assert!(text.contains(wanted), "{text}");
    let drawn = tree(&dir.path().join(".notae/notation"));
    assert_eq!(
        drawn.len(),
        26,
        "two drawings of six widths with their bar maps in their folders: {drawn:?}"
    );
    assert!(
        drawn
            .values()
            .any(|pdf| pdf == b"goodfrom score.musicxml\n"),
        "{drawn:?}"
    );
    assert_eq!(tree(&dir.path().join("sources")), sources);
}

#[cfg(unix)]
#[test]
fn code_in_a_converted_score_never_reaches_lilypond() {
    let dir = folder(&LIBRARY);
    let ran = dir.path().join("ran");
    let converted = "x = \"fine\" #(system \"touch everything and then some more\")\n";
    write(dir.path(), &[("sources/302 - B.musicxml", converted)]);
    fs::remove_file(dir.path().join("sources/301 - A.ly")).expect("remove");
    let lilypond = format!("[ \"$1\" = --version ] || touch {}", ran.display());
    let programs = programs(&[
        DRAWING[0],
        DRAWING[2],
        DRAWING[2],
        ("lilypond", &lilypond),
        (
            "musicxml2ly",
            "[ \"$1\" = --version ] || cp score.musicxml source.ly",
        ),
    ]);
    let (code, _, text) = notae_with(dir.path(), &["build", "--notation"], programs.path());
    assert_eq!(code, Some(0), "{text}");
    let wanted = "\"302 - B.pdf\": the modern notation was not drawn: has something Notae does \
        not draw safely: #(system \"touch everything and then some more\")\n";
    assert!(text.contains(wanted), "{text}");
    assert!(!ran.exists(), "LilyPond was started");
    assert!(!dir.path().join(".notae/notation").exists());
}

#[cfg(unix)]
#[test]
fn qpdf_compresses_each_drawing_in_place() {
    let dir = folder(&LIBRARY);
    let args = dir.path().join("qpdf-args");
    // Writes its input and "small" to its output, the last argument, and keeps its arguments.
    let qpdf = format!(
        "[ \"$1\" = --version ] && exit\necho \"$*\" >> {}\n\
         for out; do :; done\neval in=\\${{$(($# - 1))}}\n\
         {{ cat \"$in\"; echo small; }} > \"$out\"",
        args.display()
    );
    let mut scripts = DRAWING.to_vec();
    scripts.push(("qpdf", &qpdf));
    let programs = programs(&scripts);
    let (code, _, text) = notae_with(dir.path(), &["build", "--notation"], programs.path());
    assert_eq!(code, Some(0), "{text}");
    assert!(!text.contains("qpdf"), "{text}");
    let drawn = tree(&dir.path().join(".notae/notation"));
    let pdfs: Vec<_> = drawn
        .iter()
        .filter(|(name, _)| name.ends_with(".pdf"))
        .collect();
    assert!(!pdfs.is_empty(), "{drawn:?}");
    for (name, pdf) in pdfs {
        assert!(pdf.ends_with(b"small\n"), "{name}: {pdf:?}");
    }
    let args = fs::read_to_string(args).expect("qpdf ran");
    assert!(
        args.lines().all(|line| line.starts_with(
            "--object-streams=generate --recompress-flate --compression-level=9 --deterministic-id --warning-exit-0 /"
        )),
        "{args}"
    );
}

#[cfg(unix)]
#[test]
fn without_qpdf_a_build_still_draws_and_says_so_once() {
    let dir = folder(&LIBRARY);
    let programs = programs(&DRAWING);
    let (code, _, text) = notae_with(dir.path(), &["build", "--notation"], programs.path());
    assert_eq!(code, Some(0), "{text}");
    assert_eq!(text.matches("qpdf is not installed").count(), 1, "{text}");
    assert!(text.contains("not compressed: no qpdf"), "{text}");
}

#[test]
fn clean_then_build_gives_the_same_library() {
    let dir = folder(&LIBRARY);
    let originals = tree(dir.path());
    build(dir.path());
    let library = tree(dir.path());
    write(dir.path(), &[(".notae-staging/work/left.png", "png")]);
    let report = clean(dir.path()).expect("clean");
    assert_eq!(tree(dir.path()), originals);
    assert!(
        report.notes.iter().any(|n| n.contains("kB")),
        "says how much it freed: {report:?}"
    );
    assert!(
        report.notes[0].contains("3 thumbnails, 6 drawings,"),
        "{report:?}"
    );
    build(dir.path());
    assert_eq!(tree(dir.path()), library);
    clean(dir.path()).expect("clean");
    let report = clean(dir.path()).expect("nothing left to clean");
    assert_eq!(report.notes, ["Nothing to remove."]);
}

#[test]
fn clean_refuses_a_sidecar_that_is_not_ours() {
    let dir = built();
    write(dir.path(), &[(".notae/library.json", r#"{"books":[]}"#)]);
    let before = tree(dir.path());
    let error = clean(dir.path()).expect_err("refused").to_string();
    assert!(error.contains(".notae/library.json"), "{error}");
    assert_eq!(tree(dir.path()), before);
}

#[cfg(unix)]
#[test]
fn a_folder_that_cannot_be_read_does_not_hide_the_library() {
    use std::os::unix::fs::PermissionsExt;
    let dir = folder(&[("locked/x.txt", "x")]);
    let locked = dir.path().join("locked");
    let mode =
        |mode| fs::set_permissions(&locked, fs::Permissions::from_mode(mode)).expect("chmod");
    mode(0o000);
    let readable = fs::read_dir(&locked).is_ok();
    let results = ["check", "pack", "info", "clean"].map(|c| notae(dir.path(), &[c]));
    mode(0o755);
    // Root reads everything, so there is nothing to test.
    if readable {
        return;
    }
    for (code, _, stderr) in results {
        assert_eq!(code, Some(1));
        assert!(stderr.contains("notae init"), "{stderr}");
    }
}

#[test]
fn clean_needs_only_the_sidecar_or_the_staging_folder() {
    for made in [".notae/thumbnails/mine.txt", ".notae-staging/left.png"] {
        let dir = folder(&[(made, "x")]);
        clean(dir.path()).expect("clean");
        assert!(!dir.path().join(".notae-staging").exists());
    }
    // PDFs alone are no reason to look through the folder.
    let dir = folder(&[("deep/1 - A.pdf", "a")]);
    assert!(clean(dir.path()).is_err());
}

#[cfg(unix)]
#[test]
fn clean_leaves_links_and_unknown_files() {
    use std::os::unix::fs::symlink;
    let hash = "a".repeat(64);
    let outside = folder(&[
        ("library.json", "theirs"),
        (&format!("{hash}.png"), "theirs"),
        (&format!("{hash}/modern.pdf"), "theirs"),
    ]);
    let theirs = tree(outside.path());

    // `.notae` itself, or the staging folder, is a link: refused.
    for link in [".notae", ".notae-staging"] {
        let dir = folder(&LIBRARY);
        symlink(outside.path(), dir.path().join(link)).expect("link");
        let error = clean(dir.path()).expect_err("refused").to_string();
        assert!(error.contains(link), "{error}");
        assert!(fs::symlink_metadata(dir.path().join(link)).is_ok());
        assert_eq!(tree(outside.path()), theirs);
    }

    // Links and unknown files inside it stay, and so does what holds them.
    let dir = folder(&LIBRARY);
    run(dir.path(), &Fakes, &Fakes, None).expect("build");
    let notae = dir.path().join(".notae");
    symlink(outside.path(), notae.join("notation")).expect("link");
    let linked = notae.join(format!("thumbnails/{hash}.png"));
    symlink(outside.path().join("library.json"), &linked).expect("link");
    write(
        &notae,
        &[("thumbnails/mine.png", "mine"), ("notes.txt", "mine")],
    );
    let report = clean(dir.path()).expect("clean");
    assert_eq!(tree(outside.path()), theirs);
    assert!(fs::symlink_metadata(notae.join("notation")).is_ok());
    assert!(fs::symlink_metadata(&linked).is_ok());
    assert_eq!(fs::read(notae.join("notes.txt")).expect("mine"), b"mine");
    let left = fs::read_dir(notae.join("thumbnails")).expect("list");
    assert_eq!(left.count(), 2, "only mine.png and the link");
    assert!(!notae.join("library.json").exists());
    assert!(
        report.notes.iter().any(|n| n.contains("stays")),
        "{report:?}"
    );
}
