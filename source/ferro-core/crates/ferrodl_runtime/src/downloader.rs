use reqwest::header::{HeaderMap, HeaderName, HeaderValue, CONTENT_RANGE, RANGE};
use serde::{Deserialize, Serialize};
use std::collections::HashMap;
use std::path::Path;
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
use std::sync::Arc;
use std::time::Duration;
use tokio::fs::OpenOptions;
use tokio::io::{AsyncSeekExt, AsyncWriteExt};
use tokio::sync::Mutex;

#[derive(Debug, Clone, Serialize, Deserialize)]
struct ResumeState {
    total_bytes: u64,
    segment_count: u32,
    segment_done: Vec<u64>,
}

fn resume_sidecar_path(output_path: &str) -> String {
    format!("{}.ferro.resume.json", output_path)
}

#[derive(Debug, Clone, Serialize)]
pub struct UrlProbeResult {
    pub url: String,
    pub content_length: i64,
    pub accept_ranges: bool,
    pub content_type: String,
    pub suggested_filename: String,
}

#[derive(Debug, Clone, Serialize)]
pub struct DownloadProgressSnapshot {
    pub id: String,
    pub downloaded_bytes: u64,
    pub total_bytes: u64,
    pub speed_bytes_per_sec: u64,
    pub active_threads: u32,
    pub completed: bool,
    pub error: Option<String>,
}

struct ActiveJob {
    downloaded: Arc<AtomicU64>,
    baseline: Arc<AtomicU64>,
    total: Arc<AtomicU64>,
    cancelled: Arc<AtomicBool>,
    threads: u32,
    started_at: std::time::Instant,
}

struct JobDropGuard {
    cancelled: Arc<AtomicBool>,
}

impl Drop for JobDropGuard {
    fn drop(&mut self) {
        self.cancelled.store(true, Ordering::Relaxed);
    }
}

pub struct RustDownloadManager {
    client: reqwest::Client,
    jobs: Arc<Mutex<HashMap<String, ActiveJob>>>,
}

fn is_hls_playlist_content_type(content_type: &str) -> bool {
    let ct = content_type
        .split(';')
        .next()
        .unwrap_or("")
        .trim()
        .to_ascii_lowercase();
    matches!(
        ct.as_str(),
        "application/vnd.apple.mpegurl"
            | "application/x-mpegurl"
            | "audio/mpegurl"
            | "audio/x-mpegurl"
    )
}

fn build_header_map(headers: &HashMap<String, String>) -> Result<HeaderMap, String> {
    let mut map = HeaderMap::new();
    for (k, v) in headers {
        let key_trimmed = k.trim();
        // Never request gzip/br/deflate for binary media downloads so raw bytes are never corrupted.
        if key_trimmed.eq_ignore_ascii_case("accept-encoding") {
            continue;
        }
        let name = HeaderName::from_bytes(key_trimmed.as_bytes())
            .map_err(|e| format!("Invalid header name '{}': {}", k, e))?;
        let val = HeaderValue::from_str(v.trim())
            .map_err(|e| format!("Invalid header value for '{}': {}", k, e))?;
        map.insert(name, val);
    }
    Ok(map)
}

impl Default for RustDownloadManager {
    fn default() -> Self {
        Self::new()
    }
}

impl RustDownloadManager {
    pub fn new() -> Self {
        let client = reqwest::Client::builder()
            .user_agent("FerroDL/0.1 (Rust Core)")
            .connect_timeout(Duration::from_secs(15))
            .read_timeout(Duration::from_secs(30))
            .build()
            .expect("Failed to initialize reqwest client");
        Self {
            client,
            jobs: Arc::new(Mutex::new(HashMap::new())),
        }
    }

    pub async fn probe_url(&self, url: &str) -> Result<UrlProbeResult, String> {
        self.probe_url_with_headers(url, &HashMap::new()).await
    }

