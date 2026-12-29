package cn.pulse.player;

import java.security.SecureRandom;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;
import org.json.*;

/**
 * Independent multi-device daily listening time ledger (today / Mon-Sun week / month / year / total + study time).
 *
 * Design guarantees:
 * - Decoupled from ListeningHistory so clearing recommendation taste never erases listening time.
 * - Uses java.time LocalDate.atStartOfDay(ZoneId) to split cross-midnight & DST fall-back accurately.
 * - Clamps single delta jumps (<= 30 min), single-day totals (<= 24 h), and guards pre-2000 RTC clocks.
 * - Per-Device G-Counter CRDT (schema v2): each device writes exclusively to its own persistent deviceId slot;
 *   cloud sync & JSON backup merge each device slot via monotonic Math.max (100% idempotent, commutative,
 *   associative) and sum across devices so phone + tablet durations accumulate accurately with zero double-counting.
 * - Mixed-version safety: v2 snapshots also serialize aggregated top-level fields for older v2.13/v2.14 clients,
 *   and merging an older v1 snapshot into an active v2 ledger uses a monotonic floor to prevent double-counting.
 * - Batches flash persistence (~30s interval during continuous play) with explicit flush() on pause/exit/sync.
 */
public final class ListeningStats {
 public interface Storage {String read();void write(String text);}

 public static final String LEGACY_DEVICE="_";
 private static final int MAX_DEVICES=32;
 private static final long MAX_TOTAL_MS=315_360_000_000L; // 10,000 years safety cap
 private static final long MAX_DAY_MS=86_400_000L;
 private static final long MAX_SINGLE_DELTA_MS=1_800_000L; // 30 min single-sample cap
 private static final long MIN_VALID_WALL_MS=946_684_800_000L; // 2000-01-01T00:00:00Z RTC guard
 private static final long PERSIST_INTERVAL_NS=30_000_000_000L; // batch disk writes every 30s
 private static final int MAX_STORED_DAYS=1850; // ~5 years of daily buckets per device; older fold into legacyMs

 public static String generateDeviceId(){
  long r=new SecureRandom().nextLong()&0xffffffffffL;
  return String.format(Locale.US,"d%010x",r);
 }

 public static boolean validDeviceId(String id){
  return LEGACY_DEVICE.equals(id) || (id!=null && id.matches("[a-z0-9_-]{2,24}"));
 }

 public static final class DayBar {
  public final String key,label;
  public final long millis;
  DayBar(String key,String label,long millis){this.key=key;this.label=label;this.millis=millis;}
 }

 public static final class Summary {
  public final long todayMs,weekMs,monthMs,yearMs,totalMs,recordedDaysMs,legacyMs;
  public final long studyTodayMs,studyTotalMs;
  public final int activeDays,deviceCount;
  public final ArrayList<DayBar> last7Days;
  Summary(long todayMs,long weekMs,long monthMs,long yearMs,long totalMs,long recordedDaysMs,long legacyMs,
          long studyTodayMs,long studyTotalMs,int activeDays,int deviceCount,ArrayList<DayBar> last7Days){
   this.todayMs=todayMs;this.weekMs=weekMs;this.monthMs=monthMs;this.yearMs=yearMs;
   this.totalMs=totalMs;this.recordedDaysMs=recordedDaysMs;this.legacyMs=legacyMs;
   this.studyTodayMs=studyTodayMs;this.studyTotalMs=studyTotalMs;
   this.activeDays=activeDays;this.deviceCount=deviceCount;this.last7Days=last7Days;
  }
 }

