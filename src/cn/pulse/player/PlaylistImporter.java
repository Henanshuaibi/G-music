package cn.pulse.player;

import android.content.Context;
import android.content.SharedPreferences;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.regex.*;
import org.json.*;

/**
 * 外部音乐软件歌单批量导入 + 按需双源智能匹配引擎：
 * 1. 支持一键导入：网易云音乐歌单/个人主页全部公开歌单、QQ 音乐歌单、B站公开收藏夹、酷我歌单；
 * 2. 支持万能文本批量导入：适配酷狗 / 汽水音乐 / Apple Music / Spotify / 相册截屏提字等任意软件；
 * 3. 导入时秒级拉取元数据与高清封面（不触发 B站/油管限流），播放时按需并行双源（油管 + B站）精准匹配原版音轨并持久缓存，支持下一首提前静默预解析与手动一键换音源。
 */
public final class PlaylistImporter {
 private static final String CACHE_PREFS="auto_sources";
 private static final int MAX_IMPORT_TRACKS=3000;
 private static final Pattern URL_RE=Pattern.compile("https?://[^\\s<>\"'，。！？）】\\]]+");
 private static final Pattern NE_PLAYLIST_RE=Pattern.compile("(?:music\\.163\\.com/(?:#/|m/)?playlist\\?(?:[^#\\s]*&)?id=|music\\.163\\.com/playlist/)(\\d+)");
 private static final Pattern NE_USER_RE=Pattern.compile("music\\.163\\.com/(?:#/|m/)?user/home\\?(?:[^#\\s]*&)?id=(\\d+)");
 private static final Pattern QQ_PLAYLIST_RE=Pattern.compile("(?:y\\.qq\\.com/n/ryqq/playlist/|taoge\\.html\\?(?:[^#\\s]*&)?id=|disstid=)(\\d+)");
 private static final Pattern KUWO_PLAYLIST_RE=Pattern.compile("kuwo\\.cn/(?:newh5app/)?playlist_detail/(\\d+)");
 private static final Pattern BILI_FAV_RE=Pattern.compile("(?:favlist\\?(?:[^#\\s]*&)?fid=|medialist/detail/ml)(\\d+)");

 public interface Progress {void onProgress(String status);}

 public static final class ImportedPlaylist {
  public final String name,platform;
  public final ArrayList<PlayerService.Track> tracks;
  public final Map<String,String> coverUrls;
  public ImportedPlaylist(String name,String platform,ArrayList<PlayerService.Track> tracks,Map<String,String> coverUrls){
   this.name=name==null||name.trim().isEmpty()?"导入歌单":name.trim();
   this.platform=platform==null?"外部歌单":platform;
   this.tracks=tracks;
   this.coverUrls=coverUrls==null?Collections.emptyMap():coverUrls;
  }
 }

 public static final class NeteaseProfilePlaylist {
  public final long id;
  public final String name;
  public final int trackCount;
  public NeteaseProfilePlaylist(long id,String name,int trackCount){
   this.id=id;this.name=name;this.trackCount=trackCount;
  }
 }

 public static final class ResolvedMedia {
  public final String resolvedUrl,mediaUrl,mime,picUrl;
  public final Map<String,String> headers;
  public ResolvedMedia(String resolvedUrl,String mediaUrl,String mime,Map<String,String> headers,String picUrl){
   this.resolvedUrl=resolvedUrl;this.mediaUrl=mediaUrl;this.mime=mime;
   this.headers=headers==null?Collections.emptyMap():headers;
   this.picUrl=picUrl==null?"":picUrl;
  }
 }

 private PlaylistImporter(){}

 public static boolean isAutoSource(String url){
  return url!=null && url.startsWith("auto:");
 }

 // ---- Persistent resolved source cache for auto: tracks ----

 public static String getCachedSource(Context c,String autoUrl){
  if(c==null || !isAutoSource(autoUrl))return "";
  return c.getSharedPreferences(CACHE_PREFS,0).getString(autoUrl,"");
 }

 public static void putCachedSource(Context c,String autoUrl,String resolvedUrl){
  if(c==null || !isAutoSource(autoUrl) || resolvedUrl==null || resolvedUrl.isEmpty())return;
  SharedPreferences p=c.getSharedPreferences(CACHE_PREFS,0);
  if(p.getAll().size()>1500)p.edit().clear().apply();
  p.edit().putString(autoUrl,resolvedUrl).apply();
 }

 public static void clearCachedSource(Context c,String autoUrl){
  if(c==null || !isAutoSource(autoUrl))return;
  c.getSharedPreferences(CACHE_PREFS,0).edit().remove(autoUrl).apply();
 }

 // ---- Link & Text Import Entry Points ----

 public static String extractFirstUrl(String raw){
  if(raw==null)return null;
  Matcher m=URL_RE.matcher(raw);
  return m.find()?m.group():null;
 }

