use serde::Serialize;

#[derive(Debug, Clone, Serialize)]
pub struct ValidatedCutPlan {
    pub start_ms: u64,
    pub end_ms: u64,
    pub duration_ms: u64,
    pub yt_dlp_section_arg: String,
}

/// Validates A-B cut timestamps and produces both local muxer bounds and `yt-dlp --download-sections` arg.
pub fn plan_cut_range(start_ms: u64, end_ms: u64, total_ms: u64) -> Result<ValidatedCutPlan, String> {
    let clamped_start = if total_ms > 0 {
        start_ms.min(total_ms)
    } else {
        start_ms
    };
    let clamped_end = if total_ms > 0 {
        end_ms.min(total_ms)
    } else {
        end_ms
    };

    if clamped_end <= clamped_start {
        return Err("End timestamp must be greater than start timestamp".to_string());
    }

    let duration_ms = clamped_end - clamped_start;
    let yt_dlp_section_arg = format!(
        "*{}-{}",
        format_hms(clamped_start),
        format_hms(clamped_end)
    );

    Ok(ValidatedCutPlan {
        start_ms: clamped_start,
        end_ms: clamped_end,
        duration_ms,
        yt_dlp_section_arg,
    })
}

/// Builds lossless FFmpeg arguments to mux separate DASH video and audio streams into MP4/MKV.
pub fn build_dash_mux_args(
    video_path: &str,
    audio_path: &str,
    output_path: &str,
) -> Result<Vec<String>, String> {
    if video_path.trim().is_empty() || audio_path.trim().is_empty() || output_path.trim().is_empty()
    {
        return Err("Video, audio, and output paths must not be empty".to_string());
    }

    let lower_out = output_path.to_ascii_lowercase();
    let is_mp4_family = lower_out.ends_with(".mp4")
        || lower_out.ends_with(".m4v")
        || lower_out.ends_with(".mov")
        || lower_out.ends_with(".m4a");

    let mut args = vec![
        "-y".to_string(),
        "-i".to_string(),
        video_path.to_string(),
        "-i".to_string(),
        audio_path.to_string(),
        "-c".to_string(),
        "copy".to_string(),
        "-map".to_string(),
        "0:v:0".to_string(),
        "-map".to_string(),
        "1:a:0".to_string(),
    ];
    if is_mp4_family {
        args.push("-movflags".to_string());
        args.push("+faststart".to_string());
    }
    args.push(output_path.to_string());
    Ok(args)
}

/// Builds lossless FFmpeg arguments to cut an A-B range from any container supported by FFmpeg.
pub fn build_cut_args(
    input_path: &str,
    output_path: &str,
    start_ms: u64,
    end_ms: u64,
    total_ms: u64,
) -> Result<Vec<String>, String> {
    if input_path.trim().is_empty() || output_path.trim().is_empty() {
        return Err("Input and output paths must not be empty".to_string());
    }
    let plan = plan_cut_range(start_ms, end_ms, total_ms)?;
    Ok(vec![
        "-y".to_string(),
        "-ss".to_string(),
        format_hms_millis(plan.start_ms),
        "-i".to_string(),
        input_path.to_string(),
        "-t".to_string(),
        format_hms_millis(plan.duration_ms),
        "-c".to_string(),
        "copy".to_string(),
        "-avoid_negative_ts".to_string(),
        "make_zero".to_string(),
        output_path.to_string(),
    ])
}

fn format_hms(ms: u64) -> String {
    let total_secs = ms / 1000;
    let hours = total_secs / 3600;
    let mins = (total_secs % 3600) / 60;
    let secs = total_secs % 60;
    if hours > 0 {
        format!("{:02}:{:02}:{:02}", hours, mins, secs)
    } else {
        format!("{:02}:{:02}", mins, secs)
    }
}

fn format_hms_millis(ms: u64) -> String {
    let total_secs = ms / 1000;
    let millis = ms % 1000;
    let hours = total_secs / 3600;
    let mins = (total_secs % 3600) / 60;
    let secs = total_secs % 60;
    format!("{:02}:{:02}:{:02}.{:03}", hours, mins, secs, millis)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn plan_cut_range_clamps_bounds_and_formats_section_arg() {
        let plan = plan_cut_range(15_000, 135_000, 90_000).unwrap();
        assert_eq!(plan.start_ms, 15_000);
        assert_eq!(plan.end_ms, 90_000);
        assert_eq!(plan.duration_ms, 75_000);
        assert_eq!(plan.yt_dlp_section_arg, "*00:15-01:30");
    }

    #[test]
    fn plan_cut_range_handles_zero_total_ms() {
        let plan = plan_cut_range(5_000, 25_000, 0).unwrap();
        assert_eq!(plan.start_ms, 5_000);
        assert_eq!(plan.end_ms, 25_000);
        assert_eq!(plan.duration_ms, 20_000);
    }

    #[test]
    fn plan_cut_range_rejects_inverted_or_zero_length() {
        assert!(plan_cut_range(30_000, 30_000, 60_000).is_err());
        assert!(plan_cut_range(40_000, 20_000, 60_000).is_err());
    }

    #[test]
    fn build_dash_mux_args_includes_faststart_for_mp4_and_omits_for_mkv() {
        let mp4 = build_dash_mux_args("/tmp/v.mp4", "/tmp/a.m4a", "/tmp/out.mp4").unwrap();
        assert!(mp4.contains(&"-movflags".to_string()));
        assert!(mp4.contains(&"+faststart".to_string()));
        assert_eq!(mp4.last().unwrap(), "/tmp/out.mp4");

        let mkv = build_dash_mux_args("/tmp/v.webm", "/tmp/a.opus", "/tmp/out.mkv").unwrap();
        assert!(!mkv.contains(&"-movflags".to_string()));
        assert_eq!(mkv.last().unwrap(), "/tmp/out.mkv");
    }

    #[test]
    fn build_cut_args_formats_millisecond_timestamps() {
        let args = build_cut_args("/tmp/in.mkv", "/tmp/clip.mkv", 12_500, 45_750, 120_000).unwrap();
        assert_eq!(args[1], "-ss");
        assert_eq!(args[2], "00:00:12.500");
        assert_eq!(args[5], "-t");
        assert_eq!(args[6], "00:00:33.250");
        assert_eq!(args.last().unwrap(), "/tmp/clip.mkv");
    }

    #[test]
    fn build_args_rejects_empty_paths() {
        assert!(build_dash_mux_args("", "/tmp/a.m4a", "/tmp/out.mp4").is_err());
        assert!(build_cut_args("/tmp/in.mp4", "", 0, 10_000, 20_000).is_err());
    }
}
