package io.github.superl3.aurahud.phone

import io.github.superl3.aurahud.transport.wire.CompanionProtocolNotice

import android.Manifest
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.WindowManager
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import io.github.superl3.aurahud.contract.ConnectionState
import io.github.superl3.aurahud.transport.wire.PairCode
import io.github.superl3.puckbridge.*

class NConnectionActivity : ComponentActivity() {
    private val bt = BluetoothPairing()
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var ui: ConnectionUi
    private lateinit var status: TextView
    private lateinit var pairing: TextView
    private lateinit var start: Button
    private lateinit var band: Button
    private var compatibility=true
    private lateinit var internet: Button
    private lateinit var currentInternet: Button
    private var busy = false
    private var foreground = false
    private var epoch = 0L
    private var permissionAction: (() -> Unit)? = null
    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        val action = permissionAction; permissionAction = null
        if (!isFinishing && it.isNotEmpty() && it.values.all { granted -> granted }) action?.invoke()
        else if (!isFinishing && ::pairing.isInitialized) message(t("Permission denied. Retry from this screen.", "권한이 거부되었습니다. 다시 시도하세요."))
    }
    private fun t(en: String, ko: String) = ui.t(en, ko)
    private fun message(text: String) { pairing.text = text }
    private fun withPermissions(required: List<String>, action: () -> Unit) {
        val missing = required.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isEmpty()) action()
        else { permissionAction = action; permissions.launch(missing.toTypedArray()) }
    }
    private fun notifications() = if (Build.VERSION.SDK_INT >= 33) listOf(Manifest.permission.POST_NOTIFICATIONS) else emptyList()
    private fun wifiPermissions() = if (Build.VERSION.SDK_INT >= 33) listOf(Manifest.permission.NEARBY_WIFI_DEVICES)
        else listOf(Manifest.permission.ACCESS_FINE_LOCATION)
    private fun btPermissions() = if (Build.VERSION.SDK_INT >= 31) listOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN) else emptyList()
    private val refresh = object : Runnable {
        override fun run() {
            if (!foreground) return
            status.text = BridgeLink.phoneStatus() + "\nDiscovery: " + BridgeLink.phoneDiscoveryStatus() + "\nAUH4: " + PhoneLink.state.name + " / " + PhoneLink.connectionStep +
                (when(PhoneLink.protocolNotice){
                    CompanionProtocolNotice.INCOMPATIBLE -> "\n"+t("Protocol mismatch. Update both apps.", "프로토콜 불일치. 양쪽 앱을 업데이트하세요.")
                    CompanionProtocolNotice.UNCONFIRMED -> "\n"+t("AUH4 authentication unconfirmed. Check pairing and both app versions.", "AUH4 인증 미확인. 페어링과 양쪽 앱 버전을 확인하세요.")
                    CompanionProtocolNotice.NONE -> ""
                }) +
                "\n" + t("Pairing: ", "페어링: ") + if (PhoneLink.saved(this@NConnectionActivity)) t("saved", "저장됨") else t("not saved", "미등록")
            start.isEnabled = !BridgeLink.phoneStopping()
            band.isEnabled = !BridgeLink.phoneRunning() && !BridgeLink.phoneStopping()
            start.text = if (BridgeLink.phoneStopping()) t("Stopping local group", "로컬 그룹 종료 중") else if (BridgeLink.phoneRunning()) t("Stop local connection", "로컬 연결 종료") else t("Start local connection", "로컬 연결 시작")
            internet.text = if (BridgeLink.phoneInternetRequested()) t("Stop Internet sharing only", "인터넷 공유만 종료") else t("Enable Internet sharing", "인터넷 공유 시작")
            internet.isEnabled = BridgeLink.phoneLocalReady()
            currentInternet.isEnabled = BridgeLink.phoneLocalReady() && !BridgeLink.phoneInternetRequested()
            handler.postDelayed(this, 1000)
        }
    }
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        ui = ConnectionUi(this,"XREAL Aura / phone")
        val connection = ui.card(t("01  Local connection", "01  로컬 연결"))
        status = ui.label(connection,"",15)
        compatibility=getSharedPreferences("n-connection",MODE_PRIVATE).getBoolean("compatibility",true)
        fun bandText()=if(compatibility)t("Wi-Fi band: 2.4GHz compatibility", "Wi-Fi 대역: 2.4GHz 호환") else t("Wi-Fi band: automatic", "Wi-Fi 대역: 자동")
        band=ui.button(connection,bandText()){
            if(!BridgeLink.phoneRunning()&&!BridgeLink.phoneStopping()){
                compatibility=!compatibility
                getSharedPreferences("n-connection",MODE_PRIVATE).edit().putBoolean("compatibility",compatibility).apply()
                band.text=bandText()
            }
        }
        start = ui.button(connection,t("Start local connection", "로컬 연결 시작")) {
            if (BridgeLink.phoneRunning()) {
                cancelPair()
                RelayService.cancelPending(); PhoneLink.stop(); stopService(Intent(this,RelayService::class.java))
                BridgeLink.stopPhone(this)
            } else withPermissions(wifiPermissions()+notifications()) {
                runCatching {
                    BridgeLink.startPhone(this,compatibility)
                    if (PhoneLink.saved(this)) RelayService.begin(this,null)
                }.onFailure { message(t("Local start failed", "로컬 연결 시작 실패")) }
            }
        }
        ui.button(connection,t("Connect saved Puck", "저장된 Puck 재연결")) {
            withPermissions(notifications()) {
                if (!PhoneLink.saved(this)) message(t("Pair first", "먼저 페어링하세요"))
                else if (!RelayService.begin(this,null)) message(t("Connection start failed", "연결 시작 실패"))
            }
        }
        val enroll=ui.card(t("02  First setup", "02  최초 설정"))
        ui.label(enroll,t("Start the private group, then listen here and connect from Puck. Only choose your own bonded device. For existing AUH4 pairs, the same setup updates Wi-Fi only.", "전용 그룹을 시작한 뒤 스마트폰에서 대기하고 Puck에서 연결하세요. 등록된 본인 기기만 선택하세요. 기존 AUH4 페어링은 Wi-Fi 정보만 갱신합니다."),14)
        pairing=ui.label(enroll,"",15)
        ui.button(enroll,t("Pair / phone listens", "페어링 · 스마트폰 대기")) { pair(true) }
        ui.button(enroll,t("Reverse / phone connects", "역방향 · 스마트폰 연결")) { pair(false) }
        ui.button(enroll,t("Cancel pairing", "페어링 취소")) { cancelPair(); message(t("Cancelled", "취소됨")) }
        val vpn=ui.card(t("03  Optional Internet", "03  선택적 인터넷 공유"))
        ui.label(vpn,t("Local AuraHUD features do not require a VPN. Choose mobile-only or current phone Internet. Data charges may apply. Start the VPN separately on Puck.", "AuraHUD 로컬 기능에는 VPN이 필요 없습니다. 모바일 데이터 전용 또는 스마트폰 현재 인터넷 중 선택하세요. 요금이 발생할 수 있으며 Puck에서 VPN을 별도로 시작하세요."),14)
        internet=ui.button(vpn,t("Enable Internet sharing", "인터넷 공유 시작")) {
            if(BridgeLink.phoneInternetRequested()) runCatching { BridgeLink.setInternet(this,false) }
            else AlertDialog.Builder(this).setTitle(t("Share mobile Internet?", "모바일 인터넷 공유?"))
                .setMessage(t("Use mobile data only. If a phone VPN is active, this mode will not bypass it. A small HTTPS connectivity check is made. Puck requires separate Android VPN consent. No manual proxy settings.", "모바일 데이터만 사용합니다. 스마트폰 VPN이 켜져 있으면 우회하지 않습니다. 작은 HTTPS 연결 확인을 수행하며 Puck에서 별도 VPN 승인이 필요합니다. 수동 프록시 설정은 없습니다."))
                .setPositiveButton(android.R.string.ok) { _,_->runCatching { BridgeLink.setInternet(this,true) }.onFailure { message(t("Relay start failed", "중계 시작 실패")) } }
                .setNegativeButton(android.R.string.cancel,null).show()
        }
        currentInternet=ui.button(vpn,t("Share current phone Internet", "스마트폰 현재 인터넷 공유")){
            if(BridgeLink.phoneInternetRequested())return@button
            AlertDialog.Builder(this).setTitle(t("Share current phone Internet?", "현재 인터넷을 공유할까요?"))
                .setMessage(t("Use the phone's current Internet, including its existing VPN or Wi-Fi. This is not mobile-only. The selected route is checked explicitly. If the current network changes, sharing stops until approved again. A small HTTPS connectivity check is made.",
                    "현재 스마트폰 인터넷을 공유합니다. 기존 VPN 또는 Wi-Fi를 포함하며 모바일 데이터 전용은 아닙니다. 선택한 경로를 검사하며 네트워크가 바뀌면 공유를 종료하고 다시 승인을 받습니다. 작은 HTTPS 연결 확인을 수행합니다."))
                .setPositiveButton(android.R.string.ok){_,_->runCatching{BridgeLink.shareCurrentInternet(this)}.onFailure{message(t("Relay start failed","중계 시작 실패"))}}
                .setNegativeButton(android.R.string.cancel,null).show()
        }
        val advanced=ui.card(t("Recovery", "복구"))
        ui.button(advanced,t("Select Puck for long recovery", "장기 재연결용 Puck 지정")){
            withPermissions(btPermissions()){
                BondPicker.choose(this){_,device->
                    runCatching{BridgeLink.saveRecoveryPeer(this,true,device)}
                        .onSuccess{message(t("Recovery bond saved","장기 재연결 기기 저장됨"))}
                        .onFailure{message(t("Start the local group and pair first","로컬 연결과 페어링을 먼저 완료하세요."))}
                }
            }
        }
        ui.button(advanced,t("Disable long recovery", "장기 재연결 사용 안 함")){
            runCatching{BridgeLink.clearRecoveryPeer(this,true)}
                .onSuccess{message(t("Long recovery disabled","장기 재연결 해제"))}
                .onFailure{message(t("Recovery reset failed","장기 재연결 해제 실패"))}
        }
        ui.button(advanced,t("Bluetooth settings", "Bluetooth 설정")) { open(Settings.ACTION_BLUETOOTH_SETTINGS) }
        ui.button(advanced,t("Wi-Fi settings", "Wi-Fi 설정")) { open(Settings.ACTION_WIFI_SETTINGS) }
        ui.button(advanced,t("Reset both saved credentials on phone", "스마트폰 연결 정보 초기화")) {
            if(BridgeLink.phoneRunning()){message(t("Stop the local group first", "로컬 연결을 먼저 종료하세요"));return@button}
            AlertDialog.Builder(this).setMessage(t("Forget AUH4 and rotate the private Wi-Fi/SOCKS profile at next start. Forget the phone on Puck too. This does not delete recordings.", "AUH4와 Wi-Fi/SOCKS 연결 정보를 초기화합니다. Puck에서도 등록을 해제하세요. 녹화 파일은 삭제하지 않습니다."))
                .setPositiveButton(android.R.string.ok) { _,_->
                    cancelPair();RelayService.cancelPending();stopService(Intent(this,RelayService::class.java))
                    val ok=PhoneLink.forget(this)
                    runCatching { BridgeLink.resetPhoneProfile(this) }.onFailure { message(t("Profile reset failed", "초기화 실패")) }
                    if(ok) message(t("Pairing reset; re-pair both devices", "초기화 완료. 양쪽 기기를 다시 페어링하세요"))
                }.setNegativeButton(android.R.string.cancel,null).show()
        }
        ui.button(advanced,t("Back to dashboard", "대시보드로 돌아가기")){finish()}
    }
    private fun open(action:String){runCatching{startActivity(Intent(action))}}
    private fun cancelPair(){epoch++;bt.cancel();busy=false}
    private fun pair(listen:Boolean){
        if(busy){message(t("Cancel the current exchange first", "현재 페어링을 먼저 취소하세요"));return}
        if(!BridgeLink.phoneLocalReady()){message(t("Wait until group and IP are ready", "그룹과 IP 준비를 기다리세요"));return}
        withPermissions(btPermissions()+notifications()){
            BondPicker.choose(this){ adapter, device ->
                val profile=BridgeLink.phoneProfile() ?: return@choose
                val saved=PhoneLink.saved(this)
                val id=++epoch;busy=true
                bt.exchange(adapter,device,listen,true,saved,Provisioning.wifi(profile),
                    { if(foreground&&epoch==id)message(it) },
                    { envelope,detail ->
                        if(foreground&&epoch==id){
                            busy=false;message(detail)
                            if(envelope!=null&&BridgeLink.phoneProfile()==profile&&PhoneLink.saved(this)==saved){
                                val result=runCatching {
                                    val incoming=Provisioning.expect(envelope,true,saved)
                                    val code=if(saved)null else PairCode.parse(incoming.payload)
                                    val started=RelayService.begin(this,code)
                                    if(started)runCatching{BridgeLink.saveRecoveryPeer(this,true,device)}
                                    started
                                }.getOrDefault(false)
                                message(if(result)t("Profile exchanged. Waiting for authenticated Puck.", "연결 정보 교환 완료. Puck 인증 대기 중.") else t("AUH4 start failed", "AUH4 연결 시작 실패"))
                            }
                        }
                    })
            }
        }
    }
    override fun onResume(){super.onResume();foreground=true;handler.removeCallbacks(refresh);handler.post(refresh)}
    override fun onPause(){foreground=false;handler.removeCallbacks(refresh);cancelPair();super.onPause()}
    override fun onDestroy(){permissionAction=null;bt.destroy();super.onDestroy()}
}
