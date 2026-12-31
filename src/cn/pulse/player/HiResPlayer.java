package cn.pulse.player;
import android.content.Context;
import android.media.*;
import android.net.Uri;
import android.os.*;
import java.nio.*;
import java.util.*;
/**
 * Hi-Res 高精度音频输出引擎（双后端）：
 * 1. UAC 硬件直驱后端（UsbDacDriver.Session）：绕过整个 Android AudioFlinger，通过 USB 等时传输直接喂给外接解码器；
 * 2. AudioTrack 浮点后端：300ms 稳流缓冲 + 32-bit IEEE Float / Android 14 系统独占。
 * 共用 MediaCodec 32-bit 浮点解码、6ms 余弦防高敏耳塞爆音、智能 TPDF 三角抖动与特殊流自动回退。
 */
final class HiResPlayer implements AudioPlayer {
 interface SpecCallback {void onSpec(UsbExclusive.SourceSpec spec,String engineNote);}
 interface HttpSupplier {HttpAudioSource take(String mediaUrl);}
 interface GaplessCallback {void onGaplessAdvanced(GaplessNext next,UsbExclusive.SourceSpec spec,String engineNote);}
 static final class GaplessNext {
  final int trackIndex,bitrateKbps,expectedMs;
  final String trackUrl,mediaUrl;
  final Map<String,String> headers;
  final List<String> backupUrls;
  final HttpSupplier httpSupplier;
  final HttpAudioSource.UrlRefresher urlRefresher;
  GaplessNext(int trackIndex,String trackUrl,String mediaUrl,Map<String,String> headers,List<String> backupUrls,int bitrateKbps,int expectedMs,HttpSupplier httpSupplier){
   this(trackIndex,trackUrl,mediaUrl,headers,backupUrls,bitrateKbps,expectedMs,httpSupplier,null);
  }
  GaplessNext(int trackIndex,String trackUrl,String mediaUrl,Map<String,String> headers,List<String> backupUrls,int bitrateKbps,int expectedMs,HttpSupplier httpSupplier,HttpAudioSource.UrlRefresher urlRefresher){
   this.trackIndex=trackIndex;this.trackUrl=trackUrl==null?"":trackUrl;this.mediaUrl=mediaUrl==null?"":mediaUrl;
   this.headers=headers==null?Collections.emptyMap():new HashMap<>(headers);
   this.backupUrls=backupUrls==null?Collections.emptyList():new ArrayList<>(backupUrls);
   this.bitrateKbps=Math.max(0,bitrateKbps);this.expectedMs=Math.max(0,expectedMs);this.httpSupplier=httpSupplier;this.urlRefresher=urlRefresher;
  }
 }
 private static final class PendingTransition {
  final long boundaryFrame;
  final GaplessNext next;
  final int durationMs;
  final UsbExclusive.SourceSpec spec;
  final String note;
  PendingTransition(long boundaryFrame,GaplessNext next,int durationMs,UsbExclusive.SourceSpec spec,String note){
   this.boundaryFrame=boundaryFrame;this.next=next;this.durationMs=durationMs;this.spec=spec;this.note=note;
  }
 }
 private final Context app;private final Listener listener;
 private volatile UsbExclusive.Target usbTarget;private volatile UsbDacDriver.Session uacSession;
 private volatile UsbExclusive.SourceSpec preProbedSpec=UsbExclusive.SourceSpec.UNKNOWN;
 private volatile HiFiDsp.Config dspConfig;private volatile HiFiDsp.AdvParams advParams;private final HiFiDsp.Processor dsp=new HiFiDsp.Processor();
 private final LoudnessEngine.Tracker r128=new LoudnessEngine.Tracker();
 private final PcmAnalyzer.LiveFeed liveAnalysis=new PcmAnalyzer.LiveFeed();
 private final EarDoseMeter.AWeightFilter aWeightFilter=new EarDoseMeter.AWeightFilter();
 private volatile double lastAWeightedPwr=0.0;
 private volatile int activeDspRate=48000,activeDspCh=2;
 private volatile long dspInteractiveUntilMs=0L;
 private volatile int lastSeenAbVer=0;
 private volatile boolean dopActive=false;
 private final SpecCallback specCallback;
 private volatile GaplessCallback gaplessCallback;
 private volatile GaplessNext gaplessNext;
 private volatile PendingTransition pendingTransition;
 private volatile boolean gaplessActive;
 private final Handler main=new Handler(Looper.getMainLooper());private final Object lock=new Object();
 private Context sourceContext;private String uri;private Map<String,String> headers=Collections.emptyMap();
 private volatile List<String> backupUrls=Collections.emptyList();
 private volatile String trackKey="";
 interface AutoTuneCallback { void onAutoTuned(String trackUrl,SmartAutoTuner.Decision decision); }
 private static volatile boolean sessionAaudioDisabled;
 private volatile AudioPlayer fallback;private volatile AudioTrack track;private volatile AAudioOutput aaudio;private Thread worker;
 private volatile boolean prepared,released,wantPlay,fadingPause,hqDsdActive,aaudioRouteLost,autoTuneListen;private volatile int pendingSeek=-1,durationMs,anchorMs,outSampleRate=44100,pauseEpoch=0,hintedBitrateKbps=0;
 private volatile String autoTuneTrackUrl="";
 private volatile AutoTuneCallback autoTuneCallback;
 private final SmartAutoTuner.AcousticSession acousticSession=new SmartAutoTuner.AcousticSession();
 private volatile long writtenFrames,trackFrameOrigin,headZero,meterClipCount;private volatile float focusGain=1f,uacGain=1f,sleepGain=1f,resumeFade=1f,listeningVolLevel=0.5f,meterPeakDb=-96f,meterMaxPeakDb=-96f;private volatile boolean usbBitPerfect,btOutputActive,speakerSafeActive,r128Applied,lowBitrateActive;
 private volatile HttpAudioSource activeHttp,preWarmedHttp;
 private volatile HttpAudioSource.UrlRefresher urlRefresher;
 private volatile String preWarmedUrl="";
 private int ditherState=0x6d2b79f5;
 private final Runnable fadeStep=new Runnable(){
  public void run(){
   if(released || !wantPlay){resumeFade=1f;return;}
   float step=UsbExclusive.earCareEnabled(app)?0.025f:0.17f;
   float next=Math.min(1f,resumeFade+step);resumeFade=next;
   AAudioOutput aa=aaudio;if(aa!=null)aa.setGain(focusGain*sleepGain*next);
   AudioTrack t=track;if(t!=null && !usbBitPerfect)try{t.setVolume(focusGain*sleepGain*next);}catch(Exception ignored){}
   if(next<0.999f)main.postDelayed(this,20L);
  }
 };

 HiResPlayer(Context context,Listener listener,SpecCallback specCallback){
  this.app=context.getApplicationContext();this.listener=listener;this.specCallback=specCallback;
  this.uacGain=UsbExclusive.uacGain(UsbExclusive.uacVolume(this.app));
  this.listeningVolLevel=UsbExclusive.uacVolume(this.app)/100f;
  this.dspConfig=HiFiDsp.load(this.app);
  this.advParams=UsbExclusive.loadAdvParams(this.app);
  this.dsp.setActiveProfile(HiFiDsp.activeProfile(this.app));
  AudioManager am=(AudioManager)this.app.getSystemService(Context.AUDIO_SERVICE);
  this.btOutputActive=UsbExclusive.hasBluetoothOutput(am) && UsbExclusive.btEnhance(this.app);
  this.speakerSafeActive=am!=null && !UsbExclusive.hasExternalOutput(am);
 }
 void setUsbTarget(UsbExclusive.Target target){this.usbTarget=target;}
 void setPreProbedSpec(UsbExclusive.SourceSpec spec){this.preProbedSpec=spec==null?UsbExclusive.SourceSpec.UNKNOWN:spec;}
 void setUacSession(UsbDacDriver.Session session){this.uacSession=session;}
 void setUacGain(float g){this.uacGain=Math.max(0f,Math.min(1f,g));}
 void setListeningVolume(float level){this.listeningVolLevel=Math.max(0f,Math.min(1f,level));}
 void setEarCareContinuousMinutes(int minutes){this.dsp.setEarCareContinuousMinutes(minutes);}
 double liveAWeightedPower(){return (!prepared || released || !wantPlay)?0.0:lastAWeightedPwr;}
 private int startRampFrames(int rate,int baseMs){
  int ms=UsbExclusive.earCareEnabled(app)?Math.max(baseMs,1200):baseMs;
  return Math.max(1,(int)((long)Math.max(8000,rate)*ms/1000L));
 }
 void setAnalysisActive(boolean on){liveAnalysis.setActive(on);}
 void setAutoTuneCallback(AutoTuneCallback cb){this.autoTuneCallback=cb;}
 void armAutoTune(boolean listen,String trackUrl){
  synchronized(acousticSession){
   this.autoTuneTrackUrl=(listen && trackUrl!=null)?trackUrl:"";
   if(listen)acousticSession.reset(outSampleRate>0?outSampleRate:48000);
   this.autoTuneListen=listen && !this.autoTuneTrackUrl.isEmpty();
  }
 }
 private void feedAutoTune(float[] buf,int off,int len,int ch,int rate){
  if(!autoTuneListen)return;
  final String targetUrl;
  SmartAutoTuner.Decision d;
  synchronized(acousticSession){
   if(!autoTuneListen)return;
   targetUrl=autoTuneTrackUrl;
   if(targetUrl.isEmpty())return;
   d=acousticSession.feed(buf,off,len,ch,rate);
   if(d!=null)autoTuneListen=false;
  }
  if(d!=null){
   final AutoTuneCallback cb=autoTuneCallback;
   if(cb!=null)main.post(()->{if(!released)cb.onAutoTuned(targetUrl,d);});
  }
 }
 boolean isDopActive(){return dopActive;}
 boolean isAaudioActive(){return aaudio!=null;}
 boolean consumeAaudioRouteLost(){boolean v=aaudioRouteLost;aaudioRouteLost=false;return v;}
 static void disableAaudioForSession(){sessionAaudioDisabled=true;}
 boolean feedAnalysis(AudioReaction reaction,long now){
  if(!prepared || released || fallback!=null || outSampleRate<=0 || dopActive)return false;
  UsbDacDriver.Session uac=uacSession;AAudioOutput aa=aaudio;
  long played=uac!=null?Math.min(writtenFrames,uac.playedFrames()):(aa!=null?Math.min(writtenFrames,aa.playedFrames()):(track!=null?playedFrames(track):0L));
  return liveAnalysis.feedFrame(played,outSampleRate,reaction,now);
 }
 String liveAnalysisStatus(){return dopActive?"DSD 源码直通中":liveAnalysis.status();}
 boolean isNetworkStreamingActive(){HttpAudioSource hs=activeHttp;return hs!=null && !hs.isFullyCachedInRam();}
 static boolean configHasLimiter(boolean runDsp,HiFiDsp.Config cfg){
  return configHasLimiter(runDsp,cfg,HiFiDsp.AdvParams.DEFAULT);
 }
 static boolean configHasLimiter(boolean runDsp,HiFiDsp.Config cfg,HiFiDsp.AdvParams adv){
  if(!runDsp)return false;
  if(cfg!=null && (cfg.loudnessMakeup || cfg.multiband>0 || cfg.holographic>0 || cfg.convolver>0 || cfg.clarity>0 || cfg.subBass>0 || cfg.dseeMode>0))return true;
  return adv!=null && adv.hasActiveProcess(cfg==null?0:cfg.convolver);
 }
 void setDspConfig(HiFiDsp.Config cfg){
  HiFiDsp.Config prevCfg=this.dspConfig;
  HiFiDsp.AdvParams prevAdv=this.advParams;
  HiFiDsp.AdvParams nextAdv=UsbExclusive.loadAdvParams(this.app);
  this.dspConfig=cfg;
  this.advParams=nextAdv;
  this.dsp.setActiveProfile(HiFiDsp.activeProfile(this.app));
  boolean onlyMixChanged=(prevCfg!=null && cfg!=null
   && HiFiDsp.Processor.configHash(prevCfg,false)==HiFiDsp.Processor.configHash(cfg,false)
   && prevAdv!=null && nextAdv!=null && prevAdv.hash()==nextAdv.hash());
  if(!onlyMixChanged){
   this.meterMaxPeakDb=-96f;this.meterClipCount=0L;this.dsp.resetTelemetry();
  }
  this.dspInteractiveUntilMs=SystemClock.elapsedRealtime()+15000L;
  synchronized(lock){lock.notifyAll();}
 }
 boolean isUsingFallback(){return fallback!=null;}
 String telemetrySummary(){
  if(!prepared || released)return "";
  if(dopActive){
   UsbDacDriver.Session uac=uacSession;
   return (uac!=null && uac.isRawDsd)?"UAC2 原生 Raw DSD 源码直通 · 零数字修改":"DSD DoP v1.1 源码直通 · 零数字修改";
  }
  String pk=meterPeakDb<=-90f?"静音":String.format(Locale.US,"%.1f dBFS",meterPeakDb);
  HttpAudioSource hs=activeHttp;
  String srcTag;
  if(SleepMode.isAmbientSource(uri)){
   srcTag="0 MB 离线实时声景";
  }else if(hs!=null){
   String cdn=hs.activeNodeIndex()>0?" · CDN备线":"";
   srcTag=(hs.isFullyCachedInRam()?"整曲已常驻内存（100% · 网卡静默）":("内存预载 "+hs.cachedPercent()+"%"))+cdn;
  }else if(AudioDiskCache.isCacheFile(app,uri)){
   srcTag="已离线缓存（0流量直读）";
  }else{
   srcTag="本地直读";
  }
  StringBuilder sb=new StringBuilder("实时 ").append(pk);
  if(hqDsdActive){
   UsbDacDriver.Session uac=uacSession;
   if(uac!=null && uac.dsdRateHz>0)sb.append(uac.isRawDsd?" · HQ Raw DSD":" · HQ DoP DSD").append(uac.dsdRateHz/44100);
  }
  if(dsp.lookaheadActive() && !HiFiDsp.isAbBypass()){
   double maxTp=dsp.limiterMaxTruePeakDb();
   double maxGr=dsp.limiterMaxGrDb();
   long engages=dsp.limiterEngageCount();
   if(maxTp>-90.0)sb.append(String.format(Locale.US," · 最高真峰 %.1f dBTP",maxTp));
   if(engages>0 && maxGr>=0.1)sb.append(String.format(Locale.US," · 限幅护峰 -%.1fdB（%d次）",maxGr,engages));
   else sb.append(" · 限幅待命");
  }else if(meterMaxPeakDb>-90f){
   sb.append(String.format(Locale.US," · 整曲最高 %.1f dBFS",meterMaxPeakDb));
  }
  sb.append(" · ").append(meterClipCount).append(" 次削波");
  long healed=dsp.healedClipCount();
  if(healed>0 && !HiFiDsp.isAbBypass())sb.append(" · 已修复 ").append(healed).append(" 处削波");
  if(r128Applied){
   double db=r128.currentGainDb();
   if(Math.abs(db)>=0.35)sb.append(String.format(Locale.US," · R128 %+.1fdB",db));
  }
  if(lowBitrateActive)sb.append(" · 低码率精修");
  else if(!HiFiDsp.isAbBypass() && dsp.cutoffRescueActive())sb.append(" · 有损频谱精修");
  if(gaplessActive)sb.append(" · 0ms无缝");
  sb.append(" · ").append(srcTag);
  return sb.toString();
 }
 private void sampleTelemetry(float[] buf,int off,int count){
  float mx=0f;long clips=0L;
  for(int i=0;i<count;i++){
   float a=Math.abs(buf[off+i]);
   if(a>mx)mx=a;
   if(a>=0.9999f)clips++;
  }
  if(clips>0)meterClipCount+=clips;
  float db=mx>1e-5f?(float)(20.0*Math.log10(mx)):-96f;
  if(db>meterMaxPeakDb)meterMaxPeakDb=db;
  float prev=meterPeakDb;
  meterPeakDb=(db>=prev)?db:Math.max(db,prev-1.6f);
  if(count>0 && activeDspRate>0 && activeDspCh>0){
   double ap=aWeightFilter.measurePower(buf,off,count,activeDspCh,activeDspRate);
   double lp=lastAWeightedPwr;
   lastAWeightedPwr=(lp<=0.0)?ap:(lp+0.35*(ap-lp));
  }
 }
 static int findFirstAudibleSample(float[] buf,int off,int lim,int ch,float threshold){
  for(int i=off;i+ch<=lim;i+=ch){
   for(int c=0;c<ch;c++)if(Math.abs(buf[i+c])>=threshold)return i;
  }
  return lim;
 }
 void setBitrateHint(int kbps){this.hintedBitrateKbps=Math.max(0,kbps);}
 void setBackupUrls(List<String> list){this.backupUrls=list==null?Collections.emptyList():new ArrayList<>(list);}
 void setTrackKey(String key){this.trackKey=key==null?"":key;}
 void setUrlRefresher(HttpAudioSource.UrlRefresher refresher){this.urlRefresher=refresher;}
 void setGaplessCallback(GaplessCallback cb){this.gaplessCallback=cb;}
 void setGaplessNext(GaplessNext next){synchronized(lock){this.gaplessNext=next;}}
 void clearGaplessNext(){synchronized(lock){this.gaplessNext=null;}}
 private GaplessNext takeGaplessNext(){synchronized(lock){GaplessNext n=this.gaplessNext;this.gaplessNext=null;return n;}}
 void setBluetoothActive(boolean on){this.btOutputActive=on;}
 void setSpeakerSafe(boolean spk){this.speakerSafeActive=spk;}
 void setPreWarmedSource(String u,HttpAudioSource src){this.preWarmedUrl=u==null?"":u;this.preWarmedHttp=src;}
 void setSleepGain(float g){
  float v=Math.max(0f,Math.min(1f,g));this.sleepGain=v;
  AudioPlayer fb=fallback;if(fb!=null){fb.volume(focusGain*v);return;}
  AAudioOutput aa=aaudio;if(aa!=null)aa.setGain(focusGain*v*resumeFade);
  AudioTrack t=track;if(t!=null && !usbBitPerfect)try{t.setVolume(focusGain*v*resumeFade);}catch(Exception ignored){}
 }

