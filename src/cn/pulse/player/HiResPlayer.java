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
 private final Context app;private final Listener listener;
 private volatile UsbExclusive.Target usbTarget;private volatile UsbDacDriver.Session uacSession;
 private volatile HiFiDsp.Config dspConfig;private final HiFiDsp.Processor dsp=new HiFiDsp.Processor();
 private final SpecCallback specCallback;
 private final Handler main=new Handler(Looper.getMainLooper());private final Object lock=new Object();
 private Context sourceContext;private String uri;private Map<String,String> headers=Collections.emptyMap();
 private volatile AudioPlayer fallback;private volatile AudioTrack track;private Thread worker;
 private volatile boolean prepared,released,wantPlay,fadingPause;private volatile int pendingSeek=-1,durationMs,anchorMs,outSampleRate=44100,pauseEpoch=0;
 private volatile long writtenFrames,headZero;private volatile float focusGain=1f,uacGain=1f,sleepGain=1f,resumeFade=1f;private volatile boolean usbBitPerfect,btOutputActive;
 private int ditherState=0x6d2b79f5;
 private final Runnable fadeStep=new Runnable(){
  public void run(){
   if(released || !wantPlay){resumeFade=1f;return;}
   float next=Math.min(1f,resumeFade+0.17f);resumeFade=next;
   AudioTrack t=track;if(t!=null && !usbBitPerfect)try{t.setVolume(focusGain*sleepGain*next);}catch(Exception ignored){}
   if(next<0.999f)main.postDelayed(this,20L);
  }
 };

 HiResPlayer(Context context,Listener listener,SpecCallback specCallback){
  this.app=context.getApplicationContext();this.listener=listener;this.specCallback=specCallback;
  this.uacGain=UsbExclusive.uacGain(UsbExclusive.uacVolume(this.app));
  this.dspConfig=HiFiDsp.load(this.app);
  AudioManager am=(AudioManager)this.app.getSystemService(Context.AUDIO_SERVICE);
  this.btOutputActive=UsbExclusive.hasBluetoothOutput(am) && UsbExclusive.btEnhance(this.app);
 }
 void setUsbTarget(UsbExclusive.Target target){this.usbTarget=target;}
 void setUacSession(UsbDacDriver.Session session){this.uacSession=session;}
 void setUacGain(float g){this.uacGain=Math.max(0f,Math.min(1f,g));}
 void setDspConfig(HiFiDsp.Config cfg){this.dspConfig=cfg;}
 void setBluetoothActive(boolean on){this.btOutputActive=on;}
 void setSleepGain(float g){
  float v=Math.max(0f,Math.min(1f,g));this.sleepGain=v;
  AudioPlayer fb=fallback;if(fb!=null){fb.volume(focusGain*v);return;}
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
   UsbDacDriver.Session uac=uacSession;
   if(resuming){
    main.removeCallbacks(fadeStep);resumeFade=0.15f;
    if(track!=null && !usbBitPerfect)try{track.setVolume(focusGain*sleepGain*0.15f);}catch(Exception ignored){}
    main.postDelayed(fadeStep,20L);
   }else resumeFade=1f;
   if(uac!=null)uac.setPlaying(true);
   else if(track!=null)try{track.play();}catch(IllegalStateException ignored){}
   lock.notifyAll();
  }
 }
 public void pause(){
  AudioPlayer fb=fallback;if(fb!=null){fb.pause();return;}
  final AudioTrack toFade;final float startVol;final int epoch;
  synchronized(lock){
   wantPlay=false;epoch=++pauseEpoch;main.removeCallbacks(fadeStep);resumeFade=1f;
   UsbDacDriver.Session uac=uacSession;
   if(uac!=null){uac.setPlaying(false);toFade=null;startVol=0f;}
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
  synchronized(lock){pendingSeek=clamped;anchorMs=clamped;writtenFrames=0;lock.notifyAll();}
 }
 public void volume(float value){
  float v=Math.max(0f,Math.min(1f,value));focusGain=v;
  AudioPlayer fb=fallback;if(fb!=null){fb.volume(v*sleepGain);return;}
  AudioTrack t=track;if(t!=null && !usbBitPerfect)try{t.setVolume(v*sleepGain*resumeFade);}catch(Exception ignored){}
 }
 public void release(){
  main.removeCallbacks(fadeStep);
  synchronized(lock){if(released)return;released=true;wantPlay=false;UsbDacDriver.Session uac=uacSession;if(uac!=null)uac.setPlaying(false);lock.notifyAll();}
  if(worker!=null)worker.interrupt();
  AudioPlayer fb=fallback;if(fb!=null)fb.release();
 }
 public boolean playing(){
  AudioPlayer fb=fallback;if(fb!=null)return fb.playing();
  if(!prepared || released || !wantPlay)return false;
  UsbDacDriver.Session uac=uacSession;
  return uac!=null?uac.healthy():track!=null;
 }
 public int position(){
  AudioPlayer fb=fallback;if(fb!=null)return fb.position();
  int seek=pendingSeek;if(seek>=0)return seek;
  if(!prepared || outSampleRate<=0)return anchorMs;
  UsbDacDriver.Session uac=uacSession;
  long played=uac!=null?Math.min(writtenFrames,uac.playedFrames()):(track!=null?playedFrames(track):0L);
  int pos=anchorMs+(int)(played*1000L/outSampleRate);
  return durationMs>0?Math.min(durationMs,Math.max(0,pos)):Math.max(0,pos);
 }
 public int duration(){AudioPlayer fb=fallback;return fb!=null?fb.duration():durationMs;}
 public int session(){AudioPlayer fb=fallback;if(fb!=null)return fb.session();AudioTrack t=track;return t==null?0:t.getAudioSessionId();}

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

 /**
  * Packs normalized [-1, 1] floats into target PCM bytes (16bit, 24bit packed, 32bit, or float LE)
  * with optional 2nd-order psychoacoustic noise-shaped TPDF dither (pushes quantization noise above 16kHz).
  */
 static int packPcmShaped(float[] src,int offset,int count,int channels,int encoding,float scale,boolean dither,int[] rngHolder,float[] nsState,byte[] dst){
  int rng=rngHolder[0],o=0,ch=Math.max(1,channels);boolean unity=scale>=0.99999f;
  boolean shape=dither && nsState!=null && nsState.length>=ch*2;
  if(encoding==AudioFormat.ENCODING_PCM_24BIT_PACKED){
   for(int i=0;i<count;i++){
    int c=i%ch,si=c*2;
    float base=(unity?src[offset+i]:src[offset+i]*scale)*8388608f;
    float v=base;
    if(shape)v+=1.5f*nsState[si]-0.5f*nsState[si+1];
    float d=0f;
    if(dither){rng=xorshift(rng);float u1=((rng&0xffff)/65536f)-0.5f;rng=xorshift(rng);float u2=((rng&0xffff)/65536f)-0.5f;d=u1+u2;}
    int q=Math.round(v+d);if(q>8388607)q=8388607;else if(q<-8388608)q=-8388608;
    if(shape){nsState[si+1]=nsState[si];nsState[si]=clampErr(v-q);}
    dst[o++]=(byte)q;dst[o++]=(byte)(q>>>8);dst[o++]=(byte)(q>>>16);
   }
  }else if(encoding==AudioFormat.ENCODING_PCM_32BIT){
   for(int i=0;i<count;i++){
    double v=(double)(unity?src[offset+i]:src[offset+i]*scale)*2147483648.0;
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
    int c=i%ch,si=c*2;
    float base=(unity?src[offset+i]:src[offset+i]*scale)*32768f;
    float v=base;
    if(shape)v+=1.5f*nsState[si]-0.5f*nsState[si+1];
    float d=0f;
    if(dither){
     rng=xorshift(rng);float u1=((rng&0xffff)/65536f)-0.5f;
     rng=xorshift(rng);float u2=((rng&0xffff)/65536f)-0.5f;
     d=u1+u2;
    }
    int q=Math.round(v+d);if(q>32767)q=32767;else if(q<-32768)q=-32768;
    if(shape){nsState[si+1]=nsState[si];nsState[si]=clampErr(v-q);}
    dst[o++]=(byte)q;dst[o++]=(byte)(q>>>8);
   }
  }
  rngHolder[0]=rng;return o;
 }
 private static float clampErr(float e){return e>2.5f?2.5f:e<-2.5f?-2.5f:e;}
 private static int xorshift(int x){x^=x<<13;x^=x>>>17;x^=x<<5;return x;}

 private static final int RS_HALF=8,RS_TAPS=16,RS_PHASES=512;
 private static final class SincTable {
  final double cutoff;
  final float[] weights;
  SincTable(double cutoff,float[] weights){this.cutoff=cutoff;this.weights=weights;}
 }
 private static volatile SincTable cachedSincTable;

 private static SincTable getSincTable(double cutoff){
  SincTable cached=cachedSincTable;
  if(cached!=null && Math.abs(cached.cutoff-cutoff)<1e-6)return cached;
  float[] tbl=new float[(RS_PHASES+1)*RS_TAPS];
  double[] w=new double[RS_TAPS];
  for(int p=0;p<=RS_PHASES;p++){
   double frac=(double)p/RS_PHASES;
   double wSum=0.0;
   for(int k=-RS_HALF+1;k<=RS_HALF;k++){
    double x=k-frac;
    double sinc=Math.abs(x)<1e-7?1.0:Math.sin(Math.PI*cutoff*x)/(Math.PI*cutoff*x);
    double u=(x+RS_HALF)/(2.0*RS_HALF);
    // 4-term Blackman-Harris window (~-92 dB stopband sidelobes for clean ultrasonic rejection)
    double win=(u<=0.0 || u>=1.0)?0.0:(0.35875-0.48829*Math.cos(2.0*Math.PI*u)+0.14128*Math.cos(4.0*Math.PI*u)-0.01168*Math.cos(6.0*Math.PI*u));
    double coeff=sinc*win;
    w[k+RS_HALF-1]=coeff;wSum+=coeff;
   }
   double inv=wSum>1e-9?1.0/wSum:1.0;
   int base=p*RS_TAPS;
   for(int t=0;t<RS_TAPS;t++)tbl[base+t]=(float)(w[t]*inv);
  }
  SincTable fresh=new SincTable(cutoff,tbl);
  cachedSincTable=fresh;
  return fresh;
 }

 /**
  * 16-tap Blackman-Harris windowed Sinc mastering resampler backed by a 512-phase linear-interpolated LUT
  * (zero per-sample heap allocation or trig calls on the realtime audio thread);
  * 100% bypassed when inRate == outRate.
  */
 static int resampleIfNeeded(float[] in,int inSamples,int ch,int inRate,int outRate,double[] phaseHolder,float[] history,float[] out){
  if(inRate==outRate || inRate<=0 || outRate<=0 || inSamples<=0)return inSamples;
  final int half=RS_HALF,inFrames=inSamples/ch;
  int outIdx=0;double step=(double)inRate/outRate,pos=phaseHolder[0];
  double cutoff=inRate>outRate?((double)outRate/inRate)*0.94:0.98;
  final float[] lut=getSincTable(cutoff).weights;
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
     out[outIdx++]=clampUnit(acc);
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
     out[outIdx++]=clampUnit(acc);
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

 private void runLoop(){
  android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO);
  MediaExtractor extractor=new MediaExtractor();MediaDataSource http=null;MediaCodec codec=null;AudioTrack builtTrack=null;
  UsbDacDriver.Session uac=uacSession;
  try{
   Context ctx=sourceContext!=null?sourceContext:app;
   if(uri.startsWith("content:"))extractor.setDataSource(ctx,Uri.parse(uri),headers);
   else if(uri.startsWith("https://")){http=new HttpAudioSource(uri,headers);extractor.setDataSource(http);}
   else extractor.setDataSource(uri,headers);
   MediaFormat trackFormat=null;
   for(int i=0;i<extractor.getTrackCount();i++){MediaFormat f=extractor.getTrackFormat(i);String m=f.getString(MediaFormat.KEY_MIME);if(m!=null && m.startsWith("audio/")){extractor.selectTrack(i);trackFormat=f;break;}}
   if(trackFormat==null)throw new IllegalStateException("no audio track");
   durationMs=trackFormat.containsKey(MediaFormat.KEY_DURATION)?(int)Math.max(0,trackFormat.getLong(MediaFormat.KEY_DURATION)/1000L):0;
   UsbExclusive.SourceSpec spec=usbTarget!=null && usbTarget.spec!=UsbExclusive.SourceSpec.UNKNOWN?usbTarget.spec:UsbExclusive.fromMediaFormat(trackFormat,UsbExclusive.probe(ctx,uri,headers));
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
   int outCh,outEnc,bufferMs;
   if(useUac){
    outCh=uac.channels;outSampleRate=uac.sampleRate;outEnc=uac.encoding;bufferMs=120;
    uac.setPlaying(false);uac.flush();
   }else{
    uacSession=null;uac=null;
    outCh=targetChannels(inChannels);outSampleRate=inRate;
    builtTrack=buildAudioTrack(inRate,outCh);track=builtTrack;
    outEnc=builtTrack.getAudioFormat();int frameBytes=builtTrack.getFormat().getFrameSizeInBytes();
    bufferMs=frameBytes>0 && inRate>0?Math.max(80,(int)(builtTrack.getBufferSizeInFrames()*1000L/inRate)):250;
    headZero=builtTrack.getPlaybackHeadPosition()&0xffffffffL;
   }

   boolean lossless16=spec.lossless && spec.bitDepth==16;
   String note=useUac?(uac.profile.bitResolution+"bit 原生 USB 直驱"+(inRate==outSampleRate?" · 零重采样":" · 16-Tap Sinc 重采样")):UsbExclusive.encodingName(outEnc)+(outEnc==AudioFormat.ENCODING_PCM_16BIT && !lossless16?" · 二阶噪形抖动":"");
   if(specCallback!=null){final UsbExclusive.SourceSpec s=spec;final String n=note;main.post(()->{if(!released)specCallback.onSpec(s,n);});}

   double[] rsPhase={0.0};float[] rsPrev=new float[Math.max(2,outCh)*RS_HALF];float[] nsState=new float[Math.max(2,outCh)*2];
   float[] pending;int floatOff=0,floatLim;
   if(useUac && inRate!=outSampleRate && decLim>0){
    int est=(int)((long)decLim*outSampleRate/inRate)+outCh*16;
    pending=new float[Math.max(8192,est)];
    floatLim=resampleIfNeeded(decoded,decLim,outCh,inRate,outSampleRate,rsPhase,rsPrev,pending);
   }else{
    pending=decoded;floatLim=decLim;
   }
   int rampTotal=Math.max(1,outSampleRate*6/1000),rampPos=0;
   if(floatLim>0)rampPos=applyRamp(pending,floatLim/outCh,outCh,0,rampTotal);

   float[] scaleScratch=new float[outCh*2048];
   int dspDone=0,packedOff=0,packedLen=0,packedBps=0;
   byte[] byteBuf=(!useUac && outEnc==AudioFormat.ENCODING_PCM_FLOAT)?null:new byte[Math.max(16384,pending.length*4)];
   int[] rngHolder={ditherState};long skipUntilUs=0L,drainDeadline=0L;
   if(outputEnd)drainDeadline=SystemClock.elapsedRealtime()+bufferMs+120;
   prepared=true;
   main.post(()->{if(!released)listener.prepared();});

   while(!released){
    if(useUac && !uac.healthy())throw new IllegalStateException("USB DAC disconnected");
    int seekTarget;
    synchronized(lock){seekTarget=pendingSeek;if(seekTarget>=0)pendingSeek=-1;}
    if(seekTarget>=0){
     if(useUac){uac.setPlaying(false);uac.flush();}
     else{if(builtTrack.getPlayState()==AudioTrack.PLAYSTATE_PLAYING)builtTrack.pause();builtTrack.flush();headZero=builtTrack.getPlaybackHeadPosition()&0xffffffffL;}
     writtenFrames=0;anchorMs=seekTarget;rsPhase[0]=0.0;Arrays.fill(rsPrev,0f);Arrays.fill(nsState,0f);dsp.reset();
     floatOff=0;floatLim=0;dspDone=0;packedOff=0;packedLen=0;packedBps=0;inputEnd=false;outputEnd=false;completionSent=false;
     rampTotal=Math.max(1,outSampleRate*(seekTarget>0?18:6)/1000);rampPos=0;
     extractor.seekTo(seekTarget*1000L,MediaExtractor.SEEK_TO_PREVIOUS_SYNC);codec.flush();
     skipUntilUs=seekTarget*1000L;
     if(wantPlay){if(useUac)uac.setPlaying(true);else builtTrack.play();}
     main.post(()->{if(!released)listener.seekCompleted();});
     continue;
    }
    if(!wantPlay){
     if(useUac)uac.setPlaying(false);
     else if(!fadingPause && builtTrack.getPlayState()==AudioTrack.PLAYSTATE_PLAYING)builtTrack.pause();
     synchronized(lock){if(!released && !wantPlay && pendingSeek<0)try{lock.wait(50);}catch(InterruptedException ignored){}}
     continue;
    }
    if(useUac){uac.setPlaying(true);}
    else if(builtTrack.getPlayState()!=AudioTrack.PLAYSTATE_PLAYING){
     builtTrack.play();if(outputEnd)drainDeadline=SystemClock.elapsedRealtime()+bufferMs+120;
    }

    if(floatOff<floatLim){
     int avail=floatLim-floatOff,chunkFrames=Math.min(avail/outCh,2048);
     if(chunkFrames<=0){floatOff=floatLim;packedOff=0;packedLen=0;packedBps=0;continue;}
     int chunk=chunkFrames*outCh;
     HiFiDsp.Config cfg=dspConfig;boolean btAuto=!useUac && btOutputActive;
     boolean runDsp=(cfg!=null && !cfg.isBitPerfectBypass()) || btAuto;
     if(useUac){
      if(packedLen==0){
       int wantDspEnd=floatOff+chunk;
       if(dspDone<wantDspEnd){
        if(runDsp)dsp.process(pending,dspDone,wantDspEnd-dspDone,outCh,outSampleRate,cfg,btAuto);
        dspDone=wantDspEnd;
       }
       float scale=uacGain*focusGain*sleepGain;
       boolean needDither=runDsp || scale<0.9999f || rampPos<rampTotal || (outEnc==AudioFormat.ENCODING_PCM_16BIT && !lossless16);
       if(byteBuf.length<chunk*4)byteBuf=new byte[chunk*4];
       packedLen=packPcmShaped(pending,floatOff,chunk,outCh,outEnc,scale,needDither,rngHolder,nsState,byteBuf);
       packedOff=0;packedBps=packedLen/chunk;
      }
      int frameBytes=packedBps*outCh;
      int remFrames=(packedLen-packedOff)/frameBytes;
      int wf=uac.writeFrames(byteBuf,packedOff,remFrames);
      if(wf<0)throw new IllegalStateException("USB write error");
      if(wf>0){
       packedOff+=wf*frameBytes;floatOff+=wf*outCh;writtenFrames+=wf;
       if(packedOff>=packedLen){packedOff=0;packedLen=0;packedBps=0;}
      }else{synchronized(lock){if(!released && wantPlay && pendingSeek<0)try{lock.wait(8);}catch(InterruptedException ignored){}}}
     }else{
      int framesDone=0;
      float swScale=usbBitPerfect?sleepGain:1f;
      if(outEnc==AudioFormat.ENCODING_PCM_FLOAT){
       int wantDspEnd=floatOff+chunk;
       if(dspDone<wantDspEnd){
        if(runDsp)dsp.process(pending,dspDone,wantDspEnd-dspDone,outCh,outSampleRate,cfg,btAuto);
        dspDone=wantDspEnd;
       }
       float[] srcBuf=pending;int srcOff=floatOff;
       if(swScale<0.9999f){
        if(scaleScratch.length<chunk)scaleScratch=new float[chunk];
        for(int i=0;i<chunk;i++)scaleScratch[i]=pending[floatOff+i]*swScale;
        srcBuf=scaleScratch;srcOff=0;
       }
       int ws=builtTrack.write(srcBuf,srcOff,chunk,AudioTrack.WRITE_NON_BLOCKING);
       if(ws>0)framesDone=ws/outCh;
      }else{
       if(packedLen==0){
        int wantDspEnd=floatOff+chunk;
        if(dspDone<wantDspEnd){
         if(runDsp)dsp.process(pending,dspDone,wantDspEnd-dspDone,outCh,outSampleRate,cfg,btAuto);
         dspDone=wantDspEnd;
        }
        boolean needDither=runDsp || swScale<0.9999f || (outEnc==AudioFormat.ENCODING_PCM_16BIT && (!lossless16 || (!usbBitPerfect && focusGain<0.9999f) || rampPos<rampTotal));
        if(byteBuf.length<chunk*4)byteBuf=new byte[chunk*4];
        packedLen=packPcmShaped(pending,floatOff,chunk,outCh,outEnc,swScale,needDither,rngHolder,nsState,byteBuf);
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
     boolean drained=useUac?(uac.bufferedFrames()==0 && uac.playedFrames()>=writtenFrames):(playedFrames(builtTrack)>=writtenFrames);
     if(drained || SystemClock.elapsedRealtime()>=drainDeadline){
      if(!completionSent){
       completionSent=true;wantPlay=false;
       if(useUac)uac.setPlaying(false);else builtTrack.pause();
       main.post(()->{if(!released)listener.completed();});
      }
     }else{
      synchronized(lock){if(!released && wantPlay && pendingSeek<0)try{lock.wait(12);}catch(InterruptedException ignored){}}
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
       int decodedMs=outSampleRate>0
        ?anchorMs+(int)((writtenFrames+(long)(floatLim-floatOff+batchSamples)/outCh)*1000L/outSampleRate)
        :position();
       if(durationMs>0 && decodedMs+3500<durationMs && (uri.startsWith("https://") || uri.startsWith("http://"))){
        throw new java.io.IOException("premature network stream EOF at "+decodedMs+"/"+durationMs);
       }
       drainDeadline=SystemClock.elapsedRealtime()+bufferMs+220;
      }
     }else{
      if(batchSamples==0 && !inputEnd){
       int in=codec.dequeueInputBuffer(4000);
       if(in>=0){ByteBuffer ib=codec.getInputBuffer(in);ib.clear();int sz=extractor.readSampleData(ib,0);if(sz<0){codec.queueInputBuffer(in,0,0,0,MediaCodec.BUFFER_FLAG_END_OF_STREAM);inputEnd=true;}else{codec.queueInputBuffer(in,0,sz,extractor.getSampleTime(),0);extractor.advance();}}
      }
      break;
     }
    }
    floatOff=0;dspDone=0;packedOff=0;packedLen=0;packedBps=0;
    if(batchSamples>0){
     if(useUac && inRate!=outSampleRate){
      int need=(int)((long)batchSamples*outSampleRate/inRate)+outCh*16;
      if(pending==decoded || pending.length<need)pending=new float[Math.max(16384,need)];
      floatLim=resampleIfNeeded(decoded,batchSamples,outCh,inRate,outSampleRate,rsPhase,rsPrev,pending);
     }else{
      pending=decoded;floatLim=batchSamples;
     }
     if(floatLim>0)rampPos=applyRamp(pending,floatLim/outCh,outCh,rampPos,rampTotal);
    }else floatLim=0;
   }
   ditherState=rngHolder[0];
  }catch(Throwable t){
   if(!released){
    if(!prepared && uac==null){
     main.post(()->{if(released)return;try{AudioPlayer fb=new AudioPlayer.Native(app,listener);fallback=fb;if(specCallback!=null)specCallback.onSpec(usbTarget!=null?usbTarget.spec:UsbExclusive.SourceSpec.UNKNOWN,"已自动回退兼容引擎");fb.source(sourceContext!=null?sourceContext:app,uri,headers);fb.volume(focusGain);fb.prepare();}catch(Exception e){listener.failed();}});
    }else main.post(()->{if(!released)listener.failed();});
   }
  }finally{
   if(uac!=null)uac.setPlaying(false);
   if(builtTrack!=null){try{builtTrack.pause();}catch(Exception ignored){}try{builtTrack.flush();}catch(Exception ignored){}try{builtTrack.release();}catch(Exception ignored){}}
   if(codec!=null){try{codec.stop();}catch(Exception ignored){}try{codec.release();}catch(Exception ignored){}}
   try{extractor.release();}catch(Exception ignored){}
   if(http!=null)try{http.close();}catch(Exception ignored){}
  }
 }

 private static MediaCodec openDecoder(String mime,MediaFormat trackFormat)throws Exception{
  MediaCodec firstCodec=null;
  try{
   firstCodec=MediaCodec.createDecoderByType(mime);
   trackFormat.setInteger(MediaFormat.KEY_PCM_ENCODING,AudioFormat.ENCODING_PCM_FLOAT);
   firstCodec.configure(trackFormat,null,null,0);firstCodec.start();return firstCodec;
  }catch(Exception first){
   if(firstCodec!=null)try{firstCodec.release();}catch(Exception ignored){}
   MediaCodec c=MediaCodec.createDecoderByType(mime);
   if(Build.VERSION.SDK_INT>=29)trackFormat.removeKey(MediaFormat.KEY_PCM_ENCODING);
   else trackFormat.setInteger(MediaFormat.KEY_PCM_ENCODING,AudioFormat.ENCODING_PCM_16BIT);
   c.configure(trackFormat,null,null,0);c.start();return c;
  }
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
    if(!usbBitPerfect && focusGain<0.9999f)t.setVolume(focusGain);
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
   }else{
    float l=readSample(ob,enc),r=readSample(ob,enc),extra=0f;
    for(int c=2;c<inCh;c++)extra+=readSample(ob,enc);
    if(inCh>2){float mix=extra*0.5f/(inCh-2);l=clampUnit((l+mix)*0.85f);r=clampUnit((r+mix)*0.85f);}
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
