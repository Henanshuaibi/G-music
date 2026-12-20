package cn.pulse.player;
import android.content.*;
import java.util.Locale;

/**
 * 64-bit 双精度母带音频管线（全部归零关闭时 100% 零算术源码直通）：
 * 1. 三套独立有线耳机配置自动记忆（通用 / 森海 IE 200 / TRN 美人鱼），切耳机一键直达专属曲线；
 * 2. 64-bit RBJ 双二阶参量调音预设 + 低频/人声/齿音/高频四段实时微调；
 * 3. BS2B 耳机自然交叉馈电（700Hz 头部声影低通 + 260μs ITD 延时，去头中效应、零混响）；
 * 4. 真峰值防削波保护（ISP -1.5 dB 净空）与有损音源 12–18kHz 泛音空气修复（无损 FLAC/WAV 自动旁路）；
 * 5. 母带级 M/S 空间声场、柔和 2 次偶次谐波温润度（15Hz 隔直）、左右声道平衡（±3.0dB）与慢速跨曲响度均衡。
 */
public final class HiFiDsp {
 public static final int PROFILE_GENERAL=0,PROFILE_IE200=1,PROFILE_MERMAID=2;
 public static final String[] PROFILE_NAMES={
  "通用 / 自定义",
  "森海 IE 200",
  "TRN 美人鱼"
 };
 public static final String[] PROFILE_SHORT={
  "通用",
  "IE 200",
  "美人鱼"
 };
 public static final String[] EQ_NAMES={
  "默认直通（无染色 Bit-Perfect）",
  "森海 IE 200 原装套防漏气（补极低频 · 抚平 7.6kHz 细峰）",
  "TRN 美人鱼 圈铁均衡顺滑（柔化齿音 · 中频衔接自然）",
  "摇滚 / 器乐通透（去中低频闷感 · 鼓点铜管清脆）",
  "温润流行人声（人声饱满贴耳 · 久听不累）",
  "森海 IE 200 人声特调（强化人声密度 · 清甜空气泛音）",
  "蓝牙耳机甜美特调（去闷提亮 · 补偿蓝牙高频空气感）",
  "森海 IE 200 封孔/换套发烧参考（原味低频 · 削 7.6kHz · 补 4.5kHz 解析）",
  "TRN 美人鱼 高解析通透（收紧中低频 · 释放动铁空气延展）"
 };
 public static final String[] STAGE3D_NAMES={
  "关闭（原始立体声结像）",
  "自然开阔（人声居中凝聚 · 横向舞台拉开）",
  "全景声场（宽幅环绕临场感 · 不糊低频）"
 };
 public static final String[] CROSSFEED_NAMES={
  "关闭（原生分离声道）",
  "自然轻度（BS2B 入耳推荐 · 缓解头中效应）",
  "近场音箱（BS2B 标准监听声场）"
 };
 public static final String[] WARMTH_NAMES={
  "关闭（纯净监听直出）",
  "轻度模拟温润（柔化数码毛刺）",
  "醇厚胆味（柔和偶次谐波）"
 };

