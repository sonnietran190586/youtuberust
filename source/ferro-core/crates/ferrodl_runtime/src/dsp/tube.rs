//! Tube warmth: JamesDSP's `vacuumTube.c`. Adds even harmonics of the middle bands.

use super::{crossover::Bands, oversample::Oversampler, Effect};

const CORNERS: [f64; 5] = [300.0, 950.0, 2200.0, 4000.0, 6000.0];

pub struct Tube {
    channels: [(Option<Oversampler>, Bands<6>); 2],
    gain: f32,
}

impl Tube {
    pub fn new(drive_db: f32, sample_rate: f64) -> Self {
        let factor = match sample_rate {
            r if r < 14_000.0 => 5,
            r if r < 20_000.0 => 4,
            r if r < 30_000.0 => 3,
            r if r < 65_000.0 => 2,
            _ => 1,
        };
        // The original keeps the crossover at the base rate even when it runs oversampled.
        let channel =
            ((factor > 1).then(|| Oversampler::new(factor)), Bands::new(sample_rate, &CORNERS));
        Self {
            channels: [channel.clone(), channel],
            gain: 10f64.powf(f64::from(drive_db.clamp(-3.0, 12.0)) / 20.0) as f32,
        }
    }
}

fn saturate(bands: &mut Bands<6>, x: f32, amount: f64) -> f32 {
    let b = bands.process(f64::from(x));
    let harmonics = b[1] * b[1] + b[2] * b[2] + b[3] * b[3] + b[4] * b[4];
    (b[0] + harmonics * amount + (-b[1] + b[2] - b[3] + b[4]) - b[5]) as f32
}

impl Effect for Tube {
    fn process(&mut self, samples: &mut [f32]) {
        let after = 1.0 / self.gain;
        for frame in samples.chunks_exact_mut(2) {
            for (x, (oversampler, bands)) in frame.iter_mut().zip(&mut self.channels) {
                let input = *x * self.gain;
                *x = after
                    * match oversampler {
                        None => saturate(bands, input, 0.25),
                        Some(o) => {
                            // Both filters keep separate state, so the steps can alternate.
                            let mut out = 0.0;
                            for i in 0..o.factor {
                                let up = o.up(input, i);
                                out = o.down(saturate(bands, up, 0.2));
                            }
                            out
                        }
                    };
            }
        }
    }
}
