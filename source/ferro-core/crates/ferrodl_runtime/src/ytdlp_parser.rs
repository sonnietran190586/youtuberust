use serde::{Deserialize, Serialize};
use std::collections::HashMap;

/// Fast zero-JVM-GC parser for `yt-dlp --dump-json` output (single video, playlist JSON, or NDJSON).
#[derive(Debug, Deserialize)]
struct RawYtDlpFormat {
    format_id: Option<String>,
    ext: Option<String>,
    url: Option<String>,
    vcodec: Option<String>,
    acodec: Option<String>,
    width: Option<u32>,
    height: Option<u32>,
    fps: Option<f64>,
    tbr: Option<f64>,
    filesize: Option<u64>,
    filesize_approx: Option<u64>,
    format_note: Option<String>,
    protocol: Option<String>,
    http_headers: Option<HashMap<String, String>>,
}

#[derive(Debug, Deserialize)]
struct RawYtDlpEntry {
    id: Option<String>,
    title: Option<String>,
    uploader: Option<String>,
    channel: Option<String>,
    duration: Option<f64>,
    thumbnail: Option<String>,
    url: Option<String>,
    webpage_url: Option<String>,
    ext: Option<String>,
    http_headers: Option<HashMap<String, String>>,
    formats: Option<Vec<RawYtDlpFormat>>,
    requested_formats: Option<Vec<RawYtDlpFormat>>,
    chapters: Option<Vec<RawChapter>>,
    entries: Option<Vec<RawYtDlpEntry>>,
}

