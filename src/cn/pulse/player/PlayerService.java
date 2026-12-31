package cn.pulse.player;
import android.app.*;
import android.content.*;
import android.media.*;
import android.media.browse.MediaBrowser;
import android.media.session.*;
import android.net.Uri;
import android.os.*;
import android.service.media.MediaBrowserService;
import java.util.*;
import java.io.*;
import java.net.*;
import java.util.concurrent.*;
import org.json.*;
public class PlayerService extends MediaBrowserService {
 public static class Track {
  public final String title,artist,url;public final int expectedMs;
  public Track(String t,String a,String u){this(t,a,u,0);}
  public Track(String t,String a,String u,int duration){title=t;artist=a;url=u;expectedMs=duration;}
 }
 public final ArrayList<Track> tracks=new ArrayList<>();
 public int index=-1;
 public String status="导入歌曲，点亮声音";
 private AudioPlayer player;
 private final HashSet<String> removedFromQueue=new HashSet<>();
 private PlaylistStore playlists;private ListeningHistory history;private ListeningStats stats;private ListeningSession listening;
 private FavoriteStore favorites;private int playbackMode;private final Random selectionRandom=new Random();
 private Track ambientTrack;
 private String mediaSource;private Map<String,String> mediaHeaders=new HashMap<>();private PcmAnalyzer analyzer;
 private final ExecutorService resolver=Executors.newSingleThreadExecutor();
 private final Handler main=new Handler(Looper.getMainLooper());
 private final Set<Runnable> listeners=new LinkedHashSet<>();
 private final Set<Object> analysisOwners=Collections.newSetFromMap(new IdentityHashMap<Object,Boolean>());
 private final Runnable releaseIdleAnalysis=()->{if(analysisOwners.isEmpty())releaseAnalysis();};
 private int generation=0;
 private MediaSession session;
 private AudioManager audio;
 private PowerManager.WakeLock cpuWakeLock;
 private android.net.wifi.WifiManager.WifiLock netWifiLock;
 private AudioFocusRequest focus;
 private boolean ready=false,loading=false,seeking=false,playWhenReady=false,foreground=false,resumeFocus=false;
 private int savedPosition=0,savedDuration=0,seekTarget=0,autoRecoverCount=0,aaRouteRebuildCount=0;
 private long aaRouteWindowMs=0L;
 private long stablePlaySinceElapsed=0L;
 private String activeResolveKey="";
 private final Runnable checkpoint=new Runnable(){public void run(){if(playing()){if(autoRecoverCount>0 && stablePlaySinceElapsed>0L && SystemClock.elapsedRealtime()-stablePlaySinceElapsed>=60000L)autoRecoverCount=0;syncPowerLocks();savePlayback();preProbeNext();main.postDelayed(this,5000);}}};
 public class LocalBinder extends Binder {public PlayerService get(){return PlayerService.this;}}
 public IBinder onBind(Intent i){
  if(i!=null){
   String act=i.getAction();
   if(SERVICE_INTERFACE.equals(act) || VivoAtomicBridge.VIVO_SUPPORT_SERVICE_ACTION.equals(act)){
    return super.onBind(new Intent(SERVICE_INTERFACE));
   }
   if(act!=null)return null;
  }
  return new LocalBinder();
 }
 public BrowserRoot onGetRoot(String clientPackageName,int clientUid,Bundle rootHints){
  return new BrowserRoot(VivoAtomicBridge.ROOT_ID,null);
 }
 public void onLoadChildren(String parentId,Result<List<MediaBrowser.MediaItem>> result){
  if(VivoAtomicBridge.ROOT_ID.equals(parentId)){
   result.sendResult(VivoAtomicBridge.buildRootItems());
  }else if(VivoAtomicBridge.VIVO_CURRENT_LIST_ID.equals(parentId)){
   result.sendResult(VivoAtomicBridge.buildTrackBrowseItems(this,tracks,VivoAtomicBridge.QUEUE_ITEM_PREFIX,VivoAtomicBridge.MAX_BROWSE_ITEMS));
  }else if(VivoAtomicBridge.VIVO_FAVORITE_LIST_ID.equals(parentId)){
   result.sendResult(VivoAtomicBridge.buildTrackBrowseItems(this,favorites==null?Collections.emptyList():favorites.list(),VivoAtomicBridge.FAV_ITEM_PREFIX,VivoAtomicBridge.MAX_BROWSE_ITEMS));
  }else if(VivoAtomicBridge.VIVO_LOCAL_LIST_ID.equals(parentId)){
   musicStores();
   ArrayList<Track> locals=VivoAtomicBridge.collectLocalTracks(tracks,favorites==null?Collections.emptyList():favorites.list(),playlists==null?Collections.emptyList():playlists.list());
   result.sendResult(VivoAtomicBridge.buildTrackBrowseItems(this,locals,VivoAtomicBridge.LOCAL_ITEM_PREFIX,VivoAtomicBridge.MAX_BROWSE_ITEMS));
  }else{
   result.sendResult(Collections.emptyList());
  }
 }
 private void notifyBrowseChanged(String... parentIds){
  if(audio==null || parentIds==null)return;
  for(String id:parentIds){try{notifyChildrenChanged(id);}catch(Throwable ignored){}}
 }
 private void playFromExternalMediaId(String mediaId){
  if(mediaId==null || mediaId.isEmpty())return;
  int qIdx=VivoAtomicBridge.parseListIndex(mediaId,VivoAtomicBridge.QUEUE_ITEM_PREFIX);
  if(qIdx>=0 && qIdx<tracks.size()){play(qIdx);return;}
  int fIdx=VivoAtomicBridge.parseListIndex(mediaId,VivoAtomicBridge.FAV_ITEM_PREFIX);
  if(fIdx>=0 && favorites!=null){
   ArrayList<Track> favs=favorites.list();
   if(fIdx<favs.size()){playPlaylist(favs,fIdx);return;}
  }
  int lIdx=VivoAtomicBridge.parseListIndex(mediaId,VivoAtomicBridge.LOCAL_ITEM_PREFIX);
  if(lIdx>=0){
   musicStores();
   ArrayList<Track> locals=VivoAtomicBridge.collectLocalTracks(tracks,favorites==null?Collections.emptyList():favorites.list(),playlists==null?Collections.emptyList():playlists.list());
   if(lIdx<locals.size()){playPlaylist(locals,lIdx);return;}
  }
  if(VivoAtomicBridge.VIVO_CURRENT_LIST_ID.equals(mediaId)){
   if(current()!=null)resume();else if(!tracks.isEmpty())play(0);
  }else if(VivoAtomicBridge.VIVO_FAVORITE_LIST_ID.equals(mediaId) && favorites!=null){
   ArrayList<Track> favs=favorites.list();
   if(!favs.isEmpty())playPlaylist(favs,0);
  }else if(VivoAtomicBridge.VIVO_LOCAL_LIST_ID.equals(mediaId)){
   musicStores();
   ArrayList<Track> locals=VivoAtomicBridge.collectLocalTracks(tracks,favorites==null?Collections.emptyList():favorites.list(),playlists==null?Collections.emptyList():playlists.list());
   if(!locals.isEmpty())playPlaylist(locals,0);
  }
 }
 private void applyExternalRating(Rating rating){
  Track track=current();
  if(track==null || !canFavorite(track)){update();return;}
  boolean want;
  if(rating==null || !rating.isRated()){
   want=!isFavorite(track);
  }else if(rating.getRatingStyle()==Rating.RATING_HEART){
   want=rating.hasHeart();
  }else if(rating.getRatingStyle()==Rating.RATING_THUMB_UP_DOWN){
   want=rating.isThumbUp();
  }else{
   want=!isFavorite(track);
  }
  if(want!=isFavorite(track))toggleFavorite(track);
  else update();
 }
 private final BroadcastReceiver noisy=new BroadcastReceiver(){public void onReceive(Context c,Intent i){if(uacOpening || (uacSession!=null && uacSession.healthy()))return;pauseWithReason("耳机/蓝牙断开广播");}};
 private final BroadcastReceiver volumeReceiver=new BroadcastReceiver(){
  public void onReceive(Context c,Intent i){
   if(audio==null || !SleepMode.isSystemCapActive(PlayerService.this,audio))return;
   if(uacSession!=null && uacSession.healthy())return;
   SleepMode.clampSystemVolumeIfNeeded(PlayerService.this,audio);
  }
 };
 public void onCreate(){
  super.onCreate();BluetoothInspector.attach(this);BiliClient.loadUserSessdata(this);SharedPreferences favoritePrefs=getSharedPreferences("favorites",0);favorites=new FavoriteStore(new FavoriteStore.Storage(){public String read(){return favoritePrefs.getString("items","[]");}public void write(String data){favoritePrefs.edit().putString("items",data).apply();}});playbackMode=getSharedPreferences("playback",0).getInt("mode",0);removedFromQueue.addAll(favoritePrefs.getStringSet("removedFromQueue",Collections.emptySet()));audio=(AudioManager)getSystemService(AUDIO_SERVICE);
  coverExec.execute(()->{
   Convolver.preloadCustomIr(this);
   SofaHrtf.preload(this);
   main.post(this::refreshDsp);
  });
  musicStores();restoreQueue();
  if(SleepMode.hasPendingSnapshot(this) || SleepMode.isActive(this)){
   SleepMode.restoreSnapshotIfPending(this,audio,true);
   SleepMode.setActive(this,false);
  }
  if(UsbExclusive.smartAutoTune(this) && current()!=null){
   smartDecision=SmartAutoTuner.resolveInitial(this,current().url,current().title,current().artist);
  }
  focus=new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()).setOnAudioFocusChangeListener(this::audioFocusChanged,main).build();
  NotificationManager nm=(NotificationManager)getSystemService(NOTIFICATION_SERVICE);
  if(nm!=null){
   nm.createNotificationChannel(new NotificationChannel("music","音乐播放",NotificationManager.IMPORTANCE_LOW));
   NotificationChannel earCh=new NotificationChannel("ear_care","护耳透气提醒",NotificationManager.IMPORTANCE_DEFAULT);
   earCh.setDescription("连续佩戴耳机久听后的轻柔静默休息提醒");
   earCh.setSound(null,null);
   earCh.enableVibration(false);
   nm.createNotificationChannel(earCh);
  }
  session=new MediaSession(this,"G music");
  session.setRatingType(Rating.RATING_HEART);
  Intent launchMain=new Intent(this,MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP|Intent.FLAG_ACTIVITY_CLEAR_TOP);
  session.setSessionActivity(PendingIntent.getActivity(this,0,launchMain,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE));
  session.setCallback(new MediaSession.Callback(){
   public void onCustomAction(String action,Bundle extras){
    if("favorite".equals(action))notificationFavorite(extras==null?null:extras.getString("source"));
    else if("playback_mode".equals(action))cyclePlaybackMode();
    else if(VivoAtomicBridge.ACTION_COMPAT_SET_REPEAT_MODE.equals(action) && extras!=null){
     setPlaybackMode(VivoAtomicBridge.mapCompatRepeatMode(extras.getInt(VivoAtomicBridge.ARG_COMPAT_REPEAT_MODE,-1),playbackMode));
    }else if(VivoAtomicBridge.ACTION_COMPAT_SET_SHUFFLE_MODE.equals(action) && extras!=null){
     setPlaybackMode(VivoAtomicBridge.mapCompatShuffleMode(extras.getInt(VivoAtomicBridge.ARG_COMPAT_SHUFFLE_MODE,-1),playbackMode));
    }else if(VivoAtomicBridge.ACTION_COMPAT_SET_RATING.equals(action) && extras!=null){
     Object raw=null;
     try{raw=extras.getParcelable(VivoAtomicBridge.ARG_COMPAT_RATING);}catch(RuntimeException ignored){}
     applyExternalRating(raw instanceof Rating?(Rating)raw:null);
    }
   }
   public void onSetRating(Rating rating){applyExternalRating(rating);}
   public void onPrepare(){if(current()==null && !tracks.isEmpty())play(0);}
   public void onPrepareFromMediaId(String mediaId,Bundle extras){playFromExternalMediaId(mediaId);}
   public void onPlayFromMediaId(String mediaId,Bundle extras){playFromExternalMediaId(mediaId);}
   public void onSkipToQueueItem(long id){if(id>=0 && id<tracks.size())play((int)id);}
   public void onPlay(){resume();}
   public void onPause(){pauseWithReason("锁屏/耳机媒体暂停键");}
   public void onSkipToNext(){next(1);}
   public void onSkipToPrevious(){next(-1);}
   public void onSeekTo(long p){seek((int)p);}
   public void onStop(){pauseWithReason("系统媒体中心停止指令");if(foreground){stopForeground(false);foreground=false;}}
  });
  session.setActive(true);
  setSessionToken(session.getSessionToken());
  IntentFilter f=new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY);
  if(Build.VERSION.SDK_INT>=33)registerReceiver(noisy,f,Context.RECEIVER_NOT_EXPORTED);else registerReceiver(noisy,f);
  IntentFilter vf=new IntentFilter("android.media.VOLUME_CHANGED_ACTION");
  if(Build.VERSION.SDK_INT>=33)registerReceiver(volumeReceiver,vf,Context.RECEIVER_NOT_EXPORTED);else registerReceiver(volumeReceiver,vf);
  IntentFilter uf=new IntentFilter(UsbDacDriver.ACTION_USB_PERMISSION);
  uf.addAction(android.hardware.usb.UsbManager.ACTION_USB_DEVICE_ATTACHED);
  uf.addAction(android.hardware.usb.UsbManager.ACTION_USB_DEVICE_DETACHED);
  if(Build.VERSION.SDK_INT>=33)registerReceiver(usbReceiver,uf,Context.RECEIVER_NOT_EXPORTED);else registerReceiver(usbReceiver,uf);
  hadUsbOutput=UsbExclusive.hasUsbOutput(audio);
  hadExternalAudio=hasAnyExternalOutput(audio);
  syncProfileForCurrentOutput();
  headTracker.setStatusListener(()->main.post(this::update));
  syncHeadTracker();
  audio.registerAudioDeviceCallback(usbDeviceCallback,main);
  PowerManager pm=(PowerManager)getSystemService(POWER_SERVICE);
  if(pm!=null){cpuWakeLock=pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"cn.pulse.player:audio");cpuWakeLock.setReferenceCounted(false);}
  android.net.wifi.WifiManager wm=(android.net.wifi.WifiManager)getApplicationContext().getSystemService(WIFI_SERVICE);
  if(wm!=null){netWifiLock=wm.createWifiLock(Build.VERSION.SDK_INT>=29?android.net.wifi.WifiManager.WIFI_MODE_FULL_LOW_LATENCY:android.net.wifi.WifiManager.WIFI_MODE_FULL_HIGH_PERF,"cn.pulse.player:wifi");netWifiLock.setReferenceCounted(false);}
  floatingLyrics=new FloatingLyrics.Controller(this,main);
  update();
 }
 public int onStartCommand(Intent i,int flags,int id){
  boolean isMediaBtn=false;
  if(i!=null){
   String a=i.getAction();
   if("toggle".equals(a))toggle();
   else if("next".equals(a))next(1);
   else if("prev".equals(a))next(-1);
   else if("favorite".equals(a))notificationFavorite(i.getStringExtra("source"));
   else if("playback_mode".equals(a))cyclePlaybackMode();
   else if("ear_rest_5m".equals(a))startEarCareRestBreak();
   else if("ear_dismiss".equals(a))dismissEarCareReminder();
   else if(Intent.ACTION_MEDIA_BUTTON.equals(a)){
    isMediaBtn=true;
    android.view.KeyEvent ke=null;
    try{ke=i.getParcelableExtra(Intent.EXTRA_KEY_EVENT);}catch(RuntimeException ignored){}
    if(ke!=null && ke.getAction()==android.view.KeyEvent.ACTION_DOWN && ke.getRepeatCount()==0){
     int kc=ke.getKeyCode();
     if(kc==android.view.KeyEvent.KEYCODE_MEDIA_PLAY)resume();
     else if(kc==android.view.KeyEvent.KEYCODE_MEDIA_PAUSE)pauseWithReason("硬件媒体暂停键");
     else if(kc==android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE || kc==android.view.KeyEvent.KEYCODE_HEADSETHOOK)toggle();
     else if(kc==android.view.KeyEvent.KEYCODE_MEDIA_NEXT)next(1);
     else if(kc==android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS)next(-1);
     else if(kc==android.view.KeyEvent.KEYCODE_MEDIA_STOP)pauseWithReason("硬件媒体停止键");
    }
   }
  }
  if(playWhenReady || foreground)ensureForeground();
  else if(isMediaBtn && Build.VERSION.SDK_INT>=26){
   // Satisfy Android 8-15 startForegroundService() contract when a media button arrives without starting playback.
   try{
    if(Build.VERSION.SDK_INT>=29)startForeground(1,notification(),android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
    else startForeground(1,notification());
    stopForeground(true);foreground=false;
   }catch(RuntimeException ignored){}
  }
  return START_STICKY;
 }
 public Track current(){if(ambientTrack!=null)return ambientTrack;return index>=0 && index<tracks.size()?tracks.get(index):null;}
 public boolean isAmbientOnlyActive(){return ambientTrack!=null;}
 public boolean playing(){try{return ready && player!=null && player.playing();}catch(IllegalStateException e){return false;}}
 public boolean playRequested(){return playWhenReady;}
 public int position(){if(ready && !seeking)try{savedPosition=Math.max(0,player.position());}catch(IllegalStateException ignored){}return savedPosition;}
 public int duration(){if(ready)try{savedDuration=Math.max(0,player.duration());}catch(IllegalStateException ignored){}return savedDuration;}
 public int audioSession(){return ready?player.session():0;}
 public void clear(){ambientTrack=null;for(Track t:tracks)removedFromQueue.add(t.url);persistRemoved();clearPrePicked();closeWarmedHttp();resetPlayer();smartDecision=null;closeUacSession(true);tracks.clear();index=-1;currentLyrics=LrcLyrics.EMPTY;lyricsTrackUrl="";lyricsSource="";lyricsLoading=false;currentCover=null;coverTrackUrl="";status="导入歌曲，点亮声音";persistQueue();update();stopPlaybackService();}
 public void add(List<Track> t){tracks.addAll(t);for(Track track:t)removedFromQueue.remove(track.url);invalidateNext();persistRemoved();persistQueue();}
 public int addUnique(List<Track> list){
  if(list==null || list.isEmpty())return 0;
  HashSet<String> existing=new HashSet<>();
  for(Track t:tracks)existing.add(t.url);
  int count=0;
  for(Track t:list){
   if(t!=null && existing.add(t.url)){tracks.add(t);removedFromQueue.remove(t.url);count++;}
  }
  if(count>0){invalidateNext();persistRemoved();persistQueue();update();}
  return count;
 }
 public void play(int n){if(n<0 || n>=tracks.size())return;ambientTrack=null;consecutiveLoadErrors=0;autoRecoverCount=0;load(n,0);}
 private void loadAmbientTrack(Track amb){
  if(amb==null || !SleepMode.isAmbientSource(amb.url))return;
  clearPrePicked();resetPlayer();
  ambientTrack=amb;
  final int ticket=generation;
  savedPosition=0;savedDuration=0;loading=true;playWhenReady=true;
  status="正在启动纯声景…";
  currentLyrics=LrcLyrics.EMPTY;lyricsTrackUrl=amb.url;lyricsSource="";lyricsLoading=false;
  currentCover=null;coverTrackUrl=amb.url;
  try{
   player=createPlayer(new AudioPlayer.Listener(){
    public void prepared(){if(ticket!=generation)return;onPrepared(ticket);}
    public void completed(){}
    public void seekCompleted(){if(ticket!=generation || !ready || !seeking)return;seeking=false;startWhenReady();}
    public void failed(){
     if(ticket!=generation)return;
     if(audio!=null && uacSession!=null && !uacSession.healthy()){
      android.hardware.usb.UsbManager um=(android.hardware.usb.UsbManager)getSystemService(USB_SERVICE);
      if(UsbDacDriver.findDac(um)==null){
       if(playWhenReady)pauseWithReason("USB 解码器已断开");
       resetPlayer();closeUacSession(false);UsbExclusive.clear(audio);syncProfileForCurrentOutput();
       usbStatus="USB 解码器已拔出，已自动暂停保护";status="USB 解码器已拔出，已自动暂停保护";update();return;
      }
     }
     if(player instanceof HiResPlayer && ((HiResPlayer)player).consumeAaudioRouteLost()){
      syncProfileForCurrentOutput();
      if(audio!=null)BluetoothInspector.refresh();
      long nowMs=SystemClock.elapsedRealtime();
      if(nowMs-aaRouteWindowMs>6000L){aaRouteWindowMs=nowMs;aaRouteRebuildCount=0;}
      if(++aaRouteRebuildCount>=3)HiResPlayer.disableAaudioForSession();
      boolean cont=playWhenReady;Track keep=ambientTrack;resetPlayer();ambientTrack=keep;
      if(cont && keep!=null){
       loading=true;playWhenReady=true;
       status="音频输出已切换，正在无缝衔接声景…";
       ensureForeground();update();
       final int rg=generation;
       main.postDelayed(()->{if(rg==generation && playWhenReady && ambientTrack!=null)loadAmbientTrack(ambientTrack);},80L);
      }else{status="音频输出已切换，点播放继续";update();}
      return;
     }
     loadError(ticket,"纯声景音频链路暂时不可用");
    }
   });
   ensureForeground();update();
  }catch(Exception e){loadError(ticket,"无法启动纯声景，请重试");return;}
  setSource(ticket,player,amb.url,Collections.emptyMap(),0,Collections.emptyList());
 }
 private void load(int n,int position){
  if(n<0 || n>=tracks.size())return;int knownDuration=n==index?savedDuration:0;clearPrePicked();resetPlayer();final int ticket=generation;index=n;savedPosition=Math.max(0,position);savedDuration=Math.max(knownDuration,Math.max(0,current().expectedMs));loading=true;playWhenReady=true;status="正在载入…";bookmark(getSharedPreferences("MainActivity",0).edit()).apply();
  try{
   player=createPlayer(new AudioPlayer.Listener(){
    public void prepared(){if(ticket!=generation)return;onPrepared(ticket);}
    public void completed(){
     if(ticket==generation && ready && playWhenReady && !seeking){
      autoRecoverCount=0;consecutiveLoadErrors=0;
      autoNext();
     }
    }
    public void seekCompleted(){if(ticket!=generation || !ready || !seeking)return;if(savedPosition!=seekTarget){issueSeek();return;}seeking=false;savedPosition=player.position();if(analyzer!=null)analyzer.seek(savedPosition);startWhenReady();savePlayback();}
    public void failed(){
     if(ticket!=generation)return;
     int at=position();
     if(audio!=null && uacSession!=null && !uacSession.healthy()){
      android.hardware.usb.UsbManager um=(android.hardware.usb.UsbManager)getSystemService(USB_SERVICE);
      if(UsbDacDriver.findDac(um)==null){
       if(playWhenReady)pauseWithReason("USB 解码器已断开");
       parkPlayer(at);
       closeUacSession(false);UsbExclusive.clear(audio);
       syncProfileForCurrentOutput();
       usbStatus="USB 解码器已拔出，已自动暂停保护";
       status="USB 解码器已拔出，已自动暂停保护";
       update();
       return;
      }
     }
     if(player instanceof HiResPlayer && ((HiResPlayer)player).consumeAaudioRouteLost()){
      syncProfileForCurrentOutput();
      if(audio!=null)BluetoothInspector.refresh();
      long nowMs=SystemClock.elapsedRealtime();
      if(nowMs-aaRouteWindowMs>6000L){aaRouteWindowMs=nowMs;aaRouteRebuildCount=0;}
      if(++aaRouteRebuildCount>=3)HiResPlayer.disableAaudioForSession();
      boolean continuing=playWhenReady;
      int keepLen=duration();
      resetPlayer();
      savedPosition=Math.max(0,at);savedDuration=keepLen;
      if(!continuing){
       status="音频输出已切换，点播放继续";
       savePlayback();update();
       return;
      }
      loading=true;playWhenReady=true;
      status="音频输出已切换，正在无缝衔接…";
      ensureForeground();update();
      final int retryGen=generation;
      main.postDelayed(()->{if(retryGen==generation && playWhenReady)load(index,savedPosition);},80L);
      return;
     }
     if(audio!=null && ready && playWhenReady && autoRecoverCount<5){
      autoRecoverCount++;
      final int attempt=autoRecoverCount;
      final long delayMs=attempt==1?300L:(attempt==2?1200L:(attempt==3?2500L:(attempt==4?4000L:6000L)));
      if(activeResolveKey!=null && activeResolveKey.startsWith("yt:"))YtClient.markActiveClientDegraded();
      recordPause("网络/解码波动，自动断点重连第"+attempt+"次");
      if(uacSession!=null && !uacSession.healthy())closeUacSession(false);
      int keepLen=duration();
      resetPlayer();
      savedPosition=Math.max(0,at);savedDuration=keepLen;
      loading=true;playWhenReady=true;
      status="网络波动，正在断点重连（第"+attempt+"次）…";
      ensureForeground();update();
      final int retryGen=generation;
      main.postDelayed(()->{if(retryGen==generation && playWhenReady)load(index,savedPosition);},delayMs);
      return;
     }
     loadError(ticket,"无法播放：链接失效、格式不支持或网络不可用");
    }
   });
   ensureForeground();update();
  }catch(Exception e){loadError(ticket,"无法启动播放器，请重试");return;}
  final AudioPlayer target=player;final Track curTrack=current();final String source=curTrack.url;
  activeResolveKey=source;
  if(!source.equals(lyricsTrackUrl)){currentLyrics=LrcLyrics.EMPTY;lyricsTrackUrl="";}
  if(!source.equals(coverTrackUrl)){currentCover=null;coverTrackUrl="";}
  reloadLyrics();reloadCover();
  File diskCached=AudioDiskCache.get(this,source);
  if(diskCached!=null){
   setSource(ticket,target,diskCached.getAbsolutePath(),Collections.emptyMap(),0,Collections.emptyList());
   return;
  }
  if(source.startsWith("yt:")){
   PreResolved pre=takePreResolved(source);
   if(pre!=null){
    if(pre.ytResult!=null && (curTrack.title.startsWith("YouTube 视频") || curTrack.expectedMs<=0)){
     Track enriched=new Track(pre.ytResult.title,"YouTube · "+pre.ytResult.author,"yt:"+pre.ytResult.videoId,pre.ytResult.expectedMs);
     tracks.set(index,enriched);favorites.refresh(enriched);persistQueue();reloadLyrics();reloadCover();
     savedDuration=Math.max(savedDuration,pre.ytResult.expectedMs);
     if(UsbExclusive.smartAutoTune(this))applySmartAutoTuneForCurrentTrack();
    }
    setSource(ticket,target,pre.mediaUrl,pre.headers,pre.bitrateKbps,pre.backupUrls);
    return;
   }
   status="正在读取油管音频…";update();
   resolver.execute(()->{
    try{
     YtClient.Result res=YtClient.open(source);
     main.post(()->{
      if(ticket!=generation || player!=target)return;
      if(curTrack.title.startsWith("YouTube 视频") || curTrack.expectedMs<=0){
       Track enriched=new Track(res.title,"YouTube · "+res.author,"yt:"+res.videoId,res.expectedMs);
       tracks.set(index,enriched);favorites.refresh(enriched);persistQueue();reloadLyrics();reloadCover();
       savedDuration=Math.max(savedDuration,res.expectedMs);
       if(UsbExclusive.smartAutoTune(this))applySmartAutoTuneForCurrentTrack();
      }
      setSource(ticket,target,res.media,res.headers,res.bitrateKbps,Collections.emptyList());
     });
    }catch(Exception ytErr){
     String q=YtClient.crossSourceQuery(curTrack);
     if(!q.isEmpty() && !curTrack.title.startsWith("YouTube 视频")){
      main.post(()->{if(ticket==generation && player==target){status="油管未连接，正自动匹配 B站音源…";update();}});
      try{
       ArrayList<Track> cands=BiliClient.search(q,1,10,6500);
       Track alt=YtClient.pickBestFallback(cands,curTrack);
       if(alt!=null && alt.url.startsWith("bili:")){
        BiliClient.Result bres=BiliClient.open(alt.url.substring(5));
        final String fbKey=bres.parts.isEmpty()?alt.url:bres.parts.get(bres.selected).url;
        main.post(()->{
         if(ticket!=generation || player!=target)return;
         crossSourceFallback=true;activeResolveKey=fbKey;
         if(audio!=null)android.widget.Toast.makeText(PlayerService.this,"当前未连油管，已自动切 B站音源播放",android.widget.Toast.LENGTH_SHORT).show();
         setSource(ticket,target,bres.media,BiliClient.mediaHeaders(),bres.bitrateKbps,bres.backupUrls);
        });
        return;
       }
      }catch(Exception ignored){}
     }
     main.post(()->loadError(ticket,ytErr.getMessage()==null?"油管音频暂不可用，请检查网络或切换结果":ytErr.getMessage()));
    }
   });
  }else if(source.startsWith("bili:") || source.startsWith("bili-link:")){
   PreResolved pre=takePreResolved(source);
   if(pre!=null && (pre.biliResult==null || pre.biliResult.parts.size()==1)){
    if(pre.biliResult!=null && !pre.biliResult.parts.isEmpty()){
     int at=index;tracks.remove(at);tracks.addAll(at,pre.biliResult.parts);index=at+pre.biliResult.selected;favorites.refresh(current());persistQueue();
     if(current()!=null)activeResolveKey=current().url;
     if(pre.biliResult.pic!=null && !pre.biliResult.pic.isEmpty() && current()!=null)CoverArt.rememberCoverUrl(PlayerService.this,current().url,pre.biliResult.pic);
     reloadLyrics();reloadCover();
     if(UsbExclusive.smartAutoTune(this))applySmartAutoTuneForCurrentTrack();
    }
    setSource(ticket,target,pre.mediaUrl,pre.headers,pre.bitrateKbps,pre.backupUrls);
    return;
   }
   status="正在读取 B站分集…";update();
   resolver.execute(()->{
    try{
     BiliClient.Result result=BiliClient.open(source.startsWith("bili:")?source.substring(5):BiliClient.shortLink(source.substring(10)));
     main.post(()->{
      if(ticket!=generation || player!=target)return;
      int at=index;tracks.remove(at);tracks.addAll(at,result.parts);index=at+result.selected;favorites.refresh(current());persistQueue();
      if(current()!=null)activeResolveKey=current().url;
      if(result.pic!=null && !result.pic.isEmpty() && current()!=null)CoverArt.rememberCoverUrl(PlayerService.this,current().url,result.pic);
      reloadLyrics();reloadCover();
      if(UsbExclusive.smartAutoTune(this))applySmartAutoTuneForCurrentTrack();
      setSource(ticket,target,result.media,BiliClient.mediaHeaders(),result.bitrateKbps,result.backupUrls);
     });
    }catch(Exception biliErr){
     String q=YtClient.crossSourceQuery(curTrack);
     if(!q.isEmpty() && !curTrack.title.startsWith("B站视频") && !curTrack.title.startsWith("B站分享")){
      main.post(()->{if(ticket==generation && player==target){status="B站暂不可达，正自动匹配油管音源…";update();}});
      try{
       ArrayList<Track> cands=YtClient.search(q,8,5500);
       Track alt=YtClient.pickBestFallback(cands,curTrack);
       if(alt!=null && alt.url.startsWith("yt:")){
        YtClient.Result yres=YtClient.open(alt.url);
        main.post(()->{
         if(ticket!=generation || player!=target)return;
         crossSourceFallback=true;activeResolveKey=alt.url;
         if(audio!=null)android.widget.Toast.makeText(PlayerService.this,"当前 B站受限，已自动切油管音源播放",android.widget.Toast.LENGTH_SHORT).show();
         setSource(ticket,target,yres.media,yres.headers,yres.bitrateKbps,Collections.emptyList());
        });
        return;
       }
      }catch(Exception ignored){}
     }
     main.post(()->loadError(ticket,biliErr.getMessage()==null?"B站音频暂不可用":biliErr.getMessage()));
    }
   });
  }else if(source.startsWith("auto:")){
   PreResolved pre=takePreResolved(source);
   if(pre!=null){
    if(!pre.picUrl.isEmpty())reloadCover();
    setSource(ticket,target,pre.mediaUrl,pre.headers,pre.bitrateKbps,pre.backupUrls);
    return;
   }
   status=PlaylistImporter.getCachedSource(this,source).isEmpty()?"正在双源匹配原版音轨…":"正在载入已匹配音源…";update();
   resolver.execute(()->{
    try{
     PlaylistImporter.ResolvedMedia rm=PlaylistImporter.resolveAutoTrack(this,curTrack,false);
     main.post(()->{
      if(ticket!=generation || player!=target)return;
      if(!rm.picUrl.isEmpty())reloadCover();
      setSource(ticket,target,rm.mediaUrl,rm.headers,rm.bitrateKbps,rm.backupUrls);
     });
    }catch(Exception err){
     main.post(()->loadError(ticket,err.getMessage()==null?"未能匹配到可播音源，可在歌词页点击「换音源」手动挑选":err.getMessage()));
    }
   });
   }else{
    Map<String,String> h=(source.startsWith("http://") || source.startsWith("https://"))?WebDavClient.authHeadersForUrl(this,source):new HashMap<>();
    setSource(ticket,target,source,h,0,Collections.emptyList());
   }
  }
  public void bindAutoSource(String autoUrl,String resolvedUrl){
   if(!PlaylistImporter.isAutoSource(autoUrl) || resolvedUrl==null || resolvedUrl.isEmpty())return;
   AudioDiskCache.remove(this,autoUrl);
   PlaylistImporter.putManualSource(this,autoUrl,resolvedUrl);
   Track cur=current();
   if(cur!=null && autoUrl.equals(cur.url))play(index);
  }
  private SmartAutoTuner.Decision smartDecision=null;
  public SmartAutoTuner.Decision smartAutoDecision(){return UsbExclusive.smartAutoTune(this)?smartDecision:null;}
  public int effectiveMasterMode(){return (UsbExclusive.smartAutoTune(this) && smartDecision!=null)?smartDecision.mode:HiFiDsp.activeMasterMode(this);}
  public HiFiDsp.Config effectiveDspConfig(){return resolveEffectiveDspConfig();}
  private HiFiDsp.Config resolveEffectiveDspConfig(){
   HiFiDsp.Config base=HiFiDsp.load(this);
   if(UsbExclusive.smartAutoTune(this) && smartDecision!=null){
    return HiFiDsp.buildMasterMode(HiFiDsp.activeProfile(this),smartDecision.mode,base);
   }
   return base;
  }
  private void applySmartAutoTuneForCurrentTrack(){
   if(!UsbExclusive.smartAutoTune(this)){
    smartDecision=null;
    if(player instanceof HiResPlayer)((HiResPlayer)player).armAutoTune(false,"");
    refreshDsp();
    return;
   }
   Track cur=current();
   if(cur==null){smartDecision=null;refreshDsp();return;}
   SmartAutoTuner.Decision d=SmartAutoTuner.resolveInitial(this,cur.url,cur.title,cur.artist);
   smartDecision=d;
   if(player instanceof HiResPlayer)((HiResPlayer)player).armAutoTune(!d.locked,cur.url);
   refreshDsp();
  }
  public void setSmartAutoTuneEnabled(boolean on){
   UsbExclusive.setSmartAutoTune(this,on);
   if(on){
    HiFiDsp.setAbBypass(false);
    applySmartAutoTuneForCurrentTrack();
   }else{
    smartDecision=null;
    if(player instanceof HiResPlayer)((HiResPlayer)player).armAutoTune(false,"");
    refreshDsp();
   }
  }
  /** Unified mode selector: locks per-track preference when Smart Auto-Tune is on, or updates global profile when manual. */
  public void selectMasterMode(int mode){
   if(mode==0){
    UsbExclusive.setSmartAutoTune(this,false);
    smartDecision=null;
    if(player instanceof HiResPlayer)((HiResPlayer)player).armAutoTune(false,"");
    HiFiDsp.applyMasterMode(this,0);
    refreshDsp();
    return;
   }
   if(UsbExclusive.smartAutoTune(this) && current()!=null && ambientTrack==null){
    HiFiDsp.setAbBypass(false);
    SmartAutoTuner.saveUserOverride(this,current().url,mode);
    HiFiDsp.applyModeV230Switches(this,mode);
    smartDecision=new SmartAutoTuner.Decision(mode,"已锁定本首手动调音",true,true);
    if(player instanceof HiResPlayer)((HiResPlayer)player).armAutoTune(false,"");
    refreshDsp();
    return;
   }
   HiFiDsp.applyMasterMode(this,mode);
   refreshDsp();
  }
  public void resetTrackAutoTune(){
   Track cur=current();
   if(cur!=null && ambientTrack==null)SmartAutoTuner.clearUserOverride(this,cur.url);
   applySmartAutoTuneForCurrentTrack();
  }
  private void onAutoTuneResult(int ticket,String trackUrl,SmartAutoTuner.Decision d){
   if(ticket!=generation || d==null || trackUrl==null || !UsbExclusive.smartAutoTune(this) || SleepMode.isActive(this))return;
   Track cur=current();
   if(cur==null || !trackUrl.equals(cur.url))return;
   if(smartDecision!=null && smartDecision.userLocked)return;
   SmartAutoTuner.saveAutoCache(this,cur.url,d.mode,d.reason);
   smartDecision=d;
   refreshDsp();
  }
  AudioPlayer createPlayer(AudioPlayer.Listener listener){
   boolean btEnh=audio!=null && UsbExclusive.hasBluetoothOutput(audio) && UsbExclusive.btEnhance(this);
   Track cur=current();
   boolean isAmb=cur!=null && SleepMode.isAmbientSource(cur.url);
   boolean autoOn=!isAmb && UsbExclusive.smartAutoTune(this);
   smartDecision=(autoOn && cur!=null)?SmartAutoTuner.resolveInitial(this,cur.url,cur.title,cur.artist):null;
   HiFiDsp.Config cfg=resolveEffectiveDspConfig();
   boolean advOn=UsbExclusive.loadAdvParams(this).hasActiveProcess(cfg.convolver);
   String u=cur==null?"":cur.url.toLowerCase(Locale.ROOT);
   boolean needNativeDsd=u.endsWith(".dsf") || u.endsWith(".dff");
   boolean modeActive=SleepMode.isActive(this) || StudyMode.isActive(this);
   if(!isAmb && !modeActive && !UsbExclusive.hiResEngine(this) && !UsbExclusive.enabled(this) && !btEnh && !UsbExclusive.earCareEnabled(this) && !advOn && !needNativeDsd && !autoOn && cfg.isBitPerfectBypass())return new AudioPlayer.Native(this,listener);
   final int ticket=generation;
   HiResPlayer hp=new HiResPlayer(this,listener,(spec,note)->{if(ticket!=generation)return;sourceSpec=spec;engineNote=note;update();});
   hp.setGaplessCallback((next,spec,note)->onGaplessAdvanced(ticket,next,spec,note));
   hp.setAutoTuneCallback((url,d)->onAutoTuneResult(ticket,url,d));
   hp.setDspConfig(cfg);
   hp.armAutoTune(!isAmb && cur!=null && smartDecision!=null && !smartDecision.locked,cur==null?"":cur.url);
   hp.setSleepGain(currentSleepGain);
   hp.setAnalysisActive(!analysisOwners.isEmpty());
   return hp;
  }
  private void onGaplessAdvanced(int ticket,HiResPlayer.GaplessNext next,UsbExclusive.SourceSpec spec,String note){
   if(ticket!=generation || !(player instanceof HiResPlayer) || next==null)return;
   if(next.trackIndex<0 || next.trackIndex>=tracks.size())return;
   Track t=tracks.get(next.trackIndex);
   if(t==null || !t.url.equals(next.trackUrl))return;
   if(listening!=null)listening.end(SystemClock.elapsedRealtime(),System.currentTimeMillis());
   autoRecoverCount=0;consecutiveLoadErrors=0;
   stablePlaySinceElapsed=SystemClock.elapsedRealtime();
   index=next.trackIndex;
   savedPosition=0;
   savedDuration=Math.max(player.duration(),Math.max(0,t.expectedMs));
   mediaSource=next.mediaUrl;
   mediaHeaders=new HashMap<>(next.headers);
   activeResolveKey=t.url;
   sourceSpec=spec!=null?spec:UsbExclusive.SourceSpec.UNKNOWN;
   engineNote=note==null?"":note;
   preProbedKey="";clearPrePicked();
   if(analyzer!=null){analyzer.close();analyzer=null;}
   ((HiResPlayer)player).setAnalysisActive(!analysisOwners.isEmpty());
   currentLyrics=LrcLyrics.EMPTY;lyricsTrackUrl="";
   currentCover=null;coverTrackUrl="";
   reloadLyrics();reloadCover();
   bookmark(getSharedPreferences("MainActivity",0).edit()).apply();
   if(UsbExclusive.smartAutoTune(this))applySmartAutoTuneForCurrentTrack();
   else update();
  }
  private void clearPlayerGapless(){
   if(player instanceof HiResPlayer)((HiResPlayer)player).clearGaplessNext();
  }
  private void invalidateNext(){clearPrePicked();clearPlayerGapless();preProbedKey="";}
  private void parkPlayer(int at){if(uacSession==null)return;int len=duration();resetPlayer();savedPosition=Math.max(0,at);savedDuration=len;}
  private void queueGaplessOnPlayer(int genSnap,int nextIdx,Track nextTrack,String mediaUrl,Map<String,String> headers,List<String> backupUrls,int bitrateKbps){
   if(mediaUrl==null || mediaUrl.isEmpty())return;
   main.post(()->{
    if(genSnap!=generation || stopAfterCurrent || playbackMode==1 || !(player instanceof HiResPlayer))return;
    if(nextIdx<0 || nextIdx>=tracks.size() || tracks.get(nextIdx)!=nextTrack)return;
    ((HiResPlayer)player).setGaplessNext(new HiResPlayer.GaplessNext(nextIdx,nextTrack.url,mediaUrl,headers,backupUrls,bitrateKbps,nextTrack.expectedMs,this::takeWarmedHttp,buildUrlRefresher(nextTrack,nextTrack.url,genSnap)));
   });
  }
  void ensureForeground(){
   Intent svc=new Intent(this,PlayerService.class);
   if(!foreground){try{if(Build.VERSION.SDK_INT>=26)startForegroundService(svc);else startService(svc);}catch(RuntimeException ignored){}}
   try{
    if(Build.VERSION.SDK_INT>=29)startForeground(1,notification(),android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
    else startForeground(1,notification());
    foreground=true;
   }catch(RuntimeException ignored){}
  }
  boolean requestFocus(){
   if(audio==null)return true;
   if(audio.requestAudioFocus(focus)==AudioManager.AUDIOFOCUS_REQUEST_GRANTED)return true;
   boolean resist=UsbExclusive.ignoreFocusLoss(this) || (uacSession!=null && uacSession.healthy() && UsbExclusive.pureFocus(this));
   if(resist){
    int m=audio.getMode();
    return m!=AudioManager.MODE_RINGTONE && m!=AudioManager.MODE_IN_CALL && m!=AudioManager.MODE_IN_COMMUNICATION;
   }
   return false;
  }
  void stopPlaybackService(){stopForeground(true);foreground=false;stopSelf();}
  private boolean crossSourceFallback;
  private void resetPlayer(){if(listening!=null)listening.end(SystemClock.elapsedRealtime(),System.currentTimeMillis());generation++;releaseAnalysis();mediaSource=null;activeResolveKey="";stablePlaySinceElapsed=0L;sourceSpec=UsbExclusive.SourceSpec.UNKNOWN;engineNote="";usbBitPerfectActive=false;crossSourceFallback=false;ready=false;loading=false;seeking=false;playWhenReady=false;resumeFocus=false;savedPosition=0;savedDuration=0;if(player!=null){player.release();player=null;}}
  private void onPrepared(int ticket){
   if(ambientTrack==null && !crossSourceFallback && current().expectedMs>0 && player.duration()+5000<current().expectedMs){loadError(ticket,"实际音源短于标注分集，已停止播放，请换一个结果");return;}
   consecutiveLoadErrors=0;
   ready=true;loading=false;savedDuration=player.duration();
   if(!(player instanceof HiResPlayer) && currentSleepGain<0.999f)player.volume(currentSleepGain);
   savedPosition=clampPosition(savedPosition);
   if(savedPosition>0 && ambientTrack==null)issueSeek();else startWhenReady();savePlayback();
  }
  private void setSource(int ticket,AudioPlayer target,String source,Map<String,String> headers){setSource(ticket,target,source,headers,0,Collections.emptyList());}
  private void setSource(int ticket,AudioPlayer target,String source,Map<String,String> headers,int bitrateKbps){setSource(ticket,target,source,headers,bitrateKbps,Collections.emptyList());}
  private void setSource(int ticket,AudioPlayer target,String source,Map<String,String> headers,int bitrateKbps,List<String> backupUrls){
   if(ticket!=generation)return;
   if(target instanceof HiResPlayer){((HiResPlayer)target).setBitrateHint(bitrateKbps);((HiResPlayer)target).setBackupUrls(backupUrls);}
   if(audio!=null && UsbExclusive.enabled(this)){
    pauseUacKeepAliveNow();
    uacOpening=true;status="正在准备 USB 硬件独占…";update();
    final boolean hiRes=target instanceof HiResPlayer;
    final boolean isAmb=SleepMode.isAmbientSource(source);
    final int osMode=isAmb?UsbExclusive.OVERSAMPLE_OFF:UsbExclusive.oversampleMode(this);
    final int effCap=SleepMode.effectiveUacCap(this);
    final int initUacPct=Math.max(0,Math.min(effCap,UsbExclusive.uacVolume(this)));
    if(initUacPct!=UsbExclusive.uacVolume(this))UsbExclusive.setUacVolume(this,initUacPct);
    resolver.execute(()->{
     // Give Android UsbAlsaManager / AudioHAL / QMI USB offload a brief settle window right after plug-in before usbfs disconnect-claim.
     long sincePlug=SystemClock.elapsedRealtime()-lastUsbAttachElapsed;
     if(lastUsbAttachElapsed>0L && sincePlug>=0L && sincePlug<450L){
      try{Thread.sleep(450L-sincePlug);}catch(InterruptedException ignored){Thread.currentThread().interrupt();}
     }
     UsbExclusive.SourceSpec spec=isAmb?new UsbExclusive.SourceSpec("实时声景",48000,24,2,0,true):cachedOrProbe(source,headers);
     if(spec.bitrateKbps<=0 && bitrateKbps>0)spec=new UsbExclusive.SourceSpec(spec.codec,spec.sampleRate,spec.bitDepth,spec.channels,bitrateKbps,spec.lossless);
     UsbDacDriver.Session uac=null;UsbExclusive.Target sysTarget=null;String msg="";
     try{
      if(hiRes && UsbDacDriver.isNativeReady()){
       boolean isDsd=!isAmb && spec.codec!=null && spec.codec.startsWith("DSD");
       HiFiDsp.Config curCfg=resolveEffectiveDspConfig();
       HiFiDsp.AdvParams curAdv=UsbExclusive.loadAdvParams(this);
       boolean wantBp=!isAmb && !UsbExclusive.earCareEnabled(this) && !SleepMode.isActive(this) && currentSleepGain>=0.999f && (HiFiDsp.isAbBypass() || (curCfg.isBitPerfectBypass() && !curAdv.hasActiveProcess(curCfg.convolver)));
       boolean preferRawDsd=UsbExclusive.usbRawDsdEnabled(this);
       boolean tryNativeDsd=isDsd && wantBp && (UsbExclusive.dsdDopEnabled(this) || preferRawDsd);
       int hqMode=isAmb?HqUpsamplerEngine.MODE_OFF:UsbExclusive.hqMode(this);
       synchronized(uacLock){
        String[] outMsg=new String[1];
        if(tryNativeDsd){
         int dsdRate=spec.codec.contains("256")?11289600:(spec.codec.contains("128")?5644800:2822400);
         if(uacSession!=null && uacSession.healthy() && uacSession.dsdRateHz==dsdRate && (!preferRawDsd || uacSession.isRawDsd)){
          uac=uacSession;msg=uac.summary;
         }else{
          if(uacSession!=null){uacSession.close(false);uacSession=null;}
          uac=UsbDacDriver.openSessionForDsd(this,dsdRate,preferRawDsd,outMsg);
          uacSession=uac;if(outMsg[0]!=null)msg=outMsg[0];
         }
        }
        if(uac==null && HqUpsamplerEngine.isDsdMode(hqMode)){
         int[] cands=hqMode==HqUpsamplerEngine.MODE_DSD256?new int[]{11289600,5644800,2822400}
          :(hqMode==HqUpsamplerEngine.MODE_DSD128?new int[]{5644800,2822400}:new int[]{2822400});
         for(int dsdRate:cands){
          if(uacSession!=null && uacSession.healthy() && uacSession.dsdRateHz==dsdRate && (!preferRawDsd || uacSession.isRawDsd)){
           uac=uacSession;msg=uac.summary;break;
          }
          if(uacSession!=null){uacSession.close(false);uacSession=null;}
          outMsg[0]=null;
          UsbDacDriver.Session attempt=UsbDacDriver.openSessionForDsd(this,dsdRate,preferRawDsd,outMsg);
          if(attempt!=null){uac=attempt;uacSession=attempt;if(outMsg[0]!=null)msg=outMsg[0];break;}
         }
        }
        if(uac==null){
         int reqRate=(hqMode==HqUpsamplerEngine.MODE_SINC_1024)?HqUpsamplerEngine.preferredSincRate(spec.sampleRate,true):spec.sampleRate;
         int reqBits=(hqMode==HqUpsamplerEngine.MODE_SINC_1024 || isDsd)?Math.max(24,spec.bitDepth):spec.bitDepth;
         int reqOs=(hqMode==HqUpsamplerEngine.MODE_SINC_1024)?UsbExclusive.OVERSAMPLE_OFF:osMode;
         int wantRate=UsbDacDriver.desiredOutputRate(reqRate,reqOs);
         int wantBits=(reqOs>0 || hqMode==HqUpsamplerEngine.MODE_SINC_1024)?Math.max(24,reqBits):reqBits;
         if(uacSession!=null && uacSession.dsdRateHz==0 && uacSession.matches(wantRate,wantBits,false)){uac=uacSession;msg=uac.summary;}
         else{
          if(uacSession!=null){uacSession.close(false);uacSession=null;}
          outMsg[0]=null;
          uac=UsbDacDriver.openSession(this,reqRate,reqBits,reqOs,outMsg);
          uacSession=uac;if(outMsg[0]!=null)msg=outMsg[0];
         }
        }
       }
      }
      if(uac==null){
       sysTarget=UsbExclusive.prepareOutput(this,audio,source,headers,true,hiRes,spec);
       if(msg.isEmpty())msg=sysTarget.status;
      }
     }finally{uacOpening=false;}
     final UsbExclusive.SourceSpec finalSpec=spec;
     final UsbDacDriver.Session chosenUac=uac;final UsbExclusive.Target chosenSys=sysTarget;final String chosenMsg=msg;
     // applyVolume is a zero-transfer no-op for freshly opened sessions (which already initialized safe volume pre-URB) and updates reused ones.
     final float initUacGain=(chosenUac!=null && chosenUac.healthy())
      ?chosenUac.applyVolume(initUacPct,UsbExclusive.uacHwVolume(this))
      :UsbExclusive.uacGain(initUacPct);
    main.post(()->{
     if(ticket!=generation || player!=target){if(!UsbExclusive.enabled(this))closeUacSession(true);syncPowerLocks();return;}
     sourceSpec=finalSpec;usbStatus=chosenMsg;
     usbBitPerfectActive=(chosenUac!=null && chosenUac.healthy())||(chosenSys!=null && chosenSys.bitPerfect());
     syncVolumeRouting();
     if(target instanceof HiResPlayer){
      HiResPlayer hp=(HiResPlayer)target;
      boolean uacOn=chosenUac!=null && chosenUac.healthy();
      boolean spkSafe=!uacOn && audio!=null && !UsbExclusive.hasExternalOutput(audio);
      hp.setSpeakerSafe(spkSafe);
      hp.setUacGain(initUacGain);
      hp.setListeningVolume(initUacPct/100f);
      hp.setBitrateHint(bitrateKbps);
      hp.setDspConfig(resolveEffectiveDspConfig());
      hp.setSleepGain(currentSleepGain);
      hp.setPreProbedSpec(finalSpec);
      if(chosenUac!=null)hp.setUacSession(chosenUac);else hp.setUsbTarget(chosenSys);
     }
     status="正在载入…";openSource(ticket,target,source,headers);update();
    });
   });
   return;
  }
  usbBitPerfectActive=false;syncVolumeRouting();
  if(target instanceof HiResPlayer)((HiResPlayer)target).setSpeakerSafe(audio!=null && !UsbExclusive.hasExternalOutput(audio));
  openSource(ticket,target,source,headers);
  if(audio!=null && !(target instanceof HiResPlayer)){
   resolver.execute(()->{
    UsbExclusive.SourceSpec spec=UsbExclusive.probe(this,source,headers);
    if(spec.bitrateKbps<=0 && bitrateKbps>0)spec=new UsbExclusive.SourceSpec(spec.codec,spec.sampleRate,spec.bitDepth,spec.channels,bitrateKbps,spec.lossless);
    final UsbExclusive.SourceSpec s=spec;
    main.post(()->{if(ticket!=generation || player!=target)return;sourceSpec=s;update();});
   });
  }
 }
 private final Object uacLock=new Object();
 private volatile UsbDacDriver.Session uacSession;
 private volatile boolean uacOpening;
 private AudioTrack uacKeepAliveTrack;
 private volatile AudioTrack uacStreamKeepAliveTrack;
 private Thread uacKeepAliveThread;
 private volatile boolean uacKeepAliveRunning;
 private int consecutiveLoadErrors;
 private VolumeProvider uacVolumeProvider;
 private String usbStatus="",engineNote="";
 private UsbExclusive.SourceSpec sourceSpec=UsbExclusive.SourceSpec.UNKNOWN;
 private boolean usbBitPerfectActive,hadUsbOutput,hadExternalAudio;
 private final ExecutorService lyricsExec=Executors.newSingleThreadExecutor();
 private final ExecutorService coverExec=Executors.newSingleThreadExecutor();
 private final ExecutorService uacVolExec=Executors.newSingleThreadExecutor();
 private final java.util.concurrent.atomic.AtomicInteger pendingUacVol=new java.util.concurrent.atomic.AtomicInteger(-1);
 private FloatingLyrics.Controller floatingLyrics;
 private volatile CoverArt.Result currentCover;
 private volatile String coverTrackUrl="";
 private volatile LrcLyrics currentLyrics=LrcLyrics.EMPTY;
 private volatile String lyricsTrackUrl="",lyricsSource="",uacKeepAliveNote="",lastPauseReason="";
 private String pendingPauseReason="";
 private volatile boolean lyricsLoading=false;
 private volatile int currentLyricShiftMs=0;

 public LrcLyrics lyrics(){return currentLyrics;}
 public CoverArt.Result currentCover(){return currentCover;}
 public void syncFloatingLyrics(){if(floatingLyrics!=null)floatingLyrics.sync();}
 public void refreshCoverSettings(){update();}
 public void reloadCover(){
  final Track cur=current();
  if(cur==null || SleepMode.isAmbientSource(cur.url)){currentCover=null;coverTrackUrl=cur==null?"":cur.url;update();return;}
  if(audio==null)return;
  final String url=cur.url;final int ticket=generation;
  coverExec.execute(()->{
   CoverArt.Result res=CoverArt.load(this,cur);
   main.post(()->{
    if(ticket==generation && current()!=null && url.equals(current().url)){
     currentCover=res;coverTrackUrl=url;update();
    }
   });
  });
 }
 public boolean lyricsLoading(){return lyricsLoading;}
 public String lyricsSource(){return lyricsSource;}
 public String lastPauseReason(){return lastPauseReason;}
 public String uacKeepAliveNote(){return uacKeepAliveNote;}
 private void recordPause(String reason){
  String ts=new java.text.SimpleDateFormat("HH:mm:ss",Locale.ROOT).format(new Date());
  lastPauseReason=ts+" · "+reason;
 }
 private void pauseWithReason(String reason){pendingPauseReason=reason;pause();}
 public int lyricShiftMs(){return currentLyricShiftMs;}
 public int adjustLyricShift(int deltaMs){
  Track cur=current();if(cur==null)return 0;
  int next=LrcLyrics.adjustShiftMs(this,cur.url,deltaMs);
  currentLyricShiftMs=next;update();return next;
 }
 public void applyChosenLyrics(String trackUrl,String rawLrc,String sourceLabel){
  if(trackUrl==null || trackUrl.isEmpty())return;
  String simp=rawLrc==null?"":SongIdentity.simple(rawLrc);
  LrcLyrics.saveCustom(this,trackUrl,simp);
  LrcLyrics.clearCache(this,trackUrl);
  LrcLyrics.resetShiftMs(this,trackUrl);
  Track cur=current();
  if(cur!=null && trackUrl.equals(cur.url)){
   currentLyrics=LrcLyrics.parse(simp);
   lyricsTrackUrl=trackUrl;
   lyricsSource=sourceLabel==null?"已绑定歌词":sourceLabel;
   lyricsLoading=false;
   currentLyricShiftMs=0;
   update();
  }
 }
 public void reloadLyrics(){reloadLyrics(false);}
 public void reloadLyrics(final boolean forceOnline){
  final Track cur=current();
  if(cur==null || SleepMode.isAmbientSource(cur.url)){currentLyrics=LrcLyrics.EMPTY;lyricsTrackUrl=cur==null?"":cur.url;lyricsSource="";lyricsLoading=false;currentLyricShiftMs=0;update();return;}
  if(audio==null)return;
  final String url=cur.url;final int ticket=generation;
  currentLyricShiftMs=LrcLyrics.loadShiftMs(this,url);
  if(forceOnline){LrcLyrics.clearCache(this,url);}
  lyricsLoading=true;update();
  lyricsExec.execute(()->{
   int effMs=cur.expectedMs>0?cur.expectedMs:savedDuration;
   LrcLyrics.Loaded loaded=LrcLyrics.loadWithOnline(this,cur,forceOnline,effMs);
   main.post(()->{
    if(ticket==generation && current()!=null && url.equals(current().url)){
     currentLyrics=loaded.lyrics;lyricsTrackUrl=url;lyricsSource=loaded.sourceLabel;lyricsLoading=false;update();
    }
   });
  });
 }

 private volatile long lastUsbAttachElapsed;
 private void closeUacSession(boolean releaseToAndroid){
  pauseUacKeepAliveNow();
  UsbDacDriver.Session old;
  synchronized(uacLock){old=uacSession;uacSession=null;}
  if(old!=null)old.close(releaseToAndroid);
  usbBitPerfectActive=false;syncVolumeRouting();syncUacKeepAlive();
 }
 /** Pauses playback and releases USB exclusive takeover back to Android so 60s Ear Calibration tones play in USB headphones rather than phone speaker. */
 public void releaseUacForCalibration(){
  if(playWhenReady)pauseWithReason("进入耳道校准");
  if(uacSession!=null){
   parkPlayer(position());
   closeUacSession(true);
   update();
  }
 }
 private int uacPreMuteVol=45;
 private void notifyUiListeners(){
  for(Runnable listener:new ArrayList<>(listeners))listener.run();
 }
 private void syncVolumeRouting(){
  if(session==null)return;
  UsbDacDriver.Session uac=uacSession;
  if(uac!=null && uac.healthy()){
   boolean ultra=UsbExclusive.uacUltraFineVol(this);
   final int maxSteps=ultra?100:50;
   final int delta=ultra?1:2;
   int vol=UsbExclusive.uacVolume(this);
   int step=ultra?vol:(vol+1)/2;
   if(uacVolumeProvider==null || uacVolumeProvider.getMaxVolume()!=maxSteps){
    uacVolumeProvider=new VolumeProvider(VolumeProvider.VOLUME_CONTROL_ABSOLUTE,maxSteps,step){
     public void onSetVolumeTo(int v){setUacVolume(v*delta);}
     public void onAdjustVolume(int dir){handleUacVolumeAdjust(dir);}
    };
   }else uacVolumeProvider.setCurrentVolume(step);
   session.setPlaybackToRemote(uacVolumeProvider);
  }else{
   session.setPlaybackToLocal(UsbExclusive.MEDIA);
  }
 }
 private void handleUacVolumeAdjust(int dir){
  int cur=UsbExclusive.uacVolume(this);
  int delta=UsbExclusive.uacUltraFineVol(this)?1:2;
  if(dir==AudioManager.ADJUST_MUTE){
   if(cur>0)uacPreMuteVol=cur;
   setUacVolume(0);
  }else if(dir==AudioManager.ADJUST_UNMUTE){
   if(cur<=0)setUacVolume(Math.max(delta,uacPreMuteVol));
  }else if(dir==AudioManager.ADJUST_TOGGLE_MUTE){
   if(cur>0){uacPreMuteVol=cur;setUacVolume(0);}
   else setUacVolume(Math.max(delta,uacPreMuteVol));
  }else if(dir>0){
   setUacVolume(cur+delta);
  }else if(dir<0){
   setUacVolume(cur-delta);
  }
 }
 public boolean adjustUacVolumeByKey(int dir){
  UsbDacDriver.Session uac=uacSession;
  if(uac==null || !uac.healthy() || dir==0)return false;
  handleUacVolumeAdjust(dir>0?AudioManager.ADJUST_RAISE:AudioManager.ADJUST_LOWER);
  return true;
 }
 public void rebuildVolumeRouting(){
  uacVolumeProvider=null;
  syncVolumeRouting();
  update();
 }
 public void setUacVolume(int percent){
  int cap=SleepMode.effectiveUacCap(this);
  int clamped=Math.max(0,Math.min(cap,percent));
  int prev=UsbExclusive.uacVolume(this);
  if(clamped==prev && pendingUacVol.get()<0){
   notifyUiListeners();
   return;
  }
  UsbExclusive.setUacVolume(this,clamped);
  boolean ultra=UsbExclusive.uacUltraFineVol(this);
  if(uacVolumeProvider!=null)uacVolumeProvider.setCurrentVolume(ultra?clamped:(clamped+1)/2);
  if(player instanceof HiResPlayer)((HiResPlayer)player).setListeningVolume(clamped/100f);
  UsbDacDriver.Session uac=uacSession;
  if(player instanceof HiResPlayer && ((HiResPlayer)player).isDopActive() && (uac==null || !uac.hardwareVolumeActive()) && clamped<100){
   outputModeChanged();
   return;
  }
  applyCurrentUacVolume(clamped);
 }
 public void setEarCareEnabled(boolean on){
  UsbExclusive.setEarCareEnabled(this,on);
  if(on){
   int cur=UsbExclusive.uacVolume(this);
   int safe=UsbExclusive.clampSafeUacVolume(cur,true,UsbExclusive.earCareMaxUacVol(this));
   if(safe<cur)setUacVolume(safe);
   if(uacSession==null || !uacSession.healthy())SleepMode.clampSystemVolumeIfNeeded(this,audio);
  }else{
   earCareTracker.reset();
   cancelEarCareRestBreak(false);
   if(player instanceof HiResPlayer)((HiResPlayer)player).setEarCareContinuousMinutes(0);
  }
  refreshDsp();
 }
 public void setEarCareMaxUacVol(int cap){
  UsbExclusive.setEarCareMaxUacVol(this,cap);
  if(UsbExclusive.earCareEnabled(this)){
   int cur=UsbExclusive.uacVolume(this);
   int safe=UsbExclusive.clampSafeUacVolume(cur,true,UsbExclusive.earCareMaxUacVol(this));
   if(safe<cur)setUacVolume(safe);
   if(uacSession==null || !uacSession.healthy())SleepMode.clampSystemVolumeIfNeeded(this,audio);
  }
  update();
 }
 public void setEarCareRestMinutes(int minutes){
  UsbExclusive.setEarCareRestMinutes(this,minutes);
  update();
 }
 public void setEarCareSensitive(boolean on){
  UsbExclusive.setEarCareSensitive(this,on);
  update();
 }
 private long earRestBreakUntilElapsed=0L;
 private final Runnable earRestTick=new Runnable(){
  public void run(){
   if(earRestBreakUntilElapsed<=0L)return;
   long rem=earRestBreakUntilElapsed-SystemClock.elapsedRealtime();
   if(rem<=0L){
    earRestBreakUntilElapsed=0L;
    earCareTracker.reset();
    if(player instanceof HiResPlayer)((HiResPlayer)player).setEarCareContinuousMinutes(0);
    postEarCareNotification("护耳透气完成","5 分钟耳蜗透气已完成，连续佩戴时长已清零，随时可继续播放。",false);
    update();
    return;
   }
   notifyUiListeners();
   main.postDelayed(this,1000L);
  }
 };
 private void cancelEarCareNotification(){
  try{
   NotificationManager nm=(NotificationManager)getSystemService(NOTIFICATION_SERVICE);
   if(nm!=null)nm.cancel(2);
  }catch(RuntimeException ignored){}
 }
 private void postEarCareNotification(String titleText,String bodyText,boolean withActions){
  try{
   NotificationManager nm=(NotificationManager)getSystemService(NOTIFICATION_SERVICE);
   if(nm==null)return;
   Intent open=new Intent(this,MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP|Intent.FLAG_ACTIVITY_CLEAR_TOP);
   Notification.Builder nb=new Notification.Builder(this,"ear_care")
    .setSmallIcon(R.drawable.icon)
    .setContentTitle(titleText)
    .setContentText(bodyText)
    .setStyle(new Notification.BigTextStyle().bigText(bodyText))
    .setOnlyAlertOnce(true)
    .setAutoCancel(true)
    .setContentIntent(PendingIntent.getActivity(this,20,open,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE));
   if(withActions){
    nb.addAction(new Notification.Action.Builder(android.R.drawable.ic_media_pause,"暂停透气 5 分钟",action("ear_rest_5m",6)).build());
    nb.addAction(new Notification.Action.Builder(0,"知道了",action("ear_dismiss",7)).build());
   }
   nm.notify(2,nb.build());
  }catch(RuntimeException ignored){}
 }
 public int earCarePlayMinutes(){return earCareTracker.activeMinutes();}
 public int earRestRemainingSec(){
  if(earRestBreakUntilElapsed<=0L)return 0;
  return (int)Math.max(0L,(earRestBreakUntilElapsed-SystemClock.elapsedRealtime()+999L)/1000L);
 }
 public boolean earRestBreakActive(){return earRestRemainingSec()>0;}
 public boolean earCareRestReminderActive(){
  return UsbExclusive.earCareEnabled(this) && !earRestBreakActive() && earCareTracker.shouldRemind(UsbExclusive.earCareRestMinutes(this));
 }
 public boolean earCareBannerVisible(){return earRestBreakActive() || earCareRestReminderActive();}
 public String earCareRestBannerText(){
  int remSec=earRestRemainingSec();
  if(remSec>0){
   return String.format(Locale.US,"护耳透气中 · 剩余 %d:%02d（摘下耳机放松，点此结束）",remSec/60,remSec%60);
  }
  int mins=Math.max(UsbExclusive.earCareRestMinutes(this),earCareTracker.activeMinutes());
  return "护耳提醒 · 已连听 "+mins+" 分钟 · 点此暂停透气 5 分钟";
 }
 public void startEarCareRestBreak(){
  if(playWhenReady || playing())pauseWithReason("护耳 5 分钟透气休息");
  earCareTracker.dismissReminder(UsbExclusive.earCareRestMinutes(this));
  cancelEarCareNotification();
  earRestBreakUntilElapsed=SystemClock.elapsedRealtime()+5L*60_000L;
  main.removeCallbacks(earRestTick);
  main.postDelayed(earRestTick,1000L);
  update();
 }
 public void cancelEarCareRestBreak(boolean resetExposure){
  main.removeCallbacks(earRestTick);
  earRestBreakUntilElapsed=0L;
  cancelEarCareNotification();
  if(resetExposure){
   earCareTracker.reset();
   if(player instanceof HiResPlayer)((HiResPlayer)player).setEarCareContinuousMinutes(0);
  }
  notifyUiListeners();
 }
 public void dismissEarCareReminder(){
  earCareTracker.dismissReminder(UsbExclusive.earCareRestMinutes(this));
  cancelEarCareNotification();
  update();
 }
 public String audioTelemetry(){
  return (player instanceof HiResPlayer)?((HiResPlayer)player).telemetrySummary():"";
 }
 public void refreshUacVolume(){
  applyCurrentUacVolume(UsbExclusive.uacVolume(this));
 }
 private void applyCurrentUacVolume(int percent){
  final UsbDacDriver.Session uac=uacSession;
  if(uac!=null && uac.healthy()){
   final boolean useHw=UsbExclusive.uacHwVolume(this);
   boolean schedule=pendingUacVol.getAndSet(percent)<0;
   if(schedule){
    uacVolExec.execute(()->{
     int latest=pendingUacVol.getAndSet(-1);
     while(latest>=0){
      UsbDacDriver.Session curUac=uacSession;
      final float sw=(curUac!=null && curUac.healthy())?curUac.applyVolume(latest,UsbExclusive.uacHwVolume(this)):UsbExclusive.uacGain(latest);
      main.post(()->{
       if(player instanceof HiResPlayer)((HiResPlayer)player).setUacGain(sw);
       notifyUiListeners();
      });
      try{Thread.sleep(40L);}catch(InterruptedException ignored){Thread.currentThread().interrupt();break;}
      latest=pendingUacVol.getAndSet(-1);
     }
    });
   }
   if(!useHw && player instanceof HiResPlayer)((HiResPlayer)player).setUacGain(UsbExclusive.uacGain(percent));
   notifyUiListeners();
  }else{
   if(player instanceof HiResPlayer)((HiResPlayer)player).setUacGain(UsbExclusive.uacGain(percent));
   notifyUiListeners();
  }
 }
 public UsbDacDriver.Session activeUacSession(){return uacSession;}

 private final BroadcastReceiver usbReceiver=new BroadcastReceiver(){
  public void onReceive(Context c,Intent i){
   if(i==null)return;String act=i.getAction();
   if(UsbDacDriver.ACTION_USB_PERMISSION.equals(act)){
    if(UsbDacDriver.hasPermission(PlayerService.this)){
     usbStatus="已获得 USB 硬件独占授权";
     android.widget.Toast.makeText(PlayerService.this,"USB 硬件独占已授权，正在直连解码器",android.widget.Toast.LENGTH_SHORT).show();
     if(UsbExclusive.enabled(PlayerService.this))outputModeChanged();else update();
    }else{
     usbStatus="未授予 USB 设备权限，暂按系统通道播放";update();
    }
   }else if(android.hardware.usb.UsbManager.ACTION_USB_DEVICE_ATTACHED.equals(act)){
    lastUsbAttachElapsed=SystemClock.elapsedRealtime();
    syncProfileForCurrentOutput();
    if(UsbExclusive.enabled(PlayerService.this)){
     if(UsbDacDriver.requestPermission(PlayerService.this) && current()!=null && (ready || loading))outputModeChanged();
     else refreshDsp();
    }else refreshDsp();
   }else if(android.hardware.usb.UsbManager.ACTION_USB_DEVICE_DETACHED.equals(act)){
    android.hardware.usb.UsbManager um=(android.hardware.usb.UsbManager)getSystemService(USB_SERVICE);
    if(UsbDacDriver.findDac(um)==null){
     if(playWhenReady)pauseWithReason("USB 解码器拔出");
     parkPlayer(position());
     closeUacSession(false);UsbExclusive.clear(audio);
     syncProfileForCurrentOutput();
     if(UsbExclusive.enabled(PlayerService.this))usbStatus="USB 解码器已拔出，已自动暂停保护";
     refreshDsp();
    }
   }
  }
 };
 private static boolean hasAnyExternalOutput(AudioManager am){
  return UsbExclusive.hasExternalOutput(am);
 }
 private static boolean hasWiredOrUsbOutput(AudioManager am){
  if(am==null)return false;
  for(AudioDeviceInfo d:am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)){
   int t=d.getType();
   if(UsbExclusive.isUsb(t) || t==AudioDeviceInfo.TYPE_WIRED_HEADSET || t==AudioDeviceInfo.TYPE_WIRED_HEADPHONES)return true;
  }
  return false;
 }
 private void syncProfileForCurrentOutput(){
  if(audio==null)return;
  boolean uacOn=uacSession!=null && uacSession.healthy();
  boolean wiredOrUsb=uacOn || hasWiredOrUsbOutput(audio);
  boolean bt=!wiredOrUsb && UsbExclusive.hasBluetoothOutput(audio);
  HiFiDsp.autoSyncProfileForOutput(this,bt,wiredOrUsb);
 }
 private void maybeAutoResumeOnPlug(){
  if(!UsbExclusive.autoResumeOnPlug(this) || playWhenReady || current()==null)return;
  main.postDelayed(()->{if(!playWhenReady && current()!=null && UsbExclusive.autoResumeOnPlug(PlayerService.this))resume();},380L);
 }
 private final HeadTracker headTracker=new HeadTracker();
 public void syncHeadTracker(){
  if(audio==null)return;
  boolean active=UsbExclusive.hrtfMode(this)>HrtfEngine.MODE_OFF && (playWhenReady || playing());
  headTracker.configure(this,active?UsbExclusive.headTrackingMode(this):HeadTracker.MODE_OFF);
 }
 public void recenterHeadTracker(){
  headTracker.recenter();
  update();
 }
 public void refreshBluetoothCodec(){
  BluetoothInspector.attach(this);
  BluetoothInspector.refresh();
  update();
 }
 private final AudioDeviceCallback usbDeviceCallback=new AudioDeviceCallback(){
  public void onAudioDevicesAdded(AudioDeviceInfo[] added){
   if(audio==null)return;boolean now=UsbExclusive.hasUsbOutput(audio);boolean nowExt=hasAnyExternalOutput(audio);
   boolean freshlyPlugged=nowExt && !hadExternalAudio;
   hadExternalAudio=nowExt;
   BluetoothInspector.attach(PlayerService.this);BluetoothInspector.refresh();
   syncProfileForCurrentOutput();
   if(nowExt && (uacSession==null || !uacSession.healthy()))SleepMode.clampSystemVolumeIfNeeded(PlayerService.this,audio);
   if(now && !hadUsbOutput){hadUsbOutput=true;lastUsbAttachElapsed=SystemClock.elapsedRealtime();if(UsbExclusive.enabled(PlayerService.this)){if(UsbDacDriver.requestPermission(PlayerService.this) && current()!=null && (ready || loading))outputModeChanged();else refreshDsp();}else refreshDsp();}
   else if(!now && !hasWiredOrUsbOutput(audio) && UsbExclusive.hasBluetoothOutput(audio) && player instanceof HiResPlayer && ((HiResPlayer)player).isAaudioActive() && current()!=null && (ready || loading)){outputModeChanged();}
   else refreshDsp();
   if(freshlyPlugged)maybeAutoResumeOnPlug();
  }
  public void onAudioDevicesRemoved(AudioDeviceInfo[] removed){
   if(audio==null)return;boolean now=UsbExclusive.hasUsbOutput(audio);hadExternalAudio=hasAnyExternalOutput(audio);
   BluetoothInspector.refresh();
   syncProfileForCurrentOutput();
   if(!now && hadUsbOutput && !uacOpening && uacSession==null){hadUsbOutput=false;if(playWhenReady)pauseWithReason("USB 音频设备拔出");UsbExclusive.clear(audio);usbBitPerfectActive=false;if(UsbExclusive.enabled(PlayerService.this))usbStatus="USB 设备已拔出，已自动暂停保护";refreshDsp();}
   else refreshDsp();
  }
 };
 private volatile String preProbedUrl="";
 private volatile UsbExclusive.SourceSpec preProbedSpec=UsbExclusive.SourceSpec.UNKNOWN;
 private long sleepDeadlineElapsed,sleepTotalMs;private boolean stopAfterCurrent;private float currentSleepGain=1f;private String lastSleepNotifKey="";
 private void applyRestoredUacVolume(int percent){
  int cap=SleepMode.effectiveUacCap(this);
  int clamped=Math.max(0,Math.min(cap,percent));
  UsbExclusive.setUacVolume(this,clamped);
  boolean ultra=UsbExclusive.uacUltraFineVol(this);
  if(uacVolumeProvider!=null)uacVolumeProvider.setCurrentVolume(ultra?clamped:(clamped+1)/2);
  if(player instanceof HiResPlayer)((HiResPlayer)player).setListeningVolume(clamped/100f);
  UsbDacDriver.Session uac=uacSession;
  if(player instanceof HiResPlayer && ((HiResPlayer)player).isDopActive() && (uac==null || !uac.hardwareVolumeActive()) && clamped<100){
   outputModeChanged();
   return;
  }
  applyCurrentUacVolume(clamped);
 }
 private final Runnable sleepTick=new Runnable(){
  public void run(){
   if(sleepDeadlineElapsed<=0)return;
   long rem=sleepDeadlineElapsed-SystemClock.elapsedRealtime();
   boolean sleepOn=SleepMode.isActive(PlayerService.this);
   if(rem<=0){
    sleepDeadlineElapsed=0;sleepTotalMs=0;stopAfterCurrent=false;lastSleepNotifKey="";
    applySleepGain(0f);
    pauseWithReason(sleepOn?"睡眠模式定时结束":"助眠定时结束");
    if(ambientTrack!=null){
     ambientTrack=null;
     resetPlayer();
     Track q=current();
     if(q!=null){savedDuration=Math.max(0,q.expectedMs);reloadLyrics();reloadCover();}
    }else parkPlayer(position());
    closeUacSession(true);
    if(sleepOn){
     int restoredUac=SleepMode.restoreSnapshotIfPending(PlayerService.this,audio,true);
     if(restoredUac>=0)applyRestoredUacVolume(restoredUac);
    }
    if(player==null)currentSleepGain=1f;
    if(stats!=null)stats.flush();
    maybeSyncDirtyStats();
    status=sleepOn?"睡眠定时已到，已淡出停播并还原白天设置":"助眠定时已到，已温柔渐弱暂停";
    refreshDsp();
    return;
   }
   if(sleepOn && (uacSession==null || !uacSession.healthy()))SleepMode.clampSystemVolumeIfNeeded(PlayerService.this,audio);
   long fadeMs=(sleepOn && sleepTotalMs>180_000L)?120_000L:30_000L;
   if(rem<=fadeMs){
    double r=Math.max(0.0,Math.min(1.0,rem/(double)fadeMs));
    applySleepGain((float)Math.pow(r,sleepOn?2.2:2.0));
   }else if(currentSleepGain<0.999f)applySleepGain(1f);
   String notifKey=((rem+59999L)/60000L)+"|"+(rem<=fadeMs);
   if(!notifKey.equals(lastSleepNotifKey)){lastSleepNotifKey=notifKey;update();}
   else if(!listeners.isEmpty())notifyUiListeners();
   main.postDelayed(this,rem<=fadeMs+5000L?200L:1000L);
  }
 };
 private void applySleepGain(float g){
  currentSleepGain=Math.max(0f,Math.min(1f,g));
  if(player instanceof HiResPlayer)((HiResPlayer)player).setSleepGain(currentSleepGain);
  else if(ready && player!=null)player.volume(currentSleepGain);
 }
 public void startSleepTimer(int minutes,boolean afterTrack){
  if(ambientTrack!=null && afterTrack)afterTrack=false;
  main.removeCallbacks(sleepTick);applySleepGain(1f);
  stopAfterCurrent=afterTrack;
  if(afterTrack)clearPlayerGapless();
  int effMin=minutes>0?minutes:SleepMode.defaultMinutes(this);
  sleepTotalMs=(!afterTrack && effMin>0)?effMin*60000L:0L;
  sleepDeadlineElapsed=sleepTotalMs>0?SystemClock.elapsedRealtime()+sleepTotalMs:0L;
  lastSleepNotifKey="";
  if(sleepDeadlineElapsed>0)main.postDelayed(sleepTick,200L);
  update();
 }
 public void cancelSleepTimer(){
  if(SleepMode.isActive(this)){stopSleepMode(true);return;}
  main.removeCallbacks(sleepTick);sleepDeadlineElapsed=0;sleepTotalMs=0;stopAfterCurrent=false;lastSleepNotifKey="";applySleepGain(1f);update();
 }
 public boolean sleepModeActive(){return SleepMode.isActive(this);}
 public boolean sleepStopAfterCurrent(){return stopAfterCurrent;}
 public boolean studyModeActive(){return StudyMode.isActive(this);}
 public void startSleepMode(int minutes,boolean afterTrack){
  sampleListening();
  HiFiDsp.setAbBypass(false);
  StudyMode.setActive(this,false);
  SleepMode.saveSnapshotIfNeeded(this,audio);
  SleepMode.setActive(this,true);
  if(ambientTrack!=null){
   int sat=SleepMode.ambientType(this);
   if(SleepMode.URL_SSN.equals(ambientTrack.url) || sat<=SleepAmbientEngine.OFF){
    ambientTrack=null;resetPlayer();
    Track q=current();
    if(q!=null){savedDuration=Math.max(0,q.expectedMs);reloadLyrics();reloadCover();}
   }
  }
  if(ambientTrack!=null && afterTrack)afterTrack=false;
  int cap=SleepMode.effectiveUacCap(this);
  if(UsbExclusive.uacVolume(this)>cap)setUacVolume(cap);
  if(uacSession==null || !uacSession.healthy())SleepMode.clampSystemVolumeIfNeeded(this,audio);
  main.removeCallbacks(sleepTick);applySleepGain(1f);
  stopAfterCurrent=afterTrack;
  if(afterTrack){
   clearPlayerGapless();
   sleepTotalMs=0L;sleepDeadlineElapsed=0L;
  }else{
   int clamped=Math.max(5,Math.min(120,minutes>0?minutes:SleepMode.defaultMinutes(this)));
   SleepMode.setDefaultMinutes(this,clamped);
   sleepTotalMs=clamped*60000L;
   sleepDeadlineElapsed=SystemClock.elapsedRealtime()+sleepTotalMs;
   main.postDelayed(sleepTick,200L);
  }
  lastSleepNotifKey="";
  refreshDsp();
 }
 public void stopSleepMode(boolean restoreAudio){
  main.removeCallbacks(sleepTick);
  sleepDeadlineElapsed=0L;sleepTotalMs=0L;stopAfterCurrent=false;lastSleepNotifKey="";
  applySleepGain(1f);
  SleepMode.setActive(this,false);
  int restoredUac=SleepMode.restoreSnapshotIfPending(this,audio,restoreAudio);
  if(restoreAudio && restoredUac>=0)applyRestoredUacVolume(restoredUac);
  if(ambientTrack!=null)exitAmbientTrack();
  else refreshDsp();
 }
 public void applySleepSettingsChanged(){
  if(SleepMode.isActive(this)){
   int cap=SleepMode.effectiveUacCap(this);
   if(UsbExclusive.uacVolume(this)>cap)setUacVolume(cap);
   if(uacSession==null || !uacSession.healthy())SleepMode.clampSystemVolumeIfNeeded(this,audio);
   if(ambientTrack!=null){
    int sat=SleepMode.ambientType(this);
    if(sat<=SleepAmbientEngine.OFF){exitAmbientTrack();return;}
    String wantUrl=SleepMode.urlForAmbientType(sat);
    if(!wantUrl.equals(ambientTrack.url)){
     Track nextAmb=SleepMode.ambientTrackForType(sat);
     if(playWhenReady)loadAmbientTrack(nextAmb);
     else{ambientTrack=nextAmb;resetPlayer();status="已切换声景，点播放继续";update();}
     return;
    }
   }
  }
  refreshDsp();
 }
 public void startStudyMode(){
  sampleListening();
  HiFiDsp.setAbBypass(false);
  if(SleepMode.isActive(this) || sleepTimerActive())stopSleepMode(true);
  StudyMode.setActive(this,true);
  refreshDsp();
 }
 public void stopStudyMode(){
  sampleListening();
  StudyMode.setActive(this,false);
  if(ambientTrack!=null)exitAmbientTrack();
  else refreshDsp();
 }
 public void applyStudySettingsChanged(){
  if(StudyMode.isActive(this) && ambientTrack!=null){
   int st=StudyMode.ambientType(this);
   if(st<=SleepAmbientEngine.OFF){exitAmbientTrack();return;}
   String wantUrl=SleepMode.urlForAmbientType(st);
   if(!wantUrl.equals(ambientTrack.url)){
    Track nextAmb=SleepMode.ambientTrackForType(st);
    if(playWhenReady)loadAmbientTrack(nextAmb);
    else{ambientTrack=nextAmb;resetPlayer();status="已切换声景，点播放继续";update();}
    return;
   }
  }
  refreshDsp();
 }
 public void playAmbientOnly(int ambType,boolean forSleep){
  if(ambType<=SleepAmbientEngine.OFF){exitAmbientTrack();return;}
  if(forSleep){
   SleepMode.setAmbientType(this,ambType);
   if(!SleepMode.isActive(this) || sleepDeadlineElapsed<=0L || stopAfterCurrent){
    startSleepMode(SleepMode.defaultMinutes(this),false);
   }
  }else{
   StudyMode.setAmbientType(this,ambType);
   if(!StudyMode.isActive(this))startStudyMode();
  }
  loadAmbientTrack(SleepMode.ambientTrackForType(ambType));
 }
 public void exitAmbientTrack(){
  if(ambientTrack==null)return;
  ambientTrack=null;
  resetPlayer();
  Track q=current();
  if(q!=null){
   savedDuration=Math.max(0,q.expectedMs);
   reloadLyrics();reloadCover();
   status="已切回歌曲，点播放继续";
  }else{
   status="导入歌曲，点亮声音";
  }
  refreshDsp();
 }
 public boolean sleepTimerActive(){return stopAfterCurrent || sleepDeadlineElapsed>0 || SleepMode.isActive(this);}
 public String sleepTimerSummary(){
  boolean sleepOn=SleepMode.isActive(this);
  if(stopAfterCurrent)return (sleepOn?"睡眠模式 · ":"")+"播完当前歌曲自动停止";
  if(sleepDeadlineElapsed<=0)return sleepOn?"睡眠模式已开启":"";
  long sec=Math.max(1L,(sleepDeadlineElapsed-SystemClock.elapsedRealtime()+999L)/1000L);
  long fadeSec=(sleepOn && sleepTotalMs>180_000L)?120L:30L;
  if(sec<=fadeSec)return String.format(Locale.ROOT,"剩余 %d:%02d（正在柔和淡出）",sec/60L,sec%60L);
  return String.format(Locale.ROOT,"剩余 %d:%02d（最后 %s 渐弱）",sec/60L,sec%60L,fadeSec>=120L?"2 分钟":"30 秒");
 }
 public String sleepBannerText(){
  boolean sleepOn=SleepMode.isActive(this);
  String prefix=sleepOn?"睡眠模式":"定时停止";
  String ambTag="";
  if(sleepOn){
   int sat=SleepMode.ambientType(this);
   if(sat>SleepAmbientEngine.OFF)ambTag=" · "+SleepAmbientEngine.SHORT_NAMES[sat];
  }
  if(stopAfterCurrent)return prefix+" · 播完本首自动停"+ambTag+"（点此调节）";
  if(sleepDeadlineElapsed<=0)return sleepOn?(prefix+ambTag+"（点此调节）"):"";
  long sec=Math.max(1L,(sleepDeadlineElapsed-SystemClock.elapsedRealtime()+999L)/1000L);
  long fadeSec=(sleepOn && sleepTotalMs>180_000L)?120L:30L;
  if(sec<=fadeSec)return String.format(Locale.ROOT,"%s · 剩余 %d:%02d（淡出中）",prefix,sec/60L,sec%60L);
  return String.format(Locale.ROOT,"%s · 剩余 %d:%02d%s（点此调节）",prefix,sec/60L,sec%60L,ambTag);
 }
 public String studyBannerText(){
  if(!StudyMode.isActive(this))return "";
  return StudyMode.compactSummary(this)+"（点此调节）";
 }
 public void refreshDsp(){
  syncHeadTracker();
  BluetoothInspector.refresh();
  HiFiDsp.Config cfg=resolveEffectiveDspConfig();
  HiFiDsp.AdvParams adv=UsbExclusive.loadAdvParams(this);
  boolean advOn=adv.hasActiveProcess(cfg.convolver);
  boolean uacOn=uacSession!=null && uacSession.healthy();
  boolean btOn=audio!=null && !uacOn && UsbExclusive.hasBluetoothOutput(audio) && UsbExclusive.btEnhance(this);
  boolean spkSafe=audio!=null && !uacOn && !UsbExclusive.hasExternalOutput(audio);
  if(player instanceof HiResPlayer){
   HiResPlayer hp=(HiResPlayer)player;
   boolean isDsd=sourceSpec!=null && sourceSpec.codec!=null && sourceSpec.codec.startsWith("DSD");
   if(isDsd && uacOn){
    boolean wantBp=!UsbExclusive.earCareEnabled(this) && !SleepMode.isActive(this) && currentSleepGain>=0.999f && (HiFiDsp.isAbBypass() || (cfg.isBitPerfectBypass() && !advOn));
    boolean wantDop=(UsbExclusive.dsdDopEnabled(this) || UsbExclusive.usbRawDsdEnabled(this)) && wantBp && (uacSession.hardwareVolumeActive() || UsbExclusive.uacVolume(this)==100);
    if(hp.isDopActive()!=wantDop && current()!=null && (ready || loading)){outputModeChanged();return;}
   }
   hp.setSpeakerSafe(spkSafe);hp.setBluetoothActive(btOn);hp.setDspConfig(cfg);update();
  }else if((!cfg.isBitPerfectBypass() || advOn || btOn || UsbExclusive.earCareEnabled(this) || SleepMode.isActive(this) || StudyMode.isActive(this) || UsbExclusive.smartAutoTune(this)) && current()!=null && (ready || loading))outputModeChanged();
  else update();
 }
 private UsbExclusive.SourceSpec cachedOrProbe(String source,Map<String,String> headers){
  if(source!=null && source.equals(preProbedUrl) && preProbedSpec!=UsbExclusive.SourceSpec.UNKNOWN)return preProbedSpec;
  UsbExclusive.SourceSpec s=UsbExclusive.probe(this,source,headers);
  if(source!=null && s!=UsbExclusive.SourceSpec.UNKNOWN){preProbedUrl=source;preProbedSpec=s;}
  return s;
 }
 private static final class PreResolved {
  final String mediaUrl,picUrl;
  final Map<String,String> headers;
  final List<String> backupUrls;
  final int bitrateKbps;
  final long expiresAtElapsed;
  final BiliClient.Result biliResult;
  final YtClient.Result ytResult;
  PreResolved(String mediaUrl,Map<String,String> headers,List<String> backupUrls,int bitrateKbps,String picUrl,BiliClient.Result br,YtClient.Result yr,long ttlMs){
   this.mediaUrl=mediaUrl;this.headers=headers==null?Collections.emptyMap():new HashMap<>(headers);
   this.backupUrls=backupUrls==null?Collections.emptyList():new ArrayList<>(backupUrls);
   this.bitrateKbps=bitrateKbps;this.picUrl=picUrl==null?"":picUrl;
   this.biliResult=br;this.ytResult=yr;
   this.expiresAtElapsed=SystemClock.elapsedRealtime()+ttlMs;
  }
 }
 private final Map<String,PreResolved> preResolvedCache=Collections.synchronizedMap(new LinkedHashMap<>());
 private PreResolved takePreResolved(String trackUrl){
  if(trackUrl==null)return null;
  PreResolved p=preResolvedCache.remove(trackUrl);
  if(p==null || SystemClock.elapsedRealtime()>p.expiresAtElapsed)return null;
  return p;
 }
 private void putPreResolved(String trackUrl,PreResolved p){
  if(trackUrl==null || p==null)return;
  synchronized(preResolvedCache){
   if(preResolvedCache.size()>=4){
    Iterator<String> it=preResolvedCache.keySet().iterator();
    if(it.hasNext()){it.next();it.remove();}
   }
   preResolvedCache.put(trackUrl,p);
  }
 }
 private int prePickedForIndex=-1,prePickedMode=-1,prePickedSize=-1,prePickedNextIdx=-1;
 private Track prePickedTrack=null;
 private volatile String preProbedKey="";
 private final Object warmLock=new Object();
 private HttpAudioSource warmedHttp;
 private String warmedHttpUrl="";
 private void clearPrePicked(){prePickedForIndex=-1;prePickedMode=-1;prePickedSize=-1;prePickedNextIdx=-1;prePickedTrack=null;}
 private void warmNextHttp(String mediaUrl,List<String> backupUrls,Map<String,String> headers,String trackKey){
  if(mediaUrl==null || (!mediaUrl.startsWith("https://") && !mediaUrl.startsWith("http://")))return;
  HttpAudioSource toClose=null;
  HttpAudioSource fresh;
  synchronized(warmLock){
   if(mediaUrl.equals(warmedHttpUrl) && warmedHttp!=null && !warmedHttp.isClosed())return;
   toClose=warmedHttp;
   fresh=new HttpAudioSource(mediaUrl,backupUrls,headers==null?Collections.emptyMap():new HashMap<>(headers));
   fresh.setDiskCacheSink(this,trackKey);
   warmedHttp=fresh;warmedHttpUrl=mediaUrl;
  }
  if(toClose!=null)toClose.close();
  fresh.preWarmAsync();
 }
 private HttpAudioSource takeWarmedHttp(String mediaUrl){
  if(mediaUrl==null || mediaUrl.isEmpty())return null;
  synchronized(warmLock){
   if(warmedHttp!=null && mediaUrl.equals(warmedHttpUrl) && !warmedHttp.isClosed()){
    HttpAudioSource h=warmedHttp;warmedHttp=null;warmedHttpUrl="";return h;
   }
  }
  return null;
 }
 private void closeWarmedHttp(){
  HttpAudioSource old;
  synchronized(warmLock){old=warmedHttp;warmedHttp=null;warmedHttpUrl="";}
  if(old!=null)old.close();
 }
 private int pickOrReuseNextIdx(){
  if(prePickedForIndex==index && prePickedMode==playbackMode && prePickedSize==tracks.size()
   && prePickedNextIdx>=0 && prePickedNextIdx<tracks.size() && tracks.get(prePickedNextIdx)==prePickedTrack){
   return prePickedNextIdx;
  }
  int nextIdx=PlaybackOrder.choose(tracks.size(),index,playbackMode,1,true,selectionRandom);
  if(nextIdx>=0 && nextIdx<tracks.size()){
   prePickedForIndex=index;prePickedMode=playbackMode;prePickedSize=tracks.size();prePickedNextIdx=nextIdx;prePickedTrack=tracks.get(nextIdx);
  }
  return nextIdx;
 }
 private void preProbeNext(){
  if(audio==null || tracks.size()<2 || playbackMode==1 || stopAfterCurrent)return;
  int dur=duration(),pos=position();
  if(dur<=0 || dur-pos>15000)return;
  final int nextIdx=pickOrReuseNextIdx();
  if(nextIdx<0 || nextIdx>=tracks.size())return;
  final Track nextTrack=tracks.get(nextIdx);
  final String nextUrl=nextTrack.url;
  if(nextUrl==null)return;
  String probeKey=index+"|"+playbackMode+"|"+nextIdx+"|"+nextUrl;
  if(probeKey.equals(preProbedKey))return;
  preProbedKey=probeKey;
  final int genSnap=generation;
  File nextDisk=AudioDiskCache.get(this,nextUrl);
  if(nextDisk!=null){
   queueGaplessOnPlayer(genSnap,nextIdx,nextTrack,nextDisk.getAbsolutePath(),Collections.emptyMap(),Collections.emptyList(),0);
   return;
  }
  if(nextUrl.startsWith("auto:")){
   resolver.execute(()->{
    try{
     PlaylistImporter.ResolvedMedia rm=PlaylistImporter.resolveAutoTrack(this,nextTrack,false);
     putPreResolved(nextUrl,new PreResolved(rm.mediaUrl,rm.headers,rm.backupUrls,rm.bitrateKbps,rm.picUrl,null,null,120000L));
     warmNextHttp(rm.mediaUrl,rm.backupUrls,rm.headers,nextUrl);
     queueGaplessOnPlayer(genSnap,nextIdx,nextTrack,rm.mediaUrl,rm.headers,rm.backupUrls,rm.bitrateKbps);
    }catch(Exception ignored){}
   });
   return;
  }
  if(nextUrl.startsWith("bili:")){
   resolver.execute(()->{
    try{
     BiliClient.Result res=BiliClient.open(nextUrl.substring(5));
     if(res.parts.size()==1 && res.media!=null){
      Map<String,String> mh=BiliClient.mediaHeaders();
      putPreResolved(nextUrl,new PreResolved(res.media,mh,res.backupUrls,res.bitrateKbps,res.pic,res,null,120000L));
      warmNextHttp(res.media,res.backupUrls,mh,nextUrl);
      queueGaplessOnPlayer(genSnap,nextIdx,nextTrack,res.media,mh,res.backupUrls,res.bitrateKbps);
     }
    }catch(Exception ignored){}
   });
   return;
  }
  if(nextUrl.startsWith("yt:")){
   resolver.execute(()->{
    try{
     YtClient.Result res=YtClient.open(nextUrl);
     if(res.media!=null){
      putPreResolved(nextUrl,new PreResolved(res.media,res.headers,Collections.emptyList(),res.bitrateKbps,"",null,res,120000L));
      warmNextHttp(res.media,Collections.emptyList(),res.headers,nextUrl);
      queueGaplessOnPlayer(genSnap,nextIdx,nextTrack,res.media,res.headers,Collections.emptyList(),res.bitrateKbps);
     }
    }catch(Exception ignored){}
   });
   return;
  }
  if(nextUrl.startsWith("bili-link:"))return;
  Map<String,String> davH=(nextUrl.startsWith("http://") || nextUrl.startsWith("https://"))?WebDavClient.authHeadersForUrl(this,nextUrl):Collections.emptyMap();
  warmNextHttp(nextUrl,Collections.emptyList(),davH,nextUrl);
  queueGaplessOnPlayer(genSnap,nextIdx,nextTrack,nextUrl,davH,Collections.emptyList(),0);
  resolver.execute(()->{UsbExclusive.SourceSpec s=UsbExclusive.probe(this,nextUrl,davH);if(s!=UsbExclusive.SourceSpec.UNKNOWN){preProbedUrl=nextUrl;preProbedSpec=s;}});
 }

 public void clearResolvedStreamCaches(){
  synchronized(preResolvedCache){preResolvedCache.clear();}
  closeWarmedHttp();
  clearPlayerGapless();
  preProbedKey="";preProbedUrl="";preProbedSpec=UsbExclusive.SourceSpec.UNKNOWN;
 }

 public String usbStatus(){return usbStatus;}
 public String engineNote(){return engineNote;}
 public UsbExclusive.SourceSpec sourceSpec(){return sourceSpec;}
 public String displayStatus(){
  if(!"正在播放".equals(status))return status;
  UsbDacDriver.Session uac=uacSession;
  boolean uacOn=uac!=null && uac.healthy();
  boolean btOn=audio!=null && !uacOn && UsbExclusive.hasBluetoothOutput(audio) && UsbExclusive.btEnhance(this);
  boolean spkSafe=audio!=null && !uacOn && !UsbExclusive.hasExternalOutput(audio);
  boolean dopOn=(player instanceof HiResPlayer) && ((HiResPlayer)player).isDopActive();
  String mode=dopOn?"DSD DoP直通":(uacOn?("USB 硬件独占 "+UsbExclusive.rateName(uac.sampleRate)+"/"+uac.profile.bitResolution+"bit"):(usbBitPerfectActive?"USB 独占":(btOn?"蓝牙音质增强":(player instanceof HiResPlayer?"Hi-Res 浮点":""))));
  if(ambientTrack!=null){
   StringBuilder b=new StringBuilder("正在播放 · 纯声景实时合成");
   if(!mode.isEmpty())b.append(" · ").append(mode);
   if(SleepMode.isActive(this))b.append(" · 睡眠");
   else if(StudyMode.isActive(this))b.append(" · 学习");
   if(sleepDeadlineElapsed>0){long m=Math.max(1L,(sleepDeadlineElapsed-SystemClock.elapsedRealtime()+59999L)/60000L);b.append(" · ").append(m).append("分");}
   return b.toString();
  }
  String badge=sourceSpec==null?"":sourceSpec.badge();
  HiFiDsp.Config dspCfg=resolveEffectiveDspConfig();
  SmartAutoTuner.Decision sd=smartAutoDecision();
  String dspTag=spkSafe?"外放保护":((sd!=null && !HiFiDsp.isAbBypass())?((sd.userLocked?"已锁·":"智选·")+HiFiDsp.MASTER_MODE_NAMES[sd.mode]):dspCfg.shortTag());
  StringBuilder b=new StringBuilder("正在播放");
  if(!badge.isEmpty())b.append(" · ").append(badge);
  if(!mode.isEmpty())b.append(" · ").append(mode);
  if(!dspTag.isEmpty())b.append(" · ").append(dspTag);
  if(!spkSafe && !dopOn && !HiFiDsp.isAbBypass()){
   int effFdn=HallFdnEngine.resolveEffectiveMode(UsbExclusive.hallFdnMode(this),dspCfg.convolver);
   if(effFdn>HallFdnEngine.MODE_OFF)b.append(" · ").append(HallFdnEngine.modeLabel(effFdn));
   int hm=UsbExclusive.hrtfMode(this);
   if(hm>HrtfEngine.MODE_OFF)b.append(" · ").append(HrtfEngine.MODE_SHORT[hm]);
   if(UsbExclusive.dynRestoreMode(this)>DynamicRestorer.MODE_OFF)b.append(" · 反削波");
  }
  if(SleepMode.isActive(this))b.append(" · 睡眠");
  else if(StudyMode.isActive(this))b.append(" · 学习");
  if(stopAfterCurrent)b.append(" · 本首后停");
  else if(sleepDeadlineElapsed>0){long m=Math.max(1L,(sleepDeadlineElapsed-SystemClock.elapsedRealtime()+59999L)/60000L);b.append(" · ").append(m).append("分");}
  return b.toString();
 }
 public void restoreUnityVolume(){if(ready && player!=null)player.volume(1f);}
 /** Toggling the USB or engine mode re-opens the current song at the same position so the new pipeline takes effect. */
 public void outputModeChanged(){
  if(!UsbExclusive.enabled(this)){closeUacSession(true);UsbExclusive.clear(audio);usbStatus="";}
  if(current()==null || (!ready && !loading)){update();return;}
  boolean continuing=playWhenReady;
  if(ambientTrack!=null){
   Track keep=ambientTrack;resetPlayer();ambientTrack=keep;
   if(continuing)loadAmbientTrack(keep);else{status="音频链路已切换，点播放继续";update();}
   return;
  }
  int at=position(),length=savedDuration;resetPlayer();savedPosition=at;savedDuration=length;
  if(continuing)load(index,at);else{status="音频链路已切换，点播放继续";savePlayback();update();}
 }
 private HttpAudioSource.UrlRefresher buildUrlRefresher(final Track track,final String resolveKey,final int ticket){
  final String key=(resolveKey!=null && !resolveKey.isEmpty())?resolveKey:(track==null?"":track.url);
  if(key==null || key.isEmpty())return null;
  if(!(key.startsWith("bili:") || key.startsWith("yt:") || key.startsWith("auto:")))return null;
  return ()->{
   String newMedia=null;List<String> newBackups=Collections.emptyList();Map<String,String> newHeaders=Collections.emptyMap();
   if(key.startsWith("bili:")){
    BiliClient.Result res=BiliClient.open(key.substring(5));
    newMedia=res.media;newBackups=res.backupUrls;newHeaders=BiliClient.mediaHeaders();
   }else if(key.startsWith("yt:")){
    int pinItag=YtClient.extractItagParam(mediaSource);
    YtClient.Result res=YtClient.open(key,pinItag,true);
    newMedia=res.media;newHeaders=res.headers;
   }else if(key.startsWith("auto:") && track!=null){
    PlaylistImporter.ResolvedMedia rm=PlaylistImporter.resolveAutoTrack(PlayerService.this,track,false);
    newMedia=rm.mediaUrl;newBackups=rm.backupUrls;newHeaders=rm.headers;
   }
   if(newMedia==null || newMedia.isEmpty())return null;
   final String fm=newMedia;final Map<String,String> fh=new HashMap<>(newHeaders);
   if(ticket>=0)main.post(()->{if(ticket==generation){mediaSource=fm;mediaHeaders=fh;}});
   return new HttpAudioSource.RefreshedUrls(fm,newBackups,fh);
  };
 }
 private void openSource(int ticket,AudioPlayer target,String source,Map<String,String> headers){
  if(ticket!=generation)return;
  try{
   if(target instanceof HiResPlayer){
    Track cur=current();
    HiResPlayer hp=(HiResPlayer)target;
    hp.setTrackKey(cur!=null?cur.url:source);
    hp.setUrlRefresher(buildUrlRefresher(cur,activeResolveKey,ticket));
    HttpAudioSource warm=takeWarmedHttp(source);
    if(warm!=null)hp.setPreWarmedSource(source,warm);
   }
   mediaSource=source;mediaHeaders=headers;target.source(this,source,headers);target.prepare();
  }catch(Exception e){loadError(ticket,"无法打开音频，请重新导入或检查链接");}
 }
 boolean allowAutoSkip(){return audio!=null;}
 private void loadError(int ticket,String message){
  if(ticket!=generation)return;
  boolean shouldSkip=ambientTrack==null && allowAutoSkip() && playWhenReady && tracks.size()>1 && playbackMode!=PlaybackOrder.ONE && consecutiveLoadErrors<3;
  generation++;releaseAnalysis();ready=false;loading=false;seeking=false;playWhenReady=false;resumeFocus=false;mediaSource=null;if(player!=null){player.release();player=null;}
  if(shouldSkip){
   consecutiveLoadErrors++;
   final int nextIdx=PlaybackOrder.choose(tracks.size(),index,playbackMode,1,true,selectionRandom);
   if(nextIdx>=0 && nextIdx!=index){
    final int skipGen=generation;
    status=message+"，即将自动跳下一首…";
    savePlayback();update();
    main.postDelayed(()->{if(skipGen==generation && nextIdx<tracks.size()){autoRecoverCount=0;load(nextIdx,0);}},1200L);
    return;
   }
  }
  consecutiveLoadErrors=0;
  status=message;savePlayback();update();
 }
 private void startWhenReady(){
  if(!ready || seeking)return;
  if(!playWhenReady){status="已暂停";update();return;}
  if(!playing()){
   if(!requestFocus()){playWhenReady=false;status="其他应用正在占用音频";savePlayback();update();return;}
   ensureForeground();player.start();
  }
  if(stablePlaySinceElapsed==0L)stablePlaySinceElapsed=SystemClock.elapsedRealtime();
  status="正在播放";update();
 }
 void audioFocusChanged(int change){
  boolean uacActive=uacSession!=null && uacSession.healthy();
  if(change==AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK){
   if(ready && !uacActive && !UsbExclusive.pureFocus(this) && !(audio!=null && UsbExclusive.ignoreFocusLoss(this)))player.volume(player instanceof HiResPlayer?.2f:Math.min(.2f,currentSleepGain));
  }else if(change==AudioManager.AUDIOFOCUS_LOSS || change==AudioManager.AUDIOFOCUS_LOSS_TRANSIENT){
   boolean resist=audio!=null && (UsbExclusive.ignoreFocusLoss(this) || (uacActive && UsbExclusive.pureFocus(this)));
   if(resist){
    int m=audio.getMode();
    if(m!=AudioManager.MODE_RINGTONE && m!=AudioManager.MODE_IN_CALL && m!=AudioManager.MODE_IN_COMMUNICATION)return;
    boolean again=playWhenReady;pauseWithReason("通话/语音占用音频");resumeFocus=again;
    return;
   }
   boolean again=change==AudioManager.AUDIOFOCUS_LOSS_TRANSIENT && playWhenReady;
   pauseWithReason(change==AudioManager.AUDIOFOCUS_LOSS_TRANSIENT?"其他应用短暂占用音频焦点":"其他应用抢占音频焦点");
   resumeFocus=again;
  }else if(change==AudioManager.AUDIOFOCUS_GAIN){
   if(ready)player.volume(player instanceof HiResPlayer?1f:currentSleepGain);
   if(resumeFocus){resumeFocus=false;resume();}
  }
 }
 // A short grace period lets portrait and landscape share the warmed decoder.
 // Each surface releases its own token; a late detach cannot close another surface's decoder.
 public void retainAnalysis(Object owner){
  analysisOwners.add(owner);main.removeCallbacks(releaseIdleAnalysis);
  if(player instanceof HiResPlayer)((HiResPlayer)player).setAnalysisActive(true);
 }
 public void releaseAnalysis(Object owner){if(analysisOwners.remove(owner) && analysisOwners.isEmpty())main.postDelayed(releaseIdleAnalysis,1500);}
 public boolean analysisFrame(AudioReaction reaction,long now){
  if(!ready || mediaSource==null || analysisOwners.isEmpty())return false;
  if(player instanceof HiResPlayer){
   HiResPlayer hp=(HiResPlayer)player;
   if(!hp.isUsingFallback()){
    if(analyzer!=null){analyzer.close();analyzer=null;}
    hp.setAnalysisActive(true);
    return hp.feedAnalysis(reaction,now);
   }
  }
  if(analyzer==null)analyzer=new PcmAnalyzer(this,mediaSource,new HashMap<>(mediaHeaders),position());
  return analyzer.feed(position(),reaction,now);
 }
 public String analysisStatus(){
  if(player instanceof HiResPlayer && !((HiResPlayer)player).isUsingFallback())return ((HiResPlayer)player).liveAnalysisStatus();
  return analyzer==null?"等待播放音频":analyzer.status();
 }
 public void releaseAnalysis(){
  main.removeCallbacks(releaseIdleAnalysis);
  if(player instanceof HiResPlayer)((HiResPlayer)player).setAnalysisActive(false);
  if(analyzer!=null){analyzer.close();analyzer=null;}
 }
 public void addListener(Runnable listener){listeners.add(listener);}
 public void removeListener(Runnable listener){listeners.remove(listener);}
 // Queue order and bookmark share one transaction so duplicate occurrences restore exactly.
 private SharedPreferences.Editor bookmark(SharedPreferences.Editor edit){if(ambientTrack!=null)return edit;Track t=current();return edit.putInt("queueIndex",t==null?-1:index).putString("queueSource",t==null?"":t.url).putInt("queuePosition",t==null?0:position()).putInt("queueDuration",t==null?0:duration());}
 public void savePlayback(){sampleListening();bookmark(getSharedPreferences("MainActivity",0).edit()).apply();}
 private void persistQueue(){try{JSONArray a=new JSONArray();for(Track t:tracks)a.put(new JSONObject().put("title",t.title).put("artist",t.artist).put("url",t.url).put("duration",t.expectedMs));bookmark(getSharedPreferences("MainActivity",0).edit().putString("queue",a.toString())).apply();}catch(Exception ignored){}notifyBrowseChanged(VivoAtomicBridge.VIVO_CURRENT_LIST_ID,VivoAtomicBridge.VIVO_LOCAL_LIST_ID);}
 void restoreQueue(){
  SharedPreferences prefs=getSharedPreferences("MainActivity",0);ArrayList<Track> restored=new ArrayList<>();
  try{JSONArray a=new JSONArray(prefs.getString("queue","[]"));for(int i=0;i<a.length();i++){JSONObject o=a.getJSONObject(i);restored.add(new Track(o.getString("title"),o.getString("artist"),o.getString("url"),Math.max(0,o.optInt("duration"))));}}catch(Exception e){return;}
  tracks.addAll(restored);int remembered=prefs.getInt("queueIndex",-1);
  if(remembered>=0 && remembered<tracks.size() && tracks.get(remembered).url.equals(prefs.getString("queueSource",""))){index=remembered;savedDuration=Math.max(0,prefs.getInt("queueDuration",current().expectedMs));savedPosition=clampPosition(prefs.getInt("queuePosition",0));status="已恢复上次播放，点播放继续";reloadLyrics();reloadCover();}
 }
 private long statsDirtySinceSyncMs=0L;
 private void maybeSyncDirtyStats(){
  if(statsDirtySinceSyncMs>=60_000L){
   statsDirtySinceSyncMs=0L;
   scheduleCloudSync();
  }
 }
 private ListeningSession newListeningSession(ListeningHistory h){
  return new ListeningSession(h,(deltaMs,wallMs)->{
   if(stats!=null){
    stats.record(deltaMs,wallMs,StudyMode.isActive(PlayerService.this));
    statsDirtySinceSyncMs+=deltaMs;
   }
  });
 }
 private void musicStores(){
  SharedPreferences p=getSharedPreferences("library",0);
  if(playlists==null)playlists=new PlaylistStore(new PlaylistStore.Storage(){public String read(){return p.getString("playlists","[]");}public void write(String s){p.edit().putString("playlists",s).apply();}});
  if(history==null){history=new ListeningHistory(new ListeningHistory.Storage(){public String read(){return p.getString("history","[]");}public void write(String s){p.edit().putString("history",s).apply();}});}
  if(stats==null){
   SharedPreferences sp=getSharedPreferences("listening_stats",0);
   if(!sp.contains("data") && p.contains("listening_stats")){
    String legacy=p.getString("listening_stats","");
    if(legacy!=null && !legacy.isEmpty())sp.edit().putString("data",legacy).apply();
    p.edit().remove("listening_stats").apply();
   }
   String devId=sp.getString("device_id","");
   if(!ListeningStats.validDeviceId(devId) || ListeningStats.LEGACY_DEVICE.equals(devId)){
    devId=ListeningStats.generateDeviceId();
    sp.edit().putString("device_id",devId).apply();
   }
   stats=new ListeningStats(new ListeningStats.Storage(){public String read(){return sp.getString("data","");}public void write(String s){sp.edit().putString("data",s).apply();}},devId);
   stats.migrateBaselineIfNeeded(history.totalMillis());
  }
  if(earDose==null){
   SharedPreferences ep=getSharedPreferences("ear_dose",0);
   earDose=new EarDoseMeter(new EarDoseMeter.Storage(){public String read(){return ep.getString("ledger","");}public void write(String s){ep.edit().putString("ledger",s).apply();}});
  }
  if(listening==null)listening=newListeningSession(history);
 }
 private final UsbExclusive.EarCareTracker earCareTracker=new UsbExclusive.EarCareTracker();
 private EarDoseMeter earDose;
 private long lastDoseSampleElapsed=0L;
 private float currentSysVolFraction(){
  if(audio==null)return 0.5f;
  try{
   int max=audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
   if(max>0)return Math.max(0f,Math.min(1f,(float)audio.getStreamVolume(AudioManager.STREAM_MUSIC)/max));
  }catch(RuntimeException ignored){}
  return 0.5f;
 }
 private void sampleListening(){
  long nowElapsed=SystemClock.elapsedRealtime();
  long nowWall=System.currentTimeMillis();
  boolean isPlayingNow=playing() && !seeking && playWhenReady;
  if(listening!=null)listening.sample(current(),isPlayingNow,nowElapsed,nowWall);
  boolean uacOn=(uacSession!=null && uacSession.healthy());
  boolean hasHp=uacOn || UsbExclusive.hasExternalOutput(audio);
  boolean earOn=UsbExclusive.earCareEnabled(this);
  boolean wasRem=earCareRestReminderActive();
  earCareTracker.update(nowElapsed,earOn && isPlayingNow && hasHp,UsbExclusive.earCareRestMinutes(this));
  int contMins=earOn?earCareTracker.activeMinutes():0;
  if(player instanceof HiResPlayer)((HiResPlayer)player).setEarCareContinuousMinutes(contMins);
  if(!wasRem && earCareRestReminderActive()){
   int mins=Math.max(UsbExclusive.earCareRestMinutes(this),contMins);
   postEarCareNotification("护耳透气提醒","已连续戴耳机 "+mins+" 分钟，建议摘下耳机透气 5 分钟让耳蜗恢复。",true);
   notifyUiListeners();
  }
  if(earDose!=null){
   if(isPlayingNow && hasHp){
    long dt=lastDoseSampleElapsed>0L && nowElapsed>lastDoseSampleElapsed?Math.min(nowElapsed-lastDoseSampleElapsed,30_000L):0L;
    lastDoseSampleElapsed=nowElapsed;
    float volLvl=uacOn?(UsbExclusive.uacVolume(this)/100f):currentSysVolFraction();
    double awPwr=(player instanceof HiResPlayer)?((HiResPlayer)player).liveAWeightedPower():0.025;
    if(awPwr<=1e-7 && !uacOn && !(player instanceof HiResPlayer))awPwr=0.025;
    double dbA=EarDoseMeter.estimateDbA(awPwr,volLvl,uacOn,HiFiDsp.activeProfile(this));
    earDose.record(nowWall,dt,dbA);
   }else{
    lastDoseSampleElapsed=0L;
    earDose.setIdle();
   }
  }
 }
 public EarDoseMeter.Summary earDoseSummary(){
  musicStores();sampleListening();
  return earDose.summarize(System.currentTimeMillis(),UsbExclusive.earCareSensitive(this));
 }
 public PlaylistStore playlists(){musicStores();return playlists;}
 public ArrayList<ListeningHistory.Entry> listeningHistory(){musicStores();sampleListening();return history.ranked(System.currentTimeMillis());}
 public ListeningStats.Summary listeningStatsSummary(){musicStores();sampleListening();return stats.summarize(System.currentTimeMillis());}
 public ArrayList<ListeningHistory.Entry> listeningTopTracks(int limit){musicStores();sampleListening();return history.topByDuration(limit);}
 public void clearListeningHistory(){musicStores();listening.end(SystemClock.elapsedRealtime(),System.currentTimeMillis());history.clear();listening=newListeningSession(history);sampleListening();}
 public void playPlaylist(List<Track> songs,int selected){if(songs.isEmpty() || selected<0 || selected>=songs.size())return;ambientTrack=null;ArrayList<Track> copy=new ArrayList<>(songs);resetPlayer();tracks.clear();tracks.addAll(copy);index=-1;for(Track t:copy)removedFromQueue.remove(t.url);persistRemoved();persistQueue();play(selected);}
 public ArrayList<Track> favorites(){return favorites.list();}
 public boolean canFavorite(Track track){return track!=null && !SleepMode.isAmbientSource(track.url) && !track.url.startsWith("bili-link:") && (!track.url.startsWith("bili:") || track.url.contains("?cid="));}
 public Track duplicateFavorite(Track track){return track==null?null:SongIdentity.findDuplicate(track,favorites.list());}
 public boolean isFavorite(Track track){return track!=null && favorites.contains(track.url);}
 public interface SyncCallback {void done(boolean ok,String message);}
 private final ExecutorService cloudExec=Executors.newSingleThreadExecutor();
 private volatile boolean cloudSyncing;
 private long lastAutoSyncElapsed;
 private final Runnable debouncedCloudSync=()->syncCloudAccount(null);

 public void scheduleCloudSync(){
  if(audio==null || !CloudAccount.isLoggedIn(this))return;
  main.removeCallbacks(debouncedCloudSync);
  main.postDelayed(debouncedCloudSync,2500L);
 }
 public void autoSyncCloudIfDue(){
  if(audio==null || !CloudAccount.isLoggedIn(this) || cloudSyncing)return;
  long now=SystemClock.elapsedRealtime();
  if(lastAutoSyncElapsed>0 && now-lastAutoSyncElapsed<20000L)return;
  lastAutoSyncElapsed=now;
  syncCloudAccount(null);
 }
 public void notifyPlaylistChanged(String deletedId){
  if(audio==null)return;
  if(deletedId!=null && !deletedId.isEmpty())CloudAccount.recordPlaylistDeleted(this,deletedId,System.currentTimeMillis());
  scheduleCloudSync();
 }
 public void notifyPlaylistTrackChanged(String playlistId,String trackUrl,boolean present){
  if(audio==null)return;
  if(playlistId!=null && !playlistId.isEmpty() && trackUrl!=null && !trackUrl.isEmpty()){
   CloudAccount.recordPlaylistTrackOp(this,playlistId,trackUrl,present,System.currentTimeMillis());
  }
  scheduleCloudSync();
 }
 public void notifyPlaylistTracksAdded(String playlistId,List<Track> addedTracks){
  if(audio==null)return;
  if(playlistId!=null && !playlistId.isEmpty() && addedTracks!=null && !addedTracks.isEmpty()){
   CloudAccount.recordPlaylistTrackOpsBatch(this,playlistId,addedTracks,System.currentTimeMillis());
  }
  scheduleCloudSync();
 }
 public void syncCloudAccount(SyncCallback cb){
  if(!CloudAccount.isLoggedIn(this)){if(cb!=null)cb.done(false,"请先登录云同步账号");return;}
  if(cloudSyncing){if(cb!=null)cb.done(false,"正在同步中，请稍候");return;}
  cloudSyncing=true;musicStores();sampleListening();stats.flush();
  final String user=CloudAccount.username(this),pass=CloudAccount.password(this);
  final String davUrl=CloudAccount.webdavUrl(this),davUser=CloudAccount.webdavUser(this),davPass=CloudAccount.webdavPass(this);
  final CloudAccount.Snapshot snap=new CloudAccount.Snapshot(favorites.oldestFirst(),CloudAccount.loadFavOps(this),playlists.list(),CloudAccount.loadPlaylistDeleted(this),CloudAccount.loadPlaylistTrackOps(this),playbackMode,VisualSettings.load(this),stats.snapshot());
  cloudExec.execute(()->{
   try{
    CloudAccount.SyncResult res=CloudAccount.performSync(user,pass,davUrl,davUser,davPass,snap);
    final JSONObject remoteMergedJson=new JSONObject(CloudAccount.encodeSnapshotJson(res.merged));
    main.post(()->{
     try{
      CloudAccount.Snapshot latestLocal=new CloudAccount.Snapshot(favorites.oldestFirst(),CloudAccount.loadFavOps(this),playlists.list(),CloudAccount.loadPlaylistDeleted(this),CloudAccount.loadPlaylistTrackOps(this),playbackMode,VisualSettings.load(this),stats.snapshot());
      CloudAccount.Snapshot finalSnap=CloudAccount.mergeSnapshots(latestLocal,remoteMergedJson);
      favorites.replaceAll(finalSnap.favoritesOldestFirst);
      playlists.replaceAll(finalSnap.playlists);
      if(finalSnap.listeningStats!=null)stats.merge(finalSnap.listeningStats);
      statsDirtySinceSyncMs=0L;
      String summary=finalSnap.favoritesOldestFirst.size()+" 首喜欢 · "+finalSnap.playlists.size()+" 个歌单";
      CloudAccount.saveSyncState(this,finalSnap.favOps,finalSnap.playlistDeleted,finalSnap.playlistTrackOps,System.currentTimeMillis(),summary);
      lastAutoSyncElapsed=SystemClock.elapsedRealtime();
      notifyBrowseChanged(VivoAtomicBridge.VIVO_FAVORITE_LIST_ID,VivoAtomicBridge.VIVO_LOCAL_LIST_ID);
      update();
      if(cb!=null)cb.done(true,(res.createdNew?"已创建加密云账号并上传：":"双向同步完成：")+summary);
     }catch(Exception ex){
      if(cb!=null)cb.done(false,ex.getMessage()==null?"合并同步结果失败":ex.getMessage());
     }finally{cloudSyncing=false;}
    });
   }catch(Exception e){
    final String err=e.getMessage()==null?"网络暂不可用，稍后会自动重试":e.getMessage();
    main.post(()->{cloudSyncing=false;if(cb!=null)cb.done(false,err);});
   }
  });
 }

 public boolean toggleFavorite(Track track){
  if(!canFavorite(track))return false;
  boolean added=favorites.toggle(track);
  if(audio!=null){CloudAccount.recordFavoriteOp(this,track.url,added,System.currentTimeMillis());scheduleCloudSync();}
  notifyBrowseChanged(VivoAtomicBridge.VIVO_FAVORITE_LIST_ID,VivoAtomicBridge.VIVO_LOCAL_LIST_ID);
  update();return added;
 }
 public int addFavoritesBatch(List<Track> list){
  if(list==null || list.isEmpty())return 0;
  ArrayList<Track> eligible=new ArrayList<>();
  for(Track t:list)if(canFavorite(t) && !isFavorite(t))eligible.add(t);
  if(eligible.isEmpty())return 0;
  int added=favorites.merge(eligible);
  if(added>0){
   if(audio!=null){CloudAccount.recordFavoriteOpsBatch(this,eligible,System.currentTimeMillis());scheduleCloudSync();}
   notifyBrowseChanged(VivoAtomicBridge.VIVO_FAVORITE_LIST_ID,VivoAtomicBridge.VIVO_LOCAL_LIST_ID);
   update();
  }
  return added;
 }
 private void persistRemoved(){getSharedPreferences("favorites",0).edit().putStringSet("removedFromQueue",new HashSet<>(removedFromQueue)).apply();}
 public boolean removeTrack(Track target){
  boolean continuing=playWhenReady;QueueEdits.Removal removal=QueueEdits.remove(tracks,index,target);if(removal==null)return false;
  clearPrePicked();clearPlayerGapless();preProbedKey="";
  removedFromQueue.add(removal.track.url);persistRemoved();index=removal.nextIndex;
  if(ambientTrack==null && (removal.currentRemoved || tracks.isEmpty())){
   resetPlayer();if(current()!=null)savedDuration=current().expectedMs;
   if(tracks.isEmpty()){status="播放列表已清空";stopPlaybackService();}
   else if(continuing)play(index);else status="已移出歌曲，点播放继续";
  }
  persistQueue();update();return true;
 }
 public boolean moveTrack(Track source,Track anchor,boolean after){
  QueueEdits.Movement result=QueueEdits.move(tracks,index,source,anchor,after);if(result==null)return false;
  index=result.currentIndex;if(result.changed){clearPrePicked();clearPlayerGapless();preProbedKey="";persistQueue();}return true;
 }
 public int[] restoreLibrary(LibraryBackup.Data data){
  musicStores();
  try{playlists.merge(data.playlists);history.merge(data.history);}catch(Exception e){throw new IllegalArgumentException("歌单或播放记录合并失败："+e.getMessage());}
  if(data.listeningStats!=null)stats.merge(data.listeningStats);
  else if(history.totalMillis()>0)stats.ensureLegacyFloor(history.totalMillis());
  stats.flush();
  int queued=LibraryBackup.mergeQueue(tracks,data.queue),liked=favorites.merge(data.favorites);
  playbackMode=data.mode;invalidateNext();
  getSharedPreferences("playback",0).edit().putInt("mode",playbackMode).apply();
  if(data.visuals!=null)data.visuals.save(this);
  persistQueue();scheduleCloudSync();update();
  return new int[]{queued,liked};
 }
 public int playbackMode(){return playbackMode;}
 public void cyclePlaybackMode(){playbackMode=PlaybackOrder.nextMode(playbackMode);clearPrePicked();clearPlayerGapless();preProbedKey="";getSharedPreferences("playback",0).edit().putInt("mode",playbackMode).apply();update();}
 public void setPlaybackMode(int mode){
  int clamped=(mode==PlaybackOrder.ONE || mode==PlaybackOrder.SHUFFLE)?mode:PlaybackOrder.LIST;
  if(playbackMode==clamped)return;
  playbackMode=clamped;clearPrePicked();clearPlayerGapless();preProbedKey="";
  getSharedPreferences("playback",0).edit().putInt("mode",playbackMode).apply();
  update();
 }
 public void playTrack(Track track){
  if(track==null)return;
  if(audio!=null && track.url.startsWith("content:")){
   boolean readable=false;
   try(ParcelFileDescriptor pfd=getContentResolver().openFileDescriptor(Uri.parse(track.url),"r")){readable=(pfd!=null);}catch(Exception ignored){}
   if(!readable){
    Track localDup=SongIdentity.findDuplicate(track,tracks);
    if(localDup!=null && !localDup.url.equals(track.url))track=localDup;
    else{android.widget.Toast.makeText(this,"这首是另一台设备的本地文件，本机尚未导入该文件（可在找歌中搜在线版）",android.widget.Toast.LENGTH_LONG).show();return;}
   }
  }
  if(removedFromQueue.remove(track.url))persistRemoved();int exact=tracks.indexOf(track);if(exact>=0){play(exact);return;}for(int i=0;i<tracks.size();i++)if(tracks.get(i).url.equals(track.url)){play(i);return;}if(track.url.startsWith("bili:") && !track.url.contains("?")){String prefix=track.url+"?";for(int i=0;i<tracks.size();i++)if(tracks.get(i).url.startsWith(prefix)){play(i);return;}}tracks.add(track);persistQueue();play(tracks.size()-1);
 }
 private void autoNext(){
  if(listening!=null)listening.end(SystemClock.elapsedRealtime(),System.currentTimeMillis());
  if(stopAfterCurrent){
   boolean sleepOn=SleepMode.isActive(this);
   stopAfterCurrent=false;sleepTotalMs=0L;lastSleepNotifKey="";applySleepGain(1f);
   pauseWithReason(sleepOn?"睡眠模式：播完本首停止":"助眠定时：播完本首停止");
   parkPlayer(0);closeUacSession(true);
   if(sleepOn){
    int restoredUac=SleepMode.restoreSnapshotIfPending(this,audio,true);
    if(restoredUac>=0)applyRestoredUacVolume(restoredUac);
   }
   if(stats!=null)stats.flush();
   maybeSyncDirtyStats();
   status=sleepOn?"睡眠模式：播完本首已停播并还原设置":"助眠定时：播完本首已自动停止";
   refreshDsp();return;
  }
  int n=pickOrReuseNextIdx();clearPrePicked();
  if(n==index && ready){seek(0);resume();}else if(n>=0)play(n);
 }
 public void toggle(){if(playWhenReady)pause();else resume();}
 public void resume(){
  if(earRestBreakUntilElapsed>0L)cancelEarCareRestBreak(false);
  resumeFocus=false;
  if(sleepDeadlineElapsed<=0 && currentSleepGain<0.999f)applySleepGain(1f);
  if(ambientTrack!=null){
   if(!ready && !loading){loadAmbientTrack(ambientTrack);return;}
   playWhenReady=true;if(loading || seeking){status="正在载入…";ensureForeground();update();}else startWhenReady();
   return;
  }
  if(current()==null){if(!tracks.isEmpty())play(0);return;}
  if(!ready && !loading){consecutiveLoadErrors=0;load(index,savedPosition);return;}
  playWhenReady=true;if(loading || seeking){status="正在载入…";ensureForeground();update();}else startWhenReady();
 }
 public void pause(){
  String reason=pendingPauseReason;pendingPauseReason="";
  if(audio!=null)recordPause(reason.isEmpty()?"手动暂停":reason);
  stablePlaySinceElapsed=0L;
  playWhenReady=false;resumeFocus=false;if(!ready && loading && player==null)loading=false;if(playing())player.pause();status="已暂停";savePlayback();if(stats!=null)stats.flush();if(earDose!=null)earDose.flush();maybeSyncDirtyStats();update();
 }
 public void next(int step){int n=PlaybackOrder.choose(tracks.size(),index,playbackMode,step,false,selectionRandom);if(n>=0){ambientTrack=null;play(n);}}
 private int clampPosition(int p){int length=duration();return Math.max(0,length>0?Math.min(p,length):p);}
 private void issueSeek(){seeking=true;seekTarget=savedPosition;player.seek(seekTarget);}
 public void seek(int p){
  if(current()==null || ambientTrack!=null)return;savedPosition=clampPosition(p);if(ready && !seeking)issueSeek();savePlayback();update();
 }
 private void notificationFavorite(String source){Track track=current();if(track==null || source==null || !track.url.equals(source)){update();return;}if(!canFavorite(track)){android.widget.Toast.makeText(this,SleepMode.isAmbientSource(track.url)?"纯声景无需收藏":"歌曲载入后可喜欢",android.widget.Toast.LENGTH_SHORT).show();return;}if(!isFavorite(track) && duplicateFavorite(track)!=null){android.widget.Toast.makeText(this,"已有相似收藏，可在我的喜欢中检查重复",android.widget.Toast.LENGTH_LONG).show();return;}boolean added=toggleFavorite(track);android.widget.Toast.makeText(this,added?"已加入我的喜欢":"已取消喜欢",android.widget.Toast.LENGTH_SHORT).show();}
 private PendingIntent favoriteAction(){Track track=current();String source=track==null?"":track.url;Intent intent=new Intent(this,PlayerService.class).setAction("favorite").setData(Uri.parse("gmusic://favorite/"+Uri.encode(source))).putExtra("source",source);return PendingIntent.getService(this,4,intent,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);}
 private PendingIntent action(String a,int code){return PendingIntent.getService(this,code,new Intent(this,PlayerService.class).setAction(a),PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);}
 private Notification notification(){
  Track t=current();String shown=displayStatus();boolean isAmb=(ambientTrack!=null);
  Notification.Builder nb=new Notification.Builder(this,"music").setSmallIcon(R.drawable.icon).setContentTitle(t==null?"G music":t.title).setContentText(t==null?shown:t.artist+" · "+shown)
   .setCategory(Notification.CATEGORY_TRANSPORT)
   .setContentIntent(PendingIntent.getActivity(this,0,new Intent(this,MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP|Intent.FLAG_ACTIVITY_CLEAR_TOP),PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE))
   .addAction(new Notification.Action.Builder(android.R.drawable.ic_media_previous,"上一首",action("prev",1)).build())
   .addAction(new Notification.Action.Builder(playWhenReady?android.R.drawable.ic_media_pause:android.R.drawable.ic_media_play,playWhenReady?"暂停":"播放",action("toggle",2)).build())
   .addAction(new Notification.Action.Builder(android.R.drawable.ic_media_next,"下一首",action("next",3)).build());
  if(!isAmb)nb.addAction(new Notification.Action.Builder(isFavorite(t)?R.drawable.heart_filled:R.drawable.heart_outline,isFavorite(t)?"取消喜欢":"喜欢",favoriteAction()).build());
  nb.addAction(new Notification.Action.Builder(PlaybackControls.modeIcon(playbackMode),PlaybackOrder.label(playbackMode),action("playback_mode",5)).build())
   .setStyle(new Notification.MediaStyle().setMediaSession(session.getSessionToken()).setShowActionsInCompactView(0,1,2)).setOngoing(playWhenReady).setVisibility(Notification.VISIBILITY_PUBLIC);
  if(Build.VERSION.SDK_INT>=31)nb.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
  CoverArt.Result cov=currentCover;
  if(cov!=null && cov.square!=null && !cov.square.isRecycled() && CoverArt.Settings.load(this).notificationArt){
   nb.setLargeIcon(cov.square);
  }
  return nb.build();
 }
 static int keepAliveFrames(int minBytes){
  int minFrames=minBytes>0?(minBytes+3)/4:9600;
  int cycles=Math.max(4,(minFrames+2399)/2400);
  return cycles*2400; // exact integer cycles of 20 Hz at 48 kHz for click-free loop
 }
 static short[] buildKeepAlivePcm(int frames){
  int cycles=Math.max(1,frames/2400);
  short[] pcm=new short[frames*2];
  for(int i=0;i<frames;i++){
   short s=(short)Math.round(240.0*Math.sin(2.0*Math.PI*cycles*i/frames));
   pcm[i*2]=s;pcm[i*2+1]=s;
  }
  return pcm;
 }
 private static AudioDeviceInfo findBuiltinSpeaker(Context ctx){
  if(ctx==null)return null;
  AudioManager am=(AudioManager)ctx.getSystemService(Context.AUDIO_SERVICE);
  if(am==null)return null;
  for(AudioDeviceInfo d:am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)){
   if(d.getType()==AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)return d;
  }
  return null;
 }
 /** Builds a 48kHz stereo 20Hz infrasonic non-zero AudioTrack pinned strictly to TYPE_BUILTIN_SPEAKER so it can NEVER route onto USB snd-usb-audio / QMI offload. */
 static AudioTrack createKeepAliveTrack(Context ctx,boolean streamMode){
  AudioDeviceInfo speaker=findBuiltinSpeaker(ctx);
  if(speaker==null)return null;
  int rate=48000,mask=AudioFormat.CHANNEL_OUT_STEREO,enc=AudioFormat.ENCODING_PCM_16BIT;
  int minBytes=AudioTrack.getMinBufferSize(rate,mask,enc);
  int frames=keepAliveFrames(minBytes);
  short[] pcm=buildKeepAlivePcm(frames);
  AudioFormat fmt=new AudioFormat.Builder().setSampleRate(rate).setChannelMask(mask).setEncoding(enc).build();
  AudioTrack.Builder tb=new AudioTrack.Builder().setAudioAttributes(UsbExclusive.MEDIA).setAudioFormat(fmt)
   .setBufferSizeInBytes(frames*4)
   .setTransferMode(streamMode?AudioTrack.MODE_STREAM:AudioTrack.MODE_STATIC)
   .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_NONE);
  if(Build.VERSION.SDK_INT>=31 && ctx!=null)tb.setContext(ctx.getApplicationContext());
  AudioTrack t=tb.build();
  if(t.getState()!=AudioTrack.STATE_INITIALIZED){try{t.release();}catch(Throwable ignored){}return null;}
  if(!t.setPreferredDevice(speaker)){try{t.release();}catch(Throwable ignored){}return null;}
  if(!streamMode){
   int written=t.write(pcm,0,pcm.length);
   if(written<=0 || t.setLoopPoints(0,frames,-1)!=AudioTrack.SUCCESS){try{t.release();}catch(Throwable ignored){}return null;}
  }
  t.setVolume(0.03f); // ~7.2 LSB non-zero in AudioFlinger (~-73 dBFS at 20 Hz, physically inaudible on phone speaker)
  return t;
 }
 private void startStreamKeepAlive(){
  if(uacKeepAliveRunning && uacKeepAliveThread!=null && uacKeepAliveThread.isAlive())return;
  final AudioTrack st=createKeepAliveTrack(this,true);
  if(st==null){uacKeepAliveNote="UAC 保活已跳过（未锁定内置扬声器）";return;}
  final short[] pcm=buildKeepAlivePcm(9600);
  uacStreamKeepAliveTrack=st;uacKeepAliveRunning=true;
  uacKeepAliveNote="UAC 48kHz 流式防冻结守护中（内置扬声器隔离）";
  Thread th=new Thread(()->{
   try{
    st.play();
    while(uacKeepAliveRunning){
     int w=st.write(pcm,0,pcm.length);
     if(w<0)break;
    }
   }catch(Throwable ignored){}
   finally{
    try{st.pause();}catch(Throwable ignored){}
    try{st.flush();}catch(Throwable ignored){}
    try{st.release();}catch(Throwable ignored){}
    if(uacStreamKeepAliveTrack==st)uacStreamKeepAliveTrack=null;
   }
  },"pulse-uac-keepalive");
  th.setDaemon(true);uacKeepAliveThread=th;th.start();
 }
 private void stopStreamKeepAlive(){
  uacKeepAliveRunning=false;
  AudioTrack st=uacStreamKeepAliveTrack;
  if(st!=null){try{st.stop();}catch(Throwable ignored){}}
  Thread th=uacKeepAliveThread;uacKeepAliveThread=null;
  if(th!=null)th.interrupt();
 }
 private void pauseUacKeepAliveNow(){
  try{
   if(uacKeepAliveRunning)stopStreamKeepAlive();
   if(uacKeepAliveTrack!=null && uacKeepAliveTrack.getPlayState()==AudioTrack.PLAYSTATE_PLAYING)uacKeepAliveTrack.pause();
   uacKeepAliveNote="";
  }catch(Throwable ignored){}
 }
 private void syncUacKeepAlive(){
  if(audio==null)return;
  // NEVER start AudioTrack during uacOpening — doing so while USBDEVFS_DISCONNECT_CLAIM unbinds snd-usb-audio can crash Qualcomm/vivo USB audio offload!
  boolean need=playWhenReady && (loading || ready) && !uacOpening && uacSession!=null && uacSession.healthy();
  try{
   if(need){
    if(uacKeepAliveRunning && uacKeepAliveThread!=null && uacKeepAliveThread.isAlive())return;
    if(uacKeepAliveTrack==null){
     try{uacKeepAliveTrack=createKeepAliveTrack(this,false);}catch(Throwable ignored){uacKeepAliveTrack=null;}
    }
    if(uacKeepAliveTrack!=null){
     if(uacKeepAliveTrack.getPlayState()!=AudioTrack.PLAYSTATE_PLAYING)uacKeepAliveTrack.play();
     uacKeepAliveNote="UAC 48kHz 静态防冻结守护中（内置扬声器隔离）";
    }else{
     startStreamKeepAlive();
    }
   }else{
    pauseUacKeepAliveNow();
   }
  }catch(Throwable t){uacKeepAliveNote="UAC 保活异常";}
 }
 private void releaseUacKeepAlive(){
  stopStreamKeepAlive();
  AudioTrack t=uacKeepAliveTrack;uacKeepAliveTrack=null;
  if(t!=null){try{t.pause();}catch(Throwable ignored){}try{t.flush();}catch(Throwable ignored){}try{t.release();}catch(Throwable ignored){}}
 }
 void syncPowerLocks(){
  boolean keepCpu=playWhenReady && (loading || ready);
  Track cur=current();
  boolean remoteTrack=cur!=null && (cur.url.startsWith("https://")||cur.url.startsWith("http://")||cur.url.startsWith("bili:")||cur.url.startsWith("bili-link:")||cur.url.startsWith("yt:")||cur.url.startsWith("auto:"));
  boolean streamActive=(mediaSource!=null && (mediaSource.startsWith("https://") || mediaSource.startsWith("http://"))) && (!(player instanceof HiResPlayer) || ((HiResPlayer)player).isNetworkStreamingActive());
  boolean isNet=keepCpu && (streamActive || (loading && remoteTrack));
  try{if(cpuWakeLock!=null){if(keepCpu){if(!cpuWakeLock.isHeld())cpuWakeLock.acquire();}else if(cpuWakeLock.isHeld())cpuWakeLock.release();}}catch(RuntimeException ignored){}
  try{if(netWifiLock!=null){if(isNet){if(!netWifiLock.isHeld())netWifiLock.acquire();}else if(netWifiLock.isHeld())netWifiLock.release();}}catch(RuntimeException ignored){}
  syncUacKeepAlive();
  syncHeadTracker();
 }
 void releasePowerLocks(){
  try{if(cpuWakeLock!=null && cpuWakeLock.isHeld())cpuWakeLock.release();}catch(RuntimeException ignored){}
  try{if(netWifiLock!=null && netWifiLock.isHeld())netWifiLock.release();}catch(RuntimeException ignored){}
  releaseUacKeepAlive();
 }
 private String lastMetaKey="",lastVivoLrcSig="",lastQueueSig="";
 private long lastVivoLrcPushElapsed=0L;
 private String queueSignature(){
  int n=tracks.size();
  if(n==0)return "0";
  String first=tracks.get(0).url;
  String last=tracks.get(n-1).url;
  String cur=(index>=0 && index<n)?tracks.get(index).url:"";
  return n+"|"+index+"|"+first+"|"+cur+"|"+last;
 }
 void update(){
  syncPowerLocks();
  sampleListening();
  main.removeCallbacks(checkpoint);if(playing())main.postDelayed(checkpoint,5000);
  for(Runnable listener:new ArrayList<>(listeners))listener.run();
  if(floatingLyrics!=null)floatingLyrics.sync();
  if(session==null)return;
  Track t=current();
  String qSig=queueSignature();
  if(!qSig.equals(lastQueueSig)){
   lastQueueSig=qSig;
   try{
    session.setQueueTitle("当前播放");
    session.setQueue(VivoAtomicBridge.buildSessionQueue(this,tracks,index,VivoAtomicBridge.MAX_QUEUE_ITEMS));
   }catch(Throwable ignored){}
  }
  if(t!=null){
   String title=VivoAtomicBridge.nonBlank(t.title,"G music");
   String artist=VivoAtomicBridge.nonBlank(t.artist,"G music");
   CoverArt.Result cov=currentCover;
   boolean showArt=cov!=null && cov.square!=null && !cov.square.isRecycled() && CoverArt.Settings.load(this).notificationArt;
   String artUri=CoverArt.savedCoverUrl(this,t.url);
   boolean liked=isFavorite(t);
   int dur=duration();
   LrcLyrics lrcObj=t.url.equals(lyricsTrackUrl)?currentLyrics:LrcLyrics.EMPTY;
   String plainLrc=VivoAtomicBridge.formatPlainLrc(lrcObj,currentLyricShiftMs);
   String metaKey=t.url+"|"+title+"|"+artist+"|"+dur+"|"+liked+"|"+artUri+"|"+(showArt?System.identityHashCode(cov.square):0)+"|"+plainLrc.hashCode()+"|"+plainLrc.length();
   if(!metaKey.equals(lastMetaKey)){
    lastMetaKey=metaKey;
    Rating heart=Rating.newHeartRating(liked);
    MediaMetadata.Builder mb=new MediaMetadata.Builder()
     .putString(MediaMetadata.METADATA_KEY_MEDIA_ID,t.url)
     .putString(MediaMetadata.METADATA_KEY_TITLE,title)
     .putString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE,title)
     .putString(MediaMetadata.METADATA_KEY_ARTIST,artist)
     .putString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE,artist)
     .putString(MediaMetadata.METADATA_KEY_ALBUM,artist)
     .putString(MediaMetadata.METADATA_KEY_DISPLAY_DESCRIPTION,artist)
     .putLong(MediaMetadata.METADATA_KEY_DURATION,Math.max(0,dur))
     .putRating(MediaMetadata.METADATA_KEY_RATING,heart)
     .putRating(MediaMetadata.METADATA_KEY_USER_RATING,heart)
     .putLong(VivoAtomicBridge.VIVO_SUPPORT_EVENT_KEY,VivoAtomicBridge.VIVO_SUPPORT_EVENT_ALL)
     .putString(VivoAtomicBridge.LYRIC_INFO_KEY,VivoAtomicBridge.buildLyricInfoJson(title,artist,plainLrc,t.url));
    if(showArt){
     mb.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART,cov.square);
    }
    if(!artUri.isEmpty()){
     mb.putString(MediaMetadata.METADATA_KEY_ART_URI,artUri);
     mb.putString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI,artUri);
    }
    if(!plainLrc.isEmpty()){
     mb.putString(VivoAtomicBridge.ANDROID_LYRIC_KEY,plainLrc);
     mb.putString(VivoAtomicBridge.UCAR_LYRICS_WHOLE_KEY,plainLrc);
     mb.putLong(VivoAtomicBridge.UCAR_LYRICS_STATUS_KEY,0L);
     mb.putString(VivoAtomicBridge.UCAR_TITLE_KEY,title);
     mb.putString(VivoAtomicBridge.UCAR_ARTIST_KEY,artist);
    }
    try{
     session.setMetadata(mb.build());
    }catch(RuntimeException e){
     if(showArt){
      mb.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART,null);
      try{session.setMetadata(mb.build());}catch(RuntimeException ignored){}
     }
    }
   }
   if(!plainLrc.isEmpty()){
    String lrcSig=t.url+"|"+plainLrc.length()+"|"+plainLrc.hashCode();
    long nowElapsed=SystemClock.elapsedRealtime();
    if(!lrcSig.equals(lastVivoLrcSig) || nowElapsed-lastVivoLrcPushElapsed>=VivoAtomicBridge.VIVO_LRC_HEARTBEAT_MS){
     Bundle vivoEx=VivoAtomicBridge.buildVivoLrcExtras(plainLrc,t.url);
     if(vivoEx!=null){
      try{session.setExtras(vivoEx);}catch(Throwable ignored){}
      lastVivoLrcSig=lrcSig;
      lastVivoLrcPushElapsed=nowElapsed;
     }
    }
   }else{
    lastVivoLrcSig="";
   }
  }else{
   lastMetaKey="";lastVivoLrcSig="";
  }
  boolean isAmb=(ambientTrack!=null);
  long actions=PlaybackState.ACTION_PLAY|PlaybackState.ACTION_PAUSE|PlaybackState.ACTION_PLAY_PAUSE
   |PlaybackState.ACTION_STOP|PlaybackState.ACTION_SKIP_TO_NEXT|PlaybackState.ACTION_SKIP_TO_PREVIOUS
   |PlaybackState.ACTION_PLAY_FROM_MEDIA_ID|PlaybackState.ACTION_SKIP_TO_QUEUE_ITEM
   |(isAmb?0L:(PlaybackState.ACTION_SEEK_TO|PlaybackState.ACTION_SET_RATING));
  int pbState=playWhenReady && (loading || seeking)?PlaybackState.STATE_BUFFERING:playing()?PlaybackState.STATE_PLAYING:PlaybackState.STATE_PAUSED;
  PlaybackState.Builder state=new PlaybackState.Builder()
   .setActions(actions)
   .setState(pbState,isAmb?0:position(),playing()?1f:0f,SystemClock.elapsedRealtime())
   .setActiveQueueItemId(!isAmb && index>=0 && index<tracks.size()?index:MediaSession.QueueItem.UNKNOWN_ID);
  PlaybackControls.addCustomActions(state,canFavorite(t)?t.url:null,isFavorite(t),playbackMode);
  session.setPlaybackState(state.build());
  if(foreground)((NotificationManager)getSystemService(NOTIFICATION_SERVICE)).notify(1,notification());
 }
 public void onTaskRemoved(Intent root){savePlayback();if(stats!=null)stats.flush();if(earDose!=null)earDose.flush();super.onTaskRemoved(root);}
 public void onDestroy(){
  savePlayback();
  if(stats!=null)stats.flush();
  if(earDose!=null)earDose.flush();
  cancelEarCareNotification();
  if(SleepMode.hasPendingSnapshot(this) || SleepMode.isActive(this)){
   SleepMode.restoreSnapshotIfPending(this,audio,true);
   SleepMode.setActive(this,false);
  }
  headTracker.stop();BluetoothInspector.detach();main.removeCallbacks(checkpoint);main.removeCallbacks(sleepTick);main.removeCallbacks(earRestTick);main.removeCallbacks(debouncedCloudSync);listeners.clear();analysisOwners.clear();releaseAnalysis();closeWarmedHttp();if(floatingLyrics!=null)floatingLyrics.detach();generation++;resolver.shutdownNow();lyricsExec.shutdownNow();coverExec.shutdownNow();cloudExec.shutdownNow();uacVolExec.shutdownNow();closeUacSession(true);releasePowerLocks();if(audio!=null){audio.unregisterAudioDeviceCallback(usbDeviceCallback);UsbExclusive.clear(audio);audio.abandonAudioFocusRequest(focus);}try{unregisterReceiver(usbReceiver);}catch(Exception ignored){}try{unregisterReceiver(volumeReceiver);}catch(Exception ignored){}try{unregisterReceiver(noisy);}catch(Exception ignored){}if(player!=null)player.release();session.release();super.onDestroy();
 }
}