 public void source(Context context,String uri,Map<String,String> headers){
  this.sourceContext=context;this.uri=uri;this.headers=headers==null?Collections.emptyMap():new HashMap<>(headers);
 }
 public void prepare(){
  worker=new Thread(this::runLoop,"pulse-hires");worker.start();
 }
 public void start(){
  AudioPlayer fb=fallback;if(fb!=null){fb.start();return;}
  synchronized(lock){
   if(released || !prepared)return;
   pauseEpoch++;fadingPause=false;
   boolean resuming=!wantPlay && writtenFrames>0 && pendingSeek<0;
   wantPlay=true;
   UsbDacDriver.Session uac=uacSession;AAudioOutput aa=aaudio;
   if(resuming){
    main.removeCallbacks(fadeStep);resumeFade=0.15f;
    if(aa!=null)aa.setGain(focusGain*sleepGain*0.15f);
    if(track!=null && !usbBitPerfect)try{track.setVolume(focusGain*sleepGain*0.15f);}catch(Exception ignored){}
    main.postDelayed(fadeStep,20L);
   }else resumeFade=1f;
   if(uac!=null)uac.setPlaying(true);
   else if(aa!=null)aa.setPlaying(true);
   else if(track!=null)try{track.play();}catch(IllegalStateException ignored){}
   lock.notifyAll();
  }
 }
 public void pause(){
  AudioPlayer fb=fallback;if(fb!=null){fb.pause();return;}
  final AudioTrack toFade;final float startVol;final int epoch;
  synchronized(lock){
   wantPlay=false;epoch=++pauseEpoch;main.removeCallbacks(fadeStep);resumeFade=1f;
   UsbDacDriver.Session uac=uacSession;AAudioOutput aa=aaudio;
   if(uac!=null){uac.setPlaying(false);toFade=null;startVol=0f;}
   else if(aa!=null){aa.setPlaying(false);toFade=null;startVol=0f;fadingPause=false;}
   else if(track!=null && track.getPlayState()==AudioTrack.PLAYSTATE_PLAYING){
    if(!usbBitPerfect && sleepGain>0.015f){toFade=track;startVol=focusGain*sleepGain;fadingPause=true;}
    else{toFade=null;startVol=0f;fadingPause=false;try{track.pause();}catch(IllegalStateException ignored){}}
   }else{toFade=null;startVol=0f;fadingPause=false;}
   lock.notifyAll();
  }
  if(toFade!=null){
   Thread t=new Thread(()->{
    try{
     if(pauseEpoch!=epoch || released)return;
     toFade.setVolume(startVol*0.55f);Thread.sleep(12);
     if(pauseEpoch!=epoch || released)return;
     toFade.setVolume(startVol*0.18f);Thread.sleep(12);
     if(pauseEpoch!=epoch || released)return;
     toFade.setVolume(0f);Thread.sleep(10);
     synchronized(lock){
      if(pauseEpoch==epoch && !wantPlay && !released){
       try{toFade.pause();}catch(Exception ignored){}
       try{toFade.setVolume(focusGain*sleepGain);}catch(Exception ignored){}
      }
     }
    }catch(Exception ignored){
     synchronized(lock){if(pauseEpoch==epoch && !wantPlay && !released)try{toFade.pause();}catch(Exception ig2){}}
    }finally{
     if(pauseEpoch==epoch)fadingPause=false;
    }
   },"pulse-fade-pause");
   t.setDaemon(true);t.start();
  }
 }
 public void seek(int position){
  AudioPlayer fb=fallback;if(fb!=null){fb.seek(position);return;}
  int clamped=Math.max(0,durationMs>0?Math.min(position,durationMs):position);
  synchronized(lock){pendingSeek=clamped;anchorMs=clamped;writtenFrames=0;trackFrameOrigin=0;lock.notifyAll();}
 }
 public void volume(float value){
  float v=Math.max(0f,Math.min(1f,value));focusGain=v;
  AudioPlayer fb=fallback;if(fb!=null){fb.volume(v*sleepGain);return;}
  AAudioOutput aa=aaudio;if(aa!=null)aa.setGain(v*sleepGain*resumeFade);
  AudioTrack t=track;if(t!=null && !usbBitPerfect)try{t.setVolume(v*sleepGain*resumeFade);}catch(Exception ignored){}
 }
 public void release(){
  main.removeCallbacks(fadeStep);
  liveAnalysis.reset();
  synchronized(lock){if(released)return;released=true;wantPlay=false;gaplessNext=null;UsbDacDriver.Session uac=uacSession;if(uac!=null)uac.setPlaying(false);AAudioOutput aa=aaudio;if(aa!=null)aa.setPlaying(false);lock.notifyAll();}
  if(worker!=null)worker.interrupt();
  HttpAudioSource leftover=preWarmedHttp;preWarmedHttp=null;preWarmedUrl="";if(leftover!=null)leftover.close();
  AudioPlayer fb=fallback;if(fb!=null)fb.release();
 }
 public boolean playing(){
  AudioPlayer fb=fallback;if(fb!=null)return fb.playing();
  if(!prepared || released || !wantPlay)return false;
  UsbDacDriver.Session uac=uacSession;AAudioOutput aa=aaudio;
  return uac!=null?uac.healthy():(aa!=null?aa.healthy():track!=null);
 }
 /** Computes accurate playback position in ms across continuous gapless track frame boundaries. */
 static int computeGaplessPositionMs(long played,long origin,int anchor,int durMs,int rate){
  if(rate<=0)return Math.max(0,anchor);
  long rel=Math.max(0L,played-origin);
  int pos=anchor+(int)(rel*1000L/rate);
  return durMs>0?Math.min(durMs,Math.max(0,pos)):Math.max(0,pos);
 }
 public int position(){
  AudioPlayer fb=fallback;if(fb!=null)return fb.position();
  int seek=pendingSeek;if(seek>=0)return seek;
  if(!prepared || outSampleRate<=0)return anchorMs;
  UsbDacDriver.Session uac=uacSession;AAudioOutput aa=aaudio;
  long played=uac!=null?Math.min(writtenFrames,uac.playedFrames()):(aa!=null?Math.min(writtenFrames,aa.playedFrames()):(track!=null?playedFrames(track):0L));
  return computeGaplessPositionMs(played,trackFrameOrigin,anchorMs,durationMs,outSampleRate);
 }
 public int duration(){AudioPlayer fb=fallback;return fb!=null?fb.duration():durationMs;}
 public int session(){AudioPlayer fb=fallback;if(fb!=null)return fb.session();AudioTrack t=track;return t==null?0:t.getAudioSessionId();}

 /** Computes safe hardware drain ceiling in ms from actual unplayed buffered frames plus pipeline tail. */
 static long computeDrainWaitMs(long remainingFrames,int sampleRate,int extraTailMs){
  long audioMs=(sampleRate>0 && remainingFrames>0)?((remainingFrames*1000L)/sampleRate):0L;
  return audioMs+Math.max(400,extraTailMs);
 }

 private long playedFrames(AudioTrack t){
  try{long raw=(t.getPlaybackHeadPosition()&0xffffffffL)-headZero;if(raw<0)raw=0;return Math.min(writtenFrames,raw);}catch(IllegalStateException e){return 0;}
 }

 /** Applies optional 6ms raised-cosine de-click ramp in-place; steady-state frames are untouched. */
 static int applyRamp(float[] samples,int frames,int channels,int rampPos,int rampTotal){
  if(rampPos>=rampTotal || rampTotal<=0)return rampPos;
  int limit=Math.min(frames,rampTotal-rampPos);
  for(int f=0;f<limit;f++){
   float g=0.5f-0.5f*(float)Math.cos(Math.PI*(rampPos+f)/rampTotal);
   int base=f*channels;for(int c=0;c<channels;c++)samples[base+c]*=g;
  }
  return rampPos+limit;
 }

 static int packPcm(float[] src,int offset,int count,int encoding,boolean dither,int[] rngHolder,byte[] dst){
  return packPcmScaled(src,offset,count,encoding,1f,dither,rngHolder,dst);
 }

 static int packPcmScaled(float[] src,int offset,int count,int encoding,float scale,boolean dither,int[] rngHolder,byte[] dst){
  return packPcmShaped(src,offset,count,2,encoding,scale,dither,rngHolder,null,dst);
 }

 // Lipshitz / Vanderkooy / Wannamaker 5th-order F-weighted psychoacoustic noise-shaping coefficients
 // (~14-27 dB noise floor reduction across 1-5 kHz human vocal ear-sensitivity band)
 private static final float NS5_0=2.033f,NS5_1=-2.165f,NS5_2=1.959f,NS5_3=-1.590f,NS5_4=0.6149f;

 /**
  * Packs normalized [-1, 1] floats into target PCM bytes (16bit, 24bit packed, 32bit, or float LE)
  * with optional 5th-order Lipshitz psychoacoustic noise-shaped TPDF dither (fallback to 2nd-order if caller passes 2-slot state).
  */
 static int packPcmShaped(float[] src,int offset,int count,int channels,int encoding,float scale,boolean dither,int[] rngHolder,float[] nsState,byte[] dst){
  return packPcmShaped(src,offset,count,channels,encoding,scale,dither,rngHolder,nsState,dst,44100);
 }
 static int packPcmShaped(float[] src,int offset,int count,int channels,int encoding,float scale,boolean dither,int[] rngHolder,float[] nsState,byte[] dst,int sampleRate){
  int rng=rngHolder[0],o=0,ch=Math.max(1,channels);boolean unity=scale>=0.99999f;
  // Lipshitz 5th-order F-weighted shaping is calibrated specifically for 44.1/48kHz 16-bit;
  // at 24-bit (-144 dBFS) or >48kHz sample rates, pure 64-bit double TPDF dither is strictly cleaner.
  boolean baseRate=(sampleRate<=48000);
  boolean shape5=dither && baseRate && nsState!=null && nsState.length>=ch*5;
  boolean shape2=!shape5 && dither && baseRate && nsState!=null && nsState.length>=ch*2;
  if(encoding==AudioFormat.ENCODING_PCM_24BIT_PACKED){
   for(int i=0;i<count;i++){
    double v=(unity?(double)src[offset+i]:(double)src[offset+i]*(double)scale)*8388608.0;
    if(dither){
     rng=xorshift(rng);double u1=((rng&0xffff)/65536.0)-0.5;
     rng=xorshift(rng);double u2=((rng&0xffff)/65536.0)-0.5;
     v+=(u1+u2);
    }
    long r=Math.round(v);int q=r>8388607L?8388607:r<-8388608L?-8388608:(int)r;
    dst[o++]=(byte)q;dst[o++]=(byte)(q>>>8);dst[o++]=(byte)(q>>>16);
   }
  }else if(encoding==AudioFormat.ENCODING_PCM_32BIT){
   for(int i=0;i<count;i++){
    double v=(unity?(double)src[offset+i]:(double)src[offset+i]*(double)scale)*2147483648.0;
    if(dither){rng=xorshift(rng);double u1=((rng&0xffff)/65536.0)-0.5;rng=xorshift(rng);double u2=((rng&0xffff)/65536.0)-0.5;v+=(u1+u2)*256.0;}
    long r=Math.round(v);int q=r>2147483647L?2147483647:r<-2147483648L?-2147483648:(int)r;
    dst[o++]=(byte)q;dst[o++]=(byte)(q>>>8);dst[o++]=(byte)(q>>>16);dst[o++]=(byte)(q>>>24);
   }
  }else if(encoding==AudioFormat.ENCODING_PCM_FLOAT){
   for(int i=0;i<count;i++){
    float s=unity?src[offset+i]:src[offset+i]*scale;
    int bits=Float.floatToRawIntBits(clampUnit(s));
    dst[o++]=(byte)bits;dst[o++]=(byte)(bits>>>8);dst[o++]=(byte)(bits>>>16);dst[o++]=(byte)(bits>>>24);
   }
  }else{
   for(int i=0;i<count;i++){
    int c=i%ch;
    float base=(unity?src[offset+i]:src[offset+i]*scale)*32768f;
    float v=base;
    if(shape5){int si=c*5;v+=NS5_0*nsState[si]+NS5_1*nsState[si+1]+NS5_2*nsState[si+2]+NS5_3*nsState[si+3]+NS5_4*nsState[si+4];}
    else if(shape2){int si=c*2;v+=1.5f*nsState[si]-0.5f*nsState[si+1];}
    float d=0f;
    if(dither){
     rng=xorshift(rng);float u1=((rng&0xffff)/65536f)-0.5f;
     rng=xorshift(rng);float u2=((rng&0xffff)/65536f)-0.5f;
     d=u1+u2;
    }
    int q=Math.round(v+d);if(q>32767)q=32767;else if(q<-32768)q=-32768;
    if(shape5){int si=c*5;nsState[si+4]=nsState[si+3];nsState[si+3]=nsState[si+2];nsState[si+2]=nsState[si+1];nsState[si+1]=nsState[si];nsState[si]=clampErr(v-q);}
    else if(shape2){int si=c*2;nsState[si+1]=nsState[si];nsState[si]=clampErr(v-q);}
    dst[o++]=(byte)q;dst[o++]=(byte)(q>>>8);
   }
  }
  rngHolder[0]=rng;return o;
 }
 private static float clampErr(float e){return e>2.5f?2.5f:e<-2.5f?-2.5f:e;}
 private static int xorshift(int x){x^=x<<13;x^=x>>>17;x^=x<<5;return x;}

 static final int RS_HALF=48,RS_TAPS=96,RS_PHASES=512;
 static final class SincTable {
  final double cutoff;
  final int filterMode;
  final float[] weights;
  SincTable(double cutoff,int filterMode,float[] weights){this.cutoff=cutoff;this.filterMode=filterMode;this.weights=weights;}
 }
 private static volatile SincTable cachedSincTable;

 private static double besselI0(double x){
  double sum=1.0,term=1.0,y=(x*x)*0.25;
  for(int k=1;k<=28;k++){
   term*=y/(k*k);sum+=term;
   if(term<1e-16*sum)break;
  }
  return sum;
 }

 private static void fft(double[] re,double[] im,boolean inv){
  int n=re.length;
  for(int i=1,j=0;i<n;i++){
   int bit=n>>1;
   while((j&bit)!=0){j^=bit;bit>>=1;}
   j^=bit;
   if(i<j){
    double tr=re[i];re[i]=re[j];re[j]=tr;
    double ti=im[i];im[i]=im[j];im[j]=ti;
   }
  }
  for(int len=2;len<=n;len<<=1){
   double ang=(inv?2.0:-2.0)*Math.PI/len;
   double wLenR=Math.cos(ang),wLenI=Math.sin(ang);
   int half=len>>1;
   for(int i=0;i<n;i+=len){
    double wR=1.0,wI=0.0;
    for(int k=0;k<half;k++){
     int a=i+k,b=a+half;
     double vR=re[b]*wR-im[b]*wI,vI=re[b]*wI+im[b]*wR;
     re[b]=re[a]-vR;im[b]=im[a]-vI;
     re[a]+=vR;im[a]+=vI;
     double nwR=wR*wLenR-wI*wLenI;
     wI=wR*wLenI+wI*wLenR;wR=nwR;
    }
   }
  }
  if(inv){double s=1.0/n;for(int i=0;i<n;i++){re[i]*=s;im[i]*=s;}}
 }

 static SincTable getSincTable(double cutoff,int filterMode){
  SincTable cached=cachedSincTable;
  if(cached!=null && cached.filterMode==filterMode && Math.abs(cached.cutoff-cutoff)<1e-6)return cached;
  float[] tbl=new float[(RS_PHASES+1)*RS_TAPS];
  double[] w=new double[RS_TAPS];
  if(filterMode==UsbExclusive.FILTER_MIN_PHASE){
   // Spectral-factored 96-tap minimum-phase Kaiser-Bessel FIR (>105 dB stopband, zero pre-ringing, 8192-pt cepstrum)
   final int L=16,M=RS_TAPS*L,N=8192;
   final double beta=11.0,i0b=besselI0(beta);
   double[] re=new double[N],im=new double[N];
   int halfM=M/2;
   for(int k=-halfM+1;k<halfM;k++){
    double x=(double)k/L;
    double sinc=k==0?1.0:Math.sin(Math.PI*cutoff*x)/(Math.PI*cutoff*x);
    double u=(double)k/halfM;
    double win=besselI0(beta*Math.sqrt(Math.max(0.0,1.0-u*u)))/i0b;
    re[(k+N)&(N-1)]=sinc*win;
   }
   fft(re,im,false);
   double dc=Math.max(1e-12,Math.hypot(re[0],im[0]));
   for(int k=0;k<N;k++){
    double mag=Math.hypot(re[k],im[k])/dc;
    re[k]=Math.log(Math.max(mag,1e-6));
    im[k]=0.0;
   }
   fft(re,im,true);
   for(int k=1;k<N/2;k++){re[k]*=2.0;im[k]*=2.0;}
   for(int k=N/2+1;k<N;k++){re[k]=0.0;im[k]=0.0;}
   fft(re,im,false);
   for(int k=0;k<N;k++){
    double e=Math.exp(re[k]);
    re[k]=e*Math.cos(im[k]);
    im[k]=e*Math.sin(im[k]);
   }
   fft(re,im,true);
   double[] hMin=new double[M+1];
   int fadeStart=(int)(M*0.88);
   for(int i=0;i<M;i++){
    double v=re[i];
    if(i>=fadeStart){
     double t=(double)(i-fadeStart)/(M-fadeStart);
     v*=0.5*(1.0+Math.cos(Math.PI*t));
    }
    hMin[i]=v;
   }
   for(int p=0;p<=RS_PHASES;p++){
    double frac=(double)p/RS_PHASES;
    double wSum=0.0;
    for(int t=0;t<RS_TAPS;t++){
     double u=((RS_TAPS-1-t)+frac)*L;
     int idx=(int)Math.floor(u);
     double f=u-idx;
     double val=(idx>=0 && idx<M)?(hMin[idx]+(hMin[idx+1]-hMin[idx])*f):0.0;
     w[t]=val;wSum+=val;
    }
    double inv=Math.abs(wSum)>1e-9?1.0/wSum:1.0;
    int base=p*RS_TAPS;
    for(int t=0;t<RS_TAPS;t++)tbl[base+t]=(float)(w[t]*inv);
   }
  }else{
   // 96-tap Linear-Phase Kaiser-Bessel (beta=10.5, >104 dB stopband, brickwall-clean 20kHz transition)
   final double beta=10.5,i0b=besselI0(beta);
   for(int p=0;p<=RS_PHASES;p++){
    double frac=(double)p/RS_PHASES;
    double wSum=0.0;
    for(int k=-RS_HALF+1;k<=RS_HALF;k++){
     double x=k-frac;
     double sinc=Math.abs(x)<1e-7?1.0:Math.sin(Math.PI*cutoff*x)/(Math.PI*cutoff*x);
     double u=x/RS_HALF;
     double win=(Math.abs(u)>=1.0)?0.0:(besselI0(beta*Math.sqrt(Math.max(0.0,1.0-u*u)))/i0b);
     double coeff=sinc*win;
     w[k+RS_HALF-1]=coeff;wSum+=coeff;
    }
    double inv=wSum>1e-9?1.0/wSum:1.0;
    int base=p*RS_TAPS;
    for(int t=0;t<RS_TAPS;t++)tbl[base+t]=(float)(w[t]*inv);
   }
  }
  SincTable fresh=new SincTable(cutoff,filterMode,tbl);
  cachedSincTable=fresh;
  return fresh;
 }

 /**
  * Streaming Overlap-Save state for 96-tap Kaiser-Bessel Sinc resampler.
  * Guarantees every output sample has ALL 48 past and 48 future true samples across arbitrary chunk boundaries
  * (eliminates periodic ~350ms splice clicks to < 1e-6 vs offline whole-file resampling).
  */
 static final class ResamplerState {
  float[] tail=new float[0];
  int tailFrames=0;
  double phase=0.0;
  boolean started=false;
  void reset(){tailFrames=0;phase=0.0;started=false;}
  boolean hasPending(){return started && tailFrames>RS_HALF-1;}
 }

