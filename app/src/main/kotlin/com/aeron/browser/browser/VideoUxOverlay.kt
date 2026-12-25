package com.aeron.browser.browser

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.aeron.browser.R

// Fullscreen video controls (v0.7.2 PR3 chips; v0.7.3 PR2 behavior):
// a speed button (vector speedometer icon + rate value; opens a row of
// rate options above it) and an orientation-lock toggle (vector lock /
// open-lock icon), pinned bottom-end of the fullscreen container inside
// the display safe area. Pure rendering:
// - visibility is Rust's call ([setControlsVisible] mirrors UiState);
//   the group starts hidden on entering fullscreen and fades/scales in
//   on a confirmed single tap, auto-hiding ~3s later (Rust deadline).
// - taps route out through callbacks; Rust owns the snapped rate, the
//   locked axis, and the menu-open flag. [refresh] repaints from the
//   manager's mirrors of the last Rust decision.
class VideoUxOverlay(
    private val speeds: List<Float>,
    private val onSpeedClick: (Float) -> Unit,
    private val onLockClick: () -> Unit,
    private val onSpeedMenuToggle: (Boolean) -> Unit,
) {
    private var root: LinearLayout? = null
    private var speedRow: LinearLayout? = null
    private var speedValue: TextView? = null
    private var lockIcon: ImageView? = null
    private var lockButton: LinearLayout? = null
    private var currentSpeed: Float = 1.0f
    private var locked: Boolean = false
    private var shown: Boolean = false
    private var menuOpen: Boolean = false

    fun attachTo(container: FrameLayout) {
        detach()
        val ctx = container.context
        val density = ctx.resources.displayMetrics.density
        val rootBox =
            LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.END
                visibility = if (shown) View.VISIBLE else View.GONE
            }
        val row =
            LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END
                visibility = if (menuOpen) View.VISIBLE else View.GONE
            }
        for (rate in speeds) {
            val chip = chip(ctx, formatRate(rate), density)
            chip.setOnClickListener {
                onSpeedClick(rate)
                setSpeedMenuOpen(false)
            }
            row.addView(chip)
        }
        speedRow = row
        val buttons =
            LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END
            }
        // Speed button: vector icon + rate value text (the value is data,
        // not an icon). Tapping reports the new menu state to Rust; the
        // row flips immediately and Rust echoes the same state back.
        val speedBtn =
            LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = pill(ctx, false)
                setPadding(
                    (12 * density).toInt(),
                    (8 * density).toInt(),
                    (12 * density).toInt(),
                    (8 * density).toInt(),
                )
                contentDescription = ctx.getString(R.string.video_speed)
                isClickable = true
                isFocusable = true
            }
        val speedIcon =
            ImageView(ctx).apply {
                setImageResource(R.drawable.ic_speed)
                contentDescription = null
                val size = (20 * density).toInt()
                layoutParams =
                    LinearLayout.LayoutParams(size, size).apply {
                        marginEnd = (6 * density).toInt()
                    }
            }
        val speedText =
            TextView(ctx).apply {
                text = formatRate(currentSpeed)
                textSize = 15f
                setTextColor(android.graphics.Color.WHITE)
            }
        speedValue = speedText
        speedBtn.addView(speedIcon)
        speedBtn.addView(speedText)
        speedBtn.setOnClickListener {
            val open = !menuOpen
            setSpeedMenuOpen(open)
            onSpeedMenuToggle(open)
        }
        // Lock button: vector icon only; the drawable + contentDescription
        // swap with the lock state (never an emoji glyph, v0.7.3 PR2).
        val lockBtn =
            LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                background = pill(ctx, false)
                setPadding(
                    (12 * density).toInt(),
                    (8 * density).toInt(),
                    (12 * density).toInt(),
                    (8 * density).toInt(),
                )
                contentDescription =
                    ctx.getString(
                        if (locked) R.string.video_unlock_orientation else R.string.video_lock_orientation,
                    )
                isClickable = true
                isFocusable = true
            }
        val lockImg =
            ImageView(ctx).apply {
                tag = LOCK_TAG
                setImageResource(if (locked) R.drawable.ic_lock else R.drawable.ic_lock_open)
                contentDescription = null
                val size = (20 * density).toInt()
                layoutParams = LinearLayout.LayoutParams(size, size)
            }
        lockIcon = lockImg
        lockButton = lockBtn
        lockBtn.addView(lockImg)
        lockBtn.setOnClickListener { onLockClick() }
        val speedLp =
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        speedLp.setMargins((4 * density).toInt(), 0, (4 * density).toInt(), (6 * density).toInt())
        speedBtn.layoutParams = speedLp
        val lockLp =
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        lockLp.setMargins((4 * density).toInt(), 0, (4 * density).toInt(), (6 * density).toInt())
        lockBtn.layoutParams = lockLp
        buttons.addView(speedBtn)
        buttons.addView(lockBtn)
        rootBox.addView(row)
        rootBox.addView(buttons)
        root = rootBox
        val lp =
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.END,
            )
        container.addView(rootBox, lp)
        // Safe area: keep the group clear of system bars / cutout instead
        // of fixed margins, so it never covers the page progress bar or
        // sits under a corner cutout (v0.7.3 PR2).
        val sidePad = (12 * density).toInt()
        val bottomPad = (24 * density).toInt()
        ViewCompat.setOnApplyWindowInsetsListener(rootBox) { view, insets ->
            val bars =
                insets.getInsets(
                    WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout(),
                )
            view.setPadding(
                maxOf(sidePad, bars.left),
                0,
                maxOf(sidePad, bars.right),
                maxOf(bottomPad, bars.bottom),
            )
            insets
        }
        ViewCompat.requestApplyInsets(rootBox)
        refresh(currentSpeed, locked)
    }

    fun detach() {
        val box = root
        if (box != null) {
            box.animate().cancel()
            (box.parent as? ViewGroup)?.removeView(box)
        }
        root = null
        speedRow = null
        speedValue = null
        lockIcon = null
        lockButton = null
    }

    // Repaint from the latest Rust decision (rate + lock state).
    fun refresh(speed: Float, isLocked: Boolean) {
        currentSpeed = speed
        locked = isLocked
        speedValue?.text = formatRate(speed)
        val icon = lockIcon
        icon?.setImageResource(if (isLocked) R.drawable.ic_lock else R.drawable.ic_lock_open)
        lockButton?.let { btn ->
            btn.contentDescription =
                btn.context.getString(
                    if (isLocked) {
                        R.string.video_unlock_orientation
                    } else {
                        R.string.video_lock_orientation
                    },
                )
        }
        val row = speedRow ?: return
        for (i in 0 until row.childCount) {
            val option = row.getChildAt(i) as? TextView ?: continue
            val selected = option.text.toString() == formatRate(speed)
            option.background = pill(option.context, selected)
        }
    }

    // Mirror Rust's menu flag: the option row shows exactly when Rust
    // says the menu is open (an open menu also blocks auto-hide).
    fun setSpeedMenuOpen(open: Boolean) {
        menuOpen = open
        speedRow?.visibility = if (open) View.VISIBLE else View.GONE
    }

    // Mirror Rust's visibility decision. Shown: fade + slight scale in
    // (150-200ms). Hidden: fade/scale out then GONE (touches then pass
    // through to the page player). With the system animator scale at 0
    // both are instant (no animation at all).
    fun setControlsVisible(show: Boolean) {
        shown = show
        val box = root ?: return
        val animate = animatorsEnabled(box.context)
        if (show) {
            box.visibility = View.VISIBLE
            if (animate) {
                box.alpha = 0f
                box.scaleX = 0.92f
                box.scaleY = 0.92f
                box.animate()
                    .alpha(1f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(180)
                    .setInterpolator(DecelerateInterpolator())
                    .start()
            } else {
                box.alpha = 1f
                box.scaleX = 1f
                box.scaleY = 1f
            }
        } else if (animate) {
            box.animate()
                .alpha(0f)
                .scaleX(0.96f)
                .scaleY(0.96f)
                .setDuration(140)
                .withEndAction {
                    if (!shown) {
                        box.visibility = View.GONE
                        box.alpha = 1f
                        box.scaleX = 1f
                        box.scaleY = 1f
                    }
                }
                .start()
        } else {
            box.visibility = View.GONE
        }
    }

    // True when (x, y) — in fullscreen-container coordinates — lands on
    // the visible control group. The gesture surface uses this to route
    // a confirmed tap to "interacted" (re-arm) instead of "toggle".
    fun containsPoint(x: Float, y: Float): Boolean {
        val box = root ?: return false
        if (box.visibility != View.VISIBLE) return false
        return x >= box.left && x <= box.right && y >= box.top && y <= box.bottom
    }

    private fun animatorsEnabled(ctx: Context): Boolean {
        return try {
            Settings.Global.getFloat(
                ctx.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f,
            ) > 0f
        } catch (t: Throwable) {
            true
        }
    }

    private fun formatRate(rate: Float): String = "$rate\\u00D7"

    private fun pill(ctx: Context, selected: Boolean): GradientDrawable {
        val density = ctx.resources.displayMetrics.density
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 20 * density
            setColor(if (selected) 0xCC3F51B5.toInt() else 0x80000000.toInt())
        }
    }

    private fun chip(ctx: Context, label: String, density: Float): TextView {
        val tv = TextView(ctx)
        tv.text = label
        tv.textSize = 15f
        tv.setTextColor(android.graphics.Color.WHITE)
        tv.background = pill(ctx, false)
        tv.setPadding(
            (14 * density).toInt(),
            (8 * density).toInt(),
            (14 * density).toInt(),
            (8 * density).toInt(),
        )
        val lp =
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        lp.setMargins((4 * density).toInt(), 0, (4 * density).toInt(), (6 * density).toInt())
        tv.layoutParams = lp
        return tv
    }

    companion object {
        // View tag on the lock icon (instrumented tests find it by tag).
        const val LOCK_TAG = "aeron_lock_button"
    }
}
