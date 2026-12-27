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

    fun tidy(s: String) = s.trim().replaceFirstChar { it.uppercase() }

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

    /**
     * A list's notes after an edit. [was] is what they said when the person started, [mine] is what they left, and
     * [now] is what they say by then. If someone else has changed them in between, both people's lines are kept.
     */
    fun mergeNotes(now: String, was: String, mine: String): String {
        if (now == was) return mine
        val n = now.split("\n"); val w = was.split("\n"); val m = mine.split("\n")
        val kept = m.filter { it.isBlank() || it !in w || it in n }
        return (kept + n.filter { it.isNotBlank() && it !in w && it !in m }).joinToString("\n").trim()
    }

    private val COMMAS = Regex("\\n|(?<!\\d),|,(?!\\d)")
    private val BULLET = Regex("^\\s*[-•*]\\s*")

    /** Several things typed or pasted at once, split by commas or lines. A comma inside a number (1,5 kg) stays. */
    fun split(text: String) = text.split(COMMAS).map { it.replace(BULLET, "").trim() }.filter { it.isNotEmpty() }
}

class Aisle(val id: String, val name: String, val words: List<String>)

class Aisles(val all: List<Aisle>) {
    val map = HashMap<String, String>()
    var longest = 1
        private set

    init {
        for (a in all) for (w in a.words) {
            val k = Rules.words(w)
            map[k.joinToString(" ")] = a.id
            longest = maxOf(longest, k.size)
        }
    }

    fun known(id: String) = if (all.any { it.id == id }) id else "other"

    /** In the order they come in a shop. Any it doesn't mention keep their usual place at the end. */
    fun inOrder(order: List<String>): List<Aisle> = order.mapNotNull { id -> all.firstOrNull { it.id == id } } + all.filter { it.id !in order }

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

/** Something to add. [on] is whether it starts ticked, and [hint] is the fuller wording, which helps find its aisle. */
data class Thing(val name: String, val qty: String = "", val on: Boolean = true, val hint: String = name)

/** Reads recipes, messages and speech. The same rules as the web version's Reader. */
class Reader(units: String, small: String, basics: List<String>, together: List<String>, heads: List<String>, private val aisles: Aisles) {
    private val basics = basics.map(Rules::key).toSet()
    private val together = together.map { t -> Rules.words(t).filter { it != "and" } }
    private val heads = heads.map { Rules.words(it)[0] }.toSet()
    private val small = Regex("^(?:$small)$", RegexOption.IGNORE_CASE)
    private val amount = rx("^(?:about |approx\\.? |around )?((?:$FRACTION)(?:\\s*(?:-|–|to)\\s*(?:$FRACTION))?)(\\s*x\\s*\\d+(?:[.,]\\d+)?)?(?:\\s*($units|$small)\\b\\.?)?(?:\\s+($units)\\b)?\\s+(?:of\\s+)?(?:(?:heaped|level|large|medium|small|big|generous|good|ripe)(?:[- ]sized)?\\s+)*(\\S.*)$")
    private val loose = rx("^(?:(?:a|an|some|the)\\s+)?(?:(?:good|large|small|generous|big)\\s+)?(?:($small)\\s+(?:of\\s+)?)(\\S.*)$")

    /** "2 x 400g tins chopped tomatoes, drained" is Chopped tomatoes, 2 x 400g tins. Spoonfuls are left out: you buy a jar. */
    fun thing(line: String): Thing {
        var s = line.replace(SPACES, " ").replace(BULLET, "").replace(BRACKETS, "").replace(DECIMAL, "$1.").split(ENDS)[0].trim()
        var qty = ""
        val m = amount.find(s)
        if (m != null) {
            val (first, times, unit, pack, rest) = m.destructured
            val n = first.lowercase().replace(HALF_A, "half").replace(Regex("^a dozen$"), "dozen")
            val one = n == "a" || n == "an"
            if (!small.matches(unit)) {
                val num = NUMBERS[n] ?: if (one) "1" else n
                val gap = if (unit.isNotEmpty() && !METRIC.matches(unit)) " " else ""
                qty = (num + times + (if (unit.isEmpty()) "" else gap + unit) + (if (pack.isEmpty()) "" else " $pack")).replaceFirst(TIMES, " x ")
                if (qty == "1" && one) qty = ""
            }
            s = rest
        } else loose.find(s)?.let { s = it.groupValues[2] }
        s = s.replace(CUT_FIRST, "").replace(CHOPPED_FIRST, "").replace(SOME_FIRST, "").replace(SERVING, "").replace(CUT_LAST, "").replace(STOPS, "")
        return Thing(Rules.tidy(s).take(120), qty.trim().take(40))
    }

    /** A line of a saved meal, as it's shown for editing ("Mince, 500g") and read back. */
    fun mealLine(text: String): Thing = MEAL.find(text.trim())?.let { Thing(Rules.tidy(it.groupValues[1]), it.groupValues[2]) } ?: thing(text)

    /** Ingredients from a recipe. Water and salt start unticked, because you'll have them. */
    fun recipe(lines: List<String>) = tidyUp(lines.map(::thing)).map { it.copy(on = Rules.key(it.name) !in basics) }

    /** Splits at "and", except in things like salt and vinegar crisps. */
    fun ands(s: String): List<String> {
        val t = s.trim().split(SPACES)
        val w = t.map { Rules.words(it).joinToString(" ") }
        val out = arrayListOf(ArrayList<String>())
        t.forEachIndexed { i, x ->
            val joins = JOIN.matches(x)
            val kept = joins && i > 0 && together.any { p -> w[i - 1] == p[0] && p.drop(1).withIndex().all { (n, y) -> w.getOrNull(i + 1 + n) == y } }
            if (joins && !kept) out += ArrayList<String>() else out.last() += x
        }
        return out.map { it.joinToString(" ") }.filter { it.isNotEmpty() }
    }

