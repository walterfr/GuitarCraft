//! GP3, GP4 and GP5 files from a score. Covers only what the generator produces.

use guitarcraft_model::{
    Beat, BeatEffects, BendPoint, BrushDirection, Duration, GraceNote, HarmonicType, MasterBar, Note, NoteEffects, PickStroke, Score, SlideType,
    Track, TripletFeel,
};

use crate::Dialect;

#[derive(Clone, Copy, PartialEq, Eq)]
#[allow(non_camel_case_types, reason = "version numbers")]
pub enum GpVersion {
    V3_00,
    V4_00,
    V4_06,
    V5_00,
    V5_10,
}

impl GpVersion {
    pub fn number(self) -> &'static str {
        match self {
            Self::V3_00 => "3.00",
            Self::V4_00 => "4.00",
            Self::V4_06 => "4.06",
            Self::V5_00 => "5.00",
            Self::V5_10 => "5.10",
        }
    }

    pub fn dialect(self) -> Dialect {
        match self {
            Self::V3_00 => Dialect::Gp3,
            Self::V4_00 | Self::V4_06 => Dialect::Gp4,
            Self::V5_00 | Self::V5_10 => Dialect::Gp5,
        }
    }
}

pub fn write_binary(score: &Score, version: GpVersion) -> Vec<u8> {
    let mut w = Writer { out: Vec::new(), dialect: version.dialect(), v510: version == GpVersion::V5_10 };
    w.byte_size_string(&format!("FICHIER GUITAR PRO v{}", version.number()), 30);
    w.info(score);
    w.tempo_and_key(score);
    w.channels(score);
    w.len(score.master_bars.len());
    w.len(score.tracks.len());
    let mut previous = None;
    for bar in &score.master_bars {
        w.master_bar(bar, previous);
        previous = Some(bar);
    }
    for (i, track) in score.tracks.iter().enumerate() {
        w.track(track, i);
    }
    if w.gp5() {
        w.zeros(if w.v510 { 1 } else { 2 });
    }
    w.bars(score);
    if !w.gp5() {
        w.int(0); // trailer
    }
    w.out
}

struct Writer {
    out: Vec<u8>,
    dialect: Dialect,
    v510: bool,
}

impl Writer {
    fn gp3(&self) -> bool {
        self.dialect == Dialect::Gp3
    }

    fn gp5(&self) -> bool {
        self.dialect == Dialect::Gp5
    }

    fn byte(&mut self, v: i32) {
        self.out.push(v.to_le_bytes()[0]);
    }

    fn int(&mut self, v: i32) {
        self.out.extend(v.to_le_bytes());
    }

    fn len(&mut self, v: usize) {
        self.int(i32::try_from(v).expect("small length"));
    }

    fn zeros(&mut self, n: usize) {
        self.out.resize(self.out.len() + n, 0);
    }

    fn byte_size_string(&mut self, s: &str, size: usize) {
        let mut bytes = encode(s);
        self.out.push(u8::try_from(bytes.len().min(size)).expect("short string"));
        bytes.resize(size, 0);
        self.out.extend(bytes);
    }

    fn int_byte_string(&mut self, s: &str) {
        let bytes = encode(s);
        self.len(bytes.len() + 1);
        self.out.push(u8::try_from(bytes.len()).expect("short string"));
        self.out.extend(bytes);
    }

    fn int_string(&mut self, s: &str) {
        let bytes = encode(s);
        self.len(bytes.len());
        self.out.extend(bytes);
    }

    fn color(&mut self, rgb: i32) {
        let [b, g, r, _] = rgb.to_le_bytes();
        self.out.extend([r, g, b, 0]);
    }

    fn info(&mut self, score: &Score) {
        for s in [&score.title, &score.subtitle, &score.artist, &score.album] {
            self.int_byte_string(s);
        }
        if self.gp5() {
            self.int_byte_string(&score.words);
        }
        for s in [&score.music, &score.copyright, &score.tab_author, &score.instructions] {
            self.int_byte_string(s);
        }
        self.len(score.notices.len());
        for s in &score.notices {
            self.int_byte_string(s);
        }
        if !self.gp5() {
            self.byte((score.master_bars[0].triplet_feel != TripletFeel::None).into());
        }
        if !self.gp3() {
            self.lyrics(score);
        }
    }

    fn lyrics(&mut self, score: &Score) {
        let track = score.tracks.iter().position(|t| !t.lyrics.is_empty());
        self.len(track.map_or(0, |t| t + 1));
        let lines = track.map_or(&[][..], |t| &score.tracks[t].lyrics);
        for i in 0..5 {
            let line = lines.get(i);
            self.int(line.map_or(0, |l| l.start_bar) + 1);
            self.int_string(line.map_or("", |l| &l.text));
        }
    }

