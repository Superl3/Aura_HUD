package io.github.superl3.puckbridge;

/** Bounded foreground-only peer availability gate. Monotonic clock, no scan cache. */
final class LocalWifiRecovery {
    static final long WINDOW_MS=90_000L, POLL_MS=2_000L, SCAN_INTERVAL_MS=30_000L, PLATFORM_FALLBACK_MS=20_000L;
    private final long lostAt,windowMs;
    private int scans;
    private long lastScan;
    LocalWifiRecovery(long lostAt){this(lostAt,WINDOW_MS);}
    LocalWifiRecovery(long lostAt,long windowMs){this.lostAt=lostAt;this.windowMs=windowMs;}
    boolean expired(long now){return now<lostAt||now-lostAt>=windowMs;}
    boolean freshMatch(long now,String expected,String actual,long observedMicros){
        if(expired(now)||expected==null||observedMicros<=0)return false;
        long observed=observedMicros/1000L;
        return observed>lostAt&&observed<=now&&WifiIdentity.sameSsid(expected,actual);
    }
    // The public scan cache is an optimization, not proof of absence. Let the
    // platform's exact-network request perform its own targeted scan once.
    boolean shouldRequest(long now,boolean freshExact){
        return !expired(now)&&(freshExact||now-lostAt>=PLATFORM_FALLBACK_MS);
    }
    boolean takeScan(long now){
        if(expired(now)||scans>=3||(scans>0&&now-lastScan<SCAN_INTERVAL_MS))return false;
        scans++;lastScan=now;return true;
    }
}
