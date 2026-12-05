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
    /** N12 optional beacon augments, but does not replace, the previously
     * approved exact-network N11 recovery path. No fallback on a rejected proof.
     * A transition can never extend the original 180-second deadline. */
    static final class Plan{
        static final long LONG_WINDOW_MS=180_000L;
        enum Decision { WAIT, READY, FALLBACK, REJECT, EXPIRED }
        private final long lostAt;
        private boolean beacon;
        private LocalWifiRecovery window;
        private String cause="";
        Plan(long now,boolean configured){
            lostAt=now;beacon=configured;
            window=new LocalWifiRecovery(now,configured?LONG_WINDOW_MS:WINDOW_MS);
        }
        boolean beacon(){return beacon;}
        LocalWifiRecovery window(){return window;}
        String cause(){return cause;}
        Decision result(long now,RecoveryBeacon.Result result,boolean foreground){
            if(window.expired(now))return Decision.EXPIRED;
            if(!beacon)return Decision.WAIT; // a late callback cannot restart or authorize recovery
            if(result==RecoveryBeacon.Result.REJECTED)return Decision.REJECT;
            if(result==RecoveryBeacon.Result.WAITING)return Decision.WAIT;
            if(result==RecoveryBeacon.Result.READY)return foreground?Decision.READY:Decision.WAIT;
            // Availability failure, not proof failure. Exact saved WPA2 specifier,
            // foreground restriction, Android approval, and AUH4 pin still required.
            beacon=false;
            cause="BT_RECOVERY_"+result.name()+"; EXACT_WIFI_FALLBACK";
            window=new LocalWifiRecovery(now,Math.min(WINDOW_MS,LONG_WINDOW_MS-(now-lostAt)));
            return Decision.FALLBACK;
        }
    }
}
