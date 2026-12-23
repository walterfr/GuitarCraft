//! GPIF XML writer. Tracks have the older (version 6) form, which Guitar Pro 8 opens; it crashed on drum tracks in the newer one.
//! `<Gc…>` elements are GuitarCraft's own: other readers are expected to skip elements they don't know.

use std::collections::{BTreeMap, HashMap, HashSet};
use std::fmt::Write;

use craft_xml::esc_attr;
use guitarcraft_model::{
    Bar, BarDirection, BarlineStyle, Beat, BeatAutomation, BeatEffects, BendPoint, BrushDirection, Duration, ForcedAccidental, HarmonicType,
    LeftHandFinger, LyricLine, MasterBar, Note, PickStroke, RightHandFinger, Score, SlideType, Track, TripletFeel, Tuplet, Voice, dynamic_name,
    lyric_syllables_by_beat, theory::find_chord_diagram,
};

use crate::gpif_drums;

/// Appends a line. Writing to a `String` cannot fail.
macro_rules! line {
    ($out:expr, $($arg:tt)*) => { let _ = writeln!($out, $($arg)*); };
}

type Rhythm = (Duration, u8, Option<Tuplet>);
/// Chord name → id, per track.
type ChordIds<'a> = HashMap<&'a str, usize>;
/// Where a note is in its track: master bar, voice, beat, note.
type NoteAt = (usize, usize, usize, usize);
const MAX_VOICES: usize = 4;
/// Files of Guitar Pro have this many lyrics lines in every track and beat with lyrics, empty ones too.
const LYRIC_LINES: usize = 5;
/// The syllables of a lyrics line, by master bar and beat of voice 1.
type Syllables<'a> = HashMap<(usize, usize), &'a str>;

pub fn write_gpif(score: &Score) -> String {
    let chords: Vec<_> = score.tracks.iter().map(track_chords).collect();
    let mut out = String::from("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<GPIF>\n  <GPRevision>10700</GPRevision>\n");
    score_info(&mut out, score);
    master_track(&mut out, score);
    out.push_str("  <Tracks>\n");
    for (i, track) in score.tracks.iter().enumerate() {
        let program = score.midi_channel_of(track, i).map_or(25, |c| c.instrument);
        write_track(&mut out, i, track, program, &chords[i]);
    }
    out.push_str("  </Tracks>\n  <MasterBars>\n");

    let chord_ids: Vec<ChordIds<'_>> = chords.iter().map(|names| names.iter().enumerate().map(|(id, (name, _))| (*name, id)).collect()).collect();
    let links: Vec<_> = score.tracks.iter().map(|track| NoteLinks::of(track, score.master_bars.len())).collect();
    let syllables_of = |track| -> Vec<Syllables<'_>> {
        let track: &Track = track;
        track.lyrics.iter().map(|line| lyric_syllables_by_beat(track, line).into_iter().collect()).collect()
    };
    let lyrics: Vec<_> = score.tracks.iter().map(syllables_of).collect();
    let mut body = Body::default();
    for (i, master) in score.master_bars.iter().enumerate() {
        let tracks = score.tracks.iter().zip(chord_ids.iter().zip(&links)).zip(&lyrics);
        let bars: Vec<_> =
            tracks.flat_map(|((track, (chords, links)), lyrics)| body.bars(i, &TrackContext { track, chords, links, lyrics })).collect();
        master_bar(&mut out, master, &bars);
    }
    out.push_str("  </MasterBars>\n");
    for (tag, content) in [("Bars", body.bars), ("Voices", body.voices), ("Beats", body.beats), ("Notes", body.notes)] {
        line!(out, "  <{tag}>\n{content}  </{tag}>");
    }
    write_rhythms(&mut out, &body.rhythms);
    out.push_str("</GPIF>\n");
    out
}

fn bar_at(track: &Track, i: usize) -> Option<&Bar> {
    let here = |bar: &&Bar| usize::try_from(bar.master_bar_index) == Ok(i);
    track.bars.get(i).filter(here).or_else(|| track.bars.iter().find(here))
}

fn is_grand_staff(track: &Track) -> bool {
    track.grand_staff && !track.is_percussion
}

/// `bass` tells the staff of a grand staff; without one every note is on the staff.
fn is_on_staff(track: &Track, note: &Note, bass: Option<bool>) -> bool {
    // Middle C and up are on the treble staff, as in notation's `is_bass_staff_pitch`.
    bass.is_none_or(|bass| (pitch(track, note.string, note.fret) < 60) == bass)
}

/// As in notation's `midi_pitch`.
fn pitch(track: &Track, string: i32, fret: i32) -> i32 {
    let open = usize::try_from(string).ok().and_then(|string| track.strings.get(string.checked_sub(1)?));
    open.map_or(fret, |open| open.wrapping_add(track.capo).wrapping_add(fret))
}

/// The voices with notes there. Those without any notes are on the treble staff; a staff with no voice gets the first, as rests.
fn voices_on_staff(track: &Track, voices: &[Voice], bass: Option<bool>) -> Vec<usize> {
    let Some(bass) = bass else { return (0..voices.len()).collect() };
    let plays = |voice: &Voice, low| {
        let mut notes = voice.beats.iter().filter(|beat| !beat.is_rest).flat_map(|beat| &beat.notes);
        notes.any(|note| is_on_staff(track, note, Some(low)))
    };
    let is_here = |voice: &Voice| plays(voice, bass) || !bass && !plays(voice, true);
    let here: Vec<_> = voices.iter().enumerate().filter(|(_, voice)| is_here(voice)).map(|(v, _)| v).collect();
    if here.is_empty() { (0..voices.len().min(1)).collect() } else { here }
}

