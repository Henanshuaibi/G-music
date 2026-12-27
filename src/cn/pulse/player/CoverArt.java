package cn.pulse.player;
import android.content.*;
import android.graphics.*;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.util.LruCache;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import org.json.*;

/**
 * 歌曲封面加载、氛围模糊背景、自动取色与用户可自由调节设置：
 * - 支持本地内嵌专辑图（FLAC/MP3/M4A）、B站封面、YouTube 官方缩略图（自动裁去上下黑边）与网易云封面回退；
 * - 内置内存 + 磁盘有界缓存（上限 ~40 张），绝不膨胀体积；
 * - 提供与「视觉调节」一致的实时自由调节参数：封面模式（关/氛围背景/唱片+背景/仅唱片）、透明度、模糊度、唱片尺寸、通知栏封面与随封面自动取色。
 */
public final class CoverArt {
 public static final int MODE_OFF=0;
 public static final int MODE_BACKDROP=1;
 public static final int MODE_DISC_AND_BACKDROP=2;
 public static final int MODE_DISC_ONLY=3;
 public static final String[] MODE_NAMES={
  "关闭（纯黑 / 仅主题壁纸）",
  "氛围模糊背景（默认）",
  "中心旋转唱片 + 氛围背景",
  "仅中心旋转唱片（保持纯黑底）"
 };

 private static final String PREFS="cover_settings";
 private static final String URL_PREFS="cover_urls";
 private static final LruCache<String,Result> memCache=new LruCache<>(6);

 private CoverArt(){}

 public static final class Settings {
  public final int mode,opacity,blur,discSize;
  public final boolean notificationArt,dynamicColor;
  public Settings(int mode,int opacity,int blur,int discSize,boolean notificationArt,boolean dynamicColor){
   this.mode=clamp(mode,0,MODE_NAMES.length-1);
   this.opacity=clamp(opacity,0,90);
   this.blur=clamp(blur,0,100);
   this.discSize=clamp(discSize,55,100);
   this.notificationArt=notificationArt;
   this.dynamicColor=dynamicColor;
  }
  public static final Settings DEFAULT=new Settings(MODE_BACKDROP,38,68,78,true,false);
  public boolean showsBackdrop(){return (mode==MODE_BACKDROP || mode==MODE_DISC_AND_BACKDROP) && opacity>0;}
  public boolean showsDisc(){return mode==MODE_DISC_AND_BACKDROP || mode==MODE_DISC_ONLY;}
  public void save(Context c){
   c.getSharedPreferences(PREFS,0).edit()
    .putInt("mode",mode).putInt("opacity",opacity).putInt("blur",blur).putInt("discSize",discSize)
    .putBoolean("notificationArt",notificationArt).putBoolean("dynamicColor",dynamicColor).apply();
  }
  public static Settings load(Context c){
   SharedPreferences p=c.getSharedPreferences(PREFS,0);
   return new Settings(
    p.getInt("mode",DEFAULT.mode),
    p.getInt("opacity",DEFAULT.opacity),
    p.getInt("blur",DEFAULT.blur),
    p.getInt("discSize",DEFAULT.discSize),
    p.getBoolean("notificationArt",DEFAULT.notificationArt),
    p.getBoolean("dynamicColor",DEFAULT.dynamicColor)
   );
  }
  private static int clamp(int v,int lo,int hi){return Math.max(lo,Math.min(hi,v));}
 }

 public static final class Result {
  public final Bitmap square;
  public final int accentColor;
  public Result(Bitmap square,int accentColor){this.square=square;this.accentColor=accentColor;}
 }

 private static final Object COVER_IO_LOCK=new Object();
 private static final int MAX_COVER_URLS=4000;

 private static void pruneCoverUrlsIfNeeded(SharedPreferences p,SharedPreferences.Editor ed,int incoming){
  Map<String,?> all=p.getAll();
  int overflow=all.size()+incoming-MAX_COVER_URLS;
  if(overflow<=0)return;
  int toDrop=Math.max(overflow,Math.min(all.size(),500));
  for(String k:all.keySet()){
   if(toDrop--<=0)break;
   ed.remove(k);
  }
 }

 public static void rememberCoverUrl(Context c,String trackUrl,String picUrl){
  if(c==null || trackUrl==null || trackUrl.isEmpty() || picUrl==null || picUrl.trim().isEmpty())return;
  String clean=normalizeImageUrl(picUrl);
  if(clean.isEmpty())return;
  SharedPreferences p=c.getSharedPreferences(URL_PREFS,0);
  SharedPreferences.Editor ed=p.edit();
  pruneCoverUrlsIfNeeded(p,ed,1);
  ed.putString(trackUrl,clean).apply();
 }

