//! Integration tests for the v0.7.4 backup restore (preview/apply) and the
//! Chrome/Netscape bookmark HTML import.
//!
//! The core promise under test: a bad file can NEVER wipe or corrupt the
//! existing profile — validation happens before any write, Merge never
//! deletes, and Replace is one transaction that rolls back completely on
//! failure (proven with an injected SQLite trigger).

use std::fs;
use std::path::{Path, PathBuf};

use rusqlite::params;
use uniffi_aeron_core::{BackupError, BackupMode, Storage};

fn temp_dir(label: &str) -> PathBuf {
    let p = std::env::temp_dir().join(format!(
        "aeron_backup_test_{}_{}",
        label,
        std::process::id()
    ));
    let _ = fs::remove_dir_all(&p);
    fs::create_dir_all(&p).expect("create temp dir");
    p
}

fn storage_at(dir: &Path) -> Storage {
    Storage::new(dir.to_string_lossy().into_owned()).unwrap()
}

/// A storage pre-seeded with one bookmark + one setting, so tests can prove
/// existing data survived (or was replaced) by a restore.
fn seeded(label: &str) -> (Storage, PathBuf) {
    let dir = temp_dir(label);
    let s = storage_at(&dir);
    s.add_bookmark("https://keep.example/".to_string(), "Keep Me".to_string());
    s.set_setting("theme_mode".to_string(), "LIGHT".to_string());
    (s, dir)
}

fn cleanup(dir: &Path) {
    let _ = fs::remove_dir_all(dir);
}

#[test]
fn preview_rejects_empty_object_and_random_json() {
    let (s, dir) = seeded("reject_plain");
    // The v0.7.3 bug: "{}" wiped the profile and reported success.
    assert_eq!(
        s.preview_backup("{}".to_string()).unwrap_err(),
        BackupError::NotAnAeronBackup
    );
    assert_eq!(
        s.preview_backup("{\"foo\":1}".to_string()).unwrap_err(),
        BackupError::NotAnAeronBackup
    );
    assert_eq!(
        s.preview_backup("[1,2,3]".to_string()).unwrap_err(),
        BackupError::NotAnAeronBackup
    );
    assert_eq!(
        s.preview_backup("\"hello\"".to_string()).unwrap_err(),
        BackupError::NotAnAeronBackup
    );
    // Nothing was written.
    assert_eq!(s.bookmark_count(), 1);
    assert_eq!(s.get_setting("theme_mode".to_string()), Some("LIGHT".to_string()));
    cleanup(&dir);
}

#[test]
fn preview_rejects_broken_empty_and_foreign_files() {
    let (s, dir) = seeded("reject_broken");
    assert_eq!(
        s.preview_backup("{not json".to_string()).unwrap_err(),
        BackupError::Corrupt
    );
    assert_eq!(
        s.preview_backup(String::new()).unwrap_err(),
        BackupError::Corrupt
    );
    // A structurally valid file from some other app.
    let foreign = "{\"format\":\"other-app\",\"version\":2,\"history\":[]}";
    assert_eq!(
        s.preview_backup(foreign.to_string()).unwrap_err(),
        BackupError::NotAnAeronBackup
    );
    // Right format tag, wrong section type.
    let wrong_type = "{\"format\":\"aeron-backup\",\"version\":2,\"history\":\"nope\"}";
    assert_eq!(
        s.preview_backup(wrong_type.to_string()).unwrap_err(),
        BackupError::Corrupt
    );
    assert_eq!(s.bookmark_count(), 1);
    cleanup(&dir);
}

#[test]
fn preview_flags_newer_version_and_apply_rejects_it() {
    let (s, dir) = seeded("newer");
    let json = "{\"format\":\"aeron-backup\",\"version\":3,\"app_version\":\"9.9\",\
                \"created_at\":123,\"bookmarks\":[{\"url\":\"https://x.example/\",\
                \"title\":\"X\",\"created_time\":1}]}";
    let preview = s.preview_backup(json.to_string()).unwrap();
    assert!(preview.newer_version);
    assert_eq!(preview.version, 3);
    assert_eq!(preview.app_version, "9.9");
    assert_eq!(preview.created_at, 123);
    assert_eq!(preview.bookmarks, 0, "future sections are not interpreted");
    assert_eq!(
        s.apply_backup(json.to_string(), BackupMode::Merge).unwrap_err(),
        BackupError::NewerVersionUnsupported
    );
    assert_eq!(s.bookmark_count(), 1, "seeded data untouched");
    cleanup(&dir);
}

