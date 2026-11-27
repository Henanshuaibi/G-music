package cn.pulse.player;
import android.content.*;
import android.net.Uri;
import java.io.*;
import java.net.*;
import java.nio.charset.*;
import java.util.*;
import java.util.regex.*;
import org.json.*;

/**
 * 同步歌词引擎（本地内嵌 + 国内直连网易云双语 + 海外 LRCLIB 双源并行）：
 * - 支持本地 FLAC (VORBIS_COMMENT LYRICS) / MP3 (ID3v2 USLT) 内嵌歌词提取；
 * - 在线自动匹配：并行查询网易云公开词库（不开 VPN 国内直连，且自动合并中英双语翻译）与 LRCLIB 词库，
 *   智能清理 B站/YouTube 杂乱标题（提取《歌名》、剥离 UP主/MV/4K/Hi-Res 标签）并按歌名+歌手+时长精准打分；
 * - 支持弹窗内手动关键词搜索候选列表并一键切换绑定，支持每首歌独立的 ±0.5s 时间轴微调。
 */
public final class LrcLyrics {
 public static final class Line implements Comparable<Line> {
  public final int timeMs;public final String text;
  public Line(int timeMs,String text){this.timeMs=Math.max(0,timeMs);this.text=text==null?"":text;}
  public int compareTo(Line o){return Integer.compare(this.timeMs,o.timeMs);}
 }
 public static final class Candidate {
  public final String title,artist,source,syncedLrc,plainLrc;
  public final int durationMs;public final long neteaseId;
  public Candidate(String title,String artist,int durationMs,String source,String syncedLrc,String plainLrc,long neteaseId){
   this.title=title==null?"":title.trim();this.artist=artist==null?"":artist.trim();
   this.durationMs=Math.max(0,durationMs);this.source=source==null?"":source;
   this.syncedLrc=syncedLrc==null?"":syncedLrc.trim();this.plainLrc=plainLrc==null?"":plainLrc.trim();
   this.neteaseId=neteaseId;
  }
  public String displayLabel(){
   StringBuilder b=new StringBuilder();
   if(!source.isEmpty())b.append("[").append(source).append("] ");
   b.append(title.isEmpty()?"未知曲目":title);
   if(!artist.isEmpty())b.append(" - ").append(artist);
   if(durationMs>0){
    int sec=durationMs/1000;
    b.append(String.format(Locale.US," · %d:%02d",sec/60,sec%60));
   }
   return b.toString();
  }
 }
 public static final class Loaded {
  public final LrcLyrics lyrics;public final String sourceLabel;
  public Loaded(LrcLyrics lyrics,String sourceLabel){this.lyrics=lyrics==null?EMPTY:lyrics;this.sourceLabel=sourceLabel==null?"":sourceLabel;}
 }

 public static final LrcLyrics EMPTY=new LrcLyrics(Collections.emptyList(),false);
 private static final Pattern TAG=Pattern.compile("\\[(\\d{1,3}):(\\d{2})(?:[.:](\\d{1,3}))?\\]");
 private static final Pattern OFFSET=Pattern.compile("(?i)\\[offset:\\s*([+-]?\\d+)\\s*\\]");
 private static final Pattern BOOK_TITLE=Pattern.compile("《([^》]{1,60})》");
 private static final Pattern BRACKETS=Pattern.compile("[【\\[（(][^】\\]）)]{1,45}[】\\]）)]");
 private static final Pattern FEAT_TAIL=Pattern.compile("(?i)\\s+(?:ft\\.?|feat\\.?|featuring)\\b.*$");
 private static final Pattern NOISE_WORDS=Pattern.compile("(?i)(?:\\b(?:official|music\\s*video|lyric\\s*video|lyrics|audio|mv|hd|hq|4k|8k|60fps|hi-?res|flac|wav|mp3|ver\\.?|version|full|remastered|lossless)\\b|动态歌词版?|纯享版?|完整版?|原唱|高清|超清|无损音质?|音质|官方版?|字幕版?|歌词版?|试听|现场版)");
 private static final Pattern BAD_VERSION=Pattern.compile("(?i)(?:伴奏|纯音乐|翻唱|cover|\\bdj\\b|remix|钢琴版|吉他版|八音盒|变速|sped\\s*up|slowed|karaoke|instrumental)");
 private static final String NE_UA="Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36";

