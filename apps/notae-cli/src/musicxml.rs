//! MusicXML from anywhere: the score out of the file, if nothing in it looks like code.
//!
//! `musicxml2ly` copies some texts of a score into its LilyPond file unquoted, so a score can bring
//! Scheme code, and it gives some numbers to Python's `eval`. [`read`] therefore looks at the
//! score before the conversion and [`check_converted`] at the LilyPond file after it. Both let
//! through only what is known, from the source of `musicxml2ly` 2.26.0. Neither relies on the
//! other: that this file reads LilyPond exactly as LilyPond does cannot be proven.

use std::collections::HashMap;
use std::fs::File;
use std::io::Read;
use std::path::Path;

use sha2::{Digest, Sha256};
use zip::ZipArchive;

use crate::build::hex;
use crate::check::{MAX_METADATA, one_line};

/// The score in a MusicXML file, which is compressed if its extension is `.mxl`, if it passes
/// [`check_score`].
pub(crate) fn read(source: &Path) -> Result<String, String> {
    let file = File::open(source).map_err(|e| e.to_string())?;
    let compressed = source
        .extension()
        .is_some_and(|extension| extension.eq_ignore_ascii_case("mxl"));
    let score = if compressed {
        let mut archive =
            ZipArchive::new(file).map_err(|e| format!("not a compressed MusicXML file: {e}"))?;
        let container = unpack(&mut archive, "META-INF/container.xml")?;
        let name = first_rootfile(&container).ok_or("META-INF/container.xml names no score")?;
        unpack(&mut archive, &name)?
    } else {
        read_text(file)?
    };
    check_score(&score)?;
    Ok(score)
}

fn unpack(archive: &mut ZipArchive<File>, name: &str) -> Result<String, String> {
    // By the bytes of the name: not every program marks it as UTF-8.
    let index = (0..archive.len()).find(|&index| {
        archive
            .by_index_raw(index)
            .is_ok_and(|entry| entry.name_raw() == name.as_bytes())
    });
    let index = index.ok_or_else(|| format!("the archive has no {name:?}"))?;
    read_text(archive.by_index(index).map_err(|e| e.to_string())?)
}

/// Reads a text of at most [`MAX_METADATA`] bytes, whatever size its archive declares.
fn read_text(from: impl Read) -> Result<String, String> {
    let mut bytes = Vec::new();
    from.take(MAX_METADATA + 1)
        .read_to_end(&mut bytes)
        .map_err(|e| e.to_string())?;
    if bytes.len() as u64 > MAX_METADATA {
        return Err(format!("the score is over {} MB", MAX_METADATA >> 20));
    }
    String::from_utf8(bytes).map_err(|_| NOT_UTF8.to_owned())
}

const NOT_UTF8: &str = "the score is not in UTF-8";

/// The first file that `META-INF/container.xml` names.
fn first_rootfile(container: &str) -> Option<String> {
    let (_, rest) = container.split_once("full-path")?;
    let rest = rest.trim_start().strip_prefix('=')?.trim_start();
    let quote = rest.chars().next().filter(|c| matches!(c, '"' | '\''))?;
    let (name, _) = rest[1..].split_once(quote)?;
    Some(name.replace("&amp;", "&"))
}

/// Refuses a score that brings more than plain values to the places where `musicxml2ly` takes them
/// as they are: as Python code, or into its LilyPond file without quoting them. Texts that it
/// quotes, such as titles and lyrics, can hold anything.
fn check_score(score: &str) -> Result<(), String> {
    let start = score.trim_start_matches('\u{feff}');
    let declared = start.strip_prefix("<?xml").and_then(|s| s.split_once("?>"));
    let encoding = declared.and_then(|(declaration, _)| declaration.split_once("encoding"));
    let utf8 = encoding.is_none_or(|(_, rest)| {
        let value = rest.trim_start().strip_prefix('=').unwrap_or_default();
        let value = value.trim_start().to_ascii_lowercase();
        value.starts_with("\"utf-8\"") || value.starts_with("'utf-8'")
    });
    if !utf8 || score.contains('\0') {
        return Err(NOT_UTF8.to_owned());
    }
    let mut header = HashMap::new();
    let mut rest = score;
    while let Some(at) = rest.find('<') {
        rest = &rest[at..];
        if rest.starts_with("<score-timewise") {
            return Err("a score-timewise file: export it as score-partwise".to_owned());
        }
        let length = not_an_element(rest).or_else(|| element(rest, &mut header));
        rest = &rest[length.ok_or_else(|| refused(rest))?..];
    }
    Ok(())
}

/// The length of the end of an element, or of what can stand between elements.
fn not_an_element(text: &str) -> Option<usize> {
    if text.starts_with("<!DOCTYPE") {
        let mut quote = None;
        for (at, c) in text.char_indices() {
            match c {
                '"' | '\'' if quote.is_none() => quote = Some(c),
                _ if quote.is_some() => quote = quote.filter(|quote| *quote != c),
                '>' => return Some(at + 1),
                // Definitions of its own, such as entities.
                '[' => return None,
                _ => {}
            }
        }
        return None;
    }
    [
        ("</", ">"),
        ("<!--", "-->"),
        ("<![CDATA[", "]]>"),
        ("<?", "?>"),
    ]
    .into_iter()
    .find_map(|(start, end)| Some((start, text.strip_prefix(start)?.split_once(end)?, end)))
    .map(|(start, (inside, _), end)| start.len() + inside.len() + end.len())
}

