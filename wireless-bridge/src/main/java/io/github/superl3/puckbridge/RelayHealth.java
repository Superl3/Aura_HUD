package io.github.superl3.puckbridge;

/** Consecutive probe failures only. Network loss and revoke remain immediate service stops. */
final class RelayHealth {
    static final int MAX_FAILURES=3;
    private int failures;
    void success(){failures=0;}
    boolean failure(){return ++failures>=MAX_FAILURES;}
    int failures(){return failures;}
    long delay(){return Math.min(60000,2000L << Math.min(Math.max(0,failures-1),5));}
}
