package io.github.superl3.puckbridge;

import java.io.Closeable;
import java.io.IOException;
import java.util.HashSet;
import java.util.Set;

/** One relay generation. Revocation closes pending connects, and rejects new sockets. */
final class EgressGate implements Closeable {
    private boolean closed;
    private final Set<Closeable> pending=new HashSet<>();
    synchronized void requireOpen()throws IOException {if(closed)throw new IOException("Relay revoked");}
    synchronized <T extends Closeable>T track(T value)throws IOException {
        if(closed){value.close();throw new IOException("Relay revoked");}
        pending.add(value);return value;
    }
    synchronized void untrack(Closeable value){pending.remove(value);}
    @Override public synchronized void close(){
        closed=true;
        for(Closeable c:pending)try{c.close();}catch(IOException ignored){}
        pending.clear();
    }
}
