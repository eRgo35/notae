//! The `.ntz` package format: the library layout and per-score page sets.

use std::collections::BTreeMap;

use serde::{Deserialize, Serialize};
use thiserror::Error;

/// Smallest accepted scrollbar step.
const MIN_STEP: u32 = 1;
/// Largest accepted scrollbar step.
const MAX_STEP: u32 = 100;

/// Why a layout or a page set is not valid.
#[derive(Debug, Clone, PartialEq, Eq, Error)]
pub enum PackageError {
    /// The text or value breaks the format; the message says how.
    #[error("{0}")]
    Invalid(String),
}

/// 1-based inclusive page ranges, as `(from, to)` pairs.
pub type PageRanges = Vec<(u32, u32)>;

/// The pages of one score shown in each notation view.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct PageSets {
    /// Pages of the chant view.
    pub chant: PageRanges,
    /// Pages of the modern view.
    pub modern: PageRanges,
}

/// The most pages one page set or version may show, repeats counted: the viewers expand them.
pub const MAX_SET_PAGES: u64 = 10_000;

/// The most versions one score may have.
pub const MAX_VERSIONS: usize = 100;

/// The most page ranges all versions of one score may have together.
pub const MAX_VERSION_RANGES: usize = 10_000;

/// A named version of a score: the pages it shows, in order.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct Version {
    /// The name shown in the viewer's Version group.
    pub name: String,
    /// 1-based inclusive page ranges.
    pub pages: PageRanges,
}

/// A named run of catalogue numbers.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct Section {
    /// First catalogue number in the section.
    pub from: u32,
    /// Last catalogue number in the section.
    pub to: u32,
    /// Heading shown for the section.
    pub name: String,
    /// The heading in English, when the app shows English; `name` otherwise.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub name_en: Option<String>,
}

/// Library name, scrollbar step and sections, from `notae.json`.
#[derive(Debug, Clone, Default, PartialEq, Eq, Serialize, Deserialize)]
pub struct Layout {
    /// Library name.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub name: Option<String>,
    /// Which release of the library this is, `YYYYMMDDnn`: the day it was built and which of that
    /// day's releases. Only in `library.json`: `notae build` counts it.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub release: Option<u32>,
    /// Catalogue numbers one scrollbar step covers, 1 to 100.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub scrollbar_step: Option<u32>,
    /// Sections in order, without overlap.
    #[serde(default)]
    pub sections: Vec<Section>,
    /// English names of score tags, by the tag as written in the index; a tag without one shows
    /// as written.
    #[serde(default, skip_serializing_if = "BTreeMap::is_empty")]
    pub tags_en: BTreeMap<String, String>,
}

impl Layout {
    /// Checks the step and that sections are named, ordered, non-overlapping and `from <= to`.
    pub fn validate(&self) -> Result<(), PackageError> {
        if let Some(step) = self.scrollbar_step
            && !(MIN_STEP..=MAX_STEP).contains(&step)
        {
            return Err(invalid(format!(
                "scrollbar_step {step} is outside {MIN_STEP} to {MAX_STEP}"
            )));
        }
        let mut previous_to: Option<u32> = None;
        for section in &self.sections {
            if section.name.trim().is_empty() {
                return Err(invalid(format!(
                    "the section from {} to {} has no name",
                    section.from, section.to
                )));
            }
            if section
                .name_en
                .as_ref()
                .is_some_and(|n| n.trim().is_empty())
            {
                return Err(invalid(format!(
                    "the section \"{}\" has an empty name_en",
                    section.name
                )));
            }
            if section.from > section.to {
                return Err(invalid(format!(
                    "section \"{}\" runs from {} to {}",
                    section.name, section.from, section.to
                )));
            }
            if previous_to.is_some_and(|to| section.from <= to) {
                return Err(invalid(format!(
                    "section \"{}\" overlaps or precedes the one before it",
                    section.name
                )));
            }
            previous_to = Some(section.to);
        }
        Ok(())
    }

    /// Index of the section holding `number`, if any.
    pub fn section_of(&self, number: u32) -> Option<usize> {
        self.sections
            .iter()
            .position(|s| (s.from..=s.to).contains(&number))
    }
}

fn invalid(message: String) -> PackageError {
    PackageError::Invalid(message)
}

