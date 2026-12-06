package io.github.superl3.puckbridge;
import org.junit.Test;
import static org.junit.Assert.*;
import java.net.InetAddress;
import java.util.List;
public class WifiIdentityTest {
    @Test public void exactSsidOnly(){
        assertTrue(WifiIdentity.sameSsid("DIRECT-PB-Puck-0123","DIRECT-PB-Puck-0123"));
        assertTrue(WifiIdentity.sameSsid("DIRECT-PB-Puck-0123","\"DIRECT-PB-Puck-0123\""));
        assertFalse(WifiIdentity.sameSsid("DIRECT-PB-Puck-0123","DIRECT-PB-Puck-0124"));
        assertFalse(WifiIdentity.sameSsid("DIRECT-PB-Puck-0123","<unknown ssid>"));
        assertTrue(WifiIdentity.redacted("<unknown ssid>"));
        assertTrue(WifiIdentity.redacted(null));
    }
    private InetAddress ip(String s)throws Exception{return InetAddress.getByName(s);}
    @Test public void changedGroupOwnerUsesCurrentDhcp()throws Exception{
        assertEquals(ip("192.168.77.1"),WifiIdentity.chooseHost(ip("192.168.77.2"),24,ip("192.168.77.1"),List.of(ip("192.168.77.1")),ip("192.168.49.1")));
    }
    @Test public void rejectConflictAndOffLink()throws Exception{
        assertNull(WifiIdentity.chooseHost(ip("192.168.77.2"),24,ip("192.168.77.1"),List.of(ip("192.168.77.3")),ip("192.168.49.1")));
        assertNull(WifiIdentity.chooseHost(ip("192.168.77.2"),24,ip("8.8.8.8"),List.of(),ip("192.168.77.1")));
        assertNull(WifiIdentity.chooseHost(ip("192.168.77.2"),24,null,List.of(),ip("192.168.49.1")));
    }
    @Test public void savedOnLinkFallbackOnly()throws Exception{
        assertEquals(ip("192.168.77.1"),WifiIdentity.chooseHost(ip("192.168.77.2"),24,null,List.of(),ip("192.168.77.1")));
        for(String bad:List.of("192.168.77.0","192.168.77.255","192.168.77.2"))
            assertFalse(WifiIdentity.onLink(ip("192.168.77.2"),24,ip(bad)));
    }
    @Test public void boundWifiRedactionIsNotPositiveContradiction(){
        assertNull(WifiIdentity.boundCapabilities(null,null,"exact",null));
        assertNull(WifiIdentity.boundCapabilities(true,false,"exact","<unknown ssid>"));
        assertNull(WifiIdentity.boundCapabilities(true,false,"exact","exact"));
        assertEquals(VpnWifiState.Reason.WRONG_WIFI,WifiIdentity.boundCapabilities(true,false,"exact","other"));
        assertEquals(VpnWifiState.Reason.WRONG_WIFI,WifiIdentity.boundCapabilities(false,false,"exact",null));
        assertEquals(VpnWifiState.Reason.WRONG_WIFI,WifiIdentity.boundCapabilities(true,true,"exact",null));
    }
    @Test public void boundPeerNeedsPositiveLinkOrGatewayContradiction()throws Exception{
        InetAddress approved=ip("192.168.49.1");
        assertNull(WifiIdentity.boundPeer(approved,false,false,null,List.of()));
        assertNull(WifiIdentity.boundPeer(approved,true,true,null,List.of()));
        assertNull(WifiIdentity.boundPeer(approved,true,true,approved,List.of(approved)));
        assertEquals(VpnWifiState.Reason.PEER_CHANGED,WifiIdentity.boundPeer(approved,true,false,null,List.of()));
        assertEquals(VpnWifiState.Reason.PEER_CHANGED,WifiIdentity.boundPeer(approved,true,true,ip("192.168.49.2"),List.of()));
        assertEquals(VpnWifiState.Reason.PEER_CHANGED,WifiIdentity.boundPeer(approved,true,true,approved,List.of(ip("192.168.49.3"))));
    }
}
