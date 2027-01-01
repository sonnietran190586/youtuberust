//! 15-band equalizer: JamesDSP's `multimodalEQ.c` in its recursive mode, which adds no latency.
//! Each step between neighbouring bands is one 4th-order high shelf, so the shelves add up to the
//! requested curve.

use super::Effect;

pub const BANDS: usize = 15;
pub const BAND_FREQUENCIES: [f64; BANDS] = [
    25.0, 40.0, 63.0, 100.0, 160.0, 250.0, 400.0, 630.0, 1000.0, 1600.0, 2500.0, 4000.0, 6300.0,
    10000.0, 16000.0,
];
const ORDER: usize = 4;
const SECTIONS: usize = ORDER / 2;

#[derive(Default, Clone, Copy)]
struct Section {
    c1: f32,
    c2: f32,
    d0: f32,
    d1: f32,
    z1: [f32; 2],
    z2: [f32; 2],
}

pub struct Equalizer {
    sections: Vec<Section>,
    gain: f32,
}

impl Equalizer {
    pub fn new(gains_db: &[f32; BANDS], sample_rate: f64) -> Self {
        let mut sections = Vec::with_capacity((BANDS - 1) * SECTIONS);
        for i in 0..BANDS - 1 {
            let step = f64::from(gains_db[i + 1]) - f64::from(gains_db[i]);
            let corner = if i == 0 {
                BAND_FREQUENCIES[0]
            } else {
                (BAND_FREQUENCIES[i + 1] + BAND_FREQUENCIES[i]) * 0.5
            };
            // The original assumes 44.1 kHz or more; a shelf above Nyquist would be unstable.
            if step.abs() >= 8.0 * f64::EPSILON && corner < sample_rate * 0.49 {
                sections.extend(high_shelf(sample_rate, corner, step));
            }
        }
        Self { sections, gain: 10f64.powf(f64::from(gains_db[0]) / 20.0) as f32 }
    }
}

impl Effect for Equalizer {
    fn process(&mut self, samples: &mut [f32]) {
        for frame in samples.chunks_exact_mut(2) {
            for s in &mut self.sections {
                for (ch, x) in frame.iter_mut().enumerate() {
                    let y = *x - s.z1[ch] - s.z2[ch];
                    *x = s.d0 * y + s.d1 * s.z1[ch] + s.z2[ch];
                    s.z2[ch] += s.c2 * s.z1[ch];
                    s.z1[ch] += s.c1 * y;
                }
            }
            frame[0] *= self.gain;
            frame[1] *= self.gain;
        }
    }
}

/// `HSHOSVF`: a high shelf of `gain_db` above `corner`, as state-variable sections.
fn high_shelf(sample_rate: f64, corner: f64, gain_db: f64) -> [Section; SECTIONS] {
    let order = ORDER as f64;
    let w = std::f64::consts::PI * (corner / sample_rate - 0.5);
    let gb = 10f64.powf(std::f64::consts::FRAC_1_SQRT_2 * gain_db / 20.0);
    let g = 10f64.powf(gain_db / 20.0);
    let ratio = (g * g - gb * gb) / (gb * gb - 1.0);
    let r = ratio.powf(1.0 / order);
    let r_half = ratio.powf(1.0 / (2.0 * order));
    let g1 = g.powf(1.0 / order);
    let g2 = g.powf(2.0 / order);
    let (sin, cos, tan) = (w.sin(), w.cos(), w.tan());
    std::array::from_fn(|i| {
        let si = ((2.0 * (i as f64 + 1.0) - 1.0) * std::f64::consts::PI / (2.0 * order)).sin();
        let den = tan * tan + r - 2.0 * r_half * tan * si;
        Section {
            c1: (2.0 - 2.0 * (tan * tan - r) / den) as f32,
            c2: ((r_half * cos) / (r_half * cos - si * sin)) as f32,
            d0: ((r + g2 * tan * tan - 2.0 * g1 * r_half * tan * si) / den) as f32,
            d1: ((r_half * cos - g1 * si * sin) / (r_half * cos - si * sin)) as f32,
            ..Section::default()
        }
    })
}
