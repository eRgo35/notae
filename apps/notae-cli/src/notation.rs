//! Native notation: each score drawn from its source in `sources/`, one line of music per page.
//!
//! Known limits: a file whose name a macro builds is not noticed when it changes; in chant, rules
//! and colours set between paragraphs, and narrow lines that are not a chant's first, may look
//! different from the PDF.

use std::collections::{BTreeMap, BTreeSet};
use std::fs::{self, File};
use std::path::{Path, PathBuf};
use std::process::{Child, Command, ExitStatus, Stdio};
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::{Mutex, PoisonError};
use std::time::{Duration, Instant};

use notae_domain::{
    BarMap, BarSpan, NOTATION_WIDTHS, Notation, NotationKind, SIDECAR_FILE, SIDECAR_NOTATION,
    SidecarEntry, SidecarFile, bars_file, is_notation_file, notation_file,
};
use sha2::{Digest, Sha256};

use crate::build::{hex, is_sha256};
use crate::check::one_line;
use crate::doctor::{GREGORIO, LILYPOND, LUALATEX, MUSICXML2LY, PDFINFO, QPDF};
use crate::pages::PageCounter;
use crate::{Report, ToolError, musicxml, say};

/// Part of every stored digest of a chant: raise it when the drawing itself changes, to draw every
/// chant again.
const CHANT_DRAWING_VERSION: &str = "3";
/// Part of every stored digest of modern notation, as [`CHANT_DRAWING_VERSION`]: 4 adds the bar
/// maps.
const MODERN_DRAWING_VERSION: &str = "4";
/// How long one run of a program may take: a source can hold a loop that never ends.
const LIMIT: Duration = Duration::from_secs(5 * 60);
/// How much wider than its lines a page of a drawing may be, in millimetres: the margins, 3.5 mm
/// on each side, and a little more.
pub(crate) const SLACK: f64 = 10.0;
/// The folder of transcription sources, relative to the library root.
pub(crate) const SOURCES_DIR: &str = "sources";

/// What a build does about a source it cannot read.
const KEPT: &str = "drawings that need it stay as they are";

/// A kind of native notation.
#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord)]
enum Kind {
    /// Square notation, drawn from a `.tex` file that uses Gregorio.
    Chant,
    /// Modern notation, drawn from a `.ly` or a MusicXML file.
    Modern,
}

impl Kind {
    const ALL: [Self; 2] = [Self::Chant, Self::Modern];

    fn name(self) -> &'static str {
        self.domain().name()
    }

    fn domain(self) -> NotationKind {
        match self {
            Self::Chant => NotationKind::Chant,
            Self::Modern => NotationKind::Modern,
        }
    }

    /// The extensions of its sources and what they are written in, the best source first.
    fn extensions(self) -> &'static [(&'static str, Format)] {
        match self {
            Self::Chant => &[("tex", Format::Gregorio)],
            Self::Modern => &[
                ("ly", Format::LilyPond),
                ("musicxml", Format::MusicXml),
                ("mxl", Format::MusicXml),
            ],
        }
    }
}

/// What a source is written in, and so the programs that draw it.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Format {
    /// LaTeX that uses Gregorio: `.tex`.
    Gregorio,
    /// LilyPond: `.ly`.
    LilyPond,
    /// MusicXML: `.musicxml`, or `.mxl` when compressed, in any letter case.
    MusicXml,
}

impl Format {
    const ALL: [Self; 3] = [Self::Gregorio, Self::LilyPond, Self::MusicXml];
}

/// Draws a score's source as a PDF with one line of music per page, the lines `width`
/// millimetres wide.
pub trait Engraver: Sync {
    /// Draws the LilyPond file `source` to exactly `out`; its folder is the search path. Writes
    /// the drawing's bar map ([`notae_domain::BarMap`]) beside `out`, with `.bars.json` in place
    /// of `.pdf`; a drawing without one gets no notes on bars.
    ///
    /// # Errors
    /// Returns a message describing why drawing failed.
    fn lilypond(&self, source: &Path, width: u32, out: &Path) -> Result<(), String>;

    /// Draws the MusicXML file `source`, which is compressed if its extension is `.mxl`, to
    /// exactly `out`, with a bar map as [`Engraver::lilypond`] does.
    ///
    /// # Errors
    /// Returns a message describing why drawing failed.
    fn musicxml(&self, source: &Path, width: u32, out: &Path) -> Result<(), String>;

    /// Draws the LaTeX file `source`, which uses Gregorio, to exactly `out`; its folder is the search path.
    ///
    /// # Errors
    /// Returns a message describing why drawing failed.
    fn gregorio(&self, source: &Path, width: u32, out: &Path) -> Result<(), String>;

    /// Names a program that drawing this format needs and that is not installed.
    fn missing(&self, format: Format) -> Option<&'static str>;

    /// Rewrites the drawing `pdf` in place, smaller and showing exactly the same.
    ///
    /// # Errors
    /// Returns a message describing why it failed.
    fn compress(&self, pdf: &Path) -> Result<(), String>;

    /// Whether [`Engraver::compress`] can run: qpdf is installed.
    fn can_compress(&self) -> bool;
}

/// The real engraver: LilyPond with `musicxml2ly`, and LuaLaTeX with Gregorio.
pub struct Programs;

/// Loads the cutting function and makes it the page builder's output, without touching the
/// source: a line `width` millimetres wide on a page so high that nearly every score fits on one.
/// The PDF gets no `/ID`, which would depend on the folder.
fn chant_hooks(width: u32) -> String {
    format!(
        r"\pdfvariable suppressoptionalinfo 512 \AddToHook{{begindocument/before}}{{\RequirePackage{{geometry}}\geometry{{papersize={{{:.2}mm,16000pt}},hmargin=10pt,vmargin=10pt}}}}\AddToHook{{begindocument/end}}{{\directlua{{dofile('notae-lines.lua')}}\output={{\directlua{{notae_cut()}}\setbox255\box255 \deadcycles0 }}}}\input{{notae-source.tex}}",
        // The margins, 10 pt on each side, come on top of the line.
        f64::from(width) + 20.0 * 25.4 / 72.27
    )
}

/// Added to `modern-lines.ly` for MusicXML: words and hyphens that do not run together.
const MUSICXML_SETTINGS: &str = r"
\layout {
  \context {
    \Lyrics
    \override LyricSpace.minimum-distance = #1.2
    \override LyricHyphen.minimum-distance = #1.2
  }
}
";

