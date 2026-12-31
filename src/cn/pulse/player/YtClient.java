package cn.pulse.player;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.*;
import org.json.*;

/**
 * 原生 YouTube 音频搜索与直链解析引擎（Innertube WEB 搜索 + 2026 多客户端防 403 容灾接力）：
 * - 优先使用免 PO Token、全流不撞 1 MiB 403 墙的 VISIONOS (1.02/1.03/1.01)，自动容灾至 ANDROID/IOS (params=2AMB)；
 * - 播放中途遇 403 或节点波动时自动轮换下一个健康客户端并尽量锁定相同 itag，避免超长音频 1 分钟断连；
 * - 遇到未开 VPN / 无网络或受限视频时快速失败，交由 PlayerService 自动无感回退到 B站同曲音源。
 */
public final class YtClient {
 public static final String VISIONOS_UA="Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15";
 public static final String ANDROID_UA="com.google.android.youtube/20.10.38 (Linux; U; Android 15; en_US; Pixel 9 Build/AP4A.250205.002) gzip";
 public static final String IOS_UA="com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_1 like Mac OS X;)";
 private static final String WEB_UA="Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";
 private static final Pattern ID_RE=Pattern.compile("^(?:yt:)?([0-9A-Za-z_-]{11})$");
 private static final Pattern URL_ID_RE=Pattern.compile("(?:youtu\\.be/|youtube\\.com/(?:watch\\?(?:[^#\\s]*&)?v=|shorts/|embed/|live/))([0-9A-Za-z_-]{11})");
 private static final Pattern ITAG_RE=Pattern.compile("(?:[?&])itag=(\\d+)");
 private static final String CPN_CHARS="ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_";
 private static final long CLIENT_COOLDOWN_MS=10L*60_000L;

 static final class ClientProfile {
  final String name,version,clientId,ua,deviceMake,deviceModel,osName,osVersion,params;
  final int androidSdk;
  ClientProfile(String name,String version,String clientId,String ua,String deviceMake,String deviceModel,String osName,String osVersion,int androidSdk,String params){
   this.name=name;this.version=version;this.clientId=clientId;this.ua=ua;
   this.deviceMake=deviceMake;this.deviceModel=deviceModel;this.osName=osName;this.osVersion=osVersion;
   this.androidSdk=androidSdk;this.params=params==null?"":params;
  }
 }

 static final ClientProfile[] PLAYBACK_CLIENTS={
  new ClientProfile("VISIONOS","1.02","101",VISIONOS_UA,"Apple","RealityDevice17,1","visionOS","26.5.23O471",0,""),
  new ClientProfile("VISIONOS","1.03","101",VISIONOS_UA,"Apple","RealityDevice17,1","visionOS","26.5.23O471",0,""),
  new ClientProfile("VISIONOS","1.01","101",VISIONOS_UA,"Apple","RealityDevice17,1","visionOS","26.5.23O471",0,""),
  new ClientProfile("ANDROID","20.10.38","3",ANDROID_UA,"Google","Pixel 9","Android","15",35,"2AMB"),
  new ClientProfile("IOS","20.10.4","5",IOS_UA,"Apple","iPhone16,2","iPhone","18.3.1.22D72",0,"2AMB")
 };

 private static final Object CLIENT_LOCK=new Object();
 private static int activeClientIdx=0;
 private static final long[] clientCooldownUntil=new long[PLAYBACK_CLIENTS.length];

 private YtClient(){}

 public static final class Result {
  public final String videoId,title,author,media,mime;
  public final int expectedMs,bitrateKbps,itag,clientIndex;
  public final Map<String,String> headers;
  Result(String id,String t,String a,String m,String mi,int ms){this(id,t,a,m,mi,ms,0,0,0,VISIONOS_UA);}
  Result(String id,String t,String a,String m,String mi,int ms,int kbps){this(id,t,a,m,mi,ms,kbps,0,0,VISIONOS_UA);}
  Result(String id,String t,String a,String m,String mi,int ms,int kbps,int itag,int clientIndex,String ua){
   this.videoId=id;this.title=t;this.author=a;this.media=m;this.mime=mi;
   this.expectedMs=ms;this.bitrateKbps=Math.max(0,kbps);this.itag=Math.max(0,itag);this.clientIndex=clientIndex;
   Map<String,String> h=new HashMap<>();
   h.put("User-Agent",(ua==null || ua.isEmpty())?VISIONOS_UA:ua);
   h.put("Accept","*/*");
   this.headers=Collections.unmodifiableMap(h);
  }
 }