/// The length of the start of an element, if its attributes and its text are safe. `header` has
/// the texts for the title page so far, and whether there is a `"` in them.
fn element(text: &str, header: &mut HashMap<(String, String), bool>) -> Option<usize> {
    const SPACE: [char; 4] = [' ', '\t', '\r', '\n'];
    let mut at = text.find(|c| SPACE.contains(&c) || matches!(c, '/' | '>'))?;
    let name = &text[1..at];
    if !name.starts_with(char::is_alphabetic) {
        return None;
    }
    let mut kind = String::new();
    let mut is_description = false;
    let content = loop {
        let rest = text[at..].trim_start_matches(SPACE);
        at = text.len() - rest.len();
        if rest.starts_with("/>") {
            break Some("");
        }
        if let Some(rest) = rest.strip_prefix('>') {
            at += 1;
            break rest
                .find('<')
                .filter(|end| rest[*end..].starts_with("</"))
                .map(|end| &rest[..end]);
        }
        let (attribute, rest) = rest.split_once('=')?;
        let rest = rest.trim_start_matches(SPACE);
        let quote = rest.chars().next().filter(|c| matches!(c, '"' | '\''))?;
        let (value, rest) = rest[1..].split_once(quote)?;
        at = text.len() - rest.len();
        let value = resolve(&value.replace(SPACE, " "))?;
        let attribute = attribute.trim_end_matches(SPACE);
        if !is_safe_attribute(attribute, &value) {
            return None;
        }
        match attribute {
            "type" => kind = value,
            "name" => is_description = value == "description",
            _ => {}
        }
    };
    // `None` for anything but text, where it must be safe.
    let content = || resolve(content?);
    let is_safe = match name {
        // Python code for `musicxml2ly`.
        _ if name.ends_with("alter") => is_number(content()?.trim()),
        "figure-number" | "staff" | "string" => {
            let number = content()?;
            number.trim().is_empty() || is_number(number.trim())
        }
        // Those it converts; LilyPond does not read any other, nor one with spaces around it.
        "mode" => matches!(
            content()?.as_str(),
            "" | "none"
                | "major"
                | "minor"
                | "ionian"
                | "dorian"
                | "phrygian"
                | "lydian"
                | "mixolydian"
                | "aeolian"
                | "locrian"
        ),
        "other-dynamics" | "pluck" => content()?
            .chars()
            .all(|c| c.is_alphanumeric() || " .,-'".contains(c)),
        // Not from MusicXML, but `musicxml2ly` takes it for its own.
        "lilypond-markup" => false,
        // It puts a backslash before each `"`, but not before a backslash. It writes no field with
        // another name, such as the path in Audiveris' `source-file`.
        "miscellaneous-field" if is_description => !content()?.contains('\\'),
        // It takes the `"` out of a text of more than one line, with those that close its strings,
        // and it joins the texts of elements with the same name and type.
        "work-title"
        | "work-number"
        | "movement-title"
        | "movement-number"
        | "rights"
        | "creator"
        | "software"
        | "encoding-date"
        | "encoder"
        | "encoding-description"
        | "source" => {
            let content = content()?;
            let quote = content.contains('"');
            if name != "creator" {
                kind.clear();
            }
            let before = header.insert((name.to_owned(), kind), quote);
            !(quote && content.contains(['\n', '\r'])) && before.is_none_or(|b| !b && !quote)
        }
        _ => true,
    };
    is_safe.then_some(at)
}

fn is_safe_attribute(name: &str, value: &str) -> bool {
    let colour = |digits: &str| {
        matches!(digits.len(), 6 | 8) && digits.chars().all(|c| c.is_ascii_hexdigit())
    };
    match name {
        // It would replace what `musicxml2ly` knows of the element, such as its text.
        _ if name.contains('_') => false,
        "tempo" => value.is_empty() || is_number(value),
        "line-end" => value.chars().all(char::is_alphabetic),
        // Never in the LilyPond file, and honest with brackets in them.
        "font-family" | "name" | "source" | "text" | "xlink:href" | "xlink:title" => true,
        _ => {
            value.strip_prefix('#').is_some_and(colour)
                || !value.contains(|c: char| c.is_control() || "\\\"(){}%$#".contains(c))
        }
    }
}

fn is_number(text: &str) -> bool {
    let digits = |c| matches!(c, '0'..='9' | '+' | '-' | '.');
    text.chars().all(digits) && text.parse::<f64>().is_ok()
}

/// A text with its references resolved, or `None` for one to an entity of the file's own.
fn resolve(text: &str) -> Option<String> {
    let mut parts = text.split('&');
    let mut resolved = parts.next()?.to_owned();
    for part in parts {
        let (name, rest) = part.split_once(';')?;
        resolved.push(match name {
            "amp" => '&',
            "apos" => '\'',
            "gt" => '>',
            "lt" => '<',
            "quot" => '"',
            _ => {
                let code = name.strip_prefix('#')?;
                let code = match code.strip_prefix('x') {
                    Some(hex) => u32::from_str_radix(hex, 16),
                    None => code.parse(),
                };
                char::from_u32(code.ok()?)?
            }
        });
        resolved.push_str(rest);
    }
    Some(resolved)
}

/// Refuses a LilyPond file from `musicxml2ly` with anything in it, outside strings and comments,
/// that could run code or read a file.
pub(crate) fn check_converted(lilypond: &str) -> Result<(), String> {
    // Where LilyPond ends a comment at it, its reader of `#{` does not.
    if let Some(at) = lilypond.find('\r') {
        return Err(refused(&lilypond[at..]));
    }
    let mut rest = after_version(lilypond);
    let mut before = '\n';
    let mut in_script = false;
    let mut defined = Vec::new();
    while let Some(first) = rest.chars().next() {
        let length = match first {
            '"' => string(rest),
            // Inside a word of lyrics or markup it starts no comment.
            '%' if before.is_ascii_whitespace() && !rest.starts_with("%{") => {
                Some(rest.find('\n').unwrap_or(rest.len()))
            }
            '%' | '$' => None,
            // One is not inside another.
            '#' if !in_script && rest.starts_with(MARKUP_SCRIPT) => {
                in_script = true;
                Some(MARKUP_SCRIPT.len())
            }
            '#' if in_script && rest.starts_with(MARKUP_SCRIPT_END) => {
                in_script = false;
                Some(MARKUP_SCRIPT_END.len())
            }
            '#' => {
                defined.extend(defined_dynamic(lilypond, lilypond.len() - rest.len()));
                expression(&rest[1..], 0).map(|length| 1 + length)
            }
            // Where a dynamic stands, it can be one that the file defines.
            '\\' if matches!(before, '-' | '^' | '_') => command(rest, &defined),
            '\\' => command(rest, &[]),
            _ => Some(first.len_utf8()),
        };
        let Some(length) = length else {
            return Err(refused(rest));
        };
        before = rest[..length].chars().next_back().unwrap_or(first);
        rest = &rest[length..];
    }
    Ok(())
}

