package cn.pulse.player;
import android.app.PendingIntent;
import android.content.*;
import android.hardware.usb.*;
import android.media.AudioFormat;
import java.util.*;

/**
 * 原生 USB Audio Class 1.0 / 2.0 硬件直驱引擎：
 * 不依赖手机厂商是否开放 Android 14 AudioMixerAttributes，直接通过 UsbManager 授权接管 USB 解码器，
 * 以 UAC 等时传输绕过整个 Android AudioFlinger 与 48kHz 系统重采样。
 */
public final class UsbDacDriver {
 public static final String ACTION_USB_PERMISSION="cn.pulse.player.USB_PERMISSION";
 private static final int[] STANDARD_RATES={44100,48000,88200,96000,176400,192000,352800,384000,705600,768000};
 private static volatile boolean nativeLoaded;
 static {
  try{System.loadLibrary("gmusic_uac");nativeLoaded=true;}catch(UnsatisfiedLinkError ignored){}
 }
 static boolean loadLibraryFile(String path){
  if(nativeLoaded)return true;
  try{System.load(path);nativeLoaded=true;return true;}catch(UnsatisfiedLinkError e){return false;}
 }
 public static boolean isNativeReady(){return nativeLoaded;}

 static native int nativeGetSpeed(int fd);
 static native int nativeClaim(int fd,int acIf,int asIf);
 static native int nativeSetAlt(int fd,int asIf,int alt);
 static native void nativeRelease(int fd,int acIf,int asIf);
 static native long nativeOpen(int fd,int epOut,int epFbIn,int sampleRate,int frameBytes,int maxPktBytes,int packetsPerSec,int fbBaseHz,int channels,boolean isFloat);
 static native int nativeWrite(long handle,byte[] data,int offsetBytes,int frames);
 static native void nativeSetPlaying(long handle,boolean play);
 static native void nativeFlush(long handle);
 static native long nativePlayedFrames(long handle);
 static native int nativeBufferedFrames(long handle);
 static native long nativeUnderruns(long handle);
 static native int nativeFeedbackRateX10(long handle);
 static native int nativeStatus(long handle);
 static native void nativeClose(long handle);

 public static final class AltProfile {
  public final int acInterface,asInterface,altSetting,uacVersion,channels,subframeBytes,bitResolution;
  public final boolean isFloat,epFreqControl,isRawDsd;
  public final int epOut,epFeedbackIn,maxPacketBytes,bInterval,terminalLink;
  public final int[] discreteRates;public final int minRate,maxRate;
  AltProfile(int acIf,int asIf,int alt,int uacVer,int ch,int subBytes,int bitRes,boolean flt,boolean epFreq,int epOut,int epFb,int maxPkt,int interval,int termLink,int[] discrete,int minR,int maxR,boolean rawDsd){
   this.acInterface=acIf;this.asInterface=asIf;this.altSetting=alt;this.uacVersion=uacVer;this.channels=ch;
   this.subframeBytes=subBytes;this.bitResolution=bitRes;this.isFloat=flt;this.epFreqControl=epFreq;this.isRawDsd=rawDsd;
   this.epOut=epOut;this.epFeedbackIn=epFb;this.maxPacketBytes=maxPkt;this.bInterval=interval;this.terminalLink=termLink;
   this.discreteRates=discrete==null?new int[0]:discrete;this.minRate=minR;this.maxRate=maxR;
  }
  public int pcmEncoding(){
   if(isRawDsd)return AudioFormat.ENCODING_PCM_32BIT;
   if(isFloat && subframeBytes==4)return AudioFormat.ENCODING_PCM_FLOAT;
   if(subframeBytes==2)return AudioFormat.ENCODING_PCM_16BIT;
   if(subframeBytes==3)return AudioFormat.ENCODING_PCM_24BIT_PACKED;
   if(subframeBytes==4)return AudioFormat.ENCODING_PCM_32BIT;
   return AudioFormat.ENCODING_INVALID;
  }
 }

 public static final class ParsedDac {
  public final int acInterface,uacVersion,featureUnitId;
  public final boolean featureHasMute,featureHasMasterVol;
  public final Map<Integer,Integer> terminalClockMap; // terminalId -> clockId (or selectorId)
  public final List<Integer> clockSources;
  public final int clockSelectorId;public final int[] clockSelectorPins;
  public final List<AltProfile> profiles;
  ParsedDac(int acIf,int uacVer,int fuId,boolean fuMute,boolean fuVol,Map<Integer,Integer> termClocks,List<Integer> clocks,int selId,int[] selPins,List<AltProfile> profiles){
   this.acInterface=acIf;this.uacVersion=uacVer;this.featureUnitId=fuId;this.featureHasMute=fuMute;this.featureHasMasterVol=fuVol;
   this.terminalClockMap=termClocks;this.clockSources=clocks;this.clockSelectorId=selId;this.clockSelectorPins=selPins;this.profiles=profiles;
  }
  public boolean hasRawDsd(){
   for(AltProfile p:profiles)if(p.isRawDsd)return true;
   return false;
  }
 }

 private static int u16(byte[] b,int p){return (b[p]&255)|((b[p+1]&255)<<8);}
 private static int u24(byte[] b,int p){return (b[p]&255)|((b[p+1]&255)<<8)|((b[p+2]&255)<<16);}
 private static int i32(byte[] b,int p){return (b[p]&255)|((b[p+1]&255)<<8)|((b[p+2]&255)<<16)|((b[p+3]&255)<<24);}

