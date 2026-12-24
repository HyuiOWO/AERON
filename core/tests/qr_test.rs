//! Integration tests for QR matrix generation (v0.7.0 PR3).
//!
//! The matrix is what Kotlin draws: row-major modules, 1 = dark, no quiet
//! zone. Finder patterns sit at three corners, so the corner modules must
//! be dark for any valid symbol; empty/over-long input yields size 0.

use uniffi_aeron_core::qr_matrix;

#[test]
fn qr_matrix_empty_and_overlong() {
    assert_eq!(qr_matrix(String::new()).size, 0);
    assert_eq!(qr_matrix("   ".to_string()).size, 0);
    let huge = "a".repeat(4096);
    let m = qr_matrix(huge);
    assert_eq!(m.size, 0, "over-long input must not encode");
    assert!(m.modules.is_empty());
}

#[test]
fn qr_matrix_finder_patterns_and_shape() {
    let m = qr_matrix("https://example.com".to_string());
    assert!(m.size > 0, "a short URL must encode");
    assert_eq!(m.modules.len() as i32, m.size * m.size);
    let size = m.size as usize;
    // Finder patterns: top-left, top-right and bottom-left corners dark.
    assert_eq!(m.modules[0], 1, "top-left finder corner");
    assert_eq!(m.modules[size - 1], 1, "top-right finder corner");
    assert_eq!(m.modules[(size - 1) * size], 1, "bottom-left finder corner");
    // Deterministic: same input, same matrix.
    let m2 = qr_matrix("https://example.com".to_string());
    assert_eq!(m.size, m2.size);
    assert_eq!(m.modules, m2.modules);
}

#[test]
fn qr_matrix_trims_input() {
    let a = qr_matrix("https://example.com".to_string());
    let b = qr_matrix("  https://example.com  ".to_string());
    assert_eq!(a.modules, b.modules);
}
