package cn.pulse.player;
import android.content.Context;
import android.content.SharedPreferences;
import java.util.*;
import org.json.*;

/**
 * ITU-R BS.1770-4 / EBU R128 Cross-Track Integrated Loudness Engine (v1.00):
 * - Exact bilinear 2-stage K-Weighting filter (Stage 1 acoustic head-diffraction shelf + Stage 2 RLB HPF) at any sample rate;
 * - True 400ms overlapping (100ms hop) dual-gated (-70 LUFS absolute, -10 LU relative) integrated loudness measurement;
 * - Per-track persistent LUFS + peak memory (1200-track LRU) for instant 0ms volume alignment on repeat listens,
 *   plus gentle 1.8s provisional calibration on first-ever listens without crushing song dynamics.
 */
public final class LoudnessEngine {
 public static final double TARGET_LUFS=-14.0;
 private static final double ABS_GATE_PWR=Math.pow(10.0,(-70.0+0.691)/10.0);
 private static final double MIN_GAIN=Math.pow(10.0,-10.0/20.0); // -10 dB floor
 private static final double MAX_GAIN=Math.pow(10.0,8.0/20.0);   // +8 dB ceiling
 private static final int MAX_STORED=1200;
 private static final Object STORE_LOCK=new Object();
 private static LinkedHashMap<String,Entry> memCache;

 public static final class Entry {
  public final float lufs;
  public final float peak;
  public Entry(float lufs,float peak){this.lufs=lufs;this.peak=peak;}
 }

 /** Exact bilinear 2-stage ITU-R BS.1770-4 K-Weighting biquad cascade. */
 static final class KWeighting {
  private double s1b0=1,s1b1,s1b2,s1a1,s1a2;
  private double s2b0=1,s2b1,s2b2,s2a1,s2a2;
  private double z1L1,z2L1,z1R1,z2R1;
  private double z1L2,z2L2,z1R2,z2R2;
  private int rate=0;

  void ensureRate(int fs){
   if(fs<=0 || fs==rate)return;
   rate=fs;
   // Stage 1: ITU-R BS.1770-4 pre-filter high-shelf (+3.99984 dB @ 1681.974 Hz, Q = 0.707175)
   double f0=1681.974450955533,q1=0.7071752369554196;
   double vh=Math.pow(10.0,3.999843853973347/20.0);
   double vb=Math.pow(vh,0.4996667741545416);
   double k1=Math.tan(Math.PI*Math.min(f0,fs*0.42)/fs),k1sq=k1*k1;
   double a0=1.0+k1/q1+k1sq;
   s1b0=(vh+vb*k1/q1+k1sq)/a0;
   s1b1=2.0*(k1sq-vh)/a0;
   s1b2=(vh-vb*k1/q1+k1sq)/a0;
   s1a1=2.0*(k1sq-1.0)/a0;
   s1a2=(1.0-k1/q1+k1sq)/a0;

   // Stage 2: ITU-R BS.1770-4 RLB 2nd-order high-pass (38.13547 Hz, Q = 0.500327)
   double f2=38.13547087602444,q2=0.5003270373238773;
   double k2=Math.tan(Math.PI*Math.min(f2,fs*0.42)/fs),k2sq=k2*k2;
   double d0=1.0+k2/q2+k2sq;
   s2b0=1.0/d0;
   s2b1=-2.0/d0;
   s2b2=1.0/d0;
   s2a1=2.0*(k2sq-1.0)/d0;
   s2a2=(1.0-k2/q2+k2sq)/d0;
   reset();
  }
  void reset(){z1L1=z2L1=z1R1=z2R1=z1L2=z2L2=z1R2=z2R2=0.0;}
  double stepL(double x){
   double y1=s1b0*x+z1L1;z1L1=s1b1*x-s1a1*y1+z2L1;z2L1=s1b2*x-s1a2*y1;
   double y2=s2b0*y1+z1L2;z1L2=s2b1*y1-s2a1*y2+z2L2;z2L2=s2b2*y1-s2a2*y2;
   return y2;
  }
  double stepR(double x){
   double y1=s1b0*x+z1R1;z1R1=s1b1*x-s1a1*y1+z2R1;z2R1=s1b2*x-s1a2*y1;
   double y2=s2b0*y1+z1R2;z1R2=s2b1*y1-s2a1*y2+z2R2;z2R2=s2b2*y1-s2a2*y2;
   return y2;
  }
 }

 /** Computes target linear playback gain for a track's LUFS and peak, preventing clipping when no lookahead limiter is active. */
 public static double computeSafeGain(double lufs,double peak,boolean hasLimiter){
  if(Double.isNaN(lufs) || Double.isInfinite(lufs) || lufs<-60.0 || lufs>6.0)return 1.0;
  double g=Math.pow(10.0,(TARGET_LUFS-lufs)/20.0);
  if(g<MIN_GAIN)g=MIN_GAIN;
  else if(g>MAX_GAIN)g=MAX_GAIN;
  if(!hasLimiter && peak>0.02){
   double maxClean=0.96/peak;
   if(g>maxClean)g=Math.max(MIN_GAIN,maxClean);
  }
  return g;
 }

