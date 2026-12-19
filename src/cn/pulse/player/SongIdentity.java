package cn.pulse.player;
import java.util.*;
import java.util.regex.*;
/** Metadata-only duplicate hints: never delete or merge a different source automatically. */
public final class SongIdentity {
 private static final Map<PlayerService.Track,Description> cache=Collections.synchronizedMap(new WeakHashMap<>());
 private static final ThreadLocal<android.icu.text.Transliterator> chinese=new ThreadLocal<>();
 private static final String VERSION_WORDS="live|现场|演唱会|cover|翻唱|remix|混音|\\bdj\\b|instrumental|伴奏|纯音乐|acoustic|不插电|sped|加速|变速|slowed|慢速|降速";
 private static final Pattern VERSION_PATTERN=Pattern.compile("(?i)(?:"+VERSION_WORDS+")");
 private static final Pattern DECORATION_WORD=Pattern.compile(
  "(?i)(?:\\b(?:4k|8k|2k|1080p|720p|60fps|120fps|hdr|hifi|hi-?res|flac|wav|ape|dsd|alac|mp3|aac|hq|hd|sq|hr|24bit|16bit|32bit|48khz|96khz|192khz|"
  +"official(?:\\s*(?:music\\s*)?video|\\s*audio|\\s*mv)?|music\\s*video|lyric\\s*video|lyrics?|audio|mv|pv|op|ed|ost|bgm|remaster(?:ed)?|ver\\.?|version|full|up主|vlog|shorts|youtube|tiktok|emo|dna)\\b"
  +"|杜比全景声|杜比|全景声|母带|臻品|空间音频|环绕|3d|8d|立体声|无损(?:音质)?|高音质|高码率|音质|高清|超清|极清|蓝光|修复|重制|"
  +"主题曲|插曲|片头曲|片尾曲|推广曲|完整版?|正式版?|纯享版?|原唱|原版|官方版?|字幕版?|歌词版?|动态歌词版?|滚动歌词|带歌词|自带歌词|"
  +"中字|双语|中日|中英|中文|日文|英文|国语|粤语|韩语|试听|片段|高潮版?|副歌|铃声|单曲循环|循环播放|循环|"
  +"每日推歌|每日一歌|每日分享|推歌|听歌|安利|宝藏(?:歌曲|音乐)?|私藏|自留|自用|收藏|分享|推荐|精选|歌单|合集|搬运|补档|重传|备份|转载|收录|"
  +"神曲|神仙|必听|必看|超好听|太好听了?|好听|听哭了?|泪目|破防|上头|洗脑|经典|怀旧|老歌|新歌|热歌|爆款|网红|抖音|"
  +"网易云|qq音乐|酷狗|酷我|汽水|b站|油管|音乐|歌曲|耳机福利|建议戴耳机|戴上耳机|耳机|深夜|晚安|夜晚|开车|车载|学习|工作|阅读|助眠|睡眠|运动|跑步|健身|"
  +"氛围感?|治愈|伤感|温柔|浪漫|甜歌|清新|夏日|冬天|雨天|青春|回忆杀?|童年|爷青回|前奏|黑胶|唱片|电台|纯人声)"
 );
 private static final Pattern BRACKET_GROUP=Pattern.compile("[【\\[（(]([^】\\]）)]{0,80})[】\\]）)]");
 private static final Pattern FEAT_TAIL=Pattern.compile("(?i)(?:\\s+[\\[(（]?\\s*(?:ft\\.?|feat\\.?|featuring)\\b.*$|\\s*[\\[(（]\\s*(?:ft\\.?|feat\\.?|featuring)\\b[^\\])）]*[\\])）])");
 private static final Pattern EXTENSION=Pattern.compile("(?i)\\.(?:mp3|flac|m4a|wav|ogg|aac|mp4|opus|ape|wma)$");
 private static final Pattern PART_INDEX=Pattern.compile("(?i)^(?:P0*[0-9]{1,4}|(?:EP|CD|DISC)\\s*0*[0-9]{1,3})(?=[\\s.:、_—–-]|[^\\x00-\\x7F])\\s*[.:、_—–-]*\\s*(.+)$");
 private static final Pattern EXPLICIT_INDEX=Pattern.compile("(?i)^(?:\\([0-9]{1,6}\\)|\\[[0-9]{1,6}\\]|【[0-9]{1,6}】|[0-9]{1,6}\\)|第[0-9]{1,6}[首曲]|(?:no\\.?|track)\\s*[0-9]{1,6}(?=[\\s.:、_—–-]|$)|#[0-9]{1,6}(?=[\\s.:、_—–-]|$))[\\s.:、_—–-]*(.+)$");
 private static final Pattern BARE_INDEX=Pattern.compile("^([0-9]{1,6})([.、_ —–-]+)(.+)$");
 private static final Pattern QUOTED_TITLE=Pattern.compile("(?:《([^》]{1,60})》|「([^」]{1,60})」|『([^』]{1,60})』|“([^”]{1,60})”|(?<![A-Za-z0-9])‘([^’]{1,60})’(?![A-Za-z0-9]))");
 private static final Pattern CLICKBAIT_START=Pattern.compile("(?i)^(?:\\d+\\s*(?:遍|次|年|首|万|w|小时|分钟)|一首|这首|那首|强烈|建议|真的|谁懂|适合|送给|关于|最近|今天|每天|永远|一起|如果|为什么|终于|还是|那些年).*");
 private static final class Candidate {
  final String title,artist;
  Candidate(String title,String artist){this.title=normalized(title);this.artist=artist;}
 }
 private static final class Description {
  final ArrayList<Candidate> candidates=new ArrayList<>();
  final String version;
  String artist;
  Description(String version,String artist){this.version=version;this.artist=artist;}
  void add(String title,String artist){
   Candidate candidate=new Candidate(title,artist);if(candidate.title.isEmpty())return;
   for(Candidate previous:candidates)if(previous.title.equals(candidate.title) && previous.artist.equals(candidate.artist))return;
   candidates.add(candidate);
  }
 }
 static String simple(String text){if(android.os.Build.VERSION.SDK_INT>=29)try{android.icu.text.Transliterator t=chinese.get();if(t==null){t=android.icu.text.Transliterator.getInstance("Traditional-Simplified");chinese.set(t);}return t.transliterate(text);}catch(Exception ignored){}return text;}
 private static String canonical(String text){return simple(java.text.Normalizer.normalize(text==null?"":text,java.text.Normalizer.Form.NFKC)).replaceAll("[\\p{Cf}]","").replaceAll("[\\p{Z}\\s]+"," ").trim();}
 static String normalized(String text){return canonical(text).toLowerCase(Locale.ROOT).replaceAll("[\\p{P}\\p{Z}\\s]","");}

