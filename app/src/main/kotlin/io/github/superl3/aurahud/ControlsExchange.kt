package io.github.superl3.aurahud

import io.github.superl3.aurahud.contract.FeatureId
import java.util.UUID

/** Foreground-only, single-use in-memory handoff. No text or credentials in Intent/saved state.
 * A recreated caller cannot consume an earlier approval. All methods main-thread confined. */
internal object ControlsExchange {
    enum class Action { HIDE, DASHBOARD, FEATURE, QUESTION, MANAGED, RETRY, EXIT }
    class Request(val token: String, val script: String, val managed: Boolean, val error: String?)
    class Result(val action: Action, val feature: FeatureId? = null, val script: String? = null,
                 val question: String? = null, val model: String? = null, val key: String? = null) {
        override fun toString() = "ControlsResult(redacted)"
    }
    private var request: Request? = null
    private var result: Result? = null
    fun begin(script: String, managed: Boolean, error: String?): Request {
        clear()
        return Request(UUID.randomUUID().toString(), script, managed, error).also { request = it }
    }
    fun lookup(token: String?) = request?.takeIf { it.token == token }
    fun complete(token: String, value: Result): Boolean {
        if (request?.token != token || result != null) return false
        result = value
        return true
    }
    fun consume(token: String): Result? {
        if (request?.token != token) return null
        val value = result
        clear()
        return value
    }
    fun cancel(token: String?) { if (request?.token == token) clear() }
    private fun clear() { request = null; result = null }
}
