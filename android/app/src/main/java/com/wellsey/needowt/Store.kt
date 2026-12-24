package com.wellsey.needowt

import android.content.Context
import android.content.SharedPreferences
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.SecureRandom
import java.util.concurrent.Executors

/** Settings kept on this phone. */
class Prefs(ctx: Context) {
    private val p: SharedPreferences = ctx.getSharedPreferences("main", Context.MODE_PRIVATE)
    var server: String get() = p.getString("server", "")!!; set(v) = p.edit().putString("server", v).apply()
    var token: String? get() = p.getString("token", null); set(v) = p.edit().putString("token", v).apply()
    var list: String? get() = p.getString("list", null); set(v) = p.edit().putString("list", v).apply()
    var sorted: Boolean get() = p.getBoolean("sorted", true); set(v) = p.edit().putBoolean("sorted", v).apply()
    var awake: Boolean get() = p.getBoolean("awake", false); set(v) = p.edit().putBoolean("awake", v).apply()
    var alerts: Boolean get() = p.getBoolean("alerts", true); set(v) = p.edit().putBoolean("alerts", v).apply()
    var instant: Boolean get() = p.getBoolean("instant", false); set(v) = p.edit().putBoolean("instant", v).apply()
    /** The shop whose aisle order [list] is in. */
    fun shop(list: String): String? = p.getString("shop:$list", null)
    fun setShop(list: String, shop: String?) = p.edit().putString("shop:$list", shop).apply()
    var asked: Boolean get() = p.getBoolean("asked", false); set(v) = p.edit().putBoolean("asked", v).apply()
}

/**
 * The lists, as this phone knows them: what the server last sent, plus any changes it hasn't had yet.
 * Changes show at once and are kept in a file until the server has them, so it all works with no signal.
 */
object Store {
    private lateinit var app: Context
    lateinit var prefs: Prefs
        private set
    lateinit var aisles: Aisles
        private set
    lateinit var reader: Reader
        private set

    private var base: State? = null
    private var waiting: List<JSONObject> = emptyList()
    /** Goes up each time you sign in or out, so an answer meant for the last person is thrown away. */
    private var turn = 0

    /** What to show. Null until you've joined. */
    @Volatile var state: State? = null
        private set
    @Volatile var online = true
        private set
    val unsent get() = synchronized(this) { waiting.size }

    /** True while the list is on the screen, when there's no need for an alert. */
    @Volatile var showing = false

    private val main = Handler(Looper.getMainLooper())
    private val work = Executors.newSingleThreadExecutor()
    private val watchers = LinkedHashSet<() -> Unit>()

    private fun file(n: String) = AtomicFile(File(app.filesDir, n))
    private fun read(n: String) = try { file(n).readFully().toString(Charsets.UTF_8) } catch (e: Exception) { null }
    private fun write(n: String, s: String) {
        val f = file(n)
        val o = try { f.startWrite() } catch (e: Exception) { return }
        try { o.write(s.toByteArray()); f.finishWrite(o) } catch (e: Exception) { f.failWrite(o) }
    }

    @Synchronized fun init(ctx: Context) {
        if (::app.isInitialized) return
        app = ctx.applicationContext
        prefs = Prefs(app)
        fun asset(n: String) = app.assets.open(n).bufferedReader().use { it.readText() }
        aisles = Aisles(JSONArray(asset("aisles.json")).objects().map { a ->
            Aisle(a.getString("id"), a.getString("name"), a.getJSONArray("words").let { w -> (0 until w.length()).map(w::getString) })
        })
        val w = JSONObject(asset("words.json"))
        reader = Reader(w.getString("units"), w.getString("small"), w.getJSONArray("basics").strings(), w.getJSONArray("together").strings(), w.getJSONArray("heads").strings(), aisles)
        if (prefs.token == null) return
        base = try { read("state.json")?.let { State.from(JSONObject(it)) } } catch (e: Exception) { null }
        waiting = try { read("waiting.json")?.let { JSONArray(it).objects() } } catch (e: Exception) { null } ?: emptyList()
        state = base?.with(waiting)
    }

    fun watch(w: () -> Unit) { watchers += w }
    fun unwatch(w: () -> Unit) { watchers -= w }

