package com.wellsey.needowt

import android.animation.ValueAnimator
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.view.View
import android.view.ViewGroup
import android.view.animation.LinearInterpolator
import java.time.LocalDate
import kotlin.math.PI
import kotlin.math.sin

/** Seasonal looks (Christmas for now): Auto from 1 December to 6 January, Off, or Preview to see it now. */
object Seasonal {
    enum class Mode(val label: String) { AUTO("Auto"), OFF("Off"), PREVIEW("Preview") }

    private const val PREFS = "seasonal"

    fun mode(ctx: Context): Mode {
        val v = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("mode", null)
        return Mode.entries.firstOrNull { it.name == v } ?: Mode.AUTO
    }

    fun set(ctx: Context, m: Mode) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("mode", m.name).apply()

    fun christmasDates(d: LocalDate = LocalDate.now()) =
        (d.monthValue == 12) || (d.monthValue == 1 && d.dayOfMonth <= 6)

    fun christmas(ctx: Context) = when (mode(ctx)) {
        Mode.OFF -> false
        Mode.PREVIEW -> true
        Mode.AUTO -> christmasDates()
    }

    /** Puts the snow and fairy lights over [activity] while Christmas is on (and takes them off when it isn't). */
    fun attach(activity: Activity, snow: Int = Color.WHITE) {
        val root = activity.window.decorView as ViewGroup
        val old = root.findViewWithTag<View>("seasonal")
        val on = christmas(activity)
        if (old != null && !on) root.removeView(old)
        if (old == null && on) root.addView(SnowView(activity, snow).apply { tag = "seasonal" },
            ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    /** Asks Auto / Off / Preview, then calls [done]. */
    fun choose(activity: Activity, done: () -> Unit) {
        val cur = mode(activity)
        AlertDialog.Builder(activity)
            .setTitle("Seasonal looks")
            .setSingleChoiceItems(Mode.entries.map { it.label }.toTypedArray(), cur.ordinal) { d, which ->
                set(activity, Mode.entries[which]); d.dismiss(); done()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    const val BLURB = "Snow and fairy lights from 1 December to 6 January. Preview shows them now."
}

/** Falling snow and a string of twinkling fairy lights along the top. Doesn't take touches. */
class SnowView(ctx: Context, private val snowColour: Int) : View(ctx) {
    private val flakes = List(42) { i ->
        val r = java.util.Random(i * 7919L)
        floatArrayOf(r.nextFloat(), r.nextFloat(), 1.5f + r.nextFloat() * 3f, 0.4f + r.nextFloat() * 0.6f, r.nextFloat() * 6.28f)
    }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val wire = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2f; color = 0x99335544.toInt() }
    private val bulbs = intArrayOf(0xFFE0303F.toInt(), 0xFFF5C451.toInt(), 0xFF3BB273.toInt(), 0xFF4FA3F7.toInt())
    private var t = 0f
    private val anim = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 14000; repeatCount = ValueAnimator.INFINITE; interpolator = LinearInterpolator()
        addUpdateListener { t = it.animatedValue as Float; invalidate() }
    }

    init { isClickable = false; isFocusable = false; importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); anim.start() }
    override fun onDetachedFromWindow() { anim.cancel(); super.onDetachedFromWindow() }
    override fun onTouchEvent(event: android.view.MotionEvent?) = false

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat(); val d = resources.displayMetrics.density
        for (f in flakes) {
            val y = ((f[1] + t * f[3] * 2f) % 1f) * (h + 20f) - 10f
            val x = f[0] * w + sin(t * 6.28f * 3 + f[4]) * 14f * d
            paint.color = snowColour; paint.alpha = (110 + 120 * f[3]).toInt().coerceAtMost(230)
            c.drawCircle(x, y, f[2] * d, paint)
        }
        val insetTop = rootWindowInsets?.systemWindowInsetTop?.toFloat() ?: (24f * d)
        val top = insetTop + 2f * d
        val sag = 10f * d
        val path = Path().apply {
            moveTo(0f, top)
            var x = 0f; val step = w / 6f
            while (x < w) { quadTo(x + step / 2, top + sag, x + step, top); x += step }
        }
        c.drawPath(path, wire)
        for (i in 0 until 12) {
            val x = (i + 0.5f) * w / 12f
            val u = ((x % (w / 6f)) / (w / 6f))
            val y = top + sag * 4f * u * (1f - u) * 0.5f + 4f * d
            val tw = 0.55f + 0.45f * sin(t * 2f * PI.toFloat() * 7f + i * 1.3f)
            paint.color = bulbs[i % bulbs.size]; paint.alpha = (90 * tw).toInt()
            c.drawCircle(x, y, 7f * d, paint)
            paint.alpha = (255 * (0.6f + 0.4f * tw)).toInt()
            c.drawCircle(x, y, 3.6f * d, paint)
        }
    }
}
