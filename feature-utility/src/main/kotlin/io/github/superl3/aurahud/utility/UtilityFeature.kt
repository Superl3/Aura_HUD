package io.github.superl3.aurahud.utility

import android.content.Context
import io.github.superl3.aurahud.contract.*

/** Session C entry point. Does not create XR sessions or own Activity lifecycle. */
object UtilityFeature {
    @Deprecated("Standalone compatibility only; live M1 must inject HudFeatureOwnership")
    fun create(context: Context): UtilityController = UtilityController(
        AndroidUtilityEnvironment(context), AndroidMemoStore(context)
    )

    /** Live composition must supply M's existing arbiter. Attach its current lease before input. */
    fun create(context: Context, ownership: HudFeatureOwnership): UtilityController = UtilityController(
        AndroidUtilityEnvironment(context), AndroidMemoStore(context), ownership = ownership
    )

    // Retain the original explicitly mock entry points for compatibility.
    fun mockDashboard(): DashboardData = FakeData.dashboard()
    fun mockNotifications() = HudContent.Notifications(listOf(FakeData.notification()))
}
