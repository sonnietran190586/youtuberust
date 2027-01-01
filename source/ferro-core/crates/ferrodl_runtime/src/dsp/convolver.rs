//! Convolution with an impulse response, for the convolver, HRTF crossfeed and graphic EQ.
//! Replaces the original's two-stage convolver with one partition size, spreading the work evenly.

use super::Effect;
use realfft::num_complex::Complex32;
use realfft::{ComplexToReal, RealFftPlanner, RealToComplex};
use std::sync::Arc;

const BLOCK: usize = 1024;
const BINS: usize = BLOCK + 1;
/// Longest accepted response, in seconds.
const MAX_SECONDS: usize = 20;

/// One response from an input channel to an output channel.
struct Path {
    from: usize,
    to: usize,
    spectra: Vec<Complex32>,
}

pub struct Convolver {
    partitions: usize,
    paths: Vec<Path>,
    /// Spectra of the latest `partitions` input blocks, per channel, in a ring.
    history: [Vec<Complex32>; 2],
    newest: usize,
    /// The sum over all partitions but the first, built up while the next block fills.
    sums: [Vec<Complex32>; 2],
    summed: usize,
    position: usize,
    input: [Vec<f32>; 2],
    output: [Vec<f32>; 2],
    forward: Arc<dyn RealToComplex<f32>>,
    inverse: Arc<dyn ComplexToReal<f32>>,
    time: Vec<f32>,
    scratch: Vec<Complex32>,
}

impl Convolver {
    /// `responses` holds one response for both channels, one per channel, or four: left to left,
    /// left to right, right to left and right to right.
    pub fn new(responses: &[Vec<f32>]) -> Option<Self> {
        let routes: &[(usize, usize, usize)] = match responses.len() {
            1 => &[(0, 0, 0), (0, 1, 1)],
            2 => &[(0, 0, 0), (1, 1, 1)],
            4 => &[(0, 0, 0), (1, 0, 1), (2, 1, 0), (3, 1, 1)],
            _ => return None,
        };
        let length = responses.iter().map(Vec::len).max().filter(|&n| n > 0)?;
        let partitions = length.div_ceil(BLOCK);
        let mut planner = RealFftPlanner::new();
        let forward = planner.plan_fft_forward(2 * BLOCK);
        let inverse = planner.plan_fft_inverse(2 * BLOCK);
        let scratch_size = forward.get_scratch_len().max(inverse.get_scratch_len());
        let mut time = vec![0.0; 2 * BLOCK];
        let mut scratch = vec![Complex32::default(); scratch_size];
        let zeros = vec![Complex32::default(); partitions * BINS];
        let paths = routes
            .iter()
            .map(|&(response, from, to)| {
                let mut spectra = zeros.clone();
                for (part, out) in responses[response].chunks(BLOCK).zip(spectra.chunks_mut(BINS)) {
                    time.fill(0.0);
                    for (t, x) in time.iter_mut().zip(part) {
                        *t = x / (2 * BLOCK) as f32;
                    }
                    let _ = forward.process_with_scratch(&mut time, out, &mut scratch);
                }
                Path { from, to, spectra }
            })
            .collect();
        Some(Self {
            partitions,
            paths,
            history: [zeros.clone(), zeros],
            newest: 0,
            sums: [vec![Complex32::default(); BINS], vec![Complex32::default(); BINS]],
            summed: 1,
            position: 0,
            input: [vec![0.0; 2 * BLOCK], vec![0.0; 2 * BLOCK]],
            output: [vec![0.0; BLOCK], vec![0.0; BLOCK]],
            forward,
            inverse,
            time,
            scratch,
        })
    }

    /// Adds partition `k` applied to the input block that is `k` blocks older than `current`.
    fn add_partition(&mut self, k: usize, current: usize) {
        let slot = (current + self.partitions - k) % self.partitions;
        for path in &self.paths {
            let x = &self.history[path.from][slot * BINS..][..BINS];
            let h = &path.spectra[k * BINS..][..BINS];
            for ((sum, x), h) in self.sums[path.to].iter_mut().zip(x).zip(h) {
                *sum += x * h;
            }
        }
    }

    fn finish_block(&mut self, current: usize) {
        for ch in 0..2 {
            self.time.copy_from_slice(&self.input[ch]);
            let spectrum = &mut self.history[ch][current * BINS..][..BINS];
            let _ =
                self.forward.process_with_scratch(&mut self.time, spectrum, &mut self.scratch);
            self.input[ch].copy_within(BLOCK.., 0);
        }
        self.add_partition(0, current);
        for ch in 0..2 {
            // Rounding can leave these two bins slightly complex, which the inverse rejects.
            self.sums[ch][0].im = 0.0;
            self.sums[ch][BINS - 1].im = 0.0;
            let _ = self.inverse.process_with_scratch(
                &mut self.sums[ch],
                &mut self.time,
                &mut self.scratch,
            );
            self.output[ch].copy_from_slice(&self.time[BLOCK..]);
            self.sums[ch].fill(Complex32::default());
        }
        self.newest = current;
        self.summed = 1;
        self.position = 0;
    }
}

