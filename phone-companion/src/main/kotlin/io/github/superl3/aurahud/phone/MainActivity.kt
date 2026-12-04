package io.github.superl3.aurahud.phone

import android.app.AlertDialog
import android.content.Intent
import android.content.ClipboardManager
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.view.WindowManager
import android.widget.*
import androidx.activity.ComponentActivity
import io.github.superl3.aurahud.contract.ConnectionState
import io.github.superl3.aurahud.transport.wire.*

class MainActivity : ComponentActivity() {
    private lateinit var status: TextView
    private lateinit var scan: TextView
    private lateinit var code: EditText
    private lateinit var text: EditText
    private lateinit var apps: Button
    private val handler = Handler(Looper.getMainLooper())
    private val refresh = object : Runnable {
        override fun run() {
            status.text = getString(when (PhoneLink.state) {
                ConnectionState.CONNECTED -> R.string.connected
                ConnectionState.CONNECTING -> R.string.connecting
                ConnectionState.FAILED -> R.string.failed
                ConnectionState.DISCONNECTED -> R.string.disconnected
            }) + "\n" + getString(if (PhoneLink.saved(this@MainActivity)) R.string.paired else R.string.unpaired) +
                "\n" + getString(if (RelayListener.instance?.hasAccess() == true) R.string.listener_on else R.string.listener_off)
            handler.postDelayed(this, 2000)
        }
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val container = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(24, 24, 24, 24) }
        fun label(res: Int) = TextView(this).apply { setText(res); container.addView(this) }
        fun button(res: Int, action: () -> Unit) = Button(this).apply {
            setText(res); setOnClickListener { action() }; container.addView(this)
        }
        fun check(res: Int, checked: Boolean, update: (Filter, Boolean) -> Filter) {
            container.addView(CheckBox(this).apply {
                setText(res); isChecked = checked
                setOnCheckedChangeListener { _, value ->
                    runCatching { RelayPolicy.save(this@MainActivity, update(RelayPolicy.read(this@MainActivity), value)) }.onFailure { toast(R.string.failed) }
                }
            })
        }
        label(R.string.instructions)
        status = TextView(this); container.addView(status)
        scan = TextView(this); container.addView(scan)
        button(R.string.search) {
            scan.setText(R.string.searching)
            Thread {
                val result = runCatching { Lan.discover(applicationContext) }.getOrDefault(emptyList())
                handler.post {
                    if (!isDestroyed) scan.text = if (result.isEmpty()) getString(R.string.no_devices)
                        else result.joinToString("\n") { it.name }
                }
            }.apply { isDaemon = true; start() }
        }
        code = EditText(this).apply {
            setHint(R.string.pair_code)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            isSaveEnabled = false
            importantForAutofill = android.view.View.IMPORTANT_FOR_AUTOFILL_NO
            container.addView(this)
        }
        button(R.string.paste_pairing_code) {
            val clip = getSystemService(ClipboardManager::class.java)?.primaryClip
            val value = clip?.takeIf { it.itemCount == 1 }?.getItemAt(0)?.text?.toString()?.trim()
            val parsed = value?.let { runCatching { PairCode.parse(it) }.getOrNull() }
            if (parsed == null) toast(R.string.bad_code)
            else { code.setText(value); parsed.secret.fill(0) }
        }
        button(R.string.pair) {
            if (PhoneLink.saved(this)) { toast(R.string.forget_first); return@button }
            val parsed = runCatching { PairCode.parse(code.text.toString()) }.getOrNull()
            if (parsed == null) { toast(R.string.bad_code); return@button }
            AlertDialog.Builder(this).setMessage(R.string.approve_pair)
                .setPositiveButton(R.string.pair) { _, _ ->
                    code.text.clear()
                    if (!RelayService.begin(this, parsed)) toast(R.string.failed)
                }.setNegativeButton(android.R.string.cancel) { _, _ -> parsed.secret.fill(0) }
                .setOnCancelListener { parsed.secret.fill(0) }.show()
        }
        button(R.string.reconnect) {
            if (!PhoneLink.saved(this)) toast(R.string.unpaired)
            else if (!RelayService.begin(this, null)) toast(R.string.failed)
        }
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            button(R.string.connection_notification) {
                requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 701)
            }
        }
        button(R.string.stop) { RelayService.cancelPending(); PhoneLink.stop(); stopService(Intent(this, RelayService::class.java)) }
        button(R.string.forget) {
            AlertDialog.Builder(this).setMessage(R.string.confirm_forget)
                .setPositiveButton(R.string.forget) { _, _ ->
                    RelayService.cancelPending()
                    val ok = PhoneLink.forget(this)
                    stopService(Intent(this, RelayService::class.java))
                    toast(if (ok) R.string.unpaired else R.string.failed)
                }.setNegativeButton(android.R.string.cancel, null).show()
        }
        label(R.string.notification_info)
        button(R.string.notification_access) {
            runCatching { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
                .onFailure { toast(R.string.failed) }
        }
        apps = button(R.string.apps) { chooseApps() }
        val filter = RelayPolicy.read(this)
        check(R.string.body, filter.body) { f, v -> f.copy(body = v) }
        check(R.string.battery, filter.battery) { f, v -> f.copy(battery = v) }
        check(R.string.dismiss, filter.dismiss) { f, v -> f.copy(dismiss = v) }
        text = EditText(this).apply {
            setHint(R.string.text_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            isSaveEnabled = false
            importantForAutofill = android.view.View.IMPORTANT_FOR_AUTOFILL_NO
            minLines = 3
            container.addView(this)
        }
        fun send(kind: TextKind) {
            val value = text.text.toString()
            if (value.isBlank() || value.length > 4096) { toast(R.string.invalid_text); return }
            if (PhoneLink.send(Payload.Text(kind, value))) { toast(R.string.queued) }
            else toast(R.string.failed)
        }
        button(R.string.send_memo) { send(TextKind.MEMO) }
        button(R.string.send_script) { send(TextKind.TELEPROMPTER) }
        setContentView(ScrollView(this).apply { addView(container) })
    }
    @Suppress("DEPRECATION")
    private fun chooseApps() {
        val current = RelayPolicy.read(this)
        val options = packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .filter { it.activityInfo.packageName != packageName }.distinctBy { it.activityInfo.packageName }
            .associate { it.activityInfo.packageName to it.loadLabel(packageManager).toString() }
            .toMutableMap().apply { current.allowed.forEach { putIfAbsent(it, it) } }
            .entries.sortedBy { it.value.lowercase() }
        val selected = current.allowed.toMutableSet()
        AlertDialog.Builder(this).setTitle(R.string.apps)
            .setMultiChoiceItems(options.map { it.value }.toTypedArray(),
                options.map { it.key in selected }.toBooleanArray()) { _, index, checked ->
                if (checked) selected.add(options[index].key) else selected.remove(options[index].key)
            }.setPositiveButton(android.R.string.ok) { _, _ ->
                runCatching { RelayPolicy.save(this, RelayPolicy.read(this).copy(allowed = selected)) }.onFailure { toast(R.string.failed) }
            }.setNegativeButton(android.R.string.cancel, null).show()
    }
    private fun toast(id: Int) { Toast.makeText(this, id, Toast.LENGTH_SHORT).show() }
    override fun onStart() { super.onStart(); handler.post(refresh) }
    override fun onStop() { handler.removeCallbacks(refresh); super.onStop() }
}