 /** Real-time per-track ITU-R BS.1770-4 meter + smooth gain controller (zero allocation on hot path). */
 public static final class Tracker {
  private final KWeighting kw=new KWeighting();
  private final double[] subPwr=new double[4]; // 4 x 100ms sliding ring = 400ms block
  private final float[] blockPwr=new float[4096];
  private int blockCount=0,subIdx=0,subFilled=0,subFrames=0,hopFrames=4800;
  private double subAccum=0.0,absSum=0.0;
  private int absCount=0;
  private double maxPeak=0.0;
  private String trackKey="";
  private boolean hasCached=false;
  private float cachedLufs=Float.NaN,cachedPeak=1.0f;
  private double currentGain=1.0,targetGain=1.0,slewAlpha=0.000012;
  private double fastSlewAlpha=0.00035;
  private boolean fastTransition=false;
  private double shortTermPwr=-1.0;
  private int rate=0;

  public void beginTrack(String key,Entry cached,int sampleRate,boolean hasLimiter,boolean keepCurrentGain){
   trackKey=key==null?"":key;
   kw.ensureRate(Math.max(8000,sampleRate));
   kw.reset();
   configureRate(Math.max(8000,sampleRate));
   Arrays.fill(subPwr,0.0);
   blockCount=0;subIdx=0;subFilled=0;subFrames=0;subAccum=0.0;absSum=0.0;absCount=0;maxPeak=0.0;shortTermPwr=-1.0;
   if(cached!=null && !Float.isNaN(cached.lufs)){
    hasCached=true;cachedLufs=cached.lufs;cachedPeak=Math.max(0.05f,cached.peak);
    targetGain=computeSafeGain(cachedLufs,cachedPeak,hasLimiter);
    if(keepCurrentGain){fastTransition=true;}
    else{currentGain=targetGain;fastTransition=false;}
   }else{
    hasCached=false;cachedLufs=Float.NaN;cachedPeak=1.0f;
    targetGain=1.0;
    if(keepCurrentGain){fastTransition=true;}
    else{currentGain=1.0;fastTransition=false;}
   }
  }

  private void configureRate(int fs){
   if(fs==rate)return;
   rate=fs;
   hopFrames=Math.max(400,fs/10); // exact 100ms hop
   slewAlpha=1.0-Math.exp(-1.0/(fs*1.8));    // gentle 1.8s calibration on first listen
   fastSlewAlpha=1.0-Math.exp(-1.0/(fs*0.06)); // 60ms smooth cross-track transition on gapless splice
  }

  public void refreshLimiterMode(boolean hasLimiter){
   if(hasCached){
    targetGain=computeSafeGain(cachedLufs,cachedPeak,hasLimiter);
   }else if(absCount>=12){
    double lufs=integratedLufs();
    if(!Double.isNaN(lufs))targetGain=computeSafeGain(lufs,Math.max(0.1,maxPeak),hasLimiter);
   }
  }

  /** Observes raw pre-DSP audio, updates K-weighted loudness blocks, and optionally applies smooth R128 alignment in-place. */
  public void process(float[] buf,int offset,int sampleCount,int channels,int sampleRate,boolean apply,boolean hasLimiter){
   if(sampleCount<=0 || channels<=0)return;
   if(sampleRate!=rate){kw.ensureRate(sampleRate);configureRate(sampleRate);}
   final int frames=sampleCount/channels;
   final double alpha=fastTransition?fastSlewAlpha:slewAlpha;
   for(int f=0;f<frames;f++){
    int idx=offset+f*channels;
    double l=buf[idx],r=channels>=2?buf[idx+1]:l;
    double pk=Math.max(Math.abs(l),Math.abs(r));
    if(pk>maxPeak)maxPeak=pk;
    double kl=kw.stepL(l),kr=channels>=2?kw.stepR(r):kl;
    subAccum+=(kl*kl+kr*kr);
    if(++subFrames>=hopFrames){
     double hopMean=subAccum/subFrames;
     subAccum=0.0;subFrames=0;
     subPwr[subIdx]=hopMean;
     subIdx=(subIdx+1)&3;
     if(subFilled<4)subFilled++;
     if(subFilled==4){
      double p400=0.25*(subPwr[0]+subPwr[1]+subPwr[2]+subPwr[3]);
      if(p400>ABS_GATE_PWR){
       if(shortTermPwr<0.0)shortTermPwr=p400;
       else shortTermPwr+=0.18*(p400-shortTermPwr);
       absSum+=p400;absCount++;
       if(blockCount<blockPwr.length)blockPwr[blockCount++]=(float)p400;
       else blockPwr[(absCount-1)%blockPwr.length]=(float)p400;
       if(!hasCached && absCount>=14 && (absCount==14 || (absCount&7)==0)){
        double prov=integratedLufs();
        if(!Double.isNaN(prov)){targetGain=computeSafeGain(prov,Math.max(0.1,maxPeak),hasLimiter);fastTransition=false;}
       }
      }
     }
    }
    if(apply){
     currentGain+=alpha*(targetGain-currentGain);
     if(fastTransition && Math.abs(targetGain-currentGain)<0.002)fastTransition=false;
     float g=(float)currentGain;
     if(Math.abs(g-1.0f)>0.0005f){
      buf[idx]=(float)(l*g);
      if(channels>=2)buf[idx+1]=(float)(r*g);
     }
    }
   }
  }

