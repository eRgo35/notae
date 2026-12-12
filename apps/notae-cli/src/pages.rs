//! Counting the pages of a PDF.

use std::path::Path;

use crate::doctor::PDFINFO;

/// Counts the pages of a PDF.
pub trait PageCounter {
    /// Returns the number of pages in `pdf`.
    ///
    /// # Errors
    /// Returns a message describing why the count failed.
    fn pages(&self, pdf: &Path) -> Result<u32, String>;
}

/// The real counter: the `pdfinfo` command line tool.
pub struct Pdfinfo;

impl PageCounter for Pdfinfo {
    fn pages(&self, pdf: &Path) -> Result<u32, String> {
        let output = PDFINFO
            .command()
            .arg(pdf)
            .output()
            .map_err(|e| format!("cannot run pdfinfo: {e}"))?;
        if !output.status.success() {
            return Err(format!(
                "pdfinfo failed ({}): {}",
                output.status,
                String::from_utf8_lossy(&output.stderr).trim()
            ));
        }
        String::from_utf8_lossy(&output.stdout)
            .lines()
            .find_map(|line| line.strip_prefix("Pages:"))
            .and_then(|n| n.trim().parse().ok())
            .ok_or_else(|| "pdfinfo reported no page count".to_owned())
    }
}
