//! Counting and measuring the pages of a PDF.

use std::path::Path;

use crate::doctor::PDFINFO;

/// Counts and measures the pages of a PDF.
pub trait PageCounter {
    /// Returns the number of pages in `pdf`.
    ///
    /// # Errors
    /// Returns a message describing why the count failed.
    fn pages(&self, pdf: &Path) -> Result<u32, String>;

    /// Returns the width of each page of `pdf` in millimetres.
    ///
    /// # Errors
    /// Returns a message describing why measuring failed.
    fn page_widths(&self, pdf: &Path) -> Result<Vec<f64>, String>;
}

/// The real counter: the `pdfinfo` command line tool.
pub struct Pdfinfo;

impl PageCounter for Pdfinfo {
    fn pages(&self, pdf: &Path) -> Result<u32, String> {
        pdfinfo(pdf, &[])?
            .lines()
            .find_map(|line| line.strip_prefix("Pages:"))
            .and_then(|n| n.trim().parse().ok())
            .ok_or_else(|| "pdfinfo reported no page count".to_owned())
    }

    fn page_widths(&self, pdf: &Path) -> Result<Vec<f64>, String> {
        // Every page: pdfinfo stops at the last.
        let info = pdfinfo(pdf, &["-f", "1", "-l", &i32::MAX.to_string()])?;
        Ok(page_widths(&info))
    }
}

/// What `pdfinfo` prints about `pdf`.
fn pdfinfo(pdf: &Path, args: &[&str]) -> Result<String, String> {
    let output = PDFINFO
        .command()
        .args(args)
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
    Ok(String::from_utf8_lossy(&output.stdout).into_owned())
}

/// The page widths in millimetres from lines such as `Page    1 size: 360.5 x 80 pts`.
fn page_widths(info: &str) -> Vec<f64> {
    info.lines()
        .filter_map(|line| line.strip_prefix("Page")?.split_once("size:"))
        .filter(|(page, _)| page.trim().parse::<u32>().is_ok())
        .filter_map(|(_, size)| size.split_whitespace().next()?.parse::<f64>().ok())
        .map(|points| points * 25.4 / 72.0)
        .collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn widths_are_read_in_millimetres() {
        let info = "Pages:           2\nPage    1 size: 360 x 80 pts\nPage    2 size: 72 x 9.5 pts\n\
                    Page    2 rot:  0\nPage size:      360 x 80 pts\n";
        assert_eq!(page_widths(info), [127.0, 25.4]);
    }
}
