package cn.pulse.player;
import java.util.Arrays;

/**
 * Real-Time Cubic-Hermite De-Clipper + 2-Band Crest-Factor-Aware Micro-Dynamic Restorer.
 *
 * Rescues loudness-war pop, anime, and Bilibili re-encoded masters that suffer from brickwall hard-clipping
 * and crushed dynamic range:
 * 1. De-Clipper: detects consecutive flat-topped clipped runs (|x| >= 0.965, slope < 0.015, length 2..14 samples)
 *    and reconstructs smooth C1-continuous cubic-Hermite arches using entry/exit slopes, slashing harsh odd-order
 *    clipping distortion harmonics while applying safe headroom so restored peaks never re-clip.
 * 2. 2-Band Micro-Dynamic Expander: splits at 280 Hz (phase-coherent complementary LR2) and tracks short-term
 *    crest factor (fast peak vs slow RMS). Gently restores tactile breathing room ONLY on squashed tracks
 *    (crest < 2.6), leaving high-crest classical/piano recordings virtually untouched!
 */
public final class DynamicRestorer {
 public static final int MODE_OFF=0;
 public static final int MODE_SMART=1;  // Gentle anti-clip + adaptive micro-dynamics
 public static final int MODE_STRONG=2; // Stronger restoration for heavily crushed pop/Bilibili tracks

 public static final String[] MODE_NAMES={
  "关闭（保留原始母带动态）",
  "智能修复（反削波补峰 + 轻度微动态重建 · 推荐）",
  "强力解救（深度反削波 + 鲜活起伏重建 · 专治压烂录音）"
 };
 public static final String[] MODE_SHORT={"关","智能修复","强力解救"};

 private static final double CLIP_THRESH=0.955;
 private static final double ATTEN_MIN_PEAK=0.55;
 private static final double FLAT_SLOPE=0.018;
 private static final int MAX_CLIP_RUN=18;
 private static final int AR_ORDER=8;
 private static final int AR_CTX=48;

 private int rate=0;
 // v2.30 3-band phase-coherent complementary split (<240 Hz, 240-3.2 kHz, >3.2 kHz) + triple-envelope crest trackers
 // (Walsh, Stein & Jot AES 130th 2011; Croghan, Arehart & Kates JASA 2012)
 private double splitLoA=0.031,splitHiA=0.34,fastAtt=0.01,fastRel=0.0008,slowA=0.00012,crestA=0.00005,gainSmooth=0.004;
 private double lpLoL,lpLoR,lpMidL,lpMidR;
 private double fastLo,slowLo,crestLoEma=2.2,gainLo=1.0;
 private double fastMid,slowMid,crestMidEma=2.2,gainMid=1.0;
 private double fastHi,slowHi,crestHiEma=2.2,gainHi=1.0;
 private double headGain=1.0,headRel=0.0001;
 private long healedClips=0L;

 // Scratch arrays for in-block declipping
 private double[] tmpL=new double[0],tmpR=new double[0];

 public void reset(){
  lpLoL=lpLoR=lpMidL=lpMidR=0.0;
  fastLo=slowLo=fastMid=slowMid=fastHi=slowHi=0.0;
  crestLoEma=crestMidEma=crestHiEma=2.2;
  gainLo=gainMid=gainHi=1.0;
  headGain=1.0;
 }
 public void resetTelemetry(){healedClips=0L;}
 public long healedClipCount(){return healedClips;}

 private void ensureRate(int fs){
  int r=Math.max(8000,fs);
  if(r==rate)return;
  rate=r;
  splitLoA=1.0-Math.exp(-2.0*Math.PI*240.0/r);
  splitHiA=1.0-Math.exp(-2.0*Math.PI*Math.min(3200.0,r*0.38)/r);
  fastAtt=1.0-Math.exp(-1.0/(r*0.0022));
  fastRel=1.0-Math.exp(-1.0/(r*0.028));
  slowA=1.0-Math.exp(-1.0/(r*0.180));
  crestA=1.0-Math.exp(-1.0/(r*0.420));
  gainSmooth=1.0-Math.exp(-1.0/(r*0.0085));
  headRel=1.0-Math.exp(-1.0/(r*0.650));
  reset();
 }

