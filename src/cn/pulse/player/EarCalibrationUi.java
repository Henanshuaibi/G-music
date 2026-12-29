package cn.pulse.player;
import android.app.*;
import android.content.*;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.media.*;
import android.view.*;
import android.widget.*;
import java.util.*;

/**
 * 60-Second Interactive Personal Ear-Canal HpTF Calibration Wizard (v2.20).
 *
 * Upgraded per Denk & Kollmeier (Acta Acustica 2021) & Bezzola et al. (AES 156th, 2024):
 * 1. Default 1/3-octave narrowband filtered pink noise probe (ANSI S1.11 Q=4.32 cascaded bandpass):
 *    eliminates harsh pure-tone ear-canal standing-wave fatigue while pinpointing resonances accurately
 *    (with 1-tap toggle back to classic sine wave if preferred);
 * 2. Independent Left-ear and Right-ear peak frequency & cut (real ear canals differ 1-3 mm -> 500-1200 Hz);
 * 3. Non-destructive persistence into EarCalibration (applied as a dedicated post-PEQ Vicanek-matched layer,
 *    never overwriting the user's AutoEQ / B&K 5128 ParametricEq!).
 */
final class EarCalibrationUi {
 private EarCalibrationUi(){}

 /** Pure builder retained for backward compatibility with v1.50 callers/tests. */
 static ParametricEq buildPersonalizedPeq(int peak1Hz,double peak1CutDb,int peak2Hz,double peak2CutDb,double sub55GainDb){
  ArrayList<ParametricEq.Band> bands=new ArrayList<>();
  double maxBoost=0.0;
  if(Math.abs(sub55GainDb)>=0.25){
   double g=Math.max(-3.0,Math.min(5.0,sub55GainDb));
   bands.add(new ParametricEq.Band(ParametricEq.TYPE_LS,58.0,g,0.71));
   if(g>maxBoost)maxBoost=g;
  }
  if(peak1Hz>=3500 && peak1Hz<=13000 && peak1CutDb<=-0.5){
   double c=Math.max(-6.5,Math.min(-0.5,peak1CutDb));
   bands.add(new ParametricEq.Band(ParametricEq.TYPE_PK,peak1Hz,c,3.8));
  }
  if(peak2Hz>=3500 && peak2Hz<=13000 && Math.abs(peak2Hz-peak1Hz)>=600 && peak2CutDb<=-0.5){
   double c=Math.max(-6.0,Math.min(-0.5,peak2CutDb));
   bands.add(new ParametricEq.Band(ParametricEq.TYPE_PK,peak2Hz,c,3.6));
  }
  if(bands.isEmpty())return ParametricEq.EMPTY;
  double preamp=maxBoost>0.0?-Math.min(6.5,maxBoost+0.4):0.0;
  return new ParametricEq("个人耳道声学校准",preamp,bands);
 }

 /** Pure deterministic 1/3-octave narrowband filtered pink noise renderer (used by ToneGen & verification tests). */
 static final class NarrowbandPink {
  private long rng=0x9e3779b97f4a7c15L;
  private double b0,b1,b2,b3,b4,b5,b6;
  private final HiFiDsp.Biquad bp1=new HiFiDsp.Biquad(),bp2=new HiFiDsp.Biquad();
  private double cfgFreq=-1.0;
  private int cfgRate=0;
  private double gainComp=1.0;

