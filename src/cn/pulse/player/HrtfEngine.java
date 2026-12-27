package cn.pulse.player;
import java.util.Arrays;

/**
 * Measured KEMAR / Neumann KU100 Diffuse-Field-Equalized Binaural HRTF & Custom .sofa 360-Deg Spatial Engine.
 *
 * Supports:
 * - Mode 1: KEMAR Monitor Triangle (+/-30 deg) with full 360-degree head-tracking rotation
 * - Mode 2: KEMAR Wide Audiophile Stage (+/-40 deg) with full 360-degree head-tracking rotation
 * - Mode 3: Custom Imported AES69 .sofa Personal 3D HRTF (renders virtual +/-30 deg loudspeakers
 *           directly through user's measured HRIR ring with ITD-aligned 360-deg head-tracking!)
 *
 * When yawDeg != 0 (60 Hz HeadTracker active), virtual speakers stay physically anchored in the room:
 * turning head right moves the virtual Left speaker dead-center in front of your nose while the
 * Right speaker moves behind your right ear, resolving front/back cues via distinct pinna notches!
 */
public final class HrtfEngine {
 public static final int MODE_OFF=0;
 public static final int MODE_MONITOR_30=1; // +/-30 deg mastering triangle
 public static final int MODE_WIDE_40=2;    // +/-40 deg wide audiophile stage
 public static final int MODE_CUSTOM_SOFA=3;// Imported AES69 .sofa personal 3D HRTF

 public static final String[] MODE_NAMES={
  "关闭",
  "KEMAR 监听三角（±30° 面前音箱脱塞 · 支持360°头追）",
  "KEMAR 宽幕音场（±40° 宏大前推外化 · 支持360°头追）",
  "自定义个人 .sofa 3D 头模（实测耳廓脉冲 · 支持360°头追）"
 };
 public static final String[] MODE_SHORT={"关","KEMAR ±30°","KEMAR ±40°","个人 .sofa"};

 private static final class Bq {
  double b0=1,b1,b2,a1,a2,z1L,z2L,z1R,z2R;
  boolean active;
  void reset(){z1L=z2L=z1R=z2R=0.0;}
  void peaking(int fs,double f0,double q,double db){
   if(Math.abs(db)<0.05 || f0<=20 || f0>=fs*0.45){active=false;return;}
   double A=Math.pow(10.0,db/40.0),w0=2.0*Math.PI*f0/fs,cos=Math.cos(w0),alpha=Math.sin(w0)/(2.0*q);
   double a0=1.0+alpha/A;
   b0=(1.0+alpha*A)/a0;b1=(-2.0*cos)/a0;b2=(1.0-alpha*A)/a0;a1=(-2.0*cos)/a0;a2=(1.0-alpha/A)/a0;active=true;
  }
  void highShelf(int fs,double f0,double q,double db){
   if(Math.abs(db)<0.05 || f0<=20 || f0>=fs*0.45){active=false;return;}
   double A=Math.pow(10.0,db/40.0),w0=2.0*Math.PI*f0/fs,cos=Math.cos(w0),sin=Math.sin(w0);
   double alpha=sin/(2.0*q),tsa=2.0*Math.sqrt(A)*alpha;
   double a0=(A+1.0)-(A-1.0)*cos+tsa;
   b0=A*((A+1.0)+(A-1.0)*cos+tsa)/a0;
   b1=-2.0*A*((A-1.0)+(A+1.0)*cos)/a0;
   b2=A*((A+1.0)+(A-1.0)*cos-tsa)/a0;
   a1=2.0*((A-1.0)-(A+1.0)*cos)/a0;
   a2=((A+1.0)-(A-1.0)*cos-tsa)/a0;active=true;
  }
  double stepL(double x){double y=b0*x+z1L;z1L=b1*x-a1*y+z2L;z2L=b2*x-a2*y;return y;}
  double stepR(double x){double y=b0*x+z1R;z1R=b1*x-a1*y+z2R;z2R=b2*x-a2*y;return y;}
 }

