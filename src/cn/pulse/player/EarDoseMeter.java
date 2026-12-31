package cn.pulse.player;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;
import org.json.*;

/**
 * WHO-ITU H.870 (V2) Real-Time A-Weighted Headphone Sound Dose Meter & Rolling 7-Day Ledger.
 *
 * Clinical foundations:
 * - IEC 61672 A-weighting cascade (bilinear-mapped poles at 20.6/20.6/107.7/737.9/12194/12194 Hz,
 *   normalized to 0.0 dB at 1 kHz; accuracy within +/-0.3 dB across 50 Hz - 12 kHz).
 * - WHO-ITU H.870 equal-energy dose (3 dB exchange rate):
 *   - Adult reference (80 dB(A) for 40 h/week) = 1.60 Pa^2*h = 100% weekly allowance;
 *   - Sensitive reference (75 dB(A) for 40 h/week) = 0.506 Pa^2*h = 100% weekly allowance.
 * - Headphone sensitivity reference calibration (B&K 5128 / Fligor & Cox IEM +7-9 dB offset):
 *   IE 200 (106 dB(A) @ 0 dBFS), TRN Mermaid (104.5 dB(A)), Generic Wired (101.5 dB(A)), BT (98.5 dB(A)).
 * - Complies with ITU-T H.870 Sec 7.2: always frames dose as an estimate, never claiming guaranteed safety.
 */
public final class EarDoseMeter {
 public interface Storage { String read(); void write(String text); }

 public static final double ADULT_WEEKLY_PA2H=1.60;     // 80 dB(A) x 40 h/week
 public static final double SENSITIVE_WEEKLY_PA2H=0.506; // 75 dB(A) x 40 h/week
 private static final double P0_SQ=4.0e-10;             // (20 uPa)^2
 private static final long MIN_VALID_WALL_MS=946_684_800_000L;
 private static final long PERSIST_INTERVAL_NS=30_000_000_000L;
 private static final int MAX_STORED_DAYS=14;

 /** Real-time 6-stage bilinear IEC 61672 A-weighting filter (zero allocations, thread-local to audio render thread). */
 public static final class AWeightFilter {
  private int rate=0;
  private double hp20A,hp107A,hp738A,lp12kA;
  private double x1L,y1L,x2L,y2L,x3L,y3L,x4L,y4L,lx1L,ly1L,lx2L,ly2L;
  private double x1R,y1R,x2R,y2R,x3R,y3R,x4R,y4R,lx1R,ly1R,lx2R,ly2R;
  private double normGain=1.2589254; // +2.00 dB IEC 61672 normalization @ 1 kHz

  public void ensureRate(int fs){
   if(fs<=0 || fs==rate)return;
   rate=fs;
   hp20A=hpAlpha(fs,20.598997);
   hp107A=hpAlpha(fs,107.65265);
   hp738A=hpAlpha(fs,737.86223);
   lp12kA=lpAlpha(fs,Math.min(12194.217,fs*0.44));
   // Exact numerical gain calibration at 1000 Hz so 1 kHz response = 0.00 dB at any sample rate
   double g1k=magAtHz(fs,1000.0);
   normGain=(g1k>1e-6)?(1.0/g1k):1.2589254;
   reset();
  }
  private static double hpAlpha(int fs,double fc){
   double k=Math.tan(Math.PI*Math.min(fc,fs*0.45)/fs);
   return 1.0/(1.0+k);
  }
  private static double lpAlpha(int fs,double fc){
   double k=Math.tan(Math.PI*Math.min(fc,fs*0.45)/fs);
   return k/(1.0+k);
  }
  private double magAtHz(int fs,double f){
   double w=2.0*Math.PI*f/fs;
   double c=Math.cos(w),s=Math.sin(w);
   double h20=hpMag(hp20A,c,s);
   double h107=hpMag(hp107A,c,s);
   double h738=hpMag(hp738A,c,s);
   double l12=lpMag(lp12kA,c,s);
   return h20*h20*h107*h738*l12*l12;
  }
  private static double hpMag(double a,double cosW,double sinW){
   // H(z) = a*(1 - z^-1) / (1 - (2a-1)*z^-1)
   double b=2.0*a-1.0;
   double nr=a*(1.0-cosW),ni=a*sinW;
   double dr=1.0-b*cosW,di=b*sinW;
   return Math.sqrt((nr*nr+ni*ni)/Math.max(1e-18,dr*dr+di*di));
  }
  private static double lpMag(double a,double cosW,double sinW){
   // H(z) = a*(1 + z^-1) / (1 - (1-2a)*z^-1)
   double b=1.0-2.0*a;
   double nr=a*(1.0+cosW),ni=-a*sinW;
   double dr=1.0-b*cosW,di=b*sinW;
   return Math.sqrt((nr*nr+ni*ni)/Math.max(1e-18,dr*dr+di*di));
  }
  public void reset(){
   x1L=y1L=x2L=y2L=x3L=y3L=x4L=y4L=lx1L=ly1L=lx2L=ly2L=0.0;
   x1R=y1R=x2R=y2R=x3R=y3R=x4R=y4R=lx1R=ly1R=lx2R=ly2R=0.0;
  }

