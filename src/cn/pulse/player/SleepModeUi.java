package cn.pulse.player;

import android.app.AlertDialog;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.os.Handler;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

/**
 * Minimalist dark editorial "睡眠模式与定时" control sheet.
 * Combines finite sleep timer (max 120 min, 2-min slow fade), offline procedural soundscapes,
 * anti-startle acoustic softening, and rollover volume-lock protection in one flat panel.
 */
final class SleepModeUi {
 private static final int ACCENT=0xff8ab4d8;
 private static final int ACCENT_BG=0x268ab4d8;
 private static final int ACCENT_STROKE=0x888ab4d8;

 private static String ambientDesc(int type){
  switch(type){
   case SleepAmbientEngine.OCEAN_01HZ: return "0.1Hz 呼吸海浪 · 4 秒轻涨 6 秒缓退，引导慢呼吸入眠";
   case SleepAmbientEngine.SLEEP_ISOLATE: return "低频隔噪盾（暖棕噪 <850Hz）· 专盾车流/空调/鼾声低频并切除 >2kHz 刺耳嘶声，不打扰 REM 睡眠（音乐间隙自动托底）";
   case SleepAmbientEngine.RAIN: return "自然轻雨声 · 柔低通雨幕与稀疏水滴，柔和掩蔽环境微噪";
   case SleepAmbientEngine.PINK: return "极柔粉红噪 · 3.6kHz 柔低通，仅限睡前有限定时过渡（到期必静默）";
   default: return "仅播放当前歌曲，不叠加声景或隔噪盾";
  }
 }

 private SleepModeUi(){}

