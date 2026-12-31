package cn.pulse.player;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.Locale;

/**
 * Minimalist dark editorial Listening Time Statistics sheet (Today / Week / Month / Year / Total,
 * Study time, WHO weekly ear-care reference, custom Canvas 7-day bar chart, clickable Top 5 tracks).
 */
final class ListeningStatsUi {
 private static final int ACCENT=0xff8ab4d8;

 private ListeningStatsUi(){}

 static void show(final MainActivity act,final PlayerService service){
  if(act==null || act.isFinishing() || act.isDestroyed())return;
  if(service==null){act.toast("播放器正在连接");return;}

  final ListeningStats.Summary sum=service.listeningStatsSummary();
  final EarDoseMeter.Summary dose=service.earDoseSummary();
  final ArrayList<ListeningHistory.Entry> top=service.listeningTopTracks(5);

  final int maxH=Math.max(UiStyle.dp(act,360),act.getResources().getDisplayMetrics().heightPixels*76/100);
  ScrollView scroll=UiStyle.makeMaxHeightScrollView(act,maxH);
  LinearLayout box=new LinearLayout(act);
  box.setOrientation(LinearLayout.VERTICAL);
  box.setPadding(UiStyle.dp(act,16),UiStyle.dp(act,8),UiStyle.dp(act,16),UiStyle.dp(act,12));
  scroll.addView(box);

  // Hero 2-column summary (Today & Total)
  LinearLayout hero=new LinearLayout(act);
  hero.setOrientation(LinearLayout.HORIZONTAL);
  hero.setBackground(UiStyle.roundedStrokeBg(act,UiStyle.SURFACE_SUBTLE,UiStyle.BORDER,0.8f,10));
  hero.setPadding(UiStyle.dp(act,14),UiStyle.dp(act,12),UiStyle.dp(act,14),UiStyle.dp(act,12));
  hero.addView(metricCol(act,"今日听歌",ListeningStats.formatDuration(sum.todayMs),ACCENT),new LinearLayout.LayoutParams(0,-2,1f));
  View vDiv=new View(act);
  vDiv.setBackgroundColor(UiStyle.DIVIDER);
  LinearLayout.LayoutParams vdLp=new LinearLayout.LayoutParams(Math.max(1,UiStyle.dp(act,0.7f)),-1);
  vdLp.leftMargin=UiStyle.dp(act,10);vdLp.rightMargin=UiStyle.dp(act,12);
  hero.addView(vDiv,vdLp);
  LinearLayout totalCol=metricCol(act,"累计总时长",ListeningStats.formatDuration(sum.totalMs),Color.WHITE);
  String totalSub=sum.deviceCount>1
   ?(sum.legacyMs>0L?("已汇总 "+sum.deviceCount+" 台设备 · 含历史时长"):("已汇总 "+sum.deviceCount+" 台设备"))
   :(sum.legacyMs>0L?"含升级前历史时长":"");
  if(!totalSub.isEmpty()){
   TextView leg=new TextView(act);
   leg.setText(totalSub);
   leg.setTextSize(10f);
   leg.setTextColor(UiStyle.TEXT_MUTED);
   LinearLayout.LayoutParams lLp=new LinearLayout.LayoutParams(-1,-2);
   lLp.topMargin=UiStyle.dp(act,2);
   totalCol.addView(leg,lLp);
  }
  hero.addView(totalCol,new LinearLayout.LayoutParams(0,-2,1f));
  LinearLayout.LayoutParams heroLp=new LinearLayout.LayoutParams(-1,-2);
  heroLp.bottomMargin=UiStyle.dp(act,10);
  box.addView(hero,heroLp);

  // Period rows (flat, hairline-separated, tabular numbers)
  addStatRow(act,box,"本周听歌（周一至今）",ListeningStats.formatDuration(sum.weekMs));
  box.addView(UiStyle.makeDivider(act,0));
  addStatRow(act,box,"本月听歌",ListeningStats.formatDuration(sum.monthMs));
  box.addView(UiStyle.makeDivider(act,0));
  addStatRow(act,box,"本年度听歌",ListeningStats.formatDuration(sum.yearMs));
  box.addView(UiStyle.makeDivider(act,0));
  String studyVal=ListeningStats.formatDuration(sum.studyTotalMs)
   +(sum.studyTodayMs>=60_000L?("（今日 "+ListeningStats.formatCompact(sum.studyTodayMs)+"）"):"");
  addStatRow(act,box,"学习专注模式累计",studyVal);
  box.addView(UiStyle.makeDivider(act,0));
  String activeVal=sum.activeDays+" 天"
   +(sum.activeDays>0?(" · 日均 "+ListeningStats.formatDuration(sum.recordedDaysMs/sum.activeDays)):"");
  addStatRow(act,box,"活跃听歌天数",activeVal);

  // WHO-ITU H.870 real-time A-weighted sound dose + weekly listening reference
  TextView whoNote=new TextView(act);
  whoNote.setText(EarDoseMeter.formatDoseSummary(dose)+"\n"+ListeningStats.weeklyEarCareNote(sum.weekMs));
  whoNote.setTextSize(11f);
  whoNote.setLineSpacing(0,1.3f);
  UiStyle.applyTabular(whoNote);
  boolean highDose=(dose!=null && dose.weeklyPct>=80.0) || sum.weekMs>=35L*3_600_000L;
  whoNote.setTextColor(highDose?0xffe0b25c:UiStyle.TEXT_SUB);
  whoNote.setPadding(UiStyle.dp(act,2),UiStyle.dp(act,10),UiStyle.dp(act,2),UiStyle.dp(act,4));
  box.addView(whoNote);

  box.addView(spacedDivider(act));

  // Custom Canvas 7-day bar chart
  TextView chartTitle=new TextView(act);
  chartTitle.setText("近 7 日听歌分布");
  chartTitle.setTextSize(11.5f);
  chartTitle.setTextColor(UiStyle.TEXT_SUB);
  chartTitle.setPadding(UiStyle.dp(act,2),0,0,UiStyle.dp(act,6));
  box.addView(chartTitle);

  SevenDayBarChart chart=new SevenDayBarChart(act,sum.last7Days);
  box.addView(chart,new LinearLayout.LayoutParams(-1,UiStyle.dp(act,126)));

  box.addView(spacedDivider(act));

  // Clickable Top 5 tracks
  TextView topTitle=new TextView(act);
  topTitle.setText("常听曲目 Top 5（点击直接播放）");
  topTitle.setTextSize(11.5f);
  topTitle.setTextColor(UiStyle.TEXT_SUB);
  topTitle.setPadding(UiStyle.dp(act,2),0,0,UiStyle.dp(act,6));
  box.addView(topTitle);

  final AlertDialog[] holder=new AlertDialog[1];
  if(top.isEmpty()){
   TextView empty=new TextView(act);
   empty.setText(sum.totalMs>0L
    ?"暂无单曲排行（清除推荐记录后将重新累计常听曲目，总听歌时长已完整保留）。"
    :"播放歌曲后将自动按自然日累计时长，纯声景不计入听歌统计。");
   empty.setTextSize(11.5f);
   empty.setTextColor(UiStyle.TEXT_MUTED);
   empty.setPadding(UiStyle.dp(act,2),UiStyle.dp(act,4),UiStyle.dp(act,2),UiStyle.dp(act,4));
   box.addView(empty);
  }else{
   for(int i=0;i<top.size();i++){
    final ListeningHistory.Entry e=top.get(i);
    if(i>0)box.addView(UiStyle.makeDivider(act,0));
    LinearLayout row=new LinearLayout(act);
    row.setOrientation(LinearLayout.HORIZONTAL);
    row.setGravity(Gravity.CENTER_VERTICAL);
    row.setPadding(UiStyle.dp(act,4),UiStyle.dp(act,9),UiStyle.dp(act,4),UiStyle.dp(act,9));
    UiStyle.applyRipple(act,row,false);

    TextView rank=new TextView(act);
    rank.setText(String.format(Locale.US,"%02d",i+1));
    rank.setTextSize(12f);
    rank.setTextColor(i==0?ACCENT:UiStyle.TEXT_MUTED);
    UiStyle.applyTabular(rank);
    LinearLayout.LayoutParams rkLp=new LinearLayout.LayoutParams(UiStyle.dp(act,26),-2);
    row.addView(rank,rkLp);

    LinearLayout meta=new LinearLayout(act);
    meta.setOrientation(LinearLayout.VERTICAL);
    TextView tTv=new TextView(act);
    tTv.setText(e.track.title);
    tTv.setTextSize(13f);
    tTv.setTextColor(Color.WHITE);
    tTv.setSingleLine(true);
    tTv.setEllipsize(TextUtils.TruncateAt.END);
    meta.addView(tTv);
    if(e.track.artist!=null && !e.track.artist.trim().isEmpty()){
     TextView aTv=new TextView(act);
     aTv.setText(e.track.artist);
     aTv.setTextSize(11f);
     aTv.setTextColor(UiStyle.TEXT_SUB);
     aTv.setSingleLine(true);
     aTv.setEllipsize(TextUtils.TruncateAt.END);
     meta.addView(aTv);
    }
    row.addView(meta,new LinearLayout.LayoutParams(0,-2,1f));

    TextView dur=new TextView(act);
    dur.setText(ListeningStats.formatDuration(e.millis));
    dur.setTextSize(11.5f);
    dur.setTextColor(UiStyle.TEXT_SUB);
    UiStyle.applyTabular(dur);
    LinearLayout.LayoutParams dLp=new LinearLayout.LayoutParams(-2,-2);
    dLp.leftMargin=UiStyle.dp(act,8);
    row.addView(dur,dLp);

    row.setOnClickListener(v->{
     service.playTrack(e.track);
     if(holder[0]!=null)holder[0].dismiss();
     act.refresh();
    });
    box.addView(row,new LinearLayout.LayoutParams(-1,-2));
   }
  }

  TextView foot=new TextView(act);
  foot.setText("独立分设备时长账本，手机与平板登录同一云账号自动精准相加不重复；清除推荐记录不会丢失统计。");
  foot.setTextSize(10.5f);
  foot.setTextColor(UiStyle.TEXT_MUTED);
  foot.setLineSpacing(0,1.25f);
  foot.setPadding(UiStyle.dp(act,2),UiStyle.dp(act,12),UiStyle.dp(act,2),0);
  box.addView(foot);

  AlertDialog dlg=new AlertDialog.Builder(act)
   .setTitle("听歌时长统计")
   .setView(scroll)
   .setNegativeButton("关闭",null)
   .create();
  holder[0]=dlg;
  act.showStyled(dlg);
 }

