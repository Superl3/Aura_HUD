package io.github.superl3.aurahud.utility

import io.github.superl3.aurahud.contract.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.Locale

/**
 * Activity-scoped, main-thread-confined state owner. M forwards normalized input and
 * renderer actions, collects lease-tagged presentation, and cancels runTicker/observeCompanion on stop.
 * No XR session, permissions, network or physical gesture assumptions here.
 */
class UtilityController(
    private val environment: UtilityEnvironment,
    private val memoStore: MemoStore,
    locale: Locale = Locale.getDefault(),
    private val idleMillis: Long = 15_000,
    private val autoIdleMillis: Long = 90_000,
    private val ownership: HudFeatureOwnership? = null
) {
    init { require(idleMillis > 0 && autoIdleMillis >= idleMillis) }

    private val mutableState = MutableStateFlow(HudState())
    /** Standalone/bootstrap observation only. M1 must use presentation + publishCurrent. */
    val state: StateFlow<HudState> = mutableState.asStateFlow()
    private val mutablePresentation = MutableStateFlow(UtilityPresentation(HudState(), null))
    val presentation: StateFlow<UtilityPresentation> = mutablePresentation.asStateFlow()
    private var lease: HudOwnerLease? = null
    private var companion: CompanionBinding? = null
    private var observed: AuthenticatedCompanionState? = null
    private var snapshotKnown = false
    private var menuFeatures = FeatureId.entries.toList()
    private var capabilities = emptyMap<FeatureId, FeatureCapability>()
    private var locale = locale
    private var active: FeatureId? = null
    private var menuIndex = 0
    private var lastInput = environment.elapsedMillis()
    private var batteryAt: Long? = null
    private var battery: Int? = null

    private var connection = ConnectionState.DISCONNECTED
    private val notifications = linkedMapOf<String, NotificationData>()
    private var count: Pair<Int, DataOrigin>? = null
    private var lastCountTimestamp: Long? = null
    private var selectedNotification: String? = null
    private var notificationDetail = false
    private var detailPage = 0

    private val memoLock = Mutex()
    private var memo: String? = null
    private var memoPages = listOf("")
    private var memoPage = 0

    private var script = ""
    private var scriptPages = listOf("")
    private var scriptPage = 0
    private var scriptOrigin = DataOrigin.DEVICE
    private var playing = false
    private var interval = 2_000L
    private var nextAdvance = 0L
    val isTeleprompterPlaying: Boolean get() = playing
    val teleprompterIntervalMillis: Long get() = interval

    private fun now() = environment.elapsedMillis()
    private fun touch() { lastInput = now() }
    private fun canPresent(): Boolean = ownership == null ||
        (lease != null && lease === ownership.currentLease && lease?.owner == HudOwner.UTILITY)

    private fun resetNavigation() {
        pauseScript()
        active = null
        menuIndex = 0
        selectedNotification = null
        notificationDetail = false
        detailPage = 0
        memoPage = 0
        scriptPage = 0
    }

    /** M has already issued this lease. A fresh return never replays the old view. */
    fun attachPresentation(newLease: HudOwnerLease, initial: HudMode = HudMode.HIDDEN): Boolean {
        require(initial == HudMode.HIDDEN || initial == HudMode.MENU)
        if (ownership?.currentLease !== newLease || newLease.owner != HudOwner.UTILITY) return false
        lease = newLease
        resetNavigation()
        lastInput = now()
        updatePresentation(initial)
        return true
    }

    /** Old asynchronous cleanup cannot detach a newly attached lease. */
    fun detachPresentation(oldLease: HudOwnerLease) {
        if (lease !== oldLease) return
        lease = null
        resetNavigation()
        commit(HudState(), null, null)
    }

    private fun commit(next: HudState, binding: CompanionBinding?, stamp: AuthenticatedCompanionState?) {
        val sensitive = snapshotSensitive(next.mode)
        val frame = UtilityPresentation(next, lease, if (sensitive) binding else null,
            if (sensitive) stamp?.copy(notifications = null, dashboard = null) else null)
        // Envelope equality includes generation/revision, even if visible text is unchanged.
        mutableState.value = next
        mutablePresentation.value = frame
    }

    private fun snapshotSensitive(mode: HudMode) = mode == HudMode.DASHBOARD ||
        (mode == HudMode.ACTIVE && active == FeatureId.NOTIFICATIONS)

    private fun sameEpoch(current: AuthenticatedCompanionState, previous: AuthenticatedCompanionState): Boolean =
        if (current.generation != null) current.accepts(previous)
        else current.connection == previous.connection && previous.generation == null && previous.revision == 0L

    private fun sourceCurrent(binding: CompanionBinding?, stamp: AuthenticatedCompanionState?): Boolean {
        if (binding !== companion) return false
        return if (binding == null) stamp == null
        else stamp != null && sameEpoch(binding.state.value, stamp)
    }

    /** Call at actual render/arbiter boundary, not just when a Flow value was dequeued.
     * The M-owned lease is captured when collection starts. Never re-tag a queued frame.
     * A rejected frame must not be rendered; refresh/re-publish the current frame or hide.
     */
    fun isCurrentPresentation(capturedLease: HudOwnerLease, frame: UtilityPresentation): Boolean {
        if (!canPresent() || capturedLease !== lease || frame.lease !== capturedLease ||
            frame !== presentation.value) return false
        return !snapshotSensitive(frame.state.mode) || sourceCurrent(frame.binding, frame.stamp)
    }

    /** Re-read authoritative state, rebuild if needed, then publish with the original lease.
     * M still checks again before actual renderer handoff if it queues/delays delivery.
     */
    fun currentForRender(capturedLease: HudOwnerLease): UtilityPresentation? {
        if (capturedLease !== lease || !canPresent()) return null
        refresh()
        val frame = presentation.value
        return frame.takeIf { isCurrentPresentation(capturedLease, it) }
    }

    fun publishCurrent(capturedLease: HudOwnerLease): Boolean {
        val frame = currentForRender(capturedLease) ?: return false
        return isCurrentPresentation(capturedLease, frame) && ownership?.publish(capturedLease, frame.state) == true
    }

    private fun updatePresentation(mode: HudMode) {
        if (!canPresent()) return
        // Bound retries; continuous cross-thread changes fail closed rather than expose stale private text.
        repeat(2) {
            val binding = companion
            syncCompanion()
            val stamp = observed
            val next = when (mode) {
                HudMode.HIDDEN -> HudState()
                HudMode.DASHBOARD -> HudState(mode, HudContent.Dashboard(dashboardData()))
                HudMode.MENU -> HudState(mode, menuContent())
                HudMode.ACTIVE -> HudState(mode, activeContent() ?: return)
            }
            if (!canPresent()) return
            if (!snapshotSensitive(mode) || sourceCurrent(binding, stamp)) {
                commit(next, binding, stamp)
                return
            }
        }
        resetNavigation()
        clearCompanionData()
        commit(HudState(), null, null)
    }
    private fun msg(ko: String, en: String) = UtilityText.localized(locale, ko, en)
    private fun mark(text: String, origin: DataOrigin) = UtilityText.markMock(text, origin)
    private fun currentMode() = state.value.mode
    private fun active(feature: FeatureId) = currentMode() == HudMode.ACTIVE && active == feature

    fun setLocale(value: Locale) {
        locale = value
        memoPages = UtilityText.pages(memo.orEmpty(), locale)
        memoPage = memoPage.coerceIn(memoPages.indices)
        scriptPages = UtilityText.pages(script, locale)
        scriptPage = scriptPage.coerceIn(scriptPages.indices)
        if (scriptPage == scriptPages.lastIndex) pauseScript()
        refresh()
    }

    fun dashboard(): DashboardData { syncCompanion(); return dashboardData() }

    private fun dashboardData(): DashboardData {
        val elapsed = now()
        if (batteryAt == null || elapsed - batteryAt!! >= 30_000L) {
            battery = environment.batteryPercent()?.takeIf { it in 0..100 }
            batteryAt = elapsed
        }
        val remote = count
        val origin = when {
            environment.origin == DataOrigin.MOCK || remote?.second == DataOrigin.MOCK -> DataOrigin.MOCK
            remote != null -> remote.second
            else -> environment.origin
        }
        val wall = environment.wallMillis()
        return DashboardData(wall - Math.floorMod(wall, 60_000L), battery, remote?.first, origin)
    }

    /** Returns false only for actions/features M (or D) must handle. */
    fun dispatch(action: HudAction): Boolean {
        if (!canPresent()) return false
        return when (action) {
        HudAction.Hide -> { hide(); true }
        is HudAction.Toggle -> { if (currentMode() == HudMode.HIDDEN) showDashboard() else hide(); true }
        is HudAction.ShowDashboard -> { showDashboard(); true } // never trust the renderer's mock payload
        HudAction.OpenMenu -> { openMenu(); true }
        is HudAction.SelectFeature -> select(action.feature)
        is HudAction.ShowContent -> false // other owners' content is composed by M
        }
    }

    fun showDashboard() {
        if (!canPresent()) return
        touch()
        enterDashboard()
    }

    private fun enterDashboard() {
        pauseScript()
        active = null
        updatePresentation(HudMode.DASHBOARD)
    }

    fun openMenu() {
        if (!canPresent()) return
        touch()
        enterMenu()
    }

    private fun enterMenu() {
        pauseScript()
        active = null
        notificationDetail = false
        detailPage = 0
        renderMenu()
    }

    /** M may omit unsupported features, or retain them to show capability guidance on SELECT. */
    fun setMenuFeatures(items: List<FeatureId>) {
        val selected = menuFeatures.getOrNull(menuIndex)
        menuFeatures = items.distinct()
        menuIndex = selected?.let(menuFeatures::indexOf)?.coerceAtLeast(0) ?: 0
        if (canPresent() && currentMode() != HudMode.HIDDEN && idleExpired()) {
            hide()
            return
        }
        if (active != null && active?.let { it !in menuFeatures } == true) {
            pauseScript()
            active = null
            if (canPresent() && currentMode() == HudMode.ACTIVE) enterMenu()
        }
        if (currentMode() == HudMode.MENU) renderMenu()
    }

    fun setFeatureCapabilities(values: Map<FeatureId, FeatureCapability>) {
        capabilities = values.toMap()
        if (active == FeatureId.TELEPROMPTER && blocked(active)) pauseScript()
        refresh()
    }

    private fun blocked(feature: FeatureId?): Boolean =
        feature?.let(capabilities::get)?.availability in setOf(Availability.UNAVAILABLE, Availability.ERROR)

    private fun menuContent(): HudContent.Menu {
        val ordered = menuFeatures.drop(menuIndex) + menuFeatures.take(menuIndex)
        return HudContent.Menu(ordered)
    }

    private fun renderMenu() = updatePresentation(HudMode.MENU)

    fun hide() {
        if (!canPresent()) return
        resetNavigation()
        updatePresentation(HudMode.HIDDEN)
    }

    /** M revokes its lease first and cancels lifecycle jobs; C never releases or replaces it. */
    fun onStop() {
        lease = null
        resetNavigation()
        companion = null
        clearCompanionData()
        batteryAt = null
        commit(HudState(), null, null)
    }

    fun select(feature: FeatureId): Boolean {
        if (!canPresent()) return false
        touch()
        return selectInternal(feature)
    }

    private fun selectInternal(feature: FeatureId): Boolean {
        if (feature !in menuFeatures) return true // no delegation for a removed feature
        if (feature !in utilityFeatures && !blocked(feature)) {
            // The next owner is chosen only by M. Stop C immediately, including queued tick work.
            val old = lease
            if (old != null) detachPresentation(old) else hide()
            return false
        }
        pauseScript()
        active = feature
        menuIndex = menuFeatures.indexOf(feature)
        notificationDetail = false
        detailPage = 0
        syncCompanion()
        if (feature == FeatureId.NOTIFICATIONS) selectedNotification = sorted().firstOrNull()?.id
        renderActive()
        return true
    }

    /**
     * M maps B's InputEvent to semantic kinds, not coordinates. Return a delegated
     * SelectFeature for non-C items; all other handled utility input returns null.
     * Call only while C owns the HUD (or on an explicit wake action).
     */
    fun input(event: InputEvent): HudAction? = input(event.kind)

    fun input(kind: InputKind): HudAction? {
        if (!canPresent()) return null
        if (kind == InputKind.TOGGLE) {
            if (currentMode() == HudMode.HIDDEN) showDashboard() else hide()
            return null
        }
        if (currentMode() == HudMode.HIDDEN) return null
        touch()
        val wasNotification = active(FeatureId.NOTIFICATIONS)
        val beforeGeneration = observed?.generation
        val beforeSelected = selectedNotification?.let(notifications::get)
        val wasDetail = notificationDetail
        syncCompanion()
        // If the visible selection was invalidated while input waited, a stale SELECT
        // must not open a different private item, and BACK must not skip the list.
        if (wasNotification && (kind == InputKind.SELECT || (kind == InputKind.BACK && wasDetail)) &&
            (beforeGeneration !== observed?.generation ||
                beforeSelected != selectedNotification?.let(notifications::get) ||
                (wasDetail && !notificationDetail))) {
            renderActive()
            return null
        }
        when (currentMode()) {
            HudMode.HIDDEN -> Unit
            HudMode.DASHBOARD -> when (kind) {
                InputKind.SELECT, InputKind.NEXT, InputKind.LONG_PRESS -> enterMenu()
                InputKind.BACK -> hide()
                else -> Unit
            }
            HudMode.MENU -> when (kind) {
                InputKind.NEXT, InputKind.SWIPE_DOWN -> {
                    if (menuFeatures.isNotEmpty()) menuIndex = (menuIndex + 1) % menuFeatures.size
                    renderMenu()
                }
                InputKind.PREVIOUS, InputKind.SWIPE_UP -> {
                    if (menuFeatures.isNotEmpty()) menuIndex = Math.floorMod(menuIndex - 1, menuFeatures.size)
                    renderMenu()
                }
                InputKind.SELECT -> {
                    val feature = menuFeatures.getOrNull(menuIndex) ?: return null
                    if (!selectInternal(feature)) return HudAction.SelectFeature(feature)
                }
                InputKind.BACK -> enterDashboard()
                else -> Unit
            }
            HudMode.ACTIVE -> {
                if (kind == InputKind.BACK) {
                    if (active == FeatureId.NOTIFICATIONS && notificationDetail) {
                        notificationDetail = false
                        detailPage = 0
                        renderActive()
                    } else enterMenu()
                } else if (!blocked(active)) when (active) {
                    FeatureId.NOTIFICATIONS -> notificationInput(kind)
                    FeatureId.MEMO -> {
                        memoPage = when (kind) {
                            InputKind.NEXT, InputKind.SWIPE_DOWN -> (memoPage + 1).coerceAtMost(memoPages.lastIndex)
                            InputKind.PREVIOUS, InputKind.SWIPE_UP -> (memoPage - 1).coerceAtLeast(0)
                            else -> memoPage
                        }
                        renderActive()
                    }
                    FeatureId.TELEPROMPTER -> scriptInput(kind)
                    else -> Unit
                }
            }
        }
        return null
    }

    /** Lifecycle-scoped ticker, no periodic work while hidden. */
    suspend fun runTicker() {
        // A single lifecycle job can survive re-entry. Capture the lease of each visible period,
        // so a queued delay from an old period cannot tick the new view.
        presentation.map { it.lease to (it.state.mode != HudMode.HIDDEN) }
            .distinctUntilChanged().collectLatest { (captured, visible) ->
                if (visible) {
                    while (canPresent() && lease === captured && currentMode() != HudMode.HIDDEN) {
                        delay(if (playing) 200L else 1_000L)
                        if (lease === captured && canPresent()) tick()
                    }
                }
            }
    }

    /** Also usable by deterministic tests or M's own scheduler (do not run both). */
    fun tick() {
        if (!canPresent() || currentMode() == HudMode.HIDDEN) return
        val elapsed = now()
        if (elapsed - lastInput >= (if (playing) autoIdleMillis else idleMillis)) {
            hide()
            return
        }
        if (playing && active(FeatureId.TELEPROMPTER) && elapsed >= nextAdvance) {
            // Advance at most one page per tick: no unread catch-up burst after suspension.
            moveScript(1)
        }
        if (currentMode() == HudMode.DASHBOARD || active(FeatureId.NOTIFICATIONS)) refresh()
    }

    /** Bind synchronously before starting the collector, including replacement/forget. */
    fun bindCompanion(transport: AuthenticatedCompanionTransport?) {
        bindAuthenticatedState(transport?.authenticatedState)
    }

    internal fun bindAuthenticatedState(source: StateFlow<AuthenticatedCompanionState>?) {
        companion = source?.let { CompanionBinding(it) }
        clearCompanionData()
        refreshCompanion()
    }

    /** A late collector reads CURRENT state, never the delivered/queued argument. */
    fun refreshCompanion() {
        syncCompanion()
        refresh()
    }

    suspend fun observeCompanion() {
        val captured = companion ?: return
        try {
            captured.state.collect {
                if (companion === captured) refreshCompanion()
            }
        } finally {
            // Cancelling old collection must not clear a replacement transport.
            if (companion === captured) {
                companion = null
                clearCompanionData()
                refresh()
            }
        }
    }

    private fun clearCompanionData() {
        observed = null
        connection = ConnectionState.DISCONNECTED
        snapshotKnown = false
        notifications.clear()
        count = null
        lastCountTimestamp = null
        selectedNotification = null
        notificationDetail = false
        detailPage = 0
    }

    private fun syncCompanion() {
        val binding = companion ?: return
        val current = binding.state.value
        if (observed?.let { sameEpoch(current, it) } == true) return
        val previous = observed
        if (previous?.generation !== current.generation || current.generation == null) clearCompanionData()
        val selected = selectedNotification?.let(notifications::get)
        observed = current.copy(notifications = null, dashboard = null)
        connection = current.connection
        val all = current.notifications
        snapshotKnown = all != null
        // Fail closed on malformed producer data; store normally enforces origin/unique IDs.
        if (all == null || all.any { !validOrigin(it.origin) || it.id.isBlank() || it.id.length > 256 } ||
            all.map { it.id }.distinct().size != all.size) {
            notifications.clear()
            count = null
            snapshotKnown = false
            selectedNotification = null
            notificationDetail = false
            detailPage = 0
            return
        }
        count = all.size to if (all.any { it.origin == DataOrigin.MOCK } ||
            current.dashboard?.origin == DataOrigin.MOCK) DataOrigin.MOCK else DataOrigin.COMPANION
        notifications.clear()
        all.sortedWith(compareByDescending<NotificationData> { it.postedAtEpochMillis }.thenBy { it.id })
            .take(50).forEach { notifications[it.id] = safeNotification(it) }
        // Removed/replaced detail is closed, not silently switched to another item's private body.
        if (selectedNotification != null && selectedNotification?.let(notifications::get) != selected) {
            notificationDetail = false
            detailPage = 0
        }
        ensureSelection()
    }

    private fun safeNotification(item: NotificationData): NotificationData = item.copy(
        appLabel = sanitizeNotificationText(item.appLabel, 128),
        title = sanitizeNotificationText(item.title, 256),
        body = item.body?.let { sanitizeNotificationText(it, 4_096) }
    )

    /** Preserve legitimate text and newlines; remove control/bidi override injection in notification data. */
    private fun sanitizeNotificationText(text: String, limit: Int): String =
        UtilityText.bounded(text, limit).filter { ch ->
            (ch == '\n' || ch == '\r' || ch == '\t' || !Character.isISOControl(ch)) &&
                ch !in '\u202A'..'\u202E' && ch !in '\u2066'..'\u2069'
        }

    // v1 fixtures kept INTERNAL to preserve historical fake regression coverage only.
    // Live factory with M ownership cannot enter this route.
    internal fun connectionChanged(value: ConnectionState) {
        if (ownership != null || companion != null) return
        if (connection == value) return
        connection = value
        notifications.clear()
        count = null
        lastCountTimestamp = null
        selectedNotification = null
        notificationDetail = false
        detailPage = 0
        refresh()
    }

    /** Explicitly bind one already-consented transport. Never connects or sends on its own. */
    internal suspend fun collectCompanion(transport: FakeCompanionTransport) {
        if (ownership != null || companion != null) return
        try {
            coroutineScope {
                val states = launch(start = CoroutineStart.UNDISPATCHED) {
                    transport.connection.collect { connectionChanged(it) }
                }
                try {
                    transport.incoming.collect { message ->
                        // Check current connection, not only asynchronous state collector.
                        connectionChanged(transport.connection.value)
                        accept(message)
                    }
                } finally {
                    states.cancel()
                }
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            // No exception or private payload logged.
        } finally {
            connectionChanged(ConnectionState.DISCONNECTED)
        }
    }

    private fun validOrigin(origin: DataOrigin) = origin == DataOrigin.COMPANION || origin == DataOrigin.MOCK

    internal fun accept(message: CompanionMessage) {
        if (ownership != null || companion != null) return
        if (connection != ConnectionState.CONNECTED) return
        when (message) {
            is CompanionMessage.Dashboard -> {
                if (!validOrigin(message.data.origin)) return
                // The Puck clock/battery are local; only the phone's reported count is consumed.
                val timestamp = message.data.timestampEpochMillis
                if (lastCountTimestamp?.let { timestamp < it } == true) return
                lastCountTimestamp = timestamp
                count = message.data.notificationCount?.let { it to message.data.origin }
            }
            is CompanionMessage.Notification -> {
                val item = message.data
                if (!validOrigin(item.origin) || item.id.isBlank() || item.id.length > 256) return
                val previous = notifications[item.id]
                if (previous != null && item.postedAtEpochMillis < previous.postedAtEpochMillis) return
                val copy = safeNotification(item)
                if (previous == copy) return
                notifications[item.id] = copy
                if (previous == null) count = null // no snapshot/delta revision in v0.1
                while (notifications.size > 50) notifications.remove(sorted().last().id)
                if (selectedNotification == item.id) detailPage = 0
                ensureSelection()
            }
            is CompanionMessage.DismissNotification -> {
                if (notifications.remove(message.id) != null) {
                    count = null
                    ensureSelection()
                } else {
                    // The dismissed item may not have been relayed (or was evicted).
                    count = null
                }
            }
        }
        refresh()
    }

    private fun sorted() = notifications.values.sortedWith(
        compareByDescending<NotificationData> { it.postedAtEpochMillis }.thenBy { it.id }
    )

    private fun ensureSelection() {
        if (selectedNotification?.let(notifications::containsKey) != true) {
            selectedNotification = sorted().firstOrNull()?.id
            detailPage = 0
            if (selectedNotification == null) notificationDetail = false
        }
    }

    private fun notificationInput(kind: InputKind) {
        val items = sorted()
        if (items.isEmpty()) { renderActive(); return }
        val index = items.indexOfFirst { it.id == selectedNotification }.coerceAtLeast(0)
        when (kind) {
            InputKind.SELECT -> { notificationDetail = !notificationDetail; detailPage = 0 }
            InputKind.NEXT -> {
                selectedNotification = items[(index + 1).coerceAtMost(items.lastIndex)].id
                detailPage = 0
            }
            InputKind.PREVIOUS -> {
                selectedNotification = items[(index - 1).coerceAtLeast(0)].id
                detailPage = 0
            }
            InputKind.SWIPE_UP -> if (notificationDetail) detailPage = (detailPage - 1).coerceAtLeast(0)
            InputKind.SWIPE_DOWN -> if (notificationDetail) detailPage++
            else -> Unit
        }
        renderActive()
    }

    private fun notificationContent(): HudContent.Active {
        val items = sorted()
        if (connection != ConnectionState.CONNECTED)
            return HudContent.Message(msg("휴대폰 알림 연결 안 됨", "Phone alerts unavailable"), DataOrigin.DEVICE)
        if (companion != null && !snapshotKnown)
            return HudContent.Message(msg("알림 동기화 안 됨", "Alerts unavailable"), DataOrigin.DEVICE)
        if (items.isEmpty())
            return HudContent.Message(mark(msg("수신된 알림 없음", "No alerts received"), count?.second ?: DataOrigin.DEVICE), count?.second ?: DataOrigin.DEVICE)
        val index = items.indexOfFirst { it.id == selectedNotification }.coerceAtLeast(0)
        val item = items[index]
        if (!notificationDetail) {
            // First row selected. Limit display copies; retain full received body privately in memory.
            return HudContent.Notifications(items.drop(index).take(3).map {
                it.copy(title = mark(UtilityText.preview(it.title, 26, locale), it.origin), body = null,
                    appLabel = UtilityText.preview(it.appLabel, 16, locale))
            })
        }
        val body = item.body ?: msg("내용 없음/미제공", "Content unavailable")
        val text = "${item.appLabel}\n${item.title}\n$body"
        val pages = UtilityText.pages(text, locale)
        detailPage = detailPage.coerceIn(pages.indices)
        val footer = "${index + 1}/${items.size} · ${detailPage + 1}/${pages.size}"
        return HudContent.Message(mark(pages[detailPage], item.origin) + "\n" + footer, item.origin)
    }

    /** Load and save explicitly from M's lifecycle/text entry; no IO on the UI thread in Android store. */
    suspend fun loadMemo(): Boolean = memoLock.withLock {
        try {
            val loaded = memoStore.load()
            if (loaded.length > UtilityText.MAX_TEXT_LENGTH) return@withLock false
            installMemo(loaded)
            true
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            false
        }
    }

    suspend fun saveMemo(text: String, authorized:()->Boolean = { true }): Boolean = memoLock.withLock {
        if (text.length > UtilityText.MAX_TEXT_LENGTH || !authorized()) return@withLock false
        try {
            memoStore.save(text)
            installMemo(text)
            true
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            false
        }
    }

    /** Explicit approval only; the captured delivery generation must still be current after the mutex wait.
     * Once approved this is a local user-owned copy, not a live notification cache. */
    suspend fun importMemo(delivery: CompanionDelivery<String>, approved: Boolean,
                           origin: DataOrigin = DataOrigin.COMPANION): Boolean = memoLock.withLock {
        if (!approved || !validOrigin(origin) || (origin == DataOrigin.MOCK && memoStore.origin != DataOrigin.MOCK) ||
            delivery.value.length > UtilityText.MAX_TEXT_LENGTH ||
            companion?.state?.value?.accepts(delivery) != true) return@withLock false
        try {
            memoStore.save(delivery.value)
            installMemo(delivery.value)
            true
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            false
        }
    }

    fun importTeleprompter(delivery: CompanionDelivery<String>, approved: Boolean,
                           origin: DataOrigin = DataOrigin.COMPANION): Boolean {
        if (!approved || !validOrigin(origin) || companion?.state?.value?.accepts(delivery) != true) return false
        return installTeleprompter(delivery.value, origin)
    }

    /** Full untruncated memo for explicit user editing. Null until a successful load/save. */
    fun memoForEdit(): String? = memo

    private fun installMemo(text: String) {
        memo = text
        memoPages = UtilityText.pages(text, locale)
        memoPage = 0
        refresh()
    }

    /** Local text entry only. Remote scripts must pass the explicit import approval gate. */
    fun setTeleprompter(text: String, origin: DataOrigin = DataOrigin.DEVICE): Boolean {
        if (origin != DataOrigin.DEVICE && origin != DataOrigin.MOCK) return false
        return installTeleprompter(text, origin)
    }

    private fun installTeleprompter(text: String, origin: DataOrigin): Boolean {
        if (text.length > UtilityText.MAX_TEXT_LENGTH) return false
        pauseScript()
        script = text
        scriptOrigin = origin
        scriptPages = UtilityText.pages(text, locale)
        scriptPage = 0
        refresh()
        return true
    }

    fun setTeleprompterIntervalMillis(value: Long) {
        if (canPresent() && active(FeatureId.TELEPROMPTER)) touch()
        updateInterval(value)
    }

    private fun updateInterval(value: Long) {
        interval = value.coerceIn(750L, 6_000L)
        if (playing) nextAdvance = now() + interval
        if (active(FeatureId.TELEPROMPTER)) renderActive()
    }

    private fun pauseScript() { playing = false }

    private fun moveScript(delta: Int) {
        scriptPage = (scriptPage + delta).coerceIn(scriptPages.indices)
        if (scriptPage == scriptPages.lastIndex) pauseScript()
        if (!playing && now() - lastInput >= idleMillis) { hide(); return }
        if (playing) nextAdvance = now() + interval
        renderActive()
    }

    private fun scriptInput(kind: InputKind) {
        when (kind) {
            InputKind.SELECT, InputKind.LONG_PRESS -> {
                if (playing) pauseScript()
                else if (script.isNotBlank() && scriptPages.size > 1) {
                    if (scriptPage == scriptPages.lastIndex) scriptPage = 0
                    playing = true
                    nextAdvance = now() + interval
                }
                renderActive()
            }
            InputKind.NEXT -> moveScript(1)
            InputKind.PREVIOUS -> moveScript(-1)
            InputKind.SWIPE_UP -> updateInterval(interval - 500L)
            InputKind.SWIPE_DOWN -> updateInterval(interval + 500L)
            else -> Unit
        }
    }

    private fun renderActive() = updatePresentation(HudMode.ACTIVE)

    private fun activeContent(): HudContent.Active? {
        val feature = active ?: return null
        if (blocked(feature)) {
            val capability = capabilities.getValue(feature)
            return HudContent.Message(mark(msg("기능 사용 불가", "Feature unavailable"), capability.origin), capability.origin)
        }
        return when (feature) {
            FeatureId.NOTIFICATIONS -> notificationContent()
            FeatureId.MEMO -> {
                val text = when {
                    memo == null -> msg("메모 불러오기 필요", "Memo unavailable")
                    memo.isNullOrBlank() -> msg("메모 없음", "No memo")
                    else -> memoPages[memoPage]
                }
                HudContent.Memo(mark(text, memoStore.origin), memoStore.origin)
            }
            FeatureId.TELEPROMPTER -> {
                val text = if (script.isBlank()) msg("대본 없음", "No script") else scriptPages[scriptPage]
                val status = if (playing) msg("진행", "Play") else msg("정지", "Pause")
                val speed = String.format(Locale.ROOT, "%.2f", interval / 1000.0).trimEnd('0').trimEnd('.')
                val footer = "${scriptPage + 1}/${scriptPages.size} · $status · ${speed}s"
                HudContent.Teleprompter(mark(text, scriptOrigin) + "\n" + footer, scriptPage, scriptOrigin)
            }
            else -> null
        }
    }

    private fun idleExpired() = now() - lastInput >= (if (playing) autoIdleMillis else idleMillis)

    private fun refresh() {
        if (!canPresent() || currentMode() == HudMode.HIDDEN) return
        if (idleExpired()) hide()
        else updatePresentation(currentMode())
    }

    companion object {
        private val utilityFeatures = setOf(FeatureId.NOTIFICATIONS, FeatureId.MEMO, FeatureId.TELEPROMPTER)
    }
}