/// The text after the version, if it starts as `musicxml2ly` starts a file. After `\version`
/// LilyPond reads strings and comments in another way, so nothing else with it is known.
fn after_version(lilypond: &str) -> &str {
    lilypond
        .strip_prefix("\\version \"")
        .and_then(|rest| rest.split_once("\"\n"))
        .filter(|(version, _)| version.chars().all(|c| matches!(c, '0'..='9' | '.')))
        .map_or(lilypond, |(_, rest)| rest)
}

/// The name in `dolce = #(make-dynamic-script "dolce")`, with the `#` at `at`.
fn defined_dynamic(lilypond: &str, at: usize) -> Option<&str> {
    let start = lilypond[..at].rfind('\n').map_or(0, |end| end + 1);
    let line = lilypond[start..].lines().next()?;
    let (name, _) = line.split_once(" = ")?;
    let known = name.chars().all(char::is_alphabetic)
        && !NOT_DYNAMICS.contains(&name)
        && line == format!("{name} = #(make-dynamic-script \"{name}\")");
    known.then_some(name)
}

fn refused(rest: &str) -> String {
    let start: String = rest.chars().take(60).collect();
    format!(
        "has something Notae does not draw safely: {}",
        one_line(&start)
    )
}

// The functions below take text that starts with a construct and return its length in bytes, or
// `None` if it is not one that `musicxml2ly` writes.

/// A string, in LilyPond as in Scheme: a backslash takes the next character with it.
fn string(text: &str) -> Option<usize> {
    let mut chars = text.char_indices().skip(1);
    while let Some((at, c)) = chars.next() {
        match c {
            '"' => return Some(at + 1),
            '\\' => {
                chars.next();
            }
            _ => {}
        }
    }
    None
}

/// A command, such as `\clef`, one of these `dynamics`, or a symbol, such as `\(`.
fn command(text: &str, dynamics: &[&str]) -> Option<usize> {
    let name = &text[1..];
    if name.starts_with('"') {
        let length = string(name)?;
        return is_dynamic(&name[1..length - 1]).then_some(1 + length);
    }
    let first = name.chars().next()?;
    if matches!(
        first,
        '\\' | '(' | ')' | '<' | '>' | '[' | ']' | '!' | '=' | '0'..='9'
    ) {
        return Some(2);
    }
    let letter = |c: char| c.is_ascii_alphabetic() || !c.is_ascii();
    let mut length = 0;
    for (at, c) in name.char_indices() {
        if letter(c) {
            length = at + c.len_utf8();
        } else if !matches!(c, '-' | '_') || at > length || at == 0 {
            break;
        }
    }
    let name = &name[..length];
    let known = COMMANDS.split_whitespace().any(|known| known == name)
        // Its own variables for voices, lyrics and accordion registers.
        || name.starts_with("Part")
        || name.starts_with("accReg")
        || is_dynamic(name)
        || dynamics.contains(&name);
    known.then_some(1 + length)
}

/// Whether `musicxml2ly` may have defined this name for a dynamic, or LilyPond has: `\sfpp`, or
/// `\"p dolce"`. No command of LilyPond has a space in its name.
fn is_dynamic(name: &str) -> bool {
    name.contains(' ') || !name.is_empty() && name.chars().all(|c| "fmpnrsz".contains(c))
}

/// Nested this deep, an expression is not from `musicxml2ly`.
const MAX_DEPTH: usize = 10;

/// A Scheme expression that is evaluated.
fn expression(text: &str, depth: usize) -> Option<usize> {
    if depth > MAX_DEPTH {
        return None;
    }
    match text.chars().next()? {
        '"' => string(text),
        '\'' | '`' => data(&text[1..], depth + 1).map(|length| 1 + length),
        '(' => call(text, depth).or_else(|| definition(text)),
        _ => {
            let token = token(text);
            (is_constant(token) || NAMES.contains(&token)).then_some(token.len())
        }
    }
}

/// A call of a known function.
fn call(text: &str, depth: usize) -> Option<usize> {
    let name = token(&text[1..]);
    if !FUNCTIONS.contains(&name) {
        return None;
    }
    list(text, 1 + name.len(), |item| expression(item, depth + 1))
}

/// Quoted data, where only what follows a `,` is evaluated.
fn data(text: &str, depth: usize) -> Option<usize> {
    if depth > MAX_DEPTH {
        return None;
    }
    match text.chars().next()? {
        '"' => string(text),
        '(' => list(text, 1, |item| data(item, depth + 1)),
        ',' => expression(&text[1..], depth + 1).map(|length| 1 + length),
        _ => {
            let token = token(text);
            let symbol = !token.is_empty()
                && token
                    .chars()
                    .all(|c| c.is_ascii_alphanumeric() || matches!(c, '-' | '.' | ':'));
            (symbol || is_constant(token)).then_some(token.len())
        }
    }
}

/// The items from `at` to the closing bracket.
fn list(text: &str, mut at: usize, item: impl Fn(&str) -> Option<usize>) -> Option<usize> {
    loop {
        let rest = text[at..].trim_ascii_start();
        at = text.len() - rest.len();
        if rest.starts_with(')') {
            return Some(at + 1);
        }
        at += item(rest)?;
    }
}

/// The text up to where Scheme ends a number or a name.
fn token(text: &str) -> &str {
    let end = text.find(|c: char| c.is_ascii_whitespace() || matches!(c, '(' | ')' | '"' | ';'));
    &text[..end.unwrap_or(text.len())]
}

/// A number, a hexadecimal one (`#x200A`), or `#t` or `#f`.
fn is_constant(token: &str) -> bool {
    let number = token.strip_prefix(['-', '+']).unwrap_or(token);
    let digits = |text: &str| text.starts_with(|c: char| c.is_ascii_digit());
    matches!(token, "#t" | "#f")
        || token
            .strip_prefix("#x")
            .is_some_and(|hex| !hex.is_empty() && hex.chars().all(|c| c.is_ascii_hexdigit()))
        || digits(number) && number.chars().all(|c| matches!(c, '0'..='9' | '.' | '/'))
}

