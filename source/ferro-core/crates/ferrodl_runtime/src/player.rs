use crate::audio_tap::PcmOutput;
use serde::Serialize;
use std::collections::VecDeque;
use std::fs::File;
use std::sync::Arc;
use symphonia::core::audio::{AudioBufferRef, SampleBuffer};
use symphonia::core::codecs::{Decoder, DecoderOptions, CODEC_TYPE_NULL};
use symphonia::core::errors::Error as SymphoniaError;
use symphonia::core::formats::{FormatOptions, FormatReader, SeekMode, SeekTo};
use symphonia::core::io::MediaSourceStream;
use symphonia::core::meta::MetadataOptions;
use symphonia::core::probe::Hint;
use symphonia::core::units::Time;
use thiserror::Error;

#[derive(Debug, Error)]
pub enum PlayerError {
    #[error("Failed to open file: {0}")]
    Io(#[from] std::io::Error),
    #[error("No supported audio track found")]
    NoAudioTrack,
    #[error("Symphonia error: {0}")]
    Symphonia(#[from] SymphoniaError),
}

#[derive(Debug, Clone, Serialize)]
pub struct StreamTelemetry {
    pub sample_rate: u32,
    pub channels: u16,
    pub duration_ms: u64,
    pub position_ms: u64,
    pub codec_name: String,
    pub engine: String,
}

/// Pull-based Symphonia audio player feeding 16-bit little-endian PCM bytes
/// across JNI into Android's `AudioTrack(MODE_STREAM)` (ADR-0002).
pub struct RustAudioPlayer {
    format: Box<dyn FormatReader>,
    decoder: Box<dyn Decoder>,
    track_id: u32,
    pub telemetry: StreamTelemetry,
    pcm_ring: VecDeque<u8>,
    total_decoded_frames: u64,
    pub position_ms: u64,
    pub loop_start_ms: Option<u64>,
    pub loop_end_ms: Option<u64>,
    pub loop_enabled: bool,
    /// Set for playback only; other users of the decoder want the plain samples.
    pub effects: Option<Arc<PcmOutput>>,
}

impl RustAudioPlayer {
    pub fn open(file_path: &str) -> Result<Self, PlayerError> {
        let file = File::open(file_path)?;
        let mss = MediaSourceStream::new(Box::new(file), Default::default());

        let mut hint = Hint::new();
        if let Some(ext) = std::path::Path::new(file_path)
            .extension()
            .and_then(|e| e.to_str())
        {
            hint.with_extension(ext);
        }

        let probed = symphonia::default::get_probe().format(
            &hint,
            mss,
            &FormatOptions::default(),
            &MetadataOptions::default(),
        )?;
        let format = probed.format;

        // Select a real audio track (must have a valid codec and a sample_rate).
        let track = format
            .tracks()
            .iter()
            .find(|t| {
                t.codec_params.codec != CODEC_TYPE_NULL && t.codec_params.sample_rate.is_some()
            })
            .ok_or(PlayerError::NoAudioTrack)?;

        let track_id = track.id;
        let sample_rate = track.codec_params.sample_rate.unwrap_or(44_100);
        let channels = track
            .codec_params
            .channels
            .map(|c| c.count() as u16)
            .unwrap_or(2);
        let duration_ms = track
            .codec_params
            .n_frames
            .map(|frames| (frames * 1000) / sample_rate.max(1) as u64)
            .unwrap_or(0);
        let codec_name = format!("{:?}", track.codec_params.codec);

        let decoder =
            symphonia::default::get_codecs().make(&track.codec_params, &DecoderOptions::default())?;

        Ok(Self {
            format,
            decoder,
            track_id,
            telemetry: StreamTelemetry {
                sample_rate,
                channels,
                duration_ms,
                position_ms: 0,
                codec_name,
                engine: "Rust Symphonia JNI".to_string(),
            },
            pcm_ring: VecDeque::with_capacity(65_536),
            total_decoded_frames: 0,
            position_ms: 0,
            loop_start_ms: None,
            loop_end_ms: None,
            loop_enabled: false,
            effects: None,
        })
    }

    /// Configure A-B loop range directly inside the Rust decoder loop.
    pub fn set_ab_loop(&mut self, start_ms: Option<u64>, end_ms: Option<u64>, enabled: bool) {
        self.loop_start_ms = start_ms;
        self.loop_end_ms = end_ms;
        self.loop_enabled = enabled;
    }

    pub fn seek_ms(&mut self, target_ms: u64) -> Result<(), PlayerError> {
        let seconds = target_ms / 1000;
        let frac = (target_ms % 1000) as f64 / 1000.0;
        self.format.seek(
            SeekMode::Accurate,
            SeekTo::Time {
                time: Time::new(seconds, frac),
                track_id: Some(self.track_id),
            },
        )?;
        self.decoder.reset();
        self.pcm_ring.clear();
        let sample_rate = self.telemetry.sample_rate.max(1) as u64;
        self.total_decoded_frames = (target_ms.saturating_mul(sample_rate)) / 1000;
        self.position_ms = target_ms;
        self.telemetry.position_ms = target_ms;
        Ok(())
    }

    /// Pulls up to `dest.len()` bytes of interleaved 16-bit little-endian PCM.
    /// Returns 0 on EOF.
    pub fn read_pcm_bytes(&mut self, dest: &mut [u8]) -> Result<usize, PlayerError> {
        while self.pcm_ring.len() < dest.len() {
            if self.loop_enabled {
                if let (Some(start), Some(end)) = (self.loop_start_ms, self.loop_end_ms) {
                    if end > start && self.position_ms >= end {
                        let _ = self.seek_ms(start);
                    }
                }
            }

            let packet = match self.format.next_packet() {
                Ok(p) => p,
                Err(SymphoniaError::IoError(ref e))
                    if e.kind() == std::io::ErrorKind::UnexpectedEof =>
                {
                    break;
                }
                Err(SymphoniaError::ResetRequired) => {
                    self.decoder.reset();
                    continue;
                }
                Err(e) => return Err(PlayerError::Symphonia(e)),
            };

            if packet.track_id() != self.track_id {
                continue;
            }

            let decoded = match self.decoder.decode(&packet) {
                Ok(buf) => buf,
                Err(SymphoniaError::DecodeError(_)) => continue,
                Err(e) => return Err(PlayerError::Symphonia(e)),
            };

            let frames = decoded.frames() as u64;
            self.total_decoded_frames = self.total_decoded_frames.saturating_add(frames);
            let sample_rate = self.telemetry.sample_rate.max(1) as u64;
            self.position_ms = (self.total_decoded_frames.saturating_mul(1000)) / sample_rate;
            self.telemetry.position_ms = self.position_ms;

            Self::push_audio_buffer(&mut self.pcm_ring, decoded);
        }

        let to_copy = dest.len().min(self.pcm_ring.len());
        for slot in dest.iter_mut().take(to_copy) {
            if let Some(byte) = self.pcm_ring.pop_front() {
                *slot = byte;
            }
        }
        if let Some(effects) = &self.effects {
            // SAFETY: only this player holds the output, and `&mut self` rules out a second caller.
            unsafe { effects.process(&mut dest[..to_copy]) };
        }
        Ok(to_copy)
    }

    fn push_audio_buffer(pcm_ring: &mut VecDeque<u8>, decoded: AudioBufferRef<'_>) {
        let spec = *decoded.spec();
        let duration = decoded.capacity() as u64;
        let mut sample_buf = SampleBuffer::<i16>::new(duration, spec);
        sample_buf.copy_interleaved_ref(decoded);
        for sample in sample_buf.samples() {
            let bytes = sample.to_le_bytes();
            pcm_ring.push_back(bytes[0]);
            pcm_ring.push_back(bytes[1]);
        }
    }
}

/// Extracts normalized RMS waveform bars (`0.08..=1.0`) across the entire file using Symphonia.
pub fn extract_waveform_bars(file_path: &str, bar_count: usize) -> Result<Vec<f32>, PlayerError> {
    let bars = bar_count.clamp(16, 160);
    let mut player = RustAudioPlayer::open(file_path)?;
    let mut peaks = Vec::with_capacity(bars);
    let mut chunk = vec![0u8; 4096];
    let mut all_rms: Vec<f32> = Vec::new();

    while let Ok(read) = player.read_pcm_bytes(&mut chunk) {
        if read == 0 {
            break;
        }
        let mut sum_sq: f64 = 0.0;
        let mut count: usize = 0;
        for pair in chunk[..read].chunks_exact(2) {
            let s = i16::from_le_bytes([pair[0], pair[1]]) as f64 / 32768.0;
            sum_sq += s * s;
            count += 1;
        }
        if count > 0 {
            all_rms.push((sum_sq / count as f64).sqrt() as f32);
        }
    }

    if all_rms.is_empty() {
        return Ok(vec![0.15; bars]);
    }

    let n = all_rms.len();
    let max_val = all_rms.iter().copied().fold(0.01f32, f32::max);

    for i in 0..bars {
        let start = ((i * n) / bars).min(n - 1);
        let end = (((i + 1) * n) / bars).max(start + 1).min(n);
        let slice = &all_rms[start..end];
        let avg = slice.iter().copied().sum::<f32>() / slice.len().max(1) as f32;
        peaks.push((avg / max_val).clamp(0.08, 1.0));
    }

    Ok(peaks)
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::Write;

    fn write_test_wav(path: &std::path::Path, sample_rate: u32, duration_secs: u32) {
        let num_channels: u16 = 1;
        let bits_per_sample: u16 = 16;
        let total_samples = sample_rate * duration_secs;
        let data_size = total_samples * (bits_per_sample as u32 / 8) * num_channels as u32;
        let byte_rate = sample_rate * num_channels as u32 * (bits_per_sample as u32 / 8);
        let block_align = num_channels * (bits_per_sample / 8);

        let mut f = File::create(path).unwrap();
        f.write_all(b"RIFF").unwrap();
        f.write_all(&(36 + data_size).to_le_bytes()).unwrap();
        f.write_all(b"WAVE").unwrap();
        f.write_all(b"fmt ").unwrap();
        f.write_all(&16u32.to_le_bytes()).unwrap();
        f.write_all(&1u16.to_le_bytes()).unwrap(); // PCM
        f.write_all(&num_channels.to_le_bytes()).unwrap();
        f.write_all(&sample_rate.to_le_bytes()).unwrap();
        f.write_all(&byte_rate.to_le_bytes()).unwrap();
        f.write_all(&block_align.to_le_bytes()).unwrap();
        f.write_all(&bits_per_sample.to_le_bytes()).unwrap();
        f.write_all(b"data").unwrap();
        f.write_all(&data_size.to_le_bytes()).unwrap();

        for i in 0..total_samples {
            let t = i as f64 / sample_rate as f64;
            let sample = ((2.0 * std::f64::consts::PI * 440.0 * t).sin() * 16000.0) as i16;
            f.write_all(&sample.to_le_bytes()).unwrap();
        }
        f.flush().unwrap();
    }

    #[test]
    fn player_tracks_position_without_drift_and_exposes_telemetry_position() {
        let wav_path = std::env::temp_dir().join(format!("ferrodl_player_test_{}.wav", std::process::id()));
        write_test_wav(&wav_path, 44_100, 2);

        let mut player = RustAudioPlayer::open(wav_path.to_str().unwrap()).unwrap();
        assert_eq!(player.telemetry.sample_rate, 44_100);
        assert_eq!(player.telemetry.channels, 1);
        assert_eq!(player.telemetry.duration_ms, 2_000);
        assert_eq!(player.telemetry.position_ms, 0);

        // Drain the entire 2-second file in small chunks
        let mut buf = [0u8; 1024];
        let mut total_bytes = 0usize;
        loop {
            let n = player.read_pcm_bytes(&mut buf).unwrap();
            if n == 0 {
                break;
            }
            total_bytes += n;
        }
        assert_eq!(total_bytes, 44_100 * 2 * 2);
        assert_eq!(player.position_ms, 2_000);
        assert_eq!(player.telemetry.position_ms, 2_000);

        // Seek back to 1000ms and verify telemetry.position_ms updates
        player.seek_ms(1_000).unwrap();
        assert_eq!(player.position_ms, 1_000);
        assert_eq!(player.telemetry.position_ms, 1_000);

        let _ = std::fs::remove_file(&wav_path);
    }

    #[test]
    fn extract_waveform_bars_returns_clamped_bar_count_and_normalized_values() {
        let wav_path = std::env::temp_dir().join(format!("ferrodl_wave_test_{}.wav", std::process::id()));
        write_test_wav(&wav_path, 44_100, 1);

        let bars = extract_waveform_bars(wav_path.to_str().unwrap(), 48).unwrap();
        assert_eq!(bars.len(), 48);
        assert!(bars.iter().all(|&v| (0.08..=1.0).contains(&v)));

        let _ = std::fs::remove_file(&wav_path);
    }
}
