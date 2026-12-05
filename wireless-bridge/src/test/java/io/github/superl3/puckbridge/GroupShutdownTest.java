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
}