/// Each name with the first beat that has it.
fn track_chords(track: &Track) -> Vec<(&str, &Beat)> {
    let beats = track.bars.iter().flat_map(|bar| &bar.voices).flat_map(|voice| &voice.beats);
    let mut seen = std::collections::HashSet::new();
    beats.filter_map(|beat| Some((chord(beat)?, beat))).filter(|(name, _)| seen.insert(*name)).collect()
}

fn chord(beat: &Beat) -> Option<&str> {
    beat.chord_name.as_deref().filter(|name| !name.trim().is_empty())
}

fn ids(list: impl IntoIterator<Item = impl ToString>) -> String {
    list.into_iter().map(|id| id.to_string()).collect::<Vec<_>>().join(" ")
}

/// Guitar Pro 8 shows free text only from a CDATA section.
fn cdata(text: &str) -> String {
    let mut out = craft_xml::Writer::new();
    out.cdata(text);
    out.as_str().to_owned()
}

/// Notes that a later note on the same string is tied to, and notes a hammer-on or pull-off arrives at.
#[derive(Default)]
struct NoteLinks {
    tie_origins: HashSet<NoteAt>,
    hopo_destinations: HashSet<NoteAt>,
}

impl NoteLinks {
    fn of(track: &Track, master_bars: usize) -> Self {
        let mut links = Self::default();
        for voice in 0..MAX_VOICES {
            let mut last_on_string: HashMap<i32, (NoteAt, &Note)> = HashMap::new();
            for bar in 0..master_bars {
                let beats = bar_at(track, bar).and_then(|bar| bar.voices.get(voice)).map_or(&[][..], |voice| &voice.beats);
                let sounding = beats.iter().enumerate().filter(|(_, beat)| !beat.is_rest);
                for (beat, i, note) in sounding.flat_map(|(at, beat)| beat.notes.iter().enumerate().map(move |(i, note)| (at, i, note))) {
                    let at = (bar, voice, beat, i);
                    let Some((previous_at, previous)) = last_on_string.insert(note.string, (at, note)) else { continue };
                    if note.is_tied {
                        links.tie_origins.insert(previous_at);
                    }
                    if previous.effects.hammer_on_pull_off {
                        links.hopo_destinations.insert(at);
                    }
                }
            }
        }
        links
    }
}

fn score_info(out: &mut String, score: &Score) {
    let notices = score.notices.join("\n");
    out.push_str("  <Score>\n");
    for (tag, text) in [
        ("Title", &score.title),
        ("SubTitle", &score.subtitle),
        ("Artist", &score.artist),
        ("Album", &score.album),
        ("Words", &score.words),
        ("Music", &score.music),
        ("Copyright", &score.copyright),
        ("Tabber", &score.tab_author),
        ("Instructions", &score.instructions),
        ("Notices", &notices),
    ] {
        line!(out, "    <{tag}>{}</{tag}>", cdata(text));
    }
    out.push_str("  </Score>\n");
}

fn master_track(out: &mut String, score: &Score) {
    line!(out, "  <MasterTrack>\n    <Tracks>{}</Tracks>", ids(0..score.tracks.len()));
    if score.master_bars.first().is_some_and(|bar| bar.is_anacrusis) {
        out.push_str("    <Anacrusis />\n");
    }
    out.push_str("    <Automations>\n");
    write_automation(out, "Tempo", 0, 0, &format!("{} 2", score.tempo));
    for bar in 0..score.master_bars.len() {
        for (beat, automation) in bar_automations(score, bar) {
            if let Some(bpm) = automation.tempo_bpm.filter(|bpm| (bar, beat) != (0, 0) || *bpm != score.tempo) {
                write_automation(out, "Tempo", bar, beat, &format!("{bpm} 2"));
            }
            if let Some(volume) = automation.volume {
                write_automation(out, "Volume", bar, beat, &volume.to_string());
            }
            if let Some(balance) = automation.balance {
                write_automation(out, "Pan", bar, beat, &balance.to_string());
            }
        }
    }
    out.push_str("    </Automations>\n  </MasterTrack>\n");
}

/// Beat index → automation, merged over every track and voice, in order of appearance.
fn bar_automations(score: &Score, bar: usize) -> Vec<(usize, BeatAutomation)> {
    let mut found: Vec<(usize, BeatAutomation)> = Vec::new();
    let voices = score.tracks.iter().filter_map(|track| bar_at(track, bar)).flat_map(|bar| bar.voices.iter().take(4));
    for (i, beat) in voices.flat_map(|voice| voice.beats.iter().enumerate()) {
        let Some(new) = beat.automation else { continue };
        if let Some((_, old)) = found.iter_mut().find(|(at, _)| *at == i) {
            old.tempo_bpm = old.tempo_bpm.or(new.tempo_bpm);
            old.volume = old.volume.or(new.volume);
            old.balance = old.balance.or(new.balance);
        } else {
            found.push((i, new));
        }
    }
    found
}

