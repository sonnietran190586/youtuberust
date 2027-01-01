//! JamesDSP's output limiter: instant attack, 100 ms release, both channels share one gain.

use super::Effect;

pub struct Limiter {
    threshold: f32,
    release: f32,
    envelope: f32,
}

impl Limiter {
    pub fn new(sample_rate: f64) -> Self {
        let threshold_db = -f64::from(f32::EPSILON * 10.0);
        Self {
            threshold: 10f64.powf(threshold_db / 20.0) as f32,
            release: (-1000.0 / (100.0 * sample_rate)).exp() as f32,
            envelope: 0.0,
        }
    }
}

impl Effect for Limiter {
    fn process(&mut self, samples: &mut [f32]) {
        for frame in samples.chunks_exact_mut(2) {
            let peak = frame[0].abs().max(frame[1].abs()).max(self.threshold);
            self.envelope = if peak > self.envelope {
                peak
            } else {
                peak + self.release * (self.envelope - peak)
            };
            let gain = self.threshold / self.envelope;
            frame[0] *= gain;
            frame[1] *= gain;
        }
    }
}
