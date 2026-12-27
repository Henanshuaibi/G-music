package cn.pulse.player;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Dual-layer anti-false-positive Song Auto-Tuner (zero external deps, zero ML blob):
 * 1. 0ms Layer: Per-track user override -> cached auto decision -> high-confidence title/artist rules.
 * 2. Live PCM Acoustic Fingerprint Layer:
 *    - VAD silence gate skips silent/whisper intros (RMS < -38 dBFS) completely.
 *    - Stage 1 (6.0s active audio): ONLY commits unmistakable active genres (EDM bass, dense ACG/rock,
 *      clear centered vocal); explicitly FORBIDS instrumental classification so pop intros never false-trigger.
 *    - Stage 2 (18.0s active audio, post-intro weighted 2.5x): commits instrumental/classical (Vienna Hall)
 *      only when sustained non-silent audio still has low vocal modulation & high dynamics;
 *      ambiguous everyday pop stays calmly on Flagship Unveil (mode 1) without random jumping.
 */
public final class SmartAutoTuner {
 private SmartAutoTuner(){}

 public static final int DEFAULT_POP_MODE=1; // 旗舰揭纱（刀刻晶透、杂食默认）
 private static final int RULE_VER=2;
 private static final String PREF_NAME="smart_autotune";
 private static final int MAX_CACHE_ENTRIES=240;

 public static final class Decision {
  public final int mode;
  public final String reason;
  public final boolean locked;
  public final boolean userLocked;
  public Decision(int mode,String reason,boolean locked,boolean userLocked){
   this.mode=Math.max(0,Math.min(HiFiDsp.MASTER_MODE_NAMES.length-1,mode));
   this.reason=reason==null?"":reason;
   this.locked=locked;
   this.userLocked=userLocked;
  }
 }

 private static final Pattern RE_OP_ED=Pattern.compile("(?i)(^|[\\s\\[\\(【（·\\-_])(op|ed)(\\d+)?([\\s\\]\\)】）·\\-_]|$)");
 private static final Pattern RE_OST=Pattern.compile("(?i)(^|[\\s\\[\\(【（·\\-_])(ost|soundtrack)([\\s\\]\\)】）·\\-_]|$)");
 private static final Pattern RE_BGM=Pattern.compile("(?i)(^|[\\s\\[\\(【（·\\-_])(bgm|inst\\.?|off\\s*vocal)([\\s\\]\\)】）·\\-_]|$)");
 private static final Pattern RE_LIVE=Pattern.compile("(?i)(^|[\\s\\[\\(【（·\\-_])concert([\\s\\]\\)】）·\\-_]|$)|(?i)([\\[\\(【（\\-]\\s*live(\\s*(ver\\.?|version|session|tour|at|in|from))?\\b|\\blive\\s*(at|in|from|ver\\.?|version|session|tour)\\b|\\blive\\s*[\\]\\)】）])");
 private static final Pattern RE_EDM=Pattern.compile("(?i)(^|[\\s\\[\\(【（·\\-_])(edm|dj|remix|trap|phonk|dubstep|techno|trance|hip[\\s\\-]?hop|rap)([\\s\\]\\)】）·\\-_]|$)");
 private static final Pattern RE_JAZZ=Pattern.compile("(?i)(^|[\\s\\[\\(【（·\\-_])(jazz|blues|vinyl|bossa\\s*nova)([\\s\\]\\)】）·\\-_]|$)");
 private static final Pattern RE_ROCK=Pattern.compile("(?i)(^|[\\s\\[\\(【（·\\-_])(j[\\-\\s]?rock|anisong|metal|punk|vocaloid)([\\s\\]\\)】）·\\-_]|$)");
 private static final Pattern RE_BACH=Pattern.compile("(?i)(^|[^a-z])bach([^a-z]|$)");

