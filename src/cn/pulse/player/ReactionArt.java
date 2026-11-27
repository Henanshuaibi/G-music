package cn.pulse.player;
import android.graphics.*;

/**
 * 音频可视化绘制引擎：
 * 1. 竖屏经典模式（无中心唱片时）：脉冲圆环 + 横向波形 + 底部频谱条；
 * 2. 竖屏旋转唱片模式：旋转高清圆盘 + 唱片外圈放射状点阵脉冲光环（绝不遮挡封面）+ 底部频谱条；
 * 3. 横屏影院级专注模式（Studio CD）：居中旋转高清 CD + 72 槽外圈放射点阵频谱环 + 左右对称点缀竖向声波翼。
 */
public final class ReactionArt {
 private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
 private final Paint bmpPaint=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
 private final Path path=new Path(),discClip=new Path();
 private final RectF discRect=new RectF();
 private int accent;

 private void color(int alpha){paint.setColor((Math.max(0,Math.min(255,alpha))<<24)|(accent&0xffffff));}
 private static float clamp(float value){return Math.max(0,Math.min(1,value));}

 public void draw(Canvas canvas,float w,float h,float d,float scaled,AudioReaction.Frame audio,boolean active,int accent,String label){
  draw(canvas,w,h,d,scaled,audio,active,accent,label,VisualSettings.DEFAULT,null,0f,0f);
 }
 public void draw(Canvas canvas,float w,float h,float d,float scaled,AudioReaction.Frame audio,boolean active,int accent,String label,VisualSettings settings){
  draw(canvas,w,h,d,scaled,audio,active,accent,label,settings,null,0f,0f);
 }
 public void draw(Canvas canvas,float w,float h,float d,float scaled,AudioReaction.Frame audio,boolean active,int accent,String label,VisualSettings settings,Bitmap coverDisc,float discScale,float discAngle){
  if(w<=0 || h<=0)return;
  this.accent=accent;int checkpoint=canvas.save();canvas.clipRect(0,0,w,h);
  float inset=Math.max(6*d,Math.min(w,h)*.025f),labelSpace=label.isEmpty()?0:Math.max(24*d,18*scaled);
  float top=inset,bottom=Math.max(top+1,h-inset-labelSpace),height=bottom-top,width=Math.max(1,w-2*inset),cx=w*.5f,cy=top+height*.48f;
  boolean reacting=active && audio.signal;
  float originalRadius=Math.min(w*.24f,h*.24f),bass=reacting?clamp(audio.bass):0;
  float radius=Math.min(width*.47f,height*.44f)*.84f*settings.circleScale()+originalRadius*.050f*bass*settings.motionScale();
  radius=Math.min(radius,Math.max(0,Math.min(width*.5f,Math.min(cy-top,bottom-cy))-d*1.1f));

  boolean hasDisc=coverDisc!=null && !coverDisc.isRecycled() && discScale>0.05f && radius>10*d;
  if(hasDisc){
   float dr=radius*Math.min(0.86f,discScale*0.92f);
   drawDisc(canvas,cx,cy,dr,d,coverDisc,discAngle,active);
   float haloR=dr+Math.max(5*d,dr*0.075f);
   float maxRadial=Math.max(8*d,Math.min(radius*0.30f,Math.min(cx-inset,Math.min(cy-top,bottom-cy))-haloR-4*d))*settings.barScale();
   if(maxRadial>3*d)drawRadialHalo(canvas,cx,cy,haloR,maxRadial,d,audio,reacting,active,settings.motionScale());
  }else{
   paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(d*1.1f);color(active?120:55);canvas.drawCircle(cx,cy,radius,paint);
   float waveHeight=Math.min(originalRadius*.60f,h*.10f)*1.15f*settings.motionScale();
   waveHeight=Math.min(waveHeight,Math.max(0,Math.min(cy-top,bottom-cy)-d*1.3f));
   path.reset();for(int i=0;i<audio.wave.length;i++){
    float x=inset+width*i/(audio.wave.length-1),sample=reacting?Math.max(-1,Math.min(1,audio.wave[i])):0,y=cy+sample*waveHeight;
    if(i==0)path.moveTo(x,y);else path.lineTo(x,y);
   }
   paint.setStrokeWidth(d*1.3f);color(active?220:60);canvas.drawPath(path,paint);
  }

  float step=width/audio.bands.length;paint.setStyle(Paint.Style.FILL);
  if(reacting)for(int i=0;i<audio.bands.length;i++){
   float raw=clamp(audio.bands[i]);if(raw<.015f)continue;float value=raw;color((int)(60+value*130));
   float bar=Math.max(d*.7f,step*.45f),left=inset+step*i+(step-bar)/2;
   float barHeight=Math.min(value*h*.140f*settings.barScale(),height*.40f);
   canvas.drawRoundRect(left,bottom-barHeight,left+bar,bottom,d*.5f,d*.5f,paint);
  }
  if(!label.isEmpty()){paint.setColor(0xff999999);paint.setTextAlign(Paint.Align.CENTER);paint.setTextSize(11*scaled);canvas.drawText(label,cx,h-Math.max(6*d,paint.getFontMetrics().descent),paint);}
  canvas.restoreToCount(checkpoint);
 }

