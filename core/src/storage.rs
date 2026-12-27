//! Persistent on-disk storage backed by `rusqlite` (bundled SQLite).
//!
//! This module owns the `aeron.db` database that previously lived in Android
//! Room. The `history` and `bookmarks` tables deliberately keep the *same*
//! schema Room used, so an existing Room database is migrated in place with no
//! data loss. New tables (`settings`, `adblock_whitelist`) are added on open.
//!
//! Robustness rules (never crash the app from a bad DB):
//! * Before any write we keep an `aeron.db.bak` copy of a *valid* existing DB.
//! * If the main DB is missing or corrupt we recover from `aeron.db.bak`.
//! * If even that fails we fall back to a fresh empty DB, and as a last resort
//!   an in-memory DB, so the UI always has somewhere to talk to.

use std::collections::{HashMap, HashSet};
use std::fs;
use std::path::Path;
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::{Arc, Mutex, RwLock};
use std::time::{SystemTime, UNIX_EPOCH};

use rusqlite::{params, Connection};

// UniFFI (UDL mode) maps the `HistoryRow` / `BookmarkRow` dictionaries to these
// structs by field name. They mirror `core/src/aeron_core.udl`.
#[derive(Debug, Clone)]
pub struct HistoryRow {
    pub id: i64,
    pub url: String,
    pub title: String,
    pub visit_time: i64,
}

#[derive(Debug, Clone)]
pub struct BookmarkRow {
    pub url: String,
    pub title: String,
    pub created_time: i64,
    /// Chrome folder name from an HTML bookmark import (v0.7.4); empty for
    /// bookmarks added in-app. Additive column (see `init_schema`).
    pub folder: String,
}

/// One omnibox suggestion row (v0.6.1): a bookmark or a history visit.
/// `host` is the display label built by Rust ([`crate::url::display_host`]);
/// `title` falls back to the URL when the stored title is empty.
#[derive(Debug, Clone)]
pub struct SuggestionRow {
    pub url: String,
    pub title: String,
    pub host: String,
    pub is_bookmark: bool,
    // "bookmark" | "history" | "search" (v0.7.0 PR3) — drives the icon.
    pub kind: String,
}


/// Error returned by [Storage::new] when the database cannot be opened (and even
/// the in-memory fallback failed). Surfaced to Kotlin as a thrown exception so
/// the app can report a clear error instead of panicking across the FFI boundary.
///
/// Declared in UDL as `[Error] enum StorageError { "OpenFailed" };` and attached
/// to the constructor with `[Throws=StorageError]` (UniFFI 0.27 UDL syntax). The
/// Rust side implements `std::error::Error` (via `thiserror`) so UniFFI can lower
/// it across the FFI boundary — do NOT add a `uniffi::Error` derive.
#[derive(Debug, thiserror::Error)]
pub enum StorageError {
    #[error("failed to open the database (and the in-memory fallback failed)")]
    OpenFailed,
}

/// Backup import/export failures (v0.7.4). Declared in UDL as
/// `[Error] enum BackupError` and attached with `[Throws=BackupError]`;
/// Kotlin sees them as `BackupException` subclasses. Rust renders NO
/// localized text — Kotlin maps each variant to its EN/VI string.
#[derive(Debug, PartialEq, Eq, thiserror::Error)]
pub enum BackupError {
    #[error("not an AERON backup file")]
    NotAnAeronBackup,
    #[error("backup file is corrupt or has invalid structure")]
    Corrupt,
    #[error("backup was created by a newer AERON version")]
    NewerVersionUnsupported,
    #[error("backup contains nothing to import")]
    Empty,
    #[error("backup file is too large")]
    TooLarge,
    #[error("database error while applying the backup")]
    Internal,
}

/// How [Storage::apply_backup] reconciles the file with the live DB.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum BackupMode {
    Merge,
    Replace,
}

/// Counts of what a backup file would import (from `preview_backup`).
#[derive(Debug, Clone)]
pub struct BackupPreview {
    pub bookmarks: i64,
    pub history: i64,
    pub settings: i64,
    pub whitelist: i64,
    pub skipped: i64,
    pub newer_version: bool,
    pub version: i32,
    pub app_version: String,
    pub created_at: i64,
}

/// Outcome of a successful `apply_backup`.
#[derive(Debug, Clone, Default)]
pub struct ApplyReport {
    pub bookmarks_imported: i64,
    pub bookmarks_skipped: i64,
    pub history_imported: i64,
    pub history_skipped: i64,
    pub settings_written: i64,
    pub whitelist_added: i64,
}

/// Outcome of `import_bookmarks_html` (Netscape/Chrome bookmark file).
#[derive(Debug, Clone, Default)]
pub struct BookmarkImportReport {
    pub imported: i64,
    pub duplicates: i64,
    pub skipped: i64,
}

pub struct Storage {
    pub(crate) conn: Arc<Mutex<Connection>>,
    // On-disk path of the main DB file (used for the pre-restore snapshot
    // taken before a Replace-restore; see `apply_backup`).
    db_path: String,
    // In-memory folded suggestion index (v0.6.2 PR3), rebuilt lazily when
    // the generation counter moves (history/bookmark mutations bump it).
    index_gen: AtomicU64,
    index: RwLock<Option<(u64, Arc<Vec<SuggestionEntry>>)>>,
}

/// One pre-folded suggestion-index row (bookmarks first, then history).
#[derive(Debug, Clone)]
struct SuggestionEntry {
    is_bookmark: bool,
    title: String,
    url: String,
    host: String,
    key_title: String,
    key_url: String,
}

impl SuggestionEntry {
    fn row(&self) -> SuggestionRow {
        SuggestionRow {
            title: if self.title.is_empty() {
                self.url.clone()
            } else {
                self.title.clone()
            },
            host: self.host.clone(),
            url: self.url.clone(),
            is_bookmark: self.is_bookmark,
            kind: if self.is_bookmark {
                "bookmark".to_string()
            } else {
                "history".to_string()
            },
        }
    }
}

pub(crate) fn now_ms() -> i64 {
    // `Duration::as_millis()` is a `u128`; convert via `try_from` (rather than
    // `as i64`) so clippy's `cast_possible_truncation` stays quiet on the
    // strictly-wider `u128 -> i64` conversion.
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| i64::try_from(d.as_millis()).unwrap_or(0))
        .unwrap_or(0)
}

fn integrity_ok(conn: &Connection) -> bool {
    match conn.query_row("PRAGMA integrity_check(1)", params![], |row| {
        row.get::<_, String>(0)
    }) {
        Ok(s) => s == "ok",
        Err(_) => false,
    }
}

/// HTML-escape the five significant characters so a bookmark title or URL can be
/// embedded safely inside an HTML attribute / text node.
fn html_escape(s: &str) -> String {
    let mut out = String::with_capacity(s.len());
    for c in s.chars() {
        match c {
            '&' => out.push_str("&amp;"),
            '<' => out.push_str("&lt;"),
            '>' => out.push_str("&gt;"),
            '"' => out.push_str("&quot;"),
            '\'' => out.push_str("&#39;"),
            _ => out.push(c),
        }
    }
    out
}

fn open_readonly(path: &str) -> Option<Connection> {
    Connection::open(path).ok()
}

fn open_in_memory() -> Option<Connection> {
    // Last-resort fallback so the UI always has somewhere to talk to. Returns
    // `None` only if SQLite itself cannot create an in-memory database (about as
    // unrecoverable as it gets); the caller then surfaces `StorageError::OpenFailed`
    // to Kotlin instead of panicking across the FFI boundary.
    Connection::open_in_memory().ok()
}

fn open_or_recover(main: &str, bak: &Path) -> Option<Connection> {
    // Try the main file first.
    if let Ok(conn) = Connection::open(main) {
        if integrity_ok(&conn) {
            return Some(conn);
        }
    }
    // Main is missing or corrupt: recover from the backup if we have one.
    if bak.exists() {
        let _ = fs::remove_file(main);
        if fs::copy(bak, main).is_ok() {
            if let Ok(conn) = Connection::open(main) {
                if integrity_ok(&conn) {
                    return Some(conn);
                }
            }
        }
    }
    None
}