#[test]
fn preview_rejects_effectively_empty_backup() {
    let (s, dir) = seeded("empty_backup");
    let json = "{\"format\":\"aeron-backup\",\"version\":2,\"history\":[],\
                \"bookmarks\":[],\"settings\":{},\"whitelist\":[]}";
    assert_eq!(
        s.preview_backup(json.to_string()).unwrap_err(),
        BackupError::Empty
    );
    assert_eq!(
        s.apply_backup(json.to_string(), BackupMode::Merge).unwrap_err(),
        BackupError::Empty
    );
    cleanup(&dir);
}

#[test]
fn preview_rejects_oversized_file() {
    let (s, dir) = seeded("oversized");
    let huge = " ".repeat(50 * 1024 * 1024 + 1);
    assert_eq!(
        s.preview_backup(huge).unwrap_err(),
        BackupError::TooLarge
    );
    cleanup(&dir);
}

#[test]
fn preview_counts_valid_and_skipped_without_writing() {
    let (s, dir) = seeded("counts");
    let json = r#"{
        "format": "aeron-backup", "version": 2,
        "history": [
            {"url": "https://h1.example/", "title": "H1", "visit_time": 10},
            {"url": "https://h2.example/", "title": "H2", "visit_time": 20},
            {"url": "javascript:alert(1)", "title": "Evil", "visit_time": 30},
            {"url": 42, "title": "Numeric URL", "visit_time": 40}
        ],
        "bookmarks": [
            {"url": "https://b1.example/", "title": "B1", "created_time": 100},
            {"url": "https://b2.example/", "title": "B2", "created_time": 200},
            {"url": "data:text/html;base64,AAAA", "title": "Evil", "created_time": 300}
        ],
        "settings": {"theme_mode": "DARK", "bad": {"nested": true}},
        "whitelist": ["a.example", 42, "A.EXAMPLE"]
    }"#;
    let preview = s.preview_backup(json.to_string()).unwrap();
    assert_eq!(preview.history, 2);
    assert_eq!(preview.bookmarks, 2);
    assert_eq!(preview.settings, 1);
    assert_eq!(preview.whitelist, 1, "case-insensitive dedupe");
    // skipped: js history + numeric-url history + data bookmark +
    // object-valued setting + numeric whitelist entry.
    assert_eq!(preview.skipped, 5);
    assert!(!preview.newer_version);
    assert_eq!(preview.version, 2);
    // Preview must not write anything.
    assert_eq!(s.history_count(), 0);
    assert_eq!(s.bookmark_count(), 1);
    cleanup(&dir);
}

#[test]
fn v1_legacy_file_still_imports() {
    let (s, dir) = seeded("v1_legacy");
    // Exact shape written by <= 0.7.3 export_json (no format/version keys).
    let json = r#"{
        "history": [{"id": 5, "url": "https://old.example/", "title": "Old", "visit_time": 111}],
        "bookmarks": [{"url": "https://bm.example/", "title": "BM", "created_time": 222}],
        "settings": {"theme_mode": "DARK"},
        "whitelist": ["x.example"]
    }"#;
    let preview = s.preview_backup(json.to_string()).unwrap();
    assert_eq!(preview.version, 1);
    let report = s.apply_backup(json.to_string(), BackupMode::Merge).unwrap();
    assert_eq!(report.history_imported, 1);
    assert_eq!(report.bookmarks_imported, 1);
    assert_eq!(report.settings_written, 1);
    assert_eq!(report.whitelist_added, 1);
    assert_eq!(s.history_count(), 1);
    assert!(s.is_bookmarked("https://bm.example/".to_string()));
    assert_eq!(s.get_setting("theme_mode".to_string()), Some("DARK".to_string()));
    assert!(s.is_whitelisted("x.example".to_string()));
    cleanup(&dir);
}

