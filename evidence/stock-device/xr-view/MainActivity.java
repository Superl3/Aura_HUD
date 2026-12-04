package com.aurahud.stockview;
import android.app.Activity;
import android.os.Bundle;
import android.graphics.*;
import android.view.View;
import android.util.Log;
public class MainActivity extends Activity {
 static {System.loadLibrary("auraview");}
 private native long beginRun();
 private native void runView(long token,byte[] rgba,int w,int h);
 private native void requestStop(long token);
 private long runToken;
 private Thread worker;
 @Override public void onCreate(Bundle b){super.onCreate(b); View v=new View(this);v.setBackgroundColor(Color.TRANSPARENT);setContentView(v);}
 @Override public void onResume(){super.onResume();Log.i("AuraView","ACTIVITY_RESUME");if(worker!=null)return;
 int w=1024,h=256;Bitmap bmp=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);Canvas c=new Canvas(bmp);Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);p.setColor(Color.GREEN);p.setTextSize(96);p.setTypeface(Typeface.create(Typeface.MONOSPACE,Typeface.BOLD));p.setTextAlign(Paint.Align.CENTER);c.drawText("AURA | VIEW",w/2f,145,p);p.setStrokeWidth(5);c.drawLine(230,175,794,175,p);int[] pix=new int[w*h];bmp.getPixels(pix,0,w,0,0,w,h);bmp.recycle();byte[] rgba=new byte[w*h*4];for(int i=0;i<pix.length;i++){int a=pix[i]>>>24;rgba[4*i]=(byte)(((pix[i]>>16)&255)*a/255);rgba[4*i+1]=(byte)(((pix[i]>>8)&255)*a/255);rgba[4*i+2]=(byte)((pix[i]&255)*a/255);rgba[4*i+3]=(byte)a;}
 runToken=beginRun(); final long token=runToken;
 worker=new Thread(()->{try{runView(token,rgba,w,h);}catch(Throwable e){Log.e("AuraView","NATIVE_ERROR "+e.getClass().getSimpleName());}finally{runOnUiThread(()->{if(!isDestroyed())finish();});}},"XRViewTest");worker.start();}
 @Override public void onPause(){Log.i("AuraView","ACTIVITY_PAUSE");super.onPause();}
 @Override public void onDestroy(){if(runToken!=0)requestStop(runToken);super.onDestroy();}
}
