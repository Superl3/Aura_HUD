package io.github.superl3.puckbridge;

import android.app.ActivityManager;
import android.content.Context;
import android.net.*;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.net.wifi.ScanResult;
import android.net.wifi.WifiNetworkSpecifier;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import java.net.Inet4Address;

/**
 * One optional Puck app-scoped Wi-Fi request. The exact WPA2 specifier is approved by Android.
 * Never changes saved system networks, global proxy, or process default routing.
 * Owned by the existing companion transport, not the settings Activity or VPN.
 */
final class PrivateWifiRequest {
    private final LocalWifiLease<Network> lease=new LocalWifiLease<>();
    private Context app;
    private final Handler main=new Handler(Looper.getMainLooper());
    private ConnectivityManager cm;
    private Runnable retry;
    private RecoveryBeacon.Probe beaconProbe;
    private boolean beaconRecovery,longRecoveryAttempt;
    private String recoveryNote="";
    private long nextBeaconAt;
    private ConnectivityManager.NetworkCallback callback;
    private String ssid;
    private PairingProfile profile;
    private NetworkCapabilities caps;
    private LinkProperties links;
    private String status="IDLE";
    private boolean ready;
    synchronized void start(Context context,PairingProfile p,Object owner){
        if(Build.VERSION.SDK_INT<29)throw new IllegalStateException("Local Wi-Fi request unsupported");
        if(lease.ownedBy(owner)&&profile!=null&&p.ssid.equals(ssid)&&p.pass.equals(profile.pass)
                &&(callback!=null||retry!=null))return;
        stopLocked("IDLE");
        app=context.getApplicationContext();
        cm=app.getSystemService(ConnectivityManager.class);
        if(cm==null)throw new IllegalStateException("Connectivity unavailable");
        final long epoch=lease.begin(owner);
        ssid=p.ssid;profile=p;
        requestLocked(epoch);
    }
    private void requestLocked(long epoch){requestLocked(epoch,false);}
    private void requestLocked(long epoch,boolean recovery){
        if(!lease.current(epoch)||cm==null||profile==null)return;
        PairingProfile p=profile;
        status=recovery?"RECOVERING_REQUEST":"REQUESTING";
        try{
            NetworkRequest request=new NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                .setNetworkSpecifier(new WifiNetworkSpecifier.Builder().setSsid(p.ssid).setWpa2Passphrase(p.pass).build())
                .build();
            // Capability callbacks can contain WifiInfo when location disclosure is allowed.
            class Listener extends ConnectivityManager.NetworkCallback {
                Listener(){super();}
                @android.annotation.TargetApi(31) Listener(int flags){super(flags);}
                @Override public void onAvailable(Network n){synchronized(PrivateWifiRequest.this){
                    if(!lease.current(epoch))return;
                    if(!lease.select(epoch,n)){failLocked(epoch,"AMBIGUOUS_NETWORK");return;}
                    update(epoch);
                }}
                @Override public void onCapabilitiesChanged(Network n,NetworkCapabilities c){synchronized(PrivateWifiRequest.this){
                    if(!lease.matches(epoch,n))return;
                    if(!validCapabilities(c,ssid)){failLocked(epoch,"IDENTITY_LOST");return;}
                    caps=c;update(epoch);
                }}
                @Override public void onLinkPropertiesChanged(Network n,LinkProperties lp){synchronized(PrivateWifiRequest.this){
                    if(!lease.matches(epoch,n))return;
                    links=lp;update(epoch);
                }}
                @Override public void onLost(Network n){synchronized(PrivateWifiRequest.this){
                    if(!lease.matches(epoch,n))return;
                    long next=lease.recover(epoch,n);
                    if(next<0){failLocked(epoch,"LOST_BEFORE_READY");return;}
                    clearRequestLocked();
                    scheduleRecoveryLocked(next);
                }}
                @Override public void onUnavailable(){synchronized(PrivateWifiRequest.this){
                    if(lease.current(epoch))failLocked(epoch,"UNAVAILABLE_OR_DENIED");
                }}
            }
            callback=Build.VERSION.SDK_INT>=31?new Listener(ConnectivityManager.NetworkCallback.FLAG_INCLUDE_LOCATION_INFO):new Listener();
            cm.requestNetwork(request,callback,main,recovery?90000:45000);
        }catch(RuntimeException e){failLocked(epoch,"REQUEST_FAILED");throw e;}
    }
    /** Prefer fresh scan evidence, but a missing cached result is not proof
     * that the AP is absent. One exact Android request after a bounded delay
     * allows the framework to do its own scan. No retries after denial. */
    @SuppressWarnings("deprecation")
    private void scheduleRecoveryLocked(long epoch){
        String peer=PairingProfile.recoveryPeer(app,"puck",profile);
        beaconRecovery=peer!=null;longRecoveryAttempt=beaconRecovery;nextBeaconAt=0;recoveryNote="";
        LocalWifiRecovery.Plan plan=new LocalWifiRecovery.Plan(SystemClock.elapsedRealtime(),beaconRecovery);
        status=beaconRecovery?"RECOVERING_WAIT_PHONE":"RECOVERING_WAIT_AP";
        retry=new Runnable(){
            @Override public void run(){synchronized(PrivateWifiRequest.this){
                if(retry!=this||!lease.current(epoch)||app==null||profile==null)return;
                long now=SystemClock.elapsedRealtime();
                LocalWifiRecovery window=plan.window();
                if(window.expired(now)){failLocked(epoch,beaconRecovery?"RECOVERY_PHONE_TIMEOUT":"RECOVERY_AP_TIMEOUT");return;}
                ActivityManager.RunningAppProcessInfo process=new ActivityManager.RunningAppProcessInfo();
                ActivityManager.getMyMemoryState(process);
                if(process.importance>ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND){
                    status="RECOVERING_WAIT_FOREGROUND";
                    main.postDelayed(this,LocalWifiRecovery.POLL_MS);return;
                }
                if(beaconRecovery){
                    status="RECOVERING_WAIT_PHONE";
                    if(beaconProbe==null&&now>=nextBeaconAt){
                        nextBeaconAt=now+8000;
                        beaconProbe=new RecoveryBeacon.Probe(app,profile,peer,result->{
                            synchronized(PrivateWifiRequest.this){
                                if(!lease.current(epoch)||!beaconRecovery||retry==null)return;
                                beaconProbe=null;
                                ActivityManager.RunningAppProcessInfo state=new ActivityManager.RunningAppProcessInfo();
                                ActivityManager.getMyMemoryState(state);
                                LocalWifiRecovery.Plan.Decision decision=plan.result(SystemClock.elapsedRealtime(),result,
                                    state.importance<=ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND);
                                if(decision==LocalWifiRecovery.Plan.Decision.REJECT){
                                    failLocked(epoch,"RECOVERY_PROOF_REJECTED");return;
                                }
                                if(decision==LocalWifiRecovery.Plan.Decision.EXPIRED){
                                    failLocked(epoch,"RECOVERY_PHONE_TIMEOUT");return;
                                }
                                if(decision==LocalWifiRecovery.Plan.Decision.FALLBACK){
                                    beaconRecovery=false;recoveryNote=plan.cause();
                                    status="RECOVERING_WAIT_AP";
                                    return; // existing bounded N11 scan/specifier loop, no immediate extra request
                                }
                                if(decision==LocalWifiRecovery.Plan.Decision.READY){
                                    main.removeCallbacks(retry);retry=null;beaconRecovery=false;
                                    try{requestLocked(epoch,true);}catch(RuntimeException ignored){}
                                }
                            }
                        });
                        beaconProbe.start();
                    }
                    main.postDelayed(this,LocalWifiRecovery.POLL_MS);return;
                }
                status="RECOVERING_WAIT_AP";
                boolean visible=false;
                try{
                    WifiManager manager=app.getSystemService(WifiManager.class);
                    if(manager!=null){
                        for(ScanResult result:manager.getScanResults()){
                            if(window.freshMatch(now,ssid,result.SSID,result.timestamp)){
                                visible=true;break;
                            }
                        }
                        if(!window.shouldRequest(now,visible)&&window.takeScan(now))manager.startScan();
                    }
                }catch(RuntimeException ignored){
                    // Scan permission/cache may be unavailable although the exact
                    // specifier is permitted. Do not change permissions or settings.
                }
                if(window.shouldRequest(now,visible)){
                    retry=null;
                    try{requestLocked(epoch,true);}catch(RuntimeException ignored){}
                    return;
                }
                main.postDelayed(this,LocalWifiRecovery.POLL_MS);
            }}
        };
        main.postDelayed(retry,LocalWifiRecovery.POLL_MS);
    }
    private static boolean validCapabilities(NetworkCapabilities caps,String ssid){
        if(caps==null||!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN))return false;
        // The framework supplied this callback for our exact SSID/WPA2 request. A redacted
        // WifiInfo is not contradictory; an explicitly different SSID is.
        if(caps.getTransportInfo() instanceof WifiInfo){
            String actual=((WifiInfo)caps.getTransportInfo()).getSSID();
            return WifiIdentity.redacted(actual)||WifiIdentity.sameSsid(ssid,actual);
        }
        return true;
    }
    private void update(long epoch){
        ready=lease.network()!=null&&validCapabilities(caps,ssid)&&links!=null&&
            WifiIdentity.hostFromLinks(links,profile)!=null;
        if(ready)lease.markReady(epoch,lease.network());
        status=ready?"READY":"WAITING_FOR_IP";
    }
    synchronized boolean active(){return lease.active();}
    synchronized String status(){return recoveryNote.isEmpty()?status:status+" / "+recoveryNote;}
    synchronized Network readyNetwork(PairingProfile p){
        if(!ready||p==null||profile==null||!p.ssid.equals(ssid)||!p.pass.equals(profile.pass))return null;
        return lease.network();
    }
    synchronized Inet4Address host(Network n,PairingProfile p){
        Network current=readyNetwork(p);
        return current!=null&&current.equals(n)?WifiIdentity.hostFromLinks(links,p):null;
    }
    synchronized void release(Object owner){if(lease.ownedBy(owner))stopLocked("IDLE");}
    synchronized void reset(){stopLocked("IDLE");}
    synchronized void cancelBeaconRecovery(){if(retry!=null&&longRecoveryAttempt)stopLocked("RECOVERY_CANCELLED");}
    /** Invalidate old callbacks before unregister. Keep owner/profile on terminal failure
     * so app-only mode never quietly falls back to an unrelated Wi-Fi network. */
    private void failLocked(long epoch,String reason){
        if(lease.restart(epoch)<0)return;
        clearRequestLocked();
        status=reason;
    }
    private void clearRequestLocked(){
        if(retry!=null){main.removeCallbacks(retry);retry=null;}
        RecoveryBeacon.Probe oldProbe=beaconProbe;beaconProbe=null;beaconRecovery=false;longRecoveryAttempt=false;
        if(oldProbe!=null)oldProbe.close();
        ready=false;caps=null;links=null;
        ConnectivityManager.NetworkCallback old=callback;callback=null;
        if(cm!=null&&old!=null)try{cm.unregisterNetworkCallback(old);}catch(RuntimeException ignored){}
    }
    private void stopLocked(String reason){
        lease.end();
        clearRequestLocked();
        ssid=null;profile=null;cm=null;app=null;status=reason;recoveryNote="";
    }
}