const MERGE_FILE: &str = r#"{
    "format": "aeron-backup", "version": 2,
    "history": [
        {"url": "https://h1.example/", "title": "H1", "visit_time": 1000},
        {"url": "https://h1.example/", "title": "H1 again", "visit_time": 2000},
        {"url": "https://h2.example/", "title": "H2", "visit_time": 1000}
    ],
    "bookmarks": [
        {"url": "https://b1.example/", "title": "B1", "created_time": 5000},
        {"url": "https://b2.example/", "title": "B2", "created_time": 6000}
    ],
    "settings": {"search_engine": "duckduckgo"},
    "whitelist": ["w1.example", "w2.example"]
}"#;

#[test]
fn merge_twice_never_duplicates() {
    let (s, dir) = seeded("merge_twice");
    let first = s.apply_backup(MERGE_FILE.to_string(), BackupMode::Merge).unwrap();
    assert_eq!(first.history_imported, 3);
    assert_eq!(first.bookmarks_imported, 2);
    assert_eq!(first.whitelist_added, 2);
    // Seeded bookmark count 1 + 2 new = 3.
    assert_eq!(s.bookmark_count(), 3);
    assert_eq!(s.history_count(), 3);

    let second = s.apply_backup(MERGE_FILE.to_string(), BackupMode::Merge).unwrap();
    assert_eq!(second.history_imported, 0);
    assert_eq!(second.history_skipped, 3);
    assert_eq!(second.bookmarks_imported, 0);
    assert_eq!(second.bookmarks_skipped, 2, "equal created_time keeps stored row");
    assert_eq!(second.whitelist_added, 0);
    assert_eq!(s.history_count(), 3, "no duplicated visits");
    assert_eq!(s.bookmark_count(), 3, "no duplicated bookmarks");
    assert_eq!(s.list_whitelist().len(), 2);
    cleanup(&dir);
}

#[test]
fn merge_bookmark_newer_created_time_wins() {
    let (s, dir) = seeded("merge_newer_wins");
    let f = |created: i64, title: &str| {
        format!(
            "{{\"format\":\"aeron-backup\",\"version\":2,\
             \"bookmarks\":[{{\"url\":\"https://m.example/\",\"title\":\"{title}\",\
             \"created_time\":{created}}}]}}"
        )
    };
    let r1 = s.apply_backup(f(5000, "First").to_string(), BackupMode::Merge).unwrap();
    assert_eq!(r1.bookmarks_imported, 1);
    // Older incoming loses; stored title kept.
    let r2 = s.apply_backup(f(3000, "Older").to_string(), BackupMode::Merge).unwrap();
    assert_eq!(r2.bookmarks_imported, 0);
    assert_eq!(r2.bookmarks_skipped, 1);
    let rows = s.list_bookmarks();
    let row = rows.iter().find(|b| b.url == "https://m.example/").unwrap();
    assert_eq!(row.title, "First");
    assert_eq!(row.created_time, 5000);
    // Strictly newer incoming wins (title AND created_time updated).
    let r3 = s.apply_backup(f(9000, "Newer").to_string(), BackupMode::Merge).unwrap();
    assert_eq!(r3.bookmarks_imported, 1);
    let rows = s.list_bookmarks();
    let row = rows.iter().find(|b| b.url == "https://m.example/").unwrap();
    assert_eq!(row.title, "Newer");
    assert_eq!(row.created_time, 9000);
    assert_eq!(s.bookmark_count(), 2, "seeded + merged, never duplicated");
    cleanup(&dir);
}

