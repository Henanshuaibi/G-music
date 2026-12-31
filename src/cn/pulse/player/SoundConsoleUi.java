package cn.pulse.player;
import android.app.*;
import android.content.*;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.*;
import android.text.TextUtils;
import android.view.*;
import android.widget.*;
import java.util.*;

/** Single-layer dark-glass Hi-Fi sound bottom sheet (zero nested modal nag, zero tuning toast spam). */
final class SoundConsoleUi {
 private SoundConsoleUi(){}

 private static String masterModeHint(int mm,HiFiDsp.Config dc){
  if(HiFiDsp.isAbBypass())return "当前为纯原声 A/B 对比，再点一次切回当前调音";
  switch(mm){
   case 0:return "100% Bit-Perfect 零算术直通，保留录音原始风貌";
   case 1:return "最亮最脆、零混响拖尾 · 刀刻瞬态解析 + 晶透极高频空气，彻底掀开蒙纱感";
   case 2:return "浓郁甲类电子管暖润偶次谐波 + 饱满厚实中低频 + BS2B 自然外化，久听最耐听";
   case 3:return "1.90 秒 16 路 FDN 金色大厅真余韵 + 21.3ms 木质早期反射，学习听纯音乐/钢琴/古典如临现场";
   case 4:return "一耳朵拉宽出脑的 3D 广角脱塞宽幕声场 + 紧致低潜，电影原声/大编制/现场感拉满";
   case 5:return "歌手直接站到面前唱 · 清胸闷 + 近场人声浮雕 + 精准斩齿音 + 银铃水润泛音";
   case 6:return "澎湃虚拟低音炮 + 柏林超低潜箱体 + 深挖 210Hz 桶音 + 刀刻鼓点重锤，EDM/说唱炸裂";
   case 7:return "专治密集日系摇滚/动漫编曲 · 高速双踩分离 + 吉他墙中拎出人声 + 护耳防刺";
   case 8:return "强制 ISO 226 深夜小音量等响 + 复古黑胶盘带暖底 + 13kHz 自然滚降，老歌/睡前零刺激";
   default:return dc.isBitPerfectBypass()?"100% Bit-Perfect 零算术直通":("当前自定义组合："+dc.shortTag());
  }
 }

 private static void stylePill(MainActivity act,Button b,boolean sel,int accent){
  b.setTextColor(sel?0xff0a0a0c:Color.WHITE);
  b.setBackground(sel?UiStyle.roundedBg(act,accent,11):UiStyle.roundedStrokeBg(act,UiStyle.SURFACE_SUBTLE,UiStyle.BORDER,0.8f,11));
 }