 private static final String[] KW_SLEEP={"助眠","催眠","晚安曲","睡眠音乐","白噪音","lullaby","white noise","sleep music"};
 private static final String[] KW_CINEMA={"原声带","电影原声","游戏原声","史诗配乐","hans zimmer","泽野弘之","sawano","梶浦由记"};
 private static final String[] KW_ACOUSTIC={"unplugged","不插电","指弹","fingerstyle","木吉他","吉他独奏","古筝","琵琶","二胡","古琴","acoustic solo"};
 private static final String[] KW_CLASSICAL={
  "纯音乐","instrumental","钢琴","piano","交响","symphony","sonata","concerto","nocturne",
  "肖邦","chopin","莫扎特","mozart","贝多芬","beethoven","德彪西","debussy","巴赫",
  "坂本龙一","久石让","理查德","轻音乐","学习纯音乐","classical","violin","cello","大提琴","小提琴","伴奏"
 };
 private static final String[] KW_LIVE={"演唱会","live版","音乐节现场"};
 private static final String[] KW_ACG={
  "轻音少女","放课后茶会","ho-kago tea time","k-on","yoasobi","yorushika","ヨルシカ",
  "米津玄师","初音","燃曲","动漫","动画主题曲","动漫主题曲","重金属","摇滚"
 };
 private static final String[] ARTISTS_ACG_EXACT={"lisa","ado","eve"};
 private static final String[] KW_EDM={"电音","说唱","重低音","bass boosted","electronic"};
 private static final String[] KW_VINTAGE={"爵士","蓝调","黑胶","怀旧老歌","80年代","90年代"};
 private static final String[] KW_FEMALE={
  "邓丽君","王菲","梁静茹","孙燕姿","蔡琴","张韶涵","邓紫棋","田馥甄","周深",
  "花泽香菜","手嶌葵","中岛美雪","宇多田光","taylor swift","adele","billie eilish","lana del rey"
 };
 private static final String[] ARTISTS_FEMALE_EXACT={"aimer","milet"};
 private static final String[] KW_MALE={
  "陈奕迅","周杰伦","林俊杰","李荣浩","张学友","陈百强","张国荣","赵雷","许巍",
  "朴树","薛之谦","毛不易","陶喆","王力宏","林宥嘉","李健","周传雄","ed sheeran","the weeknd","bruno mars"
 };

 private static boolean hasAny(String hay,String[] kws){
  for(String k:kws)if(hay.contains(k))return true;
  return false;
 }

 private static boolean artistExact(String artistLower,String[] names){
  if(artistLower.isEmpty())return false;
  String[] parts=artistLower.split("[,/&·、×+]|\\bfeat\\.?\\b|\\bft\\.?\\b");
  for(String part:parts){
   String tok=part.trim();
   if(tok.isEmpty())continue;
   for(String n:names)if(tok.equals(n))return true;
  }
  return false;
 }

 /** Pure 0ms metadata rule classifier; returns null when title/artist has no unmistakable genre cue. */
 public static Decision classifyMetadata(String title,String artist){
  String t=title==null?"":title.trim();
  String a=artist==null?"":artist.trim();
  String aLower=a.toLowerCase(Locale.ROOT);
  String hay=(t+" "+a).toLowerCase(Locale.ROOT);
  if(hay.trim().isEmpty())return null;
  if(hasAny(hay,KW_SLEEP) || hasAny(hay,KW_VINTAGE) || RE_JAZZ.matcher(hay).find())return new Decision(8,"歌名 · 复古/夜听",true,false);
  if(hasAny(hay,KW_CLASSICAL) || hasAny(hay,KW_ACOUSTIC) || RE_BGM.matcher(hay).find() || RE_BACH.matcher(hay).find())return new Decision(3,"歌名 · 纯音乐/古典",true,false);
  if(hasAny(hay,KW_CINEMA) || RE_OST.matcher(hay).find() || hasAny(hay,KW_LIVE) || RE_LIVE.matcher(hay).find())return new Decision(4,"歌名 · 影院/现场",true,false);
  if(hasAny(hay,KW_ACG) || artistExact(aLower,ARTISTS_ACG_EXACT) || RE_OP_ED.matcher(hay).find() || RE_ROCK.matcher(hay).find())return new Decision(7,"歌名 · ACG/摇滚",true,false);
  if(hasAny(hay,KW_EDM) || RE_EDM.matcher(hay).find())return new Decision(6,"歌名 · 电音/说唱",true,false);
  if(hasAny(hay,KW_FEMALE) || artistExact(aLower,ARTISTS_FEMALE_EXACT))return new Decision(5,"歌手 · 清甜人声",true,false);
  if(hasAny(hay,KW_MALE))return new Decision(2,"歌手 · 醇厚人声",true,false);
  return null;
 }

