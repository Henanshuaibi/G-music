package cn.pulse.player;
import android.content.*;
import org.w3c.dom.*;
import javax.net.ssl.SSLSocketFactory;
import javax.xml.parsers.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * Lightweight RFC 4918 WebDAV Client for Alist / OpenList / Synology / QNAP / Nextcloud Lossless Libraries.
 * Uses zero-reflection HTTP/1.1 Socket/SSLSocket PROPFIND (works cleanly on Android 8-15 for both HTTP & HTTPS,
 * including chunked transfer encoding and redirects), Basic Auth header injection, and standard DOM XML parsing.
 */
public final class WebDavClient {
 private WebDavClient(){}

 public static final class Config {
  public final String baseUrl,user,pass;
  public Config(String baseUrl,String user,String pass){
   this.baseUrl=normalizeBaseUrl(baseUrl);
   this.user=user==null?"":user.trim();
   this.pass=pass==null?"":pass;
  }
  public boolean isConfigured(){return !baseUrl.isEmpty();}
  public String basicAuthHeader(){
   if(user.isEmpty() && pass.isEmpty())return "";
   byte[] raw=(user+":"+pass).getBytes(StandardCharsets.UTF_8);
   return "Basic "+Base64.getEncoder().encodeToString(raw);
  }
 }

 public static final class Entry {
  public final String name,url;
  public final boolean directory;
  public final long sizeBytes;
  public Entry(String name,String url,boolean directory,long sizeBytes){
   this.name=name;this.url=url;this.directory=directory;this.sizeBytes=Math.max(0L,sizeBytes);
  }
  public boolean isAudio(){return !directory && isSupportedAudioName(name);}
  public boolean isLossless(){return !directory && isLosslessAudioName(name);}
 }

 public static String normalizeBaseUrl(String raw){
  if(raw==null)return "";
  String s=raw.trim();
  if(s.isEmpty())return "";
  if(!s.startsWith("http://") && !s.startsWith("https://"))s="http://"+s;
  while(s.endsWith("/") && s.length()>8)s=s.substring(0,s.length()-1);
  return s;
 }

 public static boolean isSupportedAudioName(String name){
  if(name==null)return false;
  String low=name.toLowerCase(Locale.ROOT);
  return low.endsWith(".flac") || low.endsWith(".wav") || low.endsWith(".dsf") || low.endsWith(".dff")
   || low.endsWith(".m4a") || low.endsWith(".mp3") || low.endsWith(".opus") || low.endsWith(".ogg")
   || low.endsWith(".aac") || low.endsWith(".alac") || low.endsWith(".aiff") || low.endsWith(".aif");
 }

 public static boolean isLosslessAudioName(String name){
  if(name==null)return false;
  String low=name.toLowerCase(Locale.ROOT);
  return low.endsWith(".flac") || low.endsWith(".wav") || low.endsWith(".dsf") || low.endsWith(".dff")
   || low.endsWith(".alac") || low.endsWith(".aiff") || low.endsWith(".aif");
 }

 public static Config load(Context c){
  if(c==null)return new Config("","","");
  SharedPreferences p=c.getSharedPreferences("webdav",0);
  return new Config(p.getString("baseUrl",""),p.getString("user",""),p.getString("pass",""));
 }

 public static void save(Context c,Config cfg){
  if(c==null || cfg==null)return;
  c.getSharedPreferences("webdav",0).edit()
   .putString("baseUrl",cfg.baseUrl)
   .putString("user",cfg.user)
   .putString("pass",cfg.pass)
   .apply();
 }

