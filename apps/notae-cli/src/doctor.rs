//! `notae doctor`: the external programs, the one list of them, and whether they are there.

use std::io::Read;
use std::process::{Command, Stdio};
use std::time::Duration;

use crate::check::one_line;
use crate::notation::wait;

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

const PROGRAMS: [Program; 9] = [
    Program {
        always: true,
        ..Program::new("pdftoppm", "-v", "build, ocr")
    },
    Program::new(
        "pdfinfo",
        "-v",
        "build, check, pack and info, for scores with page sets",
    ),
    Program::new("pdffonts", "-v", "check, pack"),
    Program::new("pdftotext", "-v", "ocr"),
    Program::new("tesseract", "--version", "ocr"),
    Program::new("lilypond", "--version", "build --notation (modern)"),
    Program::new("pdfunite", "-v", "build --notation (modern)"),
    Program::new("lualatex", "--version", "build --notation (chant)"),
    Program::new("gregorio", "--version", "build --notation (chant)"),
];

pub(crate) const PDFTOPPM: &Program = &PROGRAMS[0];
pub(crate) const PDFINFO: &Program = &PROGRAMS[1];
pub(crate) const PDFFONTS: &Program = &PROGRAMS[2];
pub(crate) const PDFTOTEXT: &Program = &PROGRAMS[3];
pub(crate) const TESSERACT: &Program = &PROGRAMS[4];
pub(crate) const LILYPOND: &Program = &PROGRAMS[5];
pub(crate) const PDFUNITE: &Program = &PROGRAMS[6];
pub(crate) const LUALATEX: &Program = &PROGRAMS[7];
pub(crate) const GREGORIO: &Program = &PROGRAMS[8];

/// How long a program may take to say its version.
const LIMIT: Duration = Duration::from_secs(10);

/// A line for each external program: its version or what is wrong, and the commands that need it.
/// Also returns whether those that every build needs work.
pub fn doctor() -> (String, bool) {
    let mut lines = Vec::new();
    let mut can_build = true;
    for program in &PROGRAMS {
        let version = answer(program.command().arg(program.version_flag), LIMIT);
        can_build &= version.is_ok() || !program.always;
        let works = version.is_ok();
        let version = version.map(|text| {
            let first = text.lines().find(|line| !line.trim().is_empty());
            first.map_or_else(|| "installed".to_owned(), one_line)
        });
        lines.push((program.name, version, program.needed_by));
        if program.name == TESSERACT.name && works {
            let languages = answer(program.command().arg("--list-langs"), LIMIT);
            let polish = languages.and_then(|text| {
                if text.lines().any(|line| line.trim() == "pol") {
                    Ok("installed".to_owned())
                } else {
                    Err("not found".to_owned())
                }
            });
            lines.push(("  pol", polish, "ocr, unless --lang names another"));
        }
    }
    let lines: Vec<(&str, String, &str)> = lines
        .into_iter()
        .map(|(name, state, needed_by)| (name, state.unwrap_or_else(|why| why), needed_by))
        .collect();
    let width = lines
        .iter()
        .map(|(_, state, _)| state.chars().count())
        .max();
    let width = width.unwrap_or_default();
    let text = lines
        .iter()
        .map(|(name, state, needed_by)| format!("{name:<11}{state:<width$}  {needed_by}\n"))
        .collect();
    (text, can_build)
}

/// What a program prints within `limit`, or why it does not work.
fn answer(command: &mut Command, limit: Duration) -> Result<String, String> {
    let mut child = command
        .stdin(Stdio::null())
        .stdout(Stdio::piped())
        .stderr(Stdio::piped())
        .spawn()
        .map_err(|e| match e.kind() {
            std::io::ErrorKind::NotFound => "not found".to_owned(),
            _ => format!("does not run: {e}"),
        })?;
    let Some(status) = wait(&mut child, limit)? else {
        return Err("does not answer".to_owned());
    };
    let mut bytes = Vec::new();
    if let Some(mut stdout) = child.stdout.take() {
        stdout.read_to_end(&mut bytes).map_err(|e| e.to_string())?;
    }
    if let Some(mut stderr) = child.stderr.take() {
        stderr.read_to_end(&mut bytes).map_err(|e| e.to_string())?;
    }
    if status.success() {
        Ok(String::from_utf8_lossy(&bytes).into_owned())
    } else {
        Err(format!("does not run ({status})"))
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn each_constant_is_the_program_it_is_named_after() {
        let names = [
            PDFTOPPM, PDFINFO, PDFFONTS, PDFTOTEXT, TESSERACT, LILYPOND, PDFUNITE, LUALATEX,
            GREGORIO,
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
                "pdfunite",
                "lualatex",
                "gregorio"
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
}
