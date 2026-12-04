package io.github.superl3.aurahud.utility

import io.github.superl3.aurahud.contract.*

/** Session C owns dashboard, notifications, memo and teleprompter. */
object UtilityFeature {
    fun mockDashboard(): DashboardData = FakeData.dashboard()
    fun mockNotifications() = HudContent.Notifications(listOf(FakeData.notification()))
}