fn write_automation(out: &mut String, kind: &str, bar: usize, beat: usize, value: &str) {
    line!(out, "      <Automation>\n        <Type>{kind}</Type>\n        <Linear>false</Linear>\n        <Bar>{bar}</Bar>");
    line!(out, "        <Position>{beat}</Position>\n        <Visible>true</Visible>\n        <Value>{value}</Value>\n      </Automation>");
}

fn write_track(out: &mut String, i: usize, track: &Track, program: i32, chords: &[(&str, &Beat)]) {
    let [_, r, g, b] = track.color_rgb.to_be_bytes();
    let drums = track.is_percussion;
    let instrument = match program {
        _ if drums => "drmkt",
        _ if track.grand_staff => "a-piano-gs",
        _ if track.strings.len() == 4 && track.uses_bass_clef() => "e-bass4",
        24 | 25 => "s-gtr6",
        _ => "e-gtr6",
    };
    let (key, table) = if drums { ("Neutral", "Percussion") } else { ("C", "Instrument") };
    // Guitars and basses are written an octave above what they sound.
    let transposition = if drums || track.grand_staff { 0 } else { -12 };
    // Counted from 0 here, from 1 in the model.
    let [channel, effect_channel] = [track.channel, track.effect_channel].map(|n| n.saturating_sub(1).clamp(0, 15));
    line!(out, "    <Track id=\"{i}\">\n      <Name>{}</Name>\n      <Color>{r} {g} {b}</Color>", cdata(&track.name));
    line!(out, "      <Instrument ref=\"{instrument}\"/>");
    line!(out, "      <PartSounding><NominalKey>{key}</NominalKey><TranspositionPitch>{transposition}</TranspositionPitch></PartSounding>");
    line!(
        out,
        "      <GeneralMidi table=\"{table}\"><Program>{program}</Program><Port>0</Port><PrimaryChannel>{channel}</PrimaryChannel><SecondaryChannel>{effect_channel}</SecondaryChannel></GeneralMidi>"
    );
    // "Dispatched": the beats have the syllables too (`Body::beat`).
    if !track.lyrics.is_empty() {
        line!(out, "      <Lyrics dispatched=\"true\">");
        let empty = LyricLine { start_bar: 0, text: String::new() };
        let padding = LYRIC_LINES.saturating_sub(track.lyrics.len());
        for lyric in track.lyrics.iter().chain(std::iter::repeat_n(&empty, padding)) {
            line!(out, "        <Line>\n          <Text>{}</Text>", cdata(&lyric.text));
            line!(out, "          <Offset>{}</Offset>\n        </Line>", lyric.start_bar);
        }
        line!(out, "      </Lyrics>");
    }
    // Low to high here, high to low in the model.
    let tuning = ids(track.strings.iter().rev());
    let properties = track_properties(track, &tuning, chords);
    if !properties.is_empty() {
        line!(out, "      <Properties>\n{properties}      </Properties>");
    }
    let fx = track.fx;
    if fx != Default::default() {
        line!(
            out,
            "      <GcTrackFx low=\"{:?}\" mid=\"{:?}\" high=\"{:?}\" drive=\"{:?}\" reverb=\"{:?}\"/>",
            fx.low_db,
            fx.mid_db,
            fx.high_db,
            fx.drive,
            fx.reverb
        );
    }
    if (drums || track.grand_staff) && !tuning.is_empty() {
        line!(out, "      <GcTuning>{tuning}</GcTuning>");
    }
    if track.grand_staff {
        line!(out, "      <GcGrandStaff/>");
    }
    line!(out, "    </Track>");
}

/// Guitar Pro 8 crashes on a drum track with a tuning, and shows a grand staff without one: the strings go to `GcTuning`, and
/// the rest only if it says something.
fn track_properties(track: &Track, tuning: &str, chords: &[(&str, &Beat)]) -> String {
    let mut out = String::new();
    let no_tuning = track.is_percussion || track.grand_staff;
    if !no_tuning {
        line!(out, "        <Property name=\"Tuning\"><Pitches>{tuning}</Pitches></Property>");
    }
    if !no_tuning || track.capo != 0 {
        line!(out, "        <Property name=\"CapoFret\"><Fret>{}</Fret></Property>", track.capo);
    }
    if !no_tuning || track.fret_count != 24 {
        line!(out, "        <Property name=\"FretCount\"><Number>{}</Number></Property>", track.fret_count);
    }
    if !chords.is_empty() {
        // Guitar Pro 8 shows the chords of a beat from the DiagramCollection, and only their names where a diagram is empty.
        line!(out, "        <Property name=\"{}\"><Items>", if track.is_percussion { "ChordCollection" } else { "DiagramCollection" });
        for (id, (name, beat)) in chords.iter().enumerate() {
            if track.is_percussion {
                line!(out, "          <Item id=\"{id}\" name=\"{}\" />", esc_attr(name));
            } else {
                line!(out, "          <Item id=\"{id}\" name=\"{}\">{}</Item>", esc_attr(name), diagram(track, &chord_frets(track, name, beat)));
            }
        }
        line!(out, "        </Items></Property>");
    }
    out
}

