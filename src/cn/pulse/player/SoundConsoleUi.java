package cn.pulse.player;
import android.app.*;
import android.content.*;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.util.*;

/** Hi-Fi sound console, diagnostics, DSP tuning, playback preferences, PEQ, and Bilibili SESSDATA dialogs extracted from MainActivity. */
final class SoundConsoleUi {
 private SoundConsoleUi(){}

 private static String masterModeHint(int mm,HiFiDsp.Config dc){
  if(HiFiDsp.isAbBypass())return "当前已瞬时切到 100% Bit-Perfect 纯原声，再点一次切回当前调音";
  switch(mm){
   case 0:return "零算术纯原声直通，不做任何染色，保留录音原始风貌";
   case 1:return "【旗舰】万元金砖黑背景 · 丝绒人声密度 · 轻度微细节与晶透光泽，杂食耐听";
   case 2:return "【旗舰】模拟森海 HD 800S 开放大耳超宽横向脱塞声场与通透空气感";
   case 3:return "【旗舰】1024 阶晶透亮丽解析 + 11.5kHz 极高频光泽 + >850Hz 颗粒瞬态，通透零浑浊";
   case 4:return "【旗舰】STAX 静电级轻盈低频 + 极速瞬态 + 飘逸极高频空气，清透如水";
   case 5:return "【声场】真 2×2 双耳 HRTF 录音棚近场音箱外化，把声音从脑中推到面前";
   case 6:return "【声场】维也纳金色大厅 1.90 秒 16 路 FDN 真·黄金余韵 + 21.3ms 早期木质反射，学习听纯音乐/钢琴/古典如临现场且零疲劳";
   case 7:return "【声场】万人体育场前排 PA 高能爆发 + 清晰亮透人声与紧致现场冲击力";
   case 8:return "【声场】IMAX 影院全景 3D 广域环绕 + 震撼极低频下潜 + 居中清晰对白，OST/电影绝配";
   case 9:return "【人声】清胸闷 · 丝绒喉韵贴耳 · 精准斩齿音 + 银铃水润泛音，女声与日系清唱绝配";
   case 10:return "【人声】128Hz 醇厚胸腔共鸣 + 260Hz 去浑浊 + 温润喉韵，男声/粤语/民谣磁性拉满";
   case 11:return "【原声】零混响录音室话筒声底 + 极速拨弦颗粒，不插电木吉他/钢琴/弦乐纤毫毕现";
   case 12:return "【护耳】自动开启 ISO 226 深夜小音量补偿 + 暖木微空间 + 柔化齿音，睡前听零疲劳";
   case 13:return "【模拟】甲类单端电子管浓郁偶次谐波与润泽光泽，不闷高频、醇厚顺滑";
   case 14:return "【模拟】复古黑胶唱头与盘带机温暖低频 + 14kHz 自然柔滑滚降，老歌胶片感拉满";
   case 15:return "【律动】深挖 210Hz 桶音不糊人声 + 柏林夜店重低音炮 + 刀刻鼓点，EDM/说唱炸裂";
   case 16:return "【律动】高速双踩不拖泥带水 + 密集编曲拎人声 + 护耳防刺，动漫 OP/ED 与 J-Rock 专属";
   default:return dc.isBitPerfectBypass()?"零算术纯原声直通":("当前自定义组合："+dc.shortTag());
  }
 }

