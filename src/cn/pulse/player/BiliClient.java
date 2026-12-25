package cn.pulse.player;
import android.content.*;
import java.io.*;
import java.net.*;
import java.util.*;
import org.json.*;
public final class BiliClient {
 public static final String CHROME_UA="Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";
 private static volatile String cachedCookie="";
 private static volatile long cookieTimestamp=0L;
 private static volatile String cachedWbiMixin="";
 private static volatile long wbiTimestamp=0L;
 private static volatile String userSessdata="";
 private static volatile boolean sessLoaded=false;
 private static final int[] WBI_MIXIN_TAB={
  46,47,18,2,53,8,23,32,15,50,10,31,58,3,45,35,27,43,5,49,33,9,42,19,29,28,14,39,12,38,41,13,
  37,48,7,16,24,55,40,61,26,17,0,1,60,51,30,4,22,25,54,21,56,59,6,63,57,62,11,36,20,34,44,52
 };

 public static final class Result {public final ArrayList<PlayerService.Track> parts=new ArrayList<>();public final ArrayList<String> backupUrls=new ArrayList<>();public int selected;public String media,mime="video/mp4",pic="";public int expectedMs,bitrateKbps;}

 private static volatile Boolean eac3Supported;
 /** Checks once whether this Android device exposes an E-AC-3 (Dolby Digital Plus) decoder for Bilibili high-bitrate Dolby audio. */
 static boolean supportsEac3(){
  Boolean cached=eac3Supported;
  if(cached!=null)return cached;
  boolean ok=false;
  try{
   android.media.MediaCodecList mcl=new android.media.MediaCodecList(android.media.MediaCodecList.REGULAR_CODECS);
   for(android.media.MediaCodecInfo info:mcl.getCodecInfos()){
    if(info.isEncoder())continue;
    for(String t:info.getSupportedTypes()){
     if("audio/eac3".equalsIgnoreCase(t) || "audio/eac3-joc".equalsIgnoreCase(t)){ok=true;break;}
    }
    if(ok)break;
   }
  }catch(Throwable ignored){}
  eac3Supported=ok;
  return ok;
 }

 /** Scores a Bilibili search result gently for audio source clarity (pushes native master uploads up, sinks phone/re-encoded/altered uploads). */
 static int searchQualityBonus(PlayerService.Track t){
  if(t==null || t.title==null)return 0;
  String low=t.title.toLowerCase(Locale.ROOT);
  int s=0;
  if(t.expectedMs>=90000 && t.expectedMs<=480000){
   if(low.contains("hi-res") || low.contains("flac") || low.contains("无损") || low.contains("母带") || low.contains("杜比") || low.contains("24bit"))s+=3;
   if(low.contains("官方") || low.contains("official") || low.contains("原版") || low.contains("高音质") || low.contains("4k") || low.contains("原唱"))s+=2;
  }
  if(low.contains("录屏") || low.contains("手机实拍") || low.contains("饭拍") || low.contains("3d环绕") || low.contains("8d")
   || low.contains("变速") || low.contains("慢放") || low.contains("0.8x") || low.contains("1.2x") || low.contains("dj版"))s-=5;
  return s;
 }

