package io.github.superl3.aurahud.systemcontrol

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Public AccessibilityService API only. Supply a live, user-enabled service
 * from E4. No raw key injection, direct protected broadcasts, or hidden Binder.
 */
class AndroidAccessibilitySystemActions(
    private val connectedService: () -> AccessibilityService?,
) : XrSystemActionExecutor {
    override suspend fun execute(action: XrSystemAction, stillAuthorized: () -> Boolean): XrActionOutcome =
        withContext(Dispatchers.Main.immediate) {
            if (!stillAuthorized()) return@withContext XrActionOutcome.DENIED
            val binding = XrActionPolicy.binding(action, Build.FINGERPRINT)
                ?: return@withContext XrActionOutcome.NOT_VERIFIED
            val service = connectedService() ?: return@withContext XrActionOutcome.PERMISSION_REQUIRED
            val expectedLabel = binding.requiredLabelResource?.let { systemUiLabel(service, it) }
            val actions = service.systemActions.map { SystemActionDescriptor(it.id, it.label.toString()) }
            if (!XrActionPolicy.matches(binding, actions, expectedLabel))
                return@withContext XrActionOutcome.UNAVAILABLE
            // A stale service reference or changed consent must not dispatch.
            if (!stillAuthorized() || connectedService() !== service)
                return@withContext XrActionOutcome.DENIED
            if (service.performGlobalAction(binding.id)) XrActionOutcome.REQUESTED
            else XrActionOutcome.REJECTED
        }
}

internal fun systemUiLabel(context: Context, name: String): String? = try {
    val resources = context.packageManager.getResourcesForApplication("com.android.systemui")
    val id = resources.getIdentifier(name, "string", "com.android.systemui")
    if (id == 0) null else resources.getString(id)
} catch (_: PackageManager.NameNotFoundException) {
    null
} catch (_: android.content.res.Resources.NotFoundException) {
    null
}
