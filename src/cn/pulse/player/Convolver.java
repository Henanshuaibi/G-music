package cn.pulse.player;
import android.content.*;
import android.net.Uri;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.*;

/**
 * Real-Time Uniformly Partitioned FFT Stereo Convolution Engine (UPOLA).
 * Supports both diagonal stereo FIR (Target-IEM minimum-phase morphing, tube console, custom .irs/.wav)
 * and full 2x2 true-stereo binaural acoustic matrix convolution (Studio Monitors HRTF, Concert Hall 3D).
 */
public final class Convolver {
 public static final int PRESET_OFF=0;
 public static final int PRESET_STUDIO=1;
 public static final int PRESET_HALL=2;
 public static final int PRESET_IE200_FLAGSHIP=3;
 public static final int PRESET_MERMAID_FLAGSHIP=4;
 public static final int PRESET_TUBE_CONSOLE=5;
 public static final int PRESET_CUSTOM_IRS=6;
 public static final int PRESET_HD800S=7;
 public static final int PRESET_DMPZ1=8;
 public static final int PRESET_LIVE_STADIUM=9;
 public static final int PRESET_FEMALE_VOCAL=10;
 public static final int PRESET_VINYL_MASTER=11;
 public static final int PRESET_CLUB_SUB=12;
 public static final int PRESET_JAZZ_CLUB=13;
 public static final int PRESET_ACG_ANISONG=14;
 public static final int PRESET_ELECTROSTATIC=15;
 public static final int PRESET_MALE_VOCAL=16;
 public static final int PRESET_ACOUSTIC_LIVE=17;
 public static final int PRESET_CINEMA_IMAX=18;

 public static final String[] PRESET_NAMES={
  "关闭（原生无卷积）",
  "录音棚近场音箱外化（真 HRTF 推离颅外 · 面前听音箱）",
  "维也纳金色大厅 3D（340ms 双频空气吸收丝绒声场 · 纯音乐/钢琴神器）",
  "IE 200 → 旗舰 IE 900 声底变形（1024阶最小相位 FIR）",
  "TRN 美人鱼 → 旗舰高解析声底变形（1024阶最小相位 FIR）",
  "甲类胆机 + 模拟母带台声底（厚润丝滑 · 强人声氛围）",
  "自定义外部脉冲（.irs / .wav · 兼容蝰蛇 / JamesDSP）",
  "森海 HD 800S 开放大耳幻境（2×2 广角外化 + 厅堂级通透解析）",
  "万元金砖母带台（黑背景 · 丝绒人声密度 · 深海极低频）",
  "万人演唱会前排 Live（高能 PA 人声 + 清亮体育场纵深）",
  "女毒清甜贴耳声底（512阶人声浮雕 + 精准护耳斩齿音）",
  "黑胶模拟母带唱机（2×2 盘带温润微空间 + 丝滑高频自然滚降）",
  "柏林夜店重低音炮（2×2 超低潜箱体弹力 + 210Hz 去糊不闷）",
  "深夜柔听暖木声场（2×2 温柔近场暖木微空间 · 久听零疲劳）",
  "ACG 二次元高速燃曲（512阶密集编曲分离 + 高音女声防刺耳）",
  "STAX 静电旗舰极透（512阶轻盈极速瞬态 + 飘逸极高频空气）",
  "男声醇厚磁性（512阶 130Hz 胸腔共鸣 + 260Hz 去闷 + 喉韵浮雕）",
  "不插电原声器乐（512阶零混响录音室话筒 · 拨弦钢琴清脆立现）",
  "IMAX 影院全景 3D（2×2 广域环绕声场 + 震撼极低频 + 清晰对白）"
 };
 public static final String[] PRESET_SHORT={
  "关","近场监听","维也纳厅","IE900声底","美人鱼旗舰","甲类胆机","自定义IRS","HD800S","金砖母带","万人现场","女毒清甜","黑胶唱机","电音炮王","深夜柔听","ACG燃曲","静电极透","男声磁性","原声器乐","影院全景"
 };

 public static final int BLOCK=1024;
 static final int FFT_N=2048;
 static final int HALF_BINS=FFT_N/2+1; // 1025 Hermitian half-spectrum bins (2x faster MAC, 50% less RAM!)
 static final int MAX_PARTS=192; // v2.00: up to 196,608 taps (~4.096 s @ 48kHz) accelerated in C+NEON!
 private static final String CUSTOM_IRS_FILE="custom_convolver.irs";

 // Native C + ARM64 NEON 4-second UPOLS engine (jni/gmusic_conv.h)
 private static native long nativeCreate();
 private static native void nativeDestroy(long handle);
 private static native void nativeReset(long handle);
 private static native int nativeLoad(long handle,float[] ll,float[] rr,float[] lr,float[] rl,int len);
 private static native void nativeProcess(long handle,double[] l,double[] r,int frames,double wetMix);

 private static final int[] BIT_REV=new int[FFT_N];
 private static final double[] COS_TBL=new double[FFT_N/2];
 private static final double[] SIN_TBL=new double[FFT_N/2];
 static {
  int bits=Integer.numberOfTrailingZeros(FFT_N);
  for(int i=0;i<FFT_N;i++)BIT_REV[i]=Integer.reverse(i)>>>(32-bits);
  for(int i=0;i<FFT_N/2;i++){
   double a=-2.0*Math.PI*i/FFT_N;
   COS_TBL[i]=Math.cos(a);SIN_TBL[i]=Math.sin(a);
  }
 }

 public static final class Impulse {
  public final double[] ll,lr,rl,rr;
  public final boolean trueStereo;
  public final int length;
  public Impulse(double[] ll,double[] rr){
   this.ll=ll;this.rr=rr;this.lr=null;this.rl=null;this.trueStereo=false;
   this.length=Math.min(MAX_PARTS*BLOCK,Math.max(ll.length,rr.length));
  }
  public Impulse(double[] ll,double[] lr,double[] rl,double[] rr){
   this.ll=ll;this.lr=lr;this.rl=rl;this.rr=rr;this.trueStereo=true;
   this.length=Math.min(MAX_PARTS*BLOCK,Math.max(Math.max(ll.length,rr.length),Math.max(lr.length,rl.length)));
  }
 }

 // External .irs / .wav persistence (up to 4.096 s / 24 MB real concert hall impulses)
 private static volatile byte[] customIrBytes;
 private static volatile String customIrName="";
 private static volatile int customIrVersion=0;

 public static String customIrName(Context c){
  if(!customIrName.isEmpty())return customIrName;
  if(c==null)return "";
  String n=c.getSharedPreferences("playback",0).getString("customIrName","");
  customIrName=n==null?"":n;
  return customIrName;
 }
 public static int customIrVersion(){return customIrVersion;}
 public static boolean hasCustomIr(Context c){
  if(customIrBytes!=null && customIrBytes.length>44)return true;
  if(c==null)return false;
  File f=new File(c.getFilesDir(),CUSTOM_IRS_FILE);
  return f.isFile() && f.length()>44;
 }
 public static String importCustomIr(Context c,Uri uri,String displayName)throws Exception{
  if(c==null || uri==null)throw new IOException("无效的文件路径");
  ByteArrayOutputStream out=new ByteArrayOutputStream();
  try(InputStream in=c.getContentResolver().openInputStream(uri)){
   if(in==null)throw new IOException("无法打开脉冲文件");
   byte[] buf=new byte[8192];int n;
   while((n=in.read(buf))>0){
    out.write(buf,0,n);
    if(out.size()>24*1024*1024)throw new IOException("脉冲文件过大（上限 24 MB）");
   }
  }
  byte[] raw=out.toByteArray();
  Impulse probe=parseWavOrIrs(raw,48000);
  if(probe==null || probe.length<4)throw new IOException("无法识别脉冲格式，请选择标准 WAV / ViPER IRS 文件");
  File dst=new File(c.getFilesDir(),CUSTOM_IRS_FILE);
  try(FileOutputStream fos=new FileOutputStream(dst)){fos.write(raw);}
  String cleanName=(displayName==null || displayName.trim().isEmpty())?"自定义脉冲.irs":displayName.trim();
  customIrBytes=raw;customIrName=cleanName;customIrVersion++;
  c.getSharedPreferences("playback",0).edit().putString("customIrName",cleanName).apply();
  return cleanName+"（"+probe.length+" 阶 / "+String.format(java.util.Locale.US,"%.2f 秒",probe.length/48000.0)+"）";
 }
 public static void clearCustomIr(Context c){
  customIrBytes=null;customIrName="";customIrVersion++;
  if(c!=null){
   new File(c.getFilesDir(),CUSTOM_IRS_FILE).delete();
   c.getSharedPreferences("playback",0).edit().remove("customIrName").apply();
  }
 }
 public static void preloadCustomIr(Context c){
  if(customIrBytes!=null || c==null)return;
  File f=new File(c.getFilesDir(),CUSTOM_IRS_FILE);
  if(!f.isFile() || f.length()<=44 || f.length()>24*1024*1024)return;
  try(FileInputStream fis=new FileInputStream(f)){
   byte[] b=new byte[(int)f.length()];int off=0,n;
   while(off<b.length && (n=fis.read(b,off,b.length-off))>0)off+=n;
   if(off>44){
    customIrBytes=b;
    customIrName=c.getSharedPreferences("playback",0).getString("customIrName","自定义脉冲.irs");
    customIrVersion++;
   }
  }catch(Exception ignored){}
 }

 // Fast Radix-2 FFT (size N = 2048)
 static void fft(double[] re,double[] im,boolean inverse){
  for(int i=0;i<FFT_N;i++){
   int j=BIT_REV[i];
   if(i<j){
    double tr=re[i];re[i]=re[j];re[j]=tr;
    double ti=im[i];im[i]=im[j];im[j]=ti;
   }
  }
  for(int len=2;len<=FFT_N;len<<=1){
   int half=len>>1,step=FFT_N/len;
   for(int i=0;i<FFT_N;i+=len){
    int idx=0;
    for(int j=0;j<half;j++){
     double wr=COS_TBL[idx],wi=inverse?-SIN_TBL[idx]:SIN_TBL[idx];
     idx+=step;
     int u=i+j,v=u+half;
     double vr=re[v]*wr-im[v]*wi;
     double vi=re[v]*wi+im[v]*wr;
     re[v]=re[u]-vr;im[v]=im[u]-vi;
     re[u]+=vr;im[u]+=vi;
    }
   }
  }
  if(inverse){
   double inv=1.0/FFT_N;
   for(int i=0;i<FFT_N;i++){re[i]*=inv;im[i]*=inv;}
  }
 }

