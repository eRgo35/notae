//! `notae <command>`: the PC tool for a score library.

use std::path::{Path, PathBuf};
use std::process::ExitCode;

use clap::{Parser, Subcommand};
use notae_cli::{Pdfinfo, Pdftoppm, run};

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
    },
}

fn main() -> ExitCode {
    match Cli::parse().command {
        Command::Build { folder } => build(&folder),
    }
}

fn build(folder: &Path) -> ExitCode {
    match run(folder, &Pdftoppm, &Pdfinfo) {
        Ok(report) => {
            for w in &report.warnings {
                eprintln!("warning: {w}");
            }
            for e in &report.errors {
                eprintln!("error: {e}");
            }
            if report.errors.is_empty() {
                ExitCode::SUCCESS
            } else {
                eprintln!("nothing was written");
                ExitCode::from(1)
            }
        }
        Err(e) => {
            eprintln!("error: {e}");
            ExitCode::from(1)
        }
    }
}
