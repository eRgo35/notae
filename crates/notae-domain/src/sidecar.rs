//! The `.notae/library.json` sidecar a PC tool writes next to a score library.

use serde::{Deserialize, Serialize};

use crate::{Layout, PackageError, PageRanges};

/// Version of the sidecar format this build reads and writes.
pub const SIDECAR_VERSION: u32 = 1;
/// Sidecar directory, relative to the library root.
pub const SIDECAR_DIR: &str = ".notae";
/// Sidecar metadata file, relative to the library root.
pub const SIDECAR_FILE: &str = ".notae/library.json";
/// Sidecar thumbnail directory, relative to the library root.
pub const SIDECAR_THUMBNAILS: &str = ".notae/thumbnails";

/// The whole `library.json` document.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct SidecarFile {
    /// Format version, see [`SIDECAR_VERSION`].
    pub version: u32,
    /// Name and version of the tool that wrote the file.
    pub generator: String,
    /// One entry per score, sorted by path.
    pub scores: Vec<SidecarEntry>,
    /// Library layout, kept raw so a malformed one cannot stop the scores from
    /// parsing; read it with [`SidecarFile::layout`].
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub layout: Option<serde_json::Value>,
}

impl SidecarFile {
    /// The library layout, or an error when the stored value is not a valid one.
    pub fn layout(&self) -> Result<Option<Layout>, PackageError> {
        let Some(value) = &self.layout else {
            return Ok(None);
        };
        let layout: Layout = serde_json::from_value(value.clone())
            .map_err(|e| PackageError::Invalid(format!("layout: {e}")))?;
        layout.validate()?;
        Ok(Some(layout))
    }
}

/// Metadata the PC tool computed for one score.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct SidecarEntry {
    /// Library-relative, `/`-separated path of the PDF.
    pub path: String,
    /// Size of the PDF in bytes.
    pub size: u64,
    /// Lowercase hex SHA-256 of the PDF.
    pub sha256: String,
    /// Catalogue number, when known.
    pub number: Option<u32>,
    /// Title, when known.
    pub title: Option<String>,
    /// Composer, when known.
    pub composer: Option<String>,
    /// Tags; absent in the file means none.
    #[serde(default)]
    pub tags: Vec<String>,
    /// Extracted page text, when available.
    pub text: Option<String>,
    /// 1-based page where the modern notation starts, when the score has one.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub modern_from_page: Option<u32>,
    /// Pages shown in the chant view; checked with [`crate::validate_page_ranges`].
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub chant_pages: Option<PageRanges>,
    /// Pages shown in the modern view; checked with [`crate::validate_page_ranges`].
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub modern_pages: Option<PageRanges>,
}

#[cfg(test)]
mod tests {
    use super::*;

    const EXAMPLE: &str = r#"{
  "version": 1,
  "generator": "notae-sidecar 0.8.0",
  "scores": [
    {
      "path": "001 - Adeste Fideles.pdf",
      "size": 201714,
      "sha256": "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
      "number": 1,
      "title": "Adeste Fideles",
      "composer": null,
      "tags": ["Z katalogu"],
      "text": "Adeste Fideles. 1. Adeste fideles laeti triumphantes, …"
    }
  ]
}"#;

    #[test]
    fn sidecar_file_round_trips_the_spec_example() {
        let file: SidecarFile = serde_json::from_str(EXAMPLE).expect("parse");
        assert_eq!(file.version, SIDECAR_VERSION);
        assert_eq!(file.scores[0].number, Some(1));
        assert_eq!(file.scores[0].composer, None);
        assert_eq!(file.scores[0].tags, vec!["Z katalogu".to_owned()]);

        let json = serde_json::to_string(&file).expect("serialize");
        let again: SidecarFile = serde_json::from_str(&json).expect("reparse");
        assert_eq!(again, file);
    }

    fn entry(modern_from_page: Option<u32>) -> SidecarEntry {
        SidecarEntry {
            path: "a.pdf".to_owned(),
            size: 1,
            sha256: "00".repeat(32),
            number: None,
            title: None,
            composer: None,
            tags: Vec::new(),
            text: None,
            modern_from_page,
            chant_pages: None,
            modern_pages: None,
        }
    }

    #[test]
    fn entry_without_split_omits_field() {
        let json = serde_json::to_string(&entry(None)).expect("serialize");
        assert!(!json.contains("modern_from_page"), "{json}");
    }

    #[test]
    fn entry_with_split_round_trips() {
        let json = serde_json::to_string(&entry(Some(3))).expect("serialize");
        let again: SidecarEntry = serde_json::from_str(&json).expect("reparse");
        assert_eq!(again.modern_from_page, Some(3));
    }

    #[test]
    fn reads_a_0_16_library() {
        let file: SidecarFile = serde_json::from_str(EXAMPLE).expect("parse");
        assert_eq!(file.layout, None);
        assert_eq!(file.layout(), Ok(None));
        assert_eq!(file.scores[0].chant_pages, None);
        assert_eq!(file.scores[0].modern_pages, None);
        let json = serde_json::to_string(&file).expect("serialize");
        assert!(!json.contains("layout"), "{json}");
    }

    #[test]
    fn entry_without_sets_omits_the_fields() {
        let json = serde_json::to_string(&entry(Some(3))).expect("serialize");
        assert!(!json.contains("pages\""), "{json}");
        // 0.16.0 wrote exactly this, and its digest depends on the bytes.
        let sha = "00".repeat(32);
        assert_eq!(
            json,
            format!(
                r#"{{"path":"a.pdf","size":1,"sha256":"{sha}","number":null,"title":null,"composer":null,"tags":[],"text":null,"modern_from_page":3}}"#
            )
        );
    }

    #[test]
    fn page_sets_round_trip_as_pairs() {
        let mut e = entry(None);
        e.chant_pages = Some(vec![(1, 2), (5, 5)]);
        e.modern_pages = Some(vec![(3, 4)]);
        let json = serde_json::to_string(&e).expect("serialize");
        assert!(json.contains(r#""chant_pages":[[1,2],[5,5]]"#), "{json}");
        let again: SidecarEntry = serde_json::from_str(&json).expect("reparse");
        assert_eq!(again, e);
    }

    #[test]
    fn a_malformed_layout_leaves_the_scores_readable() {
        let json = r#"{"version":1,"generator":"g","layout":{"sections":"nope"},"scores":[]}"#;
        let file: SidecarFile = serde_json::from_str(json).expect("parse");
        assert!(file.layout().is_err());
        let json = r#"{"version":1,"generator":"g","layout":{"name":"Schola","future":1,"sections":[{"from":1,"to":9,"name":"A"}]},"scores":[]}"#;
        let file: SidecarFile = serde_json::from_str(json).expect("parse");
        let layout = file.layout().expect("valid").expect("present");
        assert_eq!(layout.name.as_deref(), Some("Schola"));
        assert_eq!(layout.sections.len(), 1);
    }
}
