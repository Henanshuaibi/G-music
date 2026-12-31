package cn.pulse.player;
import android.app.DownloadManager;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.*;
import android.widget.Toast;
import java.io.File;
import java.util.*;
import java.util.concurrent.*;

public final class TrackDownloads {
 private static final ExecutorService worker=Executors.newSingleThreadExecutor();
 private static final Set<String> resolving=Collections.synchronizedSet(new HashSet<>());
 public static void start(Context context,PlayerService.Track track){
  Context app=context.getApplicationContext();
  if(!track.url.startsWith("https://") && !track.url.startsWith("bili:") && !track.url.startsWith("bili-link:") && !track.url.startsWith("yt:") && !track.url.startsWith("auto:")){say(app,"本地歌曲已可离线播放");return;}
  if(!resolving.add(track.url)){say(app,"正在准备这首歌的下载");return;}say(app,"正在准备下载…");
  worker.execute(()->{try{
   DownloadManager manager=(DownloadManager)app.getSystemService(Context.DOWNLOAD_SERVICE);
   long old=app.getSharedPreferences("downloads",0).getLong(track.url,-1);
   if(old!=-1)try(Cursor c=manager.query(new DownloadManager.Query().setFilterById(old))){
    if(c!=null && c.moveToFirst()){
     int state=c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS));
     if(state==DownloadManager.STATUS_SUCCESSFUL){
      int uriCol=c.getColumnIndex(DownloadManager.COLUMN_LOCAL_URI);
      String localUri=uriCol>=0?c.getString(uriCol):null;
      if(localDownloadExists(app,manager,old,localUri)){say(app,"已下载，保存位置：Download/G music");return;}
     }else if(state!=DownloadManager.STATUS_FAILED){
      say(app,"这首歌已在下载队列中");return;
     }
    }
   }
   String source=track.url,name=track.title,mime=null,extension=null;
   boolean bili=source.startsWith("bili:") || source.startsWith("bili-link:");
   boolean yt=source.startsWith("yt:");
   String ua=BiliClient.CHROME_UA;
   if(source.startsWith("auto:")){
    PlaylistImporter.ResolvedMedia rm=PlaylistImporter.resolveAutoTrack(app,track,false);
    source=rm.mediaUrl;mime=rm.mime;bili=rm.resolvedUrl.startsWith("bili:");yt=rm.resolvedUrl.startsWith("yt:");
    String rUa=rm.headers==null?null:rm.headers.get("User-Agent");
    ua=(rUa!=null && !rUa.isEmpty())?rUa:(yt?YtClient.VISIONOS_UA:BiliClient.CHROME_UA);
    if(mime!=null && mime.contains("flac"))extension="flac";
    else if(mime!=null && mime.contains("webm"))extension="webm";
    else extension="m4a";
   }else if(bili){BiliClient.Result result=BiliClient.open(source.startsWith("bili:")?source.substring(5):BiliClient.shortLink(source.substring(10)));if(result.parts.size()!=1)throw new java.io.IOException("请先播放并展开合集，再下载其中的单曲");source=result.media;name=result.parts.get(result.selected).title;mime=result.mime;if(!mime.startsWith("audio/"))throw new java.io.IOException("此资源未提供独立音轨，请选择其他版本");extension=mime.contains("flac")?"flac":(mime.contains("webm")?"webm":"m4a");}
   else if(yt){YtClient.Result result=YtClient.open(source);source=result.media;name=result.title;mime=result.mime;String rUa=result.headers.get("User-Agent");ua=(rUa!=null && !rUa.isEmpty())?rUa:YtClient.VISIONOS_UA;extension=mime.contains("webm")?"webm":"m4a";}
   if(extension==null){String path=Uri.parse(source).getLastPathSegment();java.util.regex.Matcher m=java.util.regex.Pattern.compile("(?i)\\.(mp3|m4a|aac|flac|ogg|opus|wav|webm|mp4)$").matcher(path==null?"":path);extension=m.find()?m.group(1).toLowerCase(Locale.ROOT):"m4a";}
   String safe=name.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]","_");if(safe.length()>70)safe=safe.substring(0,70);if(safe.isEmpty())safe="歌曲";
   DownloadManager.Request request=new DownloadManager.Request(Uri.parse(source)).setTitle(name).setDescription("G music · 歌曲下载").setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED).setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS,"G music/"+safe+"-"+System.currentTimeMillis()+"."+extension);
   if(mime!=null)request.setMimeType(mime);
   if(bili){
    for(Map.Entry<String,String> h:BiliClient.mediaHeaders().entrySet())request.addRequestHeader(h.getKey(),h.getValue());
   }else{
    request.addRequestHeader("User-Agent",ua);
   }
   long id=manager.enqueue(request);app.getSharedPreferences("downloads",0).edit().putLong(track.url,id).apply();say(app,"已开始下载，保存到 Download/G music");
  }catch(Exception ex){say(app,"下载未开始："+(ex.getMessage()==null?"请检查网络后重试":ex.getMessage()));}finally{resolving.remove(track.url);}});
 }
 private static boolean localDownloadExists(Context app,DownloadManager manager,long id,String localUri){
  try{
   Uri du=manager.getUriForDownloadedFile(id);
   if(du!=null){
    try(ParcelFileDescriptor pfd=app.getContentResolver().openFileDescriptor(du,"r")){
     if(pfd!=null)return true;
    }
   }
  }catch(Exception ignored){}
  if(localUri!=null && !localUri.isEmpty()){
   try{
    Uri u=Uri.parse(localUri);
    if("file".equals(u.getScheme())){
     String p=u.getPath();
     return p!=null && new File(p).isFile();
    }
    try(ParcelFileDescriptor pfd=app.getContentResolver().openFileDescriptor(u,"r")){
     return pfd!=null;
    }
   }catch(Exception ignored){}
  }
  return false;
 }
 private static void say(Context c,String text){new Handler(Looper.getMainLooper()).post(()->Toast.makeText(c,text,Toast.LENGTH_LONG).show());}
}
