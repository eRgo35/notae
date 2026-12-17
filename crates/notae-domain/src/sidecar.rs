//! The `.notae/library.json` sidecar a PC tool writes next to a score library.

use serde::{Deserialize, Deserializer, Serialize, de::DeserializeOwned};

use crate::{
    Layout, PackageError, PageRanges, PageSets, Version, validate_page_ranges, validate_versions,
};

/// Version of the sidecar format this build reads and writes.
pub const SIDECAR_VERSION: u32 = 1;
/// Sidecar directory, relative to the library root.
pub const SIDECAR_DIR: &str = ".notae";
/// Sidecar metadata file, relative to the library root.
pub const SIDECAR_FILE: &str = ".notae/library.json";
/// Sidecar thumbnail directory, relative to the library root.
pub const SIDECAR_THUMBNAILS: &str = ".notae/thumbnails";
/// Native notation directory, relative to the library root: `<sha256>/<chant|modern>-<width>.pdf`,
/// or `<chant|modern>.pdf` from before widths.
pub const SIDECAR_NOTATION: &str = ".notae/notation";

/// The line widths, in millimetres, `notae build --notation` draws every source at: from a phone in
/// portrait to a large screen, a fifth to a quarter wider each step up to 110 mm, where the
/// apps' notation size steps finely, then wider steps for tablets and large screens, to keep
/// the package small. A library from before lists other widths (up to eight); the apps take
/// whatever widths it lists.
pub const NOTATION_WIDTHS: [u32; 6] = [60, 75, 90, 110, 165, 270];

/// The narrowest and widest width a `notation` may list, in millimetres.
const NOTATION_WIDTH_RANGE: std::ops::RangeInclusive<u32> = 20..=1000;

/// The most widths a `notation` may list: eight, as libraries built before the six of
/// [`NOTATION_WIDTHS`] list.
const MAX_NOTATION_WIDTHS: usize = 8;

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
    /// 1-based page where the modern notation starts, when the score has one; read it with
    /// [`SidecarEntry::split`].
    #[serde(
        default,
        skip_serializing_if = "Option::is_none",
        deserialize_with = "lenient"
    )]
    pub modern_from_page: Option<u32>,
    /// Pages shown in the chant view; checked with [`crate::validate_page_ranges`].
    #[serde(
        default,
        skip_serializing_if = "Option::is_none",
        deserialize_with = "lenient"
    )]
    pub chant_pages: Option<PageRanges>,
    /// Pages shown in the modern view; checked with [`crate::validate_page_ranges`].
    #[serde(
        default,
        skip_serializing_if = "Option::is_none",
        deserialize_with = "lenient"
    )]
    pub modern_pages: Option<PageRanges>,
    /// Native notation drawn for the score, when there is any; read it with
    /// [`SidecarEntry::notation`].
    #[serde(
        default,
        skip_serializing_if = "Option::is_none",
        deserialize_with = "lenient"
    )]
    pub notation: Option<Notation>,
    /// The score's named versions, in order; read them with [`SidecarEntry::versions`].
    #[serde(
        default,
        skip_serializing_if = "Option::is_none",
        deserialize_with = "lenient"
    )]
    pub versions: Option<Vec<Version>>,
}

/// Which native notation files a score has, in [`SIDECAR_NOTATION`] under the score's SHA-256.
/// Each value is the lowercase hex SHA-256 of what the file was drawn from.
#[derive(Debug, Clone, Default, PartialEq, Eq, Serialize, Deserialize)]
pub struct Notation {
    /// `chant.pdf`, drawn with Gregorio.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub chant: Option<String>,
    /// `modern.pdf`, drawn with LilyPond.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub modern: Option<String>,
    /// The line widths in millimetres each drawing was made at, narrowest first, its files then
    /// `<kind>-<width>.pdf`; empty for the one width of 0.17.0, in `<kind>.pdf`.
    #[serde(default, skip_serializing_if = "Vec::is_empty")]
    pub widths: Vec<u32>,
    /// Whether the modern drawing has a bar map beside each of its PDFs,
    /// `modern-<width>.bars.json` ([`crate::BarMap`]); only with `widths`.
    #[serde(default, skip_serializing_if = "std::ops::Not::not")]
    pub bars: bool,
}

/// A kind of native notation, and the name its files start with.
#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord)]
pub enum NotationKind {
    /// Square notation, drawn with Gregorio.
    Chant,
    /// Modern notation, drawn with LilyPond.
    Modern,
}

impl NotationKind {
    /// Both kinds.
    pub const ALL: [Self; 2] = [Self::Chant, Self::Modern];

    /// `chant` or `modern`.
    #[must_use]
    pub fn name(self) -> &'static str {
        match self {
            Self::Chant => "chant",
            Self::Modern => "modern",
        }
    }
}