 /** Returns Basic Auth headers if the target track URL belongs to the configured WebDAV server origin. */
 public static Map<String,String> authHeadersForUrl(Context c,String url){
  if(c==null || url==null || url.isEmpty())return Collections.emptyMap();
  Config cfg=load(c);
  if(!cfg.isConfigured())return Collections.emptyMap();
  String auth=cfg.basicAuthHeader();
  if(auth.isEmpty())return Collections.emptyMap();
  try{
   URI base=URI.create(cfg.baseUrl);
   URI target=URI.create(url);
   if(base.getHost()!=null && base.getHost().equalsIgnoreCase(target.getHost()) && base.getPort()==target.getPort()){
    HashMap<String,String> h=new HashMap<>();
    h.put("Authorization",auth);
    return h;
   }
  }catch(Exception ignored){}
  return Collections.emptyMap();
 }

 /** Executes WebDAV PROPFIND (Depth: 1) against dirUrl over raw Socket/SSLSocket and returns sorted directories + audio files. */
 public static ArrayList<Entry> list(Config cfg,String dirUrl)throws IOException{
  String targetUrl=(dirUrl==null || dirUrl.isEmpty())?cfg.baseUrl:dirUrl;
  if(!targetUrl.endsWith("/"))targetUrl+="/";
  byte[] body="<?xml version=\"1.0\" encoding=\"utf-8\"?><d:propfind xmlns:d=\"DAV:\"><d:prop><d:resourcetype/><d:getcontentlength/><d:displayname/></d:prop></d:propfind>".getBytes(StandardCharsets.UTF_8);
  String auth=cfg.basicAuthHeader();

  for(int hop=0;hop<5;hop++){
   URI uri=URI.create(targetUrl);
   String scheme=uri.getScheme()==null?"http":uri.getScheme().toLowerCase(Locale.ROOT);
   boolean tls="https".equals(scheme);
   String host=uri.getHost();
   if(host==null || host.isEmpty())throw new IOException("WebDAV 地址无效："+targetUrl);
   int port=uri.getPort()>0?uri.getPort():(tls?443:80);
   String path=uri.getRawPath();
   if(path==null || path.isEmpty())path="/";
   if(uri.getRawQuery()!=null && !uri.getRawQuery().isEmpty())path+="?"+uri.getRawQuery();
   String hostHdr=(uri.getPort()>0 && uri.getPort()!=(tls?443:80))?(host+":"+port):host;

   Socket sock=null;
   try{
    Socket plain=new Socket();
    plain.connect(new InetSocketAddress(host,port),10000);
    if(tls){
     SSLSocketFactory sf=(SSLSocketFactory)SSLSocketFactory.getDefault();
     sock=sf.createSocket(plain,host,port,true);
    }else{
     sock=plain;
    }
    sock.setSoTimeout(15000);
    StringBuilder req=new StringBuilder();
    req.append("PROPFIND ").append(path).append(" HTTP/1.1\r\n");
    req.append("Host: ").append(hostHdr).append("\r\n");
    req.append("User-Agent: G-music/1.50\r\n");
    req.append("Depth: 1\r\n");
    req.append("Content-Type: application/xml; charset=utf-8\r\n");
    req.append("Content-Length: ").append(body.length).append("\r\n");
    if(!auth.isEmpty())req.append("Authorization: ").append(auth).append("\r\n");
    req.append("Connection: close\r\n\r\n");
    OutputStream os=sock.getOutputStream();
    os.write(req.toString().getBytes(StandardCharsets.US_ASCII));
    os.write(body);
    os.flush();

    BufferedInputStream bis=new BufferedInputStream(sock.getInputStream(),16384);
    String statusLine=readHeaderLine(bis);
    if(statusLine==null || statusLine.isEmpty())throw new IOException("WebDAV 服务器无响应");
    int code=parseHttpStatus(statusLine);
    Map<String,String> hdrs=new HashMap<>();
    String line;
    while((line=readHeaderLine(bis))!=null && !line.isEmpty()){
     int c=line.indexOf(':');
     if(c>0)hdrs.put(line.substring(0,c).trim().toLowerCase(Locale.ROOT),line.substring(c+1).trim());
    }
    if(code==301 || code==302 || code==303 || code==307 || code==308){
     String loc=hdrs.get("location");
     if(loc!=null && !loc.isEmpty()){targetUrl=resolveHref(uri,loc).toASCIIString();continue;}
    }
    if(code==401 || code==403)throw new IOException("WebDAV 认证失败（HTTP "+code+"），请检查账号密码");
    if(code<200 || code>=300)throw new IOException("WebDAV 响应异常（HTTP "+code+"）");
    String te=hdrs.get("transfer-encoding");
    boolean chunked=te!=null && te.toLowerCase(Locale.ROOT).contains("chunked");
    long cl=-1L;
    try{String cls=hdrs.get("content-length");if(cls!=null)cl=Long.parseLong(cls);}catch(Exception ignored){}
    byte[] xmlBytes=chunked?readChunked(bis):readBody(bis,cl);
    return parsePropfindXml(new ByteArrayInputStream(xmlBytes),targetUrl);
   }finally{
    if(sock!=null)try{sock.close();}catch(Exception ignored){}
   }
  }
  throw new IOException("WebDAV 重定向次数过多");
 }

