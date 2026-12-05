package com.linguacall.app.data.network

import android.content.Context
import com.linguacall.app.data.ApiKeyStore
import com.linguacall.app.data.ApiProvider
import java.util.concurrent.ConcurrentHashMap

/**
 * One place that decides what to do when a request is refused — a port of the web app's
 * `js/network/keyRotation.js`.
 *
 *  - [withKeyRotation] tries the key list [ApiKeyStore] hands out (primary, then backups) and moves on to the next
 *    key on key-specific failures: HTTP 401 / 402 / 403 / 429, or a 400 whose message says the key is invalid / expired /
 *    revoked. Any other failure (network, 5xx, a bad request) is the request's problem, not the key's, and is returned as is.
 *    A key that just failed is tried last for a while, so a dead primary key doesn't cost a round trip per call.
 *  - [withModelRotation] tries the learner's own model list (Settings -> model rotation) in priority order and moves on when
 *    the failure is the MODEL's: gone, overloaded, out of quota (Gemini limits are per model) or an empty answer. Key
 *    problems are NOT retried on other models — that would only repeat them.
 */
object KeyRotation {

    /** What a failed attempt looked like: the HTTP status when there was one, and the message. */
    interface Failure {
        val status: Int?
        val reason: String
    }

    private val KEY_STATUSES = setOf(401, 402, 403, 429)
    private val KEY_MESSAGE = Regex("api[\\s_-]?key|invalid[\\s_-]?(?:api|key|token|credential)|expired|revoked|quota|billing|credit", RegexOption.IGNORE_CASE)
    private fun cooldownMs(status: Int?) = if (status == 429) 60_000L else 10 * 60_000L
    private val cooling = ConcurrentHashMap<String, Long>()

    fun isKeyFailure(status: Int?, reason: String): Boolean {
        if (status in KEY_STATUSES) return true
        return status == 400 && KEY_MESSAGE.containsMatchIn(reason)
    }

    private val MODEL_STATUSES = setOf(404, 500, 502, 503, 504)
    private val MODEL_MESSAGE = Regex("overload|high demand|unavailable|no longer available|capacity|model", RegexOption.IGNORE_CASE)
    private const val MODEL_COOLDOWN_MS = 60_000L
    private val coolingModels = ConcurrentHashMap<String, Long>()

    fun isModelFailure(status: Int?, reason: String): Boolean {
        if (status == 429 || status in MODEL_STATUSES) return true
        if (status == 400) return !isKeyFailure(status, reason) && MODEL_MESSAGE.containsMatchIn(reason)
        return status == null && Regex("empty response", RegexOption.IGNORE_CASE).containsMatchIn(reason)
    }

    /**
     * Runs [attempt] over [keys]; returns the first result that is not a key failure, else the last failure.
     * [failureOf] says whether (and how) a result is a failure.
     */
    suspend fun <T> withKeyRotation(keys: List<String>, failureOf: (T) -> Pair<Int?, String>?, noKey: () -> T, attempt: suspend (String) -> T): T {
        val usable = keys.filter { it.isNotBlank() }
        if (usable.isEmpty()) return noKey()
        val now = System.currentTimeMillis()
        val live = usable.filter { (cooling[it] ?: 0L) <= now }
        val order = if (live.isNotEmpty()) live + usable.filter { it !in live } else usable
        var last: T? = null
        for (key in order) {
            val result = attempt(key)
            val failure = failureOf(result)
            if (failure == null || !isKeyFailure(failure.first, failure.second)) {
                cooling.remove(key)
                return result
            }
            cooling[key] = System.currentTimeMillis() + cooldownMs(failure.first)
            last = result
        }
        return last!!
    }

    /** Runs [attempt] over [models] in priority order (a model that just failed goes last for a minute). Returns the first success, else the last failure. */
    suspend fun <T> withModelRotation(providerId: String, models: List<String>, failureOf: (T) -> Pair<Int?, String>?, attempt: suspend (String) -> T): T {
        val list = models.filter { it.isNotBlank() }.distinct()
        val now = System.currentTimeMillis()
        fun id(m: String) = "$providerId:$m"
        val live = list.filter { (coolingModels[id(it)] ?: 0L) <= now }
        val order = live + list.filter { it !in live }
        var last: T? = null
        for (model in order) {
            val result = attempt(model)
            val failure = failureOf(result)
            if (failure == null) { coolingModels.remove(id(model)); return result }
            last = result
            if (!isModelFailure(failure.first, failure.second)) return result
            coolingModels[id(model)] = System.currentTimeMillis() + MODEL_COOLDOWN_MS
        }
        return last!!
    }

    /**
     * The app-wide handle to the encrypted key store, so a request made with one key and one model (every call site hands
     * [ChatTurnClient] the primary pair) can still rotate over the backup keys and the model list.
     */
    @Volatile private var store: ApiKeyStore? = null

    fun init(context: Context) {
        if (store == null) store = ApiKeyStore(context.applicationContext)
    }

    /** [primary] first, then the other keys the learner stored for [provider]. */
    fun keysFor(provider: ApiProvider, primary: String): List<String> {
        val all = store?.getAllKeys(provider).orEmpty()
        return if (primary in all) listOf(primary) + all.filter { it != primary } else listOf(primary) + all
    }

    /** The model rotation for [provider] when it applies to a request whose model is [model] (the top of the list), else just [model]. */
    fun modelsFor(provider: ApiProvider, model: String): List<String> {
        val list = store?.getModels(provider).orEmpty()
        return if (list.size > 1 && list.first() == model) list else listOf(model)
    }
}
