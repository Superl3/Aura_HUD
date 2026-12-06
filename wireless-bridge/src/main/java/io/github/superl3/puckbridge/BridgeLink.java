package io.github.superl3.puckbridge;

import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.LinkProperties;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.util.ArrayList;
import java.util.List;

/** Narrow role-specific interface; no logging or IPC of stored credentials. */
public final class BridgeLink {
    private BridgeLink() {}
    private static PairingProfile cached;
    private static boolean loaded;
    private static final PrivateWifiRequest privateWifi=new PrivateWifiRequest();
    public static synchronized void requestPrivateWifi(Context c,Object owner){
        PairingProfile p=profile(c);
        if(p==null)throw new IllegalStateException("No private profile");
        if(vpnRunning(c))throw new IllegalStateException("Stop VPN first");
        privateWifi.start(c,p,owner);
    }
    public static void releasePrivateWifi(Object owner){privateWifi.release(owner);}
    public static boolean privateWifiRequested(){return privateWifi.active();}
    public static String privateWifiStatus(){return privateWifi.status();}
    public static Network privateWifiNetwork(Context c){return privateWifi.readyNetwork(profile(c));}
    private static volatile String announcement="IDLE";
    private static final java.util.concurrent.atomic.AtomicLong announced=new java.util.concurrent.atomic.AtomicLong();
    public static String puckDiscoveryStatus(){return announcement+" / sent="+announced.get();}
    public static String phoneDiscoveryStatus(){
        Rendezvous r=BridgeService.rendezvous;return r==null?"OFF":r.diagnostics();
    }
    public static boolean phoneRunning(){return BridgeService.running;}
    public static boolean phoneStopping(){return BridgeService.teardownPending;}
    public static void saveRecoveryPeer(Context c,boolean phone,android.bluetooth.BluetoothDevice peer)throws Exception{
        if(peer==null||peer.getBondState()!=android.bluetooth.BluetoothDevice.BOND_BONDED)throw new IllegalArgumentException("Bond required");
        PairingProfile p=phone?PairingProfile.load(c,"phone"):profile(c);
        if(p==null)throw new IllegalStateException("Pair first");
        PairingProfile.saveRecoveryPeer(c,phone?"phone":"puck",p,peer.getAddress());
        if(phone&&phoneRunning()&&!phoneStopping())c.startService(new Intent(c,BridgeService.class).setAction("RECOVERY_REFRESH"));
        if(!phone)privateWifi.cancelBeaconRecovery();
    }
    public static void clearRecoveryPeer(Context c,boolean phone){
        PairingProfile.clearRecoveryPeer(c,phone?"phone":"puck");
        if(phone&&phoneRunning()&&!phoneStopping())c.startService(new Intent(c,BridgeService.class).setAction("RECOVERY_REFRESH"));
        if(!phone)privateWifi.cancelBeaconRecovery();
    }
    public static boolean recoveryPeerConfigured(Context c,boolean phone){
        try{
            PairingProfile p=phone?PairingProfile.load(c,"phone"):profile(c);
            return PairingProfile.recoveryPeer(c,phone?"phone":"puck",p)!=null;
        }catch(Exception e){return false;}
    }
    public static boolean phoneLocalReady(){return BridgeService.running && BridgeService.wifiReady && !BridgeService.pairingCode.isEmpty();}
    public static boolean phoneInternetRequested(){return BridgeService.internetRequested;}
    public static boolean phoneRelayReady(){return BridgeService.internetRequested && BridgeService.relay!=null;}
    public static String phoneRelayStats(){
        SocksRelay r=BridgeService.relay;
        return r==null?"Relay counters: off":"Relay TCP="+r.tcp.get()+" UDP="+r.udp.get()+" bytes="+r.bytes.get()
            +" reject="+r.rejected.get()+" error="+r.errors.get()+"\n"+r.diagnostics();
    }
    public static String phoneStatus(){
        return BridgeService.status + "\nWi-Fi: " + (phoneLocalReady()?"Group/address ready":"Not ready")
            + " / "+BridgeService.groupResult+(BridgeService.groupFrequency>0?" / "+BridgeService.groupFrequency+" MHz / clients="+BridgeService.groupClients:"")
            + "\nUplink: " + BridgeService.uplinkMode + " / " + (BridgeService.cellularReady?"Verified":BridgeService.internetRequested?BridgeService.cellularStage:"Off")
            + "\nBT recovery: "+BridgeService.recoveryStatus()+"\nUplink result: "+BridgeService.uplinkNotice+"\nInternet relay: " + (phoneRelayReady()?"Listening; Puck internet unverified":"Not listening")+"\n"+phoneRelayStats();
    }
    public static String phoneProfile(){return phoneLocalReady()?BridgeService.pairingCode:null;}
    public static void startPhone(Context c,boolean compatibility){
        if(phoneRunning()||phoneStopping())throw new IllegalStateException("Group busy");
        c.startForegroundService(new Intent(c,BridgeService.class).setAction("LOCAL_START").putExtra("compatibility",compatibility));
    }
    public static void stopPhone(Context c){if(phoneRunning()&&!phoneStopping())c.startService(new Intent(c,BridgeService.class).setAction("STOP"));}
    public static void setInternet(Context c,boolean enabled){
        if(!phoneRunning())throw new IllegalStateException("Local group not started");
        c.startService(new Intent(c,BridgeService.class).setAction(enabled?"INTERNET_ON":"INTERNET_OFF"));
    }
    public static void shareCurrentInternet(Context c){
        if(!phoneRunning())throw new IllegalStateException("Local group not started");
        c.startService(new Intent(c,BridgeService.class).setAction("INTERNET_CURRENT_ON"));
    }
    public static final class EndpointHint {
        public final Inet4Address address,source; public final int port;
        EndpointHint(Rendezvous.Hint h){address=h.address;source=h.source;port=h.port;}
    }
    public static EndpointHint hint(String name){
        Rendezvous r=BridgeService.rendezvous;
        Rendezvous.Hint h=r==null?null:r.hint(name);
        return h==null?null:new EndpointHint(h);
    }
    public static void announce(Context c,Network n,Inet4Address local,String name,int port){
        PairingProfile p=profile(c);
        if(p==null){announcement="NO_PROFILE";return;}
        if(!matchesWifi(c,n)){announcement="NOT_PRIVATE_NETWORK";return;}
        try{
            Inet4Address host=privateWifi.host(n,p);
            if(host==null)host=WifiIdentity.currentHost(c,n,p);
            if(host==null){announcement="NO_UNAMBIGUOUS_HOST";return;}
            if(Rendezvous.announce(n,local,host.getHostAddress(),name,port)){
                announced.incrementAndGet();announcement="SENT";
            }else announcement="ON_LINK_CHECK_FAILED";
        }catch(java.io.IOException e){announcement="SEND_IO_FAILED";}
        catch(RuntimeException e){announcement="SEND_POLICY_FAILED";}
    }
    public static boolean hasProfile(Context c){return profile(c)!=null;}
    public static synchronized void saveProfile(Context c,String code)throws Exception {
        PairingProfile next=PairingProfile.parse(code);
        if(!next.modern())throw new IllegalArgumentException("Old profile");
        if(vpnRunning(c))throw new IllegalStateException("Stop VPN first");
        PairingProfile.save(c,"puck",next);privateWifi.reset();cached=next;loaded=true;
    }
    public static void resetPhoneProfile(Context c){
        if(phoneRunning())throw new IllegalStateException("Stop local group first");
        PairingProfile.forget(c,"phone");
    }
    public static synchronized void forgetProfile(Context c){
        if(vpnRunning(c))throw new IllegalStateException("Stop VPN first");
        PairingProfile.forget(c,"puck");privateWifi.reset();cached=null;loaded=true;
    }
    private static synchronized PairingProfile profile(Context c){
        if(loaded)return cached;
        try { PairingProfile p=PairingProfile.load(c,"puck"); cached=p!=null&&p.modern()?p:null;loaded=true;return cached; }
        catch(Exception e){return null;}
    }
    public static boolean matchesWifi(Context c,Network n){
        PairingProfile p=profile(c);
        ConnectivityManager cm=c.getSystemService(ConnectivityManager.class);
        return p!=null && (n.equals(privateWifi.readyNetwork(p)) || (cm!=null && WifiIdentity.matches(c,n,cm.getNetworkCapabilities(n),p.ssid)));
    }
    public static boolean joined(Context c){
        PairingProfile p=profile(c);
        return p!=null && (privateWifi.readyNetwork(p)!=null || (!privateWifi.active()&&WifiIdentity.joined(c,p.ssid)));
    }
    /** Called only after an explicit local user action, in a FLAG_SECURE dialog. */
    public static String manualWifi(Context c){
        PairingProfile p=profile(c);
        return p==null?null:"SSID: "+p.ssid+"\nWPA2: "+p.pass;
    }
    public static String ssid(Context c){PairingProfile p=profile(c);return p==null?null:p.ssid;}
    public static android.net.wifi.WifiNetworkSuggestion suggestion(Context c){
        PairingProfile p=profile(c);
        if(p==null)throw new IllegalStateException("No profile");
        return new android.net.wifi.WifiNetworkSuggestion.Builder().setSsid(p.ssid).setWpa2Passphrase(p.pass).build();
    }
    @SuppressWarnings("deprecation")
    public static boolean vpnRunning(Context c){
        ActivityManager am=c.getSystemService(ActivityManager.class);
        if(am==null)return false;
        for(ActivityManager.RunningServiceInfo i:am.getRunningServices(Integer.MAX_VALUE))
            if(PuckVpnService.class.getName().equals(i.service.getClassName()))return true;
        return false;
    }
    public static boolean nativeAvailable(){return NativeTunnel.available();}
    public static String vpnAvailability(Context c,InetAddress peer){
        if(privateWifi.active())return VpnWifiState.Reason.APP_ONLY.message;
        VpnWifiState.Reason reason=WifiIdentity.vpnState(c,profile(c),peer==null?null:peer.getHostAddress());
        return peer==null&&reason==VpnWifiState.Reason.READY?VpnWifiState.Reason.NO_AUTH.message:reason.message;
    }
    public static boolean approvedPeer(Context c,InetAddress peer){
        return !privateWifi.active()&&peer!=null&&
            WifiIdentity.vpnState(c,profile(c),peer.getHostAddress())==VpnWifiState.Reason.READY;
    }
    public static void startVpn(Context c,InetAddress peer){
        if(!approvedPeer(c,peer))throw new IllegalStateException("Private authenticated peer unavailable");
        c.startForegroundService(new Intent(c,PuckVpnService.class).setAction("START")
            .putExtra("approvedHost",peer.getHostAddress()).putExtra("approvedAt",android.os.SystemClock.elapsedRealtime()));
    }
    public static void stopVpn(Context c){
        // The framework may hold a bound VpnService even after stopService().
        if(vpnRunning(c))c.startService(new Intent(c,PuckVpnService.class).setAction("STOP"));
    }
    public static void queryVpn(Context c){if(vpnRunning(c))c.startService(new Intent(c,PuckVpnService.class).setAction(PuckVpnService.ACTION_QUERY));}
    public static String vpnAction(){return PuckVpnService.ACTION_STATUS;}
    public static String vpnPermission(Context c){return PuckVpnService.statusPermission(c);}
}