 public final List<Line> lines;public final boolean synced;
 private LrcLyrics(List<Line> lines,boolean synced){this.lines=lines;this.synced=synced;}
 public boolean isEmpty(){return lines.isEmpty();}

 public int activeIndex(int positionMs){
  if(lines.isEmpty())return -1;
  if(!synced)return 0;
  int lo=0,hi=lines.size()-1,ans=-1;
  while(lo<=hi){
   int mid=(lo+hi)>>>1;
   if(lines.get(mid).timeMs<=positionMs+120){ans=mid;lo=mid+1;}
   else hi=mid-1;
  }
  return ans;
 }
 public String lineAt(int positionMs){
  int idx=activeIndex(positionMs);
  return idx>=0 && idx<lines.size()?lines.get(idx).text:"";
 }
 public String nextLineAt(int positionMs){
  if(!synced || lines.isEmpty())return "";
  int idx=activeIndex(positionMs);
  int next=idx+1;
  return next>=0 && next<lines.size()?lines.get(next).text:"";
 }

 public static int loadShiftMs(Context c,String trackUrl){
  if(c==null || trackUrl==null)return 0;
  return c.getSharedPreferences("lyrics_shift",0).getInt(trackUrl,0);
 }
 public static int adjustShiftMs(Context c,String trackUrl,int deltaMs){
  if(c==null || trackUrl==null)return 0;
  int next=Math.max(-30000,Math.min(30000,loadShiftMs(c,trackUrl)+deltaMs));
  c.getSharedPreferences("lyrics_shift",0).edit().putInt(trackUrl,next).apply();
  return next;
 }
 public static void resetShiftMs(Context c,String trackUrl){
  if(c==null || trackUrl==null)return;
  c.getSharedPreferences("lyrics_shift",0).edit().remove(trackUrl).apply();
 }

 public static void saveCustom(Context c,String trackUrl,String rawLrc){
  if(c==null || trackUrl==null || trackUrl.isEmpty())return;
  SharedPreferences p=c.getSharedPreferences("lyrics",0);
  if(rawLrc==null || rawLrc.trim().isEmpty())p.edit().remove(trackUrl).apply();
  else p.edit().putString(trackUrl,rawLrc).apply();
 }
 public static String loadCustom(Context c,String trackUrl){
  if(c==null || trackUrl==null)return "";
  return c.getSharedPreferences("lyrics",0).getString(trackUrl,"");
 }
 public static void clearCache(Context c,String trackUrl){
  if(c==null || trackUrl==null || trackUrl.isEmpty())return;
  c.getSharedPreferences("lyrics_cache",0).edit().remove(trackUrl).apply();
 }

 public static LrcLyrics load(Context context,String source){
  if(source==null || source.isEmpty())return EMPTY;
  String custom=loadCustom(context,source);
  if(!custom.trim().isEmpty())return parse(custom);
  String embedded=extractEmbedded(context,source);
  return embedded!=null && !embedded.trim().isEmpty()?parse(embedded):EMPTY;
 }