impl Engraver for Programs {
    fn lilypond(&self, source: &Path, width: u32, out: &Path) -> Result<(), String> {
        in_work_folder(source, out, |sources, work| {
            // Nothing of the file's name reaches LilyPond.
            fs::copy(source, work.join("source.ly")).map_err(|e| e.to_string())?;
            draw_lines(sources, work, width, "", out)
        })
    }

    fn musicxml(&self, source: &Path, width: u32, out: &Path) -> Result<(), String> {
        in_work_folder(source, out, |sources, work| {
            let score = musicxml::read(source)?;
            fs::write(work.join("score.musicxml"), score).map_err(|e| e.to_string())?;
            let printed = run(
                program(MUSICXML2LY.name, work)
                    .args(["--no-page-layout", "--loglevel=ERROR"])
                    .args(["-o", "source.ly", "score.musicxml"]),
                LIMIT,
            )?;
            // It can end well after an error.
            if let Some(error) = printed.lines().find(|line| line.contains("error:")) {
                return Err(format!("musicxml2ly failed: {}", one_line(error)));
            }
            let converted = fs::read_to_string(work.join("source.ly"))
                .map_err(|e| format!("reading what musicxml2ly wrote: {e}"))?;
            musicxml::check_converted(&converted)?;
            draw_lines(sources, work, width, MUSICXML_SETTINGS, out)
        })
    }

    fn gregorio(&self, source: &Path, width: u32, out: &Path) -> Result<(), String> {
        in_work_folder(source, out, |sources, work| {
            // Gregorio writes its compiled files beside the chants, so it gets a copy of them.
            copy_folder(sources, work).map_err(|e| format!("copying the sources: {e}"))?;
            fs::copy(source, work.join("notae-source.tex")).map_err(|e| e.to_string())?;
            fs::write(
                work.join("notae-lines.lua"),
                include_str!("chant-lines.lua"),
            )
            .map_err(|e| e.to_string())?;
            // Until the references settle, at most three times.
            let mut before = None;
            for _ in 0..3 {
                run(
                    program(LUALATEX.name, work)
                        .args(["-interaction=nonstopmode", "-halt-on-error"])
                        .args(["-shell-restricted", "-jobname=notae-out"])
                        .arg(chant_hooks(width)),
                    LIMIT,
                )?;
                let references = ["aux", "gaux"]
                    .map(|extension| fs::read(work.join(format!("notae-out.{extension}"))).ok());
                if before.as_ref() == Some(&references) {
                    break;
                }
                before = Some(references);
            }
            fs::copy(work.join("notae-out.pdf"), out)
                .map_err(|e| format!("lualatex wrote no pages: {e}"))?;
            Ok(())
        })
    }

    fn missing(&self, format: Format) -> Option<&'static str> {
        let programs = match format {
            Format::Gregorio => [LUALATEX, GREGORIO, PDFINFO].as_slice(),
            Format::LilyPond => &[LILYPOND, PDFINFO],
            Format::MusicXml => &[LILYPOND, MUSICXML2LY, PDFINFO],
        };
        let missing = programs.iter().find(|program| {
            let started = program
                .command()
                .arg("--version")
                .stdin(Stdio::null())
                .output();
            started.is_err_and(|e| e.kind() == std::io::ErrorKind::NotFound)
        });
        missing.map(|program| program.name)
    }

    fn compress(&self, pdf: &Path) -> Result<(), String> {
        let pdf = fs::canonicalize(pdf).map_err(|e| e.to_string())?;
        let work = pdf.with_extension("qpdf");
        fs::create_dir(&work).map_err(|e| format!("creating a temporary folder: {e}"))?;
        let result = run(
            program(QPDF.name, &work)
                .args(["--object-streams=generate", "--recompress-flate"])
                .args(["--compression-level=9", "--deterministic-id"])
                .arg("--warning-exit-0")
                .arg(&pdf)
                .arg("small.pdf"),
            LIMIT,
        )
        .and_then(|_| fs::rename(work.join("small.pdf"), &pdf).map_err(|e| e.to_string()));
        let _ = fs::remove_dir_all(&work);
        result
    }

    fn can_compress(&self) -> bool {
        let started = QPDF
            .command()
            .arg("--version")
            .stdin(Stdio::null())
            .output();
        !started.is_err_and(|e| e.kind() == std::io::ErrorKind::NotFound)
    }
}

/// Draws `source.ly` in the work folder line by line, `width` millimetres wide, to `out`, with
/// `settings` before it.
fn draw_lines(
    sources: &Path,
    work: &Path,
    width: u32,
    settings: &str,
    out: &Path,
) -> Result<(), String> {
    let width = format!("#(define notae-width {width})\n");
    let lines = [include_str!("modern-lines.ly"), &width, settings].concat();
    fs::write(work.join("notae-lines.ly"), lines).map_err(|e| e.to_string())?;
    run(
        program(LILYPOND.name, work)
            .args(["-s", "-dbackend=cairo", "--pdf", "-dno-point-and-click"])
            .arg("-dinclude-settings=notae-lines.ly")
            // LilyPond then hands the settings each line on its own.
            .arg("-dseparate-page-formats=pdf")
            .arg("-I")
            .arg(sources)
            .args(["-o", "source", "source.ly"]),
        LIMIT,
    )?;
    let Ok(mut pdf) = fs::read(work.join("lines.pdf")) else {
        return Err("lilypond wrote no lines".to_owned());
    };
    let sizes = fs::read_to_string(work.join("line-sizes")).map_err(|e| e.to_string())?;
    cut_pages(&mut pdf, &sizes)?;
    let bars = fs::read_to_string(work.join("line-bars")).map_err(|e| e.to_string())?;
    let map = bar_map(&sizes, &bars)?;
    fs::write(bar_map_path(out), map.to_json()).map_err(|e| e.to_string())?;
    fs::write(out, pdf).map_err(|e| e.to_string())
}

