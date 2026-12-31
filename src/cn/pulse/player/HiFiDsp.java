package cn.pulse.player;
import android.content.*;
import java.util.Locale;

/**
 * 64-bit 双精度母带重制与全息声学引擎（v0.70 · 全部关闭或 A/B 原声对比时 100% 零算术源码直通）：
 * 1. 3 段 LR4 相位一致母带重制引擎（微细节浮雕抬升 + 静默黑背景门控 + 低/中/高独立凝聚）；
 * 2. 实时 2x2 分区 FFT 卷积引擎（支持零错位干湿比 + HD800S/万元金砖/录音棚/音乐厅/万人演唱会/旗舰耳塞 FIR/外部 .irs .wav）；
 * 3. 全息脱塞声场引擎（<140Hz 纯单声道锁死低频 + 侧声道双级 0dB 全通相位解耦 + 人声近场浮雕）；
 * 4. Sony DSEE 级双倍频泛音重建（11–21kHz 包络自适应空气感）+ SPL 瞬态揭纱 + MaxxBass 全波虚拟低音炮；
 * 5. True 3ms 前瞻砖墙母带限幅器（FabFilter Pro-L2 拓扑）+ 智能等响补偿 + 10 段 PEQ + ISO 226 深夜动态等响。
 */
public final class HiFiDsp {
 public static final int PROFILE_GENERAL=0,PROFILE_IE200=1,PROFILE_MERMAID=2,PROFILE_BT=3;
 public static final String[] PROFILE_NAMES={
  "通用 / 自定义",
  "森海 IE 200",
  "TRN 美人鱼",
  "蓝牙耳机"
 };
 public static final String[] PROFILE_SHORT={
  "通用",
  "IE 200",
  "美人鱼",
  "蓝牙"
 };
 public static final String[] MASTER_MODE_NAMES={
  "纯原声直通",
  "旗舰揭纱",
  "醇厚胆机",
  "维也纳厅",
  "全景声场",
  "清甜人声",
  "电音炮王",
  "ACG燃曲",
  "黑胶夜听"
 };
 public static final String[] MULTIBAND_NAMES={
  "关闭（原始动态）",
  "录音室微细节浮雕（拎出呼吸/拨弦/弱音细节 · 自然密实）",
  "万元母带重制 Pro（三频独立高密度重制 · 录音棚成品听感）"
 };
 public static final String[] HOLO_NAMES={
  "关闭（原始声场）",
  "自然脱塞立体（140Hz 以下锁死单声道 · 伴奏自然铺开）",
  "全息 3D 浮雕（歌手近在眼前 · 伴奏 180° 无发空环绕）"
 };
 public static final String[] DSEE_NAMES={
  "关闭（原生高频）",
  "智能有损极清重建（补全 B站/油管 11–21kHz · 无损自动旁路）",
  "全音源母带空气延展（含 CD 无损同步补齐极高频丝滑光泽）"
 };
 public static final String[] CLARITY_NAMES={
  "关闭（原始瞬态）",
  "自然揭纱（人声乐器清晰立现 · 去闷去雾）",
  "极致刀刻解析（鼓点拨弦拳拳到肉 · 细节暴涨）"
 };
 public static final String[] SUBBASS_NAMES={
  "关闭（原生低频）",
  "弹性深潜（IE 200 推荐 · 低频饱满不糊人声）",
  "澎湃虚拟低音炮（落地音箱级极低频下潜与空气感）"
 };
 public static final String[] EQ_NAMES={
  "默认直通（无染色 Bit-Perfect）",
  "森海 IE 200 原装套防漏气（补极低频 · 抚平 7.6kHz 细峰）",
  "TRN 美人鱼 圈铁均衡顺滑（柔化齿音 · 中频衔接自然）",
  "摇滚 / 器乐通透（去中低频闷感 · 鼓点铜管清脆）",
  "温润流行人声（人声饱满贴耳 · 久听不累）",
  "森海 IE 200 人声特调（强化人声密度 · 清甜空气泛音）",
  "蓝牙耳机甜美特调（去闷提亮 · 补偿蓝牙高频空气感）",
  "森海 IE 200 封孔/换套发烧参考（原味低频 · 削 7.6kHz · 补 4.5kHz 解析）",
  "TRN 美人鱼 高解析通透（收紧中低频 · 释放动铁空气延展）"
 };
 public static final String[] STAGE3D_NAMES={
  "关闭（原始立体声结像）",
  "自然开阔（人声居中凝聚 · 横向舞台拉开）",
  "全景声场（宽幅环绕临场感 · 不糊低频）"
 };
 public static final String[] CROSSFEED_NAMES={
  "关闭（原生分离声道）",
  "自然轻度（BS2B 入耳推荐 · 缓解头中效应）",
  "近场音箱（BS2B 标准监听声场）"
 };
 public static final String[] WARMTH_NAMES={
  "关闭（纯净监听直出）",
  "轻度甲类电子管（丝滑温润 · 去数码毛刺）",
  "浓郁单端胆机（醇厚偶次谐波 · 人声带磁性）"
 };

 // Instant zero-glitch A/B comparison toggle (true = 100% Bit-Perfect bypass without losing saved tuning)
 private static volatile boolean abBypass;
 private static volatile int abVer;
 public static boolean isAbBypass(){return abBypass;}
 public static int abVersion(){return abVer;}
 public static void setAbBypass(boolean on){abBypass=on;abVer++;}

 /** v2.40 Top-Journal 8-Core Acoustic Architecture parameters (Bark Veil-Lifter, 513-Bin Soothe Melter, DirAC 3D+Elevation, Harmonic/Transient BWE, Habets Blind Dereverb, Phase-Locked Sub-Octave+Bass Align, 3-Band Janssen Dynamic Liberation, Jiles-Atherton Tape, 3-Level Intensity, 16-ch FDN, KEMAR/.sofa HRTF, HPSS Stems, Ear-Canal HpTF). */
 public static final class AdvParams {
  public static final AdvParams DEFAULT=new AdvParams(HallFdnEngine.MODE_AUTO,HrtfEngine.MODE_OFF,100,100,DynamicRestorer.MODE_OFF,0,0,0,0,HeadTracker.MODE_OFF,false,0,false,false,StudyMode.BETA_OFF,SleepAmbientEngine.OFF,0,0,false,EarCalibration.EMPTY,false,false,false,false,false,false,false,UsbExclusive.STRENGTH_STANDARD);
  public final int hallFdnMode,hrtfMode,hrtfHeadScale,hrtfPinnaDepth,dynRestoreMode;
  public final int stemVocalDbX10,stemHarmonicDbX10,stemPercussiveDbX10,stemBackingWidth;
  public final int headTrackingMode,sofaVersion;
  public final boolean phaseLinearMode;
  public final boolean sleepSoft,studySteady;
  public final int studyBetaMode,ambientType,ambientMixPct;
  public final int paeMode;
  public final boolean dynamicUnmask;
  public final EarCalibration earCal;
  public final boolean veilMode,stage3dPro,bweMode,tapeMode;
  public final boolean sootheMode,dereverbMode,subOctaveMode;
  public final int v240Strength;
  public AdvParams(int hallFdnMode,int hrtfMode,int hrtfHeadScale,int hrtfPinnaDepth,int dynRestoreMode){
   this(hallFdnMode,hrtfMode,hrtfHeadScale,hrtfPinnaDepth,dynRestoreMode,0,0,0,0,HeadTracker.MODE_OFF,false,0,false,false,StudyMode.BETA_OFF,SleepAmbientEngine.OFF,0,0,false,EarCalibration.EMPTY,false,false,false,false,false,false,false,UsbExclusive.STRENGTH_STANDARD);
  }
  public AdvParams(int hallFdnMode,int hrtfMode,int hrtfHeadScale,int hrtfPinnaDepth,int dynRestoreMode,
                   int stemVocalDbX10,int stemHarmonicDbX10,int stemPercussiveDbX10,int stemBackingWidth,
                   int headTrackingMode,boolean phaseLinearMode,int sofaVersion){
   this(hallFdnMode,hrtfMode,hrtfHeadScale,hrtfPinnaDepth,dynRestoreMode,stemVocalDbX10,stemHarmonicDbX10,stemPercussiveDbX10,stemBackingWidth,headTrackingMode,phaseLinearMode,sofaVersion,false,false,StudyMode.BETA_OFF,SleepAmbientEngine.OFF,0,0,false,EarCalibration.EMPTY,false,false,false,false,false,false,false,UsbExclusive.STRENGTH_STANDARD);
  }
  public AdvParams(int hallFdnMode,int hrtfMode,int hrtfHeadScale,int hrtfPinnaDepth,int dynRestoreMode,
                   int stemVocalDbX10,int stemHarmonicDbX10,int stemPercussiveDbX10,int stemBackingWidth,
                   int headTrackingMode,boolean phaseLinearMode,int sofaVersion,
                   boolean sleepSoft,boolean studySteady,int studyBetaMode,int ambientType,int ambientMixPct){
   this(hallFdnMode,hrtfMode,hrtfHeadScale,hrtfPinnaDepth,dynRestoreMode,stemVocalDbX10,stemHarmonicDbX10,stemPercussiveDbX10,stemBackingWidth,headTrackingMode,phaseLinearMode,sofaVersion,sleepSoft,studySteady,studyBetaMode,ambientType,ambientMixPct,0,false,EarCalibration.EMPTY,false,false,false,false,false,false,false,UsbExclusive.STRENGTH_STANDARD);
  }
  public AdvParams(int hallFdnMode,int hrtfMode,int hrtfHeadScale,int hrtfPinnaDepth,int dynRestoreMode,
                   int stemVocalDbX10,int stemHarmonicDbX10,int stemPercussiveDbX10,int stemBackingWidth,
                   int headTrackingMode,boolean phaseLinearMode,int sofaVersion,
                   boolean sleepSoft,boolean studySteady,int studyBetaMode,int ambientType,int ambientMixPct,
                   int paeMode,boolean dynamicUnmask,EarCalibration earCal){
   this(hallFdnMode,hrtfMode,hrtfHeadScale,hrtfPinnaDepth,dynRestoreMode,stemVocalDbX10,stemHarmonicDbX10,stemPercussiveDbX10,stemBackingWidth,headTrackingMode,phaseLinearMode,sofaVersion,sleepSoft,studySteady,studyBetaMode,ambientType,ambientMixPct,paeMode,dynamicUnmask,earCal,false,false,false,false,false,false,false,UsbExclusive.STRENGTH_STANDARD);
  }
  public AdvParams(int hallFdnMode,int hrtfMode,int hrtfHeadScale,int hrtfPinnaDepth,int dynRestoreMode,
                   int stemVocalDbX10,int stemHarmonicDbX10,int stemPercussiveDbX10,int stemBackingWidth,
                   int headTrackingMode,boolean phaseLinearMode,int sofaVersion,
                   boolean sleepSoft,boolean studySteady,int studyBetaMode,int ambientType,int ambientMixPct,
                   int paeMode,boolean dynamicUnmask,EarCalibration earCal,
                   boolean veilMode,boolean stage3dPro,boolean bweMode,boolean tapeMode){
   this(hallFdnMode,hrtfMode,hrtfHeadScale,hrtfPinnaDepth,dynRestoreMode,stemVocalDbX10,stemHarmonicDbX10,stemPercussiveDbX10,stemBackingWidth,headTrackingMode,phaseLinearMode,sofaVersion,sleepSoft,studySteady,studyBetaMode,ambientType,ambientMixPct,paeMode,dynamicUnmask,earCal,veilMode,stage3dPro,bweMode,tapeMode,false,false,false,UsbExclusive.STRENGTH_STANDARD);
  }
  public AdvParams(int hallFdnMode,int hrtfMode,int hrtfHeadScale,int hrtfPinnaDepth,int dynRestoreMode,
                   int stemVocalDbX10,int stemHarmonicDbX10,int stemPercussiveDbX10,int stemBackingWidth,
                   int headTrackingMode,boolean phaseLinearMode,int sofaVersion,
                   boolean sleepSoft,boolean studySteady,int studyBetaMode,int ambientType,int ambientMixPct,
                   int paeMode,boolean dynamicUnmask,EarCalibration earCal,
                   boolean veilMode,boolean stage3dPro,boolean bweMode,boolean tapeMode,
                   boolean sootheMode,boolean dereverbMode,boolean subOctaveMode,int v240Strength){
   this.hallFdnMode=Math.max(HallFdnEngine.MODE_AUTO,Math.min(HallFdnEngine.MODE_CATHEDRAL,hallFdnMode));
   this.hrtfMode=Math.max(HrtfEngine.MODE_OFF,Math.min(HrtfEngine.MODE_FRONTAL_3D,hrtfMode));
   this.hrtfHeadScale=HrtfEngine.clampHeadScale(hrtfHeadScale);
   this.hrtfPinnaDepth=HrtfEngine.clampPinnaDepth(hrtfPinnaDepth);
   this.dynRestoreMode=Math.max(DynamicRestorer.MODE_OFF,Math.min(DynamicRestorer.MODE_STRONG,dynRestoreMode));
   this.stemVocalDbX10=Math.max(-120,Math.min(60,stemVocalDbX10));
   this.stemHarmonicDbX10=Math.max(-120,Math.min(60,stemHarmonicDbX10));
   this.stemPercussiveDbX10=Math.max(-120,Math.min(60,stemPercussiveDbX10));
   this.stemBackingWidth=Math.max(0,Math.min(100,stemBackingWidth));
   this.headTrackingMode=Math.max(HeadTracker.MODE_OFF,Math.min(HeadTracker.MODE_PHONE_GYRO,headTrackingMode));
   this.phaseLinearMode=phaseLinearMode;
   this.sofaVersion=sofaVersion;
   this.sleepSoft=sleepSoft;
   this.studySteady=studySteady;
   this.studyBetaMode=Math.max(StudyMode.BETA_OFF,Math.min(StudyMode.GAMMA_40HZ,studyBetaMode));
   this.ambientType=Math.max(SleepAmbientEngine.OFF,Math.min(SleepAmbientEngine.MAX_TYPE,ambientType));
   this.ambientMixPct=this.ambientType==SleepAmbientEngine.OFF?0:Math.max(0,Math.min(55,ambientMixPct));
   this.paeMode=Math.max(0,Math.min(2,paeMode));
   this.dynamicUnmask=dynamicUnmask;
   this.earCal=earCal==null?EarCalibration.EMPTY:earCal;
   this.veilMode=veilMode;
   this.stage3dPro=stage3dPro;
   this.bweMode=bweMode;
   this.tapeMode=tapeMode;
   this.sootheMode=sootheMode;
   this.dereverbMode=dereverbMode;
   this.subOctaveMode=subOctaveMode;
   this.v240Strength=Math.max(UsbExclusive.STRENGTH_GENTLE,Math.min(UsbExclusive.STRENGTH_EXTREME,v240Strength));
  }
  public boolean hasStemMix(){
   return StemMixerEngine.isActive(stemVocalDbX10,stemHarmonicDbX10,stemPercussiveDbX10,stemBackingWidth);
  }
  public boolean hasStftWork(){return hasStemMix() || paeMode>0 || veilMode || stage3dPro || bweMode || sootheMode || dereverbMode || subOctaveMode;}
  public boolean hasEarCal(){return earCal!=null && earCal.isActive();}
  public boolean hasOverlayActive(){
   return sleepSoft
    || studySteady
    || studyBetaMode>StudyMode.BETA_OFF
    || (ambientType>SleepAmbientEngine.OFF && ambientMixPct>0)
    || stemVocalDbX10<0;
  }
  public boolean hasActiveProcess(int convolverPreset){
   return HallFdnEngine.resolveEffectiveMode(hallFdnMode,convolverPreset)>HallFdnEngine.MODE_OFF
    || hrtfMode>HrtfEngine.MODE_OFF
    || dynRestoreMode>DynamicRestorer.MODE_OFF
    || hasStftWork()
    || hasEarCal()
    || tapeMode
    || subOctaveMode
    || sleepSoft
    || studySteady
    || studyBetaMode>StudyMode.BETA_OFF
    || (ambientType>SleepAmbientEngine.OFF && ambientMixPct>0);
  }
  public int hash(){
   int h=hallFdnMode*31+hrtfMode*131+hrtfHeadScale*17+hrtfPinnaDepth*19+dynRestoreMode*23;
   h=h*31+stemVocalDbX10*7+stemHarmonicDbX10*11+stemPercussiveDbX10*13+stemBackingWidth*29;
   h=h*31+headTrackingMode*41+(phaseLinearMode?97:0)+sofaVersion*101;
   h=h*31+(sleepSoft?151:0)+(studySteady?173:0)+studyBetaMode*191+ambientType*211+((ambientType>SleepAmbientEngine.OFF && ambientMixPct>0)?233:0);
   h=h*31+paeMode*251+(dynamicUnmask?263:0)+(veilMode?277:0)+(stage3dPro?281:0)+(bweMode?293:0)+(tapeMode?307:0)+(sootheMode?311:0)+(dereverbMode?313:0)+(subOctaveMode?317:0)+v240Strength*331^(earCal==null?0:earCal.signature.hashCode());
   return h;
  }
 }

 public static final class Config {
  public final int eqPreset,stage3d,bassDb,vocalDb,airDb,crossfeed,warmth,balanceSteps,deessDb;
  public final int convolver,clarity,subBass;
  public final int multiband,holographic,dseeMode,convMix;
  public final boolean loudnessNorm,ispProtect,lossyAir,nightLoudness,loudnessMakeup;
  public final ParametricEq peq;

