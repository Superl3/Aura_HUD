package com.aurahud.stockdiagnostic;
import android.app.Activity;
import android.os.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.hardware.*;
import android.hardware.camera2.*;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.*;
import android.graphics.ImageFormat;
import android.util.*;
import android.view.*;
import android.widget.*;
import android.speech.SpeechRecognizer;
import android.location.LocationManager;
import android.bluetooth.*;
import java.util.*;
public class MainActivity extends Activity implements SensorEventListener {
 static final String TAG="AuraStockDiag";
 static final String CAM="android.permission.CAMERA", MIC="android.permission.RECORD_AUDIO", HEAD="android.permission.HEAD_TRACKING", HAND="android.permission.HAND_TRACKING", BT="android.permission.BLUETOOTH_CONNECT";
 TextView report; Handler ui=new Handler(Looper.getMainLooper()); HandlerThread worker; Handler bg; SensorManager sm; Map<Integer,Integer> counts=new HashMap<>(); int motion=0,keys=0; boolean collecting=false, busy=false; CameraDevice camera; CameraCaptureSession capture; ImageReader reader;
 void say(String s){Log.i(TAG,s);ui.post(()->{if(report!=null)report.append(s+"\n");});}
 interface Probe {void run() throws Exception;}
 void probe(String name,Probe p){try{p.run();}catch(Exception e){say(name+" ERROR "+e.getClass().getSimpleName());}}
 boolean granted(String p){return checkSelfPermission(p)==PackageManager.PERMISSION_GRANTED;}
 void button(LinearLayout l,String title,Runnable fn){Button b=new Button(this);b.setText(title);b.setOnClickListener(v->fn.run());l.addView(b);}
 @Override public void onCreate(Bundle b){super.onCreate(b);worker=new HandlerThread("probe");worker.start();bg=new Handler(worker.getLooper());
 LinearLayout root=new LinearLayout(this);root.setOrientation(1);root.setPadding(24,16,24,16);TextView header=new TextView(this);header.setText("AuraHUD - Stock Diagnostic");header.setTextSize(24);root.addView(header);
 button(root,"Refresh API probes",()->baseline());
 button(root,"Test camera (one frame, no storage)",()->ask(CAM,11));
 button(root,"Test microphone (1 second, no storage)",()->ask(MIC,12));
 button(root,"Test speaker (short quiet tone)",()->speaker());
 button(root,"Request head / hand permissions",()->requestPermissions(new String[]{HEAD,HAND},13));
 button(root,"Check Bluetooth adapter",()->ask(BT,14));
 button(root,"Test input / sensors (10 seconds)",()->inputTest());
 ScrollView sc=new ScrollView(this);report=new TextView(this);report.setTextSize(13);sc.addView(report);root.addView(sc,new LinearLayout.LayoutParams(-1,0,1));setContentView(root);sm=getSystemService(SensorManager.class);say("START ordinary app uid="+android.os.Process.myUid()+" sdk="+Build.VERSION.SDK_INT);baseline();inputTest();}
 @Override protected void onResume(){super.onResume();say("ACTIVITY resumed");}
 void baseline(){probe("features",()->{for(String f:new String[]{"android.software.xr.api.spatial","android.software.xr.api.openxr","android.hardware.xr.input.hand_tracking","android.hardware.location.gps","android.hardware.bluetooth_le","android.hardware.camera"})say("FEATURE "+f+"="+getPackageManager().hasSystemFeature(f));});
 probe("permissions",()->{for(String p:new String[]{CAM,MIC,HEAD,HAND,BT,"android.permission.ACCESS_FINE_LOCATION"})say("PERMISSION "+p+"="+granted(p));});
 probe("camera",()->{CameraManager cm=getSystemService(CameraManager.class);String[] ids=cm.getCameraIdList();say("Camera2 public ids="+Arrays.toString(ids));for(String id:ids){CameraCharacteristics c=cm.getCameraCharacteristics(id);StreamConfigurationMap m=c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);Size[] y=m==null?null:m.getOutputSizes(ImageFormat.YUV_420_888);say("Camera2 id="+id+" facing="+c.get(CameraCharacteristics.LENS_FACING)+" YUV420 sizes="+(y==null?0:y.length));}});
 probe("audio",()->{AudioManager a=getSystemService(AudioManager.class);for(AudioDeviceInfo d:a.getDevices(AudioManager.GET_DEVICES_ALL))say("AudioDevice type="+d.getType()+" source="+d.isSource()+" sink="+d.isSink());});
 probe("speech",()->say("SpeechRecognizer available="+SpeechRecognizer.isRecognitionAvailable(this)+" onDevice="+SpeechRecognizer.isOnDeviceRecognitionAvailable(this)));
 probe("location",()->{LocationManager l=getSystemService(LocationManager.class);for(String p:l.getAllProviders())say("Location provider="+p+" enabled="+l.isProviderEnabled(p));});
 probe("input",()->{for(int i:InputDevice.getDeviceIds()){InputDevice d=InputDevice.getDevice(i);if(d!=null)say("Input name="+d.getName()+" source=0x"+Integer.toHexString(d.getSources()));}});
 probe("sensors",()->{for(int t:new int[]{Sensor.TYPE_ACCELEROMETER,Sensor.TYPE_GYROSCOPE,Sensor.TYPE_ROTATION_VECTOR,Sensor.TYPE_GAME_ROTATION_VECTOR})say("Sensor type="+t+" present="+(sm.getDefaultSensor(t)!=null));});}
 void ask(String p,int req){if(granted(p)){runGranted(req);}else requestPermissions(new String[]{p},req);}
 @Override public void onRequestPermissionsResult(int r,String[] p,int[] g){super.onRequestPermissionsResult(r,p,g);for(int i=0;i<p.length;i++)say("PERMISSION_RESULT "+p[i]+"="+(g[i]==0));if(r!=13&&g.length>0&&g[0]==0)runGranted(r);}
 void runGranted(int r){if(r==11)cameraTest();if(r==12)micTest();if(r==14)probe("Bluetooth",()->{BluetoothManager m=getSystemService(BluetoothManager.class);BluetoothAdapter a=m.getAdapter();say("Bluetooth adapter="+(a!=null)+" enabled="+(a!=null&&a.isEnabled())+" LE scanner="+(a!=null&&a.getBluetoothLeScanner()!=null));});}
 void inputTest(){if(collecting)return;collecting=true;counts.clear();motion=0;keys=0;for(int t:new int[]{1,4,11,15}){Sensor s=sm.getDefaultSensor(t);if(s!=null)say("Sensor register type="+t+" result="+sm.registerListener(this,s,SensorManager.SENSOR_DELAY_UI));}say("INPUT_WINDOW_BEGIN 10s");ui.postDelayed(()->{sm.unregisterListener(this);collecting=false;say("INPUT_WINDOW_END motion="+motion+" keys="+keys+" sensorCounts="+counts);},10000);}
 @Override public void onSensorChanged(SensorEvent e){int t=e.sensor.getType();counts.put(t,counts.getOrDefault(t,0)+1);}
 @Override public void onAccuracyChanged(Sensor s,int a){}
 void event(MotionEvent e){if(collecting){motion++;if(motion<=8)say("MOTION action="+e.getActionMasked()+" source=0x"+Integer.toHexString(e.getSource())+" pointers="+e.getPointerCount());}}
 @Override public boolean dispatchTouchEvent(MotionEvent e){event(e);return super.dispatchTouchEvent(e);}
 @Override public boolean dispatchGenericMotionEvent(MotionEvent e){event(e);return super.dispatchGenericMotionEvent(e);}
 @Override public boolean dispatchKeyEvent(KeyEvent e){if(collecting){keys++;if(keys<=8)say("KEY action="+e.getAction()+" code="+e.getKeyCode()+" source=0x"+Integer.toHexString(e.getSource()));}return super.dispatchKeyEvent(e);}
 void micTest(){bg.post(()->{AudioRecord a=null;try{int min=AudioRecord.getMinBufferSize(16000,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT);if(min<=0)throw new IllegalStateException();a=new AudioRecord(MediaRecorder.AudioSource.MIC,16000,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT,Math.max(min,3200));a.startRecording();short[] buf=new short[1600];int total=0;long end=SystemClock.elapsedRealtime()+1000;while(SystemClock.elapsedRealtime()<end){int n=a.read(buf,0,buf.length);if(n<0){say("MIC_READ error="+n);break;}total+=n;}AudioDeviceInfo routed=a.getRoutedDevice();say("MIC_TEST samples="+total+" routeType="+(routed==null?-1:routed.getType())+" state="+a.getRecordingState());}catch(Exception e){say("MIC_TEST ERROR "+e.getClass().getSimpleName());}finally{if(a!=null){try{a.stop();}catch(Exception ignored){}a.release();}}});}
 void speaker(){bg.post(()->{ToneGenerator t=null;try{t=new ToneGenerator(AudioManager.STREAM_MUSIC,15);say("SPEAKER tone started="+t.startTone(ToneGenerator.TONE_PROP_BEEP,200));SystemClock.sleep(350);}catch(Exception e){say("SPEAKER ERROR "+e.getClass().getSimpleName());}finally{if(t!=null)t.release();}});}
 void cameraTest(){bg.post(()->{if(busy)return;busy=true;try{CameraManager m=getSystemService(CameraManager.class);if(!Arrays.asList(m.getCameraIdList()).contains("0")){say("CAMERA0 NOT_PUBLIC");closeCam();return;}CameraCharacteristics c=m.getCameraCharacteristics("0");Size[] sizes=c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP).getOutputSizes(ImageFormat.YUV_420_888);if(sizes==null||sizes.length==0){say("CAMERA0 NO_YUV");closeCam();return;}Size size=Collections.min(Arrays.asList(sizes),Comparator.comparingLong(x->(long)x.getWidth()*x.getHeight()));reader=ImageReader.newInstance(size.getWidth(),size.getHeight(),ImageFormat.YUV_420_888,2);reader.setOnImageAvailableListener(x->{try(Image im=x.acquireLatestImage()){if(im!=null)say("CAMERA0 FRAME width="+im.getWidth()+" height="+im.getHeight()+" format="+im.getFormat()+" planes="+im.getPlanes().length);}finally{closeCam();}},bg);
 m.openCamera("0",new CameraDevice.StateCallback(){public void onOpened(CameraDevice d){if(!busy){d.close();return;}camera=d;say("CAMERA0 OPENED");try{d.createCaptureSession(Collections.singletonList(reader.getSurface()),new CameraCaptureSession.StateCallback(){public void onConfigured(CameraCaptureSession s){if(!busy){s.close();return;}capture=s;try{CaptureRequest.Builder b=d.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);b.addTarget(reader.getSurface());s.capture(b.build(),null,bg);}catch(Exception e){say("CAMERA0 CAPTURE ERROR "+e.getClass().getSimpleName());closeCam();}}public void onConfigureFailed(CameraCaptureSession s){say("CAMERA0 CONFIG_FAILED");closeCam();}},bg);}catch(Exception e){say("CAMERA0 SESSION ERROR "+e.getClass().getSimpleName());closeCam();}}public void onDisconnected(CameraDevice d){say("CAMERA0 DISCONNECTED");d.close();closeCam();}public void onError(CameraDevice d,int err){say("CAMERA0 ERROR code="+err);d.close();closeCam();}},bg);bg.postDelayed(()->{if(busy){say("CAMERA0 TIMEOUT");closeCam();}},8000);
 }catch(Exception e){say("CAMERA0 ERROR "+e.getClass().getSimpleName());closeCam();}});}
 void closeCam(){busy=false;if(capture!=null){capture.close();capture=null;}if(camera!=null){camera.close();camera=null;}if(reader!=null){reader.close();reader=null;}}
 @Override protected void onDestroy(){if(sm!=null)sm.unregisterListener(this);bg.post(()->{closeCam();worker.quitSafely();});super.onDestroy();}
}
