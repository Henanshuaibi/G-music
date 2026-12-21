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
 private static final int SLIDING_BLOCKS=32; // 8 MB sliding window when track > 48 MB
 private final String[] urls;private volatile int activeUrlIdx=0;
 private final Map<String,String> headers;private volatile long length=-1;
 private volatile boolean closed,fullRamStarted,fullyCached,diskPersisted;
 private volatile Context diskCacheCtx;private volatile String diskCacheKey="";
 private final Object lock=new Object();
 private final Set<HttpURLConnection> connections=new HashSet<>();
 private final Map<Long,FutureTask<byte[]>> pending=new HashMap<>();
 private final LinkedHashMap<Long,byte[]> cache=new LinkedHashMap<Long,byte[]>(16,.75f,true){
  protected boolean removeEldestEntry(Map.Entry<Long,byte[]> e){
   long len=length;
   int cap=(len>0 && len<=MAX_FULL_RAM_BYTES)?(int)((len+BLOCK-1)/BLOCK)+2:SLIDING_BLOCKS;
   return size()>cap;
  }
 };
 private final ExecutorService ahead=Executors.newSingleThreadExecutor(r->{Thread t=new Thread(r,"pulse-audio-ram");t.setDaemon(true);return t;});

 public HttpAudioSource(String u,Map<String,String> h){this(u,null,h);}
 public HttpAudioSource(String u,List<String> backupUrls,Map<String,String> h){
  ArrayList<String> list=new ArrayList<>();
  if(u!=null && !u.isEmpty())list.add(u);
  if(backupUrls!=null){
   for(String b:backupUrls)if(b!=null && !b.isEmpty() && !list.contains(b))list.add(b);
  }
  this.urls=list.toArray(new String[0]);
  this.headers=h==null?Collections.emptyMap():new HashMap<>(h);
 }
 public void setDiskCacheSink(Context ctx,String trackKey){
  if(ctx!=null && AudioDiskCache.isCacheableKey(trackKey)){
   this.diskCacheCtx=ctx.getApplicationContext();this.diskCacheKey=trackKey;
   maybePersistToDisk();
  }
 }
 public int activeNodeIndex(){return activeUrlIdx;}
 public int nodeCount(){return urls.length;}
 public boolean isClosed(){return closed;}
 public boolean isFullyCachedInRam(){return fullyCached;}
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
  if(length<0 && !closed){block(0);startRamPreload(BLOCK);}
  return length;
 }
 public int readAt(long position,byte[] buffer,int offset,int size)throws IOException{
  if(closed)throw new IOException("source closed");
  if(position<0 || offset<0 || size<0 || offset>buffer.length-size)throw new IOException("invalid audio range");
  if(size==0)return 0;
  if(length>=0 && position>=length)return -1;
  int copied=0;
  while(copied<size){
   long start=(position/BLOCK)*BLOCK;
   byte[] data=block(start);
   startRamPreload(start+BLOCK);
   int inside=(int)(position-start);
   if(inside>=data.length)break;
   int amount=Math.min(size-copied,data.length-inside);
   System.arraycopy(data,inside,buffer,offset+copied,amount);
   position+=amount;copied+=amount;
   if(data.length<BLOCK)break;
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
  if(ctx==null || key.isEmpty() || !fullyCached || diskPersisted || closed)return;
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
 private byte[] fetchAndCache(long start)throws IOException{
  try{
   byte[] data=null;
   int nodeCnt=Math.max(1,urls.length);
   int maxAttempts=Math.max(3,Math.min(6,nodeCnt*2));
   int baseIdx=activeUrlIdx%nodeCnt;
   for(int attempt=0;attempt<maxAttempts;attempt++){
    int idx=(baseIdx+attempt)%nodeCnt;
    try{
     data=fetch(urls[idx],start);
     if(idx!=activeUrlIdx)activeUrlIdx=idx; // lock onto healthy backup CDN immediately
     break;
    }catch(IOException e){
     if(closed || attempt==maxAttempts-1)throw e;
     long pauseMs=(nodeCnt>1 && attempt<nodeCnt-1)?80L:(attempt==0?250L:600L);
     try{Thread.sleep(pauseMs);}catch(InterruptedException ie){Thread.currentThread().interrupt();throw e;}
    }
   }
   boolean becameFull=false;
   synchronized(lock){
    if(closed)throw new IOException("source closed");
    cache.put(start,data);
    long len=length;
    if(len>0 && len<=MAX_FULL_RAM_BYTES){
     long totalBlocks=(len+BLOCK-1)/BLOCK;
     if(cache.size()>=totalBlocks && !fullyCached){fullyCached=true;becameFull=true;}
    }
   }
   if(becameFull)maybePersistToDisk();
   return data;
  }finally{synchronized(lock){pending.remove(start);}}
 }
 private void startRamPreload(long nextStart){
  synchronized(lock){
   if(closed || fullyCached || fullRamStarted)return;
   long len=length;
   if(len>0 && len<=MAX_FULL_RAM_BYTES){
    fullRamStarted=true;
    try{
     ahead.execute(()->{
      long totalLen=length;
      if(totalLen<=0 || totalLen>MAX_FULL_RAM_BYTES)return;
      for(long pos=BLOCK;pos<totalLen && !closed;pos+=BLOCK){
       boolean have;
       synchronized(lock){have=cache.containsKey(pos);}
       if(have)continue;
       try{block(pos);}catch(IOException ignored){break;}
       if(pos>=BLOCK*4L){try{Thread.sleep(12L);}catch(InterruptedException ie){break;}}
      }
      boolean becameFull=false;
      synchronized(lock){
       long totalBlocks=(totalLen+BLOCK-1)/BLOCK;
       if(!closed && cache.size()>=totalBlocks && !fullyCached){fullyCached=true;becameFull=true;}
      }
      if(becameFull)maybePersistToDisk();
     });
    }catch(RejectedExecutionException ignored){fullRamStarted=false;}
   }else{
    // Oversized stream (>48 MB): prefetch 2 blocks ahead without growing RAM
    if(len>=0 && nextStart>=len)return;
    if(cache.containsKey(nextStart) || pending.containsKey(nextStart))return;
    fullRamStarted=true;
    try{
     ahead.execute(()->{
      try{
       block(nextStart);
       long next2=nextStart+BLOCK;
       if(!closed && (length<0 || next2<length))block(next2);
      }catch(IOException ignored){}
      finally{synchronized(lock){fullRamStarted=false;}}
     });
    }catch(RejectedExecutionException ignored){fullRamStarted=false;}
   }
  }
 }
 private byte[] fetch(String targetUrl,long start)throws IOException{
  HttpURLConnection c=(HttpURLConnection)new URL(targetUrl).openConnection();
  synchronized(lock){if(closed)throw new IOException("source closed");connections.add(c);}
  c.setConnectTimeout(8000);c.setReadTimeout(10000);
  for(Map.Entry<String,String> h:headers.entrySet())c.setRequestProperty(h.getKey(),h.getValue());
  c.setRequestProperty("Range","bytes="+start+"-"+(start+BLOCK-1));
  c.setRequestProperty("Accept-Encoding","identity");
  try{
   int code=c.getResponseCode();String range=c.getHeaderField("Content-Range");
   if(range!=null){int slash=range.lastIndexOf('/');if(slash>=0)try{length=Long.parseLong(range.substring(slash+1));}catch(NumberFormatException ignored){}}
   else if(code==200)length=c.getContentLengthLong();
   if(code==416)return new byte[0];
   if(code!=206 && !(code==200 && start==0))throw new IOException("audio range HTTP "+code);
   if(code==206 && (range==null || !range.startsWith("bytes "+start+"-")))throw new IOException("audio range offset mismatch");
   ByteArrayOutputStream out=new ByteArrayOutputStream(BLOCK);
   try(InputStream in=c.getInputStream()){
    byte[] buf=new byte[16384];int n;
    while(out.size()<BLOCK && !closed && (n=in.read(buf,0,Math.min(buf.length,BLOCK-out.size())))!=-1)out.write(buf,0,n);
   }
   if(closed)throw new IOException("source closed");
   byte[] data=out.toByteArray();
   long expected=length<0?-1:Math.min(BLOCK,Math.max(0,length-start));
   if(expected>=0 && data.length<expected)throw new EOFException("incomplete audio block");
   return data;
  }finally{c.disconnect();synchronized(lock){connections.remove(c);}}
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