/// One of the fixed definitions in [`DEFINITIONS`].
fn definition(text: &str) -> Option<usize> {
    let mut open = 0_usize;
    let mut at = 0;
    while let Some(c) = text[at..].chars().next() {
        at += match c {
            '"' => string(&text[at..])?,
            ';' => text[at..].find('\n')?,
            _ => c.len_utf8(),
        };
        match c {
            '(' => open += 1,
            ')' => open = open.checked_sub(1)?,
            _ => {}
        }
        if open == 0 {
            let digest = hex(&Sha256::digest(&text[..at]));
            return DEFINITIONS.contains(&digest.as_str()).then_some(at);
        }
    }
    None
}

/// A dynamic with words around it. What follows is LilyPond again, up to [`MARKUP_SCRIPT_END`].
const MARKUP_SCRIPT: &str = "#(make-dynamic-script #{";
const MARKUP_SCRIPT_END: &str = "#})";

/// Names that LilyPond takes for its own commands even where the file defines them, and that read
/// a file or run code, or change how the text after them is read.
const NOT_DYNAMICS: [&str; 8] = [
    "epsfile",
    "image",
    "include",
    "maininput",
    "postscript",
    "sourcefileline",
    "sourcefilename",
    "version",
];

/// The functions that `musicxml2ly` calls. They only make a value from their arguments.
const FUNCTIONS: [&str; 10] = [
    "cons",
    "ly:make-duration",
    "ly:make-pitch",
    "make-dynamic-script",
    "make-edge-height",
    "tuplet-number::append-note-wrapper",
    "tuplet-number::fraction-with-notes",
    "tuplet-number::non-default-fraction-with-notes",
    "tuplet-number::non-default-tuplet-denominator-text",
    "tuplet-number::non-default-tuplet-fraction-text",
];

/// The Scheme names that `musicxml2ly` uses as values.
const NAMES: [&str; 20] = [
    "CENTER",
    "DOUBLE-FLAT",
    "DOUBLE-SHARP",
    "DOWN",
    "FLAT",
    "LEFT",
    "NATURAL",
    "RIGHT",
    "SEMI-FLAT",
    "SEMI-SHARP",
    "SHARP",
    "THREE-Q-FLAT",
    "THREE-Q-SHARP",
    "UP",
    "X",
    "Y",
    "ly:chord-bracket::print",
    "make-bracketed",
    "tuplet-number::calc-denominator-text",
    "tuplet-number::calc-fraction-text",
];

/// The LilyPond commands that `musicxml2ly` writes with the options Notae gives it, outside
/// [`DEFINITIONS`]. None reads a file, runs code or names an output file.
const COMMANDS: &str = r"
    pointAndClickOff header layout context score new with set unset override once omit undo
    tweak offset etc consists change Score PianoStaff Staff Voice
    markup mark textMark textEndMark stanza lyricmode lyricsto chordmode drummode figuremode notemode
    abs-fontsize bold box center-column char circle coda column combine concat dynamic ellipse
    eyeglasses finger fontsize fret-diagram harp-pedal huge italic large larger line musicglyph
    normal-text normalsize null number overtie parenthesize raise rhythm segno small smaller
    square teeny tiny translate underline with-color with-true-dimension
    relative transpose transposition time numericTimeSignature defaultTimeSignature key clef
    tempo partial bar barNumberCheck skip rest tuplet grace slashedGrace afterGrace after
    shiftDurations repeat alternative volta unfoldRepeats ottava staffLines
    major minor ionian dorian phrygian lydian mixolydian aeolian locrian
    oneVoice voiceOne voiceTwo voiceThree voiceFour crossStaff
    mergeDifferentlyDottedOn mergeDifferentlyHeadedOn
    slurDashed slurDotted slurSolid repeatTie laissezVibrer breve longa
    startTextSpan stopTextSpan startTrillSpan stopTrillSpan sustainOn sustainOff
    arpeggio arpeggioNormal arpeggioArrowDown arpeggioArrowUp arpeggioBracket
    arpeggioX arpeggioArrowDownX arpeggioArrowUpX arpeggioBracketX
    arpeggioXX arpeggioArrowDownXX arpeggioArrowUpXX arpeggioBracketXX
    glissando bendAfter breathe caesura flageolet harmonic harmonicParen harmonicSmall
    fermata shortfermata veryshortfermata henzelongfermata verylongfermata henzeshortfermata
    longfermata
    downbow upbow open thumb snappizzicato espressivo bachschleifer
    trill prall mordent turn reverseturn haydnturn
    ltoe lheel ltoeheel lheeltoe rtoe rheel rtoeheel rheeltoe
    D U RH Cresc Decresc accTrill accs-ornament ornament trillTweak bracketAcc cancelAfterKey
    cancelBeforeBarline forBarLine hideNote substFinger rightHandFinger
";