    fn tempo_and_key(&mut self, score: &Score) {
        let key = score.master_bars[0].key_signature;
        if !self.gp5() {
            self.int(score.tempo);
            self.int(key);
            if !self.gp3() {
                self.byte(0); // octave
            }
            return;
        }
        if self.v510 {
            self.int(100); // master volume
            self.zeros(4 + 11); // master reverb and EQ
        }
        self.zeros(7 * 4 + 2); // page setup
        for s in [
            "%TITLE%",
            "%SUBTITLE%",
            "%ARTIST%",
            "%ALBUM%",
            "Words by %WORDS%",
            "Music by %MUSIC%",
            "Words & Music by %WORDSMUSIC%",
            "Copyright %COPYRIGHT%",
            "All rights reserved",
            "Page %N%/%P%",
        ] {
            self.int_byte_string(s);
        }
        self.int_byte_string(&score.tempo_name);
        self.int(score.tempo);
        if self.v510 {
            self.byte(0); // hide tempo
        }
        self.byte(key);
        self.int(0); // octave
    }

    fn channels(&mut self, score: &Score) {
        assert_eq!(score.midi_channels.len(), 64);
        for c in &score.midi_channels {
            self.int(c.instrument);
            for v in [c.volume, c.balance, c.chorus, c.reverb, c.phaser, c.tremolo] {
                self.byte(v);
            }
            self.zeros(2);
        }
        if self.gp5() {
            self.out.extend([0xFF; 19 * 2]); // directions: none
            self.int(0); // master reverb
        }
    }

    fn master_bar(&mut self, bar: &MasterBar, previous: Option<&MasterBar>) {
        if self.gp5() && previous.is_some() {
            self.byte(0);
        }
        let time = bar.time_signature;
        let new_numerator = previous.is_none_or(|p| p.time_signature.numerator != time.numerator);
        let new_denominator = previous.is_none_or(|p| p.time_signature.denominator != time.denominator);
        let new_key = previous.is_some_and(|p| p.key_signature != bar.key_signature);
        let ending = bar.alternate_ending_mask;
        self.byte(flags(&[
            (0x01, new_numerator),
            (0x02, new_denominator),
            (0x04, bar.is_repeat_start),
            (0x08, bar.repeat_count > 0),
            (0x10, ending != 0),
            (0x20, bar.marker.is_some()),
            (0x40, new_key),
            (0x80, bar.is_double_bar),
        ]));
        if new_numerator {
            self.byte(time.numerator);
        }
        if new_denominator {
            self.byte(time.denominator);
        }
        if bar.repeat_count > 0 {
            self.byte(bar.repeat_count);
        }
        if ending != 0 && !self.gp5() {
            self.byte(ending);
        }
        if let Some(marker) = &bar.marker {
            self.int_byte_string(&marker.title);
            self.color(marker.color_rgb);
        }
        if ending != 0 && self.gp5() {
            self.byte(ending);
        }
        if new_key {
            self.byte(bar.key_signature);
            self.byte(0);
        }
        if self.gp5() {
            if new_numerator || new_denominator {
                self.out.extend([2; 4]); // beam pattern
            }
            if ending == 0 {
                self.byte(0);
            }
            self.byte(bar.triplet_feel as i32);
        }
    }

    fn track(&mut self, track: &Track, index: usize) {
        if self.gp5() && (index == 0 || !self.v510) {
            self.byte(0);
        }
        self.byte(track.is_percussion.into());
        self.byte_size_string(&track.name, 40);
        self.len(track.strings.len());
        for i in 0..7 {
            self.int(track.strings.get(i).copied().unwrap_or(0));
        }
        for v in [track.port, track.channel, track.effect_channel, track.fret_count, track.capo] {
            self.int(v);
        }
        self.color(track.color_rgb);
        if self.gp5() {
            self.zeros(2 + 3 + 3 * 4 + 12);
            self.int(25); // RSE instrument
            self.zeros(4 + 4);
            if self.v510 {
                self.zeros(4 + 4);
                self.int_byte_string("");
                self.int_byte_string("");
            } else {
                self.zeros(3);
            }
        }
    }

    fn bars(&mut self, score: &Score) {
        for m in 0..score.master_bars.len() {
            for (t, track) in score.tracks.iter().enumerate() {
                for (v, voice) in track.bars[m].voices.iter().enumerate() {
                    self.len(voice.beats.len());
                    for (b, beat) in voice.beats.iter().enumerate() {
                        self.beat(beat, (m, t, v, b) == (3, 0, 0, 0));
                    }
                }
                if self.gp5() {
                    self.byte(0); // line break
                }
            }
        }
    }

