//! `notae <command>`: the PC tool for a score library.

use std::io::Write;
use std::path::PathBuf;
use std::process::ExitCode;

use clap::{Parser, Subcommand};
use notae_cli::{
    Engraver, Pdfinfo, Pdftoppm, Programs, Report, Tesseract, ToolError, check, clean,
    default_output, doctor, info, init, ocr, pack, run, say, unpack,
};
use notae_domain::parse_page_ranges;

#[derive(Parser)]
#[command(
    name = "notae",
    version,
    about = "The Notae PC tool for a score library",
    after_help = "Example:\n  cd my-library\n  notae build"
)]
struct Cli {
    #[command(subcommand)]
    command: Command,
}

#[derive(Subcommand)]
enum Command {
    /// Start a library: write `Indeks.csv` and `notae.json` for a folder of PDFs.
    Init {
        /// The folder; files that exist stay as they are.
        #[arg(default_value = ".")]
        folder: PathBuf,
    },
    /// Write `.notae/` (library.json and thumbnails) for a library folder.
    Build {
        /// The library folder.
        #[arg(default_value = ".")]
        folder: PathBuf,
        /// Also draw the scores line by line from `sources/` (LilyPond, MusicXML, or LaTeX with
        /// Gregorio). This runs the code in the `.ly` and `.tex` files there. A MusicXML file is
        /// checked first and refused if it holds anything Notae does not know. Use this only with
        /// sources from people you trust.
        #[arg(long)]
        notation: bool,
    },
    /// Validate a library folder, `.zip` or `.ntz`; changes nothing.
    Check {
        /// The folder or archive.
        #[arg(default_value = ".")]
        source: PathBuf,
    },
    /// Check a built library folder, then write it as a package.
    Pack {
        /// The library folder, built with `notae build`.
        #[arg(default_value = ".")]
        folder: PathBuf,
        /// The package to write [default: the library folder's name with `.ntz`, in the current folder].
        #[arg(short, long)]
        output: Option<PathBuf>,
        /// Catalogue numbers to leave out, such as `600-899` or `600-899,950`.
        #[arg(long)]
        exclude: Option<String>,
    },
    /// Extract a package into a new or empty folder.
    Unpack {
        /// The `.ntz` or `.zip` file.
        package: PathBuf,
        /// The new or empty folder.
        folder: PathBuf,
    },
    /// Fill empty `Tekst OCR` cells for scores that have no text, using Tesseract.
    Ocr {
        /// The library folder.
        #[arg(default_value = ".")]
        folder: PathBuf,
        /// Tesseract language, such as `pol` or `pol+eng`.
        #[arg(long, default_value = "pol")]
        lang: String,
    },
    /// Describe a library folder, `.zip` or `.ntz`; changes nothing.
    Info {
        /// The folder or archive.
        #[arg(default_value = ".")]
        source: PathBuf,
    },
    /// List the external programs, their versions and the commands that need them.
    Doctor,
    /// Remove what `notae build` writes, also the drawings, which can take minutes to make again.
    ///
    /// It knows the thumbnails and drawings in `.notae/` by their names; other files stay.
    Clean {
        /// The library folder.
        #[arg(default_value = ".")]
        folder: PathBuf,
    },
}

fn main() -> ExitCode {
    match Cli::parse().command {
        Command::Init { folder } => finish(init(&folder), "nothing was written"),
        Command::Build { folder, notation } => {
            let engraver = notation.then_some(&Programs as &dyn Engraver);
            finish(
                run(&folder, &Pdftoppm, &Pdfinfo, engraver),
                "nothing was written",
            )
        }
        Command::Check { source } => finish(check(&source), "the package has errors"),
        Command::Pack {
            folder,
            output,
            exclude,
        } => match exclude.as_deref().map(parse_page_ranges).transpose() {
            Ok(exclude) => {
                let output = output.map_or_else(|| default_output(&folder), Ok);
                let exclude = exclude.unwrap_or_default();
                finish(
                    output.and_then(|output| pack(&folder, &output, &exclude)),
                    "nothing was written",
                )
            }
            Err(e) => {
                say(format_args!("error: --exclude: {e}"));
                ExitCode::from(1)
            }
        },
        Command::Ocr { folder, lang } => {
            finish(ocr(&folder, &lang, &Tesseract), "nothing was written")
        }
        Command::Info { source } => match info(&source, &Pdfinfo, &Tesseract) {
            Ok(text) => {
                print(&text);
                ExitCode::SUCCESS
            }
            Err(e) => finish(Err(e), ""),
        },
        Command::Doctor => {
            let (text, can_build) = doctor();
            print(&text);
            if can_build {
                ExitCode::SUCCESS
            } else {
                say(format_args!(
                    "error: a program that every `notae build` needs does not work"
                ));
                ExitCode::from(1)
            }
        }
        Command::Clean { folder } => finish(clean(&folder), "nothing was removed"),
        Command::Unpack { package, folder } => match unpack(&package, &folder) {
            Ok(()) => ExitCode::SUCCESS,
            Err(e) => {
                say(format_args!("error: {e}"));
                ExitCode::from(1)
            }
        },
    }
}

/// Prints a command's result to stdout, where nobody may be reading: `notae info | head -1`.
fn print(text: &str) {
    let _ = std::io::stdout().write_all(text.as_bytes());
}

/// Prints a report and turns it into the exit code: 1 when it has errors.
fn finish(result: Result<Report, ToolError>, on_errors: &str) -> ExitCode {
    match result {
        Ok(report) => {
            for w in &report.warnings {
                say(format_args!("warning: {w}"));
            }
            for e in &report.errors {
                say(format_args!("error: {e}"));
            }
            for n in &report.notes {
                say(format_args!("{n}"));
            }
            if report.errors.is_empty() {
                ExitCode::SUCCESS
            } else {
                say(format_args!("{on_errors}"));
                ExitCode::from(1)
            }
        }
        Err(e) => {
            say(format_args!("error: {e}"));
            ExitCode::from(1)
        }
    }
}
