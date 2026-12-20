//! Integration tests for the `Storage` module.
//!
//! Covers the three DB situations called out in the 0.5.4 plan:
//!   * a legacy Room-shaped DB (data must survive migration),
//!   * an empty DB (clean start),
//!   * a corrupt DB (must recover from `aeron.db.bak`, never panic).
//!
//! Plus a JSON export/import round-trip. Run on the host with `cargo test`
//! (no Android needed). Every test exercises real file I/O under a temp dir.

use std::fs;
use std::path::{Path, PathBuf};

use rusqlite::params;
use uniffi_aeron_core::{BookmarkRow, HistoryRow, Storage};

/// Make a fresh, empty temp directory and return its path.
fn temp_dir(label: &str) -> PathBuf {
    let p = std::env::temp_dir().join(format!(
        "aeron_storage_test_{}_{}",
        label,
        std::process::id()
    ));
    let _ = fs::remove_dir_all(&p);
    fs::create_dir_all(&p).expect("create temp dir");
    p
}

/// Write a legacy Room-shaped database (history + bookmarks tables) with sample
/// rows, mimicking what an older AERON release stored in `aeron.db`.
fn write_legacy_db(dir: &Path) {
    let conn = rusqlite::Connection::open(dir.join("aeron.db")).expect("open legacy db");
    conn.execute_batch(
        "CREATE TABLE room_master_table (id INTEGER PRIMARY KEY);
         CREATE TABLE history (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            url TEXT NOT NULL,
            title TEXT,
            visit_time INTEGER NOT NULL
         );
         CREATE TABLE bookmarks (
            url TEXT PRIMARY KEY,
            title TEXT,
            created_time INTEGER NOT NULL
         );",
    )
    .expect("create legacy tables");
    conn.execute(
        "INSERT INTO history (url, title, visit_time) VALUES (?1,?2,?3)",
        params!["https://example.com/a", "Example A", 1000i64],
    )
    .expect("insert history");
    conn.execute(
        "INSERT INTO bookmarks (url, title, created_time) VALUES (?1,?2,?3)",
        params!["https://news.example/", "News", 2000i64],
    )
    .expect("insert bookmark");
}

#[test]
fn migrate_from_legacy_room_db_preserves_data() {
    let dir = temp_dir("legacy");
    write_legacy_db(&dir);
    let storage = Storage::new(dir.to_string_lossy().into_owned());

    let bm: Vec<BookmarkRow> = storage.list_bookmarks();
    assert_eq!(bm.len(), 1, "legacy bookmark must survive migration");
    assert_eq!(bm[0].url, "https://news.example/");

    let hist: Vec<HistoryRow> = storage.recent_history();
    assert_eq!(hist.len(), 1, "legacy history must survive migration");
    assert_eq!(hist[0].url, "https://example.com/a");

    // New tables are usable.
    storage.set_setting("theme_mode".to_string(), "DARK".to_string());
    assert_eq!(
        storage.get_setting("theme_mode".to_string()),
        Some("DARK".to_string())
    );

    let _ = fs::remove_dir_all(&dir);
}

#[test]
fn empty_db_starts_clean() {
    let dir = temp_dir("empty");
    let storage = Storage::new(dir.to_string_lossy().into_owned());
    assert!(storage.list_bookmarks().is_empty());
    assert!(storage.recent_history().is_empty());

    storage.add_visit("https://x.com".to_string(), "X".to_string(), 5000i64);
    assert_eq!(storage.recent_history().len(), 1);

    storage.add_bookmark("https://x.com".to_string(), "X".to_string());
    assert!(storage.is_bookmarked("https://x.com".to_string()));
    storage.remove_bookmark("https://x.com".to_string());
    assert!(!storage.is_bookmarked("https://x.com".to_string()));

    // clear_history(0) wipes everything.
    storage.clear_history(0);
    assert!(storage.recent_history().is_empty());

    let _ = fs::remove_dir_all(&dir);
}

#[test]
fn corrupt_db_recovers_from_backup() {
    let dir = temp_dir("corrupt");
    // Valid backup with a bookmark...
    {
        let conn = rusqlite::Connection::open(dir.join("aeron.db.bak")).expect("open bak");
        conn.execute_batch(
            "CREATE TABLE bookmarks (url TEXT PRIMARY KEY, title TEXT, created_time INTEGER NOT NULL);",
        )
        .expect("create bak bookmarks");
        conn.execute(
            "INSERT INTO bookmarks (url, title, created_time) VALUES (?1,?2,?3)",
            params!["https://recovered.example/", "Recovered", 1i64],
        )
        .expect("insert bak bookmark");
    }
    // ...and a corrupt main DB.
    fs::write(
        dir.join("aeron.db"),
        b"this file is definitely not a sqlite database!!!",
    )
    .expect("write corrupt");

    // Must not panic; must recover the bookmark from .bak.
    let storage = Storage::new(dir.to_string_lossy().into_owned());
    let bm: Vec<BookmarkRow> = storage.list_bookmarks();
    assert_eq!(bm.len(), 1, "should recover the bookmark from .bak");
    assert_eq!(bm[0].url, "https://recovered.example/");

    let _ = fs::remove_dir_all(&dir);
}

#[test]
fn export_import_json_roundtrip() {
    let dir = temp_dir("json");
    let storage = Storage::new(dir.to_string_lossy().into_owned());
    storage.add_visit("https://a.com".to_string(), "A".to_string(), 1i64);
    storage.add_bookmark("https://b.com".to_string(), "B".to_string());
    storage.set_setting("theme_mode".to_string(), "AMOLED".to_string());
    storage.add_to_whitelist("ads.example".to_string());

    let json = storage.export_json();
    let storage2 = Storage::new(dir.join("second").to_string_lossy().into_owned());
    assert!(storage2.import_json(json));
    assert_eq!(storage2.recent_history().len(), 1);
    assert_eq!(storage2.list_bookmarks().len(), 1);
    assert_eq!(
        storage2.get_setting("theme_mode".to_string()),
        Some("AMOLED".to_string())
    );
    assert!(storage2.is_whitelisted("ads.example".to_string()));

    let _ = fs::remove_dir_all(&dir);
}
