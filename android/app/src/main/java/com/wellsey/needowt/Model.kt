package com.wellsey.needowt

import org.json.JSONArray
import org.json.JSONObject

data class Person(val id: String, val name: String, val colour: Int)

data class Item(
    val id: String, val name: String, val qty: String = "", val note: String = "", val aisle: String = "other",
    val done: Boolean = false, val doneBy: String? = null, val doneAt: Long = 0, val gone: Boolean = false,
    val by: String = "", val at: Long = 0,
)

/** Something bought before. */
data class Past(val name: String, val aisle: String, val regular: Boolean)

data class ShopList(
    val id: String, val name: String, val owner: String, val members: List<Person>, val items: List<Item>,
    val history: List<Past>, val learned: Map<String, String>,
) {
    val open get() = items.filter { !it.gone && !it.done }.sortedBy { it.at }
    val done get() = items.filter { !it.gone && it.done }.sortedByDescending { it.doneAt }
    val shared get() = members.size > 1

    /** What's still to get, by aisle in shop order. */
    fun byAisle(aisles: Aisles): List<Pair<Aisle, List<Item>>> {
        val g = open.groupBy { aisles.known(it.aisle) }
        return aisles.all.mapNotNull { a -> g[a.id]?.let { a to it } }
    }

    /** Things to offer: matches for what's being typed, or the regulars when nothing is. */
    fun suggest(typed: String, max: Int = 10): List<Past> {
        val on = open.map { Rules.key(it.name) }.toSet()
        val free = history.filter { Rules.key(it.name) !in on }
        val q = typed.trim().lowercase()
        if (q.isEmpty()) return free.filter { it.regular }.take(max)
        return free.filter { h -> h.name.lowercase().let { n -> n.startsWith(q) || n.split(" ").any { it.startsWith(q) } } }.take(max)
    }
}

data class State(val me: Person, val rev: Long, val lists: List<ShopList>) {
    fun list(id: String?) = lists.firstOrNull { it.id == id } ?: lists.firstOrNull()

    /** Puts changes the server hasn't had yet on top of what it last sent. */
    fun with(ops: List<JSONObject>): State {
        if (ops.isEmpty()) return this
        val by = ops.groupBy { it.optString("list") }
        return copy(lists = lists.map { l -> by[l.id]?.let { mine -> l.copy(items = mine.fold(l.items) { items, op -> step(items, op) }) } ?: l })
    }

    private fun step(items: List<Item>, op: JSONObject): List<Item> {
        val id = op.optString("id")
        val at = op.optLong("at")
        val had = items.any { it.id == id }
        if (op.optString("t") == "add") return if (had) items else items + Item(
            id, op.optString("name"), op.optString("qty"), op.optString("note"), op.optString("aisle", "other"), by = me.id, at = at)
        return items.map { i ->
            if (i.id != id) return@map i
            var n = i.copy(name = op.optString("name", i.name), qty = op.optString("qty", i.qty), note = op.optString("note", i.note),
                aisle = op.optString("aisle", i.aisle), gone = op.optBoolean("gone", i.gone))
            if (op.has("done")) op.getBoolean("done").let { d -> n = n.copy(done = d, doneBy = if (d) me.id else null, doneAt = if (d) at else 0) }
            if (op.optBoolean("again")) n = n.copy(by = me.id, at = at)
            n
        }
    }

    /** What other people have added since [old], by list. A list you've only just joined doesn't count. */
    fun newSince(old: State): List<Pair<ShopList, List<Item>>> = lists.mapNotNull { l ->
        val before = old.lists.firstOrNull { it.id == l.id } ?: return@mapNotNull null
        val had = before.items.associateBy { it.id }
        l.open.filter { it.by != me.id && had[it.id].let { h -> h == null || h.at != it.at } }.takeIf { it.isNotEmpty() }?.let { l to it }
    }

    companion object {
        fun from(o: JSONObject) = State(person(o.getJSONObject("me")), o.optLong("rev"), o.getJSONArray("lists").objects().map { l ->
            val learned = l.optJSONObject("learned") ?: JSONObject()
            ShopList(
                l.getString("id"), l.getString("name"), l.getString("owner"),
                l.getJSONArray("members").objects().map(::person),
                l.getJSONArray("items").objects().map { i ->
                    Item(i.getString("id"), i.getString("name"), i.optString("qty"), i.optString("note"), i.optString("aisle", "other"),
                        i.optBoolean("done"), if (i.isNull("doneBy")) null else i.optString("doneBy"), if (i.isNull("doneAt")) 0 else i.optLong("doneAt"),
                        i.optBoolean("gone"), i.optString("by"), i.optLong("at"))
                },
                l.getJSONArray("history").objects().map { Past(it.getString("name"), it.optString("aisle", "other"), it.optBoolean("regular")) },
                learned.keys().asSequence().associateWith { learned.getString(it) },
            )
        })

        private fun person(o: JSONObject) = Person(o.getString("id"), o.getString("name"), o.optInt("colour"))
    }
}

fun JSONArray.objects(): List<JSONObject> = (0 until length()).map { getJSONObject(it) }

/** What typing [text] into [list] should do: the changes to make, and something to say about it. */
class Adding(list: ShopList, text: String, aisles: Aisles, newId: () -> String) {
    val ops = ArrayList<JSONObject>()
    var say: String? = null
        private set

    init {
        val seen = HashSet<String>()
        for (part in Rules.split(text).take(200)) {
            val (name, qty) = Rules.parse(part)
            val key = Rules.key(name)
            if (!seen.add(key)) continue
            val same = list.items.firstOrNull { !it.gone && Rules.key(it.name) == key }
            if (same != null && !same.done && (qty.isEmpty() || qty == same.qty)) { say = "${same.name} is already on the list."; continue }
            if (same != null) {
                ops += JSONObject().put("t", "set").put("id", same.id).put("list", list.id).put("qty", qty)
                    .apply { if (same.done) put("done", false).put("again", true) }
                if (!same.done) say = "${same.name} changed to $qty."
            } else {
                val aisle = list.learned[key] ?: aisles.guess(part).takeIf { it != "other" }
                    ?: list.history.firstOrNull { Rules.key(it.name) == key }?.aisle ?: "other"
                ops += JSONObject().put("t", "add").put("id", newId()).put("list", list.id).put("name", name.take(120)).put("qty", qty.take(40)).put("aisle", aisle)
            }
        }
    }
}
