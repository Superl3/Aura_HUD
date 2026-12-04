package io.github.superl3.aurahud

import android.content.Context
import io.github.superl3.aurahud.transport.PuckCompanionTransport

/** One Puck listener lifetime. A replaced Activity cannot close a newer owner.
 * Construction loads saved pairing status only; no network starts automatically. */
internal object ProcessPhone {
    private var owner: Any? = null
    private var current: PuckCompanionTransport? = null
    fun acquire(context: Context, token: Any): PuckCompanionTransport? {
        if (owner === token) return current
        current?.close()
        owner = token
        current = runCatching { PuckCompanionTransport(context.applicationContext) }.getOrNull()
        return current
    }
    fun release(token: Any) {
        if (owner !== token) return
        current?.close()
        current = null
        owner = null
    }
}
