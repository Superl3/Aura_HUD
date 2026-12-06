package io.github.superl3.puckbridge;
import org.junit.Test;
import static org.junit.Assert.*;
import java.util.Base64;
public class ProvisioningTest {
    private static String auth(){return "AH1-"+Base64.getUrlEncoder().withoutPadding().encodeToString(new byte[64]);}
    @Test public void freshAndSavedDirections(){
        String wifi=Provisioning.wifi(PairingProfile.fresh().code());
        assertEquals("WIFI",Provisioning.expect(wifi,false,false).kind);
        assertEquals("AUTH",Provisioning.expect(Provisioning.auth(auth()),true,false).kind);
        assertEquals("SAVED",Provisioning.expect(Provisioning.saved(),true,true).kind);
        assertEquals("Provisioning(redacted)",Provisioning.parse(wifi).toString());
    }
    @Test public void rejectsMismatchedRoleOrVersion(){
        String wifi=Provisioning.wifi(PairingProfile.fresh().code());
        for(String raw:new String[]{wifi,Provisioning.saved(),"N0|AUTH|"+auth(),"N1|AUTH|"+auth()+"=", "N1|AUTH|bad","N1|WIFI|PB2:bad"}){
            try{Provisioning.expect(raw,true,false);fail("wrong enrollment accepted");}catch(IllegalArgumentException expected){}
        }
        try{Provisioning.expect(Provisioning.auth(auth()),true,true);fail("saved pair overwritten");}catch(IllegalArgumentException expected){}
    }
    @Test public void untrustedDiscoveryParser(){
        String name="AuraHUD-0123456789ab";
        assertArrayEquals(new String[]{"N1",name,"65535"},Rendezvous.parse(Rendezvous.encode(name,65535)));
        for(String raw:new String[]{"N0 "+name+" 1","N1 "+name+" 0","N1 "+name+" 65536","N1 "+name+" 004","N1 "+name+" 1 extra","N1 AH1-abc 1"})
            assertNull(Rendezvous.parse(raw));
    }
}