 /** Extracts {primaryQuery, titleOnly, artistHint} from messy Bilibili/YouTube/local track titles. */
 static String[] extractQueryParts(PlayerService.Track track){
  if(track==null)return new String[]{"","",""};
  String rawTitle=track.title==null?"":track.title.trim();
  String rawArtist=track.artist==null?"":track.artist.trim();
  boolean isBili=rawArtist.startsWith("B站") || (track.url!=null && (track.url.startsWith("bili:") || track.url.startsWith("bili-link:")));
  String cleanArtist="";
  if(!isBili && !rawArtist.isEmpty() && !rawArtist.equals("本地音乐") && !rawArtist.equals("网络直链") && !rawArtist.equals("未知歌手")){
   cleanArtist=rawArtist.replaceFirst("(?i)^YouTube\\s*·\\s*","").replaceFirst("(?i)VEVO$","").replaceFirst("(?i)\\s*-\\s*Topic$","").trim();
  }
  String titleCore="",inferredArtist="";
  Matcher bm=BOOK_TITLE.matcher(rawTitle);
  if(bm.find()){
   titleCore=bm.group(1).trim();
   String before=BRACKETS.matcher(rawTitle.substring(0,bm.start())).replaceAll(" ").trim();
   before=NOISE_WORDS.matcher(before).replaceAll(" ").replaceAll("[\\s\\-–—_|/：:]+"," ").trim();
   if(!before.isEmpty() && before.length()<=24)inferredArtist=before;
  }else{
   String stripped=BRACKETS.matcher(rawTitle).replaceAll(" ");
   stripped=FEAT_TAIL.matcher(stripped).replaceAll("");
   stripped=NOISE_WORDS.matcher(stripped).replaceAll(" ");
   stripped=stripped.replaceAll("\\.(?:mp3|flac|m4a|wav|ogg|aac|opus)$","").replaceAll("[\\s|]+"," ").trim();
   if(stripped.isEmpty())stripped=rawTitle.replaceAll("[【】\\[\\]()（）]"," ").trim();
   String[] parts=stripped.split("\\s+[-–—/]\\s+",2);
   if(parts.length==2 && !parts[0].trim().isEmpty() && !parts[1].trim().isEmpty()){
    inferredArtist=parts[0].trim();
    titleCore=parts[1].trim();
   }else{
    titleCore=stripped;
   }
  }
  titleCore=titleCore.replaceAll("^[\\s\\-–—_|/:：]+|[\\s\\-–—_|/:：]+$","").trim();
  String artist=inferredArtist.isEmpty()?cleanArtist:inferredArtist;
  if(!artist.isEmpty() && SongIdentity.normalized(titleCore).contains(SongIdentity.normalized(artist)))artist="";
  String primary=artist.isEmpty()?titleCore:(titleCore+" "+artist);
  if(primary.length()>64)primary=primary.substring(0,64).trim();
  return new String[]{primary,titleCore,artist};
 }

 public static String cleanSearchQuery(PlayerService.Track track){
  String[] p=extractQueryParts(track);
  return p[0].isEmpty()?(track==null?"":track.title):p[0];
 }

 /** Backwards-compatible helper returning parsed LrcLyrics directly. */
 public static LrcLyrics loadWithOnline(Context context,PlayerService.Track track){
  return loadWithOnline(context,track,false).lyrics;
 }

 /** Loads custom/embedded/cached lyrics first, then races NetEase Cloud (Mainland China direct + bilingual) and LRCLIB in parallel. */
 public static Loaded loadWithOnline(Context context,PlayerService.Track track,boolean forceOnline){
  if(track==null || track.url==null || track.url.isEmpty())return new Loaded(EMPTY,"");
  if(!forceOnline){
   String custom=loadCustom(context,track.url);
   if(!custom.trim().isEmpty()){
    LrcLyrics c=parse(custom);
    if(!c.isEmpty())return new Loaded(c,"已绑定歌词");
   }
   String embedded=extractEmbedded(context,track.url);
   if(embedded!=null && !embedded.trim().isEmpty()){
    LrcLyrics e=parse(embedded);
    if(!e.isEmpty())return new Loaded(e,"本地内嵌歌词");
   }
   if(context!=null){
    String cached=context.getSharedPreferences("lyrics_cache",0).getString(track.url,"");
    if(!cached.trim().isEmpty()){
     LrcLyrics cc=parse(cached);
     if(!cc.isEmpty())return new Loaded(cc,"已缓存同步歌词");
    }
   }
  }
  if(track.title.startsWith("B站视频") || track.title.startsWith("YouTube 视频") || track.title.startsWith("B站分享"))return new Loaded(EMPTY,"");
  String[] qp=extractQueryParts(track);
  String primary=qp[0],titleOnly=qp[1],artistHint=qp[2];
  if(primary.length()<2 && titleOnly.length()<2)return new Loaded(EMPTY,"");

  List<Candidate> cands=searchOnlineCandidatesInternal(primary,titleOnly,artistHint,track.expectedMs,track.title);
  if(cands.isEmpty() && !titleOnly.isEmpty() && !titleOnly.equals(primary)){
   cands=searchOnlineCandidatesInternal(titleOnly,titleOnly,artistHint,track.expectedMs,track.title);
  }
  if(cands.isEmpty())return new Loaded(EMPTY,"");

  String plainFallback=null,plainSource="";
  int tried=0;
  for(Candidate cand:cands){
   if(tried>=4)break;
   tried++;
   String raw=fetchCandidateLrc(cand);
   if(raw==null || raw.trim().isEmpty())continue;
   String simp=SongIdentity.simple(raw);
   LrcLyrics parsed=parse(simp);
   if(parsed.isEmpty())continue;
   if(parsed.synced){
    cacheLyric(context,track.url,simp);
    String srcLabel="网易云".equals(cand.source)?"网易云同步歌词":("LRCLIB".equals(cand.source)?"LRCLIB 同步歌词":"在线同步歌词");
    return new Loaded(parsed,srcLabel);
   }else if(plainFallback==null){
    plainFallback=simp;plainSource=cand.source+" 文本歌词";
   }
  }
  if(plainFallback!=null){
   cacheLyric(context,track.url,plainFallback);
   return new Loaded(parse(plainFallback),plainSource);
  }
  return new Loaded(EMPTY,"");
 }

