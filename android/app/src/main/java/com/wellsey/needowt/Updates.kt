package com.wellsey.needowt

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlin.concurrent.thread

data class Release(val version: String, val notes: String, val url: String, val size: Long, val digest: String) {
    companion object {
        /** From GitHub's answer. Null if it has no APK on it. */
        fun from(o: JSONObject): Release? {
            val apk = o.optJSONArray("assets")?.objects()?.firstOrNull { it.optString("name").endsWith(".apk") } ?: return null
            val url = apk.optString("browser_download_url")
            if (!url.startsWith("https://github.com/")) return null
            return Release(o.optString("tag_name").removePrefix("v"), if (o.isNull("body")) "" else o.optString("body").trim(), url, apk.optLong("size"), if (apk.isNull("digest")) "" else apk.optString("digest"))
        }

        /** True if [a] is newer than [b]: 1.1.10 is newer than 1.1.9. */
        fun newer(a: String, b: String): Boolean {
            val x = a.split('.').map { it.toIntOrNull() ?: 0 }
            val y = b.split('.').map { it.toIntOrNull() ?: 0 }
            for (i in 0 until maxOf(x.size, y.size)) { val d = x.getOrElse(i) { 0 } - y.getOrElse(i) { 0 }; if (d != 0) return d > 0 }
            return false
        }
    }
}

/** Looks on GitHub for a newer version and installs it, for anyone who doesn't have Knock-Off to do it. */
object Updates {
    private const val LATEST = "https://api.github.com/repos/wellsey001/need-owt/releases/latest"
    private const val EVERY = 12 * 3_600_000L
    private val main = Handler(Looper.getMainLooper())

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("updates", Context.MODE_PRIVATE)
    fun version(ctx: Context): String = ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "0"

    fun hasKnockOff(ctx: Context) = try { ctx.packageManager.getPackageInfo("com.wellsey.knockoff", 0); true } catch (e: PackageManager.NameNotFoundException) { false }

    /** Whether to look without being asked. Knock-Off already does, so by default it's left to that. */
    fun isOn(ctx: Context) = prefs(ctx).getBoolean("on", !hasKnockOff(ctx))
    fun setOn(ctx: Context, on: Boolean) = prefs(ctx).edit().putBoolean("on", on).apply()

    /** The newer version last found, if this phone still doesn't have it. */
    fun found(ctx: Context): Release? = try {
        prefs(ctx).getString("found", null)?.let { Release.from(JSONObject(it)) }?.takeIf { Release.newer(it.version, version(ctx)) }
    } catch (e: Exception) { null }

    /** The one to mention on the list: not one they've said "Later" to. */
    fun toMention(ctx: Context) = if (isOn(ctx)) found(ctx)?.takeIf { it.version != prefs(ctx).getString("later", null) } else null
    fun later(ctx: Context, r: Release) = prefs(ctx).edit().putString("later", r.version).apply()

    /** Looks twice a day at most, when the app's opened. Says nothing if it can't. */
    fun glance(ctx: Context, then: () -> Unit) {
        val since = System.currentTimeMillis() - prefs(ctx).getLong("looked", 0)
        if (isOn(ctx) && (since < 0 || since > EVERY)) look(ctx) { _, e -> if (e == null) then() }
    }

    /** Looks now. [done] gets the newer version, or null if there isn't one, or what went wrong. */
    fun look(ctx: Context, done: (Release?, String?) -> Unit) {
        val app = ctx.applicationContext
        thread {
            val wrong = try {
                val c = URL(LATEST).openConnection() as HttpURLConnection
                try {
                    c.connectTimeout = 10_000
                    c.readTimeout = 15_000
                    c.setRequestProperty("Accept", "application/vnd.github+json")
                    c.setRequestProperty("User-Agent", "NeedOwt")
                    if (c.responseCode != 200) throw IOException()
                    val text = c.inputStream.bufferedReader().use { it.readText() }
                    if (Release.from(JSONObject(text)) == null) throw IOException()
                    prefs(app).edit().putString("found", text).putLong("looked", System.currentTimeMillis()).apply()
                    null
                } finally { c.disconnect() }
            } catch (e: Exception) { "Couldn't check for updates. Try again in a bit." }
            main.post { done(if (wrong == null) found(app) else null, wrong) }
        }
    }

    fun mayInstall(ctx: Context) = ctx.packageManager.canRequestPackageInstalls()

    // ---------- installing ----------

    private class Wrong(message: String) : Exception(message)
    private var waiting: Pair<Int, (Intent) -> Unit>? = null