 /** Parses raw USB descriptors for both UAC 1.0 and UAC 2.0 playback interfaces (including UAC2 Native Raw DSD). */
 public static ParsedDac parseDescriptors(byte[] raw){
  if(raw==null || raw.length<18)return null;
  int acIf=-1,acVer=1,fuId=-1,selId=-1;boolean fuMute=false,fuVol=false;
  int[] selPins=new int[0];
  Map<Integer,Integer> termClocks=new HashMap<>();
  Set<Integer> usbStreamingTerms=new HashSet<>();
  List<Integer> clocks=new ArrayList<>();
  List<AltProfile> profiles=new ArrayList<>();

  int curClass=-1,curSub=-1,curProto=0,curIf=-1,curAlt=0;
  int asTermLink=-1,asChannels=2,asSubBytes=0,asBitRes=0,asMinRate=0,asMaxRate=0;
  boolean asFloat=false,asValidFormat=false,asRawDsd=false,epFreqCtrl=true;
  int[] asDiscrete=new int[0];
  int epOut=0,epFb=0,maxPkt=0,interval=1,lastEpDirOut=-1;

  for(int pos=0;pos+2<=raw.length;){
   int len=raw[pos]&255,type=raw[pos+1]&255;
   if(len<2 || pos+len>raw.length)break;
   if(type==0x04 && len>=9){
    if(curClass==1 && curSub==2 && curAlt>0 && epOut>0 && asValidFormat && asSubBytes>=2 && asSubBytes<=4 && acIf>=0){
     profiles.add(new AltProfile(acIf,curIf,curAlt,curProto==0x20?2:1,asChannels,asSubBytes,asBitRes,asFloat,epFreqCtrl,epOut,epFb,maxPkt,interval,asTermLink,asDiscrete,asMinRate,asMaxRate,asRawDsd));
    }
    curIf=raw[pos+2]&255;curAlt=raw[pos+3]&255;curClass=raw[pos+5]&255;curSub=raw[pos+6]&255;curProto=raw[pos+7]&255;
    asTermLink=-1;asChannels=2;asSubBytes=0;asBitRes=0;asMinRate=0;asMaxRate=0;asFloat=false;asValidFormat=false;asRawDsd=false;epFreqCtrl=true;asDiscrete=new int[0];
    epOut=0;epFb=0;maxPkt=0;interval=1;lastEpDirOut=-1;
    if(curClass==1 && curSub==1 && acIf<0){acIf=curIf;acVer=curProto==0x20?2:1;}
   }else if(curClass==1 && curSub==1 && type==0x24 && len>=4){
    int sub=raw[pos+2]&255;
    if(curProto==0x20){
     if(sub==0x0a && len>=6){clocks.add(raw[pos+3]&255);}
     else if(sub==0x0b && len>=5){selId=raw[pos+3]&255;int n=raw[pos+4]&255;if(pos+5+n<=pos+len){selPins=new int[n];for(int i=0;i<n;i++)selPins[i]=raw[pos+5+i]&255;}}
     else if(sub==0x02 && len>=9){int tid=raw[pos+3]&255,tt=u16(raw,pos+4),cid=raw[pos+7]&255;termClocks.put(tid,cid);if(tt==0x0101)usbStreamingTerms.add(tid);}
     else if(sub==0x06 && len>=9){int uid=raw[pos+3]&255,src=raw[pos+4]&255;if(fuId<0 || usbStreamingTerms.contains(src)){int ctl=i32(raw,pos+5);fuId=uid;fuMute=(ctl&0x03)!=0;fuVol=(ctl&0x0c)==0x0c;}}
    }else{
     if(sub==0x02 && len>=8){int tid=raw[pos+3]&255,tt=u16(raw,pos+4);if(tt==0x0101)usbStreamingTerms.add(tid);}
     else if(sub==0x06 && len>=7){int uid=raw[pos+3]&255,src=raw[pos+4]&255,csz=raw[pos+5]&255;if(csz>=1 && pos+6+csz<=pos+len && (fuId<0 || usbStreamingTerms.contains(src))){int ctl=raw[pos+6]&255;fuId=uid;fuMute=(ctl&1)!=0;fuVol=(ctl&2)!=0;}}
    }
   }else if(curClass==1 && curSub==2 && curAlt>0){
    if(type==0x24 && len>=4){
     int sub=raw[pos+2]&255;
     if(sub==0x01){
      if(curProto==0x20 && len>=11){
       asTermLink=raw[pos+3]&255;int fmtType=raw[pos+5]&255,bmFmt=i32(raw,pos+6);asChannels=Math.max(1,raw[pos+10]&255);
       boolean pcmOk=(fmtType==1) && ((bmFmt&1)!=0 || (bmFmt&4)!=0);
       // UAC 2.0 Native Raw DSD (XMOS / Savitech / CS43131 / AKM / ESS standard): bFormatType=1, bmFormats bit 31 (RAW_DATA)
       boolean rawDsdOk=(fmtType==1) && ((bmFmt&0x80000000)!=0) && (bmFmt&1)==0;
       asValidFormat=pcmOk || rawDsdOk;
       asRawDsd=rawDsdOk;
       asFloat=pcmOk && (bmFmt&1)==0 && (bmFmt&4)!=0;
      }else if(curProto!=0x20 && len>=7){
       asTermLink=raw[pos+3]&255;int wTag=u16(raw,pos+5);
       asValidFormat=(wTag==0x0001 || wTag==0x0003);asFloat=(wTag==0x0003);asRawDsd=false;
      }
     }else if(sub==0x02 && len>=6 && (raw[pos+3]&255)==0x01){
      if(curProto==0x20){
       asSubBytes=raw[pos+4]&255;asBitRes=raw[pos+5]&255;
      }else if(len>=8){
       asChannels=Math.max(1,raw[pos+4]&255);asSubBytes=raw[pos+5]&255;asBitRes=raw[pos+6]&255;
       int freqType=raw[pos+7]&255;
       if(freqType==0 && len>=14){asMinRate=u24(raw,pos+8);asMaxRate=u24(raw,pos+11);}
       else if(freqType>0 && pos+8+freqType*3<=pos+len){asDiscrete=new int[freqType];for(int i=0;i<freqType;i++)asDiscrete[i]=u24(raw,pos+8+i*3);}
      }
     }
    }else if(type==0x05 && len>=7){
     int addr=raw[pos+2]&255,attr=raw[pos+3]&255,rawMax=u16(raw,pos+4),bInt=raw[pos+6]&255;
     if((attr&0x03)==0x01){
      int mult=((rawMax>>>11)&0x03)+1,pkt=(rawMax&0x07ff)*mult;
      if((addr&0x80)==0){epOut=addr;maxPkt=pkt;interval=Math.max(1,bInt);lastEpDirOut=1;}
      else{epFb=addr;lastEpDirOut=0;}
     }else lastEpDirOut=-1;
    }else if(type==0x25 && len>=4 && (raw[pos+2]&255)==0x01 && lastEpDirOut==1 && curProto!=0x20){
     epFreqCtrl=(raw[pos+3]&0x01)!=0;
    }
   }
   pos+=len;
  }
  if(curClass==1 && curSub==2 && curAlt>0 && epOut>0 && asValidFormat && asSubBytes>=2 && asSubBytes<=4 && acIf>=0){
   profiles.add(new AltProfile(acIf,curIf,curAlt,curProto==0x20?2:1,asChannels,asSubBytes,asBitRes,asFloat,epFreqCtrl,epOut,epFb,maxPkt,interval,asTermLink,asDiscrete,asMinRate,asMaxRate,asRawDsd));
  }
  return profiles.isEmpty()?null:new ParsedDac(acIf,acVer,fuId,fuMute,fuVol,termClocks,clocks,selId,selPins,profiles);
 }