/// The bar map of a drawing from what `modern-lines.ly` writes: `sizes`, a page width and height
/// in points on each line, and `bars`, on each line the bars of that page as LilyPond numbers
/// them, each a number and where it starts and ends in points from the page's left edge. The bars
/// are counted again from 1 through the whole drawing: a bar goes on with the number of the one
/// before it, as when a line break cuts it, and the next number starts the next bar, also when a
/// second piece starts again from 1.
fn bar_map(sizes: &str, bars: &str) -> Result<BarMap, String> {
    let sizes: Vec<&str> = sizes.lines().collect();
    let lines: Vec<&str> = bars.lines().collect();
    if sizes.len() != lines.len() {
        return Err(format!(
            "lilypond wrote bars for {} lines of {}",
            lines.len(),
            sizes.len()
        ));
    }
    let bad = |what: &str| format!("lilypond wrote bad bars: {what}");
    let mut map = BarMap::default();
    let mut last: Option<&str> = None;
    let mut count = 0;
    for (size, line) in sizes.into_iter().zip(lines) {
        let width: f64 = size
            .split_whitespace()
            .next()
            .and_then(|w| w.parse().ok())
            .filter(|w: &f64| *w > 0.0)
            .ok_or_else(|| bad(size))?;
        let fraction = |text: &str| -> Result<f32, String> {
            let points: f64 = text.parse().map_err(|_| bad(line))?;
            #[allow(clippy::cast_possible_truncation)]
            Ok(((points / width).clamp(0.0, 1.0) * 10_000.0).round() as f32 / 10_000.0)
        };
        let words: Vec<&str> = line.split_whitespace().collect();
        let (bars, rest) = words.as_chunks::<3>();
        if !rest.is_empty() {
            return Err(bad(line));
        }
        let mut spans = Vec::new();
        for [number, from, to] in bars {
            let (number, from, to) = (*number, fraction(from)?, fraction(to)?);
            if number.parse::<i64>().is_err() {
                return Err(bad(line));
            }
            if last != Some(number) {
                count += 1;
                last = Some(number);
            }
            spans.push(BarSpan {
                bar: count,
                from,
                to: to.max(from),
            });
        }
        map.lines.push(spans);
    }
    Ok(map)
}

/// Cuts each page of `pdf`, as LilyPond writes it, to its line of `sizes`: a width and a height in
/// points. The page boxes keep their length in bytes, so nothing else in the file moves.
fn cut_pages(pdf: &mut [u8], sizes: &str) -> Result<(), String> {
    const BOX: &[u8] = b"/MediaBox [ 0 0 ";
    let starts: Vec<usize> = pdf
        .windows(BOX.len())
        .enumerate()
        .filter(|(_, bytes)| *bytes == BOX)
        .map(|(at, _)| at + BOX.len())
        .collect();
    let sizes: Vec<&str> = sizes.lines().collect();
    if starts.len() != sizes.len() {
        return Err(format!(
            "lilypond wrote {} pages for {} lines",
            starts.len(),
            sizes.len()
        ));
    }
    for (start, size) in starts.into_iter().zip(sizes) {
        let rest = pdf.get_mut(start..).unwrap_or_default();
        let end = rest.iter().position(|b| *b == b']').unwrap_or(0);
        let old = rest.get_mut(..end).unwrap_or_default();
        if size.len() > old.len() {
            return Err(format!(
                "lilypond wrote a page smaller than its line, {size}"
            ));
        }
        old.fill(b' ');
        for (to, from) in old.iter_mut().zip(size.bytes()) {
            *to = from;
        }
    }
    Ok(())
}

/// Gives `draw` the folder of `source` and a new folder beside `out`, which is removed at the end.
fn in_work_folder(
    source: &Path,
    out: &Path,
    draw: impl FnOnce(&Path, &Path) -> Result<(), String>,
) -> Result<(), String> {
    let sources = source.parent().unwrap_or(Path::new(""));
    let sources = fs::canonicalize(sources).map_err(|e| e.to_string())?;
    let work = out.with_extension("work");
    fs::create_dir(&work).map_err(|e| format!("creating a temporary folder: {e}"))?;
    let result = draw(&sources, &work);
    let _ = fs::remove_dir_all(&work);
    result
}

/// A program that runs in `work`, with the dates it writes fixed.
fn program(name: &str, work: &Path) -> Command {
    let mut command = Command::new(name);
    command
        .current_dir(work)
        .stdin(Stdio::null())
        .env("SOURCE_DATE_EPOCH", "0")
        .env("FORCE_SOURCE_DATE", "1")
        // Messages in English, because they are searched. The locale and its UTF-8 stay.
        .env("LANGUAGE", "en")
        // TeX would break its messages at 79 characters.
        .env("max_print_line", "1000");
    command
}

/// Runs a [`program`] for at most `limit` and returns all it printed.
fn run(command: &mut Command, limit: Duration) -> Result<String, String> {
    let name = command.get_program().to_string_lossy().into_owned();
    let work = command.get_current_dir().unwrap_or(Path::new("."));
    let output = work.join("notae-output.txt");
    let ended =
        run_to_file(command, &output, limit).map_err(|e| format!("cannot run {name}: {e}"))?;
    let Some((status, text)) = ended else {
        let seconds = limit.as_secs_f32();
        return Err(format!(
            "{name} was stopped: it did not end in {seconds} seconds"
        ));
    };
    if status.success() {
        return Ok(text);
    }
    if text.contains("Unable to find gregorio executable") {
        return Err(
            "TeX could not run gregorio: it must be in shell_escape_commands in texmf.cnf and have GregorioTeX's version"
                .to_owned(),
        );
    }
    let why = useful_line(&text).map_or_else(|| status.to_string(), one_line);
    Err(format!("{name} failed: {why}"))
}

/// Runs a command and returns how it ended and all it printed, or stops it after `limit` and
/// returns `None`. The output goes to the file `output`, so the command never waits for a reader,
/// and a program it leaves behind keeps nobody waiting.
#[allow(
    clippy::disallowed_methods,
    reason = "a PC tool that starts programs is never built for wasm32"
)]
pub(crate) fn run_to_file(
    command: &mut Command,
    output: &Path,
    limit: Duration,
) -> std::io::Result<Option<(ExitStatus, String)>> {
    let file = File::create(output)?;
    let errors = file.try_clone()?;
    let started = Instant::now();
    let mut child = command.stdout(file).stderr(errors).spawn()?;
    loop {
        if let Some(status) = child.try_wait()? {
            let text = String::from_utf8_lossy(&fs::read(output)?).into_owned();
            return Ok(Some((status, text)));
        }
        if started.elapsed() >= limit {
            stop(&mut child);
            return Ok(None);
        }
        std::thread::sleep(Duration::from_millis(20));
    }
}

/// Kills a program and what it started, such as the gregorio of a lualatex. The latter is found
/// in `/proc`, so only on Linux. A process group would reach it everywhere, but then Ctrl-C would
/// stop `notae` alone and leave the programs running.
fn stop(child: &mut Child) {
    let below = started_by(child.id());
    let _ = child.kill();
    for pid in below {
        let _ = Command::new("kill")
            .args(["-KILL", &pid.to_string()])
            .stderr(Stdio::null())
            .status();
    }
    let _ = child.wait();
}