impl Notation {
    /// The digest of the drawing of `kind`, when the score has one.
    #[must_use]
    pub fn drawn(&self, kind: NotationKind) -> Option<&str> {
        match kind {
            NotationKind::Chant => self.chant.as_deref(),
            NotationKind::Modern => self.modern.as_deref(),
        }
    }

    /// The files of the drawing of `kind`, in the score's folder of [`SIDECAR_NOTATION`], with
    /// their widths narrowest first; empty when there is no such drawing.
    #[must_use]
    pub fn files(&self, kind: NotationKind) -> Vec<(Option<u32>, String)> {
        if self.drawn(kind).is_none() {
            return Vec::new();
        }
        if self.widths.is_empty() {
            return vec![(None, format!("{}.pdf", kind.name()))];
        }
        self.widths
            .iter()
            .map(|&width| (Some(width), notation_file(kind, width)))
            .collect()
    }

    /// The bar maps of the modern drawing, in the score's folder of [`SIDECAR_NOTATION`], with
    /// their widths narrowest first; empty without them.
    #[must_use]
    pub fn bar_maps(&self) -> Vec<(u32, String)> {
        if !self.bars || self.modern.is_none() {
            return Vec::new();
        }
        self.widths
            .iter()
            .map(|&width| (width, bars_file(width)))
            .collect()
    }

    /// Every file the score's drawings have, chant first, then the bar maps.
    #[must_use]
    pub fn all_files(&self) -> Vec<String> {
        NotationKind::ALL
            .into_iter()
            .flat_map(|kind| self.files(kind))
            .map(|(_, name)| name)
            .chain(self.bar_maps().into_iter().map(|(_, name)| name))
            .collect()
    }
}

/// The bar map of the modern drawing at `width` millimetres.
#[must_use]
pub fn bars_file(width: u32) -> String {
    format!("modern-{width}.bars.json")
}

/// The file of a drawing of `kind` at `width` millimetres.
#[must_use]
pub fn notation_file(kind: NotationKind, width: u32) -> String {
    format!("{}-{width}.pdf", kind.name())
}

/// Whether a file in a score's notation folder is one a drawing may have: `chant.pdf`,
/// `modern-120.pdf`, `modern-120.bars.json` and the like.
#[must_use]
pub fn is_notation_file(name: &str) -> bool {
    if let Some(width) = name
        .strip_prefix("modern-")
        .and_then(|rest| rest.strip_suffix(".bars.json"))
    {
        return is_width(width);
    }
    let Some(stem) = name.strip_suffix(".pdf") else {
        return false;
    };
    NotationKind::ALL.into_iter().any(|kind| {
        stem.strip_prefix(kind.name())
            .is_some_and(|rest| rest.is_empty() || rest.strip_prefix('-').is_some_and(is_width))
    })
}

/// Whether `text` is a width in a file name: one to four digits.
fn is_width(text: &str) -> bool {
    !text.is_empty() && text.len() <= 4 && text.bytes().all(|b| b.is_ascii_digit())
}

impl SidecarEntry {
    /// Both page sets, or an error when only one is given or either is empty or not valid. The
    /// page count is not known here, so a page past the end passes.
    pub fn page_sets(&self) -> Result<Option<PageSets>, PackageError> {
        let (chant, modern) = match (&self.chant_pages, &self.modern_pages) {
            (None, None) => return Ok(None),
            (Some(chant), Some(modern)) => (chant, modern),
            _ => {
                return Err(PackageError::Invalid(
                    "only one of chant_pages and modern_pages is set".to_owned(),
                ));
            }
        };
        for ranges in [chant, modern] {
            validate_page_ranges(ranges, None)?;
        }
        Ok(Some(PageSets {
            chant: chant.clone(),
            modern: modern.clone(),
        }))
    }

    /// The named versions, or an error when they are not valid ([`validate_versions`]). The page
    /// count is not known here, so a page past the end passes.
    pub fn versions(&self) -> Result<Option<&[Version]>, PackageError> {
        match &self.versions {
            Some(versions) => validate_versions(versions, None).map(|()| Some(versions.as_slice())),
            None => Ok(None),
        }
    }

    /// The page where the modern notation starts, or an error when the value is not a page.
    pub fn split(&self) -> Result<Option<u32>, PackageError> {
        match self.modern_from_page {
            Some(0) => Err(PackageError::Invalid(
                "modern_from_page is not a page number".to_owned(),
            )),
            page => Ok(page),
        }
    }