 /** Resolves short-link redirects (163cn.tv, c.y.qq.com, c6.y.qq.com, b23.tv, etc.) over HTTPS. */
 public static String resolveRedirectUrl(String rawUrl){
  if(rawUrl==null || rawUrl.trim().isEmpty())return "";
  String cur=upgradeHttps(rawUrl.trim());
  for(int step=0;step<6;step++){
   if(NE_PLAYLIST_RE.matcher(cur).find() || NE_USER_RE.matcher(cur).find()
    || QQ_PLAYLIST_RE.matcher(cur).find() || KUWO_PLAYLIST_RE.matcher(cur).find()
    || BILI_FAV_RE.matcher(cur).find())return cur;
   HttpURLConnection c=null;
   try{
    URL u=new URL(cur);
    if(!"https".equalsIgnoreCase(u.getProtocol()))break;
    c=(HttpURLConnection)u.openConnection();
    c.setInstanceFollowRedirects(false);
    c.setConnectTimeout(6500);c.setReadTimeout(6500);
    c.setRequestProperty("User-Agent",BiliClient.CHROME_UA);
    int code=c.getResponseCode();
    if(code>=300 && code<400){
     String loc=c.getHeaderField("Location");
     if(loc==null || loc.trim().isEmpty())break;
     cur=upgradeHttps(new URL(u,loc.trim()).toString());
    }else break;
   }catch(Exception ignored){break;}
   finally{if(c!=null)c.disconnect();}
  }
  return cur;
 }

 static String upgradeHttps(String url){
  if(url==null)return "";
  return url.startsWith("http://")?("https://"+url.substring(7)):url;
 }

 /** Returns NetEase user ID if input points to a NetEase user home page, otherwise -1. */
 public static long detectNeteaseUserId(String rawInput){
  if(rawInput==null)return -1L;
  Matcher direct=NE_USER_RE.matcher(rawInput);
  if(direct.find())return parseLongSafe(direct.group(1),-1L);
  String url=extractFirstUrl(rawInput);
  if(url!=null && (url.contains("163cn.tv") || url.contains("163.com"))){
   String resolved=resolveRedirectUrl(url);
   Matcher m=NE_USER_RE.matcher(resolved);
   if(m.find())return parseLongSafe(m.group(1),-1L);
  }
  return -1L;
 }

 public static ArrayList<NeteaseProfilePlaylist> fetchNeteaseUserPlaylists(long uid)throws Exception{
  String json=httpGet("https://music.163.com/api/user/playlist?uid="+uid+"&limit=50","https://music.163.com/",9000);
  return parseNeteaseUserPlaylistsJson(json);
 }

 static ArrayList<NeteaseProfilePlaylist> parseNeteaseUserPlaylistsJson(String json)throws Exception{
  JSONObject root=new JSONObject(json);
  JSONArray arr=root.optJSONArray("playlist");
  ArrayList<NeteaseProfilePlaylist> out=new ArrayList<>();
  if(arr!=null){
   for(int i=0;i<arr.length();i++){
    JSONObject p=arr.optJSONObject(i);if(p==null)continue;
    long id=p.optLong("id",0L);
    String name=p.optString("name","").trim();
    int count=p.optInt("trackCount",0);
    if(id>0 && count>0)out.add(new NeteaseProfilePlaylist(id,name.isEmpty()?("网易云歌单 "+id):name,count));
   }
  }
  if(out.isEmpty())throw new IOException("未读取到公开歌单，请确认该网易云账号歌单未设为私密");
  return out;
 }

 /** Smart unified entry: auto-detects NetEase / QQ / KuWo / Bilibili favlist URL or multi-line text song list. */
 public static ImportedPlaylist importFromInput(String rawInput,String customName,Progress progress)throws Exception{
  if(rawInput==null || rawInput.trim().isEmpty())throw new IllegalArgumentException("请粘贴歌单分享链接，或每行一首的歌单文字");
  String trimmed=rawInput.trim();
  String url=extractFirstUrl(trimmed);
  int nonEmptyLines=countNonEmptyLines(trimmed);

  if(url!=null && nonEmptyLines<=4){
   if(progress!=null)progress.onProgress("正在解析分享链接…");
   String finalUrl=resolveRedirectUrl(url);
   Matcher m;
   if((m=NE_PLAYLIST_RE.matcher(finalUrl)).find()){
    return fetchNeteasePlaylist(parseLongSafe(m.group(1),0L),customName,progress);
   }
   if((m=QQ_PLAYLIST_RE.matcher(finalUrl)).find()){
    return fetchQqPlaylist(m.group(1),customName,progress);
   }
   if((m=KUWO_PLAYLIST_RE.matcher(finalUrl)).find()){
    return fetchKuwoPlaylist(m.group(1),customName,progress);
   }
   if((m=BILI_FAV_RE.matcher(finalUrl)).find()){
    return fetchBiliFavlist(m.group(1),customName,progress);
   }
   String low=finalUrl.toLowerCase(Locale.ROOT);
   if(low.contains("kugou.com") || low.contains("douyin.com") || low.contains("spotify.com") || low.contains("music.apple.com")){
    throw new IOException("该平台对歌单接口加密（暂不支持直连链接）。\n小技巧：把该歌单截屏后，用手机相册长按「提取文字」复制全部歌名，直接粘贴到这里即可一键批量导入！");
   }
   if(NE_USER_RE.matcher(finalUrl).find()){
    throw new IOException("检测到网易云个人主页链接，请使用上方的多歌单选择导入");
   }
   if(nonEmptyLines==1){
    throw new IOException("暂未识别出网易云 / QQ音乐 / 酷我 / B站收藏夹歌单链接。\n如果是其他软件，直接复制或截屏提取「歌名 - 歌手」列表粘贴进来也能批量导入！");
   }
  }

  if(progress!=null)progress.onProgress("正在识别歌单文本…");
  return parseTextPlaylist(trimmed,customName);
 }