/// The processes `pid` started, and those they started.
fn started_by(pid: u32) -> Vec<u32> {
    let list = fs::read_to_string(format!("/proc/{pid}/task/{pid}/children")).unwrap_or_default();
    let mut all = Vec::new();
    for child in list.split_whitespace().filter_map(|pid| pid.parse().ok()) {
        all.push(child);
        all.extend(started_by(child));
    }
    all
}

/// The line of a program's output that says what went wrong: its first error, or else the line
/// TeX stopped at, or else its last words.
fn useful_line(output: &str) -> Option<&str> {
    let lines = || output.lines().filter(|line| !line.trim().is_empty());
    lines()
        .find(|line| {
            line.starts_with('!') && !line.contains("==> Fatal error") || line.contains("error:")
        })
        .or_else(|| lines().find(|line| line.starts_with("l.")))
        .or_else(|| lines().next_back())
}

/// Copies the files below `from`, also those in linked folders, into the folder `to`.
fn copy_folder(from: &Path, to: &Path) -> std::io::Result<()> {
    let mut files = Vec::new();
    list_files(from, Path::new(""), &mut Vec::new(), &mut files)?;
    for file in files {
        let target = to.join(&file);
        if let Some(folder) = target.parent() {
            fs::create_dir_all(folder)?;
        }
        fs::copy(from.join(&file), target)?;
    }
    Ok(())
}

/// The files of `sources/`, by their `/`-separated path in it.
struct Sources {
    dir: PathBuf,
    files: Vec<String>,
}

impl Sources {
    fn open(library: &Path) -> Result<Self, ToolError> {
        let dir = library.join(SOURCES_DIR);
        let mut files = Vec::new();
        if dir.is_dir() {
            list_files(&dir, Path::new(""), &mut Vec::new(), &mut files)
                .map_err(|e| ToolError::new(&format!("listing {SOURCES_DIR}"), e))?;
        }
        // A source cannot name a file whose name is not UTF-8.
        let names = files.iter().filter_map(|file| {
            let parts: Option<Vec<&str>> = file.iter().map(|part| part.to_str()).collect();
            Some(parts?.join("/"))
        });
        let mut files: Vec<String> = names.collect();
        files.sort();
        Ok(Self { dir, files })
    }

    /// A score's sources of this kind, the one to draw first.
    fn of(&self, score: &str, kind: Kind) -> Vec<(&str, Format)> {
        let mut found = Vec::new();
        for &(wanted, format) in kind.extensions() {
            let same = |extension: &str| {
                extension == wanted
                    || format == Format::MusicXml && extension.eq_ignore_ascii_case(wanted)
            };
            let files = self.files.iter().filter(|file| {
                file.rsplit_once('.')
                    .is_some_and(|(name, extension)| name == stem(score) && same(extension))
            });
            found.extend(files.map(|file| (&**file, format)));
        }
        found
    }

    fn read(&self, file: &str) -> Result<Vec<u8>, ToolError> {
        fs::read(self.dir.join(file))
            .map_err(|e| ToolError::new(&format!("reading {SOURCES_DIR}/{file}"), e))
    }

    /// Whether a `.tex` file is chant: it uses Gregorio itself, or a style in `sources/` that does.
    fn is_chant(&self, file: &str) -> Result<bool, ToolError> {
        let uses_gregorio =
            |text: &str| text.contains("gregoriotex") || text.contains("\\gregorioscore");
        let text = without_comments(&self.read(file)?);
        if uses_gregorio(&text) {
            return Ok(true);
        }
        for style in self.files.iter().filter(|f| f.ends_with(".sty")) {
            if loads_package(&text, stem(style))
                && uses_gregorio(&without_comments(&self.read(style)?))
            {
                return Ok(true);
            }
        }
        Ok(false)
    }

    /// The digest of what a source is drawn from, or `None` when it has no notes.
    fn drawn_from(&self, source: &str, format: Format) -> Result<Option<String>, ToolError> {
        if format == Format::Gregorio && !self.is_chant(source)? {
            return Ok(None);
        }
        self.digest(source, format).map(Some)
    }

    /// The SHA-256 of all that a source is drawn from: the source, the shared styles (`.ily` and
    /// `.sty`), and every file one of these names, directly or through another.
    /// A stem that only looks like a name costs a drawing that was not needed.
    /// MusicXML names no other file.
    fn digest(&self, source: &str, format: Format) -> Result<String, ToolError> {
        let others = match format {
            Format::MusicXml => &[],
            Format::Gregorio | Format::LilyPond => &*self.files,
        };
        let shared = |f: &&String| f.ends_with(".ily") || f.ends_with(".sty");
        let mut waiting: Vec<&str> = others.iter().filter(shared).map(|f| &**f).collect();
        waiting.push(source);
        let mut taken: BTreeMap<&str, Vec<u8>> = BTreeMap::new();
        while let Some(file) = waiting.pop() {
            if taken.contains_key(file) {
                continue;
            }
            let bytes = self.read(file)?;
            let text = String::from_utf8_lossy(&bytes);
            waiting.extend(
                others
                    .iter()
                    .filter(|f| !taken.contains_key(f.as_str()) && names_file(&text, f))
                    .map(|f| &**f),
            );
            taken.insert(file, bytes);
        }
        let mut hasher = Sha256::new();
        hasher.update(if format == Format::Gregorio {
            CHANT_DRAWING_VERSION
        } else {
            MODERN_DRAWING_VERSION
        });
        if format == Format::MusicXml {
            hasher.update(MUSICXML_SETTINGS);
        }
        for (file, bytes) in taken {
            for part in [file.as_bytes(), &bytes] {
                hasher.update((part.len() as u64).to_le_bytes());
                hasher.update(part);
            }
        }
        Ok(hex(&hasher.finalize()))
    }
}

/// Lists the files below `dir`, by their path in it. A linked folder is followed, as LilyPond
/// does, unless it is one of those `above`, which it is in.
fn list_files(
    dir: &Path,
    prefix: &Path,
    above: &mut Vec<PathBuf>,
    out: &mut Vec<PathBuf>,
) -> std::io::Result<()> {
    let real = fs::canonicalize(dir)?;
    if above.contains(&real) {
        return Ok(());
    }
    above.push(real);
    for item in fs::read_dir(dir)? {
        let item = item?;
        let path = prefix.join(item.file_name());
        if item.path().is_dir() {
            list_files(&item.path(), &path, above, out)?;
        } else if item.path().is_file() {
            out.push(path);
        }
    }
    above.pop();
    Ok(())
}

