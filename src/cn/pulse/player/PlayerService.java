package cn.pulse.player;
import android.app.*;
import android.content.*;
import android.media.*;
import android.media.session.*;
import android.net.Uri;
import android.os.*;
import java.util.*;
import java.io.*;
import java.net.*;
import java.util.concurrent.*;
import org.json.*;
public class PlayerService extends Service {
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
 private PlaylistStore playlists;private ListeningHistory history;private ListeningSession listening;
 private FavoriteStore favorites;private int playbackMode;private final Random selectionRandom=new Random();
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
 private int savedPosition=0,savedDuration=0,seekTarget=0,autoRecoverCount=0;
 private final Runnable checkpoint=new Runnable(){public void run(){if(playing()){savePlayback();preProbeNext();main.postDelayed(this,5000);}}};
 public class LocalBinder extends Binder {public PlayerService get(){return PlayerService.this;}}
 public IBinder onBind(Intent i){return new LocalBinder();}
 private final BroadcastReceiver noisy=new BroadcastReceiver(){public void onReceive(Context c,Intent i){if(uacOpening || (uacSession!=null && uacSession.healthy()))return;pauseWithReason("耳机/蓝牙断开广播");}};
 public void onCreate(){
  super.onCreate();SharedPreferences favoritePrefs=getSharedPreferences("favorites",0);favorites=new FavoriteStore(new FavoriteStore.Storage(){public String read(){return favoritePrefs.getString("items","[]");}public void write(String data){favoritePrefs.edit().putString("items",data).apply();}});playbackMode=getSharedPreferences("playback",0).getInt("mode",0);removedFromQueue.addAll(favoritePrefs.getStringSet("removedFromQueue",Collections.emptySet()));audio=(AudioManager)getSystemService(AUDIO_SERVICE);
  musicStores();restoreQueue();
  focus=new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()).setOnAudioFocusChangeListener(this::audioFocusChanged,main).build();
  ((NotificationManager)getSystemService(NOTIFICATION_SERVICE)).createNotificationChannel(new NotificationChannel("music","音乐播放",NotificationManager.IMPORTANCE_LOW));
  session=new MediaSession(this,"G music");session.setCallback(new MediaSession.Callback(){
   public void onCustomAction(String action,Bundle extras){if("favorite".equals(action))notificationFavorite(extras==null?null:extras.getString("source"));else if("playback_mode".equals(action))cyclePlaybackMode();}
   public void onPlay(){resume();} public void onPause(){pauseWithReason("锁屏/耳机媒体暂停键");} public void onSkipToNext(){next(1);} public void onSkipToPrevious(){next(-1);} public void onSeekTo(long p){seek((int)p);} public void onStop(){pauseWithReason("系统媒体中心停止指令");if(foreground){stopForeground(false);foreground=false;}}
  });session.setActive(true);
  IntentFilter f=new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY);
  if(Build.VERSION.SDK_INT>=33)registerReceiver(noisy,f,Context.RECEIVER_NOT_EXPORTED);else registerReceiver(noisy,f);
  IntentFilter uf=new IntentFilter(UsbDacDriver.ACTION_USB_PERMISSION);
  uf.addAction(android.hardware.usb.UsbManager.ACTION_USB_DEVICE_ATTACHED);
  uf.addAction(android.hardware.usb.UsbManager.ACTION_USB_DEVICE_DETACHED);
  if(Build.VERSION.SDK_INT>=33)registerReceiver(usbReceiver,uf,Context.RECEIVER_EXPORTED);else registerReceiver(usbReceiver,uf);
  hadUsbOutput=UsbExclusive.hasUsbOutput(audio);
  audio.registerAudioDeviceCallback(usbDeviceCallback,main);
  PowerManager pm=(PowerManager)getSystemService(POWER_SERVICE);
  if(pm!=null){cpuWakeLock=pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"cn.pulse.player:audio");cpuWakeLock.setReferenceCounted(false);}
  android.net.wifi.WifiManager wm=(android.net.wifi.WifiManager)getApplicationContext().getSystemService(WIFI_SERVICE);
  if(wm!=null){netWifiLock=wm.createWifiLock(Build.VERSION.SDK_INT>=29?android.net.wifi.WifiManager.WIFI_MODE_FULL_LOW_LATENCY:android.net.wifi.WifiManager.WIFI_MODE_FULL_HIGH_PERF,"cn.pulse.player:wifi");netWifiLock.setReferenceCounted(false);}
  floatingLyrics=new FloatingLyrics.Controller(this,main);
  update();
 }
 public int onStartCommand(Intent i,int flags,int id){if(i!=null){String a=i.getAction();if("toggle".equals(a))toggle();else if("next".equals(a))next(1);else if("prev".equals(a))next(-1);else if("favorite".equals(a))notificationFavorite(i.getStringExtra("source"));else if("playback_mode".equals(a))cyclePlaybackMode();}if(playWhenReady || foreground)ensureForeground();return START_STICKY;}
 public Track current(){return index>=0 && index<tracks.size()?tracks.get(index):null;}
 public boolean playing(){try{return ready && player!=null && player.playing();}catch(IllegalStateException e){return false;}}
 public boolean playRequested(){return playWhenReady;}
 public int position(){if(ready && !seeking)try{savedPosition=Math.max(0,player.position());}catch(IllegalStateException ignored){}return savedPosition;}
 public int duration(){if(ready)try{savedDuration=Math.max(0,player.duration());}catch(IllegalStateException ignored){}return savedDuration;}
 public int audioSession(){return ready?player.session():0;}
 public void clear(){for(Track t:tracks)removedFromQueue.add(t.url);persistRemoved();resetPlayer();closeUacSession(true);tracks.clear();index=-1;currentLyrics=LrcLyrics.EMPTY;lyricsTrackUrl="";lyricsSource="";lyricsLoading=false;currentCover=null;coverTrackUrl="";status="导入歌曲，点亮声音";persistQueue();update();stopPlaybackService();}
 public void add(List<Track> t){tracks.addAll(t);for(Track track:t)removedFromQueue.remove(track.url);persistRemoved();persistQueue();}
 public int addUnique(List<Track> list){
  if(list==null || list.isEmpty())return 0;
  HashSet<String> existing=new HashSet<>();
  for(Track t:tracks)existing.add(t.url);
  int count=0;
  for(Track t:list){
   if(t!=null && existing.add(t.url)){tracks.add(t);removedFromQueue.remove(t.url);count++;}
  }
  if(count>0){persistRemoved();persistQueue();update();}
  return count;
 }
 public void play(int n){autoRecoverCount=0;load(n,0);}
 private void load(int n,int position){
  if(n<0 || n>=tracks.size())return;int knownDuration=n==index?savedDuration:0;resetPlayer();final int ticket=generation;index=n;savedPosition=Math.max(0,position);savedDuration=Math.max(knownDuration,Math.max(0,current().expectedMs));loading=true;playWhenReady=true;status="正在载入…";persistQueue();
  try{
   player=createPlayer(new AudioPlayer.Listener(){
    public void prepared(){if(ticket!=generation)return;onPrepared(ticket);}
    public void completed(){
     if(ticket==generation && ready && playWhenReady && !seeking){
      autoRecoverCount=0;
      ListenTogether.Session ts=togetherSession;
      ListenTogether.RoomState latest=ts==null?null:ts.latest;
      if(ts!=null && latest!=null && !ts.deviceId.equals(latest.actor) && !latest.onlinePartnerNames(ts.deviceId,System.currentTimeMillis()).isEmpty()){
       final int waitGen=generation;status="等待同伴切下一首…";update();
       main.postDelayed(()->{if(waitGen==generation && togetherSession==ts)autoNext();},2800L);
       return;
      }
      autoNext();
     }
    }
    public void seekCompleted(){if(ticket!=generation || !ready || !seeking)return;if(savedPosition!=seekTarget){issueSeek();return;}seeking=false;savedPosition=player.position();if(analyzer!=null)analyzer.seek(savedPosition);startWhenReady();savePlayback();}
    public void failed(){
     if(ticket!=generation)return;
     int at=position();
     if(audio!=null && ready && playWhenReady && autoRecoverCount<4){
      autoRecoverCount++;recordPause("网络/解码波动，自动断点重连第"+autoRecoverCount+"次");closeUacSession(false);load(index,Math.max(0,at));return;
     }
     loadError(ticket,"无法播放：链接失效、格式不支持或网络不可用");
    }
   });
   ensureForeground();update();
  }catch(Exception e){loadError(ticket,"无法启动播放器，请重试");return;}
  final AudioPlayer target=player;final Track curTrack=current();final String source=curTrack.url;
  if(!source.equals(lyricsTrackUrl)){currentLyrics=LrcLyrics.EMPTY;lyricsTrackUrl="";}
  if(!source.equals(coverTrackUrl)){currentCover=null;coverTrackUrl="";}
  reloadLyrics();reloadCover();
  if(source.startsWith("yt:")){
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
      }
      setSource(ticket,target,res.media,res.headers);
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
        main.post(()->{
         if(ticket!=generation || player!=target)return;
         crossSourceFallback=true;
         if(audio!=null)android.widget.Toast.makeText(PlayerService.this,"当前未连油管，已自动切 B站音源播放",android.widget.Toast.LENGTH_SHORT).show();
         setSource(ticket,target,bres.media,BiliClient.headers());
        });
        return;
       }
      }catch(Exception ignored){}
     }
     main.post(()->loadError(ticket,ytErr.getMessage()==null?"油管音频暂不可用，请检查网络或切换结果":ytErr.getMessage()));
    }
   });
  }else if(source.startsWith("bili:") || source.startsWith("bili-link:")){
   status="正在读取 B站分集…";update();
   resolver.execute(()->{
    try{
     BiliClient.Result result=BiliClient.open(source.startsWith("bili:")?source.substring(5):BiliClient.shortLink(source.substring(10)));
     main.post(()->{
      if(ticket!=generation || player!=target)return;
      int at=index;tracks.remove(at);tracks.addAll(at,result.parts);index=at+result.selected;favorites.refresh(current());persistQueue();
      if(result.pic!=null && !result.pic.isEmpty() && current()!=null)CoverArt.rememberCoverUrl(PlayerService.this,current().url,result.pic);
      reloadLyrics();reloadCover();
      setSource(ticket,target,result.media,BiliClient.headers());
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
         crossSourceFallback=true;
         if(audio!=null)android.widget.Toast.makeText(PlayerService.this,"当前 B站受限，已自动切油管音源播放",android.widget.Toast.LENGTH_SHORT).show();
         setSource(ticket,target,yres.media,yres.headers);
        });
        return;
       }
      }catch(Exception ignored){}
     }
     main.post(()->loadError(ticket,biliErr.getMessage()==null?"B站音频暂不可用":biliErr.getMessage()));
    }
   });
  }else if(source.startsWith("auto:")){
   status=PlaylistImporter.getCachedSource(this,source).isEmpty()?"正在双源匹配原版音轨…":"正在载入已匹配音源…";update();
   resolver.execute(()->{
    try{
     PlaylistImporter.ResolvedMedia rm=PlaylistImporter.resolveAutoTrack(this,curTrack,false);
     main.post(()->{
      if(ticket!=generation || player!=target)return;
      if(!rm.picUrl.isEmpty())reloadCover();
      setSource(ticket,target,rm.mediaUrl,rm.headers);
     });
    }catch(Exception err){
     main.post(()->loadError(ticket,err.getMessage()==null?"未能匹配到可播音源，可在歌词页点击「换音源」手动挑选":err.getMessage()));
    }
   });
  }else setSource(ticket,target,source,new HashMap<>());
 }
 public void bindAutoSource(String autoUrl,String resolvedUrl){
  if(!PlaylistImporter.isAutoSource(autoUrl) || resolvedUrl==null || resolvedUrl.isEmpty())return;
  PlaylistImporter.putCachedSource(this,autoUrl,resolvedUrl);
  Track cur=current();
  if(cur!=null && autoUrl.equals(cur.url))play(index);
 }
 AudioPlayer createPlayer(AudioPlayer.Listener listener){
  boolean btEnh=audio!=null && UsbExclusive.hasBluetoothOutput(audio) && UsbExclusive.btEnhance(this);
  if(!UsbExclusive.hiResEngine(this) && !UsbExclusive.enabled(this) && !btEnh && HiFiDsp.load(this).isBitPerfectBypass())return new AudioPlayer.Native(this,listener);
  final int ticket=generation;
  return new HiResPlayer(this,listener,(spec,note)->{if(ticket!=generation)return;sourceSpec=spec;engineNote=note;update();});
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
 private void resetPlayer(){if(listening!=null)listening.end(SystemClock.elapsedRealtime(),System.currentTimeMillis());generation++;releaseAnalysis();mediaSource=null;sourceSpec=UsbExclusive.SourceSpec.UNKNOWN;engineNote="";usbBitPerfectActive=false;crossSourceFallback=false;ready=false;loading=false;seeking=false;playWhenReady=false;resumeFocus=false;savedPosition=0;savedDuration=0;if(player!=null){player.release();player=null;}}
 private void onPrepared(int ticket){
  if(!crossSourceFallback && current().expectedMs>0 && player.duration()+5000<current().expectedMs){loadError(ticket,"实际音源短于标注分集，已停止播放，请换一个结果");return;}
  ready=true;loading=false;savedDuration=player.duration();
  ListenTogether.Session ts=togetherSession;
  if(ts!=null && ticket==remoteSyncedGeneration && ts.latest!=null){
   ListenTogether.RoomState rs=ts.latest;
   playWhenReady=rs.playing;
   savedPosition=clampPosition(rs.expectedPosition(System.currentTimeMillis(),savedDuration));
  }else{
   savedPosition=clampPosition(savedPosition);
  }
  if(savedPosition>0)issueSeek();else startWhenReady();savePlayback();
  if(ts!=null && ticket!=remoteSyncedGeneration)scheduleTogetherPush(120L);
 }
 private void setSource(int ticket,AudioPlayer target,String source,Map<String,String> headers){
  if(ticket!=generation)return;
  if(audio!=null && UsbExclusive.enabled(this)){
   uacOpening=true;status="正在准备 USB 硬件独占…";update();
   final boolean hiRes=target instanceof HiResPlayer;
   resolver.execute(()->{
    UsbExclusive.SourceSpec spec=cachedOrProbe(source,headers);
    UsbDacDriver.Session uac=null;UsbExclusive.Target sysTarget=null;String msg="";
    try{
     if(hiRes && UsbDacDriver.isNativeReady()){
      synchronized(uacLock){
       if(uacSession!=null && uacSession.matches(spec.sampleRate,spec.bitDepth)){uac=uacSession;msg=uac.summary;}
       else{
        if(uacSession!=null){uacSession.close(false);uacSession=null;}
        String[] outMsg=new String[1];
        uac=UsbDacDriver.openSession(this,spec.sampleRate,spec.bitDepth,outMsg);
        uacSession=uac;if(outMsg[0]!=null)msg=outMsg[0];
       }
      }
     }
     if(uac==null){
      sysTarget=UsbExclusive.prepareOutput(this,audio,source,headers,true,hiRes);
      if(msg.isEmpty())msg=sysTarget.status;
     }
    }finally{uacOpening=false;}
    final UsbDacDriver.Session chosenUac=uac;final UsbExclusive.Target chosenSys=sysTarget;final String chosenMsg=msg;
    main.post(()->{
     if(ticket!=generation || player!=target){syncPowerLocks();return;}
     sourceSpec=spec;usbStatus=chosenMsg;
     usbBitPerfectActive=(chosenUac!=null && chosenUac.healthy())||(chosenSys!=null && chosenSys.bitPerfect());
     syncVolumeRouting();
     if(target instanceof HiResPlayer){
      HiResPlayer hp=(HiResPlayer)target;
      hp.setUacGain(UsbExclusive.uacGain(UsbExclusive.uacVolume(this)));
      hp.setDspConfig(HiFiDsp.load(this));
      hp.setSleepGain(currentSleepGain);
      if(chosenUac!=null)hp.setUacSession(chosenUac);else hp.setUsbTarget(chosenSys);
     }
     status="正在载入…";openSource(ticket,target,source,headers);update();
    });
   });
   return;
  }
  usbBitPerfectActive=false;syncVolumeRouting();
  openSource(ticket,target,source,headers);
  if(audio!=null && !(target instanceof HiResPlayer)){
   resolver.execute(()->{UsbExclusive.SourceSpec spec=UsbExclusive.probe(this,source,headers);main.post(()->{if(ticket!=generation || player!=target)return;sourceSpec=spec;update();});});
  }
 }
 private final Object uacLock=new Object();
 private volatile UsbDacDriver.Session uacSession;
 private volatile boolean uacOpening;
 private AudioTrack uacKeepAliveTrack;
 private Thread uacKeepAliveThread;
 private volatile boolean uacKeepAliveRunning;
 private VolumeProvider uacVolumeProvider;
 private String usbStatus="",engineNote="";
 private UsbExclusive.SourceSpec sourceSpec=UsbExclusive.SourceSpec.UNKNOWN;
 private boolean usbBitPerfectActive,hadUsbOutput;
 private final ExecutorService lyricsExec=Executors.newSingleThreadExecutor();
 private final ExecutorService coverExec=Executors.newSingleThreadExecutor();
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
  if(cur==null){currentCover=null;coverTrackUrl="";update();return;}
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
  if(cur==null){currentLyrics=LrcLyrics.EMPTY;lyricsTrackUrl="";lyricsSource="";lyricsLoading=false;currentLyricShiftMs=0;update();return;}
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

 private void closeUacSession(boolean releaseToAndroid){
  UsbDacDriver.Session old;
  synchronized(uacLock){old=uacSession;uacSession=null;}
  if(old!=null)old.close(releaseToAndroid);
  usbBitPerfectActive=false;syncVolumeRouting();syncUacKeepAlive();
 }
 private void syncVolumeRouting(){
  if(session==null)return;
  UsbDacDriver.Session uac=uacSession;
  if(uac!=null && uac.healthy()){
   int step=(UsbExclusive.uacVolume(this)+2)/4;
   if(uacVolumeProvider==null){
    uacVolumeProvider=new VolumeProvider(VolumeProvider.VOLUME_CONTROL_ABSOLUTE,25,step){
     public void onSetVolumeTo(int v){setUacVolume(v*4);}
     public void onAdjustVolume(int dir){if(dir!=0)setUacVolume(UsbExclusive.uacVolume(PlayerService.this)+(dir>0?4:-4));}
    };
   }else uacVolumeProvider.setCurrentVolume(step);
   session.setPlaybackToRemote(uacVolumeProvider);
  }else{
   session.setPlaybackToLocal(UsbExclusive.MEDIA);
  }
 }
 public void setUacVolume(int percent){
  int clamped=Math.max(0,Math.min(100,percent));
  UsbExclusive.setUacVolume(this,clamped);
  if(player instanceof HiResPlayer)((HiResPlayer)player).setUacGain(UsbExclusive.uacGain(clamped));
  if(uacVolumeProvider!=null)uacVolumeProvider.setCurrentVolume((clamped+2)/4);
  update();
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
    if(UsbExclusive.enabled(PlayerService.this)){
     if(UsbDacDriver.requestPermission(PlayerService.this) && current()!=null && (ready || loading))outputModeChanged();
     else update();
    }else update();
   }else if(android.hardware.usb.UsbManager.ACTION_USB_DEVICE_DETACHED.equals(act)){
    android.hardware.usb.UsbManager um=(android.hardware.usb.UsbManager)getSystemService(USB_SERVICE);
    if(UsbDacDriver.findDac(um)==null){
     if(playWhenReady)pauseWithReason("USB 解码器拔出");
     closeUacSession(false);UsbExclusive.clear(audio);
     if(UsbExclusive.enabled(PlayerService.this))usbStatus="USB 解码器已拔出，已自动暂停保护";
     update();
    }
   }
  }
 };
 private final AudioDeviceCallback usbDeviceCallback=new AudioDeviceCallback(){
  public void onAudioDevicesAdded(AudioDeviceInfo[] added){
   if(audio==null)return;boolean now=UsbExclusive.hasUsbOutput(audio);
   if(now && !hadUsbOutput){hadUsbOutput=true;if(UsbExclusive.enabled(PlayerService.this)){if(UsbDacDriver.requestPermission(PlayerService.this) && current()!=null && (ready || loading))outputModeChanged();else refreshDsp();}else refreshDsp();}
   else refreshDsp();
  }
  public void onAudioDevicesRemoved(AudioDeviceInfo[] removed){
   if(audio==null)return;boolean now=UsbExclusive.hasUsbOutput(audio);
   if(!now && hadUsbOutput && !uacOpening && uacSession==null){hadUsbOutput=false;if(playWhenReady)pauseWithReason("USB 音频设备拔出");UsbExclusive.clear(audio);usbBitPerfectActive=false;if(UsbExclusive.enabled(PlayerService.this))usbStatus="USB 设备已拔出，已自动暂停保护";update();}
   else refreshDsp();
  }
 };
 private volatile String preProbedUrl="";
 private volatile UsbExclusive.SourceSpec preProbedSpec=UsbExclusive.SourceSpec.UNKNOWN;
 private long sleepDeadlineElapsed;private boolean stopAfterCurrent;private float currentSleepGain=1f;private String lastSleepSummary="";
 private final Runnable sleepTick=new Runnable(){
  public void run(){
   if(sleepDeadlineElapsed<=0)return;
   long rem=sleepDeadlineElapsed-SystemClock.elapsedRealtime();
   if(rem<=0){
    sleepDeadlineElapsed=0;stopAfterCurrent=false;lastSleepSummary="";
    applySleepGain(0f);
    pauseWithReason("助眠定时结束");
    closeUacSession(true);
    applySleepGain(1f);
    status="助眠定时已到，已温柔渐弱暂停";update();
    return;
   }
   if(rem<=30000L){float r=rem/30000f;applySleepGain(Math.max(0f,r*r));}
   else if(currentSleepGain<0.999f)applySleepGain(1f);
   String curSum=sleepTimerSummary();
   if(!curSum.equals(lastSleepSummary)){lastSleepSummary=curSum;update();}
   main.postDelayed(this,rem<=35000L?200L:1000L);
  }
 };
 private void applySleepGain(float g){
  currentSleepGain=Math.max(0f,Math.min(1f,g));
  if(player instanceof HiResPlayer)((HiResPlayer)player).setSleepGain(currentSleepGain);
  else if(ready && player!=null)player.volume(currentSleepGain);
 }
 public void startSleepTimer(int minutes,boolean afterTrack){
  main.removeCallbacks(sleepTick);applySleepGain(1f);
  stopAfterCurrent=afterTrack;
  sleepDeadlineElapsed=(!afterTrack && minutes>0)?SystemClock.elapsedRealtime()+minutes*60000L:0L;
  lastSleepSummary=sleepTimerSummary();
  if(sleepDeadlineElapsed>0)main.postDelayed(sleepTick,200L);
  update();
 }
 public void cancelSleepTimer(){
  main.removeCallbacks(sleepTick);sleepDeadlineElapsed=0;stopAfterCurrent=false;lastSleepSummary="";applySleepGain(1f);update();
 }
 public boolean sleepTimerActive(){return stopAfterCurrent || sleepDeadlineElapsed>0;}
 public String sleepTimerSummary(){
  if(stopAfterCurrent)return "播完当前歌曲自动停止";
  if(sleepDeadlineElapsed<=0)return "";
  long sec=Math.max(1L,(sleepDeadlineElapsed-SystemClock.elapsedRealtime()+999L)/1000L);
  if(sec<60L)return "剩余 "+sec+" 秒（正在温柔渐弱）";
  long min=sec/60L,remSec=sec%60L;
  return String.format(Locale.ROOT,"剩余 %d:%02d（最后 30 秒渐弱）",min,remSec);
 }
 public String sleepBannerText(){
  if(stopAfterCurrent)return "⏱ 定时停止 · 播完当前歌曲自动停（点此修改/关闭）";
  if(sleepDeadlineElapsed<=0)return "";
  long sec=Math.max(1L,(sleepDeadlineElapsed-SystemClock.elapsedRealtime()+999L)/1000L);
  if(sec<60L)return "⏱ 定时停止 · 剩余 "+sec+" 秒（正在渐弱，点此修改/关闭）";
  return String.format(Locale.ROOT,"⏱ 定时停止 · 剩余 %d:%02d（点此修改/关闭）",sec/60L,sec%60L);
 }
 public void refreshDsp(){
  HiFiDsp.Config cfg=HiFiDsp.load(this);
  boolean btOn=audio!=null && (uacSession==null || !uacSession.healthy()) && UsbExclusive.hasBluetoothOutput(audio) && UsbExclusive.btEnhance(this);
  if(player instanceof HiResPlayer){HiResPlayer hp=(HiResPlayer)player;hp.setBluetoothActive(btOn);hp.setDspConfig(cfg);update();}
  else if((!cfg.isBitPerfectBypass() || btOn) && current()!=null && (ready || loading))outputModeChanged();
  else update();
 }
 private UsbExclusive.SourceSpec cachedOrProbe(String source,Map<String,String> headers){
  if(source!=null && source.equals(preProbedUrl) && preProbedSpec!=UsbExclusive.SourceSpec.UNKNOWN)return preProbedSpec;
  UsbExclusive.SourceSpec s=UsbExclusive.probe(this,source,headers);
  if(source!=null && s!=UsbExclusive.SourceSpec.UNKNOWN){preProbedUrl=source;preProbedSpec=s;}
  return s;
 }
 private void preProbeNext(){
  if(audio==null || tracks.size()<2 || playbackMode==1)return;
  int dur=duration(),pos=position();
  if(dur<=0 || dur-pos>12000)return;
  int nextIdx=PlaybackOrder.choose(tracks.size(),index,playbackMode,1,true,selectionRandom);
  if(nextIdx<0 || nextIdx>=tracks.size())return;
  final Track nextTrack=tracks.get(nextIdx);
  final String nextUrl=nextTrack.url;
  if(nextUrl==null || nextUrl.equals(preProbedUrl))return;
  if(nextUrl.startsWith("auto:")){
   preProbedUrl=nextUrl;
   resolver.execute(()->PlaylistImporter.preResolveSilent(this,nextTrack));
   return;
  }
  if(nextUrl.startsWith("bili:") || nextUrl.startsWith("bili-link:"))return;
  resolver.execute(()->{UsbExclusive.SourceSpec s=UsbExclusive.probe(this,nextUrl,Collections.emptyMap());if(s!=UsbExclusive.SourceSpec.UNKNOWN){preProbedUrl=nextUrl;preProbedSpec=s;}});
 }

 public String usbStatus(){return usbStatus;}
 public String engineNote(){return engineNote;}
 public UsbExclusive.SourceSpec sourceSpec(){return sourceSpec;}
 public String displayStatus(){
  if(!"正在播放".equals(status))return status;
  String badge=sourceSpec==null?"":sourceSpec.badge();
  UsbDacDriver.Session uac=uacSession;
  boolean btOn=audio!=null && (uac==null || !uac.healthy()) && UsbExclusive.hasBluetoothOutput(audio) && UsbExclusive.btEnhance(this);
  String mode=(uac!=null && uac.healthy())?("USB 硬件独占 "+UsbExclusive.rateName(uac.sampleRate)+"/"+uac.profile.bitResolution+"bit"):(usbBitPerfectActive?"USB 独占":(btOn?"蓝牙音质增强":(player instanceof HiResPlayer?"Hi-Res 浮点":"")));
  String dspTag=HiFiDsp.load(this).shortTag();
  StringBuilder b=new StringBuilder("正在播放");
  if(!badge.isEmpty())b.append(" · ").append(badge);
  if(!mode.isEmpty())b.append(" · ").append(mode);
  if(!dspTag.isEmpty())b.append(" · ").append(dspTag);
  if(stopAfterCurrent)b.append(" · 本首后停");
  else if(sleepDeadlineElapsed>0){long m=Math.max(1L,(sleepDeadlineElapsed-SystemClock.elapsedRealtime()+59999L)/60000L);b.append(" · 助眠").append(m).append("分");}
  return b.toString();
 }
 public void restoreUnityVolume(){if(ready && player!=null)player.volume(1f);}
 /** Toggling the USB or engine mode re-opens the current song at the same position so the new pipeline takes effect. */
 public void outputModeChanged(){
  if(!UsbExclusive.enabled(this)){closeUacSession(true);UsbExclusive.clear(audio);usbStatus="";}
  if(current()==null || (!ready && !loading)){update();return;}
  boolean continuing=playWhenReady;int at=position(),length=savedDuration;resetPlayer();savedPosition=at;savedDuration=length;
  if(continuing)load(index,at);else{status="音频链路已切换，点播放继续";savePlayback();update();}
 }
 private void openSource(int ticket,AudioPlayer target,String source,Map<String,String> headers){
  if(ticket!=generation)return;try{mediaSource=source;mediaHeaders=headers;target.source(this,source,headers);target.prepare();}catch(Exception e){loadError(ticket,"无法打开音频，请重新导入或检查链接");}
 }
 private void loadError(int ticket,String message){if(ticket!=generation)return;generation++;releaseAnalysis();ready=false;loading=false;seeking=false;playWhenReady=false;resumeFocus=false;mediaSource=null;if(player!=null){player.release();player=null;}status=message;savePlayback();update();}
 private void startWhenReady(){
  if(!ready || seeking)return;
  if(!playWhenReady){status="已暂停";update();return;}
  if(!playing()){
   if(!requestFocus()){playWhenReady=false;status="其他应用正在占用音频";savePlayback();update();return;}
   ensureForeground();player.start();
  }
  status="正在播放";update();
 }
 void audioFocusChanged(int change){
  boolean uacActive=uacSession!=null && uacSession.healthy();
  if(change==AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK){
   if(ready && !uacActive && !UsbExclusive.pureFocus(this) && !(audio!=null && UsbExclusive.ignoreFocusLoss(this)))player.volume(.2f);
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
   if(ready)player.volume(1);
   if(resumeFocus){resumeFocus=false;resume();}
  }
 }
 // A short grace period lets portrait and landscape share the warmed decoder.
 // Each surface releases its own token; a late detach cannot close another surface's decoder.
 public void retainAnalysis(Object owner){analysisOwners.add(owner);main.removeCallbacks(releaseIdleAnalysis);}
 public void releaseAnalysis(Object owner){if(analysisOwners.remove(owner) && analysisOwners.isEmpty())main.postDelayed(releaseIdleAnalysis,1500);}
 public boolean analysisFrame(AudioReaction reaction,long now){if(!ready || mediaSource==null || analysisOwners.isEmpty())return false;if(analyzer==null)analyzer=new PcmAnalyzer(this,mediaSource,new HashMap<>(mediaHeaders),position());return analyzer.feed(position(),reaction,now);}
 public String analysisStatus(){return analyzer==null?"等待播放音频":analyzer.status();}
 public void releaseAnalysis(){main.removeCallbacks(releaseIdleAnalysis);if(analyzer!=null){analyzer.close();analyzer=null;}}
 public void addListener(Runnable listener){listeners.add(listener);}
 public void removeListener(Runnable listener){listeners.remove(listener);}
 // Queue order and bookmark share one transaction so duplicate occurrences restore exactly.
 private SharedPreferences.Editor bookmark(SharedPreferences.Editor edit){Track t=current();return edit.putInt("queueIndex",t==null?-1:index).putString("queueSource",t==null?"":t.url).putInt("queuePosition",t==null?0:position()).putInt("queueDuration",t==null?0:duration());}
 public void savePlayback(){sampleListening();bookmark(getSharedPreferences("MainActivity",0).edit()).apply();}
 private void persistQueue(){try{JSONArray a=new JSONArray();for(Track t:tracks)a.put(new JSONObject().put("title",t.title).put("artist",t.artist).put("url",t.url).put("duration",t.expectedMs));bookmark(getSharedPreferences("MainActivity",0).edit().putString("queue",a.toString())).apply();}catch(Exception ignored){}}
 void restoreQueue(){
  SharedPreferences prefs=getSharedPreferences("MainActivity",0);ArrayList<Track> restored=new ArrayList<>();
  try{JSONArray a=new JSONArray(prefs.getString("queue","[]"));for(int i=0;i<a.length();i++){JSONObject o=a.getJSONObject(i);restored.add(new Track(o.getString("title"),o.getString("artist"),o.getString("url"),Math.max(0,o.optInt("duration"))));}}catch(Exception e){return;}
  tracks.addAll(restored);int remembered=prefs.getInt("queueIndex",-1);
  if(remembered>=0 && remembered<tracks.size() && tracks.get(remembered).url.equals(prefs.getString("queueSource",""))){index=remembered;savedDuration=Math.max(0,prefs.getInt("queueDuration",current().expectedMs));savedPosition=clampPosition(prefs.getInt("queuePosition",0));status="已恢复上次播放，点播放继续";reloadLyrics();reloadCover();}
 }
 private void musicStores(){
  SharedPreferences p=getSharedPreferences("library",0);
  if(playlists==null)playlists=new PlaylistStore(new PlaylistStore.Storage(){public String read(){return p.getString("playlists","[]");}public void write(String s){p.edit().putString("playlists",s).apply();}});
  if(history==null){history=new ListeningHistory(new ListeningHistory.Storage(){public String read(){return p.getString("history","[]");}public void write(String s){p.edit().putString("history",s).apply();}});listening=new ListeningSession(history);}
 }
 private void sampleListening(){if(listening!=null)listening.sample(current(),playing() && !seeking && playWhenReady,SystemClock.elapsedRealtime(),System.currentTimeMillis());}
 public PlaylistStore playlists(){musicStores();return playlists;}
 public ArrayList<ListeningHistory.Entry> listeningHistory(){musicStores();sampleListening();return history.ranked(System.currentTimeMillis());}
 public void clearListeningHistory(){musicStores();listening.end(SystemClock.elapsedRealtime(),System.currentTimeMillis());history.clear();listening=new ListeningSession(history);sampleListening();}
 public void playPlaylist(List<Track> songs,int selected){if(songs.isEmpty() || selected<0 || selected>=songs.size())return;ArrayList<Track> copy=new ArrayList<>(songs);resetPlayer();tracks.clear();tracks.addAll(copy);index=-1;for(Track t:copy)removedFromQueue.remove(t.url);persistRemoved();play(selected);}
 public ArrayList<Track> favorites(){return favorites.list();}
 public boolean canFavorite(Track track){return track!=null && !track.url.startsWith("bili-link:") && (!track.url.startsWith("bili:") || track.url.contains("?cid="));}
 public Track duplicateFavorite(Track track){return track==null?null:SongIdentity.findDuplicate(track,favorites.list());}
 public boolean isFavorite(Track track){return track!=null && favorites.contains(track.url);}
 public interface SyncCallback {void done(boolean ok,String message);}
 private final ExecutorService cloudExec=Executors.newSingleThreadExecutor();
 private volatile boolean cloudSyncing;
 private long lastAutoSyncElapsed;
 private final Runnable debouncedCloudSync=()->syncCloudAccount(null);
 private volatile int togetherJoinGen;
 private volatile ListenTogether.Session togetherSession;
 private boolean applyingTogetherRemote;
 private int remoteSyncedGeneration=-1;
 private volatile boolean togetherPolling;
 private String lastTogetherNote="";
 private final Runnable togetherPushRun=this::pushTogetherNow;
 private final Runnable togetherPollRun=new Runnable(){
  public void run(){
   ListenTogether.Session s=togetherSession;
   if(s==null)return;
   pollTogetherOnce(s);
   if(togetherSession==s)main.postDelayed(this,1800L);
  }
 };

 public boolean togetherActive(){return togetherSession!=null;}
 public ListenTogether.Session activeTogetherSession(){return togetherSession;}
 public String lastTogetherNote(){return lastTogetherNote;}
 public String savedTogetherNick(){
  String n=getSharedPreferences("cloud_account",0).getString("togetherNick","").trim();
  if(!n.isEmpty())return n;
  String u=CloudAccount.username(this);
  return u.isEmpty()?"我":u;
 }
 private String ensureTogetherDeviceId(){
  SharedPreferences p=getSharedPreferences("cloud_account",0);
  String id=p.getString("togetherDevId","");
  if(id.length()<6){id=UUID.randomUUID().toString().replace("-","").substring(0,10);p.edit().putString("togetherDevId",id).apply();}
  return id;
 }
 public String togetherBannerText(){
  ListenTogether.Session s=togetherSession;if(s==null)return "";
  ListenTogether.RoomState st=s.latest;
  List<String> partners=st==null?Collections.emptyList():st.onlinePartnerNames(s.deviceId,System.currentTimeMillis());
  String who=partners.isEmpty()?"等待对方加入…":("正在与 "+partners.get(0)+" 一起听");
  return "🎧 房间 "+s.roomCode+" · "+who+"（点此互动）";
 }
 public String togetherDetailStatus(){
  ListenTogether.Session s=togetherSession;if(s==null)return "未开启";
  ListenTogether.RoomState st=s.latest;
  long now=System.currentTimeMillis();
  List<String> partners=st==null?Collections.emptyList():st.onlinePartnerNames(s.deviceId,now);
  StringBuilder b=new StringBuilder();
  b.append("房间暗号：").append(s.roomCode).append("  ·  我的昵称：").append(s.nickname).append("\n");
  b.append("同伴状态：").append(partners.isEmpty()?"等待对方输入相同房间号加入…":("已连接 · "+String.join("、",partners)+" 实时在线")).append("\n");
  if(st!=null && st.track!=null)b.append("当前同步：").append(st.track.title).append("（由 ").append(st.actorNick).append(" 点播）\n");
  if(!lastTogetherNote.isEmpty())b.append("最近互动：").append(lastTogetherNote).append("\n");
  return b.toString().trim();
 }
 public void joinTogetherRoom(String rawCode,String rawNick,SyncCallback cb){
  if(audio==null){if(cb!=null)cb.done(false,"播放器未就绪");return;}
  final String trimmedCode=rawCode==null?"":rawCode.trim();
  if(!trimmedCode.isEmpty() && (trimmedCode.length()<4 || trimmedCode.length()>24)){
   if(cb!=null)cb.done(false,"房间暗号长度需为 4～24 位");
   return;
  }
  final String devId=ensureTogetherDeviceId();
  final int joinTicket=++togetherJoinGen;
  leaveTogetherRoom(false);
  final Track localCur=current();
  final boolean localPlaying=playWhenReady;
  final int localPos=position();
  cloudExec.execute(()->{
   final ListenTogether.Session sessionObj;
   try{
    sessionObj=new ListenTogether.Session(trimmedCode,devId,rawNick);
   }catch(Exception e){
    main.post(()->{if(cb!=null)cb.done(false,e.getMessage());});
    return;
   }
   main.post(()->{
    if(joinTicket!=togetherJoinGen || audio==null)return;
    getSharedPreferences("cloud_account",0).edit().putString("togetherNick",sessionObj.nickname).putString("lastTogetherCode",sessionObj.roomCode).apply();
    togetherSession=sessionObj;
    ensureForeground();update();
   });
   try{
    ListenTogether.RoomState existing=ListenTogether.fetchState(sessionObj);
    long now=System.currentTimeMillis();
    if(existing!=null && existing.track!=null){
     Map<String,ListenTogether.Peer> peers=new HashMap<>(existing.peers);
     peers.put(sessionObj.deviceId,new ListenTogether.Peer(sessionObj.deviceId,sessionObj.nickname,now));
     ListenTogether.RoomState joined=new ListenTogether.RoomState(existing.seq,existing.actor,existing.actorNick,existing.track,existing.playing,existing.posMs,existing.wallMs,peers,existing.noteId,existing.noteFrom,existing.noteNick,existing.noteText);
     ListenTogether.pushState(sessionObj,joined);
     sessionObj.latest=joined;sessionObj.lastSeenSeq=joined.seq;sessionObj.lastSeenNoteId=joined.noteId;sessionObj.lastHeartbeatWriteMs=now;
     main.post(()->{
      if(joinTicket!=togetherJoinGen)return;
      if(togetherSession!=sessionObj){togetherSession=sessionObj;ensureForeground();}
      applyRemoteTogetherState(sessionObj,joined);
      main.removeCallbacks(togetherPollRun);main.postDelayed(togetherPollRun,1800L);
      update();
      if(cb!=null)cb.done(true,"已加入房间 "+sessionObj.roomCode+"，已自动同步到对方正在听的歌！");
     });
    }else{
     Map<String,ListenTogether.Peer> peers=existing==null?new HashMap<>():new HashMap<>(existing.peers);
     peers.put(sessionObj.deviceId,new ListenTogether.Peer(sessionObj.deviceId,sessionObj.nickname,now));
     Track shareTrack=(localCur!=null && !localCur.url.startsWith("bili-link:"))?localCur:null;
     ListenTogether.RoomState init=new ListenTogether.RoomState(now,sessionObj.deviceId,sessionObj.nickname,shareTrack,localPlaying && shareTrack!=null,localPos,now,peers,0L,"","","");
     ListenTogether.pushState(sessionObj,init);
     sessionObj.latest=init;sessionObj.lastSeenSeq=init.seq;sessionObj.lastHeartbeatWriteMs=now;
     main.post(()->{
      if(joinTicket!=togetherJoinGen)return;
      if(togetherSession!=sessionObj){togetherSession=sessionObj;ensureForeground();}
      main.removeCallbacks(togetherPollRun);main.postDelayed(togetherPollRun,1800L);
      update();
      String warn=(localCur!=null && localCur.url.startsWith("content:"))?"（提示：当前为本机音频文件，播 B站/在线歌可双端直接同步）":"";
      if(cb!=null)cb.done(true,"房间 "+sessionObj.roomCode+" 已开启！把房间号发给TA即可一起听"+warn);
     });
    }
   }catch(Exception e){
    final String err=e.getMessage()==null?"连接一起听房间失败，请检查网络":e.getMessage();
    main.post(()->{if(joinTicket==togetherJoinGen && togetherSession==sessionObj){togetherSession=null;update();}if(cb!=null)cb.done(false,err);});
   }
  });
 }
 public void leaveTogetherRoom(boolean notifyToast){
  togetherJoinGen++;
  main.removeCallbacks(togetherPollRun);main.removeCallbacks(togetherPushRun);
  togetherSession=null;remoteSyncedGeneration=-1;lastTogetherNote="";
  update();
  if(notifyToast && audio!=null)android.widget.Toast.makeText(this,"已退出一起听房间",android.widget.Toast.LENGTH_SHORT).show();
 }
 public void sendTogetherNote(String text,SyncCallback cb){
  final ListenTogether.Session s=togetherSession;
  if(s==null || text==null || text.trim().isEmpty())return;
  final String clean=text.trim().length()>40?text.trim().substring(0,40):text.trim();
  final Track localCur=current();final boolean localPlay=playWhenReady;final int localPos=position();
  cloudExec.execute(()->{
   try{
    ListenTogether.RoomState base=ListenTogether.fetchState(s);
    if(base==null)base=s.latest;
    long now=System.currentTimeMillis();
    Map<String,ListenTogether.Peer> peers=base==null?new HashMap<>():new HashMap<>(base.peers);
    peers.put(s.deviceId,new ListenTogether.Peer(s.deviceId,s.nickname,now));
    ListenTogether.RoomState next=base!=null
     ?new ListenTogether.RoomState(base.seq,base.actor,base.actorNick,base.track,base.playing,base.posMs,base.wallMs,peers,now,s.deviceId,s.nickname,clean)
     :new ListenTogether.RoomState(now,s.deviceId,s.nickname,localCur,localPlay,localPos,now,peers,now,s.deviceId,s.nickname,clean);
    ListenTogether.pushState(s,next);
    s.latest=next;s.lastSeenNoteId=now;s.lastHeartbeatWriteMs=now;
    main.post(()->{
     lastTogetherNote="我："+clean;update();
     if(cb!=null)cb.done(true,"已发送给TA："+clean);
    });
   }catch(Exception e){
    main.post(()->{if(cb!=null)cb.done(false,"发送失败，请检查网络");});
   }
  });
 }
 private void scheduleTogetherPush(long delayMs){
  if(audio==null || togetherSession==null || applyingTogetherRemote)return;
  main.removeCallbacks(togetherPushRun);
  main.postDelayed(togetherPushRun,Math.max(40L,delayMs));
 }
 private void pushTogetherNow(){
  final ListenTogether.Session s=togetherSession;
  if(s==null || applyingTogetherRemote)return;
  Track cur=current();
  if(cur==null || cur.url.startsWith("bili-link:") || (cur.url.startsWith("bili:") && !cur.url.contains("?cid=") && loading))return;
  final Track snapTrack=cur;
  final boolean snapPlay=playWhenReady;
  final int snapPos=position();
  final long now=System.currentTimeMillis();
  final long nextSeq=Math.max(now,s.lastSeenSeq+1L);
  s.lastSeenSeq=nextSeq;
  remoteSyncedGeneration=-1;
  cloudExec.execute(()->{
   try{
    ListenTogether.RoomState prev=s.latest;
    Map<String,ListenTogether.Peer> peers=prev==null?new HashMap<>():new HashMap<>(prev.peers);
    peers.put(s.deviceId,new ListenTogether.Peer(s.deviceId,s.nickname,now));
    long nId=prev==null?0L:prev.noteId;
    String nFrom=prev==null?"":prev.noteFrom,nNick=prev==null?"":prev.noteNick,nTxt=prev==null?"":prev.noteText;
    ListenTogether.RoomState state=new ListenTogether.RoomState(nextSeq,s.deviceId,s.nickname,snapTrack,snapPlay,snapPos,now,peers,nId,nFrom,nNick,nTxt);
    ListenTogether.pushState(s,state);
    s.latest=state;s.lastHeartbeatWriteMs=now;
    main.post(this::update);
   }catch(Exception ignored){}
  });
 }
 private void pollTogetherOnce(final ListenTogether.Session s){
  if(togetherPolling || togetherSession!=s)return;
  togetherPolling=true;
  cloudExec.execute(()->{
   try{
    final ListenTogether.RoomState remote=ListenTogether.fetchState(s);
    long now=System.currentTimeMillis();
    if(remote!=null){
     ListenTogether.Peer me=remote.peers.get(s.deviceId);
     if((me==null || now-me.seenMs>25000L) && now-s.lastHeartbeatWriteMs>22000L){
      Map<String,ListenTogether.Peer> peers=new HashMap<>(remote.peers);
      peers.put(s.deviceId,new ListenTogether.Peer(s.deviceId,s.nickname,now));
      ListenTogether.RoomState hb=new ListenTogether.RoomState(remote.seq,remote.actor,remote.actorNick,remote.track,remote.playing,remote.posMs,remote.wallMs,peers,remote.noteId,remote.noteFrom,remote.noteNick,remote.noteText);
      try{ListenTogether.pushState(s,hb);s.lastHeartbeatWriteMs=now;s.latest=hb;}catch(Exception ignored){s.latest=remote;}
     }else{
      s.latest=remote;
     }
     main.post(()->{
      if(togetherSession!=s)return;
      onTogetherPolled(s,s.latest);
     });
    }
   }catch(Exception ignored){}
   finally{togetherPolling=false;}
  });
 }
 private void onTogetherPolled(ListenTogether.Session s,ListenTogether.RoomState rs){
  if(rs==null || togetherSession!=s)return;
  if(rs.noteId>s.lastSeenNoteId){
   s.lastSeenNoteId=rs.noteId;
   if(!s.deviceId.equals(rs.noteFrom) && !rs.noteText.isEmpty()){
    lastTogetherNote=rs.noteNick+"："+rs.noteText;
    android.widget.Toast.makeText(this,"💌 "+rs.noteNick+"："+rs.noteText,android.widget.Toast.LENGTH_LONG).show();
   }
  }
  if(rs.seq>s.lastSeenSeq){
   s.lastSeenSeq=rs.seq;
   if(!s.deviceId.equals(rs.actor))applyRemoteTogetherState(s,rs);
  }else if(rs.playing && ready && playing() && !seeking && rs.track!=null && current()!=null && urlsMatch(rs.track,current())){
   int target=rs.expectedPosition(System.currentTimeMillis(),duration());
   if(Math.abs(position()-target)>2400){
    applyingTogetherRemote=true;
    try{seek(target);}finally{applyingTogetherRemote=false;}
   }
  }
  update();
 }
 private boolean urlsMatch(Track a,Track b){
  if(a==null || b==null)return false;
  if(a.url.equals(b.url))return true;
  return SongIdentity.findDuplicate(a,Collections.singletonList(b))!=null;
 }
 private Track resolvePlayableRemoteTrack(Track incoming){
  if(incoming==null)return null;
  if(!incoming.url.startsWith("content:"))return incoming;
  try(ParcelFileDescriptor pfd=getContentResolver().openFileDescriptor(Uri.parse(incoming.url),"r")){if(pfd!=null)return incoming;}catch(Exception ignored){}
  ArrayList<Track> pool=new ArrayList<>(tracks);pool.addAll(favorites.list());
  for(PlaylistStore.Playlist p:playlists().list())pool.addAll(p.tracks);
  Track dup=SongIdentity.findDuplicate(incoming,pool);
  return dup!=null && !dup.url.equals(incoming.url)?dup:null;
 }
 private void applyRemoteTogetherState(ListenTogether.Session s,ListenTogether.RoomState rs){
  if(rs==null || rs.track==null)return;
  applyingTogetherRemote=true;
  try{
   Track targetTrack=resolvePlayableRemoteTrack(rs.track);
   if(targetTrack==null){
    if(playWhenReady)pause();
    status="同伴正在播本机私有文件：《"+rs.track.title+"》";
    update();return;
   }
   int expectedPos=rs.expectedPosition(System.currentTimeMillis(),targetTrack.expectedMs);
   Track cur=current();
   if(cur==null || !cur.url.equals(targetTrack.url)){
    int idx=-1;
    for(int i=0;i<tracks.size();i++)if(tracks.get(i).url.equals(targetTrack.url)){idx=i;break;}
    if(idx<0){tracks.add(targetTrack);persistQueue();idx=tracks.size()-1;}
    load(idx,expectedPos);
    playWhenReady=rs.playing;
    remoteSyncedGeneration=generation;
    update();
   }else{
    if(rs.playing && !playWhenReady){
     if(!ready && !loading){load(index,expectedPos);remoteSyncedGeneration=generation;}
     else{playWhenReady=true;if(Math.abs(position()-expectedPos)>1500)seek(expectedPos);startWhenReady();}
    }else if(!rs.playing && playWhenReady){
     pause();
     if(Math.abs(position()-expectedPos)>1500)seek(expectedPos);
    }else if(Math.abs(position()-expectedPos)>1800){
     seek(expectedPos);
    }
   }
  }finally{applyingTogetherRemote=false;}
 }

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
 public void syncCloudAccount(SyncCallback cb){
  if(!CloudAccount.isLoggedIn(this)){if(cb!=null)cb.done(false,"请先登录云同步账号");return;}
  if(cloudSyncing){if(cb!=null)cb.done(false,"正在同步中，请稍候");return;}
  cloudSyncing=true;musicStores();
  final String user=CloudAccount.username(this),pass=CloudAccount.password(this);
  final String davUrl=CloudAccount.webdavUrl(this),davUser=CloudAccount.webdavUser(this),davPass=CloudAccount.webdavPass(this);
  final CloudAccount.Snapshot snap=new CloudAccount.Snapshot(favorites.oldestFirst(),CloudAccount.loadFavOps(this),playlists.list(),CloudAccount.loadPlaylistDeleted(this),playbackMode,VisualSettings.load(this));
  cloudExec.execute(()->{
   try{
    CloudAccount.SyncResult res=CloudAccount.performSync(user,pass,davUrl,davUser,davPass,snap);
    final JSONObject remoteMergedJson=new JSONObject(CloudAccount.encodeSnapshotJson(res.merged));
    main.post(()->{
     try{
      CloudAccount.Snapshot latestLocal=new CloudAccount.Snapshot(favorites.oldestFirst(),CloudAccount.loadFavOps(this),playlists.list(),CloudAccount.loadPlaylistDeleted(this),playbackMode,VisualSettings.load(this));
      CloudAccount.Snapshot finalSnap=CloudAccount.mergeSnapshots(latestLocal,remoteMergedJson);
      favorites.replaceAll(finalSnap.favoritesOldestFirst);
      playlists.replaceAll(finalSnap.playlists);
      String summary=finalSnap.favoritesOldestFirst.size()+" 首喜欢 · "+finalSnap.playlists.size()+" 个歌单";
      CloudAccount.saveSyncState(this,finalSnap.favOps,finalSnap.playlistDeleted,System.currentTimeMillis(),summary);
      lastAutoSyncElapsed=SystemClock.elapsedRealtime();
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
   update();
  }
  return added;
 }
 private void persistRemoved(){getSharedPreferences("favorites",0).edit().putStringSet("removedFromQueue",new HashSet<>(removedFromQueue)).apply();}
 public boolean removeTrack(Track target){
  boolean continuing=playWhenReady;QueueEdits.Removal removal=QueueEdits.remove(tracks,index,target);if(removal==null)return false;
  removedFromQueue.add(removal.track.url);persistRemoved();index=removal.nextIndex;
  if(removal.currentRemoved || tracks.isEmpty()){
   resetPlayer();if(current()!=null)savedDuration=current().expectedMs;
   if(tracks.isEmpty()){status="播放列表已清空";stopPlaybackService();}
   else if(continuing)play(index);else status="已移出歌曲，点播放继续";
  }
  persistQueue();update();return true;
 }
 public boolean moveTrack(Track source,Track anchor,boolean after){
  QueueEdits.Movement result=QueueEdits.move(tracks,index,source,anchor,after);if(result==null)return false;
  index=result.currentIndex;if(result.changed)persistQueue();return true;
 }
 public int[] restoreLibrary(LibraryBackup.Data data){musicStores();try{playlists.merge(data.playlists);history.merge(data.history);}catch(Exception e){throw new IllegalArgumentException("歌单或播放记录合并失败："+e.getMessage());}int queued=LibraryBackup.mergeQueue(tracks,data.queue),liked=favorites.merge(data.favorites);playbackMode=data.mode;getSharedPreferences("playback",0).edit().putInt("mode",playbackMode).apply();if(data.visuals!=null)data.visuals.save(this);persistQueue();update();return new int[]{queued,liked};}
 public int playbackMode(){return playbackMode;}
 public void cyclePlaybackMode(){playbackMode=PlaybackOrder.nextMode(playbackMode);getSharedPreferences("playback",0).edit().putInt("mode",playbackMode).apply();update();}
 public void setPlaybackMode(int mode){
  int clamped=(mode==PlaybackOrder.ONE || mode==PlaybackOrder.SHUFFLE)?mode:PlaybackOrder.LIST;
  if(playbackMode==clamped)return;
  playbackMode=clamped;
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
  if(removedFromQueue.remove(track.url))persistRemoved();int exact=tracks.indexOf(track);if(exact>=0){play(exact);return;}for(int i=0;i<tracks.size();i++)if(tracks.get(i).url.equals(track.url)){play(i);return;}tracks.add(track);persistQueue();play(tracks.size()-1);
 }
 private void autoNext(){
  if(listening!=null)listening.end(SystemClock.elapsedRealtime(),System.currentTimeMillis());
  if(stopAfterCurrent){stopAfterCurrent=false;applySleepGain(1f);pauseWithReason("助眠定时：播完本首停止");closeUacSession(true);status="助眠定时：播完本首已自动停止";update();return;}
  int n=PlaybackOrder.choose(tracks.size(),index,playbackMode,1,true,selectionRandom);if(n==index && ready){seek(0);resume();}else if(n>=0)play(n);
 }
 public void toggle(){if(playWhenReady)pause();else resume();}
 public void resume(){
  resumeFocus=false;
  if(sleepDeadlineElapsed<=0 && currentSleepGain<0.999f)applySleepGain(1f);
  if(current()==null){if(!tracks.isEmpty())play(0);return;}
  if(!ready && !loading){load(index,savedPosition);return;}
  playWhenReady=true;if(loading || seeking){status="正在载入…";ensureForeground();update();}else startWhenReady();
  if(!applyingTogetherRemote){remoteSyncedGeneration=-1;scheduleTogetherPush(80L);}
 }
 public void pause(){
  String reason=pendingPauseReason;pendingPauseReason="";
  if(audio!=null)recordPause(reason.isEmpty()?"手动暂停":reason);
  playWhenReady=false;resumeFocus=false;if(playing())player.pause();status="已暂停";savePlayback();update();
  if(!applyingTogetherRemote){remoteSyncedGeneration=-1;scheduleTogetherPush(80L);}
 }
 public void next(int step){remoteSyncedGeneration=-1;int n=PlaybackOrder.choose(tracks.size(),index,playbackMode,step,false,selectionRandom);if(n>=0)play(n);}
 private int clampPosition(int p){int length=duration();return Math.max(0,length>0?Math.min(p,length):p);}
 private void issueSeek(){seeking=true;seekTarget=savedPosition;player.seek(seekTarget);}
 public void seek(int p){
  if(current()==null)return;savedPosition=clampPosition(p);if(ready && !seeking)issueSeek();savePlayback();update();
  if(!applyingTogetherRemote){remoteSyncedGeneration=-1;scheduleTogetherPush(150L);}
 }
 private void notificationFavorite(String source){Track track=current();if(track==null || source==null || !track.url.equals(source)){update();return;}if(!canFavorite(track)){android.widget.Toast.makeText(this,"歌曲载入后可喜欢",android.widget.Toast.LENGTH_SHORT).show();return;}if(!isFavorite(track) && duplicateFavorite(track)!=null){android.widget.Toast.makeText(this,"已有相似收藏，可在我的喜欢中检查重复",android.widget.Toast.LENGTH_LONG).show();return;}boolean added=toggleFavorite(track);android.widget.Toast.makeText(this,added?"已加入我的喜欢":"已取消喜欢",android.widget.Toast.LENGTH_SHORT).show();}
 private PendingIntent favoriteAction(){Track track=current();String source=track==null?"":track.url;Intent intent=new Intent(this,PlayerService.class).setAction("favorite").setData(Uri.parse("gmusic://favorite/"+Uri.encode(source))).putExtra("source",source);return PendingIntent.getService(this,4,intent,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);}
 private PendingIntent action(String a,int code){return PendingIntent.getService(this,code,new Intent(this,PlayerService.class).setAction(a),PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);}
 private Notification notification(){
  Track t=current();String shown=displayStatus();
  Notification.Builder nb=new Notification.Builder(this,"music").setSmallIcon(R.drawable.icon).setContentTitle(t==null?"G music":t.title).setContentText(t==null?shown:t.artist+" · "+shown)
   .setCategory(Notification.CATEGORY_TRANSPORT)
   .setContentIntent(PendingIntent.getActivity(this,0,new Intent(this,MainActivity.class),PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE))
   .addAction(new Notification.Action.Builder(android.R.drawable.ic_media_previous,"上一首",action("prev",1)).build())
   .addAction(new Notification.Action.Builder(playWhenReady?android.R.drawable.ic_media_pause:android.R.drawable.ic_media_play,playWhenReady?"暂停":"播放",action("toggle",2)).build())
   .addAction(new Notification.Action.Builder(android.R.drawable.ic_media_next,"下一首",action("next",3)).build())
   .addAction(new Notification.Action.Builder(isFavorite(t)?R.drawable.heart_filled:R.drawable.heart_outline,isFavorite(t)?"取消喜欢":"喜欢",favoriteAction()).build())
   .addAction(new Notification.Action.Builder(PlaybackControls.modeIcon(playbackMode),PlaybackOrder.label(playbackMode),action("playback_mode",5)).build())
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
 /** Builds a 48kHz stereo 20Hz infrasonic non-zero AudioTrack so OEM OSes (e.g. Vivo OriginOS) do not freeze UAC background playback as "silent". */
 static AudioTrack createKeepAliveTrack(Context ctx,boolean streamMode){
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
  if(st==null){uacKeepAliveNote="UAC 保活音轨初始化失败";return;}
  final short[] pcm=buildKeepAlivePcm(9600);
  uacKeepAliveTrack=st;uacKeepAliveRunning=true;
  uacKeepAliveNote="UAC 48kHz 流式防冻结守护中";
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
    if(uacKeepAliveTrack==st)uacKeepAliveTrack=null;
   }
  },"pulse-uac-keepalive");
  th.setDaemon(true);uacKeepAliveThread=th;th.start();
 }
 private void syncUacKeepAlive(){
  if(audio==null)return;
  boolean need=playWhenReady && (loading || ready) && (uacOpening || (uacSession!=null && uacSession.healthy()));
  try{
   if(need){
    if(uacKeepAliveRunning && uacKeepAliveThread!=null && uacKeepAliveThread.isAlive())return;
    if(uacKeepAliveTrack==null){
     try{uacKeepAliveTrack=createKeepAliveTrack(this,false);}catch(Throwable ignored){uacKeepAliveTrack=null;}
    }
    if(uacKeepAliveTrack!=null){
     if(uacKeepAliveTrack.getPlayState()!=AudioTrack.PLAYSTATE_PLAYING)uacKeepAliveTrack.play();
     uacKeepAliveNote="UAC 48kHz 静态防冻结守护中";
    }else{
     startStreamKeepAlive();
    }
   }else{
    if(uacKeepAliveRunning){uacKeepAliveRunning=false;if(uacKeepAliveThread!=null)uacKeepAliveThread.interrupt();uacKeepAliveThread=null;}
    else if(uacKeepAliveTrack!=null && uacKeepAliveTrack.getPlayState()==AudioTrack.PLAYSTATE_PLAYING)uacKeepAliveTrack.pause();
    uacKeepAliveNote="";
   }
  }catch(Throwable t){uacKeepAliveNote="UAC 保活异常";}
 }
 private void releaseUacKeepAlive(){
  uacKeepAliveRunning=false;
  Thread th=uacKeepAliveThread;uacKeepAliveThread=null;
  if(th!=null)th.interrupt();
  AudioTrack t=uacKeepAliveTrack;uacKeepAliveTrack=null;
  if(t!=null){try{t.pause();}catch(Throwable ignored){}try{t.flush();}catch(Throwable ignored){}try{t.release();}catch(Throwable ignored){}}
 }
 void syncPowerLocks(){
  boolean inTogether=togetherSession!=null;
  boolean keepCpu=(playWhenReady && (loading || ready)) || inTogether;
  Track cur=current();boolean isNet=inTogether || (keepCpu && ((mediaSource!=null && mediaSource.startsWith("https://"))||(cur!=null && (cur.url.startsWith("https://")||cur.url.startsWith("bili:")||cur.url.startsWith("bili-link:")||cur.url.startsWith("yt:")||cur.url.startsWith("auto:")))));
  try{if(cpuWakeLock!=null){if(keepCpu){if(!cpuWakeLock.isHeld())cpuWakeLock.acquire();}else if(cpuWakeLock.isHeld())cpuWakeLock.release();}}catch(RuntimeException ignored){}
  try{if(netWifiLock!=null){if(isNet){if(!netWifiLock.isHeld())netWifiLock.acquire();}else if(netWifiLock.isHeld())netWifiLock.release();}}catch(RuntimeException ignored){}
  syncUacKeepAlive();
 }
 void releasePowerLocks(){
  try{if(cpuWakeLock!=null && cpuWakeLock.isHeld())cpuWakeLock.release();}catch(RuntimeException ignored){}
  try{if(netWifiLock!=null && netWifiLock.isHeld())netWifiLock.release();}catch(RuntimeException ignored){}
  releaseUacKeepAlive();
 }
 private String lastMetaKey="";
 void update(){
  syncPowerLocks();
  sampleListening();
  main.removeCallbacks(checkpoint);if(playing())main.postDelayed(checkpoint,5000);
  for(Runnable listener:new ArrayList<>(listeners))listener.run();
  if(floatingLyrics!=null)floatingLyrics.sync();
  if(session==null)return;
  Track t=current();
  if(t!=null){
   CoverArt.Result cov=currentCover;
   boolean showArt=cov!=null && cov.square!=null && !cov.square.isRecycled() && CoverArt.Settings.load(this).notificationArt;
   int dur=duration();
   String metaKey=t.url+"|"+t.title+"|"+t.artist+"|"+dur+"|"+(showArt?System.identityHashCode(cov.square):0);
   if(!metaKey.equals(lastMetaKey)){
    lastMetaKey=metaKey;
    MediaMetadata.Builder mb=new MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE,t.title).putString(MediaMetadata.METADATA_KEY_ARTIST,t.artist).putLong(MediaMetadata.METADATA_KEY_DURATION,dur);
    if(showArt)mb.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART,cov.square);
    session.setMetadata(mb.build());
   }
  }else{
   lastMetaKey="";
  }
  PlaybackState.Builder state=new PlaybackState.Builder().setActions(PlaybackState.ACTION_PLAY|PlaybackState.ACTION_PAUSE|PlaybackState.ACTION_PLAY_PAUSE|PlaybackState.ACTION_SKIP_TO_NEXT|PlaybackState.ACTION_SKIP_TO_PREVIOUS|PlaybackState.ACTION_SEEK_TO).setState(playWhenReady && (loading || seeking)?PlaybackState.STATE_BUFFERING:playing()?PlaybackState.STATE_PLAYING:PlaybackState.STATE_PAUSED,position(),playing()?1:0);
  PlaybackControls.addCustomActions(state,canFavorite(t)?t.url:null,isFavorite(t),playbackMode);session.setPlaybackState(state.build());
  if(foreground)((NotificationManager)getSystemService(NOTIFICATION_SERVICE)).notify(1,notification());
 }
 public void onTaskRemoved(Intent root){savePlayback();super.onTaskRemoved(root);}
 public void onDestroy(){savePlayback();main.removeCallbacks(checkpoint);main.removeCallbacks(sleepTick);main.removeCallbacks(debouncedCloudSync);main.removeCallbacks(togetherPollRun);main.removeCallbacks(togetherPushRun);togetherSession=null;listeners.clear();analysisOwners.clear();releaseAnalysis();if(floatingLyrics!=null)floatingLyrics.detach();generation++;resolver.shutdownNow();lyricsExec.shutdownNow();coverExec.shutdownNow();cloudExec.shutdownNow();closeUacSession(true);releasePowerLocks();if(audio!=null){audio.unregisterAudioDeviceCallback(usbDeviceCallback);UsbExclusive.clear(audio);audio.abandonAudioFocusRequest(focus);}try{unregisterReceiver(usbReceiver);}catch(Exception ignored){}unregisterReceiver(noisy);if(player!=null)player.release();session.release();super.onDestroy();}
}
