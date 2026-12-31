package cn.pulse.player;
import java.util.Arrays;

/**
 * Real-Time Zero-MB Physics Stem Mixer (STFT Median-Filter HPSS + Inter-Channel Spectral Vocal Separator).
 * Separates any stereo music live into 4 independent physics controls:
 * - Vocal / Center-Lead (-12 .. +6 dB)
 * - Harmonic / Strings / Piano (-12 .. +6 dB)
 * - Percussive / Drums / Pluck (-12 .. +6 dB)
 * - Backing Stereo Width (0 .. 100%, widens non-vocal accompaniment to clear center space)
 * Delegates to pure-C JNI engine (jni/gmusic_hpss.h) on Android, with bit-compatible Java fallback for JVM tests.
 */
public final class StemMixerEngine {
 public static final int PRESET_OFF=0;
 public static final int PRESET_INSTRUMENTAL=1; // Vocal -12 dB (instant backing/instrumental!)
 public static final int PRESET_VOCAL_UNVEIL=2; // Vocal +2.5 dB + Backing Width 65%
 public static final int PRESET_STUDY_SOFT_DRUMS=3; // Percussive -5 dB + Harmonic +1.5 dB
 public static final int PRESET_PUNCHY_DRUMS=4; // Percussive +3.5 dB
 public static final int PRESET_CUSTOM=5;

 public static final String[] PRESET_NAMES={
  "关闭（零损耗旁路）",
  "一键伴奏 / 纯音乐（人声 -12 dB）",
  "人声浮雕防闷（人声 +2.5 dB · 伴奏外扩）",
  "学习柔化鼓点（打击 -5 dB · 弦乐钢琴 +1.5 dB）",
  "极速瞬态鼓点（打击乐 +3.5 dB）",
  "自定义四轨微调"
 };
 public static final String[] PRESET_SHORT={"关","伴奏模式","人声浮雕","柔化鼓点","瞬态鼓点","自定义分轨"};

 /** Returns {vocalDbX10, harmDbX10, percDbX10, backWidthPct} for a named preset. */
 public static int[] presetParams(int preset){
  switch(preset){
   case PRESET_INSTRUMENTAL:     return new int[]{-120,   0,   0,  20};
   case PRESET_VOCAL_UNVEIL:     return new int[]{ +25, -10,   0,  65};
   case PRESET_STUDY_SOFT_DRUMS: return new int[]{   0, +15, -50,  15};
   case PRESET_PUNCHY_DRUMS:     return new int[]{   0,   0, +35,  10};
   default:                      return new int[]{   0,   0,   0,   0};
  }
 }

 public static final int PAE_OFF=0,PAE_NATURAL=1,PAE_IMMERSIVE=2;
 public static final String[] PAE_SHORT={"关","自然厅堂","全景氛围"};
 public static final String[] PAE_NAMES={
  "关闭（原始立体声）",
  "自然环境分离（保留直达结像 · 轻提真实录音厅堂感）",
  "全景沉浸氛围（直达声零模糊 · 真实环境声 360° 包围）"
 };

 public static final int LATENCY_FRAMES=2048; // 4-hop median lookahead (1024) + 1024-pt STFT COLA window

 public static boolean isActive(int vocalDbX10,int harmDbX10,int percDbX10,int backWidthPct){
  return vocalDbX10!=0 || harmDbX10!=0 || percDbX10!=0 || backWidthPct>0;
 }
 public static boolean isActive(int vocalDbX10,int harmDbX10,int percDbX10,int backWidthPct,int paeMode){
  return isActive(vocalDbX10,harmDbX10,percDbX10,backWidthPct) || paeMode>PAE_OFF;
 }
 public static boolean isActive(int vocalDbX10,int harmDbX10,int percDbX10,int backWidthPct,
                                int paeMode,boolean veilMode,boolean dirac3d,boolean bweMode){
  return isActive(vocalDbX10,harmDbX10,percDbX10,backWidthPct,paeMode) || veilMode || dirac3d || bweMode;
 }
 public static boolean isActive(int vocalDbX10,int harmDbX10,int percDbX10,int backWidthPct,
                                int paeMode,float veilAmt,float dirac3dAmt,float bweAmt,
                                float sootheAmt,float derevAmt,float subAlignAmt){
  return isActive(vocalDbX10,harmDbX10,percDbX10,backWidthPct,paeMode)
   || veilAmt>0.001f || dirac3dAmt>0.001f || bweAmt>0.001f
   || sootheAmt>0.001f || derevAmt>0.001f || subAlignAmt>0.001f;
 }

 private static native long nativeCreate(int sampleRate);
 private static native void nativeReset(long handle);
 private static native void nativeDestroy(long handle);
 private static native void nativeProcess(long handle,double[] l,double[] r,int frames,
                                          float gVocal,float gHarm,float gPerc,float backWidth,
                                          float paeAmt,float veilAmt,float dirac3dAmt,float bweAmt,
                                          float sootheAmt,float derevAmt,float subAlignAmt);

 private long nativeHandle;
 private int rate;

