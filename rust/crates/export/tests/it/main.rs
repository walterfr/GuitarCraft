use std::path::{Path, PathBuf};

use guitarcraft_export::{write_ascii, write_pdf, write_png, write_png_scaled, write_svg};
use guitarcraft_formats::load;
use guitarcraft_model::{Bar, Beat, LyricLine, MasterBar, Note, Score, Track, Voice};
use guitarcraft_render::{Op, PageSize, render};
use guitarcraft_testkit::{fixtures, gpx_fixtures};
use sha2::{Digest, Sha256};

fn repo(path: &str) -> PathBuf {
    Path::new(env!("CARGO_MANIFEST_DIR")).join("../../..").join(path)
}

fn sha256(bytes: &[u8]) -> String {
    Sha256::digest(bytes).iter().map(|b| format!("{b:02x}")).collect()
}

/// Every track on A4 with notation, and the first one on Letter as tablature only; on a mismatch the file is left in
/// `target/export-mismatch/` to compare with the Kotlin app's.
fn inputs() -> Vec<(String, Vec<u8>)> {
    let mut inputs: Vec<(String, Vec<u8>)> = fixtures().into_iter().chain(gpx_fixtures()).map(|f| (f.name.to_owned(), f.bytes)).collect();
    for entry in std::fs::read_dir(repo("fixtures/formats")).unwrap() {
        let path = entry.unwrap().path();
        inputs.push((path.file_name().unwrap().to_string_lossy().into_owned(), std::fs::read(&path).unwrap()));
    }
    inputs.sort();
    inputs
}

fn check(ext: &str, write: fn(&guitarcraft_render::Document) -> Vec<u8>) {
    let inputs = inputs();
    let mut actual = String::new();
    let mut files = Vec::new();
    for (name, bytes) in &inputs {
        let score = load(bytes).unwrap();
        let mut add = |file: String, data: Vec<u8>| {
            actual.push_str(&format!("{}  {file}\n", sha256(&data)));
            files.push((file, data));
        };
        for t in 0..score.tracks.len() {
            add(format!("{name}.t{t}.{ext}"), write(&render(&score, t, true, PageSize::A4)));
        }
        add(format!("{name}.tab.{ext}"), write(&render(&score, 0, false, PageSize::Letter)));
    }
    let expected = std::fs::read_to_string(repo(&format!("fixtures/dumps/{}_SHA256SUMS.txt", ext.to_uppercase()))).unwrap();
    let wrong: Vec<&str> = actual.lines().zip(expected.lines()).filter(|(a, e)| a != e).map(|(a, _)| &a[66..]).collect();
    if !wrong.is_empty() {
        let dir = Path::new(env!("CARGO_MANIFEST_DIR")).join("../../target/export-mismatch");
        std::fs::create_dir_all(&dir).unwrap();
        for (file, data) in files.iter().filter(|(f, _)| wrong.contains(&f.as_str())) {
            std::fs::write(dir.join(file), data).unwrap();
        }
        panic!("{} of {} {ext} files differ from the Kotlin app: {wrong:?}", wrong.len(), files.len());
    }
    assert_eq!(actual.lines().count(), expected.lines().count());
}

fn sums(inputs: &[(String, Vec<u8>)]) -> String {
    let mut out = String::new();
    for (name, bytes) in inputs {
        let score = load(bytes).unwrap();
        for t in 0..score.tracks.len() {
            out.push_str(&format!("{}  {name}.t{t}.txt\n", sha256(write_ascii(&score, t, 4).as_bytes())));
        }
        out.push_str(&format!("{}  {name}.bar.txt\n", sha256(write_ascii(&score, 0, 1).as_bytes())));
    }
    out
}

