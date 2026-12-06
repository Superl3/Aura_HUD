package io.github.superl3.puckbridge;

import android.app.*;
import android.content.*;
import android.net.*;
import android.net.wifi.WifiManager;
import android.location.LocationManager;
import java.util.concurrent.*;
import android.net.wifi.p2p.*;
import android.os.*;
import java.io.*;
import java.net.*;
import java.util.*;

/** Phone role. Keep the private group while recovering cellular; never fall back to default uplink. */
public final class BridgeService extends Service {
    static volatile String status="Stopped", pairingCode="";
    static volatile String wifiStage="대기", cellularStage="대기", relayStage="대기";
    static volatile boolean wifiReady, cellularReady;
    private final ExecutorService validationWorker=Executors.newSingleThreadExecutor();
    private final Runnable validateTask=this::validateCellular;
    private boolean validationInFlight;
    static volatile String uplinkMode="OFF", uplinkNotice="None";
    private volatile Network approvedCurrent;
    private volatile UplinkPolicy.Mode mode=UplinkPolicy.Mode.CELLULAR;
    private ConnectivityManager.NetworkCallback defaultGuard;
    private int cellularEpoch, validationFailures;
    private long cellularDeadline;
    private long groupDeadline, createDeadline;
    private int createEpoch, queryFailures, bindFailures;
    private String lastWifiFailure="";
    static volatile SocksRelay relay;
    static volatile boolean running, internetRequested, teardownPending;
    static volatile String groupResult="Idle";
    static volatile int groupFrequency, groupClients;
    private final GroupShutdown shutdown=new GroupShutdown();
    private String stopReason;
    private boolean stoppedCleanly;
    private int stoppedCreateEpoch;
    private final Runnable stopPoll=this::pollStop;
    static volatile String groupInterface = "";
    static volatile Rendezvous rendezvous;
    private static volatile RecoveryBeacon.Server recovery;
    static String recoveryStatus(){RecoveryBeacon.Server s=recovery;return s==null?"Off":s.status();}
    private void refreshRecovery(){
        closeRecovery();
        String address=PairingProfile.recoveryPeer(this,"phone",profile);
        if(address==null||stopping)return;
        RecoveryBeacon.Server s=new RecoveryBeacon.Server(this,profile,address,()->running&&wifiReady&&!teardownPending&&rendezvous!=null);
        recovery=s;s.start();
    }
    private void closeRecovery(){
        RecoveryBeacon.Server s=recovery;recovery=null;if(s!=null)s.close();
    }
    private final Handler handler=new Handler(Looper.getMainLooper());
    private ConnectivityManager cm;
    private ConnectivityManager.NetworkCallback callback;
    private WifiP2pManager p2p;
    private WifiP2pManager.Channel channel;
    private Network mobile;
    private PairingProfile profile;
    private InetAddress local;
    private boolean stopping, validated, creating;
    private EgressGate egress;
    private long retryAfter;
    private int retries, frequency;
    private boolean prefer5, compatibility, registered, polling;
    private int pollEpoch;
    private final Runnable pollTask = this::poll;
    private final BroadcastReceiver p2pEvents = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            // Broadcast is a hint only; trust the framework query, not untrusted extras.
            schedulePoll(0);
        }
    };
    private void schedulePoll(long delay) {
        if (stopping) return;
        handler.removeCallbacks(pollTask);
        handler.postDelayed(pollTask, delay);
    }
    @Override public IBinder onBind(Intent i){return null;}
    @Override public int onStartCommand(Intent i,int flags,int id) {
        if(i!=null && "STOP".equals(i.getAction())) {beginStop("Stopped");return START_NOT_STICKY;}
        if(running){
            if(stopping)return START_NOT_STICKY;
            if(i!=null&&"RECOVERY_REFRESH".equals(i.getAction())){refreshRecovery();return START_NOT_STICKY;}
            if(i!=null && "INTERNET_ON".equals(i.getAction())) enableInternet(UplinkPolicy.Mode.CELLULAR);
            if(i!=null && "INTERNET_CURRENT_ON".equals(i.getAction())) enableInternet(UplinkPolicy.Mode.CURRENT);
            if(i!=null && "INTERNET_OFF".equals(i.getAction())) disableInternet("Internet sharing off");
            return START_NOT_STICKY;
        }
        if(i==null || !"LOCAL_START".equals(i.getAction())) { stopSelf(); return START_NOT_STICKY; }
        running=true; stopping=false; teardownPending=false; internetRequested=false; status="Starting phone bridge"; pairingCode="";
        groupResult="Starting";groupFrequency=0;groupClients=0;
        wifiStage="Wi-Fi Direct 준비";cellularStage="모바일 데이터 요청";relayStage="대기";wifiReady=false;cellularReady=false;cellularStage="Off";relayStage="Off";
        long now=SystemClock.elapsedRealtime();groupDeadline=now+60000;cellularDeadline=now+60000;
        NotificationManager nm=getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("bridge","Wireless bridge",NotificationManager.IMPORTANCE_LOW));
        PendingIntent stop=PendingIntent.getService(this,1,new Intent(this,BridgeService.class).setAction("STOP"),PendingIntent.FLAG_IMMUTABLE);
        try {
        startForeground(1,new Notification.Builder(this,"bridge").setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle("PUCK Bridge / phone").setContentText("Private wireless sharing")
            .addAction(new Notification.Action.Builder(null,"Stop Wi-Fi Direct",stop).build()).setOngoing(true).build());
            WifiManager wm=getApplicationContext().getSystemService(WifiManager.class);
            if(Build.VERSION.SDK_INT<29){fatal("Wi-Fi Direct setup requires Android 10+; use same-LAN mode");return START_NOT_STICKY;}
            if(wm==null||!wm.isWifiEnabled()){fatal("Wi-Fi is disabled. Enable Wi-Fi in Settings.");return START_NOT_STICKY;}
            profile=PairingProfile.load(this,"phone");
            if(profile==null||!profile.modern()){
                profile=PairingProfile.fresh(); PairingProfile.save(this,"phone",profile);
            }
            prefer5=i!=null && i.getBooleanExtra("prefer5",false);
            compatibility=i!=null && i.getBooleanExtra("compatibility",true);
            cm=getSystemService(ConnectivityManager.class);
            p2p=getSystemService(WifiP2pManager.class);
            if(p2p==null){fatal("Wi-Fi Direct unavailable");return START_NOT_STICKY;}
            channel=p2p.initialize(this,getMainLooper(),()->fatal("P2P channel disconnected; restart"));
            if(channel==null){fatal("P2P initialization failed");return START_NOT_STICKY;}
            IntentFilter events = new IntentFilter(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION);
            events.addAction(WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION);
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(p2pEvents, events, Context.RECEIVER_EXPORTED);
            else registerReceiver(p2pEvents, events);
            registered = true;
            refreshRecovery();poll();
        }catch(Exception e){fatal("Startup: "+e.getClass().getSimpleName());}
        return START_NOT_STICKY;
    }
    private boolean defaultVpn(){
        Network active=cm==null?null:cm.getActiveNetwork();
        NetworkCapabilities caps=active==null?null:cm.getNetworkCapabilities(active);
        return caps!=null&&caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN);
    }
    private boolean eligible(Network n,NetworkCapabilities caps,UplinkPolicy.Mode selected){
        if(n==null||caps==null||cm==null)return false;
        if(selected==UplinkPolicy.Mode.CURRENT&&!n.equals(approvedCurrent))return false;
        return UplinkPolicy.eligible(selected,caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR),
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN),caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET),
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_RESTRICTED),
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL),defaultVpn(),n.equals(cm.getActiveNetwork()));
    }
    private void enableInternet(UplinkPolicy.Mode requested){
        if(stopping||internetRequested||!running)return;
        if(requested==UplinkPolicy.Mode.CELLULAR&&defaultVpn()){
            status="Phone VPN active; cellular-only sharing not started. Choose current Internet or stop phone VPN yourself.";
            cellularStage=status;uplinkNotice=status;return;
        }
        if(requested==UplinkPolicy.Mode.CURRENT){
            approvedCurrent=cm.getActiveNetwork();
            if(approvedCurrent==null){uplinkNotice="No active phone Internet; sharing not started";return;}
        }else approvedCurrent=null;
        mode=requested;uplinkMode=mode.name();uplinkNotice="Checking selected route";
        internetRequested=true;cellularDeadline=SystemClock.elapsedRealtime()+60000;
        cellularStage="Requesting "+uplinkMode;relayStage="Waiting for selected uplink";
        try{
            callback=new ConnectivityManager.NetworkCallback(){
                @Override public void onAvailable(Network n){handler.post(()->{
                    if(stopping||!internetRequested||callback!=this)return;
                    if(mode==UplinkPolicy.Mode.CURRENT&&!n.equals(approvedCurrent)){
                        disableInternet("Phone default network changed; approve sharing again");return;
                    }
                    if(!n.equals(mobile)){
                        if(mobile!=null)dropRelay("Selected uplink changed");
                        mobile=n;cellularEpoch++;validationInFlight=false;validationFailures=0;
                        validated=false;cellularReady=false;handler.removeCallbacks(validateTask);
                        cellularDeadline=SystemClock.elapsedRealtime()+60000;
                    }
                    observeCellular(n,cm.getNetworkCapabilities(n));
                });}
                @Override public void onCapabilitiesChanged(Network n,NetworkCapabilities c){handler.post(()->{
                    if(!stopping&&internetRequested&&callback==this&&n.equals(mobile))observeCellular(n,c);
                });}
                @Override public void onLost(Network n){handler.post(()->{
                    if(stopping||!internetRequested||callback!=this||!n.equals(mobile))return;
                    if(mode==UplinkPolicy.Mode.CURRENT){disableInternet("Approved current network lost; approve sharing again");return;}
                    cellularEpoch++;mobile=null;validated=false;cellularReady=false;validationInFlight=false;
                    handler.removeCallbacks(validateTask);cellularStage="Selected uplink lost";
                    cellularDeadline=SystemClock.elapsedRealtime()+60000;dropRelay("Selected uplink lost; waiting for recovery");
                    schedulePoll(1000);
                });}
                @Override public void onUnavailable(){handler.post(()->{
                    if(!stopping&&internetRequested&&callback==this)disableInternet("Selected uplink unavailable");
                });}
            };
            if(mode==UplinkPolicy.Mode.CURRENT)cm.registerDefaultNetworkCallback(callback);
            else{
                // Do not silently bypass an independently configured phone VPN.
                defaultGuard=new ConnectivityManager.NetworkCallback(){
                    private void check(){handler.post(()->{
                        if(defaultGuard==this&&internetRequested&&mode==UplinkPolicy.Mode.CELLULAR&&defaultVpn())
                            disableInternet("Phone VPN activated; cellular-only sharing stopped");
                    });}
                    @Override public void onAvailable(Network n){check();}
                    @Override public void onCapabilitiesChanged(Network n,NetworkCapabilities c){check();}
                };
                cm.registerDefaultNetworkCallback(defaultGuard);
                cm.requestNetwork(new NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_RESTRICTED)
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN).build(),callback);
            }
            schedulePoll(0);
        }catch(RuntimeException e){disableInternet("Uplink request failed: "+e.getClass().getSimpleName());}
    }
    private void disableInternet(String reason){
        internetRequested=false;uplinkMode="OFF";uplinkNotice=reason;approvedCurrent=null;cellularEpoch++;mobile=null;validated=false;
        cellularReady=false;validationInFlight=false;handler.removeCallbacks(validateTask);
        ConnectivityManager.NetworkCallback old=callback,guard=defaultGuard;callback=null;defaultGuard=null;
        if(cm!=null&&old!=null)try{cm.unregisterNetworkCallback(old);}catch(RuntimeException ignored){}
        if(cm!=null&&guard!=null)try{cm.unregisterNetworkCallback(guard);}catch(RuntimeException ignored){}
        dropRelay(reason);cellularStage=reason;relayStage="Off";
    }
    private void groupReady(){
        if(local==null||profile==null||!wifiReady)return;
        PairingProfile current=profile.withHost(local.getHostAddress());
        pairingCode=current.code();
        if(rendezvous==null && local instanceof Inet4Address){
            try{rendezvous=new Rendezvous((Inet4Address)local);}catch(IOException|RuntimeException ignored){}
        }
        if(!internetRequested){status="Local Wi-Fi Direct group ready; Internet sharing off"; relayStage="Off";}
        maybeStart();
    }
    private void clearGroup(){
        pairingCode="";
        Rendezvous old=rendezvous;rendezvous=null;if(old!=null)old.close();
    }
    private void observeCellular(Network n,NetworkCapabilities caps){
        if(mode==UplinkPolicy.Mode.CELLULAR&&defaultVpn()){
            disableInternet("Phone VPN active; cellular-only sharing stopped");return;
        }
        if(mode==UplinkPolicy.Mode.CURRENT&&!n.equals(cm.getActiveNetwork())){
            disableInternet("Phone default network changed; approve sharing again");return;
        }
        if(!eligible(n,caps,mode)){
            if(validated)cellularDeadline=SystemClock.elapsedRealtime()+60000;
            cellularEpoch++;validationInFlight=false;validated=false;cellularReady=false;handler.removeCallbacks(validateTask);
            cellularStage="Selected uplink not eligible";dropRelay(cellularStage);return;
        }
        if(validated&&!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)){
            validated=false;cellularReady=false;dropRelay("Selected uplink validation lost");
            cellularDeadline=SystemClock.elapsedRealtime()+60000;
        }
        if(validated){maybeStart();return;}
        cellularStage="Checking selected network sockets";
        if(!validationInFlight&&!handler.hasCallbacks(validateTask))handler.postDelayed(validateTask,500);
    }
    private void validateCellular(){
        if(stopping||!internetRequested||validated||mobile==null||validationInFlight)return;
        Network n=mobile;UplinkPolicy.Mode selected=mode;int epoch=cellularEpoch;validationInFlight=true;
        validationWorker.execute(()->{
            boolean ok=false;String phase="TCP_SOCKET";String diagnostic="";HttpURLConnection conn=null;
            try{
                if(!eligible(n,cm.getNetworkCapabilities(n),selected))throw new IOException("Uplink changed");
                try(Socket ignored=n.getSocketFactory().createSocket()){}
                phase="UDP_BIND";
                try(DatagramSocket d=new DatagramSocket(null)){n.bindSocket(d);d.bind(new InetSocketAddress(0));}
                phase="HTTPS";
                conn=(HttpURLConnection)n.openConnection(new URL("https://connectivitycheck.gstatic.com/generate_204"),java.net.Proxy.NO_PROXY);
                conn.setConnectTimeout(5000);conn.setReadTimeout(5000);conn.setInstanceFollowRedirects(false);
                ok=conn.getResponseCode()==204;diagnostic=ok?"":"HTTPS_NON_204";
            }catch(IOException|RuntimeException e){diagnostic=phase+"/"+e.getClass().getSimpleName();}
            finally{if(conn!=null)conn.disconnect();}
            boolean pass=ok;String reason=diagnostic;handler.post(()->{
                if(stopping||!internetRequested||epoch!=cellularEpoch||selected!=mode||!n.equals(mobile))return;
                validationInFlight=false;if(validated)return;
                if(pass&&eligible(n,cm.getNetworkCapabilities(n),mode)){
                    validated=true;cellularReady=true;cellularStage="Selected uplink verified";uplinkNotice=cellularStage;validationFailures=0;maybeStart();
                }else{
                    cellularStage="Uplink check failed: "+reason+" ("+(++validationFailures)+")";
                    status=cellularStage;uplinkNotice=cellularStage;
                    handler.postDelayed(validateTask,Math.min(30000,3000L<<Math.min(validationFailures-1,3)));
                }
            });
        });
    }
    private void poll(){
        if(stopping)return;
        long now=SystemClock.elapsedRealtime();
        if(!wifiReady&&now>=groupDeadline){fatal("Wi-Fi Direct timeout: "+(lastWifiFailure.isEmpty()?wifiStage:lastWifiFailure));return;}
        if(internetRequested&&!cellularReady&&now>=cellularDeadline){disableInternet("Selected uplink timeout: "+cellularStage);}
        if(creating&&now>=createDeadline){
            // Unknown create completion is not a failed create. Starting another
            // request here would leave two platform operations unaccounted for.
            fatal("Group creation not confirmed; verifying removal");return;
        }
        if(polling){schedulePoll(1000);return;}
        polling=true;
        int epoch=++pollEpoch;
        handler.postDelayed(()->{
            if(!stopping&&polling&&pollEpoch==epoch){polling=false;pollEpoch++;queryFailures++;if(wifiReady){wifiReady=false;local=null;clearGroup();dropRelay("Group query timed out");groupDeadline=SystemClock.elapsedRealtime()+60000;}lastWifiFailure="Group query timeout ("+queryFailures+")";wifiStage="Wi-Fi Direct 조회 응답 없음 · 재시도";schedulePoll(3000);}
        },10000);
        try{
            p2p.requestGroupInfo(channel,g->{
                if(stopping||pollEpoch!=epoch)return;
                polling=false;queryFailures=0;
                boolean ours=g!=null && g.isGroupOwner() && profile.ssid.equals(g.getNetworkName());
                if(ours){
                    creating=false; retries=0; groupInterface=g.getInterface(); frequency=g.getFrequency();
                    groupFrequency=frequency;groupClients=g.getClientList().size();groupResult="Owner verified";wifiStage="무선 그룹 생성됨 · IP 확인";
                    InetAddress found=null;
                    try {
                        NetworkInterface ni=NetworkInterface.getByName(g.getInterface());
                        if(ni!=null)for(InetAddress a:Collections.list(ni.getInetAddresses()))
                            if(a instanceof Inet4Address && PairingProfile.privateIpv4(a.getHostAddress())){found=a;break;}
                    }catch(SocketException ignored){}
                    if(found!=null){
                        if(!found.equals(local)){dropRelay("Group address changed");local=found;clearGroup();}
                        wifiReady=true;wifiStage="Wi-Fi Direct 연결 준비 ("+frequency+" MHz)";groupReady();
                    }else{
                        // An existing relay with a temporarily redacted interface is rechecked against
                        // the framework's group-owner address; never bind to a guessed interface.
                        p2p.requestConnectionInfo(channel,info->{
                            if(stopping || pollEpoch!=epoch)return;
                            if(info==null||!info.groupFormed||!info.isGroupOwner||!(info.groupOwnerAddress instanceof Inet4Address)
                                    || !PairingProfile.privateIpv4(info.groupOwnerAddress.getHostAddress())){
                                if(wifiReady){wifiReady=false;groupDeadline=SystemClock.elapsedRealtime()+60000;local=null;clearGroup();dropRelay("Group address unavailable");}
                                schedulePoll(2000);return;
                            }
                            if(!info.groupOwnerAddress.equals(local)){dropRelay("Group address changed");local=info.groupOwnerAddress;clearGroup();}
                            wifiReady=true;wifiStage="Wi-Fi Direct 연결 준비 ("+frequency+" MHz)";groupReady();
                        });
                    }
                }else{
                    groupFrequency=0;groupClients=0;groupResult=g==null?"No group":"Other group active";
                    if(local!=null||wifiReady){groupDeadline=SystemClock.elapsedRealtime()+60000;wifiReady=false;}
                    if(local!=null || relay!=null){dropRelay("Group lost; recovering");local=null;clearGroup();}
                    if(g!=null){wifiStage="다른 Wi-Fi Direct 연결을 먼저 끊으세요";lastWifiFailure="Another P2P group is active";status=lastWifiFailure;}
                    else if(!creating && SystemClock.elapsedRealtime()>=retryAfter)createGroup();
                }
                if(!stopping) schedulePoll(wifiReady&&(!internetRequested||cellularReady)?60000:Math.max(1000,Math.min(5000,retryAfter-SystemClock.elapsedRealtime())));
            });
        }catch(RuntimeException e){fatal("P2P query: "+e.getClass().getSimpleName());}
    }
    private void createGroup(){
        creating=true;int epoch=++createEpoch;createDeadline=SystemClock.elapsedRealtime()+12000;
        try{
            WifiP2pConfig.Builder builder=new WifiP2pConfig.Builder().setNetworkName(profile.ssid).setPassphrase(profile.pass);
            // Explicit user choice; do not silently switch a working group or
            // remove somebody else's group. Compatibility is the default.
            String band="Auto";
            if(compatibility){builder.setGroupOperatingBand(WifiP2pConfig.GROUP_OWNER_BAND_2GHZ);band="2.4GHz";}
            else if(prefer5){builder.setGroupOperatingBand(WifiP2pConfig.GROUP_OWNER_BAND_5GHZ);band="5GHz";}
            groupResult="Creating "+band+" ("+(retries+1)+")";
            WifiP2pConfig cfg=builder.build();wifiStage="무선 그룹 생성 중 ("+band+", "+(retries+1)+"회)";
            p2p.createGroup(channel,cfg,new WifiP2pManager.ActionListener(){
                @Override public void onSuccess(){
                    if(stopping){if(epoch==stoppedCreateEpoch)scheduleStop(0);return;}
                    if(epoch!=createEpoch)return;
                    // Action success only means the request was accepted, not group/IP readiness.
                    wifiStage="그룹 요청 성공 · 실제 그룹 확인";schedulePoll(800);
                }
                @Override public void onFailure(int reason){
                    if(stopping){if(epoch==stoppedCreateEpoch){shutdown.creationFailed();scheduleStop(0);}return;}
                    if(epoch!=createEpoch)return;creating=false;retries++;
                    String why=reason==WifiP2pManager.BUSY?"BUSY":reason==WifiP2pManager.P2P_UNSUPPORTED?"P2P_UNSUPPORTED":reason==WifiP2pManager.ERROR?"ERROR":"code "+reason;
                    lastWifiFailure=why;wifiStage="그룹 생성 실패 ("+why+")";
                    if(reason==WifiP2pManager.P2P_UNSUPPORTED){fatal("Wi-Fi Direct unsupported by firmware");return;}
                    retryAfter=SystemClock.elapsedRealtime()+Math.min(8000,1000L<<Math.min(retries,3));
                    schedulePoll(Math.max(1000,retryAfter-SystemClock.elapsedRealtime()));
                }
            });
        }catch(RuntimeException e){creating=false;lastWifiFailure=e.getClass().getSimpleName();fatal("P2P creation: "+lastWifiFailure);}
    }
    private void maybeStart(){
        if(stopping || relay!=null || !internetRequested)return;
        if(local==null||mobile==null||!validated||!wifiReady){relayStage="Wi-Fi 및 모바일 데이터 대기";return;}
        relayStage="인터넷 전달 서비스 시작 중";
        Network network=mobile;
        UplinkPolicy.Mode selected=mode;
        EgressGate grant=new EgressGate();egress=grant;
        try{
            relay=new SocksRelay(local,1080,"puck",profile.token,new SocksRelay.Dialer(){
                private void allowed()throws IOException{
                    grant.requireOpen();
                    if(!eligible(network,cm.getNetworkCapabilities(network),selected))throw new IOException("Selected uplink changed");
                }
                @Override public InetAddress resolve(String host)throws IOException{
                    allowed();
                    InetAddress[] resolved=network.getAllByName(host);allowed();
                    for(InetAddress ip:resolved)if(SocksRelay.publicDestination(ip))return ip;
                    throw new IOException("non-public/unsupported destination");
                }
                @Override public Socket connect(InetAddress ip,int port)throws IOException{
                    allowed();Socket s=grant.track(network.getSocketFactory().createSocket());
                    try{s.connect(new InetSocketAddress(ip,port),10000);allowed();return s;}
                    catch(IOException|RuntimeException e){s.close();throw e;}
                    finally{grant.untrack(s);}
                }
                @Override public Socket connectHost(String host,int port)throws IOException{
                    allowed();InetAddress[] choices=network.getAllByName(host);allowed();
                    long deadline=SystemClock.elapsedRealtime()+9000;
                    IOException failure=new IOException("No public reachable address");
                    int attempts=0;
                    for(InetAddress ip:choices){
                        if(!SocksRelay.publicDestination(ip))continue;
                        long remaining=deadline-SystemClock.elapsedRealtime();
                        if(remaining<=0||attempts++>=3)break;
                        allowed();Socket s=grant.track(network.getSocketFactory().createSocket());
                        try{s.connect(new InetSocketAddress(ip,port),(int)Math.min(3000,remaining));allowed();return s;}
                        catch(IOException e){failure=e;s.close();}
                        catch(RuntimeException e){s.close();throw e;}
                        finally{grant.untrack(s);}
                    }
                    throw failure;
                }
                @Override public DatagramSocket udp()throws IOException{
                    allowed();DatagramSocket d=grant.track(new DatagramSocket(null));
                    try{network.bindSocket(d);d.bind(new InetSocketAddress(0));allowed();return d;}
                    catch(IOException|RuntimeException e){d.close();throw e;}
                    finally{grant.untrack(d);}
                }
            });
            PairingProfile current=profile.withHost(local.getHostAddress());
            pairingCode=current.code();
            status="Relay listening | "+frequency+" MHz | PUCK internet not verified";relayStage="인터넷 공유 준비 완료";bindFailures=0;
        }catch(Exception e){dropRelay("Relay bind failed: "+e.getClass().getSimpleName());relayStage="공유 포트 시작 실패 ("+(++bindFailures)+"/3)";if(bindFailures>=3)disableInternet("Relay bind failed");else schedulePoll(2000);}
    }
    private void dropRelay(String reason){
        EgressGate g=egress;egress=null;if(g!=null)g.close();
        SocksRelay r=relay;relay=null;if(r!=null)r.close();status=reason;relayStage="인터넷 전달 대기";
    }
    private void fatal(String s){if(!stopping)beginStop(s);}
    private void beginStop(String reason){
        if(stopping)return;
        stopping=true;teardownPending=true;stopReason=reason;closeRecovery();
        boolean pendingCreate=creating;stoppedCreateEpoch=createEpoch;
        creating=false;createEpoch++;polling=false;pollEpoch++;
        handler.removeCallbacksAndMessages(null);
        wifiReady=false;local=null;groupFrequency=0;groupClients=0;
        disableInternet(reason);clearGroup();
        groupResult="Stopping private group";status=reason;
        shutdown.begin(SystemClock.elapsedRealtime(),pendingCreate);
        if(p2p==null||channel==null||profile==null){finishStop(true);return;}
        scheduleStop(0);
    }
    private void scheduleStop(long delay){
        if(!shutdown.active())return;
        handler.removeCallbacks(stopPoll);handler.postDelayed(stopPoll,delay);
    }
    private void pollStop(){
        if(!shutdown.active())return;
        long now=SystemClock.elapsedRealtime();
        if(shutdown.expired(now)){finishStop(false);return;}
        int token=shutdown.next();
        // A missing platform callback is not a verified stop. No old callback
        // may issue a removal after this transaction has finished.
        handler.postDelayed(()->{if(shutdown.current(token))scheduleStop(0);},2500);
        try{
            p2p.requestGroupInfo(channel,g->{
                if(!shutdown.current(token))return;
                boolean ours=g!=null&&g.isGroupOwner()&&profile.ssid.equals(g.getNetworkName());
                GroupShutdown.Decision decision=shutdown.observe(SystemClock.elapsedRealtime(),ours);
                if(decision==GroupShutdown.Decision.WAIT){shutdown.next();scheduleStop(1000);return;}
                if(decision!=GroupShutdown.Decision.REMOVE){
                    finishStop(decision==GroupShutdown.Decision.VERIFIED);return;
                }
                shutdown.next(); // invalidate the group-query callback
                int removeToken=shutdown.beginRemoval();
                // Never issue a second removal while a previous request is unresolved.
                // Its callback owns a separate epoch from subsequent verification queries.
                scheduleStop(2500);
                try{
                    p2p.removeGroup(channel,new WifiP2pManager.ActionListener(){
                        @Override public void onSuccess(){
                            if(shutdown.removalResult(removeToken,true))scheduleStop(500);
                        }
                        @Override public void onFailure(int reason){
                            if(shutdown.removalResult(removeToken,false))scheduleStop(1000);
                        }
                    });
                }catch(RuntimeException e){if(shutdown.removalResult(removeToken,false))scheduleStop(1000);}
            });
        }catch(RuntimeException e){if(shutdown.current(token)){shutdown.next();scheduleStop(1000);}}
    }
    private void finishStop(boolean confirmed){
        shutdown.finish();stoppedCleanly=confirmed;
        groupResult=confirmed?"Group stopped / verified":"Group stop unconfirmed";
        status=confirmed?stopReason:stopReason+"; group removal unconfirmed";
        // Keep running/teardownPending until onDestroy has closed its own channel.
        stopSelf();
    }
    @Override public void onDestroy(){
        stopping=true;shutdown.finish();handler.removeCallbacksAndMessages(null);closeRecovery();
        if(registered){try{unregisterReceiver(p2pEvents);}catch(RuntimeException ignored){} registered=false;}
        String reason=status;
        wifiReady=false;cellularReady=false;groupFrequency=0;groupClients=0;
        validationWorker.shutdownNow();disableInternet(reason);clearGroup();
        // Never schedule an asynchronous group removal from a dead service.
        // Unexpected destruction cannot certify that the old group is gone.
        if(!stoppedCleanly)groupResult="Group stop unconfirmed";
        if(channel!=null)try{channel.close();}catch(RuntimeException ignored){}
        channel=null;running=false;teardownPending=false;
        stopForeground(STOP_FOREGROUND_REMOVE);super.onDestroy();
    }
}
