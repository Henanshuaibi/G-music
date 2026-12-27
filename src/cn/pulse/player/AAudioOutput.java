package cn.pulse.player;

/**
 * Native C AAudio MMAP Exclusive Low-Jitter Output Wrapper.
 * Gives wired headphones & phone DACs (non-USB path) a true kernel MMAP DMA direct stream
 * bypassing Android's AudioFlinger software mixer whenever supported by hardware.
 */
public final class AAudioOutput {
 private static native boolean nativeAvailable();
 private static native long nativeOpen(int sampleRate,int channels,int deviceId,int[] infoOut);
 private static native int nativeWrite(long handle,float[] data,int offsetFloats,int frames);
 private static native void nativeSetPlaying(long handle,boolean play);
 private static native int nativeSyncPower(long handle);
 private static native void nativeSetGain(long handle,float gain);
 private static native void nativeFlush(long handle);
 private static native long nativePlayedFrames(long handle);
 private static native int nativeBufferedFrames(long handle);
 private static native long nativeUnderruns(long handle);
 private static native int nativeStatus(long handle);
 private static native void nativeClose(long handle);

 public static boolean isAvailable(){
  if(!UsbDacDriver.isNativeReady())return false;
  try{return nativeAvailable();}catch(Throwable ignored){return false;}
 }

 public final int sampleRate,channels,format,framesPerBurst;
 public final boolean exclusive,mmapUsed;
 private long handle;
 private volatile boolean closed;

 private AAudioOutput(long handle,int[] info){
  this.handle=handle;
  this.sampleRate=info[0];
  this.channels=info[1];
  this.format=info[2];
  this.exclusive=(info[3]==0);
  this.mmapUsed=(info[4]!=0);
  this.framesPerBurst=info[5];
 }

 /** Opens an AAudio EXCLUSIVE low-latency stream; returns null on failure so caller seamlessly falls back to AudioTrack. */
 public static AAudioOutput open(int wantSampleRate,int channels,int deviceId){
  if(!isAvailable())return null;
  int[] info=new int[6];
  long h=nativeOpen(wantSampleRate,Math.max(1,Math.min(2,channels)),Math.max(0,deviceId),info);
  if(h==0)return null;
  if(info[0]<=0 || info[1]<=0){nativeClose(h);return null;}
  return new AAudioOutput(h,info);
 }

 public String badge(){
  String fmt=(format==2)?"32bit Float":"16bit PCM";
  if(mmapUsed && exclusive)return "AAudio MMAP 硬件独占 · "+UsbExclusive.rateName(sampleRate)+"/"+fmt;
  if(exclusive)return "AAudio 独占直通 · "+UsbExclusive.rateName(sampleRate)+"/"+fmt;
  return "AAudio 低抖动直通 · "+UsbExclusive.rateName(sampleRate)+"/"+fmt;
 }

 public synchronized int writeFloats(float[] buf,int offsetFloats,int frames){
  if(closed || handle==0 || frames<=0)return -1;
  return nativeWrite(handle,buf,offsetFloats,frames);
 }
 public synchronized void setPlaying(boolean play){if(!closed && handle!=0)nativeSetPlaying(handle,play);}
 /** Syncs hardware stream pause/start state on worker thread (1=running, 0=hardware-paused, -1=error/disconnected). */
 public synchronized int syncPower(){return (closed || handle==0)?-1:nativeSyncPower(handle);}
 public synchronized void setGain(float gain){if(!closed && handle!=0)nativeSetGain(handle,gain);}
 public synchronized void flush(){if(!closed && handle!=0)nativeFlush(handle);}
 public synchronized long playedFrames(){return (closed || handle==0)?0L:nativePlayedFrames(handle);}
 public synchronized int bufferedFrames(){return (closed || handle==0)?0:nativeBufferedFrames(handle);}
 public synchronized long underruns(){return (closed || handle==0)?0L:nativeUnderruns(handle);}
 public synchronized int errorCode(){return (closed || handle==0)?-1:nativeStatus(handle);}
 public synchronized boolean healthy(){return !closed && handle!=0 && nativeStatus(handle)==0;}
 public synchronized void close(){
  if(closed)return;
  closed=true;
  long h=handle;handle=0;
  if(h!=0)nativeClose(h);
 }
}