/// Every track 4 bars a line, and the first one a bar a line.
#[test]
fn text_tablature_matches_the_kotlin_app_byte_for_byte() {
    let inputs = inputs();
    let expected = std::fs::read_to_string(repo("fixtures/dumps/TXT_SHA256SUMS.txt")).unwrap();
    let actual = sums(&inputs);
    let wrong: Vec<&str> = actual.lines().zip(expected.lines()).filter(|(a, e)| a != e).map(|(a, _)| &a[66..]).collect();
    if let Some(first) = wrong.first() {
        let stem = first.trim_end_matches(".txt");
        let (name, track, bars) = match stem.strip_suffix(".bar") {
            Some(name) => (name, 0, 1),
            None => stem.rsplit_once(".t").map(|(name, t)| (name, t.parse().unwrap(), 4)).unwrap(),
        };
        let (_, bytes) = inputs.iter().find(|(n, _)| n == name).unwrap();
        panic!("{} text files differ from the Kotlin app: {wrong:?}\nfirst one:\n{}", wrong.len(), write_ascii(&load(bytes).unwrap(), track, bars));
    }
    assert_eq!(actual.lines().count(), expected.lines().count());
}

#[test]
fn svg_pages_match_the_kotlin_app_byte_for_byte() {
    check("svg", |doc| write_svg(doc).into_bytes());
}

#[test]
fn pdf_pages_match_the_kotlin_app_byte_for_byte() {
    check("pdf", write_pdf);
}

#[test]
fn png_renders_valid_stacked_pages_with_non_blank_ink() {
    let (_, bytes) = inputs().into_iter().find(|(n, _)| n == "gp5_v510_band.gp5").unwrap();
    let score = load(&bytes).unwrap();
    let doc_single = guitarcraft_render::Document { page_size: PageSize::A4, pages: vec![render(&score, 0, true, PageSize::A4).pages[0].clone()] };
    let single_png = write_png(&doc_single).unwrap();
    assert_eq!(&single_png[..8], b"\x89PNG\r\n\x1a\n");
    let single_w = u32::from_be_bytes(single_png[16..20].try_into().unwrap());
    let single_h = u32::from_be_bytes(single_png[20..24].try_into().unwrap());
    assert_eq!(single_w, 1190);
    assert_eq!(single_h, 1684);

    let multi_doc = render(&score, 0, true, PageSize::A4);
    let multi_png = write_png_scaled(&multi_doc, 1.0).unwrap();
    assert_eq!(&multi_png[..8], b"\x89PNG\r\n\x1a\n");
    let multi_w = u32::from_be_bytes(multi_png[16..20].try_into().unwrap());
    let multi_h = u32::from_be_bytes(multi_png[20..24].try_into().unwrap());
    assert_eq!(multi_w, 595);
    assert!(multi_h >= 842);
    assert!(single_png.len() > 2_000, "rendered score PNG should contain visible ink: {} bytes", single_png.len());
    assert!(write_png_scaled(&doc_single, f32::NAN).is_err());
}

/// One guitar bar for each list of voices; a voice is quarter notes as (fret on string 1, loudness).
fn quarters(bars: &[&[&[(i32, i32)]]]) -> Score {
    let beat = |&(fret, dynamic): &(i32, i32)| Beat { notes: vec![Note { string: 1, fret, ..Note::default() }], dynamic, ..Beat::default() };
    let voices = |bar: &&[&[(i32, i32)]]| bar.iter().map(|v| Voice { beats: v.iter().map(beat).collect() }).collect();
    let index = |i: usize| i32::try_from(i).unwrap();
    let tracks = vec![Track {
        strings: vec![64, 59, 55, 50, 45, 40],
        bars: bars.iter().enumerate().map(|(i, b)| Bar { master_bar_index: index(i), voices: voices(b) }).collect(),
        lyrics: vec![LyricLine { start_bar: 1, text: "word".to_owned() }],
        ..Track::default()
    }];
    Score { master_bars: (0..bars.len()).map(|i| MasterBar { index: index(i), ..MasterBar::default() }).collect(), tracks, ..Score::default() }
}

fn page(score: &Score) -> Vec<Op> {
    render(score, 0, true, PageSize::A4).pages.remove(0)
}

