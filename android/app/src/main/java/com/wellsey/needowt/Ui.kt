package com.wellsey.needowt

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.InputFilter
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView

/** Colours off a market stall: a red awning, day-glo price tickets and marker-pen ink. */
object Pal {
    var dark = false
        private set
    /** The accent picked for every app in Knock-Off, or 0. */
    private var picked = 0

    fun init(ctx: Context) {
        dark = (ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        picked = Suite.accent(ctx)
    }

    val bg get() = if (dark) 0xFF14121C.toInt() else 0xFFEDF0F4.toInt()
    val card get() = if (dark) 0xFF221F2D.toInt() else Color.WHITE
    val field get() = if (dark) 0xFF2B2738.toInt() else Color.WHITE
    val text get() = if (dark) 0xFFF3F1F8.toInt() else 0xFF1C1530.toInt()
    val sub get() = if (dark) 0xFFAFAABF.toInt() else 0xFF5A566B.toInt()
    val line get() = if (dark) 0xFF37334A.toInt() else 0xFFD5D9E2.toInt()
    /** The awning and main buttons: always dark enough for white lettering. */
    val red get() = if (picked != 0) Suite.tuned(picked, false) else if (dark) 0xFFB92424.toInt() else 0xFFD92B2B.toInt()
    val link get() = if (picked != 0) Suite.tuned(picked, dark) else if (dark) 0xFFFF8F85.toInt() else 0xFFB31F1F.toInt()
    val stripe get() = if (dark) 0xFFE9E6F0.toInt() else Color.WHITE
    const val GLO = 0xFFFFEB1A.toInt()
    const val INK = 0xFF1C1530.toInt()
    const val GREEN = 0xFF1E8A3C.toInt()

    private val faces = intArrayOf(0xFF7A3FF2.toInt(), 0xFF0B7285.toInt(), 0xFFB4530A.toInt(), 0xFF1E7A3A.toInt(), 0xFFC2255C.toInt(), 0xFF1864AB.toInt(), 0xFF5F3DC4.toInt(), 0xFF6B5B00.toInt())
    fun person(n: Int) = faces[Math.floorMod(n, faces.size)]
}

const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

fun Context.dp(v: Number): Int = (v.toFloat() * resources.displayMetrics.density + 0.5f).toInt()
fun lp(w: Int, h: Int, weight: Float = 0f) = LinearLayout.LayoutParams(w, h, weight)
fun LinearLayout.LayoutParams.top(v: Int) = apply { topMargin = v }
fun Context.hbox() = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
fun Context.vbox() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
fun View.pad(l: Int, t: Int, r: Int, b: Int) = setPaddingRelative(context.dp(l), context.dp(t), context.dp(r), context.dp(b))

enum class Font(val res: Int) { BODY(R.font.body), BOLD(R.font.bold), SIGN(R.font.sign), BRAND(R.font.brand) }

private val fonts = HashMap<Font, Typeface>()
fun Context.face(f: Font): Typeface = fonts.getOrPut(f) { resources.getFont(f.res) }

fun Context.label(s: CharSequence, size: Float, color: Int = Pal.text, font: Font = Font.BODY, lines: Int = 0) = TextView(this).apply {
    text = s
    textSize = size
    typeface = face(font)
    setTextColor(color)
    if (lines > 0) { maxLines = lines; ellipsize = TextUtils.TruncateAt.END }
}

fun rounded(color: Int, radius: Int, stroke: Int = 0, strokeColor: Int = 0) = GradientDrawable().apply {
    setColor(color)
    cornerRadius = radius.toFloat()
    if (stroke > 0) setStroke(stroke, strokeColor)
}

/** Touch ripple, clipped to a rounded shape. */
fun View.press(radius: Int, light: Boolean = Pal.dark, onClick: () -> Unit) {
    foreground = RippleDrawable(ColorStateList.valueOf(if (light) 0x33FFFFFF else 0x1F000000), null, rounded(Color.WHITE, radius))
    isClickable = true
    isFocusable = true
    setOnClickListener { onClick() }
}

/** Line icons on a 24-unit grid. */
class Icon(ctx: Context, private val kind: Kind, private val color: Int, width: Float = 2.3f) : View(ctx) {
    enum class Kind { NOTE, MIC, SHOP, SCAN, BOOK, POT, PLUS, BACK, GEAR, EDIT, DOWN, TICK, CLOSE, SHARE }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = width
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        this.color = this@Icon.color
    }

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    private fun Canvas.lines(vararg p: Float) {
        val path = Path().apply { moveTo(p[0], p[1]) }
        for (i in 2 until p.size step 2) path.lineTo(p[i], p[i + 1])
        drawPath(path, paint)
    }

