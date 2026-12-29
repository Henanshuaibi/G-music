package cn.pulse.player;
import android.content.Context;
import android.media.MediaDescription;
import android.media.MediaMetadata;
import android.media.browse.MediaBrowser;
import android.media.session.MediaSession;
import android.net.Uri;
import android.os.Bundle;
import java.util.*;

/**
 * vivo OriginOS 原子随身听 / 原子岛（com.vivo.musicwidgetmix）及标准 MediaBrowserService 协议桥接：
 * - 完整声明 vivomusicmix 4095 全能力位（播控 / 整段歌词 / 进度拖动 / 取色 / 红心 / 循环 / 三大歌单列表）；
 * - 精确对齐 vivo 官方字段拼写（含 meida / meidia_id）下发 lrc_change 同步歌词；
 * - 提供「当前播放 / 我喜欢的音乐 / 本地音乐」三大媒体浏览目录与非空歌手副标题（杜绝歌名下显示 null）。
 */
public final class VivoAtomicBridge {
 public static final String VIVO_SUPPORT_SERVICE_ACTION="com.vivo.musicwidgetmix.support.service";
 public static final String ROOT_ID="gmusic_root";
 public static final String VIVO_CURRENT_LIST_ID="vivomusicmix_current_list";
 public static final String VIVO_FAVORITE_LIST_ID="vivomusicmix_favorite_list";
 public static final String VIVO_LOCAL_LIST_ID="vivomusicmix_local_list";
 public static final String QUEUE_ITEM_PREFIX="gmusic_q_";
 public static final String FAV_ITEM_PREFIX="gmusic_fav_";
 public static final String LOCAL_ITEM_PREFIX="gmusic_loc_";

 /** Full capability bitmask: controls(1|2|4) | lyrics(8) | seek(16) | color(32) | heart(64) | loop(128) | queue(256) | fav(512) | local(1024) | ext(2048) = 4095 */
 public static final String VIVO_SUPPORT_EVENT_KEY="vivomusicmix.media.metadata.support_event";
 public static final long VIVO_SUPPORT_EVENT_ALL=4095L;
 // Exact vivo OEM protocol key spellings ("meida" and "meidia_id" are intentional)
 public static final String VIVO_EXTRA_KEY_ACTION="vivomusicmix.meida.extra.key.action";
 public static final String VIVO_ACTION_LRC_CHANGE="vivomusicmix.extra.lrc_change";
 public static final String VIVO_EXTRA_KEY_LYRIC="vivomusicmix.extra.key.lyric";
 public static final String VIVO_EXTRA_KEY_MEDIA_ID="vivomusicmix.extra.key.meidia_id";
 public static final long VIVO_LRC_HEARTBEAT_MS=25000L;

 public static final String ANDROID_LYRIC_KEY="android.media.metadata.LYRIC";
 public static final String UCAR_LYRICS_WHOLE_KEY="ucar.media.metadata.LYRICS_WHOLE";
 public static final String UCAR_LYRICS_STATUS_KEY="ucar.media.metadata.LYRICS_STATUS";
 public static final String UCAR_TITLE_KEY="ucar.media.metadata.UCAR_TITLE";
 public static final String UCAR_ARTIST_KEY="ucar.media.metadata.UCAR_ARTIST";
 public static final String LYRIC_INFO_KEY="lyricInfo";

 // AndroidX MediaControllerCompat -> platform MediaSession custom actions for repeat/shuffle/rating
 public static final String ACTION_COMPAT_SET_REPEAT_MODE="android.support.v4.media.session.action.SET_REPEAT_MODE";
 public static final String ARG_COMPAT_REPEAT_MODE="android.support.v4.media.session.action.ARGUMENT_REPEAT_MODE";
 public static final String ACTION_COMPAT_SET_SHUFFLE_MODE="android.support.v4.media.session.action.SET_SHUFFLE_MODE";
 public static final String ARG_COMPAT_SHUFFLE_MODE="android.support.v4.media.session.action.ARGUMENT_SHUFFLE_MODE";
 public static final String ACTION_COMPAT_SET_RATING="android.support.v4.media.session.action.SET_RATING";
 public static final String ARG_COMPAT_RATING="android.support.v4.media.session.action.ARGUMENT_RATING";

 private static final int MAX_LRC_CHARS=32000;
 public static final int MAX_BROWSE_ITEMS=300;
 public static final int MAX_QUEUE_ITEMS=100;

 private VivoAtomicBridge(){}

 public static String nonBlank(String value,String fallback){
  if(value==null)return fallback;
  String t=value.trim();
  return t.isEmpty()?fallback:t;
 }

 public static String formatLrcTimestamp(int ms){
  int safe=Math.max(0,ms);
  int min=safe/60000;
  int sec=(safe%60000)/1000;
  int millis=safe%1000;
  return String.format(Locale.US,"[%02d:%02d.%03d]",min,sec,millis);
 }

