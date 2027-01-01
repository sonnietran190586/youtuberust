//! Pure scalar deterministic playback & surface-lifecycle FSM (`#![no_std]`, MIR Profile v1).
//!
//! Eliminates stale async callbacks and dead-surface rendering by gating every
//! transition on monotonic `session_epoch` and `surface_epoch` counters.

pub const PHASE_IDLE: u8 = 0;
pub const PHASE_LOADING: u8 = 1;
pub const PHASE_READY: u8 = 2;
pub const PHASE_PLAYING: u8 = 3;
pub const PHASE_PAUSED: u8 = 4;
pub const PHASE_BUFFERING: u8 = 5;
pub const PHASE_ENDED: u8 = 6;
pub const PHASE_ERROR: u8 = 7;

pub const EVENT_LOAD_STREAM: u8 = 1;
pub const EVENT_ATTACH_SURFACE: u8 = 2;
pub const EVENT_DETACH_SURFACE: u8 = 3;
pub const EVENT_ON_PREPARED: u8 = 4;
pub const EVENT_PLAY: u8 = 5;
pub const EVENT_PAUSE: u8 = 6;
pub const EVENT_BUFFERING_START: u8 = 7;
pub const EVENT_BUFFERING_END: u8 = 8;
pub const EVENT_ON_ENDED: u8 = 9;
pub const EVENT_ON_ERROR: u8 = 10;
pub const EVENT_RESET: u8 = 11;

/// Control and surface lifecycle transitions (no session-epoch gating).
pub fn next_phase_control(
    phase: u8,
    surface_attached: bool,
    is_video_stream: bool,
    pending_play: bool,
    event_kind: u8,
) -> u8 {
    match event_kind {
        EVENT_LOAD_STREAM => PHASE_LOADING,
        EVENT_ATTACH_SURFACE => {
            if !pending_play {
                phase
            } else if phase == PHASE_READY {
                PHASE_PLAYING
            } else if phase == PHASE_PAUSED {
                PHASE_PLAYING
            } else {
                phase
            }
        }
        EVENT_DETACH_SURFACE => {
            if !is_video_stream {
                phase
            } else if phase == PHASE_PLAYING {
                PHASE_PAUSED
            } else if phase == PHASE_BUFFERING {
                PHASE_PAUSED
            } else {
                phase
            }
        }
        EVENT_PLAY => {
            let can_start = if phase == PHASE_READY {
                true
            } else if phase == PHASE_PAUSED {
                true
            } else {
                phase == PHASE_ENDED
            };
            let surface_ok = if !is_video_stream {
                true
            } else {
                surface_attached
            };
            if can_start {
                if surface_ok {
                    PHASE_PLAYING
                } else {
                    phase
                }
            } else {
                phase
            }
        }
        EVENT_PAUSE => {
            if phase == PHASE_PLAYING {
                PHASE_PAUSED
            } else if phase == PHASE_BUFFERING {
                PHASE_PAUSED
            } else {
                phase
            }
        }
        EVENT_RESET => PHASE_IDLE,
        _ => phase,
    }
}

/// Epoch-gated async playback callbacks (`ON_PREPARED`, `BUFFERING_*`, `ON_ENDED`, `ON_ERROR`).
pub fn next_phase_epoch(
    phase: u8,
    surface_attached: bool,
    is_video_stream: bool,
    pending_play: bool,
    session_epoch: u64,
    event_kind: u8,
    event_session_epoch: u64,
) -> u8 {
    if event_session_epoch != session_epoch {
        phase
    } else if session_epoch == 0 {
        phase
    } else {
        match event_kind {
            EVENT_ON_PREPARED => {
                if phase == PHASE_IDLE {
                    phase
                } else if !pending_play {
                    PHASE_READY
                } else if !is_video_stream {
                    PHASE_PLAYING
                } else if surface_attached {
                    PHASE_PLAYING
                } else {
                    PHASE_READY
                }
            }
            EVENT_BUFFERING_START => {
                if phase == PHASE_PLAYING {
                    PHASE_BUFFERING
                } else if phase == PHASE_READY {
                    PHASE_BUFFERING
                } else {
                    phase
                }
            }
            EVENT_BUFFERING_END => {
                if phase != PHASE_BUFFERING {
                    phase
                } else if !pending_play {
                    PHASE_PAUSED
                } else if !is_video_stream {
                    PHASE_PLAYING
                } else if surface_attached {
                    PHASE_PLAYING
                } else {
                    PHASE_PAUSED
                }
            }
            EVENT_ON_ENDED => PHASE_ENDED,
            EVENT_ON_ERROR => PHASE_ERROR,
            _ => phase,
        }
    }
}