  public Config(int eq,int s3d){this(eq,s3d,0,0,0,false,0,0,0,0,false,false,false,ParametricEq.EMPTY,0,0,0,false,0,0,0,100);}
  public Config(int eq,int s3d,int bassDb,int vocalDb){this(eq,s3d,bassDb,vocalDb,0,false,0,0,0,0,false,false,false,ParametricEq.EMPTY,0,0,0,false,0,0,0,100);}
  public Config(int eq,int s3d,int bassDb,int vocalDb,int airDb,boolean loudnessNorm){this(eq,s3d,bassDb,vocalDb,airDb,loudnessNorm,0,0,0,0,false,false,false,ParametricEq.EMPTY,0,0,0,false,0,0,0,100);}
  public Config(int eq,int s3d,int bassDb,int vocalDb,int airDb,boolean loudnessNorm,int crossfeed,int warmth,int balanceSteps){
   this(eq,s3d,bassDb,vocalDb,airDb,loudnessNorm,crossfeed,warmth,balanceSteps,0,false,false,false,ParametricEq.EMPTY,0,0,0,false,0,0,0,100);
  }
  public Config(int eq,int s3d,int bassDb,int vocalDb,int airDb,boolean loudnessNorm,int crossfeed,int warmth,int balanceSteps,int deessDb,boolean ispProtect,boolean lossyAir){
   this(eq,s3d,bassDb,vocalDb,airDb,loudnessNorm,crossfeed,warmth,balanceSteps,deessDb,ispProtect,lossyAir,false,ParametricEq.EMPTY,0,0,0,false,0,0,lossyAir?1:0,100);
  }
  public Config(int eq,int s3d,int bassDb,int vocalDb,int airDb,boolean loudnessNorm,int crossfeed,int warmth,int balanceSteps,int deessDb,boolean ispProtect,boolean lossyAir,boolean nightLoudness,ParametricEq peq){
   this(eq,s3d,bassDb,vocalDb,airDb,loudnessNorm,crossfeed,warmth,balanceSteps,deessDb,ispProtect,lossyAir,nightLoudness,peq,0,0,0,false,0,0,lossyAir?1:0,100);
  }
  public Config(int eq,int s3d,int bassDb,int vocalDb,int airDb,boolean loudnessNorm,int crossfeed,int warmth,int balanceSteps,int deessDb,boolean ispProtect,boolean lossyAir,boolean nightLoudness,ParametricEq peq,int convolver,int clarity,int subBass,boolean loudnessMakeup){
   this(eq,s3d,bassDb,vocalDb,airDb,loudnessNorm,crossfeed,warmth,balanceSteps,deessDb,ispProtect,lossyAir,nightLoudness,peq,convolver,clarity,subBass,loudnessMakeup,0,0,lossyAir?1:0,100);
  }
  public Config(int eq,int s3d,int bassDb,int vocalDb,int airDb,boolean loudnessNorm,int crossfeed,int warmth,int balanceSteps,int deessDb,boolean ispProtect,boolean lossyAir,boolean nightLoudness,ParametricEq peq,int convolver,int clarity,int subBass,boolean loudnessMakeup,int multiband,int holographic,int dseeMode,int convMix){
   this.eqPreset=Math.max(0,Math.min(EQ_NAMES.length-1,eq));
   this.stage3d=Math.max(0,Math.min(STAGE3D_NAMES.length-1,s3d));
   this.bassDb=Math.max(-6,Math.min(6,bassDb));
   this.vocalDb=Math.max(-6,Math.min(6,vocalDb));
   this.airDb=Math.max(-6,Math.min(6,airDb));
   this.loudnessNorm=loudnessNorm;
   this.crossfeed=Math.max(0,Math.min(CROSSFEED_NAMES.length-1,crossfeed));
   this.warmth=Math.max(0,Math.min(WARMTH_NAMES.length-1,warmth));
   this.balanceSteps=Math.max(-15,Math.min(15,balanceSteps));
   this.deessDb=Math.max(-6,Math.min(2,deessDb));
   this.ispProtect=ispProtect;
   this.dseeMode=Math.max(0,Math.min(DSEE_NAMES.length-1,dseeMode>0?dseeMode:(lossyAir?1:0)));
   this.lossyAir=this.dseeMode>0;
   this.nightLoudness=nightLoudness;
   this.peq=peq==null?ParametricEq.EMPTY:peq;
   this.convolver=Math.max(0,Math.min(Convolver.PRESET_NAMES.length-1,convolver));
   this.clarity=Math.max(0,Math.min(CLARITY_NAMES.length-1,clarity));
   this.subBass=Math.max(0,Math.min(SUBBASS_NAMES.length-1,subBass));
   this.loudnessMakeup=loudnessMakeup;
   this.multiband=Math.max(0,Math.min(MULTIBAND_NAMES.length-1,multiband));
   this.holographic=Math.max(0,Math.min(HOLO_NAMES.length-1,holographic));
   this.convMix=Math.max(20,Math.min(100,convMix));
  }

  public Config withEqPreset(int v){return new Config(v,stage3d,bassDb,vocalDb,airDb,loudnessNorm,crossfeed,warmth,balanceSteps,deessDb,ispProtect,lossyAir,nightLoudness,peq,convolver,clarity,subBass,loudnessMakeup,multiband,holographic,dseeMode,convMix);}
  public Config withStage3d(int v){return new Config(eqPreset,v,bassDb,vocalDb,airDb,loudnessNorm,crossfeed,warmth,balanceSteps,deessDb,ispProtect,lossyAir,nightLoudness,peq,convolver,clarity,subBass,loudnessMakeup,multiband,holographic,dseeMode,convMix);}
  public Config withCrossfeed(int v){return new Config(eqPreset,stage3d,bassDb,vocalDb,airDb,loudnessNorm,v,warmth,balanceSteps,deessDb,ispProtect,lossyAir,nightLoudness,peq,convolver,clarity,subBass,loudnessMakeup,multiband,holographic,dseeMode,convMix);}
  public Config withWarmth(int v){return new Config(eqPreset,stage3d,bassDb,vocalDb,airDb,loudnessNorm,crossfeed,v,balanceSteps,deessDb,ispProtect,lossyAir,nightLoudness,peq,convolver,clarity,subBass,loudnessMakeup,multiband,holographic,dseeMode,convMix);}
  public Config withTones(int b,int vo,int d,int a,int bal){return new Config(eqPreset,stage3d,b,vo,a,loudnessNorm,crossfeed,warmth,bal,d,ispProtect,lossyAir,nightLoudness,peq,convolver,clarity,subBass,loudnessMakeup,multiband,holographic,dseeMode,convMix);}
  public Config withConvolver(int v){return new Config(eqPreset,stage3d,bassDb,vocalDb,airDb,loudnessNorm,crossfeed,warmth,balanceSteps,deessDb,ispProtect,lossyAir,nightLoudness,peq,v,clarity,subBass,loudnessMakeup,multiband,holographic,dseeMode,convMix);}
  public Config withConvMix(int v){return new Config(eqPreset,stage3d,bassDb,vocalDb,airDb,loudnessNorm,crossfeed,warmth,balanceSteps,deessDb,ispProtect,lossyAir,nightLoudness,peq,convolver,clarity,subBass,loudnessMakeup,multiband,holographic,dseeMode,v);}
  public Config withClarity(int v){return new Config(eqPreset,stage3d,bassDb,vocalDb,airDb,loudnessNorm,crossfeed,warmth,balanceSteps,deessDb,ispProtect,lossyAir,nightLoudness,peq,convolver,v,subBass,loudnessMakeup,multiband,holographic,dseeMode,convMix);}
  public Config withSubBass(int v){return new Config(eqPreset,stage3d,bassDb,vocalDb,airDb,loudnessNorm,crossfeed,warmth,balanceSteps,deessDb,ispProtect,lossyAir,nightLoudness,peq,convolver,clarity,v,loudnessMakeup,multiband,holographic,dseeMode,convMix);}
  public Config withMultiband(int v){return new Config(eqPreset,stage3d,bassDb,vocalDb,airDb,loudnessNorm,crossfeed,warmth,balanceSteps,deessDb,ispProtect,lossyAir,nightLoudness,peq,convolver,clarity,subBass,loudnessMakeup,v,holographic,dseeMode,convMix);}
  public Config withHolographic(int v){return new Config(eqPreset,stage3d,bassDb,vocalDb,airDb,loudnessNorm,crossfeed,warmth,balanceSteps,deessDb,ispProtect,lossyAir,nightLoudness,peq,convolver,clarity,subBass,loudnessMakeup,multiband,v,dseeMode,convMix);}
  public Config withDseeMode(int v){return new Config(eqPreset,stage3d,bassDb,vocalDb,airDb,loudnessNorm,crossfeed,warmth,balanceSteps,deessDb,ispProtect,v>0,nightLoudness,peq,convolver,clarity,subBass,loudnessMakeup,multiband,holographic,v,convMix);}
  public Config withIspProtect(boolean v){return new Config(eqPreset,stage3d,bassDb,vocalDb,airDb,loudnessNorm,crossfeed,warmth,balanceSteps,deessDb,v,lossyAir,nightLoudness,peq,convolver,clarity,subBass,loudnessMakeup,multiband,holographic,dseeMode,convMix);}
  public Config withLossyAir(boolean v){return withDseeMode(v?1:0);}
  public Config withNightLoudness(boolean v){return new Config(eqPreset,stage3d,bassDb,vocalDb,airDb,loudnessNorm,crossfeed,warmth,balanceSteps,deessDb,ispProtect,lossyAir,v,peq,convolver,clarity,subBass,loudnessMakeup,multiband,holographic,dseeMode,convMix);}
  public Config withLoudnessNorm(boolean v){return new Config(eqPreset,stage3d,bassDb,vocalDb,airDb,v,crossfeed,warmth,balanceSteps,deessDb,ispProtect,lossyAir,nightLoudness,peq,convolver,clarity,subBass,loudnessMakeup,multiband,holographic,dseeMode,convMix);}
  public Config withLoudnessMakeup(boolean v){return new Config(eqPreset,stage3d,bassDb,vocalDb,airDb,loudnessNorm,crossfeed,warmth,balanceSteps,deessDb,ispProtect,lossyAir,nightLoudness,peq,convolver,clarity,subBass,v,multiband,holographic,dseeMode,convMix);}
  public Config withPeq(ParametricEq v){return new Config(eqPreset,stage3d,bassDb,vocalDb,airDb,loudnessNorm,crossfeed,warmth,balanceSteps,deessDb,ispProtect,lossyAir,nightLoudness,v,convolver,clarity,subBass,loudnessMakeup,multiband,holographic,dseeMode,convMix);}

  public boolean isBitPerfectBypass(){
   return eqPreset==0 && stage3d==0 && bassDb==0 && vocalDb==0 && airDb==0
    && !loudnessNorm && crossfeed==0 && warmth==0 && balanceSteps==0
    && deessDb==0 && !ispProtect && dseeMode==0 && !nightLoudness && peq.isEmpty()
    && convolver==0 && clarity==0 && subBass==0 && multiband==0 && holographic==0;
  }
  public String shortTag(){
   if(abBypass)return "A/B原声直通";
   if(isBitPerfectBypass())return "";
   StringBuilder b=new StringBuilder();
   if(convolver>0){b.append(Convolver.PRESET_SHORT[convolver]);}
   if(multiband>0){if(b.length()>0)b.append('+');b.append(multiband==2?"母带重制":"微细节");}
   if(holographic>0){if(b.length()>0)b.append('+');b.append(holographic==2?"全息3D":"脱塞");}
   if(clarity>0){if(b.length()>0)b.append('+');b.append(clarity==2?"极致揭纱":"揭纱");}
   if(subBass>0){if(b.length()>0)b.append('+');b.append(subBass==2?"低音炮":"深潜");}
   if(dseeMode>0){if(b.length()>0)b.append('+');b.append(dseeMode==2?"DSEE全频":"DSEE极清");}
   if(!peq.isEmpty()){if(b.length()>0)b.append('+');b.append("PEQ").append(peq.bands.size()).append("段");}
   if(eqPreset>0){
    if(b.length()>0)b.append('+');
    String name=eqPreset==1?"IE200":eqPreset==2?"美人鱼":eqPreset==3?"摇滚通透":eqPreset==4?"温润人声":eqPreset==5?"IE200人声":eqPreset==6?"蓝牙特调":eqPreset==7?"IE200参考":"美人鱼解析";
    b.append(name);
   }
   if(bassDb!=0 || vocalDb!=0 || airDb!=0 || deessDb!=0){if(b.length()>0)b.append('+');b.append("微调");}
   if(crossfeed>0){if(b.length()>0)b.append('+');b.append("BS2B");}
   if(stage3d>0){if(b.length()>0)b.append('+');b.append(stage3d==1?"自然声场":"全景声场");}
   if(warmth>0){if(b.length()>0)b.append('+');b.append(warmth==1?"电子管":"胆机");}
   if(nightLoudness){if(b.length()>0)b.append('+');b.append("夜听等响");}
   if(ispProtect){if(b.length()>0)b.append('+');b.append("防削波");}
   if(balanceSteps!=0){if(b.length()>0)b.append('+');b.append("平衡");}
   if(loudnessNorm){if(b.length()>0)b.append('+');b.append("等响");}
   return b.toString();
  }
  public String compactButtonLabel(){
   if(abBypass)return "原声对比";
   if(convolver>0)return "音质·"+Convolver.PRESET_SHORT[convolver];
   if(multiband>0)return "音质·母带重制";
   if(holographic>0)return "音质·全息脱塞";
   if(clarity>0)return clarity==2?"音质·揭纱Pro":"音质·揭纱";
   if(subBass>0)return "音质·低音炮";
   if(!peq.isEmpty())return "音质·PEQ";
   if(eqPreset==1 || eqPreset==7)return "音质·IE200";
   if(eqPreset==5)return "音质·人声";
   if(eqPreset==2 || eqPreset==8)return "音质·美人鱼";
   if(eqPreset==6)return "音质·蓝牙";
   if(crossfeed>0)return "音质·BS2B";
   if(stage3d>0)return stage3d==1?"自然声场":"全景声场";
   if(warmth>0)return "音质·胆机";
   if(nightLoudness || ispProtect || dseeMode>0)return "音质·母带";
   if(!isBitPerfectBypass())return "音质·微调";
   return "音质·直通";
  }
 }

 public static String compactModeBadge(Context c){
  if(abBypass)return "原声对比";
  int mm=activeMasterMode(c);
  if(mm>0 && mm<MASTER_MODE_NAMES.length)return MASTER_MODE_NAMES[mm];
  return load(c).compactButtonLabel().replace("音质·","");
 }

 public static String dbOffsetLabel(int db){return db==0?"0 dB（默认）":String.format(Locale.US,"%+d dB",db);}
 public static String balanceLabel(int steps){
  int s=Math.max(-15,Math.min(15,steps));
  if(s==0)return "居中（0.0 dB）";
  return String.format(Locale.US,"%s %.1f dB",s<0?"偏左":"偏右",Math.abs(s)*0.2);
 }

 /** Computes SPL-aware ISO 226:2023 dynamic equal-loudness intensity [0.0..1.0] from volume [0..1] and live track LUFS (ref -14 LUFS). Zero at >=80 phon. */
 static double iso226Intensity(float volumeLevel,double trackLufs){
  return iso226Intensity(volumeLevel,trackLufs,PROFILE_GENERAL);
 }
 /** Profile-sensitivity-calibrated ISO 226:2023 intensity (high-sensitivity IEMs like IE 200 reach 80 phon at lower volume slider than BT earbuds). */
 static double iso226Intensity(float volumeLevel,double trackLufs,int profile){
  double v=Math.max(0.0,Math.min(1.0,volumeLevel));
  double lufs=(Double.isNaN(trackLufs) || Double.isInfinite(trackLufs))?-14.0:Math.max(-34.0,Math.min(-3.0,trackLufs));
  double profOffset=profile==PROFILE_IE200?4.0:(profile==PROFILE_MERMAID?2.5:(profile==PROFILE_BT?-3.0:0.0));
  double estPhon=80.0+(v-0.72)*53.0+(lufs+14.0)*0.90+profOffset;
  if(estPhon>=80.0)return 0.0;
  return Math.max(0.0,Math.min(1.0,(80.0-estPhon)/31.0));
 }
 /** Computes ISO 226:2023 dynamic low-volume compensation intensity [0.0..1.0] at reference -14 LUFS. Zero at >=72%. */
 static double nightLoudnessFactor(float volumeLevel){
  return iso226Intensity(volumeLevel,-14.0,PROFILE_GENERAL);
 }

