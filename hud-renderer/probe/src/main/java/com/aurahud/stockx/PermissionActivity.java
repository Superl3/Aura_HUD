package com.aurahud.stockx;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.util.Log;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** Ordinary Home Space UI; never creates an XR session. */
public final class PermissionActivity extends Activity {
    static final String HEAD="android.permission.HEAD_TRACKING";
    static final String HAND="android.permission.HAND_TRACKING";
    private TextView status;
    private Button head, hand, start;
    private boolean requesting, launched;
    static boolean granted(Activity activity, String permission) {
        return activity.checkSelfPermission(permission)==PackageManager.PERMISSION_GRANTED;
    }
    static boolean ready(Activity activity) {
        return granted(activity,HEAD) && granted(activity,HAND);
    }
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout content=new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        int pad=(int)(24*getResources().getDisplayMetrics().density);
        content.setPadding(pad,pad,pad,pad);
        ScrollView scroll=new ScrollView(this);
        scroll.addView(content);
        setContentView(scroll);
        TextView title=new TextView(this);
        title.setText("AuraHUD X - Tracking test");
        title.setTextSize(24);
        content.addView(title);
        status=new TextView(this);
        status.setTextSize(18);
        content.addView(status);
        head=button(content,"Allow head tracking",()->request(HEAD));
        hand=button(content,"Allow hand tracking",()->request(HAND));
        button(content,"Open app permission settings",()->startActivity(
            new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:"+getPackageName()))));
        start=button(content,"Start 25-second joint test",()->{
            if (!ready(this) || requesting || launched) return;
            launched=true;
            start.setEnabled(false);
            Intent intent=new Intent(this,ProbeActivity.class);
            intent.putExtra("show",true);
            intent.putExtra("tracking",true);
            startActivity(intent);
            finish();
        });
        button(content,"Cancel",this::finish);
        update();
    }
    private Button button(LinearLayout parent,String text,Runnable click) {
        Button button=new Button(this);
        button.setText(text);
        button.setAllCaps(false);
        button.setOnClickListener(v->click.run());
        parent.addView(button);
        return button;
    }
    private void request(String permission) {
        if (requesting || granted(this,permission)) return;
        requesting=true;
        update();
        requestPermissions(new String[]{permission},1);
    }
    private void update() {
        boolean h=granted(this,HEAD), j=granted(this,HAND);
        status.setText("Head: "+(h?"ALLOWED":"NOT ALLOWED")+
            "\nHand: "+(j?"ALLOWED":"NOT ALLOWED")+
            "\nAllow both in the system dialog. Then start the test while seated.");
        head.setEnabled(!h && !requesting);
        hand.setEnabled(!j && !requesting);
        start.setEnabled(h && j && !requesting && !launched);
    }
    @Override protected void onResume() {
        super.onResume();
        if (status!=null) update();
        Log.i("AuraHudXProbe","PERMISSION_UI home-space head="+granted(this,HEAD)
            +" hand="+granted(this,HAND));
    }
    @Override public void onRequestPermissionsResult(int request,String[] permissions,int[] grants) {
        super.onRequestPermissionsResult(request,permissions,grants);
        if (request==1) { requesting=false; update(); }
    }
}