 public static UsbDevice findDac(UsbManager usb){
  if(usb==null)return null;
  for(UsbDevice d:usb.getDeviceList().values())if(isPlaybackDac(d))return d;
  return null;
 }
 public static boolean isPlaybackDac(UsbDevice d){
  if(d==null)return false;
  for(int i=0;i<d.getInterfaceCount();i++){
   UsbInterface intf=d.getInterface(i);
   if(intf.getInterfaceClass()==UsbConstants.USB_CLASS_AUDIO && intf.getInterfaceSubclass()==2){
    for(int e=0;e<intf.getEndpointCount();e++){
     UsbEndpoint ep=intf.getEndpoint(e);
     if(ep.getType()==UsbConstants.USB_ENDPOINT_XFER_ISOC && ep.getDirection()==UsbConstants.USB_DIR_OUT)return true;
    }
   }
  }
  return false;
 }
 public static String productLabel(UsbDevice d){
  if(d==null)return "";
  String p=d.getProductName();if(p!=null && !p.trim().isEmpty())return p.trim();
  String m=d.getManufacturerName();if(m!=null && !m.trim().isEmpty())return m.trim()+" USB DAC";
  return String.format(Locale.US,"USB DAC %04x:%04x",d.getVendorId(),d.getProductId());
 }
 public static boolean hasPermission(Context c){
  UsbManager usb=(UsbManager)c.getSystemService(Context.USB_SERVICE);UsbDevice d=findDac(usb);
  return d!=null && usb.hasPermission(d);
 }
 public static boolean requestPermission(Context c){
  UsbManager usb=(UsbManager)c.getSystemService(Context.USB_SERVICE);UsbDevice d=findDac(usb);
  if(d==null)return false;if(usb.hasPermission(d))return true;
  Intent i=new Intent(ACTION_USB_PERMISSION).setPackage(c.getPackageName());
  int flags=PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_MUTABLE;
  usb.requestPermission(d,PendingIntent.getBroadcast(c,0,i,flags));
  return false;
 }

 public static final class Session {
  public final UsbDevice device;public final AltProfile profile;public final int sampleRate,channels,encoding,frameBytes,dsdRateHz;
  public final boolean isRawDsd;
  public final String summary;
  private final UsbDeviceConnection conn;private final int fd;private long handle;private boolean closed;
  // Native stream memory is freed by nativeClose; readers hold rd so close() cannot free it mid-call (lock order: monitor -> rw).
  private final java.util.concurrent.locks.ReentrantReadWriteLock rw=new java.util.concurrent.locks.ReentrantReadWriteLock();
  private final java.util.concurrent.locks.Lock rd=rw.readLock(),wr=rw.writeLock();
  private final int hwVolWIndex,hwMinQ8,hwMaxQ8,hwResQ8,hwMuteMode;
  private final boolean hwVolSupported,hwVolMaster;
  private final Object ctrlLock=new Object();
  private int lastHwQ8=Integer.MIN_VALUE;
  private Boolean lastHwMuted;
  private int hwVolFailStreak=0;
  private volatile boolean hwVolActive;
  private volatile float lastSwGain=1f;
  Session(UsbDevice dev,UsbDeviceConnection conn,int fd,AltProfile prof,int rate,long handle,String summary,FeatureVol fv,int dsdRateHz){
   this.device=dev;this.conn=conn;this.fd=fd;this.profile=prof;this.sampleRate=rate;this.channels=prof.channels;
   this.encoding=prof.pcmEncoding();this.frameBytes=prof.channels*prof.subframeBytes;this.handle=handle;this.summary=summary;
   this.isRawDsd=prof.isRawDsd;this.dsdRateHz=dsdRateHz;
   this.hwVolSupported=fv!=null && fv.supported;
   this.hwVolWIndex=fv==null?0:fv.wIndex;
   this.hwVolMaster=fv==null || fv.master;
   this.hwMuteMode=fv==null?-1:fv.muteMode;
    this.hwMinQ8=fv==null?0:fv.minQ8;
    this.hwMaxQ8=fv==null?0:fv.maxQ8;
    this.hwResQ8=fv==null?0:fv.resQ8;
    this.lastHwQ8=fv==null?Integer.MIN_VALUE:fv.initQ8;
    this.lastHwMuted=fv==null?null:fv.initMuted;
    this.hwVolActive=fv!=null && fv.initHwActive;
    this.lastSwGain=fv==null?1f:fv.initSwGain;
   }
   public boolean hardwareVolumeSupported(){return hwVolSupported;}
   public boolean hardwareVolumeActive(){return hwVolSupported && hwVolActive;}
   public float softwareGain(){return lastSwGain;}
   /** Applies target UAC volume percent via DAC chip Feature Unit hardware gain when enabled, returning residual PCM software gain (1.0f when fully handled in hardware). */
   public float applyVolume(int percent,boolean useHwVol){
    int p=Math.max(0,Math.min(100,percent));
    rd.lock();
    try{
     synchronized(ctrlLock){
      if(closed || !hwVolSupported || hwVolFailStreak>=3){
       hwVolActive=false;
       lastSwGain=UsbExclusive.uacGain(p);
       return lastSwGain;
      }
      if(!useHwVol){
       int unity=Math.min(0,hwMaxQ8);
       if(shouldWriteVolume(lastHwQ8,unity)){
        if(writeFeatureVolume(conn,hwVolWIndex,hwVolMaster,unity)){lastHwQ8=unity;hwVolFailStreak=0;}
        else hwVolFailStreak++;
       }
       if(shouldWriteMute(hwMuteMode>=0,lastHwMuted,false)){
        if(writeFeatureMute(conn,hwVolWIndex,false,hwMuteMode))lastHwMuted=Boolean.FALSE;
       }
       hwVolActive=false;
       lastSwGain=UsbExclusive.uacGain(p);
       return lastSwGain;
      }
      double targetDb=p<=0?-96.0:(p>=100?0.0:(p-100)*0.50);
      float[] calc=computeHwAndSwGain(targetDb,hwMinQ8,hwMaxQ8,hwResQ8);
      int q8=Math.round(calc[0]);
      float sw=calc[1];
      boolean ok=true;
      if(shouldWriteVolume(lastHwQ8,q8)){
       ok=writeFeatureVolume(conn,hwVolWIndex,hwVolMaster,q8);
       if(ok){lastHwQ8=q8;hwVolFailStreak=0;}
       else{lastHwQ8=Integer.MIN_VALUE;hwVolFailStreak++;}
      }
      boolean wantMute=p<=0;
      if(ok && shouldWriteMute(hwMuteMode>=0,lastHwMuted,wantMute)){
       if(writeFeatureMute(conn,hwVolWIndex,wantMute,hwMuteMode))lastHwMuted=wantMute;
      }
      if(ok){
       hwVolActive=true;
       lastSwGain=sw;
       return sw;
      }
      hwVolActive=false;
      lastSwGain=UsbExclusive.uacGain(p);
      return lastSwGain;
     }
    }finally{rd.unlock();}
   }
   public synchronized boolean matches(int wantRate,int wantBits){
    return matches(wantRate,wantBits,false);
   }
   public synchronized boolean matches(int wantRate,int wantBits,boolean wantRawDsd){
    rd.lock();try{if(closed || handle==0 || nativeStatus(handle)<0)return false;}finally{rd.unlock();}
    if(isRawDsd!=wantRawDsd)return false;
    if(wantRate>0 && sampleRate!=wantRate)return false;
    int need=wantBits>16?24:16;
    return profile.bitResolution>=need;
   }
   public int writeFrames(byte[] pcm,int offsetBytes,int frames){rd.lock();try{long h=handle;return closed||h==0?-1:nativeWrite(h,pcm,offsetBytes,frames);}finally{rd.unlock();}}
   public void setPlaying(boolean play){rd.lock();try{long h=handle;if(!closed && h!=0)nativeSetPlaying(h,play);}finally{rd.unlock();}}
   public void flush(){rd.lock();try{long h=handle;if(!closed && h!=0)nativeFlush(h);}finally{rd.unlock();}}
   public long playedFrames(){rd.lock();try{long h=handle;return closed||h==0?0L:nativePlayedFrames(h);}finally{rd.unlock();}}
   public int bufferedFrames(){rd.lock();try{long h=handle;return closed||h==0?0:nativeBufferedFrames(h);}finally{rd.unlock();}}
   public long underruns(){rd.lock();try{long h=handle;return closed||h==0?0L:nativeUnderruns(h);}finally{rd.unlock();}}
   public int feedbackRateX10(){rd.lock();try{long h=handle;return closed||h==0?0:nativeFeedbackRateX10(h);}finally{rd.unlock();}}
   public boolean healthy(){rd.lock();try{long h=handle;return !closed && h!=0 && nativeStatus(h)>=0;}finally{rd.unlock();}}
   public synchronized void close(boolean releaseToAndroid){
    if(closed)return;
    wr.lock();try{closed=true;long h=handle;handle=0;if(h!=0)nativeClose(h);}finally{wr.unlock();}
    if(releaseToAndroid)nativeRelease(fd,profile.acInterface,profile.asInterface);
    try{conn.close();}catch(Exception ignored){}
   }
  }

