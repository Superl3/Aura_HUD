package io.github.superl3.puckbridge;
import org.junit.Test;
import static org.junit.Assert.*;
public class PairingProfileTest {
    @Test public void roundTripAndRotate(){
        PairingProfile a=PairingProfile.fresh();
        PairingProfile b=PairingProfile.parse(a.code());
        assertEquals(a.ssid,b.ssid);assertEquals(a.pass,b.pass);assertEquals(a.token,b.token);
        assertNotEquals(a.token,PairingProfile.fresh().token);
        assertTrue(a.pass.matches("[0-9a-f]{32}"));assertTrue(a.code().startsWith("PB3:"));
        assertFalse(a.legacy());assertTrue(a.modern());
        assertEquals("192.168.43.1",a.withHost("192.168.43.1").host);
    }
    @Test public void legacyMigrationAndVersionCheck(){
        PairingProfile old=new PairingProfile("DIRECT-PB-Puck-0123abcd","0123456789abcdef0123456789abcdef", "0123456789abcdef0123456789abcdef0123456789abcdef","192.168.49.1");
        assertTrue(PairingProfile.parse(old.code()).legacy());assertTrue(old.code().startsWith("PB1:"));
        try{PairingProfile.parse(old.code().replace("PB1:","PB2:"));fail("wrong version");}catch(IllegalArgumentException expected){}
        assertTrue(PairingProfile.fresh().pass.length()==32);
        PairingProfile pb2=new PairingProfile("DIRECT-PB-Puck-0123abcd","0123456789",old.token,old.host);
        assertFalse(PairingProfile.parse(pb2.code()).modern());assertFalse(pb2.legacy());
        assertTrue(PairingProfile.parse(PairingProfile.fresh().code()).modern());
    }
    @Test public void rejectMalformedOrNonLocal(){
        PairingProfile a=PairingProfile.fresh();
        for(String host:new String[]{"8.8.8.8","127.0.0.1","169.254.1.2","192.168.1.999","192.168.1.1'","1:2:3"}) {
            try{a.withHost(host);fail(host);}catch(IllegalArgumentException expected){}
        }
        for(String code:new String[]{"",a.code()+":extra",a.code().replace(a.token,"bad"),a.code().replace(a.ssid,"unknown")}){
            try{PairingProfile.parse(code);fail("bad pairing");}catch(IllegalArgumentException expected){}
        }
    }
}
