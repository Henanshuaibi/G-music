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
 * 1. 支持一键链接直连导入：网易云音乐（含个人主页多歌单）、QQ 音乐、波点音乐、酷我音乐、酷狗音乐（概念版/分享页/专题/酷狗码）、汽水音乐、咪咕音乐、B站公开收藏夹；
 * 2. 支持万能文本批量导入：适配 Apple Music / Spotify / 私密歌单 / 相册截屏提字等任意来源；
 * 3. 导入时秒级拉取元数据与高清封面，播放时按需并行双源（油管 + B站）精准匹配原版音轨并持久缓存，支持下一首提前静默预解析与手动一键换音源。
 */
public final class PlaylistImporter {
 private static final String CACHE_PREFS="auto_sources";
 private static final int MAX_IMPORT_TRACKS=3000;
 private static final String MOBILE_UA="Mozilla/5.0 (iPhone; CPU iPhone OS 16_6 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/16.6 Mobile/15E148 Safari/604.1";
 private static final String KUGOU_WEB_KEY="NVPh5oo715z5DIWAeQlhMDsWXXQV4hwt";

 private static final Pattern URL_RE=Pattern.compile("https?://[^\\s\\u4e00-\\u9fa5\\u3000-\\u303f\\uff00-\\uffef\"'<>`()\\[\\]{}]+",Pattern.CASE_INSENSITIVE);
 private static final Pattern BARE_URL_RE=Pattern.compile("(?i)(?:^|[^A-Za-z0-9._-])((?:163cn\\.tv|y\\.music\\.163\\.com|music\\.163\\.com|c\\d?\\.y\\.qq\\.com|i\\.y\\.qq\\.com|y\\.qq\\.com|t\\d?\\.kugou\\.com|kg3\\.cn|m\\.kugou\\.com|m3ws\\.kugou\\.com|www\\.kugou\\.com|t\\.kuwo\\.cn|h5app\\.kuwo\\.cn|m\\.kuwo\\.cn|www\\.kuwo\\.cn|bd\\.kuwo\\.cn|bodian\\.kuwo\\.cn|bodian-oia\\.kuwo\\.cn|qishui\\.douyin\\.com|music\\.douyin\\.com|qishui\\.com|b23\\.tv|music\\.migu\\.cn|c\\.migu\\.cn)/[^\\s\\u4e00-\\u9fa5\\u3000-\\u303f\\uff00-\\uffef\"'<>`()\\[\\]{}]+)");