 /** Formats LrcLyrics into standard line-timed LRC text aligned with the user's lyricShiftMs. */
 public static String formatPlainLrc(LrcLyrics lyrics,int shiftMs){
  if(lyrics==null || lyrics.isEmpty() || !lyrics.synced)return "";
  StringBuilder sb=new StringBuilder(Math.min(MAX_LRC_CHARS,lyrics.lines.size()*36));
  for(int i=0;i<lyrics.lines.size();i++){
   LrcLyrics.Line ln=lyrics.lines.get(i);
   if(ln==null || ln.text==null)continue;
   String text=ln.text.trim();
   if(text.isEmpty())continue;
   String primary=text.replace('\n',' ');
   String ts=formatLrcTimestamp(Math.max(0,ln.timeMs-shiftMs));
   if(sb.length()+ts.length()+primary.length()+2>MAX_LRC_CHARS)break;
   if(sb.length()>0)sb.append('\n');
   sb.append(ts).append(primary);
  }
  return sb.toString();
 }

 /** Builds ColorOS / universal OEM lyricInfo JSON alongside vivo LRC metadata. */
 public static String buildLyricInfoJson(String title,String artist,String plainLrc,String songId){
  String cleanTitle=nonBlank(title,"G music");
  String cleanArtist=nonBlank(artist,"G music");
  boolean hasLrc=plainLrc!=null && !plainLrc.isEmpty();
  StringBuilder sb=new StringBuilder((hasLrc?plainLrc.length()*2:0)+160);
  sb.append("{\"songName\":\"").append(escapeJson(cleanTitle)).append('"');
  sb.append(",\"artist\":\"").append(escapeJson(cleanArtist)).append('"');
  if(songId!=null && !songId.trim().isEmpty()){
   sb.append(",\"songId\":\"").append(escapeJson(songId.trim())).append('"');
  }
  if(hasLrc){
   String esc=escapeJson(plainLrc);
   sb.append(",\"lyricType\":0,\"noLyric\":false,\"lyric\":\"").append(esc).append("\",\"rawLyric\":\"").append(esc).append("\"}");
  }else{
   sb.append(",\"lyricType\":0,\"noLyric\":true,\"lyric\":\"\"}");
  }
  return sb.toString();
 }

 private static String escapeJson(String s){
  StringBuilder sb=new StringBuilder(s.length()+16);
  for(int i=0;i<s.length();i++){
   char c=s.charAt(i);
   if(c=='\\')sb.append("\\\\");
   else if(c=='"')sb.append("\\\"");
   else if(c=='\n')sb.append("\\n");
   else if(c=='\r')sb.append("\\r");
   else if(c=='\t')sb.append("\\t");
   else if(c<0x20)sb.append(String.format(Locale.US,"\\u%04x",(int)c));
   else sb.append(c);
  }
  return sb.toString();
 }

 public static Bundle buildVivoLrcExtras(String plainLrc,String mediaId){
  if(plainLrc==null || plainLrc.trim().isEmpty())return null;
  Bundle b=new Bundle();
  b.putString(VIVO_EXTRA_KEY_ACTION,VIVO_ACTION_LRC_CHANGE);
  b.putString(VIVO_EXTRA_KEY_LYRIC,plainLrc.trim());
  b.putString(VIVO_EXTRA_KEY_MEDIA_ID,mediaId==null?"":mediaId.trim());
  return b;
 }

 public static boolean isLocalTrack(PlayerService.Track t){
  if(t==null || t.url==null || t.url.isEmpty())return false;
  String u=t.url;
  return !SleepMode.isAmbientSource(u)
   && !u.startsWith("https://") && !u.startsWith("http://")
   && !u.startsWith("bili:") && !u.startsWith("bili-link:")
   && !u.startsWith("yt:") && !u.startsWith("auto:");
 }

 /** Collects deduplicated local tracks across queue, favorites, and user playlists for vivomusicmix_local_list. */
 public static ArrayList<PlayerService.Track> collectLocalTracks(
  List<PlayerService.Track> queue,
  List<PlayerService.Track> favorites,
  List<PlaylistStore.Playlist> playlists
 ){
  ArrayList<PlayerService.Track> out=new ArrayList<>();
  HashSet<String> seen=new HashSet<>();
  addLocalFrom(queue,seen,out);
  addLocalFrom(favorites,seen,out);
  if(playlists!=null){
   for(PlaylistStore.Playlist p:playlists){
    if(p!=null)addLocalFrom(p.tracks,seen,out);
    if(out.size()>=MAX_BROWSE_ITEMS)break;
   }
  }
  return out;
 }