 private static LinearLayout metricCol(MainActivity act,String label,String value,int valColor){
  LinearLayout col=new LinearLayout(act);
  col.setOrientation(LinearLayout.VERTICAL);
  TextView l=new TextView(act);
  l.setText(label);l.setTextSize(11f);l.setTextColor(UiStyle.TEXT_SUB);
  TextView v=new TextView(act);
  v.setText(value);v.setTextSize(18.5f);v.setTextColor(valColor);
  v.setTypeface(Typeface.DEFAULT_BOLD);
  UiStyle.applyTabular(v);
  LinearLayout.LayoutParams vLp=new LinearLayout.LayoutParams(-1,-2);
  vLp.topMargin=UiStyle.dp(act,4);
  col.addView(l);col.addView(v,vLp);
  return col;
 }

 private static void addStatRow(MainActivity act,LinearLayout parent,String label,String value){
  LinearLayout row=new LinearLayout(act);
  row.setOrientation(LinearLayout.HORIZONTAL);
  row.setGravity(Gravity.CENTER_VERTICAL);
  row.setPadding(UiStyle.dp(act,2),UiStyle.dp(act,9),UiStyle.dp(act,2),UiStyle.dp(act,9));
  TextView l=new TextView(act);
  l.setText(label);l.setTextSize(12.5f);l.setTextColor(0xffd2d2dc);
  row.addView(l,new LinearLayout.LayoutParams(0,-2,1f));
  TextView v=new TextView(act);
  v.setText(value);v.setTextSize(13f);v.setTextColor(Color.WHITE);
  UiStyle.applyTabular(v);
  row.addView(v,new LinearLayout.LayoutParams(-2,-2));
  parent.addView(row,new LinearLayout.LayoutParams(-1,-2));
 }

