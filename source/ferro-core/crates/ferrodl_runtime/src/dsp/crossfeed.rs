//! Headphone crossfeed: the bs2b filter in JamesDSP's `bs2b.c`.

use super::Effect;

pub struct Crossfeed {
    a0_low: f64,
    b1_low: f64,
    a0_high: f64,
    b1_high: f64,
    gain: f64,
    input: [f64; 2],
    low: [f64; 2],
    high: [f64; 2],
}

impl Crossfeed {
    /// `strong` picks the Jan Meier level (650 Hz, 9.5 dB) over the default (700 Hz, 4.5 dB).
    pub fn new(strong: bool, sample_rate: f64) -> Self {
        let (corner, level) = if strong { (650.0, 9.5) } else { (700.0, 4.5) };
        let low_db: f64 = level * -5.0 / 6.0 - 3.0;
        let low_gain = 10f64.powf(low_db / 20.0);
        let high_gain = 1.0 - 10f64.powf((level / 6.0 - 3.0) / 20.0);
        let high_corner = corner * 2f64.powf((low_db - 20.0 * high_gain.log10()) / 12.0);
        let decay = |f: f64| (-2.0 * std::f64::consts::PI * f / sample_rate).exp();
        Self {
            a0_low: low_gain * (1.0 - decay(corner)),
            b1_low: decay(corner),
            a0_high: 1.0 - high_gain * (1.0 - decay(high_corner)),
            b1_high: decay(high_corner),
            gain: 1.0 / (1.0 - high_gain + low_gain),
            input: [0.0; 2],
            low: [0.0; 2],
            high: [0.0; 2],
        }
    }
}

impl Effect for Crossfeed {
    fn process(&mut self, samples: &mut [f32]) {
        for frame in samples.chunks_exact_mut(2) {
            for ch in 0..2 {
                let x = f64::from(frame[ch]);
                self.low[ch] = self.a0_low * x + self.b1_low * self.low[ch];
                self.high[ch] = self.a0_high * x - self.b1_high * self.input[ch]
                    + self.b1_high * self.high[ch];
                self.input[ch] = x;
            }
            frame[0] = ((self.high[0] + self.low[1]) * self.gain) as f32;
            frame[1] = ((self.high[1] + self.low[0]) * self.gain) as f32;
        }
    }
}
