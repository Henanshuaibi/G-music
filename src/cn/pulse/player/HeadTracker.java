package cn.pulse.player;
import android.content.Context;
import android.hardware.*;
import android.os.Build;
import java.util.List;

/**
 * 60 Hz Spatial Audio Head-Tracking Sensor Controller.
 * - Mode 1 (Headphone IMU): Auto-binds Android 13+ dynamic Sensor.TYPE_HEAD_TRACKER (37) when
 *   compatible spatial headphones are connected, seamlessly anchoring virtual loudspeakers in space.
 * - Mode 2 (Phone Gyro Anchor): Uses phone TYPE_GAME_ROTATION_VECTOR (60 Hz) so turning the phone
 *   or head-mounted device rotates the 360-degree binaural stage live with one-tap Recenter.
 */
public final class HeadTracker implements SensorEventListener {
 public static final int MODE_OFF=0;
 public static final int MODE_HEADPHONE_IMU=1;
 public static final int MODE_PHONE_GYRO=2;

 public static final String[] MODE_NAMES={
  "关闭（固定正前方声场）",
  "空间耳机头部追踪（Android 13+ 耳机 IMU 自动绑定）",
  "手机陀螺仪空间锚定（60 Hz 实时转头/桌面声场体验）"
 };
 public static final String[] MODE_SHORT={"关","耳机头追","陀螺仪锚定"};

 private static final int TYPE_HEAD_TRACKER=37; // android.hardware.Sensor.TYPE_HEAD_TRACKER (API 33)

 private static volatile float liveYawDeg=0f;
 private static volatile boolean trackerActive=false;
 private static volatile String activeSensorLabel="";

 public static float currentYawDeg(){return trackerActive?liveYawDeg:0f;}
 public static boolean isActive(){return trackerActive;}
 public static String sensorLabel(){return activeSensorLabel;}

 private SensorManager sm;
 private Sensor activeSensor;
 private SensorManager.DynamicSensorCallback dynamicCallback;
 private boolean dynamicRegistered=false;
 private volatile Runnable statusListener;
 private int mode=MODE_OFF;
 private boolean hasZero=false;
 private float zeroYawDeg=0f;
 private float smoothYawDeg=0f;
 private final float[] rotMat=new float[9];
 private final float[] orient=new float[3];

 public void setStatusListener(Runnable listener){this.statusListener=listener;}

 private void notifyStatus(){
  Runnable r=statusListener;
  if(r!=null)try{r.run();}catch(Throwable ignored){}
 }

