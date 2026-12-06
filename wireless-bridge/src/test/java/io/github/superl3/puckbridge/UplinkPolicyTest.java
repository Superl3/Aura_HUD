package io.github.superl3.puckbridge;
import org.junit.Test;
import static org.junit.Assert.*;

public class UplinkPolicyTest {
    @Test public void cellularNeverBypassesPhoneVpnOrFallsBack(){
        assertTrue(UplinkPolicy.eligible(UplinkPolicy.Mode.CELLULAR,true,false,true,true,false,false,false));
        assertFalse(UplinkPolicy.eligible(UplinkPolicy.Mode.CELLULAR,true,false,true,true,false,true,false));
        assertFalse(UplinkPolicy.eligible(UplinkPolicy.Mode.CELLULAR,false,false,true,true,false,false,true));
        assertFalse(UplinkPolicy.eligible(UplinkPolicy.Mode.CELLULAR,true,true,true,true,false,false,true));
    }
    @Test public void currentModeRequiresExactDefaultAndUsableInternet(){
        assertTrue(UplinkPolicy.eligible(UplinkPolicy.Mode.CURRENT,false,true,true,true,false,true,true));
        assertFalse(UplinkPolicy.eligible(UplinkPolicy.Mode.CURRENT,false,true,true,true,false,true,false));
        assertFalse(UplinkPolicy.eligible(UplinkPolicy.Mode.CURRENT,true,false,true,false,false,false,true));
        assertFalse(UplinkPolicy.eligible(UplinkPolicy.Mode.CURRENT,false,false,true,true,true,false,true));
    }
}