 static int resampleStream(float[] in,int inSamples,int ch,int inRate,int outRate,int filterMode,ResamplerState st,boolean flush,float[] out){
  if(inRate==outRate || inRate<=0 || outRate<=0 || ch<=0)return inSamples;
  final int half=RS_HALF,inFrames=in==null?0:(inSamples/ch);
  if(!st.started){
   if(inFrames<=0)return 0;
   int need=(RS_TAPS+4)*ch;
   if(st.tail.length<need)st.tail=new float[need];
   Arrays.fill(st.tail,0,(half-1)*ch,0f);
   st.tailFrames=half-1;
   st.phase=half-1;
   st.started=true;
  }
  final int padFrames=flush?half:0;
  final int dataFrames=st.tailFrames+inFrames;
  final int totalFrames=dataFrames+padFrames;
  final double limit=flush?(double)dataFrames:(double)(totalFrames-half);
  final double step=(double)inRate/outRate;
  double cutoff=inRate>outRate?((double)outRate/inRate)*0.955:(filterMode==UsbExclusive.FILTER_MIN_PHASE?0.945:0.960);
  final float[] lut=getSincTable(cutoff,filterMode).weights;
  double pos=st.phase;
  int outIdx=0;
  final int tailF=st.tailFrames;
  final float[] tail=st.tail;
  while(pos<limit && outIdx+ch<=out.length){
   int center=(int)Math.floor(pos);double frac=pos-center;
   double fIdx=frac*RS_PHASES;
   int p0=(int)fIdx;
   if(p0>=RS_PHASES){p0=RS_PHASES-1;fIdx=RS_PHASES;}
   float alpha=(float)(fIdx-p0);
   int b0=p0*RS_TAPS,b1=b0+RS_TAPS;
   int start=center-half+1;
   if(start>=tailF && start+RS_TAPS<=dataFrames){
    int frameBase=(start-tailF)*ch;
    for(int c=0;c<ch;c++){
     float acc=0f;int sIdx=frameBase+c;
     for(int t=0;t<RS_TAPS;t++){
      float w0=lut[b0+t];
      acc+=in[sIdx]*(w0+(lut[b1+t]-w0)*alpha);
      sIdx+=ch;
     }
     out[outIdx++]=acc;
    }
   }else{
    for(int c=0;c<ch;c++){
     float acc=0f;
     for(int t=0;t<RS_TAPS;t++){
      int idx=start+t;
      float sample;
      if(idx<0 || idx>=dataFrames)sample=0f;
      else if(idx<tailF)sample=tail[idx*ch+c];
      else sample=in[(idx-tailF)*ch+c];
      float w0=lut[b0+t];
      acc+=sample*(w0+(lut[b1+t]-w0)*alpha);
     }
     out[outIdx++]=acc;
    }
   }
   pos+=step;
  }
  if(flush){
   st.reset();
   return outIdx;
  }
  int consumed=Math.max(0,(int)Math.floor(pos)-(half-1));
  if(consumed>dataFrames)consumed=dataFrames;
  int remain=dataFrames-consumed;
  if(st.tail.length<remain*ch)st.tail=new float[Math.max(remain*ch,(RS_TAPS+4)*ch)];
  for(int f=0;f<remain;f++){
   int src=consumed+f;
   int dstOff=f*ch;
   if(src<tailF)System.arraycopy(tail,src*ch,st.tail,dstOff,ch);
   else System.arraycopy(in,(src-tailF)*ch,st.tail,dstOff,ch);
  }
  st.tailFrames=remain;
  st.phase=Math.max(0.0,pos-consumed);
  return outIdx;
 }

 /**
  * 96-tap Kaiser-Bessel Linear-Phase / Spectral-Factored Minimum-Phase Sinc mastering resampler
  * backed by a 512-phase linear-interpolated LUT (zero per-sample allocation on realtime audio thread);
  * 100% bypassed when inRate == outRate.
  */
 static int resampleIfNeeded(float[] in,int inSamples,int ch,int inRate,int outRate,double[] phaseHolder,float[] history,float[] out){
  return resampleIfNeeded(in,inSamples,ch,inRate,outRate,phaseHolder,history,out,UsbExclusive.FILTER_LINEAR);
 }
 static int resampleIfNeeded(float[] in,int inSamples,int ch,int inRate,int outRate,double[] phaseHolder,float[] history,float[] out,int filterMode){
  if(inRate==outRate || inRate<=0 || outRate<=0 || inSamples<=0)return inSamples;
  final int half=RS_HALF,inFrames=inSamples/ch;
  int outIdx=0;double step=(double)inRate/outRate,pos=phaseHolder[0];
  double cutoff=inRate>outRate?((double)outRate/inRate)*0.955:(filterMode==UsbExclusive.FILTER_MIN_PHASE?0.945:0.960);
  final float[] lut=getSincTable(cutoff,filterMode).weights;
  final boolean hasHist=history!=null && history.length>=half*ch;
  while(pos<inFrames && outIdx+ch<=out.length){
   int center=(int)Math.floor(pos);double frac=pos-center;
   double fIdx=frac*RS_PHASES;
   int p0=(int)fIdx;
   if(p0>=RS_PHASES){p0=RS_PHASES-1;fIdx=RS_PHASES;}
   float alpha=(float)(fIdx-p0);
   int b0=p0*RS_TAPS,b1=b0+RS_TAPS;
   if(center>=half-1 && center+half<inFrames){
    int frameBase=(center-half+1)*ch;
    for(int c=0;c<ch;c++){
     float acc=0f;int sIdx=frameBase+c;
     for(int t=0;t<RS_TAPS;t++){
      float w0=lut[b0+t];
      float wt=w0+(lut[b1+t]-w0)*alpha;
      acc+=in[sIdx]*wt;
      sIdx+=ch;
     }
     out[outIdx++]=acc;
    }
   }else{
    for(int c=0;c<ch;c++){
     float acc=0f;
     for(int t=0;t<RS_TAPS;t++){
      int idx=center-half+1+t;
      float sample;
      if(idx<0){
       int hIdx=half+idx;
       sample=(hIdx>=0 && hIdx<half && hasHist)?history[hIdx*ch+c]:in[c];
      }else if(idx>=inFrames){
       sample=in[(inFrames-1)*ch+c];
      }else{
       sample=in[idx*ch+c];
      }
      float w0=lut[b0+t];
      float wt=w0+(lut[b1+t]-w0)*alpha;
      acc+=sample*wt;
     }
     out[outIdx++]=acc;
    }
   }
   pos+=step;
  }
  if(hasHist && inFrames>0){
   for(int h=0;h<half;h++){
    int srcF=inFrames-half+h;
    for(int c=0;c<ch;c++)history[h*ch+c]=srcF>=0?in[srcF*ch+c]:0f;
   }
  }
  phaseHolder[0]=Math.max(0.0,pos-inFrames);
  return outIdx;
 }

 /** Dedicated 0-MB real-time procedural stereo soundscape loop sharing the exact same UAC/AAudio/AudioTrack output pipeline. */
 private void runAmbientOnlyLoop(int ambType,UsbDacDriver.Session uac)throws Exception{
  AudioTrack builtTrack=null;
  AAudioOutput builtAa=null;
  try{
   durationMs=0;
   final boolean useUac=(uac!=null && uac.healthy());
   int outCh,outEnc;
   if(useUac){
    outCh=uac.channels;outSampleRate=uac.sampleRate;outEnc=uac.encoding;
    uac.setPlaying(false);uac.flush();
   }else{
    uacSession=null;uac=null;
    outCh=2;
    int wantRate=48000;
    boolean bpTrack=(usbTarget!=null && usbTarget.bitPerfect());
    boolean usbOutNow=(usbTarget!=null && usbTarget.device!=null && UsbExclusive.isUsb(usbTarget.device.getType())) || UsbExclusive.hasUsbOutput((AudioManager)app.getSystemService(Context.AUDIO_SERVICE));
    if(!sessionAaudioDisabled && UsbExclusive.aaudioExclusive(app) && !btOutputActive && !bpTrack && !usbOutNow){
     int devId=(usbTarget!=null && usbTarget.device!=null)?usbTarget.device.getId():0;
     builtAa=AAudioOutput.open(wantRate,outCh,devId);
    }
    if(builtAa!=null){
     aaudio=builtAa;outCh=builtAa.channels;outSampleRate=builtAa.sampleRate;outEnc=AudioFormat.ENCODING_PCM_FLOAT;
     builtAa.setGain(focusGain*sleepGain);builtAa.setPlaying(false);builtAa.flush();
    }else{
     builtTrack=buildAudioTrack(wantRate,outCh);outSampleRate=wantRate;track=builtTrack;
     outEnc=builtTrack.getAudioFormat();
     headZero=builtTrack.getPlaybackHeadPosition()&0xffffffffL;
    }
   }
   final boolean useAa=(builtAa!=null);
   final UsbExclusive.SourceSpec ambSpec=new UsbExclusive.SourceSpec("实时声景",outSampleRate,24,outCh,0,true);
   final String ambLabel=(ambType>=0 && ambType<SleepAmbientEngine.NAMES.length)?SleepAmbientEngine.NAMES[ambType]:"助眠声景";
   final String note="0 MB "+ambLabel+" · "+(useUac?(uac.profile.bitResolution+"bit USB直驱"):(useAa?builtAa.badge():UsbExclusive.encodingName(outEnc)));
   if(specCallback!=null)main.post(()->{if(!released)specCallback.onSpec(ambSpec,note);});

   final SleepAmbientEngine synth=new SleepAmbientEngine();
   final int blockFrames=512;
   final float[] pcm=new float[blockFrames*outCh];
   final float[] scaleScratch=new float[blockFrames*outCh];
   byte[] byteBuf=(!useUac && (useAa || outEnc==AudioFormat.ENCODING_PCM_FLOAT))?null:new byte[blockFrames*outCh*4];
   float[] nsState=new float[Math.max(2,outCh)*5];
   int[] rngHolder={ditherState};
   activeDspRate=outSampleRate;activeDspCh=outCh;
   int rampTotal=startRampFrames(outSampleRate,25),rampPos=0;
   double ambModPhase=0.0;
   int floatOff=0,floatLim=0,packedOff=0,packedLen=0,packedBps=0;

   prepared=true;
   main.post(()->{if(!released)listener.prepared();});

   while(!released){
    if(useUac && !uac.healthy())throw new IllegalStateException("USB DAC disconnected");
    if(useAa && !builtAa.healthy()){aaudioRouteLost=true;throw new IllegalStateException("AAudio disconnected");}
    int seekTarget;
    synchronized(lock){seekTarget=pendingSeek;if(seekTarget>=0)pendingSeek=-1;}
    if(seekTarget>=0){
     main.post(()->{if(!released)listener.seekCompleted();});
     continue;
    }
    if(!wantPlay){
     int aaPwr=0;
     if(useUac)uac.setPlaying(false);
     else if(useAa){builtAa.setPlaying(false);aaPwr=builtAa.syncPower();if(aaPwr<0){aaudioRouteLost=true;throw new IllegalStateException("AAudio disconnected");}}
     else if(!fadingPause && builtTrack.getPlayState()==AudioTrack.PLAYSTATE_PLAYING)builtTrack.pause();
     synchronized(lock){if(!released && !wantPlay && pendingSeek<0)try{lock.wait(useAa && aaPwr>0?12:50);}catch(InterruptedException ignored){}}
     continue;
    }
    if(useUac)uac.setPlaying(true);
    else if(useAa){builtAa.setPlaying(true);if(builtAa.syncPower()<0){aaudioRouteLost=true;throw new IllegalStateException("AAudio disconnected");}}
    else if(builtTrack.getPlayState()!=AudioTrack.PLAYSTATE_PLAYING)builtTrack.play();

    if(floatOff>=floatLim){
     synth.fillStereo(pcm,0,blockFrames,outCh,outSampleRate,ambType,0.85f);
     HiFiDsp.AdvParams curAdv=advParams;
     int bm=(curAdv!=null && !curAdv.sleepSoft)?curAdv.studyBetaMode:StudyMode.BETA_OFF;
     if(bm>StudyMode.BETA_OFF){
      double rateHz=StudyMode.modulationRateHz(bm);
      double dep=(bm==StudyMode.GAMMA_40HZ)?0.12:(bm==StudyMode.BETA_STANDARD?0.14:0.09);
      double inc=2.0*Math.PI*rateHz/Math.max(8000,outSampleRate),twoPi=2.0*Math.PI;
      for(int f=0;f<blockFrames;f++){
       float m=(float)(1.0-dep*0.5*(1.0-Math.cos(ambModPhase)));
       int base=f*outCh;
       for(int c=0;c<outCh;c++)pcm[base+c]*=m;
       ambModPhase+=inc;if(ambModPhase>=twoPi)ambModPhase-=twoPi;
      }
     }
     int totalSamples=blockFrames*outCh;
     for(int i=0;i<totalSamples;i++){
      if(pcm[i]>0.708f)pcm[i]=0.708f;else if(pcm[i]<-0.708f)pcm[i]=-0.708f;
     }
     rampPos=applyRamp(pcm,blockFrames,outCh,rampPos,rampTotal);
     sampleTelemetry(pcm,0,totalSamples);
     if(liveAnalysis.isActive())liveAnalysis.push(pcm,0,totalSamples,outCh,outSampleRate,writtenFrames);
     floatOff=0;floatLim=totalSamples;packedOff=0;packedLen=0;packedBps=0;
    }

    int chunk=floatLim-floatOff,chunkFrames=chunk/outCh;
    if(useUac){
     if(packedLen==0){
      float scale=uacGain*focusGain*sleepGain;
      if(byteBuf.length<chunk*4)byteBuf=new byte[chunk*4];
      packedLen=packPcmShaped(pcm,floatOff,chunk,outCh,outEnc,scale,true,rngHolder,nsState,byteBuf,outSampleRate);
      packedOff=0;packedBps=packedLen/chunk;
     }
     int frameBytes=packedBps*outCh;
     int remFrames=(packedLen-packedOff)/frameBytes;
     int wf=uac.writeFrames(byteBuf,packedOff,remFrames);
     if(wf<0)throw new IllegalStateException("USB write error");
     if(wf>0){
      packedOff+=wf*frameBytes;writtenFrames+=wf;floatOff+=wf*outCh;
      if(packedOff>=packedLen){packedOff=0;packedLen=0;packedBps=0;}
     }else{synchronized(lock){if(!released && wantPlay && pendingSeek<0)try{lock.wait(8);}catch(InterruptedException ignored){}}}
    }else if(useAa){
     int wf=builtAa.writeFloats(pcm,floatOff,chunkFrames);
     if(wf<0){aaudioRouteLost=true;throw new IllegalStateException("AAudio write error");}
     if(wf>0){floatOff+=wf*outCh;writtenFrames+=wf;}
     else{synchronized(lock){if(!released && wantPlay && pendingSeek<0)try{lock.wait(8);}catch(InterruptedException ignored){}}}
    }else{
     int framesDone=0;
     float swScale=usbBitPerfect?sleepGain:1f;
     if(outEnc==AudioFormat.ENCODING_PCM_FLOAT){
      float[] srcBuf=pcm;int srcOff=floatOff;
      if(swScale<0.9999f){
       for(int i=0;i<chunk;i++)scaleScratch[i]=clampUnit(pcm[floatOff+i]*swScale);
       srcBuf=scaleScratch;srcOff=0;
      }
      int ws=builtTrack.write(srcBuf,srcOff,chunk,AudioTrack.WRITE_NON_BLOCKING);
      if(ws>0)framesDone=ws/outCh;
     }else{
      if(packedLen==0){
       if(byteBuf.length<chunk*4)byteBuf=new byte[chunk*4];
       packedLen=packPcmShaped(pcm,floatOff,chunk,outCh,outEnc,swScale,true,rngHolder,nsState,byteBuf,outSampleRate);
       packedOff=0;packedBps=packedLen/chunk;
      }
      int frameBytes=packedBps*outCh;
      int wb=builtTrack.write(byteBuf,packedOff,packedLen-packedOff,AudioTrack.WRITE_NON_BLOCKING);
      if(wb>0){
       framesDone=wb/frameBytes;
       packedOff+=framesDone*frameBytes;
       if(packedOff>=packedLen){packedOff=0;packedLen=0;packedBps=0;}
      }
     }
     if(framesDone>0){floatOff+=framesDone*outCh;writtenFrames+=framesDone;}
     else{synchronized(lock){if(!released && wantPlay && pendingSeek<0)try{lock.wait(10);}catch(InterruptedException ignored){}}}
    }
   }
   ditherState=rngHolder[0];
  }finally{
   if(builtAa!=null){aaudio=null;try{builtAa.close();}catch(Exception ignored){}}
   if(builtTrack!=null){try{builtTrack.pause();}catch(Exception ignored){}try{builtTrack.flush();}catch(Exception ignored){}try{builtTrack.release();}catch(Exception ignored){}}
  }
 }