 // Pure-Java fallback state (used only when native library is not loaded, e.g. Host JVM tests)
 private static final int N=1024,HOP=256,BINS=513,TIME=9,HALF_T=4,BARKS=24;
 private static final float[] BARK_EDGE={
  0f,100f,200f,300f,400f,510f,630f,770f,
  920f,1080f,1270f,1480f,1720f,2000f,2320f,2700f,
  3150f,3700f,4400f,5300f,6400f,7700f,9500f,12000f,16000f
 };
 private static final float[] BARK_FC={
  50f,150f,250f,350f,455f,570f,700f,845f,
  1000f,1175f,1375f,1600f,1860f,2160f,2510f,2925f,
  3425f,4050f,4850f,5850f,7050f,8600f,10750f,14000f
 };
 private static final float[] BARK_LTAS={
  1.2f,1.5f,1.0f,0.4f,0.1f,0.0f,0.0f,0.0f,
  0.0f,-0.2f,-0.4f,-0.6f,-0.8f,-1.0f,-1.2f,-1.4f,
  -1.6f,-1.9f,-2.2f,-2.6f,-3.1f,-3.7f,-4.4f,-5.2f
 };
 private static final float[][] BARK_SPREAD=new float[BARKS][BARKS];
 private static final int[] BIT_REV=new int[N];
 private static final float[] COS_T=new float[N/2],SIN_T=new float[N/2],WIN=new float[N];
 static {
  for(int i=0;i<N;i++){
   BIT_REV[i]=Integer.reverse(i)>>>22;
   WIN[i]=(float)Math.sqrt(0.5*(1.0-Math.cos(2.0*Math.PI*i/N)));
  }
  for(int i=0;i<N/2;i++){
   double a=-2.0*Math.PI*i/N;
   COS_T[i]=(float)Math.cos(a);SIN_T[i]=(float)Math.sin(a);
  }
  for(int b=0;b<BARKS;b++){
   for(int j=0;j<BARKS;j++){
    if(b==j)BARK_SPREAD[b][j]=0f;
    else if(b>j)BARK_SPREAD[b][j]=(float)Math.pow(10.0,(-6.5*(b-j))/10.0);
    else BARK_SPREAD[b][j]=(float)Math.pow(10.0,(-22.0*(j-b))/10.0);
   }
  }
 }
 private int inFill,outRead=HOP,ringPos;
 private float[] inL,inR,synL,synR,readyL,readyR,fftRe,fftIm,oLRe,oLIm,oRRe,oRIm;
 private float[] paePL,paePR,paeCr,paeCi;
 private float[][] stLRe,stLIm,stRRe,stRIm,mag;
 // v2.30 Engine 1 (Bark Veil-Lifter + LTAS)
 private int[] binBark,binB0,binB1;
 private float[] binBw,barkFast,barkLtas,barkGainDb,barkPrevMag;
 private float barkPercEma;
 private int barkActiveHops;
 // v2.30 Engine 3 (Harmonic + Transient BWE)
 private float[] bwePrevLr,bwePrevLi,bwePrevRr,bwePrevRi,bweSynLr,bweSynLi,bweSynRr,bweSynRi,bwePrevMag;
 private float bweESrc,bweEHf,bweFluxAvg;
 private int bweRng=0x51a7c3d9;
 // v2.40 Engine 7 (513-Bin Soothe2-Class Resonance Melter) & Engine 8 (STFT Blind Dereverb)
 private float[] sootheDb,drvLate,drvGain;
 private float[][] drvPwr;
 private int drvPos;

 private static float clampf(float v,float lo,float hi){return v<lo?lo:(v>hi?hi:v);}
 private static float pwrToDb(float p){return (float)(10.0*Math.log10(Math.max(p,1e-18f)));}
 private static float dbToLin(float db){return (float)Math.pow(10.0,db/20.0);}
 private float randPm1(){
  int x=bweRng;x^=(x<<13);x^=(x>>>17);x^=(x<<5);bweRng=x;
  return ((x&0x00ffffff)*(1f/8388608f))-1f;
 }

 private void initBarkMap(int fs){
  float binHz=(float)fs/N;
  for(int k=0;k<BINS;k++){
   float f=k*binHz;
   int b=BARKS-1;
   for(int i=0;i<BARKS;i++){if(f<BARK_EDGE[i+1]){b=i;break;}}
   binBark[k]=b;
   if(f<=BARK_FC[0]){binB0[k]=0;binB1[k]=0;binBw[k]=0f;}
   else if(f>=BARK_FC[BARKS-1]){binB0[k]=BARKS-1;binB1[k]=BARKS-1;binBw[k]=0f;}
   else{
    int j=0;while(j<BARKS-2 && f>BARK_FC[j+1])j++;
    binB0[k]=j;binB1[k]=j+1;binBw[k]=(f-BARK_FC[j])/(BARK_FC[j+1]-BARK_FC[j]);
   }
  }
 }

 private void ensureReady(int sampleRate){
  int fs=Math.max(8000,sampleRate);
  if(fs==rate && (nativeHandle!=0 || inL!=null))return;
  release();
  rate=fs;
  if(UsbDacDriver.isNativeReady()){
   nativeHandle=nativeCreate(fs);
   if(nativeHandle!=0)return;
  }
  inL=new float[N];inR=new float[N];synL=new float[N];synR=new float[N];
  readyL=new float[HOP];readyR=new float[HOP];fftRe=new float[N];fftIm=new float[N];
  oLRe=new float[BINS];oLIm=new float[BINS];oRRe=new float[BINS];oRIm=new float[BINS];
  paePL=new float[BINS];paePR=new float[BINS];paeCr=new float[BINS];paeCi=new float[BINS];
  stLRe=new float[TIME][BINS];stLIm=new float[TIME][BINS];
  stRRe=new float[TIME][BINS];stRIm=new float[TIME][BINS];
  mag=new float[TIME][BINS];
  binBark=new int[BINS];binB0=new int[BINS];binB1=new int[BINS];binBw=new float[BINS];
  barkFast=new float[BARKS];barkLtas=new float[BARKS];barkGainDb=new float[BARKS];
  barkPrevMag=new float[BINS];barkPercEma=0f;barkActiveHops=0;
  bwePrevLr=new float[256];bwePrevLi=new float[256];bwePrevRr=new float[256];bwePrevRi=new float[256];
  bweSynLr=new float[BINS];bweSynLi=new float[BINS];bweSynRr=new float[BINS];bweSynRi=new float[BINS];
  bwePrevMag=new float[256];bweESrc=0f;bweEHf=0f;bweFluxAvg=0f;bweRng=0x51a7c3d9;
  sootheDb=new float[BINS];drvPwr=new float[6][BINS];drvLate=new float[BINS];drvGain=new float[BINS];
  Arrays.fill(drvGain,1f);drvPos=0;
  initBarkMap(fs);
  inFill=0;outRead=HOP;ringPos=0;
 }