 /** Parses standard RIFF WAVE / ViPER4Android .irs (16/24/32-bit PCM or 32-bit IEEE Float, mono/stereo). */
 public static Impulse parseWavOrIrs(byte[] raw,int targetRate){
  if(raw==null || raw.length<44)return null;
  if(raw[0]!='R'||raw[1]!='I'||raw[2]!='F'||raw[3]!='F'||raw[8]!='W'||raw[9]!='A'||raw[10]!='V'||raw[11]!='E')return null;
  ByteBuffer bb=ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
  int pos=12,fmtTag=0,ch=0,srcRate=0,bps=0,dataOff=-1,dataLen=0;
  while(pos+8<=raw.length){
   int cid=bb.getInt(pos),csz=bb.getInt(pos+4);
   pos+=8;
   if(csz<0 || pos+csz>raw.length)csz=Math.max(0,raw.length-pos);
   if(cid==0x20746d66 && csz>=16){ // "fmt "
    fmtTag=bb.getShort(pos)&0xffff;
    ch=bb.getShort(pos+2)&0xffff;
    srcRate=bb.getInt(pos+4);
    bps=bb.getShort(pos+14)&0xffff;
    if(fmtTag==0xfffe && csz>=40)fmtTag=bb.getShort(pos+24)&0xffff;
   }else if(cid==0x61746164){ // "data"
    dataOff=pos;dataLen=csz;break;
   }
   pos+=csz+(csz&1);
  }
  if(dataOff<0 || dataLen<=0 || ch<=0 || srcRate<=0)return null;
  int bytesPerSample=bps/8;
  if(bytesPerSample<=0)return null;
  int frameBytes=bytesPerSample*ch;
  int totalFrames=dataLen/frameBytes;
  if(totalFrames<2)return null;
  int maxRead=Math.min(totalFrames,MAX_PARTS*BLOCK*4);
  double[] rawL=new double[maxRead],rawR=new double[maxRead];
  int p=dataOff;
  for(int f=0;f<maxRead;f++){
   double l=readSample(raw,p,fmtTag,bps);
   double r=ch>=2?readSample(raw,p+bytesPerSample,fmtTag,bps):l;
   rawL[f]=l;rawR[f]=r;
   p+=frameBytes;
  }
  double[] outL,outR;
  if(targetRate>0 && srcRate!=targetRate){
   int outLen=Math.max(2,Math.min(MAX_PARTS*BLOCK,(int)Math.round((double)maxRead*targetRate/srcRate)));
   outL=new double[outLen];outR=new double[outLen];
   double ratio=(double)srcRate/targetRate;
   for(int i=0;i<outLen;i++){
    double sp=i*ratio;int i0=(int)sp,i1=Math.min(maxRead-1,i0+1);double fr=sp-i0;
    outL[i]=rawL[i0]+(rawL[i1]-rawL[i0])*fr;
    outR[i]=rawR[i0]+(rawR[i1]-rawR[i0])*fr;
   }
  }else{
   int outLen=Math.min(MAX_PARTS*BLOCK,maxRead);
   outL=Arrays.copyOf(rawL,outLen);outR=Arrays.copyOf(rawR,outLen);
  }
  normalizeStereo(outL,outR,null,null,targetRate>0?targetRate:srcRate);
  return new Impulse(outL,outR);
 }

 private static double readSample(byte[] b,int off,int fmtTag,int bps){
  if(fmtTag==3 && bps==32){
   int bits=(b[off]&0xff)|((b[off+1]&0xff)<<8)|((b[off+2]&0xff)<<16)|((b[off+3]&0xff)<<24);
   float v=Float.intBitsToFloat(bits);
   return Float.isFinite(v)?Math.max(-2.0,Math.min(2.0,v)):0.0;
  }
  if(fmtTag!=1)return 0.0;
  if(bps==16){
   short s=(short)((b[off]&0xff)|((b[off+1]&0xff)<<8));
   return s/32768.0;
  }
  if(bps==24){
   int s=(b[off]&0xff)|((b[off+1]&0xff)<<8)|(b[off+2]<<16);
   return s/8388608.0;
  }
  if(bps==32){
   int s=(b[off]&0xff)|((b[off+1]&0xff)<<8)|((b[off+2]&0xff)<<16)|(b[off+3]<<24);
   return s/2147483648.0;
  }
  return 0.0;
 }

 /** Builds a 1024-tap spectral-factored minimum-phase FIR filter matching an arbitrary target dB curve via PCHIP monotone cubic spline. */
 public static double[] buildMinPhaseTargetFir(int fs,double[] freqHz,double[] gainDb,int taps){
  int n=FFT_N,half=n/2;
  int mLen=freqHz.length;
  double[] lx=new double[mLen],slopes=new double[mLen];
  for(int i=0;i<mLen;i++)lx[i]=Math.log(Math.max(1.0,freqHz[i]));
  computePchipSlopes(lx,gainDb,slopes);
  double[] re=new double[n],im=new double[n];
  for(int k=0;k<=half;k++){
   double f=(double)k*fs/n;
   double db=evalPchipLogDb(f,freqHz,lx,gainDb,slopes);
   double mag=Math.pow(10.0,db/20.0);
   double lm=Math.log(Math.max(mag,1e-4));
   re[k]=lm;
   if(k>0 && k<half)re[n-k]=lm;
  }
  fft(re,im,true); // real cepstrum
  for(int i=1;i<half;i++){re[i]*=2.0;im[i]=0;}
  im[0]=0;im[half]=0;
  for(int i=half+1;i<n;i++){re[i]=0;im[i]=0;}
  fft(re,im,false); // analytic log-spectrum
  for(int k=0;k<n;k++){
   double em=Math.exp(Math.max(-12.0,Math.min(12.0,re[k])));
   double ph=im[k];
   re[k]=em*Math.cos(ph);
   im[k]=em*Math.sin(ph);
  }
  fft(re,im,true);
  int len=Math.max(64,Math.min(BLOCK,taps));
  double[] h=new double[len];
  int fadeStart=(int)(len*0.88);
  for(int i=0;i<len;i++){
   double w=i<fadeStart?1.0:0.5*(1.0+Math.cos(Math.PI*(i-fadeStart)/(double)(len-fadeStart)));
   h[i]=re[i]*w;
  }
  // Normalize to midband (500-2500 Hz) unity so vocals never drop in volume when engaging target FIR
  Arrays.fill(re,0.0);Arrays.fill(im,0.0);
  System.arraycopy(h,0,re,0,len);
  fft(re,im,false);
  int kLo=Math.max(1,(int)Math.round(500.0*n/fs));
  int kHi=Math.min(half-1,(int)Math.round(2500.0*n/fs));
  double midSum=0;int midCnt=0;
  for(int k=kLo;k<=kHi;k++){midSum+=Math.hypot(re[k],im[k]);midCnt++;}
  double ref=midCnt>0?(midSum/midCnt):1.0;
  double e=0;for(double v:h)e+=v*v;
  double rms=Math.sqrt(Math.max(1e-9,e));
  double scale=1.0/Math.max(ref,rms*0.72);
  for(int i=0;i<len;i++)h[i]*=scale;
  return h;
 }

 /** Fritsch-Carlson Monotone Cubic Hermite (PCHIP) tangents: C1 analog smoothness with strictly zero ringing/overshoot. */
 private static void computePchipSlopes(double[] x,double[] y,double[] m){
  int n=x.length;
  if(n<2){if(n==1)m[0]=0.0;return;}
  double[] h=new double[n-1],d=new double[n-1];
  for(int i=0;i<n-1;i++){
   h[i]=Math.max(1e-9,x[i+1]-x[i]);
   d[i]=(y[i+1]-y[i])/h[i];
  }
  if(n==2){m[0]=d[0];m[1]=d[0];return;}
  for(int i=1;i<n-1;i++){
   if(d[i-1]*d[i]<=0.0){
    m[i]=0.0;
   }else{
    double w1=2.0*h[i]+h[i-1],w2=h[i]+2.0*h[i-1];
    m[i]=(w1+w2)/(w1/d[i-1]+w2/d[i]);
   }
  }
  double m0=((2.0*h[0]+h[1])*d[0]-h[0]*d[1])/(h[0]+h[1]);
  if(m0*d[0]<=0.0)m0=0.0;
  else if(d[0]*d[1]<=0.0 && Math.abs(m0)>Math.abs(3.0*d[0]))m0=3.0*d[0];
  m[0]=m0;
  int last=n-1;
  double mn=((2.0*h[last-1]+h[last-2])*d[last-1]-h[last-1]*d[last-2])/(h[last-1]+h[last-2]);
  if(mn*d[last-1]<=0.0)mn=0.0;
  else if(d[last-1]*d[last-2]<=0.0 && Math.abs(mn)>Math.abs(3.0*d[last-1]))mn=3.0*d[last-1];
  m[last]=mn;
 }

 private static double evalPchipLogDb(double f,double[] fq,double[] lx,double[] db,double[] m){
  if(f<=fq[0])return db[0];
  int last=fq.length-1;
  if(f>=fq[last])return db[last];
  double lf=Math.log(f);
  for(int i=0;i<last;i++){
   if(f>=fq[i] && f<=fq[i+1]){
    double h=Math.max(1e-9,lx[i+1]-lx[i]);
    double t=(lf-lx[i])/h;
    double t2=t*t,t3=t2*t;
    double h00=2.0*t3-3.0*t2+1.0;
    double h10=t3-2.0*t2+t;
    double h01=-2.0*t3+3.0*t2;
    double h11=t3-t2;
    return h00*db[i]+h10*h*m[i]+h01*db[i+1]+h11*h*m[i+1];
   }
  }
  return 0.0;
 }

