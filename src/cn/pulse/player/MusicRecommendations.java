package cn.pulse.player;
import java.io.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 智能「猜你喜欢」推荐引擎：
 * 1. 基于听满 30 秒记录、我的喜欢与歌单提取歌手口味，并扩展同风格相似歌手探索新歌；
 * 2. 双源并发（B站 + 油管）自动避开已收藏/已听过/不感兴趣与合集教程，开不开 VPN 都能秒出 20+ 首新歌；
 * 3. 无听歌记录的新用户也会自动提供精选华语/欧美/二次元探索种子，开箱即用。
 */
public final class MusicRecommendations {
 public static final class Seed {public final String query,reason;Seed(String q,String r){query=q;reason=r;}}
 public static final class Suggestion {public final PlayerService.Track track;public final String reason;Suggestion(PlayerService.Track t,String r){track=t;reason=r;}}

 private static final String[][] SIMILAR_ARTISTS={
  {"周杰伦","林俊杰","陶喆","王力宏","许嵩","方大同"},
  {"李荣浩","毛不易","薛之谦","陈奕迅","郭顶","林宥嘉"},
  {"许嵩","汪苏泷","林俊杰","胡夏","颜人中"},
  {"justinbieber","The Weeknd","Charlie Puth","Shawn Mendes","Ed Sheeran","Bruno Mars","Post Malone"},
  {"贾斯汀比伯","The Weeknd","Charlie Puth","Shawn Mendes","Ed Sheeran","Bruno Mars"},
  {"洛天依","乐正绫","言和","ilem","银临","初音未来","双笙"},
  {"林俊杰","周杰伦","邓紫棋","陶喆","蔡健雅"},
  {"陈奕迅","李荣浩","林宥嘉","薛之谦","张敬轩"},
  {"邓紫棋","林俊杰","张靓颖","A-Lin","袁娅维"},
  {"薛之谦","李荣浩","毛不易","林宥嘉","许嵩"},
  {"毛不易","李荣浩","郭顶","赵雷","房东的猫"},
  {"万能青年旅店","草东没有派对","回春丹","新裤子","朴树","许巍"},
  {"taylorswift","Ed Sheeran","Ariana Grande","Billie Eilish","Lana Del Rey"},
  {"theweeknd","Justin Bieber","Bruno Mars","Post Malone","Charlie Puth"}
 };

 private static final String[][] STARTER_SEEDS={
  {"周杰伦 经典歌曲 原唱","精选推荐 · 华语流行"},
  {"李荣浩 歌曲 原唱","精选推荐 · 质感人声"},
  {"Justin Bieber official audio","精选推荐 · 欧美 R&B"},
  {"洛天依 热门歌曲","精选推荐 · 灵动女声"},
  {"林俊杰 歌曲 原唱","精选推荐 · 华语金曲"},
  {"The Weeknd official audio","精选推荐 · 流行律动"}
 };

 public static ArrayList<Seed> seeds(List<ListeningHistory.Entry> history,List<PlayerService.Track> favorites){
  LinkedHashMap<String,Seed> out=new LinkedHashMap<>();
  for(ListeningHistory.Entry e:history)addSeed(out,e.track,"常听");
  for(PlayerService.Track t:favorites)addSeed(out,t,"喜欢");
  return new ArrayList<>(out.values());
 }

