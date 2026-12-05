package io.github.superl3.puckbridge;

import android.app.*;
import android.content.*;
import android.net.*;
import android.net.wifi.*;
import android.os.*;
import java.io.*;
import java.util.concurrent.*;

/** Client role lives in :vpn. Native engine and process network binding never affect phone role. */
public final class PuckVpnService extends VpnService {
    static String statusPermission(Context c) { return c.getPackageName()+".N_VPN_STATUS"; }
    static final String ACTION_STATUS="io.github.superl3.aurahud.N_VPN_STATUS";
    static final String ACTION_QUERY="QUERY";
    private String state="idle";
    private final Handler main=new Handler(Looper.getMainLooper());
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private ConnectivityManager cm;
    private ConnectivityManager.NetworkCallback callback;
    private Network wifi;
    private PairingProfile profile;
    private PairingProfile activeProfile;
    private String approvedHost;
    private ParcelFileDescriptor tun;
    private boolean stopping, started, probing, manual, foreground;
    private int generation;
    private int failedProbes, wifiRetries;
    private long lastRx;
    private Network bound;
    private final Runnable healthTask=this::healthCheck;
    private final Runnable statsTask=new Runnable(){
        @Override public void run(){
            if(stopping||!started)return;
            publish(status);
            main.postDelayed(this,2000);
        }
    };
    private void scheduleHealth(long delay){
        if(stopping)return;main.removeCallbacks(healthTask);main.postDelayed(healthTask,delay);
    }
    private void healthCheck(){
        if(stopping||wifi==null)return;
        if(started&&failedProbes==0)try{
            long[] stats=NativeTunnel.stats();
            if(stats!=null&&stats.length==4&&stats[3]>lastRx){lastRx=stats[3];scheduleHealth(60000);return;}
        }catch(Throwable ignored){}
        probe();
    }
    private String status="Idle";
    private long lastProbe=-1;
    @Override public int onStartCommand(Intent i,int flags,int id){
        if(i!=null&&"STOP".equals(i.getAction())){finish("VPN stopped");return START_NOT_STICKY;}
        if(stopping)return START_NOT_STICKY;
        if(foreground){publish(status);return START_NOT_STICKY;}
        if(i!=null&&ACTION_QUERY.equals(i.getAction())){stopSelf();return START_NOT_STICKY;}
        try{
            NotificationManager nm=getSystemService(NotificationManager.class);
            nm.createNotificationChannel(new NotificationChannel("vpn","PUCK VPN",NotificationManager.IMPORTANCE_LOW));
            PendingIntent stop=PendingIntent.getService(this,21,new Intent(this,PuckVpnService.class).setAction("STOP"),PendingIntent.FLAG_IMMUTABLE);
            startForeground(22,new Notification.Builder(this,"vpn").setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle("PUCK Bridge VPN").setContentText("Private phone connection")
                .addAction(new Notification.Action.Builder(null,"Disconnect",stop).build()).setOngoing(true).build());
            foreground=true;
            if(i==null||!"START".equals(i.getAction())||VpnService.prepare(this)!=null){finish("VPN approval required");return START_NOT_STICKY;}
            approvedHost=i.getStringExtra("approvedHost");
            long age=SystemClock.elapsedRealtime()-i.getLongExtra("approvedAt",Long.MIN_VALUE);
            if(!PairingProfile.privateIpv4(approvedHost)||age<0||age>15000){finish("Private peer approval expired");return START_NOT_STICKY;}
            profile=PairingProfile.load(this,"puck");
            if(profile==null||!profile.modern())throw new IllegalStateException("No approved profile");
            if(!NativeTunnel.available())throw new IllegalStateException("Native engine unavailable");
            manual=true; // The user-approved saved local Wi-Fi is independent from VPN.
            cm=getSystemService(ConnectivityManager.class);
            requestWifi();
            main.postDelayed(()->{if(!stopping&&!started)finish("VPN startup timeout");},60000);
            // Network callbacks drive initial connection and recovery.
        }catch(Exception e){finish("VPN startup: "+e.getClass().getSimpleName());}
        return START_NOT_STICKY;
    }
    private void requestWifi(){
        if(stopping)return;
        if(callback!=null)try{cm.unregisterNetworkCallback(callback);}catch(RuntimeException ignored){}
        wifi=null; main.removeCallbacks(healthTask);generation++;
        int epoch=generation;
        NetworkRequest.Builder b=new NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
        if(!manual)b.setNetworkSpecifier(new WifiNetworkSpecifier.Builder().setSsid(profile.ssid).setWpa2Passphrase(profile.pass).build());
        class WifiCallback extends ConnectivityManager.NetworkCallback {
            WifiCallback(){super();}
            @android.annotation.TargetApi(31) WifiCallback(int flags){super(flags);}
            private void selected(Network n){
                if(stopping||epoch!=generation)return;
                java.net.Inet4Address host=WifiIdentity.currentHost(PuckVpnService.this,n,profile);
                if(host==null||!approvedHost.equals(host.getHostAddress())){
                    if(n.equals(wifi))finish("Private peer changed; reconnect explicitly");
                    return;
                }
                if(n.equals(wifi))return;
                if(wifi!=null){finish("Ambiguous private Wi-Fi; reconnect explicitly");return;}
                activeProfile=profile.withHost(host.getHostAddress());
                wifi=n;failedProbes=0;wifiRetries=0;state="auth";publish("Checking phone relay");probe();
            }
            @Override public void onAvailable(Network n){
                if(!manual)main.post(()->selected(n));
                else main.post(()->{if(stopping||epoch!=generation)return;if(WifiIdentity.matches(PuckVpnService.this,n,cm.getNetworkCapabilities(n),profile.ssid))selected(n);});
            }
            @Override public void onCapabilitiesChanged(Network n,NetworkCapabilities caps){
                if(manual)main.post(()->{
                    if(stopping||epoch!=generation)return;
                    if(WifiIdentity.matches(PuckVpnService.this,n,caps,profile.ssid))selected(n);
                    else if(n.equals(wifi)&&caps.getTransportInfo() instanceof WifiInfo&&!WifiIdentity.redacted(((WifiInfo)caps.getTransportInfo()).getSSID())){
                        finish("Paired Wi-Fi identity changed; reconnect explicitly");
                    }
                });
            }
            @Override public void onLinkPropertiesChanged(Network n,LinkProperties lp){
                if(manual)main.post(()->{
                    if(stopping||epoch!=generation)return;
                    if(WifiIdentity.matches(PuckVpnService.this,n,cm.getNetworkCapabilities(n),profile.ssid))selected(n);
                    else if(n.equals(wifi))finish("Private Wi-Fi identity lost; reconnect explicitly");
                });
            }
            @Override public void onLost(Network n){main.post(()->{
                if(stopping||epoch!=generation||!n.equals(wifi))return;
                wifi=null; main.removeCallbacks(healthTask); finish("Wi-Fi lost; VPN stopped. Reconnect explicitly.");
            });}
            @Override public void onUnavailable(){main.post(()->{
                if(stopping||epoch!=generation)return;
                manual=true;state="wifi_setup";publish("Direct request failed; use saved Wi-Fi with prefilled credentials");
                requestWifi();
            });}
        }
        callback=Build.VERSION.SDK_INT>=31&&manual?new WifiCallback(ConnectivityManager.NetworkCallback.FLAG_INCLUDE_LOCATION_INFO):new WifiCallback();
        try{
            state=manual?"wifi_wait":"wifi_request";
            if(manual)cm.registerNetworkCallback(b.build(),callback);
            else cm.requestNetwork(b.build(),callback,20000);
            publish(manual?"Waiting for matching saved Wi-Fi":"Requesting paired DIRECT Wi-Fi; approve system prompt");
        }catch(RuntimeException e){finish("Wi-Fi request: "+e.getClass().getSimpleName());}
    }
    private void probe(){
        if(stopping||wifi==null)return;
        if(probing){scheduleHealth(1000);return;}
        Network target=wifi;
        PairingProfile selected=activeProfile;
        if(selected==null)return;
        int epoch=generation;
        probing=true;
        worker.execute(()->{
            long ms=-1;
            try{ms=SocksProbe.test(()->target.getSocketFactory().createSocket(),selected);}catch(IOException|RuntimeException ignored){}
            long result=ms;
            main.post(()->{
                probing=false;
                if(stopping)return;
                if(epoch!=generation||!target.equals(wifi)){if(wifi!=null)scheduleHealth(0);return;}
                if(result<0){
                    if(started){finish("Relay lost; VPN stopped. Reconnect explicitly.");return;}
                    failedProbes++;state="relay_wait";publish("Phone relay unavailable; retrying ("+failedProbes+")");
                    scheduleHealth(Math.min(60000,2000L << Math.min(failedProbes-1,5)));return;
                }
                failedProbes=0;lastProbe=result;
                // Native sockets are created in this dedicated process. Bind before starting them.
                if(!target.equals(bound)){
                    if(!cm.bindProcessToNetwork(target)){state="relay_wait";publish("Failed to bind VPN upstream; retrying");scheduleHealth(5000);return;}
                    bound=target;
                    if(tun!=null)setUnderlyingNetworks(new Network[]{target});
                }
                if(!started)establishTunnel(target);
                else {state="tunnel_established";publish("Relay authenticated; VPN interface established. Internet not verified.");}
                scheduleHealth(60000);
            });
        });
    }
    private void establishTunnel(Network target){
        if(stopping||started)return;
        try{
            // Exclusion prevents recursive routing for the tunnel process. IPv6 is routed too,
            // so unsupported traffic is not silently sent via the default network.
            Builder builder=new Builder().setSession("PUCK Wireless Bridge").setMtu(1400)
                .addAddress("198.18.0.1",30).addRoute("0.0.0.0",0).addDnsServer("1.1.1.1")
                .addAddress("fc00::1",64).addRoute("::",0)
                .addDisallowedApplication(getPackageName()).setUnderlyingNetworks(new Network[]{target})
                .setBlocking(false);
            tun=builder.establish();
            if(tun==null){finish("VPN permission denied or revoked");return;}
            int fd=tun.getFd();
            String config="tunnel:\n  mtu: 1400\n  ipv4: 198.18.0.1\n  ipv6: 'fc00::1'\n  icmp: 'off'\n"
                +"socks5:\n  port: 1080\n  address: '"+activeProfile.host+"'\n  udp: 'udp'\n  username: 'puck'\n  password: '"+activeProfile.token+"'\n"
                +"misc:\n  max-session-count: 64\n  connect-timeout: 10000\n  tcp-read-write-timeout: 180000\n  udp-read-write-timeout: 60000\n  log-level: error\n";
            started=true;state="tunnel_established";publish("VPN interface established; starting engine. Internet not verified.");
            Thread engine=new Thread(()->{
                int code=-999;
                try{code=NativeTunnel.run(config,fd);}catch(Throwable ignored){}
                int rc=code;
                main.post(()->{if(!stopping)finish("Native VPN engine exited: "+rc);});
            },"PuckNativeVpn");
            engine.start();main.postDelayed(statsTask,2000);
        }catch(Exception e){finish("VPN establish: "+e.getClass().getSimpleName());}
    }
    private void publish(String s){
        status=s;
        String detail=s;
        if(started)try{
            long[] v=NativeTunnel.stats();
            if(v!=null&&v.length==4)detail+="\nVPN TX "+v[1]+" B | RX "+v[3]+" B";
        }catch(Throwable ignored){}
        sendBroadcast(new Intent(ACTION_STATUS).setPackage(getPackageName()).putExtra("status",detail).putExtra("state",state),statusPermission(this));
    }
    /** Release routing before stopSelf: system binding can defer onDestroy. Main-thread only. */
    private void releaseRouting(){
        main.removeCallbacksAndMessages(null);
        generation++;
        if(cm!=null&&callback!=null)try{cm.unregisterNetworkCallback(callback);}catch(RuntimeException ignored){}
        callback=null;
        worker.shutdownNow();
        ParcelFileDescriptor old=tun;tun=null;
        if(old!=null)try{old.close();}catch(IOException ignored){}
        started=false;
        // Do not unbind while native threads may still be unwinding. Their
        // sockets remain on the approved upstream until this process exits.
        bound=null;wifi=null;
        if(foreground){stopForeground(STOP_FOREGROUND_REMOVE);foreground=false;}
    }
    private void finish(String s){
        if(stopping)return;
        stopping=true;state="stopped";publish(s);
        releaseRouting();stopSelf();
        // HEV is confined to :n_vpn. Terminate the old generation even if the
        // system temporarily retains a bound service or the native read blocks.
        main.postDelayed(()->android.os.Process.killProcess(android.os.Process.myPid()),750);
    }
    @Override public void onRevoke(){
        // Android may invoke onRevoke on a binder thread; serialize with startup/health.
        main.post(()->finish("VPN revoked by Android"));
    }
    @Override public void onDestroy(){
        stopping=true;releaseRouting();
        super.onDestroy();
        android.os.Process.killProcess(android.os.Process.myPid());
    }
}
