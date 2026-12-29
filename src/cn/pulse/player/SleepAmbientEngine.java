package cn.pulse.player;

/**
 * Zero-MB lock-free procedural stereo soundscape synthesizer shared by Sleep Mode and Study Mode.
 * Runs directly inside HiResPlayer / HiFiDsp's single output pipeline (never opens a second AudioTrack,
 * so USB UAC exclusive, AAudio MMAP, and Bluetooth share the exact same safe output path & limiter).
 *
 * Modes:
 * - 0: OFF
 * - 1: 0.1 Hz Breathing Ocean (10s cycle: ~4s gentle swell inhale + ~6s slow ebb exhale, Sci Rep 2026)
 * - 2: Gentle Rain (warm LP pink bed + sparse stereo droplets + slow organic breeze)
 * - 3: Soft Pink Noise (Paul Kellet 7-stage -3 dB/oct + 3.6 kHz warm lowpass; timed bedtime use only)
 * - 4: Low-Pitch Speech-Shaped Masking (Osaka Univ. Frontiers SSN: warm <150 Hz base, >5.8 kHz cutoff,
 *      smooth 2.5-4.5 kHz consonant masking contour for dormitory/library speech privacy)
 */
public final class SleepAmbientEngine {
 public static final int OFF=0;
 public static final int OCEAN_01HZ=1;
 public static final int RAIN=2;
 public static final int PINK=3;
 public static final int SPEECH_MASK=4;

 public static final String[] NAMES={"关闭","0.1Hz 呼吸海浪","自然轻雨声","极柔粉红噪","语声掩蔽 (SSN)"};
 public static final String[] SHORT_NAMES={"关","0.1Hz海浪","轻雨声","柔粉红噪","语声掩蔽"};

 // Independent stereo xorshift64* states (decorrelated binaural noise floor)
 private long rngL=0x243f6a8885a308d3L;
 private long rngR=0x13198a2e03707344L;

 // Paul Kellet 7-stage pink noise state per channel + sample-rate invariant poles/gains
 private double pL0,pL1,pL2,pL3,pL4,pL5,pL6;
 private double pR0,pR1,pR2,pR3,pR4,pR5,pR6;
 private double pkA0=0.99886,pkA1=0.99332,pkA2=0.96900,pkA3=0.86650,pkA4=0.55000,pkA5=-0.7616;
 private double pkB0=0.0555179,pkB1=0.0750759,pkB2=0.1538520,pkB3=0.3104856,pkB4=0.5329522,pkB5=0.0168980,pkB6=0.115926,pkW=0.5362;

 // Spectral shaping filters (1-pole / 2-pole cascades, recomputed on sampleRate change)
 private int cachedRate=0;
 private double lpPinkA,lpRainA,lpOceanLowA,lpOceanFoamA,lpSsnCutA,lpSsnWarmA;
 private double lpL1,lpL2,lpR1,lpR2,foamL,foamR,warmL,warmR;

 // Consonant-band gentle resonant biquad (2.8 kHz, Q=0.75) for Low-Pitch SSN speech masking
 private double ssnB0,ssnB1,ssnB2,ssnA1,ssnA2;
 private double ssnLx1,ssnLx2,ssnLy1,ssnLy2,ssnRx1,ssnRx2,ssnRy1,ssnRy2;

 // 0.1 Hz Ocean breathing phase (0..1 per 10.0s cycle) & slow Rain breeze phase
 private double oceanPhase=0.0;
 private double rainWindPhaseL=0.0,rainWindPhaseR=0.37;

 // Sparse stereo raindrop transient resonators (2-pole decaying micro-droplets)
 private double dropAmpL=0.0,dropPhaseL=0.0,dropIncL=0.0,dropDecayL=0.995;
 private double dropAmpR=0.0,dropPhaseR=0.0,dropIncR=0.0,dropDecayR=0.995;

 // Click-free gain & mode smoothing
 private double smoothGain=0.0;
 private int lastType=OFF;

 public void reset(){
  pL0=pL1=pL2=pL3=pL4=pL5=pL6=0.0;
  pR0=pR1=pR2=pR3=pR4=pR5=pR6=0.0;
  lpL1=lpL2=lpR1=lpR2=foamL=foamR=warmL=warmR=0.0;
  ssnLx1=ssnLx2=ssnLy1=ssnLy2=ssnRx1=ssnRx2=ssnRy1=ssnRy2=0.0;
  dropAmpL=dropAmpR=0.0;
  smoothGain=0.0;
  lastType=OFF;
 }

