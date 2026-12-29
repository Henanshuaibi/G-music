package cn.pulse.player;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.view.*;
import android.widget.*;

/**
 * 桌面悬浮歌词引擎（基于 SYSTEM_ALERT_WINDOW）：
 * - 切到微信、浏览器或任意应用时，在屏幕上方实时跟随显示单行/双行同步歌词（含双语翻译）；
 * - 支持自由拖动位置（自动记忆坐标）、一键锁定触摸穿透（不挡底层操作）、自定义字号、底栏透明度与文字配色；
 * - 暂停/无曲目时自动隐身，绝不常驻遮挡屏幕。
 */
public final class FloatingLyrics {
 private static final String PREFS="floating_lyrics";
 public static final String[] COLOR_NAMES={"纯白（默认）","暖金微光","冰青透亮","樱花粉韵","跟随主题色"};
 public static final int[] COLOR_VALUES={0xffffffff,0xffffe5a3,0xff9befff,0xffffb8df,0};

 private FloatingLyrics(){}

 public static final class Config {
  public final boolean enabled,locked,twoLines;
  public final int fontSp,bgAlpha,colorIndex,posX,posY;
  public Config(boolean enabled,boolean locked,boolean twoLines,int fontSp,int bgAlpha,int colorIndex,int posX,int posY){
   this.enabled=enabled;this.locked=locked;this.twoLines=twoLines;
   this.fontSp=clamp(fontSp,12,24);this.bgAlpha=clamp(bgAlpha,0,85);
   this.colorIndex=clamp(colorIndex,0,COLOR_NAMES.length-1);
   this.posX=clamp(posX,-1200,1200);this.posY=clamp(posY,-1,3200);
  }
  public static final Config DEFAULT=new Config(false,false,true,16,52,0,0,-1);
  public Config withEnabled(boolean v){return new Config(v,locked,twoLines,fontSp,bgAlpha,colorIndex,posX,posY);}
  public Config withLocked(boolean v){return new Config(enabled,v,twoLines,fontSp,bgAlpha,colorIndex,posX,posY);}
  public Config withPosition(int x,int y){return new Config(enabled,locked,twoLines,fontSp,bgAlpha,colorIndex,x,y);}
  public int resolveColor(int themeAccent){
   int c=COLOR_VALUES[colorIndex];
   return c==0?(0xff000000|(themeAccent&0xffffff)):c;
  }
  public void save(Context c){
   c.getSharedPreferences(PREFS,0).edit()
    .putBoolean("enabled",enabled).putBoolean("locked",locked).putBoolean("twoLines",twoLines)
    .putInt("fontSp",fontSp).putInt("bgAlpha",bgAlpha).putInt("colorIndex",colorIndex)
    .putInt("posX",posX).putInt("posY",posY).apply();
  }
  public static Config load(Context c){
   SharedPreferences p=c.getSharedPreferences(PREFS,0);
   return new Config(
    p.getBoolean("enabled",DEFAULT.enabled),
    p.getBoolean("locked",DEFAULT.locked),
    p.getBoolean("twoLines",DEFAULT.twoLines),
    p.getInt("fontSp",DEFAULT.fontSp),
    p.getInt("bgAlpha",DEFAULT.bgAlpha),
    p.getInt("colorIndex",DEFAULT.colorIndex),
    p.getInt("posX",DEFAULT.posX),
    p.getInt("posY",DEFAULT.posY)
   );
  }
  private static int clamp(int v,int lo,int hi){return Math.max(lo,Math.min(hi,v));}
 }

