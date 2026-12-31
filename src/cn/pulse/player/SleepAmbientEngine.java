package cn.pulse.player;

/**
 * Zero-MB lock-free procedural stereo soundscape & psychoacoustic isolation shield synthesizer
 * shared by Sleep Mode and Study Mode.
 * Runs directly inside HiResPlayer / HiFiDsp's single output pipeline (never opens a second AudioTrack,
 * so USB UAC exclusive, AAudio MMAP, and Bluetooth share the exact same safe output path & limiter).
 *
 * Modes:
 * - 0: OFF
 * - 1: 0.1 Hz Breathing Ocean (10s cycle: ~4s gentle swell inhale + ~6s slow ebb exhale, Sci Rep 2026)
 * - 2: Gentle Rain (warm LP pink bed + sparse stereo droplets + slow organic breeze)
 * - 3: Soft Pink Noise (Paul Kellet 7-stage -3 dB/oct + 3.6 kHz warm lowpass; timed bedtime use only)
 * - 4: Low-Pitch Speech-Shaped Masking (LP-SSN; Pourfannan & Ishiguro Front. 2024 PMC10803579; Renz JASA 2018:
 *      35-135 Hz low-frequency dominance + 420 Hz F1 vowel filler + 3.4 kHz consonant masking + 3-pole 5.4 kHz zero-hiss cutoff)
 * - 5: Low-Frequency Isolation Shield (Warm Brownian -6 dB/oct + 36 Hz HPF + 63-320 Hz traffic/snore contour
 *      + steep 3-pole 850 Hz anti-REM-arousal LPF per Basner et al. SLEEP 2026 & Vincens et al. PMC12901012)
 * - 6: Spring-Stream Speech Isolation Shield (Haapakangas & Hongisto Front. Psychol. 2017 PMC5515102;
 *      DeLoach et al. JASA 2015: stationary natural water spectrum covering 260 Hz-4.5 kHz speech band with minimal cognitive load)
 */
public final class SleepAmbientEngine {
 public static final int OFF=0;
 public static final int OCEAN_01HZ=1;
 public static final int RAIN=2;
 public static final int PINK=3;
 public static final int SPEECH_MASK=4;
 public static final int SLEEP_ISOLATE=5;
 public static final int STREAM_MASK=6;
 public static final int MAX_TYPE=STREAM_MASK;

 public static final String[] NAMES={
  "关闭",
  "0.1Hz 呼吸海浪",
  "自然轻雨声",
  "极柔粉红噪",
  "语声隔音盾 (LP-SSN)",
  "低频隔噪盾 (暖棕噪)",
  "溪流隔音盾 (自然水声)"
 };
 public static final String[] SHORT_NAMES={
  "关",
  "0.1Hz海浪",
  "轻雨声",
  "柔粉红噪",
  "语声隔音盾",
  "低频隔噪盾",
  "溪流隔音盾"
 };

 // Independent stereo xorshift64* states (decorrelated binaural noise floor)
 private long rngL=0x243f6a8885a308d3L;
 private long rngR=0x13198a2e03707344L;

 // Paul Kellet 7-stage pink noise state per channel + sample-rate invariant poles/gains
 private double pL0,pL1,pL2,pL3,pL4,pL5,pL6;
 private double pR0,pR1,pR2,pR3,pR4,pR5,pR6;
 private double pkA0=0.99886,pkA1=0.99332,pkA2=0.96900,pkA3=0.86650,pkA4=0.55000,pkA5=-0.7616;
 private double pkB0=0.0555179,pkB1=0.0750759,pkB2=0.1538520,pkB3=0.3104856,pkB4=0.5329522,pkB5=0.0168980,pkB6=0.115926,pkW=0.5362;

 // Sample-rate-invariant Brownian (-6 dB/oct) integrator + DC/infrasonic blocker for SLEEP_ISOLATE & LP-SSN
 private double brL,brR,dcL,dcR;
 private double brLeakA,brGain,hp36A;