 private double nextWhiteL(){
  long x=rngL;
  x^=(x>>>12);x^=(x<<25);x^=(x>>>27);
  rngL=x;
  return ((x*0x2545f4914f6cdd1dL)>>>11)*(1.0/4503599627370496.0)-1.0;
 }
 private double nextWhiteR(){
  long x=rngR;
  x^=(x>>>12);x^=(x<<25);x^=(x>>>27);
  rngR=x;
  return ((x*0x2545f4914f6cdd1dL)>>>11)*(1.0/4503599627370496.0)-1.0;
 }

 private double nextPinkL(){
  double w=nextWhiteL();
  pL0=pkA0*pL0+w*pkB0;
  pL1=pkA1*pL1+w*pkB1;
  pL2=pkA2*pL2+w*pkB2;
  pL3=pkA3*pL3+w*pkB3;
  pL4=pkA4*pL4+w*pkB4;
  pL5=pkA5*pL5-w*pkB5;
  double out=(pL0+pL1+pL2+pL3+pL4+pL5+pL6+w*pkW)*0.11;
  pL6=w*pkB6;
  return out;
 }
 private double nextPinkR(){
  double w=nextWhiteR();
  pR0=pkA0*pR0+w*pkB0;
  pR1=pkA1*pR1+w*pkB1;
  pR2=pkA2*pR2+w*pkB2;
  pR3=pkA3*pR3+w*pkB3;
  pR4=pkA4*pR4+w*pkB4;
  pR5=pkA5*pR5-w*pkB5;
  double out=(pR0+pR1+pR2+pR3+pR4+pR5+pR6+w*pkW)*0.11;
  pR6=w*pkB6;
  return out;
 }

 private static double onePoleAlpha(double cutoffHz,int fs){
  double clamped=Math.max(10.0,Math.min(fs*0.42,cutoffHz));
  return 1.0-Math.exp(-2.0*Math.PI*clamped/fs);
 }

 private void ensureRate(int fs){
  int sr=Math.max(8000,fs);
  if(sr==cachedRate)return;
  cachedRate=sr;
  // Scale Kellet pink poles from 44.1 kHz reference so 48k / 96k / 192k / 352.8k keep consistent warm tonal balance
  double r=44100.0/sr;
  double bScale=Math.sqrt(r);
  pkA0=Math.pow(0.99886,r);
  pkA1=Math.pow(0.99332,r);
  pkA2=Math.pow(0.96900,r);
  pkA3=Math.pow(0.86650,r);
  pkA4=Math.pow(0.55000,r);
  pkA5=(sr<=52000)?-0.7616:-0.7616*Math.min(1.0,r);
  pkB0=0.0555179*bScale;
  pkB1=0.0750759*bScale;
  pkB2=0.1538520*bScale;
  pkB3=0.3104856*bScale;
  pkB4=0.5329522*bScale;
  pkB5=0.0168980*bScale;
  pkB6=0.115926*bScale;
  pkW=0.5362*bScale;
  lpPinkA=onePoleAlpha(3600.0,sr);
  lpRainA=onePoleAlpha(2500.0,sr);
  lpOceanLowA=onePoleAlpha(380.0,sr);
  lpOceanFoamA=onePoleAlpha(1850.0,sr);
  lpSsnCutA=onePoleAlpha(5600.0,sr);
  lpSsnWarmA=onePoleAlpha(140.0,sr);

  // Peaking EQ at 3200 Hz (+5.5 dB, Q=0.85) for gentle consonant-intelligibility masking inside Low-Pitch SSN
  double f0=Math.min(3200.0,sr*0.38);
  double w0=2.0*Math.PI*f0/sr;
  double cosW=Math.cos(w0),sinW=Math.sin(w0);
  double A=Math.pow(10.0,5.5/40.0);
  double alpha=sinW/(2.0*0.85);
  double b0=1.0+alpha*A,b1=-2.0*cosW,b2=1.0-alpha*A;
  double a0=1.0+alpha/A,a1=-2.0*cosW,a2=1.0-alpha/A;
  ssnB0=b0/a0;ssnB1=b1/a0;ssnB2=b2/a0;ssnA1=a1/a0;ssnA2=a2/a0;
 }