/// String (from 0, the lowest) and fret of the shape our score shows for the chord, else of the notes played with it.
fn chord_frets(track: &Track, name: &str, beat: &Beat) -> Vec<(i32, i32)> {
    if is_grand_staff(track) {
        return Vec::new();
    }
    let count = string_count(track);
    if let Some(shape) = find_chord_diagram(name).filter(|_| count == 6) {
        return (0..).zip(shape.frets.iter().copied()).filter(|(_, fret)| *fret >= 0).collect();
    }
    let played = beat.notes.iter().filter(|note| !beat.is_rest && !note.is_dead && (1..=count).contains(&note.string) && note.fret >= 0);
    let mut frets: Vec<_> = played.map(|note| (count - note.string, note.fret)).collect();
    frets.sort_by_key(|(string, _)| *string);
    if frets.len() < 2 { Vec::new() } else { frets }
}

fn diagram(track: &Track, frets: &[(i32, i32)]) -> String {
    let pressed = || frets.iter().map(|(_, fret)| *fret).filter(|fret| *fret > 0);
    let last = pressed().max().unwrap_or(0);
    // Frets count from baseFret: 8 puts the number 9 at the first row.
    let base = if last > 5 { pressed().min().unwrap_or(1) - 1 } else { 0 };
    let dots: String =
        frets.iter().map(|(string, fret)| format!("<Fret string=\"{string}\" fret=\"{}\" />", if *fret > 0 { fret - base } else { 0 })).collect();
    let rows = (last - base).max(5);
    format!(
        "<Diagram stringCount=\"{}\" fretCount=\"{rows}\" baseFret=\"{base}\">{dots}</Diagram>",
        if is_grand_staff(track) { 6 } else { track.strings.len() }
    )
}

fn master_bar(out: &mut String, bar: &MasterBar, bars: &[usize]) {
    let time = bar.time_signature;
    line!(out, "    <MasterBar>\n      <Time>{}/{}</Time>", time.numerator, time.denominator);
    line!(out, "      <Key><AccidentalCount>{}</AccidentalCount><Mode>Major</Mode></Key>", bar.key_signature);
    let repeats = bar.repeat_count > 0;
    if bar.is_repeat_start || repeats {
        line!(out, "      <Repeat start=\"{}\" end=\"{repeats}\" count=\"{}\" />", bar.is_repeat_start, bar.repeat_count);
    }
    let endings = ids((1..=30).filter(|n| bar.alternate_ending_mask & (1 << (n - 1)) != 0));
    if !endings.is_empty() {
        line!(out, "      <AlternateEndings>{endings}</AlternateEndings>");
    }
    if bar.is_free_time {
        line!(out, "      <FreeTime />");
    }
    match bar.barline {
        BarlineStyle::Normal if !bar.is_double_bar => {}
        BarlineStyle::Normal | BarlineStyle::Double => {
            line!(out, "      <DoubleBar />");
        }
        BarlineStyle::Final => {
            line!(out, "      <GcBarline>FINAL</GcBarline>");
        }
        BarlineStyle::Dashed => {
            line!(out, "      <GcBarline>DASHED</GcBarline>");
        }
        BarlineStyle::Invisible => {
            line!(out, "      <GcBarline>INVISIBLE</GcBarline>");
        }
    }
    if bar.width_scale != 1.0 {
        line!(out, "      <GcBarWidth>{:?}</GcBarWidth>", bar.width_scale);
    }
    if let Some(marker) = bar.marker.as_ref().filter(|m| !m.title.is_empty()) {
        line!(out, "      <Section><Text>{}</Text></Section>", cdata(&marker.title));
    }
    match bar.triplet_feel {
        TripletFeel::None => {}
        TripletFeel::Eighth => {
            line!(out, "      <TripletFeel>Triplet8th</TripletFeel>");
        }
        TripletFeel::Sixteenth => {
            line!(out, "      <TripletFeel>Triplet16th</TripletFeel>");
        }
    }
    if !bar.directions.is_empty() {
        line!(out, "      <Directions>");
        for direction in &bar.directions {
            line!(out, "        {}", direction_xml(*direction));
        }
        line!(out, "      </Directions>");
    }
    line!(out, "      <Bars>{}</Bars>\n    </MasterBar>", ids(bars));
}

fn direction_xml(direction: BarDirection) -> &'static str {
    match direction {
        BarDirection::Segno => "<Target>Segno</Target>",
        BarDirection::Coda => "<Target>Coda</Target>",
        BarDirection::Fine => "<Target>Fine</Target>",
        BarDirection::ToCoda => "<Jump>DaCoda</Jump>",
        BarDirection::Dc => "<Jump>DaCapo</Jump>",
        BarDirection::DcAlFine => "<Jump>DaCapoAlFine</Jump>",
        BarDirection::DcAlCoda => "<Jump>DaCapoAlCoda</Jump>",
        BarDirection::Ds => "<Jump>DaSegno</Jump>",
        BarDirection::DsAlCoda => "<Jump>DaSegnoAlCoda</Jump>",
        BarDirection::DsAlFine => "<Jump>DaSegnoAlFine</Jump>",
    }
}

/// The lists that refer to each other by id.
#[derive(Default)]
struct Body {
    bars: String,
    voices: String,
    beats: String,
    notes: String,
    rhythms: Vec<Rhythm>,
    bar_count: usize,
    voice_count: usize,
    beat_count: usize,
    note_count: usize,
}

