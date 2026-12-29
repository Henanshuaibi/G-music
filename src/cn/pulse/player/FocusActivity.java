package cn.pulse.player;
import android.app.Activity;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.os.*;
import android.text.TextUtils;
import android.view.*;
import android.widget.*;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 横屏影院专注模式：
 * 居中旋转高清 CD + 外圈放射点阵脉冲环 + 左右对称竖向点缀声波翼 + 底部极简「歌手 - 歌名」与超细可拖动进度条。
 * 单击轻切换播放/暂停，双击退出横屏。
 */
public final class FocusActivity extends Activity {
 private PulseView visual;private ImageView backdrop;private TextView topLyric,titleView,timeView;private SlimProgressBar progressBar;
 private PlayerService service;private boolean bound,resumed,dragging;
 private Bitmap lastSrc,renderedBg;private int lastBlur=-1,backdropGen=0;
 private final Handler handler=new Handler(Looper.getMainLooper());
 private final UiStyle.VolumeHud volumeHud=new UiStyle.VolumeHud(this,handler);
 private final ExecutorService blurPool=Executors.newSingleThreadExecutor();

 private final Runnable hudTick=new Runnable(){
  public void run(){
   if(!resumed || service==null)return;
   refreshHud();
   if(service.playing())handler.postDelayed(this,180L);
  }
 };
 private final Runnable playerChanged=()->{
  if(!resumed || service==null)return;
  applyVisualCover();
  boolean isPlaying=service.playing();
  syncKeepScreenOn(isPlaying && !service.sleepModeActive());
  visual.attach(service,isPlaying);
  refreshHud();
  handler.removeCallbacks(hudTick);
  if(isPlaying)handler.postDelayed(hudTick,180L);
 };
 private void syncKeepScreenOn(boolean keep){
  if(keep)getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
  else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
 }
 private final ServiceConnection connection=new ServiceConnection(){
  public void onServiceConnected(ComponentName n,IBinder b){if(service!=null)service.removeListener(playerChanged);service=((PlayerService.LocalBinder)b).get();if(resumed)service.addListener(playerChanged);playerChanged.run();}
  public void onServiceDisconnected(ComponentName n){if(service!=null)service.removeListener(playerChanged);service=null;syncKeepScreenOn(false);visual.release();handler.removeCallbacks(hudTick);}
 };

 private int dp(float x){return (int)(x*getResources().getDisplayMetrics().density+.5f);}

 public void onCreate(Bundle state){
  super.onCreate(state);
  getWindow().setStatusBarColor(Color.BLACK);getWindow().setNavigationBarColor(Color.BLACK);
  if(Build.VERSION.SDK_INT>=28){WindowManager.LayoutParams p=getWindow().getAttributes();p.layoutInDisplayCutoutMode=WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;getWindow().setAttributes(p);}

  FrameLayout host=new FrameLayout(this);host.setBackgroundColor(0xff0b090a);
  backdrop=new ImageView(this);backdrop.setScaleType(ImageView.ScaleType.CENTER_CROP);backdrop.setVisibility(View.GONE);
  host.addView(backdrop,new FrameLayout.LayoutParams(-1,-1));

  // Subtle dark studio vignette so edges stay moody and the crisp white/accent visualizer pops
  View vignette=new View(this);
  GradientDrawable vg=new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,new int[]{0x88080709,0x58080709,0xaa080709});
  vignette.setBackground(vg);
  host.addView(vignette,new FrameLayout.LayoutParams(-1,-1));