 public static final class Config {
  public final int eqPreset,stage3d,bassDb,vocalDb,airDb,crossfeed,warmth,balanceSteps,deessDb;
  public final boolean loudnessNorm,ispProtect,lossyAir;
  public Config(int eq,int s3d){this(eq,s3d,0,0,0,false,0,0,0,0,false,false);}
  public Config(int eq,int s3d,int bassDb,int vocalDb){this(eq,s3d,bassDb,vocalDb,0,false,0,0,0,0,false,false);}
  public Config(int eq,int s3d,int bassDb,int vocalDb,int airDb,boolean loudnessNorm){this(eq,s3d,bassDb,vocalDb,airDb,loudnessNorm,0,0,0,0,false,false);}
  public Config(int eq,int s3d,int bassDb,int vocalDb,int airDb,boolean loudnessNorm,int crossfeed,int warmth,int balanceSteps){
   this(eq,s3d,bassDb,vocalDb,airDb,loudnessNorm,crossfeed,warmth,balanceSteps,0,false,false);
  }
  public Config(int eq,int s3d,int bassDb,int vocalDb,int airDb,boolean loudnessNorm,int crossfeed,int warmth,int balanceSteps,int deessDb,boolean ispProtect,boolean lossyAir){
   this.eqPreset=Math.max(0,Math.min(EQ_NAMES.length-1,eq));
   this.stage3d=Math.max(0,Math.min(STAGE3D_NAMES.length-1,s3d));
   this.bassDb=Math.max(-6,Math.min(6,bassDb));
   this.vocalDb=Math.max(-6,Math.min(6,vocalDb));
   this.airDb=Math.max(-6,Math.min(6,airDb));
   this.loudnessNorm=loudnessNorm;
   this.crossfeed=Math.max(0,Math.min(CROSSFEED_NAMES.length-1,crossfeed));
   this.warmth=Math.max(0,Math.min(WARMTH_NAMES.length-1,warmth));
   this.balanceSteps=Math.max(-15,Math.min(15,balanceSteps));
   this.deessDb=Math.max(-6,Math.min(2,deessDb));
   this.ispProtect=ispProtect;
   this.lossyAir=lossyAir;
  }
  public boolean isBitPerfectBypass(){
   return eqPreset==0 && stage3d==0 && bassDb==0 && vocalDb==0 && airDb==0
    && !loudnessNorm && crossfeed==0 && warmth==0 && balanceSteps==0
    && deessDb==0 && !ispProtect && !lossyAir;
  }
  public String shortTag(){
   if(isBitPerfectBypass())return "";
   StringBuilder b=new StringBuilder();
   if(eqPreset>0){
    String name=eqPreset==1?"IE200":eqPreset==2?"美人鱼":eqPreset==3?"摇滚通透":eqPreset==4?"温润人声":eqPreset==5?"IE200人声":eqPreset==6?"蓝牙特调":eqPreset==7?"IE200参考":"美人鱼解析";
    b.append(name);
   }
   if(bassDb!=0 || vocalDb!=0 || airDb!=0 || deessDb!=0){if(b.length()>0)b.append('+');b.append("微调");}
   if(crossfeed>0){if(b.length()>0)b.append('+');b.append("BS2B");}
   if(stage3d>0){if(b.length()>0)b.append('+');b.append(stage3d==1?"自然声场":"全景声场");}
   if(warmth>0){if(b.length()>0)b.append('+');b.append(warmth==1?"温润":"胆味");}
   if(ispProtect){if(b.length()>0)b.append('+');b.append("防削波");}
   if(lossyAir){if(b.length()>0)b.append('+');b.append("泛音");}
   if(balanceSteps!=0){if(b.length()>0)b.append('+');b.append("平衡");}
   if(loudnessNorm){if(b.length()>0)b.append('+');b.append("等响");}
   return b.toString();
  }
  public String compactButtonLabel(){
   if(eqPreset==1 || eqPreset==7)return "音质·IE200";
   if(eqPreset==5)return "音质·人声";
   if(eqPreset==2 || eqPreset==8)return "音质·美人鱼";
   if(eqPreset==6)return "音质·蓝牙";
   if(crossfeed>0)return "音质·BS2B";
   if(stage3d>0)return stage3d==1?"自然声场":"全景声场";
   if(warmth>0)return "音质·模拟";
   if(ispProtect || lossyAir)return "音质·母带";
   if(!isBitPerfectBypass())return "音质·微调";
   return "音质·直通";
  }
 }

 public static String dbOffsetLabel(int db){return db==0?"0 dB（默认）":String.format(Locale.US,"%+d dB",db);}
 public static String balanceLabel(int steps){
  int s=Math.max(-15,Math.min(15,steps));
  if(s==0)return "居中（0.0 dB）";
  return String.format(Locale.US,"%s %.1f dB",s<0?"偏左":"偏右",Math.abs(s)*0.2);
 }

 public static int activeProfile(Context c){
  if(c==null)return PROFILE_GENERAL;
  int p=c.getSharedPreferences("playback",0).getInt("dspProfile",PROFILE_GENERAL);
  return Math.max(0,Math.min(PROFILE_NAMES.length-1,p));
 }
 public static void selectProfile(Context c,int profile){
  if(c==null)return;
  int clamped=Math.max(0,Math.min(PROFILE_NAMES.length-1,profile));
  c.getSharedPreferences("playback",0).edit().putInt("dspProfile",clamped).apply();
 }
 private static String profilePrefix(int profile){return profile<=0?"":("p"+profile+"_");}
 private static Config defaultForProfile(int profile){
  if(profile==PROFILE_IE200)return new Config(1,0,0,0,0,false,1,0,0,0,true,true);
  if(profile==PROFILE_MERMAID)return new Config(2,0,0,0,0,false,1,1,0,-1,true,true);
  return new Config(0,0,0,0,0,false,0,0,0,0,false,false);
 }

