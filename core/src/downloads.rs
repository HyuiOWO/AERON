//! Download ledger + filename policy + formatting helpers (v0.7.4 PR3).
//!
//! Kotlin's `DownloadTracker` drives Android's DownloadManager; THIS module
//! owns every decision around it: the on-disk ledger (`downloads` table,
//! additive migration), the filename policy (sanitization, dedupe,
//! dangerous-extension detection), ordering, day grouping, categories,
//! retry eligibility, size/speed/ETA math, and the sliding-window speed
//! meter. Kotlin only enqueues, polls, and renders what Rust returns.

use std::collections::VecDeque;
use std::sync::Mutex;

use rusqlite::params;

use crate::storage::{now_ms, Storage};

// ---------------------------------------------------------------------------
// Row / plan / size types (mirror `aeron_core.udl` dictionaries)
// ---------------------------------------------------------------------------

#[derive(Debug, Clone)]
pub struct DownloadRow {
    pub id: i64,
    pub system_id: i64,
    pub url: String,
    pub filename: String,
    pub mime: String,
    pub total_bytes: i64,
    pub downloaded_bytes: i64,
    pub status: String,
    pub reason_code: i64,
    pub created_time: i64,
    pub finished_time: i64,
    pub local_uri: String,
}

#[derive(Debug, Clone)]
pub struct DownloadPlan {
    pub filename: String,
    pub mime: String,
    pub needs_confirmation: bool,
}

#[derive(Debug, Clone)]
pub struct DownloadSize {
    pub value: String,
    pub unit: String,
}

pub const STATUS_PENDING: &str = "Pending";
pub const STATUS_RUNNING: &str = "Running";
pub const STATUS_PAUSED: &str = "Paused";
pub const STATUS_FAILED: &str = "Failed";
pub const STATUS_DONE: &str = "Done";
pub const STATUS_CANCELLED: &str = "Cancelled";

fn is_valid_status(status: &str) -> bool {
    matches!(
        status,
        STATUS_PENDING
            | STATUS_RUNNING
            | STATUS_PAUSED
            | STATUS_FAILED
            | STATUS_DONE
            | STATUS_CANCELLED
    )
}

fn is_finished(status: &str) -> bool {
    matches!(status, STATUS_FAILED | STATUS_DONE | STATUS_CANCELLED)
}

/// Extensions treated as executable: a download whose FINAL extension is in
/// this set needs an explicit user confirmation (disguised double
/// extensions like `.pdf.apk` land here too, since only the final one is
/// what Android/the system acts on).
pub const DANGEROUS_EXTS: &[&str] = &[
    "apk", "exe", "jar", "bat", "cmd", "sh", "com", "scr", "msi", "dmg", "pkg", "deb", "rpm",
    "app", "bin",
];

pub const MAX_FILENAME_CHARS: usize = 120;

// ---------------------------------------------------------------------------
// Pure helpers (also exposed as UniFFI free functions / meter object)
// ---------------------------------------------------------------------------

/// Normalize a MIME type: drop `;parameters`, lowercase, trim.
fn normalize_mime(mime: &str) -> String {
    mime.split(';')
        .next()
        .unwrap_or("")
        .trim()
        .to_ascii_lowercase()
}

