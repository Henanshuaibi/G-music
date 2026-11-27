package cn.pulse.player;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.*;
import javax.crypto.SecretKey;
import org.json.*;

/**
 * 双人异地实时「一起听」加密同步引擎（零配置房间暗号 · 跨网络 5G/Wi-Fi 通用）：
 * 1. 客户端 PBKDF2 + GZIP + AES-256-GCM 端到端加密（会话级密钥缓存，轮询零算力开销）；
 * 2. 基于 UTC 单调墙钟外推（posMs + elapsed）补偿双端缓冲耗时差，异地也能同频到同一句歌词；
 * 3. 单调序号 seq + 发送者设备指纹 actor 防乒乓回环；支持在线状态感知与实时心动气泡互动。
 */
public final class ListenTogether {
 private static final String TEXTDB_GET="https://textdb.online/";
 private static final String TEXTDB_POST="https://api.textdb.online/update/";

 private ListenTogether(){}

 public static final class Peer {
  public final String id,nick;public final long seenMs;
  Peer(String id,String nick,long seenMs){this.id=id;this.nick=nick;this.seenMs=seenMs;}
 }

 public static final class RoomState {
  public final long seq,wallMs,noteId;
  public final String actor,actorNick,noteFrom,noteNick,noteText;
  public final boolean playing;
  public final int posMs;
  public final PlayerService.Track track;
  public final Map<String,Peer> peers;

  public RoomState(long seq,String actor,String actorNick,PlayerService.Track track,boolean playing,int posMs,long wallMs,Map<String,Peer> peers,long noteId,String noteFrom,String noteNick,String noteText){
   this.seq=seq;this.actor=actor==null?"":actor;this.actorNick=actorNick==null?"TA":actorNick;
   this.track=track;this.playing=playing;this.posMs=Math.max(0,posMs);this.wallMs=wallMs;
   this.peers=peers==null?new HashMap<>():new HashMap<>(peers);
   this.noteId=noteId;this.noteFrom=noteFrom==null?"":noteFrom;this.noteNick=noteNick==null?"TA":noteNick;this.noteText=noteText==null?"":noteText;
  }

  /** Extrapolates exact playback position right now to compensate for network + buffering latency. */
  public int expectedPosition(long nowUtcMs,int knownDurationMs){
   long pos=posMs;
   if(playing && wallMs>0){
    long elapsed=nowUtcMs-wallMs;
    if(elapsed>0 && elapsed<600000L)pos+=elapsed;
   }
   int maxDur=knownDurationMs>0?knownDurationMs:(track!=null && track.expectedMs>0?track.expectedMs:0);
   if(maxDur>0 && pos>maxDur)pos=maxDur;
   return (int)Math.max(0L,pos);
  }

  public List<String> onlinePartnerNames(String selfDeviceId,long nowUtcMs){
   ArrayList<String> names=new ArrayList<>();
   for(Peer p:peers.values()){
    if(!p.id.equals(selfDeviceId) && nowUtcMs-p.seenMs<45000L){
     names.add(p.nick==null || p.nick.isEmpty()?"TA":p.nick);
    }
   }
   return names;
  }
 }

 public static final class Session {
  public final String roomCode,slotKey,deviceId,nickname;
  public final SecretKey aesKey;
  public volatile RoomState latest;
  public volatile long lastSeenSeq,lastSeenNoteId,lastHeartbeatWriteMs;

  public Session(String roomCode,String deviceId,String nickname)throws Exception{
   String c=roomCode==null?"":roomCode.trim();
   if(c.isEmpty())c=String.valueOf(100000+new SecureRandom().nextInt(900000));
   if(c.length()<4 || c.length()>24)throw new IllegalArgumentException("房间暗号长度需为 4～24 位");
   this.roomCode=c;
   String norm=c.toLowerCase(Locale.ROOT);
   this.slotKey="gmlt1_"+sha256Hex("gm-lt-slot-v1:"+norm).substring(0,38);
   this.aesKey=CloudAccount.deriveAesKey("lt-room-v1",norm);
   this.deviceId=deviceId;
   String n=nickname==null?"":nickname.trim();
   this.nickname=n.isEmpty()?"TA":(n.length()>16?n.substring(0,16):n);
  }
 }

 public static String encodeState(RoomState s)throws JSONException{
  JSONObject o=new JSONObject()
   .put("v",1)
   .put("seq",s.seq)
   .put("actor",s.actor)
   .put("nick",s.actorNick)
   .put("playing",s.playing)
   .put("posMs",s.posMs)
   .put("wallMs",s.wallMs)
   .put("noteId",s.noteId)
   .put("noteFrom",s.noteFrom)
   .put("noteNick",s.noteNick)
   .put("noteText",s.noteText);
  if(s.track!=null){
   o.put("track",PlaylistStore.track(s.track));
  }
  JSONObject peersObj=new JSONObject();
  long refMs=s.wallMs;
  for(Peer p:s.peers.values())if(p.seenMs>refMs)refMs=p.seenMs;
  long cutoff=refMs-120000L;
  int count=0;
  for(Peer p:s.peers.values()){
   if(p.seenMs>=cutoff && count++<8){
    peersObj.put(p.id,new JSONObject().put("nick",p.nick).put("seenMs",p.seenMs));
   }
  }
  o.put("peers",peersObj);
  return o.toString();
 }

