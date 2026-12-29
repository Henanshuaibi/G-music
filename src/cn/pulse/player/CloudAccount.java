package cn.pulse.player;
import android.content.*;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.zip.*;
import javax.crypto.*;
import javax.crypto.spec.*;
import org.json.*;

/**
 * 多端加密云账号同步与好友/情侣传歌暗号系统：
 * 1. 零配置云账号：基于账号+密码客户端派生不可逆槽位 ID，全程 PBKDF2 + GZIP + AES-256-GCM 端到端认证加密；
 * 2. LWW-CRDT 双向同步：记录每首喜欢/取消喜欢与歌单删除时间戳，手机与平板双向增删零冲突合并，不会“诈尸”或丢歌；
 * 3. 可选自定义 WebDAV 私家云（支持坚果云 / Nextcloud 等）；
 * 4. 传歌暗号：一键将「我的喜欢」或任意歌单加密生成暗号，另一台设备输入暗号即可收歌播放。
 */
public final class CloudAccount {
 private static final String PREFS="cloud_account";
 private static final String MAGIC="GMENC1.";
 private static final String LOCAL_ENC_PREFIX="ks1:";
 private static final String KEYSTORE_ALIAS="gmusic_cred_v1";
 private static final String TEXTDB_GET="https://textdb.online/";
 private static final String TEXTDB_POST="https://api.textdb.online/update/";

 private CloudAccount(){}

 public static final class Snapshot {
  public final ArrayList<PlayerService.Track> favoritesOldestFirst;
  public final Map<String,Long> favOps;
  public final ArrayList<PlaylistStore.Playlist> playlists;
  public final Map<String,Long> playlistDeleted;
  public final Map<String,Long> playlistTrackOps;
  public final int playbackMode;
  public final VisualSettings visuals;
  public final ListeningStats.Data listeningStats;
  public Snapshot(List<PlayerService.Track> favs,Map<String,Long> fOps,List<PlaylistStore.Playlist> pls,Map<String,Long> plDel,int mode,VisualSettings vis){
   this(favs,fOps,pls,plDel,Collections.emptyMap(),mode,vis,null);
  }
  public Snapshot(List<PlayerService.Track> favs,Map<String,Long> fOps,List<PlaylistStore.Playlist> pls,Map<String,Long> plDel,Map<String,Long> plTrackOps,int mode,VisualSettings vis){
   this(favs,fOps,pls,plDel,plTrackOps,mode,vis,null);
  }
  public Snapshot(List<PlayerService.Track> favs,Map<String,Long> fOps,List<PlaylistStore.Playlist> pls,Map<String,Long> plDel,Map<String,Long> plTrackOps,int mode,VisualSettings vis,ListeningStats.Data stats){
   this.favoritesOldestFirst=new ArrayList<>(favs);
   this.favOps=new HashMap<>(fOps);
   this.playlists=new ArrayList<>(pls);
   this.playlistDeleted=new HashMap<>(plDel);
   this.playlistTrackOps=plTrackOps==null?new HashMap<>():new HashMap<>(plTrackOps);
   this.playbackMode=mode;
   this.visuals=vis;
   this.listeningStats=stats;
  }
 }

 public static final class SyncResult {
  public final Snapshot merged;
  public final int favCount,playlistCount;
  public final boolean createdNew;
  SyncResult(Snapshot merged,int favCount,int playlistCount,boolean createdNew){
   this.merged=merged;this.favCount=favCount;this.playlistCount=playlistCount;this.createdNew=createdNew;
  }
 }

 public static final class ShareBundle {
  public final String title;
  public final ArrayList<PlayerService.Track> tracks;
  ShareBundle(String title,ArrayList<PlayerService.Track> tracks){this.title=title;this.tracks=tracks;}
 }

 public static boolean isLoggedIn(Context c){
  if(c==null)return false;
  return !username(c).isEmpty() && !password(c).isEmpty();
 }
 public static String username(Context c){return c==null?"":c.getSharedPreferences(PREFS,0).getString("user","").trim();}
 public static String password(Context c){return readLocalSecret(c,"pass");}
 public static String webdavUrl(Context c){return c==null?"":c.getSharedPreferences(PREFS,0).getString("webdavUrl","").trim();}
 public static String webdavUser(Context c){return c==null?"":c.getSharedPreferences(PREFS,0).getString("webdavUser","").trim();}
 public static String webdavPass(Context c){return readLocalSecret(c,"webdavPass");}
 public static long lastSyncMs(Context c){return c==null?0L:c.getSharedPreferences(PREFS,0).getLong("lastSyncMs",0L);}