 /** Immutable single-device G-Counter slot with independent pruning watermark. */
 public static final class DeviceLedger {
  static final DeviceLedger EMPTY=new DeviceLedger(0L,0L,"",Collections.emptyMap(),Collections.emptyMap());
  public final long legacyMs,studyLegacyMs;
  public final String legacyBeforeKey;
  public final TreeMap<String,Long> days,studyDays;
  public DeviceLedger(long legacyMs,long studyLegacyMs,String legacyBeforeKey,Map<String,Long> days,Map<String,Long> studyDays){
   this.legacyMs=clampTotal(legacyMs);
   this.studyLegacyMs=clampTotal(studyLegacyMs);
   this.legacyBeforeKey=validDayKey(legacyBeforeKey)?legacyBeforeKey:"";
   this.days=sanitizeDayMap(days);
   this.studyDays=sanitizeDayMap(studyDays);
  }
  public boolean isEmpty(){
   return legacyMs<=0L && studyLegacyMs<=0L && days.isEmpty() && studyDays.isEmpty();
  }
  public JSONObject toJson()throws JSONException{
   JSONObject o=new JSONObject();
   if(legacyMs>0L)o.put("legacyMs",legacyMs);
   if(studyLegacyMs>0L)o.put("studyLegacyMs",studyLegacyMs);
   if(!legacyBeforeKey.isEmpty())o.put("legacyBefore",legacyBeforeKey);
   if(!days.isEmpty()){
    JSONObject d=new JSONObject();
    for(Map.Entry<String,Long> e:days.entrySet())if(e.getValue()>0L)d.put(e.getKey(),e.getValue());
    if(d.length()>0)o.put("days",d);
   }
   if(!studyDays.isEmpty()){
    JSONObject sd=new JSONObject();
    for(Map.Entry<String,Long> e:studyDays.entrySet())if(e.getValue()>0L)sd.put(e.getKey(),e.getValue());
    if(sd.length()>0)o.put("studyDays",sd);
   }
   return o;
  }
  public static DeviceLedger fromJson(JSONObject o){
   if(o==null)return EMPTY;
   return new DeviceLedger(
    o.optLong("legacyMs",0L),
    o.optLong("studyLegacyMs",0L),
    o.optString("legacyBefore",""),
    readDayMap(o.optJSONObject("days")),
    readDayMap(o.optJSONObject("studyDays"))
   );
  }
  public static DeviceLedger merge(DeviceLedger a,DeviceLedger b){
   if(a==null || a.isEmpty())return b==null?EMPTY:b;
   if(b==null || b.isEmpty())return a;
   String wm=maxKey(a.legacyBeforeKey,b.legacyBeforeKey);
   TreeMap<String,Long> d=new TreeMap<>();
   for(Map.Entry<String,Long> e:a.days.entrySet()){
    if(wm.isEmpty() || e.getKey().compareTo(wm)>=0)d.put(e.getKey(),e.getValue());
   }
   for(Map.Entry<String,Long> e:b.days.entrySet()){
    if(!wm.isEmpty() && e.getKey().compareTo(wm)<0)continue;
    long prev=d.containsKey(e.getKey())?d.get(e.getKey()):0L;
    d.put(e.getKey(),Math.min(MAX_DAY_MS,Math.max(prev,e.getValue())));
   }
   TreeMap<String,Long> sd=new TreeMap<>();
   for(Map.Entry<String,Long> e:a.studyDays.entrySet()){
    if(wm.isEmpty() || e.getKey().compareTo(wm)>=0)sd.put(e.getKey(),e.getValue());
   }
   for(Map.Entry<String,Long> e:b.studyDays.entrySet()){
    if(!wm.isEmpty() && e.getKey().compareTo(wm)<0)continue;
    long prev=sd.containsKey(e.getKey())?sd.get(e.getKey()):0L;
    sd.put(e.getKey(),Math.min(MAX_DAY_MS,Math.max(prev,e.getValue())));
   }
   long leg=Math.max(a.legacyMs,b.legacyMs);
   long sLeg=Math.max(a.studyLegacyMs,b.studyLegacyMs);
   while(d.size()>MAX_STORED_DAYS){
    String oldest=d.firstKey();
    leg=clampTotal(leg+d.remove(oldest));
    if(!d.isEmpty())wm=maxKey(wm,d.firstKey());
   }
   while(sd.size()>MAX_STORED_DAYS){
    String oldest=sd.firstKey();
    sLeg=clampTotal(sLeg+sd.remove(oldest));
   }
   return new DeviceLedger(leg,sLeg,wm,d,sd);
  }
 }

 /** Portable immutable snapshot for JSON backup and encrypted cloud sync. */
 public static final class Data {
  public final long legacyMs,studyLegacyMs;
  public final String legacyBeforeKey;
  public final TreeMap<String,Long> days,studyDays;
  public final boolean v2;
  public final TreeMap<String,DeviceLedger> devices;
  final DeviceLedger floor;