    pub async fn probe_url_with_headers(
        &self,
        url: &str,
        headers: &HashMap<String, String>,
    ) -> Result<UrlProbeResult, String> {
        let header_map = build_header_map(headers)?;
        let resp = self
            .client
            .head(url)
            .headers(header_map.clone())
            .send()
            .await
            .map_err(|e| e.to_string())?;

        let (content_length, accept_ranges, content_type) = if resp.status().is_success() {
            let cl = resp
                .headers()
                .get(reqwest::header::CONTENT_LENGTH)
                .and_then(|v| v.to_str().ok())
                .and_then(|s| s.parse::<i64>().ok())
                .unwrap_or(-1);
            let ar = resp
                .headers()
                .get(reqwest::header::ACCEPT_RANGES)
                .and_then(|v| v.to_str().ok())
                .map(|v| v.eq_ignore_ascii_case("bytes"))
                .unwrap_or(false);
            let ct = resp
                .headers()
                .get(reqwest::header::CONTENT_TYPE)
                .and_then(|v| v.to_str().ok())
                .unwrap_or("application/octet-stream")
                .to_string();
            (cl, ar, ct)
        } else if resp.status() == reqwest::StatusCode::METHOD_NOT_ALLOWED
            || resp.status() == reqwest::StatusCode::FORBIDDEN
            || resp.status() == reqwest::StatusCode::NOT_IMPLEMENTED
        {
            // Fallback for video CDNs (e.g. googlevideo) that reject HEAD: probe with GET bytes=0-0
            let range_resp = self
                .client
                .get(url)
                .headers(header_map)
                .header(RANGE, "bytes=0-0")
                .send()
                .await
                .map_err(|e| e.to_string())?;
            if !range_resp.status().is_success()
                && range_resp.status() != reqwest::StatusCode::PARTIAL_CONTENT
            {
                return Err(format!("HTTP error {}", range_resp.status()));
            }
            let ar = range_resp.status() == reqwest::StatusCode::PARTIAL_CONTENT;
            let cl = range_resp
                .headers()
                .get(CONTENT_RANGE)
                .and_then(|v| v.to_str().ok())
                .and_then(|s| s.rsplit('/').next())
                .and_then(|s| s.parse::<i64>().ok())
                .or_else(|| {
                    range_resp
                        .headers()
                        .get(reqwest::header::CONTENT_LENGTH)
                        .and_then(|v| v.to_str().ok())
                        .and_then(|s| s.parse::<i64>().ok())
                })
                .unwrap_or(-1);
            let ct = range_resp
                .headers()
                .get(reqwest::header::CONTENT_TYPE)
                .and_then(|v| v.to_str().ok())
                .unwrap_or("application/octet-stream")
                .to_string();
            (cl, ar, ct)
        } else {
            return Err(format!("HTTP error {}", resp.status()));
        };

        let suggested_filename = url
            .split('?')
            .next()
            .and_then(|u| u.rsplit('/').next())
            .filter(|s| !s.is_empty())
            .unwrap_or("ferrodl_media.mp4")
            .to_string();

        Ok(UrlProbeResult {
            url: url.to_string(),
            content_length,
            accept_ranges,
            content_type,
            suggested_filename,
        })
    }

    /// Executes an async multi-segment HTTP Range download with zero-GC streaming to disk.
    pub async fn download_segmented(
        &self,
        id: String,
        url: String,
        output_path: String,
        threads: u32,
        speed_limit_kbps: u64,
    ) -> Result<DownloadProgressSnapshot, String> {
        self.download_segmented_with_headers(
            id,
            url,
            output_path,
            threads,
            speed_limit_kbps,
            HashMap::new(),
        )
        .await
    }

    /// Executes an async multi-segment HTTP Range download with optional custom HTTP headers.
    /// Always cleans up the `ActiveJob` entry on completion, cancellation, or error.
    pub async fn download_segmented_with_headers(
        &self,
        id: String,
        url: String,
        output_path: String,
        threads: u32,
        speed_limit_kbps: u64,
        headers: HashMap<String, String>,
    ) -> Result<DownloadProgressSnapshot, String> {
        self.download_segmented_with_options(
            id,
            url,
            output_path,
            threads,
            speed_limit_kbps,
            headers,
            false,
        )
        .await
    }

    /// Executes an async multi-segment HTTP Range download with custom headers and HTTP Range resume.
    #[allow(clippy::too_many_arguments)]
    pub async fn download_segmented_with_options(
        &self,
        id: String,
        url: String,
        output_path: String,
        threads: u32,
        speed_limit_kbps: u64,
        headers: HashMap<String, String>,
        resume: bool,
    ) -> Result<DownloadProgressSnapshot, String> {
        let header_map = build_header_map(&headers)?;
        let probe = self.probe_url_with_headers(&url, &headers).await?;
        if is_hls_playlist_content_type(&probe.content_type) {
            return Err(format!(
                "Refusing to save HLS playlist response ({})",
                probe.content_type
            ));
        }
        let total_bytes = probe.content_length.max(0) as u64;
        let segment_count = if probe.accept_ranges && total_bytes > 512 * 1024 {
            threads.clamp(1, 8)
        } else {
            1
        };

        let downloaded = Arc::new(AtomicU64::new(0));
        let baseline = Arc::new(AtomicU64::new(0));
        let total = Arc::new(AtomicU64::new(total_bytes));
        let cancelled = Arc::new(AtomicBool::new(false));
        let started_at = std::time::Instant::now();

        {
            let mut guard = self.jobs.lock().await;
            guard.insert(
                id.clone(),
                ActiveJob {
                    downloaded: downloaded.clone(),
                    baseline: baseline.clone(),
                    total: total.clone(),
                    cancelled: cancelled.clone(),
                    threads: segment_count,
                    started_at,
                },
            );
        }

        let _cancel_on_drop = JobDropGuard {
            cancelled: cancelled.clone(),
        };

        let download_result = self
            .execute_download_segments(
                &url,
                &output_path,
                total_bytes,
                probe.accept_ranges,
                segment_count,
                speed_limit_kbps,
                header_map,
                resume,
                downloaded.clone(),
                baseline.clone(),
                cancelled.clone(),
            )
            .await;

        // Always clean up finished/failed/cancelled ActiveJob entry
        {
            let mut guard = self.jobs.lock().await;
            guard.remove(&id);
        }

        download_result?;

        let elapsed_secs = started_at.elapsed().as_secs().max(1);
        let final_bytes = downloaded.load(Ordering::Relaxed);
        let session_bytes = final_bytes.saturating_sub(baseline.load(Ordering::Relaxed));
        Ok(DownloadProgressSnapshot {
            id,
            downloaded_bytes: final_bytes,
            total_bytes: total_bytes.max(final_bytes),
            speed_bytes_per_sec: session_bytes / elapsed_secs,
            active_threads: segment_count,
            completed: true,
            error: None,
        })
    }