    override fun onDraw(c: Canvas) {
        val s = minOf(width - paddingLeft - paddingRight, height - paddingTop - paddingBottom) / 24f
        c.translate((width - 24 * s) / 2, (height - 24 * s) / 2)
        c.scale(s, s)
        when (kind) {
            Kind.NOTE -> { c.lines(6f, 3.5f, 15f, 3.5f, 19f, 7.5f, 19f, 20.5f, 6f, 20.5f, 6f, 3.5f); c.lines(9.5f, 9f, 12.5f, 9f); c.lines(9.5f, 13f, 15.5f, 13f); c.lines(9.5f, 17f, 15.5f, 17f) }
            Kind.MIC -> {
                c.drawRoundRect(9f, 3.5f, 15f, 14.5f, 3f, 3f, paint)
                c.drawArc(5.5f, 5f, 18.5f, 18f, 0f, 180f, false, paint)
                c.lines(12f, 18f, 12f, 21f)
            }
            Kind.SHOP -> {
                c.lines(4f, 12f, 4f, 20f, 20f, 20f, 20f, 12f)
                c.lines(3f, 10f, 5f, 4f, 19f, 4f, 21f, 10f)
                for (x in listOf(3f, 9f, 15f)) c.drawArc(x, 7f, x + 6f, 13f, 0f, 180f, false, paint)
                c.lines(10f, 20f, 10f, 15.5f, 14f, 15.5f, 14f, 20f)
            }
            Kind.SCAN -> {
                c.lines(4f, 8f, 4f, 4f, 8f, 4f); c.lines(16f, 4f, 20f, 4f, 20f, 8f); c.lines(20f, 16f, 20f, 20f, 16f, 20f); c.lines(8f, 20f, 4f, 20f, 4f, 16f)
                for (x in listOf(8f, 12f, 16f)) c.lines(x, 8f, x, 16f)
            }
            Kind.BOOK -> { c.lines(12f, 6.5f, 8f, 5f, 4f, 5f, 4f, 18f, 8f, 18f, 12f, 19.5f, 16f, 18f, 20f, 18f, 20f, 5f, 16f, 5f, 12f, 6.5f); c.lines(12f, 6.5f, 12f, 19.5f) }
            Kind.POT -> {
                c.drawPath(Path().apply { moveTo(4f, 10f); lineTo(4f, 16f); quadTo(4f, 20f, 8f, 20f); lineTo(16f, 20f); quadTo(20f, 20f, 20f, 16f); lineTo(20f, 10f) }, paint)
                c.lines(2f, 10f, 22f, 10f); c.lines(9f, 6.5f, 9f, 4f); c.lines(14f, 6.5f, 14f, 4f)
            }
            Kind.PLUS -> { c.lines(12f, 5f, 12f, 19f); c.lines(5f, 12f, 19f, 12f) }
            Kind.BACK -> c.lines(15f, 5f, 8f, 12f, 15f, 19f)
            Kind.DOWN -> c.lines(6f, 9f, 12f, 15f, 18f, 9f)
            Kind.TICK -> c.lines(5f, 12.5f, 10f, 17.5f, 19f, 7f)
            Kind.CLOSE -> { c.lines(6f, 6f, 18f, 18f); c.lines(18f, 6f, 6f, 18f) }
            Kind.EDIT -> { c.lines(4f, 20f, 5f, 15.5f, 16f, 4.5f, 19.5f, 8f, 8.5f, 19f, 4f, 20f); c.lines(13.5f, 7f, 17f, 10.5f) }
            Kind.SHARE -> {
                c.drawCircle(9f, 7f, 4f, paint)
                c.drawPath(Path().apply { moveTo(2.5f, 20f); cubicTo(2.5f, 16f, 5.5f, 14f, 9f, 14f); cubicTo(12.5f, 14f, 15.5f, 16f, 15.5f, 20f) }, paint)
                c.lines(19f, 8f, 19f, 14f); c.lines(16f, 11f, 22f, 11f)
            }
            Kind.GEAR -> for (y in listOf(7f to 15f, 17f to 9f)) {
                c.lines(4f, y.first, y.second - 2.6f, y.first)
                c.lines(y.second + 2.6f, y.first, 20f, y.first)
                c.drawCircle(y.second, y.first, 2.6f, paint)
            }
        }
    }
}

