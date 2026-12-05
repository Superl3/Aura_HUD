package io.github.superl3.puckbridge;
import org.junit.Test;
import static org.junit.Assert.*;
import static io.github.superl3.puckbridge.VpnWifiState.Reason.*;

public class VpnWifiStateTest {
    @Test public void identityFailuresAreNotGenericStartupTimeout(){
        assertEquals(NO_WIFI,VpnWifiState.classify(false,false,true,false,false,false));
        assertEquals(LOCATION_OFF,VpnWifiState.classify(true,false,true,false,false,false));
        assertEquals(SSID_HIDDEN,VpnWifiState.classify(true,true,true,false,false,false));
        assertEquals(WRONG_WIFI,VpnWifiState.classify(true,true,false,false,false,false));
        assertEquals(HOST_UNAVAILABLE,VpnWifiState.classify(true,true,false,true,false,false));
        assertEquals(PEER_CHANGED,VpnWifiState.classify(true,true,false,true,true,false));
        assertEquals(READY,VpnWifiState.classify(true,false,true,true,true,true));
    }
}