 /** Pure builder for the 8 zero-overlap high-contrast Master Sound Modes (4x2 matrix). */
 public static Config buildMasterMode(int prof,int mode,Config cur){
  int iemEq=prof==PROFILE_IE200?1:(prof==PROFILE_MERMAID?2:(prof==PROFILE_BT?6:0));
  int iemDeess=(prof==PROFILE_IE200 || prof==PROFILE_MERMAID)?-2:0;
  int bal=cur==null?0:cur.balanceSteps;
  boolean night=cur!=null && cur.nightLoudness;
  ParametricEq peq=cur==null?ParametricEq.EMPTY:cur.peq;
  switch(mode){
   case 0:
    return new Config(0,0,0,0,0,false,0,0,bal,0,false,false,false,ParametricEq.EMPTY,0,0,0,false,0,0,0,100);
   case 1:{
    // 旗舰揭纱：最亮、最脆、零混响拖尾——刀刻瞬态 + 极清空气 + 1024 阶晶透 FIR
    int conv=prof==PROFILE_IE200?Convolver.PRESET_IE200_FLAGSHIP:(prof==PROFILE_MERMAID?Convolver.PRESET_MERMAID_FLAGSHIP:Convolver.PRESET_OFF);
    int eq=conv==0?3:0;
    int air=(prof==PROFILE_MERMAID || prof==PROFILE_GENERAL)?3:2;
    int deess=(conv==0 && prof==PROFILE_GENERAL)?-2:0;
    return new Config(eq,0,0,0,air,false,0,0,bal,deess,true,true,night,peq,conv,2,0,true,0,0,1,100);
   }
   case 2:
    // 醇厚胆机：浓郁甲类电子管偶次谐波 + 饱满下潜 + 温润中频密度 + BS2B 自然外化（零刺耳模拟暖味）
    return new Config(iemEq,0,iemEq==1?0:1,2,0,false,1,2,bal,iemEq>0?0:-2,true,false,night,peq,Convolver.PRESET_TUBE_CONSOLE,0,1,true,1,0,0,100);
   case 3:
    // 维也纳厅：1.90 秒 16 路 FDN 真金色大厅丝绒余韵 + 21.3ms 木质早期反射（古典/钢琴/学习纯音乐专属）
    return new Config(iemEq,0,0,0,1,false,0,1,bal,0,true,true,night,peq,Convolver.PRESET_HALL,0,0,true,0,1,1,90);
   case 4:
    // 全景声场：一耳朵拉宽出脑的 3D 广角脱塞声场 + 宽幕影院/大编制空间感 + 紧致低潜
    return new Config(iemEq,0,iemEq==1?-1:0,0,2,false,0,0,bal,0,true,true,night,peq,Convolver.PRESET_CINEMA_IMAX,1,1,true,0,2,1,94);
   case 5:
    // 清甜人声：歌手直接拉到面前唱——清胸闷 + 人声近场浮雕 + 精准斩齿音 + 银铃水润泛音
    return new Config(iemEq,0,-2,3,2,false,0,1,bal,iemEq>0?0:-2,true,true,night,peq,Convolver.PRESET_FEMALE_VOCAL,1,0,true,0,0,1,100);
   case 6:
    // 电音炮王：澎湃 2 档虚拟低音炮 + 柏林超低潜箱体 + 深挖 210Hz 桶音 + 刀刻鼓点重锤
    return new Config(iemEq,0,iemEq==1?0:2,0,1,false,0,0,bal,0,true,true,night,peq,Convolver.PRESET_CLUB_SUB,2,2,true,1,1,1,100);
   case 7:
    // ACG燃曲：专治密集日系摇滚/动漫编曲——高速双踩极速瞬态 + 密集吉他墙拎出清晰人声 + 护耳斩刺
    return new Config(iemEq,0,iemEq==1?0:1,2,2,false,0,0,bal,iemEq>0?0:-2,true,true,night,peq,Convolver.PRESET_ACG_ANISONG,2,1,true,2,0,1,100);
   case 8:
   default:
    // 黑胶夜听：强制 ISO 226 深夜小音量补偿 + 复古黑胶盘带暖声底 + 13kHz 自然滚降，睡前/老歌彻底零刺激
    return new Config(iemEq,0,iemEq==1?0:1,1,-3,false,0,2,bal,-2,true,false,true,peq,Convolver.PRESET_VINYL_MASTER,0,0,true,0,0,0,100);
  }
 }

 static int migrateLegacyMode140(int oldMode){
  final int[] map={0,1,2,3,5,7,13,6,9,14,15,12,16};
  return (oldMode>=0 && oldMode<map.length)?map[oldMode]:oldMode;
 }

 static int migrateLegacyMode210(int old16){
  // Maps old 16-mode IDs (v1.40-v2.01) cleanly into the 8 zero-overlap modes
  final int[] map={0, 2, 4, 1, 1, 4, 3, 4, 4, 5, 2, 1, 8, 2, 8, 6, 7};
  return (old16>=0 && old16<map.length)?map[old16]:1;
 }

 /** v2.40 smart mode pairing for all 8 user-visible top-journal switches (0 = all OFF for exact Bit-Perfect). */
 public static void applyModeV230Switches(Context c,int mode){
  if(c==null)return;
  boolean veil=false,soothe=false,bwe=false,s3d=false,derev=false,subOct=false,tape=false;
  int dyn=DynamicRestorer.MODE_OFF;
  switch(mode){
   case 1: veil=true; soothe=true; bwe=true; dyn=DynamicRestorer.MODE_SMART; break;            // 旗舰揭纱
   case 2: soothe=true; subOct=true; tape=true; dyn=DynamicRestorer.MODE_SMART; break;         // 醇厚胆机
   case 3: veil=true; soothe=true; s3d=true; break;                                            // 维也纳厅
   case 4: veil=true; s3d=true; bwe=true; subOct=true; break;                                  // 全景声场
   case 5: veil=true; soothe=true; bwe=true; derev=true; tape=true; break;                     // 清甜人声
   case 6: bwe=true; subOct=true; dyn=DynamicRestorer.MODE_SMART; break;                       // 电音炮王
   case 7: veil=true; soothe=true; bwe=true; dyn=DynamicRestorer.MODE_SMART; break;            // ACG燃曲
   case 8: soothe=true; tape=true; dyn=DynamicRestorer.MODE_SMART; break;                      // 黑胶夜听
   default: break;                                                                             // 0 原声直通
  }
  UsbExclusive.setVeilMode(c,veil);
  UsbExclusive.setSootheMode(c,soothe);
  UsbExclusive.setBweMode(c,bwe);
  UsbExclusive.setDynRestoreMode(c,dyn);
  UsbExclusive.setStage3dPro(c,s3d);
  UsbExclusive.setDereverbMode(c,derev);
  UsbExclusive.setSubOctaveMode(c,subOct);
  UsbExclusive.setTapeMode(c,tape);
 }

 /** Applies one of the 8 flagship one-tap Master Sound Modes tailored to the active headphone profile. */
 public static Config applyMasterMode(Context c,int mode){
  abBypass=false;abVer++;
  int prof=activeProfile(c);
  if(mode==0){
   ParametricEq.clear(c);
   EarCalibration.setEnabled(c,false);
   UsbExclusive.setHallFdnMode(c,HallFdnEngine.MODE_AUTO);
   UsbExclusive.setHrtfMode(c,HrtfEngine.MODE_OFF);
   UsbExclusive.setStemPreset(c,StemMixerEngine.PRESET_OFF);
   UsbExclusive.setPaeMode(c,0);
   UsbExclusive.setHeadTrackingMode(c,HeadTracker.MODE_OFF);
   UsbExclusive.setPhaseLinearMode(c,false);
  }
  applyModeV230Switches(c,mode);
  Config next=buildMasterMode(prof,mode,load(c));
  saveProfile(c,prof,next,mode);
  return next;
 }

 public static int activeMasterMode(Context c){
  if(c==null)return -1;
  int idx=activeProfile(c);
  SharedPreferences p=c.getSharedPreferences("playback",0);
  String key=profilePrefix(idx)+"dspMasterMode";
  if(p.contains(key)){
   int raw=p.getInt(key,-1);
   int ver=p.getInt(profilePrefix(idx)+"dspTuningVer",0);
   if(raw>0 && ver<TUNING_VER){
    int m=ver<140?migrateLegacyMode140(raw):raw;
    return ver<210?migrateLegacyMode210(m):m;
   }
   return (raw>=0 && raw<MASTER_MODE_NAMES.length)?raw:-1;
  }
  Config cur=loadProfile(c,idx);
  if(cur.isBitPerfectBypass())return 0;
  if(idx==PROFILE_IE200 || idx==PROFILE_MERMAID)return 1;
  return -1;
 }

 public static int activeProfile(Context c){
  if(c==null)return PROFILE_GENERAL;
  int p=c.getSharedPreferences("playback",0).getInt("dspProfile",PROFILE_GENERAL);
  return Math.max(0,Math.min(PROFILE_NAMES.length-1,p));
 }
 public static void selectProfile(Context c,int profile){
  if(c==null)return;
  int clamped=Math.max(0,Math.min(PROFILE_NAMES.length-1,profile));
  SharedPreferences.Editor ed=c.getSharedPreferences("playback",0).edit().putInt("dspProfile",clamped);
  if(clamped!=PROFILE_BT)ed.putInt("dspLastWiredProfile",clamped);
  ed.apply();
 }
 public static int lastWiredProfile(Context c){
  if(c==null)return PROFILE_GENERAL;
  int p=c.getSharedPreferences("playback",0).getInt("dspLastWiredProfile",PROFILE_GENERAL);
  return (p>=0 && p<PROFILE_BT)?p:PROFILE_GENERAL;
 }
 public static int resolveAutoProfile(int currentProfile,int lastWired,boolean isBluetooth,boolean isWiredOrUsb){
  if(isWiredOrUsb){
   if(currentProfile==PROFILE_BT)return (lastWired>=0 && lastWired<PROFILE_BT)?lastWired:PROFILE_GENERAL;
   return currentProfile;
  }
  if(isBluetooth)return PROFILE_BT;
  return currentProfile;
 }
 /** Automatically switches to Bluetooth profile on BT connect and restores the user's wired IEM profile on wired/USB plug-in. */
 public static boolean autoSyncProfileForOutput(Context c,boolean isBluetooth,boolean isWiredOrUsb){
  if(c==null)return false;
  int cur=activeProfile(c);
  int next=resolveAutoProfile(cur,lastWiredProfile(c),isBluetooth,isWiredOrUsb);
  if(next==cur)return false;
  SharedPreferences.Editor ed=c.getSharedPreferences("playback",0).edit().putInt("dspProfile",next);
  if(next==PROFILE_BT && cur!=PROFILE_BT)ed.putInt("dspLastWiredProfile",cur);
  ed.apply();
  return true;
 }
 private static final int TUNING_VER=240;
 private static String profilePrefix(int profile){return profile<=0?"":("p"+profile+"_");}
 private static Config defaultForProfile(int profile){
  if(profile==PROFILE_IE200 || profile==PROFILE_MERMAID)return buildMasterMode(profile,1,null);
  if(profile==PROFILE_BT)return new Config(6,0,0,0,2,false,0,0,0,0,true,true,false,ParametricEq.EMPTY,0,1,0,true,0,0,1,100);
  return new Config(0,0,0,0,0,false,0,0,0,0,false,false,false,ParametricEq.EMPTY,0,0,0,false,0,0,0,100);
 }

 public static Config load(Context c){
  return loadProfile(c,activeProfile(c));
 }
 public static Config loadProfile(Context c,int profile){
  int idx=Math.max(0,Math.min(PROFILE_NAMES.length-1,profile));
  SharedPreferences p=c.getSharedPreferences("playback",0);
  String pre=profilePrefix(idx);
  Config def=defaultForProfile(idx);
  ParametricEq peq=ParametricEq.loadProfile(c,idx);
  if(idx>0 && !p.contains(pre+"dspEq") && !p.contains(pre+"dspConv")){
   return peq.isEmpty()?def:new Config(def.eqPreset,def.stage3d,def.bassDb,def.vocalDb,def.airDb,def.loudnessNorm,def.crossfeed,def.warmth,def.balanceSteps,def.deessDb,def.ispProtect,def.lossyAir,def.nightLoudness,peq,def.convolver,def.clarity,def.subBass,def.loudnessMakeup,def.multiband,def.holographic,def.dseeMode,def.convMix);
  }
  boolean legacyAir=p.getBoolean(pre+"dspLossyAir",def.lossyAir);
  int dsee=p.contains(pre+"dspDsee")?p.getInt(pre+"dspDsee",def.dseeMode):(legacyAir?1:0);
  Config loaded=new Config(
   p.getInt(pre+"dspEq",def.eqPreset),
   p.getInt(pre+"dspStage3d",def.stage3d),
   p.getInt(pre+"dspBassDb",def.bassDb),
   p.getInt(pre+"dspVocalDb",def.vocalDb),
   p.getInt(pre+"dspAirDb",def.airDb),
   p.getBoolean(pre+"dspLoudnessNorm",def.loudnessNorm),
   p.getInt(pre+"dspCrossfeed",def.crossfeed),
   p.getInt(pre+"dspWarmth",def.warmth),
   p.getInt(pre+"dspBalance",def.balanceSteps),
   p.getInt(pre+"dspDeessDb",def.deessDb),
   p.getBoolean(pre+"dspIspProtect",def.ispProtect),
   dsee>0,
   p.getBoolean(pre+"dspNightLoud",def.nightLoudness),
   peq,
   p.getInt(pre+"dspConv",def.convolver),
   p.getInt(pre+"dspClarity",def.clarity),
   p.getInt(pre+"dspSubBass",def.subBass),
   p.getBoolean(pre+"dspMakeup",def.loudnessMakeup),
   p.getInt(pre+"dspMultiband",def.multiband),
   p.getInt(pre+"dspHolo",def.holographic),
   dsee,
   p.getInt(pre+"dspConvMix",def.convMix)
  );
  int savedMode=p.contains(pre+"dspMasterMode")?p.getInt(pre+"dspMasterMode",-1):-1;
  int savedVer=p.getInt(pre+"dspTuningVer",0);
  if(savedMode>0 && savedVer<TUNING_VER){
   int targetMode=savedVer<140?migrateLegacyMode140(savedMode):savedMode;
   if(savedVer<210)targetMode=migrateLegacyMode210(targetMode);
   if(targetMode>=0 && targetMode<MASTER_MODE_NAMES.length){
    Config upgraded=buildMasterMode(idx,targetMode,loaded);
    if(idx==activeProfile(c))applyModeV230Switches(c,targetMode);
    saveProfile(c,idx,upgraded,targetMode);
    return upgraded;
   }
  }
  return loaded;
 }
 public static void save(Context c,Config cfg){
  saveProfile(c,activeProfile(c),cfg,cfg.isBitPerfectBypass()?0:-1);
 }
 public static void saveProfile(Context c,int profile,Config cfg){
  saveProfile(c,profile,cfg,cfg.isBitPerfectBypass()?0:-1);
 }
 private static void saveProfile(Context c,int profile,Config cfg,int masterMode){
  int idx=Math.max(0,Math.min(PROFILE_NAMES.length-1,profile));
  String pre=profilePrefix(idx);
  c.getSharedPreferences("playback",0).edit()
   .putInt(pre+"dspEq",cfg.eqPreset).putInt(pre+"dspStage3d",cfg.stage3d)
   .putInt(pre+"dspBassDb",cfg.bassDb).putInt(pre+"dspVocalDb",cfg.vocalDb).putInt(pre+"dspAirDb",cfg.airDb)
   .putBoolean(pre+"dspLoudnessNorm",cfg.loudnessNorm)
   .putInt(pre+"dspCrossfeed",cfg.crossfeed).putInt(pre+"dspWarmth",cfg.warmth).putInt(pre+"dspBalance",cfg.balanceSteps)
   .putInt(pre+"dspDeessDb",cfg.deessDb).putBoolean(pre+"dspIspProtect",cfg.ispProtect).putBoolean(pre+"dspLossyAir",cfg.dseeMode>0)
   .putBoolean(pre+"dspNightLoud",cfg.nightLoudness)
   .putInt(pre+"dspConv",cfg.convolver).putInt(pre+"dspClarity",cfg.clarity)
   .putInt(pre+"dspSubBass",cfg.subBass).putBoolean(pre+"dspMakeup",cfg.loudnessMakeup)
   .putInt(pre+"dspMultiband",cfg.multiband).putInt(pre+"dspHolo",cfg.holographic)
   .putInt(pre+"dspDsee",cfg.dseeMode).putInt(pre+"dspConvMix",cfg.convMix)
   .putInt(pre+"dspMasterMode",masterMode)
   .putInt(pre+"dspTuningVer",TUNING_VER)
   .apply();
 }
 public static Config setNightLoudness(Context c,boolean on){
  int prof=activeProfile(c);
  int mm=activeMasterMode(c);
  Config next=loadProfile(c,prof).withNightLoudness(on);
  int keepMode=next.isBitPerfectBypass()?0:(mm>0?mm:-1);
  saveProfile(c,prof,next,keepMode);
  return next;
 }
 public static void resetBitPerfect(Context c){
  abBypass=false;abVer++;
  ParametricEq.clear(c);
  EarCalibration.setEnabled(c,false);
  UsbExclusive.setHallFdnMode(c,HallFdnEngine.MODE_AUTO);
  UsbExclusive.setHrtfMode(c,HrtfEngine.MODE_OFF);
  UsbExclusive.setStemPreset(c,StemMixerEngine.PRESET_OFF);
  UsbExclusive.setPaeMode(c,0);
  UsbExclusive.setHeadTrackingMode(c,HeadTracker.MODE_OFF);
  UsbExclusive.setPhaseLinearMode(c,false);
  applyModeV230Switches(c,0);
  saveProfile(c,activeProfile(c),new Config(0,0,0,0,0,false,0,0,0,0,false,false,false,ParametricEq.EMPTY,0,0,0,false,0,0,0,100),0);
 }

 /** Vicanek (2016) analog-matched de-cramped biquad (shared with HrtfEngine & EarCalibration). */
 static final class Biquad {
  double b0=1,b1,b2,a1,a2,z1L,z2L,z1R,z2R;boolean active;
  void resetState(){z1L=z2L=z1R=z2R=0;}

  private void peakingRbj(int fs,double f0,double q,double db){
   double A=Math.pow(10.0,db/40.0),w0=2.0*Math.PI*f0/fs,cos=Math.cos(w0),alpha=Math.sin(w0)/(2.0*q);
   double a0=1.0+alpha/A;
   b0=(1.0+alpha*A)/a0;b1=(-2.0*cos)/a0;b2=(1.0-alpha*A)/a0;a1=(-2.0*cos)/a0;a2=(1.0-alpha/A)/a0;active=true;
  }
  private void highShelfRbj(int fs,double f0,double q,double db){
   double A=Math.pow(10.0,db/40.0),w0=2.0*Math.PI*f0/fs,cos=Math.cos(w0),sin=Math.sin(w0);
   double alpha=sin/(2.0*q),twoSqrtAAlpha=2.0*Math.sqrt(A)*alpha;
   double a0=(A+1.0)-(A-1.0)*cos+twoSqrtAAlpha;
   b0=A*((A+1.0)+(A-1.0)*cos+twoSqrtAAlpha)/a0;
   b1=-2.0*A*((A-1.0)+(A+1.0)*cos)/a0;
   b2=A*((A+1.0)+(A-1.0)*cos-twoSqrtAAlpha)/a0;
   a1=2.0*((A-1.0)-(A+1.0)*cos)/a0;
   a2=((A+1.0)-(A-1.0)*cos-twoSqrtAAlpha)/a0;active=true;
  }

