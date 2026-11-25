package cn.pulse.player;
import android.content.*;

/**
 * 精简纯粹版 64-bit 双精度母带音频管线（全部关闭时 100% 零算术源码直通）：
 * 1. 64-bit RBJ 双二阶参量调音预设（涵盖默认直通、森海 IE 200 适配、TRN 美人鱼适配、摇滚器乐通透、温润人声）；
 * 2. 母带级 M/S 空间声场（135Hz 以下低频相位锚定 + 侧向微哈斯空气扩展，不加混响、不糊人声）。
 */
public final class HiFiDsp {
 public static final String[] EQ_NAMES={
  "默认直通（无染色 Bit-Perfect）",
  "森海 IE 200 适配（补极低频 · 柔化 7.6kHz 细峰）",
  "TRN 美人鱼 适配（柔化中高频齿音 · 人声前凸顺滑）",
  "摇滚 / 器乐通透（去中低频闷感 · 鼓点铜管清脆）",
  "温润流行人声（人声饱满贴耳 · 久听不累）"
 };
 public static final String[] STAGE3D_NAMES={
  "关闭（原始立体声结像）",
  "自然开阔（人声居中凝聚 · 横向舞台拉开）",
  "全景声场（宽幅环绕临场感 · 不糊低频）"
 };

 public static final class Config {
  public final int eqPreset,stage3d;
  public Config(int eq,int s3d){
   this.eqPreset=Math.max(0,Math.min(EQ_NAMES.length-1,eq));
   this.stage3d=Math.max(0,Math.min(STAGE3D_NAMES.length-1,s3d));
  }
  public boolean isBitPerfectBypass(){return eqPreset==0 && stage3d==0;}
  public String shortTag(){
   if(isBitPerfectBypass())return "";
   String e=eqPreset==1?"IE200":eqPreset==2?"美人鱼":eqPreset==3?"摇滚通透":eqPreset==4?"温润人声":"";
   String s=stage3d==1?"自然声场":stage3d==2?"全景声场":"";
   return !e.isEmpty() && !s.isEmpty()?e+"+"+s:(e+s);
  }
 }

 public static Config load(Context c){
  SharedPreferences p=c.getSharedPreferences("playback",0);
  return new Config(p.getInt("dspEq",0),p.getInt("dspStage3d",0));
 }
 public static void save(Context c,Config cfg){
  c.getSharedPreferences("playback",0).edit().putInt("dspEq",cfg.eqPreset).putInt("dspStage3d",cfg.stage3d).apply();
 }
 public static void resetBitPerfect(Context c){save(c,new Config(0,0));}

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
  private final Biquad[] bands=new Biquad[5];
  private int configuredRate,configuredEq=-1;private double eqPreamp=1.0;
  private double[] haasBuf=new double[1];private int haasLen=1,haasIdx;private double sideLowState,midLpState,bassAlpha,airAlpha;

  public Processor(){for(int i=0;i<bands.length;i++)bands[i]=new Biquad();}
  public void reset(){
   for(Biquad b:bands)b.resetState();
   java.util.Arrays.fill(haasBuf,0.0);haasIdx=0;sideLowState=midLpState=0;
  }

  private static double dbToLin(double db){return Math.pow(10.0,db/20.0);}

  private void ensureSetup(int rate,int eqPreset){
   if(rate<=0)return;
   if(rate!=configuredRate){
    configuredRate=rate;configuredEq=-1;
    haasLen=Math.max(1,(int)Math.round(rate*0.00040));
    haasBuf=new double[haasLen];haasIdx=0;sideLowState=midLpState=0;
    bassAlpha=1.0-Math.exp(-2.0*Math.PI*135.0/rate);
    airAlpha=1.0-Math.exp(-2.0*Math.PI*1400.0/rate);
   }
   if(eqPreset!=configuredEq){
    configuredEq=eqPreset;
    for(Biquad b:bands){b.active=false;b.resetState();}
    eqPreamp=1.0;
    switch(eqPreset){
     case 1: // 森海 IE 200 适配：补极低频氛围，抚平 7.6kHz 细峰，补极高频空气感
      bands[0].lowShelf(rate,55,0.707,1.8);
      bands[1].peaking(rate,250,1.2,-0.8);
      bands[2].peaking(rate,2400,1.4,1.2);
      bands[3].peaking(rate,7600,3.2,-3.3);
      bands[4].highShelf(rate,13500,0.707,1.2);
      eqPreamp=dbToLin(-2.0);break;
     case 2: // TRN 美人鱼 适配：收紧中低频膨胀，提饱满中频人声，柔化 5.5k/8kHz 刺激齿音峰
      bands[0].peaking(rate,160,1.1,-1.2);
      bands[1].peaking(rate,1150,1.0,1.6);
      bands[2].peaking(rate,2600,1.3,0.9);
      bands[3].peaking(rate,5600,2.8,-2.2);
      bands[4].peaking(rate,8200,3.2,-2.0);
      eqPreamp=dbToLin(-1.8);break;
     case 3: // 摇滚 / 器乐通透
      bands[0].lowShelf(rate,65,0.75,2.0);
      bands[1].peaking(rate,240,1.3,-1.6);
      bands[2].peaking(rate,2850,1.2,1.8);
      bands[3].peaking(rate,5200,1.6,1.1);
      bands[4].highShelf(rate,9500,0.72,1.3);
      eqPreamp=dbToLin(-2.3);break;
     case 4: // 温润流行人声
      bands[0].lowShelf(rate,85,0.71,1.4);
      bands[1].peaking(rate,280,1.3,-0.9);
      bands[2].peaking(rate,1400,1.0,1.6);
      bands[3].peaking(rate,6500,2.4,-1.5);
      bands[4].highShelf(rate,10500,0.72,1.0);
      eqPreamp=dbToLin(-1.9);break;
     default:break;
    }
   }
  }

  public void process(float[] buf,int offset,int sampleCount,int channels,int sampleRate,Config cfg){
   if(cfg==null || cfg.isBitPerfectBypass() || sampleCount<=0 || channels<=0)return;
   ensureSetup(sampleRate,cfg.eqPreset);
   final int frames=sampleCount/channels;
   final boolean doEq=cfg.eqPreset>0,do3d=cfg.stage3d>0 && channels>=2;
   final double width=cfg.stage3d==1?1.28:1.55,haasMix=cfg.stage3d==1?0.10:0.18,trim=cfg.stage3d==1?0.94:0.88;

   for(int f=0;f<frames;f++){
    int idx=offset+f*channels;
    double l=buf[idx],r=channels>=2?buf[idx+1]:l;
    if(doEq){
     l*=eqPreamp;r*=eqPreamp;
     for(int b=0;b<5;b++){Biquad q=bands[b];if(q.active){l=q.stepL(l);if(channels>=2)r=q.stepR(r);}}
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