fn ext_for_mime(mime: &str) -> &'static str {
    match mime {
        "image/jpeg" => "jpg",
        "image/png" => "png",
        "image/gif" => "gif",
        "image/webp" => "webp",
        "image/bmp" => "bmp",
        "image/avif" => "avif",
        "image/svg+xml" => "svg",
        "video/mp4" => "mp4",
        "video/webm" => "webm",
        "video/x-matroska" => "mkv",
        "video/quicktime" => "mov",
        "audio/mpeg" => "mp3",
        "audio/ogg" => "ogg",
        "audio/wav" | "audio/x-wav" => "wav",
        "audio/mp4" | "audio/x-m4a" => "m4a",
        "audio/flac" => "flac",
        "application/pdf" => "pdf",
        "application/zip" | "application/x-zip-compressed" => "zip",
        "application/x-7z-compressed" => "7z",
        "application/vnd.rar" | "application/x-rar-compressed" => "rar",
        "application/gzip" | "application/x-gzip" => "gz",
        "application/x-tar" => "tar",
        "application/msword" => "doc",
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document" => "docx",
        "application/vnd.ms-excel" => "xls",
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" => "xlsx",
        "application/vnd.ms-powerpoint" => "ppt",
        "application/vnd.openxmlformats-officedocument.presentationml.presentation" => "pptx",
        "application/vnd.android.package-archive" => "apk",
        "text/plain" => "txt",
        "text/html" => "html",
        "text/csv" => "csv",
        _ => "",
    }
}

fn mime_for_ext(ext: &str) -> &'static str {
    match ext {
        "jpg" | "jpeg" => "image/jpeg",
        "png" => "image/png",
        "gif" => "image/gif",
        "webp" => "image/webp",
        "bmp" => "image/bmp",
        "avif" => "image/avif",
        "svg" => "image/svg+xml",
        "mp4" => "video/mp4",
        "webm" => "video/webm",
        "mkv" => "video/x-matroska",
        "mov" => "video/quicktime",
        "avi" => "video/x-msvideo",
        "mp3" => "audio/mpeg",
        "ogg" => "audio/ogg",
        "wav" => "audio/wav",
        "m4a" => "audio/mp4",
        "flac" => "audio/flac",
        "pdf" => "application/pdf",
        "zip" => "application/zip",
        "7z" => "application/x-7z-compressed",
        "rar" => "application/x-rar-compressed",
        "gz" | "tgz" => "application/gzip",
        "tar" => "application/x-tar",
        "doc" => "application/msword",
        "docx" => "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "xls" => "application/vnd.ms-excel",
        "xlsx" => "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "ppt" => "application/vnd.ms-powerpoint",
        "pptx" => "application/vnd.openxmlformats-officedocument.presentationml.presentation",
        "apk" => "application/vnd.android.package-archive",
        "txt" => "text/plain",
        "html" | "htm" => "text/html",
        "csv" => "text/csv",
        "json" => "application/json",
        _ => "",
    }
}

/// Lowercase final extension (no dot), or "" when the name has none. A
/// leading dot (".hidden") does not count as an extension separator.
fn final_ext(name: &str) -> String {
    match name.rfind('.') {
        Some(0) | None => String::new(),
        Some(idx) => name[idx + 1..].to_ascii_lowercase(),
    }
}

/// Split into (base, ".ext") at the last dot; ext part is "" when absent.
fn split_extension(name: &str) -> (String, String) {
    match name.rfind('.') {
        Some(idx) if idx > 0 => (name[..idx].to_string(), name[idx..].to_string()),
        _ => (name.to_string(), String::new()),
    }
}

/// Percent-decode %XX triplets (UTF-8 lossy); other bytes pass through.
fn percent_decode(s: &str) -> String {
    let bytes = s.as_bytes();
    let mut out: Vec<u8> = Vec::with_capacity(bytes.len());
    let mut i = 0;
    while i < bytes.len() {
        if bytes[i] == b'%' && i + 2 < bytes.len() {
            let hex = std::str::from_utf8(&bytes[i + 1..i + 3]).unwrap_or("");
            if let Ok(v) = u8::from_str_radix(hex, 16) {
                out.push(v);
                i += 3;
                continue;
            }
        }
        out.push(bytes[i]);
        i += 1;
    }
    String::from_utf8_lossy(&out).into_owned()
}

/// Derive a candidate filename from a URL's last path segment.
fn filename_from_url(url: &str) -> String {
    let no_frag = url.split('#').next().unwrap_or("");
    let no_query = no_frag.split('?').next().unwrap_or("");
    let last = no_query.rsplit('/').next().unwrap_or("");
    percent_decode(last)
}

