package io.github.superl3.puckbridge;
import org.junit.Test;
import static org.junit.Assert.*;

public class GroupShutdownTest {
    @Test public void staleRemovalCallbackCannotAffectNewGeneration(){
        GroupShutdown s=new GroupShutdown();s.begin(100);
        int query=s.next(),remove=s.next();
        assertFalse(s.current(query));assertTrue(s.current(remove));
        s.finish();assertFalse(s.current(remove));
        s.begin(200);assertFalse(s.current(remove));assertTrue(s.active());
    }
    @Test public void timeoutIsBoundedAndDoesNotClaimVerified(){
        GroupShutdown s=new GroupShutdown();s.begin(1000);
        assertFalse(s.expired(20_999));assertTrue(s.expired(21_000));
        s.finish();assertFalse(s.active());
    }
    @Test public void delayedCreateIsNotVerifiedAbsentUntilExactGroupRemoved(){
        GroupShutdown s=new GroupShutdown();s.begin(1000,true);
        assertEquals(GroupShutdown.Decision.WAIT,s.observe(2000,false));
        assertEquals(GroupShutdown.Decision.WAIT,s.observe(14000,false));
        assertEquals(GroupShutdown.Decision.REMOVE,s.observe(16000,true));
        int remove=s.beginRemoval();
        assertEquals(GroupShutdown.Decision.WAIT,s.observe(16500,true));
        assertEquals(GroupShutdown.Decision.WAIT,s.observe(17000,false));
        s.next(); // verification query must not invalidate removal callback
        assertTrue(s.removalResult(remove,true));
        assertEquals(GroupShutdown.Decision.VERIFIED,s.observe(17500,false));
    }
    @Test public void unresolvedTimeoutIsNeverVerifiedAndForeignGroupNotRemoved(){
        GroupShutdown s=new GroupShutdown();s.begin(1000,true);
        assertEquals(GroupShutdown.Decision.WAIT,s.observe(15000,false));
        assertEquals(GroupShutdown.Decision.UNCONFIRMED,s.observe(21000,false));
        s.finish();s.begin(22000,false);
        assertEquals(GroupShutdown.Decision.VERIFIED,s.observe(23000,false));
    }
    @Test public void explicitCreateFailureCanResolvePendingStop(){
        GroupShutdown s=new GroupShutdown();s.begin(1000,true);
        s.creationFailed();
        assertEquals(GroupShutdown.Decision.VERIFIED,s.observe(2000,false));
    }
    @Test public void unresolvedRemovalIsNotRepeatedAndOldCallbackCannotTouchReplacement(){
        GroupShutdown s=new GroupShutdown();s.begin(1000,false);
        assertEquals(GroupShutdown.Decision.REMOVE,s.observe(1100,true));
        int remove=s.beginRemoval();
        assertEquals(GroupShutdown.Decision.WAIT,s.observe(15000,true));
        assertEquals(GroupShutdown.Decision.UNCONFIRMED,s.observe(21000,false));
        s.finish();s.begin(22000,false);
        assertFalse(s.removalResult(remove,true));
        assertEquals(GroupShutdown.Decision.VERIFIED,s.observe(23000,false));
    }
}