  void reset(){
   b0=b1=b2=b3=b4=b5=b6=0.0;
   bp1.resetState();bp2.resetState();
  }
  void ensureFreq(int fs,double freqHz){
   double f=Math.max(40.0,Math.min(fs*0.44,freqHz));
   if(fs==cfgRate && Math.abs(f-cfgFreq)<12.0)return;
   cfgRate=fs;cfgFreq=f;
   // Cascaded 2nd-order constant-peak bandpass (Q=4.32 => exact 1/3-octave bandwidth ~23% of fc)
   bp1.bandPass(fs,f,4.32);
   bp2.bandPass(fs,f,4.32);
   // Pink noise spectral density falls ~3dB/oct; compensate smoothly so perceived probe level stays uniform 55Hz..12kHz
   gainComp=Math.min(4.2,Math.max(0.85,Math.sqrt(f/900.0)*1.45));
  }
  double nextSample(int fs,double freqHz){
   ensureFreq(fs,freqHz);
   long z=(rng+=0x9e3779b97f4a7c15L);
   z=(z^(z>>>30))*0xbf58476d1ce4e5b9L;
   z=(z^(z>>>27))*0x94d049bb133111ebL;
   z=z^(z>>>31);
   double white=((z>>>11)*(1.0/(1L<<53)))*2.0-1.0;
   // Paul Kellet 7-pole pink noise filter (-3 dB/octave +/-0.05 dB)
   b0=0.99886*b0+white*0.0555179;
   b1=0.99332*b1+white*0.0750759;
   b2=0.96900*b2+white*0.1538520;
   b3=0.86650*b3+white*0.3104856;
   b4=0.55000*b4+white*0.5329522;
   b5=-0.7616*b5-white*0.0168980;
   double pink=(b0+b1+b2+b3+b4+b5+b6+white*0.5362)*0.11;
   b6=white*0.115926;
   double y=bp2.stepL(bp1.stepL(pink))*gainComp;
   return Math.tanh(y); // smooth soft bound, never clips
  }
 }

 /** Pure helper for Host-JVM verification of 1/3-octave narrowband pink noise spectral accuracy. */
 static double[] renderNarrowbandNoiseSample(int frames,int sampleRate,double centerHz){
  NarrowbandPink gen=new NarrowbandPink();
  double[] out=new double[Math.max(0,frames)];
  for(int i=0;i<out.length;i++)out[i]=gen.nextSample(sampleRate,centerHz);
  return out;
 }

 /** Smooth 48 kHz calibration probe generator supporting 1/3-octave narrowband pink noise (default) and pure sine. */
 private static final class ToneGen {
  private volatile boolean running;
  private volatile double targetFreq=7600.0;
  private volatile float targetAmp=0.0f;
  private volatile int channelMode=0; // 0=both, 1=left, 2=right
  private volatile boolean usePinkNoise=true;
  private Thread thread;
  private volatile AudioTrack activeTrack;

  void setPinkNoise(boolean pink){usePinkNoise=pink;}

  synchronized void start(){
   if(running)return;
   running=true;
   thread=new Thread(()->{
    final int sr=48000;
    int minBuf=AudioTrack.getMinBufferSize(sr,AudioFormat.CHANNEL_OUT_STEREO,AudioFormat.ENCODING_PCM_16BIT);
    int bufBytes=Math.max(minBuf,4096);
    AudioTrack tr=null;
    try{
     tr=new AudioTrack.Builder()
      .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
      .setAudioFormat(new AudioFormat.Builder().setSampleRate(sr).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
      .setBufferSizeInBytes(bufBytes)
      .setTransferMode(AudioTrack.MODE_STREAM)
      .build();
     activeTrack=tr;
     tr.play();
     short[] pcm=new short[1024];
     NarrowbandPink pink=new NarrowbandPink();
     double phase=0.0,curFreq=targetFreq,curAmp=0.0;
     while(running && !Thread.currentThread().isInterrupted()){
      double tf=targetFreq;
      double ta=targetAmp;
      int cm=channelMode;
      boolean pk=usePinkNoise;
      for(int i=0;i<pcm.length;i+=2){
       curFreq+=(tf-curFreq)*0.008;
       curAmp+=(ta-curAmp)*0.006;
       double s;
       if(pk){
        s=pink.nextSample(sr,curFreq)*curAmp*1.65;
       }else{
        phase+=2.0*Math.PI*curFreq/sr;
        if(phase>=2.0*Math.PI)phase-=2.0*Math.PI;
        s=Math.sin(phase)*curAmp;
       }
       short v=(short)Math.max(-32767,Math.min(32767,(int)Math.round(s*32767.0)));
       pcm[i]=(cm==2)?0:v;
       pcm[i+1]=(cm==1)?0:v;
      }
      int w=tr.write(pcm,0,pcm.length);
      if(w<0)break;
     }
    }catch(Throwable ignored){
    }finally{
     if(activeTrack==tr)activeTrack=null;
     if(tr!=null){try{tr.pause();tr.flush();tr.stop();}catch(Throwable ignored){}try{tr.release();}catch(Throwable ignored){}}
    }
   },"gmusic-ear-cal");
   thread.setDaemon(true);
   thread.start();
  }

  void playTone(double freqHz,float amp,int chMode){
   targetFreq=Math.max(30.0,Math.min(16000.0,freqHz));
   channelMode=chMode;
   targetAmp=Math.max(0.0f,Math.min(0.28f,amp));
   start();
  }
  void silence(){targetAmp=0.0f;}
  synchronized void stop(){
   running=false;
   targetAmp=0.0f;
   AudioTrack tr=activeTrack;
   if(tr!=null){try{tr.pause();tr.flush();tr.stop();}catch(Throwable ignored){}}
   Thread t=thread;
   thread=null;
   if(t!=null){t.interrupt();try{t.join(250);}catch(InterruptedException ignored){}}
  }
 }