  /** Vicanek (2016) matched peaking EQ: exact DC, f0, and analog Nyquist gain without BLT treble cramping. */
  void peaking(int fs,double f0,double q,double db){
   if(Math.abs(db)<0.05 || f0<=10 || f0>=fs*0.47){active=false;return;}
   boolean cut=db<0.0;
   double gDb=cut?-db:db;
   double G=Math.pow(10.0,gDb/20.0);
   double A=Math.sqrt(G);
   double w0=2.0*Math.PI*f0/fs;
   double phi0=Math.sin(0.5*w0);phi0*=phi0;
   double sinW=Math.sin(w0),phi20=sinW*sinW;
   if(phi20<1e-10){peakingRbj(fs,f0,q,db);return;}
   double zeta=1.0/(2.0*q*A);
   double expZ=Math.exp(-zeta*w0);
   double pa2=expZ*expZ;
   double pa1=(zeta<=1.0)?(-2.0*expZ*Math.cos(w0*Math.sqrt(1.0-zeta*zeta))):(-2.0*expZ*Math.cosh(w0*Math.sqrt(zeta*zeta-1.0)));
   double A0=1.0+pa1+pa2;A0*=A0;
   double A1=1.0-pa1+pa2;A1*=A1;
   double A2=-4.0*pa2;
   double r=Math.PI/w0,r2=r*r,omr2=1.0-r2;
   double hNyq2=(omr2*omr2+r2*(G/(q*q)))/Math.max(1e-18,omr2*omr2+r2/(q*q*G));
   double B0=A0,B1=A1*hNyq2;
   double D0=A0*(1.0-phi0)+A1*phi0+A2*phi20;
   double B2=(G*G*D0-B0*(1.0-phi0)-B1*phi0)/phi20;
   double sB0=Math.sqrt(Math.max(0.0,B0)),sB1=Math.sqrt(Math.max(0.0,B1));
   double W=0.5*(sB0+sB1),pb1=0.5*(sB0-sB1);
   double disc=W*W+B2;
   if(disc<=1e-16 || W<=1e-12){peakingRbj(fs,f0,q,db);return;}
   double sd=Math.sqrt(disc);
   double pb0=0.5*(W+sd),pb2=0.5*(W-sd);
   if(pb0<=1e-12){peakingRbj(fs,f0,q,db);return;}
   if(cut){
    double inv=1.0/pb0;
    b0=inv;b1=pa1*inv;b2=pa2*inv;a1=pb1*inv;a2=pb2*inv;
   }else{
    b0=pb0;b1=pb1;b2=pb2;a1=pa1;a2=pa2;
   }
   active=true;
  }

  void lowShelf(int fs,double f0,double q,double db){
   if(Math.abs(db)<0.05 || f0<=10 || f0>=fs*0.46){active=false;return;}
   double A=Math.pow(10.0,db/40.0),w0=2.0*Math.PI*f0/fs,cos=Math.cos(w0),sin=Math.sin(w0);
   double alpha=sin/(2.0*q),twoSqrtAAlpha=2.0*Math.sqrt(A)*alpha;
   double a0=(A+1.0)+(A-1.0)*cos+twoSqrtAAlpha;
   b0=A*((A+1.0)-(A-1.0)*cos+twoSqrtAAlpha)/a0;
   b1=2.0*A*((A-1.0)-(A+1.0)*cos)/a0;
   b2=A*((A+1.0)-(A-1.0)*cos-twoSqrtAAlpha)/a0;
   a1=-2.0*((A-1.0)+(A+1.0)*cos)/a0;
   a2=((A+1.0)+(A-1.0)*cos-twoSqrtAAlpha)/a0;active=true;
  }

  /** Vicanek (2016) matched high-shelf: preserves analog air skirt at 44.1/48 kHz with exact boost/cut duality. */
  void highShelf(int fs,double f0,double q,double db){
   if(Math.abs(db)<0.05 || f0<=10 || f0>=fs*0.47){active=false;return;}
   boolean cut=db<0.0;
   double gDb=cut?-db:db;
   double G=Math.pow(10.0,gDb/20.0);
   double A=Math.sqrt(G);
   double w0=2.0*Math.PI*f0/fs;
   double phi0=Math.sin(0.5*w0);phi0*=phi0;
   double sinW=Math.sin(w0),phi20=sinW*sinW;
   if(phi20<1e-10){highShelfRbj(fs,f0,q,db);return;}
   double wp=Math.min(0.96*Math.PI,w0*Math.sqrt(A));
   double zeta=1.0/(2.0*q);
   double expZ=Math.exp(-zeta*wp);
   double pa2=expZ*expZ;
   double pa1=(zeta<=1.0)?(-2.0*expZ*Math.cos(wp*Math.sqrt(1.0-zeta*zeta))):(-2.0*expZ*Math.cosh(wp*Math.sqrt(zeta*zeta-1.0)));
   double A0=1.0+pa1+pa2;A0*=A0;
   double A1=1.0-pa1+pa2;A1*=A1;
   double A2=-4.0*pa2;
   double r=Math.PI/w0,r2=r*r;
   double num=(1.0-A*r2)*(1.0-A*r2)+(A/(q*q))*r2;
   double den=(A-r2)*(A-r2)+(A/(q*q))*r2;
   double hNyq2=(G*num)/Math.max(1e-18,den);
   double B0=A0,B1=A1*hNyq2;
   double D0=A0*(1.0-phi0)+A1*phi0+A2*phi20;
   double B2=(G*D0-B0*(1.0-phi0)-B1*phi0)/phi20;
   double sB0=Math.sqrt(Math.max(0.0,B0)),sB1=Math.sqrt(Math.max(0.0,B1));
   double W=0.5*(sB0+sB1),pb1=0.5*(sB0-sB1);
   double disc=W*W+B2;
   if(disc<=1e-16 || W<=1e-12){highShelfRbj(fs,f0,q,db);return;}
   double sd=Math.sqrt(disc);
   double pb0=0.5*(W+sd),pb2=0.5*(W-sd);
   if(pb0<=1e-12){highShelfRbj(fs,f0,q,db);return;}
   if(cut){
    double inv=1.0/pb0;
    b0=inv;b1=pa1*inv;b2=pa2*inv;a1=pb1*inv;a2=pb2*inv;
   }else{
    b0=pb0;b1=pb1;b2=pb2;a1=pa1;a2=pa2;
   }
   active=true;
  }

  /** Constant-0dB-peak RBJ bandpass (exact +1.0 + 0j at f0, ideal for click-free dynamic unmasking). */
  void bandPass(int fs,double f0,double q){
   if(f0<=10 || f0>=fs*0.46){active=false;return;}
   double w0=2.0*Math.PI*f0/fs,cos=Math.cos(w0),alpha=Math.sin(w0)/(2.0*q);
   double a0=1.0+alpha;
   b0=alpha/a0;b1=0.0;b2=-alpha/a0;a1=(-2.0*cos)/a0;a2=(1.0-alpha)/a0;active=true;
  }

  /** Exact analytical magnitude response in dB at freqHz (for verification & acoustic audits). */
  double magDbAt(int fs,double freqHz){
   if(!active || fs<=0)return 0.0;
   double w=2.0*Math.PI*freqHz/fs;
   double c1=Math.cos(w),s1=Math.sin(w),c2=Math.cos(2.0*w),s2=Math.sin(2.0*w);
   double nr=b0+b1*c1+b2*c2,ni=-b1*s1-b2*s2;
   double dr=1.0+a1*c1+a2*c2,di=-a1*s1-a2*s2;
   double mag2=(nr*nr+ni*ni)/Math.max(1e-24,dr*dr+di*di);
   return 10.0*Math.log10(Math.max(1e-24,mag2));
  }

  double stepL(double x){if(!active)return x;double y=b0*x+z1L;z1L=b1*x-a1*y+z2L;z2L=b2*x-a2*y;return y;}
  double stepR(double x){if(!active)return x;double y=b0*x+z1R;z1R=b1*x-a1*y+z2R;z2R=b2*x-a2*y;return y;}
 }

 public static final class Processor {
  private final Biquad[] bands=new Biquad[12];
  private final Biquad[] peqBands=new Biquad[ParametricEq.MAX_BANDS];
  // Pillar 4: Independent L/R Ear-Canal HpTF calibration stage (non-destructive, stacked after PEQ)
  private final Biquad earCalSub55=new Biquad(),earCalPeak1L=new Biquad(),earCalPeak1R=new Biquad(),earCalPeak2=new Biquad();
  // Pillar 5: 5-Band exact ISO 226:2023 SPL+LUFS dynamic equal-loudness filters
  private final Biquad nightSub35=new Biquad(),nightBody120=new Biquad(),nightWarm420=new Biquad(),nightPres3200=new Biquad(),nightAir13k=new Biquad();
  // Pillar 6: Split-Band low-IMD Virtual Bass (28-54Hz + 54-92Hz)
  private final Biquad subBand1=new Biquad(),subBand2=new Biquad(),subTight=new Biquad(),subMudCut=new Biquad();
  private final Biquad lossyMudCut=new Biquad(),lossyClarLift=new Biquad();
  private final Biquad earFatigueCut=new Biquad(),earSibilanceCut=new Biquad(),sleepShelfCut=new Biquad();
  // v2.40 Ear-Care 2.0: <3 ms Fast Acoustic Kurtosis Impulsive Spike Guard (2-6.5 kHz) + Progressive Fatigue Relief (>=30 min)
  private final Biquad earKurtBp=new Biquad(),earTiredShelf=new Biquad();
  // Pillar 9: Psychoacoustic Dynamic Unmasking EQ (parallel unity-peak bandpass modulators)
  private final Biquad dynMudBp=new Biquad(),dynSibBp=new Biquad(),dynMidRefBp=new Biquad();
  // Pillar 10: Study Instrumental Acoustics (inner-reading band relief + 9kHz fatigue softening + warm room body)
  private final Biquad studyWarmBody=new Biquad(),studySheenCut=new Biquad();
  private final Convolver convolver=new Convolver();
  private final MasteringEngine mastering=new MasteringEngine();
  private final HallFdnEngine hallFdn=new HallFdnEngine();
  private final HrtfEngine hrtf=new HrtfEngine();
  private final DynamicRestorer dynRestorer=new DynamicRestorer();
  private final StemMixerEngine stemMixer=new StemMixerEngine();
  private final SleepAmbientEngine ambientSynth=new SleepAmbientEngine();
  private boolean fdnWasActive=false,hrtfWasActive=false,dynWasActive=false,stemWasActive=false,ambientWasActive=false;
  private boolean sleepShelfWasActive=false,earCutWasActive=false,earKurtWasActive=false,earTiredWasActive=false,nightWasActive=false,unmaskWasActive=false,studyWasActive=false;
  private double betaPhase=0.0;
  private double[] scratchL=new double[2048],scratchR=new double[2048];

  private int configuredRate,configuredEq=-1,configuredBass=999,configuredVocal=999,configuredAir=999,configuredDeess=999,configuredNightStep=-1,configuredSubBass=-1;
  private boolean configuredNightEarCare=false;
  private String configuredPeqSig="",configuredEarCalSig="";
  private double basePreampDb=0.0,totalPreamp=1.0,peqPreamp=1.0,earCalPreamp=1.0,nightPreamp=1.0;

  // Live K-weighted LUFS (fed from LoudnessEngine or estimated smoothly internally), profile sensitivity & ear-care minutes
  private volatile double externalLufs=Double.NaN;
  private volatile boolean postUpsampleHeadroom=false;
  private volatile int activeProfile=PROFILE_GENERAL,earCareContinuousMinutes=0;
  private double internalLufsPwr=-1.0;

  // Stage / Crossfeed / Warmth states
  private double[] haasBuf=new double[1];private int haasLen=1,haasIdx;
  private double sideLowState,midLpState,bassAlpha,airAlpha;
  private double[] cfBufL=new double[1],cfBufR=new double[1];private int cfLen=1,cfIdx;
  private double cfLpL,cfLpR,cfAlpha;
  private double dcL,dcR,dcAlpha,warmSilkL,warmSilkR,warmSilkAlpha;

  // Pillar 6: Split-Band Low-IMD Virtual Bass states (independent Band 1 & Band 2 envelope + shaping)
  private double subEnv1L,subEnv1R,subEnv2L,subEnv2R,subEnvAtt,subEnvRel;
  private double sub1DcL,sub1DcR,sub1HpL,sub1HpR,sub1LpL,sub1LpR;
  private double sub2DcL,sub2DcR,sub2HpL,sub2HpR,sub2LpL,sub2LpR;
  private double sub1HpAlpha,sub1LpAlpha,sub2HpAlpha,sub2LpAlpha;

  // Pillar 9: Dynamic Unmasking EQ sidechain envelopes & click-free gains
  private double dynMudEnv,dynMidEnv,dynSibEnv,dynMudGain=1.0,dynSibGain=1.0;
  private double dynMudEnvA,dynMidEnvA,dynSibAttA,dynSibRelA,dynMudAttA,dynMudRelA,dynSibGAttA,dynSibGRelA;

  // Pillar 10: Study Instrumental Changing-State damper (>1.8kHz transient softener + slow macro-leveler + 40Hz Gamma 180Hz-4.2kHz band splitter)
  private double studyMacroPwr=-1.0,studyMacroGain=1.0,studyMacroPwrA,studyMacroAttA,studyMacroRelA;
  private double studyTrLpL,studyTrLpR,studyTrSplitA,studyTrFast,studyTrSlow,studyTrFastA,studyTrSlowA,studyTrGain=1.0;
  private double gammaLp180L,gammaLp180R,gammaLp4k2L,gammaLp4k2R,gammaLp180A,gammaLp4k2A;

  // Symmetric dual-envelope multiband transient designer ("揭纱开窗") states (850Hz-3.8kHz tactile body + gentle >3.8kHz sibilance guard)
  private double trLpL,trLpR,trHiLpL,trHiLpR,trSplitAlpha,trHiAlpha;
  private double trFastEnv,trSlowEnv;
  private double trFastAlpha,trSlowAlpha;

  // RMS Loudness Norm + Ear-Care 2.0 (Downward Leveler + <3 ms Kurtosis Spike Guard + Progressive Fatigue) + Fallback Limiter + 12ms Crossfade
  private double rmsPower=-1.0,normGain=1.0,rmsAlpha=0.00002,gainAlpha=0.00006;
  private double earRmsPower=-1.0,earLevelGain=1.0,earRmsAlpha=0.00012,earAttAlpha=0.00018,earRelAlpha=0.000025;
  private double earKurtFast=0.0,earKurtSlow=0.0,earKurtGain=1.0,earKurtFastAtt=0.017,earKurtFastRel=0.0005,earKurtSlowA=0.0001;
  private double earFatigueGain=1.0,earFatigueAlpha=0.000005;
  private double limGain=1.0,limAtt=0.1,limRel=0.0005;
  private boolean hadLiveOutput=false,hadBypassOutput=false;
  private volatile boolean lastUsedLookahead=false,lastCutoffRescueActive=false;
  private int lastConfigHash=0,xfadePos=0,xfadeLen=0;
  private double prevOutL=0.0,prevOutR=0.0;

  public Processor(){
   for(int i=0;i<bands.length;i++)bands[i]=new Biquad();
   for(int i=0;i<peqBands.length;i++)peqBands[i]=new Biquad();
  }
  public void setLiveLoudnessLufs(double lufs){externalLufs=lufs;}
  public void setPostUpsampleHeadroom(boolean on){postUpsampleHeadroom=on;}
  public void setActiveProfile(int profile){activeProfile=Math.max(0,Math.min(PROFILE_NAMES.length-1,profile));}
  public void setEarCareContinuousMinutes(int minutes){earCareContinuousMinutes=Math.max(0,minutes);}