 private boolean bindSensorLocked(Sensor preferred){
  if(sm==null)return false;
  if(activeSensor!=null){
   try{sm.unregisterListener(this);}catch(Throwable ignored){}
   activeSensor=null;trackerActive=false;
  }
  Sensor chosen=preferred;
  String label="";
  if(chosen!=null && chosen.getType()==TYPE_HEAD_TRACKER){
   label="耳机 IMU 头追 · "+(chosen.getName()!=null?chosen.getName():"Spatial");
  }else if(mode==MODE_HEADPHONE_IMU && Build.VERSION.SDK_INT>=33){
   try{
    List<Sensor> dyn=sm.getDynamicSensorList(TYPE_HEAD_TRACKER);
    if(dyn!=null && !dyn.isEmpty()){
     chosen=dyn.get(0);
     label="耳机 IMU 头追 · "+(chosen.getName()!=null?chosen.getName():"Spatial");
    }
   }catch(Throwable ignored){}
  }
  if(chosen==null && (mode==MODE_PHONE_GYRO || mode==MODE_HEADPHONE_IMU)){
   chosen=sm.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR);
   if(chosen==null)chosen=sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR);
   if(chosen!=null){
    label=(mode==MODE_HEADPHONE_IMU)?"陀螺仪头追（未检测到支持头追的耳机，已切换机身传感器）":"机身 60Hz 陀螺仪空间锚定";
   }
  }
  if(chosen==null){
   activeSensorLabel="当前设备无可用姿态传感器";
   return false;
  }
  hasZero=false;smoothYawDeg=0f;liveYawDeg=0f;
  try{
   if(sm.registerListener(this,chosen,SensorManager.SENSOR_DELAY_GAME)){
    activeSensor=chosen;
    activeSensorLabel=label;
    trackerActive=true;
    return true;
   }
  }catch(Throwable ignored){
   activeSensor=null;trackerActive=false;
  }
  return false;
 }

 private void ensureDynamicCallbackLocked(){
  if(sm==null || dynamicRegistered || mode!=MODE_HEADPHONE_IMU || Build.VERSION.SDK_INT<33)return;
  try{
   if(!sm.isDynamicSensorDiscoverySupported())return;
   if(dynamicCallback==null){
    dynamicCallback=new SensorManager.DynamicSensorCallback(){
     @Override public void onDynamicSensorConnected(Sensor sensor){
      if(sensor==null || sensor.getType()!=TYPE_HEAD_TRACKER)return;
      synchronized(HeadTracker.this){
       if(mode!=MODE_HEADPHONE_IMU || sm==null)return;
       bindSensorLocked(sensor);
      }
      notifyStatus();
     }
     @Override public void onDynamicSensorDisconnected(Sensor sensor){
      if(sensor==null || sensor.getType()!=TYPE_HEAD_TRACKER)return;
      synchronized(HeadTracker.this){
       if(mode!=MODE_HEADPHONE_IMU || sm==null)return;
       if(activeSensor!=null && activeSensor.getType()==TYPE_HEAD_TRACKER){
        bindSensorLocked(null);
       }
      }
      notifyStatus();
     }
    };
   }
   sm.registerDynamicSensorCallback(dynamicCallback);
   dynamicRegistered=true;
  }catch(Throwable ignored){}
 }

 public synchronized void configure(Context ctx,int newMode){
  int m=Math.max(MODE_OFF,Math.min(MODE_PHONE_GYRO,newMode));
  if(m==mode && ((m==MODE_OFF && activeSensor==null) || (m!=MODE_OFF && activeSensor!=null)))return;
  stop();
  mode=m;
  if(m==MODE_OFF || ctx==null)return;
  sm=(SensorManager)ctx.getApplicationContext().getSystemService(Context.SENSOR_SERVICE);
  if(sm==null)return;
  ensureDynamicCallbackLocked();
  bindSensorLocked(null);
 }

 public synchronized void recenter(){
  hasZero=false;
  smoothYawDeg=0f;
  liveYawDeg=0f;
 }

 public synchronized void stop(){
  if(sm!=null && dynamicRegistered && dynamicCallback!=null){
   try{sm.unregisterDynamicSensorCallback(dynamicCallback);}catch(Throwable ignored){}
  }
  dynamicRegistered=false;
  if(sm!=null && activeSensor!=null){
   try{sm.unregisterListener(this);}catch(Throwable ignored){}
  }
  activeSensor=null;trackerActive=false;liveYawDeg=0f;activeSensorLabel="";hasZero=false;
 }

 @Override public void onSensorChanged(SensorEvent e){
  if(e==null || e.values==null || e.values.length<3)return;
  float rawYawDeg;
  if(e.sensor!=null && e.sensor.getType()==TYPE_HEAD_TRACKER){
   // TYPE_HEAD_TRACKER values[0..2] = Euler rotation vector (rx, ry, rz) in radians; rz is yaw
   rawYawDeg=(float)Math.toDegrees(e.values[2]);
  }else{
   SensorManager.getRotationMatrixFromVector(rotMat,e.values);
   SensorManager.getOrientation(rotMat,orient);
   // Android azimuth increases clockwise (turning right -> positive); negate so turning left = +yaw
   rawYawDeg=-(float)Math.toDegrees(orient[0]);
  }
  if(!hasZero){
   zeroYawDeg=rawYawDeg;
   hasZero=true;
   smoothYawDeg=0f;
   liveYawDeg=0f;
   return;
  }
  float rel=(float)SofaHrtf.wrapAz(rawYawDeg-zeroYawDeg);
  // Smooth 60Hz EMA with circular wrap so head motion feels liquid-smooth with ~15ms latency
  float diff=(float)SofaHrtf.wrapAz(rel-smoothYawDeg);
  smoothYawDeg=(float)SofaHrtf.wrapAz(smoothYawDeg+diff*0.32f);
  liveYawDeg=smoothYawDeg;
 }

 @Override public void onAccuracyChanged(Sensor sensor,int accuracy){}
}