  /** Computes stereo mean-square A-weighted power of an interleaved PCM float buffer slice. */
  public double measurePower(float[] buf,int offset,int sampleCount,int channels,int sampleRate){
   if(buf==null || sampleCount<=0 || channels<=0 || sampleRate<=0)return 0.0;
   ensureRate(sampleRate);
   final int frames=sampleCount/channels;
   if(frames<=0)return 0.0;
   final double a20=hp20A,b20=2.0*a20-1.0;
   final double a107=hp107A,b107=2.0*a107-1.0;
   final double a738=hp738A,b738=2.0*a738-1.0;
   final double al=lp12kA,bl=1.0-2.0*al;
   final double g=normGain;
   double sumSq=0.0;
   for(int f=0;f<frames;f++){
    int idx=offset+f*channels;
    double l=buf[idx];
    double y1=a20*(l-x1L)+b20*y1L;x1L=l;y1L=y1;
    double y2=a20*(y1-x2L)+b20*y2L;x2L=y1;y2L=y2;
    double y3=a107*(y2-x3L)+b107*y3L;x3L=y2;y3L=y3;
    double y4=a738*(y3-x4L)+b738*y4L;x4L=y3;y4L=y4;
    double zl1=al*(y4+lx1L)+bl*ly1L;lx1L=y4;ly1L=zl1;
    double zl2=al*(zl1+lx2L)+bl*ly2L;lx2L=zl1;ly2L=zl2;
    double oL=zl2*g;
    if(channels>=2){
     double r=buf[idx+1];
     double r1=a20*(r-x1R)+b20*y1R;x1R=r;y1R=r1;
     double r2=a20*(r1-x2R)+b20*y2R;x2R=r1;y2R=r2;
     double r3=a107*(r2-x3R)+b107*y3R;x3R=r2;y3R=r3;
     double r4=a738*(r3-x4R)+b738*y4R;x4R=r3;y4R=r4;
     double zr1=al*(r4+lx1R)+bl*ly1R;lx1R=r4;ly1R=zr1;
     double zr2=al*(zr1+lx2R)+bl*ly2R;lx2R=zr1;ly2R=zr2;
     double oR=zr2*g;
     sumSq+=0.5*(oL*oL+oR*oR);
    }else{
     sumSq+=oL*oL;
    }
   }
   return sumSq/frames;
  }
 }

 /** Estimated full-scale 0 dBFS diffuse-field equivalent dB(A) by output profile. */
 public static double profileRefMaxDbA(int profile){
  switch(profile){
   case HiFiDsp.PROFILE_IE200:   return 106.0;
   case HiFiDsp.PROFILE_MERMAID: return 104.5;
   case HiFiDsp.PROFILE_BT:      return 98.5;
   default:                      return 101.5;
  }
 }