 public static boolean canDrawOverlays(Context c){
  return Build.VERSION.SDK_INT<23 || Settings.canDrawOverlays(c);
 }
 public static Intent permissionIntent(Context c){
  return new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,Uri.parse("package:"+c.getPackageName()));
 }

 /** Managed by PlayerService on the main thread. */
 public static final class Controller {
  private final PlayerService service;
  private final Handler main;
  private WindowManager wm;
  private LinearLayout root,toolsRow;
  private TextView line1,line2;
  private WindowManager.LayoutParams lp;
  private boolean attached;
  private boolean screenOff;
  private BroadcastReceiver screenReceiver;
  private Config config;
  private final Runnable hideTools=()->{if(toolsRow!=null)toolsRow.setVisibility(View.GONE);};
  private final Runnable tick=new Runnable(){
   public void run(){
    if(!attached || screenOff || !isScreenInteractive())return;
    renderText();
    if(service.playing())main.postDelayed(this,180L);
   }
  };

  public Controller(PlayerService service,Handler main){
   this.service=service;this.main=main;
  }

  private boolean isScreenInteractive(){
   PowerManager pm=(PowerManager)service.getSystemService(Context.POWER_SERVICE);
   return pm==null || pm.isInteractive();
  }

  public void sync(){
   if(service==null)return;
   config=Config.load(service);
   boolean want=config.enabled && canDrawOverlays(service) && service.current()!=null && !service.isAmbientOnlyActive() && (service.playing() || service.playRequested());
   if(!want){detach();return;}
   if(!attached){
    if(!attach())return;
   }else{
    applyStyleAndFlags();
   }
   screenOff=!isScreenInteractive();
   main.removeCallbacks(tick);
   if(!screenOff){
    renderText();
    if(service.playing())main.postDelayed(tick,180L);
   }
  }

  public void detach(){
   main.removeCallbacks(tick);main.removeCallbacks(hideTools);
   if(screenReceiver!=null){
    try{service.unregisterReceiver(screenReceiver);}catch(Exception ignored){}
    screenReceiver=null;
   }
   if(attached && wm!=null && root!=null){
    try{wm.removeViewImmediate(root);}catch(Exception ignored){try{wm.removeView(root);}catch(Exception ig2){}}
   }
   attached=false;screenOff=false;root=null;toolsRow=null;line1=null;line2=null;lp=null;
  }

  private int dp(float x){return (int)(x*service.getResources().getDisplayMetrics().density+.5f);}

  private boolean attach(){
   try{
    wm=(WindowManager)service.getSystemService(Context.WINDOW_SERVICE);
    if(wm==null)return false;
    DisplayMetrics dm=service.getResources().getDisplayMetrics();
    int width=Math.min(dm.widthPixels-dp(20),dp(360));
    int initY=config.posY>=0?config.posY:Math.max(dp(44),dm.heightPixels/9);
    lp=new WindowManager.LayoutParams(
     width,WindowManager.LayoutParams.WRAP_CONTENT,
     Build.VERSION.SDK_INT>=26?WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY:WindowManager.LayoutParams.TYPE_PHONE,
     layoutFlags(config.locked),PixelFormat.TRANSLUCENT
    );
    lp.gravity=Gravity.TOP|Gravity.CENTER_HORIZONTAL;
    lp.x=config.posX;lp.y=initY;
    lp.alpha=overlayAlpha(service,config.locked);

    root=new LinearLayout(service);root.setOrientation(LinearLayout.VERTICAL);root.setGravity(Gravity.CENTER_HORIZONTAL);
    root.setPadding(dp(12),dp(7),dp(12),dp(7));

    line1=new TextView(service);line1.setGravity(Gravity.CENTER);line1.setMaxLines(2);
    line1.setEllipsize(TextUtils.TruncateAt.END);line1.setTypeface(Typeface.create("sans-serif-medium",0));
    line1.setShadowLayer(4f,0f,1.5f,0xdd000000);
    root.addView(line1,new LinearLayout.LayoutParams(-1,-2));

    line2=new TextView(service);line2.setGravity(Gravity.CENTER);line2.setMaxLines(1);
    line2.setEllipsize(TextUtils.TruncateAt.END);line2.setShadowLayer(3f,0f,1f,0xcc000000);
    line2.setPadding(0,dp(2),0,0);
    root.addView(line2,new LinearLayout.LayoutParams(-1,-2));

    toolsRow=new LinearLayout(service);toolsRow.setOrientation(LinearLayout.HORIZONTAL);
    toolsRow.setGravity(Gravity.CENTER);toolsRow.setPadding(0,dp(5),0,0);toolsRow.setVisibility(View.GONE);
    toolsRow.addView(miniBtn("🔒 锁定穿透",()->{
     Config next=Config.load(service).withLocked(true);next.save(service);
     Toast.makeText(service,"悬浮歌词已锁定穿透（可在 G music 歌词设置中解锁）",Toast.LENGTH_SHORT).show();
     sync();
    }));
    toolsRow.addView(miniBtn("✕ 关闭",()->{
     Config next=Config.load(service).withEnabled(false);next.save(service);
     sync();
    }));
    root.addView(toolsRow,new LinearLayout.LayoutParams(-2,-2));

    root.setOnTouchListener(new View.OnTouchListener(){
     float startRawX,startRawY;int startX,startY;boolean dragged;
     public boolean onTouch(View v,MotionEvent e){
      if(config==null || config.locked || lp==null || wm==null)return false;
      int act=e.getActionMasked();
      if(act==MotionEvent.ACTION_DOWN){
       startRawX=e.getRawX();startRawY=e.getRawY();startX=lp.x;startY=lp.y;dragged=false;
       return true;
      }else if(act==MotionEvent.ACTION_MOVE){
       float dx=e.getRawX()-startRawX,dy=e.getRawY()-startRawY;
       if(Math.abs(dx)>dp(6) || Math.abs(dy)>dp(6))dragged=true;
       if(dragged){
        DisplayMetrics m=service.getResources().getDisplayMetrics();
        lp.x=Math.max(-m.widthPixels/2,Math.min(m.widthPixels/2,startX+(int)dx));
        lp.y=Math.max(dp(12),Math.min(m.heightPixels-dp(64),startY+(int)dy));
        try{wm.updateViewLayout(root,lp);}catch(Exception ignored){}
       }
       return true;
      }else if(act==MotionEvent.ACTION_UP || act==MotionEvent.ACTION_CANCEL){
       if(dragged){
        config=Config.load(service).withPosition(lp.x,lp.y);config.save(service);
       }else if(act==MotionEvent.ACTION_UP && toolsRow!=null){
        boolean show=toolsRow.getVisibility()!=View.VISIBLE;
        toolsRow.setVisibility(show?View.VISIBLE:View.GONE);
        main.removeCallbacks(hideTools);
        if(show)main.postDelayed(hideTools,4500L);
       }
       return true;
      }
      return false;
     }
    });

    applyStyleAndFlags();
    wm.addView(root,lp);
    attached=true;
    if(screenReceiver==null){
     screenReceiver=new BroadcastReceiver(){
      public void onReceive(Context c,Intent i){
       if(i==null)return;
       String act=i.getAction();
       if(Intent.ACTION_SCREEN_OFF.equals(act)){
        screenOff=true;
        main.removeCallbacks(tick);
       }else if(Intent.ACTION_SCREEN_ON.equals(act)){
        screenOff=false;
        if(attached && service.playing()){
         renderText();
         main.removeCallbacks(tick);
         main.postDelayed(tick,180L);
        }
       }
      }
     };
     IntentFilter sf=new IntentFilter(Intent.ACTION_SCREEN_OFF);
     sf.addAction(Intent.ACTION_SCREEN_ON);
     if(Build.VERSION.SDK_INT>=33)service.registerReceiver(screenReceiver,sf,Context.RECEIVER_NOT_EXPORTED);
     else service.registerReceiver(screenReceiver,sf);
    }
    return true;
   }catch(Exception e){
    detach();return false;
   }
  }

  private TextView miniBtn(String label,Runnable action){
   TextView tv=new TextView(service);tv.setText(label);tv.setTextSize(11);tv.setTextColor(0xffeeeeee);
   tv.setPadding(dp(10),dp(3),dp(10),dp(3));
   GradientDrawable bg=new GradientDrawable();bg.setColor(0xcc222228);bg.setCornerRadius(dp(10));bg.setStroke(dp(1),0x66ffffff);
   tv.setBackground(bg);
   LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-2,-2);p.setMargins(dp(4),0,dp(4),0);tv.setLayoutParams(p);
   tv.setOnClickListener(v->action.run());
   return tv;
  }

  private static int layoutFlags(boolean locked){
   int base=WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE|WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN;
   return locked?(base|WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE):base;
  }

  static float overlayAlpha(Context c,boolean locked){
   if(!locked || Build.VERSION.SDK_INT<31)return 1f;
   float maxOp=0.8f;
   if(c!=null){
    try{
     android.hardware.input.InputManager im=(android.hardware.input.InputManager)c.getSystemService(Context.INPUT_SERVICE);
     if(im!=null)maxOp=Math.min(0.8f,im.getMaximumObscuringOpacityForTouch());
    }catch(Throwable ignored){}
   }
   return Math.max(0.1f,Math.min(0.8f,maxOp));
  }

  private void applyStyleAndFlags(){
   if(root==null || lp==null || config==null)return;
   ThemePack pack=ThemePack.active(service);
   int accent=pack==null?0xffeeeeee:pack.accent;
   int fg=config.resolveColor(accent);
   line1.setTextSize(config.fontSp);line1.setTextColor(fg);
   line2.setTextSize(Math.max(11,config.fontSp-3));line2.setTextColor((0xb8<<24)|(fg&0xffffff));
   int bgA=config.bgAlpha*255/100;
   if(bgA<=4){
    root.setBackground(null);
   }else{
    GradientDrawable bg=new GradientDrawable();
    bg.setColor(Color.argb(bgA,10,10,14));
    bg.setCornerRadius(dp(14));
    if(config.bgAlpha>=18)bg.setStroke(dp(1),Color.argb(Math.min(90,bgA/2),255,255,255));
    root.setBackground(bg);
   }
   if(config.locked && toolsRow!=null)toolsRow.setVisibility(View.GONE);
   int wantFlags=layoutFlags(config.locked);
   float wantAlpha=overlayAlpha(service,config.locked);
   int defY=Math.max(dp(44),service.getResources().getDisplayMetrics().heightPixels/9);
   int wantY=config.posY>=0?config.posY:defY;
   if(lp.flags!=wantFlags || lp.x!=config.posX || lp.y!=wantY || Math.abs(lp.alpha-wantAlpha)>0.001f){
    lp.flags=wantFlags;lp.x=config.posX;lp.y=wantY;lp.alpha=wantAlpha;
    if(attached && wm!=null)try{wm.updateViewLayout(root,lp);}catch(Exception ignored){}
   }
  }

  private void renderText(){
   if(line1==null || line2==null || config==null)return;
   PlayerService.Track t=service.current();
   if(t==null)return;
   LrcLyrics lrc=service.lyrics();
   if(lrc==null || lrc.isEmpty()){
    String msg=service.lyricsLoading()?("♪ "+t.title+" · 匹配歌词中…"):("♪ "+t.title);
    if(!msg.contentEquals(line1.getText()))line1.setText(msg);
    if(line2.getVisibility()!=View.GONE)line2.setVisibility(View.GONE);
    return;
   }
   int adj=Math.max(0,service.position()+service.lyricShiftMs());
   String cur=lrc.lineAt(adj),nxt=config.twoLines?lrc.nextLineAt(adj):"";
   String show1=cur.isEmpty()?("♪ "+t.title):cur;
   if(!show1.contentEquals(line1.getText()))line1.setText(show1);
   if(!config.twoLines || nxt.isEmpty()){
    if(line2.getVisibility()!=View.GONE)line2.setVisibility(View.GONE);
   }else{
    if(line2.getVisibility()!=View.VISIBLE)line2.setVisibility(View.VISIBLE);
    if(!nxt.contentEquals(line2.getText()))line2.setText(nxt);
   }
  }
 }
}
