package cn.pulse.player;
import android.content.Context;
import android.media.AudioFormat;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.util.Arrays;

/**
 * Pure Native Lossless Audio Decoder bypassing Android MediaCodec 16-bit truncation:
 * - WAV / RF64: bit-exact 16/24/32-bit Integer PCM & 32-bit IEEE Float (up to 384 kHz)
 * - FLAC: RFC 9639 bit-exact 16/24-bit decoding via pure-C libgmusic_uac.so (FIXED+LPC+MidSide+CRC8/16)
 * - DSD64 (2.8224 MHz) & DSD128 (5.6448 MHz) .dsf / .dff:
 *     (a) Native DoP v1.1 (0x05 / 0xFA markers) bit-exact USB DAC hardware passthrough @ 176.4 / 352.8 kHz
 *     (b) 128-tap symmetric Kaiser-Bessel + 4th-order Butterworth LUT decimation -> 88.2 / 176.4 kHz 32-bit Float PCM
 */
public final class NativeLosslessDecoder implements Closeable {
 public static final int FMT_WAV=1,FMT_FLAC=2,FMT_DSF=3,FMT_DFF=4;

 /** Random-access byte source abstraction spanning HttpAudioSource (WebDAV), File, and content:// URIs. */
 public interface ByteSource extends Closeable {
  long length();
  int readAt(long pos,byte[] dst,int off,int len)throws IOException;
 }

 public static final class ByteArraySource implements ByteSource {
  private final byte[] data;
  public ByteArraySource(byte[] data){this.data=data;}
  public long length(){return data.length;}
  public int readAt(long pos,byte[] dst,int off,int len){
   if(pos<0 || pos>=data.length || len<=0)return -1;
   int n=(int)Math.min(len,data.length-pos);
   System.arraycopy(data,(int)pos,dst,off,n);
   return n;
  }
  public void close(){}
 }

 private static final class FileChannelSource implements ByteSource {
  private final RandomAccessFile raf;
  private final ParcelFileDescriptor pfd;
  private final FileInputStream fis;
  private final FileChannel ch;
  private final long len;
  FileChannelSource(File f)throws IOException{
   this.raf=new RandomAccessFile(f,"r");this.pfd=null;this.fis=null;
   this.ch=raf.getChannel();this.len=ch.size();
  }
  FileChannelSource(ParcelFileDescriptor pfd)throws IOException{
   this.raf=null;this.pfd=pfd;this.fis=new FileInputStream(pfd.getFileDescriptor());
   this.ch=fis.getChannel();this.len=ch.size();
  }
  public long length(){return len;}
  public int readAt(long pos,byte[] dst,int off,int len)throws IOException{
   if(pos<0 || pos>=this.len || len<=0)return -1;
   ByteBuffer bb=ByteBuffer.wrap(dst,off,len);
   int n=ch.read(bb,pos);
   return n<=0?-1:n;
  }
  public void close(){
   try{if(ch!=null)ch.close();}catch(Exception ignored){}
   try{if(fis!=null)fis.close();}catch(Exception ignored){}
   try{if(pfd!=null)pfd.close();}catch(Exception ignored){}
   try{if(raf!=null)raf.close();}catch(Exception ignored){}
  }
 }

 private static final class HttpSourceAdapter implements ByteSource {
  private final HttpAudioSource http;
  HttpSourceAdapter(HttpAudioSource http){this.http=http;}
  public long length(){try{return http.getSize();}catch(Exception e){return -1L;}}
  public int readAt(long pos,byte[] dst,int off,int len)throws IOException{
   return http.readAt(pos,dst,off,len);
  }
  public void close(){} // lifecycle owned by HiResPlayer
 }

 // Native C JNI hooks inside libgmusic_uac.so
 static native int nativeDsdToPcm(byte[] dsdL,byte[] dsdR,int outFrames,boolean lsbFirst,byte[] state,float[] bqState,float[] outPcm);
 static native int nativeDecodeFlacFrame(byte[] buf,int offset,int len,int defRate,int defBps,float[] outPcm,int[] scratch,int[] meta);

 private static volatile boolean nativeChecked,nativeOk;
 static boolean isNativeCodecReady(){
  if(!nativeChecked){
   nativeOk=UsbDacDriver.isNativeReady();
   nativeChecked=true;
  }
  return nativeOk;
 }