  public void reset(){
   for(Biquad b:bands)b.resetState();
   for(Biquad b:peqBands)b.resetState();
   earCalSub55.resetState();earCalPeak1L.resetState();earCalPeak1R.resetState();earCalPeak2.resetState();
   nightSub35.resetState();nightBody120.resetState();nightWarm420.resetState();nightPres3200.resetState();nightAir13k.resetState();
   subBand1.resetState();subBand2.resetState();subTight.resetState();subMudCut.resetState();
   lossyMudCut.resetState();lossyClarLift.resetState();
   earFatigueCut.resetState();earSibilanceCut.resetState();sleepShelfCut.resetState();
   earKurtBp.resetState();earTiredShelf.resetState();
   dynMudBp.resetState();dynSibBp.resetState();dynMidRefBp.resetState();
   studyWarmBody.resetState();studySheenCut.resetState();
   convolver.reset();
   mastering.reset();
   hallFdn.reset();
   hrtf.reset();
   dynRestorer.reset();
   stemMixer.reset();
   ambientSynth.reset();
   fdnWasActive=false;hrtfWasActive=false;dynWasActive=false;stemWasActive=false;ambientWasActive=false;
   sleepShelfWasActive=false;earCutWasActive=false;earKurtWasActive=false;earTiredWasActive=false;nightWasActive=false;unmaskWasActive=false;studyWasActive=false;
   betaPhase=0.0;
   externalLufs=Double.NaN;internalLufsPwr=-1.0;
   java.util.Arrays.fill(haasBuf,0.0);haasIdx=0;sideLowState=midLpState=0;
   java.util.Arrays.fill(cfBufL,0.0);java.util.Arrays.fill(cfBufR,0.0);cfIdx=0;cfLpL=cfLpR=0;
   dcL=dcR=warmSilkL=warmSilkR=0;
   subEnv1L=subEnv1R=subEnv2L=subEnv2R=0;
   sub1DcL=sub1DcR=sub1HpL=sub1HpR=sub1LpL=sub1LpR=0;
   sub2DcL=sub2DcR=sub2HpL=sub2HpR=sub2LpL=sub2LpR=0;
   dynMudEnv=dynMidEnv=dynSibEnv=0;dynMudGain=dynSibGain=1.0;
   studyMacroPwr=-1.0;studyMacroGain=1.0;studyTrLpL=studyTrLpR=studyTrFast=studyTrSlow=0;studyTrGain=1.0;
   gammaLp180L=gammaLp180R=gammaLp4k2L=gammaLp4k2R=0.0;
   trLpL=trLpR=trHiLpL=trHiLpR=trFastEnv=trSlowEnv=0;
   rmsPower=-1.0;normGain=1.0;earRmsPower=-1.0;earLevelGain=1.0;earKurtFast=0.0;earKurtSlow=0.0;earKurtGain=1.0;earFatigueGain=1.0;limGain=1.0;
   hadLiveOutput=false;hadBypassOutput=false;lastUsedLookahead=false;lastCutoffRescueActive=false;lastConfigHash=0;xfadePos=0;xfadeLen=0;prevOutL=0.0;prevOutR=0.0;
  }
  public void resetTelemetry(){mastering.resetTelemetry();dynRestorer.resetTelemetry();}
  public boolean lookaheadActive(){return lastUsedLookahead;}
  public double lossyCutoffScore(){return mastering.lossyCutoffScore();}
  public boolean cutoffRescueActive(){return lastCutoffRescueActive;}
  public double limiterMaxTruePeakDb(){return mastering.maxTruePeakDb();}
  public double limiterMaxGrDb(){return mastering.maxLimiterGrDb();}
  public double limiterCurGrDb(){return mastering.currentLimiterGrDb();}
  public long limiterEngageCount(){return mastering.limiterEngageCount();}
  public long healedClipCount(){return dynRestorer.healedClipCount();}

  private static double dbToLin(double db){return Math.pow(10.0,db/20.0);}

  private void ensureSetup(int rate,Config cfg,int nightStep,boolean nightEarCare,EarCalibration earCal,boolean phaseLinear){
   if(rate<=0)return;
   if(rate!=configuredRate){
    configuredRate=rate;configuredEq=-1;configuredBass=999;configuredVocal=999;configuredAir=999;configuredDeess=999;configuredNightStep=-1;configuredSubBass=-1;configuredPeqSig="__reset__";configuredEarCalSig="__reset__";
    haasLen=Math.max(1,(int)Math.round(rate*0.00040));
    haasBuf=new double[haasLen];haasIdx=0;sideLowState=midLpState=0;
    cfLen=Math.max(1,(int)Math.round(rate*0.00026));
    cfBufL=new double[cfLen];cfBufR=new double[cfLen];cfIdx=0;cfLpL=cfLpR=0;
    cfAlpha=1.0-Math.exp(-2.0*Math.PI*700.0/rate);
    dcL=dcR=warmSilkL=warmSilkR=0;
    dcAlpha=1.0-Math.exp(-2.0*Math.PI*15.0/rate);
    warmSilkAlpha=1.0-Math.exp(-2.0*Math.PI*Math.min(15000.0,rate*0.44)/rate);
    // Split-Band Virtual Bass (28-54Hz sub-kick & 54-92Hz bass guitar)
    subBand1.bandPass(rate,40.0,1.55);
    subBand2.bandPass(rate,71.0,1.65);
    subEnvAtt=1.0-Math.exp(-1.0/(rate*0.004));
    subEnvRel=1.0-Math.exp(-1.0/(rate*0.045));
    sub1HpAlpha=1.0-Math.exp(-2.0*Math.PI*62.0/rate);
    sub1LpAlpha=1.0-Math.exp(-2.0*Math.PI*165.0/rate);
    sub2HpAlpha=1.0-Math.exp(-2.0*Math.PI*105.0/rate);
    sub2LpAlpha=1.0-Math.exp(-2.0*Math.PI*185.0/rate);
    subEnv1L=subEnv1R=subEnv2L=subEnv2R=0;
    sub1DcL=sub1DcR=sub1HpL=sub1HpR=sub1LpL=sub1LpR=0;
    sub2DcL=sub2DcR=sub2HpL=sub2HpR=sub2LpL=sub2LpR=0;
    // Dynamic Unmasking EQ bandpass detectors (unity peak at f0)
    dynMudBp.bandPass(rate,215.0,1.15);
    dynSibBp.bandPass(rate,6800.0,2.20);
    dynMidRefBp.bandPass(rate,1800.0,1.45);
    dynMudEnvA=1.0-Math.exp(-1.0/(rate*0.028));
    dynMidEnvA=1.0-Math.exp(-1.0/(rate*0.045));
    dynSibAttA=1.0-Math.exp(-1.0/(rate*0.0035));
    dynSibRelA=1.0-Math.exp(-1.0/(rate*0.038));
    dynMudAttA=1.0-Math.exp(-1.0/(rate*0.018));
    dynMudRelA=1.0-Math.exp(-1.0/(rate*0.120));
    dynSibGAttA=1.0-Math.exp(-1.0/(rate*0.004));
    dynSibGRelA=1.0-Math.exp(-1.0/(rate*0.055));
    dynMudEnv=dynMidEnv=dynSibEnv=0;dynMudGain=dynSibGain=1.0;
    // Study Instrumental Acoustics (FUEL low listening-effort contour + Changing-State dampener)
    studyWarmBody.peaking(rate,220.0,0.95,0.8);
    studySheenCut.highShelf(rate,9000.0,0.68,-1.4);
    studyMacroPwrA=1.0-Math.exp(-1.0/(rate*0.420));
    studyMacroAttA=1.0-Math.exp(-1.0/(rate*0.090));
    studyMacroRelA=1.0-Math.exp(-1.0/(rate*1.600));
    studyTrSplitA=1.0-Math.exp(-2.0*Math.PI*1800.0/rate);
    studyTrFastA=1.0-Math.exp(-1.0/(rate*0.004));
    studyTrSlowA=1.0-Math.exp(-1.0/(rate*0.065));
    studyMacroPwr=-1.0;studyMacroGain=1.0;studyTrLpL=studyTrLpR=studyTrFast=studyTrSlow=0;studyTrGain=1.0;
    gammaLp180A=1.0-Math.exp(-2.0*Math.PI*180.0/rate);
    gammaLp4k2A=1.0-Math.exp(-2.0*Math.PI*Math.min(4200.0,rate*0.38)/rate);
    gammaLp180L=gammaLp180R=gammaLp4k2L=gammaLp4k2R=0.0;
    lossyMudCut.peaking(rate,220.0,1.15,-1.8);
    lossyClarLift.peaking(rate,3200.0,1.15,1.1);
    // Ear-Care 2.0: subtle comfort cushion (-0.6/-0.7 dB) + automatic 513-bin Soothe dynamic resonance melter
    // so non-harsh recordings stay transparent and unmuffled while harsh narrow spikes melt selectively!
    earFatigueCut.peaking(rate,3400.0,1.0,-0.6);
    earSibilanceCut.peaking(rate,7200.0,2.1,-0.7);
    // Ear-Care 2.0 <3 ms Fast Acoustic Kurtosis Impulsive Spike Guard (2-6.5 kHz, 1.2 ms attack faster than 30 ms stapedius reflex)
    earKurtBp.bandPass(rate,3500.0,0.85);
    earKurtFastAtt=1.0-Math.exp(-1.0/(rate*0.0012));
    earKurtFastRel=1.0-Math.exp(-1.0/(rate*0.042));
    earKurtSlowA=1.0-Math.exp(-1.0/(rate*0.220));
    earKurtFast=0.0;earKurtSlow=0.0;earKurtGain=1.0;
    // Ear-Care 2.0 Progressive Cochlear Fatigue Relief (>=30 min: gentle -0.5..-2.0 dB slow ramp + soft 5.5 kHz glare cushion)
    earTiredShelf.highShelf(rate,5500.0,0.70,-1.5);
    earFatigueAlpha=1.0-Math.exp(-1.0/(rate*4.0));
    earFatigueGain=1.0;
    // Sleep Mode sedative high-shelf: gently rolls off bright >4.5kHz energy (-4.5 dB + -0.7 dB Ear-Care cushion = -5.2 dB) so bedtime listening feels warm and non-arousing without needing STFT Soothe
    sleepShelfCut.highShelf(rate,4500.0,0.65,-4.5);
    trSplitAlpha=1.0-Math.exp(-2.0*Math.PI*850.0/rate);
    trHiAlpha=1.0-Math.exp(-2.0*Math.PI*Math.min(3800.0,rate*0.36)/rate);
    trFastAlpha=1.0-Math.exp(-1.0/(rate*0.004));
    trSlowAlpha=1.0-Math.exp(-1.0/(rate*0.055));
    trLpL=trLpR=trHiLpL=trHiLpR=trFastEnv=trSlowEnv=0;
    bassAlpha=1.0-Math.exp(-2.0*Math.PI*135.0/rate);
    airAlpha=1.0-Math.exp(-2.0*Math.PI*1400.0/rate);
    rmsAlpha=1.0-Math.exp(-1.0/(rate*1.1));
    gainAlpha=1.0-Math.exp(-1.0/(rate*0.35));
    earRmsAlpha=1.0-Math.exp(-1.0/(rate*0.18));
    earAttAlpha=1.0-Math.exp(-1.0/(rate*0.12));
    earRelAlpha=1.0-Math.exp(-1.0/(rate*0.85));
    earRmsPower=-1.0;earLevelGain=1.0;
    limAtt=1.0-Math.exp(-1.0/(rate*0.0003));
    limRel=1.0-Math.exp(-1.0/(rate*0.048));
    limGain=1.0;
    mastering.ensureRate(rate);
   }
   boolean changed=false;
   if(cfg.eqPreset!=configuredEq){
    configuredEq=cfg.eqPreset;changed=true;
    for(int i=0;i<8;i++){bands[i].active=false;bands[i].resetState();}
    basePreampDb=0.0;
    switch(cfg.eqPreset){
     case 1: // 森海 IE 200 — 2025 B&K 5128 扩散场 +1dB/oct 靶曲线（Sean Olive JAES 盲听偏好模型 · 8段 Vicanek 精准校正）
      bands[0].lowShelf(rate,48,0.707,2.6);
      bands[1].peaking(rate,165,1.10,-1.1);
      bands[2].peaking(rate,1350,1.35,1.0);
      bands[3].peaking(rate,2850,1.90,-1.2);
      bands[4].peaking(rate,4850,2.20,2.8);
      bands[5].peaking(rate,7650,4.40,-3.6);
      bands[6].peaking(rate,10800,2.60,1.6);
      bands[7].highShelf(rate,14200,0.707,2.2);
      basePreampDb=-2.8;break;
     case 2: // TRN 美人鱼 圈铁 — 2025 B&K 5128 扩散场 +1dB/oct 靶曲线（Sean Olive JAES 盲听偏好模型 · 7段 Vicanek 精准校正）
      bands[0].lowShelf(rate,45,0.707,1.4);
      bands[1].peaking(rate,175,1.55,-1.4);
      bands[2].peaking(rate,1280,1.15,1.3);
      bands[3].peaking(rate,3150,1.85,-1.1);
      bands[4].peaking(rate,5650,3.80,-2.0);
      bands[5].peaking(rate,8250,3.90,-2.1);
      bands[6].highShelf(rate,13200,0.707,2.2);
      basePreampDb=-2.2;break;
     case 3: // 摇滚 / 器乐通透
      bands[0].lowShelf(rate,65,0.707,1.8);
      bands[1].peaking(rate,240,1.3,-2.0);
      bands[2].peaking(rate,3000,1.2,2.4);
      bands[3].peaking(rate,5200,1.5,2.2);
      bands[4].highShelf(rate,8500,0.707,3.2);
      basePreampDb=-2.6;break;
     case 4: // 温润流行人声
      bands[0].lowShelf(rate,85,0.707,1.4);
      bands[1].peaking(rate,280,1.3,-0.9);
      bands[2].peaking(rate,1400,1.0,1.6);
      bands[3].peaking(rate,6500,2.4,-1.5);
      bands[4].highShelf(rate,10500,0.707,1.0);
      basePreampDb=-1.9;break;
     case 5: // 森海 IE 200 人声特调
      bands[0].lowShelf(rate,60,0.707,2.2);
      bands[1].peaking(rate,230,1.35,-1.3);
      bands[2].peaking(rate,1550,0.95,2.1);
      bands[3].peaking(rate,7600,3.4,-3.5);
      bands[4].highShelf(rate,12500,0.707,1.8);
      basePreampDb=-2.4;break;
     case 6: // 蓝牙耳机甜美特调（克制编解码去闷与空气补偿，与 16 种模式叠加不炸刺不空心）
      bands[0].lowShelf(rate,58,0.707,0.9);
      bands[1].peaking(rate,195,1.45,-0.8);
      bands[2].peaking(rate,3150,1.35,0.6);
      bands[3].peaking(rate,6800,2.6,-0.9);
      bands[4].highShelf(rate,11200,0.707,1.4);
      basePreampDb=-1.4;break;
     case 7: // 森海 IE 200 封孔/换套发烧参考
      bands[0].peaking(rate,190,1.3,-1.2);
      bands[1].peaking(rate,1800,1.4,1.3);
      bands[2].peaking(rate,4500,2.0,1.6);
      bands[3].peaking(rate,7650,3.8,-3.8);
      bands[4].highShelf(rate,13000,0.707,1.1);
      basePreampDb=-1.8;break;
     case 8: // TRN 美人鱼 高解析通透
      bands[0].peaking(rate,155,1.1,-2.2);
      bands[1].peaking(rate,1350,1.05,1.4);
      bands[2].peaking(rate,5600,3.0,-2.6);
      bands[3].peaking(rate,8200,3.4,-2.4);
      bands[4].highShelf(rate,12800,0.707,1.9);
      basePreampDb=-2.1;break;
     default:break;
    }
   }
   if(cfg.bassDb!=configuredBass){configuredBass=cfg.bassDb;changed=true;bands[8].lowShelf(rate,62,0.707,cfg.bassDb);}
   if(cfg.vocalDb!=configuredVocal){configuredVocal=cfg.vocalDb;changed=true;bands[9].peaking(rate,2250,1.15,cfg.vocalDb);}
   if(cfg.airDb!=configuredAir){configuredAir=cfg.airDb;changed=true;bands[10].highShelf(rate,11500,0.707,cfg.airDb);}
   if(cfg.deessDb!=configuredDeess){configuredDeess=cfg.deessDb;changed=true;bands[11].peaking(rate,6800,2.6,cfg.deessDb);}
   if(changed){
    double extraHeadroom=Math.max(0,cfg.bassDb)*0.72+Math.max(0,cfg.vocalDb)*0.72+Math.max(0,cfg.airDb)*0.65+Math.max(0,cfg.deessDb)*0.55;
    totalPreamp=dbToLin(basePreampDb-extraHeadroom);
   }
   String sig=cfg.peq==null?"":cfg.peq.signature;
   if(!sig.equals(configuredPeqSig)){
    configuredPeqSig=sig;
    for(Biquad b:peqBands){b.active=false;b.resetState();}
    peqPreamp=1.0;
    if(cfg.peq!=null && !cfg.peq.isEmpty()){
     peqPreamp=dbToLin(cfg.peq.preampDb);
     for(int i=0;i<cfg.peq.bands.size() && i<peqBands.length;i++){
      ParametricEq.Band pb=cfg.peq.bands.get(i);
      if(pb.type==ParametricEq.TYPE_LS)peqBands[i].lowShelf(rate,pb.freqHz,pb.q,pb.gainDb);
      else if(pb.type==ParametricEq.TYPE_HS)peqBands[i].highShelf(rate,pb.freqHz,pb.q,pb.gainDb);
      else peqBands[i].peaking(rate,pb.freqHz,pb.q,pb.gainDb);
     }
    }
   }
   String ecSig=(earCal==null || !earCal.isActive())?"":earCal.signature;
   if(!ecSig.equals(configuredEarCalSig)){
    configuredEarCalSig=ecSig;
    earCalSub55.active=false;earCalSub55.resetState();
    earCalPeak1L.active=false;earCalPeak1L.resetState();
    earCalPeak1R.active=false;earCalPeak1R.resetState();
    earCalPeak2.active=false;earCalPeak2.resetState();
    earCalPreamp=1.0;
    if(earCal!=null && earCal.isActive()){
     earCalPreamp=dbToLin(earCal.preampDb);
     if(earCal.hasSub55())earCalSub55.lowShelf(rate,58.0,0.71,earCal.sub55GainDb);
     if(earCal.hasLeftPeak1())earCalPeak1L.peaking(rate,earCal.leftPeak1Hz,3.8,earCal.leftPeak1CutDb);
     if(earCal.hasRightPeak1())earCalPeak1R.peaking(rate,earCal.rightPeak1Hz,3.8,earCal.rightPeak1CutDb);
     if(earCal.hasPeak2())earCalPeak2.peaking(rate,earCal.peak2Hz,3.6,earCal.peak2CutDb);
    }
   }
   if(nightStep!=configuredNightStep || nightEarCare!=configuredNightEarCare){
    configuredNightStep=nightStep;configuredNightEarCare=nightEarCare;
    if(nightStep<=0){
     nightSub35.active=false;nightBody120.active=false;nightWarm420.active=false;nightPres3200.active=false;nightAir13k.active=false;
     nightPreamp=1.0;
    }else{
     double t=nightStep/40.0;
     // 5-Band exact ISO 226:2023 delta contour relative to 80 phon reference (Suzuki et al., Acoust. Sci. Tech. 2024)
     double subBoost=5.4*t;
     nightSub35.lowShelf(rate,68.0,0.68,subBoost);
     nightBody120.peaking(rate,120.0,0.90,2.0*t);
     nightWarm420.peaking(rate,420.0,0.85,0.65*t);
     if(nightEarCare)nightPres3200.active=false;
     else nightPres3200.peaking(rate,3200.0,1.30,0.75*t);
     nightAir13k.highShelf(rate,13200.0,0.68,2.5*t);
     nightPreamp=dbToLin(-0.42*subBoost);
    }
   }
   if(cfg.subBass!=configuredSubBass){
    configuredSubBass=cfg.subBass;
    if(cfg.subBass<=0){subTight.active=false;subTight.resetState();subMudCut.active=false;subMudCut.resetState();}
    else{
     subTight.lowShelf(rate,42.0,0.72,cfg.subBass==2?2.0:1.1);
     subMudCut.peaking(rate,210.0,1.25,cfg.subBass==2?-0.9:-0.6);
    }
   }
   convolver.ensurePreset(cfg.convolver,rate,phaseLinear);
  }