  static boolean shouldWriteVolume(int prevQ8,int nextQ8){
   return prevQ8!=nextQ8;
  }
  static boolean shouldWriteMute(boolean hasMute,Boolean prevMuted,boolean wantMute){
   return hasMute && (prevMuted==null || prevMuted.booleanValue()!=wantMute);
  }

  static final class FeatureVol {
   final boolean supported,master,initHwActive;
   final int muteMode; // -1=none, 0=master(0x0100), 1=channels(0x0101+0x0102)
   final int wIndex,minQ8,maxQ8,resQ8,initQ8;
   final float initSwGain;
   final Boolean initMuted;
   FeatureVol(boolean supported,boolean master,int muteMode,int wIndex,int minQ8,int maxQ8,int resQ8,int initQ8,boolean initHwActive,float initSwGain,Boolean initMuted){
    this.supported=supported;this.master=master;this.muteMode=muteMode;
    this.wIndex=wIndex;this.minQ8=minQ8;this.maxQ8=maxQ8;this.resQ8=resQ8;
    this.initQ8=initQ8;this.initHwActive=initHwActive;this.initSwGain=initSwGain;this.initMuted=initMuted;
   }
  }

  /** Pure helper computing quantized DAC hardware Q8.8 dB target and residual linear PCM software gain (1.0f = full bit depth). */
  static float[] computeHwAndSwGain(double targetDb,int minQ8,int maxQ8,int resQ8){
   if(targetDb<=-95.5)return new float[]{minQ8,0f};
   int capMaxQ8=Math.min(0,maxQ8);
   if(capMaxQ8<=minQ8)return new float[]{capMaxQ8,(float)Math.max(0.0,Math.min(1.0,Math.pow(10.0,targetDb/20.0)))};
   int wantQ8=(int)Math.round(targetDb*256.0);
   int clamped=Math.max(minQ8,Math.min(capMaxQ8,wantQ8));
   if(resQ8>1){
    int steps=(clamped-minQ8+resQ8/2)/resQ8;
    clamped=Math.max(minQ8,Math.min(capMaxQ8,minQ8+steps*resQ8));
   }
   double hwDb=clamped/256.0;
   double remDb=targetDb-hwDb;
   float swGain=remDb>=-0.05?1.0f:(float)Math.max(0.0,Math.min(1.0,Math.pow(10.0,remDb/20.0)));
   return new float[]{clamped,swGain};
  }

  private static int probeMuteMode(UsbDeviceConnection conn,int wIndex){
   byte[] v={0};
   if(conn.controlTransfer(0x21,0x01,0x0100,wIndex,v,1,200)>=1)return 0;
   int r1=conn.controlTransfer(0x21,0x01,0x0101,wIndex,v,1,150);
   int r2=conn.controlTransfer(0x21,0x01,0x0102,wIndex,v,1,150);
   return (r1>=1 && r2>=1)?1:-1;
  }