 private static String trackHash(String trackUrl){
  if(trackUrl==null || trackUrl.isEmpty())return "";
  long h=1125899906842597L;
  for(int i=0;i<trackUrl.length();i++)h=31L*h+trackUrl.charAt(i);
  return Long.toHexString(h)+"_"+trackUrl.length();
 }

 public static int loadUserOverride(Context c,String trackUrl){
  if(c==null || trackUrl==null || trackUrl.isEmpty())return -1;
  String k="u_"+trackHash(trackUrl);
  SharedPreferences p=c.getSharedPreferences(PREF_NAME,0);
  if(!p.contains(k))return -1;
  int v=p.getInt(k,-1);
  return (v>=0 && v<HiFiDsp.MASTER_MODE_NAMES.length)?v:-1;
 }

 public static void saveUserOverride(Context c,String trackUrl,int mode){
  if(c==null || trackUrl==null || trackUrl.isEmpty())return;
  int clamped=Math.max(0,Math.min(HiFiDsp.MASTER_MODE_NAMES.length-1,mode));
  SharedPreferences p=c.getSharedPreferences(PREF_NAME,0);
  SharedPreferences.Editor ed=p.edit().putInt("u_"+trackHash(trackUrl),clamped);
  pruneIfLarge(p,ed,"a_");
  ed.apply();
 }

 public static void clearUserOverride(Context c,String trackUrl){
  if(c==null || trackUrl==null || trackUrl.isEmpty())return;
  c.getSharedPreferences(PREF_NAME,0).edit().remove("u_"+trackHash(trackUrl)).apply();
 }

 public static Decision loadAutoCache(Context c,String trackUrl){
  if(c==null || trackUrl==null || trackUrl.isEmpty())return null;
  SharedPreferences p=c.getSharedPreferences(PREF_NAME,0);
  if(p.getInt("ver",0)!=RULE_VER)return null;
  String raw=p.getString("a_"+trackHash(trackUrl),null);
  if(raw==null || raw.isEmpty())return null;
  int sep=raw.indexOf('|');
  if(sep<=0)return null;
  try{
   int m=Integer.parseInt(raw.substring(0,sep));
   String r=raw.substring(sep+1);
   if(m>=1 && m<HiFiDsp.MASTER_MODE_NAMES.length)return new Decision(m,r+" · 已记忆",true,false);
  }catch(Exception ignored){}
  return null;
 }

 public static void saveAutoCache(Context c,String trackUrl,int mode,String reason){
  if(c==null || trackUrl==null || trackUrl.isEmpty())return;
  if(mode<1 || mode>=HiFiDsp.MASTER_MODE_NAMES.length)return;
  SharedPreferences p=c.getSharedPreferences(PREF_NAME,0);
  SharedPreferences.Editor ed=p.edit().putInt("ver",RULE_VER).putString("a_"+trackHash(trackUrl),mode+"|"+(reason==null?"声学识别":reason));
  pruneIfLarge(p,ed,"a_");
  ed.apply();
 }

 private static void pruneIfLarge(SharedPreferences p,SharedPreferences.Editor ed,String prefix){
  Map<String,?> all=p.getAll();
  if(all.size()<=MAX_CACHE_ENTRIES)return;
  int drop=all.size()-MAX_CACHE_ENTRIES/2;
  for(String key:all.keySet()){
   if(key.startsWith(prefix)){ed.remove(key);if(--drop<=0)break;}
  }
 }

 /** Resolves 0ms initial decision for a track: user override -> auto cache -> metadata rules -> pop default + live listen. */
 public static Decision resolveInitial(Context c,String trackUrl,String title,String artist){
  int user=loadUserOverride(c,trackUrl);
  if(user>=0)return new Decision(user,"已锁定本首手动调音",true,true);
  Decision cached=loadAutoCache(c,trackUrl);
  if(cached!=null)return cached;
  Decision meta=classifyMetadata(title,artist);
  if(meta!=null)return meta;
  return new Decision(DEFAULT_POP_MODE,"跳过前奏静音监听分析中…",false,false);
 }

 /**
  * Lightweight pre-DSP stereo PCM acoustic fingerprint analyzer (zero per-frame allocations).
  * Processes 50ms windows, skipping silence (< -38 dBFS) completely, and uses an asymmetric
  * 6s-active / 18s-active two-stage decision so pop intros never false-trigger classical reverb.
  */
 public static final class AcousticSession {
  private static final double SILENCE_RMS=0.012; // ~ -38.4 dBFS VAD threshold
  private static final int STAGE1_WINDOWS=120;   // 6.0s of active non-silent audio
  private static final int STAGE2_WINDOWS=360;   // 18.0s of active non-silent audio