/// Text `wanted`, by x and baseline.
fn places(ops: &[Op], wanted: &str) -> Vec<(f32, f32)> {
    ops.iter()
        .filter_map(|op| match op {
            Op::Text { x, baseline_y, text, .. } if text == wanted => Some((*x, *baseline_y)),
            _ => None,
        })
        .collect()
}

#[test]
fn two_voices_have_opposed_stems_and_stand_apart_where_they_touch() {
    let heads = |ops: &[Op]| ops.iter().filter_map(|op| if let Op::Oval { cx, .. } = op { Some(*cx) } else { None }).collect::<Vec<_>>();
    // The stem of each head is the vertical line drawn next after it.
    let stems_up = |ops: &[Op]| {
        let after = ops.iter().enumerate().filter(|(_, op)| matches!(op, Op::Oval { .. })).map(|(i, _)| &ops[i..]);
        let stem = |ops: &[Op]| ops.iter().find_map(|op| if let Op::Line { x1, x2, y1, y2, .. } = op { (x1 == x2).then_some(y2 < y1) } else { None });
        after.map(|ops| stem(ops).unwrap()).collect::<Vec<_>>()
    };
    // High notes point down on their own, low ones up.
    assert_eq!(stems_up(&page(&quarters(&[&[&[(12, 95)]]]))), [false]);
    // Written an octave up, string 1 never reaches below the middle line: tune it to a bass E for a low note.
    let mut low = quarters(&[&[&[(1, 95)]]]);
    low.tracks[0].strings[0] = 28;
    assert_eq!(stems_up(&page(&low)), [true]);
    let touching = page(&quarters(&[&[&[(12, 95)], &[(10, 95)]]]));
    assert_eq!(stems_up(&touching), [true, false]);
    assert!(heads(&touching)[1] > heads(&touching)[0], "a step apart");
    assert!(places(&touching, "10")[0].0 > places(&touching, "12")[0].0, "two numbers on one string");
    let unison = page(&quarters(&[&[&[(12, 95)], &[(12, 95)]]]));
    assert_eq!(heads(&unison)[1], heads(&unison)[0]);
    assert_eq!(places(&unison, "12").len(), 1);
}

#[test]
fn dynamics_are_marked_where_the_loudness_changes_in_a_row_of_their_own_above_the_lyrics() {
    let bars = |dynamics: [i32; 4]| {
        let beats: Vec<(i32, i32)> = dynamics.iter().map(|&d| (3, d)).collect();
        page(&quarters(&[&[&beats], &[&beats], &[&beats], &[&beats]]))
    };
    let plain = bars([95; 4]);
    let marked = bars([95, 95, 40, 40]);
    let (p, f) = (places(&marked, "p"), places(&marked, "f"));
    assert_eq!((p.len(), f.len()), (4, 3), "each bar drops to p, each next one returns to f");
    let lyrics = |ops: &[Op]| places(ops, "word")[0].1;
    let last_bar = |ops: &[Op]| places(ops, "4").last().unwrap().1;
    assert!(places(&plain, "p").is_empty() && places(&plain, "f").is_empty());
    assert!(lyrics(&marked) > lyrics(&plain) && lyrics(&marked) > p[0].1);
    assert!(last_bar(&marked) > last_bar(&plain), "the systems below move down");
}

#[test]
fn a_guitar_clef_carries_an_eight_below_it_and_a_drum_or_grand_staff_clef_does_not() {
    // The 8 stands under the clef: near the T of TAB at the system start, between the staff and the tablature.
    let eights_under_clef = |edit: fn(&mut Track)| {
        let mut score = quarters(&[&[&[(3, 95)]]]);
        edit(&mut score.tracks[0]);
        let ops = page(&score);
        let (tab_x, tab_y) = places(&ops, "T")[0];
        places(&ops, "8").into_iter().filter(|&(x, y)| (x - tab_x).abs() < 5.0 && y < tab_y).count()
    };
    assert_eq!(eights_under_clef(|_| {}), 1);
    assert_eq!(eights_under_clef(|t| t.strings = vec![43, 38, 33, 28]), 1, "bass clef too");
    assert_eq!(eights_under_clef(|t| t.is_percussion = true), 0);
    assert_eq!(eights_under_clef(|t| t.grand_staff = true), 0);
}

