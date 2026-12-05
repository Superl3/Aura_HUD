package io.github.superl3.aurahud

import android.Manifest
import android.app.AlertDialog
import android.content.*
import android.content.pm.PackageManager
import android.net.VpnService
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.WindowManager
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import io.github.superl3.aurahud.contract.ProviderResult
import io.github.superl3.aurahud.transport.PuckCompanionTransport
import io.github.superl3.aurahud.transport.wire.CompanionProtocolNotice
import io.github.superl3.puckbridge.*
import kotlinx.coroutines.*

/** Home Space only; the parent owns the live AUH4 transport and XR lifetime. */
class NConnectionActivity : ComponentActivity() {
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    private val bt=BluetoothPairing()
    private val handler=Handler(Looper.getMainLooper())
    private lateinit var ui:ConnectionUi
    private lateinit var transport:PuckCompanionTransport
    private lateinit var status:TextView
    private lateinit var detail:TextView
    private lateinit var vpnDetail:TextView
    private var foreground=false
    private var busy=false
    private var epoch=0L
    private var vpnPending=false
    private var wifiPending=false
    private var action:Job?=null
    private var permissionAction:(()->Unit)?=null
    private var offerCode:String?=null
    private var token:String?=null
    private var receiverRegistered=false
    private var wifiDialog:AlertDialog?=null
    private var vpnApprovalPeer:java.net.InetAddress?=null
    private val permissions=registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()){
        val a=permissionAction;permissionAction=null
        if(!isFinishing&&it.isNotEmpty()&&it.values.all { granted->granted })a?.invoke()
        else if(::detail.isInitialized)message(t("Permission denied. Retry explicitly.", "권한이 거부되었습니다. 다시 시도하세요."))
    }
    private val saveWifi=registerForActivityResult(ActivityResultContracts.StartActivityForResult()){result->
        wifiPending=false
        val code=result.data?.getIntegerArrayListExtra(Settings.EXTRA_WIFI_NETWORK_RESULT_LIST)?.singleOrNull()
        val success=result.resultCode==RESULT_OK&&(code==Settings.ADD_WIFI_RESULT_SUCCESS||code==Settings.ADD_WIFI_RESULT_ALREADY_EXISTS)
        if(success)message(t("Wi-Fi saved. Select the private network in Wi-Fi settings; keep it if Android warns of no Internet.", "Wi-Fi가 저장되었습니다. Wi-Fi 설정에서 전용 네트워크를 선택하고 인터넷 없음 경고가 나오면 연결을 유지하세요."))
        else message(t("Wi-Fi save cancelled or unsupported. Retry or use Wi-Fi settings.", "Wi-Fi 저장이 취소되었거나 지원되지 않습니다. 다시 시도하세요."))
    }
    private val vpnConsent=registerForActivityResult(ActivityResultContracts.StartActivityForResult()){result->
        val approved=vpnPending;vpnPending=false
        if(approved&&result.resultCode==RESULT_OK&&!isFinishing&&VpnService.prepare(this)==null)startVpn()
        else message(t("VPN not approved / local network unavailable", "VPN 미승인 또는 로컬 네트워크 연결 없음"))
    }
    private val receiver=object:BroadcastReceiver(){
        override fun onReceive(c:Context,i:Intent){
            if(i.action==BridgeLink.vpnAction()&&::vpnDetail.isInitialized)
                vpnDetail.text=i.getStringExtra("status")?.take(400).orEmpty()
        }
    }
    private fun t(en:String,ko:String)=ui.t(en,ko)
    private fun message(text:String){detail.text=text}
    private fun withPermissions(required:List<String>,a:()->Unit){
        val missing=required.filter{checkSelfPermission(it)!=PackageManager.PERMISSION_GRANTED}
        if(missing.isEmpty())a() else {permissionAction=a;permissions.launch(missing.toTypedArray())}
    }
    private fun wifiPermissions()=listOf(Manifest.permission.NEARBY_WIFI_DEVICES,Manifest.permission.ACCESS_FINE_LOCATION,Manifest.permission.ACCESS_COARSE_LOCATION)
    private fun btPermissions()=listOf(Manifest.permission.BLUETOOTH_CONNECT,Manifest.permission.BLUETOOTH_SCAN)
    private val refresh=object:Runnable{
        override fun run(){
            if(!foreground)return
            if(ControlsExchange.lookup(token)?.phone!==transport){finish();return}
            status.text=t("Saved Wi-Fi profile: ", "저장된 Wi-Fi 연결 정보: ")+(if(BridgeLink.hasProfile(this@NConnectionActivity))t("yes", "있음")else t("no", "없음"))+
                "\n"+t("Exact Wi-Fi joined: ", "전용 Wi-Fi 연결: ")+(if(BridgeLink.joined(this@NConnectionActivity))t("yes", "연결됨")else t("not confirmed", "미확인"))+
                "\n"+t("App-only Wi-Fi: ", "앱 전용 Wi-Fi: ")+BridgeLink.privateWifiStatus()+
                "\n"+t("BT recovery: ", "장기 재연결: ")+(if(BridgeLink.recoveryPeerConfigured(this@NConnectionActivity,false))t("configured","설정됨")else t("not configured","미설정"))+
                "\nDiscovery: "+BridgeLink.puckDiscoveryStatus()+"\nAUH4: "+transport.authenticatedState.value.connection.name+
                when(transport.protocolNotice.value){
                    CompanionProtocolNotice.INCOMPATIBLE -> "\n"+t("Incompatible connection attempt. If this is your phone, update both apps.", "호환되지 않는 연결 시도. 본인 스마트폰이라면 양쪽 앱을 업데이트하세요.")
                    CompanionProtocolNotice.UNCONFIRMED -> "\n"+t("AUH4 authentication unconfirmed.", "AUH4 인증 미확인.")
                    CompanionProtocolNotice.NONE -> ""
                }
            if(!BridgeLink.vpnRunning(this@NConnectionActivity))vpnDetail.text=t("VPN not running. Internet is not verified.", "VPN 꺼짐. 인터넷 연결은 검증되지 않았습니다.")
            handler.postDelayed(this,1000)
        }
    }
    override fun onCreate(state:Bundle?){
        super.onCreate(state)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        token=intent.getStringExtra("controlToken")
        val owner=ControlsExchange.lookup(token)?.phone
        if(owner==null||state!=null){finish();return}
        transport=owner
        ui=ConnectionUi(this,"XREAL Aura / Puck")
        val local=ui.card(t("01  Local connection", "01  로컬 연결"))
        status=ui.label(local,"",15)
        detail=ui.label(local,"",14)
        ui.button(local,t("Pair / Puck connects", "페어링 · Puck 연결")){pair(false)}
        ui.button(local,t("Reverse / Puck listens", "역방향 · Puck 대기")){pair(true)}
        ui.button(local,t("Cancel pairing", "페어링 취소")){cancelExchange(true);message(t("Cancelled", "취소됨"))}
        ui.button(local,t("Connect private Wi-Fi (app only)", "전용 Wi-Fi 직접 연결 (앱 전용)")){
            withPermissions(wifiPermissions()){
                val result=transport.requestPrivateWifi()
                message(if(result is ProviderResult.Success)t("Approve Android local Wi-Fi. A lost ready connection checks the same Wi-Fi and makes one Android request, even if scan results are missing. Denied/expired requests need your action.", "Android 로컬 Wi-Fi 연결을 승인하세요. 연결이 끊기면 같은 Wi-Fi를 검색한 뒤 Android에 한 번 다시 요청합니다. 검색 결과가 없어도 제한 시간 후 요청하며, 거절 또는 시간 초과 시 다시 연결해 주세요.")
                    else t("Direct Wi-Fi unavailable. Disconnect existing AuraHUD/VPN or use saved Wi-Fi.", "직접 Wi-Fi 연결 불가. 기존 AuraHUD/VPN 연결을 종료하거나 저장된 Wi-Fi를 이용하세요."))
            }
        }
        ui.button(local,t("Release app-only Wi-Fi", "앱 전용 Wi-Fi 종료")){
            cancelExchange(true);scope.launch{transport.releasePrivateWifi();message(t("App Wi-Fi request released","앱 전용 Wi-Fi 요청 종료"))}
        }
        ui.button(local,t("Save private Wi-Fi", "전용 Wi-Fi 저장")){withPermissions(wifiPermissions()){saveNetwork()}}
        ui.button(local,t("Open Wi-Fi settings", "Wi-Fi 설정 열기")){open(Settings.ACTION_WIFI_SETTINGS)}
        ui.button(local,t("Connect saved phone", "저장된 스마트폰 연결")){
            if(action?.isActive==true)return@button
            action=scope.launch {
                val r=transport.startPaired()
                message(if(r is ProviderResult.Success)t("Waiting for authenticated phone", "스마트폰 인증 대기 중")else t("No saved pairing or start failed", "등록 없음 또는 시작 실패"))
            }
        }
        ui.button(local,t("Disconnect AuraHUD only", "AuraHUD 연결만 종료")){
            cancelExchange(true);scope.launch{transport.disconnect()}
        }
        val vpn=ui.card(t("02  Optional Internet", "02  선택적 인터넷"))
        vpnDetail=ui.label(vpn,"",15)
        ui.label(vpn,t("Turn on Internet sharing in the phone first. Android VPN routes other Puck apps; AuraHUD itself remains excluded and uses its approved E3 relay. Other VPNs cannot run simultaneously. Stopping VPN may restore ordinary routing.", "스마트폰에서 인터넷 공유를 먼저 켜세요. VPN은 다른 Puck 앱을 연결하며 AuraHUD는 별도 승인된 E3 중계를 사용합니다. 다른 VPN과 동시 사용 불가. 종료 시 일반 경로로 돌아갈 수 있습니다."),14)
        ui.button(vpn,t("Start VPN / Android approval", "VPN 시작 · Android 승인")){
            withPermissions(wifiPermissions()+Manifest.permission.POST_NOTIFICATIONS){requestVpn()}
        }
        ui.button(vpn,t("Stop VPN only", "VPN만 종료")){vpnPending=false;vpnApprovalPeer=null;vpnDetail.text=t("Stopping VPN...", "VPN 종료 중...");runCatching{BridgeLink.stopVpn(this)}.onFailure{message(t("VPN stop failed; use Android VPN settings", "VPN 종료 실패. Android VPN 설정을 이용하세요."))}}
        val recovery=ui.card(t("Recovery", "복구"))
        ui.button(recovery,t("Manual Wi-Fi credentials (fallback)", "Wi-Fi 정보 확인 (대체 경로)")){
            val credentials=BridgeLink.manualWifi(this)
            if(credentials==null)message(t("No saved Wi-Fi profile", "저장된 Wi-Fi 정보 없음"))
            else {
                wifiDialog?.dismiss()
                wifiDialog=AlertDialog.Builder(this).setTitle(t("Private Wi-Fi credentials", "전용 Wi-Fi 정보"))
                    .setMessage(credentials).setPositiveButton(android.R.string.ok,null).create()
                wifiDialog?.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                wifiDialog?.show()
            }
        }
        ui.button(recovery,t("Select phone for long recovery", "장기 재연결용 스마트폰 지정")){
            withPermissions(btPermissions()){
                BondPicker.choose(this){_,device->
                    runCatching{BridgeLink.saveRecoveryPeer(this,false,device)}
                        .onSuccess{message(t("Recovery bond saved","장기 재연결 기기 저장됨"))}
                        .onFailure{message(t("Pair first or check bond","먼저 페어링하거나 Bluetooth 등록을 확인하세요."))}
                }
            }
        }
        ui.button(recovery,t("Disable long recovery", "장기 재연결 사용 안 함")){
            runCatching{BridgeLink.clearRecoveryPeer(this,false)}
                .onSuccess{message(t("Long recovery disabled","장기 재연결 해제"))}
                .onFailure{message(t("Recovery reset failed","장기 재연결 해제 실패"))}
        }
        ui.button(recovery,t("Bluetooth settings", "Bluetooth 설정")){open(Settings.ACTION_BLUETOOTH_SETTINGS)}
        ui.button(recovery,t("Location settings / Wi-Fi identity", "위치 설정 · Wi-Fi 식별")){open(Settings.ACTION_LOCATION_SOURCE_SETTINGS)}
        ui.button(recovery,t("Forget phone and Wi-Fi profile", "스마트폰 및 Wi-Fi 정보 초기화")){
            if(BridgeLink.vpnRunning(this)){message(t("Stop VPN first", "VPN을 먼저 종료하세요"));return@button}
            AlertDialog.Builder(this).setMessage(t("Forget both credentials here. Reset the phone too. Android may retain saved Wi-Fi; remove it in Settings if desired.", "이 기기의 연결 정보를 초기화합니다. 스마트폰도 초기화하세요. Android에 저장된 Wi-Fi는 필요하면 설정에서 삭제하세요."))
                .setPositiveButton(android.R.string.ok){_,_->cancelExchange(true);scope.launch {
                    val result=transport.forgetPhone()
                    val wifiOk=runCatching { BridgeLink.forgetProfile(this@NConnectionActivity) }.isSuccess
                    message(if(result is ProviderResult.Success&&wifiOk)t("Reset complete", "초기화 완료")else t("Reset incomplete", "초기화 미완료"))
                }}.setNegativeButton(android.R.string.cancel,null).show()
        }
        ui.button(recovery,t("Back to AuraHUD controls", "AuraHUD 설정으로 돌아가기")){finish()}
    }
    private fun open(action:String){runCatching{startActivity(Intent(action))}}
    private fun cancelExchange(cancelOffer:Boolean){
        epoch++;bt.cancel();busy=false;action?.cancel();action=null
        val previous=offerCode;offerCode=null
        if(cancelOffer&&previous!=null&&::transport.isInitialized)scope.launch(NonCancellable){
            transport.cancelPairing(previous)
        }
    }
    private fun pair(listen:Boolean){
        if(busy||action?.isActive==true){message(t("Cancel current exchange first", "현재 페어링을 먼저 취소하세요"));return}
        if(BridgeLink.vpnRunning(this)){message(t("Stop VPN before changing Wi-Fi profile", "Wi-Fi 정보 변경 전 VPN을 종료하세요"));return}
        withPermissions(btPermissions()+wifiPermissions()){
            BondPicker.choose(this){adapter,device->
                action=scope.launch{
                    val id=++epoch
                    val saved=transport.hasPairing.value
                    val outgoing=if(saved)Provisioning.saved() else {
                        val existing=transport.pairingOffer.value?.takeIf{it.expiresAtElapsedRealtimeMillis>SystemClock.elapsedRealtime()}
                        val offer=existing?: withContext(NonCancellable) {
                            val fresh=(transport.beginPairing() as? ProviderResult.Success)?.value
                            if(fresh!=null&&(!foreground||epoch!=id||!isActive)){transport.cancelPairing(fresh.code);null}else fresh
                        }
                        if(offer==null){message(t("Pairing offer unavailable", "페어링 준비 실패"));return@launch}
                        offerCode=offer.code;Provisioning.auth(offer.code)
                    }
                    if(!foreground||epoch!=id){if(!saved)offerCode?.let{transport.cancelPairing(it)};return@launch}
                    busy=true
                    bt.exchange(adapter,device,listen,false,saved,outgoing,
                        {if(foreground&&epoch==id)message(it)},
                        {envelope,info->
                            if(foreground&&epoch==id){
                                busy=false;message(info)
                                if(envelope==null){cancelExchange(true)}
                                else {
                                    val valid=!saved||transport.hasPairing.value
                                    if(!valid||(!saved&&!transport.hasPairing.value&&transport.pairingOffer.value?.code!=offerCode)){
                                        cancelExchange(true);message(t("Pairing offer expired", "페어링 시간이 초과되었습니다"))
                                    }else{
                                        action=scope.launch{
                                            val ok=runCatching {
                                                val incoming=Provisioning.expect(envelope,false,saved)
                                                withContext(Dispatchers.IO){
                                                    BridgeLink.saveProfile(this@NConnectionActivity,incoming.payload)
                                                    runCatching{BridgeLink.saveRecoveryPeer(this@NConnectionActivity,false,device)}
                                                }
                                            }.isSuccess
                                            if(ok&&epoch==id&&!isFinishing){
                                                offerCode=null // Keep authorized offer alive while Android Wi-Fi settings are open.
                                                if(saved)transport.startPaired()
                                                message(t("Profile saved. Save/join Wi-Fi to complete AUH4.", "연결 정보 저장됨. Wi-Fi 저장 및 연결 후 AUH4 인증을 완료하세요."))
                                                if(foreground)saveNetwork()
                                            }else {cancelExchange(true);message(t("Profile save failed", "연결 정보 저장 실패"))}
                                        }
                                    }
                                }
                            }
                        })
                }
            }
        }
    }
    private fun saveNetwork(){
        if(wifiPending)return
        if(BridgeLink.joined(this)){message(t("Private Wi-Fi already joined", "전용 Wi-Fi가 이미 연결되어 있습니다"));return}
        runCatching {
            val list=arrayListOf(BridgeLink.suggestion(this))
            wifiPending=true
            saveWifi.launch(Intent(Settings.ACTION_WIFI_ADD_NETWORKS).putParcelableArrayListExtra(Settings.EXTRA_WIFI_NETWORK_LIST,list))
        }.onFailure{wifiPending=false;message(t("Wi-Fi save unavailable. Re-pair or use Wi-Fi settings.", "Wi-Fi 저장 불가. 다시 페어링하거나 Wi-Fi 설정을 이용하세요."))}
    }
    private fun requestVpn(){
        if(BridgeLink.privateWifiRequested()){
            message(t("VPN over app-only Wi-Fi is not verified. Release it and use the saved system Wi-Fi for VPN.", "앱 전용 Wi-Fi의 VPN은 미검증입니다. 해당 연결을 종료하고 시스템에 저장된 Wi-Fi를 이용하세요."));return
        }
        if(!BridgeLink.nativeAvailable()){message(t("Native VPN engine unavailable in this build", "이 빌드에는 네이티브 VPN 엔진이 없습니다"));return}
        if(!BridgeLink.joined(this)){message(t("Join the exact private Wi-Fi first", "전용 Wi-Fi를 먼저 연결하세요"));return}
        if(BridgeLink.vpnRunning(this))return
        val peer=transport.authenticatedPeerAddress()
        if(!BridgeLink.approvedPeer(this,peer)){
            message(t("VPN unavailable: ", "VPN 시작 불가: ")+BridgeLink.vpnAvailability(this,peer));return
        }
        vpnApprovalPeer=peer
        AlertDialog.Builder(this).setMessage(t("Start a device VPN for other apps? Android may stop an existing VPN. Only the private phone relay will be used.", "다른 앱을 위한 기기 VPN을 시작할까요? 기존 VPN이 종료될 수 있습니다. 전용 스마트폰 중계만 사용합니다."))
            .setPositiveButton(android.R.string.ok){_,_->
                runCatching{val consent=VpnService.prepare(this);if(consent==null)startVpn()else{vpnPending=true;vpnConsent.launch(consent)}}.onFailure{vpnPending=false;message(t("VPN consent unavailable", "VPN 승인 불가"))}
            }.setNegativeButton(android.R.string.cancel,null).show()
    }
    private fun startVpn(){
        val approved=vpnApprovalPeer;vpnApprovalPeer=null
        val now=transport.authenticatedPeerAddress()
        if(approved==null||approved!=now||!BridgeLink.approvedPeer(this,now)){
            message(t("Private authenticated peer changed. Approve again.", "인증된 전용 연결이 변경되었습니다. 다시 승인하세요."));return
        }
        runCatching{BridgeLink.startVpn(this,approved)}.onFailure{e->
            message(t("VPN start failed: ", "VPN 시작 실패: ")+
                if(BridgeLink.approvedPeer(this,approved))e.javaClass.simpleName else BridgeLink.vpnAvailability(this,approved))
        }
    }
    override fun onStart(){
        super.onStart()
        if(!::transport.isInitialized)return
        registerReceiver(receiver,IntentFilter(BridgeLink.vpnAction()),BridgeLink.vpnPermission(this),null,Context.RECEIVER_NOT_EXPORTED)
        receiverRegistered=true
    }
    override fun onResume(){
        super.onResume()
        if(!::transport.isInitialized)return
        foreground=true;handler.post(refresh);runCatching{BridgeLink.queryVpn(this)}
    }
    override fun onPause(){wifiDialog?.dismiss();wifiDialog=null;foreground=false;handler.removeCallbacks(refresh);if(busy)cancelExchange(true);super.onPause()}
    override fun onStop(){if(receiverRegistered){unregisterReceiver(receiver);receiverRegistered=false};super.onStop()}
    override fun onDestroy(){cancelExchange(true);bt.destroy();scope.cancel();super.onDestroy()}
}
