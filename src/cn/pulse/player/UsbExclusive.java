package cn.pulse.player;
import android.content.Context;
import android.media.*;
import android.net.Uri;
import android.os.Build;
import java.io.*;
import java.util.*;
/**
 * Hi-Fi 音质与 USB 独占控制：
 * 1. 解析 FLAC STREAMINFO（含前置 ID3 标签）与 WAV fmt 头，获取真实采样率与 16/24/32bit 位深；
 * 2. Android 14+ 通过 MIXER_BEHAVIOR_BIT_PERFECT 按采样率 + 位深双维度匹配 USB 解码器原生直出格式；
 * 3. 管理 Hi-Res 32bit 浮点引擎与纯净音频焦点（拒绝通知压音）开关。
 */
public final class UsbExclusive {
 private UsbExclusive(){}
 static final AudioAttributes MEDIA=new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build();
 public static boolean enabled(Context c){return c.getSharedPreferences("playback",0).getBoolean("usbExclusive",false);}
 public static void setEnabled(Context c,boolean on){c.getSharedPreferences("playback",0).edit().putBoolean("usbExclusive",on).apply();}
 public static boolean hiResEngine(Context c){return c.getSharedPreferences("playback",0).getBoolean("hiResEngine",true);}
 public static void setHiResEngine(Context c,boolean on){c.getSharedPreferences("playback",0).edit().putBoolean("hiResEngine",on).apply();}
 public static boolean pureFocus(Context c){return c.getSharedPreferences("playback",0).getBoolean("pureFocus",true);}
 public static void setPureFocus(Context c,boolean on){c.getSharedPreferences("playback",0).edit().putBoolean("pureFocus",on).apply();}
 /** 后台防抢焦点：切到微信/浏览器/其他应用时不自动暂停音乐，仅来电或语音通话时暂停（默认开启）。 */
 public static boolean ignoreFocusLoss(Context c){return c.getSharedPreferences("playback",0).getBoolean("ignoreFocusLoss",true);}
 public static void setIgnoreFocusLoss(Context c,boolean on){c.getSharedPreferences("playback",0).edit().putBoolean("ignoreFocusLoss",on).apply();}
 public static boolean btEnhance(Context c){return c.getSharedPreferences("playback",0).getBoolean("btEnhance",true);}
 public static void setBtEnhance(Context c,boolean on){c.getSharedPreferences("playback",0).edit().putBoolean("btEnhance",on).apply();}
 /** UAC 硬件独占音量：0..100，首次默认 45（约 -27.5 dB，保护高敏入耳耳塞）；100 为 0.0 dB 满幅源码直通。 */
 public static int uacVolume(Context c){int v=c.getSharedPreferences("playback",0).getInt("uacVolume",45);return Math.max(0,Math.min(100,v));}
 public static void setUacVolume(Context c,int v){c.getSharedPreferences("playback",0).edit().putInt("uacVolume",Math.max(0,Math.min(100,v))).apply();}
 public static final int OVERSAMPLE_OFF=0,OVERSAMPLE_2X=1,OVERSAMPLE_4X=2;
 public static final String[] OVERSAMPLE_NAMES={
  "关闭（原生采样率 Bit-Perfect 直出）",
  "2x 整数倍升频（44.1→88.2k / 48→96k）",
  "4x 整数倍升频（44.1→176.4k / 48→192k）"
 };
 public static final int FILTER_LINEAR=0,FILTER_MIN_PHASE=1;
 public static final String[] FILTER_NAMES={
  "线性相位（Kaiser 96-Tap · 精准通透）",
  "最小相位（零预振铃 · 瞬态模拟自然）"
 };
 public static int oversampleMode(Context c){int v=c.getSharedPreferences("playback",0).getInt("oversampleMode",OVERSAMPLE_OFF);return Math.max(0,Math.min(OVERSAMPLE_NAMES.length-1,v));}
 public static void setOversampleMode(Context c,int m){c.getSharedPreferences("playback",0).edit().putInt("oversampleMode",Math.max(0,Math.min(OVERSAMPLE_NAMES.length-1,m))).apply();}
 public static int filterMode(Context c){int v=c.getSharedPreferences("playback",0).getInt("filterMode",FILTER_MIN_PHASE);return Math.max(0,Math.min(FILTER_NAMES.length-1,v));}
 public static void setFilterMode(Context c,int m){c.getSharedPreferences("playback",0).edit().putInt("filterMode",Math.max(0,Math.min(FILTER_NAMES.length-1,m))).apply();}
 public static boolean uacHwVolume(Context c){return c.getSharedPreferences("playback",0).getBoolean("uacHwVolume",true);}
 public static void setUacHwVolume(Context c,boolean on){c.getSharedPreferences("playback",0).edit().putBoolean("uacHwVolume",on).apply();}
 public static boolean uacUltraFineVol(Context c){return c.getSharedPreferences("playback",0).getBoolean("uacUltraFineVol",false);}
 public static void setUacUltraFineVol(Context c,boolean on){c.getSharedPreferences("playback",0).edit().putBoolean("uacUltraFineVol",on).apply();}
 public static boolean skipSilence(Context c){return c.getSharedPreferences("playback",0).getBoolean("skipSilence",false);}
 public static void setSkipSilence(Context c,boolean on){c.getSharedPreferences("playback",0).edit().putBoolean("skipSilence",on).apply();}
 public static boolean autoResumeOnPlug(Context c){return c.getSharedPreferences("playback",0).getBoolean("autoResumeOnPlug",false);}
 public static void setAutoResumeOnPlug(Context c,boolean on){c.getSharedPreferences("playback",0).edit().putBoolean("autoResumeOnPlug",on).apply();}
 /** EBU R128 (ITU-R BS.1770-4) 跨曲自动响度统一：默认关闭以保留原曲满幅动态与气势；开启后纯原声/A/B 对比自动旁路。 */
 public static boolean loudnessMatch(Context c){return c.getSharedPreferences("playback",0).getBoolean("loudnessMatch",false);}
 public static void setLoudnessMatch(Context c,boolean on){c.getSharedPreferences("playback",0).edit().putBoolean("loudnessMatch",on).apply();}
 /** 护耳听力保护：声学防疲劳滤峰 + 轻柔外化 + 防切歌突响稳压 + USB 安全音量上限 + 连续久听提醒。 */
 public static boolean earCareEnabled(Context c){return c!=null && c.getSharedPreferences("playback",0).getBoolean("earCareEnabled",false);}
 public static void setEarCareEnabled(Context c,boolean on){if(c!=null)c.getSharedPreferences("playback",0).edit().putBoolean("earCareEnabled",on).apply();}
 public static int earCareMaxUacVol(Context c){int v=c==null?70:c.getSharedPreferences("playback",0).getInt("earCareMaxUacVol",70);return (v==60||v==70||v==80||v==100)?v:70;}
 public static void setEarCareMaxUacVol(Context c,int cap){int v=(cap==60||cap==70||cap==80||cap==100)?cap:70;if(c!=null)c.getSharedPreferences("playback",0).edit().putInt("earCareMaxUacVol",v).apply();}
 public static int earCareRestMinutes(Context c){int v=c==null?60:c.getSharedPreferences("playback",0).getInt("earCareRestMinutes",60);return (v==0||v==30||v==45||v==60)?v:60;}
 public static void setEarCareRestMinutes(Context c,int min){int v=(min==0||min==30||min==45||min==60)?min:60;if(c!=null)c.getSharedPreferences("playback",0).edit().putInt("earCareRestMinutes",v).apply();}
 /** WHO-ITU H.870 敏感护耳模式：默认关闭（成人标准 80 dB(A)×40h），开启后切换至 75 dB(A)×40h 敏感人群参考标准。 */
 public static boolean earCareSensitive(Context c){return c!=null && c.getSharedPreferences("playback",0).getBoolean("earCareSensitive",false);}
 public static void setEarCareSensitive(Context c,boolean on){if(c!=null)c.getSharedPreferences("playback",0).edit().putBoolean("earCareSensitive",on).apply();}
 public static int clampSafeUacVolume(int percent,boolean earCareOn,int cap){
  int p=Math.max(0,Math.min(100,percent));
  if(!earCareOn || cap>=100 || cap<=0)return p;
  return Math.min(p,cap);
 }
 public static String earCareCapLabel(int cap){return cap>=100?"不限":(cap+"%");}