 /** Asymmetric 0.1 Hz (10s) breathing envelope: 4.0s smooth swell (inhale) + 6.0s slow ebb (exhale). */
 static double oceanBreathingEnvelope(double phase01){
  double p=phase01-Math.floor(phase01);
  if(p<0.40){
   double u=p/0.40;
   return 0.5-0.5*Math.cos(Math.PI*u);
  }else{
   double u=(p-0.40)/0.60;
   return 0.5+0.5*Math.cos(Math.PI*u);
  }
 }

 /** Maps user mix percentage (5..55%) to a comfortable background bed gain (capped to avoid masking annoyance). */
 public static double mixGainForPct(int mixPct){
  int p=Math.max(0,Math.min(55,mixPct));
  if(p<=0)return 0.0;
  double norm=p/55.0;
  return 0.018+0.145*(norm*norm*0.55+norm*0.45);
 }

 /** Mixes procedural stereo soundscape smoothly into DSP double buffers (pre-limiter, zero extra AudioTrack). */
 public void mixStereo(double[] lBuf,double[] rBuf,int frames,int sampleRate,int type,int mixPct){
  if(frames<=0)return;
  if(type<=OFF || mixPct<=0){
   if(smoothGain<1e-5){smoothGain=0.0;lastType=OFF;return;}
  }
  ensureRate(sampleRate);
  if(type!=lastType && type>OFF){
   if(lastType!=OFF)smoothGain*=0.5;
   lastType=type;
  }
  double targetGain=(type>OFF && mixPct>0)?mixGainForPct(mixPct):0.0;
  double gainAlpha=onePoleAlpha(18.0,cachedRate); // ~9ms click-free fade
  renderInternal(lBuf,rBuf,null,0,frames,2,type>OFF?type:lastType,targetGain,gainAlpha,true);
 }

 /** Fills interleaved float PCM buffer with standalone procedural soundscape for ambient-only playback. */
 public void fillStereo(float[] out,int offset,int frames,int channels,int sampleRate,int type,float gain){
  if(frames<=0 || out==null || channels<=0)return;
  int effType=(type>OFF && type<=SPEECH_MASK)?type:OCEAN_01HZ;
  ensureRate(sampleRate);
  if(effType!=lastType){
   smoothGain=0.0;
   lastType=effType;
  }
  double targetGain=Math.max(0.0,Math.min(0.42,gain*0.36));
  double gainAlpha=onePoleAlpha(12.0,cachedRate);
  renderInternal(null,null,out,offset,frames,channels,effType,targetGain,gainAlpha,false);
 }