 private static String readHeaderLine(InputStream in)throws IOException{
  ByteArrayOutputStream bos=new ByteArrayOutputStream(128);
  int prev=-1,b;
  while((b=in.read())>=0){
   if(b=='\n'){
    byte[] arr=bos.toByteArray();
    int len=arr.length;
    if(len>0 && arr[len-1]=='\r')len--;
    return new String(arr,0,len,StandardCharsets.ISO_8859_1);
   }
   bos.write(b);prev=b;
   if(bos.size()>16384)throw new IOException("HTTP 响应头过长");
  }
  return bos.size()==0?null:new String(bos.toByteArray(),StandardCharsets.ISO_8859_1);
 }

 private static int parseHttpStatus(String line){
  String[] parts=line.trim().split("\\s+");
  if(parts.length<2)return 0;
  try{return Integer.parseInt(parts[1]);}catch(Exception e){return 0;}
 }

 private static byte[] readBody(InputStream in,long contentLength)throws IOException{
  ByteArrayOutputStream bos=new ByteArrayOutputStream(contentLength>0?(int)Math.min(contentLength,2_097_152L):8192);
  byte[] buf=new byte[8192];
  long rem=contentLength;
  while(true){
   int want=(rem>=0)?(int)Math.min(buf.length,rem):buf.length;
   if(want==0)break;
   int n=in.read(buf,0,want);
   if(n<=0)break;
   bos.write(buf,0,n);
   if(rem>=0)rem-=n;
   if(bos.size()>4_194_304)break;
  }
  return bos.toByteArray();
 }

 private static byte[] readChunked(InputStream in)throws IOException{
  ByteArrayOutputStream bos=new ByteArrayOutputStream(8192);
  byte[] buf=new byte[8192];
  while(true){
   String szLine=readHeaderLine(in);
   if(szLine==null)break;
   int semi=szLine.indexOf(';');
   String hex=(semi>=0?szLine.substring(0,semi):szLine).trim();
   if(hex.isEmpty())continue;
   int chunkSz;
   try{chunkSz=Integer.parseInt(hex,16);}catch(NumberFormatException e){break;}
   if(chunkSz<=0)break;
   int rem=chunkSz;
   while(rem>0){
    int n=in.read(buf,0,Math.min(buf.length,rem));
    if(n<=0)break;
    bos.write(buf,0,n);rem-=n;
   }
   readHeaderLine(in); // consume trailing CRLF after chunk
   if(bos.size()>4_194_304)break;
  }
  return bos.toByteArray();
 }

