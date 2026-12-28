package cn.pulse.player;

import java.util.*;
import org.json.*;

/**
 * Independent daily listening time ledger (today / Mon-Sun week / month / year / total + study time).
 *
 * Design guarantees:
 * - Decoupled from ListeningHistory so clearing recommendation taste never erases listening time.
 * - Splits cross-midnight sessions accurately into local calendar days (YYYY-MM-DD).
 * - Clamps single delta jumps (<= 30 min) and single-day totals (<= 24 h) against clock anomalies.
 * - Migrates existing ListeningHistory total millis once into legacyMs baseline on upgrade.
 * - Monotonic Math.max G-Counter merge for conflict-free JSON backup & encrypted cloud sync.
 */
public final class ListeningStats {
 public interface Storage {String read();void write(String text);}

 private static final long MAX_TOTAL_MS=315_360_000_000L; // 10,000 years safety cap
 private static final long MAX_DAY_MS=86_400_000L;
 private static final long MAX_SINGLE_DELTA_MS=1_800_000L; // 30 min single-sample cap
 private static final int MAX_STORED_DAYS=1850; // ~5 years of daily buckets; older fold into legacyMs

 public static final class DayBar {
  public final String key,label;
  public final long millis;
  DayBar(String key,String label,long millis){this.key=key;this.label=label;this.millis=millis;}
 }

 public static final class Summary {
  public final long todayMs,weekMs,monthMs,yearMs,totalMs;
  public final long studyTodayMs,studyTotalMs;
  public final int activeDays;
  public final ArrayList<DayBar> last7Days;
  Summary(long todayMs,long weekMs,long monthMs,long yearMs,long totalMs,long studyTodayMs,long studyTotalMs,int activeDays,ArrayList<DayBar> last7Days){
   this.todayMs=todayMs;this.weekMs=weekMs;this.monthMs=monthMs;this.yearMs=yearMs;this.totalMs=totalMs;
   this.studyTodayMs=studyTodayMs;this.studyTotalMs=studyTotalMs;
   this.activeDays=activeDays;this.last7Days=last7Days;
  }
 }

 /** Portable immutable snapshot for JSON backup and encrypted cloud sync. */
 public static final class Data {
  public final long legacyMs,studyLegacyMs;
  public final TreeMap<String,Long> days,studyDays;
  public Data(long legacyMs,long studyLegacyMs,Map<String,Long> days,Map<String,Long> studyDays){
   this.legacyMs=clampTotal(legacyMs);
   this.studyLegacyMs=clampTotal(studyLegacyMs);
   this.days=sanitizeDayMap(days);
   this.studyDays=sanitizeDayMap(studyDays);
  }
  public boolean isEmpty(){
   return legacyMs<=0L && studyLegacyMs<=0L && days.isEmpty() && studyDays.isEmpty();
  }
  public JSONObject toJson()throws JSONException{
   JSONObject o=new JSONObject().put("v",1).put("legacyMs",legacyMs);
   if(studyLegacyMs>0L)o.put("studyLegacyMs",studyLegacyMs);
   JSONObject d=new JSONObject();
   for(Map.Entry<String,Long> e:days.entrySet())if(e.getValue()>0L)d.put(e.getKey(),e.getValue());
   o.put("days",d);
   if(!studyDays.isEmpty()){
    JSONObject sd=new JSONObject();
    for(Map.Entry<String,Long> e:studyDays.entrySet())if(e.getValue()>0L)sd.put(e.getKey(),e.getValue());
    o.put("studyDays",sd);
   }
   return o;
  }
  public static Data fromJson(JSONObject o){
   if(o==null)return new Data(0L,0L,Collections.emptyMap(),Collections.emptyMap());
   long leg=clampTotal(o.optLong("legacyMs",0L));
   long sLeg=clampTotal(o.optLong("studyLegacyMs",0L));
   TreeMap<String,Long> d=readDayMap(o.optJSONObject("days"));
   TreeMap<String,Long> sd=readDayMap(o.optJSONObject("studyDays"));
   return new Data(leg,sLeg,d,sd);
  }
  public static Data mergeData(Data a,Data b){
   if(a==null)return b==null?new Data(0L,0L,Collections.emptyMap(),Collections.emptyMap()):b;
   if(b==null)return a;
   TreeMap<String,Long> d=new TreeMap<>(a.days);
   for(Map.Entry<String,Long> e:b.days.entrySet()){
    long prev=d.containsKey(e.getKey())?d.get(e.getKey()):0L;
    d.put(e.getKey(),Math.min(MAX_DAY_MS,Math.max(prev,e.getValue())));
   }
   TreeMap<String,Long> sd=new TreeMap<>(a.studyDays);
   for(Map.Entry<String,Long> e:b.studyDays.entrySet()){
    long prev=sd.containsKey(e.getKey())?sd.get(e.getKey()):0L;
    sd.put(e.getKey(),Math.min(MAX_DAY_MS,Math.max(prev,e.getValue())));
   }
   long leg=Math.max(a.legacyMs,b.legacyMs);
   long sLeg=Math.max(a.studyLegacyMs,b.studyLegacyMs);
   while(d.size()>MAX_STORED_DAYS){
    String oldest=d.firstKey();
    leg=clampTotal(leg+d.remove(oldest));
   }
   while(sd.size()>MAX_STORED_DAYS){
    String oldest=sd.firstKey();
    sLeg=clampTotal(sLeg+sd.remove(oldest));
   }
   return new Data(leg,sLeg,d,sd);
  }
 }