/// The ids of the notes of a beat.
struct BeatNotes<'a> {
    /// Whether the beat has not been written for the other staff.
    is_first: bool,
    all: &'a [usize],
    /// Those on the staff.
    here: Vec<usize>,
}

/// What the beats and notes of a track need from it.
struct TrackContext<'a> {
    track: &'a Track,
    chords: &'a ChordIds<'a>,
    links: &'a NoteLinks,
    /// One for each lyrics line.
    lyrics: &'a [Syllables<'a>],
}

fn next(counter: &mut usize) -> usize {
    *counter += 1;
    *counter - 1
}

/// What the first staff of a grand staff leaves for the second.
#[derive(Default)]
struct Written {
    /// By voice.
    voice_ids: BTreeMap<usize, usize>,
    /// By voice and beat.
    note_ids: HashMap<(usize, usize), Vec<usize>>,
}

impl Body {
    /// A grand staff has a bar for each staff, one after the other. A voice with notes on both is in both, the first time with
    /// its texts, lyrics and automations. A note is written once.
    fn bars(&mut self, master_bar: usize, context: &TrackContext<'_>) -> Vec<usize> {
        let staves = if is_grand_staff(context.track) { &[Some(false), Some(true)][..] } else { &[None] };
        let mut written = Written::default();
        staves.iter().map(|bass| self.bar(master_bar, *bass, &mut written, context)).collect()
    }

    fn bar(&mut self, master_bar: usize, bass: Option<bool>, written: &mut Written, context: &TrackContext<'_>) -> usize {
        let id = next(&mut self.bar_count);
        let voices = bar_at(context.track, master_bar).map_or(&[][..], |bar| &bar.voices);
        let voices = &voices[..voices.len().min(MAX_VOICES)];
        let mut slots = Vec::new();
        for v in voices_on_staff(context.track, voices, bass) {
            let voice_id = next(&mut self.voice_count);
            let is_first = !written.voice_ids.contains_key(&v);
            written.voice_ids.entry(v).or_insert(voice_id);
            let mut beats = Vec::new();
            for (b, beat) in voices[v].beats.iter().enumerate() {
                beats.extend(self.grace_beat(beat, bass, context.track));
                let new_notes = if is_first { self.notes(beat, (master_bar, v, b), context) } else { Vec::new() };
                let all = &*written.note_ids.entry((v, b)).or_insert(new_notes);
                let here = all.iter().zip(&beat.notes).filter(|(_, note)| is_on_staff(context.track, note, bass)).map(|(id, _)| *id).collect();
                beats.push(self.beat(beat, (master_bar, v, b), &BeatNotes { is_first, all, here }, context));
            }
            line!(self.voices, "    <Voice id=\"{voice_id}\"><Beats>{}</Beats></Voice>", ids(beats));
            slots.push(voice_id.to_string());
        }
        slots.resize(MAX_VOICES, "-1".into());
        let clef = match (bass, context.track) {
            (Some(true), _) => "F4",
            (Some(false), _) => "G2",
            (None, track) if track.is_percussion => "Neutral",
            (None, track) if track.uses_bass_clef() => "F4",
            _ => "G2",
        };
        // The voices of the model, which our reader takes in place of those of the two bars.
        let own = if bass == Some(true) && !voices.is_empty() {
            format!("<GcVoices>{}</GcVoices>", ids(written.voice_ids.values()))
        } else {
            String::new()
        };
        line!(self.bars, "    <Bar id=\"{id}\"><Clef>{clef}</Clef><Voices>{}</Voices>{own}</Bar>", slots.join(" "));
        id
    }

    /// The ids of all notes of a beat.
    fn notes(&mut self, beat: &Beat, (master_bar, voice, i): (usize, usize, usize), context: &TrackContext<'_>) -> Vec<usize> {
        let notes = if beat.is_rest { &[][..] } else { &beat.notes };
        let mut ids = Vec::new();
        for (n, note) in notes.iter().enumerate() {
            let id = next(&mut self.note_count);
            write_note(&mut self.notes, id, note, (master_bar, voice, i, n), context);
            ids.push(id);
        }
        ids
    }

    fn rhythm(&mut self, rhythm: Rhythm) -> usize {
        self.rhythms.iter().position(|r| *r == rhythm).unwrap_or_else(|| {
            self.rhythms.push(rhythm);
            self.rhythms.len() - 1
        })
    }

    /// The beat Guitar Pro draws before `beat`, if it has grace notes. Our reader takes the `GraceNote` property of the notes
    /// themselves, which holds every field.
    fn grace_beat(&mut self, beat: &Beat, bass: Option<bool>, track: &Track) -> Option<usize> {
        let notes = if beat.is_rest { &[][..] } else { &beat.notes };
        let on_staff = notes.iter().filter(|note| is_on_staff(track, note, bass));
        let graced: Vec<_> = on_staff.filter_map(|note| Some((note.string, note.effects.grace_note.as_ref()?))).collect();
        let (_, grace) = graced.first()?;
        let id = next(&mut self.beat_count);
        let rhythm_id = self.rhythm((grace.duration, 0, None));
        let kind = if grace.on_beat { "OnBeat" } else { "BeforeBeat" };
        let mut notes = Vec::new();
        for (string, grace) in &graced {
            let note_id = next(&mut self.note_count);
            line!(self.notes, "    <Note id=\"{note_id}\">\n      <Properties>");
            write_position(&mut self.notes, *string, grace.fret, track);
            line!(self.notes, "      </Properties>\n    </Note>");
            notes.push(note_id);
        }
        line!(self.beats, "    <Beat id=\"{id}\">\n      <GraceNotes>{kind}</GraceNotes>");
        line!(self.beats, "      <Dynamic>{}</Dynamic>", dynamic_name(beat.dynamic).to_uppercase());
        line!(self.beats, "      <Rhythm ref=\"{rhythm_id}\" />\n      <Notes>{}</Notes>\n    </Beat>", ids(notes));
        Some(id)
    }