 private static View spacedDivider(MainActivity act){
  View v=UiStyle.makeDivider(act,0);
  LinearLayout.LayoutParams lp=(LinearLayout.LayoutParams)v.getLayoutParams();
  lp.topMargin=UiStyle.dp(act,10);lp.bottomMargin=UiStyle.dp(act,10);
  v.setLayoutParams(lp);
  return v;
 }

 /** Zero-dependency crisp Canvas bar chart for the last 7 calendar days. */
 private static final class SevenDayBarChart extends View {
  private final ArrayList<ListeningStats.DayBar> bars;
  private final Paint barPaint=new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Paint linePaint=new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Paint lblPaint=new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Paint valPaint=new Paint(Paint.ANTI_ALIAS_FLAG);
  private final RectF rect=new RectF();
  private final float dp;

  SevenDayBarChart(Context c,ArrayList<ListeningStats.DayBar> bars){
   super(c);
   this.bars=bars==null?new ArrayList<>():bars;
   this.dp=c.getResources().getDisplayMetrics().density;
   linePaint.setColor(0x22ffffff);
   linePaint.setStrokeWidth(Math.max(1f,dp*0.7f));
   lblPaint.setTextAlign(Paint.Align.CENTER);
   lblPaint.setTextSize(11f*dp);
   valPaint.setTextAlign(Paint.Align.CENTER);
   valPaint.setTextSize(9.5f*dp);
   valPaint.setFontFeatureSettings("tnum");
  }

