//! Ergonomic wrappers over `ferrodl_kernel::{player_fsm, video_geom}` for `ferrodl_runtime`.

use ferrodl_kernel::{player_fsm, video_geom};

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
#[repr(C)]
pub struct PlayerKernelState {
    pub phase: u8,
    pub surface_attached: bool,
    pub is_video_stream: bool,
    pub pending_play: bool,
    pub session_epoch: u64,
    pub surface_epoch: u64,
}

impl PlayerKernelState {
    pub const fn new() -> Self {
        Self {
            phase: player_fsm::PHASE_IDLE,
            surface_attached: false,
            is_video_stream: true,
            pending_play: false,
            session_epoch: 0,
            surface_epoch: 0,
        }
    }

    pub fn transition(
        self,
        event_kind: u8,
        event_flag: bool,
        event_session_epoch: u64,
    ) -> Self {
        let next_is_video = if event_kind == player_fsm::EVENT_LOAD_STREAM {
            event_flag
        } else if event_kind == player_fsm::EVENT_RESET {
            true
        } else {
            self.is_video_stream
        };

        Self {
            phase: player_fsm::next_phase(
                self.phase,
                self.surface_attached,
                self.is_video_stream,
                self.pending_play,
                self.session_epoch,
                event_kind,
                event_session_epoch,
            ),
            surface_attached: player_fsm::next_surface_attached(self.surface_attached, event_kind),
            is_video_stream: next_is_video,
            pending_play: player_fsm::next_pending_play(
                self.phase,
                self.is_video_stream,
                self.pending_play,
                event_kind,
                event_session_epoch,
                self.session_epoch,
            ),
            session_epoch: player_fsm::next_session_epoch(self.session_epoch, event_kind),
            surface_epoch: player_fsm::next_surface_epoch(self.surface_epoch, event_kind),
        }
    }

    pub fn can_present_video(&self) -> bool {
        player_fsm::can_present_video_scalar(self.phase, self.is_video_stream, self.surface_attached)
    }

    pub fn is_current_surface_epoch(&self, callback_surface_epoch: u64) -> bool {
        player_fsm::is_current_surface_epoch(self.surface_epoch, callback_surface_epoch)
    }
}

