package cn.pulse.player;
import android.content.Context;
import android.graphics.Canvas;
import android.os.SystemClock;
import android.view.*;
public class PulseView extends View {
 private final ReactionArt art=new ReactionArt();private final AudioReaction reaction=new AudioReaction();private final AudioReaction.Frame audio=new AudioReaction.Frame();
 private VisualSettings visualSettings;
 private final Object analysisOwner=new Object();
 private PlayerService owner;private int session=-1;private boolean active,hasFrame;private long lastCapture,lastSpinMs;private Runnable doubleTap,singleTap,swipeLeft,swipeRight;private final GestureDetector gestures;
 private android.graphics.Bitmap coverDisc;private boolean showCoverDisc;private int coverDiscSize=78;private float discAngle;
 public boolean showLabel=true,landscapeStudio=false;public String message="等待播放";public int accent=0xffeeeeee;
 public PulseView(Context c){super(c);visualSettings=VisualSettings.load(c);setClickable(true);setContentDescription("左右滑动切歌，双击进入或退出横屏");gestures=new GestureDetector(c,new GestureDetector.SimpleOnGestureListener(){
  public boolean onDown(MotionEvent e){return true;}
  public boolean onSingleTapConfirmed(MotionEvent e){if(singleTap!=null)singleTap.run();performClick();return true;}
  public boolean onDoubleTap(MotionEvent e){if(doubleTap!=null)doubleTap.run();return true;}
  public boolean onFling(MotionEvent e1,MotionEvent e2,float vx,float vy){
   if(e1==null || e2==null)return false;
   float dx=e2.getX()-e1.getX(),dy=e2.getY()-e1.getY();
   float d=getResources().getDisplayMetrics().density;
   if(Math.abs(dx)>56f*d && Math.abs(dx)>Math.abs(dy)*1.4f && Math.abs(vx)>240f*d){
    if(dx<0 && swipeLeft!=null){performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);swipeLeft.run();return true;}
    if(dx>0 && swipeRight!=null){performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);swipeRight.run();return true;}
   }
   return false;
  }
 });}
 public void setVisualSettings(VisualSettings settings){visualSettings=settings;invalidate();}
 public void setCoverArt(android.graphics.Bitmap disc,boolean showDisc,int discSizePct){
  if(coverDisc==disc && showCoverDisc==showDisc && coverDiscSize==discSizePct)return;
  coverDisc=disc;showCoverDisc=showDisc;coverDiscSize=discSizePct;invalidate();
 }
 public void reloadVisualSettings(){setVisualSettings(VisualSettings.load(getContext()));}
 public void setDoubleTapAction(Runnable action){doubleTap=action;}
 public void setSingleTapAction(Runnable action){singleTap=action;}
 public void setSwipeActions(Runnable onSwipeLeft,Runnable onSwipeRight){swipeLeft=onSwipeLeft;swipeRight=onSwipeRight;}
 public boolean onTouchEvent(MotionEvent e){return gestures.onTouchEvent(e) || super.onTouchEvent(e);}
 public boolean performClick(){super.performClick();return true;}
 public void attach(PlayerService service,boolean playing){int id=service.audioSession();boolean changed=owner!=service || session!=id;if(changed){release();owner=service;session=id;}if(active!=playing){if(playing)owner.retainAnalysis(analysisOwner);else owner.releaseAnalysis(analysisOwner);reaction.reset();hasFrame=false;active=playing;lastSpinMs=0;changed=true;}if(changed)invalidate();}
 public void retry(){if(owner!=null)owner.releaseAnalysis();reaction.reset();hasFrame=false;invalidate();}
 public void release(){boolean changed=owner!=null || active;if(owner!=null)owner.releaseAnalysis(analysisOwner);owner=null;session=-1;active=false;hasFrame=false;reaction.reset();lastCapture=0;lastSpinMs=0;if(changed)invalidate();}
 protected void onDetachedFromWindow(){release();super.onDetachedFromWindow();}
 protected void onDraw(Canvas canvas){
  super.onDraw(canvas);
  long now=SystemClock.uptimeMillis();
  if(active && owner!=null && now-lastCapture>=30){lastCapture=now;hasFrame=owner.analysisFrame(reaction,now);message=owner.analysisStatus();}
  boolean spin=active && (landscapeStudio || (showCoverDisc && coverDisc!=null && !coverDisc.isRecycled()));
  if(spin){if(lastSpinMs>0)discAngle=(discAngle+Math.min(120L,now-lastSpinMs)*0.012f)%360f;lastSpinMs=now;}else lastSpinMs=0;
  reaction.copy(audio,now,active);
  float w=getWidth(),h=getHeight();if(w<=0 || h<=0)return;
  float d=getResources().getDisplayMetrics().density,sd=getResources().getDisplayMetrics().scaledDensity;
  if(landscapeStudio){
   art.drawLandscapeStudio(canvas,w,h,d,audio,active,accent,visualSettings,coverDisc,discAngle);
  }else{
   String label=!showLabel?"":!active?"左右滑切歌 · 双击横屏专注":!hasFrame?message:audio.signal?"原始音频 · 低音 "+(int)(audio.bass*100)+"%":"原始音频 · 安静片段";
   art.draw(canvas,w,h,d,sd,audio,active,accent,label,visualSettings,showCoverDisc?coverDisc:null,showCoverDisc?coverDiscSize/100f:0f,discAngle);
  }
  if(active && isShown())postInvalidateDelayed(33);
 }
}