 // ---- NetEase Cloud Music Playlist ----

 public static ImportedPlaylist fetchNeteasePlaylist(long playlistId,String customName,Progress progress)throws Exception{
  if(playlistId<=0)throw new IOException("网易云歌单编号无效");
  if(progress!=null)progress.onProgress("正在读取网易云歌单目录…");
  String detailRaw=httpGet("https://music.163.com/api/v6/playlist/detail?id="+playlistId+"&n=1000","https://music.163.com/",10000);
  JSONObject root=new JSONObject(detailRaw);
  JSONObject pl=root.optJSONObject("playlist");
  if(pl==null)throw new IOException("未能读取该网易云歌单（可能已设为隐私或已删除）");
  String plName=(customName!=null && !customName.trim().isEmpty())?customName.trim():pl.optString("name","网易云歌单").trim();

  Map<Long,PlayerService.Track> byId=new HashMap<>();
  Map<String,String> covers=new HashMap<>();
  collectNeteaseSongs(pl.optJSONArray("tracks"),byId,covers);

  ArrayList<Long> orderedIds=new ArrayList<>();
  JSONArray idArr=pl.optJSONArray("trackIds");
  if(idArr!=null && idArr.length()>0){
   int limit=Math.min(MAX_IMPORT_TRACKS,idArr.length());
   for(int i=0;i<limit;i++){
    JSONObject o=idArr.optJSONObject(i);
    if(o!=null){long id=o.optLong("id",0L);if(id>0)orderedIds.add(id);}
   }
  }

  ArrayList<Long> missing=new ArrayList<>();
  for(Long id:orderedIds)if(!byId.containsKey(id))missing.add(id);

  final int batchSize=200;
  for(int start=0;start<missing.size();start+=batchSize){
   int end=Math.min(missing.size(),start+batchSize);
   if(progress!=null)progress.onProgress("正在拉取网易云歌单详情 "+(Math.min(orderedIds.size(),byId.size()+end-start))+" / "+orderedIds.size()+" 首…");
   StringBuilder cJson=new StringBuilder("[");
   for(int i=start;i<end;i++){
    if(i>start)cJson.append(',');
    cJson.append("{\"id\":").append(missing.get(i)).append('}');
   }
   cJson.append(']');
   String body="c="+URLEncoder.encode(cJson.toString(),"UTF-8");
   try{
    String songRaw=httpPostForm("https://music.163.com/api/v3/song/detail",body,"https://music.163.com/",10000);
    JSONObject songObj=new JSONObject(songRaw);
    collectNeteaseSongs(songObj.optJSONArray("songs"),byId,covers);
   }catch(Exception ignored){
    if(byId.isEmpty())throw new IOException("网易云歌曲详情拉取失败，请稍后重试");
   }
  }

  ArrayList<PlayerService.Track> out=new ArrayList<>();
  Set<String> seen=new HashSet<>();
  if(!orderedIds.isEmpty()){
   for(Long id:orderedIds){
    PlayerService.Track t=byId.get(id);
    if(t!=null && seen.add(t.url))out.add(t);
   }
  }else{
   for(PlayerService.Track t:byId.values())if(seen.add(t.url))out.add(t);
  }
  if(out.isEmpty())throw new IOException("该网易云歌单里没有可读取的歌曲（若为私密歌单请先改为公开）");
  return new ImportedPlaylist(plName,"网易云音乐",out,covers);
 }

 static void collectNeteaseSongs(JSONArray arr,Map<Long,PlayerService.Track> byId,Map<String,String> covers){
  if(arr==null)return;
  for(int i=0;i<arr.length();i++){
   JSONObject s=arr.optJSONObject(i);if(s==null)continue;
   long id=s.optLong("id",0L);
   String name=s.optString("name","").trim();
   if(id<=0 || name.isEmpty())continue;
   JSONArray ar=s.optJSONArray("ar");if(ar==null)ar=s.optJSONArray("artists");
   String artist=joinNames(ar,"name");
   int durMs=Math.max(0,s.optInt("dt",s.optInt("duration",0)));
   String url="auto:ne:"+id;
   byId.put(id,new PlayerService.Track(name,artist.isEmpty()?"网易云":artist,url,durMs));
   JSONObject al=s.optJSONObject("al");if(al==null)al=s.optJSONObject("album");
   if(al!=null){
    String pic=CoverArt.normalizeImageUrl(al.optString("picUrl",""));
    if(!pic.isEmpty() && !pic.contains("109951165647004069"))covers.put(url,pic+"?param=400y400");
   }
  }
 }

