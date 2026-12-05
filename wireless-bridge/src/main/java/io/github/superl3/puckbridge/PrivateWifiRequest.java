package io.github.superl3.puckbridge;

import android.content.Context;
import android.net.*;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiNetworkSpecifier;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import java.net.Inet4Address;

/**
 * One optional Puck app-scoped Wi-Fi request. The exact WPA2 specifier is approved by Android.
 * Never changes saved system networks, global proxy, or process default routing.
 * Owned by the existing companion transport, not the settings Activity or VPN.
 */
final class PrivateWifiRequest {
    private final LocalWifiLease<Network> lease=new LocalWifiLease<>();
    private ConnectivityManager cm;
    private ConnectivityManager.NetworkCallback callback;
    private String ssid;
    private PairingProfile profile;
    private NetworkCapabilities caps;
    private LinkProperties links;
    private String status="IDLE";
    private boolean ready;
    synchronized void start(Context context,PairingProfile p,Object owner){
        if(Build.VERSION.SDK_INT<29)throw new IllegalStateException("Local Wi-Fi request unsupported");
        if(lease.ownedBy(owner)&&p.ssid.equals(ssid))return;
        stopLocked("IDLE");
        cm=context.getApplicationContext().getSystemService(ConnectivityManager.class);
        if(cm==null)throw new IllegalStateException("Connectivity unavailable");
        final long epoch=lease.begin(owner);
        ssid=p.ssid;profile=p;status="REQUESTING";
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
                    if(!lease.select(epoch,n)){stopLocked("AMBIGUOUS_NETWORK");return;}
                    update();
                }}
                @Override public void onCapabilitiesChanged(Network n,NetworkCapabilities c){synchronized(PrivateWifiRequest.this){
                    if(!lease.matches(epoch,n))return;
                    if(!validCapabilities(c,ssid)){stopLocked("IDENTITY_LOST");return;}
                    caps=c;update();
                }}
                @Override public void onLinkPropertiesChanged(Network n,LinkProperties lp){synchronized(PrivateWifiRequest.this){
                    if(!lease.matches(epoch,n))return;
                    links=lp;update();
                }}
                @Override public void onLost(Network n){synchronized(PrivateWifiRequest.this){
                    if(lease.matches(epoch,n))stopLocked("LOST");
                }}
                @Override public void onUnavailable(){synchronized(PrivateWifiRequest.this){
                    if(lease.current(epoch))stopLocked("UNAVAILABLE_OR_DENIED");
                }}
            }
            callback=Build.VERSION.SDK_INT>=31?new Listener(ConnectivityManager.NetworkCallback.FLAG_INCLUDE_LOCATION_INFO):new Listener();
            cm.requestNetwork(request,callback,new Handler(Looper.getMainLooper()),45000);
        }catch(RuntimeException e){stopLocked("REQUEST_FAILED");throw e;}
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
    private void update(){
        ready=lease.network()!=null&&validCapabilities(caps,ssid)&&links!=null&&
            WifiIdentity.hostFromLinks(links,profile)!=null;
        status=ready?"READY":"WAITING_FOR_IP";
    }
    synchronized boolean active(){return lease.active();}
    synchronized String status(){return status;}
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
    private void stopLocked(String reason){
        lease.end();ready=false;ssid=null;profile=null;caps=null;links=null;
        ConnectivityManager.NetworkCallback old=callback;callback=null;
        ConnectivityManager manager=cm;cm=null;status=reason;
        if(manager!=null&&old!=null)try{manager.unregisterNetworkCallback(old);}catch(RuntimeException ignored){}
    }
}
