//! Native notation: each score drawn from its source in `sources/`, one line of music per page.

use std::collections::BTreeMap;
use std::fs;
use std::path::{Path, PathBuf};
use std::process::{Command, Stdio};
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::{Mutex, PoisonError};

use notae_domain::{Notation, SIDECAR_FILE, SIDECAR_NOTATION, SidecarEntry, SidecarFile};
use sha2::{Digest, Sha256};

use crate::build::hex;
use crate::check::{NOTATION_FILES, one_line};
use crate::{Report, ToolError};

/// Part of every stored digest: raise it when the drawing itself changes, to draw everything again.
const DRAWING_VERSION: &str = "1";
/// The folder of transcription sources, relative to the library root.
const SOURCES_DIR: &str = "sources";

/// A kind of native notation.
#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord)]
pub enum Kind {
    /// Square notation, drawn from a `.tex` file that uses Gregorio.
    Chant,
    /// Modern notation, drawn from a `.ly` file.
    Modern,
}

impl Kind {
    const ALL: [Self; 2] = [Self::Chant, Self::Modern];

    fn name(self) -> &'static str {
        match self {
            Self::Chant => "chant",
            Self::Modern => "modern",
        }
    }

    fn extension(self) -> &'static str {
        match self {
            Self::Chant => "tex",
            Self::Modern => "ly",
        }
    }
}

/// Draws a score's source as a PDF with one line of music per page.
pub trait Engraver: Sync {
    /// Draws the LilyPond file `source` to exactly `out`; its folder is the search path.
    ///
    /// # Errors
    /// Returns a message describing why drawing failed.
    fn lilypond(&self, source: &Path, out: &Path) -> Result<(), String>;

    /// Draws the LaTeX file `source`, which uses Gregorio, to exactly `out`; its folder is the search path.
    ///
    /// # Errors
    /// Returns a message describing why drawing failed.
    fn gregorio(&self, source: &Path, out: &Path) -> Result<(), String>;

    /// Names a program that drawing this kind needs and that is not installed.
    fn missing(&self, kind: Kind) -> Option<&'static str>;
}

/// The real engraver: LilyPond with `pdfunite`, and LuaLaTeX with Gregorio.
pub struct Programs;

/// Loads the cutting function and makes it the page builder's output, without touching the
/// source: a 400 pt line on a page so high that nearly every score fits on one. The PDF gets no
/// `/ID`, which would depend on the folder.
const CHANT_HOOKS: &str = r"\pdfvariable suppressoptionalinfo 512 \AddToHook{begindocument/before}{\RequirePackage{geometry}\geometry{papersize={420pt,16000pt},margin=10pt}}\AddToHook{begindocument/end}{\directlua{dofile('notae-lines.lua')}\output={\directlua{notae_cut()}\setbox255\box255 \deadcycles0 }}\input{notae-source.tex}";

impl Engraver for Programs {
    fn lilypond(&self, source: &Path, out: &Path) -> Result<(), String> {
        in_work_folder(source, out, |sources, work| {
            // Nothing of the file's name reaches LilyPond.
            fs::copy(source, work.join("source.ly")).map_err(|e| e.to_string())?;
            fs::write(work.join("notae-lines.ly"), include_str!("modern-lines.ly"))
                .map_err(|e| e.to_string())?;
            run(program("lilypond", work)
                .args(["-s", "-dbackend=cairo", "--pdf", "-dno-point-and-click"])
                .arg("-dinclude-settings=notae-lines.ly")
                .arg("-dseparate-page-formats=pdf")
                .arg("-I")
                .arg(sources)
                .args(["-o", "source", "source.ly"]))?;
            let lines: Vec<String> = (1..)
                .map(|n| format!("line-{n}.pdf"))
                .take_while(|name| work.join(name).is_file())
                .collect();
            if lines.is_empty() {
                return Err("lilypond wrote no lines".to_owned());
            }
            run(program("pdfunite", work).args(lines).arg("all.pdf"))?;
            fs::copy(work.join("all.pdf"), out).map_err(|e| e.to_string())?;
            Ok(())
        })
    }

    fn gregorio(&self, source: &Path, out: &Path) -> Result<(), String> {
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
                run(program("lualatex", work)
                    .args(["-interaction=nonstopmode", "-halt-on-error"])
                    .args(["-shell-escape", "-jobname=notae-out", CHANT_HOOKS]))?;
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

    fn missing(&self, kind: Kind) -> Option<&'static str> {
        let programs = match kind {
            Kind::Chant => ["lualatex", "gregorio"],
            Kind::Modern => ["lilypond", "pdfunite"],
        };
        programs.into_iter().find(|program| {
            let started = Command::new(program)
                .arg("--version")
                .stdin(Stdio::null())
                .output();
            started.is_err_and(|e| e.kind() == std::io::ErrorKind::NotFound)
        })
    }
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
        // TeX would break its messages at 79 characters.
        .env("max_print_line", "1000");
    command
}