 // ---- QQ Music Playlist ----

 public static ImportedPlaylist fetchQqPlaylist(String disstid,String customName,Progress progress)throws Exception{
  if(disstid==null || !disstid.matches("\\d+"))throw new IOException("QQ 音乐歌单编号无效");
  if(progress!=null)progress.onProgress("正在读取 QQ 音乐歌单…");
  ArrayList<PlayerService.Track> out=new ArrayList<>();
  Map<String,String> covers=new HashMap<>();
  String plName="";
  try{
   String raw=httpGet("https://c.y.qq.com/qzone/fcg-bin/fcg_ucc_getcdinfo_byids_cp.fcg?type=1&json=1&utf8=1&onlysong=0&disstid="+disstid+"&format=json","https://y.qq.com/",10000);
   JSONObject root=new JSONObject(raw);
   JSONArray cds=root.optJSONArray("cdlist");
   if(cds!=null && cds.length()>0){
    JSONObject cd=cds.getJSONObject(0);
    plName=cd.optString("dissname","").trim();
    parseQqSongList(cd.optJSONArray("songlist"),out,covers);
   }
  }catch(Exception ignored){}

  if(out.isEmpty()){
   try{
    long did=Long.parseLong(disstid);
    JSONObject param=new JSONObject().put("disstid",did).put("userinfo",1).put("tag",1).put("is_pc",1).put("song_begin",0).put("song_num",500).put("onlysonglist",0);
    JSONObject payload=new JSONObject().put("req_0",new JSONObject().put("module","music.srfDissInfo.aiDissInfo").put("method","uniform_get_Dissinfo").put("param",param));
    String raw=httpPostJson("https://u.y.qq.com/cgi-bin/musicu.fcg",payload.toString(),"https://y.qq.com/",10000);
    JSONObject data=new JSONObject(raw).optJSONObject("req_0");
    JSONObject d=data==null?null:data.optJSONObject("data");
    if(d!=null){
     JSONObject dir=d.optJSONObject("dirinfo");
     if(dir!=null && plName.isEmpty())plName=dir.optString("title","").trim();
     parseQqSongList(d.optJSONArray("songlist"),out,covers);
    }
   }catch(Exception ignored){}
  }
  if(out.isEmpty())throw new IOException("未读取到该 QQ 音乐歌单歌曲（若是私密歌单或「我喜欢」受隐私限制，可先设为公开或新建公开歌单导入）");
  String finalName=(customName!=null && !customName.trim().isEmpty())?customName.trim():(plName.isEmpty()?"QQ 音乐歌单":plName);
  return new ImportedPlaylist(finalName,"QQ 音乐",out,covers);
 }

 static void parseQqSongList(JSONArray list,ArrayList<PlayerService.Track> out,Map<String,String> covers){
  if(list==null)return;
  Set<String> seen=new HashSet<>();
  for(int i=0;i<list.length() && out.size()<MAX_IMPORT_TRACKS;i++){
   JSONObject s=list.optJSONObject(i);if(s==null)continue;
   String name=s.optString("songname",s.optString("title",s.optString("name",""))).trim();
   if(name.isEmpty())continue;
   String artist=joinNames(s.optJSONArray("singer"),"name");
   int sec=Math.max(0,s.optInt("interval",0));
   String mid=s.optString("songmid",s.optString("mid","")).trim();
   String idPart=mid.matches("[0-9A-Za-z_-]{4,40}")?mid:String.valueOf(s.optLong("songid",s.optLong("id",i+1)));
   String url="auto:qq:"+idPart;
   if(!seen.add(url))continue;
   out.add(new PlayerService.Track(name,artist.isEmpty()?"QQ音乐":artist,url,sec*1000));
   String alMid=s.optString("albummid","");
   if(alMid.isEmpty() && s.optJSONObject("album")!=null)alMid=s.optJSONObject("album").optString("mid","");
   if(alMid.matches("[0-9A-Za-z_-]{4,40}")){
    covers.put(url,"https://y.gtimg.cn/music/photo_new/T002R500x500M000"+alMid+".jpg");
   }
  }
 }

 // ---- KuWo Playlist ----