 /** Pure RFC 4918 PROPFIND XML parser (namespace-agnostic standard DOM, works on Android + JVM). */
 static ArrayList<Entry> parsePropfindXml(InputStream xmlStream,String requestDirUrl)throws IOException{
  ArrayList<Entry> out=new ArrayList<>();
  URI baseUri=URI.create(requestDirUrl);
  String normSelfPath=normalizePath(baseUri.getRawPath());
  try{
   DocumentBuilderFactory dbf=DocumentBuilderFactory.newInstance();
   dbf.setNamespaceAware(true);
   dbf.setExpandEntityReferences(false);
   try{dbf.setFeature("http://apache.org/xml/features/disallow-doctype-decl",true);}catch(Exception ignored){}
   Document doc=dbf.newDocumentBuilder().parse(xmlStream);
   NodeList nodes=doc.getElementsByTagNameNS("*","response");
   if(nodes.getLength()==0)nodes=doc.getElementsByTagName("response");
   for(int i=0;i<nodes.getLength();i++){
    Node rn=nodes.item(i);
    if(!(rn instanceof Element))continue;
    Element el=(Element)rn;
    String href=firstDescendantText(el,"href").trim();
    if(href.isEmpty())continue;
    URI resolved=resolveHref(baseUri,href);
    String resPath=normalizePath(resolved.getRawPath());
    if(resPath.equals(normSelfPath))continue;
    boolean isDir=hasDescendant(el,"collection");
    String rawName=firstDescendantText(el,"displayname").trim();
    if(rawName.isEmpty())rawName=decodeLastSegment(resPath);
    while(rawName.endsWith("/"))rawName=rawName.substring(0,rawName.length()-1);
    long sz=0L;
    String lenStr=firstDescendantText(el,"getcontentlength").trim();
    try{if(!lenStr.isEmpty())sz=Long.parseLong(lenStr);}catch(Exception ignored){}
    if(!rawName.isEmpty() && (isDir || isSupportedAudioName(rawName))){
     out.add(new Entry(rawName,resolved.toASCIIString(),isDir,sz));
    }
   }
  }catch(Exception e){
   throw new IOException("WebDAV 目录 XML 解析失败："+e.getMessage(),e);
  }
  Collections.sort(out,(a,b)->{
   if(a.directory!=b.directory)return a.directory?-1:1;
   return a.name.compareToIgnoreCase(b.name);
  });
  return out;
 }

 private static String firstDescendantText(Element root,String local){
  NodeList nl=root.getElementsByTagNameNS("*",local);
  if(nl.getLength()==0)nl=root.getElementsByTagName(local);
  if(nl.getLength()>0 && nl.item(0)!=null){
   String t=nl.item(0).getTextContent();
   return t==null?"":t;
  }
  return "";
 }
 private static boolean hasDescendant(Element root,String local){
  return root.getElementsByTagNameNS("*",local).getLength()>0 || root.getElementsByTagName(local).getLength()>0;
 }

 private static String localName(String q){
  if(q==null)return "";
  int c=q.indexOf(':');
  return (c>=0?q.substring(c+1):q).toLowerCase(Locale.ROOT);
 }
 private static String normalizePath(String p){
  if(p==null || p.isEmpty())return "/";
  String s=p;
  while(s.endsWith("/") && s.length()>1)s=s.substring(0,s.length()-1);
  return s;
 }
 private static URI resolveHref(URI base,String href){
  try{
   if(href.startsWith("http://") || href.startsWith("https://"))return URI.create(href);
   return base.resolve(href);
  }catch(Exception e){
   return base;
  }
 }
 private static String decodeLastSegment(String rawPath){
  String s=normalizePath(rawPath);
  int slash=s.lastIndexOf('/');
  String seg=slash>=0?s.substring(slash+1):s;
  try{return URLDecoder.decode(seg.replace("+","%2B"),"UTF-8");}catch(Exception e){return seg;}
 }

 /** Strips extension for clean track title display. */
 public static String cleanTitle(String filename){
  if(filename==null)return "未知曲目";
  int dot=filename.lastIndexOf('.');
  return dot>0?filename.substring(0,dot):filename;
 }

 public static String formatSize(long bytes){
  if(bytes<=0)return "";
  if(bytes>=1024L*1024L)return String.format(Locale.US,"%.1f MB",bytes/(1024.0*1024.0));
  return String.format(Locale.US,"%.0f KB",bytes/1024.0);
 }
}