  public Data(long legacyMs,long studyLegacyMs,Map<String,Long> days,Map<String,Long> studyDays){
   this(legacyMs,studyLegacyMs,"",days,studyDays);
  }
  public Data(long legacyMs,long studyLegacyMs,String legacyBeforeKey,Map<String,Long> days,Map<String,Long> studyDays){
   this.v2=false;
   this.devices=new TreeMap<>();
   this.floor=DeviceLedger.EMPTY;
   this.legacyMs=clampTotal(legacyMs);
   this.studyLegacyMs=clampTotal(studyLegacyMs);
   this.legacyBeforeKey=validDayKey(legacyBeforeKey)?legacyBeforeKey:"";
   this.days=sanitizeDayMap(days);
   this.studyDays=sanitizeDayMap(studyDays);
  }
  public Data(Map<String,DeviceLedger> devices){
   this(devices,DeviceLedger.EMPTY);
  }
  Data(Map<String,DeviceLedger> devices,DeviceLedger floor){
   this.v2=true;
   this.devices=new TreeMap<>();
   if(devices!=null){
    for(Map.Entry<String,DeviceLedger> e:devices.entrySet()){
     String id=e.getKey();
     DeviceLedger l=e.getValue();
     if(validDeviceId(id) && l!=null && !l.isEmpty()){
      if(this.devices.size()<MAX_DEVICES || LEGACY_DEVICE.equals(id)){
       this.devices.put(id,l);
      }
     }
    }
   }
   this.floor=floor==null?DeviceLedger.EMPTY:floor;

   long devLeg=0L,devStudyLeg=0L;
   TreeMap<String,Long> devDays=new TreeMap<>(),devStudyDays=new TreeMap<>();
   String minWm=null;
   for(DeviceLedger l:this.devices.values()){
    devLeg=clampTotal(devLeg+l.legacyMs);
    devStudyLeg=clampTotal(devStudyLeg+l.studyLegacyMs);
    for(Map.Entry<String,Long> e:l.days.entrySet()){
     long prev=devDays.containsKey(e.getKey())?devDays.get(e.getKey()):0L;
     devDays.put(e.getKey(),Math.min(MAX_DAY_MS,prev+e.getValue()));
    }
    for(Map.Entry<String,Long> e:l.studyDays.entrySet()){
     long prev=devStudyDays.containsKey(e.getKey())?devStudyDays.get(e.getKey()):0L;
     devStudyDays.put(e.getKey(),Math.min(MAX_DAY_MS,prev+e.getValue()));
    }
    if(l.legacyBeforeKey.isEmpty()){
     minWm="";
    }else if(minWm==null){
     minWm=l.legacyBeforeKey;
    }else if(!minWm.isEmpty() && l.legacyBeforeKey.compareTo(minWm)<0){
     minWm=l.legacyBeforeKey;
    }
   }
   if(!this.floor.isEmpty()){
    if(this.floor.legacyBeforeKey.isEmpty())minWm="";
    else if(minWm==null)minWm=this.floor.legacyBeforeKey;
    else if(!minWm.isEmpty() && this.floor.legacyBeforeKey.compareTo(minWm)<0)minWm=this.floor.legacyBeforeKey;
   }
   this.legacyBeforeKey=minWm==null?"":minWm;
   this.legacyMs=Math.max(this.floor.legacyMs,devLeg);
   this.studyLegacyMs=Math.max(this.floor.studyLegacyMs,devStudyLeg);

   TreeMap<String,Long> aggD=new TreeMap<>(devDays);
   for(Map.Entry<String,Long> e:this.floor.days.entrySet()){
    long prev=aggD.containsKey(e.getKey())?aggD.get(e.getKey()):0L;
    aggD.put(e.getKey(),Math.min(MAX_DAY_MS,Math.max(prev,e.getValue())));
   }
   TreeMap<String,Long> aggSd=new TreeMap<>(devStudyDays);
   for(Map.Entry<String,Long> e:this.floor.studyDays.entrySet()){
    long prev=aggSd.containsKey(e.getKey())?aggSd.get(e.getKey()):0L;
    aggSd.put(e.getKey(),Math.min(MAX_DAY_MS,Math.max(prev,e.getValue())));
   }
   this.days=aggD;
   this.studyDays=aggSd;
  }