 public static String extractVideoId(String raw){
  if(raw==null)return null;
  String s=raw.trim();
  Matcher direct=ID_RE.matcher(s);
  if(direct.matches())return direct.group(1);
  Matcher url=URL_ID_RE.matcher(s);
  if(url.find())return url.group(1);
  return null;
 }

 public static int extractItagParam(String url){
  if(url==null || url.isEmpty())return 0;
  Matcher m=ITAG_RE.matcher(url);
  if(m.find()){try{return Integer.parseInt(m.group(1));}catch(NumberFormatException ignored){}}
  return 0;
 }

 /** Marks the currently preferred Innertube playback client degraded (e.g. after a mid-stream HTTP 403) and advances to the next healthy client. */
 public static int markActiveClientDegraded(){
  synchronized(CLIENT_LOCK){
   int prev=activeClientIdx;
   clientCooldownUntil[prev]=System.currentTimeMillis()+CLIENT_COOLDOWN_MS;
   activeClientIdx=(prev+1)%PLAYBACK_CLIENTS.length;
   return activeClientIdx;
  }
 }

 static void resetClientHealthForTest(){
  synchronized(CLIENT_LOCK){
   activeClientIdx=0;
   Arrays.fill(clientCooldownUntil,0L);
  }
 }

 static int[] clientAttemptOrder(boolean rotateCurrent){
  int n=PLAYBACK_CLIENTS.length;
  long now=System.currentTimeMillis();
  int start;
  synchronized(CLIENT_LOCK){
   if(rotateCurrent){
    clientCooldownUntil[activeClientIdx]=now+CLIENT_COOLDOWN_MS;
    activeClientIdx=(activeClientIdx+1)%n;
   }
   start=activeClientIdx;
  }
  int[] order=new int[n];
  int pos=0;
  // First pass: non-cooled-down clients starting from activeClientIdx
  for(int i=0;i<n;i++){
   int idx=(start+i)%n;
   if(clientCooldownUntil[idx]<=now)order[pos++]=idx;
  }
  // Second pass: cooled-down clients as last resort
  for(int i=0;i<n;i++){
   int idx=(start+i)%n;
   if(clientCooldownUntil[idx]>now)order[pos++]=idx;
  }
  return order;
 }

 private static String generateCpn(){
  java.util.Random r=new java.util.Random();
  char[] buf=new char[16];
  for(int i=0;i<buf.length;i++)buf[i]=CPN_CHARS.charAt(r.nextInt(CPN_CHARS.length()));
  return new String(buf);
 }

 static JSONObject buildPlayerRequestBody(String vid,ClientProfile cp,String cpn)throws JSONException{
  JSONObject client=new JSONObject()
   .put("clientName",cp.name).put("clientVersion",cp.version)
   .put("deviceMake",cp.deviceMake).put("deviceModel",cp.deviceModel)
   .put("osName",cp.osName).put("osVersion",cp.osVersion)
   .put("hl","zh-CN").put("gl","US");
  if(cp.androidSdk>0)client.put("androidSdkVersion",cp.androidSdk);
  JSONObject body=new JSONObject()
   .put("context",new JSONObject().put("client",client))
   .put("videoId",vid).put("cpn",cpn).put("contentCheckOk",true).put("racyCheckOk",true);
  if(!cp.params.isEmpty())body.put("params",cp.params);
  return body;
 }

 public static final class SearchPage {
  public final ArrayList<PlayerService.Track> tracks;
  public final String continuationToken;
  SearchPage(ArrayList<PlayerService.Track> tracks,String token){this.tracks=tracks;this.continuationToken=token==null?"":token;}
 }

 public static ArrayList<PlayerService.Track> search(String query,int limit,int timeoutMs)throws Exception{
  return searchPage(query,null,limit,timeoutMs).tracks;
 }

 /** Searches YouTube or fetches the next paginated page when continuationToken is non-empty. */
 public static SearchPage searchPage(String query,String continuationToken,int limit,int timeoutMs)throws Exception{
  JSONObject body=new JSONObject()
   .put("context",new JSONObject().put("client",new JSONObject()
    .put("clientName","WEB").put("clientVersion","2.20250501.00.00").put("hl","zh-CN").put("gl","US")));
  if(continuationToken!=null && !continuationToken.trim().isEmpty()){
   body.put("continuation",continuationToken.trim());
  }else{
   String q=query==null?"":query.trim();
   if(q.isEmpty())return new SearchPage(new ArrayList<>(),"");
   body.put("query",q);
  }
  String raw=postJson("https://www.youtube.com/youtubei/v1/search?prettyPrint=false",body.toString(),WEB_UA,null,timeoutMs,timeoutMs+2500);
  return parseSearchPageJson(raw,limit);
 }

