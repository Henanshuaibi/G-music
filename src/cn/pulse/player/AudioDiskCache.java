package cn.pulse.player;
import android.content.Context;
import java.io.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;

/**
 * Bounded LRU Offline Disk Audio Cache (v1.10):
 * - Zero extra data usage: persists tracks directly from HttpAudioSource's already-buffered RAM blocks once 100% complete;
 * - Strict atomic writes (.tmp -> .aud) and LRU eviction keep disk usage strictly under the user-chosen cap (default 256 MB);
 * - Instant 0-data offline playback (and 0ms True Gapless splice) on subways, flights, or expired streaming links.
 */
public final class AudioDiskCache {
 public static final int[] LIMIT_MB_OPTIONS={0,128,256,512};
 public static final String[] LIMIT_LABELS={
  "关闭离线磁盘缓存（仅内存预载）",
  "128 MB（轻量省空间）",
  "256 MB（推荐 · 约 25–40 首无损/高码率）",
  "512 MB（重度听歌常备）"
 };
 private static final long MAX_SINGLE_BYTES=48L*1024L*1024L;
 private static final long MIN_VALID_BYTES=4096L;
 private static final Object IO_LOCK=new Object();
 private static final Set<String> pinnedFiles=Collections.newSetFromMap(new ConcurrentHashMap<>());
 private static volatile String lastActiveFile="";
 private static final ExecutorService writer=new ThreadPoolExecutor(
  1,1,0L,TimeUnit.MILLISECONDS,new ArrayBlockingQueue<>(1),
  r->{Thread t=new Thread(r,"pulse-disk-cache");t.setDaemon(true);return t;},
  new ThreadPoolExecutor.DiscardOldestPolicy()
 );

 private AudioDiskCache(){}

 public static void pinKey(String key){
  if(isCacheableKey(key))pinnedFiles.add(hashKey(key)+".aud");
 }
 public static void unpinKey(String key){
  if(isCacheableKey(key))pinnedFiles.remove(hashKey(key)+".aud");
 }

 public static int limitMb(Context c){
  if(c==null)return 256;
  int v=c.getSharedPreferences("playback",0).getInt("diskCacheMaxMb",256);
  return Math.max(0,Math.min(1024,v));
 }
 public static void setLimitMb(Context c,int mb){
  if(c==null)return;
  int clamped=Math.max(0,Math.min(1024,mb));
  c.getSharedPreferences("playback",0).edit().putInt("diskCacheMaxMb",clamped).apply();
  final File dir=cacheDir(c);
  writer.execute(()->{
   synchronized(IO_LOCK){
    if(clamped<=0)clearDir(dir);
    else evictToLimit(dir,clamped*1024L*1024L);
   }
  });
 }

 /** Only cache unambiguous single-track online keys (never unexpanded multi-part Bilibili collections or local files). */
 public static boolean isCacheableKey(String key){
  if(key==null || key.isEmpty())return false;
  if(key.startsWith("yt:") || key.startsWith("auto:") || key.startsWith("https://"))return true;
  return key.startsWith("bili:") && key.contains("?cid=");
 }

 static File cacheDir(Context c){return new File(c.getCacheDir(),"audio_cache");}

 static String hashKey(String key){
  try{
   byte[] dig=MessageDigest.getInstance("SHA-256").digest(key.getBytes("UTF-8"));
   StringBuilder sb=new StringBuilder(32);
   for(int i=0;i<16;i++)sb.append(String.format(Locale.US,"%02x",dig[i]&0xff));
   return sb.toString();
  }catch(Exception e){
   return Integer.toHexString(key.hashCode());
  }
 }

 public static File get(Context c,String key){
  if(c==null || !isCacheableKey(key) || limitMb(c)<=0)return null;
  return getFromDir(cacheDir(c),key);
 }

 static File getFromDir(File dir,String key){
  if(dir==null || !isCacheableKey(key))return null;
  synchronized(IO_LOCK){
   String name=hashKey(key)+".aud";
   File f=new File(dir,name);
   if(!f.isFile() || f.length()<MIN_VALID_BYTES)return null;
   f.setLastModified(System.currentTimeMillis());
   lastActiveFile=name;
   return f;
  }
 }

 public static boolean isCacheFile(Context c,String path){
  if(c==null || path==null || path.isEmpty())return false;
  try{return path.startsWith(cacheDir(c).getAbsolutePath()+File.separator);}catch(Exception e){return false;}
 }

 public static void remove(Context c,String key){
  if(c==null || key==null || key.isEmpty())return;
  final File dir=cacheDir(c);
  synchronized(IO_LOCK){
   String name=hashKey(key)+".aud";
   pinnedFiles.remove(name);
   File f=new File(dir,name);
   if(f.exists())f.delete();
  }
 }

 public static void clearAll(Context c){
  if(c==null)return;
  synchronized(IO_LOCK){pinnedFiles.clear();lastActiveFile="";clearDir(cacheDir(c));}
 }

 static void clearDir(File dir){
  if(dir==null || !dir.isDirectory())return;
  File[] files=dir.listFiles();
  if(files!=null)for(File f:files)f.delete();
 }