 public static ImportedPlaylist fetchKuwoPlaylist(String pid,String customName,Progress progress)throws Exception{
  if(progress!=null)progress.onProgress("正在读取酷我歌单…");
  String raw=httpGet("https://nplserver.kuwo.cn/pl.svc?op=getlistinfo&pid="+pid+"&pn=0&rn=1000&encode=utf8&keyset=pl2012&identity=kuwo&pcmp4=1","https://www.kuwo.cn/",10000);
  JSONObject root=new JSONObject(raw);
  String plName=(customName!=null && !customName.trim().isEmpty())?customName.trim():root.optString("title","酷我歌单").trim();
  JSONArray list=root.optJSONArray("musiclist");
  ArrayList<PlayerService.Track> out=new ArrayList<>();
  Set<String> seen=new HashSet<>();
  if(list!=null){
   for(int i=0;i<list.length() && out.size()<MAX_IMPORT_TRACKS;i++){
    JSONObject m=list.optJSONObject(i);if(m==null)continue;
    String name=m.optString("name","").trim();if(name.isEmpty())continue;
    String artist=m.optString("artist","酷我").trim();
    int dur=Math.max(0,m.optInt("duration",0))*1000;
    String id=m.optString("id",String.valueOf(i+1)).replaceAll("[^0-9A-Za-z_-]","");
    if(id.isEmpty())id=String.valueOf(i+1);
    String url="auto:kw:"+id;
    if(seen.add(url))out.add(new PlayerService.Track(name,artist,url,dur));
   }
  }
  if(out.isEmpty())throw new IOException("未读取到该酷我歌单歌曲（可能已失效或未公开）");
  return new ImportedPlaylist(plName,"酷我音乐",out,Collections.emptyMap());
 }

 // ---- Bilibili Public Favorites Folder ----

 public static ImportedPlaylist fetchBiliFavlist(String fid,String customName,Progress progress)throws Exception{
  ArrayList<PlayerService.Track> out=new ArrayList<>();
  Map<String,String> covers=new HashMap<>();
  Set<String> seen=new HashSet<>();
  String plName="";
  for(int pn=1;pn<=50 && out.size()<MAX_IMPORT_TRACKS;pn++){
   if(progress!=null)progress.onProgress("正在读取 B站收藏夹第 "+pn+" 页（已读取 "+out.size()+" 首）…");
   String raw=httpGetWithHeaders("https://api.bilibili.com/x/v3/fav/resource/list?media_id="+fid+"&pn="+pn+"&ps=20",BiliClient.headers(),9000);
   JSONObject root=new JSONObject(raw);
   if(root.optInt("code",-1)!=0){
    if(out.isEmpty())throw new IOException("无法读取该 B站收藏夹（请确认为公开收藏夹）");
    break;
   }
   JSONObject data=root.optJSONObject("data");if(data==null)break;
   JSONObject info=data.optJSONObject("info");
   if(info!=null && plName.isEmpty())plName=info.optString("title","").trim();
   JSONArray medias=data.optJSONArray("medias");
   if(medias==null || medias.length()==0)break;
   for(int i=0;i<medias.length();i++){
    JSONObject m=medias.optJSONObject(i);if(m==null)continue;
    String bv=m.optString("bvid","");
    if(!bv.matches("BV[0-9A-Za-z]{10}"))continue;
    String title=m.optString("title","").trim();
    if(title.isEmpty() || "已失效视频".equals(title))continue;
    JSONObject upper=m.optJSONObject("upper");
    String author=upper==null?"B站":("B站 · "+upper.optString("name","B站").trim());
    int dur=Math.max(0,m.optInt("duration",0))*1000;
    String url="bili:"+bv;
    if(!seen.add(url))continue;
    out.add(new PlayerService.Track(title,author,url,dur));
    String pic=CoverArt.normalizeImageUrl(m.optString("cover",""));
    if(!pic.isEmpty())covers.put(url,pic);
   }
   if(!data.optBoolean("has_more",false))break;
  }
  if(out.isEmpty())throw new IOException("该 B站收藏夹为空或未公开");
  String finalName=(customName!=null && !customName.trim().isEmpty())?customName.trim():(plName.isEmpty()?"B站收藏夹":plName);
  return new ImportedPlaylist(finalName,"B站收藏夹",out,covers);
 }

 // ---- Universal Multi-Line Text / OCR Playlist Parser ----

