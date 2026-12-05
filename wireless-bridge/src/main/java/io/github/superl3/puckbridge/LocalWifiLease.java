package io.github.superl3.puckbridge;

/** Caller serializes access. Replacing or releasing a request invalidates every old callback. */
final class LocalWifiLease<T> {
    private long generation;
    private Object owner;
    private T network;
    private boolean confirmed;
    long begin(Object owner){
        if(owner==null)throw new IllegalArgumentException("Owner required");
        this.owner=owner;network=null;confirmed=false;return ++generation;
    }
    boolean current(long token){return owner!=null&&token==generation;}
    boolean ownedBy(Object candidate){return owner!=null&&owner==candidate;}
    boolean active(){return owner!=null;}
    boolean select(long token,T candidate){
        if(!current(token)||candidate==null||(network!=null&&!network.equals(candidate)))return false;
        network=candidate;return true;
    }
    /** Keep the explicit owner intent, but invalidate the old platform request. */
    long restart(long token){
        if(!current(token))return -1;
        network=null;confirmed=false;return ++generation;
    }
    boolean markReady(long token,T candidate){
        if(!matches(token,candidate))return false;
        confirmed=true;return true;
    }
    /** Only a previously usable request earns one automatic replacement on loss.
     * A replacement that never reaches READY cannot recursively retry. */
    long recover(long token,T candidate){
        return confirmed&&matches(token,candidate)?restart(token):-1;
    }
    T network(){return network;}
    boolean matches(long token,T candidate){return current(token)&&network!=null&&network.equals(candidate);}
    void end(){++generation;owner=null;network=null;confirmed=false;}
}
