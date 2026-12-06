package io.github.superl3.aurahud.contract

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Capture eligibility is not external transfer consent. M owns these grants;
 * P still verifies Android permission, resource ownership and per-frame freshness.
 * Positive external epochs never repeat within the process ledger. */
data class MediaAuthorization(
    val captureAllowed: Boolean = false,
    val localRecordingAllowed: Boolean = false,
    val imageEpoch: Long? = null,
    val pcmEpoch: Long? = null
) {
    init { require(imageEpoch == null || imageEpoch > 0); require(pcmEpoch == null || pcmEpoch > 0) }
}
class CaptureGrant internal constructor(val recording: Boolean)
class ExternalMediaGrant internal constructor(val epoch: Long, val images: Boolean, val pcm: Boolean)

/** Process-scoped, thread-safe, fail closed. A stopped capture reserves its slot
 * until the owner reports actual completion; a stale stop/revoke cannot affect
 * a replacement capture or external session. No Android resource acquisition here. */
class MediaGrantLedger {
    private val mutable = MutableStateFlow(MediaAuthorization())
    val state: StateFlow<MediaAuthorization> = mutable.asStateFlow()
    private var owner: CaptureGrant? = null
    private var external: ExternalMediaGrant? = null
    private var serial = 0L
    private var active = false
    private var stopping = false

    @Synchronized fun reserve(recording: Boolean): CaptureGrant? {
        if (owner != null) return null
        return CaptureGrant(recording).also { owner=it; active=false; stopping=false; publish() }
    }
    @Synchronized fun activate(grant: CaptureGrant): Boolean {
        if (owner !== grant || stopping || active) return false
        active=true; publish(); return true
    }
    @Synchronized fun approveExternal(grant: CaptureGrant, images: Boolean, pcm: Boolean): ExternalMediaGrant? {
        if (owner !== grant || stopping || external != null || (!images && !pcm)) return null
        if(serial==Long.MAX_VALUE) return null
        return ExternalMediaGrant(++serial,images,pcm).also { external=it; publish() }
    }
    @Synchronized fun permits(grant: CaptureGrant, approval: ExternalMediaGrant): Boolean =
        owner === grant && external === approval && active && !stopping
    @Synchronized fun revokeExternal(grant: CaptureGrant, approval: ExternalMediaGrant): Boolean {
        if (owner !== grant || external !== approval) return false
        external=null; publish(); return true
    }
    @Synchronized fun stop(grant: CaptureGrant): Boolean {
        if (owner !== grant) return false
        stopping=true; active=false; external=null; publish(); return true
    }
    @Synchronized fun finish(grant: CaptureGrant): Boolean {
        if (owner !== grant) return false
        owner=null; external=null; active=false; stopping=false; publish(); return true
    }
    private fun publish() {
        mutable.value=MediaAuthorization(active && !stopping,
            active && !stopping && owner?.recording==true,
            external?.takeIf { it.images }?.epoch, external?.takeIf { it.pcm }?.epoch)
    }
}
