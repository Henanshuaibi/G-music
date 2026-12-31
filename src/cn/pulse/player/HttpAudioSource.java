package cn.pulse.player;
import android.content.Context;
import android.media.MediaDataSource;
import java.net.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
/**
 * Play-from-RAM full-track preloading range cache (up to 48 MB for current song):
 * - Quickly buffers the entire online track (Bilibili/YouTube/FLAC) into RAM so the cellular/Wi-Fi radio
 *   goes completely idle during playback (zero RF jitter, zero subway/elevator dropouts, instant 0ms seeking).
 * - Gracefully degrades to an 8 MB sliding window for ultra-long mixes (>48 MB) to prevent OOM.
 */
public final class HttpAudioSource extends MediaDataSource {
 private static final int BLOCK=256*1024;
 private static final long MAX_FULL_RAM_BYTES=48L*1024L*1024L;
 private static final int SLIDING_BLOCKS=48; // 12 MB sliding window when track > 48 MB
 private static final int OVERSIZED_PREFETCH_BLOCKS=16; // 4 MB lookahead (~2-3 min buffer for long mixes)
 private static final int LIGHT_SLIDING_BLOCKS=8; // 2 MB cap for analyzer / header probe
 private static final long REFRESH_OK_COOLDOWN_NS=15_000_000_000L;
 private static final long REFRESH_FAIL_COOLDOWN_NS=2_000_000_000L;
 private static final long PRELOAD_COOLDOWN_NS=3_000_000_000L;

 public static final class RefreshedUrls {
  public final String[] urls;
  public final Map<String,String> headers;
  public RefreshedUrls(String primary,List<String> backups,Map<String,String> headers){
   this.urls=dedupeUrls(primary,backups);
   this.headers=headers==null?Collections.emptyMap():Collections.unmodifiableMap(new HashMap<>(headers));
  }
 }
 public interface UrlRefresher { RefreshedUrls refresh() throws Exception; }

 private static final class HttpStatusException extends IOException {
  final int code;
  HttpStatusException(int code){super("audio range HTTP "+code);this.code=code;}
 }
 private static final class StreamChangedException extends IOException {
  StreamChangedException(String msg){super(msg);}
 }

 private volatile RefreshedUrls endpoint;
 private volatile int activeUrlIdx=0;
 private volatile long length=-1,maxReadEnd=0,currentReadBlock=0;
 private volatile boolean closed,fullRamStarted,fullyCached,diskPersisted,disableFullPreload,hadIoError;
 private volatile Context diskCacheCtx;private volatile String diskCacheKey="";
 private volatile UrlRefresher urlRefresher;
 private final Object refreshLock=new Object();
 private long lastRefreshNs=0L,refreshCooldownNs=REFRESH_OK_COOLDOWN_NS;
 private volatile long preloadCooldownUntilNs=0L;
 private final Object lock=new Object();
 private final Set<HttpURLConnection> connections=new HashSet<>();
 private final Map<Long,FutureTask<byte[]>> pending=new HashMap<>();
 private final LinkedHashMap<Long,byte[]> cache=new LinkedHashMap<Long,byte[]>(16,.75f,true){
  protected boolean removeEldestEntry(Map.Entry<Long,byte[]> e){
   if(disableFullPreload)return size()>LIGHT_SLIDING_BLOCKS;
   long len=length;
   int cap=(len>0 && len<=MAX_FULL_RAM_BYTES)?(int)((len+BLOCK-1)/BLOCK)+2:SLIDING_BLOCKS;
   return size()>cap;
  }
 };
 private final ExecutorService ahead=Executors.newSingleThreadExecutor(r->{Thread t=new Thread(r,"pulse-audio-ram");t.setDaemon(true);return t;});

 private static String[] dedupeUrls(String u,List<String> backupUrls){
  ArrayList<String> list=new ArrayList<>();
  if(u!=null && !u.isEmpty())list.add(u);
  if(backupUrls!=null){
   for(String b:backupUrls)if(b!=null && !b.isEmpty() && !list.contains(b))list.add(b);
  }
  return list.toArray(new String[0]);
 }