 static ArrayList<PlayerService.Track> parseSearchJson(String raw,int limit)throws Exception{
  return parseSearchPageJson(raw,limit).tracks;
 }

 static SearchPage parseSearchPageJson(String raw,int limit)throws Exception{
  ArrayList<PlayerService.Track> out=new ArrayList<>();
  Set<String> seen=new HashSet<>();
  String[] token={""};
  JSONObject root=new JSONObject(raw);
  collectVideoRenderers(root,out,seen,Math.max(1,limit),token);
  return new SearchPage(out,token[0]);
 }

 private static void collectVideoRenderers(Object node,ArrayList<PlayerService.Track> out,Set<String> seen,int limit,String[] tokenHolder){
  if(node==null)return;
  if(node instanceof JSONObject){
   JSONObject o=(JSONObject)node;
   if(tokenHolder[0].isEmpty() && o.has("continuationCommand")){
    JSONObject cc=o.optJSONObject("continuationCommand");
    if(cc!=null){String tk=cc.optString("token","");if(!tk.isEmpty())tokenHolder[0]=tk;}
   }
   if(o.has("videoRenderer")){
    if(out.size()<limit){
     JSONObject v=o.optJSONObject("videoRenderer");
     if(v!=null){
      String id=v.optString("videoId","");
      String len=readText(v.optJSONObject("lengthText"));
      int durMs=parseDurationMs(len);
      if(id.matches("[0-9A-Za-z_-]{11}") && durMs>0 && seen.add(id)){
       String title=readText(v.optJSONObject("title"));
       String author=readText(v.optJSONObject("ownerText"));
       if(author.isEmpty())author=readText(v.optJSONObject("longBylineText"));
       if(title.isEmpty())title="YouTube 歌曲";
       out.add(new PlayerService.Track(title,author.isEmpty()?"YouTube":"YouTube · "+author,"yt:"+id,durMs));
      }
     }
    }
    return;
   }
   Iterator<String> it=o.keys();
   while(it.hasNext()){
    collectVideoRenderers(o.opt(it.next()),out,seen,limit,tokenHolder);
   }
  }else if(node instanceof JSONArray){
   JSONArray arr=(JSONArray)node;
   for(int i=0;i<arr.length();i++){
    collectVideoRenderers(arr.opt(i),out,seen,limit,tokenHolder);
   }
  }
 }

 private static String readText(JSONObject o){
  if(o==null)return "";
  String simple=o.optString("simpleText","");
  if(!simple.isEmpty())return simple.trim();
  JSONArray runs=o.optJSONArray("runs");
  if(runs==null)return "";
  StringBuilder b=new StringBuilder();
  for(int i=0;i<runs.length();i++){
   JSONObject r=runs.optJSONObject(i);
   if(r!=null)b.append(r.optString("text",""));
  }
  return b.toString().trim();
 }

 static int parseDurationMs(String text){
  if(text==null || text.trim().isEmpty())return 0;
  String[] parts=text.trim().split(":");
  if(parts.length<2 || parts.length>3)return 0;
  long sec=0;
  try{
   for(String p:parts){int v=Integer.parseInt(p.trim());if(v<0)return 0;sec=sec*60+v;}
  }catch(NumberFormatException e){return 0;}
  return (int)Math.min(Integer.MAX_VALUE,sec*1000L);
 }

 public static Result open(String idOrUrl)throws Exception{
  return open(idOrUrl,0,false);
 }

 public static Result open(String idOrUrl,int preferItag,boolean rotateFromFailed)throws Exception{
  String vid=extractVideoId(idOrUrl);
  if(vid==null)throw new IOException("无效的 YouTube 视频编号");
  int[] order=clientAttemptOrder(rotateFromFailed);
  Exception lastErr=null;
  for(int idx:order){
   ClientProfile cp=PLAYBACK_CLIENTS[idx];
   try{
    String cpn=generateCpn();
    JSONObject body=buildPlayerRequestBody(vid,cp,cpn);
    Map<String,String> extra=new HashMap<>();
    extra.put("X-YouTube-Client-Name",cp.clientId);
    extra.put("X-YouTube-Client-Version",cp.version);
    extra.put("Origin","https://www.youtube.com");
    String raw=postJson("https://www.youtube.com/youtubei/v1/player?prettyPrint=false",body.toString(),cp.ua,extra,4800,7200);
    Result r=parsePlayerJson(vid,raw,preferItag,idx,cp.ua,cpn);
    synchronized(CLIENT_LOCK){activeClientIdx=idx;clientCooldownUntil[idx]=0L;}
    return r;
   }catch(Exception e){
    lastErr=e;
    if(e instanceof java.net.UnknownHostException || e instanceof java.net.ConnectException)throw e;
   }
  }
  throw lastErr!=null?lastErr:new IOException("YouTube 音频流暂不可用");
 }