 // Spectral shaping filters (1-pole / 2-pole / 3-pole cascades, recomputed on sampleRate change)
 private int cachedRate=0;
 private double lpPinkA,lpRainA,lpOceanLowA,lpOceanFoamA,lpSsnCutA,lpSsnWarmA;
 private double lpIsoCutA,lpStrCutA,lpStrBedA;
 private double lpL1,lpL2,lpL3,lpR1,lpR2,lpR3,foamL,foamR,warmL,warmR;

 // Peaking EQ #1 (3.4 kHz consonant mask in LP-SSN) & Peaking EQ #2 (420 Hz vowel F1 mask in LP-SSN)
 private double ssnB0,ssnB1,ssnB2,ssnA1,ssnA2;
 private double ssnLx1,ssnLx2,ssnLy1,ssnLy2,ssnRx1,ssnRx2,ssnRy1,ssnRy2;
 private double ssnVowB0,ssnVowB1,ssnVowB2,ssnVowA1,ssnVowA2;
 private double ssnVowLx1,ssnVowLx2,ssnVowLy1,ssnVowLy2,ssnVowRx1,ssnVowRx2,ssnVowRy1,ssnVowRy2;

 // Peaking EQ for SLEEP_ISOLATE (150 Hz traffic/snore contour) & STREAM_MASK (1.8 kHz speech-band natural water shimmer)
 private double isoB0,isoB1,isoB2,isoA1,isoA2;
 private double isoLx1,isoLx2,isoLy1,isoLy2,isoRx1,isoRx2,isoRy1,isoRy2;
 private double strB0,strB1,strB2,strA1,strA2;
 private double strLx1,strLx2,strLy1,strLy2,strRx1,strRx2,strRy1,strRy2;

 // 0.1 Hz Ocean breathing phase (0..1 per 10.0s cycle), slow Rain breeze & stationary Stream flow phases
 private double oceanPhase=0.0;
 private double rainWindPhaseL=0.0,rainWindPhaseR=0.37;
 private double streamPhaseL=0.0,streamPhaseR=0.41;

 // Sparse stereo raindrop transient resonators (2-pole decaying micro-droplets)
 private double dropAmpL=0.0,dropPhaseL=0.0,dropIncL=0.0,dropDecayL=0.995;
 private double dropAmpR=0.0,dropPhaseR=0.0,dropIncR=0.0,dropDecayR=0.995;

 // Adaptive music-gap complement envelope (ducks isolation shield subtly during loud music, full floor in quiet gaps)
 private double musicEnv=0.0,musicAttA=0.0,musicRelA=0.0;

 // Click-free gain & mode smoothing
 private double smoothGain=0.0;
 private int lastType=OFF;

 public static boolean isIsolationShield(int type){
  return type==SPEECH_MASK || type==SLEEP_ISOLATE || type==STREAM_MASK;
 }