 /** Picks the highest-fidelity playable DASH audio track: FLAC > Dolby E-AC-3 (>=220k if device decodes) > highest-bitrate AAC (30280). */
 static JSONObject pickBestDashAudio(JSONObject dash,boolean allowDolby,String[] outMime,int[] outKbps){
  if(dash==null)return null;
  JSONObject flacObj=dash.optJSONObject("flac");
  JSONObject flacAud=flacObj==null?null:flacObj.optJSONObject("audio");
  if(flacAud!=null){
   String u=flacAud.optString("baseUrl",flacAud.optString("base_url"));
   if(u.startsWith("https://")){
    outMime[0]=flacAud.optString("mimeType",flacAud.optString("mime_type","audio/flac"));
    outKbps[0]=(flacAud.optInt("bandwidth",0)+500)/1000;
    return flacAud;
   }
  }
  if(allowDolby){
   JSONObject dolbyObj=dash.optJSONObject("dolby");
   JSONArray dArr=dolbyObj==null?null:dolbyObj.optJSONArray("audio");
   JSONObject bestDolby=null;
   if(dArr!=null){
    for(int i=0;i<dArr.length();i++){
     JSONObject it=dArr.optJSONObject(i);if(it==null)continue;
     String u=it.optString("baseUrl",it.optString("base_url"));
     int bw=it.optInt("bandwidth",0);
     if(u.startsWith("https://") && bw>=220000 && (bestDolby==null || bw>bestDolby.optInt("bandwidth",0)))bestDolby=it;
    }
   }
   if(bestDolby!=null){
    outMime[0]=bestDolby.optString("mimeType",bestDolby.optString("mime_type","audio/eac3"));
    outKbps[0]=(bestDolby.optInt("bandwidth",0)+500)/1000;
    return bestDolby;
   }
  }
  JSONArray audio=dash.optJSONArray("audio");
  if(audio!=null && audio.length()>0){
   JSONObject best=null;
   for(int i=0;i<audio.length();i++){
    JSONObject it=audio.optJSONObject(i);if(it==null)continue;
    String u=it.optString("baseUrl",it.optString("base_url"));
    if(!u.startsWith("https://"))continue;
    if(best==null || it.optInt("bandwidth",0)>best.optInt("bandwidth",0))best=it;
   }
   if(best!=null){
    outMime[0]=best.optString("mimeType",best.optString("mime_type","audio/mp4"));
    outKbps[0]=(best.optInt("bandwidth",0)+500)/1000;
    return best;
   }
  }
  return null;
 }
  /** Extracts deduplicated HTTPS backup CDN URLs from a Bilibili DASH stream node (backupUrl / backup_url). */
  static void collectBackupUrls(JSONObject node,String primaryUrl,List<String> out){
  if(node==null || out==null)return;
  for(String field:new String[]{"backupUrl","backup_url"}){
   JSONArray arr=node.optJSONArray(field);
   if(arr==null)continue;
   for(int i=0;i<arr.length() && out.size()<3;i++){
    String u=arr.optString(i,"").trim();
    if(u.startsWith("https://") && !u.equals(primaryUrl) && !out.contains(u))out.add(u);
   }
  }
 }

 /** Extracts a clean SESSDATA token from either a raw token or a full browser Cookie header string. */
 public static String normalizeSessdata(String raw){
  if(raw==null)return "";
  String s=raw.trim();
  if(s.isEmpty())return "";
  java.util.regex.Matcher m=java.util.regex.Pattern.compile("(?i)(?:^|[;\\s])SESSDATA\\s*=\\s*([^;\\r\\n\\s]+)").matcher(s);
  if(m.find())return m.group(1).trim();
  int semi=s.indexOf(';');if(semi>=0)s=s.substring(0,semi);
  return s.replaceAll("[\\r\\n\\s]","");
 }
 static String composeCookie(String buvidCookie,String sess){
  String b=buvidCookie==null?"":buvidCookie.trim();
  String s=normalizeSessdata(sess);
  if(s.isEmpty())return b;
  return b.isEmpty()?("SESSDATA="+s):(b+"; SESSDATA="+s);
 }
 public static void loadUserSessdata(Context c){
  if(c==null || sessLoaded)return;
  sessLoaded=true;
  String enc=c.getSharedPreferences("bili_auth",0).getString("sessdata_enc","");
  userSessdata=normalizeSessdata(CloudAccount.decryptLocalSecret(enc));
 }
 public static void setUserSessdata(Context c,String raw){
  String clean=normalizeSessdata(raw);
  if(c!=null){
   SharedPreferences.Editor ed=c.getSharedPreferences("bili_auth",0).edit();
   if(clean.isEmpty())ed.remove("sessdata_enc");
   else ed.putString("sessdata_enc",CloudAccount.encryptLocalSecretStrict(clean));
   ed.apply();
  }
  userSessdata=clean;sessLoaded=true;cookieTimestamp=0L;
 }
 public static boolean hasUserSessdata(Context c){
  if(!sessLoaded && c!=null)loadUserSessdata(c);
  return !userSessdata.isEmpty();
 }