 // Precomputed bit-reversal & Java-fallback 128-tap LUT (identical to jni/gmusic_dec.h for JVM tests!)
 private static final float[] DSD_HALF={
  -0.00001291f,-0.00002101f,-0.00003153f,-0.00004477f,-0.00006101f,-0.00008046f,-0.00010324f,-0.00012939f,
  -0.00015883f,-0.00019130f,-0.00022640f,-0.00026352f,-0.00030182f,-0.00034024f,-0.00037746f,-0.00041187f,
  -0.00044162f,-0.00046455f,-0.00047821f,-0.00047992f,-0.00046671f,-0.00043538f,-0.00038254f,-0.00030462f,
  -0.00019793f,-0.00005872f, 0.00011680f, 0.00033235f, 0.00059154f, 0.00089779f, 0.00125426f, 0.00166379f,
   0.00212877f, 0.00265114f, 0.00323226f, 0.00387289f, 0.00457309f, 0.00533220f, 0.00614879f, 0.00702062f,
   0.00794462f, 0.00891691f, 0.00993277f, 0.01098668f, 0.01207237f, 0.01318284f, 0.01431043f, 0.01544692f,
   0.01658358f, 0.01771132f, 0.01882073f, 0.01990226f, 0.02094633f, 0.02194343f, 0.02288426f, 0.02375989f,
   0.02456184f, 0.02528222f, 0.02591388f, 0.02645044f, 0.02688646f, 0.02721747f, 0.02744007f, 0.02755195f
 };
 private static final int[] BITREV=new int[256];
 private static final float[][] DSD_LUT=new float[8][256];
 static {
  for(int b=0;b<256;b++){
   int r=0;for(int k=0;k<8;k++)if((b&(1<<k))!=0)r|=1<<(7-k);
   BITREV[b]=r;
  }
  for(int j=0;j<8;j++){
   for(int b=0;b<256;b++){
    float acc=0f;
    for(int k=0;k<8;k++)acc+=(((b>>(7-k))&1)!=0?1f:-1f)*DSD_HALF[j*8+k];
    DSD_LUT[j][b]=acc;
   }
  }
 }

 public final int format;
 public final int channels;
 public final int pcmSampleRate;   // PCM output rate (WAV/FLAC exact; DSD64 -> 88200, DSD128 -> 176400)
 public final int dsdBitRate;      // 0 for PCM; 2822400 (DSD64) or 5644800 (DSD128)
 public final int bitDepth;        // 16/24/32 for PCM; 1 for DSD
 public final boolean wavIsFloat;
 public final long totalPcmFrames; // total PCM frames (or DSD bits / 32)
 public final int durationMs;
 public final UsbExclusive.SourceSpec spec;

 private final ByteSource src;
 private final long dataStart,dataEnd;
 private final int wavBlockAlign,dsfBlockSize;
 private final boolean dsdLsbFirst;

 private long readPos;
 private long curPcmFrame;
 private int dopMarkerIndex; // alternates 0 (0x05) and 1 (0xFA) per DoP v1.1 spec!

 // Reusable decode buffers
 private byte[] ioBuf=new byte[65536];
 private int ioFill=0,ioOff=0;
 private final int[] flacScratch=new int[65536];
 private final int[] flacMeta=new int[5];
 private final byte[] dsdState=new byte[32];
 private final float[] dsdBq=new float[8];
 private byte[] dsdPlanarL=new byte[4096],dsdPlanarR=new byte[4096];
 private int dsdPlanarAvail=0,dsdPlanarOff=0;
 private byte[] dsfBlockBuf;

 private NativeLosslessDecoder(
  ByteSource src,int format,int channels,int pcmSampleRate,int dsdBitRate,int bitDepth,
  boolean wavIsFloat,int wavBlockAlign,int dsfBlockSize,boolean dsdLsbFirst,
  long dataStart,long dataEnd,long totalPcmFrames,UsbExclusive.SourceSpec spec
 ){
  this.src=src;this.format=format;this.channels=channels;
  this.pcmSampleRate=pcmSampleRate;this.dsdBitRate=dsdBitRate;this.bitDepth=bitDepth;
  this.wavIsFloat=wavIsFloat;this.wavBlockAlign=wavBlockAlign;
  this.dsfBlockSize=dsfBlockSize;this.dsdLsbFirst=dsdLsbFirst;
  this.dataStart=dataStart;this.dataEnd=dataEnd;this.totalPcmFrames=totalPcmFrames;
  this.durationMs=(pcmSampleRate>0 && totalPcmFrames>0)?(int)Math.min(Integer.MAX_VALUE,(totalPcmFrames*1000L)/pcmSampleRate):0;
  this.spec=spec;
  this.readPos=dataStart;
  Arrays.fill(dsdState,(byte)0x69);
  if(format==FMT_DSF && dsfBlockSize>0)this.dsfBlockBuf=new byte[dsfBlockSize*channels];
 }

 public boolean isDsd(){return format==FMT_DSF || format==FMT_DFF;}
 public int dopCarrierRate(){return dsdBitRate>0?(dsdBitRate/16):0;} // DSD64 -> 176400 Hz, DSD128 -> 352800 Hz
 public int currentPositionMs(){return pcmSampleRate>0?(int)((curPcmFrame*1000L)/pcmSampleRate):0;}

 /** Attempts to open a native lossless decoder for WAV, FLAC (when native C ready), DSF, or DFF; returns null to fall back cleanly to MediaCodec. */
 public static NativeLosslessDecoder tryOpen(Context ctx,String uri,HttpAudioSource http,boolean allowNativeFlacWav){
  if(uri==null || uri.isEmpty())return null;
  ByteSource src=null;
  try{
   if(http!=null)src=new HttpSourceAdapter(http);
   else if(uri.startsWith("content:") && ctx!=null){
    ParcelFileDescriptor pfd=ctx.getContentResolver().openFileDescriptor(Uri.parse(uri),"r");
    if(pfd==null)return null;
    src=new FileChannelSource(pfd);
   }else if(uri.startsWith("/")){
    File f=new File(uri);
    if(!f.isFile())return null;
    src=new FileChannelSource(f);
   }else return null;
   NativeLosslessDecoder dec=tryOpenSource(src,allowNativeFlacWav);
   if(dec==null)src.close();
   return dec;
  }catch(Exception e){
   if(src!=null)try{src.close();}catch(Exception ignored){}
   return null;
  }
 }