 static void show(MainActivity act,PlayerService service,Runnable onApplied){
  if(act==null || act.isFinishing() || act.isDestroyed())return;
  final boolean wasPlaying=(service!=null && service.playing());
  if(service!=null)service.releaseUacForCalibration();

  EarCalibration saved=EarCalibration.load(act);
  final ToneGen gen=new ToneGen();
  final Runnable pauseCleanup=gen::stop;
  act.registerPauseCleanup(pauseCleanup);

  final int[] earTarget={saved.isAsymmetric()?1:0}; // 0=both synced, 1=left ear, 2=right ear
  final int[] leftHz={saved.leftPeak1Hz>=3500?saved.leftPeak1Hz:7600};
  final int[] leftCutTenths={saved.hasLeftPeak1()?(int)Math.round(-saved.leftPeak1CutDb*10.0):35};
  final int[] rightHz={saved.rightPeak1Hz>=3500?saved.rightPeak1Hz:7600};
  final int[] rightCutTenths={saved.hasRightPeak1()?(int)Math.round(-saved.rightPeak1CutDb*10.0):35};
  final boolean[] usePeak2={saved.hasPeak2()};
  final int[] peak2Hz={saved.peak2Hz>=3500?saved.peak2Hz:5400};
  final int[] peak2CutTenths={saved.hasPeak2()?(int)Math.round(-saved.peak2CutDb*10.0):25};
  final int[] subGainTenths={saved.hasSub55()?(int)Math.round(saved.sub55GainDb*10.0):15};
  final int[] balSteps={HiFiDsp.load(act).balanceSteps};
  final int[] activeProbe={0}; // 0=none, 1=peak1, 2=peak2, 3=55Hz, 4=500Hz, 5=L 1k, 6=R 1k
  final boolean[] pinkMode={true};

  ScrollView scroll=new ScrollView(act);
  LinearLayout box=new LinearLayout(act);
  box.setOrientation(LinearLayout.VERTICAL);
  box.setPadding(act.dp(16),act.dp(8),act.dp(16),act.dp(8));
  scroll.addView(box);

  TextView intro=act.text("默认使用 1/3 倍频窄带粉噪扫频（无纯音驻波刺耳感），支持左右耳独立校准；保存为独立耳道层，不会覆盖你的 AutoEQ / B&K 5128 PEQ。",12,0xffc8c8d2);
  intro.setGravity(Gravity.LEFT);intro.setLineSpacing(0,1.25f);intro.setPadding(act.dp(4),0,act.dp(4),act.dp(6));
  box.addView(intro);

  // Probe signal toggle: 1/3-Octave Pink Noise (Recommended) vs Pure Sine
  LinearLayout probeRow=new LinearLayout(act);
  Button pinkBtn=act.button("1/3倍频粉噪（推荐）",()->{});
  Button sineBtn=act.button("传统纯正弦波",()->{});
  pinkBtn.setTextSize(11.5f);sineBtn.setTextSize(11.5f);
  act.addButton(probeRow,pinkBtn);act.addButton(probeRow,sineBtn);
  box.addView(probeRow);

  // --- Step 1: Independent L/R ear-canal resonance peak (4,000 - 11,500 Hz) ---
  TextView s1Title=act.text("第 1 步 · 找耳道刺耳峰（4kHz – 11.5kHz）",13,0xff9ee8c7);
  s1Title.setGravity(Gravity.LEFT);s1Title.setPadding(act.dp(4),act.dp(6),act.dp(4),act.dp(2));
  box.addView(s1Title);

  LinearLayout earRow=new LinearLayout(act);
  Button earBothBtn=act.button("双耳同步",()->{});
  Button earLeftBtn=act.button("仅左耳",()->{});
  Button earRightBtn=act.button("仅右耳",()->{});
  earBothBtn.setTextSize(11.5f);earLeftBtn.setTextSize(11.5f);earRightBtn.setTextSize(11.5f);
  act.addButton(earRow,earBothBtn);act.addButton(earRow,earLeftBtn);act.addButton(earRow,earRightBtn);
  box.addView(earRow);

  TextView s1Val=act.text("",12,Color.WHITE);s1Val.setGravity(Gravity.LEFT);UiStyle.applyTabular(s1Val);
  s1Val.setPadding(act.dp(4),act.dp(2),act.dp(4),act.dp(2));
  box.addView(s1Val);

  SeekBar p1Bar=new SeekBar(act);p1Bar.setMax(150); // 4000 + p*50 Hz -> 4000..11500 Hz
  p1Bar.setProgressTintList(ColorStateList.valueOf(0xff6cd9a8));p1Bar.setThumbTintList(ColorStateList.valueOf(0xff6cd9a8));
  box.addView(p1Bar,new LinearLayout.LayoutParams(-1,act.dp(34)));

  TextView p1CutLabel=act.text("",11,0xffb4c4bc);p1CutLabel.setGravity(Gravity.LEFT);UiStyle.applyTabular(p1CutLabel);
  p1CutLabel.setPadding(act.dp(4),act.dp(2),act.dp(4),0);
  box.addView(p1CutLabel);
  SeekBar p1CutBar=new SeekBar(act);p1CutBar.setMax(12); // 0..-6.0 dB (0.5 step)
  p1CutBar.setProgressTintList(ColorStateList.valueOf(Color.WHITE));p1CutBar.setThumbTintList(ColorStateList.valueOf(Color.WHITE));
  box.addView(p1CutBar,new LinearLayout.LayoutParams(-1,act.dp(32)));

  LinearLayout p1Row=new LinearLayout(act);
  Button p1PlayBtn=act.button("发声扫频（边拖边找最突兀点）",()->{});
  Button p1StopBtn=act.button("静音",()->{activeProbe[0]=0;gen.silence();});
  act.addButton(p1Row,p1PlayBtn);act.addButton(p1Row,p1StopBtn);
  box.addView(p1Row);

  // Optional Peak #2 toggle + slider
  CheckedTextView p2Toggle=(CheckedTextView)act.getLayoutInflater().inflate(android.R.layout.simple_list_item_multiple_choice,box,false);
  p2Toggle.setText("追加第 2 个刺耳峰点（可选，如 5.5k / 9.5k）");
  p2Toggle.setTextColor(0xffd4d4dc);p2Toggle.setTextSize(12);p2Toggle.setPadding(act.dp(6),act.dp(4),act.dp(6),act.dp(4));
  p2Toggle.setChecked(usePeak2[0]);
  box.addView(p2Toggle);
  final LinearLayout p2Box=new LinearLayout(act);p2Box.setOrientation(LinearLayout.VERTICAL);p2Box.setVisibility(usePeak2[0]?View.VISIBLE:View.GONE);
  box.addView(p2Box);
  TextView s2Val=act.text("",12,Color.WHITE);s2Val.setGravity(Gravity.LEFT);UiStyle.applyTabular(s2Val);s2Val.setPadding(act.dp(4),0,act.dp(4),act.dp(2));
  p2Box.addView(s2Val);
  SeekBar p2Bar=new SeekBar(act);p2Bar.setMax(150);p2Bar.setProgress(Math.max(0,Math.min(150,(peak2Hz[0]-4000)/50)));
  p2Bar.setProgressTintList(ColorStateList.valueOf(0xff6cd9a8));p2Bar.setThumbTintList(ColorStateList.valueOf(0xff6cd9a8));
  p2Box.addView(p2Bar,new LinearLayout.LayoutParams(-1,act.dp(32)));
  Button p2PlayBtn=act.button("试听第 2 峰点",()->{});
  p2Box.addView(p2PlayBtn,new LinearLayout.LayoutParams(-1,act.dp(38)){{setMargins(act.dp(4),act.dp(2),act.dp(4),act.dp(4));}});

  box.addView(act.hairlineDivider());

  // --- Step 2: Sub-bass seal match (55 Hz vs 500 Hz) ---
  TextView s2Title=act.text("第 2 步 · 测当前耳套低频密封（55Hz 对比 500Hz）",13,0xff9ee8c7);
  s2Title.setGravity(Gravity.LEFT);s2Title.setPadding(act.dp(4),act.dp(4),act.dp(4),act.dp(2));
  box.addView(s2Title);
  TextView subLabel=act.text("",12,Color.WHITE);subLabel.setGravity(Gravity.LEFT);UiStyle.applyTabular(subLabel);
  subLabel.setPadding(act.dp(4),0,act.dp(4),act.dp(2));
  box.addView(subLabel);
  LinearLayout subTestRow=new LinearLayout(act);
  Button sub55Btn=act.button("播 55Hz 低音",()->{});
  Button sub500Btn=act.button("播 500Hz 参考",()->{});
  act.addButton(subTestRow,sub55Btn);act.addButton(subTestRow,sub500Btn);
  box.addView(subTestRow);
  SeekBar subBar=new SeekBar(act);subBar.setMax(13); // -2.0 .. +4.5 dB (0.5 step)
  subBar.setProgress(Math.max(0,Math.min(13,(subGainTenths[0]+20)/5)));
  subBar.setProgressTintList(ColorStateList.valueOf(Color.WHITE));subBar.setThumbTintList(ColorStateList.valueOf(Color.WHITE));
  box.addView(subBar,new LinearLayout.LayoutParams(-1,act.dp(34)));

  box.addView(act.hairlineDivider());

  // --- Step 3: L/R balance check ---
  TextView s3Title=act.text("第 3 步 · 左右耳平衡微调（1kHz 交替试听）",13,0xff9ee8c7);
  s3Title.setGravity(Gravity.LEFT);s3Title.setPadding(act.dp(4),act.dp(4),act.dp(4),act.dp(2));
  box.addView(s3Title);
  TextView balLabel=act.text("",12,Color.WHITE);balLabel.setGravity(Gravity.LEFT);UiStyle.applyTabular(balLabel);
  balLabel.setPadding(act.dp(4),0,act.dp(4),act.dp(2));
  box.addView(balLabel);
  LinearLayout balRow=new LinearLayout(act);
  Button balLBtn=act.button("左耳 1kHz",()->{activeProbe[0]=5;gen.playTone(1000.0,0.08f,1);});
  Button balRBtn=act.button("右耳 1kHz",()->{activeProbe[0]=6;gen.playTone(1000.0,0.08f,2);});
  Button balMuteBtn=act.button("静音",()->{activeProbe[0]=0;gen.silence();});
  act.addButton(balRow,balLBtn);act.addButton(balRow,balRBtn);act.addButton(balRow,balMuteBtn);
  box.addView(balRow);
  SeekBar balBar=new SeekBar(act);balBar.setMax(16);balBar.setProgress(Math.max(0,Math.min(16,balSteps[0]+8)));
  balBar.setProgressTintList(ColorStateList.valueOf(Color.WHITE));balBar.setThumbTintList(ColorStateList.valueOf(Color.WHITE));
  box.addView(balBar,new LinearLayout.LayoutParams(-1,act.dp(34)));

  final int mint=0xff6cd9a8;
  final Runnable syncUi=()->{
   int et=earTarget[0];
   int curHz=(et==2)?rightHz[0]:leftHz[0];
   int curCut=(et==2)?rightCutTenths[0]:leftCutTenths[0];
   pinkBtn.setTextColor(pinkMode[0]?0xff0a0a0c:Color.WHITE);
   pinkBtn.setBackground(pinkMode[0]?UiStyle.roundedBg(act,mint,10):UiStyle.roundedStrokeBg(act,UiStyle.SURFACE_SUBTLE,UiStyle.BORDER,0.8f,10));
   sineBtn.setTextColor(!pinkMode[0]?0xff0a0a0c:Color.WHITE);
   sineBtn.setBackground(!pinkMode[0]?UiStyle.roundedBg(act,mint,10):UiStyle.roundedStrokeBg(act,UiStyle.SURFACE_SUBTLE,UiStyle.BORDER,0.8f,10));
   Button[] eBtns={earBothBtn,earLeftBtn,earRightBtn};
   for(int i=0;i<eBtns.length;i++){
    boolean sel=(i==et);
    eBtns[i].setTextColor(sel?0xff0a0a0c:Color.WHITE);
    eBtns[i].setBackground(sel?UiStyle.roundedBg(act,mint,10):UiStyle.roundedStrokeBg(act,UiStyle.SURFACE_SUBTLE,UiStyle.BORDER,0.8f,10));
   }
   if(!p1Bar.isPressed())p1Bar.setProgress(Math.max(0,Math.min(150,(curHz-4000)/50)));
   if(!p1CutBar.isPressed())p1CutBar.setProgress(Math.max(0,Math.min(12,curCut/5)));
   String earSummary=(et==0)
    ?String.format(Locale.US,"双耳主峰：%d Hz（削峰 -%.1f dB）",leftHz[0],leftCutTenths[0]/10.0)
    :String.format(Locale.US,"左耳 %d Hz(-%.1fdB)  ·  右耳 %d Hz(-%.1fdB)",leftHz[0],leftCutTenths[0]/10.0,rightHz[0],rightCutTenths[0]/10.0);
   s1Val.setText(earSummary);
   p1CutLabel.setText((et==1?"左耳":(et==2?"右耳":"双耳"))+"削峰深度："+String.format(Locale.US,"-%.1f dB",curCut/10.0)+"（0 = 不削）");
   s2Val.setText("第 2 峰点："+peak2Hz[0]+" Hz（削峰 "+String.format(Locale.US,"-%.1f dB",peak2CutTenths[0]/10.0)+"）");
   double sg=subGainTenths[0]/10.0;
   subLabel.setText("55Hz 耳套密封补偿："+String.format(Locale.US,"%+.1f dB",sg)+(sg>=2.0?"（适合 IE 200 原装浅插）":(sg<=0.0?"（密封良好无需多补）":"")));
   balLabel.setText("左右耳偏置："+HiFiDsp.balanceLabel(balSteps[0]));
  };
  syncUi.run();

  pinkBtn.setOnClickListener(v->{pinkMode[0]=true;gen.setPinkNoise(true);syncUi.run();});
  sineBtn.setOnClickListener(v->{pinkMode[0]=false;gen.setPinkNoise(false);syncUi.run();});
  earBothBtn.setOnClickListener(v->{
   earTarget[0]=0;rightHz[0]=leftHz[0];rightCutTenths[0]=leftCutTenths[0];syncUi.run();
   if(activeProbe[0]==1)gen.playTone(leftHz[0],0.06f,0);
  });
  earLeftBtn.setOnClickListener(v->{
   earTarget[0]=1;syncUi.run();
   if(activeProbe[0]==1)gen.playTone(leftHz[0],0.06f,1);
  });
  earRightBtn.setOnClickListener(v->{
   earTarget[0]=2;syncUi.run();
   if(activeProbe[0]==1)gen.playTone(rightHz[0],0.06f,2);
  });

  p1Bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
   public void onStartTrackingTouch(SeekBar s){}public void onStopTrackingTouch(SeekBar s){}
   public void onProgressChanged(SeekBar s,int p,boolean u){
    if(!u)return;
    int hz=4000+p*50;
    if(earTarget[0]==0){leftHz[0]=hz;rightHz[0]=hz;}
    else if(earTarget[0]==1)leftHz[0]=hz;
    else rightHz[0]=hz;
    syncUi.run();
    if(activeProbe[0]==1)gen.playTone(hz,0.06f,earTarget[0]);
   }
  });
  p1CutBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
   public void onStartTrackingTouch(SeekBar s){}public void onStopTrackingTouch(SeekBar s){}
   public void onProgressChanged(SeekBar s,int p,boolean u){
    if(!u)return;
    int cut=p*5;
    if(earTarget[0]==0){leftCutTenths[0]=cut;rightCutTenths[0]=cut;}
    else if(earTarget[0]==1)leftCutTenths[0]=cut;
    else rightCutTenths[0]=cut;
    syncUi.run();
   }
  });
  p1PlayBtn.setOnClickListener(v->{
   activeProbe[0]=1;
   int hz=(earTarget[0]==2)?rightHz[0]:leftHz[0];
   gen.playTone(hz,0.06f,earTarget[0]);
  });
  p2Toggle.setOnClickListener(v->{usePeak2[0]=!usePeak2[0];p2Toggle.setChecked(usePeak2[0]);p2Box.setVisibility(usePeak2[0]?View.VISIBLE:View.GONE);});
  p2Bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
   public void onStartTrackingTouch(SeekBar s){}public void onStopTrackingTouch(SeekBar s){}
   public void onProgressChanged(SeekBar s,int p,boolean u){
    if(!u)return;
    peak2Hz[0]=4000+p*50;syncUi.run();
    if(activeProbe[0]==2)gen.playTone(peak2Hz[0],0.06f,0);
   }
  });
  p2PlayBtn.setOnClickListener(v->{activeProbe[0]=2;gen.playTone(peak2Hz[0],0.06f,0);});
  sub55Btn.setOnClickListener(v->{activeProbe[0]=3;gen.playTone(55.0,0.16f,0);});
  sub500Btn.setOnClickListener(v->{activeProbe[0]=4;gen.playTone(500.0,0.08f,0);});
  subBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
   public void onStartTrackingTouch(SeekBar s){}public void onStopTrackingTouch(SeekBar s){}
   public void onProgressChanged(SeekBar s,int p,boolean u){if(!u)return;subGainTenths[0]=-20+p*5;syncUi.run();}
  });
  balBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
   public void onStartTrackingTouch(SeekBar s){}public void onStopTrackingTouch(SeekBar s){}
   public void onProgressChanged(SeekBar s,int p,boolean u){if(!u)return;balSteps[0]=p-8;syncUi.run();}
  });

  AlertDialog.Builder bld=new AlertDialog.Builder(act)
   .setTitle("60 秒个人耳道声学校准")
   .setView(scroll)
   .setPositiveButton("启用独立耳道校准",(d,w)->{
    gen.stop();
    EarCalibration cal=new EarCalibration(
     true,
     leftHz[0],-leftCutTenths[0]/10.0,
     rightHz[0],-rightCutTenths[0]/10.0,
     usePeak2[0]?peak2Hz[0]:0,usePeak2[0]?(-peak2CutTenths[0]/10.0):0.0,
     subGainTenths[0]/10.0
    );
    EarCalibration.save(act,cal);
    HiFiDsp.Config cur=HiFiDsp.load(act);
    if(cur.balanceSteps!=balSteps[0]){
     HiFiDsp.save(act,cur.withTones(cur.bassDb,cur.vocalDb,cur.deessDb,cur.airDb,balSteps[0]));
    }
    if(service!=null){service.refreshDsp();if(wasPlaying)service.resume();}
    if(onApplied!=null)onApplied.run();
    act.toast("已叠加独立耳道校准（保留原 PEQ）："+cal.summary());
   })
   .setNegativeButton("取消",(d,w)->{gen.stop();if(wasPlaying && service!=null)service.resume();});
  if(saved.isActive()){
   bld.setNeutralButton("关闭校准",(d,w)->{
    gen.stop();
    EarCalibration.setEnabled(act,false);
    if(service!=null){service.refreshDsp();if(wasPlaying)service.resume();}
    if(onApplied!=null)onApplied.run();
   });
  }
  AlertDialog dlg=bld.create();
  dlg.setOnDismissListener(d->{act.unregisterPauseCleanup(pauseCleanup);gen.stop();});
  act.showStyled(dlg);
 }
}
