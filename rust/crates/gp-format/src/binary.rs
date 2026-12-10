//! GP3, GP4 and GP5 binaries. The versions share most records; `Version` selects the differences.

use std::collections::BTreeSet;

use guitarcraft_model::{
    Bar, Beat, BeatEffects, BendPoint, BrushDirection, Duration, GraceNote, HarmonicType, LeftHandFinger, LyricLine, Marker, MasterBar, MidiChannel,
    Note, NoteEffects, PickStroke, RightHandFinger, Score, SlideType, TimeSignature, Track, TripletFeel, Tuplet, Voice,
};

use crate::reader::Reader;
use crate::{Error, Result};

const HEADER_PREFIX: &str = "FICHIER GUITAR PRO v";
const MIDI_CHANNELS: usize = 64;
const DEFAULT_DYNAMIC: i32 = 95;

#[derive(Clone, Copy, PartialEq, Eq, PartialOrd, Ord)]
enum Version {
    Gp3,
    Gp4,
    Gp500,
    Gp510,
}

impl Version {
    fn from_header(header: &str) -> Result<(Self, &str)> {
        let unsupported = || Error::UnsupportedHeader(header.to_owned());
        let number = header.strip_prefix(HEADER_PREFIX).ok_or_else(unsupported)?;
        let version = match number.get(..2) {
            Some("3.") => Self::Gp3,
            Some("4.") => Self::Gp4,
            Some("5.") if number.trim().parse().unwrap_or(5.0) >= 5.1 => Self::Gp510,
            Some("5.") => Self::Gp500,
            _ => return Err(unsupported()),
        };
        Ok((version, number))
    }

    fn is_v5(self) -> bool {
        self >= Self::Gp500
    }
}

/// A score with what a caller needs to tell whether the file was read in full.
#[derive(Clone, Debug)]
pub struct BinaryScore {
    pub score: Score,
    /// Version number as written in the header, e.g. `5.10`.
    pub version: String,
    /// Bytes left after the score: 0 for a well-formed file.
    pub remaining: usize,
}

pub fn read_binary(bytes: &[u8]) -> Result<BinaryScore> {
    let mut r = Reader::new(bytes);
    let header = r.byte_size_string(30)?;
    let (version, number) = Version::from_header(&header)?;
    let score = Parser { r: &mut r, v: version }.score()?;
    Ok(BinaryScore { score, version: number.to_owned(), remaining: r.remaining() })
}

struct Parser<'r, 'a> {
    r: &'r mut Reader<'a>,
    v: Version,
}

