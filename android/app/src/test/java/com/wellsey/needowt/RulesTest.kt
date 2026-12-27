package com.wellsey.needowt

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The same examples the web version is tested against, so both apps sort a list the same way. */
class RulesTest {
    private fun shared(name: String): String =
        listOf("../../shared", "../shared", "shared").map { File(it, name) }.first { it.exists() }.readText()

    private val cases = JSONObject(shared("cases.json"))
    private val aisles = Aisles(JSONArray(shared("aisles.json")).objects().map { a ->
        Aisle(a.getString("id"), a.getString("name"), a.getJSONArray("words").let { w -> (0 until w.length()).map(w::getString) })
    })
    private fun rows(k: String) = cases.getJSONArray(k).let { a -> (0 until a.length()).map(a::getJSONArray) }

    @Test fun parses() = rows("parse").forEach { assertEquals(it.getString(0), it.getString(1) to it.getString(2), Rules.parse(it.getString(0))) }

    @Test fun guesses() = rows("guess").forEach { assertEquals(it.getString(0), it.getString(1), aisles.guess(it.getString(0))) }

    @Test fun splits() = rows("split").forEach { r ->
        assertEquals(r.getJSONArray(1).let { a -> (0 until a.length()).map(a::getString) }, Rules.split(r.getString(0)))
    }

    @Test fun sameThing() = rows("same").forEach { assertEquals(it.getString(0), it.getBoolean(2), Rules.key(it.getString(0)) == Rules.key(it.getString(1))) }

    private val w = JSONObject(shared("words.json"))
    private val reader = Reader(w.getString("units"), w.getString("small"), w.getJSONArray("basics").strings(), w.getJSONArray("together").strings(), w.getJSONArray("heads").strings(), aisles)

    @Test fun readsIngredients() = rows("thing").forEach { assertEquals(it.getString(0), it.getString(1) to it.getString(2), reader.thing(it.getString(0)).let { t -> t.name to t.qty }) }
    @Test fun readsMeals() = rows("meal").forEach { assertEquals(it.getString(0), it.getString(1) to it.getString(2), reader.mealLine(it.getString(0)).let { t -> t.name to t.qty }) }
    @Test fun readsMessages() = rows("message").forEach { assertEquals(it.getString(0), it.getJSONArray(1).strings(), reader.message(it.getString(0)).filter { t -> t.on }.map { t -> t.name }) }
    @Test fun readsSpeech() = rows("spoken").forEach { assertEquals(it.getString(0), it.getString(1), reader.spoken(it.getString(0))) }

    /** What the camera sees with the phone upright: the picture comes in lying on its side. */
    private fun sideways(m: com.google.zxing.common.BitMatrix): ByteArray {
        val wide = 1280; val high = 720; val stride = 1312
        val y = ByteArray(stride * high) { 200.toByte() }
        val left = (high - m.width) / 2; val top = (wide - m.height) / 2
        for (py in 0 until m.height) for (px in 0 until m.width) if (m.get(px, py)) y[(high - 1 - (left + px)) * stride + top + py] = 20
        return y
    }

    @Test fun scans() {
        val bars = com.google.zxing.oned.EAN13Writer().encode("5000112637922", com.google.zxing.BarcodeFormat.EAN_13, 500, 200)
        assertEquals("5000112637922", Eye(false).read(sideways(bars), 1312, 1280, 720))
        val square = com.google.zxing.qrcode.QRCodeWriter().encode("https://shop.example.com/join#ABCD-EFGH", com.google.zxing.BarcodeFormat.QR_CODE, 400, 400)
        assertEquals("https://shop.example.com/join#ABCD-EFGH", Eye(true).read(sideways(square), 1312, 1280, 720))
        assertEquals(null, Eye(false).read(ByteArray(1312 * 720), 1312, 1280, 720))
    }

    @Test fun cantGetItThenNeedItAgain() {
        var s = state(Item("1", "Yeast", by = "b"))
        s = s.with(listOf(JSONObject().put("t", "set").put("list", "l").put("id", "1").put("out", true)))
        assertEquals(0 to 1, s.lists[0].open.size to s.lists[0].missing.size)
        s = s.with(add(s, "yeast").ops)
        assertEquals(1 to 0, s.lists[0].open.size to s.lists[0].missing.size)
    }