    /** Downloads [r], makes sure it's the real thing, and hands it to Android. [say] gets progress, [done] only gets called if it doesn't work: when it does, Android closes the app. */
    fun install(a: Activity, r: Release, say: (String) -> Unit, done: (String) -> Unit) {
        val app = a.applicationContext
        thread {
            val file = File(File(app.cacheDir, "update").apply { mkdirs() }, "NeedOwt.apk")
            try {
                download(r, file) { p -> main.post { say("Downloading… $p%") } }
                check(app, file)
                main.post { say("Installing…") }
                hand(app, file) { reply ->
                    when (reply.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
                        PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                            @Suppress("DEPRECATION") val screen = reply.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                            try { a.startActivity(screen!!) } catch (e: Exception) { done("Android didn't show its install screen. Try again.") }
                        }
                        PackageInstaller.STATUS_SUCCESS -> {}
                        PackageInstaller.STATUS_FAILURE_ABORTED -> done("Update cancelled.")
                        PackageInstaller.STATUS_FAILURE_STORAGE -> done("There isn't enough free space on your phone.")
                        PackageInstaller.STATUS_FAILURE_BLOCKED -> done("Your phone blocked the update.")
                        else -> done("Android couldn't install it. Try again.")
                    }
                }
            } catch (e: Exception) {
                file.delete()
                main.post { done((e as? Wrong)?.message ?: "The download didn't finish. Check your connection and try again.") }
            }
        }
    }

    private fun download(r: Release, file: File, progress: (Int) -> Unit) {
        val hash = MessageDigest.getInstance("SHA-256")
        val c = URL(r.url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15_000
            c.readTimeout = 30_000
            c.setRequestProperty("User-Agent", "NeedOwt")
            if (c.responseCode != 200) throw IOException()
            var got = 0L
            var shown = -1
            c.inputStream.use { from ->
                file.outputStream().use { to ->
                    val b = ByteArray(64 * 1024)
                    while (true) {
                        val n = from.read(b)
                        if (n < 0) break
                        to.write(b, 0, n)
                        hash.update(b, 0, n)
                        got += n
                        val p = if (r.size > 0) (got * 100 / r.size).toInt().coerceAtMost(100) else 0
                        if (p != shown) { shown = p; progress(p) }
                    }
                }
            }
            if (r.size > 0 && got != r.size) throw IOException()
        } finally { c.disconnect() }
        val sha = hash.digest().joinToString("") { "%02x".format(it) }
        if (r.digest.startsWith("sha256:") && r.digest.removePrefix("sha256:") != sha) throw Wrong("The download doesn't match the one on GitHub, so it wasn't installed. Try again.")
    }

    /** It has to be this app, signed with the same key, and newer. */
    private fun check(ctx: Context, file: File) {
        val pm = ctx.packageManager
        val apk = pm.getPackageArchiveInfo(file.path, PackageManager.GET_SIGNING_CERTIFICATES) ?: throw Wrong("The download is damaged, so it wasn't installed. Try again.")
        val mine = pm.getPackageInfo(ctx.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        if (apk.packageName != ctx.packageName || signers(apk) != signers(mine)) throw Wrong("The download isn't from the maker of this app, so it wasn't installed.")
        if (apk.longVersionCode <= mine.longVersionCode) throw Wrong("You already have this version.")
    }

    private fun signers(p: PackageInfo) = p.signingInfo?.apkContentsSigners?.map { it.toCharsString() }?.toSet()?.takeIf { it.isNotEmpty() } ?: throw Wrong("Couldn't tell who made the download, so it wasn't installed.")

    private fun hand(ctx: Context, file: File, reply: (Intent) -> Unit) {
        val installer = ctx.packageManager.packageInstaller
        // Any left from an update that was never finished
        installer.mySessions.forEach { try { installer.abandonSession(it.sessionId) } catch (e: Exception) { } }
        val id = installer.createSession(PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(ctx.packageName)
            setSize(file.length())
            // They've pressed Update already. Once it's installed itself, Android doesn't ask a second time.
            setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        })
        waiting = id to reply
        installer.openSession(id).use { s ->
            s.openWrite("base.apk", 0, file.length()).use { out -> file.inputStream().use { it.copyTo(out) }; s.fsync(out) }
            s.commit(PendingIntent.getBroadcast(ctx, id, Intent(ctx, UpdateReply::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE).intentSender)
        }
    }

    fun onReply(i: Intent) { waiting?.takeIf { it.first == i.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1) }?.second?.invoke(i) }

    /** What's new, and the button. */
    fun show(a: Activity, r: Release) = Sheet(a, "Version ${r.version} is out").apply {
        words("You have ${version(a)}.")
        if (r.notes.isNotEmpty()) { name("What's new"); add(a.label(r.notes.take(1500), 17f), 4) }
        words("Need Owt? closes when it's finished updating. Your lists stay put.")
        errors()
        lateinit var go: Button
        go = a.primary("Update") {
            fail(null)
            if (!mayInstall(a)) {
                fail("Allow Need Owt? to install updates, then come back and press Update again.")
                a.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${a.packageName}")))
                return@primary
            }
            go.busy = true
            go.title = "Downloading…"
            install(a, r, { go.title = it }) { e -> go.busy = false; go.title = "Update"; fail(e) }
        }
        add(go, 14)
        show()
    }
}

class UpdateReply : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) = Updates.onReply(i)
}