/// Parses page ranges written as `1-2,5`.
pub fn parse_page_ranges(text: &str) -> Result<PageRanges, PackageError> {
    let page = |part: &str| {
        part.trim()
            .parse::<u32>()
            .map_err(|_| invalid(format!("\"{}\" is not a page number", part.trim())))
    };
    let ranges = text
        .split(',')
        .map(|item| match item.split_once('-') {
            Some((from, to)) => Ok((page(from)?, page(to)?)),
            None => page(item).map(|n| (n, n)),
        })
        .collect::<Result<PageRanges, _>>()?;
    validate_page_ranges(&ranges, None)?;
    Ok(ranges)
}

/// Checks there is a range and every range is 1-based, ordered and, when `page_count` is known,
/// inside it.
pub fn validate_page_ranges(
    ranges: &[(u32, u32)],
    page_count: Option<u32>,
) -> Result<(), PackageError> {
    if ranges.is_empty() {
        return Err(invalid("not a list of page pairs".to_owned()));
    }
    for &(from, to) in ranges {
        if from == 0 || from > to {
            return Err(invalid(format!(
                "pages {from}-{to} are not a 1-based range"
            )));
        }
        if page_count.is_some_and(|count| to > count) {
            return Err(invalid(format!("page {to} is past the end of the PDF")));
        }
    }
    Ok(())
}

/// Parses versions written as `Name: 1-2,5; Name: 3-4`. A `;` at the end is allowed.
pub fn parse_versions(text: &str) -> Result<Vec<Version>, PackageError> {
    if text
        .split(';')
        .filter(|item| !item.trim().is_empty())
        .count()
        > MAX_VERSIONS
    {
        return Err(invalid(format!("over {MAX_VERSIONS} versions")));
    }
    if text.matches(',').count() >= MAX_VERSION_RANGES {
        return Err(invalid(format!(
            "over {MAX_VERSION_RANGES} page ranges in all versions"
        )));
    }
    let versions = text
        .split(';')
        .map(str::trim)
        .filter(|item| !item.is_empty())
        .map(|item| {
            let (name, pages) = item
                .split_once(':')
                .ok_or_else(|| invalid(format!("\"{item}\" has no \"Name: pages\"")))?;
            let pages = parse_page_ranges(pages)
                .map_err(|e| invalid(format!("version \"{}\": {e}", name.trim())))?;
            Ok(Version {
                name: name.trim().to_owned(),
                pages,
            })
        })
        .collect::<Result<Vec<_>, PackageError>>()?;
    validate_versions(&versions, None)?;
    Ok(versions)
}

/// Versions as the JSON of `library.json`'s `versions`, for storing them as text.
pub fn versions_to_json(versions: &[Version]) -> String {
    serde_json::to_string(versions).unwrap_or_default()
}

/// Versions read back from [`versions_to_json`], and checked with [`validate_versions`].
pub fn versions_from_json(text: &str) -> Result<Vec<Version>, PackageError> {
    let versions: Vec<Version> =
        serde_json::from_str(text).map_err(|e| invalid(format!("versions: {e}")))?;
    validate_versions(&versions, None)?;
    Ok(versions)
}

/// Checks there is a version but at most [`MAX_VERSIONS`], with at most [`MAX_VERSION_RANGES`]
/// ranges in all, each has a name no other has, and its pages are valid ranges
/// ([`validate_page_ranges`]); when `page_count` is known, also that each shows at most
/// [`MAX_SET_PAGES`] pages.
pub fn validate_versions(
    versions: &[Version],
    page_count: Option<u32>,
) -> Result<(), PackageError> {
    if versions.is_empty() {
        return Err(invalid("no versions".to_owned()));
    }
    if versions.len() > MAX_VERSIONS {
        return Err(invalid(format!("over {MAX_VERSIONS} versions")));
    }
    let ranges: usize = versions.iter().map(|v| v.pages.len()).sum();
    if ranges > MAX_VERSION_RANGES {
        return Err(invalid(format!(
            "over {MAX_VERSION_RANGES} page ranges in all versions"
        )));
    }
    let mut names = std::collections::HashSet::with_capacity(versions.len());
    for (at, version) in versions.iter().enumerate() {
        if version.name.trim().is_empty() {
            return Err(invalid(format!("version {} has no name", at + 1)));
        }
        if !names.insert(version.name.as_str()) {
            return Err(invalid(format!(
                "version \"{}\" is named twice",
                version.name
            )));
        }
        validate_page_ranges(&version.pages, page_count)
            .map_err(|e| invalid(format!("version \"{}\": {e}", version.name)))?;
        if page_count.is_some() && page_total(&version.pages) > MAX_SET_PAGES {
            return Err(invalid(format!(
                "version \"{}\": over {MAX_SET_PAGES} pages, repeats counted",
                version.name
            )));
        }
    }
    Ok(())
}