impl Parser<'_, '_> {
    fn score(&mut self) -> Result<Score> {
        let mut score = Score {
            title: self.r.int_byte_size_string()?,
            subtitle: self.r.int_byte_size_string()?,
            artist: self.r.int_byte_size_string()?,
            album: self.r.int_byte_size_string()?,
            words: if self.v.is_v5() { self.r.int_byte_size_string()? } else { String::new() },
            music: self.r.int_byte_size_string()?,
            copyright: self.r.int_byte_size_string()?,
            tab_author: self.r.int_byte_size_string()?,
            instructions: self.r.int_byte_size_string()?,
            ..Score::default()
        };
        for _ in 0..self.r.count()? {
            score.notices.push(self.r.int_byte_size_string()?);
        }

        // Before GP5 one flag sets the feel of the whole score; GP5 stores it per bar.
        let triplet_feel = if !self.v.is_v5() && self.r.bool()? { TripletFeel::Eighth } else { TripletFeel::None };
        let (lyric_track, lyrics) = if self.v >= Version::Gp4 { self.lyrics()? } else { (0, Vec::new()) };

        if self.v == Version::Gp510 {
            self.r.skip(4 + 4 + 11)?; // master volume, master reverb, master EQ
        }
        if self.v.is_v5() {
            self.r.skip(7 * 4 + 2)?; // page setup
            for _ in 0..10 {
                self.r.int_byte_size_string()?;
            }
            score.tempo_name = self.r.int_byte_size_string()?;
        }
        score.tempo = self.r.i32()?;
        let key = self.key_signature()?;

        for _ in 0..MIDI_CHANNELS {
            score.midi_channels.push(self.midi_channel()?);
        }
        if self.v.is_v5() {
            self.r.skip(19 * 2 + 4)?; // directions, master reverb
        }

        let bar_count = self.r.count()?;
        let track_count = self.r.count()?;
        for index in 0..bar_count {
            let bar = self.master_bar(index, score.master_bars.last(), key, triplet_feel)?;
            score.master_bars.push(bar);
        }
        for index in 0..track_count {
            let mut track = self.track(index)?;
            if track.index == lyric_track.wrapping_sub(1) {
                track.lyrics.clone_from(&lyrics);
            }
            score.tracks.push(track);
        }
        match self.v {
            Version::Gp500 => self.r.skip(2)?,
            Version::Gp510 => self.r.skip(1)?,
            Version::Gp3 | Version::Gp4 => {}
        }

        self.bars(&mut score)?;

        // GP3/GP4 files end with a 4-byte zero trailer, which some writers leave out.
        if !self.v.is_v5() && self.r.remaining() == 4 && self.r.i32()? != 0 {
            return Err(Error::Corrupt("non-zero trailer"));
        }
        Ok(score)
    }

    fn lyrics(&mut self) -> Result<(i32, Vec<LyricLine>)> {
        let track = self.r.i32()?; // 1-based, 0 = none
        let mut lines = Vec::new();
        for _ in 0..5 {
            let line = LyricLine { start_bar: self.r.i32()?.wrapping_sub(1), text: self.r.int_size_string()? };
            if !line.text.trim().is_empty() {
                lines.push(line);
            }
        }
        Ok((track, lines))
    }

    fn key_signature(&mut self) -> Result<i32> {
        match self.v {
            Version::Gp3 => self.r.i32(),
            Version::Gp4 => {
                let key = self.r.i32()?;
                self.r.skip(1)?; // octave
                Ok(key)
            }
            Version::Gp500 | Version::Gp510 => {
                if self.v == Version::Gp510 {
                    self.r.skip(1)?; // hide tempo
                }
                let key = self.r.i8()?;
                self.r.skip(4)?; // octave
                Ok(key)
            }
        }
    }

    fn midi_channel(&mut self) -> Result<MidiChannel> {
        let channel = MidiChannel {
            instrument: self.r.i32()?,
            volume: self.r.u8()?.into(),
            balance: self.r.u8()?.into(),
            chorus: self.r.u8()?.into(),
            reverb: self.r.u8()?.into(),
            phaser: self.r.u8()?.into(),
            tremolo: self.r.u8()?.into(),
        };
        self.r.skip(2)?;
        Ok(channel)
    }

    fn master_bar(&mut self, index: usize, previous: Option<&MasterBar>, initial_key: i32, score_feel: TripletFeel) -> Result<MasterBar> {
        if self.v.is_v5() && index > 0 {
            self.r.skip(1)?;
        }
        let flags = self.r.u8()?;
        let mut time = previous.map_or(TimeSignature { numerator: 4, denominator: 4 }, |p| p.time_signature);
        let mut key = previous.map_or(initial_key, |p| p.key_signature);
        if flags & 0x01 != 0 {
            time.numerator = self.r.i8()?;
        }
        if flags & 0x02 != 0 {
            time.denominator = self.r.i8()?;
        }
        let repeat_count = if flags & 0x08 != 0 { self.r.i8()? } else { 0 };
        // GP5 swapped the order of the alternate ending and the marker.
        let mut ending = 0;
        if flags & 0x10 != 0 && !self.v.is_v5() {
            ending = self.r.u8()?;
        }
        let marker = if flags & 0x20 != 0 { Some(Marker { title: self.r.int_byte_size_string()?, color_rgb: self.r.color_rgb()? }) } else { None };
        if flags & 0x10 != 0 && self.v.is_v5() {
            ending = self.r.u8()?;
        }
        if flags & 0x40 != 0 {
            key = self.r.i8()?;
            self.r.skip(1)?; // minor/major mode
        }
        let triplet_feel = if self.v.is_v5() { self.bar_triplet_feel(flags)? } else { score_feel };

        Ok(MasterBar {
            index: to_i32(index)?,
            time_signature: time,
            key_signature: key,
            is_repeat_start: flags & 0x04 != 0,
            repeat_count,
            alternate_ending_mask: ending.into(),
            is_double_bar: flags & 0x80 != 0,
            marker,
            triplet_feel,
            ..MasterBar::default()
        })
    }

