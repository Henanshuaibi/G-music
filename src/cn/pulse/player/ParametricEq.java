package cn.pulse.player;
import android.content.*;
import java.util.*;
import java.util.regex.*;

/**
 * 64-bit 10 段自定义参量均衡器（PEQ）+ AutoEQ / Squiglink / EqualizerAPO 文本解析导入器。
 * 支持 PK（峰值）、LS（低架）、HS（高架）与自动 Preamp 净空保护，按当前有线耳机配置独立存储。
 */
public final class ParametricEq {
 public static final int MAX_BANDS=10;
 public static final int TYPE_PK=0,TYPE_LS=1,TYPE_HS=2;
 public static final ParametricEq EMPTY=new ParametricEq("",0.0,Collections.emptyList());

 public static final String[] CURATED_NAMES={
  "森海 IE 200 · Harman IE 2019v2（8 段发烧参考）",
  "森海 IE 200 · B&K 5128 扩散场参考（8 段 2025 旗舰）",
  "森海 IE 200 · IEF Neutral 2023（7 段监听中性）",
  "TRN 美人鱼 · Harman 顺滑人声（8 段圈铁精调）",
  "TRN 美人鱼 · B&K 5128 自然平衡（7 段 2025 旗舰）",
  "TRN 美人鱼 · 柔和低疲劳（6 段睡前耐听）"
 };
 public static final String[] CURATED_TEXTS={
  "Preamp: -3.8 dB\nFilter 1: ON LSC Fc 55 Hz Gain 3.2 dB Q 0.71\nFilter 2: ON PK Fc 180 Hz Gain -1.6 dB Q 1.20\nFilter 3: ON PK Fc 1150 Hz Gain 1.4 dB Q 1.10\nFilter 4: ON PK Fc 2900 Hz Gain 1.5 dB Q 1.50\nFilter 5: ON PK Fc 4500 Hz Gain 1.8 dB Q 2.00\nFilter 6: ON PK Fc 7650 Hz Gain -4.2 dB Q 3.80\nFilter 7: ON PK Fc 11500 Hz Gain -1.5 dB Q 3.00\nFilter 8: ON HSC Fc 14000 Hz Gain 1.5 dB Q 0.71",
  "Preamp: -3.2 dB\nFilter 1: ON LSC Fc 52 Hz Gain 2.6 dB Q 0.71\nFilter 2: ON PK Fc 195 Hz Gain -1.3 dB Q 1.25\nFilter 3: ON PK Fc 1450 Hz Gain 1.1 dB Q 1.15\nFilter 4: ON PK Fc 3050 Hz Gain -0.8 dB Q 1.60\nFilter 5: ON PK Fc 4650 Hz Gain 2.0 dB Q 1.90\nFilter 6: ON PK Fc 7650 Hz Gain -3.9 dB Q 4.00\nFilter 7: ON PK Fc 11200 Hz Gain -1.0 dB Q 2.80\nFilter 8: ON HSC Fc 13800 Hz Gain 1.6 dB Q 0.71",
  "Preamp: -2.4 dB\nFilter 1: ON LSC Fc 45 Hz Gain 1.8 dB Q 0.71\nFilter 2: ON PK Fc 210 Hz Gain -1.1 dB Q 1.30\nFilter 3: ON PK Fc 1650 Hz Gain 1.2 dB Q 1.20\nFilter 4: ON PK Fc 4400 Hz Gain 1.4 dB Q 2.00\nFilter 5: ON PK Fc 7600 Hz Gain -3.6 dB Q 3.60\nFilter 6: ON PK Fc 11200 Hz Gain -0.8 dB Q 2.50\nFilter 7: ON HSC Fc 13500 Hz Gain 1.0 dB Q 0.71",
  "Preamp: -2.6 dB\nFilter 1: ON LSC Fc 40 Hz Gain 1.2 dB Q 0.71\nFilter 2: ON PK Fc 165 Hz Gain -2.1 dB Q 1.15\nFilter 3: ON PK Fc 850 Hz Gain 1.5 dB Q 1.10\nFilter 4: ON PK Fc 1750 Hz Gain 1.8 dB Q 1.30\nFilter 5: ON PK Fc 3200 Hz Gain -1.2 dB Q 2.20\nFilter 6: ON PK Fc 5600 Hz Gain -3.2 dB Q 3.00\nFilter 7: ON PK Fc 8200 Hz Gain -2.8 dB Q 3.50\nFilter 8: ON HSC Fc 13200 Hz Gain 1.4 dB Q 0.71",
  "Preamp: -2.2 dB\nFilter 1: ON LSC Fc 48 Hz Gain 1.0 dB Q 0.71\nFilter 2: ON PK Fc 170 Hz Gain -1.7 dB Q 1.35\nFilter 3: ON PK Fc 1350 Hz Gain 1.3 dB Q 1.15\nFilter 4: ON PK Fc 3100 Hz Gain -0.9 dB Q 1.80\nFilter 5: ON PK Fc 5650 Hz Gain -2.6 dB Q 3.20\nFilter 6: ON PK Fc 8200 Hz Gain -2.4 dB Q 3.60\nFilter 7: ON HSC Fc 13200 Hz Gain 1.7 dB Q 0.71",
  "Preamp: -1.8 dB\nFilter 1: ON PK Fc 180 Hz Gain -1.4 dB Q 1.10\nFilter 2: ON PK Fc 1250 Hz Gain 1.6 dB Q 1.00\nFilter 3: ON PK Fc 3800 Hz Gain -1.5 dB Q 1.80\nFilter 4: ON PK Fc 5700 Hz Gain -3.5 dB Q 2.80\nFilter 5: ON PK Fc 8200 Hz Gain -3.0 dB Q 3.20\nFilter 6: ON HSC Fc 12500 Hz Gain -1.0 dB Q 0.71"
 };

