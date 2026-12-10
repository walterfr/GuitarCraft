//! GPIF XML writer. `<Gc…>` elements are GuitarCraft's own: other readers are expected to skip elements they don't know.

use std::collections::HashMap;
use std::fmt::Write;

use craft_xml::{esc, esc_attr};
use guitarcraft_model::{
    Bar, BarDirection, BarlineStyle, Beat, BeatAutomation, BeatEffects, BendPoint, BrushDirection, Duration, ForcedAccidental, HarmonicType,
    LeftHandFinger, MasterBar, Note, NoteEffects, PickStroke, RightHandFinger, Score, SlideType, Track, TripletFeel, Tuplet,
};

/// Appends a line. Writing to a `String` cannot fail.
macro_rules! line {
    ($out:expr, $($arg:tt)*) => { let _ = writeln!($out, $($arg)*); };
}

type Rhythm = (Duration, u8, Option<Tuplet>);
/// Chord name → id, per track.
type ChordIds<'a> = HashMap<&'a str, usize>;

pub fn write_gpif(score: &Score) -> String {
    let chords: Vec<_> = score.tracks.iter().map(chord_names).collect();
    let mut out = String::from("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<GPIF>\n  <GPRevision>10700</GPRevision>\n");
    score_info(&mut out, score);
    master_track(&mut out, score);
    out.push_str("  <Tracks>\n");
    for (i, track) in score.tracks.iter().enumerate() {
        let program = score.midi_channels.get(i).map_or(25, |c| c.instrument);
        write_track(&mut out, i, track, program, &chords[i]);
    }
    out.push_str("  </Tracks>\n  <MasterBars>\n");

    let chord_ids: Vec<ChordIds<'_>> = chords.iter().map(|names| names.iter().enumerate().map(|(id, name)| (*name, id)).collect()).collect();
    let mut body = Body::default();
    for (i, master) in score.master_bars.iter().enumerate() {
        let bars: Vec<_> = score.tracks.iter().zip(&chord_ids).map(|(track, ids)| body.bar(track, bar_at(track, i), ids)).collect();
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

/// In order of first use.
fn chord_names(track: &Track) -> Vec<&str> {
    let beats = track.bars.iter().flat_map(|bar| &bar.voices).flat_map(|voice| &voice.beats);
    let mut seen = std::collections::HashSet::new();
    beats.filter_map(chord).filter(|name| seen.insert(*name)).collect()
}

fn chord(beat: &Beat) -> Option<&str> {
    beat.chord_name.as_deref().filter(|name| !name.trim().is_empty())
}

fn ids(list: impl IntoIterator<Item = impl ToString>) -> String {
    list.into_iter().map(|id| id.to_string()).collect::<Vec<_>>().join(" ")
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
        line!(out, "    <{tag}>{}</{tag}>", esc(text));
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

fn write_track(out: &mut String, i: usize, track: &Track, program: i32, chords: &[&str]) {
    let [_, r, g, b] = track.color_rgb.to_be_bytes();
    let instrument = if track.is_percussion { "drumKit" } else { "electricGuitar" };
    let channel = track.channel;
    line!(out, "    <Track id=\"{i}\">\n      <Name>{}</Name>\n      <Color>{r} {g} {b}</Color>", esc(&track.name));
    line!(out, "      <InstrumentSet><Type>{instrument}</Type></InstrumentSet>");
    line!(out, "      <GeneralMidi><PrimaryChannel>{channel}</PrimaryChannel><Program>{program}</Program></GeneralMidi>");
    line!(out, "      <MidiConnection><PrimaryChannel>{channel}</PrimaryChannel></MidiConnection>");
    line!(out, "      <Staves><Staff><Properties>");
    // Low to high here, high to low in the model.
    line!(out, "        <Property name=\"Tuning\"><Pitches>{}</Pitches></Property>", ids(track.strings.iter().rev()));
    line!(out, "        <Property name=\"CapoFret\"><Fret>{}</Fret></Property>", track.capo);
    line!(out, "        <Property name=\"FretCount\"><Number>{}</Number></Property>", track.fret_count);
    if !chords.is_empty() {
        line!(out, "        <Property name=\"ChordCollection\"><Items>");
        for (id, name) in chords.iter().enumerate() {
            line!(out, "          <Item id=\"{id}\" name=\"{}\" />", esc_attr(name));
        }
        line!(out, "        </Items></Property>");
    }
    line!(out, "      </Properties></Staff></Staves>");
    if !track.lyrics.is_empty() {
        line!(out, "      <Lyrics dispatched=\"true\">");
        for lyric in &track.lyrics {
            line!(out, "        <Line>\n          <Text>{}</Text>", esc(&lyric.text));
            line!(out, "          <Offset>{}</Offset>\n        </Line>", lyric.start_bar);
        }
        line!(out, "      </Lyrics>");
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
    if track.grand_staff {
        line!(out, "      <GcGrandStaff/>");
    }
    line!(out, "    </Track>");
}

fn master_bar(out: &mut String, bar: &MasterBar, bars: &[usize]) {
    let time = bar.time_signature;
    line!(out, "    <MasterBar>\n      <Time>{}/{}</Time>", time.numerator, time.denominator);
    line!(out, "      <Key><AccidentalCount>{}</AccidentalCount></Key>", bar.key_signature);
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
        line!(out, "      <Section><Text>{}</Text></Section>", esc(&marker.title));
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
        BarDirection::Ds => "<Jump>DalSegno</Jump>",
        BarDirection::DsAlCoda => "<Jump>DalSegnoAlCoda</Jump>",
        BarDirection::DsAlFine => "<Jump>DalSegnoAlFine</Jump>",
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

fn next(counter: &mut usize) -> usize {
    *counter += 1;
    *counter - 1
}

impl Body {
    fn bar(&mut self, track: &Track, bar: Option<&Bar>, chords: &ChordIds<'_>) -> usize {
        let id = next(&mut self.bar_count);
        let mut voices = [const { String::new() }; 4];
        for (slot, voice) in voices.iter_mut().zip(bar.map_or(&[][..], |bar| &bar.voices)) {
            let voice_id = next(&mut self.voice_count);
            let beats: Vec<_> = voice.beats.iter().map(|beat| self.beat(beat, track.strings.len(), chords)).collect();
            line!(self.voices, "    <Voice id=\"{voice_id}\"><Beats>{}</Beats></Voice>", ids(beats));
            *slot = voice_id.to_string();
        }
        for slot in voices.iter_mut().filter(|slot| slot.is_empty()) {
            *slot = "-1".into();
        }
        line!(self.bars, "    <Bar id=\"{id}\"><Voices>{}</Voices></Bar>", voices.join(" "));
        id
    }

    fn beat(&mut self, beat: &Beat, strings: usize, chords: &ChordIds<'_>) -> usize {
        let id = next(&mut self.beat_count);
        let rhythm = (beat.duration, dots(beat), beat.tuplet);
        let rhythm_id = self.rhythms.iter().position(|r| *r == rhythm).unwrap_or_else(|| {
            self.rhythms.push(rhythm);
            self.rhythms.len() - 1
        });
        let mut notes = Vec::new();
        if !beat.is_rest {
            for note in &beat.notes {
                let note_id = next(&mut self.note_count);
                write_note(&mut self.notes, note_id, note, strings);
                notes.push(note_id);
            }
        }

        let out = &mut self.beats;
        line!(out, "    <Beat id=\"{id}\">\n      <Dynamic>{}</Dynamic>", dynamic_name(beat.dynamic));
        if let Some(text) = beat.text.as_deref().filter(|t| !t.trim().is_empty()) {
            line!(out, "      <FreeText>{}</FreeText>", esc(text));
        }
        if let Some(chord) = chord(beat).and_then(|name| chords.get(name)) {
            line!(out, "      <Chord>{chord}</Chord>");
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
        if !notes.is_empty() {
            line!(out, "      <Notes>{}</Notes>", ids(notes));
        }
        line!(out, "    </Beat>");
        id
    }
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
        let points: Vec<_> = fx.tremolo_bar.iter().map(|p| format!("{},{},{}", p.position, p.value, u8::from(p.vibrato))).collect();
        property("WhammyBarPoints", &format!("<Points>{}</Points>", points.join(";")));
    }
    if let Some(automation) = automation {
        let field = |tag: &str, value: Option<i32>| value.map(|v| format!("<{tag}>{v}</{tag}>")).unwrap_or_default();
        let fields = [field("Tempo", automation.tempo_bpm), field("Volume", automation.volume), field("Balance", automation.balance)];
        property("BeatAutomation", &fields.concat());
    }
    out
}

fn write_note(out: &mut String, id: usize, note: &Note, strings: usize) {
    let strings = i32::try_from(strings).unwrap_or(i32::MAX);
    // Counted from the lowest string here, from the highest in the model.
    let string = if strings > 0 { strings.saturating_sub(note.string) } else { note.string.saturating_sub(1) };
    let fx = &note.effects;
    line!(out, "    <Note id=\"{id}\">\n      <Properties>");
    line!(out, "        <Property name=\"String\"><String>{string}</String></Property>");
    line!(out, "        <Property name=\"Fret\"><Fret>{}</Fret></Property>", note.fret);
    for (name, on) in [("Muted", note.is_dead), ("PalmMuted", fx.palm_mute), ("HopoOrigin", fx.hammer_on_pull_off)] {
        if on {
            line!(out, "        <Property name=\"{name}\"><Enable /></Property>");
        }
    }
    let slides = fx.slide_types.iter().fold(0, |mask, slide| mask | slide_bit(*slide));
    if slides != 0 {
        line!(out, "        <Property name=\"Slide\"><Flags>{slides}</Flags></Property>");
    }
    write_bend(out, &fx.bend_points);
    write_note_effects(out, fx);
    line!(out, "      </Properties>");

    let accidental = match note.forced_accidental {
        ForcedAccidental::None => "",
        ForcedAccidental::Sharp => "Sharp",
        ForcedAccidental::Flat => "Flat",
        ForcedAccidental::Natural => "Natural",
    };
    if !accidental.is_empty() {
        line!(out, "      <Accidental>{accidental}</Accidental>");
    }
    if note.is_tied {
        line!(out, "      <Tie destination=\"true\" />");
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
            LeftHandFinger::Thumb => 'T',
            LeftHandFinger::Index => '1',
            LeftHandFinger::Middle => '2',
            LeftHandFinger::Ring => '3',
            LeftHandFinger::Pinky => '4',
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

/// The format has four points with one middle value: a longer bend loses the points in between.
fn write_bend(out: &mut String, points: &[BendPoint]) {
    let [origin, rest @ ..] = points else { return };
    let (end, middle) = rest.split_last().unwrap_or((origin, &[]));
    line!(out, "        <Property name=\"Bended\"><Enable /></Property>");
    let mut property = |name: &str, value: i32| {
        line!(out, "        <Property name=\"Bend{name}\"><Float>{value}.0</Float></Property>");
    };
    property("OriginOffset", origin.position);
    property("OriginValue", origin.value);
    if let Some(first) = middle.first() {
        property("MiddleOffset1", first.position);
        property("MiddleValue", first.value);
    }
    if let Some(second) = middle.get(1) {
        property("MiddleOffset2", second.position);
    }
    property("DestinationOffset", end.position);
    property("DestinationValue", end.value);
}

fn write_note_effects(out: &mut String, fx: &NoteEffects) {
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
        property("HarmonicType", format!("<HType>{name}</HType>"));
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

fn dynamic_name(dynamic: i32) -> &'static str {
    match dynamic {
        ..=23 => "PPP",
        24..=39 => "PP",
        40..=55 => "P",
        56..=71 => "MP",
        72..=87 => "MF",
        88..=103 => "F",
        104..=119 => "FF",
        _ => "FFF",
    }
}
