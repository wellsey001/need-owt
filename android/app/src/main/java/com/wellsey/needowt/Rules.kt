package com.wellsey.needowt

import java.text.Normalizer

/** The rules for names, quantities and aisles: the same ones as the web version's logic.js, tested against the same examples. */
object Rules {
    private val ES = Regex("(ch|sh|ss|x|o)es$")
    private val MARKS = Regex("[\\u0300-\\u036f]")
    private val GAPS = Regex("[^a-z0-9]+")

    /** One word without a plural ending. */
    private fun stem(w: String) = when {
        w.length <= 3 -> w
        w.endsWith("ies") -> w.dropLast(3) + "y"
        ES.containsMatchIn(w) -> w.dropLast(2)
        w.endsWith("s") && !w.endsWith("ss") -> w.dropLast(1)
        else -> w
    }

    fun words(s: String): List<String> = Normalizer.normalize(s, Normalizer.Form.NFD).replace(MARKS, "").lowercase()
        .replace("'", "").replace("’", "").split(GAPS).filter { it.isNotEmpty() }.map(::stem)

    /** Two names with the same key are the same thing: "Tomato" and "tomatoes". */
    fun key(s: String) = words(s).joinToString(" ").ifEmpty { s.trim().lowercase() }

    private const val UNITS = "kg|g|ml|cl|l|lb|lbs|oz|litres?|liters?|pints?|packs?|packets?|tins?|cans?|bottles?|bags?|boxes|box|jars?|loaves|loaf|bunch|bunches|tubs?|rolls?"
    private val FRONT = Regex("^(\\d+(?:[.,]\\d+)?|½|half(?: an?)?|(?:a )?dozen)(?:\\s*x(?=\\s)|(\\s*(?:$UNITS))(?=\\s))?\\s+(?:of\\s+)?(\\S.*)$", RegexOption.IGNORE_CASE)
    private val TIMES = Regex("^(.*\\S)\\s+x\\s*(\\d+)$", RegexOption.IGNORE_CASE)
    private val BACK = Regex("^(.*\\S)\\s+(\\d+(?:[.,]\\d+)?\\s*(?:$UNITS))$", RegexOption.IGNORE_CASE)
    private val SPACES = Regex("\\s+")
    private val SEVEN_UP = Regex("^7 ?up$", RegexOption.IGNORE_CASE)
    private val AN = Regex(" an?$", RegexOption.IGNORE_CASE)
    private val A = Regex("^a ", RegexOption.IGNORE_CASE)

    private fun tidy(s: String) = s.trim().replaceFirstChar { it.uppercase() }

    /** "2 pints of milk" is Milk, 2 pints. */
    fun parse(text: String): Pair<String, String> {
        val s = text.replace(SPACES, " ").trim()
        if (SEVEN_UP.matches(s)) return s to ""
        TIMES.find(s)?.let { return tidy(it.groupValues[1]) to it.groupValues[2] }
        FRONT.find(s)?.let { m ->
            return tidy(m.groupValues[3]) to (m.groupValues[1].replace(AN, "").replace(A, "") + m.groupValues[2]).trim()
        }
        BACK.find(s)?.let { return tidy(it.groupValues[1]) to it.groupValues[2] }
        return tidy(s) to ""
    }

    private val COMMAS = Regex("\\n|(?<!\\d),|,(?!\\d)")
    private val BULLET = Regex("^\\s*[-•*]\\s*")

    /** Several things typed or pasted at once, split by commas or lines. A comma inside a number (1,5 kg) stays. */
    fun split(text: String) = text.split(COMMAS).map { it.replace(BULLET, "").trim() }.filter { it.isNotEmpty() }
}

class Aisle(val id: String, val name: String, val words: List<String>)

class Aisles(val all: List<Aisle>) {
    private val map = HashMap<String, String>()
    private var longest = 1

    init {
        for (a in all) for (w in a.words) {
            val k = Rules.words(w)
            map[k.joinToString(" ")] = a.id
            longest = maxOf(longest, k.size)
        }
    }

    fun known(id: String) = if (all.any { it.id == id }) id else "other"

    /** The longest name we know wins. When two are as long, the last one does: milk chocolate is chocolate. */
    fun guess(text: String): String {
        val w = Rules.words(text)
        for (n in minOf(w.size, longest) downTo 1) {
            if (n == 1) {
                if (w[0] == "frozen") return "frozen"
                if ("tin" in w || "tinned" in w || "canned" in w) return "cupboard"
            }
            for (i in w.size - n downTo 0) map[w.subList(i, i + n).joinToString(" ")]?.let { return it }
        }
        return "other"
    }
}
