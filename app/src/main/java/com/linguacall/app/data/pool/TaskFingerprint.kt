package com.linguacall.app.data.pool

import org.json.JSONArray
import org.json.JSONObject
import java.text.Normalizer

/**
 * What makes two tasks "the same task": pure functions over an exercise in its JSON form
 * ([com.linguacall.app.model.toJsonObject]), no I/O. A line-for-line port of the web app's
 * `worker/taskFingerprint.js` — the hashes MUST come out identical, because a pool imported from the
 * web's D1 database is compared against freshly generated tasks using the stored `exact_hash`,
 * `simhash`, `b0..b3` and `keywords`.
 *
 * Three layers, cheapest first: exact (identical normalised text), near text (SimHash of word
 * shingles) and same logic (the same distinctive content words or the same accepted answers).
 */
object TaskFingerprint {

    val LONG_TYPES = setOf("listening", "reading_comprehension", "true_false", "writing")

    private val STOP = (
        "the and for that with this from have has had was were are been being will would could should their there which while about into than then them they these those what when where who whom whose your " +
            "you not but can also its over such more most some any each other only very just between during after before under again further once here both few own same too out off per via said says does did doing make made many much " +
            "like well back even still around because however although though through against among within without often usually people person things thing way ways"
        ).split(' ').toSet()

    private val COMBINING = Regex("[\\u0300-\\u036f]")
    private val NOT_WORD = Regex("[^\\p{L}\\p{N}\\s]")
    private val SPACES = Regex("\\s+")

    /** Lowercase, accents and punctuation removed, single spaces — the form every comparison works on. */
    fun norm(s: String?): String =
        Normalizer.normalize((s ?: "").lowercase(), Normalizer.Form.NFKD)
            .replace(COMBINING, "")
            .replace(NOT_WORD, " ")
            .replace(SPACES, " ")
            .trim()

    private fun words(s: String?): List<String> {
        val n = norm(s)
        return if (n.isEmpty()) emptyList() else n.split(' ')
    }

    /** FNV-1a over UTF-16 units, 32-bit (Kotlin Int multiplication wraps exactly like Math.imul). */
    private fun fnv(s: String, seed: Int): Int {
        var h = seed
        for (c in s) {
            h = h xor c.code
            h *= 16777619
        }
        return h
    }

    private fun hex32(n: Int): String = String.format("%08x", n)

    /** 64-bit non-cryptographic hash, 16 hex chars. */
    fun hash64(s: String): String = hex32(fnv(s, 0x811c9dc5.toInt())) + hex32(fnv(s, 0x9747b28c.toInt()))

    class SimHash(val hex: String, val bands: IntArray)

    /** 64-bit SimHash over word shingles. */
    fun simhash(text: String): SimHash {
        val w = words(text)
        val size = if (w.size >= 40) 3 else 2
        val shingles = if (w.size <= size) {
            listOf(w.joinToString(" "))
        } else {
            List(w.size - size + 1) { i -> w.subList(i, i + size).joinToString(" ") }
        }
        val votes = IntArray(64)
        for (sh in shingles) {
            val hi = fnv(sh, 0x811c9dc5.toInt())
            val lo = fnv(sh, 0x9747b28c.toInt())
            for (i in 0 until 32) {
                votes[i] += if ((hi ushr i) and 1 == 1) 1 else -1
                votes[32 + i] += if ((lo ushr i) and 1 == 1) 1 else -1
            }
        }
        var hi = 0
        var lo = 0
        for (i in 0 until 32) {
            if (votes[i] > 0) hi = hi or (1 shl i)
            if (votes[32 + i] > 0) lo = lo or (1 shl i)
        }
        return SimHash(hex32(hi) + hex32(lo), intArrayOf(hi ushr 16, hi and 0xffff, lo ushr 16, lo and 0xffff))
    }

    fun hamming(hexA: String, hexB: String): Int =
        java.lang.Long.bitCount(hexA.substring(0, 8).toLong(16) xor hexB.substring(0, 8).toLong(16)) +
            java.lang.Long.bitCount(hexA.substring(8).toLong(16) xor hexB.substring(8).toLong(16))