#[derive(Debug, Deserialize)]
struct RawChapter {
    title: Option<String>,
    start_time: Option<f64>,
    end_time: Option<f64>,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
pub struct ParsedChapter {
    pub title: String,
    pub start_ms: u64,
    pub end_ms: u64,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
pub struct ParsedFormat {
    pub format_id: String,
    pub ext: String,
    pub url: String,
    pub vcodec: String,
    pub acodec: String,
    pub has_video: bool,
    pub has_audio: bool,
    pub width: Option<u32>,
    pub height: Option<u32>,
    pub fps: Option<f64>,
    pub tbr: Option<f64>,
    pub filesize: Option<u64>,
    pub format_note: String,
    pub protocol: String,
    pub http_headers: HashMap<String, String>,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
pub struct ParsedMediaItem {
    pub id: String,
    pub title: String,
    pub author: String,
    pub duration_ms: u64,
    pub thumbnail_url: String,
    pub stream_url: String,
    pub webpage_url: String,
    pub ext: String,
    pub http_headers: HashMap<String, String>,
    pub formats: Vec<ParsedFormat>,
    pub requested_formats: Vec<ParsedFormat>,
    pub is_dash: bool,
    pub chapters: Vec<ParsedChapter>,
}

fn convert_format(raw: RawYtDlpFormat, fallback_headers: &HashMap<String, String>) -> Option<ParsedFormat> {
    let url = raw.url.unwrap_or_default();
    if url.trim().is_empty() {
        return None;
    }
    let vcodec = raw.vcodec.unwrap_or_else(|| "none".to_string());
    let acodec = raw.acodec.unwrap_or_else(|| "none".to_string());
    let has_video = !vcodec.is_empty() && !vcodec.eq_ignore_ascii_case("none");
    let has_audio = !acodec.is_empty() && !acodec.eq_ignore_ascii_case("none");
    let http_headers = match raw.http_headers {
        Some(h) if !h.is_empty() => h,
        _ => fallback_headers.clone(),
    };

    Some(ParsedFormat {
        format_id: raw.format_id.unwrap_or_else(|| "default".to_string()),
        ext: raw.ext.unwrap_or_else(|| "mp4".to_string()),
        url,
        vcodec,
        acodec,
        has_video,
        has_audio,
        width: raw.width,
        height: raw.height,
        fps: raw.fps,
        tbr: raw.tbr,
        filesize: raw.filesize.or(raw.filesize_approx),
        format_note: raw.format_note.unwrap_or_default(),
        protocol: raw.protocol.unwrap_or_else(|| "https".to_string()),
        http_headers,
    })
}

/// Parses a single `yt-dlp --dump-json` object, a playlist JSON object (`entries[]`),
/// or newline-delimited JSON (NDJSON) streaming playlist output into flat media items.
pub fn parse_ytdlp_json(raw_json: &str) -> Result<Vec<ParsedMediaItem>, String> {
    let trimmed = raw_json.trim();
    if trimmed.is_empty() {
        return Err("Empty yt-dlp JSON payload".to_string());
    }

    // Fast path: single JSON object (single video or playlist with `entries`)
    if let Ok(root) = serde_json::from_str::<RawYtDlpEntry>(trimmed) {
        let mut results = Vec::new();
        collect_entries(root, &mut results);
        return Ok(results);
    }

    // Streaming NDJSON path: one JSON object per line (yt-dlp --dump-json on playlists)
    let mut results = Vec::new();
    let mut last_err: Option<String> = None;
    for line in trimmed.lines() {
        let candidate = line.trim();
        if candidate.is_empty() || !candidate.starts_with('{') {
            continue;
        }
        match serde_json::from_str::<RawYtDlpEntry>(candidate) {
            Ok(entry) => collect_entries(entry, &mut results),
            Err(e) => last_err = Some(e.to_string()),
        }
    }

    if !results.is_empty() {
        Ok(results)
    } else {
        Err(last_err.unwrap_or_else(|| "Failed to parse yt-dlp JSON or NDJSON payload".to_string()))
    }
}

fn collect_entries(node: RawYtDlpEntry, out: &mut Vec<ParsedMediaItem>) {
    if let Some(entries) = node.entries {
        for child in entries {
            collect_entries(child, out);
        }
        return;
    }

    let item_headers = node.http_headers.unwrap_or_default();

    let requested_formats: Vec<ParsedFormat> = node
        .requested_formats
        .unwrap_or_default()
        .into_iter()
        .filter_map(|f| convert_format(f, &item_headers))
        .collect();

    let formats: Vec<ParsedFormat> = node
        .formats
        .unwrap_or_default()
        .into_iter()
        .filter_map(|f| convert_format(f, &item_headers))
        .collect();

    let has_separate_video = requested_formats.iter().any(|f| f.has_video && !f.has_audio);
    let has_separate_audio = requested_formats.iter().any(|f| f.has_audio && !f.has_video);
    let is_dash = requested_formats.len() >= 2 && has_separate_video && has_separate_audio;

    let stream_url = node
        .url
        .filter(|u| !u.trim().is_empty())
        .or_else(|| requested_formats.first().map(|f| f.url.clone()))
        .or_else(|| formats.last().map(|f| f.url.clone()))
        .unwrap_or_default();

    let effective_headers = if !item_headers.is_empty() {
        item_headers
    } else {
        requested_formats
            .first()
            .map(|f| f.http_headers.clone())
            .or_else(|| formats.last().map(|f| f.http_headers.clone()))
            .unwrap_or_default()
    };

    let chapters = node
        .chapters
        .unwrap_or_default()
        .into_iter()
        .map(|c| ParsedChapter {
            title: c.title.unwrap_or_else(|| "Chapter".to_string()),
            start_ms: (c.start_time.unwrap_or(0.0).max(0.0) * 1000.0) as u64,
            end_ms: (c.end_time.unwrap_or(0.0).max(0.0) * 1000.0) as u64,
        })
        .collect();

    out.push(ParsedMediaItem {
        id: node.id.unwrap_or_else(|| "unknown".to_string()),
        title: node.title.unwrap_or_else(|| "Untitled Media".to_string()),
        author: node
            .uploader
            .or(node.channel)
            .unwrap_or_else(|| "Unknown".to_string()),
        duration_ms: (node.duration.unwrap_or(0.0).max(0.0) * 1000.0) as u64,
        thumbnail_url: node.thumbnail.unwrap_or_default(),
        stream_url,
        webpage_url: node.webpage_url.unwrap_or_default(),
        ext: node.ext.unwrap_or_else(|| "mp4".to_string()),
        http_headers: effective_headers,
        formats,
        requested_formats,
        is_dash,
        chapters,
    });
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_single_video_with_chapters() {
        let json = r#"{
            "id": "abc123",
            "title": "Demo Video",
            "uploader": "FerroChannel",
            "duration": 125.5,
            "url": "https://cdn.example.com/v.mp4",
            "ext": "mp4",
            "chapters": [{"title": "Intro", "start_time": 0.0, "end_time": 12.5}]
        }"#;
        let items = parse_ytdlp_json(json).unwrap();
        assert_eq!(items.len(), 1);
        assert_eq!(items[0].id, "abc123");
        assert_eq!(items[0].duration_ms, 125_500);
        assert_eq!(items[0].chapters.len(), 1);
        assert_eq!(items[0].chapters[0].end_ms, 12_500);
        assert!(!items[0].is_dash);
    }