/// Filename sanitization: drop path separators, Windows-forbidden and
/// control characters, collapse `..` runs (path traversal), trim leading
/// dots/spaces. May return "" — the caller supplies fallbacks.
fn sanitize_filename(raw: &str) -> String {
    let mut cleaned: String = raw
        .chars()
        .filter(|c| {
            !matches!(c, '/' | '\\' | ':' | '*' | '?' | '"' | '<' | '>' | '|')
                && !c.is_control()
                && *c != '\u{7f}'
        })
        .collect();
    while cleaned.contains("..") {
        cleaned = cleaned.replace("..", ".");
    }
    cleaned.trim_start_matches(['.', ' ']).trim_end().to_string()
}

/// Truncate to at most [MAX_FILENAME_CHARS] chars, preserving the extension.
fn clamp_filename(name: &str) -> String {
    if name.chars().count() <= MAX_FILENAME_CHARS {
        return name.to_string();
    }
    let (base, ext) = split_extension(name);
    let ext_chars = ext.chars().count();
    let budget = MAX_FILENAME_CHARS.saturating_sub(ext_chars);
    let truncated: String = base.chars().take(budget).collect();
    format!("{truncated}{ext}")
}

/// Insert a dedupe suffix: "name (1).ext", "name (2).ext", ...
fn with_suffix(base: &str, ext: &str, n: u32) -> String {
    format!("{base} ({n}){ext}")
}

/// Compute the download plan (filename + mime + confirmation flag) WITHOUT
/// the DB dedupe step; [Storage::plan_download] applies dedupe on top.
fn plan_core(url: &str, suggested_name: &str, mime: &str) -> DownloadPlan {
    let mime = normalize_mime(mime);
    let mut name = sanitize_filename(suggested_name);
    if name.is_empty() {
        name = sanitize_filename(&filename_from_url(url));
    }
    let mut ext = final_ext(&name);
    if ext.is_empty() {
        let by_mime = ext_for_mime(&mime);
        if !by_mime.is_empty() {
            if name.is_empty() {
                name = "download".to_string();
            }
            name = format!("{name}.{by_mime}");
            ext = by_mime.to_string();
        }
    }
    if name.is_empty() {
        name = "download".to_string();
    }
    let final_mime = if !mime.is_empty() {
        mime.clone()
    } else {
        mime_for_ext(&ext).to_string()
    };
    DownloadPlan {
        needs_confirmation: DANGEROUS_EXTS.contains(&ext.as_str()),
        filename: clamp_filename(&name),
        mime: final_mime,
    }
}

/// Day-group key relative to [now_ms] (UTC day boundaries): "today",
/// "yesterday", "this_week", or "older". Kotlin maps keys to localized
/// labels.
pub fn download_day_group(created_time: i64, now_ms: i64) -> String {
    const DAY_MS: i64 = 86_400_000;
    let day = |t: i64| t.div_euclid(DAY_MS);
    let diff = day(now_ms) - day(created_time);
    if diff <= 0 {
        "today".to_string()
    } else if diff == 1 {
        "yesterday".to_string()
    } else if diff <= 6 {
        "this_week".to_string()
    } else {
        "older".to_string()
    }
}

