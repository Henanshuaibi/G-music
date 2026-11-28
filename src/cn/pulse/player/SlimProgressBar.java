package cn.pulse.player;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.MotionEvent;
import android.view.View;

/**
 * 超细全宽可拖动进度条（主界面与横屏影院模式共用）：
 * 平时极简纤细不抢视觉焦点，按住拖动时轨道微增粗并实时回调进度与歌词联动。
 */
public final class SlimProgressBar extends View {
 public interface SeekListener { void onSeek(int ms); }
 public interface ScrubListener { void onScrub(int ms, boolean active); }

 private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
 private int posMs, durMs, accentColor = 0xffffffff;
 private boolean dragging, showKnob;
 private SeekListener seekListener;
 private ScrubListener scrubListener;

 public SlimProgressBar(Context c) {
  super(c);
  setContentDescription("播放进度条");
 }

 public void setAccentColor(int c) {
  int opaque = 0xff000000 | (c & 0xffffff);
  if (accentColor == opaque) return;
  accentColor = opaque;
  invalidate();
 }

 public void setShowKnob(boolean show) {
  if (showKnob == show) return;
  showKnob = show;
  invalidate();
 }

 public void setOnSeekListener(SeekListener l) { seekListener = l; }
 public void setOnScrubListener(ScrubListener l) { scrubListener = l; }
 public boolean isDragging() { return dragging; }

 public void setProgress(int pos, int dur) {
  if (dragging) return;
  int p = Math.max(0, pos), d = Math.max(0, dur);
  if (posMs == p && durMs == d) return;
  posMs = p;
  durMs = d;
  invalidate();
 }

 private int positionForX(float x) {
  float d = getResources().getDisplayMetrics().density;
  float pad = showKnob ? d * 5.5f : 0f;
  float usable = Math.max(1f, getWidth() - pad * 2f);
  float frac = Math.max(0f, Math.min(1f, (x - pad) / usable));
  return Math.round(frac * durMs);
 }

 @Override
 public boolean onTouchEvent(MotionEvent e) {
  if (durMs <= 0) return false;
  int act = e.getActionMasked();
  if (act == MotionEvent.ACTION_DOWN || act == MotionEvent.ACTION_MOVE) {
   if (!dragging && getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
   dragging = true;
   posMs = positionForX(e.getX());
   invalidate();
   if (scrubListener != null) scrubListener.onScrub(posMs, true);
   return true;
  } else if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) {
   if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
   if (dragging) {
    dragging = false;
    posMs = positionForX(e.getX());
    invalidate();
    if (scrubListener != null) scrubListener.onScrub(posMs, false);
    if (act == MotionEvent.ACTION_UP && seekListener != null) seekListener.onSeek(posMs);
   }
   return true;
  }
  return super.onTouchEvent(e);
 }

 @Override
 protected void onDraw(Canvas canvas) {
  float w = getWidth(), h = getHeight();
  if (w <= 0 || h <= 0) return;
  float d = getResources().getDisplayMetrics().density;
  float pad = showKnob ? d * 5.5f : 0f;
  float left = pad, right = Math.max(left + 1f, w - pad);
  float barH = Math.max(2f, d * (dragging ? 3.8f : 2.5f));
  float cy = h * 0.5f, r = barH * 0.5f;

  paint.setStyle(Paint.Style.FILL);
  paint.setColor(0x36ffffff);
  canvas.drawRoundRect(left, cy - r, right, cy + r, r, r, paint);

  float frac = durMs > 0 ? Math.max(0f, Math.min(1f, posMs / (float) durMs)) : 0f;
  float tipX = left + (right - left) * frac;
  if (frac > 0f) {
   paint.setColor(accentColor);
   canvas.drawRoundRect(left, cy - r, tipX, cy + r, r, r, paint);
  }
  if (showKnob && durMs > 0) {
   if (dragging) {
    paint.setColor((0x44 << 24) | (accentColor & 0xffffff));
    canvas.drawCircle(tipX, cy, d * 8.5f, paint);
   }
   paint.setColor(accentColor);
   canvas.drawCircle(tipX, cy, d * (dragging ? 4.8f : 3.1f), paint);
  }
 }
}