 private final Storage storage;
 private long legacyMs,studyLegacyMs;
 private boolean baselineSynced;
 private final TreeMap<String,Long> days=new TreeMap<>();
 private final TreeMap<String,Long> studyDays=new TreeMap<>();

 public ListeningStats(Storage s){
  storage=s;
  try{
   String raw=s==null?"":s.read();
   if(raw!=null && !raw.trim().isEmpty()){
    JSONObject o=new JSONObject(raw);
    legacyMs=clampTotal(o.optLong("legacyMs",0L));
    studyLegacyMs=clampTotal(o.optLong("studyLegacyMs",0L));
    baselineSynced=o.optBoolean("baselineSynced",false);
    days.putAll(readDayMap(o.optJSONObject("days")));
    studyDays.putAll(readDayMap(o.optJSONObject("studyDays")));
   }
  }catch(Exception ignored){}
 }

 /** One-time seamless migration of pre-v2.13 ListeningHistory total millis into legacyMs baseline. */
 public synchronized void migrateBaselineIfNeeded(long historyTotalMillis){
  if(baselineSynced)return;
  baselineSynced=true;
  if(historyTotalMillis>0L && legacyMs==0L){
   legacyMs=clampTotal(historyTotalMillis);
  }
  persist();
 }

 /** Records a real playback delta ending at endWallMs, splitting across local midnight boundaries if needed. */
 public synchronized void record(long deltaMs,long endWallMs,boolean studyActive){
  record(deltaMs,endWallMs,studyActive,TimeZone.getDefault());
 }

 synchronized void record(long deltaMs,long endWallMs,boolean studyActive,TimeZone tz){
  if(deltaMs<=0L || endWallMs<=0L)return;
  long rem=Math.min(deltaMs,MAX_SINGLE_DELTA_MS);
  long segEnd=endWallMs;
  TimeZone zone=(tz==null?TimeZone.getDefault():tz);
  Calendar cal=Calendar.getInstance(zone,Locale.ROOT);
  int guard=0;
  while(rem>0L && guard++<4){
   cal.setTimeInMillis(segEnd-1L); // -1ms keeps exact 00:00:00.000 ending inside the preceding day
   String dayKey=formatDay(cal);
   cal.set(Calendar.HOUR_OF_DAY,0);cal.set(Calendar.MINUTE,0);cal.set(Calendar.SECOND,0);cal.set(Calendar.MILLISECOND,0);
   long dayStart=cal.getTimeInMillis();
   long availInDay=Math.max(1L,segEnd-dayStart);
   long take=Math.min(rem,availInDay);
   addDayMs(days,dayKey,take);
   if(studyActive)addDayMs(studyDays,dayKey,take);
   rem-=take;
   segEnd-=take;
  }
  trimOldBuckets();
  persist();
 }