 /** Landscape Focus studio layout: center rotating CD + 72-slot radial dotted ring + left/right symmetric dotted vertical wing equalizers. */
 public void drawLandscapeStudio(Canvas canvas,float w,float h,float d,AudioReaction.Frame audio,boolean active,int accent,VisualSettings settings,Bitmap coverDisc,float discAngle){
  if(w<=0 || h<=0)return;
  this.accent=accent;
  int checkpoint=canvas.save();
  canvas.clipRect(0,0,w,h);
  boolean reacting=active && audio.signal;
  float bass=reacting?clamp(audio.bass):0f;

  float cx=w*0.5f,cy=h*0.445f;
  float baseR=Math.min(w*0.132f,h*0.245f)*settings.circleScale();
  float maxAllowedR=Math.min(w*0.185f,h*0.30f);
  float discR=Math.max(24*d,Math.min(maxAllowedR,baseR+baseR*0.032f*bass*settings.motionScale()));

  // 1. Center rotating CD (real album cover or sleek dark vinyl placeholder)
  drawDisc(canvas,cx,cy,discR,d,coverDisc,discAngle,active);

  // 2. 72-slot radial dotted halo encircling the CD
  float haloR=discR+Math.max(6f*d,discR*0.088f);
  float maxRadial=Math.max(10f*d,Math.min(h*0.082f,discR*0.34f))*settings.barScale();
  drawRadialHalo(canvas,cx,cy,haloR,maxRadial,d,audio,reacting,active,settings.motionScale());

  // 3. Symmetric left & right dotted vertical wing equalizers flanking the CD
  float edgePad=Math.max(22f*d,w*0.045f);
  float haloOuter=haloR+Math.min(maxRadial*0.65f,26f*d)+Math.max(18f*d,w*0.026f);
  float rightStart=cx+haloOuter,rightEnd=w-edgePad;
  float leftEnd=cx-haloOuter;
  float wingW=rightEnd-rightStart;
  if(wingW>=44f*d){
   int bars=Math.max(20,Math.min(44,(int)(wingW/(5.2f*d))));
   float step=wingW/bars;
   float strokeW=Math.max(1.35f*d,Math.min(2.25f*d,step*0.35f));
   float dotR=Math.max(0.95f*d,strokeW*0.56f);
   float maxHalf=Math.min(h*0.165f,discR*0.72f)*settings.barScale()*(0.72f+0.28f*settings.motionScale());

   paint.setStrokeCap(Paint.Cap.ROUND);
   for(int k=0;k<bars;k++){
    float u=(k+0.5f)/bars; // 0 = inner (near CD), 1 = outer (near screen edge)
    float xR=rightStart+(k+0.5f)*step;
    float xL=leftEnd-(k+0.5f)*step;

    float vL=wingMagnitude(audio,k,bars,u,reacting,false);
    float vR=wingMagnitude(audio,k,bars,u,reacting,true);

    drawWingColumn(canvas,xL,cy,vL,maxHalf,strokeW,dotR,d,active,reacting);
    drawWingColumn(canvas,xR,cy,vR,maxHalf,strokeW,dotR,d,active,reacting);
   }
  }

  canvas.restoreToCount(checkpoint);
 }