    fn bar_triplet_feel(&mut self, flags: u8) -> Result<TripletFeel> {
        if flags & 0x03 != 0 {
            self.r.skip(4)?; // beam pattern
        }
        if flags & 0x10 == 0 {
            self.r.skip(1)?;
        }
        Ok(match self.r.u8()? {
            1 => TripletFeel::Eighth,
            2 => TripletFeel::Sixteenth,
            _ => TripletFeel::None,
        })
    }

    fn track(&mut self, index: usize) -> Result<Track> {
        if self.v == Version::Gp500 || (self.v == Version::Gp510 && index == 0) {
            self.r.skip(1)?;
        }
        let flags = self.r.u8()?;
        let name = self.r.byte_size_string(40)?;
        let string_count = usize::try_from(self.r.i32()?).unwrap_or(0);
        let mut strings = Vec::with_capacity(7);
        for _ in 0..7 {
            strings.push(self.r.i32()?);
        }
        strings.truncate(string_count);
        let track = Track {
            index: to_i32(index)?,
            name,
            is_percussion: flags & 0x01 != 0,
            strings,
            port: self.r.i32()?,
            channel: self.r.i32()?,
            effect_channel: self.r.i32()?,
            fret_count: self.r.i32()?,
            capo: self.r.i32()?,
            color_rgb: self.r.color_rgb()?,
            ..Track::default()
        };
        if self.v.is_v5() {
            self.r.skip(2 + 3 + 3 * 4 + 12)?; // flags, accentuation, bank, humanize, padding
            self.r.skip(3 * 4)?; // RSE instrument, unknown, sound bank
        }
        match self.v {
            Version::Gp500 => self.r.skip(2 + 1)?, // effect number
            Version::Gp510 => {
                self.r.skip(4 + 4)?; // effect number, EQ
                self.r.int_byte_size_string()?; // effect name
                self.r.int_byte_size_string()?; // effect category
            }
            Version::Gp3 | Version::Gp4 => {}
        }
        Ok(track)
    }

    fn bars(&mut self, score: &mut Score) -> Result<()> {
        let bar_count = score.master_bars.len();
        let track_count = score.tracks.len();
        for bar in 0..bar_count {
            for (t, track) in score.tracks.iter_mut().enumerate() {
                let mut voices = vec![self.voice()?];
                if self.v.is_v5() {
                    voices.push(self.voice()?);
                    // Some GP5 writers leave out the very last line-break byte.
                    let last = bar + 1 == bar_count && t + 1 == track_count;
                    if !last || self.r.remaining() > 0 {
                        self.r.skip(1)?;
                    }
                }
                track.bars.push(Bar { master_bar_index: to_i32(bar)?, voices });
            }
        }
        Ok(())
    }

    fn voice(&mut self) -> Result<Voice> {
        let mut voice = Voice::default();
        for _ in 0..self.r.count()? {
            voice.beats.push(self.beat()?);
        }
        Ok(voice)
    }