 public static Map<String,String> headers(){
  Map<String,String> h=new HashMap<>();
  h.put("Referer","https://www.bilibili.com/");
  h.put("User-Agent",CHROME_UA);
  String ck=composeCookie(cachedCookie,userSessdata);
  if(!ck.isEmpty())h.put("Cookie",ck);
  return h;
 }

 /** Minimal headers for Bilibili CDN audio streaming/downloads — never attaches account Cookie/SESSDATA. */
 public static Map<String,String> mediaHeaders(){
  Map<String,String> h=new HashMap<>();
  h.put("Referer","https://www.bilibili.com/");
  h.put("User-Agent",CHROME_UA);
  return h;
 }

 private static synchronized String ensureCookie(boolean forceRefresh){
  long now=System.currentTimeMillis();
  if(!forceRefresh && !cachedCookie.isEmpty() && now-cookieTimestamp<1800000L)return cachedCookie;
  HttpURLConnection c=null;
  try{
   c=(HttpURLConnection)new URL("https://api.bilibili.com/x/frontend/finger/spi").openConnection();
   c.setConnectTimeout(5000);c.setReadTimeout(5000);
   c.setRequestProperty("User-Agent",CHROME_UA);
   c.setRequestProperty("Referer","https://www.bilibili.com/");
   if(c.getResponseCode()==200){
    StringBuilder sb=new StringBuilder();
    try(BufferedReader r=new BufferedReader(new InputStreamReader(c.getInputStream(),"UTF-8"))){String l;while((l=r.readLine())!=null)sb.append(l);}
    JSONObject d=new JSONObject(sb.toString()).optJSONObject("data");
    if(d!=null){
     String b3=d.optString("b_3",""),b4=d.optString("b_4","");
     if(!b3.isEmpty()){cachedCookie="buvid3="+b3+(b4.isEmpty()?"":"; buvid4="+b4);cookieTimestamp=now;}
    }
   }
  }catch(Exception ignored){}finally{if(c!=null)c.disconnect();}
  return cachedCookie;
 }

 private static JSONObject request(String address)throws Exception{return request(address,9000);}
 private static JSONObject request(String address,int timeoutMs)throws Exception{
  Exception last=null;
  for(int attempt=0;attempt<2;attempt++){
   String cookie=composeCookie(ensureCookie(attempt>0),userSessdata);
   HttpURLConnection c=(HttpURLConnection)new URL(address).openConnection();
   c.setConnectTimeout(timeoutMs);c.setReadTimeout(timeoutMs);
   c.setRequestProperty("User-Agent",CHROME_UA);
   c.setRequestProperty("Referer","https://www.bilibili.com/");
   c.setRequestProperty("Accept","application/json, text/plain, */*");
   if(!cookie.isEmpty())c.setRequestProperty("Cookie",cookie);
   try{
    int code=c.getResponseCode();
    if(code==412 && attempt==0){last=new IOException("B站暂时限制请求，请稍后重试");continue;}
    if(code!=200)throw new IOException("B站暂时限制请求（HTTP "+code+"）");
    StringBuilder text=new StringBuilder();
    try(BufferedReader r=new BufferedReader(new InputStreamReader(c.getInputStream(),"UTF-8"))){
     String line;while((line=r.readLine())!=null){text.append(line);if(text.length()>3000000)throw new IOException("B站响应过大");}
    }
    JSONObject result=new JSONObject(text.toString());
    if(result.optInt("code",-1)!=0)throw new IOException("视频当前无法公开播放，请换一个结果");
    return result.getJSONObject("data");
   }catch(IOException e){last=e;if(attempt==1)throw e;}
   finally{c.disconnect();}
  }
  throw last!=null?last:new IOException("B站请求失败");
 }