 public void reset(){
  pL0=pL1=pL2=pL3=pL4=pL5=pL6=0.0;
  pR0=pR1=pR2=pR3=pR4=pR5=pR6=0.0;
  brL=brR=dcL=dcR=0.0;
  lpL1=lpL2=lpL3=lpR1=lpR2=lpR3=foamL=foamR=warmL=warmR=0.0;
  ssnLx1=ssnLx2=ssnLy1=ssnLy2=ssnRx1=ssnRx2=ssnRy1=ssnRy2=0.0;
  ssnVowLx1=ssnVowLx2=ssnVowLy1=ssnVowLy2=ssnVowRx1=ssnVowRx2=ssnVowRy1=ssnVowRy2=0.0;
  isoLx1=isoLx2=isoLy1=isoLy2=isoRx1=isoRx2=isoRy1=isoRy2=0.0;
  strLx1=strLx2=strLy1=strLy2=strRx1=strRx2=strRy1=strRy2=0.0;
  dropAmpL=dropAmpR=0.0;
  musicEnv=0.0;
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

 private static void computePeaking(double[] out,double freqHz,double gainDb,double q,int sr){
  double f0=Math.min(freqHz,sr*0.38);
  double w0=2.0*Math.PI*f0/sr;
  double cosW=Math.cos(w0),sinW=Math.sin(w0);
  double A=Math.pow(10.0,gainDb/40.0);
  double alpha=sinW/(2.0*q);
  double b0=1.0+alpha*A,b1=-2.0*cosW,b2=1.0-alpha*A;
  double a0=1.0+alpha/A,a1=-2.0*cosW,a2=1.0-alpha/A;
  out[0]=b0/a0;out[1]=b1/a0;out[2]=b2/a0;out[3]=a1/a0;out[4]=a2/a0;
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

  // Exact variance-invariant leaky Brownian (-6 dB/oct above 42 Hz) + 36 Hz infrasonic block
  brLeakA=onePoleAlpha(42.0,sr);
  brGain=Math.sqrt(brLeakA*(2.0-brLeakA));
  hp36A=onePoleAlpha(36.0,sr);

  lpPinkA=onePoleAlpha(3600.0,sr);
  lpRainA=onePoleAlpha(2500.0,sr);
  lpOceanLowA=onePoleAlpha(380.0,sr);
  lpOceanFoamA=onePoleAlpha(1850.0,sr);
  lpSsnCutA=onePoleAlpha(5400.0,sr);  // 3-pole zero-hiss cutoff (<6 kHz per PMC10803579)
  lpSsnWarmA=onePoleAlpha(135.0,sr);  // <135 Hz low-frequency dominance base
  lpIsoCutA=onePoleAlpha(850.0,sr);   // 3-pole anti-REM-arousal cutoff (>2 kHz crushed >24 dB)
  lpStrCutA=onePoleAlpha(4500.0,sr);  // Natural spring-stream speech-band ceiling
  lpStrBedA=onePoleAlpha(240.0,sr);   // Calm riverbed warmth

  double[] c=new double[5];
  // LP-SSN consonant intelligibility masker (2.2-5.0 kHz, centered 3.4 kHz, Fogerty & Humes 2012 / PMC10803579)
  computePeaking(c,3400.0,6.2,0.78,sr);
  ssnB0=c[0];ssnB1=c[1];ssnB2=c[2];ssnA1=c[3];ssnA2=c[4];
  // LP-SSN vocal F1 vowel-formant filler (240-680 Hz, centered 420 Hz)
  computePeaking(c,420.0,2.8,0.72,sr);
  ssnVowB0=c[0];ssnVowB1=c[1];ssnVowB2=c[2];ssnVowA1=c[3];ssnVowA2=c[4];
  // SLEEP_ISOLATE traffic / HVAC / snoring fundamental contour (63-320 Hz, centered 150 Hz)
  computePeaking(c,150.0,3.2,0.65,sr);
  isoB0=c[0];isoB1=c[1];isoB2=c[2];isoA1=c[3];isoA2=c[4];
  // STREAM_MASK broad natural water speech-blurring presence (900 Hz - 3.8 kHz, centered 1.8 kHz)
  computePeaking(c,1800.0,2.2,0.65,sr);
  strB0=c[0];strB1=c[1];strB2=c[2];strA1=c[3];strA2=c[4];

  // Slow music-gap envelope tracker (350 ms attack / 750 ms release -> zero pumping)
  musicAttA=1.0-Math.exp(-1.0/(sr*0.350));
  musicRelA=1.0-Math.exp(-1.0/(sr*0.750));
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
  int effType=(type>OFF && type<=MAX_TYPE)?type:OCEAN_01HZ;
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
  final boolean adaptiveGap=additive && isIsolationShield(type);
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
    // Low-Pitch Speech-Shaped Isolation Shield (Pourfannan & Ishiguro Front. 2024 PMC10803579; Renz JASA 2018):
    // 3-pole zero-hiss LPF (<5.4 kHz) + mono-coherent <135 Hz low dominance + 420 Hz vowel F1 + 3.4 kHz consonant masker
    double pL=nextPinkL(),pR=nextPinkR();
    dcL+=hp36A*(pL-dcL);double hpL=pL-dcL;
    dcR+=hp36A*(pR-dcR);double hpR=pR-dcR;
    lpL1+=lpSsnCutA*(hpL-lpL1);lpL2+=lpSsnCutA*(lpL1-lpL2);lpL3+=lpSsnCutA*(lpL2-lpL3);
    lpR1+=lpSsnCutA*(hpR-lpR1);lpR2+=lpSsnCutA*(lpR1-lpR2);lpR3+=lpSsnCutA*(lpR2-lpR3);
    warmL+=lpSsnWarmA*(lpL3-warmL);
    warmR+=lpSsnWarmA*(lpR3-warmR);
    double mWarmL=0.72*warmL+0.28*warmR;
    double mWarmR=0.72*warmR+0.28*warmL;
    // Vowel formant F1 (420 Hz) -> Consonant intelligibility (3.4 kHz) cascade
    double vL=ssnVowB0*lpL3+ssnVowB1*ssnVowLx1+ssnVowB2*ssnVowLx2-ssnVowA1*ssnVowLy1-ssnVowA2*ssnVowLy2;
    ssnVowLx2=ssnVowLx1;ssnVowLx1=lpL3;ssnVowLy2=ssnVowLy1;ssnVowLy1=vL;
    double vR=ssnVowB0*lpR3+ssnVowB1*ssnVowRx1+ssnVowB2*ssnVowRx2-ssnVowA1*ssnVowRy1-ssnVowA2*ssnVowRy2;
    ssnVowRx2=ssnVowRx1;ssnVowRx1=lpR3;ssnVowRy2=ssnVowRy1;ssnVowRy1=vR;
    double shapedL=ssnB0*vL+ssnB1*ssnLx1+ssnB2*ssnLx2-ssnA1*ssnLy1-ssnA2*ssnLy2;
    ssnLx2=ssnLx1;ssnLx1=vL;ssnLy2=ssnLy1;ssnLy1=shapedL;
    double shapedR=ssnB0*vR+ssnB1*ssnRx1+ssnB2*ssnRx2-ssnA1*ssnRy1-ssnA2*ssnRy2;
    ssnRx2=ssnRx1;ssnRx1=vR;ssnRy2=ssnRy1;ssnRy1=shapedR;
    sL=(shapedL*0.58+mWarmL*1.28)*0.94;
    sR=(shapedR*0.58+mWarmR*1.28)*0.94;
   }else if(type==SLEEP_ISOLATE){
    // Low-Frequency Sleep Isolation Shield (Basner et al. SLEEP 2026 & Vincens et al. PMC12901012):
    // True -6 dB/oct Brownian rumble + 36 Hz ear-comfort HPF + 150 Hz traffic/snore contour
    // + steep 3-pole 850 Hz anti-REM-arousal LPF (crushes >2 kHz hiss >24 dB) + mono-coherent bass ergonomics
    brL=(1.0-brLeakA)*brL+brGain*nextWhiteL();
    brR=(1.0-brLeakA)*brR+brGain*nextWhiteR();
    dcL+=hp36A*(brL-dcL);double hpL=brL-dcL;
    dcR+=hp36A*(brR-dcR);double hpR=brR-dcR;
    double cL=0.68*hpL+0.32*hpR;
    double cR=0.68*hpR+0.32*hpL;
    lpL1+=lpIsoCutA*(cL-lpL1);lpL2+=lpIsoCutA*(lpL1-lpL2);lpL3+=lpIsoCutA*(lpL2-lpL3);
    lpR1+=lpIsoCutA*(cR-lpR1);lpR2+=lpIsoCutA*(lpR1-lpR2);lpR3+=lpIsoCutA*(lpR2-lpR3);
    double shL=isoB0*lpL3+isoB1*isoLx1+isoB2*isoLx2-isoA1*isoLy1-isoA2*isoLy2;
    isoLx2=isoLx1;isoLx1=lpL3;isoLy2=isoLy1;isoLy1=shL;
    double shR=isoB0*lpR3+isoB1*isoRx1+isoB2*isoRx2-isoA1*isoRy1-isoA2*isoRy2;
    isoRx2=isoRx1;isoRx1=lpR3;isoRy2=isoRy1;isoRy1=shR;
    sL=shL*0.44;
    sR=shR*0.44;
   }else if(type==STREAM_MASK){
    // Spring-Stream Cognitive Speech Masking Shield (Haapakangas & Hongisto Front. Psychol. 2017; DeLoach JASA 2015):
    // Stationary natural woodland stream covering 260 Hz-4.5 kHz speech intelligibility with minimal changing-state load
    streamPhaseL+=0.13*invSr;if(streamPhaseL>=1.0)streamPhaseL-=1.0;
    streamPhaseR+=0.19*invSr;if(streamPhaseR>=1.0)streamPhaseR-=1.0;
    double modL=0.92+0.08*Math.sin(2.0*Math.PI*streamPhaseL);
    double modR=0.92+0.08*Math.sin(2.0*Math.PI*streamPhaseR);
    double pL=nextPinkL(),pR=nextPinkR();
    dcL+=hp36A*(pL-dcL);double hpL=pL-dcL;
    dcR+=hp36A*(pR-dcR);double hpR=pR-dcR;
    lpL1+=lpStrCutA*(hpL-lpL1);lpL2+=lpStrCutA*(lpL1-lpL2);
    lpR1+=lpStrCutA*(hpR-lpR1);lpR2+=lpStrCutA*(lpR1-lpR2);
    warmL+=lpStrBedA*(lpL2-warmL);
    warmR+=lpStrBedA*(lpR2-warmR);
    double bedL=0.70*warmL+0.30*warmR;
    double bedR=0.70*warmR+0.30*warmL;
    double flowL=lpL2-warmL;
    double flowR=lpR2-warmR;
    double shL=strB0*flowL+strB1*strLx1+strB2*strLx2-strA1*strLy1-strA2*strLy2;
    strLx2=strLx1;strLx1=flowL;strLy2=strLy1;strLy1=shL;
    double shR=strB0*flowR+strB1*strRx1+strB2*strRx2-strA1*strRy1-strA2*strRy2;
    strRx2=strRx1;strRx1=flowR;strRy2=strRy1;strRy1=shR;
    sL=(bedL*0.85+shL*0.92*modL)*1.16;
    sR=(bedR*0.85+shR*0.92*modR)*1.16;
   }else{
    // Soft Pink Noise: warm 3.6 kHz rolled-off pink bed
    double pL=nextPinkL(),pR=nextPinkR();
    lpL1+=lpPinkA*(pL-lpL1);
    lpR1+=lpPinkA*(pR-lpR1);
    sL=lpL1*1.18;
    sR=lpR1*1.18;
   }

   double effGain=smoothGain;
   if(adaptiveGap){
    // Music-gap floor stabilizer: full isolation shield in quiet pauses, subtle -2.8 dB duck during loud music
    double mAbs=0.5*(Math.abs(lBuf[f])+Math.abs(rBuf[f]));
    musicEnv+=(mAbs>musicEnv?musicAttA:musicRelA)*(mAbs-musicEnv);
    double excess=Math.max(0.0,Math.min(1.0,(musicEnv-0.035)/0.14));
    effGain*=(1.0-0.28*excess);
   }
   double outL=sL*effGain,outR=sR*effGain;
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