 private static void addLocalFrom(List<PlayerService.Track> src,HashSet<String> seen,ArrayList<PlayerService.Track> out){
  if(src==null)return;
  for(PlayerService.Track t:src){
   if(out.size()>=MAX_BROWSE_ITEMS)return;
   if(isLocalTrack(t) && seen.add(t.url))out.add(t);
  }
 }

 public static int parseListIndex(String mediaId,String prefix){
  if(mediaId==null || prefix==null || !mediaId.startsWith(prefix))return -1;
  try{
   int idx=Integer.parseInt(mediaId.substring(prefix.length()));
   return idx>=0?idx:-1;
  }catch(NumberFormatException e){return -1;}
 }

 /** Maps AndroidX MediaSessionCompat repeat mode (0=NONE,1=ONE,2=ALL,3=GROUP) to PlaybackOrder. */
 public static int mapCompatRepeatMode(int compatRepeat,int currentMode){
  if(compatRepeat==1)return PlaybackOrder.ONE;
  if(compatRepeat==0 || compatRepeat==2 || compatRepeat==3)return PlaybackOrder.LIST;
  return currentMode;
 }

 /** Maps AndroidX MediaSessionCompat shuffle mode (0=NONE,1=ALL,2=GROUP) to PlaybackOrder. */
 public static int mapCompatShuffleMode(int compatShuffle,int currentMode){
  if(compatShuffle==1 || compatShuffle==2)return PlaybackOrder.SHUFFLE;
  if(compatShuffle==0 && currentMode==PlaybackOrder.SHUFFLE)return PlaybackOrder.LIST;
  return currentMode;
 }

 public static List<MediaBrowser.MediaItem> buildRootItems(){
  ArrayList<MediaBrowser.MediaItem> items=new ArrayList<>(3);
  items.add(browsableFolder(VIVO_CURRENT_LIST_ID,"当前播放","正在播放队列"));
  items.add(browsableFolder(VIVO_FAVORITE_LIST_ID,"我喜欢的音乐","收藏的红心歌曲"));
  items.add(browsableFolder(VIVO_LOCAL_LIST_ID,"本地音乐","已导入的本机音频"));
  return items;
 }

 private static MediaBrowser.MediaItem browsableFolder(String id,String title,String subtitle){
  MediaDescription desc=new MediaDescription.Builder()
   .setMediaId(id)
   .setTitle(title)
   .setSubtitle(subtitle)
   .setDescription(subtitle)
   .build();
  return new MediaBrowser.MediaItem(desc,MediaBrowser.MediaItem.FLAG_BROWSABLE);
 }

 public static List<MediaBrowser.MediaItem> buildTrackBrowseItems(Context ctx,List<PlayerService.Track> list,String prefix,int maxItems){
  if(list==null || list.isEmpty())return Collections.emptyList();
  int n=Math.min(list.size(),Math.max(1,maxItems));
  ArrayList<MediaBrowser.MediaItem> out=new ArrayList<>(n);
  for(int i=0;i<n;i++){
   PlayerService.Track t=list.get(i);
   if(t==null)continue;
   out.add(new MediaBrowser.MediaItem(buildDescription(ctx,prefix+i,t),MediaBrowser.MediaItem.FLAG_PLAYABLE));
  }
  return out;
 }

 public static List<MediaSession.QueueItem> buildSessionQueue(Context ctx,List<PlayerService.Track> tracks,int currentIndex,int maxItems){
  if(tracks==null || tracks.isEmpty())return Collections.emptyList();
  int cap=Math.max(1,maxItems);
  int start=0;
  if(tracks.size()>cap && currentIndex>=0){
   start=Math.max(0,Math.min(tracks.size()-cap,currentIndex-cap/3));
  }
  int end=Math.min(tracks.size(),start+cap);
  ArrayList<MediaSession.QueueItem> out=new ArrayList<>(end-start);
  for(int i=start;i<end;i++){
   PlayerService.Track t=tracks.get(i);
   if(t==null)continue;
   out.add(new MediaSession.QueueItem(buildDescription(ctx,QUEUE_ITEM_PREFIX+i,t),i));
  }
  return out;
 }

 private static MediaDescription buildDescription(Context ctx,String mediaId,PlayerService.Track t){
  String title=nonBlank(t.title,"未知歌曲");
  String artist=nonBlank(t.artist,"G music");
  MediaDescription.Builder b=new MediaDescription.Builder()
   .setMediaId(mediaId)
   .setTitle(title)
   .setSubtitle(artist)
   .setDescription(artist);
  String artUri=CoverArt.savedCoverUrl(ctx,t.url);
  if(!artUri.isEmpty())b.setIconUri(Uri.parse(artUri));
  if(t.expectedMs>0){
   Bundle ex=new Bundle();
   ex.putLong(MediaMetadata.METADATA_KEY_DURATION,t.expectedMs);
   b.setExtras(ex);
  }
  return b.build();
 }
}