    fn beat(&mut self, beat: &Beat, with_mix_change: bool) {
        let has_effects = beat.effects != BeatEffects::default();
        let silent = beat.is_rest || beat.is_empty;
        self.byte(flags(&[
            (0x01, beat.is_dotted),
            (0x02, beat.chord_name.is_some()),
            (0x04, beat.text.is_some()),
            (0x08, has_effects),
            (0x10, with_mix_change),
            (0x20, beat.tuplet.is_some()),
            (0x40, silent),
        ]));
        if silent {
            self.byte(if beat.is_rest { 2 } else { 0 });
        }
        self.byte(gp_value(beat.duration));
        if let Some(tuplet) = beat.tuplet {
            self.int(tuplet.enters);
        }
        if let Some(name) = &beat.chord_name {
            self.chord(name);
        }
        if let Some(text) = &beat.text {
            self.int_byte_string(text);
        }
        if has_effects {
            self.beat_effects(&beat.effects);
        }
        if with_mix_change {
            self.mix_change();
        }
        assert!(beat.notes.is_sorted_by_key(|n| n.string));
        self.byte(beat.notes.iter().map(|n| 1 << (7 - n.string)).sum());
        for note in &beat.notes {
            self.note(note);
        }
        if self.gp5() {
            self.zeros(2);
        }
    }

    fn chord(&mut self, name: &str) {
        if name.len() < 3 {
            self.byte(0);
            self.int_byte_string(name);
            self.int(0);
            return;
        }
        self.byte(1);
        self.zeros(if self.gp3() { 1 + 3 + 5 * 4 + 1 } else { 1 + 3 + 3 + 2 * 4 + 1 });
        self.byte_size_string(name, 20);
        self.zeros(if self.gp3() { 2 + 3 * 4 } else { 2 + 3 });
        self.int(1); // first fret
        for i in 0..6 {
            self.int(i % 3);
        }
        if self.gp3() {
            self.zeros(4 + 6 * 4 + 7 + 1);
        } else {
            self.int(-1); // seventh string
            self.zeros(1 + 15 + 7 + 1 + 7);
            self.byte(1); // show fingering
        }
    }

    fn bend_points(&mut self, points: &[BendPoint]) {
        self.byte(1);
        self.int(points.iter().map(|p| p.value).max().expect("bend points"));
        self.len(points.len());
        for p in points {
            self.int(p.position);
            self.int(p.value);
            self.byte(p.vibrato.into());
        }
    }

    fn beat_effects(&mut self, e: &BeatEffects) {
        let stroke = e.brush_direction != BrushDirection::None || e.arpeggio;
        let tremolo = !e.tremolo_bar.is_empty();
        let kind = if e.tapping {
            1
        } else if e.slap {
            2
        } else if e.pop {
            3
        } else {
            0
        };
        // GP3 stores the tremolo bar as one more kind.
        let has_kind = kind != 0 || (self.gp3() && tremolo);
        self.byte(flags(&[(0x02, e.vibrato), (0x10, e.fade_in), (0x20, has_kind), (0x40, stroke)]));
        if !self.gp3() {
            self.byte(flags(&[(0x01, e.has_rasgueado), (0x02, e.pick_stroke != PickStroke::None), (0x04, tremolo)]));
        }
        if has_kind {
            self.byte(kind);
            if self.gp3() {
                self.int(e.tremolo_bar.first().map_or(0, |p| p.value));
            }
        }
        if tremolo && !self.gp3() {
            self.bend_points(&e.tremolo_bar);
        }
        if stroke {
            self.byte(if e.brush_direction == BrushDirection::Down { 3 } else { 0 });
            self.byte(if e.brush_direction == BrushDirection::Up { 3 } else { 0 });
        }
        if e.pick_stroke != PickStroke::None {
            self.byte(e.pick_stroke as i32);
        }
    }

    fn mix_change(&mut self) {
        self.byte(-1); // instrument: unchanged
        if self.gp5() {
            self.zeros(16);
        }
        self.byte(80); // volume
        for _ in 0..5 {
            self.byte(-1); // the rest: unchanged
        }
        if self.gp5() {
            self.int_byte_string(""); // tempo name
        }
        self.int(140); // tempo
        self.zeros(2); // transitions of volume and tempo
        if self.v510 {
            self.byte(0); // hide tempo
        }
        if !self.gp3() {
            self.byte(0); // apply to all tracks
        }
        if self.gp5() {
            self.byte(0); // wah
        }
        if self.v510 {
            self.int_byte_string("");
            self.int_byte_string("");
        }
    }