 public static ImportedPlaylist parseTextPlaylist(String rawText,String customName)throws Exception{
  String[] lines=rawText.replace("\r\n","\n").replace('\r','\n').split("\n");
  ArrayList<PlayerService.Track> out=new ArrayList<>();
  Set<String> seen=new HashSet<>();
  for(String raw:lines){
   if(out.size()>=MAX_IMPORT_TRACKS)break;
   String s=raw.trim();
   if(s.isEmpty() || s.length()>180)continue;
   if(s.startsWith("http://") || s.startsWith("https://"))continue;
   // Strip common numbering / bullets: "1. ", "03、", "(12) ", "【05】", "#3 ", "• "
   s=s.replaceFirst("^(?:\\d{1,4}[\\.、\\):：\\-\\s]+|\\(\\d{1,4}\\)\\s*|【\\d{1,4}】\\s*|#\\d{1,4}\\s+|[•·♪♫▶►\\*]\\s*)","").trim();
   if(s.length()<2)continue;
   if(isNoiseLine(s))continue;

   String title=s,artist="";
   // Format: 《歌名》歌手  or  歌手《歌名》
   Matcher book=Pattern.compile("^(.*?)《([^》]{1,80})》(.*)$").matcher(s);
   if(book.matches()){
    title=book.group(2).trim();
    String left=book.group(1).trim().replaceAll("[\\-—–/·:：]+$","").trim();
    String right=book.group(3).trim().replaceAll("^[\\-—–/·:：]+","").trim();
    artist=!left.isEmpty()?left:right;
   }else{
    // Format: A - B  /  A — B  /  A \t B  /  A / B
    String[] parts=null;
    if(s.contains("\t"))parts=s.split("\\t+",2);
    else if(s.contains(" - "))parts=s.split("\\s+-\\s+",2);
    else if(s.contains(" — "))parts=s.split("\\s+—\\s+",2);
    else if(s.contains(" – "))parts=s.split("\\s+–\\s+",2);
    else if(s.contains(" / "))parts=s.split("\\s+/\\s+",2);
    else if(s.matches("^.{1,60}-.{1,40}$") && !s.matches("^[0-9-]+$"))parts=s.split("-",2);
    if(parts!=null && parts.length==2){
     String p0=parts[0].trim(),p1=parts[1].trim();
     if(!p0.isEmpty() && !p1.isEmpty()){
      title=p0;artist=p1;
     }
    }
   }
   // Strip trailing quality badges like "VIP", "SQ", "Hi-Res", "无损"
   title=title.replaceAll("(?i)\\s+(?:VIP|SQ|HQ|Hi-Res|无损|标准|杜比|原唱)$","").trim();
   artist=artist.replaceAll("(?i)\\s+(?:VIP|SQ|HQ|Hi-Res|无损|标准|杜比|原唱)$","").trim();
   if(title.isEmpty() || isNoiseLine(title))continue;

   String keyHash=sha256Short((title+"|"+artist).toLowerCase(Locale.ROOT),16);
   String url="auto:txt:"+keyHash;
   if(!seen.add(url))continue;
   out.add(new PlayerService.Track(title,artist.isEmpty()?"歌单导入":artist,url,0));
  }
  if(out.isEmpty())throw new IOException("未能识别出有效歌名，请按每行一首（如「晴天 - 周杰伦」）粘贴");
  String name=(customName!=null && !customName.trim().isEmpty())?customName.trim():("文本导入歌单");
  return new ImportedPlaylist(name,"文本歌单",out,Collections.emptyMap());
 }

 private static boolean isNoiseLine(String s){
  if(s.matches("^\\d{1,2}:\\d{2}(?::\\d{2})?$"))return true;
  if(s.matches("^[0-9\\s.,:/|+%]+$"))return true;
  if(s.matches("(?i)^(?:VIP|SQ|HQ|Hi-Res|播放全部|全部播放|下载|分享|收藏|评论|搜索|管理|排序|编辑|歌单|我喜欢的音乐|共\\d+首.*|\\d+首|原唱|杜比全景声|超清母带|沉浸环绕声)$"))return true;
  return false;
 }

 // ---- Dual-Source Smart Matching & On-Demand Playback Resolution ----

 /** Concurrently searches YouTube + Bilibili and ranks the best studio-matching candidates for an imported track. */
 public static ArrayList<PlayerService.Track> searchCandidatesForTrack(final PlayerService.Track track){
  final String q=buildMatchQuery(track);
  if(q.isEmpty())return new ArrayList<>();
  final ArrayList<PlayerService.Track> biliList=new ArrayList<>(),ytList=new ArrayList<>();
  Thread tBili=new Thread(()->{try{biliList.addAll(BiliClient.search(q,1,12,5500));}catch(Exception ignored){}},"pulse-auto-bili");
  Thread tYt=new Thread(()->{try{ytList.addAll(YtClient.search(q,10,4500));}catch(Exception ignored){}},"pulse-auto-yt");
  tBili.start();tYt.start();
  try{tBili.join(6200L);}catch(InterruptedException ignored){}
  try{tYt.join(5200L);}catch(InterruptedException ignored){}

  ArrayList<PlayerService.Track> combined=new ArrayList<>();
  Set<String> seen=new HashSet<>();
  for(PlayerService.Track t:biliList)if(t!=null && seen.add(t.url))combined.add(t);
  for(PlayerService.Track t:ytList)if(t!=null && seen.add(t.url))combined.add(t);
  Collections.sort(combined,(a,b)->Integer.compare(scoreAutoCandidate(b,track),scoreAutoCandidate(a,track)));
  return combined;
 }