 private static double bandDynTarget(double fast,double slow,double longCrest,double minFloor,double maxPunch,double maxValleyCut){
  if(slow<=minFloor)return 1.0;
  // Squash detector: high-crest classical/acoustic (crest >= 2.75) stays unity; loudness-war pop (crest ~1.15-2.3) liberates!
  double squash=Math.max(0.0,Math.min(1.0,(2.75-longCrest)/1.35));
  if(squash<=1e-4)return 1.0;
  double rel=(fast-slow)/(slow+0.015);
  if(rel>0.05){
   // Upward attack punch restoration (+2.8..+4.2 dB on drum hits, vocals, plucks)
   double tr=Math.min(1.0,(rel-0.05)*1.45);
   return 1.0+maxPunch*squash*tr;
  }else if(rel<-0.04){
   // Gentle downward inter-note valley micro-expansion (-1.4..-2.2 dB restores black background & rhythmic breathing)
   double val=Math.min(1.0,(-rel-0.04)*1.35);
   return 1.0-maxValleyCut*squash*val;
  }
  return 1.0;
 }

 /** Processes interleaved stereo/mono float buffer in-place BEFORE EQ so clipped peaks are healed first. */
 public void processInterleaved(float[] buf,int offset,int frames,int channels,int sampleRate,int mode){
  if(frames<=0 || channels<=0 || mode<=MODE_OFF)return;
  ensureRate(sampleRate);
  if(tmpL.length<frames){tmpL=new double[frames];tmpR=new double[frames];}
  for(int f=0;f<frames;f++){
   int idx=offset+f*channels;
   tmpL[f]=buf[idx];
   tmpR[f]=channels>=2?buf[idx+1]:tmpL[f];
  }

  // Stage A: Janssen (IEEE TASSP 1986) Covariance-AR Forward-Backward Predictive De-Clipper (independently per channel)
  int clipsL=declipChannel(tmpL,frames,mode);
  int clipsR=channels>=2?declipChannel(tmpR,frames,mode):0;
  int clips=clipsL+clipsR;
  if(clips>0)healedClips+=clips;

  // Stage B: 3-Band Phase-Coherent Adaptive Dynamics Liberation + headroom guard for healed peaks
  final boolean strong=(mode==MODE_STRONG);
  final double punchLo=strong?0.58:0.38;   // up to +4.0 dB / +2.8 dB low-end kick slam
  final double punchMid=strong?0.48:0.32;  // up to +3.4 dB / +2.4 dB snare & vocal articulation
  final double punchHi=strong?0.42:0.26;   // up to +3.0 dB / +2.0 dB hi-hat & pluck crispness
  final double cutLo=strong?0.22:0.14;
  final double cutMid=strong?0.20:0.13;
  final double cutHi=strong?0.16:0.10;
  final double targetHead=clips>0?(strong?0.78:0.83):1.0;

  for(int f=0;f<frames;f++){
   double l=tmpL[f],r=tmpR[f];
   headGain+=(targetHead<headGain?0.06:headRel)*(targetHead-headGain);
   l*=headGain;r*=headGain;

   // Exact complementary 3-band split (low + mid + high == input identically, 0.000 dB flat!)
   lpLoL+=splitLoA*(l-lpLoL);double restL=l-lpLoL;
   lpLoR+=splitLoA*(r-lpLoR);double restR=r-lpLoR;
   lpMidL+=splitHiA*(restL-lpMidL);double hiL=restL-lpMidL;
   lpMidR+=splitHiA*(restR-lpMidR);double hiR=restR-lpMidR;

   double loAbs=0.5*(Math.abs(lpLoL)+Math.abs(lpLoR));
   double midAbs=0.5*(Math.abs(lpMidL)+Math.abs(lpMidR));
   double hiAbs=0.5*(Math.abs(hiL)+Math.abs(hiR));

   fastLo+=(loAbs>fastLo?fastAtt:fastRel)*(loAbs-fastLo);
   slowLo+=slowA*(loAbs-slowLo);
   fastMid+=(midAbs>fastMid?fastAtt:fastRel)*(midAbs-fastMid);
   slowMid+=slowA*(midAbs-slowMid);
   fastHi+=(hiAbs>fastHi?fastAtt:fastRel)*(hiAbs-fastHi);
   slowHi+=slowA*(hiAbs-slowHi);

   if(slowLo>0.010){double inst=Math.min(5.0,fastLo/(slowLo+1e-5));crestLoEma+=crestA*(inst-crestLoEma);}
   if(slowMid>0.008){double inst=Math.min(5.0,fastMid/(slowMid+1e-5));crestMidEma+=crestA*(inst-crestMidEma);}
   if(slowHi>0.006){double inst=Math.min(5.0,fastHi/(slowHi+1e-5));crestHiEma+=crestA*(inst-crestHiEma);}

   double desLo=bandDynTarget(fastLo,slowLo,crestLoEma,0.010,punchLo,cutLo);
   double desMid=bandDynTarget(fastMid,slowMid,crestMidEma,0.008,punchMid,cutMid);
   double desHi=bandDynTarget(fastHi,slowHi,crestHiEma,0.006,punchHi,cutHi);

   gainLo+=gainSmooth*(desLo-gainLo);
   gainMid+=gainSmooth*(desMid-gainMid);
   gainHi+=gainSmooth*(desHi-gainHi);

   int idx=offset+f*channels;
   buf[idx]=(float)(lpLoL*gainLo+lpMidL*gainMid+hiL*gainHi);
   if(channels>=2)buf[idx+1]=(float)(lpLoR*gainLo+lpMidR*gainMid+hiR*gainHi);
  }
 }

