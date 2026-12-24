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
