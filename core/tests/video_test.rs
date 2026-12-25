//! Video decision tests (v0.7.1 PR2): PiP gating, orientation codes, and
//! gesture level mapping — the exact functions Kotlin calls before touching
//! PictureInPictureParams, requestedOrientation, or AudioManager.

use uniffi_aeron_core::{adjust_level, orientation_for, pip_mode, should_enter_pip, speed_options};

#[test]
fn pip_requires_fullscreen_playing_and_setting() {
    assert!(should_enter_pip(true, true, true));
    assert!(!should_enter_pip(false, true, true), "inline playback stays inline");
    assert!(!should_enter_pip(true, false, true), "paused player must not PiP");
    assert!(!should_enter_pip(true, true, false), "user setting wins");
    assert!(!should_enter_pip(false, false, false));
}

#[test]
fn pip_mode_picks_flavour_or_none() {
    // v0.7.2: fullscreen keeps the custom view; inline playback uses the
    // JS video-only fallback; paused or opted-out never enters PiP.
    assert_eq!(pip_mode(true, true, true), "fullscreen");
    assert_eq!(pip_mode(false, true, true), "video_only");
    assert_eq!(pip_mode(true, false, true), "none");
    assert_eq!(pip_mode(false, false, true), "none");
    assert_eq!(pip_mode(true, true, false), "none");
    assert_eq!(pip_mode(false, true, false), "none");
    assert_eq!(pip_mode(false, false, false), "none");
}

#[test]
fn orientation_setting_wins_over_dimensions() {
    assert_eq!(orientation_for("landscape".into(), 720, 1280), "landscape");
    assert_eq!(orientation_for("portrait".into(), 1920, 1080), "portrait");
    assert_eq!(orientation_for("LANDSCAPE".into(), 720, 1280), "unspecified");
}

#[test]
fn orientation_auto_follows_video_shape() {
    // Landscape content locks sensor-landscape.
    assert_eq!(orientation_for("auto".into(), 1920, 1080), "landscape");
    // Portrait content keeps the sensor free rather than forcing sideways.
    assert_eq!(orientation_for("auto".into(), 720, 1280), "unspecified");
    // Square counts as landscape-side.
    assert_eq!(orientation_for("auto".into(), 800, 800), "landscape");
    // Unknown dimensions (probe pending) default to landscape.
    assert_eq!(orientation_for("auto".into(), 0, 0), "landscape");
    // Unknown/empty setting behaves like auto.
    assert_eq!(orientation_for("".into(), 720, 1280), "unspecified");
    assert_eq!(orientation_for("bogus".into(), 1920, 1080), "landscape");
}

#[test]
fn adjust_level_clamps_and_moves() {
    assert!((adjust_level(0.5, 0.25) - 0.75).abs() < 1e-6);
    assert!((adjust_level(0.5, -0.25) - 0.25).abs() < 1e-6);
    assert_eq!(adjust_level(0.9, 0.5), 1.0);
    assert_eq!(adjust_level(0.1, -0.5), 0.0);
    assert_eq!(adjust_level(0.0, 0.0), 0.0);
    assert_eq!(adjust_level(1.0, 0.0), 1.0);
    // Non-finite inputs degrade safely instead of producing NaN levels.
    assert_eq!(adjust_level(f32::NAN, 0.5), 0.5);
    assert_eq!(adjust_level(0.4, f32::INFINITY), 0.4);
    assert_eq!(adjust_level(f32::NEG_INFINITY, f32::NAN), 0.0);
}

#[test]
fn speed_options_cover_the_menu() {
    // Slowest first, includes the 1.0x default (v0.7.2 PR3 menu).
    assert_eq!(speed_options(), vec![0.5, 0.75, 1.0, 1.25, 1.5, 2.0]);
}