#[test]
fn replace_rolls_back_everything_on_mid_failure() {
    let (s, dir) = seeded("replace_atomic");
    s.add_visit("https://keep-h.example/".to_string(), "KeepH".to_string(), 7);
    // Inject a failure: inserting the "boom" bookmark aborts mid-transaction.
    {
        let raw = rusqlite::Connection::open(dir.join("aeron.db")).unwrap();
        raw.execute_batch(
            "CREATE TRIGGER fail_boom BEFORE INSERT ON bookmarks \
             WHEN NEW.url = 'https://boom.example/' \
             BEGIN SELECT RAISE(ABORT, 'injected failure'); END;",
        )
        .unwrap();
    }
    let json = r#"{
        "format": "aeron-backup", "version": 2,
        "history": [{"url": "https://new-h.example/", "title": "NewH", "visit_time": 1}],
        "bookmarks": [
            {"url": "https://good.example/", "title": "Good", "created_time": 1},
            {"url": "https://boom.example/", "title": "Boom", "created_time": 2}
        ],
        "settings": {"theme_mode": "DARK"}
    }"#;
    let err = s.apply_backup(json.to_string(), BackupMode::Replace).unwrap_err();
    assert_eq!(err, BackupError::Internal);
    // The whole Replace must have rolled back: originals intact, no partials.
    assert!(s.is_bookmarked("https://keep.example/".to_string()));
    assert!(!s.is_bookmarked("https://good.example/".to_string()));
    assert_eq!(s.get_setting("theme_mode".to_string()), Some("LIGHT".to_string()));
    assert_eq!(s.history_count(), 1);
    assert_eq!(s.recent_history()[0].url, "https://keep-h.example/");
    cleanup(&dir);
}

#[test]
fn replace_snapshots_db_and_restamps_migration_flag() {
    let (s, dir) = seeded("replace_snapshot");
    s.set_setting("custom_key".to_string(), "custom_value".to_string());
    let json = r#"{
        "format": "aeron-backup", "version": 2,
        "bookmarks": [{"url": "https://new.example/", "title": "New", "created_time": 42}]
    }"#;
    let report = s.apply_backup(json.to_string(), BackupMode::Replace).unwrap();
    assert_eq!(report.bookmarks_imported, 1);
    // Replace wiped the old profile...
    assert!(!s.is_bookmarked("https://keep.example/".to_string()));
    assert!(s.is_bookmarked("https://new.example/".to_string()));
    assert_eq!(s.get_setting("custom_key".to_string()), None);
    // ...but re-stamped the DataStore migration flag inside the same tx.
    assert_eq!(s.get_setting("migrated_v1".to_string()), Some("1".to_string()));
    // And the pre-Replace snapshot holds the OLD data.
    let bak = dir.join("aeron.db.bak");
    assert!(bak.exists(), "pre-Replace snapshot must exist");
    let raw = rusqlite::Connection::open(&bak).unwrap();
    let old: Vec<String> = raw
        .prepare("SELECT url FROM bookmarks")
        .unwrap()
        .query_map(params![], |r| r.get::<_, String>(0))
        .unwrap()
        .filter_map(|r| r.ok())
        .collect();
    assert_eq!(old, vec!["https://keep.example/".to_string()]);
    drop(raw);
    cleanup(&dir);
}

#[test]
fn export_shape_v2_and_dedicated_fields_round_trip() {
    let (a, dir) = seeded("export_shape");
    a.set_setting("desktop_sites".to_string(), "a.com,b.com".to_string());
    a.set_setting("site_permissions".to_string(), "x|1;y|2".to_string());
    a.set_setting("adblock_enabled".to_string(), "true".to_string());
    a.set_setting("filter_preset".to_string(), "balanced".to_string());
    a.set_setting("migrated_v1".to_string(), "1".to_string());
    let json = a.export_json();
    let v: serde_json::Value = serde_json::from_str(&json).unwrap();
    assert_eq!(v["format"], "aeron-backup");
    assert_eq!(v["version"], 2);
    assert_eq!(v["app_version"], "0.7.4");
    assert!(v["created_at"].as_i64().unwrap() > 0);
    assert_eq!(v["desktop_domains"], serde_json::json!(["a.com", "b.com"]));
    assert_eq!(v["site_permissions"], "x|1;y|2");
    assert_eq!(v["adblock"]["enabled"], "true");
    assert_eq!(v["adblock"]["filter_preset"], "balanced");
    let settings = v["settings"].as_object().unwrap();
    assert_eq!(settings["theme_mode"], serde_json::json!("LIGHT"));
    assert!(!settings.contains_key("migrated_v1"), "internal keys never exported");
    assert!(!settings.contains_key("desktop_sites"), "moved to desktop_domains");
    assert!(!settings.contains_key("adblock_enabled"), "moved to adblock object");

    let b_dir = dir.join("second");
    let b = storage_at(&b_dir);
    b.apply_backup(json, BackupMode::Merge).unwrap();
    assert_eq!(
        b.get_setting("desktop_sites".to_string()),
        Some("a.com,b.com".to_string())
    );
    assert_eq!(
        b.get_setting("site_permissions".to_string()),
        Some("x|1;y|2".to_string())
    );
    assert_eq!(
        b.get_setting("adblock_enabled".to_string()),
        Some("true".to_string())
    );
    cleanup(&dir);
}