 static void show(final MainActivity act,final PlayerService service,final Handler handler){
  if(act==null || act.isFinishing() || act.isDestroyed())return;
  if(service==null){act.toast("播放器正在连接");return;}

  final int maxH=Math.max(UiStyle.dp(act,360),act.getResources().getDisplayMetrics().heightPixels*74/100);
  ScrollView scroll=UiStyle.makeMaxHeightScrollView(act,maxH);
  LinearLayout box=new LinearLayout(act);
  box.setOrientation(LinearLayout.VERTICAL);
  box.setPadding(UiStyle.dp(act,16),UiStyle.dp(act,8),UiStyle.dp(act,16),UiStyle.dp(act,12));
  scroll.addView(box);

  // Live status summary strip
  final TextView statusTitle=makeText(act,"",13.5f,Color.WHITE);
  UiStyle.applyTabular(statusTitle);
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

  // Primary switch + optional exit-ambient action
  final Button primaryBtn=makeFlatBtn(act,"");
  LinearLayout.LayoutParams pLp=new LinearLayout.LayoutParams(-1,UiStyle.dp(act,42));
  pLp.bottomMargin=UiStyle.dp(act,6);
  box.addView(primaryBtn,pLp);

  final Button exitAmbBtn=makeFlatBtn(act,"退出纯声景 · 回到歌曲");
  LinearLayout.LayoutParams eaLp=new LinearLayout.LayoutParams(-1,UiStyle.dp(act,38));
  eaLp.bottomMargin=UiStyle.dp(act,8);
  box.addView(exitAmbBtn,eaLp);

  // Section 1: Finite timer
  box.addView(sectionLabel(act,"有限定时（最后 2 分钟柔和淡出，到期释放 USB 供电）"));
  final String[] durLabels={"15 分钟","30 分钟","45 分钟","60 分钟","90 分钟","播完本首"};
  final int[] durMins={15,30,45,60,90,0};
  final Button[] durBtns=new Button[durLabels.length];
  for(int r=0;r<durLabels.length;r+=3){
   LinearLayout row=new LinearLayout(act);
   LinearLayout.LayoutParams rLp=new LinearLayout.LayoutParams(-1,-2);
   rLp.topMargin=UiStyle.dp(act,5);
   box.addView(row,rLp);
   for(int c=0;c<3 && r+c<durLabels.length;c++){
    final int idx=r+c;
    Button b=makePill(act,durLabels[idx]);
    durBtns[idx]=b;
    LinearLayout.LayoutParams blp=new LinearLayout.LayoutParams(0,UiStyle.dp(act,36),1f);
    if(c>0)blp.leftMargin=UiStyle.dp(act,6);
    row.addView(b,blp);
   }
  }

  LinearLayout customRow=new LinearLayout(act);
  customRow.setGravity(Gravity.CENTER_VERTICAL);
  LinearLayout.LayoutParams crLp=new LinearLayout.LayoutParams(-1,-2);
  crLp.topMargin=UiStyle.dp(act,8);
  box.addView(customRow,crLp);
  final EditText minInput=new EditText(act);
  minInput.setSingleLine(true);
  minInput.setInputType(InputType.TYPE_CLASS_NUMBER);
  minInput.setHint("自定义 5～120 分钟（严控整夜伤耳）");
  minInput.setTextSize(12.5f);
  UiStyle.styleInput(act,minInput);
  UiStyle.applyTabular(minInput);
  customRow.addView(minInput,new LinearLayout.LayoutParams(0,UiStyle.dp(act,40),1f));
  Button customBtn=makePill(act,"设定");
  LinearLayout.LayoutParams cbLp=new LinearLayout.LayoutParams(UiStyle.dp(act,68),UiStyle.dp(act,40));
  cbLp.leftMargin=UiStyle.dp(act,6);
  customRow.addView(customBtn,cbLp);

  box.addView(spacedDivider(act));

  // Section 2: Offline 0-MB Soundscapes & Low-Frequency Isolation Shield
  box.addView(sectionLabel(act,"离线助眠声景与频段隔噪盾（0 MB 合成，可叠歌或纯听）"));
  final int[] ambTypes={
   SleepAmbientEngine.OFF,
   SleepAmbientEngine.OCEAN_01HZ,
   SleepAmbientEngine.SLEEP_ISOLATE,
   SleepAmbientEngine.RAIN,
   SleepAmbientEngine.PINK
  };
  final String[] ambLabels={"关闭","0.1Hz海浪","低频隔噪盾","自然轻雨","极柔粉红噪"};
  final Button[] ambBtns=new Button[ambTypes.length];
  for(int r=0;r<ambTypes.length;r+=3){
   LinearLayout ambRow=new LinearLayout(act);
   LinearLayout.LayoutParams arLp=new LinearLayout.LayoutParams(-1,-2);
   arLp.topMargin=UiStyle.dp(act,r==0?6:5);
   box.addView(ambRow,arLp);
   for(int c=0;c<3 && r+c<ambTypes.length;c++){
    int idx=r+c;
    Button b=makePill(act,ambLabels[idx]);
    ambBtns[idx]=b;
    LinearLayout.LayoutParams blp=new LinearLayout.LayoutParams(0,UiStyle.dp(act,36),1f);
    if(c>0)blp.leftMargin=UiStyle.dp(act,5);
    ambRow.addView(b,blp);
   }
  }
  final TextView ambDesc=makeText(act,"",11f,UiStyle.TEXT_SUB);
  ambDesc.setLineSpacing(0,1.25f);
  ambDesc.setPadding(UiStyle.dp(act,2),UiStyle.dp(act,6),UiStyle.dp(act,2),UiStyle.dp(act,2));
  box.addView(ambDesc);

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
  final Button soloAmbBtn=makeFlatBtn(act,"仅听当前隔噪/声景（不播歌曲，自动带定时）");
  LinearLayout.LayoutParams saLp=new LinearLayout.LayoutParams(-1,UiStyle.dp(act,38));
  saLp.topMargin=UiStyle.dp(act,2);
  mixWrap.addView(soloAmbBtn,saLp);

  box.addView(spacedDivider(act));

  // Section 3: Protections
  box.addView(sectionLabel(act,"睡前听觉与误触保护"));
  final Button softBtn=makeToggleRow(act);
  LinearLayout.LayoutParams sfLp=new LinearLayout.LayoutParams(-1,-2);
  sfLp.topMargin=UiStyle.dp(act,6);
  box.addView(softBtn,sfLp);

  TextView capLbl=makeText(act,"翻身误触音量锁上限（USB 与系统媒体联动）",11.5f,UiStyle.TEXT_SUB);
  capLbl.setPadding(UiStyle.dp(act,2),UiStyle.dp(act,10),0,UiStyle.dp(act,5));
  box.addView(capLbl);
  final Button[] capBtns=new Button[SleepMode.VOL_CAP_OPTIONS.length];
  LinearLayout capRow=new LinearLayout(act);
  box.addView(capRow,new LinearLayout.LayoutParams(-1,-2));
  for(int i=0;i<SleepMode.VOL_CAP_OPTIONS.length;i++){
   int v=SleepMode.VOL_CAP_OPTIONS[i];
   Button b=makePill(act,v>0?(v+"%"):"不限");
   capBtns[i]=b;
   LinearLayout.LayoutParams blp=new LinearLayout.LayoutParams(0,UiStyle.dp(act,34),1f);
   if(i>0)blp.leftMargin=UiStyle.dp(act,5);
   capRow.addView(b,blp);
  }

  final Button restoreBtn=makeToggleRow(act);
  LinearLayout.LayoutParams rsLp=new LinearLayout.LayoutParams(-1,-2);
  rsLp.topMargin=UiStyle.dp(act,8);
  box.addView(restoreBtn,rsLp);

  // Honest evidence-based footnote
  TextView note=makeText(act,
   "循证提示：频段隔噪盾通过精准心理声学掩蔽压低外界突响对比度（非麦克风反相 ANC）；2026《SLEEP》证实整夜 50dBA 宽频粉红噪会减少 REM 睡眠，嘈杂环境推荐「低频隔噪盾 (<850Hz)」配 15–45 分钟有限定时。",
   10.5f,UiStyle.TEXT_MUTED);
  note.setLineSpacing(0,1.3f);
  note.setPadding(UiStyle.dp(act,2),UiStyle.dp(act,12),UiStyle.dp(act,2),0);
  box.addView(note);

  final boolean[] lastActiveState={false,false};
  final Runnable syncStatusOnly=()->{
   boolean active=service.sleepModeActive();
   boolean timerOn=service.sleepTimerActive();
   int defMin=SleepMode.defaultMinutes(act);
   int curAmb=SleepMode.ambientType(act);
   boolean curSoft=SleepMode.softProtect(act);
   int curCap=SleepMode.volCapPct(act);

   if(active){
    statusTitle.setText("睡眠模式运行中 · "+service.sleepTimerSummary());
    statusTitle.setTextColor(ACCENT);
    StringBuilder sb=new StringBuilder();
    sb.append(curSoft?"柔音防惊醒(-3dBTP/柔鼓点)":"标准音色");
    sb.append(" · ").append(curCap>0?("音量锁≤"+curCap+"%"):"音量不限");
    if(curAmb>SleepAmbientEngine.OFF && curAmb<SleepAmbientEngine.SHORT_NAMES.length)sb.append(" · ").append(SleepAmbientEngine.SHORT_NAMES[curAmb]);
    statusSub.setText(sb.toString());
   }else if(timerOn){
    statusTitle.setText("普通定时运行中 · "+service.sleepTimerSummary());
    statusTitle.setTextColor(Color.WHITE);
    statusSub.setText("点下方按钮可切换为完整睡眠模式（含防惊醒柔音与音量锁）");
   }else{
    statusTitle.setText("睡眠模式未开启");
    statusTitle.setTextColor(Color.WHITE);
    statusSub.setText("开启后不改动白天调音预设，醒来自动还原音量与原始听感");
   }
   if(lastActiveState[0]!=active || lastActiveState[1]!=timerOn){
    lastActiveState[0]=active;lastActiveState[1]=timerOn;
    if(active)stylePrimaryBtn(act,primaryBtn,true,"退出睡眠模式并还原白天设置");
    else if(timerOn)stylePrimaryBtn(act,primaryBtn,false,"开启完整睡眠模式（"+defMin+" 分钟）");
    else stylePrimaryBtn(act,primaryBtn,false,"一键开启睡眠模式（"+defMin+" 分钟）");
   }
   PlayerService.Track curTr=service.current();
   boolean showExitAmb=service.isAmbientOnlyActive() && curTr!=null
    && !SleepMode.URL_SSN.equals(curTr.url) && !SleepMode.URL_STREAM.equals(curTr.url)
    && !(SleepMode.URL_ISOLATE.equals(curTr.url) && service.studyModeActive());
   int wantVis=showExitAmb?View.VISIBLE:View.GONE;
   if(exitAmbBtn.getVisibility()!=wantVis)exitAmbBtn.setVisibility(wantVis);
  };

  final Runnable[] syncRef=new Runnable[1];
  syncRef[0]=()->{
   boolean active=service.sleepModeActive();
   boolean timerOn=service.sleepTimerActive();
   boolean stopAfter=service.sleepStopAfterCurrent();
   int defMin=SleepMode.defaultMinutes(act);
   int curAmb=SleepMode.ambientType(act);
   int curMix=SleepMode.ambientMixPct(act);
   boolean curSoft=SleepMode.softProtect(act);
   int curCap=SleepMode.volCapPct(act);
   boolean curRestore=SleepMode.autoRestore(act);

   lastActiveState[0]=active;lastActiveState[1]=timerOn;
   if(active)stylePrimaryBtn(act,primaryBtn,true,"退出睡眠模式并还原白天设置");
   else if(timerOn)stylePrimaryBtn(act,primaryBtn,false,"开启完整睡眠模式（"+defMin+" 分钟）");
   else stylePrimaryBtn(act,primaryBtn,false,"一键开启睡眠模式（"+defMin+" 分钟）");
   syncStatusOnly.run();
   styleFlatNeutral(act,exitAmbBtn);

   boolean isPreset=false;
   for(int i=0;i<durBtns.length;i++){
    if(durMins[i]>0 && durMins[i]==defMin)isPreset=true;
    boolean sel=(durMins[i]==0)?stopAfter:(!stopAfter && durMins[i]==defMin);
    stylePill(act,durBtns[i],sel);
   }
   minInput.setHint(isPreset?"自定义 5～120 分钟（严控整夜伤耳）":("自定义 5～120 分钟（当前默认 "+defMin+" 分）"));

   for(int i=0;i<ambTypes.length;i++){
    stylePill(act,ambBtns[i],ambTypes[i]==curAmb);
   }
   ambDesc.setText(ambientDesc(curAmb));
   mixWrap.setVisibility(curAmb>SleepAmbientEngine.OFF?View.VISIBLE:View.GONE);
   mixLabel.setText("隔噪/声景混入比例（叠在音乐下方）  "+curMix+"%");
   if(!mixBar.isPressed() && mixBar.getProgress()!=curMix)mixBar.setProgress(curMix);
   styleFlatNeutral(act,soloAmbBtn);

   softBtn.setText(UiStyle.twoLineText(
    "防惊醒柔音与柔鼓点："+(curSoft?"已开启":"已关闭"),
    "-3.0 dBTP 护峰 · 4.5kHz 高频柔滚降 · 削弱突发鼓点",
    curSoft?Color.WHITE:UiStyle.TEXT_SUB,UiStyle.TEXT_MUTED));
   styleToggleRow(act,softBtn,curSoft);

   for(int i=0;i<capBtns.length;i++){
    stylePill(act,capBtns[i],SleepMode.VOL_CAP_OPTIONS[i]==curCap);
   }

   restoreBtn.setText(UiStyle.twoLineText(
    "醒来自动还原白天音量："+(curRestore?"已开启":"已关闭"),
    "定时停播、手动退出或后台被杀后重启均自动还原",
    curRestore?Color.WHITE:UiStyle.TEXT_SUB,UiStyle.TEXT_MUTED));
   styleToggleRow(act,restoreBtn,curRestore);
  };

  primaryBtn.setOnClickListener(v->{
   if(service.sleepModeActive()){
    service.stopSleepMode(true);
    act.toast("已退出睡眠模式，白天设置已还原");
   }else{
    int m=SleepMode.defaultMinutes(act);
    service.startSleepMode(m,false);
    act.toast("睡眠模式已开启（"+m+" 分钟后柔和淡出停播）");
   }
   syncRef[0].run();
   act.refresh();
  });

  exitAmbBtn.setOnClickListener(v->{
   service.exitAmbientTrack();
   act.toast("已退出纯声景");
   syncRef[0].run();
   act.refresh();
  });

  for(int i=0;i<durBtns.length;i++){
   final int m=durMins[i];
   durBtns[i].setOnClickListener(v->{
    if(m==0){
     if(service.isAmbientOnlyActive()){
      act.toast("纯声景为连续合成，请选择定时分钟数");
      return;
     }
     service.startSleepMode(0,true);
     act.toast("睡眠模式：播完当前歌曲后停止并还原设置");
    }else{
     service.startSleepMode(m,false);
     act.toast("睡眠模式："+m+" 分钟后柔和淡出停播");
    }
    syncRef[0].run();
    act.refresh();
   });
  }

  customBtn.setOnClickListener(v->{
   String raw=minInput.getText().toString().trim();
   int m;
   try{m=Integer.parseInt(raw);}catch(Exception e){minInput.setError("请输入 5～120 的整数");return;}
   if(m<5 || m>120){minInput.setError("安全范围 5～120 分钟");return;}
   service.startSleepMode(m,false);
   act.toast("睡眠模式："+m+" 分钟后柔和淡出停播");
   minInput.setText("");
   syncRef[0].run();
   act.refresh();
  });

  for(int i=0;i<ambTypes.length;i++){
   final int type=ambTypes[i];
   ambBtns[i].setOnClickListener(v->{
    SleepMode.setAmbientType(act,type);
    service.applySleepSettingsChanged();
    if(type>SleepAmbientEngine.OFF && !service.sleepModeActive()){
     act.toast("已选 "+SleepAmbientEngine.SHORT_NAMES[type]+"，点上方开启睡眠模式即可生效");
    }
    syncRef[0].run();
    act.refresh();
   });
  }

  mixBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
   public void onStartTrackingTouch(SeekBar s){}
   public void onStopTrackingTouch(SeekBar s){}
   public void onProgressChanged(SeekBar s,int p,boolean user){
    if(!user)return;
    SleepMode.setAmbientMixPct(act,p);
    mixLabel.setText("声景混入比例（叠在音乐下方）  "+p+"%");
    service.applySleepSettingsChanged();
   }
  });

  soloAmbBtn.setOnClickListener(v->{
   int curAmb=SleepMode.ambientType(act);
   if(curAmb<=SleepAmbientEngine.OFF)curAmb=SleepAmbientEngine.OCEAN_01HZ;
   service.playAmbientOnly(curAmb,true);
   act.toast("已启动纯声景："+SleepAmbientEngine.NAMES[curAmb]);
   syncRef[0].run();
   act.refresh();
  });

  softBtn.setOnClickListener(v->{
   SleepMode.setSoftProtect(act,!SleepMode.softProtect(act));
   service.applySleepSettingsChanged();
   syncRef[0].run();
   act.refresh();
  });

  for(int i=0;i<capBtns.length;i++){
   final int cap=SleepMode.VOL_CAP_OPTIONS[i];
   capBtns[i].setOnClickListener(v->{
    SleepMode.setVolCapPct(act,cap);
    service.applySleepSettingsChanged();
    syncRef[0].run();
    act.refresh();
   });
  }

  restoreBtn.setOnClickListener(v->{
   SleepMode.setAutoRestore(act,!SleepMode.autoRestore(act));
   syncRef[0].run();
  });

  syncRef[0].run();

  final AlertDialog[] holder=new AlertDialog[1];
  final Runnable[] liveTick=new Runnable[1];
  liveTick[0]=()->{
   if(act.isFinishing() || act.isDestroyed() || holder[0]==null || !holder[0].isShowing())return;
   syncStatusOnly.run();
   handler.postDelayed(liveTick[0],1000L);
  };
  AlertDialog dlg=new AlertDialog.Builder(act)
   .setTitle("睡眠模式与定时")
   .setView(scroll)
   .setNegativeButton("关闭",null)
   .create();
  holder[0]=dlg;
  dlg.setOnDismissListener(d->handler.removeCallbacks(liveTick[0]));
  act.showStyled(dlg);
  handler.postDelayed(liveTick[0],1000L);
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
  UiStyle.applyTabular(b);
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