// --- One-time v0.5.3 → v0.5.5 settings migration -------------------------------
//
// Up to v0.5.3, settings lived in a Jetpack DataStore `aeron_settings` file
// (`datastore/aeron_settings.preferences_pb`), a protobuf blob with no Rust
// reader. We never want the DataStore library in the app again, so we parse the
// protobuf by hand here (it is a tiny, fixed schema) and copy the values into
// the Rust `settings` table + adblock whitelist. The Kotlin side only has to
// pass the file path once; idempotency lives in Rust.

/// A single protobuf field decoded from the wire (no schema needed).
struct PbField {
    field: u64,
    /// Raw value bytes. For wire type 2 (length-delimited) this is the inner
    /// content; for 0/1/5 it is the raw varint / fixed bytes.
    raw: Vec<u8>,
    /// For length-delimited fields, the field list parsed *from* `raw`.
    children: Vec<PbField>,
}

/// Read a base-128 varint starting at `i`; return (value, next_index).
fn read_varint(buf: &[u8], mut i: usize) -> (u64, usize) {
    let mut shift: u32 = 0;
    let mut result: u64 = 0;
    loop {
        if i >= buf.len() {
            return (result, i);
        }
        let b = buf[i];
        result |= ((b & 0x7f) as u64) << shift;
        i += 1;
        if b & 0x80 == 0 {
            break;
        }
        shift += 7;
        if shift >= 64 {
            break;
        }
    }
    (result, i)
}

/// Parse a protobuf message body into a (nested) list of fields. Length-delimited
/// fields are recursively expanded into `children`. Stops defensively on an
/// unknown wire type or a truncated buffer rather than panicking.
fn parse_pb(buf: &[u8]) -> Vec<PbField> {
    let mut out = Vec::new();
    let mut i = 0;
    while i < buf.len() {
        let (tag, ni) = read_varint(buf, i);
        i = ni;
        // Keep these as `u64` (no narrowing cast) so protobuf field numbers fit
        // and clippy's `cast_possible_truncation` stays quiet.
        let field = tag >> 3;
        let wire = tag & 0x7;
        let (raw, next) = match wire {
            0 => {
                let (v, ni2) = read_varint(buf, i);
                (v.to_le_bytes().to_vec(), ni2)
            }
            1 => {
                if i + 8 > buf.len() {
                    break;
                }
                (buf[i..i + 8].to_vec(), i + 8)
            }
            2 => {
                let (len, ni2) = read_varint(buf, i);
                // `len` is a `u64` varint; on the 64-bit build target `usize`
                // is the same width, so this same-width `as` is not a
                // truncating cast (clippy `cast_possible_truncation` stays quiet).
                let len = len as usize;
                if ni2 + len > buf.len() {
                    break;
                }
                (buf[ni2..ni2 + len].to_vec(), ni2 + len)
            }
            5 => {
                if i + 4 > buf.len() {
                    break;
                }
                (buf[i..i + 4].to_vec(), i + 4)
            }
            _ => break,
        };
        let children = if wire == 2 { parse_pb(&raw) } else { Vec::new() };
        out.push(PbField { field, raw, children });
        i = next;
    }
    out
}

/// A typed value from the DataStore preferences protobuf.
enum PrefValue {
    Bool(bool),
    Str(String),
    Set(Vec<String>),
}

/// Decode a DataStore `Preferences` protobuf blob into a key → value map.
///
/// Schema (androidx.datastore.preferences):
///   message Preferences { repeated PreferenceMap preferences = 1; }
///   PreferenceMap { string key = 1; Value value = 2; }
///   Value oneof { bool boolean=1; float=2; int32=3; int64=4; double=5;
///                 string=6; StringSet set=7; }
///   StringSet { repeated string strings = 1; }
///
/// Always returns a map (empty if `bytes` is not a valid preferences blob); the
/// caller falls back to defaults on an empty result instead of crashing.
fn decode_datastore_prefs(bytes: &[u8]) -> HashMap<String, PrefValue> {
    let top = parse_pb(bytes);
    let mut map: HashMap<String, PrefValue> = HashMap::new();
    for pm in top.iter().filter(|f| f.field == 1) {
        let Some(key) = pm
            .children
            .iter()
            .find(|c| c.field == 1)
            .and_then(|c| String::from_utf8(c.raw.clone()).ok())
        else {
            continue;
        };
        let Some(vf) = pm.children.iter().find(|c| c.field == 2) else {
            continue;
        };
        let Some(one) = vf.children.first() else {
            continue;
        };
        match one.field {
            1 => {
                // bool: varint, low byte is 0/1.
                let b = one.raw.first().copied().unwrap_or(0) != 0;
                map.insert(key, PrefValue::Bool(b));
            }
            6 => {
                if let Ok(s) = String::from_utf8(one.raw.clone()) {
                    map.insert(key, PrefValue::Str(s));
                }
            }
            7 => {
                let mut set = Vec::new();
                for s in one.children.iter().filter(|c| c.field == 1) {
                    if let Ok(s) = String::from_utf8(s.raw.clone()) {
                        set.push(s);
                    }
                }
                map.insert(key, PrefValue::Set(set));
            }
            _ => {}
        }
    }
    map
}

/// Accent-insensitive match (v0.6.1): both sides reduced to search keys
/// (lowercase, Vietnamese diacritics stripped) before the contains check,
/// so "tieng viet" matches "Tiếng Việt". An empty key matches everything.
fn key_matches(key: &str, title: &str, url: &str) -> bool {
    key.is_empty()
        || crate::text::to_search_key(title).contains(key)
        || crate::text::to_search_key(url).contains(key)
}

impl Storage {
    /// Open (creating if needed) the `aeron.db` database inside `db_dir`.
    ///
    /// Safe against a corrupt or missing database: a valid existing DB is backed
    /// up to `aeron.db.bak` before any write, and a corrupt main DB is recovered
    /// from that backup. Never panics on a bad DB — if even the in-memory
    /// fallback cannot be created, returns [`StorageError::OpenFailed`].
    pub fn new(db_dir: String) -> Result<Storage, StorageError> {
        let dir = Path::new(&db_dir);
        let _ = fs::create_dir_all(dir);
        let main_path = dir.join("aeron.db");
        let main = main_path.to_string_lossy().into_owned();
        let bak = dir.join("aeron.db.bak");

        // Back up a valid existing DB once (before we touch it). The connection
        // used only to probe integrity uses a separate handle; a failure simply
        // means "don't bother backing up" (never `.unwrap()`-panics).
        if main_path.exists()
            && !bak.exists()
            && open_readonly(&main)
                .or_else(open_in_memory)
                .is_some_and(|c| integrity_ok(&c))
        {
            let _ = fs::copy(&main, &bak);
        }

        let conn = match open_or_recover(&main, &bak) {
            Some(c) => c,
            None => match Connection::open(&main) {
                Ok(c) => c,
                Err(_) => match open_in_memory() {
                    Some(c) => c,
                    None => return Err(StorageError::OpenFailed),
                },
            },
        };

        let storage = Storage {
            conn: Arc::new(Mutex::new(conn)),
            db_path: main,
            index_gen: AtomicU64::new(0),
            index: RwLock::new(None),
        };
        storage.init_schema();
        Ok(storage)
    }