 public static long usedBytes(Context c){
  if(c==null)return 0L;
  return dirBytes(cacheDir(c));
 }

 public static int cachedCount(Context c){
  if(c==null)return 0;
  synchronized(IO_LOCK){
   File[] files=cacheDir(c).listFiles();
   if(files==null)return 0;
   int n=0;
   for(File f:files)if(f.isFile() && f.getName().endsWith(".aud"))n++;
   return n;
  }
 }

 public static String summary(Context c){
  int mb=limitMb(c);
  if(mb<=0)return "自动离线缓存：已关闭（仅内存预载）";
  long bytes=usedBytes(c);
  int cnt=cachedCount(c);
  return String.format(Locale.US,"自动离线缓存：%d MB 上限（已用 %.1f MB · %d 首）",mb,bytes/(1024.0*1024.0),cnt);
 }

 static long dirBytes(File dir){
  synchronized(IO_LOCK){
   if(dir==null || !dir.isDirectory())return 0L;
   File[] files=dir.listFiles();
   if(files==null)return 0L;
   long total=0L;
   for(File f:files)if(f.isFile() && f.getName().endsWith(".aud"))total+=f.length();
   return total;
  }
 }

 /** Asynchronously writes already-downloaded RAM blocks to the bounded LRU disk cache with zero extra network traffic. */
 static void putFromRamAsync(Context c,String key,long totalLen,int blockSize,Map<Long,byte[]> blocks){
  if(c==null || !isCacheableKey(key) || blocks==null || blocks.isEmpty())return;
  int limMb=limitMb(c);
  if(limMb<=0)return;
  final long maxBytes=limMb*1024L*1024L;
  if(totalLen<MIN_VALID_BYTES || totalLen>MAX_SINGLE_BYTES || totalLen>maxBytes)return;
  final File dir=cacheDir(c);
  try{
   writer.execute(()->putFromBlocks(dir,key,totalLen,blockSize,blocks,maxBytes));
  }catch(RejectedExecutionException ignored){}
 }

 static boolean putFromBlocks(File dir,String key,long totalLen,int blockSize,Map<Long,byte[]> blocks,long maxBytes){
  if(dir==null || !isCacheableKey(key) || maxBytes<=0 || totalLen<MIN_VALID_BYTES || totalLen>maxBytes || totalLen>MAX_SINGLE_BYTES)return false;
  if(blocks==null || blockSize<=0)return false;
  // Verify every byte block is present before touching disk so partial/corrupted files can NEVER be committed
  long verified=0L;
  for(long pos=0L;pos<totalLen;pos+=blockSize){
   byte[] b=blocks.get(pos);
   if(b==null)return false;
   long expect=Math.min(blockSize,totalLen-pos);
   if(b.length<expect)return false;
   verified+=expect;
  }
  if(verified!=totalLen)return false;
  String h=hashKey(key);
  String dstName=h+".aud";
  File dst=new File(dir,dstName);
  synchronized(IO_LOCK){
   if(!dir.exists() && !dir.mkdirs())return false;
   if(dst.isFile() && dst.length()==totalLen){dst.setLastModified(System.currentTimeMillis());return true;}
  }
  // Write and fsync the temp file OUTSIDE IO_LOCK so the UI thread never stalls behind a 48 MB flush.
  File tmp=new File(dir,h+"."+System.nanoTime()+".tmp");
  try(FileOutputStream fos=new FileOutputStream(tmp)){
   for(long pos=0L;pos<totalLen;pos+=blockSize){
    byte[] b=blocks.get(pos);
    int writeLen=(int)Math.min(blockSize,totalLen-pos);
    fos.write(b,0,writeLen);
   }
   fos.getFD().sync();
  }catch(IOException e){
   tmp.delete();return false;
  }
  synchronized(IO_LOCK){
   if(!tmp.renameTo(dst)){tmp.delete();return false;}
   dst.setLastModified(System.currentTimeMillis());
   evictToLimit(dir,maxBytes,dstName);
   return true;
  }
 }

 static void evictToLimit(File dir,long maxBytes){evictToLimit(dir,maxBytes,"");}
 static void evictToLimit(File dir,long maxBytes,String justCommittedName){
  if(dir==null || !dir.isDirectory())return;
  File[] all=dir.listFiles();
  if(all==null || all.length==0)return;
  ArrayList<File> auds=new ArrayList<>();
  long total=0L;
  long now=System.currentTimeMillis();
  for(File f:all){
   if(!f.isFile())continue;
   if(f.getName().endsWith(".tmp")){
    if(now-f.lastModified()>60_000L)f.delete();
    continue;
   }
   if(f.getName().endsWith(".aud")){auds.add(f);total+=f.length();}
  }
  if(total<=maxBytes)return;
  Collections.sort(auds,(a,b)->Long.compare(a.lastModified(),b.lastModified()));
  String active=lastActiveFile;
  for(File f:auds){
   if(total<=maxBytes)break;
   String n=f.getName();
   if(n.equals(justCommittedName) || n.equals(active) || pinnedFiles.contains(n))continue;
   long len=f.length();
   if(f.delete())total-=len;
  }
 }
}
