package cn.pulse.player;
import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.*;
import android.view.*;
import android.widget.*;
import org.json.*;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
public class MainActivity extends Activity {
 private PlayerService service;private boolean bound=false,resumed=false,dragging=false;
 private LinearLayout playbackPanel,visualPanel,coverPanel;
 private final SeekBar[] visualSliders=new SeekBar[3],coverSliders=new SeekBar[3];private final TextView[] visualLabels=new TextView[3],coverLabels=new TextView[3];
 private Button visualPlay,coverPlay,coverModeBtn,coverNotifBtn,coverColorBtn;private VisualSettings visualSettings;private CoverArt.Settings coverSettings;private boolean visualDirty,coverDirty;
 private final Runnable saveVisual=()->{if(visualDirty && visualSettings!=null){visualSettings.save(this);visualDirty=false;}};
 private final Runnable saveCover=()->{if(coverDirty && coverSettings!=null){coverSettings.save(this);coverDirty=false;if(service!=null)service.refreshCoverSettings();}};
 private ImageView coverBackdrop;private View coverScrim;private android.graphics.Bitmap lastBackdropSource,renderedBackdrop;private int lastBackdropBlur=-1,backdropGen=0;
 private Runnable pendingBlurTask;
 private LinearLayout root;private FrameLayout screen;private PlayerService.Track pendingDownload;
 private AlertDialog themeInputDialog,importDialog;private ProgressDialog recommendationProgress;private java.util.concurrent.atomic.AtomicBoolean recommendationCanceled;
 private SongImportTask songImport;private ArrayList<String> pendingImport;private Runnable pendingIrRefresh;
 private final ExecutorService imports=Executors.newSingleThreadExecutor();
 private LinearLayout batteryRow,sleepRow;
 private PulseView pulse;private TextView title,artist,state,time,lyricView,nextLyricView,batteryBanner,sleepBanner;private Button order,toneBtn;private ImageButton play,like;private SlimProgressBar seek;private int lastUiAccent=0;
 private ProgressDialog activeProgress;
 private String lastSearchQuery="",lastSearchYtToken="";
 private int lastSearchMode=0,lastSearchYt=0,lastSearchBili=0,lastSearchNextBiliPage=3;
 private ArrayList<PlayerService.Track> lastSearchItems;
 private ArrayList<MusicRecommendations.Suggestion> lastRecSongs;
 private int lastRecBatch=1;private boolean lastRecOnline=true;
 private final Handler handler=new Handler(Looper.getMainLooper());
 private final ExecutorService network=Executors.newSingleThreadExecutor();
 private final ExecutorService themes=Executors.newSingleThreadExecutor();
 private final ExecutorService blurPool=Executors.newSingleThreadExecutor();
 private final ServiceConnection connection=new ServiceConnection(){
  public void onServiceConnected(ComponentName n,IBinder b){if(service!=null)service.removeListener(playerChanged);service=((PlayerService.LocalBinder)b).get();if(resumed){service.addListener(playerChanged);service.autoSyncCloudIfDue();}refresh();if(pendingImport!=null){ArrayList<String> sources=pendingImport;pendingImport=null;startSongImport(sources);}}
  public void onServiceDisconnected(ComponentName n){if(service!=null)service.removeListener(playerChanged);pulse.release();service=null;handler.removeCallbacks(tick);}
 };
 private final Runnable playerChanged=()->{if(resumed)refresh();};
 private final Runnable tick=new Runnable(){public void run(){if(resumed && service!=null && service.playing()){refreshProgress();handler.postDelayed(this,service.lyrics().isEmpty()?250:180);}}};
 private int dp(float x){return (int)(x*getResources().getDisplayMetrics().density+.5f);}
 private TextView text(String s,int size,int color){TextView t=new TextView(this);t.setText(s);t.setTextSize(size);t.setTextColor(color);t.setGravity(Gravity.CENTER);return t;}
 private Button button(String s,Runnable r){Button b=new Button(this);b.setText(s);b.setTextColor(Color.WHITE);b.setTextSize(13);b.setAllCaps(false);b.setStateListAnimator(null);b.setMinWidth(0);b.setMinimumWidth(0);b.setPadding(dp(10),0,dp(10),0);b.setBackground(UiStyle.roundedStrokeBg(this,UiStyle.SURFACE_SUBTLE,UiStyle.BORDER,0.8f,14));UiStyle.applyRipple(this,b,false);b.setOnClickListener(v->r.run());return b;}
 private void setButtonIcon(Button b,int resId,int sizeDp,int tint){
  android.graphics.drawable.Drawable d=getDrawable(resId);
  if(d!=null){d=d.mutate();int sz=dp(sizeDp);d.setBounds(0,0,sz,sz);d.setTint(tint);b.setCompoundDrawables(d,null,null,null);b.setCompoundDrawablePadding(dp(5));}
 }
 private Button iconPillButton(String s,int iconRes,int iconDp,int iconTint,Runnable r){
  Button b=button(s,r);b.setGravity(Gravity.CENTER);b.setPadding(dp(12),0,dp(12),0);setButtonIcon(b,iconRes,iconDp,iconTint);return b;
 }
 private Button ghostIconButton(String s,int iconRes,int iconDp,int iconTint,Runnable r){
  Button b=new Button(this);b.setText(s);b.setTextColor(0xe6ffffff);b.setTextSize(12.5f);b.setAllCaps(false);b.setStateListAnimator(null);
  b.setMinWidth(0);b.setMinimumWidth(0);b.setGravity(Gravity.CENTER);b.setPadding(dp(10),0,dp(10),0);
  b.setBackgroundColor(Color.TRANSPARENT);UiStyle.applyRipple(this,b,false);
  setButtonIcon(b,iconRes,iconDp,iconTint);b.setOnClickListener(v->r.run());return b;
 }
 private ImageButton circleIconButton(int iconRes,int iconDp,int bgColor,int strokeColor,String desc,Runnable r){
  ImageButton b=new ImageButton(this);b.setImageResource(iconRes);b.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
  b.setStateListAnimator(null);
  int pad=dp(Math.max(8,(48-iconDp)/2));b.setPadding(pad,pad,pad,pad);
  b.setColorFilter(Color.WHITE);b.setContentDescription(desc);
  if(bgColor==0 && strokeColor==0){b.setBackgroundColor(Color.TRANSPARENT);UiStyle.applyRipple(this,b,true);}
  else{
   GradientDrawable bg=new GradientDrawable();bg.setShape(GradientDrawable.OVAL);bg.setColor(bgColor);if(strokeColor!=0)bg.setStroke(dp(1),strokeColor);
   b.setBackground(bg);UiStyle.applyRipple(this,b,false);
  }
  b.setOnClickListener(v->r.run());return b;
 }
 private void showStyled(AlertDialog d){UiStyle.styleDialog(this,d,lastUiAccent!=0?lastUiAccent:0xffeeeeee);}
 private EditText styledInput(String hint){EditText et=new EditText(this);et.setSingleLine(true);et.setHint(hint);UiStyle.styleInput(this,et);return et;}
 private LinearLayout.LayoutParams inputMarginLp(){LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.topMargin=dp(6);return lp;}
 private LinearLayout inputBox(View v){LinearLayout b=new LinearLayout(this);b.setOrientation(LinearLayout.VERTICAL);b.setPadding(dp(18),dp(8),dp(18),dp(4));b.addView(v,new LinearLayout.LayoutParams(-1,-2));return b;}
 private void styleListDivider(ListView lv){lv.setDivider(new android.graphics.drawable.ColorDrawable(UiStyle.DIVIDER));lv.setDividerHeight(Math.max(1,dp(0.6f)));}
 private String trackMeta(PlayerService.Track t){String src=t.url.startsWith("yt:")?"油管":(t.url.startsWith("bili:")||t.url.startsWith("bili-link:"))?"B站":t.url.startsWith("auto:")?"自动音源":t.url.startsWith("content:")?"本地":"直链";StringBuilder sb=new StringBuilder(src);if(t.artist!=null && !t.artist.trim().isEmpty() && !t.artist.trim().equals(src))sb.append(" · ").append(t.artist.trim());if(t.expectedMs>0)sb.append(" · ").append(clock(t.expectedMs));return sb.toString();}
 private boolean isCurrentTrack(PlayerService.Track t){
  if(service==null || t==null)return false;
  PlayerService.Track cur=service.current();
  if(cur==null)return false;
  if(cur.url.equals(t.url))return true;
  return t.url.startsWith("bili:") && !t.url.contains("?") && cur.url.startsWith(t.url+"?");
 }
 private ProgressDialog showProgress(String msg,boolean cancelable){
  dismissProgress(activeProgress);
  ProgressDialog pd=new ProgressDialog(this);pd.setMessage(msg);pd.setCancelable(cancelable);pd.show();activeProgress=pd;return pd;
 }
 private void dismissProgress(ProgressDialog pd){
  if(pd!=null && pd.isShowing())try{pd.dismiss();}catch(Exception ignored){}
  if(activeProgress==pd)activeProgress=null;
 }
 private static boolean isLightColor(int c){
  int r=(c>>16)&255,g=(c>>8)&255,b=c&255;
  return (r*299+g*587+b*114)/1000>=168;
 }
 private void applyAccentUi(int accent){
  int opaque=0xff000000|(accent&0xffffff);
  if(lastUiAccent==opaque)return;
  lastUiAccent=opaque;
  if(seek!=null)seek.setAccentColor(opaque);
  if(play!=null){
   GradientDrawable bg=new GradientDrawable();bg.setShape(GradientDrawable.OVAL);bg.setColor(opaque);
   play.setBackground(bg);
   play.setColorFilter(isLightColor(opaque)?0xff0c0c10:Color.WHITE);
  }
 }
 private void addButton(LinearLayout row,Button b){LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(0,dp(46),1);p.setMargins(dp(4),dp(4),dp(4),dp(4));row.addView(b,p);}
 public void onCreate(Bundle saved){
  super.onCreate(saved);getWindow().setStatusBarColor(Color.TRANSPARENT);getWindow().setNavigationBarColor(Color.TRANSPARENT);
  if(Build.VERSION.SDK_INT>=30)getWindow().setDecorFitsSystemWindows(false);
  else getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN|View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION|View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
  screen=new FrameLayout(this);screen.setBackgroundColor(0xff080808);
  coverBackdrop=new ImageView(this);coverBackdrop.setScaleType(ImageView.ScaleType.CENTER_CROP);coverBackdrop.setVisibility(View.GONE);
  screen.addView(coverBackdrop,new FrameLayout.LayoutParams(-1,-1));
  coverScrim=new View(this);coverScrim.setBackgroundColor(0x52000000);coverScrim.setVisibility(View.GONE);
  screen.addView(coverScrim,new FrameLayout.LayoutParams(-1,-1));
  root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);root.setPadding(dp(18),dp(12),dp(18),dp(12));screen.addView(root,new FrameLayout.LayoutParams(-1,-1));setContentView(screen);getSharedPreferences("extensions",0).edit().remove("petEnabled").apply();
  root.setOnApplyWindowInsetsListener((v,insets)->{
   if(Build.VERSION.SDK_INT>=30){android.graphics.Insets bars=insets.getInsets(WindowInsets.Type.systemBars());v.setPadding(dp(18),bars.top+dp(12),dp(18),bars.bottom+dp(12));}
   else{v.setPadding(dp(18),insets.getSystemWindowInsetTop()+dp(12),dp(18),insets.getSystemWindowInsetBottom()+dp(12));}
   return insets;
  });
  FrameLayout heading=new FrameLayout(this);root.addView(heading,new LinearLayout.LayoutParams(-1,dp(42)));
  TextView brand=text("G music",17,Color.WHITE);brand.setTypeface(Typeface.create("sans-serif-light",0));brand.setSingleLine(true);brand.setEllipsize(android.text.TextUtils.TruncateAt.END);
  FrameLayout.LayoutParams brandPosition=new FrameLayout.LayoutParams(-1,-1,Gravity.CENTER);brandPosition.leftMargin=brandPosition.rightMargin=dp(106);heading.addView(brand,brandPosition);
  Button plBtn=ghostIconButton("歌单",R.drawable.ic_playlist,16,0xddffffff,this::playlistsDialog);plBtn.setTextSize(12.5f);
  heading.addView(plBtn,new FrameLayout.LayoutParams(dp(92),dp(36),Gravity.LEFT|Gravity.CENTER_VERTICAL));
  Button favBtn=ghostIconButton("喜欢",R.drawable.heart_filled,15,0xffff748f,()->trackListDialog(true));favBtn.setTextSize(12.5f);
  heading.addView(favBtn,new FrameLayout.LayoutParams(dp(92),dp(36),Gravity.RIGHT|Gravity.CENTER_VERTICAL));
  state=text("等待播放",11,0xff888888);root.addView(state);
  batteryRow=UiStyle.makeBannerRow(this,0xffe0b25c,this::requestBatteryUnrestricted);batteryBanner=UiStyle.bannerText(batteryRow);
  batteryBanner.setText("点此开启「后台不断音保护」，防止切后台/息屏没声音 ›");batteryRow.setVisibility(View.GONE);
  LinearLayout.LayoutParams bannerLp=new LinearLayout.LayoutParams(-1,-2);bannerLp.topMargin=dp(6);root.addView(batteryRow,bannerLp);
  sleepRow=UiStyle.makeBannerRow(this,0xff7ab8e8,this::sleepTimerDialog);sleepBanner=UiStyle.bannerText(sleepRow);sleepRow.setVisibility(View.GONE);
  LinearLayout.LayoutParams slLp=new LinearLayout.LayoutParams(-1,-2);slLp.topMargin=dp(5);root.addView(sleepRow,slLp);
  pulse=new PulseView(this);root.addView(pulse,new LinearLayout.LayoutParams(-1,0,1));
  playbackPanel=new LinearLayout(this);playbackPanel.setOrientation(LinearLayout.VERTICAL);root.addView(playbackPanel,new LinearLayout.LayoutParams(-1,-2));
  LinearLayout titleRow=new LinearLayout(this);titleRow.setGravity(Gravity.CENTER_VERTICAL);playbackPanel.addView(titleRow);
  titleRow.addView(new View(this),new LinearLayout.LayoutParams(dp(48),dp(1)));
  title=text("让声音有形",23,Color.WHITE);title.setMaxLines(2);title.setEllipsize(android.text.TextUtils.TruncateAt.END);title.setTypeface(Typeface.create("sans-serif-medium",0));title.setOnClickListener(v->{if(service!=null && service.current()!=null)lyricsDialog();});titleRow.addView(title,new LinearLayout.LayoutParams(0,-2,1));
  like=circleIconButton(R.drawable.heart_outline,22,0x00000000,0,"喜欢当前歌曲，长按加入歌单",()->{if(service!=null)toggleLike(service.current());});
  like.setPadding(dp(11),dp(11),dp(11),dp(11));like.setTooltipText("点击喜欢，长按加入歌单");
  like.setOnLongClickListener(v->{if(service!=null)addCurrentToPlaylist();return true;});
  titleRow.addView(like,new LinearLayout.LayoutParams(dp(48),dp(44)));
  artist=text("添加你喜欢的音乐",12,0xff999999);artist.setPadding(0,dp(6),0,dp(6));artist.setOnClickListener(v->{if(service!=null && service.current()!=null)lyricsDialog();});playbackPanel.addView(artist);
  lyricView=text("",14,Color.WHITE);lyricView.setMaxLines(2);lyricView.setLineSpacing(0,1.12f);lyricView.setEllipsize(android.text.TextUtils.TruncateAt.END);
  lyricView.setTypeface(Typeface.create("sans-serif-medium",0));
  lyricView.setPadding(dp(8),0,dp(8),dp(2));lyricView.setVisibility(View.GONE);
  lyricView.setContentDescription("当前歌词，点击展开完整歌词并跳转进度");lyricView.setOnClickListener(v->lyricsDialog());
  playbackPanel.addView(lyricView,new LinearLayout.LayoutParams(-1,-2));
  nextLyricView=text("",11,0xff7a7a7a);nextLyricView.setMaxLines(1);nextLyricView.setEllipsize(android.text.TextUtils.TruncateAt.END);
  nextLyricView.setPadding(dp(8),0,dp(8),dp(6));nextLyricView.setVisibility(View.GONE);
  nextLyricView.setOnClickListener(v->lyricsDialog());
  playbackPanel.addView(nextLyricView,new LinearLayout.LayoutParams(-1,-2));
  seek=new SlimProgressBar(this);seek.setShowKnob(true);playbackPanel.addView(seek,new LinearLayout.LayoutParams(-1,dp(30)));
  seek.setOnScrubListener((p,active)->{
   dragging=active;
   if(service!=null){
    time.setText(clock(p)+"  /  "+clock(service.duration()));
    LrcLyrics lrc=service.lyrics();
    if(lrc!=null && !lrc.isEmpty()){int adj=Math.max(0,p+service.lyricShiftMs());String ln=lrc.lineAt(adj),nx=lrc.nextLineAt(adj);setText(lyricView,ln.isEmpty()?"♪  ·  ·  ·":ln);setText(nextLyricView,nx);}
   }
  });
  seek.setOnSeekListener(ms->{if(service!=null)service.seek(ms);dragging=false;refreshProgress();});
  FrameLayout timeline=new FrameLayout(this);playbackPanel.addView(timeline,new LinearLayout.LayoutParams(-1,dp(36)));
  toneBtn=ghostIconButton("直通",R.drawable.ic_tune,14,0xddffffff,this::usbExclusiveDialog);toneBtn.setTextSize(11.5f);toneBtn.setPadding(dp(8),0,dp(8),0);toneBtn.setContentDescription("音质与调音台，点击快速调节");timeline.addView(toneBtn,new FrameLayout.LayoutParams(dp(96),dp(32),Gravity.LEFT|Gravity.CENTER_VERTICAL));
  time=text("0:00  /  0:00",11,0xff999999);UiStyle.applyTabular(time);timeline.addView(time,new FrameLayout.LayoutParams(-2,-1,Gravity.CENTER));
  order=ghostIconButton("循环",R.drawable.repeat_all,14,0xddffffff,()->{if(service!=null){service.cyclePlaybackMode();refresh();}});order.setTextSize(11.5f);order.setPadding(dp(8),0,dp(8),0);timeline.addView(order,new FrameLayout.LayoutParams(dp(96),dp(32),Gravity.RIGHT|Gravity.CENTER_VERTICAL));
  LinearLayout controls=new LinearLayout(this);controls.setOrientation(LinearLayout.HORIZONTAL);controls.setGravity(Gravity.CENTER);controls.setPadding(0,dp(8),0,dp(10));playbackPanel.addView(controls);
  ImageButton prevBtn=circleIconButton(R.drawable.ic_prev,24,0,0,"上一首",()->{if(service!=null)service.next(-1);});
  prevBtn.setPadding(dp(14),dp(14),dp(14),dp(14));
  controls.addView(prevBtn,new LinearLayout.LayoutParams(dp(52),dp(52)));
  play=circleIconButton(R.drawable.ic_play,28,0xffeeeeee,0,"播放",()->{if(service!=null){if(service.tracks.isEmpty())toast("先导入歌曲或添加音频链接");else service.toggle();}});
  play.setPadding(dp(16),dp(16),dp(16),dp(16));
  LinearLayout.LayoutParams playLp=new LinearLayout.LayoutParams(dp(62),dp(62));playLp.leftMargin=playLp.rightMargin=dp(26);
  controls.addView(play,playLp);
  ImageButton nextBtn=circleIconButton(R.drawable.ic_next,24,0,0,"下一首",()->{if(service!=null)service.next(1);});
  nextBtn.setPadding(dp(14),dp(14),dp(14),dp(14));
  controls.addView(nextBtn,new LinearLayout.LayoutParams(dp(52),dp(52)));
  LinearLayout library=new LinearLayout(this);playbackPanel.addView(library);
  Button searchBtn=ghostIconButton("找歌",R.drawable.ic_search,16,0xddffffff,this::searchDialog);searchBtn.setTextSize(12.5f);addButton(library,searchBtn);
  Button queueBtn=ghostIconButton("播放列表",R.drawable.ic_queue,16,0xddffffff,this::queueDialog);queueBtn.setTextSize(12.5f);addButton(library,queueBtn);
  Button moreBtn=ghostIconButton("更多",R.drawable.ic_more,16,0xddffffff,this::moreMenu);moreBtn.setTextSize(12.5f);addButton(library,moreBtn);
  applyAccentUi(pulse.accent);
  pulse.setDoubleTapAction(()->startActivity(new Intent(this,FocusActivity.class)));applyTheme();themes.execute(()->ThemePack.removeLegacyPlugins(this));
  bound=bindService(new Intent(this,PlayerService.class),connection,BIND_AUTO_CREATE);
  if(saved!=null && saved.getBoolean("visualAdjusting"))root.post(this::showVisualSettings);
  else if(saved!=null && saved.getBoolean("coverAdjusting"))root.post(this::showCoverSettings);
  if(Build.VERSION.SDK_INT>=33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED)requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},11);
 }
 public void onRequestPermissionsResult(int request,String[] p,int[] results){super.onRequestPermissionsResult(request,p,results);if(request==12){PlayerService.Track track=pendingDownload;pendingDownload=null;if(results.length>0 && results[0]==PackageManager.PERMISSION_GRANTED && track!=null)TrackDownloads.start(this,track);else toast("未获得保存权限，下载未开始");}refresh();}
 private boolean batteryRestricted(){
  PowerManager pm=(PowerManager)getSystemService(POWER_SERVICE);
  return pm!=null && !pm.isIgnoringBatteryOptimizations(getPackageName());
 }
 private void requestBatteryUnrestricted(){
  if(!batteryRestricted()){toast("系统电池优化已放行；如切后台仍断音请点「系统应用耗电设置」确认允许后台高耗电");refresh();return;}
  try{startActivity(new Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,Uri.parse("package:"+getPackageName())));}
  catch(Exception e){
   try{startActivity(new Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));}
   catch(Exception ex){toast("请在系统设置 → 电池中将 G music 设为允许后台无限制运行");}
  }
 }
 private void openAppBatterySettings(){
  try{
   toast("请进入「耗电管理 / 电池」，确认开启「允许后台高耗电 / 无限制」");
   startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:"+getPackageName())));
  }catch(Exception e){toast("请前往系统设置 → 应用管理 → G music → 耗电管理，开启允许后台高耗电");}
 }
 private void moreMenu(){
  MoreMenuSheet.show(this,pulse!=null?pulse.accent:0xffeeeeee,
   new MoreMenuSheet.Section("声音与播放",
    new MoreMenuSheet.Item("Hi-Fi 独占与音质","UAC 直驱 · 调音台 · 蓝牙增强",this::usbExclusiveDialog),
    new MoreMenuSheet.Item("定时停止播放","渐弱停播 · 自动断电小尾巴",this::sleepTimerDialog),
    new MoreMenuSheet.Item("音频分析与诊断","采样状态与暂停原因记录",this::analysisInfo)
   ),
   new MoreMenuSheet.Section("视觉与歌词",
    new MoreMenuSheet.Item("同步歌词","双源搜词 · 点句跳进度",this::lyricsDialog),
    new MoreMenuSheet.Item("桌面悬浮歌词","切微信同步看词 · 锁定穿透",this::floatingLyricsDialog),
    new MoreMenuSheet.Item("封面与背景调节","唱片模式 · 模糊与动态取色",this::showCoverSettings),
    new MoreMenuSheet.Item("视觉调节","圆圈尺寸 · 跳动幅度 · 频谱",this::showVisualSettings),
    new MoreMenuSheet.Item("静态主题","配色与壁纸代码导入分享",this::extensions)
   ),
   new MoreMenuSheet.Section("曲库与云同步",
    new MoreMenuSheet.Item("账号与云同步","手机/平板同步 · 传歌暗号",()->accountDialog(null)),
    new MoreMenuSheet.Item("导入其他软件歌单","网易云 · QQ · B站 · 文本批量",this::externalPlaylistDialog),
    new MoreMenuSheet.Item("猜你喜欢","双源私人电台与歌库重温",()->recommendations(0)),
    new MoreMenuSheet.Item("导入本地歌曲","批量读取本机无损/音频",this::importSongs),
    new MoreMenuSheet.Item("导入播放链接","YouTube / B站 / HTTPS 直链",this::linkDialog),
    new MoreMenuSheet.Item("数据备份与恢复","JSON 导出与合并恢复",this::backupMenu)
   )
  );
 }
 private void accountDialog(Runnable afterSync){
  ScrollView scroll=new ScrollView(this);LinearLayout box=new LinearLayout(this);box.setOrientation(LinearLayout.VERTICAL);box.setPadding(dp(16),dp(8),dp(16),dp(8));scroll.addView(box);
  TextView info=text(CloudAccount.statusSummary(this)+"\n\n说明：采用端到端 AES-256-GCM 加密。在手机和平板登录同一个账号密码，打开应用或点红心会自动双向同步「我的喜欢」与「我的歌单」（取消喜欢也会同步生效）。",12,0xffcccccc);
  info.setGravity(Gravity.LEFT);info.setLineSpacing(0,1.2f);info.setPadding(dp(4),dp(4),dp(4),dp(10));box.addView(info);
  LinearLayout.LayoutParams btnLp=new LinearLayout.LayoutParams(-1,dp(44));btnLp.setMargins(dp(4),dp(3),dp(4),dp(3));
  final AlertDialog[] holder=new AlertDialog[1];
  boolean logged=CloudAccount.isLoggedIn(this);
  if(logged){
   box.addView(button("立即双向同步（手机 ↔ 平板）",()->{
    if(service==null){toast("播放器正在连接");return;}
    ProgressDialog pd=showProgress("正在加密同步云端歌库…",false);
    service.syncCloudAccount((ok,msg)->{if(!isFinishing() && !isDestroyed()){dismissProgress(pd);info.setText(CloudAccount.statusSummary(this));toast(msg);refresh();if(ok && afterSync!=null)afterSync.run();}});
   }),btnLp);
  }
  box.addView(button(logged?"切换账号 / WebDAV 设置":"登录或创建云同步账号（免注册直登）",()->{if(holder[0]!=null)holder[0].dismiss();loginDialog(afterSync);}),btnLp);
  box.addView(button("生成传歌暗号（分享歌单给好友）",()->{if(holder[0]!=null)holder[0].dismiss();shareCreateDialog();}),btnLp);
  box.addView(button("输入传歌暗号收歌",()->{if(holder[0]!=null)holder[0].dismiss();shareReceiveDialog();}),btnLp);
  if(logged){
   box.addView(button("退出当前账号（保留本机已有歌曲）",()->{
    CloudAccount.logout(this);if(holder[0]!=null)holder[0].dismiss();toast("已退出云账号，本机歌曲已保留");refresh();
   }),btnLp);
  }
  holder[0]=new AlertDialog.Builder(this).setTitle("账号与多端云同步").setView(scroll).setNegativeButton("关闭",null).create();
  showStyled(holder[0]);
 }
 private void loginDialog(Runnable afterSync){
  ScrollView scroll=new ScrollView(this);LinearLayout box=new LinearLayout(this);box.setOrientation(LinearLayout.VERTICAL);box.setPadding(dp(18),dp(8),dp(18),dp(4));scroll.addView(box);
  EditText userIn=styledInput("自定义账号名（如你的昵称，2～40字）");userIn.setText(CloudAccount.username(this));box.addView(userIn);
  EditText passIn=styledInput("同步密码（至少4位，用于端到端加密）");
  passIn.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);passIn.setText(CloudAccount.password(this));box.addView(passIn,inputMarginLp());
  TextView advHint=text("可选高级项：留空即使用内置免配置加密云；若你有坚果云等 WebDAV 可填下方地址",11,0xff888888);advHint.setGravity(Gravity.LEFT);advHint.setPadding(dp(4),dp(10),dp(4),dp(2));box.addView(advHint);
  EditText davUrlIn=styledInput("选填 WebDAV 地址 (https://...)");davUrlIn.setTextSize(12);davUrlIn.setText(CloudAccount.webdavUrl(this));box.addView(davUrlIn,inputMarginLp());
  EditText davUserIn=styledInput("选填 WebDAV 用户名");davUserIn.setTextSize(12);davUserIn.setText(CloudAccount.webdavUser(this));box.addView(davUserIn,inputMarginLp());
  EditText davPassIn=styledInput("选填 WebDAV 应用密码");davPassIn.setTextSize(12);
  davPassIn.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);davPassIn.setText(CloudAccount.webdavPass(this));box.addView(davPassIn,inputMarginLp());
  AlertDialog dlg=new AlertDialog.Builder(this).setTitle("登录 / 创建云同步账号").setMessage("首次输入新账号密码会自动建号；在平板上输入相同账号密码即可自动合并同步。")
   .setView(scroll).setPositiveButton("登录并同步",null).setNegativeButton("取消",null).create();
  dlg.setOnShowListener(x->dlg.getButton(-1).setOnClickListener(v->{
   try{
    CloudAccount.saveCredentials(this,userIn.getText().toString(),passIn.getText().toString(),davUrlIn.getText().toString(),davUserIn.getText().toString(),davPassIn.getText().toString());
   }catch(IllegalArgumentException ex){toast(ex.getMessage());return;}
   dlg.dismiss();
   if(service==null){toast("账号已保存");return;}
   ProgressDialog pd=showProgress("正在连接云端并双向合并喜欢与歌单…",false);
   service.syncCloudAccount((ok,msg)->{if(!isFinishing() && !isDestroyed()){dismissProgress(pd);toast(msg);refresh();if(ok && afterSync!=null)afterSync.run();}});
  }));
  showStyled(dlg);
 }
 private void shareCreateDialog(){
  if(service==null)return;
  ArrayList<PlaylistStore.Playlist> pls=service.playlists().list();
  ArrayList<String> names=new ArrayList<>();names.add("我的喜欢（"+service.favorites().size()+" 首）");
  for(PlaylistStore.Playlist p:pls)names.add("歌单："+p.name+"（"+p.tracks.size()+" 首）");
  showStyled(new AlertDialog.Builder(this).setTitle("选择要分享给TA的歌单").setItems(names.toArray(new String[0]),(d,which)->{
   final String bundleTitle=which==0?"TA 分享的喜欢":pls.get(which-1).name;
   final List<PlayerService.Track> songs=which==0?service.favorites():pls.get(which-1).tracks;
   LinearLayout box=new LinearLayout(this);box.setOrientation(LinearLayout.VERTICAL);box.setPadding(dp(18),dp(8),dp(18),dp(4));
   EditText codeIn=styledInput("留空自动生成 10 位安全暗号（推荐），也可填专属暗号");box.addView(codeIn);
   showStyled(new AlertDialog.Builder(this).setTitle("生成传歌暗号 · "+bundleTitle).setMessage("对方在 G music「账号与云同步 → 输入传歌暗号收歌」中填入暗号，即可一键收到全部在线歌曲。留空自动生成高熵随机暗号更安全。")
    .setView(box).setPositiveButton("生成暗号",(d2,w2)->{
     final String rawCode=codeIn.getText().toString().trim();
     if(!rawCode.isEmpty() && CloudAccount.isWeakPublicCode(rawCode)){
      toast("提示：短纯数字暗号较易被扫描碰撞，留空可自动生成 10 位安全暗号");
     }
     ProgressDialog pd=showProgress("正在加密上传传歌礼包…",false);
     network.execute(()->{
      try{
       final String finalCode=CloudAccount.uploadShareBundle(rawCode,bundleTitle,songs);
       handler.post(()->{
        if(isFinishing() || isDestroyed())return;dismissProgress(pd);
        try{((ClipboardManager)getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("G music 传歌暗号",finalCode));}catch(Exception ignored){}
        showStyled(new AlertDialog.Builder(this).setTitle("传歌暗号已生成并复制").setMessage("暗号："+finalCode+"\n\n已自动复制到剪贴板，发给你的女朋友或好友输入即可收歌！").setPositiveButton("好的",null).create());
       });
      }catch(Exception e){handler.post(()->{if(!isFinishing() && !isDestroyed()){dismissProgress(pd);toast(e.getMessage()==null?"生成失败，请检查网络":e.getMessage());}});}
     });
    }).setNegativeButton("取消",null).create());
  }).setNegativeButton("取消",null).create());
 }
 private void shareReceiveDialog(){
  if(service==null)return;
  LinearLayout box=new LinearLayout(this);box.setOrientation(LinearLayout.VERTICAL);box.setPadding(dp(18),dp(8),dp(18),dp(4));
  EditText codeIn=styledInput("输入对方发来的传歌暗号");box.addView(codeIn);
  AlertDialog dlg=new AlertDialog.Builder(this).setTitle("输入传歌暗号收歌").setView(box).setPositiveButton("接收歌单",null).setNegativeButton("取消",null).create();
  dlg.setOnShowListener(x->dlg.getButton(-1).setOnClickListener(v->{
   final String raw=codeIn.getText().toString().trim();
   if(raw.length()<4){codeIn.setError("请输入至少 4 位暗号");return;}
   dlg.dismiss();
   ProgressDialog pd=showProgress("正在解密接收歌单…",false);
   network.execute(()->{
    try{
     final CloudAccount.ShareBundle bundle=CloudAccount.downloadShareBundle(raw);
     handler.post(()->{
      if(isFinishing() || isDestroyed() || service==null)return;dismissProgress(pd);
      String plName=bundle.title.length()>36?bundle.title.substring(0,36):bundle.title;
      String id=service.playlists().create(plName);
      service.playlists().add(id,bundle.tracks);
      service.notifyPlaylistChanged(null);
      showStyled(new AlertDialog.Builder(this).setTitle("已收到「"+plName+"」").setMessage("共 "+bundle.tracks.size()+" 首好歌已存入你的歌单！")
       .setPositiveButton("立即播放",(d2,w2)->service.playPlaylist(bundle.tracks,0))
       .setNeutralButton("同时加入我的喜欢",(d2,w2)->{service.addFavoritesBatch(bundle.tracks);service.playPlaylist(bundle.tracks,0);refresh();})
       .setNegativeButton("稍后听",null).create());
      refresh();
     });
    }catch(Exception e){handler.post(()->{if(!isFinishing() && !isDestroyed()){dismissProgress(pd);toast(e.getMessage()==null?"接收失败，请检查暗号或网络":e.getMessage());}});}
   });
  }));
  showStyled(dlg);
 }
 private void lyricsDialog(){
  if(service==null || service.current()==null){toast("请先播放或选择一首歌曲");return;}
  final PlayerService.Track track=service.current();
  LrcLyrics lrc=service.lyrics();
  if(lrc==null || lrc.isEmpty()){
   String msg=service.lyricsLoading()
    ?"正在并行搜索网易云（免VPN双语）与 LRCLIB 同步歌词，稍等 1～2 秒或直接手动搜索选版本。"
    :"暂未自动匹配到同步歌词（常见于 B站自定义标题）。\n点「在线搜索歌词」可直接改歌名从网易云/LRCLIB 选精准同步版，也可手动粘贴 LRC。";
   AlertDialog.Builder lb=new AlertDialog.Builder(this).setTitle("同步歌词 · "+track.title).setMessage(msg)
    .setPositiveButton("在线搜索歌词",(d,w)->searchLyricsDialog(track))
    .setNeutralButton(PlaylistImporter.isAutoSource(track.url)?"切换音源版本":"粘贴 LRC",(d,w)->{
     if(PlaylistImporter.isAutoSource(track.url))PlaylistImportUi.showSwitchSourceDialog(this,service,track,network,handler,this::refresh);
     else editLyricsDialog(track);
    })
    .setNegativeButton("关闭",null);
   showStyled(lb.create());
   return;
  }
  final List<LrcLyrics.Line> lines=lrc.lines;final boolean synced=lrc.synced;
  final int[] activeIdx={lrc.activeIndex(Math.max(0,service.position()+service.lyricShiftMs()))};
  final long[] lastUserScroll={0L};
  LinearLayout wrap=new LinearLayout(this);wrap.setOrientation(LinearLayout.VERTICAL);wrap.setPadding(dp(12),dp(4),dp(12),dp(4));
  String src=service.lyricsSource();
  TextView srcLabel=text((src.isEmpty()?"同步歌词":"来源："+src)+(synced?" · 点任意句跳进度":""),11,0xff999999);
  srcLabel.setPadding(dp(4),dp(2),dp(4),dp(4));wrap.addView(srcLabel);
  ListView list=new ListView(this);list.setDividerHeight(0);
  int height=Math.max(dp(200),Math.min(dp(420),getResources().getDisplayMetrics().heightPixels*3/5));
  wrap.addView(list,new LinearLayout.LayoutParams(-1,height));
  final TextView shiftLabel=text("",11,0xff999999);shiftLabel.setPadding(dp(4),dp(4),dp(4),dp(2));
  Runnable updateShift=()->{int sh=service==null?0:service.lyricShiftMs();shiftLabel.setText("时间轴微调："+(sh==0?"0.0 秒（默认）":String.format(Locale.US,"%+.1f 秒",sh/1000f)));};
  if(synced){
   updateShift.run();wrap.addView(shiftLabel);
   LinearLayout shiftRow=new LinearLayout(this);wrap.addView(shiftRow);
   addButton(shiftRow,button("提前 0.5s",()->{if(service!=null){service.adjustLyricShift(500);updateShift.run();refreshProgress();}}));
   addButton(shiftRow,button("归零",()->{if(service!=null){service.adjustLyricShift(-service.lyricShiftMs());updateShift.run();refreshProgress();}}));
   addButton(shiftRow,button("延后 0.5s",()->{if(service!=null){service.adjustLyricShift(-500);updateShift.run();refreshProgress();}}));
   addButton(shiftRow,button("桌面悬浮",this::floatingLyricsDialog));
   if(PlaylistImporter.isAutoSource(track.url)){
    LinearLayout srcRow=new LinearLayout(this);wrap.addView(srcRow);
    addButton(srcRow,button("切换音源版本（双源重选）",()->PlaylistImportUi.showSwitchSourceDialog(this,service,track,network,handler,this::refresh)));
   }
  }else{
   LinearLayout flRow=new LinearLayout(this);wrap.addView(flRow);
   addButton(flRow,button("桌面悬浮歌词设置",this::floatingLyricsDialog));
   if(PlaylistImporter.isAutoSource(track.url)){
    addButton(flRow,button("切换音源版本",()->PlaylistImportUi.showSwitchSourceDialog(this,service,track,network,handler,this::refresh)));
   }
  }
  final BaseAdapter adapter=new BaseAdapter(){
   public int getCount(){return lines.size();}public Object getItem(int n){return lines.get(n);}public long getItemId(int n){return n;}
   public View getView(int n,View reused,ViewGroup parent){
    TextView tv=reused instanceof TextView?(TextView)reused:new TextView(MainActivity.this);
    LrcLyrics.Line ln=lines.get(n);boolean cur=(n==activeIdx[0]);
    tv.setText((synced?("["+clock(ln.timeMs)+"]  "):"")+(cur?"▶  ":"")+ln.text);
    tv.setTextSize(cur?15:13);tv.setTextColor(cur?Color.WHITE:0xff9a9a9a);
    tv.setTypeface(Typeface.create(cur?"sans-serif-medium":"sans-serif",0));
    tv.setLineSpacing(0,1.18f);tv.setPadding(dp(12),dp(9),dp(12),dp(9));
    UiStyle.applyTabular(tv);
    return tv;
   }
  };
  list.setAdapter(adapter);
  list.setOnTouchListener((v,ev)->{lastUserScroll[0]=SystemClock.uptimeMillis();return false;});
  if(activeIdx[0]>0)list.post(()->list.setSelectionFromTop(Math.max(0,activeIdx[0]-3),dp(24)));
  final AlertDialog[] holderDlg=new AlertDialog[1];
  final Runnable[] syncLoop=new Runnable[1];
  syncLoop[0]=()->{
   if(service==null || isFinishing() || isDestroyed())return;
   PlayerService.Track nowCur=service.current();
   if(nowCur==null || !track.url.equals(nowCur.url)){
    if(holderDlg[0]!=null && holderDlg[0].isShowing())holderDlg[0].dismiss();
    if(nowCur!=null)handler.post(this::lyricsDialog);
    return;
   }
   int nowIdx=lrc.activeIndex(Math.max(0,service.position()+service.lyricShiftMs()));
   if(nowIdx!=activeIdx[0]){
    activeIdx[0]=nowIdx;adapter.notifyDataSetChanged();
    if(nowIdx>=0 && SystemClock.uptimeMillis()-lastUserScroll[0]>3500L)list.smoothScrollToPosition(Math.min(lines.size()-1,Math.max(0,nowIdx+1)));
   }
   handler.postDelayed(syncLoop[0],220L);
  };
  AlertDialog dlg=new AlertDialog.Builder(this).setTitle(track.title)
   .setView(wrap)
   .setPositiveButton("搜 / 换歌词",(d,w)->searchLyricsDialog(track))
   .setNeutralButton("粘贴 / 编辑",(d,w)->editLyricsDialog(track))
   .setNegativeButton("关闭",null).create();
  holderDlg[0]=dlg;
  list.setOnItemClickListener((a,v,n,id)->{
   if(service==null || !synced)return;
   int to=Math.max(0,lines.get(n).timeMs-service.lyricShiftMs());service.seek(to);if(!service.playRequested())service.resume();
   activeIdx[0]=n;adapter.notifyDataSetChanged();refresh();
  });
  dlg.setOnDismissListener(d->handler.removeCallbacks(syncLoop[0]));
  showStyled(dlg);handler.postDelayed(syncLoop[0],220L);
 }
 private void searchLyricsDialog(final PlayerService.Track track){
  LinearLayout box=new LinearLayout(this);box.setOrientation(LinearLayout.VERTICAL);box.setPadding(dp(14),dp(6),dp(14),dp(4));
  TextView origTv=text("原标题："+track.title,11,UiStyle.TEXT_MUTED);origTv.setGravity(Gravity.LEFT);
  origTv.setMaxLines(1);origTv.setEllipsize(android.text.TextUtils.TruncateAt.END);
  origTv.setPadding(dp(2),0,dp(2),dp(6));box.addView(origTv);
  LinearLayout row=new LinearLayout(this);row.setGravity(Gravity.CENTER_VERTICAL);box.addView(row);
  EditText queryIn=styledInput("输入歌名或 歌名 歌手（如 素颜 许嵩）");
  queryIn.setText(LrcLyrics.cleanSearchQuery(track));
  queryIn.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
  row.addView(queryIn,new LinearLayout.LayoutParams(0,dp(44),1));
  TextView statusTv=text("正在并行搜索网易云（免VPN双语）与 LRCLIB 词库…",11,UiStyle.TEXT_SUB);
  statusTv.setPadding(dp(4),dp(6),dp(4),dp(6));box.addView(statusTv);
  ListView list=new ListView(this);
  styleListDivider(list);
  int height=Math.max(dp(180),Math.min(dp(380),getResources().getDisplayMetrics().heightPixels/2));
  box.addView(list,new LinearLayout.LayoutParams(-1,height));
  final ArrayList<LrcLyrics.Candidate> cands=new ArrayList<>();
  final BaseAdapter adapter=new BaseAdapter(){
   public int getCount(){return cands.size();}public Object getItem(int n){return cands.get(n);}public long getItemId(int n){return n;}
   public View getView(int n,View reused,ViewGroup parent){
    TextView tv=reused instanceof TextView?(TextView)reused:new TextView(MainActivity.this);
    LrcLyrics.Candidate c=cands.get(n);
    String head=(n+1)+". ["+(c.source.isEmpty()?"歌词":c.source)+"] "+(c.title.isEmpty()?"未知曲目":c.title);
    StringBuilder sub=new StringBuilder();
    if(!c.artist.isEmpty())sub.append(c.artist);
    if(c.durationMs>0){
     int sec=c.durationMs/1000;
     if(sub.length()>0)sub.append(" · ");
     sub.append(String.format(Locale.US,"%d:%02d",sec/60,sec%60));
    }
    String tag=!c.syncedLrc.isEmpty()?"同步":(c.neteaseId>0?"网易云":(!c.plainLrc.isEmpty()?"纯文本":""));
    if(!tag.isEmpty()){if(sub.length()>0)sub.append(" · ");sub.append(tag);}
    tv.setText(UiStyle.twoLineText(head,sub.toString(),Color.WHITE,UiStyle.TEXT_SUB));
    tv.setTextSize(13.5f);tv.setLineSpacing(0,1.15f);tv.setPadding(dp(8),dp(10),dp(8),dp(10));
    UiStyle.applyTabular(tv);
    return tv;
   }
  };
  list.setAdapter(adapter);
  final int[] seq={0};
  final AlertDialog[] holder=new AlertDialog[1];
  Runnable doSearch=()->{
   final String q=queryIn.getText().toString().trim();
   if(q.isEmpty()){toast("请输入歌名");return;}
   final int mySeq=++seq[0];
   cands.clear();adapter.notifyDataSetChanged();
   statusTv.setText("正在双源搜索「"+q+"」…");
   final int effMs=Math.max(track.expectedMs,(service!=null && service.current()!=null && track.url.equals(service.current().url))?service.duration():0);
   network.execute(()->{
    final ArrayList<LrcLyrics.Candidate> found=LrcLyrics.searchOnlineCandidates(q,effMs);
    handler.post(()->{
     if(isFinishing() || isDestroyed() || mySeq!=seq[0])return;
     cands.clear();cands.addAll(found);adapter.notifyDataSetChanged();
     statusTv.setText(found.isEmpty()?"未搜到结果，试试只输入纯歌名（去掉括号/歌手名）或检查网络":"找到 "+found.size()+" 份歌词 · 点击立即绑定并同步");
    });
   });
  };
  LinearLayout.LayoutParams searchBtnLp=new LinearLayout.LayoutParams(dp(64),dp(44));searchBtnLp.leftMargin=dp(8);
  row.addView(button("搜索",()->{
   ((android.view.inputmethod.InputMethodManager)getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(queryIn.getWindowToken(),0);
   doSearch.run();
  }),searchBtnLp);
  queryIn.setOnEditorActionListener((v,a,e)->{
   ((android.view.inputmethod.InputMethodManager)getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(queryIn.getWindowToken(),0);
   doSearch.run();return true;
  });
  list.setOnItemClickListener((a,v,n,id)->{
   if(n<0 || n>=cands.size())return;
   final LrcLyrics.Candidate chosen=cands.get(n);
   ProgressDialog pd=showProgress("正在下载并同步歌词…",false);
   network.execute(()->{
    final String raw=LrcLyrics.fetchCandidateLrc(chosen);
    handler.post(()->{
     if(isFinishing() || isDestroyed())return;
     dismissProgress(pd);
     if(raw==null || raw.trim().isEmpty()){toast("该条暂无可用歌词内容，请换下一条试试");return;}
     if(service!=null)service.applyChosenLyrics(track.url,raw,chosen.source+"同步歌词");
     if(holder[0]!=null)holder[0].dismiss();
     refresh();toast("已同步绑定："+chosen.title);
     lyricsDialog();
    });
   });
  });
  AlertDialog dlg=new AlertDialog.Builder(this).setTitle("在线搜索歌词（网易云 + LRCLIB）").setView(box)
   .setNeutralButton("手动粘贴 LRC",(d,w)->editLyricsDialog(track))
   .setNegativeButton("关闭",null).create();
  holder[0]=dlg;
  dlg.setOnShowListener(d->doSearch.run());
  showStyled(dlg);
 }
 private void editLyricsDialog(PlayerService.Track track){
  LinearLayout box=new LinearLayout(this);box.setOrientation(LinearLayout.VERTICAL);box.setPadding(dp(16),dp(8),dp(16),dp(4));
  EditText input=new EditText(this);input.setTextSize(12);
  input.setHint("[00:12.50] 在这里粘贴标准 LRC 歌词或纯文本歌词");input.setMinLines(6);input.setMaxLines(12);input.setGravity(Gravity.TOP);
  input.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE|android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
  UiStyle.styleInput(this,input);input.setTypeface(Typeface.MONOSPACE);
  input.setText(LrcLyrics.loadCustom(this,track.url));
  box.addView(input,new LinearLayout.LayoutParams(-1,-2));
  LinearLayout row=new LinearLayout(this);box.addView(row,inputMarginLp());
  addButton(row,button("从剪贴板粘贴",()->{
   try{ClipboardManager cb=(ClipboardManager)getSystemService(CLIPBOARD_SERVICE);ClipData cd=cb==null?null:cb.getPrimaryClip();if(cd==null || cd.getItemCount()==0){toast("剪贴板为空");return;}CharSequence s=cd.getItemAt(0).coerceToText(this);if(s!=null)input.setText(s);}catch(Exception e){toast("无法读取剪贴板，请长按输入框粘贴");}
  }));
  addButton(row,button("清空自定义",()->input.setText("")));
  showStyled(new AlertDialog.Builder(this).setTitle("绑定歌词 · "+track.title).setView(box)
   .setPositiveButton("保存",(d,w)->{
    String raw=input.getText().toString();LrcLyrics.saveCustom(this,track.url,raw);LrcLyrics.clearCache(this,track.url);
    if(service!=null)service.reloadLyrics(false);
    toast(raw.trim().isEmpty()?"已清除自定义歌词，将重新自动匹配":"已保存歌词并实时同步");
   }).setNegativeButton("取消",null).create());
 }
 private void floatingLyricsDialog(){
  ScrollView scroll=new ScrollView(this);LinearLayout box=new LinearLayout(this);box.setOrientation(LinearLayout.VERTICAL);box.setPadding(dp(16),dp(8),dp(16),dp(8));scroll.addView(box);
  TextView statusTv=text("",12,0xffcccccc);statusTv.setGravity(Gravity.LEFT);statusTv.setLineSpacing(0,1.2f);statusTv.setPadding(dp(4),dp(2),dp(4),dp(8));box.addView(statusTv);
  final Runnable[] syncUi=new Runnable[1];
  Button toggleBtn=button("",()->{
   FloatingLyrics.Config cur=FloatingLyrics.Config.load(this);
   if(!cur.enabled){
    if(!FloatingLyrics.canDrawOverlays(this)){
     cur.withEnabled(true).save(this);
     toast("请在系统页面打开「允许显示在其他应用上层」，返回后自动生效");
     try{startActivity(FloatingLyrics.permissionIntent(this));}catch(Exception e){toast("请在系统设置 → 应用权限中开启悬浮窗权限");}
     return;
    }
    cur.withEnabled(true).save(this);
    toast("桌面悬浮歌词已开启：可自由拖动，轻点悬浮条可锁定穿透");
   }else{
    cur.withEnabled(false).save(this);
    toast("已关闭桌面悬浮歌词");
   }
   if(service!=null)service.syncFloatingLyrics();
   syncUi[0].run();
  });
  LinearLayout.LayoutParams fullLp=new LinearLayout.LayoutParams(-1,dp(44));fullLp.setMargins(dp(4),dp(2),dp(4),dp(8));box.addView(toggleBtn,fullLp);

  TextView sizeLabel=text("",13,Color.WHITE);sizeLabel.setGravity(Gravity.LEFT|Gravity.CENTER_VERTICAL);sizeLabel.setPadding(dp(6),dp(2),dp(6),0);box.addView(sizeLabel);
  SeekBar sizeBar=new SeekBar(this);sizeBar.setMin(12);sizeBar.setMax(24);
  sizeBar.setProgressTintList(ColorStateList.valueOf(Color.WHITE));sizeBar.setThumbTintList(ColorStateList.valueOf(Color.WHITE));
  box.addView(sizeBar,new LinearLayout.LayoutParams(-1,dp(40)));

  TextView alphaLabel=text("",13,Color.WHITE);alphaLabel.setGravity(Gravity.LEFT|Gravity.CENTER_VERTICAL);alphaLabel.setPadding(dp(6),dp(2),dp(6),0);box.addView(alphaLabel);
  SeekBar alphaBar=new SeekBar(this);alphaBar.setMin(0);alphaBar.setMax(85);
  alphaBar.setProgressTintList(ColorStateList.valueOf(Color.WHITE));alphaBar.setThumbTintList(ColorStateList.valueOf(Color.WHITE));
  box.addView(alphaBar,new LinearLayout.LayoutParams(-1,dp(40)));

  Button colorBtn=button("",()->{
   FloatingLyrics.Config cur=FloatingLyrics.Config.load(this);
   showStyled(new AlertDialog.Builder(this).setTitle("悬浮歌词配色").setSingleChoiceItems(FloatingLyrics.COLOR_NAMES,cur.colorIndex,(d,w)->{
    FloatingLyrics.Config c=FloatingLyrics.Config.load(this);
    new FloatingLyrics.Config(c.enabled,c.locked,c.twoLines,c.fontSp,c.bgAlpha,w,c.posX,c.posY).save(this);
    if(service!=null)service.syncFloatingLyrics();d.dismiss();syncUi[0].run();
   }).setNegativeButton("取消",null).create());
  });
  LinearLayout.LayoutParams cLp=new LinearLayout.LayoutParams(-1,dp(42));cLp.setMargins(dp(4),dp(6),dp(4),dp(4));box.addView(colorBtn,cLp);

  LinearLayout row2=new LinearLayout(this);box.addView(row2);
  Button linesBtn=button("",()->{
   FloatingLyrics.Config c=FloatingLyrics.Config.load(this);
   new FloatingLyrics.Config(c.enabled,c.locked,!c.twoLines,c.fontSp,c.bgAlpha,c.colorIndex,c.posX,c.posY).save(this);
   if(service!=null)service.syncFloatingLyrics();syncUi[0].run();
  });
  Button lockBtn=button("",()->{
   FloatingLyrics.Config c=FloatingLyrics.Config.load(this);
   c.withLocked(!c.locked).save(this);
   if(service!=null)service.syncFloatingLyrics();syncUi[0].run();
   toast(!c.locked?"已锁定触摸穿透（不挡微信打字）":"已解锁：现在可以直接拖动悬浮歌词位置");
  });
  addButton(row2,linesBtn);addButton(row2,lockBtn);

  Button resetPosBtn=button("重置居中位置",()->{
   FloatingLyrics.Config c=FloatingLyrics.Config.load(this);
   c.withPosition(0,-1).withLocked(false).save(this);
   if(service!=null)service.syncFloatingLyrics();syncUi[0].run();toast("悬浮歌词已回到屏幕上方居中位置");
  });
  LinearLayout.LayoutParams rLp=new LinearLayout.LayoutParams(-1,dp(40));rLp.setMargins(dp(4),dp(4),dp(4),dp(2));box.addView(resetPosBtn,rLp);

  syncUi[0]=()->{
   FloatingLyrics.Config c=FloatingLyrics.Config.load(this);
   boolean perm=FloatingLyrics.canDrawOverlays(this);
   statusTv.setText("悬浮窗权限："+(perm?"已授权":"未授权（点击下方按钮自动跳转开启）")
    +"\n当前状态："+(c.enabled?(perm?"运行中 · 切到微信/其他应用播放时自动浮现":"待授权"):"未开启")
    +"\n提示：解锁状态下可按住歌词自由拖动，轻点悬浮条可快速锁定或关闭。");
   toggleBtn.setText(c.enabled?"关闭桌面悬浮歌词":"开启桌面悬浮歌词（切其他应用同步看词）");
   sizeLabel.setText("字体大小  "+c.fontSp+" sp");
   if(!sizeBar.isPressed() && sizeBar.getProgress()!=c.fontSp)sizeBar.setProgress(c.fontSp);
   alphaLabel.setText("底栏背景透明度  "+c.bgAlpha+"%"+(c.bgAlpha==0?"（纯阴影浮字）":""));
   if(!alphaBar.isPressed() && alphaBar.getProgress()!=c.bgAlpha)alphaBar.setProgress(c.bgAlpha);
   colorBtn.setText("歌词配色："+FloatingLyrics.COLOR_NAMES[c.colorIndex]);
   linesBtn.setText(c.twoLines?"显示：双行":"显示：单行");
   lockBtn.setText(c.locked?"已锁定（点此解锁）":"已解锁（可拖动）");
  };
  SeekBar.OnSeekBarChangeListener sl=new SeekBar.OnSeekBarChangeListener(){
   public void onStartTrackingTouch(SeekBar s){}public void onStopTrackingTouch(SeekBar s){}
   public void onProgressChanged(SeekBar s,int p,boolean user){
    if(!user)return;
    FloatingLyrics.Config c=FloatingLyrics.Config.load(MainActivity.this);
    new FloatingLyrics.Config(c.enabled,c.locked,c.twoLines,sizeBar.getProgress(),alphaBar.getProgress(),c.colorIndex,c.posX,c.posY).save(MainActivity.this);
    sizeLabel.setText("字体大小  "+sizeBar.getProgress()+" sp");
    alphaLabel.setText("底栏背景透明度  "+alphaBar.getProgress()+"%"+(alphaBar.getProgress()==0?"（纯阴影浮字）":""));
    if(service!=null)service.syncFloatingLyrics();
   }
  };
  sizeBar.setOnSeekBarChangeListener(sl);alphaBar.setOnSeekBarChangeListener(sl);
  syncUi[0].run();
  showStyled(new AlertDialog.Builder(this).setTitle("桌面悬浮歌词").setView(scroll).setPositiveButton("完成",null).create());
 }
 private void sleepTimerDialog(){
  if(service==null){toast("播放器正在连接");return;}
  ScrollView scroll=new ScrollView(this);
  LinearLayout box=new LinearLayout(this);box.setOrientation(LinearLayout.VERTICAL);box.setPadding(dp(16),dp(8),dp(16),dp(10));
  scroll.addView(box);

  TextView statusTv=text("",12,0xffd4d4dc);statusTv.setGravity(Gravity.LEFT);statusTv.setLineSpacing(0,1.25f);
  statusTv.setBackground(UiStyle.roundedStrokeBg(this,UiStyle.SURFACE_SUBTLE,UiStyle.BORDER,0.8f,10));
  statusTv.setPadding(dp(12),dp(9),dp(12),dp(9));UiStyle.applyTabular(statusTv);
  LinearLayout.LayoutParams stLp=new LinearLayout.LayoutParams(-1,-2);stLp.bottomMargin=dp(10);
  box.addView(statusTv,stLp);

  final AlertDialog[] holder=new AlertDialog[1];
  Runnable syncStatus=()->{
   String s=service==null?"":service.sleepTimerSummary();
   statusTv.setText(s.isEmpty()?"当前未开启定时\n到点前 30 秒平滑渐弱至无声后暂停，并自动释放小尾巴供电。":"当前生效："+s+"\n到点自动渐弱停播并释放 USB 小尾巴供电。");
  };
  syncStatus.run();

  String[] labels={"播完本首停","5 分钟","10 分钟","15 分钟","30 分钟","45 分钟","60 分钟","90 分钟"};
  int[] mins={0,5,10,15,30,45,60,90};
  for(int i=0;i<labels.length;i+=2){
   LinearLayout row=new LinearLayout(this);box.addView(row);
   for(int j=0;j<2 && i+j<labels.length;j++){
    final int idx=i+j;
    addButton(row,button(labels[idx],()->{
     if(service==null)return;
     if(idx==0){
      service.startSleepTimer(0,true);
      toast("已开启：播完当前这首歌后自动停止");
     }else{
      service.startSleepTimer(mins[idx],false);
      toast("已设置 "+mins[idx]+" 分钟后渐弱停止");
     }
     if(holder[0]!=null)holder[0].dismiss();
     refresh();
    }));
   }
  }

  TextView customHint=text("自定义定时（1～480 分钟）",11,0xffaaaaaa);customHint.setGravity(Gravity.LEFT);
  customHint.setPadding(dp(4),dp(10),dp(4),dp(4));box.addView(customHint);
  LinearLayout customRow=new LinearLayout(this);customRow.setGravity(Gravity.CENTER_VERTICAL);box.addView(customRow);
  EditText minInput=new EditText(this);minInput.setSingleLine(true);
  minInput.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
  minInput.setHint("输入分钟数（如 1 / 20 / 120）");
  UiStyle.styleInput(this,minInput);
  customRow.addView(minInput,new LinearLayout.LayoutParams(0,dp(44),1));
  Button customStart=button("开始定时",()->{
   if(service==null)return;
   String raw=minInput.getText().toString().trim();
   int m;
   try{m=Integer.parseInt(raw);}catch(Exception e){minInput.setError("请输入 1～480 的整数分钟");return;}
   if(m<1 || m>480){minInput.setError("范围 1～480 分钟");return;}
   service.startSleepTimer(m,false);
   toast("已设置 "+m+" 分钟后渐弱停止");
   if(holder[0]!=null)holder[0].dismiss();
   refresh();
  });
  LinearLayout.LayoutParams csLp=new LinearLayout.LayoutParams(dp(92),dp(42));csLp.leftMargin=dp(6);
  customRow.addView(customStart,csLp);

  Button cancelBtn=button("关闭当前定时",()->{
   if(service==null)return;
   service.cancelSleepTimer();
   toast("已关闭定时停止");
   if(holder[0]!=null)holder[0].dismiss();
   refresh();
  });
  LinearLayout.LayoutParams cbLp=new LinearLayout.LayoutParams(-1,dp(42));cbLp.topMargin=dp(10);
  cancelBtn.setVisibility(service.sleepTimerActive()?View.VISIBLE:View.GONE);
  box.addView(cancelBtn,cbLp);

  final Runnable[] liveTick=new Runnable[1];
  liveTick[0]=()->{
   if(isFinishing() || isDestroyed() || holder[0]==null || !holder[0].isShowing())return;
   syncStatus.run();
   cancelBtn.setVisibility(service!=null && service.sleepTimerActive()?View.VISIBLE:View.GONE);
   handler.postDelayed(liveTick[0],1000L);
  };
  AlertDialog dlg=new AlertDialog.Builder(this).setTitle("定时停止播放").setView(scroll).setNegativeButton("关闭",null).create();
  holder[0]=dlg;
  dlg.setOnDismissListener(d->handler.removeCallbacks(liveTick[0]));
  showStyled(dlg);
  handler.postDelayed(liveTick[0],1000L);
 }
 private View hairlineDivider(){
  View v=new View(this);v.setBackgroundColor(UiStyle.DIVIDER);
  LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,Math.max(1,dp(0.7f)));
  lp.setMargins(dp(4),dp(8),dp(4),dp(8));v.setLayoutParams(lp);return v;
 }
 private static String masterModeHint(int mm,HiFiDsp.Config dc){
  if(HiFiDsp.isAbBypass())return "当前已瞬时切到 100% Bit-Perfect 纯原声，再点一次切回当前调音";
  switch(mm){
   case 0:return "零算术纯原声直通，不做任何染色，保留录音原始风貌";
   case 1:return "黑背景 · 三段母带微细节 · 全息脱塞 · 弹性低音炮，适合绝大多数歌";
   case 2:return "模拟森海 HD 800S 开放式大耳的超大横向声场与通透空气感";
   case 3:return "耳机专属 1024 阶旗舰声底校准 + 刀刻级鼓点拨弦瞬态揭纱";
   case 4:return "真双耳 HRTF 录音棚近场音箱外化，把声音从脑门正中推到面前";
   case 5:return "万人体育场前排 Live 震撼声场 + 澎湃虚拟低音炮，听现场起鸡皮疙瘩";
   case 6:return "甲类单端电子管胆味 + 深夜小音量补偿，温润厚实久听不累";
   case 7:return "维也纳金色大厅 260ms 丝绒交响声场，钢琴/纯音乐/古典/影视原声神器";
   case 8:return "清胸闷 · 丝绒喉韵贴耳 · 精准斩齿音 + 银铃水润泛音，女声与日系清唱绝配";
   case 9:return "模拟黑胶唱头与盘带机温暖低频 + 浓郁偶次谐波，老歌/民谣/港台胶片感拉满";
   case 10:return "挖掉 210Hz 桶音不糊人声 + 极深潜低音炮 + 刀刻鼓点，EDM/说唱/摇滚爽感爆棚";
   case 11:return "暖木小酒馆近场早反射 + 温柔胆味 + 深夜小音量补偿，晚上关灯听爵士/R&B 超沉浸";
   case 12:return "高速双踩不拖泥带水 + 密集编曲拎人声 + 护耳防刺，B站动漫 OP/ED 与 J-Rock 专属";
   default:return dc.isBitPerfectBypass()?"零算术纯原声直通":("当前自定义组合："+dc.shortTag());
  }
 }
 private void usbExclusiveDialog(){
  android.media.AudioManager audio=(android.media.AudioManager)getSystemService(AUDIO_SERVICE);
  ScrollView scroll=new ScrollView(this);LinearLayout box=new LinearLayout(this);box.setOrientation(LinearLayout.VERTICAL);box.setPadding(dp(16),dp(8),dp(16),dp(8));scroll.addView(box);

  final Runnable[] refreshUi=new Runnable[1];
  TextView statusInfo=text("",12,0xffd4d4dc);statusInfo.setGravity(Gravity.LEFT);statusInfo.setLineSpacing(0,1.25f);
  statusInfo.setPadding(dp(10),dp(8),dp(10),dp(8));
  statusInfo.setBackground(UiStyle.roundedStrokeBg(this,UiStyle.SURFACE_SUBTLE,UiStyle.BORDER,0.8f,12));
  statusInfo.setOnClickListener(v->audioDiagnosticsDialog(audio));
  LinearLayout.LayoutParams stLp=new LinearLayout.LayoutParams(-1,-2);stLp.setMargins(dp(4),dp(2),dp(4),dp(8));
  box.addView(statusInfo,stLp);

  Button authBtn=button("检测到 USB 小尾巴 · 点击授权开启硬件独占",()->{
   android.hardware.usb.UsbManager um=(android.hardware.usb.UsbManager)getSystemService(USB_SERVICE);
   if(UsbDacDriver.findDac(um)==null){toast("未检测到 USB 解码器，请检查 OTG 插口");return;}
   if(!UsbExclusive.enabled(this))UsbExclusive.setEnabled(this,true);
   if(UsbDacDriver.requestPermission(this)){if(service!=null)service.outputModeChanged();toast("USB 设备已授权，正在启动 UAC 硬件独占");}
   else toast("请在弹出的系统窗口点击「确定」完成授权");
  });
  LinearLayout.LayoutParams warnLp=new LinearLayout.LayoutParams(-1,dp(42));warnLp.setMargins(dp(4),dp(0),dp(4),dp(6));box.addView(authBtn,warnLp);

  Button bgBtn=button("开启后台不断音保护（避免息屏被系统杀后台）",this::requestBatteryUnrestricted);
  LinearLayout.LayoutParams bgLp=new LinearLayout.LayoutParams(-1,dp(40));bgLp.setMargins(dp(4),dp(0),dp(4),dp(6));box.addView(bgBtn,bgLp);

  TextView profTitle=text("1. 选择当前耳机（蓝牙/有线自动切档，外放自动保护）",12,0xffaaaaaa);
  profTitle.setGravity(Gravity.LEFT);profTitle.setPadding(dp(6),dp(2),dp(6),dp(4));box.addView(profTitle);
  LinearLayout profRow=new LinearLayout(this);
  LinearLayout.LayoutParams prLp=new LinearLayout.LayoutParams(-1,-2);prLp.bottomMargin=dp(8);
  box.addView(profRow,prLp);
  final Button[] profBtns=new Button[HiFiDsp.PROFILE_SHORT.length];
  for(int p=0;p<HiFiDsp.PROFILE_SHORT.length;p++){
   final int pIdx=p;
   Button pb=button(HiFiDsp.PROFILE_SHORT[p],()->{
    HiFiDsp.selectProfile(this,pIdx);
    if(service!=null)service.refreshDsp();
    refreshUi[0].run();refresh();
    toast("已切换到「"+HiFiDsp.PROFILE_NAMES[pIdx]+"」");
   });
   pb.setTextSize(12);
   profBtns[p]=pb;addButton(profRow,pb);
  }

  TextView masterTitle=text("2. 一键选听感（十二大师声学矩阵，自动叠加当前耳机校准）",12,0xffaaaaaa);
  masterTitle.setGravity(Gravity.LEFT);masterTitle.setPadding(dp(6),dp(2),dp(6),dp(4));box.addView(masterTitle);
  int masterCount=HiFiDsp.MASTER_MODE_NAMES.length-1;
  int rowCount=(masterCount+2)/3;
  LinearLayout[] masterRows=new LinearLayout[rowCount];
  for(int r=0;r<rowCount;r++){
   masterRows[r]=new LinearLayout(this);
   box.addView(masterRows[r],new LinearLayout.LayoutParams(-1,-2));
  }
  final Button[] modeBtns=new Button[HiFiDsp.MASTER_MODE_NAMES.length];
  for(int m=1;m<HiFiDsp.MASTER_MODE_NAMES.length;m++){
   final int mIdx=m;
   Button mb=button(HiFiDsp.MASTER_MODE_NAMES[m],()->{
    HiFiDsp.applyMasterMode(this,mIdx);
    if(service!=null)service.refreshDsp();
    refreshUi[0].run();refresh();
    toast("已切为「"+HiFiDsp.MASTER_MODE_NAMES[mIdx]+"」· 实时生效");
   });
   mb.setTextSize(11.5f);
   modeBtns[m]=mb;
   addButton(masterRows[(m-1)/3],mb);
  }

  TextView modeDesc=text("",12,0xffa1a1aa);modeDesc.setGravity(Gravity.LEFT);modeDesc.setLineSpacing(0,1.2f);
  modeDesc.setPadding(dp(6),dp(4),dp(6),dp(6));box.addView(modeDesc);

  LinearLayout abRow=new LinearLayout(this);
  LinearLayout.LayoutParams abRowLp=new LinearLayout.LayoutParams(-1,-2);abRowLp.bottomMargin=dp(6);
  box.addView(abRow,abRowLp);
  Button abBtn=button("原声 A/B 对比",()->{
   boolean next=!HiFiDsp.isAbBypass();
   HiFiDsp.setAbBypass(next);
   if(service!=null)service.refreshDsp();
   refreshUi[0].run();refresh();
   toast(next?"正在听纯原声（再点切回调音）":"已切回当前听感方案");
  });
  Button pureBtn=button("纯原声直通",()->{
   boolean wasOs=UsbExclusive.oversampleMode(this)!=UsbExclusive.OVERSAMPLE_OFF;
   HiFiDsp.resetBitPerfect(this);
   UsbExclusive.setOversampleMode(this,UsbExclusive.OVERSAMPLE_OFF);
   if(service!=null){if(wasOs)service.outputModeChanged();else service.refreshDsp();}
   refreshUi[0].run();refresh();
   toast("已切为纯 Bit-Perfect 无染色直通");
  });
  modeBtns[0]=pureBtn;
  addButton(abRow,abBtn);addButton(abRow,pureBtn);

  TextView volLabel=text("",13,Color.WHITE);volLabel.setGravity(Gravity.LEFT|Gravity.CENTER_VERTICAL);volLabel.setPadding(dp(6),dp(2),dp(6),0);UiStyle.applyTabular(volLabel);box.addView(volLabel);
  SeekBar volBar=new SeekBar(this);volBar.setMin(0);volBar.setMax(100);volBar.setProgress(UsbExclusive.uacVolume(this));
  volBar.setProgressTintList(ColorStateList.valueOf(Color.WHITE));volBar.setThumbTintList(ColorStateList.valueOf(Color.WHITE));
  box.addView(volBar,new LinearLayout.LayoutParams(-1,dp(40)));
  volBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
   public void onStartTrackingTouch(SeekBar s){}public void onStopTrackingTouch(SeekBar s){}
   public void onProgressChanged(SeekBar s,int p,boolean user){if(!user)return;if(service!=null)service.setUacVolume(p);else UsbExclusive.setUacVolume(MainActivity.this,p);volLabel.setText("USB 独占音量  "+UsbExclusive.uacVolumeLabel(p));}
  });

  CheckedTextView usbRow=(CheckedTextView)getLayoutInflater().inflate(android.R.layout.simple_list_item_multiple_choice,box,false);
  usbRow.setText("USB 硬件独占直驱\n插 USB 小尾巴时绕过系统重采样，直接锁小尾巴晶振");
  usbRow.setTextColor(Color.WHITE);usbRow.setTextSize(13);usbRow.setPadding(dp(8),dp(8),dp(8),dp(8));
  usbRow.setOnClickListener(v->{
   boolean next=!UsbExclusive.enabled(this);UsbExclusive.setEnabled(this,next);
   if(next){
    boolean granted=UsbDacDriver.requestPermission(this);if(service!=null)service.outputModeChanged();
    toast(granted?"已开启 UAC 硬件独占，正在直连小尾巴":"请在弹出的系统窗口点击「确定」完成授权");
   }else{if(service!=null)service.outputModeChanged();toast("已关闭 USB 独占");}
   refreshUi[0].run();refresh();
  });
  box.addView(usbRow);

  CheckedTextView nightRow=(CheckedTextView)getLayoutInflater().inflate(android.R.layout.simple_list_item_multiple_choice,box,false);
  nightRow.setText("深夜小音量自动补低频\n晚上开小声听歌自动补回低音与通透度，大音量自动归零");
  nightRow.setTextColor(Color.WHITE);nightRow.setTextSize(13);nightRow.setPadding(dp(8),dp(8),dp(8),dp(8));
  nightRow.setOnClickListener(v->{
   HiFiDsp.Config cur=HiFiDsp.load(this);
   HiFiDsp.save(this,cur.withNightLoudness(!cur.nightLoudness));
   if(service!=null)service.refreshDsp();
   refreshUi[0].run();refresh();
  });
  box.addView(nightRow);

  box.addView(hairlineDivider());

  Button biliSessBtn=button("",()->biliSessdataDialog(()->{refreshUi[0].run();refresh();}));
  LinearLayout.LayoutParams subLp=new LinearLayout.LayoutParams(-1,dp(42));subLp.setMargins(dp(4),dp(2),dp(4),dp(4));
  box.addView(biliSessBtn,subLp);

  Button advTuneBtn=button("专业精细调音（卷积 / 10段PEQ / 虚拟低音炮 / 均衡器…）",()->advancedTuningDialog(()->{refreshUi[0].run();refresh();}));
  box.addView(advTuneBtn,new LinearLayout.LayoutParams(-1,dp(42)){{setMargins(dp(4),dp(2),dp(4),dp(4));}});

  Button advPlayBtn=button("USB 高级设置与播放偏好（升频 / 滤波 / 百级音量 / 保活…）",()->advancedPlaybackDialog(()->{refreshUi[0].run();refresh();}));
  box.addView(advPlayBtn,new LinearLayout.LayoutParams(-1,dp(42)){{setMargins(dp(4),dp(2),dp(4),dp(2));}});

  refreshUi[0]=()->{
   int v=UsbExclusive.uacVolume(this);HiFiDsp.Config dc=HiFiDsp.load(this);int activeProf=HiFiDsp.activeProfile(this);
   int activeMode=HiFiDsp.activeMasterMode(this);
   int accent=lastUiAccent!=0?lastUiAccent:0xfff0f0f4;
   int luma=(Color.red(accent)*299+Color.green(accent)*587+Color.blue(accent)*114)/1000;
   if(luma<145)accent=0xfff0f0f4;
   int selText=0xff0a0a0c;
   for(int p=0;p<profBtns.length;p++){
    boolean sel=(p==activeProf);
    profBtns[p].setTextColor(sel?selText:Color.WHITE);
    profBtns[p].setBackground(sel?UiStyle.roundedBg(this,accent,12):UiStyle.roundedStrokeBg(this,UiStyle.SURFACE_SUBTLE,UiStyle.BORDER,0.8f,12));
   }
   boolean ab=HiFiDsp.isAbBypass();
   for(int m=0;m<modeBtns.length;m++){
    if(modeBtns[m]==null)continue;
    boolean sel=!ab && (m==activeMode || (m==0 && dc.isBitPerfectBypass()));
    modeBtns[m].setTextColor(sel?selText:Color.WHITE);
    modeBtns[m].setBackground(sel?UiStyle.roundedBg(this,accent,12):UiStyle.roundedStrokeBg(this,UiStyle.SURFACE_SUBTLE,UiStyle.BORDER,0.8f,12));
   }
   abBtn.setText(ab?"正在听原声 · 点此恢复":"原声 A/B 对比");
   abBtn.setTextColor(ab?selText:Color.WHITE);
   abBtn.setBackground(ab?UiStyle.roundedBg(this,accent,12):UiStyle.roundedStrokeBg(this,UiStyle.SURFACE_SUBTLE,UiStyle.BORDER,0.8f,12));
   modeDesc.setText(masterModeHint(activeMode,dc));

   android.hardware.usb.UsbManager um=(android.hardware.usb.UsbManager)getSystemService(USB_SERVICE);
   android.hardware.usb.UsbDevice dac=UsbDacDriver.findDac(um);
   authBtn.setVisibility(dac!=null && !um.hasPermission(dac)?View.VISIBLE:View.GONE);
   bgBtn.setVisibility(batteryRestricted()?View.VISIBLE:View.GONE);
   boolean showUsbVol=(dac!=null) || UsbExclusive.enabled(this) || (service!=null && service.activeUacSession()!=null);
   volLabel.setVisibility(showUsbVol?View.VISIBLE:View.GONE);
   volBar.setVisibility(showUsbVol?View.VISIBLE:View.GONE);
   volLabel.setText("USB 独占音量  "+UsbExclusive.uacVolumeLabel(v));
   if(!volBar.isPressed() && volBar.getProgress()!=v)volBar.setProgress(v);
   usbRow.setChecked(UsbExclusive.enabled(this));
   nightRow.setChecked(dc.nightLoudness);
   biliSessBtn.setText(BiliClient.hasUserSessdata(this)?"B站无损凭证（SESSDATA）：已启用 · 管理":"配置 B站无损凭证（解锁 24bit/96kHz FLAC）");
   statusInfo.setText(UsbExclusive.compactSummary(this,audio,service==null?null:service.activeUacSession(),service==null?null:service.sourceSpec(),service==null?"":service.engineNote(),service==null?"":service.audioTelemetry())+"\n点此查看完整硬件链路与峰值诊断 ›");
  };
  refreshUi[0].run();
  Runnable liveSync=refreshUi[0]::run;
  final AlertDialog[] dlgRef=new AlertDialog[1];
  final Runnable[] meterTick=new Runnable[1];
  meterTick[0]=()->{
   if(isFinishing() || isDestroyed() || dlgRef[0]==null || !dlgRef[0].isShowing())return;
   statusInfo.setText(UsbExclusive.compactSummary(this,audio,service==null?null:service.activeUacSession(),service==null?null:service.sourceSpec(),service==null?"":service.engineNote(),service==null?"":service.audioTelemetry())+"\n点此查看完整硬件链路与峰值诊断 ›");
   handler.postDelayed(meterTick[0],1000L);
  };
  if(service!=null)service.addListener(liveSync);
  AlertDialog dlg=new AlertDialog.Builder(this).setTitle("Hi-Fi 音质").setView(scroll).setPositiveButton("完成",null).create();
  dlgRef[0]=dlg;
  dlg.setOnDismissListener(d->{handler.removeCallbacks(meterTick[0]);if(service!=null)service.removeListener(liveSync);});
  showStyled(dlg);
  handler.postDelayed(meterTick[0],1000L);
 }
 private void audioDiagnosticsDialog(android.media.AudioManager audio){
  ScrollView scroll=new ScrollView(this);LinearLayout box=new LinearLayout(this);box.setOrientation(LinearLayout.VERTICAL);box.setPadding(dp(16),dp(8),dp(16),dp(8));scroll.addView(box);
  TextView detail=text("",12,0xffd4d4dc);detail.setGravity(Gravity.LEFT);detail.setLineSpacing(0,1.25f);UiStyle.applyTabular(detail);box.addView(detail);
  Runnable fill=()->detail.setText(UsbExclusive.describe(this,audio,service==null?null:service.activeUacSession(),service==null?null:service.sourceSpec(),service==null?"":service.usbStatus(),service==null?"":service.engineNote(),service==null?"":service.sleepTimerSummary(),service==null?"":service.uacKeepAliveNote(),service==null?"":service.lastPauseReason(),service==null?"":service.audioTelemetry()));
  fill.run();
  final AlertDialog[] dRef=new AlertDialog[1];
  final Runnable[] tickDiag=new Runnable[1];
  tickDiag[0]=()->{if(isFinishing()||isDestroyed()||dRef[0]==null||!dRef[0].isShowing())return;fill.run();handler.postDelayed(tickDiag[0],1000L);};
  AlertDialog dlg=new AlertDialog.Builder(this).setTitle("完整硬件链路与实时诊断").setView(scroll).setPositiveButton("关闭",null).create();
  dRef[0]=dlg;dlg.setOnDismissListener(d->handler.removeCallbacks(tickDiag[0]));
  showStyled(dlg);handler.postDelayed(tickDiag[0],1000L);
 }
 private void applyRecommendedTuning(Runnable onUpdated){
  int prof=HiFiDsp.activeProfile(this);
  HiFiDsp.applyMasterMode(this,1);
  boolean outChanged=UsbExclusive.oversampleMode(this)!=UsbExclusive.OVERSAMPLE_2X
   || UsbExclusive.filterMode(this)!=UsbExclusive.FILTER_MIN_PHASE;
  UsbExclusive.setOversampleMode(this,UsbExclusive.OVERSAMPLE_2X);
  UsbExclusive.setFilterMode(this,UsbExclusive.FILTER_MIN_PHASE);
  UsbExclusive.setLoudnessMatch(this,true);
  if(service!=null){if(outChanged)service.outputModeChanged();else service.refreshDsp();}
  if(onUpdated!=null)onUpdated.run();
  toast("已按「"+HiFiDsp.PROFILE_SHORT[prof]+"」一键配好全部推荐项");
 }
 private void applyRecommendedOutput(Runnable onUpdated){
  boolean outChanged=UsbExclusive.oversampleMode(this)!=UsbExclusive.OVERSAMPLE_2X
   || UsbExclusive.filterMode(this)!=UsbExclusive.FILTER_MIN_PHASE;
  UsbExclusive.setOversampleMode(this,UsbExclusive.OVERSAMPLE_2X);
  UsbExclusive.setFilterMode(this,UsbExclusive.FILTER_MIN_PHASE);
  UsbExclusive.setLoudnessMatch(this,true);
  UsbExclusive.setUacHwVolume(this,true);
  UsbExclusive.setIgnoreFocusLoss(this,true);
  UsbExclusive.setPureFocus(this,true);
  UsbExclusive.setBtEnhance(this,true);
  if(service!=null){
   if(outChanged)service.outputModeChanged();
   else{service.refreshUacVolume();service.restoreUnityVolume();service.refreshDsp();}
  }
  if(onUpdated!=null)onUpdated.run();
  toast("已一键配好推荐输出与防打扰设置");
 }
 private void advancedTuningDialog(Runnable onUpdated){
  ScrollView scroll=new ScrollView(this);LinearLayout box=new LinearLayout(this);box.setOrientation(LinearLayout.VERTICAL);box.setPadding(dp(16),dp(8),dp(16),dp(8));scroll.addView(box);
  final Runnable[] sync=new Runnable[1];
  Runnable notify=()->{if(service!=null)service.refreshDsp();sync[0].run();if(onUpdated!=null)onUpdated.run();};

  int accent=lastUiAccent!=0?lastUiAccent:0xfff0f0f4;
  int luma=(Color.red(accent)*299+Color.green(accent)*587+Color.blue(accent)*114)/1000;
  if(luma<145)accent=0xfff0f0f4;
  Button autoTuneBtn=button("一键自动配好（推荐）",()->applyRecommendedTuning(()->{sync[0].run();if(onUpdated!=null)onUpdated.run();}));
  autoTuneBtn.setTextColor(0xff0a0a0c);autoTuneBtn.setTextSize(14);
  autoTuneBtn.setBackground(UiStyle.roundedBg(this,accent,14));
  box.addView(autoTuneBtn,new LinearLayout.LayoutParams(-1,dp(44)){{setMargins(dp(4),dp(2),dp(4),dp(4));}});

  TextView autoHint=text("",12,0xffa1a1aa);autoHint.setGravity(Gravity.LEFT);autoHint.setLineSpacing(0,1.25f);
  autoHint.setPadding(dp(6),dp(0),dp(6),dp(6));box.addView(autoHint);

  LinearLayout quickRow=new LinearLayout(this);
  LinearLayout.LayoutParams qrLp=new LinearLayout.LayoutParams(-1,-2);qrLp.bottomMargin=dp(2);
  box.addView(quickRow,qrLp);
  Button pickStyleBtn=button("换一种听感",()->{
   String[] styles=java.util.Arrays.copyOfRange(HiFiDsp.MASTER_MODE_NAMES,1,HiFiDsp.MASTER_MODE_NAMES.length);
   int cur=HiFiDsp.activeMasterMode(this)-1;
   showStyled(new AlertDialog.Builder(this).setTitle("选择一键听感（自动配好全部参数）")
    .setSingleChoiceItems(styles,cur,(d,w)->{
     HiFiDsp.applyMasterMode(this,w+1);
     d.dismiss();notify.run();
     toast("已切为「"+styles[w]+"」并配好全部参数");
    }).setNegativeButton("取消",null).create());
  });
  Button resetPureBtn=button("恢复纯原声",()->{
   boolean wasOs=UsbExclusive.oversampleMode(this)!=UsbExclusive.OVERSAMPLE_OFF;
   HiFiDsp.resetBitPerfect(this);
   UsbExclusive.setOversampleMode(this,UsbExclusive.OVERSAMPLE_OFF);
   if(service!=null){if(wasOs)service.outputModeChanged();else service.refreshDsp();}
   sync[0].run();if(onUpdated!=null)onUpdated.run();
   toast("已清空全部调音并关闭升频，恢复纯原声");
  });
  addButton(quickRow,pickStyleBtn);addButton(quickRow,resetPureBtn);
  box.addView(hairlineDivider());

  Button mbBtn=button("",()->showStyled(new AlertDialog.Builder(this).setTitle("3 段 LR4 母带重制").setSingleChoiceItems(HiFiDsp.MULTIBAND_NAMES,HiFiDsp.load(this).multiband,(d,w)->{HiFiDsp.save(this,HiFiDsp.load(this).withMultiband(w));d.dismiss();notify.run();}).setNegativeButton("取消",null).create()));
  Button holoBtn=button("",()->showStyled(new AlertDialog.Builder(this).setTitle("全息脱塞声场").setSingleChoiceItems(HiFiDsp.HOLO_NAMES,HiFiDsp.load(this).holographic,(d,w)->{HiFiDsp.save(this,HiFiDsp.load(this).withHolographic(w));d.dismiss();notify.run();}).setNegativeButton("取消",null).create()));
  Button dseeBtn=button("",()->showStyled(new AlertDialog.Builder(this).setTitle("DSEE 极清双倍频泛音重建").setSingleChoiceItems(HiFiDsp.DSEE_NAMES,HiFiDsp.load(this).dseeMode,(d,w)->{HiFiDsp.save(this,HiFiDsp.load(this).withDseeMode(w));d.dismiss();notify.run();}).setNegativeButton("取消",null).create()));
  Button convBtn=button("",()->showStyled(new AlertDialog.Builder(this).setTitle("实时 2x2 分区 FFT 卷积脉冲").setSingleChoiceItems(Convolver.PRESET_NAMES,HiFiDsp.load(this).convolver,(d,w)->{
   if(w==Convolver.PRESET_CUSTOM_IRS && !Convolver.hasCustomIr(this)){
    d.dismiss();pendingIrRefresh=notify;
    startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE),12);
    toast("请选择手机中的 .irs 或 .wav 脉冲文件");return;
   }
   HiFiDsp.save(this,HiFiDsp.load(this).withConvolver(w));d.dismiss();notify.run();
  }).setNegativeButton("取消",null).create()));
  Button irsBtn=button("",()->{pendingIrRefresh=notify;startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE),12);});
  Button clarityBtn=button("",()->showStyled(new AlertDialog.Builder(this).setTitle("瞬态解析「揭纱开窗」").setSingleChoiceItems(HiFiDsp.CLARITY_NAMES,HiFiDsp.load(this).clarity,(d,w)->{HiFiDsp.save(this,HiFiDsp.load(this).withClarity(w));d.dismiss();notify.run();}).setNegativeButton("取消",null).create()));
  Button subBassBtn=button("",()->showStyled(new AlertDialog.Builder(this).setTitle("心理声学「虚拟低音炮」").setSingleChoiceItems(HiFiDsp.SUBBASS_NAMES,HiFiDsp.load(this).subBass,(d,w)->{HiFiDsp.save(this,HiFiDsp.load(this).withSubBass(w));d.dismiss();notify.run();}).setNegativeButton("取消",null).create()));
  Button eqBtn=button("",()->showStyled(new AlertDialog.Builder(this).setTitle("耳机与曲风均衡预设").setSingleChoiceItems(HiFiDsp.EQ_NAMES,HiFiDsp.load(this).eqPreset,(d,w)->{HiFiDsp.save(this,HiFiDsp.load(this).withEqPreset(w));d.dismiss();notify.run();}).setNegativeButton("取消",null).create()));
  Button peqBtn=button("",()->parametricEqDialog(notify));
  Button cfBtn=button("",()->showStyled(new AlertDialog.Builder(this).setTitle("BS2B 耳机自然交叉馈电").setSingleChoiceItems(HiFiDsp.CROSSFEED_NAMES,HiFiDsp.load(this).crossfeed,(d,w)->{HiFiDsp.save(this,HiFiDsp.load(this).withCrossfeed(w));d.dismiss();notify.run();}).setNegativeButton("取消",null).create()));
  Button stageBtn=button("",()->showStyled(new AlertDialog.Builder(this).setTitle("M/S 空间声场").setSingleChoiceItems(HiFiDsp.STAGE3D_NAMES,HiFiDsp.load(this).stage3d,(d,w)->{HiFiDsp.save(this,HiFiDsp.load(this).withStage3d(w));d.dismiss();notify.run();}).setNegativeButton("取消",null).create()));
  Button warmBtn=button("",()->showStyled(new AlertDialog.Builder(this).setTitle("甲类电子管胆味").setSingleChoiceItems(HiFiDsp.WARMTH_NAMES,HiFiDsp.load(this).warmth,(d,w)->{HiFiDsp.save(this,HiFiDsp.load(this).withWarmth(w));d.dismiss();notify.run();}).setNegativeButton("取消",null).create()));

  for(Button b:new Button[]{mbBtn,holoBtn,dseeBtn,convBtn}){box.addView(b,new LinearLayout.LayoutParams(-1,dp(42)){{setMargins(dp(4),dp(2),dp(4),dp(2));}});}
  TextView convMixLabel=text("",13,Color.WHITE);convMixLabel.setGravity(Gravity.LEFT|Gravity.CENTER_VERTICAL);convMixLabel.setPadding(dp(6),dp(2),dp(6),0);UiStyle.applyTabular(convMixLabel);box.addView(convMixLabel);
  SeekBar convMixBar=new SeekBar(this);convMixBar.setMin(20);convMixBar.setMax(100);convMixBar.setProgress(HiFiDsp.load(this).convMix);
  convMixBar.setProgressTintList(ColorStateList.valueOf(Color.WHITE));convMixBar.setThumbTintList(ColorStateList.valueOf(Color.WHITE));
  box.addView(convMixBar,new LinearLayout.LayoutParams(-1,dp(36)));
  for(Button b:new Button[]{irsBtn,clarityBtn,subBassBtn,eqBtn,peqBtn,cfBtn,stageBtn,warmBtn}){box.addView(b,new LinearLayout.LayoutParams(-1,dp(42)){{setMargins(dp(4),dp(2),dp(4),dp(2));}});}

  TextView bassLabel=text("",13,Color.WHITE);bassLabel.setGravity(Gravity.LEFT|Gravity.CENTER_VERTICAL);bassLabel.setPadding(dp(6),dp(4),dp(6),0);UiStyle.applyTabular(bassLabel);box.addView(bassLabel);
  SeekBar bassBar=new SeekBar(this);bassBar.setMin(0);bassBar.setMax(12);bassBar.setProgress(HiFiDsp.load(this).bassDb+6);bassBar.setProgressTintList(ColorStateList.valueOf(Color.WHITE));bassBar.setThumbTintList(ColorStateList.valueOf(Color.WHITE));box.addView(bassBar,new LinearLayout.LayoutParams(-1,dp(36)));
  TextView vocalLabel=text("",13,Color.WHITE);vocalLabel.setGravity(Gravity.LEFT|Gravity.CENTER_VERTICAL);vocalLabel.setPadding(dp(6),dp(2),dp(6),0);UiStyle.applyTabular(vocalLabel);box.addView(vocalLabel);
  SeekBar vocalBar=new SeekBar(this);vocalBar.setMin(0);vocalBar.setMax(12);vocalBar.setProgress(HiFiDsp.load(this).vocalDb+6);vocalBar.setProgressTintList(ColorStateList.valueOf(Color.WHITE));vocalBar.setThumbTintList(ColorStateList.valueOf(Color.WHITE));box.addView(vocalBar,new LinearLayout.LayoutParams(-1,dp(36)));
  TextView deessLabel=text("",13,Color.WHITE);deessLabel.setGravity(Gravity.LEFT|Gravity.CENTER_VERTICAL);deessLabel.setPadding(dp(6),dp(2),dp(6),0);UiStyle.applyTabular(deessLabel);box.addView(deessLabel);
  SeekBar deessBar=new SeekBar(this);deessBar.setMin(0);deessBar.setMax(8);deessBar.setProgress(HiFiDsp.load(this).deessDb+6);deessBar.setProgressTintList(ColorStateList.valueOf(Color.WHITE));deessBar.setThumbTintList(ColorStateList.valueOf(Color.WHITE));box.addView(deessBar,new LinearLayout.LayoutParams(-1,dp(36)));
  TextView airLabel=text("",13,Color.WHITE);airLabel.setGravity(Gravity.LEFT|Gravity.CENTER_VERTICAL);airLabel.setPadding(dp(6),dp(2),dp(6),0);UiStyle.applyTabular(airLabel);box.addView(airLabel);
  SeekBar airBar=new SeekBar(this);airBar.setMin(0);airBar.setMax(12);airBar.setProgress(HiFiDsp.load(this).airDb+6);airBar.setProgressTintList(ColorStateList.valueOf(Color.WHITE));airBar.setThumbTintList(ColorStateList.valueOf(Color.WHITE));box.addView(airBar,new LinearLayout.LayoutParams(-1,dp(36)));
  TextView balLabel=text("",13,Color.WHITE);balLabel.setGravity(Gravity.LEFT|Gravity.CENTER_VERTICAL);balLabel.setPadding(dp(6),dp(2),dp(6),0);UiStyle.applyTabular(balLabel);box.addView(balLabel);
  SeekBar balBar=new SeekBar(this);balBar.setMin(0);balBar.setMax(30);balBar.setProgress(HiFiDsp.load(this).balanceSteps+15);balBar.setProgressTintList(ColorStateList.valueOf(Color.WHITE));balBar.setThumbTintList(ColorStateList.valueOf(Color.WHITE));box.addView(balBar,new LinearLayout.LayoutParams(-1,dp(36)));

  String[] tTitles={
   "智能等响度补偿 + 3ms 前瞻砖墙限幅（防开调音掉音量与破音）",
   "真峰值防削波保护（ISP -1.5 dB 净空）",
   "智能跨曲音量均衡（防切歌忽大忽小）"
  };
  final CheckedTextView[] tRows=new CheckedTextView[tTitles.length];
  for(int i=0;i<tTitles.length;i++){
   final int idx=i;CheckedTextView r=(CheckedTextView)getLayoutInflater().inflate(android.R.layout.simple_list_item_multiple_choice,box,false);
   r.setText(tTitles[i]);r.setTextColor(Color.WHITE);r.setTextSize(13);r.setPadding(dp(8),dp(8),dp(8),dp(8));
   r.setOnClickListener(v->{
    HiFiDsp.Config cur=HiFiDsp.load(this);
    if(idx==0)HiFiDsp.save(this,cur.withLoudnessMakeup(!cur.loudnessMakeup));
    else if(idx==1)HiFiDsp.save(this,cur.withIspProtect(!cur.ispProtect));
    else HiFiDsp.save(this,cur.withLoudnessNorm(!cur.loudnessNorm));
    notify.run();
   });
   tRows[i]=r;box.addView(r);
  }
  convMixBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
   public void onStartTrackingTouch(SeekBar s){}public void onStopTrackingTouch(SeekBar s){notify.run();}
   public void onProgressChanged(SeekBar s,int p,boolean user){if(!user)return;HiFiDsp.save(MainActivity.this,HiFiDsp.load(MainActivity.this).withConvMix(p));convMixLabel.setText("卷积脉冲混合度（干湿比）  "+p+"%");if(service!=null)service.refreshDsp();}
  });
  SeekBar.OnSeekBarChangeListener toneListener=new SeekBar.OnSeekBarChangeListener(){
   public void onStartTrackingTouch(SeekBar s){}public void onStopTrackingTouch(SeekBar s){notify.run();}
   public void onProgressChanged(SeekBar s,int p,boolean user){
    if(!user)return;
    int bDb=bassBar.getProgress()-6,vDb=vocalBar.getProgress()-6,dDb=deessBar.getProgress()-6,aDb=airBar.getProgress()-6,bal=balBar.getProgress()-15;
    HiFiDsp.save(MainActivity.this,HiFiDsp.load(MainActivity.this).withTones(bDb,vDb,dDb,aDb,bal));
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
   HiFiDsp.Config dc=HiFiDsp.load(this);String irName=Convolver.customIrName(this);
   String profName=HiFiDsp.PROFILE_SHORT[HiFiDsp.activeProfile(this)];
   autoHint.setText("看不懂下面这些直接点上面就行：自动按「"+profName+"」配好母带、声场、DSEE 泛音、揭纱、防破音与 2x 最小相位升频（保留左右平衡、深夜补偿与已导入 PEQ）。");
   mbBtn.setText("母带重制："+HiFiDsp.MULTIBAND_NAMES[dc.multiband]);
   holoBtn.setText("全息声场："+HiFiDsp.HOLO_NAMES[dc.holographic]);
   dseeBtn.setText("DSEE泛音："+HiFiDsp.DSEE_NAMES[dc.dseeMode]);
   convBtn.setText("实时卷积："+(dc.convolver==Convolver.PRESET_CUSTOM_IRS && !irName.isEmpty()?("自定义（"+irName+"）"):Convolver.PRESET_NAMES[dc.convolver]));
   int mixVis=dc.convolver>0?View.VISIBLE:View.GONE;convMixLabel.setVisibility(mixVis);convMixBar.setVisibility(mixVis);
   convMixLabel.setText("卷积脉冲混合度（干湿比）  "+dc.convMix+"%");
   if(!convMixBar.isPressed() && convMixBar.getProgress()!=dc.convMix)convMixBar.setProgress(dc.convMix);
   irsBtn.setText(irName.isEmpty()?"导入外部脉冲（.irs / .wav · 兼容蝰蛇）":("更换外部脉冲（"+irName+"）"));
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
  showStyled(new AlertDialog.Builder(this).setTitle("专业精细调音 · "+HiFiDsp.PROFILE_SHORT[HiFiDsp.activeProfile(this)]).setView(scroll).setPositiveButton("完成",null).create());
 }
 private void advancedPlaybackDialog(Runnable onUpdated){
  ScrollView scroll=new ScrollView(this);LinearLayout box=new LinearLayout(this);box.setOrientation(LinearLayout.VERTICAL);box.setPadding(dp(16),dp(8),dp(16),dp(8));scroll.addView(box);
  final Runnable[] sync=new Runnable[1];
  int accent=lastUiAccent!=0?lastUiAccent:0xfff0f0f4;
  int luma=(Color.red(accent)*299+Color.green(accent)*587+Color.blue(accent)*114)/1000;
  if(luma<145)accent=0xfff0f0f4;
  Button autoOutBtn=button("一键推荐输出设置",()->applyRecommendedOutput(()->{sync[0].run();if(onUpdated!=null)onUpdated.run();}));
  autoOutBtn.setTextColor(0xff0a0a0c);autoOutBtn.setTextSize(14);
  autoOutBtn.setBackground(UiStyle.roundedBg(this,accent,14));
  box.addView(autoOutBtn,new LinearLayout.LayoutParams(-1,dp(44)){{setMargins(dp(4),dp(2),dp(4),dp(4));}});
  TextView outHint=text("自动开启 2x 最小相位升频、R128 响度统一、硬件音量直控、后台防抢焦点、纯净焦点与蓝牙增强。",12,0xffa1a1aa);
  outHint.setGravity(Gravity.LEFT);outHint.setLineSpacing(0,1.25f);outHint.setPadding(dp(6),dp(0),dp(6),dp(4));box.addView(outHint);
  box.addView(hairlineDivider());
  Button osBtn=button("",()->showStyled(new AlertDialog.Builder(this).setTitle("整数倍软件升频").setSingleChoiceItems(UsbExclusive.OVERSAMPLE_NAMES,UsbExclusive.oversampleMode(this),(d,w)->{UsbExclusive.setOversampleMode(this,w);if(service!=null)service.outputModeChanged();d.dismiss();sync[0].run();if(onUpdated!=null)onUpdated.run();}).setNegativeButton("取消",null).create()));
  Button fltBtn=button("",()->showStyled(new AlertDialog.Builder(this).setTitle("数字重采样滤波器").setSingleChoiceItems(UsbExclusive.FILTER_NAMES,UsbExclusive.filterMode(this),(d,w)->{UsbExclusive.setFilterMode(this,w);if(service!=null && UsbExclusive.oversampleMode(this)>0)service.outputModeChanged();d.dismiss();sync[0].run();if(onUpdated!=null)onUpdated.run();}).setNegativeButton("取消",null).create()));
  Button cacheBtn=button("",()->{
   int curMb=AudioDiskCache.limitMb(this),sel=2;
   for(int i=0;i<AudioDiskCache.LIMIT_MB_OPTIONS.length;i++)if(AudioDiskCache.LIMIT_MB_OPTIONS[i]==curMb){sel=i;break;}
   showStyled(new AlertDialog.Builder(this).setTitle("自动离线听歌缓存（地铁/无网秒开）")
    .setSingleChoiceItems(AudioDiskCache.LIMIT_LABELS,sel,(d,w)->{
     AudioDiskCache.setLimitMb(this,AudioDiskCache.LIMIT_MB_OPTIONS[w]);
     d.dismiss();sync[0].run();if(onUpdated!=null)onUpdated.run();
     toast(AudioDiskCache.LIMIT_MB_OPTIONS[w]==0?"已关闭并清空离线缓存":"离线缓存上限已设为 "+AudioDiskCache.LIMIT_MB_OPTIONS[w]+" MB");
    })
    .setNeutralButton("立即清空缓存",(d,w)->{AudioDiskCache.clearAll(this);sync[0].run();if(onUpdated!=null)onUpdated.run();toast("已清空离线歌曲缓存");})
    .setNegativeButton("取消",null).create());
  });
  Button bgBtn=button("打开系统应用耗电设置（确认开启后台高耗电）",this::openAppBatterySettings);
  for(Button b:new Button[]{osBtn,fltBtn,cacheBtn,bgBtn}){box.addView(b,new LinearLayout.LayoutParams(-1,dp(42)){{setMargins(dp(4),dp(2),dp(4),dp(4));}});}

  String[] pTitles={
   "EBU R128 跨曲自动响度统一（不同歌曲音量齐平，纯直通自动旁路）",
   "USB 硬件音量直控（DAC 芯片级衰减，保持满幅位深）",
   "超精细音量键（0.5 dB/格 · 100 级，高敏入耳塞防跳响）",
   "智能跳过曲首 / 曲尾长静音（盲听零冷场）",
   "插上耳机 / 小尾巴自动续播（免亮屏盲听）",
   "后台防抢焦点（切微信/其他应用不自动暂停）",
   "纯净音频焦点（收到消息提示音不压低音量）",
   "蓝牙耳机智能音质增强（连蓝牙自动生效）"
  };
  final CheckedTextView[] pRows=new CheckedTextView[pTitles.length];
  for(int i=0;i<pTitles.length;i++){
   final int idx=i;CheckedTextView r=(CheckedTextView)getLayoutInflater().inflate(android.R.layout.simple_list_item_multiple_choice,box,false);
   r.setText(pTitles[i]);r.setTextColor(Color.WHITE);r.setTextSize(13);r.setPadding(dp(8),dp(8),dp(8),dp(8));
   r.setOnClickListener(v->{
    if(idx==0){UsbExclusive.setLoudnessMatch(this,!UsbExclusive.loudnessMatch(this));if(service!=null)service.refreshDsp();}
    else if(idx==1){boolean n=!UsbExclusive.uacHwVolume(this);UsbExclusive.setUacHwVolume(this,n);if(service!=null)service.refreshUacVolume();}
    else if(idx==2){boolean n=!UsbExclusive.uacUltraFineVol(this);UsbExclusive.setUacUltraFineVol(this,n);if(service!=null)service.rebuildVolumeRouting();}
    else if(idx==3){UsbExclusive.setSkipSilence(this,!UsbExclusive.skipSilence(this));}
    else if(idx==4){UsbExclusive.setAutoResumeOnPlug(this,!UsbExclusive.autoResumeOnPlug(this));}
    else if(idx==5){UsbExclusive.setIgnoreFocusLoss(this,!UsbExclusive.ignoreFocusLoss(this));}
    else if(idx==6){boolean n=!UsbExclusive.pureFocus(this);UsbExclusive.setPureFocus(this,n);if(n && service!=null)service.restoreUnityVolume();}
    else{UsbExclusive.setBtEnhance(this,!UsbExclusive.btEnhance(this));if(service!=null)service.refreshDsp();}
    sync[0].run();if(onUpdated!=null)onUpdated.run();
   });
   pRows[i]=r;box.addView(r);
  }
  sync[0]=()->{
   osBtn.setText("整数升频："+UsbExclusive.OVERSAMPLE_NAMES[UsbExclusive.oversampleMode(this)]);
   fltBtn.setText("数字滤波："+UsbExclusive.FILTER_NAMES[UsbExclusive.filterMode(this)]);
   cacheBtn.setText(AudioDiskCache.summary(this));
   pRows[0].setChecked(UsbExclusive.loudnessMatch(this));
   pRows[1].setChecked(UsbExclusive.uacHwVolume(this));
   pRows[2].setChecked(UsbExclusive.uacUltraFineVol(this));
   pRows[3].setChecked(UsbExclusive.skipSilence(this));
   pRows[4].setChecked(UsbExclusive.autoResumeOnPlug(this));
   pRows[5].setChecked(UsbExclusive.ignoreFocusLoss(this));
   pRows[6].setChecked(UsbExclusive.pureFocus(this));
   pRows[7].setChecked(UsbExclusive.btEnhance(this));
  };
  sync[0].run();
  showStyled(new AlertDialog.Builder(this).setTitle("USB 高级设置与播放偏好").setView(scroll).setPositiveButton("完成",null).create());
 }
 private void biliSessdataDialog(Runnable onUpdated){
  ScrollView scroll=new ScrollView(this);
  LinearLayout box=new LinearLayout(this);box.setOrientation(LinearLayout.VERTICAL);box.setPadding(dp(16),dp(8),dp(16),dp(8));
  scroll.addView(box);
  TextView guide=text("填入你自己的 B站 Cookie 中的 SESSDATA（有大会员的账号可解锁 B站 24bit/96kHz 真 Hi-Res 无损 FLAC 音轨）。\n凭证仅通过系统 Keystore 加密保存在本机，绝不上传或备份。",12,0xffd4d4dc);
  guide.setGravity(Gravity.LEFT);guide.setLineSpacing(0,1.25f);
  guide.setBackground(UiStyle.roundedStrokeBg(this,UiStyle.SURFACE_SUBTLE,UiStyle.BORDER,0.8f,10));
  guide.setPadding(dp(10),dp(8),dp(10),dp(8));
  LinearLayout.LayoutParams gLp=new LinearLayout.LayoutParams(-1,-2);gLp.bottomMargin=dp(8);box.addView(guide,gLp);

  EditText sessIn=new EditText(this);sessIn.setTextSize(12);sessIn.setMinLines(3);sessIn.setMaxLines(6);sessIn.setGravity(Gravity.TOP);
  sessIn.setHint("直接粘贴 SESSDATA 值，或整段 Cookie（会自动提取 SESSDATA）");
  UiStyle.styleInput(this,sessIn);
  box.addView(sessIn,new LinearLayout.LayoutParams(-1,-2));

  LinearLayout tools=new LinearLayout(this);
  addButton(tools,button("粘贴剪贴板",()->{
   try{
    ClipboardManager cb=(ClipboardManager)getSystemService(CLIPBOARD_SERVICE);
    ClipData clip=cb==null?null:cb.getPrimaryClip();
    if(clip!=null && clip.getItemCount()>0){CharSequence t=clip.getItemAt(0).coerceToText(this);if(t!=null)sessIn.setText(t);}
    else toast("剪贴板为空");
   }catch(Exception e){toast("请长按输入框粘贴");}
  }));
  box.addView(tools);

  AlertDialog dlg=new AlertDialog.Builder(this)
   .setTitle("B站 Hi-Res 无损凭证")
   .setView(scroll)
   .setPositiveButton("加密保存",null)
   .setNeutralButton("清除凭证",(d,w)->{BiliClient.setUserSessdata(this,"");if(onUpdated!=null)onUpdated.run();toast("已清除本地 B站无损凭证");})
   .setNegativeButton("取消",null).create();
  dlg.setOnShowListener(x->dlg.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener(v->{
   String clean=BiliClient.normalizeSessdata(sessIn.getText().toString());
   if(clean.length()<8){sessIn.setError("未识别出有效的 SESSDATA");return;}
   BiliClient.setUserSessdata(this,clean);
   if(onUpdated!=null)onUpdated.run();
   dlg.dismiss();
   toast("已本机加密保存 SESSDATA，下一首或重播 B站曲目即优先拉取无损 FLAC");
  }));
  showStyled(dlg);
 }
 private void parametricEqDialog(Runnable onUpdated){
  ParametricEq current=ParametricEq.load(this);
  ScrollView scroll=new ScrollView(this);
  LinearLayout box=new LinearLayout(this);box.setOrientation(LinearLayout.VERTICAL);box.setPadding(dp(16),dp(8),dp(16),dp(8));
  scroll.addView(box);

  TextView guide=text("支持粘贴 AutoEQ / Squiglink / EqualizerAPO 标准 10 段 PEQ 参数（PK / LSC / HSC + Preamp），会绑定到当前耳机档位「"+HiFiDsp.PROFILE_NAMES[HiFiDsp.activeProfile(this)]+"」。",12,0xffd4d4dc);
  guide.setGravity(Gravity.LEFT);guide.setLineSpacing(0,1.25f);
  guide.setBackground(UiStyle.roundedStrokeBg(this,UiStyle.SURFACE_SUBTLE,UiStyle.BORDER,0.8f,10));
  guide.setPadding(dp(10),dp(8),dp(10),dp(8));
  LinearLayout.LayoutParams gLp=new LinearLayout.LayoutParams(-1,-2);gLp.bottomMargin=dp(8);box.addView(guide,gLp);

  EditText nameIn=new EditText(this);nameIn.setSingleLine(true);nameIn.setTextSize(13);
  nameIn.setHint("曲线名称（如 IE 200 Harman）");
  nameIn.setText(current.name);
  UiStyle.styleInput(this,nameIn);
  LinearLayout.LayoutParams nLp=new LinearLayout.LayoutParams(-1,-2);nLp.bottomMargin=dp(6);box.addView(nameIn,nLp);

  EditText textIn=new EditText(this);textIn.setTextSize(11.5f);textIn.setMinLines(6);textIn.setMaxLines(12);textIn.setGravity(Gravity.TOP);
  textIn.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE);
  textIn.setHint("Preamp: -3.8 dB\nFilter 1: ON LSC Fc 55 Hz Gain 3.2 dB Q 0.71\nFilter 2: ON PK Fc 7650 Hz Gain -4.2 dB Q 3.80");
  textIn.setText(current.toText());
  UiStyle.styleInput(this,textIn);
  box.addView(textIn,new LinearLayout.LayoutParams(-1,-2));

  LinearLayout tools=new LinearLayout(this);
  addButton(tools,button("粘贴剪贴板",()->{
   try{
    ClipboardManager cb=(ClipboardManager)getSystemService(CLIPBOARD_SERVICE);
    ClipData clip=cb==null?null:cb.getPrimaryClip();
    if(clip!=null && clip.getItemCount()>0){CharSequence t=clip.getItemAt(0).coerceToText(this);if(t!=null)textIn.setText(t);}
    else toast("剪贴板为空");
   }catch(Exception e){toast("请长按输入框粘贴");}
  }));
  addButton(tools,button("内置专业曲线",()->{
   showStyled(new AlertDialog.Builder(this).setTitle("一键填入实测 AutoEQ 曲线").setItems(ParametricEq.CURATED_NAMES,(d,w)->{
    nameIn.setText(ParametricEq.CURATED_NAMES[w].split("（",2)[0]);
    textIn.setText(ParametricEq.CURATED_TEXTS[w]);
   }).setNegativeButton("取消",null).create());
  }));
  box.addView(tools);

  AlertDialog dlg=new AlertDialog.Builder(this)
   .setTitle("10 段自定义 PEQ / AutoEQ")
   .setView(scroll)
   .setPositiveButton("应用并保存",null)
   .setNeutralButton("清除 PEQ",(d,w)->{ParametricEq.clear(this);if(onUpdated!=null)onUpdated.run();toast("已清除当前耳机的自定义 PEQ");})
   .setNegativeButton("取消",null).create();
  dlg.setOnShowListener(x->dlg.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener(v->{
   String raw=textIn.getText().toString().trim();
   if(raw.isEmpty()){ParametricEq.clear(this);if(onUpdated!=null)onUpdated.run();dlg.dismiss();toast("已清除自定义 PEQ");return;}
   ParametricEq parsed=ParametricEq.parseAutoEqText(raw,nameIn.getText().toString().trim());
   if(parsed.isEmpty()){textIn.setError("未识别出有效频段，请按 Filter 1: ON PK Fc 1000 Hz Gain 2.0 dB Q 1.4 格式填写");return;}
   ParametricEq.save(this,parsed);
   if(onUpdated!=null)onUpdated.run();
   dlg.dismiss();
   toast("已实时应用 "+parsed.bands.size()+" 段 64-bit PEQ（净空 "+String.format(Locale.US,"%+.1f dB",parsed.preampDb)+"）");
  }));
  showStyled(dlg);
 }
 private void analysisInfo(){
  String pauseNote=(service!=null && !service.lastPauseReason().isEmpty())?("\n最近暂停记录："+service.lastPauseReason()):"";
  showStyled(new AlertDialog.Builder(this).setTitle("音频分析与诊断").setMessage("双击特效进入纯特效横屏，再双击或返回退出。系统音量为零仍可显示节奏。\n"+(service==null?"等待播放":service.analysisStatus())+pauseNote).setPositiveButton("重新分析",(a,b)->pulse.retry()).setNegativeButton("关闭",null).create());
 }
 private void flushVisualSettings(){handler.removeCallbacks(saveVisual);saveVisual.run();handler.removeCallbacks(saveCover);saveCover.run();}
 private void showVisualSettings(){
  if(isFinishing() || isDestroyed())return;flushVisualSettings();if(coverSettingsOpen())closeCoverSettings();visualSettings=VisualSettings.load(this);
  if(visualPanel==null){
   visualPanel=new LinearLayout(this);visualPanel.setOrientation(LinearLayout.VERTICAL);root.addView(visualPanel);
   TextView hint=text("视觉调节 · 100% 为默认效果",12,0xffaaaaaa);hint.setPadding(0,dp(4),0,dp(6));visualPanel.addView(hint);
   ScrollView scroll=new ScrollView(this);scroll.setFillViewport(false);visualPanel.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));LinearLayout sliders=new LinearLayout(this);sliders.setOrientation(LinearLayout.VERTICAL);scroll.addView(sliders);
   addVisualSlider(sliders,0,VisualSettings.CIRCLE_MIN,VisualSettings.CIRCLE_MAX);
   addVisualSlider(sliders,1,VisualSettings.MOTION_MIN,VisualSettings.MOTION_MAX);
   addVisualSlider(sliders,2,VisualSettings.BARS_MIN,VisualSettings.BARS_MAX);
   LinearLayout actions=new LinearLayout(this);visualPanel.addView(actions);
   visualPlay=button("播放",()->{if(service!=null){if(service.tracks.isEmpty())toast("先导入歌曲，再调节动态效果");else service.toggle();}refresh();});addButton(actions,visualPlay);
   addButton(actions,button("恢复默认",()->{visualSettings=VisualSettings.DEFAULT;syncVisualSliders();visualDirty=true;flushVisualSettings();}));
   addButton(actions,button("完成",this::closeVisualSettings));
  }
  int height=Math.min(dp(330),Math.max(dp(150),root.getHeight()/2));visualPanel.setLayoutParams(new LinearLayout.LayoutParams(-1,height));
  syncVisualSliders();playbackPanel.setVisibility(View.GONE);visualPanel.setVisibility(View.VISIBLE);refresh();
 }
 private void addVisualSlider(LinearLayout parent,int index,int min,int max){
  TextView label=text("",13,Color.WHITE);label.setGravity(Gravity.LEFT|Gravity.CENTER_VERTICAL);label.setPadding(dp(8),dp(2),0,0);parent.addView(label);visualLabels[index]=label;
  SeekBar slider=new SeekBar(this);slider.setMin(min);slider.setMax(max);slider.setProgress(100);slider.setKeyProgressIncrement(5);slider.setProgressTintList(ColorStateList.valueOf(Color.WHITE));slider.setThumbTintList(ColorStateList.valueOf(Color.WHITE));parent.addView(slider,new LinearLayout.LayoutParams(-1,dp(48)));visualSliders[index]=slider;
  slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){public void onStartTrackingTouch(SeekBar bar){}public void onStopTrackingTouch(SeekBar bar){flushVisualSettings();}public void onProgressChanged(SeekBar bar,int value,boolean user){if(!user)return;visualSettings=new VisualSettings(visualSliders[0].getProgress(),visualSliders[1].getProgress(),visualSliders[2].getProgress());updateVisualLabels();pulse.setVisualSettings(visualSettings);visualDirty=true;handler.removeCallbacks(saveVisual);handler.postDelayed(saveVisual,250);}});
 }
 private void updateVisualLabels(){String[] names={"圆圈大小","跳动幅度（圆圈 / 波形）","频谱条高度"};int[] values={visualSettings.circle,visualSettings.motion,visualSettings.bars};for(int i=0;i<3;i++){visualLabels[i].setText(names[i]+"  "+values[i]+"%");visualSliders[i].setContentDescription(names[i]+"，"+values[i]+"%");}}
 private void syncVisualSliders(){visualSliders[0].setProgress(visualSettings.circle);visualSliders[1].setProgress(visualSettings.motion);visualSliders[2].setProgress(visualSettings.bars);updateVisualLabels();pulse.setVisualSettings(visualSettings);}
 private boolean visualSettingsOpen(){return visualPanel!=null && visualPanel.getVisibility()==View.VISIBLE;}
 private void closeVisualSettings(){flushVisualSettings();if(visualPanel!=null)visualPanel.setVisibility(View.GONE);playbackPanel.setVisibility(View.VISIBLE);}
 private void showCoverSettings(){
  if(isFinishing() || isDestroyed())return;flushVisualSettings();if(visualSettingsOpen())closeVisualSettings();coverSettings=CoverArt.Settings.load(this);
  if(coverPanel==null){
   coverPanel=new LinearLayout(this);coverPanel.setOrientation(LinearLayout.VERTICAL);root.addView(coverPanel);
   TextView hint=text("封面与背景调节 · 实时生效，随时恢复纯黑",12,0xffaaaaaa);hint.setPadding(0,dp(4),0,dp(6));coverPanel.addView(hint);
   ScrollView scroll=new ScrollView(this);scroll.setFillViewport(false);coverPanel.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
   LinearLayout box=new LinearLayout(this);box.setOrientation(LinearLayout.VERTICAL);scroll.addView(box);
   coverModeBtn=button("",()->{
    showStyled(new AlertDialog.Builder(this).setTitle("选择封面显示模式").setSingleChoiceItems(CoverArt.MODE_NAMES,coverSettings.mode,(d,w)->{
     coverSettings=new CoverArt.Settings(w,coverSettings.opacity,coverSettings.blur,coverSettings.discSize,coverSettings.notificationArt,coverSettings.dynamicColor);
     coverDirty=true;syncCoverControls();flushVisualSettings();d.dismiss();
    }).setNegativeButton("取消",null).create());
   });
   LinearLayout.LayoutParams mLp=new LinearLayout.LayoutParams(-1,dp(42));mLp.setMargins(dp(4),dp(2),dp(4),dp(6));box.addView(coverModeBtn,mLp);
   addCoverSlider(box,0,0,90);
   addCoverSlider(box,1,0,100);
   addCoverSlider(box,2,55,100);
   LinearLayout toggles=new LinearLayout(this);box.addView(toggles);
   coverNotifBtn=button("",()->{
    coverSettings=new CoverArt.Settings(coverSettings.mode,coverSettings.opacity,coverSettings.blur,coverSettings.discSize,!coverSettings.notificationArt,coverSettings.dynamicColor);
    coverDirty=true;syncCoverControls();flushVisualSettings();
   });
   coverColorBtn=button("",()->{
    coverSettings=new CoverArt.Settings(coverSettings.mode,coverSettings.opacity,coverSettings.blur,coverSettings.discSize,coverSettings.notificationArt,!coverSettings.dynamicColor);
    coverDirty=true;syncCoverControls();flushVisualSettings();
   });
   addButton(toggles,coverNotifBtn);addButton(toggles,coverColorBtn);
   LinearLayout actions=new LinearLayout(this);coverPanel.addView(actions);
   coverPlay=button("播放",()->{if(service!=null){if(service.tracks.isEmpty())toast("先播一首歌，可实时看到封面变化");else service.toggle();}refresh();});addButton(actions,coverPlay);
   addButton(actions,button("恢复默认",()->{coverSettings=CoverArt.Settings.DEFAULT;coverDirty=true;syncCoverControls();flushVisualSettings();}));
   addButton(actions,button("完成",this::closeCoverSettings));
  }
  int height=Math.min(dp(360),Math.max(dp(190),root.getHeight()/2));coverPanel.setLayoutParams(new LinearLayout.LayoutParams(-1,height));
  syncCoverControls();playbackPanel.setVisibility(View.GONE);coverPanel.setVisibility(View.VISIBLE);refresh();
 }
 private void addCoverSlider(LinearLayout parent,int index,int min,int max){
  TextView label=text("",13,Color.WHITE);label.setGravity(Gravity.LEFT|Gravity.CENTER_VERTICAL);label.setPadding(dp(8),dp(2),0,0);parent.addView(label);coverLabels[index]=label;
  SeekBar slider=new SeekBar(this);slider.setMin(min);slider.setMax(max);slider.setProgress(min);slider.setProgressTintList(ColorStateList.valueOf(Color.WHITE));slider.setThumbTintList(ColorStateList.valueOf(Color.WHITE));parent.addView(slider,new LinearLayout.LayoutParams(-1,dp(42)));coverSliders[index]=slider;
  slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
   public void onStartTrackingTouch(SeekBar bar){}
   public void onStopTrackingTouch(SeekBar bar){flushVisualSettings();}
   public void onProgressChanged(SeekBar bar,int value,boolean user){
    if(!user)return;
    coverSettings=new CoverArt.Settings(coverSettings.mode,coverSliders[0].getProgress(),coverSliders[1].getProgress(),coverSliders[2].getProgress(),coverSettings.notificationArt,coverSettings.dynamicColor);
    updateCoverLabels();applyCoverVisuals();coverDirty=true;handler.removeCallbacks(saveCover);handler.postDelayed(saveCover,200);
   }
  });
 }
 private void updateCoverLabels(){
  coverModeBtn.setText("封面模式："+CoverArt.MODE_NAMES[coverSettings.mode]);
  coverLabels[0].setText("背景封面透明度  "+coverSettings.opacity+"%");
  coverLabels[1].setText("背景模糊柔和度  "+coverSettings.blur+"%");
  coverLabels[2].setText("中心唱片尺寸  "+coverSettings.discSize+"%");
  int discVis=coverSettings.showsDisc()?View.VISIBLE:View.GONE;
  coverLabels[2].setVisibility(discVis);coverSliders[2].setVisibility(discVis);
  coverNotifBtn.setText("通知栏封面："+(coverSettings.notificationArt?"开":"关"));
  coverColorBtn.setText("封面取色："+(coverSettings.dynamicColor?"开":"关"));
 }
 private void syncCoverControls(){
  coverSliders[0].setProgress(coverSettings.opacity);
  coverSliders[1].setProgress(coverSettings.blur);
  coverSliders[2].setProgress(coverSettings.discSize);
  updateCoverLabels();applyCoverVisuals();
 }
 private boolean coverSettingsOpen(){return coverPanel!=null && coverPanel.getVisibility()==View.VISIBLE;}
 private void closeCoverSettings(){flushVisualSettings();if(coverPanel!=null)coverPanel.setVisibility(View.GONE);playbackPanel.setVisibility(View.VISIBLE);}
 public void onBackPressed(){if(visualSettingsOpen())closeVisualSettings();else if(coverSettingsOpen())closeCoverSettings();else super.onBackPressed();}
 protected void onSaveInstanceState(Bundle state){flushVisualSettings();state.putBoolean("visualAdjusting",visualSettingsOpen());state.putBoolean("coverAdjusting",coverSettingsOpen());super.onSaveInstanceState(state);}
 private void download(PlayerService.Track track){if(Build.VERSION.SDK_INT<29 && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)!=PackageManager.PERMISSION_GRANTED){pendingDownload=track;requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE},12);return;}TrackDownloads.start(this,track);}
 private void applyTheme(){
  ThemePack pack=ThemePack.active(this);screen.setBackgroundColor(pack==null?0xff080808:pack.backgroundColor);
  if(pack!=null)try{android.graphics.drawable.Drawable wallpaper=pack.background();if(wallpaper!=null)screen.setBackground(new android.graphics.drawable.LayerDrawable(new android.graphics.drawable.Drawable[]{new android.graphics.drawable.ColorDrawable(pack.backgroundColor),wallpaper}));}catch(Exception e){toast("壁纸读取失败，已使用主题底色");}
  applyCoverVisuals();
 }
 private void applyCoverVisuals(){
  CoverArt.Settings cs=coverSettingsOpen() && coverSettings!=null?coverSettings:CoverArt.Settings.load(this);
  CoverArt.Result cov=service==null?null:service.currentCover();
  ThemePack pack=ThemePack.active(this);
  int baseAccent=pack==null?0xffeeeeee:pack.accent;
  int nextAccent=(cs.dynamicColor && cov!=null)?cov.accentColor:baseAccent;
  if(pulse.accent!=nextAccent){pulse.accent=nextAccent;pulse.invalidate();}
  applyAccentUi(nextAccent);
  pulse.setCoverArt(cov==null?null:cov.square,cs.showsDisc() && cov!=null,cs.discSize);
  if(coverBackdrop!=null && coverScrim!=null){
   if(cs.showsBackdrop() && cov!=null && cov.square!=null && !cov.square.isRecycled()){
    final android.graphics.Bitmap src=cov.square;
    final int blur=cs.blur;
    coverBackdrop.setAlpha(cs.opacity/100f);
    if(lastBackdropSource==src && lastBackdropBlur==blur && renderedBackdrop!=null && !renderedBackdrop.isRecycled()){
     coverBackdrop.setImageBitmap(renderedBackdrop);
     if(coverBackdrop.getVisibility()!=View.VISIBLE)coverBackdrop.setVisibility(View.VISIBLE);
     if(coverScrim.getVisibility()!=View.VISIBLE)coverScrim.setVisibility(View.VISIBLE);
    }else{
     final int gen=++backdropGen;
     if(pendingBlurTask!=null)handler.removeCallbacks(pendingBlurTask);
     Runnable runBlur=()->blurPool.execute(()->{
      if(gen!=backdropGen)return;
      final android.graphics.Bitmap out=CoverArt.makeAmbientBackdrop(src,blur);
      handler.post(()->{
       if(gen!=backdropGen || isFinishing() || isDestroyed())return;
       lastBackdropSource=src;lastBackdropBlur=blur;renderedBackdrop=out;
       if(out!=null && !out.isRecycled()){
        coverBackdrop.setImageBitmap(out);
        if(coverBackdrop.getVisibility()!=View.VISIBLE)coverBackdrop.setVisibility(View.VISIBLE);
        if(coverScrim.getVisibility()!=View.VISIBLE)coverScrim.setVisibility(View.VISIBLE);
       }
      });
     });
     pendingBlurTask=runBlur;
     handler.postDelayed(runBlur,coverSettingsOpen()?35L:0L);
    }
   }else{
    backdropGen++;
    if(pendingBlurTask!=null){handler.removeCallbacks(pendingBlurTask);pendingBlurTask=null;}
    if(coverBackdrop.getVisibility()!=View.GONE)coverBackdrop.setVisibility(View.GONE);
    if(coverScrim.getVisibility()!=View.GONE)coverScrim.setVisibility(View.GONE);
   }
  }
 }
 private void extensions(){
  ThemePack active=ThemePack.active(this);String[] options={"封面与背景调节（自由调效）","粘贴主题代码","复制当前主题代码","管理主题 · 右划删除","恢复默认主题"};
  showStyled(new AlertDialog.Builder(this).setTitle("主题 · "+(active==null?"默认":active.name)).setItems(options,(d,n)->{if(n==0)showCoverSettings();else if(n==1)pasteTheme();else if(n==2)copyTheme();else if(n==3)manageThemes();else{ThemePack.select(this,null);applyTheme();}}).setNegativeButton("关闭",null).create());
 }
 private void manageThemes(){
  LinearLayout box=new LinearLayout(this);box.setOrientation(1);box.setPadding(dp(16),0,dp(16),dp(8));TextView hint=text("点击切换 · 向右划出删除按钮",12,0xffaaaaaa);hint.setPadding(0,dp(8),0,dp(8));box.addView(hint);
  Button defaultTheme=button("使用默认主题",()->{});box.addView(defaultTheme,new LinearLayout.LayoutParams(-1,dp(44)));
  FrameLayout results=new FrameLayout(this);box.addView(results,new LinearLayout.LayoutParams(-1,Math.max(dp(140),Math.min(dp(360),getResources().getDisplayMetrics().heightPixels/2))));ListView list=new ListView(this);results.addView(list,new FrameLayout.LayoutParams(-1,-1));TextView empty=text("还没有保存主题",14,0xffaaaaaa);results.addView(empty,new FrameLayout.LayoutParams(-1,-1));list.setEmptyView(empty);
  ArrayList<ThemePack> packs=ThemePack.list(this);final SwipeTrackRow[] open=new SwipeTrackRow[1];final BaseAdapter[] adapter=new BaseAdapter[1];Runnable reload=()->{if(open[0]!=null){open[0].close();open[0]=null;}packs.clear();packs.addAll(ThemePack.list(this));adapter[0].notifyDataSetChanged();};
  adapter[0]=new BaseAdapter(){public int getCount(){return packs.size();}public Object getItem(int n){return packs.get(n);}public long getItemId(int n){return n;}
   public View getView(int n,View reused,ViewGroup parent){ThemePack pack=packs.get(n);String current=getSharedPreferences("extensions",0).getString("active","");boolean selected=pack.directory.getName().equals(current);
    Runnable select=()->{ThemePack.select(MainActivity.this,pack);applyTheme();reload.run();};
    Runnable remove=()->{try{if(pack.directory.getName().equals(getSharedPreferences("extensions",0).getString("active",""))){ThemePack.select(MainActivity.this,null);applyTheme();}ThemePack.remove(MainActivity.this,pack);toast("已删除："+pack.name);}catch(Exception e){toast(e.getMessage());}reload.run();};
    SwipeTrackRow.RevealListener reveal=row->{if(open[0]!=null && open[0]!=row)open[0].close();open[0]=row;};
    if(reused instanceof SwipeTrackRow){SwipeTrackRow row=(SwipeTrackRow)reused;row.bind((selected?"✓  ":"")+pack.name,"静态主题",false,"删除",select,null,remove,null,reveal,null);return row;}
    return new SwipeTrackRow(MainActivity.this,(selected?"✓  ":"")+pack.name,"静态主题",false,"删除",select,null,remove,null,reveal);
   }
  };list.setAdapter(adapter[0]);defaultTheme.setOnClickListener(v->{ThemePack.select(this,null);applyTheme();reload.run();toast("已切换默认主题");});AlertDialog dialog=new AlertDialog.Builder(this).setTitle("管理主题").setView(box).setNegativeButton("关闭",null).create();dialog.setOnDismissListener(d->{if(open[0]!=null)open[0].close();});showStyled(dialog);
 }

 private void pasteTheme(){
  LinearLayout box=new LinearLayout(this);box.setOrientation(1);box.setPadding(dp(16),0,dp(16),dp(8));
  EditText input=new EditText(this);input.setHint("在这里粘贴主题代码");input.setTextSize(12);input.setMinLines(5);input.setMaxLines(10);input.setGravity(Gravity.TOP);input.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE|android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);input.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(ThemeText.MAX_BYTES+1)});UiStyle.styleInput(this,input);input.setTypeface(Typeface.MONOSPACE);box.addView(input,new LinearLayout.LayoutParams(-1,-2));
  LinearLayout actions=new LinearLayout(this);box.addView(actions,inputMarginLp());addButton(actions,button("粘贴",()->{try{ClipboardManager clipboard=(ClipboardManager)getSystemService(CLIPBOARD_SERVICE);ClipData clip=clipboard.getPrimaryClip();if(clip==null || clip.getItemCount()==0){toast("剪贴板没有主题代码");return;}CharSequence value=clip.getItemAt(0).coerceToText(this);if(value==null || value.length()>ThemeText.MAX_BYTES){toast("主题代码最多 512 KB，请精简代码或压缩内嵌图片");return;}input.setText(value);}catch(Exception e){toast("无法读取剪贴板，也可以长按输入框粘贴");}}));addButton(actions,button("填入示例",()->{if(input.length()==0)input.setText(ThemeText.example());else showStyled(new AlertDialog.Builder(this).setMessage("用示例替换当前输入？").setPositiveButton("替换",(d,n)->input.setText(ThemeText.example())).setNegativeButton("取消",null).create());}));
  AlertDialog dialog=new AlertDialog.Builder(this).setTitle("粘贴主题代码").setMessage("支持静态配色和壁纸，保存后直接应用。").setView(box).setPositiveButton("保存并应用",null).setNegativeButton("取消",null).create();
  themeInputDialog=dialog;dialog.setOnDismissListener(d->{if(themeInputDialog==dialog)themeInputDialog=null;});
  dialog.setOnShowListener(d->dialog.getButton(-1).setOnClickListener(v->{String code=input.getText().toString().trim();if(code.isEmpty()){input.setError("先粘贴主题代码或填入示例");return;}importThemeCode(code);}));showStyled(dialog);
 }
 private void importThemeCode(String code){
  ProgressDialog progress=showProgress("正在保存主题…",false);themes.execute(()->{try{
   ThemePack pack=ThemeText.install(code,ThemePack.root(this));handler.post(()->{if(isFinishing() || isDestroyed())return;dismissProgress(progress);ThemePack.select(this,pack);applyTheme();if(themeInputDialog!=null)themeInputDialog.dismiss();toast("已保存并应用："+pack.name);});
  }catch(Exception e){handler.post(()->{if(isFinishing() || isDestroyed())return;dismissProgress(progress);showStyled(new AlertDialog.Builder(this).setTitle("主题未导入").setMessage(e.getMessage()==null?"请粘贴有效的静态主题代码":e.getMessage()).setPositiveButton("知道了",null).create());});}});
 }

 private void copyTheme(){
  ThemePack current=ThemePack.active(this);themes.execute(()->{try{String code=ThemeText.encode(current);handler.post(()->{if(isFinishing() || isDestroyed())return;try{((ClipboardManager)getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("G music 主题",code));toast("主题代码已复制，可粘贴分享或重新导入");}catch(Exception e){toast("主题内容过大，无法复制为主题代码");}});}catch(Exception e){handler.post(()->{if(!isFinishing() && !isDestroyed())toast(e.getMessage()==null?"主题无法复制":e.getMessage());});}});
 }

 protected void onResume(){super.onResume();pulse.reloadVisualSettings();if(visualSettingsOpen()){visualSettings=VisualSettings.load(this);syncVisualSliders();}if(coverSettingsOpen()){coverSettings=CoverArt.Settings.load(this);syncCoverControls();}resumed=true;if(service!=null){service.addListener(playerChanged);service.autoSyncCloudIfDue();service.syncFloatingLyrics();}refresh();}
 protected void onPause(){flushVisualSettings();if(service!=null)save();resumed=false;handler.removeCallbacks(tick);if(service!=null)service.removeListener(playerChanged);pulse.release();super.onPause();}
 protected void onDestroy(){backdropGen++;if(pendingBlurTask!=null)handler.removeCallbacks(pendingBlurTask);blurPool.shutdownNow();if(recommendationCanceled!=null)recommendationCanceled.set(true);dismissProgress(recommendationProgress);dismissProgress(activeProgress);flushVisualSettings();resumed=false;handler.removeCallbacks(tick);if(service!=null)service.removeListener(playerChanged);pulse.release();cancelSongImport();imports.shutdownNow();if(themeInputDialog!=null)themeInputDialog.dismiss();if(service!=null)save();if(bound)unbindService(connection);network.shutdownNow();themes.shutdownNow();super.onDestroy();}

 private void refresh(){
  handler.removeCallbacks(tick);if(batteryRow!=null)batteryRow.setVisibility(batteryRestricted()?View.VISIBLE:View.GONE);
  if(sleepRow!=null && sleepBanner!=null){
   if(service!=null && service.sleepTimerActive()){sleepRow.setVisibility(View.VISIBLE);setText(sleepBanner,service.sleepBannerText());}
   else sleepRow.setVisibility(View.GONE);
  }
  if(service==null)return;PlayerService.Track t=service.current();
  setText(title,t==null?"让声音有形":t.title);setText(artist,t==null?"添加你喜欢的音乐":t.artist);
  setText(state,service.displayStatus());
  boolean activeReq=service.playRequested();
  String playLabel=activeReq?"暂停":"播放";
  if(play!=null){play.setImageResource(activeReq?R.drawable.ic_pause:R.drawable.ic_play);play.setContentDescription(playLabel);}
  if(visualPlay!=null)setText(visualPlay,playLabel);if(coverPlay!=null)setText(coverPlay,playLabel);
  applyCoverVisuals();
  if(toneBtn!=null)setText(toneBtn,HiFiDsp.load(this).compactButtonLabel().replace("音质·",""));
  int pm=service.playbackMode();
  String mode=PlaybackOrder.label(pm);
  String shortMode=pm==PlaybackOrder.ONE?"单曲":pm==PlaybackOrder.SHUFFLE?"随机":"循环";
  int modeIcon=pm==PlaybackOrder.ONE?R.drawable.repeat_one:(pm==PlaybackOrder.SHUFFLE?R.drawable.shuffle:R.drawable.repeat_all);
  setText(order,shortMode);setButtonIcon(order,modeIcon,14,0xddffffff);order.setContentDescription("播放模式："+mode+"，点击切换");
  boolean favorite=service.isFavorite(t);
  like.setImageResource(favorite?R.drawable.heart_filled:R.drawable.heart_outline);
  like.setColorFilter(favorite?0xffff748f:Color.WHITE);
  like.setAlpha(t!=null?1f:0.42f);
  like.setEnabled(t!=null);like.setContentDescription(favorite?"取消喜欢当前歌曲":"喜欢当前歌曲");
  refreshProgress();if(resumed){boolean playing=service.playing();pulse.attach(service,playing);if(playing)handler.postDelayed(tick,service.lyrics().isEmpty()?250:180);}
 }
 private static void setText(TextView view,String value){if(!value.contentEquals(view.getText()))view.setText(value);}
 private void refreshProgress(){
  if(service==null || dragging || (seek!=null && seek.isDragging()))return;
  int duration=service.duration(),position=service.position();
  seek.setProgress(position,duration);setText(time,clock(position)+"  /  "+clock(duration));
  if(sleepBanner!=null && service.sleepTimerActive())setText(sleepBanner,service.sleepBannerText());
  LrcLyrics lrc=service.lyrics();
  if(lrc==null || lrc.isEmpty()){
   if(service.current()==null){
    if(lyricView.getVisibility()!=View.GONE)lyricView.setVisibility(View.GONE);
   }else{
    if(lyricView.getVisibility()!=View.VISIBLE)lyricView.setVisibility(View.VISIBLE);
    lyricView.setTextSize(11);
    lyricView.setTextColor(service.lyricsLoading()?0xff777777:0xff666666);
    setText(lyricView,service.lyricsLoading()?"♪ 正在双源自动匹配同步歌词…":"♪ 点此在线搜索 / 匹配同步歌词");
   }
   if(nextLyricView.getVisibility()!=View.GONE)nextLyricView.setVisibility(View.GONE);
  }else{
   if(lyricView.getVisibility()!=View.VISIBLE)lyricView.setVisibility(View.VISIBLE);
   lyricView.setTextSize(14);lyricView.setTextColor(Color.WHITE);
   int adj=Math.max(0,position+service.lyricShiftMs());
   String curLine=lrc.lineAt(adj),nxtLine=lrc.nextLineAt(adj);
   setText(lyricView,curLine.isEmpty()?"♪  ·  ·  ·":curLine);
   if(nxtLine.isEmpty()){if(nextLyricView.getVisibility()!=View.GONE)nextLyricView.setVisibility(View.GONE);}
   else{if(nextLyricView.getVisibility()!=View.VISIBLE)nextLyricView.setVisibility(View.VISIBLE);setText(nextLyricView,nxtLine);}
  }
 }
 private String clock(int ms){return String.format(Locale.ROOT,"%d:%02d",ms/60000,ms/1000%60);}
 private void toast(String s){Toast.makeText(this,s,Toast.LENGTH_LONG).show();}
 private void importSongs(){Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("audio/*").addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_ALLOW_MULTIPLE,true);startActivityForResult(i,1);}
 protected void onActivityResult(int req,int result,Intent data){super.onActivityResult(req,result,data);if(req==12){if(result==RESULT_OK && data!=null && data.getData()!=null)importCustomIrUri(data.getData());return;}if(req==4 || req==5){if(result==RESULT_OK && data!=null && data.getData()!=null){if(req==4)exportBackup(data.getData());else importBackup(data.getData());}return;}if(req!=1 || result!=RESULT_OK || data==null)return;
  ArrayList<String> sources=new ArrayList<>();if(data.getClipData()!=null){for(int i=0;i<data.getClipData().getItemCount();i++){Uri uri=data.getClipData().getItemAt(i).getUri();if(uri!=null)sources.add(uri.toString());}}else if(data.getData()!=null)sources.add(data.getData().toString());
  if(service==null){pendingImport=sources;toast("正在连接播放器，随后开始导入");}else startSongImport(sources);
 }
 private void importCustomIrUri(Uri uri){
  imports.execute(()->{
   String name="";
   try(android.database.Cursor cur=getContentResolver().query(uri,new String[]{android.provider.OpenableColumns.DISPLAY_NAME},null,null,null)){
    if(cur!=null && cur.moveToFirst())name=cur.getString(0);
   }catch(Exception ignored){}
   try{
    String label=Convolver.importCustomIr(this,uri,name);
    HiFiDsp.save(this,HiFiDsp.load(this).withConvolver(Convolver.PRESET_CUSTOM_IRS));
    handler.post(()->{
     if(service!=null)service.refreshDsp();
     if(pendingIrRefresh!=null)pendingIrRefresh.run();
     refresh();
     toast("已导入并激活外部脉冲："+label);
    });
   }catch(Exception e){
    String msg=e.getMessage()==null?"脉冲文件解析失败":e.getMessage();
    handler.post(()->toast("脉冲导入失败："+msg));
   }
  });
 }
 private void cancelSongImport(){if(songImport!=null){songImport.cancel();songImport=null;}if(importDialog!=null){importDialog.dismiss();importDialog=null;}}
 private void startSongImport(ArrayList<String> sources){
  if(sources.isEmpty() || isFinishing() || isDestroyed())return;cancelSongImport();
  LinearLayout content=new LinearLayout(this);content.setOrientation(LinearLayout.VERTICAL);content.setPadding(dp(24),dp(16),dp(24),dp(12));
  TextView progressText=text("正在读取歌曲信息 0 / "+sources.size(),14,Color.WHITE);content.addView(progressText);
  ProgressBar progress=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);progress.setMax(sources.size());content.addView(progress,new LinearLayout.LayoutParams(-1,dp(28)));
  importDialog=new AlertDialog.Builder(this).setTitle("导入本地歌曲").setView(content).setNegativeButton("取消",(d,w)->cancelSongImport()).create();importDialog.setCanceledOnTouchOutside(false);importDialog.setOnCancelListener(d->cancelSongImport());showStyled(importDialog);
  SongImportTask task=new SongImportTask();songImport=task;
  task.start(sources,new LocalSongReader(this),imports,command->handler.post(command),new SongImportTask.Listener(){
   public void progress(int done,int total){if(songImport!=task || isFinishing() || isDestroyed())return;progress.setProgress(done);progressText.setText("正在读取歌曲信息 "+done+" / "+total);}
   public void complete(List<PlayerService.Track> songs,int failed){
    if(songImport!=task || isFinishing() || isDestroyed())return;songImport=null;if(importDialog!=null){importDialog.dismiss();importDialog=null;}
    if(service==null){toast("播放器已断开，请重新导入");return;}
    int start=service.tracks.size();service.add(songs);if(service.current()==null && !songs.isEmpty())service.play(start);refresh();toast("已导入 "+songs.size()+" 首歌曲"+(failed>0?"，跳过 "+failed+" 个无法读取的文件":""));
   }
  });
 }
 private void toggleLike(PlayerService.Track track){toggleLike(track,null);}
 private void toggleLike(PlayerService.Track track,Runnable changed){
  if(service==null || track==null){toast("请先选择一首歌");return;}if(!service.canFavorite(track)){toast("请先播放并展开合集，再喜欢其中的单曲");return;}
  Runnable toggle=()->{if(service==null)return;boolean added=service.toggleFavorite(track);toast(added?"已加入我的喜欢":"已取消喜欢");refresh();if(changed!=null)changed.run();};
  PlayerService.Track duplicate=service.isFavorite(track)?null:service.duplicateFavorite(track);if(duplicate!=null){showStyled(new AlertDialog.Builder(this).setTitle("可能已喜欢这首歌").setMessage("已收藏："+duplicate.title+"\n歌名、版本和时长相近，来源不同。保留原收藏，还是再添加这一版？").setPositiveButton("仍然添加",(d,n)->toggle.run()).setNegativeButton("不重复添加",null).create());}else toggle.run();
 }
 private void reviewDuplicates(){reviewDuplicatePairs(false);}
 private void reviewQueueDuplicates(){reviewDuplicatePairs(true);}
 private void reviewDuplicatePairs(final boolean queueMode){
  if(service==null)return;
  ArrayList<PlayerService.Track[]> pairs;
  if(queueMode){
   pairs=new ArrayList<>();
   LinkedHashMap<String,PlayerService.Track> firstByUrl=new LinkedHashMap<>();
   ArrayList<PlayerService.Track> unique=new ArrayList<>();
   for(PlayerService.Track t:service.tracks){
    PlayerService.Track prev=firstByUrl.get(t.url);
    if(prev!=null)pairs.add(new PlayerService.Track[]{t,prev});
    else{firstByUrl.put(t.url,t);unique.add(t);}
   }
   pairs.addAll(SongIdentity.duplicatePairs(unique));
  }else{
   pairs=SongIdentity.duplicatePairs(service.favorites());
  }
  if(pairs.isEmpty()){
   toast(queueMode?"播放列表中没有发现重复歌曲":"没有发现标题、歌手和时长相近的重复收藏");
   return;
  }
  final ArrayList<PlayerService.Track> removeList=new ArrayList<>();
  if(queueMode){
   Set<PlayerService.Track> seen=Collections.newSetFromMap(new IdentityHashMap<>());
   for(PlayerService.Track[] pair:pairs)if(seen.add(pair[0]))removeList.add(pair[0]);
  }else{
   LinkedHashMap<String,PlayerService.Track> byUrl=new LinkedHashMap<>();
   for(PlayerService.Track[] pair:pairs)byUrl.put(pair[0].url,pair[0]);
   removeList.addAll(byUrl.values());
  }
  CharSequence[] labels=new CharSequence[pairs.size()];
  for(int i=0;i<pairs.size();i++){
   PlayerService.Track[] pair=pairs.get(i);
   String sub="重复于："+pair[1].title+(pair[0].url.equals(pair[1].url)?" · 相同来源":"");
   labels[i]=UiStyle.twoLineText(pair[0].title,sub,Color.WHITE,UiStyle.TEXT_SUB);
  }
  String titleStr=(queueMode?"播放列表疑似重复 · ":"疑似重复收藏 · ")+pairs.size()+" 组";
  showStyled(new AlertDialog.Builder(this).setTitle(titleStr)
   .setItems(labels,(d,n)->{
    final PlayerService.Track dup=pairs.get(n)[0],first=pairs.get(n)[1];
    String msg="第 1 首（较早）：\n"+first.title+"\n"+trackMeta(first)
     +"\n\n第 2 首（重复）：\n"+dup.title+"\n"+trackMeta(dup)
     +(queueMode?"\n\n仅从播放列表移出，不会删除收藏或本地文件。":"\n\n仅取消选中那条的喜欢，另一条会保留。");
    showStyled(new AlertDialog.Builder(this).setTitle("处理重复歌曲").setMessage(msg)
     .setPositiveButton("移除第 2 首",(a,k)->{
      if(service!=null){
       if(queueMode){if(service.tracks.contains(dup))service.removeTrack(dup);}
       else{if(service.isFavorite(dup))service.toggleFavorite(dup);}
      }
      refresh();reviewDuplicatePairs(queueMode);
     })
     .setNeutralButton("移除第 1 首",(a,k)->{
      if(service!=null){
       if(queueMode){if(service.tracks.contains(first))service.removeTrack(first);}
       else{if(service.isFavorite(first))service.toggleFavorite(first);}
      }
      refresh();reviewDuplicatePairs(queueMode);
     })
     .setNegativeButton("保留两首",null).create());
   })
   .setPositiveButton("一键清理全部重复",(d,w)->{
    String confirmMsg="将保留每组较早的第 1 首，并移除其余 "+removeList.size()+" 首重复歌曲。"
     +(queueMode?"仅从播放列表移出，收藏和本地文件会保留。":"仅取消重复项的喜欢，保留每组首条收藏。");
    showStyled(new AlertDialog.Builder(this).setTitle("一键清理全部重复？").setMessage(confirmMsg)
     .setPositiveButton("清理 "+removeList.size()+" 首",(a,k)->{
      int removed=0;
      if(service!=null){
       for(PlayerService.Track t:removeList){
        if(queueMode){if(service.tracks.contains(t) && service.removeTrack(t))removed++;}
        else{if(service.isFavorite(t)){service.toggleFavorite(t);removed++;}}
       }
      }
      refresh();toast("已清理 "+removed+" 首重复歌曲");
     }).setNegativeButton("取消",null).create());
   })
   .setNegativeButton("关闭",null).create());
 }
 private void backupMenu(){showStyled(new AlertDialog.Builder(this).setTitle("数据备份与恢复").setItems(new String[]{"导出收藏、歌单与播放记录","从备份合并恢复","覆盖更新说明"},(d,n)->{if(n==0){flushVisualSettings();if(service!=null)save();Intent intent=new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/json").addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_TITLE,"G-music-backup-"+new java.text.SimpleDateFormat("yyyy-MM-dd-HHmm",Locale.ROOT).format(new Date())+".json");startActivityForResult(intent,4);}else if(n==1)startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE),5);else showStyled(new AlertDialog.Builder(this).setTitle("更新无需卸载").setMessage("后续版本保持同一包名和签名，直接覆盖安装可保留数据。若系统提示冲突，先不要卸载。\n导出的 JSON 保存收藏、歌单、播放记录、播放列表、播放模式和视觉设置，不包含音频及主题文件。请保存到 Download 等公共目录；卸载后可合并恢复，本地歌曲需重新导入授权。").setPositiveButton("知道了",null).create());}).setNegativeButton("关闭",null).create());}
 private void exportBackup(Uri uri){network.execute(()->{try{String snapshot=LibraryBackup.capture(this);try(OutputStream output=getContentResolver().openOutputStream(uri,"wt")){if(output==null)throw new IOException("无法写入文件");output.write(snapshot.getBytes("UTF-8"));output.flush();}handler.post(()->{if(!isFinishing() && !isDestroyed())toast("收藏、歌单、播放记录和设置已备份");});}catch(Exception e){handler.post(()->{if(!isFinishing() && !isDestroyed())toast("备份失败，请重新选择保存位置");});}});}
 private void importBackup(Uri uri){network.execute(()->{try{LibraryBackup.Data backup;try(InputStream input=getContentResolver().openInputStream(uri)){if(input==null)throw new IOException("无法读取文件");backup=LibraryBackup.read(input);}handler.post(()->{if(isFinishing() || isDestroyed())return;showStyled(new AlertDialog.Builder(this).setTitle("合并恢复备份").setMessage("备份包含 "+backup.favorites.size()+" 条收藏、"+backup.queue.size()+" 首列表歌曲、"+backup.playlists.length()+" 个歌单。相同来源不会重复添加，当前收藏和播放会保留。"+(backup.visuals==null?"\n旧备份没有视觉设置，将保留当前效果。":"\n将恢复圆圈大小 "+backup.visuals.circle+"%、跳动幅度 "+backup.visuals.motion+"%、频谱条高度 "+backup.visuals.bars+"%，替换当前视觉设置。")+"\n卸载前导入的本地歌曲可能需要重新授权。").setPositiveButton("合并恢复",(d,n)->{if(service==null){toast("播放器尚未连接，请稍后重试");return;}flushVisualSettings();int[] count;try{count=service.restoreLibrary(backup);}catch(IllegalArgumentException e){toast(e.getMessage());return;}pulse.reloadVisualSettings();if(visualSettingsOpen()){visualSettings=VisualSettings.load(this);syncVisualSliders();}refresh();toast("新增 "+count[1]+" 条收藏、"+count[0]+" 首列表歌曲"+(backup.visuals==null?"":"，视觉设置已恢复"));}).setNegativeButton("取消",null).create());});}catch(Exception e){handler.post(()->{if(!isFinishing() && !isDestroyed())toast("未恢复："+(e.getMessage()==null?"备份格式不正确":e.getMessage()));});}});}
 private void externalPlaylistDialog(){
  PlaylistImportUi.showImportDialog(this,service,network,handler,this::refresh);
 }
 private void playlistsDialog(){
  if(service==null){toast("播放器正在连接，请稍后重试");return;}
  ArrayList<PlaylistStore.Playlist> lists=service.playlists().list();ArrayList<String> labels=new ArrayList<>();for(PlaylistStore.Playlist p:lists)labels.add(p.name+"  ·  "+p.tracks.size()+" 首");
  LinearLayout box=new LinearLayout(this);box.setOrientation(LinearLayout.VERTICAL);box.setPadding(dp(14),dp(6),dp(14),dp(4));
  final AlertDialog[] dlgHolder=new AlertDialog[1];
  Button importExtBtn=button("导入网易云 / QQ / 其他软件歌单",()->{if(dlgHolder[0]!=null)dlgHolder[0].dismiss();externalPlaylistDialog();});
  LinearLayout.LayoutParams ip=new LinearLayout.LayoutParams(-1,dp(42));ip.setMargins(dp(2),dp(2),dp(2),dp(6));box.addView(importExtBtn,ip);
  TextView tip=text(lists.isEmpty()?"还没有歌单：点上方按钮一键导入网易云/QQ歌单，或新建歌单。":"点击打开 · 长按改名或删除歌单",11,0xff999999);
  tip.setPadding(dp(4),dp(2),dp(4),dp(6));box.addView(tip);
  ListView view=new ListView(this);styleListDivider(view);view.setAdapter(new ArrayAdapter<String>(this,android.R.layout.simple_list_item_1,labels));
  int h=Math.max(dp(120),Math.min(dp(380),getResources().getDisplayMetrics().heightPixels/2));
  box.addView(view,new LinearLayout.LayoutParams(-1,lists.isEmpty()?dp(48):h));
  AlertDialog dialog=new AlertDialog.Builder(this).setTitle("我的歌单").setView(box).setPositiveButton("新建歌单",(d,w)->namePlaylist(null)).setNeutralButton("加入当前歌曲",(d,w)->addCurrentToPlaylist()).setNegativeButton("关闭",null).create();
  dlgHolder[0]=dialog;
  view.setOnItemClickListener((a,v,n,id)->{dialog.dismiss();playlistDialog(lists.get(n).id);});view.setOnItemLongClickListener((a,v,n,id)->{dialog.dismiss();playlistActions(lists.get(n).id);return true;});showStyled(dialog);
 }
 private void namePlaylist(String id){
  if(service==null)return;PlaylistStore.Playlist old=id==null?null:service.playlists().get(id);if(id!=null && old==null){toast("歌单已删除");return;}
  EditText input=styledInput("例如：最近在听、学习时听");input.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(40)});if(old!=null)input.setText(old.name);
  AlertDialog dialog=new AlertDialog.Builder(this).setTitle(id==null?"新建歌单":"重命名歌单").setView(inputBox(input)).setPositiveButton("保存",null).setNegativeButton("取消",null).create();
  dialog.setOnShowListener(d->dialog.getButton(-1).setOnClickListener(v->{if(service==null)return;try{if(id==null){String created=service.playlists().create(input.getText().toString());service.notifyPlaylistChanged(null);dialog.dismiss();playlistDialog(created);}else{service.playlists().rename(id,input.getText().toString());service.notifyPlaylistChanged(null);dialog.dismiss();playlistDialog(id);}}catch(IllegalArgumentException e){input.setError(e.getMessage());}}));showStyled(dialog);
 }
 private void playlistActions(String id){if(service==null)return;PlaylistStore.Playlist p=service.playlists().get(id);if(p==null)return;showStyled(new AlertDialog.Builder(this).setTitle(p.name).setItems(new String[]{"重命名","删除歌单"},(d,n)->{if(n==0)namePlaylist(id);else showStyled(new AlertDialog.Builder(this).setTitle("删除这个歌单？").setMessage("只删除歌单，喜欢、播放列表和本地文件都会保留。").setPositiveButton("删除",(a,b)->{if(service!=null){service.playlists().delete(id);service.notifyPlaylistChanged(id);}playlistsDialog();}).setNegativeButton("取消",null).create());}).setNegativeButton("关闭",null).create());}
 private void addCurrentToPlaylist(){if(service==null || !service.canFavorite(service.current())){toast("请先播放并载入一首单曲");return;}choosePlaylist(service.current());}
 private void choosePlaylist(PlayerService.Track song){
  if(service==null)return;ArrayList<PlaylistStore.Playlist> lists=service.playlists().list();ArrayList<String> labels=new ArrayList<>();for(PlaylistStore.Playlist p:lists)labels.add(p.name+" · "+p.tracks.size()+" 首");
  showStyled(new AlertDialog.Builder(this).setTitle("加入歌单 · "+song.title).setItems(labels.toArray(new String[0]),(d,n)->{if(service==null)return;try{int added=service.playlists().add(lists.get(n).id,Collections.singletonList(song));if(added>0)service.notifyPlaylistChanged(null);toast(added==0?"这首歌已在歌单中":"已加入「"+lists.get(n).name+"」");}catch(IllegalArgumentException e){toast(e.getMessage());}}).setNeutralButton("新建并加入",(d,w)->{
   EditText input=styledInput("歌单名称");AlertDialog create=new AlertDialog.Builder(this).setTitle("新建歌单").setView(inputBox(input)).setPositiveButton("保存",null).setNegativeButton("取消",null).create();create.setOnShowListener(x->create.getButton(-1).setOnClickListener(v->{if(service==null)return;try{String id=service.playlists().create(input.getText().toString());service.playlists().add(id,Collections.singletonList(song));service.notifyPlaylistChanged(null);create.dismiss();toast("已加入新歌单");}catch(IllegalArgumentException e){input.setError(e.getMessage());}}));showStyled(create);
  }).setNegativeButton("取消",null).create());
 }
 private void playlistDialog(String id){
  if(service==null)return;PlaylistStore.Playlist p=service.playlists().get(id);if(p==null){toast("歌单已删除");return;}
  ArrayList<CharSequence> labels=new ArrayList<>();for(PlayerService.Track t:p.tracks)labels.add(UiStyle.twoLineText(t.title,t.artist,Color.WHITE,UiStyle.TEXT_SUB));
  ListView list=new ListView(this);styleListDivider(list);list.setAdapter(new ArrayAdapter<CharSequence>(this,android.R.layout.simple_list_item_1,labels));
  AlertDialog dialog=new AlertDialog.Builder(this).setTitle(p.name+" · "+p.tracks.size()+" 首").setMessage(p.tracks.isEmpty()?"添加喜欢或播放列表中的歌曲。":"点击播放 · 长按移出或加入其他歌单").setView(list).setPositiveButton("全部播放",(d,w)->{if(service!=null){if(p.tracks.isEmpty())toast("歌单还是空的");else service.playPlaylist(p.tracks,0);}}).setNeutralButton("添加歌曲",(d,w)->pickPlaylistSongs(id)).setNegativeButton("关闭",null).create();
  list.setOnItemClickListener((a,v,n,k)->{dialog.dismiss();if(service!=null)service.playPlaylist(p.tracks,n);});
  list.setOnItemLongClickListener((a,v,n,k)->{PlayerService.Track t=p.tracks.get(n);dialog.dismiss();showStyled(new AlertDialog.Builder(this).setTitle(t.title).setItems(new String[]{"加入其他歌单","从此歌单移除"},(d,w)->{if(service==null)return;if(w==0)choosePlaylist(t);else{if(service.playlists().remove(id,t.url))service.notifyPlaylistChanged(null);toast("已从歌单移除，喜欢保留");playlistDialog(id);}}).setNegativeButton("取消",null).create());return true;});showStyled(dialog);
 }
 private void pickPlaylistSongs(String id){
  if(service==null)return;LinkedHashMap<String,PlayerService.Track> pool=new LinkedHashMap<>();for(PlayerService.Track t:service.favorites())pool.put(t.url,t);for(PlayerService.Track t:service.tracks)if(service.canFavorite(t))pool.put(t.url,t);
  if(pool.isEmpty()){toast("先导入或播放一些歌曲，再加入歌单");playlistDialog(id);return;}
  LinearLayout box=new LinearLayout(this);box.setOrientation(1);box.setPadding(dp(16),dp(6),dp(16),dp(4));EditText query=styledInput("搜索歌名或歌手");LinearLayout.LayoutParams qlp=new LinearLayout.LayoutParams(-1,-2);qlp.bottomMargin=dp(4);box.addView(query,qlp);
  ListView list=new ListView(this);styleListDivider(list);box.addView(list,new LinearLayout.LayoutParams(-1,Math.max(dp(160),Math.min(dp(400),getResources().getDisplayMetrics().heightPixels/2))));ArrayList<PlayerService.Track> visible=new ArrayList<>();LinkedHashSet<String> chosen=new LinkedHashSet<>();
  BaseAdapter adapter=new BaseAdapter(){public int getCount(){return visible.size();}public Object getItem(int n){return visible.get(n);}public long getItemId(int n){return n;}public View getView(int n,View reused,ViewGroup parent){PlayerService.Track t=visible.get(n);CheckedTextView row=reused instanceof CheckedTextView?(CheckedTextView)reused:(CheckedTextView)getLayoutInflater().inflate(android.R.layout.simple_list_item_multiple_choice,parent,false);row.setText(UiStyle.twoLineText(t.title,t.artist,Color.WHITE,UiStyle.TEXT_SUB));row.setPadding(dp(12),dp(12),dp(12),dp(12));row.setChecked(chosen.contains(t.url));return row;}};list.setAdapter(adapter);list.setOnItemClickListener((a,v,n,k)->{String url=visible.get(n).url;if(!chosen.remove(url))chosen.add(url);adapter.notifyDataSetChanged();});
  Runnable filter=()->{String q=query.getText().toString().trim().toLowerCase(Locale.ROOT);visible.clear();for(PlayerService.Track t:pool.values())if((t.title+" "+t.artist).toLowerCase(Locale.ROOT).contains(q))visible.add(t);adapter.notifyDataSetChanged();};
  query.addTextChangedListener(new android.text.TextWatcher(){public void beforeTextChanged(CharSequence s,int a,int c,int f){}public void onTextChanged(CharSequence s,int a,int b,int c){filter.run();}public void afterTextChanged(android.text.Editable e){}});filter.run();
  showStyled(new AlertDialog.Builder(this).setTitle("从喜欢 / 播放列表添加").setView(box).setPositiveButton("加入歌单",(d,w)->{if(service==null)return;ArrayList<PlayerService.Track> songs=new ArrayList<>();for(String url:chosen)songs.add(pool.get(url));try{int added=service.playlists().add(id,songs);if(added>0)service.notifyPlaylistChanged(null);toast("已添加 "+added+" 首，已有歌曲自动跳过");playlistDialog(id);}catch(IllegalArgumentException e){toast(e.getMessage());}}).setNegativeButton("取消",(d,w)->playlistDialog(id)).create());
 }
 private void recommendations(int batch){
  if(service==null)return;
  if(batch==0 && lastRecSongs!=null && !lastRecSongs.isEmpty()){showRecommendations(lastRecSongs,lastRecBatch,lastRecOnline);return;}
  ArrayList<ListeningHistory.Entry> history=service.listeningHistory();
  ArrayList<MusicRecommendations.Seed> seeds=MusicRecommendations.expandedSeeds(history,service.favorites(),service.playlists().list(),service.tracks);
  loadRecommendations(seeds,Math.max(1,batch));
 }
 private void localRecommendations(int batch){
  if(service==null)return;ArrayList<PlayerService.Track> pool=new ArrayList<>(service.tracks);pool.addAll(service.favorites());for(PlaylistStore.Playlist p:service.playlists().list())pool.addAll(p.tracks);
  Set<String> blocked=new HashSet<>(getSharedPreferences("recommendations",0).getStringSet("blocked",Collections.emptySet()));ArrayList<MusicRecommendations.Suggestion> songs=MusicRecommendations.local(service.listeningHistory(),service.favorites(),pool,service.current()==null?null:service.current().url,blocked,batch,System.currentTimeMillis());
  if(songs.isEmpty()){showStyled(new AlertDialog.Builder(this).setTitle("歌库重温").setMessage("歌库里暂时没有近期没听过的同口味歌曲，试试直接联网发现新歌吧！").setPositiveButton("发现新歌",(d,w)->recommendations(1)).setNegativeButton("关闭",null).create());return;}showRecommendations(songs,batch,false);
 }
 private void openRecommendationSearch(ArrayList<MusicRecommendations.Seed> seeds){
  String[] labels=new String[Math.min(6,seeds.size())];for(int i=0;i<labels.length;i++)labels[i]=seeds.get(i).query;
  showStyled(new AlertDialog.Builder(this).setTitle("按推荐关键词搜索").setItems(labels,(d,n)->search(seeds.get(n).query,0)).setNegativeButton("关闭",null).create());
 }
 private void loadRecommendations(ArrayList<MusicRecommendations.Seed> seeds,int batch){
  if(service==null)return;ArrayList<PlayerService.Track> known=new ArrayList<>(service.tracks);known.addAll(service.favorites());for(ListeningHistory.Entry e:service.listeningHistory())known.add(e.track);for(PlaylistStore.Playlist p:service.playlists().list())known.addAll(p.tracks);
  Set<String> blocked=new HashSet<>(getSharedPreferences("recommendations",0).getStringSet("blocked",Collections.emptySet()));java.util.concurrent.atomic.AtomicBoolean canceled=new java.util.concurrent.atomic.AtomicBoolean();ProgressDialog progress=showProgress("正在根据你的口味双源精选好歌…",true);progress.setOnCancelListener(d->canceled.set(true));recommendationProgress=progress;recommendationCanceled=canceled;
  network.execute(()->{ArrayList<MusicRecommendations.Suggestion> result=null;String error=null;try{result=MusicRecommendations.fetch(seeds,known,blocked,batch-1,canceled);}catch(Exception e){error=e.getMessage();}final ArrayList<MusicRecommendations.Suggestion> songs=result;final String failure=error;
   handler.post(()->{if(isFinishing() || isDestroyed() || canceled.get())return;dismissProgress(progress);recommendationProgress=null;recommendationCanceled=null;if(failure!=null){showStyled(new AlertDialog.Builder(this).setTitle("发现新歌暂不可用").setMessage(failure+"\n可以试试不联网的歌库重温，或换一个网络再试。").setPositiveButton("歌库重温",(d,w)->localRecommendations(0)).setNeutralButton("按关键词搜",(d,w)->openRecommendationSearch(seeds)).setNegativeButton("关闭",null).create());return;}if(songs==null || songs.isEmpty()){showStyled(new AlertDialog.Builder(this).setTitle("猜你喜欢").setMessage("这批推荐都被过滤掉了，点击「换一批」继续探索不同风格的新歌！").setPositiveButton("换一批",(d,w)->recommendations(batch+1)).setNeutralButton("歌库重温",(d,w)->localRecommendations(0)).setNegativeButton("关闭",null).create());return;}
    showRecommendations(songs,batch,true);
   });
  });
 }
 private void showRecommendations(final ArrayList<MusicRecommendations.Suggestion> songs,final int batch,final boolean online){
  lastRecSongs=songs;lastRecBatch=batch;lastRecOnline=online;
  LinearLayout box=new LinearLayout(this);box.setOrientation(LinearLayout.VERTICAL);box.setPadding(dp(12),dp(4),dp(12),dp(4));
  TextView sub=text("点击即播并连播列表（不关闭弹窗） · 长按喜欢 / 加列表 / 屏蔽",11,0xffaaaaaa);sub.setPadding(dp(4),dp(2),dp(4),dp(6));box.addView(sub);
  ListView list=new ListView(this);styleListDivider(list);
  int height=Math.max(dp(200),Math.min(dp(440),getResources().getDisplayMetrics().heightPixels/2));
  box.addView(list,new LinearLayout.LayoutParams(-1,height));
  final BaseAdapter adapter=new BaseAdapter(){
   public int getCount(){return songs.size();}
   public Object getItem(int n){return songs.get(n);}
   public long getItemId(int n){return n;}
   public View getView(int n,View reused,ViewGroup parent){
    TextView tv=reused instanceof TextView?(TextView)reused:new TextView(MainActivity.this);
    MusicRecommendations.Suggestion s=songs.get(n);
    boolean cur=isCurrentTrack(s.track);
    String tag=s.track.url.startsWith("yt:")?"[油管] ":s.track.url.startsWith("bili:")?"[B站] ":"";
    String head=(cur?"▶  ":"")+tag+s.track.title;
    String detail=s.reason+(s.track.expectedMs>0?" · "+clock(s.track.expectedMs):"");
    tv.setText(UiStyle.twoLineText(head,detail,Color.WHITE,UiStyle.TEXT_SUB));
    tv.setTextSize(13);tv.setLineSpacing(0,1.15f);tv.setPadding(dp(10),dp(9),dp(10),dp(9));
    UiStyle.applyTabular(tv);
    return tv;
   }
  };
  list.setAdapter(adapter);
  LinearLayout tools=new LinearLayout(this);box.addView(tools);
  final AlertDialog[] holder=new AlertDialog[1];
  addButton(tools,button(online?"从我的歌库重温":"切到双源发现新歌",()->{if(holder[0]!=null)holder[0].dismiss();if(online)localRecommendations(0);else recommendations(1);}));
  addButton(tools,button("清除推荐记录",()->showStyled(new AlertDialog.Builder(this).setMessage("清除推荐统计用的听歌记录？我的喜欢和歌单会完整保留。").setPositiveButton("清除",(a,b)->{lastRecSongs=null;if(service!=null)service.clearListeningHistory();toast("已清除推荐记录");}).setNegativeButton("取消",null).create())));
  final AlertDialog dialog=new AlertDialog.Builder(this).setTitle("猜你喜欢 · "+songs.size()+" 首").setView(box)
   .setPositiveButton("全部连播（私人电台）",(d,w)->{
    if(service==null || songs.isEmpty())return;
    ArrayList<PlayerService.Track> radio=new ArrayList<>(songs.size());for(MusicRecommendations.Suggestion s:songs)radio.add(s.track);
    if(service.playbackMode()==PlaybackOrder.ONE)service.setPlaybackMode(PlaybackOrder.LIST);
    service.playPlaylist(radio,0);save();toast("已开启猜你喜欢私人电台，共 "+radio.size()+" 首");refresh();
   })
   .setNeutralButton("换一批",(d,w)->{if(online)recommendations(batch+1);else localRecommendations(batch+1);})
   .setNegativeButton("关闭",null).create();
  holder[0]=dialog;
  final Runnable liveSync=adapter::notifyDataSetChanged;
  if(service!=null)service.addListener(liveSync);
  dialog.setOnDismissListener(d->{if(service!=null)service.removeListener(liveSync);});
  list.setOnItemClickListener((a,v,n,k)->{
   if(service==null || n<0 || n>=songs.size())return;
   ArrayList<PlayerService.Track> radio=new ArrayList<>(songs.size());for(MusicRecommendations.Suggestion s:songs)radio.add(s.track);
   service.playPlaylist(radio,n);save();refresh();adapter.notifyDataSetChanged();
  });
  list.setOnItemLongClickListener((a,v,n,k)->{
   if(n<0 || n>=songs.size())return true;
   final MusicRecommendations.Suggestion s=songs.get(n);
   showStyled(new AlertDialog.Builder(this).setTitle(s.track.title).setItems(new String[]{"加入我的喜欢","仅加入当前播放列表","不感兴趣（不再推荐）"},(d,w)->{
    if(w==0){toggleLike(s.track);}
    else if(w==1){
     if(service!=null){int added=service.addUnique(Collections.singletonList(s.track));save();toast(added>0?"已加入播放列表末尾":"这首歌已在播放列表中");}
    }else{
     Set<String> saved=new LinkedHashSet<>(getSharedPreferences("recommendations",0).getStringSet("blocked",Collections.emptySet()));
     if(saved.size()>=500)saved.remove(saved.iterator().next());
     saved.add(MusicRecommendations.sourceKey(s.track.url));
     getSharedPreferences("recommendations",0).edit().putStringSet("blocked",saved).apply();
     songs.remove(n);
     if(songs.isEmpty()){lastRecSongs=null;dialog.dismiss();}
     else{dialog.setTitle("猜你喜欢 · "+songs.size()+" 首");adapter.notifyDataSetChanged();}
    }
   }).setNegativeButton("取消",null).create());
   return true;
  });
  showStyled(dialog);
 }
 private void queueDialog(){trackListDialog(false);}
 private void trackListDialog(boolean favoritesOnly){
  if(service==null)return;
  LinearLayout box=new LinearLayout(this);box.setOrientation(LinearLayout.VERTICAL);box.setPadding(dp(16),0,dp(16),dp(4));
  LinearLayout searchRow=new LinearLayout(this);searchRow.setGravity(Gravity.CENTER_VERTICAL);box.addView(searchRow);EditText query=styledInput(favoritesOnly?"搜索我的喜欢":"搜索列表中的歌名或歌手");query.setInputType(android.text.InputType.TYPE_CLASS_TEXT);query.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);searchRow.addView(query,new LinearLayout.LayoutParams(0,dp(44),1));
  LinearLayout.LayoutParams clearLp=new LinearLayout.LayoutParams(dp(64),dp(44));clearLp.leftMargin=dp(6);
  searchRow.addView(button("清除",()->query.setText("")),clearLp);
  final ArrayList<PlayerService.Track> matches=new ArrayList<>();final Runnable[] refilter=new Runnable[1];final AlertDialog[] holder=new AlertDialog[1];final SwipeTrackRow[] openRow=new SwipeTrackRow[1];
  final Button[] favPlayAllBtn=new Button[1],favShuffleBtn=new Button[1];
  if(favoritesOnly){
   LinearLayout favActions=new LinearLayout(this);
   LinearLayout.LayoutParams faLp=new LinearLayout.LayoutParams(-1,-2);faLp.topMargin=dp(6);
   box.addView(favActions,faLp);
   Button playAllBtn=button("播放全部",()->{
    if(service==null || matches.isEmpty()){toast("当前没有可播放的喜欢歌曲");return;}
    if(service.playbackMode()==PlaybackOrder.ONE)service.setPlaybackMode(PlaybackOrder.LIST);
    service.playPlaylist(matches,0);save();if(holder[0]!=null)holder[0].dismiss();refresh();
    toast("开始播放全部喜欢，共 "+matches.size()+" 首");
   });
   Button shuffleBtn=button("随机播放",()->{
    if(service==null || matches.isEmpty()){toast("当前没有可播放的喜欢歌曲");return;}
    int start=new Random().nextInt(matches.size());
    service.setPlaybackMode(PlaybackOrder.SHUFFLE);
    service.playPlaylist(matches,start);save();if(holder[0]!=null)holder[0].dismiss();refresh();
    toast("开始随机播放喜欢，共 "+matches.size()+" 首");
   });
   LinearLayout.LayoutParams b1=new LinearLayout.LayoutParams(0,dp(40),1);b1.rightMargin=dp(4);
   LinearLayout.LayoutParams b2=new LinearLayout.LayoutParams(0,dp(40),1);b2.leftMargin=dp(4);
   favActions.addView(playAllBtn,b1);favActions.addView(shuffleBtn,b2);
   favPlayAllBtn[0]=playAllBtn;favShuffleBtn[0]=shuffleBtn;
  }
  TextView count=text("",12,0xffaaaaaa);UiStyle.applyTabular(count);count.setPadding(0,dp(8),0,dp(8));box.addView(count);
  FrameLayout results=new FrameLayout(this);int height=Math.max(dp(160),Math.min(dp(460),getResources().getDisplayMetrics().heightPixels/2));box.addView(results,new LinearLayout.LayoutParams(-1,height));
  ReorderListView list=new ReorderListView(this);results.addView(list,new FrameLayout.LayoutParams(-1,-1));TextView empty=text("",14,0xffbbbbbb);results.addView(empty,new FrameLayout.LayoutParams(-1,-1));list.setEmptyView(empty);
  BaseAdapter adapter=new BaseAdapter(){
   public int getCount(){return matches.size();}public Object getItem(int n){return matches.get(n);}public long getItemId(int n){return n;}
   public View getView(int n,View reused,android.view.ViewGroup parent){
    PlayerService.Track track=matches.get(n);boolean current=service!=null && service.current()!=null && (favoritesOnly?service.current().url.equals(track.url):service.current()==track);
    Runnable select=()->{
     if(service==null)return;
     if(favoritesOnly){
      int idx=matches.indexOf(track);
      if(idx>=0 && matches.size()>1)service.playPlaylist(matches,idx);
      else service.playTrack(track);
      save();holder[0].dismiss();refresh();
     }else{
      if(!service.tracks.contains(track)){refilter[0].run();toast("列表已更新，请重新选择歌曲");return;}
      holder[0].dismiss();service.playTrack(track);
     }
    };
    Runnable favorite=()->{if(service==null)return;toggleLike(track,refilter[0]);};
    Runnable remove=()->{if(service==null)return;if(favoritesOnly){if(service.isFavorite(track))service.toggleFavorite(track);toast("已取消喜欢");}else{if(!service.removeTrack(track)){toast("列表已更新");}else toast("已移出播放列表");}refilter[0].run();refresh();};
    String rowTitle=(current?"▶  ":"")+track.title;
    String rowSub=track.artist+(track.expectedMs>0?" · "+clock(track.expectedMs):"");
    boolean liked=service!=null && service.isFavorite(track);
    String actionLabel=favoritesOnly?"取消喜欢":"移出列表";
    SwipeTrackRow.RevealListener reveal=row->{if(openRow[0]!=null && openRow[0]!=row)openRow[0].close();openRow[0]=row;};
    SwipeTrackRow.ReorderActions reorder=favoritesOnly?null:new SwipeTrackRow.ReorderActions(){
     public boolean start(SwipeTrackRow row){if(service==null || !service.tracks.contains(track)){refilter[0].run();return false;}if(openRow[0]!=null){openRow[0].prepareForReorder();openRow[0]=null;}return list.startReorder(row,track);}
     public void step(int direction){int at=matches.indexOf(track),to=at+direction;if(service==null || at<0 || to<0 || to>=matches.size())return;int first=list.getFirstVisiblePosition(),top=list.getChildCount()==0?0:list.getChildAt(0).getTop();if(service.moveTrack(track,matches.get(to),direction>0)){refilter[0].run();list.setSelectionFromTop(first,top);list.announceForAccessibility(direction<0?"已上移一位":"已下移一位");refresh();}}
    };
    if(reused instanceof SwipeTrackRow){
     SwipeTrackRow row=(SwipeTrackRow)reused;
     row.bind(rowTitle,rowSub,liked,actionLabel,select,favorite,remove,()->download(track),reveal,reorder);
     return row;
    }
    return new SwipeTrackRow(MainActivity.this,rowTitle,rowSub,liked,actionLabel,select,favorite,remove,()->download(track),reveal,reorder);
   }
  };list.setAdapter(adapter);
  Runnable filter=()->{
   list.cancelReorder();
   if(openRow[0]!=null){openRow[0].close();openRow[0]=null;}matches.clear();if(service==null){adapter.notifyDataSetChanged();return;}ArrayList<PlayerService.Track> source=favoritesOnly?service.favorites():new ArrayList<>(service.tracks);
   String keyword=query.getText().toString().trim().toLowerCase(Locale.ROOT);String[] words=keyword.isEmpty()?new String[0]:keyword.split("\\s+");long total=0;
   for(PlayerService.Track t:source){total+=t.expectedMs;String haystack=(t.title+" "+t.artist).toLowerCase(Locale.ROOT);boolean match=true;for(String word:words)if(!haystack.contains(word)){match=false;break;}if(match)matches.add(t);}
   String durPart=total>0?" · 共 "+UiStyle.formatTotalDuration(total):"";
   count.setText(keyword.isEmpty()?matches.size()+" 首"+durPart+" · "+(favoritesOnly?"长按取消喜欢 · 右划下载":"按住 ☰ 排序 · 停在上下边缘连续滚动"):"找到 "+matches.size()+" / "+source.size()+" 首");
   if(favoritesOnly && favPlayAllBtn[0]!=null && favShuffleBtn[0]!=null){
    boolean has=!matches.isEmpty();
    favPlayAllBtn[0].setText(keyword.isEmpty()?"播放全部":"播放结果 ("+matches.size()+")");
    favPlayAllBtn[0].setAlpha(has?1f:0.45f);favShuffleBtn[0].setAlpha(has?1f:0.45f);
   }
   empty.setText(source.isEmpty()?(favoritesOnly?"长按列表中的歌曲，加入我的喜欢":"播放列表还是空的"):"没有匹配歌曲，换个关键词试试");adapter.notifyDataSetChanged();
  };refilter[0]=filter;
  if(!favoritesOnly)list.enableReorder(matches,pulse.accent,(source,anchor,after)->{
   int first=list.getFirstVisiblePosition(),top=list.getChildCount()==0?0:list.getChildAt(0).getTop();boolean moved=service!=null && service.moveTrack(source,anchor,after);filter.run();list.setSelectionFromTop(first,top);refresh();toast(moved?"已保存播放顺序":"列表已更新，请重新拖动");return moved;
  });
  AlertDialog.Builder builder=new AlertDialog.Builder(this).setTitle(favoritesOnly?("我的喜欢"+(CloudAccount.isLoggedIn(this)?" · 云账号 "+CloudAccount.username(this):"")):"播放列表").setView(box).setNegativeButton("关闭",null);
  if(favoritesOnly){builder.setPositiveButton(CloudAccount.isLoggedIn(this)?"云端同步":"登录云同步",(d,w)->accountDialog(refilter[0]));builder.setNeutralButton("检查重复",(d,w)->reviewDuplicates());}
  if(!favoritesOnly){builder.setPositiveButton("检查重复",(d,w)->reviewQueueDuplicates());builder.setNeutralButton("清空全部",(d,w)->showStyled(new AlertDialog.Builder(this).setMessage("清空整个播放列表并停止播放？喜欢的歌曲会保留，本地文件不会删除。").setPositiveButton("清空",(a,b)->{if(service!=null){service.clear();save();title.setText("让声音有形");artist.setText("添加你喜欢的音乐");refresh();}}).setNegativeButton("取消",null).create()));}
  AlertDialog dialog=builder.create();holder[0]=dialog;dialog.setOnDismissListener(d->{list.cancelReorder();list.setDragHost(null);if(openRow[0]!=null)openRow[0].close();});
  query.addTextChangedListener(new android.text.TextWatcher(){public void beforeTextChanged(CharSequence s,int start,int count,int after){}public void onTextChanged(CharSequence s,int start,int before,int count){filter.run();}public void afterTextChanged(android.text.Editable e){}});
  LinearLayout.LayoutParams findLp=new LinearLayout.LayoutParams(dp(58),dp(44));findLp.leftMargin=dp(6);
  searchRow.addView(button("搜索",()->{filter.run();((android.view.inputmethod.InputMethodManager)getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(query.getWindowToken(),0);}),1,findLp);
  query.setOnEditorActionListener((v,action,event)->{filter.run();((android.view.inputmethod.InputMethodManager)getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(query.getWindowToken(),0);return true;});
  dialog.setOnShowListener(d->{if(!favoritesOnly)list.setDragHost(dialog.getWindow().getDecorView());dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN|WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);filter.run();});showStyled(dialog);
 }
 private void linkDialog(){EditText e=new EditText(this);e.setHint("YouTube / B站链接 / BV号 / 网易云或QQ歌单 / HTTPS直链");e.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE);UiStyle.styleInput(this,e);
  AlertDialog d=new AlertDialog.Builder(this).setTitle("导入播放链接").setMessage("支持 YouTube / B站单曲与短链、HTTPS 音频直链；如果粘贴网易云 / QQ 音乐 / 酷我 / B站收藏夹歌单链接，将自动跳转到批量歌单导入。").setView(inputBox(e)).setPositiveButton("播放 / 导入",null).setNegativeButton("取消",null).create();
  d.setOnShowListener(x->d.getButton(-1).setOnClickListener(v->{String raw=e.getText().toString().trim(),source=null,name=null,artist="网络直链";
   String low=raw.toLowerCase(Locale.ROOT);
   if(low.contains("music.163.com") || low.contains("163cn.tv") || low.contains("y.qq.com") || low.contains("kuwo.cn/playlist") || low.contains("favlist?fid=") || low.contains("medialist/detail/ml")){
    d.dismiss();PlaylistImportUi.showImportDialog(this,service,network,handler,this::refresh,raw);return;
   }
   String ytId=YtClient.extractVideoId(raw);
   java.util.regex.Matcher bv=java.util.regex.Pattern.compile("(?i)\\bBV[0-9a-z]{10}\\b").matcher(raw);
   if(ytId!=null){source="yt:"+ytId;name="YouTube 视频 · "+ytId;artist="YouTube";}
   else if(bv.find()){String id="BV"+bv.group().substring(2);java.util.regex.Matcher part=java.util.regex.Pattern.compile("[?&]p=(\\d+)").matcher(raw);source="bili:"+id+(part.find()?"?p="+part.group(1):"");name="B站视频 · "+id;artist="B站";}
   else{java.util.regex.Matcher link=java.util.regex.Pattern.compile("https://[^\\s<>\\x22，。！？）】]+").matcher(raw);
    if(!link.find()){e.setError("请粘贴 YouTube/HTTPS 链接或完整 BV号");return;}String u=link.group();Uri uri=Uri.parse(u);String host=uri.getHost();if(host==null){e.setError("链接格式不正确");return;}
    if("b23.tv".equalsIgnoreCase(host)){source="bili-link:"+u;name="B站分享视频";artist="B站";}
    else if("bilibili.com".equalsIgnoreCase(host)||host.toLowerCase(Locale.ROOT).endsWith(".bilibili.com")){e.setError("请使用包含 BV号的视频链接或 b23.tv 分享链接");return;}
    else{source=u;name=uri.getLastPathSegment();if(name==null || name.isEmpty())name="网络音频";}
   }
   if(service==null){e.setError("播放器正在初始化，请稍后再试");return;}service.add(Collections.singletonList(new PlayerService.Track(name,artist,source)));save();service.play(service.tracks.size()-1);d.dismiss();}));showStyled(d);
 }
 private void searchDialog(){
  LinearLayout box=new LinearLayout(this);box.setOrientation(LinearLayout.VERTICAL);box.setPadding(dp(16),0,dp(16),0);
  final AlertDialog[] dlgRef=new AlertDialog[1];
  Button guessBtn=button("猜你喜欢 · 根据我的口味推荐好歌",()->{if(dlgRef[0]!=null)dlgRef[0].dismiss();recommendations(1);});
  LinearLayout.LayoutParams gp=new LinearLayout.LayoutParams(-1,dp(40));gp.setMargins(dp(4),dp(4),dp(4),dp(4));box.addView(guessBtn,gp);
  Button extBtn=button("批量导入网易云 / QQ / 其他软件歌单",()->{if(dlgRef[0]!=null)dlgRef[0].dismiss();externalPlaylistDialog();});
  LinearLayout.LayoutParams ep=new LinearLayout.LayoutParams(-1,dp(40));ep.setMargins(dp(4),dp(2),dp(4),dp(6));box.addView(extBtn,ep);
  if(lastSearchItems!=null && !lastSearchItems.isEmpty()){
   Button prevSearchBtn=button("返回上次搜索："+lastSearchQuery+"（"+lastSearchItems.size()+" 首）",()->{
    if(dlgRef[0]!=null)dlgRef[0].dismiss();
    showSearchResultsDialog(lastSearchQuery,lastSearchMode,lastSearchItems,lastSearchYt,lastSearchBili,lastSearchNextBiliPage,lastSearchYtToken);
   });
   prevSearchBtn.setSingleLine(true);prevSearchBtn.setEllipsize(android.text.TextUtils.TruncateAt.END);
   LinearLayout.LayoutParams pp=new LinearLayout.LayoutParams(-1,dp(40));pp.setMargins(dp(4),0,dp(4),dp(6));box.addView(prevSearchBtn,pp);
  }
  EditText e=styledInput("歌名或歌手（如 Justin Bieber / 素颜）");box.addView(e);
  final int[] mode={0};
  final String[] modeLabels={"音源：智能双源（油管 + B站）","音源：仅 YouTube（油管）","音源：仅 B站"};
  Button modeBtn=button(modeLabels[0],()->{});
  modeBtn.setOnClickListener(v->{mode[0]=(mode[0]+1)%3;modeBtn.setText(modeLabels[mode[0]]);});
  LinearLayout.LayoutParams mp=new LinearLayout.LayoutParams(-1,dp(38));mp.setMargins(dp(4),dp(4),dp(4),dp(4));box.addView(modeBtn,mp);
  LinearLayout artists1=new LinearLayout(this);box.addView(artists1);
  addButton(artists1,button("Justin Bieber",()->{e.setText("Justin Bieber");search("Justin Bieber",mode[0]);}));
  addButton(artists1,button("周杰伦",()->{e.setText("周杰伦");search("周杰伦",mode[0]);}));
  LinearLayout artists2=new LinearLayout(this);box.addView(artists2);
  addButton(artists2,button("李荣浩",()->{e.setText("李荣浩");search("李荣浩",mode[0]);}));
  addButton(artists2,button("洛天依",()->{e.setText("洛天依");search("洛天依",mode[0]);}));
  AlertDialog d=new AlertDialog.Builder(this).setTitle("双源音乐搜索（油管 + B站）")
   .setMessage("单次拉取 50+ 条并支持无限翻页加载；自动把歌曲排在前面、过滤杂乱教程。开不开 VPN 都能听！")
   .setView(box).setPositiveButton("搜索",null).setNegativeButton("关闭",null).create();
  dlgRef[0]=d;
  d.setOnShowListener(x->d.getButton(-1).setOnClickListener(v->{String q=e.getText().toString().trim();if(q.isEmpty()){e.setError("输入歌名或歌手");return;}search(q,mode[0]);}));showStyled(d);
 }
 private void search(String q){search(q,0);}
 private void search(String q,int mode){
  ProgressDialog progress=showProgress("正在双源查找 "+q+"（多页加载中）…",true);
  network.execute(()->{
   final List<PlayerService.Track> ytList=Collections.synchronizedList(new ArrayList<>()),biliList=Collections.synchronizedList(new ArrayList<>());
   final java.util.concurrent.atomic.AtomicReference<String> ytToken=new java.util.concurrent.atomic.AtomicReference<>("");
   Thread ytThread=null,biliThread=null;
   if(mode==0 || mode==1){
    ytThread=new Thread(()->{try{YtClient.SearchPage p=YtClient.searchPage(q,null,30,mode==1?8000:4800);ytList.addAll(p.tracks);ytToken.set(p.continuationToken==null?"":p.continuationToken);}catch(Exception ignored){}},"pulse-yt-search");
    ytThread.start();
   }
   if(mode==0 || mode==2){
    biliThread=new Thread(()->{try{biliList.addAll(BiliClient.searchPages(q,1,2,45,mode==2?9000:6000));}catch(Exception ignored){}},"pulse-bili-search");
    biliThread.start();
   }
   try{if(ytThread!=null)ytThread.join(mode==1?9500L:6500L);}catch(InterruptedException ignored){}
   try{if(biliThread!=null)biliThread.join(mode==2?12000L:8000L);}catch(InterruptedException ignored){}
   ArrayList<PlayerService.Track> ytSnap,biliSnap;
   synchronized(ytList){ytSnap=new ArrayList<>(ytList);}
   synchronized(biliList){biliSnap=new ArrayList<>(biliList);}
   ArrayList<PlayerService.Track> rankedYt=MusicRecommendations.rankSearchTracks(ytSnap,q);
   ArrayList<PlayerService.Track> rankedBili=MusicRecommendations.rankSearchTracks(biliSnap,q);
   ArrayList<PlayerService.Track> combined=new ArrayList<>();
   int max=Math.max(rankedYt.size(),rankedBili.size());
   for(int i=0;i<max;i++){
    if(i<rankedYt.size())combined.add(rankedYt.get(i));
    if(i<rankedBili.size())combined.add(rankedBili.get(i));
   }
   final int ytN=rankedYt.size(),biliN=rankedBili.size();
   final String nextYtToken=ytToken.get()==null?"":ytToken.get();
   handler.post(()->{
    if(isFinishing() || isDestroyed())return;
    if(!progress.isShowing())return;
    dismissProgress(progress);
    if(combined.isEmpty()){
     toast("油管与 B站均未返回结果，请检查网络连接后重试");
     return;
    }
    showSearchResultsDialog(q,mode,combined,ytN,biliN,3,nextYtToken);
   });
  });
 }
 private void showSearchResultsDialog(final String q,final int mode,final ArrayList<PlayerService.Track> items,int initYt,int initBili,int nextBiliPageInit,String initYtToken){
  final int[] ytTotal={initYt},biliTotal={initBili},nextBiliPage={nextBiliPageInit};
  final String[] ytNextToken={initYtToken==null?"":initYtToken};
  final boolean[] loadingMore={false},playingFromThisSearch={false};
  final AlertDialog[] dialogHolder=new AlertDialog[1];
  lastSearchQuery=q;lastSearchMode=mode;lastSearchItems=items;
  lastSearchYt=initYt;lastSearchBili=initBili;lastSearchNextBiliPage=nextBiliPageInit;lastSearchYtToken=ytNextToken[0];
  final Set<String> seenUrls=new HashSet<>();for(PlayerService.Track t:items)seenUrls.add(t.url);

  LinearLayout box=new LinearLayout(this);box.setOrientation(LinearLayout.VERTICAL);box.setPadding(dp(12),dp(4),dp(12),dp(4));
  final TextView statView=text("",11,0xffaaaaaa);UiStyle.applyTabular(statView);statView.setPadding(dp(4),dp(2),dp(4),dp(6));box.addView(statView);
  Runnable syncStat=()->{
   String src=ytTotal[0]>0 && biliTotal[0]>0?("油管 "+ytTotal[0]+" / B站 "+biliTotal[0]):(ytTotal[0]>0?("油管 "+ytTotal[0]):("B站 "+biliTotal[0]));
   statView.setText("已加载 "+items.size()+" 首（"+src+"） · 点击单首播放 · 长按更多操作");
  };
  syncStat.run();

  ListView list=new ListView(this);styleListDivider(list);
  int height=Math.max(dp(220),Math.min(dp(460),getResources().getDisplayMetrics().heightPixels*11/20));
  box.addView(list,new LinearLayout.LayoutParams(-1,height));
  final BaseAdapter adapter=new BaseAdapter(){
   public int getCount(){return items.size();}
   public Object getItem(int n){return items.get(n);}
   public long getItemId(int n){return n;}
   public View getView(int n,View reused,ViewGroup parent){
    TextView tv=reused instanceof TextView?(TextView)reused:new TextView(MainActivity.this);
    PlayerService.Track t=items.get(n);
    boolean cur=isCurrentTrack(t);
    String tag=t.url.startsWith("yt:")?"[油管] ":"[B站] ";
    String dur=t.expectedMs>0?(" · "+clock(t.expectedMs)):"";
    tv.setText(UiStyle.twoLineText((cur?"▶  ":"")+(n+1)+". "+tag+t.title,t.artist+dur,Color.WHITE,UiStyle.TEXT_SUB));
    tv.setTextSize(13);tv.setLineSpacing(0,1.15f);tv.setPadding(dp(10),dp(9),dp(10),dp(9));
    UiStyle.applyTabular(tv);
    return tv;
   }
  };
  list.setAdapter(adapter);
  LinearLayout actions=new LinearLayout(this);
  LinearLayout.LayoutParams actLp=new LinearLayout.LayoutParams(-1,-2);actLp.topMargin=dp(6);
  box.addView(actions,actLp);
  Button playAllRes=button("连播全部结果",()->{
   if(service==null || items.isEmpty())return;
   if(service.playbackMode()==PlaybackOrder.ONE)service.setPlaybackMode(PlaybackOrder.LIST);
   service.playPlaylist(items,0);save();playingFromThisSearch[0]=true;refresh();
   toast("已连播全部 "+items.size()+" 首搜索结果");
   if(dialogHolder[0]!=null)dialogHolder[0].dismiss();
  });
  Button appendAllRes=button("全部加入列表",()->{
   if(service==null || items.isEmpty())return;
   int added=service.addUnique(items);save();refresh();
   toast(added>0?"已加入 "+added+" 首到播放列表":"搜索结果已在播放列表中");
  });
  LinearLayout.LayoutParams rb1=new LinearLayout.LayoutParams(0,dp(40),1);rb1.rightMargin=dp(4);
  LinearLayout.LayoutParams rb2=new LinearLayout.LayoutParams(0,dp(40),1);rb2.leftMargin=dp(4);
  actions.addView(playAllRes,rb1);actions.addView(appendAllRes,rb2);

  AlertDialog.Builder builder=new AlertDialog.Builder(this).setTitle("搜索："+q).setView(box)
   .setPositiveButton("加载更多（+40条）",null)
   .setNegativeButton("关闭",null);
  if(!q.contains("歌曲") && !q.contains("原唱")){
   builder.setNeutralButton("加「歌曲/原唱」精搜",(d,w)->search(q+" 歌曲 原唱",mode));
  }
  final AlertDialog dialog=builder.create();
  dialogHolder[0]=dialog;
  final Runnable liveSync=adapter::notifyDataSetChanged;
  if(service!=null)service.addListener(liveSync);
  dialog.setOnDismissListener(d->{if(service!=null)service.removeListener(liveSync);});
  list.setOnItemClickListener((a,v,n,k)->{
   if(service==null || n<0 || n>=items.size())return;
   service.playTrack(items.get(n));save();playingFromThisSearch[0]=false;refresh();adapter.notifyDataSetChanged();
  });
  list.setOnItemLongClickListener((a,v,n,k)->{
   if(n<0 || n>=items.size())return true;
   final PlayerService.Track t=items.get(n);
   showStyled(new AlertDialog.Builder(this).setTitle(t.title).setItems(new String[]{"仅加入当前播放列表","加入我的喜欢","加入歌单"},(d,w)->{
    if(service==null)return;
    if(w==0){int added=service.addUnique(Collections.singletonList(t));save();toast(added>0?"已加入播放列表末尾":"这首歌已在播放列表中");}
    else if(w==1){if(service.canFavorite(t))toggleLike(t);else toast("可先点播放展开后再加入我的喜欢");}
    else{if(service.canFavorite(t))choosePlaylist(t);else toast("可先点播放展开后再加入歌单");}
   }).setNegativeButton("取消",null).create());
   return true;
  });
  dialog.setOnShowListener(d->{
   final Button moreBtn=dialog.getButton(DialogInterface.BUTTON_POSITIVE);
   moreBtn.setOnClickListener(v->{
    if(loadingMore[0])return;
    loadingMore[0]=true;moreBtn.setText("正在加载更多…");
    final int bPage=nextBiliPage[0];final String yTok=ytNextToken[0];
    network.execute(()->{
     final List<PlayerService.Track> moreYt=Collections.synchronizedList(new ArrayList<>()),moreBili=Collections.synchronizedList(new ArrayList<>());
     final java.util.concurrent.atomic.AtomicReference<String> nextTok=new java.util.concurrent.atomic.AtomicReference<>("");
     Thread tYt=null,tBili=null;
     if((mode==0 || mode==1) && !yTok.isEmpty()){
      tYt=new Thread(()->{try{YtClient.SearchPage p=YtClient.searchPage(q,yTok,28,5500);moreYt.addAll(p.tracks);nextTok.set(p.continuationToken==null?"":p.continuationToken);}catch(Exception ignored){}},"pulse-yt-more");
      tYt.start();
     }
     if(mode==0 || mode==2){
      tBili=new Thread(()->{try{moreBili.addAll(BiliClient.searchPages(q,bPage,2,42,6500));}catch(Exception ignored){}},"pulse-bili-more");
      tBili.start();
     }
     try{if(tYt!=null)tYt.join(7000L);}catch(InterruptedException ignored){}
     try{if(tBili!=null)tBili.join(8500L);}catch(InterruptedException ignored){}
     ArrayList<PlayerService.Track> mYtSnap,mBiliSnap;
     synchronized(moreYt){mYtSnap=new ArrayList<>(moreYt);}
     synchronized(moreBili){mBiliSnap=new ArrayList<>(moreBili);}
     ArrayList<PlayerService.Track> rYt=MusicRecommendations.rankSearchTracks(mYtSnap,q);
     ArrayList<PlayerService.Track> rBili=MusicRecommendations.rankSearchTracks(mBiliSnap,q);
     final String nextYtStr=nextTok.get()==null?"":nextTok.get();
     handler.post(()->{
      loadingMore[0]=false;
      if(isFinishing() || isDestroyed() || !dialog.isShowing())return;
      int added=0,addYt=0,addBili=0,mx=Math.max(rYt.size(),rBili.size());
      ArrayList<PlayerService.Track> newlyAdded=new ArrayList<>();
      for(int i=0;i<mx;i++){
       if(i<rYt.size() && seenUrls.add(rYt.get(i).url)){items.add(rYt.get(i));newlyAdded.add(rYt.get(i));added++;addYt++;}
       if(i<rBili.size() && seenUrls.add(rBili.get(i).url)){items.add(rBili.get(i));newlyAdded.add(rBili.get(i));added++;addBili++;}
      }
      ytTotal[0]+=addYt;biliTotal[0]+=addBili;
      if(mode==0 || mode==2)nextBiliPage[0]+=2;
      ytNextToken[0]=nextYtStr;
      lastSearchYt=ytTotal[0];lastSearchBili=biliTotal[0];lastSearchNextBiliPage=nextBiliPage[0];lastSearchYtToken=ytNextToken[0];
      if(playingFromThisSearch[0] && service!=null && !newlyAdded.isEmpty()){service.addUnique(newlyAdded);save();}
      adapter.notifyDataSetChanged();syncStat.run();
      moreBtn.setText(added>0?"加载更多（+40条）":"已无更多结果");
      if(added>0)toast("又加载了 "+added+" 条结果（共 "+items.size()+" 条）");
      else toast("没有更多新结果了，试试换关键词或点「加歌曲/原唱精搜」");
     });
    });
   });
  });
  showStyled(dialog);
 }
 private void save(){if(service!=null)service.savePlayback();}
}