 public static final class Band {
  public final int type;
  public final double freqHz,gainDb,q;
  public Band(int type,double freqHz,double gainDb,double q){
   this.type=(type==TYPE_LS || type==TYPE_HS)?type:TYPE_PK;
   this.freqHz=Math.max(20.0,Math.min(20000.0,freqHz));
   this.gainDb=Math.max(-15.0,Math.min(15.0,gainDb));
   this.q=Math.max(0.25,Math.min(12.0,q));
  }
  public String typeCode(){return type==TYPE_LS?"LSC":(type==TYPE_HS?"HSC":"PK");}
  public String formatLine(int idx){
   return String.format(Locale.US,"Filter %d: ON %s Fc %.0f Hz Gain %.1f dB Q %.2f",idx,typeCode(),freqHz,gainDb,q);
  }
 }

 public final String name;
 public final double preampDb;
 public final List<Band> bands;
 public final String signature;

 public ParametricEq(String name,double preampDb,List<Band> bands){
  this.name=name==null?"":name.trim();
  this.preampDb=Math.max(-15.0,Math.min(6.0,preampDb));
  ArrayList<Band> copy=new ArrayList<>();
  if(bands!=null){
   for(int i=0;i<bands.size() && copy.size()<MAX_BANDS;i++){
    Band b=bands.get(i);
    if(b!=null && Math.abs(b.gainDb)>=0.05)copy.add(b);
   }
  }
  this.bands=Collections.unmodifiableList(copy);
  this.signature=buildSignature(this.preampDb,this.bands);
 }

 public boolean isEmpty(){return bands.isEmpty();}

 private static String buildSignature(double preamp,List<Band> list){
  if(list.isEmpty())return "";
  StringBuilder sb=new StringBuilder();
  sb.append(String.format(Locale.US,"P%.2f|",preamp));
  for(Band b:list){
   sb.append(b.type).append(':').append(Math.round(b.freqHz)).append(':').append(Math.round(b.gainDb*100)).append(':').append(Math.round(b.q*100)).append(';');
  }
  return sb.toString();
 }

 public String toText(){
  if(bands.isEmpty())return "";
  StringBuilder sb=new StringBuilder();
  sb.append(String.format(Locale.US,"Preamp: %.1f dB",preampDb));
  for(int i=0;i<bands.size();i++)sb.append('\n').append(bands.get(i).formatLine(i+1));
  return sb.toString();
 }

 public String summary(){
  if(bands.isEmpty())return "未启用（支持粘贴 AutoEQ / Squiglink 10 段 PEQ）";
  String label=name.isEmpty()?"自定义 PEQ":name;
  return label+"（"+bands.size()+" 段 · 净空 "+String.format(Locale.US,"%+.1f dB",preampDb)+"）";
 }

 private static final Pattern PREAMP_RE=Pattern.compile("(?i)preamp\\s*[:=]?\\s*([+-]?\\d+(?:\\.\\d+)?)");
 private static final Pattern FILTER_RE=Pattern.compile("(?i)(?:filter\\s*\\d*\\s*[:=]?\\s*)?(ON|OFF)?\\s*(PK|PEQ|LSQ|LSC|LS|HSQ|HSC|HS)\\s+(?:Fc\\s*)?(\\d+(?:\\.\\d+)?)\\s*(?:Hz)?\\s+Gain\\s*([+-]?\\d+(?:\\.\\d+)?)\\s*(?:dB)?(?:\\s+Q\\s*(\\d+(?:\\.\\d+)?))?");
 private static final Pattern SIMPLE_ROW_RE=Pattern.compile("(?i)^(?:(PK|LS|HS)\\s+)?(\\d+(?:\\.\\d+)?)\\s*(?:Hz)?[,\\s]+([+-]?\\d+(?:\\.\\d+)?)\\s*(?:dB)?(?:[,\\s]+(\\d+(?:\\.\\d+)?))?$");