    fn beat(&mut self, beat: &Beat, (master_bar, voice, i): (usize, usize, usize), notes: &BeatNotes<'_>, context: &TrackContext<'_>) -> usize {
        let id = next(&mut self.beat_count);
        let rhythm_id = self.rhythm((beat.duration, dots(beat), beat.tuplet));
        let notes_only;
        let beat = if notes.is_first {
            beat
        } else {
            let effects = if notes.here.is_empty() { BeatEffects::default() } else { beat.effects.clone() };
            notes_only = Beat { text: None, chord_name: None, automation: None, effects, ..beat.clone() };
            &notes_only
        };

        let out = &mut self.beats;
        line!(out, "    <Beat id=\"{id}\">\n      <Dynamic>{}</Dynamic>", &dynamic_name(beat.dynamic).to_uppercase());
        if let Some(text) = beat.text.as_deref().filter(|t| !t.trim().is_empty()) {
            line!(out, "      <FreeText>{}</FreeText>", cdata(text));
        }
        if let Some(chord) = chord(beat).and_then(|name| context.chords.get(name)) {
            // Guitar Pro 8 takes the chord only from a CDATA section.
            line!(out, "      <Chord><![CDATA[{chord}]]></Chord>");
        }
        if beat.effects.fade_in {
            line!(out, "      <Fadding>FadeIn</Fadding>");
        }
        if beat.effects.vibrato {
            line!(out, "      <Vibrato>Slight</Vibrato>");
        }
        write_whammy(out, &beat.effects.tremolo_bar);
        let properties = beat_properties(&beat.effects, beat.automation);
        if !properties.is_empty() {
            line!(out, "      <Properties>\n{properties}      </Properties>");
        }
        line!(out, "      <Rhythm ref=\"{rhythm_id}\" />");
        if !notes.here.is_empty() {
            line!(out, "      <Notes>{}</Notes>", ids(&notes.here));
        }
        if notes.is_first && notes.all.len() > notes.here.len() {
            // With the notes on the other staff.
            line!(out, "      <GcNotes>{}</GcNotes>", ids(notes.all));
        }
        if notes.is_first && voice == 0 {
            write_syllables(out, context.lyrics, (master_bar, i));
        }
        line!(out, "    </Beat>");
        id
    }
}