/// The SHA-256 of each Scheme definition that `musicxml2ly` 2.26.0 can put at the start of a file,
/// from its `musicxml2ly_definitions.py`.
const DEFINITIONS: [&str; 19] = [
    "edd429b1d2c44586c5ef8bdbee9f4e14727e5a2948fa7fcadfec4403a0a5e39f", // accidental-marks
    "fc4c08b33ab5baea4374f8f5b163b3e580128e958fd01aab00ca318a46779337", // accidental-marks
    "9415a1789dc30ffde65cde30690cdf5b2738b40c935c846cb0d1dd18ac9fa16c", // accidental-marks
    "a0e2d15883c777e349e06c13faeba3a6e263b5df710bb7df9155b555f5a0bc08", // accidental-marks
    "c9364e1fd368c14e9916dd8900857421424d5d18a1e5ee4e800d468c320cc0b4", // accidental-marks
    "db5336fa44382e0e90adfe846bdee5f2097aa189fa11e28c90fba1c69dc843eb", // accidental-marks
    "bbd9e4ed7509c0bd5db9c0cccd5da693ee6eed285aa0a55c1b8e49d6369abf6e", // cancel-after-key
    "09e0878cab1415a1bd0535b14b806279bc9fb93c7ff8d77f9d4ede9a9896d59f", // cancel-before-barline
    "1b84ce2adbbab7919ca91c6f49d3e3780f68a1231195c6b4248ae81e37a1d479", // crescendo
    "324edbcfbf755832e76e68ea712bf503190ba504c8318d838dd0b1871d4964b2", // decrescendo
    "7d589a1c21838de1d086d99ee555c4b7db8054b296218a7a20a1e308d889262b", // fingering-substitution
    "3bbe0101683fa64d9f5de932be6ab5fa6b44f879f70776e58e494f7cde7926e1", // harmonic
    "d4e4dbbc387dc6bf068186f1cca920d927cd6096bd92cc9f7c37ab2112fd55b4", // insert-before
    "2319601f678df2115faa9caa0222f0a6a02e27d0bf8e0cfd1ecb158452c51f3d", // make-bracketed
    "3293516d601a30b444a29effb63b3b79483a0ea089e3f44f419e62a501361404", // make-edge-height
    "9b55b9f4b3734eb35cd4b4b5010fcdbfbfb4ca2f438d297c762f435d1927c317", // make-edge-height
    "5762b48419622ed09d1bd98a729b3c8d3e6b7ce3fde751c0a42211925b4298a6", // make-edge-height
    "d631470d5119021183e5ecc5ec90866a5c54a06bb3e8d399945ef73af6cf3b52", // square
    "f4030c7755b01db1c16bf7d0f10c6ad9e676af5191b5cac5665d49b7da2a474c", // staff-lines
];

#[cfg(test)]
mod tests {
    use super::*;
    use crate::notation::{Engraver, Programs};
    use crate::pages::{PageCounter, Pdfinfo};
    use std::io::Write;

    const REFUSED: &str = "has something Notae does not draw safely: ";

    #[test]
    fn what_musicxml2ly_writes_is_accepted() {
        for text in [
            "",
            "\\version \"2.26.0\"\n% a comment with #(code) and \"a quote\n\\pointAndClickOff\n",
            "title = \"C# $5 #(exit) \\\" \\\\\"\n",
            "tagline = ##f x = ##t \\char ##x200A",
            "\\fontsize #-2.5 \"a\" \\time #'((3 2) . 8)",
            "\\tweak style #'dashed-line \\tweak direction #DOWN",
            "\\tweak color \"#ff0000\" c'4\\(\\<\\! d\\)\\1",
            "#`((0 . ,SHARP) ((4 . 1) . ,FLAT))",
            "#`( ,(ly:make-pitch 0 4 0) ,(ly:make-pitch -1 1 0) )",
            "#'((details . (1 3 5)) (clef-color . \"#00ff00\"))",
            "#(tuplet-number::append-note-wrapper\n  tuplet-number::calc-denominator-text\n  (ly:make-duration 3 0 1/2))",
            "#(make-edge-height 'up 'none) \\translate #(cons -0.5 0)",
            "sfpp = #(make-dynamic-script \"sfpp\")\nc4-\\sfpp\\mf",
            "\"p dolce\" =\n#(make-dynamic-script #{\n  \\markup { \\dynamic \"p\" \"#})\" \"dolce\" }\n#})\nc-\\\"p dolce\"",
            "\\version \"2.26.1\"\nc",
            "dolce = #(make-dynamic-script \"dolce\")\nc4-\\dolce d^\\dolce",
            "Cresc = #(make-music 'CrescendoEvent 'span-direction START\n                                     'span-type 'text)\n",
            "\\stanza \"1.\" \\PartPOneVoiceOneLyricsOne",
            "\\PartPOneVoiceOne \\accRegHMM \\arpeggioXX \\with-color \"#123456\"",
        ] {
            assert_eq!(check_converted(text), Ok(()), "{text}");
        }
    }

    #[test]
    fn what_could_run_is_refused() {
        for (before, bad) in [
            ("a = ", "#(system \"ls\")"),
            ("a = ", "# (system \"ls\")"),
            ("a = ", "$(system \"ls\")"),
            ("a = ", "#@(list)"),
            ("a = ", "#{ c #}"),
            ("a = ", "#system"),
            ("a = ", "#1+"),
            ("a = ", "#;x"),
            ("a = ", "#UP'x"),
            (
                "\"x\" = ",
                "#(make-dynamic-script \"\"(mkdir (quote x))\"\")",
            ),
            ("", "#(cons 1 (system \"ls\"))"),
            ("", "#(cons system 1)"),
            ("", "#(cons 1"),
            ("", "#`(1 ,(system \"ls\"))"),
            ("", "#`(1 ,@(list))"),
            ("", "#'(1 #{ c #})"),
            ("", "#'(1 #.(exit))"),
            ("", "#(define (f) 1)"),
            ("", "#\"not closed"),
            ("", "\"not closed"),
            ("a = #(make-dynamic-script #{ c ", "#} (exit))"),
            (
                "a = #(make-dynamic-script #{ c ",
                "#(make-dynamic-script #{ c #}) #})",
            ),
            ("", "#})"),
            (
                "\"x\" = ",
                "#(make-dynamic-script \"\"(make-dynamic-script #{ 1 ) #}) (mkdir (quote x))\"\")",
            ),
            ("", "#(cons 1 (make-dynamic-script #{ 1 ) #}) (exit))"),
            // After it, LilyPond reads strings and comments in another way.
            ("la ", "\\version %#(mkdir (quote x))\n"),
            ("la_", "\\version \"2.26.0\\\" #(mkdir (quote x)) \""),
            ("\\version \"2.26.0\"\n", "\\version \"2.26.0\"\n"),
            ("", "\\version \"2.26.0\" #(exit)"),
            ("", "\\version \"2\\\" #(exit) \"\n"),
            // A name is known only once it is defined, and only where a dynamic stands.
            ("c4-", "\\dolce\ndolce = #(make-dynamic-script \"dolce\")"),
            ("dolce = #(make-dynamic-script \"dolce\")\n", "\\dolce"),
            ("dolce = #(make-dynamic-script \"forte\")\nc4-", "\\dolce"),
            ("x dolce = #(make-dynamic-script \"dolce\")\nc4-", "\\dolce"),
            (
                "include = #(make-dynamic-script \"include\")\nc4-",
                "\\include \"x\"",
            ),
            (
                "version = #(make-dynamic-script \"version\")\nc4-",
                "\\version \"x\"",
            ),
            (
                "epsfile = #(make-dynamic-script \"epsfile\")\n\\markup -",
                "\\epsfile #X #1 \"x\"",
            ),
            // Strings and comments end where LilyPond ends them.
            ("\"a\\\\\" ", "#(exit)"),
            ("% comment\n", "#(exit)"),
            ("% comment", "\r#(exit)"),
            ("la", "%#(exit)"),
            ("", "%{ #(exit) %}"),
            ("", "\\include \"/etc/passwd\""),
            ("", "\\\"include\" \"/etc/passwd\""),
            ("\\markup ", "\\verbatim-file \"/etc/passwd\""),
            ("\\markup ", "\\\"verbatim-file\" \"/etc/passwd\""),
            ("\\markup ", "\\epsfile #X #1 \"x\""),
            ("\\markup ", "\\image #X #1 \"x\""),
            ("\\markup ", "\\on-the-fly \\exit \"x\""),
            ("", "\\system"),
            ("", "\\applyContext"),
            ("", "\\bookOutputName \"../x\""),
            ("", "\\paper { }"),
            ("", "\\midi { }"),
            ("", "\\maininput"),
            ("", "\\%"),
            ("", "\\"),
        ] {
            let error = check_converted(&format!("{before}{bad}")).expect_err(bad);
            let start: String = bad.chars().take(60).collect();
            assert_eq!(error, format!("{REFUSED}{}", one_line(&start)));
        }
        let deep = format!("#'{}", "(".repeat(1_000_000));
        assert!(check_converted(&deep).is_err());
    }