  private int fs;
  private int winLen,winFill;
  private double a100,a320,a1100,a3800;
  private double mLp100,mLp320,mLp1100,mLp3800;
  private double sLp320,sLp3800;

  // Per-window (50ms) and 1-second macro accumulators
  private double wTotE,wPeak,wSubE,wLowMidE,wVocLowE,wVocHighE,wAirE,wSideVocE;
  private double secTotE,secPeak;
  private int secWins;

  // Cross-window running envelope trackers
  private double prevMidVocRms=-1.0,subEnv=0.0,airEnv=0.0;
  private int activeWins=0;
  private boolean stage1Checked=false,decided=false;

  // Weighted accumulators: [0] = all active windows (for Stage 1), [1] = post-intro heavy (for Stage 2)
  private double wSum0,sub0,lowMid0,vocLow0,vocHigh0,air0,sideVoc0,mod0;
  private double mcSum0,mcCnt0;
  private int beat0,perc0;
  private double wSum1,sub1,lowMid1,vocLow1,vocHigh1,air1,sideVoc1,mod1;
  private double mcSum1,mcW1,logRmsSum1,logRmsSq1;
  private double beat1,perc1;

  public AcousticSession(){reset(48000);}

  public void reset(int sampleRate){
   fs=Math.max(8000,sampleRate);
   winLen=Math.max(256,fs/20); // 50 ms hops (20 Hz envelope rate captures 2-8 Hz vocal syllables!)
   winFill=0;
   a100=1.0-Math.exp(-2.0*Math.PI*100.0/fs);
   a320=1.0-Math.exp(-2.0*Math.PI*320.0/fs);
   a1100=1.0-Math.exp(-2.0*Math.PI*1100.0/fs);
   a3800=1.0-Math.exp(-2.0*Math.PI*3800.0/fs);
   mLp100=mLp320=mLp1100=mLp3800=sLp320=sLp3800=0.0;
   wTotE=wPeak=wSubE=wLowMidE=wVocLowE=wVocHighE=wAirE=wSideVocE=0.0;
   secTotE=secPeak=0.0;secWins=0;
   prevMidVocRms=-1.0;subEnv=0.0;airEnv=0.0;
   activeWins=0;stage1Checked=false;decided=false;
   wSum0=sub0=lowMid0=vocLow0=vocHigh0=air0=sideVoc0=mod0=0.0;
   mcSum0=mcCnt0=0.0;
   beat0=perc0=0;
   wSum1=sub1=lowMid1=vocLow1=vocHigh1=air1=sideVoc1=mod1=0.0;
   mcSum1=mcW1=logRmsSum1=logRmsSq1=0.0;
   beat1=perc1=0.0;
  }

  public boolean isDecided(){return decided;}
  public int activeWindows(){return activeWins;}

  /** Feeds pre-DSP interleaved PCM floats; returns a final Decision exactly once when ready, else null. */
  public Decision feed(float[] buf,int offset,int sampleCount,int channels,int sampleRate){
   if(decided || buf==null || sampleCount<=0 || channels<=0)return null;
   if(sampleRate!=fs && activeWins==0 && winFill==0)reset(sampleRate);
   int frames=sampleCount/channels;
   for(int f=0;f<frames;f++){
    int idx=offset+f*channels;
    double l=buf[idx],r=channels>=2?buf[idx+1]:l;
    double m=0.5*(l+r),s=0.5*(l-r);
    double ap=Math.max(Math.abs(l),Math.abs(r));
    if(ap>wPeak)wPeak=ap;
    wTotE+=0.5*(l*l+r*r);

    // 1-pole band split on Mid (sub / lowMid / vocLow / vocHigh / air) + Side (320-3800Hz)
    mLp100+=a100*(m-mLp100);
    mLp320+=a320*(m-mLp320);
    mLp1100+=a1100*(m-mLp1100);
    mLp3800+=a3800*(m-mLp3800);
    double bSub=mLp100;
    double bLowMid=mLp320-mLp100;
    double bVocLow=mLp1100-mLp320;
    double bVocHigh=mLp3800-mLp1100;
    double bAir=m-mLp3800;

    sLp320+=a320*(s-sLp320);
    sLp3800+=a3800*(s-sLp3800);
    double bSideVoc=sLp3800-sLp320;

    wSubE+=bSub*bSub;
    wLowMidE+=bLowMid*bLowMid;
    wVocLowE+=bVocLow*bVocLow;
    wVocHighE+=bVocHigh*bVocHigh;
    wAirE+=bAir*bAir;
    wSideVocE+=bSideVoc*bSideVoc;

    if(++winFill>=winLen){
     Decision d=finishWindow();
     if(d!=null)return d;
    }
   }
   return null;
  }

