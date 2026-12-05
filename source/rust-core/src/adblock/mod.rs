pub mod updater;

use std::collections::HashSet;
use std::path::Path;
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
use std::sync::{Arc, RwLock};

use adblock::engine::Engine;
use adblock::lists::{FilterSet, ParseOptions};
use adblock::request::Request;
use serde::{Deserialize, Serialize};
use url::Url;

const SEED_YOUTUBE_FILTERS: &str = include_str!("../../filters/seed_youtube.txt");
const LISTS_CONFIG_FILE: &str = "lists_config.json";

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct FilterMetadata {
    pub last_updated_epoch: u64,
    pub active_rule_lines: usize,
    pub loaded_sources: Vec<String>,
    pub etags: std::collections::HashMap<String, String>,
    pub last_modified: std::collections::HashMap<String, String>,
    pub last_error: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
struct ListsConfig {
    disabled_lists: Vec<String>,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ListStatusDto {
    pub id: String,
    pub label: String,
    pub enabled: bool,
    pub loaded: bool,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct StatusSnapshotDto {
    pub enabled: bool,
    pub blocked_count: u64,
    pub active_rule_lines: usize,
    pub last_updated_epoch: u64,
    pub last_error: Option<String>,
    pub lists: Vec<ListStatusDto>,
}

/// Thread-safe adblock engine state shared between Android WebView callbacks and the uAssets updater.
pub struct AdblockState {
    engine: Arc<RwLock<Engine>>,
    blocked_count: AtomicU64,
    enabled: AtomicBool,
    enabled_lists: RwLock<HashSet<String>>,
    metadata: RwLock<FilterMetadata>,
}

impl AdblockState {
    /// Load cached filter files from disk if available, merged with bundled YouTube seed rules.
    pub fn load_initial(filters_dir: &Path) -> Self {
        let enabled_lists = load_enabled_lists(filters_dir);
        let (lists, loaded_sources) = collect_active_lists(filters_dir, &enabled_lists);
        let (engine, rule_lines) = build_engine(&lists);

        let mut meta = updater::read_metadata(filters_dir).unwrap_or_default();
        meta.active_rule_lines = rule_lines;
        meta.loaded_sources = loaded_sources;

        Self {
            engine: Arc::new(RwLock::new(engine)),
            blocked_count: AtomicU64::new(0),
            enabled: AtomicBool::new(true),
            enabled_lists: RwLock::new(enabled_lists),
            metadata: RwLock::new(meta),
        }
    }

    pub fn set_enabled(&self, enabled: bool) {
        self.enabled.store(enabled, Ordering::Relaxed);
    }

    pub fn is_enabled(&self) -> bool {
        self.enabled.load(Ordering::Relaxed)
    }

    pub fn enabled_lists_snapshot(&self) -> HashSet<String> {
        self.enabled_lists
            .read()
            .map(|g| g.clone())
            .unwrap_or_else(|_| default_enabled_lists())
    }

    /// Hot-swap a newly compiled engine and update metadata without restarting the app.
    pub fn swap_engine(&self, new_engine: Engine, new_meta: FilterMetadata) {
        if let Ok(mut guard) = self.engine.write() {
            *guard = new_engine;
        }
        if let Ok(mut meta_guard) = self.metadata.write() {
            *meta_guard = new_meta;
        }
    }

    pub fn set_last_error(&self, err: Option<String>) {
        if let Ok(mut meta_guard) = self.metadata.write() {
            meta_guard.last_error = err;
        }
    }

    pub fn metadata_snapshot(&self) -> FilterMetadata {
        self.metadata
            .read()
            .map(|m| m.clone())
            .unwrap_or_default()
    }

    /// Toggle an individual filter list, persist to disk, and hot-rebuild the engine.
    pub fn set_list_enabled(
        &self,
        file_name: &str,
        is_enabled: bool,
        filters_dir: &Path,
    ) -> Result<String, String> {
        if !updater::list_catalog()
            .iter()
            .any(|s| s.file_name == file_name)
        {
            return Err(format!("Unknown filter list: {}", file_name));
        }

        let snapshot = {
            let mut guard = self
                .enabled_lists
                .write()
                .map_err(|_| "Lock poisoned".to_string())?;
            if is_enabled {
                guard.insert(file_name.to_string());
            } else {
                guard.remove(file_name);
            }
            guard.clone()
        };

        save_enabled_lists(filters_dir, &snapshot)?;

        let (lists, loaded_sources) = collect_active_lists(filters_dir, &snapshot);
        let (engine, rule_lines) = build_engine(&lists);
        let mut meta = self.metadata_snapshot();
        meta.active_rule_lines = rule_lines;
        meta.loaded_sources = loaded_sources;
        self.swap_engine(engine, meta);

        Ok(self.status_json())
    }

    /// Evaluate whether an outbound network request should be blocked by uBlock/EasyList rules.
    pub fn should_block_url(&self, url: &str, source_url: &str, resource_type: &str) -> bool {
        if !self.is_enabled() {
            return false;
        }
        let req = match Request::new(url, source_url, resource_type, "GET") {
            Ok(r) => r,
            Err(_) => return false,
        };
        let matched = self
            .engine
            .read()
            .map(|engine| engine.check_network_request(&req).should_block())
            .unwrap_or(false);
        if matched {
            self.blocked_count.fetch_add(1, Ordering::Relaxed);
        }
        matched
    }

    /// Return CSS hide selectors and uBO scriptlets applicable to the given page URL.
    pub fn cosmetic_for_url(&self, url: &str) -> (Vec<String>, String) {
        if !self.is_enabled() {
            return (Vec::new(), String::new());
        }
        match self.engine.read() {
            Ok(engine) => {
                let res = engine.url_cosmetic_resources(url);
                (res.hide_selectors.into_iter().collect(), res.injected_script)
            }
            Err(_) => (Vec::new(), String::new()),
        }
    }

    pub fn blocked_total(&self) -> u64 {
        self.blocked_count.load(Ordering::Relaxed)
    }

    pub fn status_json(&self) -> String {
        let meta = self.metadata_snapshot();
        let enabled_lists = self.enabled_lists_snapshot();
        let loaded_set: HashSet<&str> = meta.loaded_sources.iter().map(|s| s.as_str()).collect();

        let lists = updater::list_catalog()
            .iter()
            .map(|src| ListStatusDto {
                id: src.file_name.to_string(),
                label: src.label.to_string(),
                enabled: enabled_lists.contains(src.file_name),
                loaded: loaded_set.contains(src.file_name),
            })
            .collect();

        let dto = StatusSnapshotDto {
            enabled: self.is_enabled(),
            blocked_count: self.blocked_total(),
            active_rule_lines: meta.active_rule_lines,
            last_updated_epoch: meta.last_updated_epoch,
            last_error: meta.last_error,
            lists,
        };

        serde_json::to_string(&dto).unwrap_or_else(|_| "{}".to_string())
    }
}

fn default_enabled_lists() -> HashSet<String> {
    updater::list_catalog()
        .iter()
        .map(|s| s.file_name.to_string())
        .collect()
}

fn load_enabled_lists(filters_dir: &Path) -> HashSet<String> {
    let mut all = default_enabled_lists();
    let cfg_path = filters_dir.join(LISTS_CONFIG_FILE);
    if let Ok(raw) = std::fs::read_to_string(cfg_path) {
        if let Ok(cfg) = serde_json::from_str::<ListsConfig>(&raw) {
            for disabled in cfg.disabled_lists {
                all.remove(&disabled);
            }
        }
    }
    all
}

fn save_enabled_lists(filters_dir: &Path, enabled: &HashSet<String>) -> Result<(), String> {
    std::fs::create_dir_all(filters_dir).map_err(|e| e.to_string())?;
    let disabled_lists: Vec<String> = updater::list_catalog()
        .iter()
        .filter(|s| !enabled.contains(s.file_name))
        .map(|s| s.file_name.to_string())
        .collect();
    let cfg = ListsConfig { disabled_lists };
    let json = serde_json::to_string_pretty(&cfg).map_err(|e| e.to_string())?;
    std::fs::write(filters_dir.join(LISTS_CONFIG_FILE), json).map_err(|e| e.to_string())
}

pub(crate) fn collect_active_lists(
    filters_dir: &Path,
    enabled_lists: &HashSet<String>,
) -> (Vec<String>, Vec<String>) {
    let mut lists = vec![SEED_YOUTUBE_FILTERS.to_string()];
    let mut loaded_sources = vec!["bundled:seed_youtube.txt".to_string()];

    for src in updater::list_catalog() {
        if !enabled_lists.contains(src.file_name) {
            continue;
        }
        let path = filters_dir.join(src.file_name);
        if let Ok(content) = std::fs::read_to_string(&path) {
            if !content.is_empty() {
                loaded_sources.push(src.file_name.to_string());
                lists.push(content);
            }
        }
    }

    (lists, loaded_sources)
}

/// Compile raw filter list texts into an `adblock::Engine`.
pub fn build_engine(lists: &[String]) -> (Engine, usize) {
    let mut filter_set = FilterSet::new(false);
    let mut total_lines = 0usize;

    for list in lists {
        total_lines += list
            .lines()
            .map(|l| l.trim())
            .filter(|l| !l.is_empty() && !l.starts_with('!'))
            .count();
        filter_set.add_filter_list(list.clone(), ParseOptions::default());
    }

    (Engine::new_with_filter_set(filter_set), total_lines)
}

pub fn seed_rules_text() -> &'static str {
    SEED_YOUTUBE_FILTERS
}

fn is_google_regional_host(host: &str, prefix: &str) -> bool {
    let Some(rest) = host.strip_prefix(prefix) else {
        return false;
    };
    !rest.is_empty() && rest.split('.').all(|seg| !seg.is_empty() && seg.len() <= 6)
}

pub fn is_google_auth_host(host: &str) -> bool {
    host == "accounts.youtube.com"
        || host == "consent.youtube.com"
        || host == "accounts.google.com"
        || host == "myaccount.google.com"
        || host == "gds.google.com"
        || host == "ogs.google.com"
        || host == "profiles.google.com"
        || host == "consent.google.com"
        || is_google_regional_host(host, "accounts.google.")
        || is_google_regional_host(host, "consent.google.")
}

pub fn is_google_auth_url(url_str: &str) -> bool {
    let Ok(url) = Url::parse(url_str) else {
        return false;
    };
    if url.scheme() != "https" {
        return false;
    }
    let Some(host) = url.host_str().map(|h| h.to_ascii_lowercase()) else {
        return false;
    };
    if is_google_auth_host(&host) {
        return true;
    }
    (host == "www.google.com" || is_google_regional_host(&host, "www.google."))
        && (url.path().starts_with("/accounts")
            || url.path().starts_with("/ServiceLogin")
            || url.path().starts_with("/CheckCookie")
            || url.path().starts_with("/SetSID"))
}

pub fn is_sponsorblock_api_url(url_str: &str) -> bool {
    let Ok(url) = Url::parse(url_str) else {
        return false;
    };
    if url.scheme() != "https" {
        return false;
    }
    url.host_str()
        .map(|h| h.eq_ignore_ascii_case("sponsor.ajay.app"))
        .unwrap_or(false)
}

pub fn is_allowed_in_app(url_str: &str) -> bool {
    if url_str == "about:blank" {
        return true;
    }
    let Ok(url) = Url::parse(url_str) else {
        return false;
    };
    if url.scheme() != "https" {
        return false;
    }
    let Some(host) = url.host_str().map(|h| h.to_ascii_lowercase()) else {
        return false;
    };
    host == "youtube.com"
        || host.ends_with(".youtube.com")
        || host == "youtu.be"
        || host == "youtube-nocookie.com"
        || host.ends_with(".youtube-nocookie.com")
        || host == "google.com"
        || host.ends_with(".google.com")
        || is_google_regional_host(&host, "accounts.google.")
        || is_google_regional_host(&host, "www.google.")
        || is_google_regional_host(&host, "consent.google.")
}

#[cfg(test)]
mod tests {
    use super::*;

    fn temp_test_dir(name: &str) -> std::path::PathBuf {
        let dir = std::env::temp_dir().join(format!(
            "yr_android_test_{}_{}",
            name,
            std::process::id()
        ));
        let _ = std::fs::remove_dir_all(&dir);
        dir
    }

    #[test]
    fn blocks_youtube_and_doubleclick_ads() {
        let state = AdblockState::load_initial(Path::new("nonexistent_dir_for_test"));
        assert!(state.should_block_url(
            "https://googleads.g.doubleclick.net/pagead/id",
            "https://m.youtube.com/watch?v=dQw4w9WgXcQ",
            "xmlhttprequest"
        ));
        assert!(state.should_block_url(
            "https://m.youtube.com/api/stats/ads?ns=yt",
            "https://m.youtube.com/watch?v=dQw4w9WgXcQ",
            "xmlhttprequest"
        ));
        assert!(state.should_block_url(
            "https://www.youtube.com/youtubei/v1/player/ad_break",
            "https://m.youtube.com/watch?v=dQw4w9WgXcQ",
            "xmlhttprequest"
        ));
        assert_eq!(state.blocked_total(), 3);
    }

    #[test]
    fn allows_legitimate_youtube_video_and_thumbnails() {
        let state = AdblockState::load_initial(Path::new("nonexistent_dir_for_test"));
        assert!(!state.should_block_url(
            "https://m.youtube.com/watch?v=dQw4w9WgXcQ",
            "https://m.youtube.com/",
            "document"
        ));
        assert!(!state.should_block_url(
            "https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg",
            "https://m.youtube.com/",
            "image"
        ));
        assert!(!state.should_block_url(
            "https://rr1---sn-4g5ednsd.googlevideo.com/videoplayback?expire=1700000000&itag=137",
            "https://m.youtube.com/watch?v=dQw4w9WgXcQ",
            "media"
        ));
    }

    #[test]
    fn returns_mobile_and_desktop_cosmetic_selectors() {
        let state = AdblockState::load_initial(Path::new("nonexistent_dir_for_test"));
        let (selectors, _) = state.cosmetic_for_url("https://m.youtube.com/watch?v=test");
        assert!(selectors.iter().any(|s| s.contains("ytm-promoted-sparkles-web-renderer")));
        assert!(selectors.iter().any(|s| s.contains("ad-slot-renderer")));
    }

    #[test]
    fn toggling_adblock_off_disables_blocking_and_cosmetic() {
        let state = AdblockState::load_initial(Path::new("nonexistent_dir_for_test"));
        state.set_enabled(false);
        assert!(!state.should_block_url(
            "https://googleads.g.doubleclick.net/pagead/id",
            "https://m.youtube.com/watch?v=test",
            "xmlhttprequest"
        ));
        let (selectors, script) = state.cosmetic_for_url("https://m.youtube.com/");
        assert!(selectors.is_empty());
        assert!(script.is_empty());

        state.set_enabled(true);
        assert!(state.should_block_url(
            "https://googleads.g.doubleclick.net/pagead/id",
            "https://m.youtube.com/watch?v=test",
            "xmlhttprequest"
        ));
    }

    #[test]
    fn toggling_individual_list_persists_and_updates_status_json() {
        let dir = temp_test_dir("list_toggle");
        std::fs::create_dir_all(&dir).unwrap();
        std::fs::write(dir.join("easylist.txt"), "||example-ad-test.invalid^\n").unwrap();

        let state = AdblockState::load_initial(&dir);
        assert!(state.should_block_url(
            "https://example-ad-test.invalid/banner.js",
            "https://m.youtube.com/",
            "script"
        ));

        let status_after_disable = state.set_list_enabled("easylist.txt", false, &dir).unwrap();
        let parsed: serde_json::Value = serde_json::from_str(&status_after_disable).unwrap();
        let easylist_entry = parsed["lists"]
            .as_array()
            .unwrap()
            .iter()
            .find(|item| item["id"] == "easylist.txt")
            .unwrap();
        assert_eq!(easylist_entry["enabled"], false);
        assert!(!state.should_block_url(
            "https://example-ad-test.invalid/banner.js",
            "https://m.youtube.com/",
            "script"
        ));

        // Reloading from disk respects persisted list disablement
        let reloaded = AdblockState::load_initial(&dir);
        assert!(!reloaded.enabled_lists_snapshot().contains("easylist.txt"));

        let _ = std::fs::remove_dir_all(&dir);
    }

    #[test]
    fn validates_allowed_urls_and_bypasses() {
        assert!(is_allowed_in_app("https://m.youtube.com/watch?v=abc"));
        assert!(is_allowed_in_app("https://accounts.google.com/ServiceLogin"));
        assert!(!is_allowed_in_app("https://example.com/"));
        assert!(!is_allowed_in_app("http://m.youtube.com/"));
        assert!(is_google_auth_url("https://accounts.google.com.vn/CheckCookie"));
        assert!(!is_google_auth_url("https://googleads.g.doubleclick.net/pagead/id"));
        assert!(is_sponsorblock_api_url("https://sponsor.ajay.app/api/skipSegments?videoID=abc"));
    }
}
