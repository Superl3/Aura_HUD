package io.github.superl3.aurahud.renderer;
import android.app.Activity;
import android.content.pm.PackageManager;
import android.util.Log;

/** No raw poses, camera, audio, storage or network. Worker-only aggregate counters. */
public final class NativeTrackingCallbacks {
    private final Activity activity;
    private final boolean requested;
    private volatile long epoch = -1;
    private long serial;
    private long frames, head, left, right, palms, wrists, complete;
    public NativeTrackingCallbacks(Activity activity, boolean requested) {
        this.activity=activity; this.requested=requested;
    }
    public void foreground(boolean active) { epoch=active && requested ? ++serial : -1; }
    public long epoch() { return epoch; }
    public int permissionMask() {
        if (epoch()<0) return -1;
        int h=activity.checkSelfPermission("android.permission.HEAD_TRACKING")==PackageManager.PERMISSION_GRANTED ? 1 : 0;
        int j=activity.checkSelfPermission("android.permission.HAND_TRACKING")==PackageManager.PERMISSION_GRANTED ? 2 : 0;
        return epoch()<0 ? -1 : h|j;
    }
    public void started(long expectedEpoch, boolean headSupported, boolean handSupported) {
        frames=head=left=right=palms=wrists=complete=0;
        Log.i("AuraHudXProbe","TRACK_START head="+headSupported+" hand="+handSupported);
    }
    public boolean wantsFullJoints(long expectedEpoch) {
        return epoch()==expectedEpoch && (permissionMask()&2)!=0;
    }
    private boolean valid(long expected, int mask) {
        return epoch()==expected && permissionMask()==mask && epoch()==expected;
    }
    private static boolean position(int f) { return (f&10)==10; }
    public boolean frame(long time,long expected,int mask,int present,int[] flags,float[] values) {
        if (!valid(expected,mask)) return false;
        if (flags.length!=5 || values.length!=35) throw new IllegalArgumentException("legacy ABI");
        ++frames;
        if ((present&1)!=0 && (flags[0]&5)==5) ++head;
        if ((present&10)==10 && position(flags[1]) && position(flags[2])) ++left;
        if ((present&20)==20 && position(flags[3]) && position(flags[4])) ++right;
        return true;
    }
    public boolean frameExtended(long time,long expected,int mask,int present,int[] flags,float[] values,
                                 int[] jointFlags,float[] joints) {
        if (jointFlags.length!=52 || joints.length!=364) throw new IllegalArgumentException("extended ABI");
        if (!frame(time,expected,mask,present,flags,values)) return false;
        for(int h=0;h<2;h++) {
            if ((present&(2<<h))==0 || (present&(8<<h))==0) continue;
            int off=h*26;
            if (position(jointFlags[off])) ++palms;
            if (position(jointFlags[off+1])) ++wrists;
            boolean all=true;
            for(int j=0;j<26;j++) all &= position(jointFlags[off+j]);
            if (all) ++complete;
        }
        return true;
    }
    public void ended() {
        Log.i("AuraHudXProbe","TRACK_END frames="+frames+" head_orientation="+head+
            " left_pinches_usable="+left+" right_pinches_usable="+right+
            " palm_samples="+palms+" wrist_samples="+wrists+" all26_position_samples="+complete);
    }
}
