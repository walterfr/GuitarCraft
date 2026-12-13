//! Ported from `WavWaveformAnalyzerTest`; the rendered-score inputs are replaced by hand-built WAV bytes.
use guitarcraft_playback::extract_peaks;
use std::f64::consts::PI;

const DEFAULT_BUCKETS: usize = 160;

fn build_pcm_wav(channels: u16, bits_per_sample: u16, payload: &[u8], with_junk_chunk: bool) -> Vec<u8> {
    let mut out = b"RIFF\0\0\0\0WAVE".to_vec();
    if with_junk_chunk {
        out.extend_from_slice(b"JUNK");
        out.extend_from_slice(&4_u32.to_le_bytes());
        out.extend_from_slice(&0_u32.to_le_bytes());
    }
    let block_align = channels * (bits_per_sample / 8);
    out.extend_from_slice(b"fmt ");
    out.extend_from_slice(&16_u32.to_le_bytes());
    out.extend_from_slice(&1_u16.to_le_bytes());
    out.extend_from_slice(&channels.to_le_bytes());
    out.extend_from_slice(&44100_u32.to_le_bytes());
    out.extend_from_slice(&(44100 * u32::from(block_align)).to_le_bytes());
    out.extend_from_slice(&block_align.to_le_bytes());
    out.extend_from_slice(&bits_per_sample.to_le_bytes());
    out.extend_from_slice(b"data");
    out.extend_from_slice(&u32::try_from(payload.len()).unwrap_or(0).to_le_bytes());
    out.extend_from_slice(payload);
    let riff_size = u32::try_from(out.len() - 8).unwrap_or(0);
    out[4..8].copy_from_slice(&riff_size.to_le_bytes());
    out
}

/// 16-bit mono sine of the given peak amplitude (0..1) with `frames` samples.
fn sine_wav(amplitude: f64, frames: usize) -> Vec<u8> {
    let payload: Vec<u8> =
        (0..frames).flat_map(|i| (((amplitude * 32767.0) * (2.0 * PI * 440.0 * i as f64 / 44100.0).sin()) as i16).to_le_bytes()).collect();
    build_pcm_wav(1, 16, &payload, false)
}

#[test]
fn invalid_and_empty_bytes_return_empty_list() {
    assert!(extract_peaks(&[], DEFAULT_BUCKETS).is_empty());
    assert!(extract_peaks(&[1, 2, 3, 4], DEFAULT_BUCKETS).is_empty());
    assert!(extract_peaks(b"NOT_A_WAV_FILE_DATA_123456", DEFAULT_BUCKETS).is_empty());

    // RIFF header without WAVE
    let mut non_wave = vec![0_u8; 44];
    non_wave[..4].copy_from_slice(b"RIFF");
    non_wave[8..12].copy_from_slice(b"AVI ");
    assert!(extract_peaks(&non_wave, DEFAULT_BUCKETS).is_empty());

    // Non-positive bucket count
    assert!(extract_peaks(&build_pcm_wav(1, 16, &[0; 64], false), 0).is_empty());
}

#[test]
fn peaks_are_normalized_and_follow_the_signal_level() {
    let peaks = extract_peaks(&sine_wav(0.5, 22050), 64);
    assert_eq!(peaks.len(), 64);
    assert!(peaks.iter().all(|p| (0.0..=1.0).contains(p)), "all peaks must be normalized in 0..1");
    let max = peaks.iter().fold(0.0_f32, |m, &p| m.max(p));
    assert!((0.49..=0.51).contains(&max), "max peak {max}");

    let silent = extract_peaks(&build_pcm_wav(1, 16, &vec![0; 4096], false), 64);
    assert_eq!(silent.len(), 64);
    assert!(silent.iter().all(|&p| p == 0.0), "silent WAV must produce all-zero peaks");
}

