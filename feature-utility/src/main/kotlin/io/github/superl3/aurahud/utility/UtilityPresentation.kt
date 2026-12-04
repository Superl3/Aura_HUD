package io.github.superl3.aurahud.utility

import io.github.superl3.aurahud.contract.AuthenticatedCompanionState
import io.github.superl3.aurahud.contract.HudOwnerLease
import io.github.superl3.aurahud.contract.HudState
import kotlinx.coroutines.flow.StateFlow

internal class CompanionBinding(val state: StateFlow<AuthenticatedCompanionState>)

/** Capture the M-issued lease and snapshot identity at production, never when dequeued.
 * Metadata contains no notification bodies; don't log state or render frames. */
class UtilityPresentation internal constructor(
    val state: HudState,
    val lease: HudOwnerLease?,
    internal val binding: CompanionBinding? = null,
    internal val stamp: AuthenticatedCompanionState? = null
) {
    override fun equals(other: Any?): Boolean = other is UtilityPresentation &&
        state == other.state && lease === other.lease && binding === other.binding && stamp == other.stamp
    override fun hashCode(): Int = arrayOf(state, lease, binding, stamp).contentHashCode()
    override fun toString() = "UtilityPresentation(redacted)"
}