  private Decision finishWindow(){
   double inv=1.0/winLen;
   double meanE=wTotE*inv;
   double rms=Math.sqrt(meanE);
   double peak=wPeak;
   double subE=wSubE*inv,lowMidE=wLowMidE*inv,vocLowE=wVocLowE*inv,vocHighE=wVocHighE*inv,airE=wAirE*inv,sideVocE=wSideVocE*inv;
   winFill=0;wTotE=wPeak=wSubE=wLowMidE=wVocLowE=wVocHighE=wAirE=wSideVocE=0.0;

   // VAD silence / ultra-quiet intro gate: do NOT advance active window count!
   if(rms<SILENCE_RMS){
    prevMidVocRms=-1.0;
    return null;
   }

   double bandSum=subE+lowMidE+vocLowE+vocHighE+airE+1e-12;
   double rSub=subE/bandSum,rLowMid=lowMidE/bandSum,rVocLow=vocLowE/bandSum,rVocHigh=vocHighE/bandSum,rAir=airE/bandSum;
   double midVocE=vocLowE+vocHighE;
   double midVocRms=Math.sqrt(midVocE);
   double mod=0.0;
   if(prevMidVocRms>=0.0){
    mod=Math.abs(midVocRms-prevMidVocRms)/(midVocRms+prevMidVocRms+1e-5);
   }
   prevMidVocRms=midVocRms;

   double subRms=Math.sqrt(subE);
   double airRms=Math.sqrt(airE); // pure >3.8kHz cymbal/hi-hat/guitar sheen (excludes vocal fundamental!)
   int beatHit=(subEnv>0.0 && subRms>subEnv*1.45 && subRms>0.030)?1:0;
   int percHit=(airEnv>0.0 && airRms>airEnv*1.45 && airRms>0.012)?1:0;
   subEnv=(subEnv==0.0)?subRms:(subEnv*0.86+subRms*0.14);
   airEnv=(airEnv==0.0)?airRms:(airEnv*0.86+airRms*0.14);

   double sideShare=sideVocE/(midVocE+sideVocE+1e-12);
   double rmsDb=20.0*Math.log10(Math.max(1e-5,rms));

   activeWins++;
   double wt=(activeWins>STAGE1_WINDOWS)?2.5:1.0; // post-intro verse/chorus outweighs quiet intro

   // 1-second (20 active windows) macro crest factor tracker
   secTotE+=meanE;
   if(peak>secPeak)secPeak=peak;
   if(++secWins>=20){
    double secRms=Math.sqrt(secTotE/secWins);
    double macroCrest=20.0*Math.log10(Math.max(1.0,secPeak/(secRms+1e-6)));
    mcSum0+=macroCrest;mcCnt0+=1.0;
    mcSum1+=macroCrest*wt;mcW1+=wt;
    secTotE=0.0;secPeak=0.0;secWins=0;
   }

   wSum0+=1.0;sub0+=rSub;lowMid0+=rLowMid;vocLow0+=rVocLow;vocHigh0+=rVocHigh;air0+=rAir;sideVoc0+=sideShare;mod0+=mod;
   beat0+=beatHit;perc0+=percHit;

   wSum1+=wt;sub1+=rSub*wt;lowMid1+=rLowMid*wt;vocLow1+=rVocLow*wt;vocHigh1+=rVocHigh*wt;air1+=rAir*wt;sideVoc1+=sideShare*wt;mod1+=mod*wt;
   logRmsSum1+=rmsDb*wt;logRmsSq1+=rmsDb*rmsDb*wt;
   beat1+=beatHit*wt;perc1+=percHit*wt;

   if(!stage1Checked && activeWins>=STAGE1_WINDOWS){
    stage1Checked=true;
    Decision early=evaluateStage1();
    if(early!=null){decided=true;return early;}
   }
   if(activeWins>=STAGE2_WINDOWS){
    decided=true;
    return evaluateStage2();
   }
   return null;
  }