  public int realDeviceCount(){
   int n=0;
   for(Map.Entry<String,DeviceLedger> e:devices.entrySet()){
    if(!LEGACY_DEVICE.equals(e.getKey()) && !e.getValue().isEmpty())n++;
   }
   return n;
  }
  public int deviceCount(){
   int r=realDeviceCount();
   if(r>0)return r;
   return isEmpty()?0:1;
  }
  public boolean isEmpty(){
   return legacyMs<=0L && studyLegacyMs<=0L && days.isEmpty() && studyDays.isEmpty();
  }
  public long totalMillis(){
   long sum=legacyMs;
   for(Long v:days.values())sum=clampTotal(sum+v);
   return sum;
  }
  public JSONObject toJson()throws JSONException{
   JSONObject o=new JSONObject().put("v",v2?2:1).put("legacyMs",legacyMs);
   if(studyLegacyMs>0L)o.put("studyLegacyMs",studyLegacyMs);
   if(!legacyBeforeKey.isEmpty())o.put("legacyBefore",legacyBeforeKey);
   JSONObject d=new JSONObject();
   for(Map.Entry<String,Long> e:days.entrySet())if(e.getValue()>0L)d.put(e.getKey(),e.getValue());
   o.put("days",d);
   if(!studyDays.isEmpty()){
    JSONObject sd=new JSONObject();
    for(Map.Entry<String,Long> e:studyDays.entrySet())if(e.getValue()>0L)sd.put(e.getKey(),e.getValue());
    o.put("studyDays",sd);
   }
   if(v2){
    JSONObject devs=new JSONObject();
    for(Map.Entry<String,DeviceLedger> e:devices.entrySet()){
     if(!e.getValue().isEmpty())devs.put(e.getKey(),e.getValue().toJson());
    }
    o.put("devices",devs);
    if(!floor.isEmpty())o.put("floor",floor.toJson());
   }
   return o;
  }
  public static Data fromJson(JSONObject o){
   if(o==null)return new Data(0L,0L,"",Collections.emptyMap(),Collections.emptyMap());
   if(o.optInt("v",1)>=2 || o.has("devices")){
    TreeMap<String,DeviceLedger> devs=new TreeMap<>();
    JSONObject dobj=o.optJSONObject("devices");
    if(dobj!=null){
     Iterator<String> it=dobj.keys();
     int count=0;
     while(it.hasNext() && count<MAX_DEVICES+8){
      String id=it.next();
      if(!validDeviceId(id))continue;
      DeviceLedger l=DeviceLedger.fromJson(dobj.optJSONObject(id));
      if(!l.isEmpty()){
       if(devs.size()<MAX_DEVICES || LEGACY_DEVICE.equals(id)){
        devs.put(id,l);
        count++;
       }
      }
     }
    }
    DeviceLedger fl=DeviceLedger.fromJson(o.optJSONObject("floor"));
    return new Data(devs,fl);
   }
   long leg=clampTotal(o.optLong("legacyMs",0L));
   long sLeg=clampTotal(o.optLong("studyLegacyMs",0L));
   String before=o.optString("legacyBefore","");
   TreeMap<String,Long> d=readDayMap(o.optJSONObject("days"));
   TreeMap<String,Long> sd=readDayMap(o.optJSONObject("studyDays"));
   return new Data(leg,sLeg,before,d,sd);
  }
  public static Data mergeData(Data a,Data b){
   if(a==null)return b==null?new Data(0L,0L,"",Collections.emptyMap(),Collections.emptyMap()):b;
   if(b==null)return a;
   if(a.v2 && b.v2){
    TreeMap<String,DeviceLedger> devs=new TreeMap<>(a.devices);
    for(Map.Entry<String,DeviceLedger> e:b.devices.entrySet()){
     String id=e.getKey();
     DeviceLedger lb=e.getValue();
     if(lb==null || lb.isEmpty())continue;
     if(devs.containsKey(id)){
      devs.put(id,DeviceLedger.merge(devs.get(id),lb));
     }else if(devs.size()<MAX_DEVICES || LEGACY_DEVICE.equals(id)){
      devs.put(id,lb);
     }
    }
    DeviceLedger fl=DeviceLedger.merge(a.floor,b.floor);
    return new Data(devs,fl);
   }
   if(!a.v2 && !b.v2){
    DeviceLedger la=new DeviceLedger(a.legacyMs,a.studyLegacyMs,a.legacyBeforeKey,a.days,a.studyDays);
    DeviceLedger lb=new DeviceLedger(b.legacyMs,b.studyLegacyMs,b.legacyBeforeKey,b.days,b.studyDays);
    DeviceLedger m=DeviceLedger.merge(la,lb);
    return new Data(m.legacyMs,m.studyLegacyMs,m.legacyBeforeKey,m.days,m.studyDays);
   }
   // Mixed-version merge (one v2, one legacy v1):
   // - If v2 has no real device slots yet (e.g. fresh install importing a v1 backup/cloud slot), put v1 into "_"
   //   so subsequent listening on this device adds cleanly while a second upgrading device merges "_" via Math.max.
   // - If v2 already has active device slots (e.g. an older v2.14 device echoed aggregated totals back without "devices"),
   //   merge v1 into floor (effective = max(floor, sum(devices))) so it NEVER double-counts!
   Data v2d=a.v2?a:b;
   Data v1d=a.v2?b:a;
   if(v1d.isEmpty())return v2d;
   DeviceLedger v1Ledger=new DeviceLedger(v1d.legacyMs,v1d.studyLegacyMs,v1d.legacyBeforeKey,v1d.days,v1d.studyDays);
   TreeMap<String,DeviceLedger> devs=new TreeMap<>(v2d.devices);
   if(v2d.realDeviceCount()==0){
    DeviceLedger prevLeg=devs.get(LEGACY_DEVICE);
    devs.put(LEGACY_DEVICE,DeviceLedger.merge(prevLeg,v1Ledger));
    return new Data(devs,v2d.floor);
   }
   return new Data(devs,DeviceLedger.merge(v2d.floor,v1Ledger));
  }
 }