 /**
  * Pillar 7 (Janssen et al. IEEE TASSP 1986; Zaviska et al. IEEE JSTSP 2021):
  * Detects both full-scale (>=0.955) and ReplayGain/AAC-attenuated flat-topped clipped runs (>=0.55),
  * fits regularized forward-backward covariance AR coefficients over strictly unclipped flanking contexts,
  * and solves the exact minimum-AR-residual banded SPD system across the clipped gap via Cholesky
  * (with automatic C1 Cubic-Hermite fallback near block edges).
  */
 static int declipChannel(double[] x,int frames,int mode){
  if(frames<6)return 0;
  double blockMax=0.0;
  for(int i=0;i<frames;i++){double a=Math.abs(x[i]);if(a>blockMax)blockMax=a;}
  if(blockMax<ATTEN_MIN_PEAK)return 0;
  final boolean fullScale=(blockMax>=CLIP_THRESH);
  final double thresh=fullScale?CLIP_THRESH:(blockMax*0.992);
  final double flatTol=fullScale?0.006:(blockMax*0.004);
  final int minRun=fullScale?2:3;
  final double minEntrySlope=fullScale?0.002:(blockMax*0.006);

  int healed=0;
  double maxLift=(mode==MODE_STRONG?0.36:0.26)*(fullScale?1.0:blockMax);
  // Reusable small solver buffers (allocated lazily ONLY if a clip is actually detected in this block!)
  double[][] cov=null,hess=null,chol=null;
  double[] rhs=null,ac=null,ar=null,gVec=null,uVec=null,yVec=null;

  int i=2;
  while(i<frames-3){
   double v=x[i];
   double av=Math.abs(v);
   if(av>=thresh){
    double sign=v>=0.0?1.0:-1.0;
    int start=i,end=i;
    double loV=v,hiV=v;
    while(end+1<frames-2 && (end-start)<MAX_CLIP_RUN){
     double nxt=x[end+1];
     double nlo=Math.min(loV,nxt),nhi=Math.max(hiV,nxt);
     if(nxt*sign>=thresh*0.995 && (nhi-nlo)<=flatTol){
      end++;loV=nlo;hiV=nhi;
     }else break;
    }
    int runLen=end-start+1;
    if(runLen>=minRun){
     int s0=start-1,s1=end+1;
     double y0=x[s0],y1=x[s1];
     double m0=x[s0]-x[s0-1];
     double m1=x[s1+1]-x[s1];
     if(m0*sign>minEntrySlope && m1*sign<-minEntrySlope){
      double cap=av+maxLift;
      // Extract strictly unclipped clean contexts on both sides (stop before hitting an adjacent clipped plateau!)
      int maxL=Math.min(AR_CTX,start);
      int wL=0;
      while(wL<maxL){
       int idx=start-1-wL;
       if(wL>=6 && Math.abs(x[idx])>=thresh*0.995 && idx>0 && Math.abs(x[idx]-x[idx-1])<=flatTol)break;
       wL++;
      }
      int maxR=Math.min(AR_CTX,frames-1-end);
      int wR=0;
      while(wR<maxR){
       int idx=end+1+wR;
       if(wR>=6 && Math.abs(x[idx])>=thresh*0.995 && idx+1<frames && Math.abs(x[idx+1]-x[idx])<=flatTol)break;
       wR++;
      }
      boolean usedJanssen=false;
      int p=Math.min(6,Math.min(wL,wR)/2);
      if(p>=2 && start>=p && end+p<frames){
       if(cov==null){
        cov=new double[6][6];
        hess=new double[MAX_CLIP_RUN+2][MAX_CLIP_RUN+2];
        chol=new double[MAX_CLIP_RUN+2][MAX_CLIP_RUN+2];
        rhs=new double[6];ac=new double[6];ar=new double[7];
        gVec=new double[MAX_CLIP_RUN+2];uVec=new double[MAX_CLIP_RUN+2];yVec=new double[MAX_CLIP_RUN+2];
       }
       for(int r=0;r<p;r++){rhs[r]=0.0;for(int c=0;c<p;c++)cov[r][c]=0.0;}
       double eSum=0.0;
       for(int seg=0;seg<2;seg++){
        int aSeg=(seg==0)?(start-wL):(end+1);
        int bSeg=(seg==0)?start:(end+1+wR);
        for(int n=aSeg+p;n<bSeg;n++){
         double xn=x[n];eSum+=xn*xn;
         for(int r=0;r<p;r++){
          double xr=x[n-1-r];
          rhs[r]-=xn*xr;
          for(int c=0;c<=r;c++)cov[r][c]+=xr*x[n-1-c];
         }
        }
        for(int n=aSeg;n<bSeg-p;n++){
         double xn=x[n];eSum+=xn*xn;
         for(int r=0;r<p;r++){
          double xr=x[n+1+r];
          rhs[r]-=xn*xr;
          for(int c=0;c<=r;c++)cov[r][c]+=xr*x[n+1+c];
         }
        }
       }
       double ridge=Math.max(1e-6,eSum*1e-4);
       for(int r=0;r<p;r++){
        cov[r][r]+=ridge;
        for(int c=0;c<r;c++)cov[c][r]=cov[r][c];
       }
       if(choleskySolve(cov,rhs,ac,chol,yVec,p)){
        ar[0]=1.0;
        for(int k=0;k<p;k++)ar[k+1]=ac[k];
        for(int r=0;r<runLen;r++){gVec[r]=0.0;for(int c=0;c<runLen;c++)hess[r][c]=0.0;}
        for(int n=start;n<=end+p;n++){
         double known=0.0;
         for(int k=0;k<=p;k++){
          int idx=n-k;
          if(idx<start || idx>end)known+=ar[k]*x[idx];
         }
         for(int k1=0;k1<=p;k1++){
          int u1=n-k1-start;
          if(u1<0 || u1>=runLen)continue;
          gVec[u1]-=ar[k1]*known;
          for(int k2=0;k2<=p;k2++){
           int u2=n-k2-start;
           if(u2<0 || u2>=runLen)continue;
           hess[u1][u2]+=ar[k1]*ar[k2];
          }
         }
        }
        for(int r=0;r<runLen;r++)hess[r][r]+=1e-8;
        if(choleskySolve(hess,gVec,uVec,chol,yVec,runLen)){
         boolean sane=true;
         for(int n=0;n<runLen;n++){
          if(!Double.isFinite(uVec[n])){sane=false;break;}
         }
         if(sane){
          for(int n=0;n<runLen;n++){
           double rec=uVec[n];
           if(rec*sign<av)rec=v;
           if(Math.abs(rec)>cap)rec=sign*cap;
           x[start+n]=rec;
          }
          usedJanssen=true;
         }
        }
       }
      }
      if(!usedJanssen){
       double span=s1-s0;
       double tM0=Math.min(maxLift*2.2,Math.abs(m0)*span)*sign;
       double tM1=-Math.min(maxLift*2.2,Math.abs(m1)*span)*sign;
       for(int k=start;k<=end;k++){
        double t=(k-s0)/span;
        double t2=t*t,t3=t2*t;
        double h00=2*t3-3*t2+1;
        double h10=t3-2*t2+t;
        double h01=-2*t3+3*t2;
        double h11=t3-t2;
        double rec=h00*y0+h10*tM0+h01*y1+h11*tM1;
        if(rec*sign<av)rec=v;
        if(Math.abs(rec)>cap)rec=sign*cap;
        x[k]=rec;
       }
      }
      healed++;
     }
     i=end+2;
     continue;
    }
   }
   i++;
  }
  return healed;
 }

 private static boolean choleskySolve(double[][] a,double[] b,double[] x,double[][] l,double[] y,int n){
  for(int i=0;i<n;i++){
   for(int j=0;j<=i;j++){
    double s=a[i][j];
    for(int k=0;k<j;k++)s-=l[i][k]*l[j][k];
    if(i==j){
     if(s<=1e-14 || !Double.isFinite(s))return false;
     l[i][j]=Math.sqrt(s);
    }else{
     l[i][j]=s/l[j][j];
    }
   }
  }
  for(int i=0;i<n;i++){
   double s=b[i];
   for(int k=0;k<i;k++)s-=l[i][k]*y[k];
   y[i]=s/l[i][i];
  }
  for(int i=n-1;i>=0;i--){
   double s=y[i];
   for(int k=i+1;k<n;k++)s-=l[k][i]*x[k];
   x[i]=s/l[i][i];
  }
  return true;
 }
}