  private static boolean writeFeatureMute(UsbDeviceConnection conn,int wIndex,boolean mute,int muteMode){
   if(muteMode<0)return false;
   byte[] v={(byte)(mute?1:0)};
   if(muteMode==0)return conn.controlTransfer(0x21,0x01,0x0100,wIndex,v,1,200)>=1;
   int r1=conn.controlTransfer(0x21,0x01,0x0101,wIndex,v,1,150);
   int r2=conn.controlTransfer(0x21,0x01,0x0102,wIndex,v,1,150);
   return r1>=1 && r2>=1;
  }

  private static boolean writeFeatureVolume(UsbDeviceConnection conn,int wIndex,boolean master,int q8){
   byte[] vol={(byte)(q8&255),(byte)((q8>>>8)&255)};
   if(master)return conn.controlTransfer(0x21,0x01,0x0200,wIndex,vol,2,250)>=2;
   int r1=conn.controlTransfer(0x21,0x01,0x0201,wIndex,vol,2,200);
   int r2=conn.controlTransfer(0x21,0x01,0x0202,wIndex,vol,2,200);
   return r1>=2 && r2>=2;
  }

  private static TreeSet<Integer> queryClockRatesUac2(UsbDeviceConnection conn,int acIf,int clockId){
   TreeSet<Integer> out=new TreeSet<>();
   byte[] buf=new byte[258];
   int n=conn.controlTransfer(0xa1,0x02,0x0100,(clockId<<8)|acIf,buf,buf.length,800);
   if(n>=14){
    int count=u16(buf,0);
    for(int i=0;i<count && 2+(i+1)*12<=n;i++){
     int p=2+i*12,min=i32(buf,p),max=i32(buf,p+4),res=i32(buf,p+8);
     if(min>0 && (min==max || res<=0))out.add(min);
     else if(min>0 && max>=min){for(int std:STANDARD_RATES)if(std>=min && std<=max && (res<=0 || (std-min)%res==0))out.add(std);}
    }
   }
   if(out.isEmpty()){
    byte[] cur=new byte[4];
    if(conn.controlTransfer(0xa1,0x01,0x0100,(clockId<<8)|acIf,cur,4,500)==4){int r=i32(cur,0);if(r>=8000 && r<=768000)out.add(r);}
    for(int std:new int[]{44100,48000,88200,96000,192000})out.add(std);
   }
   return out;
  }

  private static TreeSet<Integer> profileRates(UsbDeviceConnection conn,ParsedDac dac,AltProfile p,Map<Integer,TreeSet<Integer>> clockCache){
   if(p.uacVersion==1){
    TreeSet<Integer> r=new TreeSet<>();
    for(int d:p.discreteRates)if(d>0)r.add(d);
    if(r.isEmpty() && p.minRate>0 && p.maxRate>=p.minRate){for(int std:STANDARD_RATES)if(std>=p.minRate && std<=p.maxRate)r.add(std);}
    if(r.isEmpty()){r.add(44100);r.add(48000);}
    return r;
   }
   TreeSet<Integer> all=new TreeSet<>();
   List<Integer> cids=candidateClocks(dac,p);
   for(int cid:cids){
    TreeSet<Integer> cr=clockCache.get(cid);
    if(cr==null){cr=queryClockRatesUac2(conn,dac.acInterface,cid);clockCache.put(cid,cr);}
    all.addAll(cr);
   }
   if(all.isEmpty()){all.add(44100);all.add(48000);}
   return all;
  }

  private static List<Integer> candidateClocks(ParsedDac dac,AltProfile p){
   List<Integer> cids=new ArrayList<>();
   Integer linked=dac.terminalClockMap.get(p.terminalLink);
   if(linked!=null){
    if(linked==dac.clockSelectorId && dac.clockSelectorPins.length>0){for(int pin:dac.clockSelectorPins)cids.add(pin);}
    else cids.add(linked);
   }
   for(int c:dac.clockSources)if(!cids.contains(c))cids.add(c);
   return cids;
  }

  private static FeatureVol initFeatureVolValue(UsbDeviceConnection conn,int wIndex,boolean master,int muteMode,int minQ8,int maxQ8,int resQ8,int initVolPct,boolean useHwVol){
   int p=Math.max(0,Math.min(100,initVolPct));
   Boolean muted=muteMode>=0?Boolean.FALSE:null;
   if(!useHwVol){
    int unity=Math.min(0,maxQ8);
    boolean ok=writeFeatureVolume(conn,wIndex,master,unity);
    return new FeatureVol(true,master,muteMode,wIndex,minQ8,maxQ8,resQ8,ok?unity:Integer.MIN_VALUE,false,UsbExclusive.uacGain(p),muted);
   }
   double targetDb=p<=0?-96.0:(p>=100?0.0:(p-100)*0.50);
   float[] calc=computeHwAndSwGain(targetDb,minQ8,maxQ8,resQ8);
   int q8=Math.round(calc[0]);
   float sw=calc[1];
   boolean ok=writeFeatureVolume(conn,wIndex,master,q8);
   if(ok && p<=0 && muteMode>=0 && writeFeatureMute(conn,wIndex,true,muteMode))muted=Boolean.TRUE;
   return new FeatureVol(true,master,muteMode,wIndex,minQ8,maxQ8,resQ8,ok?q8:Integer.MIN_VALUE,ok,ok?sw:UsbExclusive.uacGain(p),muted);
  }

