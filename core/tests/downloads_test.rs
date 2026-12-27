// v0.7.4 PR3: Rust-side tests for the download ledger, filename policy,
// ordering/grouping/formatting helpers and the speed meter.
// Run: cargo test --test downloads_test (UniFFI-independent; storage API).

use std::path::PathBuf;

use uniffi_aeron_core::{
    dangerous_extensions, download_category, download_day_group, download_eta_seconds,
    download_retryable, format_download_size, DownloadMeter, Storage,
};

fn temp_storage(tag: &str) -> (Storage, PathBuf) {
    let dir = std::env::temp_dir().join(format!("aeron_dl_{}_{}", tag, std::process::id()));
    let _ = std::fs::remove_dir_all(&dir);
    std::fs::create_dir_all(&dir).expect("mkdir");
    (Storage::new(dir.to_str().unwrap().to_string()).expect("storage"), dir)
}

#[test]
fn plan_filename_from_url_and_mime_extension() {
    let (s, dir) = temp_storage("plan_url");
    // No suggested name -> last URL segment, mime extension appended.
    let p = s.plan_download("https://cdn.example.com/files/report".into(), "".into(), "application/pdf".into());
    assert_eq!(p.filename, "report.pdf");
    assert_eq!(p.mime, "application/pdf");
    assert!(!p.needs_confirmation);
    // Percent-encoded segment decoded.
    let p = s.plan_download("https://e.com/a%20b%20c.txt?x=1#frag".into(), "".into(), "".into());
    assert_eq!(p.filename, "a b c.txt");
    // Bare-empty URL + no mime + no name -> "download".
    let p = s.plan_download("https://e.com/".into(), "".into(), "".into());
    assert_eq!(p.filename, "download");
    let _ = std::fs::remove_dir_all(&dir);
}

#[test]
fn plan_sanitizes_hostile_names() {
    let (s, dir) = temp_storage("plan_sanitize");
    // Path traversal + separators + windows-forbidden chars.
    let p = s.plan_download("https://e.com/".into(), "../../etc/passwd".into(), "".into());
    assert_eq!(p.filename, "etcpasswd");
    let p = s.plan_download("https://e.com/".into(), "..\\evil?.exe".into(), "".into());
    assert_eq!(p.filename, "evil.exe");
    assert!(p.needs_confirmation);
    // Disguised double extension: final ext rules.
    let p = s.plan_download("https://e.com/".into(), "invoice.pdf.apk".into(), "".into());
    assert_eq!(p.filename, "invoice.pdf.apk");
    assert!(p.needs_confirmation);
    let p = s.plan_download("https://e.com/".into(), "photo.png".into(), "image/png".into());
    assert!(!p.needs_confirmation);
    let _ = std::fs::remove_dir_all(&dir);
}

#[test]
fn plan_dedupes_against_ledger() {
    let (s, dir) = temp_storage("plan_dedupe");
    let first = s.record_download(1, "https://e.com/a.png".into(), "a.png".into(), "image/png".into(), -1);
    assert!(first > 0);
    let p = s.plan_download("https://e.com/a.png".into(), "a.png".into(), "image/png".into());
    assert_eq!(p.filename, "a (1).png");
    s.record_download(2, "https://e.com/a.png".into(), "a (1).png".into(), "image/png".into(), -1);
    let p = s.plan_download("https://e.com/a.png".into(), "a.png".into(), "image/png".into());
    assert_eq!(p.filename, "a (2).png");
    let _ = std::fs::remove_dir_all(&dir);
}

#[test]
fn plan_clamps_long_names_preserving_extension() {
    let (s, dir) = temp_storage("plan_clamp");
    let long = format!("{}.{}", "x".repeat(200), "pdf");
    let p = s.plan_download("https://e.com/".into(), long, "application/pdf".into());
    assert_eq!(p.filename.chars().count(), 120);
    assert!(p.filename.ends_with(".pdf"));
    let _ = std::fs::remove_dir_all(&dir);
}

#[test]
fn ledger_crud_and_clear_finished() {
    let (s, dir) = temp_storage("crud");
    let id = s.record_download(42, "https://e.com/f.bin".into(), "f.bin".into(), "application/octet-stream".into(), 1000);
    assert!(id > 0);
    let row = s.download_by_system_id(42).expect("row");
    assert_eq!(row.status, "Pending");
    assert_eq!(row.total_bytes, 1000);
    // Unknown-total update keeps stored total; empty uri keeps stored uri.
    assert!(s.update_download(42, 250, -1, "Running".into(), 0, "".into()));
    let row = s.download_by_system_id(42).expect("row");
    assert_eq!(row.downloaded_bytes, 250);
    assert_eq!(row.total_bytes, 1000);
    assert_eq!(row.status, "Running");
    // Invalid status rejected.
    assert!(!s.update_download(42, 1, 1, "Bogus".into(), 0, "".into()));
    // Unknown system id rejected.
    assert!(!s.update_download(999, 1, 1, "Running".into(), 0, "".into()));
    // Local uri recorded.
    assert!(s.update_download(42, 1000, 1000, "Done".into(), 0, "content://media/files/9".into()));
    let row = s.download_by_system_id(42).expect("row");
    assert_eq!(row.local_uri, "content://media/files/9");
    assert!(row.finished_time > 0);
    // delete by its own id.
    assert!(s.delete_download(row.id));
    assert!(s.download_by_system_id(42).is_none());
    // clear_finished only removes finished rows.
    s.record_download(7, "https://e.com/g".into(), "g.zip".into(), "".into(), -1);
    s.record_download(8, "https://e.com/h".into(), "h.zip".into(), "".into(), -1);
    assert!(s.update_download(7, 5, 5, "Failed".into(), 404, "".into()));
    assert_eq!(s.clear_finished_downloads(), 1);
    assert!(s.download_by_system_id(7).is_none());
    assert!(s.download_by_system_id(8).is_some());
    let _ = std::fs::remove_dir_all(&dir);
}