    fn beat(&mut self) -> Result<Beat> {
        let flags = self.r.u8()?;
        let status = if flags & 0x40 != 0 { Some(self.r.u8()?) } else { None };
        let duration = Duration::from_gp_value(self.r.i8()?);
        let tuplet = if flags & 0x20 != 0 { tuplet(self.r.i32()?) } else { None };
        let chord_name = if flags & 0x02 != 0 { Some(self.chord_name()?) } else { None };
        let text = if flags & 0x04 != 0 { Some(self.r.int_byte_size_string()?) } else { None };
        let effects = if flags & 0x08 != 0 { self.beat_effects()? } else { BeatEffects::default() };
        if flags & 0x10 != 0 {
            self.skip_mix_table_change()?;
        }

        let string_flags = self.r.u8()?;
        let mut notes = Vec::new();
        for string in 1..=7 {
            if string_flags & (1 << (7 - string)) != 0 {
                notes.push(self.note(string)?);
            }
        }
        // Second GP5 flag word: 0x0800 adds a "break secondary beams" byte.
        if self.v.is_v5() && self.r.u16()? & 0x0800 != 0 {
            self.r.skip(1)?;
        }

        Ok(Beat {
            duration,
            is_dotted: flags & 0x01 != 0,
            tuplet,
            is_rest: status == Some(2),
            is_empty: status == Some(0),
            text,
            chord_name,
            dynamic: notes.first().map_or(DEFAULT_DYNAMIC, |n: &Note| n.dynamic),
            notes,
            effects,
            ..Beat::default()
        })
    }

    /// Reads past a chord diagram; the score keeps only its name.
    fn chord_name(&mut self) -> Result<String> {
        if self.r.u8()? == 0 {
            let name = self.r.int_byte_size_string()?;
            if self.r.i32()? != 0 {
                self.r.skip(6 * 4)?;
            }
            return Ok(name);
        }
        // Before the name: sharp, blank, root, type, 9/11/13, bass, tonality, added.
        // After it: blank, fifth/ninth/eleventh, first fret, frets, barre count, barres, omissions, blank, then fingerings (not in GP3).
        let (before, after) = if self.v == Version::Gp3 {
            (1 + 3 + 5 * 4 + 1, 2 + 3 * 4 + 4 + 6 * 4 + 4 + 6 * 4 + 7 + 1)
        } else {
            (1 + 3 + 3 + 2 * 4 + 1, 2 + 3 + 4 + 7 * 4 + 1 + 15 + 7 + 1 + 7 + 1)
        };
        self.r.skip(before)?;
        let name = self.r.byte_size_string(20)?;
        self.r.skip(after)?;
        Ok(name)
    }

    fn beat_effects(&mut self) -> Result<BeatEffects> {
        let f1 = self.r.u8()?;
        let f2 = if self.v == Version::Gp3 { 0 } else { self.r.u8()? };
        // GP3 has a second vibrato bit.
        let vibrato_mask = if self.v == Version::Gp3 { 0x03 } else { 0x02 };
        let mut effects =
            BeatEffects { vibrato: f1 & vibrato_mask != 0, fade_in: f1 & 0x10 != 0, has_rasgueado: f2 & 0x01 != 0, ..BeatEffects::default() };

        if f1 & 0x20 != 0 {
            let kind = self.r.u8()?;
            effects.tapping = kind == 1;
            effects.slap = kind == 2;
            effects.pop = kind == 3;
            if self.v == Version::Gp3 {
                let value = self.r.i32()?;
                if kind == 0 {
                    effects.tremolo_bar = vec![BendPoint { position: 0, value, vibrato: false }];
                }
            }
        }
        if f2 & 0x04 != 0 {
            effects.tremolo_bar = self.bend_points()?;
        }
        if f1 & 0x40 != 0 {
            let down = self.r.u8()?;
            let up = self.r.u8()?;
            match (down, up) {
                (0, 0) => effects.arpeggio = true,
                (0, _) => effects.brush_direction = BrushDirection::Up,
                _ => effects.brush_direction = BrushDirection::Down,
            }
        }
        if f2 & 0x02 != 0 {
            effects.pick_stroke = match self.r.u8()? {
                1 => PickStroke::Up,
                2 => PickStroke::Down,
                _ => PickStroke::None,
            };
        }
        Ok(effects)
    }