 public static ArrayList<PlayerService.Track> search(String query,int page,int limit,int timeoutMs)throws Exception{
  String encoded=URLEncoder.encode(query==null?"":query.trim(),"UTF-8");
  int pageSize=Math.max(20,Math.min(30,limit));
  JSONObject data=request("https://api.bilibili.com/x/web-interface/search/type?search_type=video&keyword="+encoded+"&page="+Math.max(1,page)+"&page_size="+pageSize,timeoutMs);
  JSONArray list=data.optJSONArray("result");
  ArrayList<PlayerService.Track> out=new ArrayList<>();
  if(list!=null){
   for(int i=0;i<list.length() && out.size()<limit;i++){
    JSONObject t=list.optJSONObject(i);if(t==null)continue;
    String bv=t.optString("bvid","");
    if(!bv.matches("BV[0-9A-Za-z]{10}"))continue;
    String name=android.text.Html.fromHtml(t.optString("title",""),android.text.Html.FROM_HTML_MODE_LEGACY).toString().trim();
    String author=t.optString("author","B站").trim();
    int durMs=MusicRecommendations.duration(t.optString("duration",""));
    out.add(new PlayerService.Track(name,"B站 · "+author,"bili:"+bv,durMs));
   }
  }
  if(out.size()>1){
   final Map<String,Integer> origPos=new HashMap<>();
   for(int i=0;i<out.size();i++)origPos.put(out.get(i).url,i);
   Collections.sort(out,(a,b)->{
    int ia=origPos.get(a.url),ib=origPos.get(b.url);
    int sa=ia-searchQualityBonus(a)*2,sb=ib-searchQualityBonus(b)*2;
    return sa!=sb?Integer.compare(sa,sb):Integer.compare(ia,ib);
   });
  }
  return out;
 }

 /** Fetches multiple consecutive Bilibili search pages and deduplicates by BV ID so users get 40-60+ results per load. */
 public static ArrayList<PlayerService.Track> searchPages(String query,int startPage,int pages,int maxResults,int timeoutMs)throws Exception{
  ArrayList<PlayerService.Track> out=new ArrayList<>();
  Set<String> seen=new HashSet<>();
  Exception firstErr=null;
  int pCount=Math.max(1,Math.min(3,pages));
  for(int i=0;i<pCount && out.size()<maxResults;i++){
   try{
    ArrayList<PlayerService.Track> batch=search(query,startPage+i,Math.min(30,maxResults-out.size()+6),timeoutMs);
    if(batch.isEmpty())break;
    for(PlayerService.Track t:batch){
     if(seen.add(t.url)){out.add(t);if(out.size()>=maxResults)break;}
    }
   }catch(Exception e){
    if(firstErr==null)firstErr=e;
    if(!out.isEmpty())break;
   }
  }
  if(out.isEmpty() && firstErr!=null)throw firstErr;
  return out;
 }