 public static RoomState decodeState(String json)throws Exception{
  if(json==null || json.trim().isEmpty())return null;
  JSONObject o=new JSONObject(json);
  PlayerService.Track track=null;
  if(o.has("track")){
   JSONObject t=o.getJSONObject("track");
   String url=t.optString("url","");
   if(!url.isEmpty() && LibraryBackup.validSource(url)){
    track=new PlayerService.Track(t.optString("title","歌曲"),t.optString("artist",""),url,Math.max(0,t.optInt("duration",0)));
   }
  }
  Map<String,Peer> peers=new HashMap<>();
  JSONObject po=o.optJSONObject("peers");
  if(po!=null){
   Iterator<String> it=po.keys();
   while(it.hasNext()){
    String id=it.next();
    JSONObject p=po.optJSONObject(id);
    if(p!=null)peers.put(id,new Peer(id,p.optString("nick","TA"),p.optLong("seenMs",0L)));
   }
  }
  return new RoomState(
   o.optLong("seq",0L),
   o.optString("actor",""),
   o.optString("nick","TA"),
   track,
   o.optBoolean("playing",false),
   o.optInt("posMs",0),
   o.optLong("wallMs",0L),
   peers,
   o.optLong("noteId",0L),
   o.optString("noteFrom",""),
   o.optString("noteNick","TA"),
   o.optString("noteText","")
  );
 }

 public static RoomState fetchState(Session session)throws Exception{
  HttpURLConnection conn=null;
  try{
   conn=(HttpURLConnection)new URL(TEXTDB_GET+session.slotKey).openConnection();
   conn.setRequestMethod("GET");
   conn.setConnectTimeout(7000);conn.setReadTimeout(7000);
   conn.setUseCaches(false);
   conn.setRequestProperty("Cache-Control","no-cache");
   conn.setRequestProperty("User-Agent","G-music-Together/1.0");
   int code=conn.getResponseCode();
   if(code==404)return null;
   if(code<200 || code>=300)throw new IOException("HTTP "+code);
   String blob=readStream(conn.getInputStream());
   if(blob==null || blob.trim().isEmpty())return null;
   String plain=CloudAccount.decryptPayload(blob,session.aesKey);
   return decodeState(plain);
  }finally{if(conn!=null)conn.disconnect();}
 }

 public static void pushState(Session session,RoomState state)throws Exception{
  String encrypted=CloudAccount.encryptPayload(encodeState(state),session.aesKey);
  HttpURLConnection conn=null;
  try{
   byte[] body=("key="+URLEncoder.encode(session.slotKey,"UTF-8")+"&value="+URLEncoder.encode(encrypted,"UTF-8")).getBytes(StandardCharsets.UTF_8);
   conn=(HttpURLConnection)new URL(TEXTDB_POST).openConnection();
   conn.setRequestMethod("POST");
   conn.setDoOutput(true);
   conn.setConnectTimeout(8000);conn.setReadTimeout(8000);
   conn.setRequestProperty("Content-Type","application/x-www-form-urlencoded; charset=UTF-8");
   conn.setRequestProperty("User-Agent","G-music-Together/1.0");
   try(OutputStream os=conn.getOutputStream()){os.write(body);}
   int code=conn.getResponseCode();
   if(code<200 || code>=300)throw new IOException("HTTP "+code);
   JSONObject resp=new JSONObject(readStream(conn.getInputStream()));
   if(resp.optInt("status",0)!=1)throw new IOException("房间状态写入失败");
  }finally{if(conn!=null)conn.disconnect();}
 }

 private static String readStream(InputStream in)throws IOException{
  ByteArrayOutputStream out=new ByteArrayOutputStream();
  byte[] buf=new byte[2048];int n;
  while((n=in.read(buf))!=-1){
   out.write(buf,0,n);
   if(out.size()>512*1024)throw new IOException("房间数据过大");
  }
  return out.toString("UTF-8");
 }

 private static String sha256Hex(String s){
  try{
   byte[] d=java.security.MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
   StringBuilder b=new StringBuilder(d.length*2);
   for(byte v:d)b.append(String.format(Locale.ROOT,"%02x",v&255));
   return b.toString();
  }catch(Exception e){throw new IllegalStateException(e);}
 }
}