 private static void cacheLyric(Context context,String trackUrl,String raw){
  if(context==null || trackUrl==null || raw==null || raw.trim().isEmpty())return;
  SharedPreferences cp=context.getSharedPreferences("lyrics_cache",0);
  if(cp.getAll().size()>250)cp.edit().clear().apply();
  cp.edit().putString(trackUrl,raw).apply();
 }

 /** Interactive manual search across NetEase Cloud (China direct) + LRCLIB in parallel. */
 public static ArrayList<Candidate> searchOnlineCandidates(String query,int expectedMs){
  String q=query==null?"":query.trim();
  if(q.isEmpty())return new ArrayList<>();
  return searchOnlineCandidatesInternal(q,q,"",expectedMs,q);
 }

 private static ArrayList<Candidate> searchOnlineCandidatesInternal(final String query,String wantTitle,String wantArtist,int expectedMs,String origRawTitle){
  final List<Candidate> neList=Collections.synchronizedList(new ArrayList<>());
  final List<Candidate> lrcList=Collections.synchronizedList(new ArrayList<>());
  Thread tNe=new Thread(()->{
   try{neList.addAll(searchNeteaseCandidates(query));}catch(Exception ignored){}
  },"pulse-lrc-ne");
  Thread tLrc=new Thread(()->{
   try{lrcList.addAll(searchLrclibCandidates(query));}catch(Exception ignored){}
  },"pulse-lrc-lrclib");
  tNe.start();tLrc.start();
  try{tNe.join(4800L);}catch(InterruptedException ignored){}
  try{tLrc.join(4800L);}catch(InterruptedException ignored){}

  ArrayList<Candidate> merged=new ArrayList<>(neList.size()+lrcList.size());
  merged.addAll(neList);
  merged.addAll(lrcList);
  final String normTitle=SongIdentity.normalized(wantTitle);
  final String normArtist=SongIdentity.normalized(wantArtist);
  final boolean origAllowsBad=BAD_VERSION.matcher(origRawTitle==null?"":origRawTitle).find();
  Collections.sort(merged,(a,b)->Integer.compare(
   scoreCandidate(b,normTitle,normArtist,expectedMs,origAllowsBad),
   scoreCandidate(a,normTitle,normArtist,expectedMs,origAllowsBad)
  ));
  ArrayList<Candidate> dedup=new ArrayList<>();
  Set<String> seen=new HashSet<>();
  for(Candidate c:merged){
   String key=c.source+"|"+SongIdentity.normalized(c.title)+"|"+SongIdentity.normalized(c.artist)+"|"+(c.durationMs/5000);
   if(seen.add(key))dedup.add(c);
   if(dedup.size()>=16)break;
  }
  return dedup;
 }

 static int scoreCandidate(Candidate c,String normWantTitle,String normWantArtist,int expectedMs,boolean origAllowsBad){
  int s=0;
  String nt=SongIdentity.normalized(c.title),na=SongIdentity.normalized(c.artist);
  if(!normWantTitle.isEmpty()){
   if(nt.equals(normWantTitle))s+=1200;
   else if(nt.contains(normWantTitle) || normWantTitle.contains(nt))s+=600;
   else{
    int overlap=0;
    for(int i=0;i<normWantTitle.length();i++)if(nt.indexOf(normWantTitle.charAt(i))>=0)overlap++;
    if(overlap*2>=normWantTitle.length())s+=200;
    else s-=250;
   }
  }
  if(!normWantArtist.isEmpty() && !na.isEmpty()){
   if(na.contains(normWantArtist) || normWantArtist.contains(na))s+=350;
  }
  if(expectedMs>10000 && c.durationMs>10000){
   int diffSec=Math.abs(c.durationMs-expectedMs)/1000;
   if(diffSec<=4)s+=320;
   else if(diffSec<=12)s+=180;
   else if(diffSec<=30)s+=40;
   else if(diffSec>60)s-=260;
  }
  if(!origAllowsBad && BAD_VERSION.matcher(c.title+" "+c.artist).find())s-=380;
  if(!c.syncedLrc.isEmpty())s+=140;
  else if(c.neteaseId>0)s+=110;
  return s;
 }

