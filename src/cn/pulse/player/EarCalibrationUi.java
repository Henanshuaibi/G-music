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
 * 60-Second Interactive Personal Ear-Canal Acoustic Calibration Wizard.
 *
 * Plays phase-continuous 48 kHz sine tones via AudioTrack so the listener can pinpoint:
 * 1. Their exact personal ear-canal resonance peak (4,000 - 11,000 Hz, plus optional secondary peak);
 * 2. Their actual ear-tip sub-bass seal (55 Hz vs 500 Hz loudness match — essential for IE 200 nozzle/tips);
 * 3. Subtle L/R ear sensitivity balance (1 kHz alternating tone).
 * Generates and activates a personalized 64-bit ParametricEq profile with safe automatic headroom preamp.
 */
final class EarCalibrationUi {
 private EarCalibrationUi(){}

 /** Pure builder for a personalized 64-bit calibration PEQ from measured ear-canal findings. */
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

 /** Smooth phase-continuous 48 kHz sine-tone generator for click-free frequency sweeping. */
 private static final class ToneGen {
  private volatile boolean running;
  private volatile double targetFreq=7500.0;
  private volatile float targetAmp=0.0f;
  private volatile int channelMode=0; // 0=both, 1=left, 2=right
  private Thread thread;
  private volatile AudioTrack activeTrack;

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
     double phase=0.0,curFreq=targetFreq,curAmp=0.0;
     while(running && !Thread.currentThread().isInterrupted()){
      double tf=targetFreq;
      double ta=targetAmp;
      int cm=channelMode;
      for(int i=0;i<pcm.length;i+=2){
       curFreq+=(tf-curFreq)*0.008;
       curAmp+=(ta-curAmp)*0.006;
       phase+=2.0*Math.PI*curFreq/sr;
       if(phase>=2.0*Math.PI)phase-=2.0*Math.PI;
       double s=Math.sin(phase)*curAmp;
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

  final ToneGen gen=new ToneGen();
  final Runnable pauseCleanup=gen::stop;
  act.registerPauseCleanup(pauseCleanup);
  final int[] peak1Hz={7600};
  final int[] peak1CutTenths={35}; // -3.5 dB
  final boolean[] usePeak2={false};
  final int[] peak2Hz={5400};
  final int[] peak2CutTenths={25}; // -2.5 dB
  final int[] subGainTenths={15};  // +1.5 dB (range -20..+45)
  final int[] balSteps={HiFiDsp.load(act).balanceSteps};
  final int[] activeProbe={0}; // 0=none, 1=peak1, 2=peak2, 3=55Hz, 4=500Hz, 5=L 1k, 6=R 1k

  ScrollView scroll=new ScrollView(act);
  LinearLayout box=new LinearLayout(act);
  box.setOrientation(LinearLayout.VERTICAL);
  box.setPadding(act.dp(16),act.dp(8),act.dp(16),act.dp(8));
  scroll.addView(box);

  TextView intro=act.text("请戴好当前耳机并把音量调到轻柔舒适位置，跟着下面 3 步做 60 秒声学扫频，自动生成只属于你这双耳朵与当前耳套的 64-bit 精准校准。",12,0xffc8c8d2);
  intro.setGravity(Gravity.LEFT);intro.setLineSpacing(0,1.25f);intro.setPadding(act.dp(4),0,act.dp(4),act.dp(8));
  box.addView(intro);

  // --- Step 1: Primary ear-canal resonance peak (4,000 - 11,000 Hz) ---
  TextView s1Title=act.text("第 1 步 · 找你的耳道刺耳峰（4kHz – 11kHz）",13,0xff9ee8c7);
  s1Title.setGravity(Gravity.LEFT);s1Title.setPadding(act.dp(4),act.dp(4),act.dp(4),act.dp(2));
  box.addView(s1Title);
  TextView s1Val=act.text("",12,Color.WHITE);s1Val.setGravity(Gravity.LEFT);UiStyle.applyTabular(s1Val);
  s1Val.setPadding(act.dp(4),0,act.dp(4),act.dp(2));
  box.addView(s1Val);

  SeekBar p1Bar=new SeekBar(act);p1Bar.setMax(140); // 4000 + p*50 Hz -> 4000..11000 Hz
  p1Bar.setProgress((peak1Hz[0]-4000)/50);
  p1Bar.setProgressTintList(ColorStateList.valueOf(0xff6cd9a8));p1Bar.setThumbTintList(ColorStateList.valueOf(0xff6cd9a8));
  box.addView(p1Bar,new LinearLayout.LayoutParams(-1,act.dp(34)));

  TextView p1CutLabel=act.text("",11,0xffb4c4bc);p1CutLabel.setGravity(Gravity.LEFT);UiStyle.applyTabular(p1CutLabel);
  p1CutLabel.setPadding(act.dp(4),act.dp(2),act.dp(4),0);
  box.addView(p1CutLabel);
  SeekBar p1CutBar=new SeekBar(act);p1CutBar.setMax(12); // 0..-6.0 dB (0.5 step)
  p1CutBar.setProgress(7); // -3.5 dB
  p1CutBar.setProgressTintList(ColorStateList.valueOf(Color.WHITE));p1CutBar.setThumbTintList(ColorStateList.valueOf(Color.WHITE));
  box.addView(p1CutBar,new LinearLayout.LayoutParams(-1,act.dp(32)));

  LinearLayout p1Row=new LinearLayout(act);
  Button p1PlayBtn=act.button("发声扫频（边拖边听最刺的点）",()->{});
  Button p1StopBtn=act.button("静音",()->{activeProbe[0]=0;gen.silence();});
  act.addButton(p1Row,p1PlayBtn);act.addButton(p1Row,p1StopBtn);
  box.addView(p1Row);

  // Optional Peak #2 toggle + slider
  CheckedTextView p2Toggle=(CheckedTextView)act.getLayoutInflater().inflate(android.R.layout.simple_list_item_multiple_choice,box,false);
  p2Toggle.setText("追加第 2 个刺耳峰点（可选，如 5.5k / 9.5k）");
  p2Toggle.setTextColor(0xffd4d4dc);p2Toggle.setTextSize(12);p2Toggle.setPadding(act.dp(6),act.dp(4),act.dp(6),act.dp(4));
  box.addView(p2Toggle);
  final LinearLayout p2Box=new LinearLayout(act);p2Box.setOrientation(LinearLayout.VERTICAL);p2Box.setVisibility(View.GONE);
  box.addView(p2Box);
  TextView s2Val=act.text("",12,Color.WHITE);s2Val.setGravity(Gravity.LEFT);UiStyle.applyTabular(s2Val);s2Val.setPadding(act.dp(4),0,act.dp(4),act.dp(2));
  p2Box.addView(s2Val);
  SeekBar p2Bar=new SeekBar(act);p2Bar.setMax(140);p2Bar.setProgress((peak2Hz[0]-4000)/50);
  p2Bar.setProgressTintList(ColorStateList.valueOf(0xff6cd9a8));p2Bar.setThumbTintList(ColorStateList.valueOf(0xff6cd9a8));
  p2Box.addView(p2Bar,new LinearLayout.LayoutParams(-1,act.dp(32)));
  Button p2PlayBtn=act.button("试听第 2 峰点纯音",()->{});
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
  subBar.setProgress(7); // +1.5 dB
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

  final Runnable syncLabels=()->{
   s1Val.setText("主刺耳峰点："+peak1Hz[0]+" Hz（柔和削峰 "+String.format(Locale.US,"-%.1f dB",peak1CutTenths[0]/10.0)+"）");
   p1CutLabel.setText("削峰柔化深度："+String.format(Locale.US,"-%.1f dB",peak1CutTenths[0]/10.0)+"（0 = 不削）");
   s2Val.setText("第 2 峰点："+peak2Hz[0]+" Hz（柔和削峰 "+String.format(Locale.US,"-%.1f dB",peak2CutTenths[0]/10.0)+"）");
   double sg=subGainTenths[0]/10.0;
   subLabel.setText("55Hz 耳套密封补偿："+String.format(Locale.US,"%+.1f dB",sg)+(sg>=2.0?"（适合 IE 200 原装浅插）":(sg<=0.0?"（密封良好无需多补）":"")));
   balLabel.setText("左右耳偏置："+HiFiDsp.balanceLabel(balSteps[0]));
  };
  syncLabels.run();

  p1Bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
   public void onStartTrackingTouch(SeekBar s){}public void onStopTrackingTouch(SeekBar s){}
   public void onProgressChanged(SeekBar s,int p,boolean u){
    peak1Hz[0]=4000+p*50;syncLabels.run();
    if(activeProbe[0]==1)gen.playTone(peak1Hz[0],0.055f,0);
   }
  });
  p1CutBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
   public void onStartTrackingTouch(SeekBar s){}public void onStopTrackingTouch(SeekBar s){}
   public void onProgressChanged(SeekBar s,int p,boolean u){peak1CutTenths[0]=p*5;syncLabels.run();}
  });
  p1PlayBtn.setOnClickListener(v->{activeProbe[0]=1;gen.playTone(peak1Hz[0],0.055f,0);});
  p2Toggle.setOnClickListener(v->{usePeak2[0]=!usePeak2[0];p2Toggle.setChecked(usePeak2[0]);p2Box.setVisibility(usePeak2[0]?View.VISIBLE:View.GONE);});
  p2Bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
   public void onStartTrackingTouch(SeekBar s){}public void onStopTrackingTouch(SeekBar s){}
   public void onProgressChanged(SeekBar s,int p,boolean u){
    peak2Hz[0]=4000+p*50;syncLabels.run();
    if(activeProbe[0]==2)gen.playTone(peak2Hz[0],0.055f,0);
   }
  });
  p2PlayBtn.setOnClickListener(v->{activeProbe[0]=2;gen.playTone(peak2Hz[0],0.055f,0);});
  sub55Btn.setOnClickListener(v->{activeProbe[0]=3;gen.playTone(55.0,0.16f,0);});
  sub500Btn.setOnClickListener(v->{activeProbe[0]=4;gen.playTone(500.0,0.08f,0);});
  subBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
   public void onStartTrackingTouch(SeekBar s){}public void onStopTrackingTouch(SeekBar s){}
   public void onProgressChanged(SeekBar s,int p,boolean u){subGainTenths[0]=-20+p*5;syncLabels.run();}
  });
  balBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
   public void onStartTrackingTouch(SeekBar s){}public void onStopTrackingTouch(SeekBar s){}
   public void onProgressChanged(SeekBar s,int p,boolean u){balSteps[0]=p-8;syncLabels.run();}
  });

  AlertDialog dlg=new AlertDialog.Builder(act)
   .setTitle("60 秒个人耳道声学校准")
   .setView(scroll)
   .setPositiveButton("生成我的专属校准",(d,w)->{
    gen.stop();
    ParametricEq peq=buildPersonalizedPeq(
     peak1Hz[0],-peak1CutTenths[0]/10.0,
     usePeak2[0]?peak2Hz[0]:0,usePeak2[0]?(-peak2CutTenths[0]/10.0):0.0,
     subGainTenths[0]/10.0
    );
    ParametricEq.save(act,peq);
    HiFiDsp.Config cur=HiFiDsp.load(act);
    HiFiDsp.save(act,cur.withPeq(peq).withTones(cur.bassDb,cur.vocalDb,cur.deessDb,cur.airDb,balSteps[0]));
    if(service!=null){service.refreshDsp();if(wasPlaying)service.resume();}
    if(onApplied!=null)onApplied.run();
    act.toast("已生成专属 64-bit 耳道校准："+peq.summary());
   })
   .setNegativeButton("取消",(d,w)->{gen.stop();if(wasPlaying && service!=null)service.resume();})
   .create();
  dlg.setOnDismissListener(d->{act.unregisterPauseCleanup(pauseCleanup);gen.stop();});
  act.showStyled(dlg);
 }
}