    fn init_schema(&self) {
        let conn = self.conn.lock().unwrap_or_else(|e| e.into_inner());
        let _ = conn.execute_batch(
            "CREATE TABLE IF NOT EXISTS history (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                url TEXT NOT NULL,
                title TEXT,
                visit_time INTEGER NOT NULL
            );
            CREATE TABLE IF NOT EXISTS bookmarks (
                url TEXT PRIMARY KEY,
                title TEXT,
                created_time INTEGER NOT NULL,
                folder TEXT NOT NULL DEFAULT ''
            );
            CREATE TABLE IF NOT EXISTS settings (
                key TEXT PRIMARY KEY,
                value TEXT
            );
            CREATE TABLE IF NOT EXISTS adblock_whitelist (
                domain TEXT PRIMARY KEY
            );
            CREATE INDEX IF NOT EXISTS idx_history_url_visit
                ON history (url, visit_time);
            CREATE TABLE IF NOT EXISTS downloads (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                system_id INTEGER NOT NULL DEFAULT 0,
                url TEXT NOT NULL,
                filename TEXT NOT NULL,
                mime TEXT NOT NULL DEFAULT '',
                total_bytes INTEGER NOT NULL DEFAULT -1,
                downloaded_bytes INTEGER NOT NULL DEFAULT 0,
                status TEXT NOT NULL DEFAULT 'Pending',
                reason_code INTEGER NOT NULL DEFAULT 0,
                created_time INTEGER NOT NULL,
                finished_time INTEGER NOT NULL DEFAULT 0,
                local_uri TEXT NOT NULL DEFAULT ''
            );
            CREATE INDEX IF NOT EXISTS idx_downloads_created
                ON downloads (created_time DESC);",
        );
        // v0.7.3 migration: PiP was removed; drop its legacy setting so a
        // pre-0.7.3 install upgrades cleanly (idempotent on every open).
        let _ = conn.execute("DELETE FROM settings WHERE key = 'pip_enabled'", params![]);
        // v0.7.4 migration: bookmark folders (Chrome HTML import). Additive
        // only; the ALTER errors with "duplicate column" on later opens and
        // that error is deliberately ignored (same pattern as above).
        let _ = conn.execute(
            "ALTER TABLE bookmarks ADD COLUMN folder TEXT NOT NULL DEFAULT ''",
            params![],
        );
    }

    pub fn add_visit(&self, url: String, title: String, visit_time: i64) {
        let conn = self.conn.lock().unwrap_or_else(|e| e.into_inner());
        let _ = conn.execute(
            "INSERT INTO history (url, title, visit_time) VALUES (?1, ?2, ?3)",
            params![url, title, visit_time],
        );
        self.bump_suggestion_index();
    }

    pub fn recent_history(&self) -> Vec<HistoryRow> {
        self.query_history("")
    }

    pub fn search_history(&self, query: String) -> Vec<HistoryRow> {
        self.query_history(&query)
    }

    fn query_history(&self, query: &str) -> Vec<HistoryRow> {
        // Fetch recent-first, then filter in Rust with accent-insensitive
        // search keys (v0.6.1): SQL LIKE cannot fold Vietnamese diacritics.
        let conn = self.conn.lock().unwrap_or_else(|e| e.into_inner());
        let rows: Vec<HistoryRow> = match conn.prepare(
            "SELECT id, url, title, visit_time FROM history ORDER BY visit_time DESC",
        ) {
            Ok(mut stmt) => stmt
                .query_map(params![], |row| {
                    Ok(HistoryRow {
                        id: row.get(0)?,
                        url: row.get(1)?,
                        title: row.get(2)?,
                        visit_time: row.get(3)?,
                    })
                })
                .ok()
                .map(|r| r.filter_map(|x| x.ok()).collect())
                .unwrap_or_default(),
            Err(_) => Vec::new(),
        };
        if query.is_empty() {
            return rows;
        }
        let key = crate::text::to_search_key(query);
        rows.into_iter()
            .filter(|r| key_matches(&key, &r.title, &r.url))
            .collect()
    }

    pub fn delete_history(&self, id: i64) {
        let conn = self.conn.lock().unwrap_or_else(|e| e.into_inner());
        let _ = conn.execute("DELETE FROM history WHERE id = ?1", params![id]);
        self.bump_suggestion_index();
    }

    /// Delete history. `older_than_ms <= 0` clears everything; otherwise only
    /// visits older than the given timestamp are removed (time-range delete).
    pub fn clear_history(&self, older_than_ms: i64) {
        let conn = self.conn.lock().unwrap_or_else(|e| e.into_inner());
        if older_than_ms <= 0 {
            let _ = conn.execute("DELETE FROM history", params![]);
        } else {
            let _ = conn.execute(
                "DELETE FROM history WHERE visit_time < ?1",
                params![older_than_ms],
            );
        }
        self.bump_suggestion_index();
    }

    pub fn add_bookmark(&self, url: String, title: String) {
        let conn = self.conn.lock().unwrap_or_else(|e| e.into_inner());
        let _ = conn.execute(
            "INSERT OR REPLACE INTO bookmarks (url, title, created_time, folder) VALUES (?1, ?2, ?3, '')",
            params![url, title, now_ms()],
        );
        self.bump_suggestion_index();
    }

    pub fn remove_bookmark(&self, url: String) {
        let conn = self.conn.lock().unwrap_or_else(|e| e.into_inner());
        let _ = conn.execute("DELETE FROM bookmarks WHERE url = ?1", params![url]);
        self.bump_suggestion_index();
    }

    pub fn is_bookmarked(&self, url: String) -> bool {
        let conn = self.conn.lock().unwrap_or_else(|e| e.into_inner());
        conn.query_row(
            "SELECT COUNT(*) > 0 FROM bookmarks WHERE url = ?1",
            params![url],
            |row| row.get::<_, bool>(0),
        )
        .unwrap_or(false)
    }

    pub fn list_bookmarks(&self) -> Vec<BookmarkRow> {
        self.query_bookmarks("")
    }

    pub fn search_bookmarks(&self, query: String) -> Vec<BookmarkRow> {
        self.query_bookmarks(&query)
    }

    /// Omnibox suggestions (v0.6.1): matching bookmarks first (most recent
    /// first), then matching history visits, de-duplicated by URL and capped
    /// at 6. Matching is accent-insensitive; a blank query yields the most
    /// recent bookmarks + visits.
    /// Bump the suggestion-index generation (called by every history /
    /// bookmark mutation; the index rebuilds lazily on next use).
    fn bump_suggestion_index(&self) {
        self.index_gen.fetch_add(1, Ordering::SeqCst);
    }

    /// Folded in-memory index over all bookmarks + history rows, rebuilt
    /// only when the generation moved. Queries then scan pre-folded keys:
    /// no SQLite round-trip and no per-keystroke folding of every row.
    fn suggestion_index(&self) -> Arc<Vec<SuggestionEntry>> {
        let gen = self.index_gen.load(Ordering::SeqCst);
        if let Ok(g) = self.index.read() {
            if let Some((cached_gen, arc)) = &*g {
                if *cached_gen == gen {
                    return arc.clone();
                }
            }
        }
        let mut entries = Vec::new();
        for b in self.query_bookmarks("") {
            entries.push(SuggestionEntry {
                is_bookmark: true,
                key_title: crate::text::to_search_key(&b.title),
                key_url: crate::text::to_search_key(&b.url),
                host: crate::url::display_host(&b.url),
                title: b.title,
                url: b.url,
            });
        }
        for h in self.query_history("") {
            entries.push(SuggestionEntry {
                is_bookmark: false,
                key_title: crate::text::to_search_key(&h.title),
                key_url: crate::text::to_search_key(&h.url),
                host: crate::url::display_host(&h.url),
                title: h.title,
                url: h.url,
            });
        }
        let arc = Arc::new(entries);
        if let Ok(mut g) = self.index.write() {
            *g = Some((gen, arc.clone()));
        }
        arc
    }

    pub fn suggestions(&self, query: String) -> Vec<SuggestionRow> {
        let key = crate::text::to_search_key(&query);
        let idx = self.suggestion_index();
        let hit = |e: &SuggestionEntry| {
            key.is_empty() || e.key_title.contains(key.as_str()) || e.key_url.contains(key.as_str())
        };
        let mut out: Vec<SuggestionRow> = Vec::new();
        // Search row (v0.7.0 PR3): when the typed text is not itself a URL,
        // the first suggestion is a web search for it. Kotlin navigates via
        // the usual normalize path, which applies the chosen engine.
        let trimmed = query.trim();
        if !trimmed.is_empty() && !crate::url::looks_like_url(trimmed) {
            out.push(SuggestionRow {
                url: trimmed.to_string(),
                title: trimmed.to_string(),
                host: String::new(),
                is_bookmark: false,
                kind: "search".to_string(),
            });
        }
        for e in idx.iter() {
            if e.is_bookmark && hit(e) {
                out.push(e.row());
            }
        }
        for e in idx.iter() {
            if e.is_bookmark {
                continue;
            }
            if out.len() >= 6 {
                break;
            }
            if hit(e) && !out.iter().any(|s| s.url == e.url) {
                out.push(e.row());
            }
        }
        out.truncate(6);
        out
    }


    fn query_bookmarks(&self, query: &str) -> Vec<BookmarkRow> {
        // Same accent-insensitive Rust-side filter as [query_history] (v0.6.1).
        let conn = self.conn.lock().unwrap_or_else(|e| e.into_inner());
        let rows: Vec<BookmarkRow> = match conn.prepare(
            "SELECT url, title, created_time, folder FROM bookmarks ORDER BY created_time DESC",
        ) {
            Ok(mut stmt) => stmt
                .query_map(params![], |row| {
                    Ok(BookmarkRow {
                        url: row.get(0)?,
                        title: row.get(1)?,
                        created_time: row.get(2)?,
                        folder: row.get(3)?,
                    })
                })
                .ok()
                .map(|r| r.filter_map(|x| x.ok()).collect())
                .unwrap_or_default(),
            Err(_) => Vec::new(),
        };
        if query.is_empty() {
            return rows;
        }
        let key = crate::text::to_search_key(query);
        rows.into_iter()
            .filter(|r| key_matches(&key, &r.title, &r.url))
            .collect()
    }

    /// Toggle a bookmark; returns the new bookmarked state (true = now saved).
    pub fn toggle_bookmark(&self, url: String, title: String) -> bool {
        if self.is_bookmarked(url.clone()) {
            self.remove_bookmark(url);
            false
        } else {
            self.add_bookmark(url, title);
            true
        }
    }

    pub fn get_setting(&self, key: String) -> Option<String> {
        let conn = self.conn.lock().unwrap_or_else(|e| e.into_inner());
        conn.query_row(
            "SELECT value FROM settings WHERE key = ?1",
            params![key],
            |row| row.get::<_, String>(0),
        )
        .ok()
    }

    pub fn set_setting(&self, key: String, value: String) {
        let conn = self.conn.lock().unwrap_or_else(|e| e.into_inner());
        let _ = conn.execute(
            "INSERT INTO settings (key, value) VALUES (?1, ?2)
             ON CONFLICT(key) DO UPDATE SET value = ?2",
            params![key, value],
        );
    }

    pub fn add_to_whitelist(&self, domain: String) {
        let conn = self.conn.lock().unwrap_or_else(|e| e.into_inner());
        let _ = conn.execute(
            "INSERT OR IGNORE INTO adblock_whitelist (domain) VALUES (?1)",
            params![domain],
        );
    }

    pub fn remove_from_whitelist(&self, domain: String) {
        let conn = self.conn.lock().unwrap_or_else(|e| e.into_inner());
        let _ = conn.execute(
            "DELETE FROM adblock_whitelist WHERE domain = ?1",
            params![domain],
        );
    }

    pub fn is_whitelisted(&self, domain: String) -> bool {
        let conn = self.conn.lock().unwrap_or_else(|e| e.into_inner());
        conn.query_row(
            "SELECT COUNT(*) > 0 FROM adblock_whitelist WHERE domain = ?1",
            params![domain],
            |row| row.get::<_, bool>(0),
        )
        .unwrap_or(false)
    }

    pub fn list_whitelist(&self) -> Vec<String> {
        let conn = self.conn.lock().unwrap_or_else(|e| e.into_inner());
        let mut out: Vec<String> = Vec::new();
        if let Ok(mut stmt) = conn.prepare("SELECT domain FROM adblock_whitelist ORDER BY domain") {
            if let Ok(rows) = stmt.query_map(params![], |row| row.get::<_, String>(0)) {
                for domain in rows.filter_map(|r| r.ok()) {
                    out.push(domain);
                }
            }
        }
        out
    }

    /// Total number of history rows.
    pub fn history_count(&self) -> i64 {
        let conn = self.conn.lock().unwrap_or_else(|e| e.into_inner());
        conn.query_row("SELECT COUNT(*) FROM history", params![], |r| r.get::<_, i64>(0))
            .unwrap_or(0)
    }

    /// Total number of saved bookmarks.
    pub fn bookmark_count(&self) -> i64 {
        let conn = self.conn.lock().unwrap_or_else(|e| e.into_inner());
        conn.query_row("SELECT COUNT(*) FROM bookmarks", params![], |r| r.get::<_, i64>(0))
            .unwrap_or(0)
    }

    // ------------------------------------------------------------------
    // Bookmark HTML export/import (Netscape format, Chrome-compatible).
    // ------------------------------------------------------------------

    /// Export bookmarks in the Netscape Bookmark File format used by Chrome /
    /// Firefox. Bookmarks saved from a Chrome HTML import keep their folder:
    /// each folder becomes an `<H3>` group with a nested `<DL>`. Titles and
    /// URLs are HTML-escaped; `ADD_DATE` carries `created_time` in seconds
    /// (the Chrome convention).
    pub fn export_bookmarks_html(&self) -> String {
        let rows = self.query_bookmarks("");
        let mut out = String::from(
            "<!DOCTYPE NETSCAPE-Bookmark-file-1>\n\
             <META HTTP-EQUIV=\"Content-Type\" content=\"text/html; charset=UTF-8\">\n\
             <TITLE>Bookmarks</TITLE>\n\
             <H1>Bookmarks</H1>\n\
             <DL><p>\n",
        );
        let line = |b: &BookmarkRow| {
            format!(
                "<DT><A HREF=\"{}\" ADD_DATE=\"{}\">{}</A>\n",
                html_escape(&b.url),
                (b.created_time / 1000).max(0),
                html_escape(&b.title)
            )
        };
        // Root-level bookmarks first, then each non-empty folder group in
        // first-seen order.
        for row in &rows {
            if row.folder.is_empty() {
                out.push_str("    ");
                out.push_str(&line(row));
            }
        }
        let mut folders: Vec<String> = Vec::new();
        for row in &rows {
            if !row.folder.is_empty() && !folders.contains(&row.folder) {
                folders.push(row.folder.clone());
            }
        }
        for folder in &folders {
            out.push_str(&format!("    <DT><H3>{}</H3>\n    <DL><p>\n", html_escape(folder)));
            for row in rows.iter().filter(|r| &r.folder == folder) {
                out.push_str("        ");
                out.push_str(&line(row));
            }
            out.push_str("    </DL><p>\n");
        }
        out.push_str("</DL><p>\n");
        out
    }

    /// Import a Chrome/Netscape bookmark HTML file.
    ///
    /// * Title comes from the `<A>` element text (HTML entities decoded); a
    ///   missing/blank title falls back to the URL.
    /// * Folder path comes from enclosing `<H3>` groups (`"Bar / Sub"`),
    ///   stored in the `folder` column.
    /// * `ADD_DATE` (epoch seconds) becomes `created_time`.
    /// * URLs containing `javascript:`/`data:` (or empty / absurdly long)
    ///   are skipped as errors. A URL already bookmarked (in the DB or
    ///   earlier in the same file) is a duplicate: it is only overwritten
    ///   when the incoming `ADD_DATE` is strictly newer — never duplicated.
    ///
    /// Returns exact counts: imported / duplicates / skipped.
    pub fn import_bookmarks_html(&self, html: String) -> BookmarkImportReport {
        let mut report = BookmarkImportReport::default();
        let entries = parse_netscape_bookmarks(&html);
        if entries.is_empty() {
            return report;
        }
        let mut conn = self.conn.lock().unwrap_or_else(|e| e.into_inner());
        let tx = match conn.transaction() {
            Ok(t) => t,
            Err(_) => {
                report.skipped = entries.len() as i64;
                return report;
            }
        };
        // Existing url -> created_time, loaded once (PK lookups after that).
        let mut existing: HashMap<String, i64> = HashMap::new();
        {
            if let Ok(mut stmt) = tx.prepare("SELECT url, created_time FROM bookmarks") {
                if let Ok(rows) =
                    stmt.query_map(params![], |r| Ok((r.get::<_, String>(0)?, r.get::<_, i64>(1)?)))
                {
                    for r in rows.filter_map(|x| x.ok()) {
                        existing.insert(r.0, r.1);
                    }
                }
            }
        }
        for e in &entries {
            let url = e.url.trim();
            if !backup_url_acceptable(url) {
                report.skipped += 1;
                continue;
            }
            let title = if e.title.trim().is_empty() {
                url.to_string()
            } else {
                clamp_chars(e.title.trim(), BACKUP_MAX_TITLE_CHARS)
            };
            let created = if e.add_date_ms > 0 { e.add_date_ms } else { now_ms() };
            let existing_ct = existing.get(url).copied();
            match existing_ct {
                None => {
                    match tx.execute(
                        "INSERT INTO bookmarks (url, title, created_time, folder) VALUES (?1, ?2, ?3, ?4)",
                        params![url, title, created, e.folder],
                    ) {
                        Ok(_) => {
                            existing.insert(url.to_string(), created);
                            report.imported += 1;
                        }
                        Err(_) => report.skipped += 1,
                    }
                }
                Some(ct) => {
                    report.duplicates += 1;
                    if created > ct {
                        let _ = tx.execute(
                            "UPDATE bookmarks SET title = ?2, created_time = ?3, folder = ?4 WHERE url = ?1",
                            params![url, title, created, e.folder],
                        );
                        existing.insert(url.to_string(), created);
                    }
                }
            }
        }
        match tx.commit() {
            Ok(()) => self.bump_suggestion_index(),
            Err(_) => {
                report.skipped += report.imported;
                report.imported = 0;
            }
        }
        report
    }

    // ------------------------------------------------------------------
    // Backup v2 (v0.7.4): safe two-step restore (preview -> apply).
    //
    // Format v2: {"format":"aeron-backup","version":2,"created_at":<ms>,
    //   "app_version":"0.7.4","history":[...],"bookmarks":[...],
    //   "settings":{...},"whitelist":[...],"desktop_domains":[...],
    //   "site_permissions":"...","adblock":{...}}
    // Legacy v1 files written by <=0.7.3 (the four sections only, no
    // format/version keys) remain readable.
    //
    // Exported settings: every user setting EXCEPT internal bookkeeping
    // keys (`migrated_v1`; the removed `pip_enabled` is likewise dropped
    // on import). Never exported: the adblock engine's compiled rule /
    // regex cache (rebuilt on demand from the filter lists — caching it
    // in a backup would only bloat and go stale), session/tab state, and
    // any credential material (none is stored in this DB). Two settings
    // get dedicated fields — `desktop_sites` -> `desktop_domains` and
    // `site_permissions` — plus an `adblock` object mirroring the five
    // adblock toggles; all round-trip back into their settings keys.
    // ------------------------------------------------------------------

    /// Serialize the whole user profile (history, bookmarks, settings,
    /// whitelist, desktop-mode hosts, site permissions, adblock toggles)
    /// as a v2 backup JSON document.
    pub fn export_json(&self) -> String {
        let conn = self.conn.lock().unwrap_or_else(|e| e.into_inner());
        let mut obj = serde_json::Map::new();
        obj.insert("format".to_string(), serde_json::Value::String(BACKUP_FORMAT.to_string()));
        obj.insert("version".to_string(), serde_json::json!(BACKUP_VERSION));
        obj.insert("created_at".to_string(), serde_json::json!(now_ms()));
        obj.insert(
            "app_version".to_string(),
            serde_json::Value::String(BACKUP_APP_VERSION.to_string()),
        );

        let mut hist = Vec::new();
        if let Ok(mut stmt) = conn.prepare(
            "SELECT id, url, title, visit_time FROM history ORDER BY visit_time DESC",
        ) {
            if let Ok(rows) = stmt.query_map(params![], |row| {
                Ok(serde_json::json!({
                    "id": row.get::<_, i64>(0)?,
                    "url": row.get::<_, String>(1)?,
                    "title": row.get::<_, String>(2)?,
                    "visit_time": row.get::<_, i64>(3)?,
                }))
            }) {
                for r in rows.filter_map(|r| r.ok()) {
                    hist.push(r);
                }
            }
        }
        obj.insert("history".to_string(), serde_json::Value::Array(hist));

        let mut bm = Vec::new();
        if let Ok(mut stmt) = conn.prepare(
            "SELECT url, title, created_time, folder FROM bookmarks ORDER BY created_time DESC",
        ) {
            if let Ok(rows) = stmt.query_map(params![], |row| {
                Ok(serde_json::json!({
                    "url": row.get::<_, String>(0)?,
                    "title": row.get::<_, String>(1)?,
                    "created_time": row.get::<_, i64>(2)?,
                    "folder": row.get::<_, String>(3)?,
                }))
            }) {
                for r in rows.filter_map(|r| r.ok()) {
                    bm.push(r);
                }
            }
        }
        obj.insert("bookmarks".to_string(), serde_json::Value::Array(bm));

        let mut settings = serde_json::Map::new();
        if let Ok(mut stmt) = conn.prepare("SELECT key, value FROM settings") {
            if let Ok(rows) = stmt.query_map(params![], |row| {
                Ok((row.get::<_, String>(0)?, row.get::<_, String>(1)?))
            }) {
                for r in rows.filter_map(|r| r.ok()) {
                    if !setting_is_internal(&r.0) {
                        settings.insert(r.0, serde_json::Value::String(r.1));
                    }
                }
            }
        }
        // `desktop_sites` (comma-joined hosts) becomes an array field.
        let desktop_domains: Vec<serde_json::Value> = settings
            .remove("desktop_sites")
            .and_then(|v| v.as_str().map(str::to_string))
            .map(|joined| {
                joined
                    .split(',')
                    .filter(|h| !h.trim().is_empty())
                    .map(|h| serde_json::Value::String(h.trim().to_string()))
                    .collect()
            })
            .unwrap_or_default();
        obj.insert("desktop_domains".to_string(), serde_json::Value::Array(desktop_domains));
        // Site permissions keep their Kotlin-owned serialized string form.
        let site_permissions = settings
            .remove("site_permissions")
            .and_then(|v| v.as_str().map(str::to_string))
            .unwrap_or_default();
        obj.insert("site_permissions".to_string(), serde_json::Value::String(site_permissions));
        // Adblock toggles move into a dedicated object (`enabled` is the
        // exported name of the `adblock_enabled` setting).
        let mut adblock = serde_json::Map::new();
        for (key, exported_name) in [
            ("adblock_enabled", "enabled"),
            ("filter_preset", "filter_preset"),
            ("cosmetic_enabled", "cosmetic_enabled"),
            ("trackers_enabled", "trackers_enabled"),
            ("popups_enabled", "popups_enabled"),
        ] {
            if let Some(v) = settings.remove(key) {
                adblock.insert(exported_name.to_string(), v);
            }
        }
        obj.insert("adblock".to_string(), serde_json::Value::Object(adblock));
        obj.insert("settings".to_string(), serde_json::Value::Object(settings));

        let mut wl = Vec::new();
        if let Ok(mut stmt) = conn.prepare("SELECT domain FROM adblock_whitelist ORDER BY domain") {
            if let Ok(rows) = stmt.query_map(params![], |row| row.get::<_, String>(0)) {
                for r in rows.filter_map(|r| r.ok()) {
                    wl.push(serde_json::Value::String(r));
                }
            }
        }
        obj.insert("whitelist".to_string(), serde_json::Value::Array(wl));

        serde_json::Value::Object(obj).to_string()
    }

    /// Step 1 of a restore: parse + validate a backup document WITHOUT
    /// writing anything. Returns the counts the UI shows in the confirm
    /// dialog. `newer_version` is set (instead of an error) when the file
    /// declares a format version this build cannot apply, so the UI can
    /// explain that before the user commits. Errors: `TooLarge`,
    /// `NotAnAeronBackup`, `Corrupt`, `Empty`.
    pub fn preview_backup(&self, json: String) -> Result<BackupPreview, BackupError> {
        let parsed = parse_backup(&json)?;
        let newer_version = parsed.version > BACKUP_VERSION;
        let preview = BackupPreview {
            bookmarks: parsed.bookmarks.len() as i64,
            history: parsed.history.len() as i64,
            settings: parsed.settings.len() as i64,
            whitelist: parsed.whitelist.len() as i64,
            skipped: parsed.skipped,
            newer_version,
            version: parsed.version.clamp(0, i64::from(i32::MAX)) as i32,
            app_version: parsed.app_version.clone(),
            created_at: parsed.created_at,
        };
        if newer_version {
            return Ok(preview);
        }
        if preview.bookmarks + preview.history + preview.settings + preview.whitelist == 0 {
            return Err(BackupError::Empty);
        }
        Ok(preview)
    }

    /// Step 2 of a restore: the only path that writes. Re-parses and
    /// re-validates (never trusts a stale preview).
    ///
    /// * `Merge` (default): nothing is deleted. Bookmarks dedupe by URL —
    ///   the row with the strictly newer `created_time` wins (ties keep
    ///   the stored row). History dedupes by `(url, visit_time)`
    ///   (`INSERT ... WHERE NOT EXISTS`), so importing the same file
    ///   twice never duplicates visits. Settings upsert per key;
    ///   whitelist unions.
    /// * `Replace`: the four tables are cleared and refilled inside ONE
    ///   transaction; any failed statement rolls the whole restore back,
    ///   leaving the DB untouched. Before the transaction a `VACUUM INTO`
    ///   snapshot of the current DB is written to `aeron.db.bak` (the same
    ///   file the crash-recovery path uses).
    ///
    /// Every `execute` result is checked; errors abort with `Internal` after
    /// rollback. No `let _ =` error swallowing on the write path.
    pub fn apply_backup(&self, json: String, mode: BackupMode) -> Result<ApplyReport, BackupError> {
        let parsed = parse_backup(&json)?;
        if parsed.version > BACKUP_VERSION {
            return Err(BackupError::NewerVersionUnsupported);
        }
        if parsed.bookmarks.is_empty()
            && parsed.history.is_empty()
            && parsed.settings.is_empty()
            && parsed.whitelist.is_empty()
        {
            return Err(BackupError::Empty);
        }
        if mode == BackupMode::Replace {
            self.snapshot_db_before_replace()?;
        }
        let mut report = ApplyReport::default();
        {
            let mut conn = self.conn.lock().unwrap_or_else(|e| e.into_inner());
            let tx = conn.transaction().map_err(|_| BackupError::Internal)?;
            if mode == BackupMode::Replace {
                for table in ["history", "bookmarks", "settings", "adblock_whitelist"] {
                    tx.execute(&format!("DELETE FROM {table}"), params![])
                        .map_err(|_| BackupError::Internal)?;
                }
                // Keep the one-time DataStore migration from ever
                // overwriting a restored profile on a later launch.
                tx.execute(
                    "INSERT INTO settings (key, value) VALUES ('migrated_v1', '1')",
                    params![],
                )
                .map_err(|_| BackupError::Internal)?;
            }
            for h in &parsed.history {
                let n = tx
                    .execute(
                        "INSERT INTO history (url, title, visit_time) \
                         SELECT ?1, ?2, ?3 \
                         WHERE NOT EXISTS (SELECT 1 FROM history WHERE url = ?1 AND visit_time = ?3)",
                        params![h.url, h.title, h.visit_time],
                    )
                    .map_err(|_| BackupError::Internal)?;
                if n > 0 {
                    report.history_imported += 1;
                } else {
                    report.history_skipped += 1;
                }
            }
            for b in &parsed.bookmarks {
                match mode {
                    BackupMode::Replace => {
                        tx.execute(
                            "INSERT INTO bookmarks (url, title, created_time, folder) VALUES (?1, ?2, ?3, ?4)",
                            params![b.url, b.title, b.created_time, b.folder],
                        )
                        .map_err(|_| BackupError::Internal)?;
                        report.bookmarks_imported += 1;
                    }
                    BackupMode::Merge => {
                        let existing: Option<i64> = tx
                            .query_row(
                                "SELECT created_time FROM bookmarks WHERE url = ?1",
                                params![b.url],
                                |r| r.get::<_, i64>(0),
                            )
                            .ok();
                        match existing {
                            None => {
                                tx.execute(
                                    "INSERT INTO bookmarks (url, title, created_time, folder) VALUES (?1, ?2, ?3, ?4)",
                                    params![b.url, b.title, b.created_time, b.folder],
                                )
                                .map_err(|_| BackupError::Internal)?;
                                report.bookmarks_imported += 1;
                            }
                            Some(ct) if b.created_time > ct => {
                                tx.execute(
                                    "UPDATE bookmarks SET title = ?2, created_time = ?3, folder = ?4 WHERE url = ?1",
                                    params![b.url, b.title, b.created_time, b.folder],
                                )
                                .map_err(|_| BackupError::Internal)?;
                                report.bookmarks_imported += 1;
                            }
                            Some(_) => report.bookmarks_skipped += 1,
                        }
                    }
                }
            }
            for (key, value) in &parsed.settings {
                tx.execute(
                    "INSERT INTO settings (key, value) VALUES (?1, ?2) \
                     ON CONFLICT(key) DO UPDATE SET value = ?2",
                    params![key, value],
                )
                .map_err(|_| BackupError::Internal)?;
                report.settings_written += 1;
            }
            for domain in &parsed.whitelist {
                let n = tx
                    .execute(
                        "INSERT OR IGNORE INTO adblock_whitelist (domain) VALUES (?1)",
                        params![domain],
                    )
                    .map_err(|_| BackupError::Internal)?;
                report.whitelist_added += n as i64;
            }
            tx.commit().map_err(|_| BackupError::Internal)?;
        }
        self.bump_suggestion_index();
        Ok(report)
    }

    /// Snapshot the live DB to `aeron.db.bak` (via `VACUUM INTO`, so the
    /// copy is transactionally consistent) before a Replace restore
    /// rewrites the tables. Failure aborts the restore.
    fn snapshot_db_before_replace(&self) -> Result<(), BackupError> {
        let target = format!("{}.bak", self.db_path);
        let _ = fs::remove_file(&target);
        let literal = target.replace('\'', "''");
        let conn = self.conn.lock().unwrap_or_else(|e| e.into_inner());
        conn.execute(&format!("VACUUM INTO '{literal}'"), params![])
            .map_err(|_| BackupError::Internal)?;
        Ok(())
    }
    /// One-time migration of the v0.5.3 Jetpack DataStore settings
    /// (`aeron_settings.preferences_pb`) into the Rust `settings` table and the
    /// adblock whitelist.
    ///
    /// * Idempotent: guarded by the `migrated_v1` flag (set on success *or* when
    ///   there is nothing to migrate) and by INSERT OR REPLACE / INSERT OR IGNORE
    ///   semantics, so running it twice can never duplicate rows or lose data.
    /// * Never panics: a missing or corrupt old file falls back to defaults and
    ///   still records the migration flag, so a bad file can't loop or crash.
    ///
    /// `old_pb_path` is the filesystem path to the old
    /// `aeron_settings.preferences_pb`.
    pub fn migrate_settings_from_v0_5_3(&self, old_pb_path: String) {
        // Already migrated on a previous run.
        if self.get_setting("migrated_v1".to_string()) == Some("1".to_string()) {
            return;
        }

        let map = match fs::read(&old_pb_path) {
            Ok(bytes) => decode_datastore_prefs(&bytes),
            Err(_) => {
                // No old settings file: nothing to import. Record migration done.
                self.set_setting("migrated_v1".to_string(), "1".to_string());
                return;
            }
        };

        // Map the exact v0.5.3 SettingsDataStore keys into Rust storage.
        if let Some(PrefValue::Bool(b)) = map.get("adblock_enabled") {
            self.set_setting("adblock_enabled".to_string(), b.to_string());
        }
        if let Some(PrefValue::Str(s)) = map.get("theme_mode") {
            self.set_setting("theme_mode".to_string(), s.clone());
        }
        if let Some(PrefValue::Str(s)) = map.get("search_engine") {
            self.set_setting("search_engine".to_string(), s.clone());
        }
        if let Some(PrefValue::Bool(b)) = map.get("javascript_enabled") {
            self.set_setting("javascript_enabled".to_string(), b.to_string());
        }
        if let Some(PrefValue::Str(s)) = map.get("filter_list_url") {
            self.set_setting("filter_list_url".to_string(), s.clone());
        }
        if let Some(PrefValue::Set(domains)) = map.get("whitelist") {
            for d in domains {
                self.add_to_whitelist(d.clone());
            }
        }

        self.set_setting("migrated_v1".to_string(), "1".to_string());
    }
}

