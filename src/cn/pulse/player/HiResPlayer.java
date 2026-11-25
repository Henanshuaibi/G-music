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
 private volatile boolean prepared,released,wantPlay;private volatile int pendingSeek=-1,durationMs,anchorMs,outSampleRate=44100;
 private volatile long writtenFrames,headZero;private volatile float focusGain=1f,uacGain=1f,sleepGain=1f;private volatile boolean usbBitPerfect;
 private int ditherState=0x6d2b79f5;

 HiResPlayer(Context context,Listener listener,SpecCallback specCallback){
  this.app=context.getApplicationContext();this.listener=listener;this.specCallback=specCallback;
  this.uacGain=UsbExclusive.uacGain(UsbExclusive.uacVolume(this.app));
  this.dspConfig=HiFiDsp.load(this.app);
 }
 void setUsbTarget(UsbExclusive.Target target){this.usbTarget=target;}
 void setUacSession(UsbDacDriver.Session session){this.uacSession=session;}
 void setUacGain(float g){this.uacGain=Math.max(0f,Math.min(1f,g));}
 void setDspConfig(HiFiDsp.Config cfg){this.dspConfig=cfg;}
 void setSleepGain(float g){
  float v=Math.max(0f,Math.min(1f,g));this.sleepGain=v;
  AudioPlayer fb=fallback;if(fb!=null){fb.volume(focusGain*v);return;}
  AudioTrack t=track;if(t!=null && !usbBitPerfect)try{t.setVolume(focusGain*v);}catch(Exception ignored){}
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
   if(released || !prepared)return;wantPlay=true;
   UsbDacDriver.Session uac=uacSession;
   if(uac!=null)uac.setPlaying(true);
   else if(track!=null)try{track.play();}catch(IllegalStateException ignored){}
   lock.notifyAll();
  }
 }
 public void pause(){
  AudioPlayer fb=fallback;if(fb!=null){fb.pause();return;}
  synchronized(lock){
   wantPlay=false;
   UsbDacDriver.Session uac=uacSession;
   if(uac!=null)uac.setPlaying(false);
   else if(track!=null)try{if(track.getPlayState()==AudioTrack.PLAYSTATE_PLAYING)track.pause();}catch(IllegalStateException ignored){}
   lock.notifyAll();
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
  AudioTrack t=track;if(t!=null && !usbBitPerfect)try{t.setVolume(v*sleepGain);}catch(Exception ignored){}
 }
 public void release(){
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

 /** Packs normalized [-1, 1] floats into target PCM bytes (16bit, 24bit packed, 32bit, or float LE) with optional TPDF dither. */
 static int packPcmScaled(float[] src,int offset,int count,int encoding,float scale,boolean dither,int[] rngHolder,byte[] dst){
  int rng=rngHolder[0],o=0;boolean unity=scale>=0.99999f;
  if(encoding==AudioFormat.ENCODING_PCM_24BIT_PACKED){
   for(int i=0;i<count;i++){
    float v=(unity?src[offset+i]:src[offset+i]*scale)*8388608f;
    if(dither){rng=xorshift(rng);float u1=((rng&0xffff)/65536f)-0.5f;rng=xorshift(rng);float u2=((rng&0xffff)/65536f)-0.5f;v+=u1+u2;}
    int q=Math.round(v);if(q>8388607)q=8388607;else if(q<-8388608)q=-8388608;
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
    float scaled=(unity?src[offset+i]:src[offset+i]*scale)*32768f;
    if(dither){
     rng=xorshift(rng);float u1=((rng&0xffff)/65536f)-0.5f;
     rng=xorshift(rng);float u2=((rng&0xffff)/65536f)-0.5f;
     scaled+=u1+u2;
    }
    int q=Math.round(scaled);if(q>32767)q=32767;else if(q<-32768)q=-32768;
    dst[o++]=(byte)q;dst[o++]=(byte)(q>>>8);
   }
  }
  rngHolder[0]=rng;return o;
 }
 private static int xorshift(int x){x^=x<<13;x^=x>>>17;x^=x<<5;return x;}

 /** Linear/Hermite stereo resampler used ONLY when a clip's rate differs from UAC hardware rate; bypassed when equal. */
 private static int resampleIfNeeded(float[] in,int inSamples,int ch,int inRate,int outRate,double[] phaseHolder,float[] prevFrame,float[] out){
  if(inRate==outRate || inRate<=0 || outRate<=0 || inSamples<=0)return inSamples;
  int inFrames=inSamples/ch,outIdx=0;double step=(double)inRate/outRate,pos=phaseHolder[0];
  while(pos<inFrames && outIdx+ch<=out.length){
   int i0=(int)pos;float frac=(float)(pos-i0);
   for(int c=0;c<ch;c++){
    float s0=i0==0?prevFrame[c]:in[(i0-1)*ch+c];
    float s1=in[i0*ch+c];
    float s2=i0+1<inFrames?in[(i0+1)*ch+c]:s1;
    out[outIdx++]=s1+(s2-s1)*frac+0.12f*frac*(1f-frac)*(s2-2f*s1+s0);
   }
   pos+=step;
  }
  if(inFrames>0){for(int c=0;c<ch;c++)prevFrame[c]=in[(inFrames-1)*ch+c];}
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
   String note=useUac?(uac.profile.bitResolution+"bit 原生 USB 直驱"+(inRate==outSampleRate?" · 零重采样":" · 重采样适配")):UsbExclusive.encodingName(outEnc)+(outEnc==AudioFormat.ENCODING_PCM_16BIT && !lossless16?" · TPDF抖动":"");
   if(specCallback!=null){final UsbExclusive.SourceSpec s=spec;final String n=note;main.post(()->{if(!released)specCallback.onSpec(s,n);});}

   double[] rsPhase={0.0};float[] rsPrev=new float[Math.max(2,outCh)];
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

   float[] scaleScratch=new float[outCh*1024];
   int dspDone=0;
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
     writtenFrames=0;anchorMs=seekTarget;rsPhase[0]=0.0;Arrays.fill(rsPrev,0f);dsp.reset();
     floatOff=0;floatLim=0;dspDone=0;inputEnd=false;outputEnd=false;completionSent=false;rampPos=0;
     extractor.seekTo(seekTarget*1000L,MediaExtractor.SEEK_TO_PREVIOUS_SYNC);codec.flush();
     skipUntilUs=seekTarget*1000L;
     if(wantPlay){if(useUac)uac.setPlaying(true);else builtTrack.play();}
     main.post(()->{if(!released)listener.seekCompleted();});
     continue;
    }
    if(!wantPlay){
     if(useUac)uac.setPlaying(false);
     else if(builtTrack.getPlayState()==AudioTrack.PLAYSTATE_PLAYING)builtTrack.pause();
     synchronized(lock){if(!released && !wantPlay && pendingSeek<0)try{lock.wait(50);}catch(InterruptedException ignored){}}
     continue;
    }
    if(useUac){uac.setPlaying(true);}
    else if(builtTrack.getPlayState()!=AudioTrack.PLAYSTATE_PLAYING){
     builtTrack.play();if(outputEnd)drainDeadline=SystemClock.elapsedRealtime()+bufferMs+120;
    }

    if(floatOff<floatLim){
     int avail=floatLim-floatOff,chunkFrames=Math.min(avail/outCh,1024),chunk=chunkFrames*outCh;
     HiFiDsp.Config cfg=dspConfig;boolean runDsp=cfg!=null && !cfg.isBitPerfectBypass();
     int wantDspEnd=floatOff+chunk;
     if(dspDone<wantDspEnd){
      if(runDsp)dsp.process(pending,dspDone,wantDspEnd-dspDone,outCh,outSampleRate,cfg);
      dspDone=wantDspEnd;
     }
     if(useUac){
      float scale=uacGain*focusGain*sleepGain;
      boolean needDither=runDsp || scale<0.9999f || rampPos<rampTotal || (outEnc==AudioFormat.ENCODING_PCM_16BIT && !lossless16);
      if(byteBuf.length<chunk*4)byteBuf=new byte[chunk*4];
      packPcmScaled(pending,floatOff,chunk,outEnc,scale,needDither,rngHolder,byteBuf);
      int wf=uac.writeFrames(byteBuf,0,chunkFrames);
      if(wf<0)throw new IllegalStateException("USB write error");
      if(wf>0){floatOff+=wf*outCh;writtenFrames+=wf;}
      else{synchronized(lock){if(!released && wantPlay && pendingSeek<0)try{lock.wait(8);}catch(InterruptedException ignored){}}}
     }else{
      int writtenSamples;
      float swScale=usbBitPerfect?sleepGain:1f;
      if(outEnc==AudioFormat.ENCODING_PCM_FLOAT){
       float[] srcBuf=pending;int srcOff=floatOff;
       if(swScale<0.9999f){
        if(scaleScratch.length<chunk)scaleScratch=new float[chunk];
        for(int i=0;i<chunk;i++)scaleScratch[i]=pending[floatOff+i]*swScale;
        srcBuf=scaleScratch;srcOff=0;
       }
       writtenSamples=builtTrack.write(srcBuf,srcOff,chunk,AudioTrack.WRITE_NON_BLOCKING);
      }else{
       boolean needDither=runDsp || swScale<0.9999f || (outEnc==AudioFormat.ENCODING_PCM_16BIT && (!lossless16 || (!usbBitPerfect && focusGain<0.9999f) || rampPos<rampTotal));
       if(byteBuf.length<chunk*4)byteBuf=new byte[chunk*4];
       int bytes=packPcmScaled(pending,floatOff,chunk,outEnc,swScale,needDither,rngHolder,byteBuf);
       int bPerSample=bytes/chunk;
       int wb=builtTrack.write(byteBuf,0,bytes,AudioTrack.WRITE_NON_BLOCKING);
       writtenSamples=wb>0?wb/bPerSample:wb;
      }
      if(writtenSamples>0){floatOff+=writtenSamples;writtenFrames+=writtenSamples/outCh;}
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

    // Batch-decode up to ~180ms per cycle so CPU wakes less often and hardware/USB buffers stay full.
    int batchSamples=0;
    for(int cycle=0;cycle<8 && !released && !outputEnd && batchSamples<outCh*8192 && pendingSeek<0;cycle++){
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
       int curMs=position();
       if(durationMs>0 && curMs+3500<durationMs && (uri.startsWith("https://") || uri.startsWith("http://"))){
        throw new java.io.IOException("premature network stream EOF at "+curMs+"/"+durationMs);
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
    floatOff=0;dspDone=0;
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
  try{
   MediaCodec c=MediaCodec.createDecoderByType(mime);
   trackFormat.setInteger(MediaFormat.KEY_PCM_ENCODING,AudioFormat.ENCODING_PCM_FLOAT);
   c.configure(trackFormat,null,null,0);c.start();return c;
  }catch(Exception first){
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
    int buf=Math.max(min*6,(rate/2)*frameBytes);buf=((buf+frameBytes-1)/frameBytes)*frameBytes;
    AudioFormat fmt=new AudioFormat.Builder().setSampleRate(rate).setChannelMask(mask).setEncoding(enc).build();
    AudioTrack t=new AudioTrack.Builder().setAudioAttributes(UsbExclusive.MEDIA).setAudioFormat(fmt).setBufferSizeInBytes(buf).setTransferMode(AudioTrack.MODE_STREAM).setPerformanceMode(AudioTrack.PERFORMANCE_MODE_NONE).build();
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