 public static Config load(Context c){
  return loadProfile(c,activeProfile(c));
 }
 public static Config loadProfile(Context c,int profile){
  int idx=Math.max(0,Math.min(PROFILE_NAMES.length-1,profile));
  SharedPreferences p=c.getSharedPreferences("playback",0);
  String pre=profilePrefix(idx);
  Config def=defaultForProfile(idx);
  if(idx>0 && !p.contains(pre+"dspEq"))return def;
  return new Config(
   p.getInt(pre+"dspEq",def.eqPreset),
   p.getInt(pre+"dspStage3d",def.stage3d),
   p.getInt(pre+"dspBassDb",def.bassDb),
   p.getInt(pre+"dspVocalDb",def.vocalDb),
   p.getInt(pre+"dspAirDb",def.airDb),
   p.getBoolean(pre+"dspLoudnessNorm",def.loudnessNorm),
   p.getInt(pre+"dspCrossfeed",def.crossfeed),
   p.getInt(pre+"dspWarmth",def.warmth),
   p.getInt(pre+"dspBalance",def.balanceSteps),
   p.getInt(pre+"dspDeessDb",def.deessDb),
   p.getBoolean(pre+"dspIspProtect",def.ispProtect),
   p.getBoolean(pre+"dspLossyAir",def.lossyAir)
  );
 }
 public static void save(Context c,Config cfg){
  saveProfile(c,activeProfile(c),cfg);
 }
 public static void saveProfile(Context c,int profile,Config cfg){
  int idx=Math.max(0,Math.min(PROFILE_NAMES.length-1,profile));
  String pre=profilePrefix(idx);
  c.getSharedPreferences("playback",0).edit()
   .putInt(pre+"dspEq",cfg.eqPreset).putInt(pre+"dspStage3d",cfg.stage3d)
   .putInt(pre+"dspBassDb",cfg.bassDb).putInt(pre+"dspVocalDb",cfg.vocalDb).putInt(pre+"dspAirDb",cfg.airDb)
   .putBoolean(pre+"dspLoudnessNorm",cfg.loudnessNorm)
   .putInt(pre+"dspCrossfeed",cfg.crossfeed).putInt(pre+"dspWarmth",cfg.warmth).putInt(pre+"dspBalance",cfg.balanceSteps)
   .putInt(pre+"dspDeessDb",cfg.deessDb).putBoolean(pre+"dspIspProtect",cfg.ispProtect).putBoolean(pre+"dspLossyAir",cfg.lossyAir)
   .apply();
 }
 public static void resetBitPerfect(Context c){save(c,new Config(0,0,0,0,0,false,0,0,0,0,false,false));}

