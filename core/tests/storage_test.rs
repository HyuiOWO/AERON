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
    let storage = Storage::new(dir.to_string_lossy().into_owned()).unwrap();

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
    let storage = Storage::new(dir.to_string_lossy().into_owned()).unwrap();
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
    let storage = Storage::new(dir.to_string_lossy().into_owned()).unwrap();
    let bm: Vec<BookmarkRow> = storage.list_bookmarks();
    assert_eq!(bm.len(), 1, "should recover the bookmark from .bak");
    assert_eq!(bm[0].url, "https://recovered.example/");

    let _ = fs::remove_dir_all(&dir);
}

#[test]
fn export_import_json_roundtrip() {
    let dir = temp_dir("json");
    let storage = Storage::new(dir.to_string_lossy().into_owned()).unwrap();
    storage.add_visit("https://a.com".to_string(), "A".to_string(), 1i64);
    storage.add_bookmark("https://b.com".to_string(), "B".to_string());
    storage.set_setting("theme_mode".to_string(), "AMOLED".to_string());
    storage.add_to_whitelist("ads.example".to_string());

    let json = storage.export_json();
    let storage2 = Storage::new(dir.join("second").to_string_lossy().into_owned()).unwrap();
    let preview = storage2.preview_backup(json.clone()).unwrap();
    assert_eq!(preview.history, 1);
    assert_eq!(preview.bookmarks, 1);
    let report = storage2
        .apply_backup(json, uniffi_aeron_core::BackupMode::Merge)
        .unwrap();
    assert_eq!(report.history_imported, 1);
    assert_eq!(report.bookmarks_imported, 1);
    assert_eq!(storage2.recent_history().len(), 1);
    assert_eq!(storage2.list_bookmarks().len(), 1);
    assert_eq!(
        storage2.get_setting("theme_mode".to_string()),
        Some("AMOLED".to_string())
    );
    assert!(storage2.is_whitelisted("ads.example".to_string()));

    let _ = fs::remove_dir_all(&dir);
}

// --- protobuf (DataStore preferences) encoder helpers for the migration test ---
// These mirror the wire format we hand-decode in `storage.rs`, so we can build a
// realistic sample `aeron_settings.preferences_pb` without pulling in the
// DataStore library on the host.

fn pb_varint(mut v: u64) -> Vec<u8> {
    let mut out = Vec::new();
    loop {
        // `v & 0x7f` is always <= 127, so `u8::try_from` cannot fail here; we
        // avoid the narrowing `as u8` cast that trips clippy's
        // `cast_possible_truncation`.
        let mut b = u8::try_from(v & 0x7f).unwrap_or(0);
        v >>= 7;
        if v != 0 {
            b |= 0x80;
        }
        out.push(b);
        if v == 0 {
            break;
        }
    }
    out
}

fn pb_tag(field: u32, wire: u32) -> Vec<u8> {
    pb_varint(((field << 3) | wire) as u64)
}

fn pb_len_delim(field: u32, content: &[u8]) -> Vec<u8> {
    let mut out = pb_tag(field, 2);
    out.extend(pb_varint(content.len() as u64));
    out.extend_from_slice(content);
    out
}

fn pb_string(field: u32, s: &str) -> Vec<u8> {
    pb_len_delim(field, s.as_bytes())
}

fn pb_bool(field: u32, b: bool) -> Vec<u8> {
    let mut out = pb_tag(field, 0);
    out.push(if b { 1 } else { 0 });
    out
}

/// A `PreferenceMap` entry: key (field 1) + value (field 2, the oneof payload).
fn pb_preference_map(key: &str, value: &[u8]) -> Vec<u8> {
    let mut pm = Vec::new();
    pm.extend(pb_string(1, key));
    pm.extend(pb_len_delim(2, value));
    pm
}