 /** Fetches the actual raw LRC string for a chosen Candidate (merges original + Chinese translation for NetEase). */
 public static String fetchCandidateLrc(Candidate c){
  if(c==null)return null;
  if(!c.syncedLrc.isEmpty())return c.syncedLrc;
  if(c.neteaseId>0){
   String ne=fetchNeteaseLyricById(c.neteaseId);
   if(ne!=null && !ne.trim().isEmpty())return ne;
  }
  return c.plainLrc.isEmpty()?null:c.plainLrc;
 }

 private static List<Candidate> searchNeteaseCandidates(String query){
  try{
   String url="https://music.163.com/api/search/get/web?s="+URLEncoder.encode(query,"UTF-8")+"&type=1&limit=10";
   String body=httpGetRetry(url,"https://music.163.com/",NE_UA,3500,4200,2);
   return parseNeteaseSearchJson(body);
  }catch(Exception ignored){return Collections.emptyList();}
 }

 static List<Candidate> parseNeteaseSearchJson(String json){
  ArrayList<Candidate> out=new ArrayList<>();
  if(json==null || json.trim().isEmpty())return out;
  try{
   JSONObject root=new JSONObject(json);
   JSONObject res=root.optJSONObject("result");
   JSONArray songs=res==null?null:res.optJSONArray("songs");
   if(songs==null)return out;
   for(int i=0;i<songs.length();i++){
    JSONObject o=songs.optJSONObject(i);if(o==null)continue;
    long id=o.optLong("id",0L);
    String name=o.optString("name","").trim();
    if(id<=0 || name.isEmpty())continue;
    int dur=Math.max(0,o.optInt("duration",0));
    StringBuilder art=new StringBuilder();
    JSONArray arts=o.optJSONArray("artists");
    if(arts!=null){
     for(int j=0;j<arts.length();j++){
      JSONObject a=arts.optJSONObject(j);
      String an=a==null?"":a.optString("name","").trim();
      if(!an.isEmpty()){if(art.length()>0)art.append("/");art.append(an);}
     }
    }
    out.add(new Candidate(name,art.toString(),dur,"网易云","","",id));
   }
  }catch(Exception ignored){}
  return out;
 }

 private static String fetchNeteaseLyricById(long songId){
  if(songId<=0)return null;
  try{
   String url="https://music.163.com/api/song/lyric?id="+songId+"&lv=1&tv=1";
   String body=httpGetRetry(url,"https://music.163.com/",NE_UA,3500,4500,2);
   return parseNeteaseLyricJson(body);
  }catch(Exception ignored){return null;}
 }

 static String parseNeteaseLyricJson(String json){
  if(json==null || json.trim().isEmpty())return null;
  try{
   JSONObject root=new JSONObject(json);
   JSONObject lrcObj=root.optJSONObject("lrc");
   JSONObject tlrcObj=root.optJSONObject("tlyric");
   String lrc=lrcObj==null?"":lrcObj.optString("lyric","").trim();
   String tlrc=tlrcObj==null?"":tlrcObj.optString("lyric","").trim();
   if(lrc.isEmpty())return null;
   if(lrc.contains("纯音乐，请欣赏") && lrc.split("\n").length<=3)return null;
   if(!tlrc.isEmpty() && TAG.matcher(lrc).find() && TAG.matcher(tlrc).find()){
    return lrc+"\n"+tlrc;
   }
   return lrc;
  }catch(Exception ignored){return null;}
 }

 private static List<Candidate> searchLrclibCandidates(String query){
  try{
   String url="https://lrclib.net/api/search?q="+URLEncoder.encode(query,"UTF-8");
   String body=httpGetRetry(url,null,"G-music/0.40 (Android)",3200,4200,1);
   return parseLrclibCandidates(body);
  }catch(Exception ignored){return Collections.emptyList();}
 }

