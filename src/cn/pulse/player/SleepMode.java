package cn.pulse.player;

import android.content.Context;
import android.content.SharedPreferences;
import android.media.AudioManager;

/**
 * Evidence-based Earphone Sleep Mode state & crash-safe daylight restoration snapshot.
 *
 * Key guarantees:
 * 1. Finite sleep timer enforced (default 30 min, max 120 min; never overnight continuous pink noise,
 *    per Basner et al., SLEEP 2026 & Vickrey/Lerner, Front. Hum. Neurosci. 2023).
 * 2. Never overwrites user daytime HiFiDsp tuning presets (sleep softening runs as a runtime overlay).
 * 3. Persists pre-sleep volume & ear-care caps to disk so even if the OS kills the process overnight,
 *    the next app launch restores daytime volume automatically.
 */
public final class SleepMode {
 private static final String PREFS="sleep_mode";
 public static final int[] DURATION_OPTIONS={15,30,45,60,90};
 public static final int[] VOL_CAP_OPTIONS={20,30,35,45,0};
 public static final String[] VOL_CAP_LABELS={"20% 极轻","30% 轻柔","35% 推荐","45% 适中","不限"};

 public static final String AMBIENT_PREFIX="ambient:";
 public static final String URL_OCEAN="ambient:ocean";
 public static final String URL_RAIN="ambient:rain";
 public static final String URL_PINK="ambient:pink";
 public static final String URL_SSN="ambient:ssn";
 public static final String URL_ISOLATE="ambient:isolate";
 public static final String URL_STREAM="ambient:stream";

 private SleepMode(){}

 private static SharedPreferences prefs(Context c){return c.getSharedPreferences(PREFS,0);}

 public static boolean isActive(Context c){return c!=null && prefs(c).getBoolean("active",false);}
 public static void setActive(Context c,boolean on){if(c!=null)prefs(c).edit().putBoolean("active",on).apply();}

 public static int defaultMinutes(Context c){
  if(c==null)return 30;
  int v=prefs(c).getInt("defaultMinutes",30);
  return Math.max(5,Math.min(120,v));
 }
 public static void setDefaultMinutes(Context c,int mins){
  if(c!=null)prefs(c).edit().putInt("defaultMinutes",Math.max(5,Math.min(120,mins))).apply();
 }

 private static boolean isSleepAmbientType(int v){
  return v==SleepAmbientEngine.OFF || v==SleepAmbientEngine.OCEAN_01HZ || v==SleepAmbientEngine.RAIN
   || v==SleepAmbientEngine.PINK || v==SleepAmbientEngine.SLEEP_ISOLATE;
 }
 public static int ambientType(Context c){
  if(c==null)return SleepAmbientEngine.OCEAN_01HZ;
  int v=prefs(c).getInt("ambientType",SleepAmbientEngine.OCEAN_01HZ);
  return isSleepAmbientType(v)?v:SleepAmbientEngine.OCEAN_01HZ;
 }
 public static void setAmbientType(Context c,int type){
  if(c==null)return;
  int clamped=isSleepAmbientType(type)?type:SleepAmbientEngine.OFF;
  prefs(c).edit().putInt("ambientType",clamped).apply();
 }

 public static int ambientMixPct(Context c){
  if(c==null)return 22;
  return Math.max(5,Math.min(55,prefs(c).getInt("ambientMixPct",22)));
 }
 public static void setAmbientMixPct(Context c,int pct){
  if(c!=null)prefs(c).edit().putInt("ambientMixPct",Math.max(5,Math.min(55,pct))).apply();
 }

 public static boolean softProtect(Context c){return c==null || prefs(c).getBoolean("softProtect",true);}
 public static void setSoftProtect(Context c,boolean on){if(c!=null)prefs(c).edit().putBoolean("softProtect",on).apply();}

 public static int volCapPct(Context c){
  if(c==null)return 35;
  int v=prefs(c).getInt("volCapPct",35);
  return v<=0?0:Math.max(15,Math.min(60,v));
 }
 public static void setVolCapPct(Context c,int pct){
  if(c!=null)prefs(c).edit().putInt("volCapPct",pct<=0?0:Math.max(15,Math.min(60,pct))).apply();
 }

 public static boolean autoRestore(Context c){return c==null || prefs(c).getBoolean("autoRestore",true);}
 public static void setAutoRestore(Context c,boolean on){if(c!=null)prefs(c).edit().putBoolean("autoRestore",on).apply();}

 /** Returns the effective UAC hardware/software volume cap (1..100) accounting for both Sleep Mode & Ear Care. */
 public static int effectiveUacCap(Context c){
  int cap=100;
  if(c==null)return cap;
  if(UsbExclusive.earCareEnabled(c)){
   int ec=UsbExclusive.earCareMaxUacVol(c);
   if(ec>0 && ec<cap)cap=ec;
  }
  if(isActive(c)){
   int sc=volCapPct(c);
   if(sc>0 && sc<cap)cap=sc;
  }
  return cap;
 }