// ----------------------------------------------------------------------
// Backup parsing + Netscape bookmark parsing helpers (v0.7.4). All pure
// functions over strings: no DB access, no panics on hostile input.
// ----------------------------------------------------------------------

const BACKUP_FORMAT: &str = "aeron-backup";
const BACKUP_VERSION: i64 = 2;
/// Version string stamped into new backups. Bump together with
/// `versionName` in `app/build.gradle.kts` at each release.
const BACKUP_APP_VERSION: &str = "0.7.4";
/// Hard size ceiling for a restore file (checked before parsing).
const BACKUP_MAX_BYTES: usize = 50 * 1024 * 1024;
const BACKUP_MAX_HISTORY: usize = 200_000;
const BACKUP_MAX_SETTINGS: usize = 1_000;
const BACKUP_MAX_URL_CHARS: usize = 8_192;
const BACKUP_MAX_TITLE_CHARS: usize = 1_024;
const BACKUP_MAX_FOLDER_CHARS: usize = 256;

/// Internal bookkeeping keys that must never be exported or restored.
fn setting_is_internal(key: &str) -> bool {
    matches!(key, "migrated_v1" | "pip_enabled")
}

/// Truncate to at most `max` chars (never splits a UTF-8 scalar).
fn clamp_chars(s: &str, max: usize) -> String {
    if s.chars().count() <= max {
        s.to_string()
    } else {
        s.chars().take(max).collect()
    }
}