    #[test]
    fn the_message_shows_60_characters() {
        let text = format!("#(ą {}", "x".repeat(100));
        let error = check_converted(&text).expect_err("refused");
        assert_eq!(error, format!("{REFUSED}#(ą {}", "x".repeat(56)));
    }

    #[test]
    fn only_numbers_reach_python() {
        for score in [
            "<?xml version=\"1.0\" encoding='utf-8' standalone=\"no\"?><alter>-1</alter>",
            "\u{feff}<?xml version=\"1.0\"?><a/>",
            "<root-alter print-object=\"no\">\n 0.5 </root-alter><degree-alter>+1</degree-alter>",
            "<degree-type>alter</degree-type><words alter=\"x\">alter &gt; x</words>",
        ] {
            assert_eq!(check_score(score), Ok(()), "{score}");
        }
        for score in [
            "<root-alter>exit()</root-alter>",
            "<root-alter/>",
            "<root-alter></root-alter>",
            "<root-alter\n>exit()</root-alter>",
            "<root-alter>&#101;xit()</root-alter>",
            "<root-alter>1<!-- --> + exit()</root-alter>",
            "<root-alter><![CDATA[exit()]]></root-alter>",
            "<root-alter _data=\"exit()\">1</root-alter>",
            "<root-alter x=\">1\" y=\"</\">exit()</root-alter>",
            "<root-alter x=\">1</root-alter>\">exit()</root-alter>",
            "<root-alter x='\"' y=\">1</root-alter>\">exit()</root-alter>",
            "<!DOCTYPE a [<!ENTITY e '<root-alter>exit()</root-alter>'>]><a>&e;</a>",
        ] {
            let error = check_score(score).expect_err(score);
            assert!(error.starts_with(REFUSED), "{score}: {error}");
        }
        for score in [
            "<?xml version=\"1.0\" encoding=\"cp037\"?><a/>",
            "<?xml version=\"utf-8\" encoding=\"cp037\"?><a/>",
            "<\0a\0/\0>\0",
        ] {
            assert_eq!(check_score(score), Err(NOT_UTF8.to_owned()), "{score}");
        }
        let error = check_score("<score-timewise version=\"4.0\"/>").expect_err("timewise");
        assert!(error.contains("score-timewise"), "{error}");
    }