 static List<Candidate> parseLrclibCandidates(String json){
  ArrayList<Candidate> out=new ArrayList<>();
  if(json==null || json.trim().isEmpty())return out;
  try{
   JSONArray arr=new JSONArray(json);
   for(int i=0;i<arr.length();i++){
    JSONObject o=arr.optJSONObject(i);if(o==null)continue;
    String synced=o.optString("syncedLyrics","").trim();
    String plain=o.optString("plainLyrics","").trim();
    if(synced.isEmpty() && plain.isEmpty())continue;
    String title=o.optString("trackName",o.optString("name","")).trim();
    String artist=o.optString("artistName","").trim();
    int dur=(int)Math.round(Math.max(0.0,o.optDouble("duration",0.0))*1000.0);
    out.add(new Candidate(title,artist,dur,"LRCLIB",synced,plain,0L));
   }
  }catch(Exception ignored){}
  return out;
 }

 static String parseLrclibJson(String json,int expectedMs){
  if(json==null || json.trim().isEmpty())return null;
  try{
   JSONArray arr=new JSONArray(json);
   String bestSynced=null,bestPlain=null;int bestDiff=Integer.MAX_VALUE;
   int wantSec=expectedMs>0?expectedMs/1000:0;
   for(int i=0;i<arr.length();i++){
    JSONObject o=arr.optJSONObject(i);if(o==null)continue;
    String synced=o.optString("syncedLyrics","").trim();
    String plain=o.optString("plainLyrics","").trim();
    double dur=o.optDouble("duration",0.0);
    if(!synced.isEmpty()){
     int diff=(wantSec>0 && dur>10.0 && dur<1200.0)?Math.abs((int)Math.round(dur)-wantSec):1000+i;
     if(diff<bestDiff){bestDiff=diff;bestSynced=synced;}
    }else if(bestPlain==null && !plain.isEmpty()){
     bestPlain=plain;
    }
   }
   return bestSynced!=null?bestSynced:bestPlain;
  }catch(Exception e){return null;}
 }

 private static String httpGetRetry(String url,String referer,String ua,int connMs,int readMs,int maxAttempts)throws IOException{
  IOException last=null;
  for(int attempt=0;attempt<maxAttempts;attempt++){
   HttpURLConnection c=null;
   try{
    c=(HttpURLConnection)new URL(url).openConnection();
    c.setConnectTimeout(connMs);c.setReadTimeout(readMs);
    c.setRequestProperty("User-Agent",ua);
    c.setRequestProperty("Accept","application/json, */*;q=0.8");
    c.setRequestProperty("Accept-Encoding","identity");
    c.setRequestProperty("Connection","close");
    if(referer!=null)c.setRequestProperty("Referer",referer);
    int code=c.getResponseCode();
    if(code!=200)throw new IOException("HTTP "+code);
    ByteArrayOutputStream out=new ByteArrayOutputStream();
    try(InputStream in=c.getInputStream()){
     byte[] buf=new byte[4096];int n;
     while((n=in.read(buf))!=-1){out.write(buf,0,n);if(out.size()>512*1024)break;}
    }
    return out.toString("UTF-8");
   }catch(IOException e){
    last=e;
    if(attempt+1<maxAttempts)try{Thread.sleep(150L);}catch(InterruptedException ie){Thread.currentThread().interrupt();throw e;}
   }finally{if(c!=null)c.disconnect();}
  }
  throw last!=null?last:new IOException("HTTP request failed");
 }