    private fun changed() {
        main.post { watchers.toList().forEach { it() } }
        ListWidget.refresh(app)
    }

    val context get() = app
    val signedIn get() = prefs.token != null
    val current get() = state?.list(prefs.list)
    fun shop(l: ShopList) = prefs.shop(l.id)?.let { id -> l.shops.firstOrNull { it.id == id } }
    fun byAisle(l: ShopList) = l.byAisle(aisles, shop(l)?.aisles.orEmpty())

    fun newId(): String = ByteArray(12).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }

    fun add(things: List<Thing>, list: ShopList) = Adding(list, things, aisles, ::newId).also { change(it.ops) }

    /** Makes changes here now, and tells the server when it can. */
    fun change(ops: List<JSONObject>, then: () -> Unit = {}) {
        if (ops.isEmpty() || !signedIn) return then()
        val at = System.currentTimeMillis()
        synchronized(this) {
            waiting = waiting + ops.map { it.put("at", at) }
            write("waiting.json", JSONArray(waiting).toString())
            state = base?.with(waiting)
        }
        changed()
        sync(then)
    }

    fun set(list: String, id: String, vararg fields: Pair<String, Any>, then: () -> Unit = {}) = change(listOf(op(list, id, *fields)), then)
    fun op(list: String, id: String, vararg fields: Pair<String, Any>): JSONObject =
        JSONObject().put("t", "set").put("list", list).put("id", id).apply { fields.forEach { (k, v) -> put(k, v) } }

    /** Sends what's waiting, or fetches the latest if nothing is. */
    fun sync(then: () -> Unit = {}) = work.execute {
        try { syncNow() } catch (e: Exception) { }
        if (unsent > 0) Jobs.sendLater(app)
        main.post(then)
    }

    /** The server says it's at [rev]. Often that's a change this phone just made, so there's nothing to fetch. */
    fun heard(rev: Long) = work.execute { if (rev != state?.rev || unsent > 0) try { syncNow() } catch (e: Exception) { } }

    private fun syncNow() {
        val token = prefs.token ?: return
        while (true) {
            val (mine, batch) = synchronized(this) { turn to waiting.take(400) }
            val answer = try {
                if (batch.isEmpty()) call("GET", "/api/state", null, token)
                else call("POST", "/api/ops", JSONObject().put("now", System.currentTimeMillis()).put("ops", JSONArray(batch)), token)
            } catch (e: NetException) {
                // It'll never take these, so don't let them hold up the rest
                if (batch.isNotEmpty() && (e.code == 400 || e.code == 413)) { sent(mine, batch.size); continue }
                throw e
            }
            sent(mine, batch.size)
            take(answer, mine)
            if (unsent == 0) return
        }
    }

    private fun sent(mine: Int, n: Int) = synchronized(this) {
        if (mine != turn || n == 0) return@synchronized
        waiting = waiting.drop(n)
        write("waiting.json", JSONArray(waiting).toString())
    }

    private fun take(o: JSONObject, mine: Int) {
        val now = State.from(o)
        var trip = false
        var shops = emptyList<ShopList>()
        val news = synchronized(this) {
            if (mine != turn) return
            val old = base
            base = now
            state = now.with(waiting)
            write("state.json", o.toString())
            trip = (old?.myTrip == null) != (now.myTrip == null)
            if (old != null) shops = now.shopNews(old)
            if (old != null && old.rev != now.rev) now.newSince(old) else emptyList()
        }
        changed()
        // While you're shopping, it stays connected so new things reach you at once
        if (trip) Listener.sync(app)
        if (prefs.alerts && !showing) shops.forEach { Alerts.atShop(app, it) }
        if (news.isNotEmpty() && prefs.alerts && !showing) Alerts.show(app, now, news)
    }

    private fun call(method: String, path: String, body: JSONObject?, token: String?): JSONObject {
        try {
            val o = Net.call(prefs.server, token, method, path, body)
            up(true)
            return o
        } catch (e: NetException) {
            up(e.code != 0)
            if (e.code == 401 && token != null && token == prefs.token) forget()
            throw e
        }
    }

    fun up(v: Boolean) { if (online != v) { online = v; changed() } }

    /** Asks the server for something that needs an answer now, such as an invite. [done] gets the answer or what went wrong. */
    fun ask(method: String, path: String, body: JSONObject? = null, done: (JSONObject?, String?) -> Unit) = work.execute {
        try {
            val mine = synchronized(this) { turn }
            val o = call(method, path, body, prefs.token)
            val s = o.optJSONObject("state") ?: o.takeIf { it.has("lists") && it.has("me") }
            if (o.has("list") && !o.isNull("list")) prefs.list = o.getString("list")
            s?.let { take(it, mine) }
            main.post { done(o, null) }
        } catch (e: Exception) {
            val old = e is NetException && e.code == 404 && e.message == "Not found."
            main.post { done(null, if (old) "Your server needs updating before this works. On Unraid, update the need-owt container." else (e as? NetException)?.message ?: "Something went wrong.") }
        }
    }

    /** Signs in to a server with a code. */
    fun join(server: String, code: String, name: String, done: (String?) -> Unit) = work.execute {
        try {
            val o = Net.call(server, null, "POST", "/api/join", JSONObject().put("code", code).put("name", name).put("device", Build.MODEL))
            val mine = synchronized(this) {
                prefs.server = server
                prefs.token = o.getString("token")
                prefs.list = if (o.isNull("list")) null else o.getString("list")
                base = null
                waiting = emptyList()
                ++turn
            }
            online = true
            take(o.getJSONObject("state"), mine)
            Jobs.start(app)
            main.post { done(null) }
        } catch (e: Exception) {
            main.post { done((e as? NetException)?.message ?: "Something went wrong.") }
        }
    }

    fun forget() {
        synchronized(this) {
            turn++
            prefs.token = null
            prefs.list = null
            base = null
            state = null
            waiting = emptyList()
            file("state.json").delete()
            file("waiting.json").delete()
        }
        Jobs.stop(app)
        changed()
    }
}