  visual=new PulseView(this);visual.setBackgroundColor(Color.TRANSPARENT);visual.showLabel=false;visual.landscapeStudio=true;
  ThemePack pack=ThemePack.active(this);if(pack!=null)visual.accent=pack.accent;
  visual.setSingleTapAction(()->{if(service!=null && (!service.tracks.isEmpty() || service.isAmbientOnlyActive())){visual.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);service.toggle();}});
  visual.setDoubleTapAction(this::finish);
  visual.setSwipeActions(()->{if(service!=null && !service.tracks.isEmpty())service.next(1);},()->{if(service!=null && !service.tracks.isEmpty())service.next(-1);});
  host.addView(visual,new FrameLayout.LayoutParams(-1,-1));

  // Subtle top-center synced lyric line (or clean G music micro-badge)
  topLyric=new TextView(this);topLyric.setText("G music");topLyric.setTextSize(12);topLyric.setTextColor(0x99eeeeee);
  topLyric.setGravity(Gravity.CENTER);topLyric.setSingleLine(true);topLyric.setEllipsize(TextUtils.TruncateAt.END);
  topLyric.setTypeface(Typeface.create("sans-serif-light",0));
  FrameLayout.LayoutParams topLp=new FrameLayout.LayoutParams(-1,-2,Gravity.TOP|Gravity.CENTER_HORIZONTAL);
  topLp.topMargin=dp(12);topLp.leftMargin=topLp.rightMargin=dp(56);
  host.addView(topLyric,topLp);

  // Bottom studio HUD: centered "Artist - Song", right-aligned "01:22 - 03:39", ultra-thin sleek seek bar
  LinearLayout hud=new LinearLayout(this);hud.setOrientation(LinearLayout.VERTICAL);
  hud.setPadding(dp(48),0,dp(48),dp(14));
  titleView=new TextView(this);titleView.setText("G music");titleView.setTextSize(16);titleView.setTextColor(0xf2ffffff);
  titleView.setGravity(Gravity.CENTER);titleView.setSingleLine(true);titleView.setEllipsize(TextUtils.TruncateAt.END);
  titleView.setTypeface(Typeface.create("sans-serif-light",0));
  hud.addView(titleView,new LinearLayout.LayoutParams(-1,-2));

  timeView=new TextView(this);timeView.setText("00:00 - 00:00");timeView.setTextSize(11);timeView.setTextColor(0xddffffff);
  timeView.setGravity(Gravity.RIGHT);timeView.setSingleLine(true);
  timeView.setTypeface(Typeface.create("sans-serif-medium",0));
  timeView.setFontFeatureSettings("tnum");
  LinearLayout.LayoutParams timeLp=new LinearLayout.LayoutParams(-1,-2);timeLp.topMargin=dp(2);
  hud.addView(timeView,timeLp);

  progressBar=new SlimProgressBar(this);
  progressBar.setOnScrubListener((ms,active)->{
   if(service!=null && service.isAmbientOnlyActive()){dragging=false;return;}
   dragging=active;
   if(service!=null){
    String ts=clock2(ms)+" - "+clock2(service.duration());
    if(!ts.contentEquals(timeView.getText()))timeView.setText(ts);
    LrcLyrics lrc=service.lyrics();
    if(lrc!=null && !lrc.isEmpty()){
     String ln=lrc.lineAt(Math.max(0,ms+service.lyricShiftMs())).replace('\n',' ');
     if(!ln.isEmpty() && !ln.contentEquals(topLyric.getText()))topLyric.setText(ln);
    }
   }
  });
  progressBar.setOnSeekListener(ms->{dragging=false;if(service!=null && !service.isAmbientOnlyActive())service.seek(ms);refreshHud();});
  hud.addView(progressBar,new LinearLayout.LayoutParams(-1,dp(30)));

  host.addView(hud,new FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM));
  if(Build.VERSION.SDK_INT>=30){
   host.setOnApplyWindowInsetsListener((v,insets)->{
    android.graphics.Insets cut=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
    int hPad=Math.max(dp(48),Math.max(cut.left,cut.right)+dp(16));
    hud.setPadding(hPad,0,hPad,Math.max(dp(14),cut.bottom+dp(8)));
    topLp.topMargin=Math.max(dp(12),cut.top+dp(6));
    topLp.leftMargin=topLp.rightMargin=Math.max(dp(56),Math.max(cut.left,cut.right)+dp(16));
    topLyric.setLayoutParams(topLp);
    return insets;
   });
  }
  setContentView(host);
  hideBars();
  bound=bindService(new Intent(this,PlayerService.class),connection,BIND_AUTO_CREATE);
 }

 private void applyVisualCover(){
  CoverArt.Settings cs=CoverArt.Settings.load(this);
  CoverArt.Result cov=service==null?null:service.currentCover();
  ThemePack pack=ThemePack.active(this);
  int baseAccent=pack==null?0xffffffff:pack.accent;
  int accent=(cs.dynamicColor && cov!=null)?cov.accentColor:baseAccent;
  visual.accent=accent;
  progressBar.setAccentColor(accent);
  visual.setCoverArt(cov==null?null:cov.square,true,cs.discSize);
  if(cs.mode!=CoverArt.MODE_OFF && cov!=null && cov.square!=null && !cov.square.isRecycled()){
   final Bitmap src=cov.square;
   final int blur=Math.max(45,cs.blur);
   final float alpha=Math.max(0.28f,cs.opacity/100f);
   backdrop.setAlpha(alpha);
   if(lastSrc==src && lastBlur==blur && renderedBg!=null && !renderedBg.isRecycled()){
    backdrop.setImageBitmap(renderedBg);
    backdrop.setVisibility(View.VISIBLE);
   }else{
    final int gen=++backdropGen;
    blurPool.execute(()->{
     final Bitmap out=CoverArt.makeAmbientBackdrop(src,blur);
     handler.post(()->{
      if(gen!=backdropGen || isFinishing() || isDestroyed())return;
      lastSrc=src;lastBlur=blur;renderedBg=out;
      if(out!=null && !out.isRecycled()){backdrop.setImageBitmap(out);backdrop.setVisibility(View.VISIBLE);}
     });
    });
   }
  }else{backdropGen++;backdrop.setVisibility(View.GONE);}
 }

 private void refreshHud(){
  if(service==null)return;
  PlayerService.Track t=service.current();
  if(t==null){
   titleView.setText("G music");timeView.setText("00:00 - 00:00");topLyric.setText("左右滑切歌 · 双击退出横屏");
   progressBar.setProgress(0,0);return;
  }
  String art=t.artist==null?"":t.artist.replaceFirst("^(?:B站|YouTube)\\s*·\\s*","").trim();
  String fullTitle=(art.isEmpty() || t.title.contains(art))?t.title:(art+" - "+t.title);
  if(!fullTitle.contentEquals(titleView.getText()))titleView.setText(fullTitle);
  if(dragging || (progressBar!=null && progressBar.isDragging()))return;
  boolean isAmb=service.isAmbientOnlyActive();
  int pos=service.position(),dur=service.duration();
  String ts=isAmb?"纯声景实时合成":(clock2(pos)+" - "+clock2(dur));
  if(!ts.contentEquals(timeView.getText()))timeView.setText(ts);
  progressBar.setProgress(isAmb?0:pos,isAmb?0:dur);

  LrcLyrics lrc=service.lyrics();
  String topText="G music";
  if(!isAmb && lrc!=null && !lrc.isEmpty()){
   String ln=lrc.lineAt(Math.max(0,pos+service.lyricShiftMs())).replace('\n',' ');
   if(!ln.isEmpty())topText=ln;
  }else if(service.sleepTimerActive()){
   topText="睡眠 · "+service.sleepTimerSummary();
  }else if(service.studyModeActive()){
   topText=StudyMode.compactSummary(this);
  }
  if(!topText.contentEquals(topLyric.getText()))topLyric.setText(topText);
 }

 private static String clock2(int ms){int sec=Math.max(0,ms/1000);return String.format(Locale.ROOT,"%02d:%02d",sec/60,sec%60);}

 private void hideBars(){if(Build.VERSION.SDK_INT>=30){getWindow().setDecorFitsSystemWindows(false);WindowInsetsController controller=getWindow().getInsetsController();if(controller!=null){controller.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);controller.hide(WindowInsets.Type.systemBars());}}else getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN|View.SYSTEM_UI_FLAG_HIDE_NAVIGATION|View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY|View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN|View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION|View.SYSTEM_UI_FLAG_LAYOUT_STABLE);}
 public boolean onKeyDown(int keyCode,KeyEvent event){
  if((keyCode==KeyEvent.KEYCODE_VOLUME_UP || keyCode==KeyEvent.KEYCODE_VOLUME_DOWN) && service!=null){
   if(service.adjustUacVolumeByKey(keyCode==KeyEvent.KEYCODE_VOLUME_UP?1:-1)){
    int curVol=UsbExclusive.uacVolume(this),cap=SleepMode.effectiveUacCap(this);
    boolean hitCap=keyCode==KeyEvent.KEYCODE_VOLUME_UP && cap<100 && curVol>=cap;
    volumeHud.show("USB 音量  "+UsbExclusive.uacVolumeLabel(curVol)+(hitCap?SleepMode.uacCapTag(this):""));
    return true;
   }
   if(keyCode==KeyEvent.KEYCODE_VOLUME_UP && SleepMode.isActive(this)){
    android.media.AudioManager am=(android.media.AudioManager)getSystemService(AUDIO_SERVICE);
    if(SleepMode.wouldExceedSystemCap(this,am)){
     volumeHud.show("睡眠音量锁保护中（上限 "+SleepMode.volCapPct(this)+"%）");
     return true;
    }
   }
  }
  return super.onKeyDown(keyCode,event);
 }
 public void onWindowFocusChanged(boolean focus){super.onWindowFocusChanged(focus);if(focus)hideBars();}
 protected void onResume(){super.onResume();visual.reloadVisualSettings();resumed=true;hideBars();if(service!=null)service.addListener(playerChanged);playerChanged.run();}
 protected void onPause(){resumed=false;syncKeepScreenOn(false);volumeHud.clear();handler.removeCallbacks(hudTick);if(service!=null)service.removeListener(playerChanged);visual.release();super.onPause();}
 protected void onDestroy(){resumed=false;volumeHud.clear();backdropGen++;blurPool.shutdownNow();handler.removeCallbacks(hudTick);if(service!=null)service.removeListener(playerChanged);visual.release();if(bound)unbindService(connection);super.onDestroy();}
}
