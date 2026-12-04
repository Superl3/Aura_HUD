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
 * renderer actions, collects state, and cancels runTicker/collectCompanion on stop.
 * No XR session, permissions, network or physical gesture assumptions here.
 */
class UtilityController(
    private val environment: UtilityEnvironment,
    private val memoStore: MemoStore,
    locale: Locale = Locale.getDefault(),
    private val idleMillis: Long = 15_000,
    private val autoIdleMillis: Long = 90_000
) {
    init { require(idleMillis > 0 && autoIdleMillis >= idleMillis) }

    private val mutableState = MutableStateFlow(HudState())
    val state: StateFlow<HudState> = mutableState.asStateFlow()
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
    private fun publish(action: HudAction) { mutableState.value = state.value.reduce(action) }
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

    fun dashboard(): DashboardData {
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
    fun dispatch(action: HudAction): Boolean = when (action) {
        HudAction.Hide -> { hide(); true }
        is HudAction.Toggle -> { if (currentMode() == HudMode.HIDDEN) showDashboard() else hide(); true }
        is HudAction.ShowDashboard -> { showDashboard(); true } // never trust the renderer's mock payload
        HudAction.OpenMenu -> { openMenu(); true }
        is HudAction.SelectFeature -> select(action.feature)
        is HudAction.ShowContent -> false // other owners' content is composed by M
    }

    fun showDashboard() {
        touch()
        pauseScript()
        active = null
        publish(HudAction.ShowDashboard(dashboard()))
    }

    fun openMenu() {
        touch()
        pauseScript()
        active = null
        renderMenu()
    }

    private fun renderMenu() {
        val items = FeatureId.entries
        // First item is selected; preserve circular order with no shared ABI changes.
        val ordered = items.drop(menuIndex) + items.take(menuIndex)
        mutableState.value = HudState(HudMode.MENU, HudContent.Menu(ordered))
    }

    fun hide() {
        pauseScript()
        active = null
        notificationDetail = false
        detailPage = 0
        publish(HudAction.Hide)
    }

    /** Caller must cancel collection jobs first. No private companion data retained across stop. */
    fun onStop() {
        hide()
        connectionChanged(ConnectionState.DISCONNECTED)
        batteryAt = null
    }

    fun select(feature: FeatureId): Boolean {
        if (feature !in utilityFeatures) {
            // Release C's view without exposing stale content while M dispatches to D.
            hide()
            return false
        }
        touch()
        pauseScript()
        active = feature
        menuIndex = FeatureId.entries.indexOf(feature)
        notificationDetail = false
        detailPage = 0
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
        if (kind == InputKind.TOGGLE) {
            if (currentMode() == HudMode.HIDDEN) showDashboard() else hide()
            return null
        }
        if (currentMode() == HudMode.HIDDEN) return null
        touch()
        when (currentMode()) {
            HudMode.HIDDEN -> Unit
            HudMode.DASHBOARD -> when (kind) {
                InputKind.SELECT, InputKind.NEXT, InputKind.LONG_PRESS -> openMenu()
                InputKind.BACK -> hide()
                else -> Unit
            }
            HudMode.MENU -> when (kind) {
                InputKind.NEXT, InputKind.SWIPE_DOWN -> {
                    menuIndex = (menuIndex + 1) % FeatureId.entries.size
                    renderMenu()
                }
                InputKind.PREVIOUS, InputKind.SWIPE_UP -> {
                    menuIndex = Math.floorMod(menuIndex - 1, FeatureId.entries.size)
                    renderMenu()
                }
                InputKind.SELECT -> {
                    val feature = FeatureId.entries[menuIndex]
                    if (!select(feature)) return HudAction.SelectFeature(feature)
                }
                InputKind.BACK -> showDashboard()
                else -> Unit
            }
            HudMode.ACTIVE -> {
                if (kind == InputKind.BACK) {
                    if (active == FeatureId.NOTIFICATIONS && notificationDetail) {
                        notificationDetail = false
                        detailPage = 0
                        renderActive()
                    } else openMenu()
                } else when (active) {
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
        state.map { it.mode != HudMode.HIDDEN }.distinctUntilChanged().collectLatest { visible ->
            if (visible) {
                while (currentMode() != HudMode.HIDDEN) {
                    delay(if (playing) 200L else 1_000L)
                    tick()
                }
            }
        }
    }

    /** Also usable by deterministic tests or M's own scheduler (do not run both). */
    fun tick() {
        if (currentMode() == HudMode.HIDDEN) return
        val elapsed = now()
        if (elapsed - lastInput >= (if (playing) autoIdleMillis else idleMillis)) {
            hide()
            return
        }
        if (playing && active(FeatureId.TELEPROMPTER) && elapsed >= nextAdvance) {
            // Advance at most one page per tick: no unread catch-up burst after suspension.
            moveScript(1)
        }
        if (currentMode() == HudMode.DASHBOARD) publish(HudAction.ShowDashboard(dashboard()))
    }

    fun connectionChanged(value: ConnectionState) {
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
    suspend fun collectCompanion(transport: CompanionTransport) {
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

    fun accept(message: CompanionMessage) {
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
                val copy = item.copy(
                    appLabel = UtilityText.bounded(item.appLabel, 128),
                    title = UtilityText.bounded(item.title, 256),
                    body = item.body?.let { UtilityText.bounded(it, 4_096) }
                )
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
        if (items.isEmpty()) return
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
        if (items.isEmpty())
            return HudContent.Message(msg("수신된 알림 없음", "No alerts received"), DataOrigin.DEVICE)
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

    suspend fun saveMemo(text: String): Boolean = memoLock.withLock {
        if (text.length > UtilityText.MAX_TEXT_LENGTH) return@withLock false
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

    /** Full untruncated memo for explicit user editing. Null until a successful load/save. */
    fun memoForEdit(): String? = memo

    private fun installMemo(text: String) {
        memo = text
        memoPages = UtilityText.pages(text, locale)
        memoPage = 0
        refresh()
    }

    /** Script is user-provided; no mock text is generated on the live path. */
    fun setTeleprompter(text: String, origin: DataOrigin = DataOrigin.DEVICE): Boolean {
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
        interval = value.coerceIn(750L, 6_000L)
        if (active(FeatureId.TELEPROMPTER)) touch()
        if (playing) nextAdvance = now() + interval
        if (active(FeatureId.TELEPROMPTER)) renderActive()
    }

    private fun pauseScript() { playing = false }

    private fun moveScript(delta: Int) {
        scriptPage = (scriptPage + delta).coerceIn(scriptPages.indices)
        if (scriptPage == scriptPages.lastIndex) pauseScript()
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
            InputKind.SWIPE_UP -> setTeleprompterIntervalMillis(interval - 500L)
            InputKind.SWIPE_DOWN -> setTeleprompterIntervalMillis(interval + 500L)
            else -> Unit
        }
    }

    private fun renderActive() {
        val content = when (active) {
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
            else -> return
        }
        publish(HudAction.ShowContent(content))
    }

    private fun refresh() {
        when (currentMode()) {
            HudMode.DASHBOARD -> publish(HudAction.ShowDashboard(dashboard()))
            HudMode.MENU -> renderMenu()
            HudMode.ACTIVE -> renderActive()
            HudMode.HIDDEN -> Unit
        }
    }

    companion object {
        private val utilityFeatures = setOf(FeatureId.NOTIFICATIONS, FeatureId.MEMO, FeatureId.TELEPROMPTER)
    }
}