/// Full acceptability check for a URL coming from a backup/bookmark file:
/// non-empty, sane length, and not a script/inline-data scheme.
fn backup_url_acceptable(url: &str) -> bool {
    !url.is_empty()
        && url.chars().count() <= BACKUP_MAX_URL_CHARS
        && !url_is_dangerous(url)
}

/// URLs that must never come back from a backup/bookmark file: script or
/// inline-data schemes have no place in history/bookmarks.
fn url_is_dangerous(url: &str) -> bool {
    let t = url.trim().to_ascii_lowercase();
    t.starts_with("javascript:") || t.starts_with("data:") || t.starts_with("vbscript:")
}

struct ParsedHistoryItem {
    url: String,
    title: String,
    visit_time: i64,
}

struct ParsedBookmarkItem {
    url: String,
    title: String,
    created_time: i64,
    folder: String,
}

/// A validated backup document, ready to apply. All entries have already
/// passed type checks, dangerous-URL filtering and clamping; `skipped`
/// counts entries that were dropped during validation.
struct ParsedBackup {
    version: i64,
    app_version: String,
    created_at: i64,
    history: Vec<ParsedHistoryItem>,
    bookmarks: Vec<ParsedBookmarkItem>,
    settings: Vec<(String, String)>,
    whitelist: Vec<String>,
    skipped: i64,
}