/// Icon category key for a download: "image", "video", "audio",
/// "document", "archive", "apk", or "other".
pub fn download_category(mime: String, filename: String) -> String {
    let mime = normalize_mime(&mime);
    let ext = final_ext(&filename);
    if mime == "application/vnd.android.package-archive" || ext == "apk" {
        return "apk".to_string();
    }
    if let Some(prefix) = mime.split('/').next() {
        match prefix {
            "image" => return "image".to_string(),
            "video" => return "video".to_string(),
            "audio" => return "audio".to_string(),
            _ => {}
        }
    }
    if matches!(
        ext.as_str(),
        "jpg" | "jpeg" | "png" | "gif" | "webp" | "bmp" | "avif" | "svg" | "ico"
    ) {
        return "image".to_string();
    }
    if matches!(ext.as_str(), "mp4" | "mkv" | "webm" | "avi" | "mov" | "3gp" | "ts") {
        return "video".to_string();
    }
    if matches!(ext.as_str(), "mp3" | "wav" | "ogg" | "flac" | "m4a" | "aac" | "opus") {
        return "audio".to_string();
    }
    if matches!(ext.as_str(), "zip" | "rar" | "7z" | "tar" | "gz" | "tgz" | "bz2" | "xz") {
        return "archive".to_string();
    }
    if mime.starts_with("application/zip")
        || mime.contains("7z")
        || mime.contains("rar")
        || mime.contains("tar")
        || mime.contains("gzip")
    {
        return "archive".to_string();
    }
    if mime.starts_with("text/")
        || mime == "application/pdf"
        || mime.contains("msword")
        || mime.contains("officedocument")
        || mime.contains("ms-excel")
        || mime.contains("ms-powerpoint")
        || matches!(
            ext.as_str(),
            "pdf" | "doc" | "docx" | "xls" | "xlsx" | "ppt" | "pptx" | "txt" | "rtf" | "odt"
                | "ods" | "odp" | "epub" | "md" | "csv"
        )
    {
        return "document".to_string();
    }
    "other".to_string()
}

/// Whether a download in [status] may be retried (Failed/Cancelled yes,
/// everything else no).
pub fn download_retryable(status: String) -> bool {
    matches!(status.as_str(), STATUS_FAILED | STATUS_CANCELLED)
}

/// Seconds until completion at [speed_bps], or -1 when not estimable
/// (unknown total, zero speed, or already finished-with-unknown-total).
pub fn download_eta_seconds(downloaded: i64, total: i64, speed_bps: i64) -> i64 {
    if total <= 0 {
        return -1;
    }
    if downloaded >= total {
        return 0;
    }
    if speed_bps <= 0 {
        return -1;
    }
    (total - downloaded) / speed_bps
}

/// Human-readable size split into (value, unit) so Kotlin only concatenates
/// (units are language-neutral codes: B/KB/MB/GB/TB). Non-positive input is
/// reported as "0 B" (unknown totals are rendered by the UI separately).
pub fn format_download_size(bytes: i64) -> DownloadSize {
    const UNITS: [&str; 5] = ["B", "KB", "MB", "GB", "TB"];
    if bytes <= 0 {
        return DownloadSize {
            value: "0".to_string(),
            unit: "B".to_string(),
        };
    }
    let mut value = bytes as f64;
    let mut unit = 0usize;
    while value >= 1024.0 && unit < UNITS.len() - 1 {
        value /= 1024.0;
        unit += 1;
    }
    let text = if unit == 0 {
        bytes.to_string()
    } else if (value - value.trunc()).abs() < 0.05 {
        format!("{}", value.round() as i64)
    } else {
        format!("{value:.1}")
    };
    DownloadSize {
        value: text,
        unit: UNITS[unit].to_string(),
    }
}

/// The dangerous-extension set (Kotlin renders its confirmation dialog from
/// exactly this list so policy lives in one place).
pub fn dangerous_extensions() -> Vec<String> {
    DANGEROUS_EXTS.iter().map(|s| s.to_string()).collect()
}

/// Sliding-window speed meter: keeps samples from the last 3 seconds and
/// reports (last-first)/dt. A decreasing byte count (retry/restart) resets
/// the window. One instance per in-flight download (Kotlin side). UniFFI
/// objects are shared as `Arc<Self>`, so state sits behind a Mutex and
/// methods take `&self`.
#[derive(Debug, Default)]
pub struct DownloadMeter {
    samples: Mutex<VecDeque<(i64, i64)>>, // (now_ms, downloaded_bytes)
}

const METER_WINDOW_MS: i64 = 3_000;

impl DownloadMeter {
    pub fn new() -> Self {
        DownloadMeter {
            samples: Mutex::new(VecDeque::new()),
        }
    }

