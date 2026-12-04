package io.github.superl3.aurahud.phone

import android.os.Bundle
import android.widget.TextView
import androidx.activity.ComponentActivity

/** Session E owns this app. No pairing, network or notification permission at baseline. */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(TextView(this).apply {
            text = getString(R.string.bootstrap_status)
            setPadding(24, 24, 24, 24)
        })
    }
}
