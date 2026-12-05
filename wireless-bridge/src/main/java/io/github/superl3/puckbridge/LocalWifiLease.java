package io.github.superl3.puckbridge;

/** Caller serializes access. Replacing or releasing a request invalidates every old callback. */
final class LocalWifiLease<T> {
    private long generation;
    private Object owner;
    private T network;
    long begin(Object owner){
        if(owner==null)throw new IllegalArgumentException("Owner required");
        this.owner=owner;network=null;return ++generation;
    }
    boolean current(long token){return owner!=null&&token==generation;}
    boolean ownedBy(Object candidate){return owner!=null&&owner==candidate;}
    boolean active(){return owner!=null;}
    boolean select(long token,T candidate){
        if(!current(token)||candidate==null||(network!=null&&!network.equals(candidate)))return false;
        network=candidate;return true;
    }
    T network(){return network;}
    boolean matches(long token,T candidate){return current(token)&&network!=null&&network.equals(candidate);}
    void end(){++generation;owner=null;network=null;}
}