/// How many pages the ranges show, repeats counted.
pub fn page_total(ranges: &[(u32, u32)]) -> u64 {
    ranges
        .iter()
        .map(|&(from, to)| u64::from(to.saturating_sub(from)) + 1)
        .sum()
}

#[cfg(test)]
mod tests {
    use super::*;

    fn version(name: &str, pages: &[(u32, u32)]) -> Version {
        Version {
            name: name.to_owned(),
            pages: pages.to_vec(),
        }
    }

    #[test]
    fn versions_parse() {
        assert_eq!(
            parse_versions("Chorał: 1-2; Współczesny: 3-5"),
            Ok(vec![
                version("Chorał", &[(1, 2)]),
                version("Współczesny", &[(3, 5)])
            ])
        );
        assert_eq!(
            parse_versions(" Cyfrowa : 1-2,5 ;Skan:3-4; "),
            Ok(vec![
                version("Cyfrowa", &[(1, 2), (5, 5)]),
                version("Skan", &[(3, 4)])
            ])
        );
        assert_eq!(
            parse_versions("Jedna: 1"),
            Ok(vec![version("Jedna", &[(1, 1)])])
        );
        for bad in [
            "",
            ";",
            "1-2",
            ": 1-2",
            "A: 1; A: 2",
            "A: 2-1",
            "A: x",
            "A:",
        ] {
            assert!(parse_versions(bad).is_err(), "{bad:?}");
        }
    }

    #[test]
    fn versions_round_trip_as_json() {
        let versions = vec![
            version("Chorał; 1: \"a\"", &[(1, 2), (5, 5)]),
            version("B", &[(3, 4)]),
        ];
        let text = versions_to_json(&versions);
        assert_eq!(versions_from_json(&text), Ok(versions));
        assert!(versions_from_json("[]").is_err());
        assert!(versions_from_json("nope").is_err());
    }

    #[test]
    fn versions_and_their_ranges_are_capped() {
        let names = |n: usize| {
            (0..n)
                .map(|i| format!("V{i}: 1"))
                .collect::<Vec<_>>()
                .join(";")
        };
        assert!(parse_versions(&names(MAX_VERSIONS)).is_ok());
        let error = parse_versions(&names(MAX_VERSIONS + 1)).expect_err("too many");
        assert_eq!(error.to_string(), "over 100 versions");
        let many: Vec<Version> = (0..=MAX_VERSIONS)
            .map(|i| version(&format!("V{i}"), &[(1, 1)]))
            .collect();
        assert!(validate_versions(&many, None).is_err());
        let ranges = |n: usize| format!("A: {}", vec!["1"; n].join(","));
        assert!(parse_versions(&ranges(MAX_VERSION_RANGES)).is_ok());
        let error = parse_versions(&ranges(MAX_VERSION_RANGES + 1)).expect_err("too many");
        assert_eq!(error.to_string(), "over 10000 page ranges in all versions");
        let split = [
            version("A", &vec![(1, 1); MAX_VERSION_RANGES / 2]),
            version("B", &vec![(1, 1); MAX_VERSION_RANGES / 2 + 1]),
        ];
        assert!(validate_versions(&split, None).is_err());
    }

    #[test]
    fn versions_are_checked_against_the_page_count_and_the_limit() {
        let both = [version("A", &[(1, 2)]), version("B", &[(3, 5)])];
        assert!(validate_versions(&both, Some(5)).is_ok());
        let error = validate_versions(&both, Some(4)).expect_err("past the end");
        assert_eq!(
            error.to_string(),
            "version \"B\": page 5 is past the end of the PDF"
        );
        let many = [version("A", &[(1, 5000), (1, 5001)])];
        assert!(validate_versions(&many, Some(5001)).is_err());
        assert!(validate_versions(&many, None).is_ok());
        assert!(validate_versions(&[version("A", &[(1, 5000), (1, 5000)])], Some(5000)).is_ok());
        assert!(validate_versions(&[version(" ", &[(1, 1)])], None).is_err());
    }