fn backup_section_array<'a>(
    obj: &'a serde_json::Map<String, serde_json::Value>,
    key: &str,
) -> Result<Option<&'a Vec<serde_json::Value>>, BackupError> {
    match obj.get(key) {
        None => Ok(None),
        Some(v) => v.as_array().map(Some).ok_or(BackupError::Corrupt),
    }
}

/// Parse + validate a backup document (v1 legacy or v2). This is the one
/// place that decides what a hostile file can do: structural mistakes are
/// `Corrupt`, an unrecognized document is `NotAnAeronBackup`, a newer
/// format version parses to metadata only (callers reject/flag it).
fn parse_backup(json: &str) -> Result<ParsedBackup, BackupError> {
    if json.len() > BACKUP_MAX_BYTES {
        return Err(BackupError::TooLarge);
    }
    let value: serde_json::Value = serde_json::from_str(json).map_err(|_| BackupError::Corrupt)?;
    let obj = value.as_object().ok_or(BackupError::NotAnAeronBackup)?;

    let version: i64 = match obj.get("format") {
        Some(f) => {
            if f.as_str() != Some(BACKUP_FORMAT) {
                return Err(BackupError::NotAnAeronBackup);
            }
            let v = obj
                .get("version")
                .and_then(|v| v.as_i64())
                .ok_or(BackupError::Corrupt)?;
            if v < 1 {
                return Err(BackupError::Corrupt);
            }
            v
        }
        None => {
            // Legacy v1 (<=0.7.3): no format/version keys. Accept only when
            // at least one known section is present — `{}`, random app JSON
            // and foreign files stop here instead of wiping the profile.
            let has_section = ["history", "bookmarks", "settings", "whitelist"]
                .iter()
                .any(|k| obj.contains_key(*k));
            if !has_section {
                return Err(BackupError::NotAnAeronBackup);
            }
            1
        }
    };

    let app_version = obj
        .get("app_version")
        .and_then(|v| v.as_str())
        .unwrap_or("")
        .to_string();
    let created_at = obj.get("created_at").and_then(|v| v.as_i64()).unwrap_or(0);
    let mut parsed = ParsedBackup {
        version,
        app_version,
        created_at,
        history: Vec::new(),
        bookmarks: Vec::new(),
        settings: Vec::new(),
        whitelist: Vec::new(),
        skipped: 0,
    };
    if version > BACKUP_VERSION {
        // Metadata only: preview flags it, apply rejects it. Section
        // shapes of a future format are not ours to guess at.
        return Ok(parsed);
    }

    if let Some(arr) = backup_section_array(obj, "history")? {
        for (idx, item) in arr.iter().enumerate() {
            if idx >= BACKUP_MAX_HISTORY {
                parsed.skipped += 1;
                continue;
            }
            let Some(m) = item.as_object() else {
                parsed.skipped += 1;
                continue;
            };
            let Some(url_raw) = m.get("url").and_then(|v| v.as_str()) else {
                parsed.skipped += 1;
                continue;
            };
            let url = url_raw.trim();
            if !backup_url_acceptable(url) {
                parsed.skipped += 1;
                continue;
            }
            let title = match m.get("title") {
                None => String::new(),
                Some(v) => match v.as_str() {
                    Some(s) => clamp_chars(s, BACKUP_MAX_TITLE_CHARS),
                    None => {
                        parsed.skipped += 1;
                        continue;
                    }
                },
            };
            let visit_time = match m.get("visit_time") {
                None => 0,
                Some(v) => match v.as_i64() {
                    Some(n) => n,
                    None => {
                        parsed.skipped += 1;
                        continue;
                    }
                },
            };
            parsed.history.push(ParsedHistoryItem {
                url: url.to_string(),
                title,
                visit_time,
            });
        }
    }

    if let Some(arr) = backup_section_array(obj, "bookmarks")? {
        // Dedupe by URL keeping the newest created_time (ties: first wins).
        let mut by_url: HashMap<String, ParsedBookmarkItem> = HashMap::new();
        for item in arr {
            let Some(m) = item.as_object() else {
                parsed.skipped += 1;
                continue;
            };
            let Some(url_raw) = m.get("url").and_then(|v| v.as_str()) else {
                parsed.skipped += 1;
                continue;
            };
            let url = url_raw.trim();
            if !backup_url_acceptable(url) {
                parsed.skipped += 1;
                continue;
            }
            let title = match m.get("title") {
                None => url.to_string(),
                Some(v) => match v.as_str() {
                    Some(s) => {
                        let t = clamp_chars(s.trim(), BACKUP_MAX_TITLE_CHARS);
                        if t.is_empty() { url.to_string() } else { t }
                    }
                    None => {
                        parsed.skipped += 1;
                        continue;
                    }
                },
            };
            let created_time = match m.get("created_time") {
                None => 0,
                Some(v) => match v.as_i64() {
                    Some(n) => n,
                    None => {
                        parsed.skipped += 1;
                        continue;
                    }
                },
            };
            let folder = m
                .get("folder")
                .and_then(|v| v.as_str())
                .map(|s| clamp_chars(s.trim(), BACKUP_MAX_FOLDER_CHARS))
                .unwrap_or_default();
            let item = ParsedBookmarkItem {
                url: url.to_string(),
                title,
                created_time,
                folder,
            };
            let keep_existing = matches!(
                by_url.get(&item.url),
                Some(existing) if existing.created_time >= item.created_time
            );
            if !keep_existing {
                by_url.insert(item.url.clone(), item);
            }
        }
        parsed.bookmarks = by_url.into_values().collect();
    }

    if let Some(sv) = obj.get("settings") {
        let sobj = sv.as_object().ok_or(BackupError::Corrupt)?;
        for (k, v) in sobj {
            if parsed.settings.len() >= BACKUP_MAX_SETTINGS || setting_is_internal(k) {
                parsed.skipped += 1;
                continue;
            }
            let val = match v {
                serde_json::Value::String(s) => s.clone(),
                serde_json::Value::Bool(b) => b.to_string(),
                serde_json::Value::Number(n) => n.to_string(),
                _ => {
                    parsed.skipped += 1;
                    continue;
                }
            };
            parsed.settings.push((k.clone(), val));
        }
    }

    // Dedicated v2 fields fold back into their settings keys (appended
    // last, so they win over any same-named settings entry).
    if let Some(arr) = backup_section_array(obj, "desktop_domains")? {
        let mut hosts: Vec<String> = Vec::new();
        for item in arr {
            match item.as_str() {
                Some(s) if !s.trim().is_empty() => hosts.push(s.trim().to_string()),
                _ => parsed.skipped += 1,
            }
        }
        if !hosts.is_empty() {
            parsed.settings.push(("desktop_sites".to_string(), hosts.join(",")));
        }
    }
    if let Some(v) = obj.get("site_permissions") {
        match v.as_str() {
            Some(s) => parsed.settings.push(("site_permissions".to_string(), s.to_string())),
            None => parsed.skipped += 1,
        }
    }
    if let Some(av) = obj.get("adblock") {
        let aobj = av.as_object().ok_or(BackupError::Corrupt)?;
        for (k, v) in aobj {
            let setting_key = match k.as_str() {
                "enabled" => "adblock_enabled",
                "filter_preset" | "cosmetic_enabled" | "trackers_enabled" | "popups_enabled" => {
                    k.as_str()
                }
                _ => continue, // unknown keys: forward compatibility
            };
            let val = match v {
                serde_json::Value::String(s) => s.clone(),
                serde_json::Value::Bool(b) => b.to_string(),
                serde_json::Value::Number(n) => n.to_string(),
                _ => {
                    parsed.skipped += 1;
                    continue;
                }
            };
            parsed.settings.push((setting_key.to_string(), val));
        }
    }

    if let Some(arr) = backup_section_array(obj, "whitelist")? {
        let mut seen: HashSet<String> = HashSet::new();
        for item in arr {
            match item.as_str() {
                Some(s) => {
                    let d = s.trim().to_ascii_lowercase();
                    if !d.is_empty() && seen.insert(d.clone()) {
                        parsed.whitelist.push(d);
                    }
                }
                None => parsed.skipped += 1,
            }
        }
    }

    Ok(parsed)
}