  private static FeatureVol probeAndInitFeatureUnit(UsbDeviceConnection conn,ParsedDac dac,int initVolPct,boolean useHwVol){
   float swFallback=UsbExclusive.uacGain(Math.max(0,Math.min(100,initVolPct)));
   if(dac.featureUnitId<0)return new FeatureVol(false,true,-1,0,0,0,0,Integer.MIN_VALUE,false,swFallback,null);
   int wIndex=(dac.featureUnitId<<8)|dac.acInterface;
   int muteMode=dac.featureHasMute?probeMuteMode(conn,wIndex):-1;
   int[] selectors=dac.featureHasMasterVol?new int[]{0x0200,0x0201}:new int[]{0x0201,0x0200};
   for(int sel:selectors){
    boolean master=(sel==0x0200);
    if(dac.uacVersion==2){
     byte[] range=new byte[16];
     int n=conn.controlTransfer(0xa1,0x02,sel,wIndex,range,range.length,300);
     if(n>=8){
      int minQ8=(short)u16(range,2),maxQ8=(short)u16(range,4),resQ8=u16(range,6);
      if(maxQ8>minQ8 && (maxQ8-minQ8)>=256){
       return initFeatureVolValue(conn,wIndex,master,muteMode,minQ8,maxQ8,resQ8,initVolPct,useHwVol);
      }
     }
    }else{
     byte[] minB=new byte[2],maxB=new byte[2],resB=new byte[2];
     if(conn.controlTransfer(0xa1,0x82,sel,wIndex,minB,2,250)==2 && conn.controlTransfer(0xa1,0x83,sel,wIndex,maxB,2,250)==2){
      int minQ8=(short)u16(minB,0),maxQ8=(short)u16(maxB,0);
      int resQ8=conn.controlTransfer(0xa1,0x84,sel,wIndex,resB,2,200)==2?u16(resB,0):0;
      if(maxQ8>minQ8 && (maxQ8-minQ8)>=256){
       return initFeatureVolValue(conn,wIndex,master,muteMode,minQ8,maxQ8,resQ8,initVolPct,useHwVol);
      }
     }
    }
   }
   return new FeatureVol(false,true,muteMode,wIndex,0,0,0,Integer.MIN_VALUE,false,swFallback,muteMode>=0?Boolean.FALSE:null);
  }

  private static boolean programClockAndAlt(UsbDeviceConnection conn,int fd,ParsedDac dac,AltProfile p,int rate,Map<Integer,TreeSet<Integer>> clockCache){
   if(p.uacVersion==2){
    nativeSetAlt(fd,p.asInterface,0);
    int chosenClock=-1;
    for(int cid:candidateClocks(dac,p)){
     TreeSet<Integer> cr=clockCache.get(cid);
     if(cr!=null && cr.contains(rate)){chosenClock=cid;break;}
    }
    if(chosenClock<0 && !dac.clockSources.isEmpty())chosenClock=dac.clockSources.get(0);
    if(dac.clockSelectorId>=0 && chosenClock>=0){
     for(int i=0;i<dac.clockSelectorPins.length;i++){
      if(dac.clockSelectorPins[i]==chosenClock){
       byte[] pin={(byte)(i+1)};
       conn.controlTransfer(0x21,0x01,0x0100,(dac.clockSelectorId<<8)|dac.acInterface,pin,1,400);
       break;
      }
     }
    }
    if(chosenClock>=0){
     byte[] freq={(byte)(rate&255),(byte)((rate>>>8)&255),(byte)((rate>>>16)&255),(byte)((rate>>>24)&255)};
     conn.controlTransfer(0x21,0x01,0x0100,(chosenClock<<8)|dac.acInterface,freq,4,600);
    }
    if(nativeSetAlt(fd,p.asInterface,p.altSetting)<0)return false;
    if(chosenClock>=0){
     byte[] freq={(byte)(rate&255),(byte)((rate>>>8)&255),(byte)((rate>>>16)&255),(byte)((rate>>>24)&255)};
     conn.controlTransfer(0x21,0x01,0x0100,(chosenClock<<8)|dac.acInterface,freq,4,400);
    }
    return true;
   }else{
    if(nativeSetAlt(fd,p.asInterface,p.altSetting)<0)return false;
    if(p.epFreqControl || p.discreteRates.length!=1){
     byte[] freq={(byte)(rate&255),(byte)((rate>>>8)&255),(byte)((rate>>>16)&255)};
     conn.controlTransfer(0x22,0x01,0x0100,p.epOut,freq,3,600);
    }
    return true;
   }
  }

  static int scoreCandidate(int rate,int bitRes,int subBytes,boolean isFloat,int channels,int wantRate,int wantBits){
   int s=0;
   if(wantRate>0){
    if(rate==wantRate)s+=2000000;
    else if(rate>wantRate && rate%wantRate==0)s+=1200000-Math.min(400000,rate/10);
    else if(rate>wantRate)s+=600000-Math.min(400000,(rate-wantRate)/2);
    else s-=Math.min(800000,(wantRate-rate)/2);
   }else if(rate==48000 || rate==44100)s+=100000;
   // Prefer 24/32-bit integer slots on USB DACs: lossless for both 16-bit (zero-padded LSBs + attenuation headroom) and 24-bit Hi-Res!
   if(isFloat)s+=200;
   else if(bitRes==24 && subBytes==3)s+=(wantBits>24?650:750);
   else if(bitRes>=24 && subBytes==4)s+=740;
   else if(bitRes==16 && subBytes==2)s+=(wantBits<=16?680:250);
   if(channels==2)s+=100;
   return s;
  }

  /** Resolves the ideal integer-multiple target sample rate when user enables 2x/4x software oversampling (caps at 192kHz). */
  static int desiredOutputRate(int sourceRate,int oversampleMode){
   if(sourceRate<=0 || oversampleMode<=0)return sourceRate;
   int mult=oversampleMode==2?4:2;
   int target=sourceRate*mult;
   while(target>192000 && mult>1){mult/=2;target=sourceRate*mult;}
   return target;
  }

