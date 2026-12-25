package com.aeron.browser.browser

import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.aeron.browser.R

// Fullscreen video UX chips (v0.7.2 PR3): a playback-speed button (opens
// a row of rate options above it) and an orientation-lock toggle, pinned
// bottom-end of the fullscreen container. Pure rendering — taps route out
// through callbacks and Rust owns the snapped rate + locked axis;
// [refresh] repaints from the manager's mirrors of the last Rust decision.
class VideoUxOverlay(
    private val speeds: List<Float>,
    private val onSpeedClick: (Float) -> Unit,
    private val onLockClick: () -> Unit,
) {
    private var root: LinearLayout? = null
    private var speedRow: LinearLayout? = null
    private var speedButton: TextView? = null
    private var lockButton: TextView? = null
    private var currentSpeed: Float = 1.0f
    private var locked: Boolean = false

    fun attachTo(container: FrameLayout) {
        detach()
        val ctx = container.context
        val density = ctx.resources.displayMetrics.density
        val rootBox =
            LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.END
            }
        val row =
            LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END
                visibility = View.GONE
            }
        for (rate in speeds) {
            val chip = chip(ctx, formatRate(rate), density)
            chip.setOnClickListener {
                onSpeedClick(rate)
                row.visibility = View.GONE
            }
            row.addView(chip)
        }
        speedRow = row
        val buttons =
            LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END
            }
        val speedBtn = chip(ctx, formatRate(currentSpeed), density)
        speedBtn.contentDescription = ctx.getString(R.string.video_speed)
        speedBtn.setOnClickListener {
            row.visibility =
                if (row.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }
        speedButton = speedBtn
        val lockBtn = chip(ctx, lockGlyph(), density)
        lockBtn.contentDescription =
            ctx.getString(
                if (locked) R.string.video_unlock_orientation else R.string.video_lock_orientation,
            )
        lockBtn.setOnClickListener { onLockClick() }
        lockButton = lockBtn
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
        lp.setMargins(
            (12 * density).toInt(),
            0,
            (12 * density).toInt(),
            (24 * density).toInt(),
        )
        container.addView(rootBox, lp)
        refresh(currentSpeed, locked)
    }

    fun detach() {
        val box = root
        if (box != null) (box.parent as? ViewGroup)?.removeView(box)
        root = null
        speedRow = null
        speedButton = null
        lockButton = null
    }

    // Repaint from the latest Rust decision (rate + lock state).
    fun refresh(speed: Float, isLocked: Boolean) {
        currentSpeed = speed
        locked = isLocked
        speedButton?.text = formatRate(speed)
        val lock = lockButton
        lock?.text = lockGlyph()
        lock?.contentDescription =
            lock?.context?.getString(
                if (isLocked) R.string.video_unlock_orientation else R.string.video_lock_orientation,
            )
        val row = speedRow ?: return
        for (i in 0 until row.childCount) {
            val option = row.getChildAt(i) as? TextView ?: continue
            val selected = option.text.toString() == formatRate(speed)
            option.background = pill(option.context, selected)
        }
    }

    private fun lockGlyph(): String = if (locked) "🔒" else "🔓"

    private fun formatRate(rate: Float): String = "$rate\u00D7"

    private fun pill(ctx: android.content.Context, selected: Boolean): GradientDrawable {
        val density = ctx.resources.displayMetrics.density
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 20 * density
            setColor(if (selected) 0xCC3F51B5.toInt() else 0x80000000.toInt())
        }
    }

    private fun chip(
        ctx: android.content.Context,
        label: String,
        density: Float,
    ): TextView {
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
}