 /** Pure header detector & factory testable directly on in-memory ByteSource without Android Context. */
 public static NativeLosslessDecoder tryOpenSource(ByteSource src,boolean allowNativeFlacWav)throws IOException{
  if(src==null)return null;
  byte[] head=new byte[64];
  int n=readFully(src,0,head,0,head.length);
  if(n<16)return null;
  // 1. DSF (DSD64 / DSD128) — always handled natively since Android MediaCodec cannot decode DSD!
  if(head[0]=='D' && head[1]=='S' && head[2]=='D' && head[3]==' ')return openDsf(src);
  // 2. DFF (DSDIFF) — always handled natively!
  if(head[0]=='F' && head[1]=='R' && head[2]=='M' && head[3]=='8' && head[12]=='D' && head[13]=='S' && head[14]=='D' && head[15]==' ')return openDff(src);
  if(!allowNativeFlacWav)return null;
  // 3. WAV (16/24/32-bit PCM & Float) — bypasses OEM Android 16-bit MediaCodec truncation!
  if(head[0]=='R' && head[1]=='I' && head[2]=='F' && head[3]=='F' && head[8]=='W' && head[9]=='A' && head[10]=='V' && head[11]=='E')return openWav(src);
  // 4. FLAC (16/24-bit via pure-C RFC 9639 decoder inside libgmusic_uac.so)
  if(isNativeCodecReady()){
   long flacOff=0;
   if(head[0]=='I' && head[1]=='D' && head[2]=='3' && n>=10){
    int id3Sz=((head[6]&0x7f)<<21)|((head[7]&0x7f)<<14)|((head[8]&0x7f)<<7)|(head[9]&0x7f);
    flacOff=10L+id3Sz;
    byte[] probe=new byte[4];
    if(readFully(src,flacOff,probe,0,4)==4 && probe[0]=='f' && probe[1]=='L' && probe[2]=='a' && probe[3]=='C'){
     return openFlac(src,flacOff);
    }
   }else if(head[0]=='f' && head[1]=='L' && head[2]=='a' && head[3]=='C'){
    return openFlac(src,0L);
   }
  }
  return null;
 }

 private static NativeLosslessDecoder openWav(ByteSource src)throws IOException{
  long fileLen=src.length();
  long pos=12;
  int audioFmt=0,ch=0,sr=0,bps=0,blockAlign=0;
  long dataStart=-1,dataSize=0;
  byte[] hdr=new byte[8];
  byte[] fmtBuf=new byte[40];
  while((fileLen<=0 || pos+8<=fileLen) && pos<2_000_000L){
   if(readFully(src,pos,hdr,0,8)<8)break;
   long csz=u32le(hdr,4);
   if(hdr[0]=='f' && hdr[1]=='m' && hdr[2]=='t' && hdr[3]==' ' && csz>=16){
    int rd=(int)Math.min(fmtBuf.length,csz);
    if(readFully(src,pos+8,fmtBuf,0,rd)<16)return null;
    audioFmt=u16le(fmtBuf,0);
    ch=u16le(fmtBuf,2);
    sr=(int)u32le(fmtBuf,4);
    blockAlign=u16le(fmtBuf,12);
    bps=u16le(fmtBuf,14);
    if(audioFmt==0xFFFE && rd>=26){
     audioFmt=u16le(fmtBuf,24); // SubFormat GUID first 2 bytes: 1=PCM, 3=IEEE Float
    }
   }else if(hdr[0]=='d' && hdr[1]=='a' && hdr[2]=='t' && hdr[3]=='a'){
    dataStart=pos+8;
    dataSize=csz;
    break;
   }
   pos+=8+csz+(csz&1L);
  }
  boolean isFloat=(audioFmt==3 && bps==32);
  boolean isPcm=(audioFmt==1 && (bps==16 || bps==24 || bps==32));
  if(dataStart<0 || (!isFloat && !isPcm) || ch<1 || ch>2 || sr<8000 || sr>384000 || blockAlign<=0)return null;
  long end=(fileLen>0)?Math.min(fileLen,dataStart+dataSize):(dataStart+dataSize);
  long frames=Math.max(0L,(end-dataStart)/blockAlign);
  int kbps=(int)((long)sr*ch*bps/1000L);
  UsbExclusive.SourceSpec sp=new UsbExclusive.SourceSpec("WAV",sr,bps,ch,kbps,true);
  return new NativeLosslessDecoder(src,FMT_WAV,ch,sr,0,bps,isFloat,blockAlign,0,false,dataStart,end,frames,sp);
 }

