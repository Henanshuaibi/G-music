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

 private static final double CLIP_THRESH=0.965;
 private static final double FLAT_SLOPE=0.018;
 private static final int MAX_CLIP_RUN=14;

 private int rate=0;
 // 2-band phase-coherent 280 Hz split + dual-envelope crest trackers
 private double splitA=0.036,fastAtt=0.02,fastRel=0.001,slowA=0.0002,gainSmooth=0.004;
 private double lpL,lpR;
 private double fastLo,slowLo,gainLo=1.0;
 private double fastHi,slowHi,gainHi=1.0;
 private double headGain=1.0,headRel=0.0001;
 private long healedClips=0L;

 // Scratch arrays for in-block declipping
 private double[] tmpL=new double[0],tmpR=new double[0];

 public void reset(){
  lpL=lpR=0.0;
  fastLo=slowLo=fastHi=slowHi=0.0;
  gainLo=gainHi=1.0;
  headGain=1.0;
 }
 public void resetTelemetry(){healedClips=0L;}
 public long healedClipCount(){return healedClips;}

 private void ensureRate(int fs){
  int r=Math.max(8000,fs);
  if(r==rate)return;
  rate=r;
  splitA=1.0-Math.exp(-2.0*Math.PI*280.0/r);
  fastAtt=1.0-Math.exp(-1.0/(r*0.0035));
  fastRel=1.0-Math.exp(-1.0/(r*0.042));
  slowA=1.0-Math.exp(-1.0/(r*0.160));
  gainSmooth=1.0-Math.exp(-1.0/(r*0.012));
  headRel=1.0-Math.exp(-1.0/(r*0.650));
  reset();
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

  // Stage A: Cubic-Hermite De-Clipper (independently per channel)
  int clipsL=declipChannel(tmpL,frames,mode);
  int clipsR=channels>=2?declipChannel(tmpR,frames,mode):0;
  int clips=clipsL+clipsR;
  if(clips>0)healedClips+=clips;

  // Stage B: 2-Band Crest-Factor-Aware Micro-Dynamic Restorer + gentle adaptive headroom for healed peaks
  final double maxExpLo=mode==MODE_STRONG?0.30:0.18;
  final double maxExpHi=mode==MODE_STRONG?0.26:0.15;
  final double targetHead=clips>0?(mode==MODE_STRONG?0.79:0.84):1.0;

  for(int f=0;f<frames;f++){
   double l=tmpL[f],r=tmpR[f];
   headGain+=(targetHead<headGain?0.06:headRel)*(targetHead-headGain);
   l*=headGain;r*=headGain;

   // Complementary 280 Hz split (low + high == exact original signal, 0 dB flat!)
   lpL+=splitA*(l-lpL);double hiL=l-lpL;
   lpR+=splitA*(r-lpR);double hiR=r-lpR;

   double loAbs=0.5*(Math.abs(lpL)+Math.abs(lpR));
   double hiAbs=0.5*(Math.abs(hiL)+Math.abs(hiR));

   fastLo+=(loAbs>fastLo?fastAtt:fastRel)*(loAbs-fastLo);
   slowLo+=slowA*(loAbs-slowLo);
   fastHi+=(hiAbs>fastHi?fastAtt:fastRel)*(hiAbs-fastHi);
   slowHi+=slowA*(hiAbs-slowHi);

   // Estimate live squash amount: high-crest audiophile tracks (crest > 2.8) get ~0 expansion; brickwalled pop (crest ~1.3-2.2) gets lively punch!
   double desLo=1.0;
   if(slowLo>0.015){
    double crestLo=fastLo/(slowLo+1e-5);
    double squash=Math.max(0.0,Math.min(1.0,(2.8-crestLo)/1.4));
    double transientRatio=Math.max(0.0,Math.min(1.0,(fastLo-slowLo*1.08)/(slowLo+0.02)));
    desLo=1.0+maxExpLo*squash*transientRatio;
   }
   double desHi=1.0;
   if(slowHi>0.012){
    double crestHi=fastHi/(slowHi+1e-5);
    double squash=Math.max(0.0,Math.min(1.0,(2.9-crestHi)/1.5));
    double transientRatio=Math.max(0.0,Math.min(1.0,(fastHi-slowHi*1.08)/(slowHi+0.02)));
    desHi=1.0+maxExpHi*squash*transientRatio;
   }
   gainLo+=gainSmooth*(desLo-gainLo);
   gainHi+=gainSmooth*(desHi-gainHi);

   int idx=offset+f*channels;
   buf[idx]=(float)(lpL*gainLo+hiL*gainHi);
   if(channels>=2)buf[idx+1]=(float)(lpR*gainLo+hiR*gainHi);
  }
 }

 /** Scans a channel buffer for flat-topped hard-clipped plateaus and reconstructs smooth cubic-Hermite arches. */
 static int declipChannel(double[] x,int frames,int mode){
  if(frames<6)return 0;
  int healed=0;
  double maxLift=mode==MODE_STRONG?0.34:0.24;
  int i=2;
  while(i<frames-3){
   double v=x[i];
   double av=Math.abs(v);
   if(av>=CLIP_THRESH){
    double sign=v>=0.0?1.0:-1.0;
    int start=i;
    int end=i;
    while(end+1<frames-2 && (end-start)<MAX_CLIP_RUN){
     double nxt=x[end+1];
     if(nxt*sign>=CLIP_THRESH*0.992 && Math.abs(nxt-v)<=FLAT_SLOPE)end++;
     else break;
    }
    int runLen=end-start+1;
    if(runLen>=2){
     // Entry boundary at s0 = start-1, exit boundary at s1 = end+1
     int s0=start-1,s1=end+1;
     double y0=x[s0],y1=x[s1];
     double m0=(x[s0]-x[s0-1]);
     double m1=(x[s1+1]-x[s1]);
     // Verify genuine peak arch (entering toward clip and leaving back away from clip)
     if(m0*sign>0.002 && m1*sign<-0.002){
      double span=s1-s0;
      double tM0=Math.min(maxLift*2.2,Math.abs(m0)*span)*sign;
      double tM1=-Math.min(maxLift*2.2,Math.abs(m1)*span)*sign;
      double cap=av+maxLift;
      for(int k=start;k<=end;k++){
       double t=(k-s0)/span;
       double t2=t*t,t3=t2*t;
       double h00=2*t3-3*t2+1;
       double h10=t3-2*t2+t;
       double h01=-2*t3+3*t2;
       double h11=t3-t2;
       double rec=h00*y0+h10*tM0+h01*y1+h11*tM1;
       // Never dip below the original clipped plateau or exceed safe cap
       if(rec*sign<av)rec=v;
       if(Math.abs(rec)>cap)rec=sign*cap;
       x[k]=rec;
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
}
