package cn.pulse.player;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * 分组暗黑毛玻璃「更多」底部面板：
 * 将原先 14 项平铺 AlertDialog 收拢为「声音与播放 / 视觉与歌词 / 曲库与云同步」三组双列卡片。
 */
final class MoreMenuSheet {
 static final class Item {
  final String title, subtitle;
  final Runnable action;
  Item(String title, String subtitle, Runnable action) {
   this.title = title;
   this.subtitle = subtitle;
   this.action = action;
  }
 }

 static final class Section {
  final String heading;
  final Item[] items;
  Section(String heading, Item... items) {
   this.heading = heading;
   this.items = items;
  }
 }

 private MoreMenuSheet() {}

 static void show(Activity activity, int accentColor, Section... sections) {
  if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
  float density = activity.getResources().getDisplayMetrics().density;
  Dialog dialog = new Dialog(activity);
  dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

  LinearLayout sheet = new LinearLayout(activity);
  sheet.setOrientation(LinearLayout.VERTICAL);
  sheet.setPadding(dp(density, 16), dp(density, 12), dp(density, 16), dp(density, 16));
  GradientDrawable sheetBg = new GradientDrawable();
  sheetBg.setColor(0xf4121216);
  sheetBg.setCornerRadii(new float[]{
   dp(density, 22), dp(density, 22),
   dp(density, 22), dp(density, 22),
   0, 0, 0, 0
  });
  sheetBg.setStroke(dp(density, 1), 0x26ffffff);
  sheet.setBackground(sheetBg);

  View handle = new View(activity);
  GradientDrawable handleBg = new GradientDrawable();
  handleBg.setColor(0x44ffffff);
  handleBg.setCornerRadius(dp(density, 2));
  handle.setBackground(handleBg);
  LinearLayout.LayoutParams handleLp = new LinearLayout.LayoutParams(dp(density, 38), dp(density, 4));
  handleLp.gravity = Gravity.CENTER_HORIZONTAL;
  handleLp.bottomMargin = dp(density, 10);
  sheet.addView(handle, handleLp);

  LinearLayout headerRow = new LinearLayout(activity);
  headerRow.setOrientation(LinearLayout.HORIZONTAL);
  headerRow.setGravity(Gravity.CENTER_VERTICAL);
  TextView titleTv = new TextView(activity);
  titleTv.setText("更多功能");
  titleTv.setTextSize(16);
  titleTv.setTextColor(Color.WHITE);
  titleTv.setTypeface(Typeface.create("sans-serif-medium", 0));
  headerRow.addView(titleTv, new LinearLayout.LayoutParams(0, -2, 1));

  TextView closeTv = new TextView(activity);
  closeTv.setText("关闭");
  closeTv.setTextSize(13);
  closeTv.setTextColor(0xffbbbbbb);
  closeTv.setPadding(dp(density, 12), dp(density, 6), dp(density, 12), dp(density, 6));
  UiStyle.applyRipple(activity, closeTv, false);
  closeTv.setOnClickListener(v -> dialog.dismiss());
  headerRow.addView(closeTv, new LinearLayout.LayoutParams(-2, -2));
  LinearLayout.LayoutParams headerLp = new LinearLayout.LayoutParams(-1, -2);
  headerLp.bottomMargin = dp(density, 8);
  sheet.addView(headerRow, headerLp);

  int maxH = Math.round(activity.getResources().getDisplayMetrics().heightPixels * 0.72f);
  ScrollView scroll = UiStyle.makeMaxHeightScrollView(activity, maxH);
  scroll.setVerticalScrollBarEnabled(false);
  LinearLayout content = new LinearLayout(activity);
  content.setOrientation(LinearLayout.VERTICAL);
  scroll.addView(content, new ViewGroup.LayoutParams(-1, -2));

  int accentTint = (0xdd << 24) | (accentColor & 0xffffff);
  for (int sIdx = 0; sIdx < sections.length; sIdx++) {
   Section sec = sections[sIdx];
   TextView secTitle = new TextView(activity);
   secTitle.setText(sec.heading);
   secTitle.setTextSize(11);
   secTitle.setTextColor(accentTint);
   secTitle.setTypeface(Typeface.create("sans-serif-medium", 0));
   secTitle.setPadding(dp(density, 4), dp(density, sIdx == 0 ? 2 : 10), dp(density, 4), dp(density, 5));
   content.addView(secTitle, new LinearLayout.LayoutParams(-1, -2));

   for (int i = 0; i < sec.items.length; i += 2) {
    LinearLayout row = new LinearLayout(activity);
    row.setOrientation(LinearLayout.HORIZONTAL);
    row.addView(makeTile(activity, density, sec.items[i], dialog), tileLp(density));
    if (i + 1 < sec.items.length) {
     row.addView(makeTile(activity, density, sec.items[i + 1], dialog), tileLp(density));
    } else {
     row.addView(new View(activity), tileLp(density));
    }
    content.addView(row, new LinearLayout.LayoutParams(-1, -2));
   }
  }

  sheet.addView(scroll, new LinearLayout.LayoutParams(-1, -2));
  if (android.os.Build.VERSION.SDK_INT >= 30) {
   sheet.setOnApplyWindowInsetsListener((v, insets) -> {
    android.graphics.Insets bars = insets.getInsets(WindowManager.LayoutParams.TYPE_APPLICATION == 0 ? android.view.WindowInsets.Type.navigationBars() : android.view.WindowInsets.Type.navigationBars());
    v.setPadding(dp(density, 16), dp(density, 12), dp(density, 16), dp(density, 16) + bars.bottom);
    return insets;
   });
  }
  dialog.setContentView(sheet);

  Window w = dialog.getWindow();
  if (w != null) {
   w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
   w.setGravity(Gravity.BOTTOM);
   w.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT);
  }
  if (activity instanceof MainActivity) ((MainActivity) activity).trackDialog(dialog);
  try {
   dialog.show();
  } catch (WindowManager.BadTokenException ignored) {}
 }

 private static LinearLayout.LayoutParams tileLp(float density) {
  LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1f);
  int m = dp(density, 4);
  lp.setMargins(m, m, m, m);
  return lp;
 }

 private static View makeTile(Activity activity, float density, Item item, Dialog dialog) {
  LinearLayout card = new LinearLayout(activity);
  card.setOrientation(LinearLayout.VERTICAL);
  card.setPadding(dp(density, 12), dp(density, 11), dp(density, 12), dp(density, 11));
  card.setMinimumHeight(dp(density, 56));
  card.setGravity(Gravity.CENTER_VERTICAL);
  GradientDrawable bg = new GradientDrawable();
  bg.setColor(0xff1c1c22);
  bg.setCornerRadius(dp(density, 14));
  bg.setStroke(dp(density, 1), 0x1effffff);
  card.setBackground(bg);
  UiStyle.applyRipple(activity, card, false);

  TextView t = new TextView(activity);
  t.setText(item.title);
  t.setTextSize(13.5f);
  t.setTextColor(Color.WHITE);
  t.setSingleLine(true);
  t.setEllipsize(TextUtils.TruncateAt.END);
  t.setTypeface(Typeface.create("sans-serif-medium", 0));
  card.addView(t, new LinearLayout.LayoutParams(-1, -2));

  if (item.subtitle != null && !item.subtitle.isEmpty()) {
   TextView sub = new TextView(activity);
   sub.setText(item.subtitle);
   sub.setTextSize(11);
   sub.setTextColor(0xff9696a0);
   sub.setSingleLine(true);
   sub.setEllipsize(TextUtils.TruncateAt.END);
   sub.setPadding(0, dp(density, 2), 0, 0);
   card.addView(sub, new LinearLayout.LayoutParams(-1, -2));
  }

  card.setOnClickListener(v -> {
   dialog.dismiss();
   if (item.action != null) item.action.run();
  });
  return card;
 }

 private static int dp(float density, float v) {
  return (int) (v * density + 0.5f);
 }
}