    @Test fun updates() {
        assertTrue(Release.newer("1.1.10", "1.1.9")); assertTrue(Release.newer("1.2", "1.1.9"))
        assertTrue(!Release.newer("1.1.9", "1.1.9")); assertTrue(!Release.newer("1.1.7", "1.1.10"))
        val o = JSONObject("{\"tag_name\":\"v1.1.7\",\"body\":null,\"assets\":[{\"name\":\"a.txt\"},{\"name\":\"NeedOwt.apk\",\"size\":5,\"digest\":\"sha256:ab\",\"browser_download_url\":\"https://github.com/x.apk\"}]}")
        assertEquals(Release("1.1.7", "", "https://github.com/x.apk", 5, "sha256:ab"), Release.from(o))
        o.getJSONArray("assets").getJSONObject(1).put("browser_download_url", "https://evil.example/x.apk")
        assertEquals(null, Release.from(o))
    }

    @Test fun mergesNotes() {
        rows("notes").forEach { assertEquals(it.toString(), it.getString(3), Rules.mergeNotes(it.getString(0), it.getString(1), it.getString(2))) }
        val s = state(Item("1", "Milk", by = "b")).with(listOf(JSONObject().put("t", "notes").put("id", "notes").put("list", "l").put("was", "").put("notes", "Brown bread")))
        assertEquals("Brown bread" to 1, s.lists[0].notes to s.lists[0].open.size)
    }

    @Test fun shopNewsOnce() {
        val old = state()
        val now = old.copy(lists = listOf(old.lists[0].copy(trip = Shopping("b", System.currentTimeMillis(), "Aldi"))))
        assertEquals(1, now.shopNews(old).size)
        assertEquals(0, now.shopNews(now).size)
        assertEquals(0, now.copy(me = Person("b", "Bob", 1)).shopNews(old).size)
        assertEquals(null, old.lists[0].copy(trip = Shopping("b", 5, "Aldi")).shopping)
    }

    private fun state(vararg items: Item, rev: Long = 1) = Person("me", "Ann", 0).let { me ->
        State(me, rev, listOf(ShopList("l", "Big shop", "me", listOf(me, Person("b", "Bob", 1)), items.toList(), listOf(Past("Milk", "dairy", true), Past("Oat milk", "dairy", false)), mapOf("salsa" to "snacks"))))
    }
    private var n = 0
    private fun add(s: State, text: String) = Adding(s.lists[0], text, aisles) { "n${n++}" }

    @Test fun addsAndTicks() {
        var s = state()
        val a = add(s, "2 pints of milk, apples, milk, salsa")
        assertEquals(3, a.ops.size)
        s = s.with(a.ops.map { it.put("at", 5) })
        assertEquals(listOf("veg", "dairy", "snacks"), s.lists[0].byAisle(aisles).map { it.first.id })
        assertEquals(listOf("snacks", "veg", "dairy"), s.lists[0].byAisle(aisles, listOf("snacks", "pets")).map { it.first.id })
        assertEquals("Milk is already on the list.", add(s, "MILK").say)
        assertEquals("Milk changed to 4 pints.", add(s, "4 pints of milk").say)
        val milk = s.lists[0].open.first { it.name == "Milk" }
        s = s.with(listOf(JSONObject().put("t", "set").put("list", "l").put("id", milk.id).put("done", true).put("at", 9)))
        assertEquals(listOf("Milk"), s.lists[0].done.map { it.name })
        // Bought, then needed again: it comes back rather than being added twice
        val back = add(s, "milk")
        assertTrue(back.ops.single().getBoolean("again"))
        s = s.with(back.ops)
        assertEquals(3, s.lists[0].open.size)
    }

    @Test fun offers() {
        val l = state().lists[0]
        assertEquals(listOf("Milk"), l.suggest("").map { it.name })
        assertEquals(listOf("Milk", "Oat milk"), l.suggest("mi").map { it.name })
        assertEquals(listOf("Oat milk"), state(Item("1", "Milk", by = "b")).lists[0].suggest("mi").map { it.name })
    }

    @Test fun onlyOtherPeoplesNewThingsAreNews() {
        val old = state(Item("1", "Milk", by = "b", at = 1), Item("2", "Eggs", by = "b", at = 1, done = true))
        val new = state(Item("1", "Milk", qty = "2", by = "b", at = 1), Item("2", "Eggs", by = "b", at = 7), Item("3", "Jam", by = "me", at = 8), Item("4", "Ham", by = "b", at = 9))
        assertEquals(listOf("Eggs", "Ham"), new.newSince(old).single().second.map { it.name })
        assertTrue(new.newSince(new).isEmpty())
        assertTrue(new.newSince(old.copy(lists = emptyList())).isEmpty())
    }
}