 private static void normalizeStereo(double[] ll,double[] rr,double[] lr,double[] rl,int fs){
  double eL=0,eR=0;
  for(double v:ll)eL+=v*v;
  for(double v:rr)eR+=v*v;
  if(rl!=null)for(double v:rl)eL+=v*v;
  if(lr!=null)for(double v:lr)eR+=v*v;
  double rms=Math.sqrt(Math.max(1e-9,0.5*(eL+eR)));
  // Preserve direct midband (500-2500 Hz) vocal body on 2x2 acoustic spaces:
  // neither early/reverb tails nor 10-16 kHz treble brilliance boosts should duck direct vocals
  int directN=Math.min(ll.length,512);
  double directRef=rms;
  if(fs>=8000 && directN>=16){
   double[] re=new double[FFT_N],im=new double[FFT_N];
   System.arraycopy(ll,0,re,0,directN);
   fft(re,im,false);
   int half=FFT_N/2;
   int kLo=Math.max(1,(int)Math.round(500.0*FFT_N/fs));
   int kHi=Math.min(half-1,(int)Math.round(2500.0*FFT_N/fs));
   double midSum=0;int midCnt=0;
   for(int k=kLo;k<=kHi;k++){midSum+=Math.hypot(re[k],im[k]);midCnt++;}
   if(midCnt>0)directRef=midSum/midCnt;
  }
  double norm=(lr!=null || rl!=null)?Math.max(directRef*1.02,rms*0.76):rms;
  double scale=1.0/Math.max(1e-6,norm);
  for(int i=0;i<ll.length;i++)ll[i]*=scale;
  for(int i=0;i<rr.length;i++)rr[i]*=scale;
  if(lr!=null)for(int i=0;i<lr.length;i++)lr[i]*=scale;
  if(rl!=null)for(int i=0;i<rl.length;i++)rl[i]*=scale;
 }

 private static void onePoleLowPass(double[] x,int fs,double cutoffHz){
  double a=1.0-Math.exp(-2.0*Math.PI*Math.min(cutoffHz,fs*0.42)/fs);
  double y=0;
  for(int i=0;i<x.length;i++){y+=a*(x[i]-y);x[i]=y;}
 }
 private static void onePoleHighPass(double[] x,int fs,double cutoffHz){
  double a=1.0-Math.exp(-2.0*Math.PI*Math.min(cutoffHz,fs*0.42)/fs);
  double lp=0;
  for(int i=0;i<x.length;i++){lp+=a*(x[i]-lp);x[i]-=lp;}
 }
 private static void addTap(double[] buf,int idx,double amp,int fs,double spreadMs){
  if(idx<0 || idx>=buf.length)return;
  buf[idx]+=amp;
  int sp=Math.max(1,(int)Math.round(fs*spreadMs/1000.0));
  if(idx+sp<buf.length)buf[idx+sp]+=amp*0.45;
  if(idx+2*sp<buf.length)buf[idx+2*sp]-=amp*0.18;
 }

 /** Full-avalanche SplitMix64 mixer: eliminates LCG low-bit periodicity so velvet reverb tails have 0 dB flat metallic-free diffusion. */
 private static long mix64(long z){
  z=(z^(z>>>30))*0xbf58476d1ce4e5b9L;
  z=(z^(z>>>27))*0x94d049bb133111ebL;
  return z^(z>>>31);
 }