 public static LrcLyrics parse(String raw){
  if(raw==null || raw.trim().isEmpty())return EMPTY;
  String normalized=raw.replace("\r\n","\n").replace('\r','\n');
  int offsetMs=0;
  Matcher om=OFFSET.matcher(normalized);
  if(om.find())try{offsetMs=Integer.parseInt(om.group(1));}catch(NumberFormatException ignored){}
  ArrayList<Line> timed=new ArrayList<>();
  ArrayList<String> plain=new ArrayList<>();
  for(String row:normalized.split("\n")){
   String s=row.trim();if(s.isEmpty())continue;
   Matcher m=TAG.matcher(s);
   ArrayList<Integer> stamps=new ArrayList<>();
   int lastEnd=0;
   while(m.find()){
    int min=Integer.parseInt(m.group(1)),sec=Integer.parseInt(m.group(2));
    String frac=m.group(3);int ms=0;
    if(frac!=null){ms=Integer.parseInt(frac);if(frac.length()==1)ms*=100;else if(frac.length()==2)ms*=10;}
    stamps.add(Math.max(0,min*60000+sec*1000+ms-offsetMs));
    lastEnd=m.end();
   }
   if(!stamps.isEmpty()){
    String body=s.substring(lastEnd).trim();
    for(int t:stamps)if(!body.isEmpty())timed.add(new Line(t,body));
   }else if(!s.startsWith("[") || !s.endsWith("]")){
    plain.add(s);
   }
  }
  if(!timed.isEmpty()){
   Collections.sort(timed);
   ArrayList<Line> merged=new ArrayList<>(timed.size());
   for(Line cur:timed){
    if(!merged.isEmpty() && Math.abs(merged.get(merged.size()-1).timeMs-cur.timeMs)<=20){
     Line prev=merged.get(merged.size()-1);
     if(!prev.text.equals(cur.text))merged.set(merged.size()-1,new Line(prev.timeMs,prev.text+"\n"+cur.text));
    }else merged.add(cur);
   }
   return new LrcLyrics(merged,true);
  }
  if(!plain.isEmpty()){
   ArrayList<Line> unsynced=new ArrayList<>(plain.size());
   for(String p:plain)unsynced.add(new Line(0,p));
   return new LrcLyrics(unsynced,false);
  }
  return EMPTY;
 }

 static String extractEmbedded(Context context,String source){
  if(source==null || source.startsWith("https://") || source.startsWith("http://") || source.startsWith("bili:") || source.startsWith("bili-link:") || source.startsWith("yt:"))return null;
  try(InputStream in=source.startsWith("content:")?(context!=null?context.getContentResolver().openInputStream(Uri.parse(source)):null):new FileInputStream(source)){
   if(in==null)return null;
   byte[] head=new byte[10];
   if(readFully(in,head,0,4)<4)return null;
   if(head[0]=='f' && head[1]=='L' && head[2]=='a' && head[3]=='C')return readFlacVorbisLyrics(in);
   if(head[0]=='I' && head[1]=='D' && head[2]=='3'){
    if(readFully(in,head,4,6)<6)return null;
    int ver=head[3]&255;
    int tagSize=((head[6]&0x7f)<<21)|((head[7]&0x7f)<<14)|((head[8]&0x7f)<<7)|(head[9]&0x7f);
    String id3Lyrics=readId3Lyrics(in,ver,tagSize);
    if(id3Lyrics!=null && !id3Lyrics.trim().isEmpty())return id3Lyrics;
    byte[] magic=new byte[4];
    if(readFully(in,magic,0,4)==4 && magic[0]=='f' && magic[1]=='L' && magic[2]=='a' && magic[3]=='C')return readFlacVorbisLyrics(in);
   }
  }catch(Exception ignored){}
  return null;
 }

 private static String readFlacVorbisLyrics(InputStream in)throws IOException{
  byte[] bh=new byte[4];
  for(int guard=0;guard<64;guard++){
   if(readFully(in,bh,0,4)<4)return null;
   boolean last=(bh[0]&0x80)!=0;int type=bh[0]&0x7f;
   int len=((bh[1]&255)<<16)|((bh[2]&255)<<8)|(bh[3]&255);
   if(type==4 && len>8 && len<=2*1024*1024){
    byte[] block=new byte[len];if(readFully(in,block,0,len)<len)return null;
    String found=parseVorbisComments(block);
    if(found!=null)return found;
   }else{
    skipFully(in,len);
   }
   if(last)break;
  }
  return null;
 }

 static String parseVorbisComments(byte[] b){
  if(b==null || b.length<8)return null;
  int vlen=i32le(b,0);if(vlen<0 || 4L+vlen+4>b.length)return null;
  int pos=4+vlen,count=i32le(b,pos);pos+=4;
  if(count<0 || count>4096)return null;
  String fallback=null;
  for(int i=0;i<count && pos+4<=b.length;i++){
   int clen=i32le(b,pos);pos+=4;
   if(clen<0 || pos+clen>b.length)break;
   String entry=new String(b,pos,clen,StandardCharsets.UTF_8);pos+=clen;
   int eq=entry.indexOf('=');
   if(eq>0){
    String key=entry.substring(0,eq).trim().toUpperCase(Locale.ROOT);
    String val=entry.substring(eq+1).trim();
    if(!val.isEmpty()){
     if("LYRICS".equals(key))return val;
     if("UNSYNCEDLYRICS".equals(key) || "LYRIC".equals(key))fallback=val;
    }
   }
  }
  return fallback;
 }