  public void process(float[] buf,int offset,int sampleCount,int channels,int sampleRate,Config cfg){
   process(buf,offset,sampleCount,channels,sampleRate,cfg,false,false,1.0f);
  }
  public void process(float[] buf,int offset,int sampleCount,int channels,int sampleRate,Config cfg,boolean btAuto){
   process(buf,offset,sampleCount,channels,sampleRate,cfg,btAuto,false,1.0f);
  }
  public void process(float[] buf,int offset,int sampleCount,int channels,int sampleRate,Config cfg,boolean btAuto,boolean sourceLossless){
   process(buf,offset,sampleCount,channels,sampleRate,cfg,btAuto,sourceLossless,1.0f);
  }
  static int configHash(Config c,boolean btAuto){
   if(c==null)return btAuto?1:0;
   int h=c.eqPreset*31+c.convolver*131+c.multiband*17+c.holographic*19+c.clarity*23+c.subBass*29+c.dseeMode*37+c.warmth*41+c.stage3d*43+c.crossfeed*47+c.convMix*53;
   h=h*31+(c.bassDb+7)+(c.vocalDb+7)*13+(c.airDb+7)*17+(c.deessDb+7)*19+(c.balanceSteps+12)*23+(c.loudnessMakeup?101:0)+(c.nightLoudness?137:0)+(c.loudnessNorm?173:0)+(btAuto?211:0);
   return h^(c.peq==null?0:c.peq.signature.hashCode());
  }
  private void applyZeroClickFade(float[] buf,int offset,int frames,int channels){
   if(xfadePos>=xfadeLen || xfadeLen<=0)return;
   int todo=Math.min(frames,xfadeLen-xfadePos);
   for(int f=0;f<todo;f++){
    double t=0.5*(1.0-Math.cos(Math.PI*(xfadePos+f+1)/(double)xfadeLen));
    double o=1.0-t;
    int idx=offset+f*channels;
    buf[idx]=(float)(prevOutL*o+buf[idx]*t);
    if(channels>=2)buf[idx+1]=(float)(prevOutR*o+buf[idx+1]*t);
   }
   xfadePos+=todo;
  }

  /** Exact active pipeline latency in frames (convolver block + lookahead limiter ring + HPSS STFT). */
  public int latencyFrames(){
   return (convolver.isReady()?convolver.latencyFrames():0)
    +(lastUsedLookahead?mastering.lookaheadFrames():0)
    +(stemWasActive?StemMixerEngine.LATENCY_FRAMES:0);
  }

  /** True while transitioning into pure bypass (so real playback completes 12ms cosine zero-click ramp, then returns to 0-op passthrough). */
  public boolean needsBypassProcess(){return hadLiveOutput || xfadePos<xfadeLen;}

  /** Read-only 2-op tracker during steady-state bypass so re-enabling DSP after any duration crossfades seamlessly from the exact latest passthrough sample. */
  public void trackBypassEdge(float[] buf,int offset,int sampleCount,int channels){
   if(sampleCount<=0 || channels<=0)return;
   int frames=sampleCount/channels;
   if(frames<=0)return;
   int last=offset+(frames-1)*channels;
   prevOutL=buf[last];prevOutR=channels>=2?buf[last+1]:prevOutL;
   hadBypassOutput=true;
  }

   private void finishBypassFade(float[] buf,int offset,int frames,int channels,int sampleRate){
    boolean started=false;
    if(hadLiveOutput){
     xfadeLen=Math.max(64,Math.min(1024,sampleRate*12/1000));xfadePos=0;
     hadLiveOutput=false;lastUsedLookahead=false;lastCutoffRescueActive=false;lastConfigHash=0;started=true;
    }
    if(xfadePos<xfadeLen){
     applyZeroClickFade(buf,offset,frames,channels);
     if(xfadePos>=xfadeLen){
      xfadeLen=0;xfadePos=0;
      clearDynamicStates();
     }
    }else if(started){
     clearDynamicStates();
    }
    int last=offset+(frames-1)*channels;
    prevOutL=buf[last];prevOutR=channels>=2?buf[last+1]:prevOutL;
    hadBypassOutput=true;
   }

   private void clearDynamicStates(){
    // Clear stale convolver/limiter/FDN/HRTF/Stem/Ambient/Dynamic rings once settled into bypass so re-enabling DSP has zero ghost echo
    convolver.reset();mastering.reset();hallFdn.reset();hrtf.reset();dynRestorer.reset();stemMixer.reset();ambientSynth.reset();
    nightSub35.resetState();nightBody120.resetState();nightWarm420.resetState();nightPres3200.resetState();nightAir13k.resetState();
    earCalSub55.resetState();earCalPeak1L.resetState();earCalPeak1R.resetState();earCalPeak2.resetState();
    earFatigueCut.resetState();earSibilanceCut.resetState();sleepShelfCut.resetState();
    earKurtBp.resetState();earTiredShelf.resetState();
    dynMudBp.resetState();dynSibBp.resetState();dynMidRefBp.resetState();
    studyWarmBody.resetState();studySheenCut.resetState();
    dynMudEnv=dynMidEnv=dynSibEnv=0;dynMudGain=dynSibGain=1.0;
    earKurtFast=earKurtSlow=0.0;earKurtGain=1.0;earFatigueGain=1.0;
    studyMacroPwr=-1.0;studyMacroGain=1.0;studyTrLpL=studyTrLpR=studyTrFast=studyTrSlow=0;studyTrGain=1.0;
    gammaLp180L=gammaLp180R=gammaLp4k2L=gammaLp4k2R=0.0;
    internalLufsPwr=-1.0;
    fdnWasActive=false;hrtfWasActive=false;dynWasActive=false;stemWasActive=false;ambientWasActive=false;
    sleepShelfWasActive=false;earCutWasActive=false;earKurtWasActive=false;earTiredWasActive=false;nightWasActive=false;unmaskWasActive=false;studyWasActive=false;betaPhase=0.0;
   }