 /** Converts current listening volume [0..1], UAC flag, profile, and A-weighted signal power into estimated ear dB(A). */
 public static double estimateDbA(double aWeightedPower,float volumeLevel,boolean isUac,int profile){
  if(aWeightedPower<=1e-11 || volumeLevel<=0.001f)return 0.0;
  double dbfsA=10.0*Math.log10(aWeightedPower);
  double v=Math.max(0.005,Math.min(1.0,volumeLevel));
  double volDb=isUac?((v*100.0-100.0)*0.50):(35.0*Math.log10(v));
  double dbA=profileRefMaxDbA(profile)+volDb+dbfsA;
  return Math.max(30.0,Math.min(118.0,dbA));
 }

 /** Instantaneous sound dose rate in Pa^2*h per hour (= p^2 in Pa^2) for a given dB(A). */
 public static double pa2PerHour(double dbA){
  if(dbA<40.0)return 0.0;
  return P0_SQ*Math.pow(10.0,dbA/10.0);
 }

 /** Converts Pa^2*h dose into WHO-ITU H.870 weekly allowance percentage (adult 80 dBA / sensitive 75 dBA). */
 public static double weeklyAllowancePct(double weekPa2h,boolean sensitiveMode){
  double limit=sensitiveMode?SENSITIVE_WEEKLY_PA2H:ADULT_WEEKLY_PA2H;
  return Math.max(0.0,(weekPa2h/limit)*100.0);
 }

 /** Safe remaining listening hours at dbA before reaching 100% weekly allowance. */
 public static double remainingHoursAtDbA(double weekPa2h,double dbA,boolean sensitiveMode){
  double limit=sensitiveMode?SENSITIVE_WEEKLY_PA2H:ADULT_WEEKLY_PA2H;
  double rem=limit-weekPa2h;
  if(rem<=0.0)return 0.0;
  double rate=pa2PerHour(dbA);
  if(rate<1e-6)return 999.0;
  return Math.min(999.0,rem/rate);
 }

 /** Progressive cochlear fatigue reduction in dB based on continuous headphone play minutes (>=30 min -> -0.5..-2.0 dB). */
 public static double progressiveFatigueAttenDb(int continuousMinutes){
  if(continuousMinutes<30)return 0.0;
  int steps=Math.min(4,(continuousMinutes-15)/15);
  return -0.5*steps;
 }

 /** Plain-Chinese ITU-T H.870 Sec 7.2 compliant status line (always frames as estimate, never guaranteed safe). */
 public static String formatDoseSummary(Summary s){
  if(s==null)return "本周 WHO 估算剂量 0%（参考值）";
  return formatDoseSummary(s.liveDbA,s.weekPa2h,s.sensitiveMode);
 }
 public static String formatDoseSummary(double liveDbA,double weekPa2h,boolean sensitiveMode){
  double pct=weeklyAllowancePct(weekPa2h,sensitiveMode);
  String modeTag=sensitiveMode?"敏感75dBA":"成人80dBA";
  String liveTag=liveDbA>=35.0?String.format(Locale.US,"估算 ~%.0f dB(A) · ",liveDbA):"";
  if(pct>=100.0)return liveTag+String.format(Locale.US,"本周 WHO 估算剂量 %.0f%%（%s，已达参考上限，建议降音量并休息）",pct,modeTag);
  if(pct>=70.0)return liveTag+String.format(Locale.US,"本周 WHO 估算剂量 %.0f%%（%s，偏高 · 建议小声聆听）",pct,modeTag);
  return liveTag+String.format(Locale.US,"本周 WHO 估算剂量 %.0f%%（%s，按耳机灵敏度估算仅供参考）",pct,modeTag);
 }

 public static final class Summary {
  public final double todayPa2h,weekPa2h,liveDbA;
  public final double adultPct,sensitivePct,weeklyPct;
  public final boolean sensitiveMode;
  public Summary(double todayPa2h,double weekPa2h,double liveDbA){
   this(todayPa2h,weekPa2h,liveDbA,false);
  }
  public Summary(double todayPa2h,double weekPa2h,double liveDbA,boolean sensitiveMode){
   this.todayPa2h=todayPa2h;this.weekPa2h=weekPa2h;this.liveDbA=liveDbA;
   this.adultPct=weeklyAllowancePct(weekPa2h,false);
   this.sensitivePct=weeklyAllowancePct(weekPa2h,true);
   this.sensitiveMode=sensitiveMode;
   this.weeklyPct=sensitiveMode?this.sensitivePct:this.adultPct;
  }
 }