 public static void rememberCoverUrls(Context c,Map<String,String> urls){
  if(c==null || urls==null || urls.isEmpty())return;
  SharedPreferences p=c.getSharedPreferences(URL_PREFS,0);
  SharedPreferences.Editor ed=p.edit();
  pruneCoverUrlsIfNeeded(p,ed,urls.size());
  for(Map.Entry<String,String> e:urls.entrySet()){
   String k=e.getKey(),v=normalizeImageUrl(e.getValue());
   if(k!=null && !k.isEmpty() && !v.isEmpty())ed.putString(k,v);
  }
  ed.apply();
 }

 public static String normalizeImageUrl(String raw){
  if(raw==null)return "";
  String s=raw.trim();
  if(s.startsWith("//"))s="https:"+s;
  else if(s.startsWith("http://"))s="https://"+s.substring(7);
  return s.startsWith("https://")?s:"";
 }

 public static String savedCoverUrl(Context c,String trackUrl){
  if(trackUrl==null || trackUrl.isEmpty())return "";
  if(c!=null){
   SharedPreferences p=c.getSharedPreferences(URL_PREFS,0);
   String saved=p.getString(trackUrl,"");
   if(saved.isEmpty() && trackUrl.startsWith("bili:")){
    String bv=trackUrl.substring(5).split("\\?",2)[0];
    saved=p.getString("bili:"+bv,"");
   }
   String norm=normalizeImageUrl(saved);
   if(!norm.isEmpty())return norm;
  }
  if(trackUrl.startsWith("yt:")){
   String id=YtClient.extractVideoId(trackUrl);
   if(id!=null && !id.isEmpty())return "https://i.ytimg.com/vi/"+id+"/hqdefault.jpg";
  }
  return "";
 }

 /** Synchronous loader (call on background thread). Returns square bitmap + extracted accent color, or null. */
 public static Result load(Context context,PlayerService.Track track){
  if(context==null || track==null || track.url==null || track.url.isEmpty())return null;
  Result hit=memCache.get(track.url);
  if(hit!=null && hit.square!=null && !hit.square.isRecycled())return hit;

  File cacheFile=cacheFileFor(context,track.url);
  if(cacheFile!=null){
   Bitmap b=null;
   synchronized(COVER_IO_LOCK){
    if(cacheFile.isFile() && cacheFile.length()>256)b=decodeBounded(cacheFile.getAbsolutePath(),420);
   }
   if(b!=null){
    Result r=new Result(b,extractAccentColor(b));
    memCache.put(track.url,r);
    return r;
   }
  }

  Bitmap fetched=null;
  String url=track.url;
  if(!url.startsWith("https://") && !url.startsWith("http://") && !url.startsWith("bili:") && !url.startsWith("bili-link:") && !url.startsWith("yt:") && !url.startsWith("auto:")){
   fetched=extractEmbeddedBitmap(context,url);
  }
  if(fetched==null && url.startsWith("auto:")){
   String savedPic=context.getSharedPreferences(URL_PREFS,0).getString(url,"");
   if(!savedPic.isEmpty()){
    String ref=savedPic.contains("gtimg.cn")?"https://y.qq.com/":(savedPic.contains("hdslb.com")?"https://www.bilibili.com/":"https://music.163.com/");
    byte[] bytes=downloadBytes(savedPic,ref,4500);
    if(bytes!=null)fetched=decodeAndCrop(bytes,false);
   }
  }
  if(fetched==null && url.startsWith("yt:")){
   String id=YtClient.extractVideoId(url);
   if(id!=null){
    byte[] bytes=downloadBytes("https://i.ytimg.com/vi/"+id+"/hqdefault.jpg",null,4000);
    if(bytes!=null)fetched=decodeAndCrop(bytes,true);
   }
  }
  if(fetched==null && (url.startsWith("bili:") || url.startsWith("bili-link:"))){
   String savedPic=context.getSharedPreferences(URL_PREFS,0).getString(url,"");
   if(savedPic.isEmpty() && url.startsWith("bili:")){
    String bv=url.substring(5).split("\\?",2)[0];
    savedPic=context.getSharedPreferences(URL_PREFS,0).getString("bili:"+bv,"");
    if(savedPic.isEmpty() && bv.matches("BV[0-9A-Za-z]{10}"))savedPic=fetchBiliPicUrl(bv);
    if(!savedPic.isEmpty())rememberCoverUrl(context,url,savedPic);
   }
   if(!savedPic.isEmpty()){
    byte[] bytes=downloadBytes(savedPic,"https://www.bilibili.com/",4500);
    if(bytes!=null)fetched=decodeAndCrop(bytes,false);
   }
  }
  if(fetched==null){
   String q=LrcLyrics.cleanSearchQuery(track);
   if(q.length()>=2 && !track.title.startsWith("B站视频") && !track.title.startsWith("YouTube 视频")){
    String nePic=fetchNeteaseCoverUrl(q);
    if(!nePic.isEmpty()){
     rememberCoverUrl(context,url,nePic);
     byte[] bytes=downloadBytes(nePic,"https://music.163.com/",4500);
     if(bytes!=null)fetched=decodeAndCrop(bytes,false);
    }
   }
  }
  if(fetched==null)return null;
  saveToDisk(context,cacheFile,fetched);
  Result r=new Result(fetched,extractAccentColor(fetched));
  memCache.put(track.url,r);
  return r;
 }