  private Decision evaluateStage1(){
   double n=Math.max(1.0,wSum0);
   double rSub=sub0/n,rLowMid=lowMid0/n,rVocLow=vocLow0/n,rVocHigh=vocHigh0/n,rAir=air0/n;
   double centerRatio=1.0-(sideVoc0/n);
   double vocalMod=mod0/n;
   double macroCrest=mcCnt0>0?(mcSum0/mcCnt0):12.0;
   double sec=activeWins*0.05;
   double beatRate=beat0/sec;
   double percRate=perc0/sec;
   double vocRatio=rVocLow+rVocHigh;

   // Stage 1 (6s active): ONLY unmistakable active genres (NEVER classical/instrumental!)
   if(rSub>=0.40 && beatRate>=1.1){
    return new Decision(6,"声学指纹 · 重低音/电音",true,false);
   }
   if(macroCrest<=9.6 && rAir>=0.20 && (rVocHigh+rAir)>=0.42 && percRate>=1.3){
    return new Decision(7,"声学指纹 · 高密燃曲/摇滚",true,false);
   }
   if(centerRatio>=0.78 && vocalMod>=0.15 && vocRatio>=0.36 && rSub<0.28){
    if(rVocHigh>=rLowMid*1.30 && rVocHigh>=0.14){
     return new Decision(5,"声学指纹 · 清亮人声",true,false);
    }
    if(rLowMid>=0.24 && rVocLow>=rVocHigh*1.15){
     return new Decision(2,"声学指纹 · 醇厚人声",true,false);
    }
   }
   return null; // Wait for Stage 2 past pop intro!
  }

  private Decision evaluateStage2(){
   double n=Math.max(1.0,wSum1);
   double rSub=sub1/n,rLowMid=lowMid1/n,rVocLow=vocLow1/n,rVocHigh=vocHigh1/n,rAir=air1/n;
   double centerRatio=1.0-(sideVoc1/n);
   double vocalMod=mod1/n;
   double macroCrest=mcW1>0?(mcSum1/mcW1):12.0;
   double meanDb=logRmsSum1/n;
   double rmsStdDb=Math.sqrt(Math.max(0.0,(logRmsSq1/n)-meanDb*meanDb));
   double beatRate=(beat1/n)*20.0;
   double percRate=(perc1/n)*20.0;
   double vocRatio=rVocLow+rVocHigh;

   // Re-check active genres first (post-intro weighted 2.5x!) so pop songs with long intros match vocals/pop
   if(rSub>=0.38 && beatRate>=1.0){
    return new Decision(6,"声学指纹 · 重低音/电音",true,false);
   }
   if(macroCrest<=9.8 && rAir>=0.18 && (rVocHigh+rAir)>=0.40 && percRate>=1.2){
    return new Decision(7,"声学指纹 · 高密燃曲/摇滚",true,false);
   }
   if(centerRatio>=0.76 && vocalMod>=0.14 && vocRatio>=0.34 && rSub<0.30){
    if(rVocHigh>=rLowMid*1.25 && rVocHigh>=0.13){
     return new Decision(5,"声学指纹 · 清亮人声",true,false);
    }
    if(rLowMid>=0.23 && rVocLow>=rVocHigh*1.12){
     return new Decision(2,"声学指纹 · 醇厚人声",true,false);
    }
   }

   // Pure instrumental / classical requires 18s of non-silent audio with wide stereo/low vocal modulation & genuine natural dynamics
   if(rSub<0.28 && rAir<0.14 && ((centerRatio<0.56 && (macroCrest>=12.0 || rmsStdDb>=3.2)) || (vocalMod<0.09 && (macroCrest>=10.0 || rmsStdDb>=3.0)))){
    return new Decision(3,"声学指纹 · 纯音乐/古典",true,false);
   }

   // Everyday balanced pop: keep Flagship Unveil (clear, bright, zero muddiness)
   return new Decision(DEFAULT_POP_MODE,"声学指纹 · 流行通用",true,false);
  }
 }
}
