package io.github.superl3.aurahud.transport

import io.github.superl3.aurahud.contract.*
import io.github.superl3.aurahud.transport.wire.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.receiveAsFlow

/** One lifetime owner for state and pending imports. No Android or socket dependency. */
internal class AuthenticatedInbox {
    private val store = CompanionSnapshotStore()
    val state = store.state
    private val queued = Channel<CompanionDelivery<CompanionText>>(16)
    private val previews = LinkedHashSet<CompanionDelivery<CompanionText>>()
    val imports = queued.receiveAsFlow().filter { acceptsImport(it) }
    private var wireRevision = 0L

    @Synchronized fun begin(): CompanionGeneration {
        clearImports()
        wireRevision = 0
        return store.beginAuthenticated()
    }
    @Synchronized fun reset(next: ConnectionState) {
        store.reset(next)
        clearImports()
        wireRevision = 0
    }
    @Synchronized fun end(expected: CompanionGeneration, next: ConnectionState): Boolean {
        if (!store.end(expected, next)) return false
        clearImports()
        wireRevision = 0
        return true
    }
    @Synchronized fun receive(expected: CompanionGeneration, payload: Payload): Boolean {
        if (state.value.generation !== expected) return false
        return when (payload) {
            is Payload.Snapshot -> {
                // A delayed older snapshot must not replace a newer complete view.
                if (payload.revision <= wireRevision) true
                else if (payload.items.any { it.origin != DataOrigin.COMPANION }) false
                else if (store.replaceNotifications(expected, payload.items)) {
                    wireRevision = payload.revision
                    true
                } else false
            }
            is Payload.Core -> {
                // AUH2 never consumes v1 notification deltas.
                val dashboard = (payload.message as? CompanionMessage.Dashboard)?.data
                dashboard != null && dashboard.origin == DataOrigin.COMPANION &&
                    store.replaceDashboard(expected, dashboard)
            }
            is Payload.Auxiliary, is Payload.AuxiliaryEnd -> false // Puck is the only offer initiator.
            is Payload.Text -> {
                if (previews.size >= 16 || payload.text.isBlank() || payload.text.length > 4096) return false
                val text = CompanionText(
                    if (payload.kind == TextKind.MEMO) CompanionTextKind.MEMO else CompanionTextKind.TELEPROMPTER,
                    payload.text
                )
                val delivery = CompanionDelivery(expected, text)
                previews.add(delivery)
                if (queued.trySend(delivery).isSuccess) true else {
                    previews.remove(delivery)
                    false
                }
            }
        }
    }
    @Synchronized fun acceptsImport(delivery: CompanionDelivery<CompanionText>): Boolean =
        state.value.accepts(delivery) && delivery in previews

    /** Single-use approval. M must recheck the generation at the actual storage/UI boundary. */
    @Synchronized fun approve(delivery: CompanionDelivery<CompanionText>): Boolean =
        acceptsImport(delivery) && previews.remove(delivery)

    @Synchronized fun discard(delivery: CompanionDelivery<CompanionText>) {
        previews.remove(delivery)
    }

    private fun clearImports() {
        previews.clear()
        while (queued.tryReceive().isSuccess) Unit
    }
}