    fn layout(step: Option<u32>, sections: &[(u32, u32)]) -> Layout {
        Layout {
            name: None,
            release: None,
            scrollbar_step: step,
            sections: sections
                .iter()
                .map(|&(from, to)| Section {
                    from,
                    to,
                    name: "s".to_owned(),
                    name_en: None,
                })
                .collect(),
            tags_en: BTreeMap::new(),
        }
    }

    #[test]
    fn page_ranges_parse() {
        assert_eq!(parse_page_ranges("1-2,5"), Ok(vec![(1, 2), (5, 5)]));
        assert_eq!(parse_page_ranges(" 1 - 2 , 5 "), Ok(vec![(1, 2), (5, 5)]));
        for bad in ["", "0", "3-1", "a", "1-"] {
            assert!(parse_page_ranges(bad).is_err(), "{bad:?}");
        }
    }

    #[test]
    fn page_ranges_are_checked_against_the_page_count() {
        assert!(validate_page_ranges(&[(1, 2), (5, 5)], Some(5)).is_ok());
        assert!(validate_page_ranges(&[(1, 6)], Some(5)).is_err());
        assert!(validate_page_ranges(&[(1, 600)], None).is_ok());
        assert!(validate_page_ranges(&[(0, 1)], None).is_err());
        assert!(validate_page_ranges(&[(3, 1)], None).is_err());
    }

    #[test]
    fn layout_rejects_overlap_disorder_and_bad_step() {
        assert!(layout(Some(10), &[(1, 9), (10, 19)]).validate().is_ok());
        assert!(layout(None, &[]).validate().is_ok());
        assert!(layout(Some(0), &[]).validate().is_err());
        assert!(layout(Some(101), &[]).validate().is_err());
        assert!(layout(None, &[(1, 10), (10, 20)]).validate().is_err());
        assert!(layout(None, &[(20, 30), (1, 10)]).validate().is_err());
        assert!(layout(None, &[(5, 4)]).validate().is_err());
    }

    #[test]
    fn layout_rejects_blank_section_names() {
        for blank in ["", " \t\u{a0}"] {
            let mut l = layout(None, &[(1, 9), (10, 19)]);
            l.sections[1].name = blank.to_owned();
            assert_eq!(
                l.validate(),
                Err(invalid("the section from 10 to 19 has no name".to_owned())),
                "{blank:?}"
            );
        }
    }

    #[test]
    fn layout_rejects_blank_english_section_names() {
        let mut l = layout(None, &[(1, 9)]);
        l.sections[0].name_en = Some("Advent".to_owned());
        assert!(l.validate().is_ok());
        for blank in ["", " \t\u{a0}"] {
            l.sections[0].name_en = Some(blank.to_owned());
            assert!(l.validate().is_err(), "{blank:?}");
        }
    }

    #[test]
    fn english_names_are_optional_when_parsing() {
        let old: Layout =
            serde_json::from_str(r#"{"sections":[{"from":1,"to":9,"name":"Adwent"}]}"#).unwrap();
        assert_eq!(old.sections[0].name_en, None);
        assert!(old.tags_en.is_empty());
        let new: Layout = serde_json::from_str(
            r#"{"sections":[{"from":1,"to":9,"name":"Adwent","name_en":"Advent"}],"tags_en":{"Z katalogu":"From the catalogue"}}"#,
        )
        .unwrap();
        assert_eq!(new.sections[0].name_en.as_deref(), Some("Advent"));
        assert_eq!(new.tags_en["Z katalogu"], "From the catalogue");
        let text = serde_json::to_string(&old).unwrap();
        assert!(
            !text.contains("name_en") && !text.contains("tags_en"),
            "{text}"
        );
    }

    #[test]
    fn section_of_finds_bounds() {
        let l = layout(None, &[(300, 399), (400, 499)]);
        assert_eq!(l.section_of(299), None);
        assert_eq!(l.section_of(300), Some(0));
        assert_eq!(l.section_of(399), Some(0));
        assert_eq!(l.section_of(400), Some(1));
        assert_eq!(l.section_of(499), Some(1));
        assert_eq!(l.section_of(500), None);
    }
}
