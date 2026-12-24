package com.wellsey.needowt

import android.Manifest
import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import org.json.JSONObject

class SettingsActivity : Activity() {
    private lateinit var body: LinearLayout
    private var online = true
    private val watch: () -> Unit = { if (!Store.signedIn) finish() else if (online != Store.online) draw() }

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        Store.init(this)
        Pal.init(this)
        body = vbox().apply { pad(14, 0, 14, 28) }
        setContentView(vbox().apply {
            setBackgroundColor(Pal.bg)
            addView(hbox().apply {
                pad(4, 6, 16, 2)
                addView(iconButton(Icon.Kind.BACK, "Back") { finish() })
                addView(label("Settings", 28f, font = Font.SIGN).apply { isAccessibilityHeading = true }, lp(0, WRAP, 1f))
            })
            addView(ScrollView(context).apply { addView(body) }, lp(MATCH, 0, 1f))
        })
    }

    override fun onResume() { super.onResume(); Store.watch(watch); watch(); draw(); Store.sync() }
    override fun onPause() { Store.unwatch(watch); super.onPause() }

    private fun section(name: String, vararg rows: View?) {
        body.addView(label(name, 15f, Pal.sub, Font.BOLD).apply { pad(4, 20, 0, 6); isAccessibilityHeading = true })
        body.addView(cardBox().apply { rows.filterNotNull().forEachIndexed { i, r -> if (i > 0) rule(); addView(r, lp(MATCH, WRAP)) } })
    }

    private fun appInfo() = startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))

    private fun draw() {
        val p = Store.prefs
        val me = Store.state?.me ?: return
        online = Store.online
        body.removeAllViews()
        section("You",
            settingRow("Your name", me.name) { rename(me.name) },
            settingRow("Use it on another device", "Get a code for a second phone, or the web version") { link() },
            settingRow("Server", p.server.substringAfter("//") + if (Store.online) "" else " (not answering)") { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(p.server))) })

        val allowed = getSystemService(android.app.NotificationManager::class.java).areNotificationsEnabled()
        section("Alerts",
            if (allowed || !p.alerts) null else settingRow("Notifications are off", "Alerts can't reach you. Tap to turn them on.", Pal.link) {
                startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
            },
            switchRow("When someone adds something", if (p.instant) null else "Checked about every 15 minutes", p.alerts) { p.alerts = it; Listener.sync(this); draw(); if (it) askToNotify() },
            if (!p.alerts) null else switchRow("Instant alerts", "Arrive within seconds. Uses a little more battery.", p.instant) { p.instant = it; Listener.sync(this); draw() },
            if (!p.alerts || !p.instant || !Alerts.runningShown(this)) null else settingRow("Hide the \"instant alerts\" notification", "Android insists on it while instant alerts run, but you can switch it off: tap, then turn this one notification off. Alerts still arrive.", Pal.link) {
                startActivity(Alerts.hideRunningIntent(this))
            },
            if (!p.alerts) null else settingRow("Alerts arriving late?", "Some phones pause apps to save battery. Tap for this app's settings, then allow background activity and auto launch.") { appInfo() })

        val widgets = getSystemService(AppWidgetManager::class.java)
        section("List",
            switchRow("Sort by aisle", null, p.sorted) { p.sorted = it; ListWidget.refresh(this) },
            switchRow("Keep the screen on", "While the list is open, for going round the shop", p.awake) { p.awake = it },
            if (widgets.isRequestPinAppWidgetSupported) settingRow("Add the widget", "Tick things off from your home screen") { widgets.requestPinAppWidget(ComponentName(this, ListWidget::class.java), null, null) } else null)

        section("Look",
            switchRow("Opening animation", "Plays when you open the app", Opening.isOn(this)) { Opening.setOn(this, it) },
            settingRow("Seasonal looks", Seasonal.mode(this).label + " · " + Seasonal.BLURB) { Seasonal.choose(this) { draw() } })

        val newer = Updates.found(this)
        val knockOff = Updates.hasKnockOff(this)
        section("Updates",
            if (newer != null) settingRow("Version ${newer.version} is out", "You have ${Updates.version(this)}. Tap to update.", Pal.link) { Updates.show(this, newer) }
            else settingRow("Version ${Updates.version(this)}", if (looking) "Checking…" else "Tap to check for updates") { check() },
            switchRow("Tell me about updates", if (knockOff) "Knock-Off does this already, so you can leave it off" else "Shows at the top of your list when there's a new version", Updates.isOn(this)) { Updates.setOn(this, it) })

        section("Signing out",
            settingRow("Sign out other devices", "Do this if you lose a phone", Pal.link) {
                sure("Sign out other devices?", "Only this one will stay signed in.", "Sign them out") { s ->
                    Store.ask("POST", "/api/me/signout", JSONObject().put("others", true)) { _, e -> if (e == null) { s.dismiss(); say("Other devices are signed out.") } else s.fail(e) }
                }
            },
            settingRow("Sign out here", null, Pal.link) {
                sure("Sign out here?", "You'll need a code to get back in. If this is your only device, use \"Use it on another device\" first or you'll come back as a new person." +
                    if (Store.unsent > 0) " Changes that haven't been sent yet will be lost." else "", "Sign out") { s ->
                    // Works with no signal too: the server just doesn't hear about it
                    Store.ask("POST", "/api/me/signout", JSONObject()) { _, _ -> s.dismiss(); Store.forget() }
                }
            })
    }

    private var looking = false
    private fun check() {
        if (looking) return
        looking = true
        draw()
        Updates.look(this) { r, e ->
            looking = false
            if (isFinishing || isDestroyed) return@look
            draw()
            if (r != null) Updates.show(this, r) else say(e ?: "You have the latest version.")
        }
    }

    private fun say(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    private fun askToNotify() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
    }

    private fun rename(now: String) = Sheet(this, "Your name").apply {
        val f = field("Name", now, 30, InputType.TYPE_TEXT_FLAG_CAP_WORDS)
        add(f)
        errors()
        fun save() = Store.ask("POST", "/api/me", JSONObject().put("name", f.text.toString())) { _, e -> if (e == null) { dismiss(); draw() } else fail(e) }
        f.onDone { save() }
        add(primary("Save") { save() })
        typeIn(f)
        show()
    }

    private fun link() = Store.ask("POST", "/api/me/link", JSONObject().put("base", Store.prefs.server)) { o, e ->
        if (isFinishing || isDestroyed) return@ask
        if (o == null) return@ask say(e!!)
        Sheet(this, "Another device").apply {
            o.optJSONArray("qr")?.let { add(centred(Square(this@SettingsActivity, it.strings()))) }
            add(codeTicket(o.getString("code")))
            words("Scan the square with the other device within ten minutes, or go to ${Store.prefs.server} on it and type the code. It works once, and signs in as you.")
            show()
        }
    }
}
