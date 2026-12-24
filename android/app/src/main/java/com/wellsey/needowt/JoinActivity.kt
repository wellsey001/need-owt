package com.wellsey.needowt

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.ImageView
import android.widget.ScrollView
import android.widget.Toast

/** The first screen, and where invite links land. */
class JoinActivity : Activity() {
    private var where: EditText? = null
    private var what: EditText? = null

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        Store.init(this)
        Pal.init(this)
        val link = intent.data?.takeIf { it.scheme == "needowt" }
        val server = link?.getQueryParameter("server")?.let(Net::address).orEmpty()
        val code = link?.getQueryParameter("code").orEmpty().take(20)
        if (Store.signedIn) {
            if (code.isEmpty()) { start(null); return }
            if (server != Store.prefs.server) {
                Toast.makeText(this, "That invite is for a different server (${server.substringAfter("//")}). Sign out in Settings first.", Toast.LENGTH_LONG).show()
                start(null)
                return
            }
        }
        window.statusBarColor = Pal.red
        window.navigationBarColor = Pal.red
        window.decorView.windowInsetsController?.setSystemBarsAppearance(0, android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS)

        val card = vbox().apply { background = rounded(Pal.bg, dp(18)); pad(18, 18, 18, 18) }
        fun name(s: String) = card.addView(label(s, 15f, Pal.sub, Font.BOLD).apply { pad(2, 12, 0, 5) })
        if (code.isEmpty()) card.addView(choice(Icon.Kind.SCAN, "Scan their QR code", "It fills in the address and code") { startActivityForResult(ScanActivity.ask(this, square = true), 1) }.apply { background = rounded(Pal.card, dp(12)) }, lp(MATCH, WRAP))
        val where = field("shop.example.com", server, 200, 0).apply { inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI }
        val what = field("ABCD-EFGH", code, 40, InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)
        this.where = where
        this.what = what
        val who = field("So people know who added what", "", 30, InputType.TYPE_TEXT_FLAG_CAP_WORDS)
        val wrong = label("", 15f, Pal.link, Font.BOLD).apply { visibility = View.GONE; pad(2, 12, 0, 0); accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
        fun fail(s: String) { wrong.text = s; wrong.visibility = View.VISIBLE }
        if (!Store.signedIn) {
            name("Server address"); card.addView(where)
            name("Code"); card.addView(what)
            name("Your name"); card.addView(who)
        } else {
            card.addView(label("You've been invited to a list.", 18f, font = Font.BOLD))
            name("Code"); card.addView(what)
        }
        card.addView(wrong)
        lateinit var go: Button
        fun join() {
            if (go.busy) return
            wrong.visibility = View.GONE
            if (Store.signedIn) {
                go.busy = true
                Store.ask("POST", "/api/join", org.json.JSONObject().put("code", what.text.toString())) { _, e -> go.busy = false; if (e == null) start(null) else fail(e) }
                return
            }
            val at = Net.address(where.text.toString())
            when {
                at.isEmpty() -> fail("Put in your server's address, like shop.example.com or 192.168.1.10:42070.")
                what.text.isBlank() -> fail("Put in the code you were given.")
                else -> {
                    go.busy = true
                    // Someone adding another phone keeps the name they have, so an empty one is fine there. The server says if it isn't.
                    Store.join(at, what.text.toString(), who.text.toString().trim()) { e -> go.busy = false; if (e == null) start(null) else fail(e) }
                }
            }
        }
        go = primary("Join") { join() }
        who.onDone(::join)
        card.addView(go, lp(MATCH, WRAP).top(dp(16)))
        if (code.isEmpty()) card.addView(label("Got no code? Ask someone on the list for an invite. If this is your server, the setup code is in its log.", 15f, Pal.sub).apply { pad(2, 14, 0, 0) })

        setContentView(ScrollView(this).apply {
            setBackgroundColor(Pal.red)
            isFillViewport = true
            addView(vbox().apply {
                gravity = Gravity.CENTER
                pad(16, 12, 16, 16)
                addView(ImageView(context).apply { setImageResource(R.drawable.ic_launcher_front); importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }, lp(dp(150), dp(120)))
                addView(label("Need Owt?", 48f, Color.WHITE, Font.BRAND).apply { pad(0, 0, 0, 12); includeFontPadding = false }, lp(WRAP, WRAP))
                addView(card, lp(MATCH, WRAP))
            })
        })
        if (link == null) Opening.play(this, saved)
    }

    /** Joined some other way since, such as from an invite link: nothing left to do here. */
    override fun onResume() {
        super.onResume()
        if (Store.signedIn && intent.data == null && !isFinishing) start(null)
    }

    override fun onActivityResult(ask: Int, result: Int, data: Intent?) {
        super.onActivityResult(ask, result, data)
        val link = data?.getStringExtra("code")?.takeIf { result == RESULT_OK && it.isNotEmpty() } ?: return
        val server = Net.address(link.substringBefore("/join#"))
        if (!link.contains("/join#") || server.isEmpty()) { Toast.makeText(this, "That isn't a Need Owt? invite.", Toast.LENGTH_LONG).show(); return }
        where?.setText(server)
        what?.setText(link.substringAfter("/join#").take(20))
    }

    private fun start(list: String?) {
        startActivity(MainActivity.show(this, list))
        finish()
    }
}