  /** Computes exact ITU-R BS.1770-4 dual-gated (-70 LUFS abs, -10 LU rel) integrated loudness across collected 400ms blocks. */
  public double integratedLufs(){
   if(absCount<=0 || blockCount<=0)return Double.NaN;
   double meanAbs=absSum/absCount;
   if(meanAbs<=ABS_GATE_PWR)return Double.NaN;
   double relThr=meanAbs*0.1; // -10.0 LU relative gate
   double relSum=0.0;int relCnt=0;
   for(int i=0;i<blockCount;i++){
    double p=blockPwr[i];
    if(p>relThr){relSum+=p;relCnt++;}
   }
   double finalMean=relCnt>0?(relSum/relCnt):meanAbs;
   return -0.691+10.0*Math.log10(Math.max(1e-12,finalMean));
  }

  /** Returns live smoothed short-term K-weighted loudness (LUFS) seen downstream by DSP, or NaN if not yet measured. */
  public double liveLufs(boolean applied){
   double gainDb=applied?currentGainDb():0.0;
   if(shortTermPwr>ABS_GATE_PWR)return -0.691+10.0*Math.log10(shortTermPwr)+gainDb;
   if(hasCached && !Float.isNaN(cachedLufs))return cachedLufs+gainDb;
   return Double.NaN;
  }

  public double currentGainDb(){return 20.0*Math.log10(Math.max(1e-4,currentGain));}
  public double measuredPeak(){return maxPeak;}
  public boolean hasSufficientMeasurement(){return absCount>=90;} // >= 9s of active audible music
  public String trackKey(){return trackKey;}

  public void saveIfReady(Context ctx){
   if(ctx==null || trackKey.isEmpty() || !hasSufficientMeasurement())return;
   double lufs=integratedLufs();
   if(Double.isNaN(lufs) || lufs<-55.0 || lufs>4.0)return;
   save(ctx,trackKey,(float)lufs,(float)Math.max(0.05,Math.min(2.0,maxPeak)));
  }
 }

 private static void ensureLoaded(Context c){
  if(memCache!=null)return;
  memCache=new LinkedHashMap<String,Entry>(128,0.75f,true){
   protected boolean removeEldestEntry(Map.Entry<String,LoudnessEngine.Entry> e){return size()>MAX_STORED;}
  };
  if(c==null)return;
  try{
   String raw=c.getSharedPreferences("loudness_r128",0).getString("entries","{}");
   JSONObject o=new JSONObject(raw);
   Iterator<String> it=o.keys();
   while(it.hasNext()){
    String k=it.next();
    String v=o.optString(k,"");
    int comma=v.indexOf(',');
    if(comma>0){
     try{
      float l=Float.parseFloat(v.substring(0,comma));
      float p=Float.parseFloat(v.substring(comma+1));
      if(!Float.isNaN(l) && l>-60f && l<6f)memCache.put(k,new Entry(l,p));
     }catch(NumberFormatException ignored){}
    }
   }
  }catch(Exception ignored){}
 }

 public static Entry load(Context c,String trackKey){
  if(c==null || trackKey==null || trackKey.isEmpty())return null;
  synchronized(STORE_LOCK){ensureLoaded(c);return memCache.get(trackKey);}
 }

  private static final java.util.concurrent.ExecutorService SAVE_EXEC=java.util.concurrent.Executors.newSingleThreadExecutor(r->{
   Thread t=new Thread(r,"pulse-r128-save");t.setDaemon(true);return t;
  });
  private static boolean saveScheduled=false;

  public static void save(Context c,String trackKey,float lufs,float peak){
   if(c==null || trackKey==null || trackKey.isEmpty() || Float.isNaN(lufs))return;
   final Context appCtx=c.getApplicationContext()!=null?c.getApplicationContext():c;
   boolean schedule;
   synchronized(STORE_LOCK){
    ensureLoaded(appCtx);
    memCache.put(trackKey,new Entry(lufs,peak));
    schedule=!saveScheduled;
    saveScheduled=true;
   }
   if(schedule){
    SAVE_EXEC.execute(()->flushSavedEntries(appCtx));
   }
  }

  private static void flushSavedEntries(Context appCtx){
   String json;
   synchronized(STORE_LOCK){
    saveScheduled=false;
    if(memCache==null)return;
    JSONObject o=new JSONObject();
    try{
     for(Map.Entry<String,Entry> e:memCache.entrySet()){
      o.put(e.getKey(),String.format(Locale.US,"%.2f,%.3f",e.getValue().lufs,e.getValue().peak));
     }
    }catch(Exception ignored){}
    json=o.toString();
   }
   try{appCtx.getSharedPreferences("loudness_r128",0).edit().putString("entries",json).apply();}catch(Exception ignored){}
  }
 }
