package com.wellsey.needowt

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.LinearInterpolator
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

/**
 * The opening animation: the price ticket is slapped on, someone draws the question mark, and a tomato lands under it.
 *
 * It plays when the app is opened fresh from its icon. Coming back to the app, rotating the phone, or arriving
 * from a notification, the widget or a link skips it. So does a tap, or turning animations off on the phone.
 */
object Opening {
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("opening", Context.MODE_PRIVATE)
    fun isOn(ctx: Context): Boolean = prefs(ctx).getBoolean("on", true)
    fun setOn(ctx: Context, on: Boolean) = prefs(ctx).edit().putBoolean("on", on).apply()

    fun play(a: Activity, saved: Bundle?) {
        val fromIcon = a.intent?.action == Intent.ACTION_MAIN && a.intent.hasCategory(Intent.CATEGORY_LAUNCHER)
        if (saved != null || !fromIcon || !ValueAnimator.areAnimatorsEnabled() || !isOn(a)) return
        val root = a.window.decorView as? ViewGroup ?: return
        root.addView(OpeningView(a) { v -> v.animate().alpha(0f).setDuration(200).withEndAction { root.removeView(v) }.start() }, ViewGroup.LayoutParams(MATCH, MATCH))
    }
}

@SuppressLint("ViewConstructor")
private class OpeningView(ctx: Context, private val over: (View) -> Unit) : View(ctx) {
    private var t = 0f
    private var finished = false
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 7.4f; strokeCap = Paint.Cap.ROUND; color = Pal.INK }
    private val name = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = ctx.face(Font.BRAND); textAlign = Paint.Align.CENTER; color = Color.WHITE; textSize = 20f; textSize *= 82f / measureText("Need Owt?") }

    // The icon's own shapes, on its 108-unit grid
    private val burst = Path().apply {
        for (i in 0 until 28) {
            val a = (4 + i * 180.0 / 14 - 90) * PI / 180
            val r = if (i % 2 == 0) 32.0 else 32 * .86
            val x = (54 + r * cos(a)).toFloat(); val y = (54 + r * sin(a)).toFloat()
            if (i == 0) moveTo(x, y) else lineTo(x, y)
        }
        close()
    }
    private val hook = PathMeasure(Path().apply {
        moveTo(43.5f, 46.5f); cubicTo(43.5f, 39.5f, 48f, 35.5f, 54.3f, 35.5f); cubicTo(60.8f, 35.5f, 65f, 39.4f, 65f, 44.8f); cubicTo(65f, 51.8f, 54.6f, 52f, 54.6f, 59.2f)
    }, false)
    private val drawn = Path()
    private val tomato = Path().apply {
        moveTo(54.6f, 65.4f); cubicTo(57.6f, 64.3f, 60.6f, 66.3f, 60.6f, 69.8f); cubicTo(60.6f, 73.4f, 58f, 75.9f, 54.6f, 75.9f)
        cubicTo(51.2f, 75.9f, 48.6f, 73.4f, 48.6f, 69.8f); cubicTo(48.6f, 66.3f, 51.6f, 64.3f, 54.6f, 65.4f); close()
    }
    private val leaf = Path().apply {
        floatArrayOf(54.6f, 67.6f, 51.4f, 66.4f, 53.4f, 65.2f, 52.6f, 63.2f, 54.6f, 64.2f, 56.6f, 63.2f, 55.8f, 65.2f, 57.8f, 66.4f).let { p ->
            moveTo(p[0], p[1]); for (i in 2 until p.size step 2) lineTo(p[i], p[i + 1])
        }
        close()
    }

    private val clock = ValueAnimator.ofFloat(0f, 1.75f).apply {
        duration = 1750
        interpolator = LinearInterpolator()
        addUpdateListener { t = it.animatedValue as Float; invalidate(); if (t >= 1.75f) leave() }
    }

    init {
        setBackgroundColor(0xFFD92B2B.toInt())
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); clock.start() }
    override fun onDetachedFromWindow() { clock.cancel(); super.onDetachedFromWindow() }

    private fun leave() { if (!finished) { finished = true; over(this) } }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean { if (e.action == MotionEvent.ACTION_DOWN) leave(); return true }

    /** How far through the stretch from [a] to [b], 0 to 1. */
    private fun part(a: Float, b: Float) = ((t - a) / (b - a)).coerceIn(0f, 1f)

    override fun onDraw(c: Canvas) {
        val s = minOf(width, height) / 108f
        c.translate(width / 2f, height * 0.44f)
        c.scale(s, s)
        c.translate(-54f, -54f)
        // Slapped on: comes in big and crooked, overshoots, settles
        val on = part(0f, .16f)
        val settle = if (t > .16f) exp(-(t - .16f) * 9f) * cos((t - .16f) * 26f) else 1f
        val size = if (on < 1f) 2.4f - 1.45f * on * on else 1f - .05f * settle
        c.save()
        c.rotate(if (on < 1f) -26f * (1 - on) - 5f * on else -5f * settle, 54f, 54f)
        c.scale(size, size, 54f, 54f)
        fill.color = Pal.GLO
        fill.alpha = (255 * part(0f, .08f)).toInt()
        c.drawPath(burst, fill)
        val ink = part(.34f, .74f).let { it * it * (3 - 2 * it) }
        if (ink > 0f) { drawn.reset(); hook.getSegment(0f, hook.length * ink, drawn, true); c.drawPath(drawn, pen) }
        if (t > .74f) {
            // Drops, bounces twice, squashing a bit each time it lands
            val b = part(.74f, 1.24f)
            val high = when { b < .42f -> 70f * (1 - (b / .42f) * (b / .42f)); b < .78f -> 9f * (1 - ((b - .6f) / .18f).let { it * it }); else -> 2.2f * (1 - ((b - .89f) / .11f).let { it * it }) }.coerceAtLeast(0f)
            val hit = listOf(.42f to .22f, .78f to .1f).fold(0f) { a, (at, by) -> a + by * (1 - abs(b - at) / .07f).coerceAtLeast(0f) }
            c.save()
            c.translate(0f, -high)
            c.scale(1f + hit, 1f - hit, 54.6f, 75.9f)
            fill.color = 0xFFD92B2B.toInt(); c.drawPath(tomato, fill)
            fill.color = Pal.GREEN; c.drawPath(leaf, fill)
            c.restore()
        }
        c.restore()
        val up = 1 - (1 - part(1.0f, 1.3f)).let { it * it * it }
        name.alpha = (255 * up).toInt()
        c.drawText("Need Owt?", 54f, 112f + 7f * (1 - up), name)
    }
}
