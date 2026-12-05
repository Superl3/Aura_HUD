package io.github.superl3.aurahud.renderer;
import android.app.Activity;

// Test shim for the exact production JNI symbol names and descriptors.
public final class NativeBridge {
    static { System.loadLibrary("aurahud_native"); }
    public native long begin();
    public native void cancel(long token);
    public native void abandon(long token);
    public native boolean publish(long token, byte[] rgba);
    public native int run(Activity activity, long token, NativeTrackingCallbacks callbacks);
}