    #[test]
    fn what_musicxml2ly_copies_as_it_is_holds_no_code() {
        for score in [
            "<!DOCTYPE a PUBLIC \"-//Recordare//DTD MusicXML 4.0 Partwise//EN\" \"http://x/a.dtd\"><a/>",
            "<a><!-- <sound tempo=\"(\"/> --><![CDATA[<b c=\"(\">]]><?x y=\"(\"?></a>",
            "<sound tempo=\"120.5\"/><sound tempo = '96' /><sound dynamics=\"80\" tempo=\"\"/>",
            // It passes here, but `musicxml2ly` writes broken LilyPond for anything but letters, and
            // `check_converted` refuses that: such a score is not drawn.
            "<other-dynamics>più dolce, mf-p. 2 l&apos;istesso</other-dynamics><other-dynamics/>",
            "<words color=\"#FF0000\" font-family=\"Edwin (Roman)\" default-y=\"-40.5\">(a) {b} \"c\\ #$%</words>",
            "<credit-words color='#80FF0000'\n  xml:lang=\"pl\">x</credit-words>",
            "<kind text=\"7(#9)\">dominant</kind><lyric name=\"verse (1)\"/>",
            "<opus xlink:href=\"a%20(b).musicxml\" xlink:title=\"a (b)\"/><image source=\"a (1).png\"/>",
            "<work-title>Pieśń \"Nad\" (op. 5) \\ #1</work-title><rights>(c) 100%\nA {B}</rights>",
            "<creator type=\"composer\">J. \"A\" B</creator><creator type=\"lyricist\">C</creator>",
            "<miscellaneous-field name=\"description\">a \"b\" (c)\nd</miscellaneous-field>",
            "<miscellaneous-field name=\"source-file\">D:\\scans\\a.pdf</miscellaneous-field>",
            "<miscellaneous-field name=\"Description\">\\</miscellaneous-field>",
            "<miscellaneous-field>\\</miscellaneous-field>",
            "<mode>none</mode><mode>locrian</mode><mode/>",
            "<mode>minor</mode><string>2</string><staff> 1 </staff><figure-number>6</figure-number>",
            "<figure-number/><mode></mode><pluck>p</pluck><bracket line-end=\"up\"/>",
        ] {
            assert_eq!(check_score(score), Ok(()), "{score}");
        }
        for score in [
            "<other-dynamics>(exit)</other-dynamics>",
            "<other-dynamics>a&#x23;b</other-dynamics>",
            "<other-dynamics>a\nb</other-dynamics>",
            "<other-dynamics>a<b>(exit)</b></other-dynamics>",
            "<other-dynamics _data=\"exit\">a</other-dynamics>",
            "<sound tempo=\"120 }\"/>",
            "<sound tempo='1&#10;2'/>",
            "<words id=\"a&#10;b\">x</words>",
            "<words id=\"a&quot;b\">x</words>",
            "<words id='a\"b'>x</words>",
            "<words id=\"a&#40;b\">x</words>",
            "<words id=\"a&#x5C;b\">x</words>",
            "<words id=\"a}b\">x</words>",
            "<words id=\"a%b\">x</words>",
            "<words id=\"a$b\">x</words>",
            "<words color=\"#FF\">x</words>",
            "<words color=\"#FF0000 #f\">x</words>",
            "<words x=\">\" id=\"(\">x</words>",
            "<words id=\"&other;\">x</words>",
            "<words id=\"a",
            "<bracket line-end=\"up;\"/>",
            "<mode>major \\x</mode>",
            "<mode>include</mode>",
            "<mode>paper</mode>",
            "<mode>version</mode>",
            "<mode>Major</mode>",
            "<mode> major </mode>",
            "<string>1 c</string>",
            "<staff>1\"</staff>",
            "<figure-number>6 #f</figure-number>",
            "<pluck>p\" #f</pluck>",
            "<lilypond-markup>x</lilypond-markup>",
            "<miscellaneous-field name=\"description\">a\\\" #f</miscellaneous-field>",
            "<miscellaneous-field name='descri&#112;tion'>a\\</miscellaneous-field>",
            "<miscellaneous-field name=\"source-file\">\\</miscellaneous-field>\
             <miscellaneous-field id=\"a\" name=\"description\" >a\\</miscellaneous-field>",
            "<work-title>a\"\n#f</work-title>",
            "<work-title>a&quot;&#10;#f</work-title>",
            "<rights>a\"</rights><rights>#f</rights>",
            "<creator type=\"composer\">#f</creator><creator type='composer'>a\"</creator>",
            // A score needs no definitions of its own.
            "<!DOCTYPE a [<!ATTLIST root-alter _data CDATA 'exit()'>]><a/>",
            "<!--> <![CDATA[ --><string>1 c</string><!-- ]]> -->",
            "<?> <![CDATA[ ?><string>1 c</string><!-- ]]> -->",
            "<!DOCTYPE a SYSTEM \"x><!--\" [<!ATTLIST b c CDATA 'd'>]><a/><!-- -->",
        ] {
            let error = check_score(score).expect_err(score);
            assert!(error.starts_with(REFUSED), "{score}: {error}");
        }
    }

    /// Reads an archive with these files.
    fn read_mxl(files: &[(&str, &[u8])]) -> Result<String, String> {
        let dir = tempfile::tempdir().expect("tmp");
        let path = dir.path().join("a.MXL");
        let mut zip = zip::ZipWriter::new(File::create(&path).expect("create"));
        for (name, content) in files {
            zip.start_file(*name, zip::write::SimpleFileOptions::default())
                .expect("entry");
            zip.write_all(content).expect("write");
        }
        zip.finish().expect("zip");
        read(&path)
    }

    #[test]
    fn the_first_rootfile_is_the_score() {
        let container: &[u8] = b"<container><rootfiles><rootfile full-path = 'Kain &amp; \
            Abel.xml'/><rootfile full-path=\"other.pdf\"/></rootfiles></container>";
        let container = ("META-INF/container.xml", container);
        let score: (&str, &[u8]) = ("Kain & Abel.xml", b"<a/>");
        assert_eq!(read_mxl(&[score, container]), Ok("<a/>".to_owned()));
        let error = read_mxl(&[container]).expect_err("no score");
        assert_eq!(error, "the archive has no \"Kain & Abel.xml\"");
        let error = read_mxl(&[score]).expect_err("no container");
        assert_eq!(error, "the archive has no \"META-INF/container.xml\"");
        let error = read_mxl(&[("META-INF/container.xml", b"<container/>")]).expect_err("no name");
        assert_eq!(error, "META-INF/container.xml names no score");
    }

    #[test]
    fn a_score_that_unpacks_to_more_than_the_limit_is_refused() {
        let container: (&str, &[u8]) = ("META-INF/container.xml", b"full-path=\"a.xml\"");
        let much = vec![b' '; MAX_METADATA as usize + 1];
        let over = Err("the score is over 64 MB".to_owned());
        assert_eq!(read_mxl(&[container, ("a.xml", &much)]), over);
        let dir = tempfile::tempdir().expect("tmp");
        let path = dir.path().join("a.musicxml");
        std::fs::write(&path, &much).expect("write");
        assert_eq!(read(&path), over);
    }

    /// A score of one bar, with `before` before its note and `inside` in the notations of it.
    fn bar(title: &str, before: &str, inside: &str) -> String {
        format!(
            "<?xml version=\"1.0\" encoding=\"UTF-8\"?><score-partwise version=\"4.0\">\
             <work><work-title>{title}</work-title></work><part-list><score-part id=\"P1\">\
             <part-name>S</part-name></score-part></part-list><part id=\"P1\"><measure number=\"1\">\
             <attributes><divisions>1</divisions></attributes>{before}<note><pitch><step>G</step>\
             <octave>4</octave></pitch><duration>4</duration><voice>1</voice><type>whole</type>\
             <notations>{inside}</notations></note></measure></part></score-partwise>"
        )
    }