/// Computes the next playback phase (`0..=7`) from current scalar state + event.
///
/// Enforces epoch gating for `EVENT_ON_PREPARED`, `EVENT_BUFFERING_*`,
/// `EVENT_ON_ENDED`, and `EVENT_ON_ERROR`, and pauses video on `EVENT_DETACH_SURFACE`.
pub fn next_phase(
    phase: u8,
    surface_attached: bool,
    is_video_stream: bool,
    pending_play: bool,
    session_epoch: u64,
    event_kind: u8,
    event_session_epoch: u64,
) -> u8 {
    match event_kind {
        EVENT_ON_PREPARED
        | EVENT_BUFFERING_START
        | EVENT_BUFFERING_END
        | EVENT_ON_ENDED
        | EVENT_ON_ERROR => next_phase_epoch(
            phase,
            surface_attached,
            is_video_stream,
            pending_play,
            session_epoch,
            event_kind,
            event_session_epoch,
        ),
        _ => next_phase_control(
            phase,
            surface_attached,
            is_video_stream,
            pending_play,
            event_kind,
        ),
    }
}

pub fn next_surface_attached(surface_attached: bool, event_kind: u8) -> bool {
    match event_kind {
        EVENT_ATTACH_SURFACE => true,
        EVENT_DETACH_SURFACE => false,
        _ => surface_attached,
    }
}

pub fn next_pending_play(
    phase: u8,
    is_video_stream: bool,
    pending_play: bool,
    event_kind: u8,
    event_session_epoch: u64,
    session_epoch: u64,
) -> bool {
    match event_kind {
        EVENT_LOAD_STREAM | EVENT_PLAY => true,
        EVENT_PAUSE | EVENT_RESET => false,
        EVENT_DETACH_SURFACE => {
            if !is_video_stream {
                pending_play
            } else if phase == PHASE_PLAYING {
                true
            } else if phase == PHASE_BUFFERING {
                true
            } else {
                pending_play
            }
        }
        EVENT_ON_ENDED | EVENT_ON_ERROR => {
            if event_session_epoch != session_epoch {
                pending_play
            } else if session_epoch > 0 {
                false
            } else {
                pending_play
            }
        }
        _ => pending_play,
    }
}

pub fn next_session_epoch(session_epoch: u64, event_kind: u8) -> u64 {
    let bump = if event_kind == EVENT_LOAD_STREAM {
        true
    } else {
        event_kind == EVENT_RESET
    };
    if bump {
        if session_epoch == u64::MAX {
            u64::MAX
        } else {
            ((session_epoch as u128) + 1) as u64
        }
    } else {
        session_epoch
    }
}

pub fn next_surface_epoch(surface_epoch: u64, event_kind: u8) -> u64 {
    let bump = if event_kind == EVENT_ATTACH_SURFACE {
        true
    } else {
        event_kind == EVENT_DETACH_SURFACE
    };
    if bump {
        if surface_epoch == u64::MAX {
            u64::MAX
        } else {
            ((surface_epoch as u128) + 1) as u64
        }
    } else {
        surface_epoch
    }
}

/// Checks whether a video frame is permitted to present given current scalar state.
pub fn can_present_video_scalar(phase: u8, is_video_stream: bool, surface_attached: bool) -> bool {
    if !is_video_stream {
        false
    } else if !surface_attached {
        false
    } else if phase == PHASE_PLAYING {
        true
    } else {
        phase == PHASE_READY
    }
}

/// Epoch guard: rejects callbacks from older or uninitialized sessions.
pub fn is_current_session_epoch(current_epoch: u64, callback_epoch: u64) -> bool {
    if current_epoch == 0 {
        false
    } else {
        current_epoch == callback_epoch
    }
}

/// Surface-epoch guard: rejects frame/surface callbacks from destroyed or uninitialized surfaces.
pub fn is_current_surface_epoch(
    current_surface_epoch: u64,
    callback_surface_epoch: u64,
) -> bool {
    if current_surface_epoch == 0 {
        false
    } else {
        current_surface_epoch == callback_surface_epoch
    }
}