 private static NativeLosslessDecoder openFlac(ByteSource src,long flacStart)throws IOException{
  long pos=flacStart+4;
  int sr=0,ch=0,bps=0;
  long totalSamples=0;
  byte[] bh=new byte[4];
  byte[] si=new byte[34];
  boolean gotSi=false;
  for(int guard=0;guard<64;guard++){
   if(readFully(src,pos,bh,0,4)<4)return null;
   boolean last=(bh[0]&0x80)!=0;
   int type=bh[0]&0x7f;
   int blen=((bh[1]&0xff)<<16)|((bh[2]&0xff)<<8)|(bh[3]&0xff);
   pos+=4;
   if(type==0 && blen>=34){
    if(readFully(src,pos,si,0,34)<34)return null;
    sr=((si[10]&0xff)<<12)|((si[11]&0xff)<<4)|((si[12]&0xff)>>>4);
    ch=((si[12]>>>1)&7)+1;
    bps=(((si[12]&1)<<4)|((si[13]&0xff)>>>4))+1;
    totalSamples=(((long)(si[13]&0x0f))<<32)|((long)(si[14]&0xff)<<24)|((long)(si[15]&0xff)<<16)|((long)(si[16]&0xff)<<8)|(si[17]&0xff);
    gotSi=true;
   }
   pos+=blen;
   if(last)break;
  }
  if(!gotSi || ch<1 || ch>2 || sr<8000 || sr>384000 || (bps!=16 && bps!=24))return null;
  long end=src.length();
  int kbps=(end>pos && totalSamples>0)?(int)Math.min(99999L,((end-pos)*8L*sr)/(totalSamples*1000L)):0;
  UsbExclusive.SourceSpec sp=new UsbExclusive.SourceSpec("FLAC",sr,bps,ch,kbps,true);
  return new NativeLosslessDecoder(src,FMT_FLAC,ch,sr,0,bps,false,0,0,false,pos,end,totalSamples,sp);
 }

 private static NativeLosslessDecoder openDsf(ByteSource src)throws IOException{
  byte[] b=new byte[92];
  if(readFully(src,0,b,0,92)<92)return null;
  if(b[28]!='f' || b[29]!='m' || b[30]!='t' || b[31]!=' ')return null;
  int ch=(int)u32le(b,52);
  int dsdRate=(int)u32le(b,56);
  int bps=(int)u32le(b,60); // 1 = LSB-first (standard DSF), 8 = MSB-first
  long sampleCount=u64le(b,64);
  int blockSize=(int)u32le(b,72);
  if(ch!=2 || (dsdRate!=2822400 && dsdRate!=5644800 && dsdRate!=11289600) || blockSize<=0 || blockSize>65536)return null;
  long fmtLen=u64le(b,32);
  long dataHdrPos=28L+fmtLen;
  byte[] dh=new byte[12];
  if(readFully(src,dataHdrPos,dh,0,12)<12)return null;
  if(dh[0]!='d' || dh[1]!='a' || dh[2]!='t' || dh[3]!='a')return null;
  long dataChunkLen=u64le(dh,4);
  long dataStart=dataHdrPos+12;
  long dataEnd=dataStart+Math.max(0L,dataChunkLen-12);
  if(src.length()>0 && dataEnd>src.length())dataEnd=src.length();
  int pcmRate=dsdRate/32; // DSD64 -> 88200, DSD128 -> 176400, DSD256 -> 352800
  long pcmFrames=sampleCount>0?(sampleCount/32L):((dataEnd-dataStart)/(2L*4L));
  String codec=dsdRate>=11289600?"DSD256":(dsdRate>=5644800?"DSD128":"DSD64");
  UsbExclusive.SourceSpec sp=new UsbExclusive.SourceSpec(codec,pcmRate,1,2,dsdRate*2/1000,true);
  return new NativeLosslessDecoder(src,FMT_DSF,2,pcmRate,dsdRate,1,false,0,blockSize,bps==1,dataStart,dataEnd,pcmFrames,sp);
 }

