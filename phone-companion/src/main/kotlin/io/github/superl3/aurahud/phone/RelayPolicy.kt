package io.github.superl3.aurahud.phone

import android.content.Context

internal data class Filter(val allowed: Set<String>, val body: Boolean, val battery: Boolean, val dismiss: Boolean) {
    fun permits(packageName: String, secret: Boolean, ongoing: Boolean, groupSummary: Boolean): Boolean =
        packageName in allowed && !secret && !ongoing && !groupSummary
}

internal object RelayPolicy {
    private fun prefs(context: Context) = context.getSharedPreferences("relay-policy-v1", Context.MODE_PRIVATE)
    fun read(context: Context): Filter = prefs(context).let {
        Filter(it.getStringSet("apps", emptySet())?.toSet() ?: emptySet(),
            it.getBoolean("body", false), it.getBoolean("battery", false), it.getBoolean("dismiss", false))
    }
    fun save(context: Context, value: Filter) {
        check(prefs(context).edit().putStringSet("apps", value.allowed.toSet())
            .putBoolean("body", value.body).putBoolean("battery", value.battery)
            .putBoolean("dismiss", value.dismiss).commit())
        PhoneLink.policyChanged()
    }
}