fn run(command: &mut Command) -> Result<(), String> {
    let name = command.get_program().to_string_lossy().into_owned();
    let output = command
        .output()
        .map_err(|e| format!("cannot run {name}: {e}"))?;
    if output.status.success() {
        return Ok(());
    }
    let text = [output.stdout, output.stderr].concat();
    let text = String::from_utf8_lossy(&text);
    let why = useful_line(&text).map_or_else(|| output.status.to_string(), one_line);
    Err(format!("{name} failed: {why}"))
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

/// Copies the files and folders in `from` into the folder `to`.
fn copy_folder(from: &Path, to: &Path) -> std::io::Result<()> {
    for item in fs::read_dir(from)? {
        let item = item?;
        let target = to.join(item.file_name());
        if item.file_type()?.is_dir() {
            fs::create_dir(&target)?;
            copy_folder(&item.path(), &target)?;
        } else if item.path().is_file() {
            fs::copy(item.path(), target)?;
        }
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
            list_files(&dir, "", &mut files)
                .map_err(|e| ToolError::new(&format!("listing {SOURCES_DIR}"), e))?;
        }
        Ok(Self { dir, files })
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

    /// The SHA-256 of all that a source is drawn from: the source, the shared styles (`.ily` and
    /// `.sty`), and every file whose stem one of these names, directly or through another.
    /// A stem that only looks like a name costs a drawing that was not needed.
    fn digest(&self, source: &str) -> Result<String, ToolError> {
        let shared = |f: &&String| f.ends_with(".ily") || f.ends_with(".sty");
        let mut waiting: Vec<&str> = self.files.iter().filter(shared).map(|f| &**f).collect();
        waiting.push(source);
        let mut taken: BTreeMap<&str, Vec<u8>> = BTreeMap::new();
        while let Some(file) = waiting.pop() {
            if taken.contains_key(file) {
                continue;
            }
            let bytes = self.read(file)?;
            let text = String::from_utf8_lossy(&bytes);
            waiting.extend(
                self.files
                    .iter()
                    .filter(|f| !taken.contains_key(f.as_str()) && text.contains(stem(f)))
                    .map(|f| &**f),
            );
            taken.insert(file, bytes);
        }
        let mut hasher = Sha256::new();
        hasher.update(DRAWING_VERSION);
        for (file, bytes) in taken {
            for part in [file.as_bytes(), &bytes] {
                hasher.update((part.len() as u64).to_le_bytes());
                hasher.update(part);
            }
        }
        Ok(hex(&hasher.finalize()))
    }
}

/// Lists the files below `dir` that a source can include. One whose name is not UTF-8 is left out,
/// and so is one without an extension: a `Makefile` names every chant and would tie them together.
fn list_files(dir: &Path, prefix: &str, out: &mut Vec<String>) -> std::io::Result<()> {
    for item in fs::read_dir(dir)? {
        let item = item?;
        let name = item.file_name();
        let Some(name) = name.to_str() else { continue };
        let path = format!("{prefix}{name}");
        if item.file_type()?.is_dir() {
            list_files(&item.path(), &format!("{path}/"), out)?;
        } else if Path::new(name).extension().is_some() && item.path().is_file() {
            out.push(path);
        }
    }
    Ok(())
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

/// One drawing to make.
struct Job {
    /// The score, for messages.
    path: String,
    sha256: String,
    kind: Kind,
    source: PathBuf,
    digest: String,
    /// Where it is drawn first.
    temp: PathBuf,
}

/// Where a score's drawing belongs.
fn target(library: &Path, sha256: &str, kind: Kind) -> PathBuf {
    library
        .join(SIDECAR_NOTATION)
        .join(sha256)
        .join(format!("{}.pdf", kind.name()))
}

/// Sets each entry's notation: the drawings in `.notae/` that are still current and, with an
/// `engraver`, new ones in `staging` for the rest. Returns the new files and where they belong.
pub(crate) fn draw(
    library: &Path,
    staging: &Path,
    entries: &mut [SidecarEntry],
    engraver: Option<&dyn Engraver>,
    report: &mut Report,
) -> Result<Vec<(PathBuf, PathBuf)>, ToolError> {
    let sources = Sources::open(library)?;
    let listed = listed_notation(library);
    // By the PDF's hash, as the files are: two equal PDFs share their drawings.
    let mut current: BTreeMap<(String, Kind), String> = BTreeMap::new();
    let mut jobs: Vec<Job> = Vec::new();
    let mut without_notes = 0;
    for entry in entries.iter() {
        for kind in Kind::ALL {
            let source = format!("{}.{}", stem(&entry.path), kind.extension());
            let key = (entry.sha256.clone(), kind);
            let known = current.contains_key(&key)
                || jobs
                    .iter()
                    .any(|job| job.sha256 == entry.sha256 && job.kind == kind);
            if known || !sources.files.contains(&source) {
                continue;
            }
            if kind == Kind::Chant && !sources.is_chant(&source)? {
                without_notes += 1;
                continue;
            }
            let digest = sources.digest(&source)?;
            if listed.get(&key) == Some(&digest) && target(library, &entry.sha256, kind).is_file() {
                current.insert(key, digest);
                continue;
            }
            jobs.push(Job {
                path: entry.path.clone(),
                sha256: entry.sha256.clone(),
                kind,
                source: sources.dir.join(&source),
                digest,
                temp: staging.join(format!("{}-{}.pdf", entry.sha256, kind.name())),
            });
        }
    }

    let mut staged = Vec::new();
    if let Some(engraver) = engraver {
        for kind in Kind::ALL {
            if jobs.iter().any(|job| job.kind == kind)
                && let Some(program) = engraver.missing(kind)
            {
                report
                    .errors
                    .push(format!("{program} is not installed; --notation needs it"));
            }
        }
        if !report.errors.is_empty() {
            return Ok(Vec::new());
        }
        let unchanged = current.len();
        fs::create_dir_all(staging).map_err(|e| ToolError::new("creating staging directory", e))?;
        let results = draw_all(&jobs, engraver);
        for (job, result) in jobs.iter().zip(results) {
            match result {
                Ok(()) => {
                    staged.push((job.temp.clone(), target(library, &job.sha256, job.kind)));
                    current.insert((job.sha256.clone(), job.kind), job.digest.clone());
                }
                Err(e) => report.warnings.push(format!(
                    "{:?}: the {} notation was not drawn: {e}",
                    job.path,
                    job.kind.name()
                )),
            }
        }
        report.notes.push(format!(
            "notation: {} drawn, {unchanged} unchanged, {without_notes} without notes, {} failed",
            staged.len(),
            jobs.len() - staged.len()
        ));
    }

    for entry in entries {
        let drawn = |kind| current.get(&(entry.sha256.clone(), kind)).cloned();
        let notation = Notation {
            chant: drawn(Kind::Chant),
            modern: drawn(Kind::Modern),
        };
        entry.notation = (notation != Notation::default()).then_some(notation);
    }
    Ok(staged)
}

/// Draws the jobs on all cores and returns their results in the order of the jobs.
fn draw_all(jobs: &[Job], engraver: &dyn Engraver) -> Vec<Result<(), String>> {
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
                    let result = draw_one(job, engraver);
                    let mut done = done.lock().unwrap_or_else(PoisonError::into_inner);
                    done.insert(i, result);
                    eprintln!(
                        "[{}/{}] {:?} {}",
                        done.len(),
                        jobs.len(),
                        job.path,
                        job.kind.name()
                    );
                }
            });
        }
    });
    let done = done.into_inner().unwrap_or_else(PoisonError::into_inner);
    done.into_values().collect()
}