 private static NativeLosslessDecoder openDff(ByteSource src)throws IOException{
  long fileLen=src.length();
  long pos=16;
  int dsdRate=0,ch=0;
  boolean uncompressed=true;
  long dataStart=-1,dataEnd=-1;
  byte[] chdr=new byte[12];
  byte[] tmp=new byte[32];
  while((fileLen<=0 || pos+12<=fileLen) && pos<2_000_000L){
   if(readFully(src,pos,chdr,0,12)<12)break;
   long csz=u64be(chdr,4);
   if(chdr[0]=='P' && chdr[1]=='R' && chdr[2]=='O' && chdr[3]=='P'){
    long sub=pos+16,subEnd=pos+12+csz;
    while(sub+12<=subEnd){
     if(readFully(src,sub,chdr,0,12)<12)break;
     long ssz=u64be(chdr,4);
     if(chdr[0]=='F' && chdr[1]=='S' && chdr[2]==' ' && chdr[3]==' ' && ssz>=4){
      if(readFully(src,sub+12,tmp,0,4)==4)dsdRate=(int)u32be(tmp,0);
     }else if(chdr[0]=='C' && chdr[1]=='H' && chdr[2]=='N' && chdr[3]=='L' && ssz>=2){
      if(readFully(src,sub+12,tmp,0,2)==2)ch=u16be(tmp,0);
     }else if(chdr[0]=='C' && chdr[1]=='M' && chdr[2]=='P' && chdr[3]=='R' && ssz>=4){
      if(readFully(src,sub+12,tmp,0,4)==4)uncompressed=(tmp[0]=='D' && tmp[1]=='S' && tmp[2]=='D' && tmp[3]==' ');
     }
     sub+=12+ssz+(ssz&1L);
    }
   }else if(chdr[0]=='D' && chdr[1]=='S' && chdr[2]=='D' && chdr[3]==' '){
    dataStart=pos+12;
    dataEnd=dataStart+csz;
    break;
   }
   pos+=12+csz+(csz&1L);
  }
  if(!uncompressed || dataStart<0 || ch!=2 || (dsdRate!=2822400 && dsdRate!=5644800 && dsdRate!=11289600))return null;
  if(fileLen>0 && dataEnd>fileLen)dataEnd=fileLen;
  int pcmRate=dsdRate/32;
  long pcmFrames=Math.max(0L,(dataEnd-dataStart)/8L);
  String codec=dsdRate>=11289600?"DSD256":(dsdRate>=5644800?"DSD128":"DSD64");
  UsbExclusive.SourceSpec sp=new UsbExclusive.SourceSpec(codec,pcmRate,1,2,dsdRate*2/1000,true);
  return new NativeLosslessDecoder(src,FMT_DFF,2,pcmRate,dsdRate,1,false,0,0,false,dataStart,dataEnd,pcmFrames,sp);
 }

 public void seekToMs(int ms){
  long targetFrame=Math.max(0L,(long)ms*pcmSampleRate/1000L);
  if(totalPcmFrames>0 && targetFrame>totalPcmFrames)targetFrame=totalPcmFrames;
  ioFill=0;ioOff=0;dsdPlanarAvail=0;dsdPlanarOff=0;
  Arrays.fill(dsdState,(byte)0x69);Arrays.fill(dsdBq,0f);
  dopMarkerIndex=0;
  if(format==FMT_WAV){
   readPos=dataStart+targetFrame*wavBlockAlign;
   curPcmFrame=targetFrame;
  }else if(format==FMT_DSF){
   long dsdBytesPerCh=targetFrame*4L;
   long blkIdx=dsdBytesPerCh/dsfBlockSize;
   readPos=dataStart+blkIdx*dsfBlockSize*channels;
   curPcmFrame=(blkIdx*dsfBlockSize)/4L;
  }else if(format==FMT_DFF){
   long byteOff=(targetFrame*8L)&~7L;
   readPos=dataStart+byteOff;
   curPcmFrame=byteOff/8L;
  }else if(format==FMT_FLAC){
   long span=Math.max(0L,(dataEnd>dataStart?dataEnd-dataStart:0L));
   long approx=(totalPcmFrames>0 && span>0)?(dataStart+(span*targetFrame)/totalPcmFrames):dataStart;
   readPos=Math.max(dataStart,approx);
   curPcmFrame=targetFrame;
  }
 }

 /** Decodes up to maxFrames of interleaved 32-bit float PCM into out[]. Returns frames decoded, or -1 on EOF. */
 public int readFloatPcm(float[] out,int maxFrames)throws IOException{
  if(maxFrames<=0)return 0;
  if(format==FMT_WAV)return readWavFrames(out,maxFrames);
  if(format==FMT_FLAC)return readFlacFrames(out,maxFrames);
  if(format==FMT_DSF || format==FMT_DFF)return readDsdAsPcm(out,maxFrames);
  return -1;
 }

 /**
  * Reads native DoP v1.1 (0x05/0xFA markers) stereo frames directly into byte[] for 24-bit or 32-bit UAC hardware passthrough.
  * Each DoP frame carries 16 DSD bits (2 DSD bytes) per channel. Returns DoP frames written, or -1 on EOF.
  */
 public int readDopBytes(byte[] outBytes,int maxDopFrames,int uacEncoding)throws IOException{
  if(!isDsd() || maxDopFrames<=0)return -1;
  int subBytes=(uacEncoding==AudioFormat.ENCODING_PCM_32BIT)?4:3;
  int wantBytesPerCh=maxDopFrames*2;
  ensureDsdPlanar(wantBytesPerCh);
  int availFrames=dsdPlanarAvail/2;
  if(availFrames<=0)return -1;
  int todo=Math.min(maxDopFrames,availFrames);
  int dst=0;
  for(int f=0;f<todo;f++){
   int b0L=dsdPlanarL[dsdPlanarOff]&0xff,b1L=dsdPlanarL[dsdPlanarOff+1]&0xff;
   int b0R=dsdPlanarR[dsdPlanarOff]&0xff,b1R=dsdPlanarR[dsdPlanarOff+1]&0xff;
   dsdPlanarOff+=2;dsdPlanarAvail-=2;
   // DoP v1.1 requires MSB-first DSD bytes: first byte in bits 15..8 (msb), second byte in bits 7..0 (lsb)
   if(dsdLsbFirst){b0L=BITREV[b0L];b1L=BITREV[b1L];b0R=BITREV[b0R];b1R=BITREV[b1R];}
   byte marker=(dopMarkerIndex++&1)==0?(byte)0x05:(byte)0xFA;
   if(subBytes==4){
    outBytes[dst++]=0;outBytes[dst++]=(byte)b1L;outBytes[dst++]=(byte)b0L;outBytes[dst++]=marker;
    outBytes[dst++]=0;outBytes[dst++]=(byte)b1R;outBytes[dst++]=(byte)b0R;outBytes[dst++]=marker;
   }else{
    outBytes[dst++]=(byte)b1L;outBytes[dst++]=(byte)b0L;outBytes[dst++]=marker;
    outBytes[dst++]=(byte)b1R;outBytes[dst++]=(byte)b0R;outBytes[dst++]=marker;
   }
  }
  // 2 DoP frames == 1 decimated PCM frame (32 DSD bits)
  curPcmFrame+=todo/2;
  return todo;
 }