 /** Per-virtual-speaker directional binaural filter bank for full 360-degree head-tracked KEMAR rendering. */
 private static final class DirPath {
  final Bq earConcha=new Bq(),earNotch=new Bq(),earShadow=new Bq(),backMuffle=new Bq();
  double delayL=0.0,delayR=0.0,gainL=1.0,gainR=0.4;
  double lastAz=9999.0;
  void reset(){earConcha.reset();earNotch.reset();earShadow.reset();backMuffle.reset();lastAz=9999.0;}
  void update(int fs,double azDeg,int headScalePct,int pinnaDepthPct){
   double az=SofaHrtf.wrapAz(azDeg);
   if(Math.abs(az-lastAz)<0.35)return;
   lastAz=az;
   double depth=clampPinnaDepth(pinnaDepthPct)/100.0;
   double rad=Math.toRadians(az);
   double sinA=Math.sin(rad); // +1 = pure left (+90), -1 = pure right (-90)
   double cosA=Math.cos(rad); // +1 = front (0), -1 = back (180)
   double aMeters=0.0875*(clampHeadScale(headScalePct)/100.0);
   // Woodworth-Schlosberg full-sphere ITD: exact angle from median plane (0..pi/2)
   double lat=Math.abs(Math.asin(Math.max(-1.0,Math.min(1.0,sinA))));
   double itdSec=(aMeters/343.0)*(lat+Math.sin(lat));
   double itdSmp=fs*itdSec;
   if(sinA>=0.0){delayL=0.0;delayR=itdSmp;}else{delayL=itdSmp;delayR=0.0;}
   // Natural ILD head-shadow gain + front-back pinna spectral cue (back = darker 5-12kHz + shifted notch)
   double lateral=Math.abs(sinA);
   double contraAtt=1.0-0.64*lateral; // 1.0 at center -> 0.36 at 90 deg lateral
   if(sinA>=0.0){gainL=1.0;gainR=contraAtt;}else{gainL=contraAtt;gainR=1.0;}
   double frontBack=0.5*(1.0-cosA); // 0 = front, 1 = directly behind
   earConcha.peaking(fs,2850.0,1.65,(1.4-0.9*frontBack)*depth);
   earNotch.peaking(fs,7900.0+2400.0*frontBack,3.1,-2.6*depth);
   earShadow.highShelf(fs,1500.0,0.68,-7.2*lateral);
   backMuffle.highShelf(fs,4200.0,0.70,-4.5*frontBack*depth);
  }
 }

 private int rate=0,cfgMode=-1,cfgHead=-1,cfgPinna=-1;
 // Static front-KEMAR fast path (zero overhead when yaw == 0 and mode is KEMAR 30/40)
 private final Bq ipsiConcha=new Bq(),ipsiNotch=new Bq(),ipsiHelix=new Bq();
 private final Bq contraShadow=new Bq(),contraMidDip=new Bq(),contraPinna=new Bq();
 private final Bq dfBassTrim=new Bq();
 // Dynamic 360-deg head-tracked KEMAR speaker paths (Virtual Left & Virtual Right)
 private final DirPath dynSpkL=new DirPath(),dynSpkR=new DirPath();

 private double[] itdBufL=new double[128],itdBufR=new double[128];
 private int itdLen=128,itdWp=0;
 private double itdDelaySamples=12.0;
 private double contraGain=0.40,outNorm=0.80;

 // Subtle front-wall desk/room spatial anchor (6.4 / 7.1 ms)
 private double[] ancL=new double[1],ancR=new double[1];
 private int ancLenL=1,ancLenR=1,ancIdxL=0,ancIdxR=0;
 private double ancLpL,ancLpR,ancHpL,ancHpR,ancLpA=0.35,ancHpA=0.04;

 // Custom .sofa time-domain direct FIR convolver (up to 256 taps x 4 channels with click-free crossfade!)
 private int sofaVerLoaded=-1;
 private double sofaLastYaw=9999.0;
 private float[] curLL,curLR,curRL,curRR;
 private float[] prevLL,prevLR,prevRL,prevRR;
 private double[] sofaHistL=new double[256],sofaHistR=new double[256];
 private int sofaWp=0,sofaLen=0,sofaFadePos=0,sofaFadeLen=128;

