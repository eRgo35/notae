//! Bar maps: where each bar of a modern drawing is, line by line, so that a note made on a bar
//! stays on it at every width.

use serde::{Deserialize, Serialize};

/// One bar on one line of a drawing: its number, counted from 1 through the whole drawing, and
/// where it runs across the line's page, as fractions of the page's width.
#[derive(Debug, Clone, Copy, PartialEq, Serialize, Deserialize)]
pub struct BarSpan {
    /// The bar's number: the first bar of the drawing is 1. A bar that a line break cuts in two
    /// has the same number on both lines.
    pub bar: u32,
    /// Where it starts, from 0 (the page's left edge) to 1 (its right edge).
    pub from: f32,
    /// Where it ends, from `from` to 1.
    pub to: f32,
}

/// The bars of a drawing at one width: for each line, which is a page of its PDF, the bars on it
/// from left to right. A line of words has none.
#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
pub struct BarMap {
    /// The lines in the order of the PDF's pages.
    pub lines: Vec<Vec<BarSpan>>,
}

impl BarMap {
    /// Parses a bar map file; `None` for text that is not one. A bar numbered 0, or with ends
    /// outside the page or the wrong way round, is left out.
    #[must_use]
    pub fn from_json(text: &str) -> Option<Self> {
        let mut map: Self = serde_json::from_str(text).ok()?;
        for line in &mut map.lines {
            line.retain(|span| {
                span.bar > 0
                    && (0.0..=1.0).contains(&span.from)
                    && (span.from..=1.0).contains(&span.to)
            });
        }
        Some(map)
    }

    /// The file's text.
    #[must_use]
    pub fn to_json(&self) -> String {
        serde_json::to_string(self).unwrap_or_default()
    }

    /// The bar at `x` (a fraction of the page's width) on `line`, counted from 0: the one it falls
    /// in, else the nearest on that line; `None` on a line without bars.
    #[must_use]
    pub fn bar_at(&self, line: usize, x: f32) -> Option<u32> {
        let spans = self.lines.get(line)?;
        let distance = |span: &BarSpan| {
            if x < span.from {
                span.from - x
            } else if x > span.to {
                x - span.to
            } else {
                0.0
            }
        };
        spans
            .iter()
            .min_by(|a, b| distance(a).total_cmp(&distance(b)))
            .map(|span| span.bar)
    }

    /// Where `bar` is: the first line it is on, counted from 0, and its span there.
    #[must_use]
    pub fn place(&self, bar: u32) -> Option<(usize, BarSpan)> {
        self.lines.iter().enumerate().find_map(|(line, spans)| {
            spans
                .iter()
                .find(|span| span.bar == bar)
                .map(|span| (line, *span))
        })
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn span(bar: u32, from: f32, to: f32) -> BarSpan {
        BarSpan { bar, from, to }
    }

    fn map() -> BarMap {
        BarMap {
            lines: vec![
                Vec::new(),
                vec![span(1, 0.0, 0.4), span(2, 0.4, 1.0)],
                vec![span(2, 0.0, 0.3), span(3, 0.3, 0.9)],
            ],
        }
    }

    #[test]
    fn a_bar_map_round_trips_through_its_json() {
        let json = map().to_json();
        assert_eq!(
            json,
            r#"{"lines":[[],[{"bar":1,"from":0.0,"to":0.4},{"bar":2,"from":0.4,"to":1.0}],[{"bar":2,"from":0.0,"to":0.3},{"bar":3,"from":0.3,"to":0.9}]]}"#
        );
        assert_eq!(BarMap::from_json(&json), Some(map()));
    }

    #[test]
    fn bad_spans_are_left_out_and_bad_files_are_none() {
        let json = r#"{"lines":[[{"bar":0,"from":0,"to":0.5},{"bar":1,"from":0.6,"to":0.5},{"bar":2,"from":0.5,"to":1.5},{"bar":3,"from":0.1,"to":0.2}]]}"#;
        assert_eq!(
            BarMap::from_json(json),
            Some(BarMap {
                lines: vec![vec![span(3, 0.1, 0.2)]]
            })
        );
        assert_eq!(BarMap::from_json("[]"), None);
        assert_eq!(BarMap::from_json("not json"), None);
    }

    #[test]
    fn a_tap_finds_the_bar_under_it_or_the_nearest() {
        let map = map();
        assert_eq!(map.bar_at(1, 0.1), Some(1));
        assert_eq!(map.bar_at(1, 0.4), Some(1));
        assert_eq!(map.bar_at(1, 0.7), Some(2));
        assert_eq!(map.bar_at(2, 0.95), Some(3));
        assert_eq!(map.bar_at(0, 0.5), None);
        assert_eq!(map.bar_at(9, 0.5), None);
    }

    #[test]
    fn a_bar_is_placed_on_the_first_line_it_is_on() {
        let map = map();
        assert_eq!(map.place(2), Some((1, span(2, 0.4, 1.0))));
        assert_eq!(map.place(3), Some((2, span(3, 0.3, 0.9))));
        assert_eq!(map.place(4), None);
    }
}
