//! Standard MIDI File (format 1) export (`MidiWriter.kt`): a tempo track, then one track per score track.

use std::collections::BTreeMap;

use guitarcraft_model::Score;

use crate::sequencer::{MidiEvent, SequencedScore, sequence};

/// The score as an SMF format 1 file, with the tempo changes of its beat automations.
pub fn write_midi(score: &Score) -> Vec<u8> {
    let track_names = match score.tracks.iter().map(|t| t.index).max() {
        Some(max) if max >= 0 => {
            let by_index: BTreeMap<i32, &str> = score.tracks.iter().map(|t| (t.index, t.name.as_str())).collect();
            (0..=max).map(|i| by_index.get(&i).copied().unwrap_or("").to_owned()).collect()
        }
        _ => Vec::new(),
    };
    write_midi_sequence(&sequence(score), &track_names)
}

/// A sequenced score as SMF; `track_names[i]` names the track of index `i` (empty or missing: `Track n`).
pub fn write_midi_sequence(sequence: &SequencedScore, track_names: &[String]) -> Vec<u8> {
    let mut by_track: BTreeMap<i32, Vec<&MidiEvent>> = BTreeMap::new();
    let mut tempo_changes = Vec::new();
    for event in &sequence.events {
        match event {
            MidiEvent::ProgramChange { track_index, .. }
            | MidiEvent::NoteOn { track_index, .. }
            | MidiEvent::NoteOff { track_index, .. }
            | MidiEvent::PitchBend { track_index, .. } => by_track.entry(*track_index).or_default().push(event),
            MidiEvent::TempoChange { tick, tempo_bpm, .. } => tempo_changes.push((*tick, *tempo_bpm)),
            MidiEvent::BeatMarker { .. } => {}
        }
    }
    let mut out = b"MThd".to_vec();
    out.extend(6u32.to_be_bytes());
    out.extend(1u16.to_be_bytes());
    out.extend(((1 + by_track.len()) as u16).to_be_bytes());
    out.extend((sequence.ppq.clamp(1, 0x7FFF) as u16).to_be_bytes());
    push_chunk(&mut out, &tempo_track(sequence.tempo_bpm, &mut tempo_changes));
    for (track_index, events) in &by_track {
        let name = usize::try_from(*track_index).ok().and_then(|i| track_names.get(i)).filter(|n| !n.is_empty());
        let name = name.cloned().unwrap_or_else(|| format!("Track {}", i64::from(*track_index) + 1));
        push_chunk(&mut out, &channel_track(&name, events));
    }
    out
}

fn push_chunk(out: &mut Vec<u8>, data: &[u8]) {
    out.extend(b"MTrk");
    out.extend((data.len() as u32).to_be_bytes());
    out.extend(data);
}

fn end_of_track(buf: &mut Vec<u8>) {
    write_vlq(buf, 0);
    buf.extend([0xFF, 0x2F, 0x00]);
}

fn tempo_track(tempo_bpm: i32, tempo_changes: &mut [(i64, i32)]) -> Vec<u8> {
    let mut buf = Vec::new();
    write_tempo_meta(&mut buf, 0, tempo_bpm);
    tempo_changes.sort_by_key(|&(tick, _)| tick);
    let mut prev_tick = 0i64;
    for &(tick, bpm) in tempo_changes.iter() {
        let tick = tick.max(prev_tick);
        write_tempo_meta(&mut buf, tick - prev_tick, bpm);
        prev_tick = tick;
    }
    end_of_track(&mut buf);
    buf
}

fn write_tempo_meta(buf: &mut Vec<u8>, delta: i64, bpm: i32) {
    let us_per_quarter = (60_000_000i64 / i64::from(bpm.max(1))).clamp(1, 0xFF_FFFF);
    write_vlq(buf, delta);
    buf.extend([0xFF, 0x51, 0x03]);
    buf.extend(&us_per_quarter.to_be_bytes()[5..]);
}

fn channel_track(name: &str, events: &[&MidiEvent]) -> Vec<u8> {
    let mut buf = Vec::new();
    write_vlq(&mut buf, 0);
    buf.extend([0xFF, 0x03]);
    write_vlq(&mut buf, name.len() as i64);
    buf.extend(name.as_bytes());
    let mut prev_tick = 0i64;
    for event in events {
        let tick = event.tick().max(prev_tick);
        let delta = tick - prev_tick;
        prev_tick = tick;
        let (status, first, second) = match **event {
            MidiEvent::ProgramChange { channel, program, .. } => (0xC0 | (channel & 0x0F), program.clamp(0, 127), None),
            MidiEvent::NoteOn { channel, pitch, velocity, .. } => (0x90 | (channel & 0x0F), pitch.clamp(0, 127), Some(velocity.clamp(1, 127))),
            MidiEvent::NoteOff { channel, pitch, .. } => (0x80 | (channel & 0x0F), pitch.clamp(0, 127), Some(0)),
            MidiEvent::PitchBend { channel, value, .. } => {
                let v = value.clamp(0, 16383);
                (0xE0 | (channel & 0x0F), v & 0x7F, Some((v >> 7) & 0x7F))
            }
            MidiEvent::BeatMarker { .. } | MidiEvent::TempoChange { .. } => continue,
        };
        write_vlq(&mut buf, delta);
        buf.push(status as u8);
        buf.push(first as u8);
        buf.extend(second.map(|b| b as u8));
    }
    end_of_track(&mut buf);
    buf
}

/// Variable-length quantity: 7 bits a byte, high bit set on all but the last; negative values write as 0.
fn write_vlq(buf: &mut Vec<u8>, value: i64) {
    let mut v = value.max(0) as u64;
    let mut bytes = vec![(v & 0x7F) as u8];
    v >>= 7;
    while v != 0 {
        bytes.push((v & 0x7F) as u8 | 0x80);
        v >>= 7;
    }
    buf.extend(bytes.iter().rev());
}