 static String buildMatchQuery(PlayerService.Track track){
  if(track==null)return "";
  String title=track.title==null?"":track.title.trim();
  String artist=track.artist==null?"":track.artist.trim();
  if(artist.equals("网易云") || artist.equals("QQ音乐") || artist.equals("酷我") || artist.equals("歌单导入") || artist.equals("本地音乐"))artist="";
  artist=artist.replaceFirst("^(?:B站|YouTube)\\s*·\\s*","").trim();
  if(artist.contains(" / "))artist=artist.substring(0,artist.indexOf(" / ")).trim();
  if(!artist.isEmpty() && !SongIdentity.normalized(title).contains(SongIdentity.normalized(artist))){
   return (title+" "+artist).trim();
  }
  return title;
 }

 static int scoreAutoCandidate(PlayerService.Track cand,PlayerService.Track target){
  if(cand==null || cand.url==null)return -100000;
  String ct=cand.title==null?"":cand.title;
  String low=ct.toLowerCase(Locale.ROOT);
  String targetTitle=target==null||target.title==null?"":target.title;
  String targetLow=targetTitle.toLowerCase(Locale.ROOT);
  int score=0;
  if(cand.expectedMs>0 && (cand.expectedMs<25000 || cand.expectedMs>720000))score-=2500;
  if(low.matches(".*(合集|歌单|串烧|盘点|一小时|小时纯享|教程|教学|reaction|鬼畜|翻跳|舞蹈|弹唱教学|吉他教学|钢琴教学).*"))score-=2200;
  if(!targetLow.contains("伴奏") && !targetLow.contains("instrumental") && (low.contains("伴奏") || low.contains("纯音乐版") || low.contains("ktv") || low.contains("消音")))score-=1500;
  if(!targetLow.contains("dj") && (low.contains("dj版") || low.contains("dj舞曲") || low.contains("慢摇")))score-=1200;
  if(!targetLow.contains("翻唱") && !targetLow.contains("cover") && (low.contains("翻唱") || low.contains("cover")))score-=700;
  if(!targetLow.contains("live") && !targetLow.contains("现场") && (low.contains("live") || low.contains("现场")))score-=350;

  int wantMs=target==null?0:target.expectedMs;
  if(wantMs>0 && cand.expectedMs>0){
   int diff=Math.abs(cand.expectedMs-wantMs);
   if(diff<=6000)score+=1200;
   else if(diff<=15000)score+=850;
   else if(diff<=30000)score+=450;
   else if(diff>90000)score-=700;
  }
  if(SongIdentity.version(ct).equals(SongIdentity.version(targetTitle)))score+=260;

  String normCand=SongIdentity.normalized(ct+" "+(cand.artist==null?"":cand.artist));
  String normTitle=SongIdentity.normalized(targetTitle);
  if(!normTitle.isEmpty() && normCand.contains(normTitle))score+=650;
  String cleanArtist=target==null||target.artist==null?"":target.artist.replaceAll("^(?:网易云|QQ音乐|酷我|歌单导入)$","");
  String firstArtist=cleanArtist.contains(" / ")?cleanArtist.substring(0,cleanArtist.indexOf(" / ")):cleanArtist;
  String normArtist=SongIdentity.normalized(firstArtist);
  if(normArtist.length()>=2 && normCand.contains(normArtist))score+=420;
  if(low.contains("无损") || low.contains("hi-res") || low.contains("flac") || low.contains("原唱") || low.contains("official audio"))score+=180;
  return score;
 }

 /** Resolves an auto: track into a playable direct audio stream (using cache first, falling back across top candidates). */
 public static ResolvedMedia resolveAutoTrack(Context ctx,PlayerService.Track track,boolean ignoreCache)throws Exception{
  if(track==null || !isAutoSource(track.url))throw new IOException("非自动匹配曲目");
  if(!ignoreCache){
   String cached=getCachedSource(ctx,track.url);
   if(!cached.isEmpty()){
    try{return openPlayableUrl(cached);}
    catch(Exception ignored){clearCachedSource(ctx,track.url);}
   }
  }
  ArrayList<PlayerService.Track> cands=searchCandidatesForTrack(track);
  Exception lastErr=null;
  int tried=0;
  for(PlayerService.Track c:cands){
   if(tried>=4)break;
   tried++;
   try{
    ResolvedMedia rm=openPlayableUrl(c.url);
    putCachedSource(ctx,track.url,rm.resolvedUrl);
    if(!rm.picUrl.isEmpty() && ctx!=null && ctx.getSharedPreferences("cover_urls",0).getString(track.url,"").isEmpty()){
     CoverArt.rememberCoverUrl(ctx,track.url,rm.picUrl);
    }
    return rm;
   }catch(Exception e){lastErr=e;}
  }
  throw lastErr!=null?lastErr:new IOException("未能在 B站 / 油管找到可播放音源，可点击「换音源」手动搜索");
 }