 static void show(MainActivity act,PlayerService service,Handler handler){
  android.media.AudioManager audio=(android.media.AudioManager)act.getSystemService(Context.AUDIO_SERVICE);
  ScrollView scroll=new ScrollView(act);LinearLayout box=new LinearLayout(act);box.setOrientation(LinearLayout.VERTICAL);box.setPadding(act.dp(16),act.dp(8),act.dp(16),act.dp(8));scroll.addView(box);

  final Runnable[] refreshUi=new Runnable[1];
  TextView statusInfo=act.text("",12,0xffd4d4dc);statusInfo.setGravity(Gravity.LEFT);statusInfo.setLineSpacing(0,1.25f);
  statusInfo.setPadding(act.dp(10),act.dp(8),act.dp(10),act.dp(8));
  statusInfo.setBackground(UiStyle.roundedStrokeBg(act,UiStyle.SURFACE_SUBTLE,UiStyle.BORDER,0.8f,12));
  statusInfo.setOnClickListener(v->showDiagnostics(act,service,handler,audio));
  LinearLayout.LayoutParams stLp=new LinearLayout.LayoutParams(-1,-2);stLp.setMargins(act.dp(4),act.dp(2),act.dp(4),act.dp(8));
  box.addView(statusInfo,stLp);

  Button authBtn=act.button("检测到 USB 小尾巴 · 点击授权开启硬件独占",()->{
   android.hardware.usb.UsbManager um=(android.hardware.usb.UsbManager)act.getSystemService(Context.USB_SERVICE);
   if(UsbDacDriver.findDac(um)==null){act.toast("未检测到 USB 解码器，请检查 OTG 插口");return;}
   if(!UsbExclusive.enabled(act))UsbExclusive.setEnabled(act,true);
   if(UsbDacDriver.requestPermission(act)){if(service!=null)service.outputModeChanged();act.toast("USB 设备已授权，正在启动 UAC 硬件独占");}
   else act.toast("请在弹出的系统窗口点击「确定」完成授权");
  });
  LinearLayout.LayoutParams warnLp=new LinearLayout.LayoutParams(-1,act.dp(42));warnLp.setMargins(act.dp(4),act.dp(0),act.dp(4),act.dp(6));box.addView(authBtn,warnLp);

  Button bgBtn=act.button("开启后台不断音保护（避免息屏被系统杀后台）",act::requestBatteryUnrestricted);
  LinearLayout.LayoutParams bgLp=new LinearLayout.LayoutParams(-1,act.dp(40));bgLp.setMargins(act.dp(4),act.dp(0),act.dp(4),act.dp(6));box.addView(bgBtn,bgLp);

  TextView profTitle=act.text("1. 选择当前耳机（蓝牙/有线自动切档，外放自动保护）",12,0xffaaaaaa);
  profTitle.setGravity(Gravity.LEFT);profTitle.setPadding(act.dp(6),act.dp(2),act.dp(6),act.dp(4));box.addView(profTitle);
  LinearLayout profRow=new LinearLayout(act);
  LinearLayout.LayoutParams prLp=new LinearLayout.LayoutParams(-1,-2);prLp.bottomMargin=act.dp(8);
  box.addView(profRow,prLp);
  final Button[] profBtns=new Button[HiFiDsp.PROFILE_SHORT.length];
  for(int p=0;p<HiFiDsp.PROFILE_SHORT.length;p++){
   final int pIdx=p;
   Button pb=act.button(HiFiDsp.PROFILE_SHORT[p],()->{
    HiFiDsp.selectProfile(act,pIdx);
    if(service!=null)service.refreshDsp();
    refreshUi[0].run();act.refresh();
    act.toast("已切换到「"+HiFiDsp.PROFILE_NAMES[pIdx]+"」");
   });
   pb.setTextSize(12);
   profBtns[p]=pb;act.addButton(profRow,pb);
  }

  TextView masterTitle=act.text("2. 一键选听感（十六大师 4×4 声学矩阵 · 主屏长按音质键可秒切原声对比）",12,0xffaaaaaa);
  masterTitle.setGravity(Gravity.LEFT);masterTitle.setPadding(act.dp(6),act.dp(2),act.dp(6),act.dp(2));box.addView(masterTitle);
  int masterCount=HiFiDsp.MASTER_MODE_NAMES.length-1;
  int cols=4;
  int rowCount=(masterCount+cols-1)/cols;
  final String[] rowLabels={"旗舰解析","空间声场","人声原声","模拟律动"};
  LinearLayout[] masterRows=new LinearLayout[rowCount];
  for(int r=0;r<rowCount;r++){
   if(r<rowLabels.length){
    TextView rl=act.text(rowLabels[r],11,0xff7f7f8a);
    rl.setGravity(Gravity.LEFT);
    rl.setPadding(act.dp(6),act.dp(r==0?2:5),act.dp(6),act.dp(1));
    box.addView(rl);
   }
   masterRows[r]=new LinearLayout(act);
   box.addView(masterRows[r],new LinearLayout.LayoutParams(-1,-2));
  }
  final Button[] modeBtns=new Button[HiFiDsp.MASTER_MODE_NAMES.length];
  for(int m=1;m<HiFiDsp.MASTER_MODE_NAMES.length;m++){
   final int mIdx=m;
   Button mb=act.button(HiFiDsp.MASTER_MODE_NAMES[m],()->{
    HiFiDsp.applyMasterMode(act,mIdx);
    if(service!=null)service.refreshDsp();
    refreshUi[0].run();act.refresh();
    act.toast("已切为「"+HiFiDsp.MASTER_MODE_NAMES[mIdx]+"」· 实时生效");
   });
   mb.setTextSize(11f);
   mb.setSingleLine(true);
   mb.setEllipsize(android.text.TextUtils.TruncateAt.END);
   mb.setPadding(act.dp(4),0,act.dp(4),0);
   modeBtns[m]=mb;
   LinearLayout.LayoutParams cellLp=new LinearLayout.LayoutParams(0,act.dp(42),1f);
   cellLp.setMargins(act.dp(3),act.dp(3),act.dp(3),act.dp(3));
   masterRows[(m-1)/cols].addView(mb,cellLp);
  }

  TextView modeDesc=act.text("",12,0xffa1a1aa);modeDesc.setGravity(Gravity.LEFT);modeDesc.setLineSpacing(0,1.2f);
  modeDesc.setPadding(act.dp(6),act.dp(5),act.dp(6),act.dp(6));box.addView(modeDesc);

  LinearLayout abRow=new LinearLayout(act);
  LinearLayout.LayoutParams abRowLp=new LinearLayout.LayoutParams(-1,-2);abRowLp.bottomMargin=act.dp(6);
  box.addView(abRow,abRowLp);
  Button abBtn=act.button("原声 A/B 对比",()->{
   boolean next=!HiFiDsp.isAbBypass();
   HiFiDsp.setAbBypass(next);
   if(service!=null)service.refreshDsp();
   refreshUi[0].run();act.refresh();
   act.toast(next?"正在听纯原声（再点切回调音）":"已切回当前听感方案");
  });
  Button pureBtn=act.button("纯原声直通",()->{
   boolean wasOut=UsbExclusive.oversampleMode(act)!=UsbExclusive.OVERSAMPLE_OFF || UsbExclusive.hqMode(act)!=HqUpsamplerEngine.MODE_OFF;
   HiFiDsp.resetBitPerfect(act);
   UsbExclusive.setOversampleMode(act,UsbExclusive.OVERSAMPLE_OFF);
   UsbExclusive.setHqMode(act,HqUpsamplerEngine.MODE_OFF);
   UsbExclusive.setStemPreset(act,StemMixerEngine.PRESET_OFF);
   UsbExclusive.setPhaseLinearMode(act,false);
   UsbExclusive.setHeadTrackingMode(act,HeadTracker.MODE_OFF);
   if(service!=null){service.syncHeadTracker();if(wasOut)service.outputModeChanged();else service.refreshDsp();}
   refreshUi[0].run();act.refresh();
   act.toast("已切为纯 Bit-Perfect 无染色直通");
  });
  modeBtns[0]=pureBtn;
  act.addButton(abRow,abBtn);act.addButton(abRow,pureBtn);

  // Inline collapsible quick fine-tune sliders (Bass / Vocal / Air) so brightness & warmth are 1 tap away
  final LinearLayout quickBox=new LinearLayout(act);
  quickBox.setOrientation(LinearLayout.VERTICAL);
  quickBox.setPadding(act.dp(10),act.dp(6),act.dp(10),act.dp(8));
  quickBox.setBackground(UiStyle.roundedStrokeBg(act,UiStyle.SURFACE_SUBTLE,UiStyle.BORDER,0.8f,12));
  quickBox.setVisibility(View.GONE);
  final Button quickToggle=act.button("",()->{});
  quickToggle.setTextSize(12f);
  quickToggle.setOnClickListener(v->{
   boolean open=quickBox.getVisibility()!=View.VISIBLE;
   quickBox.setVisibility(open?View.VISIBLE:View.GONE);
   refreshUi[0].run();
  });
  LinearLayout.LayoutParams qtLp=new LinearLayout.LayoutParams(-1,act.dp(38));qtLp.setMargins(act.dp(4),act.dp(0),act.dp(4),act.dp(6));
  box.addView(quickToggle,qtLp);
  LinearLayout.LayoutParams qbLp=new LinearLayout.LayoutParams(-1,-2);qbLp.setMargins(act.dp(4),act.dp(0),act.dp(4),act.dp(8));
  box.addView(quickBox,qbLp);

  final String[] qTitles={"低音量感","人声距离","空气亮度"};
  final TextView[] qLabels=new TextView[3];
  final SeekBar[] qBars=new SeekBar[3];
  for(int qi=0;qi<3;qi++){
   final int slot=qi;
   TextView ql=act.text("",12,0xffd4d4dc);ql.setGravity(Gravity.LEFT);UiStyle.applyTabular(ql);
   ql.setPadding(act.dp(2),act.dp(qi==0?0:4),act.dp(2),0);
   quickBox.addView(ql);
   SeekBar qb=new SeekBar(act);qb.setMax(12);
   qb.setProgressTintList(ColorStateList.valueOf(Color.WHITE));qb.setThumbTintList(ColorStateList.valueOf(Color.WHITE));
   qb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
    public void onStartTrackingTouch(SeekBar s){}public void onStopTrackingTouch(SeekBar s){}
    public void onProgressChanged(SeekBar s,int p,boolean user){
     if(!user)return;
     int db=p-6;
     HiFiDsp.Config c0=HiFiDsp.load(act);
     int nb=slot==0?db:c0.bassDb,nv=slot==1?db:c0.vocalDb,na=slot==2?db:c0.airDb;
     HiFiDsp.save(act,c0.withTones(nb,nv,c0.deessDb,na,c0.balanceSteps));
     if(service!=null)service.refreshDsp();
     refreshUi[0].run();act.refresh();
    }
   });
   quickBox.addView(qb,new LinearLayout.LayoutParams(-1,act.dp(32)));
   qLabels[qi]=ql;qBars[qi]=qb;
  }

  TextView volLabel=act.text("",13,Color.WHITE);volLabel.setGravity(Gravity.LEFT|Gravity.CENTER_VERTICAL);volLabel.setPadding(act.dp(6),act.dp(2),act.dp(6),0);UiStyle.applyTabular(volLabel);box.addView(volLabel);
  SeekBar volBar=new SeekBar(act);volBar.setMin(0);volBar.setMax(100);volBar.setProgress(UsbExclusive.uacVolume(act));
  volBar.setProgressTintList(ColorStateList.valueOf(Color.WHITE));volBar.setThumbTintList(ColorStateList.valueOf(Color.WHITE));
  box.addView(volBar,new LinearLayout.LayoutParams(-1,act.dp(40)));
  volBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
   public void onStartTrackingTouch(SeekBar s){}public void onStopTrackingTouch(SeekBar s){}
   public void onProgressChanged(SeekBar s,int p,boolean user){
    if(!user)return;
    boolean earOn=UsbExclusive.earCareEnabled(act);
    int cap=UsbExclusive.earCareMaxUacVol(act);
    int safe=UsbExclusive.clampSafeUacVolume(p,earOn,cap);
    if(safe!=p)s.setProgress(safe);
    if(service!=null)service.setUacVolume(safe);else UsbExclusive.setUacVolume(act,safe);
    boolean capped=earOn && cap<100 && safe>=cap;
    volLabel.setText("USB 独占音量  "+UsbExclusive.uacVolumeLabel(safe)+(capped?" · 护耳上限":""));
   }
  });

  CheckedTextView usbRow=(CheckedTextView)act.getLayoutInflater().inflate(android.R.layout.simple_list_item_multiple_choice,box,false);
  usbRow.setText("USB 硬件独占直驱\n插 USB 小尾巴时绕过系统重采样，直接锁小尾巴晶振");
  usbRow.setTextColor(Color.WHITE);usbRow.setTextSize(13);usbRow.setPadding(act.dp(8),act.dp(8),act.dp(8),act.dp(8));
  usbRow.setOnClickListener(v->{
   boolean next=!UsbExclusive.enabled(act);UsbExclusive.setEnabled(act,next);
   if(next){
    boolean granted=UsbDacDriver.requestPermission(act);if(service!=null)service.outputModeChanged();
    act.toast(granted?"已开启 UAC 硬件独占，正在直连小尾巴":"请在弹出的系统窗口点击「确定」完成授权");
   }else{if(service!=null)service.outputModeChanged();act.toast("已关闭 USB 独占");}
   refreshUi[0].run();act.refresh();
  });
  box.addView(usbRow);

  CheckedTextView nightRow=(CheckedTextView)act.getLayoutInflater().inflate(android.R.layout.simple_list_item_multiple_choice,box,false);
  nightRow.setText("深夜小音量自动补低频\n晚上开小声听歌自动补回低音与通透度，大音量自动归零");
  nightRow.setTextColor(Color.WHITE);nightRow.setTextSize(13);nightRow.setPadding(act.dp(8),act.dp(8),act.dp(8),act.dp(8));
  nightRow.setOnClickListener(v->{
   HiFiDsp.Config cur=HiFiDsp.load(act);
   HiFiDsp.save(act,cur.withNightLoudness(!cur.nightLoudness));
   if(service!=null)service.refreshDsp();
   refreshUi[0].run();act.refresh();
  });
  box.addView(nightRow);

  CheckedTextView earCareRow=(CheckedTextView)act.getLayoutInflater().inflate(android.R.layout.simple_list_item_multiple_choice,box,false);
  earCareRow.setText("护耳听力保护（防久听疲劳与突响）\n柔化 3.4k/7.2k 刺耳峰 · 轻柔外化 · 防切歌爆响 · -2.5dBTP 尖峰护盾");
  earCareRow.setTextColor(0xffb8f2d8);earCareRow.setTextSize(13);earCareRow.setPadding(act.dp(8),act.dp(8),act.dp(8),act.dp(8));
  earCareRow.setOnClickListener(v->{
   boolean next=!UsbExclusive.earCareEnabled(act);
   if(service!=null)service.setEarCareEnabled(next);else UsbExclusive.setEarCareEnabled(act,next);
   refreshUi[0].run();act.refresh();
   act.toast(next?"已开启护耳保护：防疲劳滤峰 + 突响稳压 + 安全音量上限":"已关闭护耳听力保护");
  });
  box.addView(earCareRow);

  final LinearLayout earCareBox=new LinearLayout(act);
  earCareBox.setOrientation(LinearLayout.VERTICAL);
  earCareBox.setPadding(act.dp(10),act.dp(8),act.dp(10),act.dp(8));
  earCareBox.setBackground(UiStyle.roundedStrokeBg(act,0x1a6cd9a8,0x446cd9a8,0.8f,12));
  LinearLayout.LayoutParams ecLp=new LinearLayout.LayoutParams(-1,-2);ecLp.setMargins(act.dp(4),act.dp(2),act.dp(4),act.dp(8));
  box.addView(earCareBox,ecLp);

  final TextView earCareMeta=act.text("",11,0xff9ee8c7);
  earCareMeta.setGravity(Gravity.LEFT);earCareMeta.setLineSpacing(0,1.2f);
  earCareMeta.setPadding(act.dp(2),0,act.dp(2),act.dp(6));
  earCareBox.addView(earCareMeta);

  TextView capTitle=act.text("USB 独占安全音量上限（防止小尾巴误触震耳）",11,0xffb4c4bc);
  capTitle.setGravity(Gravity.LEFT);capTitle.setPadding(act.dp(2),0,act.dp(2),act.dp(3));
  earCareBox.addView(capTitle);
  final int[] capVals={60,70,80,100};
  final String[] capNames={"60% 极柔","70% 推荐","80% 宽松","不限"};
  final Button[] capBtns=new Button[capVals.length];
  LinearLayout capRow=new LinearLayout(act);
  earCareBox.addView(capRow,new LinearLayout.LayoutParams(-1,-2));
  for(int i=0;i<capVals.length;i++){
   final int val=capVals[i];
   Button cb=act.button(capNames[i],()->{
    if(service!=null)service.setEarCareMaxUacVol(val);else UsbExclusive.setEarCareMaxUacVol(act,val);
    refreshUi[0].run();act.refresh();
    act.toast("护耳 USB 音量上限已设为："+UsbExclusive.earCareCapLabel(val));
   });
   cb.setTextSize(11f);cb.setSingleLine(true);cb.setPadding(act.dp(4),0,act.dp(4),0);
   capBtns[i]=cb;
   LinearLayout.LayoutParams clp=new LinearLayout.LayoutParams(0,act.dp(34),1f);clp.setMargins(act.dp(2),act.dp(2),act.dp(2),act.dp(6));
   capRow.addView(cb,clp);
  }

  TextView restTitle=act.text("连续戴耳机久听提醒（WHO 60/60 护耳建议）",11,0xffb4c4bc);
  restTitle.setGravity(Gravity.LEFT);restTitle.setPadding(act.dp(2),0,act.dp(2),act.dp(3));
  earCareBox.addView(restTitle);
  final int[] restVals={30,45,60,0};
  final String[] restNames={"30分","45分","60分","关闭"};
  final Button[] restBtns=new Button[restVals.length];
  LinearLayout restRow=new LinearLayout(act);
  earCareBox.addView(restRow,new LinearLayout.LayoutParams(-1,-2));
  for(int i=0;i<restVals.length;i++){
   final int mins=restVals[i];
   Button rb=act.button(restNames[i],()->{
    if(service!=null)service.setEarCareRestMinutes(mins);else UsbExclusive.setEarCareRestMinutes(act,mins);
    refreshUi[0].run();act.refresh();
    act.toast(mins>0?"已设为连续戴耳机 "+mins+" 分钟提醒休息":"已关闭连续久听提醒");
   });
   rb.setTextSize(11f);rb.setSingleLine(true);rb.setPadding(act.dp(4),0,act.dp(4),0);
   restBtns[i]=rb;
   LinearLayout.LayoutParams rlp=new LinearLayout.LayoutParams(0,act.dp(34),1f);rlp.setMargins(act.dp(2),act.dp(2),act.dp(2),act.dp(2));
   restRow.addView(rb,rlp);
  }

  box.addView(act.hairlineDivider());

  TextView refTitle=act.text("3. 次世代原生声学引擎（HQPlayer / 分轨 / 4s卷积 / .sofa头追）",12,0xffaaaaaa);
  refTitle.setGravity(Gravity.LEFT);refTitle.setPadding(act.dp(6),act.dp(2),act.dp(6),act.dp(4));box.addView(refTitle);

  Button hqBtn=act.button("",()->{
   int cur=UsbExclusive.hqMode(act);
   act.showStyled(new AlertDialog.Builder(act).setTitle("HQPlayer 级 C+NEON 升频与实时 DSD 调制")
    .setSingleChoiceItems(HqUpsamplerEngine.MODE_NAMES,cur,(d,w)->{
     UsbExclusive.setHqMode(act,w);
     if(service!=null)service.outputModeChanged();
     d.dismiss();refreshUi[0].run();act.refresh();
     act.toast("HQPlayer 引擎已设为："+HqUpsamplerEngine.MODE_SHORT[w]);
    }).setNegativeButton("取消",null).create());
  });
  Button stemBtn=act.button("",()->showStemMixer(act,service,()->{refreshUi[0].run();act.refresh();}));
  CheckedTextView phaseRow=(CheckedTextView)act.getLayoutInflater().inflate(android.R.layout.simple_list_item_multiple_choice,box,false);
  phaseRow.setText("4096 阶耳机线性相位校正（零相移通透）\n使用 4096 阶对称线性相位 FIR 替代最小相位卷积，消除分频相位滞后");
  phaseRow.setTextColor(Color.WHITE);phaseRow.setTextSize(12.5f);phaseRow.setPadding(act.dp(8),act.dp(6),act.dp(8),act.dp(6));
  phaseRow.setOnClickListener(v->{
   boolean next=!UsbExclusive.phaseLinearMode(act);
   UsbExclusive.setPhaseLinearMode(act,next);
   if(service!=null)service.refreshDsp();
   refreshUi[0].run();act.refresh();
   act.toast(next?"已开启 4096 阶零相移线性相位卷积":"已切回标准最小相位卷积");
  });

  Button fdnBtn=act.button("",()->{
   int cur=UsbExclusive.hallFdnMode(act);
   act.showStyled(new AlertDialog.Builder(act).setTitle("16 路 FDN 厅堂余韵（4 秒真脉冲已解锁）")
    .setSingleChoiceItems(HallFdnEngine.MODE_NAMES,cur+1,(d,w)->{
     UsbExclusive.setHallFdnMode(act,w-1);
     if(service!=null)service.refreshDsp();
     d.dismiss();refreshUi[0].run();act.refresh();
     act.toast("厅堂余韵已设为："+HallFdnEngine.MODE_SHORT[w]);
    }).setNegativeButton("取消",null).create());
  });
  Button hrtfBtn=act.button("",()->{
   int cur=UsbExclusive.hrtfMode(act);
   act.showStyled(new AlertDialog.Builder(act).setTitle("KEMAR / 个人 .sofa 360° 空间外化")
    .setSingleChoiceItems(HrtfEngine.MODE_NAMES,cur,(d,w)->{
     if(w==HrtfEngine.MODE_CUSTOM_SOFA && !SofaHrtf.hasCustom(act)){
      d.dismiss();
      act.pickSofaFile(()->{refreshUi[0].run();act.refresh();});
      act.toast("请选择手机中的标准 AES69 .sofa / .json / .wav 个人头模文件");
      return;
     }
     UsbExclusive.setHrtfMode(act,w);
     if(service!=null)service.refreshDsp();
     d.dismiss();refreshUi[0].run();act.refresh();
     act.toast("空间双耳已设为："+HrtfEngine.MODE_SHORT[w]);
    }).setNegativeButton("取消",null).create());
  });
  Button dynBtn=act.button("",()->{
   int cur=UsbExclusive.dynRestoreMode(act);
   act.showStyled(new AlertDialog.Builder(act).setTitle("实时反削波与微动态重建")
    .setSingleChoiceItems(DynamicRestorer.MODE_NAMES,cur,(d,w)->{
     UsbExclusive.setDynRestoreMode(act,w);
     if(service!=null)service.refreshDsp();
     d.dismiss();refreshUi[0].run();act.refresh();
     act.toast("反削波动态重建已设为："+DynamicRestorer.MODE_SHORT[w]);
    }).setNegativeButton("取消",null).create());
  });

  box.addView(hqBtn,new LinearLayout.LayoutParams(-1,act.dp(40)){{setMargins(act.dp(4),act.dp(2),act.dp(4),act.dp(4));}});
  box.addView(stemBtn,new LinearLayout.LayoutParams(-1,act.dp(40)){{setMargins(act.dp(4),act.dp(2),act.dp(4),act.dp(4));}});
  box.addView(phaseRow);
  LinearLayout.LayoutParams refBtnLp=new LinearLayout.LayoutParams(-1,act.dp(40));refBtnLp.setMargins(act.dp(4),act.dp(2),act.dp(4),act.dp(4));
  box.addView(fdnBtn,refBtnLp);
  box.addView(hrtfBtn,new LinearLayout.LayoutParams(-1,act.dp(40)){{setMargins(act.dp(4),act.dp(2),act.dp(4),act.dp(4));}});

  final LinearLayout hrtfTuneBox=new LinearLayout(act);
  hrtfTuneBox.setOrientation(LinearLayout.VERTICAL);
  hrtfTuneBox.setPadding(act.dp(10),act.dp(6),act.dp(10),act.dp(6));
  hrtfTuneBox.setBackground(UiStyle.roundedStrokeBg(act,UiStyle.SURFACE_SUBTLE,UiStyle.BORDER,0.8f,12));
  LinearLayout.LayoutParams htLp=new LinearLayout.LayoutParams(-1,-2);htLp.setMargins(act.dp(4),act.dp(0),act.dp(4),act.dp(6));
  box.addView(hrtfTuneBox,htLp);
  final TextView sofaInfoLabel=act.text("",12,0xffb8e6ff);sofaInfoLabel.setGravity(Gravity.LEFT);sofaInfoLabel.setPadding(act.dp(2),0,act.dp(2),act.dp(4));
  hrtfTuneBox.addView(sofaInfoLabel);
  final TextView headLabel=act.text("",12,0xffd4d4dc);headLabel.setGravity(Gravity.LEFT);UiStyle.applyTabular(headLabel);
  hrtfTuneBox.addView(headLabel);
  final SeekBar headBar=new SeekBar(act);headBar.setMax(45);
  headBar.setProgressTintList(ColorStateList.valueOf(Color.WHITE));headBar.setThumbTintList(ColorStateList.valueOf(Color.WHITE));
  headBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
   public void onStartTrackingTouch(SeekBar s){}public void onStopTrackingTouch(SeekBar s){refreshUi[0].run();}
   public void onProgressChanged(SeekBar s,int p,boolean user){
    if(!user)return;
    int pct=80+p;
    UsbExclusive.setHrtfHeadScale(act,pct);
    if(service!=null)service.refreshDsp();
    int hm=UsbExclusive.hrtfMode(act);
    headLabel.setText(String.format(Locale.US,"头围 ITD 校准  %d%%（双耳时差 %.0f μs）",pct,HrtfEngine.computeItdUs(hm,pct)));
   }
  });
  hrtfTuneBox.addView(headBar,new LinearLayout.LayoutParams(-1,act.dp(32)));
  final TextView pinnaLabel=act.text("",12,0xffd4d4dc);pinnaLabel.setGravity(Gravity.LEFT);UiStyle.applyTabular(pinnaLabel);
  hrtfTuneBox.addView(pinnaLabel);
  final SeekBar pinnaBar=new SeekBar(act);pinnaBar.setMax(80);
  pinnaBar.setProgressTintList(ColorStateList.valueOf(Color.WHITE));pinnaBar.setThumbTintList(ColorStateList.valueOf(Color.WHITE));
  pinnaBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
   public void onStartTrackingTouch(SeekBar s){}public void onStopTrackingTouch(SeekBar s){refreshUi[0].run();}
   public void onProgressChanged(SeekBar s,int p,boolean user){
    if(!user)return;
    int pct=50+p;
    UsbExclusive.setHrtfPinnaDepth(act,pct);
    if(service!=null)service.refreshDsp();
    pinnaLabel.setText("耳廓外化轮廓深度  "+pct+"%");
   }
  });
  hrtfTuneBox.addView(pinnaBar,new LinearLayout.LayoutParams(-1,act.dp(32)));

  LinearLayout spatialRow=new LinearLayout(act);
  Button sofaPickBtn=act.button("导入 .sofa 头模",()->act.pickSofaFile(()->{refreshUi[0].run();act.refresh();}));
  Button htBtn=act.button("",()->{
   int cur=UsbExclusive.headTrackingMode(act);
   act.showStyled(new AlertDialog.Builder(act).setTitle("60 Hz 360° 空间头部追踪")
    .setSingleChoiceItems(HeadTracker.MODE_NAMES,cur,(d,w)->{
     UsbExclusive.setHeadTrackingMode(act,w);
     if(service!=null){service.syncHeadTracker();service.refreshDsp();}
     d.dismiss();refreshUi[0].run();act.refresh();
     act.toast("头部追踪已设为："+HeadTracker.MODE_SHORT[w]);
    }).setNegativeButton("取消",null).create());
  });
  sofaPickBtn.setTextSize(11.5f);htBtn.setTextSize(11.5f);
  act.addButton(spatialRow,sofaPickBtn);act.addButton(spatialRow,htBtn);
  hrtfTuneBox.addView(spatialRow,new LinearLayout.LayoutParams(-1,-2));

  final LinearLayout recenterRow=new LinearLayout(act);
  recenterRow.setOrientation(LinearLayout.HORIZONTAL);
  recenterRow.setGravity(Gravity.CENTER_VERTICAL);
  final TextView yawLabel=act.text("",12,0xff9ee8c7);yawLabel.setGravity(Gravity.LEFT);UiStyle.applyTabular(yawLabel);
  Button recenterBtn=act.button("一键归中回正",()->{
   if(service!=null)service.recenterHeadTracker();
   refreshUi[0].run();
   act.toast("空间声场正前方已归中回正");
  });
  recenterBtn.setTextSize(11.5f);
  recenterRow.addView(yawLabel,new LinearLayout.LayoutParams(0,-2,1f));
  recenterRow.addView(recenterBtn,new LinearLayout.LayoutParams(-2,act.dp(34)));
  hrtfTuneBox.addView(recenterRow,new LinearLayout.LayoutParams(-1,-2){{topMargin=act.dp(4);}});

  box.addView(dynBtn,new LinearLayout.LayoutParams(-1,act.dp(40)){{setMargins(act.dp(4),act.dp(2),act.dp(4),act.dp(6));}});

  LinearLayout labRow=new LinearLayout(act);
  LinearLayout.LayoutParams labLp=new LinearLayout.LayoutParams(-1,-2);labLp.bottomMargin=act.dp(6);
  box.addView(labRow,labLp);
  Button calBtn=act.button("60秒耳道校准",()->EarCalibrationUi.show(act,service,()->{refreshUi[0].run();act.refresh();}));
  Button davBtn=act.button("WebDAV / NAS曲库",act::openWebDavBrowser);
  calBtn.setTextSize(12.5f);davBtn.setTextSize(12.5f);
  act.addButton(labRow,calBtn);act.addButton(labRow,davBtn);

  box.addView(act.hairlineDivider());

  Button biliSessBtn=act.button("",()->showBiliSessdata(act,service,()->{refreshUi[0].run();act.refresh();}));
  LinearLayout.LayoutParams subLp=new LinearLayout.LayoutParams(-1,act.dp(42));subLp.setMargins(act.dp(4),act.dp(2),act.dp(4),act.dp(4));
  box.addView(biliSessBtn,subLp);

  Button advTuneBtn=act.button("专业精细调音（4s卷积 / 10段PEQ / 虚拟低音炮 / 均衡器…）",()->showAdvancedTuning(act,service,()->{refreshUi[0].run();act.refresh();}));
  box.addView(advTuneBtn,new LinearLayout.LayoutParams(-1,act.dp(42)){{setMargins(act.dp(4),act.dp(2),act.dp(4),act.dp(4));}});

  Button advPlayBtn=act.button("硬件直通与播放偏好（AAudio独占 / Raw DSD / 升频 / 滤波…）",()->showAdvancedPlayback(act,service,()->{refreshUi[0].run();act.refresh();}));
  box.addView(advPlayBtn,new LinearLayout.LayoutParams(-1,act.dp(42)){{setMargins(act.dp(4),act.dp(2),act.dp(4),act.dp(2));}});

  final Runnable syncEarCareMeta=()->{
   int mins=service==null?0:service.earCarePlayMinutes();
   int lim=UsbExclusive.earCareRestMinutes(act);
   StringBuilder em=new StringBuilder("本轮已连续戴耳机 ").append(mins).append(" 分钟");
   if(lim>0)em.append(" / ").append(lim).append(" 分钟提醒");
   em.append(" · 摘下暂停 5 分钟自动清零");
   earCareMeta.setText(em.toString());
  };
  final Runnable syncYawLabel=()->{
   int htm=UsbExclusive.headTrackingMode(act);
   if(htm>HeadTracker.MODE_OFF){
    String lbl=HeadTracker.sensorLabel();
    yawLabel.setText(String.format(Locale.US,"当前偏航 %+.1f°%s",HeadTracker.currentYawDeg(),lbl.isEmpty()?"":(" · "+lbl)));
   }
  };

  refreshUi[0]=()->{
   int v=UsbExclusive.uacVolume(act);HiFiDsp.Config dc=HiFiDsp.load(act);int activeProf=HiFiDsp.activeProfile(act);
   int activeMode=HiFiDsp.activeMasterMode(act);
   int accent=act.uiAccentColor();
   int luma=(Color.red(accent)*299+Color.green(accent)*587+Color.blue(accent)*114)/1000;
   if(luma<145)accent=0xfff0f0f4;
   int selText=0xff0a0a0c;
   for(int p=0;p<profBtns.length;p++){
    boolean sel=(p==activeProf);
    profBtns[p].setTextColor(sel?selText:Color.WHITE);
    profBtns[p].setBackground(sel?UiStyle.roundedBg(act,accent,12):UiStyle.roundedStrokeBg(act,UiStyle.SURFACE_SUBTLE,UiStyle.BORDER,0.8f,12));
   }
   boolean ab=HiFiDsp.isAbBypass();
   for(int m=0;m<modeBtns.length;m++){
    if(modeBtns[m]==null)continue;
    boolean sel=!ab && (m==activeMode || (m==0 && dc.isBitPerfectBypass()));
    modeBtns[m].setTextColor(sel?selText:Color.WHITE);
    modeBtns[m].setBackground(sel?UiStyle.roundedBg(act,accent,12):UiStyle.roundedStrokeBg(act,UiStyle.SURFACE_SUBTLE,UiStyle.BORDER,0.8f,12));
   }
   abBtn.setText(ab?"正在听原声 · 点此恢复":"原声 A/B 对比");
   abBtn.setTextColor(ab?selText:Color.WHITE);
   abBtn.setBackground(ab?UiStyle.roundedBg(act,accent,12):UiStyle.roundedStrokeBg(act,UiStyle.SURFACE_SUBTLE,UiStyle.BORDER,0.8f,12));
   modeDesc.setText(masterModeHint(activeMode,dc));

   boolean qOpen=quickBox.getVisibility()==View.VISIBLE;
   String qSum=String.format(Locale.US,"低音 %+d · 人声 %+d · 空气 %+d dB",dc.bassDb,dc.vocalDb,dc.airDb);
   quickToggle.setText((qOpen?"收起快速微调 ▴  ":"快速微调（")+qSum+(qOpen?"":"）▾"));
   int[] qVals={dc.bassDb,dc.vocalDb,dc.airDb};
   for(int qi=0;qi<3;qi++){
    qLabels[qi].setText(qTitles[qi]+"  "+HiFiDsp.dbOffsetLabel(qVals[qi]));
    if(!qBars[qi].isPressed() && qBars[qi].getProgress()!=qVals[qi]+6)qBars[qi].setProgress(qVals[qi]+6);
   }

   android.hardware.usb.UsbManager um=(android.hardware.usb.UsbManager)act.getSystemService(Context.USB_SERVICE);
   android.hardware.usb.UsbDevice dac=UsbDacDriver.findDac(um);
   authBtn.setVisibility(dac!=null && !um.hasPermission(dac)?View.VISIBLE:View.GONE);
   bgBtn.setVisibility(act.batteryRestricted()?View.VISIBLE:View.GONE);
   boolean earOn=UsbExclusive.earCareEnabled(act);
   int earCap=UsbExclusive.earCareMaxUacVol(act);
   int earRest=UsbExclusive.earCareRestMinutes(act);
   boolean showUsbVol=(dac!=null) || UsbExclusive.enabled(act) || (service!=null && service.activeUacSession()!=null);
   volLabel.setVisibility(showUsbVol?View.VISIBLE:View.GONE);
   volBar.setVisibility(showUsbVol?View.VISIBLE:View.GONE);
   boolean capped=earOn && earCap<100 && v>=earCap;
   volLabel.setText("USB 独占音量  "+UsbExclusive.uacVolumeLabel(v)+(capped?" · 护耳上限":""));
   if(!volBar.isPressed() && volBar.getProgress()!=v)volBar.setProgress(v);
   usbRow.setChecked(UsbExclusive.enabled(act));
   nightRow.setChecked(dc.nightLoudness);
   earCareRow.setChecked(earOn);
   earCareBox.setVisibility(earOn?View.VISIBLE:View.GONE);
   if(earOn){
    syncEarCareMeta.run();
    int mint=0xff6cd9a8;
    for(int i=0;i<capVals.length;i++){
     boolean sel=(capVals[i]==earCap);
     capBtns[i].setTextColor(sel?selText:Color.WHITE);
     capBtns[i].setBackground(sel?UiStyle.roundedBg(act,mint,10):UiStyle.roundedStrokeBg(act,UiStyle.SURFACE_SUBTLE,UiStyle.BORDER,0.8f,10));
    }
    for(int i=0;i<restVals.length;i++){
     boolean sel=(restVals[i]==earRest);
     restBtns[i].setTextColor(sel?selText:Color.WHITE);
     restBtns[i].setBackground(sel?UiStyle.roundedBg(act,mint,10):UiStyle.roundedStrokeBg(act,UiStyle.SURFACE_SUBTLE,UiStyle.BORDER,0.8f,10));
    }
   }
   int hqM=UsbExclusive.hqMode(act);
   hqBtn.setText("HQPlayer 升频与 DSD："+HqUpsamplerEngine.MODE_SHORT[hqM]);
   int stP=UsbExclusive.stemPreset(act);
   int sv=UsbExclusive.stemVocalDbX10(act),sh=UsbExclusive.stemHarmonicDbX10(act),sp=UsbExclusive.stemPercussiveDbX10(act),sw=UsbExclusive.stemBackingWidth(act);
   String stText=StemMixerEngine.isActive(sv,sh,sp,sw)
    ?(stP==StemMixerEngine.PRESET_CUSTOM?String.format(Locale.US,"人声%+.1f 和声%+.1f 鼓%+.1f 宽%d%%",sv/10f,sh/10f,sp/10f,sw):StemMixerEngine.PRESET_SHORT[stP])
    :"关（点开四轨拉杆）";
   stemBtn.setText("实时物理分轨调音台："+stText);
   phaseRow.setChecked(UsbExclusive.phaseLinearMode(act));

   int fdnU=UsbExclusive.hallFdnMode(act),effFdn=HallFdnEngine.resolveEffectiveMode(fdnU,dc.convolver);
   fdnBtn.setText("16 路 FDN 厅堂："+(fdnU==HallFdnEngine.MODE_AUTO?("自动（当前 "+HallFdnEngine.modeLabel(effFdn)+"）"):HallFdnEngine.modeLabel(fdnU)));
   int hm=UsbExclusive.hrtfMode(act);
   String sofaN=SofaHrtf.savedName(act);
   hrtfBtn.setText("360° 双耳空间："+(hm==HrtfEngine.MODE_CUSTOM_SOFA && !sofaN.isEmpty()?("个人 "+sofaN):HrtfEngine.MODE_SHORT[hm]));
   hrtfTuneBox.setVisibility(hm>HrtfEngine.MODE_OFF?View.VISIBLE:View.GONE);
   if(hm>HrtfEngine.MODE_OFF){
    boolean isSofa=(hm==HrtfEngine.MODE_CUSTOM_SOFA);
    SofaHrtf.Table st=SofaHrtf.current();
    sofaInfoLabel.setVisibility(isSofa?View.VISIBLE:View.GONE);
    if(isSofa){
     sofaInfoLabel.setText(st!=null?("已载入个人 .sofa："+st.name+"（"+st.count()+" 个方位角 · "+st.irLen+" 阶 · "+UsbExclusive.rateName(st.sampleRate)+"）"):"尚未载入 .sofa 文件，点下方按钮导入");
    }
    int kemarVis=isSofa?View.GONE:View.VISIBLE;
    headLabel.setVisibility(kemarVis);headBar.setVisibility(kemarVis);
    pinnaLabel.setVisibility(kemarVis);pinnaBar.setVisibility(kemarVis);
    if(!isSofa){
     int hs=UsbExclusive.hrtfHeadScale(act),pd=UsbExclusive.hrtfPinnaDepth(act);
     headLabel.setText(String.format(Locale.US,"头围 ITD 校准  %d%%（双耳时差 %.0f μs）",hs,HrtfEngine.computeItdUs(hm,hs)));
     pinnaLabel.setText("耳廓外化轮廓深度  "+pd+"%");
     if(!headBar.isPressed() && headBar.getProgress()!=hs-80)headBar.setProgress(hs-80);
     if(!pinnaBar.isPressed() && pinnaBar.getProgress()!=pd-50)pinnaBar.setProgress(pd-50);
    }
    sofaPickBtn.setText(sofaN.isEmpty()?"导入个人 .sofa":"更换 .sofa 头模");
    int htm=UsbExclusive.headTrackingMode(act);
    htBtn.setText("60Hz 头追："+HeadTracker.MODE_SHORT[htm]);
    recenterRow.setVisibility(htm>HeadTracker.MODE_OFF?View.VISIBLE:View.GONE);
    syncYawLabel.run();
   }
   int dm=UsbExclusive.dynRestoreMode(act);
   dynBtn.setText("反削波与微动态重建："+DynamicRestorer.MODE_SHORT[dm]);
   biliSessBtn.setText(BiliClient.hasUserSessdata(act)?"B站登录凭证（SESSDATA）：已启用 · 管理":"配置 B站登录凭证（免费稳拿高码率 / 会员 FLAC）");
   statusInfo.setText(UsbExclusive.compactSummary(act,audio,service==null?null:service.activeUacSession(),service==null?null:service.sourceSpec(),service==null?"":service.engineNote(),service==null?"":service.audioTelemetry())+"\n点此查看完整硬件链路与峰值诊断 ›");
  };
  refreshUi[0].run();
  Runnable liveSync=refreshUi[0]::run;
  final AlertDialog[] dlgRef=new AlertDialog[1];
  final Runnable[] meterTick=new Runnable[1];
  meterTick[0]=()->{
   if(act.isFinishing() || act.isDestroyed() || dlgRef[0]==null || !dlgRef[0].isShowing())return;
   statusInfo.setText(UsbExclusive.compactSummary(act,audio,service==null?null:service.activeUacSession(),service==null?null:service.sourceSpec(),service==null?"":service.engineNote(),service==null?"":service.audioTelemetry())+"\n点此查看完整硬件链路与峰值诊断 ›");
   if(earCareBox.getVisibility()==View.VISIBLE)syncEarCareMeta.run();
   if(recenterRow.getVisibility()==View.VISIBLE)syncYawLabel.run();
   handler.postDelayed(meterTick[0],600L);
  };
  if(service!=null)service.addListener(liveSync);
  AlertDialog dlg=new AlertDialog.Builder(act).setTitle("Hi-Fi 音质").setView(scroll).setPositiveButton("完成",null).create();
  dlgRef[0]=dlg;
  dlg.setOnDismissListener(d->{handler.removeCallbacks(meterTick[0]);if(service!=null)service.removeListener(liveSync);});
  act.showStyled(dlg);
  handler.postDelayed(meterTick[0],600L);
 }

 private static void showDiagnostics(MainActivity act,PlayerService service,Handler handler,android.media.AudioManager audio){
  ScrollView scroll=new ScrollView(act);LinearLayout box=new LinearLayout(act);box.setOrientation(LinearLayout.VERTICAL);box.setPadding(act.dp(16),act.dp(8),act.dp(16),act.dp(8));scroll.addView(box);
  TextView detail=act.text("",12,0xffd4d4dc);detail.setGravity(Gravity.LEFT);detail.setLineSpacing(0,1.25f);UiStyle.applyTabular(detail);box.addView(detail);
  Runnable fill=()->detail.setText(UsbExclusive.describe(act,audio,service==null?null:service.activeUacSession(),service==null?null:service.sourceSpec(),service==null?"":service.usbStatus(),service==null?"":service.engineNote(),service==null?"":service.sleepTimerSummary(),service==null?"":service.uacKeepAliveNote(),service==null?"":service.lastPauseReason(),service==null?"":service.audioTelemetry()));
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
  int prof=HiFiDsp.activeProfile(act);
  HiFiDsp.applyMasterMode(act,3);
  boolean outChanged=UsbExclusive.oversampleMode(act)!=UsbExclusive.OVERSAMPLE_OFF;
  UsbExclusive.setOversampleMode(act,UsbExclusive.OVERSAMPLE_OFF);
  UsbExclusive.setFilterMode(act,UsbExclusive.FILTER_MIN_PHASE);
  UsbExclusive.setLoudnessMatch(act,false);
  if(service!=null){if(outChanged)service.outputModeChanged();else service.refreshDsp();}
  if(onUpdated!=null)onUpdated.run();
  act.toast("已按「"+HiFiDsp.PROFILE_SHORT[prof]+"」一键配好晶透旗舰揭纱与全动态输出");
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
  act.toast("已一键配好 AAudio / Raw DSD 直通与防打扰设置");
 }

 private static void showAdvancedTuning(MainActivity act,PlayerService service,Runnable onUpdated){
  ScrollView scroll=new ScrollView(act);LinearLayout box=new LinearLayout(act);box.setOrientation(LinearLayout.VERTICAL);box.setPadding(act.dp(16),act.dp(8),act.dp(16),act.dp(8));scroll.addView(box);
  final Runnable[] sync=new Runnable[1];
  Runnable notify=()->{if(service!=null)service.refreshDsp();sync[0].run();if(onUpdated!=null)onUpdated.run();};

  int accent=act.uiAccentColor();
  int luma=(Color.red(accent)*299+Color.green(accent)*587+Color.blue(accent)*114)/1000;
  if(luma<145)accent=0xfff0f0f4;
  Button autoTuneBtn=act.button("一键自动配好（推荐）",()->applyRecommendedTuning(act,service,()->{sync[0].run();if(onUpdated!=null)onUpdated.run();}));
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
   int cur=HiFiDsp.activeMasterMode(act)-1;
   act.showStyled(new AlertDialog.Builder(act).setTitle("选择一键听感（自动配好全部参数）")
    .setSingleChoiceItems(styles,cur,(d,w)->{
     HiFiDsp.applyMasterMode(act,w+1);
     d.dismiss();notify.run();
     act.toast("已切为「"+styles[w]+"」并配好全部参数");
    }).setNegativeButton("取消",null).create());
  });
  Button resetPureBtn=act.button("恢复纯原声",()->{
   boolean wasOut=UsbExclusive.oversampleMode(act)!=UsbExclusive.OVERSAMPLE_OFF || UsbExclusive.hqMode(act)!=HqUpsamplerEngine.MODE_OFF;
   HiFiDsp.resetBitPerfect(act);
   UsbExclusive.setOversampleMode(act,UsbExclusive.OVERSAMPLE_OFF);
   UsbExclusive.setHqMode(act,HqUpsamplerEngine.MODE_OFF);
   UsbExclusive.setStemPreset(act,StemMixerEngine.PRESET_OFF);
   UsbExclusive.setPhaseLinearMode(act,false);
   UsbExclusive.setHeadTrackingMode(act,HeadTracker.MODE_OFF);
   if(service!=null){service.syncHeadTracker();if(wasOut)service.outputModeChanged();else service.refreshDsp();}
   sync[0].run();if(onUpdated!=null)onUpdated.run();
   act.toast("已清空全部调音并关闭升频，恢复纯原声");
  });
  act.addButton(quickRow,pickStyleBtn);act.addButton(quickRow,resetPureBtn);
  box.addView(act.hairlineDivider());

  Button mbBtn=act.button("",()->act.showStyled(new AlertDialog.Builder(act).setTitle("3 段 LR4 母带重制").setSingleChoiceItems(HiFiDsp.MULTIBAND_NAMES,HiFiDsp.load(act).multiband,(d,w)->{HiFiDsp.save(act,HiFiDsp.load(act).withMultiband(w));d.dismiss();notify.run();}).setNegativeButton("取消",null).create()));
  Button holoBtn=act.button("",()->act.showStyled(new AlertDialog.Builder(act).setTitle("全息脱塞声场").setSingleChoiceItems(HiFiDsp.HOLO_NAMES,HiFiDsp.load(act).holographic,(d,w)->{HiFiDsp.save(act,HiFiDsp.load(act).withHolographic(w));d.dismiss();notify.run();}).setNegativeButton("取消",null).create()));
  Button dseeBtn=act.button("",()->act.showStyled(new AlertDialog.Builder(act).setTitle("DSEE 极清双倍频泛音重建").setSingleChoiceItems(HiFiDsp.DSEE_NAMES,HiFiDsp.load(act).dseeMode,(d,w)->{HiFiDsp.save(act,HiFiDsp.load(act).withDseeMode(w));d.dismiss();notify.run();}).setNegativeButton("取消",null).create()));
  Button convBtn=act.button("",()->act.showStyled(new AlertDialog.Builder(act).setTitle("实时 2x2 分区 FFT 卷积脉冲").setSingleChoiceItems(Convolver.PRESET_NAMES,HiFiDsp.load(act).convolver,(d,w)->{
   if(w==Convolver.PRESET_CUSTOM_IRS && !Convolver.hasCustomIr(act)){
    d.dismiss();act.pickCustomIrFile(notify);
    act.toast("请选择手机中的 .irs 或 .wav 脉冲文件");return;
   }
   HiFiDsp.save(act,HiFiDsp.load(act).withConvolver(w));d.dismiss();notify.run();
  }).setNegativeButton("取消",null).create()));
  Button irsBtn=act.button("",()->act.pickCustomIrFile(notify));
  Button clarityBtn=act.button("",()->act.showStyled(new AlertDialog.Builder(act).setTitle("瞬态解析「揭纱开窗」").setSingleChoiceItems(HiFiDsp.CLARITY_NAMES,HiFiDsp.load(act).clarity,(d,w)->{HiFiDsp.save(act,HiFiDsp.load(act).withClarity(w));d.dismiss();notify.run();}).setNegativeButton("取消",null).create()));
  Button subBassBtn=act.button("",()->act.showStyled(new AlertDialog.Builder(act).setTitle("心理声学「虚拟低音炮」").setSingleChoiceItems(HiFiDsp.SUBBASS_NAMES,HiFiDsp.load(act).subBass,(d,w)->{HiFiDsp.save(act,HiFiDsp.load(act).withSubBass(w));d.dismiss();notify.run();}).setNegativeButton("取消",null).create()));
  Button eqBtn=act.button("",()->act.showStyled(new AlertDialog.Builder(act).setTitle("耳机与曲风均衡预设").setSingleChoiceItems(HiFiDsp.EQ_NAMES,HiFiDsp.load(act).eqPreset,(d,w)->{HiFiDsp.save(act,HiFiDsp.load(act).withEqPreset(w));d.dismiss();notify.run();}).setNegativeButton("取消",null).create()));
  Button peqBtn=act.button("",()->showParametricEq(act,notify));
  Button cfBtn=act.button("",()->act.showStyled(new AlertDialog.Builder(act).setTitle("BS2B 耳机自然交叉馈电").setSingleChoiceItems(HiFiDsp.CROSSFEED_NAMES,HiFiDsp.load(act).crossfeed,(d,w)->{HiFiDsp.save(act,HiFiDsp.load(act).withCrossfeed(w));d.dismiss();notify.run();}).setNegativeButton("取消",null).create()));
  Button stageBtn=act.button("",()->act.showStyled(new AlertDialog.Builder(act).setTitle("M/S 空间声场").setSingleChoiceItems(HiFiDsp.STAGE3D_NAMES,HiFiDsp.load(act).stage3d,(d,w)->{HiFiDsp.save(act,HiFiDsp.load(act).withStage3d(w));d.dismiss();notify.run();}).setNegativeButton("取消",null).create()));
  Button warmBtn=act.button("",()->act.showStyled(new AlertDialog.Builder(act).setTitle("甲类电子管胆味").setSingleChoiceItems(HiFiDsp.WARMTH_NAMES,HiFiDsp.load(act).warmth,(d,w)->{HiFiDsp.save(act,HiFiDsp.load(act).withWarmth(w));d.dismiss();notify.run();}).setNegativeButton("取消",null).create()));

  for(Button b:new Button[]{mbBtn,holoBtn,dseeBtn,convBtn}){box.addView(b,new LinearLayout.LayoutParams(-1,act.dp(42)){{setMargins(act.dp(4),act.dp(2),act.dp(4),act.dp(2));}});}
  TextView convMixLabel=act.text("",13,Color.WHITE);convMixLabel.setGravity(Gravity.LEFT|Gravity.CENTER_VERTICAL);convMixLabel.setPadding(act.dp(6),act.dp(2),act.dp(6),0);UiStyle.applyTabular(convMixLabel);box.addView(convMixLabel);
  SeekBar convMixBar=new SeekBar(act);convMixBar.setMin(20);convMixBar.setMax(100);convMixBar.setProgress(HiFiDsp.load(act).convMix);
  convMixBar.setProgressTintList(ColorStateList.valueOf(Color.WHITE));convMixBar.setThumbTintList(ColorStateList.valueOf(Color.WHITE));
  box.addView(convMixBar,new LinearLayout.LayoutParams(-1,act.dp(36)));
  for(Button b:new Button[]{irsBtn,clarityBtn,subBassBtn,eqBtn,peqBtn,cfBtn,stageBtn,warmBtn}){box.addView(b,new LinearLayout.LayoutParams(-1,act.dp(42)){{setMargins(act.dp(4),act.dp(2),act.dp(4),act.dp(2));}});}

  TextView bassLabel=act.text("",13,Color.WHITE);bassLabel.setGravity(Gravity.LEFT|Gravity.CENTER_VERTICAL);bassLabel.setPadding(act.dp(6),act.dp(4),act.dp(6),0);UiStyle.applyTabular(bassLabel);box.addView(bassLabel);
  SeekBar bassBar=new SeekBar(act);bassBar.setMin(0);bassBar.setMax(12);bassBar.setProgress(HiFiDsp.load(act).bassDb+6);bassBar.setProgressTintList(ColorStateList.valueOf(Color.WHITE));bassBar.setThumbTintList(ColorStateList.valueOf(Color.WHITE));box.addView(bassBar,new LinearLayout.LayoutParams(-1,act.dp(36)));
  TextView vocalLabel=act.text("",13,Color.WHITE);vocalLabel.setGravity(Gravity.LEFT|Gravity.CENTER_VERTICAL);vocalLabel.setPadding(act.dp(6),act.dp(2),act.dp(6),0);UiStyle.applyTabular(vocalLabel);box.addView(vocalLabel);
  SeekBar vocalBar=new SeekBar(act);vocalBar.setMin(0);vocalBar.setMax(12);vocalBar.setProgress(HiFiDsp.load(act).vocalDb+6);vocalBar.setProgressTintList(ColorStateList.valueOf(Color.WHITE));vocalBar.setThumbTintList(ColorStateList.valueOf(Color.WHITE));box.addView(vocalBar,new LinearLayout.LayoutParams(-1,act.dp(36)));
  TextView deessLabel=act.text("",13,Color.WHITE);deessLabel.setGravity(Gravity.LEFT|Gravity.CENTER_VERTICAL);deessLabel.setPadding(act.dp(6),act.dp(2),act.dp(6),0);UiStyle.applyTabular(deessLabel);box.addView(deessLabel);
  SeekBar deessBar=new SeekBar(act);deessBar.setMin(0);deessBar.setMax(8);deessBar.setProgress(HiFiDsp.load(act).deessDb+6);deessBar.setProgressTintList(ColorStateList.valueOf(Color.WHITE));deessBar.setThumbTintList(ColorStateList.valueOf(Color.WHITE));box.addView(deessBar,new LinearLayout.LayoutParams(-1,act.dp(36)));
  TextView airLabel=act.text("",13,Color.WHITE);airLabel.setGravity(Gravity.LEFT|Gravity.CENTER_VERTICAL);airLabel.setPadding(act.dp(6),act.dp(2),act.dp(6),0);UiStyle.applyTabular(airLabel);box.addView(airLabel);
  SeekBar airBar=new SeekBar(act);airBar.setMin(0);airBar.setMax(12);airBar.setProgress(HiFiDsp.load(act).airDb+6);airBar.setProgressTintList(ColorStateList.valueOf(Color.WHITE));airBar.setThumbTintList(ColorStateList.valueOf(Color.WHITE));box.addView(airBar,new LinearLayout.LayoutParams(-1,act.dp(36)));
  TextView balLabel=act.text("",13,Color.WHITE);balLabel.setGravity(Gravity.LEFT|Gravity.CENTER_VERTICAL);balLabel.setPadding(act.dp(6),act.dp(2),act.dp(6),0);UiStyle.applyTabular(balLabel);box.addView(balLabel);
  SeekBar balBar=new SeekBar(act);balBar.setMin(0);balBar.setMax(30);balBar.setProgress(HiFiDsp.load(act).balanceSteps+15);balBar.setProgressTintList(ColorStateList.valueOf(Color.WHITE));balBar.setThumbTintList(ColorStateList.valueOf(Color.WHITE));box.addView(balBar,new LinearLayout.LayoutParams(-1,act.dp(36)));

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
    HiFiDsp.Config cur=HiFiDsp.load(act);
    if(idx==0)HiFiDsp.save(act,cur.withLoudnessMakeup(!cur.loudnessMakeup));
    else if(idx==1)HiFiDsp.save(act,cur.withIspProtect(!cur.ispProtect));
    else HiFiDsp.save(act,cur.withLoudnessNorm(!cur.loudnessNorm));
    notify.run();
   });
   tRows[i]=r;box.addView(r);
  }
  convMixBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
   public void onStartTrackingTouch(SeekBar s){}public void onStopTrackingTouch(SeekBar s){notify.run();}
   public void onProgressChanged(SeekBar s,int p,boolean user){if(!user)return;HiFiDsp.save(act,HiFiDsp.load(act).withConvMix(p));convMixLabel.setText("卷积脉冲混合度（干湿比）  "+p+"%");if(service!=null)service.refreshDsp();}
  });
  SeekBar.OnSeekBarChangeListener toneListener=new SeekBar.OnSeekBarChangeListener(){
   public void onStartTrackingTouch(SeekBar s){}public void onStopTrackingTouch(SeekBar s){notify.run();}
   public void onProgressChanged(SeekBar s,int p,boolean user){
    if(!user)return;
    int bDb=bassBar.getProgress()-6,vDb=vocalBar.getProgress()-6,dDb=deessBar.getProgress()-6,aDb=airBar.getProgress()-6,bal=balBar.getProgress()-15;
    HiFiDsp.save(act,HiFiDsp.load(act).withTones(bDb,vDb,dDb,aDb,bal));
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
   HiFiDsp.Config dc=HiFiDsp.load(act);String irName=Convolver.customIrName(act);
   String profName=HiFiDsp.PROFILE_SHORT[HiFiDsp.activeProfile(act)];
   autoHint.setText("看不懂下面这些直接点上面就行：自动按「"+profName+"」配好母带、声场、DSEE 泛音、揭纱、防破音与 2x 最小相位升频（保留左右平衡、深夜补偿与已导入 PEQ）。");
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
    act.toast("已关闭实时分轨调音台");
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
