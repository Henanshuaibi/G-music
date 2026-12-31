package cn.pulse.player;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * Neuroscience-backed Study Focus Mode (purely acoustic, zero bloated Pomodoro UI).
 * Runs as a non-destructive runtime overlay in UsbExclusive.loadAdvParams() so exiting
 * restores daytime tuning 100% cleanly without mutating user presets.
 *
 * Evidence basis:
 * 1. Steady anti-distraction (NYAS 2025 & PMC12627320): smooth dynamic leveling + ear-care fatigue guard;
 * 2. Vocal recede (Souza & Barbosa 2023; Bidelman 2025): lets users study to familiar favorite playlists
 *    while receding distracting lyrics via the existing 0-MB 4-stem HPSS physics engine;
 * 3. Optional 16 Hz Beta rapid amplitude modulation (Woods & Loui, Commun. Biol. 2024): OFF by default,
 *    gentle 14% / 24% smooth sine envelope for mind-wandering days;
 * 4. Optional Low-Pitch Speech-Shaped Masking (Osaka Univ. Frontiers): masks nearby dormitory/library
 *    speech intelligibility at low comfortable volume.
 */
public final class StudyMode {
 private static final String PREFS="study_mode";

 public static final int VOCAL_ORIG=0;
 public static final int VOCAL_SOFT=1;
 public static final int VOCAL_INSTRUMENTAL=2;
 public static final String[] VOCAL_NAMES={"纯音乐直通","柔化人声","仅留伴奏"};

 public static final int BETA_OFF=0;
 public static final int BETA_LIGHT=1;    // ~14% smooth 16 Hz Beta AM (Woods & Loui, Commun. Biol. 2024)
 public static final int BETA_STANDARD=2; // ~24% smooth 16 Hz Beta AM
 public static final int GAMMA_40HZ=3;    // ~18% band-selective 180Hz-4.2kHz 40 Hz Gamma Music AM (Yokota et al., Front. Hum. Neurosci. 2024)
 public static final String[] BETA_NAMES={"关闭","16Hz 轻度","16Hz 标准","40Hz Gamma"};

 public static final int[] AMBIENT_OPTIONS={
  SleepAmbientEngine.OFF,
  SleepAmbientEngine.SPEECH_MASK,
  SleepAmbientEngine.STREAM_MASK,
  SleepAmbientEngine.SLEEP_ISOLATE,
  SleepAmbientEngine.RAIN
 };
 public static final String[] AMBIENT_LABELS={"关闭","语声隔音盾","溪流隔音盾","低频隔噪盾","自然轻雨声"};

 private StudyMode(){}

 private static SharedPreferences prefs(Context c){return c.getSharedPreferences(PREFS,0);}

 public static boolean isActive(Context c){return c!=null && prefs(c).getBoolean("active",false);}
 public static void setActive(Context c,boolean on){if(c!=null)prefs(c).edit().putBoolean("active",on).apply();}

 public static boolean steadyEnabled(Context c){return c==null || prefs(c).getBoolean("steady",true);}
 public static void setSteadyEnabled(Context c,boolean on){if(c!=null)prefs(c).edit().putBoolean("steady",on).apply();}

 public static int vocalMode(Context c){
  if(c==null)return VOCAL_SOFT;
  int v=prefs(c).getInt("vocalMode",VOCAL_SOFT);
  return (v>=VOCAL_ORIG && v<=VOCAL_INSTRUMENTAL)?v:VOCAL_SOFT;
 }
 public static void setVocalMode(Context c,int mode){
  if(c!=null)prefs(c).edit().putInt("vocalMode",Math.max(VOCAL_ORIG,Math.min(VOCAL_INSTRUMENTAL,mode))).apply();
 }

 public static int betaModMode(Context c){
  if(c==null)return BETA_OFF;
  int v=prefs(c).getInt("betaModMode",BETA_OFF);
  return (v>=BETA_OFF && v<=GAMMA_40HZ)?v:BETA_OFF;
 }
 public static void setBetaModMode(Context c,int mode){
  if(c!=null)prefs(c).edit().putInt("betaModMode",Math.max(BETA_OFF,Math.min(GAMMA_40HZ,mode))).apply();
 }

 private static boolean isStudyAmbientType(int v){
  return v==SleepAmbientEngine.SPEECH_MASK || v==SleepAmbientEngine.STREAM_MASK
   || v==SleepAmbientEngine.SLEEP_ISOLATE || v==SleepAmbientEngine.RAIN;
 }
 public static int ambientType(Context c){
  if(c==null)return SleepAmbientEngine.OFF;
  int v=prefs(c).getInt("ambientType",SleepAmbientEngine.OFF);
  return isStudyAmbientType(v)?v:SleepAmbientEngine.OFF;
 }
 public static void setAmbientType(Context c,int type){
  if(c==null)return;
  int ok=isStudyAmbientType(type)?type:SleepAmbientEngine.OFF;
  prefs(c).edit().putInt("ambientType",ok).apply();
 }

 public static int ambientMixPct(Context c){
  if(c==null)return 20;
  return Math.max(5,Math.min(55,prefs(c).getInt("ambientMixPct",20)));
 }
 public static void setAmbientMixPct(Context c,int pct){
  if(c!=null)prefs(c).edit().putInt("ambientMixPct",Math.max(5,Math.min(55,pct))).apply();
 }

 /** Returns target modulation depth [0.0 .. 0.24] for 16 Hz Beta or 40 Hz Gamma Music AM. */
 public static double betaDepth(int mode){
  if(mode==BETA_LIGHT)return 0.14;
  if(mode==BETA_STANDARD)return 0.24;
  if(mode==GAMMA_40HZ)return 0.18;
  return 0.0;
 }

 /** Returns modulation rate in Hz (16.0 Hz Beta or 40.0 Hz Gamma) for the selected neural entrainment mode. */
 public static double modulationRateHz(int mode){
  if(mode==GAMMA_40HZ)return 40.0;
  if(mode==BETA_LIGHT || mode==BETA_STANDARD)return 16.0;
  return 0.0;
 }

 public static String compactSummary(Context c){
  if(!isActive(c))return "";
  StringBuilder sb=new StringBuilder("学习模式");
  int vm=vocalMode(c);
  if(vm==VOCAL_SOFT)sb.append(" · 人声退隐");
  else if(vm==VOCAL_INSTRUMENTAL)sb.append(" · 纯伴奏");
  int bm=betaModMode(c);
  if(bm==BETA_LIGHT)sb.append(" · 16Hz轻度");
  else if(bm==BETA_STANDARD)sb.append(" · 16Hz标准");
  else if(bm==GAMMA_40HZ)sb.append(" · 40Hz Gamma");
  int am=ambientType(c);
  if(am>SleepAmbientEngine.OFF && am<SleepAmbientEngine.SHORT_NAMES.length)sb.append(" · ").append(SleepAmbientEngine.SHORT_NAMES[am]);
  return sb.toString();
 }
}
