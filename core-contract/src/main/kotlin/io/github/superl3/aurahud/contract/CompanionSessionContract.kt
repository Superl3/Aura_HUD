package io.github.superl3.aurahud.contract

import java.util.Collections
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Local identity minted for every authenticated connection/authorization epoch, never a wire ID or secret. */
class CompanionGeneration

/** Tag at receive/queue time, not at consumption time. Applies also to explicit memo/script imports. */
data class CompanionDelivery<out T>(val generation: CompanionGeneration, val value: T) {
    override fun toString() = "CompanionDelivery(redacted)"
}

/**
 * One atomic connection + authoritative notification snapshot + dashboard. Null notifications means
 * not synchronized/unavailable, empty means authoritative empty. Revision increases on every replacement
 * within the generation. Dashboard's notificationCount is ignored; C derives count from the snapshot.
 * All private data is invalidated on disconnect, policy/permission revocation or peer replacement.
 */
data class AuthenticatedCompanionState(
    val connection: ConnectionState = ConnectionState.DISCONNECTED,
    val generation: CompanionGeneration? = null,
    val revision: Long = 0L,
    val notifications: List<NotificationData>? = null,
    val dashboard: DashboardData? = null
) {
    init {
        require(revision >= 0)
        require((connection == ConnectionState.CONNECTED) == (generation != null))
        require(generation != null || (revision == 0L && notifications == null && dashboard == null))
    }

    fun accepts(delivery: CompanionDelivery<*>): Boolean =
        connection == ConnectionState.CONNECTED && generation === delivery.generation

    /** C/M re-read the current state at consumption/render boundary; reject stale queued snapshots. */
    fun accepts(observed: AuthenticatedCompanionState): Boolean =
        connection == ConnectionState.CONNECTED && observed.connection == ConnectionState.CONNECTED &&
            generation === observed.generation && revision == observed.revision

    override fun toString() = "AuthenticatedCompanionState(connection=$connection, revision=$revision, redacted)"
}

/** V2 live path. Legacy incoming/connection remain for compatibility, not a live notification source. */
interface AuthenticatedCompanionTransport : CompanionTransport {
    val authenticatedState: StateFlow<AuthenticatedCompanionState>
}

/**
 * E owns one instance per transport. Authentication is E's responsibility; call beginAuthenticated only
 * after successful authentication. Replace with a complete filtered snapshot, never replay old notification
 * deltas on reconnect. The transport must scope queued work and reject a stale generation before publish.
 */
class CompanionSnapshotStore {
    private val mutable = MutableStateFlow(AuthenticatedCompanionState())
    val state = mutable.asStateFlow()

    @Synchronized fun beginAuthenticated(): CompanionGeneration {
        val generation = CompanionGeneration()
        mutable.value = AuthenticatedCompanionState(ConnectionState.CONNECTED, generation)
        return generation
    }

    /** Deliberate local teardown or initial connection transition; never called by a stale worker. */
    @Synchronized fun reset(next: ConnectionState = ConnectionState.DISCONNECTED) {
        require(next != ConnectionState.CONNECTED)
        mutable.value = AuthenticatedCompanionState(next)
    }

    /** Old socket callbacks cannot invalidate a newer authenticated generation. */
    @Synchronized fun end(generation: CompanionGeneration, next: ConnectionState = ConnectionState.DISCONNECTED): Boolean {
        require(next != ConnectionState.CONNECTED)
        if (mutable.value.generation !== generation) return false
        reset(next)
        return true
    }

    @Synchronized fun replaceNotifications(generation: CompanionGeneration, items: List<NotificationData>): Boolean {
        val before = mutable.value
        if (before.generation !== generation) return false
        require(items.all { it.origin == DataOrigin.COMPANION || it.origin == DataOrigin.MOCK })
        require(items.map { it.id }.distinct().size == items.size)
        mutable.value = before.copy(revision = before.revision + 1,
            notifications = Collections.unmodifiableList(ArrayList(items)))
        return true
    }

    @Synchronized fun replaceDashboard(generation: CompanionGeneration, data: DashboardData): Boolean {
        val before = mutable.value
        if (before.generation !== generation) return false
        require(data.origin == DataOrigin.COMPANION || data.origin == DataOrigin.MOCK)
        mutable.value = before.copy(revision = before.revision + 1, dashboard = data.copy(notificationCount = null))
        return true
    }
}
