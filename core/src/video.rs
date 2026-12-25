//! Video-playback decisions (v0.7.1): pure functions Kotlin asks before
//! touching platform APIs (fullscreen orientation, gesture levels,
//! playback speed). Keeping the rules here means the platform layer only
//! executes them and the truth table is unit-testable without Android.

/// Orientation code for fullscreen from the user's setting
/// (`"auto"` / `"landscape"` / `"portrait"`) and the video's intrinsic
/// dimensions. Returns `"landscape"` / `"portrait"` / `"unspecified"`;
/// Kotlin maps the code to `ActivityInfo` constants.
///
/// - an explicit setting always wins;
/// - `"auto"` follows the video: landscape content locks sensor-landscape,
///   portrait content leaves the sensor free (`"unspecified"`) instead of
///   forcing the picture sideways;
/// - unknown dimensions (0×0, probe pending) default to landscape, the
///   common player case; the enter-time probe corrects portrait after.
pub fn orientation_for(setting: &str, video_width: i32, video_height: i32) -> String {
    match setting {
        "landscape" => "landscape".to_string(),
        "portrait" => "portrait".to_string(),
        _ => {
            if video_width > 0 && video_height > video_width {
                "unspecified".to_string()
            } else {
                "landscape".to_string()
            }
        }
    }
}

/// Map a vertical swipe to a gesture level (brightness/volume): the start
/// level plus the drag distance as a fraction of the screen height (up is
/// positive), clamped to [0, 1]. Non-finite inputs degrade to a neutral
/// start/no-op instead of poisoning the level.
pub fn adjust_level(current: f32, delta_fraction: f32) -> f32 {
    let base = if current.is_finite() { current } else { 0.0 };
    let delta = if delta_fraction.is_finite() {
        delta_fraction
    } else {
        0.0
    };
    (base + delta).clamp(0.0, 1.0)
}

/// Playback-speed menu options for the fullscreen overlay (v0.7.2 PR3),
/// slowest first. The list lives here so Kotlin only renders it; the
/// current selection is session state (see `Action::SetSpeed`).
pub fn speed_options() -> Vec<f32> {
    vec![0.5, 0.75, 1.0, 1.25, 1.5, 2.0]
}

/// Snap a requested rate to the nearest [`speed_options`] entry. Ties go
/// to the slower option (first minimum wins); non-finite input degrades
/// to 1.0 instead of poisoning the player.
pub fn clamp_speed(requested: f32) -> f32 {
    if !requested.is_finite() {
        return 1.0;
    }
    let mut best = 1.0f32;
    let mut best_dist = f32::INFINITY;
    for rate in speed_options() {
        let dist = (rate - requested).abs();
        if dist < best_dist {
            best = rate;
            best_dist = dist;
        }
    }
    best
}