 static Result parsePlayerJson(String vid,String raw)throws Exception{
  return parsePlayerJson(vid,raw,0,0,VISIONOS_UA,"");
 }

 static Result parsePlayerJson(String vid,String raw,int preferItag,int clientIndex,String ua,String cpn)throws Exception{
  JSONObject root=new JSONObject(raw);
  JSONObject ps=root.optJSONObject("playabilityStatus");
  String status=ps==null?"":ps.optString("status","");
  if(!"OK".equals(status)){
   String reason=ps==null?"":ps.optString("reason","");
   throw new IOException(reason.isEmpty()?"YouTube 视频暂不可公开播放":"YouTube 受限："+reason);
  }
  JSONObject vd=root.optJSONObject("videoDetails");
  String title=vd==null?"YouTube 音频":vd.optString("title","YouTube 音频");
  String author=vd==null?"YouTube":vd.optString("author","YouTube");
  int durMs=0;
  if(vd!=null)try{durMs=Math.max(0,Integer.parseInt(vd.optString("lengthSeconds","0"))*1000);}catch(NumberFormatException ignored){}
  JSONObject sd=root.optJSONObject("streamingData");
  JSONArray fmts=sd==null?null:sd.optJSONArray("adaptiveFormats");
  JSONObject best=pickBestAudio(fmts,preferItag);
  if(best==null)throw new IOException("该 YouTube 视频未提供公开直出音轨");
  String url=best.optString("url","");
  if(cpn!=null && !cpn.isEmpty() && !url.contains("cpn=")){
   url+=(url.indexOf('?')>=0?"&cpn=":"?cpn=")+cpn;
  }
  String rawMime=best.optString("mimeType","audio/mp4");
  String mime=rawMime.contains(";")?rawMime.substring(0,rawMime.indexOf(';')).trim():rawMime.trim();
  int kbps=(best.optInt("bitrate",0)+500)/1000;
  int itag=best.optInt("itag",0);
  return new Result(vid,title,author,url,mime,durMs,kbps,itag,clientIndex,ua);
 }

 /** Picks best direct audio stream: pinned preferItag (for seamless refresh) > >=220k AAC > 48kHz Opus (itag 251 / >=96k VBR) > >=100k M4A/AAC. */
 static JSONObject pickBestAudio(JSONArray formats){return pickBestAudio(formats,0);}
 static JSONObject pickBestAudio(JSONArray formats,int preferItag){
  if(formats==null)return null;
  JSONObject bestOpus=null,bestMp4=null,bestAny=null,pinned=null;
  int opusBr=-1,mp4Br=-1,anyBr=-1;
  boolean hasOpus251=false;
  for(int i=0;i<formats.length();i++){
   JSONObject f=formats.optJSONObject(i);
   if(f==null)continue;
   String mime=f.optString("mimeType","");
   String url=f.optString("url","");
   if(!mime.startsWith("audio/") || !url.startsWith("https://"))continue;
   int br=f.optInt("bitrate",0),itag=f.optInt("itag",0);
   if(preferItag>0 && itag==preferItag && pinned==null)pinned=f;
   if(br>anyBr){anyBr=br;bestAny=f;}
   if(f.optBoolean("isDrc",false))continue;
   if(mime.startsWith("audio/webm") && mime.toLowerCase(Locale.ROOT).contains("opus")){
    if(itag==251){
     if(!hasOpus251 || br>opusBr){hasOpus251=true;opusBr=br;bestOpus=f;}
    }else if(!hasOpus251 && br>opusBr){
     opusBr=br;bestOpus=f;
    }
   }
   if(mime.startsWith("audio/mp4") && br>mp4Br){mp4Br=br;bestMp4=f;}
  }
  if(pinned!=null)return pinned;
  if(bestMp4!=null && mp4Br>=220000)return bestMp4;
  if(bestOpus!=null && (hasOpus251 || opusBr>=96000))return bestOpus;
  if(bestMp4!=null && mp4Br>=100000)return bestMp4;
  return bestAny!=null?bestAny:bestMp4;
 }