fn draw_one(job: &Job, engraver: &dyn Engraver) -> Result<(), String> {
    match job.kind {
        Kind::Chant => engraver.gregorio(&job.source, &job.temp),
        Kind::Modern => engraver.lilypond(&job.source, &job.temp),
    }?;
    match fs::metadata(&job.temp) {
        Ok(m) if m.is_file() && m.len() > 0 => Ok(()),
        _ => Err("no output file".to_owned()),
    }
}

/// What the library.json of the last build says its drawings were made from.
fn listed_notation(library: &Path) -> BTreeMap<(String, Kind), String> {
    let file = fs::read(library.join(SIDECAR_FILE))
        .ok()
        .and_then(|bytes| serde_json::from_slice::<SidecarFile>(&bytes).ok());
    let mut listed = BTreeMap::new();
    for entry in file.into_iter().flat_map(|file| file.scores) {
        let notation = entry.notation.unwrap_or_default();
        for (kind, digest) in Kind::ALL.into_iter().zip([notation.chant, notation.modern]) {
            if let Some(digest) = digest {
                listed.insert((entry.sha256.clone(), kind), digest);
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
        let is_hash =
            name.len() == 64 && name.bytes().all(|b| matches!(b, b'0'..=b'9' | b'a'..=b'f'));
        if !is_hash || !item.file_type().is_ok_and(|t| t.is_dir()) {
            continue;
        }
        let notation = scores
            .iter()
            .find(|entry| entry.sha256 == name)
            .and_then(|entry| entry.notation.clone())
            .unwrap_or_default();
        for (digest, file) in [notation.chant, notation.modern]
            .into_iter()
            .zip(NOTATION_FILES)
        {
            let path = item.path().join(file);
            if digest.is_none() && path.is_file() {
                fs::remove_file(&path).map_err(|e| ToolError::new(ctx, e))?;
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