 private static String readId3Lyrics(InputStream in,int ver,int tagSize)throws IOException{
  int rem=Math.min(tagSize,8*1024*1024);
  byte[] fh=new byte[10];String found=null;
  while(rem>=10){
   if(readFully(in,fh,0,10)<10)return found;
   rem-=10;
   if(fh[0]==0 && fh[1]==0 && fh[2]==0 && fh[3]==0){skipFully(in,rem);return found;}
   int fsize=ver==4?(((fh[4]&0x7f)<<21)|((fh[5]&0x7f)<<14)|((fh[6]&0x7f)<<7)|(fh[7]&0x7f)):(((fh[4]&255)<<24)|((fh[5]&255)<<16)|((fh[6]&255)<<8)|(fh[7]&255));
   if(fsize<=0 || fsize>rem){skipFully(in,rem);return found;}
   String id=new String(fh,0,4,StandardCharsets.ISO_8859_1);
   if(("USLT".equals(id) || "TXXX".equals(id)) && fsize<=512*1024){
    byte[] body=new byte[fsize];if(readFully(in,body,0,fsize)<fsize)return found;
    rem-=fsize;
    String decoded="USLT".equals(id)?decodeUslt(body):decodeTxxxLyrics(body);
    if(decoded!=null && !decoded.trim().isEmpty() && found==null)found=decoded;
   }else{
    skipFully(in,fsize);rem-=fsize;
   }
  }
  if(rem>0)skipFully(in,rem);
  return found;
 }

 private static String decodeUslt(byte[] b){
  if(b.length<5)return null;
  int enc=b[0]&255,p=4;
  if(enc==1 || enc==2){while(p+1<b.length && !(b[p]==0 && b[p+1]==0))p+=2;p+=2;}
  else{while(p<b.length && b[p]!=0)p++;p++;}
  return p<b.length?decodeId3Text(b,p,b.length-p,enc):null;
 }
 private static String decodeTxxxLyrics(byte[] b){
  if(b.length<4)return null;
  int enc=b[0]&255,p=1,descEnd=p;
  if(enc==1 || enc==2){while(descEnd+1<b.length && !(b[descEnd]==0 && b[descEnd+1]==0))descEnd+=2;}
  else{while(descEnd<b.length && b[descEnd]!=0)descEnd++;}
  String desc=decodeId3Text(b,p,descEnd-p,enc);
  int valStart=descEnd+(enc==1||enc==2?2:1);
  if(desc!=null && desc.toUpperCase(Locale.ROOT).contains("LYRIC") && valStart<b.length)return decodeId3Text(b,valStart,b.length-valStart,enc);
  return null;
 }
 private static String decodeId3Text(byte[] b,int off,int len,int enc){
  if(len<=0 || off+len>b.length)return "";
  try{
   if(enc==3)return new String(b,off,len,StandardCharsets.UTF_8);
   if(enc==1)return new String(b,off,len,StandardCharsets.UTF_16);
   if(enc==2)return new String(b,off,len,StandardCharsets.UTF_16BE);
   return new String(b,off,len,Charset.forName("GBK"));
  }catch(Exception e){return new String(b,off,len,StandardCharsets.UTF_8);}
 }

 private static int i32le(byte[] b,int p){return (b[p]&255)|((b[p+1]&255)<<8)|((b[p+2]&255)<<16)|((b[p+3]&255)<<24);}
 private static int readFully(InputStream in,byte[] buf,int off,int len)throws IOException{int total=0;while(total<len){int r=in.read(buf,off+total,len-total);if(r<=0)break;total+=r;}return total;}
 private static void skipFully(InputStream in,long bytes)throws IOException{long rem=bytes;while(rem>0){long s=in.skip(rem);if(s<=0){if(in.read()<0)return;s=1;}rem-=s;}}
}
