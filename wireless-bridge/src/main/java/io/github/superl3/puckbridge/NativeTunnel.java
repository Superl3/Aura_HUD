package io.github.superl3.puckbridge;
final class NativeTunnel {
    private static final boolean AVAILABLE;
    static {
        boolean loaded;
        try { System.loadLibrary("hev-socks5-tunnel"); loaded = true; }
        catch (LinkageError | RuntimeException e) { loaded = false; }
        AVAILABLE = loaded;
    }
    static boolean available() { return AVAILABLE; }
    static native int run(String config,int fd);
    static native long[] stats();
}