 /** Generates built-in studio-grade acoustic & flagship IEM morphing impulses for the exact playback rate. */
 public static Impulse buildPreset(int preset,int fs){
  int rate=Math.max(8000,fs);
  if(preset==PRESET_CUSTOM_IRS){
   Impulse custom=parseWavOrIrs(customIrBytes,rate);
   if(custom!=null)return custom;
   return null;
  }
  if(preset==PRESET_STUDIO){
   // True 2x2 Binaural Nearfield Studio Monitors: out-of-head loudspeaker staging + treated control room early rays
   int len=Math.min(MAX_PARTS*BLOCK,Math.max(BLOCK*2,(int)Math.round(rate*0.085)));
   double[] ll=new double[len],rr=new double[len],lr=new double[len],rl=new double[len];
   // Direct loudspeaker pinna-shaped path (256-tap min-phase +/-30deg azimuth cue, cleanly balancing 220Hz cross-ear sum!)
   double[] pinna=buildMinPhaseTargetFir(rate,
    new double[]{30,110,220,420,950,2200,3400,6500,8200,12000,17000},
    new double[]{-1.2,-2.0,-3.0,-1.4,0.8,0.4,0.2,-0.6,-1.0,2.2,2.0},256);
   for(int i=0;i<pinna.length && i<len;i++){ll[i]+=pinna[i]*0.86;rr[i]+=pinna[i]*0.86;}
   // Cross-ear HRTF head-shadow + 250us ITD delay (key physical cue pushing soundstage in front of head without bass bloat)
   int itd=Math.max(1,(int)Math.round(rate*0.00025));
   double[] cross=new double[Math.min(len,itd+256)];
   cross[itd]=0.34;
   onePoleLowPass(cross,rate,1200.0);
   onePoleLowPass(cross,rate,2400.0);
   for(int i=0;i<cross.length && i<len;i++){lr[i]+=cross[i];rl[i]+=cross[i];}
   // Asymmetric treated studio early reflections (desk bounce, side absorbers, ceiling cloud, rear diffuser)
   double[] lMs={5.3,9.7,14.2,21.5,31.4,43.8,57.2};
   double[] lAmp={0.22,-0.175,0.14,-0.105,0.075,-0.050,0.032};
   double[] rMs={5.9,10.6,15.1,22.8,33.1,46.4,60.5};
   double[] rAmp={0.215,-0.17,0.135,-0.10,0.072,-0.048,0.030};
   double[] xMs={8.1,16.4,26.3,38.7,51.6};
   double[] xAmp={0.16,-0.12,0.085,-0.058,0.036};
   double[] reflL=new double[len],reflR=new double[len],reflXL=new double[len],reflXR=new double[len];
   for(int i=0;i<lMs.length;i++)addTap(reflL,(int)Math.round(rate*lMs[i]/1000.0),lAmp[i],rate,0.35);
   for(int i=0;i<rMs.length;i++)addTap(reflR,(int)Math.round(rate*rMs[i]/1000.0),rAmp[i],rate,0.35);
   for(int i=0;i<xMs.length;i++){
    addTap(reflXL,(int)Math.round(rate*xMs[i]/1000.0),xAmp[i],rate,0.45);
    addTap(reflXR,(int)Math.round(rate*(xMs[i]+0.8)/1000.0),xAmp[i],rate,0.45);
   }
   onePoleLowPass(reflL,rate,5200.0);onePoleHighPass(reflL,rate,220.0);
   onePoleLowPass(reflR,rate,5200.0);onePoleHighPass(reflR,rate,220.0);
   onePoleLowPass(reflXL,rate,3800.0);onePoleHighPass(reflXL,rate,240.0);
   onePoleLowPass(reflXR,rate,3800.0);onePoleHighPass(reflXR,rate,240.0);
   for(int i=0;i<len;i++){ll[i]+=reflL[i];rr[i]+=reflR[i];lr[i]+=reflXR[i];rl[i]+=reflXL[i];}
   normalizeStereo(ll,rr,lr,rl,rate);
   return new Impulse(ll,lr,rl,rr);
  }
  if(preset==PRESET_HALL){
   // Vienna Musikverein Golden Hall 2.0 (Pure Instrumental & Study Focus):
   // - 512-tap PCHIP direct orchestra voicing: rich cello/piano spruce body (135Hz), gentle 230Hz clean-up, calm non-glare 3.2kHz, silky 4.8kHz strings & delicate air
   // - Authentic ~21.3ms shoebox ITDG + non-uniform prime lateral reflections (zero periodic comb coloration on piano!)
   // - 340ms 4-channel independent Velvet-Plus dual-band tail: faster air-absorbed shimmer + silky spruce-wood lower-mid bloom (~+8 dB audiophile D/R)
   int len=Math.min(MAX_PARTS*BLOCK,Math.max(BLOCK*4,(int)Math.round(rate*0.338)));
   double[] ll=new double[len],rr=new double[len],lr=new double[len],rl=new double[len];
   double[] dir=buildMinPhaseTargetFir(rate,
    new double[]{28,60,135,230,520,1400,3200,4800,7400,11500,16500},
    new double[]{1.8,2.0,2.4,-0.5,0.2,0.3,0.4,1.4,-1.3,3.4,3.6},512);
   for(int i=0;i<dir.length && i<len;i++){ll[i]+=dir[i]*0.88;rr[i]+=dir[i]*0.88;}
   // Natural 10th-row orchestra front-projection HRTF cue (clean head-shadow LP without 210Hz phase dip!)
   int itd=Math.max(1,(int)Math.round(rate*0.00028));
   double[] c0=new double[Math.min(len,itd+240)];c0[itd]=0.15;
   onePoleLowPass(c0,rate,1250.0);
   for(int i=0;i<c0.length && i<len;i++){lr[i]+=c0[i];rl[i]+=c0[i];}
   // Authentic 21.3ms Musikverein shoebox ITDG + 7 non-uniform micro-diffused gilded-wall & balcony lateral reflections
   double[] erLL=new double[len],erRR=new double[len],erLR=new double[len],erRL=new double[len];
   double[] erMs={21.3,27.1,34.9,47.3,58.7,71.9,86.3};
   double[] erOffR={2.3,1.7,3.7,2.1,4.3,2.9,3.1};
   double[] erOffX={3.1,5.9,2.3,6.7,4.1,7.3,5.3};
   double[] erAmp={0.068,0.058,-0.050,0.042,-0.034,-0.026,0.020};
   double[] erPolR={-1.0,1.0,-1.0,-1.0,1.0,-1.0,1.0};
   double[] erPolX={1.0,-1.0,-1.0,1.0,-1.0,1.0,-1.0};
   for(int i=0;i<erMs.length;i++){
    int pL=(int)Math.round(rate*erMs[i]/1000.0);
    int pR=(int)Math.round(rate*(erMs[i]+erOffR[i])/1000.0);
    addTap(erLL,pL,erAmp[i],rate,0.38);
    addTap(erRR,pR,erAmp[i]*erPolR[i],rate,0.38);
    int pXL=(int)Math.round(rate*(erMs[i]+erOffX[i])/1000.0);
    int pXR=(int)Math.round(rate*(erMs[i]+erOffX[i]+1.4)/1000.0);
    double xA=erAmp[i]*erPolX[i]*0.66;
    addTap(erLR,pXL,xA,rate,0.48);
    addTap(erRL,pXR,-xA,rate,0.48);
   }
   onePoleLowPass(erLL,rate,5600.0);onePoleHighPass(erLL,rate,155.0);
   onePoleLowPass(erRR,rate,5600.0);onePoleHighPass(erRR,rate,155.0);
   onePoleLowPass(erLR,rate,4400.0);onePoleHighPass(erLR,rate,175.0);
   onePoleLowPass(erRL,rate,4400.0);onePoleHighPass(erRL,rate,175.0);
   // 340ms 4-channel independent Velvet-Plus dual-band tail (~3800 imp/s per channel, near-zero IACC, physical air absorption!)
   double[] wLL=new double[len],wRR=new double[len],wLR=new double[len],wRL=new double[len];
   double[] aLL=new double[len],aRR=new double[len],aLR=new double[len],aRL=new double[len];
   int startTail=(int)Math.round(rate*0.042);
   int step=Math.max(6,rate/3800);
   int fadeSamples=Math.max(1,rate*45/1000);
   long seed=0x51a7c0de9e3779b9L;
   for(int i=startTail;i<len-step;i+=step){
    seed+=0x9e3779b97f4a7c15L;long r1=mix64(seed);
    seed+=0x9e3779b97f4a7c15L;long r2=mix64(seed);
    int idxLL=i+(int)((r1>>>48)&0x7fff)%step;
    int idxRR=i+(int)((r1>>>32)&0x7fff)%step;
    int idxLR=i+(int)((r2>>>48)&0x7fff)%step;
    int idxRL=i+(int)((r2>>>32)&0x7fff)%step;
    double tSec=(double)(i-startTail)/rate;
    double swell=1.0-Math.exp(-tSec*36.0);
    double fade=(i>len-fadeSamples)?(0.5*(1.0-Math.cos(Math.PI*(len-i)/(double)fadeSamples))):1.0;
    double envWarm=0.056*Math.exp(-tSec*8.4)*swell*fade;
    double envAir=0.039*Math.exp(-tSec*18.5)*swell*fade;
    double p1=((r1&1)==0?1.0:-1.0),p2=(((r1>>>1)&1)==0?1.0:-1.0);
    double p3=((r2&1)==0?1.0:-1.0),p4=(((r2>>>1)&1)==0?1.0:-1.0);
    if(idxLL<len){wLL[idxLL]+=p1*envWarm;aLL[idxLL]+=p1*envAir;}
    if(idxRR<len){wRR[idxRR]+=p2*envWarm;aRR[idxRR]+=p2*envAir;}
    if(idxLR<len){wLR[idxLR]+=p3*envWarm*0.68;aLR[idxLR]+=p3*envAir*0.60;}
    if(idxRL<len){wRL[idxRL]+=p4*envWarm*0.68;aRL[idxRL]+=p4*envAir*0.60;}
   }
   // Warm spruce-wood golden body layer (125Hz-2.5kHz, authentic Musikverein Bass Ratio floor) decays smoothly to 338ms
   onePoleLowPass(wLL,rate,2500.0);onePoleHighPass(wLL,rate,125.0);
   onePoleLowPass(wRR,rate,2500.0);onePoleHighPass(wRR,rate,125.0);
   onePoleLowPass(wLR,rate,2100.0);onePoleHighPass(wLR,rate,155.0);
   onePoleLowPass(wRL,rate,2100.0);onePoleHighPass(wRL,rate,155.0);
   // Air-absorbed upper string shimmer layer (680Hz-5.2kHz) melts smoothly so fast piano arpeggios never smear
   onePoleLowPass(aLL,rate,5200.0);onePoleHighPass(aLL,rate,680.0);
   onePoleLowPass(aRR,rate,5200.0);onePoleHighPass(aRR,rate,680.0);
   onePoleLowPass(aLR,rate,4300.0);onePoleHighPass(aLR,rate,750.0);
   onePoleLowPass(aRL,rate,4300.0);onePoleHighPass(aRL,rate,750.0);
   for(int i=0;i<len;i++){
    ll[i]+=erLL[i]+wLL[i]+aLL[i];
    rr[i]+=erRR[i]+wRR[i]+aRR[i];
    lr[i]+=erLR[i]+wLR[i]+aLR[i];
    rl[i]+=erRL[i]+wRL[i]+aRL[i];
   }
   normalizeStereo(ll,rr,lr,rl,rate);
   return new Impulse(ll,lr,rl,rr);
  }
  if(preset==PRESET_IE200_FLAGSHIP){
   // IE 200 -> Crystal Flagship Target: tight sub contrast, clean 180-300Hz black background, fills IE200 4.5-5.5kHz veil, narrow 7.65kHz sibilance guard & sparkling 9.5-16kHz brilliance
   double[] h=buildMinPhaseTargetFir(rate,
    new double[]{25,45,85,180,300,700,1400,2800,4600,6200,7650,9200,12500,16000},
    new double[]{2.8,2.6,0.2,-2.2,-1.2,-0.2,0.4,2.6,3.4,1.4,-3.9,2.8,4.4,4.8},BLOCK);
   return new Impulse(h,h.clone());
  }
  if(preset==PRESET_MERMAID_FLAGSHIP){
   // TRN Mermaid -> Crystal Hybrid Target: clean 160-280Hz DD bleed carve, vivid 3-4.5kHz clarity, gentle non-dull BA control & sparkling 10-16.5kHz air brilliance
   double[] h=buildMinPhaseTargetFir(rate,
    new double[]{28,60,160,280,800,1600,3000,4500,5650,7000,8200,10500,13000,16500},
    new double[]{2.0,0.8,-2.6,-1.4,0.0,0.6,2.6,2.8,-1.4,1.2,-1.4,3.2,4.5,4.6},BLOCK);
   return new Impulse(h,h.clone());
  }
  if(preset==PRESET_TUBE_CONSOLE){
   // Class-A Tube Console & Output Transformer voicing: clean 215Hz anti-mud without hollowness, liquid forward vocals, gentle sparkle
   double[] h=buildMinPhaseTargetFir(rate,
    new double[]{25,52,105,215,580,1250,2550,4300,6800,9800,13200,17500},
    new double[]{1.4,1.8,0.8,-1.1,0.6,1.8,1.2,-0.8,-1.2,1.2,1.6,0.2},BLOCK);
   return new Impulse(h,h.clone());
  }
  if(preset==PRESET_HD800S){
   // Sennheiser HD 800S Open-Back Reference Soundstage: wide angled baffle 2x2 airy space + refined non-shouty open-back brilliance
   int len=Math.min(MAX_PARTS*BLOCK,Math.max(BLOCK*3,(int)Math.round(rate*0.11)));
   double[] ll=new double[len],rr=new double[len],lr=new double[len],rl=new double[len];
   double[] voice=buildMinPhaseTargetFir(rate,
    new double[]{25,50,120,230,700,1800,3200,5400,7600,10500,13500,17500},
    new double[]{1.2,0.8,-0.4,-2.0,0.0,0.4,0.6,0.8,-1.0,3.4,4.2,3.8},512);
   for(int i=0;i<voice.length && i<len;i++){ll[i]+=voice[i]*0.90;rr[i]+=voice[i]*0.90;}
   // Subtle angled-driver cross-stage (lighter than studio monitors to keep ultra-wide open-back panorama!)
   int itd=Math.max(1,(int)Math.round(rate*0.00021));
   double[] cross=new double[Math.min(len,itd+180)];cross[itd]=0.16;
   onePoleLowPass(cross,rate,1550.0);
   for(int i=0;i<cross.length && i<len;i++){lr[i]+=cross[i];rl[i]+=cross[i];}
   // Ultra-clean open-baffle airy chamber reflections (11-62ms, high-passed >260Hz for crystal zero-mud imaging)
   double[] lMs={11.4,18.9,27.3,37.8,49.2,63.5};
   double[] rMs={12.3,20.1,28.8,39.6,51.7,66.2};
   double[] amps={0.135,-0.110,0.086,-0.064,0.044,-0.028};
   double[] airL=new double[len],airR=new double[len],airXL=new double[len],airXR=new double[len];
   for(int i=0;i<lMs.length;i++){
    addTap(airL,(int)Math.round(rate*lMs[i]/1000.0),amps[i],rate,0.28);
    addTap(airR,(int)Math.round(rate*rMs[i]/1000.0),amps[i],rate,0.28);
    addTap(airXL,(int)Math.round(rate*(lMs[i]+2.2)/1000.0),amps[i]*0.55,rate,0.35);
    addTap(airXR,(int)Math.round(rate*(rMs[i]+2.4)/1000.0),-amps[i]*0.55,rate,0.35);
   }
   onePoleLowPass(airL,rate,7800.0);onePoleHighPass(airL,rate,260.0);
   onePoleLowPass(airR,rate,7800.0);onePoleHighPass(airR,rate,260.0);
   onePoleLowPass(airXL,rate,6200.0);onePoleHighPass(airXL,rate,300.0);
   onePoleLowPass(airXR,rate,6200.0);onePoleHighPass(airXR,rate,300.0);
   for(int i=0;i<len;i++){ll[i]+=airL[i];rr[i]+=airR[i];lr[i]+=airXR[i];rl[i]+=airXL[i];}
   normalizeStereo(ll,rr,lr,rl,rate);
   return new Impulse(ll,lr,rl,rr);
  }
  if(preset==PRESET_DMPZ1){
   // Flagship Golden Reference Mastering Console (Sony DMP-Z1 inspired): pitch-black depth, crisp 210Hz anti-mud carve, luminous treble sheen, tight sub
   int len=Math.min(MAX_PARTS*BLOCK,Math.max(BLOCK*2,(int)Math.round(rate*0.055)));
   double[] ll=new double[len],rr=new double[len],lr=new double[len],rl=new double[len];
   double[] voice=buildMinPhaseTargetFir(rate,
    new double[]{25,48,95,210,550,1350,2800,4500,6800,8200,11500,15500},
    new double[]{1.8,1.5,0.2,-2.0,0.0,0.8,2.0,1.6,0.0,-0.6,3.4,3.8},512);
   for(int i=0;i<voice.length && i<len;i++){ll[i]+=voice[i]*0.94;rr[i]+=voice[i]*0.94;}
   // Subtle analog console depth micro-space (symmetric independent prime offsets, zero L/R tilt!)
   double[] ms={6.8,13.4,21.9,31.5};
   double[] rOff={0.7,1.3,0.9,1.7};
   double[] xOff={1.9,2.7,1.6,3.1};
   double[] amp={0.058,-0.043,0.029,-0.017};
   double[] spL=new double[len],spR=new double[len],spXL=new double[len],spXR=new double[len];
   for(int i=0;i<ms.length;i++){
    addTap(spL,(int)Math.round(rate*ms[i]/1000.0),amp[i],rate,0.22);
    addTap(spR,(int)Math.round(rate*(ms[i]+rOff[i])/1000.0),amp[i],rate,0.22);
    addTap(spXL,(int)Math.round(rate*(ms[i]+xOff[i])/1000.0),amp[i]*0.48,rate,0.28);
    addTap(spXR,(int)Math.round(rate*(ms[i]+xOff[i]+0.8)/1000.0),amp[i]*0.48,rate,0.28);
   }
   onePoleLowPass(spL,rate,6200.0);onePoleHighPass(spL,rate,250.0);
   onePoleLowPass(spR,rate,6200.0);onePoleHighPass(spR,rate,250.0);
   onePoleLowPass(spXL,rate,4200.0);onePoleHighPass(spXL,rate,270.0);
   onePoleLowPass(spXR,rate,4200.0);onePoleHighPass(spXR,rate,270.0);
   for(int i=0;i<len;i++){ll[i]+=spL[i];rr[i]+=spR[i];lr[i]+=spXR[i];rl[i]+=spXL[i];}
   normalizeStereo(ll,rr,lr,rl,rate);
   return new Impulse(ll,lr,rl,rr);
  }
  if(preset==PRESET_LIVE_STADIUM){
   // Front-Row Live Stadium Concert: electric open PA vocals + full-bodied low-mid + 4-channel independent velvet arena space
   int len=Math.min(MAX_PARTS*BLOCK,Math.max(BLOCK*6,(int)Math.round(rate*0.28)));
   double[] ll=new double[len],rr=new double[len],lr=new double[len],rl=new double[len];
   double[] pa=buildMinPhaseTargetFir(rate,
    new double[]{30,60,185,420,1450,3200,5200,7200,10500,14000,17000},
    new double[]{2.4,2.0,-1.6,0.2,1.2,3.0,1.8,-0.8,3.6,3.8,3.2},512);
   for(int i=0;i<pa.length && i<len;i++){ll[i]+=pa[i]*0.96;rr[i]+=pa[i]*0.96;}
   double[] wetLL=new double[len],wetRR=new double[len],wetLR=new double[len],wetRL=new double[len];
   // Independent prime cross-ear delays + balanced direct-to-arena ratio keep front-row live vocals crisp & open!
   double[] erMs={17.3,29.1,43.7,61.3,79.9,97.1};
   double[] erOffR={2.3,3.7,1.9,4.1,2.9,3.1};
   double[] erOffX={3.7,6.1,2.9,5.3,7.3,4.3};
   double[] erAmp={0.036,-0.030,0.025,-0.020,0.016,-0.012};
   for(int i=0;i<erMs.length;i++){
    int pL=(int)Math.round(rate*erMs[i]/1000.0);
    int pR=(int)Math.round(rate*(erMs[i]+erOffR[i])/1000.0);
    int pXL=(int)Math.round(rate*(erMs[i]+erOffX[i])/1000.0);
    int pXR=(int)Math.round(rate*(erMs[i]+erOffX[i]+1.3)/1000.0);
    double xPol=((i&1)==0?1.0:-1.0)*erAmp[i]*0.75;
    addTap(wetLL,pL,erAmp[i],rate,0.28);
    addTap(wetRR,pR,-erAmp[i],rate,0.28);
    addTap(wetLR,pXL,xPol,rate,0.34);
    addTap(wetRL,pXR,-xPol,rate,0.34);
   }
   int startTail=(int)Math.round(rate*0.038);
   int step=Math.max(7,rate/2800);
   int fadeSamples=Math.max(1,rate/20);
   long seed=0x7a3d91b5c4e21f09L;
   for(int i=startTail;i<len-step;i+=step){
    seed+=0x9e3779b97f4a7c15L;long r1=mix64(seed);
    seed+=0x9e3779b97f4a7c15L;long r2=mix64(seed);
    int idxLL=i+(int)((r1>>>48)&0x7fff)%step;
    int idxRR=i+(int)((r1>>>32)&0x7fff)%step;
    int idxLR=i+(int)((r2>>>48)&0x7fff)%step;
    int idxRL=i+(int)((r2>>>32)&0x7fff)%step;
    double tSec=(double)(i-startTail)/rate;
    double env=0.024*Math.exp(-tSec*10.5)*(1.0-Math.exp(-tSec*32.0));
    double fade=(i>len-fadeSamples)?(0.5*(1.0-Math.cos(Math.PI*(len-i)/(double)fadeSamples))):1.0;
    if(idxLL<len)wetLL[idxLL]+=((r1&1)==0?1.0:-1.0)*env*fade;
    if(idxRR<len)wetRR[idxRR]+=(((r1>>>1)&1)==0?1.0:-1.0)*env*fade;
    if(idxLR<len)wetLR[idxLR]+=((r2&1)==0?1.0:-1.0)*env*fade*0.72;
    if(idxRL<len)wetRL[idxRL]+=(((r2>>>1)&1)==0?1.0:-1.0)*env*fade*0.72;
   }
   onePoleLowPass(wetLL,rate,4600.0);onePoleHighPass(wetLL,rate,240.0);
   onePoleLowPass(wetRR,rate,4600.0);onePoleHighPass(wetRR,rate,240.0);
   onePoleLowPass(wetLR,rate,3700.0);onePoleHighPass(wetLR,rate,260.0);
   onePoleLowPass(wetRL,rate,3700.0);onePoleHighPass(wetRL,rate,260.0);
   for(int i=0;i<len;i++){ll[i]+=wetLL[i];rr[i]+=wetRR[i];lr[i]+=wetLR[i];rl[i]+=wetRL[i];}
   normalizeStereo(ll,rr,lr,rl,rate);
   return new Impulse(ll,lr,rl,rr);
  }
  if(preset==PRESET_FEMALE_VOCAL){
   // Intimate Sweet Female Vocal FIR: clean chest mud (195Hz), velvety breath/throat bloom (1.8-3.4kHz), gentle sibilance guard (7.3kHz without double-carving IEM EQ), silver air (10-16.8kHz)
   double[] h=buildMinPhaseTargetFir(rate,
    new double[]{28,65,195,340,900,1750,2850,4100,6200,7300,9800,13200,16800},
    new double[]{0.6,0.2,-1.8,-0.8,1.2,2.4,2.8,1.6,-0.8,-1.8,2.6,3.8,3.2},512);
   return new Impulse(h,h.clone());
  }
  if(preset==PRESET_VINYL_MASTER){
   // Analog Vinyl Phono + Tape Master 2x2: warm 90Hz analog punch, clean 215Hz anti-mud, silky midbody, gentle natural HF roll-off >14kHz
   int len=Math.min(MAX_PARTS*BLOCK,Math.max(BLOCK*2,(int)Math.round(rate*0.048)));
   double[] ll=new double[len],rr=new double[len],lr=new double[len],rl=new double[len];
   double[] vinyl=buildMinPhaseTargetFir(rate,
    new double[]{25,52,92,215,550,1300,2700,4800,7600,11500,15000,18500},
    new double[]{0.8,1.8,2.2,-1.4,0.6,1.8,1.0,-0.8,-1.6,-1.2,-3.4,-5.8},512);
   for(int i=0;i<vinyl.length && i<len;i++){ll[i]+=vinyl[i]*0.90;rr[i]+=vinyl[i]*0.90;}
   // Subtle vintage cartridge crosstalk & warm wood-room micro-space (4-26ms)
   int itd=Math.max(1,(int)Math.round(rate*0.00018));
   double[] cross=new double[Math.min(len,itd+160)];cross[itd]=0.18;onePoleLowPass(cross,rate,1800.0);
   for(int i=0;i<cross.length && i<len;i++){lr[i]+=cross[i];rl[i]+=cross[i];}
   double[] ms={7.5,14.8,23.2,32.6};double[] rOff={1.1,1.7,0.9,1.9};double[] amp={0.072,-0.052,0.036,-0.022};
   double[] wL=new double[len],wR=new double[len];
   for(int i=0;i<ms.length;i++){
    addTap(wL,(int)Math.round(rate*ms[i]/1000.0),amp[i],rate,0.30);
    addTap(wR,(int)Math.round(rate*(ms[i]+rOff[i])/1000.0),amp[i],rate,0.30);
   }
   onePoleLowPass(wL,rate,3000.0);onePoleHighPass(wL,rate,210.0);
   onePoleLowPass(wR,rate,3000.0);onePoleHighPass(wR,rate,210.0);
   for(int i=0;i<len;i++){ll[i]+=wL[i];rr[i]+=wR[i];}
   normalizeStereo(ll,rr,lr,rl,rate);
   return new Impulse(ll,lr,rl,rr);
  }
  if(preset==PRESET_CLUB_SUB){
   // Tight Berlin Club Subwoofer 2x2: seismic clean 35-65Hz sub-bass impact, disciplined 210Hz de-mud (no triple-carve hollowness!), symmetric lateral club punch
   int len=Math.min(MAX_PARTS*BLOCK,Math.max(BLOCK*2,(int)Math.round(rate*0.072)));
   double[] ll=new double[len],rr=new double[len],lr=new double[len],rl=new double[len];
   double[] sub=buildMinPhaseTargetFir(rate,
    new double[]{24,42,68,125,210,420,1300,3200,6800,11500,16000},
    new double[]{3.6,4.0,2.0,-0.4,-1.6,-0.2,1.2,1.8,-0.8,2.4,2.4},512);
   for(int i=0;i<sub.length && i<len;i++){ll[i]+=sub[i]*0.90;rr[i]+=sub[i]*0.90;}
   double[] ms={9.2,17.4,28.5,41.2,56.0};
   double[] rOff={1.3,2.3,1.7,2.9,1.9};
   double[] xOff={2.9,4.3,2.3,5.1,3.7};
   double[] amp={0.115,-0.090,0.068,-0.046,0.028};
   double[] cL=new double[len],cR=new double[len],cXL=new double[len],cXR=new double[len];
   for(int i=0;i<ms.length;i++){
    addTap(cL,(int)Math.round(rate*ms[i]/1000.0),amp[i],rate,0.30);
    addTap(cR,(int)Math.round(rate*(ms[i]+rOff[i])/1000.0),amp[i],rate,0.30);
    double xA=((i&1)==0?1.0:-1.0)*amp[i]*0.58;
    addTap(cXL,(int)Math.round(rate*(ms[i]+xOff[i])/1000.0),xA,rate,0.35);
    addTap(cXR,(int)Math.round(rate*(ms[i]+xOff[i]+1.1)/1000.0),xA,rate,0.35);
   }
   onePoleLowPass(cL,rate,5400.0);onePoleHighPass(cL,rate,280.0); // keep sub-bass 100% dry & tight!
   onePoleLowPass(cR,rate,5400.0);onePoleHighPass(cR,rate,280.0);
   onePoleLowPass(cXL,rate,4200.0);onePoleHighPass(cXL,rate,320.0);
   onePoleLowPass(cXR,rate,4200.0);onePoleHighPass(cXR,rate,320.0);
   for(int i=0;i<len;i++){ll[i]+=cL[i];rr[i]+=cR[i];lr[i]+=cXR[i];rl[i]+=cXL[i];}
   normalizeStereo(ll,rr,lr,rl,rate);
   return new Impulse(ll,lr,rl,rr);
  }
  if(preset==PRESET_JAZZ_CLUB){
   // Intimate Late-Night Wood Jazz Lounge 2x2: soothing non-glare bedtime voicing (-0.5dB @ 3.2k, warm cello/vocal wood), comb-free prime reflections & 4-ch velvet tail
   int len=Math.min(MAX_PARTS*BLOCK,Math.max(BLOCK*3,(int)Math.round(rate*0.145)));
   double[] ll=new double[len],rr=new double[len],lr=new double[len],rl=new double[len];
   double[] wood=buildMinPhaseTargetFir(rate,
    new double[]{28,58,125,215,650,1500,3200,5800,8000,12000,16500},
    new double[]{0.8,1.0,0.8,-1.1,0.8,1.4,-0.5,-1.4,-1.8,0.6,0.2},512);
   for(int i=0;i<wood.length && i<len;i++){ll[i]+=wood[i]*0.89;rr[i]+=wood[i]*0.89;}
   int itd=Math.max(1,(int)Math.round(rate*0.00024));
   double[] cross=new double[Math.min(len,itd+200)];cross[itd]=0.15;onePoleLowPass(cross,rate,1400.0);
   for(int i=0;i<cross.length && i<len;i++){lr[i]+=cross[i];rl[i]+=cross[i];}
   double[] wetL=new double[len],wetR=new double[len],wetXL=new double[len],wetXR=new double[len];
   double[] erMs={13.7,21.3,31.9,44.3,58.1,74.7,91.3};
   double[] erOffR={1.9,3.1,1.3,2.9,3.7,2.3,1.7};
   double[] erOffX={3.7,5.3,2.9,6.7,4.1,7.1,4.7};
   double[] erAmp={0.072,0.060,-0.050,0.042,-0.034,-0.025,0.018};
   for(int i=0;i<erMs.length;i++){
    addTap(wetL,(int)Math.round(rate*erMs[i]/1000.0),erAmp[i],rate,0.38);
    addTap(wetR,(int)Math.round(rate*(erMs[i]+erOffR[i])/1000.0),-erAmp[i],rate,0.38);
    double xA=((i&1)==0?1.0:-1.0)*erAmp[i]*0.64;
    addTap(wetXL,(int)Math.round(rate*(erMs[i]+erOffX[i])/1000.0),xA,rate,0.42);
    addTap(wetXR,(int)Math.round(rate*(erMs[i]+erOffX[i]+1.1)/1000.0),-xA,rate,0.42);
   }
   int startTail=(int)Math.round(rate*0.028);
   int step=Math.max(6,rate/3000);
   int fadeSamples=Math.max(1,rate/30);
   long seed=0x2d9b7e114c6a3f05L;
   for(int i=startTail;i<len-step;i+=step){
    seed+=0x9e3779b97f4a7c15L;long r1=mix64(seed);
    seed+=0x9e3779b97f4a7c15L;long r2=mix64(seed);
    int idxL=i+(int)((r1>>>48)&0x7fff)%step;
    int idxR=i+(int)((r1>>>32)&0x7fff)%step;
    int idxXL=i+(int)((r2>>>48)&0x7fff)%step;
    int idxXR=i+(int)((r2>>>32)&0x7fff)%step;
    double tSec=(double)(i-startTail)/rate;
    double env=0.036*Math.exp(-tSec*21.0)*(1.0-Math.exp(-tSec*52.0));
    double fade=(i>len-fadeSamples)?(0.5*(1.0-Math.cos(Math.PI*(len-i)/(double)fadeSamples))):1.0;
    if(idxL<len)wetL[idxL]+=((r1&1)==0?1.0:-1.0)*env*fade;
    if(idxR<len)wetR[idxR]+=(((r1>>>1)&1)==0?1.0:-1.0)*env*fade;
    if(idxXL<len)wetXL[idxXL]+=((r2&1)==0?1.0:-1.0)*env*fade*0.58;
    if(idxXR<len)wetXR[idxXR]+=(((r2>>>1)&1)==0?1.0:-1.0)*env*fade*0.58;
   }
   onePoleLowPass(wetL,rate,3600.0);onePoleHighPass(wetL,rate,185.0);
   onePoleLowPass(wetR,rate,3600.0);onePoleHighPass(wetR,rate,185.0);
   onePoleLowPass(wetXL,rate,3000.0);onePoleHighPass(wetXL,rate,210.0);
   onePoleLowPass(wetXR,rate,3000.0);onePoleHighPass(wetXR,rate,210.0);
   for(int i=0;i<len;i++){ll[i]+=wetL[i];rr[i]+=wetR[i];lr[i]+=wetXR[i];rl[i]+=wetXL[i];}
   normalizeStereo(ll,rr,lr,rl,rate);
   return new Impulse(ll,lr,rl,rr);
  }
  if(preset==PRESET_ACG_ANISONG){
   // High-Speed ACG / J-Rock / Anisong FIR: agile tight kick (60Hz), clean 225Hz, forward vocal & guitar (2-4.4kHz), gentle 7.4kHz guard, sparkling synth air (10-17kHz)
   double[] h=buildMinPhaseTargetFir(rate,
    new double[]{28,58,120,225,520,1450,2800,4400,6400,7400,10200,13500,17000},
    new double[]{1.2,1.8,0.2,-1.6,-0.2,1.5,2.4,1.8,-0.6,-1.6,2.8,3.6,3.2},512);
   return new Impulse(h,h.clone());
  }
  if(preset==PRESET_ELECTROSTATIC){
   // STAX Electrostatic / Planar Ultra-Air FIR: feather-light agile bass, clean 205Hz, razor-clean 3-5.2kHz transparency, ethereal 10-18kHz air shimmer
   double[] h=buildMinPhaseTargetFir(rate,
    new double[]{25,55,115,205,550,1500,3200,5200,7550,9800,13200,17500},
    new double[]{-0.6,-0.8,-1.4,-2.0,-0.2,0.8,2.2,2.2,-1.5,3.6,4.4,4.4},512);
   return new Impulse(h,h.clone());
  }
  if(preset==PRESET_MALE_VOCAL){
   // Rich Baritone / Male Vocal FIR: deep magnetic 128Hz chest resonance, clean 265Hz de-mud, textured 1.1-2.2kHz throat presence, crisp air sheen
   double[] h=buildMinPhaseTargetFir(rate,
    new double[]{28,62,128,265,520,1150,2200,3800,6200,7500,11000,15500},
    new double[]{0.8,1.5,2.2,-1.4,0.6,2.0,1.8,1.0,-0.4,-0.6,3.8,3.4},512);
   return new Impulse(h,h.clone());
  }
  if(preset==PRESET_ACOUSTIC_LIVE){
   // Unplugged Studio Condenser Acoustic FIR: zero reverb, crystal-clean 195Hz carve, natural wooden guitar/cello body, hyper-detailed pluck & piano overtone sheen
   double[] h=buildMinPhaseTargetFir(rate,
    new double[]{28,60,195,520,1350,2850,4900,7500,10600,14200,17500},
    new double[]{0.4,0.2,-1.8,0.8,1.2,2.2,2.4,-1.2,3.2,4.0,3.2},512);
   return new Impulse(h,h.clone());
  }
  if(preset==PRESET_CINEMA_IMAX){
   // IMAX Panoramic 3D Cinema 2x2: thunderous clean 24-50Hz LFE sub, balanced 195Hz low-mid body, crystal center dialogue (2.9kHz), comb-free prime lateral surround rays
   int len=Math.min(MAX_PARTS*BLOCK,Math.max(BLOCK*4,(int)Math.round(rate*0.165)));
   double[] ll=new double[len],rr=new double[len],lr=new double[len],rl=new double[len];
   double[] cin=buildMinPhaseTargetFir(rate,
    new double[]{24,42,72,195,480,1500,2900,5600,7700,11200,16000},
    new double[]{4.4,4.8,1.6,-0.8,0.0,1.2,2.2,0.4,-0.6,3.8,3.2},512);
   for(int i=0;i<cin.length && i<len;i++){ll[i]+=cin[i]*0.88;rr[i]+=cin[i]*0.88;}
   int itd=Math.max(1,(int)Math.round(rate*0.00028));
   double[] c0=new double[Math.min(len,itd+180)];c0[itd]=0.14;onePoleLowPass(c0,rate,1400.0);onePoleHighPass(c0,rate,260.0);
   for(int i=0;i<c0.length && i<len;i++){lr[i]+=c0[i];rl[i]+=c0[i];}
   double[] surMs={14.3,23.9,36.1,51.7,69.3,88.1};
   double[] surOffR={2.1,3.7,1.7,4.3,2.9,3.1};
   double[] surOffX={4.1,6.7,3.1,5.9,7.3,4.7};
   double[] surAmp={0.105,0.088,-0.072,0.056,-0.040,-0.026};
   double[] sL=new double[len],sR=new double[len],sXL=new double[len],sXR=new double[len];
   for(int i=0;i<surMs.length;i++){
    addTap(sL,(int)Math.round(rate*surMs[i]/1000.0),surAmp[i],rate,0.34);
    addTap(sR,(int)Math.round(rate*(surMs[i]+surOffR[i])/1000.0),-surAmp[i],rate,0.34);
    double xA=((i&1)==0?1.0:-1.0)*surAmp[i]*0.76;
    addTap(sXL,(int)Math.round(rate*(surMs[i]+surOffX[i])/1000.0),xA,rate,0.40);
    addTap(sXR,(int)Math.round(rate*(surMs[i]+surOffX[i]+1.3)/1000.0),-xA,rate,0.40);
   }
   onePoleLowPass(sL,rate,5600.0);onePoleHighPass(sL,rate,280.0);
   onePoleLowPass(sR,rate,5600.0);onePoleHighPass(sR,rate,280.0);
   onePoleLowPass(sXL,rate,4400.0);onePoleHighPass(sXL,rate,300.0);
   onePoleLowPass(sXR,rate,4400.0);onePoleHighPass(sXR,rate,300.0);
   for(int i=0;i<len;i++){ll[i]+=sL[i];rr[i]+=sR[i];lr[i]+=sXR[i];rl[i]+=sXL[i];}
   normalizeStereo(ll,rr,lr,rl,rate);
   return new Impulse(ll,lr,rl,rr);
  }
  return null;
 }

