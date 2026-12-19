package cn.pulse.player;
import android.content.Context;
import android.graphics.*;
import android.view.*;
import android.widget.*;

/** Right swipe reveals an explicit action; tapping and holding have separate meanings. Supports ListView view recycling via bind(). */
public final class SwipeTrackRow extends FrameLayout {
 public interface RevealListener {void revealed(SwipeTrackRow row);}
 public interface ReorderActions {boolean start(SwipeTrackRow row);void step(int direction);}

 private final LinearLayout actions,front;
 private final TextView deleteView,saveView,nameView,detailView;
 private final View handleView;
 private final float touchSlop;
 private SwipeGesture gesture;
 private float actionWidth;
 private Runnable tap,hold,removeAction,downloadAction;
 private RevealListener revealed;
 private ReorderActions reorderActions;
 private float downX,downY;
 private boolean held;
 private final Runnable longPress;

 public SwipeTrackRow(Context context,String title,String subtitle,boolean liked,String action,Runnable play,Runnable favorite,Runnable remove,Runnable download,RevealListener onReveal){
  this(context,title,subtitle,liked,action,play,favorite,remove,download,onReveal,null);
 }

 public SwipeTrackRow(Context context,String title,String subtitle,boolean liked,String action,Runnable play,Runnable favorite,Runnable remove,Runnable download,RevealListener onReveal,ReorderActions reorder){
  super(context);
  touchSlop=ViewConfiguration.get(context).getScaledTouchSlop();
  setClipChildren(true);

  actions=new LinearLayout(context);
  addView(actions,new FrameLayout.LayoutParams(dp(76),-1,Gravity.LEFT));

  deleteView=new TextView(context);
  deleteView.setTextSize(13);deleteView.setTextColor(Color.WHITE);deleteView.setGravity(Gravity.CENTER);
  deleteView.setBackgroundColor(0xff81383f);
  deleteView.setOnClickListener(v->{if(removeAction!=null)removeAction.run();});
  actions.addView(deleteView,new LinearLayout.LayoutParams(0,-1,1));

  saveView=new TextView(context);
  saveView.setText("下载");saveView.setTextSize(13);saveView.setTextColor(Color.WHITE);saveView.setGravity(Gravity.CENTER);
  saveView.setBackgroundColor(0xff2e595d);
  saveView.setOnClickListener(v->{close();if(downloadAction!=null)downloadAction.run();});
  actions.addView(saveView,new LinearLayout.LayoutParams(0,-1,1));

  front=new LinearLayout(context);
  front.setOrientation(LinearLayout.HORIZONTAL);front.setGravity(Gravity.CENTER_VERTICAL);
  front.setPadding(dp(12),dp(12),dp(10),dp(12));front.setMinimumHeight(dp(70));
  front.setBackgroundColor(UiStyle.SURFACE_DIALOG);front.setHapticFeedbackEnabled(false);
  UiStyle.applyRipple(context,front,false);

  LinearLayout labels=new LinearLayout(context);labels.setOrientation(LinearLayout.VERTICAL);
  front.addView(labels,new LinearLayout.LayoutParams(0,-2,1));

  nameView=new TextView(context);nameView.setTextSize(15);nameView.setTextColor(Color.WHITE);nameView.setMaxLines(2);
  labels.addView(nameView);

  detailView=new TextView(context);detailView.setTextSize(11);detailView.setTextColor(UiStyle.TEXT_SUB);
  detailView.setMaxLines(1);detailView.setEllipsize(android.text.TextUtils.TruncateAt.END);
  UiStyle.applyTabular(detailView);
  labels.addView(detailView);

  handleView=new View(context){
   final Paint ink=new Paint(Paint.ANTI_ALIAS_FLAG);
   protected void onDraw(Canvas canvas){
    super.onDraw(canvas);
    ink.setColor(isPressed()?Color.WHITE:0xffaaaaaa);
    ink.setStrokeWidth(dp(2));ink.setStrokeCap(Paint.Cap.ROUND);
    float x=getWidth()/2f,y=getHeight()/2f;
    for(int line=-1;line<=1;line++)canvas.drawLine(x-dp(9),y+line*dp(6),x+dp(9),y+line*dp(6),ink);
   }
   public void onInitializeAccessibilityNodeInfo(android.view.accessibility.AccessibilityNodeInfo info){
    super.onInitializeAccessibilityNodeInfo(info);
    info.addAction(new android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD,"上移一位"));
    info.addAction(new android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_FORWARD,"下移一位"));
   }
   public boolean performAccessibilityAction(int actionCode,android.os.Bundle args){
    if(reorderActions!=null && actionCode==android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD){reorderActions.step(-1);return true;}
    if(reorderActions!=null && actionCode==android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_FORWARD){reorderActions.step(1);return true;}
    return super.performAccessibilityAction(actionCode,args);
   }
  };
  handleView.setBackgroundResource(android.R.drawable.list_selector_background);
  handleView.setTooltipText("按住后上下拖动排序");
  handleView.setOnClickListener(v->Toast.makeText(context,"按住右侧三横线，再上下拖动",Toast.LENGTH_SHORT).show());
  handleView.setOnLongClickListener(v->{
   prepareForReorder();
   if(reorderActions==null || !reorderActions.start(this))Toast.makeText(context,"列表已更新，请重新拖动",Toast.LENGTH_SHORT).show();
   return true;
  });
  front.addView(handleView,new LinearLayout.LayoutParams(dp(48),dp(48)));
  addView(front,new FrameLayout.LayoutParams(-1,-2));
  addView(UiStyle.makeDivider(context,12),new FrameLayout.LayoutParams(-1,Math.max(1,dp(0.6f)),Gravity.BOTTOM));

  longPress=()->{if(gesture!=null && gesture.stationary()){held=true;front.performLongClick();}};
  front.setOnClickListener(v->{if(front.getTranslationX()>1)close();else if(tap!=null)tap.run();});
  front.setOnLongClickListener(v->{if(hold!=null){hold.run();return true;}return false;});
  front.setOnTouchListener((v,event)->touch(event));

  bind(title,subtitle,liked,action,play,favorite,remove,download,onReveal,reorder);
 }

 public void bind(String title,String subtitle,boolean liked,String action,Runnable play,Runnable favorite,Runnable remove,Runnable download,RevealListener onReveal,ReorderActions reorder){
  prepareForReorder();
  held=false;
  tap=play;hold=favorite;removeAction=remove;downloadAction=download;revealed=onReveal;reorderActions=reorder;

  float nextWidth=dp(download==null?76:148);
  if(gesture==null || actionWidth!=nextWidth){
   actionWidth=nextWidth;
   gesture=new SwipeGesture(touchSlop,actionWidth);
   ViewGroup.LayoutParams lp=actions.getLayoutParams();
   if(lp!=null && lp.width!=(int)actionWidth){lp.width=(int)actionWidth;actions.setLayoutParams(lp);}
  }else{
   gesture.down(0);
  }

  deleteView.setText(action);
  deleteView.setContentDescription(action+" "+title);
  saveView.setVisibility(download==null?View.GONE:View.VISIBLE);
  if(download!=null)saveView.setContentDescription("下载 "+title);

  nameView.setText(title+(liked?"  ♥":""));
  detailView.setText(subtitle);

  handleView.setVisibility(reorder==null?View.GONE:View.VISIBLE);
  if(reorder!=null)handleView.setContentDescription("调整播放顺序："+title+"，按住后上下拖动");

  front.setLongClickable(hold!=null);
  front.setContentDescription(title+(download==null?"，点击切换，右划"+action:"，点击播放，长按切换喜欢，右划下载或"+action));
 }

 private int dp(float v){return (int)(v*getResources().getDisplayMetrics().density+.5f);}
 private boolean touch(MotionEvent event){
  switch(event.getActionMasked()){
   case MotionEvent.ACTION_DOWN:
    front.animate().cancel();downX=event.getRawX();downY=event.getRawY();held=false;gesture.down(front.getTranslationX());if(hold!=null)front.postDelayed(longPress,ViewConfiguration.getLongPressTimeout());return true;
   case MotionEvent.ACTION_MOVE:
    if(held)return true;boolean wasHorizontal=gesture.horizontal;gesture.move(event.getRawX()-downX,event.getRawY()-downY);if(gesture.moved)front.removeCallbacks(longPress);
    if(gesture.horizontal){if(!wasHorizontal && revealed!=null)revealed.revealed(this);if(getParent()!=null)getParent().requestDisallowInterceptTouchEvent(true);front.setTranslationX(gesture.offset);}return true;
   case MotionEvent.ACTION_UP:
    front.removeCallbacks(longPress);if(getParent()!=null)getParent().requestDisallowInterceptTouchEvent(false);
    if(held)return true;if(gesture.horizontal){if(gesture.reveal()){if(revealed!=null)revealed.revealed(this);front.animate().translationX(actionWidth).setDuration(140).start();}else close();}else if(gesture.stationary())front.performClick();return true;
   case MotionEvent.ACTION_CANCEL:
    front.removeCallbacks(longPress);if(getParent()!=null)getParent().requestDisallowInterceptTouchEvent(false);close();return true;
   case MotionEvent.ACTION_POINTER_DOWN:
    held=true;front.removeCallbacks(longPress);close();return true;
  }return true;
 }
 public void prepareForReorder(){front.removeCallbacks(longPress);front.animate().cancel();front.setTranslationX(0);}
 public void close(){front.animate().translationX(0).setDuration(140).start();}
 protected void onDetachedFromWindow(){front.removeCallbacks(longPress);front.animate().cancel();front.setTranslationX(0);super.onDetachedFromWindow();}
}
