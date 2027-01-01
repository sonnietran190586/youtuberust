//! Pure scalar rotation normalization and non-inverted viewport math (`#![no_std]`, MIR Profile v1).
//!
//! Guarantees upright coordinate bounds (`left < right`, `top < bottom`)
//! and division-by-zero / overflow freedom across any display or video dimensions.

/// Normalizes any integer rotation in degrees into canonical `{0, 90, 180, 270}`.
pub fn normalize_rotation_deg(raw_deg: i32) -> u16 {
    let rem = (raw_deg as i64) % 360;
    let m = if rem < 0 { rem + 360 } else { rem };
    if m < 45 || m >= 315 {
        0
    } else if m < 135 {
        90
    } else if m < 225 {
        180
    } else {
        270
    }
}

/// Computes target `(width, height)` packed as `((w as u64) << 32) | (h as u64)`
/// for fit or aspect-preserving fill inside `(container_w, container_h)`,
/// honoring Sample Aspect Ratio (`sar_num:sar_den`) and rotation.
#[allow(clippy::too_many_arguments)]
pub fn compute_sar_fit_dimensions_packed(
    container_w: u32,
    container_h: u32,
    video_w: u32,
    video_h: u32,
    sar_num: u32,
    sar_den: u32,
    rotation_deg: i32,
    fill_mode: bool,
) -> u64 {
    if container_w == 0 || container_h == 0 {
        return 0;
    }

    let cw = container_w as u128;
    let ch = container_h as u128;
    let vw_raw = if video_w == 0 { cw } else { video_w as u128 };
    let vh_raw = if video_h == 0 { ch } else { video_h as u128 };
    let sar_n = if sar_num == 0 { 1u128 } else { sar_num as u128 };
    let sar_d = if sar_den == 0 { 1u128 } else { sar_den as u128 };

    let dar_w_raw = vw_raw * sar_n;
    let dar_h_raw = vh_raw * sar_d;

    let rot = normalize_rotation_deg(rotation_deg);
    let swap_axes = rot == 90 || rot == 270;
    let dar_w = if swap_axes { dar_h_raw } else { dar_w_raw };
    let dar_h = if swap_axes { dar_w_raw } else { dar_h_raw };

    let lhs = dar_w * ch;
    let rhs = cw * dar_h;
    let max_u32 = u32::MAX as u128;

    let (target_w, target_h) = if fill_mode {
        if lhs >= rhs {
            let scaled_w = (ch * dar_w) / dar_h;
            let tw = if scaled_w < cw {
                cw
            } else if scaled_w > max_u32 {
                max_u32
            } else {
                scaled_w
            };
            (tw, ch)
        } else {
            let scaled_h = (cw * dar_h) / dar_w;
            let th = if scaled_h < ch {
                ch
            } else if scaled_h > max_u32 {
                max_u32
            } else {
                scaled_h
            };
            (cw, th)
        }
    } else if lhs >= rhs {
        let scaled_h = (cw * dar_h) / dar_w;
        let th = if scaled_h == 0 {
            1
        } else if scaled_h > ch {
            ch
        } else {
            scaled_h
        };
        (cw, th)
    } else {
        let scaled_w = (ch * dar_w) / dar_h;
        let tw = if scaled_w == 0 {
            1
        } else if scaled_w > cw {
            cw
        } else {
            scaled_w
        };
        (tw, ch)
    };

    ((target_w as u64) << 32) | (target_h as u64)
}

/// Computes target `(width, height)` packed as `((w as u64) << 32) | (h as u64)`
/// for fit or aspect-preserving fill inside `(container_w, container_h)` with square pixels (`SAR 1:1`).
pub fn compute_fit_dimensions_packed(
    container_w: u32,
    container_h: u32,
    video_w: u32,
    video_h: u32,
    rotation_deg: i32,
    fill_mode: bool,
) -> u64 {
    compute_sar_fit_dimensions_packed(
        container_w,
        container_h,
        video_w,
        video_h,
        1,
        1,
        rotation_deg,
        fill_mode,
    )
}

pub fn viewport_left(container_w: u32, target_w: u32) -> u32 {
    if container_w == 0 {
        0
    } else if target_w == 0 {
        0
    } else if target_w > container_w {
        0
    } else {
        (((container_w as i64) - (target_w as i64)) >> 1) as u32
    }
}

pub fn viewport_top(container_h: u32, target_h: u32) -> u32 {
    if container_h == 0 {
        0
    } else if target_h == 0 {
        0
    } else if target_h > container_h {
        0
    } else {
        (((container_h as i64) - (target_h as i64)) >> 1) as u32
    }
}

/// Pure scalar invariant predicate: checks that a viewport is non-inverted and within container.
pub fn is_valid_non_inverted_viewport(
    left: u32,
    top: u32,
    right: u32,
    bottom: u32,
    container_w: u32,
    container_h: u32,
) -> bool {
    if container_w == 0 {
        if left != 0 {
            false
        } else if top != 0 {
            false
        } else if right != 0 {
            false
        } else {
            bottom == 0
        }
    } else if container_h == 0 {
        if left != 0 {
            false
        } else if top != 0 {
            false
        } else if right != 0 {
            false
        } else {
            bottom == 0
        }
    } else if left >= right {
        false
    } else if right > container_w {
        false
    } else if top >= bottom {
        false
    } else {
        bottom <= container_h
    }
}