fun Context.iconButton(kind: Icon.Kind, name: String, color: Int = Pal.text, onClick: () -> Unit) = Icon(this, kind, color).apply {
    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
    contentDescription = name
    layoutParams = lp(dp(48), dp(48))
    pad(12, 12, 12, 12)
    press(dp(24), light = color == Color.WHITE || Pal.dark, onClick = onClick)
}

class Button(ctx: Context, s: String, back: Int, private val fore: Int, border: Boolean, small: Boolean, onClick: () -> Unit) : LinearLayout(ctx) {
    private val text = ctx.label(s, if (small) 15f else 17f, fore, Font.BOLD, 2).apply { gravity = Gravity.CENTER }

    init {
        gravity = Gravity.CENTER
        val r = ctx.dp(12)
        background = rounded(back, r, if (border) ctx.dp(1.5f) else 0, Pal.line)
        minimumHeight = ctx.dp(if (small) 44 else 52)
        pad(if (small) 14 else 18, 6, if (small) 14 else 18, 6)
        addView(text)
        press(r, light = fore == Color.WHITE, onClick)
    }

    override fun getAccessibilityClassName(): CharSequence = "android.widget.Button"

    var title: String
        get() = text.text.toString()
        set(v) { text.text = v }

    /** Greyed out while it waits for an answer. */
    var busy = false
        set(v) { field = v; isEnabled = !v; alpha = if (v) 0.55f else 1f }
}

fun Context.primary(s: String, small: Boolean = false, onClick: () -> Unit) = Button(this, s, Pal.red, Color.WHITE, false, small, onClick)
fun Context.quiet(s: String, small: Boolean = false, onClick: () -> Unit) = Button(this, s, Pal.field, Pal.text, true, small, onClick)
fun Context.danger(s: String, onClick: () -> Unit) = Button(this, s, Color.TRANSPARENT, Pal.link, false, false, onClick)

fun Context.field(hint: String, value: String = "", max: Int = 120, caps: Int = InputType.TYPE_TEXT_FLAG_CAP_SENTENCES) = EditText(this).apply {
    filters = arrayOf(InputFilter.LengthFilter(max))
    setText(value)
    setSelection(text.length)
    this.hint = hint
    textSize = 18f
    typeface = face(Font.BODY)
    setTextColor(Pal.text)
    setHintTextColor(Pal.sub)
    background = rounded(Pal.field, dp(12), dp(1.5f), Pal.line)
    pad(14, 12, 14, 12)
    minHeight = dp(52)
    inputType = InputType.TYPE_CLASS_TEXT or caps
    setSingleLine()
}

/** A box for several lines. */
fun Context.area(hint: String, value: String = "", max: Int = 8000) = field(hint, value, max).apply {
    isSingleLine = false
    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE
    gravity = Gravity.TOP
    minLines = 5
    maxLines = 10
}

