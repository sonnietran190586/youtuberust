//! Free-form equalizer curve ("GraphicEQ: 20 0; 100 6; ..."): JamesDSP's `ArbFIRGen.c`.

use super::convolver::Convolver;
use realfft::num_complex::Complex32;
use realfft::RealFftPlanner;

const TAPS: usize = 8192;
const SIZE: usize = 2 * TAPS;

/// `None` when `text` has no complete point.
pub fn build(text: &str, sample_rate: f64) -> Option<Convolver> {
    let points = parse(text);
    if points.is_empty() {
        return None;
    }
    Convolver::new(&[minimum_phase(|hz| gain_at(&points, hz), sample_rate)])
}

/// Pairs of frequency and gain in dB, sorted by frequency.
fn parse(text: &str) -> Vec<(f32, f32)> {
    let list = text.split_once(':').map_or(text, |(_, list)| list);
    let numbers: Vec<f32> = list
        .split(|c: char| !(c.is_ascii_digit() || "+-.eE".contains(c)))
        .filter_map(|n| n.parse().ok())
        .filter(|n: &f32| n.is_finite())
        .collect();
    let mut points: Vec<(f32, f32)> =
        numbers.chunks_exact(2).map(|p| (p[0], p[1].clamp(-100.0, 40.0))).collect();
    points.sort_by(|a, b| a.0.total_cmp(&b.0));
    points
}

/// Interpolates on a logarithmic frequency axis.
fn gain_at(points: &[(f32, f32)], hz: f32) -> f32 {
    let next = points.partition_point(|p| p.0 < hz);
    if next == 0 {
        return points[0].1;
    }
    let (Some(right), left) = (points.get(next), points[next - 1]) else {
        return points[points.len() - 1].1;
    };
    let axis = |f: f32| if f < 2.0 { f } else { f.ln() };
    left.1 + (axis(hz) - axis(left.0)) / (axis(right.0) - axis(left.0)) * (right.1 - left.1)
}

/// The shortest-delay filter with the given gain curve, through the cepstrum.
fn minimum_phase(gain_db: impl Fn(f32) -> f32, sample_rate: f64) -> Vec<f32> {
    let mut planner = RealFftPlanner::<f32>::new();
    let (forward, inverse) = (planner.plan_fft_forward(SIZE), planner.plan_fft_inverse(SIZE));
    let scale = 1.0 / SIZE as f32;
    let mut spectrum: Vec<Complex32> = (0..=TAPS)
        .map(|i| {
            let db = gain_db(i as f32 * sample_rate as f32 / SIZE as f32).max(-100.0);
            Complex32::new(db / 20.0 * std::f32::consts::LN_10 * scale, 0.0)
        })
        .collect();
    let mut time = vec![0.0; SIZE];
    let _ = inverse.process(&mut spectrum, &mut time);
    time[1..TAPS].iter_mut().for_each(|x| *x *= 2.0);
    time[TAPS + 1..].fill(0.0);
    let _ = forward.process(&mut time, &mut spectrum);
    spectrum.iter_mut().for_each(|x| *x = x.exp() * scale);
    spectrum[0].im = 0.0;
    spectrum[TAPS].im = 0.0;
    let _ = inverse.process(&mut spectrum, &mut time);
    time.truncate(TAPS);
    time
}