 public static String shortLink(String link)throws Exception{
  String location=link;
  for(int redirects=0;redirects<5;redirects++){URL url=new URL(location);String host=url.getHost();if(!"https".equals(url.getProtocol()) || !("b23.tv".equalsIgnoreCase(host)||"bilibili.com".equalsIgnoreCase(host)||host.toLowerCase(Locale.ROOT).endsWith(".bilibili.com")))throw new IOException("无效的 B站分享链接");
   if(!"b23.tv".equalsIgnoreCase(host)){java.util.regex.Matcher bv=java.util.regex.Pattern.compile("BV[0-9A-Za-z]{10}").matcher(url.getPath());if(bv.find()){String page=android.net.Uri.parse(location).getQueryParameter("p");return bv.group()+(page==null?"":"?p="+page);}}
   HttpURLConnection c=(HttpURLConnection)url.openConnection();c.setInstanceFollowRedirects(false);c.setConnectTimeout(9000);c.setReadTimeout(9000);c.setRequestProperty("User-Agent",CHROME_UA);try{int code=c.getResponseCode();if(code>=300 && code<400){String next=c.getHeaderField("Location");if(next==null)break;location=new URL(url,next).toString();}else break;}finally{c.disconnect();}
  }throw new IOException("无法解析分享链接，请粘贴完整 BV视频地址");
 }
 public static Result open(String id)throws Exception{
  String bv=id.split("\\?",2)[0];if(!bv.matches("BV[0-9A-Za-z]{10}"))throw new IOException("无效的 B站视频编号");
  android.net.Uri input=android.net.Uri.parse("https://www.bilibili.com/video/"+id);String wantedCid=input.getQueryParameter("cid"),wantedPage=input.getQueryParameter("p");
  JSONObject info=request("https://api.bilibili.com/x/web-interface/view?bvid="+bv);JSONArray pages=info.optJSONArray("pages");
  if(pages==null || pages.length()==0){pages=new JSONArray().put(new JSONObject().put("cid",info.getLong("cid")).put("part",info.optString("title")).put("duration",info.optInt("duration")));}
  Result result=new Result();result.pic=CoverArt.normalizeImageUrl(info.optString("pic",""));String author=info.optJSONObject("owner")==null?"B站":info.optJSONObject("owner").optString("name","B站");boolean found=wantedCid==null;
  int page=0;if(wantedPage!=null)try{page=Integer.parseInt(wantedPage)-1;}catch(Exception ignored){}if(page<0 || page>=pages.length())throw new IOException("视频分集不存在");
  for(int i=0;i<pages.length();i++){JSONObject part=pages.getJSONObject(i);long cid=part.getLong("cid");if(wantedCid!=null && !wantedCid.equals(Long.toString(cid)))continue;found=true;
   String title=pages.length()>1?part.optString("part",info.optString("title")):info.optString("title","B站视频");
   result.parts.add(new PlayerService.Track(title,"B站 · "+author+(pages.length()>1?" · 分集 "+(i+1)+"/"+pages.length():""),"bili:"+bv+"?cid="+cid,part.optInt("duration")*1000));
  }
  if(!found)throw new IOException("视频分集已失效");result.selected=wantedCid==null?page:0;
  PlayerService.Track selected=result.parts.get(result.selected);String cid=selected.url.substring(selected.url.indexOf("?cid=")+5);result.expectedMs=selected.expectedMs;
  JSONObject media=requestPlayUrl(bv,cid);
  if(media.optInt("is_preview",0)!=0)throw new IOException("该视频仅提供试看，请选择公开视频");
  if(result.expectedMs>0 && media.optLong("timelength")>0 && media.optLong("timelength")+5000<result.expectedMs)throw new IOException("音源时长与分集不符，已停止加载，请换一个结果");
  JSONObject dash=media.optJSONObject("dash");
  String[] pickedMime={""};int[] pickedKbps={0};
  JSONObject bestNode=pickBestDashAudio(dash,supportsEac3(),pickedMime,pickedKbps);
  if(bestNode!=null){
   String u=bestNode.optString("baseUrl",bestNode.optString("base_url"));
   if(u.startsWith("https://")){
    result.media=u;result.mime=pickedMime[0];result.bitrateKbps=pickedKbps[0];
    collectBackupUrls(bestNode,u,result.backupUrls);
   }
  }
  JSONArray direct=media.optJSONArray("durl");if(result.media==null && direct!=null && direct.length()==1){String u=direct.getJSONObject(0).optString("url");if(u.startsWith("https://"))result.media=u;}
  if(result.media==null)throw new IOException("该视频没有可播放的公开音频，请换一个结果");return result;
 }