 /**
  * Reads UAC2 Native Raw DSD_U32_BE stereo frames (8 bytes/frame: 4 MSB-first DSD bytes L + 4 MSB-first DSD bytes R).
  * Each wire frame carries 32 DSD bits per channel (DSD64 @ 88.2kHz, DSD128 @ 176.4kHz, DSD256 @ 352.8kHz).
  */
 public int readRawDsdU32Bytes(byte[] outBytes,int maxWireFrames)throws IOException{
  if(!isDsd() || maxWireFrames<=0)return -1;
  int wantBytesPerCh=maxWireFrames*4;
  ensureDsdPlanar(wantBytesPerCh);
  int availFrames=dsdPlanarAvail/4;
  if(availFrames<=0)return -1;
  int todo=Math.min(maxWireFrames,availFrames);
  int dst=0;
  for(int f=0;f<todo;f++){
   for(int k=0;k<4;k++){
    int b=dsdPlanarL[dsdPlanarOff+k]&0xff;
    outBytes[dst++]=(byte)(dsdLsbFirst?BITREV[b]:b);
   }
   for(int k=0;k<4;k++){
    int b=dsdPlanarR[dsdPlanarOff+k]&0xff;
    outBytes[dst++]=(byte)(dsdLsbFirst?BITREV[b]:b);
   }
   dsdPlanarOff+=4;dsdPlanarAvail-=4;
  }
  curPcmFrame+=todo;
  return todo;
 }

 /** Pure helper verifying DoP v1.1 framing (0x05/0xFA alternating markers + MSB-first DSD payload). */
 public static int packDopStereo(byte[] dsdL,byte[] dsdR,int dopFrames,boolean lsbFirst,int uacEncoding,int[] markerToggle,byte[] outBytes){
  int subBytes=(uacEncoding==AudioFormat.ENCODING_PCM_32BIT)?4:3;
  int dst=0;
  for(int f=0;f<dopFrames;f++){
   int b0L=dsdL[f*2]&0xff,b1L=dsdL[f*2+1]&0xff;
   int b0R=dsdR[f*2]&0xff,b1R=dsdR[f*2+1]&0xff;
   if(lsbFirst){b0L=BITREV[b0L];b1L=BITREV[b1L];b0R=BITREV[b0R];b1R=BITREV[b1R];}
   byte marker=(markerToggle[0]++&1)==0?(byte)0x05:(byte)0xFA;
   if(subBytes==4){
    outBytes[dst++]=0;outBytes[dst++]=(byte)b1L;outBytes[dst++]=(byte)b0L;outBytes[dst++]=marker;
    outBytes[dst++]=0;outBytes[dst++]=(byte)b1R;outBytes[dst++]=(byte)b0R;outBytes[dst++]=marker;
   }else{
    outBytes[dst++]=(byte)b1L;outBytes[dst++]=(byte)b0L;outBytes[dst++]=marker;
    outBytes[dst++]=(byte)b1R;outBytes[dst++]=(byte)b0R;outBytes[dst++]=marker;
   }
  }
  return dst;
 }

 private int readWavFrames(float[] out,int maxFrames)throws IOException{
  long rem=dataEnd-readPos;
  if(rem<wavBlockAlign)return -1;
  int frames=(int)Math.min(maxFrames,Math.min(ioBuf.length/wavBlockAlign,rem/wavBlockAlign));
  if(frames<=0)return -1;
  int need=frames*wavBlockAlign;
  int got=readFully(src,readPos,ioBuf,0,need);
  if(got<wavBlockAlign)return -1;
  frames=got/wavBlockAlign;
  readPos+=(long)frames*wavBlockAlign;
  curPcmFrame+=frames;
  int samples=frames*channels;
  if(wavIsFloat){
   for(int i=0;i<samples;i++){
    int bits=(ioBuf[i*4]&0xff)|((ioBuf[i*4+1]&0xff)<<8)|((ioBuf[i*4+2]&0xff)<<16)|((ioBuf[i*4+3]&0xff)<<24);
    out[i]=Float.intBitsToFloat(bits);
   }
  }else if(bitDepth==24){
   for(int i=0;i<samples;i++){
    int s=(ioBuf[i*3]&0xff)|((ioBuf[i*3+1]&0xff)<<8)|(ioBuf[i*3+2]<<16);
    out[i]=s/8388608.0f;
   }
  }else if(bitDepth==32){
   for(int i=0;i<samples;i++){
    int s=(ioBuf[i*4]&0xff)|((ioBuf[i*4+1]&0xff)<<8)|((ioBuf[i*4+2]&0xff)<<16)|(ioBuf[i*4+3]<<24);
    out[i]=(float)(s/2147483648.0);
   }
  }else{
   for(int i=0;i<samples;i++){
    short s=(short)((ioBuf[i*2]&0xff)|(ioBuf[i*2+1]<<8));
    out[i]=s/32768.0f;
   }
  }
  return frames;
 }

