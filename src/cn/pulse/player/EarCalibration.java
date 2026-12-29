package cn.pulse.player;
import android.content.*;
import java.util.Locale;

/**
 * Independent Per-Ear Headphone Transfer Function (HpTF) Calibration Layer (v2.20).
 *
 * Based on Denk & Kollmeier (Acta Acustica 2021) and Bezzola et al. (AES 156th, 2024):
 * - Human left and right ear canals routinely differ in length by 1-3 mm, shifting the
 *   half-wave resonance peak by 500-1200 Hz between ears.
 * - Stored per headphone profile and executed in its own dedicated 64-bit Vicanek-matched
 *   L/R independent filter stage AFTER ParametricEq so users can freely stack AutoEQ /
 *   B&K 5128 targets with their personal ear-canal calibration without overwriting PEQ.
 */
public final class EarCalibration {
 public static final EarCalibration EMPTY=new EarCalibration(false,7600,0.0,7600,0.0,0,0.0,0.0);

 public final boolean enabled;
 public final int leftPeak1Hz,rightPeak1Hz,peak2Hz;
 public final double leftPeak1CutDb,rightPeak1CutDb,peak2CutDb,sub55GainDb,preampDb;
 public final String signature;

 public EarCalibration(boolean enabled,int leftPeak1Hz,double leftPeak1CutDb,
                       int rightPeak1Hz,double rightPeak1CutDb,
                       int peak2Hz,double peak2CutDb,double sub55GainDb){
  this.enabled=enabled;
  this.leftPeak1Hz=clampFreq(leftPeak1Hz);
  this.rightPeak1Hz=clampFreq(rightPeak1Hz);
  this.peak2Hz=clampFreq(peak2Hz);
  this.leftPeak1CutDb=Math.max(-6.5,Math.min(0.0,leftPeak1CutDb));
  this.rightPeak1CutDb=Math.max(-6.5,Math.min(0.0,rightPeak1CutDb));
  this.peak2CutDb=Math.max(-6.0,Math.min(0.0,peak2CutDb));
  this.sub55GainDb=Math.max(-3.0,Math.min(5.0,sub55GainDb));
  this.preampDb=this.sub55GainDb>0.25?-Math.min(6.0,this.sub55GainDb+0.3):0.0;
  this.signature=buildSignature();
 }

 private static int clampFreq(int hz){
  if(hz<=0)return 0;
  return Math.max(3500,Math.min(13000,hz));
 }

 public boolean hasLeftPeak1(){return enabled && leftPeak1Hz>=3500 && leftPeak1CutDb<=-0.25;}
 public boolean hasRightPeak1(){return enabled && rightPeak1Hz>=3500 && rightPeak1CutDb<=-0.25;}
 public boolean hasPeak2(){return enabled && peak2Hz>=3500 && peak2CutDb<=-0.25;}
 public boolean hasSub55(){return enabled && Math.abs(sub55GainDb)>=0.25;}
 public boolean isActive(){return hasLeftPeak1() || hasRightPeak1() || hasPeak2() || hasSub55();}
 public boolean isAsymmetric(){return Math.abs(leftPeak1Hz-rightPeak1Hz)>=50 || Math.abs(leftPeak1CutDb-rightPeak1CutDb)>=0.2;}

 public EarCalibration withEnabled(boolean on){
  return new EarCalibration(on,leftPeak1Hz,leftPeak1CutDb,rightPeak1Hz,rightPeak1CutDb,peak2Hz,peak2CutDb,sub55GainDb);
 }

 private String buildSignature(){
  if(!isActive())return "";
  return String.format(Locale.US,"E1:%d:%.1f|%d:%.1f|%d:%.1f|%.1f",
   leftPeak1Hz,leftPeak1CutDb,rightPeak1Hz,rightPeak1CutDb,peak2Hz,peak2CutDb,sub55GainDb);
 }