impl Effect for Convolver {
    fn latency_frames(&self) -> usize {
        BLOCK
    }

    fn process(&mut self, samples: &mut [f32]) {
        for frame in samples.chunks_exact_mut(2) {
            for (ch, x) in frame.iter_mut().enumerate() {
                self.input[ch][BLOCK + self.position] = *x;
                *x = self.output[ch][self.position];
            }
            self.position += 1;
            let current = (self.newest + 1) % self.partitions;
            while self.summed < 1 + (self.partitions - 1) * self.position / BLOCK {
                self.add_partition(self.summed, current);
                self.summed += 1;
            }
            if self.position == BLOCK {
                self.finish_block(current);
            }
        }
    }
}

/// Reads a WAV file as one response per channel at `sample_rate`.
pub fn read_wav(bytes: &[u8], sample_rate: u32) -> Option<Vec<Vec<f32>>> {
    let word = |at: usize| Some(u16::from_le_bytes(bytes.get(at..at + 2)?.try_into().ok()?));
    let long = |at: usize| Some(u32::from_le_bytes(bytes.get(at..at + 4)?.try_into().ok()?));
    if bytes.get(..4)? != b"RIFF" || bytes.get(8..12)? != b"WAVE" {
        return None;
    }
    let (mut at, mut format) = (12, None);
    loop {
        let (name, size) = (bytes.get(at..at + 4)?, long(at + 4)? as usize);
        let body = at + 8;
        if name == b"fmt " {
            let kind = if word(body)? == 0xFFFE { word(body + 24)? } else { word(body)? };
            format = Some((kind, word(body + 2)? as usize, long(body + 4)?, word(body + 14)?));
        } else if name == b"data" {
            let (kind, channels, rate, bits) = format?;
            if !(matches!(channels, 1 | 2 | 4) && (8_000..=384_000).contains(&rate)) {
                return None;
            }
            let data = &bytes[body..bytes.len().min(body.saturating_add(size))];
            let read: fn(&[u8]) -> f32 = match (kind, bits) {
                (1, 16) => |b| f32::from(i16::from_le_bytes([b[0], b[1]])) / 32_768.0,
                (1, 24) => |b| i32::from_le_bytes([0, b[0], b[1], b[2]]) as f32 / 2_147_483_648.0,
                (1, 32) => {
                    |b| i32::from_le_bytes([b[0], b[1], b[2], b[3]]) as f32 / 2_147_483_648.0
                }
                (3, 32) => |b| f32::from_le_bytes([b[0], b[1], b[2], b[3]]),
                _ => return None,
            };
            let width = usize::from(bits / 8);
            let mut responses = vec![Vec::new(); channels];
            let frames = data.chunks_exact(width * channels).take(rate as usize * MAX_SECONDS);
            for frame in frames {
                for (out, sample) in responses.iter_mut().zip(frame.chunks_exact(width)) {
                    let x = read(sample);
                    out.push(if x.is_finite() { x } else { 0.0 });
                }
            }
            return Some(responses.iter().map(|r| resample(r, rate, sample_rate)).collect());
        }
        at = body.checked_add(size)?.checked_add(size & 1)?;
    }
}

/// Windowed-sinc resampling that keeps the filter's gain (not its sample values) unchanged.
pub fn resample(input: &[f32], from: u32, to: u32) -> Vec<f32> {
    if from == to {
        return input.to_vec();
    }
    let step = f64::from(from) / f64::from(to);
    let cutoff = (1.0 / step).min(1.0);
    let reach = 24.0 / cutoff;
    let taps = 2 * reach.ceil() as usize;
    // Output positions repeat the same few fractions between input samples, so each fraction's
    // kernel is computed once. Long responses would otherwise hold up playback for seconds.
    let divisor = (1..=from.min(to)).rev().find(|d| from % d == 0 && to % d == 0).unwrap_or(1);
    let (from, phases) = ((from / divisor) as usize, (to / divisor) as usize);
    let kernels: Vec<f32> = (0..phases)
        .flat_map(|phase| {
            let fraction = phase as f64 / phases as f64;
            (0..taps).map(move |k| {
                let d = k as f64 - (taps / 2 - 1) as f64 - fraction;
                if d.abs() >= reach {
                    return 0.0;
                }
                let x = std::f64::consts::PI * d * cutoff;
                let sinc = if x.abs() < 1e-9 { 1.0 } else { x.sin() / x };
                let window = (std::f64::consts::FRAC_PI_2 * d / reach).cos().powi(2);
                (sinc * window * cutoff * step) as f32
            })
        })
        .collect();
    let mut padded = vec![0.0; taps / 2 - 1];
    padded.extend_from_slice(input);
    padded.resize(padded.len() + taps, 0.0);
    (0..(input.len() * phases).div_ceil(from))
        .map(|i| {
            let position = i * from;
            let kernel = &kernels[position % phases * taps..][..taps];
            padded[position / phases..][..taps].iter().zip(kernel).map(|(x, k)| x * k).sum()
        })
        .collect()
}
