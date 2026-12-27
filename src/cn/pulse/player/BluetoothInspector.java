package cn.pulse.player;
import android.bluetooth.*;
import android.content.Context;
import java.lang.reflect.Method;
import java.util.List;

/**
 * Real-Time Bluetooth A2DP Codec & Bitrate Inspector:
 * Connects gracefully to Android BluetoothA2dp proxy (permission-safe on Android 12+) and reads
 * the active negotiated codec (LDAC 990/660/330k, LHDC, aptX Adaptive/HD, AAC, SBC, LC3),
 * sample rate, and bit depth so Bluetooth playback is completely transparent instead of guessing.
 */
public final class BluetoothInspector {
 public static final class CodecInfo {
  public static final CodecInfo UNKNOWN=new CodecInfo("","",0,0,"",false);
  public final String deviceName,codecName,qualityLabel;
  public final int sampleRateHz,bitDepth;
  public final boolean bandwidthStarved; // true when LDAC drops to 330k or codec is SBC / low-ceiling AAC

  CodecInfo(String deviceName,String codecName,int sampleRateHz,int bitDepth,String qualityLabel,boolean bandwidthStarved){
   this.deviceName=deviceName==null?"":deviceName;
   this.codecName=codecName==null?"":codecName;
   this.sampleRateHz=sampleRateHz;
   this.bitDepth=bitDepth;
   this.qualityLabel=qualityLabel==null?"":qualityLabel;
   this.bandwidthStarved=bandwidthStarved;
  }

  public boolean known(){return !codecName.isEmpty();}

  public String shortBadge(){
   if(!known())return "";
   StringBuilder b=new StringBuilder(codecName);
   if(!qualityLabel.isEmpty())b.append(" ").append(qualityLabel);
   if(sampleRateHz>0){
    b.append(" ");
    if(sampleRateHz%1000==0)b.append(sampleRateHz/1000).append("kHz");
    else b.append(String.format(java.util.Locale.US,"%.1fkHz",sampleRateHz/1000.0));
   }
   if(bitDepth>0)b.append("/").append(bitDepth).append("b");
   return b.toString();
  }

  public String detailLine(){
   if(!known())return "";
   StringBuilder b=new StringBuilder();
   if(!deviceName.isEmpty())b.append(deviceName).append(" · ");
   b.append(shortBadge());
   if(bandwidthStarved)b.append("（带宽受限/高频易滚降 · 已联动防闷补偿）");
   return b.toString();
  }
 }

 private static volatile CodecInfo latest=CodecInfo.UNKNOWN;
 private static volatile BluetoothA2dp proxy;
 private static volatile boolean attaching;

 public static CodecInfo current(){return latest;}
 public static boolean isBandwidthStarved(){return latest.bandwidthStarved;}

 public static void attach(final Context ctx){
  if(ctx==null || proxy!=null || attaching)return;
  try{
   BluetoothAdapter adapter=BluetoothAdapter.getDefaultAdapter();
   if(adapter==null || !adapter.isEnabled())return;
   attaching=true;
   adapter.getProfileProxy(ctx.getApplicationContext(),new BluetoothProfile.ServiceListener(){
    public void onServiceConnected(int profile,BluetoothProfile p){
     attaching=false;
     if(profile==BluetoothProfile.A2DP && p instanceof BluetoothA2dp){
      proxy=(BluetoothA2dp)p;
      refresh();
     }
    }
    public void onServiceDisconnected(int profile){
     attaching=false;
     if(profile==BluetoothProfile.A2DP){proxy=null;latest=CodecInfo.UNKNOWN;}
    }
   },BluetoothProfile.A2DP);
  }catch(Throwable ignored){attaching=false;}
 }

 public static void detach(){
  BluetoothA2dp p=proxy;proxy=null;attaching=false;latest=CodecInfo.UNKNOWN;
  if(p!=null){
   try{
    BluetoothAdapter a=BluetoothAdapter.getDefaultAdapter();
    if(a!=null)a.closeProfileProxy(BluetoothProfile.A2DP,p);
   }catch(Throwable ignored){}
  }
 }