#[test]
fn list_orders_active_first_then_newest() {
    let (s, dir) = temp_storage("order");
    s.record_download(1, "https://e.com/1".into(), "one.png".into(), "".into(), -1);
    s.record_download(2, "https://e.com/2".into(), "two.png".into(), "".into(), -1);
    s.record_download(3, "https://e.com/3".into(), "three.png".into(), "".into(), -1);
    assert!(s.update_download(1, 0, -1, "Done".into(), 0, "".into()));
    assert!(s.update_download(2, 0, -1, "Running".into(), 0, "".into()));
    assert!(s.update_download(3, 0, -1, "Failed".into(), 0, "".into()));
    let rows = s.list_downloads();
    let names: Vec<&str> = rows.iter().map(|r| r.filename.as_str()).collect();
    assert_eq!(names, vec!["two.png", "three.png", "one.png"]);
    let _ = std::fs::remove_dir_all(&dir);
}

#[test]
fn day_groups_use_utc_boundaries() {
    const DAY: i64 = 86_400_000;
    let now = 100 * DAY + 5_000_000; // day 100, mid-morning
    assert_eq!(download_day_group(now, now), "today");
    assert_eq!(download_day_group(now - DAY, now), "yesterday");
    assert_eq!(download_day_group(now - 3 * DAY, now), "this_week");
    assert_eq!(download_day_group(now - 6 * DAY, now), "this_week");
    assert_eq!(download_day_group(now - 7 * DAY, now), "older");
    // Same UTC day, different hours -> today.
    assert_eq!(download_day_group(100 * DAY, now), "today");
    // One ms before today's UTC midnight -> yesterday.
    assert_eq!(download_day_group(100 * DAY - 1, now), "yesterday");
}

#[test]
fn categories_from_mime_then_extension() {
    assert_eq!(download_category("image/png".into(), "x.bin".into()), "image");
    assert_eq!(download_category("".into(), "photo.JPG".into()), "image");
    assert_eq!(download_category("video/mp4".into(), "x".into()), "video");
    assert_eq!(download_category("".into(), "movie.mkv".into()), "video");
    assert_eq!(download_category("audio/mpeg".into(), "x".into()), "audio");
    assert_eq!(download_category("".into(), "song.flac".into()), "audio");
    assert_eq!(download_category("application/zip".into(), "x".into()), "archive");
    assert_eq!(download_category("".into(), "a.7z".into()), "archive");
    assert_eq!(download_category("application/pdf".into(), "x".into()), "document");
    assert_eq!(download_category("".into(), "notes.txt".into()), "document");
    assert_eq!(download_category("application/vnd.android.package-archive".into(), "x.apk".into()), "apk");
    assert_eq!(download_category("application/octet-stream".into(), "blob.bin".into()), "other");
}

#[test]
fn retryable_only_failed_and_cancelled() {
    assert!(download_retryable("Failed".into()));
    assert!(download_retryable("Cancelled".into()));
    assert!(!download_retryable("Done".into()));
    assert!(!download_retryable("Running".into()));
    assert!(!download_retryable("Paused".into()));
}

#[test]
fn eta_and_size_formatting() {
    assert_eq!(download_eta_seconds(0, 1000, 100), 10);
    assert_eq!(download_eta_seconds(1000, 1000, 100), 0);
    assert_eq!(download_eta_seconds(0, -1, 100), -1);
    assert_eq!(download_eta_seconds(0, 1000, 0), -1);
    let s0 = format_download_size(0);
    assert_eq!((s0.value.as_str(), s0.unit.as_str()), ("0", "B"));
    let sb = format_download_size(512);
    assert_eq!((sb.value.as_str(), sb.unit.as_str()), ("512", "B"));
    let skb = format_download_size(1536);
    assert_eq!((skb.value.as_str(), skb.unit.as_str()), ("1.5", "KB"));
    let smb = format_download_size(5 * 1024 * 1024);
    assert_eq!((smb.value.as_str(), smb.unit.as_str()), ("5", "MB"));
    let sn = format_download_size(-5);
    assert_eq!((sn.value.as_str(), sn.unit.as_str()), ("0", "B"));
}

#[test]
fn dangerous_set_covers_apk_and_scripts() {
    let set = dangerous_extensions();
    for ext in ["apk", "exe", "sh", "bat"] {
        assert!(set.iter().any(|e| e == ext), "missing {ext}");
    }
}

#[test]
fn meter_sliding_window_and_reset() {
    let m = DownloadMeter::new();
    assert_eq!(m.push_sample(0, 0), 0);
    // 1000 bytes in 1s -> 1000 B/s
    assert_eq!(m.push_sample(1000, 1000), 1000);
    // window slides: sample at t=4500 drops t=0 and t=1000 (both >3s old)
    let v = m.push_sample(4500, 5000);
    assert_eq!(v, 0); // only one sample left in window
    // reset on decrease
    let v = m.push_sample(4600, 10);
    assert_eq!(v, 0);
    let v = m.push_sample(5600, 1010);
    assert_eq!(v, 1000);
}