#[test]
fn round_trip_large_sample() {
    let (a, dir) = seeded("roundtrip_large");
    for i in 0..10_000i64 {
        a.add_visit(
            format!("https://hist.example/{i}"),
            format!("Visit {i}"),
            i,
        );
    }
    for i in 0..2_000 {
        a.add_bookmark(format!("https://bm.example/{i}"), format!("Bookmark {i}"));
    }
    let json = a.export_json();
    assert!(json.contains("\"format\":\"aeron-backup\""));
    assert!(json.contains("\"version\":2"));

    let b_dir = dir.join("second");
    let b = storage_at(&b_dir);
    let preview = b.preview_backup(json.clone()).unwrap();
    assert_eq!(preview.history, 10_000);
    assert_eq!(preview.bookmarks, 2_001);
    let report = b.apply_backup(json, BackupMode::Replace).unwrap();
    assert_eq!(report.history_imported, 10_000);
    assert_eq!(report.bookmarks_imported, 2_001, "seeded bookmark included");
    assert_eq!(b.history_count(), 10_000);
    assert_eq!(b.bookmark_count(), 2_001);
    cleanup(&dir);
}

#[test]
fn dangerous_urls_and_huge_title_handling() {
    let (s, dir) = seeded("dangerous");
    let long_title = "a".repeat(2_000);
    let huge_url = format!("https://len.example/{}", "x".repeat(9_000));
    let json = format!(
        "{{\"format\":\"aeron-backup\",\"version\":2,\
         \"history\":[{{\"url\":\"data:text/html,hi\",\"title\":\"D\",\"visit_time\":1}},\
         {{\"url\":\"https://ok.example/\",\"title\":\"OK\",\"visit_time\":2}}],\
         \"bookmarks\":[{{\"url\":\"{huge_url}\",\"title\":\"Huge\",\"created_time\":1}},\
         {{\"url\":\"https://t.example/\",\"title\":\"{long_title}\",\"created_time\":2}}]}}"
    );
    let preview = s.preview_backup(json.clone()).unwrap();
    assert_eq!(preview.history, 1, "data: history filtered");
    assert_eq!(preview.bookmarks, 1, "absurdly long URL filtered");
    assert_eq!(preview.skipped, 2);
    s.apply_backup(json, BackupMode::Merge).unwrap();
    let rows = s.list_bookmarks();
    let row = rows.iter().find(|b| b.url == "https://t.example/").unwrap();
    assert_eq!(row.title.chars().count(), 1_024, "title clamped, entry kept");
    assert_eq!(s.history_count(), 1);
    cleanup(&dir);
}

#[test]
fn wrong_typed_entries_skip_but_do_not_fail_file() {
    let (s, dir) = seeded("wrong_types");
    let json = r#"{
        "format": "aeron-backup", "version": 2,
        "history": [
            {"url": "https://ok.example/", "title": "OK", "visit_time": 5},
            {"url": "https://bad.example/", "title": "Bad", "visit_time": "soon"}
        ],
        "settings": {"numeric_setting": 42, "bool_setting": true}
    }"#;
    let report = s.apply_backup(json.to_string(), BackupMode::Merge).unwrap();
    assert_eq!(report.history_imported, 1);
    assert_eq!(report.history_skipped, 0, "bad entry filtered at parse time");
    assert_eq!(
        s.get_setting("numeric_setting".to_string()),
        Some("42".to_string())
    );
    assert_eq!(
        s.get_setting("bool_setting".to_string()),
        Some("true".to_string())
    );
    cleanup(&dir);
}