    fn skip_mix_table_change(&mut self) -> Result<()> {
        self.r.skip(1)?; // instrument
        if self.v.is_v5() {
            self.r.skip(16)?; // RSE instrument
        }
        // Volume, balance, chorus, reverb, phaser, tremolo: each one that changes (>= 0) has a transition byte later.
        let mut transitions = 0;
        for _ in 0..6 {
            if self.r.i8()? >= 0 {
                transitions += 1;
            }
        }
        if self.v.is_v5() {
            self.r.int_byte_size_string()?; // tempo name
        }
        if self.r.i32()? >= 0 {
            transitions += 1;
            if self.v == Version::Gp510 {
                transitions += 1; // hide tempo
            }
        }
        self.r.skip(transitions)?;
        if self.v >= Version::Gp4 {
            self.r.skip(1)?; // apply to all tracks
        }
        if self.v.is_v5() {
            self.r.skip(1)?; // wah
        }
        if self.v == Version::Gp510 {
            self.r.int_byte_size_string()?; // RSE effect name
            self.r.int_byte_size_string()?; // RSE effect category
        }
        Ok(())
    }

    fn note(&mut self, string: i32) -> Result<Note> {
        let flags = self.r.u8()?;
        let kind = if flags & 0x20 != 0 { self.r.u8()? } else { 1 };
        if flags & 0x01 != 0 && !self.v.is_v5() {
            self.r.skip(2)?; // time-independent duration and tuplet
        }
        let velocity = if flags & 0x10 != 0 { self.r.i8()? } else { 6 };
        let fret = if flags & 0x20 != 0 { self.r.i8()? } else { 0 };
        let (left_finger, right_finger) = if flags & 0x80 != 0 { self.fingering()? } else { (None, None) };
        if self.v.is_v5() {
            if flags & 0x01 != 0 {
                self.r.skip(8)?; // duration percent
            }
            self.r.skip(1)?; // swap accidentals
        }
        let effects = if flags & 0x08 != 0 { self.note_effects()? } else { NoteEffects::default() };

        Ok(Note {
            string,
            fret,
            is_tied: kind == 2,
            is_dead: kind == 3,
            is_ghost: flags & 0x04 != 0,
            dynamic: (15 + velocity * 16).clamp(15, 127),
            effects: NoteEffects { accent: flags & 0x40 != 0, heavy_accent: flags & 0x02 != 0, left_finger, right_finger, ..effects },
            ..Note::default()
        })
    }

    /// One byte per hand: -1 = none, 0..=4 = thumb to little finger.
    fn fingering(&mut self) -> Result<(Option<LeftHandFinger>, Option<RightHandFinger>)> {
        use {LeftHandFinger as L, RightHandFinger as R};
        let left = usize::from(self.r.u8()?);
        let right = usize::from(self.r.u8()?);
        Ok(([L::Thumb, L::Index, L::Middle, L::Ring, L::Pinky].get(left).copied(), [R::P, R::I, R::M, R::A, R::C].get(right).copied()))
    }