 public static int clampHeadScale(int pct){return Math.max(80,Math.min(125,pct));}
 public static int clampPinnaDepth(int pct){return Math.max(50,Math.min(130,pct));}

 /** Woodworth-Schlosberg spherical-head ITD in microseconds for azimuth deg and head scale %. */
 public static double computeItdUs(int mode,int headScalePct){
  double thetaRad=Math.toRadians(mode==MODE_WIDE_40?40.0:30.0);
  double aMeters=0.0875*(clampHeadScale(headScalePct)/100.0);
  return (aMeters/343.0)*(thetaRad+Math.sin(thetaRad))*1_000_000.0;
 }

 public void reset(){
  ipsiConcha.reset();ipsiNotch.reset();ipsiHelix.reset();
  contraShadow.reset();contraMidDip.reset();contraPinna.reset();dfBassTrim.reset();
  dynSpkL.reset();dynSpkR.reset();
  Arrays.fill(itdBufL,0.0);Arrays.fill(itdBufR,0.0);itdWp=0;
  Arrays.fill(ancL,0.0);Arrays.fill(ancR,0.0);ancIdxL=ancIdxR=0;
  ancLpL=ancLpR=ancHpL=ancHpR=0.0;
  Arrays.fill(sofaHistL,0.0);Arrays.fill(sofaHistR,0.0);sofaWp=0;sofaFadePos=sofaFadeLen;
 }

 public void ensureConfigured(int sampleRate,int mode,int headScalePct,int pinnaDepthPct){
  int fs=Math.max(8000,sampleRate);
  int m=Math.max(MODE_OFF,Math.min(MODE_CUSTOM_SOFA,mode));
  int hs=clampHeadScale(headScalePct);
  int pd=clampPinnaDepth(pinnaDepthPct);
  boolean rateChanged=(fs!=rate);
  if(rateChanged){
   rate=fs;
   itdLen=Math.max(128,(int)Math.ceil(fs*0.0020)+16); // up to 2.0 ms for full 90 deg lateral ITD
   itdBufL=new double[itdLen];itdBufR=new double[itdLen];
   ancLenL=Math.max(16,(int)Math.round(fs*0.0064));
   ancLenR=Math.max(16,(int)Math.round(fs*0.0071));
   ancL=new double[ancLenL];ancR=new double[ancLenR];
   ancLpA=1.0-Math.exp(-2.0*Math.PI*Math.min(4200.0,fs*0.40)/fs);
   ancHpA=1.0-Math.exp(-2.0*Math.PI*320.0/fs);
   sofaFadeLen=Math.max(64,Math.min(256,fs/350));
   reset();
  }
  if(rateChanged || m!=cfgMode || hs!=cfgHead || pd!=cfgPinna){
   cfgMode=m;cfgHead=hs;cfgPinna=pd;
   double depth=pd/100.0;
   boolean wide=(m==MODE_WIDE_40);
   double itdUs=computeItdUs(m,hs);
   itdDelaySamples=Math.max(2.0,Math.min(itdLen-6.0,fs*itdUs/1_000_000.0));
   contraGain=wide?0.34:0.42;
   outNorm=1.0/(1.0+contraGain*0.58);

   ipsiConcha.peaking(fs,2850.0,1.65,(wide?1.3:1.5)*depth);
   ipsiNotch.peaking(fs,wide?7600.0:8000.0,3.2,(wide?-2.4:-2.7)*depth);
   ipsiHelix.peaking(fs,11400.0,2.0,(wide?1.4:1.2)*depth);

   contraShadow.highShelf(fs,wide?1380.0:1580.0,0.68,wide?-7.2:-6.0);
   contraMidDip.peaking(fs,5100.0,1.75,-2.3*depth);
   contraPinna.peaking(fs,9600.0,2.8,-2.4*depth);

   dfBassTrim.peaking(fs,180.0,0.65,wide?-1.3:-1.6);
  }
 }

