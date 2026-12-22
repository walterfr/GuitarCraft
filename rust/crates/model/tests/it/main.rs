use std::path::Path;

mod theory;

use guitarcraft_model::{BarDirection, MasterBar, Score, dump_score};

/// The dumps come from the Kotlin app: reading one into the model and dumping it again must lose and change nothing.
#[test]
fn model_holds_everything_in_the_kotlin_dumps() {
    let dir = Path::new(env!("CARGO_MANIFEST_DIR")).join("../../../fixtures/dumps");
    let mut checked = 0;
    for entry in std::fs::read_dir(&dir).unwrap() {
        let path = entry.unwrap().path();
        if path.extension().is_none_or(|e| e != "json") {
            continue;
        }
        let expected = std::fs::read_to_string(&path).unwrap();
        let score: Score = serde_json::from_str(&expected).unwrap_or_else(|e| panic!("{}: {e}", path.display()));
        // Not assert_eq!: a failure would print both dumps.
        assert!(dump_score(&score).unwrap() == expected, "{} differs", path.display());
        checked += 1;
    }
    assert!(checked > 0, "no dumps in {}", dir.display());
}

/// Same score and expected text as `ScoreDumpTest.dumpIsCanonical` in the Kotlin app.
#[test]
fn dump_is_canonical() {
    let score = Score {
        title: "a\"\\\n\u{1}é".into(),
        master_bars: vec![MasterBar { directions: [BarDirection::Segno, BarDirection::Coda].into(), width_scale: 1.5, ..MasterBar::default() }],
        ..Score::default()
    };
    let expected = concat!(
        r#"{"album":"","artist":"","copyright":"","instructions":"","masterBars":["#,
        "\n",
        r#"{"alternateEndingMask":0,"barline":"NORMAL","directions":["CODA","SEGNO"],"index":0,"isAnacrusis":false,"isDoubleBar":false,"isFreeTime":false,"isRepeatStart":false,"keySignature":0,"marker":null,"repeatCount":0,"timeSignature":{"denominator":4,"numerator":4},"tripletFeel":"NONE","widthScale":1.5000}],"midiChannels":[],"music":"","notices":[],"subtitle":"","tabAuthor":"","tempo":120,"tempoName":"","title":"a\"\\\u000a\u0001é","tracks":[],"words":""}"#,
        "\n",
    );
    assert_eq!(dump_score(&score).unwrap(), expected);
}

#[test]
fn lyrics_split_like_the_kotlin_app() {
    use guitarcraft_model::lyric_syllables;
    assert_eq!(lyric_syllables("Green-sleeves was\tall my joy "), ["Green-", "sleeves", "was", "all", "my", "joy"]);
    // As in the beats of a Guitar Pro 6 file: a run of line breaks is one separator, every blank is one.
    assert_eq!(lyric_syllables("a  b\r\n\r\nc-   d \n\n"), ["a", "", "b", "c-", "", "", "d"]);
    assert_eq!(lyric_syllables("a \nb"), ["a", "", "b"]);
    assert_eq!(lyric_syllables(" \n "), [""; 0]);
    assert_eq!(lyric_syllables("a--b -"), ["a-", "-", "b", "-"]);
    // A no-break space keeps two words on one beat.
    assert_eq!(lyric_syllables("  my\u{a0}joy"), ["", "", "my\u{a0}joy"]);
    for text in [" a-  b", "a-b", "x-y  z", "-  -a"] {
        assert_eq!(guitarcraft_model::lyric_text(&lyric_syllables(text)), text);
    }
}

#[test]
fn text_trims_like_the_kotlin_app() {
    use guitarcraft_model::trim_text;
    assert_eq!(trim_text("\u{1F} x\u{A0}\u{3000}"), "x");
    assert_eq!(trim_text("\u{85}x"), "\u{85}x");
}
