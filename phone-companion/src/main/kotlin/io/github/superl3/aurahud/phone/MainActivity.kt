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
import androidx.activity.result.contract.ActivityResultContracts
import io.github.superl3.aurahud.contract.ConnectionState
import io.github.superl3.aurahud.transport.wire.*

class MainActivity : ComponentActivity() {
    private lateinit var status: TextView
    private lateinit var scan: TextView
    private lateinit var code: EditText
    private lateinit var endpoint: EditText
    private lateinit var gateway: EditText
    private lateinit var text: EditText
    private lateinit var apps: Button
    private val saveRecording = registerForActivityResult(ActivityResultContracts.CreateDocument("video/mp4")) { uri ->
        if (uri != null) Thread {
            val success = runCatching {
                RecordingInbox.destination(applicationContext).inputStream().use { source ->
                    val target = contentResolver.openOutputStream(uri, "w") ?: error("Destination unavailable")
                    target.use { source.copyTo(it, 64 * 1024) }
                }
            }.isSuccess
            handler.post { if (!isDestroyed) toast(if (success) R.string.recording_saved else R.string.failed) }
        }.apply { isDaemon = true; start() }
    }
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
            val (armed, active) = PhoneLink.auxiliaryState()
            status.append("\n" + getString(when {
                active == AuxKind.AI -> R.string.ai_lane_active
                active == AuxKind.RECORDING -> R.string.recording_receiving
                armed == AuxKind.AI -> R.string.ai_lane_armed
                armed == AuxKind.RECORDING -> R.string.recording_armed
                PhoneLink.auxiliaryFailed() -> R.string.aux_failed
                else -> R.string.aux_idle
            }))
            status.append("\n" + if (io.github.superl3.puckbridge.BridgeLink.phoneLocalReady())
                "Wi-Fi Direct: ready" else "Wi-Fi Direct: not ready")
            status.append("\n" + if (io.github.superl3.puckbridge.BridgeLink.phoneRelayReady())
                "Internet relay: listening (Puck unverified)" else "Internet relay: off")
            status.append("\n" + getString(if (Lan.internet(this@MainActivity) != null)
                R.string.internet_validated else R.string.internet_unavailable))
            if (runCatching { RecordingInbox.destination(this@MainActivity).isFile }.getOrDefault(false))
                status.append("\n" + getString(R.string.recording_received))
            handler.postDelayed(this, 2000)
        }
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val container = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(24, 24, 24, 24) }
        var section = container
        val ko = resources.configuration.locales[0].language == "ko"
        fun t(en: String, kr: String) = if(ko) kr else en
        fun card(title: String, collapsed: Boolean = false): LinearLayout {
            val shell = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; setPadding(16,12,16,12)
                background = android.graphics.drawable.GradientDrawable().apply {
                    cornerRadius = 18f * resources.displayMetrics.density
                    setColor(0xffffffff.toInt())
                    setStroke((resources.displayMetrics.density+0.5f).toInt().coerceAtLeast(1),0xffd8e2ec.toInt())
                }
            }
            val lp = LinearLayout.LayoutParams(-1,-2).apply { topMargin=16 }
            container.addView(shell,lp)
            val heading = TextView(this).apply {
                text = title; textSize = 19f
                setTypeface(null,android.graphics.Typeface.BOLD); setPadding(0,4,0,8)
            }
            shell.addView(heading)
            return LinearLayout(this).apply {
                orientation=LinearLayout.VERTICAL; shell.addView(this)
                if(collapsed) {
                    visibility=android.view.View.GONE
                    heading.text=title+"  +"
                    heading.setOnClickListener {
                        visibility=if(visibility==android.view.View.VISIBLE)android.view.View.GONE else android.view.View.VISIBLE
                        heading.text=title+if(visibility==android.view.View.VISIBLE)"  -" else "  +"
                    }
                    heading.isFocusable=true
                }
            }
        }
        fun label(res: Int) = TextView(this).apply { setText(res); section.addView(this) }
        fun button(res: Int, action: () -> Unit) = Button(this).apply {
            setText(res); setOnClickListener { action() }; section.addView(this)
        }
        fun check(res: Int, checked: Boolean, update: (Filter, Boolean) -> Filter) {
            section.addView(CheckBox(this).apply {
                setText(res); isChecked = checked
                setOnCheckedChangeListener { _, value ->
                    runCatching { RelayPolicy.save(this@MainActivity, update(RelayPolicy.read(this@MainActivity), value)) }.onFailure { toast(R.string.failed) }
                }
            })
        }
        TextView(this).apply { text="Aura Companion";textSize=26f;setTypeface(null,android.graphics.Typeface.BOLD);container.addView(this) }
        Button(this).apply {
            text=if(resources.configuration.locales[0].language=="ko") "무선 연결 / 인터넷 공유" else "Wireless connection / Internet sharing"
            isAllCaps=false;setOnClickListener{startActivity(Intent(this@MainActivity,NConnectionActivity::class.java))}
            container.addView(this)
        }
        status = TextView(this); container.addView(status)
        status.setPadding(0,12,0,16)
        section = card(t("Advanced / same-LAN pairing", "고급 / 동일 LAN 페어링"),true)
        label(R.string.instructions)
        scan = TextView(this); section.addView(scan)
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
            section.addView(this)
        }
        endpoint = EditText(this).apply {
            setHint(R.string.manual_endpoint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            isSaveEnabled = false
            importantForAutofill = android.view.View.IMPORTANT_FOR_AUTOFILL_NO
            section.addView(this)
        }
        fun manualHint(): LanEndpoint? {
            val value = endpoint.text.toString()
            if (value.isBlank()) return null
            val (address, port) = parseLocalPeer(value) ?: throw IllegalArgumentException("Invalid peer")
            return LanEndpoint("", address, port)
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
            val hint = try { manualHint() } catch (_: IllegalArgumentException) {
                parsed.secret.fill(0); toast(R.string.bad_endpoint); return@button
            }
            AlertDialog.Builder(this).setMessage(R.string.approve_pair)
                .setPositiveButton(R.string.pair) { _, _ ->
                    code.text.clear()
                    if (!RelayService.begin(this, parsed, hint)) toast(R.string.failed)
                }.setNegativeButton(android.R.string.cancel) { _, _ -> parsed.secret.fill(0) }
                .setOnCancelListener { parsed.secret.fill(0) }.show()
        }
        button(R.string.reconnect) {
            if (!PhoneLink.saved(this)) toast(R.string.unpaired)
            else {
                val hint = try { manualHint() } catch (_: IllegalArgumentException) {
                    toast(R.string.bad_endpoint); return@button
                }
                if (!RelayService.begin(this, null, hint)) toast(R.string.failed)
            }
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
        section = card(t("AI and recording transfer", "AI 및 녹화 파일 전송"))
        label(R.string.aux_info)
        gateway = EditText(this).apply {
            setHint(R.string.gateway_origin)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            isSaveEnabled = false
            importantForAutofill = android.view.View.IMPORTANT_FOR_AUTOFILL_NO
            section.addView(this)
        }
        button(R.string.arm_ai) {
            val origin = gateway.text.toString()
            val host = GatewayOrigin.host(origin)
            if (host == null) { toast(R.string.bad_gateway); return@button }
            AlertDialog.Builder(this).setMessage(getString(R.string.approve_ai_lane, host))
                .setPositiveButton(android.R.string.ok) { _, _ ->
                    toast(if (PhoneLink.armAuxiliary(AuxKind.AI, origin)) R.string.ai_lane_armed else R.string.failed)
                }.setNegativeButton(android.R.string.cancel, null).show()
        }
        button(R.string.arm_recording) {
            if (runCatching { RecordingInbox.destination(this).exists() }.getOrDefault(true)) {
                toast(R.string.recording_received); return@button
            }
            AlertDialog.Builder(this).setMessage(R.string.approve_recording_lane)
                .setPositiveButton(android.R.string.ok) { _, _ ->
                    toast(if (PhoneLink.armAuxiliary(AuxKind.RECORDING)) R.string.recording_armed else R.string.failed)
                }.setNegativeButton(android.R.string.cancel, null).show()
        }
        button(R.string.cancel_aux) { PhoneLink.cancelAuxiliary() }
        button(R.string.export_recording) {
            if (runCatching { RecordingInbox.destination(this).isFile }.getOrDefault(false))
                saveRecording.launch("AuraHUD-recording.mp4")
            else toast(R.string.failed)
        }
        button(R.string.delete_recording) {
            AlertDialog.Builder(this).setMessage(R.string.confirm_delete_recording)
                .setPositiveButton(android.R.string.ok) { _, _ ->
                    val ok = runCatching { RecordingInbox.destination(this).delete() }.getOrDefault(false)
                    toast(if (ok) R.string.aux_idle else R.string.failed)
                }.setNegativeButton(android.R.string.cancel, null).show()
        }
        section = card(t("Notification sync", "알림 동기화"))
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
        section = card(t("Memo / teleprompter", "메모 / 텔레프롬프터"))
        text = EditText(this).apply {
            setHint(R.string.text_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            isSaveEnabled = false
            importantForAutofill = android.view.View.IMPORTANT_FOR_AUTOFILL_NO
            minLines = 3
            section.addView(this)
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