 public String summary(){
  if(!isActive())return "未启用（独立耳道 HpTF 层 · 可与 PEQ 叠加）";
  StringBuilder sb=new StringBuilder();
  if(isAsymmetric()){
   if(hasLeftPeak1())sb.append(String.format(Locale.US,"左 %.1fk(%.1fdB)",leftPeak1Hz/1000.0,leftPeak1CutDb));
   if(hasRightPeak1()){
    if(sb.length()>0)sb.append(" · ");
    sb.append(String.format(Locale.US,"右 %.1fk(%.1fdB)",rightPeak1Hz/1000.0,rightPeak1CutDb));
   }
  }else if(hasLeftPeak1()){
   sb.append(String.format(Locale.US,"双耳 %.1fk(%.1fdB)",leftPeak1Hz/1000.0,leftPeak1CutDb));
  }
  if(hasPeak2()){
   if(sb.length()>0)sb.append(" · ");
   sb.append(String.format(Locale.US,"次峰 %.1fk(%.1fdB)",peak2Hz/1000.0,peak2CutDb));
  }
  if(hasSub55()){
   if(sb.length()>0)sb.append(" · ");
   sb.append(String.format(Locale.US,"低密 %+.1fdB",sub55GainDb));
  }
  return sb.toString();
 }

 private static String prefPrefix(int profile){return profile<=0?"":("p"+profile+"_");}

 public static EarCalibration load(Context c){
  return loadProfile(c,HiFiDsp.activeProfile(c));
 }
 public static EarCalibration loadProfile(Context c,int profile){
  if(c==null)return EMPTY;
  int idx=Math.max(0,Math.min(HiFiDsp.PROFILE_NAMES.length-1,profile));
  SharedPreferences p=c.getSharedPreferences("playback",0);
  String pre=prefPrefix(idx);
  if(!p.contains(pre+"earCalOn"))return EMPTY;
  return new EarCalibration(
   p.getBoolean(pre+"earCalOn",false),
   p.getInt(pre+"earCalLHz",7600),
   p.getInt(pre+"earCalLCutX10",0)/10.0,
   p.getInt(pre+"earCalRHz",7600),
   p.getInt(pre+"earCalRCutX10",0)/10.0,
   p.getInt(pre+"earCalP2Hz",0),
   p.getInt(pre+"earCalP2CutX10",0)/10.0,
   p.getInt(pre+"earCalSubX10",0)/10.0
  );
 }
 public static void save(Context c,EarCalibration cal){
  saveProfile(c,HiFiDsp.activeProfile(c),cal);
 }
 public static void saveProfile(Context c,int profile,EarCalibration cal){
  if(c==null)return;
  int idx=Math.max(0,Math.min(HiFiDsp.PROFILE_NAMES.length-1,profile));
  String pre=prefPrefix(idx);
  EarCalibration v=cal==null?EMPTY:cal;
  c.getSharedPreferences("playback",0).edit()
   .putBoolean(pre+"earCalOn",v.enabled)
   .putInt(pre+"earCalLHz",v.leftPeak1Hz)
   .putInt(pre+"earCalLCutX10",(int)Math.round(v.leftPeak1CutDb*10.0))
   .putInt(pre+"earCalRHz",v.rightPeak1Hz)
   .putInt(pre+"earCalRCutX10",(int)Math.round(v.rightPeak1CutDb*10.0))
   .putInt(pre+"earCalP2Hz",v.peak2Hz)
   .putInt(pre+"earCalP2CutX10",(int)Math.round(v.peak2CutDb*10.0))
   .putInt(pre+"earCalSubX10",(int)Math.round(v.sub55GainDb*10.0))
   .apply();
 }
 public static void setEnabled(Context c,boolean on){
  if(c==null)return;
  int idx=HiFiDsp.activeProfile(c);
  EarCalibration cur=loadProfile(c,idx);
  if(cur!=EMPTY || on)saveProfile(c,idx,cur.withEnabled(on));
 }
 public static void clear(Context c){save(c,EMPTY);}
}
