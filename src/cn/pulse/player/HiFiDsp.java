package cn.pulse.player;
import android.content.*;
import java.util.Locale;

/**
 * 64-bit 双精度母带音频管线（全部归零关闭时 100% 零算术源码直通）：
 * 1. 64-bit RBJ 双二阶参量调音预设（默认直通、森海 IE 200 适配/人声特调、TRN 美人鱼、摇滚通透、温润流行、蓝牙特调）；
 * 2. 低频下潜（62Hz）、人声贴耳（1.45kHz）、高频空气（11.5kHz）三段 ±6dB 实时微调；
 * 3. 母带级 M/S 空间声场（135Hz 以下低频相位锚定 + 侧向微哈斯空气扩展，不加混响、不糊人声）；
 * 4. 可选慢速跨曲响度均衡（3.5s EBU RMS 平滑追踪，消除 B站/油管/FLAC 切歌忽大忽小，不压缩单曲动态）。
 */
public final class HiFiDsp {
 public static final String[] EQ_NAMES={
  "默认直通（无染色 Bit-Perfect）",
  "森海 IE 200 适配（补极低频 · 抚平 7.6kHz 细峰）",
  "TRN 美人鱼 适配（柔化中高频齿音 · 人声前凸顺滑）",
  "摇滚 / 器乐通透（去中低频闷感 · 鼓点铜管清脆）",
  "温润流行人声（人声饱满贴耳 · 久听不累）",
  "森海 IE 200 人声特调（强化人声密度 · 清甜空气泛音）",
  "蓝牙耳机甜美特调（去闷提亮 · 补偿蓝牙高频空气感）"
 };
 public static final String[] STAGE3D_NAMES={
  "关闭（原始立体声结像）",
  "自然开阔（人声居中凝聚 · 横向舞台拉开）",
  "全景声场（宽幅环绕临场感 · 不糊低频）"
 };

 public static final class Config {
  public final int eqPreset,stage3d,bassDb,vocalDb,airDb;
  public final boolean loudnessNorm;
  public Config(int eq,int s3d){this(eq,s3d,0,0,0,false);}
  public Config(int eq,int s3d,int bassDb,int vocalDb){this(eq,s3d,bassDb,vocalDb,0,false);}
  public Config(int eq,int s3d,int bassDb,int vocalDb,int airDb,boolean loudnessNorm){
   this.eqPreset=Math.max(0,Math.min(EQ_NAMES.length-1,eq));
   this.stage3d=Math.max(0,Math.min(STAGE3D_NAMES.length-1,s3d));
   this.bassDb=Math.max(-6,Math.min(6,bassDb));
   this.vocalDb=Math.max(-6,Math.min(6,vocalDb));
   this.airDb=Math.max(-6,Math.min(6,airDb));
   this.loudnessNorm=loudnessNorm;
  }
  public boolean isBitPerfectBypass(){return eqPreset==0 && stage3d==0 && bassDb==0 && vocalDb==0 && airDb==0 && !loudnessNorm;}
  public String shortTag(){
   if(isBitPerfectBypass())return "";
   StringBuilder b=new StringBuilder();
   if(eqPreset>0)b.append(eqPreset==1?"IE200":eqPreset==2?"美人鱼":eqPreset==3?"摇滚通透":eqPreset==4?"温润人声":eqPreset==5?"IE200人声":"蓝牙特调");
   if(bassDb!=0 || vocalDb!=0 || airDb!=0){if(b.length()>0)b.append('+');b.append("微调");}
   if(stage3d>0){if(b.length()>0)b.append('+');b.append(stage3d==1?"自然声场":"全景声场");}
   if(loudnessNorm){if(b.length()>0)b.append('+');b.append("等响");}
   return b.toString();
  }
  public String compactButtonLabel(){
   if(eqPreset==1)return "音质·IE200";
   if(eqPreset==5)return "音质·人声";
   if(eqPreset==2)return "音质·美人鱼";
   if(eqPreset==6)return "音质·蓝牙";
   if(stage3d>0)return stage3d==1?"自然声场":"全景声场";
   if(!isBitPerfectBypass())return "音质·微调";
   return "音质·直通";
  }
 }

 public static String dbOffsetLabel(int db){return db==0?"0 dB（默认）":String.format(Locale.US,"%+d dB",db);}
 public static Config load(Context c){
  SharedPreferences p=c.getSharedPreferences("playback",0);
  return new Config(p.getInt("dspEq",0),p.getInt("dspStage3d",0),p.getInt("dspBassDb",0),p.getInt("dspVocalDb",0),p.getInt("dspAirDb",0),p.getBoolean("dspLoudnessNorm",false));
 }
 public static void save(Context c,Config cfg){
  c.getSharedPreferences("playback",0).edit()
   .putInt("dspEq",cfg.eqPreset).putInt("dspStage3d",cfg.stage3d)
   .putInt("dspBassDb",cfg.bassDb).putInt("dspVocalDb",cfg.vocalDb).putInt("dspAirDb",cfg.airDb)
   .putBoolean("dspLoudnessNorm",cfg.loudnessNorm).apply();
 }
 public static void resetBitPerfect(Context c){save(c,new Config(0,0,0,0,0,false));}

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
  private final Biquad[] bands=new Biquad[8];
  private int configuredRate,configuredEq=-1,configuredBass=999,configuredVocal=999,configuredAir=999;
  private double basePreampDb=0.0,totalPreamp=1.0;
  private double[] haasBuf=new double[1];private int haasLen=1,haasIdx;
  private double sideLowState,midLpState,bassAlpha,airAlpha;
  // Slow-tracking cross-track RMS loudness normalizer (target -15 dBFS, 1.1s RMS integration + 0.35s silky gain glide)
  private double rmsPower=-1.0,normGain=1.0,rmsAlpha=0.00002,gainAlpha=0.00006;

