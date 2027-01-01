//! Pure `#![no_std]` download queue scheduling & byte-range invariants.
//!
//! All arithmetic is saturating and panic-free so `google/anneal` can verify:
//! - bounded concurrency (`active <= max_concurrent`)
//! - contiguous non-overlapping range partitioning covering `[0, total_len)`
//! - bounded exponential retry backoff
//! - monotonic resume offset clamping (`downloaded <= total_len`)

/// Inclusive-exclusive byte range `[start, end)`.
#[derive(Copy, Clone, Debug, PartialEq, Eq)]
pub struct ByteRange {
    pub start: u64,
    pub end: u64,
}

/// Returns 1 if another download task may start without exceeding `max_concurrent`.
pub fn can_start_task(active: u64, max_concurrent: u64) -> u64 {
    let cap = max_concurrent.max(1);
    if active < cap {
        1
    } else {
        0
    }
}

/// Clamps `downloaded` so resume offsets never exceed `total_len` (when known).
pub fn clamp_resume_offset(downloaded: u64, total_len: u64) -> u64 {
    if total_len == 0 {
        downloaded
    } else if downloaded > total_len {
        total_len
    } else {
        downloaded
    }
}

/// Monotonically advances `current` by `delta` without overflowing or passing `total_len`.
pub fn advance_downloaded(current: u64, delta: u64, total_len: u64) -> u64 {
    let next = current.saturating_add(delta);
    clamp_resume_offset(next, total_len)
}

/// Computes the byte range `[start, end)` for segment `index` out of `count` segments.
///
/// For `count >= 1` and `index < count`, ranges are guaranteed contiguous,
/// non-overlapping, and cover `[0, total_len)` exactly.
pub fn compute_segment_range(total_len: u64, count: u64, index: u64) -> ByteRange {
    let safe_count = if count == 0 { 1 } else { count };
    if total_len == 0 || index >= safe_count {
        return ByteRange { start: 0, end: 0 };
    }
    let base = total_len / safe_count;
    let start = index.saturating_mul(base);
    let end = if index.saturating_add(1) == safe_count {
        total_len
    } else {
        start.saturating_add(base).min(total_len)
    };
    ByteRange { start, end }
}

/// Exponential retry backoff in milliseconds, capped at `max_delay_ms`.
pub fn retry_backoff_ms(attempt: u64, base_delay_ms: u64, max_delay_ms: u64) -> u64 {
    if max_delay_ms == 0 {
        return 0;
    }
    let shift = attempt.min(6) as u32;
    let scaled = base_delay_ms.saturating_mul(1u64 << shift);
    scaled.min(max_delay_ms)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn segment_ranges_cover_total_length_contiguously() {
        let total = 1003u64;
        let count = 4u64;
        let mut cursor = 0u64;
        for i in 0..count {
            let r = compute_segment_range(total, count, i);
            assert_eq!(r.start, cursor);
            assert!(r.end > r.start);
            cursor = r.end;
        }
        assert_eq!(cursor, total);
    }

    #[test]
    fn concurrency_resume_and_backoff_stay_bounded() {
        assert_eq!(can_start_task(1, 2), 1);
        assert_eq!(can_start_task(2, 2), 0);
        assert_eq!(clamp_resume_offset(500, 300), 300);
        assert_eq!(advance_downloaded(250, 100, 300), 300);
        assert_eq!(retry_backoff_ms(0, 500, 10_000), 500);
        assert_eq!(retry_backoff_ms(3, 500, 10_000), 4_000);
        assert_eq!(retry_backoff_ms(10, 500, 10_000), 10_000);
    }
}