 private int readFlacFrames(float[] out,int maxFrames)throws IOException{
  for(int attempt=0;attempt<16;attempt++){
   if(ioFill-ioOff<16384){
    if(ioOff>0){
     int rem=ioFill-ioOff;
     if(rem>0)System.arraycopy(ioBuf,ioOff,ioBuf,0,rem);
     ioFill=rem;ioOff=0;
    }
    int space=ioBuf.length-ioFill;
    if(space>0){
     int n=src.readAt(readPos,ioBuf,ioFill,space);
     if(n>0){readPos+=n;ioFill+=n;}
    }
   }
   int avail=ioFill-ioOff;
   if(avail<16)return -1;
   // Sync search 0xFFF8 / 0xFFF9
   int sync=-1;
   for(int i=ioOff;i<ioFill-1;i++){
    if((ioBuf[i]&0xff)==0xff && (ioBuf[i+1]&0xfc)==0xf8){sync=i;break;}
   }
   if(sync<0){ioOff=ioFill-1;continue;}
   ioOff=sync;
   avail=ioFill-ioOff;
   if(avail<16)return -1;
   int res=nativeDecodeFlacFrame(ioBuf,ioOff,avail,pcmSampleRate,bitDepth,out,flacScratch,flacMeta);
   if(res>0){
    ioOff+=flacMeta[0];
    curPcmFrame+=res;
    return res;
   }
   if(res==-2 && ioFill<ioBuf.length){
    // Need more bytes for a large FLAC frame; grow buffer up to 128 KB once
    byte[] bigger=new byte[Math.min(131072,ioBuf.length*2)];
    int rem=ioFill-ioOff;
    System.arraycopy(ioBuf,ioOff,bigger,0,rem);
    ioBuf=bigger;ioOff=0;ioFill=rem;
    int n=src.readAt(readPos,ioBuf,ioFill,ioBuf.length-ioFill);
    if(n>0){readPos+=n;ioFill+=n;continue;}
    return -1;
   }
   // False sync hit inside audio payload — advance 1 byte and continue scanning
   ioOff++;
  }
  return -1;
 }

 private void ensureDsdPlanar(int wantBytesPerCh)throws IOException{
  if(dsdPlanarAvail>=wantBytesPerCh)return;
  if(dsdPlanarOff>0){
   if(dsdPlanarAvail>0){
    System.arraycopy(dsdPlanarL,dsdPlanarOff,dsdPlanarL,0,dsdPlanarAvail);
    System.arraycopy(dsdPlanarR,dsdPlanarOff,dsdPlanarR,0,dsdPlanarAvail);
   }
   dsdPlanarOff=0;
  }
  int needCap=Math.max(wantBytesPerCh,dsdPlanarAvail+(format==FMT_DSF?dsfBlockSize:4096));
  if(dsdPlanarL.length<needCap){
   dsdPlanarL=Arrays.copyOf(dsdPlanarL,needCap);
   dsdPlanarR=Arrays.copyOf(dsdPlanarR,needCap);
  }
  while(dsdPlanarAvail<wantBytesPerCh && readPos<dataEnd){
   if(format==FMT_DSF){
    int blkTotal=dsfBlockSize*2;
    long rem=dataEnd-readPos;
    if(rem<blkTotal)break;
    int got=readFully(src,readPos,dsfBlockBuf,0,blkTotal);
    if(got<blkTotal)break;
    readPos+=blkTotal;
    if(dsdPlanarL.length<dsdPlanarAvail+dsfBlockSize){
     int nc=dsdPlanarAvail+dsfBlockSize*2;
     dsdPlanarL=Arrays.copyOf(dsdPlanarL,nc);
     dsdPlanarR=Arrays.copyOf(dsdPlanarR,nc);
    }
    System.arraycopy(dsfBlockBuf,0,dsdPlanarL,dsdPlanarAvail,dsfBlockSize);
    System.arraycopy(dsfBlockBuf,dsfBlockSize,dsdPlanarR,dsdPlanarAvail,dsfBlockSize);
    dsdPlanarAvail+=dsfBlockSize;
   }else{
    int chunkPairs=(int)Math.min(4096,Math.min((dataEnd-readPos)/2,dsdPlanarL.length-dsdPlanarAvail));
    if(chunkPairs<=0)break;
    int got=readFully(src,readPos,ioBuf,0,chunkPairs*2);
    if(got<2)break;
    int pairs=got/2;
    readPos+=pairs*2L;
    for(int i=0;i<pairs;i++){
     dsdPlanarL[dsdPlanarAvail+i]=ioBuf[i*2];
     dsdPlanarR[dsdPlanarAvail+i]=ioBuf[i*2+1];
    }
    dsdPlanarAvail+=pairs;
   }
  }
 }

