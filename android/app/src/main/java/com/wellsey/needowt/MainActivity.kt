package com.wellsey.needowt

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Paint
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import org.json.JSONObject

/** The list. */
class MainActivity : Activity() {
    private lateinit var bar: LinearLayout
    private lateinit var offline: View
    private lateinit var rows: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var foot: View
    private lateinit var chips: LinearLayout
    private lateinit var chipBox: View
    private lateinit var input: EditText
    private lateinit var snack: LinearLayout
    private val hush = Runnable { snack.visibility = View.GONE }
    private val watch: () -> Unit = { draw() }

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        Store.init(this)
        if (!Store.signedIn) { join(); return }
        build()
        Opening.play(this, saved)
        if (saved == null) take(intent)
    }

    override fun onNewIntent(i: Intent) { super.onNewIntent(i); setIntent(i); if (Store.signedIn) take(i) }

    private fun join() {
        // Coming from the icon, the join screen plays the opening animation, so it's told how the app was opened
        startActivity(Intent(this, JoinActivity::class.java).setAction(intent.action).apply { intent.categories?.forEach { addCategory(it) } })
        finish()
    }

    private fun take(i: Intent) {
        i.getStringExtra("list")?.let { Store.prefs.list = it }
        if (i.getBooleanExtra("add", false)) input.postDelayed({
            input.requestFocus()
            getSystemService(InputMethodManager::class.java).showSoftInput(input, 0)
        }, 250)
    }

    override fun onResume() {
        super.onResume()
        if (!Store.signedIn) { if (!isFinishing) join(); return }
        Store.showing = true
        Store.watch(watch)
        if (Store.prefs.awake) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        Seasonal.attach(this, if (Pal.dark) Color.WHITE else 0xFF8DB8E8.toInt())
        Live.want("screen", true)
        Jobs.start(this)
        Store.sync()
        draw()
    }

    override fun onPause() {
        Store.showing = false
        Store.unwatch(watch)
        Live.want("screen", false)
        ListWidget.refresh(this)
        super.onPause()
    }

    private fun build() {
        Pal.init(this)
        window.statusBarColor = Pal.red
        window.decorView.windowInsetsController?.setSystemBarsAppearance(0, android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS)
        bar = hbox().apply { pad(16, 4, 4, 0); minimumHeight = dp(60) }
        offline = label("No connection. Changes are saved and will be sent when it's back.", 15f, Color.WHITE).apply { setBackgroundColor(Pal.INK); gravity = Gravity.CENTER; pad(12, 5, 12, 5) }
        rows = vbox().apply { pad(12, 32, 12, 24) }
        scroll = ScrollView(this).apply { addView(rows); isFillViewport = true }
        chips = hbox().apply { pad(12, 0, 4, 0) }
        chipBox = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(chips) }
        input = field("Need owt?", max = 2000).apply {
            onDone { add() }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) = drawChips()
            })
        }
        foot = vbox().apply {
            setBackgroundColor(Pal.bg)
            rule()
            addView(chipBox, lp(MATCH, WRAP).top(dp(8)))
            addView(hbox().apply {
                pad(12, 8, 12, 10)
                addView(input, lp(0, WRAP, 1f))
                addView(primary("Add") { add() }, lp(WRAP, WRAP).apply { marginStart = dp(8) })
            })
        }
        snack = hbox().apply { background = rounded(Pal.INK, dp(12), dp(1), 0x40FFFFFF); elevation = dp(6).toFloat(); pad(16, 4, 6, 4); minimumHeight = dp(50); visibility = View.GONE; accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
        setContentView(vbox().apply {
            setBackgroundColor(Pal.bg)
            addView(offline, lp(MATCH, WRAP))
            addView(bar.apply { setBackgroundColor(Pal.red) }, lp(MATCH, WRAP))
            addView(FrameLayout(context).apply {
                addView(scroll, FrameLayout.LayoutParams(MATCH, MATCH))
                addView(Awning(context), FrameLayout.LayoutParams(MATCH, dp(18)))
                addView(snack, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { setMargins(dp(16), 0, dp(16), dp(12)) })
            }, lp(MATCH, 0, 1f))
            addView(foot, lp(MATCH, WRAP))
        })
    }

    /** A line at the bottom that goes away by itself, with an undo if there's something to undo. */
    private fun say(s: String, undo: (() -> Unit)? = null) {
        snack.removeAllViews()
        snack.addView(label(s, 16f, Color.WHITE), LinearLayout.LayoutParams(WRAP, WRAP, 1f).apply { marginEnd = dp(10) })
        if (undo != null) snack.addView(label("Undo", 16f, Pal.GLO, Font.BOLD).apply {
            gravity = Gravity.CENTER; pad(12, 0, 12, 0); minHeight = dp(44)
            press(dp(8), light = true) { hush.run(); undo() }
        })
        snack.visibility = View.VISIBLE
        snack.removeCallbacks(hush)
        snack.postDelayed(hush, if (undo != null) 6000 else 3000)
    }

    // ---------- adding ----------

    private fun add(text: String = input.text.toString()) {
        val l = Store.current ?: return
        if (text.isBlank()) return
        val a = Adding(l, text, Store.aisles, Store::newId)
        input.setText("")
        Store.change(a.ops)
        a.say?.let { say(it) }
        if (a.ops.isNotEmpty()) askToNotify(l)
    }

    /** Only once there's someone who could add something, so it makes sense. */
    private fun askToNotify(l: ShopList) {
        if (Build.VERSION.SDK_INT < 33 || !l.shared || Store.prefs.asked || !Store.prefs.alerts) return
        Store.prefs.asked = true
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
    }

    private fun drawChips() {
        val l = Store.current ?: return
        val typed = input.text.toString()
        val found = l.suggest(typed.substringAfterLast(','))
        chipBox.visibility = if (found.isEmpty()) View.GONE else View.VISIBLE
        chips.removeAllViews()
        if (typed.isBlank() && found.isNotEmpty()) chips.addView(label("The usual:", 15f, Pal.sub), lp(WRAP, WRAP).apply { marginEnd = dp(8) })
        for (p in found) chips.addView(hbox().apply {
            background = rounded(Pal.card, dp(10), dp(1), Pal.line)
            minimumHeight = dp(44)
            pad(9, 0, 13, 0)
            addView(Icon(context, Icon.Kind.PLUS, Pal.link, 3f), lp(dp(17), dp(17)).apply { marginEnd = dp(5) })
            addView(label(p.name, 16f, font = Font.BOLD, lines = 1))
            contentDescription = "Add ${p.name}"
            press(dp(10)) { add(if (typed.contains(',')) typed.substringBeforeLast(',') + "," + p.name else p.name) }
        }, lp(WRAP, WRAP).apply { marginEnd = dp(8) })
        (chipBox as HorizontalScrollView).scrollTo(0, 0)
    }

    // ---------- the list ----------

    private fun draw() {
        if (!Store.signedIn) { if (!isFinishing) join(); return }
        val state = Store.state
        val l = Store.current
        // The fairy lights hang over the top of it at Christmas
        offline.pad(12, if (Seasonal.christmas(this)) 18 else 5, 12, 5)
        offline.visibility = if (Store.online) View.GONE else View.VISIBLE
        window.statusBarColor = if (Store.online) Pal.red else Pal.INK
        foot.visibility = if (l == null) View.GONE else View.VISIBLE
        bar.removeAllViews()
        rows.removeAllViews()
        bar.addView(hbox().apply {
            addView(label(l?.name ?: "Need Owt?", 30f, Color.WHITE, Font.SIGN, 1), LinearLayout.LayoutParams(WRAP, WRAP, 1f))
            if (l != null) {
                addView(Icon(context, Icon.Kind.DOWN, Color.WHITE), lp(dp(24), dp(24)).apply { marginStart = dp(4) })
                contentDescription = "${l.name}. Switch list"
                press(dp(8), light = true) { pickList() }
            }
            minimumHeight = dp(48)
        }, LinearLayout.LayoutParams(WRAP, WRAP))
        bar.addView(View(this), lp(0, 1, 1f))
        if (l != null && l.shared) bar.addView(hbox().apply {
            pad(8, 8, 8, 8)
            l.members.take(4).forEachIndexed { i, p -> addView(person(p, 32, Pal.red), lp(dp(32), dp(32)).apply { if (i > 0) marginStart = -dp(9) }) }
            contentDescription = "Shared with ${l.members.size} people"
            press(dp(24), light = true) { share() }
        }, lp(WRAP, WRAP)) else if (l != null) bar.addView(iconButton(Icon.Kind.SHARE, "Share this list", Color.WHITE) { share() })
        bar.addView(iconButton(Icon.Kind.GEAR, "Settings", Color.WHITE) { startActivity(Intent(this, SettingsActivity::class.java)) })

        if (state == null) return empty("One moment", "Getting your lists.")
        if (l == null) {
            empty("Start a list", "Make your own, or join someone else's with their code.")
            rows.addView(hbox().apply {
                addView(primary("New list") { nameList(null) }, lp(0, WRAP, 1f))
                addView(quiet("Join a list") { joinList() }, lp(0, WRAP, 1f).apply { marginStart = dp(10) })
            }, lp(MATCH, WRAP).top(dp(18)))
            return
        }
        if (Store.showing) Alerts.clear(this, l.id)
        val open = l.open
        val done = l.done
        if (open.isEmpty()) {
            if (done.isEmpty()) empty("Need owt?", "Add things below. Try \"2 pints of milk, eggs, bread\" to add several at once.")
            else empty("That's the lot", "Everything's in the trolley.")
        }
        if (Store.prefs.sorted) for ((a, items) in l.byAisle(Store.aisles)) {
            rows.addView(label(a.name, 20f, Pal.INK, Font.SIGN).apply { background = Ticket(); pad(13, 4, 17, 4); isAccessibilityHeading = true }, lp(WRAP, WRAP).apply { marginStart = dp(2); bottomMargin = dp(6) })
            rows.addView(card(state, l, items), lp(MATCH, WRAP).apply { bottomMargin = dp(18) })
        } else if (open.isNotEmpty()) rows.addView(card(state, l, open), lp(MATCH, WRAP))
        if (done.isNotEmpty()) {
            rows.addView(hbox().apply {
                addView(label("In the trolley (${done.size})", 22f, font = Font.SIGN).apply { isAccessibilityHeading = true }, lp(0, WRAP, 1f))
                addView(quiet("Clear", small = true) {
                    Store.change(done.map { Store.op(l.id, it.id, "gone" to true) })
                    say(if (done.size == 1) "Cleared 1 thing." else "Cleared ${done.size} things.") { Store.change(done.map { Store.op(l.id, it.id, "gone" to false) }) }
                })
            }, lp(MATCH, WRAP).apply { topMargin = dp(8); bottomMargin = dp(6); marginStart = dp(4) })
            rows.addView(card(state, l, done), lp(MATCH, WRAP))
        }
        drawChips()
    }

    private fun empty(title: String, text: String) {
        rows.addView(ImageView(this).apply { setImageResource(R.mipmap.ic_launcher); importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }, lp(dp(96), dp(96)).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = dp(40); bottomMargin = dp(12) })
        rows.addView(label(title, 30f, font = Font.SIGN).apply { gravity = Gravity.CENTER }, lp(MATCH, WRAP))
        rows.addView(label(text, 17f, Pal.sub).apply { gravity = Gravity.CENTER; pad(24, 4, 24, 0) }, lp(MATCH, WRAP))
    }

    private fun card(state: State, l: ShopList, items: List<Item>) = cardBox().apply { items.forEachIndexed { n, i -> if (n > 0) rule(); addView(row(state, l, i), lp(MATCH, WRAP)) } }

    private fun row(state: State, l: ShopList, i: Item) = hbox().apply {
        minimumHeight = dp(58)
        addView(hbox().apply {
            pad(14, 9, 4, 9)
            minimumHeight = dp(58)
            addView(FrameLayout(context).apply {
                background = if (i.done) rounded(Pal.GREEN, dp(14)) else rounded(Color.TRANSPARENT, dp(14), dp(2.5f), Pal.sub)
                if (i.done) addView(Icon(context, Icon.Kind.TICK, Color.WHITE, 3.4f), FrameLayout.LayoutParams(dp(19), dp(19), Gravity.CENTER))
            }, lp(dp(28), dp(28)))
            addView(vbox().apply {
                addView(label(i.name, 19f, if (i.done) Pal.sub else Pal.text, if (i.done) Font.BODY else Font.BOLD).apply { if (i.done) paintFlags = paintFlags or Paint.STRIKE_THRU_TEXT_FLAG })
                if (i.note.isNotEmpty()) addView(label(i.note, 15f, Pal.sub))
            }, lp(0, WRAP, 1f).apply { marginStart = dp(13) })
            if (i.qty.isNotEmpty()) addView(label(i.qty, 17f, font = Font.BOLD, lines = 2).apply { maxWidth = dp(130) }, lp(WRAP, WRAP).apply { marginStart = dp(8) })
            val who = l.members.firstOrNull { it.id == if (i.done) i.doneBy else i.by }?.takeIf { l.shared && it.id != state.me.id }
            if (who != null) addView(person(who, 24), lp(dp(24), dp(24)).apply { marginStart = dp(10) })
            contentDescription = listOfNotNull(i.name, i.qty.ifEmpty { null }, i.note.ifEmpty { null }, who?.let { (if (i.done) "ticked by " else "added by ") + it.name }).joinToString(", ")
            stateDescription = if (i.done) "Ticked" else "Not ticked"
            press(0) {
                performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                Store.set(l.id, i.id, "done" to !i.done)
            }
            setOnLongClickListener { edit(l, i); true }
        }, lp(0, WRAP, 1f))
        addView(iconButton(Icon.Kind.EDIT, "Edit ${i.name}", Pal.sub) { edit(l, i) })
    }

    // ---------- panels ----------

    private fun edit(l: ShopList, i: Item) = Sheet(this, "Edit").apply {
        val name = field("What", i.name)
        val qty = field("Any", i.qty, 40)
        val note = field("Brand, size, who it's for…", i.note, 500)
        var aisle = Store.aisles.known(i.aisle)
        name("What"); add(name, 5)
        name("How much"); add(qty, 5)
        name("Note"); add(note, 5)
        name("Aisle")
        lateinit var pick: Button
        fun aisleName() = Store.aisles.all.first { it.id == aisle }.name
        val box = vbox()
        fun drawPick() {
            box.removeAllViews()
            pick = quiet(aisleName()) {
                android.app.AlertDialog.Builder(this@MainActivity).setTitle("Aisle")
                    .setSingleChoiceItems(Store.aisles.all.map { it.name }.toTypedArray(), Store.aisles.all.indexOfFirst { it.id == aisle }) { d, n -> aisle = Store.aisles.all[n].id; d.dismiss(); drawPick() }
                    .setNegativeButton("Cancel", null).show()
            }
            box.addView(pick, lp(MATCH, WRAP))
        }
        drawPick()
        add(box, 5)
        fun save() {
            val f = ArrayList<Pair<String, Any>>()
            name.text.toString().trim().let { if (it.isNotEmpty() && it != i.name) f += "name" to it }
            qty.text.toString().trim().let { if (it != i.qty) f += "qty" to it }
            note.text.toString().trim().let { if (it != i.note) f += "note" to it }
            // Moving something is remembered for next time
            if (aisle != i.aisle) { f += "aisle" to aisle; f += "learn" to true }
            if (f.isNotEmpty()) Store.set(l.id, i.id, *f.toTypedArray())
            dismiss()
        }
        listOf(name, qty, note).forEach { it.onDone { save() } }
        add(primary("Save") { save() }, 18)
        add(danger("Remove from the list") {
            dismiss()
            Store.set(l.id, i.id, "gone" to true)
            say("Removed ${i.name}.") { Store.set(l.id, i.id, "gone" to false) }
        }, 4)
        show()
    }

    private fun pickList() = Sheet(this, "Your lists").apply {
        val state = Store.state ?: return@apply
        val now = Store.current
        add(cardBox().apply {
            state.lists.forEachIndexed { n, l ->
                if (n > 0) rule()
                val others = l.members.filter { it.id != state.me.id }.joinToString(", ") { it.name }
                val left = l.open.size
                addView(settingRow(l.name, (if (left == 0) "Nothing to get" else "$left to get") + if (others.isEmpty()) "" else " · with $others", if (l.id == now?.id) Pal.link else Pal.text) {
                    dismiss(); Store.prefs.list = l.id; input.setText(""); draw(); scroll.scrollTo(0, 0); ListWidget.refresh(this@MainActivity)
                }.apply { isSelected = l.id == now?.id }, lp(MATCH, WRAP))
            }
        })
        pair(primary("New list") { dismiss(); nameList(null) }, quiet("Join a list") { dismiss(); joinList() })
        show()
    }

    /** One box, one button, and an answer from the server. */
    private fun askFor(title: String, hint: String, value: String, max: Int, caps: Int, button: String, send: (String, (JSONObject?, String?) -> Unit) -> Unit) = Sheet(this, title).apply {
        val f = field(hint, value, max, caps)
        add(f)
        errors()
        lateinit var b: Button
        fun go() { if (b.busy) return; b.busy = true; fail(null); send(f.text.toString()) { _, e -> b.busy = false; if (e == null) dismiss() else fail(e) } }
        b = primary(button) { go() }
        f.onDone { go() }
        add(b)
        typeIn(f)
        show()
    }

    private fun nameList(l: ShopList?) = askFor(if (l == null) "New list" else "Rename list", "Big shop", l?.name ?: "", 60, InputType.TYPE_TEXT_FLAG_CAP_SENTENCES, if (l == null) "Make the list" else "Save") { s, done ->
        Store.ask("POST", if (l == null) "/api/lists" else "/api/lists/${l.id}", JSONObject().put("name", s), done)
    }

    private fun joinList() = askFor("Join a list", "ABCD-EFGH", "", 40, InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS, "Join") { s, done ->
        Store.ask("POST", "/api/join", JSONObject().put("code", s), done)
    }

    private fun share() = Sheet(this, Store.current?.name ?: "").apply {
        val l = Store.current ?: return@apply
        val me = Store.state?.me ?: return@apply
        val mine = l.owner == me.id
        fun then(s: Sheet) = { _: JSONObject?, e: String? -> if (e == null) { s.dismiss(); dismiss() } else s.fail(e) }
        add(cardBox().apply {
            l.members.forEachIndexed { n, p ->
                if (n > 0) rule()
                addView(hbox().apply {
                    pad(14, 6, 4, 6)
                    minimumHeight = dp(58)
                    addView(person(p, 32))
                    addView(vbox().apply {
                        addView(label(if (p.id == me.id) "${p.name} (you)" else p.name, 17f, font = Font.BOLD))
                        if (p.id == l.owner) addView(label("Owner", 14f, Pal.sub))
                    }, lp(0, WRAP, 1f).apply { marginStart = dp(12) })
                    if (mine && p.id != me.id) addView(iconButton(Icon.Kind.CLOSE, "Remove ${p.name}", Pal.sub) {
                        sure("Remove ${p.name}?", "They'll stop seeing this list, and old invite codes for it will stop working.", "Remove") { s -> Store.ask("DELETE", "/api/lists/${l.id}/members/${p.id}", null, then(s)) }
                    })
                }, lp(MATCH, WRAP))
            }
        })
        val spot = vbox()
        lateinit var invite: Button
        invite = primary("Invite someone") {
            invite.busy = true; fail(null)
            Store.ask("POST", "/api/lists/${l.id}/invite", JSONObject()) { o, e ->
                invite.busy = false
                if (o == null) return@ask fail(e)
                val code = o.getString("code")
                spot.removeAllViews()
                spot.addView(codeTicket(code), lp(MATCH, WRAP))
                spot.addView(label("Works for a week, for anyone you give it to.", 16f, Pal.sub).apply { pad(2, 8, 0, 10) })
                spot.addView(primary("Send the invite") {
                    val text = "Join my shopping list \"${l.name}\" on Need Owt?: ${Store.prefs.server}/join#$code"
                    startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), "Send the invite"))
                }, lp(MATCH, WRAP))
            }
        }
        spot.addView(invite, lp(MATCH, WRAP))
        add(spot, 14)
        errors()
        val rename = quiet("Rename") { dismiss(); nameList(l) }
        if (mine && !l.shared) add(rename) else pair(rename, quiet("Leave") {
            sure("Leave ${l.name}?", "It'll stay there for everyone else.", "Leave") { s -> Store.ask("POST", "/api/lists/${l.id}/leave", JSONObject(), then(s)) }
        })
        if (mine) add(danger("Delete list") {
            sure("Delete ${l.name}?", if (l.shared) "It'll go for everyone on it, and can't be brought back." else "It can't be brought back.", "Delete list") { s -> Store.ask("DELETE", "/api/lists/${l.id}", null, then(s)) }
        }, 4)
        show()
    }

    companion object {
        fun show(ctx: Context, list: String?, add: Boolean = false): Intent = Intent(ctx, MainActivity::class.java)
            .setAction("com.wellsey.needowt.SHOW").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP).putExtra("list", list).putExtra("add", add)
    }
}

/** A code, big enough to read across the kitchen. */
fun Context.codeTicket(code: String) = label(code, 42f, Pal.INK, Font.SIGN).apply {
    background = Ticket()
    gravity = Gravity.CENTER
    letterSpacing = 0.06f
    pad(8, 16, 12, 14)
    setTextIsSelectable(true)
}
