package cn.pulse.player;

import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** Shared dark editorial styling helpers for dialogs, inputs, ripples and subtle dividers. */
final class UiStyle {
 static final int SURFACE_DIALOG=0xff141418;
 static final int SURFACE_INPUT=0xff1e1e24;
 static final int SURFACE_SUBTLE=0xff1b1b21;
 static final int BORDER=0x26ffffff;
 static final int DIVIDER=0x18ffffff;
 static final int TEXT_SUB=0xffa0a0aa;
 static final int TEXT_MUTED=0xff7a7a84;

 private UiStyle(){}

 static int dp(Context c,float v){
  return (int)(v*c.getResources().getDisplayMetrics().density+.5f);
 }

 static GradientDrawable roundedBg(Context c,int fill,float radiusDp){
  GradientDrawable d=new GradientDrawable();
  d.setColor(fill);
  d.setCornerRadius(dp(c,radiusDp));
  return d;
 }

 static GradientDrawable roundedStrokeBg(Context c,int fill,int stroke,float strokeDp,float radiusDp){
  GradientDrawable d=new GradientDrawable();
  d.setColor(fill);
  d.setStroke(Math.max(1,dp(c,strokeDp)),stroke);
  d.setCornerRadius(dp(c,radiusDp));
  return d;
 }

 static void applyRipple(Context c,View view,boolean borderless){
  TypedValue tv=new TypedValue();
  int attr=borderless
   ?android.R.attr.selectableItemBackgroundBorderless
   :android.R.attr.selectableItemBackground;
  if(c.getTheme().resolveAttribute(attr,tv,true) && tv.resourceId!=0){
   Drawable d=c.getDrawable(tv.resourceId);
   if(d!=null)view.setForeground(d);
  }
 }

 static void applyTabular(TextView tv){
  tv.setFontFeatureSettings("tnum");
 }

 static View makeDivider(Context c,int marginHDp){
  View v=new View(c);
  v.setBackgroundColor(DIVIDER);
  LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(
   LinearLayout.LayoutParams.MATCH_PARENT,Math.max(1,dp(c,0.6f)));
  if(marginHDp>0){
   int m=dp(c,marginHDp);
   lp.leftMargin=m;lp.rightMargin=m;
  }
  v.setLayoutParams(lp);
  return v;
 }

 static void styleInput(Context c,EditText et){
  et.setTextColor(Color.WHITE);
  et.setHintTextColor(TEXT_MUTED);
  et.setBackground(roundedBg(c,SURFACE_INPUT,8));
  et.setPadding(dp(c,12),dp(c,10),dp(c,12),dp(c,10));
 }

 static ScrollView makeMaxHeightScrollView(Context c,final int maxHeightPx){
  return new ScrollView(c){
   protected void onMeasure(int widthMeasureSpec,int heightMeasureSpec){
    int capped=MeasureSpec.makeMeasureSpec(maxHeightPx,MeasureSpec.AT_MOST);
    super.onMeasure(widthMeasureSpec,capped);
   }
  };
 }

 static LinearLayout makeBannerRow(Context c,int dotColor,Runnable onClick){
  LinearLayout row=new LinearLayout(c);
  row.setOrientation(LinearLayout.HORIZONTAL);
  row.setGravity(Gravity.CENTER_VERTICAL);
  row.setBackground(roundedStrokeBg(c,0xcc141418,BORDER,0.8f,12));
  row.setPadding(dp(c,10),dp(c,6),dp(c,10),dp(c,6));
  applyRipple(c,row,false);
  if(onClick!=null)row.setOnClickListener(v->onClick.run());

  View dot=new View(c);
  GradientDrawable dd=new GradientDrawable();
  dd.setShape(GradientDrawable.OVAL);
  dd.setColor(dotColor);
  dot.setBackground(dd);
  LinearLayout.LayoutParams dlp=new LinearLayout.LayoutParams(dp(c,6),dp(c,6));
  dlp.rightMargin=dp(c,8);
  row.addView(dot,dlp);

  TextView tv=new TextView(c);
  tv.setTextSize(11.5f);
  tv.setTextColor(0xffe6e6ec);
  tv.setMaxLines(2);
  row.addView(tv,new LinearLayout.LayoutParams(0,LinearLayout.LayoutParams.WRAP_CONTENT,1f));
  return row;
 }