    fn note(&mut self, note: &Note) {
        let e = &note.effects;
        let has_fingers = e.left_finger.is_some() || e.right_finger.is_some();
        let body = NoteEffects { accent: false, heavy_accent: false, left_finger: None, right_finger: None, ..e.clone() };
        let has_effects = body != NoteEffects::default();
        self.byte(flags(&[
            (0x20 | 0x10, true), // type and dynamic always present
            (0x02, e.heavy_accent),
            (0x04, note.is_ghost),
            (0x08, has_effects),
            (0x40, e.accent),
            (0x80, has_fingers),
        ]));
        self.byte(if note.is_tied {
            2
        } else if note.is_dead {
            3
        } else {
            1
        });
        self.byte((note.dynamic - 15) / 16);
        self.byte(note.fret);
        if has_fingers {
            self.byte(e.left_finger.map_or(-1, |f| f as i32));
            self.byte(e.right_finger.map_or(-1, |f| f as i32));
        }
        if self.gp5() {
            self.byte(0);
        }
        if has_effects {
            self.note_effects(&body);
        }
    }

    fn note_effects(&mut self, e: &NoteEffects) {
        let slides = !e.slide_types.is_empty();
        self.byte(flags(&[
            (0x01, !e.bend_points.is_empty()),
            (0x02, e.hammer_on_pull_off),
            (0x04, self.gp3() && slides),
            (0x08, e.let_ring),
            (0x10, e.grace_note.is_some()),
        ]));
        if !self.gp3() {
            self.byte(flags(&[
                (0x01, e.staccato),
                (0x02, e.palm_mute),
                (0x04, e.tremolo_picking.is_some()),
                (0x08, slides),
                (0x10, e.harmonic.is_some()),
                (0x20, e.trill_fret.is_some()),
                (0x40, e.vibrato),
            ]));
        }
        if !e.bend_points.is_empty() {
            self.bend_points(&e.bend_points);
        }
        if let Some(grace) = &e.grace_note {
            self.grace_note(grace);
        }
        if self.gp3() {
            return;
        }
        if let Some(speed) = e.tremolo_picking {
            self.byte(gp_value(speed));
        }
        if slides {
            self.slides(e);
        }
        if let Some(harmonic) = e.harmonic {
            self.harmonic(harmonic);
        }
        if let Some(fret) = e.trill_fret {
            self.byte(fret);
            self.byte(2);
        }
    }

    fn slides(&mut self, e: &NoteEffects) {
        let gp5 = self.gp5();
        let codes = e.slide_types.iter().map(|slide| match slide {
            SlideType::Shift => [1, 0x01],
            SlideType::Legato => [2, 0x02],
            SlideType::OutDown => [3, 0x04],
            SlideType::OutUp => [4, 0x08],
            SlideType::InBelow => [-1, 0x10],
            SlideType::InAbove => [-2, 0x20],
        });
        self.byte(codes.map(|code| code[usize::from(gp5)]).sum());
    }

    fn harmonic(&mut self, harmonic: HarmonicType) {
        match (harmonic, self.gp5()) {
            (HarmonicType::Natural, _) => self.byte(1),
            (HarmonicType::Artificial, true) => self.out.extend([2, 0, 0, 0]),
            (HarmonicType::Artificial, false) => self.byte(15),
            (HarmonicType::Tapped, true) => self.out.extend([3, 12]),
            (HarmonicType::Tapped, false) => self.byte(3),
            (HarmonicType::Pinch, _) => self.byte(4),
            (HarmonicType::Semi, _) => self.byte(5),
        }
    }

    fn grace_note(&mut self, grace: &GraceNote) {
        self.byte(grace.fret);
        self.byte(6); // dynamic
        self.byte(if grace.is_slide {
            1
        } else if grace.is_hopo {
            3
        } else {
            0
        });
        self.byte(match grace.duration {
            Duration::SixtyFourth => 1,
            Duration::ThirtySecond => 2,
            _ => 3,
        });
        if self.gp5() {
            self.byte(if grace.on_beat { 0x02 } else { 0 });
        }
    }
}

/// Inverse of `Duration::from_gp_value`.
fn gp_value(duration: Duration) -> i32 {
    duration as i32 - Duration::Quarter as i32
}

fn flags(bits: &[(i32, bool)]) -> i32 {
    bits.iter().filter(|(_, set)| *set).map(|(bit, _)| bit).sum()
}

/// Windows-1252, for the characters the fixtures use.
fn encode(s: &str) -> Vec<u8> {
    s.chars()
        .map(|c| match c {
            '–' => 0x96,
            '—' => 0x97,
            c => u8::try_from(c).expect("Latin-1 character"),
        })
        .collect()
}