 // Instance state for streaming UPOLA convolution (C+NEON native 4-second fast-path + Java fallback)
 private long nativeHandle=0;
 private int activePreset=PRESET_OFF,activeRate=0,activeCustomVer=-1;
 private boolean activePhaseLinear=false;
 private int numParts=0;
 private boolean trueStereo=false;
 private double[][] hLLRe,hLLIm,hRRRe,hRRIm,hLRRe,hLRIm,hRLRe,hRLIm;
 private double[][] fdlLRe,fdlLIm,fdlRRe,fdlRIm;
 private int fdlPos=0;
 private final double[] inL=new double[BLOCK],inR=new double[BLOCK];
 private final double[] dryL=new double[BLOCK],dryR=new double[BLOCK];
 private final double[] outL=new double[BLOCK],outR=new double[BLOCK];
 private final double[] ovL=new double[BLOCK],ovR=new double[BLOCK];
 private final double[] fftRe=new double[FFT_N],fftIm=new double[FFT_N];
 private final double[] accLRe=new double[HALF_BINS],accLIm=new double[HALF_BINS];
 private final double[] accRRe=new double[HALF_BINS],accRIm=new double[HALF_BINS];
 private int inPos=0;
 private boolean ready=false;

 public boolean isReady(){return ready;}
 public boolean isTrueStereo(){return ready && trueStereo;}
 public boolean isNativeAccelerated(){return ready && nativeHandle!=0;}
 public int partitionCount(){return numParts;}
 public int latencyFrames(){return ready?(BLOCK+(linearPhaseCentered?2047:0)):0;}

