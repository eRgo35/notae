//! The `notae` tool: writes the `.notae/` sidecar (`library.json` and thumbnails) next to a score library.

mod build;
mod check;
mod index_csv;
mod notation;
mod ocr;
mod pack;
mod pages;
mod thumbnails;

use std::fmt;
use std::io::Write;

pub use build::{Report, read_layout, run};
pub use check::{FontChecker, FontsError, Pdffonts, check, check_with};
pub use index_csv::{CsvRow, read_index};
pub use notation::{Engraver, Kind, Programs};
pub use ocr::{PageReader, ReadError, Tesseract, ocr};
pub use pack::{pack, pack_with, unpack};
pub use pages::{PageCounter, Pdfinfo};
pub use thumbnails::{Pdftoppm, Renderer};

/// Prints a line to stderr, where nobody may be reading: `notae build … 2>&1 | head`.
pub fn say(line: fmt::Arguments) {
    let _ = writeln!(std::io::stderr(), "{line}");
}

/// A failure that stops the tool before it can report per-file problems.
#[derive(Debug)]
pub struct ToolError(String);

impl ToolError {
    pub(crate) fn new(context: &str, cause: impl fmt::Display) -> Self {
        Self(format!("{context}: {cause}"))
    }
}

impl fmt::Display for ToolError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.write_str(&self.0)
    }
}

impl std::error::Error for ToolError {}
