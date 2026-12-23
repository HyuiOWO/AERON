//! Live filter-list verification (v0.6.3 PR2) — needs network access.
//!
//! The CI workflow `.github/workflows/filterlists-live.yml` downloads every
//! registry list with curl (HTTPS) into `$AERON_LIVE_LISTS_DIR` first; this
//! std-only test then builds the real engine from those files and checks
//! that real ad endpoints are blocked while ordinary content is not.
//! Ignored by default so offline `cargo test` stays hermetic.
//! Run locally: `cargo test --test live_lists_test -- --ignored --nocapture`

use std::path::PathBuf;

use uniffi_aeron_core::{AdblockEngine, FilterFile};

fn live_dir() -> PathBuf {
    match std::env::var("AERON_LIVE_LISTS_DIR") {
        Ok(d) if !d.is_empty() => PathBuf::from(d),
        _ => std::env::temp_dir().join("aeron-live-lists"),
    }
}

#[test]
#[ignore = "live: needs downloaded lists (see filterlists-live.yml)"]
fn live_lists_downloaded_and_block_samples() {
    let dir = live_dir();
    let lists = uniffi_aeron_core::filter_lists("".to_string());
    let mut files: Vec<FilterFile> = Vec::new();
    for l in &lists {
        if l.url.is_empty() {
            continue; // custom placeholder has no built-in URL
        }
        let path = dir.join(format!("{}.txt", l.id));
        let meta = std::fs::metadata(&path)
            .unwrap_or_else(|e| panic!("list {} not downloaded to {}: {e}", l.id, path.display()));
        assert!(
            meta.len() > 1024,
            "list {} suspiciously small ({} bytes): {}",
            l.id,
            meta.len(),
            path.display()
        );
        println!("LIVE list {} ok ({} bytes)", l.id, meta.len());
        files.push(FilterFile {
            id: l.id.clone(),
            path: path.to_string_lossy().into_owned(),
        });
    }
    assert!(files.len() >= 8, "expected the built-in lists, got {}", files.len());

    let engine = AdblockEngine::new(vec![]);
    let results = engine.reload_from_files(files, true);
    for r in &results {
        assert!(r.error.is_empty(), "list {} failed to load: {}", r.id, r.error);
        assert!(r.rules > 0, "list {} parsed zero rules", r.id);
        println!("LIVE list {} rules={}", r.id, r.rules);
    }

    let blocked = |url: &str, ty: &str| {
        engine
            .check_network(url.into(), "https://example.com/".into(), ty.into())
            .matched
    };
    // Real-world ad endpoints (EasyList / uBlock).
    assert!(
        blocked("https://pagead2.googlesyndication.com/pagead/js/adsbygoogle.js", "script"),
        "googlesyndication script must block"
    );
    assert!(
        blocked("https://www.doubleclick.net/doubleclick.js", "script"),
        "doubleclick must block"
    );
    // ABPVN samples (verified against filter/abpvn.txt): gambling-banner
    // domain rule and the generic /ads/*.gif path rule.
    assert!(
        blocked("https://listnhacai88.com/banner.gif", "image"),
        "ABPVN gambling gif must block"
    );
    assert!(
        blocked("https://some-site.example/ads/promo.gif", "image"),
        "ABPVN /ads/*.gif path rule must block"
    );
    // Ordinary content must survive.
    assert!(!blocked("https://developer.android.com/js/main.js", "script"));
    assert!(!blocked("https://www.wikipedia.org/static/js/main.js", "script"));
    assert!(!blocked("https://www.wikipedia.org/", "document"));
    println!("LIVE all samples passed");
}