 public static void preResolveSilent(Context ctx,PlayerService.Track track){
  if(ctx==null || track==null || !isAutoSource(track.url))return;
  if(!getCachedSource(ctx,track.url).isEmpty())return;
  try{
   ArrayList<PlayerService.Track> cands=searchCandidatesForTrack(track);
   if(!cands.isEmpty())putCachedSource(ctx,track.url,cands.get(0).url);
  }catch(Exception ignored){}
 }

 public static ResolvedMedia openPlayableUrl(String source)throws Exception{
  if(source.startsWith("yt:")){
   YtClient.Result res=YtClient.open(source);
   return new ResolvedMedia("yt:"+res.videoId,res.media,res.mime,res.headers,"");
  }
  if(source.startsWith("bili:")){
   BiliClient.Result res=BiliClient.open(source.substring(5));
   String resolved=res.parts.isEmpty()?source:res.parts.get(res.selected).url;
   return new ResolvedMedia(resolved,res.media,res.mime,BiliClient.headers(),res.pic);
  }
  throw new IOException("不支持的音源格式");
 }

 // ---- HTTP & Utility Helpers ----

 private static String joinNames(JSONArray arr,String field){
  if(arr==null || arr.length()==0)return "";
  StringBuilder b=new StringBuilder();
  for(int i=0;i<arr.length() && i<4;i++){
   JSONObject o=arr.optJSONObject(i);if(o==null)continue;
   String n=o.optString(field,"").trim();
   if(!n.isEmpty()){if(b.length()>0)b.append(" / ");b.append(n);}
  }
  return b.toString();
 }

 private static int countNonEmptyLines(String s){
  int n=0;for(String l:s.split("\\r?\\n"))if(!l.trim().isEmpty())n++;return n;
 }

 private static long parseLongSafe(String s,long fallback){
  try{return Long.parseLong(s.trim());}catch(Exception e){return fallback;}
 }

 private static String sha256Short(String s,int hexLen){
  try{
   byte[] d=MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
   StringBuilder sb=new StringBuilder(d.length*2);
   for(byte b:d)sb.append(String.format(Locale.ROOT,"%02x",b&255));
   return sb.substring(0,Math.min(hexLen,sb.length()));
  }catch(Exception e){return String.valueOf(Math.abs(s.hashCode()));}
 }

 private static String httpGet(String url,String referer,int timeoutMs)throws IOException{
  Map<String,String> h=new HashMap<>();
  h.put("User-Agent",BiliClient.CHROME_UA);
  if(referer!=null)h.put("Referer",referer);
  return httpGetWithHeaders(url,h,timeoutMs);
 }

 private static String httpGetWithHeaders(String url,Map<String,String> headers,int timeoutMs)throws IOException{
  HttpURLConnection c=null;
  try{
   c=(HttpURLConnection)new URL(url).openConnection();
   c.setRequestMethod("GET");c.setConnectTimeout(timeoutMs);c.setReadTimeout(timeoutMs);
   for(Map.Entry<String,String> e:headers.entrySet())c.setRequestProperty(e.getKey(),e.getValue());
   int code=c.getResponseCode();
   if(code<200 || code>=300)throw new IOException("HTTP "+code);
   return readUtf8(c.getInputStream());
  }finally{if(c!=null)c.disconnect();}
 }

 private static String httpPostForm(String url,String formBody,String referer,int timeoutMs)throws IOException{
  return httpPost(url,formBody,"application/x-www-form-urlencoded; charset=UTF-8",referer,timeoutMs);
 }

 private static String httpPostJson(String url,String jsonBody,String referer,int timeoutMs)throws IOException{
  return httpPost(url,jsonBody,"application/json; charset=UTF-8",referer,timeoutMs);
 }

 private static String httpPost(String url,String body,String contentType,String referer,int timeoutMs)throws IOException{
  HttpURLConnection c=null;
  try{
   byte[] bytes=body.getBytes(StandardCharsets.UTF_8);
   c=(HttpURLConnection)new URL(url).openConnection();
   c.setRequestMethod("POST");c.setDoOutput(true);
   c.setConnectTimeout(timeoutMs);c.setReadTimeout(timeoutMs);
   c.setRequestProperty("User-Agent",BiliClient.CHROME_UA);
   c.setRequestProperty("Content-Type",contentType);
   if(referer!=null)c.setRequestProperty("Referer",referer);
   try(OutputStream os=c.getOutputStream()){os.write(bytes);}
   int code=c.getResponseCode();
   if(code<200 || code>=300)throw new IOException("HTTP "+code);
   return readUtf8(c.getInputStream());
  }finally{if(c!=null)c.disconnect();}
 }

 private static String readUtf8(InputStream in)throws IOException{
  ByteArrayOutputStream out=new ByteArrayOutputStream();
  byte[] buf=new byte[8192];int n;
  while((n=in.read(buf))!=-1){
   out.write(buf,0,n);
   if(out.size()>10*1024*1024)throw new IOException("歌单响应过大");
  }
  return out.toString("UTF-8");
 }
}
