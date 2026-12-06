package io.github.superl3.puckbridge;
import org.junit.Test;
import static org.junit.Assert.*;
import java.io.Closeable;
import java.io.IOException;
import java.util.concurrent.atomic.AtomicBoolean;
public class EgressGateTest{
    @Test public void revokeClosesPendingAndRejectsLateSocket()throws Exception{
        EgressGate gate=new EgressGate();AtomicBoolean closed=new AtomicBoolean(),late=new AtomicBoolean();
        Closeable resource=()->closed.set(true);gate.track(resource);gate.close();assertTrue(closed.get());
        try{gate.track((Closeable)()->late.set(true));fail("revoked");}catch(IOException expected){}
        assertTrue(late.get());try{gate.requireOpen();fail("revoked");}catch(IOException expected){}
        EgressGate next=new EgressGate();next.requireOpen();next.close();
    }
}
