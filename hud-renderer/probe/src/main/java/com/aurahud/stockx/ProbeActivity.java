package com.aurahud.stockx;
import android.app.Activity;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.content.pm.PackageManager;
import android.util.Log;
import android.view.View;
import io.github.superl3.aurahud.renderer.NativeBridge;
import io.github.superl3.aurahud.renderer.NativeTrackingCallbacks;

/** Separate test package. Default is inventory-only/hidden/no tracking. */
public final class ProbeActivity extends Activity {
    private final Handler main=new Handler(Looper.getMainLooper());
    private NativeBridge bridge;
    private NativeTrackingCallbacks callbacks;
    private long token;
    private boolean started, stopped, requested, show;
    private final Runnable startTask=this::startWorker;
    private final Runnable hideTask=()->{
        if (token!=0 && bridge!=null) {
            bridge.publish(token,null);
            Log.i("AuraHudXProbe","HIDE");
        }
    };
    private final Runnable stopTask=this::cancel;
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(new View(this));
        requested=getIntent().getBooleanExtra("tracking",false);
        show=getIntent().getBooleanExtra("show",false);
        callbacks=new NativeTrackingCallbacks(this,requested);
        if (requested && (checkSelfPermission("android.permission.HEAD_TRACKING")!=PackageManager.PERMISSION_GRANTED ||
                checkSelfPermission("android.permission.HAND_TRACKING")!=PackageManager.PERMISSION_GRANTED)) {
            requestPermissions(new String[]{"android.permission.HEAD_TRACKING","android.permission.HAND_TRACKING"},1);
        } else main.postDelayed(startTask,3000);
    }
    @Override public void onRequestPermissionsResult(int request,String[] permissions,int[] grants) {
        super.onRequestPermissionsResult(request,permissions,grants);
        if (request==1 && !stopped) main.postDelayed(startTask,3000);
    }
    @Override protected void onResume() { super.onResume(); callbacks.foreground(true); }
    @Override protected void onPause() { callbacks.foreground(false); super.onPause(); }
    private void startWorker() {
        if (started || stopped || isFinishing() || isDestroyed()) return;
        started=true;
        bridge=new NativeBridge();
        token=bridge.begin();
        if (token==0) { Log.e("AuraHudXProbe","OWNER_BUSY"); finish(); return; }
        final long run=token;
        try {
            new Thread(()->{
                int result=bridge.run(this,run,callbacks);
                Log.i("AuraHudXProbe","END result="+result);
                main.post(()->{ token=0; finish(); });
            },"AuraHUD-X-Probe").start();
        } catch (RuntimeException e) {
            bridge.abandon(run); token=0; finish(); return;
        }
        if (show) {
            // Fixed, synthetic green border, premultiplied RGBA. No camera content.
            byte[] pixels=new byte[1024*512*4];
            for(int y=140;y<372;y++) for(int x=240;x<784;x++) {
                if (x<250 || x>=774 || y<150 || y>=362) {
                    int i=(y*1024+x)*4;
                    pixels[i+1]=(byte)255; pixels[i+3]=(byte)255;
                }
            }
            bridge.publish(run,pixels);
            main.postDelayed(hideTask,12000);
        }
        // Inventory-only is short; visible/tracking test is explicitly longer.
        main.postDelayed(stopTask,show||requested?25000:12000);
        Log.i("AuraHudXProbe","START visible="+show+" tracking="+requested);
    }
    private void cancel() {
        if (token!=0 && bridge!=null) bridge.cancel(token);
        else if (!isFinishing()) finish();
    }
    @Override protected void onStop() {
        stopped=true; callbacks.foreground(false);
        main.removeCallbacks(startTask); main.removeCallbacks(hideTask); main.removeCallbacks(stopTask);
        cancel(); super.onStop();
    }
    @Override protected void onDestroy() {
        main.removeCallbacksAndMessages(null); cancel(); super.onDestroy();
    }
}