impl Default for PlayerKernelState {
    fn default() -> Self {
        Self::new()
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
#[repr(C)]
pub struct ViewportRect {
    pub left: u32,
    pub top: u32,
    pub right: u32,
    pub bottom: u32,
}

#[allow(clippy::too_many_arguments)]
pub fn compute_sar_fit_viewport(
    container_w: u32,
    container_h: u32,
    video_w: u32,
    video_h: u32,
    sar_num: u32,
    sar_den: u32,
    rotation_deg: i32,
    fill_mode: bool,
) -> ViewportRect {
    let packed = video_geom::compute_sar_fit_dimensions_packed(
        container_w,
        container_h,
        video_w,
        video_h,
        sar_num,
        sar_den,
        rotation_deg,
        fill_mode,
    );
    let target_w = (packed >> 32) as u32;
    let target_h = (packed & 0xFFFF_FFFF) as u32;
    let left = video_geom::viewport_left(container_w, target_w);
    let top = video_geom::viewport_top(container_h, target_h);
    ViewportRect {
        left,
        top,
        right: left + target_w,
        bottom: top + target_h,
    }
}

pub fn compute_fit_viewport(
    container_w: u32,
    container_h: u32,
    video_w: u32,
    video_h: u32,
    rotation_deg: i32,
    fill_mode: bool,
) -> ViewportRect {
    compute_sar_fit_viewport(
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

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn stale_session_callbacks_are_rejected() {
        let s0 = PlayerKernelState::new();
        let s1 = s0.transition(player_fsm::EVENT_LOAD_STREAM, true, 0);
        assert_eq!(s1.session_epoch, 1);
        assert_eq!(s1.phase, player_fsm::PHASE_LOADING);

        let s2 = s1.transition(player_fsm::EVENT_LOAD_STREAM, true, 0);
        assert_eq!(s2.session_epoch, 2);

        let s2_after_stale = s2.transition(player_fsm::EVENT_ON_PREPARED, false, 1);
        assert_eq!(s2_after_stale, s2);

        let s3 = s2_after_stale.transition(player_fsm::EVENT_ON_PREPARED, false, 2);
        assert_eq!(s3.phase, player_fsm::PHASE_READY);
        assert!(!s3.can_present_video());
    }

    #[test]
    fn surface_detach_pauses_video_and_reattach_resumes() {
        let mut s = PlayerKernelState::new();
        s = s.transition(player_fsm::EVENT_ATTACH_SURFACE, false, 0);
        s = s.transition(player_fsm::EVENT_LOAD_STREAM, true, 0);
        s = s.transition(player_fsm::EVENT_ON_PREPARED, false, s.session_epoch);
        assert_eq!(s.phase, player_fsm::PHASE_PLAYING);
        assert!(s.can_present_video());

        let prev_surface_epoch = s.surface_epoch;
        s = s.transition(player_fsm::EVENT_DETACH_SURFACE, false, 0);
        assert!(!s.surface_attached);
        assert_eq!(s.phase, player_fsm::PHASE_PAUSED);
        assert!(s.pending_play);
        assert!(s.surface_epoch > prev_surface_epoch);
        assert!(!s.can_present_video());

        s = s.transition(player_fsm::EVENT_ATTACH_SURFACE, false, 0);
        assert!(s.surface_attached);
        assert_eq!(s.phase, player_fsm::PHASE_PLAYING);
        assert!(s.can_present_video());
    }

    #[test]
    fn audio_only_stream_continues_without_surface() {
        let mut s = PlayerKernelState::new();
        s = s.transition(player_fsm::EVENT_LOAD_STREAM, false, 0);
        s = s.transition(player_fsm::EVENT_ON_PREPARED, false, s.session_epoch);
        assert_eq!(s.phase, player_fsm::PHASE_PLAYING);
        s = s.transition(player_fsm::EVENT_DETACH_SURFACE, false, 0);
        assert_eq!(s.phase, player_fsm::PHASE_PLAYING);
    }

    #[test]
    fn rotation_normalization_and_fit_viewport_never_invert_or_div_zero() {
        assert_eq!(video_geom::normalize_rotation_deg(-90), 270);
        assert_eq!(video_geom::normalize_rotation_deg(450), 90);

        let rect = compute_fit_viewport(1080, 2400, 1920, 1080, 90, false);
        assert!(video_geom::is_valid_non_inverted_viewport(
            rect.left, rect.top, rect.right, rect.bottom, 1080, 2400
        ));
        assert_eq!(rect.right - rect.left, 1080);
        assert_eq!(rect.bottom - rect.top, 1920);

        let zero_vid = compute_fit_viewport(1080, 2400, 0, 0, 0, false);
        assert_eq!(
            zero_vid,
            ViewportRect {
                left: 0,
                top: 0,
                right: 1080,
                bottom: 2400
            }
        );

        let zero_cont = compute_fit_viewport(0, 2400, 1920, 1080, 0, false);
        assert!(video_geom::is_valid_non_inverted_viewport(
            zero_cont.left,
            zero_cont.top,
            zero_cont.right,
            zero_cont.bottom,
            0,
            2400
        ));
    }

    #[test]
    fn stale_surface_epoch_callbacks_are_rejected() {
        let mut s = PlayerKernelState::new();
        assert!(!s.is_current_surface_epoch(0));

        s = s.transition(player_fsm::EVENT_ATTACH_SURFACE, false, 0);
        let attached_epoch = s.surface_epoch;
        assert!(attached_epoch > 0);
        assert!(s.is_current_surface_epoch(attached_epoch));

        s = s.transition(player_fsm::EVENT_DETACH_SURFACE, false, 0);
        assert!(!s.is_current_surface_epoch(attached_epoch));
        assert!(s.is_current_surface_epoch(s.surface_epoch));
    }

    #[test]
    fn sar_dar_and_aspect_preserving_fill_mode_work() {
        // Anamorphic 720x480 with SAR 32:27 -> exact 16:9 DAR -> fits 1920x1080 edge-to-edge
        let anamorphic = compute_sar_fit_viewport(1920, 1080, 720, 480, 32, 27, 0, false);
        assert_eq!(
            anamorphic,
            ViewportRect {
                left: 0,
                top: 0,
                right: 1920,
                bottom: 1080
            }
        );

        // Aspect-preserving fill mode: 16:9 video in 1080x2400 container scales width to cover height
        let fill = compute_fit_viewport(1080, 2400, 1920, 1080, 0, true);
        assert_eq!(fill.bottom - fill.top, 2400);
        assert_eq!(fill.right - fill.left, 4266);

        // Zero SAR falls back cleanly to 1:1
        let zero_sar = compute_sar_fit_viewport(1920, 1080, 1920, 1080, 0, 0, 0, false);
        assert_eq!(
            zero_sar,
            ViewportRect {
                left: 0,
                top: 0,
                right: 1920,
                bottom: 1080
            }
        );
    }
}