/// Whether a source's text names this file: by its stem, or, for a file without an extension, by
/// its whole name as an argument (`"name"`, `{name}`, `{folder/name}`). The word alone is not
/// enough there: "the Makefile" in a comment would tie every chant to every other.
fn names_file(text: &str, file: &str) -> bool {
    let name = file.rsplit('/').next().unwrap_or(file);
    if Path::new(name).extension().is_some() {
        return text.contains(stem(file));
    }
    text.match_indices(name).any(|(at, _)| {
        text[..at].ends_with(['"', '{', '/']) && text[at + name.len()..].starts_with(['"', '}'])
    })
}

/// A file's name without its folders and its last extension.
fn stem(file: &str) -> &str {
    let name = file.rsplit('/').next().unwrap_or(file);
    name.rsplit_once('.').map_or(name, |(stem, _)| stem)
}

/// TeX source with each line cut at its comment.
fn without_comments(tex: &[u8]) -> String {
    let mut text = String::new();
    for line in String::from_utf8_lossy(tex).lines() {
        let comment = line
            .match_indices('%')
            .find(|(at, _)| !line[..*at].ends_with('\\'));
        text.push_str(comment.map_or(line, |(at, _)| &line[..at]));
        text.push('\n');
    }
    text
}

/// Whether TeX source loads this package with `\usepackage`.
fn loads_package(text: &str, package: &str) -> bool {
    text.split("\\usepackage").skip(1).any(|rest| {
        let names = rest.split_once('{').and_then(|(_, r)| r.split_once('}'));
        names.is_some_and(|(names, _)| names.split(',').any(|name| name.trim() == package))
    })
}

/// One drawing to make, at every width of [`NOTATION_WIDTHS`].
struct Job {
    /// The score, for messages.
    path: String,
    sha256: String,
    kind: Kind,
    format: Format,
    source: PathBuf,
    digest: String,
}

impl Job {
    /// Where the drawing at `width` is made first.
    fn temp(&self, staging: &Path, width: u32) -> PathBuf {
        staging.join(format!("{}-{}-{width}.pdf", self.sha256, self.kind.name()))
    }
}

/// What a drawing was made from, and at which widths; no widths for the one of 0.17.0. A modern
/// one may have a bar map beside each PDF.
#[derive(Debug, Clone, PartialEq, Eq)]
struct Drawn {
    digest: String,
    widths: Vec<u32>,
    bars: bool,
}

/// The folder of a score's drawings.
fn folder(library: &Path, sha256: &str) -> PathBuf {
    library.join(SIDECAR_NOTATION).join(sha256)
}

/// The PDFs of a drawing, as [`Notation::files`] names them.
fn files(kind: Kind, drawn: &Drawn) -> Vec<String> {
    if drawn.widths.is_empty() {
        return vec![format!("{}.pdf", kind.name())];
    }
    let name = |&width| notation_file(kind.domain(), width);
    drawn.widths.iter().map(name).collect()
}

/// The bar maps of a drawing, as [`Notation::bar_maps`] names them.
fn bar_maps(kind: Kind, drawn: &Drawn) -> Vec<String> {
    if kind != Kind::Modern || !drawn.bars {
        return Vec::new();
    }
    drawn.widths.iter().map(|&width| bars_file(width)).collect()
}

/// Where an engraver writes the bar map of the drawing it writes to `pdf`: beside it, with
/// `.bars.json` in place of `.pdf`.
pub(crate) fn bar_map_path(pdf: &Path) -> PathBuf {
    pdf.with_extension("bars.json")
}