 private static Bitmap extractEmbeddedBitmap(Context context,String source){
  MediaMetadataRetriever mmr=new MediaMetadataRetriever();
  try{
   if(source.startsWith("content:"))mmr.setDataSource(context,Uri.parse(source));
   else mmr.setDataSource(source);
   byte[] pic=mmr.getEmbeddedPicture();
   if(pic!=null && pic.length>128)return decodeAndCrop(pic,false);
  }catch(Exception ignored){}
  finally{try{mmr.release();}catch(Exception ignored){}}
  return null;
 }

 private static String fetchBiliPicUrl(String bv){
  try{
   byte[] raw=downloadBytes("https://api.bilibili.com/x/web-interface/view?bvid="+bv,"https://www.bilibili.com/",4500);
   if(raw==null)return "";
   JSONObject root=new JSONObject(new String(raw,StandardCharsets.UTF_8));
   JSONObject d=root.optJSONObject("data");
   return d==null?"":normalizeImageUrl(d.optString("pic",""));
  }catch(Exception ignored){return "";}
 }

 static String parseNeteaseCoverUrl(String json){
  if(json==null || json.trim().isEmpty())return "";
  try{
   JSONObject root=new JSONObject(json);
   JSONObject res=root.optJSONObject("result");
   JSONArray songs=res==null?null:res.optJSONArray("songs");
   if(songs==null)return "";
   for(int i=0;i<songs.length();i++){
    JSONObject s=songs.optJSONObject(i);if(s==null)continue;
    JSONObject al=s.optJSONObject("album");if(al==null)al=s.optJSONObject("al");
    if(al!=null){
     String pic=normalizeImageUrl(al.optString("picUrl",al.optString("blurPicUrl","")));
     if(!pic.isEmpty() && !pic.contains("109951165647004069"))return pic+"?param=400y400";
    }
   }
  }catch(Exception ignored){}
  return "";
 }

 private static String fetchNeteaseCoverUrl(String query){
  try{
   String q=URLEncoder.encode(query,"UTF-8");
   String[] urls={
    "https://music.163.com/api/cloudsearch/pc?s="+q+"&type=1&limit=5",
    "https://music.163.com/api/search/get/web?s="+q+"&type=1&limit=5"
   };
   for(String url:urls){
    byte[] raw=downloadBytes(url,"https://music.163.com/",3800);
    if(raw!=null){
     String pic=parseNeteaseCoverUrl(new String(raw,StandardCharsets.UTF_8));
     if(!pic.isEmpty())return pic;
    }
   }
   return "";
  }catch(Exception ignored){return "";}
 }

 private static byte[] downloadBytes(String url,String referer,int timeoutMs){
  HttpURLConnection c=null;
  try{
   c=(HttpURLConnection)new URL(url).openConnection();
   c.setConnectTimeout(timeoutMs);c.setReadTimeout(timeoutMs);
   c.setRequestProperty("User-Agent",BiliClient.CHROME_UA);
   c.setRequestProperty("Connection","close");
   if(referer!=null)c.setRequestProperty("Referer",referer);
   if(c.getResponseCode()!=200)return null;
   ByteArrayOutputStream out=new ByteArrayOutputStream();
   try(InputStream in=c.getInputStream()){
    byte[] buf=new byte[8192];int n;
    while((n=in.read(buf))!=-1){out.write(buf,0,n);if(out.size()>2*1024*1024)return null;}
   }
   return out.toByteArray();
  }catch(Exception ignored){return null;}
  finally{if(c!=null)c.disconnect();}
 }

