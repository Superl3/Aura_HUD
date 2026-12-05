package io.github.superl3.puckbridge;
import org.junit.Test;
import static org.junit.Assert.*;

public class LocalWifiRecoveryTest {
    @Test public void rejectsPreLossAndUnrelatedScanResults(){
        LocalWifiRecovery w=new LocalWifiRecovery(1000);
        assertFalse(w.freshMatch(2000,"exact","exact",999_000));
        assertFalse(w.freshMatch(2000,"exact","exact",1_000_000));
        assertFalse(w.freshMatch(2000,"exact","other",1_500_000));
        assertFalse(w.freshMatch(2000,"exact","exact",2_001_000));
        assertFalse(w.freshMatch(2000,"exact","exact",0));
        assertTrue(w.freshMatch(2000,"exact","exact",1_500_000));
    }
    @Test public void scanBudgetDoesNotRepeatOrOutliveWindow(){
        LocalWifiRecovery w=new LocalWifiRecovery(1000);
        assertFalse(w.takeScan(999));
        assertTrue(w.takeScan(1000));
        assertFalse(w.takeScan(30_999));
        assertTrue(w.takeScan(31_000));
        assertTrue(w.takeScan(61_000));
        assertFalse(w.takeScan(90_000));
        assertTrue(w.expired(91_000));
        assertFalse(w.freshMatch(91_000,"exact","exact",90_000_000));
    }
    @Test public void freshResultAfterDelayedGroupReturnMayTriggerRequest(){
        LocalWifiRecovery w=new LocalWifiRecovery(1000);
        assertFalse(w.freshMatch(20_000,"exact","exact",900_000));
        assertTrue(w.freshMatch(45_000,"exact","exact",44_000_000));
    }
    @Test public void platformRequestDoesNotDependOnPublicScanCache(){
        LocalWifiRecovery w=new LocalWifiRecovery(1000);
        assertFalse(w.shouldRequest(20_999,false));
        assertTrue(w.shouldRequest(21_000,false));
        assertTrue(w.shouldRequest(3000,true));
        assertFalse(w.shouldRequest(91_000,true));
    }
}
