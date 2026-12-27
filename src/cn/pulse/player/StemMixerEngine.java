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

 public static final int LATENCY_FRAMES=2048; // 4-hop median lookahead (1024) + 1024-pt STFT COLA window

 public static boolean isActive(int vocalDbX10,int harmDbX10,int percDbX10,int backWidthPct){
  return vocalDbX10!=0 || harmDbX10!=0 || percDbX10!=0 || backWidthPct>0;
 }

 private static native long nativeCreate(int sampleRate);
 private static native void nativeReset(long handle);
 private static native void nativeDestroy(long handle);
 private static native void nativeProcess(long handle,double[] l,double[] r,int frames,float gVocal,float gHarm,float gPerc,float backWidth);

 private long nativeHandle;
 private int rate;

 // Pure-Java fallback state (used only when native library is not loaded, e.g. Host JVM tests)
 private static final int N=1024,HOP=256,BINS=513,TIME=9,HALF_T=4;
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
 }
 private int inFill,outRead=HOP,ringPos;
 private float[] inL,inR,synL,synR,readyL,readyR,fftRe,fftIm,oLRe,oLIm,oRRe,oRIm;
 private float[][] stLRe,stLIm,stRRe,stRIm,mag;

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
  stLRe=new float[TIME][BINS];stLIm=new float[TIME][BINS];
  stRRe=new float[TIME][BINS];stRIm=new float[TIME][BINS];
  mag=new float[TIME][BINS];
  inFill=0;outRead=HOP;ringPos=0;
 }

 public void reset(){
  if(nativeHandle!=0){nativeReset(nativeHandle);return;}
  if(inL!=null){
   Arrays.fill(inL,0f);Arrays.fill(inR,0f);Arrays.fill(synL,0f);Arrays.fill(synR,0f);
   Arrays.fill(readyL,0f);Arrays.fill(readyR,0f);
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
  if(frames<=0 || !isActive(vocalDbX10,harmDbX10,percDbX10,backWidthPct))return;
  ensureReady(sampleRate);
  float gV=(float)Math.pow(10.0,Math.max(-18.0,Math.min(6.0,vocalDbX10/10.0))/20.0);
  float gH=(float)Math.pow(10.0,Math.max(-18.0,Math.min(6.0,harmDbX10/10.0))/20.0);
  float gP=(float)Math.pow(10.0,Math.max(-18.0,Math.min(6.0,percDbX10/10.0))/20.0);
  float bw=Math.max(0f,Math.min(1f,backWidthPct/100f));
  if(nativeHandle!=0){
   nativeProcess(nativeHandle,lBuf,rBuf,frames,gV,gH,gP,bw);
   return;
  }
  processJava(lBuf,rBuf,frames,gV,gH,gP,bw);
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

 private void processJava(double[] lBuf,double[] rBuf,int frames,float gV,float gH,float gP,float bw){
  float[] tw=new float[9],fw=new float[9];
  final int half=N>>1;
  final float binHz=(float)rate/N;
  for(int i=0;i<frames;i++){
   float xL=(float)lBuf[i],xR=(float)rBuf[i];
   if(outRead<HOP){lBuf[i]=readyL[outRead];rBuf[i]=readyR[outRead];outRead++;}
   else{lBuf[i]=0.0;rBuf[i]=0.0;}
   inL[N-HOP+inFill]=xL;inR[N-HOP+inFill]=xR;
   if(++inFill>=HOP){
    for(int n=0;n<N;n++){fftRe[n]=inL[n]*WIN[n];fftIm[n]=inR[n]*WIN[n];}
    fft1024(fftRe,fftIm,false);
    float[] lre=stLRe[ringPos],lim=stLIm[ringPos],rre=stRRe[ringPos],rim=stRIm[ringPos],mg=mag[ringPos];
    lre[0]=fftRe[0];lim[0]=0f;rre[0]=fftIm[0];rim[0]=0f;mg[0]=(float)Math.sqrt(0.5*(lre[0]*lre[0]+rre[0]*rre[0]));
    lre[half]=fftRe[half];lim[half]=0f;rre[half]=fftIm[half];rim[half]=0f;mg[half]=(float)Math.sqrt(0.5*(lre[half]*lre[half]+rre[half]*rre[half]));
    for(int k=1;k<half;k++){
     int m=N-k;float rk=fftRe[k],ik=fftIm[k],rm=fftRe[m],im=fftIm[m];
     float lr=0.5f*(rk+rm),li=0.5f*(ik-im),rr=0.5f*(ik+im),ri=0.5f*(rm-rk);
     lre[k]=lr;lim[k]=li;rre[k]=rr;rim[k]=ri;mg[k]=(float)Math.sqrt(0.5*(lr*lr+li*li+rr*rr+ri*ri));
    }
    int c=ringPos-HALF_T;if(c<0)c+=TIME;
    float[] cLr=stLRe[c],cLi=stLIm[c],cRr=stRRe[c],cRi=stRIm[c],cMg=mag[c];
    for(int k=0;k<BINS;k++){
     for(int t=0;t<TIME;t++)tw[t]=mag[t][k];
     float mh=median9(tw);
     for(int d=-4;d<=4;d++){int bi=k+d;if(bi<0)bi=0;else if(bi>=BINS)bi=BINS-1;fw[d+4]=cMg[bi];}
     float mp=median9(fw);
     float h2=mh*mh,p2=mp*mp,den=h2+p2+1e-12f,wH=h2/den,wP=p2/den;
     float mr=0.5f*(cLr[k]+cRr[k]),mi=0.5f*(cLi[k]+cRi[k]),sr=0.5f*(cLr[k]-cRr[k]),si=0.5f*(cLi[k]-cRi[k]);
     float f=k*binHz,fb=0f;
     if(f>=150f && f<=7600f)fb=f<280f?(f-150f)/130f:(f>5800f?(7600f-f)/1800f:1f);
     float eM=mr*mr+mi*mi,eS=sr*sr+si*si,cd=eM/(eM+eS*2.2f+1e-12f);
     float wV=fb*wH*cd*cd,wHa=Math.max(0f,wH-wV);
     float mgain=wV*gV+wHa*gH+wP*gP;
     float sgain=wH*gH*(f>180f?(1f+0.55f*bw):1f)+wP*gP*(f>220f?(1f+0.25f*bw):1f);
     float omr=mr*mgain,omi=mi*mgain,osr=sr*sgain,osi=si*sgain;
     oLRe[k]=omr+osr;oLIm[k]=omi+osi;oRRe[k]=omr-osr;oRIm[k]=omi-osi;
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
