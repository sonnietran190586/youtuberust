#![no_std]

//! Pure deterministic kernel for FerroDL v2.
//!
//! All modules in this crate are zero-dependency and `#![no_std]` so
//! `google/anneal` can verify state machines, frame pacing, geometry math,
//! download range scheduling, format scoring, and handle math cleanly.

pub mod frame_pacer;
pub mod handle_math;
pub mod parser_norm;
pub mod player_fsm;
pub mod queue_sched;
pub mod video_geom;

/// Stable kernel ABI version exported to `ferrodl_runtime` and verified by Anneal.
pub fn kernel_abi_version() -> u64 {
    2
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn kernel_abi_version_is_v2() {
        assert_eq!(kernel_abi_version(), 2);
    }
}