 public HttpAudioSource(String u,Map<String,String> h){this(u,null,h);}
 public HttpAudioSource(String u,List<String> backupUrls,Map<String,String> h){
  this.endpoint=new RefreshedUrls(u,backupUrls,h);
 }
 public void setUrlRefresher(UrlRefresher refresher){this.urlRefresher=refresher;}
 public void setDisableFullPreload(boolean disable){this.disableFullPreload=disable;}
 public void setDiskCacheSink(Context ctx,String trackKey){
  if(ctx!=null && AudioDiskCache.isCacheableKey(trackKey)){
   this.diskCacheCtx=ctx.getApplicationContext();this.diskCacheKey=trackKey;
   maybePersistToDisk();
  }
 }
 public int activeNodeIndex(){return activeUrlIdx;}
 public int nodeCount(){return endpoint.urls.length;}
 public boolean isClosed(){return closed;}
 public boolean isFullyCachedInRam(){return fullyCached;}
 public boolean hadIoError(){return hadIoError;}
 public long knownLength(){return length;}
 public long maxReadEnd(){return maxReadEnd;}
 /** Pre-warms the opening 512 KB into RAM in the background so gapless next-track handoff starts in <50ms. */
 public void preWarmAsync(){
  if(closed)return;
  try{
   ahead.execute(()->{
    try{
     if(closed)return;
     block(0);
     long len=length;
     if(!closed && (len<0 || BLOCK<len))block(BLOCK);
    }catch(IOException ignored){}
   });
  }catch(RejectedExecutionException ignored){}
 }
 public int cachedPercent(){
  long len=length;
  if(len<=0)return 0;
  if(fullyCached)return 100;
  long totalBlocks=(len+BLOCK-1)/BLOCK;
  int have;
  synchronized(lock){have=cache.size();}
  return (int)Math.min(100L,(have*100L)/Math.max(1L,totalBlocks));
 }
 public long getSize()throws IOException{
  try{
   if(length<0 && !closed){block(0);startRamPreload(BLOCK);}
   return length;
  }catch(IOException e){
   if(!closed)hadIoError=true;
   throw e;
  }
 }
 public int readAt(long position,byte[] buffer,int offset,int size)throws IOException{
  if(closed)throw new IOException("source closed");
  if(position<0 || offset<0 || size<0 || offset>buffer.length-size)throw new IOException("invalid audio range");
  if(size==0)return 0;
  if(length>=0 && position>=length)return -1;
  int copied=0;
  try{
   while(copied<size){
    long start=(position/BLOCK)*BLOCK;
    currentReadBlock=start;
    byte[] data=block(start);
    startRamPreload(start+BLOCK);
    int inside=(int)(position-start);
    if(inside>=data.length)break;
    int amount=Math.min(size-copied,data.length-inside);
    System.arraycopy(data,inside,buffer,offset+copied,amount);
    position+=amount;copied+=amount;
    if(position>maxReadEnd)maxReadEnd=position;
    if(data.length<BLOCK)break;
   }
  }catch(IOException e){
   if(!closed)hadIoError=true;
   throw e;
  }
  return copied==0?-1:copied;
 }
 private byte[] block(long start)throws IOException{
  FutureTask<byte[]> task;boolean owner=false;
  synchronized(lock){
   if(closed)throw new IOException("source closed");
   byte[] saved=cache.get(start);if(saved!=null)return saved;
   task=pending.get(start);
   if(task==null){task=new FutureTask<>(()->fetchAndCache(start));pending.put(start,task);owner=true;}
  }
  if(owner)task.run();
  try{return task.get();}
  catch(InterruptedException e){Thread.currentThread().interrupt();throw new IOException("audio read interrupted",e);}
  catch(ExecutionException e){Throwable cause=e.getCause();if(cause instanceof IOException)throw (IOException)cause;throw new IOException("audio read failed",cause);}
  catch(CancellationException e){throw new IOException("source closed",e);}
 }
 private void maybePersistToDisk(){
  Context ctx=diskCacheCtx;String key=diskCacheKey;
  if(ctx==null || key.isEmpty() || !fullyCached || diskPersisted || closed || disableFullPreload)return;
  long totalLen=length;
  if(totalLen<=0 || totalLen>MAX_FULL_RAM_BYTES)return;
  HashMap<Long,byte[]> snap;
  synchronized(lock){
   if(closed || !fullyCached || diskPersisted)return;
   long totalBlocks=(totalLen+BLOCK-1)/BLOCK;
   if(cache.size()<totalBlocks)return;
   diskPersisted=true;
   snap=new HashMap<>(cache);
  }
  AudioDiskCache.putFromRamAsync(ctx,key,totalLen,BLOCK,snap);
 }
 private static boolean isAuthOrExpired(int code){return code==401 || code==403 || code==404 || code==410 || code==412;}
 private boolean tryRefreshUrls(RefreshedUrls failedEp,boolean forceBypassCooldown){
  UrlRefresher ref=urlRefresher;
  if(ref==null || closed)return false;
  synchronized(refreshLock){
   if(closed)return false;
   if(endpoint!=failedEp)return true;
   long now=System.nanoTime();
   if(!forceBypassCooldown && lastRefreshNs!=0L && now-lastRefreshNs<refreshCooldownNs)return false;
   try{
    RefreshedUrls fresh=ref.refresh();
    lastRefreshNs=System.nanoTime();
    if(fresh!=null && fresh.urls.length>0){
     endpoint=fresh;
     activeUrlIdx=0;
     refreshCooldownNs=REFRESH_OK_COOLDOWN_NS;
     return true;
    }
    refreshCooldownNs=REFRESH_OK_COOLDOWN_NS;
    return false;
   }catch(Exception ignored){
    lastRefreshNs=System.nanoTime();
    refreshCooldownNs=REFRESH_FAIL_COOLDOWN_NS;
    return false;
   }
  }
 }
 private byte[] fetchAndCache(long start)throws IOException{
  try{
   byte[] data=null;
   int refreshesUsed=0;
   IOException lastErr=null;
   for(int round=0;round<3 && data==null;round++){
    RefreshedUrls ep=endpoint;
    int nodeCnt=ep.urls.length;
    if(nodeCnt<=0)throw new IOException("no audio url");
    int maxAttempts=round==0?Math.max(5,Math.min(8,nodeCnt*2+2)):Math.max(2,Math.min(4,nodeCnt+1));
    int baseIdx=Math.abs(activeUrlIdx)%nodeCnt;
    boolean sawAuthErr=false;
    for(int attempt=0;attempt<maxAttempts;attempt++){
     int idx=(baseIdx+attempt)%nodeCnt;
     try{
      data=fetch(ep,ep.urls[idx],start);
      if(idx!=activeUrlIdx)activeUrlIdx=idx; // lock onto healthy backup CDN immediately
      break;
     }catch(StreamChangedException e){
      throw e;
     }catch(IOException e){
      lastErr=e;
      if(closed)throw e;
      if(e instanceof HttpStatusException && isAuthOrExpired(((HttpStatusException)e).code)){
       sawAuthErr=true;
       // Once every node in this expired/403 URL batch has been tried, refresh/rotate immediately instead of burning backoff
       if(urlRefresher!=null && refreshesUsed<2 && attempt+1>=nodeCnt)break;
      }
      if(attempt==maxAttempts-1)break;
      long pauseMs;
      if(nodeCnt>1 && attempt<nodeCnt-1)pauseMs=120L;
      else{
       int step=nodeCnt>1?(attempt-(nodeCnt-1)):attempt;
       pauseMs=step<=0?250L:(step==1?600L:(step==2?1200L:(step==3?2000L:3000L)));
      }
      try{Thread.sleep(pauseMs);}catch(InterruptedException ie){Thread.currentThread().interrupt();throw e;}
     }
    }
    if(data==null && !closed && refreshesUsed<2 && urlRefresher!=null && (sawAuthErr || round==0)){
     boolean bypassCooldown=sawAuthErr && refreshesUsed>0;
     refreshesUsed++;
     if(tryRefreshUrls(ep,bypassCooldown))continue;
    }
    break;
   }
   if(data==null)throw lastErr!=null?lastErr:new IOException("audio read failed");
   boolean becameFull=false;
   synchronized(lock){
    if(closed)throw new IOException("source closed");
    if(data.length>0){
     cache.put(start,data);
     long len=length;
     if(!disableFullPreload && len>0 && len<=MAX_FULL_RAM_BYTES){
      long totalBlocks=(len+BLOCK-1)/BLOCK;
      if(cache.size()>=totalBlocks && !fullyCached){fullyCached=true;becameFull=true;}
     }
    }
   }
   if(becameFull)maybePersistToDisk();
   return data;
  }finally{synchronized(lock){pending.remove(start);}}
 }
 private void startRamPreload(long nextStart){
  if(preloadCooldownUntilNs!=0L && System.nanoTime()<preloadCooldownUntilNs)return;
  synchronized(lock){
   if(closed || fullyCached || fullRamStarted)return;
   long len=length;
   if(disableFullPreload){
    if(len>=0 && nextStart>=len)return;
    if(cache.containsKey(nextStart) || pending.containsKey(nextStart))return;
    fullRamStarted=true;
    try{
     ahead.execute(()->{
      try{block(nextStart);}catch(IOException ignored){preloadCooldownUntilNs=System.nanoTime()+PRELOAD_COOLDOWN_NS;}
      finally{synchronized(lock){fullRamStarted=false;}}
     });
    }catch(RejectedExecutionException ignored){fullRamStarted=false;}
    return;
   }
   if(len>0 && len<=MAX_FULL_RAM_BYTES){
    fullRamStarted=true;
    try{
     ahead.execute(()->{
      boolean failed=false;
      try{
       long totalLen=length;
       if(totalLen<=0 || totalLen>MAX_FULL_RAM_BYTES)return;
       for(long pos=0L;pos<totalLen && !closed;pos+=BLOCK){
        boolean have;
        synchronized(lock){have=cache.containsKey(pos);}
        if(have)continue;
        try{block(pos);}catch(IOException ignored){failed=true;break;}
        if(pos>=BLOCK*4L){try{Thread.sleep(12L);}catch(InterruptedException ie){break;}}
       }
       boolean becameFull=false;
       synchronized(lock){
        long totalBlocks=(totalLen+BLOCK-1)/BLOCK;
        if(!closed && cache.size()>=totalBlocks && !fullyCached){fullyCached=true;becameFull=true;}
       }
       if(becameFull)maybePersistToDisk();
      }finally{
       if(failed && !closed)preloadCooldownUntilNs=System.nanoTime()+PRELOAD_COOLDOWN_NS;
       synchronized(lock){if(!fullyCached)fullRamStarted=false;}
      }
     });
    }catch(RejectedExecutionException ignored){fullRamStarted=false;}
   }else{
    // Oversized stream (>48 MB): keep a 4 MB (16-block) lookahead reservoir inside the 12 MB sliding window
    if(len>=0 && nextStart>=len)return;
    long limit=len>0?Math.min(len,nextStart+(long)OVERSIZED_PREFETCH_BLOCKS*BLOCK):(nextStart+(long)OVERSIZED_PREFETCH_BLOCKS*BLOCK);
    long firstMissing=-1L;
    for(long p=nextStart;p<limit;p+=BLOCK){
     if(!cache.containsKey(p) && !pending.containsKey(p)){firstMissing=p;break;}
    }
    if(firstMissing<0L)return;
    final long startAt=firstMissing;
    fullRamStarted=true;
    try{
     ahead.execute(()->{
      boolean failed=false;
      try{
       long pos=startAt;
       while(!closed){
        long totalLen=length;
        long base=currentReadBlock+BLOCK;
        if(pos<base)pos=base;
        long maxAhead=base+(long)OVERSIZED_PREFETCH_BLOCKS*BLOCK;
        if(totalLen>0 && maxAhead>totalLen)maxAhead=totalLen;
        if(pos>=maxAhead)break;
        boolean have;
        synchronized(lock){have=cache.containsKey(pos);}
        if(!have){
         try{block(pos);}catch(IOException ignored){failed=true;break;}
         try{Thread.sleep(15L);}catch(InterruptedException ie){break;}
        }
        pos+=BLOCK;
       }
      }finally{
       if(failed && !closed)preloadCooldownUntilNs=System.nanoTime()+PRELOAD_COOLDOWN_NS;
       synchronized(lock){fullRamStarted=false;}
      }
     });
    }catch(RejectedExecutionException ignored){fullRamStarted=false;}
   }
  }
 }
 private static boolean hasSensitiveHeader(Map<String,String> headers){
  if(headers==null || headers.isEmpty())return false;
  for(String k:headers.keySet()){
   if("Authorization".equalsIgnoreCase(k) || "Cookie".equalsIgnoreCase(k))return true;
  }
  return false;
 }
 static boolean isGoogleVideoPlaybackUrl(String u){
  if(u==null)return false;
  String low=u.toLowerCase(Locale.ROOT);
  return low.contains(".googlevideo.com/videoplayback");
 }
 static long extractQueryLong(String u,String key){
  if(u==null || key==null)return -1L;
  int q=u.indexOf('?');
  if(q<0)return -1L;
  String pat=key+"=";
  int pos=q+1;
  while(pos<u.length()){
   int amp=u.indexOf('&',pos);
   int end=amp<0?u.length():amp;
   if(end-pos>pat.length() && u.regionMatches(pos,pat,0,pat.length())){
    try{return Long.parseLong(u.substring(pos+pat.length(),end));}catch(NumberFormatException ignored){return -1L;}
   }
   if(amp<0)break;
   pos=amp+1;
  }
  return -1L;
 }
 static String withQueryRange(String u,long start,long end){
  if(u==null)return "";
  int q=u.indexOf('?');
  if(q>=0){
   int pos=q+1;
   while(pos<u.length()){
    int amp=u.indexOf('&',pos);
    int segEnd=amp<0?u.length():amp;
    if(segEnd-pos>=6 && u.regionMatches(pos,"range=",0,6)){
     return u.substring(0,pos+6)+start+"-"+end+(amp<0?"":u.substring(amp));
    }
    if(amp<0)break;
    pos=amp+1;
   }
   return u+"&range="+start+"-"+end;
  }
  return u+"?range="+start+"-"+end;
 }
 private byte[] fetch(RefreshedUrls ep,String targetUrl,long start)throws IOException{
  String curUrl=targetUrl;
  java.net.URI origUri=null;
  try{origUri=java.net.URI.create(targetUrl);}catch(Exception ignored){}
  boolean sensitive=hasSensitiveHeader(ep.headers);
  for(int hop=0;hop<6;hop++){
   java.net.URI curUri=null;
   try{curUri=java.net.URI.create(curUrl);}catch(Exception ignored){}
   boolean sameOrg=(origUri!=null && curUri!=null && WebDavClient.sameOrigin(origUri,curUri));
   boolean gvs=isGoogleVideoPlaybackUrl(curUrl);
   long gvsClen=gvs?extractQueryLong(curUrl,"clen"):-1L;
   if(gvsClen>0){
    long prev=length;
    if(prev>0 && gvsClen!=prev)throw new StreamChangedException("audio stream length changed "+prev+"->"+gvsClen);
    length=gvsClen;
   }
   long knownTotal=length>0?length:gvsClen;
   long reqEnd=knownTotal>0?Math.min(knownTotal-1L,start+BLOCK-1L):(start+BLOCK-1L);
   if(knownTotal>0 && start>=knownTotal)return new byte[0];
   // googlevideo.com natively expects bounded &range=start-end query params (returns HTTP 200 slice without 4xx Range-header rejection)
   boolean useQueryRange=gvs && reqEnd>=start;
   String reqUrl=useQueryRange?withQueryRange(curUrl,start,reqEnd):curUrl;
   HttpURLConnection c=(HttpURLConnection)new URL(reqUrl).openConnection();
   synchronized(lock){if(closed){c.disconnect();throw new IOException("source closed");}connections.add(c);}
   boolean cleanReuse=false;
   try{
    c.setInstanceFollowRedirects(false);
    c.setConnectTimeout(8000);c.setReadTimeout(12000);
    for(Map.Entry<String,String> h:ep.headers.entrySet()){
     String k=h.getKey();
     if(!sameOrg && ("Authorization".equalsIgnoreCase(k) || "Cookie".equalsIgnoreCase(k)))continue;
     c.setRequestProperty(k,h.getValue());
    }
    if(!useQueryRange)c.setRequestProperty("Range","bytes="+start+"-"+(start+BLOCK-1));
    c.setRequestProperty("Accept-Encoding","identity");
    c.setRequestProperty("Connection","keep-alive");
    int code=c.getResponseCode();
    if(code==301 || code==302 || code==303 || code==307 || code==308){
     String loc=c.getHeaderField("Location");
     try(InputStream es=c.getInputStream()){}catch(IOException ignored){}
     cleanReuse=true;
     if(loc==null || loc.trim().isEmpty())throw new HttpStatusException(code);
     URL next=new URL(new URL(reqUrl),loc.trim());
     String nextProto=next.getProtocol()==null?"":next.getProtocol().toLowerCase(Locale.ROOT);
     if(!"http".equals(nextProto) && !"https".equals(nextProto))throw new IOException("unsupported redirect protocol: "+nextProto);
     if(sensitive && origUri!=null && "https".equalsIgnoreCase(origUri.getScheme()) && "http".equals(nextProto) && sameOrg){
      throw new IOException("blocked https->http redirect downgrade");
     }
     curUrl=next.toString();
     continue;
    }
    String range=c.getHeaderField("Content-Range");
    long respLen=-1L;
    if(range!=null){int slash=range.lastIndexOf('/');if(slash>=0)try{respLen=Long.parseLong(range.substring(slash+1));}catch(NumberFormatException ignored){}}
    else if(code==200 && !useQueryRange)respLen=c.getContentLengthLong();
    if(respLen>0){
     long prev=length;
     if(prev>0 && respLen!=prev)throw new StreamChangedException("audio stream length changed "+prev+"->"+respLen);
     length=respLen;
    }
    if(code==416){cleanReuse=true;return new byte[0];}
    if(code!=206 && !(code==200 && (start==0 || useQueryRange)))throw new HttpStatusException(code);
    if(code==206 && (range==null || !range.startsWith("bytes "+start+"-")))throw new IOException("audio range offset mismatch");
    ByteArrayOutputStream out=new ByteArrayOutputStream(BLOCK);
    boolean hitEof=false;
    try(InputStream in=c.getInputStream()){
     byte[] buf=new byte[16384];int n;
     while(out.size()<BLOCK && !closed){
      n=in.read(buf,0,Math.min(buf.length,BLOCK-out.size()));
      if(n==-1){hitEof=true;break;}
      out.write(buf,0,n);
     }
     // Drain trailing EOF if bounded range/slice already delivered exact bytes so HttpURLConnection returns socket to Keep-Alive pool!
     if(!closed && !hitEof && (code==206 || useQueryRange)){
      if(in.read()==-1)hitEof=true;
     }
    }
    if(closed)throw new IOException("source closed");
    byte[] data=out.toByteArray();
    long expected=length<0?-1:Math.min(BLOCK,Math.max(0,length-start));
    if(expected>=0 && data.length<expected)throw new EOFException("incomplete audio block");
    cleanReuse=hitEof || (expected>=0 && data.length==expected && (code==206 || useQueryRange));
    return data;
   }finally{
    if(!cleanReuse || closed)c.disconnect();
    synchronized(lock){connections.remove(c);}
   }
  }
  throw new IOException("too many audio redirects");
 }
 public void close(){
  ArrayList<HttpURLConnection> active;
  synchronized(lock){
   if(closed)return;closed=true;
   active=new ArrayList<>(connections);
   for(FutureTask<byte[]> task:pending.values())task.cancel(true);
   pending.clear();cache.clear();
  }
  ahead.shutdownNow();
  for(HttpURLConnection c:active)c.disconnect();
 }
}