/// Sets each entry's notation: the drawings in `.notae/` that are still current and, with an
/// `engraver`, new ones in `staging` for the rest, at every width of [`NOTATION_WIDTHS`]. Returns
/// the new files and where they belong. Without an engraver, a drawing of 0.17.0 at one width
/// stays while its source is unchanged; with one, it is drawn again at every width. A new drawing
/// with a page wider than its width is left out at that width, and so drawn again next time.
pub(crate) fn draw(
    library: &Path,
    staging: &Path,
    entries: &mut [SidecarEntry],
    engraver: Option<&dyn Engraver>,
    pages: &dyn PageCounter,
    report: &mut Report,
) -> Result<Vec<(PathBuf, PathBuf)>, ToolError> {
    let mut listed = listed_notation(library);
    listed.retain(|(sha256, kind), drawn| {
        files(*kind, drawn)
            .iter()
            .chain(&bar_maps(*kind, drawn))
            .all(|name| folder(library, sha256).join(name).is_file())
    });
    if engraver.is_some() {
        listed.retain(|_, drawn| drawn.widths == NOTATION_WIDTHS);
    }
    let sources = match Sources::open(library) {
        Ok(sources) => sources,
        Err(e) if engraver.is_none() => {
            report.warnings.push(format!("{e}; {KEPT}"));
            set_notation(entries, &listed);
            return Ok(Vec::new());
        }
        Err(e) => return Err(e),
    };
    // By the PDF's hash, as the files are: two equal PDFs share their drawings.
    let mut current: BTreeMap<(String, Kind), Drawn> = BTreeMap::new();
    let mut jobs: Vec<Job> = Vec::new();
    let mut without_notes: Vec<String> = Vec::new();
    let mut not_used: BTreeSet<String> = BTreeSet::new();
    // Each once, though a shared style that cannot be read is in the way of every score.
    let mut unreadable: BTreeSet<String> = BTreeSet::new();
    let mut not_drawn = 0;
    for entry in entries.iter() {
        for kind in Kind::ALL {
            let key = (entry.sha256.clone(), kind);
            let known = current.contains_key(&key)
                || jobs
                    .iter()
                    .any(|job| job.sha256 == entry.sha256 && job.kind == kind);
            let found = sources.of(&entry.path, kind);
            let Some((&(source, format), others)) = found.split_first() else {
                continue;
            };
            if known {
                continue;
            }
            not_used.extend(others.iter().map(|(file, _)| format!("{file:?}")));
            let digest = match sources.drawn_from(source, format) {
                Ok(Some(digest)) => digest,
                Ok(None) => {
                    without_notes.push(format!("{source:?}"));
                    continue;
                }
                Err(e) => {
                    unreadable.insert(format!("{e}; {KEPT}"));
                    not_drawn += 1;
                    if let Some(drawn) = listed.remove(&key) {
                        current.insert(key, drawn);
                    }
                    continue;
                }
            };
            if let Some(drawn) = listed.get(&key).filter(|drawn| drawn.digest == digest) {
                current.insert(key, drawn.clone());
                continue;
            }
            jobs.push(Job {
                path: entry.path.clone(),
                sha256: entry.sha256.clone(),
                kind,
                format,
                source: sources.dir.join(source),
                digest,
            });
        }
    }

    report.warnings.extend(unreadable);

    let mut staged = Vec::new();
    if let Some(engraver) = engraver {
        // A program that two formats need is named once.
        let missing: BTreeSet<&str> = Format::ALL
            .into_iter()
            .filter(|format| jobs.iter().any(|job| job.format == *format))
            .filter_map(|format| engraver.missing(format))
            .collect();
        let errors = missing
            .iter()
            .map(|program| format!("{program} is not installed; --notation needs it"));
        report.errors.extend(errors);
        if !report.errors.is_empty() {
            return Ok(Vec::new());
        }
        let unchanged = current.len();
        fs::create_dir_all(staging).map_err(|e| ToolError::new("creating staging directory", e))?;
        let compress = jobs.is_empty() || engraver.can_compress();
        if !compress {
            report
                .warnings
                .push("qpdf is not installed; the drawings are not compressed".to_owned());
        }
        let results = draw_all(&jobs, staging, engraver, compress);
        let mut new = 0;
        for (job, result) in jobs.iter().zip(results) {
            match result {
                Ok(uncompressed) => {
                    if let Some(why) = uncompressed {
                        report.warnings.push(format!(
                            "{:?}: the {} notation is not compressed: {why}",
                            job.path,
                            job.kind.name()
                        ));
                    }
                    let widths = fitting_widths(job, staging, pages, &mut report.warnings);
                    if widths.is_empty() {
                        continue;
                    }
                    new += 1;
                    let bars = job.kind == Kind::Modern
                        && widths
                            .iter()
                            .all(|&width| bar_map_path(&job.temp(staging, width)).is_file());
                    let drawn = Drawn {
                        digest: job.digest.clone(),
                        widths,
                        bars,
                    };
                    for (width, name) in drawn.widths.iter().zip(files(job.kind, &drawn)) {
                        staged.push((
                            job.temp(staging, *width),
                            folder(library, &job.sha256).join(name),
                        ));
                    }
                    for (width, name) in drawn.widths.iter().zip(bar_maps(job.kind, &drawn)) {
                        staged.push((
                            bar_map_path(&job.temp(staging, *width)),
                            folder(library, &job.sha256).join(name),
                        ));
                    }
                    current.insert((job.sha256.clone(), job.kind), drawn);
                }
                Err(e) => report.warnings.push(format!(
                    "{:?}: the {} notation was not drawn: {e}",
                    job.path,
                    job.kind.name()
                )),
            }
        }
        report.notes.push(format!(
            "notation: {new} drawn, {unchanged} unchanged, {} without notes, {} failed{}",
            without_notes.len(),
            jobs.len() - new + not_drawn,
            if compress {
                ""
            } else {
                ", not compressed: no qpdf"
            }
        ));
        if !without_notes.is_empty() {
            report
                .notes
                .push(format!("without notes: {}", without_notes.join(", ")));
        }
        if !not_used.is_empty() {
            report.notes.push(format!(
                "not used, as the score has a better source: {}",
                Vec::from_iter(not_used).join(", ")
            ));
        }
    }

    set_notation(entries, &current);
    Ok(staged)
}

/// The widths of a new drawing whose pages are no wider than the width and [`SLACK`]; a warning
/// for each other one.
fn fitting_widths(
    job: &Job,
    staging: &Path,
    pages: &dyn PageCounter,
    warnings: &mut Vec<String>,
) -> Vec<u32> {
    let mut fitting = Vec::new();
    for width in NOTATION_WIDTHS {
        let why = match pages.page_widths(&job.temp(staging, width)) {
            Ok(pages) => match pages.into_iter().reduce(f64::max) {
                Some(widest) if widest > f64::from(width) + SLACK => {
                    format!("a page is {widest:.0} mm wide")
                }
                _ => {
                    fitting.push(width);
                    continue;
                }
            },
            Err(e) => e,
        };
        warnings.push(format!(
            "{:?}: the {} notation is left out at {width} mm: {why}",
            job.path,
            job.kind.name()
        ));
    }
    fitting
}

/// Lists in each entry the drawings it has, at the widths all of them were made at, as a score
/// lists one set of widths. A drawing of 0.17.0 beside a new one goes.
fn set_notation(entries: &mut [SidecarEntry], current: &BTreeMap<(String, Kind), Drawn>) {
    for entry in entries {
        let drawn = |kind| current.get(&(entry.sha256.clone(), kind));
        let (chant, modern) = (drawn(Kind::Chant), drawn(Kind::Modern));
        let new = || {
            chant
                .into_iter()
                .chain(modern)
                .filter(|d| !d.widths.is_empty())
        };
        let widths: Vec<u32> = if new().next().is_some() {
            let shared = |width: &&u32| new().all(|d| d.widths.contains(width));
            NOTATION_WIDTHS.iter().filter(shared).copied().collect()
        } else {
            Vec::new()
        };
        let keep = |d: Option<&Drawn>| {
            d.filter(|d| {
                d.widths.is_empty() == widths.is_empty()
                    && widths.iter().all(|w| d.widths.contains(w))
            })
            .map(|d| d.digest.clone())
        };
        let modern_kept = keep(modern);
        let bars = !widths.is_empty() && modern_kept.is_some() && modern.is_some_and(|d| d.bars);
        let notation = Notation {
            chant: keep(chant),
            modern: modern_kept,
            widths,
            bars,
        };
        entry.notation =
            (notation.chant.is_some() || notation.modern.is_some()).then_some(notation);
    }
}

/// Warnings about the listed drawings that are older than their source in `sources/`.
pub(crate) fn outdated(library: &Path, scores: &[SidecarEntry]) -> Vec<String> {
    let sources = match Sources::open(library) {
        Ok(sources) => sources,
        Err(e) => return vec![one_line(&e.to_string())],
    };
    let mut warnings = Vec::new();
    for entry in scores {
        let notation = entry.notation.clone().unwrap_or_default();
        for (kind, digest) in Kind::ALL.into_iter().zip([notation.chant, notation.modern]) {
            let found = sources.of(&entry.path, kind);
            let (Some(&(source, format)), Some(digest)) = (found.first(), digest) else {
                continue;
            };
            let warning = match sources.digest(source, format) {
                Ok(now) if now == digest => continue,
                Ok(_) => format!(
                    "{:?}: the {} drawing is older than its source; run `notae build --notation`",
                    entry.path,
                    kind.name()
                ),
                Err(e) => one_line(&e.to_string()),
            };
            if !warnings.contains(&warning) {
                warnings.push(warning);
            }
        }
    }
    warnings
}