/** A row to choose from, with a picture. */
fun Context.choice(kind: Icon.Kind, title: String, detail: String?, go: () -> Unit) = hbox().apply {
    pad(14, 10, 12, 10)
    minimumHeight = dp(58)
    addView(Icon(context, kind, Pal.link), lp(dp(26), dp(26)))
    addView(vbox().apply {
        addView(label(title, 17f, font = Font.BOLD))
        if (detail != null) addView(label(detail, 15f, Pal.sub))
    }, lp(0, WRAP, 1f).apply { marginStart = dp(14) })
    press(0, onClick = go)
}

/** The join link as a square to scan. Always black on white, which is what cameras look for. */
class Square(ctx: Context, private val rows: List<String>) : View(ctx) {
    private val paint = Paint().apply { color = Color.BLACK }
    init { background = rounded(Color.WHITE, ctx.dp(12)); contentDescription = "QR code with the join link" }
    override fun onMeasure(w: Int, h: Int) { val s = minOf(MeasureSpec.getSize(w), context.dp(250)); setMeasuredDimension(s, s) }
    override fun onDraw(c: Canvas) {
        val edge = context.dp(16)
        // Whole pixels, so there are no hairline gaps between the blocks
        val b = (width - 2 * edge) / rows.size
        if (b < 1) return
        val from = (width - b * rows.size) / 2
        rows.forEachIndexed { y, r -> r.forEachIndexed { x, k -> if (k == '1') c.drawRect((from + x * b).toFloat(), (from + y * b).toFloat(), (from + (x + 1) * b).toFloat(), (from + (y + 1) * b).toFloat(), paint) } }
    }
}

/** A person: their initial on their colour. */
fun Context.person(p: Person, size: Int, ring: Int = 0) = label(p.name.take(p.name.offsetByCodePoints(0, 1)).uppercase(), size * 0.44f, Color.WHITE, Font.BOLD).apply {
    gravity = Gravity.CENTER
    background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Pal.person(p.colour)); if (ring != 0) setStroke(dp(2), ring) }
    layoutParams = lp(dp(size), dp(size))
    contentDescription = p.name
    // The initial has to fit its circle however big the phone's text is
    setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, size * 0.44f)
    includeFontPadding = false
}

/** A day-glo price ticket, cut by hand. */
class Ticket : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Pal.GLO }
    override fun draw(c: Canvas) {
        val w = bounds.width().toFloat(); val h = bounds.height().toFloat(); val notch = minOf(h * 0.22f, w * 0.05f + h * 0.1f)
        c.drawPath(Path().apply { moveTo(0f, h * .06f); lineTo(w, 0f); lineTo(w - notch, h / 2); lineTo(w, h); lineTo(w * .01f, h * .94f); close() }, paint)
    }
    override fun setAlpha(a: Int) { paint.alpha = a }
    override fun setColorFilter(f: ColorFilter?) { paint.colorFilter = f }
    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/** The striped edge hanging off the red sign at the top. */
class Awning(ctx: Context) : View(ctx) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }
    override fun onDraw(c: Canvas) {
        val w = context.dp(24).toFloat(); val h = height.toFloat(); val r = w / 2
        var x = 0f; var n = 0
        while (x < width) {
            paint.color = if (n++ % 2 == 0) Pal.red else Pal.stripe
            c.drawRect(x, 0f, x + w, h - r, paint)
            c.drawCircle(x + r, h - r, r, paint)
            x += w
        }
    }
}

/** A card of settings or choices. */
fun Context.cardBox() = vbox().apply { background = rounded(Pal.card, dp(12)); clipToOutline = true }
fun LinearLayout.rule() = addView(View(context).apply { setBackgroundColor(Pal.line) }, lp(MATCH, context.dp(1)))

