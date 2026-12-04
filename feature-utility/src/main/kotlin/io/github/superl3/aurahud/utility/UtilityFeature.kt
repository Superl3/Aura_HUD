package io.github.superl3.aurahud.utility

import android.content.Context
import io.github.superl3.aurahud.contract.*

/** Session C entry point. Does not create XR sessions or own Activity lifecycle. */
object UtilityFeature {
    fun create(context: Context): UtilityController = UtilityController(
        AndroidUtilityEnvironment(context), AndroidMemoStore(context)
    )

    // Retain the original explicitly mock entry points for compatibility.
    fun mockDashboard(): DashboardData = FakeData.dashboard()
    fun mockNotifications() = HudContent.Notifications(listOf(FakeData.notification()))
}