 /** Returns true when Sleep Mode's own volume lock is the active winning cap. */
 public static boolean isSleepCapWinning(Context c){
  if(c==null || !isActive(c))return false;
  int sc=volCapPct(c);
  return sc>0 && sc<=effectiveUacCap(c);
 }

 /** Accurate UI tag for the active UAC volume cap (" · 睡眠音量锁" vs " · 护耳上限" vs ""). */
 public static String uacCapTag(Context c){
  if(c==null || effectiveUacCap(c)>=100)return "";
  return isSleepCapWinning(c)?" · 睡眠音量锁":" · 护耳上限";
 }

 /** Pure helper to compute safe system STREAM_MUSIC step cap for a given percentage cap. */
 public static int computeSysVolCapStep(int maxSteps,int capPct){
  if(maxSteps<=0 || capPct<=0 || capPct>=100)return maxSteps;
  return Math.max(1,Math.min(maxSteps,(int)Math.round(maxSteps*(capPct/100.0))));
 }

 /** Saves pre-sleep volume snapshot once per sleep session (idempotent if already saved). */
 public static void saveSnapshotIfNeeded(Context c,AudioManager am){
  if(c==null)return;
  SharedPreferences p=prefs(c);
  if(p.getBoolean("snapSaved",false))return;
  int uacVol=UsbExclusive.uacVolume(c);
  int sysVol=-1;
  boolean ext=false;
  if(am!=null){
   try{
    sysVol=am.getStreamVolume(AudioManager.STREAM_MUSIC);
    ext=UsbExclusive.hasExternalOutput(am);
   }catch(Exception ignored){}
  }
  p.edit()
   .putBoolean("snapSaved",true)
   .putInt("snapUacVol",uacVol)
   .putInt("snapSysVol",sysVol)
   .putBoolean("snapSysExt",ext)
   .putBoolean("snapSysClamped",false)
   .apply();
 }

 public static boolean hasPendingSnapshot(Context c){return c!=null && prefs(c).getBoolean("snapSaved",false);}

 /**
  * Clears persisted sleep snapshot and restores pre-sleep volumes if allowed.
  * Guards against blasting the built-in speaker if headphones/BT disconnected overnight,
  * and respects any active Ear Care cap when returning the restored UAC volume (or -1 if unchanged).
  */
 public static int restoreSnapshotIfPending(Context c,AudioManager am,boolean allowRestore){
  if(c==null)return -1;
  SharedPreferences p=prefs(c);
  boolean saved=p.getBoolean("snapSaved",false);
  int snapUac=p.getInt("snapUacVol",-1);
  int snapSys=p.getInt("snapSysVol",-1);
  boolean snapExt=p.getBoolean("snapSysExt",false);
  boolean snapSysClamped=p.getBoolean("snapSysClamped",false);
  int capAtExit=volCapPct(c);
  p.edit()
   .putBoolean("snapSaved",false)
   .putBoolean("snapSysClamped",false)
   .putBoolean("active",false)
   .apply();
  if(!saved)return -1;
  boolean shouldRestore=allowRestore && autoRestore(c);
  int restoredUac=-1;
  if(shouldRestore){
   if(snapUac>=0 && snapUac<=100){
    int safeUac=Math.min(snapUac,effectiveUacCap(c));
    UsbExclusive.setUacVolume(c,safeUac);
    restoredUac=safeUac;
   }
   if(am!=null && snapSys>=0 && snapSysClamped){
    try{
     boolean nowExt=UsbExclusive.hasExternalOutput(am);
     if(nowExt==snapExt){
      int max=am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
      int cur=am.getStreamVolume(AudioManager.STREAM_MUSIC);
      int capStep=computeSysVolCapStep(max,capAtExit);
      if(cur<=capStep){
       am.setStreamVolume(AudioManager.STREAM_MUSIC,Math.max(0,Math.min(max,snapSys)),0);
      }
     }
    }catch(Exception ignored){}
   }
  }
  return restoredUac;
 }

 /** Returns the effective system STREAM_MUSIC volume cap (1..100) combining Sleep Mode & Ear Care 2.0 (on external headphones). */
 public static int effectiveSystemCap(Context c,boolean externalHeadphone){
  int cap=100;
  if(c==null)return cap;
  if(isActive(c)){
   int sc=volCapPct(c);
   if(sc>0 && sc<cap)cap=sc;
  }
  if(externalHeadphone && UsbExclusive.earCareEnabled(c)){
   int ec=UsbExclusive.earCareMaxUacVol(c);
   if(ec>0 && ec<cap)cap=ec;
  }
  return cap;
 }

 public static boolean isSystemCapActive(Context c,AudioManager am){
  if(c==null || am==null)return false;
  boolean ext=false;
  try{ext=UsbExclusive.hasExternalOutput(am);}catch(Exception ignored){}
  return effectiveSystemCap(c,ext)<100;
 }

