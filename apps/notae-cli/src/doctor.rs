//! `notae doctor`: the external programs, the one list of them, and whether they are there.

use std::process::{Command, Stdio};
use std::time::Duration;

use crate::check::one_line;
use crate::notation::run_to_file;
use crate::ocr::Scratch;

/// An external program. Only this file can make one, so whatever the tool runs is in [`PROGRAMS`].
pub(crate) struct Program {
    pub(crate) name: &'static str,
    version_flag: &'static str,
    needed_by: &'static str,
    /// Whether every `notae build` needs it.
    always: bool,
}

impl Program {
    const fn new(name: &'static str, version_flag: &'static str, needed_by: &'static str) -> Self {
        Self {
            name,
            version_flag,
            needed_by,
            always: false,
        }
    }

    /// A command that runs it.
    pub(crate) fn command(&self) -> Command {
        Command::new(self.name)
    }
}

const PROGRAMS: [Program; 10] = [
    Program {
        always: true,
        ..Program::new("pdftoppm", "-v", "build, ocr")
    },
    Program::new(
        "pdfinfo",
        "-v",
        "build, for page sets and the widths of --notation; check, pack and info, also for a start page of the modern notation",
    ),
    Program::new("pdffonts", "-v", "check, pack"),
    Program::new("pdftotext", "-v", "ocr, info"),
    Program::new("tesseract", "--version", "ocr"),
    Program::new("lilypond", "--version", "build --notation (modern)"),
    Program::new("lualatex", "--version", "build --notation (chant)"),
    Program::new("gregorio", "--version", "build --notation (chant)"),
    Program::new("musicxml2ly", "--version", "build --notation (MusicXML)"),
    Program::new(
        "qpdf",
        "--version",
        "build --notation, to compress the drawings; without it they are bigger",
    ),
];

pub(crate) const PDFTOPPM: &Program = &PROGRAMS[0];
pub(crate) const PDFINFO: &Program = &PROGRAMS[1];
pub(crate) const PDFFONTS: &Program = &PROGRAMS[2];
pub(crate) const PDFTOTEXT: &Program = &PROGRAMS[3];
pub(crate) const TESSERACT: &Program = &PROGRAMS[4];
pub(crate) const LILYPOND: &Program = &PROGRAMS[5];
pub(crate) const LUALATEX: &Program = &PROGRAMS[6];
pub(crate) const GREGORIO: &Program = &PROGRAMS[7];
pub(crate) const MUSICXML2LY: &Program = &PROGRAMS[8];
pub(crate) const QPDF: &Program = &PROGRAMS[9];

/// How long a program may take to say its version.
const LIMIT: Duration = Duration::from_secs(10);

/// A line for each external program: its version or what is wrong, and the commands that need it.
/// Also returns whether those that every build needs work.
pub fn doctor() -> (String, bool) {
    report(&PROGRAMS, LIMIT)
}

/// A program's name, its version or else what is wrong, and the commands that need it.
type Line = (&'static str, Result<String, String>, &'static str);

fn report(programs: &[Program], limit: Duration) -> (String, bool) {
    // All at once, so that several that hang take no longer than one.
    let answers: Vec<Vec<Line>> = std::thread::scope(|scope| {
        let running: Vec<_> = programs
            .iter()
            .map(|program| scope.spawn(move || ask(program, limit)))
            .collect();
        let ended = running.into_iter().map(|thread| thread.join());
        ended
            .map(|lines| lines.unwrap_or_else(|panic| std::panic::resume_unwind(panic)))
            .collect()
    });
    let can_build = programs.iter().zip(&answers).all(|(program, lines)| {
        !program.always || lines.first().is_some_and(|(_, state, _)| state.is_ok())
    });
    let lines: Vec<(&str, String, &str)> = answers
        .into_iter()
        .flatten()
        .map(|(name, state, needed_by)| (name, state.unwrap_or_else(|why| why), needed_by))
        .collect();
    let width = lines
        .iter()
        .map(|(_, state, _)| state.chars().count())
        .max();
    let width = width.unwrap_or_default();
    let text = lines
        .iter()
        .map(|(name, state, needed_by)| format!("{name:<12}{state:<width$}  {needed_by}\n"))
        .collect();
    (text, can_build)
}