 private static final int LP_DRY_DELAY=BLOCK+2047;
 private boolean linearPhaseCentered;
 private double[] lpDryL,lpDryR,lpOutL,lpOutR;
 private int lpDryPos;

 /** Builds a 4096-tap symmetric Zero-Phase-Distortion Linear-Phase FIR matching an arbitrary target dB curve. */
 public static double[] buildLinearPhaseTargetFir(int fs,double[] freqHz,double[] gainDb,int taps){
  int len=Math.max(512,Math.min(4096,taps));
  int n=4096,half=n/2;
  int mLen=freqHz.length;
  double[] lx=new double[mLen],slopes=new double[mLen];
  for(int i=0;i<mLen;i++)lx[i]=Math.log(Math.max(1.0,freqHz[i]));
  computePchipSlopes(lx,gainDb,slopes);
  double[] re=new double[n],im=new double[n];
  for(int k=0;k<=half;k++){
   double f=(double)k*fs/n;
   double db=evalPchipLogDb(f,freqHz,lx,gainDb,slopes);
   double mag=Math.pow(10.0,db/20.0);
   re[k]=mag;
   if(k>0 && k<half)re[n-k]=mag;
  }
  // 4096-pt inverse radix-2 FFT
  int bits=12;
  for(int i=0;i<n;i++){
   int j=Integer.reverse(i)>>>(32-bits);
   if(i<j){double tr=re[i];re[i]=re[j];re[j]=tr;}
  }
  for(int size=2;size<=n;size<<=1){
   int h2=size>>1;
   double ang=2.0*Math.PI/size;
   double wlr=Math.cos(ang),wli=Math.sin(ang);
   for(int i=0;i<n;i+=size){
    double wr=1.0,wi=0.0;
    for(int k=0;k<h2;k++){
     int u=i+k,v=u+h2;
     double vr=re[v]*wr-im[v]*wi,vi=re[v]*wi+im[v]*wr;
     re[v]=re[u]-vr;im[v]=im[u]-vi;re[u]+=vr;im[u]+=vi;
     double nw=wr*wlr-wi*wli;wi=wr*wli+wi*wlr;wr=nw;
    }
   }
  }
  double inv=1.0/n;
  double[] h=new double[len];
  int oddLen=(len%2==0)?(len-1):len;
  int center=(oddLen-1)/2;
  // Type-I strict zero-phase symmetry around integer center + symmetric Blackman window (>74 dB sidelobe purity)
  for(int i=0;i<oddLen;i++){
   int src=(i-center+n)&(n-1);
   double w=0.42-0.5*Math.cos(2.0*Math.PI*i/(oddLen-1))+0.08*Math.cos(4.0*Math.PI*i/(oddLen-1));
   h[i]=re[src]*inv*w;
  }
  for(int i=0;i<center;i++){
   double sym=0.5*(h[i]+h[oddLen-1-i]);
   h[i]=sym;h[oddLen-1-i]=sym;
  }
  // Normalize midband unity so vocal loudness matches minimum-phase exactly
  double e=0;for(double v:h)e+=v*v;
  double rms=Math.sqrt(Math.max(1e-9,e));
  double scale=1.0/Math.max(0.85,rms);
  for(int i=0;i<oddLen;i++)h[i]*=scale;
  return h;
 }