  /** Opens a direct hardware UAC 1.0 / 2.0 bit-perfect session for the target sample rate & bit depth. */
  public static Session openSession(Context context,int wantRate,int wantBits,String[] statusOut){
   return openSession(context,wantRate,wantBits,UsbExclusive.oversampleMode(context),statusOut);
  }
  public static Session openSession(Context context,int wantRate,int wantBits,int oversampleMode,String[] statusOut){
   if(!nativeLoaded){if(statusOut!=null)statusOut[0]="原生 UAC 驱动模块未加载";return null;}
   UsbManager usb=(UsbManager)context.getSystemService(Context.USB_SERVICE);
   UsbDevice dev=findDac(usb);
   if(dev==null){if(statusOut!=null)statusOut[0]="未检测到 USB 解码器 / 小尾巴";return null;}
   if(!usb.hasPermission(dev)){
    requestPermission(context);
    if(statusOut!=null)statusOut[0]="请在弹出的系统窗口点击「确定」，授权访问 "+productLabel(dev);
    return null;
   }
   UsbDeviceConnection conn=usb.openDevice(dev);
   if(conn==null){if(statusOut!=null)statusOut[0]="无法打开 USB 设备连接";return null;}
   int fd=conn.getFileDescriptor();
   boolean ok=false;int claimedAc=-1,claimedAs=-1;
   try{
    ParsedDac dac=parseDescriptors(conn.getRawDescriptors());
    if(dac==null || dac.profiles.isEmpty()){if(statusOut!=null)statusOut[0]="未识别到标准 UAC 音频输出接口";return null;}
    claimedAc=dac.acInterface;claimedAs=dac.profiles.get(0).asInterface;
    if(nativeClaim(fd,claimedAc,claimedAs)<0){if(statusOut!=null)statusOut[0]="无法接管 USB 音频接口，请重插小尾巴重试";return null;}
    Map<Integer,TreeSet<Integer>> clockCache=new HashMap<>();
    int targetRate=desiredOutputRate(wantRate,oversampleMode);
    int targetBits=oversampleMode>0?Math.max(24,wantBits):wantBits;
    AltProfile bestProf=null;int bestRate=0,bestScore=Integer.MIN_VALUE;
    for(AltProfile p:dac.profiles){
     if(p.asInterface!=claimedAs || p.isRawDsd)continue;
     for(int r:profileRates(conn,dac,p,clockCache)){
      // When oversampling is requested, strictly prefer exact integer multiples of sourceRate (never 44.1k->48k cross-family!)
      int sc=scoreCandidate(r,p.bitResolution,p.subframeBytes,p.isFloat,p.channels,targetRate,targetBits);
      if(wantRate>0 && oversampleMode>0 && r>=wantRate && r%wantRate==0)sc+=400000;
      if(sc>bestScore){bestScore=sc;bestProf=p;bestRate=r;}
     }
    }
    if(bestProf==null || bestRate<=0){if(statusOut!=null)statusOut[0]="USB 解码器没有匹配的采样率档位";return null;}
    if(!programClockAndAlt(conn,fd,dac,bestProf,bestRate,clockCache)){if(statusOut!=null)statusOut[0]="切换 USB 解码器采样率档位失败";return null;}
    int safeVol=UsbExclusive.clampSafeUacVolume(UsbExclusive.uacVolume(context),UsbExclusive.earCareEnabled(context),UsbExclusive.earCareMaxUacVol(context));
    FeatureVol fv=probeAndInitFeatureUnit(conn,dac,safeVol,UsbExclusive.uacHwVolume(context));
    int speed=nativeGetSpeed(fd);
    boolean highSpeed=speed>=3 || (speed==0 && bestProf.uacVersion==2);
    int uframes=1<<Math.max(0,Math.min(10,bestProf.bInterval-1));
    int fbBaseHz=highSpeed?8000:1000;
    int pktsPerSec=Math.max(125,fbBaseHz/uframes);
    int frameBytes=bestProf.channels*bestProf.subframeBytes;
    long handle=nativeOpen(fd,bestProf.epOut,bestProf.epFeedbackIn,bestRate,frameBytes,bestProf.maxPacketBytes,pktsPerSec,fbBaseHz,bestProf.channels,bestProf.isFloat);
    if(handle==0){if(statusOut!=null)statusOut[0]="启动 USB 等时音频流失败";return null;}
    String summary="UAC "+bestProf.uacVersion+".0 硬件独占 · "+UsbExclusive.rateName(bestRate)+" / "+bestProf.bitResolution+"bit · "+productLabel(dev);
    Session session=new Session(dev,conn,fd,bestProf,bestRate,handle,summary,fv,0);
    if(statusOut!=null)statusOut[0]=summary;
    ok=true;
    return session;
   }finally{
    if(!ok){
     if(claimedAs>=0)nativeRelease(fd,claimedAc,claimedAs);
     try{conn.close();}catch(Exception ignored){}
    }
   }
  }