 /** Expands personal taste with playlists/queue and related similar-vibe artists, with starter seeds when empty. */
 public static ArrayList<Seed> expandedSeeds(List<ListeningHistory.Entry> history,List<PlayerService.Track> favorites,List<PlaylistStore.Playlist> playlists,List<PlayerService.Track> queue){
  LinkedHashMap<String,Seed> direct=new LinkedHashMap<>();
  ArrayList<String> coreArtists=new ArrayList<>();
  for(ListeningHistory.Entry e:history){String a=addSeed(direct,e.track,"常听");if(!a.isEmpty())coreArtists.add(a);}
  for(PlayerService.Track t:favorites){String a=addSeed(direct,t,"喜欢");if(!a.isEmpty())coreArtists.add(a);}
  if(playlists!=null)for(PlaylistStore.Playlist p:playlists)for(PlayerService.Track t:p.tracks){String a=addSeed(direct,t,"歌单");if(!a.isEmpty())coreArtists.add(a);}
  if(queue!=null)for(PlayerService.Track t:queue){String a=addSeed(direct,t,"在听");if(!a.isEmpty())coreArtists.add(a);}

  LinkedHashMap<String,Seed> related=new LinkedHashMap<>();
  for(String artist:coreArtists){
   String norm=SongIdentity.normalized(artist);
   for(String[] group:SIMILAR_ARTISTS){
    if(norm.contains(group[0]) || group[0].contains(norm)){
     for(int i=1;i<group.length;i++){
      String peer=group[i],pk=SongIdentity.normalized(peer);
      if(!direct.containsKey(pk) && !related.containsKey(pk)){
       String q=peer.matches("^[A-Za-z0-9 .'-]+$")?(peer+" official audio"):(peer+" 歌曲 原唱");
       related.put(pk,new Seed(q,"风格相近 · 基于「"+artist+"」发现「"+peer+"」"));
      }
     }
    }
   }
  }

  ArrayList<Seed> dList=new ArrayList<>(direct.values()),rList=new ArrayList<>(related.values()),merged=new ArrayList<>();
  int max=Math.max(dList.size(),rList.size());
  for(int i=0;i<max;i++){
   if(i<dList.size())merged.add(dList.get(i));
   if(i<rList.size())merged.add(rList.get(i));
  }
  if(merged.isEmpty()){
   for(String[] st:STARTER_SEEDS)merged.add(new Seed(st[0],st[1]));
  }
  return merged;
 }

 private static String addSeed(Map<String,Seed> out,PlayerService.Track t,String kind){
  if(t==null)return "";
  String artist=SongIdentity.musicArtist(t);
  String term=artist.isEmpty()?t.title.replaceAll("[【\\[(].*?[】\\])]","").trim():artist;
  if(term.isEmpty() || term.startsWith("B站视频") || term.startsWith("YouTube") || term.equals("网络音频"))return "";
  term=term.substring(0,Math.min(60,term.length()));
  String key=SongIdentity.normalized(term);
  if(key.isEmpty())return "";
  if(!out.containsKey(key)){
   String q=term.matches("^[A-Za-z0-9 .'-]+$")?(term+" audio"):(term+" 歌曲");
   out.put(key,new Seed(q,"因为你"+kind+"「"+term+"」"));
  }
  return term;
 }

 public static ArrayList<Suggestion> local(List<ListeningHistory.Entry> history,List<PlayerService.Track> favorites,List<PlayerService.Track> pool,String current,Set<String> blocked,int batch,long now){
  Map<String,Double> taste=new HashMap<>();Map<String,Long> recent=new HashMap<>();Set<String> liked=new HashSet<>();
  for(ListeningHistory.Entry e:history){String a=SongIdentity.musicArtist(e.track);if(!a.isEmpty())taste.put(a,taste.getOrDefault(a,0.0)+(Math.log1p(e.plays)*3+Math.log1p(e.millis/60000.0))/(1+Math.max(0,now-e.last)/1209600000.0));recent.put(sourceKey(e.track.url),e.last);}
  for(PlayerService.Track t:favorites){liked.add(t.url);String a=SongIdentity.musicArtist(t);if(!a.isEmpty())taste.put(a,taste.getOrDefault(a,0.0)+1);}
  final Map<String,Double> weights=new HashMap<>();LinkedHashMap<String,Suggestion> candidates=new LinkedHashMap<>();
  for(PlayerService.Track t:pool){String key=sourceKey(t.url);if(key.equals(sourceKey(current==null?"":current)) || blocked.contains(key) || candidates.containsKey(key))continue;Long last=recent.get(key);if(last!=null && now-last<86400000L)continue;
   String a=SongIdentity.musicArtist(t);double weight=taste.getOrDefault(a,0.0);if(weight==0 && !liked.contains(t.url))continue;
   String reason=weight>0?"根据你常听 / 喜欢的歌手「"+a+"」":"从你的喜欢中重新发现";weights.put(key,weight+(liked.contains(t.url)?.25:0));candidates.put(key,new Suggestion(t,reason));
  }
  ArrayList<Suggestion> all=new ArrayList<>(candidates.values());all.sort((a,b)->Double.compare(weights.get(sourceKey(b.track.url)),weights.get(sourceKey(a.track.url))));ArrayList<Suggestion> out=new ArrayList<>();if(all.isEmpty())return out;
  int start=(batch*12)%all.size();for(int i=0;i<Math.min(12,all.size());i++)out.add(all.get((start+i)%all.size()));return out;
 }

