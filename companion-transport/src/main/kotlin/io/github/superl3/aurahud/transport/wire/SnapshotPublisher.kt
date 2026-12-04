package io.github.superl3.aurahud.transport.wire

import io.github.superl3.aurahud.contract.*

/** Owned by exactly one authenticated phone socket. The source is queried on the main thread. */
internal class SnapshotPublisher(private val mailbox: Mailbox) {
    private var revision = 0L
    private var previous: List<NotificationData>? = null
    private var previousBattery: Int? = null
    private var dashboardSent = false

    @Synchronized fun publish(items: List<NotificationData>) {
        val next = items.toList()
        if (next == previous) return
        // The initial empty snapshot is mandatory, not equivalent to unavailable.
        val nextRevision = Math.addExact(revision, 1L)
        mailbox.replaceSnapshot(Payload.Snapshot(nextRevision, next))
        revision = nextRevision
        previous = next
    }
    @Synchronized fun dashboard(battery: Int?, now: Long) {
        if (dashboardSent && battery == previousBattery) return
        mailbox.replaceDashboard(CompanionMessage.Dashboard(
            DashboardData(now, battery, null, DataOrigin.DEVICE)))
        dashboardSent = true
        previousBattery = battery
    }
}
