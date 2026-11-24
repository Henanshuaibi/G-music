package cn.pulse.player;
import android.content.Context;
import android.media.*;
import android.net.Uri;
import android.os.Build;
import java.util.*;
/**
 * USB 独占模式：Android 14 (API 34) 起，通过 AudioMixerAttributes 的 MIXER_BEHAVIOR_BIT_PERFECT
 * 让 USB 解码器以音源原始格式直出，绕过系统混音与重采样。低版本或不支持的设备保持普通输出。
 */
public final class UsbExclusive {
 private UsbExclusive(){}
 static final AudioAttributes MEDIA=new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build();
 public static boolean enabled(Context c){return c.getSharedPreferences("playback",0).getBoolean("usbExclusive",false);}
 public static void setEnabled(Context c,boolean on){c.getSharedPreferences("playback",0).edit().putBoolean("usbExclusive",on).apply();}
 public static boolean platformSupported(){return Build.VERSION.SDK_INT>=34;}
 static boolean isUsb(int type){return type==AudioDeviceInfo.TYPE_USB_HEADSET || type==AudioDeviceInfo.TYPE_USB_DEVICE;}
 static AudioDeviceInfo usbOutput(AudioManager audio){for(AudioDeviceInfo d:audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS))if(isUsb(d.getType()))return d;return null;}
 /** Pure ranking: same sample rate as the song first, then 16-bit PCM (MediaPlayer's usual output), then stereo. */
 static int score(int rate,int encoding,int channels,int wantRate){
  int s=0;if(wantRate>0){if(rate==wantRate)s+=100000;else if(rate>0)s-=Math.min(90000,Math.abs(rate-wantRate)/10);}
  if(encoding==AudioFormat.ENCODING_PCM_16BIT)s+=100;if(channels==2)s+=10;return s;
 }
 /** candidates: {sampleRate, encoding, channelCount}; returns chosen index or -1. */
 static int pick(int[][] candidates,int wantRate){int best=-1,bestScore=Integer.MIN_VALUE;for(int i=0;i<candidates.length;i++){int s=score(candidates[i][0],candidates[i][1],candidates[i][2],wantRate);if(s>bestScore){bestScore=s;best=i;}}return best;}
 static String encodingName(int e){switch(e){case AudioFormat.ENCODING_PCM_16BIT:return "16bit";case AudioFormat.ENCODING_PCM_24BIT_PACKED:return "24bit";case AudioFormat.ENCODING_PCM_32BIT:return "32bit";case AudioFormat.ENCODING_PCM_FLOAT:return "32bit float";case AudioFormat.ENCODING_PCM_8BIT:return "8bit";default:return "编码"+e;}}
 static String rateName(int rate){return (rate%1000==0?String.valueOf(rate/1000):String.format(Locale.US,"%.1f",rate/1000f))+"kHz";}
 static String formatName(int rate,int encoding,int channels){return rateName(rate)+" / "+encodingName(encoding)+(channels==2?" / 立体声":channels>0?" / "+channels+"声道":"");}
 /** Reads the song's sample rate off the main thread; 0 when unknown. */
 static int probeRate(Context context,String source,Map<String,String> headers){
  MediaExtractor ex=new MediaExtractor();
  try{ex.setDataSource(context,Uri.parse(source),headers);for(int i=0;i<ex.getTrackCount();i++){MediaFormat f=ex.getTrackFormat(i);String mime=f.getString(MediaFormat.KEY_MIME);if(mime!=null && mime.startsWith("audio/") && f.containsKey(MediaFormat.KEY_SAMPLE_RATE))return f.getInteger(MediaFormat.KEY_SAMPLE_RATE);}}
  catch(Exception ignored){}finally{try{ex.release();}catch(Exception ignored){}}
  return 0;
 }
 /** Applies the preference before MediaPlayer opens its output. Returns a status line for the UI. */
 static String apply(AudioManager audio,int wantRate){if(!platformSupported())return "需要 Android 14 及以上，当前按普通模式播放";try{return Api34.apply(audio,wantRate);}catch(RuntimeException e){return "独占输出设置失败，按普通模式播放";}}
 static void clear(AudioManager audio){if(platformSupported())try{Api34.clear(audio);}catch(RuntimeException ignored){}}
 public static String describe(AudioManager audio,boolean on,String last){
  StringBuilder b=new StringBuilder();
  b.append("当前：").append(on?"已开启":"未开启").append("\n");
  if(!platformSupported())b.append("系统：Android ").append(Build.VERSION.RELEASE).append("，需要 Android 14 及以上才能独占 USB 输出。\n");
  else try{b.append(Api34.deviceInfo(audio));}catch(RuntimeException e){b.append("读取 USB 设备信息失败\n");}
  if(last!=null && !last.isEmpty())b.append("最近一次：").append(last).append("\n");
  b.append("\n说明：开启后 G music 以歌曲原始采样率直接输出到 USB 解码器/耳放，不经过系统混音和重采样。播放期间其他应用和通知声音会被静音；系统音量键可能不再生效，声音按满幅输出，请先把解码器或耳放的音量调低再播放。切换开关会从当前位置重新载入歌曲。");
  return b.toString();
 }
 static final class Api34 {
  static String apply(AudioManager audio,int wantRate){
   AudioDeviceInfo d=usbOutput(audio);if(d==null)return "未检测到 USB 音频设备，按普通模式播放";
   List<AudioMixerAttributes> all=audio.getSupportedMixerAttributes(d);ArrayList<AudioMixerAttributes> perfect=new ArrayList<>();
   for(AudioMixerAttributes m:all)if(m.getMixerBehavior()==AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT)perfect.add(m);
   if(perfect.isEmpty())return "此设备或系统不支持 USB 独占（bit-perfect），按普通模式播放";
   int[][] c=new int[perfect.size()][];for(int i=0;i<c.length;i++){AudioFormat f=perfect.get(i).getFormat();c[i]=new int[]{f.getSampleRate(),f.getEncoding(),f.getChannelCount()};}
   int chosen=pick(c,wantRate);AudioMixerAttributes m=perfect.get(chosen);
   if(!audio.setPreferredMixerAttributes(MEDIA,d,m))return "系统拒绝了独占输出请求，按普通模式播放";
   String fmt=formatName(c[chosen][0],c[chosen][1],c[chosen][2]);
   String note=wantRate>0 && c[chosen][0]!=wantRate?"（歌曲为 "+rateName(wantRate)+"，设备没有相同采样率）":"";
   return "USB 独占 "+fmt+note+" · "+d.getProductName();
  }
  static void clear(AudioManager audio){for(AudioDeviceInfo d:audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS))if(isUsb(d.getType()))try{audio.clearPreferredMixerAttributes(MEDIA,d);}catch(RuntimeException ignored){}}
  static String deviceInfo(AudioManager audio){
   AudioDeviceInfo d=usbOutput(audio);if(d==null)return "USB 设备：未检测到，请插入 USB 解码器 / 耳放（OTG）。\n";
   StringBuilder b=new StringBuilder("USB 设备：").append(d.getProductName()).append("\n");
   TreeSet<String> formats=new TreeSet<>();for(AudioMixerAttributes m:audio.getSupportedMixerAttributes(d))if(m.getMixerBehavior()==AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT){AudioFormat f=m.getFormat();formats.add(formatName(f.getSampleRate(),f.getEncoding(),f.getChannelCount()));}
   if(formats.isEmpty())b.append("独占支持：此设备或系统未提供 bit-perfect 输出，开启后仍按普通模式播放。\n");
   else{b.append("可独占格式：");int n=0;for(String s:formats){if(n++>0)b.append("、");b.append(s);}b.append("\n");}
   AudioMixerAttributes cur=audio.getPreferredMixerAttributes(MEDIA,d);
   if(cur!=null){AudioFormat f=cur.getFormat();b.append("正在使用：").append(formatName(f.getSampleRate(),f.getEncoding(),f.getChannelCount())).append(cur.getMixerBehavior()==AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT?" 独占":"").append("\n");}
   return b.toString();
  }
 }
}