 private float wingMagnitude(AudioReaction.Frame audio,int k,int bars,float u,boolean reacting,boolean rightSide){
  if(!reacting)return 0f;
  // Sculpted studio profile matching reference: dramatic main rhythmic crest around u~0.56,
  // secondary outer/inner crests around u~0.14 and u~0.88, driven by real FFT bands & PCM wave.
  int nb=audio.bands.length;
  // Map primary crest to bass/low-mid punch, flanks to vocal mids & crisp highs
  float distMain=Math.abs(u-0.56f);
  float distInner=Math.abs(u-0.14f);
  float distOuter=Math.abs(u-0.88f);
  int bandIdx;
  if(distMain<0.16f)bandIdx=Math.min(nb-1,(int)(distMain/0.16f*10f)+1);
  else if(distInner<0.14f)bandIdx=Math.min(nb-1,12+(int)(distInner/0.14f*14f));
  else if(distOuter<0.14f)bandIdx=Math.min(nb-1,24+(int)(distOuter/0.14f*18f));
  else bandIdx=Math.min(nb-1,10+(int)(u*(nb-12)));

  float rawBand=clamp(audio.bands[bandIdx]);
  int wIdx=rightSide?((k*3)%audio.wave.length):((audio.wave.length-1-((k*3)%audio.wave.length)));
  float wMod=0.72f+0.28f*Math.abs(Math.max(-1f,Math.min(1f,audio.wave[wIdx])));

  // Smooth multi-peak studio envelope so the wing silhouette stays crisp & sculpted
  float crestMain=(float)Math.exp(-((u-0.56f)*(u-0.56f))/0.0042f);
  float crestInner=0.58f*(float)Math.exp(-((u-0.14f)*(u-0.14f))/0.0085f);
  float crestOuter=0.62f*(float)Math.exp(-((u-0.88f)*(u-0.88f))/0.0080f);
  float env=0.22f+0.78f*Math.min(1f,crestMain+crestInner+crestOuter);

  // Fine rhythmic cadence alternation (evens vs odds slightly sculpted)
  float cadence=(k%2==0)?1.0f:0.74f;
  float energyLift=0.14f*clamp(audio.energy)+0.22f*clamp(audio.bass)*crestMain;
  return clamp((rawBand*0.86f+energyLift)*env*wMod*cadence);
 }

 private void drawWingColumn(Canvas canvas,float x,float cy,float val,float maxHalf,float strokeW,float dotR,float d,boolean active,boolean reacting){
  float halfH=reacting?(Math.max(1.5f*d,val*maxHalf)):(active?1.8f*d:1.2f*d);
  float dotGap=Math.max(4.0f*d,3.2f*d+val*5.2f*d);
  int barAlpha=reacting?(int)(155+val*100):(active?125:75);
  int dotAlpha=reacting?(int)(135+val*115):(active?105:60);

  if(halfH>2.4f*d){
   paint.setStyle(Paint.Style.STROKE);
   paint.setStrokeWidth(strokeW);
   color(barAlpha);
   canvas.drawLine(x,cy-halfH,x,cy+halfH,paint);
  }else{
   paint.setStyle(Paint.Style.FILL);
   color(barAlpha);
   canvas.drawCircle(x,cy,Math.max(dotR,halfH*0.65f),paint);
  }
  paint.setStyle(Paint.Style.FILL);
  color(dotAlpha);
  canvas.drawCircle(x,cy-halfH-dotGap,dotR,paint);
  canvas.drawCircle(x,cy+halfH+dotGap,dotR,paint);
 }