 private static final class MutableLedger {
  long legacyMs,studyLegacyMs;
  String legacyBeforeKey="";
  final TreeMap<String,Long> days=new TreeMap<>();
  final TreeMap<String,Long> studyDays=new TreeMap<>();
  MutableLedger(){}
  MutableLedger(DeviceLedger l){
   if(l==null)return;
   legacyMs=l.legacyMs;
   studyLegacyMs=l.studyLegacyMs;
   legacyBeforeKey=l.legacyBeforeKey;
   days.putAll(l.days);
   studyDays.putAll(l.studyDays);
  }
  boolean isEmpty(){
   return legacyMs<=0L && studyLegacyMs<=0L && days.isEmpty() && studyDays.isEmpty();
  }
  DeviceLedger toImmutable(){
   return new DeviceLedger(legacyMs,studyLegacyMs,legacyBeforeKey,days,studyDays);
  }
  void trimOldBuckets(){
   while(days.size()>MAX_STORED_DAYS){
    String oldest=days.firstKey();
    legacyMs=clampTotal(legacyMs+days.remove(oldest));
    if(!days.isEmpty())legacyBeforeKey=maxKey(legacyBeforeKey,days.firstKey());
   }
   while(studyDays.size()>MAX_STORED_DAYS){
    String oldest=studyDays.firstKey();
    studyLegacyMs=clampTotal(studyLegacyMs+studyDays.remove(oldest));
   }
  }
 }

 private final Storage storage;
 private final String localDeviceId;
 private final TreeMap<String,MutableLedger> devices=new TreeMap<>();
 private DeviceLedger floor=DeviceLedger.EMPTY;
 private boolean baselineSynced,dirty;
 private long lastPersistNs;

 public ListeningStats(Storage s){
  this(s,null);
 }