 /** v1.50 声学架构进阶参数：16路 FDN 厅堂 / KEMAR 真双耳 HRTF / 反削波微动态重建 / 纯C无损硬解 / DSD DoP v1.1 */
 public static int hallFdnMode(Context c){
  int v=c==null?HallFdnEngine.MODE_AUTO:c.getSharedPreferences("playback",0).getInt("hallFdnMode",HallFdnEngine.MODE_AUTO);
  return Math.max(HallFdnEngine.MODE_AUTO,Math.min(HallFdnEngine.MODE_CATHEDRAL,v));
 }
 public static void setHallFdnMode(Context c,int m){
  if(c!=null)c.getSharedPreferences("playback",0).edit().putInt("hallFdnMode",Math.max(HallFdnEngine.MODE_AUTO,Math.min(HallFdnEngine.MODE_CATHEDRAL,m))).apply();
 }
 public static int hrtfMode(Context c){
  int v=c==null?HrtfEngine.MODE_OFF:c.getSharedPreferences("playback",0).getInt("hrtfMode",HrtfEngine.MODE_OFF);
  return Math.max(HrtfEngine.MODE_OFF,Math.min(HrtfEngine.MODE_CUSTOM_SOFA,v));
 }
 public static void setHrtfMode(Context c,int m){
  if(c!=null)c.getSharedPreferences("playback",0).edit().putInt("hrtfMode",Math.max(HrtfEngine.MODE_OFF,Math.min(HrtfEngine.MODE_CUSTOM_SOFA,m))).apply();
 }
 public static int hrtfHeadScale(Context c){
  return HrtfEngine.clampHeadScale(c==null?100:c.getSharedPreferences("playback",0).getInt("hrtfHeadScale",100));
 }
 public static void setHrtfHeadScale(Context c,int pct){
  if(c!=null)c.getSharedPreferences("playback",0).edit().putInt("hrtfHeadScale",HrtfEngine.clampHeadScale(pct)).apply();
 }
 public static int hrtfPinnaDepth(Context c){
  return HrtfEngine.clampPinnaDepth(c==null?100:c.getSharedPreferences("playback",0).getInt("hrtfPinnaDepth",100));
 }
 public static void setHrtfPinnaDepth(Context c,int pct){
  if(c!=null)c.getSharedPreferences("playback",0).edit().putInt("hrtfPinnaDepth",HrtfEngine.clampPinnaDepth(pct)).apply();
 }
 public static int dynRestoreMode(Context c){
  int v=c==null?DynamicRestorer.MODE_OFF:c.getSharedPreferences("playback",0).getInt("dynRestoreMode",DynamicRestorer.MODE_OFF);
  return Math.max(DynamicRestorer.MODE_OFF,Math.min(DynamicRestorer.MODE_STRONG,v));
 }
 public static void setDynRestoreMode(Context c,int m){
  if(c!=null)c.getSharedPreferences("playback",0).edit().putInt("dynRestoreMode",Math.max(DynamicRestorer.MODE_OFF,Math.min(DynamicRestorer.MODE_STRONG,m))).apply();
 }
 public static boolean nativeLosslessDecode(Context c){
  return c==null || c.getSharedPreferences("playback",0).getBoolean("nativeLosslessDecode",true);
 }
 public static void setNativeLosslessDecode(Context c,boolean on){
  if(c!=null)c.getSharedPreferences("playback",0).edit().putBoolean("nativeLosslessDecode",on).apply();
 }
 public static boolean dsdDopEnabled(Context c){
  return c==null || c.getSharedPreferences("playback",0).getBoolean("dsdDopEnabled",true);
 }
 public static void setDsdDopEnabled(Context c,boolean on){
  if(c!=null)c.getSharedPreferences("playback",0).edit().putBoolean("dsdDopEnabled",on).apply();
 }

