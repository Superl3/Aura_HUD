package io.github.superl3.puckbridge;

import android.content.Context;
import android.net.*;
import android.net.wifi.*;
import java.net.InetAddress;
import java.net.Inet4Address;
import java.util.*;

/** Exact SSID match, never authenticate to an unrelated network with a coincidentally similar IP. */
final class WifiIdentity {
    static boolean sameSsid(String expected,String actual){
        return actual!=null && (expected.equals(actual)||("\""+expected+"\"").equals(actual));
    }
    static boolean redacted(String ssid){return ssid==null||ssid.isEmpty()||"<unknown ssid>".equalsIgnoreCase(ssid);}
    @SuppressWarnings("deprecation")
    static boolean matches(Context ctx,Network network,NetworkCapabilities caps,String ssid){
        if(caps==null||!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)||caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN))return false;
        if(caps.getTransportInfo() instanceof WifiInfo){
            String reported=((WifiInfo)caps.getTransportInfo()).getSSID();
            if(!redacted(reported))return sameSsid(ssid,reported);
        }
        // Old or OEM-redacted callback: only use the primary WifiInfo if its IPv4 address
        // also belongs to the candidate Network. Do not guess based solely on subnet/gateway.
        try{
            WifiManager manager=ctx.getApplicationContext().getSystemService(WifiManager.class);
            WifiInfo info=manager==null?null:manager.getConnectionInfo();
            if(info==null||!sameSsid(ssid,info.getSSID())||info.getIpAddress()==0)return false;
            int ip=info.getIpAddress();
            ConnectivityManager cm=ctx.getSystemService(ConnectivityManager.class);
            LinkProperties lp=cm.getLinkProperties(network);
            if(lp==null)return false;
            for(LinkAddress a:lp.getLinkAddresses()){
                byte[] raw=a.getAddress().getAddress();
                if(raw.length==4 && (raw[0]&255)==(ip&255) && (raw[1]&255)==((ip>>>8)&255)
                    && (raw[2]&255)==((ip>>>16)&255) && (raw[3]&255)==((ip>>>24)&255))return true;
            }
        }catch(RuntimeException ignored){}
        return false;
    }
    /** Pure IPv4 policy: reject off-link, self, network/broadcast addresses. */
    static boolean onLink(InetAddress local,int prefix,InetAddress peer){
        if(!(local instanceof Inet4Address)||!(peer instanceof Inet4Address)||prefix<1||prefix>32||
                local.equals(peer)||!PairingProfile.privateIpv4(peer.getHostAddress()))return false;
        byte[] l=local.getAddress(),p=peer.getAddress();
        long a=0,b=0;for(int i=0;i<4;i++){a=(a<<8)|(l[i]&255);b=(b<<8)|(p[i]&255);}
        long mask=(0xffffffffL<<(32-prefix))&0xffffffffL;
        if((a&mask)!=(b&mask))return false;
        long host=b&(~mask&0xffffffffL);
        return prefix>=31 || (host!=0 && host!=(~mask&0xffffffffL));
    }
    static Inet4Address chooseHost(InetAddress local,int prefix,InetAddress dhcp,List<InetAddress> gateways,InetAddress saved){
        Set<Inet4Address> observed=new LinkedHashSet<>();
        if(dhcp instanceof Inet4Address){if(!onLink(local,prefix,dhcp))return null;observed.add((Inet4Address)dhcp);}
        for(InetAddress g:gateways)if(g instanceof Inet4Address&&!g.isAnyLocalAddress()){
            if(!onLink(local,prefix,g))return null;observed.add((Inet4Address)g);
        }
        if(observed.size()>1)return null;
        if(observed.size()==1)return observed.iterator().next();
        return onLink(local,prefix,saved)?(Inet4Address)saved:null;
    }
    static Inet4Address currentHost(Context ctx,Network network,PairingProfile profile){
        try{
            ConnectivityManager cm=ctx.getSystemService(ConnectivityManager.class);
            if(cm==null||!matches(ctx,network,cm.getNetworkCapabilities(network),profile.ssid))return null;
            return hostFromLinks(cm.getLinkProperties(network),profile);
        }catch(Exception e){return null;}
    }
    static Inet4Address hostFromLinks(LinkProperties lp,PairingProfile profile){
        try{
            if(lp==null||profile==null)return null;
            InetAddress dhcp=android.os.Build.VERSION.SDK_INT>=30?lp.getDhcpServerAddress():null;
            List<InetAddress> gateways=new ArrayList<>();
            for(RouteInfo route:lp.getRoutes())if(route.isDefaultRoute()&&route.hasGateway())gateways.add(route.getGateway());
            InetAddress saved=InetAddress.getByName(profile.host);Set<Inet4Address> found=new LinkedHashSet<>();
            for(LinkAddress a:lp.getLinkAddresses()){
                Inet4Address host=chooseHost(a.getAddress(),a.getPrefixLength(),dhcp,gateways,saved);
                if(host!=null)found.add(host);
            }
            return found.size()==1?found.iterator().next():null;
        }catch(Exception e){return null;}
    }
    /** Positive contradictions on an already approved Network only. Null/hidden
     * metadata is not authority to start a VPN or to migrate to another Network.
     * Actual onLost, authenticated relay health and revoke remain independent gates. */
    static VpnWifiState.Reason boundCapabilities(Boolean wifi,Boolean vpn,String expected,String actual){
        if(Boolean.FALSE.equals(wifi)||Boolean.TRUE.equals(vpn))return VpnWifiState.Reason.WRONG_WIFI;
        if(!redacted(actual)&&!sameSsid(expected,actual))return VpnWifiState.Reason.WRONG_WIFI;
        return null;
    }
    static VpnWifiState.Reason boundPeer(InetAddress approved,boolean hasIpv4,boolean approvedOnLink,
                                        InetAddress dhcp,List<InetAddress> gateways){
        if(hasIpv4&&!approvedOnLink)return VpnWifiState.Reason.PEER_CHANGED;
        if(dhcp instanceof Inet4Address&&!dhcp.isAnyLocalAddress()&&!approved.equals(dhcp))return VpnWifiState.Reason.PEER_CHANGED;
        for(InetAddress gateway:gateways)
            if(gateway instanceof Inet4Address&&!gateway.isAnyLocalAddress()&&!approved.equals(gateway))
                return VpnWifiState.Reason.PEER_CHANGED;
        return null;
    }
    static VpnWifiState.Reason boundFailure(PairingProfile profile,String host,NetworkCapabilities caps,LinkProperties lp){
        if(caps!=null){
            String actual=caps.getTransportInfo() instanceof WifiInfo?((WifiInfo)caps.getTransportInfo()).getSSID():null;
            VpnWifiState.Reason contradiction=boundCapabilities(caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI),
                caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN),profile.ssid,actual);
            if(contradiction!=null)return contradiction;
        }
        if(lp==null)return null;
        try{
            InetAddress approved=InetAddress.getByName(host);
            boolean hasIpv4=false,approvedOnLink=false;
            for(LinkAddress a:lp.getLinkAddresses())if(a.getAddress() instanceof Inet4Address){
                hasIpv4=true;approvedOnLink|=onLink(a.getAddress(),a.getPrefixLength(),approved);
            }
            InetAddress dhcp=android.os.Build.VERSION.SDK_INT>=30?lp.getDhcpServerAddress():null;
            List<InetAddress> gateways=new ArrayList<>();
            for(RouteInfo route:lp.getRoutes())if(route.isDefaultRoute()&&route.hasGateway())gateways.add(route.getGateway());
            return boundPeer(approved,hasIpv4,approvedOnLink,dhcp,gateways);
        }catch(Exception unavailable){return null;}
    }
    /** Diagnostics do not authorize anything. Reuse the exact existing identity/host checks. */
    static VpnWifiState.Reason vpnState(Context ctx,PairingProfile profile,String approvedHost){
        if(profile==null)return VpnWifiState.Reason.NO_PROFILE;
        boolean location=true,hasWifi=false,hidden=false,exact=false,host=false,match=false;
        int matches=0;
        try{
            android.location.LocationManager lm=ctx.getSystemService(android.location.LocationManager.class);
            if(lm!=null)location=lm.isLocationEnabled();
            ConnectivityManager cm=ctx.getSystemService(ConnectivityManager.class);
            if(cm==null)return VpnWifiState.Reason.NO_WIFI;
            for(Network n:cm.getAllNetworks()){
                NetworkCapabilities caps=cm.getNetworkCapabilities(n);
                if(caps==null||!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)||caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN))continue;
                hasWifi=true;
                String reported=caps.getTransportInfo() instanceof WifiInfo?((WifiInfo)caps.getTransportInfo()).getSSID():null;
                if(redacted(reported))hidden=true;
                if(!matches(ctx,n,caps,profile.ssid))continue;
                exact=true;
                Inet4Address h=hostFromLinks(cm.getLinkProperties(n),profile);
                if(h!=null){host=true;if(approvedHost==null||approvedHost.equals(h.getHostAddress())){match=true;matches++;}}
            }
        }catch(SecurityException e){return VpnWifiState.Reason.SSID_HIDDEN;}
        catch(RuntimeException e){return VpnWifiState.Reason.OBSERVATION_UNAVAILABLE;}
        if(matches>1)return VpnWifiState.Reason.AMBIGUOUS;
        return VpnWifiState.classify(hasWifi,location,hidden,exact,host,match);
    }
    static boolean joined(Context ctx,String ssid){
        ConnectivityManager cm=ctx.getSystemService(ConnectivityManager.class);
        if(cm==null)return false;
        for(Network n:cm.getAllNetworks())if(matches(ctx,n,cm.getNetworkCapabilities(n),ssid))return true;
        return false;
    }
}
