package cn.pulse.player;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

public final class DeviceVivoAtomicCheck {
 private static void check(boolean ok,String msg){
  if(!ok)throw new AssertionError("FAIL: "+msg);
 }

 public static void main(String[] args)throws Exception{
  // 1. Exact vivo official protocol spellings & capability bitmask
  check("com.vivo.musicwidgetmix.support.service".equals(VivoAtomicBridge.VIVO_SUPPORT_SERVICE_ACTION),"vivo support service action");
  check("vivomusicmix.media.metadata.support_event".equals(VivoAtomicBridge.VIVO_SUPPORT_EVENT_KEY),"vivo support event key");
  check(VivoAtomicBridge.VIVO_SUPPORT_EVENT_ALL==4095L,"vivo full capability bitmask must be 4095");
  check("vivomusicmix.meida.extra.key.action".equals(VivoAtomicBridge.VIVO_EXTRA_KEY_ACTION),"vivo extra action key spelling");
  check("vivomusicmix.extra.lrc_change".equals(VivoAtomicBridge.VIVO_ACTION_LRC_CHANGE),"vivo lrc_change action");
  check("vivomusicmix.extra.key.lyric".equals(VivoAtomicBridge.VIVO_EXTRA_KEY_LYRIC),"vivo extra lyric key");
  check("vivomusicmix.extra.key.meidia_id".equals(VivoAtomicBridge.VIVO_EXTRA_KEY_MEDIA_ID),"vivo extra media id key spelling");
  check("vivomusicmix_current_list".equals(VivoAtomicBridge.VIVO_CURRENT_LIST_ID),"vivo current list id");
  check("vivomusicmix_favorite_list".equals(VivoAtomicBridge.VIVO_FAVORITE_LIST_ID),"vivo favorite list id");
  check("vivomusicmix_local_list".equals(VivoAtomicBridge.VIVO_LOCAL_LIST_ID),"vivo local list id");

  // 2. LRC formatting & shiftMs alignment (line time - shiftMs clamped >= 0)
  check("[01:02.345]".equals(VivoAtomicBridge.formatLrcTimestamp(62345)),"timestamp format");
  check("[00:00.000]".equals(VivoAtomicBridge.formatLrcTimestamp(-500)),"negative timestamp clamped");
  LrcLyrics lrc=LrcLyrics.parse("[00:01.00]第一句\n[00:05.50]第二句\n");
  String plain=VivoAtomicBridge.formatPlainLrc(lrc,0);
  check("[00:01.000]第一句\n[00:05.500]第二句".equals(plain),"plain lrc without shift: "+plain);
  String shifted=VivoAtomicBridge.formatPlainLrc(lrc,1500);
  check("[00:00.000]第一句\n[00:04.000]第二句".equals(shifted),"plain lrc with +1500ms shift: "+shifted);
  check(VivoAtomicBridge.formatPlainLrc(LrcLyrics.EMPTY,0).isEmpty(),"empty lyrics -> empty string");

  // 3. ColorOS/OEM lyricInfo JSON escaping
  String jsonWithLrc=VivoAtomicBridge.buildLyricInfoJson("夜曲 \"Live\"","周杰伦",plain,"bili:BV1test");
  check(jsonWithLrc.contains("\"songName\":\"夜曲 \\\"Live\\\"\"") && jsonWithLrc.contains("\"noLyric\":false") && jsonWithLrc.contains("\\n[00:05.500]"),"lyricInfo with lrc");
  String jsonNoLrc=VivoAtomicBridge.buildLyricInfoJson("","  ","","");
  check(jsonNoLrc.contains("\"songName\":\"G music\"") && jsonNoLrc.contains("\"artist\":\"G music\"") && jsonNoLrc.contains("\"noLyric\":true"),"lyricInfo fallback non-blank");

  // 4. Local track detection & deduplication across queue, favorites, and playlists
  PlayerService.Track net1=new PlayerService.Track("晴天","周杰伦","bili:BV1xx?cid=1",269000);
  PlayerService.Track net2=new PlayerService.Track("Shape","Ed","yt:abc12345678",233000);
  PlayerService.Track loc1=new PlayerService.Track("渡口","蔡琴","content://media/external/audio/1",295000);
  PlayerService.Track loc2=new PlayerService.Track("加州旅馆","Eagles","/storage/emulated/0/Music/hotel.flac",390000);
  check(!VivoAtomicBridge.isLocalTrack(net1) && !VivoAtomicBridge.isLocalTrack(net2),"remote tracks excluded from local list");
  check(VivoAtomicBridge.isLocalTrack(loc1) && VivoAtomicBridge.isLocalTrack(loc2),"local tracks recognized");
  PlaylistStore.Playlist pl=new PlaylistStore.Playlist("p1","无损收藏",Arrays.asList(loc1,loc2,net1));
  ArrayList<PlayerService.Track> locals=VivoAtomicBridge.collectLocalTracks(
   Arrays.asList(net1,loc1),
   Arrays.asList(net2,loc1),
   Collections.singletonList(pl)
  );
  check(locals.size()==2 && locals.get(0).url.equals(loc1.url) && locals.get(1).url.equals(loc2.url),"local tracks deduplicated in order");

  // 5. MediaId parsing & compat repeat/shuffle mapping
  check(VivoAtomicBridge.parseListIndex("gmusic_q_0",VivoAtomicBridge.QUEUE_ITEM_PREFIX)==0,"parse queue idx 0");
  check(VivoAtomicBridge.parseListIndex("gmusic_fav_12",VivoAtomicBridge.FAV_ITEM_PREFIX)==12,"parse fav idx 12");
  check(VivoAtomicBridge.parseListIndex("gmusic_loc_bad",VivoAtomicBridge.LOCAL_ITEM_PREFIX)==-1,"reject invalid idx");
  check(VivoAtomicBridge.parseListIndex("gmusic_q_-1",VivoAtomicBridge.QUEUE_ITEM_PREFIX)==-1,"reject negative idx");
  check(VivoAtomicBridge.mapCompatRepeatMode(1,PlaybackOrder.LIST)==PlaybackOrder.ONE,"repeat ONE");
  check(VivoAtomicBridge.mapCompatRepeatMode(2,PlaybackOrder.ONE)==PlaybackOrder.LIST,"repeat ALL -> LIST");
  check(VivoAtomicBridge.mapCompatShuffleMode(1,PlaybackOrder.LIST)==PlaybackOrder.SHUFFLE,"shuffle ON");
  check(VivoAtomicBridge.mapCompatShuffleMode(0,PlaybackOrder.SHUFFLE)==PlaybackOrder.LIST,"shuffle OFF restores LIST");
  check(VivoAtomicBridge.mapCompatShuffleMode(0,PlaybackOrder.ONE)==PlaybackOrder.ONE,"shuffle OFF preserves ONE");

  // 6. YouTube video ID extraction used by CoverArt.savedCoverUrl
  check("dQw4w9WgXcQ".equals(YtClient.extractVideoId("yt:dQw4w9WgXcQ")),"yt video id extraction");

  // 7. AndroidManifest.xml declares MediaBrowserService + vivo support service + audio category
  Path manifest=Paths.get("AndroidManifest.xml");
  if(Files.isRegularFile(manifest)){
   String xml=new String(Files.readAllBytes(manifest),StandardCharsets.UTF_8);
   check(xml.contains("android:appCategory=\"audio\""),"manifest appCategory=audio");
   check(xml.contains("android.media.browse.MediaBrowserService"),"manifest MediaBrowserService action");
   check(xml.contains("com.vivo.musicwidgetmix.support.service"),"manifest vivo support service action");
   check(xml.contains("android.intent.action.MEDIA_BUTTON"),"manifest MEDIA_BUTTON action");
   check(xml.contains("android:name=\".PlayerService\" android:exported=\"true\""),"PlayerService exported=true");
  }
  System.out.println("PASS: DeviceVivoAtomicCheck (all vivo Atomic Walkman protocol & manifest checks OK)");
 }
}