/// Build a sample v0.5.3 `aeron_settings.preferences_pb` with one of every key
/// the migration maps.
fn build_sample_preferences_pb() -> Vec<u8> {
    let mut prefs = Vec::new();
    prefs.extend(pb_len_delim(1, &pb_preference_map("adblock_enabled", &pb_bool(1, true))));
    prefs.extend(pb_len_delim(1, &pb_preference_map("theme_mode", &pb_string(6, "DARK"))));
    prefs.extend(pb_len_delim(1, &pb_preference_map("search_engine", &pb_string(6, "google"))));
    prefs.extend(pb_len_delim(1, &pb_preference_map("javascript_enabled", &pb_bool(1, false))));
    prefs.extend(pb_len_delim(1, &pb_preference_map("filter_list_url", &pb_string(6, ""))));
    // whitelist is a StringSet (value field 7 = repeated string field 1).
    let mut set = Vec::new();
    set.extend(pb_string(1, "a.com"));
    set.extend(pb_string(1, "b.com"));
    prefs.extend(pb_len_delim(1, &pb_preference_map("whitelist", &pb_len_delim(7, &set))));
    prefs
}

#[test]
fn migrate_old_datastore_settings_idempotent() {
    let dir = temp_dir("migrate_settings");
    let pb_path = dir.join("aeron_settings.preferences_pb");
    fs::write(&pb_path, build_sample_preferences_pb()).expect("write sample pb");

    // First migration run.
    let storage = Storage::new(dir.to_string_lossy().into_owned()).unwrap();
    storage.migrate_settings_from_v0_5_3(pb_path.to_string_lossy().into_owned());
    assert_eq!(
        storage.get_setting("adblock_enabled".to_string()),
        Some("true".to_string())
    );
    assert_eq!(
        storage.get_setting("theme_mode".to_string()),
        Some("DARK".to_string())
    );
    assert_eq!(
        storage.get_setting("search_engine".to_string()),
        Some("google".to_string())
    );
    assert_eq!(
        storage.get_setting("javascript_enabled".to_string()),
        Some("false".to_string())
    );
    assert_eq!(
        storage.get_setting("filter_list_url".to_string()),
        Some("".to_string())
    );
    assert!(storage.is_whitelisted("a.com".to_string()));
    assert!(storage.is_whitelisted("b.com".to_string()));
    assert_eq!(
        storage.get_setting("migrated_v1".to_string()),
        Some("1".to_string())
    );
    assert_eq!(storage.list_whitelist().len(), 2, "exactly two whitelist domains");

    // A second run (simulating a second process launch) must not duplicate rows
    // or change values — idempotency is required by the migration spec.
    let storage2 = Storage::new(dir.to_string_lossy().into_owned()).unwrap();
    storage2.migrate_settings_from_v0_5_3(pb_path.to_string_lossy().into_owned());
    assert_eq!(
        storage2.list_whitelist().len(),
        2,
        "no duplicate whitelist entries on re-run"
    );
    assert_eq!(
        storage2.get_setting("theme_mode".to_string()),
        Some("DARK".to_string())
    );
    assert!(storage2.is_whitelisted("a.com".to_string()));

    let _ = fs::remove_dir_all(&dir);
}

#[test]
fn migrate_settings_missing_old_file_is_noop() {
    let dir = temp_dir("migrate_missing");
    let pb_path = dir.join("aeron_settings.preferences_pb"); // intentionally not created
    let storage = Storage::new(dir.to_string_lossy().into_owned()).unwrap();
    // No old file: nothing to import, but the flag must still be set so we never loop.
    storage.migrate_settings_from_v0_5_3(pb_path.to_string_lossy().into_owned());
    assert_eq!(
        storage.get_setting("migrated_v1".to_string()),
        Some("1".to_string())
    );
    assert!(storage.list_whitelist().is_empty());

    let _ = fs::remove_dir_all(&dir);
}

// ===== v0.6.2 PR3: in-memory suggestion index =====

