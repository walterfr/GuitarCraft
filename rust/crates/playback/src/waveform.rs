//! RIFF/WAVE PCM waveform peak extractor: uncompressed PCM (8-bit unsigned, 16/24-bit signed LE) of any channel
//! count, downsampled into normalized `0..=1` frame-peak buckets.

const WAVE_FORMAT_PCM: u16 = 1;
const WAVE_FORMAT_EXTENSIBLE: u16 = 0xFFFE;

struct Format {
    channels: usize,
    bits_per_sample: usize,
}

/// Peak per bucket; empty for anything that is not parseable 8/16/24-bit PCM WAV or a non-positive `bucket_count`.
pub fn extract_peaks(wav: &[u8], bucket_count: usize) -> Vec<f32> {
    peaks(wav, bucket_count).unwrap_or_default()
}

fn peaks(wav: &[u8], bucket_count: usize) -> Option<Vec<f32>> {
    if bucket_count == 0 || wav.len() < 12 || wav.get(0..4)? != b"RIFF" || wav.get(8..12)? != b"WAVE" {
        return None;
    }
    let (format, data) = find_chunks(wav)?;
    let bytes_per_sample = format.bits_per_sample / 8;
    let frame_stride = format.channels.checked_mul(bytes_per_sample)?;
    let total_frames = data.len().checked_div(frame_stride).filter(|&n| n > 0)?;
    let peak_at = |frame: usize| frame_peak(data.get(frame * frame_stride..)?, &format, bytes_per_sample);

    (0..bucket_count)
        .map(|bucket| {
            let start = bucket * total_frames / bucket_count;
            if total_frames >= bucket_count {
                let end = ((bucket + 1) * total_frames / bucket_count).clamp(start + 1, total_frames);
                (start..end).try_fold(0.0_f32, |peak, frame| Some(peak.max(peak_at(frame)?)))
            } else {
                peak_at(start.min(total_frames - 1))
            }
        })
        .collect()
}

/// Locates the `fmt ` (PCM only) and first `data` chunk; the data slice is clamped to the file length.
fn find_chunks(wav: &[u8]) -> Option<(Format, &[u8])> {
    let mut format = None;
    let mut data = None;
    let mut offset = 12_usize;
    while offset.checked_add(8)? <= wav.len() && !(format.is_some() && data.is_some()) {
        let tag = wav.get(offset..offset + 4)?;
        let size = usize::try_from(read_u32(wav, offset + 4)?).ok()?;
        let payload_start = offset + 8;
        let payload = wav.get(payload_start..payload_start.saturating_add(size).min(wav.len()))?;
        if tag == b"fmt " {
            format = Some(parse_fmt(payload)?);
        } else if tag == b"data" && data.is_none() {
            data = Some(payload);
        }
        offset = payload_start.checked_add(size)?.checked_add(size & 1)?;
    }
    Some((format?, data?))
}

fn parse_fmt(payload: &[u8]) -> Option<Format> {
    let audio_format = read_u16(payload, 0)?;
    let is_pcm = match audio_format {
        WAVE_FORMAT_PCM => true,
        WAVE_FORMAT_EXTENSIBLE if payload.len() >= 40 => read_u16(payload, 24)? == WAVE_FORMAT_PCM,
        _ => false,
    };
    let channels = usize::from(read_u16(payload, 2)?);
    let bits_per_sample = usize::from(read_u16(payload, 14)?);
    (is_pcm && channels > 0 && matches!(bits_per_sample, 8 | 16 | 24)).then_some(Format { channels, bits_per_sample })
}

/// Loudest channel of the frame starting at `frame[0]`, normalized to `0..=1`.
fn frame_peak(frame: &[u8], format: &Format, bytes_per_sample: usize) -> Option<f32> {
    let mut max_peak = 0.0_f32;
    for ch in 0..format.channels {
        let s = frame.get(ch * bytes_per_sample..(ch + 1) * bytes_per_sample)?;
        let amp = match *s {
            [b] => ((i32::from(b) - 128).abs() as f32 / 128.0).clamp(0.0, 1.0),
            [lo, hi] => (i32::from(i16::from_le_bytes([lo, hi])).abs() as f32 / 32768.0).clamp(0.0, 1.0),
            [b0, b1, b2] => {
                // Sign-extend the 24-bit sample.
                let sample = (i32::from(b2 as i8) << 16) | (i32::from(b1) << 8) | i32::from(b0);
                (sample.abs() as f32 / 8_388_608.0).clamp(0.0, 1.0)
            }
            _ => 0.0,
        };
        max_peak = max_peak.max(amp);
    }
    Some(max_peak)
}

fn read_u16(bytes: &[u8], offset: usize) -> Option<u16> {
    Some(u16::from_le_bytes(bytes.get(offset..offset + 2)?.try_into().ok()?))
}

fn read_u32(bytes: &[u8], offset: usize) -> Option<u32> {
    Some(u32::from_le_bytes(bytes.get(offset..offset + 4)?.try_into().ok()?))
}