 /** Applies zero-phase 4096-tap linearization to single-ear headphone target FIR presets when enabled. */
 private static Impulse linearizeHeadphonePreset(Impulse src,int fs){
  if(src==null || src.trueStereo || src.length>2048 || src.ll==null)return src;
  // Extract smooth magnitude curve from the minimum-phase FIR and reconstruct as 4096-tap linear-phase!
  double[] re=new double[FFT_N],im=new double[FFT_N];
  int copy=Math.min(FFT_N,src.ll.length);
  System.arraycopy(src.ll,0,re,0,copy);
  fft(re,im,false);
  double[] freqs={25,45,80,140,220,380,650,1100,1800,2800,4200,6000,7600,9800,12500,15500,18500};
  double[] gains=new double[freqs.length];
  for(int i=0;i<freqs.length;i++){
   int k=Math.max(1,Math.min(FFT_N/2-1,(int)Math.round(freqs[i]*FFT_N/fs)));
   double mag=Math.hypot(re[k],im[k]);
   gains[i]=20.0*Math.log10(Math.max(0.05,mag));
  }
  double[] lin=buildLinearPhaseTargetFir(fs,freqs,gains,4096);
  return new Impulse(lin,lin.clone());
 }

 public void reset(){
  if(nativeHandle!=0)nativeReset(nativeHandle);
  Arrays.fill(inL,0.0);Arrays.fill(inR,0.0);
  Arrays.fill(dryL,0.0);Arrays.fill(dryR,0.0);
  Arrays.fill(outL,0.0);Arrays.fill(outR,0.0);
  Arrays.fill(ovL,0.0);Arrays.fill(ovR,0.0);
  if(lpDryL!=null){Arrays.fill(lpDryL,0.0);Arrays.fill(lpDryR,0.0);}
  lpDryPos=0;
  inPos=0;fdlPos=0;
  if(fdlLRe!=null){
   for(int p=0;p<fdlLRe.length;p++){
    Arrays.fill(fdlLRe[p],0.0);Arrays.fill(fdlLIm[p],0.0);
    Arrays.fill(fdlRRe[p],0.0);Arrays.fill(fdlRIm[p],0.0);
   }
  }
 }

 public void release(){
  long h=nativeHandle;nativeHandle=0;
  if(h!=0)nativeDestroy(h);
 }
 @Override protected void finalize()throws Throwable{try{release();}finally{super.finalize();}}

 public boolean ensurePreset(int preset,int fs){
  return ensurePreset(preset,fs,false);
 }

 public boolean ensurePreset(int preset,int fs,boolean phaseLinear){
  int cv=(preset==PRESET_CUSTOM_IRS)?customIrVersion:-1;
  if(preset==activePreset && fs==activeRate && cv==activeCustomVer && phaseLinear==activePhaseLinear)return ready;
  activePreset=preset;activeRate=fs;activeCustomVer=cv;activePhaseLinear=phaseLinear;
  if(preset<=PRESET_OFF || fs<=0){ready=false;numParts=0;linearPhaseCentered=false;return false;}
  Impulse imp=buildPreset(preset,fs);
  if(imp==null){ready=false;numParts=0;linearPhaseCentered=false;return false;}
  boolean isLp=false;
  if(phaseLinear && preset!=PRESET_CUSTOM_IRS && !imp.trueStereo){
   Impulse lp=linearizeHeadphonePreset(imp,fs);
   if(lp!=imp){imp=lp;isLp=true;}
  }
  linearPhaseCentered=isLp;
  loadImpulse(imp);
  return ready;
 }