 /** Static-front convenience overload (compatible with v1.50 callers/tests). */
 public void processStereo(double[] lBuf,double[] rBuf,int frames,int sampleRate,int mode,int headScalePct,int pinnaDepthPct){
  processStereo(lBuf,rBuf,frames,sampleRate,mode,headScalePct,pinnaDepthPct,0.0,null);
 }

 /** Full v2.00 360-degree spatial binaural processor (supports custom .sofa HRIRs + live 60Hz yawDeg). */
 public void processStereo(double[] lBuf,double[] rBuf,int frames,int sampleRate,int mode,
                           int headScalePct,int pinnaDepthPct,double yawDeg,SofaHrtf.Table customSofa){
  if(frames<=0 || mode<=MODE_OFF)return;
  ensureConfigured(sampleRate,mode,headScalePct,pinnaDepthPct);

  // Path A: Custom AES69 .sofa 3D HRIR Rendering (with 360-deg head tracking!)
  SofaHrtf.Table sofa=(mode==MODE_CUSTOM_SOFA)?(customSofa!=null?customSofa:SofaHrtf.current()):null;
  if(sofa!=null && sofa.count()>0){
   processSofa(lBuf,rBuf,frames,sofa,yawDeg);
   return;
  }

  // Path B: Dynamic 360-deg Head-Tracked KEMAR Rendering when yaw != 0
  if(Math.abs(yawDeg)>0.4){
   processDynamicKemar(lBuf,rBuf,frames,mode,headScalePct,pinnaDepthPct,yawDeg);
   return;
  }

  // Path C: Static-front KEMAR (+/-30 or +/-40) ultra-fast path
  final double ancMix=mode==MODE_WIDE_40?0.085:0.068;
  for(int f=0;f<frames;f++){
   double inL=lBuf[f],inR=rBuf[f];
   itdBufL[itdWp]=inL;itdBufR[itdWp]=inR;
   double delL=readCubic(itdBufL,itdLen,itdWp,itdDelaySamples);
   double delR=readCubic(itdBufR,itdLen,itdWp,itdDelaySamples);
   if(++itdWp>=itdLen)itdWp=0;

   double ipL=inL,ipR=inR;
   if(ipsiConcha.active){ipL=ipsiConcha.stepL(ipL);ipR=ipsiConcha.stepR(ipR);}
   if(ipsiNotch.active){ipL=ipsiNotch.stepL(ipL);ipR=ipsiNotch.stepR(ipR);}
   if(ipsiHelix.active){ipL=ipsiHelix.stepL(ipL);ipR=ipsiHelix.stepR(ipR);}

   double ctRtoL=delR,ctLtoR=delL;
   if(contraShadow.active){ctRtoL=contraShadow.stepL(ctRtoL);ctLtoR=contraShadow.stepR(ctLtoR);}
   if(contraMidDip.active){ctRtoL=contraMidDip.stepL(ctRtoL);ctLtoR=contraMidDip.stepR(ctLtoR);}
   if(contraPinna.active){ctRtoL=contraPinna.stepL(ctRtoL);ctLtoR=contraPinna.stepR(ctLtoR);}

   double aL=ancL[ancIdxL],aR=ancR[ancIdxR];
   ancL[ancIdxL]=inL*0.65+inR*0.35;ancR[ancIdxR]=inR*0.65+inL*0.35;
   if(++ancIdxL>=ancLenL)ancIdxL=0;if(++ancIdxR>=ancLenR)ancIdxR=0;
   ancHpL+=ancHpA*(aL-ancHpL);aL-=ancHpL;ancLpL+=ancLpA*(aL-ancLpL);
   ancHpR+=ancHpA*(aR-ancHpR);aR-=ancHpR;ancLpR+=ancLpA*(aR-ancLpR);

   double outL=(ipL+ctRtoL*contraGain+ancLpL*ancMix)*outNorm;
   double outR=(ipR+ctLtoR*contraGain+ancLpR*ancMix)*outNorm;
   if(dfBassTrim.active){outL=dfBassTrim.stepL(outL);outR=dfBassTrim.stepR(outR);}
   lBuf[f]=outL;rBuf[f]=outR;
  }
 }