 static TextView bannerText(LinearLayout bannerRow){
  return (TextView)bannerRow.getChildAt(1);
 }

 private static boolean isTooDark(int c){
  int r=(c>>16)&255,g=(c>>8)&255,b=c&255;
  return (r*299+g*587+b*114)/1000<90;
 }

 static void styleDialog(Context c,AlertDialog dialog,int accent){
  if(c instanceof android.app.Activity){
   android.app.Activity a=(android.app.Activity)c;
   if(a.isFinishing() || a.isDestroyed())return;
  }
  try{dialog.show();}catch(WindowManager.BadTokenException ignored){return;}
  Window w=dialog.getWindow();
  if(w!=null){
   w.setBackgroundDrawable(new InsetDrawable(
    roundedStrokeBg(c,SURFACE_DIALOG,BORDER,0.8f,16),dp(c,16)));
  }
  int posColor=(accent==0 || isTooDark(accent))?Color.WHITE:(0xff000000|(accent&0xffffff));
  Button pos=dialog.getButton(DialogInterface.BUTTON_POSITIVE);
  if(pos!=null)pos.setTextColor(posColor);
  Button neg=dialog.getButton(DialogInterface.BUTTON_NEGATIVE);
  if(neg!=null)neg.setTextColor(TEXT_SUB);
  Button neu=dialog.getButton(DialogInterface.BUTTON_NEUTRAL);
  if(neu!=null)neu.setTextColor(TEXT_SUB);
 }

 static CharSequence twoLineText(String title,String sub,int titleColor,int subColor){
  SpannableStringBuilder sb=new SpannableStringBuilder();
  String t=title==null?"":title;
  sb.append(t);
  sb.setSpan(new ForegroundColorSpan(titleColor),0,t.length(),Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
  if(sub!=null && !sub.isEmpty()){
   int start=sb.length();
   sb.append("\n").append(sub);
   sb.setSpan(new ForegroundColorSpan(subColor),start,sb.length(),Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
   sb.setSpan(new RelativeSizeSpan(0.84f),start,sb.length(),Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
  }
  return sb;
 }

 static String formatTotalDuration(long totalMs){
  long totalMin=Math.max(1L,totalMs/60000L);
  long hours=totalMin/60L,mins=totalMin%60L;
  if(hours>0)return hours+" 小时 "+mins+" 分";
  return totalMin+" 分";
 }

 /** Lightweight non-blocking overlay pill shown briefly when hardware volume keys adjust UAC DAC volume. */
 static final class VolumeHud {
  private final android.app.Activity activity;
  private final android.os.Handler handler;
  private TextView pill;
  private final Runnable hide=()->{if(pill!=null)pill.setVisibility(View.GONE);};
  VolumeHud(android.app.Activity activity,android.os.Handler handler){this.activity=activity;this.handler=handler;}
  void show(String text){
   if(activity.isFinishing() || activity.isDestroyed())return;
   if(pill==null){
    android.view.ViewGroup content=activity.findViewById(android.R.id.content);
    if(content==null)return;
    TextView tv=new TextView(activity);
    tv.setTextColor(Color.WHITE);tv.setTextSize(12.5f);tv.setGravity(Gravity.CENTER);
    tv.setPadding(dp(activity,14),dp(activity,7),dp(activity,14),dp(activity,7));
    tv.setBackground(roundedStrokeBg(activity,0xdd141418,BORDER,0.8f,18));
    tv.setElevation(dp(activity,8));
    applyTabular(tv);
    android.widget.FrameLayout.LayoutParams lp=new android.widget.FrameLayout.LayoutParams(-2,-2,Gravity.TOP|Gravity.CENTER_HORIZONTAL);
    lp.topMargin=dp(activity,52);
    content.addView(tv,lp);
    pill=tv;
   }
   pill.setText(text);
   pill.setVisibility(View.VISIBLE);
   handler.removeCallbacks(hide);
   handler.postDelayed(hide,1150L);
  }
  void clear(){handler.removeCallbacks(hide);if(pill!=null)pill.setVisibility(View.GONE);}
 }
}