    fn note_effects(&mut self) -> Result<NoteEffects> {
        let f1 = self.r.u8()?;
        let f2 = if self.v == Version::Gp3 { 0 } else { self.r.u8()? };
        let mut effects = NoteEffects {
            hammer_on_pull_off: f1 & 0x02 != 0,
            let_ring: f1 & 0x08 != 0,
            staccato: f2 & 0x01 != 0,
            palm_mute: f2 & 0x02 != 0,
            vibrato: f2 & 0x40 != 0,
            ..NoteEffects::default()
        };
        if f1 & 0x01 != 0 {
            effects.bend_points = self.bend_points()?;
        }
        if f1 & 0x10 != 0 {
            effects.grace_note = Some(self.grace_note()?);
        }
        if f2 & 0x04 != 0 {
            effects.tremolo_picking = Some(match self.r.u8()? {
                2 => Duration::Sixteenth,
                3 => Duration::ThirtySecond,
                _ => Duration::Eighth,
            });
        }
        if self.v == Version::Gp3 && f1 & 0x04 != 0 {
            effects.slide_types = [SlideType::Shift].into();
        }
        if f2 & 0x08 != 0 {
            effects.slide_types = self.slides()?;
        }
        if f2 & 0x10 != 0 {
            effects.harmonic = Some(self.harmonic()?);
        }
        if f2 & 0x20 != 0 {
            effects.trill_fret = Some(self.r.u8()?.into());
            self.r.skip(1)?; // period
        }
        Ok(effects)
    }

    /// GP4 stores one slide as a number, GP5 a bit mask.
    fn slides(&mut self) -> Result<BTreeSet<SlideType>> {
        use SlideType::{InAbove, InBelow, Legato, OutDown, OutUp, Shift};
        if self.v.is_v5() {
            let mask = self.r.u8()?;
            let bits = [(0x01, Shift), (0x02, Legato), (0x04, OutDown), (0x08, OutUp), (0x10, InBelow), (0x20, InAbove)];
            return Ok(bits.into_iter().filter(|(bit, _)| mask & bit != 0).map(|(_, slide)| slide).collect());
        }
        let slide = match self.r.i8()? {
            1 => Some(Shift),
            2 => Some(Legato),
            3 => Some(OutDown),
            4 => Some(OutUp),
            -1 => Some(InBelow),
            -2 => Some(InAbove),
            _ => None,
        };
        Ok(slide.into_iter().collect())
    }

    fn harmonic(&mut self) -> Result<HarmonicType> {
        let kind = self.r.u8()?;
        Ok(match (kind, self.v.is_v5()) {
            (2, true) => {
                self.r.skip(3)?; // semitone, accidental, octave
                HarmonicType::Artificial
            }
            (3, true) => {
                self.r.skip(1)?; // tapped fret
                HarmonicType::Tapped
            }
            (3, false) => HarmonicType::Tapped,
            (4, _) => HarmonicType::Pinch,
            (5, _) => HarmonicType::Semi,
            (15 | 17 | 22, false) => HarmonicType::Artificial,
            _ => HarmonicType::Natural,
        })
    }

    fn grace_note(&mut self) -> Result<GraceNote> {
        let fret = self.r.i8()?.max(0); // -1 = dead grace note
        self.r.skip(1)?; // dynamic
        let transition = self.r.u8()?;
        let duration = match self.r.u8()? {
            1 => Duration::SixtyFourth,
            2 => Duration::ThirtySecond,
            _ => Duration::Sixteenth,
        };
        let on_beat = self.v.is_v5() && self.r.u8()? & 0x02 != 0;
        Ok(GraceNote { fret, duration, on_beat, is_slide: transition == 1, is_hopo: transition == 3 })
    }

    fn bend_points(&mut self) -> Result<Vec<BendPoint>> {
        self.r.skip(1 + 4)?; // bend type, bend value
        let mut points = Vec::new();
        for _ in 0..self.r.count()? {
            points.push(BendPoint { position: self.r.i32()?, value: self.r.i32()?, vibrato: self.r.bool()? });
        }
        Ok(points)
    }
}

fn tuplet(enters: i32) -> Option<Tuplet> {
    let times = match enters {
        3 => 2,
        5..=7 => 4,
        9..=13 => 8,
        _ => return None,
    };
    Some(Tuplet { enters, times })
}

fn to_i32(index: usize) -> Result<i32> {
    i32::try_from(index).map_err(|_| Error::Corrupt("index out of range"))
}
