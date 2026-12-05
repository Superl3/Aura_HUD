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
}
