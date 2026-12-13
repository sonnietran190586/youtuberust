pub mod updater;

use std::collections::{HashMap, HashSet};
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
const CUSTOM_LISTS_FILE: &str = "custom_lists.json";
const MAX_CUSTOM_LISTS: usize = 20;

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct FilterMetadata {
    pub last_updated_epoch: u64,
    pub active_rule_lines: usize,
    pub loaded_sources: Vec<String>,
    pub etags: std::collections::HashMap<String, String>,
    pub last_modified: std::collections::HashMap<String, String>,
    pub last_error: Option<String>,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
struct ListsConfig {
    #[serde(default)]
    disabled_lists: Vec<String>,
    #[serde(default)]
    enabled_lists: Vec<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct CustomListEntry {
    pub id: String,
    pub label: String,
    pub url: String,
    pub file_name: String,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ListStatusDto {
    pub id: String,
    pub label: String,
    pub enabled: bool,
    pub loaded: bool,
    pub custom: bool,
    pub url: String,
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

const MAX_URL_CACHE_ENTRIES: usize = 256;

/// Thread-safe adblock engine state shared between Android WebView callbacks and the uAssets updater.
pub struct AdblockState {
    engine: Arc<RwLock<Engine>>,
    blocked_count: AtomicU64,
    enabled: AtomicBool,
    enabled_lists: RwLock<HashSet<String>>,
    custom_lists: RwLock<Vec<CustomListEntry>>,
    metadata: RwLock<FilterMetadata>,
    url_cache: RwLock<HashMap<(String, String), bool>>,
}

impl AdblockState {
    /// Instant cold-start engine containing only bundled YouTube seed rules (disk lists hydrate async).
    pub fn load_seed_only(filters_dir: &Path) -> Self {
        let custom_lists = load_custom_lists(filters_dir);
        let enabled_lists = load_enabled_lists(filters_dir, &custom_lists);
        let (engine, rule_lines) = build_engine(&[SEED_YOUTUBE_FILTERS.to_string()]);

        let mut meta = updater::read_metadata(filters_dir).unwrap_or_default();
        if meta.active_rule_lines == 0 {
            meta.active_rule_lines = rule_lines;
        }
        if meta.loaded_sources.is_empty() {
            meta.loaded_sources = vec!["bundled:seed_youtube.txt".to_string()];
        }

        Self {
            engine: Arc::new(RwLock::new(engine)),
            blocked_count: AtomicU64::new(0),
            enabled: AtomicBool::new(true),
            enabled_lists: RwLock::new(enabled_lists),
            custom_lists: RwLock::new(custom_lists),
            metadata: RwLock::new(meta),
            url_cache: RwLock::new(HashMap::with_capacity(MAX_URL_CACHE_ENTRIES)),
        }
    }

    /// Load cached filter files from disk if available, merged with bundled YouTube seed rules.
    pub fn load_initial(filters_dir: &Path) -> Self {
        let custom_lists = load_custom_lists(filters_dir);
        let enabled_lists = load_enabled_lists(filters_dir, &custom_lists);
        let (lists, loaded_sources) =
            collect_active_lists(filters_dir, &enabled_lists, &custom_lists);
        let (engine, rule_lines) = build_engine(&lists);

        let mut meta = updater::read_metadata(filters_dir).unwrap_or_default();
        meta.active_rule_lines = rule_lines;
        meta.loaded_sources = loaded_sources;

        Self {
            engine: Arc::new(RwLock::new(engine)),
            blocked_count: AtomicU64::new(0),
            enabled: AtomicBool::new(true),
            enabled_lists: RwLock::new(enabled_lists),
            custom_lists: RwLock::new(custom_lists),
            metadata: RwLock::new(meta),
            url_cache: RwLock::new(HashMap::with_capacity(MAX_URL_CACHE_ENTRIES)),
        }
    }

    pub fn set_enabled(&self, enabled: bool) {
        self.enabled.store(enabled, Ordering::Relaxed);
        if let Ok(mut cache) = self.url_cache.write() {
            cache.clear();
        }
    }

    pub fn is_enabled(&self) -> bool {
        self.enabled.load(Ordering::Relaxed)
    }

    pub fn custom_lists_snapshot(&self) -> Vec<CustomListEntry> {
        self.custom_lists
            .read()
            .map(|g| g.clone())
            .unwrap_or_default()
    }

    pub fn enabled_lists_snapshot(&self) -> HashSet<String> {
        let custom_lists = self.custom_lists_snapshot();
        self.enabled_lists
            .read()
            .map(|g| g.clone())
            .unwrap_or_else(|_| default_enabled_lists(&custom_lists))
    }

    /// Hot-swap a newly compiled engine and update metadata without restarting the app.
    pub fn swap_engine(&self, new_engine: Engine, new_meta: FilterMetadata) {
        let old_engine = self
            .engine
            .write()
            .ok()
            .map(|mut guard| std::mem::replace(&mut *guard, new_engine));
        drop(old_engine);
        if let Ok(mut meta_guard) = self.metadata.write() {
            *meta_guard = new_meta;
        }
        if let Ok(mut cache) = self.url_cache.write() {
            cache.clear();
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
        let custom_lists = self.custom_lists_snapshot();
        let target_file = if updater::list_catalog()
            .iter()
            .any(|s| s.file_name == file_name)
        {
            file_name.to_string()
        } else if let Some(custom) = custom_lists
            .iter()
            .find(|c| c.id == file_name || c.file_name == file_name)
        {
            custom.file_name.clone()
        } else {
            return Err(format!("Unknown filter list: {}", file_name));
        };

        let snapshot = {
            let mut guard = self
                .enabled_lists
                .write()
                .map_err(|_| "Lock poisoned".to_string())?;
            if is_enabled {
                guard.insert(target_file);
            } else {
                guard.remove(&target_file);
            }
            guard.clone()
        };

        save_enabled_lists(filters_dir, &snapshot, &custom_lists)?;

        let (lists, loaded_sources) =
            collect_active_lists(filters_dir, &snapshot, &custom_lists);
        let (engine, rule_lines) = build_engine(&lists);
        let mut meta = self.metadata_snapshot();
        meta.active_rule_lines = rule_lines;
        meta.loaded_sources = loaded_sources;
        self.swap_engine(engine, meta);

        Ok(self.status_json())
    }

    /// Add a user-supplied uBlock Origin filter list URL, persist to `custom_lists.json`, and return updated status JSON.
    pub fn add_custom_list(
        &self,
        url: &str,
        label: &str,
        filters_dir: &Path,
    ) -> Result<String, String> {
        let trimmed = url.trim();
        let parsed = Url::parse(trimmed).map_err(|_| "Invalid filter list URL".to_string())?;
        if parsed.scheme() != "https" {
            return Err("Custom filter list URL must use https://".to_string());
        }
        let Some(host) = parsed.host_str() else {
            return Err("Custom filter list URL must have a valid host".to_string());
        };
        if host.is_empty() || parsed.cannot_be_a_base() || is_disallowed_custom_host(host) {
            return Err("Custom filter list URL must target a valid public host".to_string());
        }

        let normalized_url = parsed.to_string();
        let hash_hex = fnv1a_128_hex(&normalized_url);
        let file_name = format!("custom_{}.txt", &hash_hex[..16]);
        let id = file_name.clone();

        let clean_label = label.trim();
        let final_label: String = if clean_label.is_empty() {
            host.to_string()
        } else {
            clean_label.chars().take(120).collect()
        };

        let updated_custom = {
            let mut guard = self
                .custom_lists
                .write()
                .map_err(|_| "Lock poisoned".to_string())?;
            if guard.len() >= MAX_CUSTOM_LISTS {
                return Err(format!(
                    "Maximum of {} custom filter lists reached",
                    MAX_CUSTOM_LISTS
                ));
            }
            if guard
                .iter()
                .any(|c| c.url == normalized_url || c.id == id || c.file_name == file_name)
            {
                return Err("Custom filter list already exists".to_string());
            }

            let mut next = guard.clone();
            next.push(CustomListEntry {
                id,
                label: final_label,
                url: normalized_url,
                file_name: file_name.clone(),
            });
            save_custom_lists(filters_dir, &next)?;
            *guard = next.clone();
            next
        };

        let enabled_snap = {
            let mut guard = self
                .enabled_lists
                .write()
                .map_err(|_| "Lock poisoned".to_string())?;
            guard.insert(file_name);
            guard.clone()
        };
        save_enabled_lists(filters_dir, &enabled_snap, &updated_custom)?;

        Ok(self.status_json())
    }

    /// Remove a custom filter list by ID, delete cached files/metadata, and rebuild the engine.
    pub fn remove_custom_list(&self, list_id: &str, filters_dir: &Path) -> Result<String, String> {
        let (removed, updated_custom) = {
            let mut guard = self
                .custom_lists
                .write()
                .map_err(|_| "Lock poisoned".to_string())?;
            let Some(pos) = guard
                .iter()
                .position(|c| c.id == list_id || c.file_name == list_id)
            else {
                return Err(format!("Custom filter list not found: {}", list_id));
            };
            let mut next = guard.clone();
            let removed = next.remove(pos);
            save_custom_lists(filters_dir, &next)?;
            *guard = next.clone();
            (removed, next)
        };

        if is_safe_custom_file_name(&removed.file_name) {
            let _ = std::fs::remove_file(filters_dir.join(&removed.file_name));
        }

        let enabled_snap = {
            let mut guard = self
                .enabled_lists
                .write()
                .map_err(|_| "Lock poisoned".to_string())?;
            guard.remove(&removed.file_name);
            guard.clone()
        };
        let _ = save_enabled_lists(filters_dir, &enabled_snap, &updated_custom);

        let (lists, loaded_sources) =
            collect_active_lists(filters_dir, &enabled_snap, &updated_custom);
        let (engine, rule_lines) = build_engine(&lists);
        let mut meta = self.metadata_snapshot();
        meta.etags.remove(&removed.file_name);
        meta.last_modified.remove(&removed.file_name);
        meta.active_rule_lines = rule_lines;
        meta.loaded_sources = loaded_sources;
        let _ = updater::write_metadata(filters_dir, &meta);
        self.swap_engine(engine, meta);

        Ok(self.status_json())
    }

    /// Evaluate whether an outbound network request should be blocked by uBlock/EasyList rules.
    pub fn should_block_url(&self, url: &str, source_url: &str, resource_type: &str) -> bool {
        if !self.is_enabled() {
            return false;
        }
        let cache_key = (url.to_string(), resource_type.to_string());
        if let Ok(cache) = self.url_cache.read() {
            if let Some(&cached) = cache.get(&cache_key) {
                if cached {
                    self.blocked_count.fetch_add(1, Ordering::Relaxed);
                }
                return cached;
            }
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
        if let Ok(mut cache) = self.url_cache.write() {
            if cache.len() >= MAX_URL_CACHE_ENTRIES {
                cache.clear();
            }
            cache.insert(cache_key, matched);
        }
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
        let custom_lists = self.custom_lists_snapshot();
        let loaded_set: HashSet<&str> = meta.loaded_sources.iter().map(|s| s.as_str()).collect();

        let mut lists: Vec<ListStatusDto> = updater::list_catalog()
            .iter()
            .map(|src| ListStatusDto {
                id: src.file_name.to_string(),
                label: src.label.to_string(),
                enabled: enabled_lists.contains(src.file_name),
                loaded: loaded_set.contains(src.file_name),
                custom: false,
                url: src.url.to_string(),
            })
            .collect();

        for custom in custom_lists {
            lists.push(ListStatusDto {
                id: custom.id,
                label: custom.label,
                enabled: enabled_lists.contains(&custom.file_name),
                loaded: loaded_set.contains(custom.file_name.as_str()),
                custom: true,
                url: custom.url,
            });
        }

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

fn is_disallowed_ip(ip: std::net::IpAddr) -> bool {
    match ip {
        std::net::IpAddr::V4(v4) => {
            let octets = v4.octets();
            v4.is_loopback()
                || v4.is_private()
                || v4.is_link_local()
                || v4.is_unspecified()
                || v4.is_broadcast()
                || v4.is_multicast()
                || (octets[0] == 100 && (octets[1] & 0b1100_0000) == 64)
        }
        std::net::IpAddr::V6(v6) => {
            if let Some(mapped) = v6.to_ipv4_mapped() {
                return is_disallowed_ip(std::net::IpAddr::V4(mapped));
            }
            let seg0 = v6.segments()[0];
            v6.is_loopback()
                || v6.is_unspecified()
                || v6.is_multicast()
                || ((seg0 & 0xfe00) == 0xfc00)
                || ((seg0 & 0xffc0) == 0xfe80)
        }
    }
}

fn is_disallowed_custom_host(host: &str) -> bool {
    let clean = host
        .trim()
        .trim_start_matches('[')
        .trim_end_matches(']')
        .to_ascii_lowercase();
    if let Ok(ip) = clean.parse::<std::net::IpAddr>() {
        return is_disallowed_ip(ip);
    }
    clean.is_empty()
        || clean == "localhost"
        || clean.ends_with(".localhost")
        || clean.ends_with(".local")
        || clean.ends_with(".internal")
        || !clean.contains('.')
}

fn fnv1a_128_hex(input: &str) -> String {
    let mut hash: u128 = 0x6c62272e07bb0142_62b821756295c58d;
    for &b in input.as_bytes() {
        hash ^= b as u128;
        hash = hash.wrapping_mul(0x0000000001000000_000000000000013b);
    }
    format!("{hash:032x}")
}

fn is_safe_custom_file_name(file_name: &str) -> bool {
    file_name.starts_with("custom_")
        && file_name.ends_with(".txt")
        && !file_name.contains('/')
        && !file_name.contains('\\')
        && !file_name.contains("..")
}

fn load_custom_lists(filters_dir: &Path) -> Vec<CustomListEntry> {
    let path = filters_dir.join(CUSTOM_LISTS_FILE);
    let Ok(raw) = std::fs::read_to_string(path) else {
        return Vec::new();
    };
    let Ok(entries) = serde_json::from_str::<Vec<CustomListEntry>>(&raw) else {
        return Vec::new();
    };
    entries
        .into_iter()
        .filter(|e| is_safe_custom_file_name(&e.file_name) && !e.id.is_empty())
        .take(MAX_CUSTOM_LISTS)
        .collect()
}

fn save_custom_lists(filters_dir: &Path, entries: &[CustomListEntry]) -> Result<(), String> {
    std::fs::create_dir_all(filters_dir).map_err(|e| e.to_string())?;
    let json = serde_json::to_string_pretty(entries).map_err(|e| e.to_string())?;
    let path = filters_dir.join(CUSTOM_LISTS_FILE);
    let tmp = filters_dir.join(format!("{}.tmp", CUSTOM_LISTS_FILE));
    std::fs::write(&tmp, json).map_err(|e| e.to_string())?;
    std::fs::rename(&tmp, &path).map_err(|e| e.to_string())
}

fn default_enabled_lists(custom_lists: &[CustomListEntry]) -> HashSet<String> {
    let mut set: HashSet<String> = updater::list_catalog()
        .iter()
        .filter(|s| s.default_enabled)
        .map(|s| s.file_name.to_string())
        .collect();
    for custom in custom_lists {
        set.insert(custom.file_name.clone());
    }
    set
}

fn load_enabled_lists(filters_dir: &Path, custom_lists: &[CustomListEntry]) -> HashSet<String> {
    let mut all = default_enabled_lists(custom_lists);
    let cfg_path = filters_dir.join(LISTS_CONFIG_FILE);
    if let Ok(raw) = std::fs::read_to_string(cfg_path) {
        if let Ok(cfg) = serde_json::from_str::<ListsConfig>(&raw) {
            for enabled in cfg.enabled_lists {
                all.insert(enabled);
            }
            for disabled in cfg.disabled_lists {
                all.remove(&disabled);
            }
        }
    }
    all
}

fn save_enabled_lists(
    filters_dir: &Path,
    enabled: &HashSet<String>,
    custom_lists: &[CustomListEntry],
) -> Result<(), String> {
    std::fs::create_dir_all(filters_dir).map_err(|e| e.to_string())?;
    let mut disabled_lists = Vec::new();
    let mut enabled_overrides = Vec::new();
    for src in updater::list_catalog() {
        let is_on = enabled.contains(src.file_name);
        if src.default_enabled && !is_on {
            disabled_lists.push(src.file_name.to_string());
        } else if !src.default_enabled && is_on {
            enabled_overrides.push(src.file_name.to_string());
        }
    }
    for custom in custom_lists {
        if !enabled.contains(&custom.file_name) {
            disabled_lists.push(custom.file_name.clone());
        }
    }
    let cfg = ListsConfig {
        disabled_lists,
        enabled_lists: enabled_overrides,
    };
    let json = serde_json::to_string_pretty(&cfg).map_err(|e| e.to_string())?;
    std::fs::write(filters_dir.join(LISTS_CONFIG_FILE), json).map_err(|e| e.to_string())
}

pub(crate) fn collect_active_lists(
    filters_dir: &Path,
    enabled_lists: &HashSet<String>,
    custom_lists: &[CustomListEntry],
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

    for custom in custom_lists {
        if !enabled_lists.contains(&custom.file_name) || !is_safe_custom_file_name(&custom.file_name) {
            continue;
        }
        let path = filters_dir.join(&custom.file_name);
        if let Ok(content) = std::fs::read_to_string(&path) {
            if !content.is_empty() {
                loaded_sources.push(custom.file_name.clone());
                lists.push(content);
            }
        }
    }

    (lists, loaded_sources)
}

fn domain_token_matches_youtube(token: &str) -> bool {
    let d = token.trim().to_ascii_lowercase();
    d.is_empty()
        || d.starts_with('~')
        || d.contains("youtube")
        || d.contains("youtu.be")
        || d.contains("google")
        || d.contains("ytimg")
        || d.contains("googlevideo")
}

/// Drop domain-scoped rules that can never match inside a YouTube-only WebView.
pub(crate) fn is_youtube_relevant_rule(line: &str) -> bool {
    let trimmed = line.trim();
    if trimmed.is_empty() || trimmed.starts_with('!') || trimmed.starts_with('[') {
        return false;
    }
    // Always retain exception rules
    if trimmed.starts_with("@@") {
        return true;
    }
    // Cosmetic / scriptlet rules: check domain list before ## / #?# / #@#
    for sep in ["##", "#?#", "#@#", "#$@"] {
        if let Some(idx) = trimmed.find(sep) {
            if idx == 0 {
                // Generic cosmetic rule applies everywhere
                return true;
            }
            let prefix = &trimmed[..idx];
            // Only treat prefix as domain list if it doesn't look like a URL path
            if !prefix.contains('/') {
                return prefix.split(',').any(domain_token_matches_youtube);
            }
        }
    }
    // Network rules with explicit $...domain=... option
    if let Some(dollar_idx) = trimmed.rfind('$') {
        let opts = &trimmed[dollar_idx + 1..];
        for opt in opts.split(',') {
            if let Some(domains) = opt.trim().strip_prefix("domain=") {
                return domains.split('|').any(domain_token_matches_youtube);
            }
        }
    }
    true
}

/// Compile raw filter list texts into an `adblock::Engine`, pruning unrelated third-party domain rules.
pub fn build_engine(lists: &[String]) -> (Engine, usize) {
    let mut filter_set = FilterSet::new(false);
    let mut total_lines = 0usize;

    for list in lists {
        let mut filtered = String::with_capacity(list.len() / 3);
        for raw_line in list.lines() {
            let trimmed = raw_line.trim();
            if is_youtube_relevant_rule(trimmed) {
                total_lines += 1;
                filtered.push_str(trimmed);
                filtered.push('\n');
            }
        }
        if !filtered.is_empty() {
            filter_set.add_filter_list(filtered, ParseOptions::default());
        }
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
    if rest.is_empty() || !rest.bytes().all(|b| b.is_ascii_lowercase() || b == b'.') {
        return false;
    }
    let segs: Vec<&str> = rest.split('.').collect();
    match segs.as_slice() {
        [cc] => cc.len() == 2,
        [sld, cc] => cc.len() == 2 && matches!(*sld, "co" | "com" | "org" | "net" | "ac"),
        _ => false,
    }
}

pub fn is_google_auth_host(host: &str) -> bool {
    host == "accounts.youtube.com"
        || host == "consent.youtube.com"
        || host == "accounts.google.com"
        || host == "signin.google.com"
        || host == "auth.google.com"
        || host == "families.google.com"
        || host == "myaccount.google.com"
        || host == "gds.google.com"
        || host == "ogs.google.com"
        || host == "profiles.google.com"
        || host == "consent.google.com"
        || is_google_regional_host(host, "accounts.google.")
        || is_google_regional_host(host, "consent.google.")
}

fn is_youtube_signin_path(path: &str) -> bool {
    path == "/signin"
        || path.starts_with("/signin/")
        || path.starts_with("/signin_")
        || path.starts_with("/accounts/")
        || path == "/oops"
        || path.starts_with("/oops/")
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
    if (host == "youtube.com" || host.ends_with(".youtube.com"))
        && is_youtube_signin_path(url.path())
    {
        return true;
    }
    (host == "www.google.com" || is_google_regional_host(&host, "www.google."))
        && (url.path().starts_with("/accounts")
            || url.path().starts_with("/ServiceLogin")
            || url.path().starts_with("/CheckCookie")
            || url.path().starts_with("/SetSID")
            || url.path().starts_with("/signin")
            || url.path().starts_with("/v3/signin")
            || url.path().starts_with("/o/oauth2")
            || url.path().starts_with("/recaptcha")
            || url.path().starts_with("/js/bg"))
}

pub fn is_google_auth_subresource_url(url_str: &str) -> bool {
    let Ok(url) = Url::parse(url_str) else {
        return false;
    };
    if url.scheme() != "https" {
        return false;
    }
    let Some(host) = url.host_str().map(|h| h.to_ascii_lowercase()) else {
        return false;
    };
    matches!(
        host.as_str(),
        "waa-pa.clients6.google.com"
            | "jnn-pa.googleapis.com"
            | "ssl.gstatic.com"
            | "www.gstatic.com"
            | "recaptcha.net"
            | "www.recaptcha.net"
            | "apis.google.com"
            | "notifications.google.com"
    )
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
    if is_google_auth_url(url_str) {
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
        std::fs::write(
            dir.join("uAssets_filters.txt"),
            "||example-ad-test.invalid^\n",
        )
        .unwrap();
        std::fs::write(dir.join("easylist.txt"), "||optin-ad-test.invalid^\n").unwrap();

        let state = AdblockState::load_initial(&dir);
        // Default-enabled list works immediately; opt-in heavy list starts disabled
        assert!(state.should_block_url(
            "https://example-ad-test.invalid/banner.js",
            "https://m.youtube.com/",
            "script"
        ));
        assert!(!state.should_block_url(
            "https://optin-ad-test.invalid/banner.js",
            "https://m.youtube.com/",
            "script"
        ));

        // Turn opt-in list ON and verify persistence across reload
        state.set_list_enabled("easylist.txt", true, &dir).unwrap();
        assert!(state.should_block_url(
            "https://optin-ad-test.invalid/banner.js",
            "https://m.youtube.com/",
            "script"
        ));

        let status_after_disable = state
            .set_list_enabled("uAssets_filters.txt", false, &dir)
            .unwrap();
        let parsed: serde_json::Value = serde_json::from_str(&status_after_disable).unwrap();
        let entry = parsed["lists"]
            .as_array()
            .unwrap()
            .iter()
            .find(|item| item["id"] == "uAssets_filters.txt")
            .unwrap();
        assert_eq!(entry["enabled"], false);
        assert!(!state.should_block_url(
            "https://example-ad-test.invalid/banner.js",
            "https://m.youtube.com/",
            "script"
        ));

        // Reloading from disk respects both persisted disablement and persisted opt-in
        let reloaded = AdblockState::load_initial(&dir);
        assert!(!reloaded
            .enabled_lists_snapshot()
            .contains("uAssets_filters.txt"));
        assert!(reloaded.enabled_lists_snapshot().contains("easylist.txt"));

        let _ = std::fs::remove_dir_all(&dir);
    }

    #[test]
    fn validates_allowed_urls_and_bypasses() {
        assert!(is_allowed_in_app("about:blank"));
        assert!(is_allowed_in_app("https://m.youtube.com/watch?v=1"));
        assert!(is_allowed_in_app("https://youtu.be/dQw4w9WgXcQ"));
        assert!(is_allowed_in_app("https://www.youtube-nocookie.com/embed/dQw4w9WgXcQ"));
        assert!(is_allowed_in_app("https://accounts.google.com/ServiceLogin"));
        assert!(is_allowed_in_app("https://accounts.google.com.vn/CheckCookie"));
        assert!(is_allowed_in_app("https://myaccount.google.com/"));
        assert!(is_allowed_in_app("https://www.google.com/ServiceLogin?continue=https://m.youtube.com"));
        assert!(is_google_auth_url("https://www.youtube.com/signin?action_handle_signin=true&app=m"));
        assert!(is_google_auth_url("https://m.youtube.com/signin_passive"));
        assert!(is_google_auth_url("https://www.youtube.com/oops"));
        assert!(is_google_auth_url("https://www.google.com/signin/v2/challenge/selection"));
        assert!(is_allowed_in_app("https://www.google.com/signin/v2/challenge/selection"));
        assert!(is_google_auth_subresource_url("https://waa-pa.clients6.google.com/$rpc/google.internal.waa.v1.Waa/Create"));
        assert!(!is_allowed_in_app("https://ssl.gstatic.com/foo.js"));
        assert!(!is_google_auth_url("https://m.youtube.com/watch?v=1"));
        assert!(!is_allowed_in_app("https://sites.google.com/"));
        assert!(!is_allowed_in_app("https://script.google.com/"));
        assert!(!is_allowed_in_app("https://www.google.com/search?q=youtube"));
        assert!(!is_allowed_in_app("https://google.com/"));
        assert!(!is_allowed_in_app("https://example.com/"));
        assert!(!is_allowed_in_app("http://m.youtube.com/"));
        assert!(is_google_auth_url("https://accounts.google.com.vn/CheckCookie"));
        assert!(!is_google_auth_url("https://googleads.g.doubleclick.net/pagead/id"));
        assert!(is_sponsorblock_api_url("https://sponsor.ajay.app/api/skipSegments?videoID=abc"));
    }

    #[test]
    fn custom_lists_add_toggle_remove_and_validate() {
        let dir = temp_test_dir("custom_lists");
        std::fs::create_dir_all(&dir).unwrap();

        let state = AdblockState::load_initial(&dir);
        assert!(state
            .add_custom_list("http://insecure.example/list.txt", "Bad", &dir)
            .is_err());
        assert!(state.add_custom_list("not-a-url", "Bad", &dir).is_err());
        assert!(state.add_custom_list("mailto:user@example.com", "Bad", &dir).is_err());

        let status_json = state
            .add_custom_list(
                "https://example.com/filters/my_rules.txt",
                "My Custom Rules",
                &dir,
            )
            .unwrap();
        let parsed: serde_json::Value = serde_json::from_str(&status_json).unwrap();
        let custom_item = parsed["lists"]
            .as_array()
            .unwrap()
            .iter()
            .find(|item| item["custom"] == true && item["label"] == "My Custom Rules")
            .unwrap();
        let custom_id = custom_item["id"].as_str().unwrap().to_string();
        assert!(custom_id.starts_with("custom_") && custom_id.ends_with(".txt"));
        assert_eq!(custom_item["enabled"], true);
        assert_eq!(
            custom_item["url"],
            "https://example.com/filters/my_rules.txt"
        );

        // Duplicate URL rejected
        assert!(state
            .add_custom_list("https://example.com/filters/my_rules.txt", "Dup", &dir)
            .is_err());

        // Write cached custom rules and reload from disk
        std::fs::write(dir.join(&custom_id), "||custom-blocked-test.invalid^\n").unwrap();
        let reloaded = AdblockState::load_initial(&dir);
        assert!(reloaded.should_block_url(
            "https://custom-blocked-test.invalid/ad.js",
            "https://m.youtube.com/",
            "script"
        ));

        // Toggling custom list off persists and stops blocking
        reloaded.set_list_enabled(&custom_id, false, &dir).unwrap();
        assert!(!reloaded.should_block_url(
            "https://custom-blocked-test.invalid/ad.js",
            "https://m.youtube.com/",
            "script"
        ));

        // Removing custom list deletes file, removes from custom_lists.json, and rebuilds engine
        reloaded.set_list_enabled(&custom_id, true, &dir).unwrap();
        let after_remove = reloaded.remove_custom_list(&custom_id, &dir).unwrap();
        let after_parsed: serde_json::Value = serde_json::from_str(&after_remove).unwrap();
        assert!(after_parsed["lists"]
            .as_array()
            .unwrap()
            .iter()
            .all(|item| item["id"] != custom_id));
        assert!(!dir.join(&custom_id).exists());
        assert!(!reloaded.should_block_url(
            "https://custom-blocked-test.invalid/ad.js",
            "https://m.youtube.com/",
            "script"
        ));

        // Max 20 custom lists limit
        for idx in 0..MAX_CUSTOM_LISTS {
            reloaded
                .add_custom_list(
                    &format!("https://example.com/list_{idx}.txt"),
                    &format!("List {idx}"),
                    &dir,
                )
                .unwrap();
        }
        assert!(reloaded
            .add_custom_list("https://example.com/list_overflow.txt", "Overflow", &dir)
            .is_err());

        let _ = std::fs::remove_dir_all(&dir);
    }

    #[test]
    fn prunes_unrelated_third_party_domain_rules_in_build_engine() {
        assert!(!is_youtube_relevant_rule("gazeta.uz,baeldung.com##.cookie-banner"));
        assert!(!is_youtube_relevant_rule("||tracker.example^$script,domain=crunchyroll.com|ign.com"));
        assert!(is_youtube_relevant_rule("youtube.com##ytm-ad-slot-renderer"));
        assert!(is_youtube_relevant_rule("||ads.example^$script,domain=youtube.com|ign.com"));
        assert!(is_youtube_relevant_rule("||ads.example^$script,domain=~example.org"));
        assert!(is_youtube_relevant_rule("||doubleclick.net^"));
        assert!(is_youtube_relevant_rule("##.global-ad-banner"));

        let sample = vec![
            "gazeta.uz##.promo\n||foo.invalid^$domain=ign.com\nyoutube.com##.yt-ad-test\n||doubleclick.net^\n".to_string()
        ];
        let (_engine, kept) = build_engine(&sample);
        assert_eq!(kept, 2);
    }

    #[test]
    fn default_startup_seed_stays_within_fast_budget() {
        let seed_rules = SEED_YOUTUBE_FILTERS
            .lines()
            .filter(|line| {
                let t = line.trim();
                !t.is_empty() && !t.starts_with('!') && !t.starts_with('[')
            })
            .count();
        assert!(
            seed_rules <= 2000,
            "bundled seed rule count {seed_rules} exceeds fast startup budget (2000)"
        );
    }

    #[test]
    fn google_auth_host_rejects_attacker_subdomains_and_allows_real_cctlds() {
        for allowed in [
            "https://accounts.google.com/",
            "https://accounts.google.vn/",
            "https://accounts.google.co.uk/",
            "https://accounts.google.com.vn/",
            "https://consent.google.de/",
            "https://www.google.com.vn/accounts/SetSID",
        ] {
            assert!(is_google_auth_url(allowed), "expected auth URL allowed: {allowed}");
            assert!(is_allowed_in_app(allowed), "expected in-app allowed: {allowed}");
        }

        for rejected in [
            "https://accounts.google.evil.cc/",
            "https://accounts.google.hack.io/",
            "https://accounts.google.a.b.com/",
            "https://consent.google.phish.co/",
            "https://www.google.evil.uk/accounts",
            "https://accounts.google..vn/",
        ] {
            assert!(!is_google_auth_url(rejected), "expected auth URL rejected: {rejected}");
            assert!(!is_allowed_in_app(rejected), "expected in-app rejected: {rejected}");
        }
    }

    #[test]
    fn custom_list_rejects_local_and_private_hosts() {
        let dir = temp_test_dir("ssrf_custom_lists");
        let state = AdblockState::load_initial(&dir);
        for bad_url in [
            "https://localhost/list.txt",
            "https://127.0.0.1/list.txt",
            "https://192.168.1.1/list.txt",
            "https://10.0.0.1/list.txt",
            "https://[::1]/list.txt",
            "http://example.com/list.txt",
        ] {
            assert!(
                state.add_custom_list(bad_url, "Bad", &dir).is_err(),
                "expected add_custom_list to reject {bad_url}"
            );
        }
        let _ = std::fs::remove_dir_all(&dir);
    }
}