  public Processor(){for(int i=0;i<bands.length;i++)bands[i]=new Biquad();}
  public void reset(){
   for(Biquad b:bands)b.resetState();
   java.util.Arrays.fill(haasBuf,0.0);haasIdx=0;sideLowState=midLpState=0;
   rmsPower=-1.0;normGain=1.0;
  }

  private static double dbToLin(double db){return Math.pow(10.0,db/20.0);}

  private void ensureSetup(int rate,Config cfg){
   if(rate<=0)return;
   if(rate!=configuredRate){
    configuredRate=rate;configuredEq=-1;configuredBass=999;configuredVocal=999;configuredAir=999;
    haasLen=Math.max(1,(int)Math.round(rate*0.00040));
    haasBuf=new double[haasLen];haasIdx=0;sideLowState=midLpState=0;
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
     case 1: // 森海 IE 200 适配
      bands[0].lowShelf(rate,55,0.707,1.8);
      bands[1].peaking(rate,250,1.2,-0.8);
      bands[2].peaking(rate,2400,1.4,1.2);
      bands[3].peaking(rate,7600,3.2,-3.3);
      bands[4].highShelf(rate,13500,0.707,1.2);
      basePreampDb=-2.0;break;
     case 2: // TRN 美人鱼 适配
      bands[0].peaking(rate,160,1.1,-1.2);
      bands[1].peaking(rate,1150,1.0,1.6);
      bands[2].peaking(rate,2600,1.3,0.9);
      bands[3].peaking(rate,5600,2.8,-2.2);
      bands[4].peaking(rate,8200,3.2,-2.0);
      basePreampDb=-1.8;break;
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
     default:break;
    }
   }
   if(cfg.bassDb!=configuredBass){configuredBass=cfg.bassDb;changed=true;bands[5].lowShelf(rate,62,0.707,cfg.bassDb);}
   if(cfg.vocalDb!=configuredVocal){configuredVocal=cfg.vocalDb;changed=true;bands[6].peaking(rate,1450,1.05,cfg.vocalDb);}
   if(cfg.airDb!=configuredAir){configuredAir=cfg.airDb;changed=true;bands[7].highShelf(rate,11500,0.707,cfg.airDb);}
   if(changed){
    double extraHeadroom=Math.max(0,cfg.bassDb)*0.72+Math.max(0,cfg.vocalDb)*0.72+Math.max(0,cfg.airDb)*0.65;
    totalPreamp=dbToLin(basePreampDb-extraHeadroom);
   }
  }

  public void process(float[] buf,int offset,int sampleCount,int channels,int sampleRate,Config cfg){
   process(buf,offset,sampleCount,channels,sampleRate,cfg,false);
  }
  public void process(float[] buf,int offset,int sampleCount,int channels,int sampleRate,Config cfg,boolean btAuto){
   Config eff=(btAuto && (cfg==null || cfg.eqPreset==0))?new Config(6,cfg==null?0:cfg.stage3d,cfg==null?0:cfg.bassDb,cfg==null?0:cfg.vocalDb,cfg==null?0:cfg.airDb,cfg!=null && cfg.loudnessNorm):cfg;
   if(eff==null || (eff.isBitPerfectBypass() && !btAuto) || sampleCount<=0 || channels<=0)return;
   ensureSetup(sampleRate,eff);
   final int frames=sampleCount/channels;
   final boolean doEq=eff.eqPreset>0 || eff.bassDb!=0 || eff.vocalDb!=0 || eff.airDb!=0;
   final boolean do3d=(eff.stage3d>0 || btAuto) && channels>=2;
   final boolean doNorm=eff.loudnessNorm;
   final double width=eff.stage3d==2?1.55:(eff.stage3d==1?1.28:1.14);
   final double haasMix=eff.stage3d==2?0.18:(eff.stage3d==1?0.10:0.05);
   final double trim=eff.stage3d==2?0.88:(eff.stage3d==1?0.94:0.97);
   final double targetRms=0.178; // -15 dBFS natural headroom target

   for(int f=0;f<frames;f++){
    int idx=offset+f*channels;
    double l=buf[idx],r=channels>=2?buf[idx+1]:l;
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
    buf[idx]=softCeiling(l);
    if(channels>=2)buf[idx+1]=softCeiling(r);
   }
  }

  private static float softCeiling(double x){
   double a=Math.abs(x);if(a<=0.95)return (float)x;
   double mapped=0.95+0.0499*(1.0-Math.exp(-(a-0.95)/0.0499));
   return (float)(x<0?-mapped:mapped);
  }
 }
}
