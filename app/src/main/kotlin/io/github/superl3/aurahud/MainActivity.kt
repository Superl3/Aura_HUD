package io.github.superl3.aurahud

import android.os.Bundle
import androidx.activity.ComponentActivity
import io.github.superl3.aurahud.contract.HudState
import io.github.superl3.aurahud.contract.reduce
import io.github.superl3.aurahud.renderer.HudHost

/** Coordinator-owned composition root. Bootstrap has no live sensor/session access. */
class MainActivity : ComponentActivity() {
    private var state = HudState()
    private var host: HudHost? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        host = HudHost(this) { action ->
            state = state.reduce(action)
            host?.render(state)
        }
        host?.render(state)
    }
    override fun onStop() {
        state = HudState()
        host?.render(state)
        super.onStop()
    }
    override fun onDestroy() {
        host?.close()
        host = null
        super.onDestroy()
    }
}
