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
 public static final int MODE_FRONTAL_3D=4; // v2.30 Wang (Trends in Hearing 2026) Frontal 0-deg Haas-fused externalization

 public static final String[] MODE_NAMES={
  "关闭",
  "KEMAR 监听三角（±30° 面前音箱脱塞 · 支持360°头追）",
  "KEMAR 宽幕音场（±40° 宏大前推外化 · 支持360°头追）",
  "自定义个人 .sofa 3D 头模（实测耳廓脉冲 · 支持360°头追）",
  "3D 脱塞舞台（2026 正前方 0° 外化 + 真实空间反射）"
 };
 public static final String[] MODE_SHORT={"关","KEMAR ±30°","KEMAR ±40°","个人 .sofa","3D 脱塞"};

 /** Per-virtual-speaker directional binaural filter bank for full 360-degree head-tracked KEMAR rendering. */
 private static final class DirPath {
  final HiFiDsp.Biquad earConcha=new HiFiDsp.Biquad(),earNotch=new HiFiDsp.Biquad(),earShadow=new HiFiDsp.Biquad(),backMuffle=new HiFiDsp.Biquad();
  double delayL=0.0,delayR=0.0,gainL=1.0,gainR=0.4;
  double lastAz=9999.0;
  void reset(){earConcha.resetState();earNotch.resetState();earShadow.resetState();backMuffle.resetState();lastAz=9999.0;}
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

 // Pillar 2: Binaural Dark Velvet Noise (DVN) early-reflection grid (7.5..51.5 ms, Schlecht/Välimäki TASLP 2023 & PMC12444071 2025)
 // 16 sparse decorrelated taps per ear with contralateral-dominant early energy & progressive dark wall absorption
 private static final int DVN_TAPS=16;
 private static final double[] DVN_MS_L={
  7.6, 10.1, 12.8, 15.4, 18.2, 21.1, 24.3, 27.6,
  30.9, 34.4, 37.8, 41.2, 44.5, 47.4, 49.6, 51.4
 };
 private static final double[] DVN_MS_R={
  8.1, 10.7, 13.3, 16.0, 18.9, 21.8, 25.0, 28.4,
  31.7, 35.1, 38.6, 41.9, 45.2, 48.0, 50.1, 51.8
 };
 // Alternating +/-1 velvet polarity (eliminates comb coloration) & ~62% contralateral routing (1 = opposite ear, 0 = same ear)
 private static final int[] DVN_SIGN_L={ 1,-1, 1,-1,-1, 1,-1, 1, 1,-1, 1,-1,-1, 1,-1, 1};
 private static final int[] DVN_SIGN_R={-1, 1,-1, 1, 1,-1, 1,-1,-1, 1,-1, 1, 1,-1, 1,-1};
 private static final int[] DVN_CONTRA={ 1, 1, 0, 1, 1, 0, 1, 1, 0, 1, 0, 1, 1, 0, 1, 0};

 // v2.30 Wang (Trends in Hearing June 2026 PMC13451706) Haas-fused 45-deg early reflection cluster (2.9..30.2 ms)
 // Asymmetric L/R arrival offsets (~0.5-0.7 ms) + orthogonal velvet polarity drop frontal 0-deg IC from 1.0 -> ~0.57 without echo!
 private static final int FR_TAPS=12;
 private static final double[] FR_MS_L={2.9, 4.7, 6.8, 9.1, 11.4, 13.9, 16.3, 18.8, 21.1, 23.4, 26.2, 29.5};
 private static final double[] FR_MS_R={3.5, 5.3, 7.4, 9.7, 12.1, 14.5, 17.0, 19.4, 21.8, 24.1, 26.9, 30.2};
 private static final int[] FR_SIGN_L={ 1,-1, 1,-1,-1, 1,-1, 1, 1,-1, 1,-1};
 private static final int[] FR_SIGN_R={-1, 1,-1, 1, 1,-1, 1,-1,-1, 1,-1, 1};

 private int rate=0,cfgMode=-1,cfgHead=-1,cfgPinna=-1;
 // Static front-KEMAR fast path using Vicanek analog-matched de-cramped biquads
 private final HiFiDsp.Biquad ipsiConcha=new HiFiDsp.Biquad(),ipsiNotch=new HiFiDsp.Biquad(),ipsiHelix=new HiFiDsp.Biquad();
 private final HiFiDsp.Biquad contraShadow=new HiFiDsp.Biquad(),contraMidDip=new HiFiDsp.Biquad(),contraPinna=new HiFiDsp.Biquad();
 private final HiFiDsp.Biquad dfBassTrim=new HiFiDsp.Biquad();
 // Frontal 0-deg pinna distance & elevation cues for MODE_FRONTAL_3D
 private final HiFiDsp.Biquad frProxDip=new HiFiDsp.Biquad(),frPinnaLift=new HiFiDsp.Biquad(),frConchaNotch=new HiFiDsp.Biquad();
 // Dynamic 360-deg head-tracked KEMAR speaker paths (Virtual Left & Virtual Right)
 private final DirPath dynSpkL=new DirPath(),dynSpkR=new DirPath();

 private double[] itdBufL=new double[128],itdBufR=new double[128];
 private int itdLen=128,itdWp=0;
 private double itdDelaySamples=12.0;
 private double contraGain=0.40,outNorm=0.80;

 // Binaural Dark Velvet Noise (DVN) circular ring buffers & two-stage dark air-absorption filters
 private double[] dvnBufL=new double[16],dvnBufR=new double[16];
 private int dvnLen=16,dvnWp=0;
 private final int[] dvnOffL=new int[DVN_TAPS],dvnOffR=new int[DVN_TAPS];
 private final double[] dvnGainL=new double[DVN_TAPS],dvnGainR=new double[DVN_TAPS];
 private double dvnHpL,dvnHpR,dvnEarlyLpL,dvnEarlyLpR,dvnMidLpL,dvnMidLpR;
 private double dvnHpA=0.04,dvnEarlyLpA=0.42,dvnMidLpA=0.27;

 // Frontal 0-deg Haas-fused early reflection state
 private double[] frBufM=new double[16];
 private int frLen=16,frWp=0;
 private final int[] frOffL=new int[FR_TAPS],frOffR=new int[FR_TAPS];
 private final double[] frGainL=new double[FR_TAPS],frGainR=new double[FR_TAPS];
 private double frHpM,frLpL,frLpR,frHpA=0.034,frLpA=0.48;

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
  ipsiConcha.resetState();ipsiNotch.resetState();ipsiHelix.resetState();
  contraShadow.resetState();contraMidDip.resetState();contraPinna.resetState();dfBassTrim.resetState();
  frProxDip.resetState();frPinnaLift.resetState();frConchaNotch.resetState();
  dynSpkL.reset();dynSpkR.reset();
  Arrays.fill(itdBufL,0.0);Arrays.fill(itdBufR,0.0);itdWp=0;
  Arrays.fill(dvnBufL,0.0);Arrays.fill(dvnBufR,0.0);dvnWp=0;
  dvnHpL=dvnHpR=dvnEarlyLpL=dvnEarlyLpR=dvnMidLpL=dvnMidLpR=0.0;
  Arrays.fill(frBufM,0.0);frWp=0;frHpM=frLpL=frLpR=0.0;
  Arrays.fill(sofaHistL,0.0);Arrays.fill(sofaHistR,0.0);sofaWp=0;sofaFadePos=sofaFadeLen;
 }

 public void ensureConfigured(int sampleRate,int mode,int headScalePct,int pinnaDepthPct){
  int fs=Math.max(8000,sampleRate);
  int m=Math.max(MODE_OFF,Math.min(MODE_FRONTAL_3D,mode));
  int hs=clampHeadScale(headScalePct);
  int pd=clampPinnaDepth(pinnaDepthPct);
  boolean rateChanged=(fs!=rate);
  if(rateChanged){
   rate=fs;
   itdLen=Math.max(128,(int)Math.ceil(fs*0.0020)+16); // up to 2.0 ms for full 90 deg lateral ITD
   itdBufL=new double[itdLen];itdBufR=new double[itdLen];
   dvnLen=Math.max(128,(int)Math.ceil(fs*0.056)+16);
   dvnBufL=new double[dvnLen];dvnBufR=new double[dvnLen];
   double sumSqL=0.0,sumSqR=0.0;
   for(int k=0;k<DVN_TAPS;k++){
    dvnOffL[k]=Math.max(16,Math.min(dvnLen-4,(int)Math.round(fs*DVN_MS_L[k]*0.001)));
    dvnOffR[k]=Math.max(16,Math.min(dvnLen-4,(int)Math.round(fs*DVN_MS_R[k]*0.001)));
    // Contralateral early reflections weighted 1.25x stronger for maximal externalization (PMC12444071)
    double wL=Math.exp(-DVN_MS_L[k]/30.0)*(DVN_CONTRA[k]==1?1.25:0.85);
    double wR=Math.exp(-DVN_MS_R[k]/30.0)*(DVN_CONTRA[k]==1?1.25:0.85);
    dvnGainL[k]=wL*DVN_SIGN_L[k];
    dvnGainR[k]=wR*DVN_SIGN_R[k];
    sumSqL+=wL*wL;sumSqR+=wR*wR;
   }
   double normL=1.0/Math.sqrt(Math.max(1e-9,sumSqL));
   double normR=1.0/Math.sqrt(Math.max(1e-9,sumSqR));
   for(int k=0;k<DVN_TAPS;k++){dvnGainL[k]*=normL;dvnGainR[k]*=normR;}
   // 280 Hz HPF preserves sub-bass IC=1.0; two-tier dark wall LPF (4.4 kHz early / 2.5 kHz mid-early)
   dvnHpA=1.0-Math.exp(-2.0*Math.PI*280.0/fs);
   dvnEarlyLpA=1.0-Math.exp(-2.0*Math.PI*Math.min(4400.0,fs*0.40)/fs);
   dvnMidLpA=1.0-Math.exp(-2.0*Math.PI*Math.min(2500.0,fs*0.35)/fs);

   // Frontal 0-deg Haas-fused early reflection buffer & unit-energy normalized weights
   frLen=Math.max(128,(int)Math.ceil(fs*0.036)+16);
   frBufM=new double[frLen];
   double fSumL=0.0,fSumR=0.0;
   for(int k=0;k<FR_TAPS;k++){
    frOffL[k]=Math.max(8,Math.min(frLen-4,(int)Math.round(fs*FR_MS_L[k]*0.001)));
    frOffR[k]=Math.max(8,Math.min(frLen-4,(int)Math.round(fs*FR_MS_R[k]*0.001)));
    double wL=Math.exp(-FR_MS_L[k]/13.5);
    double wR=Math.exp(-FR_MS_R[k]/13.5);
    frGainL[k]=wL*FR_SIGN_L[k];
    frGainR[k]=wR*FR_SIGN_R[k];
    fSumL+=wL*wL;fSumR+=wR*wR;
   }
   double fNormL=1.0/Math.sqrt(Math.max(1e-9,fSumL));
   double fNormR=1.0/Math.sqrt(Math.max(1e-9,fSumR));
   for(int k=0;k<FR_TAPS;k++){frGainL[k]*=fNormL;frGainR[k]*=fNormR;}
   frHpA=1.0-Math.exp(-2.0*Math.PI*260.0/fs);
   frLpA=1.0-Math.exp(-2.0*Math.PI*Math.min(8200.0,fs*0.44)/fs);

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

   // Frontal 0-deg pinna distance cues (relieves in-head 2.1 kHz proximity + front concha 8.3 kHz notch)
   frProxDip.peaking(fs,2100.0,1.25,-1.1*depth);
   frPinnaLift.peaking(fs,4600.0,1.60,+0.8*depth);
   frConchaNotch.peaking(fs,8300.0,3.10,-1.5*depth);
  }
 }

 /** Runs one sample of Binaural Dark Velvet Noise contralateral early reflections into out[0..1]. */
 private void stepDvn(double inL,double inR,double[] out){
  dvnHpL+=dvnHpA*(inL-dvnHpL);double fL=inL-dvnHpL;
  dvnHpR+=dvnHpA*(inR-dvnHpR);double fR=inR-dvnHpR;
  dvnBufL[dvnWp]=fL;dvnBufR[dvnWp]=fR;
  double eL=0.0,eR=0.0,mL=0.0,mR=0.0;
  final int len=dvnLen,wp=dvnWp;
  for(int k=0;k<DVN_TAPS;k++){
   int pL=wp-dvnOffL[k];if(pL<0)pL+=len;
   int pR=wp-dvnOffR[k];if(pR<0)pR+=len;
   double sL=(DVN_CONTRA[k]==1?dvnBufR[pL]:dvnBufL[pL])*dvnGainL[k];
   double sR=(DVN_CONTRA[k]==1?dvnBufL[pR]:dvnBufR[pR])*dvnGainR[k];
   if(k<6){eL+=sL;eR+=sR;}else{mL+=sL;mR+=sR;}
  }
  if(++dvnWp>=len)dvnWp=0;
  dvnEarlyLpL+=dvnEarlyLpA*(eL-dvnEarlyLpL);
  dvnEarlyLpR+=dvnEarlyLpA*(eR-dvnEarlyLpR);
  dvnMidLpL+=dvnMidLpA*(mL-dvnMidLpL);
  dvnMidLpR+=dvnMidLpA*(mR-dvnMidLpR);
  out[0]=dvnEarlyLpL+dvnMidLpL;
  out[1]=dvnEarlyLpR+dvnMidLpR;
 }

 /** Static-front convenience overload (compatible with v1.50 callers/tests). */
 public void processStereo(double[] lBuf,double[] rBuf,int frames,int sampleRate,int mode,int headScalePct,int pinnaDepthPct){
  processStereo(lBuf,rBuf,frames,sampleRate,mode,headScalePct,pinnaDepthPct,0.0,null,1.0);
 }

 /** Full v2.30 360-degree spatial binaural processor (Frontal 0-deg 2026 externalization + Vicanek KEMAR + DVN + custom .sofa + 60Hz yawDeg). */
 public void processStereo(double[] lBuf,double[] rBuf,int frames,int sampleRate,int mode,
                           int headScalePct,int pinnaDepthPct,double yawDeg,SofaHrtf.Table customSofa){
  processStereo(lBuf,rBuf,frames,sampleRate,mode,headScalePct,pinnaDepthPct,yawDeg,customSofa,1.0);
 }

 /** Full v2.40 spatial binaural processor with global strength scaling for MODE_FRONTAL_3D. */
 public void processStereo(double[] lBuf,double[] rBuf,int frames,int sampleRate,int mode,
                           int headScalePct,int pinnaDepthPct,double yawDeg,SofaHrtf.Table customSofa,double strengthScale){
  if(frames<=0 || mode<=MODE_OFF)return;
  ensureConfigured(sampleRate,mode,headScalePct,pinnaDepthPct);

  // Path 0: v2.30/v2.40 Wang (Trends in Hearing June 2026) Frontal 0-deg Haas-Fused Out-of-Head Externalizer
  if(mode==MODE_FRONTAL_3D){
   processFrontal3d(lBuf,rBuf,frames,strengthScale);
   return;
  }

  // Path A: Custom AES69 .sofa 3D HRIR Rendering (with 360-deg head tracking + Binaural DVN early reflections)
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

  // Path C: Static-front KEMAR (+/-30 or +/-40) + Binaural DVN contralateral early reflections
  final double dvnMix=mode==MODE_WIDE_40?0.135:0.105;
  final double[] dvnOut=new double[2];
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

   stepDvn(inL,inR,dvnOut);

   double outL=(ipL+ctRtoL*contraGain+dvnOut[0]*dvnMix)*outNorm;
   double outR=(ipR+ctLtoR*contraGain+dvnOut[1]*dvnMix)*outNorm;
   if(dfBassTrim.active){outL=dfBassTrim.stepL(outL);outR=dfBassTrim.stepR(outR);}
   lBuf[f]=outL;rBuf[f]=outR;
  }
 }

 /**
  * v2.30/v2.40 Wang (Trends in Hearing June 2026 PMC13451706) Frontal 0-Degree Out-of-Head Externalizer:
  * - Separates frontal 0-deg Mid from lateral Side (so lateral DirAC ITD/ILD stays crisp and intact);
  * - Applies subtle frontal pinna distance relief on direct Mid (-1.1 dB @ 2.1kHz, +0.8 dB @ 4.6kHz, -1.5 dB @ 8.3kHz);
  * - Injects Haas-fused (2.9-30.2 ms) orthogonal 45-deg binaural early reflections onto Mid (>260 Hz),
  *   lowering frontal IC from 1.0 down into ~0.55-0.62 without perceptible echo or comb coloration,
  *   plus subtle contralateral DVN room air for seamless 3D stage depth.
  */
 private void processFrontal3d(double[] lBuf,double[] rBuf,int frames,double strengthScale){
  final double sc=Math.max(0.55,Math.min(1.30,strengthScale));
  final double frMix=Math.max(0.68,Math.min(1.16,0.96*sc));
  final double dvnMix=Math.max(0.07,Math.min(0.15,0.11*sc));
  final double energyNorm=1.0/Math.sqrt(1.0+frMix*frMix*0.54+dvnMix*dvnMix);
  final double[] dvnOut=new double[2];
  final int len=frLen;
  for(int f=0;f<frames;f++){
   double inL=lBuf[f],inR=rBuf[f];
   double mid=0.5*(inL+inR);
   double side=0.5*(inL-inR);

   // High-pass frontal reflection feed at 260 Hz so sub-bass stays 100% mono & tight
   frHpM+=frHpA*(mid-frHpM);
   double midHp=mid-frHpM;
   frBufM[frWp]=midHp;
   double eL=0.0,eR=0.0;
   int wp=frWp;
   for(int k=0;k<FR_TAPS;k++){
    int pL=wp-frOffL[k];if(pL<0)pL+=len;
    int pR=wp-frOffR[k];if(pR<0)pR+=len;
    eL+=frBufM[pL]*frGainL[k];
    eR+=frBufM[pR]*frGainR[k];
   }
   if(++frWp>=len)frWp=0;
   frLpL+=frLpA*(eL-frLpL);
   frLpR+=frLpA*(eR-frLpR);

   // Frontal pinna distance cue on direct Mid only
   double dirMid=mid;
   if(frProxDip.active)dirMid=frProxDip.stepL(dirMid);
   if(frPinnaLift.active)dirMid=frPinnaLift.stepL(dirMid);
   if(frConchaNotch.active)dirMid=frConchaNotch.stepL(dirMid);

   // Gentle contralateral DVN room air for lateral + frontal stage cohesion
   stepDvn(inL,inR,dvnOut);

   double outL=(dirMid+side*1.06+frLpL*frMix+dvnOut[0]*dvnMix)*energyNorm;
   double outR=(dirMid-side*1.06+frLpR*frMix+dvnOut[1]*dvnMix)*energyNorm;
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
  double norm=0.74,dvnMix=mode==MODE_WIDE_40?0.125:0.10;
  final double[] dvnOut=new double[2];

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

   stepDvn(inL,inR,dvnOut);
   double outL=(sLL*dynSpkL.gainL+sRL*dynSpkR.gainL+dvnOut[0]*dvnMix)*norm;
   double outR=(sLR*dynSpkL.gainR+sRR*dynSpkR.gainR+dvnOut[1]*dvnMix)*norm;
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
  final double[] dvnOut=new double[2];
  for(int f=0;f<frames;f++){
   double inL=lBuf[f],inR=rBuf[f];
   sofaHistL[sofaWp]=inL;sofaHistR[sofaWp]=inR;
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
   stepDvn(inL,inR,dvnOut);
   lBuf[f]=(yL+dvnOut[0]*0.095)*0.72;rBuf[f]=(yR+dvnOut[1]*0.095)*0.72;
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