/** Keeps a line open to the server while something wants it, so changes show within a second. */
object Live {
    private val wanted = HashSet<String>()
    private var thread: Thread? = null
    @Volatile private var line: java.net.HttpURLConnection? = null

    /** Tells us when the phone gets a connection, or swaps wifi for mobile data. */
    private var network: ConnectivityManager.NetworkCallback? = null

    private fun watchNetwork(on: Boolean) {
        val cm = Store.context.getSystemService(ConnectivityManager::class.java)
        network?.let { cm.unregisterNetworkCallback(it) }
        network = if (!on) null else object : ConnectivityManager.NetworkCallback() {
            // Android reports the connection you already have straight away, which isn't news
            private var first = cm.activeNetwork != null
            override fun onAvailable(n: Network) { if (first) first = false else again() }
        }.also { cm.registerDefaultNetworkCallback(it) }
    }

    /** Drops the old line and connects afresh now, rather than waiting for it to time out. */
    private fun again() {
        try { line?.disconnect() } catch (e: Exception) { }
        synchronized(this) { thread?.interrupt() }
        Store.sync()
    }

    @Synchronized fun want(who: String, on: Boolean) {
        if (on) wanted += who else wanted -= who
        if (wanted.isEmpty()) {
            val t = thread ?: return
            thread = null
            watchNetwork(false)
            t.interrupt()
            // Closing a connection can wait on the network, which the main thread mustn't
            line?.let { l -> Thread { try { l.disconnect() } catch (e: Exception) { } }.start() }
        } else if (thread == null) {
            thread = Thread(::run, "live").apply { isDaemon = true; start() }
            watchNetwork(true)
        }
    }

    private fun mine() = synchronized(this) { thread === Thread.currentThread() }

    private fun run() {
        var wait = 2_000L
        while (mine()) {
            val token = Store.prefs.token
            if (token != null) try {
                Net.listen(Store.prefs.server, token, { line = it }) { rev ->
                    wait = 2_000L
                    Store.up(true)
                    Store.heard(rev)
                }
            } catch (e: Exception) {
                if (mine()) { if (e is NetException && e.code == 401) Store.sync() else if (e !is java.net.SocketTimeoutException) Store.up(false) }
            }
            wait = try { Thread.sleep(wait); (wait * 2).coerceAtMost(60_000) } catch (e: InterruptedException) { 2_000L }
        }
    }
}