 public void reset(){
  if(nativeHandle!=0){nativeReset(nativeHandle);return;}
  if(inL!=null){
   Arrays.fill(inL,0f);Arrays.fill(inR,0f);Arrays.fill(synL,0f);Arrays.fill(synR,0f);
   Arrays.fill(readyL,0f);Arrays.fill(readyR,0f);
   Arrays.fill(paePL,0f);Arrays.fill(paePR,0f);Arrays.fill(paeCr,0f);Arrays.fill(paeCi,0f);
   Arrays.fill(barkFast,0f);Arrays.fill(barkLtas,0f);Arrays.fill(barkGainDb,0f);Arrays.fill(barkPrevMag,0f);
   barkPercEma=0f;barkActiveHops=0;
   Arrays.fill(bwePrevLr,0f);Arrays.fill(bwePrevLi,0f);Arrays.fill(bwePrevRr,0f);Arrays.fill(bwePrevRi,0f);
   Arrays.fill(bweSynLr,0f);Arrays.fill(bweSynLi,0f);Arrays.fill(bweSynRr,0f);Arrays.fill(bweSynRi,0f);
   Arrays.fill(bwePrevMag,0f);bweESrc=0f;bweEHf=0f;bweFluxAvg=0f;bweRng=0x51a7c3d9;
   Arrays.fill(sootheDb,0f);Arrays.fill(drvLate,0f);Arrays.fill(drvGain,1f);drvPos=0;
   for(int d=0;d<6;d++)Arrays.fill(drvPwr[d],0f);
   for(int t=0;t<TIME;t++){
    Arrays.fill(stLRe[t],0f);Arrays.fill(stLIm[t],0f);
    Arrays.fill(stRRe[t],0f);Arrays.fill(stRIm[t],0f);Arrays.fill(mag[t],0f);
   }
   inFill=0;outRead=HOP;ringPos=0;
  }
 }

 public void release(){
  long h=nativeHandle;nativeHandle=0;
  if(h!=0)nativeDestroy(h);
 }

 @Override protected void finalize()throws Throwable{try{release();}finally{super.finalize();}}

 public void processStereo(double[] lBuf,double[] rBuf,int frames,int sampleRate,
                           int vocalDbX10,int harmDbX10,int percDbX10,int backWidthPct){
  processStereo(lBuf,rBuf,frames,sampleRate,vocalDbX10,harmDbX10,percDbX10,backWidthPct,PAE_OFF,0f,0f,0f,0f,0f,0f);
 }

 public void processStereo(double[] lBuf,double[] rBuf,int frames,int sampleRate,
                           int vocalDbX10,int harmDbX10,int percDbX10,int backWidthPct,int paeMode){
  processStereo(lBuf,rBuf,frames,sampleRate,vocalDbX10,harmDbX10,percDbX10,backWidthPct,paeMode,0f,0f,0f,0f,0f,0f);
 }

 public void processStereo(double[] lBuf,double[] rBuf,int frames,int sampleRate,
                           int vocalDbX10,int harmDbX10,int percDbX10,int backWidthPct,
                           int paeMode,boolean veilMode,boolean dirac3d,boolean bweMode){
  processStereo(lBuf,rBuf,frames,sampleRate,vocalDbX10,harmDbX10,percDbX10,backWidthPct,
   paeMode,veilMode?1f:0f,dirac3d?1f:0f,bweMode?1f:0f,0f,0f,0f);
 }

 public void processStereo(double[] lBuf,double[] rBuf,int frames,int sampleRate,
                           int vocalDbX10,int harmDbX10,int percDbX10,int backWidthPct,
                           int paeMode,float veilAmt,float dirac3dAmt,float bweAmt,
                           float sootheAmt,float derevAmt,float subAlignAmt){
  if(frames<=0 || !isActive(vocalDbX10,harmDbX10,percDbX10,backWidthPct,paeMode,veilAmt,dirac3dAmt,bweAmt,sootheAmt,derevAmt,subAlignAmt))return;
  ensureReady(sampleRate);
  float gV=(float)Math.pow(10.0,Math.max(-18.0,Math.min(6.0,vocalDbX10/10.0))/20.0);
  float gH=(float)Math.pow(10.0,Math.max(-18.0,Math.min(6.0,harmDbX10/10.0))/20.0);
  float gP=(float)Math.pow(10.0,Math.max(-18.0,Math.min(6.0,percDbX10/10.0))/20.0);
  float bw=Math.max(0f,Math.min(1f,backWidthPct/100f));
  float pae=paeMode>=PAE_IMMERSIVE?1.0f:(paeMode==PAE_NATURAL?0.55f:0.0f);
  float veil=clampf(veilAmt,0f,1.5f);
  float d3d=clampf(dirac3dAmt,0f,1.5f);
  float bwe=clampf(bweAmt,0f,1.5f);
  float sth=clampf(sootheAmt,0f,1.5f);
  float drv=clampf(derevAmt,0f,1.5f);
  float subA=clampf(subAlignAmt,0f,1.5f);
  if(nativeHandle!=0){
   nativeProcess(nativeHandle,lBuf,rBuf,frames,gV,gH,gP,bw,pae,veil,d3d,bwe,sth,drv,subA);
   return;
  }
  processJava(lBuf,rBuf,frames,gV,gH,gP,bw,pae,veil,d3d,bwe,sth,drv,subA);
 }

 private static void fft1024(float[] re,float[] im,boolean inv){
  for(int i=0;i<N;i++){
   int j=BIT_REV[i];
   if(i<j){float tr=re[i];re[i]=re[j];re[j]=tr;float ti=im[i];im[i]=im[j];im[j]=ti;}
  }
  for(int len=2;len<=N;len<<=1){
   int half=len>>1,step=N/len;
   for(int i=0;i<N;i+=len){
    int idx=0;
    for(int k=0;k<half;k++){
     float wr=COS_T[idx],wi=inv?-SIN_T[idx]:SIN_T[idx];idx+=step;
     int u=i+k,v=u+half;
     float tr=re[v]*wr-im[v]*wi,ti=re[v]*wi+im[v]*wr;
     re[v]=re[u]-tr;im[v]=im[u]-ti;re[u]+=tr;im[u]+=ti;
    }
   }
  }
  if(inv){float sc=1f/N;for(int i=0;i<N;i++){re[i]*=sc;im[i]*=sc;}}
 }