 private void drawRadialHalo(Canvas canvas,float cx,float cy,float ringR,float maxRadial,float d,AudioReaction.Frame audio,boolean reacting,boolean active,float motionScale){
  final int slots=72;
  int nb=audio.bands.length;
  float strokeW=Math.max(1.35f*d,1.65f*d);
  float dotR=Math.max(0.95f*d,1.15f*d);
  paint.setStrokeCap(Paint.Cap.ROUND);
  for(int i=0;i<slots;i++){
   double theta=2.0*Math.PI*i/slots-Math.PI*0.5;
   float cos=(float)Math.cos(theta),sin=(float)Math.sin(theta);
   int mirror=i<slots/2?i:(slots-1-i);
   int bIdx=Math.min(nb-1,mirror*nb/(slots/2));
   float v=reacting?(float)Math.pow(clamp(audio.bands[bIdx]),1.25f)*Math.min(1.45f,0.75f+0.25f*motionScale):0f;
   float len=clamp(v)*maxRadial;
   float dotGap=Math.max(4.0f*d,3.4f*d+clamp(v)*4.5f*d);
   int alpha=reacting?(int)(145+clamp(v)*110):(active?130:75);

   if(len>2.5f*d){
    paint.setStyle(Paint.Style.STROKE);
    paint.setStrokeWidth(strokeW);
    color(alpha);
    canvas.drawLine(cx+cos*ringR,cy+sin*ringR,cx+cos*(ringR+len),cy+sin*(ringR+len),paint);
   }else{
    paint.setStyle(Paint.Style.FILL);
    color(alpha);
    canvas.drawCircle(cx+cos*ringR,cy+sin*ringR,dotR,paint);
   }
   paint.setStyle(Paint.Style.FILL);
   color(Math.max(60,alpha-15));
   float outerR=ringR+len+dotGap;
   canvas.drawCircle(cx+cos*outerR,cy+sin*outerR,dotR,paint);
  }
 }

 private void drawDisc(Canvas canvas,float cx,float cy,float dr,float d,Bitmap coverDisc,float discAngle,boolean active){
  if(coverDisc!=null && !coverDisc.isRecycled()){
   int ds=canvas.save();
   discClip.reset();discClip.addCircle(cx,cy,dr,Path.Direction.CW);
   canvas.clipPath(discClip);
   canvas.rotate(discAngle,cx,cy);
   discRect.set(cx-dr,cy-dr,cx+dr,cy+dr);
   bmpPaint.setAlpha(active?250:195);
   canvas.drawBitmap(coverDisc,null,discRect,bmpPaint);
   canvas.restoreToCount(ds);
   paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(Math.max(1f,d*1.0f));
   paint.setColor(0x30ffffff);canvas.drawCircle(cx,cy,dr,paint);
  }else{
   // Sleek dark vinyl CD fallback when a song has no cover art yet
   paint.setStyle(Paint.Style.FILL);paint.setColor(0xff141418);
   canvas.drawCircle(cx,cy,dr,paint);
   paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(Math.max(1f,d*0.85f));
   paint.setColor(0x1effffff);
   canvas.drawCircle(cx,cy,dr*0.82f,paint);
   canvas.drawCircle(cx,cy,dr*0.64f,paint);
   canvas.drawCircle(cx,cy,dr*0.46f,paint);
   paint.setColor(0x36ffffff);canvas.drawCircle(cx,cy,dr,paint);
   color(active?130:70);paint.setStrokeWidth(d*1.2f);canvas.drawCircle(cx,cy,dr*0.24f,paint);
   paint.setStyle(Paint.Style.FILL);paint.setColor(0xff0a0a0d);canvas.drawCircle(cx,cy,dr*0.09f,paint);
  }
 }
}