/// One raw `<A>` entry from a Netscape bookmark file.
struct RawBookmark {
    url: String,
    title: String,
    /// `ADD_DATE` converted to epoch milliseconds (0 when absent/invalid).
    add_date_ms: i64,
    folder: String,
}

/// Decode the HTML entities Chrome/Firefox actually emit: the five named
/// ones plus decimal/hex numeric references. Unknown entities pass through
/// verbatim. Never panics on malformed input.
fn decode_html_entities(s: &str) -> String {
    if !s.contains('&') {
        return s.to_string();
    }
    let mut out = String::with_capacity(s.len());
    let mut rest = s;
    loop {
        let Some(pos) = rest.find('&') else {
            out.push_str(rest);
            break;
        };
        out.push_str(&rest[..pos]);
        let after = &rest[pos + 1..];
        let decoded: Option<(String, usize)> = after.find(';').and_then(|semi| {
            if semi == 0 || semi > 10 {
                return None;
            }
            let ent = &after[..semi];
            let text: Option<String> = match ent {
                "amp" => Some("&".to_string()),
                "lt" => Some("<".to_string()),
                "gt" => Some(">".to_string()),
                "quot" => Some("\"".to_string()),
                "apos" => Some("'".to_string()),
                _ => {
                    if let Some(num) = ent.strip_prefix("#x").or_else(|| ent.strip_prefix("#X")) {
                        u32::from_str_radix(num, 16)
                            .ok()
                            .and_then(char::from_u32)
                            .map(|c| c.to_string())
                    } else if let Some(num) = ent.strip_prefix('#') {
                        num.parse::<u32>().ok().and_then(char::from_u32).map(|c| c.to_string())
                    } else {
                        None
                    }
                }
            };
            text.map(|t| (t, semi + 1))
        });
        match decoded {
            Some((text, consumed)) => {
                out.push_str(&text);
                rest = &after[consumed..];
            }
            None => {
                out.push_str(&rest[pos..]);
                break;
            }
        }
    }
    out
}