 static String sourceKey(String value){
  if(value==null)return "";
  java.util.regex.Matcher m=java.util.regex.Pattern.compile("^bili:(BV[0-9A-Za-z]{10})(?:\\?.*)?$").matcher(value);
  return m.matches()?"bili:"+m.group(1):value;
 }

 public static boolean eligible(PlayerService.Track candidate,List<PlayerService.Track> known,Set<String> blocked,List<Suggestion> accepted){
  if(candidate.expectedMs<45000 || candidate.expectedMs>720000 || candidate.title.matches("(?is).*(合集|歌单|串烧|盘点|一小时|小时纯享|教程|教学|reaction|开箱|测评|化妆|鬼畜).*"))return false;
  String key=sourceKey(candidate.url);if(blocked.contains(key))return false;
  for(PlayerService.Track t:known)if(sourceKey(t.url).equals(key) || SongIdentity.possibleDuplicate(candidate,t))return false;
  for(Suggestion s:accepted)if(sourceKey(s.track.url).equals(key) || SongIdentity.possibleDuplicate(candidate,s.track))return false;
  return true;
 }

 static int duration(String s){try{String[] p=s.split(":");if(p.length<2 || p.length>3)return 0;long seconds=0;for(String n:p){int v=Integer.parseInt(n);if(v<0)return 0;seconds=seconds*60+v;}return (int)Math.min(Integer.MAX_VALUE,seconds*1000);}catch(Exception e){return 0;}}