 static boolean isDecoration(String text){
  if(text==null)return false;
  String s=canonical(text);
  if(s.isEmpty() || VERSION_PATTERN.matcher(s).find())return false;
  if(s.matches("(?i)^(?:P0*[0-9]{1,4}|(?:EP|CD|DISC)\\s*0*[0-9]{1,3})$"))return true;
  Matcher m=DECORATION_WORD.matcher(s);
  if(!m.find())return false;
  String rest=m.replaceAll(" ").replaceAll("[\\p{P}\\p{Z}\\s\\d+]","").trim();
  return rest.isEmpty();
 }

 static boolean isClickbaitPrefix(String text){
  if(text==null)return true;
  String s=canonical(text);
  if(s.isEmpty())return true;
  if(isDecoration(s))return true;
  if(s.matches(".*[!！?？].*") || s.length()>14)return true;
  return CLICKBAIT_START.matcher(s).matches();
 }

 private static String stripBracketDecorations(String s){
  Matcher m=BRACKET_GROUP.matcher(s);
  StringBuffer sb=new StringBuffer();
  while(m.find()){
   String inner=m.group(1).trim();
   boolean hasVer=VERSION_PATTERN.matcher(inner).find();
   boolean isPart=inner.matches("(?i)^(?:P0*[0-9]{1,4}|(?:EP|CD|DISC)\\s*0*[0-9]{1,3})$");
   boolean remove=!hasVer && (isPart || DECORATION_WORD.matcher(inner).find() || inner.isEmpty());
   m.appendReplacement(sb,remove?" ":Matcher.quoteReplacement(m.group(0)));
  }
  m.appendTail(sb);
  return sb.toString();
 }