    #[allow(clippy::too_many_arguments)]
    async fn execute_download_segments(
        &self,
        url: &str,
        output_path: &str,
        total_bytes: u64,
        accept_ranges: bool,
        segment_count: u32,
        speed_limit_kbps: u64,
        header_map: HeaderMap,
        resume: bool,
        downloaded: Arc<AtomicU64>,
        baseline: Arc<AtomicU64>,
        cancelled: Arc<AtomicBool>,
    ) -> Result<(), String> {
        let sidecar = resume_sidecar_path(output_path);

        if segment_count == 1 {
            let existing_len = if resume && Path::new(output_path).exists() {
                tokio::fs::metadata(output_path)
                    .await
                    .map(|m| m.len())
                    .unwrap_or(0)
            } else {
                0
            };

            if resume && total_bytes > 0 && existing_len == total_bytes {
                baseline.store(total_bytes, Ordering::Relaxed);
                downloaded.store(total_bytes, Ordering::Relaxed);
                let _ = tokio::fs::remove_file(&sidecar).await;
                return Ok(());
            }

            let can_resume_single =
                resume && accept_ranges && existing_len > 0 && (total_bytes == 0 || existing_len < total_bytes);

            let mut req = self.client.get(url).headers(header_map);
            if can_resume_single {
                req = req.header(RANGE, format!("bytes={}-", existing_len));
            }
            let mut resp = req.send().await.map_err(|e| e.to_string())?;
            if cancelled.load(Ordering::Relaxed) {
                return Err("Paused by user".to_string());
            }

            let resumed_ok = can_resume_single && resp.status() == reqwest::StatusCode::PARTIAL_CONTENT;
            if !resumed_ok && !resp.status().is_success() {
                return Err(format!("HTTP error {}", resp.status()));
            }

            let mut f = if resumed_ok {
                baseline.store(existing_len, Ordering::Relaxed);
                downloaded.store(existing_len, Ordering::Relaxed);
                let mut file = OpenOptions::new()
                    .write(true)
                    .open(output_path)
                    .await
                    .map_err(|e| e.to_string())?;
                file.seek(std::io::SeekFrom::Start(existing_len))
                    .await
                    .map_err(|e| e.to_string())?;
                file
            } else {
                OpenOptions::new()
                    .create(true)
                    .write(true)
                    .truncate(true)
                    .open(output_path)
                    .await
                    .map_err(|e| e.to_string())?
            };

            let limit_bps = if speed_limit_kbps > 0 {
                speed_limit_kbps * 1024
            } else {
                0
            };
            let mut window_start = std::time::Instant::now();
            let mut window_bytes: u64 = 0;

            while let Some(chunk) = resp.chunk().await.map_err(|e| e.to_string())? {
                if cancelled.load(Ordering::Relaxed) {
                    let _ = f.flush().await;
                    return Err("Paused by user".to_string());
                }
                f.write_all(&chunk).await.map_err(|e| e.to_string())?;
                let len = chunk.len() as u64;
                downloaded.fetch_add(len, Ordering::Relaxed);
                window_bytes += len;

                if limit_bps > 0 && window_bytes >= limit_bps {
                    let elapsed = window_start.elapsed();
                    if elapsed < Duration::from_secs(1) {
                        tokio::time::sleep(Duration::from_secs(1) - elapsed).await;
                    }
                    window_start = std::time::Instant::now();
                    window_bytes = 0;
                }
            }
            f.flush().await.map_err(|e| e.to_string())?;
            let _ = tokio::fs::remove_file(&sidecar).await;
            return Ok(());
        }

        // Multi-segment HTTP Range download with optional sidecar resume
        let existing_resume: Option<ResumeState> = if resume && Path::new(output_path).exists() {
            tokio::fs::read_to_string(&sidecar)
                .await
                .ok()
                .and_then(|s| serde_json::from_str::<ResumeState>(&s).ok())
                .filter(|st| {
                    st.total_bytes == total_bytes
                        && st.segment_count == segment_count
                        && st.segment_done.len() == segment_count as usize
                })
        } else {
            None
        };

        let initial_done = if let Some(state) = existing_resume {
            let already: u64 = state.segment_done.iter().sum();
            baseline.store(already, Ordering::Relaxed);
            downloaded.store(already, Ordering::Relaxed);
            state.segment_done
        } else {
            let file = OpenOptions::new()
                .create(true)
                .write(true)
                .truncate(true)
                .open(output_path)
                .await
                .map_err(|e| e.to_string())?;
            if total_bytes > 0 {
                file.set_len(total_bytes).await.map_err(|e| e.to_string())?;
            }
            drop(file);
            vec![0u64; segment_count as usize]
        };

        let resume_offsets = Arc::new(Mutex::new(initial_done.clone()));
        let chunk_size = total_bytes / segment_count as u64;

        let mut handles = Vec::new();
        for idx in 0..segment_count {
            let seg_start = idx as u64 * chunk_size;
            let seg_end = if idx == segment_count - 1 {
                total_bytes.saturating_sub(1)
            } else {
                ((idx as u64 + 1) * chunk_size).saturating_sub(1)
            };
            let already_done = initial_done[idx as usize];
            let seg_len = seg_end - seg_start + 1;
            if already_done >= seg_len {
                continue;
            }
            let start = seg_start + already_done;
            let end = seg_end;

            let client = self.client.clone();
            let url = url.to_string();
            let path = output_path.to_string();
            let sidecar_path = sidecar.clone();
            let headers = header_map.clone();
            let downloaded_ref = downloaded.clone();
            let cancelled_ref = cancelled.clone();
            let offsets_ref = resume_offsets.clone();
            let per_thread_limit = if speed_limit_kbps > 0 {
                (speed_limit_kbps * 1024) / segment_count.max(1) as u64
            } else {
                0
            };

            handles.push(tokio::spawn(async move {
                if cancelled_ref.load(Ordering::Relaxed) {
                    return Err("Paused by user".to_string());
                }
                let req = client
                    .get(&url)
                    .headers(headers)
                    .header(RANGE, format!("bytes={}-{}", start, end));
                let mut resp = req.send().await.map_err(|e| e.to_string())?;
                if cancelled_ref.load(Ordering::Relaxed) {
                    return Err("Paused by user".to_string());
                }
                if resp.status() != reqwest::StatusCode::PARTIAL_CONTENT {
                    return Err(format!(
                        "Server ignored Range request (expected 206, got HTTP {})",
                        resp.status()
                    ));
                }

                let mut f = OpenOptions::new()
                    .write(true)
                    .open(&path)
                    .await
                    .map_err(|e| e.to_string())?;
                f.seek(std::io::SeekFrom::Start(start))
                    .await
                    .map_err(|e| e.to_string())?;

                let mut window_start = std::time::Instant::now();
                let mut window_bytes: u64 = 0;
                let mut seg_written = already_done;
                let mut since_checkpoint: u64 = 0;

                while let Some(chunk) = resp.chunk().await.map_err(|e| e.to_string())? {
                    if cancelled_ref.load(Ordering::Relaxed) {
                        let _ = f.flush().await;
                        let mut guard = offsets_ref.lock().await;
                        guard[idx as usize] = seg_written;
                        let state = ResumeState {
                            total_bytes,
                            segment_count,
                            segment_done: guard.clone(),
                        };
                        if let Ok(json) = serde_json::to_string(&state) {
                            let _ = tokio::fs::write(&sidecar_path, json).await;
                        }
                        return Err("Paused by user".to_string());
                    }
                    let len = chunk.len() as u64;
                    if seg_written + len > seg_len {
                        return Err("The server sent more than the requested range".to_string());
                    }
                    f.write_all(&chunk).await.map_err(|e| e.to_string())?;
                    seg_written += len;
                    since_checkpoint += len;
                    downloaded_ref.fetch_add(len, Ordering::Relaxed);
                    window_bytes += len;

                    if since_checkpoint >= 128 * 1024 {
                        since_checkpoint = 0;
                        let mut guard = offsets_ref.lock().await;
                        guard[idx as usize] = seg_written;
                        let state = ResumeState {
                            total_bytes,
                            segment_count,
                            segment_done: guard.clone(),
                        };
                        if let Ok(json) = serde_json::to_string(&state) {
                            let _ = tokio::fs::write(&sidecar_path, json).await;
                        }
                    }

                    if per_thread_limit > 0 && window_bytes >= per_thread_limit {
                        let elapsed = window_start.elapsed();
                        if elapsed < Duration::from_secs(1) {
                            tokio::time::sleep(Duration::from_secs(1) - elapsed).await;
                        }
                        window_start = std::time::Instant::now();
                        window_bytes = 0;
                    }
                }
                f.flush().await.map_err(|e| e.to_string())?;
                {
                    let mut guard = offsets_ref.lock().await;
                    guard[idx as usize] = seg_written;
                }
                Ok::<(), String>(())
            }));
        }

        let mut first_err: Option<String> = None;
        for h in handles {
            match h.await {
                Ok(Ok(())) => {}
                Ok(Err(e)) => {
                    cancelled.store(true, Ordering::Relaxed);
                    if first_err.is_none() {
                        first_err = Some(e);
                    }
                }
                Err(e) => {
                    cancelled.store(true, Ordering::Relaxed);
                    if first_err.is_none() {
                        first_err = Some(e.to_string());
                    }
                }
            }
        }

        if let Some(err) = first_err {
            // Persist latest segment progress so completed/partial segments are not re-downloaded on resume
            let guard = resume_offsets.lock().await;
            if guard.iter().any(|&v| v > 0) {
                let state = ResumeState {
                    total_bytes,
                    segment_count,
                    segment_done: guard.clone(),
                };
                if let Ok(json) = serde_json::to_string(&state) {
                    let _ = tokio::fs::write(&sidecar, json).await;
                }
            }
            Err(err)
        } else {
            let _ = tokio::fs::remove_file(&sidecar).await;
            Ok(())
        }
    }

