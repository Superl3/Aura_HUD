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
    @Test public void unavailableBeaconUsesBoundedExactWifiFallbackWithReason(){
        for(RecoveryBeacon.Result reason:new RecoveryBeacon.Result[]{
            RecoveryBeacon.Result.BLUETOOTH_OFF,RecoveryBeacon.Result.BOND_MISSING,
            RecoveryBeacon.Result.PERMISSION_DENIED,RecoveryBeacon.Result.UNAVAILABLE}){
            LocalWifiRecovery.Plan plan=new LocalWifiRecovery.Plan(1000,true);
            assertEquals(LocalWifiRecovery.Plan.Decision.FALLBACK,plan.result(9000,reason,true));
            assertFalse(plan.beacon());assertTrue(plan.cause().contains(reason.name()));
            assertFalse(plan.window().shouldRequest(28_999,false));
            assertTrue(plan.window().shouldRequest(29_000,false));
            assertFalse(plan.window().freshMatch(10_000,"exact","other",9_500_000));
            assertTrue(plan.window().freshMatch(10_000,"exact","exact",9_500_000));
            assertEquals(LocalWifiRecovery.Plan.Decision.WAIT,plan.result(12_000,RecoveryBeacon.Result.READY,true));
            assertTrue(plan.window().expired(99_000));
        }
    }
    @Test public void proofRejectionAndAuthenticatedWaitingNeverFallBack(){
        LocalWifiRecovery.Plan plan=new LocalWifiRecovery.Plan(1000,true);
        assertEquals(LocalWifiRecovery.Plan.Decision.WAIT,plan.result(5000,RecoveryBeacon.Result.WAITING,true));
        assertEquals(LocalWifiRecovery.Plan.Decision.WAIT,plan.result(6000,RecoveryBeacon.Result.READY,false));
        assertEquals(LocalWifiRecovery.Plan.Decision.REJECT,plan.result(7000,RecoveryBeacon.Result.REJECTED,true));
        assertTrue(plan.beacon());assertTrue(plan.cause().isEmpty());
        assertEquals(LocalWifiRecovery.Plan.Decision.EXPIRED,plan.result(181000,RecoveryBeacon.Result.READY,true));
    }
    @Test public void lateAvailabilityFailureCannotExtendOriginalLongWindow(){
        LocalWifiRecovery.Plan plan=new LocalWifiRecovery.Plan(1000,true);
        assertEquals(LocalWifiRecovery.Plan.Decision.FALLBACK,plan.result(170000,RecoveryBeacon.Result.UNAVAILABLE,true));
        assertFalse(plan.window().expired(180999));assertTrue(plan.window().expired(181000));
        assertFalse(plan.window().shouldRequest(181000,true));
    }
}