 /** v2.00 Reference Native Engine preferences: HQPlayer SDM/Sinc, UAC2 Raw DSD, AAudio MMAP, 4096-tap Phase Linear, Physics Stem Mixer, 60Hz Head Tracking */
 public static int hqMode(Context c){
  int v=c==null?HqUpsamplerEngine.MODE_OFF:c.getSharedPreferences("playback",0).getInt("hqMode",HqUpsamplerEngine.MODE_OFF);
  return Math.max(HqUpsamplerEngine.MODE_OFF,Math.min(HqUpsamplerEngine.MODE_DSD256,v));
 }
 public static void setHqMode(Context c,int m){
  if(c!=null)c.getSharedPreferences("playback",0).edit().putInt("hqMode",Math.max(HqUpsamplerEngine.MODE_OFF,Math.min(HqUpsamplerEngine.MODE_DSD256,m))).apply();
 }
 public static boolean usbRawDsdEnabled(Context c){
  return c==null || c.getSharedPreferences("playback",0).getBoolean("usbRawDsdEnabled",true);
 }
 public static void setUsbRawDsdEnabled(Context c,boolean on){
  if(c!=null)c.getSharedPreferences("playback",0).edit().putBoolean("usbRawDsdEnabled",on).apply();
 }
 public static boolean aaudioExclusive(Context c){
  return c!=null && c.getSharedPreferences("playback",0).getBoolean("aaudioExclusive",true);
 }
 public static void setAaudioExclusive(Context c,boolean on){
  if(c!=null)c.getSharedPreferences("playback",0).edit().putBoolean("aaudioExclusive",on).apply();
 }
 public static boolean phaseLinearMode(Context c){
  return c!=null && c.getSharedPreferences("playback",0).getBoolean("phaseLinearMode",false);
 }
 public static void setPhaseLinearMode(Context c,boolean on){
  if(c!=null)c.getSharedPreferences("playback",0).edit().putBoolean("phaseLinearMode",on).apply();
 }
 public static boolean smartAutoTune(Context c){
  return c!=null && c.getSharedPreferences("playback",0).getBoolean("smartAutoTune",false);
 }
 public static void setSmartAutoTune(Context c,boolean on){
  if(c!=null)c.getSharedPreferences("playback",0).edit().putBoolean("smartAutoTune",on).apply();
 }
 public static int headTrackingMode(Context c){
  int v=c==null?HeadTracker.MODE_OFF:c.getSharedPreferences("playback",0).getInt("headTrackingMode",HeadTracker.MODE_OFF);
  return Math.max(HeadTracker.MODE_OFF,Math.min(HeadTracker.MODE_PHONE_GYRO,v));
 }
 public static void setHeadTrackingMode(Context c,int m){
  if(c!=null)c.getSharedPreferences("playback",0).edit().putInt("headTrackingMode",Math.max(HeadTracker.MODE_OFF,Math.min(HeadTracker.MODE_PHONE_GYRO,m))).apply();
 }
 public static int stemPreset(Context c){
  int v=c==null?StemMixerEngine.PRESET_OFF:c.getSharedPreferences("playback",0).getInt("stemPreset",StemMixerEngine.PRESET_OFF);
  return Math.max(StemMixerEngine.PRESET_OFF,Math.min(StemMixerEngine.PRESET_CUSTOM,v));
 }
 public static int stemVocalDbX10(Context c){return clampStemDb(c==null?0:c.getSharedPreferences("playback",0).getInt("stemVocalDbX10",0));}
 public static int stemHarmonicDbX10(Context c){return clampStemDb(c==null?0:c.getSharedPreferences("playback",0).getInt("stemHarmonicDbX10",0));}
 public static int stemPercussiveDbX10(Context c){return clampStemDb(c==null?0:c.getSharedPreferences("playback",0).getInt("stemPercussiveDbX10",0));}
 public static int stemBackingWidth(Context c){return Math.max(0,Math.min(100,c==null?0:c.getSharedPreferences("playback",0).getInt("stemBackingWidth",0)));}
 private static int clampStemDb(int v){return Math.max(-120,Math.min(60,v));}
 public static void setStemPreset(Context c,int preset){
  if(c==null)return;
  int p=Math.max(StemMixerEngine.PRESET_OFF,Math.min(StemMixerEngine.PRESET_CUSTOM,preset));
  int[] vals=StemMixerEngine.presetParams(p);
  c.getSharedPreferences("playback",0).edit()
   .putInt("stemPreset",p)
   .putInt("stemVocalDbX10",vals[0]).putInt("stemHarmonicDbX10",vals[1])
   .putInt("stemPercussiveDbX10",vals[2]).putInt("stemBackingWidth",vals[3]).apply();
 }
 public static void setStemCustom(Context c,int vocalDbX10,int harmDbX10,int percDbX10,int backWidthPct){
  if(c==null)return;
  int v=clampStemDb(vocalDbX10),h=clampStemDb(harmDbX10),p=clampStemDb(percDbX10),w=Math.max(0,Math.min(100,backWidthPct));
  int preset=StemMixerEngine.isActive(v,h,p,w)?StemMixerEngine.PRESET_CUSTOM:StemMixerEngine.PRESET_OFF;
  c.getSharedPreferences("playback",0).edit()
   .putInt("stemPreset",preset)
   .putInt("stemVocalDbX10",v).putInt("stemHarmonicDbX10",h)
   .putInt("stemPercussiveDbX10",p).putInt("stemBackingWidth",w).apply();
 }
 public static int paeMode(Context c){
  int v=c==null?StemMixerEngine.PAE_OFF:c.getSharedPreferences("playback",0).getInt("paeMode",StemMixerEngine.PAE_OFF);
  return Math.max(StemMixerEngine.PAE_OFF,Math.min(StemMixerEngine.PAE_IMMERSIVE,v));
 }
 public static void setPaeMode(Context c,int m){
  if(c!=null)c.getSharedPreferences("playback",0).edit().putInt("paeMode",Math.max(StemMixerEngine.PAE_OFF,Math.min(StemMixerEngine.PAE_IMMERSIVE,m))).apply();
 }
 /** Dynamic psychoacoustic unmasking (215Hz anti-mud + 6.8kHz anti-sibilance): default ON automatically for tuned modes, 0-op on Bit-Perfect. */
 public static boolean dynamicUnmask(Context c){
  return c==null || c.getSharedPreferences("playback",0).getBoolean("dynamicUnmask",true);
 }
 public static void setDynamicUnmask(Context c,boolean on){
  if(c!=null)c.getSharedPreferences("playback",0).edit().putBoolean("dynamicUnmask",on).apply();
 }
 /** v2.30 Engine 1: 24-Band Bark Cochlear Veil-Lifter + Percussion-Aware LTAS Auto-Mastering. */
 public static boolean veilMode(Context c){
  return c!=null && c.getSharedPreferences("playback",0).getBoolean("v230VeilMode",false);
 }
 public static void setVeilMode(Context c,boolean on){
  if(c!=null)c.getSharedPreferences("playback",0).edit().putBoolean("v230VeilMode",on).apply();
 }
 /** v2.30 Engine 2: True 3D Out-of-Head Stage (STFT DirAC Azimuth ITD/ILD + 2026 Frontal 0-deg Externalization). */
 public static boolean stage3dPro(Context c){
  return c!=null && c.getSharedPreferences("playback",0).getBoolean("v230Stage3dPro",false);
 }
 public static void setStage3dPro(Context c,boolean on){
  if(c!=null)c.getSharedPreferences("playback",0).edit().putBoolean("v230Stage3dPro",on).apply();
 }
 /** v2.30 Engine 3: STFT Phase-Locked 2x Harmonic + Transient Bandwidth Extension. */
 public static boolean bweMode(Context c){
  return c!=null && c.getSharedPreferences("playback",0).getBoolean("v230BweMode",false);
 }
 public static void setBweMode(Context c,boolean on){
  if(c!=null)c.getSharedPreferences("playback",0).edit().putBoolean("v230BweMode",on).apply();
 }
 /** v2.30 Engine 5: Real-Time 2x Oversampled Jiles-Atherton Analog Tape Magnetic Hysteresis. */
 public static boolean tapeMode(Context c){
  return c!=null && c.getSharedPreferences("playback",0).getBoolean("v230TapeMode",false);
 }
 public static void setTapeMode(Context c,boolean on){
  if(c!=null)c.getSharedPreferences("playback",0).edit().putBoolean("v230TapeMode",on).apply();
 }
 /** v2.40 Engine 7: 513-Bin Soothe2-Class Dynamic Resonance Melter (melts harsh narrow-band peaks without muffling). */
 public static boolean sootheMode(Context c){
  return c!=null && c.getSharedPreferences("playback",0).getBoolean("v240SootheMode",false);
 }
 public static void setSootheMode(Context c,boolean on){
  if(c!=null)c.getSharedPreferences("playback",0).edit().putBoolean("v240SootheMode",on).apply();
 }
 /** v2.40 Engine 8: Habets/Nakatani STFT Blind Dereverberation (strips muddy room tail while keeping live transients). */
 public static boolean dereverbMode(Context c){
  return c!=null && c.getSharedPreferences("playback",0).getBoolean("v240DereverbMode",false);
 }
 public static void setDereverbMode(Context c,boolean on){
  if(c!=null)c.getSharedPreferences("playback",0).edit().putBoolean("v240DereverbMode",on).apply();
 }
 /** v2.40 Engine 9: Phase-Locked 33-66 Hz Sub-Octave Foundation + <135 Hz Stereo Bass Phase Alignment. */
 public static boolean subOctaveMode(Context c){
  return c!=null && c.getSharedPreferences("playback",0).getBoolean("v240SubOctaveMode",false);
 }
 public static void setSubOctaveMode(Context c,boolean on){
  if(c!=null)c.getSharedPreferences("playback",0).edit().putBoolean("v240SubOctaveMode",on).apply();
 }
 /** v2.40 Global 8-Core Intensity: 0 = 轻柔 (0.65x), 1 = 标准 (1.00x, default), 2 = 极致 (1.45x). */
 public static final int STRENGTH_GENTLE=0,STRENGTH_STANDARD=1,STRENGTH_EXTREME=2;
 public static final String[] STRENGTH_LABELS={"轻柔","标准","极致"};
 public static int v240Strength(Context c){
  int v=c==null?STRENGTH_STANDARD:c.getSharedPreferences("playback",0).getInt("v240Strength",STRENGTH_STANDARD);
  return Math.max(STRENGTH_GENTLE,Math.min(STRENGTH_EXTREME,v));
 }
 public static void setV240Strength(Context c,int level){
  if(c!=null)c.getSharedPreferences("playback",0).edit().putInt("v240Strength",Math.max(STRENGTH_GENTLE,Math.min(STRENGTH_EXTREME,level))).apply();
 }
 public static double v240StrengthScale(int level){
  if(level<=STRENGTH_GENTLE)return 0.65;
  if(level>=STRENGTH_EXTREME)return 1.45;
  return 1.0;
 }
 public static String v240StrengthLabel(int level){
  return STRENGTH_LABELS[Math.max(STRENGTH_GENTLE,Math.min(STRENGTH_EXTREME,level))];
 }
 public static HiFiDsp.AdvParams loadAdvParams(Context c){
  int voc=stemVocalDbX10(c),harm=stemHarmonicDbX10(c),perc=stemPercussiveDbX10(c),width=stemBackingWidth(c);
  boolean sleepSoft=false,studySteady=false;
  int betaMode=StudyMode.BETA_OFF,ambType=SleepAmbientEngine.OFF,ambMix=0;
  if(SleepMode.isActive(c)){
   sleepSoft=SleepMode.softProtect(c);
   if(sleepSoft)perc=Math.min(perc,-60);
   ambType=SleepMode.ambientType(c);
   ambMix=ambType>SleepAmbientEngine.OFF?SleepMode.ambientMixPct(c):0;
  }else if(StudyMode.isActive(c)){
   studySteady=StudyMode.steadyEnabled(c);
   int vm=StudyMode.vocalMode(c);
   if(vm==StudyMode.VOCAL_SOFT)voc=Math.min(voc,-75);
   else if(vm==StudyMode.VOCAL_INSTRUMENTAL)voc=-120;
   if(studySteady)perc=Math.min(perc,-25);
   betaMode=StudyMode.betaModMode(c);
   ambType=StudyMode.ambientType(c);
   ambMix=ambType>SleepAmbientEngine.OFF?StudyMode.ambientMixPct(c):0;
  }
  return new HiFiDsp.AdvParams(
   hallFdnMode(c),hrtfMode(c),hrtfHeadScale(c),hrtfPinnaDepth(c),dynRestoreMode(c),
   voc,harm,perc,width,
   headTrackingMode(c),phaseLinearMode(c),SofaHrtf.version(),
   sleepSoft,studySteady,betaMode,ambType,ambMix,
   paeMode(c),dynamicUnmask(c),EarCalibration.load(c),
   veilMode(c),stage3dPro(c),bweMode(c),tapeMode(c),
   sootheMode(c),dereverbMode(c),subOctaveMode(c),v240Strength(c));
 }