 private final Storage storage;
 private final ZoneId zone;
 private final TreeMap<String,Double> days=new TreeMap<>();
 private volatile double liveDbA=0.0;
 private long lastPersistNs=0L;
 private boolean dirty=false;

 public EarDoseMeter(Storage storage){this(storage,ZoneId.systemDefault());}
 public EarDoseMeter(Storage storage,ZoneId zone){
  this.storage=storage;
  this.zone=zone==null?ZoneId.systemDefault():zone;
  load();
 }

 private synchronized void load(){
  days.clear();
  if(storage==null)return;
  String raw=storage.read();
  if(raw==null || raw.trim().isEmpty())return;
  try{
   JSONObject root=new JSONObject(raw);
   JSONObject d=root.optJSONObject("days");
   if(d!=null){
    Iterator<String> it=d.keys();
    while(it.hasNext()){
     String k=it.next();
     if(!ListeningStats.validDayKey(k))continue;
     double v=d.optDouble(k,0.0);
     if(Double.isFinite(v) && v>0.0)days.put(k,Math.min(500.0,v));
    }
   }
   pruneLocked();
  }catch(Exception ignored){}
 }

 private void pruneLocked(){
  while(days.size()>MAX_STORED_DAYS)days.remove(days.firstKey());
 }

 /** Accumulates acoustic energy for durationMs at estimated dbA (clamped to <=30s per tick). */
 public synchronized void record(long nowWallMs,long durationMs,double dbA){
  if(dbA>=35.0)liveDbA=(liveDbA<30.0)?dbA:(liveDbA+0.25*(dbA-liveDbA));
  else liveDbA*=0.7;
  if(durationMs<=0L || dbA<45.0)return;
  long dt=Math.min(durationMs,30_000L);
  double addPa2h=pa2PerHour(dbA)*(dt/3_600_000.0);
  if(addPa2h<=0.0 || !Double.isFinite(addPa2h))return;
  LocalDate today=Instant.ofEpochMilli(Math.max(MIN_VALID_WALL_MS,nowWallMs)).atZone(zone).toLocalDate();
  String key=today.toString();
  double prev=days.containsKey(key)?days.get(key):0.0;
  days.put(key,Math.min(500.0,prev+addPa2h));
  pruneLocked();
  dirty=true;
  long nowNs=System.nanoTime();
  if(lastPersistNs==0L || nowNs-lastPersistNs>=PERSIST_INTERVAL_NS)persistNowLocked();
 }

 public synchronized void setIdle(){liveDbA=0.0;}

 public synchronized void flush(){
  if(dirty)persistNowLocked();
 }

 private void persistNowLocked(){
  dirty=false;
  lastPersistNs=System.nanoTime();
  if(storage==null)return;
  try{
   JSONObject d=new JSONObject();
   for(Map.Entry<String,Double> e:days.entrySet()){
    if(e.getValue()>1e-9)d.put(e.getKey(),e.getValue());
   }
   storage.write(new JSONObject().put("v",1).put("days",d).toString());
  }catch(Exception ignored){}
 }

 /** Rolling 7-day summary ending on today (per WHO-ITU H.870 7-day rolling window). */
 public synchronized Summary summarize(long nowWallMs){
  return summarize(nowWallMs,false);
 }
 public synchronized Summary summarize(long nowWallMs,boolean sensitiveMode){
  LocalDate today=Instant.ofEpochMilli(Math.max(MIN_VALID_WALL_MS,nowWallMs)).atZone(zone).toLocalDate();
  String todayKey=today.toString();
  String start7Key=today.minusDays(6).toString();
  double todaySum=days.containsKey(todayKey)?days.get(todayKey):0.0;
  double weekSum=0.0;
  for(Map.Entry<String,Double> e:days.entrySet()){
   String k=e.getKey();
   if(k.compareTo(start7Key)>=0 && k.compareTo(todayKey)<=0)weekSum+=e.getValue();
  }
  return new Summary(todaySum,weekSum,liveDbA,sensitiveMode);
 }
}