 private static float median9(float[] a){
  for(int i=1;i<9;i++){float k=a[i];int j=i-1;while(j>=0 && a[j]>k){a[j+1]=a[j];j--;}a[j+1]=k;}
  return a[4];
 }

 private void processJava(double[] lBuf,double[] rBuf,int frames,float gV,float gH,float gP,
                          float bw,float paeAmt,float veilAmt,float d3dAmt,float bweAmt,
                          float sootheAmt,float derevAmt,float subAlignAmt){
  float[] tw=new float[9],fw=new float[9];
  float[] bPwr=new float[BARKS],fastDb=new float[BARKS],ltasDb=new float[BARKS],rawDb=new float[BARKS],bandLin=new float[BARKS];
  float[] sp=new float[BINS],sd=new float[BINS];
  final int half=N>>1;
  final float binHz=(float)rate/N;
  final boolean stemsUnity=Math.abs(gV-1f)<1e-4f && Math.abs(gH-1f)<1e-4f && Math.abs(gP-1f)<1e-4f && bw<1e-4f;
  final float pae=clampf(paeAmt,0f,1.35f);
  final float veil=clampf(veilAmt,0f,1.5f);
  final float d3d=clampf(d3dAmt,0f,1.5f);
  final float bwe=(rate>=40000)?clampf(bweAmt,0f,1.5f):0f;
  final float soothe=clampf(sootheAmt,0f,1.5f);
  final float derev=clampf(derevAmt,0f,1.5f);
  final float subAlign=clampf(subAlignAmt,0f,1.5f);
  final boolean doPae=pae>0.001f;
  final boolean doVeil=veil>0.001f;
  final boolean doDirac=d3d>0.001f;
  final boolean doBwe=bwe>0.001f;
  final boolean doSoothe=soothe>0.001f;
  final boolean doDerev=derev>0.001f;
  final boolean doSubAlign=subAlign>0.001f;
  final float paeAlpha=0.09f;
  final float ambEff=Math.min(1.28f,Math.max(pae,d3d));
  final float ambGain=1f+(doDirac?(0.62f*ambEff):(0.60f*pae));
  final float ambAng=doDirac?(0.48f*ambEff):(0.42f*pae);
  final float paeCos=(doPae||doDirac)?(float)Math.cos(ambAng):1f;
  final float paeSin=(doPae||doDirac)?(float)Math.sin(ambAng):0f;
  final float elevScale=Math.min(1.30f,d3d);

  for(int i=0;i<frames;i++){
   float xL=(float)lBuf[i],xR=(float)rBuf[i];
   if(outRead<HOP){lBuf[i]=readyL[outRead];rBuf[i]=readyR[outRead];outRead++;}
   else{lBuf[i]=0.0;rBuf[i]=0.0;}
   inL[N-HOP+inFill]=xL;inR[N-HOP+inFill]=xR;
   if(++inFill>=HOP){
    for(int n=0;n<N;n++){fftRe[n]=inL[n]*WIN[n];fftIm[n]=inR[n]*WIN[n];}
    fft1024(fftRe,fftIm,false);
    float[] lre=stLRe[ringPos],lim=stLIm[ringPos],rre=stRRe[ringPos],rim=stRIm[ringPos],mg=mag[ringPos];
    lre[0]=fftRe[0];lim[0]=0f;rre[0]=fftIm[0];rim[0]=0f;
    lre[half]=fftRe[half];lim[half]=0f;rre[half]=fftIm[half];rim[half]=0f;
    for(int k=1;k<half;k++){
     int m=N-k;float rk=fftRe[k],ik=fftIm[k],rm=fftRe[m],im=fftIm[m];
     lre[k]=0.5f*(rk+rm);lim[k]=0.5f*(ik-im);rre[k]=0.5f*(ik+im);rim[k]=0.5f*(rm-rk);
    }
    if(!stemsUnity){
     for(int k=0;k<BINS;k++){
      float lr=lre[k],li=lim[k],rr=rre[k],ri=rim[k];
      mg[k]=(float)Math.sqrt(0.5*(lr*lr+li*li+rr*rr+ri*ri));
     }
    }
    int c=ringPos-HALF_T;if(c<0)c+=TIME;
    float[] cLr=stLRe[c],cLi=stLIm[c],cRr=stRRe[c],cRi=stRIm[c],cMg=mag[c];

    // Pass 2a: HPSS Stem Separation
    for(int k=0;k<BINS;k++){
     float yLr,yLi,yRr,yRi;
     if(stemsUnity){
      yLr=cLr[k];yLi=cLi[k];yRr=cRr[k];yRi=cRi[k];
     }else{
      float f=k*binHz;
      for(int t=0;t<TIME;t++)tw[t]=mag[t][k];
      float mh=median9(tw);
      for(int d=-4;d<=4;d++){int bi=k+d;if(bi<0)bi=0;else if(bi>=BINS)bi=BINS-1;fw[d+4]=cMg[bi];}
      float mp=median9(fw);
      float h2=mh*mh,p2=mp*mp,den=h2+p2+1e-12f,wH=h2/den,wP=p2/den;
      float mr=0.5f*(cLr[k]+cRr[k]),mi=0.5f*(cLi[k]+cRi[k]),sr=0.5f*(cLr[k]-cRr[k]),si=0.5f*(cLi[k]-cRi[k]);
      float fb=0f;
      if(f>=150f && f<=7600f)fb=f<280f?(f-150f)/130f:(f>5800f?(7600f-f)/1800f:1f);
      float eM=mr*mr+mi*mi,eS=sr*sr+si*si,cd=eM/(eM+eS*2.2f+1e-12f);
      float wV=fb*wH*cd*cd,wHa=Math.max(0f,wH-wV);
      float mgain=wV*gV+wHa*gH+wP*gP;
      float sgain=wH*gH*(f>180f?(1f+0.55f*bw):1f)+wP*gP*(f>220f?(1f+0.25f*bw):1f);
      float omr=mr*mgain,omi=mi*mgain,osr=sr*sgain,osi=si*sgain;
      yLr=omr+osr;yLi=omi+osi;yRr=omr-osr;yRi=omi-osi;
     }
     oLRe[k]=yLr;oLIm[k]=yLi;oRRe[k]=yRr;oRIm[k]=yRi;
    }

    // Pass 2b: v2.30 Engine 1 — 24-Band Bark Cochlear Veil-Lifter + Percussion-Aware LTAS
    if(doVeil){
     Arrays.fill(bPwr,0f);
     float totalPwr=0f,fluxPos=0f,magSum=0f;
     for(int k=1;k<BINS;k++){
      float yLr=oLRe[k],yLi=oLIm[k],yRr=oRRe[k],yRi=oRIm[k];
      float p=0.5f*(yLr*yLr+yLi*yLi+yRr*yRr+yRi*yRi);
      bPwr[binBark[k]]+=p;totalPwr+=p;
      float m=(float)Math.sqrt(p);
      float dm=m-barkPrevMag[k];
      if(dm>0f)fluxPos+=dm;
      barkPrevMag[k]=m;magSum+=m;
     }
     if(totalPwr>1e-10f){
      float percInst=clampf((fluxPos/(magSum+1e-6f))*2.2f,0f,1f);
      barkPercEma+=0.03f*(percInst-barkPercEma);
      if(barkActiveHops<120)barkActiveHops++;
     }
     float peakDb=-120f;
     for(int b=0;b<BARKS;b++){
      barkFast[b]+=0.16f*(bPwr[b]-barkFast[b]);
      if(totalPwr>1e-10f){
       float aLt=barkActiveHops<16?0.15f:0.0045f;
       barkLtas[b]+=aLt*(bPwr[b]-barkLtas[b]);
      }
      fastDb[b]=pwrToDb(barkFast[b]);
      ltasDb[b]=pwrToDb(barkLtas[b]);
      if(fastDb[b]>peakDb)peakDb=fastDb[b];
     }
     float ltasAnchor=0f,ltasRefAvg=0f;int anchorCnt=0;
     for(int b=5;b<=17;b++){
      if(ltasDb[b]>peakDb-45f){ltasAnchor+=ltasDb[b];ltasRefAvg+=BARK_LTAS[b];anchorCnt++;}
     }
     if(anchorCnt>0)ltasAnchor=(ltasAnchor-ltasRefAvg)/anchorCnt;
     float ltasConf=Math.min(1f,barkActiveHops/55f);
     float percShift=barkPercEma-0.35f;

     float wSum=0f,gWSum=0f;
     for(int b=0;b<BARKS;b++){
      float mExt=1e-18f;
      for(int j=0;j<BARKS;j++)mExt+=barkFast[j]*BARK_SPREAD[b][j];
      float maskDb=pwrToDb(mExt);
      float locP=0f;int lc=0;
      for(int d=-2;d<=2;d++){int idx=b+d;if(d!=0 && idx>=0 && idx<BARKS){locP+=barkFast[idx];lc++;}}
      float locDb=lc>0?pwrToDb(locP/lc):fastDb[b];

      float unmaskDb=0f;
      if(b>=1 && fastDb[b]>peakDb-48f && fastDb[b]>-75f){
       float gap=(maskDb+10.5f)-fastDb[b];
       if(gap>0f)unmaskDb=clampf(gap*0.42f,0f,4.4f);
       if(b==1)unmaskDb*=0.45f;
      }
      float tameDb=0f;
      float excess=fastDb[b]-(locDb+2.0f);
      if(excess>0f && fastDb[b]>peakDb-14.0f){
       float sc=(b>=1 && b<=4)?0.44f:((b>=13 && b<=20)?0.36f:(b==0?0.14f:0.24f));
       float tameMax=(b>=1 && b<=4)?4.2f:((b>=13 && b<=20)?3.6f:(b==0?1.6f:2.6f));
       tameDb=clampf(excess*sc,0f,tameMax);
      }
      float ltasNudge=0f;
      if(anchorCnt>=3 && ltasDb[b]>peakDb-34f && b>=1){
       float targ=BARK_LTAS[b];
       if(b>=18)targ-=percShift*1.6f;
       else if(b>=1 && b<=3)targ-=percShift*1.0f;
       ltasNudge=clampf(((targ+ltasAnchor)-ltasDb[b])*0.26f,-2.4f,2.4f)*ltasConf;
      }
      float gd=clampf((unmaskDb-tameDb+ltasNudge)*veil,-6.0f,5.4f);
      rawDb[b]=gd;
      if(b>=1 && b<=21){float w=barkFast[b];wSum+=w;gWSum+=w*gd;}
     }
     float normDb=(wSum>1e-12f)?clampf(gWSum/wSum,-3.2f,3.2f):0f;
     for(int b=0;b<BARKS;b++){
      float targetDb=clampf(rawDb[b]-normDb,-6.2f,5.6f);
      barkGainDb[b]+=0.22f*(targetDb-barkGainDb[b]);
      bandLin[b]=dbToLin(barkGainDb[b]);
     }
     for(int k=1;k<BINS;k++){
      float g0=bandLin[binB0[k]],g1=bandLin[binB1[k]];
      float g=g0+binBw[k]*(g1-g0);
      oLRe[k]*=g;oLIm[k]*=g;oRRe[k]*=g;oRIm[k]*=g;
     }
    }

    // Pass 2b2: v2.40 Engine 7 — 513-Bin Soothe2-Class ERB-Scaled Adaptive Resonance & Roughness Melter (runs BEFORE BWE!)
    if(doSoothe){
     int sLo=Math.max(5,(int)(2200f/binHz));
     int sHi=Math.min(BINS-6,(int)(11500f/binHz));
     int pLo=Math.max(0,sLo-20),pHi=Math.min(BINS-1,sHi+20);
     float sPeak=-120f;
     for(int k=pLo;k<=pHi;k++){
      float yLr=oLRe[k],yLi=oLIm[k],yRr=oRRe[k],yRi=oRIm[k];
      float p=0.5f*(yLr*yLr+yLi*yLi+yRr*yRr+yRi*yRi);
      sp[k]=p;
      float d=pwrToDb(p);
      sd[k]=d;
      if(k>=sLo && k<=sHi && d>sPeak)sPeak=d;
     }
     float maxCut=Math.min(10.5f,7.8f*soothe);
     for(int k=sLo;k<=sHi;k++){
      int st=(int)(0.036f*k);
      if(st<1)st=1;else if(st>4)st=4;
      while(st>1 && (k-5*st<pLo || k+5*st>pHi))st--;
      float fp=sp[k-5*st]+sp[k-4*st]+sp[k-3*st]+sp[k-2*st]+sp[k+2*st]+sp[k+3*st]+sp[k+4*st]+sp[k+5*st];
      float envDb=pwrToDb(fp*0.125f);
      float f=k*binHz;
      float wEar=1f;
      if(f<2800f)wEar=clampf((f-2200f)/600f,0f,1f);
      else if(f>8000f)wEar=1f-0.55f*(f-8000f)/3500f;
      float prot=sd[k]-envDb;
      float targCut=0f;
      if(sd[k]>sPeak-38f && sd[k]>-72f && prot>5.5f){
       targCut=-clampf((prot-5.5f)*0.62f*wEar*soothe,0f,maxCut);
      }
      float a=(targCut<sootheDb[k])?0.45f:0.14f;
      sootheDb[k]+=a*(targCut-sootheDb[k]);
      if(sootheDb[k]<-0.02f){
       float g=dbToLin(sootheDb[k]);
       oLRe[k]*=g;oLIm[k]*=g;oRRe[k]*=g;oRIm[k]*=g;
      }
     }
    }

    // Pass 2c: v2.30 Engine 3 — STFT Phase-Locked 2x Harmonic + Transient Bandwidth Extension
    if(doBwe){
     int sLo=Math.max(2,(int)(5000f/binHz));
     float fSrcHi=Math.min(10100f,rate*0.44f*0.5f);
     int sHi=Math.min(253,(int)(fSrcHi/binHz));
     int hfLo=Math.max(sHi,(int)(12000f/binHz));
     int hfHi=Math.min(BINS-2,(int)(18500f/binHz));
     float eSrcNow=0f,eHfNow=0f,fluxNow=0f;
     int srcCnt=0,hfCnt=0;
     for(int s=sLo;s<=sHi;s++){
      float p=0.5f*(oLRe[s]*oLRe[s]+oLIm[s]*oLIm[s]+oRRe[s]*oRRe[s]+oRIm[s]*oRIm[s]);
      eSrcNow+=p;srcCnt++;
      float m=(float)Math.sqrt(p);
      float dm=m-bwePrevMag[s];
      if(dm>0f)fluxNow+=dm;
      bwePrevMag[s]=m;
     }
     for(int k=hfLo;k<=hfHi;k++){
      float p=0.5f*(oLRe[k]*oLRe[k]+oLIm[k]*oLIm[k]+oRRe[k]*oRRe[k]+oRIm[k]*oRIm[k]);
      eHfNow+=p;hfCnt++;
     }
     float avgSrc=srcCnt>0?eSrcNow/srcCnt:0f;
     float avgHf=hfCnt>0?eHfNow/hfCnt:0f;
     bweESrc+=0.08f*(avgSrc-bweESrc);
     bweEHf+=0.08f*(avgHf-bweEHf);
     bweFluxAvg+=0.06f*(fluxNow-bweFluxAvg);
     float deficit=clampf(1f-(bweEHf/(bweESrc+1e-12f))*2.4f,0.24f,1f);

     for(int s=sLo;s<=sHi;s++){
      int k=s<<1;if(k>=BINS-1)break;
      float fDst=k*binHz;
      float scale=clampf(0.24f*(10000f/(fDst+1f)),0.08f,0.24f)*bwe*deficit;
      float lr=oLRe[s],li=oLIm[s],magL=(float)Math.sqrt(lr*lr+li*li);
      if(magL>1e-6f){
       float invL=1f/magL,ur=lr*invL,ui=li*invL;
       float pr=bwePrevLr[s],pi=bwePrevLi[s];bwePrevLr[s]=ur;bwePrevLi[s]=ui;
       float dr=ur*pr+ui*pi,di=ui*pr-ur*pi;
       float d2r=dr*dr-di*di,d2i=2f*dr*di;
       float sr=bweSynLr[k],si=bweSynLi[k];
       if(sr*sr+si*si<0.25f){sr=ur*ur-ui*ui;si=2f*ur*ui;}
       else{float nr=sr*d2r-si*d2i,ni=sr*d2i+si*d2r,nm=(float)Math.sqrt(nr*nr+ni*ni)+1e-9f;sr=nr/nm;si=ni/nm;}
       bweSynLr[k]=sr;bweSynLi[k]=si;
       float curL=(float)Math.sqrt(oLRe[k]*oLRe[k]+oLIm[k]*oLIm[k]);
       float addL=magL*scale-0.75f*curL;
       if(addL>0f){oLRe[k]+=sr*addL;oLIm[k]+=si*addL;}
      }else{bwePrevLr[s]=1f;bwePrevLi[s]=0f;bweSynLr[k]=0f;bweSynLi[k]=0f;}

      float rr=oRRe[s],ri=oRIm[s],magR=(float)Math.sqrt(rr*rr+ri*ri);
      if(magR>1e-6f){
       float invR=1f/magR,ur=rr*invR,ui=ri*invR;
       float pr=bwePrevRr[s],pi=bwePrevRi[s];bwePrevRr[s]=ur;bwePrevRi[s]=ui;
       float dr=ur*pr+ui*pi,di=ui*pr-ur*pi;
       float d2r=dr*dr-di*di,d2i=2f*dr*di;
       float sr=bweSynRr[k],si=bweSynRi[k];
       if(sr*sr+si*si<0.25f){sr=ur*ur-ui*ui;si=2f*ur*ui;}
       else{float nr=sr*d2r-si*d2i,ni=sr*d2i+si*d2r,nm=(float)Math.sqrt(nr*nr+ni*ni)+1e-9f;sr=nr/nm;si=ni/nm;}
       bweSynRr[k]=sr;bweSynRi[k]=si;
       float curR=(float)Math.sqrt(oRRe[k]*oRRe[k]+oRIm[k]*oRIm[k]);
       float addR=magR*scale-0.75f*curR;
       if(addR>0f){oRRe[k]+=sr*addR;oRIm[k]+=si*addR;}
      }else{bwePrevRr[s]=1f;bwePrevRi[s]=0f;bweSynRr[k]=0f;bweSynRi[k]=0f;}
     }

     float trans=0f;
     if(fluxNow>1e-4f && avgSrc>1e-10f){
      trans=clampf((fluxNow/(bweFluxAvg+1e-5f)-1.32f)*0.65f,0f,1f);
     }
     if(trans>0.01f){
      float baseAmp=(float)Math.sqrt(avgSrc)*trans*bwe*deficit*0.24f;
      int tLo=Math.max(2,(int)(10500f/binHz)),tHi=Math.min(BINS-2,(int)(19500f/binHz));
      for(int k=tLo;k<=tHi;k++){
       float amp=baseAmp*clampf(10500f/(k*binHz+1f),0.35f,1f);
       float curL=(float)Math.sqrt(oLRe[k]*oLRe[k]+oLIm[k]*oLIm[k]);
       float curR=(float)Math.sqrt(oRRe[k]*oRRe[k]+oRIm[k]*oRIm[k]);
       float addL=amp-0.70f*curL,addR=amp-0.70f*curR;
       if(addL>0f){oLRe[k]+=randPm1()*addL;oLIm[k]+=randPm1()*addL;}
       if(addR>0f){oRRe[k]+=randPm1()*addR;oRIm[k]+=randPm1()*addR;}
      }
     }
    }

    // Pass 2d: Shared Coherence — v2.40 <135Hz Bass Phase Align + STFT Blind Dereverb + v2.20 PAE + v2.30/v2.40 DirAC 3D + Height Dome
    if(doPae || doDirac || doDerev || doSubAlign){
     int drvSlot=drvPos;
     int drvOld=(drvPos+1)%6;
     for(int k=0;k<BINS;k++){
      float f=k*binHz;
      float yLr=oLRe[k],yLi=oLIm[k],yRr=oRRe[k],yRi=oRIm[k];
      float pL=yLr*yLr+yLi*yLi,pR=yRr*yRr+yRi*yRi;
      float cr=yLr*yRr+yLi*yRi,ci=yLi*yRr-yLr*yRi;
      float sPL=paePL[k]+paeAlpha*(pL-paePL[k]);
      float sPR=paePR[k]+paeAlpha*(pR-paePR[k]);
      float sCr=paeCr[k]+paeAlpha*(cr-paeCr[k]);
      float sCi=paeCi[k]+paeAlpha*(ci-paeCi[k]);
      paePL[k]=sPL;paePR[k]=sPR;paeCr[k]=sCr;paeCi[k]=sCi;
      float geo=(float)Math.sqrt(sPL*sPR);

      // 2d-i: v2.40 <135 Hz Stereo Bass Phase-Coherency Alignment (zero-atan2 algebraic rotation)
      if(doSubAlign && f>=25f && f<=135f){
       float magC=(float)Math.sqrt(sCr*sCr+sCi*sCi);
       if(geo>1e-10f && magC>1e-10f){
        float cosD=sCr/(geo+1e-12f);
        if(cosD<0.78f){
         float ur=sCr/magC,ui=sCi/magC;
         float rotRr=yRr*ur-yRi*ui,rotRi=yRr*ui+yRi*ur;
         float taper=(f>100f)?(135f-f)/35f:1f;
         float al=clampf((0.78f-cosD)*1.25f,0f,1f)*clampf(subAlign,0f,1f)*taper;
         float nRr=(1f-al)*yRr+al*rotRr,nRi=(1f-al)*yRi+al*rotRi;
         float nMag=(float)Math.sqrt(nRr*nRr+nRi*nRi);
         float oMag=(float)Math.sqrt(pR);
         if(nMag>1e-8f){float sc=oMag/nMag;yRr=nRr*sc;yRi=nRi*sc;}
         else{yRr=rotRr;yRi=rotRi;}
         oRRe[k]=yRr;oRIm[k]=yRi;
        }
       }
      }

      // 2d-ii: v2.40 Engine 8 — STFT Blind Dereverberation (Habets 2009 / Lemercier 2024 freq-dependent T60 x Pulkki diffuseness gate)
      float psi=Math.min(1f,(float)Math.sqrt(sCr*sCr+sCi*sCi)/(geo+1e-12f));
      if(doDerev && f>=160f && f<=16000f){
       float sBin=0.5f*(sPL+sPR);
       float pDel=drvPwr[drvOld][k];
       drvPwr[drvSlot][k]=sBin;
       float hfT=clampf((f-1500f)/14500f,0f,1f);
       float decF=0.925f-0.095f*hfT;
       float lDec=decF*drvLate[k],lInj=0.90f*pDel;
       drvLate[k]=lDec>lInj?lDec:lInj;
       float diffW=clampf(((1f-psi)-0.12f)*1.65f,0f,1f);
       float fW=1f;
       if(f<280f)fW=(f-160f)/120f;
       else if(f>13000f)fW=(16000f-f)/3000f;
       float tRev=(sBin>1e-12f)?clampf(drvLate[k]/(sBin+1e-12f),0f,1f):0f;
       float revFrac=diffW*(0.45f+0.55f*tRev);
       float gFloor=clampf(1f-0.72f*derev,0.20f,0.92f);
       float gRaw=1f-0.80f*derev*revFrac*fW;
       float gTarg=gRaw<gFloor?gFloor:gRaw;
       drvGain[k]+=((gTarg>drvGain[k])?0.55f:0.26f)*(gTarg-drvGain[k]);
       float dg=drvGain[k];
       yLr*=dg;yLi*=dg;yRr*=dg;yRi*=dg;
       oLRe[k]=yLr;oLIm[k]=yLi;oRRe[k]=yRr;oRIm[k]=yRi;
      }

      // 2d-iii: PAE + DirAC 3D Woodworth ITD/ILD + Blauert 7.6k/10.6k Dome & JASA 2026 1kHz Front-Back Anchor
      if((doPae || doDirac) && f>=160f && f<=14500f){
       float sumP=sPL+sPR+1e-12f;
       float bal=(2f*geo)/sumP;
       float om=1f-psi;
       float wAmb=bal*om*(float)Math.sqrt(om);
       if(f<280f)wAmb*=(f-160f)/120f;
       else if(f>12000f)wAmb*=(14500f-f)/2500f;
       float wDir=1f-wAmb;
       float dLr=yLr*wDir,dLi=yLi*wDir,dRr=yRr*wDir,dRi=yRi*wDir;

       if(doDirac){
        float pan=(sPL-sPR)/sumP;
        float apan=Math.abs(pan);
        if(apan>0.10f){
         float lat=Math.min(1.22f,((apan-0.10f)/0.90f)*d3d);
         float hfSh=clampf((f-650f)/2200f,0f,1f);
         float pinna=0f;
         if(f>6200f && f<10200f){float dp=(f-8200f)/2000f;pinna=1f-dp*dp;}
         float gFar=(1f-0.28f*lat*hfSh)*(1f-0.12f*lat*pinna);
         float gNear=(1f+0.09f*lat*hfSh)*(1f+0.09f*lat*pinna);
         float itdEnv=1f;
         if(f<260f)itdEnv=(f-160f)/100f;
         else if(f>3600f)itdEnv=clampf((5200f-f)/1600f,0f,1f);
         float tau=0.00036f*lat*itdEnv;
         double phi=-2.0*Math.PI*f*tau;
         float cs=(float)Math.cos(phi),sn=(float)Math.sin(phi);
         float xLp=1f/(1f+(f/1450f)*(f/1450f));
         float xGain=0.24f*lat*(0.28f+0.72f*xLp);
         float dryBal=1f-0.14f*lat*xLp;
         if(pan>0f){
          float sLr=dLr,sLi=dLi;
          dLr=sLr*gNear*dryBal;dLi=sLi*gNear*dryBal;
          float fr=dRr*gFar+sLr*xGain,fi=dRi*gFar+sLi*xGain;
          dRr=fr*cs-fi*sn;dRi=fr*sn+fi*cs;
         }else{
          float sRr=dRr,sRi=dRi;
          dRr=sRr*gNear*dryBal;dRi=sRi*gNear*dryBal;
          float fl=dLr*gFar+sRr*xGain,fi=dLi*gFar+sRi*xGain;
          dLr=fl*cs-fi*sn;dLi=fl*sn+fi*cs;
         }
        }
        if(apan<0.25f){
         float frontW=(0.25f-apan)*4f*elevScale;
         float fDb=0f;
         if(f>750f && f<1450f){float u=(f-1050f)/400f;fDb-=0.75f*frontW*(1f-u*u);}
         else if(f>2400f && f<4600f){float u=(f-3500f)/1100f;fDb+=0.55f*frontW*(1f-u*u);}
         if(fDb!=0f){float fg=dbToLin(fDb);dLr*=fg;dLi*=fg;dRr*=fg;dRi*=fg;}
        }
       }

       float elevG=1f;
       if(doDirac){
        float elevDb=0f;
        if(f>6000f && f<9200f){float u=(f-7600f)/1600f;elevDb+=1.8f*elevScale*(1f-u*u);}
        if(f>9200f && f<12000f){float u=(f-10600f)/1400f;elevDb-=1.8f*elevScale*(1f-u*u);}
        if(elevDb!=0f)elevG=dbToLin(elevDb);
       }
       float aGain=wAmb*ambGain*elevG;
       float aLr=yLr*aGain,aLi=yLi*aGain;
       float aRr=yRr*aGain,aRi=yRi*aGain;
       float sn=((k&1)!=0)?paeSin:-paeSin;
       oLRe[k]=dLr+(aLr*paeCos-aLi*sn);oLIm[k]=dLi+(aLr*sn+aLi*paeCos);
       oRRe[k]=dRr+(aRr*paeCos+aRi*sn);oRIm[k]=dRi+(-aRr*sn+aRi*paeCos);
      }
     }
     if(doDerev)drvPos=(drvPos+1)%6;
    }

    if(++ringPos>=TIME)ringPos=0;
    fftRe[0]=oLRe[0];fftIm[0]=oRRe[0];fftRe[half]=oLRe[half];fftIm[half]=oRRe[half];
    for(int k=1;k<half;k++){
     int m=N-k;float aL=oLRe[k],bL=oLIm[k],aR=oRRe[k],bR=oRIm[k];
     fftRe[k]=aL-bR;fftIm[k]=bL+aR;fftRe[m]=aL+bR;fftIm[m]=aR-bL;
    }
    fft1024(fftRe,fftIm,true);
    for(int n=0;n<N;n++){float w=WIN[n]*0.5f;synL[n]+=fftRe[n]*w;synR[n]+=fftIm[n]*w;}
    System.arraycopy(synL,0,readyL,0,HOP);System.arraycopy(synR,0,readyR,0,HOP);
    System.arraycopy(synL,HOP,synL,0,N-HOP);System.arraycopy(synR,HOP,synR,0,N-HOP);
    Arrays.fill(synL,N-HOP,N,0f);Arrays.fill(synR,N-HOP,N,0f);
    System.arraycopy(inL,HOP,inL,0,N-HOP);System.arraycopy(inR,HOP,inR,0,N-HOP);
    outRead=0;inFill=0;
   }
  }
 }
}