 private void renderInternal(double[] lBuf,double[] rBuf,float[] interleaved,int offset,int frames,int channels,int type,double targetGain,double gainAlpha,boolean additive){
  final double invSr=1.0/cachedRate;
  final double dropProb=11.0*invSr; // ~11 soft micro-droplets/sec per ear
  for(int f=0;f<frames;f++){
   smoothGain+=gainAlpha*(targetGain-smoothGain);
   if(smoothGain<1e-6 && targetGain==0.0){
    if(!additive){
     int idx=offset+f*channels;
     for(int c=0;c<channels;c++)interleaved[idx+c]=0f;
    }
    continue;
   }
   double sL,sR;
   if(type==OCEAN_01HZ){
    oceanPhase+=0.10*invSr; // exact 0.1 Hz = 10.0s per cycle
    if(oceanPhase>=1.0)oceanPhase-=1.0;
    double envL=oceanBreathingEnvelope(oceanPhase);
    double envR=oceanBreathingEnvelope(oceanPhase+0.025); // 0.25s natural coastal stereo drift
    double pL=nextPinkL(),pR=nextPinkR();
    lpL1+=lpOceanLowA*(pL-lpL1);
    lpR1+=lpOceanLowA*(pR-lpR1);
    foamL+=lpOceanFoamA*(pL-foamL);
    foamR+=lpOceanFoamA*(pR-foamR);
    // Low tide rumble stays gentle; soft surf foam rises smoothly on the 4s swell and recedes over 6s
    sL=(lpL1*(0.72+0.58*envL)+(foamL-lpL1)*(0.14+0.62*envL*envL))*1.35;
    sR=(lpR1*(0.72+0.58*envR)+(foamR-lpR1)*(0.14+0.62*envR*envR))*1.35;
   }else if(type==RAIN){
    rainWindPhaseL+=0.073*invSr;if(rainWindPhaseL>=1.0)rainWindPhaseL-=1.0;
    rainWindPhaseR+=0.097*invSr;if(rainWindPhaseR>=1.0)rainWindPhaseR-=1.0;
    double modL=0.84+0.16*Math.sin(2.0*Math.PI*rainWindPhaseL);
    double modR=0.84+0.16*Math.sin(2.0*Math.PI*rainWindPhaseR);
    double pL=nextPinkL(),pR=nextPinkR();
    lpL1+=lpRainA*(pL-lpL1);
    lpR1+=lpRainA*(pR-lpR1);
    // Trigger sparse, gentle raindrop micro-resonators (|Uniform(-1,1)| is Uniform(0,1))
    if(dropAmpL<0.002 && Math.abs(nextWhiteL())<dropProb){
     double freq=1350.0+Math.abs(nextWhiteL())*1950.0;
     dropIncL=2.0*Math.PI*freq*invSr;
     dropDecayL=Math.exp(-invSr/0.0065);
     dropAmpL=0.06+0.09*Math.abs(nextWhiteL());
     dropPhaseL=0.0;
    }
    if(dropAmpR<0.002 && Math.abs(nextWhiteR())<dropProb){
     double freq=1350.0+Math.abs(nextWhiteR())*1950.0;
     dropIncR=2.0*Math.PI*freq*invSr;
     dropDecayR=Math.exp(-invSr/0.0065);
     dropAmpR=0.06+0.09*Math.abs(nextWhiteR());
     dropPhaseR=0.0;
    }
    double dL=0.0,dR=0.0;
    if(dropAmpL>1e-4){dL=Math.sin(dropPhaseL)*dropAmpL;dropPhaseL+=dropIncL;dropAmpL*=dropDecayL;}
    if(dropAmpR>1e-4){dR=Math.sin(dropPhaseR)*dropAmpR;dropPhaseR+=dropIncR;dropAmpR*=dropDecayR;}
    sL=(lpL1*modL+dL*0.42)*1.25;
    sR=(lpR1*modR+dR*0.42)*1.25;
   }else if(type==SPEECH_MASK){
    // Low-Pitch Speech-Shaped Masking (Osaka Univ. Frontiers):
    // 2-pole LP cutoff <5.6kHz (zero hiss) + warm <140Hz low base + smooth 3.2kHz consonant masking contour
    double pL=nextPinkL(),pR=nextPinkR();
    lpL1+=lpSsnCutA*(pL-lpL1);lpL2+=lpSsnCutA*(lpL1-lpL2);
    lpR1+=lpSsnCutA*(pR-lpR1);lpR2+=lpSsnCutA*(lpR1-lpR2);
    warmL+=lpSsnWarmA*(lpL2-warmL);
    warmR+=lpSsnWarmA*(lpR2-warmR);
    double shapedL=ssnB0*lpL2+ssnB1*ssnLx1+ssnB2*ssnLx2-ssnA1*ssnLy1-ssnA2*ssnLy2;
    ssnLx2=ssnLx1;ssnLx1=lpL2;ssnLy2=ssnLy1;ssnLy1=shapedL;
    double shapedR=ssnB0*lpR2+ssnB1*ssnRx1+ssnB2*ssnRx2-ssnA1*ssnRy1-ssnA2*ssnRy2;
    ssnRx2=ssnRx1;ssnRx1=lpR2;ssnRy2=ssnRy1;ssnRy1=shapedR;
    sL=(shapedL*0.62+warmL*1.15)*0.95;
    sR=(shapedR*0.62+warmR*1.15)*0.95;
   }else{
    // Soft Pink Noise: warm 3.6 kHz rolled-off pink bed
    double pL=nextPinkL(),pR=nextPinkR();
    lpL1+=lpPinkA*(pL-lpL1);
    lpR1+=lpPinkA*(pR-lpR1);
    sL=lpL1*1.18;
    sR=lpR1*1.18;
   }

   double outL=sL*smoothGain,outR=sR*smoothGain;
   if(additive){
    lBuf[f]+=outL;
    rBuf[f]+=outR;
   }else{
    int idx=offset+f*channels;
    float fL=(float)Math.max(-0.92,Math.min(0.92,outL));
    float fR=(float)Math.max(-0.92,Math.min(0.92,outR));
    if(channels>=2){
     interleaved[idx]=fL;
     interleaved[idx+1]=fR;
     for(int c=2;c<channels;c++)interleaved[idx+c]=0f;
    }else{
     interleaved[idx]=(fL+fR)*0.5f;
    }
   }
  }
 }
}