 public static void saveCredentials(Context c,String user,String pass,String davUrl,String davUser,String davPass){
  String u=user==null?"":user.trim();
  if(u.length()<2 || u.length()>40)throw new IllegalArgumentException("账号名称需为 2～40 个字符");
  if(pass==null || pass.length()<4)throw new IllegalArgumentException("密码至少需要 4 位");
  String encPass=encryptLocalSecretStrict(pass);
  String encDavPass=(davPass==null || davPass.isEmpty())?"":encryptLocalSecretStrict(davPass);
  c.getSharedPreferences(PREFS,0).edit()
   .putString("user",u).putString("pass",encPass)
   .putString("webdavUrl",davUrl==null?"":davUrl.trim())
   .putString("webdavUser",davUser==null?"":davUser.trim())
   .putString("webdavPass",encDavPass)
   .apply();
 }

 public static void logout(Context c){
  if(c==null)return;
  c.getSharedPreferences(PREFS,0).edit().remove("user").remove("pass").putLong("lastSyncMs",0L).putString("lastSummary","未登录").apply();
 }

 private static String readLocalSecret(Context c,String key){
  if(c==null)return "";
  SharedPreferences p=c.getSharedPreferences(PREFS,0);
  String raw=p.getString(key,"");
  if(raw==null || raw.isEmpty())return "";
  if(raw.startsWith(LOCAL_ENC_PREFIX))return decryptLocalSecret(raw);
  // Transparently migrate legacy plaintext credential into Android Keystore ciphertext when available.
  String migrated=encryptLocalSecret(raw);
  if(migrated.startsWith(LOCAL_ENC_PREFIX))p.edit().putString(key,migrated).apply();
  return raw;
 }

 private static SecretKey getOrCreateLocalKey()throws Exception{
  KeyStore ks=KeyStore.getInstance("AndroidKeyStore");
  ks.load(null);
  if(ks.containsAlias(KEYSTORE_ALIAS)){
   Key k=ks.getKey(KEYSTORE_ALIAS,null);
   if(k instanceof SecretKey)return (SecretKey)k;
  }
  KeyGenerator kg=KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore");
  kg.init(new KeyGenParameterSpec.Builder(KEYSTORE_ALIAS,KeyProperties.PURPOSE_ENCRYPT|KeyProperties.PURPOSE_DECRYPT)
   .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
   .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
   .setKeySize(256)
   .build());
  return kg.generateKey();
 }

 static String encryptLocalSecretStrict(String plain){
  if(plain==null || plain.isEmpty())return "";
  try{
   return encryptLocalWithKey(getOrCreateLocalKey(),plain);
  }catch(Throwable t){
   throw new IllegalArgumentException("设备安全密钥库暂不可用，为保护账号安全未明文保存，请重试或重启设备");
  }
 }

 static String encryptLocalSecret(String plain){
  if(plain==null || plain.isEmpty())return "";
  try{
   return encryptLocalWithKey(getOrCreateLocalKey(),plain);
  }catch(Throwable ignored){
   return plain;
  }
 }

 static String decryptLocalSecret(String stored){
  if(stored==null || stored.isEmpty())return "";
  if(!stored.startsWith(LOCAL_ENC_PREFIX))return stored;
  try{
   return decryptLocalWithKey(getOrCreateLocalKey(),stored);
  }catch(Throwable ignored){
   return "";
  }
 }