 static String extractWbiKey(String url){
  if(url==null)return "";
  int slash=url.lastIndexOf('/');
  String s=slash>=0?url.substring(slash+1):url;
  int dot=s.indexOf('.');
  return dot>=0?s.substring(0,dot):s;
 }
 static String deriveWbiMixinKey(String imgKey,String subKey){
  String raw=(imgKey==null?"":imgKey)+(subKey==null?"":subKey);
  if(raw.length()<32)return "";
  StringBuilder sb=new StringBuilder(32);
  for(int i=0;i<32;i++){
   int idx=WBI_MIXIN_TAB[i];
   if(idx<raw.length())sb.append(raw.charAt(idx));
  }
  return sb.toString();
 }
 private static String wbiEncode(String s){
  if(s==null)return "";
  byte[] bytes=s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
  StringBuilder out=new StringBuilder(bytes.length);
  for(byte b:bytes){
   int c=b&0xff;
   if((c>='a'&&c<='z')||(c>='A'&&c<='Z')||(c>='0'&&c<='9')||c=='-'||c=='_'||c=='.'||c=='~'){
    out.append((char)c);
   }else{
    out.append('%');
    out.append("0123456789ABCDEF".charAt((c>>>4)&0xf));
    out.append("0123456789ABCDEF".charAt(c&0xf));
   }
  }
  return out.toString();
 }
 private static String md5Hex(String s){
  try{
   byte[] d=java.security.MessageDigest.getInstance("MD5").digest(s.getBytes(java.nio.charset.StandardCharsets.UTF_8));
   StringBuilder sb=new StringBuilder(32);
   for(byte b:d)sb.append(String.format(Locale.ROOT,"%02x",b&255));
   return sb.toString();
  }catch(Exception e){return "";}
 }
 static String signWbiQuery(Map<String,String> params,String mixinKey,long wtsSec){
  TreeMap<String,String> sorted=new TreeMap<>();
  if(params!=null){
   for(Map.Entry<String,String> e:params.entrySet()){
    if(e.getKey()==null || e.getValue()==null)continue;
    sorted.put(e.getKey(),e.getValue().replaceAll("[!'()*]",""));
   }
  }
  sorted.put("wts",Long.toString(wtsSec));
  StringBuilder q=new StringBuilder();
  for(Map.Entry<String,String> e:sorted.entrySet()){
   if(q.length()>0)q.append('&');
   q.append(wbiEncode(e.getKey())).append('=').append(wbiEncode(e.getValue()));
  }
  String query=q.toString();
  if(mixinKey==null || mixinKey.isEmpty())return query;
  String rid=md5Hex(query+mixinKey);
  return rid.isEmpty()?query:(query+"&w_rid="+rid);
 }
 private static synchronized String ensureWbiMixinKey(boolean forceRefresh){
  long now=System.currentTimeMillis();
  if(!forceRefresh && !cachedWbiMixin.isEmpty() && now-wbiTimestamp<1800000L)return cachedWbiMixin;
  HttpURLConnection c=null;
  try{
   String cookie=composeCookie(ensureCookie(false),userSessdata);
   c=(HttpURLConnection)new URL("https://api.bilibili.com/x/web-interface/nav").openConnection();
   c.setConnectTimeout(5000);c.setReadTimeout(5000);
   c.setRequestProperty("User-Agent",CHROME_UA);
   c.setRequestProperty("Referer","https://www.bilibili.com/");
   if(!cookie.isEmpty())c.setRequestProperty("Cookie",cookie);
   if(c.getResponseCode()==200){
    StringBuilder sb=new StringBuilder();
    try(BufferedReader r=new BufferedReader(new InputStreamReader(c.getInputStream(),"UTF-8"))){String l;while((l=r.readLine())!=null)sb.append(l);}
    JSONObject data=new JSONObject(sb.toString()).optJSONObject("data");
    JSONObject wbi=data==null?null:data.optJSONObject("wbi_img");
    if(wbi!=null){
     String mk=deriveWbiMixinKey(extractWbiKey(wbi.optString("img_url","")),extractWbiKey(wbi.optString("sub_url","")));
     if(mk.length()==32){cachedWbiMixin=mk;wbiTimestamp=now;}
    }
   }
  }catch(Exception ignored){}finally{if(c!=null)c.disconnect();}
  return cachedWbiMixin;
 }
 private static JSONObject requestPlayUrl(String bv,String cid)throws Exception{
  String mixin=ensureWbiMixinKey(false);
  if(mixin.length()==32){
   Map<String,String> params=new HashMap<>();
   params.put("bvid",bv);params.put("cid",cid);
   params.put("qn","127");params.put("fnval","4048");params.put("fnver","0");params.put("fourk","1");
   try{
    return request("https://api.bilibili.com/x/player/wbi/playurl?"+signWbiQuery(params,mixin,System.currentTimeMillis()/1000L));
   }catch(Exception first){
    String fresh=ensureWbiMixinKey(true);
    if(fresh.length()==32 && !fresh.equals(mixin)){
     try{return request("https://api.bilibili.com/x/player/wbi/playurl?"+signWbiQuery(params,fresh,System.currentTimeMillis()/1000L));}catch(Exception ignored){}
    }
   }
  }
  return request("https://api.bilibili.com/x/player/playurl?bvid="+bv+"&cid="+cid+"&qn=127&fnval=4048&fnver=0&fourk=1");
 }
}
