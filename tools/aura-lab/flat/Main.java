package local.aura.flat;

import android.app.*;
import android.content.*;
import android.hardware.display.*;
import android.os.*;
import android.view.*;
import android.widget.*;
import android.graphics.*;
import java.util.*;

public class Main extends Activity {
    static final int[] widths={1920,2400,2560,2880,3840};
    int w,h,dpi;
    String pkg;
    VirtualDisplay vd;
    Surface output;
    TextView status;
    void note(String s){
        android.util.Log.i("AuraFlat",s);
        if(status!=null) status.setText(s);
        else Toast.makeText(this,s,Toast.LENGTH_LONG).show();
    }
    TextView label(LinearLayout box,String s,int size){
        TextView t=new TextView(this);t.setTextColor(0xffcce7f4);t.setTextSize(size);t.setText(s);t.setPadding(12,16,12,8);box.addView(t);return t;
    }
    Spinner choices(LinearLayout box,List<String> values,int index){
        Spinner sp=new Spinner(this);sp.setAdapter(new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,values));sp.setSelection(index);box.addView(sp);return sp;
    }
    void button(LinearLayout box,String s,Runnable action){
        Button b=new Button(this);b.setText(s);b.setOnClickListener(v->action.run());box.addView(b);
    }
    protected void onCreate(Bundle b){
        super.onCreate(b);
        if(this instanceof Head)return;
        home();
    }
    void home(){
        releaseDisplay();
        ScrollView sc=new ScrollView(this);
        LinearLayout box=new LinearLayout(this);box.setOrientation(1);box.setPadding(42,26,42,26);box.setBackgroundColor(0xff102133);sc.addView(box);setContentView(sc);
        label(box,"AURA    /    FLAT",29);
        label(box,"한 앱을 별도 16:10 화면에 표시합니다. 입력은 PC 도구에서 보낼 수 있습니다.",16);
        TreeSet<String> set=new TreeSet<>();
        for(android.content.pm.ResolveInfo r:getPackageManager().queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),0))
            if(!r.activityInfo.packageName.equals(getPackageName()))set.add(r.activityInfo.packageName);
        ArrayList<String> apps=new ArrayList<>(set);apps.add(0,"테스트 패턴");
        android.content.SharedPreferences prefs=getSharedPreferences("flat",0);
        label(box,"앱",15);
        Spinner app=choices(box,apps,Math.max(0,apps.indexOf(prefs.getString("pkg",""))));
        label(box,"가상 화면 · 1280 × 800 dp",15);
        ArrayList<String> modes=new ArrayList<>();
        for(int x:widths)modes.add(x+" × "+x*5/8+"    /    "+x/8+" dpi");
        Spinner size=choices(box,modes,prefs.getInt("size",0));
        Spinner angle=choices(box,Arrays.asList("수평 36°","수평 46°","수평 54°"),1);
        app.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){
            public void onNothingSelected(AdapterView<?> v){}
            public void onItemSelected(AdapterView<?> v,View item,int position,long id){
                String key=apps.get(position);
                size.setSelection(prefs.getInt(key+".size",0));
                angle.setSelection(prefs.getInt(key+".angle",1));
            }
        });
        for(boolean xr:new boolean[]{false,true})button(box,xr?"머리 고정 · OpenXR 실험 모드":"일반 평면 창 · TextureView",()->{
            pkg=apps.get(app.getSelectedItemPosition());w=widths[size.getSelectedItemPosition()];h=w*5/8;dpi=w/8;
            prefs.edit().putString("pkg",pkg).putInt(pkg+".size",size.getSelectedItemPosition()).putInt(pkg+".angle",angle.getSelectedItemPosition()).apply();
            if(xr)startActivity(new Intent(this,Head.class).putExtra("pkg",pkg).putExtra("width",w).putExtra("angle",new int[]{36,46,54}[angle.getSelectedItemPosition()]));
            else panel();
        });
        label(box,"테스트 패턴으로 먼저 확인하세요. 앱의 자체 해상도 제한과 보호 화면 정책이 적용됩니다.",14);
    }
    void panel(){
        LinearLayout box=new LinearLayout(this);box.setOrientation(1);
        button(box,"‹  설정으로 돌아가기",this::home);status=label(box,"화면 준비 중",14);
        FrameLayout frame=new FrameLayout(this);box.addView(frame,new LinearLayout.LayoutParams(-1,0,1));
        TextureView tv=new TextureView(this);tv.setOpaque(false);
        frame.addView(tv,new FrameLayout.LayoutParams(-1,-1,Gravity.CENTER));
        frame.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{
            int x=Math.min(r-l,(b-t)*8/5);
            if(x>0)tv.setLayoutParams(new FrameLayout.LayoutParams(x,x*5/8,Gravity.CENTER));
        });
        tv.setSurfaceTextureListener(new TextureView.SurfaceTextureListener(){
            public void onSurfaceTextureAvailable(SurfaceTexture st,int x,int y){st.setDefaultBufferSize(w,h);attach(new Surface(st));}
            public void onSurfaceTextureSizeChanged(SurfaceTexture st,int x,int y){st.setDefaultBufferSize(w,h);}
            public void onSurfaceTextureUpdated(SurfaceTexture st){}
            public boolean onSurfaceTextureDestroyed(SurfaceTexture st){if(output==mine)releaseDisplay();return true;}
            Surface mine;
            void attach(Surface s){mine=s;bind(s);}
        });
        setContentView(box);
    }
    void bind(Surface s){
        if(isDestroyed()||isFinishing()){s.release();return;}
        output=s;
        try{
            if(pkg.equals("테스트 패턴")){
                Canvas c=s.lockHardwareCanvas();c.drawColor(0xff102033);Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
                p.setColor(0xff39536a);
                for(int i=0;i<w;i+=w/16)c.drawLine(i,0,i,h,p);
                for(int i=0;i<h;i+=w/16)c.drawLine(0,i,w,i,p);
                p.setColor(0xff82ecd6);p.setTextSize(w/32);c.drawText("AURA  /  "+w+" × "+h+"   "+dpi+" dpi",w/8,h/3,p);
                for(int i=1;i<5;i++){p.setTextSize(i*w/120);c.drawText("가나다  Aa  12345    |    Detail "+i,w/8,h/3+i*h/10,p);}
                for(int i=0;i<w/5;i+=2)c.drawLine(w*2/3+i,h/2,w*2/3+i,h*3/4,p);
                s.unlockCanvasAndPost(c);note("테스트 패턴 · "+w+" × "+h);return;
            }
            vd=getSystemService(DisplayManager.class).createVirtualDisplay("AuraFlat",w,h,dpi,s,DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY);
            if(vd==null)throw new IllegalStateException("VirtualDisplay unavailable");
            int id=vd.getDisplay().getDisplayId();
            note("Display "+id+" · "+pkg+" · "+w+" × "+h);
            Intent launch=getPackageManager().getLaunchIntentForPackage(pkg);
            if(launch==null)throw new IllegalArgumentException("앱 실행 불가");
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_MULTIPLE_TASK);
            startActivity(launch,ActivityOptions.makeBasic().setLaunchDisplayId(id).toBundle());
        }catch(Exception ex){note("실행 실패 "+ex+(vd==null?"":" · Display "+vd.getDisplay().getDisplayId()));}
    }
    void releaseDisplay(){if(vd!=null){vd.release();vd=null;}if(output!=null){output.release();output=null;}}
    protected void onDestroy(){releaseDisplay();super.onDestroy();}
}
