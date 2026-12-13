package local.aura.flat;
import android.os.*;
import android.view.*;
public class Head extends Main {
    static {System.loadLibrary("flat");}
    volatile boolean stopped;
    private native String runXR(int w,int h,int angle);
    public boolean done(){return stopped;}
    public void ready(Surface s){runOnUiThread(()->{if(!stopped)bind(s);else s.release();});}
    protected void onCreate(Bundle b){
        super.onCreate(b);pkg=getIntent().getStringExtra("pkg");w=getIntent().getIntExtra("width",1920);h=w*5/8;dpi=w/8;
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        new Thread(()->{
            String msg=runXR(w,h,getIntent().getIntExtra("angle",46));
            runOnUiThread(()->{if(!stopped){releaseDisplay();if(!msg.isEmpty())note(msg);finish();}});
        },"AuraXR").start();
    }
    protected void onDestroy(){stopped=true;super.onDestroy();}
}
