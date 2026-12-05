package io.github.superl3.puckbridge;

/** A choice made by the user, never an implicit alternate route. */
final class UplinkPolicy {
    enum Mode { CELLULAR, CURRENT }
    static boolean eligible(Mode mode, boolean cellular, boolean vpn, boolean internet,
                            boolean unrestricted, boolean captive, boolean defaultVpn, boolean isDefault) {
        if(!internet||!unrestricted||captive)return false;
        if(mode==Mode.CURRENT)return isDefault;
        return cellular&&!vpn&&!defaultVpn;
    }
}
