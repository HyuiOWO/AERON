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

use std::collections::HashMap;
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

pub struct Storage {
    conn: Arc<Mutex<Connection>>,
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

fn now_ms() -> i64 {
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

/// Return the byte-offset of the earliest occurrence of any needle in `haystack`
/// at or after `from`, or `None` if none match.
fn find_any(haystack: &str, from: usize, needles: &[&str]) -> Option<usize> {
    let mut best: Option<usize> = None;
    for n in needles {
        if let Some(p) = haystack[from..].find(n) {
            let abs = from + p;
            if best.is_none_or(|b| abs < b) {
                best = Some(abs);
            }
        }
    }
    best
}

/// Extract every `HREF` attribute value from `<A ...>` anchors in `html`.
/// Tag and attribute case is ignored for the markers (`<a` / `<A`, `href=` /
/// `HREF=`); the extracted URL is trimmed of surrounding whitespace. Other markup
/// is skipped, so arbitrary HTML can be passed safely.
fn extract_href_urls(html: &str) -> Vec<String> {
    let mut out: Vec<String> = Vec::new();
    let mut search_from = 0;
    while let Some(open) = find_any(html, search_from, &["<a ", "<A "]) {
        let after = open + 2; // past "<a"
        let Some(href_idx) = find_any(html, after, &["href=", "HREF="]) else {
            search_from = after;
            continue;
        };
        let eq = href_idx + 5; // length of "href="
        let bytes = html.as_bytes();
        let ch = bytes.get(eq).copied().unwrap_or(b' ');
        let (quote, start) = if ch == b'"' || ch == b'\'' {
            (ch as char, eq + 1)
        } else {
            (' ', eq)
        };
        let rest = &html[start..];
        let end = if quote == ' ' {
            rest.find(|c: char| c.is_whitespace())
                .unwrap_or(rest.len())
        } else {
            rest.find(quote).unwrap_or(rest.len())
        };
        let url = rest[..end].trim().to_string();
        if !url.is_empty() {
            out.push(url);
        }
        search_from = start + end;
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
                created_time INTEGER NOT NULL
            );
            CREATE TABLE IF NOT EXISTS settings (
                key TEXT PRIMARY KEY,
                value TEXT
            );
            CREATE TABLE IF NOT EXISTS adblock_whitelist (
                domain TEXT PRIMARY KEY
            );",
        );
        // v0.7.3 migration: PiP was removed; drop its legacy setting so a
        // pre-0.7.3 install upgrades cleanly (idempotent on every open).
        let _ = conn.execute("DELETE FROM settings WHERE key = 'pip_enabled'", params![]);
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
            "INSERT OR REPLACE INTO bookmarks (url, title, created_time) VALUES (?1, ?2, ?3)",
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
            "SELECT url, title, created_time FROM bookmarks ORDER BY created_time DESC",
        ) {
            Ok(mut stmt) => stmt
                .query_map(params![], |row| {
                    Ok(BookmarkRow {
                        url: row.get(0)?,
                        title: row.get(1)?,
                        created_time: row.get(2)?,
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

    /// Export the saved bookmarks in the Netscape Bookmark File format used by
    /// browser import/export. Each bookmark becomes an `<A HREF="...">` entry
    /// with its title HTML-escaped; an empty document is returned when there are
    /// no bookmarks (so the importer on the other side still parses cleanly).
    pub fn export_bookmarks_html(&self) -> String {
        let rows = self.query_bookmarks("");
        if rows.is_empty() {
            return "<!DOCTYPE NETSCAPE-Bookmark-file-1>\n<DL><p></DL><p>\n".to_string();
        }
        let mut out = String::from("<!DOCTYPE NETSCAPE-Bookmark-file-1>\n<DL><p>\n");
        for row in rows {
            out.push_str(&format!(
                "    <DT><A HREF=\"{}\">{}</A>\n",
                html_escape(&row.url),
                html_escape(&row.title)
            ));
        }
        out.push_str("</DL><p>\n");
        out
    }

    /// Import Netscape-format bookmark HTML. Only `<A HREF="...">` anchors are
    /// read; every other tag is skipped. Each unique URL is upserted (replacing
    /// the stored title if the URL already exists). Returns the number of
    /// bookmarks imported.
    pub fn import_bookmarks_html(&self, html: String) -> i64 {
        let mut count = 0i64;
        for url in extract_href_urls(&html) {
            if url.is_empty() {
                continue;
            }
            self.add_bookmark(url.clone(), url.clone());
            count += 1;
        }
        count
    }

    pub fn export_json(&self) -> String {
        let conn = self.conn.lock().unwrap_or_else(|e| e.into_inner());
        let mut obj = serde_json::Map::new();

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
        if let Ok(mut stmt) =
            conn.prepare("SELECT url, title, created_time FROM bookmarks ORDER BY created_time DESC")
        {
            if let Ok(rows) = stmt.query_map(params![], |row| {
                Ok(serde_json::json!({
                    "url": row.get::<_, String>(0)?,
                    "title": row.get::<_, String>(1)?,
                    "created_time": row.get::<_, i64>(2)?,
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
                    settings.insert(r.0, serde_json::Value::String(r.1));
                }
            }
        }
        obj.insert("settings".to_string(), serde_json::Value::Object(settings));

        let mut wl = Vec::new();
        if let Ok(mut stmt) = conn.prepare("SELECT domain FROM adblock_whitelist") {
            if let Ok(rows) = stmt.query_map(params![], |row| row.get::<_, String>(0)) {
                for r in rows.filter_map(|r| r.ok()) {
                    wl.push(serde_json::Value::String(r));
                }
            }
        }
        obj.insert("whitelist".to_string(), serde_json::Value::Array(wl));

        serde_json::Value::Object(obj).to_string()
    }

    pub fn import_json(&self, json: String) -> bool {
        let parsed: serde_json::Value = match serde_json::from_str(&json) {
            Ok(v) => v,
            Err(_) => return false,
        };
        let mut conn = self.conn.lock().unwrap_or_else(|e| e.into_inner());
        let tx = match conn.transaction() {
            Ok(t) => t,
            Err(_) => return false,
        };
        let _ = tx.execute("DELETE FROM history", params![]);
        let _ = tx.execute("DELETE FROM bookmarks", params![]);
        let _ = tx.execute("DELETE FROM settings", params![]);
        let _ = tx.execute("DELETE FROM adblock_whitelist", params![]);

        if let Some(arr) = parsed.get("history").and_then(|v| v.as_array()) {
            for item in arr {
                let url = item.get("url").and_then(|v| v.as_str()).unwrap_or("");
                let title = item.get("title").and_then(|v| v.as_str()).unwrap_or("");
                let vt = item.get("visit_time").and_then(|v| v.as_i64()).unwrap_or(0);
                let id = item.get("id").and_then(|v| v.as_i64()).unwrap_or(0);
                let _ = tx.execute(
                    "INSERT OR REPLACE INTO history (id, url, title, visit_time) VALUES (?1,?2,?3,?4)",
                    params![id, url, title, vt],
                );
            }
        }
        if let Some(arr) = parsed.get("bookmarks").and_then(|v| v.as_array()) {
            for item in arr {
                let url = item.get("url").and_then(|v| v.as_str()).unwrap_or("");
                let title = item.get("title").and_then(|v| v.as_str()).unwrap_or("");
                let ct = item.get("created_time").and_then(|v| v.as_i64()).unwrap_or(0);
                let _ = tx.execute(
                    "INSERT OR REPLACE INTO bookmarks (url, title, created_time) VALUES (?1,?2,?3)",
                    params![url, title, ct],
                );
            }
        }
        if let Some(obj) = parsed.get("settings").and_then(|v| v.as_object()) {
            for (k, v) in obj {
                let val = match v {
                    serde_json::Value::String(s) => s.clone(),
                    other => other.to_string(),
                };
                let _ = tx.execute(
                    "INSERT OR REPLACE INTO settings (key, value) VALUES (?1, ?2)",
                    params![k, val],
                );
            }
        }
        if let Some(arr) = parsed.get("whitelist").and_then(|v| v.as_array()) {
            for item in arr {
                if let Some(d) = item.as_str() {
                    let _ = tx.execute(
                        "INSERT OR IGNORE INTO adblock_whitelist (domain) VALUES (?1)",
                        params![d],
                    );
                }
            }
        }
        let ok = tx.commit().is_ok();
        self.bump_suggestion_index();
        ok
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
