package cn.pulse.player;

import android.app.AlertDialog;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

/**
 * Minimalist dark editorial "学习专注模式" panel (purely acoustic, 4 neuroscience-backed controls, zero Pomodoro bloat).
 */
final class StudyModeUi {
 private static final int ACCENT=0xff7ec8a8;
 private static final int ACCENT_BG=0x247ec8a8;
 private static final int ACCENT_STROKE=0x807ec8a8;

 private StudyModeUi(){}

 static void show(final MainActivity act,final PlayerService service){
  if(act==null || act.isFinishing() || act.isDestroyed())return;
  if(service==null){act.toast("播放器正在连接");return;}

  final int maxH=Math.max(UiStyle.dp(act,340),act.getResources().getDisplayMetrics().heightPixels*74/100);
  ScrollView scroll=UiStyle.makeMaxHeightScrollView(act,maxH);
  LinearLayout box=new LinearLayout(act);
  box.setOrientation(LinearLayout.VERTICAL);
  box.setPadding(UiStyle.dp(act,16),UiStyle.dp(act,8),UiStyle.dp(act,16),UiStyle.dp(act,12));
  scroll.addView(box);

  // Status summary
  final TextView statusTitle=makeText(act,"",13.5f,Color.WHITE);
  final TextView statusSub=makeText(act,"",11.5f,UiStyle.TEXT_SUB);
  statusSub.setLineSpacing(0,1.25f);
  LinearLayout statusBox=new LinearLayout(act);
  statusBox.setOrientation(LinearLayout.VERTICAL);
  statusBox.setBackground(UiStyle.roundedStrokeBg(act,UiStyle.SURFACE_SUBTLE,UiStyle.BORDER,0.8f,10));
  statusBox.setPadding(UiStyle.dp(act,12),UiStyle.dp(act,10),UiStyle.dp(act,12),UiStyle.dp(act,10));
  statusBox.addView(statusTitle);
  LinearLayout.LayoutParams subLp=new LinearLayout.LayoutParams(-1,-2);
  subLp.topMargin=UiStyle.dp(act,3);
  statusBox.addView(statusSub,subLp);
  LinearLayout.LayoutParams stLp=new LinearLayout.LayoutParams(-1,-2);
  stLp.bottomMargin=UiStyle.dp(act,10);
  box.addView(statusBox,stLp);

  final Button primaryBtn=makeFlatBtn(act,"");
  LinearLayout.LayoutParams pLp=new LinearLayout.LayoutParams(-1,UiStyle.dp(act,42));
  pLp.bottomMargin=UiStyle.dp(act,6);
  box.addView(primaryBtn,pLp);

  final Button exitAmbBtn=makeFlatBtn(act,"退出纯掩蔽声景 · 回到歌曲");
  LinearLayout.LayoutParams eaLp=new LinearLayout.LayoutParams(-1,UiStyle.dp(act,38));
  eaLp.bottomMargin=UiStyle.dp(act,8);
  box.addView(exitAmbBtn,eaLp);

  // Control 1: Steady anti-distraction
  box.addView(sectionLabel(act,"1 · 稳态抗干扰与久听护耳"));
  final Button steadyBtn=makeToggleRow(act);
  LinearLayout.LayoutParams sfLp=new LinearLayout.LayoutParams(-1,-2);
  sfLp.topMargin=UiStyle.dp(act,6);
  box.addView(steadyBtn,sfLp);

  box.addView(spacedDivider(act));

  // Control 2: Vocal Recede (HPSS 0-MB)
  box.addView(sectionLabel(act,"2 · 人声处理（听纯音乐请选第一项）"));
  final Button[] vocBtns=new Button[3];
  LinearLayout vocRow=new LinearLayout(act);
  LinearLayout.LayoutParams vrLp=new LinearLayout.LayoutParams(-1,-2);
  vrLp.topMargin=UiStyle.dp(act,6);
  box.addView(vocRow,vrLp);
  for(int i=0;i<3;i++){
   Button b=makePill(act,StudyMode.VOCAL_NAMES[i]);
   vocBtns[i]=b;
   LinearLayout.LayoutParams blp=new LinearLayout.LayoutParams(0,UiStyle.dp(act,36),1f);
   if(i>0)blp.leftMargin=UiStyle.dp(act,6);
   vocRow.addView(b,blp);
  }
  final TextView vocHint=makeText(act,"",11f,UiStyle.TEXT_SUB);
  vocHint.setPadding(UiStyle.dp(act,2),UiStyle.dp(act,6),UiStyle.dp(act,2),0);
  box.addView(vocHint);

  box.addView(spacedDivider(act));

  // Control 3: 16 Hz Beta Rapid AM (Woods & Loui 2024)
  box.addView(sectionLabel(act,"3 · 16Hz 神经锁相（走神日可选辅助）"));
  final String[] betaLabels={"关闭（默认）","16Hz 轻度","16Hz 标准"};
  final Button[] betaBtns=new Button[3];
  LinearLayout betaRow=new LinearLayout(act);
  LinearLayout.LayoutParams brLp=new LinearLayout.LayoutParams(-1,-2);
  brLp.topMargin=UiStyle.dp(act,6);
  box.addView(betaRow,brLp);
  for(int i=0;i<3;i++){
   Button b=makePill(act,betaLabels[i]);
   betaBtns[i]=b;
   LinearLayout.LayoutParams blp=new LinearLayout.LayoutParams(0,UiStyle.dp(act,36),1f);
   if(i>0)blp.leftMargin=UiStyle.dp(act,6);
   betaRow.addView(b,blp);
  }
  final TextView betaHint=makeText(act,"",11f,UiStyle.TEXT_SUB);
  betaHint.setPadding(UiStyle.dp(act,2),UiStyle.dp(act,6),UiStyle.dp(act,2),0);
  box.addView(betaHint);

  box.addView(spacedDivider(act));

  // Control 4: Dormitory / Library Speech-Shaped Masking
  box.addView(sectionLabel(act,"4 · 宿舍 / 自习室语声掩蔽（0 MB 实时合成）"));
  final Button[] ambBtns=new Button[StudyMode.AMBIENT_OPTIONS.length];
  LinearLayout ambRow=new LinearLayout(act);
  LinearLayout.LayoutParams arLp=new LinearLayout.LayoutParams(-1,-2);
  arLp.topMargin=UiStyle.dp(act,6);
  box.addView(ambRow,arLp);
  for(int i=0;i<StudyMode.AMBIENT_OPTIONS.length;i++){
   Button b=makePill(act,StudyMode.AMBIENT_LABELS[i]);
   ambBtns[i]=b;
   LinearLayout.LayoutParams blp=new LinearLayout.LayoutParams(0,UiStyle.dp(act,36),1f);
   if(i>0)blp.leftMargin=UiStyle.dp(act,6);
   ambRow.addView(b,blp);
  }
  final TextView ambHint=makeText(act,"",11f,UiStyle.TEXT_SUB);
  ambHint.setPadding(UiStyle.dp(act,2),UiStyle.dp(act,6),UiStyle.dp(act,2),0);
  box.addView(ambHint);

  final LinearLayout mixWrap=new LinearLayout(act);
  mixWrap.setOrientation(LinearLayout.VERTICAL);
  box.addView(mixWrap);
  final TextView mixLabel=makeText(act,"",12f,0xffd6d6de);
  UiStyle.applyTabular(mixLabel);
  mixLabel.setPadding(UiStyle.dp(act,2),UiStyle.dp(act,6),0,0);
  mixWrap.addView(mixLabel);
  final SeekBar mixBar=new SeekBar(act);
  mixBar.setMin(5);mixBar.setMax(55);
  mixBar.setProgressTintList(ColorStateList.valueOf(ACCENT));
  mixBar.setThumbTintList(ColorStateList.valueOf(ACCENT));
  mixWrap.addView(mixBar,new LinearLayout.LayoutParams(-1,UiStyle.dp(act,36)));
  final Button soloBtn=makeFlatBtn(act,"纯听当前掩蔽声景（不播歌曲）");
  LinearLayout.LayoutParams sbLp=new LinearLayout.LayoutParams(-1,UiStyle.dp(act,38));
  sbLp.topMargin=UiStyle.dp(act,2);
  mixWrap.addView(soloBtn,sbLp);

  TextView note=makeText(act,
   "循证说明：依据 2025 NYAS 与认知声学研究，稳态低起伏纯音乐最不易抢占工作记忆；16Hz 柔和幅调源于 Commun. Biol. 2024，敏感耳可保持关闭。",
   10.5f,UiStyle.TEXT_MUTED);
  note.setLineSpacing(0,1.3f);
  note.setPadding(UiStyle.dp(act,2),UiStyle.dp(act,12),UiStyle.dp(act,2),0);
  box.addView(note);

  final Runnable[] syncRef=new Runnable[1];
  syncRef[0]=()->{
   boolean active=service.studyModeActive();
   boolean steady=StudyMode.steadyEnabled(act);
   int vm=StudyMode.vocalMode(act);
   int bm=StudyMode.betaModMode(act);
   int am=StudyMode.ambientType(act);
   int mix=StudyMode.ambientMixPct(act);

   if(active){
    statusTitle.setText("学习专注模式运行中");
    statusTitle.setTextColor(ACCENT);
    statusSub.setText(StudyMode.compactSummary(act)+" · 与睡眠模式自动互斥");
    stylePrimaryBtn(act,primaryBtn,true,"退出学习模式（恢复白天原调音）");
   }else{
    statusTitle.setText("学习专注模式未开启");
    statusTitle.setTextColor(Color.WHITE);
    statusSub.setText("无损实时叠层生效，退出后 100% 还原你原来的调音预设");
    stylePrimaryBtn(act,primaryBtn,false,"开启学习专注模式");
   }

   exitAmbBtn.setVisibility((service.isAmbientOnlyActive() && active)?View.VISIBLE:View.GONE);
   styleFlatNeutral(act,exitAmbBtn);

   steadyBtn.setText(UiStyle.twoLineText(
    "纯音乐稳态护耳与防跳戏："+(steady?"已开启":"已关闭"),
    "双向抚平古典/钢琴强弱巨差 · 柔化突兀起音 · 3.4k/9k 省力防疲劳 · 维也纳厅自动控混响",
    steady?Color.WHITE:UiStyle.TEXT_SUB,UiStyle.TEXT_MUTED));
   styleToggleRow(act,steadyBtn,steady);

   for(int i=0;i<3;i++)stylePill(act,vocBtns[i],i==vm);
   vocHint.setText(vm==StudyMode.VOCAL_ORIG?"完整保留钢琴/小提琴中置结像（听纯音乐、古典、OST 强烈推荐）"
    :(vm==StudyMode.VOCAL_SOFT?"柔化人声 -7.5 dB · 听熟悉流行歌单时大幅降低歌词阅读干扰"
    :"仅留伴奏 -12 dB · 通过 0 MB HPSS 物理分轨尽量隐去人声"));

   for(int i=0;i<3;i++)stylePill(act,betaBtns[i],i==bm);
   betaHint.setText(bm==StudyMode.BETA_OFF?"已关闭 · 零调制，保持纯正自然听感"
    :(bm==StudyMode.BETA_LIGHT?"轻度 14% 柔和 16Hz 正弦幅调 · 温和提神且不突兀"
    :"标准 24% 柔和 16Hz 正弦幅调 · 适合极易走神的高强度复习"));

   for(int i=0;i<StudyMode.AMBIENT_OPTIONS.length;i++){
    stylePill(act,ambBtns[i],StudyMode.AMBIENT_OPTIONS[i]==am);
   }
   ambHint.setText(am==SleepAmbientEngine.OFF?"关闭环境掩蔽，仅听音乐本身"
    :(am==SleepAmbientEngine.SPEECH_MASK?"低音语声掩蔽（SSN）· 针对人声辅音区设计，低音量即可模糊周围交谈声"
    :"自然轻雨声 · 温暖柔低通雨幕，隔离宿舍与自习室杂音"));
   mixWrap.setVisibility(am>SleepAmbientEngine.OFF?View.VISIBLE:View.GONE);
   mixLabel.setText("掩蔽声景混入比例  "+mix+"%");
   if(!mixBar.isPressed() && mixBar.getProgress()!=mix)mixBar.setProgress(mix);
   styleFlatNeutral(act,soloBtn);
  };

  primaryBtn.setOnClickListener(v->{
   if(service.studyModeActive()){
    service.stopStudyMode();
    act.toast("已退出学习专注模式，已还原原调音");
   }else{
    service.startStudyMode();
    act.toast("学习专注模式已开启");
   }
   syncRef[0].run();
   act.refresh();
  });

  exitAmbBtn.setOnClickListener(v->{
   service.exitAmbientTrack();
   act.toast("已退出纯掩蔽声景");
   syncRef[0].run();
   act.refresh();
  });

  steadyBtn.setOnClickListener(v->{
   StudyMode.setSteadyEnabled(act,!StudyMode.steadyEnabled(act));
   service.applyStudySettingsChanged();
   syncRef[0].run();
   act.refresh();
  });

  for(int i=0;i<3;i++){
   final int mode=i;
   vocBtns[i].setOnClickListener(v->{
    StudyMode.setVocalMode(act,mode);
    if(mode>StudyMode.VOCAL_ORIG && !service.studyModeActive())service.startStudyMode();
    else service.applyStudySettingsChanged();
    syncRef[0].run();
    act.refresh();
   });
  }

  for(int i=0;i<3;i++){
   final int mode=i;
   betaBtns[i].setOnClickListener(v->{
    StudyMode.setBetaModMode(act,mode);
    if(mode>StudyMode.BETA_OFF && !service.studyModeActive())service.startStudyMode();
    else service.applyStudySettingsChanged();
    syncRef[0].run();
    act.refresh();
   });
  }

  for(int i=0;i<StudyMode.AMBIENT_OPTIONS.length;i++){
   final int type=StudyMode.AMBIENT_OPTIONS[i];
   ambBtns[i].setOnClickListener(v->{
    StudyMode.setAmbientType(act,type);
    if(type>SleepAmbientEngine.OFF && !service.studyModeActive())service.startStudyMode();
    else service.applyStudySettingsChanged();
    syncRef[0].run();
    act.refresh();
   });
  }

  mixBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
   public void onStartTrackingTouch(SeekBar s){}
   public void onStopTrackingTouch(SeekBar s){}
   public void onProgressChanged(SeekBar s,int p,boolean user){
    if(!user)return;
    StudyMode.setAmbientMixPct(act,p);
    mixLabel.setText("掩蔽声景混入比例  "+p+"%");
    service.applyStudySettingsChanged();
   }
  });

  soloBtn.setOnClickListener(v->{
   int am=StudyMode.ambientType(act);
   if(am<=SleepAmbientEngine.OFF)am=SleepAmbientEngine.SPEECH_MASK;
   service.playAmbientOnly(am,false);
   act.toast("已启动纯掩蔽声景："+SleepAmbientEngine.NAMES[am]);
   syncRef[0].run();
   act.refresh();
  });

  syncRef[0].run();
  act.showStyled(new AlertDialog.Builder(act)
   .setTitle("学习专注模式")
   .setView(scroll)
   .setNegativeButton("关闭",null)
   .create());
 }

 private static TextView makeText(MainActivity act,String s,float sp,int color){
  TextView tv=new TextView(act);
  tv.setText(s);tv.setTextSize(sp);tv.setTextColor(color);
  return tv;
 }
 private static TextView sectionLabel(MainActivity act,String s){
  TextView tv=makeText(act,s,11.5f,UiStyle.TEXT_SUB);
  tv.setPadding(UiStyle.dp(act,2),UiStyle.dp(act,2),UiStyle.dp(act,2),0);
  return tv;
 }
 private static View spacedDivider(MainActivity act){
  View v=UiStyle.makeDivider(act,0);
  LinearLayout.LayoutParams lp=(LinearLayout.LayoutParams)v.getLayoutParams();
  lp.topMargin=UiStyle.dp(act,12);lp.bottomMargin=UiStyle.dp(act,10);
  v.setLayoutParams(lp);
  return v;
 }
 private static Button makePill(MainActivity act,String label){
  Button b=new Button(act);
  b.setAllCaps(false);b.setText(label);b.setTextSize(12f);
  b.setPadding(UiStyle.dp(act,4),0,UiStyle.dp(act,4),0);
  b.setMinimumHeight(0);b.setMinHeight(0);b.setMinimumWidth(0);b.setMinWidth(0);
  UiStyle.applyRipple(act,b,false);
  return b;
 }
 private static void stylePill(MainActivity act,Button b,boolean sel){
  b.setTextColor(sel?Color.WHITE:UiStyle.TEXT_SUB);
  b.setBackground(UiStyle.roundedStrokeBg(act,sel?ACCENT_BG:UiStyle.SURFACE_SUBTLE,sel?ACCENT_STROKE:UiStyle.BORDER,sel?1f:0.7f,8));
 }
 private static Button makeFlatBtn(MainActivity act,String label){
  Button b=new Button(act);
  b.setAllCaps(false);b.setText(label);b.setTextSize(13f);
  b.setMinimumHeight(0);b.setMinHeight(0);
  UiStyle.applyRipple(act,b,false);
  return b;
 }
 private static void stylePrimaryBtn(MainActivity act,Button b,boolean active,String label){
  b.setText(label);
  b.setTextColor(active?0xffe8b4b4:Color.WHITE);
  b.setBackground(UiStyle.roundedStrokeBg(act,active?0x24d87a7a:ACCENT_BG,active?0x66d87a7a:ACCENT_STROKE,1f,10));
 }
 private static void styleFlatNeutral(MainActivity act,Button b){
  b.setTextColor(0xffd8d8e0);
  b.setBackground(UiStyle.roundedStrokeBg(act,UiStyle.SURFACE_SUBTLE,UiStyle.BORDER,0.8f,9));
 }
 private static Button makeToggleRow(MainActivity act){
  Button b=new Button(act);
  b.setAllCaps(false);b.setGravity(Gravity.LEFT|Gravity.CENTER_VERTICAL);
  b.setTextSize(12.5f);b.setLineSpacing(0,1.2f);
  b.setPadding(UiStyle.dp(act,12),UiStyle.dp(act,9),UiStyle.dp(act,12),UiStyle.dp(act,9));
  b.setMinimumHeight(0);b.setMinHeight(0);
  UiStyle.applyRipple(act,b,false);
  return b;
 }
 private static void styleToggleRow(MainActivity act,Button b,boolean on){
  b.setBackground(UiStyle.roundedStrokeBg(act,on?ACCENT_BG:UiStyle.SURFACE_SUBTLE,on?ACCENT_STROKE:UiStyle.BORDER,0.8f,9));
 }
}