    /// The drawings the score has, or an error when the value names neither.
    pub fn notation(&self) -> Result<Option<&Notation>, PackageError> {
        match &self.notation {
            Some(notation) if notation.chant.is_none() && notation.modern.is_none() => Err(
                PackageError::Invalid("notation names neither chant nor modern".to_owned()),
            ),
            Some(notation)
                if notation.widths.len() > MAX_NOTATION_WIDTHS
                    || notation.widths.windows(2).any(|pair| pair[0] >= pair[1])
                    || notation
                        .widths
                        .iter()
                        .any(|width| !NOTATION_WIDTH_RANGE.contains(width)) =>
            {
                Err(PackageError::Invalid(format!(
                    "notation widths must be at most {MAX_NOTATION_WIDTHS}, rising, each from {} to {} mm",
                    NOTATION_WIDTH_RANGE.start(),
                    NOTATION_WIDTH_RANGE.end()
                )))
            }
            notation => Ok(notation.as_ref()),
        }
    }
}

/// Reads a value of the wrong type as the type's default, which [`SidecarEntry::page_sets`],
/// [`SidecarEntry::split`] and [`SidecarEntry::notation`] refuse, so the rest of the file still
/// parses.
fn lenient<'de, D, T>(source: D) -> Result<Option<T>, D::Error>
where
    D: Deserializer<'de>,
    T: DeserializeOwned + Default,
{
    let value = Option::<serde_json::Value>::deserialize(source)?;
    Ok(value.map(|value| serde_json::from_value(value).unwrap_or_default()))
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
            notation: None,
            versions: None,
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

    #[test]
    fn page_sets_need_both_valid_sets() {
        let sets = |chant: Option<PageRanges>, modern: Option<PageRanges>| {
            let mut e = entry(None);
            e.chant_pages = chant;
            e.modern_pages = modern;
            e.page_sets()
        };
        assert_eq!(sets(None, None), Ok(None));
        assert_eq!(
            sets(Some(vec![(1, 2), (5, 5)]), Some(vec![(3, 900)])),
            Ok(Some(PageSets {
                chant: vec![(1, 2), (5, 5)],
                modern: vec![(3, 900)],
            }))
        );
        for (chant, modern) in [
            (Some(vec![(1, 2)]), None),
            (None, Some(vec![(1, 2)])),
            (Some(vec![(2, 1)]), Some(vec![(3, 4)])),
            (Some(vec![(1, 2)]), Some(vec![(0, 4)])),
            (Some(vec![(1, 2)]), Some(Vec::new())),
        ] {
            assert!(
                sets(chant.clone(), modern.clone()).is_err(),
                "{chant:?} {modern:?}"
            );
        }
    }

    #[test]
    fn a_malformed_page_set_leaves_the_scores_readable() {
        for set in [r#""1-2""#, "[[-1,2]]", "[[1]]"] {
            let json = serde_json::to_string(&entry(None))
                .expect("serialize")
                .replace(
                    r#""text":null"#,
                    &format!(r#""text":null,"chant_pages":{set},"modern_pages":[[3,4]]"#),
                );
            let e: SidecarEntry = serde_json::from_str(&json).expect(set);
            let error = e.page_sets().expect_err(set).to_string();
            assert!(error.contains("not a list of page pairs"), "{set}: {error}");
        }
    }

    #[test]
    fn notation_files_follow_the_widths() {
        let old = Notation {
            chant: Some("aa".to_owned()),
            modern: None,
            widths: Vec::new(),
            bars: false,
        };
        assert_eq!(
            old.files(NotationKind::Chant),
            [(None, "chant.pdf".to_owned())]
        );
        assert_eq!(old.files(NotationKind::Modern), []);
        assert_eq!(old.bar_maps(), []);
        let new = Notation {
            modern: Some("bb".to_owned()),
            widths: vec![60, 120],
            ..old
        };
        assert_eq!(
            new.all_files(),
            [
                "chant-60.pdf",
                "chant-120.pdf",
                "modern-60.pdf",
                "modern-120.pdf"
            ]
        );
        assert_eq!(
            new.files(NotationKind::Modern)[1],
            (Some(120), "modern-120.pdf".to_owned())
        );
        assert_eq!(new.bar_maps(), []);
        let json = serde_json::to_string(&new).expect("serialize");
        assert_eq!(json, r#"{"chant":"aa","modern":"bb","widths":[60,120]}"#);
        let with_bars = Notation { bars: true, ..new };
        assert_eq!(
            with_bars.bar_maps(),
            [
                (60, "modern-60.bars.json".to_owned()),
                (120, "modern-120.bars.json".to_owned())
            ]
        );
        assert_eq!(
            with_bars.all_files(),
            [
                "chant-60.pdf",
                "chant-120.pdf",
                "modern-60.pdf",
                "modern-120.pdf",
                "modern-60.bars.json",
                "modern-120.bars.json"
            ]
        );
        let json = serde_json::to_string(&with_bars).expect("serialize");
        assert_eq!(
            json,
            r#"{"chant":"aa","modern":"bb","widths":[60,120],"bars":true}"#
        );
        assert_eq!(
            serde_json::from_str::<Notation>(&json).expect("parse"),
            with_bars
        );
        for name in [
            "chant.pdf",
            "modern.pdf",
            "chant-60.pdf",
            "modern-1000.pdf",
            "modern-60.bars.json",
        ] {
            assert!(is_notation_file(name), "{name}");
        }
        for name in [
            "chant-.pdf",
            "chant-6a.pdf",
            "other.pdf",
            "chant.png",
            "modern-12345.pdf",
            "chant-60.bars.json",
            "modern.bars.json",
            "modern-60.json",
        ] {
            assert!(!is_notation_file(name), "{name}");
        }
    }

    #[test]
    fn notation_widths_are_six_and_stay_under_the_limit_older_libraries_reach() {
        assert_eq!(NOTATION_WIDTHS.as_slice(), [60, 75, 90, 110, 165, 270]);
        assert!(NOTATION_WIDTHS.len() < MAX_NOTATION_WIDTHS);
    }

    #[test]
    fn eight_widths_from_an_earlier_build_still_read() {
        let mut e = entry(None);
        e.notation = Some(Notation {
            chant: Some("aa".to_owned()),
            modern: None,
            widths: vec![60, 75, 90, 110, 135, 165, 200, 270],
            bars: false,
        });
        assert!(e.notation().is_ok());
    }

    #[test]
    fn bad_widths_are_a_problem() {
        let mut e = entry(None);
        for widths in [
            vec![120, 60],
            vec![60, 60],
            vec![10],
            vec![2000],
            (21..30).collect(),
        ] {
            e.notation = Some(Notation {
                chant: Some("aa".to_owned()),
                modern: None,
                widths: widths.clone(),
                bars: false,
            });
            assert!(e.notation().is_err(), "{widths:?}");
        }
        e.notation = Some(Notation {
            chant: Some("aa".to_owned()),
            modern: None,
            widths: NOTATION_WIDTHS.to_vec(),
            bars: false,
        });
        assert!(e.notation().is_ok());
    }

    #[test]
    fn versions_round_trip_and_a_bad_one_leaves_the_entry_readable() {
        let mut e = entry(None);
        e.versions = Some(vec![Version {
            name: "Skan".to_owned(),
            pages: vec![(3, 4)],
        }]);
        let json = serde_json::to_string(&e).expect("serialize");
        assert!(
            json.ends_with(r#""versions":[{"name":"Skan","pages":[[3,4]]}]}"#),
            "{json}"
        );
        let again: SidecarEntry = serde_json::from_str(&json).expect("reparse");
        assert_eq!(again, e);
        assert_eq!(again.versions().expect("valid").map(<[_]>::len), Some(1));
        for bad in [
            r#""Skan: 3-4""#,
            r#"[{"name":"","pages":[[1,2]]}]"#,
            "[]",
            r#"[{"name":"A"}]"#,
        ] {
            let json = serde_json::to_string(&entry(None))
                .expect("serialize")
                .replace(
                    r#""text":null"#,
                    &format!(r#""text":null,"versions":{bad}"#),
                );
            let e: SidecarEntry = serde_json::from_str(&json).expect(bad);
            assert!(e.versions().is_err(), "{bad}");
        }
    }

    #[test]
    fn a_malformed_notation_or_split_leaves_the_scores_readable() {
        let with = |field: &str| -> SidecarEntry {
            let json = serde_json::to_string(&entry(None))
                .expect("serialize")
                .replace(r#""text":null"#, &format!(r#""text":null,{field}"#));
            serde_json::from_str(&json).expect(field)
        };
        for bad in [r#""chant""#, "[1]", r#"{"chant":5}"#, "{}"] {
            let e = with(&format!(r#""notation":{bad}"#));
            assert!(e.notation().is_err(), "{bad}");
        }
        for bad in ["-1", "0", "2.5", "\"3\"", "99999999999"] {
            let e = with(&format!(r#""modern_from_page":{bad}"#));
            assert!(e.split().is_err(), "{bad}");
        }
        let e = with(r#""notation":{"modern":"aa","later":1},"modern_from_page":3"#);
        assert_eq!(e.split(), Ok(Some(3)));
        let notation = e.notation().expect("valid").expect("present");
        assert_eq!(
            (notation.chant.as_deref(), notation.modern.as_deref()),
            (None, Some("aa"))
        );
        let e = with(r#""notation":null,"modern_from_page":null"#);
        assert_eq!((e.notation(), e.split()), (Ok(None), Ok(None)));
    }
}