    /// Record a sample; returns the current speed in bytes/second (0 until
    /// two samples span a positive interval).
    pub fn push_sample(&self, now_ms: i64, downloaded_bytes: i64) -> i64 {
        let mut samples = self.samples.lock().unwrap_or_else(|e| e.into_inner());
        if let Some(&(_, last)) = samples.back() {
            if downloaded_bytes < last {
                samples.clear();
            }
        }
        samples.push_back((now_ms, downloaded_bytes));
        while samples.len() > 1 {
            let front_t = samples.front().map(|s| s.0).unwrap_or(now_ms);
            if now_ms - front_t > METER_WINDOW_MS {
                samples.pop_front();
            } else {
                break;
            }
        }
        let (Some(&(t0, d0)), Some(&(t1, d1))) = (samples.front(), samples.back()) else {
            return 0;
        };
        let dt = t1 - t0;
        if dt <= 0 || d1 <= d0 {
            return 0;
        }
        (d1 - d0) * 1000 / dt
    }
}

// ---------------------------------------------------------------------------
// Storage methods (same DB as history/bookmarks/settings)
// ---------------------------------------------------------------------------

fn row_from(r: &rusqlite::Row<'_>) -> rusqlite::Result<DownloadRow> {
    Ok(DownloadRow {
        id: r.get(0)?,
        system_id: r.get(1)?,
        url: r.get(2)?,
        filename: r.get(3)?,
        mime: r.get(4)?,
        total_bytes: r.get(5)?,
        downloaded_bytes: r.get(6)?,
        status: r.get(7)?,
        reason_code: r.get(8)?,
        created_time: r.get(9)?,
        finished_time: r.get(10)?,
        local_uri: r.get(11)?,
    })
}

const DOWNLOAD_COLUMNS: &str = "id, system_id, url, filename, mime, total_bytes, \
    downloaded_bytes, status, reason_code, created_time, finished_time, local_uri";

impl Storage {
    /// Plan a download: final sanitized filename (deduped against the
    /// ledger), effective MIME, and whether the extension needs explicit
    /// user confirmation. Kotlin enqueues with EXACTLY this filename.
    pub fn plan_download(&self, url: String, suggested_name: String, mime: String) -> DownloadPlan {
        let mut plan = plan_core(&url, &suggested_name, &mime);
        let conn = self.conn.lock().unwrap_or_else(|e| e.into_inner());
        let (base, ext) = split_extension(&plan.filename);
        let mut candidate = plan.filename.clone();
        let mut n: u32 = 1;
        loop {
            let exists: bool = conn
                .query_row(
                    "SELECT COUNT(*) > 0 FROM downloads WHERE filename = ?1",
                    params![candidate],
                    |r| r.get::<_, bool>(0),
                )
                .unwrap_or(false);
            if !exists {
                break;
            }
            candidate = with_suffix(&base, &ext, n);
            n += 1;
            if n > 10_000 {
                break;
            }
        }
        plan.filename = candidate;
        plan
    }

    /// Insert the ledger row AFTER DownloadManager accepted the request.
    /// Stores [filename] verbatim (it must match the destination Kotlin
    /// used — always pass `plan_download` output). Returns the row id, or
    /// -1 on failure (the download itself still proceeds in DownloadManager;
    /// the tracker logs and continues).
    pub fn record_download(
        &self,
        system_id: i64,
        url: String,
        filename: String,
        mime: String,
        total_bytes: i64,
    ) -> i64 {
        let conn = self.conn.lock().unwrap_or_else(|e| e.into_inner());
        match conn.execute(
            "INSERT INTO downloads (system_id, url, filename, mime, total_bytes, \
             downloaded_bytes, status, reason_code, created_time, finished_time, local_uri) \
             VALUES (?1, ?2, ?3, ?4, ?5, 0, 'Pending', 0, ?6, 0, '')",
            params![system_id, url, filename, mime, total_bytes, now_ms()],
        ) {
            Ok(_) => conn.last_insert_rowid(),
            Err(_) => -1,
        }
    }

