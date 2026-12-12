//! MusicXML from anywhere: the score out of the file, and nothing in it that could run as code.
//!
//! `musicxml2ly` copies some texts of a score into its LilyPond file unquoted, so a score can bring
//! Scheme code, and it gives some numbers to Python's `eval`. [`read`] therefore looks at the
//! score before the conversion and [`check_converted`] at the LilyPond file after it. Both let
//! through only what is known, from the source of `musicxml2ly` 2.26.0.

use std::fs::File;
use std::io::Read;
use std::path::Path;

use sha2::{Digest, Sha256};
use zip::ZipArchive;

use crate::build::hex;
use crate::check::{MAX_METADATA, one_line};

/// The score in a MusicXML file, which is compressed if its extension is `.mxl`, once it is known
/// that `musicxml2ly` runs nothing in it.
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

/// Refuses a score with something other than a number where `musicxml2ly` runs the text as Python:
/// in `<alter>`, `<root-alter>` and the like. This reads the XML as text, so it also refuses what
/// could make the text differ from what the parser of `musicxml2ly` sees: another encoding and
/// entities of its own.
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
    // Each tag starts a piece, with the text after it.
    let mut pieces = score.split('<').skip(1).peekable();
    while let Some(piece) = pieces.next() {
        if piece.starts_with("score-timewise") {
            return Err("a score-timewise file: export it as score-partwise".to_owned());
        }
        let name_end = piece.find([' ', '\t', '\r', '\n', '>', '/']);
        let name = &piece[..name_end.unwrap_or(piece.len())];
        let safe = if name.ends_with("alter") {
            let (tag, text) = piece.split_once('>').unwrap_or((piece, ""));
            let text = text.trim();
            // No `'` and a whole number of `"` pairs: the tag does end at that `>`. An attribute
            // with a `_` could replace the text in `musicxml2ly`.
            !tag.contains(['\'', '_'])
                && tag.matches('"').count() % 2 == 0
                && !text.is_empty()
                && text
                    .chars()
                    .all(|c| matches!(c, '0'..='9' | '+' | '-' | '.'))
                && pieces.peek().is_some_and(|next| next.starts_with('/'))
        } else {
            !name.starts_with("!ENTITY")
        };
        if !safe {
            return Err(refused(&format!("<{piece}")));
        }
    }
    Ok(())
}

/// Refuses a LilyPond file from `musicxml2ly` with anything in it, outside strings and comments,
/// that could run code or read a file.
pub(crate) fn check_converted(lilypond: &str) -> Result<(), String> {
    // Where LilyPond ends a comment at it, its reader of `#{` does not.
    if let Some(at) = lilypond.find('\r') {
        return Err(refused(&lilypond[at..]));
    }
    let mut rest = lilypond;
    let mut before = '\n';
    while let Some(first) = rest.chars().next() {
        let length = match first {
            '"' => string(rest),
            // Inside a word of lyrics or markup it starts no comment.
            '%' if before.is_ascii_whitespace() && !rest.starts_with("%{") => {
                Some(rest.find('\n').unwrap_or(rest.len()))
            }
            '%' | '$' => None,
            '#' if rest.starts_with(MARKUP_SCRIPT_END) => Some(MARKUP_SCRIPT_END.len()),
            '#' => expression(&rest[1..], 0).map(|length| 1 + length),
            '\\' => command(rest),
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

/// A command, such as `\clef`, or a symbol, such as `\(`.
fn command(text: &str) -> Option<usize> {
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
        || is_dynamic(name);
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
        '(' if text.starts_with(MARKUP_SCRIPT) => Some(MARKUP_SCRIPT.len()),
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
const MARKUP_SCRIPT: &str = "(make-dynamic-script #{";
const MARKUP_SCRIPT_END: &str = "#})";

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
    version pointAndClickOff header layout context score new with set unset override once omit undo
    tweak offset etc consists change Score PianoStaff Staff Voice
    markup mark textMark textEndMark lyricmode lyricsto chordmode drummode figuremode notemode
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
            "Cresc = #(make-music 'CrescendoEvent 'span-direction START\n                                     'span-type 'text)\n",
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
}
