package io.github.superl3.puckbridge;
import org.junit.Test;
import static org.junit.Assert.*;

public class LocalWifiLeaseTest {
    @Test public void replacedRequestRejectsOldCallbacks(){
        LocalWifiLease<String> l=new LocalWifiLease<>();
        Object a=new Object(),b=new Object();
        long old=l.begin(a);assertTrue(l.select(old,"one"));
        long now=l.begin(b);assertFalse(l.current(old));assertFalse(l.ownedBy(a));
        assertFalse(l.select(old,"old"));assertTrue(l.select(now,"two"));assertTrue(l.matches(now,"two"));
    }
    @Test public void releaseCannotResurrectAndNetworkCannotSwap(){
        LocalWifiLease<String> l=new LocalWifiLease<>();Object a=new Object();
        long epoch=l.begin(a);assertTrue(l.select(epoch,"one"));assertFalse(l.select(epoch,"other"));
        l.end();assertFalse(l.active());assertNull(l.network());assertFalse(l.select(epoch,"one"));
        long next=l.begin(a);assertNotEquals(next,epoch);assertTrue(l.select(next,"other"));
    }
    @Test public void readyLossRetainsOwnerAndRejectsObsoleteCallbacks(){
        LocalWifiLease<String> l=new LocalWifiLease<>();Object owner=new Object();
        long first=l.begin(owner);assertTrue(l.select(first,"wifi"));
        assertTrue(l.markReady(first,"wifi"));
        long replacement=l.recover(first,"wifi");
        assertTrue(replacement>first);assertTrue(l.ownedBy(owner));assertNull(l.network());
        assertFalse(l.markReady(first,"wifi"));assertFalse(l.select(first,"stale"));
        assertEquals(-1,l.recover(first,"wifi"));
        assertTrue(l.select(replacement,"new"));
        // No retry loop if the new request never becomes usable.
        assertEquals(-1,l.recover(replacement,"new"));
        assertTrue(l.markReady(replacement,"new"));
        assertTrue(l.recover(replacement,"new")>replacement);
    }
    @Test public void explicitReleaseCancelsScheduledRecovery(){
        LocalWifiLease<String> l=new LocalWifiLease<>();Object owner=new Object();
        long first=l.begin(owner);l.select(first,"wifi");l.markReady(first,"wifi");
        long pending=l.recover(first,"wifi");
        l.end();assertFalse(l.current(pending));assertFalse(l.select(pending,"wifi"));
        assertEquals(-1,l.restart(pending));assertFalse(l.active());
    }
    @Test public void terminalFailureKeepsExactNetworkIntentUntilRelease(){
        LocalWifiLease<String> l=new LocalWifiLease<>();Object owner=new Object();
        long first=l.begin(owner);l.select(first,"wifi");
        long failed=l.restart(first);
        assertTrue(l.active());assertTrue(l.ownedBy(owner));assertNull(l.network());
        assertFalse(l.current(first));assertEquals(-1,l.recover(failed,"wifi"));
        l.end();assertFalse(l.active());
    }
}
