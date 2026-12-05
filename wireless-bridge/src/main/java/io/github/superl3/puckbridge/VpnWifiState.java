package io.github.superl3.puckbridge;

final class VpnWifiState {
    enum Reason {
        READY("Private Wi-Fi verified"),
        APP_ONLY("App-only Wi-Fi is not eligible for system VPN; connect saved Wi-Fi"),
        NO_PROFILE("No approved private Wi-Fi profile"),
        NO_WIFI("Saved Wi-Fi is not connected"),
        OBSERVATION_UNAVAILABLE("Android Wi-Fi observation unavailable"),
        LOCATION_OFF("Wi-Fi identity unavailable: Android location is off"),
        SSID_HIDDEN("Wi-Fi SSID unavailable or permission denied"),
        WRONG_WIFI("Connected Wi-Fi is not the saved private Wi-Fi"),
        HOST_UNAVAILABLE("Private Wi-Fi has no verified on-link phone address"),
        PEER_CHANGED("Private phone address changed; reconnect explicitly"),
        AMBIGUOUS("Multiple matching private networks; reconnect explicitly"),
        NO_AUTH("Authenticate the paired phone first");
        final String message;
        Reason(String message){this.message=message;}
    }
    static Reason classify(boolean hasWifi,boolean locationEnabled,boolean hidden,boolean exact,boolean hasHost,boolean peerMatches){
        if(!hasWifi)return Reason.NO_WIFI;
        if(!exact){
            if(hidden)return locationEnabled?Reason.SSID_HIDDEN:Reason.LOCATION_OFF;
            return Reason.WRONG_WIFI;
        }
        if(!hasHost)return Reason.HOST_UNAVAILABLE;
        return peerMatches?Reason.READY:Reason.PEER_CHANGED;
    }
}