#[test]
fn a_rest_of_the_lower_voice_sits_between_a_low_note_of_the_upper_voice_and_the_tablature() {
    // Voice 2 rests under a low voice 1 note, then plays so that it is drawn.
    let mut score = quarters(&[&[&[(1, 95), (1, 95)], &[(5, 95), (5, 95)]]]);
    score.tracks[0].strings[0] = 28;
    score.tracks[0].bars[0].voices[1].beats[0] = Beat { is_rest: true, ..Beat::default() };
    let ops = page(&score);
    let head_bottom = ops.iter().find_map(|op| if let Op::Oval { cy, ry, .. } = op { Some(cy + ry) } else { None }).unwrap();
    // A quarter rest is three strokes and a hook.
    let hook = ops.iter().position(|op| matches!(op, Op::Quad { .. })).unwrap();
    let Op::Quad { y1: rest_bottom, .. } = ops[hook] else { unreachable!() };
    let strokes = ops[hook - 3..hook].iter().filter_map(|op| if let Op::Line { y1, y2, .. } = op { Some(y1.min(*y2)) } else { None });
    let rest_top = strokes.fold(f32::MAX, f32::min);
    // The tablature's six lines are the last wide ones.
    let wide = |op: &Op| if let Op::Line { x1, y1, x2, y2, .. } = op { (y1 == y2 && x2 - x1 > 30.0).then_some(*y1) } else { None };
    let tab_top = ops.iter().rev().filter_map(wide).nth(5).unwrap();
    assert!(head_bottom < rest_top && rest_bottom < tab_top, "head to {head_bottom}, rest {rest_top} to {rest_bottom}, tablature from {tab_top}");
}

fn spans_apart(mut spans: Vec<(f32, f32)>, what: &str) {
    spans.sort_by(|a, b| a.0.total_cmp(&b.0));
    assert!(spans.len() > 1 && spans.windows(2).all(|s| s[0].1 < s[1].0), "{what} overlap: {spans:?}");
}

#[test]
fn heads_accidentals_and_fret_numbers_of_sixteenths_stand_apart() {
    let mut score = quarters(&[&[&[(11, 95), (16, 95), (14, 95), (13, 95)]]]);
    let beats = &mut score.tracks[0].bars[0].voices[0].beats;
    beats.iter_mut().for_each(|b| b.duration = guitarcraft_model::Duration::Sixteenth);
    *beats = beats.iter().cycle().take(16).cloned().collect();
    let ops = page(&score);
    let mut sharps = 0;
    let signs = ops.iter().filter_map(|op| match *op {
        Op::Oval { cx, rx, .. } => Some((cx - rx, cx + rx)),
        // A sharp has two short bars, of which the upper one slants above the lower.
        Op::Beam { x1, x2, y1, y2, .. } if y2 < y1 && (x2 - x1) < 8.0 => {
            sharps += 1;
            (sharps % 2 == 1).then_some((x1, x2))
        }
        _ => None,
    });
    spans_apart(signs.collect(), "heads and accidentals");
    assert!(sharps > 0);
    let numbers = ops.iter().filter_map(|op| match op {
        Op::Text { x, text, font_size, bold: false, .. } if ["11", "16", "14", "13"].contains(&text.as_str()) => {
            let half = guitarcraft_render::estimate_text_width(text, *font_size, false) / 2.0;
            Some((x - half, x + half))
        }
        _ => None,
    });
    spans_apart(numbers.collect(), "fret numbers");
}