#[test]
fn suggestions_bookmarks_first_and_mutations_reflected() {
    let dir = temp_dir("suggestion-index");
    let storage = Storage::new(dir.to_string_lossy().into_owned()).unwrap();
    storage.add_visit("https://news.example.com/a".to_string(), "Daily News".to_string(), 100);
    storage.add_visit("https://blog.example.com/b".to_string(), "Tech Blog".to_string(), 200);
    storage.add_bookmark("https://news.example.com/a".to_string(), "My News Bookmark".to_string());

    let rows = storage.suggestions("news".to_string());
    assert!(!rows.is_empty(), "index must find the news rows");
    // v0.7.0 PR3: a non-URL query leads with the search row; the bookmark
    // still comes first among the real entries.
    assert_eq!(rows[0].kind, "search");
    let first_real = rows.iter().find(|r| r.kind != "search").expect("bookmark row");
    assert!(first_real.is_bookmark, "bookmarks come first");
    assert_eq!(first_real.kind, "bookmark");
    // dedupe: history row with the bookmark's URL must not repeat it.
    let news_urls: Vec<&str> = rows.iter().map(|r| r.url.as_str()).collect();
    assert_eq!(news_urls.iter().filter(|u| **u == "https://news.example.com/a").count(), 1);

    // Diacritic-folded match (search key strips accents + case).
    storage.add_visit("https://tiengviet.example/x".to_string(), "Tin Tức Việt".to_string(), 300);
    let rows = storage.suggestions("tin tuc".to_string());
    assert!(rows.iter().any(|r| r.url.contains("tiengviet")), "folded search must hit: {rows:?}");

    // Mutations are reflected after the generation bump.
    storage.remove_bookmark("https://news.example.com/a".to_string());
    let rows = storage.suggestions("my news bookmark".to_string());
    assert!(
        rows.iter().all(|r| r.kind == "search"),
        "removed bookmark must leave the index (only the search row may remain): {rows:?}"
    );
    // A URL-shaped query gets no search row.
    let rows = storage.suggestions("https://news.example.com/a".to_string());
    assert!(rows.iter().all(|r| r.kind != "search"), "no search row for URLs: {rows:?}");

    storage.clear_history(0);
    let rows = storage.suggestions("".to_string());
    assert!(rows.is_empty(), "cleared history must leave the index: {rows:?}");

    let _ = fs::remove_dir_all(&dir);
}

#[test]
fn suggestions_index_perf_10k() {
    use std::time::Instant;
    let dir = temp_dir("suggestion-perf");
    let storage = Storage::new(dir.to_string_lossy().into_owned()).unwrap();
    for i in 0..10_000i64 {
        storage.add_visit(
            format!("https://site{i}.example.com/page{i}"),
            format!("Page Title {i} about topic {}", i % 97),
            i,
        );
    }
    storage.add_bookmark(
        "https://site4242.example.com/page4242".to_string(),
        "Pinned Answer".to_string(),
    );
    // Warm the index, then measure keystrokes.
    assert!(!storage.suggestions("topic 42".to_string()).is_empty());
    let mut runs = Vec::new();
    for _ in 0..20 {
        let t = Instant::now();
        let rows = storage.suggestions("topic 42".to_string());
        runs.push(t.elapsed());
        assert!(!rows.is_empty());
    }
    runs.sort();
    let median = runs[runs.len() / 2];
    println!("suggestion index @10k rows: median {:?}", median);
    assert!(
        median.as_millis() < 5,
        "suggestion query over 10k rows must stay ≤5ms (median {:?})",
        median
    );
    let _ = fs::remove_dir_all(&dir);
}

#[test]
fn legacy_pip_enabled_setting_is_migrated_away() {
    // v0.7.3 removed PiP: opening storage deletes the legacy key so a
    // pre-0.7.3 install upgrades cleanly (and never crashes on it).
    let dir = temp_dir("pip_migration");
    {
        let storage = Storage::new(dir.to_string_lossy().into_owned()).unwrap();
        storage.set_setting("pip_enabled".to_string(), "false".to_string());
        assert_eq!(
            storage.get_setting("pip_enabled".to_string()).as_deref(),
            Some("false")
        );
    }
    let reopened = Storage::new(dir.to_string_lossy().into_owned()).unwrap();
    assert_eq!(reopened.get_setting("pip_enabled".to_string()), None);
}