  protected void onDraw(Canvas canvas){
   super.onDraw(canvas);
   int n=bars.size();
   if(n<=0)return;
   float w=getWidth(),h=getHeight();
   float topPad=18f*dp,bottomPad=22f*dp;
   float baseY=h-bottomPad;
   float maxBarH=Math.max(12f*dp,baseY-topPad);

   canvas.drawLine(0,baseY,w,baseY,linePaint);

   long maxMs=0L;
   for(ListeningStats.DayBar b:bars)if(b.millis>maxMs)maxMs=b.millis;
   if(maxMs<=0L)maxMs=60_000L;

   float slotW=w/n;
   float barW=Math.min(24f*dp,slotW*0.46f);
   float radius=4f*dp;

   for(int i=0;i<n;i++){
    ListeningStats.DayBar b=bars.get(i);
    boolean isToday=(i==n-1);
    float cx=slotW*(i+0.5f);
    float ratio=(float)Math.min(1.0,b.millis/(double)maxMs);
    float bh=b.millis>=60_000L?Math.max(4f*dp,maxBarH*ratio):(2f*dp);

    barPaint.setColor(b.millis>=60_000L?(isToday?ACCENT:0x77cfd4e0):0x26ffffff);
    rect.set(cx-barW*0.5f,baseY-bh,cx+barW*0.5f,baseY);
    canvas.drawRoundRect(rect,radius,radius,barPaint);

    String compact=ListeningStats.formatCompact(b.millis);
    if(!compact.isEmpty()){
     valPaint.setColor(isToday?ACCENT:0xffa0a0aa);
     canvas.drawText(compact,cx,baseY-bh-5f*dp,valPaint);
    }

    lblPaint.setColor(isToday?Color.WHITE:0xff8e8e98);
    canvas.drawText(b.label,cx,h-5f*dp,lblPaint);
   }
  }
 }
}