/// Read one attribute (`HREF="..."`, `ADD_DATE='...'`, `HREF=bare`) from a
/// tag's attribute text. Matching is ASCII case-insensitive; a value may be
/// double-quoted, single-quoted or unquoted.
fn attr_value(attrs: &str, name: &str) -> Option<String> {
    let upper = attrs.to_ascii_uppercase();
    let needle = format!("{name}=");
    let mut from = 0;
    while let Some(rel) = upper[from..].find(&needle) {
        let at = from + rel;
        // Attribute boundary: start of text or whitespace before the name
        // (so `XHREF=` never matches `HREF=`).
        let boundary_ok = at == 0
            || matches!(attrs.as_bytes().get(at - 1), Some(b) if b.is_ascii_whitespace());
        if boundary_ok {
            let mut i = at + needle.len();
            let bytes = attrs.as_bytes();
            while i < bytes.len() && bytes[i].is_ascii_whitespace() {
                i += 1;
            }
            if i >= bytes.len() {
                return None;
            }
            return match bytes[i] {
                b'"' | b'\'' => {
                    let quote = bytes[i];
                    let start = i + 1;
                    let mut j = start;
                    while j < bytes.len() && bytes[j] != quote {
                        j += 1;
                    }
                    Some(attrs[start..j].to_string())
                }
                _ => {
                    let start = i;
                    while i < bytes.len() && !bytes[i].is_ascii_whitespace() && bytes[i] != b'>' {
                        i += 1;
                    }
                    Some(attrs[start..i].to_string())
                }
            };
        }
        from = at + needle.len();
    }
    None
}

/// Parse a Netscape bookmark file into raw entries, tracking `<H3>` folder
/// groups. Chrome nesting (`<H3>` followed by a nested `<DL>`) maps to a
/// `"Parent / Child"` folder path. Malformed markup degrades gracefully:
/// unparseable tags are skipped, never a panic, and the scan is linear so
/// files with tens of thousands of entries stay fast.
fn parse_netscape_bookmarks(html: &str) -> Vec<RawBookmark> {
    let mut out: Vec<RawBookmark> = Vec::new();
    // (DL depth at which this folder's children live, folder name)
    let mut folder_stack: Vec<(usize, String)> = Vec::new();
    let mut dl_depth: usize = 0;
    let len = html.len();
    let mut i = 0usize;
    while i < len {
        let Some(rel) = html[i..].find('<') else { break };
        let lt = i + rel;
        let Some(gt_rel) = html[lt..].find('>') else { break };
        let gt = lt + gt_rel;
        let tag = html[lt + 1..gt].trim();
        let text_start = gt + 1;
        let text_end = html[text_start..].find('<').map(|p| text_start + p).unwrap_or(len);
        let text = &html[text_start..text_end];
        i = text_end;
        if let Some(close) = tag.strip_prefix('/') {
            if close.trim().eq_ignore_ascii_case("dl") {
                dl_depth = dl_depth.saturating_sub(1);
                while folder_stack.last().is_some_and(|(d, _)| *d > dl_depth) {
                    folder_stack.pop();
                }
            }
            continue;
        }
        let name_end = tag.find(|c: char| !c.is_ascii_alphanumeric()).unwrap_or(tag.len());
        let name = &tag[..name_end];
        if name.eq_ignore_ascii_case("dl") {
            dl_depth += 1;
        } else if name.eq_ignore_ascii_case("h3") {
            let folder_name = decode_html_entities(text).trim().to_string();
            if !folder_name.is_empty() {
                folder_stack.push((dl_depth + 1, folder_name));
            }
        } else if name.eq_ignore_ascii_case("a") {
            let attrs = &tag[name_end..];
            if let Some(href) = attr_value(attrs, "HREF") {
                let add_date_ms = attr_value(attrs, "ADD_DATE")
                    .and_then(|v| v.trim().parse::<i64>().ok())
                    .map(|secs| secs.saturating_mul(1000))
                    .unwrap_or(0);
                let folder = folder_stack
                    .iter()
                    .map(|(_, n)| n.as_str())
                    .collect::<Vec<_>>()
                    .join(" / ");
                out.push(RawBookmark {
                    url: decode_html_entities(&href),
                    title: decode_html_entities(text).trim().to_string(),
                    add_date_ms,
                    folder,
                });
            }
        }
    }
    out
}