#[test]
fn a_peak_lands_in_its_own_bucket_and_fewer_frames_than_buckets_still_fill_all() {
    // 100 frames, one loud sample at frame 95 (inside the last bucket, not at its start) -> only that bucket is non-zero.
    let mut payload = vec![0_u8; 200];
    payload[190..192].copy_from_slice(&i16::MIN.to_le_bytes());
    let peaks = extract_peaks(&build_pcm_wav(1, 16, &payload, false), 10);
    assert_eq!(peaks.iter().position(|&p| p > 0.0), Some(9));
    assert_eq!(peaks.iter().filter(|&&p| p > 0.0).count(), 1);
    assert_eq!(peaks[9], 1.0);

    // 4 frames into 8 buckets: every bucket picks a frame.
    let few = extract_peaks(&build_pcm_wav(1, 16, &[0, 0, 0, 0x40, 0, 0, 0, 0x80], false), 8);
    assert_eq!(few.len(), 8);
    assert_eq!(few[2], 0.5);
    assert_eq!(few[3], 0.5);
    assert_eq!(few[7], 1.0);
}

#[test]
fn supports_8_bit_and_24_bit_pcm_across_extra_chunks() {
    // 8-bit unsigned mono: 128 = silence (0), 255 = ~0.992, 0 = 1.0
    let wav8 = build_pcm_wav(1, 8, &[128, 128, 255, 0], true);
    let peaks8 = extract_peaks(&wav8, 2);
    assert_eq!(peaks8.len(), 2);
    assert_eq!(peaks8[0], 0.0);
    assert!(peaks8[1] > 0.99);

    // 24-bit signed LE stereo: frame 0 silent, frame 1 half-scale (-4194304 = 0xC00000)
    let pcm24 = [0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0xC0];
    let peaks24 = extract_peaks(&build_pcm_wav(2, 24, &pcm24, false), 2);
    assert_eq!(peaks24.len(), 2);
    assert_eq!(peaks24[0], 0.0);
    assert!((0.49..=0.51).contains(&peaks24[1]));
}

#[test]
fn odd_sized_chunks_are_padded_to_even_before_the_next_chunk() {
    let wav = build_pcm_wav(1, 16, &[0, 0x40], false);
    let mut padded = wav[..12].to_vec();
    padded.extend_from_slice(b"JUNK\x03\0\0\0abc\0");
    padded.extend_from_slice(&wav[12..]);
    assert_eq!(extract_peaks(&padded, 1), [0.5]);
}

#[test]
fn hostile_wav_bytes_yield_empty_without_panicking() {
    let wav = build_pcm_wav(2, 16, &[0x10; 256], true);
    // Every truncation point.
    for len in 0..wav.len() {
        let peaks = extract_peaks(&wav[..len], 8);
        assert!(peaks.is_empty() || peaks.len() == 8, "len {len}");
    }
    // Data chunk claiming more than the file holds is clamped to the file.
    let mut oversize = wav.clone();
    let data_size_at = oversize.len() - 256 - 4;
    oversize[data_size_at..data_size_at + 4].copy_from_slice(&u32::MAX.to_le_bytes());
    assert_eq!(extract_peaks(&oversize, 8).len(), 8);
    // Huge junk-chunk size, odd chunk size, fmt too short, zero channels, unsupported depth, non-PCM format.
    let mut huge = wav.clone();
    huge[16..20].copy_from_slice(&u32::MAX.to_le_bytes());
    assert!(extract_peaks(&huge, 8).is_empty());
    let mut odd = wav.clone();
    odd[16..20].copy_from_slice(&3_u32.to_le_bytes());
    assert!(extract_peaks(&odd, 8).len() <= 8);
    let fmt_at = wav.windows(4).position(|w| w == b"fmt ").unwrap_or(0);
    let mut short_fmt = wav.clone();
    short_fmt[fmt_at + 4..fmt_at + 8].copy_from_slice(&8_u32.to_le_bytes());
    assert!(extract_peaks(&short_fmt, 8).is_empty());
    for (offset, value) in [(10_usize, 0_u16), (22, 0), (22, 32), (8, 3)] {
        let mut bad = wav.clone();
        bad[fmt_at + offset..fmt_at + offset + 2].copy_from_slice(&value.to_le_bytes());
        assert!(extract_peaks(&bad, 8).is_empty(), "fmt+{offset}={value}");
    }
}
