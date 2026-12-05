package io.github.superl3.puckbridge;

/** Main-thread stop transaction, independent of asynchronous Android callbacks. */
final class GroupShutdown {
    static final long MAX_MS=20_000L;
    private long deadline;
    private int epoch;
    private boolean active, createUnresolved, removalIssued, removalAcknowledged;
    private int removalEpoch;
    enum Decision { REMOVE, WAIT, VERIFIED, UNCONFIRMED }
    void begin(long now){begin(now,false);}
    void begin(long now,boolean pendingCreate){active=true;createUnresolved=pendingCreate;removalIssued=false;removalAcknowledged=false;deadline=now+MAX_MS;epoch++;removalEpoch++;}
    void creationFailed(){if(active)createUnresolved=false;}
    Decision observe(long now,boolean exactOwnedGroup){
        if(!active||expired(now))return Decision.UNCONFIRMED;
        if(exactOwnedGroup){createUnresolved=false;return removalIssued?Decision.WAIT:Decision.REMOVE;}
        // An accepted create request may not yet appear in requestGroupInfo.
        // Neither an empty nor somebody else's group proves it has failed.
        return createUnresolved||(removalIssued&&!removalAcknowledged)?Decision.WAIT:Decision.VERIFIED;
    }
    int beginRemoval(){
        if(!active||removalIssued)throw new IllegalStateException("Removal already pending");
        removalIssued=true;removalAcknowledged=false;
        return ++removalEpoch;
    }
    boolean removalResult(int token,boolean accepted){
        if(!active||!removalIssued||token!=removalEpoch)return false;
        if(accepted)removalAcknowledged=true;
        else{removalIssued=false;removalAcknowledged=false;}
        return true;
    }
    int next(){return ++epoch;}
    boolean current(int token){return active&&epoch==token;}
    boolean expired(long now){return active&&now>=deadline;}
    boolean active(){return active;}
    void finish(){active=false;createUnresolved=false;removalIssued=false;removalAcknowledged=false;epoch++;removalEpoch++;}
}