 public synchronized Data snapshot(){
  return new Data(legacyMs,studyLegacyMs,days,studyDays);
 }

 public synchronized void merge(Data incoming){
  if(incoming==null || incoming.isEmpty())return;
  Data merged=Data.mergeData(snapshot(),incoming);
  legacyMs=merged.legacyMs;
  studyLegacyMs=merged.studyLegacyMs;
  days.clear();days.putAll(merged.days);
  studyDays.clear();studyDays.putAll(merged.studyDays);
  baselineSynced=true;
  persist();
 }

 public synchronized Summary summarize(long nowWallMs){
  return summarize(nowWallMs,TimeZone.getDefault());
 }

 synchronized Summary summarize(long nowWallMs,TimeZone tz){
  TimeZone zone=(tz==null?TimeZone.getDefault():tz);
  Calendar cal=Calendar.getInstance(zone,Locale.ROOT);
  cal.setTimeInMillis(nowWallMs);
  String todayKey=formatDay(cal);
  int curYear=cal.get(Calendar.YEAR);
  int curMonth=cal.get(Calendar.MONTH)+1;
  String yearPrefix=String.format(Locale.ROOT,"%04d-",curYear);
  String monthPrefix=String.format(Locale.ROOT,"%04d-%02d-",curYear,curMonth);

  // Monday-to-Sunday natural week window ending today
  Calendar wk=Calendar.getInstance(zone,Locale.ROOT);
  wk.setTimeInMillis(nowWallMs);
  wk.set(Calendar.HOUR_OF_DAY,0);wk.set(Calendar.MINUTE,0);wk.set(Calendar.SECOND,0);wk.set(Calendar.MILLISECOND,0);
  int dow=wk.get(Calendar.DAY_OF_WEEK); // Sun=1, Mon=2 .. Sat=7
  int daysSinceMonday=(dow==Calendar.SUNDAY)?6:(dow-Calendar.MONDAY);
  wk.add(Calendar.DAY_OF_MONTH,-daysSinceMonday);
  String weekStartKey=formatDay(wk);

  long todayMs=days.containsKey(todayKey)?days.get(todayKey):0L;
  long studyTodayMs=studyDays.containsKey(todayKey)?studyDays.get(todayKey):0L;
  long weekMs=0L,monthMs=0L,yearMs=0L,sumDaysMs=0L,sumStudyMs=0L;
  int activeDays=0;
  for(Map.Entry<String,Long> e:days.entrySet()){
   String k=e.getKey();
   long v=e.getValue();
   sumDaysMs=clampTotal(sumDaysMs+v);
   if(v>=60_000L)activeDays++;
   if(k.compareTo(weekStartKey)>=0 && k.compareTo(todayKey)<=0)weekMs=clampTotal(weekMs+v);
   if(k.startsWith(monthPrefix) && k.compareTo(todayKey)<=0)monthMs=clampTotal(monthMs+v);
   if(k.startsWith(yearPrefix) && k.compareTo(todayKey)<=0)yearMs=clampTotal(yearMs+v);
  }
  for(Long v:studyDays.values())sumStudyMs=clampTotal(sumStudyMs+v);

  // Last 7 days (oldest -> today) for bar chart
  String[] dowLabels={"","日","一","二","三","四","五","六"};
  ArrayList<DayBar> bars=new ArrayList<>(7);
  Calendar d=Calendar.getInstance(zone,Locale.ROOT);
  d.setTimeInMillis(nowWallMs);
  d.set(Calendar.HOUR_OF_DAY,12);d.set(Calendar.MINUTE,0);d.set(Calendar.SECOND,0);d.set(Calendar.MILLISECOND,0);
  d.add(Calendar.DAY_OF_MONTH,-6);
  for(int i=0;i<7;i++){
   String key=formatDay(d);
   String lbl=(i==6)?"今":dowLabels[d.get(Calendar.DAY_OF_WEEK)];
   long v=days.containsKey(key)?days.get(key):0L;
   bars.add(new DayBar(key,lbl,v));
   d.add(Calendar.DAY_OF_MONTH,1);
  }

  return new Summary(
   todayMs,weekMs,monthMs,yearMs,clampTotal(legacyMs+sumDaysMs),
   studyTodayMs,clampTotal(studyLegacyMs+sumStudyMs),
   activeDays,bars
  );
 }

