package cn.pulse.player;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.*;
import org.json.*;

/**
 * 原生 YouTube 音频搜索与直链解析引擎（Innertube WEB 搜索 + IOS 公开音轨直出）：
 * - 不依赖第三方中转站，直连解析高码率音频流（优先 M4A/AAC，其次 Opus/WebM），直接送入 HiResPlayer 32-bit 浮点管线；
 * - 遇到未开 VPN / 无网络或受限视频时快速失败，交由 PlayerService 自动无感回退到 B站同曲音源。
 */
public final class YtClient {
 public static final String IOS_UA="com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_1 like Mac OS X;)";
 private static final String WEB_UA="Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";
 private static final Pattern ID_RE=Pattern.compile("^(?:yt:)?([0-9A-Za-z_-]{11})$");
 private static final Pattern URL_ID_RE=Pattern.compile("(?:youtu\\.be/|youtube\\.com/(?:watch\\?(?:[^#\\s]*&)?v=|shorts/|embed/|live/))([0-9A-Za-z_-]{11})");

 private YtClient(){}

 public static final class Result {
  public final String videoId,title,author,media,mime;
  public final int expectedMs,bitrateKbps;
  public final Map<String,String> headers;
  Result(String id,String t,String a,String m,String mi,int ms){this(id,t,a,m,mi,ms,0);}
  Result(String id,String t,String a,String m,String mi,int ms,int kbps){
   this.videoId=id;this.title=t;this.author=a;this.media=m;this.mime=mi;this.expectedMs=ms;this.bitrateKbps=Math.max(0,kbps);
   Map<String,String> h=new HashMap<>();h.put("User-Agent",IOS_UA);this.headers=h;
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
  String raw=postJson("https://www.youtube.com/youtubei/v1/search?prettyPrint=false",body.toString(),WEB_UA,timeoutMs,timeoutMs+2500);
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
  String vid=extractVideoId(idOrUrl);
  if(vid==null)throw new IOException("无效的 YouTube 视频编号");
  JSONObject client=new JSONObject()
   .put("clientName","IOS").put("clientVersion","20.10.4")
   .put("deviceMake","Apple").put("deviceModel","iPhone16,2")
   .put("osName","iPhone").put("osVersion","18.3.1.22D72")
   .put("hl","zh-CN").put("gl","US");
  JSONObject body=new JSONObject()
   .put("context",new JSONObject().put("client",client))
   .put("videoId",vid).put("contentCheckOk",true).put("racyCheckOk",true);
  String raw=postJson("https://www.youtube.com/youtubei/v1/player?prettyPrint=false",body.toString(),IOS_UA,4800,7000);
  return parsePlayerJson(vid,raw);
 }

 static Result parsePlayerJson(String vid,String raw)throws Exception{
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
  JSONObject best=pickBestAudio(fmts);
  if(best==null)throw new IOException("该 YouTube 视频未提供公开直出音轨");
  String url=best.optString("url","");
  String rawMime=best.optString("mimeType","audio/mp4");
  String mime=rawMime.contains(";")?rawMime.substring(0,rawMime.indexOf(';')).trim():rawMime.trim();
  int kbps=(best.optInt("bitrate",0)+500)/1000;
  return new Result(vid,title,author,url,mime,durMs,kbps);
 }

 /** Picks best direct audio stream: >=220k AAC (e.g. 256k) > 48kHz full-20kHz flagship Opus (itag 251 / >=96k VBR) > >=100k M4A/AAC. */
 static JSONObject pickBestAudio(JSONArray formats){
  if(formats==null)return null;
  JSONObject bestOpus=null,bestMp4=null,bestAny=null;
  int opusBr=-1,mp4Br=-1,anyBr=-1;
  boolean hasOpus251=false;
  for(int i=0;i<formats.length();i++){
   JSONObject f=formats.optJSONObject(i);
   if(f==null)continue;
   String mime=f.optString("mimeType","");
   String url=f.optString("url","");
   if(!mime.startsWith("audio/") || !url.startsWith("https://"))continue;
   int br=f.optInt("bitrate",0),itag=f.optInt("itag",0);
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

 private static String postJson(String endpoint,String jsonBody,String ua,int connectMs,int readMs)throws IOException{
  HttpURLConnection c=null;
  try{
   byte[] data=jsonBody.getBytes(StandardCharsets.UTF_8);
   c=(HttpURLConnection)new URL(endpoint).openConnection();
   c.setRequestMethod("POST");c.setDoOutput(true);
   c.setConnectTimeout(connectMs);c.setReadTimeout(readMs);
   c.setRequestProperty("Content-Type","application/json; charset=UTF-8");
   c.setRequestProperty("User-Agent",ua);
   c.setRequestProperty("Accept","application/json");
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
