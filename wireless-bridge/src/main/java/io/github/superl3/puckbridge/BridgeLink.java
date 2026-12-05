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
    public static boolean phoneRunning(){return BridgeService.running;}
    public static boolean phoneLocalReady(){return BridgeService.running && BridgeService.wifiReady && !BridgeService.pairingCode.isEmpty();}
    public static boolean phoneInternetRequested(){return BridgeService.internetRequested;}
    public static boolean phoneRelayReady(){return BridgeService.internetRequested && BridgeService.relay!=null;}
    public static String phoneStatus(){
        return BridgeService.status + "\nWi-Fi: " + (phoneLocalReady()?"Group/address ready":"Not ready")
            + "\nCellular: " + (BridgeService.cellularReady?"Validated":BridgeService.internetRequested?"Waiting":"Off")
            + "\nInternet relay: " + (phoneRelayReady()?"Listening; Puck internet unverified":"Not listening");
    }
    public static String phoneProfile(){return phoneLocalReady()?BridgeService.pairingCode:null;}
    public static void startPhone(Context c){c.startForegroundService(new Intent(c,BridgeService.class).setAction("LOCAL_START"));}
    public static void stopPhone(Context c){c.stopService(new Intent(c,BridgeService.class));}
    public static void setInternet(Context c,boolean enabled){
        if(!phoneRunning())throw new IllegalStateException("Local group not started");
        c.startService(new Intent(c,BridgeService.class).setAction(enabled?"INTERNET_ON":"INTERNET_OFF"));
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
        if(p==null||!matchesWifi(c,n))return;
        try{
            Inet4Address host=WifiIdentity.currentHost(c,n,p);
            if(host!=null)Rendezvous.announce(n,local,host.getHostAddress(),name,port);
        }catch(Exception ignored){}
    }
    public static boolean hasProfile(Context c){return profile(c)!=null;}
    public static synchronized void saveProfile(Context c,String code)throws Exception {
        PairingProfile next=PairingProfile.parse(code);
        if(!next.modern())throw new IllegalArgumentException("Old profile");
        if(vpnRunning(c))throw new IllegalStateException("Stop VPN first");
        PairingProfile.save(c,"puck",next);cached=next;loaded=true;
    }
    public static void resetPhoneProfile(Context c){
        if(phoneRunning())throw new IllegalStateException("Stop local group first");
        PairingProfile.forget(c,"phone");
    }
    public static synchronized void forgetProfile(Context c){
        if(vpnRunning(c))throw new IllegalStateException("Stop VPN first");
        PairingProfile.forget(c,"puck");cached=null;loaded=true;
    }
    private static synchronized PairingProfile profile(Context c){
        if(loaded)return cached;
        try { PairingProfile p=PairingProfile.load(c,"puck"); cached=p!=null&&p.modern()?p:null;loaded=true;return cached; }
        catch(Exception e){return null;}
    }
    public static boolean matchesWifi(Context c,Network n){
        PairingProfile p=profile(c);
        ConnectivityManager cm=c.getSystemService(ConnectivityManager.class);
        return p!=null && cm!=null && WifiIdentity.matches(c,n,cm.getNetworkCapabilities(n),p.ssid);
    }
    public static boolean joined(Context c){
        PairingProfile p=profile(c);
        return p!=null && WifiIdentity.joined(c,p.ssid);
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
    public static boolean approvedPeer(Context c,InetAddress peer){
        PairingProfile p=profile(c);
        ConnectivityManager cm=c.getSystemService(ConnectivityManager.class);
        if(p==null||peer==null||cm==null)return false;
        int matches=0;
        for(Network n:cm.getAllNetworks())if(peer.equals(WifiIdentity.currentHost(c,n,p)))matches++;
        return matches==1;
    }
    public static void startVpn(Context c,InetAddress peer){
        if(!approvedPeer(c,peer))throw new IllegalStateException("Private authenticated peer unavailable");
        c.startForegroundService(new Intent(c,PuckVpnService.class).setAction("START")
            .putExtra("approvedHost",peer.getHostAddress()).putExtra("approvedAt",android.os.SystemClock.elapsedRealtime()));
    }
    public static void stopVpn(Context c){c.stopService(new Intent(c,PuckVpnService.class));}
    public static void queryVpn(Context c){if(vpnRunning(c))c.startService(new Intent(c,PuckVpnService.class).setAction(PuckVpnService.ACTION_QUERY));}
    public static String vpnAction(){return PuckVpnService.ACTION_STATUS;}
    public static String vpnPermission(Context c){return PuckVpnService.statusPermission(c);}
}
