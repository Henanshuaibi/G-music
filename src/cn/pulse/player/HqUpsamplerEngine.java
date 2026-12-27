package cn.pulse.player;

/**
 * Mobile "HQPlayer" Native Engine Controller:
 * - Mode 1: Pure C + ARM64 NEON 1024-Tap Apodizing Kaiser-Bessel Poly-Sinc Integer Upsampler (>150 dB 0-20kHz SNR)
 * - Mode 2: Real-Time PCM -> DSD64 (2.8224 MHz) 5th-Order CIFF Sigma-Delta Modulator (116 dB 0-20kHz SNR)
 * - Mode 3: Real-Time PCM -> DSD128 (5.6448 MHz) 7th-Order CIFF Sigma-Delta Modulator (151+ dB 0-20kHz SNR)
 * - Mode 4: Real-Time PCM -> DSD256 (11.2896 MHz) 7th-Order CIFF Sigma-Delta Modulator (151+ dB 0-20kHz SNR)
 * Automatically feeds UAC2 Native Raw DSD_U32_BE when supported by the USB DAC, or falls back to DoP v1.1!
 */
public final class HqUpsamplerEngine {
 public static final int MODE_OFF=0;
 public static final int MODE_SINC_1024=1;
 public static final int MODE_DSD64=2;
 public static final int MODE_DSD128=3;
 public static final int MODE_DSD256=4;

 public static final String[] MODE_NAMES={
  "关闭（使用标准 96-Tap / 原生直通）",
  "1024 阶 Apodizing Poly-Sinc 升频（C+NEON · 150dB 超净过渡）",
  "实时 PCM → DSD64（5阶 Σ-Δ 调制 · 旁路 DAC 内部数字滤波）",
  "实时 PCM → DSD128（7阶 Σ-Δ 调制 · 151dB 母带级黑背景）",
  "实时 PCM → DSD256（7阶 11.2MHz · 需 UAC2 原生 Raw DSD 小尾巴）"
 };
 public static final String[] MODE_SHORT={"关","1024-Tap Sinc","PCM→DSD64","PCM→DSD128","PCM→DSD256"};

 public static final int PACK_DOP_24=0;
 public static final int PACK_DOP_32=1;
 public static final int PACK_RAW_DSD_U32=2;

 private static native long nativeCreate(int inRate,int pcmOutRate,int dsdMult,boolean apodizing);
 private static native void nativeReset(long handle);
 private static native void nativeDestroy(long handle);
 private static native int nativeProcessPcm(long handle,float[] in,int inOff,int inFrames,float[] out,int maxOutFrames);
 private static native int nativeProcessDsd(long handle,float[] in,int inOff,int inFrames,byte[] out,int maxOutFrames,int packMode);

 public static boolean isDsdMode(int mode){return mode>=MODE_DSD64 && mode<=MODE_DSD256;}
 public static int dsdMultiplier(int mode){
  if(mode==MODE_DSD64)return 64;
  if(mode==MODE_DSD128)return 128;
  if(mode==MODE_DSD256)return 256;
  return 0;
 }
 public static int dsdRateHz(int mode){return dsdMultiplier(mode)*44100;}
 public static int intermediatePcmRate(int mode){
  if(mode==MODE_DSD64)return 176400;
  if(mode==MODE_DSD128 || mode==MODE_DSD256)return 352800;
  return 0;
 }
 /** Returns preferred integer-multiple PCM rate for 1024-tap Poly-Sinc PCM mode (up to 384 kHz on UAC). */
 public static int preferredSincRate(int inRate,boolean isUac){
  if(inRate<=0)return 48000;
  int cap=isUac?384000:192000;
  int target=inRate*4;
  while(target>cap && target>inRate)target/=2;
  return Math.max(inRate,target);
 }

 private long handle;
 public final int inRate,pcmOutRate,dsdMult;
 public final boolean apodizing;

 private HqUpsamplerEngine(long handle,int inRate,int pcmOutRate,int dsdMult,boolean apodizing){
  this.handle=handle;this.inRate=inRate;this.pcmOutRate=pcmOutRate;this.dsdMult=dsdMult;this.apodizing=apodizing;
 }

 public static HqUpsamplerEngine createPcm(int inRate,int outRate,boolean apodizing){
  if(!UsbDacDriver.isNativeReady() || inRate<8000 || outRate<8000)return null;
  long h=nativeCreate(inRate,outRate,0,apodizing);
  return h==0?null:new HqUpsamplerEngine(h,inRate,outRate,0,apodizing);
 }

 public static HqUpsamplerEngine createDsd(int inRate,int dsdMult,boolean apodizing){
  if(!UsbDacDriver.isNativeReady() || inRate<8000 || dsdMult<=0)return null;
  int midRate=(dsdMult<=64)?176400:352800;
  long h=nativeCreate(inRate,midRate,dsdMult,apodizing);
  return h==0?null:new HqUpsamplerEngine(h,inRate,midRate,dsdMult,apodizing);
 }

 public int processPcm(float[] in,int inOff,int inFrames,float[] out,int maxOutFrames){
  if(handle==0 || out==null || maxOutFrames<=0)return 0;
  return nativeProcessPcm(handle,in,inOff,inFrames,out,maxOutFrames);
 }

 public int processDsd(float[] in,int inOff,int inFrames,byte[] out,int maxOutFrames,int packMode){
  if(handle==0 || dsdMult<=0 || out==null || maxOutFrames<=0)return 0;
  return nativeProcessDsd(handle,in,inOff,inFrames,out,maxOutFrames,packMode);
 }

 public void reset(){if(handle!=0)nativeReset(handle);}
 public void close(){
  long h=handle;handle=0;
  if(h!=0)nativeDestroy(h);
 }
}