 private static String stripPipeSegments(String s){
  if(!s.contains("|") && !s.contains("｜"))return s;
  String[] segs=s.split("\\s*[|｜]\\s*");
  if(segs.length<=1)return s;
  ArrayList<String> kept=new ArrayList<>();
  for(String seg:segs){
   String t=seg.trim();
   if(t.isEmpty() || isDecoration(t))continue;
   if(t.matches(".*[!！?？].*") && segs.length>1)continue;
   kept.add(t);
  }
  if(kept.isEmpty())return s.replaceAll("[|｜]"," ").trim();
  if(kept.size()==1)return kept.get(0);
  for(String t:kept){
   if(QUOTED_TITLE.matcher(t).find() || t.matches(".*\\s+[-—–]\\s+.*"))return t;
  }
  return String.join(" ",kept);
 }

 static String stripDecorations(String text){
  String result=canonical(text);
  for(int i=0;i<5;i++){
   String previous=result;
   result=EXTENSION.matcher(result).replaceFirst("").trim();
   result=FEAT_TAIL.matcher(result).replaceAll("").trim();
   result=stripBracketDecorations(result).replaceAll("\\s+"," ").trim();
   result=stripPipeSegments(result);
   Matcher part=PART_INDEX.matcher(result);
   Matcher explicit=EXPLICIT_INDEX.matcher(result);
   Matcher bare=BARE_INDEX.matcher(result);
   if(part.matches())result=part.group(1).trim();
   else if(explicit.matches())result=explicit.group(1).trim();
   else if(bare.matches()){
    String number=bare.group(1),separator=bare.group(2),rest=bare.group(3).trim();
    boolean padded=number.length()>1 && number.charAt(0)=='0';
    // "7 Years", "99 Luftballons" and "1-800-273-8255" are titles, not indexes.
    if(padded || (!separator.trim().isEmpty() && !rest.isEmpty() && (!Character.isDigit(rest.charAt(0)) || rest.matches(".*\\p{L}.*"))))result=rest;
   }
   int colon=result.indexOf('：');
   if(colon<0)colon=result.indexOf(':');
   if(colon>0 && colon<result.length()-1){
    String head=result.substring(0,colon).trim(),tail=result.substring(colon+1).trim();
    if(isClickbaitPrefix(head) && !tail.isEmpty())result=tail;
   }
   String[] leadDash=result.split("\\s*[-—–]\\s*",2);
   if(leadDash.length==2 && !leadDash[1].trim().isEmpty() && isDecoration(leadDash[0].trim())){
    result=leadDash[1].trim();
   }
   String[] spLead=result.split("\\s+",2);
   if(spLead.length==2 && !spLead[1].trim().isEmpty() && isDecoration(spLead[0])){
    result=spLead[1].trim();
   }
   String[] words=result.split("\\s+");
   if(words.length>1){
    int end=words.length;
    while(end>1 && isDecoration(words[end-1]))end--;
    if(end<words.length){
     StringBuilder sb=new StringBuilder();
     for(int k=0;k<end;k++){if(k>0)sb.append(' ');sb.append(words[k]);}
     result=sb.toString();
    }
   }
   if(result.equals(previous))break;
  }
  return result.replaceAll("\\s+"," ").trim();
 }

 private static String clean(String text){
  return stripDecorations(text);
 }