 public static String activeSystemCapLabel(Context c,AudioManager am){
  if(c==null || am==null)return "";
  boolean ext=false;
  try{ext=UsbExclusive.hasExternalOutput(am);}catch(Exception ignored){}
  int eff=effectiveSystemCap(c,ext);
  if(eff>=100)return "";
  if(isActive(c)){
   int sc=volCapPct(c);
   if(sc>0 && sc<=eff)return "睡眠音量锁 ≤"+eff+"%";
  }
  return "护耳全通道上限 ≤"+eff+"%";
 }

 /** Applies active Sleep Mode or Ear-Care 2.0 (BT/wired headphone) volume cap immediately to system media stream. */
 public static void clampSystemVolumeIfNeeded(Context c,AudioManager am){
  if(c==null || am==null)return;
  boolean ext=false;
  try{ext=UsbExclusive.hasExternalOutput(am);}catch(Exception ignored){}
  int capPct=effectiveSystemCap(c,ext);
  if(capPct<=0 || capPct>=100)return;
  try{
   int max=am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
   int cur=am.getStreamVolume(AudioManager.STREAM_MUSIC);
   int lim=computeSysVolCapStep(max,capPct);
   if(cur>lim){
    am.setStreamVolume(AudioManager.STREAM_MUSIC,lim,0);
    if(isActive(c))prefs(c).edit().putBoolean("snapSysClamped",true).apply();
   }
  }catch(Exception ignored){}
 }

 /** Returns true if raising system volume would exceed the active Sleep Mode or Ear-Care 2.0 volume cap. */
 public static boolean wouldExceedSystemCap(Context c,AudioManager am){
  if(c==null || am==null)return false;
  boolean ext=false;
  try{ext=UsbExclusive.hasExternalOutput(am);}catch(Exception ignored){}
  int capPct=effectiveSystemCap(c,ext);
  if(capPct<=0 || capPct>=100)return false;
  try{
   int max=am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
   int cur=am.getStreamVolume(AudioManager.STREAM_MUSIC);
   return cur>=computeSysVolCapStep(max,capPct);
  }catch(Exception ignored){return false;}
 }

 public static boolean isAmbientSource(String url){
  return url!=null && url.startsWith(AMBIENT_PREFIX);
 }

 public static int ambientTypeFromUrl(String url){
  if(URL_OCEAN.equals(url))return SleepAmbientEngine.OCEAN_01HZ;
  if(URL_RAIN.equals(url))return SleepAmbientEngine.RAIN;
  if(URL_PINK.equals(url))return SleepAmbientEngine.PINK;
  if(URL_SSN.equals(url))return SleepAmbientEngine.SPEECH_MASK;
  if(URL_ISOLATE.equals(url))return SleepAmbientEngine.SLEEP_ISOLATE;
  if(URL_STREAM.equals(url))return SleepAmbientEngine.STREAM_MASK;
  return SleepAmbientEngine.OFF;
 }

 public static String urlForAmbientType(int type){
  if(type==SleepAmbientEngine.OCEAN_01HZ)return URL_OCEAN;
  if(type==SleepAmbientEngine.RAIN)return URL_RAIN;
  if(type==SleepAmbientEngine.PINK)return URL_PINK;
  if(type==SleepAmbientEngine.SPEECH_MASK)return URL_SSN;
  if(type==SleepAmbientEngine.SLEEP_ISOLATE)return URL_ISOLATE;
  if(type==SleepAmbientEngine.STREAM_MASK)return URL_STREAM;
  return URL_OCEAN;
 }

 public static PlayerService.Track ambientTrackForType(int type){
  switch(type){
   case SleepAmbientEngine.RAIN: return new PlayerService.Track("自然轻雨声（纯声景）","离线实时合成",URL_RAIN,0);
   case SleepAmbientEngine.PINK: return new PlayerService.Track("极柔粉红噪（睡前过渡）","离线实时合成",URL_PINK,0);
   case SleepAmbientEngine.SPEECH_MASK: return new PlayerService.Track("语声隔音盾（LP-SSN · 防人声）","离线实时合成",URL_SSN,0);
   case SleepAmbientEngine.SLEEP_ISOLATE: return new PlayerService.Track("低频隔噪盾（暖棕噪 <850Hz）","专盾车流/空调/鼾声 · 不伤 REM",URL_ISOLATE,0);
   case SleepAmbientEngine.STREAM_MASK: return new PlayerService.Track("溪流隔音盾（自然水声 · 护脑）","260Hz-4.5kHz 稳态掩蔽人声",URL_STREAM,0);
   default: return new PlayerService.Track("0.1Hz 呼吸海浪（助眠声景）","4秒轻涨 · 6秒缓退",URL_OCEAN,0);
  }
 }
}