   public void process(float[] buf,int offset,int sampleCount,int channels,int sampleRate,Config cfg,boolean btAuto,boolean sourceLossless,float volumeLevel){
    process(buf,offset,sampleCount,channels,sampleRate,cfg,btAuto,sourceLossless,volumeLevel,false,false,false,AdvParams.DEFAULT,false);
   }
   public void process(float[] buf,int offset,int sampleCount,int channels,int sampleRate,Config cfg,boolean btAuto,boolean sourceLossless,float volumeLevel,boolean forceBypass){
    process(buf,offset,sampleCount,channels,sampleRate,cfg,btAuto,sourceLossless,volumeLevel,forceBypass,false,false,AdvParams.DEFAULT,false);
   }
   public void process(float[] buf,int offset,int sampleCount,int channels,int sampleRate,Config cfg,boolean btAuto,boolean sourceLossless,float volumeLevel,boolean forceBypass,boolean lowBitrateRescue){
    process(buf,offset,sampleCount,channels,sampleRate,cfg,btAuto,sourceLossless,volumeLevel,forceBypass,lowBitrateRescue,false,AdvParams.DEFAULT,false);
   }
   public void process(float[] buf,int offset,int sampleCount,int channels,int sampleRate,Config cfg,boolean btAuto,boolean sourceLossless,float volumeLevel,boolean forceBypass,boolean lowBitrateRescue,boolean earCare){
    process(buf,offset,sampleCount,channels,sampleRate,cfg,btAuto,sourceLossless,volumeLevel,forceBypass,lowBitrateRescue,earCare,AdvParams.DEFAULT,false);
   }
   public void process(float[] buf,int offset,int sampleCount,int channels,int sampleRate,Config cfg,boolean btAuto,boolean sourceLossless,float volumeLevel,boolean forceBypass,boolean lowBitrateRescue,boolean earCare,AdvParams adv){
    process(buf,offset,sampleCount,channels,sampleRate,cfg,btAuto,sourceLossless,volumeLevel,forceBypass,lowBitrateRescue,earCare,adv,false);
   }
   public void process(float[] buf,int offset,int sampleCount,int channels,int sampleRate,Config cfg,boolean btAuto,boolean sourceLossless,float volumeLevel,boolean forceBypass,boolean lowBitrateRescue,boolean earCare,AdvParams adv,boolean speakerSafe){
    if(sampleCount<=0 || channels<=0)return;
    final int frames=sampleCount/channels;
    if(frames<=0)return;
    if(abBypass || forceBypass){
     finishBypassFade(buf,offset,frames,channels,sampleRate);
     return;
    }
    final boolean effBtAuto=btAuto && !speakerSafe;
    Config eff=(effBtAuto && (cfg==null || (cfg.eqPreset==0 && cfg.peq.isEmpty() && cfg.convolver==0)))
     ?new Config(6,cfg==null?0:cfg.stage3d,cfg==null?0:cfg.bassDb,cfg==null?0:cfg.vocalDb,cfg==null?0:cfg.airDb,cfg!=null && cfg.loudnessNorm,cfg==null?0:cfg.crossfeed,cfg==null?0:cfg.warmth,cfg==null?0:cfg.balanceSteps,cfg==null?0:cfg.deessDb,cfg!=null && cfg.ispProtect,cfg!=null && cfg.lossyAir,cfg!=null && cfg.nightLoudness,cfg==null?ParametricEq.EMPTY:cfg.peq,cfg==null?0:cfg.convolver,cfg==null?0:cfg.clarity,cfg==null?0:cfg.subBass,cfg!=null && cfg.loudnessMakeup,cfg==null?0:cfg.multiband,cfg==null?0:cfg.holographic,cfg==null?0:cfg.dseeMode,cfg==null?100:cfg.convMix)
     :cfg;
    final AdvParams ap=(adv==null?AdvParams.DEFAULT:adv);
    if(eff==null){
     if(!ap.hasOverlayActive())return;
     eff=new Config(0,0);
    }
    final boolean doSleepSoft=ap.sleepSoft;
    final boolean doStudySteady=ap.studySteady;
    final boolean doEarCare=(!speakerSafe && earCare) || doSleepSoft || doStudySteady;
    final boolean doBetaMod=ap.studyBetaMode>StudyMode.BETA_OFF;
    final boolean doAmbientMix=ap.ambientType>SleepAmbientEngine.OFF && ap.ambientMixPct>0 && channels>=1;
    // Pillar 5 + Ear-Care 2.0: Profile-sensitivity-calibrated SPL+LUFS ISO 226:2023 intensity
    int nightStep=0;
    if(!speakerSafe && !doSleepSoft && (eff.nightLoudness || earCare)){
     double effLufs=externalLufs;
     if(Double.isNaN(effLufs) || Double.isInfinite(effLufs)){
      double pSum=0.0;
      for(int f=0;f<frames;f++){
       int idx=offset+f*channels;
       double sl=buf[idx],sr=channels>=2?buf[idx+1]:sl;
       pSum+=sl*sl+sr*sr;
      }
      double blkPwr=pSum/frames;
      if(blkPwr>1e-7){
       if(internalLufsPwr<0.0)internalLufsPwr=blkPwr;
       else internalLufsPwr+=0.35*(blkPwr-internalLufsPwr);
       effLufs=-0.691+10.0*Math.log10(internalLufsPwr);
      }else{
       effLufs=-14.0;
      }
     }
     nightStep=(int)Math.round(iso226Intensity(volumeLevel,effLufs,activeProfile)*40.0);
    }
    final double v240Str=UsbExclusive.v240StrengthScale(ap.v240Strength);
    boolean btStarved=effBtAuto && BluetoothInspector.isBandwidthStarved();
    boolean doLossyRescue=!speakerSafe && (lowBitrateRescue || btStarved) && (!sourceLossless || btStarved) && !eff.isBitPerfectBypass();
    int effDseeMode=speakerSafe?0:(doLossyRescue?Math.max(1,eff.dseeMode):eff.dseeMode);
    boolean doDsee=!speakerSafe && effDseeMode>0 && (effDseeMode==2 || !sourceLossless || btStarved) && sampleRate>=40000;
    boolean doPeq=!speakerSafe && eff.peq!=null && !eff.peq.isEmpty();
    boolean doEarCal=!speakerSafe && ap.hasEarCal();
    boolean doEq=!speakerSafe && (eff.eqPreset>0 || eff.bassDb!=0 || eff.vocalDb!=0 || eff.airDb!=0 || eff.deessDb!=0);
    boolean doConv=!speakerSafe && eff.convolver>0;
    boolean doClarity=!speakerSafe && eff.clarity>0;
    boolean doSub=!speakerSafe && eff.subBass>0;
    boolean doMultiband=!speakerSafe && eff.multiband>0;
    boolean doHolo=!speakerSafe && eff.holographic>0 && channels>=2;
    int effFdn=speakerSafe?HallFdnEngine.MODE_OFF:HallFdnEngine.resolveEffectiveMode(ap.hallFdnMode,eff.convolver);
    boolean doFdn=effFdn>HallFdnEngine.MODE_OFF && channels>=2;
    boolean doVeil=!speakerSafe && !doSleepSoft && ap.veilMode && channels>=2;
    boolean doSoothe=!speakerSafe && !doSleepSoft && (ap.sootheMode || earCare) && channels>=2;
    boolean doDirac3d=!speakerSafe && !doSleepSoft && ap.stage3dPro && channels>=2;
    boolean doBwe=!speakerSafe && !doSleepSoft && ap.bweMode && channels>=2 && sampleRate>=40000;
    boolean doDerev=!speakerSafe && !doSleepSoft && ap.dereverbMode && channels>=2;
    boolean doSubOct=!speakerSafe && !doSleepSoft && ap.subOctaveMode;
    boolean doSubAlign=doSubOct && channels>=2;
    boolean doTape=!speakerSafe && !doSleepSoft && ap.tapeMode;
    int effHrtfMode=(!speakerSafe && channels>=2)?(ap.hrtfMode>HrtfEngine.MODE_OFF?ap.hrtfMode:(doDirac3d?HrtfEngine.MODE_FRONTAL_3D:HrtfEngine.MODE_OFF)):HrtfEngine.MODE_OFF;
    boolean doHrtf=effHrtfMode>HrtfEngine.MODE_OFF;
    boolean doDyn=!speakerSafe && ap.dynRestoreMode>DynamicRestorer.MODE_OFF;
    int effDynMode=(doDyn && ap.v240Strength>=UsbExclusive.STRENGTH_EXTREME && ap.dynRestoreMode==DynamicRestorer.MODE_SMART)?DynamicRestorer.MODE_STRONG:ap.dynRestoreMode;
    boolean doStem=ap.hasStemMix() && channels>=2 && (!speakerSafe || doSleepSoft || doStudySteady || ap.stemVocalDbX10<0);
    boolean doPae=!speakerSafe && ap.paeMode>0 && channels>=2;
    boolean doStft=doStem || doPae || doVeil || doDirac3d || doBwe || doSoothe || doDerev || doSubAlign;
    boolean doDynUnmask=!speakerSafe && !doSleepSoft && !doVeil && !doSoothe && ap.dynamicUnmask && !eff.isBitPerfectBypass();
    boolean runDsee=doDsee && !doBwe;
    boolean anyWork=doEarCare || doBetaMod || doAmbientMix || effBtAuto || doEq || doPeq || doEarCal || nightStep>0 || doConv || doClarity || doSub || doSubOct || doMultiband || doHolo || doFdn || doHrtf || doDyn || doStft || doTape || (!speakerSafe && (eff.crossfeed>0 || eff.stage3d>0 || eff.warmth>0 || eff.balanceSteps!=0 || eff.loudnessNorm || eff.ispProtect)) || runDsee || doLossyRescue;
    if(!anyWork){
     finishBypassFade(buf,offset,frames,channels,sampleRate);
     return;
    }
    int cfgHash=configHash(eff,effBtAuto)^(doLossyRescue?0x5a5a5a:0)^(doEarCare?0x2d2d2d:0)^(speakerSafe?0x1b1b1b:0)^(ap.hash()*17)^(effFdn*997);
    if((hadLiveOutput && cfgHash!=lastConfigHash) || hadBypassOutput){
     xfadeLen=Math.max(64,Math.min(1024,sampleRate*12/1000));xfadePos=0;
    }
    hadBypassOutput=false;
    lastConfigHash=cfgHash;
    ensureSetup(sampleRate,eff,nightStep,doEarCare,ap.earCal,ap.phaseLinearMode);
    if(!doEarCare){
     earRmsPower=-1.0;earLevelGain=1.0;
     if(earCutWasActive){earFatigueCut.resetState();earSibilanceCut.resetState();earCutWasActive=false;}
    }
    final boolean doEarKurt=!speakerSafe && doEarCare && !doSleepSoft;
    if(!doEarKurt && earKurtWasActive){
     earKurtBp.resetState();earKurtFast=0.0;earKurtSlow=0.0;earKurtGain=1.0;earKurtWasActive=false;
    }
    final int contMins=earCareContinuousMinutes;
    final double fatigueTargetDb=(!speakerSafe && earCare && !doSleepSoft)?EarDoseMeter.progressiveFatigueAttenDb(contMins):0.0;
    final double fatigueTargetLin=dbToLin(fatigueTargetDb);
    final double tiredShelfWet=(!speakerSafe && earCare && !doSleepSoft && contMins>=30)?Math.min(1.0,(contMins-30.0)/45.0):0.0;
    final boolean doEarTired=tiredShelfWet>1e-4;
    if(!doEarTired && earTiredWasActive){earTiredShelf.resetState();earTiredWasActive=false;}
    if(!doSleepSoft && sleepShelfWasActive){sleepShelfCut.resetState();sleepShelfWasActive=false;}
    if(!doStudySteady && studyWasActive){
     studyWarmBody.resetState();studySheenCut.resetState();
     studyMacroPwr=-1.0;studyMacroGain=1.0;studyTrLpL=studyTrLpR=studyTrFast=studyTrSlow=0;studyTrGain=1.0;
     studyWasActive=false;
    }
    if(!doDynUnmask && unmaskWasActive){
     dynMudBp.resetState();dynSibBp.resetState();dynMidRefBp.resetState();
     dynMudEnv=dynMidEnv=dynSibEnv=0;dynMudGain=dynSibGain=1.0;unmaskWasActive=false;
    }
    if(nightStep<=0 && nightWasActive){
     nightSub35.resetState();nightBody120.resetState();nightWarm420.resetState();nightPres3200.resetState();nightAir13k.resetState();
     nightWasActive=false;
    }
    if(!doFdn && fdnWasActive){hallFdn.reset();fdnWasActive=false;}
    if(!doHrtf && hrtfWasActive){hrtf.reset();hrtfWasActive=false;}
    if(!doDyn && dynWasActive){dynRestorer.reset();dynWasActive=false;}
    if(!doStft && stemWasActive){stemMixer.reset();stemWasActive=false;}
    if(!doAmbientMix && ambientWasActive){ambientSynth.reset();ambientWasActive=false;}
    if(!doBetaMod){betaPhase=0.0;gammaLp180L=gammaLp180R=gammaLp4k2L=gammaLp4k2R=0.0;}
    else if(ap.studyBetaMode!=StudyMode.GAMMA_40HZ){gammaLp180L=gammaLp180R=gammaLp4k2L=gammaLp4k2R=0.0;}

    final boolean runConv=doConv && convolver.isReady();
    final boolean earAutoCf=!speakerSafe && doEarCare && channels>=2 && !doHrtf && eff.crossfeed<=0 && !(runConv && convolver.isTrueStereo());
    final boolean doCf=!speakerSafe && !doHrtf && (eff.crossfeed>0 || earAutoCf) && channels>=2;
    final boolean do3d=!speakerSafe && eff.stage3d>0 && channels>=2;
    final boolean doWarmth=!speakerSafe && eff.warmth>0;
    final boolean doBal=!speakerSafe && eff.balanceSteps!=0 && channels>=2;
    final boolean doNorm=!speakerSafe && eff.loudnessNorm && !doSleepSoft && !doStudySteady;
    final boolean doStudyMacro=doStudySteady && !doSleepSoft && !doNorm;
    final boolean doEarLevel=doEarCare && !doNorm && !doStudyMacro;
    final boolean doIsp=(!speakerSafe && eff.ispProtect) || doEarCare;
    final boolean doNight=nightStep>0;
    final boolean doMakeup=!speakerSafe && eff.loudnessMakeup;
    final boolean useLookahead=doMakeup || doMultiband || doHolo || runConv || doEarCare || doFdn || doHrtf || doDyn || doStft || doSubOct || doTape || doBetaMod || doAmbientMix;
    final boolean useFastLimiter=!useLookahead && (doClarity || doSub || runDsee || effBtAuto);
    final boolean useScratch=runConv || doMultiband || doHolo || runDsee || doWarmth || doTape || doClarity || doSubOct || doFdn || doHrtf || doStft || doBetaMod || doAmbientMix || useLookahead;
    lastUsedLookahead=useLookahead;
    final boolean allowCutoffRescue=!speakerSafe && !doLossyRescue && runDsee && !sourceLossless;
    final double cutoffBlend;
    if(allowCutoffRescue){
     double cut=mastering.lossyCutoffScore();
     cutoffBlend=cut>0.45?Math.min(0.65,(cut-0.45)/0.55*0.65):0.0;
     lastCutoffRescueActive=cutoffBlend>=0.15;
    }else{
     cutoffBlend=0.0;
     lastCutoffRescueActive=false;
    }

    // Stage 0: Level-Invariant Janssen (1986) Covariance-AR De-Clipper + 3-Band Crest-Factor-Aware Dynamic Liberation (BEFORE EQ!)
    if(doDyn){
     dynRestorer.processInterleaved(buf,offset,frames,channels,sampleRate,effDynMode);
     dynWasActive=true;
    }

    // Pillar 8: True -3.0 dB DAC ISP headroom (Nielsen & Lund AES 2003) when no lookahead limiter is active
    final boolean applyPreIsp=doIsp && !useLookahead;
    final double ispHeadroom=0.707946; // -3.0 dB full inter-sample peak guard for non-lookahead path
    final double effEqPreamp=useLookahead?Math.pow(totalPreamp,0.76):totalPreamp;
    final double effPeqPreamp=useLookahead?Math.pow(peqPreamp,0.76):peqPreamp;
    final double effEarCalPreamp=useLookahead?Math.pow(earCalPreamp,0.76):earCalPreamp;
    final double effNightPreamp=useLookahead?Math.pow(nightPreamp,0.72):nightPreamp;
    final double cfFeed=eff.crossfeed==2?0.38:(eff.crossfeed==1?0.25:0.18);
    final double cfNorm=1.0/(1.0+cfFeed);
    final double cfHfComp=eff.crossfeed==2?0.14:(eff.crossfeed==1?0.09:0.0);
    final double width=eff.stage3d==2?1.58:(eff.stage3d==1?1.30:1.15);
    final double haasMix=eff.stage3d==2?0.18:(eff.stage3d==1?0.10:0.05);
    final double trim=eff.stage3d==2?0.90:(eff.stage3d==1?0.95:0.97);
    final double subMix=eff.subBass==2?0.44:0.26;
    final double clarityStr=eff.clarity==2?0.82:0.48;
    final double balAtt=doBal?Math.pow(10.0,-Math.abs(eff.balanceSteps)*0.2/20.0):1.0;
    final boolean balRightAtt=eff.balanceSteps<0;
    final double targetRms=0.178;
    final double studyTargetRms=0.141; // -17.0 dBFS steady study cocoon (bidirectional: lifts quiet pianissimo, tames fortissimo!)
    final double earSafeRms=doSleepSoft?0.125:0.145; // -18.0 dBFS calm sleep / -16.8 dBFS ear-care ceiling (downward-only)

    // Compute gentle loudness-matched makeup gain without slamming hot pop masters or jumping +6dB on SubBass/Cinema modes
    double makeupGain=1.0;
    if(doMakeup){
     double combinedCut=1.0;
     if(applyPreIsp)combinedCut*=ispHeadroom;
     if(doEq)combinedCut*=effEqPreamp;
     if(doPeq)combinedCut*=effPeqPreamp;
     if(doEarCal)combinedCut*=effEarCalPreamp;
     if(doNight)combinedCut*=effNightPreamp;
     if(doHolo)combinedCut*=(eff.holographic==2?0.94:0.97);
     if(doCf)combinedCut*=cfNorm;
     if(combinedCut<0.999)makeupGain=Math.min(1.34,Math.pow(1.0/Math.max(0.45,combinedCut),0.72));
     if(doSub)makeupGain*=(eff.subBass==2?0.88:0.94);
     if(eff.holographic==2)makeupGain*=0.95;
    }

    if(useScratch && scratchL.length<frames){scratchL=new double[frames];scratchR=new double[frames];}
    if(doNight)nightWasActive=true;
    if(doEarCare)earCutWasActive=true;
    if(doEarKurt)earKurtWasActive=true;
    if(doEarTired)earTiredWasActive=true;
    if(doSleepSoft)sleepShelfWasActive=true;
    if(doDynUnmask)unmaskWasActive=true;
    if(doStudySteady)studyWasActive=true;

    final boolean runFatigueRamp=doEarTired || Math.abs(earFatigueGain-fatigueTargetLin)>1e-4 || fatigueTargetLin<0.999;

    // Stage 1: ISP / Norm / Study-Macro / EQ / PEQ / Independent EarCal / 5-Band ISO226 / Ear-Care 2.0 / Study Contour / Dynamic Unmasking / Split-Band Virtual Bass
    for(int f=0;f<frames;f++){
     int idx=offset+f*channels;
     double l=buf[idx],r=channels>=2?buf[idx+1]:l;
     if(doNorm){
      double instPower=0.5*(l*l+r*r);
      if(instPower>0.00015){
       if(rmsPower<0.0)rmsPower=instPower;
       else rmsPower+=rmsAlpha*(instPower-rmsPower);
       double curRms=Math.sqrt(Math.max(1e-6,rmsPower));
       double desired=Math.max(0.45,Math.min(2.15,targetRms/curRms));
       normGain+=gainAlpha*(desired-normGain);
      }
      l*=normGain;r*=normGain;
     }else if(doStudyMacro){
      // Pillar 10 (PMC12024392 / PMC12627320): bidirectional macro-loudness stabilizer eliminates jarring pianissimo->fortissimo jumps
      double instPower=0.5*(l*l+r*r);
      if(studyMacroPwr<0.0)studyMacroPwr=instPower;
      else studyMacroPwr+=studyMacroPwrA*(instPower-studyMacroPwr);
      double curRms=Math.sqrt(Math.max(1e-8,studyMacroPwr));
      double desired=1.0;
      if(curRms>0.005){ // -46 dBFS silence gate prevents boosting track-gap noise floor
       desired=Math.max(0.42,Math.min(1.88,studyTargetRms/curRms));
      }
      studyMacroGain+=(desired<studyMacroGain?studyMacroAttA:studyMacroRelA)*(desired-studyMacroGain);
      l*=studyMacroGain;r*=studyMacroGain;
     }else if(doEarLevel){
      double instPower=0.5*(l*l+r*r);
      if(earRmsPower<0.0)earRmsPower=instPower;
      else earRmsPower+=earRmsAlpha*(instPower-earRmsPower);
      double curRms=Math.sqrt(Math.max(1e-6,earRmsPower));
      double desired=curRms>earSafeRms?Math.max(0.42,earSafeRms/curRms):1.0;
      earLevelGain+=(desired<earLevelGain?earAttAlpha:earRelAlpha)*(desired-earLevelGain);
      l*=earLevelGain;r*=earLevelGain;
     }
     if(applyPreIsp){l*=ispHeadroom;r*=ispHeadroom;}
     if(doEq){
      l*=effEqPreamp;r*=effEqPreamp;
      for(int b=0;b<bands.length;b++){Biquad q=bands[b];if(q.active){l=q.stepL(l);if(channels>=2)r=q.stepR(r);}}
     }
     if(doPeq){
      l*=effPeqPreamp;r*=effPeqPreamp;
      for(int b=0;b<peqBands.length;b++){Biquad q=peqBands[b];if(q.active){l=q.stepL(l);if(channels>=2)r=q.stepR(r);}}
     }
     if(doEarCal){
      // Pillar 4: Independent per-ear HpTF calibration stage (non-destructive, stacked after PEQ)
      l*=effEarCalPreamp;r*=effEarCalPreamp;
      if(earCalSub55.active){l=earCalSub55.stepL(l);if(channels>=2)r=earCalSub55.stepR(r);}
      if(earCalPeak1L.active)l=earCalPeak1L.stepL(l);
      if(earCalPeak1R.active && channels>=2)r=earCalPeak1R.stepR(r);
      if(earCalPeak2.active){l=earCalPeak2.stepL(l);if(channels>=2)r=earCalPeak2.stepR(r);}
     }
     if(doNight){
      l*=effNightPreamp;r*=effNightPreamp;
      if(nightSub35.active){l=nightSub35.stepL(l);if(channels>=2)r=nightSub35.stepR(r);}
      if(nightBody120.active){l=nightBody120.stepL(l);if(channels>=2)r=nightBody120.stepR(r);}
      if(nightWarm420.active){l=nightWarm420.stepL(l);if(channels>=2)r=nightWarm420.stepR(r);}
      if(nightPres3200.active){l=nightPres3200.stepL(l);if(channels>=2)r=nightPres3200.stepR(r);}
      if(nightAir13k.active){l=nightAir13k.stepL(l);if(channels>=2)r=nightAir13k.stepR(r);}
     }
     if(doEarCare){
      if(earFatigueCut.active){l=earFatigueCut.stepL(l);if(channels>=2)r=earFatigueCut.stepR(r);}
      if(earSibilanceCut.active){l=earSibilanceCut.stepL(l);if(channels>=2)r=earSibilanceCut.stepR(r);}
      if(doEarKurt){
       // Ear-Care 2.0: 1.2 ms Fast Acoustic Kurtosis Guard on 2-6.5 kHz (faster than 30 ms stapedius reflex)
       double kL=earKurtBp.stepL(l),kR=channels>=2?earKurtBp.stepR(r):kL;
       double kAbs=0.5*(Math.abs(kL)+Math.abs(kR));
       earKurtFast+=(kAbs>earKurtFast?earKurtFastAtt:earKurtFastRel)*(kAbs-earKurtFast);
       earKurtSlow+=earKurtSlowA*(kAbs-earKurtSlow);
       double crest=earKurtFast/(earKurtSlow+0.010);
       double kTarget=1.0;
       if(crest>2.6 && earKurtFast>0.12){
        double ex=(crest-2.6)*0.55+Math.max(0.0,earKurtFast-0.24)*1.8;
        kTarget=Math.max(0.47,1.0/(1.0+ex));
       }else if(earKurtFast>0.34){
        kTarget=Math.max(0.47,0.34/earKurtFast);
       }
       earKurtGain+=(kTarget<earKurtGain?earKurtFastAtt:earKurtFastRel)*(kTarget-earKurtGain);
       if(earKurtGain<0.999){
        double delta=earKurtGain-1.0;
        l+=delta*kL;
        if(channels>=2)r+=delta*kR;
       }
      }
     }
     if(runFatigueRamp){
      // Ear-Care 2.0: Progressive cochlear fatigue relief (>=30 min continuous listening -> gentle -0.5..-2.0 dB slow ramp)
      earFatigueGain+=earFatigueAlpha*(fatigueTargetLin-earFatigueGain);
      l*=earFatigueGain;r*=earFatigueGain;
      if(doEarTired && earTiredShelf.active){
       double tl=earTiredShelf.stepL(l),tr=channels>=2?earTiredShelf.stepR(r):tl;
       l+=(tl-l)*tiredShelfWet;
       if(channels>=2)r+=(tr-r)*tiredShelfWet;
      }
     }
     if(doStudySteady && !doSleepSoft){
      // Pillar 10: FUEL low listening-effort warm body + >9kHz metallic sheen softening + Changing-State >1.8kHz attack softener
      if(studyWarmBody.active){l=studyWarmBody.stepL(l);if(channels>=2)r=studyWarmBody.stepR(r);}
      if(studySheenCut.active){l=studySheenCut.stepL(l);if(channels>=2)r=studySheenCut.stepR(r);}
      studyTrLpL+=studyTrSplitA*(l-studyTrLpL);double sHiL=l-studyTrLpL;
      studyTrLpR+=studyTrSplitA*(r-studyTrLpR);double sHiR=r-studyTrLpR;
      double sHiAbs=0.5*(Math.abs(sHiL)+Math.abs(sHiR));
      studyTrFast+=studyTrFastA*(sHiAbs-studyTrFast);
      studyTrSlow+=studyTrSlowA*(sHiAbs-studyTrSlow);
      double spike=Math.max(0.0,studyTrFast-studyTrSlow*1.15);
      double damp=1.0-0.29*Math.tanh((spike/(studyTrSlow+0.015))*3.2); // up to -3.0 dB ONLY on abrupt >1.8kHz onsets
      studyTrGain+=studyTrFastA*(damp-studyTrGain);
      l=studyTrLpL+sHiL*studyTrGain;
      if(channels>=2){
       r=studyTrLpR+sHiR*studyTrGain;
       // Study Spatial-Calm Restraint: gently narrow extreme L/R stereo swings so spatial auditory cues don't compete with visual study focus
       double sm=0.5*(l+r),ss=0.5*(l-r)*0.80;
       l=sm+ss;r=sm-ss;
      }
     }
     if(doSleepSoft && sleepShelfCut.active){
      l=sleepShelfCut.stepL(l);if(channels>=2)r=sleepShelfCut.stepR(r);
     }
     if(channels<2)r=l;
     if(doDynUnmask){
      // Pillar 9: Click-free parallel bandpass Dynamic Unmasking EQ (215Hz anti-mud + 6.8kHz anti-sibilance)
      double mudL=dynMudBp.stepL(l),mudR=channels>=2?dynMudBp.stepR(r):mudL;
      double midL=dynMidRefBp.stepL(l),midR=channels>=2?dynMidRefBp.stepR(r):midL;
      double sibL=dynSibBp.stepL(l),sibR=channels>=2?dynSibBp.stepR(r):sibL;
      double aMud=0.5*(Math.abs(mudL)+Math.abs(mudR));
      double aMid=0.5*(Math.abs(midL)+Math.abs(midR));
      double aSib=0.5*(Math.abs(sibL)+Math.abs(sibR));
      dynMudEnv+=dynMudEnvA*(aMud-dynMudEnv);
      dynMidEnv+=dynMidEnvA*(aMid-dynMidEnv);
      dynSibEnv+=(aSib>dynSibEnv?dynSibAttA:dynSibRelA)*(aSib-dynSibEnv);
      double midFloor=Math.max(0.014,dynMudEnv*0.14);
      double presGate=Math.max(0.0,Math.min(1.0,(dynMidEnv-midFloor)/0.025));
      double mudRatio=dynMudEnv/(dynMidEnv+0.008);
      double mudEx=(dynMudEnv>0.032 && mudRatio>1.05)?Math.max(0.0,Math.min(1.0,(mudRatio-1.05)/1.15)):0.0;
      double desMudG=Math.pow(10.0,-2.8*presGate*mudEx/20.0);
      dynMudGain+=(desMudG<dynMudGain?dynMudAttA:dynMudRelA)*(desMudG-dynMudGain);
      double sibRatio=dynSibEnv/(dynMidEnv+0.012);
      double sibEx=(dynSibEnv>0.026 && sibRatio>0.58)?Math.max(0.0,Math.min(1.0,(sibRatio-0.58)/0.90)):0.0;
      double desSibG=Math.pow(10.0,-3.5*sibEx/20.0);
      dynSibGain+=(desSibG<dynSibGain?dynSibGAttA:dynSibGRelA)*(desSibG-dynSibGain);
      l+=(dynMudGain-1.0)*mudL+(dynSibGain-1.0)*sibL;
      if(channels>=2)r+=(dynMudGain-1.0)*mudR+(dynSibGain-1.0)*sibR;else r=l;
     }
     if(doLossyRescue){
      l=lossyClarLift.stepL(lossyMudCut.stepL(l));
      if(channels>=2)r=lossyClarLift.stepR(lossyMudCut.stepR(r));else r=l;
     }else if(allowCutoffRescue){
      double cl=lossyClarLift.stepL(lossyMudCut.stepL(l));
      double cr=channels>=2?lossyClarLift.stepR(lossyMudCut.stepR(r)):cl;
      if(cutoffBlend>0.0){
       double dry=1.0-cutoffBlend;
       l=l*dry+cl*cutoffBlend;
       r=r*dry+cr*cutoffBlend;
      }
     }
     if(doSub){
      // Pillar 6 (Oo, Gan & Hawksford JAES 2011): Split-Band Low-IMD Harmonic-Controlled Virtual Bass ({2f, 3f, 4f})
      double s1L=subBand1.stepL(l),a1L=Math.abs(s1L);
      subEnv1L+=(a1L>subEnv1L?subEnvAtt:subEnvRel)*(a1L-subEnv1L);
      double u1L=Math.max(-1.6,Math.min(1.6,s1L/(subEnv1L+0.015))),u1L2=u1L*u1L;
      double h1L=(0.58*(u1L2-0.5)+0.34*(u1L2*u1L-0.75*u1L)+0.12*(u1L2*u1L2-u1L2+0.125))*subEnv1L;
      sub1DcL+=dcAlpha*(h1L-sub1DcL);h1L-=sub1DcL;
      sub1HpL+=sub1HpAlpha*(h1L-sub1HpL);double b1HpL=h1L-sub1HpL;
      sub1LpL+=sub1LpAlpha*(b1HpL-sub1LpL);

      double s2L=subBand2.stepL(l),a2L=Math.abs(s2L);
      subEnv2L+=(a2L>subEnv2L?subEnvAtt:subEnvRel)*(a2L-subEnv2L);
      double u2L=Math.max(-1.6,Math.min(1.6,s2L/(subEnv2L+0.015))),u2L2=u2L*u2L;
      double h2L=(0.64*(u2L2-0.5)+0.36*(u2L2*u2L-0.75*u2L))*subEnv2L;
      sub2DcL+=dcAlpha*(h2L-sub2DcL);h2L-=sub2DcL;
      sub2HpL+=sub2HpAlpha*(h2L-sub2HpL);double b2HpL=h2L-sub2HpL;
      sub2LpL+=sub2LpAlpha*(b2HpL-sub2LpL);

      l=subMudCut.stepL(subTight.stepL(l))+(sub1LpL*1.05+sub2LpL*0.68)*subMix;
      if(channels>=2){
       double s1R=subBand1.stepR(r),a1R=Math.abs(s1R);
       subEnv1R+=(a1R>subEnv1R?subEnvAtt:subEnvRel)*(a1R-subEnv1R);
       double u1R=Math.max(-1.6,Math.min(1.6,s1R/(subEnv1R+0.015))),u1R2=u1R*u1R;
       double h1R=(0.58*(u1R2-0.5)+0.34*(u1R2*u1R-0.75*u1R)+0.12*(u1R2*u1R2-u1R2+0.125))*subEnv1R;
       sub1DcR+=dcAlpha*(h1R-sub1DcR);h1R-=sub1DcR;
       sub1HpR+=sub1HpAlpha*(h1R-sub1HpR);double b1HpR=h1R-sub1HpR;
       sub1LpR+=sub1LpAlpha*(b1HpR-sub1LpR);

       double s2R=subBand2.stepR(r),a2R=Math.abs(s2R);
       subEnv2R+=(a2R>subEnv2R?subEnvAtt:subEnvRel)*(a2R-subEnv2R);
       double u2R=Math.max(-1.6,Math.min(1.6,s2R/(subEnv2R+0.015))),u2R2=u2R*u2R;
       double h2R=(0.64*(u2R2-0.5)+0.36*(u2R2*u2R-0.75*u2R))*subEnv2R;
       sub2DcR+=dcAlpha*(h2R-sub2DcR);h2R-=sub2DcR;
       sub2HpR+=sub2HpAlpha*(h2R-sub2HpR);double b2HpR=h2R-sub2HpR;
       sub2LpR+=sub2LpAlpha*(b2HpR-sub2LpR);

       r=subMudCut.stepR(subTight.stepR(r))+(sub1LpR*1.05+sub2LpR*0.68)*subMix;
      }else r=l;
     }
     if(useScratch){
      scratchL[f]=l;scratchR[f]=r;
     }else{
      buf[idx]=(float)l;if(channels>=2)buf[idx+1]=(float)r;
     }
    }

    // Stage 1b: Real-Time Zero-MB 8-Core STFT (HPSS Stems + Bark Veil-Lifter + 513-Bin Soothe + DirAC 3D+Elevation + BWE + Blind Dereverb + Bass Phase Align + PAE)
    if(doStft){
     float veilAmt=doVeil?(float)v240Str:0f;
     float diracAmt=doDirac3d?(float)(v240Str*(doStudySteady?0.55:1.0)):0f;
     float bweAmt=doBwe?(float)v240Str:0f;
     float sootheAmt=doSoothe?(float)Math.max(ap.sootheMode?v240Str:0.0,earCare?0.85:0.0):0f;
     float derevAmt=doDerev?(float)v240Str:0f;
     float subAlignAmt=doSubAlign?(float)v240Str:0f;
     stemMixer.processStereo(scratchL,scratchR,frames,sampleRate,
      doStem?ap.stemVocalDbX10:0,doStem?ap.stemHarmonicDbX10:0,doStem?ap.stemPercussiveDbX10:0,doStem?ap.stemBackingWidth:0,
      doPae?ap.paeMode:0,veilAmt,diracAmt,bweAmt,sootheAmt,derevAmt,subAlignAmt);
     stemWasActive=true;
    }

    // Stage 2: Native 4-Sec 2x2 FFT Convolver -> Gentle 3-Band LR4 Mastering -> DSEE 2x Air -> >850Hz SPL Transient Clarity -> Phase-Locked Sub-Octave -> Holographic -> 16-ch FDN Hall
    if(runConv)convolver.processStereo(scratchL,scratchR,frames,eff.convMix/100.0);
    if(doMultiband)mastering.processMultiband(scratchL,scratchR,frames,eff.multiband);
    if(runDsee)mastering.processDsee(scratchL,scratchR,frames,effDseeMode,sourceLossless);
    if(doClarity){
     // Sibilance-Guarded Precision Transient Sculptor: full tactile punch on 850Hz-3.8kHz (snare/pluck/piano/vocal clarity), 18% gentle on >3.8kHz sibilance, 0.0000 steady-state THD
     for(int f=0;f<frames;f++){
      double l=scratchL[f],r=scratchR[f];
      trLpL+=trSplitAlpha*(l-trLpL);double mhL=l-trLpL;
      trLpR+=trSplitAlpha*(r-trLpR);double mhR=r-trLpR;
      trHiLpL+=trHiAlpha*(mhL-trHiLpL);double hiL=mhL-trHiLpL;
      trHiLpR+=trHiAlpha*(mhR-trHiLpR);double hiR=mhR-trHiLpR;
      double a=0.5*(Math.abs(trHiLpL)+Math.abs(trHiLpR))+0.16*(Math.abs(hiL)+Math.abs(hiR));
      trFastEnv+=trFastAlpha*(a-trFastEnv);
      trSlowEnv+=trSlowAlpha*(a-trSlowEnv);
      double diff=Math.max(0.0,trFastEnv-trSlowEnv*1.06);
      double shape=clarityStr*Math.tanh((diff/(trSlowEnv+0.012))*2.6);
      scratchL[f]=trLpL+trHiLpL*(1.0+shape)+hiL*(1.0+shape*0.18);
      scratchR[f]=trLpR+trHiLpR*(1.0+shape)+hiR*(1.0+shape*0.18);
     }
    }
    if(doSubOct)mastering.processSubOctaveFoundation(scratchL,scratchR,frames,v240Str);
    if(doHolo)mastering.processHolographic(scratchL,scratchR,frames,eff.holographic);
    if(doFdn){
     // Pillar 10: under Study Mode keep Vienna Hall slightly tighter (0.78x wet) to minimize listening effort
     hallFdn.processStereo(scratchL,scratchR,frames,sampleRate,effFdn,doStudySteady?0.78:1.0);
     fdnWasActive=true;
    }

    // Stage 3a: v2.40 Strength-Scaled Frontal 0-deg 3D Externalizer / KEMAR / Custom .sofa 360-Deg Binaural HRTF / BS2B Crossfeed / Stage3D
    if(doHrtf){
     double yaw=(ap.headTrackingMode>HeadTracker.MODE_OFF)?HeadTracker.currentYawDeg():0.0;
     hrtf.processStereo(scratchL,scratchR,frames,sampleRate,effHrtfMode,ap.hrtfHeadScale,ap.hrtfPinnaDepth,yaw,SofaHrtf.current(),v240Str);
     hrtfWasActive=true;
    }
    // Pillar 8: ITU-R BS.1770-5 / AES TD1008 True-Peak Ceilings:
    // - Wired/USB with ISP: -1.0 dBTP (0.891); Bluetooth LDAC/LHDC/aptX: -1.5 dBTP (0.841); BT SBC/AAC/LDAC330: -2.0 dBTP (0.794);
    // - Pre-HQPlayer upsampling safety: -1.5 dBTP (0.841); Ear-Care / Study: -2.5 dBTP (0.75); Sleep: -3.0 dBTP (0.708).
    double ceiling=useLookahead?(doIsp?0.89125:0.966):(doIsp?0.912:0.955);
    if(effBtAuto)ceiling=Math.min(ceiling,btStarved?0.794328:0.841395);
    if(postUpsampleHeadroom)ceiling=Math.min(ceiling,0.841395);
    if(doEarCare)ceiling=Math.min(ceiling,0.75);
    if(doSleepSoft)ceiling=Math.min(ceiling,0.708);
    if(doCf || do3d){
     for(int f=0;f<frames;f++){
      int idx=offset+f*channels;
      double l=useScratch?scratchL[f]:buf[idx];
      double r=useScratch?scratchR[f]:(channels>=2?buf[idx+1]:l);
      if(doCf){
       cfLpL+=cfAlpha*(l-cfLpL);
       cfLpR+=cfAlpha*(r-cfLpR);
       double delL=cfBufL[cfIdx],delR=cfBufR[cfIdx];
       cfBufL[cfIdx]=cfLpL;cfBufR[cfIdx]=cfLpR;
       if(++cfIdx>=cfLen)cfIdx=0;
       double nl=(l+cfHfComp*(l-cfLpL)+cfFeed*delR)*cfNorm;
       double nr=(r+cfHfComp*(r-cfLpR)+cfFeed*delL)*cfNorm;
       l=nl;r=nr;
      }
      if(do3d){
       double mid=0.5*(l+r),side=0.5*(l-r);
       sideLowState+=bassAlpha*(side-sideLowState);
       double sideHigh=side-sideLowState;
       midLpState+=airAlpha*(mid-midLpState);
       double midAir=mid-midLpState;
       double delayedAir=haasBuf[haasIdx];
       haasBuf[haasIdx]=midAir;
       if(++haasIdx>=haasLen)haasIdx=0;
       double newSide=sideLowState+sideHigh*width+delayedAir*haasMix;
       l=(mid+newSide)*trim;r=(mid-newSide)*trim;
      }
      if(useScratch){scratchL[f]=l;scratchR[f]=r;}
      else{buf[idx]=(float)l;if(channels>=2)buf[idx+1]=(float)r;}
     }
    }

    // Stage 3b: 2x Half-Band Anti-Aliased Class-A Triode Tube Warmth + Strength-Scaled Jiles-Atherton Analog Tape Magnetic Hysteresis
    if(doWarmth)mastering.processTubeWarmth2x(scratchL,scratchR,frames,eff.warmth);
    if(doTape)mastering.processTapeHysteresis2x(scratchL,scratchR,frames,doWarmth?1:2,v240Str);

    // Stage 3c: Loudness Makeup / Balance / Study 16Hz Beta & 40Hz Band-Selective Gamma AM / Pre-Limiter Soundscape Mix / Fallback Limiter
    final double betaDepth=doBetaMod?StudyMode.betaDepth(ap.studyBetaMode):0.0;
    final double modRateHz=doBetaMod?StudyMode.modulationRateHz(ap.studyBetaMode):0.0;
    final boolean isGamma40=doBetaMod && ap.studyBetaMode==StudyMode.GAMMA_40HZ;
    final double betaInc=doBetaMod?(2.0*Math.PI*modRateHz/Math.max(8000,sampleRate)):0.0;
    final double twoPi=2.0*Math.PI;
    for(int f=0;f<frames;f++){
     int idx=offset+f*channels;
     double l=useScratch?scratchL[f]:buf[idx];
     double r=useScratch?scratchR[f]:(channels>=2?buf[idx+1]:l);
     if(doMakeup){l*=makeupGain;r*=makeupGain;}
     if(doBal){
      if(balRightAtt)r*=balAtt;else l*=balAtt;
     }
     if(doBetaMod){
      // Woods & Loui (Commun. Biol. 2024, 16 Hz full-band) OR Yokota et al. (Front. Hum. Neurosci. 2024, 40 Hz band-selective 180Hz-4.2kHz Gamma Music)
      double mod=1.0-betaDepth*0.5*(1.0-Math.cos(betaPhase));
      if(isGamma40){
       double dm=mod-1.0; // strictly <= 0: passive band-selective modulation, exact unity at peak, zero bass rumble / treble buzz
       gammaLp180L+=gammaLp180A*(l-gammaLp180L);
       gammaLp4k2L+=gammaLp4k2A*(l-gammaLp4k2L);
       l+=(gammaLp4k2L-gammaLp180L)*dm;
       if(channels>=2){
        gammaLp180R+=gammaLp180A*(r-gammaLp180R);
        gammaLp4k2R+=gammaLp4k2A*(r-gammaLp4k2R);
        r+=(gammaLp4k2R-gammaLp180R)*dm;
       }else r=l;
      }else{
       l*=mod;r*=mod;
      }
      betaPhase+=betaInc;
      if(betaPhase>=twoPi)betaPhase-=twoPi;
     }
     if(useLookahead){
      scratchL[f]=l;scratchR[f]=r;
     }else{
      if(useFastLimiter){
       double pk=Math.max(Math.abs(l),Math.abs(r));
       double desired=pk>ceiling?(ceiling/pk):1.0;
       limGain+=(desired<limGain?limAtt:limRel)*(desired-limGain);
       l*=limGain;r*=limGain;
      }
      buf[idx]=softCeiling(l,ceiling);
      if(channels>=2)buf[idx+1]=softCeiling(r,ceiling);
     }
    }

    // Stage 3d: Pre-Limiter Stereo Soundscape Mix (Sleep 0.1Hz Ocean / Rain / Soft Pink or Study Low-Pitch SSN / Rain)
    if(doAmbientMix){
     ambientSynth.mixStereo(scratchL,scratchR,frames,sampleRate,ap.ambientType,ap.ambientMixPct);
     ambientWasActive=true;
    }

    // Stage 4: True 3ms Lookahead Brickwall Mastering Limiter (FabFilter Pro-L2 topology, zero waveshaper grain!)
    if(useLookahead){
     mastering.processLookaheadLimiter(scratchL,scratchR,frames,ceiling);
     for(int f=0;f<frames;f++){
      int idx=offset+f*channels;
      buf[idx]=softCeiling(scratchL[f],0.992);
      if(channels>=2)buf[idx+1]=softCeiling(scratchR[f],0.992);
     }
    }
   applyZeroClickFade(buf,offset,frames,channels);
   if(frames>0){
    int lastIdx=offset+(frames-1)*channels;
    prevOutL=buf[lastIdx];prevOutR=channels>=2?buf[lastIdx+1]:prevOutL;
    hadLiveOutput=true;
   }
  }

  private static float softCeiling(double x,double knee){
   double a=Math.abs(x);if(a<=knee)return (float)x;
   double margin=0.9999-knee;
   double mapped=knee+margin*(1.0-Math.exp(-(a-knee)/margin));
   return (float)(x<0?-mapped:mapped);
  }
 }
}