 public ListeningStats(Storage s,String explicitDeviceId){
  storage=s;
  String resolvedId=(validDeviceId(explicitDeviceId) && !LEGACY_DEVICE.equals(explicitDeviceId))?explicitDeviceId:"";
  try{
   String raw=s==null?"":s.read();
   if(raw!=null && !raw.trim().isEmpty()){
    JSONObject o=new JSONObject(raw);
    baselineSynced=o.optBoolean("baselineSynced",false);
    if(resolvedId.isEmpty()){
     String savedId=o.optString("localDeviceId","");
     if(validDeviceId(savedId) && !LEGACY_DEVICE.equals(savedId))resolvedId=savedId;
    }
    if(o.optInt("v",1)>=2 || o.has("devices")){
     Data loaded=Data.fromJson(o);
     for(Map.Entry<String,DeviceLedger> e:loaded.devices.entrySet()){
      devices.put(e.getKey(),new MutableLedger(e.getValue()));
     }
     floor=loaded.floor;
    }else{
     // Seamless one-time local v1 -> v2 upgrade: place shared pre-v2.15 history into "_" slot
     // so two already-synced v2.14 devices upgrading to v2.15 never double-count their shared past.
     DeviceLedger legacy=new DeviceLedger(
      o.optLong("legacyMs",0L),
      o.optLong("studyLegacyMs",0L),
      o.optString("legacyBefore",""),
      readDayMap(o.optJSONObject("days")),
      readDayMap(o.optJSONObject("studyDays"))
     );
     if(!legacy.isEmpty())devices.put(LEGACY_DEVICE,new MutableLedger(legacy));
    }
   }
  }catch(Exception ignored){}
  localDeviceId=resolvedId.isEmpty()?generateDeviceId():resolvedId;
 }

 public String deviceId(){return localDeviceId;}

 private MutableLedger localLedger(){
  MutableLedger l=devices.get(localDeviceId);
  if(l==null){l=new MutableLedger();devices.put(localDeviceId,l);}
  return l;
 }

 /** One-time seamless migration of pre-v2.13 ListeningHistory total millis into this device's legacyMs baseline. */
 public synchronized void migrateBaselineIfNeeded(long historyTotalMillis){
  if(baselineSynced)return;
  baselineSynced=true;
  if(historyTotalMillis>0L && snapshot().legacyMs==0L){
   localLedger().legacyMs=clampTotal(historyTotalMillis);
  }
  persistNow();
 }

 /** Raises legacyMs floor when restoring a pre-v2.13 JSON backup (without listeningStats) onto an empty stats ledger. */
 public synchronized void ensureLegacyFloor(long historyTotalMillis){
  if(historyTotalMillis<=0L)return;
  Data snap=snapshot();
  if(snap.legacyMs<historyTotalMillis && snap.days.isEmpty()){
   MutableLedger leg=devices.get(LEGACY_DEVICE);
   if(leg==null){leg=new MutableLedger();devices.put(LEGACY_DEVICE,leg);}
   leg.legacyMs=Math.max(leg.legacyMs,clampTotal(historyTotalMillis));
   baselineSynced=true;
   persistNow();
  }
 }

 /** Records a real playback delta ending at endWallMs, splitting across local midnight & DST boundaries accurately. */
 public synchronized void record(long deltaMs,long endWallMs,boolean studyActive){
  record(deltaMs,endWallMs,studyActive,TimeZone.getDefault());
 }

 synchronized void record(long deltaMs,long endWallMs,boolean studyActive,TimeZone tz){
  if(deltaMs<=0L || endWallMs<MIN_VALID_WALL_MS)return;
  MutableLedger loc=localLedger();
  long rem=Math.min(deltaMs,MAX_SINGLE_DELTA_MS);
  long segEnd=endWallMs;
  ZoneId zone=(tz==null?TimeZone.getDefault():tz).toZoneId();
  int guard=0;
  while(rem>0L && guard++<4){
   LocalDate day=Instant.ofEpochMilli(segEnd-1L).atZone(zone).toLocalDate();
   String dayKey=day.toString();
   long dayStart=day.atStartOfDay(zone).toInstant().toEpochMilli();
   long availInDay=Math.max(1L,segEnd-dayStart);
   long take=Math.min(rem,availInDay);
   addDayMs(loc.days,dayKey,take);
   if(studyActive)addDayMs(loc.studyDays,dayKey,take);
   rem-=take;
   segEnd-=take;
  }
  loc.trimOldBuckets();
  dirty=true;
  long nowNs=System.nanoTime();
  if(lastPersistNs==0L || nowNs-lastPersistNs>=PERSIST_INTERVAL_NS){
   persistNow();
  }
 }

 /** Flushes any buffered stats changes to disk immediately (called on pause, exit, cloud sync, backup). */
 public synchronized void flush(){
  if(dirty)persistNow();
 }

 public synchronized Data snapshot(){
  TreeMap<String,DeviceLedger> out=new TreeMap<>();
  for(Map.Entry<String,MutableLedger> e:devices.entrySet()){
   if(!e.getValue().isEmpty())out.put(e.getKey(),e.getValue().toImmutable());
  }
  return new Data(out,floor);
 }