 private static final class Biquad {
  double b0=1,b1,b2,a1,a2,z1L,z2L,z1R,z2R;boolean active;
  void resetState(){z1L=z2L=z1R=z2R=0;}
  void peaking(int fs,double f0,double q,double db){
   if(Math.abs(db)<0.05 || f0<=10 || f0>=fs*0.46){active=false;return;}
   double A=Math.pow(10.0,db/40.0),w0=2.0*Math.PI*f0/fs,cos=Math.cos(w0),alpha=Math.sin(w0)/(2.0*q);
   double a0=1.0+alpha/A;
   b0=(1.0+alpha*A)/a0;b1=(-2.0*cos)/a0;b2=(1.0-alpha*A)/a0;a1=(-2.0*cos)/a0;a2=(1.0-alpha/A)/a0;active=true;
  }
  void lowShelf(int fs,double f0,double q,double db){
   if(Math.abs(db)<0.05 || f0<=10 || f0>=fs*0.46){active=false;return;}
   double A=Math.pow(10.0,db/40.0),w0=2.0*Math.PI*f0/fs,cos=Math.cos(w0),sin=Math.sin(w0);
   double alpha=sin/(2.0*q),twoSqrtAAlpha=2.0*Math.sqrt(A)*alpha;
   double a0=(A+1.0)+(A-1.0)*cos+twoSqrtAAlpha;
   b0=A*((A+1.0)-(A-1.0)*cos+twoSqrtAAlpha)/a0;
   b1=2.0*A*((A-1.0)-(A+1.0)*cos)/a0;
   b2=A*((A+1.0)-(A-1.0)*cos-twoSqrtAAlpha)/a0;
   a1=-2.0*((A-1.0)+(A+1.0)*cos)/a0;
   a2=((A+1.0)+(A-1.0)*cos-twoSqrtAAlpha)/a0;active=true;
  }
  void highShelf(int fs,double f0,double q,double db){
   if(Math.abs(db)<0.05 || f0<=10 || f0>=fs*0.46){active=false;return;}
   double A=Math.pow(10.0,db/40.0),w0=2.0*Math.PI*f0/fs,cos=Math.cos(w0),sin=Math.sin(w0);
   double alpha=sin/(2.0*q),twoSqrtAAlpha=2.0*Math.sqrt(A)*alpha;
   double a0=(A+1.0)-(A-1.0)*cos+twoSqrtAAlpha;
   b0=A*((A+1.0)+(A-1.0)*cos+twoSqrtAAlpha)/a0;
   b1=-2.0*A*((A-1.0)+(A+1.0)*cos)/a0;
   b2=A*((A+1.0)+(A-1.0)*cos-twoSqrtAAlpha)/a0;
   a1=2.0*((A-1.0)-(A+1.0)*cos)/a0;
   a2=((A+1.0)-(A-1.0)*cos-twoSqrtAAlpha)/a0;active=true;
  }
  double stepL(double x){if(!active)return x;double y=b0*x+z1L;z1L=b1*x-a1*y+z2L;z2L=b2*x-a2*y;return y;}
  double stepR(double x){if(!active)return x;double y=b0*x+z1R;z1R=b1*x-a1*y+z2R;z2R=b2*x-a2*y;return y;}
 }

 public static final class Processor {
  private final Biquad[] bands=new Biquad[9];
  private int configuredRate,configuredEq=-1,configuredBass=999,configuredVocal=999,configuredAir=999,configuredDeess=999;
  private double basePreampDb=0.0,totalPreamp=1.0;
  private double[] haasBuf=new double[1];private int haasLen=1,haasIdx;
  private double sideLowState,midLpState,bassAlpha,airAlpha;
  // BS2B Bauer acoustic crossfeed state (700Hz head-shadow LP + 260us ITD delay line)
  private double[] cfBufL=new double[1],cfBufR=new double[1];private int cfLen=1,cfIdx;
  private double cfLpL,cfLpR,cfAlpha;
  // Analog warmth 15Hz DC blocker state
  private double dcL,dcR,dcAlpha;
  // Lossy air recovery filter states (6-10kHz driver -> gentle harmonic synthesis -> 12kHz+ high-pass)
  private double laHp6L,laHp6R,laLp10L,laLp10R,laHp12L,laHp12R;
  private double laAlpha6,laAlpha10,laAlpha12;
  // Slow-tracking cross-track RMS loudness normalizer (target -15 dBFS, 1.1s RMS integration + 0.35s silky gain glide)
  private double rmsPower=-1.0,normGain=1.0,rmsAlpha=0.00002,gainAlpha=0.00006;

  public Processor(){for(int i=0;i<bands.length;i++)bands[i]=new Biquad();}
  public void reset(){
   for(Biquad b:bands)b.resetState();
   java.util.Arrays.fill(haasBuf,0.0);haasIdx=0;sideLowState=midLpState=0;
   java.util.Arrays.fill(cfBufL,0.0);java.util.Arrays.fill(cfBufR,0.0);cfIdx=0;cfLpL=cfLpR=0;
   dcL=dcR=0;
   laHp6L=laHp6R=laLp10L=laLp10R=laHp12L=laHp12R=0;
   rmsPower=-1.0;normGain=1.0;
  }

  private static double dbToLin(double db){return Math.pow(10.0,db/20.0);}

