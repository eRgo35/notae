//! `notae <command>`: the PC tool for a score library.

use std::io::Write;
use std::path::PathBuf;
use std::process::ExitCode;

use clap::{Parser, Subcommand};
use notae_cli::{
    Engraver, Pdfinfo, Pdftoppm, Programs, Report, Tesseract, ToolError, check, ocr, pack, run,
    unpack,
};
use notae_domain::parse_page_ranges;

#[derive(Parser)]
#[command(
    name = "notae",
    version,
    about = "The Notae PC tool for a score library"
)]
struct Cli {
    #[command(subcommand)]
    command: Command,
}

#[derive(Subcommand)]
enum Command {
    /// Write `.notae/` (library.json and thumbnails) for a library folder.
    Build {
        /// The library folder.
        folder: PathBuf,
        /// Also draw the scores line by line from `sources/`, with LilyPond and Gregorio. This runs
        /// the code in `sources/` (LaTeX and LilyPond), so use it only with sources you trust.
        #[arg(long)]
        notation: bool,
    },
    /// Validate a library folder, `.zip` or `.ntz`; changes nothing.
    Check {
        /// The folder or archive.
        source: PathBuf,
    },
    /// Check a built library folder, then write it as a package.
    Pack {
        /// The library folder, built with `notae build`.
        folder: PathBuf,
        /// The package to write.
        #[arg(short, long)]
        output: PathBuf,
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
        folder: PathBuf,
        /// Tesseract language, such as `pol` or `pol+eng`.
        #[arg(long, default_value = "pol")]
        lang: String,
    },
}

fn main() -> ExitCode {
    match Cli::parse().command {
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
            Ok(exclude) => finish(
                pack(&folder, &output, &exclude.unwrap_or_default()),
                "nothing was written",
            ),
            Err(e) => {
                eprintln!("error: --exclude: {e}");
                ExitCode::from(1)
            }
        },
        Command::Ocr { folder, lang } => {
            finish(ocr(&folder, &lang, &Tesseract), "nothing was written")
        }
        Command::Unpack { package, folder } => match unpack(&package, &folder) {
            Ok(()) => ExitCode::SUCCESS,
            Err(e) => {
                eprintln!("error: {e}");
                ExitCode::from(1)
            }
        },
    }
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

/// Prints a line to stderr, where nobody may be reading: `notae build … 2>&1 | head`.
fn say(line: std::fmt::Arguments) {
    let _ = writeln!(std::io::stderr(), "{line}");
}