  /**
   * Opens a UAC hardware DSD session for DSD64 (2.8224M), DSD128 (5.6448M), or DSD256 (11.2896M).
   * Priority 1: UAC2 Native Raw DSD_U32_BE AltSetting (carrier = dsdRateHz/32: 88.2/176.4/352.8 kHz) when preferRawDsd is true.
   * Priority 2: Universal DoP v1.1 over 24/32-bit PCM (carrier = dsdRateHz/16: 176.4/352.8/705.6 kHz).
   */
  public static Session openSessionForDsd(Context context,int dsdRateHz,boolean preferRawDsd,String[] statusOut){
   if(!nativeLoaded){if(statusOut!=null)statusOut[0]="原生 UAC 驱动模块未加载";return null;}
   UsbManager usb=(UsbManager)context.getSystemService(Context.USB_SERVICE);
   UsbDevice dev=findDac(usb);
   if(dev==null){if(statusOut!=null)statusOut[0]="未检测到 USB 解码器 / 小尾巴";return null;}
   if(!usb.hasPermission(dev)){
    requestPermission(context);
    if(statusOut!=null)statusOut[0]="请在弹出的系统窗口点击「确定」，授权访问 "+productLabel(dev);
    return null;
   }
   UsbDeviceConnection conn=usb.openDevice(dev);
   if(conn==null){if(statusOut!=null)statusOut[0]="无法打开 USB 设备连接";return null;}
   int fd=conn.getFileDescriptor();
   boolean ok=false;int claimedAc=-1,claimedAs=-1;
   try{
    ParsedDac dac=parseDescriptors(conn.getRawDescriptors());
    if(dac==null || dac.profiles.isEmpty()){if(statusOut!=null)statusOut[0]="未识别到标准 UAC 音频输出接口";return null;}
    claimedAc=dac.acInterface;claimedAs=dac.profiles.get(0).asInterface;
    if(nativeClaim(fd,claimedAc,claimedAs)<0){if(statusOut!=null)statusOut[0]="无法接管 USB 音频接口";return null;}
    Map<Integer,TreeSet<Integer>> clockCache=new HashMap<>();

    AltProfile bestProf=null;int bestRate=0;
    // 1. Try True UAC2 Native Raw DSD (32-bit DSD_U32_BE at dsdRateHz / 32)
    if(preferRawDsd){
     int rawCarrier=dsdRateHz/32;
     for(AltProfile p:dac.profiles){
      if(p.asInterface!=claimedAs || !p.isRawDsd || p.subframeBytes!=4 || p.channels!=2)continue;
      for(int r:profileRates(conn,dac,p,clockCache)){
       if(r==rawCarrier){bestProf=p;bestRate=r;break;}
      }
      if(bestProf!=null)break;
     }
    }
    // 2. Fallback to universal DoP v1.1 (24/32-bit PCM at dsdRateHz / 16)
    if(bestProf==null){
     int dopCarrier=dsdRateHz/16;
     int bestSc=Integer.MIN_VALUE;
     for(AltProfile p:dac.profiles){
      if(p.asInterface!=claimedAs || p.isRawDsd || p.isFloat || p.bitResolution<24 || p.channels!=2)continue;
      for(int r:profileRates(conn,dac,p,clockCache)){
       if(r==dopCarrier){
        int sc=(p.subframeBytes==4?800:750);
        if(sc>bestSc){bestSc=sc;bestProf=p;bestRate=r;}
       }
      }
     }
    }
    if(bestProf==null || bestRate<=0){
     if(statusOut!=null)statusOut[0]="当前小尾巴不支持该 DSD 档位时钟（自动回落高精度 PCM）";
     return null;
    }
    if(!programClockAndAlt(conn,fd,dac,bestProf,bestRate,clockCache)){
     if(statusOut!=null)statusOut[0]="切换 USB 解码器 DSD 时钟失败";
     return null;
    }
    int safeVol=UsbExclusive.clampSafeUacVolume(UsbExclusive.uacVolume(context),UsbExclusive.earCareEnabled(context),UsbExclusive.earCareMaxUacVol(context));
    FeatureVol fv=probeAndInitFeatureUnit(conn,dac,safeVol,UsbExclusive.uacHwVolume(context));
    int speed=nativeGetSpeed(fd);
    boolean highSpeed=speed>=3 || (speed==0 && bestProf.uacVersion==2);
    int uframes=1<<Math.max(0,Math.min(10,bestProf.bInterval-1));
    int fbBaseHz=highSpeed?8000:1000;
    int pktsPerSec=Math.max(125,fbBaseHz/uframes);
    int frameBytes=bestProf.channels*bestProf.subframeBytes;
    long handle=nativeOpen(fd,bestProf.epOut,bestProf.epFeedbackIn,bestRate,frameBytes,bestProf.maxPacketBytes,pktsPerSec,fbBaseHz,bestProf.channels,false);
    if(handle==0){if(statusOut!=null)statusOut[0]="启动 USB DSD 等时音频流失败";return null;}
    String dsdLbl=dsdRateHz>=11289600?"DSD256":(dsdRateHz>=5644800?"DSD128":"DSD64");
    String modeLbl=bestProf.isRawDsd?("UAC2 原生 Raw "+dsdLbl):("DoP v1.1 "+dsdLbl+" 硬件直通");
    String summary=modeLbl+" · "+UsbExclusive.rateName(bestRate)+" · "+productLabel(dev);
    Session session=new Session(dev,conn,fd,bestProf,bestRate,handle,summary,fv,dsdRateHz);
    if(statusOut!=null)statusOut[0]=summary;
    ok=true;
    return session;
   }finally{
    if(!ok){
     if(claimedAs>=0)nativeRelease(fd,claimedAc,claimedAs);
     try{conn.close();}catch(Exception ignored){}
    }
   }
  }

  private static volatile int cachedInspectDevId=-1;
  private static volatile String cachedInspectSpec="";

  public static String inspectDevice(Context context,Session active){
   UsbManager usb=(UsbManager)context.getSystemService(Context.USB_SERVICE);
   UsbDevice d=active!=null?active.device:findDac(usb);
   if(d==null){cachedInspectDevId=-1;cachedInspectSpec="";return "USB 硬件检测：未检测到 USB 解码器 / 小尾巴（请插好 OTG 接口）\n";}
   boolean perm=usb!=null && usb.hasPermission(d);
   StringBuilder b=new StringBuilder();
   b.append("USB 硬件设备：").append(productLabel(d)).append(String.format(Locale.US," (%04x:%04x)",d.getVendorId(),d.getProductId())).append("\n");
   b.append("硬件独占状态：").append(active!=null && active.healthy()?("正在直驱 · "+active.summary):(perm?"已授权（UAC 硬件直驱就绪，完全绕过安卓系统）":"待授权（点下方按钮或开启独占后在系统弹窗点「确定」）")).append("\n");
   if(active!=null && active.healthy()){
    if(active.isRawDsd){
     b.append("DSD 硬件通道：UAC2 原生 Raw DSD_U32 源码直通（已绕过芯片内部 PCM 调制器）\n");
    }else if(active.dsdRateHz>0){
     b.append("DSD 硬件通道：DoP v1.1 1-bit 硬件直通（零软件降采样）\n");
    }
    b.append("硬件音量直控：").append(active.hardwareVolumeActive()?"已启用（DAC 芯片级调音 · PCM 满幅零衰减）":(active.hardwareVolumeSupported()?"已关闭（当前使用 32bit 浮点软件控音）":"此小尾巴未开放 UAC 硬件音量，已自动使用浮点控音")).append("\n");
    int fbX10=active.feedbackRateX10();long ur=active.underruns();
    b.append("异步晶振时钟：").append(fbX10>0?String.format(Locale.US,"已锁频 %.1f Hz（DAC 晶振牵引）",fbX10/10.0):"标称时钟同步").append(" · 欠载 ").append(ur).append(" 次\n");
   }
   if(active==null && perm){
    int devId=d.getDeviceId();
    if(cachedInspectDevId!=devId){
     String specLine="";
     UsbDeviceConnection conn=usb.openDevice(d);
     if(conn!=null){
      try{
       ParsedDac dac=parseDescriptors(conn.getRawDescriptors());
       if(dac!=null){
        TreeSet<Integer> bits=new TreeSet<>();for(AltProfile p:dac.profiles)if(!p.isRawDsd)bits.add(p.bitResolution);
        StringBuilder sb=new StringBuilder();
        sb.append("硬件规格：UAC ").append(dac.uacVersion).append(".0 · 原生位深 ").append(bits).append(" bit");
        if(dac.hasRawDsd())sb.append(" · 支持 UAC2 原生 Raw DSD");
        sb.append("\n");
        specLine=sb.toString();
       }
      }catch(Exception ignored){}finally{try{conn.close();}catch(Exception ignored){}}
     }
     cachedInspectDevId=devId;cachedInspectSpec=specLine;
    }
    if(!cachedInspectSpec.isEmpty())b.append(cachedInspectSpec);
   }
   return b.toString();
  }
 }