 static String encryptLocalWithKey(SecretKey key,String plain)throws Exception{
  Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
  cipher.init(Cipher.ENCRYPT_MODE,key);
  byte[] iv=cipher.getIV();
  byte[] ct=cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8));
  byte[] blob=new byte[1+iv.length+ct.length];
  blob[0]=(byte)iv.length;
  System.arraycopy(iv,0,blob,1,iv.length);
  System.arraycopy(ct,0,blob,1+iv.length,ct.length);
  return LOCAL_ENC_PREFIX+Base64.encodeToString(blob,Base64.NO_WRAP);
 }

 static String decryptLocalWithKey(SecretKey key,String stored)throws Exception{
  if(stored==null || !stored.startsWith(LOCAL_ENC_PREFIX))return stored==null?"":stored;
  byte[] blob=Base64.decode(stored.substring(LOCAL_ENC_PREFIX.length()),Base64.NO_WRAP);
  if(blob.length<14)throw new GeneralSecurityException("truncated credential");
  int ivLen=blob[0]&0xff;
  if(ivLen<12 || 1+ivLen>=blob.length)throw new GeneralSecurityException("bad iv");
  Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
  cipher.init(Cipher.DECRYPT_MODE,key,new GCMParameterSpec(128,blob,1,ivLen));
  byte[] pt=cipher.doFinal(blob,1+ivLen,blob.length-1-ivLen);
  return new String(pt,StandardCharsets.UTF_8);
 }

 public static String statusSummary(Context c){
  if(!isLoggedIn(c))return "未登录（登录同一账号即可在手机与平板间自动同步「我的喜欢」与「歌单」）";
  SharedPreferences p=c.getSharedPreferences(PREFS,0);
  long ts=p.getLong("lastSyncMs",0L);
  String sum=p.getString("lastSummary","");
  String timeStr=ts<=0?"尚未同步":new SimpleDateFormat("MM-dd HH:mm",Locale.ROOT).format(new Date(ts));
  String backend=webdavUrl(c).isEmpty()?"内置加密云":"自定义 WebDAV";
  return "当前账号："+username(c)+"（"+backend+"）\n上次同步："+timeStr+(sum.isEmpty()?"":" · "+sum);
 }

 public static void recordFavoriteOp(Context c,String url,boolean liked,long nowMs){
  if(c==null || url==null || url.isEmpty())return;
  long stamp=Math.max(2L,nowMs);
  SharedPreferences p=c.getSharedPreferences(PREFS,0);
  Map<String,Long> ops=readLongMap(p.getString("favOps","{}"));
  ops.put(url,liked?stamp:-stamp);
  pruneTombstones(ops,2500,true);
  p.edit().putString("favOps",writeLongMap(ops).toString()).apply();
 }

 public static void recordFavoriteOpsBatch(Context c,List<PlayerService.Track> tracks,long nowMs){
  if(c==null || tracks==null || tracks.isEmpty())return;
  long stamp=Math.max(2L,nowMs);
  SharedPreferences p=c.getSharedPreferences(PREFS,0);
  Map<String,Long> ops=readLongMap(p.getString("favOps","{}"));
  for(PlayerService.Track t:tracks){
   if(t!=null && t.url!=null && !t.url.isEmpty())ops.put(t.url,stamp);
  }
  pruneTombstones(ops,2500,true);
  p.edit().putString("favOps",writeLongMap(ops).toString()).apply();
 }

 public static void recordPlaylistDeleted(Context c,String id,long nowMs){
  if(c==null || id==null || id.isEmpty())return;
  SharedPreferences p=c.getSharedPreferences(PREFS,0);
  Map<String,Long> del=readLongMap(p.getString("plDel","{}"));
  del.put(id,Math.max(2L,nowMs));
  pruneTombstones(del,300,false);
  p.edit().putString("plDel",writeLongMap(del).toString()).apply();
 }

 static String playlistTrackKey(String playlistId,String trackUrl){
  return playlistId+"\n"+trackUrl;
 }

 public static void recordPlaylistTrackOp(Context c,String playlistId,String trackUrl,boolean present,long nowMs){
  if(c==null || playlistId==null || playlistId.isEmpty() || trackUrl==null || trackUrl.isEmpty())return;
  long stamp=Math.max(2L,nowMs);
  SharedPreferences p=c.getSharedPreferences(PREFS,0);
  Map<String,Long> ops=readLongMap(p.getString("plTrackOps","{}"));
  ops.put(playlistTrackKey(playlistId,trackUrl),present?stamp:-stamp);
  pruneTombstones(ops,4000,true);
  p.edit().putString("plTrackOps",writeLongMap(ops).toString()).apply();
 }

 public static void recordPlaylistTrackOpsBatch(Context c,String playlistId,List<PlayerService.Track> tracks,long nowMs){
  if(c==null || playlistId==null || playlistId.isEmpty() || tracks==null || tracks.isEmpty())return;
  long stamp=Math.max(2L,nowMs);
  SharedPreferences p=c.getSharedPreferences(PREFS,0);
  Map<String,Long> ops=readLongMap(p.getString("plTrackOps","{}"));
  for(PlayerService.Track t:tracks){
   if(t!=null && t.url!=null && !t.url.isEmpty())ops.put(playlistTrackKey(playlistId,t.url),stamp);
  }
  pruneTombstones(ops,4000,true);
  p.edit().putString("plTrackOps",writeLongMap(ops).toString()).apply();
 }

 public static Map<String,Long> loadFavOps(Context c){
  return c==null?new HashMap<>():readLongMap(c.getSharedPreferences(PREFS,0).getString("favOps","{}"));
 }
 public static Map<String,Long> loadPlaylistDeleted(Context c){
  return c==null?new HashMap<>():readLongMap(c.getSharedPreferences(PREFS,0).getString("plDel","{}"));
 }
 public static Map<String,Long> loadPlaylistTrackOps(Context c){
  return c==null?new HashMap<>():readLongMap(c.getSharedPreferences(PREFS,0).getString("plTrackOps","{}"));
 }
 public static void saveSyncState(Context c,Map<String,Long> favOps,Map<String,Long> plDel,long syncMs,String summary){
  saveSyncState(c,favOps,plDel,null,syncMs,summary);
 }
 public static void saveSyncState(Context c,Map<String,Long> favOps,Map<String,Long> plDel,Map<String,Long> plTrackOps,long syncMs,String summary){
  if(c==null)return;
  SharedPreferences.Editor ed=c.getSharedPreferences(PREFS,0).edit()
   .putString("favOps",writeLongMap(favOps).toString())
   .putString("plDel",writeLongMap(plDel).toString())
   .putLong("lastSyncMs",syncMs)
   .putString("lastSummary",summary==null?"":summary);
  if(plTrackOps!=null)ed.putString("plTrackOps",writeLongMap(plTrackOps).toString());
  ed.apply();
 }

 static String deriveSlotKey(String user,String pass){
  String norm=user.trim().toLowerCase(Locale.ROOT);
  String pwHash=sha256Hex("gm-pw-v1:"+pass);
  return "gm1_"+sha256Hex("gm-slot-v1:"+norm+":"+pwHash).substring(0,40);
 }

 static SecretKey deriveAesKey(String scope,String secret)throws GeneralSecurityException{
  byte[] salt=("gm-aes-v1:"+scope.trim().toLowerCase(Locale.ROOT)).getBytes(StandardCharsets.UTF_8);
  PBEKeySpec spec=new PBEKeySpec(secret.toCharArray(),salt,24000,256);
  SecretKeyFactory kf=SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256");
  byte[] raw=kf.generateSecret(spec).getEncoded();
  return new SecretKeySpec(raw,"AES");
 }

 static String encryptPayload(String plainJson,SecretKey key)throws Exception{
  ByteArrayOutputStream gzOut=new ByteArrayOutputStream();
  try(GZIPOutputStream gz=new GZIPOutputStream(gzOut)){
   gz.write(plainJson.getBytes(StandardCharsets.UTF_8));
  }
  byte[] compressed=gzOut.toByteArray();
  byte[] iv=new byte[12];
  new SecureRandom().nextBytes(iv);
  Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
  cipher.init(Cipher.ENCRYPT_MODE,key,new GCMParameterSpec(128,iv));
  byte[] ct=cipher.doFinal(compressed);
  byte[] out=new byte[iv.length+ct.length];
  System.arraycopy(iv,0,out,0,iv.length);
  System.arraycopy(ct,0,out,iv.length,ct.length);
  return MAGIC+Base64.encodeToString(out,Base64.URL_SAFE|Base64.NO_WRAP|Base64.NO_PADDING);
 }

 static String decryptPayload(String blob,SecretKey key)throws Exception{
  if(blob==null)return null;
  String s=blob.trim();
  if(s.isEmpty())return null;
  if(!s.startsWith(MAGIC))throw new IOException("云端同步数据格式无法识别");
  byte[] raw=Base64.decode(s.substring(MAGIC.length()),Base64.URL_SAFE|Base64.NO_WRAP|Base64.NO_PADDING);
  if(raw.length<28)throw new IOException("云端加密数据不完整");
  byte[] iv=Arrays.copyOfRange(raw,0,12);
  byte[] ct=Arrays.copyOfRange(raw,12,raw.length);
  byte[] compressed;
  try{
   Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
   cipher.init(Cipher.DECRYPT_MODE,key,new GCMParameterSpec(128,iv));
   compressed=cipher.doFinal(ct);
  }catch(AEADBadTagException bad){
   throw new IOException("账号或密码错误，云端数据解密失败");
  }
  ByteArrayOutputStream plain=new ByteArrayOutputStream();
  try(GZIPInputStream gz=new GZIPInputStream(new ByteArrayInputStream(compressed))){
   byte[] buf=new byte[4096];int n;
   while((n=gz.read(buf))!=-1){
    plain.write(buf,0,n);
    if(plain.size()>8*1024*1024)throw new IOException("同步数据超出安全上限");
   }
  }
  return plain.toString("UTF-8");
 }

 /** LWW-CRDT bidirectional merge of favorites, playlists, playlist track edits, and tombstones. */
 static Snapshot mergeSnapshots(Snapshot local,JSONObject remote)throws Exception{
  Map<String,Long> lOps=new HashMap<>(local.favOps);
  LinkedHashMap<String,PlayerService.Track> catalog=new LinkedHashMap<>();
  for(PlayerService.Track t:local.favoritesOldestFirst){
   catalog.put(t.url,t);
   Long cur=lOps.get(t.url);
   if(cur==null || cur<=0L)lOps.put(t.url,1L);
  }

  Map<String,Long> plDel=new HashMap<>(local.playlistDeleted);
  Map<String,Long> lPtOps=new HashMap<>(local.playlistTrackOps);
  LinkedHashMap<String,PlaylistStore.Playlist> mergedPls=new LinkedHashMap<>();
  for(PlaylistStore.Playlist p:local.playlists){
   if(!plDel.containsKey(p.id)){
    mergedPls.put(p.id,new PlaylistStore.Playlist(p.id,p.name,p.tracks));
    for(PlayerService.Track t:p.tracks){
     String k=playlistTrackKey(p.id,t.url);
     Long cur=lPtOps.get(k);
     if(cur==null || cur<=0L)lPtOps.put(k,1L);
    }
   }
  }

  if(remote==null){
   ArrayList<PlayerService.Track> finalFavs=new ArrayList<>();
   for(Map.Entry<String,PlayerService.Track> e:catalog.entrySet()){
    if(lOps.getOrDefault(e.getKey(),0L)>0L)finalFavs.add(e.getValue());
   }
   return new Snapshot(finalFavs,lOps,new ArrayList<>(mergedPls.values()),plDel,lPtOps,local.playbackMode,local.visuals,local.listeningStats);
  }

  ArrayList<PlayerService.Track> rFavs=remote.has("favorites")?LibraryBackup.tracks(remote.getJSONArray("favorites")):new ArrayList<>();
  Map<String,Long> rOps=readLongMapObj(remote.optJSONObject("favOps"));
  for(PlayerService.Track t:rFavs){
   if(!catalog.containsKey(t.url))catalog.put(t.url,t);
   Long cur=rOps.get(t.url);
   if(cur==null || cur<=0L)rOps.put(t.url,1L);
  }

  Set<String> allUrls=new LinkedHashSet<>();
  allUrls.addAll(catalog.keySet());allUrls.addAll(lOps.keySet());allUrls.addAll(rOps.keySet());
  Map<String,Long> winOps=new HashMap<>();
  for(String u:allUrls){
   long a=lOps.getOrDefault(u,0L),b=rOps.getOrDefault(u,0L);
   long aa=Math.abs(a),ab=Math.abs(b);
   long w=ab>aa?b:(aa>ab?a:Math.max(a,b));
   if(w!=0L)winOps.put(u,w);
  }
  pruneTombstones(winOps,2500,true);

  ArrayList<PlayerService.Track> mergedFavs=new ArrayList<>();
  for(Map.Entry<String,PlayerService.Track> e:catalog.entrySet()){
   if(winOps.getOrDefault(e.getKey(),0L)>0L)mergedFavs.add(e.getValue());
  }

  Map<String,Long> rPlDel=readLongMapObj(remote.optJSONObject("playlistDeleted"));
  for(Map.Entry<String,Long> e:rPlDel.entrySet()){
   long prev=plDel.getOrDefault(e.getKey(),0L);
   if(e.getValue()>prev)plDel.put(e.getKey(),e.getValue());
  }
  pruneTombstones(plDel,300,false);
  for(String deadId:plDel.keySet())mergedPls.remove(deadId);

  Map<String,Long> rPtOps=readLongMapObj(remote.optJSONObject("playlistTrackOps"));
  ArrayList<PlaylistStore.Playlist> rPls=remote.has("playlists")?PlaylistStore.decode(remote.getJSONArray("playlists")):new ArrayList<>();
  for(PlaylistStore.Playlist rp:rPls){
   if(plDel.containsKey(rp.id))continue;
   for(PlayerService.Track t:rp.tracks){
    String k=playlistTrackKey(rp.id,t.url);
    Long cur=rPtOps.get(k);
    if(cur==null || cur<=0L)rPtOps.put(k,1L);
   }
  }
  Set<String> allPtKeys=new LinkedHashSet<>();
  allPtKeys.addAll(lPtOps.keySet());allPtKeys.addAll(rPtOps.keySet());
  Map<String,Long> winPtOps=new HashMap<>();
  for(String k:allPtKeys){
   int sep=k.indexOf('\n');
   if(sep>0 && plDel.containsKey(k.substring(0,sep)))continue;
   long a=lPtOps.getOrDefault(k,0L),b=rPtOps.getOrDefault(k,0L);
   long aa=Math.abs(a),ab=Math.abs(b);
   long w=ab>aa?b:(aa>ab?a:Math.max(a,b));
   if(w!=0L)winPtOps.put(k,w);
  }
  pruneTombstones(winPtOps,4000,true);

  LinkedHashMap<String,PlaylistStore.Playlist> remoteById=new LinkedHashMap<>();
  for(PlaylistStore.Playlist rp:rPls){
   if(!plDel.containsKey(rp.id))remoteById.put(rp.id,rp);
  }
  LinkedHashSet<String> allPlIds=new LinkedHashSet<>();
  allPlIds.addAll(mergedPls.keySet());
  for(String rid:remoteById.keySet()){
   if(allPlIds.size()<100 || allPlIds.contains(rid))allPlIds.add(rid);
  }
  ArrayList<PlaylistStore.Playlist> finalPlaylists=new ArrayList<>();
  for(String pid:allPlIds){
   PlaylistStore.Playlist lp=mergedPls.get(pid);
   PlaylistStore.Playlist rp=remoteById.get(pid);
   String name=lp!=null?lp.name:rp.name;
   ArrayList<PlayerService.Track> combined=new ArrayList<>();
   if(lp!=null)combined.addAll(lp.tracks);
   if(rp!=null)LibraryBackup.mergeQueue(combined,rp.tracks);
   ArrayList<PlayerService.Track> kept=new ArrayList<>();
   for(PlayerService.Track t:combined){
    if(winPtOps.getOrDefault(playlistTrackKey(pid,t.url),1L)>0L){
     kept.add(t);
     if(kept.size()>=1000)break;
    }
   }
   finalPlaylists.add(new PlaylistStore.Playlist(pid,name,kept));
  }
  ListeningStats.Data rStats=(remote!=null && remote.has("listeningStats"))?ListeningStats.Data.fromJson(remote.optJSONObject("listeningStats")):null;
  ListeningStats.Data mergedStats=ListeningStats.Data.mergeData(local.listeningStats,rStats);
  return new Snapshot(mergedFavs,winOps,finalPlaylists,plDel,winPtOps,local.playbackMode,local.visuals,mergedStats.isEmpty()?null:mergedStats);
 }

 static String encodeSnapshotJson(Snapshot s)throws JSONException{
  JSONArray favArr=new JSONArray();
  for(PlayerService.Track t:s.favoritesOldestFirst)favArr.put(PlaylistStore.track(t));
  JSONArray plArr=new JSONArray();
  for(PlaylistStore.Playlist p:s.playlists){
   JSONArray tr=new JSONArray();
   for(PlayerService.Track t:p.tracks)tr.put(PlaylistStore.track(t));
   plArr.put(new JSONObject().put("id",p.id).put("name",p.name).put("tracks",tr));
  }
  JSONObject root=new JSONObject()
   .put("format","gmusic.cloud.v1")
   .put("updatedAt",System.currentTimeMillis())
   .put("favorites",favArr)
   .put("favOps",writeLongMap(s.favOps))
   .put("playlists",plArr)
   .put("playlistDeleted",writeLongMap(s.playlistDeleted))
   .put("playlistTrackOps",writeLongMap(s.playlistTrackOps))
   .put("playbackMode",s.playbackMode);
  if(s.visuals!=null){
   root.put("visuals",new JSONObject().put("circle",s.visuals.circle).put("motion",s.visuals.motion).put("bars",s.visuals.bars));
  }
  if(s.listeningStats!=null && !s.listeningStats.isEmpty()){
   root.put("listeningStats",s.listeningStats.toJson());
  }
  return root.toString();
 }

 public static SyncResult performSync(String user,String pass,String davUrl,String davUser,String davPass,Snapshot local)throws Exception{
  String normUser=user.trim().toLowerCase(Locale.ROOT);
  SecretKey aes=deriveAesKey(normUser,pass);
  boolean useDav=davUrl!=null && !davUrl.trim().isEmpty();
  String slot=deriveSlotKey(normUser,pass);

  String remoteBlob=useDav?webdavGet(davUrl.trim(),davUser,davPass,slot):textDbGet(slot);
  boolean createdNew=(remoteBlob==null || remoteBlob.trim().isEmpty());
  JSONObject remoteObj=createdNew?null:new JSONObject(decryptPayload(remoteBlob,aes));
  Snapshot merged=mergeSnapshots(local,remoteObj);
  String encrypted=encryptPayload(encodeSnapshotJson(merged),aes);
  if(!useDav && encrypted.length()>190000)throw new IOException("歌库数据量过大，建议使用自定义 WebDAV 同步");
  if(useDav)webdavPut(davUrl.trim(),davUser,davPass,slot,encrypted);
  else textDbPut(slot,encrypted);
  return new SyncResult(merged,merged.favoritesOldestFirst.size(),merged.playlists.size(),createdNew);
 }

 private static final String CODE_ALPHABET="ABCDEFGHJKLMNPQRSTUVWXYZ23456789";

 /** Generates a high-entropy alphanumeric code (32^10 ≈ 1.1e15 space) resistant to public-relay enumeration. */
 public static String generateSecureCode(int length){
  int len=Math.max(8,Math.min(24,length));
  SecureRandom rnd=new SecureRandom();
  StringBuilder sb=new StringBuilder(len);
  for(int i=0;i<len;i++)sb.append(CODE_ALPHABET.charAt(rnd.nextInt(CODE_ALPHABET.length())));
  return sb.toString();
 }

 /** Flags short or pure-digit codes that are easy to brute-force on public unauthenticated relays. */
 public static boolean isWeakPublicCode(String raw){
  if(raw==null)return true;
  String s=raw.trim();
  if(s.length()<8)return true;
  boolean allDigits=true;
  for(int i=0;i<s.length();i++){if(!Character.isDigit(s.charAt(i))){allDigits=false;break;}}
  return allDigits && s.length()<=8;
 }

 /** Uploads a shareable playlist/favorites bundle under a code for girlfriend/friends. */
 public static String uploadShareBundle(String rawCode,String title,List<PlayerService.Track> songs)throws Exception{
  String code=rawCode==null?"":rawCode.trim();
  if(code.isEmpty()){
   code=generateSecureCode(10);
  }
  if(code.length()<4 || code.length()>24)throw new IllegalArgumentException("传歌暗号长度需为 4～24 位");
  ArrayList<PlayerService.Track> shareable=new ArrayList<>();
  for(PlayerService.Track t:songs){
   if(t!=null && t.url!=null && !t.url.startsWith("content:"))shareable.add(t);
  }
  if(shareable.isEmpty())throw new IllegalArgumentException("所选列表全是本机私有文件，请先添加 B 站或在线歌曲再生成传歌暗号");
  JSONArray arr=new JSONArray();
  for(int i=0;i<Math.min(500,shareable.size());i++)arr.put(PlaylistStore.track(shareable.get(i)));
  String json=new JSONObject().put("format","gmusic.share.v1").put("title",title==null||title.trim().isEmpty()?"TA 分享的好歌":title.trim()).put("tracks",arr).toString();
  String norm=code.toLowerCase(Locale.ROOT);
  String slot="gms1_"+sha256Hex("gm-share-slot-v1:"+norm).substring(0,38);
  SecretKey key=deriveAesKey("share-v1",norm);
  textDbPut(slot,encryptPayload(json,key));
  return code;
 }

 public static ShareBundle downloadShareBundle(String rawCode)throws Exception{
  String code=rawCode==null?"":rawCode.trim();
  if(code.length()<4 || code.length()>24)throw new IllegalArgumentException("请输入正确的 4～24 位传歌暗号");
  String norm=code.toLowerCase(Locale.ROOT);
  String slot="gms1_"+sha256Hex("gm-share-slot-v1:"+norm).substring(0,38);
  String blob=textDbGet(slot);
  if(blob==null || blob.trim().isEmpty())throw new IOException("未找到该传歌暗号，请检查是否输入正确");
  SecretKey key=deriveAesKey("share-v1",norm);
  JSONObject obj=new JSONObject(decryptPayload(blob,key));
  String title=obj.optString("title","收到分享的好歌");
  ArrayList<PlayerService.Track> tracks=LibraryBackup.tracks(obj.getJSONArray("tracks"));
  if(tracks.isEmpty())throw new IOException("该暗号中没有可播放的歌曲");
  return new ShareBundle(title,tracks);
 }

 private static String textDbGet(String key)throws IOException{
  HttpURLConnection conn=null;
  try{
   conn=(HttpURLConnection)new URL(TEXTDB_GET+key).openConnection();
   conn.setRequestMethod("GET");
   conn.setConnectTimeout(10000);conn.setReadTimeout(10000);
   conn.setUseCaches(false);
   conn.setRequestProperty("Cache-Control","no-cache");
   conn.setRequestProperty("User-Agent","G-music-Sync/1.0");
   int code=conn.getResponseCode();
   if(code==404)return "";
   if(code<200 || code>=300)throw new IOException("云同步读取失败（HTTP "+code+"）");
   return readStream(conn.getInputStream());
  }finally{if(conn!=null)conn.disconnect();}
 }

 private static void textDbPut(String key,String value)throws Exception{
  HttpURLConnection conn=null;
  try{
   byte[] body=("key="+URLEncoder.encode(key,"UTF-8")+"&value="+URLEncoder.encode(value,"UTF-8")).getBytes(StandardCharsets.UTF_8);
   conn=(HttpURLConnection)new URL(TEXTDB_POST).openConnection();
   conn.setRequestMethod("POST");
   conn.setDoOutput(true);
   conn.setConnectTimeout(12000);conn.setReadTimeout(12000);
   conn.setRequestProperty("Content-Type","application/x-www-form-urlencoded; charset=UTF-8");
   conn.setRequestProperty("User-Agent","G-music-Sync/1.0");
   try(OutputStream os=conn.getOutputStream()){os.write(body);}
   int code=conn.getResponseCode();
   if(code<200 || code>=300)throw new IOException("云同步写入失败（HTTP "+code+"）");
   String resp=readStream(conn.getInputStream());
   JSONObject json=new JSONObject(resp);
   if(json.optInt("status",0)!=1)throw new IOException("云端拒绝保存同步数据");
  }finally{if(conn!=null)conn.disconnect();}
 }

 private static String davTargetUrl(String base,String slot)throws IOException{
  if(!base.startsWith("https://"))throw new IOException("WebDAV 地址必须以 https:// 开头");
  return (base.endsWith("/")?base:(base+"/"))+"gmusic-"+slot.substring(0,16)+".enc";
 }
 private static String basicAuth(String u,String p){
  String pair=(u==null?"":u)+":"+(p==null?"":p);
  return "Basic "+Base64.encodeToString(pair.getBytes(StandardCharsets.UTF_8),Base64.NO_WRAP);
 }
 private static String webdavGet(String base,String u,String p,String slot)throws IOException{
  HttpURLConnection conn=null;
  try{
   conn=(HttpURLConnection)new URL(davTargetUrl(base,slot)).openConnection();
   conn.setRequestMethod("GET");conn.setConnectTimeout(10000);conn.setReadTimeout(10000);
   conn.setRequestProperty("Authorization",basicAuth(u,p));
   int code=conn.getResponseCode();
   if(code==404)return "";
   if(code==401 || code==403)throw new IOException("WebDAV 账号或应用密码错误（HTTP "+code+"）");
   if(code<200 || code>=300)throw new IOException("WebDAV 读取失败（HTTP "+code+"）");
   return readStream(conn.getInputStream());
  }finally{if(conn!=null)conn.disconnect();}
 }
 private static void webdavPut(String base,String u,String p,String slot,String content)throws IOException{
  HttpURLConnection conn=null;
  try{
   byte[] body=content.getBytes(StandardCharsets.UTF_8);
   conn=(HttpURLConnection)new URL(davTargetUrl(base,slot)).openConnection();
   conn.setRequestMethod("PUT");conn.setDoOutput(true);conn.setConnectTimeout(12000);conn.setReadTimeout(12000);
   conn.setRequestProperty("Authorization",basicAuth(u,p));
   conn.setRequestProperty("Content-Type","text/plain; charset=UTF-8");
   try(OutputStream os=conn.getOutputStream()){os.write(body);}
   int code=conn.getResponseCode();
   if(code==401 || code==403)throw new IOException("WebDAV 账号或应用密码错误（HTTP "+code+"）");
   if(code<200 || code>=300)throw new IOException("WebDAV 写入失败（HTTP "+code+"）");
  }finally{if(conn!=null)conn.disconnect();}
 }

 private static String readStream(InputStream in)throws IOException{
  ByteArrayOutputStream out=new ByteArrayOutputStream();
  byte[] buf=new byte[4096];int n;
  while((n=in.read(buf))!=-1){
   out.write(buf,0,n);
   if(out.size()>4*1024*1024)throw new IOException("云端响应过大");
  }
  return out.toString("UTF-8");
 }

 private static String sha256Hex(String s){
  try{
   byte[] d=MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
   StringBuilder b=new StringBuilder(d.length*2);
   for(byte v:d)b.append(String.format(Locale.ROOT,"%02x",v&255));
   return b.toString();
  }catch(NoSuchAlgorithmException e){throw new IllegalStateException(e);}
 }

 private static Map<String,Long> readLongMap(String json){
  try{return readLongMapObj(new JSONObject(json==null?"{}":json));}catch(Exception e){return new HashMap<>();}
 }
 private static Map<String,Long> readLongMapObj(JSONObject obj){
  Map<String,Long> out=new HashMap<>();
  if(obj==null)return out;
  Iterator<String> it=obj.keys();
  while(it.hasNext()){String k=it.next();long v=obj.optLong(k,0L);if(v!=0L)out.put(k,v);}
  return out;
 }
 private static JSONObject writeLongMap(Map<String,Long> map){
  JSONObject o=new JSONObject();
  if(map!=null)for(Map.Entry<String,Long> e:map.entrySet()){try{o.put(e.getKey(),e.getValue());}catch(JSONException ignored){}}
  return o;
 }
 static void pruneTombstones(Map<String,Long> map,int maxEntries,boolean negativeOnly){
  if(map.size()<=maxEntries)return;
  ArrayList<Map.Entry<String,Long>> entries=new ArrayList<>(map.entrySet());
  Collections.sort(entries,(a,b)->Long.compare(Math.abs(a.getValue()),Math.abs(b.getValue())));
  int removeCount=map.size()-maxEntries;
  for(int i=0;i<entries.size() && removeCount>0;i++){
   if(!negativeOnly || entries.get(i).getValue()<0){map.remove(entries.get(i).getKey());removeCount--;}
  }
 }
}