 static String version(String text){String s=canonical(text).toLowerCase(Locale.ROOT);StringBuilder v=new StringBuilder();String[][] kinds={{"live","live|现场|演唱会"},{"cover","cover|翻唱"},{"remix","remix|混音"},{"dj","\\bdj\\b"},{"instrumental","instrumental|伴奏|纯音乐"},{"acoustic","acoustic|不插电"},{"speed","sped|加速|变速"},{"slow","slowed|慢速|降速"}};for(String[] kind:kinds)if(Pattern.compile(kind[1]).matcher(s).find())v.append(kind[0]).append('/');return v.toString();}
 private static boolean genericArtist(String artist){return artist.isEmpty() || artist.startsWith("B站") || artist.startsWith("YouTube") || artist.equals("本地音乐") || artist.equals("网络直链") || artist.equals("未知歌手");}
 private static boolean plausibleArtist(String artist){return !normalized(artist).isEmpty() && artist.length()<=40 && !artist.matches("[0-9\\p{P}\\s]+") && version(artist).isEmpty() && !isDecoration(artist);}

 private static String cleanExtractedArtist(String raw){
  if(raw==null)return "";
  String s=DECORATION_WORD.matcher(stripBracketDecorations(raw)).replaceAll(" ");
  s=s.replaceAll("[【】\\[\\]：:，,。、|｜~；;!！?？\"“”'‘’\\s—–-]+"," ").trim();
  s=DECORATION_WORD.matcher(s).replaceAll(" ").replaceAll("\\s+"," ").trim();
  return s;
 }

 private static String extractArtistBeforeQuote(String rawBefore){
  if(rawBefore==null || rawBefore.trim().isEmpty())return "";
  String s=stripBracketDecorations(rawBefore);
  int lastBreak=-1;
  for(int i=0;i<s.length();i++){
   char ch=s.charAt(i);
   if("!！?？,，。、|｜~；;:：".indexOf(ch)>=0)lastBreak=i;
  }
  if(lastBreak>=0 && lastBreak+1<s.length())s=s.substring(lastBreak+1);
  int de=s.lastIndexOf('的');
  if(de>=0 && de+1<s.length())s=s.substring(de+1);
  String cand=cleanExtractedArtist(s);
  if(cand.isEmpty() || isClickbaitPrefix(cand) || !plausibleArtist(cand))return "";
  return cand;
 }