fn write_syllables(out: &mut String, lyrics: &[Syllables<'_>], at: (usize, usize)) {
    if !lyrics.iter().any(|line| line.contains_key(&at)) {
        return;
    }
    line!(out, "      <Lyrics>");
    for i in 0..lyrics.len().max(LYRIC_LINES) {
        line!(out, "        <Line>{}</Line>", cdata(lyrics.get(i).and_then(|line| line.get(&at)).copied().unwrap_or_default()));
    }
    line!(out, "      </Lyrics>");
}

fn dots(beat: &Beat) -> u8 {
    if beat.is_double_dotted { 2 } else { beat.is_dotted.into() }
}

/// The four points the format has; `WhammyBarPoints` keeps all of ours.
fn write_whammy(out: &mut String, points: &[BendPoint]) {
    let [origin, middle @ ..] = points else { return };
    let (end, middle) = middle.split_last().unwrap_or((origin, &[]));
    let between = BendPoint { position: origin.position.midpoint(end.position), value: end.value, vibrato: false };
    let first = middle.first().unwrap_or(&between);
    let second = middle.get(1).unwrap_or(first);
    line!(
        out,
        "      <Whammy originValue=\"{}.0\" middleValue=\"{}.0\" destinationValue=\"{}.0\" originOffset=\"{}.0\" middleOffset1=\"{}.0\" middleOffset2=\"{}.0\" destinationOffset=\"{}.0\" />",
        origin.value,
        first.value,
        end.value,
        origin.position,
        first.position,
        second.position,
        end.position
    );
}

fn beat_properties(fx: &BeatEffects, automation: Option<BeatAutomation>) -> String {
    let mut out = String::new();
    let mut property = |name: &str, content: &str| {
        if content.is_empty() {
            line!(out, "        <Property name=\"{name}\" />");
        } else {
            line!(out, "        <Property name=\"{name}\">{content}</Property>");
        }
    };
    match fx.brush_direction {
        BrushDirection::None => {}
        BrushDirection::Down => property("Brush", "<Direction>Down</Direction>"),
        BrushDirection::Up => property("Brush", "<Direction>Up</Direction>"),
    }
    if fx.arpeggio {
        property("Arpeggio", "");
    }
    match fx.pick_stroke {
        PickStroke::None => {}
        PickStroke::Down => property("PickStroke", "<Direction>Down</Direction>"),
        PickStroke::Up => property("PickStroke", "<Direction>Up</Direction>"),
    }
    if fx.has_rasgueado {
        property("Rasgueado", "");
    }
    if fx.slap {
        property("Slapped", "");
    }
    if fx.pop {
        property("Popped", "");
    }
    if fx.tapping {
        property("Tapped", "<Enable />");
    }
    if !fx.tremolo_bar.is_empty() {
        property("WhammyBarPoints", &format!("<Points>{}</Points>", own_points(&fx.tremolo_bar)));
    }
    if let Some(automation) = automation {
        let field = |tag: &str, value: Option<i32>| value.map(|v| format!("<{tag}>{v}</{tag}>")).unwrap_or_default();
        let fields = [field("Tempo", automation.tempo_bpm), field("Volume", automation.volume), field("Balance", automation.balance)];
        property("BeatAutomation", &fields.concat());
    }
    out
}

/// Where a note is played: a drum sound, a string and a fret, or on a grand staff its pitch.
fn write_position(out: &mut String, string: i32, fret: i32, track: &Track) {
    if track.is_percussion {
        let (element, variation) = gpif_drums::sound_of(fret);
        line!(out, "        <Property name=\"Element\"><Element>{element}</Element></Property>");
        line!(out, "        <Property name=\"Variation\"><Variation>{variation}</Variation></Property>");
    } else if track.grand_staff {
        let pitch = pitch(track, string, fret).clamp(0, 127);
        line!(out, "        <Property name=\"Tone\"><Step>{}</Step></Property>", pitch % 12);
        line!(out, "        <Property name=\"Octave\"><Number>{}</Number></Property>", pitch / 12);
    } else {
        // Counted from the lowest string here, from the highest in the model.
        let strings = string_count(track);
        let string = if strings > 0 { strings.saturating_sub(string) } else { string.saturating_sub(1) };
        line!(out, "        <Property name=\"String\"><String>{string}</String></Property>");
        line!(out, "        <Property name=\"Fret\"><Fret>{fret}</Fret></Property>");
    }
}

fn string_count(track: &Track) -> i32 {
    i32::try_from(track.strings.len()).unwrap_or(i32::MAX)
}

fn write_note(out: &mut String, id: usize, note: &Note, at: NoteAt, context: &TrackContext<'_>) {
    let fx = &note.effects;
    line!(out, "    <Note id=\"{id}\">\n      <Properties>");
    write_position(out, note.string, note.fret, context.track);
    let hopo_destination = context.links.hopo_destinations.contains(&at);
    for (name, on) in
        [("Muted", note.is_dead), ("PalmMuted", fx.palm_mute), ("HopoOrigin", fx.hammer_on_pull_off), ("HopoDestination", hopo_destination)]
    {
        if on {
            line!(out, "        <Property name=\"{name}\"><Enable /></Property>");
        }
    }
    let slides = fx.slide_types.iter().fold(0, |mask, slide| mask | slide_bit(*slide));
    if slides != 0 {
        line!(out, "        <Property name=\"Slide\"><Flags>{slides}</Flags></Property>");
    }
    write_bend(out, &fx.bend_points);
    write_note_effects(out, note);
    line!(out, "      </Properties>");
    // What the reader does not get back from the element and variation.
    let track = context.track;
    if track.is_percussion && (note.string != string_count(track).max(1) || !gpif_drums::has_sound(note.fret)) {
        line!(out, "      <GcDrum string=\"{}\" key=\"{}\"/>", note.string, note.fret);
    }
    if is_grand_staff(track) {
        line!(out, "      <GcFret string=\"{}\" fret=\"{}\"/>", note.string, note.fret);
    }

    let accidental = match note.forced_accidental {
        ForcedAccidental::None => "",
        ForcedAccidental::Sharp => "Sharp",
        ForcedAccidental::Flat => "Flat",
        ForcedAccidental::Natural => "Natural",
    };
    if !accidental.is_empty() {
        line!(out, "      <Accidental>{accidental}</Accidental>");
    }
    let is_tie_origin = context.links.tie_origins.contains(&at);
    if is_tie_origin || note.is_tied {
        line!(out, "      <Tie origin=\"{is_tie_origin}\" destination=\"{}\"/>", note.is_tied);
    }
    if note.is_ghost {
        line!(out, "      <AntiAccent>Normal</AntiAccent>");
    }
    let accent = u8::from(fx.staccato) | u8::from(fx.heavy_accent) << 2 | u8::from(fx.accent) << 3;
    if accent != 0 {
        line!(out, "      <Accent>{accent}</Accent>");
    }
    if fx.let_ring {
        line!(out, "      <LetRing />");
    }
    if fx.vibrato {
        line!(out, "      <Vibrato>Slight</Vibrato>");
    }
    if let Some(finger) = fx.left_finger {
        let symbol = match finger {
            LeftHandFinger::Thumb => 'P',
            LeftHandFinger::Index => 'I',
            LeftHandFinger::Middle => 'M',
            LeftHandFinger::Ring => 'A',
            LeftHandFinger::Pinky => 'C',
        };
        line!(out, "      <LeftFingering>{symbol}</LeftFingering>");
    }
    if let Some(finger) = fx.right_finger {
        let symbol = match finger {
            RightHandFinger::P => 'P',
            RightHandFinger::I => 'I',
            RightHandFinger::M => 'M',
            RightHandFinger::A => 'A',
            RightHandFinger::C => 'C',
        };
        line!(out, "      <RightFingering>{symbol}</RightFingering>");
    }
    line!(out, "    </Note>");
}

fn slide_bit(slide: SlideType) -> u8 {
    match slide {
        SlideType::Shift => 0x01,
        SlideType::Legato => 0x02,
        SlideType::OutDown => 0x04,
        SlideType::OutUp => 0x08,
        SlideType::InBelow => 0x10,
        SlideType::InAbove => 0x20,
    }
}

/// The format has four points with one middle value and offsets from 0 to 100; `GcBendPoints` keeps all of ours.
fn write_bend(out: &mut String, points: &[BendPoint]) {
    let [.., last] = points else { return };
    // As in playback: positions go to 60 unless one is larger.
    let is_percent = points.iter().any(|point| point.position > 60);
    // The bend stays at its last value, so points that only hold it are left out.
    let held = points.iter().rev().take_while(|point| point.value == last.value).count() - 1;
    let curve = &points[..(points.len() - held).max(points.len().min(2))];
    let [origin, rest @ ..] = curve else { return };
    let (end, middle) = rest.split_last().unwrap_or((origin, &[]));

    line!(out, "        <Property name=\"Bended\"><Enable /></Property>");
    let offset = |point: &BendPoint| if is_percent { point.position } else { (point.position.max(0) * 100 + 30) / 60 };
    let mut property = |name: &str, value: i32| {
        line!(out, "        <Property name=\"Bend{name}\"><Float>{value}.0</Float></Property>");
    };
    property("OriginOffset", offset(origin));
    property("OriginValue", origin.value);
    if let Some(first) = middle.first() {
        property("MiddleOffset1", offset(first));
        property("MiddleValue", first.value);
        property("MiddleOffset2", offset(middle.get(1).unwrap_or(first)));
    }
    property("DestinationOffset", offset(end));
    property("DestinationValue", end.value);
    line!(out, "        <Property name=\"GcBendPoints\"><Points>{}</Points></Property>", own_points(points));
}

/// `position,value,vibrato;…`
fn own_points(points: &[BendPoint]) -> String {
    points.iter().map(|p| format!("{},{},{}", p.position, p.value, u8::from(p.vibrato))).collect::<Vec<_>>().join(";")
}

fn write_note_effects(out: &mut String, note: &Note) {
    let fx = &note.effects;
    let mut property = |name: &str, content: String| {
        line!(out, "        <Property name=\"{name}\">{content}</Property>");
    };
    if let Some(harmonic) = fx.harmonic {
        let name = match harmonic {
            HarmonicType::Natural => "Natural",
            HarmonicType::Artificial => "Artificial",
            HarmonicType::Tapped => "Tap",
            HarmonicType::Pinch => "Pinch",
            HarmonicType::Semi => "Semi",
        };
        // Where the harmonic is touched: a natural one at its fret, the others an octave above the fretted note.
        let fret = if harmonic == HarmonicType::Natural { note.fret } else { 12 };
        property("Harmonic", "<Enable />".into());
        property("HarmonicType", format!("<HType>{name}</HType>"));
        property("HarmonicFret", format!("<HFret>{fret}</HFret>"));
    }
    if let Some(fret) = fx.trill_fret {
        property("Trill", format!("<Fret>{fret}</Fret>"));
    }
    if let Some(duration) = fx.tremolo_picking {
        property("TremoloPicking", format!("<NoteValue>{}</NoteValue>", duration_name(duration)));
    }
    if let Some(grace) = fx.grace_note {
        let (fret, duration) = (grace.fret, duration_name(grace.duration));
        let flags = format!("<OnBeat>{}</OnBeat><Slide>{}</Slide><Hopo>{}</Hopo>", grace.on_beat, grace.is_slide, grace.is_hopo);
        property("GraceNote", format!("<Fret>{fret}</Fret><Duration>{duration}</Duration>{flags}"));
    }
}

fn write_rhythms(out: &mut String, rhythms: &[Rhythm]) {
    line!(out, "  <Rhythms>");
    for (id, (duration, dots, tuplet)) in rhythms.iter().enumerate() {
        line!(out, "    <Rhythm id=\"{id}\">\n      <NoteValue>{}</NoteValue>", duration_name(*duration));
        if *dots > 0 {
            line!(out, "      <AugmentationDot count=\"{dots}\" />");
        }
        if let Some(tuplet) = tuplet {
            line!(out, "      <PrimaryTuplet num=\"{}\" den=\"{}\" />", tuplet.enters, tuplet.times);
        }
        line!(out, "    </Rhythm>");
    }
    line!(out, "  </Rhythms>");
}

fn duration_name(duration: Duration) -> &'static str {
    match duration {
        Duration::Whole => "Whole",
        Duration::Half => "Half",
        Duration::Quarter => "Quarter",
        Duration::Eighth => "Eighth",
        Duration::Sixteenth => "16th",
        Duration::ThirtySecond => "32nd",
        Duration::SixtyFourth => "64th",
    }
}