/// Draws the jobs on all cores, each at every width, compressed when `compress` says so, and
/// returns their results in the order of the jobs: for a drawing made, why it is not compressed,
/// if it is not. A drawing that cannot be compressed is kept as it was drawn.
fn draw_all(
    jobs: &[Job],
    staging: &Path,
    engraver: &dyn Engraver,
    compress: bool,
) -> Vec<Result<Option<String>, String>> {
    let workers = std::thread::available_parallelism().map_or(1, |n| n.get());
    let next = AtomicUsize::new(0);
    let done = Mutex::new(BTreeMap::new());
    std::thread::scope(|scope| {
        for _ in 0..workers.min(jobs.len()) {
            scope.spawn(|| {
                while let Some((i, job)) = {
                    let i = next.fetch_add(1, Ordering::Relaxed);
                    jobs.get(i).map(|job| (i, job))
                } {
                    let mut uncompressed = None;
                    let result = NOTATION_WIDTHS.iter().try_for_each(|&width| {
                        let out = job.temp(staging, width);
                        draw_one(job, width, &out, engraver)?;
                        if compress && let Err(e) = engraver.compress(&out) {
                            uncompressed.get_or_insert(e);
                        }
                        Ok(())
                    });
                    let result = result.map(|()| uncompressed);
                    let mut done = done.lock().unwrap_or_else(PoisonError::into_inner);
                    done.insert(i, result);
                    say(format_args!(
                        "[{}/{}] {:?} {}",
                        done.len(),
                        jobs.len(),
                        job.path,
                        job.kind.name()
                    ));
                }
            });
        }
    });
    let done = done.into_inner().unwrap_or_else(PoisonError::into_inner);
    done.into_values().collect()
}

fn draw_one(job: &Job, width: u32, out: &Path, engraver: &dyn Engraver) -> Result<(), String> {
    match job.format {
        Format::Gregorio => engraver.gregorio(&job.source, width, out),
        Format::LilyPond => engraver.lilypond(&job.source, width, out),
        Format::MusicXml => engraver.musicxml(&job.source, width, out),
    }?;
    match fs::metadata(out) {
        Ok(m) if m.is_file() && m.len() > 0 => Ok(()),
        _ => Err("no output file".to_owned()),
    }
}

/// What the library.json of the last build says its drawings were made from, and at which widths.
fn listed_notation(library: &Path) -> BTreeMap<(String, Kind), Drawn> {
    let file = fs::read(library.join(SIDECAR_FILE))
        .ok()
        .and_then(|bytes| serde_json::from_slice::<SidecarFile>(&bytes).ok());
    let mut listed = BTreeMap::new();
    for entry in file.into_iter().flat_map(|file| file.scores) {
        let notation = entry.notation.unwrap_or_default();
        for kind in Kind::ALL {
            if let Some(digest) = notation.drawn(kind.domain()) {
                let drawn = Drawn {
                    digest: digest.to_owned(),
                    widths: notation.widths.clone(),
                    bars: kind == Kind::Modern && notation.bars,
                };
                listed.insert((entry.sha256.clone(), kind), drawn);
            }
        }
    }
    listed
}

