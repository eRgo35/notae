//! Reading the `Indeks.csv` catalogue.

use std::collections::HashMap;
use std::path::Path;

use notae_domain::{PageRanges, Version, parse_page_ranges, parse_versions};

use crate::ToolError;

const CHANT_SET: &str = "Strony chorałowe";
const MODERN_SET: &str = "Strony współczesne";
const SPLIT: &str = "Zapis współczesny od strony";
pub(crate) const VERSIONS: &str = "Wersje";

/// The columns `notae init` writes, in order. The tool also reads the old columns that `Wersje`
/// replaces: `Zapis współczesny od strony`, `Strony chorałowe` and `Strony współczesne`.
pub(crate) const COLUMNS: [&str; 8] = [
    "ID",
    "Tytuł",
    "Autor",
    "Rodzaj",
    "Tagi",
    "Nazwa pliku",
    "Tekst OCR",
    VERSIONS,
];

/// The catalogue fields of one `Indeks.csv` row.
#[derive(Debug, Clone, PartialEq, Eq, Default)]
pub struct CsvRow {
    /// `ID` column.
    pub id: Option<u32>,
    /// `Tytuł` column.
    pub title: Option<String>,
    /// `Autor` column.
    pub author: Option<String>,
    /// `Rodzaj` column.
    pub kind: Option<String>,
    /// `Tagi` column (optional), split on `;`.
    pub tags: Vec<String>,
    /// `Tekst OCR` column.
    pub text: Option<String>,
    /// `Zapis współczesny od strony` column (optional), a 1-based page.
    pub modern_from_page: Option<u32>,
    /// `Strony chorałowe` column (optional), page ranges such as `1-2,5`.
    pub chant_pages: Option<PageRanges>,
    /// `Strony współczesne` column (optional), page ranges such as `1-2,5`.
    pub modern_pages: Option<PageRanges>,
    /// `Wersje` column (optional), versions such as `Chorał: 1-2; Współczesny: 3-5`.
    pub versions: Option<Vec<Version>>,
}

/// Reads the catalogue, keyed by its `Nazwa pliku` column.
///
/// The file is UTF-8, with or without a byte order mark.
///
/// # Errors
/// Returns an error when the file cannot be read, is not valid CSV, lacks the
/// `Nazwa pliku` column, or has an `ID` or `Zapis współczesny od strony` that is not a number (the page must be at least 1), has a
/// page set that is not valid page ranges, fills in only one of `Strony chorałowe` and `Strony współczesne`, has
/// `Wersje` that are not valid versions, or fills in `Wersje` and an old column.
pub fn read_index(path: &Path) -> Result<HashMap<String, CsvRow>, ToolError> {
    let ctx = || format!("reading {}", path.display());
    let bytes = std::fs::read(path).map_err(|e| ToolError::new(&ctx(), e))?;
    let bytes = bytes.strip_prefix(b"\xEF\xBB\xBF").unwrap_or(&bytes);
    let mut reader = csv::Reader::from_reader(bytes);
    let headers = reader
        .headers()
        .map_err(|e| ToolError::new(&ctx(), e))?
        .clone();
    let column = |name: &str| headers.iter().position(|h| h.trim() == name);
    let file_col = column("Nazwa pliku")
        .ok_or_else(|| ToolError::new(&ctx(), "missing column `Nazwa pliku`"))?;
    let (id_col, title_col, author_col) = (column("ID"), column("Tytuł"), column("Autor"));
    let (kind_col, tags_col, text_col) = (column("Rodzaj"), column("Tagi"), column("Tekst OCR"));
    let modern_col = column(SPLIT);
    let versions_col = column(VERSIONS);
    let (chant_set_col, modern_set_col) = (column(CHANT_SET), column(MODERN_SET));

    let mut rows = HashMap::new();
    for record in reader.records() {
        let record = record.map_err(|e| ToolError::new(&ctx(), e))?;
        let field = |col: Option<usize>| col.and_then(|c| record.get(c));
        let trimmed = |col| field(col).map(str::trim).filter(|v| !v.is_empty());
        let Some(file) = trimmed(Some(file_col)) else {
            continue;
        };
        let id = match trimmed(id_col) {
            Some(v) => Some(
                v.parse::<u32>()
                    .map_err(|_| ToolError::new(&ctx(), format!("bad ID `{v}` for {file}")))?,
            ),
            None => None,
        };
        let modern_from_page = match trimmed(modern_col) {
            Some(v) => Some(v.parse::<u32>().ok().filter(|&n| n > 0).ok_or_else(|| {
                ToolError::new(&ctx(), format!("bad `{SPLIT}` `{v}` for {file}"))
            })?),
            None => None,
        };
        let page_set = |col, name: &str| match trimmed(col) {
            Some(v) => parse_page_ranges(v)
                .map(Some)
                .map_err(|e| ToolError::new(&ctx(), format!("bad `{name}` `{v}` for {file}: {e}"))),
            None => Ok(None),
        };
        let chant_pages = page_set(chant_set_col, CHANT_SET)?;
        let modern_pages = page_set(modern_set_col, MODERN_SET)?;
        let missing = match (&chant_pages, &modern_pages) {
            (Some(_), None) => Some(MODERN_SET),
            (None, Some(_)) => Some(CHANT_SET),
            _ => None,
        };
        if let Some(missing) = missing {
            return Err(ToolError::new(
                &ctx(),
                format!("`{missing}` is empty for {file}; fill in both page sets or neither"),
            ));
        }
        let versions = match trimmed(versions_col) {
            Some(v) => Some(parse_versions(v).map_err(|e| {
                ToolError::new(&ctx(), format!("bad `{VERSIONS}` `{v}` for {file}: {e}"))
            })?),
            None => None,
        };
        if versions.is_some()
            && let Some(old) = [
                (modern_col, SPLIT),
                (chant_set_col, CHANT_SET),
                (modern_set_col, MODERN_SET),
            ]
            .into_iter()
            .find_map(|(col, name)| trimmed(col).map(|_| name))
        {
            return Err(ToolError::new(
                &ctx(),
                format!("{file} fills in both `{VERSIONS}` and `{old}`; keep `{VERSIONS}` alone"),
            ));
        }
        let tags = field(tags_col)
            .unwrap_or("")
            .split(';')
            .map(str::trim)
            .filter(|t| !t.is_empty())
            .map(str::to_owned)
            .collect();
        if rows.contains_key(file) {
            return Err(ToolError::new(
                &ctx(),
                format!("duplicate `Nazwa pliku`: {file}"),
            ));
        }
        rows.insert(
            file.to_owned(),
            CsvRow {
                id,
                title: trimmed(title_col).map(str::to_owned),
                author: trimmed(author_col).map(str::to_owned),
                kind: trimmed(kind_col).map(str::to_owned),
                tags,
                text: field(text_col)
                    .filter(|t| !t.trim().is_empty())
                    .map(str::to_owned),
                modern_from_page,
                chant_pages,
                modern_pages,
                versions,
            },
        );
    }
    Ok(rows)
}
