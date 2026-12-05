package io.github.superl3.puckbridge;

import android.app.Activity;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.widget.*;

/** Small accessible role-specific card layout; no heavy render or XR ownership. */
public final class ConnectionUi {
    private final Activity activity;
    private final LinearLayout root;
    private final boolean ko;
    public ConnectionUi(Activity activity,String subtitle){
        this.activity=activity;ko=activity.getResources().getConfiguration().getLocales().get(0).getLanguage().equals("ko");
        ScrollView scroll=new ScrollView(activity);scroll.setFillViewport(true);scroll.setBackgroundColor(0xffeff4f8);
        root=new LinearLayout(activity);root.setOrientation(1);root.setPadding(dp(18),dp(16),dp(18),dp(22));scroll.addView(root);
        activity.setContentView(scroll);
        TextView title=label(root,"Aura Companion",26);title.setTypeface(null,Typeface.BOLD);
        label(root,subtitle,15);
    }
    public String t(String en,String kr){return ko?kr:en;}
    private int dp(int value){return (int)(value*activity.getResources().getDisplayMetrics().density+.5f);}
    public LinearLayout card(String title){
        LinearLayout c=new LinearLayout(activity);c.setOrientation(1);c.setPadding(dp(16),dp(12),dp(16),dp(12));
        GradientDrawable bg=new GradientDrawable();bg.setColor(0xffffffff);bg.setCornerRadius(dp(16));bg.setStroke(dp(1),0xffd8e2ec);c.setBackground(bg);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.topMargin=dp(12);root.addView(c,lp);
        label(c,title,19).setTypeface(null,Typeface.BOLD);return c;
    }
    public TextView label(LinearLayout parent,String text,int size){
        TextView view=new TextView(activity);view.setText(text);view.setTextColor(0xff20374c);view.setTextSize(size);
        view.setPadding(0,dp(4),0,dp(4));parent.addView(view);return view;
    }
    public Button button(LinearLayout parent,String title,Runnable action){
        Button b=new Button(activity);b.setText(title);b.setAllCaps(false);b.setMinHeight(dp(48));b.setTextColor(0xff164c96);
        b.setOnClickListener(v->action.run());parent.addView(b,new LinearLayout.LayoutParams(-1,-2));return b;
    }
}