 /** Refreshes active A2DP codec snapshot (safe to call on route changes or UI refresh; never throws). */
 public static CodecInfo refresh(){
  BluetoothA2dp p=proxy;
  if(p==null)return latest;
  try{
   BluetoothDevice dev=null;
   try{
    Method mActive=p.getClass().getMethod("getActiveDevice");
    Object r=mActive.invoke(p);
    if(r instanceof BluetoothDevice)dev=(BluetoothDevice)r;
   }catch(Throwable ignored){}
   if(dev==null){
    List<BluetoothDevice> list=p.getConnectedDevices();
    if(list!=null && !list.isEmpty())dev=list.get(0);
   }
   if(dev==null){latest=CodecInfo.UNKNOWN;return latest;}
   String devName="";
   try{devName=dev.getName();}catch(Throwable ignored){}
   Object status=null;
   try{
    Method mStatus=p.getClass().getMethod("getCodecStatus",BluetoothDevice.class);
    status=mStatus.invoke(p,dev);
   }catch(Throwable ignored){}
   if(status==null){
    try{
     Method mStatus0=p.getClass().getMethod("getCodecStatus");
     status=mStatus0.invoke(p);
    }catch(Throwable ignored){}
   }
   if(status==null){latest=new CodecInfo(devName,"",0,0,"",false);return latest;}
   Object cfg=status.getClass().getMethod("getCodecConfig").invoke(status);
   if(cfg==null){latest=new CodecInfo(devName,"",0,0,"",false);return latest;}

   int type=(Integer)cfg.getClass().getMethod("getCodecType").invoke(cfg);
   int srMask=(Integer)cfg.getClass().getMethod("getSampleRate").invoke(cfg);
   int bpsMask=(Integer)cfg.getClass().getMethod("getBitsPerSample").invoke(cfg);
   long sp1=0L;
   try{sp1=(Long)cfg.getClass().getMethod("getCodecSpecific1").invoke(cfg);}catch(Throwable ignored){}

   latest=decodeCodecConfig(devName,type,srMask,bpsMask,sp1);
   return latest;
  }catch(Throwable ignored){
   return latest;
  }
 }

 /** Pure unit-testable decoder mapping Android BluetoothCodecConfig constants to human-readable telemetry. */
 static CodecInfo decodeCodecConfig(String devName,int codecType,int sampleRateBits,int bitsMask,long spec1){
  String name;
  boolean starved=false;
  String qual="";
  switch(codecType){
   case 0: name="SBC"; starved=true; qual="低带宽"; break;
   case 1: name="AAC"; starved=true; qual="256k上限"; break;
   case 2: name="aptX"; break;
   case 3: name="aptX HD"; break;
   case 4:
    name="LDAC";
    int ldacMode=(int)(spec1%1000L);
    if(spec1==1000L || ldacMode==0){qual="990k 音质优先";}
    else if(spec1==1001L || ldacMode==1){qual="660k 标准";}
    else if(spec1==1002L || ldacMode==2){qual="330k 降级"; starved=true;}
    else if(spec1==1003L || ldacMode==3){qual="ABR 自适应";}
    break;
   case 5: name="LC3"; break;
   case 6: name="Opus"; break;
   case 7: case 8: case 9: case 10: name="LHDC"; break;
   case 11: case 12: name="aptX Adaptive"; break;
   default: name="A2DP #"+codecType; break;
  }
  int sr=0;
  if((sampleRateBits&0x01)!=0)sr=44100;
  else if((sampleRateBits&0x02)!=0)sr=48000;
  else if((sampleRateBits&0x04)!=0)sr=88200;
  else if((sampleRateBits&0x08)!=0)sr=96000;
  else if((sampleRateBits&0x10)!=0)sr=176400;
  else if((sampleRateBits&0x20)!=0)sr=192000;

  int bits=0;
  if((bitsMask&0x01)!=0)bits=16;
  else if((bitsMask&0x02)!=0)bits=24;
  else if((bitsMask&0x04)!=0)bits=32;

  return new CodecInfo(devName,name,sr,bits,qual,starved);
 }
}