  private void ensureSetup(int rate,Config cfg){
   if(rate<=0)return;
   if(rate!=configuredRate){
    configuredRate=rate;configuredEq=-1;configuredBass=999;configuredVocal=999;configuredAir=999;configuredDeess=999;
    haasLen=Math.max(1,(int)Math.round(rate*0.00040));
    haasBuf=new double[haasLen];haasIdx=0;sideLowState=midLpState=0;
    cfLen=Math.max(1,(int)Math.round(rate*0.00026));
    cfBufL=new double[cfLen];cfBufR=new double[cfLen];cfIdx=0;cfLpL=cfLpR=0;
    cfAlpha=1.0-Math.exp(-2.0*Math.PI*700.0/rate);
    dcL=dcR=0;
    dcAlpha=1.0-Math.exp(-2.0*Math.PI*15.0/rate);
    laHp6L=laHp6R=laLp10L=laLp10R=laHp12L=laHp12R=0;
    laAlpha6=1.0-Math.exp(-2.0*Math.PI*Math.min(6000.0,rate*0.35)/rate);
    laAlpha10=1.0-Math.exp(-2.0*Math.PI*Math.min(10000.0,rate*0.42)/rate);
    laAlpha12=1.0-Math.exp(-2.0*Math.PI*Math.min(12000.0,rate*0.44)/rate);
    bassAlpha=1.0-Math.exp(-2.0*Math.PI*135.0/rate);
    airAlpha=1.0-Math.exp(-2.0*Math.PI*1400.0/rate);
    rmsAlpha=1.0-Math.exp(-1.0/(rate*1.1));
    gainAlpha=1.0-Math.exp(-1.0/(rate*0.35));
   }
   boolean changed=false;
   if(cfg.eqPreset!=configuredEq){
    configuredEq=cfg.eqPreset;changed=true;
    for(int i=0;i<5;i++){bands[i].active=false;bands[i].resetState();}
    basePreampDb=0.0;
    switch(cfg.eqPreset){
     case 1: // 森海 IE 200 原装套防漏气（补极低频 + 抚平 7.6kHz 细峰）
      bands[0].lowShelf(rate,55,0.707,2.4);
      bands[1].peaking(rate,220,1.25,-1.0);
      bands[2].peaking(rate,2850,1.4,1.2);
      bands[3].peaking(rate,7600,3.4,-3.4);
      bands[4].highShelf(rate,13500,0.707,1.4);
      basePreampDb=-2.5;break;
     case 2: // TRN 美人鱼 圈铁均衡顺滑
      bands[0].peaking(rate,165,1.15,-1.4);
      bands[1].peaking(rate,1200,1.0,1.7);
      bands[2].peaking(rate,2600,1.3,1.0);
      bands[3].peaking(rate,5600,2.8,-2.5);
      bands[4].peaking(rate,8200,3.2,-2.2);
      basePreampDb=-2.0;break;
     case 3: // 摇滚 / 器乐通透
      bands[0].lowShelf(rate,65,0.707,2.0);
      bands[1].peaking(rate,240,1.3,-1.6);
      bands[2].peaking(rate,2850,1.2,1.8);
      bands[3].peaking(rate,5200,1.6,1.1);
      bands[4].highShelf(rate,9500,0.707,1.3);
      basePreampDb=-2.3;break;
     case 4: // 温润流行人声
      bands[0].lowShelf(rate,85,0.707,1.4);
      bands[1].peaking(rate,280,1.3,-0.9);
      bands[2].peaking(rate,1400,1.0,1.6);
      bands[3].peaking(rate,6500,2.4,-1.5);
      bands[4].highShelf(rate,10500,0.707,1.0);
      basePreampDb=-1.9;break;
     case 5: // 森海 IE 200 人声特调
      bands[0].lowShelf(rate,60,0.707,2.2);
      bands[1].peaking(rate,230,1.35,-1.3);
      bands[2].peaking(rate,1550,0.95,2.1);
      bands[3].peaking(rate,7600,3.4,-3.5);
      bands[4].highShelf(rate,12500,0.707,1.8);
      basePreampDb=-2.4;break;
     case 6: // 蓝牙耳机甜美特调
      bands[0].lowShelf(rate,58,0.707,1.3);
      bands[1].peaking(rate,195,1.15,-1.5);
      bands[2].peaking(rate,3150,1.25,1.2);
      bands[3].peaking(rate,6800,2.6,-1.0);
      bands[4].highShelf(rate,11200,0.707,2.0);
      basePreampDb=-2.1;break;
     case 7: // 森海 IE 200 封孔/换套发烧参考（保留饱满原生低频，精准修 1.8k/4.5k/7.6k）
      bands[0].peaking(rate,190,1.3,-1.2);
      bands[1].peaking(rate,1800,1.4,1.3);
      bands[2].peaking(rate,4500,2.0,1.6);
      bands[3].peaking(rate,7650,3.8,-3.8);
      bands[4].highShelf(rate,13000,0.707,1.1);
      basePreampDb=-1.8;break;
     case 8: // TRN 美人鱼 高解析通透（收紧中低频浑浊，提亮极高频泛音，严控 5.6k/8.2k 齿音）
      bands[0].peaking(rate,155,1.1,-2.2);
      bands[1].peaking(rate,1350,1.05,1.4);
      bands[2].peaking(rate,5600,3.0,-2.6);
      bands[3].peaking(rate,8200,3.4,-2.4);
      bands[4].highShelf(rate,12800,0.707,1.9);
      basePreampDb=-2.1;break;
     default:break;
    }
   }
   if(cfg.bassDb!=configuredBass){configuredBass=cfg.bassDb;changed=true;bands[5].lowShelf(rate,62,0.707,cfg.bassDb);}
   if(cfg.vocalDb!=configuredVocal){configuredVocal=cfg.vocalDb;changed=true;bands[6].peaking(rate,1450,1.05,cfg.vocalDb);}
   if(cfg.airDb!=configuredAir){configuredAir=cfg.airDb;changed=true;bands[7].highShelf(rate,11500,0.707,cfg.airDb);}
   if(cfg.deessDb!=configuredDeess){configuredDeess=cfg.deessDb;changed=true;bands[8].peaking(rate,6800,2.6,cfg.deessDb);}
   if(changed){
    double extraHeadroom=Math.max(0,cfg.bassDb)*0.72+Math.max(0,cfg.vocalDb)*0.72+Math.max(0,cfg.airDb)*0.65+Math.max(0,cfg.deessDb)*0.55;
    totalPreamp=dbToLin(basePreampDb-extraHeadroom);
   }
  }