 /** Parses standard AutoEQ / Squiglink / EqualizerAPO / Poweramp PEQ text into up to 10 64-bit bands. */
 public static ParametricEq parseAutoEqText(String raw,String fallbackName){
  if(raw==null || raw.trim().isEmpty())return EMPTY;
  double preamp=Double.NaN;
  double maxBoost=0.0;
  ArrayList<Band> out=new ArrayList<>();
  for(String line:raw.replace("\r\n","\n").replace('\r','\n').split("\n")){
   String s=line.trim();
   if(s.isEmpty() || s.startsWith("#") || s.startsWith("//"))continue;
   Matcher pm=PREAMP_RE.matcher(s);
   if(pm.find() && s.toLowerCase(Locale.ROOT).startsWith("preamp")){
    try{preamp=Double.parseDouble(pm.group(1));}catch(Exception ignored){}
    continue;
   }
   if(out.size()>=MAX_BANDS)continue;
   Matcher fm=FILTER_RE.matcher(s);
   if(fm.find()){
    String state=fm.group(1);
    if(state!=null && state.equalsIgnoreCase("OFF"))continue;
    int type=parseType(fm.group(2));
    double fc=parseDouble(fm.group(3),0.0);
    double gain=parseDouble(fm.group(4),0.0);
    double q=fm.group(5)!=null?parseDouble(fm.group(5),type==TYPE_PK?1.41:0.71):(type==TYPE_PK?1.41:0.71);
    if(fc>=20.0 && Math.abs(gain)>=0.05){
     out.add(new Band(type,fc,gain,q));
     if(gain>maxBoost)maxBoost=gain;
    }
    continue;
   }
   Matcher sm=SIMPLE_ROW_RE.matcher(s);
   if(sm.matches()){
    int type=parseType(sm.group(1));
    double fc=parseDouble(sm.group(2),0.0);
    double gain=parseDouble(sm.group(3),0.0);
    double q=sm.group(4)!=null?parseDouble(sm.group(4),type==TYPE_PK?1.41:0.71):(type==TYPE_PK?1.41:0.71);
    if(fc>=20.0 && Math.abs(gain)>=0.05){
     out.add(new Band(type,fc,gain,q));
     if(gain>maxBoost)maxBoost=gain;
    }
   }
  }
  if(out.isEmpty())return EMPTY;
  if(Double.isNaN(preamp))preamp=maxBoost>0.0?-Math.min(12.0,maxBoost+0.3):0.0;
  return new ParametricEq(fallbackName==null?"自定义 PEQ":fallbackName,preamp,out);
 }

 private static int parseType(String code){
  if(code==null)return TYPE_PK;
  String u=code.toUpperCase(Locale.ROOT);
  if(u.startsWith("LS"))return TYPE_LS;
  if(u.startsWith("HS"))return TYPE_HS;
  return TYPE_PK;
 }
 private static double parseDouble(String s,double def){
  if(s==null)return def;
  try{return Double.parseDouble(s.trim());}catch(Exception e){return def;}
 }

 private static String prefPrefix(int profile){return profile<=0?"":("p"+profile+"_");}

 public static ParametricEq load(Context c){
  return loadProfile(c,HiFiDsp.activeProfile(c));
 }
 public static ParametricEq loadProfile(Context c,int profile){
  if(c==null)return EMPTY;
  int idx=Math.max(0,Math.min(HiFiDsp.PROFILE_NAMES.length-1,profile));
  SharedPreferences p=c.getSharedPreferences("playback",0);
  String pre=prefPrefix(idx);
  String raw=p.getString(pre+"peqText","");
  if(raw==null || raw.trim().isEmpty())return EMPTY;
  String name=p.getString(pre+"peqName","自定义 PEQ");
  return parseAutoEqText(raw,name);
 }
 public static void save(Context c,ParametricEq peq){
  saveProfile(c,HiFiDsp.activeProfile(c),peq);
 }
 public static void saveProfile(Context c,int profile,ParametricEq peq){
  if(c==null)return;
  int idx=Math.max(0,Math.min(HiFiDsp.PROFILE_NAMES.length-1,profile));
  String pre=prefPrefix(idx);
  SharedPreferences.Editor ed=c.getSharedPreferences("playback",0).edit();
  if(peq==null || peq.isEmpty()){
   ed.remove(pre+"peqText").remove(pre+"peqName").apply();
  }else{
   ed.putString(pre+"peqText",peq.toText()).putString(pre+"peqName",peq.name).apply();
  }
 }
 public static void clear(Context c){save(c,EMPTY);}
}