 private static Description describe(PlayerService.Track track){
  Description cached=cache.get(track);if(cached!=null)return cached;
  String title=clean(track.title),artist=canonical(track.artist);
  if(genericArtist(artist))artist="";
  Description value=new Description(version(track.title),artist);
  for(int loop=0;loop<3;loop++){
   Matcher bracket=Pattern.compile("^[【\\[]([^】\\]]{1,50})[】\\]]\\s*(.+)$").matcher(title);
   if(!bracket.matches())break;
   String br=bracket.group(1).trim(),rest=bracket.group(2).trim();
   if(isClickbaitPrefix(br) || rest.matches(".*(?:\\s*[-—–]\\s*|[《「『“]).*")){
    title=clean(rest);
   }else break;
  }
  Matcher quoted=QUOTED_TITLE.matcher(title);
  Matcher bracket=Pattern.compile("^[【\\[]([^】\\]]{1,40})[】\\]]\\s*(.+)$").matcher(title);
  if(quoted.find()){
   String qTitle="";
   for(int g=1;g<=5;g++)if(quoted.group(g)!=null){qTitle=quoted.group(g);break;}
   String beforeArtist=extractArtistBeforeQuote(title.substring(0,quoted.start()));
   String afterRaw=title.substring(quoted.end()).replaceAll("^[\\s:：\\-—–|｜/]+","");
   String afterArtist=cleanExtractedArtist(afterRaw);
   if(afterArtist.isEmpty() || isClickbaitPrefix(afterArtist) || !plausibleArtist(afterArtist))afterArtist="";
   String inferred=artist;
   if(inferred.isEmpty())inferred=!beforeArtist.isEmpty()?beforeArtist:afterArtist;
   value.add(qTitle,inferred);value.artist=inferred;
  }else if(bracket.matches() && plausibleArtist(bracket.group(1)) && !isClickbaitPrefix(bracket.group(1)) && (artist.isEmpty() || normalized(artist).equals(normalized(bracket.group(1))))){
   String inferred=artist.isEmpty()?bracket.group(1):artist;
   value.add(bracket.group(2),inferred);value.artist=inferred;
  }else{
   String[] rawParts=title.split("\\s*[-—–]\\s*",4);
   ArrayList<String> segs=new ArrayList<>();
   for(String rp:rawParts){
    String st=rp.trim();
    if(!st.isEmpty())segs.add(st);
   }
   if(segs.size()>=3){
    ArrayList<String> kept=new ArrayList<>();
    for(String st:segs){
     if(!isClickbaitPrefix(st))kept.add(st);
    }
    if(kept.size()>=2)segs=kept;
   }
   if(segs.size()>=2){
    String left=segs.get(0),right=segs.get(1);
    if(!artist.isEmpty()){
     if(normalized(left).equals(normalized(artist)))value.add(right,artist);
     else if(normalized(right).equals(normalized(artist)))value.add(left,artist);
    }else{
     if(plausibleArtist(left)){
      value.add(right,left);
      // Bare English "Love-Story" is ambiguous; don't recommend a made-up singer.
      if(left.indexOf(' ')>=0 || left.matches(".*[^\\x00-\\x7F].*") || title.matches(".*\\s[-—–].*|.*[-—–]\\s.*"))value.artist=left;
     }
     if(plausibleArtist(right)){
      value.add(left,right);
      if(value.artist.isEmpty() && (right.indexOf(' ')>=0 || right.matches(".*[^\\x00-\\x7F].*") || title.matches(".*\\s[-—–].*|.*[-—–]\\s.*")))value.artist=right;
     }
    }
   }
  }
  // A dash may belong to the song title. Retain that interpretation as well.
  value.add(title,artist);cache.put(track,value);return value;
 }
 public static String musicArtist(PlayerService.Track track){String a=describe(track).artist.trim();return a.length()<=40?a:"";}
 private static boolean matches(Candidate x,Candidate y,PlayerService.Track a,PlayerService.Track b){
  if(!x.title.equals(y.title))return false;
  boolean known=!x.artist.isEmpty() && !y.artist.isEmpty();
  if(known){boolean overlap=false;for(String one:x.artist.split("[&、,，/]"))for(String two:y.artist.split("[&、,，/]"))if(!normalized(one).isEmpty() && normalized(one).equals(normalized(two)))overlap=true;if(!overlap)return false;}
  if(a.expectedMs>0 && b.expectedMs>0)return Math.abs((long)a.expectedMs-b.expectedMs)<=(known?10000:4000);
  return known;
 }
 public static boolean possibleDuplicate(PlayerService.Track a,PlayerService.Track b){
  if(a.url.equals(b.url))return true;
  Description x=describe(a),y=describe(b);if(!x.version.equals(y.version))return false;
  for(Candidate one:x.candidates)for(Candidate two:y.candidates)if(matches(one,two,a,b))return true;
  return false;
 }
 public static ArrayList<PlayerService.Track[]> duplicatePairs(List<PlayerService.Track> saved){
  Map<String,ArrayList<PlayerService.Track>> buckets=new HashMap<>();ArrayList<PlayerService.Track[]> pairs=new ArrayList<>();
  for(PlayerService.Track track:saved){
   Description identity=describe(track);LinkedHashSet<String> keys=new LinkedHashSet<>();
   for(Candidate candidate:identity.candidates)keys.add(candidate.title+"|"+identity.version);
   PlayerService.Track match=null;
   for(String key:keys){ArrayList<PlayerService.Track> bucket=buckets.get(key);if(bucket!=null)match=findDuplicate(track,bucket);if(match!=null)break;}
   if(match!=null)pairs.add(new PlayerService.Track[]{track,match});
   // Keep matched rows too: a later row may match their duration/artist more closely.
   for(String key:keys){ArrayList<PlayerService.Track> bucket=buckets.get(key);if(bucket==null){bucket=new ArrayList<>();buckets.put(key,bucket);}bucket.add(track);}
  }
  return pairs;
 }
 public static PlayerService.Track findDuplicate(PlayerService.Track track,List<PlayerService.Track> saved){for(PlayerService.Track other:saved)if(!other.url.equals(track.url) && possibleDuplicate(track,other))return other;return null;}
}
