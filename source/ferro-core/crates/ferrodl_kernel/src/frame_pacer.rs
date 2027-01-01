//! Overflow-free integer A/V sync pacing and PTS stall watchdog.

pub const PACE_PRESENT: u8 = 0;
pub const PACE_HOLD: u8 = 1;
pub const PACE_DROP: u8 = 2;
pub const PACE_STALL_RECOVER: u8 = 3;

pub const MAX_AV_DRIFT_US: i64 = 500_000;
pub const PRESENT_WINDOW_US: i64 = 40_000;
pub const DROP_THRESHOLD_US: i64 = -80_000;
pub const STALL_TIMEOUT_MS: u64 = 4_000;

/// Computes bounded A/V sync drift in microseconds without signed overflow.
///
/// Positive return value means video PTS is ahead of audio clock; negative means behind.
pub fn clamp_av_drift_us(video_pts_us: i64, audio_clock_us: i64) -> i64 {
    let diff = (video_pts_us as i128) - (audio_clock_us as i128);
    let max_drift = MAX_AV_DRIFT_US as i128;
    if diff > max_drift {
        MAX_AV_DRIFT_US
    } else if diff < -max_drift {
        -MAX_AV_DRIFT_US
    } else {
        diff as i64
    }
}

/// Decides whether the current video frame should be presented, held, dropped, or
/// if the player entered a PTS freeze requiring epoch-gated recovery.
pub fn decide_frame_action(
    video_pts_us: i64,
    audio_clock_us: i64,
    pts_unchanged_ms: u64,
    is_playing: bool,
) -> u8 {
    let stalled = if is_playing {
        pts_unchanged_ms >= STALL_TIMEOUT_MS
    } else {
        false
    };
    if stalled {
        PACE_STALL_RECOVER
    } else {
        let diff = (video_pts_us as i128) - (audio_clock_us as i128);
        let max_drift = MAX_AV_DRIFT_US as i128;
        let drift = if diff > max_drift {
            MAX_AV_DRIFT_US
        } else if diff < -max_drift {
            -MAX_AV_DRIFT_US
        } else {
            diff as i64
        };
        if drift < DROP_THRESHOLD_US {
            PACE_DROP
        } else if drift > PRESENT_WINDOW_US {
            PACE_HOLD
        } else {
            PACE_PRESENT
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn clamp_av_drift_never_overflows_on_extremes() {
        assert_eq!(clamp_av_drift_us(i64::MAX, i64::MIN), MAX_AV_DRIFT_US);
        assert_eq!(clamp_av_drift_us(i64::MIN, i64::MAX), -MAX_AV_DRIFT_US);
        assert_eq!(clamp_av_drift_us(120_000, 100_000), 20_000);
    }

    #[test]
    fn decide_frame_action_triggers_stall_drop_hold_and_present() {
        assert_eq!(decide_frame_action(100_000, 100_000, 4_000, true), PACE_STALL_RECOVER);
        // Paused does not trigger stall recovery
        assert_eq!(decide_frame_action(100_000, 100_000, 10_000, false), PACE_PRESENT);
        // Video far behind audio -> drop
        assert_eq!(decide_frame_action(10_000, 120_000, 0, true), PACE_DROP);
        // Video far ahead of audio -> hold
        assert_eq!(decide_frame_action(200_000, 100_000, 0, true), PACE_HOLD);
        // Within window -> present
        assert_eq!(decide_frame_action(115_000, 100_000, 16, true), PACE_PRESENT);
    }
}