fn chrome_fixture() -> String {
    let path = Path::new(env!("CARGO_MANIFEST_DIR")).join("tests/fixtures/chrome_bookmarks.html");
    fs::read_to_string(path).expect("read chrome fixture")
}

#[test]
fn html_import_chrome_fixture() {
    let (s, dir) = seeded("html_fixture");
    let report = s.import_bookmarks_html(chrome_fixture());
    assert_eq!(report.imported, 5);
    assert_eq!(report.duplicates, 1, "second dup URL (older ADD_DATE)");
    assert_eq!(report.skipped, 1, "javascript: URL");
    assert_eq!(s.bookmark_count(), 6, "seeded + 5 imported");

    let rows = s.list_bookmarks();
    let by_url = |u: &str| rows.iter().find(|b| b.url == u).unwrap().clone();

    let root = by_url("https://example.com/root");
    assert_eq!(root.title, "Root & Level");
    assert_eq!(root.folder, "");

    let a = by_url("https://example.com/a?x=1&y=2");
    assert_eq!(a.title, "A <B> \"C\" 'D'", "entities decoded");
    assert_eq!(a.folder, "Bookmarks Bar");
    assert_eq!(a.created_time, 1_700_002_000_000, "ADD_DATE seconds -> ms");

    let vi = by_url("https://vi.example.com/tin-tuc");
    assert_eq!(vi.title, "Tin tức hôm nay");
    assert_eq!(vi.folder, "Bookmarks Bar / Sub", "nested folder path");

    let dup = by_url("https://example.com/dup");
    assert_eq!(dup.title, "Dup First", "newer ADD_DATE kept");
    assert_eq!(dup.created_time, 1_700_004_000_000);

    let other = by_url("https://example.com/other");
    assert_eq!(other.folder, "Other Bookmarks");

    // Re-importing the same file: everything already present, no growth.
    let again = s.import_bookmarks_html(chrome_fixture());
    assert_eq!(again.imported, 0);
    assert_eq!(again.duplicates, 6);
    assert_eq!(again.skipped, 1);
    assert_eq!(s.bookmark_count(), 6);
    cleanup(&dir);
}

#[test]
fn html_export_import_round_trip_preserves_folders() {
    let (a, dir) = seeded("html_roundtrip");
    a.import_bookmarks_html(chrome_fixture());
    let html = a.export_bookmarks_html();
    assert!(html.contains("<H3>Bookmarks Bar</H3>"));
    assert!(html.contains("ADD_DATE=\"1700002000\""));

    let b_dir = dir.join("second");
    let b = storage_at(&b_dir);
    let report = b.import_bookmarks_html(html);
    // 5 fixture bookmarks + the seeded keep.example exported from `a`.
    assert_eq!(report.imported, 6);
    assert_eq!(b.bookmark_count(), 6);

    let mut a_rows: Vec<(String, String, String)> = a
        .list_bookmarks()
        .into_iter()
        .filter(|b| b.url != "https://keep.example/")
        .map(|b| (b.url, b.title, b.folder))
        .collect();
    let mut b_rows: Vec<(String, String, String)> = b
        .list_bookmarks()
        .into_iter()
        .filter(|b| b.url != "https://keep.example/")
        .map(|b| (b.url, b.title, b.folder))
        .collect();
    a_rows.sort();
    b_rows.sort();
    assert_eq!(a_rows, b_rows);
    cleanup(&dir);
}

#[test]
fn html_import_tolerates_garbage() {
    let (s, dir) = seeded("html_garbage");
    let report = s.import_bookmarks_html("not html at all <<< broken".to_string());
    assert_eq!(report.imported, 0);
    assert_eq!(report.skipped, 0);
    let report = s.import_bookmarks_html(String::new());
    assert_eq!(report.imported, 0);
    // Unterminated tag: no '>' anywhere after '<'.
    let report = s.import_bookmarks_html("<A HREF=\"https://x.example/\"".to_string());
    assert_eq!(report.imported, 0);
    assert_eq!(s.bookmark_count(), 1, "only the seeded bookmark");
    cleanup(&dir);
}