fun Context.settingRow(title: String, detail: String?, color: Int = Pal.text, onClick: () -> Unit) = vbox().apply {
    pad(16, 10, 16, 10)
    minimumHeight = dp(58)
    gravity = Gravity.CENTER_VERTICAL
    addView(label(title, 17f, color, Font.BOLD))
    if (detail != null) addView(label(detail, 15f, Pal.sub))
    press(0, onClick = onClick)
}

fun Context.switchRow(title: String, detail: String?, on: Boolean, change: (Boolean) -> Unit) = hbox().apply {
    pad(16, 10, 12, 10)
    minimumHeight = dp(58)
    val s = Switch(context).apply { isChecked = on; isClickable = false; isFocusable = false; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
    addView(vbox().apply {
        addView(label(title, 17f, font = Font.BOLD))
        if (detail != null) addView(label(detail, 15f, Pal.sub))
    }, lp(0, WRAP, 1f))
    addView(s, lp(WRAP, WRAP).apply { marginStart = dp(12) })
    stateDescription = if (on) "On" else "Off"
    press(0) { s.isChecked = !s.isChecked; stateDescription = if (s.isChecked) "On" else "Off"; change(s.isChecked) }
}

/** A panel that comes up from the bottom. */
class Sheet(private val a: Activity, title: String) : Dialog(a, if (Pal.dark) android.R.style.Theme_Material_Dialog else android.R.style.Theme_Material_Light_Dialog) {
    val body = a.vbox().apply { pad(18, 0, 18, 18) }
    private val wrong = a.label("", 15f, Pal.link, Font.BOLD).apply { visibility = View.GONE; accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }

    init {
        requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        val r = a.dp(20).toFloat()
        setContentView(a.vbox().apply {
            background = GradientDrawable().apply { setColor(Pal.bg); cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f) }
            addView(a.hbox().apply {
                pad(18, 8, 6, 0)
                addView(a.label(title, 26f, font = Font.SIGN, lines = 2).apply { isAccessibilityHeading = true }, lp(0, WRAP, 1f))
                addView(a.iconButton(Icon.Kind.CLOSE, "Close") { dismiss() })
            })
            addView(ScrollView(a).apply { addView(body) })
        })
        window!!.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setGravity(Gravity.BOTTOM)
            setLayout(MATCH, WRAP)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            navigationBarColor = Pal.bg
        }
    }

    fun add(v: View, gap: Int = 12) = body.addView(v, lp(MATCH, WRAP).top(a.dp(gap)))
    fun words(s: String) = add(a.label(s, 16f, Pal.sub), 6)
    fun name(s: String) = add(a.label(s, 15f, Pal.sub, Font.BOLD).apply { pad(2, 0, 0, 0) }, 14)
    fun pair(l: View, r: View) = add(a.hbox().apply { addView(l, lp(0, WRAP, 1f)); addView(r, lp(0, WRAP, 1f).apply { marginStart = a.dp(10) }) })
    fun errors() = add(wrong, 8)
    fun fail(s: String?) { wrong.text = s ?: ""; wrong.visibility = if (s == null) View.GONE else View.VISIBLE }

    fun typeIn(f: EditText) {
        f.requestFocus()
        window!!.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
    }
}

fun Activity.sure(title: String, text: String, yes: String, go: (Sheet) -> Unit) = Sheet(this, title).apply {
    words(text)
    errors()
    val ok = primary(yes) { fail(null); go(this) }
    pair(quiet("Cancel") { dismiss() }, ok)
    show()
}

fun View.hideKeyboard() {
    context.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(windowToken, 0)
    clearFocus()
}

fun EditText.onDone(go: () -> Unit) {
    imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE
    var last = 0L
    setOnEditorActionListener { _, id, e ->
        // Some keyboards send the key press as well as the action, and one press should count once
        val now = android.os.SystemClock.uptimeMillis()
        if ((id == android.view.inputmethod.EditorInfo.IME_ACTION_DONE || e?.action == android.view.KeyEvent.ACTION_DOWN) && now - last > 500) { last = now; go() }
        true
    }
}