 /** Builds a clean cross-source search query from any Track title/artist for seamless YouTube <-> Bilibili fallback. */
 public static String crossSourceQuery(PlayerService.Track track){
  if(track==null)return "";
  String title=track.title==null?"":track.title;
  title=title.replaceAll("(?i)[(\\[【][^)\\]】]*(?:official|music\\s*video|lyric|audio|mv|hd|4k|1080p|hq|hifi|无损|高清|字幕|完整版|纯享)[^)\\]】]*[)\\]】]"," ");
  title=title.replaceAll("(?i)\\b(?:official\\s+music\\s+video|official\\s+video|official\\s+audio|lyrics?)\\b"," ");
  title=title.replaceAll("\\s+"," ").trim();
  String artist=track.artist==null?"":track.artist.replaceFirst("^(?:B站|YouTube)\\s*·\\s*","").trim();
  if(artist.contains(" · "))artist=artist.substring(0,artist.indexOf(" · ")).trim();
  artist=artist.replaceAll("(?i)(?:VEVO|Topic|- Topic)$","").trim();
  if(artist.equals("本地音乐") || artist.equals("网络直链") || artist.equals("B站") || artist.equals("YouTube"))artist="";
  if(!artist.isEmpty() && !SongIdentity.normalized(title).contains(SongIdentity.normalized(artist))){
   return (artist+" "+title).trim();
  }
  return title;
 }

 /** Picks the best matching fallback candidate across sources based on duration closeness and version consistency. */
 public static PlayerService.Track pickBestFallback(List<PlayerService.Track> candidates,PlayerService.Track original){
  if(candidates==null || candidates.isEmpty())return null;
  String wantVer=original==null?"":SongIdentity.version(original.title);
  int wantMs=original==null?0:original.expectedMs;
  String[] wantTokens=original==null?new String[0]:crossSourceQuery(original).toLowerCase(Locale.ROOT).split("\\s+");
  PlayerService.Track best=null;int bestScore=-100000;
  for(PlayerService.Track c:candidates){
   if(c==null || c.url==null)continue;
   if(c.expectedMs>0 && (c.expectedMs<30000 || c.expectedMs>720000))continue;
   if(c.title.matches("(?is).*(合集|歌单|串烧|盘点|一小时|小时纯享|教程|教学|reaction).*"))continue;
   int score=0;
   if(wantMs>0 && c.expectedMs>0){
    int diff=Math.abs(c.expectedMs-wantMs);
    if(diff<=8000)score+=1000;
    else if(diff<=25000)score+=650;
    else if(diff<=60000)score+=250;
    else if(diff>120000)score-=500;
   }
   if(SongIdentity.version(c.title).equals(wantVer))score+=300;
   String hay=(c.title+" "+c.artist).toLowerCase(Locale.ROOT);
   for(String tok:wantTokens)if(tok.length()>=2 && hay.contains(tok))score+=120;
   if(score>bestScore){bestScore=score;best=c;}
  }
  return bestScore>-200?best:candidates.get(0);
 }

 private static String postJson(String endpoint,String jsonBody,String ua,Map<String,String> extraHeaders,int connectMs,int readMs)throws IOException{
  HttpURLConnection c=null;
  try{
   byte[] data=jsonBody.getBytes(StandardCharsets.UTF_8);
   c=(HttpURLConnection)new URL(endpoint).openConnection();
   c.setRequestMethod("POST");c.setDoOutput(true);
   c.setConnectTimeout(connectMs);c.setReadTimeout(readMs);
   c.setRequestProperty("Content-Type","application/json; charset=UTF-8");
   c.setRequestProperty("User-Agent",ua);
   c.setRequestProperty("Accept","application/json");
   if(extraHeaders!=null){
    for(Map.Entry<String,String> e:extraHeaders.entrySet()){
     if(e.getKey()!=null && e.getValue()!=null)c.setRequestProperty(e.getKey(),e.getValue());
    }
   }
   try(OutputStream os=c.getOutputStream()){os.write(data);}
   int code=c.getResponseCode();
   if(code<200 || code>=300)throw new IOException("YouTube HTTP "+code);
   ByteArrayOutputStream out=new ByteArrayOutputStream();
   try(InputStream in=c.getInputStream()){
    byte[] buf=new byte[8192];int n;
    while((n=in.read(buf))!=-1){
     out.write(buf,0,n);
     if(out.size()>4*1024*1024)throw new IOException("YouTube 响应过大");
    }
   }
   return out.toString("UTF-8");
  }finally{if(c!=null)c.disconnect();}
 }
}
