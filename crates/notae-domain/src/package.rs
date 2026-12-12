//! The `.ntz` package format: the library layout and per-score page sets.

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

/// A named run of catalogue numbers.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct Section {
    /// First catalogue number in the section.
    pub from: u32,
    /// Last catalogue number in the section.
    pub to: u32,
    /// Heading shown for the section.
    pub name: String,
}

/// Library name, scrollbar step and sections, from `notae.json`.
#[derive(Debug, Clone, Default, PartialEq, Eq, Serialize, Deserialize)]
pub struct Layout {
    /// Library name.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub name: Option<String>,
    /// Catalogue numbers one scrollbar step covers, 1 to 100.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub scrollbar_step: Option<u32>,
    /// Sections in order, without overlap.
    #[serde(default)]
    pub sections: Vec<Section>,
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

#[cfg(test)]
mod tests {
    use super::*;

    fn layout(step: Option<u32>, sections: &[(u32, u32)]) -> Layout {
        Layout {
            name: None,
            scrollbar_step: step,
            sections: sections
                .iter()
                .map(|&(from, to)| Section {
                    from,
                    to,
                    name: "s".to_owned(),
                })
                .collect(),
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