 /** Continuous headphone listening exposure tracker (WHO 60/60 rule: resets automatically after >=5 min rest). */
 public static final class EarCareTracker {
  public static final long REST_RESET_MS=5L*60_000L;
  private long activeMs=0L,lastTickMs=0L,pausedSinceMs=0L;
  private int dismissedCycle=0;
  public synchronized void update(long nowMs,boolean activeHeadphonePlay,int limitMin){
   if(nowMs<=0L)return;
   if(activeHeadphonePlay){
    if(pausedSinceMs>0L){
     if(nowMs-pausedSinceMs>=REST_RESET_MS){activeMs=0L;dismissedCycle=0;}
     pausedSinceMs=0L;
    }
    if(lastTickMs>0L && nowMs>lastTickMs){
     long dt=Math.min(nowMs-lastTickMs,30_000L);
     activeMs+=dt;
    }
    lastTickMs=nowMs;
   }else{
    if(lastTickMs>0L && nowMs>lastTickMs){
     long dt=Math.min(nowMs-lastTickMs,15_000L);
     activeMs+=dt;
    }
    lastTickMs=0L;
    if(pausedSinceMs<=0L && activeMs>0L)pausedSinceMs=nowMs;
    else if(pausedSinceMs>0L && nowMs-pausedSinceMs>=REST_RESET_MS){activeMs=0L;dismissedCycle=0;pausedSinceMs=0L;}
   }
   if(limitMin<=0)dismissedCycle=0;
  }
  public synchronized int activeMinutes(){return (int)(activeMs/60_000L);}
  public synchronized boolean shouldRemind(int limitMin){
   if(limitMin<=0)return false;
   int cycle=(int)(activeMs/(limitMin*60_000L));
   return cycle>=1 && cycle>dismissedCycle;
  }
  public synchronized void dismissReminder(int limitMin){
   if(limitMin<=0)return;
   int cycle=(int)(activeMs/(limitMin*60_000L));
   if(cycle>dismissedCycle)dismissedCycle=cycle;
  }
  public synchronized void reset(){activeMs=0L;lastTickMs=0L;pausedSinceMs=0L;dismissedCycle=0;}
 }