  public void process(float[] buf,int offset,int sampleCount,int channels,int sampleRate,Config cfg){
   process(buf,offset,sampleCount,channels,sampleRate,cfg,false,false);
  }
  public void process(float[] buf,int offset,int sampleCount,int channels,int sampleRate,Config cfg,boolean btAuto){
   process(buf,offset,sampleCount,channels,sampleRate,cfg,btAuto,false);
  }
  public void process(float[] buf,int offset,int sampleCount,int channels,int sampleRate,Config cfg,boolean btAuto,boolean sourceLossless){
   Config eff=(btAuto && (cfg==null || cfg.eqPreset==0))
    ?new Config(6,cfg==null?0:cfg.stage3d,cfg==null?0:cfg.bassDb,cfg==null?0:cfg.vocalDb,cfg==null?0:cfg.airDb,cfg!=null && cfg.loudnessNorm,cfg==null?0:cfg.crossfeed,cfg==null?0:cfg.warmth,cfg==null?0:cfg.balanceSteps,cfg==null?0:cfg.deessDb,cfg!=null && cfg.ispProtect,cfg!=null && cfg.lossyAir)
    :cfg;
   if(eff==null || sampleCount<=0 || channels<=0)return;
   boolean doLossyAir=eff.lossyAir && !sourceLossless && sampleRate>=40000;
   boolean anyWork=btAuto || eff.eqPreset>0 || eff.bassDb!=0 || eff.vocalDb!=0 || eff.airDb!=0 || eff.deessDb!=0
    || eff.crossfeed>0 || eff.stage3d>0 || eff.warmth>0 || eff.balanceSteps!=0 || eff.loudnessNorm || eff.ispProtect || doLossyAir;
   if(!anyWork)return;
   ensureSetup(sampleRate,eff);
   final int frames=sampleCount/channels;
   final boolean doEq=eff.eqPreset>0 || eff.bassDb!=0 || eff.vocalDb!=0 || eff.airDb!=0 || eff.deessDb!=0;
   final boolean doCf=eff.crossfeed>0 && channels>=2;
   final boolean do3d=(eff.stage3d>0 || btAuto) && channels>=2;
   final boolean doWarmth=eff.warmth>0;
   final boolean doBal=eff.balanceSteps!=0 && channels>=2;
   final boolean doNorm=eff.loudnessNorm;
   final boolean doIsp=eff.ispProtect;

   final double ispHeadroom=0.841395; // -1.5 dB True-Peak ISP headroom
   final double cfFeed=eff.crossfeed==2?0.38:0.25;
   final double cfNorm=1.0/(1.0+cfFeed);
   final double cfHfComp=eff.crossfeed==2?0.14:0.09;
   final double width=eff.stage3d==2?1.55:(eff.stage3d==1?1.28:1.14);
   final double haasMix=eff.stage3d==2?0.18:(eff.stage3d==1?0.10:0.05);
   final double trim=eff.stage3d==2?0.88:(eff.stage3d==1?0.94:0.97);
   final double warmK=eff.warmth==2?0.036:0.018;
   final double balAtt=doBal?Math.pow(10.0,-Math.abs(eff.balanceSteps)*0.2/20.0):1.0;
   final boolean balRightAtt=eff.balanceSteps<0;
   final double targetRms=0.178; // -15 dBFS natural headroom target

   for(int f=0;f<frames;f++){
    int idx=offset+f*channels;
    double l=buf[idx],r=channels>=2?buf[idx+1]:l;
    if(doIsp){
     l*=ispHeadroom;r*=ispHeadroom;
    }
    if(doNorm){
     double instPower=0.5*(l*l+r*r);
     if(instPower>0.00015){
      if(rmsPower<0.0)rmsPower=instPower;
      else rmsPower+=rmsAlpha*(instPower-rmsPower);
      double curRms=Math.sqrt(Math.max(1e-6,rmsPower));
      double desired=Math.max(0.45,Math.min(2.15,targetRms/curRms));
      normGain+=gainAlpha*(desired-normGain);
     }
     l*=normGain;r*=normGain;
    }
    if(doEq){
     l*=totalPreamp;r*=totalPreamp;
     for(int b=0;b<bands.length;b++){Biquad q=bands[b];if(q.active){l=q.stepL(l);if(channels>=2)r=q.stepR(r);}}
    }
    if(doLossyAir){
     laHp6L+=laAlpha6*(l-laHp6L);
     double hi6L=l-laHp6L;
     laLp10L+=laAlpha10*(hi6L-laLp10L);
     double exL=laLp10L*Math.abs(laLp10L);
     laHp12L+=laAlpha12*(exL-laHp12L);
     l+=(exL-laHp12L)*0.11;
     if(channels>=2){
      laHp6R+=laAlpha6*(r-laHp6R);
      double hi6R=r-laHp6R;
      laLp10R+=laAlpha10*(hi6R-laLp10R);
      double exR=laLp10R*Math.abs(laLp10R);
      laHp12R+=laAlpha12*(exR-laHp12R);
      r+=(exR-laHp12R)*0.11;
     }
    }
    if(doCf){
     cfLpL+=cfAlpha*(l-cfLpL);
     cfLpR+=cfAlpha*(r-cfLpR);
     double delL=cfBufL[cfIdx],delR=cfBufR[cfIdx];
     cfBufL[cfIdx]=cfLpL;cfBufR[cfIdx]=cfLpR;
     if(++cfIdx>=cfLen)cfIdx=0;
     double nl=(l+cfHfComp*(l-cfLpL)+cfFeed*delR)*cfNorm;
     double nr=(r+cfHfComp*(r-cfLpR)+cfFeed*delL)*cfNorm;
     l=nl;r=nr;
    }
    if(do3d){
     double mid=0.5*(l+r),side=0.5*(l-r);
     sideLowState+=bassAlpha*(side-sideLowState);
     double sideHigh=side-sideLowState;
     midLpState+=airAlpha*(mid-midLpState);
     double midAir=mid-midLpState;
     double delayedAir=haasBuf[haasIdx];
     haasBuf[haasIdx]=midAir;
     if(++haasIdx>=haasLen)haasIdx=0;
     double newSide=sideLowState+sideHigh*width+delayedAir*haasMix;
     l=(mid+newSide)*trim;r=(mid-newSide)*trim;
    }
    if(doWarmth){
     l=l+warmK*(l*l);
     dcL+=dcAlpha*(l-dcL);l-=dcL;
     if(channels>=2){
      r=r+warmK*(r*r);
      dcR+=dcAlpha*(r-dcR);r-=dcR;
     }
    }
    if(doBal){
     if(balRightAtt)r*=balAtt;else l*=balAtt;
    }
    buf[idx]=softCeiling(l,doIsp?0.966:0.95);
    if(channels>=2)buf[idx+1]=softCeiling(r,doIsp?0.966:0.95);
   }
  }

  private static float softCeiling(double x,double knee){
   double a=Math.abs(x);if(a<=knee)return (float)x;
   double margin=0.9999-knee;
   double mapped=knee+margin*(1.0-Math.exp(-(a-knee)/margin));
   return (float)(x<0?-mapped:mapped);
  }
 }
}