 private static final Pattern NE_PLAYLIST_RE=Pattern.compile("(?:music\\.163\\.com/(?:#/|m/)?playlist\\?(?:[^#\\s]*&)?id=|music\\.163\\.com/playlist/)(\\d+)",Pattern.CASE_INSENSITIVE);
 private static final Pattern NE_USER_RE=Pattern.compile("music\\.163\\.com/(?:#/|m/)?user/home\\?(?:[^#\\s]*&)?id=(\\d+)",Pattern.CASE_INSENSITIVE);
 private static final Pattern QQ_PLAYLIST_RE=Pattern.compile("(?:y\\.qq\\.com/n/(?:ryqq(?:_v\\d+)?|yqq)/(?:playlist|playsquare)/|y\\.qq\\.com/[^\\s]*?(?:taoge|playlist)[^\\s]*?[?&#](?:id|disstid|dissid|tid|playlist_id)=|[?&#](?:disstid|dissid)=)(\\d{5,18})",Pattern.CASE_INSENSITIVE);
 private static final Pattern BODIAN_HOST_RE=Pattern.compile("(?:h5app\\.kuwo\\.cn/m/(?:uat_)?bodian|bodian(?:-oia)?\\.kuwo\\.cn|bd\\.kuwo\\.cn)",Pattern.CASE_INSENSITIVE);
 private static final Pattern KUWO_PLAYLIST_RE=Pattern.compile("kuwo\\.cn/(?:[^\\s?#]*/)?(?:playlist_detail|playlist)/(\\d{4,18})|kuwo\\.cn/[^\\s]*?[?&#](?:playlistId|pid|id)=(\\d{4,18})",Pattern.CASE_INSENSITIVE);
 private static final Pattern KUGOU_COLLECTION_RE=Pattern.compile("(?:[?&#]global_specialid=|\\b)(collection_\\d+_\\d+_\\d+_\\d+)\\b",Pattern.CASE_INSENSITIVE);
 private static final Pattern KUGOU_GCID_RE=Pattern.compile("(?:songlist/|src_cid=|gid=)?(gcid_[A-Za-z0-9]{6,32})",Pattern.CASE_INSENSITIVE);
 private static final Pattern KUGOU_RAW_CID_RE=Pattern.compile("[?&#]src_cid=([A-Za-z0-9]{10,24})",Pattern.CASE_INSENSITIVE);
 private static final Pattern KUGOU_SPECIAL_RE=Pattern.compile("(?:special/single/|plist/list/|specialid=)(\\d{4,15})",Pattern.CASE_INSENSITIVE);
 private static final Pattern KUGOU_CHAIN_RE=Pattern.compile("[?&#]chain=([A-Za-z0-9_-]{4,64})",Pattern.CASE_INSENSITIVE);
 private static final Pattern KUGOU_CODE_RE=Pattern.compile("(?:酷狗码|歌单码)[^0-9]{0,8}(\\d{6,10})|酷狗[^\\n]{0,28}?(\\d{7,10})");
 private static final Pattern QISHUI_PLAYLIST_RE=Pattern.compile("(?:qishui|music\\.douyin\\.com/qishui)[^\\s]*?(?:[?&#](?:playlist_id|playlistId|id)=|/(?:share/)?playlist/)(\\d{6,22})",Pattern.CASE_INSENSITIVE);
 private static final Pattern MIGU_PLAYLIST_RE=Pattern.compile("migu\\.cn/(?:[^\\s]*?/playlist/|[^\\s]*?[?&#](?:playlistId|id)=)(\\d{5,18})",Pattern.CASE_INSENSITIVE);
 private static final Pattern BILI_FAV_RE=Pattern.compile("(?:favlist\\?(?:[^#\\s]*&)?fid=|medialist/detail/ml|[?&#]media_id=)(\\d+)",Pattern.CASE_INSENSITIVE);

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
  public final int bitrateKbps;
  public final Map<String,String> headers;
  public final List<String> backupUrls;
  public ResolvedMedia(String resolvedUrl,String mediaUrl,String mime,Map<String,String> headers,String picUrl){
   this(resolvedUrl,mediaUrl,mime,headers,picUrl,0,Collections.emptyList());
  }
  public ResolvedMedia(String resolvedUrl,String mediaUrl,String mime,Map<String,String> headers,String picUrl,int bitrateKbps){
   this(resolvedUrl,mediaUrl,mime,headers,picUrl,bitrateKbps,Collections.emptyList());
  }
  public ResolvedMedia(String resolvedUrl,String mediaUrl,String mime,Map<String,String> headers,String picUrl,int bitrateKbps,List<String> backupUrls){
   this.resolvedUrl=resolvedUrl;this.mediaUrl=mediaUrl;this.mime=mime;
   this.headers=headers==null?Collections.emptyMap():headers;
   this.picUrl=picUrl==null?"":picUrl;
   this.bitrateKbps=Math.max(0,bitrateKbps);
   this.backupUrls=backupUrls==null?Collections.emptyList():new ArrayList<>(backupUrls);
  }
 }

 private PlaylistImporter(){}

 public static boolean isAutoSource(String url){
  return url!=null && url.startsWith("auto:");
 }

 // ---- Persistent resolved source cache for auto: tracks ----

 private static final String MANUAL_SOURCE_PREFIX="manual:";

 public static String getCachedSource(Context c,String autoUrl){
  String raw=getRawCachedSource(c,autoUrl);
  return raw.startsWith(MANUAL_SOURCE_PREFIX)?raw.substring(MANUAL_SOURCE_PREFIX.length()):raw;
 }

 static String getRawCachedSource(Context c,String autoUrl){
  if(c==null || !isAutoSource(autoUrl))return "";
  return c.getSharedPreferences(CACHE_PREFS,0).getString(autoUrl,"");
 }

 public static void putManualSource(Context c,String autoUrl,String resolvedUrl){
  if(c==null || !isAutoSource(autoUrl) || resolvedUrl==null || resolvedUrl.isEmpty())return;
  putCachedSource(c,autoUrl,MANUAL_SOURCE_PREFIX+resolvedUrl);
 }

 public static void putCachedSource(Context c,String autoUrl,String resolvedUrl){
  if(c==null || !isAutoSource(autoUrl) || resolvedUrl==null || resolvedUrl.isEmpty())return;
  SharedPreferences p=c.getSharedPreferences(CACHE_PREFS,0);
  Map<String,?> all=p.getAll();
  SharedPreferences.Editor ed=p.edit();
  if(all.size()>1500){
   int drop=all.size()/2;
   for(String k:all.keySet()){if(drop--<=0)break;ed.remove(k);}
  }
  ed.putString(autoUrl,resolvedUrl).apply();
 }

 public static void clearCachedSource(Context c,String autoUrl){
  if(c==null || !isAutoSource(autoUrl))return;
  c.getSharedPreferences(CACHE_PREFS,0).edit().remove(autoUrl).apply();
 }

 // ---- Link & Text Import Entry Points ----

 public static String extractFirstUrl(String raw){
  if(raw==null)return null;
  Matcher m=URL_RE.matcher(raw);
  if(m.find())return cleanExtractedUrl(m.group());
  Matcher bare=BARE_URL_RE.matcher(raw);
  if(bare.find())return "https://"+cleanExtractedUrl(bare.group(1));
  return null;
 }

 private static String cleanExtractedUrl(String u){
  return u==null?null:u.replaceAll("[.,;:!?@]+$","");
 }

 private static boolean isRecognizedTargetUrl(String cur){
  if(cur==null || cur.isEmpty())return false;
  if(NE_PLAYLIST_RE.matcher(cur).find() || NE_USER_RE.matcher(cur).find()
   || QQ_PLAYLIST_RE.matcher(cur).find()
   || KUWO_PLAYLIST_RE.matcher(cur).find()
   || KUGOU_COLLECTION_RE.matcher(cur).find()
   || KUGOU_GCID_RE.matcher(cur).find()
   || KUGOU_RAW_CID_RE.matcher(cur).find()
   || KUGOU_SPECIAL_RE.matcher(cur).find()
   || KUGOU_CHAIN_RE.matcher(cur).find()
   || QISHUI_PLAYLIST_RE.matcher(cur).find()
   || MIGU_PLAYLIST_RE.matcher(cur).find()
   || BILI_FAV_RE.matcher(cur).find())return true;
  String low=cur.toLowerCase(Locale.ROOT);
  return low.contains("zlist.html");
 }

 /** Resolves short-link redirects (163cn.tv, c6.y.qq.com, t1.kugou.com, kg3.cn, t.kuwo.cn, qishui.douyin.com/s/, b23.tv, c.migu.cn) over HTTPS. */
 public static String resolveRedirectUrl(String rawUrl){
  if(rawUrl==null || rawUrl.trim().isEmpty())return "";
  String cur=upgradeHttps(rawUrl.trim());
  for(int step=0;step<8;step++){
   if(isRecognizedTargetUrl(cur))return cur;
   HttpURLConnection c=null;
   try{
    URL u=new URL(cur);
    if(!"https".equalsIgnoreCase(u.getProtocol()))break;
    c=(HttpURLConnection)u.openConnection();
    c.setInstanceFollowRedirects(false);
    c.setConnectTimeout(7500);c.setReadTimeout(7500);
    c.setRequestProperty("User-Agent",MOBILE_UA);
    int code=c.getResponseCode();
    if(code>=300 && code<400){
     String loc=c.getHeaderField("Location");
     if(loc==null || loc.trim().isEmpty())break;
     String next=upgradeHttps(new URL(u,loc.trim()).toString());
     if(next.equals(cur))break;
     cur=next;
    }else if(code==200){
     String html=readUtf8Limited(c.getInputStream(),40000);
     String jump=extractHtmlRedirectTarget(cur,html);
     if(jump==null || jump.equals(cur))break;
     cur=upgradeHttps(jump);
    }else break;
   }catch(Exception ignored){break;}
   finally{if(c!=null)c.disconnect();}
  }
  return cur;
 }

 private static String extractHtmlRedirectTarget(String baseUrl,String html){
  if(html==null || html.isEmpty())return null;
  Matcher m=Pattern.compile("(?i)content=[\"']\\d+\\s*;\\s*url=([^\"'\\s>]+)[\"']").matcher(html);
  if(m.find())return resolveRelative(baseUrl,m.group(1));
  m=Pattern.compile("(?i)(?:window\\.)?location(?:\\.href|\\.replace)?\\s*(?:=|\\()\\s*[\"'](https?://[^\"'\\s]+)[\"']").matcher(html);
  if(m.find())return m.group(1);
  m=KUGOU_COLLECTION_RE.matcher(html);
  if(m.find())return "https://m.kugou.com/songlist/?global_specialid="+m.group(1);
  m=KUGOU_GCID_RE.matcher(html);
  if(m.find())return "https://m.kugou.com/songlist/"+m.group(1)+"/";
  return null;
 }

 private static String resolveRelative(String baseUrl,String rel){
  try{return new URL(new URL(baseUrl),rel.trim()).toString();}catch(Exception e){return null;}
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
  String json=httpGet("https://music.163.com/api/user/playlist?uid="+uid+"&limit=100","https://music.163.com/",10000);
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

 /** Smart unified entry: auto-detects NetEase / QQ / Bodian / KuWo / Kugou / Qishui / Migu / Bilibili favlist URL, Kugou code, or multi-line text song list. */
 public static ImportedPlaylist importFromInput(String rawInput,String customName,Progress progress)throws Exception{
  if(rawInput==null || rawInput.trim().isEmpty())throw new IllegalArgumentException("请粘贴歌单分享链接，或每行一首的歌单文字");
  String trimmed=rawInput.trim();
  String url=extractFirstUrl(trimmed);
  int nonEmptyLines=countNonEmptyLines(trimmed);

  if(url!=null && nonEmptyLines<=12){
   if(progress!=null)progress.onProgress("正在解析分享链接…");
   String finalUrl=resolveRedirectUrl(url);
   Matcher m;
   if((m=NE_PLAYLIST_RE.matcher(finalUrl)).find()){
    return fetchNeteasePlaylist(parseLongSafe(m.group(1),0L),customName,progress);
   }
   if((m=QQ_PLAYLIST_RE.matcher(finalUrl)).find()){
    return fetchQqPlaylist(m.group(1),customName,progress);
   }
   if(BODIAN_HOST_RE.matcher(finalUrl).find()){
    String[] bodian=extractBodianIdAndSource(finalUrl);
    if(bodian!=null)return fetchBodianPlaylist(bodian[0],bodian[1],customName,progress);
   }
   if((m=KUWO_PLAYLIST_RE.matcher(finalUrl)).find()){
    String pid=m.group(1)!=null?m.group(1):m.group(2);
    String src=extractQueryParam(finalUrl,"source");
    if(finalUrl.toLowerCase(Locale.ROOT).contains("bodian") || !src.isEmpty()){
     return fetchBodianPlaylist(pid,src,customName,progress);
    }
    return fetchKuwoPlaylist(pid,customName,progress);
   }
   String low=finalUrl.toLowerCase(Locale.ROOT);
   if(low.contains("kugou.com") || low.contains("kg3.cn") || KUGOU_COLLECTION_RE.matcher(finalUrl).find() || KUGOU_GCID_RE.matcher(finalUrl).find()){
    return fetchKugouFromUrl(finalUrl,customName,progress);
   }
   if((m=QISHUI_PLAYLIST_RE.matcher(finalUrl)).find()){
    return fetchQishuiPlaylist(m.group(1),customName,progress);
   }
   if((m=MIGU_PLAYLIST_RE.matcher(finalUrl)).find()){
    return fetchMiguPlaylist(m.group(1),customName,progress);
   }
   if((m=BILI_FAV_RE.matcher(finalUrl)).find()){
    return fetchBiliFavlist(m.group(1),customName,progress);
   }
   if(NE_USER_RE.matcher(finalUrl).find()){
    throw new IOException("检测到网易云个人主页链接，请直接粘入主页链接后在弹窗中勾选导入");
   }
   if(low.contains("spotify.com") || low.contains("music.apple.com")){
    throw new IOException("海外平台链接暂不支持直连拉取。\n小技巧：把歌单截屏后，用手机相册长按「提取文字」复制全部歌名，直接粘贴到这里即可一键批量导入！");
   }
   if(low.contains("qishui") || low.contains("douyin.com")){
    throw new IOException("未能从该汽水/抖音链接中解析出歌单 ID（可能为单曲链接或短链已过期），请在汽水音乐歌单页点「分享 → 复制链接」后重试。");
   }
   if(low.contains("kuwo.cn") || low.contains("bodian")){
    throw new IOException("未能从该波点/酷我链接中识别出歌单编号，请确认复制的是「歌单」分享链接（非单曲或用户主页）。");
   }
   if(nonEmptyLines<=2){
    throw new IOException("暂未识别出支持的平台歌单链接（当前支持网易云 / QQ / 波点 / 酷我 / 酷狗 / 汽水 / 咪咕 / B站收藏夹）。\n其他软件可复制或截屏提取「歌名 - 歌手」列表粘贴进来批量导入！");
   }
  }

  // Raw Kugou collection_ / gcid_ token or Kugou share code without URL
  if(nonEmptyLines<=4){
   Matcher cm=KUGOU_COLLECTION_RE.matcher(trimmed);
   if(cm.find())return fetchKugouCollection(cm.group(1),0,customName,progress);
   Matcher gm=KUGOU_GCID_RE.matcher(trimmed);
   if(gm.find())return fetchKugouSonglistH5(gm.group(1),customName,progress);
   Matcher kgCode=KUGOU_CODE_RE.matcher(trimmed);
   if(kgCode.find()){
    String code=kgCode.group(1)!=null?kgCode.group(1):kgCode.group(2);
    if(code!=null && !code.isEmpty())return fetchKugouCode(code,customName,progress);
   }
  }

  if(progress!=null)progress.onProgress("正在识别歌单文本…");
  return parseTextPlaylist(trimmed,customName);
 }

 // ---- NetEase Cloud Music Playlist ----

 public static ImportedPlaylist fetchNeteasePlaylist(long playlistId,String customName,Progress progress)throws Exception{
  if(playlistId<=0)throw new IOException("网易云歌单编号无效");
  if(progress!=null)progress.onProgress("正在读取网易云歌单目录…");
  JSONObject pl=null;
  String form="id="+playlistId+"&n=100000&s=8";
  String[] postUrls={
   "https://music.163.com/api/v6/playlist/detail",
   "https://interface.music.163.com/api/v6/playlist/detail",
   "https://music.163.com/api/v3/playlist/detail"
  };
  for(String endpoint:postUrls){
   try{
    String raw=httpPostForm(endpoint,form,"https://music.163.com/",10000);
    JSONObject root=new JSONObject(raw);
    if(root.optInt("code",0)==200 && root.optJSONObject("playlist")!=null){
     pl=root.optJSONObject("playlist");break;
    }
   }catch(Exception ignored){}
  }
  if(pl==null){
   String detailRaw=httpGet("https://music.163.com/api/v6/playlist/detail?id="+playlistId+"&n=1000","https://music.163.com/",10000);
   JSONObject root=new JSONObject(detailRaw);
   pl=root.optJSONObject("playlist");
  }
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

  final int batchSize=300;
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
    String songRaw=httpPostForm("https://music.163.com/api/v3/song/detail",body,"https://music.163.com/",12000);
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
  Set<String> seen=new HashSet<>();
  String plName="";
  try{
   Map<String,String> h=new HashMap<>();
   h.put("User-Agent",BiliClient.CHROME_UA);
   h.put("Origin","https://y.qq.com");
   h.put("Referer","https://y.qq.com/n/ryqq/playlist/"+disstid);
   String raw=stripJsonp(httpGetWithHeaders("https://c.y.qq.com/qzone/fcg-bin/fcg_ucc_getcdinfo_byids_cp.fcg?type=1&json=1&utf8=1&onlysong=0&new_format=1&disstid="+disstid+"&loginUin=0&hostUin=0&format=json&platform=yqq.json&needNewCode=0",h,10000));
   JSONObject root=new JSONObject(raw);
   JSONArray cds=root.optJSONArray("cdlist");
   if(cds!=null && cds.length()>0){
    JSONObject cd=cds.getJSONObject(0);
    plName=cd.optString("dissname","").trim();
    parseQqSongList(cd.optJSONArray("songlist"),out,covers,seen);
   }
  }catch(Exception ignored){}

  // Fallback & large-playlist pagination via u.y.qq.com/cgi-bin/musicu.fcg
  if(out.isEmpty()){
   try{
    long did=Long.parseLong(disstid);
    int begin=0;
    final int pageSize=500;
    for(int p=0;p<6 && out.size()<MAX_IMPORT_TRACKS;p++){
     if(p>0 && progress!=null)progress.onProgress("正在读取 QQ 音乐歌单（已读取 "+out.size()+" 首）…");
     JSONObject param=new JSONObject().put("disstid",did).put("userinfo",1).put("tag",1).put("is_pc",1).put("song_begin",begin).put("song_num",pageSize).put("onlysonglist",p>0?1:0);
     JSONObject payload=new JSONObject().put("req_0",new JSONObject().put("module","music.srfDissInfo.aiDissInfo").put("method","uniform_get_Dissinfo").put("param",param));
     String raw=httpPostJson("https://u.y.qq.com/cgi-bin/musicu.fcg",payload.toString(),"https://y.qq.com/",10000);
     JSONObject data=new JSONObject(raw).optJSONObject("req_0");
     JSONObject d=data==null?null:data.optJSONObject("data");
     if(d==null)break;
     JSONObject dir=d.optJSONObject("dirinfo");
     if(dir!=null && plName.isEmpty())plName=dir.optString("title","").trim();
     JSONArray list=d.optJSONArray("songlist");
     if(list==null || list.length()==0)break;
     int before=out.size();
     parseQqSongList(list,out,covers,seen);
     int total=d.optInt("total_song_num",0);
     begin+=list.length();
     if(out.size()==before || list.length()<pageSize || (total>0 && begin>=total))break;
    }
   }catch(Exception ignored){}
  }
  if(out.isEmpty())throw new IOException("未读取到该 QQ 音乐歌单歌曲（若是私密歌单或「我喜欢」受隐私限制，可先设为公开或新建公开歌单导入）");
  String finalName=(customName!=null && !customName.trim().isEmpty())?customName.trim():(plName.isEmpty()?"QQ 音乐歌单":plName);
  return new ImportedPlaylist(finalName,"QQ 音乐",out,covers);
 }

 static void parseQqSongList(JSONArray list,ArrayList<PlayerService.Track> out,Map<String,String> covers){
  parseQqSongList(list,out,covers,new HashSet<>());
 }

 private static void parseQqSongList(JSONArray list,ArrayList<PlayerService.Track> out,Map<String,String> covers,Set<String> seen){
  if(list==null)return;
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

 // ---- Bodian Music (波点音乐) Playlist ----

 static String[] extractBodianIdAndSource(String url){
  if(url==null || url.isEmpty())return null;
  String pid=extractQueryParam(url,"playlistId");
  if(pid.isEmpty())pid=extractQueryParam(url,"pid");
  if(pid.isEmpty())pid=extractQueryParam(url,"id");
  if(pid.isEmpty()){
   Matcher m=Pattern.compile("/(?:playlist_detail|playlist|collection)/(\\d{4,18})",Pattern.CASE_INSENSITIVE).matcher(url);
   if(m.find())pid=m.group(1);
  }
  if(!pid.matches("\\d{4,18}"))return null;
  String source=extractQueryParam(url,"source");
  return new String[]{pid,source};
 }

 public static ImportedPlaylist fetchBodianPlaylist(String pid,String sourceHint,String customName,Progress progress)throws Exception{
  if(pid==null || !pid.matches("\\d+"))throw new IOException("波点音乐歌单编号无效");
  if(progress!=null)progress.onProgress("正在读取波点音乐歌单…");

  LinkedHashSet<String> sources=new LinkedHashSet<>();
  if(sourceHint!=null && sourceHint.matches("\\d+"))sources.add(sourceHint);
  sources.add("5");sources.add("4");sources.add("3");sources.add("1");sources.add("2");

  Map<String,String> hdrs=new HashMap<>();
  hdrs.put("User-Agent",MOBILE_UA);
  hdrs.put("plat","h5");
  hdrs.put("Referer","https://h5app.kuwo.cn/");

  ArrayList<PlayerService.Track> out=new ArrayList<>();
  Map<String,String> covers=new HashMap<>();
  Set<String> seen=new HashSet<>();
  String plName="";

  for(String src:sources){
   try{
    String firstRaw=httpGetWithHeaders("https://bd-api.kuwo.cn/api/service/playlist/"+pid+"/musicList?source="+src+"&pn=1&rn=100",hdrs,10000);
    JSONObject first=new JSONObject(firstRaw);
    if(first.optInt("code",-1)!=200)continue;
    JSONObject data=first.optJSONObject("data");
    JSONArray list=data==null?null:data.optJSONArray("list");
    if(list==null || list.length()==0)continue;

    // Found the right source: also fetch playlist title
    try{
     String infoRaw=httpGetWithHeaders("https://bd-api.kuwo.cn/api/service/playlist/info/"+pid+"?source="+src,hdrs,6000);
     JSONObject infoData=new JSONObject(infoRaw).optJSONObject("data");
     if(infoData!=null)plName=infoData.optString("name",infoData.optString("title","")).trim();
    }catch(Exception ignored){}

    parseBodianSongList(list,out,covers,seen);
    int total=data.optInt("total",0);
    for(int pn=2;pn<=30 && out.size()<MAX_IMPORT_TRACKS;pn++){
     if(total>0 && out.size()>=total)break;
     if(list.length()<100)break;
     if(progress!=null)progress.onProgress("正在读取波点歌单第 "+pn+" 页（已读取 "+out.size()+" 首）…");
     String raw=httpGetWithHeaders("https://bd-api.kuwo.cn/api/service/playlist/"+pid+"/musicList?source="+src+"&pn="+pn+"&rn=100",hdrs,10000);
     JSONObject d=new JSONObject(raw).optJSONObject("data");
     list=d==null?null:d.optJSONArray("list");
     if(list==null || list.length()==0)break;
     int before=out.size();
     parseBodianSongList(list,out,covers,seen);
     if(out.size()==before)break;
    }
    if(!out.isEmpty())break;
   }catch(Exception ignored){}
  }

  if(!out.isEmpty()){
   String finalName=(customName!=null && !customName.trim().isEmpty())?customName.trim():(plName.isEmpty()?"波点音乐歌单":plName);
   return new ImportedPlaylist(finalName,"波点音乐",out,covers);
  }
  // Fallback to Kuwo playlist API (Bodian shares Kuwo's backend catalog)
  try{
   ImportedPlaylist kw=fetchKuwoPlaylist(pid,customName,progress);
   return new ImportedPlaylist(kw.name,"波点音乐",kw.tracks,kw.coverUrls);
  }catch(Exception ignored){}
  throw new IOException("未读取到该波点音乐歌单歌曲（请确认歌单已公开，而非私密歌单）");
 }

 static void parseBodianSongList(JSONArray list,ArrayList<PlayerService.Track> out,Map<String,String> covers,Set<String> seen){
  if(list==null)return;
  for(int i=0;i<list.length() && out.size()<MAX_IMPORT_TRACKS;i++){
   JSONObject m=list.optJSONObject(i);if(m==null)continue;
   String name=unescapeHtml(m.optString("name",m.optString("songName",""))).trim();
   if(name.isEmpty())continue;
   String artist=joinNames(m.optJSONArray("artists"),"name");
   if(artist.isEmpty())artist=unescapeHtml(m.optString("artist","")).replace("&"," / ").trim();
   int dur=Math.max(0,m.optInt("duration",0))*1000;
   String id=String.valueOf(m.optLong("id",m.optLong("rid",i+1)));
   String url="auto:bd:"+id;
   if(!seen.add(url))continue;
   out.add(new PlayerService.Track(name,artist.isEmpty()?"波点音乐":artist,url,dur));
   String pic=CoverArt.normalizeImageUrl(m.optString("albumPic",m.optString("pic","")));
   if(!pic.isEmpty())covers.put(url,pic);
  }
 }

 // ---- KuWo Playlist ----

 public static ImportedPlaylist fetchKuwoPlaylist(String pid,String customName,Progress progress)throws Exception{
  if(pid==null || !pid.matches("\\d+"))throw new IOException("酷我歌单编号无效");
  if(progress!=null)progress.onProgress("正在读取酷我歌单…");
  ArrayList<PlayerService.Track> out=new ArrayList<>();
  Map<String,String> covers=new HashMap<>();
  Set<String> seen=new HashSet<>();
  String plName="";

  // Primary: m.kuwo.cn/newh5app/wapi (no CSRF token required, returns full list + covers)
  try{
   Map<String,String> h=new HashMap<>();
   h.put("User-Agent",MOBILE_UA);
   h.put("Referer","https://m.kuwo.cn/newh5app/playlist_detail/"+pid);
   for(int pn=1;pn<=30 && out.size()<MAX_IMPORT_TRACKS;pn++){
    if(pn>1 && progress!=null)progress.onProgress("正在读取酷我歌单第 "+pn+" 页（已读取 "+out.size()+" 首）…");
    String raw=httpGetWithHeaders("https://m.kuwo.cn/newh5app/wapi/api/www/playlist/playListInfo?pid="+pid+"&pn="+pn+"&rn=100",h,10000);
    JSONObject root=new JSONObject(raw);
    if(root.optInt("code",-1)!=200)break;
    JSONObject data=root.optJSONObject("data");if(data==null)break;
    if(plName.isEmpty())plName=unescapeHtml(data.optString("name",data.optString("title",""))).trim();
    JSONArray list=data.optJSONArray("musicList");
    if(list==null || list.length()==0)break;
    int before=out.size();
    for(int i=0;i<list.length() && out.size()<MAX_IMPORT_TRACKS;i++){
     JSONObject m=list.optJSONObject(i);if(m==null)continue;
     String name=unescapeHtml(m.optString("name","")).trim();if(name.isEmpty())continue;
     String artist=unescapeHtml(m.optString("artist","酷我")).replace("&"," / ").trim();
     int dur=Math.max(0,m.optInt("duration",0))*1000;
     String id=String.valueOf(m.optLong("rid",m.optLong("id",i+1)));
     String url="auto:kw:"+id;
     if(!seen.add(url))continue;
     out.add(new PlayerService.Track(name,artist.isEmpty()?"酷我":artist,url,dur));
     String pic=CoverArt.normalizeImageUrl(m.optString("albumpic",m.optString("pic","")));
     if(!pic.isEmpty())covers.put(url,pic);
    }
    int total=data.optInt("total",0);
    if(out.size()==before || list.length()<100 || (total>0 && out.size()>=total))break;
   }
  }catch(Exception ignored){}

  // Fallback: nplserver.kuwo.cn/pl.svc WITH required vipver & newver params
  if(out.isEmpty()){
   try{
    for(int pn=0;pn<10 && out.size()<MAX_IMPORT_TRACKS;pn++){
     String raw=httpGet("https://nplserver.kuwo.cn/pl.svc?op=getlistinfo&pid="+pid+"&pn="+pn+"&rn=300&encode=utf8&keyset=pl2012&identity=kuwo&pcmp4=1&vipver=MUSIC_9.0.5.0_W1&newver=1","https://www.kuwo.cn/",10000);
     JSONObject root=new JSONObject(raw);
     if(plName.isEmpty())plName=unescapeHtml(root.optString("title","")).trim();
     JSONArray list=root.optJSONArray("musiclist");
     if(list==null || list.length()==0)break;
     int before=out.size();
     for(int i=0;i<list.length() && out.size()<MAX_IMPORT_TRACKS;i++){
      JSONObject m=list.optJSONObject(i);if(m==null)continue;
      String name=unescapeHtml(m.optString("name","")).trim();if(name.isEmpty())continue;
      String artist=unescapeHtml(m.optString("artist","酷我")).replace("&"," / ").trim();
      int dur=Math.max(0,m.optInt("duration",0))*1000;
      String id=m.optString("id",String.valueOf(i+1)).replaceAll("[^0-9A-Za-z_-]","");
      if(id.isEmpty())id=String.valueOf(i+1);
      String url="auto:kw:"+id;
      if(seen.add(url))out.add(new PlayerService.Track(name,artist.isEmpty()?"酷我":artist,url,dur));
     }
     int total=root.optInt("total",0);
     if(out.size()==before || list.length()<300 || (total>0 && out.size()>=total))break;
    }
   }catch(Exception ignored){}
  }

  if(out.isEmpty())throw new IOException("未读取到该酷我歌单歌曲（可能已失效或未公开）");
  String finalName=(customName!=null && !customName.trim().isEmpty())?customName.trim():(plName.isEmpty()?"酷我歌单":plName);
  return new ImportedPlaylist(finalName,"酷我音乐",out,covers);
 }

 // ---- Kugou Music (酷狗音乐 / 酷狗概念版) Playlist ----

 public static ImportedPlaylist fetchKugouFromUrl(String url,String customName,Progress progress)throws Exception{
  Matcher m;
  if((m=KUGOU_COLLECTION_RE.matcher(url)).find()){
   int spId=(int)parseLongSafe(extractQueryParam(url,"specialid"),0L);
   return fetchKugouCollection(m.group(1),spId,customName,progress);
  }
  if((m=KUGOU_GCID_RE.matcher(url)).find()){
   return fetchKugouSonglistH5(m.group(1),customName,progress);
  }
  if((m=KUGOU_RAW_CID_RE.matcher(url)).find()){
   String cid=m.group(1);
   return fetchKugouSonglistH5(cid.startsWith("gcid_")?cid:("gcid_"+cid),customName,progress);
  }
  if((m=KUGOU_SPECIAL_RE.matcher(url)).find()){
   return fetchKugouSpecial(m.group(1),customName,progress);
  }
  if((m=KUGOU_CHAIN_RE.matcher(url)).find()){
   return fetchKugouChain(m.group(1),customName,progress);
  }
  if(url.toLowerCase(Locale.ROOT).contains("zlist.html")){
   return fetchKugouZlist(url,customName,progress);
  }
  // Last attempt: fetch the H5 page itself to see if it embeds window.$output or collection_ / gcid_
  try{
   Map<String,String> h=new HashMap<>();
   h.put("User-Agent",MOBILE_UA);
   String html=httpGetWithHeaders(upgradeHttps(url),h,10000);
   if((m=KUGOU_COLLECTION_RE.matcher(html)).find())return fetchKugouCollection(m.group(1),0,customName,progress);
   if((m=KUGOU_GCID_RE.matcher(html)).find())return fetchKugouSonglistH5(m.group(1),customName,progress);
   ImportedPlaylist parsed=parseKugouOutputHtml(html,customName,progress);
   if(parsed!=null)return parsed;
  }catch(Exception ignored){}
  throw new IOException("该酷狗链接为个人登录态加密歌单（无公开标识）。\n解决方法：\n① 用「酷狗概念版」打开歌单点分享复制链接（含 collection_ / gcid_ 即可免登全量导入）；\n② 或在酷狗里把歌单设为公开后复制「酷狗码」粘贴到这里；\n③ 或截屏用相册长按提取文字整段粘贴。");
 }

 static String signKugouWeb(Map<String,String> params){
  ArrayList<String> keys=new ArrayList<>(params.keySet());
  Collections.sort(keys);
  StringBuilder sb=new StringBuilder(KUGOU_WEB_KEY);
  for(String k:keys)sb.append(k).append('=').append(params.get(k));
  sb.append(KUGOU_WEB_KEY);
  return md5Hex(sb.toString());
 }

 private static String buildSignedQuery(Map<String,String> params)throws UnsupportedEncodingException{
  String sig=signKugouWeb(params);
  StringBuilder qs=new StringBuilder();
  for(Map.Entry<String,String> e:params.entrySet()){
   if(qs.length()>0)qs.append('&');
   qs.append(URLEncoder.encode(e.getKey(),"UTF-8")).append('=').append(URLEncoder.encode(e.getValue(),"UTF-8"));
  }
  qs.append("&signature=").append(sig);
  return qs.toString();
 }

 public static ImportedPlaylist fetchKugouCollection(String collectionId,int specialId,String customName,Progress progress)throws Exception{
  if(progress!=null)progress.onProgress("正在读取酷狗集合歌单…");
  String plName="";
  Map<String,String> hdrs=new HashMap<>();
  hdrs.put("User-Agent",MOBILE_UA);
  hdrs.put("Referer","https://activity.kugou.com/");

  try{
   String nowMs=String.valueOf(System.currentTimeMillis());
   Map<String,String> ip=new LinkedHashMap<>();
   ip.put("srcappid","2919");ip.put("clientver","20000");ip.put("clienttime",nowMs);
   ip.put("mid",nowMs);ip.put("uuid",nowMs);ip.put("dfid","-");
   ip.put("specialid",String.valueOf(specialId));ip.put("global_specialid",collectionId);ip.put("sign","h5");
   String raw=httpGetWithHeaders("https://mobiles.kugou.com/v5/special/info_v2?"+buildSignedQuery(ip),hdrs,8000);
   JSONObject d=new JSONObject(raw).optJSONObject("data");
   if(d!=null)plName=d.optString("specialname","").trim();
  }catch(Exception ignored){}

  ArrayList<PlayerService.Track> out=new ArrayList<>();
  Map<String,String> covers=new HashMap<>();
  Set<String> seen=new HashSet<>();
  final int pageSize=100;
  for(int page=1;page<=30 && out.size()<MAX_IMPORT_TRACKS;page++){
   if(page>1 && progress!=null)progress.onProgress("正在读取酷狗歌单第 "+page+" 页（已读取 "+out.size()+" 首）…");
   String nowMs=String.valueOf(System.currentTimeMillis());
   Map<String,String> p=new LinkedHashMap<>();
   p.put("srcappid","2919");p.put("clientver","20000");p.put("clienttime",nowMs);
   p.put("mid",nowMs);p.put("uuid",nowMs);p.put("dfid","-");
   p.put("uid","0");p.put("appid","1058");p.put("token","");
   p.put("type","0");p.put("module","playlist");
   p.put("page",String.valueOf(page));p.put("pagesize",String.valueOf(pageSize));
   p.put("global_collection_id",collectionId);
   try{
    String raw=httpGetWithHeaders("https://pubsongscdn.kugou.com/v2/get_other_list_file?"+buildSignedQuery(p),hdrs,12000);
    JSONObject root=new JSONObject(raw);
    if(root.optInt("status",0)!=1)break;
    JSONObject data=root.optJSONObject("data");if(data==null)break;
    JSONArray batch=data.optJSONArray("info");
    if(batch==null || batch.length()==0)break;
    int before=out.size();
    parseKugouSongList(batch,out,covers,seen);
    int total=data.optInt("count",0);
    if(out.size()==before || batch.length()<pageSize || (total>0 && out.size()>=total))break;
   }catch(Exception e){
    if(out.isEmpty())break;
    break;
   }
  }

  // Secondary endpoint: mobiles.kugou.com/api/v5/special/song_v2
  if(out.isEmpty()){
   Map<String,String> h2=new HashMap<>();
   h2.put("User-Agent",MOBILE_UA);h2.put("Referer","https://m3ws.kugou.com/share/index.php");
   for(int page=1;page<=10 && out.size()<MAX_IMPORT_TRACKS;page++){
    String nowMs=String.valueOf(System.currentTimeMillis());
    h2.put("mid",nowMs);h2.put("dfid","-");h2.put("clienttime",nowMs);
    Map<String,String> p=new LinkedHashMap<>();
    p.put("appid","1058");p.put("global_specialid",collectionId);p.put("specialid",String.valueOf(specialId));
    p.put("plat","0");p.put("version","8000");p.put("page",String.valueOf(page));p.put("pagesize","300");
    p.put("srcappid","2919");p.put("clientver","20000");p.put("clienttime",nowMs);
    p.put("mid",nowMs);p.put("uuid",nowMs);p.put("dfid","-");
    try{
     String raw=httpGetWithHeaders("https://mobiles.kugou.com/api/v5/special/song_v2?"+buildSignedQuery(p),h2,12000);
     JSONObject data=new JSONObject(raw).optJSONObject("data");
     JSONArray batch=data==null?null:data.optJSONArray("info");
     if(batch==null || batch.length()==0)break;
     int before=out.size();
     parseKugouSongList(batch,out,covers,seen);
     if(out.size()==before || batch.length()<300)break;
    }catch(Exception ignored){break;}
   }
  }

  if(out.isEmpty())throw new IOException("未读取到该酷狗歌单歌曲（可能已设为私密或失效）");
  String finalName=(customName!=null && !customName.trim().isEmpty())?customName.trim():(plName.isEmpty()?"酷狗歌单":plName);
  return new ImportedPlaylist(finalName,"酷狗音乐",out,covers);
 }

 public static ImportedPlaylist fetchKugouSonglistH5(String gcid,String customName,Progress progress)throws Exception{
  if(progress!=null)progress.onProgress("正在解析酷狗分享页…");
  Map<String,String> hdrs=new HashMap<>();
  hdrs.put("User-Agent",MOBILE_UA);
  hdrs.put("Accept","text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8");
  String html=httpGetWithHeaders("https://m.kugou.com/songlist/"+gcid+"/",hdrs,12000);
  ImportedPlaylist res=parseKugouOutputHtml(html,customName,progress);
  if(res!=null)return res;
  throw new IOException("酷狗分享页未返回公开歌曲列表（可能已设为私密）");
 }

 private static ImportedPlaylist parseKugouOutputHtml(String html,String customName,Progress progress)throws Exception{
  String jsonStr=extractBalancedJsonAfter(html,"window.$output");
  if(jsonStr==null)return null;
  JSONObject output=new JSONObject(jsonStr);
  JSONObject info=output.optJSONObject("info");
  JSONObject listInfo=info==null?null:info.optJSONObject("listinfo");
  JSONArray songs=info==null?null:info.optJSONArray("songs");

  String encodeGic=output.optString("encode_gic","").trim();
  if(encodeGic.isEmpty() && listInfo!=null)encodeGic=listInfo.optString("global_collection_id","").trim();
  int totalCount=listInfo==null?0:listInfo.optInt("count",0);
  if(encodeGic.startsWith("collection_") && (songs==null || songs.length()<totalCount || songs.length()==0)){
   try{return fetchKugouCollection(encodeGic,0,customName,progress);}catch(Exception ignored){}
  }

  ArrayList<PlayerService.Track> out=new ArrayList<>();
  Map<String,String> covers=new HashMap<>();
  parseKugouSongList(songs,out,covers,new HashSet<>());
  if(out.isEmpty())return null;
  String plName=listInfo==null?"":listInfo.optString("name","").trim();
  String finalName=(customName!=null && !customName.trim().isEmpty())?customName.trim():(plName.isEmpty()?"酷狗歌单":plName);
  return new ImportedPlaylist(finalName,"酷狗音乐",out,covers);
 }

 public static ImportedPlaylist fetchKugouSpecial(String specialId,String customName,Progress progress)throws Exception{
  if(progress!=null)progress.onProgress("正在读取酷狗专题歌单…");
  Map<String,String> hdrs=new HashMap<>();
  hdrs.put("User-Agent",MOBILE_UA);
  hdrs.put("Referer","https://m.kugou.com/");
  String plName="";
  try{
   String infoRaw=httpGetWithHeaders("https://mobiles.kugou.com/api/v3/special/info?specialid="+specialId,hdrs,8000);
   JSONObject d=new JSONObject(infoRaw).optJSONObject("data");
   if(d!=null)plName=d.optString("specialname","").trim();
  }catch(Exception ignored){}

  ArrayList<PlayerService.Track> out=new ArrayList<>();
  Map<String,String> covers=new HashMap<>();
  Set<String> seen=new HashSet<>();
  for(int page=1;page<=15 && out.size()<MAX_IMPORT_TRACKS;page++){
   if(page>1 && progress!=null)progress.onProgress("正在读取酷狗专题第 "+page+" 页（已读取 "+out.size()+" 首）…");
   try{
    String raw=httpGetWithHeaders("https://mobiles.kugou.com/api/v3/special/song?specialid="+specialId+"&page="+page+"&pagesize=300&version=9108&area_code=1",hdrs,12000);
    JSONObject data=new JSONObject(raw).optJSONObject("data");
    JSONArray batch=data==null?null:data.optJSONArray("info");
    if(batch==null || batch.length()==0)break;
    int before=out.size();
    parseKugouSongList(batch,out,covers,seen);
    int total=data.optInt("total",0);
    if(out.size()==before || batch.length()<300 || (total>0 && out.size()>=total))break;
   }catch(Exception ignored){break;}
  }

  if(out.isEmpty()){
   try{
    String raw=httpGetWithHeaders("https://m.kugou.com/plist/list/"+specialId+"?json=true&page=1",hdrs,10000);
    JSONObject root=new JSONObject(raw);
    JSONObject infoObj=root.optJSONObject("info");
    JSONObject infoList=infoObj==null?null:infoObj.optJSONObject("list");
    if(infoList!=null && plName.isEmpty())plName=infoList.optString("specialname","").trim();
    JSONObject listWrap=root.optJSONObject("list");
    JSONObject inner=listWrap==null?null:listWrap.optJSONObject("list");
    parseKugouSongList(inner==null?null:inner.optJSONArray("info"),out,covers,seen);
   }catch(Exception ignored){}
  }

  if(out.isEmpty())throw new IOException("未读取到该酷狗专题歌单歌曲");
  String finalName=(customName!=null && !customName.trim().isEmpty())?customName.trim():(plName.isEmpty()?"酷狗歌单":plName);
  return new ImportedPlaylist(finalName,"酷狗音乐",out,covers);
 }

 private static ImportedPlaylist fetchKugouChain(String chain,String customName,Progress progress)throws Exception{
  if(progress!=null)progress.onProgress("正在解析酷狗分享链…");
  Map<String,String> h=new HashMap<>();h.put("User-Agent",MOBILE_UA);
  String raw=httpGetWithHeaders("https://m.kugou.com/schain/transfer?pagesize=10000&chain="+URLEncoder.encode(chain,"UTF-8")+"&su=1&page=1&n=0.7928855356604456",h,12000);
  JSONObject root=new JSONObject(raw);
  String gcid=root.optString("global_collection_id",root.optString("encode_gic","")).trim();
  if(gcid.startsWith("collection_"))return fetchKugouCollection(gcid,0,customName,progress);
  JSONObject info=root.optJSONObject("info");
  if(info!=null){
   String ig=info.optString("global_collection_id","").trim();
   if(ig.startsWith("collection_"))return fetchKugouCollection(ig,0,customName,progress);
  }
  ArrayList<PlayerService.Track> out=new ArrayList<>();
  Map<String,String> covers=new HashMap<>();
  parseKugouSongList(root.optJSONArray("list"),out,covers,new HashSet<>());
  if(out.isEmpty())throw new IOException("该酷狗分享链接已失效或受登录限制");
  String plName=info==null?"":info.optString("name","").trim();
  String finalName=(customName!=null && !customName.trim().isEmpty())?customName.trim():(plName.isEmpty()?"酷狗歌单":plName);
  return new ImportedPlaylist(finalName,"酷狗音乐",out,covers);
 }

 private static ImportedPlaylist fetchKugouZlist(String url,String customName,Progress progress)throws Exception{
  if(progress!=null)progress.onProgress("正在读取酷狗分享歌单…");
  String query=url.contains("?")?url.substring(url.indexOf('?')+1):"";
  query=query.replaceAll("(?i)(?:^|&)pagesize=\\d+","").replaceAll("(?i)(?:^|&)page=\\d+","").replaceFirst("^&","");
  Map<String,String> h=new HashMap<>();h.put("User-Agent",MOBILE_UA);h.put("Referer","https://m3ws.kugou.com/");
  ArrayList<PlayerService.Track> out=new ArrayList<>();
  Map<String,String> covers=new HashMap<>();
  Set<String> seen=new HashSet<>();
  for(int page=1;page<=10 && out.size()<MAX_IMPORT_TRACKS;page++){
   String api="https://m3ws.kugou.com/zlist/list?"+query+(query.isEmpty()?"":"&")+"pagesize=300&page="+page;
   String raw=httpGetWithHeaders(api,h,10000);
   JSONObject root=new JSONObject(raw);
   JSONObject listObj=root.optJSONObject("list");
   JSONArray batch=listObj==null?null:listObj.optJSONArray("info");
   if(batch==null || batch.length()==0)break;
   int before=out.size();
   parseKugouSongList(batch,out,covers,seen);
   if(out.size()==before || batch.length()<300)break;
  }
  if(out.isEmpty())throw new IOException("未读取到该酷狗分享歌单歌曲");
  String finalName=(customName!=null && !customName.trim().isEmpty())?customName.trim():"酷狗歌单";
  return new ImportedPlaylist(finalName,"酷狗音乐",out,covers);
 }

 public static ImportedPlaylist fetchKugouCode(String code,String customName,Progress progress)throws Exception{
  if(progress!=null)progress.onProgress("正在解析酷狗码 "+code+"…");
  JSONObject payload=new JSONObject()
   .put("appid",1001).put("clientver",9020)
   .put("mid","21511157a05844bd085308bc76ef3343")
   .put("clienttime",640612895)
   .put("key","36164c4015e704673c588ee202b9ecb8")
   .put("data",code);
  Map<String,String> hdrs=new HashMap<>();
  hdrs.put("KG-RC","1");
  hdrs.put("KG-THash","network_super_call.cpp:3676261689:379");
  hdrs.put("User-Agent","");
  hdrs.put("Content-Type","application/json; charset=UTF-8");
  String raw=httpPostWithHeaders("https://t.kugou.com/command/",payload.toString(),hdrs,10000);
  JSONObject root=new JSONObject(raw);
  JSONObject data=root.optJSONObject("data");
  JSONObject info=data==null?null:data.optJSONObject("info");
  if(info!=null){
   String gcid=info.optString("global_collection_id","").trim();
   if(gcid.startsWith("collection_"))return fetchKugouCollection(gcid,0,customName,progress);
  }
  ArrayList<PlayerService.Track> out=new ArrayList<>();
  Map<String,String> covers=new HashMap<>();
  parseKugouSongList(data==null?null:data.optJSONArray("list"),out,covers,new HashSet<>());
  if(out.isEmpty())throw new IOException("未能读取该酷狗码对应的歌单（可能已过期或设为私密）");
  String plName=info==null?"":info.optString("name","").trim();
  String finalName=(customName!=null && !customName.trim().isEmpty())?customName.trim():(plName.isEmpty()?"酷狗歌单":plName);
  return new ImportedPlaylist(finalName,"酷狗音乐",out,covers);
 }

 static void parseKugouSongList(JSONArray list,ArrayList<PlayerService.Track> out,Map<String,String> covers,Set<String> seen){
  if(list==null)return;
  for(int i=0;i<list.length() && out.size()<MAX_IMPORT_TRACKS;i++){
   JSONObject s=list.optJSONObject(i);if(s==null)continue;
   String rawName=s.optString("name",s.optString("songname",s.optString("filename",""))).replaceAll("(?i)\\.(mp3|flac|wav|m4a|aac|ogg|ape)$","").trim();
   if(rawName.isEmpty())continue;
   String artist=joinNames(s.optJSONArray("singerinfo"),"name");
   if(artist.isEmpty())artist=s.optString("singername","").trim();
   String title=rawName;
   if(rawName.contains(" - ")){
    String[] parts=rawName.split("\\s+-\\s+",2);
    if(artist.isEmpty()){artist=parts[0].trim();title=parts[1].trim();}
    else title=parts[1].trim();
   }
   if(title.isEmpty())title=rawName;
   int dur=s.optInt("duration",0);
   if(dur<=0)dur=s.optInt("timelen",0);
   int durMs=dur>10000?dur:(dur*1000);
   String hash=s.optString("hash",s.optString("audio_id","")).trim();
   String idPart=!hash.isEmpty()?hash:sha256Short(title+"|"+artist,16);
   String url="auto:kg:"+idPart;
   if(!seen.add(url))continue;
   out.add(new PlayerService.Track(title,artist.isEmpty()?"酷狗音乐":artist,url,Math.max(0,durMs)));
   String cov=s.optString("cover",s.optString("img",""));
   if(cov.isEmpty() && s.optJSONObject("trans_param")!=null)cov=s.optJSONObject("trans_param").optString("union_cover","");
   if(!cov.isEmpty()){
    cov=CoverArt.normalizeImageUrl(cov.replace("{size}","400"));
    if(!cov.isEmpty())covers.put(url,cov);
   }
  }
 }

 // ---- Qishui / Douyin Music (汽水音乐) Playlist ----

 public static ImportedPlaylist fetchQishuiPlaylist(String playlistId,String customName,Progress progress)throws Exception{
  if(playlistId==null || !playlistId.matches("\\d+"))throw new IOException("汽水音乐歌单编号无效");
  if(progress!=null)progress.onProgress("正在读取汽水音乐歌单…");
  ArrayList<PlayerService.Track> out=new ArrayList<>();
  Map<String,String> covers=new HashMap<>();
  Set<String> seen=new HashSet<>();
  String plName="",cursor="0";
  Map<String,String> hdrs=new HashMap<>();
  hdrs.put("User-Agent",MOBILE_UA);
  hdrs.put("Content-Type","application/json; charset=UTF-8");

  for(int page=0;page<20 && out.size()<MAX_IMPORT_TRACKS;page++){
   if(page>0 && progress!=null)progress.onProgress("正在读取汽水歌单第 "+(page+1)+" 页（已读取 "+out.size()+" 首）…");
   JSONObject payload=new JSONObject().put("playlist_id",playlistId).put("cursor",cursor).put("count",200);
   String raw=httpPostWithHeaders("https://beta-luna.douyin.com/luna/playlist/detail",payload.toString(),hdrs,12000);
   JSONObject root=new JSONObject(raw);
   JSONObject meta=root.optJSONObject("playlist");
   if(meta!=null && plName.isEmpty())plName=meta.optString("title",meta.optString("name","")).trim();
   JSONArray medias=root.optJSONArray("media_resources");
   if(medias==null || medias.length()==0)break;
   int before=out.size();
   parseQishuiMedias(medias,out,covers,seen);
   boolean hasMore=root.optBoolean("has_more",false);
   String nextCursor=root.optString("next_cursor","").trim();
   if(!hasMore || nextCursor.isEmpty() || nextCursor.equals(cursor) || out.size()==before)break;
   cursor=nextCursor;
  }

  if(out.isEmpty())throw new IOException("未读取到该汽水音乐歌单歌曲（可能已设为私密或歌单不存在）");
  String finalName=(customName!=null && !customName.trim().isEmpty())?customName.trim():(plName.isEmpty()?"汽水音乐歌单":plName);
  return new ImportedPlaylist(finalName,"汽水音乐",out,covers);
 }

 static void parseQishuiMedias(JSONArray medias,ArrayList<PlayerService.Track> out,Map<String,String> covers,Set<String> seen){
  if(medias==null)return;
  for(int i=0;i<medias.length() && out.size()<MAX_IMPORT_TRACKS;i++){
   JSONObject m=medias.optJSONObject(i);if(m==null)continue;
   JSONObject entity=m.optJSONObject("entity");
   JSONObject tw=entity==null?null:entity.optJSONObject("track_wrapper");
   JSONObject tr=tw!=null?tw.optJSONObject("track"):(entity!=null?entity.optJSONObject("track"):m.optJSONObject("track"));
   if(tr!=null){
    String name=tr.optString("name",tr.optString("title","")).trim();
    if(name.isEmpty())continue;
    String artist=joinQishuiArtists(tr.optJSONArray("artists"));
    int dur=(int)Math.max(0L,tr.optLong("duration",tr.optLong("duration_ms",0L)));
    String tid=tr.optString("id",String.valueOf(i+1)).trim();
    String url="auto:qs:"+tid;
    if(!seen.add(url))continue;
    out.add(new PlayerService.Track(name,artist.isEmpty()?"汽水音乐":artist,url,dur));
    JSONObject al=tr.optJSONObject("album");
    String cov=extractQishuiCover(al==null?null:al.optJSONObject("url_cover"));
    if(cov.isEmpty())cov=extractQishuiCover(tr.optJSONObject("url_cover"));
    if(!cov.isEmpty())covers.put(url,cov);
   }else if(entity!=null){
    JSONObject vw=entity.optJSONObject("video_wrapper");
    JSONObject v=vw!=null?vw.optJSONObject("video"):entity.optJSONObject("video");
    if(v==null)continue;
    String name=v.optString("title",v.optString("name","")).replaceAll("(?:\\s*#[^\\s#]+)+$","").trim();
    if(name.isEmpty())continue;
    String artist=joinQishuiArtists(v.optJSONArray("artists"));
    String vid=v.optString("video_id",v.optString("id",String.valueOf(i+1))).trim();
    String url="auto:qs:v_"+vid;
    if(!seen.add(url))continue;
    out.add(new PlayerService.Track(name,artist.isEmpty()?"汽水音乐":artist,url,0));
   }
  }
 }

 private static String joinQishuiArtists(JSONArray arr){
  if(arr==null || arr.length()==0)return "";
  StringBuilder b=new StringBuilder();
  for(int i=0;i<arr.length() && i<4;i++){
   JSONObject o=arr.optJSONObject(i);if(o==null)continue;
   String n=o.optString("name",o.optString("artist_name",o.optString("simple_display_name",""))).trim();
   if(n.isEmpty() && o.optJSONObject("user")!=null)n=o.optJSONObject("user").optString("nickname","").trim();
   if(!n.isEmpty()){if(b.length()>0)b.append(" / ");b.append(n);}
  }
  return b.toString();
 }

 private static String extractQishuiCover(JSONObject cover){
  if(cover==null)return "";
  String direct=cover.optString("url","").trim();
  if(!direct.isEmpty())return CoverArt.normalizeImageUrl(direct);
  JSONArray urls=cover.optJSONArray("urls");
  String prefix=(urls!=null && urls.length()>0)?urls.optString(0,""):"";
  String uri=cover.optString("uri","");
  if(prefix.isEmpty() && uri.isEmpty())return "";
  String base=prefix+uri;
  String tpl=cover.optString("template_prefix","");
  return CoverArt.normalizeImageUrl(tpl.isEmpty()?base:(base+"~"+tpl+"-crop-center:500:500.jpg"));
 }

 // ---- Migu Music (咪咕音乐) Playlist ----

 public static ImportedPlaylist fetchMiguPlaylist(String pid,String customName,Progress progress)throws Exception{
  if(pid==null || !pid.matches("\\d+"))throw new IOException("咪咕音乐歌单编号无效");
  if(progress!=null)progress.onProgress("正在读取咪咕音乐歌单…");
  Map<String,String> h=new HashMap<>();
  h.put("User-Agent",MOBILE_UA);
  h.put("Referer","https://m.music.migu.cn/");
  String plName="";
  try{
   String metaRaw=httpGetWithHeaders("https://c.musicapp.migu.cn/MIGUM3.0/resource/playlist/v2.0?playlistId="+pid,h,8000);
   JSONObject d=new JSONObject(metaRaw).optJSONObject("data");
   if(d!=null)plName=d.optString("title","").trim();
  }catch(Exception ignored){}

  ArrayList<PlayerService.Track> out=new ArrayList<>();
  Map<String,String> covers=new HashMap<>();
  Set<String> seen=new HashSet<>();
  for(int page=1;page<=40 && out.size()<MAX_IMPORT_TRACKS;page++){
   if(page>1 && progress!=null)progress.onProgress("正在读取咪咕歌单第 "+page+" 页（已读取 "+out.size()+" 首）…");
   String raw=httpGetWithHeaders("https://app.c.nf.migu.cn/MIGUM3.0/resource/playlist/song/v2.0?pageNo="+page+"&pageSize=50&playlistId="+pid,h,10000);
   JSONObject root=new JSONObject(raw);
   if(!"000000".equals(root.optString("code","")))break;
   JSONObject data=root.optJSONObject("data");
   JSONArray list=data==null?null:data.optJSONArray("songList");
   if(list==null || list.length()==0)break;
   int before=out.size();
   parseMiguSongList(list,out,covers,seen);
   int total=data.optInt("totalCount",0);
   if(out.size()==before || list.length()<50 || (total>0 && out.size()>=total))break;
  }
  if(out.isEmpty())throw new IOException("未读取到该咪咕歌单歌曲（可能已失效或未公开）");
  String finalName=(customName!=null && !customName.trim().isEmpty())?customName.trim():(plName.isEmpty()?"咪咕歌单":plName);
  return new ImportedPlaylist(finalName,"咪咕音乐",out,covers);
 }

 static void parseMiguSongList(JSONArray list,ArrayList<PlayerService.Track> out,Map<String,String> covers,Set<String> seen){
  if(list==null)return;
  for(int i=0;i<list.length() && out.size()<MAX_IMPORT_TRACKS;i++){
   JSONObject s=list.optJSONObject(i);if(s==null)continue;
   String name=s.optString("songName",s.optString("name","")).trim();
   if(name.isEmpty())continue;
   String artist=joinNames(s.optJSONArray("singerList"),"name");
   if(artist.isEmpty())artist=s.optString("singer","").trim();
   int dur=Math.max(0,s.optInt("duration",0))*1000;
   String id=s.optString("songId",s.optString("contentId",String.valueOf(i+1))).trim();
   String url="auto:mg:"+id;
   if(!seen.add(url))continue;
   out.add(new PlayerService.Track(name,artist.isEmpty()?"咪咕音乐":artist,url,dur));
   JSONArray imgs=s.optJSONArray("imgItems");
   if(imgs==null)imgs=s.optJSONArray("albumImgs");
   if(imgs!=null && imgs.length()>0){
    JSONObject im=imgs.optJSONObject(0);
    String pic=im==null?"":CoverArt.normalizeImageUrl(im.optString("img",""));
    if(!pic.isEmpty())covers.put(url,pic);
   }
  }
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
   s=s.replaceFirst("^(?:\\d{1,4}[\\.、\\):：\\-\\s]+|\\(\\d{1,4}\\)\\s*|【\\d{1,4}】\\s*|#\\d{1,4}\\s+|[•·♪♫▶►\\*]\\s*)","").trim();
   if(s.length()<2)continue;
   if(isNoiseLine(s))continue;

   String title=s,artist="";
   Matcher book=Pattern.compile("^(.*?)《([^》]{1,80})》(.*)$").matcher(s);
   if(book.matches()){
    title=book.group(2).trim();
    String left=book.group(1).trim().replaceAll("[\\-—–/·:：]+$","").trim();
    String right=book.group(3).trim().replaceAll("^[\\-—–/·:：]+","").trim();
    artist=!left.isEmpty()?left:right;
   }else{
    String[] parts=null;
    if(s.contains("\t"))parts=s.split("\\t+",2);
    else if(s.contains(" - "))parts=s.split("\\s+-\\s+",2);
    else if(s.contains(" — "))parts=s.split("\\s+—\\s+",2);
    else if(s.contains(" – "))parts=s.split("\\s+–\\s+",2);
    else if(s.contains(" / "))parts=s.split("\\s+/\\s+",2);
    else if(s.matches("^.{1,60}-.{1,40}$") && !s.matches("^[0-9-]+$") && s.matches(".*[^\\x00-\\x7F].*"))parts=s.split("-",2);
    if(parts!=null && parts.length==2){
     String p0=parts[0].trim(),p1=parts[1].trim();
     if(!p0.isEmpty() && !p1.isEmpty()){
      title=p0;artist=p1;
     }
    }
   }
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
  final List<PlayerService.Track> biliList=Collections.synchronizedList(new ArrayList<>()),ytList=Collections.synchronizedList(new ArrayList<>());
  Thread tBili=new Thread(()->{try{biliList.addAll(BiliClient.search(q,1,12,5500));}catch(Exception ignored){}},"pulse-auto-bili");
  Thread tYt=new Thread(()->{try{ytList.addAll(YtClient.search(q,10,4500));}catch(Exception ignored){}},"pulse-auto-yt");
  tBili.start();tYt.start();
  try{tBili.join(6200L);}catch(InterruptedException ignored){}
  try{tYt.join(5200L);}catch(InterruptedException ignored){}

  ArrayList<PlayerService.Track> biliSnap,ytSnap;
  synchronized(biliList){biliSnap=new ArrayList<>(biliList);}
  synchronized(ytList){ytSnap=new ArrayList<>(ytList);}
  ArrayList<PlayerService.Track> combined=new ArrayList<>();
  Set<String> seen=new HashSet<>();
  for(PlayerService.Track t:biliSnap)if(t!=null && seen.add(t.url))combined.add(t);
  for(PlayerService.Track t:ytSnap)if(t!=null && seen.add(t.url))combined.add(t);
  Collections.sort(combined,(a,b)->Integer.compare(scoreAutoCandidate(b,track),scoreAutoCandidate(a,track)));
  return combined;
 }

 static String buildMatchQuery(PlayerService.Track track){
  if(track==null)return "";
  String title=track.title==null?"":track.title.trim();
  String artist=track.artist==null?"":track.artist.trim();
  if(artist.equals("网易云") || artist.equals("QQ音乐") || artist.equals("酷我") || artist.equals("波点音乐") || artist.equals("酷狗音乐") || artist.equals("汽水音乐") || artist.equals("咪咕音乐") || artist.equals("歌单导入") || artist.equals("本地音乐"))artist="";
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
  if(low.matches(".*(录屏|手机实拍|饭拍|现场偷拍|3d环绕|8d|升调|降调|慢放|变速|sped\\s*up|slowed).*"))score-=1100;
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
  String cleanArtist=target==null||target.artist==null?"":target.artist.replaceAll("^(?:网易云|QQ音乐|酷我|波点音乐|酷狗音乐|汽水音乐|咪咕音乐|歌单导入)$","");
  String firstArtist=cleanArtist.contains(" / ")?cleanArtist.substring(0,cleanArtist.indexOf(" / ")):cleanArtist;
  String normArtist=SongIdentity.normalized(firstArtist);
  if(normArtist.length()>=2 && normCand.contains(normArtist))score+=420;
  if(low.contains("无损") || low.contains("hi-res") || low.contains("flac") || low.contains("杜比") || low.contains("母带") || low.contains("原唱") || low.contains("official audio") || low.contains("topic"))score+=260;
  return score;
 }

 /** Scores a resolved audio stream by real fidelity so low-bitrate 64k-128k muddy streams are automatically rejected when better streams exist. */
 static int mediaQualityScore(ResolvedMedia rm){
  if(rm==null)return -1;
  String m=rm.mime==null?"":rm.mime.toLowerCase(Locale.ROOT);
  int br=rm.bitrateKbps;
  if(m.contains("flac") || m.contains("wav") || m.contains("alac"))return 1000+br;
  if(m.contains("eac3") || m.contains("ec-3"))return (br>=220?720:420)+br;
  if(m.contains("opus") || m.contains("webm"))return (br>=96?560:260)+br;
  if(br>=175)return 500+br;
  if(br>=125)return 260+br;
  return br; // <125 kbps muddy low-bitrate stream!
 }

 /** Resolves an auto: track into the highest-fidelity playable stream, rejecting muddy low-bitrate streams if a better top candidate exists. */
 public static ResolvedMedia resolveAutoTrack(Context ctx,PlayerService.Track track,boolean ignoreCache)throws Exception{
  if(track==null || !isAutoSource(track.url))throw new IOException("非自动匹配曲目");
  ResolvedMedia best=null;
  int bestScore=-1;
  if(!ignoreCache){
   String rawCached=getRawCachedSource(ctx,track.url);
   if(!rawCached.isEmpty()){
    boolean isManual=rawCached.startsWith(MANUAL_SOURCE_PREFIX);
    String cached=isManual?rawCached.substring(MANUAL_SOURCE_PREFIX.length()):rawCached;
    try{
     ResolvedMedia rm=openPlayableUrl(cached);
     if(isManual)return rm; // Always respect explicit user "换音源" selection regardless of bitrate
     int sc=mediaQualityScore(rm);
     if(sc>=480)return rm; // already high-bitrate (>=175k AAC / >=96k Opus / Dolby / FLAC)
     best=rm;bestScore=sc;
    }catch(Exception ignored){clearCachedSource(ctx,track.url);}
   }
  }
  boolean preferHiRes=BiliClient.hasUserSessdata(ctx);
  int earlyAcceptScore=preferHiRes?1000:500;
  ArrayList<PlayerService.Track> cands=searchCandidatesForTrack(track);
  Exception lastErr=null;
  int tried=0,opened=0;
  for(PlayerService.Track c:cands){
   if(tried>=4 || opened>=3)break;
   tried++;
   try{
    ResolvedMedia rm=openPlayableUrl(c.url);
    opened++;
    int sc=mediaQualityScore(rm);
    if(sc>bestScore){best=rm;bestScore=sc;}
    if(bestScore>=earlyAcceptScore)break; // immediately accept FLAC (VIP) or full-band Opus / 30280 180k+ AAC (guest)
   }catch(Exception e){lastErr=e;}
  }
  if(best!=null){
   putCachedSource(ctx,track.url,best.resolvedUrl);
   if(!best.picUrl.isEmpty() && ctx!=null && ctx.getSharedPreferences("cover_urls",0).getString(track.url,"").isEmpty()){
    CoverArt.rememberCoverUrl(ctx,track.url,best.picUrl);
   }
   return best;
  }
  throw lastErr!=null?lastErr:new IOException("未能在 B站 / 油管找到可播放音源，可点击「换音源」手动搜索");
 }

 public static ResolvedMedia openPlayableUrl(String source)throws Exception{
  if(source.startsWith("yt:")){
   YtClient.Result res=YtClient.open(source);
   return new ResolvedMedia("yt:"+res.videoId,res.media,res.mime,res.headers,"",res.bitrateKbps);
  }
  if(source.startsWith("bili:")){
   BiliClient.Result res=BiliClient.open(source.substring(5));
   String resolved=res.parts.isEmpty()?source:res.parts.get(res.selected).url;
   return new ResolvedMedia(resolved,res.media,res.mime,BiliClient.mediaHeaders(),res.pic,res.bitrateKbps,res.backupUrls);
  }
  throw new IOException("不支持的音源格式");
 }

 // ---- HTTP & Utility Helpers ----

 static String extractBalancedJsonAfter(String text,String marker){
  if(text==null || marker==null)return null;
  int p=text.indexOf(marker);
  if(p<0)return null;
  int start=text.indexOf('{',p+marker.length());
  if(start<0)return null;
  int depth=0;boolean inStr=false,esc=false;
  for(int i=start;i<text.length();i++){
   char ch=text.charAt(i);
   if(inStr){
    if(esc)esc=false;
    else if(ch=='\\')esc=true;
    else if(ch=='"')inStr=false;
   }else{
    if(ch=='"')inStr=true;
    else if(ch=='{')depth++;
    else if(ch=='}'){
     depth--;
     if(depth==0)return text.substring(start,i+1);
    }
   }
  }
  return null;
 }

 private static String extractQueryParam(String url,String key){
  if(url==null || key==null)return "";
  Matcher m=Pattern.compile("(?i)[?&#]"+Pattern.quote(key)+"=([^&#\\s]+)").matcher(url);
  return m.find()?m.group(1).trim():"";
 }

 private static String stripJsonp(String raw){
  if(raw==null)return "";
  String s=raw.trim();
  if(s.startsWith("{") || s.startsWith("["))return s;
  int a=s.indexOf('('),b=s.lastIndexOf(')');
  if(a>=0 && b>a)return s.substring(a+1,b).trim();
  return s;
 }

 private static String unescapeHtml(String s){
  if(s==null || s.isEmpty())return "";
  return s.replace("&amp;","&").replace("&lt;","<").replace("&gt;",">").replace("&quot;","\"").replace("&#39;","'").replace("&apos;","'").replace("&nbsp;"," ");
 }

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

 private static String md5Hex(String s){
  try{
   byte[] d=MessageDigest.getInstance("MD5").digest(s.getBytes(StandardCharsets.UTF_8));
   StringBuilder sb=new StringBuilder(d.length*2);
   for(byte b:d)sb.append(String.format(Locale.ROOT,"%02x",b&255));
   return sb.toString();
  }catch(Exception e){return "";}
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
  Map<String,String> h=new HashMap<>();
  h.put("User-Agent",BiliClient.CHROME_UA);
  h.put("Content-Type",contentType);
  if(referer!=null)h.put("Referer",referer);
  return httpPostWithHeaders(url,body,h,timeoutMs);
 }

 private static String httpPostWithHeaders(String url,String body,Map<String,String> headers,int timeoutMs)throws IOException{
  HttpURLConnection c=null;
  try{
   byte[] bytes=body.getBytes(StandardCharsets.UTF_8);
   c=(HttpURLConnection)new URL(url).openConnection();
   c.setRequestMethod("POST");c.setDoOutput(true);
   c.setConnectTimeout(timeoutMs);c.setReadTimeout(timeoutMs);
   for(Map.Entry<String,String> e:headers.entrySet())c.setRequestProperty(e.getKey(),e.getValue());
   try(OutputStream os=c.getOutputStream()){os.write(bytes);}
   int code=c.getResponseCode();
   if(code<200 || code>=300)throw new IOException("HTTP "+code);
   return readUtf8(c.getInputStream());
  }finally{if(c!=null)c.disconnect();}
 }

 private static String readUtf8(InputStream in)throws IOException{
  return readUtf8Limited(in,10*1024*1024);
 }

 private static String readUtf8Limited(InputStream in,int maxBytes)throws IOException{
  ByteArrayOutputStream out=new ByteArrayOutputStream();
  byte[] buf=new byte[8192];int n;
  while((n=in.read(buf))!=-1){
   int take=Math.min(n,maxBytes-out.size());
   if(take>0)out.write(buf,0,take);
   if(out.size()>=maxBytes)break;
  }
  return out.toString("UTF-8");
 }
}