/// Removes the drawings `scores` does not list, and the folders that leaves empty. Anything else
/// in `.notae/notation/` is not ours.
pub(crate) fn remove_stale(library: &Path, scores: &[SidecarEntry]) -> Result<(), ToolError> {
    let ctx = "removing stale notation";
    let list = match fs::read_dir(library.join(SIDECAR_NOTATION)) {
        Ok(list) => list,
        Err(e) if e.kind() == std::io::ErrorKind::NotFound => return Ok(()),
        Err(e) => return Err(ToolError::new(ctx, e)),
    };
    for item in list {
        let item = item.map_err(|e| ToolError::new(ctx, e))?;
        let name = item.file_name().to_string_lossy().into_owned();
        if !is_sha256(&name) || !item.file_type().is_ok_and(|t| t.is_dir()) {
            continue;
        }
        let wanted = scores
            .iter()
            .find(|entry| entry.sha256 == name)
            .and_then(|entry| entry.notation.as_ref())
            .map(Notation::all_files)
            .unwrap_or_default();
        let inside = fs::read_dir(item.path()).map_err(|e| ToolError::new(ctx, e))?;
        for file in inside {
            let file = file.map_err(|e| ToolError::new(ctx, e))?;
            let file_name = file.file_name().to_string_lossy().into_owned();
            let is_file = file.file_type().is_ok_and(|t| t.is_file());
            if is_file && is_notation_file(&file_name) && !wanted.contains(&file_name) {
                fs::remove_file(file.path()).map_err(|e| ToolError::new(ctx, e))?;
            }
        }
        // Fails, as it should, while anything is left in it.
        let _ = fs::remove_dir(item.path());
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_bars_lilypond_writes_become_a_bar_map_counted_through_the_drawing() {
        // A title, then two lines of a piece whose bar 3 a line break cuts in two, then the
        // next piece, which counts from 1 again.
        let sizes = "200 40\n200 80\n100 80\n200 80\n";
        let bars = "\n1 10 90 2 90 150 3 150 190\n3 10 40 4 40 90\n1 10 100 2 100 190\n";
        let map = bar_map(sizes, bars).expect("map");
        let spans: Vec<Vec<(u32, f32, f32)>> = map
            .lines
            .iter()
            .map(|line| line.iter().map(|s| (s.bar, s.from, s.to)).collect())
            .collect();
        assert_eq!(
            spans,
            [
                vec![],
                vec![(1, 0.05, 0.45), (2, 0.45, 0.75), (3, 0.75, 0.95)],
                vec![(3, 0.1, 0.4), (4, 0.4, 0.9)],
                vec![(5, 0.05, 0.5), (6, 0.5, 0.95)],
            ]
        );
        assert!(bar_map(sizes, "\n").is_err());
        assert!(bar_map(sizes, "\nx 1 2\n\n\n").is_err());
    }

    #[test]
    fn pages_are_cut_to_their_lines_in_place() {
        let pdf = b"a /MediaBox [ 0 0 190 143 ] b /MediaBox [ 0 0 190 143 ] c";
        let mut cut = pdf.to_vec();
        cut_pages(&mut cut, "190 42\n99 143\n").unwrap();
        assert_eq!(
            String::from_utf8(cut).unwrap(),
            "a /MediaBox [ 0 0 190 42  ] b /MediaBox [ 0 0 99 143  ] c"
        );
        for wrong in ["190 42\n", "1 1\n1 1\n1 1\n", "1900 1430\n1 1\n"] {
            assert!(cut_pages(&mut pdf.to_vec(), wrong).is_err(), "{wrong}");
        }
    }

    /// Runs a shell script in `dir` for at most `limit`.
    #[cfg(unix)]
    fn sh(dir: &Path, script: &str, limit: Duration) -> Result<(), String> {
        run(program("sh", dir).args(["-c", script]), limit).map(drop)
    }

    #[cfg(unix)]
    #[test]
    #[allow(clippy::disallowed_methods, reason = "tests read the native clock")]
    fn a_program_that_never_ends_is_stopped_with_what_it_started() {
        let dir = tempfile::tempdir().expect("tmp");
        let started = Instant::now();
        let error = sh(
            dir.path(),
            "sleep 60 & echo $! > pid; while :; do echo noise; done",
            Duration::from_millis(500),
        )
        .expect_err("stopped");
        assert_eq!(error, "sh was stopped: it did not end in 0.5 seconds");
        assert!(started.elapsed() < Duration::from_secs(10));
        if cfg!(target_os = "linux") {
            let pid = fs::read_to_string(dir.path().join("pid")).expect("pid");
            let stat = format!("/proc/{}/stat", pid.trim());
            // Gone, or dead and waiting for its new parent to notice.
            let alive = || fs::read_to_string(&stat).is_ok_and(|s| !s.contains(") Z "));
            while alive() && started.elapsed() < Duration::from_secs(10) {
                std::thread::sleep(Duration::from_millis(20));
            }
            assert!(!alive(), "the program it started is still running");
        }
    }

    #[cfg(unix)]
    #[test]
    fn much_output_does_not_block_a_program() {
        let dir = tempfile::tempdir().expect("tmp");
        let script = "i=0; while [ $i -lt 30000 ]; do echo 0123456789; i=$((i+1)); done";
        let limit = Duration::from_secs(60);
        assert_eq!(sh(dir.path(), script, limit), Ok(()));
        let error = sh(
            dir.path(),
            &format!("{script}; echo last >&2; exit 3"),
            limit,
        );
        assert_eq!(error, Err("sh failed: last".to_owned()));
    }

    #[cfg(unix)]
    #[test]
    fn a_gregorio_that_tex_may_not_run_is_named() {
        let dir = tempfile::tempdir().expect("tmp");
        let script = "echo 'Unable to find gregorio executable.'; echo l.9 x; exit 1";
        let error = sh(dir.path(), script, Duration::from_secs(60)).expect_err("fails");
        assert!(error.contains("shell_escape_commands"), "{error}");
    }

    #[cfg(unix)]
    #[test]
    fn a_linked_folder_is_copied_with_its_files() {
        let dir = tempfile::tempdir().expect("tmp");
        let path = |name: &str| dir.path().join(name);
        for folder in ["from", "outside", "to"] {
            fs::create_dir(path(folder)).expect("mkdir");
        }
        fs::write(path("outside/x.gabc"), "x").expect("write");
        std::os::unix::fs::symlink(path("outside"), path("from/gabc")).expect("link");
        std::os::unix::fs::symlink(path("from"), path("outside/back")).expect("link");
        copy_folder(&path("from"), &path("to")).expect("copy");
        assert_eq!(fs::read(path("to/gabc/x.gabc")).expect("file"), b"x");
        assert!(!path("to/gabc/back").exists());
        let copied = fs::symlink_metadata(path("to/gabc")).expect("metadata");
        assert!(copied.is_dir(), "a folder of its own, not the link");
    }

    #[cfg(unix)]
    #[test]
    fn programs_speak_english() {
        let dir = tempfile::tempdir().expect("tmp");
        let error = sh(dir.path(), "echo \"<$LANGUAGE>\"; exit 1", LIMIT).expect_err("fails");
        assert_eq!(error, "sh failed: <en>");
    }

    #[test]
    fn the_settings_count_only_in_a_musicxml_digest() {
        let dir = tempfile::tempdir().expect("tmp");
        fs::create_dir(dir.path().join(SOURCES_DIR)).expect("mkdir");
        let digest = |name: &str, format| {
            fs::write(dir.path().join(SOURCES_DIR).join(name), "text").expect("write");
            let sources = Sources::open(dir.path()).expect("open");
            sources.digest(name, format).expect("digest")
        };
        let expected = |start: &str, name: &str| {
            let mut bytes = start.as_bytes().to_vec();
            for part in [name, "text"] {
                bytes.extend((part.len() as u64).to_le_bytes());
                bytes.extend(part.as_bytes());
            }
            hex(&Sha256::digest(bytes))
        };
        assert_eq!(digest("a.ly", Format::LilyPond), expected("4", "a.ly"));
        assert_eq!(digest("a.tex", Format::Gregorio), expected("3", "a.tex"));
        assert_eq!(
            digest("a.mxl", Format::MusicXml),
            expected(&format!("4{MUSICXML_SETTINGS}"), "a.mxl")
        );
    }

    #[test]
    fn the_first_error_is_the_useful_line() {
        let tex =
            "(./a.tex\n! Undefined control sequence.\nl.3 \\foo\n!  ==> Fatal error occurred\n";
        assert_eq!(useful_line(tex), Some("! Undefined control sequence."));
        let lilypond = "source.ly:5:3: error: syntax error\n  c'4\nfatal error: failed files\n";
        assert_eq!(
            useful_line(lilypond),
            Some("source.ly:5:3: error: syntax error")
        );
        // Gregorio's own failure has no such line; TeX still says which chant it was at.
        let gabc =
            "Module gregoriotex Error: \nl.9 \\spiew{Regina}{regina}\n!  ==> Fatal error\nlog\n";
        assert_eq!(useful_line(gabc), Some("l.9 \\spiew{Regina}{regina}"));
        assert_eq!(useful_line("one\ntwo\n\n"), Some("two"));
        assert_eq!(useful_line("\n"), None);
    }
}
