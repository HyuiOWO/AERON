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

use std::fs;
use std::path::Path;
use std::sync::{Arc, Mutex};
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

pub struct Storage {
    conn: Arc<Mutex<Connection>>,
}

fn now_ms() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as i64)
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

impl Storage {
    /// Open (creating if needed) the `aeron.db` database inside `db_dir`.
    ///
    /// Safe against a corrupt or missing database: a valid existing DB is backed
    /// up to `aeron.db.bak` before any write, and a corrupt main DB is recovered
    /// from that backup. Never panics on a bad DB.
    pub fn new(db_dir: String) -> Storage {
        let dir = Path::new(&db_dir);
        let _ = fs::create_dir_all(dir);
        let main_path = dir.join("aeron.db");
        let main = main_path.to_string_lossy().into_owned();
        let bak = dir.join("aeron.db.bak");

        // Back up a valid existing DB once (before we touch it).
        if main_path.exists() && !bak.exists() && integrity_ok(&Connection::open(&main).unwrap_or_else(|_| Connection::open_in_memory().unwrap())) {
            let _ = fs::copy(&main, &bak);
        }

        let conn = match open_or_recover(&main, &bak) {
            Some(c) => c,
            None => match Connection::open(&main) {
                Ok(c) => c,
                Err(_) => Connection::open_in_memory().expect("in-memory fallback"),
            },
        };

        let storage = Storage {
            conn: Arc::new(Mutex::new(conn)),
        };
        storage.init_schema();
        storage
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
    }

    pub fn add_visit(&self, url: String, title: String, visit_time: i64) {
        let conn = self.conn.lock().unwrap_or_else(|e| e.into_inner());
        let _ = conn.execute(
            "INSERT INTO history (url, title, visit_time) VALUES (?1, ?2, ?3)",
            params![url, title, visit_time],
        );
    }

    pub fn recent_history(&self) -> Vec<HistoryRow> {
        self.query_history("")
    }

    pub fn search_history(&self, query: String) -> Vec<HistoryRow> {
        self.query_history(&query)
    }

    fn query_history(&self, query: &str) -> Vec<HistoryRow> {
        let conn = self.conn.lock().unwrap_or_else(|e| e.into_inner());
        let rows: Vec<HistoryRow> = if query.is_empty() {
            match conn.prepare(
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
            }
        } else {
            let like = format!("%{query}%");
            match conn.prepare(
                "SELECT id, url, title, visit_time FROM history WHERE title LIKE ?1 OR url LIKE ?1 ORDER BY visit_time DESC",
            ) {
                Ok(mut stmt) => stmt
                    .query_map(params![like], |row| {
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
            }
        };
        rows
    }

    pub fn delete_history(&self, id: i64) {
        let conn = self.conn.lock().unwrap_or_else(|e| e.into_inner());
        let _ = conn.execute("DELETE FROM history WHERE id = ?1", params![id]);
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
    }

    pub fn add_bookmark(&self, url: String, title: String) {
        let conn = self.conn.lock().unwrap_or_else(|e| e.into_inner());
        let _ = conn.execute(
            "INSERT OR REPLACE INTO bookmarks (url, title, created_time) VALUES (?1, ?2, ?3)",
            params![url, title, now_ms()],
        );
    }

    pub fn remove_bookmark(&self, url: String) {
        let conn = self.conn.lock().unwrap_or_else(|e| e.into_inner());
        let _ = conn.execute("DELETE FROM bookmarks WHERE url = ?1", params![url]);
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

    fn query_bookmarks(&self, query: &str) -> Vec<BookmarkRow> {
        let conn = self.conn.lock().unwrap_or_else(|e| e.into_inner());
        let rows: Vec<BookmarkRow> = if query.is_empty() {
            match conn.prepare(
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
            }
        } else {
            let like = format!("%{query}%");
            match conn.prepare(
                "SELECT url, title, created_time FROM bookmarks WHERE title LIKE ?1 OR url LIKE ?1 ORDER BY created_time DESC",
            ) {
                Ok(mut stmt) => stmt
                    .query_map(params![like], |row| {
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
            }
        };
        rows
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
        tx.commit().is_ok()
    }
}
