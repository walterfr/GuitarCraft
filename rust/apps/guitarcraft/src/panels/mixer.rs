//! The mix: mute, solo, volume (0-150 %) and pan per track, then the master, as the player takes them. The track bar shows and
//! changes it.

use guitarcraft_playback::{MasterMix, TrackMixState};

const DEFAULT_VOLUME: i32 = 100;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct TrackMix {
    pub muted: bool,
    pub solo: bool,
    /// Percent of the track's own level.
    pub volume: i32,
    /// Percent of the way to the left (below 0) or the right.
    pub pan: i32,
}

impl Default for TrackMix {
    fn default() -> Self {
        Self { muted: false, solo: false, volume: DEFAULT_VOLUME, pan: 0 }
    }
}

/// The volume (0-100 %) and the balance (as a pan) of all tracks together.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Master {
    pub volume: i32,
    pub balance: i32,
}

impl Default for Master {
    fn default() -> Self {
        Self { volume: DEFAULT_VOLUME, balance: 0 }
    }
}

/// The mix of every track, by track index, and the master.
#[derive(Default)]
pub struct Mix {
    tracks: Vec<TrackMix>,
    pub master: Master,
}

impl Mix {
    /// At least one entry per track: new tracks start unmuted at 100 %. Entries past the end wait for [`Self::follow`].
    pub fn sync(&mut self, tracks: usize) {
        self.tracks.resize(tracks.max(self.tracks.len()), TrackMix::default());
    }

    /// Moves every entry with its track, after tracks were added, deleted or moved: `sources` says where each was.
    pub fn follow(&mut self, sources: &[Option<usize>]) {
        self.tracks = sources.iter().map(|s| s.and_then(|i| self.tracks.get(i)).copied().unwrap_or_default()).collect();
    }

    pub fn state(&self) -> TrackMixState {
        let part = |percent: i32| percent as f32 / 100.0;
        let master = MasterMix { volume: part(self.master.volume), balance: part(self.master.balance) };
        let mut state = TrackMixState { master, ..TrackMixState::default() };
        for (i, t) in (0..).zip(&self.tracks) {
            if t.muted {
                state.muted_tracks.insert(i);
            }
            if t.solo {
                state.solo_tracks.insert(i);
            }
            if t.volume != DEFAULT_VOLUME {
                state.track_volumes.insert(i, part(t.volume));
            }
            if t.pan != 0 {
                state.track_pans.insert(i, part(t.pan));
            }
        }
        state
    }

    /// The entry of every track, to show and change.
    pub fn rows(&mut self, tracks: usize) -> &mut [TrackMix] {
        self.sync(tracks);
        &mut self.tracks
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn solo_silences_the_others_and_volume_scales_the_rest() {
        let mut mix = Mix::default();
        mix.sync(3);
        mix.tracks[0].muted = true;
        mix.tracks[1].solo = true;
        mix.tracks[1].volume = 150;
        mix.tracks[2].pan = -50;
        mix.master.volume = 40;
        let state = mix.state();
        assert!(!state.is_audible(0) && !state.is_audible(2));
        assert!((state.effective_gain(1) - 1.5).abs() < 1e-6);
        assert!((state.pan(2) + 0.5).abs() < 1e-6 && state.pan(1) == 0.0);
        assert!((state.master.volume - 0.4).abs() < 1e-6);
        assert_eq!(Mix { tracks: vec![TrackMix::default(); 2], ..Mix::default() }.state(), TrackMixState::default());
    }
}