    /** What a message or a pasted note is asking for. Things it recognises start ticked. */
    fun message(text: String): List<Thing> = tidyUp(Rules.split(text.replace(LINK, " ")).filter { it.length <= 140 }.flatMap(::ands)
        .map { thing(it.replace(HELLO, "").replace(ASKING, "").replace(GET, "").replace(THANKS, "")) })
        .map { it.copy(on = aisles.guess(it.name) != "other" && it.name.split(" ").size <= 5) }

    /** Whatever's been pasted: a list of ingredients, or a message asking for things. */
    fun read(text: String) = if (text.trim().contains('\n')) recipe(Rules.split(text)) else message(text)

    private fun tidyUp(things: List<Thing>): List<Thing> {
        val seen = HashSet<String>()
        return things.filter { t -> t.name.length >= 2 && t.name.any { it in 'a'..'z' || it in 'A'..'Z' } && seen.add(Rules.key(t.name)) }.take(80)
    }

    /** Speech comes without commas: "milk eggs and two loaves" becomes "milk, eggs, 2 loaves". */
    fun spoken(text: String): String {
        val out = ArrayList<String>()
        for (chunk in text.split(",").flatMap(::ands)) {
            val raw = chunk.split(SPACES).map { NUMBERS[it.lowercase()] ?: it }
            val w = raw.map { Rules.words(it).joinToString(" ") }
            var now = ArrayList<String>()
            var has = false
            var i = 0
            while (i < raw.size) {
                var n = minOf(raw.size - i, aisles.longest)
                while (n > 0 && w.subList(i, i + n).joinToString(" ") !in aisles.map) n--
                val joined = AND.matches(raw[i]) || (i > 0 && AND.matches(raw[i - 1]))
                if (has && !joined && (raw[i][0].isDigit() || (n > 0 && !(n == 1 && w[i] in heads)))) { out += now.joinToString(" "); now = ArrayList(); has = false }
                now += raw.subList(i, i + maxOf(1, n))
                if (n > 0) has = true
                i += maxOf(1, n)
            }
            if (now.isNotEmpty()) out += now.joinToString(" ")
        }
        return out.joinToString(", ")
    }

    private companion object {
        fun rx(s: String) = Regex(s, RegexOption.IGNORE_CASE)
        const val FRACTION = "\\d+(?:[.,/]\\d+)?(?:\\s*[½¼¾⅓⅔⅛]|\\s\\d/\\d)?|[½¼¾⅓⅔⅛]|half an?|half|an?(?=\\s)|one|two|three|four|five|six|seven|eight|nine|ten|twelve|a dozen|dozen"
        val NUMBERS = mapOf("one" to "1", "two" to "2", "three" to "3", "four" to "4", "five" to "5", "six" to "6", "seven" to "7", "eight" to "8", "nine" to "9", "ten" to "10", "twelve" to "12")
        const val HOW = "(?:finely|roughly|thinly|freshly|coarsely)?\\s*"
        const val CUTS = "sliced|diced|crushed|peeled|grated|minced|melted|beaten|softened|halved|quartered|deseeded|trimmed|drained|rinsed|ground"
        val SPACES = Regex("\\s+")
        val BULLET = Regex("^\\s*[-•*▢☐✓]\\s*")
        val BRACKETS = Regex("\\s*\\([^)]*\\)")
        val DECIMAL = Regex("(\\d),(?=\\d)")
        val ENDS = Regex("[,;]| [–—-] ")
        val HALF_A = Regex("^half an?$")
        val METRIC = rx("^(?:kg|g|ml|cl|l)$")
        val TIMES = Regex("\\s*x\\s*")
        val CUT_FIRST = rx("^$HOW(?:$CUTS)\\s+")
        val CHOPPED_FIRST = rx("^(?:finely|roughly) chopped\\s+")
        val SOME_FIRST = rx("^(?:some|the|more|fresh)\\s+")
        val SERVING = rx("\\s+(?:to taste|to serve|to garnish|to decorate|for (?:serving|frying|dusting|greasing|brushing|garnish)|plus .*|if (?:you|needed|liked).*|optional|or .*)$")
        val CUT_LAST = rx("\\s+$HOW(?:chopped|$CUTS)$")
        val STOPS = Regex("[.!?:]+$")
        val MEAL = rx("^(.*\\S),\\s*((?:\\d|[½¼¾⅓⅔⅛]|half|dozen).*)$")
        val JOIN = rx("^(?:and|&|then|also|plus)$")
        val AND = rx("^(?:and|&)$")
        val LINK = Regex("https?://\\S+")
        val HELLO = rx("^(?:(?:hi|hiya|hey|hello|please|pls|also|oh|and|love|mum|dad)[ ,!]+)*")
        val ASKING = rx("^(?:(?:can|could|will|would) (?:you|u|ya)|(?:do you|don't forget|remember)(?: to)?|we(?:'re| are)? (?:out of|need|low on)|we've run out of|run out of|i(?:'ll)? need|need|get|grab|buy|pick up|bring)\\s+")
        val GET = rx("^(?:please |pls )?(?:get|grab|buy|pick up|bring|need)(?: me| us)?\\s+")
        val THANKS = rx("\\s+(?:please|pls|thanks|thank you|ta|cheers|from the shops?|x+)[\\s.!?x]*$")
    }
}
