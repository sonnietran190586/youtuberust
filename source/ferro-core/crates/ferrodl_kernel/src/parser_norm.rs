//! Pure `#![no_std]` deterministic format scoring & DASH pair selection.
//!
//! All arithmetic is saturating integer math (no floats, no panics, no heap)
//! so `google/anneal` can verify bounds cleanly.

/// Compact scalar summary of one extracted media format.
#[derive(Copy, Clone, Debug, PartialEq, Eq)]
pub struct FormatCandidate {
    /// Video height in pixels (0 for audio-only).
    pub height: u64,
    /// Video frames per second (0 if unknown / audio-only).
    pub fps: u64,
    /// Approximate total bitrate in kbps.
    pub bitrate_kbps: u64,
    /// 1 if the format is direct HTTPS progressive/DASH (not HLS/m3u8), 0 otherwise.
    pub is_direct_https: u64,
    /// 1 if the format contains a video stream, 0 otherwise.
    pub has_video: u64,
    /// 1 if the format contains an audio stream, 0 otherwise.
    pub has_audio: u64,
}

/// Deterministic score for a video candidate given a target height (e.g. 720).
///
/// Higher score is better:
/// - Must have video to score > 0.
/// - Direct HTTPS streams receive a large bonus over segmented/HLS playlists.
/// - Exact target height scores highest; heights at or below target outrank oversized streams.
pub fn score_video_candidate(fmt: FormatCandidate, target_height: u64) -> u64 {
    if fmt.has_video == 0 {
        return 0;
    }
    let proto_bonus: u64 = if fmt.is_direct_https != 0 { 10_000 } else { 0 };
    let res_bonus: u64 = if fmt.height == 0 {
        0
    } else if fmt.height == target_height {
        4_000
    } else if fmt.height < target_height {
        2_000u64.saturating_add(fmt.height)
    } else {
        let over = fmt.height.saturating_sub(target_height);
        2_000u64.saturating_sub(over)
    };
    let fps_bonus = fmt.fps.min(120);
    let br_bonus = fmt.bitrate_kbps.min(5_000);
    proto_bonus
        .saturating_add(res_bonus)
        .saturating_add(fps_bonus)
        .saturating_add(br_bonus)
}

/// Deterministic score for an audio-only candidate.
///
/// Higher score is better. Returns 0 when the format has no audio stream.
pub fn score_audio_candidate(fmt: FormatCandidate) -> u64 {
    if fmt.has_audio == 0 {
        return 0;
    }
    let proto_bonus: u64 = if fmt.is_direct_https != 0 { 10_000 } else { 0 };
    let solo_bonus: u64 = if fmt.has_video == 0 { 1_000 } else { 0 };
    let br_bonus = fmt.bitrate_kbps.min(1_000);
    proto_bonus
        .saturating_add(solo_bonus)
        .saturating_add(br_bonus)
}

/// Returns 1 if `(video, audio)` forms a valid adaptive DASH pair, else 0.
pub fn is_valid_dash_pair(video: FormatCandidate, audio: FormatCandidate) -> u64 {
    if video.has_video != 0 && video.has_audio == 0 && audio.has_audio != 0 && audio.has_video == 0
    {
        1
    } else {
        0
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn prefers_direct_https_target_height_over_hls() {
        let hls_720 = FormatCandidate {
            height: 720,
            fps: 30,
            bitrate_kbps: 2000,
            is_direct_https: 0,
            has_video: 1,
            has_audio: 0,
        };
        let https_720 = FormatCandidate {
            height: 720,
            fps: 30,
            bitrate_kbps: 1500,
            is_direct_https: 1,
            has_video: 1,
            has_audio: 0,
        };
        assert!(score_video_candidate(https_720, 720) > score_video_candidate(hls_720, 720));
    }

    #[test]
    fn audio_only_scores_higher_than_muxed_at_equal_bitrate() {
        let solo = FormatCandidate {
            height: 0,
            fps: 0,
            bitrate_kbps: 128,
            is_direct_https: 1,
            has_video: 0,
            has_audio: 1,
        };
        let muxed = FormatCandidate {
            height: 360,
            fps: 30,
            bitrate_kbps: 128,
            is_direct_https: 1,
            has_video: 1,
            has_audio: 1,
        };
        assert!(score_audio_candidate(solo) > score_audio_candidate(muxed));
        assert_eq!(is_valid_dash_pair(
            FormatCandidate { height: 720, fps: 30, bitrate_kbps: 1500, is_direct_https: 1, has_video: 1, has_audio: 0 },
            solo
        ), 1);
    }
}