    /// The score with a `miscellaneous-field` of this name.
    fn with_field(score: &str, name: &str, text: &str) -> String {
        let field = format!(
            "<identification><miscellaneous><miscellaneous-field name=\"{name}\">{text}\
             </miscellaneous-field></miscellaneous></identification><part-list>"
        );
        score.replace("<part-list>", &field)
    }

    fn dynamics(text: &str) -> String {
        format!(
            "<direction><direction-type><dynamics><other-dynamics>{text}</other-dynamics>\
             </dynamics></direction-type></direction>"
        )
    }

    /// Needs LilyPond: `cargo test -p notae-cli -- --ignored`.
    #[test]
    #[ignore = "runs musicxml2ly and LilyPond"]
    fn code_in_real_musicxml_does_not_run() {
        let dir = tempfile::tempdir().expect("tmp");
        let hit = dir.path().join("hit");
        let scheme = format!("(mkdir (symbol->string (quote {})))", hit.display());
        let python = format!("__import__('os').mkdir('{}')", hit.display());
        let chord = |alter: &str| {
            format!(
                "<harmony><root><root-step>C</root-step>{alter}</root><kind>major</kind></harmony>"
            )
        };
        // So long that the line is wrapped and the rest leaves the comment.
        let tempo = |rest: &str| format!("<sound tempo=\"{}&#10;{rest}\"/>", "1".repeat(50));
        let before = |text: String| bar("T", &text, "");
        let payloads = [
            ("dynamics", before(dynamics(&scheme))),
            (
                "dynamics in dynamics",
                before(dynamics(&format!(
                    "(make-dynamic-script #{{ 1 ) #}}) {scheme}"
                ))),
            ),
            (
                "alter",
                before(chord(&format!("<root-alter>{python}</root-alter>"))),
            ),
            (
                "alter attribute",
                before(chord(&format!(
                    "<root-alter _data=\"{python}\">1</root-alter>"
                ))),
            ),
            ("closes a string", bar(&format!("a\"\n #{scheme}"), "", "")),
            ("leaves a comment", before(tempo(&format!("#{scheme}")))),
            (
                "a comment after version",
                before(tempo(&format!(
                    "\\score {{ \\new Lyrics \\lyricmode {{ la \\version %#{scheme}&#10; }} }}"
                ))),
            ),
            (
                "a string after version",
                before(tempo(&format!(
                    "\\score {{ \\new Lyrics \\lyricmode {{ la_\\version &quot;2.26.0\\&quot; \
                     #{scheme} &quot; }} }}"
                ))),
            ),
            (
                "mode",
                before(format!(
                    "<attributes><key><fifths>0</fifths><mode>major #{scheme}</mode></key>\
                     </attributes>"
                )),
            ),
            (
                "description",
                with_field(
                    &bar("T", "", ""),
                    "description",
                    &format!("a\\\" #{scheme}"),
                ),
            ),
            (
                "part name",
                before(format!(
                    "<print><part-name-display><lilypond-markup>\"S\" #{scheme}\
                     </lilypond-markup></part-name-display></print>"
                )),
            ),
        ];
        let source = dir.path().join("a.musicxml");
        let converted = dir.path().join("a.ly");
        for (name, score) in payloads {
            std::fs::write(&source, &score).expect("write");
            let run = |program: &str, args: &[&str]| {
                std::process::Command::new(program)
                    .args(args)
                    .current_dir(dir.path())
                    .output()
                    .expect("runs");
            };
            // Without Notae's checks it does run.
            run("musicxml2ly", &["--npl", "-o", "a.ly", "a.musicxml"]);
            let python = hit.exists();
            if !python {
                run("lilypond", &["-s", "-o", "a", "a.ly"]);
            }
            assert!(hit.exists(), "{name}: the payload does nothing");
            std::fs::remove_dir(&hit).expect("remove");

            // Each check stops it without the other. Python code runs before the second.
            let error = check_score(&score).expect_err(name);
            assert!(error.starts_with(REFUSED), "{name}: {error}");
            if !python {
                let text = std::fs::read_to_string(&converted).expect("read");
                let error = check_converted(&text).expect_err(name);
                assert!(error.starts_with(REFUSED), "{name}: {error}");
            }

            let out = dir.path().join("out.pdf");
            let error = Programs.musicxml(&source, 120, &out).expect_err(name);
            assert!(error.starts_with(REFUSED), "{name}: {error}");
            assert!(!hit.exists(), "{name}: it ran");
            assert!(!out.exists(), "{name}");
        }
    }

    /// Needs LilyPond and poppler: `cargo test -p notae-cli -- --ignored`.
    #[test]
    #[ignore = "runs musicxml2ly and LilyPond"]
    fn what_musicxml2ly_defines_itself_still_draws() {
        let dir = tempfile::tempdir().expect("tmp");
        let words = |kind: &str, text: &str| {
            format!("<direction><direction-type>{kind}{text}</direction-type></direction>")
        };
        let before = [
            words("<rehearsal enclosure=\"square\">", "A</rehearsal>"),
            words(
                "<words>",
                "più </words></direction-type><direction-type><dynamics><f/></dynamics>",
            ),
            dynamics("sfpp"),
            dynamics("dolce"),
            words("<words>", "#(exit) 100% \\include \"x\" $5</words>"),
            words("<bracket type=\"start\" line-end=\"up\" number=\"1\"/>", ""),
        ]
        .concat();
        let inside = "<ornaments><trill-mark/><accidental-mark>flat</accidental-mark></ornaments>\
            <technical><fingering>1</fingering><fingering substitution=\"yes\">2</fingering></technical>\
            <technical><harmonic/></technical><articulations><accent/></articulations><fermata/>";
        let source = dir.path().join("a.musicxml");
        let score = bar("C# %{ \\\\", &before, inside);
        // As Audiveris writes it on Windows.
        let score = with_field(&score, "source-file", "D:\\scans\\a.pdf");
        std::fs::write(&source, score).expect("write");
        let out = dir.path().join("out.pdf");
        Programs.musicxml(&source, 120, &out).expect("draws");
        assert_eq!(Pdfinfo.pages(&out), Ok(2));
    }
}