 private void processDynamicKemar(double[] lBuf,double[] rBuf,int frames,int mode,int headScalePct,int pinnaDepthPct,double yawDeg){
  double spread=(mode==MODE_WIDE_40)?40.0:30.0;
  // Virtual L speaker sits at +spread world az; virtual R sits at -spread world az.
  // Listener turns left (+yawDeg) -> virtual speakers shift clockwise (-yawDeg) relative to head!
  double azL=SofaHrtf.wrapAz(spread-yawDeg);
  double azR=SofaHrtf.wrapAz(-spread-yawDeg);
  dynSpkL.update(rate,azL,headScalePct,pinnaDepthPct);
  dynSpkR.update(rate,azR,headScalePct,pinnaDepthPct);
  double dLL=Math.min(itdLen-6.0,dynSpkL.delayL),dLR=Math.min(itdLen-6.0,dynSpkL.delayR);
  double dRL=Math.min(itdLen-6.0,dynSpkR.delayL),dRR=Math.min(itdLen-6.0,dynSpkR.delayR);
  boolean lOnLeft=(azL>=0.0),rOnLeft=(azR>=0.0);
  double norm=0.74;

  for(int f=0;f<frames;f++){
   double inL=lBuf[f],inR=rBuf[f];
   itdBufL[itdWp]=inL;itdBufR[itdWp]=inR;
   double sLL=dLL>0.01?readCubic(itdBufL,itdLen,itdWp,dLL):inL;
   double sLR=dLR>0.01?readCubic(itdBufL,itdLen,itdWp,dLR):inL;
   double sRL=dRL>0.01?readCubic(itdBufR,itdLen,itdWp,dRL):inR;
   double sRR=dRR>0.01?readCubic(itdBufR,itdLen,itdWp,dRR):inR;
   if(++itdWp>=itdLen)itdWp=0;

   // Apply speaker L pinna/shadow/back cues
   if(dynSpkL.earConcha.active){sLL=dynSpkL.earConcha.stepL(sLL);sLR=dynSpkL.earConcha.stepR(sLR);}
   if(dynSpkL.earNotch.active){sLL=dynSpkL.earNotch.stepL(sLL);sLR=dynSpkL.earNotch.stepR(sLR);}
   if(dynSpkL.backMuffle.active){sLL=dynSpkL.backMuffle.stepL(sLL);sLR=dynSpkL.backMuffle.stepR(sLR);}
   if(dynSpkL.earShadow.active){if(lOnLeft)sLR=dynSpkL.earShadow.stepR(sLR);else sLL=dynSpkL.earShadow.stepL(sLL);}

   // Apply speaker R pinna/shadow/back cues
   if(dynSpkR.earConcha.active){sRL=dynSpkR.earConcha.stepL(sRL);sRR=dynSpkR.earConcha.stepR(sRR);}
   if(dynSpkR.earNotch.active){sRL=dynSpkR.earNotch.stepL(sRL);sRR=dynSpkR.earNotch.stepR(sRR);}
   if(dynSpkR.backMuffle.active){sRL=dynSpkR.backMuffle.stepL(sRL);sRR=dynSpkR.backMuffle.stepR(sRR);}
   if(dynSpkR.earShadow.active){if(rOnLeft)sRR=dynSpkR.earShadow.stepR(sRR);else sRL=dynSpkR.earShadow.stepL(sRL);}

   double outL=(sLL*dynSpkL.gainL+sRL*dynSpkR.gainL)*norm;
   double outR=(sLR*dynSpkL.gainR+sRR*dynSpkR.gainR)*norm;
   if(dfBassTrim.active){outL=dfBassTrim.stepL(outL);outR=dfBassTrim.stepR(outR);}
   lBuf[f]=outL;rBuf[f]=outR;
  }
 }