 static Bitmap decodeAndCrop(byte[] data,boolean trimYtLetterbox){
  if(data==null || data.length<64)return null;
  BitmapFactory.Options bounds=new BitmapFactory.Options();bounds.inJustDecodeBounds=true;
  BitmapFactory.decodeByteArray(data,0,data.length,bounds);
  if(bounds.outWidth<=0 || bounds.outHeight<=0)return null;
  BitmapFactory.Options opts=new BitmapFactory.Options();
  opts.inSampleSize=computeSampleSize(bounds.outWidth,bounds.outHeight,520);
  opts.inPreferredConfig=Bitmap.Config.ARGB_8888;
  Bitmap raw=BitmapFactory.decodeByteArray(data,0,data.length,opts);
  if(raw==null)return null;
  Bitmap out=centerSquareCrop(raw,400,trimYtLetterbox);
  if(out!=raw)raw.recycle();
  return out;
 }

 private static Bitmap decodeBounded(String path,int maxDim){
  BitmapFactory.Options bounds=new BitmapFactory.Options();bounds.inJustDecodeBounds=true;
  BitmapFactory.decodeFile(path,bounds);
  if(bounds.outWidth<=0 || bounds.outHeight<=0)return null;
  BitmapFactory.Options opts=new BitmapFactory.Options();
  opts.inSampleSize=computeSampleSize(bounds.outWidth,bounds.outHeight,maxDim);
  opts.inPreferredConfig=Bitmap.Config.ARGB_8888;
  return BitmapFactory.decodeFile(path,opts);
 }

 private static int computeSampleSize(int w,int h,int maxDim){
  int s=1;while(w/s>maxDim*2 || h/s>maxDim*2)s*=2;return s;
 }

 static Bitmap centerSquareCrop(Bitmap src,int maxSize,boolean trimYtLetterbox){
  int w=src.getWidth(),h=src.getHeight();
  int cropTop=0,cropH=h;
  if(trimYtLetterbox && w*3==h*4 && h>=180){
   // YouTube hqdefault.jpg (480x360) embeds 16:9 art inside 4:3 with 12.5% black bars top/bottom.
   cropTop=h/8;cropH=h-cropTop*2;
  }
  int side=Math.min(w,cropH);
  int x=(w-side)/2,y=cropTop+(cropH-side)/2;
  Bitmap sq=Bitmap.createBitmap(src,x,y,side,side);
  if(side<=maxSize)return sq;
  Bitmap scaled=Bitmap.createScaledBitmap(sq,maxSize,maxSize,true);
  if(scaled!=sq)sq.recycle();
  return scaled;
 }

 /** Generates a smooth blurred ambient backdrop in pure Java (fast, API 26-37 safe). */
 public static Bitmap makeAmbientBackdrop(Bitmap square,int blurPercent){
  if(square==null || square.isRecycled())return null;
  int b=Math.max(0,Math.min(100,blurPercent));
  if(b<=3)return square;
  int smallDim=Math.max(24,Math.round(220f-b*1.92f));
  Bitmap tiny=Bitmap.createScaledBitmap(square,smallDim,smallDim,true);
  int radius=b>=70?4:(b>=35?3:2);
  Bitmap blurred=boxBlur(tiny,radius,b>=50?2:1);
  if(blurred!=tiny)tiny.recycle();
  return blurred;
 }