 /** Dual-source concurrent recommendation discovery across up to 4 taste seeds (returns up to 24 diverse tracks). */
 public static ArrayList<Suggestion> fetch(List<Seed> seeds,List<PlayerService.Track> known,Set<String> blocked,int batch,AtomicBoolean canceled)throws Exception{
  ArrayList<Suggestion> out=new ArrayList<>();
  if(seeds==null || seeds.isEmpty())return out;
  int seedCount=Math.min(4,seeds.size());
  int start=(Math.max(0,batch)*seedCount)%seeds.size();
  final ArrayList<List<PlayerService.Track>> buckets=new ArrayList<>();
  final ArrayList<Seed> chosenSeeds=new ArrayList<>();
  final Thread[] workers=new Thread[seedCount];
  final int[] okCount={0};
  final Exception[] lastErr={null};
  final Object lock=new Object();

  for(int n=0;n<seedCount;n++){
   final Seed seed=seeds.get((start+n)%seeds.size());
   chosenSeeds.add(seed);
   final List<PlayerService.Track> bucket=Collections.synchronizedList(new ArrayList<>());
   buckets.add(bucket);
   final int page=1+(Math.max(0,batch)%3);
   workers[n]=new Thread(()->{
    if(canceled.get())return;
    final List<PlayerService.Track> ytRes=Collections.synchronizedList(new ArrayList<>()),biliRes=Collections.synchronizedList(new ArrayList<>());
    Thread tYt=new Thread(()->{try{ytRes.addAll(YtClient.search(seed.query,10,4500));}catch(Exception ignored){}},"pulse-rec-yt");
    Thread tBili=new Thread(()->{try{biliRes.addAll(BiliClient.search(seed.query,page,14,5500));}catch(Exception ex){synchronized(lock){lastErr[0]=ex;}}},"pulse-rec-bili");
    tYt.start();tBili.start();
    try{tYt.join(5500L);}catch(InterruptedException ignored){}
    try{tBili.join(6500L);}catch(InterruptedException ignored){}
    ArrayList<PlayerService.Track> ytSnap,biliSnap;
    synchronized(ytRes){ytSnap=new ArrayList<>(ytRes);}
    synchronized(biliRes){biliSnap=new ArrayList<>(biliRes);}
    int mx=Math.max(ytSnap.size(),biliSnap.size());
    for(int i=0;i<mx;i++){
     if(i<ytSnap.size())bucket.add(ytSnap.get(i));
     if(i<biliSnap.size())bucket.add(biliSnap.get(i));
    }
    if(!bucket.isEmpty()){synchronized(lock){okCount[0]++;}}
   },"pulse-rec-seed-"+n);
   workers[n].start();
  }
  for(Thread w:workers){try{w.join(7500L);}catch(InterruptedException ignored){}}

  ArrayList<ArrayList<PlayerService.Track>> snappedBuckets=new ArrayList<>(seedCount);
  for(List<PlayerService.Track> raw:buckets){
   synchronized(raw){snappedBuckets.add(new ArrayList<>(raw));}
  }

  // Round-robin interleave across seeds so every taste dimension appears right at the top.
  int[] cursors=new int[seedCount];
  int[] taken=new int[seedCount];
  boolean progressed=true;
  while(progressed && out.size()<24 && !canceled.get()){
   progressed=false;
   for(int n=0;n<seedCount && out.size()<24;n++){
    if(taken[n]>=7)continue;
    ArrayList<PlayerService.Track> b=snappedBuckets.get(n);
    while(cursors[n]<b.size()){
     PlayerService.Track cand=b.get(cursors[n]++);
     if(eligible(cand,known,blocked,out)){
      out.add(new Suggestion(cand,chosenSeeds.get(n).reason));
      taken[n]++;progressed=true;break;
     }
    }
   }
  }
  if(okCount[0]==0 && out.isEmpty() && !canceled.get()){
   throw new IOException("暂时无法获取新歌："+(lastErr[0]==null?"请检查网络连接后重试":lastErr[0].getMessage()),lastErr[0]);
  }
  return out;
 }

 /** Scores and ranks search results so clean single songs surface above tutorials/compilations without dropping anything. */
 public static ArrayList<PlayerService.Track> rankSearchTracks(List<PlayerService.Track> input,String query){
  ArrayList<PlayerService.Track> list=new ArrayList<>(input);
  String[] tokens=(query==null?"":query.trim().toLowerCase(Locale.ROOT)).split("\\s+");
  final Map<PlayerService.Track,Integer> scores=new IdentityHashMap<>();
  for(int i=0;i<list.size();i++){
   PlayerService.Track t=list.get(i);
   int s=Math.max(0,60-i); // Preserve natural search relevance tie-breaker
   if(t.expectedMs>=90000 && t.expectedMs<=420000)s+=220;
   else if(t.expectedMs>=45000 && t.expectedMs<=600000)s+=100;
   else if(t.expectedMs>0 && (t.expectedMs<35000 || t.expectedMs>900000))s-=260;
   if(t.title.matches("(?is).*(原唱|official|audio|无损|hi-?res|flac|完整版|歌词|mv).*"))s+=110;
   if(t.title.matches("(?is).*(教程|教学|化妆|穿搭|测评|开箱|reaction|鬼畜|盘点|一小时|合集|串烧).*"))s-=320;
   String hay=(t.title+" "+t.artist).toLowerCase(Locale.ROOT);
   for(String tok:tokens)if(tok.length()>=2 && hay.contains(tok))s+=60;
   scores.put(t,s);
  }
  list.sort((a,b)->Integer.compare(scores.get(b),scores.get(a)));
  return list;
 }
}