    #[test]
    fn flattens_playlist_entries() {
        let json = r#"{
            "id": "pl1",
            "entries": [
                {"id": "v1", "title": "First"},
                {"id": "v2", "title": "Second"}
            ]
        }"#;
        let items = parse_ytdlp_json(json).unwrap();
        assert_eq!(items.len(), 2);
        assert_eq!(items[0].title, "First");
        assert_eq!(items[1].title, "Second");
    }

    #[test]
    fn parses_dash_requested_formats_and_http_headers() {
        let json = r#"{
            "id": "dash99",
            "title": "4K HDR Cinema",
            "channel": "StudioRust",
            "duration": 240.0,
            "ext": "mp4",
            "http_headers": {
                "User-Agent": "Mozilla/5.0",
                "Referer": "https://www.youtube.com/"
            },
            "requested_formats": [
                {
                    "format_id": "137",
                    "ext": "mp4",
                    "url": "https://cdn.example.com/video_1080p.mp4",
                    "vcodec": "avc1.640028",
                    "acodec": "none",
                    "width": 1920,
                    "height": 1080,
                    "fps": 60.0,
                    "filesize": 52428800,
                    "format_note": "1080p60"
                },
                {
                    "format_id": "140",
                    "ext": "m4a",
                    "url": "https://cdn.example.com/audio_128k.m4a",
                    "vcodec": "none",
                    "acodec": "mp4a.40.2",
                    "tbr": 128.4,
                    "filesize_approx": 3840000,
                    "format_note": "medium",
                    "http_headers": {
                        "Cookie": "CONSENT=YES+1"
                    }
                }
            ],
            "formats": [
                {
                    "format_id": "18",
                    "ext": "mp4",
                    "url": "https://cdn.example.com/muxed_360p.mp4",
                    "vcodec": "avc1.42001E",
                    "acodec": "mp4a.40.2",
                    "height": 360
                }
            ]
        }"#;

        let items = parse_ytdlp_json(json).unwrap();
        assert_eq!(items.len(), 1);
        let item = &items[0];
        assert_eq!(item.author, "StudioRust");
        assert!(item.is_dash);
        assert_eq!(item.requested_formats.len(), 2);
        assert!(item.requested_formats[0].has_video);
        assert!(!item.requested_formats[0].has_audio);
        assert_eq!(item.requested_formats[0].height, Some(1080));
        assert_eq!(
            item.requested_formats[0].http_headers.get("Referer").map(String::as_str),
            Some("https://www.youtube.com/")
        );
        assert!(!item.requested_formats[1].has_video);
        assert!(item.requested_formats[1].has_audio);
        assert_eq!(item.requested_formats[1].filesize, Some(3840000));
        assert_eq!(
            item.requested_formats[1].http_headers.get("Cookie").map(String::as_str),
            Some("CONSENT=YES+1")
        );
        assert_eq!(item.formats.len(), 1);
        assert!(item.formats[0].has_video && item.formats[0].has_audio);
        assert_eq!(item.stream_url, "https://cdn.example.com/video_1080p.mp4");
    }

    #[test]
    fn parses_ndjson_playlist_lines_and_skips_warnings() {
        let ndjson = "\nWARNING: [youtube] Falling back to generic client\n\
            {\"id\": \"e1\", \"title\": \"Track 1\", \"url\": \"https://cdn.example.com/1.m4a\", \"ext\": \"m4a\"}\n\
            {\"id\": \"e2\", \"title\": \"Track 2\", \"url\": \"https://cdn.example.com/2.m4a\", \"ext\": \"m4a\"}\n";

        let items = parse_ytdlp_json(ndjson).unwrap();
        assert_eq!(items.len(), 2);
        assert_eq!(items[0].id, "e1");
        assert_eq!(items[0].ext, "m4a");
        assert_eq!(items[1].id, "e2");
        assert_eq!(items[1].stream_url, "https://cdn.example.com/2.m4a");
    }

    #[test]
    fn rejects_empty_or_invalid_payload() {
        assert!(parse_ytdlp_json("   ").is_err());
        assert!(parse_ytdlp_json("not valid json").is_err());
    }
}
