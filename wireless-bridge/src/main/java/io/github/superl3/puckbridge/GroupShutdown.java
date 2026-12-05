package io.github.superl3.puckbridge;

/** Main-thread stop transaction, independent of asynchronous Android callbacks. */
final class GroupShutdown {
    static final long MAX_MS=20_000L;
    private long deadline;
    private int epoch;
    private boolean active;
    void begin(long now){active=true;deadline=now+MAX_MS;epoch++;}
    int next(){return ++epoch;}
    boolean current(int token){return active&&epoch==token;}
    boolean expired(long now){return active&&now>=deadline;}
    boolean active(){return active;}
    void finish(){active=false;epoch++;}
}