 private static Button[] addPillRow(MainActivity act,LinearLayout parent,String[] labels,int heightDp,float textSp,int bottomMarginDp,java.util.function.IntConsumer onTap){
  LinearLayout row=new LinearLayout(act);
  row.setOrientation(LinearLayout.HORIZONTAL);
  LinearLayout.LayoutParams rlp=new LinearLayout.LayoutParams(-1,-2);
  rlp.bottomMargin=act.dp(bottomMarginDp);
  parent.addView(row,rlp);
  Button[] btns=new Button[labels.length];
  for(int i=0;i<labels.length;i++){
   final int idx=i;
   Button b=act.button(labels[i],()->onTap.accept(idx));
   b.setTextSize(textSp);b.setSingleLine(true);b.setEllipsize(TextUtils.TruncateAt.END);
   b.setPadding(act.dp(4),0,act.dp(4),0);
   LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,act.dp(heightDp),1f);
   lp.setMargins(act.dp(3),act.dp(2),act.dp(3),act.dp(2));
   row.addView(b,lp);
   btns[i]=b;
  }
  return btns;
 }

 private static TextView sectionHeading(MainActivity act,String text,int topDp){
  TextView tv=act.text(text,12,0xff9a9aa6);
  tv.setGravity(Gravity.LEFT);
  tv.setPadding(act.dp(4),act.dp(topDp),act.dp(4),act.dp(4));
  return tv;
 }

 static void show(MainActivity act,PlayerService service,Handler handler){
  if(act==null || act.isFinishing() || act.isDestroyed())return;
  android.media.AudioManager audio=(android.media.AudioManager)act.getSystemService(Context.AUDIO_SERVICE);

  Dialog dlg=new Dialog(act);
  dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);

  LinearLayout sheet=new LinearLayout(act);
  sheet.setOrientation(LinearLayout.VERTICAL);
  sheet.setPadding(act.dp(14),act.dp(10),act.dp(14),act.dp(14));
  GradientDrawable sheetBg=new GradientDrawable();
  sheetBg.setColor(0xf6121216);
  sheetBg.setCornerRadii(new float[]{act.dp(22),act.dp(22),act.dp(22),act.dp(22),0,0,0,0});
  sheetBg.setStroke(act.dp(1),0x26ffffff);
  sheet.setBackground(sheetBg);

  View handle=new View(act);
  GradientDrawable hBg=new GradientDrawable();hBg.setColor(0x44ffffff);hBg.setCornerRadius(act.dp(2));
  handle.setBackground(hBg);
  LinearLayout.LayoutParams hLp=new LinearLayout.LayoutParams(act.dp(38),act.dp(4));
  hLp.gravity=Gravity.CENTER_HORIZONTAL;hLp.bottomMargin=act.dp(8);
  sheet.addView(handle,hLp);

  // Clean single-row header: Title + Diagnostics link + Close
  LinearLayout header=new LinearLayout(act);
  header.setOrientation(LinearLayout.HORIZONTAL);header.setGravity(Gravity.CENTER_VERTICAL);
  TextView titleTv=new TextView(act);
  titleTv.setText("调音与音质");titleTv.setTextSize(16);titleTv.setTextColor(Color.WHITE);
  titleTv.setTypeface(Typeface.create("sans-serif-medium",0));
  header.addView(titleTv,new LinearLayout.LayoutParams(0,-2,1f));

  TextView diagLink=new TextView(act);
  diagLink.setText("链路诊断");diagLink.setTextSize(12);diagLink.setTextColor(0xff9a9aa6);
  diagLink.setPadding(act.dp(10),act.dp(6),act.dp(10),act.dp(6));
  UiStyle.applyRipple(act,diagLink,false);
  diagLink.setOnClickListener(v->showDiagnostics(act,service,handler,audio));
  header.addView(diagLink,new LinearLayout.LayoutParams(-2,-2));

  TextView closeTv=new TextView(act);
  closeTv.setText("关闭");closeTv.setTextSize(13);closeTv.setTextColor(0xffccccd4);
  closeTv.setPadding(act.dp(10),act.dp(6),act.dp(8),act.dp(6));
  UiStyle.applyRipple(act,closeTv,false);
  closeTv.setOnClickListener(v->dlg.dismiss());
  header.addView(closeTv,new LinearLayout.LayoutParams(-2,-2));
  sheet.addView(header,new LinearLayout.LayoutParams(-1,-2){{bottomMargin=act.dp(4);}});

  int maxH=Math.round(act.getResources().getDisplayMetrics().heightPixels*0.80f);
  ScrollView scroll=UiStyle.makeMaxHeightScrollView(act,maxH);
  scroll.setVerticalScrollBarEnabled(false);
  LinearLayout box=new LinearLayout(act);
  box.setOrientation(LinearLayout.VERTICAL);
  box.setPadding(act.dp(2),act.dp(2),act.dp(2),act.dp(6));
  scroll.addView(box,new ViewGroup.LayoutParams(-1,-2));
  sheet.addView(scroll,new LinearLayout.LayoutParams(-1,-2));

  final Runnable[] refreshUi=new Runnable[1];

  // Compact 1-line live audio path summary (tap opens full diagnostics)
  TextView statusLine=act.text("",12,0xff9a9aa8);
  statusLine.setGravity(Gravity.LEFT);statusLine.setMaxLines(2);statusLine.setEllipsize(TextUtils.TruncateAt.END);
  statusLine.setPadding(act.dp(4),act.dp(0),act.dp(4),act.dp(8));
  statusLine.setOnClickListener(v->showDiagnostics(act,service,handler,audio));
  box.addView(statusLine);

  // Conditional alert buttons (hidden during normal listening)
  Button authBtn=act.button("检测到 USB 小尾巴 · 点击授权硬件独占",()->{
   android.hardware.usb.UsbManager um=(android.hardware.usb.UsbManager)act.getSystemService(Context.USB_SERVICE);
   if(UsbDacDriver.findDac(um)==null){act.toast("未检测到 USB 解码器，请检查 OTG 插口");return;}
   if(!UsbExclusive.enabled(act))UsbExclusive.setEnabled(act,true);
   if(UsbDacDriver.requestPermission(act)){if(service!=null)service.outputModeChanged();}
   else act.toast("请在系统弹窗中允许 USB 音频权限");
  });
  box.addView(authBtn,new LinearLayout.LayoutParams(-1,act.dp(40)){{setMargins(act.dp(3),0,act.dp(3),act.dp(6));}});

  Button bgBtn=act.button("开启后台不断音保护（避免息屏断音）",act::requestBatteryUnrestricted);
  box.addView(bgBtn,new LinearLayout.LayoutParams(-1,act.dp(38)){{setMargins(act.dp(3),0,act.dp(3),act.dp(6));}});

  // HERO: Smart Auto-Tune single-tap toggle strip
  LinearLayout autoStrip=new LinearLayout(act);
  autoStrip.setOrientation(LinearLayout.HORIZONTAL);
  autoStrip.setGravity(Gravity.CENTER_VERTICAL);
  autoStrip.setPadding(act.dp(12),act.dp(10),act.dp(10),act.dp(10));
  LinearLayout autoTextCol=new LinearLayout(act);
  autoTextCol.setOrientation(LinearLayout.VERTICAL);
  TextView autoTitle=new TextView(act);
  autoTitle.setText("按歌自动智选调音");autoTitle.setTextSize(14);autoTitle.setTextColor(Color.WHITE);
  autoTitle.setTypeface(Typeface.create("sans-serif-medium",0));
  TextView autoSub=new TextView(act);
  autoSub.setTextSize(11.5f);autoSub.setTextColor(0xffb4b4c0);autoSub.setLineSpacing(0,1.15f);
  autoTextCol.addView(autoTitle);autoTextCol.addView(autoSub,new LinearLayout.LayoutParams(-1,-2){{topMargin=act.dp(2);}});
  autoStrip.addView(autoTextCol,new LinearLayout.LayoutParams(0,-2,1f));

  TextView autoResetChip=new TextView(act);
  autoResetChip.setText("恢复智选");autoResetChip.setTextSize(11f);autoResetChip.setTextColor(0xffd4d4dc);
  autoResetChip.setPadding(act.dp(8),act.dp(5),act.dp(8),act.dp(5));
  autoResetChip.setBackground(UiStyle.roundedStrokeBg(act,0x22ffffff,0x44ffffff,0.8f,8));
  autoResetChip.setOnClickListener(v->{
   if(service!=null)service.resetTrackAutoTune();
   refreshUi[0].run();act.refresh();
  });
  autoStrip.addView(autoResetChip,new LinearLayout.LayoutParams(-2,-2){{rightMargin=act.dp(6);}});

  TextView autoStatePill=new TextView(act);
  autoStatePill.setTextSize(11.5f);autoStatePill.setTypeface(Typeface.create("sans-serif-medium",0));
  autoStatePill.setPadding(act.dp(10),act.dp(5),act.dp(10),act.dp(5));
  autoStrip.addView(autoStatePill,new LinearLayout.LayoutParams(-2,-2));

  autoStrip.setOnClickListener(v->{
   boolean next=!UsbExclusive.smartAutoTune(act);
   if(service!=null)service.setSmartAutoTuneEnabled(next);else UsbExclusive.setSmartAutoTune(act,next);
   refreshUi[0].run();act.refresh();
  });
  box.addView(autoStrip,new LinearLayout.LayoutParams(-1,-2){{setMargins(act.dp(3),0,act.dp(3),act.dp(10));}});

  // 1. Headphone profile (4 clean pills, zero toast)
  box.addView(sectionHeading(act,"当前耳机（插拔自动切档）",0));
  final Button[] profBtns=addPillRow(act,box,HiFiDsp.PROFILE_SHORT,36,12f,4,pIdx->{
   HiFiDsp.selectProfile(act,pIdx);
   if(service!=null)service.refreshDsp();
   refreshUi[0].run();act.refresh();
  });
  final TextView profHint=act.text("",11,0xff9ee8c7);
  profHint.setGravity(Gravity.LEFT);
  profHint.setPadding(act.dp(5),0,act.dp(5),act.dp(6));
  box.addView(profHint);

  // 2. 8 Zero-Overlap Master Modes (clean 4x2 grid, zero toast!)
  box.addView(sectionHeading(act,"八大零重叠听感（点选即生效 · 主屏长按秒切原声）",0));
  final String[] lastV230Tip={""};
  final Button[] modeBtns=new Button[HiFiDsp.MASTER_MODE_NAMES.length];
  LinearLayout row1=new LinearLayout(act);box.addView(row1,new LinearLayout.LayoutParams(-1,-2));
  LinearLayout row2=new LinearLayout(act);box.addView(row2,new LinearLayout.LayoutParams(-1,-2));
  for(int m=1;m<HiFiDsp.MASTER_MODE_NAMES.length;m++){
   final int mIdx=m;
   Button mb=act.button(HiFiDsp.MASTER_MODE_NAMES[m],()->{
    lastV230Tip[0]="";
    if(service!=null)service.selectMasterMode(mIdx);
    else HiFiDsp.applyMasterMode(act,mIdx);
    refreshUi[0].run();act.refresh();
   });
   mb.setTextSize(12f);mb.setSingleLine(true);mb.setEllipsize(TextUtils.TruncateAt.END);
   mb.setPadding(act.dp(4),0,act.dp(4),0);
   modeBtns[m]=mb;
   LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,act.dp(42),1f);
   lp.setMargins(act.dp(3),act.dp(3),act.dp(3),act.dp(3));
   (m<=4?row1:row2).addView(mb,lp);
  }

  TextView modeDesc=act.text("",12,0xffa1a1aa);
  modeDesc.setGravity(Gravity.LEFT);modeDesc.setLineSpacing(0,1.2f);
  modeDesc.setPadding(act.dp(5),act.dp(5),act.dp(5),act.dp(6));
  box.addView(modeDesc);

  // A/B compare & Pure Bit-Perfect
  LinearLayout abRow=new LinearLayout(act);
  box.addView(abRow,new LinearLayout.LayoutParams(-1,-2){{bottomMargin=act.dp(8);}});
  Button abBtn=act.button("原声 A/B 对比",()->{
   HiFiDsp.setAbBypass(!HiFiDsp.isAbBypass());
   if(service!=null)service.refreshDsp();
   refreshUi[0].run();act.refresh();
  });
  Button pureBtn=act.button("纯原声直通",()->{
   lastV230Tip[0]="";
   boolean wasOut=UsbExclusive.oversampleMode(act)!=UsbExclusive.OVERSAMPLE_OFF || UsbExclusive.hqMode(act)!=HqUpsamplerEngine.MODE_OFF;
   UsbExclusive.setSmartAutoTune(act,false);
   HiFiDsp.resetBitPerfect(act);
   UsbExclusive.setOversampleMode(act,UsbExclusive.OVERSAMPLE_OFF);
   UsbExclusive.setHqMode(act,HqUpsamplerEngine.MODE_OFF);
   if(service!=null){service.setSmartAutoTuneEnabled(false);service.syncHeadTracker();if(wasOut)service.outputModeChanged();else service.refreshDsp();}
   refreshUi[0].run();act.refresh();
  });
  abBtn.setTextSize(12f);pureBtn.setTextSize(12f);
  modeBtns[0]=pureBtn;
  LinearLayout.LayoutParams abLp1=new LinearLayout.LayoutParams(0,act.dp(38),1f);abLp1.setMargins(act.dp(3),0,act.dp(3),0);
  LinearLayout.LayoutParams abLp2=new LinearLayout.LayoutParams(0,act.dp(38),1f);abLp2.setMargins(act.dp(3),0,act.dp(3),0);
  abRow.addView(abBtn,abLp1);abRow.addView(pureBtn,abLp2);

  // 2b. v2.40 Symmetrical 4x2 Top-Journal 8-Core Matrix + 1-Tap Intensity Pill + Inline Plain-Chinese Tip Bar
  LinearLayout v230HeaderRow=new LinearLayout(act);
  v230HeaderRow.setOrientation(LinearLayout.HORIZONTAL);
  v230HeaderRow.setGravity(Gravity.CENTER_VERTICAL);
  final TextView v230Heading=sectionHeading(act,"顶刊八核增强",2);
  v230Heading.setPadding(act.dp(5),act.dp(4),act.dp(4),act.dp(4));
  v230HeaderRow.addView(v230Heading,new LinearLayout.LayoutParams(0,-2,1f));
  final String[] strTips={
   "力度已切「轻柔 0.65×」：克制润色、贴近原声骨架，适合发烧久听和无损纯音乐。",
   "力度已切「标准 1.00×」：论文推荐参考强度，一耳朵清透立体又不失自然平衡。",
   "力度已切「极致 1.45×」：八核火力全开，声场、空气感、低潜与模拟质感拉到最大，同时真峰限幅死守零削波。"
  };
  final Button v240StrengthBtn=act.button("力度：标准",()->{
   int next=(UsbExclusive.v240Strength(act)+1)%3;
   UsbExclusive.setV240Strength(act,next);
   lastV230Tip[0]=strTips[next];
   if(service!=null)service.refreshDsp();
   refreshUi[0].run();act.refresh();
  });
  v240StrengthBtn.setTextSize(11f);
  v240StrengthBtn.setPadding(act.dp(10),0,act.dp(10),0);
  v230HeaderRow.addView(v240StrengthBtn,new LinearLayout.LayoutParams(-2,act.dp(28)){{rightMargin=act.dp(3);}});
  box.addView(v230HeaderRow,new LinearLayout.LayoutParams(-1,-2));

  final String[] v230Names={
   "耳蜗掀窗帘","丝滑去毛刺","高频开天窗","压烂歌解放",
   "3D 脱塞舞台","贴耳去混响","箱体真下潜","模拟磁带味"
  };
  final String[] v230OnTips={
   "耳蜗掀窗帘已开：24 段人耳耳蜗掩蔽模型，自动削掉闷糊频段并拉出被盖住的人声与乐器细节，不靠变大声就明显清透。",
   "丝滑去毛刺已开：513 频点 Soothe 级动态融峰，只定点融化女声齿音、擦片刺耳尖峰，绝不把整首歌压闷。",
   "高频开天窗已开：按真实倍频补回 B 站/流媒体被切掉的 10–20 kHz 泛音与空气光泽，静音零底噪，无损歌轻度提亮。",
   "压烂歌解放已开：3 段 Janssen 反削波与微动态重建，修补口水歌削顶破音、拉回鼓点弹性，大动态古典自动让路。",
   "3D 脱塞舞台已开：DirAC 空间方位 + 顶棚高度耳廓线索，主唱推出脑外居中、乐器立体环绕，不闷不回声。",
   "贴耳去混响已开：Habets 盲去混响引擎，剥离廉价录音/Live 现场的多余浴室混响尾音，让歌手与乐器更干净贴耳。",
   "箱体真下潜已开：135 Hz 以下低频相位对齐 + 33–66 Hz 纯净超低潜合成，给入耳塞补出真音箱胸腔下潜且不糊人声。",
   "模拟磁带味已开：2 倍过采样 Jiles-Atherton 磁滞物理建模，磨圆数码冷硬感，人声更润、质感更像母带盘带。"
  };
  final Button[] v230Btns=new Button[8];
  LinearLayout v230Row1=new LinearLayout(act);box.addView(v230Row1,new LinearLayout.LayoutParams(-1,-2));
  LinearLayout v230Row2=new LinearLayout(act);box.addView(v230Row2,new LinearLayout.LayoutParams(-1,-2));
  for(int i=0;i<8;i++){
   final int idx=i;
   Button tb=act.button(v230Names[i],()->{
    if(HiFiDsp.isAbBypass())HiFiDsp.setAbBypass(false);
    boolean next;
    switch(idx){
     case 0: next=!UsbExclusive.veilMode(act);UsbExclusive.setVeilMode(act,next);break;
     case 1: next=!UsbExclusive.sootheMode(act);UsbExclusive.setSootheMode(act,next);break;
     case 2: next=!UsbExclusive.bweMode(act);UsbExclusive.setBweMode(act,next);break;
     case 3: next=UsbExclusive.dynRestoreMode(act)==DynamicRestorer.MODE_OFF;UsbExclusive.setDynRestoreMode(act,next?DynamicRestorer.MODE_SMART:DynamicRestorer.MODE_OFF);break;
     case 4: next=!UsbExclusive.stage3dPro(act);UsbExclusive.setStage3dPro(act,next);break;
     case 5: next=!UsbExclusive.dereverbMode(act);UsbExclusive.setDereverbMode(act,next);break;
     case 6: next=!UsbExclusive.subOctaveMode(act);UsbExclusive.setSubOctaveMode(act,next);break;
     default: next=!UsbExclusive.tapeMode(act);UsbExclusive.setTapeMode(act,next);break;
    }
    lastV230Tip[0]=next?v230OnTips[idx]:("已关闭「"+v230Names[idx]+"」· 随时点按重开，或点上方「原声 A/B 对比」直接盲听区别。");
    if(service!=null)service.refreshDsp();
    refreshUi[0].run();act.refresh();
   });
   tb.setTextSize(11f);tb.setSingleLine(true);tb.setEllipsize(TextUtils.TruncateAt.END);
   tb.setPadding(act.dp(2),0,act.dp(2),0);
   v230Btns[i]=tb;
   LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,act.dp(36),1f);
   lp.setMargins(act.dp(3),act.dp(3),act.dp(3),act.dp(3));
   (i<4?v230Row1:v230Row2).addView(tb,lp);
  }
  final TextView v230TipTv=act.text("",12,0xffd4d4dc);
  v230TipTv.setTextSize(11.5f);
  v230TipTv.setGravity(Gravity.LEFT);v230TipTv.setLineSpacing(0,1.25f);
  v230TipTv.setPadding(act.dp(10),act.dp(7),act.dp(10),act.dp(7));
  v230TipTv.setBackground(UiStyle.roundedStrokeBg(act,0x14ffffff,0x2cffffff,0.8f,10));
  box.addView(v230TipTv,new LinearLayout.LayoutParams(-1,-2){{setMargins(act.dp(3),act.dp(4),act.dp(3),act.dp(8));}});

  // 3. One-row inline Stem quick pills (zero popup!)
  box.addView(sectionHeading(act,"实时物理分轨（一键切伴奏 / 拎人声 / 柔鼓点）",2));
  final int[] stemQuickIds={StemMixerEngine.PRESET_OFF,StemMixerEngine.PRESET_INSTRUMENTAL,StemMixerEngine.PRESET_VOCAL_UNVEIL,StemMixerEngine.PRESET_STUDY_SOFT_DRUMS};
  final String[] stemQuickLabels={"原曲","纯伴奏","突人声","柔鼓点"};
  final Button[] stemQuickBtns=addPillRow(act,box,stemQuickLabels,36,11.5f,8,i->{
   UsbExclusive.setStemPreset(act,stemQuickIds[i]);
   if(service!=null)service.refreshDsp();
   refreshUi[0].run();act.refresh();
  });

  box.addView(act.hairlineDivider());

  // 4. Daily switches (compact, zero toast) — Ear-Care 2.0
  CheckedTextView earCareRow=(CheckedTextView)act.getLayoutInflater().inflate(android.R.layout.simple_list_item_multiple_choice,box,false);
  earCareRow.setText("护耳 2.0 听力保护\n高清去毛刺 · 1.2ms 尖峰防卫 · 全通道上限 · 防炸耳软起声");
  earCareRow.setTextColor(0xffb8f2d8);earCareRow.setTextSize(12.5f);earCareRow.setPadding(act.dp(6),act.dp(6),act.dp(6),act.dp(6));
  earCareRow.setOnClickListener(v->{
   boolean next=!UsbExclusive.earCareEnabled(act);
   if(service!=null)service.setEarCareEnabled(next);else UsbExclusive.setEarCareEnabled(act,next);
   refreshUi[0].run();act.refresh();
  });
  box.addView(earCareRow);

  final LinearLayout earCareBox=new LinearLayout(act);
  earCareBox.setOrientation(LinearLayout.VERTICAL);
  earCareBox.setPadding(act.dp(10),act.dp(6),act.dp(10),act.dp(8));
  earCareBox.setBackground(UiStyle.roundedStrokeBg(act,0x166cd9a8,0x366cd9a8,0.8f,10));
  box.addView(earCareBox,new LinearLayout.LayoutParams(-1,-2){{setMargins(act.dp(3),0,act.dp(3),act.dp(6));}});
  final TextView earCareMeta=act.text("",11,0xff9ee8c7);
  earCareMeta.setGravity(Gravity.LEFT);earCareMeta.setLineSpacing(0,1.25f);UiStyle.applyTabular(earCareMeta);
  earCareMeta.setPadding(act.dp(2),0,act.dp(2),act.dp(5));
  earCareBox.addView(earCareMeta);
  final int[] capVals={60,70,80,100};
  final String[] capNames={"上限60%","70%推荐","上限80%","不限"};
  final Button[] capBtns=addPillRow(act,earCareBox,capNames,32,11f,4,i->{
   if(service!=null)service.setEarCareMaxUacVol(capVals[i]);else UsbExclusive.setEarCareMaxUacVol(act,capVals[i]);
   refreshUi[0].run();act.refresh();
  });
  final int[] restVals={30,45,60,0};
  final String[] restNames={"30分提醒","45分提醒","60分提醒","关提醒"};
  final Button[] restBtns=addPillRow(act,earCareBox,restNames,32,11f,4,i->{
   if(service!=null)service.setEarCareRestMinutes(restVals[i]);else UsbExclusive.setEarCareRestMinutes(act,restVals[i]);
   refreshUi[0].run();act.refresh();
  });
  LinearLayout earActRow=new LinearLayout(act);
  earActRow.setOrientation(LinearLayout.HORIZONTAL);
  final Button earSensBtn=act.button("标准 80dBA",()->{
   boolean next=!UsbExclusive.earCareSensitive(act);
   if(service!=null)service.setEarCareSensitive(next);else UsbExclusive.setEarCareSensitive(act,next);
   refreshUi[0].run();
  });
  final Button earRestNowBtn=act.button("暂停透气 5 分钟",()->{
   if(service==null)return;
   if(service.earRestBreakActive())service.cancelEarCareRestBreak(false);
   else service.startEarCareRestBreak();
   refreshUi[0].run();act.refresh();
  });
  earSensBtn.setTextSize(11f);earRestNowBtn.setTextSize(11f);
  earSensBtn.setPadding(act.dp(4),0,act.dp(4),0);earRestNowBtn.setPadding(act.dp(4),0,act.dp(4),0);
  LinearLayout.LayoutParams eaLp1=new LinearLayout.LayoutParams(0,act.dp(32),1f);eaLp1.setMargins(act.dp(2),0,act.dp(3),0);
  LinearLayout.LayoutParams eaLp2=new LinearLayout.LayoutParams(0,act.dp(32),1f);eaLp2.setMargins(act.dp(3),0,act.dp(2),0);
  earActRow.addView(earSensBtn,eaLp1);earActRow.addView(earRestNowBtn,eaLp2);
  earCareBox.addView(earActRow,new LinearLayout.LayoutParams(-1,-2));

  CheckedTextView usbRow=(CheckedTextView)act.getLayoutInflater().inflate(android.R.layout.simple_list_item_multiple_choice,box,false);
  usbRow.setText("USB 硬件独占直驱\n插 USB 小尾巴绕过系统重采样直锁晶振");
  usbRow.setTextColor(Color.WHITE);usbRow.setTextSize(12.5f);usbRow.setPadding(act.dp(6),act.dp(6),act.dp(6),act.dp(6));
  usbRow.setOnClickListener(v->{
   boolean next=!UsbExclusive.enabled(act);UsbExclusive.setEnabled(act,next);
   if(next){
    if(!UsbDacDriver.requestPermission(act))act.toast("请在系统弹窗中允许 USB 音频权限");
   }
   if(service!=null)service.outputModeChanged();
   refreshUi[0].run();act.refresh();
  });
  box.addView(usbRow);

  TextView volLabel=act.text("",12,0xffd4d4dc);volLabel.setGravity(Gravity.LEFT);volLabel.setPadding(act.dp(6),act.dp(2),act.dp(6),0);UiStyle.applyTabular(volLabel);
  box.addView(volLabel);
  SeekBar volBar=new SeekBar(act);volBar.setMin(0);volBar.setMax(100);volBar.setProgress(UsbExclusive.uacVolume(act));
  volBar.setProgressTintList(ColorStateList.valueOf(Color.WHITE));volBar.setThumbTintList(ColorStateList.valueOf(Color.WHITE));
  box.addView(volBar,new LinearLayout.LayoutParams(-1,act.dp(36)));
  volBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
   public void onStartTrackingTouch(SeekBar s){}public void onStopTrackingTouch(SeekBar s){}
   public void onProgressChanged(SeekBar s,int p,boolean user){
    if(!user)return;
    int cap=SleepMode.effectiveUacCap(act);
    int safe=Math.max(0,Math.min(cap,p));
    if(safe!=p)s.setProgress(safe);
    if(service!=null)service.setUacVolume(safe);else UsbExclusive.setUacVolume(act,safe);
    volLabel.setText("USB 独占音量  "+UsbExclusive.uacVolumeLabel(safe)+(cap<100 && safe>=cap?SleepMode.uacCapTag(act):""));
   }
  });

  CheckedTextView nightRow=(CheckedTextView)act.getLayoutInflater().inflate(android.R.layout.simple_list_item_multiple_choice,box,false);
  nightRow.setText("深夜小音量自动补低频\n开小声自动补偿低音与清晰度，大声自动归零");
  nightRow.setTextColor(Color.WHITE);nightRow.setTextSize(12.5f);nightRow.setPadding(act.dp(6),act.dp(6),act.dp(6),act.dp(6));
  nightRow.setOnClickListener(v->{
   HiFiDsp.setNightLoudness(act,!HiFiDsp.load(act).nightLoudness);
   if(service!=null)service.refreshDsp();
   refreshUi[0].run();act.refresh();
  });
  box.addView(nightRow);

  // 5. Collapsible quick 3-band tone sliders (collapsed by default)
  final LinearLayout quickBox=new LinearLayout(act);
  quickBox.setOrientation(LinearLayout.VERTICAL);quickBox.setPadding(act.dp(8),act.dp(4),act.dp(8),act.dp(6));
  quickBox.setVisibility(View.GONE);
  final Button quickToggle=act.button("",()->{
   quickBox.setVisibility(quickBox.getVisibility()==View.VISIBLE?View.GONE:View.VISIBLE);
   refreshUi[0].run();
  });
  quickToggle.setTextSize(12f);
  box.addView(quickToggle,new LinearLayout.LayoutParams(-1,act.dp(36)){{setMargins(act.dp(3),act.dp(4),act.dp(3),act.dp(4));}});
  box.addView(quickBox,new LinearLayout.LayoutParams(-1,-2));
  final String[] qTitles={"低音量感","人声距离","空气亮度"};
  final TextView[] qLabels=new TextView[3];
  final SeekBar[] qBars=new SeekBar[3];
  for(int qi=0;qi<3;qi++){
   final int slot=qi;
   TextView ql=act.text("",12,0xffd4d4dc);ql.setGravity(Gravity.LEFT);UiStyle.applyTabular(ql);
   quickBox.addView(ql);
   SeekBar qb=new SeekBar(act);qb.setMax(12);
   qb.setProgressTintList(ColorStateList.valueOf(Color.WHITE));qb.setThumbTintList(ColorStateList.valueOf(Color.WHITE));
   qb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
    public void onStartTrackingTouch(SeekBar s){}public void onStopTrackingTouch(SeekBar s){}
    public void onProgressChanged(SeekBar s,int p,boolean user){
     if(!user)return;
     int db=p-6;
     HiFiDsp.Config c0=service!=null?service.effectiveDspConfig():HiFiDsp.load(act);
     if(UsbExclusive.smartAutoTune(act)){
      if(service!=null)service.setSmartAutoTuneEnabled(false);else UsbExclusive.setSmartAutoTune(act,false);
     }
     HiFiDsp.save(act,c0.withTones(slot==0?db:c0.bassDb,slot==1?db:c0.vocalDb,c0.deessDb,slot==2?db:c0.airDb,c0.balanceSteps));
     if(service!=null)service.refreshDsp();
     refreshUi[0].run();act.refresh();
    }
   });
   quickBox.addView(qb,new LinearLayout.LayoutParams(-1,act.dp(30)));
   qLabels[qi]=ql;qBars[qi]=qb;
  }

  // 6. Collapsible Pro Lab (hidden by default! Everything inline — zero nested modal spam)
  final LinearLayout labBox=new LinearLayout(act);
  labBox.setOrientation(LinearLayout.VERTICAL);labBox.setPadding(act.dp(4),act.dp(4),act.dp(4),act.dp(4));
  labBox.setVisibility(View.GONE);
  final Button labToggle=act.button("进阶发烧实验室（HQPlayer / 空间头追 / 校准 / B站无损）▾",()->{
   labBox.setVisibility(labBox.getVisibility()==View.VISIBLE?View.GONE:View.VISIBLE);
   refreshUi[0].run();
  });
  labToggle.setTextSize(11.5f);labToggle.setTextColor(0xffb4b4c0);
  box.addView(labToggle,new LinearLayout.LayoutParams(-1,act.dp(36)){{setMargins(act.dp(3),act.dp(4),act.dp(3),act.dp(2));}});
  box.addView(labBox,new LinearLayout.LayoutParams(-1,-2));

  // Inline HQPlayer pills
  labBox.addView(sectionHeading(act,"HQPlayer 升频与实时 DSD（USB 小尾巴生效）",4));
  final String[] hqLabels={"关","1024升频","DSD64","DSD128"};
  final Button[] hqBtns=addPillRow(act,labBox,hqLabels,34,11f,4,w->{
   UsbExclusive.setHqMode(act,w);
   if(service!=null)service.outputModeChanged();
   refreshUi[0].run();act.refresh();
  });

  // Inline 360 HRTF + Head Tracking + .sofa
  labBox.addView(sectionHeading(act,"360° 空间双耳与头部追踪",2));
  final String[] hrtfLabels={"关","监听±30°","宽幕±40°","个人.sofa"};
  final Button[] hrtfBtns=addPillRow(act,labBox,hrtfLabels,34,11f,4,w->{
   if(w==HrtfEngine.MODE_CUSTOM_SOFA && !SofaHrtf.hasCustom(act)){
    act.pickSofaFile(()->{refreshUi[0].run();act.refresh();});
    return;
   }
   UsbExclusive.setHrtfMode(act,w);
   if(service!=null)service.refreshDsp();
   refreshUi[0].run();act.refresh();
  });

  final LinearLayout hrtfTuneBox=new LinearLayout(act);
  hrtfTuneBox.setOrientation(LinearLayout.VERTICAL);hrtfTuneBox.setPadding(act.dp(6),act.dp(2),act.dp(6),act.dp(4));
  labBox.addView(hrtfTuneBox,new LinearLayout.LayoutParams(-1,-2));
  final TextView sofaInfoLabel=act.text("",11,0xffb8e6ff);sofaInfoLabel.setGravity(Gravity.LEFT);
  hrtfTuneBox.addView(sofaInfoLabel);
  final TextView headLabel=act.text("",11,0xffd4d4dc);headLabel.setGravity(Gravity.LEFT);UiStyle.applyTabular(headLabel);
  hrtfTuneBox.addView(headLabel);
  final SeekBar headBar=new SeekBar(act);headBar.setMax(45);headBar.setProgressTintList(ColorStateList.valueOf(Color.WHITE));headBar.setThumbTintList(ColorStateList.valueOf(Color.WHITE));
  headBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
   public void onStartTrackingTouch(SeekBar s){}public void onStopTrackingTouch(SeekBar s){refreshUi[0].run();}
   public void onProgressChanged(SeekBar s,int p,boolean user){
    if(!user)return;int pct=80+p;UsbExclusive.setHrtfHeadScale(act,pct);if(service!=null)service.refreshDsp();
    headLabel.setText(String.format(Locale.US,"头围 ITD  %d%%（%.0f μs）",pct,HrtfEngine.computeItdUs(UsbExclusive.hrtfMode(act),pct)));
   }
  });
  hrtfTuneBox.addView(headBar,new LinearLayout.LayoutParams(-1,act.dp(28)));
  final TextView pinnaLabel=act.text("",11,0xffd4d4dc);pinnaLabel.setGravity(Gravity.LEFT);UiStyle.applyTabular(pinnaLabel);
  hrtfTuneBox.addView(pinnaLabel);
  final SeekBar pinnaBar=new SeekBar(act);pinnaBar.setMax(80);pinnaBar.setProgressTintList(ColorStateList.valueOf(Color.WHITE));pinnaBar.setThumbTintList(ColorStateList.valueOf(Color.WHITE));
  pinnaBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
   public void onStartTrackingTouch(SeekBar s){}public void onStopTrackingTouch(SeekBar s){refreshUi[0].run();}
   public void onProgressChanged(SeekBar s,int p,boolean user){
    if(!user)return;int pct=50+p;UsbExclusive.setHrtfPinnaDepth(act,pct);if(service!=null)service.refreshDsp();
    pinnaLabel.setText("耳廓外化深度  "+pct+"%");
   }
  });
  hrtfTuneBox.addView(pinnaBar,new LinearLayout.LayoutParams(-1,act.dp(28)));

  final Button[] htBtns=addPillRow(act,hrtfTuneBox,new String[]{"关头追","耳机IMU","机身陀螺"},32,11f,4,w->{
   UsbExclusive.setHeadTrackingMode(act,w);
   if(service!=null){service.syncHeadTracker();service.refreshDsp();}
   refreshUi[0].run();act.refresh();
  });

  final LinearLayout recenterRow=new LinearLayout(act);
  recenterRow.setOrientation(LinearLayout.HORIZONTAL);recenterRow.setGravity(Gravity.CENTER_VERTICAL);
  final TextView yawLabel=act.text("",11,0xff9ee8c7);yawLabel.setGravity(Gravity.LEFT);UiStyle.applyTabular(yawLabel);
  Button sofaPickBtn=act.button("换.sofa",()->act.pickSofaFile(()->{refreshUi[0].run();act.refresh();}));sofaPickBtn.setTextSize(11f);
  Button recenterBtn=act.button("归中",()->{if(service!=null)service.recenterHeadTracker();refreshUi[0].run();});recenterBtn.setTextSize(11f);
  recenterRow.addView(yawLabel,new LinearLayout.LayoutParams(0,-2,1f));
  recenterRow.addView(sofaPickBtn,new LinearLayout.LayoutParams(-2,act.dp(30)){{rightMargin=act.dp(4);}});
  recenterRow.addView(recenterBtn,new LinearLayout.LayoutParams(-2,act.dp(30)));
  hrtfTuneBox.addView(recenterRow,new LinearLayout.LayoutParams(-1,-2){{bottomMargin=act.dp(4);}});

  // Inline FDN, PAE & De-Clipper pills (all neatly inside collapsed Pro Lab — zero main-panel clutter!)
  labBox.addView(sectionHeading(act,"16 路 FDN 厅堂余韵",2));
  final int[] fdnVals={HallFdnEngine.MODE_AUTO,HallFdnEngine.MODE_OFF,HallFdnEngine.MODE_VIENNA,HallFdnEngine.MODE_CATHEDRAL};
  final Button[] fdnBtns=addPillRow(act,labBox,new String[]{"自动","关","维也纳","大教堂"},32,11f,4,i->{
   UsbExclusive.setHallFdnMode(act,fdnVals[i]);
   if(service!=null)service.refreshDsp();
   refreshUi[0].run();act.refresh();
  });

  labBox.addView(sectionHeading(act,"STFT 直达声 / 环境声物理分离（PAE）",2));
  final Button[] paeBtns=addPillRow(act,labBox,StemMixerEngine.PAE_SHORT,32,11f,4,w->{
   UsbExclusive.setPaeMode(act,w);
   if(service!=null)service.refreshDsp();
   refreshUi[0].run();act.refresh();
  });

  labBox.addView(sectionHeading(act,"Janssen AR 反削波与三段动态解放",2));
  final Button[] dynBtns=addPillRow(act,labBox,new String[]{"关","自然修复","强力动态"},32,11f,4,w->{
   UsbExclusive.setDynRestoreMode(act,w);
   if(service!=null)service.refreshDsp();
   refreshUi[0].run();act.refresh();
  });

  CheckedTextView unmaskRow=(CheckedTextView)act.getLayoutInflater().inflate(android.R.layout.simple_list_item_multiple_choice,labBox,false);
  unmaskRow.setText("动态解掩蔽（215Hz 自动去闷 / 6.8kHz 柔齿音）");
  unmaskRow.setTextColor(Color.WHITE);unmaskRow.setTextSize(12f);unmaskRow.setPadding(act.dp(6),act.dp(4),act.dp(6),act.dp(4));
  unmaskRow.setOnClickListener(v->{
   UsbExclusive.setDynamicUnmask(act,!UsbExclusive.dynamicUnmask(act));
   if(service!=null)service.refreshDsp();
   refreshUi[0].run();act.refresh();
  });
  labBox.addView(unmaskRow);

  CheckedTextView phaseRow=(CheckedTextView)act.getLayoutInflater().inflate(android.R.layout.simple_list_item_multiple_choice,labBox,false);
  phaseRow.setText("4096 阶零相移线性相位卷积（极致通透）");
  phaseRow.setTextColor(Color.WHITE);phaseRow.setTextSize(12f);phaseRow.setPadding(act.dp(6),act.dp(4),act.dp(6),act.dp(4));
  phaseRow.setOnClickListener(v->{
   UsbExclusive.setPhaseLinearMode(act,!UsbExclusive.phaseLinearMode(act));
   if(service!=null)service.refreshDsp();
   refreshUi[0].run();act.refresh();
  });
  labBox.addView(phaseRow);

  // Compact tool buttons (2x2 + 1) for form/guided workflows only
  LinearLayout toolRow1=new LinearLayout(act);labBox.addView(toolRow1,new LinearLayout.LayoutParams(-1,-2){{topMargin=act.dp(4);}});
  Button calBtn=act.button("60秒耳道校准",()->EarCalibrationUi.show(act,service,()->{refreshUi[0].run();act.refresh();}));calBtn.setTextSize(11.5f);
  Button stemFineBtn=act.button("四轨精细拉杆",()->showStemMixer(act,service,()->{refreshUi[0].run();act.refresh();}));stemFineBtn.setTextSize(11.5f);
  act.addButton(toolRow1,calBtn);act.addButton(toolRow1,stemFineBtn);

  LinearLayout toolRow2=new LinearLayout(act);labBox.addView(toolRow2,new LinearLayout.LayoutParams(-1,-2));
  Button biliSessBtn=act.button("",()->showBiliSessdata(act,service,()->{refreshUi[0].run();act.refresh();}));biliSessBtn.setTextSize(11.5f);
  Button advTuneBtn=act.button("10段PEQ与专业调音",()->showAdvancedTuning(act,service,()->{refreshUi[0].run();act.refresh();}));advTuneBtn.setTextSize(11.5f);
  act.addButton(toolRow2,biliSessBtn);act.addButton(toolRow2,advTuneBtn);

  Button advPlayBtn=act.button("硬件直通、离线缓存与播放偏好",()->showAdvancedPlayback(act,service,()->{refreshUi[0].run();act.refresh();}));
  advPlayBtn.setTextSize(11.5f);
  labBox.addView(advPlayBtn,new LinearLayout.LayoutParams(-1,act.dp(38)){{setMargins(act.dp(3),act.dp(2),act.dp(3),act.dp(2));}});

  final Runnable syncEarCareMeta=()->{
   int mins=service==null?0:service.earCarePlayMinutes();
   int lim=UsbExclusive.earCareRestMinutes(act);
   int remSec=service==null?0:service.earRestRemainingSec();
   double fatDb=EarDoseMeter.progressiveFatigueAttenDb(mins);
   StringBuilder sb=new StringBuilder();
   if(remSec>0){
    sb.append(String.format(Locale.US,"耳蜗透气倒计时 %d:%02d（摘下耳机放松）",remSec/60,remSec%60));
   }else{
    sb.append("连续戴耳机 ").append(mins).append(" 分钟");
    if(lim>0)sb.append(" / ").append(lim).append(" 分提醒");
    if(fatDb<=-0.4)sb.append(String.format(Locale.US," · 渐进减压 %.1f dB",fatDb));
   }
   EarDoseMeter.Summary dose=service==null?null:service.earDoseSummary();
   if(dose!=null){
    sb.append("\n").append(EarDoseMeter.formatDoseSummary(dose));
   }else{
    sb.append("\nUSB + 蓝牙 + 有线全通道上限 · 1.2s 防炸耳软起声");
   }
   earCareMeta.setText(sb.toString());
   earRestNowBtn.setText(remSec>0?String.format(Locale.US,"透气中 %d:%02d · 结束",remSec/60,remSec%60):"暂停透气 5 分钟");
  };
  final Runnable syncYawLabel=()->{
   int htm=UsbExclusive.headTrackingMode(act);
   if(htm>HeadTracker.MODE_OFF){
    String lbl=HeadTracker.sensorLabel();
    yawLabel.setText(String.format(Locale.US,"偏航 %+.1f°%s",HeadTracker.currentYawDeg(),lbl.isEmpty()?"":(" · "+lbl)));
   }else yawLabel.setText(SofaHrtf.hasCustom(act)?("已载入 "+SofaHrtf.savedName(act)):"头追未开启");
  };

  refreshUi[0]=()->{
   int v=UsbExclusive.uacVolume(act);HiFiDsp.Config dc=HiFiDsp.load(act);int activeProf=HiFiDsp.activeProfile(act);
   boolean autoOn=UsbExclusive.smartAutoTune(act);
   SmartAutoTuner.Decision sd=service==null?null:service.smartAutoDecision();
   HiFiDsp.Config eff=service!=null?service.effectiveDspConfig():dc;
   int activeMode=(autoOn && sd!=null)?sd.mode:HiFiDsp.activeMasterMode(act);
   int accent=act.uiAccentColor();
   int luma=(Color.red(accent)*299+Color.green(accent)*587+Color.blue(accent)*114)/1000;
   if(luma<145)accent=0xfff0f0f4;

   // Auto-tune hero strip styling
   autoStrip.setBackground(UiStyle.roundedStrokeBg(act,autoOn?0x24ffffff:UiStyle.SURFACE_SUBTLE,autoOn?0x66ffffff:UiStyle.BORDER,0.9f,14));
   autoStatePill.setText(autoOn?"已开启":"未开启");
   autoStatePill.setTextColor(autoOn?0xff0a0a0c:0xffb4b4c0);
   autoStatePill.setBackground(autoOn?UiStyle.roundedBg(act,accent,9):UiStyle.roundedStrokeBg(act,0x14ffffff,0x33ffffff,0.8f,9));
   if(autoOn){
    if(sd!=null){
     String mn=HiFiDsp.MASTER_MODE_NAMES[sd.mode];
     autoSub.setText(sd.userLocked?("本首已锁定「"+mn+"」· 下首恢复自动智选"):("当前自动匹配「"+mn+"」（"+sd.reason+"）"));
    }else{
     autoSub.setText("播放歌曲时自动跳过前奏静音并匹配最佳模式");
    }
    autoResetChip.setVisibility((sd!=null && sd.userLocked)?View.VISIBLE:View.GONE);
   }else{
    autoSub.setText("切歌自动识别曲风配最佳模式，前奏静音不误判");
    autoResetChip.setVisibility(View.GONE);
   }

   for(int p=0;p<profBtns.length;p++)stylePill(act,profBtns[p],p==activeProf,accent);
   if(activeProf==HiFiDsp.PROFILE_IE200){
    profHint.setVisibility(View.VISIBLE);
    profHint.setText("IE 200 · 已加载 2025 B&K 5128 8段扩散场靶曲线（直通模式自动旁路）");
   }else if(activeProf==HiFiDsp.PROFILE_MERMAID){
    profHint.setVisibility(View.VISIBLE);
    profHint.setText("TRN 美人鱼 · 已加载 2025 B&K 5128 7段扩散场靶曲线（直通模式自动旁路）");
   }else{
    profHint.setVisibility(View.GONE);
   }

   boolean ab=HiFiDsp.isAbBypass();
   for(int m=0;m<modeBtns.length;m++){
    if(modeBtns[m]==null)continue;
    boolean sel=!ab && (m==activeMode || (m==0 && !autoOn && dc.isBitPerfectBypass()));
    stylePill(act,modeBtns[m],sel,accent);
   }
   abBtn.setText(ab?"正在听原声 · 点此恢复":"原声 A/B 对比");
   stylePill(act,abBtn,ab,accent);
   modeDesc.setText(masterModeHint(activeMode,eff));

   // Sync v2.40 8 top-journal switches + 3-level intensity pill + quiet inline plain-Chinese explanation bar
   int strLv=UsbExclusive.v240Strength(act);
   v240StrengthBtn.setText("力度："+UsbExclusive.v240StrengthLabel(strLv));
   stylePill(act,v240StrengthBtn,!ab && strLv!=UsbExclusive.STRENGTH_STANDARD,accent);
   boolean[] v230On={
    UsbExclusive.veilMode(act),
    UsbExclusive.sootheMode(act),
    UsbExclusive.bweMode(act),
    UsbExclusive.dynRestoreMode(act)>DynamicRestorer.MODE_OFF,
    UsbExclusive.stage3dPro(act),
    UsbExclusive.dereverbMode(act),
    UsbExclusive.subOctaveMode(act),
    UsbExclusive.tapeMode(act)
   };
   int v230Cnt=0;
   StringBuilder onList=new StringBuilder();
   for(int i=0;i<8;i++){
    if(v230On[i]){
     v230Cnt++;
     if(onList.length()>0)onList.append(" + ");
     onList.append(v230Names[i]);
    }
    stylePill(act,v230Btns[i],!ab && v230On[i],accent);
   }
   v230Heading.setText("顶刊八核增强（已开 "+v230Cnt+"/8）");
   if(ab){
    v230TipTv.setText("当前处于「原声 A/B 对比」：全部 8 核已暂时旁路，方便直接盲听对比前后变化。");
   }else if(!lastV230Tip[0].isEmpty()){
    v230TipTv.setText(lastV230Tip[0]);
   }else if(v230Cnt>0){
    v230TipTv.setText("已生效："+onList+"（"+UsbExclusive.v240StrengthLabel(strLv)+"力度）· 点任意开关自由组合并查看白话说明。");
   }else{
    v230TipTv.setText("当前 8 核均已关闭（纯原声直通）· 点上面任意开关可独立体验，右上角可切轻柔/标准/极致力度。");
   }

   int curSt=UsbExclusive.stemPreset(act);
   for(int i=0;i<stemQuickBtns.length;i++)stylePill(act,stemQuickBtns[i],curSt==stemQuickIds[i],accent);

   boolean qOpen=quickBox.getVisibility()==View.VISIBLE;
   quickToggle.setText((qOpen?"收起快速微调 ▴  ":"快速微调（低 ")+String.format(Locale.US,"%+d · 声 %+d · 亮 %+d dB",eff.bassDb,eff.vocalDb,eff.airDb)+(qOpen?"":"）▾"));
   int[] qVals={eff.bassDb,eff.vocalDb,eff.airDb};
   for(int qi=0;qi<3;qi++){
    qLabels[qi].setText(qTitles[qi]+"  "+HiFiDsp.dbOffsetLabel(qVals[qi]));
    if(!qBars[qi].isPressed() && qBars[qi].getProgress()!=qVals[qi]+6)qBars[qi].setProgress(qVals[qi]+6);
   }

   boolean labOpen=labBox.getVisibility()==View.VISIBLE;
   labToggle.setText(labOpen?"收起进阶发烧实验室 ▴":"进阶发烧实验室（HQPlayer / 空间头追 / 校准 / B站无损）▾");

   android.hardware.usb.UsbManager um=(android.hardware.usb.UsbManager)act.getSystemService(Context.USB_SERVICE);
   android.hardware.usb.UsbDevice dac=UsbDacDriver.findDac(um);
   authBtn.setVisibility(dac!=null && !um.hasPermission(dac)?View.VISIBLE:View.GONE);
   bgBtn.setVisibility(act.batteryRestricted()?View.VISIBLE:View.GONE);
   boolean earOn=UsbExclusive.earCareEnabled(act);
   int earCap=UsbExclusive.earCareMaxUacVol(act);
   int earRest=UsbExclusive.earCareRestMinutes(act);
   int effCap=SleepMode.effectiveUacCap(act);
   boolean showUsbVol=(dac!=null) || UsbExclusive.enabled(act) || (service!=null && service.activeUacSession()!=null);
   volLabel.setVisibility(showUsbVol?View.VISIBLE:View.GONE);
   volBar.setVisibility(showUsbVol?View.VISIBLE:View.GONE);
   volLabel.setText("USB 独占音量  "+UsbExclusive.uacVolumeLabel(v)+(effCap<100 && v>=effCap?SleepMode.uacCapTag(act):""));
   if(!volBar.isPressed() && volBar.getProgress()!=v)volBar.setProgress(v);
   usbRow.setChecked(UsbExclusive.enabled(act));
   nightRow.setChecked(eff.nightLoudness);
   earCareRow.setChecked(earOn);
   earCareBox.setVisibility(earOn?View.VISIBLE:View.GONE);
   if(earOn){
    syncEarCareMeta.run();
    int mint=0xff6cd9a8;
    for(int i=0;i<capVals.length;i++)stylePill(act,capBtns[i],capVals[i]==earCap,mint);
    for(int i=0;i<restVals.length;i++)stylePill(act,restBtns[i],restVals[i]==earRest,mint);
    boolean earSens=UsbExclusive.earCareSensitive(act);
    earSensBtn.setText(earSens?"敏感 75dBA（已开）":"标准 80dBA");
    stylePill(act,earSensBtn,earSens,mint);
    stylePill(act,earRestNowBtn,service!=null && service.earRestBreakActive(),mint);
   }

   if(labOpen){
    int hqM=UsbExclusive.hqMode(act);
    for(int i=0;i<hqBtns.length;i++)stylePill(act,hqBtns[i],i==hqM,accent);
    int hm=UsbExclusive.hrtfMode(act);
    for(int i=0;i<hrtfBtns.length;i++)stylePill(act,hrtfBtns[i],i==hm,accent);
    hrtfTuneBox.setVisibility(hm>HrtfEngine.MODE_OFF?View.VISIBLE:View.GONE);
    if(hm>HrtfEngine.MODE_OFF){
     boolean isSofa=(hm==HrtfEngine.MODE_CUSTOM_SOFA);
     SofaHrtf.Table st=SofaHrtf.current();
     sofaInfoLabel.setVisibility(isSofa?View.VISIBLE:View.GONE);
     if(isSofa)sofaInfoLabel.setText(st!=null?("个人 .sofa："+st.name+"（"+st.count()+"方位 · "+st.irLen+"阶）"):"尚未导入 .sofa 文件");
     int kv=isSofa?View.GONE:View.VISIBLE;
     headLabel.setVisibility(kv);headBar.setVisibility(kv);pinnaLabel.setVisibility(kv);pinnaBar.setVisibility(kv);
     if(!isSofa){
      int hs=UsbExclusive.hrtfHeadScale(act),pd=UsbExclusive.hrtfPinnaDepth(act);
      headLabel.setText(String.format(Locale.US,"头围 ITD  %d%%（%.0f μs）",hs,HrtfEngine.computeItdUs(hm,hs)));
      pinnaLabel.setText("耳廓外化深度  "+pd+"%");
      if(!headBar.isPressed() && headBar.getProgress()!=hs-80)headBar.setProgress(hs-80);
      if(!pinnaBar.isPressed() && pinnaBar.getProgress()!=pd-50)pinnaBar.setProgress(pd-50);
     }
     int htm=UsbExclusive.headTrackingMode(act);
     for(int i=0;i<htBtns.length;i++)stylePill(act,htBtns[i],i==htm,accent);
     syncYawLabel.run();
    }
    int fdnU=UsbExclusive.hallFdnMode(act);
    for(int i=0;i<fdnBtns.length;i++)stylePill(act,fdnBtns[i],fdnVals[i]==fdnU,accent);
    int paeM=UsbExclusive.paeMode(act);
    for(int i=0;i<paeBtns.length;i++)stylePill(act,paeBtns[i],i==paeM,accent);
    int dm=UsbExclusive.dynRestoreMode(act);
    for(int i=0;i<dynBtns.length;i++)stylePill(act,dynBtns[i],i==dm,accent);
    unmaskRow.setChecked(UsbExclusive.dynamicUnmask(act));
    phaseRow.setChecked(UsbExclusive.phaseLinearMode(act));
    calBtn.setText(EarCalibration.load(act).isActive()?"耳道校准（已启用）":"60秒耳道校准");
    biliSessBtn.setText(BiliClient.hasUserSessdata(act)?"B站无损凭证（已启用）":"B站无损登录");
   }
   statusLine.setText(UsbExclusive.compactSummary(act,audio,service==null?null:service.activeUacSession(),service==null?null:service.sourceSpec(),service==null?"":service.engineNote(),service==null?"":service.audioTelemetry(),sd));
  };
  refreshUi[0].run();

  final Runnable[] liveSyncRef=new Runnable[1];
  liveSyncRef[0]=()->{
   if(act.isFinishing() || act.isDestroyed() || !dlg.isShowing()){
    if(service!=null)service.removeListener(liveSyncRef[0]);
    return;
   }
   refreshUi[0].run();
  };
  final Runnable[] meterTick=new Runnable[1];
  meterTick[0]=()->{
   if(act.isFinishing() || act.isDestroyed() || !dlg.isShowing())return;
   statusLine.setText(UsbExclusive.compactSummary(act,audio,service==null?null:service.activeUacSession(),service==null?null:service.sourceSpec(),service==null?"":service.engineNote(),service==null?"":service.audioTelemetry(),service==null?null:service.smartAutoDecision()));
   if(earCareBox.getVisibility()==View.VISIBLE)syncEarCareMeta.run();
   if(labBox.getVisibility()==View.VISIBLE && hrtfTuneBox.getVisibility()==View.VISIBLE)syncYawLabel.run();
   handler.postDelayed(meterTick[0],700L);
  };
  if(act.isFinishing() || act.isDestroyed())return;
  if(service!=null)service.addListener(liveSyncRef[0]);
  dlg.setContentView(sheet);
  dlg.setCanceledOnTouchOutside(true);
  dlg.setOnDismissListener(d->{handler.removeCallbacks(meterTick[0]);if(service!=null)service.removeListener(liveSyncRef[0]);});
  Window win=dlg.getWindow();
  if(win!=null){
   win.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
   win.setGravity(Gravity.BOTTOM);
   win.setLayout(WindowManager.LayoutParams.MATCH_PARENT,WindowManager.LayoutParams.WRAP_CONTENT);
   win.setDimAmount(0.55f);
  }
  act.trackDialog(dlg);
  try{
   dlg.show();
  }catch(WindowManager.BadTokenException ignored){
   if(service!=null)service.removeListener(liveSyncRef[0]);
   return;
  }
  handler.postDelayed(meterTick[0],700L);
 }

 private static void showDiagnostics(MainActivity act,PlayerService service,Handler handler,android.media.AudioManager audio){
  ScrollView scroll=new ScrollView(act);LinearLayout box=new LinearLayout(act);box.setOrientation(LinearLayout.VERTICAL);box.setPadding(act.dp(16),act.dp(8),act.dp(16),act.dp(8));scroll.addView(box);
  TextView detail=act.text("",12,0xffd4d4dc);detail.setGravity(Gravity.LEFT);detail.setLineSpacing(0,1.25f);UiStyle.applyTabular(detail);box.addView(detail);
  Runnable fill=()->detail.setText(UsbExclusive.describe(act,audio,service==null?null:service.activeUacSession(),service==null?null:service.sourceSpec(),service==null?"":service.usbStatus(),service==null?"":service.engineNote(),service==null?"":service.sleepTimerSummary(),service==null?"":service.uacKeepAliveNote(),service==null?"":service.lastPauseReason(),service==null?"":service.audioTelemetry(),service==null?null:service.smartAutoDecision()));
  fill.run();
  Button btInspectBtn=act.button("读取蓝牙真实编码与码率（LDAC / LHDC / aptX / AAC）",()->act.requestBluetoothInspectPermission(fill));
  btInspectBtn.setTextSize(12f);
  box.addView(btInspectBtn,new LinearLayout.LayoutParams(-1,act.dp(40)){{setMargins(act.dp(2),act.dp(10),act.dp(2),act.dp(2));}});
  final AlertDialog[] dRef=new AlertDialog[1];
  final Runnable[] tickDiag=new Runnable[1];
  tickDiag[0]=()->{if(act.isFinishing()||act.isDestroyed()||dRef[0]==null||!dRef[0].isShowing())return;fill.run();handler.postDelayed(tickDiag[0],1000L);};
  AlertDialog dlg=new AlertDialog.Builder(act).setTitle("完整硬件链路与实时诊断").setView(scroll).setPositiveButton("关闭",null).create();
  dRef[0]=dlg;dlg.setOnDismissListener(d->handler.removeCallbacks(tickDiag[0]));
  act.showStyled(dlg);handler.postDelayed(tickDiag[0],1000L);
 }

 private static void applyRecommendedTuning(MainActivity act,PlayerService service,Runnable onUpdated){
  HiFiDsp.applyMasterMode(act,1);
  if(UsbExclusive.smartAutoTune(act)){
   if(service!=null)service.setSmartAutoTuneEnabled(false);else UsbExclusive.setSmartAutoTune(act,false);
  }
  boolean outChanged=UsbExclusive.oversampleMode(act)!=UsbExclusive.OVERSAMPLE_OFF;
  UsbExclusive.setOversampleMode(act,UsbExclusive.OVERSAMPLE_OFF);
  UsbExclusive.setFilterMode(act,UsbExclusive.FILTER_MIN_PHASE);
  UsbExclusive.setLoudnessMatch(act,false);
  if(service!=null){if(outChanged)service.outputModeChanged();else service.refreshDsp();}
  if(onUpdated!=null)onUpdated.run();
 }

 private static void applyRecommendedOutput(MainActivity act,PlayerService service,Runnable onUpdated){
  boolean outChanged=UsbExclusive.oversampleMode(act)!=UsbExclusive.OVERSAMPLE_OFF
   || !UsbExclusive.aaudioExclusive(act) || !UsbExclusive.usbRawDsdEnabled(act);
  UsbExclusive.setOversampleMode(act,UsbExclusive.OVERSAMPLE_OFF);
  UsbExclusive.setFilterMode(act,UsbExclusive.FILTER_MIN_PHASE);
  UsbExclusive.setAaudioExclusive(act,true);
  UsbExclusive.setUsbRawDsdEnabled(act,true);
  UsbExclusive.setLoudnessMatch(act,false);
  UsbExclusive.setUacHwVolume(act,true);
  UsbExclusive.setIgnoreFocusLoss(act,true);
  UsbExclusive.setPureFocus(act,true);
  UsbExclusive.setBtEnhance(act,true);
  if(service!=null){
   if(outChanged)service.outputModeChanged();
   else{service.refreshUacVolume();service.restoreUnityVolume();service.refreshDsp();}
  }
  if(onUpdated!=null)onUpdated.run();
 }

 private static void showAdvancedTuning(MainActivity act,PlayerService service,Runnable onUpdated){
  ScrollView scroll=new ScrollView(act);LinearLayout box=new LinearLayout(act);box.setOrientation(LinearLayout.VERTICAL);box.setPadding(act.dp(16),act.dp(8),act.dp(16),act.dp(8));scroll.addView(box);
  final Runnable[] sync=new Runnable[1];
  java.util.function.Supplier<HiFiDsp.Config> curCfg=()->service!=null?service.effectiveDspConfig():HiFiDsp.load(act);
  Runnable refreshOnly=()->{if(service!=null)service.refreshDsp();sync[0].run();if(onUpdated!=null)onUpdated.run();};
  java.util.function.Consumer<HiFiDsp.Config> commitManual=cfg->{
   HiFiDsp.save(act,cfg);
   if(UsbExclusive.smartAutoTune(act)){
    if(service!=null)service.setSmartAutoTuneEnabled(false);else UsbExclusive.setSmartAutoTune(act,false);
   }
  };
  Runnable notify=()->{
   if(UsbExclusive.smartAutoTune(act)){
    if(service!=null)service.setSmartAutoTuneEnabled(false);else UsbExclusive.setSmartAutoTune(act,false);
   }
   refreshOnly.run();
  };

  int accent=act.uiAccentColor();
  int luma=(Color.red(accent)*299+Color.green(accent)*587+Color.blue(accent)*114)/1000;
  if(luma<145)accent=0xfff0f0f4;
  Button autoTuneBtn=act.button("一键恢复推荐亮透（旗舰揭纱）",()->applyRecommendedTuning(act,service,()->{sync[0].run();if(onUpdated!=null)onUpdated.run();}));
  autoTuneBtn.setTextColor(0xff0a0a0c);autoTuneBtn.setTextSize(14);
  autoTuneBtn.setBackground(UiStyle.roundedBg(act,accent,14));
  box.addView(autoTuneBtn,new LinearLayout.LayoutParams(-1,act.dp(44)){{setMargins(act.dp(4),act.dp(2),act.dp(4),act.dp(4));}});

  TextView autoHint=act.text("",12,0xffa1a1aa);autoHint.setGravity(Gravity.LEFT);autoHint.setLineSpacing(0,1.25f);
  autoHint.setPadding(act.dp(6),act.dp(0),act.dp(6),act.dp(6));box.addView(autoHint);

  LinearLayout quickRow=new LinearLayout(act);
  LinearLayout.LayoutParams qrLp=new LinearLayout.LayoutParams(-1,-2);qrLp.bottomMargin=act.dp(2);
  box.addView(quickRow,qrLp);
  Button pickStyleBtn=act.button("换一种听感",()->{
   String[] styles=Arrays.copyOfRange(HiFiDsp.MASTER_MODE_NAMES,1,HiFiDsp.MASTER_MODE_NAMES.length);
   int cur=(service!=null?service.effectiveMasterMode():HiFiDsp.activeMasterMode(act))-1;
   act.showStyled(new AlertDialog.Builder(act).setTitle("选择八大听感")
    .setSingleChoiceItems(styles,cur,(d,w)->{
     HiFiDsp.applyMasterMode(act,w+1);
     d.dismiss();notify.run();
    }).setNegativeButton("取消",null).create());
  });
  Button resetPureBtn=act.button("恢复纯原声",()->{
   boolean wasOut=UsbExclusive.oversampleMode(act)!=UsbExclusive.OVERSAMPLE_OFF || UsbExclusive.hqMode(act)!=HqUpsamplerEngine.MODE_OFF;
   UsbExclusive.setSmartAutoTune(act,false);
   HiFiDsp.resetBitPerfect(act);
   UsbExclusive.setOversampleMode(act,UsbExclusive.OVERSAMPLE_OFF);
   UsbExclusive.setHqMode(act,HqUpsamplerEngine.MODE_OFF);
   if(service!=null){service.setSmartAutoTuneEnabled(false);service.syncHeadTracker();if(wasOut)service.outputModeChanged();else service.refreshDsp();}
   sync[0].run();if(onUpdated!=null)onUpdated.run();
  });
  act.addButton(quickRow,pickStyleBtn);act.addButton(quickRow,resetPureBtn);
  box.addView(act.hairlineDivider());

  Button mbBtn=act.button("",()->act.showStyled(new AlertDialog.Builder(act).setTitle("3 段 LR4 母带重制").setSingleChoiceItems(HiFiDsp.MULTIBAND_NAMES,curCfg.get().multiband,(d,w)->{commitManual.accept(curCfg.get().withMultiband(w));d.dismiss();refreshOnly.run();}).setNegativeButton("取消",null).create()));
  Button holoBtn=act.button("",()->act.showStyled(new AlertDialog.Builder(act).setTitle("全息脱塞声场").setSingleChoiceItems(HiFiDsp.HOLO_NAMES,curCfg.get().holographic,(d,w)->{commitManual.accept(curCfg.get().withHolographic(w));d.dismiss();refreshOnly.run();}).setNegativeButton("取消",null).create()));
  Button dseeBtn=act.button("",()->act.showStyled(new AlertDialog.Builder(act).setTitle("DSEE 极清双倍频泛音重建").setSingleChoiceItems(HiFiDsp.DSEE_NAMES,curCfg.get().dseeMode,(d,w)->{commitManual.accept(curCfg.get().withDseeMode(w));d.dismiss();refreshOnly.run();}).setNegativeButton("取消",null).create()));
  Button convBtn=act.button("",()->act.showStyled(new AlertDialog.Builder(act).setTitle("实时 2x2 分区 FFT 卷积脉冲").setSingleChoiceItems(Convolver.PRESET_NAMES,curCfg.get().convolver,(d,w)->{
   if(w==Convolver.PRESET_CUSTOM_IRS && !Convolver.hasCustomIr(act)){
    d.dismiss();act.pickCustomIrFile(notify);
    act.toast("请选择手机中的 .irs 或 .wav 脉冲文件");return;
   }
   commitManual.accept(curCfg.get().withConvolver(w));d.dismiss();refreshOnly.run();
  }).setNegativeButton("取消",null).create()));
  Button irsBtn=act.button("",()->act.pickCustomIrFile(notify));
  Button clarityBtn=act.button("",()->act.showStyled(new AlertDialog.Builder(act).setTitle("瞬态解析「揭纱开窗」").setSingleChoiceItems(HiFiDsp.CLARITY_NAMES,curCfg.get().clarity,(d,w)->{commitManual.accept(curCfg.get().withClarity(w));d.dismiss();refreshOnly.run();}).setNegativeButton("取消",null).create()));
  Button subBassBtn=act.button("",()->act.showStyled(new AlertDialog.Builder(act).setTitle("心理声学「虚拟低音炮」").setSingleChoiceItems(HiFiDsp.SUBBASS_NAMES,curCfg.get().subBass,(d,w)->{commitManual.accept(curCfg.get().withSubBass(w));d.dismiss();refreshOnly.run();}).setNegativeButton("取消",null).create()));
  Button eqBtn=act.button("",()->act.showStyled(new AlertDialog.Builder(act).setTitle("耳机与曲风均衡预设").setSingleChoiceItems(HiFiDsp.EQ_NAMES,curCfg.get().eqPreset,(d,w)->{commitManual.accept(curCfg.get().withEqPreset(w));d.dismiss();refreshOnly.run();}).setNegativeButton("取消",null).create()));
  Button peqBtn=act.button("",()->showParametricEq(act,refreshOnly));
  Button cfBtn=act.button("",()->act.showStyled(new AlertDialog.Builder(act).setTitle("BS2B 耳机自然交叉馈电").setSingleChoiceItems(HiFiDsp.CROSSFEED_NAMES,curCfg.get().crossfeed,(d,w)->{commitManual.accept(curCfg.get().withCrossfeed(w));d.dismiss();refreshOnly.run();}).setNegativeButton("取消",null).create()));
  Button stageBtn=act.button("",()->act.showStyled(new AlertDialog.Builder(act).setTitle("M/S 空间声场").setSingleChoiceItems(HiFiDsp.STAGE3D_NAMES,curCfg.get().stage3d,(d,w)->{commitManual.accept(curCfg.get().withStage3d(w));d.dismiss();refreshOnly.run();}).setNegativeButton("取消",null).create()));
  Button warmBtn=act.button("",()->act.showStyled(new AlertDialog.Builder(act).setTitle("甲类电子管胆味").setSingleChoiceItems(HiFiDsp.WARMTH_NAMES,curCfg.get().warmth,(d,w)->{commitManual.accept(curCfg.get().withWarmth(w));d.dismiss();refreshOnly.run();}).setNegativeButton("取消",null).create()));

  HiFiDsp.Config initDc=curCfg.get();
  for(Button b:new Button[]{mbBtn,holoBtn,dseeBtn,convBtn}){box.addView(b,new LinearLayout.LayoutParams(-1,act.dp(42)){{setMargins(act.dp(4),act.dp(2),act.dp(4),act.dp(2));}});}
  TextView convMixLabel=act.text("",13,Color.WHITE);convMixLabel.setGravity(Gravity.LEFT|Gravity.CENTER_VERTICAL);convMixLabel.setPadding(act.dp(6),act.dp(2),act.dp(6),0);UiStyle.applyTabular(convMixLabel);box.addView(convMixLabel);
  SeekBar convMixBar=new SeekBar(act);convMixBar.setMin(20);convMixBar.setMax(100);convMixBar.setProgress(initDc.convMix);
  convMixBar.setProgressTintList(ColorStateList.valueOf(Color.WHITE));convMixBar.setThumbTintList(ColorStateList.valueOf(Color.WHITE));
  box.addView(convMixBar,new LinearLayout.LayoutParams(-1,act.dp(36)));
  for(Button b:new Button[]{irsBtn,clarityBtn,subBassBtn,eqBtn,peqBtn,cfBtn,stageBtn,warmBtn}){box.addView(b,new LinearLayout.LayoutParams(-1,act.dp(42)){{setMargins(act.dp(4),act.dp(2),act.dp(4),act.dp(2));}});}

  TextView bassLabel=act.text("",13,Color.WHITE);bassLabel.setGravity(Gravity.LEFT|Gravity.CENTER_VERTICAL);bassLabel.setPadding(act.dp(6),act.dp(4),act.dp(6),0);UiStyle.applyTabular(bassLabel);box.addView(bassLabel);
  SeekBar bassBar=new SeekBar(act);bassBar.setMin(0);bassBar.setMax(12);bassBar.setProgress(initDc.bassDb+6);bassBar.setProgressTintList(ColorStateList.valueOf(Color.WHITE));bassBar.setThumbTintList(ColorStateList.valueOf(Color.WHITE));box.addView(bassBar,new LinearLayout.LayoutParams(-1,act.dp(36)));
  TextView vocalLabel=act.text("",13,Color.WHITE);vocalLabel.setGravity(Gravity.LEFT|Gravity.CENTER_VERTICAL);vocalLabel.setPadding(act.dp(6),act.dp(2),act.dp(6),0);UiStyle.applyTabular(vocalLabel);box.addView(vocalLabel);
  SeekBar vocalBar=new SeekBar(act);vocalBar.setMin(0);vocalBar.setMax(12);vocalBar.setProgress(initDc.vocalDb+6);vocalBar.setProgressTintList(ColorStateList.valueOf(Color.WHITE));vocalBar.setThumbTintList(ColorStateList.valueOf(Color.WHITE));box.addView(vocalBar,new LinearLayout.LayoutParams(-1,act.dp(36)));
  TextView deessLabel=act.text("",13,Color.WHITE);deessLabel.setGravity(Gravity.LEFT|Gravity.CENTER_VERTICAL);deessLabel.setPadding(act.dp(6),act.dp(2),act.dp(6),0);UiStyle.applyTabular(deessLabel);box.addView(deessLabel);
  SeekBar deessBar=new SeekBar(act);deessBar.setMin(0);deessBar.setMax(8);deessBar.setProgress(initDc.deessDb+6);deessBar.setProgressTintList(ColorStateList.valueOf(Color.WHITE));deessBar.setThumbTintList(ColorStateList.valueOf(Color.WHITE));box.addView(deessBar,new LinearLayout.LayoutParams(-1,act.dp(36)));
  TextView airLabel=act.text("",13,Color.WHITE);airLabel.setGravity(Gravity.LEFT|Gravity.CENTER_VERTICAL);airLabel.setPadding(act.dp(6),act.dp(2),act.dp(6),0);UiStyle.applyTabular(airLabel);box.addView(airLabel);
  SeekBar airBar=new SeekBar(act);airBar.setMin(0);airBar.setMax(12);airBar.setProgress(initDc.airDb+6);airBar.setProgressTintList(ColorStateList.valueOf(Color.WHITE));airBar.setThumbTintList(ColorStateList.valueOf(Color.WHITE));box.addView(airBar,new LinearLayout.LayoutParams(-1,act.dp(36)));
  TextView balLabel=act.text("",13,Color.WHITE);balLabel.setGravity(Gravity.LEFT|Gravity.CENTER_VERTICAL);balLabel.setPadding(act.dp(6),act.dp(2),act.dp(6),0);UiStyle.applyTabular(balLabel);box.addView(balLabel);
  SeekBar balBar=new SeekBar(act);balBar.setMin(0);balBar.setMax(30);balBar.setProgress(initDc.balanceSteps+15);balBar.setProgressTintList(ColorStateList.valueOf(Color.WHITE));balBar.setThumbTintList(ColorStateList.valueOf(Color.WHITE));box.addView(balBar,new LinearLayout.LayoutParams(-1,act.dp(36)));

  String[] tTitles={
   "智能等响度补偿 + 3ms 前瞻砖墙限幅（防开调音掉音量与破音）",
   "真峰值防削波保护（ISP -1.5 dB 净空）",
   "智能跨曲音量均衡（防切歌忽大忽小）"
  };
  final CheckedTextView[] tRows=new CheckedTextView[tTitles.length];
  for(int i=0;i<tTitles.length;i++){
   final int idx=i;CheckedTextView r=(CheckedTextView)act.getLayoutInflater().inflate(android.R.layout.simple_list_item_multiple_choice,box,false);
   r.setText(tTitles[i]);r.setTextColor(Color.WHITE);r.setTextSize(13);r.setPadding(act.dp(8),act.dp(8),act.dp(8),act.dp(8));
   r.setOnClickListener(v->{
    HiFiDsp.Config cur=curCfg.get();
    if(idx==0)commitManual.accept(cur.withLoudnessMakeup(!cur.loudnessMakeup));
    else if(idx==1)commitManual.accept(cur.withIspProtect(!cur.ispProtect));
    else commitManual.accept(cur.withLoudnessNorm(!cur.loudnessNorm));
    refreshOnly.run();
   });
   tRows[i]=r;box.addView(r);
  }
  convMixBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
   public void onStartTrackingTouch(SeekBar s){}public void onStopTrackingTouch(SeekBar s){refreshOnly.run();}
   public void onProgressChanged(SeekBar s,int p,boolean user){if(!user)return;commitManual.accept(curCfg.get().withConvMix(p));convMixLabel.setText("卷积脉冲混合度（干湿比）  "+p+"%");if(service!=null)service.refreshDsp();}
  });
  SeekBar.OnSeekBarChangeListener toneListener=new SeekBar.OnSeekBarChangeListener(){
   public void onStartTrackingTouch(SeekBar s){}public void onStopTrackingTouch(SeekBar s){refreshOnly.run();}
   public void onProgressChanged(SeekBar s,int p,boolean user){
    if(!user)return;
    int bDb=bassBar.getProgress()-6,vDb=vocalBar.getProgress()-6,dDb=deessBar.getProgress()-6,aDb=airBar.getProgress()-6,bal=balBar.getProgress()-15;
    commitManual.accept(curCfg.get().withTones(bDb,vDb,dDb,aDb,bal));
    bassLabel.setText("低频下潜微调（62Hz）  "+HiFiDsp.dbOffsetLabel(bDb));
    vocalLabel.setText("人声贴耳微调（1.45kHz）  "+HiFiDsp.dbOffsetLabel(vDb));
    deessLabel.setText("女声齿音控制（6.8kHz）  "+HiFiDsp.dbOffsetLabel(dDb));
    airLabel.setText("高频空气微调（11.5kHz）  "+HiFiDsp.dbOffsetLabel(aDb));
    balLabel.setText("左右声道平衡（±3.0dB）  "+HiFiDsp.balanceLabel(bal));
    if(service!=null)service.refreshDsp();
   }
  };
  bassBar.setOnSeekBarChangeListener(toneListener);vocalBar.setOnSeekBarChangeListener(toneListener);deessBar.setOnSeekBarChangeListener(toneListener);airBar.setOnSeekBarChangeListener(toneListener);balBar.setOnSeekBarChangeListener(toneListener);
  sync[0]=()->{
   HiFiDsp.Config dc=curCfg.get();String irName=Convolver.customIrName(act);
   String profName=HiFiDsp.PROFILE_SHORT[HiFiDsp.activeProfile(act)];
   autoHint.setText("看不懂下面这些直接点上面就行：自动按「"+profName+"」配好旗舰揭纱解析、DSEE 空气泛音与防破音，原生采样率零重采样直出（保留左右平衡、深夜补偿与已导入 PEQ）。");
   mbBtn.setText("母带重制："+HiFiDsp.MULTIBAND_NAMES[dc.multiband]);
   holoBtn.setText("全息声场："+HiFiDsp.HOLO_NAMES[dc.holographic]);
   dseeBtn.setText("DSEE泛音："+HiFiDsp.DSEE_NAMES[dc.dseeMode]);
   convBtn.setText("实时卷积："+(dc.convolver==Convolver.PRESET_CUSTOM_IRS && !irName.isEmpty()?("自定义（"+irName+"）"):Convolver.PRESET_NAMES[dc.convolver]));
   int mixVis=dc.convolver>0?View.VISIBLE:View.GONE;convMixLabel.setVisibility(mixVis);convMixBar.setVisibility(mixVis);
   convMixLabel.setText("卷积脉冲混合度（干湿比）  "+dc.convMix+"%");
   if(!convMixBar.isPressed() && convMixBar.getProgress()!=dc.convMix)convMixBar.setProgress(dc.convMix);
   irsBtn.setText(irName.isEmpty()?"导入外部脉冲（.irs / .wav · 支持 4 秒 24MB 真脉冲）":("更换外部脉冲（"+irName+"）"));
   clarityBtn.setText("瞬态揭纱："+HiFiDsp.CLARITY_NAMES[dc.clarity]);
   subBassBtn.setText("虚拟低音炮："+HiFiDsp.SUBBASS_NAMES[dc.subBass]);
   eqBtn.setText("均衡预设："+HiFiDsp.EQ_NAMES[dc.eqPreset]);
   peqBtn.setText("10 段 PEQ："+dc.peq.summary());
   cfBtn.setText("交叉馈电："+HiFiDsp.CROSSFEED_NAMES[dc.crossfeed]);
   stageBtn.setText("M/S 声场："+HiFiDsp.STAGE3D_NAMES[dc.stage3d]);
   warmBtn.setText("模拟胆味："+HiFiDsp.WARMTH_NAMES[dc.warmth]);
   bassLabel.setText("低频下潜微调（62Hz）  "+HiFiDsp.dbOffsetLabel(dc.bassDb));
   vocalLabel.setText("人声贴耳微调（1.45kHz）  "+HiFiDsp.dbOffsetLabel(dc.vocalDb));
   deessLabel.setText("女声齿音控制（6.8kHz）  "+HiFiDsp.dbOffsetLabel(dc.deessDb));
   airLabel.setText("高频空气微调（11.5kHz）  "+HiFiDsp.dbOffsetLabel(dc.airDb));
   balLabel.setText("左右声道平衡（±3.0dB）  "+HiFiDsp.balanceLabel(dc.balanceSteps));
   if(!bassBar.isPressed())bassBar.setProgress(dc.bassDb+6);
   if(!vocalBar.isPressed())vocalBar.setProgress(dc.vocalDb+6);
   if(!deessBar.isPressed())deessBar.setProgress(dc.deessDb+6);
   if(!airBar.isPressed())airBar.setProgress(dc.airDb+6);
   if(!balBar.isPressed())balBar.setProgress(dc.balanceSteps+15);
   tRows[0].setChecked(dc.loudnessMakeup);tRows[1].setChecked(dc.ispProtect);tRows[2].setChecked(dc.loudnessNorm);
  };
  sync[0].run();
  act.showStyled(new AlertDialog.Builder(act).setTitle("专业精细调音 · "+HiFiDsp.PROFILE_SHORT[HiFiDsp.activeProfile(act)]).setView(scroll).setPositiveButton("完成",null).create());
 }

 private static void showAdvancedPlayback(MainActivity act,PlayerService service,Runnable onUpdated){
  ScrollView scroll=new ScrollView(act);LinearLayout box=new LinearLayout(act);box.setOrientation(LinearLayout.VERTICAL);box.setPadding(act.dp(16),act.dp(8),act.dp(16),act.dp(8));scroll.addView(box);
  final Runnable[] sync=new Runnable[1];
  int accent=act.uiAccentColor();
  int luma=(Color.red(accent)*299+Color.green(accent)*587+Color.blue(accent)*114)/1000;
  if(luma<145)accent=0xfff0f0f4;
  Button autoOutBtn=act.button("一键推荐输出设置",()->applyRecommendedOutput(act,service,()->{sync[0].run();if(onUpdated!=null)onUpdated.run();}));
  autoOutBtn.setTextColor(0xff0a0a0c);autoOutBtn.setTextSize(14);
  autoOutBtn.setBackground(UiStyle.roundedBg(act,accent,14));
  box.addView(autoOutBtn,new LinearLayout.LayoutParams(-1,act.dp(44)){{setMargins(act.dp(4),act.dp(2),act.dp(4),act.dp(4));}});
  TextView outHint=act.text("自动开启 AAudio MMAP 低抖动直通、UAC2 原生 Raw DSD 优先、纯 C 无损硬解、硬件音量直控与防打扰设置。",12,0xffa1a1aa);
  outHint.setGravity(Gravity.LEFT);outHint.setLineSpacing(0,1.25f);outHint.setPadding(act.dp(6),act.dp(0),act.dp(6),act.dp(4));box.addView(outHint);
  box.addView(act.hairlineDivider());
  Button osBtn=act.button("",()->act.showStyled(new AlertDialog.Builder(act).setTitle("整数倍软件升频").setSingleChoiceItems(UsbExclusive.OVERSAMPLE_NAMES,UsbExclusive.oversampleMode(act),(d,w)->{UsbExclusive.setOversampleMode(act,w);if(service!=null)service.outputModeChanged();d.dismiss();sync[0].run();if(onUpdated!=null)onUpdated.run();}).setNegativeButton("取消",null).create()));
  Button fltBtn=act.button("",()->act.showStyled(new AlertDialog.Builder(act).setTitle("数字重采样滤波器").setSingleChoiceItems(UsbExclusive.FILTER_NAMES,UsbExclusive.filterMode(act),(d,w)->{UsbExclusive.setFilterMode(act,w);if(service!=null && UsbExclusive.oversampleMode(act)>0)service.outputModeChanged();d.dismiss();sync[0].run();if(onUpdated!=null)onUpdated.run();}).setNegativeButton("取消",null).create()));
  Button cacheBtn=act.button("",()->{
   int curMb=AudioDiskCache.limitMb(act),sel=2;
   for(int i=0;i<AudioDiskCache.LIMIT_MB_OPTIONS.length;i++)if(AudioDiskCache.LIMIT_MB_OPTIONS[i]==curMb){sel=i;break;}
   act.showStyled(new AlertDialog.Builder(act).setTitle("自动离线听歌缓存（地铁/无网秒开）")
    .setSingleChoiceItems(AudioDiskCache.LIMIT_LABELS,sel,(d,w)->{
     AudioDiskCache.setLimitMb(act,AudioDiskCache.LIMIT_MB_OPTIONS[w]);
     d.dismiss();sync[0].run();if(onUpdated!=null)onUpdated.run();
     act.toast(AudioDiskCache.LIMIT_MB_OPTIONS[w]==0?"已关闭并清空离线缓存":"离线缓存上限已设为 "+AudioDiskCache.LIMIT_MB_OPTIONS[w]+" MB");
    })
    .setNeutralButton("立即清空缓存",(d,w)->{AudioDiskCache.clearAll(act);sync[0].run();if(onUpdated!=null)onUpdated.run();act.toast("已清空离线歌曲缓存");})
    .setNegativeButton("取消",null).create());
  });
  Button bgBtn=act.button("打开系统应用耗电设置（确认开启后台高耗电）",act::openAppBatterySettings);
  for(Button b:new Button[]{osBtn,fltBtn,cacheBtn,bgBtn}){box.addView(b,new LinearLayout.LayoutParams(-1,act.dp(42)){{setMargins(act.dp(4),act.dp(2),act.dp(4),act.dp(4));}});}

  String[] pTitles={
   "AAudio MMAP 硬件低抖动独占（有线/手机直推绕过系统混音器）",
   "UAC2 原生 Raw DSD 硬件直通优先（支持 DSD64/128/256，不支持自动退 DoP）",
   "纯 C 原生无损硬解（24bit FLAC / WAV 绕过安卓 16bit 截断）",
   "DSD64 / 128 / 256 DoP v1.1 兜底直通（兼容无 Raw DSD 小尾巴）",
   "EBU R128 跨曲响度统一（默认关保满幅气势；开启后拉平各曲音量）",
   "USB 硬件音量直控（DAC 芯片级衰减，保持满幅位深）",
   "超精细音量键（0.5 dB/格 · 100 级，高敏入耳塞防跳响）",
   "智能跳过曲首 / 曲尾长静音（盲听零冷场）",
   "插上耳机 / 小尾巴自动续播（免亮屏盲听）",
   "后台防抢焦点（切微信/其他应用不自动暂停）",
   "纯净音频焦点（收到消息提示音不压低音量）",
   "蓝牙耳机智能音质增强（连蓝牙自动联动编码补偿）"
  };
  final CheckedTextView[] pRows=new CheckedTextView[pTitles.length];
  for(int i=0;i<pTitles.length;i++){
   final int idx=i;CheckedTextView r=(CheckedTextView)act.getLayoutInflater().inflate(android.R.layout.simple_list_item_multiple_choice,box,false);
   r.setText(pTitles[i]);r.setTextColor(Color.WHITE);r.setTextSize(13);r.setPadding(act.dp(8),act.dp(8),act.dp(8),act.dp(8));
   r.setOnClickListener(v->{
    if(idx==0){UsbExclusive.setAaudioExclusive(act,!UsbExclusive.aaudioExclusive(act));if(service!=null)service.outputModeChanged();}
    else if(idx==1){UsbExclusive.setUsbRawDsdEnabled(act,!UsbExclusive.usbRawDsdEnabled(act));if(service!=null)service.outputModeChanged();}
    else if(idx==2){UsbExclusive.setNativeLosslessDecode(act,!UsbExclusive.nativeLosslessDecode(act));if(service!=null)service.outputModeChanged();}
    else if(idx==3){UsbExclusive.setDsdDopEnabled(act,!UsbExclusive.dsdDopEnabled(act));if(service!=null)service.outputModeChanged();}
    else if(idx==4){UsbExclusive.setLoudnessMatch(act,!UsbExclusive.loudnessMatch(act));if(service!=null)service.refreshDsp();}
    else if(idx==5){boolean n=!UsbExclusive.uacHwVolume(act);UsbExclusive.setUacHwVolume(act,n);if(service!=null)service.refreshUacVolume();}
    else if(idx==6){boolean n=!UsbExclusive.uacUltraFineVol(act);UsbExclusive.setUacUltraFineVol(act,n);if(service!=null)service.rebuildVolumeRouting();}
    else if(idx==7){UsbExclusive.setSkipSilence(act,!UsbExclusive.skipSilence(act));}
    else if(idx==8){UsbExclusive.setAutoResumeOnPlug(act,!UsbExclusive.autoResumeOnPlug(act));}
    else if(idx==9){UsbExclusive.setIgnoreFocusLoss(act,!UsbExclusive.ignoreFocusLoss(act));}
    else if(idx==10){boolean n=!UsbExclusive.pureFocus(act);UsbExclusive.setPureFocus(act,n);if(n && service!=null)service.restoreUnityVolume();}
    else{UsbExclusive.setBtEnhance(act,!UsbExclusive.btEnhance(act));if(service!=null)service.refreshDsp();}
    sync[0].run();if(onUpdated!=null)onUpdated.run();
   });
   pRows[i]=r;box.addView(r);
  }
  sync[0]=()->{
   osBtn.setText("整数升频："+UsbExclusive.OVERSAMPLE_NAMES[UsbExclusive.oversampleMode(act)]);
   fltBtn.setText("数字滤波："+UsbExclusive.FILTER_NAMES[UsbExclusive.filterMode(act)]);
   cacheBtn.setText(AudioDiskCache.summary(act));
   pRows[0].setChecked(UsbExclusive.aaudioExclusive(act));
   pRows[1].setChecked(UsbExclusive.usbRawDsdEnabled(act));
   pRows[2].setChecked(UsbExclusive.nativeLosslessDecode(act));
   pRows[3].setChecked(UsbExclusive.dsdDopEnabled(act));
   pRows[4].setChecked(UsbExclusive.loudnessMatch(act));
   pRows[5].setChecked(UsbExclusive.uacHwVolume(act));
   pRows[6].setChecked(UsbExclusive.uacUltraFineVol(act));
   pRows[7].setChecked(UsbExclusive.skipSilence(act));
   pRows[8].setChecked(UsbExclusive.autoResumeOnPlug(act));
   pRows[9].setChecked(UsbExclusive.ignoreFocusLoss(act));
   pRows[10].setChecked(UsbExclusive.pureFocus(act));
   pRows[11].setChecked(UsbExclusive.btEnhance(act));
  };
  sync[0].run();
  act.showStyled(new AlertDialog.Builder(act).setTitle("硬件直通与播放偏好").setView(scroll).setPositiveButton("完成",null).create());
 }

 private static void showStemMixer(MainActivity act,PlayerService service,Runnable onUpdated){
  ScrollView scroll=new ScrollView(act);
  LinearLayout box=new LinearLayout(act);box.setOrientation(LinearLayout.VERTICAL);box.setPadding(act.dp(16),act.dp(8),act.dp(16),act.dp(8));
  scroll.addView(box);

  TextView desc=act.text("纯 C 1024 点短时傅里叶 HPSS + 居中频谱分离，0 MB 模型体积，实时把任意立体声拆出人声、和声弦乐、鼓点瞬态与伴奏宽度。",12,0xffb4b4be);
  desc.setGravity(Gravity.LEFT);desc.setLineSpacing(0,1.25f);
  desc.setBackground(UiStyle.roundedStrokeBg(act,UiStyle.SURFACE_SUBTLE,UiStyle.BORDER,0.8f,10));
  desc.setPadding(act.dp(10),act.dp(8),act.dp(10),act.dp(8));
  box.addView(desc,new LinearLayout.LayoutParams(-1,-2){{bottomMargin=act.dp(8);}});

  final Runnable[] sync=new Runnable[1];
  LinearLayout preRow1=new LinearLayout(act);
  LinearLayout preRow2=new LinearLayout(act);
  box.addView(preRow1,new LinearLayout.LayoutParams(-1,-2));
  box.addView(preRow2,new LinearLayout.LayoutParams(-1,-2){{bottomMargin=act.dp(8);}});
  final Button[] preBtns=new Button[5];
  for(int i=0;i<5;i++){
   final int pIdx=i;
   Button pb=act.button(StemMixerEngine.PRESET_SHORT[i],()->{
    UsbExclusive.setStemPreset(act,pIdx);
    if(service!=null)service.refreshDsp();
    sync[0].run();if(onUpdated!=null)onUpdated.run();
   });
   pb.setTextSize(11.5f);pb.setSingleLine(true);
   preBtns[i]=pb;
   act.addButton(i<3?preRow1:preRow2,pb);
  }

  final TextView vLab=act.text("",13,Color.WHITE);vLab.setGravity(Gravity.LEFT);UiStyle.applyTabular(vLab);
  final SeekBar vBar=new SeekBar(act);vBar.setMax(36);
  final TextView hLab=act.text("",13,Color.WHITE);hLab.setGravity(Gravity.LEFT);UiStyle.applyTabular(hLab);
  final SeekBar hBar=new SeekBar(act);hBar.setMax(36);
  final TextView pLab=act.text("",13,Color.WHITE);pLab.setGravity(Gravity.LEFT);UiStyle.applyTabular(pLab);
  final SeekBar pBar=new SeekBar(act);pBar.setMax(36);
  final TextView wLab=act.text("",13,Color.WHITE);wLab.setGravity(Gravity.LEFT);UiStyle.applyTabular(wLab);
  final SeekBar wBar=new SeekBar(act);wBar.setMax(100);

  for(SeekBar sb:new SeekBar[]{vBar,hBar,pBar,wBar}){
   sb.setProgressTintList(ColorStateList.valueOf(Color.WHITE));
   sb.setThumbTintList(ColorStateList.valueOf(Color.WHITE));
  }
  box.addView(vLab,new LinearLayout.LayoutParams(-1,-2){{topMargin=act.dp(4);}});box.addView(vBar,new LinearLayout.LayoutParams(-1,act.dp(34)));
  box.addView(hLab,new LinearLayout.LayoutParams(-1,-2){{topMargin=act.dp(4);}});box.addView(hBar,new LinearLayout.LayoutParams(-1,act.dp(34)));
  box.addView(pLab,new LinearLayout.LayoutParams(-1,-2){{topMargin=act.dp(4);}});box.addView(pBar,new LinearLayout.LayoutParams(-1,act.dp(34)));
  box.addView(wLab,new LinearLayout.LayoutParams(-1,-2){{topMargin=act.dp(4);}});box.addView(wBar,new LinearLayout.LayoutParams(-1,act.dp(34)));

  SeekBar.OnSeekBarChangeListener sl=new SeekBar.OnSeekBarChangeListener(){
   public void onStartTrackingTouch(SeekBar s){}
   public void onStopTrackingTouch(SeekBar s){sync[0].run();if(onUpdated!=null)onUpdated.run();}
   public void onProgressChanged(SeekBar s,int progress,boolean user){
    if(!user)return;
    int vd=(vBar.getProgress()-24)*5;
    int hd=(hBar.getProgress()-24)*5;
    int pd=(pBar.getProgress()-24)*5;
    int wd=wBar.getProgress();
    UsbExclusive.setStemCustom(act,vd,hd,pd,wd);
    vLab.setText(String.format(Locale.US,"居中人声 / 主唱   %+.1f dB",vd/10f));
    hLab.setText(String.format(Locale.US,"和声 / 弦乐钢琴   %+.1f dB",hd/10f));
    pLab.setText(String.format(Locale.US,"鼓点 / 打击瞬态   %+.1f dB",pd/10f));
    wLab.setText("伴奏声场外扩      "+wd+"%");
    if(service!=null)service.refreshDsp();
   }
  };
  vBar.setOnSeekBarChangeListener(sl);hBar.setOnSeekBarChangeListener(sl);pBar.setOnSeekBarChangeListener(sl);wBar.setOnSeekBarChangeListener(sl);

  sync[0]=()->{
   int curP=UsbExclusive.stemPreset(act);
   int vd=UsbExclusive.stemVocalDbX10(act),hd=UsbExclusive.stemHarmonicDbX10(act),pd=UsbExclusive.stemPercussiveDbX10(act),wd=UsbExclusive.stemBackingWidth(act);
   int accent=act.uiAccentColor();
   int luma=(Color.red(accent)*299+Color.green(accent)*587+Color.blue(accent)*114)/1000;
   if(luma<145)accent=0xfff0f0f4;
   for(int i=0;i<preBtns.length;i++){
    boolean sel=(i==curP);
    preBtns[i].setTextColor(sel?0xff0a0a0c:Color.WHITE);
    preBtns[i].setBackground(sel?UiStyle.roundedBg(act,accent,12):UiStyle.roundedStrokeBg(act,UiStyle.SURFACE_SUBTLE,UiStyle.BORDER,0.8f,12));
   }
   vLab.setText(String.format(Locale.US,"居中人声 / 主唱   %+.1f dB",vd/10f));
   hLab.setText(String.format(Locale.US,"和声 / 弦乐钢琴   %+.1f dB",hd/10f));
   pLab.setText(String.format(Locale.US,"鼓点 / 打击瞬态   %+.1f dB",pd/10f));
   wLab.setText("伴奏声场外扩      "+wd+"%");
   if(!vBar.isPressed())vBar.setProgress(Math.max(0,Math.min(36,vd/5+24)));
   if(!hBar.isPressed())hBar.setProgress(Math.max(0,Math.min(36,hd/5+24)));
   if(!pBar.isPressed())pBar.setProgress(Math.max(0,Math.min(36,pd/5+24)));
   if(!wBar.isPressed())wBar.setProgress(Math.max(0,Math.min(100,wd)));
  };
  sync[0].run();

  AlertDialog dlg=new AlertDialog.Builder(act)
   .setTitle("实时物理分轨调音台（HPSS 四轨）")
   .setView(scroll)
   .setPositiveButton("完成",null)
   .setNeutralButton("归零关闭",(d,w)->{
    UsbExclusive.setStemPreset(act,StemMixerEngine.PRESET_OFF);
    if(service!=null)service.refreshDsp();
    if(onUpdated!=null)onUpdated.run();
   }).create();
  act.showStyled(dlg);
 }

 private static void showBiliSessdata(MainActivity act,PlayerService service,Runnable onUpdated){
  ScrollView scroll=new ScrollView(act);
  LinearLayout box=new LinearLayout(act);box.setOrientation(LinearLayout.VERTICAL);box.setPadding(act.dp(16),act.dp(8),act.dp(16),act.dp(8));
  scroll.addView(box);
  TextView guide=act.text("填入你自己的 B站 Cookie 中的 SESSDATA：\n• 普通免费账号：稳拿免费最高档 30280 高码率 AAC（避免游客被限流成 64k/132k）；\n• 大会员账号：额外解锁 24bit/96kHz 真 Hi-Res 无损 FLAC。\n凭证仅通过系统 Keystore 加密保存在本机，绝不上传或备份；更新后会自动清理旧的低码率离线缓存。",12,0xffd4d4dc);
  guide.setGravity(Gravity.LEFT);guide.setLineSpacing(0,1.25f);
  guide.setBackground(UiStyle.roundedStrokeBg(act,UiStyle.SURFACE_SUBTLE,UiStyle.BORDER,0.8f,10));
  guide.setPadding(act.dp(10),act.dp(8),act.dp(10),act.dp(8));
  LinearLayout.LayoutParams gLp=new LinearLayout.LayoutParams(-1,-2);gLp.bottomMargin=act.dp(8);box.addView(guide,gLp);

  EditText sessIn=new EditText(act);sessIn.setTextSize(12);sessIn.setMinLines(3);sessIn.setMaxLines(6);sessIn.setGravity(Gravity.TOP);
  sessIn.setHint("直接粘贴 SESSDATA 值，或整段 Cookie（会自动提取 SESSDATA）");
  UiStyle.styleInput(act,sessIn);
  box.addView(sessIn,new LinearLayout.LayoutParams(-1,-2));

  LinearLayout tools=new LinearLayout(act);
  act.addButton(tools,act.button("粘贴剪贴板",()->{
   try{
    ClipboardManager cb=(ClipboardManager)act.getSystemService(Context.CLIPBOARD_SERVICE);
    ClipData clip=cb==null?null:cb.getPrimaryClip();
    if(clip!=null && clip.getItemCount()>0){CharSequence t=clip.getItemAt(0).coerceToText(act);if(t!=null)sessIn.setText(t);}
    else act.toast("剪贴板为空");
   }catch(Exception e){act.toast("请长按输入框粘贴");}
  }));
  box.addView(tools);

  AlertDialog dlg=new AlertDialog.Builder(act)
   .setTitle("B站 Hi-Res 无损凭证")
   .setView(scroll)
   .setPositiveButton("加密保存",null)
   .setNeutralButton("清除凭证",(d,w)->{
    BiliClient.setUserSessdata(act,"");
    AudioDiskCache.clearAll(act);
    if(service!=null)service.clearResolvedStreamCaches();
    if(onUpdated!=null)onUpdated.run();
    act.toast("已清除本地 B站无损凭证并清空旧音质缓存");
   })
   .setNegativeButton("取消",null).create();
  dlg.setOnShowListener(x->dlg.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener(v->{
   String clean=BiliClient.normalizeSessdata(sessIn.getText().toString());
   if(clean.length()<8){sessIn.setError("未识别出有效的 SESSDATA");return;}
   try{
    BiliClient.setUserSessdata(act,clean);
   }catch(IllegalArgumentException ex){act.toast(ex.getMessage());return;}
   AudioDiskCache.clearAll(act);
   if(service!=null)service.clearResolvedStreamCaches();
   if(onUpdated!=null)onUpdated.run();
   dlg.dismiss();
   act.toast("已本机加密保存 SESSDATA 并清空旧缓存，下一首或重播 B站曲目即优先拉取无损 FLAC");
  }));
  act.showStyled(dlg);
 }

 private static void showParametricEq(MainActivity act,Runnable onUpdated){
  ParametricEq current=ParametricEq.load(act);
  ScrollView scroll=new ScrollView(act);
  LinearLayout box=new LinearLayout(act);box.setOrientation(LinearLayout.VERTICAL);box.setPadding(act.dp(16),act.dp(8),act.dp(16),act.dp(8));
  scroll.addView(box);

  TextView guide=act.text("支持导入或粘贴 AutoEQ / Squiglink / EqualizerAPO 标准 10 段 PEQ 参数（PK / LSC / HSC + Preamp），绑定到当前耳机档位「"+HiFiDsp.PROFILE_NAMES[HiFiDsp.activeProfile(act)]+"」。",12,0xffd4d4dc);
  guide.setGravity(Gravity.LEFT);guide.setLineSpacing(0,1.25f);
  guide.setBackground(UiStyle.roundedStrokeBg(act,UiStyle.SURFACE_SUBTLE,UiStyle.BORDER,0.8f,10));
  guide.setPadding(act.dp(10),act.dp(8),act.dp(10),act.dp(8));
  LinearLayout.LayoutParams gLp=new LinearLayout.LayoutParams(-1,-2);gLp.bottomMargin=act.dp(8);box.addView(guide,gLp);

  EditText nameIn=new EditText(act);nameIn.setSingleLine(true);nameIn.setTextSize(13);
  nameIn.setHint("曲线名称（如 IE 200 Harman）");
  nameIn.setText(current.name);
  UiStyle.styleInput(act,nameIn);
  LinearLayout.LayoutParams nLp=new LinearLayout.LayoutParams(-1,-2);nLp.bottomMargin=act.dp(6);box.addView(nameIn,nLp);

  EditText textIn=new EditText(act);textIn.setTextSize(11.5f);textIn.setMinLines(6);textIn.setMaxLines(12);textIn.setGravity(Gravity.TOP);
  textIn.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE);
  textIn.setHint("Preamp: -3.8 dB\nFilter 1: ON LSC Fc 55 Hz Gain 3.2 dB Q 0.71\nFilter 2: ON PK Fc 7650 Hz Gain -4.2 dB Q 3.80");
  textIn.setText(current.toText());
  UiStyle.styleInput(act,textIn);
  box.addView(textIn,new LinearLayout.LayoutParams(-1,-2));

  final AlertDialog[] dlgRef=new AlertDialog[1];
  LinearLayout tools=new LinearLayout(act);
  act.addButton(tools,act.button("粘贴剪贴板",()->{
   try{
    ClipboardManager cb=(ClipboardManager)act.getSystemService(Context.CLIPBOARD_SERVICE);
    ClipData clip=cb==null?null:cb.getPrimaryClip();
    if(clip!=null && clip.getItemCount()>0){CharSequence t=clip.getItemAt(0).coerceToText(act);if(t!=null)textIn.setText(t);}
    else act.toast("剪贴板为空");
   }catch(Exception e){act.toast("请长按输入框粘贴");}
  }));
  act.addButton(tools,act.button("内置专业曲线",()->{
   act.showStyled(new AlertDialog.Builder(act).setTitle("一键填入实测 AutoEQ 曲线").setItems(ParametricEq.CURATED_NAMES,(d,w)->{
    nameIn.setText(ParametricEq.CURATED_NAMES[w].split("（",2)[0]);
    textIn.setText(ParametricEq.CURATED_TEXTS[w]);
   }).setNegativeButton("取消",null).create());
  }));
  box.addView(tools);

  Button fileBtn=act.button("从手机导入 AutoEQ / Squiglink 文件 (.txt)",()->{
   if(dlgRef[0]!=null)dlgRef[0].dismiss();
   act.pickAutoEqFile(onUpdated);
  });
  box.addView(fileBtn,new LinearLayout.LayoutParams(-1,act.dp(40)){{setMargins(act.dp(4),act.dp(2),act.dp(4),act.dp(2));}});

  AlertDialog dlg=new AlertDialog.Builder(act)
   .setTitle("10 段自定义 PEQ / AutoEQ")
   .setView(scroll)
   .setPositiveButton("应用并保存",null)
   .setNeutralButton("清除 PEQ",(d,w)->{ParametricEq.clear(act);if(onUpdated!=null)onUpdated.run();act.toast("已清除当前耳机的自定义 PEQ");})
   .setNegativeButton("取消",null).create();
  dlgRef[0]=dlg;
  dlg.setOnShowListener(x->dlg.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener(v->{
   String raw=textIn.getText().toString().trim();
   if(raw.isEmpty()){ParametricEq.clear(act);if(onUpdated!=null)onUpdated.run();dlg.dismiss();act.toast("已清除自定义 PEQ");return;}
   ParametricEq parsed=ParametricEq.parseAutoEqText(raw,nameIn.getText().toString().trim());
   if(parsed.isEmpty()){textIn.setError("未识别出有效频段，请按 Filter 1: ON PK Fc 1000 Hz Gain 2.0 dB Q 1.4 格式填写");return;}
   ParametricEq.save(act,parsed);
   if(onUpdated!=null)onUpdated.run();
   dlg.dismiss();
   act.toast("已实时应用 "+parsed.bands.size()+" 段 64-bit PEQ（净空 "+String.format(Locale.US,"%+.1f dB",parsed.preampDb)+"）");
  }));
  act.showStyled(dlg);
 }
}
