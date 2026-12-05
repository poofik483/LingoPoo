package com.linguacall.app.data.network

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Which model answered each AI request, kept on this device only (Settings -> Model log). One entry per attempt, so a rotation
 * that moved from a failing model to the next shows both. Capped; never sent anywhere. Port of the web app's `js/modelLog.js`.
 */
object ModelLog {

    data class Entry(
        val at: Long,
        val provider: String,
        val model: String,
        val ok: Boolean,
        val status: Int?,
        val reason: String?,
        val purpose: String?
    )

    private const val PREFS = "linguacall_model_log"
    private const val KEY = "log"
    const val LIMIT = 100

    @Volatile private var context: Context? = null

    fun init(appContext: Context) {
        context = appContext.applicationContext
    }

    private fun prefs() = context?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Newest first. */
    @Synchronized
    fun read(): List<Entry> {
        val raw = prefs()?.getString(KEY, null) ?: return emptyList()
        return try {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { i ->
                val o = array.optJSONObject(i) ?: return@mapNotNull null
                Entry(
                    at = o.optLong("at"),
                    provider = o.optString("provider"),
                    model = o.optString("model"),
                    ok = o.optBoolean("ok"),
                    status = if (o.isNull("status")) null else o.optInt("status"),
                    reason = if (o.isNull("reason")) null else o.optString("reason"),
                    purpose = if (o.isNull("purpose")) null else o.optString("purpose")
                )
            }.reversed()
        } catch (e: Exception) {
            emptyList()
        }
    }

    @Synchronized
    fun log(provider: String, model: String, ok: Boolean, status: Int?, reason: String?, purpose: String?) {
        val p = prefs() ?: return
        try {
            val array = try { JSONArray(p.getString(KEY, null) ?: "[]") } catch (e: Exception) { JSONArray() }
            array.put(
                JSONObject()
                    .put("at", System.currentTimeMillis())
                    .put("provider", provider)
                    .put("model", model)
                    .put("ok", ok)
                    .put("purpose", purpose ?: JSONObject.NULL)
                    .put("status", if (ok) JSONObject.NULL else status ?: JSONObject.NULL)
                    .put("reason", if (ok) JSONObject.NULL else (reason ?: "failed").take(160))
            )
            val kept = JSONArray()
            for (i in maxOf(0, array.length() - LIMIT) until array.length()) kept.put(array.get(i))
            p.edit().putString(KEY, kept.toString()).apply()
        } catch (e: Exception) {
            // logging only
        }
    }

    @Synchronized
    fun clear() {
        prefs()?.edit()?.remove(KEY)?.apply()
    }
}
