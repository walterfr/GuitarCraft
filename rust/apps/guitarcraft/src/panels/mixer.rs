//! The mix: mute, solo and volume (0-150 %) per track, as the player takes them. The track bar shows and changes it.

use guitarcraft_playback::TrackMixState;

const DEFAULT_VOLUME: i32 = 100;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct TrackMix {
    pub muted: bool,
    pub solo: bool,
    /// Percent of the track's own level.
    pub volume: i32,
}

impl Default for TrackMix {
    fn default() -> Self {
        Self { muted: false, solo: false, volume: DEFAULT_VOLUME }
    }
}

/// The mix of every track, by track index.
#[derive(Default)]
pub struct Mix {
    tracks: Vec<TrackMix>,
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
        let mut state = TrackMixState::default();
        for (i, t) in (0..).zip(&self.tracks) {
            if t.muted {
                state.muted_tracks.insert(i);
            }
            if t.solo {
                state.solo_tracks.insert(i);
            }
            if t.volume != DEFAULT_VOLUME {
                state.track_volumes.insert(i, t.volume as f32 / 100.0);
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
        let state = mix.state();
        assert!(!state.is_audible(0) && !state.is_audible(2));
        assert!((state.effective_gain(1) - 1.5).abs() < 1e-6);
        assert_eq!(Mix { tracks: vec![TrackMix::default(); 2] }.state(), TrackMixState::default());
    }
}