 /** Human-readable duration in Chinese ("42 分钟" / "3 小时 15 分" / "不足 1 分钟"). */
 public static String formatDuration(long ms){
  if(ms<=0L)return "0 分钟";
  long totalMin=ms/60_000L;
  if(totalMin<=0L)return "不足 1 分钟";
  long hours=totalMin/60L;
  long mins=totalMin%60L;
  if(hours<=0L)return mins+" 分钟";
  if(mins==0L)return hours+" 小时";
  return hours+" 小时 "+mins+" 分";
 }

 /** Compact tabular duration ("42m" / "3.2h") for tight chart labels. */
 public static String formatCompact(long ms){
  long min=ms/60_000L;
  if(min<=0L)return "";
  if(min<60L)return min+"m";
  return String.format(Locale.US,"%.1fh",min/60.0);
 }

 /** Gentle WHO-ITU H.870 weekly ear-care listening reference (non-intrusive informational text). */
 public static String weeklyEarCareNote(long weekMs){
  long hours=weekMs/3_600_000L;
  if(hours<20L)return "本周耳机累计时长处于 WHO 护耳轻松区间";
  if(hours<35L)return "本周累计较久，建议中低音量聆听并适时摘耳透气";
  return "本周累计偏高（≥35小时），建议调低音量并开启护耳保护";
 }

 private void addDayMs(TreeMap<String,Long> map,String key,long add){
  long prev=map.containsKey(key)?map.get(key):0L;
  map.put(key,Math.min(MAX_DAY_MS,prev+add));
 }

 private void trimOldBuckets(){
  while(days.size()>MAX_STORED_DAYS){
   String oldest=days.firstKey();
   legacyMs=clampTotal(legacyMs+days.remove(oldest));
  }
  while(studyDays.size()>MAX_STORED_DAYS){
   String oldest=studyDays.firstKey();
   studyLegacyMs=clampTotal(studyLegacyMs+studyDays.remove(oldest));
  }
 }

 private void persist(){
  if(storage==null)return;
  try{
   JSONObject o=snapshot().toJson();
   o.put("baselineSynced",baselineSynced);
   storage.write(o.toString());
  }catch(JSONException e){
   throw new IllegalStateException(e);
  }
 }

 static String formatDay(Calendar cal){
  return String.format(Locale.ROOT,"%04d-%02d-%02d",cal.get(Calendar.YEAR),cal.get(Calendar.MONTH)+1,cal.get(Calendar.DAY_OF_MONTH));
 }

 static boolean validDayKey(String k){
  return k!=null && k.matches("\\d{4}-\\d{2}-\\d{2}");
 }

 private static long clampTotal(long v){return Math.max(0L,Math.min(MAX_TOTAL_MS,v));}

 private static TreeMap<String,Long> sanitizeDayMap(Map<String,Long> in){
  TreeMap<String,Long> out=new TreeMap<>();
  if(in==null)return out;
  for(Map.Entry<String,Long> e:in.entrySet()){
   if(validDayKey(e.getKey()) && e.getValue()!=null && e.getValue()>0L){
    out.put(e.getKey(),Math.min(MAX_DAY_MS,e.getValue()));
   }
  }
  return out;
 }

 private static TreeMap<String,Long> readDayMap(JSONObject obj){
  TreeMap<String,Long> out=new TreeMap<>();
  if(obj==null)return out;
  Iterator<String> it=obj.keys();
  int count=0;
  while(it.hasNext() && count<MAX_STORED_DAYS+100){
   String k=it.next();
   if(!validDayKey(k))continue;
   long v=obj.optLong(k,0L);
   if(v>0L){out.put(k,Math.min(MAX_DAY_MS,v));count++;}
  }
  return out;
 }
}
