package com.wellsey.needowt

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Paint
import android.os.Build
import android.os.Bundle
import android.speech.RecognizerIntent
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import org.json.JSONArray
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
    private lateinit var mic: View
    private lateinit var go: View
    private var shownTrip = false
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
        if (i.action == Intent.ACTION_SEND) i.getStringExtra(Intent.EXTRA_TEXT)?.let { shared -> window.decorView.post { from(shared) } }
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
        if (Store.prefs.awake || Store.state?.myTrip != null) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        Seasonal.attach(this, if (Pal.dark) Color.WHITE else 0xFF8DB8E8.toInt())
        Live.want("screen", true)
        Jobs.start(this)
        Store.sync()
        Updates.glance(this) { if (!isFinishing && !isDestroyed) draw() }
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
                override fun afterTextChanged(s: Editable?) { drawChips(); micOrAdd() }
            })
        }
        foot = vbox().apply {
            setBackgroundColor(Pal.bg)
            rule()
            addView(chipBox, lp(MATCH, WRAP).top(dp(8)))
            addView(hbox().apply {
                pad(4, 8, 12, 10)
                addView(iconButton(Icon.Kind.PLUS, "More ways to add", Pal.link) { more() })
                addView(input, lp(0, WRAP, 1f).apply { marginStart = dp(2) })
                mic = Icon(context, Icon.Kind.MIC, Color.WHITE).apply {
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
                    contentDescription = "Say what you need"
                    background = rounded(Pal.red, dp(12))
                    pad(14, 13, 14, 13)
                    press(dp(12), light = true) { listen() }
                }
                addView(mic, lp(dp(58), dp(52)).apply { marginStart = dp(8) })
                go = primary("Add") { add() }
                addView(go, lp(WRAP, WRAP).apply { marginStart = dp(8) })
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
        snack.postDelayed(hush, if (undo != null) 10_000 else 3000)
    }

    // ---------- adding ----------

    /** The microphone gives way to Add as soon as there's something typed. */
    private fun micOrAdd() {
        val typed = input.text.isNotBlank()
        mic.visibility = if (typed) View.GONE else View.VISIBLE
        go.visibility = if (typed) View.VISIBLE else View.GONE
    }

    private fun listen() = try {
        startActivityForResult(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-GB").putExtra(RecognizerIntent.EXTRA_PROMPT, "What do you need?"), HEARD)
    } catch (e: ActivityNotFoundException) { say("This phone has no speech app. Install or turn on the Google app to use this.") }

    override fun onActivityResult(ask: Int, result: Int, data: Intent?) {
        super.onActivityResult(ask, result, data)
        if (result != RESULT_OK || !Store.signedIn) return
        when (ask) {
            HEARD -> data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let {
                input.setText(Store.reader.spoken(it))
                input.setSelection(input.text.length)
                say("Check it, then press Add.")
            }
            SCANNED -> data?.getStringExtra("code")?.let(::found)
        }
    }

    private fun scan() = startActivityForResult(ScanActivity.ask(this), SCANNED)

    private fun more() = Sheet(this, "More ways to add").apply {
        add(cardBox().apply {
            addView(choice(Icon.Kind.SCAN, "Scan a barcode", "Off the empty packet, before you bin it") { dismiss(); scan() }, lp(MATCH, WRAP)); rule()
            addView(choice(Icon.Kind.BOOK, "From a recipe or message", "Paste a link or some text, or share it here from another app") { dismiss(); paste() }, lp(MATCH, WRAP)); rule()
            addView(choice(Icon.Kind.POT, "Saved meals", "Everything for a favourite in one go") { dismiss(); meals() }, lp(MATCH, WRAP))
        })
        show()
    }

    /** What a scanned barcode is. Blank when they'd rather type it. */
    private fun found(code: String) {
        if (code.isEmpty()) { nameIt("", "", null); return }
        say("Looking it up…")
        Store.ask("GET", "/api/barcode/$code") { o, e ->
            if (isFinishing || isDestroyed) return@ask
            hush.run()
            val name = o?.optString("name").orEmpty()
            nameIt(code, name, e ?: if (name.isEmpty()) "That one's new. Tell me what it is and I'll know next time." else "Change the name if you like. It'll be remembered for next time.")
        }
    }

    private fun nameIt(code: String, name: String, note: String?) = Sheet(this, "What is it?").apply {
        if (note != null) words(note)
        val f = field("Name", name)
        add(f)
        fun save(again: Boolean) {
            val typed = f.text.toString().trim()
            val l = Store.current
            if (typed.isEmpty() || l == null) return
            if (code.isNotEmpty() && typed != name) Store.ask("POST", "/api/barcode", JSONObject().put("code", code).put("name", typed)) { _, _ -> }
            dismiss()
            say(Store.add(listOf(Thing(typed)), l).say ?: "Added $typed.")
            if (again) scan()
        }
        f.onDone { save(false) }
        if (code.isEmpty()) add(primary("Add") { save(false) }) else pair(primary("Add") { save(false) }, quiet("Add and scan another") { save(true) })
        if (name.isEmpty()) typeIn(f)
        show()
    }

    private fun paste() = Sheet(this, "From a recipe or message").apply {
        val f = area("https://… or a list of ingredients")
        add(f)
        errors()
        lateinit var b: Button
        b = primary("Find the ingredients") { b.busy = true; fail(null); from(f.text.toString()) { e -> b.busy = false; if (e == null) dismiss() else fail(e) } }
        add(b)
        typeIn(f)
        show()
    }

    /** Works out what to add from something pasted or shared, then shows it to be ticked. */
    private fun from(text: String, done: (String?) -> Unit = { e -> if (e != null) say(e) }) {
        val link = Regex("https?://\\S+").find(text)?.value
        // A link with a few words round it is somebody sharing a page
        if (link != null && text.replace(link, "").lines().count { it.isNotBlank() } < 3) {
            say("Reading the recipe…")
            Store.ask("POST", "/api/recipe", JSONObject().put("url", link)) { o, e ->
                if (isFinishing || isDestroyed) return@ask
                hush.run()
                if (o == null) return@ask done(e)
                done(null)
                pick(o.optString("title").ifEmpty { "What to add" }, Store.reader.recipe(o.getJSONArray("lines").strings()), true)
            }
            return
        }
        val things = Store.reader.read(text)
        if (things.isEmpty()) return done("Couldn't find anything to add in that.")
        done(null)
        pick("What to add", things, true)
    }

    /** Tick what to add. Anything already on the list starts unticked. */
    private fun pick(title: String, things: List<Thing>, asMeal: Boolean) = Sheet(this, title).apply {
        val l = Store.current ?: return@apply say("Make a list first.")
        val here = l.open.map { Rules.key(it.name) }.toSet()
        if (Store.state!!.lists.size > 1) words("Adding to ${l.name}.")
        val on = things.map { it.on && Rules.key(it.name) !in here }.toBooleanArray()
        fun chosen() = things.filterIndexed { i, _ -> on[i] }
        val box = vbox()
        fun button() {
            box.removeAllViews()
            val n = on.count { it }
            box.addView(primary(if (n == 0) "Nothing ticked" else "Add $n") { dismiss(); Store.add(chosen(), l); say(if (n == 1) "Added 1 thing." else "Added $n things."); askToNotify(l) }.apply { busy = n == 0 }, lp(MATCH, WRAP))
        }
        add(cardBox().apply {
            things.forEachIndexed { i, t ->
                if (i > 0) rule()
                addView(hbox().apply {
                    pad(8, 4, 14, 4)
                    minimumHeight = dp(52)
                    val c = CheckBox(context).apply { isChecked = on[i]; isClickable = false; isFocusable = false; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
                    addView(c)
                    addView(label(t.name, 17f, font = Font.BOLD), lp(0, WRAP, 1f).apply { marginStart = dp(6) })
                    val aside = if (Rules.key(t.name) in here) "On the list" else t.qty
                    if (aside.isNotEmpty()) addView(label(aside, 15f, Pal.sub), lp(WRAP, WRAP).apply { marginStart = dp(8) })
                    contentDescription = "${t.name}, $aside"
                    stateDescription = if (on[i]) "Ticked" else "Not ticked"
                    press(0) { on[i] = !on[i]; c.isChecked = on[i]; stateDescription = if (on[i]) "Ticked" else "Not ticked"; button() }
                }, lp(MATCH, WRAP))
            }
        })
        button()
        add(box)
        if (asMeal) add(quiet("Save as a meal") { dismiss(); editMeal(Meal("", if (title == "What to add") "" else title, chosen())) }, 8)
        show()
    }

    private fun meals(): Sheet = Sheet(this, "Saved meals").apply {
        val l = Store.current ?: return@apply
        if (l.meals.isEmpty()) words("Save the things for a meal once, then add them all with a tap. Everyone on this list can use them.")
        else add(cardBox().apply {
            l.meals.forEachIndexed { i, m ->
                if (i > 0) rule()
                addView(hbox().apply {
                    addView(settingRow(m.name, m.items.joinToString(", ") { it.name }) { dismiss(); pick(m.name, m.items, false) }, lp(0, WRAP, 1f))
                    addView(iconButton(Icon.Kind.EDIT, "Edit ${m.name}", Pal.sub) { dismiss(); editMeal(m) })
                }, lp(MATCH, WRAP))
            }
        })
        add(primary("New meal") { dismiss(); editMeal(Meal("", "", emptyList())) })
        show()
    }

    private fun editMeal(m: Meal) = Sheet(this, if (m.id.isEmpty()) "New meal" else "Edit meal").apply {
        val l = Store.current ?: return@apply
        val title = field("Spag bol", m.name, 60)
        val items = area("500g mince\n2 tins of tomatoes\nSpaghetti", m.items.joinToString("\n") { if (it.qty.isEmpty()) it.name else "${it.name}, ${it.qty}" })
        name("Name"); add(title, 5)
        name("What it needs, one on each line"); add(items, 5)
        errors()
        lateinit var b: Button
        b = primary("Save") {
            b.busy = true; fail(null)
            val list = JSONArray(items.text.lines().filter { it.isNotBlank() }.map { Store.reader.mealLine(it).let { t -> JSONObject().put("name", t.name).put("qty", t.qty) } })
            Store.ask("POST", "/api/lists/${l.id}/meals", JSONObject().put("id", m.id).put("name", title.text.toString()).put("items", list)) { _, e -> b.busy = false; if (e != null) fail(e) else { dismiss(); meals() } }
        }
        add(b, 14)
        if (m.id.isNotEmpty()) add(danger("Delete meal") { Store.ask("DELETE", "/api/lists/${l.id}/meals/${m.id}") { _, e -> if (e != null) fail(e) else { dismiss(); meals() } } }, 4)
        show()
    }

    // ---------- at the shop ----------

    /** A newer version, for people without Knock-Off. */
    private fun updateBar() {
        val r = Updates.toMention(this) ?: return
        rows.addView(hbox().apply {
            background = rounded(Pal.card, dp(12), dp(1.5f), Pal.link)
            pad(16, 4, 4, 4)
            minimumHeight = dp(54)
            addView(label("Version ${r.version} is out", 16f, font = Font.BOLD), lp(0, WRAP, 1f))
            fun word(s: String, color: Int, go: () -> Unit) = addView(label(s, 16f, color, Font.BOLD).apply { gravity = Gravity.CENTER; pad(12, 0, 12, 0); minHeight = dp(48); press(dp(8)) { go() } })
            word("Later", Pal.sub) { Updates.later(this@MainActivity, r); draw() }
            word("Update", Pal.link) { Updates.show(this@MainActivity, r) }
        }, lp(MATCH, WRAP).apply { bottomMargin = dp(12) })
    }

    private fun pill(kind: Icon.Kind, text: String, go: () -> Unit) = hbox().apply {
        background = rounded(Pal.field, dp(12), dp(1.5f), Pal.line)
        minimumHeight = dp(44)
        pad(12, 0, 15, 0)
        addView(Icon(context, kind, Pal.text), lp(dp(20), dp(20)))
        addView(label(text, 15f, font = Font.BOLD, lines = 1).apply { maxWidth = dp(200) }, lp(WRAP, WRAP).apply { marginStart = dp(8) })
        press(dp(12), onClick = go)
    }

    // ---------- notes ----------

    private var notes: View? = null

    /** Goes to the notes at the bottom, or starts some. */
    private fun notesButton(l: ShopList) = pill(Icon.Kind.NOTE, if (l.notes.isNullOrEmpty()) "Add notes" else "Notes") {
        val at = notes
        if (at == null) editNotes(l) else scroll.smoothScrollTo(0, at.top)
    }.apply { if (!l.notes.isNullOrEmpty()) contentDescription = "Go to the notes" }

    private fun showNotes(l: ShopList) {
        notes = null
        if (l.notes.isNullOrEmpty()) return
        val head = hbox().apply {
            addView(label("Notes", 22f, font = Font.SIGN).apply { isAccessibilityHeading = true }, lp(0, WRAP, 1f))
            addView(quiet("Edit", small = true) { editNotes(l) })
        }
        notes = head
        rows.addView(head, lp(MATCH, WRAP).apply { topMargin = dp(22); bottomMargin = dp(6); marginStart = dp(4) })
        rows.addView(cardBox().apply {
            orientation = LinearLayout.HORIZONTAL
            addView(View(context).apply { setBackgroundColor(Pal.GLO) }, lp(dp(6), MATCH))
            addView(label(l.notes, 17f).apply { pad(14, 14, 16, 14) }, lp(0, WRAP, 1f))
        }, lp(MATCH, WRAP))
    }

    /** What to know about this list as a whole: brands, sizes, what not to get. */
    private fun editNotes(l: ShopList) {
        val was = l.notes ?: return say("Your server needs updating before this works. On Unraid, update the need-owt container.")
        Sheet(this, "Notes").apply {
            words(if (l.shared) "Everyone on this list can see and change these." else "These stay with this list.")
            val f = area("Any brown bread is fine\nNot the own-brand beans\nNo nuts, Sam's coming", was, 4000)
            add(f)
            add(primary("Save") {
                val now = f.text.toString().trim()
                dismiss()
                if (now != was) Store.change(listOf(JSONObject().put("t", "notes").put("id", "notes").put("list", l.id).put("was", was).put("notes", now)))
            })
            if (was.isEmpty()) typeIn(f)
            show()
        }
    }

    /** Who's shopping, or the button to say you are. */
    private fun shopBar(state: State, l: ShopList) {
        val s = l.shopping
        val shop = Store.shop(l)
        if (s == null) {
            rows.addView(hbox().apply {
                gravity = Gravity.END
                addView(notesButton(l))
                addView(pill(Icon.Kind.SHOP, if (shop == null) "I'm at the shop" else "I'm at the shop (${shop.name})") { goShopping() }, lp(WRAP, WRAP).apply { marginStart = dp(8) })
            }, lp(MATCH, WRAP).apply { bottomMargin = dp(12) })
            return
        }
        val mine = s.by == state.me.id
        val at = s.shop.ifEmpty { "the shop" }
        rows.addView(hbox().apply {
            background = rounded(if (Pal.dark) 0xFF37334A.toInt() else Pal.INK, dp(12))
            pad(16, 8, 6, 8)
            minimumHeight = dp(58)
            addView(vbox().apply {
                addView(label(if (mine) "You're at $at" else "${l.who(s.by)} is at $at", 17f, Color.WHITE, Font.BOLD))
                val more = if (!mine) "Need owt? Add it now." else if (l.shared) "Everyone's been told. New things show up here." else if (shop != null) "Aisles are in ${shop.name} order." else ""
                if (more.isNotEmpty()) addView(label(more, 15f, 0xFFDAD6E6.toInt()))
            }, lp(0, WRAP, 1f))
            if (mine) addView(label("Finished", 16f, Pal.GLO, Font.BOLD).apply {
                gravity = Gravity.CENTER; pad(12, 0, 12, 0); minHeight = dp(48)
                press(dp(8), light = true) { Store.ask("POST", "/api/lists/${l.id}/shopping", JSONObject().put("on", false)) { _, e -> if (e != null) say(e) } }
            })
        }, lp(MATCH, WRAP).apply { bottomMargin = dp(if (l.notes.isNullOrEmpty()) 18 else 10) })
        if (!l.notes.isNullOrEmpty()) rows.addView(notesButton(l), lp(WRAP, WRAP).apply { gravity = Gravity.END; bottomMargin = dp(12) })
    }

    private fun goShopping(): Sheet = Sheet(this, "Which shop?").apply {
        val l = Store.current ?: return@apply
        fun at(s: Shop?) {
            Store.prefs.setShop(l.id, s?.id)
            draw(); ListWidget.refresh(this@MainActivity)
            fail(null)
            Store.ask("POST", "/api/lists/${l.id}/shopping", JSONObject().put("on", true).put("shop", s?.name ?: "")) { _, e ->
                if (e == null) dismiss() else fail(if (Store.online) e else "No connection, so the others won't hear. The aisles are in order though.")
            }
        }
        words(if (l.shared) "Everyone else on the list gets told, so they can add last-minute things." else "Your list goes in the order you walk round.")
        add(cardBox().apply {
            for (s in l.shops) {
                addView(hbox().apply {
                    addView(choice(Icon.Kind.SHOP, s.name, null) { at(s) }, lp(0, WRAP, 1f))
                    addView(iconButton(Icon.Kind.EDIT, "Edit ${s.name}", Pal.sub) { dismiss(); editShop(s) })
                }, lp(MATCH, WRAP))
                rule()
            }
            addView(choice(Icon.Kind.SHOP, if (l.shops.isEmpty()) "Any shop" else "Somewhere else", "Usual aisle order") { at(null) }, lp(MATCH, WRAP))
        })
        errors()
        add(quiet("Add a shop") { dismiss(); editShop(null) })
        show()
    }

    /** Tap the aisles in the order you reach them. */
    private fun editShop(s: Shop?) = Sheet(this, if (s == null) "Add a shop" else "Edit shop").apply {
        val l = Store.current ?: return@apply
        val title = field("Aldi", s?.name ?: "", 40)
        name("Name"); add(title, 5)
        words("Tap the aisles in the order you walk past them. Tap again to take one out.")
        val order = ArrayList(s?.aisles.orEmpty())
        val box = cardBox()
        fun fill() {
            box.removeAllViews()
            Store.aisles.all.forEachIndexed { i, a ->
                if (i > 0) box.rule()
                val n = order.indexOf(a.id)
                box.addView(hbox().apply {
                    pad(14, 6, 14, 6)
                    minimumHeight = dp(50)
                    addView(label(if (n < 0) "" else "${n + 1}", 15f, Pal.INK, Font.BOLD).apply { gravity = Gravity.CENTER; background = if (n < 0) rounded(Color.TRANSPARENT, dp(15), dp(2), Pal.line) else rounded(Pal.GLO, dp(15)) }, lp(dp(30), dp(30)))
                    addView(label(a.name, 17f), lp(0, WRAP, 1f).apply { marginStart = dp(14) })
                    contentDescription = a.name
                    stateDescription = if (n < 0) "Not placed" else "Number ${n + 1}"
                    press(0) { if (n < 0) order += a.id else order -= a.id; fill() }
                }, lp(MATCH, WRAP))
            }
        }
        fill()
        add(box, 8)
        errors()
        lateinit var b: Button
        b = primary("Save") {
            b.busy = true; fail(null)
            Store.ask("POST", "/api/lists/${l.id}/shops", JSONObject().put("id", s?.id ?: "").put("name", title.text.toString()).put("aisles", JSONArray(order))) { _, e -> b.busy = false; if (e != null) fail(e) else { dismiss(); goShopping() } }
        }
        add(b, 14)
        if (s != null) add(danger("Delete shop") { Store.ask("DELETE", "/api/lists/${l.id}/shops/${s.id}") { _, e -> if (e != null) fail(e) else { dismiss(); goShopping() } } }, 4)
        show()
    }

    // ---------- typing ----------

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
            addView(label(l?.name ?: "Need Owt?", 30f, Color.WHITE, if (l == null) Font.BRAND else Font.SIGN, 1), LinearLayout.LayoutParams(WRAP, WRAP, 1f))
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
        updateBar()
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
        val missing = l.missing
        val trip = l.shopping?.by == state.me.id
        if (trip != shownTrip) { shownTrip = trip; if (trip || Store.prefs.awake) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
        shopBar(state, l)
        if (open.isEmpty()) {
            if (done.isEmpty() && missing.isEmpty()) empty("Need owt?", "Add things below. Try \"2 pints of milk, eggs, bread\" to add several at once.")
            else empty("That's the lot", "Nothing left to find.")
        }
        if (Store.prefs.sorted) for ((a, items) in Store.byAisle(l)) {
            rows.addView(label(a.name, 20f, Pal.INK, Font.SIGN).apply { background = Ticket(); pad(13, 4, 17, 4); isAccessibilityHeading = true }, lp(WRAP, WRAP).apply { marginStart = dp(2); bottomMargin = dp(6) })
            rows.addView(card(state, l, items), lp(MATCH, WRAP).apply { bottomMargin = dp(18) })
        } else if (open.isNotEmpty()) rows.addView(card(state, l, open), lp(MATCH, WRAP))
        if (missing.isNotEmpty()) {
            rows.addView(label("Couldn't get (${missing.size})", 22f, font = Font.SIGN).apply { isAccessibilityHeading = true }, lp(MATCH, WRAP).apply { topMargin = dp(12); bottomMargin = dp(8); marginStart = dp(4) })
            rows.addView(card(state, l, missing), lp(MATCH, WRAP).apply { bottomMargin = dp(12) })
        }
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
        showNotes(l)
        drawChips()
        micOrAdd()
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
                addView(label(i.name, 19f, if (i.done || i.out) Pal.sub else Pal.text, if (i.done || i.out) Font.BODY else Font.BOLD).apply { if (i.done) paintFlags = paintFlags or Paint.STRIKE_THRU_TEXT_FLAG })
                if (i.note.isNotEmpty()) addView(label(i.note, 15f, Pal.sub))
            }, lp(0, WRAP, 1f).apply { marginStart = dp(13) })
            if (i.qty.isNotEmpty()) addView(label(i.qty, 17f, font = Font.BOLD, lines = 2).apply { maxWidth = dp(130) }, lp(WRAP, WRAP).apply { marginStart = dp(8) })
            val who = l.members.firstOrNull { it.id == if (i.done) i.doneBy else i.by }?.takeIf { l.shared && it.id != state.me.id }
            if (who != null) addView(person(who, 24), lp(dp(24), dp(24)).apply { marginStart = dp(10) })
            contentDescription = listOfNotNull(i.name, i.qty.ifEmpty { null }, i.note.ifEmpty { null }, who?.let { (if (i.done) "ticked by " else "added by ") + it.name }).joinToString(", ")
            stateDescription = if (i.done) "Ticked" else if (i.out) "Couldn't get. Tap to look again" else "Not ticked"
            press(0) {
                performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                if (i.out && !i.done) Store.set(l.id, i.id, "out" to false) else Store.set(l.id, i.id, "done" to !i.done)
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
        if (!i.done) add(quiet(if (i.out) "Look for it again" else "Can't get it") {
            dismiss()
            Store.set(l.id, i.id, "out" to !i.out)
            if (!i.out) say("${i.name} will come back next time you shop.") { Store.set(l.id, i.id, "out" to false) }
        }, 10)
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
            Store.ask("POST", "/api/lists/${l.id}/invite", JSONObject().put("base", Store.prefs.server)) { o, e ->
                invite.busy = false
                if (o == null) return@ask fail(e)
                val code = o.getString("code")
                spot.removeAllViews()
                o.optJSONArray("qr")?.let {
                    spot.addView(centred(Square(this@MainActivity, it.strings())), lp(MATCH, WRAP))
                    spot.addView(label("They can scan this with their phone's camera, or type in the code.", 16f, Pal.sub).apply { gravity = Gravity.CENTER; pad(8, 8, 8, 10) }, lp(MATCH, WRAP))
                }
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
        private const val HEARD = 1
        private const val SCANNED = 2

        fun show(ctx: Context, list: String?, add: Boolean = false): Intent = Intent(ctx, MainActivity::class.java)
            .setAction("com.wellsey.needowt.SHOW").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP).putExtra("list", list).putExtra("add", add)
    }
}

fun Context.centred(v: View) = FrameLayout(this).apply { addView(v, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.CENTER)) }

/** A code, big enough to read across the kitchen. */
fun Context.codeTicket(code: String) = label(code, 42f, Pal.INK, Font.SIGN).apply {
    background = Ticket()
    gravity = Gravity.CENTER
    letterSpacing = 0.06f
    pad(8, 16, 12, 14)
    setTextIsSelectable(true)
}
