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

  // Control 3: Neural Entrainment (16 Hz Beta AM — Woods & Loui 2024; 40 Hz Gamma Music — Yokota et al. 2024)
  box.addView(sectionLabel(act,"3 · 神经锁相专注（16Hz Beta / 40Hz Gamma）"));
  final String[] betaLabels={"关闭（默认）","16Hz 轻度","16Hz 标准","40Hz Gamma"};
  final Button[] betaBtns=new Button[betaLabels.length];
  for(int r=0;r<betaLabels.length;r+=2){
   LinearLayout betaRow=new LinearLayout(act);
   LinearLayout.LayoutParams brLp=new LinearLayout.LayoutParams(-1,-2);
   brLp.topMargin=UiStyle.dp(act,r==0?6:5);
   box.addView(betaRow,brLp);
   for(int c=0;c<2 && r+c<betaLabels.length;c++){
    int idx=r+c;
    Button b=makePill(act,betaLabels[idx]);
    betaBtns[idx]=b;
    LinearLayout.LayoutParams blp=new LinearLayout.LayoutParams(0,UiStyle.dp(act,36),1f);
    if(c>0)blp.leftMargin=UiStyle.dp(act,6);
    betaRow.addView(b,blp);
   }
  }
  final TextView betaHint=makeText(act,"",11f,UiStyle.TEXT_SUB);
  betaHint.setLineSpacing(0,1.25f);
  betaHint.setPadding(UiStyle.dp(act,2),UiStyle.dp(act,6),UiStyle.dp(act,2),0);
  box.addView(betaHint);

  box.addView(spacedDivider(act));

  // Control 4: Dormitory / Library Psychoacoustic Isolation Shields
  box.addView(sectionLabel(act,"4 · 频段隔音盾 · 宿舍/自习室防干扰（0 MB 实时合成）"));
  final Button[] ambBtns=new Button[StudyMode.AMBIENT_OPTIONS.length];
  for(int r=0;r<StudyMode.AMBIENT_OPTIONS.length;r+=3){
   LinearLayout ambRow=new LinearLayout(act);
   LinearLayout.LayoutParams arLp=new LinearLayout.LayoutParams(-1,-2);
   arLp.topMargin=UiStyle.dp(act,r==0?6:5);
   box.addView(ambRow,arLp);
   for(int c=0;c<3 && r+c<StudyMode.AMBIENT_OPTIONS.length;c++){
    int idx=r+c;
    Button b=makePill(act,StudyMode.AMBIENT_LABELS[idx]);
    ambBtns[idx]=b;
    LinearLayout.LayoutParams blp=new LinearLayout.LayoutParams(0,UiStyle.dp(act,36),1f);
    if(c>0)blp.leftMargin=UiStyle.dp(act,5);
    ambRow.addView(b,blp);
   }
  }
  final TextView ambHint=makeText(act,"",11f,UiStyle.TEXT_SUB);
  ambHint.setLineSpacing(0,1.25f);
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
  final Button soloBtn=makeFlatBtn(act,"纯听当前隔音盾（不播歌曲，静默隔噪）");
  LinearLayout.LayoutParams sbLp=new LinearLayout.LayoutParams(-1,UiStyle.dp(act,38));
  sbLp.topMargin=UiStyle.dp(act,2);
  mixWrap.addView(soloBtn,sbLp);

  TextView note=makeText(act,
   "循证说明：频段隔音盾以心理声学掩蔽压低周围说话与低频噪声（非麦克风 ANC）；我们刻意放弃千人试验失灵的传统双耳节拍，改用顶刊实证的 16Hz Beta（Nature Commun. Biol. 2024）与 40Hz Gamma Music（Front. 2024）温和内嵌幅调，且纯听隔音盾同样生效。",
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
    "双向抚平强弱巨差 · 柔化突兀起音 · 居中收敛夸张左右声像防抢占阅读注意力 · 维也纳厅控混响",
    steady?Color.WHITE:UiStyle.TEXT_SUB,UiStyle.TEXT_MUTED));
   styleToggleRow(act,steadyBtn,steady);

   for(int i=0;i<3;i++)stylePill(act,vocBtns[i],i==vm);
   vocHint.setText(vm==StudyMode.VOCAL_ORIG?"完整保留钢琴/小提琴中置结像（听纯音乐、古典、OST 强烈推荐）"
    :(vm==StudyMode.VOCAL_SOFT?"柔化人声 -7.5 dB · 听熟悉流行歌单时大幅降低歌词阅读干扰"
    :"仅留伴奏 -12 dB · 通过 0 MB HPSS 物理分轨尽量隐去人声"));

   for(int i=0;i<betaBtns.length;i++)stylePill(act,betaBtns[i],i==bm);
   String bh;
   switch(bm){
    case StudyMode.BETA_LIGHT:
     bh="16Hz Beta 轻度 (14% · Nature Commun. Biol. 2024) · 温和维持额叶持续注意力，不易察觉、适合长时阅读";
     break;
    case StudyMode.BETA_STANDARD:
     bh="16Hz Beta 标准 (24% · Woods & Loui 2024) · 较强抗走神锁相，适合极易分心的高强度刷题复习";
     break;
    case StudyMode.GAMMA_40HZ:
     bh="40Hz Gamma Music (Front. 2024) · 仅对 180Hz–4.2kHz 钢琴/弦乐中频温和内嵌 40Hz 调制（零低频嗡鸣与高频滋声），助力深度记忆编码与解题";
     break;
    default:
     bh="已关闭 · 零调制，保持纯正自然听感";
     break;
   }
   betaHint.setText(bh);

   for(int i=0;i<StudyMode.AMBIENT_OPTIONS.length;i++){
    stylePill(act,ambBtns[i],StudyMode.AMBIENT_OPTIONS[i]==am);
   }
   String ah;
   switch(am){
    case SleepAmbientEngine.SPEECH_MASK:
     ah="语声隔音盾 (LP-SSN · 2024 Frontiers) · 专盾 420Hz 元音 + 2.2–5kHz 辅音区、切掉 >5.4kHz 嘶声，低音量即可模糊周围交谈声";
     break;
    case SleepAmbientEngine.STREAM_MASK:
     ah="溪流隔音盾 (自然水声 · JASA/Frontiers 实证最佳) · 260Hz–4.5kHz 稳态自然水流掩蔽人声，久听零烦躁且最不占工作记忆";
     break;
    case SleepAmbientEngine.SLEEP_ISOLATE:
     ah="低频隔噪盾 (暖棕噪 <850Hz) · 专盾空调/车流/拖椅/隔壁低频轰鸣，切除 >2kHz 嘶声，音乐间隙自动补稳隔噪层";
     break;
    case SleepAmbientEngine.RAIN:
     ah="自然轻雨声 · 温暖柔低通雨幕与稀疏水滴，柔和隔离宿舍与自习室环境杂音";
     break;
    default:
     ah="关闭环境隔音盾，仅听音乐本身";
     break;
   }
   ambHint.setText(ah);
   mixWrap.setVisibility(am>SleepAmbientEngine.OFF?View.VISIBLE:View.GONE);
   mixLabel.setText("隔音盾混入比例  "+mix+"%");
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

  for(int i=0;i<betaBtns.length;i++){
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