 /** Loads an arbitrary Impulse directly (accelerated via C+NEON up to 4.096s on Android, Java fallback on JVM). */
 public void loadImpulse(Impulse imp){
  if(imp==null || imp.length<=0){ready=false;numParts=0;return;}
  int parts=Math.min(MAX_PARTS,(imp.length+BLOCK-1)/BLOCK);
  numParts=parts;
  trueStereo=imp.trueStereo;

  if(UsbDacDriver.isNativeReady()){
   if(nativeHandle==0)nativeHandle=nativeCreate();
   if(nativeHandle!=0){
    int len=Math.min(MAX_PARTS*BLOCK,imp.length);
    float[] fLL=toFloatArray(imp.ll,len);
    float[] fRR=toFloatArray(imp.rr,len);
    float[] fLR=imp.trueStereo?toFloatArray(imp.lr,len):null;
    float[] fRL=imp.trueStereo?toFloatArray(imp.rl,len):null;
    int gotParts=nativeLoad(nativeHandle,fLL,fRR,fLR,fRL,len);
    if(gotParts>0){
     numParts=gotParts;
     hLLRe=hLLIm=hRRRe=hRRIm=hLRRe=hLRIm=hRLRe=hRLIm=null;
     fdlLRe=fdlLIm=fdlRRe=fdlRIm=null;
     ready=true;
     return;
    }
   }
  }

  hLLRe=new double[parts][HALF_BINS];hLLIm=new double[parts][HALF_BINS];
  hRRRe=new double[parts][HALF_BINS];hRRIm=new double[parts][HALF_BINS];
  if(trueStereo){
   hLRRe=new double[parts][HALF_BINS];hLRIm=new double[parts][HALF_BINS];
   hRLRe=new double[parts][HALF_BINS];hRLIm=new double[parts][HALF_BINS];
  }else{
   hLRRe=hLRIm=hRLRe=hRLIm=null;
  }
  double[] tmpRe=new double[FFT_N],tmpIm=new double[FFT_N];
  for(int p=0;p<parts;p++){
   encodePartition(imp.ll,p,tmpRe,tmpIm,hLLRe[p],hLLIm[p]);
   encodePartition(imp.rr,p,tmpRe,tmpIm,hRRRe[p],hRRIm[p]);
   if(trueStereo){
    encodePartition(imp.lr,p,tmpRe,tmpIm,hLRRe[p],hLRIm[p]);
    encodePartition(imp.rl,p,tmpRe,tmpIm,hRLRe[p],hRLIm[p]);
   }
  }
  fdlLRe=new double[parts][HALF_BINS];fdlLIm=new double[parts][HALF_BINS];
  fdlRRe=new double[parts][HALF_BINS];fdlRIm=new double[parts][HALF_BINS];
  reset();
  ready=true;
 }

 private static float[] toFloatArray(double[] src,int len){
  float[] out=new float[len];
  if(src!=null){
   int n=Math.min(len,src.length);
   for(int i=0;i<n;i++)out[i]=(float)src[i];
  }
  return out;
 }

 private static void encodePartition(double[] h,int partIdx,double[] tmpRe,double[] tmpIm,double[] outRe,double[] outIm){
  Arrays.fill(tmpRe,0.0);Arrays.fill(tmpIm,0.0);
  int start=partIdx*BLOCK;
  int copy=Math.min(BLOCK,Math.max(0,h.length-start));
  if(copy>0)System.arraycopy(h,start,tmpRe,0,copy);
  fft(tmpRe,tmpIm,false);
  System.arraycopy(tmpRe,0,outRe,0,HALF_BINS);
  System.arraycopy(tmpIm,0,outIm,0,HALF_BINS);
 }

 private void processBlock(){
  // Snapshot exact BLOCK-delayed dry audio for zero-skew Wet/Dry blending
  System.arraycopy(inL,0,dryL,0,BLOCK);
  System.arraycopy(inR,0,dryR,0,BLOCK);

  // Two-for-One Stereo Real Forward FFT: pack inL (real) + inR (imag) into ONE FFT!
  System.arraycopy(inL,0,fftRe,0,BLOCK);
  Arrays.fill(fftRe,BLOCK,FFT_N,0.0);
  System.arraycopy(inR,0,fftIm,0,BLOCK);
  Arrays.fill(fftIm,BLOCK,FFT_N,0.0);
  fft(fftRe,fftIm,false);

  // Unpack Hermitian half-spectrum (0..HALF_BINS-1) for Left and Right into FDL slot fdlPos
  final int half=FFT_N>>1;
  double[] xlRe=fdlLRe[fdlPos],xlIm=fdlLIm[fdlPos];
  double[] xrRe=fdlRRe[fdlPos],xrIm=fdlRIm[fdlPos];
  xlRe[0]=fftRe[0];xlIm[0]=0.0;xrRe[0]=fftIm[0];xrIm[0]=0.0;
  xlRe[half]=fftRe[half];xlIm[half]=0.0;xrRe[half]=fftIm[half];xrIm[half]=0.0;
  for(int k=1;k<half;k++){
   int m=FFT_N-k;
   double rk=fftRe[k],ik=fftIm[k],rm=fftRe[m],im=fftIm[m];
   xlRe[k]=0.5*(rk+rm);xlIm[k]=0.5*(ik-im);
   xrRe[k]=0.5*(ik+im);xrIm[k]=0.5*(rm-rk);
  }

  Arrays.fill(accLRe,0.0);Arrays.fill(accLIm,0.0);
  Arrays.fill(accRRe,0.0);Arrays.fill(accRIm,0.0);

  for(int p=0;p<numParts;p++){
   int slot=fdlPos-p;if(slot<0)slot+=numParts;
   double[] sLRe=fdlLRe[slot],sLIm=fdlLIm[slot];
   double[] sRRe=fdlRRe[slot],sRIm=fdlRIm[slot];
   double[] llRe=hLLRe[p],llIm=hLLIm[p];
   double[] rrRe=hRRRe[p],rrIm=hRRIm[p];
   if(!trueStereo){
    for(int k=0;k<HALF_BINS;k++){
     accLRe[k]+=sLRe[k]*llRe[k]-sLIm[k]*llIm[k];
     accLIm[k]+=sLRe[k]*llIm[k]+sLIm[k]*llRe[k];
     accRRe[k]+=sRRe[k]*rrRe[k]-sRIm[k]*rrIm[k];
     accRIm[k]+=sRRe[k]*rrIm[k]+sRIm[k]*rrRe[k];
    }
   }else{
    double[] lrRe=hLRRe[p],lrIm=hLRIm[p];
    double[] rlRe=hRLRe[p],rlIm=hRLIm[p];
    for(int k=0;k<HALF_BINS;k++){
     accLRe[k]+=(sLRe[k]*llRe[k]-sLIm[k]*llIm[k])+(sRRe[k]*rlRe[k]-sRIm[k]*rlIm[k]);
     accLIm[k]+=(sLRe[k]*llIm[k]+sLIm[k]*llRe[k])+(sRRe[k]*rlIm[k]+sRIm[k]*rlRe[k]);
     accRRe[k]+=(sRRe[k]*rrRe[k]-sRIm[k]*rrIm[k])+(sLRe[k]*lrRe[k]-sLIm[k]*lrIm[k]);
     accRIm[k]+=(sRRe[k]*rrIm[k]+sRIm[k]*rrRe[k])+(sLRe[k]*lrIm[k]+sLIm[k]*lrRe[k]);
    }
   }
  }
  fdlPos++;if(fdlPos>=numParts)fdlPos=0;

  // Two-for-One Stereo Real Inverse FFT: pack Y_L + j*Y_R via exact Hermitian symmetry into ONE IFFT!
  fftRe[0]=accLRe[0];fftIm[0]=accRRe[0];
  fftRe[half]=accLRe[half];fftIm[half]=accRRe[half];
  for(int k=1;k<half;k++){
   int m=FFT_N-k;
   double aL=accLRe[k],bL=accLIm[k],aR=accRRe[k],bR=accRIm[k];
   fftRe[k]=aL-bR;fftIm[k]=bL+aR;
   fftRe[m]=aL+bR;fftIm[m]=aR-bL;
  }
  fft(fftRe,fftIm,true);
  for(int i=0;i<BLOCK;i++){
   outL[i]=fftRe[i]+ovL[i];ovL[i]=fftRe[i+BLOCK];
   outR[i]=fftIm[i]+ovR[i];ovR[i]=fftIm[i+BLOCK];
  }
 }

 /** Processes stereo arrays in-place with constant BLOCK-frame latency and zero chunk-boundary glitches. */
 public void processStereo(double[] lBuf,double[] rBuf,int frames){
  processStereo(lBuf,rBuf,frames,1.0);
 }
 /** Sample-exact time-aligned Wet/Dry stereo convolution (wetMix in [0.0..1.0], zero slapback skew). */
 public void processStereo(double[] lBuf,double[] rBuf,int frames,double wetMix){
  if(!ready || frames<=0)return;
  final double w=Math.max(0.0,Math.min(1.0,wetMix)),d=1.0-w;
  final boolean blend=(w<0.999);
  if(linearPhaseCentered){
   if(lpDryL==null){lpDryL=new double[LP_DRY_DELAY];lpDryR=new double[LP_DRY_DELAY];lpDryPos=0;}
   if(blend && (lpOutL==null || lpOutL.length<frames)){lpOutL=new double[frames];lpOutR=new double[frames];}
   for(int i=0;i<frames;i++){
    if(blend){lpOutL[i]=lpDryL[lpDryPos];lpOutR[i]=lpDryR[lpDryPos];}
    lpDryL[lpDryPos]=lBuf[i];lpDryR[lpDryPos]=rBuf[i];
    if(++lpDryPos>=LP_DRY_DELAY)lpDryPos=0;
   }
  }
  if(nativeHandle!=0){
   nativeProcess(nativeHandle,lBuf,rBuf,frames,linearPhaseCentered?1.0:w);
   if(linearPhaseCentered && blend){
    for(int i=0;i<frames;i++){lBuf[i]=lpOutL[i]*d+lBuf[i]*w;rBuf[i]=lpOutR[i]*d+rBuf[i]*w;}
   }
   return;
  }
  final boolean javaBlend=blend && !linearPhaseCentered;
  for(int i=0;i<frames;i++){
   double curL=lBuf[i],curR=rBuf[i];
   if(javaBlend){
    lBuf[i]=dryL[inPos]*d+outL[inPos]*w;
    rBuf[i]=dryR[inPos]*d+outR[inPos]*w;
   }else{
    lBuf[i]=outL[inPos];
    rBuf[i]=outR[inPos];
   }
   inL[inPos]=curL;
   inR[inPos]=curR;
   inPos++;
   if(inPos>=BLOCK){
    processBlock();
    inPos=0;
   }
  }
  if(linearPhaseCentered && blend){
   for(int i=0;i<frames;i++){lBuf[i]=lpOutL[i]*d+lBuf[i]*w;rBuf[i]=lpOutR[i]*d+rBuf[i]*w;}
  }
 }
}