/// The line of one program and, below Tesseract's, one for its Polish data.
fn ask(program: &Program, limit: Duration) -> Vec<Line> {
    let version = answer(program.command().arg(program.version_flag), limit).map(|text| {
        let first = text.lines().find(|line| !line.trim().is_empty());
        first.map_or_else(|| "installed".to_owned(), one_line)
    });
    let works = version.is_ok();
    let mut lines = vec![(program.name, version, program.needed_by)];
    if program.name == TESSERACT.name && works {
        let languages = answer(program.command().arg("--list-langs"), limit);
        let polish = languages.and_then(|text| {
            if text.lines().any(|line| line.trim() == "pol") {
                Ok("installed".to_owned())
            } else {
                Err("not found".to_owned())
            }
        });
        lines.push(("  pol", polish, "ocr, unless --lang names another"));
    }
    lines
}

/// What a program prints within `limit`, or why it does not work.
fn answer(command: &mut Command, limit: Duration) -> Result<String, String> {
    let work = Scratch::new()?;
    let output = work.0.join("output.txt");
    match run_to_file(command.stdin(Stdio::null()), &output, limit) {
        Ok(Some((status, text))) if status.success() => Ok(text),
        Ok(Some((status, _))) => Err(format!("does not run ({status})")),
        Ok(None) => Err("does not answer".to_owned()),
        Err(e) if e.kind() == std::io::ErrorKind::NotFound => Err("not found".to_owned()),
        Err(e) => Err(format!("does not run: {e}")),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn each_constant_is_the_program_it_is_named_after() {
        let names = [
            PDFTOPPM,
            PDFINFO,
            PDFFONTS,
            PDFTOTEXT,
            TESSERACT,
            LILYPOND,
            LUALATEX,
            GREGORIO,
            MUSICXML2LY,
            QPDF,
        ]
        .map(|program| program.name);
        assert_eq!(
            names,
            [
                "pdftoppm",
                "pdfinfo",
                "pdffonts",
                "pdftotext",
                "tesseract",
                "lilypond",
                "lualatex",
                "gregorio",
                "musicxml2ly",
                "qpdf"
            ]
        );
        assert_eq!(names.len(), PROGRAMS.len());
    }

    #[cfg(unix)]
    #[test]
    fn a_program_that_hangs_or_fails_is_told_from_a_missing_one() {
        let sh = |script: &str| {
            let mut command = Command::new("sh");
            answer(command.args(["-c", script]), Duration::from_millis(500))
        };
        assert_eq!(sh("echo 1.2; echo more >&2"), Ok("1.2\nmore\n".to_owned()));
        assert_eq!(sh("sleep 60"), Err("does not answer".to_owned()));
        assert_eq!(
            sh("exit 3"),
            Err("does not run (exit status: 3)".to_owned())
        );
        let missing = answer(&mut Command::new("notae-no-such-program"), LIMIT);
        assert_eq!(missing, Err("not found".to_owned()));
    }

    #[cfg(unix)]
    #[test]
    #[allow(clippy::disallowed_methods, reason = "tests read the native clock")]
    fn a_child_that_keeps_the_output_open_does_not_block() {
        let started = std::time::Instant::now();
        let mut command = Command::new("sh");
        let text = answer(command.args(["-c", "sleep 5 & echo 1.2"]), LIMIT);
        assert_eq!(text, Ok("1.2\n".to_owned()));
        assert!(started.elapsed() < Duration::from_secs(3));
    }

    #[cfg(unix)]
    #[test]
    #[allow(clippy::disallowed_methods, reason = "tests read the native clock")]
    fn hanging_programs_do_not_add_up_and_keep_their_order() {
        let programs = ["a", "b", "c", "d", "e", "f"].map(|by| Program::new("sleep", "60", by));
        let started = std::time::Instant::now();
        let (text, can_build) = report(&programs, Duration::from_millis(500));
        assert!(started.elapsed() < Duration::from_secs(2));
        assert!(can_build);
        let wanted =
            ["a", "b", "c", "d", "e", "f"].map(|by| format!("sleep       does not answer  {by}\n"));
        assert_eq!(text, wanted.concat());
    }
}