 public static float uacGain(int vol){if(vol<=0)return 0f;if(vol>=100)return 1f;return (float)Math.pow(10.0,((vol-100)*0.50)/20.0);}
 public static String uacVolumeLabel(int vol){if(vol<=0)return "0%（静音）";if(vol>=100)return "100%（0.0 dB 满幅源码直通）";return String.format(Locale.US,"%d%%（%.1f dB）",vol,(vol-100)*0.50f);}
 public static boolean platformSupported(){return true;}
 public static boolean systemMixerSupported(){return Build.VERSION.SDK_INT>=34;}
 static boolean isUsb(int type){return type==AudioDeviceInfo.TYPE_USB_HEADSET || type==AudioDeviceInfo.TYPE_USB_DEVICE;}
 static boolean isBluetooth(int type){return type==AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || type==26 || type==27 || type==30;}
 static AudioDeviceInfo usbOutput(AudioManager audio){if(audio==null)return null;for(AudioDeviceInfo d:audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS))if(isUsb(d.getType()))return d;return null;}
 static boolean hasUsbOutput(AudioManager audio){return usbOutput(audio)!=null;}
 static AudioDeviceInfo bluetoothOutput(AudioManager audio){
  if(audio==null)return null;AudioDeviceInfo fb=null;
  for(AudioDeviceInfo d:audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)){
   if(isBluetooth(d.getType())){if(d.getType()==AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || d.getType()==26)return d;fb=d;}
  }
  return fb;
 }
 static boolean hasBluetoothOutput(AudioManager audio){return !hasUsbOutput(audio) && bluetoothOutput(audio)!=null;}
 static String bluetoothName(AudioManager audio){
  AudioDeviceInfo d=bluetoothOutput(audio);if(d==null)return "";
  CharSequence p=d.getProductName();return p!=null && p.length()>0?p.toString().trim():"蓝牙音频设备";
 }

 public static final class SourceSpec {
  public static final SourceSpec UNKNOWN=new SourceSpec("",0,0,0,0,false);
  public final String codec;public final int sampleRate,bitDepth,channels,bitrateKbps;public final boolean lossless;
  public SourceSpec(String codec,int sampleRate,int bitDepth,int channels,int bitrateKbps,boolean lossless){
   this.codec=codec==null?"":codec;this.sampleRate=Math.max(0,sampleRate);this.bitDepth=Math.max(0,bitDepth);
   this.channels=Math.max(0,channels);this.bitrateKbps=Math.max(0,bitrateKbps);this.lossless=lossless;
  }
  public String badge(){
   StringBuilder b=new StringBuilder();if(!codec.isEmpty())b.append(codec);
   if(codec.startsWith("DSD")){
    if(b.length()>0)b.append(' ');
    b.append(codec.contains("128")?"5.6MHz/1bit":"2.8MHz/1bit");
   }else if(sampleRate>0){if(b.length()>0)b.append(' ');b.append(rateName(sampleRate));if(bitDepth>0)b.append('/').append(bitDepth).append("bit");}
   if(!lossless && bitrateKbps>0){if(b.length()>0)b.append(" · ");b.append(bitrateKbps).append("k");}
   return b.toString();
  }
  public String detail(){
   if(codec.isEmpty() && sampleRate<=0)return "等待载入歌曲";
   StringBuilder b=new StringBuilder();
   if(!codec.isEmpty())b.append(codec).append(lossless?" 无损":"");
   if(codec.startsWith("DSD")){
    b.append(" · ").append(codec.contains("128")?"5.64MHz / 1bit":"2.82MHz / 1bit");
   }else{
    if(sampleRate>0){if(b.length()>0)b.append(" · ");b.append(rateName(sampleRate));}
    if(bitDepth>0)b.append(" / ").append(bitDepth).append("bit");
   }
   if(channels==2)b.append(" / 立体声");else if(channels==1)b.append(" / 单声道");else if(channels>2)b.append(" / ").append(channels).append("声道");
   if(bitrateKbps>0)b.append(" · ").append(bitrateKbps).append("kbps");
   return b.toString();
  }
 }

 public static final class Target {
  public final AudioDeviceInfo device;public final AudioFormat format;public final SourceSpec spec;public final String status;
  Target(AudioDeviceInfo device,AudioFormat format,SourceSpec spec,String status){this.device=device;this.format=format;this.spec=spec==null?SourceSpec.UNKNOWN:spec;this.status=status==null?"":status;}
  public boolean bitPerfect(){return format!=null;}
 }

 static int encodingBits(int e){
  switch(e){case AudioFormat.ENCODING_PCM_8BIT:return 8;case AudioFormat.ENCODING_PCM_16BIT:return 16;case AudioFormat.ENCODING_PCM_24BIT_PACKED:return 24;case AudioFormat.ENCODING_PCM_32BIT:case AudioFormat.ENCODING_PCM_FLOAT:return 32;default:return 0;}
 }
 static int score(int rate,int encoding,int channels,int wantRate){return score(rate,encoding,channels,wantRate,16,false);}
 static int score(int rate,int encoding,int channels,int wantRate,int wantBits,boolean hiRes){
  int s=0;
  if(wantRate>0 && rate>0){
   if(rate==wantRate)s+=1000000;
   else if(rate>wantRate && rate%wantRate==0)s+=600000-Math.min(200000,rate/10);
   else if(rate>wantRate)s+=300000-Math.min(250000,(rate-wantRate)/2);
   else s-=Math.min(400000,(wantRate-rate)/2);
  }
  int bits=encodingBits(encoding);
  if(!hiRes){
   if(encoding==AudioFormat.ENCODING_PCM_16BIT)s+=500;else if(bits==24)s+=300;else if(bits==32)s+=200;
  }else{
   int target=wantBits>0?wantBits:24;
   if(target<=16){
    if(encoding==AudioFormat.ENCODING_PCM_16BIT)s+=600;
    else if(encoding==AudioFormat.ENCODING_PCM_24BIT_PACKED)s+=550;
    else if(encoding==AudioFormat.ENCODING_PCM_32BIT)s+=520;
    else if(encoding==AudioFormat.ENCODING_PCM_FLOAT)s+=500;
   }else if(target<=24){
    if(encoding==AudioFormat.ENCODING_PCM_24BIT_PACKED)s+=700;
    else if(encoding==AudioFormat.ENCODING_PCM_32BIT)s+=680;
    else if(encoding==AudioFormat.ENCODING_PCM_FLOAT)s+=660;
    else if(encoding==AudioFormat.ENCODING_PCM_16BIT)s+=100;
   }else{
    if(encoding==AudioFormat.ENCODING_PCM_32BIT)s+=720;
    else if(encoding==AudioFormat.ENCODING_PCM_FLOAT)s+=700;
    else if(encoding==AudioFormat.ENCODING_PCM_24BIT_PACKED)s+=600;
    else if(encoding==AudioFormat.ENCODING_PCM_16BIT)s+=100;
   }
  }
  if(channels==2)s+=50;
  return s;
 }
 static int pick(int[][] candidates,int wantRate){return pick(candidates,wantRate,16,false);}
 static int pick(int[][] candidates,int wantRate,int wantBits,boolean hiRes){
  int best=-1,bestScore=Integer.MIN_VALUE;
  for(int i=0;i<candidates.length;i++){int s=score(candidates[i][0],candidates[i][1],candidates[i][2],wantRate,wantBits,hiRes);if(s>bestScore){bestScore=s;best=i;}}
  return best;
 }
 static String encodingName(int e){switch(e){case AudioFormat.ENCODING_PCM_16BIT:return "16bit";case AudioFormat.ENCODING_PCM_24BIT_PACKED:return "24bit";case AudioFormat.ENCODING_PCM_32BIT:return "32bit";case AudioFormat.ENCODING_PCM_FLOAT:return "32bit float";case AudioFormat.ENCODING_PCM_8BIT:return "8bit";default:return "编码"+e;}}
 static String rateName(int rate){return (rate%1000==0?String.valueOf(rate/1000):String.format(Locale.US,"%.1f",rate/1000f))+"kHz";}
 static String formatName(int rate,int encoding,int channels){return rateName(rate)+" / "+encodingName(encoding)+(channels==2?" / 立体声":channels>0?" / "+channels+"声道":"");}

 /** Parses FLAC STREAMINFO (skipping ID3v2 if within buffer), WAV fmt, or DSF/DFF DSD header bytes. */
 static SourceSpec parseHeader(byte[] b,int len){
  if(b==null || len<12)return null;
  if(len>=76 && b[0]=='D' && b[1]=='S' && b[2]=='D' && b[3]==' ' && b[28]=='f' && b[29]=='m' && b[30]=='t' && b[31]==' '){
   int ch=(b[52]&255)|((b[53]&255)<<8)|((b[54]&255)<<16)|((b[55]&255)<<24);
   int dsdRate=(b[56]&255)|((b[57]&255)<<8)|((b[58]&255)<<16)|((b[59]&255)<<24);
   if(ch==2 && (dsdRate==2822400 || dsdRate==5644800)){
    return new SourceSpec(dsdRate>=5644800?"DSD128":"DSD64",dsdRate/32,1,2,dsdRate*2/1000,true);
   }
  }
  if(len>=32 && b[0]=='F' && b[1]=='R' && b[2]=='M' && b[3]=='8' && b[12]=='D' && b[13]=='S' && b[14]=='D' && b[15]==' '){
   // Scan PROP/FS for DFF DSD rate
   int p=16;
   while(p+12<=len){
    long csz=(((long)(b[p+4]&255))<<56)|(((long)(b[p+5]&255))<<48)|(((long)(b[p+6]&255))<<40)|(((long)(b[p+7]&255))<<32)|(((long)(b[p+8]&255))<<24)|(((long)(b[p+9]&255))<<16)|(((long)(b[p+10]&255))<<8)|(b[p+11]&255);
    if(b[p]=='P' && b[p+1]=='R' && b[p+2]=='O' && b[p+3]=='P'){
     int sub=p+16,end=(int)Math.min(len,p+12+csz);
     while(sub+16<=end){
      long ssz=(((long)(b[sub+8]&255))<<24)|(((long)(b[sub+9]&255))<<16)|(((long)(b[sub+10]&255))<<8)|(b[sub+11]&255);
      if(b[sub]=='F' && b[sub+1]=='S' && b[sub+2]==' ' && b[sub+3]==' ' && sub+16<=end){
       int dsdRate=((b[sub+12]&255)<<24)|((b[sub+13]&255)<<16)|((b[sub+14]&255)<<8)|(b[sub+15]&255);
       if(dsdRate==2822400 || dsdRate==5644800)return new SourceSpec(dsdRate>=5644800?"DSD128":"DSD64",dsdRate/32,1,2,dsdRate*2/1000,true);
      }
      if(ssz<0 || sub+12+ssz>end)break;
      sub+=(int)(12+ssz+(ssz&1L));
     }
     break;
    }
    if(csz<0 || p+12+csz>len)break;
    p+=(int)(12+csz+(csz&1L));
   }
  }
  int off=id3Skip(b,len);
  if(off>=0 && off+42<=len && b[off]=='f' && b[off+1]=='L' && b[off+2]=='a' && b[off+3]=='C')return parseFlacBlocks(b,off+4,len);
  if(b[0]=='R' && b[1]=='I' && b[2]=='F' && b[3]=='F' && b[8]=='W' && b[9]=='A' && b[10]=='V' && b[11]=='E'){
   int p=12;
   while(p+8<=len){
    int csize=(b[p+4]&255)|((b[p+5]&255)<<8)|((b[p+6]&255)<<16)|((b[p+7]&255)<<24);
    if(csize<0)break;
    if(b[p]=='f' && b[p+1]=='m' && b[p+2]=='t' && b[p+3]==' ' && csize>=16 && p+8+16<=len){
     int fmt=(b[p+8]&255)|((b[p+9]&255)<<8),ch=(b[p+10]&255)|((b[p+11]&255)<<8);
     int rate=(b[p+12]&255)|((b[p+13]&255)<<8)|((b[p+14]&255)<<16)|((b[p+15]&255)<<24);
     int byteRate=(b[p+16]&255)|((b[p+17]&255)<<8)|((b[p+18]&255)<<16)|((b[p+19]&255)<<24);
     int bits=(b[p+22]&255)|((b[p+23]&255)<<8);
     if(fmt==0xfffe && csize>=40 && p+8+20<=len){int valid=(b[p+26]&255)|((b[p+27]&255)<<8);if(valid>0)bits=valid;}
     boolean lossless=fmt==1 || fmt==3 || fmt==0xfffe;
     if(rate>0)return new SourceSpec("WAV",rate,bits,ch,byteRate>0?(byteRate*8+500)/1000:0,lossless);
     break;
    }
    long next=(long)p+8+csize+(csize&1);if(next>len)break;p=(int)next;
   }
  }
  return null;
 }
 private static int id3Skip(byte[] b,int len){
  if(len>=10 && b[0]=='I' && b[1]=='D' && b[2]=='3'){
   int size=((b[6]&0x7f)<<21)|((b[7]&0x7f)<<14)|((b[8]&0x7f)<<7)|(b[9]&0x7f);
   return 10+size+((b[5]&0x10)!=0?10:0);
  }
  return 0;
 }
 private static SourceSpec parseFlacBlocks(byte[] b,int p,int len){
  while(p+4<=len){
   boolean last=(b[p]&0x80)!=0;int type=b[p]&0x7f,blen=((b[p+1]&255)<<16)|((b[p+2]&255)<<8)|(b[p+3]&255);
   p+=4;if(p+blen>len)break;
   if(type==0 && blen>=34){
    int q=p+10,rate=((b[q]&255)<<12)|((b[q+1]&255)<<4)|((b[q+2]&240)>>>4);
    int ch=((b[q+2]>>>1)&7)+1,bits=(((b[q+2]&1)<<4)|((b[q+3]&240)>>>4))+1;
    if(rate>0)return new SourceSpec("FLAC",rate,bits,ch,0,true);
   }
   if(last)break;p+=blen;
  }
  return null;
 }
 static SourceSpec probeStreamHeader(Context context,String source){
  if(source==null || source.startsWith("https://") || source.startsWith("http://"))return null;
  try(InputStream in=source.startsWith("content:")?context.getContentResolver().openInputStream(Uri.parse(source)):new FileInputStream(source)){
   if(in==null)return null;
   byte[] head=new byte[8192];int n=readFully(in,head,0,head.length);
   SourceSpec direct=parseHeader(head,n);if(direct!=null)return direct;
   int skip=id3Skip(head,n);
   if(skip>n && skip<16*1024*1024){
    long rem=skip-n;while(rem>0){long s=in.skip(rem);if(s<=0){if(in.read()<0)return null;s=1;}rem-=s;}
    byte[] flac=new byte[256];int fn=readFully(in,flac,0,flac.length);
    if(fn>=42 && flac[0]=='f' && flac[1]=='L' && flac[2]=='a' && flac[3]=='C')return parseFlacBlocks(flac,4,fn);
   }
  }catch(Exception ignored){}
  return null;
 }
 private static int readFully(InputStream in,byte[] buf,int off,int len)throws IOException{int total=0;while(total<len){int r=in.read(buf,off+total,len-total);if(r<=0)break;total+=r;}return total;}
 static String codecLabel(String mime){
  if(mime==null)return "";String m=mime.toLowerCase(Locale.ROOT);
  if(m.contains("flac"))return "FLAC";if(m.contains("raw")||m.contains("wav"))return "WAV";if(m.contains("alac"))return "ALAC";
  if(m.contains("mp4a")||m.contains("aac"))return "AAC";if(m.contains("mpeg")||m.contains("mp3"))return "MP3";
  if(m.contains("opus"))return "Opus";if(m.contains("vorbis")||m.contains("ogg"))return "Vorbis";
  return "";
 }
 static boolean isLosslessMime(String mime){if(mime==null)return false;String m=mime.toLowerCase(Locale.ROOT);return m.contains("flac")||m.contains("raw")||m.contains("wav")||m.contains("alac");}
 static SourceSpec fromMediaFormat(MediaFormat f,SourceSpec header){
  if(f==null)return header==null?SourceSpec.UNKNOWN:header;
  String mime=f.getString(MediaFormat.KEY_MIME);
  String codec=header!=null && !header.codec.isEmpty()?header.codec:codecLabel(mime);
  int rate=header!=null && header.sampleRate>0?header.sampleRate:(f.containsKey(MediaFormat.KEY_SAMPLE_RATE)?f.getInteger(MediaFormat.KEY_SAMPLE_RATE):0);
  int ch=header!=null && header.channels>0?header.channels:(f.containsKey(MediaFormat.KEY_CHANNEL_COUNT)?f.getInteger(MediaFormat.KEY_CHANNEL_COUNT):0);
  int bits=header!=null && header.bitDepth>0?header.bitDepth:0;
  if(bits<=0 && f.containsKey("bits-per-sample"))try{bits=f.getInteger("bits-per-sample");}catch(Exception ignored){}
  if(bits<=0 && f.containsKey(MediaFormat.KEY_PCM_ENCODING))try{bits=encodingBits(f.getInteger(MediaFormat.KEY_PCM_ENCODING));}catch(Exception ignored){}
  int kbps=header!=null && header.bitrateKbps>0?header.bitrateKbps:0;
  if(kbps<=0 && f.containsKey(MediaFormat.KEY_BIT_RATE))try{kbps=(f.getInteger(MediaFormat.KEY_BIT_RATE)+500)/1000;}catch(Exception ignored){}
  boolean lossless=(header!=null && header.lossless)||isLosslessMime(mime);
  return new SourceSpec(codec,rate,bits,ch,kbps,lossless);
 }
 static SourceSpec probe(Context context,String source,Map<String,String> headers){
  SourceSpec header=context==null?null:probeStreamHeader(context,source);
  if(header!=null && header.sampleRate>0 && header.bitDepth>0)return header;
  MediaExtractor ex=new MediaExtractor();MediaDataSource http=null;
  try{
   if(source.startsWith("content:") && context!=null)ex.setDataSource(context,Uri.parse(source),headers);
   else if(source.startsWith("https://") || source.startsWith("http://")){
    HttpAudioSource hs=new HttpAudioSource(source,headers);hs.setDisableFullPreload(true);http=hs;
    byte[] head=new byte[512];int hn=hs.readAt(0,head,0,head.length);
    if(hn>=16){SourceSpec h=parseHeader(head,hn);if(h!=null && h.sampleRate>0 && h.bitDepth>0)return h;}
    ex.setDataSource(http);
   }
   else if(source.startsWith("/"))ex.setDataSource(source);
   else ex.setDataSource(source,headers);
   for(int i=0;i<ex.getTrackCount();i++){MediaFormat f=ex.getTrackFormat(i);String mime=f.getString(MediaFormat.KEY_MIME);if(mime!=null && mime.startsWith("audio/"))return fromMediaFormat(f,header);}
  }catch(Exception ignored){}finally{try{ex.release();}catch(Exception ignored){}if(http!=null)try{http.close();}catch(Exception ignored){}}
  return header==null?SourceSpec.UNKNOWN:header;
 }

 static Target prepareOutput(Context context,AudioManager audio,String source,Map<String,String> headers,boolean exclusive,boolean hiRes){
  return prepareOutput(context,audio,source,headers,exclusive,hiRes,null);
 }
 static Target prepareOutput(Context context,AudioManager audio,String source,Map<String,String> headers,boolean exclusive,boolean hiRes,SourceSpec preProbed){
  SourceSpec spec=(preProbed!=null && preProbed!=SourceSpec.UNKNOWN)?preProbed:probe(context,source,headers);
  if(!exclusive)return new Target(null,null,spec,"");
  if(!systemMixerSupported())return new Target(null,null,spec,"系统混音未开放 bit-perfect，优先使用 UAC 硬件直驱");
  try{return Api34.apply(audio,spec,hiRes);}catch(RuntimeException e){return new Target(null,null,spec,"系统混音独占未启用，优先使用 UAC 硬件直驱");}
 }
 static void clear(AudioManager audio){if(audio!=null && systemMixerSupported())try{Api34.clear(audio);}catch(RuntimeException ignored){}}

 public static boolean hasExternalOutput(AudioManager audio){
  if(audio==null)return false;
  for(AudioDeviceInfo d:audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)){
   int t=d.getType();
   if(isUsb(t) || isBluetooth(t) || t==AudioDeviceInfo.TYPE_WIRED_HEADSET || t==AudioDeviceInfo.TYPE_WIRED_HEADPHONES)return true;
  }
  return false;
 }
 public static String compactSummary(Context context,AudioManager audio,UsbDacDriver.Session uacSession,SourceSpec currentSpec,String engineDetail,String telemetry){
  return compactSummary(context,audio,uacSession,currentSpec,engineDetail,telemetry,null);
 }
 public static String compactSummary(Context context,AudioManager audio,UsbDacDriver.Session uacSession,SourceSpec currentSpec,String engineDetail,String telemetry,SmartAutoTuner.Decision smart){
  boolean autoOn=smartAutoTune(context) && smart!=null;
  HiFiDsp.Config base=HiFiDsp.load(context);
  HiFiDsp.Config dsp=autoOn?HiFiDsp.buildMasterMode(HiFiDsp.activeProfile(context),smart.mode,base):base;
  int mm=autoOn?smart.mode:HiFiDsp.activeMasterMode(context);
  boolean uacOn=(uacSession!=null && uacSession.healthy());
  boolean spkSafe=!uacOn && audio!=null && !hasExternalOutput(audio);
  boolean sleepOn=SleepMode.isActive(context);
  boolean studyOn=!sleepOn && StudyMode.isActive(context);
  String modeCore=(mm>=0 && mm<HiFiDsp.MASTER_MODE_NAMES.length)?HiFiDsp.MASTER_MODE_NAMES[mm]:(dsp.isBitPerfectBypass()?"纯原声直通":"自定义专业调音");
  if((sleepOn || studyOn) && "纯原声直通".equals(modeCore))modeCore="原声基底";
  String spkLabel=sleepOn?"手机外放（睡眠保护生效）":(studyOn?"手机外放（学习专注生效）":"手机外放保护（插耳机秒恢复）");
  String modeName=spkSafe?spkLabel:(HiFiDsp.isAbBypass()?"原声对比中（Bit-Perfect）":(autoOn?((smart.userLocked?"已锁·":"智选·")+modeCore):modeCore));
  boolean fallback=engineDetail!=null && engineDetail.contains("回退兼容");
  boolean aaOn=engineDetail!=null && engineDetail.contains("AAudio");
  BluetoothInspector.CodecInfo btInfo=(!uacOn && hasBluetoothOutput(audio))?BluetoothInspector.current():BluetoothInspector.CodecInfo.UNKNOWN;
  String btTag=btInfo.known()?("蓝牙 · "+btInfo.shortBadge()):("蓝牙 · "+bluetoothName(audio));
  String uacTag=uacOn?(uacSession.isRawDsd?("USB Raw DSD"+(uacSession.dsdRateHz/44100)):(uacSession.dsdRateHz>0?("USB DoP DSD"+(uacSession.dsdRateHz/44100)):("USB 硬件独占 "+rateName(uacSession.sampleRate)+"/"+uacSession.profile.bitResolution+"bit"))):"";
  String out=fallback?"兼容引擎（当前曲目暂不走 DSP）":(uacOn?uacTag:(hasBluetoothOutput(audio)?btTag:(aaOn?"AAudio 硬件低抖动直通":(hasUsbOutput(audio)?"USB 音频设备":(spkSafe?"手机外放":"Hi-Res 浮点直出")))));
  String src=currentSpec==null||currentSpec==SourceSpec.UNKNOWN?"等待播放":currentSpec.badge();
  StringBuilder sb=new StringBuilder();
  sb.append(out).append("  ·  ").append(src).append("\n当前听感：").append(modeName);
  if(!spkSafe && !HiFiDsp.isAbBypass()){
   int hqm=hqMode(context);
   if(hqm>HqUpsamplerEngine.MODE_OFF)sb.append(" · ").append(HqUpsamplerEngine.MODE_SHORT[hqm]);
   int effFdn=HallFdnEngine.resolveEffectiveMode(hallFdnMode(context),dsp.convolver);
   if(effFdn>HallFdnEngine.MODE_OFF)sb.append(" · ").append(HallFdnEngine.modeLabel(effFdn));
   int hm=hrtfMode(context);
   if(hm>HrtfEngine.MODE_OFF){
    sb.append(" · ").append(HrtfEngine.MODE_SHORT[hm]);
    if(headTrackingMode(context)>HeadTracker.MODE_OFF)sb.append(" · 60Hz头追");
   }
   if(StemMixerEngine.isActive(stemVocalDbX10(context),stemHarmonicDbX10(context),stemPercussiveDbX10(context),stemBackingWidth(context))){
    sb.append(" · ").append(StemMixerEngine.PRESET_SHORT[stemPreset(context)]);
   }
   int paeM=paeMode(context);
   if(paeM>StemMixerEngine.PAE_OFF)sb.append(" · PAE").append(StemMixerEngine.PAE_SHORT[paeM]);
   if(EarCalibration.load(context).isActive())sb.append(" · 个人耳道");
   if(phaseLinearMode(context) && dsp.convolver>0)sb.append(" · 4096线性相位");
   int dm=dynRestoreMode(context);
   if(dm>DynamicRestorer.MODE_OFF)sb.append(" · Burg反削波");
   if(earCareEnabled(context))sb.append(" · 护耳");
   if(sleepOn)sb.append(SleepMode.softProtect(context)?" · 睡眠柔音":" · 睡眠模式");
   else if(studyOn)sb.append(" · 学习专注");
  }
  if(telemetry!=null && !telemetry.isEmpty())sb.append("  ·  ").append(telemetry);
  return sb.toString();
 }

 public static String describe(Context context,AudioManager audio,UsbDacDriver.Session uacSession,SourceSpec currentSpec,String lastUsb,String engineDetail,String sleepDesc){
  return describe(context,audio,uacSession,currentSpec,lastUsb,engineDetail,sleepDesc,"","");
 }
 public static String describe(Context context,AudioManager audio,UsbDacDriver.Session uacSession,SourceSpec currentSpec,String lastUsb,String engineDetail,String sleepDesc,String keepAliveNote,String lastPauseReason){
  return describe(context,audio,uacSession,currentSpec,lastUsb,engineDetail,sleepDesc,keepAliveNote,lastPauseReason,"");
 }
 public static String describe(Context context,AudioManager audio,UsbDacDriver.Session uacSession,SourceSpec currentSpec,String lastUsb,String engineDetail,String sleepDesc,String keepAliveNote,String lastPauseReason,String telemetry){
  return describe(context,audio,uacSession,currentSpec,lastUsb,engineDetail,sleepDesc,keepAliveNote,lastPauseReason,telemetry,null);
 }
 public static String describe(Context context,AudioManager audio,UsbDacDriver.Session uacSession,SourceSpec currentSpec,String lastUsb,String engineDetail,String sleepDesc,String keepAliveNote,String lastPauseReason,String telemetry,SmartAutoTuner.Decision smart){
  boolean usb=enabled(context),hires=hiResEngine(context),keepFocus=ignoreFocusLoss(context);int vol=uacVolume(context);
  boolean autoOn=smartAutoTune(context) && smart!=null;
  HiFiDsp.Config baseDsp=HiFiDsp.load(context);
  HiFiDsp.Config dsp=autoOn?HiFiDsp.buildMasterMode(HiFiDsp.activeProfile(context),smart.mode,baseDsp):baseDsp;
  StringBuilder b=new StringBuilder();
  boolean bgOk=true;
  try{android.os.PowerManager pm=(android.os.PowerManager)context.getSystemService(Context.POWER_SERVICE);if(pm!=null)bgOk=pm.isIgnoringBatteryOptimizations(context.getPackageName());}catch(RuntimeException ignored){}
  boolean btNow=(uacSession==null || !uacSession.healthy()) && hasBluetoothOutput(audio);
  String btLabel=btNow?bluetoothName(audio):"";
  b.append("【当前音源】").append(currentSpec==null?SourceSpec.UNKNOWN.detail():currentSpec.detail()).append("\n");
  b.append("【智能调音】").append(autoOn?((smart.userLocked?"已锁定「":"已自动匹配「")+HiFiDsp.MASTER_MODE_NAMES[smart.mode]+"」（"+smart.reason+"）"):(smartAutoTune(context)?"已开启（等待播放时自动识别）":"未开启（当前使用手动选定听感）")).append("\n");
  b.append("【B站无损】").append(BiliClient.hasUserSessdata(context)?"已填 SESSDATA（优先直拉 24bit/96kHz Hi-Res FLAC）":"游客模式（多为 128–204k AAC；下方填 SESSDATA 可解锁真无损）").append("\n");
  if(telemetry!=null && !telemetry.isEmpty())b.append("【实时监测】").append(telemetry).append("\n");
  int fdnU=hallFdnMode(context),effFdn=HallFdnEngine.resolveEffectiveMode(fdnU,dsp.convolver);
  int hm=hrtfMode(context),dm=dynRestoreMode(context),hqm=hqMode(context),htm=hm>HrtfEngine.MODE_OFF?headTrackingMode(context):HeadTracker.MODE_OFF,sp=stemPreset(context),paeM=paeMode(context);
  EarCalibration earCal=EarCalibration.load(context);
  b.append("【核心引擎】")
   .append("HQ ").append(HqUpsamplerEngine.MODE_SHORT[hqm])
   .append(" · RawDSD ").append(usbRawDsdEnabled(context)?"优先":"关")
   .append(" · AAudio ").append(aaudioExclusive(context)?"MMAP独占":"关")
   .append(" · 4096相位 ").append(phaseLinearMode(context)?"开":"关")
   .append(" · 分轨 ").append(StemMixerEngine.PRESET_SHORT[sp])
   .append(" · PAE ").append(StemMixerEngine.PAE_SHORT[paeM])
   .append(" · 头追 ").append(HeadTracker.MODE_SHORT[htm]);
  if(hm>HrtfEngine.MODE_OFF && HeadTracker.isActive())b.append(String.format(Locale.US,"(%.0f°)",HeadTracker.currentYawDeg()));
  b.append("\n");
  b.append("【顶刊八核】力度 ").append(v240StrengthLabel(v240Strength(context)))
   .append(" · 掀窗帘 ").append(veilMode(context)?"开":"关")
   .append(" · 去毛刺 ").append(sootheMode(context)?"开":"关")
   .append(" · 开天窗 ").append(bweMode(context)?"开":"关")
   .append(" · 解放 ").append(dm>0?DynamicRestorer.MODE_SHORT[dm]:"关")
   .append(" · 3D舞台 ").append(stage3dPro(context)?"开":"关")
   .append(" · 去混响 ").append(dereverbMode(context)?"开":"关")
   .append(" · 真下潜 ").append(subOctaveMode(context)?"开":"关")
   .append(" · 磁带味 ").append(tapeMode(context)?"开":"关")
   .append("\n");
  b.append("【参考架构】")
   .append("Vicanek去压缩 · 动态解掩蔽 ").append(dynamicUnmask(context)?"开":"关")
   .append(" · 厅堂FDN ").append(effFdn>0?HallFdnEngine.modeLabel(effFdn):(fdnU==HallFdnEngine.MODE_AUTO?"自动待命":"关"))
   .append(" · HRTF+DVN ").append(hm>0?(HrtfEngine.MODE_SHORT[hm]+(hm==HrtfEngine.MODE_CUSTOM_SOFA && SofaHrtf.hasCustom(context)?("["+SofaHrtf.savedName(context)+"]"):("(头围"+hrtfHeadScale(context)+"%/耳廓"+hrtfPinnaDepth(context)+"%)"))):"关")
   .append(" · Burg反削波 ").append(DynamicRestorer.MODE_SHORT[dm])
   .append(" · 耳道HpTF ").append(earCal.isActive()?earCal.summary():"关")
   .append(" · 原生硬解 ").append(nativeLosslessDecode(context)?"开":"关")
   .append(" · DoP ").append(dsdDopEnabled(context)?"开":"关").append("\n");
  b.append("【护耳 2.0】").append(earCareEnabled(context)?("已开启（高清动态去毛刺 + 1.2ms 尖峰防卫 + 1.2s 防炸耳软起声 + 久听渐进减压 · 全通道上限 "+earCareCapLabel(earCareMaxUacVol(context))+" · WHO "+(earCareSensitive(context)?"敏感 75dBA":"成人 80dBA")+(earCareRestMinutes(context)>0?" · 连听 "+earCareRestMinutes(context)+" 分钟提醒":"")+"）"):"未开启").append("\n");
  b.append("【解码引擎】").append(uacSession!=null && uacSession.healthy()?"UAC 原生硬件等时直驱 + 64bit 双精度管线":(hires?"Hi-Res 32bit 浮点直出 + 64bit 管线":"系统 MediaPlayer 兼容引擎"));
  if(engineDetail!=null && !engineDetail.isEmpty())b.append("（").append(engineDetail).append("）");
  b.append("\n");
  int osMode=oversampleMode(context),fltMode=filterMode(context);
  b.append("【升频滤波】").append(hqm>0?HqUpsamplerEngine.MODE_NAMES[hqm]:(osMode==OVERSAMPLE_OFF?"关闭（原生采样率 Bit-Perfect）":((osMode==OVERSAMPLE_4X?"4x":"2x")+" 整数倍升频 · "+FILTER_NAMES[fltMode]))).append("\n");
  b.append("【声学引擎】").append(btNow && btEnhance(context) && dsp.eqPreset==0 && dsp.convolver==0?("蓝牙智能增强已激活（"+btLabel+"）"+(dsp.shortTag().isEmpty()?"":" + "+dsp.shortTag())):(HiFiDsp.PROFILE_NAMES[HiFiDsp.activeProfile(context)]+" · "+(autoOn?((smart.userLocked?"已锁·":"智选·")+HiFiDsp.MASTER_MODE_NAMES[smart.mode]+" · "):"")+(dsp.isBitPerfectBypass()?"纯 Bit-Perfect 源码直通":dsp.shortTag()))).append("\n");
  if(btNow){
   BluetoothInspector.CodecInfo ci=BluetoothInspector.current();
   b.append("【蓝牙链路】").append(ci.known()?ci.detailLine():("已连接 "+btLabel)).append(" · 750ms 抗抖动浮点缓冲 + 防编码破音保护\n");
  }
  b.append("【后台保活】").append(bgOk?"电池无限制已放行":"受系统省电限制（请点上方按钮放行）").append(" · ").append(keepFocus?"防抢焦点已开启":"跟随系统焦点");
  if(keepAliveNote!=null && !keepAliveNote.isEmpty())b.append(" · ").append(keepAliveNote);
  b.append("\n");
  if(lastPauseReason!=null && !lastPauseReason.isEmpty())b.append("【最近暂停】").append(lastPauseReason).append("\n");
  if(SleepMode.isActive(context)){
   b.append("【睡眠模式】已开启");
   if(SleepMode.softProtect(context))b.append(" · 柔音防惊醒(-3dBTP/柔鼓点)");
   int sat=SleepMode.ambientType(context);
   if(sat>SleepAmbientEngine.OFF)b.append(" · ").append(SleepAmbientEngine.SHORT_NAMES[sat]);
   int scap=SleepMode.volCapPct(context);
   if(scap>0)b.append(" · 音量锁≤").append(scap).append("%");
   b.append("\n");
  }else if(StudyMode.isActive(context)){
   b.append("【学习专注】").append(StudyMode.compactSummary(context)).append("\n");
  }
  if(sleepDesc!=null && !sleepDesc.isEmpty())b.append("【助眠定时】").append(sleepDesc).append("\n");
  boolean hwVolPref=uacHwVolume(context);
  String hwTag=(uacSession!=null && uacSession.healthy())?(uacSession.hardwareVolumeActive()?" · DAC 硬件直控":" · 32bit 浮点控音"):(hwVolPref?" · 优先硬件直控":" · 浮点控音");
  b.append("【USB 独占】").append(usb?"已开启（UAC 1.0/2.0 硬件直驱）":"未开启").append(" · 音量 ").append(uacVolumeLabel(vol)).append(hwTag).append("\n");
  try{b.append(UsbDacDriver.inspectDevice(context,uacSession));}catch(RuntimeException ignored){}
  if(lastUsb!=null && !lastUsb.isEmpty())b.append("最近握手：").append(lastUsb).append("\n");
  b.append("提示：调音台所有开关均在播放中实时无感切换；如在 Vivo/OriginOS 上切后台仍会断音，请点上方「系统应用耗电设置」确认开启「允许后台高耗电」。");
  return b.toString();
 }

 static final class Api34 {
  static Target apply(AudioManager audio,SourceSpec spec,boolean hiRes){
   AudioDeviceInfo d=usbOutput(audio);if(d==null)return new Target(null,null,spec,"未检测到 USB 解码器，按普通输出播放");
   List<AudioMixerAttributes> all=audio.getSupportedMixerAttributes(d);ArrayList<AudioMixerAttributes> perfect=new ArrayList<>();
   for(AudioMixerAttributes m:all)if(m.getMixerBehavior()==AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT)perfect.add(m);
   if(perfect.isEmpty())return new Target(d,null,spec,"此设备或系统未提供 bit-perfect 独占，按普通输出播放");
   final int wantRate=spec.sampleRate,wantBits=spec.bitDepth;
   Integer[] order=new Integer[perfect.size()];for(int i=0;i<order.length;i++)order[i]=i;
   Arrays.sort(order,(a,b)->{
    AudioFormat fa=perfect.get(a).getFormat(),fb=perfect.get(b).getFormat();
    return Integer.compare(score(fb.getSampleRate(),fb.getEncoding(),fb.getChannelCount(),wantRate,wantBits,hiRes),score(fa.getSampleRate(),fa.getEncoding(),fa.getChannelCount(),wantRate,wantBits,hiRes));
   });
   for(int idx:order){
    AudioMixerAttributes m=perfect.get(idx);
    if(audio.setPreferredMixerAttributes(MEDIA,d,m)){
     AudioFormat f=m.getFormat();
     String fmt=formatName(f.getSampleRate(),f.getEncoding(),f.getChannelCount());
     String note=wantRate>0 && f.getSampleRate()!=wantRate?"（音源 "+rateName(wantRate)+"）":"";
     return new Target(d,f,spec,"USB 独占 "+fmt+note+" · "+d.getProductName());
    }
   }
   return new Target(d,null,spec,"系统拒绝了独占输出请求，按普通输出播放");
  }
  static void clear(AudioManager audio){for(AudioDeviceInfo d:audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS))if(isUsb(d.getType()))try{audio.clearPreferredMixerAttributes(MEDIA,d);}catch(RuntimeException ignored){}}
 }
}
