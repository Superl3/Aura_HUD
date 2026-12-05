package io.github.superl3.aurahud.systemcontrol

/** Only specific navigation requests, never arbitrary accessibility action IDs. */
enum class XrSystemAction { LAUNCHER, QUICK_SETTINGS, RECENTER }

enum class XrActionOutcome {
    REQUESTED, PERMISSION_REQUIRED, UNAVAILABLE, NOT_VERIFIED, DENIED, REJECTED
}

/** Inject the already user-enabled E4 service; V never owns or enables a service. */
fun interface XrSystemActionExecutor {
    suspend fun execute(action: XrSystemAction, stillAuthorized: () -> Boolean): XrActionOutcome
}

internal data class SystemActionDescriptor(val id: Int, val label: String)

/**
 * Recenter is ID 21 on the inspected stock Aura build, but MENU on Android 36.
 * Never dispatch based on this ID alone. Even with a matching build, require the
 * runtime advertised action to match the installed localized SystemUI label.
 */
internal object XrActionPolicy {
    const val INSPECTED_FINGERPRINT =
        "androidxr/axros/axrpuck:14/UXP4.261012.001.O5/16646113:user/release-keys"

    data class Binding(val id: Int, val requiredLabelResource: String?)

    fun binding(action: XrSystemAction, fingerprint: String): Binding? = when (action) {
        XrSystemAction.QUICK_SETTINGS -> Binding(5, null)
        XrSystemAction.LAUNCHER -> if (fingerprint == INSPECTED_FINGERPRINT)
            Binding(14, "accessibility_system_action_all_apps_label") else null
        XrSystemAction.RECENTER -> if (fingerprint == INSPECTED_FINGERPRINT)
            Binding(21, "accessibility_system_action_xr_recenter_label") else null
    }

    fun matches(binding: Binding, actions: List<SystemActionDescriptor>, expectedLabel: String?): Boolean {
        val entry = actions.singleOrNull { it.id == binding.id } ?: return false
        return if (binding.requiredLabelResource == null) true
        else !expectedLabel.isNullOrBlank() && entry.label == expectedLabel
    }
}
