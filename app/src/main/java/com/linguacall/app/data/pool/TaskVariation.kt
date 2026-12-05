package com.linguacall.app.data.pool

import org.json.JSONArray
import org.json.JSONObject
import kotlin.random.Random

/**
 * A reused task is never served exactly as the last time. These variations cost no AI tokens and change
 * nothing that is being tested: the ORDER of answer options is shuffled (and every correct index
 * remapped with it). Questions keep their order — in a listening or reading part they follow the text —
 * and the wording is untouched. Port of the web app's `js/taskVariation.js`.
 */
object TaskVariation {

    /** Options that only make sense in their written order ("All of the above", "Both A and B", "A. ...") are left alone. */
    private val POSITIONAL = Regex("\\b(all|both|none|neither) of the (above|these|previous)\\b|\\bboth [a-d]\\b|\\b[a-d] and [a-d]\\b|^[a-d][.):]\\s", RegexOption.IGNORE_CASE)

    private fun strings(a: JSONArray?): List<String> = if (a == null) emptyList() else (0 until a.length()).map { a.optString(it) }

    private fun shuffledOrder(options: JSONArray?, random: Random): List<Int>? {
        val list = strings(options)
        if (list.size < 2 || list.any { POSITIONAL.containsMatchIn(it.trim()) }) return null
        val order = list.indices.toMutableList()
        for (i in order.size - 1 downTo 1) {
            val j = random.nextInt(i + 1)
            val t = order[i]; order[i] = order[j]; order[j] = t
        }
        return if (order.withIndex().all { (i, v) -> i == v }) null else order
    }

    /** order[newIndex] = oldIndex -> options reordered. */
    private fun apply(options: JSONArray?, order: List<Int>): JSONArray {
        val list = strings(options)
        return JSONArray(order.map { list[it] })
    }

    private fun remap(order: List<Int>, oldIndex: Int): Int = order.indexOf(oldIndex)

    private fun varyQuestions(questions: JSONArray?, random: Random) {
        if (questions == null) return
        for (i in 0 until questions.length()) {
            val q = questions.optJSONObject(i) ?: continue
            val order = shuffledOrder(q.optJSONArray("options"), random) ?: continue
            q.put("options", apply(q.optJSONArray("options"), order))
            q.put("correctIndex", remap(order, q.optInt("correctIndex", -1)))
        }
    }

    private fun varyMatching(groups: JSONArray?, random: Random) {
        if (groups == null) return
        for (i in 0 until groups.length()) {
            val g = groups.optJSONObject(i) ?: continue
            val order = shuffledOrder(g.optJSONArray("options"), random) ?: continue
            g.put("options", apply(g.optJSONArray("options"), order))
            val items = g.optJSONArray("items") ?: continue
            for (k in 0 until items.length()) {
                val item = items.optJSONObject(k) ?: continue
                item.put("correctOptionIndex", remap(order, item.optInt("correctOptionIndex", -1)))
            }
        }
    }

    /** A copy of the stored task (exerciseToJsonObject form) with shuffled options and a new id. */
    fun variantOf(stored: JSONObject, newId: String, random: Random = Random.Default): JSONObject {
        val v = JSONObject(stored.toString())
        v.put("id", newId)
        when (v.optString("type")) {
            "single_choice" -> shuffledOrder(v.optJSONArray("options"), random)?.let { order ->
                val old = v.optInt("correctIndex", -1)
                v.put("options", apply(v.optJSONArray("options"), order))
                v.put("correctIndex", remap(order, old))
            }
            "multiple_choice" -> shuffledOrder(v.optJSONArray("options"), random)?.let { order ->
                val oldIdx = v.optJSONArray("correctIndices")
                val mapped = (0 until (oldIdx?.length() ?: 0)).map { remap(order, oldIdx!!.optInt(it, -1)) }.sorted()
                v.put("options", apply(v.optJSONArray("options"), order))
                v.put("correctIndices", JSONArray(mapped))
            }
            "listening", "reading_comprehension" -> {
                varyQuestions(v.optJSONArray("questions"), random)
                varyMatching(v.optJSONArray("matching"), random)
            }
        }
        return v
    }
}