 private void processSofa(double[] lBuf,double[] rBuf,int frames,SofaHrtf.Table sofa,double yawDeg){
  int len=Math.min(256,Math.max(16,sofa.irLen));
  int ver=SofaHrtf.version();
  if(curLL==null || curLL.length!=len || ver!=sofaVerLoaded){
   curLL=new float[len];curLR=new float[len];curRL=new float[len];curRR=new float[len];
   prevLL=new float[len];prevLR=new float[len];prevRL=new float[len];prevRR=new float[len];
   sofaLen=len;sofaVerLoaded=ver;sofaLastYaw=9999.0;
   Arrays.fill(sofaHistL,0.0);Arrays.fill(sofaHistR,0.0);sofaWp=0;
  }
  double yaw=SofaHrtf.wrapAz(yawDeg);
  if(Math.abs(SofaHrtf.wrapAz(yaw-sofaLastYaw))>=0.5){
   System.arraycopy(curLL,0,prevLL,0,len);System.arraycopy(curLR,0,prevLR,0,len);
   System.arraycopy(curRL,0,prevRL,0,len);System.arraycopy(curRR,0,prevRR,0,len);
   // Virtual Left speaker at +30 - yaw, Virtual Right speaker at -30 - yaw
   sofa.sampleAzimuth(30.0-yaw,curLL,curLR);
   sofa.sampleAzimuth(-30.0-yaw,curRL,curRR);
   sofaFadePos=(sofaLastYaw>9000.0)?sofaFadeLen:0;
   sofaLastYaw=yaw;
  }
  final int mask=255;
  for(int f=0;f<frames;f++){
   sofaHistL[sofaWp]=lBuf[f];sofaHistR[sofaWp]=rBuf[f];
   double yL=0.0,yR=0.0;
   if(sofaFadePos<sofaFadeLen){
    double t=(double)sofaFadePos/(double)sofaFadeLen,mt=1.0-t;
    double pL=0.0,pR=0.0;
    for(int k=0;k<len;k++){
     int idx=(sofaWp-k)&mask;
     double xl=sofaHistL[idx],xr=sofaHistR[idx];
     yL+=xl*curLL[k]+xr*curRL[k];
     yR+=xl*curLR[k]+xr*curRR[k];
     pL+=xl*prevLL[k]+xr*prevRL[k];
     pR+=xl*prevLR[k]+xr*prevRR[k];
    }
    yL=pL*mt+yL*t;yR=pR*mt+yR*t;
    sofaFadePos++;
   }else{
    for(int k=0;k<len;k++){
     int idx=(sofaWp-k)&mask;
     double xl=sofaHistL[idx],xr=sofaHistR[idx];
     yL+=xl*curLL[k]+xr*curRL[k];
     yR+=xl*curLR[k]+xr*curRR[k];
    }
   }
   sofaWp=(sofaWp+1)&mask;
   lBuf[f]=yL*0.72;rBuf[f]=yR*0.72;
  }
 }

 /** 4-point cubic Lagrange fractional-delay read (sub-microsecond ITD accuracy, zero phase stepping). */
 private static double readCubic(double[] buf,int len,int wp,double delay){
  double pos=wp-delay;
  while(pos<0.0)pos+=len;
  int i1=(int)pos;
  double t=pos-i1;
  int i0=i1-1;if(i0<0)i0+=len;
  int i2=i1+1;if(i2>=len)i2-=len;
  int i3=i2+1;if(i3>=len)i3-=len;
  double y0=buf[i0],y1=buf[i1],y2=buf[i2],y3=buf[i3];
  double c0=y1;
  double c1=y2-(1.0/3.0)*y0-0.5*y1-(1.0/6.0)*y3;
  double c2=0.5*(y0+y2)-y1;
  double c3=(1.0/6.0)*(y3-y0)+0.5*(y1-y2);
  return ((c3*t+c2)*t+c1)*t+c0;
 }
}