    pub async fn pause_download(&self, id: &str) {
        let guard = self.jobs.lock().await;
        if let Some(job) = guard.get(id) {
            job.cancelled.store(true, Ordering::Relaxed);
        }
    }

    pub async fn snapshot(&self, id: &str) -> Option<DownloadProgressSnapshot> {
        let guard = self.jobs.lock().await;
        guard.get(id).map(|job| {
            let dl = job.downloaded.load(Ordering::Relaxed);
            let base = job.baseline.load(Ordering::Relaxed);
            let total = job.total.load(Ordering::Relaxed);
            let elapsed = job.started_at.elapsed().as_secs().max(1);
            let session_dl = dl.saturating_sub(base);
            DownloadProgressSnapshot {
                id: id.to_string(),
                downloaded_bytes: dl,
                total_bytes: total,
                speed_bytes_per_sec: session_dl / elapsed,
                active_threads: job.threads,
                completed: total > 0 && dl >= total,
                error: None,
            }
        })
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use tokio::io::AsyncReadExt;
    use tokio::net::TcpListener;

    async fn spawn_mock_http_server(
        responses: Vec<String>,
    ) -> (String, tokio::task::JoinHandle<Vec<String>>) {
        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        let handle = tokio::spawn(async move {
            let mut captured_requests = Vec::new();
            for resp_str in responses {
                let (mut socket, _) = listener.accept().await.unwrap();
                let mut buf = vec![0u8; 4096];
                let n = socket.read(&mut buf).await.unwrap_or(0);
                captured_requests.push(String::from_utf8_lossy(&buf[..n]).to_string());
                let _ = socket.write_all(resp_str.as_bytes()).await;
                let _ = socket.shutdown().await;
            }
            captured_requests
        });
        (format!("http://{}", addr), handle)
    }

    #[tokio::test]
    async fn probe_url_rejects_non_success_http_status() {
        let (base_url, server) = spawn_mock_http_server(vec![
            "HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".to_string(),
        ])
        .await;

        let mgr = RustDownloadManager::new();
        let res = mgr.probe_url(&format!("{}/missing.mp4", base_url)).await;
        assert!(res.is_err());
        assert!(res.unwrap_err().contains("404"));
        let _ = server.await;
    }

    #[tokio::test]
    async fn download_forwards_custom_headers_and_cleans_up_job() {
        let body = "hello ferrodl rust core";
        let head_resp = format!(
            "HTTP/1.1 200 OK\r\nContent-Length: {}\r\nContent-Type: audio/mpeg\r\nConnection: close\r\n\r\n",
            body.len()
        );
        let get_resp = format!(
            "HTTP/1.1 200 OK\r\nContent-Length: {}\r\nContent-Type: audio/mpeg\r\nConnection: close\r\n\r\n{}",
            body.len(),
            body
        );
        let (base_url, server) = spawn_mock_http_server(vec![head_resp, get_resp]).await;

        let out_path = std::env::temp_dir()
            .join(format!("ferrodl_dl_test_{}.bin", std::process::id()))
            .to_string_lossy()
            .to_string();

        let mut headers = HashMap::new();
        headers.insert("Referer".to_string(), "https://example.com/watch".to_string());
        headers.insert("X-Ferro-Token".to_string(), "abc123".to_string());

        let mgr = RustDownloadManager::new();
        let snap = mgr
            .download_segmented_with_headers(
                "job-1".to_string(),
                format!("{}/clip.mp3", base_url),
                out_path.clone(),
                4,
                0,
                headers,
            )
            .await
            .expect("download should succeed");

        assert!(snap.completed);
        assert_eq!(snap.downloaded_bytes, body.len() as u64);
        assert!(mgr.snapshot("job-1").await.is_none(), "ActiveJob should be cleaned up");

        let written = std::fs::read_to_string(&out_path).unwrap();
        assert_eq!(written, body);
        let _ = std::fs::remove_file(&out_path);

        let requests = server.await.unwrap();
        assert_eq!(requests.len(), 2);
        assert!(requests[0].to_lowercase().contains("referer: https://example.com/watch"));
        assert!(requests[1].to_lowercase().contains("x-ferro-token: abc123"));
    }

    #[test]
    fn build_header_map_strips_accept_encoding() {
        let mut headers = HashMap::new();
        headers.insert("Accept-Encoding".to_string(), "gzip, deflate, br".to_string());
        headers.insert("accept-encoding".to_string(), "gzip".to_string());
        headers.insert("Referer".to_string(), "https://example.com/".to_string());
        let map = build_header_map(&headers).unwrap();
        assert!(map.get(reqwest::header::ACCEPT_ENCODING).is_none());
        assert_eq!(
            map.get(reqwest::header::REFERER).and_then(|v| v.to_str().ok()),
            Some("https://example.com/")
        );
    }

    #[test]
    fn is_hls_playlist_content_type_detects_mpegurl_variants() {
        assert!(is_hls_playlist_content_type("application/vnd.apple.mpegurl"));
        assert!(is_hls_playlist_content_type("application/x-mpegURL; charset=utf-8"));
        assert!(is_hls_playlist_content_type("audio/mpegurl"));
        assert!(!is_hls_playlist_content_type("video/mp4"));
        assert!(!is_hls_playlist_content_type("application/octet-stream"));
    }

    #[tokio::test]
    async fn download_cleans_up_active_job_on_http_500() {
        let head_resp =
            "HTTP/1.1 200 OK\r\nContent-Length: 100\r\nConnection: close\r\n\r\n".to_string();
        let get_resp =
            "HTTP/1.1 500 Internal Server Error\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                .to_string();
        let (base_url, server) = spawn_mock_http_server(vec![head_resp, get_resp]).await;

        let out_path = std::env::temp_dir()
            .join(format!("ferrodl_dl_err_{}.bin", std::process::id()))
            .to_string_lossy()
            .to_string();

        let mgr = RustDownloadManager::new();
        let res = mgr
            .download_segmented(
                "job-err".to_string(),
                format!("{}/fail.mp4", base_url),
                out_path.clone(),
                1,
                0,
            )
            .await;

        assert!(res.is_err());
        assert!(res.unwrap_err().contains("500"));
        assert!(
            mgr.snapshot("job-err").await.is_none(),
            "ActiveJob must be removed after failure"
        );
        let _ = std::fs::remove_file(&out_path);
        let _ = server.await;
    }

    #[tokio::test]
    async fn download_multi_segment_range_206_assembles_exact_bytes() {
        let total_len: usize = 600 * 1024; // > 512 KiB triggers multi-segment Range mode
        let payload: Vec<u8> = (0..total_len).map(|i| ((i * 31 + 7) % 251) as u8).collect();
        let payload_arc = Arc::new(payload.clone());

        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        let server = tokio::spawn(async move {
            // Expect 1 HEAD + 4 ranged GET requests
            for _ in 0..5 {
                let (mut socket, _) = listener.accept().await.unwrap();
                let payload_ref = payload_arc.clone();
                tokio::spawn(async move {
                    let mut buf = vec![0u8; 4096];
                    let n = socket.read(&mut buf).await.unwrap_or(0);
                    let req = String::from_utf8_lossy(&buf[..n]).to_string();
                    if req.starts_with("HEAD ") {
                        let resp = format!(
                            "HTTP/1.1 200 OK\r\nContent-Length: {}\r\nAccept-Ranges: bytes\r\nContent-Type: video/mp4\r\nConnection: close\r\n\r\n",
                            payload_ref.len()
                        );
                        let _ = socket.write_all(resp.as_bytes()).await;
                    } else if let Some(range_line) = req
                        .lines()
                        .find(|l| l.to_ascii_lowercase().starts_with("range:"))
                    {
                        let spec = range_line.split("bytes=").nth(1).unwrap().trim();
                        let mut parts = spec.split('-');
                        let start: usize = parts.next().unwrap().parse().unwrap();
                        let end: usize = parts.next().unwrap().parse().unwrap();
                        let slice = &payload_ref[start..=end];
                        let header = format!(
                            "HTTP/1.1 206 Partial Content\r\nContent-Length: {}\r\nContent-Range: bytes {}-{}/{}\r\nConnection: close\r\n\r\n",
                            slice.len(),
                            start,
                            end,
                            payload_ref.len()
                        );
                        let _ = socket.write_all(header.as_bytes()).await;
                        let _ = socket.write_all(slice).await;
                    }
                    let _ = socket.shutdown().await;
                });
            }
        });

        let out_path = std::env::temp_dir()
            .join(format!("ferrodl_dl_range206_{}.bin", std::process::id()))
            .to_string_lossy()
            .to_string();

        let mgr = RustDownloadManager::new();
        let snap = mgr
            .download_segmented(
                "job-range-ok".to_string(),
                format!("http://{}/movie.mp4", addr),
                out_path.clone(),
                4,
                0,
            )
            .await
            .expect("multi-segment 206 download should succeed");

        assert!(snap.completed);
        assert_eq!(snap.active_threads, 4);
        assert_eq!(snap.downloaded_bytes, total_len as u64);
        assert!(mgr.snapshot("job-range-ok").await.is_none());

        let written = std::fs::read(&out_path).unwrap();
        assert_eq!(written.len(), payload.len());
        assert_eq!(written, payload);

        let _ = std::fs::remove_file(&out_path);
        let _ = server.await;
    }

    #[tokio::test]
    async fn download_multi_segment_rejects_200_ok_without_corrupting() {
        let total_len: usize = 600 * 1024; // > 512 KiB triggers multi-segment mode
        let head_resp = format!(
            "HTTP/1.1 200 OK\r\nContent-Length: {}\r\nAccept-Ranges: bytes\r\nConnection: close\r\n\r\n",
            total_len
        );
        // Server ignores Range header and returns 200 OK instead of 206
        let bad_get_resp =
            "HTTP/1.1 200 OK\r\nContent-Length: 4\r\nConnection: close\r\n\r\ntest".to_string();
        let (base_url, server) =
            spawn_mock_http_server(vec![head_resp, bad_get_resp.clone(), bad_get_resp]).await;

        let out_path = std::env::temp_dir()
            .join(format!("ferrodl_dl_range200_{}.bin", std::process::id()))
            .to_string_lossy()
            .to_string();

        let mgr = RustDownloadManager::new();
        let res = mgr
            .download_segmented(
                "job-range-bad".to_string(),
                format!("{}/bad_range.mp4", base_url),
                out_path.clone(),
                2,
                0,
            )
            .await;

        assert!(res.is_err());
        assert!(res.unwrap_err().contains("206"));
        assert!(mgr.snapshot("job-range-bad").await.is_none());

        let _ = std::fs::remove_file(&out_path);
        let _ = server.await;
    }

    #[tokio::test]
    async fn probe_url_falls_back_to_get_range_on_405() {
        let head_405 =
            "HTTP/1.1 405 Method Not Allowed\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                .to_string();
        let get_206 =
            "HTTP/1.1 206 Partial Content\r\nContent-Length: 1\r\nContent-Range: bytes 0-0/1048576\r\nContent-Type: video/webm\r\nConnection: close\r\n\r\nx"
                .to_string();
        let (base_url, server) = spawn_mock_http_server(vec![head_405, get_206]).await;

        let mgr = RustDownloadManager::new();
        let probe = mgr
            .probe_url(&format!("{}/stream.webm", base_url))
            .await
            .expect("405 fallback probe should succeed");
        assert_eq!(probe.content_length, 1_048_576);
        assert!(probe.accept_ranges);
        assert_eq!(probe.content_type, "video/webm");
        let _ = server.await;
    }

    #[tokio::test]
    async fn download_single_stream_resumes_with_range_header() {
        let full_body = b"0123456789abcdefghijklmnopqrstuvwxyz";
        let prefix = &full_body[..10];
        let suffix = &full_body[10..];

        let head_resp = format!(
            "HTTP/1.1 200 OK\r\nContent-Length: {}\r\nAccept-Ranges: bytes\r\nConnection: close\r\n\r\n",
            full_body.len()
        );
        let get_206_resp = format!(
            "HTTP/1.1 206 Partial Content\r\nContent-Length: {}\r\nContent-Range: bytes 10-{}/{}\r\nConnection: close\r\n\r\n{}",
            suffix.len(),
            full_body.len() - 1,
            full_body.len(),
            String::from_utf8_lossy(suffix)
        );
        let (base_url, server) = spawn_mock_http_server(vec![head_resp, get_206_resp]).await;

        let out_path = std::env::temp_dir()
            .join(format!("ferrodl_dl_resume_single_{}.bin", std::process::id()))
            .to_string_lossy()
            .to_string();
        std::fs::write(&out_path, prefix).unwrap();

        let mgr = RustDownloadManager::new();
        let snap = mgr
            .download_segmented_with_options(
                "job-resume-1".to_string(),
                format!("{}/partial.mp4", base_url),
                out_path.clone(),
                1,
                0,
                HashMap::new(),
                true,
            )
            .await
            .expect("resumed single-stream download should succeed");

        assert!(snap.completed);
        assert_eq!(snap.downloaded_bytes, full_body.len() as u64);
        assert_eq!(std::fs::read(&out_path).unwrap(), full_body);

        let requests = server.await.unwrap();
        assert!(requests[1].to_lowercase().contains("range: bytes=10-"));
        let _ = std::fs::remove_file(&out_path);
    }

    #[tokio::test]
    async fn download_multi_segment_resumes_from_sidecar_and_cleans_up() {
        let total_len: usize = 600 * 1024;
        let payload: Vec<u8> = (0..total_len).map(|i| ((i * 17 + 3) % 251) as u8).collect();
        let chunk_size = total_len / 2;

        // Pre-populate segment 0 completely and half of segment 1
        let out_path = std::env::temp_dir()
            .join(format!("ferrodl_dl_resume_multi_{}.bin", std::process::id()))
            .to_string_lossy()
            .to_string();
        let mut partial = vec![0u8; total_len];
        partial[..chunk_size].copy_from_slice(&payload[..chunk_size]);
        let seg1_done = chunk_size / 2;
        partial[chunk_size..chunk_size + seg1_done]
            .copy_from_slice(&payload[chunk_size..chunk_size + seg1_done]);
        std::fs::write(&out_path, &partial).unwrap();

        let sidecar = resume_sidecar_path(&out_path);
        let state = ResumeState {
            total_bytes: total_len as u64,
            segment_count: 2,
            segment_done: vec![chunk_size as u64, seg1_done as u64],
        };
        std::fs::write(&sidecar, serde_json::to_string(&state).unwrap()).unwrap();

        let payload_arc = Arc::new(payload.clone());
        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        let server = tokio::spawn(async move {
            // Expect only 1 HEAD + 1 ranged GET (for remaining half of segment 1!)
            for _ in 0..2 {
                let (mut socket, _) = listener.accept().await.unwrap();
                let payload_ref = payload_arc.clone();
                tokio::spawn(async move {
                    let mut buf = vec![0u8; 4096];
                    let n = socket.read(&mut buf).await.unwrap_or(0);
                    let req = String::from_utf8_lossy(&buf[..n]).to_string();
                    if req.starts_with("HEAD ") {
                        let resp = format!(
                            "HTTP/1.1 200 OK\r\nContent-Length: {}\r\nAccept-Ranges: bytes\r\nConnection: close\r\n\r\n",
                            payload_ref.len()
                        );
                        let _ = socket.write_all(resp.as_bytes()).await;
                    } else if let Some(range_line) = req
                        .lines()
                        .find(|l| l.to_ascii_lowercase().starts_with("range:"))
                    {
                        let spec = range_line.split("bytes=").nth(1).unwrap().trim();
                        let mut parts = spec.split('-');
                        let start: usize = parts.next().unwrap().parse().unwrap();
                        let end: usize = parts.next().unwrap().parse().unwrap();
                        let slice = &payload_ref[start..=end];
                        let header = format!(
                            "HTTP/1.1 206 Partial Content\r\nContent-Length: {}\r\nContent-Range: bytes {}-{}/{}\r\nConnection: close\r\n\r\n",
                            slice.len(),
                            start,
                            end,
                            payload_ref.len()
                        );
                        let _ = socket.write_all(header.as_bytes()).await;
                        let _ = socket.write_all(slice).await;
                    }
                    let _ = socket.shutdown().await;
                });
            }
        });

        let mgr = RustDownloadManager::new();
        let snap = mgr
            .download_segmented_with_options(
                "job-resume-multi".to_string(),
                format!("http://{}/resumed.mp4", addr),
                out_path.clone(),
                2,
                0,
                HashMap::new(),
                true,
            )
            .await
            .expect("multi-segment resume should succeed");

        assert!(snap.completed);
        assert_eq!(snap.downloaded_bytes, total_len as u64);
        // Speed must only count the newly transferred remaining bytes, not the pre-existing 75%
        assert!(snap.speed_bytes_per_sec <= (chunk_size - seg1_done) as u64);
        assert_eq!(std::fs::read(&out_path).unwrap(), payload);
        assert!(!Path::new(&sidecar).exists(), "sidecar must be deleted on completion");

        let _ = std::fs::remove_file(&out_path);
        let _ = server.await;
    }

    #[tokio::test]
    async fn download_multi_segment_persists_completed_segment_on_peer_failure() {
        let total_len: usize = 600 * 1024;
        let payload: Vec<u8> = (0..total_len).map(|i| (i % 251) as u8).collect();
        let chunk_size = total_len / 2;
        let payload_arc = Arc::new(payload.clone());

        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        let server = tokio::spawn(async move {
            // 1 HEAD + 2 ranged GETs: segment 0 succeeds, segment 1 fails with 500
            for _ in 0..3 {
                let (mut socket, _) = listener.accept().await.unwrap();
                let payload_ref = payload_arc.clone();
                tokio::spawn(async move {
                    let mut buf = vec![0u8; 4096];
                    let n = socket.read(&mut buf).await.unwrap_or(0);
                    let req = String::from_utf8_lossy(&buf[..n]).to_string();
                    if req.starts_with("HEAD ") {
                        let resp = format!(
                            "HTTP/1.1 200 OK\r\nContent-Length: {}\r\nAccept-Ranges: bytes\r\nConnection: close\r\n\r\n",
                            payload_ref.len()
                        );
                        let _ = socket.write_all(resp.as_bytes()).await;
                    } else if let Some(range_line) = req
                        .lines()
                        .find(|l| l.to_ascii_lowercase().starts_with("range:"))
                    {
                        let spec = range_line.split("bytes=").nth(1).unwrap().trim();
                        let mut parts = spec.split('-');
                        let start: usize = parts.next().unwrap().parse().unwrap();
                        let end: usize = parts.next().unwrap().parse().unwrap();
                        if start == 0 {
                            let slice = &payload_ref[start..=end];
                            let header = format!(
                                "HTTP/1.1 206 Partial Content\r\nContent-Length: {}\r\nContent-Range: bytes {}-{}/{}\r\nConnection: close\r\n\r\n",
                                slice.len(),
                                start,
                                end,
                                payload_ref.len()
                            );
                            let _ = socket.write_all(header.as_bytes()).await;
                            let _ = socket.write_all(slice).await;
                        } else {
                            // Delay slightly so segment 0 completes first, then return 500
                            tokio::time::sleep(Duration::from_millis(40)).await;
                            let resp = "HTTP/1.1 500 Internal Server Error\r\nContent-Length: 0\r\nConnection: close\r\n\r\n";
                            let _ = socket.write_all(resp.as_bytes()).await;
                        }
                    }
                    let _ = socket.shutdown().await;
                });
            }
        });

        let out_path = std::env::temp_dir()
            .join(format!("ferrodl_dl_partial_err_{}.bin", std::process::id()))
            .to_string_lossy()
            .to_string();
        let sidecar = resume_sidecar_path(&out_path);

        let mgr = RustDownloadManager::new();
        let res = mgr
            .download_segmented_with_options(
                "job-partial-err".to_string(),
                format!("http://{}/video.mp4", addr),
                out_path.clone(),
                2,
                0,
                HashMap::new(),
                true,
            )
            .await;

        assert!(res.is_err());
        assert!(Path::new(&sidecar).exists(), "sidecar must be persisted on partial failure");
        let saved: ResumeState =
            serde_json::from_str(&std::fs::read_to_string(&sidecar).unwrap()).unwrap();
        assert_eq!(saved.segment_done[0], chunk_size as u64);
        assert_eq!(saved.segment_done[1], 0);

        let _ = std::fs::remove_file(&out_path);
        let _ = std::fs::remove_file(&sidecar);
        let _ = server.await;
    }
}
