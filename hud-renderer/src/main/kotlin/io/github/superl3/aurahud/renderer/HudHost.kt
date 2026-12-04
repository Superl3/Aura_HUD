package io.github.superl3.aurahud.renderer

import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import io.github.superl3.aurahud.contract.*

/**
 * Main-thread integration entry point. Existing coordinator call remains an explicit
 * MOCK harness until M selects NATIVE with its unmanaged manifest and input routing.
 * Managed fallback is separately instantiated by M with its owned session.
 */
class HudHost(
    private val activity: ComponentActivity,
    private val onAction: (HudAction) -> Unit,
    backend: Backend = Backend.MOCK,
    timeouts: HudTimeouts = HudTimeouts(),
    private val onRendererFailure: () -> Unit = {}
) : AutoCloseable, DefaultLifecycleObserver {
    enum class Backend { MOCK, NATIVE }
    // Preserve existing two-argument trailing-lambda source contract.
    constructor(activity: ComponentActivity, onAction: (HudAction) -> Unit) :
        this(activity,onAction,Backend.MOCK,HudTimeouts(),{})

    private val main = Handler(Looper.getMainLooper())
    private val presentation = HudPresentation(activity.resources.configuration.locales[0])
    private val deadline = VisibilityDeadline(timeouts)
    private var state = HudState()
    private var selected = 0
    private var resumed = activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
    private var closed = false
    private val timeout = Runnable { if (!closed && deadline.expired(SystemClock.elapsedRealtime())) hide() }
    private var details: TextView? = null
    private var toggle: Button? = null
    private val native = if (backend == Backend.NATIVE) NativeHudRenderer(activity,
        onFailure = { hide(); onRendererFailure() }, onEnded = { hide() }) else null

    init {
        check(Looper.myLooper() == Looper.getMainLooper())
        if (native != null) {
            activity.setContentView(View(activity).apply { setBackgroundColor(Color.TRANSPARENT) })
        } else {
            val root=LinearLayout(activity).apply {
                orientation=LinearLayout.VERTICAL
                setBackgroundColor(Color.TRANSPARENT)
                setPadding(24,24,24,24)
            }
            root.addView(TextView(activity).apply { text=activity.getString(R.string.mock_status) })
            details=TextView(activity).also { root.addView(it) }
            toggle=Button(activity).apply {
                text=activity.getString(R.string.mock_toggle)
                setOnClickListener { onAction(HudAction.Toggle(FakeData.dashboard())) }
            }.also { root.addView(it) }
            activity.setContentView(root)
        }
        activity.lifecycle.addObserver(this)
    }
    fun render(next: HudState) {
        if (closed) return
        val old = state
        state = if (resumed || native == null) next else HudState()
        if (old.mode != state.mode || (old.content as? HudContent.Menu)?.items !=
            (state.content as? HudContent.Menu)?.items) selected = 0
        deadline.update(state.mode,SystemClock.elapsedRealtime())
        scheduleTimeout()
        draw()
    }
    private fun draw() {
        val page = presentation.page(state,selected)
        native?.render(page)
        details?.text = page?.let { p -> (listOf(p.title) + p.rows.map { it.text }).joinToString("\n") } ?: ""
    }
    private fun scheduleTimeout() {
        main.removeCallbacks(timeout)
        deadline.deadline?.let {
            main.postDelayed(timeout,(it-SystemClock.elapsedRealtime()).coerceAtLeast(0))
        }
    }
    private fun hide() {
        val visible=state.mode != HudMode.HIDDEN
        render(HudState()) // Fail closed even if reducer callback is deferred.
        if (visible) onAction(HudAction.Hide)
    }
    fun setPlacement(placement: HudPlacement) { if (!closed) native?.updatePlacement(placement) }

    /** B/M route already-normalized semantic events, never raw guessed touch/pinch mappings.
     * Caller supplies real or explicitly fake dashboard data, no internal live-data claim. */
    fun onInput(event: InputEvent, dashboard: DashboardData? = null) {
        if (closed || (!resumed && native != null)) return
        val menu = state.content as? HudContent.Menu
        when (event.kind) {
            InputKind.TOGGLE -> if (state.mode == HudMode.HIDDEN) {
                dashboard?.let { onAction(HudAction.Toggle(it)) }
            } else hide()
            InputKind.BACK -> hide()
            InputKind.SELECT -> when (state.mode) {
                HudMode.DASHBOARD -> onAction(HudAction.OpenMenu)
                HudMode.MENU -> menu?.items?.getOrNull(selected)?.let { onAction(HudAction.SelectFeature(it)) }
                else -> Unit
            }
            InputKind.LONG_PRESS -> if (state.mode == HudMode.DASHBOARD) onAction(HudAction.OpenMenu)
            InputKind.NEXT, InputKind.SWIPE_DOWN, InputKind.PREVIOUS, InputKind.SWIPE_UP -> {
                val size=menu?.items?.size ?: 0
                if (size>0) {
                    val delta=if (event.kind==InputKind.NEXT || event.kind==InputKind.SWIPE_DOWN) 1 else -1
                    selected=(selected+delta+size)%size
                    draw()
                }
            }
        }
        deadline.update(state.mode,SystemClock.elapsedRealtime(),interaction=true)
        scheduleTimeout()
    }
    override fun onResume(owner: LifecycleOwner) {
        resumed=true
        native?.start()
    }
    override fun onPause(owner: LifecycleOwner) {
        resumed=false
        hide() // May be transient during XR startup; do not request session exit here.
    }
    override fun onStop(owner: LifecycleOwner) {
        resumed=false
        hide()
        native?.stop()
    }
    override fun onDestroy(owner: LifecycleOwner) = close()
    override fun close() {
        if (closed) return
        closed=true
        activity.lifecycle.removeObserver(this)
        main.removeCallbacks(timeout)
        state=HudState()
        native?.close()
        details?.text=""
        toggle?.setOnClickListener(null)
    }
}