    /// Apply a progress/status sample from DownloadManager, keyed by
    /// [system_id]. `total_bytes` < 0 keeps the stored value; an empty
    /// [local_uri] keeps the stored one. Returns false for unknown ids or
    /// invalid status strings.
    pub fn update_download(
        &self,
        system_id: i64,
        downloaded_bytes: i64,
        total_bytes: i64,
        status: String,
        reason_code: i64,
        local_uri: String,
    ) -> bool {
        if !is_valid_status(&status) {
            return false;
        }
        let conn = self.conn.lock().unwrap_or_else(|e| e.into_inner());
        let finished = if is_finished(&status) { now_ms() } else { 0 };
        // CASE guards: total_bytes < 0 keeps the stored total, empty
        // local_uri keeps the stored uri, finished_time stamps only on
        // terminal statuses.
        conn.execute(
            "UPDATE downloads SET downloaded_bytes = ?2,              total_bytes = CASE WHEN ?3 >= 0 THEN ?3 ELSE total_bytes END,              status = ?4, reason_code = ?5,              local_uri = CASE WHEN ?6 <> '' THEN ?6 ELSE local_uri END,              finished_time = CASE WHEN ?7 > 0 THEN ?7 ELSE finished_time END              WHERE system_id = ?1",
            params![
                system_id,
                downloaded_bytes.max(0),
                total_bytes,
                status,
                reason_code,
                local_uri,
                finished
            ],
        )
        .map(|n| n > 0)
        .unwrap_or(false)
    }

    /// All downloads, active first (Running, Pending, Paused), then Failed,
    /// Cancelled, Done — newest first within each group.
    pub fn list_downloads(&self) -> Vec<DownloadRow> {
        // NOTE: mirrors query_bookmarks' shape on purpose — a let-bound
        // `rows` (not a tail-position match) keeps rusqlite's statement
        // temporaries inside this statement's scope.
        let conn = self.conn.lock().unwrap_or_else(|e| e.into_inner());
        let sql = format!(
            "SELECT {DOWNLOAD_COLUMNS} FROM downloads ORDER BY \
             CASE status WHEN 'Running' THEN 0 WHEN 'Pending' THEN 1 WHEN 'Paused' THEN 2 \
             WHEN 'Failed' THEN 3 WHEN 'Cancelled' THEN 4 ELSE 5 END, created_time DESC, id DESC"
        );
        let rows: Vec<DownloadRow> = match conn.prepare(&sql) {
            Ok(mut stmt) => stmt
                .query_map(params![], row_from)
                .ok()
                .map(|r| r.filter_map(|x| x.ok()).collect())
                .unwrap_or_default(),
            Err(_) => Vec::new(),
        };
        rows
    }

    /// One row by DownloadManager id, if tracked.
    pub fn download_by_system_id(&self, system_id: i64) -> Option<DownloadRow> {
        let conn = self.conn.lock().unwrap_or_else(|e| e.into_inner());
        let sql = format!("SELECT {DOWNLOAD_COLUMNS} FROM downloads WHERE system_id = ?1");
        conn.query_row(&sql, params![system_id], row_from).ok()
    }

    /// Delete one ledger row by its own id.
    pub fn delete_download(&self, id: i64) -> bool {
        let conn = self.conn.lock().unwrap_or_else(|e| e.into_inner());
        conn.execute("DELETE FROM downloads WHERE id = ?1", params![id])
            .map(|n| n > 0)
            .unwrap_or(false)
    }

    /// Delete all finished rows (Done/Failed/Cancelled); returns the count.
    pub fn clear_finished_downloads(&self) -> i64 {
        let conn = self.conn.lock().unwrap_or_else(|e| e.into_inner());
        conn.execute(
            "DELETE FROM downloads WHERE status IN ('Done', 'Failed', 'Cancelled')",
            params![],
        )
        .map(|n| n as i64)
        .unwrap_or(0)
    }
}