    /** The distinctive content words of a text (up to 12), space separated: the most frequent, then the longest. */
    fun keywordsOf(text: String): String {
        val counts = LinkedHashMap<String, Int>()
        for (w in words(text)) {
            if (w.length >= 4 && w !in STOP && !w.all { it.isDigit() }) counts[w] = (counts[w] ?: 0) + 1
        }
        return counts.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenByDescending { it.key.length }.thenBy { it.key })
            .take(12)
            .map { it.key }
            .sorted()
            .joinToString(" ")
    }

    fun jaccard(a: String, b: String): Double {
        val x = a.split(' ').filter { it.isNotEmpty() }.toSet()
        val y = b.split(' ').filter { it.isNotEmpty() }.toSet()
        if (x.isEmpty() || y.isEmpty()) return 0.0
        val both = x.count { it in y }
        return both.toDouble() / (x.size + y.size - both)
    }

    private fun JSONObject.str(name: String): String? = if (has(name) && !isNull(name)) optString(name) else null

    private fun JSONArray?.objects(): List<JSONObject> =
        if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

    private fun JSONArray?.strings(): List<String> =
        if (this == null) emptyList() else (0 until length()).map { if (isNull(it)) "" else optString(it) }

    private fun optionText(options: JSONArray?, i: Int): String =
        if (options != null && i >= 0 && i < options.length() && !options.isNull(i)) options.optString(i) else ""

    /** Every text the learner reads, in order. */
    fun bodyOf(ex: JSONObject): String {
        val parts = ArrayList<String?>()
        fun questions(qs: JSONArray?) {
            for (q in qs.objects()) {
                parts.add(q.str("prompt"))
                parts.addAll(q.optJSONArray("options").strings())
            }
        }
        fun matching(groups: JSONArray?) {
            for (g in groups.objects()) {
                parts.addAll(g.optJSONArray("options").strings())
                for (i in g.optJSONArray("items").objects()) parts.add(i.str("prompt"))
            }
        }
        when (ex.optString("type")) {
            "single_choice", "multiple_choice" -> { parts.add(ex.str("prompt")); parts.addAll(ex.optJSONArray("options").strings()) }
            "word_form", "fill_blank" -> { parts.add(ex.str("promptTemplate")); parts.add(ex.str("baseWord")) }
            "true_false" -> {
                parts.add(ex.str("passage"))
                for (s in ex.optJSONArray("statements").objects()) parts.add(s.str("statement"))
            }
            "writing" -> {
                parts.add(ex.str("prompt"))
                val figure = ex.optJSONObject("figure")
                if (figure != null) {
                    parts.add(figure.str("title"))
                    parts.addAll(figure.optJSONArray("categories").strings())
                    for (s in figure.optJSONArray("series").objects()) parts.add(s.str("name"))
                }
            }
            "listening" -> {
                parts.add(ex.str("title")); parts.add(ex.str("script")); parts.add(ex.str("blankPreamble"))
                questions(ex.optJSONArray("questions"))
                for (b in ex.optJSONArray("blanks").objects()) parts.add(b.str("promptTemplate"))
                matching(ex.optJSONArray("matching"))
            }
            else -> {
                parts.add(ex.str("title")); parts.add(ex.str("passage")); parts.add(ex.str("gapPreamble"))
                questions(ex.optJSONArray("questions"))
                for (g in ex.optJSONArray("gaps").objects()) parts.add(g.str("promptTemplate"))
                for (s in ex.optJSONArray("statements").objects()) parts.add(s.str("statement"))
                matching(ex.optJSONArray("matching"))
            }
        }
        return parts.filter { it != null && it.trim().isNotEmpty() }.joinToString(" \n ")
    }

    /** The accepted answers behind a task, normalised and sorted: two tasks with the same ones test the same thing however they are worded. */
    fun answersOf(ex: JSONObject): String {
        val out = ArrayList<String>()
        fun q(qs: JSONArray?) { for (x in qs.objects()) out.add(optionText(x.optJSONArray("options"), x.optInt("correctIndex", -1))) }
        fun m(gs: JSONArray?) {
            for (g in gs.objects()) for (i in g.optJSONArray("items").objects()) {
                out.add(optionText(g.optJSONArray("options"), i.optInt("correctOptionIndex", -1)))
            }
        }
        when (ex.optString("type")) {
            "single_choice" -> out.add(optionText(ex.optJSONArray("options"), ex.optInt("correctIndex", -1)))
            "multiple_choice" -> {
                val idx = ex.optJSONArray("correctIndices")
                if (idx != null) for (k in 0 until idx.length()) out.add(optionText(ex.optJSONArray("options"), idx.optInt(k, -1)))
            }
            "word_form", "fill_blank" -> out.addAll(ex.optJSONArray("correctAnswers").strings())
            "true_false" -> for (s in ex.optJSONArray("statements").objects()) out.add(s.optString("answer"))
            "writing" -> return "" // the "answers" of a writing task are the same two task types for everyone
            "listening" -> {
                for (b in ex.optJSONArray("blanks").objects()) out.addAll(b.optJSONArray("correctAnswers").strings())
                q(ex.optJSONArray("questions")); m(ex.optJSONArray("matching"))
                for (s in ex.optJSONArray("shortAnswers").objects()) out.addAll(s.optJSONArray("correctAnswers").strings())
            }
            else -> {
                for (b in ex.optJSONArray("gaps").objects()) out.addAll(b.optJSONArray("correctAnswers").strings())
                q(ex.optJSONArray("questions")); m(ex.optJSONArray("matching"))
                for (s in ex.optJSONArray("statements").objects()) out.add(s.optString("answer"))
                for (s in ex.optJSONArray("shortAnswers").objects()) out.addAll(s.optJSONArray("correctAnswers").strings())
            }
        }
        val list = out.map(::norm).filter { it.isNotEmpty() }
        return if (list.isEmpty()) "" else list.sorted().joinToString("|")
    }

    private val SUMMARY_JUNK = Regex("[^\\p{L}\\p{N}\\s.,;:'\"()\\-?!%/&]")

    /** A short human label: the title when there is one, else the first words. It is what the "avoid these" list shown to the model is made of. */
    fun summaryOf(ex: JSONObject): String {
        val title = ex.str("title")?.trim()?.takeIf { it.isNotEmpty() }
        fun first(s: String?, n: Int) = (s ?: "").trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.take(n).joinToString(" ")
        val type = ex.optString("type")
        val text = title ?: when (type) {
            "writing" -> first(ex.str("prompt"), 16)
            "single_choice", "multiple_choice" -> first(ex.str("prompt"), 10)
            else -> first(listOf("promptTemplate", "passage", "script", "prompt").firstNotNullOfOrNull { ex.str(it)?.takeIf { v -> v.isNotEmpty() } }, 12)
        }
        return text.replace(Regex("[\\r\\n\\t]+"), " ").replace(SUMMARY_JUNK, "").take(90).trim()
    }

    class Fingerprint(
        val exact: String,
        val answer: String?,
        val simhash: String,
        val bands: IntArray,
        val keywords: String,
        val words: Int,
        val summary: String,
        val long: Boolean
    )

    /** Everything the pool stores to recognise this task later. */
    fun fingerprint(ex: JSONObject): Fingerprint {
        val body = bodyOf(ex)
        val n = norm(body)
        val sim = simhash(body)
        val answers = answersOf(ex)
        return Fingerprint(
            exact = hash64(n),
            answer = if (answers.isNotEmpty()) hash64(answers) else null,
            simhash = sim.hex,
            bands = sim.bands,
            keywords = keywordsOf(body),
            words = if (n.isNotEmpty()) n.split(' ').size else 0,
            summary = summaryOf(ex),
            long = ex.optString("type") in LONG_TYPES
        )
    }

    private const val NEAR_TEXT_LONG = 8
    private const val NEAR_TEXT_SHORT = 6
    private const val SAME_LOGIC_SHORT = 22
    private const val TOPIC_OVERLAP = 0.5
    private const val ANSWERS_AND_TOPIC = 0.3

    class Stored(val exact: String, val answer: String?, val simhash: String, val keywords: String)

    /** null when [a] and [b] are different tasks; otherwise why they are the same: exact | near_text | same_topic | same_answers | same_logic. */
    fun duplicateReason(a: Fingerprint, b: Stored): String? {
        if (a.exact == b.exact) return "exact"
        val d = hamming(a.simhash, b.simhash)
        if (a.long) {
            if (d <= NEAR_TEXT_LONG) return "near_text"
            val j = jaccard(a.keywords, b.keywords)
            if (j >= TOPIC_OVERLAP) return "same_topic"
            if (a.answer != null && a.answer == b.answer && j >= ANSWERS_AND_TOPIC) return "same_answers"
            return null
        }
        if (d <= NEAR_TEXT_SHORT) return "near_text"
        if (a.answer != null && a.answer == b.answer && d <= SAME_LOGIC_SHORT) return "same_logic"
        return null
    }
}