 public synchronized void merge(Data incoming){
  if(incoming==null || incoming.isEmpty())return;
  Data merged=Data.mergeData(snapshot(),incoming);
  devices.clear();
  for(Map.Entry<String,DeviceLedger> e:merged.devices.entrySet()){
   if(!e.getValue().isEmpty())devices.put(e.getKey(),new MutableLedger(e.getValue()));
  }
  floor=merged.floor;
  baselineSynced=true;
  persistNow();
 }

 public synchronized Summary summarize(long nowWallMs){
  return summarize(nowWallMs,TimeZone.getDefault());
 }

 synchronized Summary summarize(long nowWallMs,TimeZone tz){
  Data snap=snapshot();
  ZoneId zone=(tz==null?TimeZone.getDefault():tz).toZoneId();
  LocalDate today=Instant.ofEpochMilli(Math.max(MIN_VALID_WALL_MS,nowWallMs)).atZone(zone).toLocalDate();
  String todayKey=today.toString();
  String yearPrefix=String.format(Locale.ROOT,"%04d-",today.getYear());
  String monthPrefix=String.format(Locale.ROOT,"%04d-%02d-",today.getYear(),today.getMonthValue());

  // Monday-to-Sunday natural week window ending today
  int daysSinceMonday=today.getDayOfWeek().getValue()-DayOfWeek.MONDAY.getValue();
  String weekStartKey=today.minusDays(daysSinceMonday).toString();

  long todayMs=snap.days.containsKey(todayKey)?snap.days.get(todayKey):0L;
  long studyTodayMs=snap.studyDays.containsKey(todayKey)?snap.studyDays.get(todayKey):0L;
  long weekMs=0L,monthMs=0L,yearMs=0L,sumDaysMs=0L,sumStudyMs=0L;
  int activeDays=0;
  for(Map.Entry<String,Long> e:snap.days.entrySet()){
   String k=e.getKey();
   long v=e.getValue();
   sumDaysMs=clampTotal(sumDaysMs+v);
   if(v>=60_000L)activeDays++;
   if(k.compareTo(weekStartKey)>=0 && k.compareTo(todayKey)<=0)weekMs=clampTotal(weekMs+v);
   if(k.startsWith(monthPrefix) && k.compareTo(todayKey)<=0)monthMs=clampTotal(monthMs+v);
   if(k.startsWith(yearPrefix) && k.compareTo(todayKey)<=0)yearMs=clampTotal(yearMs+v);
  }
  for(Long v:snap.studyDays.values())sumStudyMs=clampTotal(sumStudyMs+v);

  // Last 7 days (oldest -> today) for bar chart
  String[] dowLabels={"","一","二","三","四","五","六","日"};
  ArrayList<DayBar> bars=new ArrayList<>(7);
  for(int i=6;i>=0;i--){
   LocalDate d=today.minusDays(i);
   String key=d.toString();
   String lbl=(i==0)?"今":dowLabels[d.getDayOfWeek().getValue()];
   long v=snap.days.containsKey(key)?snap.days.get(key):0L;
   bars.add(new DayBar(key,lbl,v));
  }

  return new Summary(
   todayMs,weekMs,monthMs,yearMs,clampTotal(snap.legacyMs+sumDaysMs),sumDaysMs,snap.legacyMs,
   studyTodayMs,clampTotal(snap.studyLegacyMs+sumStudyMs),
   activeDays,snap.deviceCount(),bars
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

 private static void addDayMs(TreeMap<String,Long> map,String key,long add){
  long prev=map.containsKey(key)?map.get(key):0L;
  map.put(key,Math.min(MAX_DAY_MS,prev+add));
 }

 private void persistNow(){
  dirty=false;
  lastPersistNs=System.nanoTime();
  if(storage==null)return;
  try{
   JSONObject o=snapshot().toJson();
   o.put("baselineSynced",baselineSynced);
   o.put("localDeviceId",localDeviceId);
   storage.write(o.toString());
  }catch(JSONException e){
   throw new IllegalStateException(e);
  }
 }

 private static String maxKey(String a,String b){
  String sa=validDayKey(a)?a:"";
  String sb=validDayKey(b)?b:"";
  return sa.compareTo(sb)>=0?sa:sb;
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