#[test]
fn the_tablature_shows_the_rhythm_only_without_a_staff_above_it() {
    let score = quarters(&[&[&[(5, 95), (7, 95), (5, 95), (7, 95)]]]);
    let strokes_under_tab = |standard| {
        let ops = &render(&score, 0, standard, PageSize::A4).pages[0];
        let bottom =
            ops.iter().filter_map(|op| if let Op::Line { x1, x2, y1, .. } = op { (x2 - x1 > 60.0).then_some(*y1) } else { None }).fold(0.0, f32::max);
        ops.iter().filter(|op| matches!(op, Op::Line { y1, y2, .. } if y1.max(*y2) > bottom)).count()
    };
    assert_eq!(strokes_under_tab(true), 0);
    assert_eq!(strokes_under_tab(false), 4);
}

#[test]
fn marks_over_one_beat_stand_in_rows_of_their_own_under_the_ending_bracket() {
    use guitarcraft_model::BeatAutomation;
    let mut score = quarters(&[&[&[(12, 95), (12, 95)]]]);
    score.master_bars[0].alternate_ending_mask = 1;
    let beat = &mut score.tracks[0].bars[0].voices[0].beats[0];
    beat.automation = Some(BeatAutomation { tempo_bpm: Some(132), ..BeatAutomation::default() });
    beat.text = Some("ping".to_owned());
    beat.notes[0].effects.palm_mute = true;
    beat.notes[0].effects.vibrato = true;
    for standard in [true, false] {
        let ops = render(&score, 0, standard, PageSize::A4).pages.remove(0);
        // From the top of the capitals to the bottom of a "p".
        let text = |wanted: &str| {
            let y = |op: &Op| match op {
                Op::Text { baseline_y, font_size, text, .. } if text == wanted => {
                    Some((baseline_y - font_size * 0.72, baseline_y + font_size * 0.21))
                }
                _ => None,
            };
            ops.iter().find_map(y).unwrap()
        };
        let mute = ops.iter().position(|op| matches!(op, Op::Text { text, .. } if text == "P.M.")).unwrap();
        let Op::Quad { y0, cy, width, .. } = ops[mute + 1] else { panic!("the vibrato follows the palm mute") };
        let reach = (cy - y0).abs() / 2.0 + width / 2.0;
        let label = ops.iter().position(|op| matches!(op, Op::Text { text, .. } if text == "1.")).unwrap();
        let Op::Line { y1: bracket, .. } = ops[label - 1] else { panic!("the bracket precedes its number") };
        let rows = [(bracket, bracket), text("1."), text("132 bpm"), text("ping"), (y0 - reach, y0 + reach), text("P.M.")];
        assert!(rows.windows(2).all(|r| r[0].1 < r[1].0), "from the bracket down: {rows:?}");
    }
}

/// `tests/data/cjk.musicxml` is our own sample; the Kotlin test compares the same hash.
#[test]
fn cjk_text_uses_cid_fonts_as_the_kotlin_app_does() {
    let score = load(&std::fs::read(repo("rust/crates/export/tests/data/cjk.musicxml")).unwrap()).unwrap();
    let pdf = write_pdf(&render(&score, 0, true, PageSize::A4));
    let text = String::from_utf8_lossy(&pdf);
    assert!(text.starts_with("%PDF-1.5"));
    // The title's Han and surrogate pair, a hangul lyric, a kana lyric.
    for wanted in ["<97F3697D> Tj", "D842DFB7", "/UniGB-UTF16-H", "<B178B798> Tj", "/UniKS-UTF16-H", "<3046305F> Tj", "/UniJIS-UTF16-H", "/ToUnicode"]
    {
        assert!(text.contains(wanted), "{wanted}");
    }
    assert_eq!(sha256(&pdf), std::fs::read_to_string(repo("rust/crates/export/tests/data/cjk.pdf.sha256")).unwrap().trim());

    let latin = load(&std::fs::read(repo("fixtures/formats/json_solo.json")).unwrap()).unwrap();
    let pdf = write_pdf(&render(&latin, 0, true, PageSize::A4));
    let text = String::from_utf8_lossy(&pdf);
    assert!(text.starts_with("%PDF-1.4") && !text.contains("/Type0"));
}