 private int readDsdAsPcm(float[] out,int maxFrames)throws IOException{
  int reqFrames=Math.min(maxFrames,1024);
  ensureDsdPlanar(reqFrames*4);
  int availFrames=dsdPlanarAvail/4;
  if(availFrames<=0)return -1;
  int todo=Math.min(reqFrames,availFrames);
  if(totalPcmFrames>0 && curPcmFrame+todo>totalPcmFrames){
   todo=(int)Math.max(0L,totalPcmFrames-curPcmFrame);
   if(todo<=0)return -1;
  }
  byte[] sliceL=dsdPlanarOff==0?dsdPlanarL:Arrays.copyOfRange(dsdPlanarL,dsdPlanarOff,dsdPlanarOff+todo*4);
  byte[] sliceR=dsdPlanarOff==0?dsdPlanarR:Arrays.copyOfRange(dsdPlanarR,dsdPlanarOff,dsdPlanarOff+todo*4);
  int got=isNativeCodecReady()
   ?nativeDsdToPcm(sliceL,sliceR,todo,dsdLsbFirst,dsdState,dsdBq,out)
   :dsdToPcmJava(sliceL,sliceR,todo,dsdLsbFirst,dsdState,dsdBq,out);
  if(got<=0)return -1;
  dsdPlanarOff+=todo*4;dsdPlanarAvail-=todo*4;
  curPcmFrame+=got;
  return got;
 }

 /** Identical pure-Java fallback of 128-tap + BW4 DSD decimator (ensures full JVM unit test coverage). */
 static int dsdToPcmJava(byte[] dsdL,byte[] dsdR,int outFrames,boolean lsbFirst,byte[] state,float[] bq,float[] out){
  for(int f=0;f<outFrames;f++){
   for(int i=0;i<12;i++){state[i]=state[i+4];state[16+i]=state[20+i];}
   int base=f*4;
   for(int i=0;i<4;i++){
    int bl=dsdL[base+i]&0xff,br=dsdR[base+i]&0xff;
    state[12+i]=(byte)(lsbFirst?BITREV[bl]:bl);
    state[28+i]=(byte)(lsbFirst?BITREV[br]:br);
   }
   float accL=0f,accR=0f;
   for(int j=0;j<8;j++){
    accL+=DSD_LUT[j][state[j]&0xff]+DSD_LUT[j][BITREV[state[15-j]&0xff]];
    accR+=DSD_LUT[j][state[16+j]&0xff]+DSD_LUT[j][BITREV[state[31-j]&0xff]];
   }
   float yL=accL*1.41421356f,yR=accR*1.41421356f;
   if(bq!=null && bq.length>=8){
    yL=bqStep(yL,0.34839083f,0.69678167f,0.34839083f,0.32897568f,0.06458765f,bq,0);
    yL=bqStep(yL,0.47986127f,0.95972254f,0.47986127f,0.45311952f,0.46632557f,bq,2);
    yR=bqStep(yR,0.34839083f,0.69678167f,0.34839083f,0.32897568f,0.06458765f,bq,4);
    yR=bqStep(yR,0.47986127f,0.95972254f,0.47986127f,0.45311952f,0.46632557f,bq,6);
   }
   out[f*2]=yL;out[f*2+1]=yR;
  }
  return outFrames;
 }
 private static float bqStep(float x,float b0,float b1,float b2,float a1,float a2,float[] z,int i){
  float y=b0*x+z[i];z[i]=b1*x-a1*y+z[i+1];z[i+1]=b2*x-a2*y;return y;
 }

 private static int readFully(ByteSource src,long pos,byte[] dst,int off,int len)throws IOException{
  int total=0;
  while(total<len){
   int n=src.readAt(pos+total,dst,off+total,len-total);
   if(n<=0)break;
   total+=n;
  }
  return total;
 }
 private static int u16le(byte[] b,int o){return (b[o]&0xff)|((b[o+1]&0xff)<<8);}
 private static int u16be(byte[] b,int o){return ((b[o]&0xff)<<8)|(b[o+1]&0xff);}
 private static long u32le(byte[] b,int o){return (b[o]&0xffL)|((b[o+1]&0xffL)<<8)|((b[o+2]&0xffL)<<16)|((b[o+3]&0xffL)<<24);}
 private static long u32be(byte[] b,int o){return ((b[o]&0xffL)<<24)|((b[o+1]&0xffL)<<16)|((b[o+2]&0xffL)<<8)|(b[o+3]&0xffL);}
 private static long u64le(byte[] b,int o){return u32le(b,o)|(u32le(b,o+4)<<32);}
 private static long u64be(byte[] b,int o){return (u32be(b,o)<<32)|u32be(b,o+4);}

 public void close(){try{src.close();}catch(Exception ignored){}}
}