 private void runLoop(){
  android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO);
  MediaExtractor extractor=new MediaExtractor();MediaDataSource http=null;MediaCodec codec=null;AudioTrack builtTrack=null;
  AAudioOutput builtAa=null;HqUpsamplerEngine hqEngine=null;
  UsbDacDriver.Session uac=uacSession;
  try{
   if(SleepMode.isAmbientSource(uri)){
    runAmbientOnlyLoop(SleepMode.ambientTypeFromUrl(uri),uac);
    return;
   }
   Context ctx=sourceContext!=null?sourceContext:app;
   HttpAudioSource hs=null;
   if(uri.startsWith("https://") || uri.startsWith("http://")){
    HttpAudioSource warm=preWarmedHttp;
    if(warm!=null && uri.equals(preWarmedUrl) && !warm.isClosed()){preWarmedHttp=null;preWarmedUrl="";hs=warm;}
    else{if(warm!=null){preWarmedHttp=null;preWarmedUrl="";warm.close();}hs=new HttpAudioSource(uri,backupUrls,headers);}
    String cacheKey=(trackKey!=null && !trackKey.isEmpty())?trackKey:uri;
    hs.setDiskCacheSink(app,cacheKey);
    if(urlRefresher!=null)hs.setUrlRefresher(urlRefresher);
    http=hs;activeHttp=hs;
   }
   NativeLosslessDecoder nativeDec=NativeLosslessDecoder.tryOpen(ctx,uri,hs,UsbExclusive.nativeLosslessDecode(app));
   if(nativeDec!=null){
    if(runNativeLoop(nativeDec,uac))return;
   }
   if(uri.startsWith("content:"))extractor.setDataSource(ctx,Uri.parse(uri),headers);
   else if(http!=null)extractor.setDataSource(http);
   else if(uri.startsWith("/"))extractor.setDataSource(uri);
   else extractor.setDataSource(uri,headers);
   MediaFormat trackFormat=null;
   for(int i=0;i<extractor.getTrackCount();i++){MediaFormat f=extractor.getTrackFormat(i);String m=f.getString(MediaFormat.KEY_MIME);if(m!=null && m.startsWith("audio/")){extractor.selectTrack(i);trackFormat=f;break;}}
   if(trackFormat==null)throw new IllegalStateException("no audio track");
   durationMs=trackFormat.containsKey(MediaFormat.KEY_DURATION)?(int)Math.max(0,trackFormat.getLong(MediaFormat.KEY_DURATION)/1000L):0;
   UsbExclusive.SourceSpec preSpec=(usbTarget!=null && usbTarget.spec!=UsbExclusive.SourceSpec.UNKNOWN)?usbTarget.spec:preProbedSpec;
   UsbExclusive.SourceSpec spec;
   if(preSpec!=null && preSpec!=UsbExclusive.SourceSpec.UNKNOWN){
    spec=UsbExclusive.fromMediaFormat(trackFormat,preSpec);
   }else if(uri.startsWith("https://") || uri.startsWith("http://")){
    spec=UsbExclusive.fromMediaFormat(trackFormat,null);
   }else{
    spec=UsbExclusive.fromMediaFormat(trackFormat,UsbExclusive.probeStreamHeader(ctx,uri));
   }
   if(spec.bitrateKbps<=0 && hintedBitrateKbps>0)spec=new UsbExclusive.SourceSpec(spec.codec,spec.sampleRate,spec.bitDepth,spec.channels,hintedBitrateKbps,spec.lossless);
   String mime=trackFormat.getString(MediaFormat.KEY_MIME);
   codec=openDecoder(mime,trackFormat);
   int inRate=trackFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE),inChannels=Math.max(1,trackFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT));
   int codecEnc=trackFormat.containsKey(MediaFormat.KEY_PCM_ENCODING)?trackFormat.getInteger(MediaFormat.KEY_PCM_ENCODING):AudioFormat.ENCODING_PCM_16BIT;
   MediaCodec.BufferInfo info=new MediaCodec.BufferInfo();
   boolean inputEnd=false,outputEnd=false,completionSent=false;
   float[] decoded=new float[8192];int decLim=0;
   for(int guard=0;guard<128 && !released && !outputEnd && decLim==0;guard++){
    if(!inputEnd){int in=codec.dequeueInputBuffer(5000);if(in>=0){ByteBuffer ib=codec.getInputBuffer(in);ib.clear();int sz=extractor.readSampleData(ib,0);if(sz<0){codec.queueInputBuffer(in,0,0,0,MediaCodec.BUFFER_FLAG_END_OF_STREAM);inputEnd=true;}else{codec.queueInputBuffer(in,0,sz,extractor.getSampleTime(),0);extractor.advance();}}}
    int out=codec.dequeueOutputBuffer(info,5000);
    if(out==MediaCodec.INFO_OUTPUT_FORMAT_CHANGED){MediaFormat of=codec.getOutputFormat();inRate=of.getInteger(MediaFormat.KEY_SAMPLE_RATE);inChannels=Math.max(1,of.getInteger(MediaFormat.KEY_CHANNEL_COUNT));codecEnc=of.containsKey(MediaFormat.KEY_PCM_ENCODING)?of.getInteger(MediaFormat.KEY_PCM_ENCODING):AudioFormat.ENCODING_PCM_16BIT;}
    else if(out>=0){
     ByteBuffer ob=codec.getOutputBuffer(out).order(ByteOrder.LITTLE_ENDIAN);ob.position(info.offset);ob.limit(info.offset+info.size);
     int preCh=uac!=null?uac.channels:targetChannels(inChannels);decoded=ensureCapacity(decoded,ob.remaining()*preCh);
     decLim=decodeToFloats(ob,codecEnc,inChannels,preCh,inRate,info.presentationTimeUs,0L,decoded);
     outputEnd=(info.flags&MediaCodec.BUFFER_FLAG_END_OF_STREAM)!=0;codec.releaseOutputBuffer(out,false);
     if(decLim>0)break;
    }
   }
   if(released)return;

   final boolean useUac=(uac!=null && uac.healthy());
   final int osMode=UsbExclusive.oversampleMode(app);
   final int fltMode=UsbExclusive.filterMode(app);
   final int hqMode=UsbExclusive.hqMode(app);
   int outCh,outEnc,bufferMs;
   boolean hqDsdOn=false,hqSincOn=false;
   int hqDsdMult=0,hqPackMode=HqUpsamplerEngine.PACK_DOP_24,hqFrameBytes=6;
   if(useUac){
    outCh=uac.channels;outSampleRate=uac.sampleRate;outEnc=uac.encoding;bufferMs=120;
    uac.setPlaying(false);uac.flush();
    if(outCh==2 && HqUpsamplerEngine.isDsdMode(hqMode)){
     if(uac.isRawDsd && uac.dsdRateHz>=2822400){
      int m=uac.dsdRateHz/44100;
      if(m==64 || m==128 || m==256){
       hqEngine=HqUpsamplerEngine.createDsd(inRate,m,true);
       if(hqEngine!=null){hqDsdOn=true;hqDsdMult=m;hqPackMode=HqUpsamplerEngine.PACK_RAW_DSD_U32;hqFrameBytes=8;}
      }
     }else if(!uac.isRawDsd && (uac.encoding==AudioFormat.ENCODING_PCM_24BIT_PACKED || uac.encoding==AudioFormat.ENCODING_PCM_32BIT)){
      int m=(uac.sampleRate==352800 && hqMode>=HqUpsamplerEngine.MODE_DSD128)?128:(uac.sampleRate==176400?64:0);
      if(m>0){
       hqEngine=HqUpsamplerEngine.createDsd(inRate,m,true);
       if(hqEngine!=null){
        hqDsdOn=true;hqDsdMult=m;
        hqPackMode=(uac.encoding==AudioFormat.ENCODING_PCM_32BIT)?HqUpsamplerEngine.PACK_DOP_32:HqUpsamplerEngine.PACK_DOP_24;
        hqFrameBytes=(uac.encoding==AudioFormat.ENCODING_PCM_32BIT)?8:6;
       }
      }
     }
    }
    if(!hqDsdOn && hqMode==HqUpsamplerEngine.MODE_SINC_1024 && outCh==2 && inRate!=outSampleRate){
     hqEngine=HqUpsamplerEngine.createPcm(inRate,outSampleRate,true);
     hqSincOn=(hqEngine!=null);
    }
   }else{
    uacSession=null;uac=null;
    outCh=targetChannels(inChannels);
    boolean bpTrack=(usbTarget!=null && usbTarget.bitPerfect());
    int wantRate=inRate;
    if(!bpTrack){
     if(hqMode==HqUpsamplerEngine.MODE_SINC_1024)wantRate=HqUpsamplerEngine.preferredSincRate(inRate,false);
     else if(osMode>0)wantRate=UsbDacDriver.desiredOutputRate(inRate,osMode);
    }
    boolean usbOutNow=(usbTarget!=null && usbTarget.device!=null && UsbExclusive.isUsb(usbTarget.device.getType())) || UsbExclusive.hasUsbOutput((AudioManager)app.getSystemService(Context.AUDIO_SERVICE));
    if(!sessionAaudioDisabled && UsbExclusive.aaudioExclusive(app) && !btOutputActive && !bpTrack && !usbOutNow){
     int devId=(usbTarget!=null && usbTarget.device!=null)?usbTarget.device.getId():0;
     builtAa=AAudioOutput.open(wantRate,outCh,devId);
     if(builtAa==null && wantRate!=inRate)builtAa=AAudioOutput.open(inRate,outCh,devId);
    }
    if(builtAa!=null){
     aaudio=builtAa;outCh=builtAa.channels;outSampleRate=builtAa.sampleRate;outEnc=AudioFormat.ENCODING_PCM_FLOAT;
     bufferMs=80;builtAa.setGain(focusGain*sleepGain);builtAa.setPlaying(false);builtAa.flush();
    }else{
     AudioTrack tAttempt=null;
     if(wantRate!=inRate){
      try{tAttempt=buildAudioTrack(wantRate,outCh);outSampleRate=wantRate;}catch(RuntimeException ignored){tAttempt=null;}
     }
     if(tAttempt==null){tAttempt=buildAudioTrack(inRate,outCh);outSampleRate=inRate;}
     builtTrack=tAttempt;track=builtTrack;
     outEnc=builtTrack.getAudioFormat();int frameBytes=builtTrack.getFormat().getFrameSizeInBytes();
     bufferMs=frameBytes>0 && outSampleRate>0?Math.max(80,(int)(builtTrack.getBufferSizeInFrames()*1000L/outSampleRate)):250;
     headZero=builtTrack.getPlaybackHeadPosition()&0xffffffffL;
    }
    if(hqMode==HqUpsamplerEngine.MODE_SINC_1024 && outCh==2 && inRate!=outSampleRate){
     hqEngine=HqUpsamplerEngine.createPcm(inRate,outSampleRate,true);
     hqSincOn=(hqEngine!=null);
    }
   }
   final boolean useAa=(builtAa!=null);
   hqDsdActive=hqDsdOn;
   int dspRate=hqDsdOn?inRate:outSampleRate;

   boolean lossless16=spec.lossless && spec.bitDepth==16;
   String fltTag=hqSincOn?"1024-Tap Poly-Sinc":(fltMode==UsbExclusive.FILTER_MIN_PHASE?"最小相位 96-Tap":"线性相位 96-Tap");
   String osTag=hqDsdOn
    ?("实时 DSD"+hqDsdMult+(uac.isRawDsd?" Raw UAC2":" DoP")+" · "+(hqDsdMult>=128?"7阶Σ-Δ":"5阶Σ-Δ"))
    :(inRate==outSampleRate?"零重采样":(outSampleRate%inRate==0?((outSampleRate/inRate)+"x 升频 · "+fltTag):(fltTag+" 重采样")));
   String note=useUac
    ?(hqDsdOn?("HQPlayer "+osTag):(uac.profile.bitResolution+"bit 原生 USB 直驱 · "+osTag))
    :(useAa?(builtAa.badge()+(inRate!=outSampleRate?(" · "+osTag):""))
     :(UsbExclusive.encodingName(outEnc)+(inRate!=outSampleRate?(" · "+osTag):"")+(outEnc==AudioFormat.ENCODING_PCM_16BIT && !lossless16?" · 5阶噪形抖动":"")));
   if(specCallback!=null){final UsbExclusive.SourceSpec s=spec;final String n=note;main.post(()->{if(!released)specCallback.onSpec(s,n);});}

   ResamplerState rsState=new ResamplerState();float[] nsState=new float[Math.max(2,outCh)*5];
   float[] pending;int floatOff=0,floatLim;
   if(!hqDsdOn && inRate!=outSampleRate && decLim>0){
    int est=(int)((long)(decLim/outCh+RS_TAPS)*outSampleRate/inRate+128)*outCh;
    pending=new float[Math.max(8192,est)];
    if(hqSincOn)floatLim=hqEngine.processPcm(decoded,0,decLim/outCh,pending,pending.length/outCh)*outCh;
    else floatLim=resampleStream(decoded,decLim,outCh,inRate,outSampleRate,fltMode,rsState,false,pending);
   }else{
    pending=decoded;floatLim=decLim;
   }
   activeDspRate=dspRate;activeDspCh=outCh;
   int rampTotal=startRampFrames(dspRate,6),rampPos=0;
   if(floatLim>0)rampPos=applyRamp(pending,floatLim/outCh,outCh,0,rampTotal);

   float[] scaleScratch=new float[outCh*2048];
   int dspDone=0,packedOff=0,packedLen=0,packedBps=0,packedConsumedSamples=0;
   byte[] byteBuf=(!useUac && (useAa || outEnc==AudioFormat.ENCODING_PCM_FLOAT))?null:new byte[Math.max(32768,pending.length*4)];
   int[] rngHolder={ditherState};long skipUntilUs=0L,drainDeadline=0L,drainTailUntilMs=0L,lastVolPollMs=0L;
   boolean firstAudioSeen=(anchorMs>0),rsFlushed=false,tailFlushed=false;
   long skippedLeadFrames=0L,trailingSilentFrames=0L;
   AudioManager sysAm=(AudioManager)app.getSystemService(Context.AUDIO_SERVICE);
   String initKey=(trackKey!=null && !trackKey.isEmpty())?trackKey:uri;
   HiFiDsp.Config initCfg=dspConfig;
   HiFiDsp.AdvParams initAdv=advParams;
   boolean initSpkSafe=!useUac && speakerSafeActive;
   boolean initOverlayOn=initAdv!=null && initAdv.hasOverlayActive();
   boolean initAdvOn=initAdv!=null && initAdv.hasActiveProcess(initCfg==null?0:initCfg.convolver);
   boolean initRunDsp=!HiFiDsp.isAbBypass() && (initSpkSafe?initOverlayOn:(initAdvOn || (initCfg!=null && !initCfg.isBitPerfectBypass()) || (!useUac && btOutputActive)));
   boolean initLim=(initSpkSafe && initOverlayOn) || configHasLimiter(initRunDsp,initCfg,initAdv);
   boolean lastHasLimiter=initLim;
   r128.beginTrack(initKey,LoudnessEngine.load(app,initKey),dspRate,initLim,false);
   prepared=true;
   main.post(()->{if(!released)listener.prepared();});

   while(!released){
    if(useUac && !uac.healthy())throw new IllegalStateException("USB DAC disconnected");
    if(useAa && !builtAa.healthy()){aaudioRouteLost=true;throw new IllegalStateException("AAudio disconnected");}
    // Commit queued gapless UI/metadata cutover at the EXACT millisecond hardware finishes Track A's last frame
    PendingTransition ptNow=pendingTransition;
    if(ptNow!=null){
     long hwPlayed=useUac?uac.playedFrames():(useAa?builtAa.playedFrames():playedFrames(builtTrack));
     if(hwPlayed>=ptNow.boundaryFrame){
      trackFrameOrigin=ptNow.boundaryFrame;
      anchorMs=0;durationMs=ptNow.durationMs;
      pendingTransition=null;gaplessActive=true;
      meterMaxPeakDb=-96f;meterClipCount=0L;dsp.resetTelemetry();
      final GaplessCallback gcb=gaplessCallback;
      final PendingTransition committed=ptNow;
      if(gcb!=null)main.post(()->{if(!released)gcb.onGaplessAdvanced(committed.next,committed.spec,committed.note);});
     }
    }
    int seekTarget;
    synchronized(lock){seekTarget=pendingSeek;if(seekTarget>=0)pendingSeek=-1;}
    if(seekTarget>=0){
     PendingTransition ptSeek=pendingTransition;
     if(ptSeek!=null){
      pendingTransition=null;
      durationMs=ptSeek.durationMs;
      seekTarget=durationMs>0?Math.min(seekTarget,durationMs):seekTarget;
      meterMaxPeakDb=-96f;meterClipCount=0L;
      final GaplessCallback gcb=gaplessCallback;
      if(gcb!=null)main.post(()->{if(!released)gcb.onGaplessAdvanced(ptSeek.next,ptSeek.spec,ptSeek.note);});
     }
     if(useUac){uac.setPlaying(false);uac.flush();}
     else if(useAa){builtAa.setPlaying(false);builtAa.flush();}
     else{if(builtTrack.getPlayState()==AudioTrack.PLAYSTATE_PLAYING)builtTrack.pause();builtTrack.flush();headZero=builtTrack.getPlaybackHeadPosition()&0xffffffffL;}
     writtenFrames=0;trackFrameOrigin=0;anchorMs=seekTarget;rsState.reset();if(hqEngine!=null)hqEngine.reset();Arrays.fill(nsState,0f);dsp.reset();liveAnalysis.reset();
     floatOff=0;floatLim=0;dspDone=0;packedOff=0;packedLen=0;packedBps=0;packedConsumedSamples=0;inputEnd=false;outputEnd=false;completionSent=false;rsFlushed=false;tailFlushed=false;
     drainDeadline=0L;drainTailUntilMs=0L;
     firstAudioSeen=true;skippedLeadFrames=0L;trailingSilentFrames=0L;
     rampTotal=Math.max(1,dspRate*(seekTarget>0?18:6)/1000);rampPos=0;
     extractor.seekTo(seekTarget*1000L,MediaExtractor.SEEK_TO_PREVIOUS_SYNC);codec.flush();
     skipUntilUs=seekTarget*1000L;
     if(wantPlay){if(useUac)uac.setPlaying(true);else if(useAa){builtAa.setPlaying(true);if(builtAa.syncPower()<0){aaudioRouteLost=true;throw new IllegalStateException("AAudio disconnected");}}else builtTrack.play();}
     main.post(()->{if(!released)listener.seekCompleted();});
     continue;
    }
    if(!wantPlay){
     drainDeadline=0L;drainTailUntilMs=0L;
     int aaPwr=0;
     if(useUac)uac.setPlaying(false);
     else if(useAa){builtAa.setPlaying(false);aaPwr=builtAa.syncPower();if(aaPwr<0){aaudioRouteLost=true;throw new IllegalStateException("AAudio disconnected");}}
     else if(!fadingPause && builtTrack.getPlayState()==AudioTrack.PLAYSTATE_PLAYING)builtTrack.pause();
     synchronized(lock){if(!released && !wantPlay && pendingSeek<0)try{lock.wait(useAa && aaPwr>0?12:50);}catch(InterruptedException ignored){}}
     continue;
    }
    if(useUac){uac.setPlaying(true);}
    else if(useAa){builtAa.setPlaying(true);if(builtAa.syncPower()<0){aaudioRouteLost=true;throw new IllegalStateException("AAudio disconnected");}}
    else if(builtTrack.getPlayState()!=AudioTrack.PLAYSTATE_PLAYING){
     builtTrack.play();
    }

    if(floatOff<floatLim){
     boolean trimSil=UsbExclusive.skipSilence(app);
     if(trimSil && !firstAudioSeen && skippedLeadFrames<(long)dspRate*12L){
      int hit=findFirstAudibleSample(pending,floatOff,floatLim,outCh,0.0008f);
      if(hit>floatOff){
       int skipF=(hit-floatOff)/outCh;
       skippedLeadFrames+=skipF;
       anchorMs+=(int)(skipF*1000L/Math.max(1,dspRate));
       floatOff=hit;dspDone=Math.max(dspDone,hit);
       if(floatOff>=floatLim){packedOff=0;packedLen=0;packedBps=0;packedConsumedSamples=0;continue;}
      }
      if(hit<floatLim){firstAudioSeen=true;rampPos=0;}
     }else if(!firstAudioSeen){firstAudioSeen=true;}
     int avail=floatLim-floatOff,chunkFrames=Math.min(avail/outCh,hqDsdOn?512:2048);
     if(chunkFrames<=0){floatOff=floatLim;packedOff=0;packedLen=0;packedBps=0;packedConsumedSamples=0;continue;}
     int chunk=chunkFrames*outCh;
     if(trimSil && firstAudioSeen && durationMs>30000 && position()>durationMs-18000){
      if(findFirstAudibleSample(pending,floatOff,floatOff+chunk,outCh,0.00012f)>=floatOff+chunk){
       trailingSilentFrames+=chunkFrames;
       if(trailingSilentFrames>=(long)dspRate*5L){
        outputEnd=true;tailFlushed=true;floatOff=floatLim;packedOff=0;packedLen=0;packedBps=0;packedConsumedSamples=0;
        drainDeadline=0L;drainTailUntilMs=0L;
        continue;
       }
      }else trailingSilentFrames=0L;
     }
     HiFiDsp.Config cfg=dspConfig;HiFiDsp.AdvParams adv=advParams;boolean btAuto=!useUac && btOutputActive;
     boolean abBypass=HiFiDsp.isAbBypass();
     boolean spkSafe=!useUac && speakerSafeActive;
     boolean forceBypass=abBypass;
     boolean earCareOn=!abBypass && !spkSafe && UsbExclusive.earCareEnabled(app);
     boolean overlayOn=adv!=null && adv.hasOverlayActive();
     boolean advOn=adv!=null && adv.hasActiveProcess(cfg==null?0:cfg.convolver);
     boolean lowBr=!spec.lossless && spec.bitrateKbps>0 && spec.bitrateKbps<=165;
     boolean runDsp=!abBypass && (spkSafe?overlayOn:(earCareOn || advOn || (cfg!=null && !cfg.isBitPerfectBypass()) || btAuto));
     boolean callDsp=runDsp || dsp.needsBypassProcess();
     lowBitrateActive=runDsp && !spkSafe && lowBr;
     boolean hasLimiter=earCareOn || (runDsp && (overlayOn || configHasLimiter(runDsp,cfg,adv)));
     if(hasLimiter!=lastHasLimiter){lastHasLimiter=hasLimiter;r128.refreshLimiterMode(hasLimiter);}
     boolean r128On=UsbExclusive.loudnessMatch(app) && !abBypass && !(adv!=null && adv.sleepSoft) && !(cfg!=null && cfg.isBitPerfectBypass() && !advOn && !btAuto);
     r128Applied=r128On;
     if(!useUac && (earCareOn || (cfg!=null && cfg.nightLoudness) || (adv!=null && (adv.sleepSoft || adv.studySteady))) && sysAm!=null){
      long nowMs=SystemClock.elapsedRealtime();
      if(nowMs-lastVolPollMs>1200L){
       lastVolPollMs=nowMs;
       try{int mv=sysAm.getStreamMaxVolume(AudioManager.STREAM_MUSIC);if(mv>0)listeningVolLevel=(float)sysAm.getStreamVolume(AudioManager.STREAM_MUSIC)/mv;}catch(Exception ignored){}
      }
     }
     float curVolLvl=listeningVolLevel;
     int abVer=HiFiDsp.abVersion();
     if(abVer!=lastSeenAbVer){lastSeenAbVer=abVer;dspInteractiveUntilMs=SystemClock.elapsedRealtime()+15000L;}
     boolean interactiveDsp=SystemClock.elapsedRealtime()<dspInteractiveUntilMs;
     if(useUac){
      if(interactiveDsp && uac.bufferedFrames()>Math.max(2048,outSampleRate/7)){
       synchronized(lock){if(!released && wantPlay && pendingSeek<0)try{lock.wait(12);}catch(InterruptedException ignored){}}
       continue;
      }
      if(packedLen==0){
       int wantDspEnd=floatOff+chunk;
       if(dspDone<wantDspEnd){
        feedAutoTune(pending,dspDone,wantDspEnd-dspDone,outCh,dspRate);
        r128.process(pending,dspDone,wantDspEnd-dspDone,outCh,dspRate,r128On,hasLimiter);
        dsp.setLiveLoudnessLufs(r128.liveLufs(r128On));
        dsp.setPostUpsampleHeadroom(hqDsdOn);
        if(callDsp)dsp.process(pending,dspDone,wantDspEnd-dspDone,outCh,dspRate,cfg,btAuto,spec.lossless,curVolLvl,forceBypass,lowBr,earCareOn,adv,spkSafe);
        else if(forceBypass || spkSafe)dsp.trackBypassEdge(pending,dspDone,wantDspEnd-dspDone,outCh);
        sampleTelemetry(pending,dspDone,wantDspEnd-dspDone);
        if(liveAnalysis.isActive()){
         long analFrame=hqDsdOn?(writtenFrames*dspRate/Math.max(1,outSampleRate)):writtenFrames;
         liveAnalysis.push(pending,dspDone,wantDspEnd-dspDone,outCh,dspRate,analFrame+(dspDone-floatOff)/outCh);
        }
        dspDone=wantDspEnd;
       }
       float scale=uacGain*focusGain*sleepGain;
       if(hqDsdOn){
        float[] srcBuf=pending;int srcOff=floatOff;
        if(scale<0.9999f){
         if(scaleScratch.length<chunk)scaleScratch=new float[chunk];
         for(int i=0;i<chunk;i++)scaleScratch[i]=clampUnit(pending[floatOff+i]*scale);
         srcBuf=scaleScratch;srcOff=0;
        }
        int maxDsdF=(int)((long)chunkFrames*outSampleRate/Math.max(1,dspRate)+128);
        if(byteBuf.length<maxDsdF*hqFrameBytes)byteBuf=new byte[maxDsdF*hqFrameBytes];
        int gotDsdF=hqEngine.processDsd(srcBuf,srcOff,chunkFrames,byteBuf,maxDsdF,hqPackMode);
        if(gotDsdF<=0){
         floatOff+=chunk;packedOff=0;packedLen=0;packedConsumedSamples=0;
         continue;
        }
        packedLen=gotDsdF*hqFrameBytes;packedOff=0;packedBps=hqFrameBytes/outCh;packedConsumedSamples=chunk;
       }else{
        boolean needDither=callDsp || r128On || inRate!=outSampleRate || scale<0.9999f || rampPos<rampTotal || (outEnc==AudioFormat.ENCODING_PCM_16BIT && !lossless16);
        if(byteBuf.length<chunk*4)byteBuf=new byte[chunk*4];
        packedLen=packPcmShaped(pending,floatOff,chunk,outCh,outEnc,scale,needDither,rngHolder,nsState,byteBuf,outSampleRate);
        packedOff=0;packedBps=packedLen/chunk;packedConsumedSamples=0;
       }
      }
      int frameBytes=hqDsdOn?hqFrameBytes:(packedBps*outCh);
      int remFrames=(packedLen-packedOff)/frameBytes;
      int wf=uac.writeFrames(byteBuf,packedOff,remFrames);
      if(wf<0)throw new IllegalStateException("USB write error");
      if(wf>0){
       packedOff+=wf*frameBytes;writtenFrames+=wf;
       if(!hqDsdOn)floatOff+=wf*outCh;
       if(packedOff>=packedLen){
        if(hqDsdOn)floatOff+=packedConsumedSamples;
        packedOff=0;packedLen=0;packedBps=0;packedConsumedSamples=0;
       }
      }else{synchronized(lock){if(!released && wantPlay && pendingSeek<0)try{lock.wait(8);}catch(InterruptedException ignored){}}}
     }else if(useAa){
      if(interactiveDsp && builtAa.bufferedFrames()>Math.max(2048,outSampleRate/7)){
       synchronized(lock){if(!released && wantPlay && pendingSeek<0)try{lock.wait(12);}catch(InterruptedException ignored){}}
       continue;
      }
      int wantDspEnd=floatOff+chunk;
      if(dspDone<wantDspEnd){
       feedAutoTune(pending,dspDone,wantDspEnd-dspDone,outCh,outSampleRate);
       r128.process(pending,dspDone,wantDspEnd-dspDone,outCh,outSampleRate,r128On,hasLimiter);dsp.setLiveLoudnessLufs(r128.liveLufs(r128On));dsp.setPostUpsampleHeadroom(false);
       if(callDsp)dsp.process(pending,dspDone,wantDspEnd-dspDone,outCh,outSampleRate,cfg,btAuto,spec.lossless,curVolLvl,forceBypass,lowBr,earCareOn,adv,spkSafe);
       else if(forceBypass || spkSafe)dsp.trackBypassEdge(pending,dspDone,wantDspEnd-dspDone,outCh);
       sampleTelemetry(pending,dspDone,wantDspEnd-dspDone);
       if(liveAnalysis.isActive())liveAnalysis.push(pending,dspDone,wantDspEnd-dspDone,outCh,outSampleRate,writtenFrames+(dspDone-floatOff)/outCh);
       dspDone=wantDspEnd;
      }
      int wf=builtAa.writeFloats(pending,floatOff,chunkFrames);
      if(wf<0){aaudioRouteLost=true;throw new IllegalStateException("AAudio write error");}
      if(wf>0){floatOff+=wf*outCh;writtenFrames+=wf;}
      else{synchronized(lock){if(!released && wantPlay && pendingSeek<0)try{lock.wait(8);}catch(InterruptedException ignored){}}}
     }else{
      if(interactiveDsp && writtenFrames-playedFrames(builtTrack)>Math.max(2048,outSampleRate/7)){
       synchronized(lock){if(!released && wantPlay && pendingSeek<0)try{lock.wait(12);}catch(InterruptedException ignored){}}
       continue;
      }
      int framesDone=0;
      float swScale=usbBitPerfect?sleepGain:1f;
      if(outEnc==AudioFormat.ENCODING_PCM_FLOAT){
       int wantDspEnd=floatOff+chunk;
       if(dspDone<wantDspEnd){
        feedAutoTune(pending,dspDone,wantDspEnd-dspDone,outCh,outSampleRate);
        r128.process(pending,dspDone,wantDspEnd-dspDone,outCh,outSampleRate,r128On,hasLimiter);dsp.setLiveLoudnessLufs(r128.liveLufs(r128On));dsp.setPostUpsampleHeadroom(false);
        if(callDsp)dsp.process(pending,dspDone,wantDspEnd-dspDone,outCh,outSampleRate,cfg,btAuto,spec.lossless,curVolLvl,forceBypass,lowBr,earCareOn,adv,spkSafe);
        else if(forceBypass || spkSafe)dsp.trackBypassEdge(pending,dspDone,wantDspEnd-dspDone,outCh);
        sampleTelemetry(pending,dspDone,wantDspEnd-dspDone);
        if(liveAnalysis.isActive())liveAnalysis.push(pending,dspDone,wantDspEnd-dspDone,outCh,outSampleRate,writtenFrames+(dspDone-floatOff)/outCh);
        dspDone=wantDspEnd;
       }
       float[] srcBuf=pending;int srcOff=floatOff;
       if(swScale<0.9999f){
        if(scaleScratch.length<chunk)scaleScratch=new float[chunk];
        for(int i=0;i<chunk;i++)scaleScratch[i]=clampUnit(pending[floatOff+i]*swScale);
        srcBuf=scaleScratch;srcOff=0;
       }
       int ws=builtTrack.write(srcBuf,srcOff,chunk,AudioTrack.WRITE_NON_BLOCKING);
       if(ws>0)framesDone=ws/outCh;
      }else{
       if(packedLen==0){
        int wantDspEnd=floatOff+chunk;
        if(dspDone<wantDspEnd){
         feedAutoTune(pending,dspDone,wantDspEnd-dspDone,outCh,outSampleRate);
         r128.process(pending,dspDone,wantDspEnd-dspDone,outCh,outSampleRate,r128On,hasLimiter);dsp.setLiveLoudnessLufs(r128.liveLufs(r128On));dsp.setPostUpsampleHeadroom(false);
         if(callDsp)dsp.process(pending,dspDone,wantDspEnd-dspDone,outCh,outSampleRate,cfg,btAuto,spec.lossless,curVolLvl,forceBypass,lowBr,earCareOn,adv,spkSafe);
         else if(forceBypass || spkSafe)dsp.trackBypassEdge(pending,dspDone,wantDspEnd-dspDone,outCh);
         sampleTelemetry(pending,dspDone,wantDspEnd-dspDone);
         if(liveAnalysis.isActive())liveAnalysis.push(pending,dspDone,wantDspEnd-dspDone,outCh,outSampleRate,writtenFrames+(dspDone-floatOff)/outCh);
         dspDone=wantDspEnd;
        }
        boolean needDither=callDsp || r128On || inRate!=outSampleRate || swScale<0.9999f || (outEnc==AudioFormat.ENCODING_PCM_16BIT && (!lossless16 || (!usbBitPerfect && focusGain<0.9999f) || rampPos<rampTotal));
        if(byteBuf.length<chunk*4)byteBuf=new byte[chunk*4];
        packedLen=packPcmShaped(pending,floatOff,chunk,outCh,outEnc,swScale,needDither,rngHolder,nsState,byteBuf,outSampleRate);
        packedOff=0;packedBps=packedLen/chunk;
       }
       int frameBytes=packedBps*outCh;
       int wb=builtTrack.write(byteBuf,packedOff,packedLen-packedOff,AudioTrack.WRITE_NON_BLOCKING);
       if(wb>0){
        framesDone=wb/frameBytes;
        packedOff+=framesDone*frameBytes;
        if(packedOff>=packedLen){packedOff=0;packedLen=0;packedBps=0;}
       }
      }
      if(framesDone>0){floatOff+=framesDone*outCh;writtenFrames+=framesDone;}
      else{synchronized(lock){if(!released && wantPlay && pendingSeek<0)try{lock.wait(10);}catch(InterruptedException ignored){}}}
     }
     continue;
    }

    if(outputEnd){
     if(!rsFlushed){
      rsFlushed=true;
      if(hqSincOn){
       int padF=512;
       float[] zeros=new float[padF*outCh];
       int need=(int)((long)padF*outSampleRate/Math.max(1,inRate)+128)*outCh;
       if(pending==decoded || pending.length<need)pending=new float[Math.max(4096,need)];
       int got=hqEngine.processPcm(zeros,0,padF,pending,pending.length/outCh)*outCh;
       if(got>0){floatOff=0;floatLim=got;dspDone=0;packedOff=0;packedLen=0;packedBps=0;packedConsumedSamples=0;continue;}
      }else if(!hqDsdOn && inRate!=outSampleRate && rsState.hasPending()){
       int need=(int)((long)(rsState.tailFrames+RS_TAPS)*outSampleRate/Math.max(1,inRate)+64)*outCh;
       if(pending==decoded || pending.length<need)pending=new float[Math.max(4096,need)];
       int got=resampleStream(null,0,outCh,inRate,outSampleRate,fltMode,rsState,true,pending);
       if(got>0){floatOff=0;floatLim=got;dspDone=0;packedOff=0;packedLen=0;packedBps=0;packedConsumedSamples=0;continue;}
      }
     }
     // True 0.000ms Sample-Exact Gapless Splice: open & decode Track B while hardware finishes Track A's tail!
     if(!tailFlushed && pendingTransition==null){
      GaplessNext gNext=takeGaplessNext();
      if(gNext!=null && !gNext.mediaUrl.isEmpty()){
       MediaExtractor nxEx=null;MediaDataSource nxHttp=null;MediaCodec nxCodec=null;
       boolean spliced=false;
       try{
        nxEx=new MediaExtractor();
        if(gNext.mediaUrl.startsWith("content:"))nxEx.setDataSource(ctx,Uri.parse(gNext.mediaUrl),gNext.headers);
        else if(gNext.mediaUrl.startsWith("https://") || gNext.mediaUrl.startsWith("http://")){
         HttpAudioSource warm=gNext.httpSupplier!=null?gNext.httpSupplier.take(gNext.mediaUrl):null;
         HttpAudioSource nxHs=(warm!=null && !warm.isClosed())?warm:new HttpAudioSource(gNext.mediaUrl,gNext.backupUrls,gNext.headers);
         nxHs.setDiskCacheSink(app,gNext.trackUrl.isEmpty()?gNext.mediaUrl:gNext.trackUrl);
         if(gNext.urlRefresher!=null)nxHs.setUrlRefresher(gNext.urlRefresher);
         nxHttp=nxHs;
         nxEx.setDataSource(nxHttp);
        }else if(gNext.mediaUrl.startsWith("/"))nxEx.setDataSource(gNext.mediaUrl);
        else nxEx.setDataSource(gNext.mediaUrl,gNext.headers);
        MediaFormat nxFmt=null;
        for(int ti=0;ti<nxEx.getTrackCount();ti++){MediaFormat tf=nxEx.getTrackFormat(ti);String tm=tf.getString(MediaFormat.KEY_MIME);if(tm!=null && tm.startsWith("audio/")){nxEx.selectTrack(ti);nxFmt=tf;break;}}
        if(nxFmt!=null){
         int nxDur=nxFmt.containsKey(MediaFormat.KEY_DURATION)?(int)Math.max(0,nxFmt.getLong(MediaFormat.KEY_DURATION)/1000L):0;
         boolean durOk=(gNext.expectedMs<=0 || nxDur<=0 || nxDur+5000>=gNext.expectedMs);
         if(durOk){
          String nxMime=nxFmt.getString(MediaFormat.KEY_MIME);
          nxCodec=openDecoder(nxMime,nxFmt);
          int nxRate=nxFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE);
          int nxCh=Math.max(1,nxFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT));
          int nxEnc=nxFmt.containsKey(MediaFormat.KEY_PCM_ENCODING)?nxFmt.getInteger(MediaFormat.KEY_PCM_ENCODING):AudioFormat.ENCODING_PCM_16BIT;
          boolean nxInEnd=false,nxOutEnd=false;
          int nxDecLim=0;
          for(int guard=0;guard<128 && !released && !nxOutEnd && nxDecLim==0;guard++){
           if(!nxInEnd){int inI=nxCodec.dequeueInputBuffer(5000);if(inI>=0){ByteBuffer ib=nxCodec.getInputBuffer(inI);ib.clear();int sz=nxEx.readSampleData(ib,0);if(sz<0){nxCodec.queueInputBuffer(inI,0,0,0,MediaCodec.BUFFER_FLAG_END_OF_STREAM);nxInEnd=true;}else{nxCodec.queueInputBuffer(inI,0,sz,nxEx.getSampleTime(),0);nxEx.advance();}}}
           int outI=nxCodec.dequeueOutputBuffer(info,5000);
           if(outI==MediaCodec.INFO_OUTPUT_FORMAT_CHANGED){MediaFormat of=nxCodec.getOutputFormat();nxRate=of.getInteger(MediaFormat.KEY_SAMPLE_RATE);nxCh=Math.max(1,of.getInteger(MediaFormat.KEY_CHANNEL_COUNT));nxEnc=of.containsKey(MediaFormat.KEY_PCM_ENCODING)?of.getInteger(MediaFormat.KEY_PCM_ENCODING):AudioFormat.ENCODING_PCM_16BIT;}
           else if(outI>=0){
            ByteBuffer ob=nxCodec.getOutputBuffer(outI).order(ByteOrder.LITTLE_ENDIAN);ob.position(info.offset);ob.limit(info.offset+info.size);
            decoded=ensureCapacity(decoded,ob.remaining()*outCh);
            nxDecLim=decodeToFloats(ob,nxEnc,nxCh,outCh,nxRate,info.presentationTimeUs,0L,decoded);
            nxOutEnd=(info.flags&MediaCodec.BUFFER_FLAG_END_OF_STREAM)!=0;nxCodec.releaseOutputBuffer(outI,false);
            if(nxDecLim>0)break;
           }
          }
          boolean clockMatch=(hqDsdOn || hqSincOn)?(nxRate==inRate):(useUac?(UsbDacDriver.desiredOutputRate(nxRate,osMode)==outSampleRate):(usbBitPerfect?(nxRate==outSampleRate):true));
          boolean chMatch=(useUac?uac.channels:(useAa?builtAa.channels:targetChannels(nxCh)))==outCh;
          if(nxDecLim>0 && clockMatch && chMatch && !released){
           // Save Track A's R128 loudness & switch live stream cleanly to Track B without pausing hardware!
           r128.saveIfReady(app);
           UsbExclusive.SourceSpec nxSpec=UsbExclusive.fromMediaFormat(nxFmt,UsbExclusive.SourceSpec.UNKNOWN);
           if(nxSpec.bitrateKbps<=0 && gNext.bitrateKbps>0)nxSpec=new UsbExclusive.SourceSpec(nxSpec.codec,nxSpec.sampleRate,nxSpec.bitDepth,nxSpec.channels,gNext.bitrateKbps,nxSpec.lossless);
           String nxOsTag=hqDsdOn?osTag:(nxRate==outSampleRate?"零重采样":(outSampleRate%nxRate==0?((outSampleRate/nxRate)+"x 升频 · "+fltTag):(fltTag+" 重采样")));
           String nxNote=useUac
            ?(hqDsdOn?("HQPlayer 0ms无缝 · "+nxOsTag):(uac.profile.bitResolution+"bit 原生 USB 直驱 · 0ms无缝 · "+nxOsTag))
            :(useAa?(builtAa.badge()+" · 0ms无缝"+(nxRate!=outSampleRate?(" · "+nxOsTag):""))
             :(UsbExclusive.encodingName(outEnc)+" · 0ms无缝"+(nxRate!=outSampleRate?(" · "+nxOsTag):"")));
           try{codec.stop();}catch(Exception ignored){}try{codec.release();}catch(Exception ignored){}
           try{extractor.release();}catch(Exception ignored){}
           if(http!=null)try{http.close();}catch(Exception ignored){}
           codec=nxCodec;extractor=nxEx;http=nxHttp;activeHttp=(nxHttp instanceof HttpAudioSource)?(HttpAudioSource)nxHttp:null;
           uri=gNext.mediaUrl;headers=gNext.headers;trackKey=gNext.trackUrl;urlRefresher=gNext.urlRefresher;
           inRate=nxRate;inChannels=nxCh;codecEnc=nxEnc;spec=nxSpec;lossless16=spec.lossless && spec.bitDepth==16;
           dspRate=hqDsdOn?inRate:outSampleRate;
           activeDspRate=dspRate;activeDspCh=outCh;
           inputEnd=nxInEnd;outputEnd=nxOutEnd;rsFlushed=false;tailFlushed=false;drainDeadline=0L;drainTailUntilMs=0L;
           firstAudioSeen=false;skippedLeadFrames=0L;trailingSilentFrames=0L;rsState.reset();
           HiFiDsp.Config cNow=dspConfig;HiFiDsp.AdvParams aNow=advParams;
           boolean spkNow=!useUac && speakerSafeActive;
           boolean ovNow=aNow!=null && aNow.hasOverlayActive();
           boolean aNowOn=aNow!=null && aNow.hasActiveProcess(cNow==null?0:cNow.convolver);
           boolean runDspNow=!HiFiDsp.isAbBypass() && (spkNow?ovNow:(aNowOn || (cNow!=null && !cNow.isBitPerfectBypass()) || (!useUac && btOutputActive)));
           boolean limNow=(spkNow && ovNow) || configHasLimiter(runDspNow,cNow,aNow);
           lastHasLimiter=limNow;
           String nxKey=gNext.trackUrl.isEmpty()?gNext.mediaUrl:gNext.trackUrl;
           r128.beginTrack(nxKey,LoudnessEngine.load(app,nxKey),dspRate,limNow,true);
           armAutoTune(false,"");
           pendingTransition=new PendingTransition(writtenFrames,gNext,nxDur,nxSpec,nxNote);
           if(!hqDsdOn && inRate!=outSampleRate){
            int need=(int)((long)(nxDecLim/outCh+RS_TAPS)*outSampleRate/inRate+128)*outCh;
            if(pending==decoded || pending.length<need)pending=new float[Math.max(16384,need)];
            if(hqSincOn)floatLim=hqEngine.processPcm(decoded,0,nxDecLim/outCh,pending,pending.length/outCh)*outCh;
            else floatLim=resampleStream(decoded,nxDecLim,outCh,inRate,outSampleRate,fltMode,rsState,false,pending);
           }else{pending=decoded;floatLim=nxDecLim;}
           floatOff=0;dspDone=0;packedOff=0;packedLen=0;packedBps=0;packedConsumedSamples=0;
           spliced=true;
          }
         }
        }
       }catch(Throwable ignored){}
       if(spliced)continue;
       if(nxCodec!=null){try{nxCodec.stop();}catch(Exception ignored){}try{nxCodec.release();}catch(Exception ignored){}}
       if(nxEx!=null)try{nxEx.release();}catch(Exception ignored){}
       if(nxHttp!=null)try{nxHttp.close();}catch(Exception ignored){}
      }
     }
     if(!tailFlushed){
      tailFlushed=true;
      HiFiDsp.Config cfg=dspConfig;HiFiDsp.AdvParams adv=advParams;boolean btAuto=!useUac && btOutputActive;
      boolean spkSafe=!useUac && speakerSafeActive;
      boolean fdnOn=!HiFiDsp.isAbBypass() && !spkSafe && adv!=null && HallFdnEngine.resolveEffectiveMode(adv.hallFdnMode,cfg==null?0:cfg.convolver)>0;
      boolean overlayOn=!HiFiDsp.isAbBypass() && adv!=null && adv.hasOverlayActive();
      boolean hasDsp=!HiFiDsp.isAbBypass() && (spkSafe?overlayOn:(fdnOn || (adv!=null && adv.hasActiveProcess(cfg==null?0:cfg.convolver)) || (cfg!=null && !cfg.isBitPerfectBypass()) || btAuto));
      int tailFrames=hasDsp?Math.max(Convolver.BLOCK+384,dsp.latencyFrames()+128):0;
      if(hqDsdOn)tailFrames=Math.max(tailFrames,600);
      if(fdnOn)tailFrames=Math.max(tailFrames,Math.min(dspRate,dspRate*3/4));
      if(!useUac && btOutputActive)tailFrames=Math.max(tailFrames,Math.min(16384,Math.max(1024,dspRate/4)));
      if(tailFrames>0 && outCh>0){
       int need=tailFrames*outCh;
       if(pending.length<need)pending=new float[need];
       Arrays.fill(pending,0,need,0f);
       floatOff=0;floatLim=need;dspDone=0;packedOff=0;packedLen=0;packedBps=0;packedConsumedSamples=0;
       continue;
      }
     }
     long now=SystemClock.elapsedRealtime();
     long remFrames=useUac
      ?Math.max((long)uac.bufferedFrames(),Math.max(0L,writtenFrames-uac.playedFrames()))
      :(useAa?Math.max((long)builtAa.bufferedFrames(),Math.max(0L,writtenFrames-builtAa.playedFrames()))
       :Math.max(0L,writtenFrames-playedFrames(builtTrack)));
     if(drainDeadline==0L){
      int extraMs=useUac?1800:(useAa?900:(btOutputActive?1600:1200));
      drainDeadline=now+computeDrainWaitMs(remFrames,outSampleRate,extraMs);
     }
     boolean hwEmpty=useUac?(uac.bufferedFrames()==0 && uac.playedFrames()>=writtenFrames)
      :(useAa?(builtAa.bufferedFrames()==0 && builtAa.playedFrames()>=writtenFrames):(playedFrames(builtTrack)>=writtenFrames));
     if(hwEmpty && drainTailUntilMs==0L){
      drainTailUntilMs=now+(useUac?150L:(useAa?60L:(btOutputActive?220L:60L)));
     }
     if((hwEmpty && now>=drainTailUntilMs) || now>=drainDeadline){
      PendingTransition ptEnd=pendingTransition;
      if(ptEnd!=null){
       trackFrameOrigin=ptEnd.boundaryFrame;anchorMs=0;durationMs=ptEnd.durationMs;pendingTransition=null;
       final GaplessCallback gcb=gaplessCallback;
       if(gcb!=null)main.post(()->{if(!released)gcb.onGaplessAdvanced(ptEnd.next,ptEnd.spec,ptEnd.note);});
      }
      if(!completionSent){
       r128.saveIfReady(app);
       completionSent=true;wantPlay=false;
       if(useUac)uac.setPlaying(false);else if(useAa)builtAa.setPlaying(false);else builtTrack.pause();
       main.post(()->{if(!released)listener.completed();});
      }
     }else{
      synchronized(lock){if(!released && wantPlay && pendingSeek<0)try{lock.wait(15);}catch(InterruptedException ignored){}}
     }
     continue;
    }

    // Batch-decode up to ~350ms per cycle so background CPU wakes less often and hardware/USB buffers stay full.
    int batchSamples=0;
    for(int cycle=0;cycle<12 && !released && !outputEnd && batchSamples<outCh*16384 && pendingSeek<0;cycle++){
     for(int k=0;k<3 && !inputEnd;k++){
      int in=codec.dequeueInputBuffer(0);if(in<0)break;
      ByteBuffer ib=codec.getInputBuffer(in);ib.clear();int sz=extractor.readSampleData(ib,0);
      if(sz<0){codec.queueInputBuffer(in,0,0,0,MediaCodec.BUFFER_FLAG_END_OF_STREAM);inputEnd=true;}
      else{codec.queueInputBuffer(in,0,sz,extractor.getSampleTime(),0);extractor.advance();}
     }
     int out=codec.dequeueOutputBuffer(info,batchSamples==0?6000:0);
     if(out==MediaCodec.INFO_OUTPUT_FORMAT_CHANGED){
      MediaFormat of=codec.getOutputFormat();inRate=of.getInteger(MediaFormat.KEY_SAMPLE_RATE);inChannels=Math.max(1,of.getInteger(MediaFormat.KEY_CHANNEL_COUNT));
      codecEnc=of.containsKey(MediaFormat.KEY_PCM_ENCODING)?of.getInteger(MediaFormat.KEY_PCM_ENCODING):AudioFormat.ENCODING_PCM_16BIT;
     }else if(out>=0){
      ByteBuffer ob=codec.getOutputBuffer(out).order(ByteOrder.LITTLE_ENDIAN);ob.position(info.offset);ob.limit(info.offset+info.size);
      int maxMore=ob.remaining()*outCh;
      decoded=ensureCapacity(decoded,batchSamples+maxMore);
      int got=decodeToFloatsAppend(ob,codecEnc,inChannels,outCh,inRate,info.presentationTimeUs,skipUntilUs,decoded,batchSamples);
      if(got>0)skipUntilUs=0L;
      batchSamples+=got;
      outputEnd=(info.flags&MediaCodec.BUFFER_FLAG_END_OF_STREAM)!=0;codec.releaseOutputBuffer(out,false);
      if(outputEnd){
       PendingTransition ptEof=pendingTransition;
       long originF=ptEof!=null?ptEof.boundaryFrame:trackFrameOrigin;
       int curDur=ptEof!=null?ptEof.durationMs:durationMs;
       int curAnc=ptEof!=null?0:anchorMs;
       long playedPartMs=outSampleRate>0?(Math.max(0L,writtenFrames-originF)*1000L/outSampleRate):0L;
       long queuedPartMs=dspRate>0?(((long)(floatLim-floatOff+batchSamples)/outCh)*1000L/dspRate):0L;
       int decodedMs=(outSampleRate>0)?(curAnc+(int)(playedPartMs+queuedPartMs)):position();
       if(curDur>0 && decodedMs+3500<curDur && (uri.startsWith("https://") || uri.startsWith("http://"))){
        HttpAudioSource curHs=activeHttp;
        boolean netCut=(curHs==null) || curHs.hadIoError() || (decodedMs+20000<curDur && curHs.knownLength()>0 && curHs.maxReadEnd()+65536L<curHs.knownLength());
        if(netCut)throw new java.io.IOException("premature network stream EOF at "+decodedMs+"/"+curDur);
       }
       drainDeadline=0L;drainTailUntilMs=0L;
      }
     }else{
      if(batchSamples==0 && !inputEnd){
       int in=codec.dequeueInputBuffer(4000);
       if(in>=0){ByteBuffer ib=codec.getInputBuffer(in);ib.clear();int sz=extractor.readSampleData(ib,0);if(sz<0){codec.queueInputBuffer(in,0,0,0,MediaCodec.BUFFER_FLAG_END_OF_STREAM);inputEnd=true;}else{codec.queueInputBuffer(in,0,sz,extractor.getSampleTime(),0);extractor.advance();}}
      }
      break;
     }
    }
    floatOff=0;dspDone=0;packedOff=0;packedLen=0;packedBps=0;packedConsumedSamples=0;
    if(batchSamples>0){
     if(!hqDsdOn && inRate!=outSampleRate){
      int need=(int)((long)(batchSamples/outCh+RS_TAPS)*outSampleRate/inRate+128)*outCh;
      if(pending==decoded || pending.length<need)pending=new float[Math.max(16384,need)];
      if(hqSincOn)floatLim=hqEngine.processPcm(decoded,0,batchSamples/outCh,pending,pending.length/outCh)*outCh;
      else floatLim=resampleStream(decoded,batchSamples,outCh,inRate,outSampleRate,fltMode,rsState,false,pending);
     }else{
      pending=decoded;floatLim=batchSamples;
     }
     if(floatLim>0)rampPos=applyRamp(pending,floatLim/outCh,outCh,rampPos,rampTotal);
    }else floatLim=0;
   }
   ditherState=rngHolder[0];
  }catch(Throwable t){
   if(!released){
    if(!prepared && uac==null && !SleepMode.isAmbientSource(uri)){
     main.post(()->{if(released)return;try{AudioPlayer fb=new AudioPlayer.Native(app,listener);fallback=fb;if(specCallback!=null)specCallback.onSpec(usbTarget!=null?usbTarget.spec:UsbExclusive.SourceSpec.UNKNOWN,"已自动回退兼容引擎");fb.source(sourceContext!=null?sourceContext:app,uri,headers);fb.volume(focusGain*sleepGain);fb.prepare();}catch(Exception e){listener.failed();}});
    }else main.post(()->{if(!released)listener.failed();});
   }
  }finally{
   dopActive=false;hqDsdActive=false;
   r128.saveIfReady(app);
   if(hqEngine!=null)try{hqEngine.close();}catch(Exception ignored){}
   if(uac!=null && !released)uac.setPlaying(false);
   if(builtAa!=null){aaudio=null;try{builtAa.close();}catch(Exception ignored){}}
   if(builtTrack!=null){try{builtTrack.pause();}catch(Exception ignored){}try{builtTrack.flush();}catch(Exception ignored){}try{builtTrack.release();}catch(Exception ignored){}}
   if(codec!=null){try{codec.stop();}catch(Exception ignored){}try{codec.release();}catch(Exception ignored){}}
   try{extractor.release();}catch(Exception ignored){}
   if(http!=null)try{http.close();}catch(Exception ignored){}
   activeHttp=null;
  }
 }

 private static int decodeNativeSamples(NativeLosslessDecoder dec,float[] dst,int outCh)throws java.io.IOException{
  int maxF=Math.min(4096,dst.length/Math.max(2,outCh));
  int frames=dec.readFloatPcm(dst,maxF);
  if(frames<=0)return frames;
  int inCh=dec.channels;
  if(inCh==outCh)return frames*outCh;
  if(inCh==1 && outCh==2){
   for(int f=frames-1;f>=0;f--){float s=dst[f];dst[f*2]=s;dst[f*2+1]=s;}
   return frames*2;
  }
  if(inCh==2 && outCh==1){
   for(int f=0;f<frames;f++)dst[f]=0.5f*(dst[f*2]+dst[f*2+1]);
   return frames;
  }
  return frames*inCh;
 }

 /**
  * Native Bit-Exact Lossless Playback Loop (WAV 16/24/32-bit, pure-C RFC 9639 16/24-bit FLAC, DSD64/128 DoP v1.1 & 128-tap+BW4 PCM).
  * Returns false before prepare if an unsupported non-DSD stream should fall back seamlessly to MediaCodec.
  */
 private boolean runNativeLoop(NativeLosslessDecoder dec,UsbDacDriver.Session uac)throws Exception{
  AudioTrack builtTrack=null;
  AAudioOutput builtAa=null;
  HqUpsamplerEngine hqEngine=null;
  try{
   final UsbExclusive.SourceSpec spec=dec.spec;
   durationMs=dec.durationMs;
   final boolean useUac=(uac!=null && uac.healthy());
   HiFiDsp.Config initCfg=dspConfig;HiFiDsp.AdvParams initAdv=advParams;
   boolean wantBitPerfect=!UsbExclusive.earCareEnabled(app) && !SleepMode.isActive(app) && sleepGain>=0.999f && (HiFiDsp.isAbBypass() || ((initCfg==null || initCfg.isBitPerfectBypass()) && (initAdv==null || !initAdv.hasActiveProcess(initCfg==null?0:initCfg.convolver))));
   boolean dopHwVolOk=useUac && (uac.hardwareVolumeActive() || UsbExclusive.uacVolume(app)==100);
   boolean rawDsdEligible=dec.isDsd() && useUac && uac.isRawDsd && UsbExclusive.usbRawDsdEnabled(app) && wantBitPerfect && dopHwVolOk
    && (uac.dsdRateHz==dec.dsdBitRate);
   boolean dopEligible=!rawDsdEligible && dec.isDsd() && useUac && !uac.isRawDsd && UsbExclusive.dsdDopEnabled(app) && wantBitPerfect && dopHwVolOk
    && (uac.sampleRate==dec.dopCarrierRate())
    && (uac.encoding==AudioFormat.ENCODING_PCM_24BIT_PACKED || uac.encoding==AudioFormat.ENCODING_PCM_32BIT);

   // Path A: True DSD64/128/256 Native Raw DSD_U32_BE or DoP v1.1 Bit-Exact Hardware Passthrough (zero DSP/volume/resampling)
   if(rawDsdEligible || dopEligible){
    dopActive=true;
    outSampleRate=uac.sampleRate;
    uac.setPlaying(false);uac.flush();
    String dsdLabel=dec.dsdBitRate>=11289600?"DSD256":(dec.dsdBitRate>=5644800?"DSD128":"DSD64");
    String dopNote=rawDsdEligible
     ?(dsdLabel+" UAC2 原生 Raw DSD 硬件直通 · 32bit 源码零改动")
     :(dsdLabel+" DoP v1.1 硬件直通 · "+uac.profile.bitResolution+"bit 源码零改动");
    if(specCallback!=null){final UsbExclusive.SourceSpec s=spec;final String n=dopNote;main.post(()->{if(!released)specCallback.onSpec(s,n);});}
    int frameBytes=rawDsdEligible?8:((uac.encoding==AudioFormat.ENCODING_PCM_32BIT?4:3)*2);
    byte[] dopBuf=new byte[1024*frameBytes];
    int dopOff=0,dopLen=0;
    boolean outputEnd=false,completionSent=false;
    long drainDeadline=0L,drainTailUntilMs=0L;
    prepared=true;
    main.post(()->{if(!released)listener.prepared();});
    while(!released){
     if(!uac.healthy())throw new IllegalStateException("USB DAC disconnected");
     int seekTarget;
     synchronized(lock){seekTarget=pendingSeek;if(seekTarget>=0)pendingSeek=-1;}
     if(seekTarget>=0){
      uac.setPlaying(false);uac.flush();
      writtenFrames=0;trackFrameOrigin=0;anchorMs=seekTarget;
      dec.seekToMs(seekTarget);dopOff=0;dopLen=0;outputEnd=false;completionSent=false;drainDeadline=0L;drainTailUntilMs=0L;
      if(wantPlay)uac.setPlaying(true);
      main.post(()->{if(!released)listener.seekCompleted();});
      continue;
     }
     if(!wantPlay){
      uac.setPlaying(false);
      synchronized(lock){if(!released && !wantPlay && pendingSeek<0)try{lock.wait(50);}catch(InterruptedException ignored){}}
      continue;
     }
     uac.setPlaying(true);
     if(dopOff<dopLen){
      int remFrames=(dopLen-dopOff)/frameBytes;
      int wf=uac.writeFrames(dopBuf,dopOff,remFrames);
      if(wf<0)throw new IllegalStateException("USB DSD write error");
      if(wf>0){dopOff+=wf*frameBytes;writtenFrames+=wf;if(dopOff>=dopLen){dopOff=0;dopLen=0;}}
      else{synchronized(lock){if(!released && wantPlay && pendingSeek<0)try{lock.wait(8);}catch(InterruptedException ignored){}}}
      continue;
     }
     if(outputEnd){
      long now=SystemClock.elapsedRealtime();
      long remFrames=Math.max((long)uac.bufferedFrames(),Math.max(0L,writtenFrames-uac.playedFrames()));
      if(drainDeadline==0L)drainDeadline=now+computeDrainWaitMs(remFrames,outSampleRate,1800);
      boolean hwEmpty=(uac.bufferedFrames()==0 && uac.playedFrames()>=writtenFrames);
      if(hwEmpty && drainTailUntilMs==0L)drainTailUntilMs=now+150L;
      if((hwEmpty && now>=drainTailUntilMs) || now>=drainDeadline){
       if(!completionSent){
        completionSent=true;wantPlay=false;uac.setPlaying(false);
        main.post(()->{if(!released)listener.completed();});
       }
      }else{synchronized(lock){if(!released && wantPlay && pendingSeek<0)try{lock.wait(15);}catch(InterruptedException ignored){}}}
      continue;
     }
     int got=rawDsdEligible?dec.readRawDsdU32Bytes(dopBuf,1024):dec.readDopBytes(dopBuf,1024,uac.encoding);
     if(got<=0){outputEnd=true;drainDeadline=0L;drainTailUntilMs=0L;}
     else{dopOff=0;dopLen=got*frameBytes;}
    }
    return true;
   }

   // Path B: Native Bit-Exact Float PCM (WAV 16/24/32-bit, pure-C RFC 9639 16/24-bit FLAC, DSD 128-tap+BW4 -> 88.2/176.4/352.8kHz)
   final int inRate=dec.pcmSampleRate;
   final int inChannels=dec.channels;
   final int osMode=UsbExclusive.oversampleMode(app);
   final int fltMode=UsbExclusive.filterMode(app);
   final int hqMode=UsbExclusive.hqMode(app);
   int preCh=useUac?uac.channels:targetChannels(inChannels);
   float[] decoded=new float[Math.max(32768,16384*preCh)];
   int decLim=decodeNativeSamples(dec,decoded,preCh);
   if(decLim<=0){
    if(dec.isDsd())throw new IllegalStateException("empty DSD stream");
    return false; // graceful pre-prepare fallback to MediaCodec for exotic FLAC/WAV variants
   }
   if(released)return true;

   int outCh,outEnc;
   boolean hqDsdOn=false,hqSincOn=false;
   int hqDsdMult=0,hqPackMode=HqUpsamplerEngine.PACK_DOP_24,hqFrameBytes=6;
   if(useUac){
    outCh=uac.channels;outSampleRate=uac.sampleRate;outEnc=uac.encoding;
    uac.setPlaying(false);uac.flush();
    if(outCh==2 && HqUpsamplerEngine.isDsdMode(hqMode)){
     if(uac.isRawDsd && uac.dsdRateHz>=2822400){
      int m=uac.dsdRateHz/44100;
      if(m==64 || m==128 || m==256){
       hqEngine=HqUpsamplerEngine.createDsd(inRate,m,true);
       if(hqEngine!=null){hqDsdOn=true;hqDsdMult=m;hqPackMode=HqUpsamplerEngine.PACK_RAW_DSD_U32;hqFrameBytes=8;}
      }
     }else if(!uac.isRawDsd && (uac.encoding==AudioFormat.ENCODING_PCM_24BIT_PACKED || uac.encoding==AudioFormat.ENCODING_PCM_32BIT)){
      int m=(uac.sampleRate==352800 && hqMode>=HqUpsamplerEngine.MODE_DSD128)?128:(uac.sampleRate==176400?64:0);
      if(m>0){
       hqEngine=HqUpsamplerEngine.createDsd(inRate,m,true);
       if(hqEngine!=null){
        hqDsdOn=true;hqDsdMult=m;
        hqPackMode=(uac.encoding==AudioFormat.ENCODING_PCM_32BIT)?HqUpsamplerEngine.PACK_DOP_32:HqUpsamplerEngine.PACK_DOP_24;
        hqFrameBytes=(uac.encoding==AudioFormat.ENCODING_PCM_32BIT)?8:6;
       }
      }
     }
    }
    if(!hqDsdOn && hqMode==HqUpsamplerEngine.MODE_SINC_1024 && outCh==2 && inRate!=outSampleRate){
     hqEngine=HqUpsamplerEngine.createPcm(inRate,outSampleRate,true);
     hqSincOn=(hqEngine!=null);
    }
   }else{
    uacSession=null;uac=null;
    outCh=targetChannels(inChannels);
    boolean bpTrack=(usbTarget!=null && usbTarget.bitPerfect());
    int wantRate=inRate;
    if(!bpTrack){
     if(hqMode==HqUpsamplerEngine.MODE_SINC_1024)wantRate=HqUpsamplerEngine.preferredSincRate(inRate,false);
     else if(osMode>0)wantRate=UsbDacDriver.desiredOutputRate(inRate,osMode);
    }
    boolean usbOutNow=(usbTarget!=null && usbTarget.device!=null && UsbExclusive.isUsb(usbTarget.device.getType())) || UsbExclusive.hasUsbOutput((AudioManager)app.getSystemService(Context.AUDIO_SERVICE));
    if(!sessionAaudioDisabled && UsbExclusive.aaudioExclusive(app) && !btOutputActive && !bpTrack && !usbOutNow){
     int devId=(usbTarget!=null && usbTarget.device!=null)?usbTarget.device.getId():0;
     builtAa=AAudioOutput.open(wantRate,outCh,devId);
     if(builtAa==null && wantRate!=inRate)builtAa=AAudioOutput.open(inRate,outCh,devId);
    }
    if(builtAa!=null){
     aaudio=builtAa;outCh=builtAa.channels;outSampleRate=builtAa.sampleRate;outEnc=AudioFormat.ENCODING_PCM_FLOAT;
     builtAa.setGain(focusGain*sleepGain);builtAa.setPlaying(false);builtAa.flush();
    }else{
     AudioTrack tAttempt=null;
     if(wantRate!=inRate){
      try{tAttempt=buildAudioTrack(wantRate,outCh);outSampleRate=wantRate;}catch(RuntimeException ignored){tAttempt=null;}
     }
     if(tAttempt==null){tAttempt=buildAudioTrack(inRate,outCh);outSampleRate=inRate;}
     builtTrack=tAttempt;track=builtTrack;
     outEnc=builtTrack.getAudioFormat();
     headZero=builtTrack.getPlaybackHeadPosition()&0xffffffffL;
    }
    if(hqMode==HqUpsamplerEngine.MODE_SINC_1024 && outCh==2 && inRate!=outSampleRate){
     hqEngine=HqUpsamplerEngine.createPcm(inRate,outSampleRate,true);
     hqSincOn=(hqEngine!=null);
    }
   }
   final boolean useAa=(builtAa!=null);
   hqDsdActive=hqDsdOn;
   final int dspRate=hqDsdOn?inRate:outSampleRate;

   boolean lossless16=spec.lossless && spec.bitDepth==16;
   String fltTag=hqSincOn?"1024-Tap Poly-Sinc":(fltMode==UsbExclusive.FILTER_MIN_PHASE?"最小相位 96-Tap":"线性相位 96-Tap");
   String osTag=hqDsdOn
    ?("实时 DSD"+hqDsdMult+(uac.isRawDsd?" Raw UAC2":" DoP")+" · "+(hqDsdMult>=128?"7阶Σ-Δ":"5阶Σ-Δ"))
    :(inRate==outSampleRate?"零重采样":(outSampleRate%inRate==0?((outSampleRate/inRate)+"x 升频 · "+fltTag):(fltTag+" 重采样")));
   String decTag=dec.isDsd()?((dec.dsdBitRate>=11289600?"DSD256→352.8kHz":(dec.dsdBitRate>=5644800?"DSD128→176.4kHz":"DSD64→88.2kHz"))+" 128阶+BW4 硬解"):(dec.format==NativeLosslessDecoder.FMT_FLAC?("纯C无损硬解 "+dec.bitDepth+"bit"):("原生WAV "+dec.bitDepth+"bit"));
   String note=decTag+" · "+(useUac
    ?(hqDsdOn?("HQPlayer "+osTag):(uac.profile.bitResolution+"bit USB直驱 · "+osTag))
    :(useAa?(builtAa.badge()+(inRate!=outSampleRate?(" · "+osTag):""))
     :(UsbExclusive.encodingName(outEnc)+(inRate!=outSampleRate?(" · "+osTag):""))));
   if(specCallback!=null){final UsbExclusive.SourceSpec s=spec;final String n=note;main.post(()->{if(!released)specCallback.onSpec(s,n);});}

   ResamplerState rsState=new ResamplerState();float[] nsState=new float[Math.max(2,outCh)*5];
   float[] pending;int floatOff=0,floatLim;
   if(!hqDsdOn && inRate!=outSampleRate){
    int est=(int)((long)(decLim/outCh+RS_TAPS)*outSampleRate/inRate+128)*outCh;
    pending=new float[Math.max(16384,est)];
    if(hqSincOn)floatLim=hqEngine.processPcm(decoded,0,decLim/outCh,pending,pending.length/outCh)*outCh;
    else floatLim=resampleStream(decoded,decLim,outCh,inRate,outSampleRate,fltMode,rsState,false,pending);
   }else{
    pending=decoded;floatLim=decLim;
   }
   activeDspRate=dspRate;activeDspCh=outCh;
   int rampTotal=startRampFrames(dspRate,6),rampPos=0;
   if(floatLim>0)rampPos=applyRamp(pending,floatLim/outCh,outCh,0,rampTotal);

   float[] scaleScratch=new float[outCh*2048];
   int dspDone=0,packedOff=0,packedLen=0,packedBps=0,packedConsumedSamples=0;
   byte[] byteBuf=(!useUac && (useAa || outEnc==AudioFormat.ENCODING_PCM_FLOAT))?null:new byte[Math.max(32768,pending.length*4)];
   int[] rngHolder={ditherState};long drainDeadline=0L,drainTailUntilMs=0L,lastVolPollMs=0L;
   boolean outputEnd=false,completionSent=false,rsFlushed=false,tailFlushed=false;
   AudioManager sysAm=(AudioManager)app.getSystemService(Context.AUDIO_SERVICE);
   String initKey=(trackKey!=null && !trackKey.isEmpty())?trackKey:uri;
   boolean initSpkSafe=!useUac && speakerSafeActive;
   boolean initOverlayOn=initAdv!=null && initAdv.hasOverlayActive();
   boolean initAdvOn=initAdv!=null && initAdv.hasActiveProcess(initCfg==null?0:initCfg.convolver);
   boolean initRunDsp=!HiFiDsp.isAbBypass() && (initSpkSafe?initOverlayOn:(initAdvOn || (initCfg!=null && !initCfg.isBitPerfectBypass()) || (!useUac && btOutputActive)));
   boolean initLim=(initSpkSafe && initOverlayOn) || configHasLimiter(initRunDsp,initCfg,initAdv);
   boolean lastHasLimiter=initLim;
   r128.beginTrack(initKey,LoudnessEngine.load(app,initKey),dspRate,initLim,false);
   prepared=true;
   main.post(()->{if(!released)listener.prepared();});

   while(!released){
    if(useUac && !uac.healthy())throw new IllegalStateException("USB DAC disconnected");
    if(useAa && !builtAa.healthy()){aaudioRouteLost=true;throw new IllegalStateException("AAudio disconnected");}
    int seekTarget;
    synchronized(lock){seekTarget=pendingSeek;if(seekTarget>=0)pendingSeek=-1;}
    if(seekTarget>=0){
     if(useUac){uac.setPlaying(false);uac.flush();}
     else if(useAa){builtAa.setPlaying(false);builtAa.flush();}
     else{if(builtTrack.getPlayState()==AudioTrack.PLAYSTATE_PLAYING)builtTrack.pause();builtTrack.flush();headZero=builtTrack.getPlaybackHeadPosition()&0xffffffffL;}
     writtenFrames=0;trackFrameOrigin=0;anchorMs=seekTarget;rsState.reset();if(hqEngine!=null)hqEngine.reset();Arrays.fill(nsState,0f);dsp.reset();liveAnalysis.reset();
     floatOff=0;floatLim=0;dspDone=0;packedOff=0;packedLen=0;packedBps=0;packedConsumedSamples=0;outputEnd=false;completionSent=false;rsFlushed=false;tailFlushed=false;
     drainDeadline=0L;drainTailUntilMs=0L;
     rampTotal=Math.max(1,dspRate*(seekTarget>0?18:6)/1000);rampPos=0;
     dec.seekToMs(seekTarget);
     if(wantPlay){if(useUac)uac.setPlaying(true);else if(useAa){builtAa.setPlaying(true);if(builtAa.syncPower()<0){aaudioRouteLost=true;throw new IllegalStateException("AAudio disconnected");}}else builtTrack.play();}
     main.post(()->{if(!released)listener.seekCompleted();});
     continue;
    }
    if(!wantPlay){
     drainDeadline=0L;drainTailUntilMs=0L;
     int aaPwr=0;
     if(useUac)uac.setPlaying(false);
     else if(useAa){builtAa.setPlaying(false);aaPwr=builtAa.syncPower();if(aaPwr<0){aaudioRouteLost=true;throw new IllegalStateException("AAudio disconnected");}}
     else if(!fadingPause && builtTrack.getPlayState()==AudioTrack.PLAYSTATE_PLAYING)builtTrack.pause();
     synchronized(lock){if(!released && !wantPlay && pendingSeek<0)try{lock.wait(useAa && aaPwr>0?12:50);}catch(InterruptedException ignored){}}
     continue;
    }
    if(useUac)uac.setPlaying(true);
    else if(useAa){builtAa.setPlaying(true);if(builtAa.syncPower()<0){aaudioRouteLost=true;throw new IllegalStateException("AAudio disconnected");}}
    else if(builtTrack.getPlayState()!=AudioTrack.PLAYSTATE_PLAYING)builtTrack.play();

    if(floatOff<floatLim){
     int avail=floatLim-floatOff,chunkFrames=Math.min(avail/outCh,hqDsdOn?512:2048);
     if(chunkFrames<=0){floatOff=floatLim;packedOff=0;packedLen=0;packedBps=0;packedConsumedSamples=0;continue;}
     int chunk=chunkFrames*outCh;
     HiFiDsp.Config cfg=dspConfig;HiFiDsp.AdvParams adv=advParams;boolean btAuto=!useUac && btOutputActive;
     boolean abBypass=HiFiDsp.isAbBypass();
     boolean spkSafe=!useUac && speakerSafeActive;
     boolean forceBypass=abBypass;
     boolean earCareOn=!abBypass && !spkSafe && UsbExclusive.earCareEnabled(app);
     boolean overlayOn=adv!=null && adv.hasOverlayActive();
     boolean advOn=adv!=null && adv.hasActiveProcess(cfg==null?0:cfg.convolver);
     boolean runDsp=!abBypass && (spkSafe?overlayOn:(earCareOn || advOn || (cfg!=null && !cfg.isBitPerfectBypass()) || btAuto));
     boolean callDsp=runDsp || dsp.needsBypassProcess();
     lowBitrateActive=false;
     boolean hasLimiter=earCareOn || (runDsp && (overlayOn || configHasLimiter(runDsp,cfg,adv)));
     if(hasLimiter!=lastHasLimiter){lastHasLimiter=hasLimiter;r128.refreshLimiterMode(hasLimiter);}
     boolean r128On=UsbExclusive.loudnessMatch(app) && !abBypass && !(adv!=null && adv.sleepSoft) && !(cfg!=null && cfg.isBitPerfectBypass() && !advOn && !btAuto);
     r128Applied=r128On;
     if(!useUac && (earCareOn || (cfg!=null && cfg.nightLoudness) || (adv!=null && (adv.sleepSoft || adv.studySteady))) && sysAm!=null){
      long nowMs=SystemClock.elapsedRealtime();
      if(nowMs-lastVolPollMs>1200L){
       lastVolPollMs=nowMs;
       try{int mv=sysAm.getStreamMaxVolume(AudioManager.STREAM_MUSIC);if(mv>0)listeningVolLevel=(float)sysAm.getStreamVolume(AudioManager.STREAM_MUSIC)/mv;}catch(Exception ignored){}
      }
     }
     float curVolLvl=listeningVolLevel;
     int abVer=HiFiDsp.abVersion();
     if(abVer!=lastSeenAbVer){lastSeenAbVer=abVer;dspInteractiveUntilMs=SystemClock.elapsedRealtime()+15000L;}
     boolean interactiveDsp=SystemClock.elapsedRealtime()<dspInteractiveUntilMs;
     if(useUac){
      if(interactiveDsp && uac.bufferedFrames()>Math.max(2048,outSampleRate/7)){
       synchronized(lock){if(!released && wantPlay && pendingSeek<0)try{lock.wait(12);}catch(InterruptedException ignored){}}
       continue;
      }
      if(packedLen==0){
       int wantDspEnd=floatOff+chunk;
       if(dspDone<wantDspEnd){
        feedAutoTune(pending,dspDone,wantDspEnd-dspDone,outCh,dspRate);
        r128.process(pending,dspDone,wantDspEnd-dspDone,outCh,dspRate,r128On,hasLimiter);
        dsp.setLiveLoudnessLufs(r128.liveLufs(r128On));
        dsp.setPostUpsampleHeadroom(hqDsdOn);
        if(callDsp)dsp.process(pending,dspDone,wantDspEnd-dspDone,outCh,dspRate,cfg,btAuto,true,curVolLvl,forceBypass,false,earCareOn,adv,spkSafe);
        else if(forceBypass || spkSafe)dsp.trackBypassEdge(pending,dspDone,wantDspEnd-dspDone,outCh);
        sampleTelemetry(pending,dspDone,wantDspEnd-dspDone);
        if(liveAnalysis.isActive()){
         long analFrame=hqDsdOn?(writtenFrames*dspRate/Math.max(1,outSampleRate)):writtenFrames;
         liveAnalysis.push(pending,dspDone,wantDspEnd-dspDone,outCh,dspRate,analFrame+(dspDone-floatOff)/outCh);
        }
        dspDone=wantDspEnd;
       }
       float scale=uacGain*focusGain*sleepGain;
       if(hqDsdOn){
        float[] srcBuf=pending;int srcOff=floatOff;
        if(scale<0.9999f){
         if(scaleScratch.length<chunk)scaleScratch=new float[chunk];
         for(int i=0;i<chunk;i++)scaleScratch[i]=clampUnit(pending[floatOff+i]*scale);
         srcBuf=scaleScratch;srcOff=0;
        }
        int maxDsdF=(int)((long)chunkFrames*outSampleRate/Math.max(1,dspRate)+128);
        if(byteBuf.length<maxDsdF*hqFrameBytes)byteBuf=new byte[maxDsdF*hqFrameBytes];
        int gotDsdF=hqEngine.processDsd(srcBuf,srcOff,chunkFrames,byteBuf,maxDsdF,hqPackMode);
        if(gotDsdF<=0){
         floatOff+=chunk;packedOff=0;packedLen=0;packedConsumedSamples=0;
         continue;
        }
        packedLen=gotDsdF*hqFrameBytes;packedOff=0;packedBps=hqFrameBytes/outCh;packedConsumedSamples=chunk;
       }else{
        boolean needDither=callDsp || r128On || inRate!=outSampleRate || scale<0.9999f || rampPos<rampTotal || (outEnc==AudioFormat.ENCODING_PCM_16BIT && !lossless16);
        if(byteBuf.length<chunk*4)byteBuf=new byte[chunk*4];
        packedLen=packPcmShaped(pending,floatOff,chunk,outCh,outEnc,scale,needDither,rngHolder,nsState,byteBuf,outSampleRate);
        packedOff=0;packedBps=packedLen/chunk;packedConsumedSamples=0;
       }
      }
      int frameBytes=hqDsdOn?hqFrameBytes:(packedBps*outCh);
      int remFrames=(packedLen-packedOff)/frameBytes;
      int wf=uac.writeFrames(byteBuf,packedOff,remFrames);
      if(wf<0)throw new IllegalStateException("USB write error");
      if(wf>0){
       packedOff+=wf*frameBytes;writtenFrames+=wf;
       if(!hqDsdOn)floatOff+=wf*outCh;
       if(packedOff>=packedLen){
        if(hqDsdOn)floatOff+=packedConsumedSamples;
        packedOff=0;packedLen=0;packedBps=0;packedConsumedSamples=0;
       }
      }else{synchronized(lock){if(!released && wantPlay && pendingSeek<0)try{lock.wait(8);}catch(InterruptedException ignored){}}}
     }else if(useAa){
      if(interactiveDsp && builtAa.bufferedFrames()>Math.max(2048,outSampleRate/7)){
       synchronized(lock){if(!released && wantPlay && pendingSeek<0)try{lock.wait(12);}catch(InterruptedException ignored){}}
       continue;
      }
      int wantDspEnd=floatOff+chunk;
      if(dspDone<wantDspEnd){
       feedAutoTune(pending,dspDone,wantDspEnd-dspDone,outCh,outSampleRate);
       r128.process(pending,dspDone,wantDspEnd-dspDone,outCh,outSampleRate,r128On,hasLimiter);dsp.setLiveLoudnessLufs(r128.liveLufs(r128On));dsp.setPostUpsampleHeadroom(false);
       if(callDsp)dsp.process(pending,dspDone,wantDspEnd-dspDone,outCh,outSampleRate,cfg,btAuto,true,curVolLvl,forceBypass,false,earCareOn,adv,spkSafe);
       else if(forceBypass || spkSafe)dsp.trackBypassEdge(pending,dspDone,wantDspEnd-dspDone,outCh);
       sampleTelemetry(pending,dspDone,wantDspEnd-dspDone);
       if(liveAnalysis.isActive())liveAnalysis.push(pending,dspDone,wantDspEnd-dspDone,outCh,outSampleRate,writtenFrames+(dspDone-floatOff)/outCh);
       dspDone=wantDspEnd;
      }
      int wf=builtAa.writeFloats(pending,floatOff,chunkFrames);
      if(wf<0){aaudioRouteLost=true;throw new IllegalStateException("AAudio write error");}
      if(wf>0){floatOff+=wf*outCh;writtenFrames+=wf;}
      else{synchronized(lock){if(!released && wantPlay && pendingSeek<0)try{lock.wait(8);}catch(InterruptedException ignored){}}}
     }else{
      if(interactiveDsp && writtenFrames-playedFrames(builtTrack)>Math.max(2048,outSampleRate/7)){
       synchronized(lock){if(!released && wantPlay && pendingSeek<0)try{lock.wait(12);}catch(InterruptedException ignored){}}
       continue;
      }
      int framesDone=0;
      float swScale=usbBitPerfect?sleepGain:1f;
      if(outEnc==AudioFormat.ENCODING_PCM_FLOAT){
       int wantDspEnd=floatOff+chunk;
       if(dspDone<wantDspEnd){
        feedAutoTune(pending,dspDone,wantDspEnd-dspDone,outCh,outSampleRate);
        r128.process(pending,dspDone,wantDspEnd-dspDone,outCh,outSampleRate,r128On,hasLimiter);dsp.setLiveLoudnessLufs(r128.liveLufs(r128On));dsp.setPostUpsampleHeadroom(false);
        if(callDsp)dsp.process(pending,dspDone,wantDspEnd-dspDone,outCh,outSampleRate,cfg,btAuto,true,curVolLvl,forceBypass,false,earCareOn,adv,spkSafe);
        else if(forceBypass || spkSafe)dsp.trackBypassEdge(pending,dspDone,wantDspEnd-dspDone,outCh);
        sampleTelemetry(pending,dspDone,wantDspEnd-dspDone);
        if(liveAnalysis.isActive())liveAnalysis.push(pending,dspDone,wantDspEnd-dspDone,outCh,outSampleRate,writtenFrames+(dspDone-floatOff)/outCh);
        dspDone=wantDspEnd;
       }
       float[] srcBuf=pending;int srcOff=floatOff;
       if(swScale<0.9999f){
        if(scaleScratch.length<chunk)scaleScratch=new float[chunk];
        for(int i=0;i<chunk;i++)scaleScratch[i]=clampUnit(pending[floatOff+i]*swScale);
        srcBuf=scaleScratch;srcOff=0;
       }
       int ws=builtTrack.write(srcBuf,srcOff,chunk,AudioTrack.WRITE_NON_BLOCKING);
       if(ws>0)framesDone=ws/outCh;
      }else{
       if(packedLen==0){
        int wantDspEnd=floatOff+chunk;
        if(dspDone<wantDspEnd){
         feedAutoTune(pending,dspDone,wantDspEnd-dspDone,outCh,outSampleRate);
         r128.process(pending,dspDone,wantDspEnd-dspDone,outCh,outSampleRate,r128On,hasLimiter);dsp.setLiveLoudnessLufs(r128.liveLufs(r128On));dsp.setPostUpsampleHeadroom(false);
         if(callDsp)dsp.process(pending,dspDone,wantDspEnd-dspDone,outCh,outSampleRate,cfg,btAuto,true,curVolLvl,forceBypass,false,earCareOn,adv,spkSafe);
         else if(forceBypass || spkSafe)dsp.trackBypassEdge(pending,dspDone,wantDspEnd-dspDone,outCh);
         sampleTelemetry(pending,dspDone,wantDspEnd-dspDone);
         if(liveAnalysis.isActive())liveAnalysis.push(pending,dspDone,wantDspEnd-dspDone,outCh,outSampleRate,writtenFrames+(dspDone-floatOff)/outCh);
         dspDone=wantDspEnd;
        }
        boolean needDither=callDsp || r128On || inRate!=outSampleRate || swScale<0.9999f || (outEnc==AudioFormat.ENCODING_PCM_16BIT && (!lossless16 || (!usbBitPerfect && focusGain<0.9999f) || rampPos<rampTotal));
        if(byteBuf.length<chunk*4)byteBuf=new byte[chunk*4];
        packedLen=packPcmShaped(pending,floatOff,chunk,outCh,outEnc,swScale,needDither,rngHolder,nsState,byteBuf,outSampleRate);
        packedOff=0;packedBps=packedLen/chunk;
       }
       int frameBytes=packedBps*outCh;
       int wb=builtTrack.write(byteBuf,packedOff,packedLen-packedOff,AudioTrack.WRITE_NON_BLOCKING);
       if(wb>0){
        framesDone=wb/frameBytes;
        packedOff+=framesDone*frameBytes;
        if(packedOff>=packedLen){packedOff=0;packedLen=0;packedBps=0;}
       }
      }
      if(framesDone>0){floatOff+=framesDone*outCh;writtenFrames+=framesDone;}
      else{synchronized(lock){if(!released && wantPlay && pendingSeek<0)try{lock.wait(10);}catch(InterruptedException ignored){}}}
     }
     continue;
    }

    if(outputEnd){
     if(!rsFlushed){
      rsFlushed=true;
      if(hqSincOn){
       int padF=512;
       float[] zeros=new float[padF*outCh];
       int need=(int)((long)padF*outSampleRate/Math.max(1,inRate)+128)*outCh;
       if(pending==decoded || pending.length<need)pending=new float[Math.max(4096,need)];
       int got=hqEngine.processPcm(zeros,0,padF,pending,pending.length/outCh)*outCh;
       if(got>0){floatOff=0;floatLim=got;dspDone=0;packedOff=0;packedLen=0;packedBps=0;packedConsumedSamples=0;continue;}
      }else if(!hqDsdOn && inRate!=outSampleRate && rsState.hasPending()){
       int need=(int)((long)(rsState.tailFrames+RS_TAPS)*outSampleRate/Math.max(1,inRate)+64)*outCh;
       if(pending==decoded || pending.length<need)pending=new float[Math.max(4096,need)];
       int got=resampleStream(null,0,outCh,inRate,outSampleRate,fltMode,rsState,true,pending);
       if(got>0){floatOff=0;floatLim=got;dspDone=0;packedOff=0;packedLen=0;packedBps=0;packedConsumedSamples=0;continue;}
      }
     }
     if(!tailFlushed){
      tailFlushed=true;
      HiFiDsp.Config cfg=dspConfig;HiFiDsp.AdvParams adv=advParams;boolean btAuto=!useUac && btOutputActive;
      boolean spkSafe=!useUac && speakerSafeActive;
      boolean fdnOn=!HiFiDsp.isAbBypass() && !spkSafe && adv!=null && HallFdnEngine.resolveEffectiveMode(adv.hallFdnMode,cfg==null?0:cfg.convolver)>0;
      boolean overlayOn=!HiFiDsp.isAbBypass() && adv!=null && adv.hasOverlayActive();
      boolean hasDsp=!HiFiDsp.isAbBypass() && (spkSafe?overlayOn:(fdnOn || (adv!=null && adv.hasActiveProcess(cfg==null?0:cfg.convolver)) || (cfg!=null && !cfg.isBitPerfectBypass()) || btAuto));
      int tailFrames=hasDsp?Math.max(Convolver.BLOCK+384,dsp.latencyFrames()+128):0;
      if(hqDsdOn)tailFrames=Math.max(tailFrames,600);
      if(fdnOn)tailFrames=Math.max(tailFrames,Math.min(dspRate,dspRate*3/4));
      if(!useUac && btOutputActive)tailFrames=Math.max(tailFrames,Math.min(16384,Math.max(1024,dspRate/4)));
      if(tailFrames>0 && outCh>0){
       int need=tailFrames*outCh;
       if(pending.length<need)pending=new float[need];
       Arrays.fill(pending,0,need,0f);
       floatOff=0;floatLim=need;dspDone=0;packedOff=0;packedLen=0;packedBps=0;packedConsumedSamples=0;
       continue;
      }
     }
     long now=SystemClock.elapsedRealtime();
     long remFrames=useUac
      ?Math.max((long)uac.bufferedFrames(),Math.max(0L,writtenFrames-uac.playedFrames()))
      :(useAa?Math.max((long)builtAa.bufferedFrames(),Math.max(0L,writtenFrames-builtAa.playedFrames()))
       :Math.max(0L,writtenFrames-playedFrames(builtTrack)));
     if(drainDeadline==0L){
      int extraMs=useUac?1800:(useAa?900:(btOutputActive?1600:1200));
      drainDeadline=now+computeDrainWaitMs(remFrames,outSampleRate,extraMs);
     }
     boolean hwEmpty=useUac?(uac.bufferedFrames()==0 && uac.playedFrames()>=writtenFrames)
      :(useAa?(builtAa.bufferedFrames()==0 && builtAa.playedFrames()>=writtenFrames):(playedFrames(builtTrack)>=writtenFrames));
     if(hwEmpty && drainTailUntilMs==0L)drainTailUntilMs=now+(useUac?150L:(useAa?60L:(btOutputActive?220L:60L)));
     if((hwEmpty && now>=drainTailUntilMs) || now>=drainDeadline){
      if(!completionSent){
       r128.saveIfReady(app);
       completionSent=true;wantPlay=false;
       if(useUac)uac.setPlaying(false);else if(useAa)builtAa.setPlaying(false);else builtTrack.pause();
       main.post(()->{if(!released)listener.completed();});
      }
     }else{synchronized(lock){if(!released && wantPlay && pendingSeek<0)try{lock.wait(15);}catch(InterruptedException ignored){}}}
     continue;
    }

    int gotSamples=decodeNativeSamples(dec,decoded,outCh);
    floatOff=0;dspDone=0;packedOff=0;packedLen=0;packedBps=0;packedConsumedSamples=0;
    if(gotSamples<=0){
     outputEnd=true;floatLim=0;drainDeadline=0L;drainTailUntilMs=0L;
    }else{
     if(!hqDsdOn && inRate!=outSampleRate){
      int need=(int)((long)(gotSamples/outCh+RS_TAPS)*outSampleRate/inRate+128)*outCh;
      if(pending==decoded || pending.length<need)pending=new float[Math.max(16384,need)];
      if(hqSincOn)floatLim=hqEngine.processPcm(decoded,0,gotSamples/outCh,pending,pending.length/outCh)*outCh;
      else floatLim=resampleStream(decoded,gotSamples,outCh,inRate,outSampleRate,fltMode,rsState,false,pending);
     }else{
      pending=decoded;floatLim=gotSamples;
     }
     if(floatLim>0)rampPos=applyRamp(pending,floatLim/outCh,outCh,rampPos,rampTotal);
    }
   }
   ditherState=rngHolder[0];
   return true;
  }finally{
   dopActive=false;hqDsdActive=false;
   if(hqEngine!=null)try{hqEngine.close();}catch(Exception ignored){}
   if(builtAa!=null){aaudio=null;try{builtAa.close();}catch(Exception ignored){}}
   if(builtTrack!=null){try{builtTrack.pause();}catch(Exception ignored){}try{builtTrack.flush();}catch(Exception ignored){}try{builtTrack.release();}catch(Exception ignored){}}
   dec.close();
  }
 }

 private static MediaCodec openDecoder(String mime,MediaFormat trackFormat)throws Exception{
  int[] candidates=Build.VERSION.SDK_INT>=31
   ?new int[]{AudioFormat.ENCODING_PCM_FLOAT,AudioFormat.ENCODING_PCM_24BIT_PACKED,AudioFormat.ENCODING_PCM_32BIT}
   :new int[]{AudioFormat.ENCODING_PCM_FLOAT};
  for(int enc:candidates){
   MediaCodec c=null;
   try{
    c=MediaCodec.createDecoderByType(mime);
    trackFormat.setInteger(MediaFormat.KEY_PCM_ENCODING,enc);
    c.configure(trackFormat,null,null,0);c.start();return c;
   }catch(Exception ignored){
    if(c!=null)try{c.release();}catch(Exception ignored2){}
   }
  }
  MediaCodec c=MediaCodec.createDecoderByType(mime);
  if(Build.VERSION.SDK_INT>=29)trackFormat.removeKey(MediaFormat.KEY_PCM_ENCODING);
  else trackFormat.setInteger(MediaFormat.KEY_PCM_ENCODING,AudioFormat.ENCODING_PCM_16BIT);
  c.configure(trackFormat,null,null,0);c.start();return c;
 }

 private int targetChannels(int inChannels){
  if(inChannels==1 && (usbTarget==null || usbTarget.format==null || usbTarget.format.getChannelCount()==1))return 1;
  return 2;
 }

 private AudioTrack buildAudioTrack(int rate,int outCh){
  int mask=outCh==1?AudioFormat.CHANNEL_OUT_MONO:AudioFormat.CHANNEL_OUT_STEREO;
  ArrayList<Integer> encodings=new ArrayList<>();
  if(usbTarget!=null && usbTarget.format!=null && usbTarget.format.getSampleRate()==rate && usbTarget.format.getChannelCount()==outCh){
   encodings.add(usbTarget.format.getEncoding());
  }
  if(!encodings.contains(AudioFormat.ENCODING_PCM_FLOAT))encodings.add(AudioFormat.ENCODING_PCM_FLOAT);
  if(!encodings.contains(AudioFormat.ENCODING_PCM_16BIT))encodings.add(AudioFormat.ENCODING_PCM_16BIT);
  RuntimeException last=null;
  for(int enc:encodings){
   try{
    int bps=enc==AudioFormat.ENCODING_PCM_24BIT_PACKED?3:(enc==AudioFormat.ENCODING_PCM_FLOAT||enc==AudioFormat.ENCODING_PCM_32BIT)?4:2;
    int frameBytes=bps*outCh;
    int min=AudioTrack.getMinBufferSize(rate,mask,enc);if(min<=0)min=rate*frameBytes/10;
    int targetFrames=btOutputActive?(rate*3/4):(rate/2);
    int buf=Math.max(min*6,targetFrames*frameBytes);buf=((buf+frameBytes-1)/frameBytes)*frameBytes;
    AudioFormat fmt=new AudioFormat.Builder().setSampleRate(rate).setChannelMask(mask).setEncoding(enc).build();
    AudioTrack.Builder tb=new AudioTrack.Builder().setAudioAttributes(UsbExclusive.MEDIA).setAudioFormat(fmt).setBufferSizeInBytes(buf).setTransferMode(AudioTrack.MODE_STREAM).setPerformanceMode(AudioTrack.PERFORMANCE_MODE_NONE);
    if(Build.VERSION.SDK_INT>=31 && app!=null)tb.setContext(app);
    AudioTrack t=tb.build();
    if(usbTarget!=null && usbTarget.device!=null)t.setPreferredDevice(usbTarget.device);
    usbBitPerfect=usbTarget!=null && usbTarget.bitPerfect() && enc==usbTarget.format.getEncoding();
    float initVol=focusGain*sleepGain;
    if(!usbBitPerfect && initVol<0.9999f)t.setVolume(initVol);
    return t;
   }catch(RuntimeException e){last=e;}
  }
  throw last!=null?last:new IllegalStateException("AudioTrack unavailable");
 }

 private static float[] ensureCapacity(float[] buf,int needed){return buf.length>=needed?buf:new float[Math.max(needed,buf.length*2)];}

 private static int decodeToFloats(ByteBuffer ob,int enc,int inCh,int outCh,int rate,long ptsUs,long skipUntilUs,float[] out){
  return decodeToFloatsAppend(ob,enc,inCh,outCh,rate,ptsUs,skipUntilUs,out,0);
 }
 private static int decodeToFloatsAppend(ByteBuffer ob,int enc,int inCh,int outCh,int rate,long ptsUs,long skipUntilUs,float[] out,int startIdx){
  int bps=enc==AudioFormat.ENCODING_PCM_FLOAT||enc==AudioFormat.ENCODING_PCM_32BIT?4:enc==AudioFormat.ENCODING_PCM_24BIT_PACKED?3:enc==AudioFormat.ENCODING_PCM_8BIT?1:2;
  int frameBytes=bps*inCh,outIdx=startIdx,frame=0;
  while(ob.remaining()>=frameBytes){
   long frameUs=ptsUs+(rate>0?frame*1000000L/rate:0L);frame++;
   if(skipUntilUs>0 && frameUs+500<skipUntilUs){ob.position(ob.position()+frameBytes);continue;}
   if(inCh==1){
    float s=readSample(ob,enc);out[outIdx++]=s;if(outCh==2)out[outIdx++]=s;
   }else if(inCh==2 && outCh==2){
    out[outIdx++]=readSample(ob,enc);out[outIdx++]=readSample(ob,enc);
   }else if(inCh==2 && outCh==1){
    float l=readSample(ob,enc),r=readSample(ob,enc);
    out[outIdx++]=(l+r)*0.5f;
   }else if(inCh==6){
    // ITU-R BS.775 5.1 downmix (FL, FR, FC, LFE, BL, BR): rock-solid center vocal & clean surround fold
    float fl=readSample(ob,enc),fr=readSample(ob,enc),fc=readSample(ob,enc);readSample(ob,enc);
    float bl=readSample(ob,enc),br=readSample(ob,enc);
    float l=(fl+0.70710678f*fc+0.70710678f*bl)*0.62f;
    float r=(fr+0.70710678f*fc+0.70710678f*br)*0.62f;
    out[outIdx++]=l;if(outCh==2)out[outIdx++]=r;
   }else if(inCh==8){
    // ITU-R BS.775 7.1 downmix (FL, FR, FC, LFE, BL, BR, SL, SR)
    float fl=readSample(ob,enc),fr=readSample(ob,enc),fc=readSample(ob,enc);readSample(ob,enc);
    float bl=readSample(ob,enc),br=readSample(ob,enc),sl=readSample(ob,enc),sr=readSample(ob,enc);
    float l=(fl+0.70710678f*fc+0.70710678f*bl+0.70710678f*sl)*0.52f;
    float r=(fr+0.70710678f*fc+0.70710678f*br+0.70710678f*sr)*0.52f;
    out[outIdx++]=l;if(outCh==2)out[outIdx++]=r;
   }else{
    float l=readSample(ob,enc),r=readSample(ob,enc),extra=0f;
    for(int c=2;c<inCh;c++)extra+=readSample(ob,enc);
    if(inCh>2){float mix=extra*0.5f/(inCh-2);l=(l+mix)*0.85f;r=(r+mix)*0.85f;}
    out[outIdx++]=l;if(outCh==2)out[outIdx++]=r;
   }
  }
  return outIdx-startIdx;
 }
 private static float clampUnit(float v){return v>1f?1f:v<-1f?-1f:v;}
 private static float readSample(ByteBuffer b,int enc){
  switch(enc){
   case AudioFormat.ENCODING_PCM_FLOAT:return b.getFloat();
   case AudioFormat.ENCODING_PCM_32BIT:return b.getInt()/2147483648f;
   case AudioFormat.ENCODING_PCM_24BIT_PACKED:return ((b.get()&255)|((b.get()&255)<<8)|(b.get()<<16))/8388608f;
   case AudioFormat.ENCODING_PCM_8BIT:return ((b.get()&255)-128)/128f;
   default:return b.getShort()/32768f;
  }
 }
}