 private static Bitmap boxBlur(Bitmap src,int radius,int passes){
  int w=src.getWidth(),h=src.getHeight();
  int[] pix=new int[w*h],tmp=new int[w*h];
  src.getPixels(pix,0,w,0,0,w,h);
  int div=radius*2+1;
  for(int pass=0;pass<passes;pass++){
   // Horizontal pass
   for(int y=0;y<h;y++){
    int row=y*w,sr=0,sg=0,sb=0;
    for(int k=-radius;k<=radius;k++){
     int c=pix[row+Math.max(0,Math.min(w-1,k))];
     sr+=(c>>16)&255;sg+=(c>>8)&255;sb+=c&255;
    }
    for(int x=0;x<w;x++){
     tmp[row+x]=0xff000000|((sr/div)<<16)|((sg/div)<<8)|(sb/div);
     int outC=pix[row+Math.max(0,x-radius)],inC=pix[row+Math.min(w-1,x+radius+1)];
     sr+=((inC>>16)&255)-((outC>>16)&255);
     sg+=((inC>>8)&255)-((outC>>8)&255);
     sb+=(inC&255)-(outC&255);
    }
   }
   // Vertical pass
   for(int x=0;x<w;x++){
    int sr=0,sg=0,sb=0;
    for(int k=-radius;k<=radius;k++){
     int c=tmp[Math.max(0,Math.min(h-1,k))*w+x];
     sr+=(c>>16)&255;sg+=(c>>8)&255;sb+=c&255;
    }
    for(int y=0;y<h;y++){
     pix[y*w+x]=0xff000000|((sr/div)<<16)|((sg/div)<<8)|(sb/div);
     int outC=tmp[Math.max(0,y-radius)*w+x],inC=tmp[Math.min(h-1,y+radius+1)*w+x];
     sr+=((inC>>16)&255)-((outC>>16)&255);
     sg+=((inC>>8)&255)-((outC>>8)&255);
     sb+=(inC&255)-(outC&255);
    }
   }
  }
  Bitmap out=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
  out.setPixels(pix,0,w,0,0,w,h);
  return out;
 }

 /** Extracts a bright, pleasant accent color from album art so rings/waveforms glow cleanly on dark surfaces. */
 public static int extractAccentColor(Bitmap bmp){
  if(bmp==null || bmp.isRecycled())return 0xffeeeeee;
  int w=bmp.getWidth(),h=bmp.getHeight();
  float[] hsv=new float[3];
  int[] buckets=new int[18];float[] sumH=new float[18],sumS=new float[18],sumV=new float[18];
  int stepX=Math.max(1,w/20),stepY=Math.max(1,h/20);
  for(int y=stepY/2;y<h;y+=stepY){
   for(int x=stepX/2;x<w;x+=stepX){
    int c=bmp.getPixel(x,y);
    Color.colorToHSV(c,hsv);
    if(hsv[1]<0.20f || hsv[2]<0.22f)continue;
    int bin=Math.min(17,(int)(hsv[0]/20f));
    buckets[bin]++;sumH[bin]+=hsv[0];sumS[bin]+=hsv[1];sumV[bin]+=hsv[2];
   }
  }
  int best=-1;float bestScore=0f;
  for(int i=0;i<18;i++){
   if(buckets[i]==0)continue;
   float avgS=sumS[i]/buckets[i],avgV=sumV[i]/buckets[i];
   float sc=buckets[i]*(0.45f+avgS*1.1f)*(0.4f+avgV*0.8f);
   if(sc>bestScore){bestScore=sc;best=i;}
  }
  if(best<0)return 0xffeeeeee;
  float[] out={sumH[best]/buckets[best],Math.max(0.32f,Math.min(0.76f,sumS[best]/buckets[best])),Math.max(0.78f,Math.min(0.98f,sumV[best]/buckets[best]+0.15f))};
  return Color.HSVToColor(out);
 }

 private static File cacheFileFor(Context c,String key){
  try{
   File dir=new File(c.getCacheDir(),"covers");
   if(!dir.exists())dir.mkdirs();
   MessageDigest md=MessageDigest.getInstance("SHA-256");
   byte[] dig=md.digest(key.getBytes(StandardCharsets.UTF_8));
   StringBuilder sb=new StringBuilder();
   for(int i=0;i<8;i++)sb.append(String.format(Locale.US,"%02x",dig[i]&255));
   return new File(dir,sb.toString()+".jpg");
  }catch(Exception e){return null;}
 }

 private static void saveToDisk(Context c,File target,Bitmap bmp){
  if(target==null || bmp==null)return;
  synchronized(COVER_IO_LOCK){
   File tmp=new File(target.getParentFile(),target.getName()+".tmp");
   try{
    File dir=target.getParentFile();
    if(dir!=null && dir.isDirectory()){
     File[] all=dir.listFiles();
     if(all!=null && all.length>42){
      Arrays.sort(all,(a,b)->Long.compare(a.lastModified(),b.lastModified()));
      for(int i=0;i<all.length-30;i++){
       if(!all[i].equals(target) && !all[i].equals(tmp))all[i].delete();
      }
     }
    }
    try(FileOutputStream fos=new FileOutputStream(tmp)){bmp.compress(Bitmap.CompressFormat.JPEG,86,fos);}
    if(!tmp.renameTo(target))tmp.delete();
   }catch(Exception ignored){tmp.delete();}
  }
 }
}
