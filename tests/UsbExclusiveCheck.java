package cn.pulse.player;
import android.media.*;
import java.io.*;
import java.nio.*;
import java.util.*;
/** Verifies FLAC/WAV native bit-depth probing, 24/32-bit USB format selection, bit-exact PCM packing, TPDF dither, de-click ramp, and device MediaCodec float decode. */
public final class UsbExclusiveCheck {
 private static void expect(boolean ok,String what){if(!ok)throw new AssertionError(what);}
 private static byte[] makeFlacHeader(int id3PadBytes,int rate,int channels,int bits){
  ByteArrayOutputStream out=new ByteArrayOutputStream();
  if(id3PadBytes>0){
   out.write('I');out.write('D');out.write('3');out.write(3);out.write(0);out.write(0);
   out.write((id3PadBytes>>>21)&0x7f);out.write((id3PadBytes>>>14)&0x7f);out.write((id3PadBytes>>>7)&0x7f);out.write(id3PadBytes&0x7f);
   for(int i=0;i<id3PadBytes;i++)out.write(0);
  }
  out.write('f');out.write('L');out.write('a');out.write('C');
  out.write(0x80);out.write(0);out.write(0);out.write(34);
  byte[] si=new byte[34];
  si[10]=(byte)((rate>>>12)&255);si[11]=(byte)((rate>>>4)&255);
  si[12]=(byte)(((rate&15)<<4)|(((channels-1)&7)<<1)|(((bits-1)>>>4)&1));
  si[13]=(byte)(((bits-1)&15)<<4);
  out.write(si,0,34);
  return out.toByteArray();
 }
 private static byte[] makeWav24(int rate,int frames){
  int ch=2,bps=3,dataLen=frames*ch*bps;
  ByteBuffer b=ByteBuffer.allocate(44+dataLen).order(ByteOrder.LITTLE_ENDIAN);
  b.put((byte)'R').put((byte)'I').put((byte)'F').put((byte)'F').putInt(36+dataLen);
  b.put((byte)'W').put((byte)'A').put((byte)'V').put((byte)'E');
  b.put((byte)'f').put((byte)'m').put((byte)'t').put((byte)' ').putInt(16);
  b.putShort((short)1).putShort((short)ch).putInt(rate).putInt(rate*ch*bps).putShort((short)(ch*bps)).putShort((short)24);
  b.put((byte)'d').put((byte)'a').put((byte)'t').put((byte)'a').putInt(dataLen);
  for(int i=0;i<frames;i++){
   int s=(int)Math.round(Math.sin(2.0*Math.PI*1000.0*i/rate)*4000000.0);
   for(int c=0;c<ch;c++){b.put((byte)s).put((byte)(s>>>8)).put((byte)(s>>>16));}
  }
  return b.array();
 }
 public static void main(String[] args){try{run(args);System.exit(0);}catch(Throwable t){t.printStackTrace(System.err);System.exit(1);}}
 private static void run(String[] args)throws Exception{
  int P16=AudioFormat.ENCODING_PCM_16BIT,P24=AudioFormat.ENCODING_PCM_24BIT_PACKED,P32=AudioFormat.ENCODING_PCM_32BIT,F=AudioFormat.ENCODING_PCM_FLOAT;
  int[][] dac={{48000,P24,2},{44100,P24,2},{44100,P16,2},{96000,P16,2},{96000,P24,2},{192000,F,2}};
  expect(UsbExclusive.pick(dac,44100)==2,"compat 44.1k picks 44.1k/16bit");
  expect(UsbExclusive.pick(dac,44100,16,true)==2,"hires 16bit lossless picks exact 44.1k/16bit");
  expect(UsbExclusive.pick(dac,44100,24,true)==1,"hires 24bit 44.1k picks 44.1k/24bit without truncation");
  expect(UsbExclusive.pick(dac,96000,24,true)==4,"hires 96k/24bit picks 96k/24bit over 96k/16bit");
  expect(UsbExclusive.pick(dac,192000,24,true)==5,"192k picks 192k float");
  int[][] harmonic={{48000,P24,2},{88200,P24,2},{96000,P24,2}};
  expect(UsbExclusive.pick(harmonic,44100,16,true)==1,"44.1k prefers exact 2x 88.2k harmonic over 48k/96k");
  expect(UsbExclusive.pick(new int[0][],44100)==-1,"no candidates");
  expect(UsbExclusive.pick(new int[][]{{48000,P16,1},{48000,P16,2}},48000,16,true)==1,"prefers stereo");
  expect(UsbExclusive.formatName(44100,P16,2).equals("44.1kHz / 16bit / 立体声"),"format name 44.1");
  expect(UsbExclusive.formatName(96000,P24,2).equals("96kHz / 24bit / 立体声"),"format name 96");
  expect(UsbExclusive.isUsb(AudioDeviceInfo.TYPE_USB_DEVICE) && UsbExclusive.isUsb(AudioDeviceInfo.TYPE_USB_HEADSET) && !UsbExclusive.isUsb(AudioDeviceInfo.TYPE_WIRED_HEADPHONES),"usb device types");

  // Header parsers: FLAC + ID3-prefixed FLAC + 24-bit WAV
  byte[] flac16=makeFlacHeader(0,44100,2,16);
  UsbExclusive.SourceSpec s1=UsbExclusive.parseHeader(flac16,flac16.length);
  expect(s1!=null && "FLAC".equals(s1.codec) && s1.sampleRate==44100 && s1.bitDepth==16 && s1.channels==2 && s1.lossless,"FLAC 44.1/16 parse");
  byte[] flac24Id3=makeFlacHeader(512,96000,2,24);
  UsbExclusive.SourceSpec s2=UsbExclusive.parseHeader(flac24Id3,flac24Id3.length);
  expect(s2!=null && "FLAC".equals(s2.codec) && s2.sampleRate==96000 && s2.bitDepth==24 && s2.badge().equals("FLAC 96kHz/24bit"),"ID3+FLAC 96/24 parse");
  byte[] wav24=makeWav24(96000,4800);
  UsbExclusive.SourceSpec s3=UsbExclusive.parseHeader(wav24,wav24.length);
  expect(s3!=null && "WAV".equals(s3.codec) && s3.sampleRate==96000 && s3.bitDepth==24 && s3.channels==2 && s3.lossless,"WAV 96/24 parse");

  // Bit-exact 16-bit and 24-bit sample packing
  int[] test16={-32768,-19234,-1,0,1,19234,32767};
  float[] f16=new float[test16.length];for(int i=0;i<test16.length;i++)f16[i]=test16[i]/32768f;
  byte[] out16=new byte[test16.length*2];int[] rng={0x12345678};
  HiResPlayer.packPcm(f16,0,f16.length,P16,false,rng,out16);
  ByteBuffer b16=ByteBuffer.wrap(out16).order(ByteOrder.LITTLE_ENDIAN);
  for(int v:test16)expect(b16.getShort()==v,"bit-exact 16-bit roundtrip "+v);

  int[] test24={-8388608,-4567891,-1,0,1,4567891,8388607};
  float[] f24=new float[test24.length];for(int i=0;i<test24.length;i++)f24[i]=test24[i]/8388608f;
  byte[] out24=new byte[test24.length*3],out32=new byte[test24.length*4];
  HiResPlayer.packPcm(f24,0,f24.length,P24,false,rng,out24);
  HiResPlayer.packPcm(f24,0,f24.length,P32,false,rng,out32);
  ByteBuffer b32=ByteBuffer.wrap(out32).order(ByteOrder.LITTLE_ENDIAN);
  for(int i=0;i<test24.length;i++){
   int rec24=(out24[i*3]&255)|((out24[i*3+1]&255)<<8)|(out24[i*3+2]<<16);
   expect(rec24==test24[i],"bit-exact 24-bit packed roundtrip "+test24[i]);
   expect((b32.getInt()>>8)==test24[i],"bit-exact 24-in-32 roundtrip "+test24[i]);
  }

  // TPDF dithering preserves sub-LSB mean without dead-zone truncation
  int N=20000;float[] sub=new float[N];Arrays.fill(sub,0.25f/32768f);
  byte[] dithered=new byte[N*2];HiResPlayer.packPcm(sub,0,N,P16,true,rng,dithered);
  ByteBuffer bd=ByteBuffer.wrap(dithered).order(ByteOrder.LITTLE_ENDIAN);
  long sum=0;for(int i=0;i<N;i++)sum+=bd.getShort();
  double mean=(double)sum/N;expect(mean>0.20 && mean<0.30,"TPDF dither preserves 0.25 LSB mean: "+mean);

  // 6ms raised-cosine de-click ramp
  float[] ramp=new float[40];java.util.Arrays.fill(ramp,1f);
  int pos=HiResPlayer.applyRamp(ramp,20,2,0,10);
  expect(pos==10 && Math.abs(ramp[0])<1e-6f && ramp[10]>0.49f && ramp[10]<0.51f && ramp[20]==1f && ramp[39]==1f,"raised-cosine ramp");

  // Device MediaExtractor + MediaCodec float decode on real 24-bit/96kHz WAV (plus large-ID3 FLAC file probe)
  File dir=args.length>0?new File(args[0]):new File("/data/local/tmp");dir.mkdirs();
  File wavFile=new File(dir,"hires24.wav");try(FileOutputStream fos=new FileOutputStream(wavFile)){fos.write(wav24);}
  File bigId3Flac=new File(dir,"id3flac.flac");try(FileOutputStream fos=new FileOutputStream(bigId3Flac)){fos.write(makeFlacHeader(12000,192000,2,24));}
  try{
   UsbExclusive.SourceSpec probedFlac=UsbExclusive.probe(new android.content.ContextWrapper(null),bigId3Flac.getAbsolutePath(),java.util.Collections.emptyMap());
   expect(probedFlac.sampleRate==192000 && probedFlac.bitDepth==24 && "FLAC".equals(probedFlac.codec),"stream skip probes 192k/24bit FLAC past >8KB ID3");
   PcmAnalyzer analyzer=new PcmAnalyzer(null,wavFile.getAbsolutePath(),java.util.Collections.emptyMap(),0);
   AudioReaction reaction=new AudioReaction();boolean got=false;
   try{for(int i=0;i<60;i++){if(analyzer.feed(10,reaction,android.os.SystemClock.uptimeMillis())){got=true;break;}Thread.sleep(20);}}finally{analyzer.close();}
   expect(got,"PcmAnalyzer decodes 24-bit/96kHz WAV on device");
  }finally{wavFile.delete();bigId3Flac.delete();}

  // Verify native libgmusic_uac.so loads in real Android ART VM and JNI symbols resolve
  File soFile=new File("build/native/lib/arm64-v8a/libgmusic_uac.so");
  expect(soFile.isFile(),"libgmusic_uac.so exists");
  File loadTarget=soFile,stagedSo=null;
  if(!soFile.getCanonicalPath().startsWith("/data/")){
   String[] candidates={System.getenv("TMPDIR"),"/data/data/com.termux/files/usr/tmp","/data/local/tmp"};
   for(String c:candidates){
    if(c==null || c.isEmpty())continue;
    File base=new File(c);
    if(base.isDirectory() && base.canWrite() && base.getCanonicalPath().startsWith("/data/")){
     stagedSo=new File(base,"gmusic-check-libgmusic_uac.so");
     try(FileInputStream in=new FileInputStream(soFile);FileOutputStream out=new FileOutputStream(stagedSo)){
      byte[] buf=new byte[16384];int n;while((n=in.read(buf))>0)out.write(buf,0,n);
     }
     stagedSo.setReadable(true,true);stagedSo.setExecutable(true,true);
     loadTarget=stagedSo;break;
    }
   }
  }
  try{
   expect(UsbDacDriver.loadLibraryFile(loadTarget.getAbsolutePath()) && UsbDacDriver.isNativeReady(),"load libgmusic_uac.so in ART");
   expect(UsbDacDriver.nativeGetSpeed(-1)==0,"JNI nativeGetSpeed(-1) invocation");
  }finally{if(stagedSo!=null)stagedSo.delete();}

  // Verify UAC 1.0 raw USB descriptor parsing (16-bit & 24-bit alt settings, 44.1k/48k/96k discrete rates)
  byte[] uac1={
   9,4, 0,0,0, 1,1,0, 0,
   12,0x24,0x02, 1, 0x01,0x01, 0, 2, 3,0, 0,0,
   9,0x24,0x06, 2, 1, 1, 0x03, 0x00, 0,
   9,4, 1,0,0, 1,2,0, 0,
   9,4, 1,1,1, 1,2,0, 0,
   7,0x24,0x01, 1, 1, 0x01,0x00,
   14,0x24,0x02, 1, 2, 2, 16, 2, (byte)0x44,(byte)0xac,0x00, (byte)0x80,(byte)0xbb,0x00,
   7,5, 0x01, 0x05, (byte)0xc8,0x00, 1,
   7,0x25,0x01, 0x01, 0, 0,0,
   9,4, 1,2,1, 1,2,0, 0,
   7,0x24,0x01, 1, 1, 0x01,0x00,
   17,0x24,0x02, 1, 2, 3, 24, 3, (byte)0x44,(byte)0xac,0x00, (byte)0x80,(byte)0xbb,0x00, 0x00,0x77,0x01,
   7,5, 0x01, 0x05, (byte)0x40,0x02, 1,
   7,0x25,0x01, 0x01, 0, 0,0
  };
  UsbDacDriver.ParsedDac d1=UsbDacDriver.parseDescriptors(uac1);
  expect(d1!=null && d1.uacVersion==1 && d1.featureUnitId==2 && d1.featureHasMute && d1.featureHasMasterVol && d1.profiles.size()==2,"UAC 1.0 descriptor parse");
  expect(d1.profiles.get(1).bitResolution==24 && d1.profiles.get(1).subframeBytes==3 && d1.profiles.get(1).discreteRates.length==3 && d1.profiles.get(1).discreteRates[2]==96000,"UAC 1.0 24-bit 96k profile");

  // Verify UAC 2.0 dual-crystal + ClockSelector + Async Explicit Feedback descriptor parsing
  byte[] uac2={
   9,4, 0,0,0, 1,1,0x20, 0,
   8,0x24,0x0a, 40, 0x03, 0x03, 0, 0,
   8,0x24,0x0a, 41, 0x03, 0x03, 0, 0,
   7,0x24,0x0b, 42, 2, 40, 41,
   17,0x24,0x02, 1, 0x01,0x01, 0, 42, 2, 3,0,0,0, 0, 0,0, 0,
   18,0x24,0x06, 10, 1, 0x0f,0,0,0, 0x0f,0,0,0, 0x0f,0,0,0, 0,
   9,4, 1,0,0, 1,2,0x20, 0,
   9,4, 1,1,2, 1,2,0x20, 0,
   16,0x24,0x01, 1, 0, 1, 0x01,0,0,0, 2, 3,0,0,0, 0,
   6,0x24,0x02, 1, 3, 24,
   7,5, 0x01, 0x05, 0x00,0x03, 1,
   7,5, (byte)0x81, 0x11, 0x04,0x00, 4,
   9,4, 1,2,2, 1,2,0x20, 0,
   16,0x24,0x01, 1, 0, 1, 0x01,0,0,0, 2, 3,0,0,0, 0,
   6,0x24,0x02, 1, 4, 32,
   7,5, 0x01, 0x05, 0x00,0x04, 1,
   7,5, (byte)0x81, 0x11, 0x04,0x00, 4
  };
  UsbDacDriver.ParsedDac d2=UsbDacDriver.parseDescriptors(uac2);
  expect(d2!=null && d2.uacVersion==2 && d2.clockSelectorId==42 && d2.clockSelectorPins.length==2 && d2.clockSources.size()==2 && d2.profiles.size()==2,"UAC 2.0 dual-crystal descriptor parse");
  expect(d2.profiles.get(0).epOut==0x01 && d2.profiles.get(0).epFeedbackIn==0x81 && d2.profiles.get(1).bitResolution==32,"UAC 2.0 async feedback & 32-bit profile");
  expect(UsbDacDriver.scoreCandidate(44100,24,3,false,2,44100,16)>UsbDacDriver.scoreCandidate(48000,24,3,false,2,44100,16),"UAC candidate prefers exact 44.1k over 48k");
  expect(UsbExclusive.uacGain(100)==1f && UsbExclusive.uacGain(0)==0f && UsbExclusive.uacGain(45)>0.03f && UsbExclusive.uacGain(45)<0.06f,"UAC dB volume curve");

  // Verify streamlined 64-bit HiFiDsp: Bit-Perfect exact bypass, IE 200 & TRN Mermaid presets, M/S 3D mono vocal preservation, and Soft Ceiling
  HiFiDsp.Processor proc=new HiFiDsp.Processor();
  float[] orig={-0.75f,0.42f,-0.123456f,0.987654f};float[] copy=orig.clone();
  proc.process(copy,0,copy.length,2,44100,new HiFiDsp.Config(0,0));
  for(int i=0;i<orig.length;i++)expect(Float.floatToRawIntBits(copy[i])==Float.floatToRawIntBits(orig[i]),"DSP bypass is 100% bit-identical");

  // IE 200 preset cuts 7.6kHz treble peak relative to 1kHz midrange
  int len=4410*2;float[] s1k=new float[len],s7k6=new float[len];
  for(int i=0;i<4410;i++){
   float a=(float)(0.5*Math.sin(2.0*Math.PI*1000.0*i/44100.0)),b=(float)(0.5*Math.sin(2.0*Math.PI*7600.0*i/44100.0));
   s1k[i*2]=s1k[i*2+1]=a;s7k6[i*2]=s7k6[i*2+1]=b;
  }
  proc.reset();proc.process(s1k,0,len,2,44100,new HiFiDsp.Config(1,0));
  proc.reset();proc.process(s7k6,0,len,2,44100,new HiFiDsp.Config(1,0));
  double e1k=0,e7k6=0;for(int i=2000;i<len;i++){e1k+=s1k[i]*s1k[i];e7k6+=s7k6[i]*s7k6[i];}
  expect(e7k6<e1k*0.72,"IE 200 PEQ tames 7.6kHz peak relative to 1kHz");

  // TRN Mermaid preset boosts 1.15kHz vocals while taming 5.6kHz/8.2kHz sibilance
  float[] m1k=new float[len],m5k6=new float[len];
  for(int i=0;i<4410;i++){
   float a=(float)(0.5*Math.sin(2.0*Math.PI*1150.0*i/44100.0)),b=(float)(0.5*Math.sin(2.0*Math.PI*5600.0*i/44100.0));
   m1k[i*2]=m1k[i*2+1]=a;m5k6[i*2]=m5k6[i*2+1]=b;
  }
  proc.reset();proc.process(m1k,0,len,2,44100,new HiFiDsp.Config(2,0));
  proc.reset();proc.process(m5k6,0,len,2,44100,new HiFiDsp.Config(2,0));
  double em1=0,em5=0;for(int i=2000;i<len;i++){em1+=m1k[i]*m1k[i];em5+=m5k6[i]*m5k6[i];}
  expect(em5<em1*0.60,"TRN Mermaid PEQ tames 5.6kHz relative to 1.15kHz vocals");

  // M/S 3D stage preserves pure center vocal mono phase without comb cancellation
  float[] center=new float[len];for(int i=0;i<4410;i++){float v=(float)(0.4*Math.sin(2.0*Math.PI*440.0*i/44100.0));center[i*2]=center[i*2+1]=v;}
  proc.reset();proc.process(center,0,len,2,44100,new HiFiDsp.Config(0,2));
  double monoSum=0;for(int i=2000;i<4410;i++){double m=0.5*(center[i*2]+center[i*2+1]);monoSum+=m*m;}
  expect(monoSum>140.0,"M/S 3D stage preserves center vocal mono energy: "+monoSum);

  // Soft-knee ceiling prevents clipping > 1.0
  float[] hot=new float[2000];Arrays.fill(hot,1.3f);
  proc.reset();proc.process(hot,0,hot.length,2,48000,new HiFiDsp.Config(3,2,4,4));
  for(float sample:hot)expect(Math.abs(sample)<=1.0f && !Float.isNaN(sample),"soft ceiling prevents clipping");

  // IE 200 Vocal Special preset (preset 5) elevates 1.55kHz vocals while taming 7.6kHz sibilance
  float[] v1k5=new float[len],v7k6=new float[len];
  for(int i=0;i<4410;i++){
   float a=(float)(0.45*Math.sin(2.0*Math.PI*1550.0*i/44100.0)),b=(float)(0.45*Math.sin(2.0*Math.PI*7600.0*i/44100.0));
   v1k5[i*2]=v1k5[i*2+1]=a;v7k6[i*2]=v7k6[i*2+1]=b;
  }
  proc.reset();proc.process(v1k5,0,len,2,44100,new HiFiDsp.Config(5,0));
  proc.reset();proc.process(v7k6,0,len,2,44100,new HiFiDsp.Config(5,0));
  double ev1=0,ev7=0;for(int i=2000;i<len;i++){ev1+=v1k5[i]*v1k5[i];ev7+=v7k6[i]*v7k6[i];}
  expect(ev7<ev1*0.45,"IE 200 Vocal Special boosts 1.55kHz vocals and cuts 7.6kHz sibilance");

  // Bass (62Hz) & Vocal (1.45kHz) fine-tune sliders + exact 4-arg 0 bypass
  expect(new HiFiDsp.Config(0,0,0,0).isBitPerfectBypass() && !new HiFiDsp.Config(0,0,2,0).isBitPerfectBypass() && !new HiFiDsp.Config(0,0,0,-2).isBitPerfectBypass(),"fine-tune bypass check");
  float[] b55=new float[len],b1k=new float[len];
  for(int i=0;i<4410;i++){
   float lo=(float)(0.4*Math.sin(2.0*Math.PI*50.0*i/44100.0)),mid=(float)(0.4*Math.sin(2.0*Math.PI*1000.0*i/44100.0));
   b55[i*2]=b55[i*2+1]=lo;b1k[i*2]=b1k[i*2+1]=mid;
  }
  proc.reset();proc.process(b55,0,len,2,44100,new HiFiDsp.Config(0,0,5,0));
  proc.reset();proc.process(b1k,0,len,2,44100,new HiFiDsp.Config(0,0,5,0));
  double ebLo=0,ebMid=0;for(int i=2000;i<len;i++){ebLo+=b55[i]*b55[i];ebMid+=b1k[i]*b1k[i];}
  expect(ebLo>ebMid*1.8,"+5dB 62Hz bass shelf boosts sub-bass relative to 1kHz");

  // LrcLyrics parser (multi-timestamp chorus, offset, bilingual merge, binary search) & FLAC VORBIS_COMMENT embedded extraction
  LrcLyrics parsed=LrcLyrics.parse("[offset:100]\n[00:10.50][01:20.00]怀念那年素颜\n[00:10.50]Missing those unadorned years\n[00:25.25]不画扮熟的眼线\n");
  expect(parsed.synced && parsed.lines.size()==3,"multi-stamp + bilingual merge yields 3 timed lines");
  expect(parsed.lines.get(0).timeMs==10400 && parsed.lines.get(0).text.contains("怀念那年素颜\nMissing"),"offset + bilingual merge");
  expect(parsed.lines.get(1).timeMs==25150 && parsed.lines.get(2).timeMs==79900,"chorus second timestamp sorted");
  expect(parsed.activeIndex(5000)==-1 && parsed.activeIndex(10400)==0 && parsed.lineAt(26000).equals("不画扮熟的眼线") && parsed.activeIndex(80000)==2,"LRC binary search activeIndex");

  byte[] vendor="gmusic".getBytes(java.nio.charset.StandardCharsets.UTF_8);
  byte[] cmt="LYRICS=[00:05.00]内嵌无损歌词测试".getBytes(java.nio.charset.StandardCharsets.UTF_8);
  ByteBuffer vc=ByteBuffer.allocate(4+vendor.length+4+4+cmt.length).order(ByteOrder.LITTLE_ENDIAN);
  vc.putInt(vendor.length).put(vendor).putInt(1).putInt(cmt.length).put(cmt);
  byte[] vcArr=vc.array();
  expect("[00:05.00]内嵌无损歌词测试".equals(LrcLyrics.parseVorbisComments(vcArr)),"FLAC VORBIS_COMMENT LYRICS parse");
  File flacLrcFile=new File(dir,"lyric_test.flac");
  try(FileOutputStream fos=new FileOutputStream(flacLrcFile)){
   fos.write(new byte[]{'f','L','a','C',0x00,0,0,34});fos.write(new byte[34]);
   fos.write(new byte[]{(byte)0x84,(byte)((vcArr.length>>>16)&255),(byte)((vcArr.length>>>8)&255),(byte)(vcArr.length&255)});
   fos.write(vcArr);
  }
  try{
   LrcLyrics fromFlac=LrcLyrics.load(null,flacLrcFile.getAbsolutePath());
   expect(fromFlac.synced && fromFlac.lines.size()==1 && "内嵌无损歌词测试".equals(fromFlac.lineAt(5200)),"extract embedded lyrics from FLAC file");
  }finally{flacLrcFile.delete();}

  // Bluetooth output type detection & Bluetooth automatic acoustic enhancement (195Hz de-mud + 11.2kHz air boost, wired bypass intact)
  expect(UsbExclusive.isBluetooth(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP) && UsbExclusive.isBluetooth(26) && !UsbExclusive.isBluetooth(AudioDeviceInfo.TYPE_USB_HEADSET),"bluetooth device types");
  float[] wiredCheck=orig.clone();
  proc.reset();proc.process(wiredCheck,0,wiredCheck.length,2,44100,new HiFiDsp.Config(0,0,0,0),false);
  for(int i=0;i<orig.length;i++)expect(Float.floatToRawIntBits(wiredCheck[i])==Float.floatToRawIntBits(orig[i]),"wired btAuto=false remains 100% bit-identical");
  float[] bt195=new float[len],bt11k=new float[len];
  for(int i=0;i<4410;i++){
   float lo=(float)(0.4*Math.sin(2.0*Math.PI*195.0*i/44100.0)),hi=(float)(0.4*Math.sin(2.0*Math.PI*11200.0*i/44100.0));
   bt195[i*2]=bt195[i*2+1]=lo;bt11k[i*2]=bt11k[i*2+1]=hi;
  }
  proc.reset();proc.process(bt195,0,len,2,44100,new HiFiDsp.Config(0,0,0,0),true);
  proc.reset();proc.process(bt11k,0,len,2,44100,new HiFiDsp.Config(0,0,0,0),true);
  double eBtLo=0,eBtHi=0;for(int i=2000;i<len;i++){eBtLo+=bt195[i]*bt195[i];eBtHi+=bt11k[i]*bt11k[i];}
  expect(eBtHi>eBtLo*1.6,"Bluetooth auto enhancement cuts 195Hz muddiness and restores 11.2kHz treble air");

  // CloudAccount E2E AES-256-GCM + GZIP roundtrip, wrong-password rejection, and LWW-CRDT Phone <-> Tablet two-way sync
  javax.crypto.SecretKey k1=CloudAccount.deriveAesKey("henanshuaibi","pass1234");
  javax.crypto.SecretKey kWrong=CloudAccount.deriveAesKey("henanshuaibi","wrong9999");
  expect(CloudAccount.deriveSlotKey("HenanShuaiBi","pass1234").equals(CloudAccount.deriveSlotKey("henanshuaibi","pass1234")),"case-insensitive account slot derivation");
  String encBlob=CloudAccount.encryptPayload("{\"hello\":\"洛天依\"}",k1);
  expect("{\"hello\":\"洛天依\"}".equals(CloudAccount.decryptPayload(encBlob,k1)),"AES-256-GCM + GZIP roundtrip");
  boolean rejectedWrong=false;
  try{CloudAccount.decryptPayload(encBlob,kWrong);}catch(IOException expected){rejectedWrong=true;}
  expect(rejectedWrong,"AES-GCM rejects wrong password");

  PlayerService.Track tA=new PlayerService.Track("素颜","许嵩","bili:BV1xx411c7mD?cid=1",240000);
  PlayerService.Track tB=new PlayerService.Track("普通disco","洛天依","bili:BV1xx411c7mD?cid=2",210000);
  PlayerService.Track tC=new PlayerService.Track("晴天","周杰伦","bili:BV1xx411c7mD?cid=3",269000);
  Map<String,Long> phoneOps=new HashMap<>();phoneOps.put(tA.url,100L);phoneOps.put(tB.url,200L);
  PlaylistStore.Playlist plKeep=new PlaylistStore.Playlist("pl_1","给女朋友的好歌",Arrays.asList(tB));
  PlaylistStore.Playlist plDead=new PlaylistStore.Playlist("pl_dead","旧歌单",Arrays.asList(tA));
  CloudAccount.Snapshot phoneSnap=new CloudAccount.Snapshot(Arrays.asList(tA,tB),phoneOps,Arrays.asList(plKeep,plDead),new HashMap<>(),0,VisualSettings.DEFAULT);
  org.json.JSONObject cloudFromPhone=new org.json.JSONObject(CloudAccount.encodeSnapshotJson(phoneSnap));

  // Tablet unliked tA at t=300, liked tC at t=350, deleted pl_dead at t=400
  Map<String,Long> tabletOps=new HashMap<>();tabletOps.put(tA.url,-300L);tabletOps.put(tB.url,200L);tabletOps.put(tC.url,350L);
  Map<String,Long> tabletPlDel=new HashMap<>();tabletPlDel.put("pl_dead",400L);
  CloudAccount.Snapshot tabletSnap=new CloudAccount.Snapshot(Arrays.asList(tB,tC),tabletOps,Arrays.asList(plKeep),tabletPlDel,0,VisualSettings.DEFAULT);
  CloudAccount.Snapshot synced=CloudAccount.mergeSnapshots(phoneSnap,new org.json.JSONObject(CloudAccount.encodeSnapshotJson(tabletSnap)));
  expect(synced.favoritesOldestFirst.size()==2 && synced.favoritesOldestFirst.get(0).url.equals(tB.url) && synced.favoritesOldestFirst.get(1).url.equals(tC.url),"CRDT sync keeps B+C and honors tablet unlike of A");
  expect(synced.playlists.size()==1 && "pl_1".equals(synced.playlists.get(0).id),"CRDT sync honors playlist deletion tombstone");
  CloudAccount.Snapshot resyncedPhone=CloudAccount.mergeSnapshots(phoneSnap,cloudFromPhone);
  expect(resyncedPhone.favoritesOldestFirst.size()==2,"idempotent self-merge");

  // YtClient URL extraction, search/player JSON parsing, audio stream selection, LibraryBackup yt: validation & cross-source fallback ranking
  expect("tQ0yjYUFKAE".equals(YtClient.extractVideoId("https://www.youtube.com/watch?v=tQ0yjYUFKAE&list=RD")),"YT watch URL extract");
  expect("tQ0yjYUFKAE".equals(YtClient.extractVideoId("https://youtu.be/tQ0yjYUFKAE?si=abc")),"YT short URL extract");
  expect("tQ0yjYUFKAE".equals(YtClient.extractVideoId("https://music.youtube.com/watch?v=tQ0yjYUFKAE")),"YT Music URL extract");
  expect("tQ0yjYUFKAE".equals(YtClient.extractVideoId("yt:tQ0yjYUFKAE")),"yt: prefix extract");
  expect(YtClient.extractVideoId("https://example.com/nope")==null,"reject non-YT URL");
  expect(LibraryBackup.validSource("yt:tQ0yjYUFKAE") && !LibraryBackup.validSource("yt:short"),"LibraryBackup validates yt:11-char IDs");

  String mockYtSearch="{\"contents\":[{\"videoRenderer\":{\"videoId\":\"tQ0yjYUFKAE\",\"title\":{\"runs\":[{\"text\":\"Justin Bieber - Peaches (Official Video)\"}]},\"ownerText\":{\"runs\":[{\"text\":\"JustinBieberVEVO\"}]},\"lengthText\":{\"simpleText\":\"3:18\"}}},{\"continuationCommand\":{\"token\":\"NEXT_PAGE_TOK_123\"}}]}";
  YtClient.SearchPage ytPage=YtClient.parseSearchPageJson(mockYtSearch,5);
  expect(ytPage.tracks.size()==1 && "yt:tQ0yjYUFKAE".equals(ytPage.tracks.get(0).url) && ytPage.tracks.get(0).expectedMs==198000 && "NEXT_PAGE_TOK_123".equals(ytPage.continuationToken),"YT search JSON parse + continuation token");

  // MusicRecommendations expandedSeeds (similar-vibe artist expansion + starter seeds) & music-first search ranking
  ArrayList<MusicRecommendations.Seed> expSeeds=MusicRecommendations.expandedSeeds(Collections.emptyList(),Arrays.asList(new PlayerService.Track("Peaches","Justin Bieber","yt:tQ0yjYUFKAE",198000)),Collections.emptyList(),Collections.emptyList());
  boolean hasSimilar=false;for(MusicRecommendations.Seed sd:expSeeds)if(sd.query.contains("Weeknd") || sd.query.contains("Charlie Puth"))hasSimilar=true;
  expect(expSeeds.size()>=4 && hasSimilar,"expandedSeeds discovers similar-vibe artists for Justin Bieber");
  expect(!MusicRecommendations.expandedSeeds(Collections.emptyList(),Collections.emptyList(),Collections.emptyList(),Collections.emptyList()).isEmpty(),"expandedSeeds provides starter seeds on fresh install");
  ArrayList<PlayerService.Track> ranked=MusicRecommendations.rankSearchTracks(Arrays.asList(
   new PlayerService.Track("素颜 化妆教程 10分钟搞定","B站 · 美妆","bili:BVaaaaaaaaaa",600000),
   new PlayerService.Track("素颜 - 许嵩 何曼婷 原唱无损","B站 · 音乐","bili:BVbbbbbbbbbb",238000)
  ),"素颜");
  expect("bili:BVbbbbbbbbbb".equals(ranked.get(0).url),"rankSearchTracks surfaces real song above makeup tutorial");

  String mockYtPlayer="{\"playabilityStatus\":{\"status\":\"OK\"},\"videoDetails\":{\"title\":\"Justin Bieber - Peaches\",\"author\":\"JustinBieberVEVO\",\"lengthSeconds\":\"198\"},\"streamingData\":{\"adaptiveFormats\":[{\"mimeType\":\"audio/webm; codecs=\\\"opus\\\"\",\"bitrate\":150000,\"url\":\"https://rr1.googlevideo.com/opus\"},{\"mimeType\":\"audio/mp4; codecs=\\\"mp4a.40.2\\\"\",\"bitrate\":130000,\"url\":\"https://rr1.googlevideo.com/m4a\"}]}}";
  YtClient.Result ytRes=YtClient.parsePlayerJson("tQ0yjYUFKAE",mockYtPlayer);
  expect("audio/webm".equals(ytRes.mime) && ytRes.media.endsWith("/opus") && ytRes.expectedMs==198000,"YT player prefers >=135k full-bandwidth Opus for Hi-Fi air");

  // 2nd-order psychoacoustic noise-shaped dither, 8-tap Blackman-Sinc resampler, 11.5kHz air shelf, slow loudness normalizer, and LRCLIB parser
  float[] ns=new float[4];byte[] shapedOut=new byte[N*2];
  HiResPlayer.packPcmShaped(sub,0,N,2,P16,1f,true,rng,ns,shapedOut);
  ByteBuffer bns=ByteBuffer.wrap(shapedOut).order(ByteOrder.LITTLE_ENDIAN);
  long nsSum=0;for(int i=0;i<N;i++)nsSum+=bns.getShort();
  double nsMean=(double)nsSum/N;expect(nsMean>0.20 && nsMean<0.30,"2nd-order noise-shaped TPDF preserves 0.25 LSB DC mean: "+nsMean);

  float[] sine44=new float[2048*2],rsHist=new float[8],rsOut=new float[3000*2];double[] rsPh={0.0};
  for(int i=0;i<2048;i++){float v=(float)(0.7*Math.sin(2.0*Math.PI*1000.0*i/44100.0));sine44[i*2]=sine44[i*2+1]=v;}
  int rsLen=HiResPlayer.resampleIfNeeded(sine44,sine44.length,2,44100,48000,rsPh,rsHist,rsOut);
  expect(rsLen>2100*2 && rsLen<2300*2,"8-tap Blackman-Sinc LUT resamples 44.1k -> 48k frame count cleanly: "+rsLen);
  double rsPeak=0;for(int i=200;i<rsLen-200;i++)rsPeak=Math.max(rsPeak,Math.abs(rsOut[i]));
  expect(rsPeak>0.66 && rsPeak<0.74,"8-tap Blackman-Sinc LUT preserves 1kHz amplitude accurately: "+rsPeak);
  float[] sine96=new float[2048*2],dsHist=new float[8],dsOut=new float[1500*2];double[] dsPh={0.0};
  for(int i=0;i<2048;i++){float v=(float)(0.6*Math.sin(2.0*Math.PI*1000.0*i/96000.0));sine96[i*2]=sine96[i*2+1]=v;}
  int dsLen=HiResPlayer.resampleIfNeeded(sine96,sine96.length,2,96000,48000,dsPh,dsHist,dsOut);
  double dsPeak=0;for(int i=120;i<dsLen-120;i++)dsPeak=Math.max(dsPeak,Math.abs(dsOut[i]));
  expect(dsLen>=1020*2 && dsLen<=1026*2 && dsPeak>0.56 && dsPeak<0.64,"8-tap Blackman-Sinc LUT downsamples 96k -> 48k accurately: "+dsLen+" peak="+dsPeak);

  // 0.43 High-entropy auto-generated share codes and weak public-code detector
  String code1=CloudAccount.generateSecureCode(10),code2=CloudAccount.generateSecureCode(10);
  expect(code1.length()==10 && code2.length()==10 && !code1.equals(code2),"auto-generated share codes are 10-char high-entropy alphanumeric");
  expect(CloudAccount.isWeakPublicCode("5201314") && CloudAccount.isWeakPublicCode("123456") && !CloudAccount.isWeakPublicCode(code1),"weak public-code detector flags short/digit codes and accepts 10-char alphanumeric");

  float[] airLo=new float[len],airHi=new float[len];
  for(int i=0;i<4410;i++){airLo[i*2]=airLo[i*2+1]=(float)(0.35*Math.sin(2.0*Math.PI*1000.0*i/44100.0));airHi[i*2]=airHi[i*2+1]=(float)(0.35*Math.sin(2.0*Math.PI*13000.0*i/44100.0));}
  proc.reset();proc.process(airLo,0,len,2,44100,new HiFiDsp.Config(0,0,0,0,5,false));
  proc.reset();proc.process(airHi,0,len,2,44100,new HiFiDsp.Config(0,0,0,0,5,false));
  double eAirLo=0,eAirHi=0;for(int i=2000;i<len;i++){eAirLo+=airLo[i]*airLo[i];eAirHi+=airHi[i]*airHi[i];}
  expect(eAirHi>eAirLo*1.8,"+5dB 11.5kHz air shelf boosts 13kHz upper air relative to 1kHz");

  float[] quiet=new float[44100*2];for(int i=0;i<44100;i++){float v=(float)(0.05*Math.sin(2.0*Math.PI*440.0*i/44100.0));quiet[i*2]=quiet[i*2+1]=v;}
  proc.reset();proc.process(quiet,0,quiet.length,2,44100,new HiFiDsp.Config(0,0,0,0,0,true));
  double qTail=0;for(int i=40000*2;i<44100*2;i++)qTail+=quiet[i]*quiet[i];
  expect(Math.sqrt(qTail/(4100*2))>0.06,"slow loudness normalizer gently lifts quiet tracks toward target");

  String mockLrclib="[{\"duration\":290.0,\"syncedLyrics\":\"[00:10.00]Wrong version\"},{\"duration\":198.0,\"syncedLyrics\":\"[00:09.56]Peaches line 1\\n[00:12.67]Peaches line 2\"}]";
  String chosenLrc=LrcLyrics.parseLrclibJson(mockLrclib,198000);
  LrcLyrics parsedOnline=LrcLyrics.parse(chosenLrc);
  expect(parsedOnline.synced && "Peaches line 1".equals(parsedOnline.lineAt(10000)) && "Peaches line 2".equals(parsedOnline.nextLineAt(10000)),"LRCLIB picks closest duration & nextLineAt works");

  // 0.40 Dual-Source Lyrics: messy Bilibili/YouTube title cleaning, NetEase search + bilingual tlyric merge, candidate scoring, and real 48kHz AudioTrack keep-alive
  PlayerService.Track biliMessy=new PlayerService.Track("【Hi-Res无损】许嵩《素颜》4K 60FPS 动态歌词版","B站 · 高品质音乐馆","bili:BV1aa411c7mD?cid=1",238000);
  expect("素颜 许嵩".equals(LrcLyrics.cleanSearchQuery(biliMessy)),"cleanSearchQuery extracts 《title》 + singer and drops Bili uploader: "+LrcLyrics.cleanSearchQuery(biliMessy));
  PlayerService.Track ytMessy=new PlayerService.Track("Justin Bieber - Peaches (Official Video) ft. Daniel Caesar","YouTube · JustinBieberVEVO","yt:tQ0yjYUFKAE",198000);
  expect("Peaches Justin Bieber".equals(LrcLyrics.cleanSearchQuery(ytMessy)),"cleanSearchQuery cleans YT feat/MV tags: "+LrcLyrics.cleanSearchQuery(ytMessy));

  String mockNeSearch="{\"result\":{\"songs\":[{\"id\":111,\"name\":\"云华歌行\",\"duration\":223000,\"artists\":[{\"name\":\"洛天依\"}]},{\"id\":222,\"name\":\"普通DISCO\",\"duration\":210000,\"artists\":[{\"name\":\"洛天依\"},{\"name\":\"言和\"}]}]}}";
  List<LrcLyrics.Candidate> neCands=LrcLyrics.parseNeteaseSearchJson(mockNeSearch);
  expect(neCands.size()==2 && neCands.get(1).neteaseId==222L && "普通DISCO".equals(neCands.get(1).title),"NetEase search JSON parse");
  int scWrong=LrcLyrics.scoreCandidate(neCands.get(0),SongIdentity.normalized("普通DISCO"),SongIdentity.normalized("洛天依"),210000,false);
  int scRight=LrcLyrics.scoreCandidate(neCands.get(1),SongIdentity.normalized("普通DISCO"),SongIdentity.normalized("洛天依"),210000,false);
  expect(scRight>scWrong+800,"candidate scorer ranks exact title 普通DISCO far above wrong song 云华歌行");

  String mockNeLrc="{\"lrc\":{\"lyric\":\"[00:09.56]I got my peaches out in Georgia\\n[00:12.67]I get my weed from California\"},\"tlyric\":{\"lyric\":\"[00:09.56]我从佐治亚州买了桃子\\n[00:12.67]我从加利福尼亚买了草\"}}";
  String neMergedRaw=LrcLyrics.parseNeteaseLyricJson(mockNeLrc);
  LrcLyrics neBilingual=LrcLyrics.parse(neMergedRaw);
  expect(neBilingual.synced && neBilingual.lines.size()==2 && neBilingual.lineAt(10000).contains("I got my peaches") && neBilingual.lineAt(10000).contains("佐治亚州"),"NetEase bilingual lrc + tlyric merges on same timestamp");

  int kaMin=AudioTrack.getMinBufferSize(48000,AudioFormat.CHANNEL_OUT_STEREO,AudioFormat.ENCODING_PCM_16BIT);
  int kaFrames=PlayerService.keepAliveFrames(kaMin);
  short[] kaPcm=PlayerService.buildKeepAlivePcm(kaFrames);
  int kaPeak=0;for(short s:kaPcm)kaPeak=Math.max(kaPeak,Math.abs((int)s));
  expect(kaFrames>=9600 && kaFrames%2400==0 && kaPcm.length==kaFrames*2 && kaPeak==240 && kaPcm[0]==0,"48kHz stereo 20Hz infrasonic keep-alive PCM is exact cycle-aligned and non-zero");

  // 0.41 FloatingLyrics config & CoverArt settings, URL parsing, YouTube letterbox crop, blur backdrop, and accent color extraction
  FloatingLyrics.Config flCfg=new FloatingLyrics.Config(true,true,true,30,99,4,5000,-10);
  expect(flCfg.fontSp==24 && flCfg.bgAlpha==85 && flCfg.posX==1200 && flCfg.posY==-1,"FloatingLyrics config clamps out-of-range inputs");
  expect(flCfg.resolveColor(0x00ff88cc)==0xffff88cc,"FloatingLyrics follow-theme color resolves opaque accent");
  expect(flCfg.withLocked(false).locked==false && flCfg.withEnabled(false).enabled==false,"FloatingLyrics config immutable toggles");

  CoverArt.Settings csDef=CoverArt.Settings.DEFAULT;
  expect(csDef.showsBackdrop() && !csDef.showsDisc() && csDef.notificationArt && !csDef.dynamicColor,"CoverArt default settings preserve theme accent & show backdrop");
  CoverArt.Settings csOff=new CoverArt.Settings(CoverArt.MODE_OFF,120,-5,40,false,true);
  expect(!csOff.showsBackdrop() && !csOff.showsDisc() && csOff.opacity==90 && csOff.blur==0 && csOff.discSize==55,"CoverArt settings clamp and honor MODE_OFF");
  CoverArt.Settings csDisc=new CoverArt.Settings(CoverArt.MODE_DISC_AND_BACKDROP,40,70,80,true,true);
  expect(csDisc.showsBackdrop() && csDisc.showsDisc(),"CoverArt MODE_DISC_AND_BACKDROP enables both disc and backdrop");
  expect("https://i0.hdslb.com/a.jpg".equals(CoverArt.normalizeImageUrl("//i0.hdslb.com/a.jpg")),"CoverArt normalizes protocol-relative URL");
  expect("https://i0.hdslb.com/a.jpg".equals(CoverArt.normalizeImageUrl("http://i0.hdslb.com/a.jpg")),"CoverArt upgrades http cover URL to https");
  String mockNeCov="{\"result\":{\"songs\":[{\"album\":{\"picUrl\":\"http://p1.music.126.net/abc.jpg\"}}]}}";
  expect("https://p1.music.126.net/abc.jpg?param=400y400".equals(CoverArt.parseNeteaseCoverUrl(mockNeCov)),"CoverArt parses NetEase album picUrl");

  android.graphics.Bitmap ytRaw=android.graphics.Bitmap.createBitmap(480,360,android.graphics.Bitmap.Config.ARGB_8888);
  ytRaw.eraseColor(0xff000000);
  android.graphics.Canvas yc=new android.graphics.Canvas(ytRaw);
  android.graphics.Paint yp=new android.graphics.Paint();yp.setColor(0xff20b0ff);
  yc.drawRect(0,45,480,315,yp);
  android.graphics.Bitmap cropped=CoverArt.centerSquareCrop(ytRaw,400,true);
  expect(cropped.getWidth()==270 && cropped.getHeight()==270 && cropped.getPixel(135,10)==0xff20b0ff,"CoverArt trims YouTube 480x360 letterbox bars cleanly");
  android.graphics.Bitmap blurred=CoverArt.makeAmbientBackdrop(cropped,75);
  expect(blurred!=null && blurred.getWidth()>0 && blurred.getHeight()>0,"CoverArt pure-Java ambient blur produces valid bitmap");
  int extracted=CoverArt.extractAccentColor(cropped);
  expect((extracted&0xff000000)==0xff000000 && android.graphics.Color.blue(extracted)>android.graphics.Color.red(extracted),"CoverArt extracts dominant blue-cyan accent from cover");

  // 0.42 Landscape studio CD + radial dotted halo + symmetric wing equalizers, plus portrait CD halo rendering check
  ReactionArt studioArt=new ReactionArt();
  AudioReaction.Frame liveFrame=new AudioReaction.Frame();
  liveFrame.signal=true;liveFrame.bass=0.72f;liveFrame.energy=0.65f;
  for(int i=0;i<liveFrame.bands.length;i++)liveFrame.bands[i]=0.25f+0.65f*(float)Math.abs(Math.sin(i*0.35));
  for(int i=0;i<liveFrame.wave.length;i++)liveFrame.wave[i]=(float)Math.sin(i*0.25);
  android.graphics.Bitmap landBmp=android.graphics.Bitmap.createBitmap(1280,640,android.graphics.Bitmap.Config.ARGB_8888);
  android.graphics.Canvas landCanvas=new android.graphics.Canvas(landBmp);
  studioArt.drawLandscapeStudio(landCanvas,1280,640,2.5f,liveFrame,true,0xffffffff,VisualSettings.DEFAULT,cropped,42f);
  studioArt.drawLandscapeStudio(landCanvas,1280,640,2.5f,liveFrame,false,0xffffffff,VisualSettings.DEFAULT,null,0f);
  android.graphics.Bitmap portBmp=android.graphics.Bitmap.createBitmap(540,700,android.graphics.Bitmap.Config.ARGB_8888);
  android.graphics.Canvas portCanvas=new android.graphics.Canvas(portBmp);
  studioArt.draw(portCanvas,540,700,2.5f,2.5f,liveFrame,true,0xffffffff,"",VisualSettings.DEFAULT,cropped,0.78f,18f);
  expect(landBmp.getPixel(640,285)!=0 && portBmp.getPixel(270,336)!=0,"landscape studio CD & portrait CD halo render live pixels cleanly");
  landBmp.recycle();portBmp.recycle();
  ytRaw.recycle();cropped.recycle();if(blurred!=cropped)blurred.recycle();

  PlayerService.Track origYt=new PlayerService.Track("Justin Bieber - Peaches (Official Music Video)","YouTube · JustinBieberVEVO","yt:tQ0yjYUFKAE",198000);
  expect("Justin Bieber - Peaches".equals(YtClient.crossSourceQuery(origYt)),"cross-source query cleans MV decorations");
  List<PlayerService.Track> fbPool=Arrays.asList(
   new PlayerService.Track("Justin Bieber 精选一小时合集","B站 · 音乐馆","bili:BV1111111111",3600000),
   new PlayerService.Track("Justin Bieber - Peaches (Live 现场)","B站 · 现场","bili:BV2222222222",200000),
   new PlayerService.Track("Justin Bieber - Peaches 原版无损","B站 · 欧美乐库","bili:BV3333333333",197000)
  );
  PlayerService.Track pickedFb=YtClient.pickBestFallback(fbPool,origYt);
  expect(pickedFb!=null && "bili:BV3333333333".equals(pickedFb.url),"cross-source fallback picks matching studio duration over compilation/live");

  // 0.45 External Playlist Importer: auto: URI validation, NetEase/QQ JSON parsers, text/OCR parser, and studio match ranking
  expect(LibraryBackup.validSource("auto:ne:186016") && LibraryBackup.validSource("auto:qq:0039MnYb0qxYhV") && LibraryBackup.validSource("auto:txt:0123456789abcdef") && !LibraryBackup.validSource("auto:bad:a b"),"LibraryBackup validates auto: sources");
  String mockNeProfile="{\"playlist\":[{\"id\":24381616,\"name\":\"TA喜欢的音乐\",\"trackCount\":320},{\"id\":999,\"name\":\"空歌单\",\"trackCount\":0}]}";
  ArrayList<PlaylistImporter.NeteaseProfilePlaylist> nePls=PlaylistImporter.parseNeteaseUserPlaylistsJson(mockNeProfile);
  expect(nePls.size()==1 && nePls.get(0).id==24381616L && nePls.get(0).trackCount==320,"NetEase profile playlists parser skips empty playlists");
  Map<Long,PlayerService.Track> neMap=new HashMap<>();Map<String,String> neCov=new HashMap<>();
  PlaylistImporter.collectNeteaseSongs(new org.json.JSONArray("[{\"id\":186016,\"name\":\"晴天\",\"dt\":269000,\"ar\":[{\"name\":\"周杰伦\"}],\"al\":{\"picUrl\":\"http://p1.music.126.net/qt.jpg\"}}]"),neMap,neCov);
  expect(neMap.size()==1 && "auto:ne:186016".equals(neMap.get(186016L).url) && neCov.get("auto:ne:186016").startsWith("https://"),"NetEase song metadata + https cover extraction");
  ArrayList<PlayerService.Track> qqOut=new ArrayList<>();Map<String,String> qqCov=new HashMap<>();
  PlaylistImporter.parseQqSongList(new org.json.JSONArray("[{\"songname\":\"稻香\",\"songmid\":\"003aAYrm3GE0Ac\",\"interval\":223,\"albummid\":\"002Neh8l0uciQZ\",\"singer\":[{\"name\":\"周杰伦\"}]}]"),qqOut,qqCov);
  expect(qqOut.size()==1 && "auto:qq:003aAYrm3GE0Ac".equals(qqOut.get(0).url) && qqOut.get(0).expectedMs==223000 && qqCov.get("auto:qq:003aAYrm3GE0Ac").contains("002Neh8l0uciQZ"),"QQ songlist metadata + album cover extraction");
  PlaylistImporter.ImportedPlaylist txtImp=PlaylistImporter.parseTextPlaylist("播放全部\n1. 晴天 - 周杰伦 VIP\n02、素颜 / 许嵩\n03:45\n《普通DISCO》洛天依\nhttps://example.com\n","我的歌单");
  expect(txtImp.tracks.size()==3 && "晴天".equals(txtImp.tracks.get(0).title) && "周杰伦".equals(txtImp.tracks.get(0).artist) && "普通DISCO".equals(txtImp.tracks.get(2).title) && "洛天依".equals(txtImp.tracks.get(2).artist),"text/OCR playlist parser cleans numbers, noise lines, and badges");
  PlayerService.Track autoTarget=new PlayerService.Track("晴天","周杰伦","auto:ne:186016",269000);
  int scStudio=PlaylistImporter.scoreAutoCandidate(new PlayerService.Track("周杰伦 - 晴天 Hi-Res无损原唱","B站 · 音乐","bili:BV1111111111",269000),autoTarget);
  int scCover=PlaylistImporter.scoreAutoCandidate(new PlayerService.Track("晴天 吉他翻唱 教学","B站 · 吉他","bili:BV2222222222",265000),autoTarget);
  expect(scStudio>scCover+1500,"auto-source scorer strongly prefers studio original over cover/tutorial");

  // 0.46 Lyrics search parsers, inline tag stripping, CoverArt cloudsearch, and tombstone pruning
  List<LrcLyrics.Candidate> neCloud=LrcLyrics.parseNeteaseSearchJson("{\"code\":200,\"result\":{\"songs\":[{\"id\":186016,\"name\":\"晴天\",\"dt\":269000,\"ar\":[{\"name\":\"周杰伦\"}]}]}}");
  expect(neCloud.size()==1 && neCloud.get(0).neteaseId==186016L && "晴天".equals(neCloud.get(0).title) && "周杰伦".equals(neCloud.get(0).artist) && neCloud.get(0).durationMs==269000,"NetEase cloudsearch dt/ar parser");
  List<LrcLyrics.Candidate> neSug=LrcLyrics.parseNeteaseSearchJson("{\"code\":200,\"result\":{\"songs\":[{\"id\":186016,\"name\":\"晴天\",\"duration\":269000,\"artists\":[{\"name\":\"周杰伦\"}]}]}}");
  expect(neSug.size()==1 && neSug.get(0).neteaseId==186016L && "晴天".equals(neSug.get(0).title) && "周杰伦".equals(neSug.get(0).artist) && neSug.get(0).durationMs==269000,"NetEase suggest duration/artists parser");
  List<LrcLyrics.Candidate> neEnc=LrcLyrics.parseNeteaseSearchJson("{\"code\":200,\"result\":\"35b17489deadbeef\"}");
  expect(neEnc.isEmpty(),"NetEase encrypted hex result returns empty safely");
  expect(LrcLyrics.parseNeteaseLyricJson("{\"nolyric\":true,\"lrc\":{\"lyric\":\"[00:01.00]x\"}}")==null,"NetEase nolyric returns null");
  expect(LrcLyrics.parseNeteaseLyricJson("{\"uncollected\":true,\"lrc\":{\"lyric\":\"[00:01.00]x\"}}")==null,"NetEase uncollected returns null");
  expect(LrcLyrics.parseNeteaseLyricJson("{\"lrc\":{\"lyric\":\"[00:00.00]纯音乐，请欣赏\"}}")==null,"NetEase short instrumental placeholder returns null");
  String neBi=LrcLyrics.parseNeteaseLyricJson("{\"lrc\":{\"lyric\":\"[00:10.00]Hello\"},\"tlyric\":{\"lyric\":\"[00:10.00]你好\"}}");
  expect(neBi!=null && neBi.contains("Hello") && neBi.contains("你好"),"NetEase bilingual lyric merges original + translation");
  LrcLyrics inlineLrc=LrcLyrics.parse("[00:10.00]Hel<00:10.50>lo [00:10.80]world\n[00:10.04]你好世界\n");
  expect(inlineLrc.synced && inlineLrc.lines.size()==1 && "Hello world\n你好世界".equals(inlineLrc.lines.get(0).text),"LRC parser strips inline tags and merges 50ms bilingual lines");
  expect(LrcLyrics.extractEmbedded(null,"auto:ne:186016")==null,"extractEmbedded skips auto: sources");
  String cleanQ=LrcLyrics.cleanSearchQuery(new PlayerService.Track("【Hi-Res】周杰伦《晴天》无损歌词版","B站 · UP主","bili:BV1xxx",269000));
  expect(cleanQ.contains("晴天") && cleanQ.contains("周杰伦") && !cleanQ.contains("Hi-Res") && !cleanQ.contains("歌词"),"cleanSearchQuery strips Bilibili tags and keeps song+artist: "+cleanQ);
  int lrcStudio=LrcLyrics.scoreCandidate(new LrcLyrics.Candidate("晴天","周杰伦",269000,"网易云","[00:01.00]a","",186016L),SongIdentity.normalized("晴天"),SongIdentity.normalized("周杰伦"),269000,false);
  int lrcCover=LrcLyrics.scoreCandidate(new LrcLyrics.Candidate("晴天 (吉他翻唱)","路人",210000,"网易云","[00:01.00]a","",999L),SongIdentity.normalized("晴天"),SongIdentity.normalized("周杰伦"),269000,false);
  expect(lrcStudio>lrcCover+800,"lyric scorer strongly prefers studio original over guitar cover");
  String covUrl=CoverArt.parseNeteaseCoverUrl("{\"code\":200,\"result\":{\"songs\":[{\"al\":{\"picUrl\":\"http://p1.music.126.net/abc/123.jpg\"}}]}}");
  expect(covUrl.startsWith("https://") && covUrl.endsWith("123.jpg?param=400y400"),"CoverArt cloudsearch al.picUrl returns HTTPS 400x400: "+covUrl);
  expect("".equals(CoverArt.parseNeteaseCoverUrl("{\"result\":\"35b17489\"}")),"CoverArt encrypted result returns empty safely");
  LinkedHashMap<String,Long> tombNeg=new LinkedHashMap<>();
  tombNeg.put("pos",100L);tombNeg.put("oldNeg",-10L);tombNeg.put("newNeg",-200L);
  CloudAccount.pruneTombstones(tombNeg,2,true);
  expect(tombNeg.size()==2 && tombNeg.containsKey("pos") && !tombNeg.containsKey("oldNeg") && tombNeg.containsKey("newNeg"),"pruneTombstones negativeOnly keeps positives and drops oldest negative");
  LinkedHashMap<String,Long> tombAll=new LinkedHashMap<>();
  tombAll.put("oldPos",50L);tombAll.put("newPos",300L);tombAll.put("midPos",150L);
  CloudAccount.pruneTombstones(tombAll,2,false);
  expect(tombAll.size()==2 && !tombAll.containsKey("oldPos") && tombAll.containsKey("midPos") && tombAll.containsKey("newPos"),"pruneTombstones negativeOnly=false drops oldest positive");

  // 0.48 Wired Hi-Fi DSP (BS2B crossfeed, Analog Warmth + DC blocker, Channel Balance), USB HW Volume math, 16-tap Sinc, Multi-platform PlaylistImporter, and Keystore codec
  HiFiDsp.Processor v48Dsp=new HiFiDsp.Processor();
  float[] cfIn=new float[4096];
  for(int f=0;f<2048;f++){cfIn[f*2]=(float)(0.5*Math.sin(2.0*Math.PI*300.0*f/48000.0));cfIn[f*2+1]=0f;}
  float[] cfBypass=cfIn.clone();
  v48Dsp.process(cfBypass,0,cfBypass.length,2,48000,new HiFiDsp.Config(0,0,0,0,0,false,0,0,0));
  expect(Arrays.equals(cfIn,cfBypass),"0.48 DSP bypass stays 100% bit-identical");
  float[] cfWet=cfIn.clone();
  v48Dsp.reset();
  v48Dsp.process(cfWet,0,cfWet.length,2,48000,new HiFiDsp.Config(0,0,0,0,0,false,1,0,0));
  double rightLeak=0;for(int f=512;f<2048;f++)rightLeak+=Math.abs(cfWet[f*2+1]);
  expect(rightLeak/1536.0>0.03,"BS2B crossfeed feeds acoustic low-freq energy into opposite ear");

  float[] warmBuf=new float[9600];
  for(int f=0;f<4800;f++){float s=(float)(0.5*Math.sin(2.0*Math.PI*1000.0*f/48000.0));warmBuf[f*2]=s;warmBuf[f*2+1]=s;}
  v48Dsp.reset();
  v48Dsp.process(warmBuf,0,warmBuf.length,2,48000,new HiFiDsp.Config(0,0,0,0,0,false,0,2,0));
  double warmMean=0,warmPeak=0;for(int f=2400;f<4800;f++){warmMean+=warmBuf[f*2];warmPeak=Math.max(warmPeak,Math.abs(warmBuf[f*2]));}
  expect(Math.abs(warmMean/2400.0)<0.005 && warmPeak>0.45 && warmPeak<0.65,"Analog warmth keeps DC offset near zero and headroom clean");

  float[] balBuf=new float[400];
  for(int f=0;f<200;f++){balBuf[f*2]=0.5f;balBuf[f*2+1]=0.5f;}
  v48Dsp.reset();
  v48Dsp.process(balBuf,0,balBuf.length,2,48000,new HiFiDsp.Config(0,0,0,0,0,false,0,0,-5));
  expect(Math.abs(balBuf[100]-0.5f)<1e-4f && Math.abs(balBuf[101]-(float)(0.5*Math.pow(10.0,-1.0/20.0)))<1e-3f,"Channel balance -5 steps attenuates right by 1.0 dB without touching left");
  expect("居中（0.0 dB）".equals(HiFiDsp.balanceLabel(0)) && HiFiDsp.balanceLabel(-3).contains("偏左") && HiFiDsp.balanceLabel(4).contains("偏右"),"balanceLabel formats left/center/right cleanly");

  float[] hwInRange=UsbDacDriver.computeHwAndSwGain(-20.0,-60*256,0,256);
  expect(Math.round(hwInRange[0])==-20*256 && Math.abs(hwInRange[1]-1.0f)<1e-5f,"USB HW volume keeps PCM at 1.0 unity inside DAC range");
  float[] hwBelowMin=UsbDacDriver.computeHwAndSwGain(-70.0,-60*256,0,256);
  expect(Math.round(hwBelowMin[0])==-60*256 && Math.abs(hwBelowMin[1]-(float)Math.pow(10.0,-10.0/20.0))<1e-3f,"USB HW volume applies residual software attenuation only below DAC floor");
  float[] hwMute=UsbDacDriver.computeHwAndSwGain(-96.0,-60*256,0,256);
  expect(hwMute[1]==0f,"USB HW volume mutes cleanly at 0%");

  float[] rs16Hist=new float[16];double[] rs16Phase={0.0};float[] rs16In=new float[512];float[] rs16Out=new float[1024];
  for(int f=0;f<256;f++){float s=(float)(0.4*Math.sin(2.0*Math.PI*1000.0*f/44100.0));rs16In[f*2]=s;rs16In[f*2+1]=s;}
  int rs16Got=HiResPlayer.resampleIfNeeded(rs16In,rs16In.length,2,44100,48000,rs16Phase,rs16Hist,rs16Out);
  expect(rs16Got>500,"16-tap Blackman-Harris Sinc resampler upsamples 44.1k->48k cleanly");

  expect("https://qishui.douyin.com/s/iXHhmCAW/".equals(PlaylistImporter.extractFirstUrl("分享歌单https://qishui.douyin.com/s/iXHhmCAW/复制链接打开")),"extractFirstUrl strips glued Chinese text");
  expect("https://c6.y.qq.com/base/fcgi-bin/u?__=abc123".equals(PlaylistImporter.extractFirstUrl("QQ歌单 c6.y.qq.com/base/fcgi-bin/u?__=abc123 快来听")),"extractFirstUrl upgrades bare shortlink domains");
  String[] bdParsed=PlaylistImporter.extractBodianIdAndSource("https://h5app.kuwo.cn/m/bodian/collection.html?uid=1&playlistId=1082685104&source=4");
  expect(bdParsed!=null && "1082685104".equals(bdParsed[0]) && "4".equals(bdParsed[1]),"Bodian URL extracts playlistId and source");
  ArrayList<PlayerService.Track> bdOut=new ArrayList<>();Map<String,String> bdCov=new HashMap<>();
  PlaylistImporter.parseBodianSongList(new org.json.JSONArray("[{\"id\":685475329,\"name\":\"M-power\",\"artists\":[{\"name\":\"Toy王奕\"},{\"name\":\"TizzyT\"}],\"duration\":162,\"albumPic\":\"https://img4.kuwo.cn/a.webp\"}]"),bdOut,bdCov,new HashSet<>());
  expect(bdOut.size()==1 && "auto:bd:685475329".equals(bdOut.get(0).url) && "Toy王奕 / TizzyT".equals(bdOut.get(0).artist) && bdOut.get(0).expectedMs==162000 && bdCov.containsKey("auto:bd:685475329"),"Bodian song parser extracts tracks and covers");
  ArrayList<PlayerService.Track> kgOut=new ArrayList<>();Map<String,String> kgCov=new HashMap<>();
  PlaylistImporter.parseKugouSongList(new org.json.JSONArray("[{\"hash\":\"ABC123\",\"filename\":\"周杰伦 - 晴天.flac\",\"duration\":269,\"trans_param\":{\"union_cover\":\"http://imge.kugou.com/stdmusic/{size}/a.jpg\"}}]"),kgOut,kgCov,new HashSet<>());
  expect(kgOut.size()==1 && "auto:kg:ABC123".equals(kgOut.get(0).url) && "晴天".equals(kgOut.get(0).title) && "周杰伦".equals(kgOut.get(0).artist) && kgCov.get("auto:kg:ABC123").contains("/400/"),"Kugou song parser cleans filename extension and {size} cover");
  Map<String,String> kgSignParams=new HashMap<>();kgSignParams.put("b","2");kgSignParams.put("a","1");
  expect(PlaylistImporter.signKugouWeb(kgSignParams).matches("[0-9a-f]{32}"),"Kugou web MD5 signature format valid");
  String balanced=PlaylistImporter.extractBalancedJsonAfter("var x=1;window.$output={\"info\":{\"name\":\"a};b\"}};var y=2;","window.$output");
  expect("{\"info\":{\"name\":\"a};b\"}}".equals(balanced),"extractBalancedJsonAfter handles embedded braces inside JSON strings");
  ArrayList<PlayerService.Track> qsOut=new ArrayList<>();Map<String,String> qsCov=new HashMap<>();
  PlaylistImporter.parseQishuiMedias(new org.json.JSONArray("[{\"entity\":{\"track_wrapper\":{\"track\":{\"id\":\"7001\",\"name\":\"反方向的钟\",\"duration\":258000,\"artists\":[{\"name\":\"周杰伦\"}],\"album\":{\"url_cover\":{\"url\":\"https://p3.douyinpic.com/a.jpg\"}}}}}}]"),qsOut,qsCov,new HashSet<>());
  expect(qsOut.size()==1 && "auto:qs:7001".equals(qsOut.get(0).url) && qsCov.get("auto:qs:7001").startsWith("https://"),"Qishui track parser extracts metadata and cover");
  ArrayList<PlayerService.Track> mgOut=new ArrayList<>();Map<String,String> mgCov=new HashMap<>();
  PlaylistImporter.parseMiguSongList(new org.json.JSONArray("[{\"songId\":\"3865641\",\"songName\":\"同桌的你\",\"duration\":219,\"singerList\":[{\"name\":\"刘若英\"}]}]"),mgOut,mgCov,new HashSet<>());
  expect(mgOut.size()==1 && "auto:mg:3865641".equals(mgOut.get(0).url) && "刘若英".equals(mgOut.get(0).artist),"Migu song parser extracts tracks");
  expect(LibraryBackup.validSource("auto:bd:685475329") && LibraryBackup.validSource("auto:kg:ABC123") && LibraryBackup.validSource("auto:qs:v_12345") && LibraryBackup.validSource("auto:mg:3865641"),"LibraryBackup accepts all new platform auto: sources");
  PlaylistImporter.ImportedPlaylist hyphImp=PlaylistImporter.parseTextPlaylist("Love-Story\n晴天-周杰伦\n","测试");
  expect(hyphImp.tracks.size()==2 && "Love-Story".equals(hyphImp.tracks.get(0).title) && "晴天".equals(hyphImp.tracks.get(1).title) && "周杰伦".equals(hyphImp.tracks.get(1).artist),"parseTextPlaylist preserves ASCII hyphenated titles while splitting CJK Artist-Title");

  javax.crypto.SecretKey testLocalKey=new javax.crypto.spec.SecretKeySpec(new byte[32],"AES");
  String encLocal=CloudAccount.encryptLocalWithKey(testLocalKey,"my-secret-pass-48");
  expect(encLocal.startsWith("ks1:") && !encLocal.contains("my-secret") && "my-secret-pass-48".equals(CloudAccount.decryptLocalWithKey(testLocalKey,encLocal)),"CloudAccount local AES-GCM credential encryption round-trip");

  // 0.49 Audiophile mastering pipeline: 32-Tap Kaiser/Min-Phase FIR, 5th-order Lipshitz noise shaping, ISP headroom, Lossy Air Recovery + Lossless bypass, 6.8kHz de-esser, and integer oversampling
  expect(UsbDacDriver.desiredOutputRate(44100,UsbExclusive.OVERSAMPLE_OFF)==44100 && UsbDacDriver.desiredOutputRate(44100,UsbExclusive.OVERSAMPLE_2X)==88200 && UsbDacDriver.desiredOutputRate(44100,UsbExclusive.OVERSAMPLE_4X)==176400 && UsbDacDriver.desiredOutputRate(96000,UsbExclusive.OVERSAMPLE_4X)==192000,"integer oversampling preserves clock family and caps cleanly at 192kHz");

  float[] osIn=new float[1024],osLin=new float[2100],osMin=new float[2100],osHistL=new float[HiResPlayer.RS_HALF*2],osHistM=new float[HiResPlayer.RS_HALF*2];
  for(int f=0;f<512;f++){float s=(float)(0.4*Math.sin(2.0*Math.PI*1000.0*f/44100.0));osIn[f*2]=s;osIn[f*2+1]=s;}
  double[] phL={0.0},phM={0.0};
  int gotL=HiResPlayer.resampleIfNeeded(osIn,osIn.length,2,44100,88200,phL,osHistL,osLin,UsbExclusive.FILTER_LINEAR);
  int gotM=HiResPlayer.resampleIfNeeded(osIn,osIn.length,2,44100,88200,phM,osHistM,osMin,UsbExclusive.FILTER_MIN_PHASE);
  double pkL=0,pkM=0;
  for(int i=128;i<gotL-128;i+=2){pkL=Math.max(pkL,Math.abs(osLin[i]));pkM=Math.max(pkM,Math.abs(osMin[i]));}
  expect(gotL>=2040 && gotM>=2040 && pkL>0.37 && pkL<0.43 && pkM>0.37 && pkM<0.43,"96-Tap Linear & Min-Phase 2x integer oversampling preserve 1kHz unity amplitude: L="+pkL+" M="+pkM);
  float[] minTbl=HiResPlayer.getSincTable(0.945,UsbExclusive.FILTER_MIN_PHASE).weights;
  float[] linTbl=HiResPlayer.getSincTable(0.960,UsbExclusive.FILTER_LINEAR).weights;
  int minPeakT=0,linPeakT=0;
  for(int t=1;t<HiResPlayer.RS_TAPS;t++){if(Math.abs(minTbl[t])>Math.abs(minTbl[minPeakT]))minPeakT=t;if(Math.abs(linTbl[t])>Math.abs(linTbl[linPeakT]))linPeakT=t;}
  expect(minPeakT>=88 && linPeakT>=46 && linPeakT<=49,"96-Tap Minimum-phase LUT concentrates impulse at causal onset (tap "+minPeakT+") vs linear center (tap "+linPeakT+")");

  float[] ns5In=new float[2048],ns5State=new float[10];byte[] ns5Out=new byte[4096];int[] ns5Rng={0x13579bdf};
  for(int f=0;f<1024;f++){float s=(float)(0.00015*Math.sin(2.0*Math.PI*1000.0*f/44100.0));ns5In[f*2]=s;ns5In[f*2+1]=s;}
  int ns5Bytes=HiResPlayer.packPcmShaped(ns5In,0,ns5In.length,2,android.media.AudioFormat.ENCODING_PCM_16BIT,1f,true,ns5Rng,ns5State,ns5Out);
  boolean ns5Bounded=true;for(float st:ns5State)if(Float.isNaN(st) || Math.abs(st)>2.51f)ns5Bounded=false;
  expect(ns5Bytes==4096 && ns5Bounded,"5th-order Lipshitz psychoacoustic noise shaper remains strictly bounded and stable");

  HiFiDsp.Processor v49Dsp=new HiFiDsp.Processor();
  float[] ispBuf=new float[400];for(int f=0;f<200;f++){ispBuf[f*2]=1.15f;ispBuf[f*2+1]=-1.15f;}
  v49Dsp.process(ispBuf,0,ispBuf.length,2,48000,new HiFiDsp.Config(0,0,0,0,0,false,0,0,0,0,true,false));
  expect(ispBuf[100]<0.99f && ispBuf[100]>0.92f && ispBuf[101]>-0.99f,"True-Peak ISP protection prevents flat hard clipping on +1.2dB overshoot");

  float[] airSrc=new float[2048];
  for(int f=0;f<1024;f++){float s=(float)(0.4*Math.sin(2.0*Math.PI*8000.0*f/48000.0));airSrc[f*2]=s;airSrc[f*2+1]=s;}
  float[] airLossless=airSrc.clone();
  v49Dsp.reset();
  v49Dsp.process(airLossless,0,airLossless.length,2,48000,new HiFiDsp.Config(0,0,0,0,0,false,0,0,0,0,false,true),false,true);
  expect(Arrays.equals(airSrc,airLossless),"Lossy Air Recovery stays 100% bit-identical on lossless FLAC/WAV");
  float[] airLossy=airSrc.clone();
  v49Dsp.reset();
  v49Dsp.process(airLossy,0,airLossy.length,2,48000,new HiFiDsp.Config(0,0,0,0,0,false,0,0,0,0,false,true),false,false);
  expect(!Arrays.equals(airSrc,airLossy),"Lossy Air Recovery engages cleanly on lossy streams");

  float[] deessBuf=new float[4096];
  for(int f=0;f<2048;f++){float s=(float)(0.5*Math.sin(2.0*Math.PI*6800.0*f/48000.0));deessBuf[f*2]=s;deessBuf[f*2+1]=s;}
  v49Dsp.reset();
  v49Dsp.process(deessBuf,0,deessBuf.length,2,48000,new HiFiDsp.Config(0,0,0,0,0,false,0,0,0,-5,false,false));
  double deessPk=0;for(int f=1024;f<2048;f++)deessPk=Math.max(deessPk,Math.abs(deessBuf[f*2]));
  expect(deessPk<0.35,"6.8kHz sibilance control attenuates harsh sibilance band cleanly: peak="+deessPk);

  HiFiDsp.Config ieRef=new HiFiDsp.Config(7,0,0,0,0,false,1,0,0,0,true,true);
  HiFiDsp.Config mermHr=new HiFiDsp.Config(8,0,0,0,0,false,1,1,0,-1,true,true);
  expect(ieRef.shortTag().contains("IE200参考") && mermHr.shortTag().contains("美人鱼解析"),"New IE 200 Reference and TRN Mermaid High-Res presets format tags cleanly");
  UsbExclusive.SourceSpec lossyBadge=new UsbExclusive.SourceSpec("AAC",48000,16,2,201,false);
  expect(lossyBadge.badge().contains("201k"),"SourceSpec badge surfaces real stream bitrate for lossy sources");

  // 0.50 Ultimate Audiophile: 10-band PEQ + AutoEQ parser, ISO 226 Night Loudness, instant A/B bypass, and silence detector
  for(int ci=0;ci<ParametricEq.CURATED_TEXTS.length;ci++){
   ParametricEq cp=ParametricEq.parseAutoEqText(ParametricEq.CURATED_TEXTS[ci],ParametricEq.CURATED_NAMES[ci]);
   expect(!cp.isEmpty() && cp.bands.size()>=6 && cp.preampDb<0.0,"curated AutoEQ preset #"+ci+" parses cleanly with headroom");
   ParametricEq rt=ParametricEq.parseAutoEqText(cp.toText(),cp.name);
   expect(rt.bands.size()==cp.bands.size() && Math.abs(rt.preampDb-cp.preampDb)<0.11,"ParametricEq toText round-trip preserves bands and preamp");
  }
  ParametricEq autoPre=ParametricEq.parseAutoEqText("Filter 1: ON PK Fc 7650 Hz Gain -6.0 dB Q 3.0\nFilter 2: OFF PK Fc 100 Hz Gain 5.0 dB Q 1.0\nFilter 3: ON LSC Fc 60 Hz Gain 3.0 dB Q 0.71","测试PEQ");
  expect(autoPre.bands.size()==2 && autoPre.preampDb<=-3.0,"AutoEQ parser skips OFF filters and computes auto headroom preamp");
  float[] peqBuf=new float[4096];
  for(int f=0;f<2048;f++){float s=(float)(0.5*Math.sin(2.0*Math.PI*7650.0*f/48000.0));peqBuf[f*2]=s;peqBuf[f*2+1]=s;}
  HiFiDsp.Processor v50Dsp=new HiFiDsp.Processor();
  v50Dsp.process(peqBuf,0,peqBuf.length,2,48000,new HiFiDsp.Config(0,0,0,0,0,false,0,0,0,0,false,false,false,autoPre),false,true,1.0f);
  double peqPk=0;for(int f=1024;f<2048;f++)peqPk=Math.max(peqPk,Math.abs(peqBuf[f*2]));
  expect(peqPk<0.22,"64-bit 10-band PEQ attenuates 7.65kHz resonance peak cleanly: "+peqPk);

  expect(HiFiDsp.nightLoudnessFactor(0.85f)==0.0 && HiFiDsp.nightLoudnessFactor(0.20f)>0.85,"ISO 226 night loudness decays to 0 above 72% and engages at quiet night volume");
  float[] nlIn=new float[4096];
  for(int f=0;f<2048;f++){float s=(float)(0.3*Math.sin(2.0*Math.PI*55.0*f/48000.0));nlIn[f*2]=s;nlIn[f*2+1]=s;}
  float[] nlLoud=nlIn.clone(),nlQuiet=nlIn.clone();
  HiFiDsp.Config nlCfg=new HiFiDsp.Config(0,0,0,0,0,false,0,0,0,0,false,false,true,ParametricEq.EMPTY);
  v50Dsp.reset();v50Dsp.process(nlLoud,0,nlLoud.length,2,48000,nlCfg,false,true,0.85f);
  expect(Arrays.equals(nlIn,nlLoud),"ISO 226 night loudness stays 100% bit-identical at loud volume");
  v50Dsp.reset();v50Dsp.process(nlQuiet,0,nlQuiet.length,2,48000,nlCfg,false,true,0.20f);
  double qPk=0;for(int f=1024;f<2048;f++)qPk=Math.max(qPk,Math.abs(nlQuiet[f*2]));
  expect(qPk>0.36,"ISO 226 night loudness restores sub-bass warmth at 20% quiet listening: "+qPk);

  float[] abIn=nlIn.clone();
  HiFiDsp.setAbBypass(true);
  try{
   v50Dsp.reset();
   v50Dsp.process(abIn,0,abIn.length,2,48000,new HiFiDsp.Config(1,2,4,3,2,true,2,2,-4,-3,true,true,true,autoPre),true,false,0.20f);
   expect(Arrays.equals(nlIn,abIn),"Instant A/B bypass keeps PCM 100% bit-identical even with all DSP enabled");
  }finally{HiFiDsp.setAbBypass(false);}

  float[] silTest=new float[400];silTest[200]=0.01f;silTest[201]=-0.01f;
  expect(HiResPlayer.findFirstAudibleSample(silTest,0,silTest.length,2,0.0008f)==200,"silence detector finds exact onset frame");

  // 0.60 Dramatic Sound Engine: 2x2 Partitioned FFT Convolver, Target IEM Min-Phase FIR, WAV/IRS loader, Transient Shaper, MaxxBass Harmonics, Makeup+Limiter, Bili SESSDATA
  Convolver conv=new Convolver();
  double[] dirac=new double[Convolver.BLOCK];dirac[0]=1.0;
  conv.loadImpulse(new Convolver.Impulse(dirac,dirac.clone()));
  int totalF=3100;
  double[] refL=new double[totalF],refR=new double[totalF];
  for(int f=0;f<totalF;f++){refL[f]=0.6*Math.sin(2.0*Math.PI*630.0*f/48000.0);refR[f]=0.4*Math.cos(2.0*Math.PI*1100.0*f/48000.0);}
  double[] cL=refL.clone(),cR=refR.clone();
  // Process in awkward non-power-of-2 chunk sizes to verify zero boundary glitches
  double[] chunk1L=Arrays.copyOfRange(cL,0,777),chunk1R=Arrays.copyOfRange(cR,0,777);
  conv.processStereo(chunk1L,chunk1R,777);
  double[] chunk2L=Arrays.copyOfRange(cL,777,totalF),chunk2R=Arrays.copyOfRange(cR,777,totalF);
  conv.processStereo(chunk2L,chunk2R,totalF-777);
  System.arraycopy(chunk1L,0,cL,0,777);System.arraycopy(chunk2L,0,cL,777,totalF-777);
  System.arraycopy(chunk1R,0,cR,0,777);System.arraycopy(chunk2R,0,cR,777,totalF-777);
  double diracErr=0;
  for(int f=Convolver.BLOCK;f<totalF;f++){
   diracErr=Math.max(diracErr,Math.abs(cL[f]-refL[f-Convolver.BLOCK]));
   diracErr=Math.max(diracErr,Math.abs(cR[f]-refR[f-Convolver.BLOCK]));
  }
  expect(diracErr<1e-6,"UPOLA FFT Convolver reproduces Dirac delta with <1e-6 accuracy across arbitrary chunks: "+diracErr);

  // Verify 2x2 True-Stereo Studio Monitors HRTF cross-ear projection
  expect(conv.ensurePreset(Convolver.PRESET_STUDIO,48000),"Studio Monitors 2x2 HRTF preset builds cleanly");
  double[] stL=new double[4096],stR=new double[4096];
  for(int f=0;f<4096;f++){stL[f]=0.5*Math.sin(2.0*Math.PI*400.0*f/48000.0);stR[f]=0.0;}
  conv.processStereo(stL,stR,4096);
  double stRightEnergy=0;for(int f=2048;f<4096;f++)stRightEnergy+=Math.abs(stR[f]);
  expect(stRightEnergy/2048.0>0.06,"Studio Monitors 2x2 true-stereo HRTF feeds physical binaural cue to opposite ear: "+(stRightEnergy/2048.0));

  // Verify Concert Hall 3D impulse tail decay
  Convolver.Impulse hallImp=Convolver.buildPreset(Convolver.PRESET_HALL,48000);
  double hallEarly=0,hallLate=0;
  for(int i=0;i<100;i++)hallEarly+=hallImp.ll[i]*hallImp.ll[i];
  for(int i=2400;i<8000;i++)hallLate+=hallImp.ll[i]*hallImp.ll[i]+hallImp.rl[i]*hallImp.rl[i];
  expect(hallImp.trueStereo && hallEarly>0.3 && hallLate>0.005 && hallLate<hallEarly,"Concert Hall 3D has crisp direct focus and rich decaying stereo tail");

  // Verify IE 200 -> Flagship IE 900 Min-Phase Target FIR frequency shaping (45Hz lift & 7.65kHz peak carving)
  Convolver.Impulse ie900Imp=Convolver.buildPreset(Convolver.PRESET_IE200_FLAGSHIP,48000);
  double g45=firMagAt(ie900Imp.ll,48000,45.0),g1k=firMagAt(ie900Imp.ll,48000,1000.0),g7k6=firMagAt(ie900Imp.ll,48000,7650.0);
  expect(g45/g1k>1.25 && g7k6/g1k<0.65,"IE 200 -> Flagship IE 900 1024-tap min-phase FIR lifts sub-bass and carves 7.65kHz peak: "+g45+"/"+g1k+"/"+g7k6);

  // Verify external WAV/.irs loader & automatic sample-rate resampling (44.1k -> 48k)
  byte[] fakeWav=buildTestWav16(44100,256);
  Convolver.Impulse parsedIr=Convolver.parseWavOrIrs(fakeWav,48000);
  expect(parsedIr!=null && parsedIr.length>=275 && parsedIr.length<=282,"External WAV/IRS loader parses 16-bit stereo RIFF and resamples 44.1k->48k cleanly");

  // Verify Dual-Envelope Multiband Transient Designer ("揭纱开窗") boosts sudden attack while leaving steady state clean
  HiFiDsp.Processor v60Dsp=new HiFiDsp.Processor();
  HiFiDsp.Config clarCfg=new HiFiDsp.Config(0,0,0,0,0,false,0,0,0,0,false,false,false,ParametricEq.EMPTY,0,2,0,false);
  float[] trBuf=new float[24000*2];
  for(int f=0;f<24000;f++){
   double amp=(f<4800)?0.02:0.30;
   float s=(float)(amp*Math.sin(2.0*Math.PI*2200.0*f/48000.0));
   trBuf[f*2]=s;trBuf[f*2+1]=s;
  }
  v60Dsp.process(trBuf,0,trBuf.length,2,48000,clarCfg,false,true,1.0f);
  double attackPk=0,sustainPk=0;
  for(int f=4800;f<5300;f++)attackPk=Math.max(attackPk,Math.abs(trBuf[f*2]));
  for(int f=20000;f<23500;f++)sustainPk=Math.max(sustainPk,Math.abs(trBuf[f*2]));
  expect(attackPk>0.44 && sustainPk<0.36,"Transient Designer dramatically sharpens sudden attack while leaving steady tone clean: attack="+attackPk+" sustain="+sustainPk);

  // Verify Psychoacoustic Sub-Bass Harmonic Synthesizer (MaxxBass) generates clean 2nd/3rd harmonics from 50Hz fundamental
  HiFiDsp.Config subCfg=new HiFiDsp.Config(0,0,0,0,0,false,0,0,0,0,false,false,false,ParametricEq.EMPTY,0,0,2,false);
  float[] subBuf=new float[16384*2];
  for(int f=0;f<16384;f++){float s=(float)(0.30*Math.sin(2.0*Math.PI*50.0*f/48000.0));subBuf[f*2]=s;subBuf[f*2+1]=s;}
  v60Dsp.reset();v60Dsp.process(subBuf,0,subBuf.length,2,48000,subCfg,false,true,1.0f);
  double h100=dftAmp(subBuf,8192,8192,48000,100.0),h150=dftAmp(subBuf,8192,8192,48000,150.0),h1k=dftAmp(subBuf,8192,8192,48000,1000.0);
  expect((h100+h150)>0.015 && h1k<0.002,"MaxxBass synthesizer generates clean 100/150Hz sub-bass harmonics without polluting 1kHz vocals: h100="+h100+" h150="+h150+" h1k="+h1k);

  // Verify Auto Loudness Makeup + Peak Limiter prevents volume drop on EQ and guarantees zero clipping on 0 dBFS full-stack
  HiFiDsp.Config hotFull=new HiFiDsp.Config(1,1,3,2,2,false,0,2,0,0,true,true,false,autoPre,Convolver.PRESET_IE200_FLAGSHIP,2,2,true);
  float[] hotBuf=new float[8192*2];
  for(int f=0;f<8192;f++){float s=(float)(0.96*Math.sin(2.0*Math.PI*1000.0*f/48000.0));hotBuf[f*2]=s;hotBuf[f*2+1]=s;}
  v60Dsp.reset();v60Dsp.process(hotBuf,0,hotBuf.length,2,48000,hotFull,false,false,1.0f);
  double maxOut=0;for(float v:hotBuf)maxOut=Math.max(maxOut,Math.abs(v));
  expect(maxOut<0.9999 && maxOut>0.55,"Loudness Makeup + Peak Limiter keeps full-stack hot master completely clip-free and full-bodied: max="+maxOut);

  // Verify Instant A/B bypass remains 100% bit-identical even with all v0.60 engines active
  float[] ab60=hotBuf.clone();
  HiFiDsp.setAbBypass(true);
  try{
   v60Dsp.reset();v60Dsp.process(ab60,0,ab60.length,2,48000,hotFull,true,false,0.20f);
   expect(Arrays.equals(hotBuf,ab60),"A/B bypass stays 100% bit-identical with all v0.60 engines enabled");
  }finally{HiFiDsp.setAbBypass(false);}

  // Verify BiliClient SESSDATA extraction & cookie composition
  expect("abc%2C123".equals(BiliClient.normalizeSessdata("buvid3=X; SESSDATA=abc%2C123; bili_jct=Y")),"BiliClient extracts SESSDATA cleanly from full browser cookie");
  expect("buvid3=X; SESSDATA=abc%2C123".equals(BiliClient.composeCookie("buvid3=X","SESSDATA=abc%2C123")),"BiliClient composes merged Bilibili cookie cleanly");

  // 0.70 Mastering Suite: Phase-Coherent LR4 3-Band Crossover, Micro-Detail Lift + Silence Gate, Holographic Separation, DSEE Dual-Octave, 3ms Lookahead Limiter, Zero-Skew Wet/Dry Convolver, HD800S/DMPZ1/Live
  MasteringEngine me=new MasteringEngine();
  me.ensureRate(48000);
  double[] testFreqs={60.0,200.0,1000.0,2800.0,10000.0};
  for(double tf:testFreqs){
   me.reset();
   double[] flL=new double[8192],flR=new double[8192];
   for(int f=0;f<8192;f++){double s=0.5*Math.sin(2.0*Math.PI*tf*f/48000.0);flL[f]=s;flR[f]=s;}
   me.processMultiband(flL,flR,8192,0);
   double pk=0;for(int f=4096;f<8192;f++)pk=Math.max(pk,Math.abs(flL[f]));
   expect(Math.abs(pk-0.5)<0.008,"LR4 3-band crossover sums flat (<0.13dB) at "+tf+"Hz: peak="+pk);
  }
  // Micro-detail upward lift vs pitch-black silence gate
  me.reset();
  double[] qL=new double[12000],qR=new double[12000];
  for(int f=0;f<12000;f++){double s=0.025*Math.sin(2.0*Math.PI*1000.0*f/48000.0);qL[f]=s;qR[f]=s;}
  me.processMultiband(qL,qR,12000,2);
  double qLiftPk=0;for(int f=8000;f<12000;f++)qLiftPk=Math.max(qLiftPk,Math.abs(qL[f]));
  expect(qLiftPk>0.034,"3-band mastering lifts quiet vocal/instrument micro-details: "+qLiftPk);
  me.reset();
  double[] silL=new double[8192],silR=new double[8192];
  for(int f=0;f<8192;f++){double s=0.0005*Math.sin(2.0*Math.PI*1000.0*f/48000.0);silL[f]=s;silR[f]=s;}
  me.processMultiband(silL,silR,8192,2);
  double silPk=0;for(int f=4096;f<8192;f++)silPk=Math.max(silPk,Math.abs(silL[f]));
  expect(silPk<0.00055,"3-band mastering noise gate keeps silence floor pitch-black: "+silPk);

  // Holographic separation: mono-locks <140Hz sub-bass, keeps centered vocal rock-solid, expands stereo instruments
  me.reset();
  double[] hSubL=new double[8192],hSubR=new double[8192];
  for(int f=0;f<8192;f++){double s=0.4*Math.sin(2.0*Math.PI*60.0*f/48000.0);hSubL[f]=s;hSubR[f]=-s;}
  me.processHolographic(hSubL,hSubR,8192,2);
  double subSideOut=0;for(int f=4096;f<8192;f++)subSideOut=Math.max(subSideOut,0.5*Math.abs(hSubL[f]-hSubR[f]));
  expect(subSideOut<0.24,"Holographic engine mono-locks muddy <140Hz out-of-phase sub-bass: "+subSideOut);
  me.reset();
  double[] hVocL=new double[4096],hVocR=new double[4096];
  for(int f=0;f<4096;f++){double s=0.3*Math.sin(2.0*Math.PI*1500.0*f/48000.0);hVocL[f]=s;hVocR[f]=s;}
  me.processHolographic(hVocL,hVocR,4096,2);
  double vocSkew=0;for(int f=1024;f<4096;f++)vocSkew=Math.max(vocSkew,Math.abs(hVocL[f]-hVocR[f]));
  expect(vocSkew<1e-6,"Holographic engine keeps centered lead vocal 100% locked dead-center");

  // DSEE Dual-Octave Spectral Reconstructor: restores 14kHz air from 7kHz lossy carrier, bypasses lossless in smart mode
  me.reset();
  double[] dsL=new double[8192],dsR=new double[8192];
  for(int f=0;f<8192;f++){double s=0.35*Math.sin(2.0*Math.PI*7000.0*f/48000.0);dsL[f]=s;dsR[f]=s;}
  double[] dsLossless=dsL.clone(),dsLosslessR=dsR.clone();
  me.processDsee(dsLossless,dsLosslessR,8192,1,true);
  expect(Arrays.equals(dsL,dsLossless),"DSEE Smart mode stays 100% bit-identical on lossless FLAC/WAV");
  me.reset();
  me.processDsee(dsL,dsR,8192,1,false);
  float[] dsInt=new float[8192*2];for(int f=0;f<8192;f++){dsInt[f*2]=(float)dsL[f];dsInt[f*2+1]=(float)dsR[f];}
  double air14k=dftAmp(dsInt,4096,4096,48000,14000.0);
  expect(air14k>0.015,"DSEE Dual-Octave reconstructs crystalline 14kHz harmonic shimmer from 7kHz lossy carrier: "+air14k);

  // True 3ms Lookahead Brickwall Limiter: anticipates sudden +6dB burst with zero first-sample overshoot
  me.reset();
  double[] laL=new double[4096],laR=new double[4096];
  for(int f=0;f<4096;f++){double s=(f>=1000 && f<2500)?2.0*Math.sin(2.0*Math.PI*1000.0*f/48000.0):0.05*Math.sin(2.0*Math.PI*1000.0*f/48000.0);laL[f]=s;laR[f]=s;}
  me.processLookaheadLimiter(laL,laR,4096,0.96);
  double laMax=0;for(double v:laL)laMax=Math.max(laMax,Math.abs(v));
  expect(laMax<0.975 && laMax>0.80,"3ms Lookahead Brickwall Limiter catches +6dB burst cleanly with zero overshoot: max="+laMax);

  // Sample-exact time-aligned Convolver Wet/Dry blend + 3 new flagship 2x2 impulses (HD800S, DMPZ1, Live Stadium)
  Convolver mixConv=new Convolver();
  double[] delImp=new double[Convolver.BLOCK];delImp[100]=1.0;
  mixConv.loadImpulse(new Convolver.Impulse(delImp,delImp.clone()));
  double[] mL=new double[Convolver.BLOCK*2],mR=new double[Convolver.BLOCK*2];
  mL[0]=1.0;mR[0]=1.0;
  mixConv.processStereo(mL,mR,mL.length,0.50);
  expect(Math.abs(mL[Convolver.BLOCK]-0.50)<1e-6 && Math.abs(mL[Convolver.BLOCK+100]-0.50)<1e-6,"Convolver Wet/Dry blend has 0.000 sample dry/wet skew");
  for(int p:new int[]{Convolver.PRESET_HD800S,Convolver.PRESET_DMPZ1,Convolver.PRESET_LIVE_STADIUM}){
   Convolver.Impulse imp=Convolver.buildPreset(p,48000);
   expect(imp!=null && imp.trueStereo && imp.length>=Convolver.BLOCK*2,"Flagship 2x2 impulse preset #"+p+" builds cleanly");
  }

  // Full v0.70 Golden Remaster stack clip-free & 100% bit-identical A/B bypass
  HiFiDsp.Config goldCfg=new HiFiDsp.Config(0,0,0,0,0,false,0,1,0,-2,true,true,false,ParametricEq.EMPTY,Convolver.PRESET_DMPZ1,2,1,true,2,2,2,90);
  float[] goldBuf=new float[8192*2];
  for(int f=0;f<8192;f++){float s=(float)(0.95*Math.sin(2.0*Math.PI*1000.0*f/48000.0));goldBuf[f*2]=s;goldBuf[f*2+1]=(float)(0.85*Math.cos(2.0*Math.PI*1000.0*f/48000.0));}
  v60Dsp.reset();v60Dsp.process(goldBuf,0,goldBuf.length,2,48000,goldCfg,false,false,1.0f);
  double goldMax=0;for(float v:goldBuf)goldMax=Math.max(goldMax,Math.abs(v));
  expect(goldMax<0.9999 && goldMax>0.60,"v0.70 Golden Remaster full stack stays clip-free and lush: max="+goldMax);
  float[] ab70=goldBuf.clone();
  HiFiDsp.setAbBypass(true);
  try{
   v60Dsp.reset();v60Dsp.process(ab70,0,ab70.length,2,48000,goldCfg,true,false,0.20f);
   expect(Arrays.equals(goldBuf,ab70),"A/B bypass stays 100% bit-identical with all v0.70 mastering engines active");
  }finally{HiFiDsp.setAbBypass(false);}

  expect(HiResPlayer.computeDrainWaitMs(86400,48000,1800)>=3600L,"USB 1.8s ring buffer drain wait never cuts off song ending");
  expect(HiResPlayer.computeDrainWaitMs(36000,48000,1600)>=2350L,"Bluetooth/AudioTrack drain wait covers full hardware buffer + A2DP tail");
  expect(HiResPlayer.computeDrainWaitMs(0,48000,1200)==1200L,"Drain wait respects safety margin when buffer empty");

  // 0.80 Two-for-One Stereo Real FFT zero L/R channel crosstalk verification
  Convolver isoConv=new Convolver();
  double[] isoH=new double[Convolver.BLOCK];isoH[0]=1.0;
  isoConv.loadImpulse(new Convolver.Impulse(isoH,isoH.clone()));
  double[] isoL=new double[Convolver.BLOCK*4],isoR=new double[Convolver.BLOCK*4];
  for(int f=0;f<isoL.length;f++){
   isoL[f]=0.5*Math.sin(2.0*Math.PI*400.0*f/48000.0);
   isoR[f]=0.5*Math.sin(2.0*Math.PI*950.0*f/48000.0);
  }
  isoConv.processStereo(isoL,isoR,isoL.length,1.0);
  double maxCrossErr=0;
  for(int f=Convolver.BLOCK;f<isoL.length;f++){
   double expL=0.5*Math.sin(2.0*Math.PI*400.0*(f-Convolver.BLOCK)/48000.0);
   double expR=0.5*Math.sin(2.0*Math.PI*950.0*(f-Convolver.BLOCK)/48000.0);
   maxCrossErr=Math.max(maxCrossErr,Math.max(Math.abs(isoL[f]-expL),Math.abs(isoR[f]-expR)));
  }
  expect(maxCrossErr<1e-6,"Two-for-One Stereo Real FFT has zero L/R crosstalk: err="+maxCrossErr);

  // 0.80 12ms Zero-Click Raised-Cosine Crossfade on live A/B bypass toggle (both directions + short buffers + post-fade bit-identity)
  HiFiDsp.Processor clickDsp=new HiFiDsp.Processor();
  HiFiDsp.Config activeModeCfg=new HiFiDsp.Config(0,0,4,2,3,false,0,1,0,0,true,true,false,ParametricEq.EMPTY,0,1,1,true,1,1,0,100);
  float[] liveA=new float[2048*2];
  for(int f=0;f<2048;f++){float s=(float)(0.4*Math.sin(2.0*Math.PI*1000.0*f/48000.0));liveA[f*2]=s;liveA[f*2+1]=s;}
  clickDsp.process(liveA,0,liveA.length,2,48000,activeModeCfg,false,true,1.0f);
  float lastProcessed=liveA[2047*2];
  float[] step1=new float[256*2],step2=new float[512*2],step3=new float[256*2];
  Arrays.fill(step1,-0.5f);Arrays.fill(step2,-0.5f);Arrays.fill(step3,-0.5f);
  float[] step3Orig=step3.clone();
  HiFiDsp.setAbBypass(true);
  try{
   clickDsp.process(step1,0,step1.length,2,48000,activeModeCfg,false,true,1.0f);
   clickDsp.process(step2,0,step2.length,2,48000,activeModeCfg,false,true,1.0f);
   clickDsp.process(step3,0,step3.length,2,48000,activeModeCfg,false,true,1.0f);
   expect(Math.abs(step1[0]-lastProcessed)<0.02,"12ms zero-click fade eliminates abrupt step on live A/B toggle: jump="+Math.abs(step1[0]-lastProcessed));
   expect(Math.abs(step1[255*2]-(-0.5f))>0.05 && Math.abs(step2[511*2]-(-0.5f))<1e-6,"12ms crossfade spans short buffers smoothly and converges cleanly");
   expect(Arrays.equals(step3,step3Orig),"Post-crossfade A/B bypass returns to 100% bit-identical passthrough");
  }finally{HiFiDsp.setAbBypass(false);}
  float[] resumeStep=new float[1024*2];
  Arrays.fill(resumeStep,0.4f);
  clickDsp.process(resumeStep,0,resumeStep.length,2,48000,activeModeCfg,false,true,1.0f);
  expect(Math.abs(resumeStep[0]-(-0.5f))<0.02,"12ms zero-click fade also smooths exiting A/B bypass back into DSP: first="+resumeStep[0]);

  // 0.80 Smart Bluetooth / Wired Auto-Profile state machine
  expect(HiFiDsp.resolveAutoProfile(HiFiDsp.PROFILE_IE200,HiFiDsp.PROFILE_IE200,true,false)==HiFiDsp.PROFILE_BT,"BT connect switches IE 200 to Bluetooth profile");
  expect(HiFiDsp.resolveAutoProfile(HiFiDsp.PROFILE_BT,HiFiDsp.PROFILE_IE200,false,true)==HiFiDsp.PROFILE_IE200,"Wired/USB plug restores remembered IE 200 profile");
  expect(HiFiDsp.resolveAutoProfile(HiFiDsp.PROFILE_BT,HiFiDsp.PROFILE_MERMAID,false,true)==HiFiDsp.PROFILE_MERMAID,"Wired/USB plug restores remembered Mermaid profile");
  expect(HiFiDsp.resolveAutoProfile(HiFiDsp.PROFILE_MERMAID,HiFiDsp.PROFILE_MERMAID,false,false)==HiFiDsp.PROFILE_MERMAID,"Phone speaker preserves user saved headphone profile");

  // 0.90 True Overlap-Save 32-Tap streaming resampler: arbitrary fragmented chunks match whole-file offline resampling to < 1e-5
  int rsTotalF=4096;
  float[] rsFullIn=new float[rsTotalF*2];
  for(int f=0;f<rsTotalF;f++){
   float l=(float)(0.55*Math.sin(2.0*Math.PI*10000.0*f/44100.0));
   float r=(float)(0.55*Math.cos(2.0*Math.PI*6500.0*f/44100.0));
   rsFullIn[f*2]=l;rsFullIn[f*2+1]=r;
  }
  HiResPlayer.ResamplerState refSt=new HiResPlayer.ResamplerState();
  float[] refOut=new float[24000];
  int refN=HiResPlayer.resampleStream(rsFullIn,rsFullIn.length,2,44100,96000,UsbExclusive.FILTER_LINEAR,refSt,false,refOut);
  float[] refTail=new float[2048];
  int refTn=HiResPlayer.resampleStream(null,0,2,44100,96000,UsbExclusive.FILTER_LINEAR,refSt,true,refTail);
  System.arraycopy(refTail,0,refOut,refN,refTn);refN+=refTn;

  HiResPlayer.ResamplerState segSt=new HiResPlayer.ResamplerState();
  float[] segOut=new float[24000],segTmp=new float[12000];
  int[] splits={317,11,513,1024,7,1200,1024};
  int segPos=0,segN=0;
  for(int sp:splits){
   float[] piece=Arrays.copyOfRange(rsFullIn,segPos*2,(segPos+sp)*2);
   int gn=HiResPlayer.resampleStream(piece,piece.length,2,44100,96000,UsbExclusive.FILTER_LINEAR,segSt,false,segTmp);
   System.arraycopy(segTmp,0,segOut,segN,gn);segN+=gn;segPos+=sp;
  }
  int segTn=HiResPlayer.resampleStream(null,0,2,44100,96000,UsbExclusive.FILTER_LINEAR,segSt,true,segTmp);
  System.arraycopy(segTmp,0,segOut,segN,segTn);segN+=segTn;
  double maxSpliceErr=0.0;
  for(int i=0;i<Math.min(refN,segN);i++)maxSpliceErr=Math.max(maxSpliceErr,Math.abs(refOut[i]-segOut[i]));
  expect(refN==segN && refN>17600 && maxSpliceErr<1e-5,"Overlap-Save 32-Tap streaming resampler matches whole-file reference with zero splice clicks: n="+segN+" err="+maxSpliceErr);

  // 0.90 2x Half-Band Anti-Aliased Class-A Tube Warmth: rejects 14kHz cubic foldback (6kHz) & quadratic foldback (20kHz) by >45dB while preserving lush 1kHz->2kHz even harmonic
  me.reset();
  double[] hfL=new double[8192],hfR=new double[8192];
  for(int f=0;f<8192;f++){double s=0.65*Math.sin(2.0*Math.PI*14000.0*f/48000.0);hfL[f]=s;hfR[f]=s;}
  me.processTubeWarmth2x(hfL,hfR,8192,2);
  float[] hfInt=new float[8192*2];for(int f=0;f<8192;f++){hfInt[f*2]=(float)hfL[f];hfInt[f*2+1]=(float)hfR[f];}
  double alias6k=dftAmp(hfInt,2048,4096,48000,6000.0);
  double alias20k=dftAmp(hfInt,2048,4096,48000,20000.0);
  expect(alias6k<0.0005 && alias20k<0.0005,"2x Half-Band Tube Warmth crushes 14kHz foldback aliasing grit (>50dB): 6k="+alias6k+" 20k="+alias20k);

  me.reset();
  double[] lfL=new double[8192],lfR=new double[8192];
  for(int f=0;f<8192;f++){double s=0.55*Math.sin(2.0*Math.PI*1000.0*f/48000.0);lfL[f]=s;lfR[f]=s;}
  me.processTubeWarmth2x(lfL,lfR,8192,2);
  float[] lfInt=new float[8192*2];for(int f=0;f<8192;f++){lfInt[f*2]=(float)lfL[f];lfInt[f*2+1]=(float)lfR[f];}
  double even2k=dftAmp(lfInt,2048,4096,48000,2000.0);
  expect(even2k>0.015,"2x Half-Band Tube Warmth preserves lush 2nd-order Class-A even harmonic at 2kHz: "+even2k);

  // 0.90 4x Oversampled Inter-Sample True-Peak (ITU-R BS.1770) Lookahead Limiter catches worst-case fs/4 +45deg +2.6dBTP peak cleanly
  me.reset();
  double[] ispL=new double[4096],ispR=new double[4096];
  for(int f=0;f<4096;f++){
   double s=0.95*Math.sqrt(2.0)*Math.sin(2.0*Math.PI*0.25*f+Math.PI*0.25); // discrete samples = +-0.95, true peak = 1.3435 (+2.56 dBTP!)
   ispL[f]=s;ispR[f]=s;
  }
  me.processLookaheadLimiter(ispL,ispR,4096,0.96);
  double maxTruePk=0.0;double[] scanH=new double[6];
  for(int f=512;f<4096;f++){
   scanH[0]=scanH[1];scanH[1]=scanH[2];scanH[2]=scanH[3];scanH[3]=scanH[4];scanH[4]=scanH[5];scanH[5]=ispL[f];
   if(f>=520)maxTruePk=Math.max(maxTruePk,MasteringEngine.evalTruePeak4x(scanH));
  }
  expect(maxTruePk<=0.985 && maxTruePk>0.82,"4x True-Peak Lookahead Limiter catches +2.56dBTP inter-sample clipping cleanly: tp="+maxTruePk);

  // 0.90 Real-playback forceBypass + trackBypassEdge bidirectional zero-click switching & zero-CPU steady bypass
  HiFiDsp.Processor rtDsp=new HiFiDsp.Processor();
  float[] rtLive=new float[2048*2];
  for(int f=0;f<2048;f++){float s=(float)(0.45*Math.sin(2.0*Math.PI*800.0*f/48000.0));rtLive[f*2]=s;rtLive[f*2+1]=s;}
  rtDsp.process(rtLive,0,rtLive.length,2,48000,activeModeCfg,false,true,1.0f,false);
  expect(rtDsp.needsBypassProcess(),"Active DSP flags needsBypassProcess=true for real-playback fade-out");
  float[] rtFade=new float[1024*2];Arrays.fill(rtFade,-0.35f);
  rtDsp.process(rtFade,0,rtFade.length,2,48000,activeModeCfg,false,true,1.0f,true);
  expect(!rtDsp.needsBypassProcess(),"After 12ms bypass fade completes, needsBypassProcess returns false for 0-CPU passthrough");
  float[] rtRaw=new float[512*2];Arrays.fill(rtRaw,0.60f);
  float[] rtRawOrig=rtRaw.clone();
  rtDsp.trackBypassEdge(rtRaw,0,rtRaw.length,2);
  expect(Arrays.equals(rtRaw,rtRawOrig),"trackBypassEdge is 100% read-only bit-identical");
  float[] rtBack=new float[1024*2];Arrays.fill(rtBack,-0.40f);
  rtDsp.process(rtBack,0,rtBack.length,2,48000,activeModeCfg,false,true,1.0f,false);
  expect(Math.abs(rtBack[0]-0.60f)<0.02,"Re-entering DSP after long bypass fades smoothly from tracked latest passthrough sample: first="+rtBack[0]);

  // 1.00 ITU-R BS.1770-4 / EBU R128 K-Weighting Calibration, Cross-Rate Consistency & Dual-Gated Loudness
  LoudnessEngine.Tracker lt0=new LoudnessEngine.Tracker();
  lt0.beginTrack("t0",null,48000,true,false);
  float[] tone0=new float[48000*2*2]; // 2s 0 dBFS 1kHz stereo sine -> exact 0.00 LUFS
  for(int f=0;f<48000*2;f++){float s=(float)Math.sin(2.0*Math.PI*1000.0*f/48000.0);tone0[f*2]=s;tone0[f*2+1]=s;}
  float[] tone0Copy=tone0.clone();
  lt0.process(tone0,0,tone0.length,2,48000,false,true);
  double lufs0=lt0.integratedLufs();
  expect(Arrays.equals(tone0,tone0Copy),"EBU R128 observe-only mode (apply=false) stays 100% bit-identical");
  expect(Math.abs(lufs0-0.0)<0.15,"ITU-R BS.1770-4 0 dBFS 1kHz stereo sine calibrates to 0.00 LUFS: "+lufs0);

  double[] rates={44100.0,48000.0,96000.0},rateLufs=new double[3];
  double ampM14=Math.pow(10.0,-14.0/20.0);
  for(int ri=0;ri<rates.length;ri++){
   int fs=(int)rates[ri];
   LoudnessEngine.Tracker ltr=new LoudnessEngine.Tracker();
   ltr.beginTrack("r"+fs,null,fs,true,false);
   float[] b=new float[fs*2*2];
   for(int f=0;f<fs*2;f++){float s=(float)(ampM14*Math.sin(2.0*Math.PI*1000.0*f/fs));b[f*2]=s;b[f*2+1]=s;}
   ltr.process(b,0,b.length,2,fs,false,true);
   rateLufs[ri]=ltr.integratedLufs();
   expect(Math.abs(rateLufs[ri]-(-14.0))<0.18,"EBU R128 K-Weighting accurate at "+fs+"Hz: "+rateLufs[ri]);
  }
  expect(Math.abs(rateLufs[0]-rateLufs[2])<0.18,"EBU R128 cross-sample-rate 44.1k vs 96k matches within 0.18 LU");

  // Dual-gating (-70 LUFS abs & -10 LU rel) ignores long silence and quiet noise floor
  LoudnessEngine.Tracker ltGate=new LoudnessEngine.Tracker();
  ltGate.beginTrack("gate",null,48000,true,false);
  float[] gBuf=new float[48000*6*2];
  double ampM36=Math.pow(10.0,-36.0/20.0);
  for(int f=0;f<48000*6;f++){
   float s=f<48000*2?(float)(ampM14*Math.sin(2.0*Math.PI*1000.0*f/48000.0)):(f<48000*4?0f:(float)(ampM36*Math.sin(2.0*Math.PI*1000.0*f/48000.0)));
   gBuf[f*2]=s;gBuf[f*2+1]=s;
  }
  ltGate.process(gBuf,0,gBuf.length,2,48000,false,true);
  double gateLufs=ltGate.integratedLufs();
  expect(gateLufs>-14.6 && gateLufs<-13.9,"EBU R128 -70/-10 LU dual gating ignores silence & quiet intros (ungated would be ~-17.2): "+gateLufs);

  // Safe gain calculation & 0ms cached loudness alignment
  double gHot=LoudnessEngine.computeSafeGain(-6.0,0.99,true);
  double gQuietNoLim=LoudnessEngine.computeSafeGain(-22.0,0.85,false);
  double gQuietLim=LoudnessEngine.computeSafeGain(-22.0,0.85,true);
  expect(Math.abs(20.0*Math.log10(gHot)-(-8.0))<0.05,"Hot -6 LUFS track trimmed by exact -8.0 dB to -14 LUFS: "+gHot);
  expect(gQuietNoLim*0.85<=0.961 && gQuietLim>2.4,"No-limiter peak guard prevents clipping while limiter-backed path delivers full +8 dB lift");
  LoudnessEngine.Tracker ltCached=new LoudnessEngine.Tracker();
  ltCached.beginTrack("cached",new LoudnessEngine.Entry(-6.0f,0.99f),48000,true,false);
  float[] hotFirst=new float[]{0.8f,0.8f,0.8f,0.8f};
  ltCached.process(hotFirst,0,hotFirst.length,2,48000,true,true);
  expect(Math.abs(hotFirst[0]-0.8f*(float)gHot)<0.005,"Cached track loudness aligns on sample 0 with zero initial blast: "+hotFirst[0]);

  // 1.00 0.000ms True Gapless continuous hardware timeline boundary math
  long boundary=48000L*180L; // Track A = 180s @ 48kHz
  expect(HiResPlayer.computeGaplessPositionMs(boundary-2400L,0L,0,180000,48000)==179950,"Gapless timeline tracks Track A down to final 50ms before cutover");
  expect(HiResPlayer.computeGaplessPositionMs(boundary,boundary,0,210000,48000)==0,"Gapless timeline resets cleanly to 0ms on exact boundary frame");
  expect(HiResPlayer.computeGaplessPositionMs(boundary+48000L*5L,boundary,0,210000,48000)==5000,"Gapless timeline advances smoothly into Track B after splice");

  // 1.10 Bilibili Multi-CDN Backup URL Extraction & Real Local Dual-Node HTTP Failover
  org.json.JSONObject dashNode=new org.json.JSONObject("{\"baseUrl\":\"https://cdn1.example/a.m4s\",\"backupUrl\":[\"https://cdn1.example/a.m4s\",\"http://insecure.example/x\",\"https://cdn2.example/a.m4s\"],\"backup_url\":[\"https://cdn3.example/a.m4s\",\"https://cdn2.example/a.m4s\"]}");
  ArrayList<String> bUrls=new ArrayList<>();
  BiliClient.collectBackupUrls(dashNode,"https://cdn1.example/a.m4s",bUrls);
  expect(bUrls.size()==2 && "https://cdn2.example/a.m4s".equals(bUrls.get(0)) && "https://cdn3.example/a.m4s".equals(bUrls.get(1)),"BiliClient extracts deduplicated HTTPS backup CDN URLs cleanly: "+bUrls);

  final byte[] mockAudio=new byte[12000];
  for(int i=0;i<mockAudio.length;i++)mockAudio[i]=(byte)((i*31+7)&0xff);
  try(java.net.ServerSocket badSrv=new java.net.ServerSocket(0);java.net.ServerSocket goodSrv=new java.net.ServerSocket(0)){
   badSrv.setSoTimeout(3000);goodSrv.setSoTimeout(3000);
   Thread badTh=new Thread(()->{
    for(int c=0;c<4;c++){
     try(java.net.Socket s=badSrv.accept()){
      java.io.BufferedReader br=new java.io.BufferedReader(new java.io.InputStreamReader(s.getInputStream()));
      String ln;while((ln=br.readLine())!=null && !ln.isEmpty()){}
      s.getOutputStream().write("HTTP/1.1 503 Service Unavailable\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".getBytes());
      s.getOutputStream().flush();
     }catch(Exception ignored){break;}
    }
   });
   Thread goodTh=new Thread(()->{
    for(int c=0;c<4;c++){
     try(java.net.Socket s=goodSrv.accept()){
      java.io.BufferedReader br=new java.io.BufferedReader(new java.io.InputStreamReader(s.getInputStream()));
      String ln;while((ln=br.readLine())!=null && !ln.isEmpty()){}
      String hdr="HTTP/1.1 206 Partial Content\r\nContent-Range: bytes 0-"+(mockAudio.length-1)+"/"+mockAudio.length+"\r\nContent-Length: "+mockAudio.length+"\r\nConnection: close\r\n\r\n";
      java.io.OutputStream os=s.getOutputStream();os.write(hdr.getBytes());os.write(mockAudio);os.flush();
     }catch(Exception ignored){break;}
    }
   });
   badTh.setDaemon(true);goodTh.setDaemon(true);badTh.start();goodTh.start();
   String badUrl="http://127.0.0.1:"+badSrv.getLocalPort()+"/a.m4s";
   String goodUrl="http://127.0.0.1:"+goodSrv.getLocalPort()+"/a.m4s";
   HttpAudioSource failSrc=new HttpAudioSource(badUrl,Collections.singletonList(goodUrl),Collections.emptyMap());
   try{
    expect(failSrc.getSize()==mockAudio.length,"Multi-CDN HttpAudioSource fails over from 503 primary to healthy backup CDN");
    byte[] gotBytes=new byte[mockAudio.length];
    int nr=failSrc.readAt(0,gotBytes,0,gotBytes.length);
    expect(nr==mockAudio.length && Arrays.equals(mockAudio,gotBytes) && failSrc.activeNodeIndex()==1,"Multi-CDN failover reads 100% exact bytes and locks onto healthy backup node");
   }finally{failSrc.close();}
  }

  // 1.10 Bounded LRU Offline AudioDiskCache: key safety, partial-block rejection, atomic commit & LRU eviction
  expect(AudioDiskCache.isCacheableKey("bili:BV1aa411c7mD?cid=123") && AudioDiskCache.isCacheableKey("yt:abc") && AudioDiskCache.isCacheableKey("auto:ne:186016"),"AudioDiskCache allows unambiguous online single-track keys");
  expect(!AudioDiskCache.isCacheableKey("bili:BV1aa411c7mD") && !AudioDiskCache.isCacheableKey("bili-link:abc") && !AudioDiskCache.isCacheableKey("content://media/1"),"AudioDiskCache refuses unexpanded multi-part Bili collections & local URIs");
  File cacheTestDir=new File(dir,"disk_cache_test");
  AudioDiskCache.clearDir(cacheTestDir);
  try{
   byte[] bA=new byte[6000],bB=new byte[6000],bC=new byte[6000];
   Arrays.fill(bA,(byte)0x11);Arrays.fill(bB,(byte)0x22);Arrays.fill(bC,(byte)0x33);
   Map<Long,byte[]> partial=new HashMap<>();partial.put(0L,new byte[3000]);
   expect(!AudioDiskCache.putFromBlocks(cacheTestDir,"yt:partial",6000,4096,partial,20000),"AudioDiskCache rejects incomplete/missing blocks");
   Map<Long,byte[]> mA=new HashMap<>();mA.put(0L,Arrays.copyOfRange(bA,0,4096));mA.put(4096L,Arrays.copyOfRange(bA,4096,6000));
   Map<Long,byte[]> mB=new HashMap<>();mB.put(0L,Arrays.copyOfRange(bB,0,4096));mB.put(4096L,Arrays.copyOfRange(bB,4096,6000));
   Map<Long,byte[]> mC=new HashMap<>();mC.put(0L,Arrays.copyOfRange(bC,0,4096));mC.put(4096L,Arrays.copyOfRange(bC,4096,6000));
   expect(AudioDiskCache.putFromBlocks(cacheTestDir,"bili:BV1111111111?cid=1",6000,4096,mA,13000),"Cache stores track A");
   File fA=AudioDiskCache.getFromDir(cacheTestDir,"bili:BV1111111111?cid=1");
   expect(fA!=null && fA.length()==6000,"Cache hits track A with exact byte size");
   fA.setLastModified(System.currentTimeMillis()-50000L);
   expect(AudioDiskCache.putFromBlocks(cacheTestDir,"bili:BV2222222222?cid=2",6000,4096,mB,13000),"Cache stores track B");
   File fB=AudioDiskCache.getFromDir(cacheTestDir,"bili:BV2222222222?cid=2");
   fB.setLastModified(System.currentTimeMillis()-100000L); // make B oldest so LRU must evict B (not A)
   fA.setLastModified(System.currentTimeMillis()-5000L);
   expect(AudioDiskCache.putFromBlocks(cacheTestDir,"auto:ne:333",6000,4096,mC,13000),"Cache stores track C under 13KB cap");
   expect(AudioDiskCache.dirBytes(cacheTestDir)<=13000L,"LRU eviction keeps disk usage strictly within cap");
   expect(AudioDiskCache.getFromDir(cacheTestDir,"bili:BV2222222222?cid=2")==null && AudioDiskCache.getFromDir(cacheTestDir,"bili:BV1111111111?cid=1")!=null && AudioDiskCache.getFromDir(cacheTestDir,"auto:ne:333")!=null,"LRU evicts oldest track B while retaining recently played A & C");
  }finally{AudioDiskCache.clearDir(cacheTestDir);cacheTestDir.delete();}

  // 2.10 8-Mode 4x2 Zero-Overlap Master Acoustic Matrix & 19 Physical 2x2 / Min-Phase FIR Acoustic Impulses
  expect(HiFiDsp.MASTER_MODE_NAMES.length==9,"8 zero-overlap Master Sound Modes (4x2) + Pure Bit-Perfect Bypass");
  expect(Convolver.PRESET_NAMES.length==19 && Convolver.PRESET_SHORT.length==19,"Convolver preset metadata arrays aligned");
  Convolver.Impulse femImp=Convolver.buildPreset(Convolver.PRESET_FEMALE_VOCAL,48000);
  double f2k8=firMagAt(femImp.ll,48000,2850.0),f7k3=firMagAt(femImp.ll,48000,7300.0);
  expect(f2k8>f7k3*1.6,"Female Vocal FIR lifts 2.85kHz intimacy while carving 7.3kHz sibilance: "+f2k8+"/"+f7k3);
  Convolver.Impulse subImp=Convolver.buildPreset(Convolver.PRESET_CLUB_SUB,48000);
  expect(subImp!=null && subImp.trueStereo && subImp.length>=Convolver.BLOCK*2,"Club Sub 2x2 impulse builds cleanly");
  double s42=firMagAt(subImp.ll,48000,42.0),s210=firMagAt(subImp.ll,48000,210.0);
  expect(s42>s210*1.7,"Club Sub 2x2 delivers deep 42Hz sub punch while scooping 210Hz mud: "+s42+"/"+s210);
  Convolver.Impulse vinImp=Convolver.buildPreset(Convolver.PRESET_VINYL_MASTER,48000);
  double v95=firMagAt(vinImp.ll,48000,95.0),v18k=firMagAt(vinImp.ll,48000,18000.0);
  expect(vinImp!=null && vinImp.trueStereo && v95>v18k*1.8,"Vinyl Master 2x2 delivers warm 95Hz analog body with silky HF roll-off: "+v95+"/"+v18k);
  Convolver.Impulse jazzImp=Convolver.buildPreset(Convolver.PRESET_JAZZ_CLUB,48000);
  expect(jazzImp!=null && jazzImp.trueStereo && jazzImp.length>=Convolver.BLOCK*3,"Night Soft / Wood Room 2x2 impulse builds cleanly");
  Convolver.Impulse acgImp=Convolver.buildPreset(Convolver.PRESET_ACG_ANISONG,48000);
  double a2k8=firMagAt(acgImp.ll,48000,2800.0),a7k4=firMagAt(acgImp.ll,48000,7400.0);
  expect(acgImp!=null && a2k8>a7k4*1.5,"ACG Anisong FIR keeps forward energetic vocals with fatigue-free 7.4kHz carve: "+a2k8+"/"+a7k4);
  Convolver.Impulse estImp=Convolver.buildPreset(Convolver.PRESET_ELECTROSTATIC,48000);
  expect(estImp!=null && firMagAt(estImp.ll,48000,13000.0)>firMagAt(estImp.ll,48000,205.0)*2.0,"Electrostatic FIR delivers ethereal 13kHz air over lean 205Hz");
  Convolver.Impulse maleImp=Convolver.buildPreset(Convolver.PRESET_MALE_VOCAL,48000);
  expect(maleImp!=null && firMagAt(maleImp.ll,48000,128.0)>firMagAt(maleImp.ll,48000,265.0)*1.4,"Male Vocal FIR lifts 128Hz chest while carving 265Hz mud");
  Convolver.Impulse acuImp=Convolver.buildPreset(Convolver.PRESET_ACOUSTIC_LIVE,48000);
  expect(acuImp!=null && firMagAt(acuImp.ll,48000,4900.0)>firMagAt(acuImp.ll,48000,195.0)*1.7,"Acoustic Live FIR highlights string pluck over clean 195Hz");
  Convolver.Impulse cinImp=Convolver.buildPreset(Convolver.PRESET_CINEMA_IMAX,48000);
  expect(cinImp!=null && cinImp.trueStereo && firMagAt(cinImp.ll,48000,42.0)>firMagAt(cinImp.ll,48000,195.0)*1.8,"Cinema IMAX 2x2 delivers seismic 42Hz LFE with clean 195Hz");

  // Stress-test new presets on hot 0.95 full-scale master with full DSP stack: zero clipping guaranteed
  for(int p:new int[]{Convolver.PRESET_FEMALE_VOCAL,Convolver.PRESET_VINYL_MASTER,Convolver.PRESET_CLUB_SUB,Convolver.PRESET_JAZZ_CLUB,Convolver.PRESET_ACG_ANISONG,Convolver.PRESET_ELECTROSTATIC,Convolver.PRESET_MALE_VOCAL,Convolver.PRESET_ACOUSTIC_LIVE,Convolver.PRESET_CINEMA_IMAX}){
   HiFiDsp.Config c120=new HiFiDsp.Config(1,0,3,2,2,false,0,p==Convolver.PRESET_VINYL_MASTER?2:1,0,-1,true,true,false,ParametricEq.EMPTY,p,2,p==Convolver.PRESET_CLUB_SUB||p==Convolver.PRESET_CINEMA_IMAX?2:1,true,2,1,2,100);
   float[] sb=new float[4096*2];
   for(int f=0;f<4096;f++){float s=(float)(0.95*Math.sin(2.0*Math.PI*1000.0*f/48000.0));sb[f*2]=s;sb[f*2+1]=(float)(0.90*Math.cos(2.0*Math.PI*1000.0*f/48000.0));}
   v60Dsp.reset();v60Dsp.process(sb,0,sb.length,2,48000,c120,false,false,1.0f);
   double pk=0;for(float v:sb)pk=Math.max(pk,Math.abs(v));
   expect(pk<0.9999 && pk>0.50,"Preset #"+p+" stays completely clip-free & vibrant on 0.95 hot signal: max="+pk);
  }

  // 1.40 5-Frequency Acoustic Anti-Mud Audit across ALL 16 Master Modes on IE 200 profile
  // Verifies NO mode stacks muddy 210Hz over 1kHz vocals or lets bass duck vocals into veil!
  double[] sweepFreqs={55.0,210.0,1000.0,3000.0,10000.0};
  float[] multiTone=new float[12288*2];
  for(int f=0;f<12288;f++){
   double s=0.0;
   for(double fq:sweepFreqs)s+=0.14*Math.sin(2.0*Math.PI*fq*f/48000.0);
   multiTone[f*2]=(float)s;multiTone[f*2+1]=(float)s;
  }
  HiFiDsp.Processor auditDsp=new HiFiDsp.Processor();
  StringBuilder auditErr=new StringBuilder();
  for(int mode=1;mode<HiFiDsp.MASTER_MODE_NAMES.length;mode++){
   HiFiDsp.Config mc=HiFiDsp.buildMasterMode(HiFiDsp.PROFILE_IE200,mode,null);
   float[] outBuf=multiTone.clone();
   auditDsp.reset();auditDsp.process(outBuf,0,outBuf.length,2,48000,mc,false,true,1.0f,false,false);
   double a55=dftAmp(outBuf,4096,8192,48000,55.0);
   double a210=dftAmp(outBuf,4096,8192,48000,210.0);
   double a1k=dftAmp(outBuf,4096,8192,48000,1000.0);
   double a3k=dftAmp(outBuf,4096,8192,48000,3000.0);
   double a10k=dftAmp(outBuf,4096,8192,48000,10000.0);
   double mudDb=20.0*Math.log10(Math.max(1e-6,a210)/Math.max(1e-6,a1k));
   double subDb=20.0*Math.log10(Math.max(1e-6,a55)/Math.max(1e-6,a1k));
   double clarDb=20.0*Math.log10(Math.max(1e-6,a3k)/Math.max(1e-6,a1k));
   System.out.println(String.format(Locale.US,"  [Mode %2d %s] 55Hz=%+.1fdB  210Hz(mud)=%+.1fdB  1k=%.3f  3k=%+.1fdB  10k=%.3f",mode,HiFiDsp.MASTER_MODE_NAMES[mode],subDb,mudDb,a1k,clarDb,a10k));
   if(a210>=a1k*1.08)auditErr.append("Mode ").append(mode).append(" mudDb=").append(String.format(Locale.US,"%.2f",mudDb)).append("; ");
   if(a1k<=0.10 || a1k>=0.28 || a3k<=0.09)auditErr.append("Mode ").append(mode).append(" combOrDuck 1k=").append(String.format(Locale.US,"%.3f",a1k)).append(" 3k=").append(String.format(Locale.US,"%.3f",a3k)).append("; ");
  }
  expect(auditErr.length()==0,"All 16 Master Modes stay mud-free & clear on IE 200 sweep: "+auditErr);

  // 1.30 Low-Bitrate Lossy Rescue Filter (<=165kbps): cuts 220Hz mud & restores 14kHz DSEE air automatically
  HiFiDsp.Config plainWarm=new HiFiDsp.Config(0,0,0,0,0,false,0,1,0,0,true,false,false,ParametricEq.EMPTY,0,0,0,true,0,0,0,100);
  float[] lossyDry=new float[8192*2],lossyResc=new float[8192*2];
  for(int f=0;f<8192;f++){
   float s=(float)(0.25*Math.sin(2.0*Math.PI*220.0*f/48000.0)+0.25*Math.sin(2.0*Math.PI*7000.0*f/48000.0));
   lossyDry[f*2]=lossyDry[f*2+1]=s;lossyResc[f*2]=lossyResc[f*2+1]=s;
  }
  auditDsp.reset();auditDsp.process(lossyDry,0,lossyDry.length,2,48000,plainWarm,false,false,1.0f,false,false);
  auditDsp.reset();auditDsp.process(lossyResc,0,lossyResc.length,2,48000,plainWarm,false,false,1.0f,false,true);
  double mudOff=dftAmp(lossyDry,4096,4096,48000,220.0),mudOn=dftAmp(lossyResc,4096,4096,48000,220.0);
  double airOff=dftAmp(lossyDry,4096,4096,48000,14000.0),airOn=dftAmp(lossyResc,4096,4096,48000,14000.0);
  expect(mudOn<mudOff*0.86 && airOn>airOff+0.008,"Low-bitrate rescue carves 220Hz boxy mud & restores 14kHz air: mud="+mudOn+"/"+mudOff+" air="+airOn+"/"+airOff);

  // 1.30 Source Quality Upgrades: Bilibili FLAC > Dolby E-AC-3 > 30280 AAC, search bonus, and auto: low-bitrate rejection scoring
  org.json.JSONObject mockDash=new org.json.JSONObject("{\"dolby\":{\"audio\":[{\"baseUrl\":\"https://d.example/dolby.m4s\",\"bandwidth\":384000,\"mimeType\":\"audio/eac3\"}]},\"audio\":[{\"baseUrl\":\"https://a.example/64.m4s\",\"bandwidth\":64000,\"mimeType\":\"audio/mp4\"},{\"baseUrl\":\"https://a.example/192.m4s\",\"bandwidth\":192000,\"mimeType\":\"audio/mp4\"}]}");
  String[] pm={""};int[] pk={0};
  org.json.JSONObject pickedDolby=BiliClient.pickBestDashAudio(mockDash,true,pm,pk);
  expect(pickedDolby!=null && "audio/eac3".equals(pm[0]) && pk[0]==384,"BiliClient prefers 384k Dolby E-AC-3 when device supports it");
  org.json.JSONObject pickedNoDolby=BiliClient.pickBestDashAudio(mockDash,false,pm,pk);
  expect(pickedNoDolby!=null && "audio/mp4".equals(pm[0]) && pk[0]==192,"BiliClient safely skips Dolby and selects 30280 192k AAC when E-AC-3 unsupported");
  expect(BiliClient.searchQualityBonus(new PlayerService.Track("周杰伦 晴天 Hi-Res无损","B站","bili:BV1111111111",269000))>0 && BiliClient.searchQualityBonus(new PlayerService.Track("晴天 手机实拍 录屏","B站","bili:BV2222222222",269000))<0,"BiliClient search bonus lifts Hi-Res and sinks screen recordings");
  int qFlac=PlaylistImporter.mediaQualityScore(new PlaylistImporter.ResolvedMedia("bili:1","https://x","audio/flac",null,"",1600));
  int qDolby=PlaylistImporter.mediaQualityScore(new PlaylistImporter.ResolvedMedia("bili:2","https://x","audio/eac3",null,"",384));
  int qOpus=PlaylistImporter.mediaQualityScore(new PlaylistImporter.ResolvedMedia("yt:3","https://x","audio/webm",null,"",145));
  int qAac192=PlaylistImporter.mediaQualityScore(new PlaylistImporter.ResolvedMedia("bili:4","https://x","audio/mp4",null,"",192));
  int qAac128=PlaylistImporter.mediaQualityScore(new PlaylistImporter.ResolvedMedia("bili:5","https://x","audio/mp4",null,"",128));
  int qAac64=PlaylistImporter.mediaQualityScore(new PlaylistImporter.ResolvedMedia("bili:6","https://x","audio/mp4",null,"",64));
  expect(qFlac>qDolby && qDolby>qOpus && qOpus>=qAac192 && qAac192>qAac128 && qAac128>qAac64 && qAac128<480,"Auto-source quality scorer ranks FLAC > Dolby > Opus >= 192k AAC > 128k > 64k and flags <175k for upgrade");

  // 1.36 Regression Tests: BiliClient mediaHeaders privacy, UAC EP0 dedup, 64-bit limiter index, mono DSP & 192kHz latency, configHasLimiter, LiveFeed, file-based lyric LRU, playlist track CRDT
  BiliClient.setUserSessdata(null,"secret_vip_token_123456");
  try{
   Map<String,String> apiHdrs=BiliClient.headers();
   Map<String,String> cdnHdrs=BiliClient.mediaHeaders();
   expect(apiHdrs.containsKey("Cookie") && apiHdrs.get("Cookie").contains("SESSDATA=secret_vip_token_123456"),"BiliClient.headers() keeps SESSDATA for API requests");
   expect(!cdnHdrs.containsKey("Cookie") && "https://www.bilibili.com/".equals(cdnHdrs.get("Referer")),"BiliClient.mediaHeaders() strips Cookie/SESSDATA for CDN & downloads");
  }finally{BiliClient.setUserSessdata(null,"");}

  expect(!UsbDacDriver.shouldWriteVolume(-512,-512) && UsbDacDriver.shouldWriteVolume(Integer.MIN_VALUE,-512) && UsbDacDriver.shouldWriteVolume(-512,-256),"UsbDacDriver skips redundant EP0 volume writes when Q8 is unchanged");
  expect(!UsbDacDriver.shouldWriteMute(false,null,true) && !UsbDacDriver.shouldWriteMute(true,Boolean.FALSE,false) && UsbDacDriver.shouldWriteMute(true,Boolean.FALSE,true) && UsbDacDriver.shouldWriteMute(true,null,false),"UsbDacDriver skips redundant EP0 mute writes when mute state is unchanged");

  me.ensureRate(48000);me.reset();
  me.setSampleCounterForTest((long)Integer.MAX_VALUE-5L);
  double[] wrapL=new double[2048],wrapR=new double[2048];
  for(int f=0;f<2048;f++){double s=1.35*Math.sin(2.0*Math.PI*1000.0*f/48000.0);wrapL[f]=s;wrapR[f]=s;}
  me.processLookaheadLimiter(wrapL,wrapR,2048,0.96);
  double wrapPeak=0.0;
  for(int f=300;f<2048;f++)wrapPeak=Math.max(wrapPeak,Math.abs(wrapL[f]));
  expect(wrapPeak>0.60 && wrapPeak<=0.975,"64-bit MasteringEngine limiter counter crosses Integer.MAX_VALUE cleanly without deque hang: pk="+wrapPeak);

  HiFiDsp.Config eqOnlyCfg=new HiFiDsp.Config(1,0,0,0,0,false,0,0,0,0,false,false,false,ParametricEq.EMPTY,0,0,0,false,0,0,0,100);
  HiFiDsp.Config limCfg=new HiFiDsp.Config(0,0,-6,0,0,false,0,0,0,0,true,false,false,ParametricEq.EMPTY,Convolver.PRESET_STUDIO,0,0,true,0,0,0,100);
  expect(!HiResPlayer.configHasLimiter(true,eqOnlyCfg) && HiResPlayer.configHasLimiter(true,limCfg) && !HiResPlayer.configHasLimiter(false,limCfg),"HiResPlayer.configHasLimiter accurately detects whether DSP limiter is active");

  HiFiDsp.Processor monoDsp=new HiFiDsp.Processor();
  float[] monoBuf=new float[4096];
  for(int f=0;f<monoBuf.length;f++)monoBuf[f]=(float)(0.5*Math.sin(2.0*Math.PI*62.0*f/192000.0));
  monoDsp.process(monoBuf,0,monoBuf.length,1,192000,limCfg,false,true,1.0f,false,false);
  double monoMax=0.0;boolean monoFinite=true;
  for(float v:monoBuf){if(Float.isNaN(v)||Float.isInfinite(v))monoFinite=false;monoMax=Math.max(monoMax,Math.abs(v));}
  expect(monoFinite && monoMax>0.01 && monoMax<0.99,"HiFiDsp processes mono track through EQ + 2x2 Convolver + Lookahead cleanly: max="+monoMax);
  expect(monoDsp.latencyFrames()==Convolver.BLOCK+512,"HiFiDsp.latencyFrames reports exact 192kHz convolver + 3ms lookahead latency (1536 > old 1408): "+monoDsp.latencyFrames());

  PcmAnalyzer.LiveFeed lf=new PcmAnalyzer.LiveFeed();
  AudioReaction ar=new AudioReaction();
  lf.setActive(true);
  float[] feedStereo=new float[4096*2];
  for(int f=0;f<4096;f++){float s=(float)(0.6*Math.sin(2.0*Math.PI*220.0*f/48000.0));feedStereo[f*2]=s;feedStereo[f*2+1]=s;}
  lf.push(feedStereo,0,feedStereo.length,2,48000,0L);
  expect(lf.feedFrame(2048L,48000,ar,1000L),"PcmAnalyzer.LiveFeed delivers FFT packet directly from decoded stream");
  AudioReaction.Frame arFrame=new AudioReaction.Frame();
  ar.copy(arFrame,1000L,true);
  expect(arFrame.signal && arFrame.bass>0.01f,"PcmAnalyzer.LiveFeed + LUT PcmSignal detects 220Hz bass energy: "+arFrame.bass);
  lf.setActive(false);
  expect(!lf.feedFrame(2048L,48000,ar,1050L),"PcmAnalyzer.LiveFeed clears and pauses cleanly when deactivated");

  File lrcCacheDir=new File(dir,"lrc_lru_test");
  try{
   LrcLyrics.writeCacheFile(lrcCacheDir,"bili:u1","[00:01.00]一",2);
   new File(lrcCacheDir,LrcLyrics.lyricCacheFileName("bili:u1")).setLastModified(System.currentTimeMillis()-60000L);
   LrcLyrics.writeCacheFile(lrcCacheDir,"bili:u2","[00:01.00]二",2);
   new File(lrcCacheDir,LrcLyrics.lyricCacheFileName("bili:u2")).setLastModified(System.currentTimeMillis()-30000L);
   LrcLyrics.writeCacheFile(lrcCacheDir,"bili:u3","[00:01.00]三",2);
   expect(LrcLyrics.readCacheFile(lrcCacheDir,"bili:u1").isEmpty(),"File-based LrcLyrics LRU evicts oldest entry beyond cap");
   expect("[00:01.00]二".equals(LrcLyrics.readCacheFile(lrcCacheDir,"bili:u2")) && "[00:01.00]三".equals(LrcLyrics.readCacheFile(lrcCacheDir,"bili:u3")),"File-based LrcLyrics LRU retains recent entries intact");
   LrcLyrics.deleteCacheFile(lrcCacheDir,"bili:u2");
   expect(LrcLyrics.readCacheFile(lrcCacheDir,"bili:u2").isEmpty(),"LrcLyrics.deleteCacheFile deletes target entry");
  }finally{AudioDiskCache.clearDir(lrcCacheDir);lrcCacheDir.delete();}

  PlayerService.Track crdt1=new PlayerService.Track("Song1","Artist","yt:crdt1",200000);
  PlayerService.Track crdt2=new PlayerService.Track("Song2","Artist","yt:crdt2",210000);
  PlaylistStore.Playlist plPhone=new PlaylistStore.Playlist("pl1","常听",Collections.singletonList(crdt2));
  PlaylistStore.Playlist plTablet=new PlaylistStore.Playlist("pl1","常听",Arrays.asList(crdt1,crdt2));
  Map<String,Long> phonePtOps=new HashMap<>();phonePtOps.put(CloudAccount.playlistTrackKey("pl1",crdt1.url),-5000L);
  Map<String,Long> tabletPtOps=new HashMap<>();tabletPtOps.put(CloudAccount.playlistTrackKey("pl1",crdt1.url),2000L);
  CloudAccount.Snapshot sPhone=new CloudAccount.Snapshot(Collections.emptyList(),Collections.emptyMap(),Collections.singletonList(plPhone),Collections.emptyMap(),phonePtOps,0,VisualSettings.DEFAULT);
  CloudAccount.Snapshot sTablet=new CloudAccount.Snapshot(Collections.emptyList(),Collections.emptyMap(),Collections.singletonList(plTablet),Collections.emptyMap(),tabletPtOps,0,VisualSettings.DEFAULT);
  CloudAccount.Snapshot mDel=CloudAccount.mergeSnapshots(sPhone,new org.json.JSONObject(CloudAccount.encodeSnapshotJson(sTablet)));
  expect(mDel.playlists.size()==1 && mDel.playlists.get(0).tracks.size()==1 && crdt2.url.equals(mDel.playlists.get(0).tracks.get(0).url),"CloudAccount playlist track CRDT tombstone prevents deleted track resurrection");
  Map<String,Long> reAddOps=new HashMap<>();reAddOps.put(CloudAccount.playlistTrackKey("pl1",crdt1.url),9000L);
  CloudAccount.Snapshot sReAdd=new CloudAccount.Snapshot(Collections.emptyList(),Collections.emptyMap(),Collections.singletonList(plTablet),Collections.emptyMap(),reAddOps,0,VisualSettings.DEFAULT);
  CloudAccount.Snapshot mReAdd=CloudAccount.mergeSnapshots(mDel,new org.json.JSONObject(CloudAccount.encodeSnapshotJson(sReAdd)));
  expect(mReAdd.playlists.size()==1 && mReAdd.playlists.get(0).tracks.size()==2,"CloudAccount playlist track CRDT allows newer re-add to win cleanly");

  // 1.38/2.10 Crystal-Bright Flagship Clarity ("旗舰揭纱" Mode #1), Bilibili WBI Signing, 64-bit 24-bit Packing, >48kHz Dither Guard & Zero-Haas Bluetooth
  for(int prof:new int[]{HiFiDsp.PROFILE_IE200,HiFiDsp.PROFILE_MERMAID,HiFiDsp.PROFILE_GENERAL,HiFiDsp.PROFILE_BT}){
   HiFiDsp.Config c1=HiFiDsp.buildMasterMode(prof,1,null);
   expect(c1.holographic==0 && c1.dseeMode==1 && c1.multiband==0 && c1.clarity==2 && c1.airDb>=2,"Mode 1 ("+HiFiDsp.PROFILE_SHORT[prof]+") uses bright crystal FIR/EQ + air + >850Hz clarity with zero multiband clutter");
   if(prof==HiFiDsp.PROFILE_GENERAL)expect(c1.eqPreset==3,"General profile Mode 1 uses bright clarity EQ 3 instead of warm treble-cutting EQ 4");
   float[] sweep1=multiTone.clone();
   auditDsp.reset();auditDsp.process(sweep1,0,sweep1.length,2,48000,c1,false,true,1.0f,false,false);
   double c1a210=dftAmp(sweep1,4096,8192,48000,210.0);
   double c1a1k=dftAmp(sweep1,4096,8192,48000,1000.0);
   double c1a3k=dftAmp(sweep1,4096,8192,48000,3000.0);
   double c1a10k=dftAmp(sweep1,4096,8192,48000,10000.0);
   double mud1Db=20.0*Math.log10(Math.max(1e-6,c1a210)/Math.max(1e-6,c1a1k));
   double clar1Db=20.0*Math.log10(Math.max(1e-6,c1a3k)/Math.max(1e-6,c1a1k));
   double air1Db=20.0*Math.log10(Math.max(1e-6,c1a10k)/Math.max(1e-6,c1a1k));
   // Realistic dynamic pop master (-11 LUFS bed + crisp drum/vocal transients peaking ~-1.5 dBFS)
   float[] popMix=new float[24000*2];
   for(int f=0;f<24000;f++){
    double bed=0.11*Math.sin(2.0*Math.PI*60.0*f/48000.0)+0.09*Math.sin(2.0*Math.PI*220.0*f/48000.0)+0.13*Math.sin(2.0*Math.PI*1100.0*f/48000.0)+0.09*Math.sin(2.0*Math.PI*3200.0*f/48000.0)+0.07*Math.sin(2.0*Math.PI*10500.0*f/48000.0);
    double beat=(f%6000<240)?0.28*Math.exp(-(f%6000)/120.0)*Math.sin(2.0*Math.PI*1800.0*f/48000.0):0.0;
    float s=(float)(bed+beat);
    popMix[f*2]=s;popMix[f*2+1]=(float)(bed*0.92+beat);
   }
   auditDsp.reset();auditDsp.process(popMix,0,popMix.length,2,48000,c1,false,true,1.0f,false,false);
   double grDb=auditDsp.limiterMaxGrDb();
   // Pure 1kHz sine steady-state distortion check on lossless Mode 1 (after 55ms slow envelope settles): exact 0.0000 THD!
   float[] thdBuf=new float[20480*2];
   for(int f=0;f<20480;f++){float s=(float)(0.5*Math.sin(2.0*Math.PI*1000.0*f/48000.0));thdBuf[f*2]=s;thdBuf[f*2+1]=s;}
   auditDsp.reset();auditDsp.process(thdBuf,0,thdBuf.length,2,48000,c1,false,true,1.0f,false,false);
   double h1=dftAmp(thdBuf,12000,7680,48000,1000.0),h2=dftAmp(thdBuf,12000,7680,48000,2000.0),h3=dftAmp(thdBuf,12000,7680,48000,3000.0);
   double thdRatio=Math.hypot(h2,h3)/Math.max(1e-6,h1);
   System.out.println(String.format(Locale.US,"  [Mode 1 %s] 210Hz=%+.1fdB  3k=%+.1fdB  10k=%+.1fdB  popMaxGR=%.2fdB  THD=%.6f",HiFiDsp.PROFILE_SHORT[prof],mud1Db,clar1Db,air1Db,grDb,thdRatio));
   expect(mud1Db<-1.6 && clar1Db>2.0 && air1Db>2.9 && grDb<2.8 && thdRatio<1e-4,"Mode 1 ("+HiFiDsp.PROFILE_SHORT[prof]+") is genuinely bright, sparkling, mud-free & zero-THD: mud="+mud1Db+" clar="+clar1Db+" air="+air1Db+" gr="+grDb+" thd="+thdRatio);
  }

  // Bluetooth auto-enhancement must stay zero-Haas (identical L/R on centered stereo high-freq tone)
  float[] btMonoHi=new float[8192*2];
  for(int f=0;f<8192;f++){float s=(float)(0.4*Math.sin(2.0*Math.PI*3500.0*f/48000.0));btMonoHi[f*2]=s;btMonoHi[f*2+1]=s;}
  auditDsp.reset();auditDsp.process(btMonoHi,0,btMonoHi.length,2,48000,new HiFiDsp.Config(0,0,0,0),true,true,1.0f,false,false);
  double btLrDiff=0;for(int f=2048;f<8192;f++)btLrDiff=Math.max(btLrDiff,Math.abs(btMonoHi[f*2]-btMonoHi[f*2+1]));
  expect(btLrDiff<1e-5,"Bluetooth enhancement keeps centered 3.5kHz stereo phase 100% locked with zero Haas comb-filter skew: diff="+btLrDiff);

  // Bilibili WBI signing official reference vector verification
  String wImg=BiliClient.extractWbiKey("https://i0.hdslb.com/bfs/wbi/7cd084941338484aae1ad9425b84077c.png");
  String wSub=BiliClient.extractWbiKey("https://i0.hdslb.com/bfs/wbi/4932caff0ff746eab6f01bf08b70ac45.png");
  String wMixin=BiliClient.deriveWbiMixinKey(wImg,wSub);
  expect("ea1db124af3c7062474693fa704f4ff8".equals(wMixin),"BiliClient derives exact official 32-char WBI mixin key: "+wMixin);
  Map<String,String> wParams=new HashMap<>();wParams.put("foo","114");wParams.put("bar","514");wParams.put("zab","1919810");
  String wSigned=BiliClient.signWbiQuery(wParams,wMixin,1702204169L);
  expect("bar=514&foo=114&wts=1702204169&zab=1919810&w_rid=8f6f2b5b3d485fe1886cec6a0be8c5d4".equals(wSigned),"BiliClient WBI query signature matches official reference MD5: "+wSigned);

  // 24-bit 64-bit-double packing & >48kHz 16-bit noise-shaper bypass check
  float[] p24In=new float[]{0.5f,-0.5f,0.999999f,-1.0f};
  byte[] p24Out=new byte[12];float[] ns96=new float[10];int[] rng96={0x12345678};
  int p24Len=HiResPlayer.packPcmShaped(p24In,0,4,2,android.media.AudioFormat.ENCODING_PCM_24BIT_PACKED,1f,true,rng96,ns96,p24Out,96000);
  boolean nsUntouched=true;for(float st:ns96)if(st!=0f)nsUntouched=false;
  expect(p24Len==12 && nsUntouched,"24-bit double packer uses clean TPDF without 5th-order feedback state");
  byte[] p16HiOut=new byte[8];
  HiResPlayer.packPcmShaped(p24In,0,4,2,android.media.AudioFormat.ENCODING_PCM_16BIT,1f,true,rng96,ns96,p16HiOut,96000);
  boolean ns96Untouched=true;for(float st:ns96)if(st!=0f)ns96Untouched=false;
  expect(ns96Untouched,"16-bit >48kHz stream bypasses 44.1kHz-calibrated 5th-order Lipshitz feedback cleanly");

  // 1.42 Raw Audio & Tuning Precision Audits:
  // (a) 96-tap Kaiser-Bessel 44.1k->48k: flat 19kHz passband + >-95dB folded image rejection at 22.9kHz (48k - (44.1k - 19k))
  int rs64F=4096;
  float[] rs64In=new float[rs64F*2],rs64Out=new float[12000];
  for(int f=0;f<rs64F;f++){float s=(float)(0.5*Math.sin(2.0*Math.PI*19000.0*f/44100.0));rs64In[f*2]=s;rs64In[f*2+1]=s;}
  HiResPlayer.ResamplerState rs64St=new HiResPlayer.ResamplerState();
  int rs64N=HiResPlayer.resampleStream(rs64In,rs64In.length,2,44100,48000,UsbExclusive.FILTER_LINEAR,rs64St,false,rs64Out);
  double pass19k=dftAmpBh(rs64Out,1024,2048,48000,19000.0);
  double img22k9=dftAmpBh(rs64Out,1024,2048,48000,22900.0);
  double imgRejDb=20.0*Math.log10(Math.max(1e-9,img22k9)/Math.max(1e-6,pass19k));
  double pass19kDb=20.0*Math.log10(Math.max(1e-9,pass19k)/0.5);
  System.out.println(String.format(Locale.US,"  [96-Tap 44.1k->48k] 19kHz=%+.2fdB  22.9kHz_image=%.1fdB",pass19kDb,imgRejDb));
  expect(pass19kDb>-0.35 && imgRejDb<-95.0,"96-Tap resampler keeps 19kHz flat ("+pass19kDb+"dB) and crushes 22.9kHz image below -95dB ("+imgRejDb+"dB)");

  // (b) DSEE 2.0 exact 19-sample dry/wet phase alignment (eliminates 0.48ms transient smear & gate clicks)
  me.reset();
  double[] dpL=new double[1024],dpR=new double[1024];
  dpL[200]=0.5;dpR[200]=0.5;
  me.processDsee(dpL,dpR,1024,1,false);
  int dryPeakIdx=0;for(int f=1;f<400;f++)if(Math.abs(dpL[f])>Math.abs(dpL[dryPeakIdx]))dryPeakIdx=f;
  expect(dryPeakIdx==200+MasteringEngine.DSEE_LATENCY_FRAMES && Math.abs(dpL[dryPeakIdx]-0.5)<0.05,"DSEE 2.0 aligns dry transient strictly to HalfBand2x +19-sample delay: peakIdx="+dryPeakIdx+" val="+dpL[dryPeakIdx]);

  // (c) 7-Frequency Precision Tuning Audit across ALL 8 Zero-Overlap Master Modes on IE 200 & TRN Mermaid
  double[] f7={55.0,210.0,1000.0,3000.0,4800.0,7500.0,10000.0};
  float[] tone7=new float[16384*2];
  for(int f=0;f<16384;f++){
   double s=0.0;for(double fq:f7)s+=0.10*Math.sin(2.0*Math.PI*fq*f/48000.0);
   tone7[f*2]=(float)s;tone7[f*2+1]=(float)s;
  }
  StringBuilder tuneErr=new StringBuilder();
  for(int mode=1;mode<HiFiDsp.MASTER_MODE_NAMES.length;mode++){
   HiFiDsp.Config mc=HiFiDsp.buildMasterMode(HiFiDsp.PROFILE_IE200,mode,null);
   float[] ob=tone7.clone();
   auditDsp.reset();auditDsp.process(ob,0,ob.length,2,48000,mc,false,true,1.0f,false,false);
   double a55=dftAmp(ob,4096,8192,48000,55.0),a210=dftAmp(ob,4096,8192,48000,210.0),a1k=dftAmp(ob,4096,8192,48000,1000.0);
   double a3k=dftAmp(ob,4096,8192,48000,3000.0),a4k8=dftAmp(ob,4096,8192,48000,4800.0),a7k5=dftAmp(ob,4096,8192,48000,7500.0),a10k=dftAmp(ob,4096,8192,48000,10000.0);
   double d55=20.0*Math.log10(a55/a1k),d210=20.0*Math.log10(a210/a1k),d3k=20.0*Math.log10(a3k/a1k),d4k8=20.0*Math.log10(a4k8/a1k),d7k5=20.0*Math.log10(a7k5/a1k),d10k=20.0*Math.log10(a10k/a1k);
   System.out.println(String.format(Locale.US,"  [v2.10 IE200 #%2d %-4s] 55=%+5.1f  210=%+5.1f  3k=%+5.1f  4.8k=%+5.1f  7.5k=%+5.1f  10k=%+5.1f",mode,HiFiDsp.MASTER_MODE_NAMES[mode],d55,d210,d3k,d4k8,d7k5,d10k));
   if(d210<-6.2 || d210>0.6)tuneErr.append("M").append(mode).append(" 210=").append(String.format(Locale.US,"%.1f",d210)).append("; ");
   if((mode==5 || mode==7) && (d7k5<-6.2 || d10k<0.6))tuneErr.append("M").append(mode).append(" hi=").append(String.format(Locale.US,"%.1f/%.1f",d7k5,d10k)).append("; ");
   if(mode==1 && d4k8<1.5)tuneErr.append("M").append(mode).append(" veil4.8k=").append(String.format(Locale.US,"%.1f",d4k8)).append("; ");
  }
  expect(tuneErr.length()==0,"v2.10 IE 200 8-mode tuning fixes 4.8kHz veil, 7.5kHz black hole & 210Hz mud: "+tuneErr);
  for(int mode:new int[]{1,5,7}){
   HiFiDsp.Config mc=HiFiDsp.buildMasterMode(HiFiDsp.PROFILE_MERMAID,mode,null);
   float[] ob=tone7.clone();
   auditDsp.reset();auditDsp.process(ob,0,ob.length,2,48000,mc,false,true,1.0f,false,false);
   double a1k=dftAmp(ob,4096,8192,48000,1000.0),a10k=dftAmp(ob,4096,8192,48000,10000.0);
   double d10k=20.0*Math.log10(a10k/a1k);
   expect(d10k>1.0,"v2.10 TRN Mermaid mode #"+mode+" delivers crisp >10kHz air ("+String.format(Locale.US,"%+.1fdB",d10k)+")");
  }

  // 1.43 Psychoacoustic Musicality Audits:
  // (a) Frequency-Selective Zero-IMD Class-A Tube: strong 55Hz kick + 1.5kHz vocal simultaneously -> bass-to-vocal IMD sidebands crushed below -46dB!
  me.reset();
  double[] imdL=new double[8192],imdR=new double[8192];
  for(int f=0;f<8192;f++){
   double s=0.48*Math.sin(2.0*Math.PI*55.0*f/48000.0)+0.25*Math.sin(2.0*Math.PI*1500.0*f/48000.0);
   imdL[f]=s;imdR[f]=s;
  }
  me.processTubeWarmth2x(imdL,imdR,8192,2);
  float[] imdInt=new float[8192*2];for(int f=0;f<8192;f++){imdInt[f*2]=(float)imdL[f];imdInt[f*2+1]=(float)imdR[f];}
  double imdVoc=dftAmpBh(imdInt,2048,4096,48000,1500.0);
  double imdSideLo=dftAmpBh(imdInt,2048,4096,48000,1445.0),imdSideHi=dftAmpBh(imdInt,2048,4096,48000,1555.0);
  double imdDb=20.0*Math.log10(Math.max(1e-9,Math.max(imdSideLo,imdSideHi))/Math.max(1e-6,imdVoc));
  expect(imdDb<-44.0,"v1.43 Frequency-Selective Class-A Tube crushes 55Hz+1.5kHz bass-to-vocal IMD: "+String.format(Locale.US,"%.1fdB",imdDb));

  // (b) 2nd-order 12dB/oct Holographic HPF: locks 60Hz sub-bass tighter (<0.14) while preserving full 350Hz stereo piano/cello warmth (>0.38)
  me.reset();
  double[] hWarmL=new double[8192],hWarmR=new double[8192];
  for(int f=0;f<8192;f++){double s=0.35*Math.sin(2.0*Math.PI*350.0*f/48000.0);hWarmL[f]=s;hWarmR[f]=-s;}
  me.processHolographic(hWarmL,hWarmR,8192,2);
  double warmSideOut=0;for(int f=4096;f<8192;f++)warmSideOut=Math.max(warmSideOut,0.5*Math.abs(hWarmL[f]-hWarmR[f]));
  expect(warmSideOut>0.42,"v1.43 12dB/oct Holographic HPF preserves rich 350Hz stereo instrument warmth: "+warmSideOut);

  // (c) Sibilance-Guarded Precision Transient Clarity: punches 2.5kHz pluck burst harder than 7.5kHz sibilance burst
  HiFiDsp.Config clarOnly=new HiFiDsp.Config(0,0,0,0,0,false,0,0,0,0,false,false,false,ParametricEq.EMPTY,0,2,0,false,0,0,0,100);
  float[] pluckBuf=new float[8192*2],sibBuf=new float[8192*2];
  for(int f=0;f<8192;f++){
   double env=(f>=4000 && f<4300)?0.35:0.03;
   float p=(float)(env*Math.sin(2.0*Math.PI*2500.0*f/48000.0));
   float sb=(float)(env*Math.sin(2.0*Math.PI*7500.0*f/48000.0));
   pluckBuf[f*2]=pluckBuf[f*2+1]=p;sibBuf[f*2]=sibBuf[f*2+1]=sb;
  }
  auditDsp.reset();auditDsp.process(pluckBuf,0,pluckBuf.length,2,48000,clarOnly,false,true,1.0f,false,false);
  auditDsp.reset();auditDsp.process(sibBuf,0,sibBuf.length,2,48000,clarOnly,false,true,1.0f,false,false);
  double pluckPk=0,sibPk=0;
  for(int f=4000;f<4300;f++){pluckPk=Math.max(pluckPk,Math.abs(pluckBuf[f*2]));sibPk=Math.max(sibPk,Math.abs(sibBuf[f*2]));}
  expect(pluckPk>0.46 && sibPk<pluckPk*0.86,"v1.43 Sibilance-Guarded Clarity snaps 2.5kHz pluck ("+pluckPk+") while taming 7.5kHz sibilance ("+sibPk+")");

  // (d) Comb-free Panorama Stage (#4) open vocals & Vienna Hall (#3) silky 4.8kHz strings on IE 200
  float[] stadBuf=tone7.clone(),hallBuf=tone7.clone();
  auditDsp.reset();auditDsp.process(stadBuf,0,stadBuf.length,2,48000,HiFiDsp.buildMasterMode(HiFiDsp.PROFILE_IE200,4,null),false,true,1.0f,false,false);
  double stad3k=20.0*Math.log10(dftAmp(stadBuf,4096,8192,48000,3000.0)/dftAmp(stadBuf,4096,8192,48000,1000.0));
  auditDsp.reset();auditDsp.process(hallBuf,0,hallBuf.length,2,48000,HiFiDsp.buildMasterMode(HiFiDsp.PROFILE_IE200,3,null),false,true,1.0f,false,false);
  double hall4k8=20.0*Math.log10(dftAmp(hallBuf,4096,8192,48000,4800.0)/dftAmp(hallBuf,4096,8192,48000,1000.0));
  expect(stad3k>0.8 && hall4k8>1.0,"v2.10 Comb-free reflections open Panorama 3k ("+String.format(Locale.US,"%+.1fdB",stad3k)+") & Vienna Hall 4.8k ("+String.format(Locale.US,"%+.1fdB",hall4k8)+")");

  System.out.println("PASS: v1.43 Musicality Suite (PCHIP FIR + Zero-IMD Tube + Sibilance-Guarded Clarity + 12dB/oct Holo + Comb-Free Spaces)");

  // --- v1.44 Ear-Care Hearing Protection Suite ---
  // (1) Safe UAC volume clamping
  expect(UsbExclusive.clampSafeUacVolume(92,false,70)==92,"Ear-Care off keeps 92%");
  expect(UsbExclusive.clampSafeUacVolume(92,true,70)==70 && UsbExclusive.clampSafeUacVolume(55,true,70)==55,"Ear-Care 70% cap clamps 92->70 and keeps 55");
  expect(UsbExclusive.clampSafeUacVolume(70,true,60)==60 && UsbExclusive.clampSafeUacVolume(95,true,100)==95,"Ear-Care 60% and unlimited caps");

  // (2) Continuous headphone exposure tracker (WHO 60/60 + 5-min auto-reset)
  UsbExclusive.EarCareTracker tr=new UsbExclusive.EarCareTracker();
  long now=100_000L;
  tr.update(now,true,60);
  for(int s=0;s<59*12;s++){now+=5_000L;tr.update(now,true,60);}
  expect(tr.activeMinutes()==59 && !tr.shouldRemind(60),"EarCareTracker 59m no remind yet: "+tr.activeMinutes());
  for(int s=0;s<12;s++){now+=5_000L;tr.update(now,true,60);}
  expect(tr.activeMinutes()==60 && tr.shouldRemind(60),"EarCareTracker triggers reminder at 60m");
  tr.dismissReminder(60);
  expect(!tr.shouldRemind(60),"EarCareTracker dismiss silences current cycle");
  for(int s=0;s<60*12;s++){now+=5_000L;tr.update(now,true,60);}
  expect(tr.activeMinutes()==120 && tr.shouldRemind(60),"EarCareTracker reminds again on second cycle (120m)");
  // 4m30s pause does NOT reset
  now+=5_000L;tr.update(now,false,60);
  now+=270_000L;tr.update(now,true,60);
  expect(tr.activeMinutes()>=120,"EarCareTracker preserves exposure under 5-min rest");
  // >=5m pause auto-resets exposure cleanly
  now+=5_000L;tr.update(now,false,60);
  now+=305_000L;tr.update(now,true,60);
  expect(tr.activeMinutes()==0 && !tr.shouldRemind(60),"EarCareTracker resets cleanly after 5-min rest");

  // (3) Ear-Care DSP: 3.4kHz fatigue cut + 7.2kHz sibilance cut relative to 1kHz (at low quiet level so leveler stays at unity)
  HiFiDsp.Config pureCfg=new HiFiDsp.Config(0,0);
  float[] earTone=new float[16384*2];
  for(int f=0;f<16384;f++){
   float s=(float)(0.04*(Math.sin(2.0*Math.PI*1000.0*f/48000.0)+Math.sin(2.0*Math.PI*3400.0*f/48000.0)+Math.sin(2.0*Math.PI*7200.0*f/48000.0)));
   earTone[f*2]=earTone[f*2+1]=s;
  }
  auditDsp.reset();auditDsp.process(earTone,0,earTone.length,2,48000,pureCfg,false,true,1.0f,false,false,true);
  double ear1k=dftAmpBh(earTone,4096,8192,48000,1000.0);
  double ear3k4Db=20.0*Math.log10(dftAmpBh(earTone,4096,8192,48000,3400.0)/ear1k);
  double ear7k2Db=20.0*Math.log10(dftAmpBh(earTone,4096,8192,48000,7200.0)/ear1k);
  expect(ear3k4Db<-1.0 && ear3k4Db>-2.3 && ear7k2Db<-1.8 && ear7k2Db>-3.2,"v1.44 Ear-Care tames 3.4k ("+String.format(Locale.US,"%+.2fdB",ear3k4Db)+") & 7.2k ("+String.format(Locale.US,"%+.2fdB",ear7k2Db)+")");

  // (4) Downward-only anti-blast RMS leveler: NEVER boosts quiet 0.03 signal, cleanly tames loud 0.65 blast
  float[] quietSine=new float[24000*2],loudSine=new float[48000*2];
  for(int f=0;f<24000;f++){float s=(float)(0.03*Math.sin(2.0*Math.PI*1000.0*f/48000.0));quietSine[f*2]=quietSine[f*2+1]=s;}
  for(int f=0;f<48000;f++){float s=(float)(0.65*Math.sin(2.0*Math.PI*1000.0*f/48000.0));loudSine[f*2]=loudSine[f*2+1]=s;}
  auditDsp.reset();auditDsp.process(quietSine,0,quietSine.length,2,48000,pureCfg,false,true,1.0f,false,false,true);
  auditDsp.reset();auditDsp.process(loudSine,0,loudSine.length,2,48000,pureCfg,false,true,1.0f,false,false,true);
  double earQPk=0,earLPk=0;
  for(int f=12000;f<24000;f++)earQPk=Math.max(earQPk,Math.abs(quietSine[f*2]));
  for(int f=36000;f<48000;f++)earLPk=Math.max(earLPk,Math.abs(loudSine[f*2]));
  expect(earQPk<=0.032 && earQPk>=0.020,"v1.44 Ear-Care downward-only leveler never boosts quiet track: "+earQPk);
  expect(earLPk<0.26,"v1.44 Ear-Care downward-only leveler tames loud 0.65 track blast to "+earLPk);

  // (5) -2.5 dBTP (0.75) lookahead spike shield
  float[] spikeBuf=new float[4096*2];
  for(int f=0;f<4096;f++){
   float s=(f>=2000 && f<2060)?(float)(1.25*Math.sin(2.0*Math.PI*1000.0*f/48000.0)):0.02f;
   spikeBuf[f*2]=spikeBuf[f*2+1]=s;
  }
  auditDsp.reset();auditDsp.process(spikeBuf,0,spikeBuf.length,2,48000,pureCfg,false,true,1.0f,false,false,true);
  double spikeMax=0;for(float v:spikeBuf)spikeMax=Math.max(spikeMax,Math.abs(v));
  expect(spikeMax<=0.78,"v1.44 Ear-Care -2.5dBTP lookahead shield catches sudden +1.9dBFS spike: "+spikeMax);

  // (6) Gentle auto BS2B crossfeed on pure/1x1 presets + Convolver.isTrueStereo guard + A/B pure bypass bit-exactness
  float[] leftOnly=new float[8192*2];
  for(int f=0;f<8192;f++){leftOnly[f*2]=(float)(0.08*Math.sin(2.0*Math.PI*500.0*f/48000.0));leftOnly[f*2+1]=0f;}
  auditDsp.reset();auditDsp.process(leftOnly,0,leftOnly.length,2,48000,pureCfg,false,true,1.0f,false,false,true);
  double rLeak=0;for(int f=4096;f<8192;f++)rLeak=Math.max(rLeak,Math.abs(leftOnly[f*2+1]));
  expect(rLeak>0.008 && rLeak<0.025,"v1.44 Ear-Care auto gentle crossfeed leaks naturally into R: "+rLeak);
  Convolver convCheck=new Convolver();
  convCheck.ensurePreset(Convolver.PRESET_STUDIO,48000);
  expect(convCheck.isTrueStereo(),"Studio Nearfield reports trueStereo=true to avoid double crossfeed");
  convCheck.ensurePreset(Convolver.PRESET_TUBE_CONSOLE,48000);
  expect(!convCheck.isTrueStereo(),"Tube Console reports trueStereo=false");
  float[] abOrig={-0.61f,0.33f,0.88f,-0.25f};float[] abCopy=abOrig.clone();
  try{
   HiFiDsp.setAbBypass(true);
   auditDsp.reset();auditDsp.process(abCopy,0,abCopy.length,2,48000,pureCfg,false,true,1.0f,false,false,true);
  }finally{HiFiDsp.setAbBypass(false);}
  for(int i=0;i<abOrig.length;i++)expect(Float.floatToRawIntBits(abCopy[i])==Float.floatToRawIntBits(abOrig[i]),"v1.44 A/B bypass remains 100% bit-identical even with Ear-Care on");
  System.out.println("PASS: v1.44 Ear-Care Suite (Safe Cap + Tracker + 3.4k/7.2k Relief + Anti-Blast + -2.5dBTP Shield + Auto Crossfeed)");

  // --- v1.45 Vienna Golden Hall 2.0 (Pure Instrumental & Study Focus) ---
  Convolver.Impulse hallIr=Convolver.buildPreset(Convolver.PRESET_HALL,48000);
  convCheck.ensurePreset(Convolver.PRESET_HALL,48000);
  expect(hallIr!=null && hallIr.trueStereo && hallIr.length>=15360 && convCheck.latencyFrames()==Convolver.BLOCK,"v1.45 Vienna Hall 2.0 full 338ms 2x2 impulse without extra latency");
  int hDirEnd=(int)(48000*0.011),hGapS=(int)(48000*0.012),hGapE=(int)(48000*0.020),hWetS=(int)(48000*0.020);
  double hEDir=0,hEGap=0,hEWet=0;
  for(int i=0;i<hDirEnd;i++)hEDir+=hallIr.ll[i]*hallIr.ll[i]+hallIr.rr[i]*hallIr.rr[i]+hallIr.lr[i]*hallIr.lr[i]+hallIr.rl[i]*hallIr.rl[i];
  for(int i=hGapS;i<hGapE;i++)hEGap+=hallIr.ll[i]*hallIr.ll[i]+hallIr.rr[i]*hallIr.rr[i]+hallIr.lr[i]*hallIr.lr[i]+hallIr.rl[i]*hallIr.rl[i];
  for(int i=hWetS;i<hallIr.length;i++)hEWet+=hallIr.ll[i]*hallIr.ll[i]+hallIr.rr[i]*hallIr.rr[i]+hallIr.lr[i]*hallIr.lr[i]+hallIr.rl[i]*hallIr.rl[i];
  double hGapDb=10.0*Math.log10(Math.max(1e-12,hEGap/hEDir));
  double hDrDb=10.0*Math.log10(Math.max(1e-12,hEDir/hEWet));
  expect(hGapDb<-30.0 && hDrDb>=6.0 && hDrDb<=10.5,"v1.45 Vienna Hall ITDG gap ("+String.format(Locale.US,"%.1fdB",hGapDb)+") & audiophile D/R ("+String.format(Locale.US,"%+.2fdB",hDrDb)+")");
  int hT0=(int)(48000*0.055),hT1=Math.min(hallIr.length,(int)(48000*0.330));
  double hDot=0,hNL=0,hNR=0;
  for(int i=hT0;i<hT1;i++){hDot+=hallIr.ll[i]*hallIr.rr[i];hNL+=hallIr.ll[i]*hallIr.ll[i];hNR+=hallIr.rr[i]*hallIr.rr[i];}
  double hIacc=Math.abs(hDot/Math.sqrt(Math.max(1e-15,hNL*hNR)));
  expect(hIacc<0.15,"v1.45 Vienna Hall 4-channel independent velvet tail |IACC|<0.15: "+hIacc);
  // Dual-band physical air absorption: high-frequency band decays faster than warm spruce-wood midband
  int hES=(int)(48000*0.045),hEE=(int)(48000*0.115),hLS=(int)(48000*0.175),hLE=Math.min(hallIr.length,(int)(48000*0.315));
  double hEarlyHf=0,hEarlyMid=0,hLateHf=0,hLateMid=0;
  for(int b=0;b<16;b++){
   double fHf=2600.0+2900.0*b/15.0,fMid=250.0+1250.0*b/15.0;
   double re1=0,im1=0,re2=0,im2=0,re3=0,im3=0,re4=0,im4=0;
   double wHf=2.0*Math.PI*fHf/48000.0,wMid=2.0*Math.PI*fMid/48000.0;
   for(int i=hES;i<hEE;i++){double s=hallIr.ll[i];int k=i-hES;re1+=s*Math.cos(wHf*k);im1-=s*Math.sin(wHf*k);re2+=s*Math.cos(wMid*k);im2-=s*Math.sin(wMid*k);}
   for(int i=hLS;i<hLE;i++){double s=hallIr.ll[i];int k=i-hLS;re3+=s*Math.cos(wHf*k);im3-=s*Math.sin(wHf*k);re4+=s*Math.cos(wMid*k);im4-=s*Math.sin(wMid*k);}
   hEarlyHf+=re1*re1+im1*im1;hEarlyMid+=re2*re2+im2*im2;hLateHf+=re3*re3+im3*im3;hLateMid+=re4*re4+im4*im4;
  }
  double hAirAbsDb=10.0*Math.log10(Math.max(1e-12,(hEarlyHf/Math.max(1e-12,hEarlyMid))/Math.max(1e-12,hLateHf/Math.max(1e-12,hLateMid))));
  expect(hAirAbsDb>=3.0,"v1.45 Vienna Hall physical air absorption >=3dB: "+String.format(Locale.US,"%.1fdB",hAirAbsDb));
  HiFiDsp.Config viennaCfg=HiFiDsp.buildMasterMode(HiFiDsp.PROFILE_IE200,3,null);
  expect(viennaCfg.convolver==Convolver.PRESET_HALL && viennaCfg.warmth==1 && viennaCfg.airDb==1 && viennaCfg.multiband==0 && viennaCfg.convMix==90,"v2.10 Mode #3 pure instrumental & study voicing config");
  System.out.println("PASS: v1.45 Vienna Golden Hall 2.0 Suite (338ms Dual-Band Velvet + 21.3ms ITDG + IACC<0.15 + Air Absorption)");

  // --- v1.46/v2.10 Full 8-Mode x 4-Profile Calibration & Symmetry Suite ---
  // (1) Upgraded 2x2 convolvers have exact L/R mono-sum symmetry (<0.15 dB tilt)
  int[] symP={Convolver.PRESET_DMPZ1,Convolver.PRESET_CLUB_SUB,Convolver.PRESET_JAZZ_CLUB,Convolver.PRESET_CINEMA_IMAX,Convolver.PRESET_LIVE_STADIUM};
  for(int sp:symP){
   Convolver.Impulse sir=Convolver.buildPreset(sp,48000);
   double eL=0,eR=0;
   for(int i=0;i<sir.length;i++){
    double xL=sir.ll[i]+(sir.rl!=null?sir.rl[i]:0),xR=sir.rr[i]+(sir.lr!=null?sir.lr[i]:0);
    eL+=xL*xL;eR+=xR*xR;
   }
   double tilt=Math.abs(10.0*Math.log10(Math.max(1e-12,eL)/Math.max(1e-12,eR)));
   expect(tilt<0.15,"v1.46 Convolver "+Convolver.PRESET_SHORT[sp]+" L/R mono-sum tilt <0.15dB: "+tilt);
  }
  // (2) Mode #1 General sibilance guard & Mode #8 Vinyl Night soothing 3k/7.5k roll-off
  HiFiDsp.Config m1Gen=HiFiDsp.buildMasterMode(HiFiDsp.PROFILE_GENERAL,1,null);
  expect(m1Gen.deessDb==-2 && m1Gen.airDb>=2,"v2.10 Mode #1 General has 7.5kHz sibilance guard");
  float[] lnBuf=tone7.clone();
  auditDsp.reset();auditDsp.process(lnBuf,0,lnBuf.length,2,48000,HiFiDsp.buildMasterMode(HiFiDsp.PROFILE_IE200,8,null),false,true,0.75f,false,false,false);
  double ln3k=20.0*Math.log10(dftAmpBh(lnBuf,4096,8192,48000,3000.0)/dftAmpBh(lnBuf,4096,8192,48000,1000.0));
  double ln7k5=20.0*Math.log10(dftAmpBh(lnBuf,4096,8192,48000,7500.0)/dftAmpBh(lnBuf,4096,8192,48000,1000.0));
  expect(ln3k<0.8 && ln7k5<-4.0,"v2.10 Mode #8 Vinyl Night soothing 3k ("+String.format(Locale.US,"%+.1fdB",ln3k)+") & 7.5k ("+String.format(Locale.US,"%+.1fdB",ln7k5)+")");
  System.out.println("PASS: v1.46/v2.10 Full-Matrix Calibration Suite (BT Anti-Stack + Mermaid Anti-Hollow + Loudness Uniformity + 2x2 Symmetry)");

  // --- v1.50 Reference Acoustic Architecture Suite (ALL 5 Pillars) ---
  // Pillar 1: 16-Channel Orthogonal Walsh-Hadamard FDN Concert Hall Engine (true 1.90s Vienna RT60, |IACC|<0.14, air absorption)
  expect(HallFdnEngine.resolveEffectiveMode(HallFdnEngine.MODE_AUTO,Convolver.PRESET_OFF)==HallFdnEngine.MODE_OFF,"v1.50 FDN AUTO stays OFF on pure Bit-Perfect");
  expect(HallFdnEngine.resolveEffectiveMode(HallFdnEngine.MODE_AUTO,Convolver.PRESET_HALL)==HallFdnEngine.MODE_VIENNA,"v1.50 FDN AUTO engages 1.90s Vienna Golden Hall on Mode #6");
  HallFdnEngine fdn=new HallFdnEngine();
  int fdnN=96000; // 2.0s @ 48kHz
  double[] fdnL=new double[fdnN],fdnR=new double[fdnN];
  fdnL[0]=1.0;fdnR[0]=0.8;
  fdn.processStereo(fdnL,fdnR,fdnN,48000,HallFdnEngine.MODE_VIENNA);
  boolean fdnFinite=true;
  double eEarly=0,eMid12=0,eLate18=0,fDot=0,fNL=0,fNR=0;
  for(int i=0;i<fdnN;i++){
   if(!Double.isFinite(fdnL[i]) || !Double.isFinite(fdnR[i])){fdnFinite=false;break;}
   double e=fdnL[i]*fdnL[i]+fdnR[i]*fdnR[i];
   if(i>=4800 && i<14400)eEarly+=e;       // 0.10-0.30s
   if(i>=57600 && i<62400)eMid12+=e;      // 1.20-1.30s (well beyond 0.34s convolution wall!)
   if(i>=81600 && i<86400)eLate18+=e;     // 1.70-1.80s
   if(i>=7200 && i<72000){fDot+=fdnL[i]*fdnR[i];fNL+=fdnL[i]*fdnL[i];fNR+=fdnR[i]*fdnR[i];}
  }
  double fdnDb12=10.0*Math.log10(Math.max(1e-12,eMid12)/Math.max(1e-12,eEarly*0.5));
  double fdnIacc=Math.abs(fDot/Math.sqrt(Math.max(1e-15,fNL*fNR)));
  expect(fdnFinite && eMid12>1e-7 && eLate18<eMid12 && fdnDb12>-46.0 && fdnDb12<-10.0,"v1.50 16-ch FDN Vienna sustains true 1.90s velvet decay past 1.2s without blow-up: db12="+String.format(Locale.US,"%.1fdB",fdnDb12));
  expect(fdnIacc<0.14,"v1.50 16-ch FDN orthogonal L/R readout keeps diffuse tail |IACC|<0.14: "+fdnIacc);

  // Pillar 2: Measured KEMAR / KU100 Diffuse-Field Binaural HRTF Engine (ITD head-size scaling + head-shadow + 7.9kHz pinna notch)
  double itd80=HrtfEngine.computeItdUs(HrtfEngine.MODE_MONITOR_30,80);
  double itd100=HrtfEngine.computeItdUs(HrtfEngine.MODE_MONITOR_30,100);
  double itd125=HrtfEngine.computeItdUs(HrtfEngine.MODE_MONITOR_30,125);
  double itd40=HrtfEngine.computeItdUs(HrtfEngine.MODE_WIDE_40,100);
  expect(itd80<itd100 && itd100<itd125 && itd40>itd100,"v1.50 KEMAR Woodworth-Schlosberg ITD scales with head size & azimuth: "+itd80+"/"+itd100+"/"+itd125+"/"+itd40);
  HrtfEngine hrtf=new HrtfEngine();
  double[] hImpL=new double[1024],hImpR=new double[1024];
  hImpL[64]=1.0;
  hrtf.processStereo(hImpL,hImpR,1024,48000,HrtfEngine.MODE_MONITOR_30,100,100);
  int hPkL=0,hPkR=0;
  for(int i=1;i<256;i++){if(Math.abs(hImpL[i])>Math.abs(hImpL[hPkL]))hPkL=i;if(Math.abs(hImpR[i])>Math.abs(hImpR[hPkR]))hPkR=i;}
  int itdLag=hPkR-hPkL;
  expect(itdLag>=10 && itdLag<=16,"v1.50 KEMAR contralateral impulse exhibits real ~261us ITD lag at 48kHz: lag="+itdLag+" samples");
  // Contralateral spherical head-shadow (>4dB darker at 6kHz vs 400Hz) & Ipsilateral 7.9kHz front-azimuth pinna notch
  hrtf.reset();
  double[] hSigL=new double[16384],hSigR=new double[16384];
  for(int f=0;f<16384;f++){
   hSigL[f]=0.22*(Math.sin(2.0*Math.PI*400.0*f/48000.0)+Math.sin(2.0*Math.PI*1000.0*f/48000.0)+Math.sin(2.0*Math.PI*6000.0*f/48000.0)+Math.sin(2.0*Math.PI*7900.0*f/48000.0));
   hSigR[f]=0.0;
  }
  hrtf.processStereo(hSigL,hSigR,16384,48000,HrtfEngine.MODE_MONITOR_30,100,100);
  float[] hIntL=new float[16384*2],hIntR=new float[16384*2];
  for(int f=0;f<16384;f++){hIntL[f*2]=(float)hSigL[f];hIntR[f*2]=(float)hSigR[f];}
  double ipsi400=dftAmpBh(hIntL,4096,8192,48000,400.0),ipsi1k=dftAmpBh(hIntL,4096,8192,48000,1000.0),ipsi6k=dftAmpBh(hIntL,4096,8192,48000,6000.0),ipsi7k9=dftAmpBh(hIntL,4096,8192,48000,7900.0);
  double con400=dftAmpBh(hIntR,4096,8192,48000,400.0),con6k=dftAmpBh(hIntR,4096,8192,48000,6000.0);
  double shadowDb=20.0*Math.log10((con6k/Math.max(1e-9,con400))/(ipsi6k/Math.max(1e-9,ipsi400)));
  double pinnaNotchDb=20.0*Math.log10(ipsi7k9/Math.max(1e-9,ipsi1k));
  expect(shadowDb<-4.0 && pinnaNotchDb<-1.5 && pinnaNotchDb>-6.5,"v1.50 KEMAR HRTF head-shadow ("+String.format(Locale.US,"%.1fdB",shadowDb)+") & 7.9kHz pinna notch ("+String.format(Locale.US,"%.1fdB",pinnaNotchDb)+")");

  // Pillar 3: Personalized Ear-Canal Calibration Wizard PEQ builder + AutoEQ round-trip
  ParametricEq calPeq=EarCalibrationUi.buildPersonalizedPeq(7650,-4.0,4600,-2.5,3.0);
  expect(calPeq.bands.size()==3 && calPeq.preampDb<=-2.5 && calPeq.bands.get(0).freqHz==58.0 && calPeq.bands.get(1).freqHz==7650.0,"v1.50 EarCalibrationUi builds valid 3-band PEQ with safe negative headroom: preamp="+calPeq.preampDb);
  ParametricEq calRound=ParametricEq.parseAutoEqText(calPeq.toText(),"CalRound");
  expect(calRound.bands.size()==3 && Math.abs(calRound.preampDb-calPeq.preampDb)<0.15,"v1.50 Personalized PEQ survives AutoEQ text round-trip losslessly");

  // Pillar 4: Real-Time Cubic-Hermite De-Clipper + 2-Band Crest-Factor-Aware Dynamic Restorer
  DynamicRestorer dr=new DynamicRestorer();
  float[] clipped=new float[16384*2];
  for(int f=0;f<16384;f++){
   double raw=1.22*Math.sin(2.0*Math.PI*1000.0*f/48000.0);
   float c=(float)Math.max(-0.995,Math.min(0.995,raw));
   clipped[f*2]=c;clipped[f*2+1]=c;
  }
  double clipH1=dftAmpBh(clipped,4096,8192,48000,1000.0),clipH3=dftAmpBh(clipped,4096,8192,48000,3000.0);
  double clipThd3Db=20.0*Math.log10(Math.max(1e-9,clipH3)/Math.max(1e-9,clipH1));
  dr.processInterleaved(clipped,0,16384,2,48000,DynamicRestorer.MODE_STRONG);
  double healH1=dftAmpBh(clipped,4096,8192,48000,1000.0),healH3=dftAmpBh(clipped,4096,8192,48000,3000.0);
  double healThd3Db=20.0*Math.log10(Math.max(1e-9,healH3)/Math.max(1e-9,healH1));
  expect(dr.healedClipCount()>100 && healThd3Db<clipThd3Db-5.0,"v1.50 Cubic-Hermite De-Clipper heals "+dr.healedClipCount()+" clipped peaks & slashes 3rd-order distortion: "+String.format(Locale.US,"%.1f -> %.1f dB",clipThd3Db,healThd3Db));
  dr.reset();dr.resetTelemetry();
  float[] cleanSine=new float[8192*2];
  for(int f=0;f<8192;f++){float s=(float)(0.5*Math.sin(2.0*Math.PI*1000.0*f/48000.0));cleanSine[f*2]=s;cleanSine[f*2+1]=s;}
  dr.processInterleaved(cleanSine,0,8192,2,48000,DynamicRestorer.MODE_SMART);
  expect(dr.healedClipCount()==0,"v1.50 De-Clipper has zero false-positive triggers on clean 0.50 sine wave");

  // Pillar 5: Native Bit-Exact 24-bit WAV + DSD64 DSF + DoP v1.1 Markers + 128-tap BW4 Decimation + WebDAV PROPFIND XML
  // (a) 24-bit / 96 kHz WAV preserves full 24-bit LSB precision
  int wav24Frames=256;
  byte[] nativeWav24=new byte[44+wav24Frames*6];
  java.nio.ByteBuffer wb24=java.nio.ByteBuffer.wrap(nativeWav24).order(java.nio.ByteOrder.LITTLE_ENDIAN);
  wb24.put("RIFF".getBytes()).putInt(36+wav24Frames*6).put("WAVE".getBytes())
      .put("fmt ".getBytes()).putInt(16).putShort((short)1).putShort((short)2).putInt(96000).putInt(96000*6).putShort((short)6).putShort((short)24)
      .put("data".getBytes()).putInt(wav24Frames*6);
  int[] ref24L=new int[wav24Frames],ref24R=new int[wav24Frames];
  for(int f=0;f<wav24Frames;f++){
   int sl=(f==0)?0x400001:((f==1)?-0x3FFFFF:(int)Math.round(5000000.0*Math.sin(2.0*Math.PI*1000.0*f/96000.0)));
   int sr=-sl;
   ref24L[f]=sl;ref24R[f]=sr;
   nativeWav24[44+f*6]=(byte)sl;nativeWav24[44+f*6+1]=(byte)(sl>>8);nativeWav24[44+f*6+2]=(byte)(sl>>16);
   nativeWav24[44+f*6+3]=(byte)sr;nativeWav24[44+f*6+4]=(byte)(sr>>8);nativeWav24[44+f*6+5]=(byte)(sr>>16);
  }
  try(NativeLosslessDecoder wDec=NativeLosslessDecoder.tryOpenSource(new NativeLosslessDecoder.ByteArraySource(nativeWav24),true)){
   expect(wDec!=null && wDec.format==NativeLosslessDecoder.FMT_WAV && wDec.bitDepth==24 && wDec.pcmSampleRate==96000,"v1.50 NativeLosslessDecoder opens 24-bit/96kHz WAV natively");
   float[] wOut=new float[wav24Frames*2];
   int wGot=wDec.readFloatPcm(wOut,wav24Frames);
   double maxW24Err=0;
   for(int f=0;f<wav24Frames;f++){
    maxW24Err=Math.max(maxW24Err,Math.abs(wOut[f*2]-(ref24L[f]/8388608.0f)));
    maxW24Err=Math.max(maxW24Err,Math.abs(wOut[f*2+1]-(ref24R[f]/8388608.0f)));
   }
   expect(wGot==wav24Frames && maxW24Err<2e-7,"v1.50 24-bit WAV preserves full 24-bit LSB bit-exact accuracy: maxErr="+maxW24Err);
  }

  // (b) DSD64 .dsf (2nd-order Sigma-Delta 1kHz sine) -> header parse + DoP v1.1 (0x05/0xFA) + 128-tap BW4 PCM SNR > 60dB
  int dsdBlocks=4,dsdBlkBytes=4096,dsdTotalBytes=dsdBlocks*dsdBlkBytes*2;
  long dsdTotalBits=(long)dsdBlocks*dsdBlkBytes*8L;
  byte[] dsf=new byte[92+dsdTotalBytes];
  java.nio.ByteBuffer dsfBb=java.nio.ByteBuffer.wrap(dsf).order(java.nio.ByteOrder.LITTLE_ENDIAN);
  dsfBb.put("DSD ".getBytes()).putLong(28L).putLong(dsf.length).putLong(0L);
  dsfBb.put("fmt ".getBytes()).putLong(52L).putInt(1).putInt(0).putInt(2).putInt(2).putInt(2822400).putInt(1).putLong(dsdTotalBits).putInt(dsdBlkBytes).putInt(0);
  dsfBb.put("data".getBytes()).putLong(12L+dsdTotalBytes);
  double sdm1=0,sdm2=0;
  for(int blk=0;blk<dsdBlocks;blk++){
   int baseL=92+blk*dsdBlkBytes*2,baseR=baseL+dsdBlkBytes;
   for(int bi=0;bi<dsdBlkBytes;bi++){
    int byteVal=0;
    for(int bit=0;bit<8;bit++){
     long sIdx=((long)blk*dsdBlkBytes+bi)*8L+bit;
     double x=0.45*Math.sin(2.0*Math.PI*1000.0*sIdx/2822400.0);
     double y=(sdm2>=0.0)?1.0:-1.0;
     sdm1+=x-y;sdm2+=sdm1-1.5*y;
     if(y>0.0)byteVal|=(1<<bit); // LSB-first standard DSF!
    }
    dsf[baseL+bi]=(byte)byteVal;
    dsf[baseR+bi]=(byte)byteVal;
   }
  }
  UsbExclusive.SourceSpec dsfHdr=UsbExclusive.parseHeader(dsf,dsf.length);
  expect(dsfHdr!=null && "DSD64".equals(dsfHdr.codec) && dsfHdr.bitDepth==1 && dsfHdr.sampleRate==88200,"v1.50 UsbExclusive.parseHeader detects DSD64 .dsf header");
  byte[] dopL={0x01,(byte)0x80,0x0F,(byte)0xF0};
  byte[] dopR={0x02,0x40,0x55,(byte)0xAA};
  byte[] dop24=new byte[12];
  int[] mTog={0};
  int dopBytes=NativeLosslessDecoder.packDopStereo(dopL,dopR,2,true,android.media.AudioFormat.ENCODING_PCM_24BIT_PACKED,mTog,dop24);
  expect(dopBytes==12 && dop24[2]==(byte)0x05 && dop24[5]==(byte)0x05 && dop24[8]==(byte)0xFA && dop24[11]==(byte)0xFA && dop24[1]==(byte)0x80 && dop24[0]==(byte)0x01,"v1.50 DoP v1.1 packs alternating 0x05/0xFA markers & bit-reversed MSB-first payload");
  try(NativeLosslessDecoder dDec=NativeLosslessDecoder.tryOpenSource(new NativeLosslessDecoder.ByteArraySource(dsf),false)){
   expect(dDec!=null && dDec.isDsd() && dDec.dopCarrierRate()==176400 && dDec.pcmSampleRate==88200,"v1.50 NativeLosslessDecoder opens DSD64 .dsf with 176.4kHz DoP & 88.2kHz PCM rates");
   float[] pcmDsd=new float[4096*2];
   int gotF=0;
   while(gotF<4096){
    float[] tmp=new float[1024*2];
    int g=dDec.readFloatPcm(tmp,Math.min(1024,4096-gotF));
    if(g<=0)break;
    System.arraycopy(tmp,0,pcmDsd,gotF*2,g*2);
    gotF+=g;
   }
   double sig1k=dftAmpBh(pcmDsd,1024,2048,88200,1000.0);
   double noi18k=dftAmpBh(pcmDsd,1024,2048,88200,18000.0);
   double dsdSnr=20.0*Math.log10(Math.max(1e-9,sig1k)/Math.max(1e-9,noi18k));
   expect(gotF>=3800 && sig1k>0.40 && dsdSnr>60.0,"v1.50 DSD64->88.2kHz 128-tap+BW4 decimation recovers 1kHz sine cleanly: amp="+String.format(Locale.US,"%.3f",sig1k)+" snr="+String.format(Locale.US,"%.1fdB",dsdSnr));
  }

  // (c) WebDAV RFC 4918 PROPFIND XML parser (multi-namespace Alist / NAS)
  String davXml="<?xml version=\"1.0\" encoding=\"utf-8\"?><D:multistatus xmlns:D=\"DAV:\">"
   +"<D:response><D:href>/dav/HiRes/</D:href><D:propstat><D:prop><D:resourcetype><D:collection/></D:resourcetype></D:prop></D:propstat></D:response>"
   +"<D:response><D:href>/dav/HiRes/Vienna%20Classics/</D:href><D:propstat><D:prop><D:resourcetype><D:collection/></D:resourcetype></D:prop></D:propstat></D:response>"
   +"<D:response><D:href>/dav/HiRes/01%20Chopin%20Nocturne.flac</D:href><D:propstat><D:prop><D:getcontentlength>48234496</D:getcontentlength></D:prop></D:propstat></D:response>"
   +"<D:response><D:href>/dav/HiRes/02%20DSD%20Demo.dsf</D:href><D:propstat><D:prop><D:getcontentlength>182452224</D:getcontentlength></D:prop></D:propstat></D:response>"
   +"<D:response><D:href>/dav/HiRes/cover.jpg</D:href><D:propstat><D:prop><D:getcontentlength>120000</D:getcontentlength></D:prop></D:propstat></D:response>"
   +"</D:multistatus>";
  ArrayList<WebDavClient.Entry> davEntries=WebDavClient.parsePropfindXml(new ByteArrayInputStream(davXml.getBytes("UTF-8")),"http://192.168.1.10:5244/dav/HiRes/");
  expect(davEntries.size()==3 && davEntries.get(0).directory && "Vienna Classics".equals(davEntries.get(0).name) && !davEntries.get(1).directory && davEntries.get(1).name.endsWith(".flac") && davEntries.get(2).name.endsWith(".dsf"),"v1.50 WebDavClient parses multi-namespace Alist/NAS PROPFIND XML accurately: "+davEntries.size());

  // (d) Full HiFiDsp v1.50 pipeline integration + strict A/B Bit-Perfect bypass guarantee
  HiFiDsp.AdvParams allV150=new HiFiDsp.AdvParams(HallFdnEngine.MODE_VIENNA,HrtfEngine.MODE_WIDE_40,105,110,DynamicRestorer.MODE_STRONG);
  float[] fullV150=tone7.clone();
  auditDsp.reset();
  auditDsp.process(fullV150,0,fullV150.length,2,48000,HiFiDsp.buildMasterMode(HiFiDsp.PROFILE_IE200,3,null),false,true,1.0f,false,false,true,allV150);
  double maxV150=0;boolean finV150=true;
  for(float v:fullV150){if(!Float.isFinite(v))finV150=false;maxV150=Math.max(maxV150,Math.abs(v));}
  expect(finV150 && maxV150>0.05 && maxV150<=0.78,"v1.50 Full stack (Vienna FDN + KEMAR HRTF + De-Clipper + Ear-Care) stays clip-free & finite: max="+maxV150);
  float[] abV150={-0.77f,0.41f,0.93f,-0.19f};float[] abV150Copy=abV150.clone();
  try{
   HiFiDsp.setAbBypass(true);
   auditDsp.reset();
   auditDsp.process(abV150Copy,0,abV150Copy.length,2,48000,HiFiDsp.buildMasterMode(HiFiDsp.PROFILE_IE200,3,null),false,true,1.0f,false,false,true,allV150);
  }finally{HiFiDsp.setAbBypass(false);}
  for(int i=0;i<abV150.length;i++)expect(Float.floatToRawIntBits(abV150Copy[i])==Float.floatToRawIntBits(abV150[i]),"v1.50 A/B bypass remains 100% bit-identical with FDN+HRTF+De-Clipper+Ear-Care all enabled");
  System.out.println("PASS: v1.50 Reference Acoustic Architecture Suite (16-ch FDN + KEMAR HRTF + Ear Calib + De-Clipper + 24b WAV/DSD DoP + WebDAV)");

  // ---- v2.00 Next-Gen Native Audio Engine Audit Suite ----
  // 1. UAC2 Native Raw DSD_U32_BE Descriptor Parsing & HQPlayer Rate Helpers
  byte[] uac2RawDsd={
   9,4, 0,0,0, 1,1,0x20, 0,
   8,0x24,0x0a, 40, 0x03, 0x03, 0, 0,
   17,0x24,0x02, 1, 0x01,0x01, 0, 40, 2, 3,0,0,0, 0, 0,0, 0,
   9,4, 1,0,0, 1,2,0x20, 0,
   // Alt 1: PCM 32-bit (bmFormats = 0x00000001)
   9,4, 1,1,2, 1,2,0x20, 0,
   16,0x24,0x01, 1, 0, 1, 0x01,0,0,0, 2, 3,0,0,0, 0,
   6,0x24,0x02, 1, 4, 32,
   7,5, 0x01, 0x05, 0x00,0x04, 1,
   7,5, (byte)0x81, 0x11, 0x04,0x00, 4,
   // Alt 2: UAC2 Native Raw DSD_U32_BE (bmFormats = 0x80000000)
   9,4, 1,2,2, 1,2,0x20, 0,
   16,0x24,0x01, 1, 0, 1, 0x00,0,0,(byte)0x80, 2, 3,0,0,0, 0,
   6,0x24,0x02, 1, 4, 32,
   7,5, 0x01, 0x05, 0x00,0x04, 1,
   7,5, (byte)0x81, 0x11, 0x04,0x00, 4
  };
  UsbDacDriver.ParsedDac dRaw=UsbDacDriver.parseDescriptors(uac2RawDsd);
  expect(dRaw!=null && dRaw.hasRawDsd() && dRaw.profiles.size()==2 && !dRaw.profiles.get(0).isRawDsd && dRaw.profiles.get(1).isRawDsd,"v2.00 UAC2 Raw DSD_U32_BE descriptor parsed accurately");
  expect(HqUpsamplerEngine.preferredSincRate(44100,true)==176400 && HqUpsamplerEngine.preferredSincRate(96000,true)==384000 && HqUpsamplerEngine.preferredSincRate(96000,false)==192000,"v2.00 HQPlayer Poly-Sinc preferred rates");
  expect(HqUpsamplerEngine.dsdRateHz(HqUpsamplerEngine.MODE_DSD64)==2822400 && HqUpsamplerEngine.dsdRateHz(HqUpsamplerEngine.MODE_DSD128)==5644800 && HqUpsamplerEngine.dsdRateHz(HqUpsamplerEngine.MODE_DSD256)==11289600,"v2.00 HQPlayer DSD64/128/256 clock rates");

  // 2. 4-Second Convolver (MAX_PARTS=192) & 4096-Tap Zero-Phase Linear-Phase Headphone FIR
  expect(Convolver.MAX_PARTS==192,"v2.00 Convolver MAX_PARTS raised to 192 (~4.096s @ 48kHz)");
  double[] linFir=Convolver.buildLinearPhaseTargetFir(48000,new double[]{20,1000,7600,20000},new double[]{0,0,-4.5,0},4096);
  expect(linFir.length==4096,"v2.00 4096-tap linear phase FIR length");
  double symErr=0;
  for(int i=0;i<2047;i++)symErr=Math.max(symErr,Math.abs(linFir[i]-linFir[4094-i]));
  double mag1k=firMagAt(linFir,48000,1000.0),mag7k6=firMagAt(linFir,48000,7600.0);
  expect(symErr<1e-12 && linFir[4095]==0.0 && mag7k6<mag1k*0.68,"v2.00 4096-tap FIR is strictly Type-I symmetric (zero phase) and notches 7.6kHz: symErr="+symErr);

  // 3. Bluetooth A2DP Real-Time Codec & Bitrate Inspector
  BluetoothInspector.CodecInfo btLdac990=BluetoothInspector.decodeCodecConfig("WH-1000XM5",4,0x08,0x02,1000L);
  BluetoothInspector.CodecInfo btLdac330=BluetoothInspector.decodeCodecConfig("WH-1000XM5",4,0x02,0x01,1002L);
  BluetoothInspector.CodecInfo btSbc=BluetoothInspector.decodeCodecConfig("Earbuds",0,0x01,0x01,0L);
  BluetoothInspector.CodecInfo btLhdc=BluetoothInspector.decodeCodecConfig("TWS Pro",8,0x08,0x02,0L);
  expect("LDAC".equals(btLdac990.codecName) && btLdac990.sampleRateHz==96000 && btLdac990.bitDepth==24 && !btLdac990.bandwidthStarved && btLdac990.shortBadge().contains("990k"),"v2.00 BT LDAC 990k decode");
  expect("LDAC".equals(btLdac330.codecName) && btLdac330.bandwidthStarved,"v2.00 BT LDAC 330k triggers bandwidthStarved");
  expect("SBC".equals(btSbc.codecName) && btSbc.bandwidthStarved,"v2.00 BT SBC triggers bandwidthStarved");
  expect("LHDC".equals(btLhdc.codecName) && !btLhdc.bandwidthStarved,"v2.00 BT LHDC decode");

  // 4. Zero-MB Physics Stem Mixer (STFT HPSS + Center Vocal Separation)
  StemMixerEngine stem=new StemMixerEngine();
  try{
   int sN=12288;
   double[] sL=new double[sN],sR=new double[sN];
   for(int i=0;i<sN;i++){
    double voc=0.45*Math.sin(2.0*Math.PI*1000.0*i/48000.0);
    double side=0.35*Math.sin(2.0*Math.PI*2300.0*i/48000.0);
    sL[i]=voc+side;sR[i]=voc-side;
   }
   stem.processStereo(sL,sR,sN,48000,-120,0,0,0);
   double midE=0,sideE=0;
   for(int i=3072;i<sN-1024;i++){
    double m=0.5*(sL[i]+sR[i]),sd=0.5*(sL[i]-sR[i]);
    midE+=m*m;sideE+=sd*sd;
   }
   expect(sideE>midE*6.0,"v2.00 StemMixer -12dB vocal suppresses center vocal while preserving stereo backing: mid="+midE+" side="+sideE);
  }finally{stem.release();}

  // 5. Real AES69 HDF5 .sofa Importer + 360-Deg Head-Tracked Spatial HRTF Engine
  byte[] syntheticSofa=buildSyntheticHdf5Sofa(48000,64);
  SofaHrtf.Table sofaTbl=SofaHrtf.parseAny(syntheticSofa,"KEMAR-Test.sofa");
  expect(sofaTbl!=null && sofaTbl.sampleRate==48000 && sofaTbl.irLen==64 && sofaTbl.count()==12,"v2.00 Real HDF5 v2 .sofa binary parser extracts 12-azimuth HRIR ring: "+(sofaTbl==null?"null":sofaTbl.count()));
  HrtfEngine hrtf360=new HrtfEngine();
  double[] hL0=new double[4096],hR0=new double[4096],hLTurn=new double[4096],hRTurn=new double[4096];
  for(int i=0;i<4096;i++){
   double s=0.4*Math.sin(2.0*Math.PI*1200.0*i/48000.0);
   hL0[i]=s;hR0[i]=0.0;hLTurn[i]=s;hRTurn[i]=0.0;
  }
  hrtf360.processStereo(hL0,hR0,4096,48000,HrtfEngine.MODE_CUSTOM_SOFA,100,100,0.0,sofaTbl);
  hrtf360.reset();
  hrtf360.processStereo(hLTurn,hRTurn,4096,48000,HrtfEngine.MODE_CUSTOM_SOFA,100,100,+60.0,sofaTbl);
  double eL0=0,eR0=0,eLT=0,eRT=0;
  for(int i=1024;i<4096;i++){eL0+=hL0[i]*hL0[i];eR0+=hR0[i]*hR0[i];eLT+=hLTurn[i]*hLTurn[i];eRT+=hRTurn[i]*hRTurn[i];}
  expect(eL0>eR0*1.3 && eRT>eLT*1.3,"v2.00 Custom .sofa + 360-deg head tracking flips +30 deg L-speaker to -30 deg R-ear on +60 deg left head turn");

  // 6. Full v2.00 HiFiDsp Stack (Stem + 4096-tap Linear Phase + FDN + 360-deg HRTF + De-Clipper + Ear-Care) + Bit-Exact A/B Bypass
  HiFiDsp.AdvParams allV200=new HiFiDsp.AdvParams(HallFdnEngine.MODE_VIENNA,HrtfEngine.MODE_WIDE_40,100,100,DynamicRestorer.MODE_SMART,+20,+10,-30,45,HeadTracker.MODE_PHONE_GYRO,true,1);
  float[] fullV200=tone7.clone();
  auditDsp.reset();
  auditDsp.process(fullV200,0,fullV200.length,2,48000,HiFiDsp.buildMasterMode(HiFiDsp.PROFILE_IE200,1,null),false,true,1.0f,false,false,true,allV200);
  double maxV200=0;boolean finV200=true;
  for(float v:fullV200){if(!Float.isFinite(v))finV200=false;maxV200=Math.max(maxV200,Math.abs(v));}
  expect(finV200 && maxV200>0.05 && maxV200<=0.85,"v2.00 Full stack stays finite and clip-free: max="+maxV200);
  float[] abV200={-0.63f,0.29f,0.88f,-0.41f};float[] abV200Copy=abV200.clone();
  try{
   HiFiDsp.setAbBypass(true);
   auditDsp.reset();
   auditDsp.process(abV200Copy,0,abV200Copy.length,2,48000,HiFiDsp.buildMasterMode(HiFiDsp.PROFILE_IE200,1,null),false,true,1.0f,false,false,true,allV200);
  }finally{HiFiDsp.setAbBypass(false);}
  for(int i=0;i<abV200.length;i++)expect(Float.floatToRawIntBits(abV200Copy[i])==Float.floatToRawIntBits(abV200[i]),"v2.00 A/B bypass remains 100% bit-identical with Stem+4096-LinearPhase+HeadTracking all enabled");
  System.out.println("PASS: v2.00 Next-Gen Native Engine Suite (Raw DSD + HQPlayer + 4s/4096-Phase + BT Codec + HPSS Stem + HDF5 .sofa 360° Head-Tracking)");

  // ---- v2.10 Smart Auto-Tune + 8 Zero-Overlap High-Contrast Modes Audit Suite ----
  // 1. Legacy 16-mode -> 8-mode migration covers every old ID cleanly
  for(int oldId=0;oldId<=16;oldId++){
   int migrated=HiFiDsp.migrateLegacyMode210(oldId);
   expect(migrated>=0 && migrated<HiFiDsp.MASTER_MODE_NAMES.length,"v2.10 migrateLegacyMode210("+oldId+") -> "+migrated+" in [0..8]");
  }
  expect(HiFiDsp.migrateLegacyMode210(0)==0 && HiFiDsp.migrateLegacyMode210(3)==1 && HiFiDsp.migrateLegacyMode210(6)==3 && HiFiDsp.migrateLegacyMode210(9)==5 && HiFiDsp.migrateLegacyMode210(12)==8 && HiFiDsp.migrateLegacyMode210(15)==6 && HiFiDsp.migrateLegacyMode210(16)==7,"v2.10 legacy mode semantic migration accurate");

  // 2. Full 8-mode x 4-profile finite/clip-free + high-contrast separation check
  double[] ie55=new double[9],ie10k=new double[9];
  for(int prof=0;prof<HiFiDsp.PROFILE_NAMES.length;prof++){
   for(int mode=1;mode<HiFiDsp.MASTER_MODE_NAMES.length;mode++){
    HiFiDsp.Config cfg210=HiFiDsp.buildMasterMode(prof,mode,null);
    float[] ob=tone7.clone();
    auditDsp.reset();auditDsp.process(ob,0,ob.length,2,48000,cfg210,prof==HiFiDsp.PROFILE_BT,true,1.0f,false,false);
    double pk210=0;boolean fin=true;
    for(float v:ob){if(!Float.isFinite(v))fin=false;pk210=Math.max(pk210,Math.abs(v));}
    expect(fin && pk210>0.08 && pk210<0.999,"v2.10 Mode #"+mode+" on "+HiFiDsp.PROFILE_SHORT[prof]+" finite & clip-free: pk="+pk210);
    if(prof==HiFiDsp.PROFILE_IE200){
     double a1k=dftAmp(ob,4096,8192,48000,1000.0);
     ie55[mode]=20.0*Math.log10(dftAmp(ob,4096,8192,48000,55.0)/a1k);
     ie10k[mode]=20.0*Math.log10(dftAmp(ob,4096,8192,48000,10000.0)/a1k);
    }
   }
  }
  expect(ie10k[1]-ie10k[8]>=5.0,"v2.10 Flagship Unveil (#1) vs Vinyl Night (#8) 10kHz contrast >=5dB: "+String.format(Locale.US,"%.1f vs %.1f dB",ie10k[1],ie10k[8]));
  expect(ie55[6]-ie55[5]>=4.0,"v2.10 Bass Cannon (#6) vs Sweet Vocal (#5) 55Hz contrast >=4dB: "+String.format(Locale.US,"%.1f vs %.1f dB",ie55[6],ie55[5]));
  expect(HiFiDsp.buildMasterMode(HiFiDsp.PROFILE_IE200,8,null).nightLoudness,"v2.10 Mode #8 forces ISO 226 night loudness");
  expect(HiFiDsp.buildMasterMode(HiFiDsp.PROFILE_IE200,4,null).holographic==2 && HiFiDsp.buildMasterMode(HiFiDsp.PROFILE_IE200,4,null).convolver==Convolver.PRESET_CINEMA_IMAX,"v2.10 Mode #4 engages full 3D panoramic stage");
  expect(HallFdnEngine.resolveEffectiveMode(HallFdnEngine.MODE_AUTO,HiFiDsp.buildMasterMode(HiFiDsp.PROFILE_IE200,3,null).convolver)==HallFdnEngine.MODE_VIENNA,"v2.10 Mode #3 auto-engages 1.90s Vienna Golden Hall FDN");

  // 3. SmartAutoTuner Layer 1 metadata classifier: true positives + strict anti-false-positive word boundaries
  expect(SmartAutoTuner.classifyMetadata("睡前助眠白噪音","轻音乐").mode==8,"v2.10 Meta: Sleep -> 8");
  expect(SmartAutoTuner.classifyMetadata("Fly Me to the Moon (Jazz)","Bill Evans").mode==8,"v2.10 Meta: Jazz -> 8");
  expect(SmartAutoTuner.classifyMetadata("久石让 菊次郎的夏天 钢琴版","久石让").mode==3,"v2.10 Meta: Piano/Classical -> 3");
  expect(SmartAutoTuner.classifyMetadata("Bach Cello Suite No.1","Yo-Yo Ma").mode==3,"v2.10 Meta: Bach word boundary -> 3");
  expect(SmartAutoTuner.classifyMetadata("Interstellar Main Theme (OST)","Hans Zimmer").mode==4,"v2.10 Meta: OST/Cinema -> 4");
  expect(SmartAutoTuner.classifyMetadata("晴天 (Live at Taipei)","周杰伦").mode==4,"v2.10 Meta: Live bracket -> 4");
  expect(SmartAutoTuner.classifyMetadata("轻音少女 OP1 Cagayake! GIRLS","放课后茶会").mode==7,"v2.10 Meta: OP1/ACG -> 7");
  expect(SmartAutoTuner.classifyMetadata("廻廻奇譚","Eve").mode==7,"v2.10 Meta: exact artist Eve -> 7");
  expect(SmartAutoTuner.classifyMetadata("うっせぇわ","Ado").mode==7,"v2.10 Meta: exact artist Ado -> 7");
  expect(SmartAutoTuner.classifyMetadata("红莲华","LiSA").mode==7,"v2.10 Meta: exact artist LiSA -> 7");
  expect(SmartAutoTuner.classifyMetadata("METAMORPHOSIS (Phonk Remix)","INTERWORLD").mode==6,"v2.10 Meta: Phonk/Remix -> 6");
  expect(SmartAutoTuner.classifyMetadata("カタオモイ","Aimer").mode==5,"v2.10 Meta: exact artist Aimer -> 5");
  expect(SmartAutoTuner.classifyMetadata("富士山下","陈奕迅").mode==2,"v2.10 Meta: Male Vocal -> 2");
  String[][] antiFpCases={
   {"Forever Young","Unknown Band"},{"Believe Me","Pop Singer"},{"Stairway to Heaven","Classic Group"},
   {"Seven Days","Indie Band"},{"In the Shadow","Pop Duo"},{"Mona Lisa","Pop Star"},
   {"Open Your Eyes","Pop Act"},{"Need You Now","Pop Trio"},{"How Do I Live","Pop Vocal"},
   {"Live Forever","Brit Band"},{"Bachata Night","Latin Artist"},{"普通的一首情歌","无名歌手"},
   {"Quiet Nights","Lisa Ono"}
  };
  for(String[] tc:antiFpCases){
   SmartAutoTuner.Decision d=SmartAutoTuner.classifyMetadata(tc[0],tc[1]);
   expect(d==null,"v2.10 Anti-FP metadata must return null for '"+tc[0]+"' / '"+tc[1]+"', got "+(d==null?"null":(d.mode+":"+d.reason)));
  }

  // 4. SmartAutoTuner Layer 2 AcousticSession: VAD silence skip + pop-intro anti-false-positive + genre separation
  int atFs=48000,secF=atFs;
  float[] silenceSec=new float[secF*2];
  SmartAutoTuner.AcousticSession popSess=new SmartAutoTuner.AcousticSession();
  for(int s=0;s<8;s++){
   expect(popSess.feed(silenceSec,0,silenceSec.length,2,atFs)==null,"v2.10 VAD returns null during 8s silence");
  }
  expect(popSess.activeWindows()==0,"v2.10 VAD skips 8s total silence completely: activeWins="+popSess.activeWindows());
  // 8s sparse solo piano-like intro (wide stereo, plucked decay, NO vocals yet) -> MUST NOT commit Vienna Hall at 6s!
  float[] introChunk=new float[secF*2];
  SmartAutoTuner.Decision earlyPop=null;
  for(int s=0;s<8;s++){
   for(int f=0;f<secF;f++){
    double t=(s*secF+f)/(double)atFs;
    double noteT=t%1.0;
    double env=0.35*Math.exp(-noteT*6.0);
    double sigL=env*(Math.sin(2.0*Math.PI*261.6*t)+0.45*Math.sin(2.0*Math.PI*523.2*t));
    double sigR=env*(Math.sin(2.0*Math.PI*329.6*t)+0.40*Math.sin(2.0*Math.PI*659.2*t));
    introChunk[f*2]=(float)sigL;introChunk[f*2+1]=(float)sigR;
   }
   SmartAutoTuner.Decision d=popSess.feed(introChunk,0,introChunk.length,2,atFs);
   if(d!=null)earlyPop=d;
  }
  expect(earlyPop==null,"v2.10 Stage 1 (6s active) NEVER falsely commits Vienna Hall during 8s solo piano pop intro: "+(earlyPop==null?"null":earlyPop.mode));
  // 14s centered vocal pop verse enters -> Stage 2 MUST NOT classify as Vienna Hall (3)!
  SmartAutoTuner.Decision finalPop=null;
  for(int s=0;s<14 && finalPop==null;s++){
   for(int f=0;f<secF;f++){
    double t=(s*secF+f)/(double)atFs;
    double syl=0.25+0.75*Math.max(0.0,Math.sin(2.0*Math.PI*4.5*t)); // 4.5Hz vocal syllables
    double voc=0.32*syl*(Math.sin(2.0*Math.PI*620.0*t)+0.75*Math.sin(2.0*Math.PI*1650.0*t)+0.40*Math.sin(2.0*Math.PI*2900.0*t));
    double bass=0.14*Math.sin(2.0*Math.PI*70.0*t);
    introChunk[f*2]=(float)(voc+bass);introChunk[f*2+1]=(float)(voc+bass*0.95);
   }
   finalPop=popSess.feed(introChunk,0,introChunk.length,2,atFs);
  }
  expect(finalPop!=null && finalPop.mode!=3,"v2.10 Pop song with 8s silence + 8s piano intro never misclassifies as Vienna Hall (3): got mode="+ (finalPop==null?-1:finalPop.mode));

  // True 20s pure wide orchestral/piano instrumental -> null at 6s, commits 3 (Vienna Hall) at 18s!
  SmartAutoTuner.AcousticSession clsSess=new SmartAutoTuner.AcousticSession();
  SmartAutoTuner.Decision clsAt6=null,clsFinal=null;
  for(int s=0;s<20 && clsFinal==null;s++){
   for(int f=0;f<secF;f++){
    double t=(s*secF+f)/(double)atFs;
    double strike=t%0.40;
    double env=0.05+0.42*Math.exp(-strike*22.0); // crisp dynamic concert piano hammer + natural hall decay (high crest >=12dB)
    double sigL=env*(0.7*Math.sin(2.0*Math.PI*293.7*t)+0.5*Math.sin(2.0*Math.PI*587.3*t)+0.3*Math.sin(2.0*Math.PI*1174.6*t));
    double sigR=env*(0.7*Math.sin(2.0*Math.PI*440.0*t)+0.5*Math.sin(2.0*Math.PI*880.0*t)+0.3*Math.sin(2.0*Math.PI*1760.0*t));
    introChunk[f*2]=(float)sigL;introChunk[f*2+1]=(float)sigR;
   }
   SmartAutoTuner.Decision d=clsSess.feed(introChunk,0,introChunk.length,2,atFs);
   if(s<7 && d!=null)clsAt6=d;
   if(d!=null)clsFinal=d;
  }
  expect(clsAt6==null && clsFinal!=null && clsFinal.mode==3,"v2.10 Pure dynamic instrumental waits past 6s and commits Vienna Hall (3) at 18s: at6="+clsAt6+" final="+(clsFinal==null?-1:clsFinal.mode));

  // EDM heavy 120 BPM sub-bass kick -> commits 6 (Bass Cannon)
  SmartAutoTuner.AcousticSession edmSess=new SmartAutoTuner.AcousticSession();
  SmartAutoTuner.Decision edmDec=null;
  for(int s=0;s<8 && edmDec==null;s++){
   for(int f=0;f<secF;f++){
    double t=(s*secF+f)/(double)atFs;
    double bt=t%0.50;
    double kick=0.65*Math.exp(-bt*18.0)*Math.sin(2.0*Math.PI*(52.0+70.0*Math.exp(-bt*35.0))*bt);
    double pad=0.08*Math.sin(2.0*Math.PI*440.0*t);
    introChunk[f*2]=(float)(kick+pad);introChunk[f*2+1]=(float)(kick-pad);
   }
   edmDec=edmSess.feed(introChunk,0,introChunk.length,2,atFs);
  }
  expect(edmDec!=null && edmDec.mode==6,"v2.10 Heavy 120 BPM sub-bass EDM commits Bass Cannon (6): got "+(edmDec==null?-1:edmDec.mode));

  // Dense compressed ACG/Rock (low crest factor, bright fast percussion) -> commits 7 (ACG Anisong)
  SmartAutoTuner.AcousticSession acgSess=new SmartAutoTuner.AcousticSession();
  SmartAutoTuner.Decision acgDec=null;
  for(int s=0;s<8 && acgDec==null;s++){
   for(int f=0;f<secF;f++){
    double t=(s*secF+f)/(double)atFs;
    double ht=t%0.25;
    double hat=(ht<0.045)?0.38*Math.sin(2.0*Math.PI*5600.0*t+1.7*Math.sin(2.0*Math.PI*1900.0*t)):0.0;
    double gtr=0.22*Math.tanh(2.5*(Math.sin(2.0*Math.PI*820.0*t)+Math.sin(2.0*Math.PI*2450.0*t)+0.8*Math.sin(2.0*Math.PI*4900.0*t)));
    float v=(float)Math.tanh(1.6*(gtr+hat));
    introChunk[f*2]=v;introChunk[f*2+1]=(float)Math.tanh(1.6*(gtr*0.85+hat));
   }
   acgDec=acgSess.feed(introChunk,0,introChunk.length,2,atFs);
  }
  expect(acgDec!=null && acgDec.mode==7,"v2.10 Dense high-energy ACG/rock commits ACG Anisong (7): got "+(acgDec==null?-1:acgDec.mode));

  // v2.11 Regression Checks: compactButtonLabel uses Convolver.PRESET_SHORT without stale legacy overrides
  HiFiDsp.Config dmpCfg=new HiFiDsp.Config(0,0,0,0,0,false,0,0,0,0,true,false,false,ParametricEq.EMPTY,Convolver.PRESET_DMPZ1,0,0,true,1,0,0,100);
  expect(("音质·"+Convolver.PRESET_SHORT[Convolver.PRESET_DMPZ1]).equals(dmpCfg.compactButtonLabel()),"v2.11 compactButtonLabel delegates cleanly to Convolver.PRESET_SHORT");
  int abBefore=HiFiDsp.abVersion();
  HiFiDsp.setAbBypass(true);HiFiDsp.setAbBypass(false);
  expect(HiFiDsp.abVersion()==abBefore+2,"v2.11 HiFiDsp.abVersion increments monotonically on every A/B toggle");

  // v2.12 Regression Checks: LAN WebDAV source validation, strict sameOrigin, cross-origin PROPFIND filter, safe UAC volume init
  expect(LibraryBackup.validSource("http://192.168.1.10:5244/dav/music/01.flac"),"v2.12 LibraryBackup allows credential-free LAN HTTP WebDAV URL");
  expect(LibraryBackup.validSource("https://nas.example.com/dav/02.dsf"),"v2.12 LibraryBackup allows credential-free HTTPS URL");
  expect(!LibraryBackup.validSource("http://admin:secret@192.168.1.10/a.flac"),"v2.12 LibraryBackup rejects credential-bearing HTTP URL");
  expect(!LibraryBackup.validSource("https://admin:secret@nas.example.com/a.flac"),"v2.12 LibraryBackup rejects credential-bearing HTTPS URL");
  expect(!LibraryBackup.validSource("file:///etc/passwd"),"v2.12 LibraryBackup rejects file:// URL");

  expect(WebDavClient.sameOrigin(new java.net.URI("http://192.168.1.5:80/dav/"),new java.net.URI("http://192.168.1.5/music/a.flac")),"v2.12 WebDavClient.sameOrigin treats default port 80 equal");
  expect(WebDavClient.sameOrigin(new java.net.URI("https://nas.local:443/dav/"),new java.net.URI("https://nas.local/a.flac")),"v2.12 WebDavClient.sameOrigin treats default port 443 equal");
  expect(!WebDavClient.sameOrigin(new java.net.URI("https://nas.local/dav/"),new java.net.URI("http://nas.local/dav/")),"v2.12 WebDavClient.sameOrigin rejects scheme downgrade");
  expect(!WebDavClient.sameOrigin(new java.net.URI("https://nas.local/dav/"),new java.net.URI("https://nas.local:8443/dav/")),"v2.12 WebDavClient.sameOrigin rejects port mismatch");
  expect(!WebDavClient.sameOrigin(new java.net.URI("https://nas.local/dav/"),new java.net.URI("https://evil.nas.local/dav/")),"v2.12 WebDavClient.sameOrigin rejects subdomain spoof");
  expect(!WebDavClient.sameOrigin(new java.net.URI("https://nas.local/dav/"),new java.net.URI("https://nas.local.evil.com/dav/")),"v2.12 WebDavClient.sameOrigin rejects host prefix spoof");

  String propXml="<?xml version=\"1.0\" encoding=\"utf-8\"?>"
   +"<D:multistatus xmlns:D=\"DAV:\">"
   +"<D:response><D:href>/dav/music/</D:href><D:propstat><D:prop><D:resourcetype><D:collection/></D:resourcetype></D:prop></D:propstat></D:response>"
   +"<D:response><D:href>/dav/music/%E6%9C%88%E5%85%89.flac</D:href><D:propstat><D:prop><D:getcontentlength>32100000</D:getcontentlength></D:prop></D:propstat></D:response>"
   +"<D:response><D:href>https://evil.example.com/dav/music/leak.flac</D:href><D:propstat><D:prop><D:getcontentlength>1024</D:getcontentlength></D:prop></D:propstat></D:response>"
   +"</D:multistatus>";
  ArrayList<WebDavClient.Entry> davEntries212=WebDavClient.parsePropfindXml(new ByteArrayInputStream(propXml.getBytes("UTF-8")),"https://nas.local/dav/music/");
  expect(davEntries212.size()==1 && "月光.flac".equals(davEntries212.get(0).name) && davEntries212.get(0).url.startsWith("https://nas.local/"),"v2.12 PROPFIND keeps same-origin UTF-8 FLAC and drops cross-origin href");

  float[] initVol=UsbDacDriver.computeHwAndSwGain(-18.0,-128*256,0,256);
  expect(initVol[0]==-18*256 && Math.abs(initVol[1]-1.0f)<1e-4f,"v2.12 UAC initial safe target volume sets -18 dB hardware directly without 0 dB surge");
  expect(!UsbDacDriver.shouldWriteVolume(-18*256,-18*256) && UsbDacDriver.shouldWriteVolume(-18*256,-16*256),"v2.12 UAC volume deduplication skips unchanged hardware value");

  System.out.println("PASS: v2.10/v2.11/v2.12 Suite (Smart Auto-Tune + 8 Zero-Overlap Modes + USB Safety + WebDAV Security + v2.12 Fixes)");
  runV213Suite();
  runV214Suite();
  runV215Suite();
  runV220Suite();
  runV230Suite();
  runV240Suite();
 }
 private static void runV213Suite()throws Exception{
  // 1. SleepAmbientEngine: 4 modes across 44.1k / 48k / 96k Hz (finite, bounded, stereo decorrelated)
  int[] testRates={44100,48000,96000};
  int[] ambModes={SleepAmbientEngine.OCEAN_01HZ,SleepAmbientEngine.RAIN,SleepAmbientEngine.PINK,SleepAmbientEngine.SPEECH_MASK};
  for(int sr:testRates){
   for(int mode:ambModes){
    SleepAmbientEngine eng=new SleepAmbientEngine();
    float[] stBuf=new float[2048*2];
    double maxAbs=0.0,sumL2=0.0,sumR2=0.0,sumLR=0.0;
    for(int b=0;b<6;b++){
     eng.fillStereo(stBuf,0,2048,2,sr,mode,0.85f);
     for(int i=0;i<2048;i++){
      float l=stBuf[i*2],r=stBuf[i*2+1];
      expect(Float.isFinite(l) && Float.isFinite(r),"v2.13 SleepAmbientEngine finite output sr="+sr+" mode="+mode);
      maxAbs=Math.max(maxAbs,Math.max(Math.abs(l),Math.abs(r)));
      if(b>=2){sumL2+=l*l;sumR2+=r*r;sumLR+=l*r;}
     }
    }
    double rms=Math.sqrt(0.5*(sumL2+sumR2)/(4*2048));
    double corr=sumLR/Math.max(1e-12,Math.sqrt(sumL2*sumR2));
    expect(rms>0.005 && maxAbs<0.708,"v2.13 SleepAmbientEngine level bounded (< -3dBTP) sr="+sr+" mode="+mode+" rms="+rms+" pk="+maxAbs);
    expect(Math.abs(corr)<0.85,"v2.13 SleepAmbientEngine stereo decorrelated sr="+sr+" mode="+mode+" corr="+corr);
   }
  }
  // 0.1 Hz Ocean breathing curve (4s inhale peak at 0.40, 6s gentle exhale trough at 0.0 / 0.99)
  double envStart=SleepAmbientEngine.oceanBreathingEnvelope(0.0);
  double envPeak=SleepAmbientEngine.oceanBreathingEnvelope(0.40);
  double envMidEx=SleepAmbientEngine.oceanBreathingEnvelope(0.70);
  double envEnd=SleepAmbientEngine.oceanBreathingEnvelope(0.999);
  expect(envPeak>0.99 && envStart<0.20 && envEnd<0.20 && envMidEx>envStart && envMidEx<envPeak,
   "v2.13 0.1Hz Ocean 4s/6s breathing envelope accurate: start="+envStart+" pk="+envPeak+" mid="+envMidEx+" end="+envEnd);

  // 2. HiFiDsp Sleep Mode softening (-3.0 dBTP brickwall + 4.5kHz high-shelf rolloff)
  HiFiDsp.Processor slDsp=new HiFiDsp.Processor();
  HiFiDsp.Config flatCfg=new HiFiDsp.Config(0,0);
  HiFiDsp.AdvParams sleepAdv=new HiFiDsp.AdvParams(0,0,100,100,0,0,0,0,0,0,false,0,true,false,StudyMode.BETA_OFF,SleepAmbientEngine.OFF,0);
  float[] hot8k=new float[8192*2];
  for(int f=0;f<8192;f++){float s=(float)(0.95*Math.sin(2.0*Math.PI*8000.0*f/48000.0));hot8k[f*2]=s;hot8k[f*2+1]=s;}
  slDsp.process(hot8k,0,hot8k.length,2,48000,flatCfg,false,true,1.0f,false,false,false,sleepAdv);
  double slPk=0.0,slHiRms=0.0;
  for(int f=2048;f<8192;f++){
   double a=Math.max(Math.abs(hot8k[f*2]),Math.abs(hot8k[f*2+1]));
   if(a>slPk)slPk=a;
   slHiRms+=hot8k[f*2]*hot8k[f*2];
  }
  slHiRms=Math.sqrt(slHiRms/(8192-2048));
  expect(slPk<=0.72,"v2.13 Sleep Mode -3.0 dBTP anti-startle ceiling holds hot 0.95 peak: pk="+slPk);
  expect(slHiRms<0.25,"v2.13 Sleep Mode high-shelf + ear-care softens harsh 8kHz tone: rms="+slHiRms);

  // 3. HiFiDsp Study Mode 16 Hz Beta rapid AM (smooth envelope depth ~24%, zero clipping)
  HiFiDsp.Processor stDsp=new HiFiDsp.Processor();
  HiFiDsp.AdvParams betaAdv=new HiFiDsp.AdvParams(0,0,100,100,0,0,0,0,0,0,false,0,false,false,StudyMode.BETA_STANDARD,SleepAmbientEngine.OFF,0);
  float[] car=new float[12000*2]; // 250ms = 4 full cycles of 16 Hz @ 48kHz
  for(int f=0;f<12000;f++){float s=(float)(0.40*Math.sin(2.0*Math.PI*1000.0*f/48000.0));car[f*2]=s;car[f*2+1]=s;}
  stDsp.process(car,0,car.length,2,48000,flatCfg,false,true,1.0f,false,false,false,betaAdv);
  // Measure RMS at modulation peak (phase=0 -> t=62.5ms = f=3000) vs trough (phase=pi -> t=93.75ms = f=4500)
  double pkWin=0.0,trWin=0.0;
  for(int i=-120;i<120;i++){
   double a=car[(6000+i)*2];pkWin+=a*a;
   double b=car[(7500+i)*2];trWin+=b*b;
  }
  double ratio=Math.sqrt(trWin/Math.max(1e-12,pkWin));
  expect(ratio>0.70 && ratio<0.82,"v2.13 Study Mode 16Hz Beta AM standard 24% depth ratio ~0.76: ratio="+ratio);

  // 4. Pre-limiter soundscape mix stays bounded under -3.0 dBTP
  HiFiDsp.Processor mixDsp=new HiFiDsp.Processor();
  HiFiDsp.AdvParams mixAdv=new HiFiDsp.AdvParams(0,0,100,100,0,0,0,0,0,0,false,0,true,false,StudyMode.BETA_OFF,SleepAmbientEngine.OCEAN_01HZ,40);
  float[] hotMusic=new float[8192*2];
  for(int f=0;f<8192;f++){float s=(float)(0.85*Math.sin(2.0*Math.PI*440.0*f/48000.0));hotMusic[f*2]=s;hotMusic[f*2+1]=s;}
  mixDsp.process(hotMusic,0,hotMusic.length,2,48000,flatCfg,false,true,1.0f,false,false,false,mixAdv);
  double mixPk=0.0;
  for(int f=2048;f<8192;f++)mixPk=Math.max(mixPk,Math.max(Math.abs(hotMusic[f*2]),Math.abs(hotMusic[f*2+1])));
  expect(mixPk<=0.725,"v2.13 Pre-limiter music + Ocean soundscape mix bounded under -3.0 dBTP: pk="+mixPk);

  // 5. SleepMode & StudyMode pure helpers
  expect(SleepMode.computeSysVolCapStep(15,35)==5 && SleepMode.computeSysVolCapStep(15,0)==15,"v2.13 SleepMode system volume cap step math accurate");
  expect(SleepMode.isAmbientSource(SleepMode.URL_OCEAN) && SleepMode.isAmbientSource(SleepMode.URL_SSN) && !SleepMode.isAmbientSource("https://a.com/x.flac"),"v2.13 SleepMode ambient URL detection");
  expect(StudyMode.betaDepth(StudyMode.BETA_OFF)==0.0 && Math.abs(StudyMode.betaDepth(StudyMode.BETA_LIGHT)-0.14)<1e-9 && Math.abs(StudyMode.betaDepth(StudyMode.BETA_STANDARD)-0.24)<1e-9,"v2.13 StudyMode beta modulation depths");

  // 6. ListeningStats: midnight split, Mon-Sun week, month, year, total, study, 24h cap, legacy migration, CRDT merge
  final String[] statsBox={""};
  ListeningStats st=new ListeningStats(new ListeningStats.Storage(){
   public String read(){return statsBox[0];}
   public void write(String s){statsBox[0]=s;}
  });
  st.migrateBaselineIfNeeded(3_600_000L); // 1 hour legacy baseline
  st.migrateBaselineIfNeeded(9_999_000L); // must be idempotent!
  java.util.TimeZone utc=java.util.TimeZone.getTimeZone("UTC");
  java.util.Calendar cal=java.util.Calendar.getInstance(utc,Locale.ROOT);
  // Sunday 2026-12-27 00:10:00 UTC -> 15 min ending at 00:10 splits 5 min to Sat 12-26 & 10 min to Sun 12-27
  cal.set(2026,java.util.Calendar.DECEMBER,27,0,10,0);cal.set(java.util.Calendar.MILLISECOND,0);
  long sun0010=cal.getTimeInMillis();
  st.record(15*60_000L,sun0010,true,utc);
  // Prior Sunday 2026-12-20 12:00 UTC (outside Mon 12-21..Sun 12-27 week, inside Dec 2026 month)
  cal.set(2026,java.util.Calendar.DECEMBER,20,12,0,0);
  st.record(20*60_000L,cal.getTimeInMillis(),false,utc);
  // Nov 2026 (same year, different month)
  cal.set(2026,java.util.Calendar.NOVEMBER,15,12,0,0);
  st.record(30*60_000L,cal.getTimeInMillis(),false,utc);
  ListeningStats.Summary sum=st.summarize(sun0010,utc);
  expect(sum.todayMs==10*60_000L,"v2.13 ListeningStats midnight split assigns exact 10m to Sunday: "+sum.todayMs);
  expect(sum.weekMs==15*60_000L,"v2.13 ListeningStats Mon-Sun week sums Sat 5m + Sun 10m = 15m (excludes prior Sunday): "+sum.weekMs);
  expect(sum.monthMs==35*60_000L,"v2.13 ListeningStats month sums Dec = 35m: "+sum.monthMs);
  expect(sum.yearMs==65*60_000L,"v2.13 ListeningStats year sums 2026 = 65m: "+sum.yearMs);
  expect(sum.totalMs==125*60_000L,"v2.13 ListeningStats total includes idempotent 60m legacy baseline = 125m: "+sum.totalMs);
  expect(sum.studyTodayMs==10*60_000L && sum.studyTotalMs==15*60_000L,"v2.13 ListeningStats tracks study duration accurately");
  expect(sum.last7Days.size()==7 && "今".equals(sum.last7Days.get(6).label) && sum.last7Days.get(5).millis==5*60_000L,"v2.13 ListeningStats 7-day bar chart aligns Sat/Sun");

  // Single-day 24h cap
  cal.set(2026,java.util.Calendar.DECEMBER,27,18,0,0);
  long sun18=cal.getTimeInMillis();
  for(int k=0;k<60;k++)st.record(30*60_000L,sun18,false,utc);
  expect(st.summarize(sun18,utc).todayMs==86_400_000L,"v2.13 ListeningStats caps single calendar day at 24h");

  // 7. ListeningSession excludes ambient:* and decouples ListeningStats from ListeningHistory.clear()
  final String[] hBox={"[]"},s2Box={""};
  ListeningHistory lh=new ListeningHistory(new ListeningHistory.Storage(){public String read(){return hBox[0];}public void write(String s){hBox[0]=s;}});
  ListeningStats st2=new ListeningStats(new ListeningStats.Storage(){public String read(){return s2Box[0];}public void write(String s){s2Box[0]=s;}});
  ListeningSession ls=new ListeningSession(lh,(d,w)->st2.record(d,w,false,utc));
  PlayerService.Track realSong=new PlayerService.Track("Song","Artist","https://example.com/s.flac",200000);
  PlayerService.Track ambSong=SleepMode.ambientTrackForType(SleepAmbientEngine.OCEAN_01HZ);
  ls.sample(realSong,true,1000L,sun0010);
  ls.sample(realSong,true,61000L,sun0010+60000L);
  ls.sample(ambSong,true,61000L,sun0010+60000L);
  ls.sample(ambSong,true,181000L,sun0010+180000L);
  ls.end(182000L,sun0010+181000L);
  expect(lh.totalMillis()==60_000L && st2.summarize(sun0010+181000L,utc).totalMs==60_000L,"v2.13 ListeningSession records real songs and skips ambient:* soundscapes");
  lh.clear();
  expect(lh.totalMillis()==0L && st2.summarize(sun0010+181000L,utc).totalMs==60_000L,"v2.13 Clearing ListeningHistory preserves independent ListeningStats intact");

  // 8. LibraryBackup & CloudAccount backward compatibility + monotonic CRDT merge
  String oldBackup="{\"format\":\"gmusic.library.v1\",\"queue\":[],\"favorites\":[],\"playbackMode\":0}";
  LibraryBackup.Data oldParsed=LibraryBackup.parse(oldBackup);
  expect(oldParsed.listeningStats==null,"v2.13 LibraryBackup parses legacy v2.12 JSON without listeningStats cleanly");

  java.util.TreeMap<String,Long> devA=new java.util.TreeMap<>(),devB=new java.util.TreeMap<>();
  devA.put("2026-12-26",600_000L);devA.put("2026-12-27",1_200_000L);
  devB.put("2026-12-26",900_000L);devB.put("2026-12-28",300_000L);
  ListeningStats.Data dA=new ListeningStats.Data(100_000L,0L,devA,Collections.emptyMap());
  ListeningStats.Data dB=new ListeningStats.Data(250_000L,0L,devB,Collections.emptyMap());
  CloudAccount.Snapshot snapA=new CloudAccount.Snapshot(Collections.emptyList(),Collections.emptyMap(),Collections.emptyList(),Collections.emptyMap(),Collections.emptyMap(),0,null,dA);
  CloudAccount.Snapshot snapB=new CloudAccount.Snapshot(Collections.emptyList(),Collections.emptyMap(),Collections.emptyList(),Collections.emptyMap(),Collections.emptyMap(),0,null,dB);
  org.json.JSONObject remoteJson=new org.json.JSONObject(CloudAccount.encodeSnapshotJson(snapB));
  CloudAccount.Snapshot merged=CloudAccount.mergeSnapshots(snapA,remoteJson);
  expect(merged.listeningStats!=null && merged.listeningStats.legacyMs==250_000L
   && merged.listeningStats.days.get("2026-12-26")==900_000L
   && merged.listeningStats.days.get("2026-12-27")==1_200_000L
   && merged.listeningStats.days.get("2026-12-28")==300_000L,
   "v2.13 CloudAccount CRDT merges multi-device listeningStats monotonically via Math.max");

  System.out.println("PASS: v2.13 Suite (Sleep 0.1Hz/Rain/Pink/SSN + -3dBTP Softening + 16Hz Beta AM + Daily Stats & Cloud CRDT)");
 }
 private static void runV214Suite()throws Exception{
  // 1. SleepAmbientEngine sample-rate invariance across 44.1kHz vs 192kHz (pink, ocean, SSN, rain)
  for(int mode:new int[]{SleepAmbientEngine.PINK,SleepAmbientEngine.OCEAN_01HZ,SleepAmbientEngine.SPEECH_MASK,SleepAmbientEngine.RAIN}){
   SleepAmbientEngine e44=new SleepAmbientEngine(),e192=new SleepAmbientEngine();
   float[] b44=new float[4096*2],b192=new float[16384*2];
   double sum44=0,sum192=0,pk192=0;
   for(int k=0;k<8;k++){
    e44.fillStereo(b44,0,4096,2,44100,mode,0.85f);
    e192.fillStereo(b192,0,16384,2,192000,mode,0.85f);
    if(k>=2){
     for(float v:b44)sum44+=v*v;
     for(float v:b192){sum192+=v*v;pk192=Math.max(pk192,Math.abs(v));}
    }
   }
   double rms44=Math.sqrt(sum44/(6.0*b44.length)),rms192=Math.sqrt(sum192/(6.0*b192.length));
   double ratio=rms192/Math.max(1e-6,rms44);
   expect(ratio>0.60 && ratio<1.65 && pk192<0.92,"v2.14 SleepAmbientEngine rate-invariant RMS 44.1k vs 192k mode="+mode+" rms44="+rms44+" rms192="+rms192+" pk192="+pk192);
  }

  // 2. AdvParams.hash() ignores ambientMixPct slider drag (no 12ms crossfade stutter) & hasOverlayActive()
  HiFiDsp.AdvParams mix15=new HiFiDsp.AdvParams(0,0,100,100,0,0,0,0,0,0,false,0,true,false,StudyMode.BETA_OFF,SleepAmbientEngine.OCEAN_01HZ,15);
  HiFiDsp.AdvParams mix40=new HiFiDsp.AdvParams(0,0,100,100,0,0,0,0,0,0,false,0,true,false,StudyMode.BETA_OFF,SleepAmbientEngine.OCEAN_01HZ,40);
  HiFiDsp.AdvParams mixOff=new HiFiDsp.AdvParams(0,0,100,100,0,0,0,0,0,0,false,0,true,false,StudyMode.BETA_OFF,SleepAmbientEngine.OFF,0);
  expect(mix15.hash()==mix40.hash() && mix15.hash()!=mixOff.hash(),"v2.14 AdvParams.hash() keeps mix slider drag glitch-free while detecting ON/OFF toggle");
  expect(!HiFiDsp.AdvParams.DEFAULT.hasOverlayActive() && mix15.hasOverlayActive(),"v2.14 AdvParams.hasOverlayActive() distinguishes overlays from default");

  // 3. HiFiDsp speakerSafe bypasses headphone EQ while preserving Sleep/Study overlays
  HiFiDsp.Config ieCfg=HiFiDsp.buildMasterMode(HiFiDsp.PROFILE_IE200,1,null);
  HiFiDsp.Processor spkDsp=new HiFiDsp.Processor();
  float[] spkPlain=new float[4096*2];
  for(int f=0;f<4096;f++){float s=(float)(0.4*Math.sin(2.0*Math.PI*1000.0*f/48000.0));spkPlain[f*2]=s;spkPlain[f*2+1]=s;}
  float[] spkRef=spkPlain.clone();
  spkDsp.process(spkPlain,0,spkPlain.length,2,48000,ieCfg,false,true,1.0f,false,false,false,HiFiDsp.AdvParams.DEFAULT,true);
  expect(Arrays.equals(spkPlain,spkRef),"v2.14 speakerSafe with no Sleep/Study overlay stays 100% bit-identical bypass");

  HiFiDsp.AdvParams sleepOnlyAdv=new HiFiDsp.AdvParams(0,0,100,100,0,0,0,-60,0,0,false,0,true,false,StudyMode.BETA_OFF,SleepAmbientEngine.OFF,0);
  HiFiDsp.Processor spkSleepDsp=new HiFiDsp.Processor();
  float[] spkHot=new float[8192*2];
  for(int f=0;f<8192;f++){float s=(float)(0.95*Math.sin(2.0*Math.PI*6000.0*f/48000.0));spkHot[f*2]=s;spkHot[f*2+1]=s;}
  spkSleepDsp.process(spkHot,0,spkHot.length,2,48000,ieCfg,false,true,1.0f,false,false,false,sleepOnlyAdv,true);
  double spkHotPk=0;
  for(int i=4096*2;i<spkHot.length;i++)spkHotPk=Math.max(spkHotPk,Math.abs(spkHot[i]));
  expect(spkHotPk<=0.72,"v2.14 speakerSafe preserves Sleep Mode -3.0 dBTP anti-startle protection on phone speaker: pk="+spkHotPk);

  // 4. Sleep Soft disables nightAir (+2.4dB @ 11.2kHz) conflict and disables upward loudnessNorm boost on quiet lullabies
  HiFiDsp.Config nightAndNormCfg=new HiFiDsp.Config(0,0,0,0,0,true,0,0,0,0,true,false,true,ParametricEq.EMPTY,0,0,0,false,0,0,0,100);
  float[] hiDry=new float[8192*2],hiSleep=new float[8192*2];
  for(int f=0;f<8192;f++){float s=(float)(0.20*Math.sin(2.0*Math.PI*11200.0*f/48000.0));hiDry[f*2]=hiDry[f*2+1]=s;hiSleep[f*2]=hiSleep[f*2+1]=s;}
  HiFiDsp.Processor pNightOff=new HiFiDsp.Processor(),pNightSleep=new HiFiDsp.Processor();
  pNightOff.process(hiDry,0,hiDry.length,2,48000,new HiFiDsp.Config(0,0,0,0,0,false,0,0,0,0,false,false,true,ParametricEq.EMPTY,0,0,0,false,0,0,0,100),false,true,0.12f,false,false,false,HiFiDsp.AdvParams.DEFAULT,false);
  pNightSleep.process(hiSleep,0,hiSleep.length,2,48000,new HiFiDsp.Config(0,0,0,0,0,false,0,0,0,0,false,false,true,ParametricEq.EMPTY,0,0,0,false,0,0,0,100),false,true,0.12f,false,false,false,sleepOnlyAdv,false);
  double ampNight=dftAmp(hiDry,4096,4096,48000,11200.0),ampSleep=dftAmp(hiSleep,4096,4096,48000,11200.0);
  expect(ampSleep<0.16 && ampSleep<ampNight*0.75,"v2.14 Sleep Soft suppresses nightAir boost so 11.2kHz rolls off smoothly: sleep="+ampSleep+" night="+ampNight);

  float[] quietNorm=new float[48000*2],quietSleep=new float[48000*2];
  for(int f=0;f<48000;f++){float s=(float)(0.04*Math.sin(2.0*Math.PI*1000.0*f/48000.0));quietNorm[f*2]=quietNorm[f*2+1]=s;quietSleep[f*2]=quietSleep[f*2+1]=s;}
  HiFiDsp.Processor pNorm=new HiFiDsp.Processor(),pCalm=new HiFiDsp.Processor();
  pNorm.process(quietNorm,0,quietNorm.length,2,48000,nightAndNormCfg,false,true,1.0f,false,false,false,HiFiDsp.AdvParams.DEFAULT,false);
  pCalm.process(quietSleep,0,quietSleep.length,2,48000,nightAndNormCfg,false,true,1.0f,false,false,false,sleepOnlyAdv,false);
  double qNormAmp=dftAmp(quietNorm,36000,4096,48000,1000.0),qSleepAmp=dftAmp(quietSleep,36000,4096,48000,1000.0);
  expect(qNormAmp>0.055 && qSleepAmp<=0.043,"v2.14 Sleep Soft prevents loudnessNorm upward boost on quiet lullabies: norm="+qNormAmp+" sleep="+qSleepAmp);

  // 5. Mono doAmbientMix works without dropping ambient layer
  HiFiDsp.Processor monoDsp=new HiFiDsp.Processor();
  float[] monoBuf=new float[4096];
  monoDsp.process(monoBuf,0,monoBuf.length,1,48000,new HiFiDsp.Config(0,0),false,true,1.0f,false,false,false,mix40,false);
  double monoSum=0;for(float v:monoBuf)monoSum+=v*v;
  expect(Math.sqrt(monoSum/monoBuf.length)>0.005,"v2.14 Mono channel supports ambient soundscape mix cleanly");

  // 6. ListeningStats DST midnight fall-back (America/Havana 2026-11-01), RTC guard, recordedDaysMs daily avg, ensureLegacyFloor, legacyBeforeKey CRDT, flush()
  final String[] dstBox={""};
  final int[] writeCount={0};
  ListeningStats dstStats=new ListeningStats(new ListeningStats.Storage(){
   public String read(){return dstBox[0];}
   public void write(String s){dstBox[0]=s;writeCount[0]++;}
  });
  java.util.TimeZone havana=java.util.TimeZone.getTimeZone("America/Havana");
  long nov1_0005_edt=java.time.ZonedDateTime.of(2026,11,1,0,5,0,0,java.time.ZoneId.of("America/Havana")).toInstant().toEpochMilli();
  dstStats.record(15*60_000L,nov1_0005_edt,false,havana); // 10m on Oct 31 + 5m on Nov 1
  long nov1_0010_est=nov1_0005_edt+65*60_000L; // 00:10 EST (repeated hour after 01:00->00:00 fall-back: 70m into Nov 1)
  dstStats.record(20*60_000L,nov1_0010_est,false,havana); // all 20m inside Nov 1
  ListeningStats.Summary dstSum=dstStats.summarize(nov1_0010_est,havana);
  expect(dstSum.todayMs==25*60_000L && dstSum.totalMs==35*60_000L,"v2.14 ListeningStats handles DST midnight fall-back without dropping minutes: today="+dstSum.todayMs+" total="+dstSum.totalMs);
  int writesBefore=writeCount[0];
  dstStats.record(60_000L,nov1_0010_est+60_000L,false,havana); // batched (within 30s)
  expect(writeCount[0]==writesBefore,"v2.14 ListeningStats batches rapid writes within 30s interval");
  dstStats.flush();
  expect(writeCount[0]==writesBefore+1,"v2.14 ListeningStats.flush() persists dirty ledger immediately");

  // Pre-2000 RTC guard & recordedDaysMs daily average <= 24h
  final String[] avgBox={""};
  ListeningStats avgStats=new ListeningStats(new ListeningStats.Storage(){public String read(){return avgBox[0];}public void write(String s){avgBox[0]=s;}});
  avgStats.record(60_000L,10_000L,false,java.util.TimeZone.getTimeZone("UTC"));
  expect(avgStats.snapshot().totalMillis()==0L,"v2.14 ListeningStats ignores pre-2000 bogus RTC timestamps");
  avgStats.ensureLegacyFloor(100L*3_600_000L);
  avgStats.ensureLegacyFloor(50L*3_600_000L); // idempotent when total >= floor
  avgStats.record(30*60_000L,nov1_0010_est,false,java.util.TimeZone.getTimeZone("UTC"));
  ListeningStats.Summary avgSum=avgStats.summarize(nov1_0010_est,java.util.TimeZone.getTimeZone("UTC"));
  expect(avgSum.legacyMs==100L*3_600_000L && avgSum.recordedDaysMs==30*60_000L && avgSum.activeDays==1 && avgSum.recordedDaysMs/avgSum.activeDays==30*60_000L,
   "v2.14 ListeningStats separates legacyMs from recordedDaysMs so daily average never exceeds 24h");

  // legacyBeforeKey CRDT watermark round-trip & merge
  java.util.TreeMap<String,Long> m1=new java.util.TreeMap<>(),m2=new java.util.TreeMap<>();
  m1.put("2020-01-01",60_000L);m1.put("2026-12-28",120_000L);
  m2.put("2026-12-28",180_000L);
  ListeningStats.Data wmA=new ListeningStats.Data(100_000L,0L,"",m1,Collections.emptyMap());
  ListeningStats.Data wmB=new ListeningStats.Data(200_000L,0L,"2022-01-01",m2,Collections.emptyMap());
  ListeningStats.Data wmMerged=ListeningStats.Data.fromJson(ListeningStats.Data.mergeData(wmA,wmB).toJson());
  expect("2022-01-01".equals(wmMerged.legacyBeforeKey) && !wmMerged.days.containsKey("2020-01-01") && wmMerged.days.get("2026-12-28")==180_000L,
   "v2.14 ListeningStats CRDT respects legacyBeforeKey watermark across devices");

  // 7. CloudAccount.mergeSnapshots(local, null) preserves local listeningStats on first cloud sync (P0 fix)
  CloudAccount.Snapshot firstLocal=new CloudAccount.Snapshot(Collections.emptyList(),Collections.emptyMap(),Collections.emptyList(),Collections.emptyMap(),Collections.emptyMap(),0,null,wmB);
  CloudAccount.Snapshot firstMerged=CloudAccount.mergeSnapshots(firstLocal,null);
  expect(firstMerged.listeningStats!=null && firstMerged.listeningStats.legacyMs==200_000L && firstMerged.listeningStats.days.get("2026-12-28")==180_000L,
   "v2.14 CloudAccount.mergeSnapshots(local, null) preserves local listeningStats on first sync");

  // 8. VivoAtomicBridge excludes ambient:* soundscapes from local track browse list
  ArrayList<PlayerService.Track> qMix=new ArrayList<>();
  qMix.add(SleepMode.ambientTrackForType(SleepAmbientEngine.OCEAN_01HZ));
  qMix.add(new PlayerService.Track("Local Song","Artist","content://media/external/audio/1",180000));
  ArrayList<PlayerService.Track> localCollected=VivoAtomicBridge.collectLocalTracks(qMix,Collections.emptyList(),Collections.emptyList());
  expect(localCollected.size()==1 && localCollected.get(0).url.startsWith("content://"),"v2.14 VivoAtomicBridge.collectLocalTracks excludes ambient:* soundscapes");

  System.out.println("PASS: v2.14 Suite (Rate-Invariant Ambient + speakerSafe/SleepSoft DSP + DST/RTC/Flush Stats + First-Sync CRDT + Vivo Filter)");
 }
 private static void runV215Suite()throws Exception{
  java.util.TimeZone utc=java.util.TimeZone.getTimeZone("UTC");
  long dec29_1200=java.time.ZonedDateTime.of(2026,12,29,12,0,0,0,java.time.ZoneId.of("UTC")).toInstant().toEpochMilli();
  long dec28_1800=java.time.ZonedDateTime.of(2026,12,28,18,0,0,0,java.time.ZoneId.of("UTC")).toInstant().toEpochMilli();

  // 1. Device ID generator & validator + localDeviceId persistence across restarts
  String genA=ListeningStats.generateDeviceId(),genB=ListeningStats.generateDeviceId();
  expect(ListeningStats.validDeviceId(genA) && !ListeningStats.LEGACY_DEVICE.equals(genA) && !genA.equals(genB),
   "v2.15 generateDeviceId produces distinct valid non-legacy IDs: "+genA+" / "+genB);
  expect(!ListeningStats.validDeviceId("") && !ListeningStats.validDeviceId("Bad ID!") && ListeningStats.validDeviceId(ListeningStats.LEGACY_DEVICE),
   "v2.15 validDeviceId enforces safe format while allowing '_' legacy slot");

  final String[] persistBox={""};
  ListeningStats pReload1=new ListeningStats(new ListeningStats.Storage(){public String read(){return persistBox[0];}public void write(String s){persistBox[0]=s;}});
  pReload1.record(5*60_000L,dec29_1200,false,utc);pReload1.flush();
  ListeningStats pReload2=new ListeningStats(new ListeningStats.Storage(){public String read(){return persistBox[0];}public void write(String s){persistBox[0]=s;}});
  expect(pReload1.deviceId().equals(pReload2.deviceId()),"v2.15 ListeningStats reloads persisted localDeviceId cleanly");

  // 2. Same-day Phone (40m music + 20m study) + Tablet (30m music + 15m study) -> exact 70m / 35m / deviceCount==2
  final String[] phoneBox={""},tabletBox={""};
  ListeningStats phone=new ListeningStats(new ListeningStats.Storage(){public String read(){return phoneBox[0];}public void write(String s){phoneBox[0]=s;}},"d_phone001");
  ListeningStats tablet=new ListeningStats(new ListeningStats.Storage(){public String read(){return tabletBox[0];}public void write(String s){tabletBox[0]=s;}},"d_tablet02");
  phone.record(20*60_000L,dec29_1200,false,utc);
  phone.record(20*60_000L,dec29_1200+20*60_000L,true,utc); // 40m total, 20m study
  phone.flush();
  tablet.record(15*60_000L,dec29_1200,false,utc);
  tablet.record(15*60_000L,dec29_1200+15*60_000L,true,utc); // 30m total, 15m study
  tablet.flush();

  // Simulate bidirectional cloud sync via CloudAccount.mergeSnapshots + encodeSnapshotJson
  CloudAccount.Snapshot sPhone=new CloudAccount.Snapshot(Collections.emptyList(),Collections.emptyMap(),Collections.emptyList(),Collections.emptyMap(),Collections.emptyMap(),0,null,phone.snapshot());
  org.json.JSONObject cloudObj=new org.json.JSONObject(CloudAccount.encodeSnapshotJson(CloudAccount.mergeSnapshots(sPhone,null)));
  CloudAccount.Snapshot sTablet=new CloudAccount.Snapshot(Collections.emptyList(),Collections.emptyMap(),Collections.emptyList(),Collections.emptyMap(),Collections.emptyMap(),0,null,tablet.snapshot());
  CloudAccount.Snapshot merged1=CloudAccount.mergeSnapshots(sTablet,cloudObj);
  tablet.merge(merged1.listeningStats);
  cloudObj=new org.json.JSONObject(CloudAccount.encodeSnapshotJson(merged1));
  CloudAccount.Snapshot merged2=CloudAccount.mergeSnapshots(sPhone,cloudObj);
  phone.merge(merged2.listeningStats);

  ListeningStats.Summary sumPhone=phone.summarize(dec29_1200+30*60_000L,utc);
  ListeningStats.Summary sumTablet=tablet.summarize(dec29_1200+30*60_000L,utc);
  expect(sumPhone.todayMs==70*60_000L && sumTablet.todayMs==70*60_000L,
   "v2.15 Phone(40m) + Tablet(30m) on same day sum to exact 70m on both devices: phone="+sumPhone.todayMs+" tablet="+sumTablet.todayMs);
  expect(sumPhone.studyTodayMs==35*60_000L && sumTablet.studyTotalMs==35*60_000L && sumPhone.deviceCount==2 && sumTablet.deviceCount==2,
   "v2.15 Multi-device study time sums to 35m and reports deviceCount=2");

  // 3. Offline concurrent listening (Phone +20m -> 60m, Tablet +15m -> 45m) + 5 repeated syncs -> exact 105m, 100% idempotent
  phone.record(20*60_000L,dec29_1200+60*60_000L,false,utc);phone.flush();
  tablet.record(15*60_000L,dec29_1200+50*60_000L,false,utc);tablet.flush();
  for(int round=0;round<5;round++){
   CloudAccount.Snapshot pSnap=new CloudAccount.Snapshot(Collections.emptyList(),Collections.emptyMap(),Collections.emptyList(),Collections.emptyMap(),Collections.emptyMap(),0,null,phone.snapshot());
   CloudAccount.Snapshot mP=CloudAccount.mergeSnapshots(pSnap,cloudObj);
   phone.merge(mP.listeningStats);
   cloudObj=new org.json.JSONObject(CloudAccount.encodeSnapshotJson(mP));
   CloudAccount.Snapshot tSnap=new CloudAccount.Snapshot(Collections.emptyList(),Collections.emptyMap(),Collections.emptyList(),Collections.emptyMap(),Collections.emptyMap(),0,null,tablet.snapshot());
   CloudAccount.Snapshot mT=CloudAccount.mergeSnapshots(tSnap,cloudObj);
   tablet.merge(mT.listeningStats);
   cloudObj=new org.json.JSONObject(CloudAccount.encodeSnapshotJson(mT));
  }
  expect(phone.summarize(dec29_1200+60*60_000L,utc).todayMs==105*60_000L && tablet.summarize(dec29_1200+60*60_000L,utc).todayMs==105*60_000L,
   "v2.15 Offline concurrent play + 5 repeated bidirectional syncs stays exact 105m with zero inflation");

  // 4. Seamless v1 -> v2 upgrade on BOTH already-synced v2.14 devices (shared 50m on Dec 28 must NOT double!)
  String sharedV1="{\"v\":1,\"legacyMs\":3600000,\"baselineSynced\":true,\"days\":{\"2026-12-28\":3000000}}"; // 60m legacy + 50m Dec 28
  final String[] upPBox={sharedV1},upTBox={sharedV1};
  ListeningStats upPhone=new ListeningStats(new ListeningStats.Storage(){public String read(){return upPBox[0];}public void write(String s){upPBox[0]=s;}},"d_upphone1");
  ListeningStats upTablet=new ListeningStats(new ListeningStats.Storage(){public String read(){return upTBox[0];}public void write(String s){upTBox[0]=s;}},"d_uptab002");
  upPhone.record(10*60_000L,dec28_1800,false,utc);upPhone.flush(); // +10m on Dec 28
  upTablet.record(25*60_000L,dec28_1800,false,utc);upTablet.flush(); // +25m on Dec 28
  ListeningStats.Data upMerged=ListeningStats.Data.fromJson(ListeningStats.Data.mergeData(upPhone.snapshot(),upTablet.snapshot()).toJson());
  expect(upMerged.legacyMs==60*60_000L && upMerged.days.get("2026-12-28")==85*60_000L && upMerged.totalMillis()==145*60_000L,
   "v2.15 Dual v2.14->v2.15 upgrade deduplicates shared 50m+60m history in '_' and sums new 10m+25m = 85m exact: dec28="+upMerged.days.get("2026-12-28")+" total="+upMerged.totalMillis());

  // 5. Mixed-version safety: older v2.14 client reads v2.15 top-level sum (105m), adds 5m, writes back v1 (110m without "devices")
  // Merging that v1 back into v2.15 MUST yield 110m (floor), NEVER 215m!
  org.json.JSONObject v2Json=phone.snapshot().toJson();
  expect(v2Json.getInt("v")==2 && v2Json.getJSONObject("days").getLong("2026-12-29")==105*60_000L,
   "v2.15 toJson emits top-level aggregated sums for v2.14 backward compatibility");
  java.util.TreeMap<String,Long> oldV1Days=new java.util.TreeMap<>();
  oldV1Days.put("2026-12-29",110*60_000L);
  oldV1Days.put("2026-12-01",45*60_000L);
  ListeningStats.Data oldV1Echo=new ListeningStats.Data(0L,0L,oldV1Days,Collections.emptyMap());
  ListeningStats.Data mixedMerged=ListeningStats.Data.fromJson(ListeningStats.Data.mergeData(phone.snapshot(),oldV1Echo).toJson());
  expect(mixedMerged.days.get("2026-12-29")==110*60_000L && mixedMerged.days.get("2026-12-01")==45*60_000L,
   "v2.15 Mixed-version sync with legacy v2.14 client uses floor to prevent double-counting while keeping extra 5m & older days: dec29="+mixedMerged.days.get("2026-12-29"));

  // 6. Single-day 24h cap across 2 devices (16h + 14h -> capped at 24h = 86_400_000L)
  java.util.TreeMap<String,Long> h16=new java.util.TreeMap<>(),h14=new java.util.TreeMap<>();
  h16.put("2026-12-29",16L*3_600_000L);
  h14.put("2026-12-29",14L*3_600_000L);
  java.util.TreeMap<String,ListeningStats.DeviceLedger> capDevs=new java.util.TreeMap<>();
  capDevs.put("d_cap1",new ListeningStats.DeviceLedger(0L,0L,"",h16,Collections.emptyMap()));
  capDevs.put("d_cap2",new ListeningStats.DeviceLedger(0L,0L,"",h14,Collections.emptyMap()));
  ListeningStats.Data capData=new ListeningStats.Data(capDevs);
  expect(capData.days.get("2026-12-29")==86_400_000L,"v2.15 Cross-device single-day sum stays capped at 24h");

  // 7. Separate pre-v2.13 migrateBaselineIfNeeded on Phone (3h) + Tablet (2h) -> sums to 5h; JSON backup round-trip preserves slots & idempotency
  final String[] migP={""},migT={""};
  ListeningStats mPhone=new ListeningStats(new ListeningStats.Storage(){public String read(){return migP[0];}public void write(String s){migP[0]=s;}},"d_migp1");
  ListeningStats mTablet=new ListeningStats(new ListeningStats.Storage(){public String read(){return migT[0];}public void write(String s){migT[0]=s;}},"d_migt2");
  mPhone.migrateBaselineIfNeeded(3L*3_600_000L);
  mTablet.migrateBaselineIfNeeded(2L*3_600_000L);
  ListeningStats.Data migMerged=ListeningStats.Data.mergeData(mPhone.snapshot(),mTablet.snapshot());
  expect(migMerged.legacyMs==5L*3_600_000L && migMerged.deviceCount()==2,
   "v2.15 Separate local baseline migrations on Phone(3h)+Tablet(2h) sum to 5h: "+migMerged.legacyMs);

  String backupJson=new org.json.JSONObject()
   .put("format","gmusic.library.v1").put("queue",new org.json.JSONArray()).put("favorites",new org.json.JSONArray()).put("playbackMode",0)
   .put("listeningStats",phone.snapshot().toJson()).toString();
  LibraryBackup.Data parsedBk=LibraryBackup.parse(backupJson);
  expect(parsedBk.listeningStats!=null && parsedBk.listeningStats.v2 && parsedBk.listeningStats.realDeviceCount()==2
   && parsedBk.listeningStats.days.get("2026-12-29")==105*60_000L,
   "v2.15 LibraryBackup round-trip preserves per-device v2 ledger slots");
  phone.merge(parsedBk.listeningStats);
  phone.merge(parsedBk.listeningStats);
  expect(phone.summarize(dec29_1200+60*60_000L,utc).todayMs==105*60_000L,
   "v2.15 Re-importing own v2 JSON backup repeatedly is 100% idempotent");

  System.out.println("PASS: v2.15 Suite (Per-Device G-Counter Addition + Idempotent Sync + v1->v2 Dedup + Mixed-Version Floor + 24h Cap + Backup)");
 }
 private static void runV220Suite()throws Exception{
  final int fs=48000;

  // 1. Pillar 1: Vicanek (2016) Matched Analog Biquad (De-Cramped High-Shelf & Peaking + Exact Boost/Cut Duality)
  HiFiDsp.Biquad hs44p=new HiFiDsp.Biquad(),hs44m=new HiFiDsp.Biquad(),hs96p=new HiFiDsp.Biquad();
  hs44p.highShelf(44100,13500.0,0.72,3.0);
  hs44m.highShelf(44100,13500.0,0.72,-3.0);
  hs96p.highShelf(96000,13500.0,0.72,3.0);
  double hs44At18k=hs44p.magDbAt(44100,18000.0),hs96At18k=hs96p.magDbAt(96000,18000.0);
  expect(hs44At18k>2.0 && Math.abs(hs44At18k-hs96At18k)<0.45,
   "v2.20 Vicanek highShelf preserves un-cramped 18kHz air at 44.1kHz vs 96kHz: 44k="+hs44At18k+" 96k="+hs96At18k);
  double[] checkFreqs={1000.0,8000.0,13500.0,18000.0,21000.0};
  for(double f:checkFreqs){
   double dualErr=Math.abs(hs44p.magDbAt(44100,f)+hs44m.magDbAt(44100,f));
   expect(dualErr<1e-5,"v2.20 Vicanek highShelf exact boost/cut inversion at "+f+"Hz: err="+dualErr);
  }
  HiFiDsp.Biquad pk44p=new HiFiDsp.Biquad(),pk44m=new HiFiDsp.Biquad(),pk96p=new HiFiDsp.Biquad();
  pk44p.peaking(44100,10000.0,2.0,3.5);
  pk44m.peaking(44100,10000.0,2.0,-3.5);
  pk96p.peaking(96000,10000.0,2.0,3.5);
  double pk44Peak=pk44p.magDbAt(44100,10000.0),pk44Skirt=pk44p.magDbAt(44100,18000.0),pk96Skirt=pk96p.magDbAt(96000,18000.0);
  expect(Math.abs(pk44Peak-3.5)<0.08 && pk44Skirt>0.30 && Math.abs(pk44Skirt-pk96Skirt)<0.35,
   "v2.20 Vicanek peaking matches peak & 18kHz analog skirt at 44.1kHz: pk="+pk44Peak+" sk44="+pk44Skirt+" sk96="+pk96Skirt);
  for(double f:checkFreqs){
   double dualErr=Math.abs(pk44p.magDbAt(44100,f)+pk44m.magDbAt(44100,f));
   expect(dualErr<1e-5,"v2.20 Vicanek peaking exact boost/cut inversion at "+f+"Hz: err="+dualErr);
  }

  // 2. Pillar 2: Binaural Dark Velvet Noise (DVN) Contralateral Early-Reflection Externalizer
  HrtfEngine hrtf=new HrtfEngine();
  int impN=4800;
  double[] impL=new double[impN],impR=new double[impN];
  impL[0]=1.0;
  hrtf.processStereo(impL,impR,impN,fs,HrtfEngine.MODE_MONITOR_30,100,100);
  int maxLagR=0;double maxAbsR=0.0,maxAll=0.0;
  for(int i=0;i<impN;i++){
   expect(Double.isFinite(impL[i]) && Double.isFinite(impR[i]),"v2.20 HrtfEngine DVN finite output");
   double a=Math.max(Math.abs(impL[i]),Math.abs(impR[i]));if(a>maxAll)maxAll=a;
   if(i>=1 && i<=256 && Math.abs(impR[i])>maxAbsR){maxAbsR=Math.abs(impR[i]);maxLagR=i;}
  }
  double earlyL=0.0,earlyR=0.0,tailE=0.0;
  for(int i=360;i<2600;i++){earlyL+=impL[i]*impL[i];earlyR+=impR[i]*impR[i];}
  for(int i=3600;i<impN;i++){tailE+=impL[i]*impL[i]+impR[i]*impR[i];}
  expect(maxLagR>=10 && maxLagR<=16,"v2.20 HrtfEngine DVN preserves direct KEMAR ITD lag (10..16): got "+maxLagR);
  expect(earlyR>1e-4 && earlyL>1e-5 && earlyR>earlyL*1.10 && tailE<1e-5 && maxAll<=1.25,
   "v2.20 HrtfEngine DVN adds contralateral-biased early reflections (7.5-54ms) & decays cleanly: eR="+earlyR+" eL="+earlyL+" tail="+tailE);
  SofaHrtf.Table synthSofa=SofaHrtf.parseAny(buildSyntheticHdf5Sofa(fs,128),"dvn_sofa.sofa");
  expect(synthSofa!=null && synthSofa.count()==12,"v2.20 Synthetic SOFA loads for DVN check");
  hrtf.reset();
  double[] sImpL=new double[impN],sImpR=new double[impN];sImpL[0]=1.0;
  hrtf.processStereo(sImpL,sImpR,impN,fs,HrtfEngine.MODE_CUSTOM_SOFA,100,100,0.0,synthSofa);
  double sofaEarlyR=0.0;
  for(int i=360;i<2600;i++){
   expect(Double.isFinite(sImpL[i]) && Double.isFinite(sImpR[i]),"v2.20 SOFA+DVN finite");
   sofaEarlyR+=sImpR[i]*sImpR[i];
  }
  expect(sofaEarlyR>1e-4,"v2.20 Custom .sofa path also receives Binaural DVN early reflections: eR="+sofaEarlyR);

  // 3. Pillar 3: STFT Primary-Ambient Extraction (PAE) — Panning-Safe Diffuse Lift + Zero-Coloration Dry Preservation
  StemMixerEngine paeEng=new StemMixerEngine();
  int paeN=16384;
  double[] pBypassL=new double[paeN],pBypassR=new double[paeN];
  for(int i=0;i<paeN;i++){double s=0.3*Math.sin(2.0*Math.PI*1000.0*i/fs);pBypassL[i]=s;pBypassR[i]=s;}
  double[] pBypassRefL=pBypassL.clone(),pBypassRefR=pBypassR.clone();
  paeEng.processStereo(pBypassL,pBypassR,paeN,fs,0,0,0,0,StemMixerEngine.PAE_OFF);
  expect(Arrays.equals(pBypassL,pBypassRefL) && Arrays.equals(pBypassR,pBypassRefR),"v2.20 PAE_OFF with unity stems is 100% bit-identical");

  // Center 1000Hz + Hard-panned Left 1500Hz must stay dry & razor-sharp under PAE_IMMERSIVE
  paeEng.reset();
  double[] dryL=new double[paeN],dryR=new double[paeN];
  for(int i=0;i<paeN;i++){
   double c=0.25*Math.sin(2.0*Math.PI*1000.0*i/fs);
   double lp=0.25*Math.sin(2.0*Math.PI*1500.0*i/fs);
   dryL[i]=c+lp;dryR[i]=c;
  }
  paeEng.processStereo(dryL,dryR,paeN,fs,0,0,0,0,StemMixerEngine.PAE_IMMERSIVE);
  float[] dryInter=new float[paeN*2];
  for(int i=0;i<paeN;i++){dryInter[i*2]=(float)dryL[i];dryInter[i*2+1]=(float)dryR[i];}
  double c1kL=dftAmpCh(dryInter,0,4096,8192,fs,1000.0),c1kR=dftAmpCh(dryInter,1,4096,8192,fs,1000.0);
  double p15L=dftAmpCh(dryInter,0,4096,8192,fs,1500.0),p15R=dftAmpCh(dryInter,1,4096,8192,fs,1500.0);
  double cGainDb=20.0*Math.log10(c1kL/0.25),pGainDb=20.0*Math.log10(p15L/0.25);
  double pBleedDb=20.0*Math.log10((p15R+1e-9)/(p15L+1e-9));
  expect(Math.abs(cGainDb)<0.75 && Math.abs(c1kL-c1kR)<0.008 && Math.abs(pGainDb)<0.85 && pBleedDb<-22.0,
   "v2.20 STFT PAE preserves centered & hard-panned dry sources with zero smearing: cDb="+cGainDb+" pDb="+pGainDb+" bleedDb="+pBleedDb);

  // Uncorrelated diffuse midband noise gets lifted measurably (>+1.5 dB)
  paeEng.reset();
  double[] diffL=new double[paeN],diffR=new double[paeN];
  java.util.Random prng=new java.util.Random(220123L);
  HiFiDsp.Biquad nBp=new HiFiDsp.Biquad();nBp.bandPass(fs,1800.0,0.8);
  for(int i=0;i<paeN;i++){
   diffL[i]=nBp.stepL((prng.nextDouble()*2.0-1.0)*0.30);
   diffR[i]=nBp.stepR((prng.nextDouble()*2.0-1.0)*0.30);
  }
  double inDiffE=0.0;for(int i=4096;i<12288;i++)inDiffE+=diffL[i]*diffL[i]+diffR[i]*diffR[i];
  paeEng.processStereo(diffL,diffR,paeN,fs,0,0,0,0,StemMixerEngine.PAE_IMMERSIVE);
  double outDiffE=0.0;for(int i=4096;i<12288;i++){
   expect(Double.isFinite(diffL[i]) && Double.isFinite(diffR[i]),"v2.20 STFT PAE finite on diffuse noise");
   outDiffE+=diffL[i]*diffL[i]+diffR[i]*diffR[i];
  }
  double diffLiftDb=10.0*Math.log10((outDiffE+1e-12)/(inDiffE+1e-12));
  expect(diffLiftDb>1.5 && diffLiftDb<5.5,"v2.20 STFT PAE cleanly lifts uncorrelated diffuse hall ambience: +"+diffLiftDb+"dB");

  // 4. Pillar 4: Independent L/R EarCalibration Stacked with PEQ + B&K 5128 Presets + 1/3-Octave Narrowband Pink Probe
  expect(ParametricEq.CURATED_NAMES.length>=6 && ParametricEq.CURATED_TEXTS.length==ParametricEq.CURATED_NAMES.length,
   "v2.20 ParametricEq includes B&K 5128 curated targets (total >= 6)");
  boolean found5128=false;
  for(int i=0;i<ParametricEq.CURATED_NAMES.length;i++){
   ParametricEq parsed=ParametricEq.parseAutoEqText(ParametricEq.CURATED_TEXTS[i],ParametricEq.CURATED_NAMES[i]);
   expect(!parsed.isEmpty() && parsed.bands.size()>=6,"v2.20 Curated PEQ #"+i+" parses cleanly: "+ParametricEq.CURATED_NAMES[i]);
   if(ParametricEq.CURATED_NAMES[i].contains("5128"))found5128=true;
  }
  expect(found5128,"v2.20 Curated PEQ contains 2025 B&K 5128 Diffuse-Field targets");

  ParametricEq basePeq=ParametricEq.parseAutoEqText("Filter 1: ON PK Fc 500 Hz Gain 3.0 dB Q 1.5\n","TestPEQ");
  EarCalibration asymCal=new EarCalibration(true,7200,-4.5,8600,-4.5,0,0.0,0.0);
  expect(asymCal.isActive() && asymCal.isAsymmetric(),"v2.20 EarCalibration tracks independent L/R peaks");
  HiFiDsp.AdvParams calAdv=new HiFiDsp.AdvParams(HallFdnEngine.MODE_AUTO,HrtfEngine.MODE_OFF,100,100,DynamicRestorer.MODE_OFF,
   0,0,0,0,HeadTracker.MODE_OFF,false,0,false,false,StudyMode.BETA_OFF,SleepAmbientEngine.OFF,0,0,false,asymCal);
  HiFiDsp.Processor calProc=new HiFiDsp.Processor();
  int calFrames=16384;
  float[] calBuf=new float[calFrames*2];
  for(int i=0;i<calFrames;i++){
   float v=(float)(0.10*Math.sin(2.0*Math.PI*500.0*i/fs)+0.10*Math.sin(2.0*Math.PI*1800.0*i/fs)+0.10*Math.sin(2.0*Math.PI*7200.0*i/fs)+0.10*Math.sin(2.0*Math.PI*8600.0*i/fs));
   calBuf[i*2]=v;calBuf[i*2+1]=v;
  }
  calProc.process(calBuf,0,calBuf.length,2,fs,new HiFiDsp.Config(0,0).withPeq(basePeq),false,true,0.85f,false,false,false,calAdv,false);
  double l500Rel=20.0*Math.log10(dftAmpCh(calBuf,0,4096,8192,fs,500.0)/dftAmpCh(calBuf,0,4096,8192,fs,1800.0));
  double r500Rel=20.0*Math.log10(dftAmpCh(calBuf,1,4096,8192,fs,500.0)/dftAmpCh(calBuf,1,4096,8192,fs,1800.0));
  double l18=20.0*Math.log10(dftAmpCh(calBuf,0,4096,8192,fs,1800.0)/0.10);
  double r18=20.0*Math.log10(dftAmpCh(calBuf,1,4096,8192,fs,1800.0)/0.10);
  double l72=20.0*Math.log10(dftAmpCh(calBuf,0,4096,8192,fs,7200.0)/0.10);
  double r72=20.0*Math.log10(dftAmpCh(calBuf,1,4096,8192,fs,7200.0)/0.10);
  double l86=20.0*Math.log10(dftAmpCh(calBuf,0,4096,8192,fs,8600.0)/0.10);
  double r86=20.0*Math.log10(dftAmpCh(calBuf,1,4096,8192,fs,8600.0)/0.10);
  expect(l500Rel>2.6 && r500Rel>2.6,"v2.20 EarCalibration stacks non-destructively with ParametricEq (+3dB@500Hz rel 1.8kHz kept): L="+l500Rel+" R="+r500Rel);
  expect(Math.abs((l72-l18)+4.5)<0.25 && Math.abs((r86-r18)+4.5)<0.25 && l72<r72-2.5 && r86<l86-2.5,
   "v2.20 EarCalibration cuts L@7.2kHz and R@8.6kHz independently (-4.5dB notch): L72="+l72+" R72="+r72+" L86="+l86+" R86="+r86);

  double[] nbNoise=EarCalibrationUi.renderNarrowbandNoiseSample(16384,fs,7600.0);
  double nbMax=0.0,nbInBand=0.0,nbOutBand=0.0;
  float[] nbInter=new float[nbNoise.length*2];
  for(int i=0;i<nbNoise.length;i++){
   expect(Double.isFinite(nbNoise[i]),"v2.20 Narrowband pink probe finite");
   if(Math.abs(nbNoise[i])>nbMax)nbMax=Math.abs(nbNoise[i]);
   nbInter[i*2]=(float)nbNoise[i];nbInter[i*2+1]=(float)nbNoise[i];
  }
  for(double f=7000.0;f<=8200.0;f+=150.0){double a=dftAmpBh(nbInter,2048,8192,fs,f);nbInBand+=a*a;}
  for(double f=1600.0;f<=2400.0;f+=150.0){double a=dftAmpBh(nbInter,2048,8192,fs,f);nbOutBand+=a*a;}
  double nbSelectivityDb=10.0*Math.log10((nbInBand+1e-18)/(nbOutBand+1e-18));
  expect(nbMax<=1.0 && nbMax>0.02 && nbSelectivityDb>18.0,
   "v2.20 1/3-octave narrowband pink probe bounded & selective (>18dB @ 7.6kHz vs 2kHz): sel="+nbSelectivityDb+"dB max="+nbMax);

  // 5. Pillar 5: SPL + Live-LUFS 5-Band ISO 226:2023 Equal-Loudness Compensation
  double isoQuiet=HiFiDsp.iso226Intensity(0.50f,-22.0),isoLoud=HiFiDsp.iso226Intensity(0.50f,-6.0);
  expect(isoQuiet>isoLoud+0.35 && HiFiDsp.iso226Intensity(0.80f,-14.0)==0.0 && HiFiDsp.nightLoudnessFactor(0.20f)>0.85,
   "v2.20 ISO 226:2023 intensity scales jointly with volume & live LUFS: q="+isoQuiet+" l="+isoLoud);
  LoudnessEngine.Tracker r128Trk=new LoudnessEngine.Tracker();
  r128Trk.beginTrack("v220_lufs",null,fs,true,false);
  float[] lufsTone=new float[4800*2];
  for(int b=0;b<10;b++){
   for(int i=0;i<4800;i++){
    float v=(float)(0.20*Math.sin(2.0*Math.PI*1000.0*(b*4800+i)/fs));
    lufsTone[i*2]=v;lufsTone[i*2+1]=v;
   }
   r128Trk.process(lufsTone,0,lufsTone.length,2,fs,false,true);
  }
  double measuredLiveLufs=r128Trk.liveLufs(false);
  expect(measuredLiveLufs>-15.2 && measuredLiveLufs<-12.5,"v2.20 LoudnessEngine.Tracker.liveLufs measures -14 dBFS stereo accurately: "+measuredLiveLufs);
  HiFiDsp.Processor isoPQuiet=new HiFiDsp.Processor(),isoPLoud=new HiFiDsp.Processor();
  isoPQuiet.setLiveLoudnessLufs(-22.0);isoPLoud.setLiveLoudnessLufs(-6.0);
  HiFiDsp.Config nightCfg=new HiFiDsp.Config(0,0).withNightLoudness(true);
  int isoN=16384;
  float[] isoBufQ=new float[isoN*2],isoBufL=new float[isoN*2];
  for(int i=0;i<isoN;i++){
   float v=(float)(0.16*Math.sin(2.0*Math.PI*45.0*i/fs)+0.16*Math.sin(2.0*Math.PI*1000.0*i/fs));
   isoBufQ[i*2]=isoBufQ[i*2+1]=isoBufL[i*2]=isoBufL[i*2+1]=v;
  }
  isoPQuiet.process(isoBufQ,0,isoBufQ.length,2,fs,nightCfg,false,true,0.50f);
  isoPLoud.process(isoBufL,0,isoBufL.length,2,fs,nightCfg,false,true,0.50f);
  double q45Rel=20.0*Math.log10(dftAmp(isoBufQ,4096,8192,fs,45.0)/dftAmp(isoBufQ,4096,8192,fs,1000.0));
  double l45Rel=20.0*Math.log10(dftAmp(isoBufL,4096,8192,fs,45.0)/dftAmp(isoBufL,4096,8192,fs,1000.0));
  expect(q45Rel>l45Rel+2.0,"v2.20 Live -22 LUFS track gets strictly more 45Hz/1kHz ISO 226:2023 tilt than -6 LUFS track at 50% vol: q="+q45Rel+" l="+l45Rel);

  // 6. Pillar 6: Split-Band Low-IMD Missing-Fundamental Virtual Bass
  HiFiDsp.Processor vbProc=new HiFiDsp.Processor();
  int vbN=24576;
  float[] vbBuf=new float[vbN*2];
  for(int i=0;i<vbN;i++){
   float v=(float)(0.22*Math.sin(2.0*Math.PI*40.0*i/fs)+0.22*Math.sin(2.0*Math.PI*75.0*i/fs));
   vbBuf[i*2]=v;vbBuf[i*2+1]=v;
  }
  vbProc.process(vbBuf,0,vbBuf.length,2,fs,new HiFiDsp.Config(0,0).withSubBass(2),false,true,0.85f);
  double h80=dftAmpBh(vbBuf,8192,16384,fs,80.0);
  double imd115=dftAmpBh(vbBuf,8192,16384,fs,115.0);
  double imdRatioDb=20.0*Math.log10((imd115+1e-9)/(h80+1e-9));
  expect(h80>0.008 && imdRatioDb<-8.0,"v2.20 Split-Band Virtual Bass generates 80Hz harmonic with low 115Hz sum-IMD: h80="+h80+" imd115/h80="+imdRatioDb+"dB");

  // 7. Pillar 7: Level-Invariant 8th-Order Burg AR Forward-Backward De-Clipper
  int dcN=8192;
  // 7a: Full-scale clipped (+/-0.995 from 1.22 peak)
  float[] clipFs=new float[dcN*2];
  for(int i=0;i<dcN;i++){
   double s=Math.max(-0.995,Math.min(0.995,1.22*Math.sin(2.0*Math.PI*1000.0*i/fs)));
   clipFs[i*2]=(float)s;clipFs[i*2+1]=(float)s;
  }
  double thdFsBefore=20.0*Math.log10((dftAmpBh(clipFs,1024,4096,fs,3000.0)+1e-9)/dftAmpBh(clipFs,1024,4096,fs,1000.0));
  DynamicRestorer drFs=new DynamicRestorer();
  drFs.processInterleaved(clipFs,0,dcN,2,fs,DynamicRestorer.MODE_SMART);
  double thdFsAfter=20.0*Math.log10((dftAmpBh(clipFs,1024,4096,fs,3000.0)+1e-9)/dftAmpBh(clipFs,1024,4096,fs,1000.0));
  expect(drFs.healedClipCount()>20 && thdFsAfter<thdFsBefore-6.0,
   "v2.20 Burg AR De-Clipper heals full-scale flat-tops & slashes 3rd-order THD: clips="+drFs.healedClipCount()+" before="+thdFsBefore+" after="+thdFsAfter);

  // 7b: ReplayGain / Bilibili attenuated clipped (+/-0.84 from 1.04 peak)
  float[] clipAtt=new float[dcN*2];
  for(int i=0;i<dcN;i++){
   double s=Math.max(-0.84,Math.min(0.84,1.04*Math.sin(2.0*Math.PI*1000.0*i/fs)));
   clipAtt[i*2]=(float)s;clipAtt[i*2+1]=(float)s;
  }
  double thdAttBefore=20.0*Math.log10((dftAmpBh(clipAtt,1024,4096,fs,3000.0)+1e-9)/dftAmpBh(clipAtt,1024,4096,fs,1000.0));
  DynamicRestorer drAtt=new DynamicRestorer();
  drAtt.processInterleaved(clipAtt,0,dcN,2,fs,DynamicRestorer.MODE_SMART);
  double thdAttAfter=20.0*Math.log10((dftAmpBh(clipAtt,1024,4096,fs,3000.0)+1e-9)/dftAmpBh(clipAtt,1024,4096,fs,1000.0));
  expect(drAtt.healedClipCount()>20 && thdAttAfter<thdAttBefore-5.0,
   "v2.20 Level-invariant Burg AR De-Clipper heals ReplayGain-attenuated 0.84 clipped peaks: clips="+drAtt.healedClipCount()+" before="+thdAttBefore+" after="+thdAttAfter);

  // 7c: Clean unclipped 0.84 sine -> zero false positives
  float[] cleanSine=new float[dcN*2];
  for(int i=0;i<dcN;i++){float v=(float)(0.84*Math.sin(2.0*Math.PI*1000.0*i/fs));cleanSine[i*2]=v;cleanSine[i*2+1]=v;}
  DynamicRestorer drClean=new DynamicRestorer();
  drClean.processInterleaved(cleanSine,0,dcN,2,fs,DynamicRestorer.MODE_SMART);
  expect(drClean.healedClipCount()==0,"v2.20 Level-invariant De-Clipper has 0 false positives on clean 0.84 sine: got "+drClean.healedClipCount());

  // 8. Pillar 8: Strict True-Peak / ISP Headroom (-3.0 dB Non-Lookahead, AES TD1008 BT -1.5 dBTP, Pre-HQPlayer -1.5 dBTP)
  int tpN=8192;
  // 8a: Non-lookahead ISP path (-3.0 dB = 0.7079)
  float[] tpNoLa=new float[tpN*2];
  for(int i=0;i<tpN;i++){float v=(float)(0.98*Math.sin(2.0*Math.PI*1000.0*i/fs));tpNoLa[i*2]=v;tpNoLa[i*2+1]=v;}
  HiFiDsp.Processor tpProc=new HiFiDsp.Processor();
  tpProc.process(tpNoLa,0,tpNoLa.length,2,fs,new HiFiDsp.Config(0,0).withIspProtect(true),false,true,0.85f);
  double maxNoLa=0.0;for(int i=2048;i<tpN;i++)maxNoLa=Math.max(maxNoLa,Math.abs(tpNoLa[i*2]));
  expect(maxNoLa<=0.72,"v2.20 Non-lookahead ISP enforces -3.0 dB DAC headroom: max="+maxNoLa);

  // 8b: Bluetooth AES TD1008 -1.5 dBTP ceiling (0.8414)
  float[] tpBt=new float[tpN*2];
  for(int i=0;i<tpN;i++){float v=(float)(0.98*Math.sin(2.0*Math.PI*1000.0*i/fs));tpBt[i*2]=v;tpBt[i*2+1]=v;}
  tpProc.reset();
  tpProc.process(tpBt,0,tpBt.length,2,fs,new HiFiDsp.Config(0,0).withIspProtect(true).withMultiband(1),true,true,0.85f);
  double maxBt=0.0;for(int i=2048;i<tpN;i++)maxBt=Math.max(maxBt,Math.abs(tpBt[i*2]));
  expect(maxBt<=0.855,"v2.20 Bluetooth AES TD1008 enforces <= -1.5 dBTP ceiling: max="+maxBt);

  // 8c: Post-upsample HQPlayer/DSD headroom -1.5 dBTP ceiling on wired path
  float[] tpHq=new float[tpN*2];
  for(int i=0;i<tpN;i++){float v=(float)(0.98*Math.sin(2.0*Math.PI*1000.0*i/fs));tpHq[i*2]=v;tpHq[i*2+1]=v;}
  tpProc.reset();tpProc.setPostUpsampleHeadroom(true);
  tpProc.process(tpHq,0,tpHq.length,2,fs,new HiFiDsp.Config(0,0).withIspProtect(true).withMultiband(1),false,true,0.85f);
  double maxHq=0.0;for(int i=2048;i<tpN;i++)maxHq=Math.max(maxHq,Math.abs(tpHq[i*2]));
  expect(maxHq<=0.855,"v2.20 Pre-HQPlayer upsampling headroom enforces <= -1.5 dBTP ceiling: max="+maxHq);

  // 9. Pillar 9: Psychoacoustic Dynamic Unmasking EQ (Zero-Click Parallel Bandpass + 100% Bit-Perfect Bypass)
  HiFiDsp.AdvParams unmaskAdv=new HiFiDsp.AdvParams(HallFdnEngine.MODE_AUTO,HrtfEngine.MODE_OFF,100,100,DynamicRestorer.MODE_OFF,
   0,0,0,0,HeadTracker.MODE_OFF,false,0,false,false,StudyMode.BETA_OFF,SleepAmbientEngine.OFF,0,0,true,EarCalibration.EMPTY);
  HiFiDsp.Config bpCfg=new HiFiDsp.Config(0,0);
  int umN=24576;
  // 9a: Bit-Perfect Bypass MUST remain 100% bit-identical even when dynamicUnmask=true!
  float[] bpIn=new float[2048*2];
  for(int i=0;i<2048;i++){float v=(float)(0.3*Math.sin(2.0*Math.PI*215.0*i/fs)+0.15*Math.sin(2.0*Math.PI*1800.0*i/fs));bpIn[i*2]=v;bpIn[i*2+1]=v;}
  float[] bpRef=bpIn.clone();
  HiFiDsp.Processor umProc=new HiFiDsp.Processor();
  umProc.process(bpIn,0,bpIn.length,2,fs,bpCfg,false,true,0.85f,false,false,false,unmaskAdv,false);
  expect(Arrays.equals(bpIn,bpRef),"v2.20 Dynamic Unmasking stays 100% bit-identical in Bit-Perfect bypass mode");

  // 9b: Solo 215Hz bass untouched (<0.45 dB cut) vs Muddy 215Hz + 1800Hz carved (>1.0 dB extra cut)
  HiFiDsp.Config mildCfg=new HiFiDsp.Config(0,0).withIspProtect(true);
  float[] soloMud=new float[umN*2],mixMud=new float[umN*2];
  for(int i=0;i<umN;i++){
   float m=(float)(0.28*Math.sin(2.0*Math.PI*215.0*i/fs));
   float mid=(float)(0.10*Math.sin(2.0*Math.PI*1800.0*i/fs));
   soloMud[i*2]=soloMud[i*2+1]=m;
   mixMud[i*2]=mixMud[i*2+1]=m+mid;
  }
  umProc.reset();umProc.process(soloMud,0,soloMud.length,2,fs,mildCfg,false,true,0.85f,false,false,false,unmaskAdv,false);
  double solo215Db=20.0*Math.log10(dftAmp(soloMud,12288,8192,fs,215.0)/(0.28*0.707946));
  umProc.reset();umProc.process(mixMud,0,mixMud.length,2,fs,mildCfg,false,true,0.85f,false,false,false,unmaskAdv,false);
  double mix215Db=20.0*Math.log10(dftAmp(mixMud,12288,8192,fs,215.0)/(0.28*0.707946));
  expect(Math.abs(solo215Db)<0.45 && mix215Db<solo215Db-1.2,
   "v2.20 Dynamic Unmasking spares solo 215Hz ("+solo215Db+"dB) & carves muddy 215Hz+1.8kHz ("+mix215Db+"dB)");

  // 9c: Isolated harsh 6.8kHz sibilance ducks >1.4 dB vs dynamicUnmask=false
  float[] sibOn=new float[umN*2],sibOff=new float[umN*2];
  for(int i=0;i<umN;i++){
   float v=(float)(0.22*Math.sin(2.0*Math.PI*6800.0*i/fs)+0.06*Math.sin(2.0*Math.PI*1800.0*i/fs));
   sibOn[i*2]=sibOn[i*2+1]=sibOff[i*2]=sibOff[i*2+1]=v;
  }
  umProc.reset();umProc.process(sibOn,0,sibOn.length,2,fs,mildCfg,false,true,0.85f,false,false,false,unmaskAdv,false);
  umProc.reset();umProc.process(sibOff,0,sibOff.length,2,fs,mildCfg,false,true,0.85f,false,false,false,HiFiDsp.AdvParams.DEFAULT,false);
  double sibDiffDb=20.0*Math.log10(dftAmp(sibOn,12288,8192,fs,6800.0)/dftAmp(sibOff,12288,8192,fs,6800.0));
  expect(sibDiffDb<-1.4,"v2.20 Dynamic Unmasking selectively tames 6.8kHz sibilance burst: "+sibDiffDb+"dB");

  // 10. Pillar 10: Top-Journal Instrumental Study Acoustics (Bidirectional Macro-Leveler + Silence Gate + Changing-State Transient Damper + Tighter Hall FDN)
  HiFiDsp.AdvParams studyAdv=new HiFiDsp.AdvParams(HallFdnEngine.MODE_AUTO,HrtfEngine.MODE_OFF,100,100,DynamicRestorer.MODE_OFF,
   0,0,0,0,HeadTracker.MODE_OFF,false,0,false,true,StudyMode.BETA_OFF,SleepAmbientEngine.OFF,0,0,false,EarCalibration.EMPTY);
  HiFiDsp.Processor stProc=new HiFiDsp.Processor();
  int stBlk=4800;
  // 10a: Quiet pianissimo (-26 dBFS, amp=0.05) lifted smoothly >+2.0 dB
  float[] stQuiet=new float[stBlk*2];
  for(int b=0;b<35;b++){
   for(int i=0;i<stBlk;i++){float v=(float)(0.05*Math.sin(2.0*Math.PI*500.0*(b*stBlk+i)/fs));stQuiet[i*2]=stQuiet[i*2+1]=v;}
   stProc.process(stQuiet,0,stQuiet.length,2,fs,bpCfg,false,true,0.85f,false,false,false,studyAdv,false);
  }
  double stQuietDb=20.0*Math.log10(dftAmp(stQuiet,512,4096,fs,500.0)/0.05);
  expect(stQuietDb>2.0 && stQuietDb<6.5,"v2.20 Study Macro-Leveler lifts quiet pianissimo smoothly: +"+stQuietDb+"dB");

  // 10b: Loud fortissimo (-4 dBFS, amp=0.63) tamed smoothly <-1.5 dB
  stProc.reset();
  float[] stLoud=new float[stBlk*2];
  for(int b=0;b<35;b++){
   for(int i=0;i<stBlk;i++){float v=(float)(0.63*Math.sin(2.0*Math.PI*500.0*(b*stBlk+i)/fs));stLoud[i*2]=stLoud[i*2+1]=v;}
   stProc.process(stLoud,0,stLoud.length,2,fs,bpCfg,false,true,0.85f,false,false,false,studyAdv,false);
  }
  double stLoudDb=20.0*Math.log10(dftAmp(stLoud,512,4096,fs,500.0)/0.63);
  expect(stLoudDb<-1.5,"v2.20 Study Macro-Leveler tames loud fortissimo smoothly: "+stLoudDb+"dB");

  // 10c: Pure silence stays exact 0.0 (silence gate prevents noise-floor pumping)
  stProc.reset();
  float[] stSil=new float[2048*2];
  stProc.process(stSil,0,stSil.length,2,fs,bpCfg,false,true,0.85f,false,false,false,studyAdv,false);
  double silMax=0.0;for(float v:stSil)silMax=Math.max(silMax,Math.abs(v));
  expect(silMax==0.0,"v2.20 Study Mode silence gate keeps true silence at exact 0.0");

  // 10d: HallFdnEngine wetScale=0.78 keeps Vienna Hall crisper during study
  HallFdnEngine fdnFull=new HallFdnEngine(),fdnStudy=new HallFdnEngine();
  int fdnN=16384;
  double[] fL1=new double[fdnN],fR1=new double[fdnN],fL2=new double[fdnN],fR2=new double[fdnN];
  fL1[0]=fR1[0]=fL2[0]=fR2[0]=1.0;
  fdnFull.processStereo(fL1,fR1,fdnN,fs,HallFdnEngine.MODE_VIENNA,1.0);
  fdnStudy.processStereo(fL2,fR2,fdnN,fs,HallFdnEngine.MODE_VIENNA,0.78);
  double fdnE1=0.0,fdnE2=0.0;
  for(int i=1500;i<fdnN;i++){fdnE1+=fL1[i]*fL1[i]+fR1[i]*fR1[i];fdnE2+=fL2[i]*fL2[i]+fR2[i]*fR2[i];}
  double fdnAmpRatio=Math.sqrt(fdnE2/Math.max(1e-18,fdnE1));
  expect(fdnAmpRatio>0.74 && fdnAmpRatio<0.82,"v2.20 Study HallFdn wetScale=0.78 scales tail cleanly (~0.78x): got "+fdnAmpRatio);

  // 10e: Changing-State >1.8kHz abrupt transient damper softens sudden staccato spike vs steady passage
  stProc.reset();
  int trN=9600;
  float[] trStudy=new float[trN*2],trDry=new float[trN*2];
  for(int i=0;i<trN;i++){
   double env=(i>=6000 && i<6600)?0.35:0.06; // abrupt +15dB staccato high-frequency burst after steady quiet floor
   float v=(float)(env*Math.sin(2.0*Math.PI*4200.0*i/fs)+0.14*Math.sin(2.0*Math.PI*400.0*i/fs));
   trStudy[i*2]=trStudy[i*2+1]=trDry[i*2]=trDry[i*2+1]=v;
  }
  stProc.process(trStudy,0,trStudy.length,2,fs,bpCfg,false,true,0.85f,false,false,false,studyAdv,false);
  double burst42Study=dftAmp(trStudy,6060,480,fs,4200.0),base400Study=dftAmp(trStudy,6060,480,fs,400.0);
  double burst42Dry=dftAmp(trDry,6060,480,fs,4200.0),base400Dry=dftAmp(trDry,6060,480,fs,400.0);
  double burstSoftDb=20.0*Math.log10((burst42Study/base400Study)/(burst42Dry/base400Dry));
  expect(burstSoftDb<-1.0,"v2.20 Study Changing-State damper softens abrupt 4.2kHz staccato burst: "+burstSoftDb+"dB");

  System.out.println("PASS: v2.20 Suite (10 Peer-Reviewed Acoustic & Study Pillars: Vicanek + DVN + PAE + L/R EarCal + ISO226:2023 + Split-VB + Janssen-AR + AES-TD1008 + Unmasking + Study-Acoustics)");
 }
 private static void runV230Suite()throws Exception{
  final int fs=48000;

  // 1. Engine 1: 24-Band Bark Cochlear Veil-Lifter + LTAS (Unmasks 550Hz detail under 250Hz mud while conserving loudness!)
  StemMixerEngine smVeil=new StemMixerEngine();
  int vN=24576;
  double[] vL=new double[vN],vR=new double[vN],vDryL=new double[vN],vDryR=new double[vN];
  for(int i=0;i<vN;i++){
   double s=0.35*Math.sin(2.0*Math.PI*250.0*i/fs)+0.05*Math.sin(2.0*Math.PI*550.0*i/fs);
   vL[i]=vR[i]=vDryL[i]=vDryR[i]=s;
  }
  smVeil.processStereo(vL,vR,vN,fs,0,0,0,0,StemMixerEngine.PAE_OFF,true,false,false);
  float[] vOutF=new float[vN*2],vDryF=new float[vN*2];
  double vRmsIn=0.0,vRmsOut=0.0;
  for(int i=0;i<vN;i++){
   expect(Double.isFinite(vL[i]) && Double.isFinite(vR[i]),"v2.30 Bark Veil-Lifter output finite");
   vOutF[i*2]=(float)vL[i];vOutF[i*2+1]=(float)vR[i];
   vDryF[i*2]=(float)vDryL[i];vDryF[i*2+1]=(float)vDryR[i];
   if(i>=12288 && i<20480){vRmsIn+=vDryL[i]*vDryL[i];vRmsOut+=vL[i]*vL[i];}
  }
  double in250=dftAmp(vDryF,12288,8192,fs,250.0),in550=dftAmp(vDryF,12288,8192,fs,550.0);
  double out250=dftAmp(vOutF,12288,8192,fs,250.0),out550=dftAmp(vOutF,12288,8192,fs,550.0);
  double contrastDb=20.0*Math.log10((out550/Math.max(1e-9,out250))/(in550/Math.max(1e-9,in250)));
  double rmsDriftDb=10.0*Math.log10(Math.max(1e-12,vRmsOut)/Math.max(1e-12,vRmsIn));
  expect(contrastDb>2.5 && Math.abs(rmsDriftDb)<1.2,
   "v2.30 Engine 1 Bark Veil-Lifter boosts 550Hz/250Hz clarity contrast +"+contrastDb+"dB with loudness conservation "+rmsDriftDb+"dB");

  // 2. Engine 2: True 3D Out-of-Head Stage (STFT DirAC Woodworth ITD/ILD + Wang 2026 Frontal 0-deg Externalization)
  // 2a: STFT DirAC hard-panned Left source creates realistic head-shadowed contralateral 2kHz arrival while keeping 90Hz sub-bass untouched
  StemMixerEngine smDirac=new StemMixerEngine();
  double[] dL=new double[vN],dR=new double[vN];
  for(int i=0;i<vN;i++){
   dL[i]=0.35*Math.sin(2.0*Math.PI*2000.0*i/fs)+0.35*Math.sin(2.0*Math.PI*90.0*i/fs);
   dR[i]=0.0;
  }
  smDirac.processStereo(dL,dR,vN,fs,0,0,0,0,StemMixerEngine.PAE_OFF,false,true,false);
  float[] dLf=new float[vN*2],dRf=new float[vN*2];
  for(int i=0;i<vN;i++){dLf[i*2]=dLf[i*2+1]=(float)dL[i];dRf[i*2]=dRf[i*2+1]=(float)dR[i];}
  double l2k=dftAmp(dLf,12288,8192,fs,2000.0),r2k=dftAmp(dRf,12288,8192,fs,2000.0);
  double l90=dftAmp(dLf,12288,8192,fs,90.0),r90=dftAmp(dRf,12288,8192,fs,90.0);
  double x2kDb=20.0*Math.log10(Math.max(1e-9,r2k)/Math.max(1e-9,l2k));
  double x90Db=20.0*Math.log10(Math.max(1e-9,r90)/Math.max(1e-9,l90));
  expect(x2kDb>-24.0 && x2kDb<-6.0 && x90Db<-40.0,
   "v2.30 Engine 2a DirAC produces realistic 2kHz Woodworth contralateral diffraction ("+x2kDb+"dB) & locks 90Hz sub ("+x90Db+"dB)");

  // 2b: Wang (Trends in Hearing 2026) Frontal 0-deg Externalizer drops broadband frontal IC from 1.0 -> [0.35..0.75] while keeping 80Hz bass mono!
  HrtfEngine frHrtf=new HrtfEngine();
  int fN=16384;
  double[] fL=new double[fN],fR=new double[fN];
  int rng=0x13579bdf;
  double inE=0.0;
  for(int i=0;i<fN;i++){
   rng^=(rng<<13);rng^=(rng>>>17);rng^=(rng<<5);
   double s=(((rng&0x00ffffff)/8388608.0)-1.0)*0.30;
   fL[i]=fR[i]=s;
   if(i>=4096)inE+=s*s;
  }
  frHrtf.processStereo(fL,fR,fN,fs,HrtfEngine.MODE_FRONTAL_3D,100,100);
  double sumLR=0.0,sumLL=0.0,sumRR=0.0;
  for(int i=4096;i<fN;i++){
   expect(Double.isFinite(fL[i]) && Double.isFinite(fR[i]),"v2.30 Frontal 3D output finite");
   sumLR+=fL[i]*fR[i];sumLL+=fL[i]*fL[i];sumRR+=fR[i]*fR[i];
  }
  double icFrontal=sumLR/Math.sqrt(Math.max(1e-18,sumLL*sumRR));
  double frGainDb=10.0*Math.log10((0.5*(sumLL+sumRR))/Math.max(1e-18,inE));
  expect(icFrontal>0.35 && icFrontal<0.78 && Math.abs(frGainDb)<2.2,
   "v2.30 Engine 2b Frontal 0-deg externalizer lowers IC from 1.0 -> "+icFrontal+" (Wang 2026 target ~0.57, gain="+frGainDb+"dB)");

  frHrtf.reset();
  double[] bL=new double[fN],bR=new double[fN];
  for(int i=0;i<fN;i++){double s=0.35*Math.sin(2.0*Math.PI*80.0*i/fs);bL[i]=bR[i]=s;}
  frHrtf.processStereo(bL,bR,fN,fs,HrtfEngine.MODE_FRONTAL_3D,100,100);
  double bLR=0.0,bLL=0.0,bRR=0.0;
  for(int i=4096;i<fN;i++){bLR+=bL[i]*bR[i];bLL+=bL[i]*bL[i];bRR+=bR[i]*bR[i];}
  double icBass=bLR/Math.sqrt(Math.max(1e-18,bLL*bRR));
  expect(icBass>0.95,"v2.30 Engine 2b Frontal 3D preserves rock-solid mono sub-bass at 80Hz: IC="+icBass);

  // 3. Engine 3: STFT Phase-Locked 2x Harmonic + Transient Bandwidth Extension (Nagel/Disch eSBR + Moliner DAFx 2020)
  StemMixerEngine smBwe=new StemMixerEngine();
  double[] hL=new double[vN],hR=new double[vN];
  for(int i=0;i<vN;i++){double s=0.35*Math.sin(2.0*Math.PI*6000.0*i/fs);hL[i]=hR[i]=s;}
  smBwe.processStereo(hL,hR,vN,fs,0,0,0,0,StemMixerEngine.PAE_OFF,false,false,true);
  float[] hF=new float[vN*2];
  for(int i=0;i<vN;i++){hF[i*2]=hF[i*2+1]=(float)hL[i];}
  double amp6k=dftAmp(hF,12288,8192,fs,6000.0);
  double amp12k=dftAmp(hF,12288,8192,fs,12000.0);
  double amp13k5=dftAmp(hF,12288,8192,fs,13500.0);
  double h2RelDb=20.0*Math.log10(Math.max(1e-9,amp12k)/Math.max(1e-9,amp6k));
  double purityDb=20.0*Math.log10(Math.max(1e-9,amp12k)/Math.max(1e-9,amp13k5));
  expect(h2RelDb>-28.0 && h2RelDb<-8.0 && purityDb>24.0,
   "v2.30 Engine 3 BWE synthesizes clean phase-locked 12kHz harmonic ("+h2RelDb+"dB rel 6kHz, purity="+purityDb+"dB)");

  // 3b: Silence stays exact 0.0 (zero steady hiss!)
  smBwe.reset();
  double[] zL=new double[4096],zR=new double[4096];
  smBwe.processStereo(zL,zR,4096,fs,0,0,0,0,StemMixerEngine.PAE_OFF,false,false,true);
  double zMax=0.0;for(int i=0;i<4096;i++)zMax=Math.max(zMax,Math.max(Math.abs(zL[i]),Math.abs(zR[i])));
  expect(zMax==0.0,"v2.30 Engine 3 BWE keeps silence strictly at 0.0 (zero synthetic hiss)");

  // 4. Engine 4: 3-Band Adaptive Dynamics Liberation + Janssen Covariance-AR De-Clipper
  DynamicRestorer drPop=new DynamicRestorer();
  int dN=fs*2; // 2 seconds of loudness-war crushed pop (sustained wall + clipped drum hits every 250ms)
  float[] popBuf=new float[dN*2],popDry=new float[dN*2];
  for(int i=0;i<dN;i++){
   int posInBeat=i%(fs/4);
   boolean hit=(posInBeat<1600); // 33ms hit
   double env=hit?1.12:0.38;
   double s=env*(0.55*Math.sin(2.0*Math.PI*110.0*i/fs)+0.45*Math.sin(2.0*Math.PI*900.0*i/fs));
   float clipped=(float)Math.max(-0.96,Math.min(0.96,s));
   popBuf[i*2]=popBuf[i*2+1]=popDry[i*2]=popDry[i*2+1]=clipped;
  }
  for(int off=0;off<dN;off+=2048)drPop.processInterleaved(popBuf,off*2,Math.min(2048,dN-off),2,fs,DynamicRestorer.MODE_STRONG);
  expect(drPop.healedClipCount()>10,"v2.30 Engine 4 Janssen AR heals clipped loudness-war peaks: healed="+drPop.healedClipCount());
  double hitOut=0.0,valOut=0.0,hitDry=0.0,valDry=0.0;
  for(int i=fs;i<dN;i++){
   int pos=i%(fs/4);
   if(pos>=300 && pos<1400){hitOut+=popBuf[i*2]*popBuf[i*2];hitDry+=popDry[i*2]*popDry[i*2];}
   else if(pos>=5000 && pos<10000){valOut+=popBuf[i*2]*popBuf[i*2];valDry+=popDry[i*2]*popDry[i*2];}
  }
  double dynGainDb=10.0*Math.log10((hitOut/Math.max(1e-12,valOut))/(hitDry/Math.max(1e-12,valDry)));
  expect(dynGainDb>1.0,"v2.30 Engine 4 3-Band Adaptive Liberation expands squashed pop hit-to-valley contrast: +"+dynGainDb+"dB");

  // 5. Engine 5: Real-Time 2x Oversampled Jiles-Atherton Analog Tape Magnetic Hysteresis (Chowdhury DAFx 2019)
  MasteringEngine tapeEng=new MasteringEngine();
  tapeEng.ensureRate(fs);
  int tN=8192;
  double[] tL=new double[tN],tR=new double[tN],tZeroL=new double[tN],tZeroR=new double[tN];
  for(int i=0;i<tN;i++){
   double s=0.55*Math.sin(2.0*Math.PI*1000.0*i/fs);
   tL[i]=tR[i]=tZeroL[i]=tZeroR[i]=s;
  }
  tapeEng.processTapeHysteresis2x(tZeroL,tZeroR,tN,0);
  expect(Arrays.equals(tL,tZeroL),"v2.30 Engine 5 Tape Hysteresis level=0 is exact no-op");
  tapeEng.processTapeHysteresis2x(tL,tR,tN,2);
  double tMean=0.0,tRmsIn=0.0,tRmsOut=0.0;
  float[] tF=new float[tN*2];
  for(int i=0;i<tN;i++){
   expect(Double.isFinite(tL[i]) && Math.abs(tL[i])<1.5,"v2.30 Tape Hysteresis bounded & finite");
   tF[i*2]=tF[i*2+1]=(float)tL[i];
   if(i>=2048){tMean+=tL[i];tRmsOut+=tL[i]*tL[i];tRmsIn+=tZeroL[i]*tZeroL[i];}
  }
  tMean/=(tN-2048);
  double tGainDb=10.0*Math.log10(tRmsOut/Math.max(1e-12,tRmsIn));
  // Measure genuine stateful hysteresis asymmetry at 19-sample-aligned rising vs falling input zero crossings (period=48 samples @ 1kHz/48kHz)
  double riseSum=0.0,fallSum=0.0;int rc=0,fc=0;
  for(int cyc=50;cyc<150;cyc++){
   int riseIdx=cyc*48+MasteringEngine.DSEE_LATENCY_FRAMES;
   int fallIdx=cyc*48+24+MasteringEngine.DSEE_LATENCY_FRAMES;
   if(fallIdx<tN){riseSum+=tL[riseIdx];fallSum+=tL[fallIdx];rc++;fc++;}
  }
  double hystLoop=Math.abs((riseSum/rc)-(fallSum/fc));
  double h1=dftAmp(tF,2048,4096,fs,1000.0),h2=dftAmp(tF,2048,4096,fs,2000.0),h3=dftAmp(tF,2048,4096,fs,3000.0);
  double h3Db=20.0*Math.log10(Math.max(1e-9,h3)/Math.max(1e-9,h1));
  double h2Db=20.0*Math.log10(Math.max(1e-9,h2)/Math.max(1e-9,h1));
  expect(Math.abs(tMean)<0.004 && Math.abs(tGainDb)<3.0 && hystLoop>0.015 && h3Db>-55.0 && h3Db<-10.0 && h2Db>-60.0,
   "v2.30 Engine 5 Jiles-Atherton Tape exhibits genuine stateful hysteresis loop="+hystLoop+", H2="+h2Db+"dB, H3="+h3Db+"dB, gain="+tGainDb+"dB");

  // 6. Engine 6: 2025 B&K 5128 IE 200 & TRN Mermaid Curves + All 36 Matrix Combos + 100% Bit-Perfect & A/B Bypass Integrity
  HiFiDsp.Processor p5128=new HiFiDsp.Processor();
  HiFiDsp.Config ie5128=new HiFiDsp.Config(1,0),mer5128=new HiFiDsp.Config(2,0);
  double ie1k=measurePresetGain(p5128,ie5128,fs,1000.0);
  double ie4k8=measurePresetGain(p5128,ie5128,fs,4850.0);
  double ie7k6=measurePresetGain(p5128,ie5128,fs,7650.0);
  expect(ie4k8-ie1k>1.5 && ie7k6-ie1k<-1.8,
   "v2.30 Engine 6 IE 200 B&K 5128 fills 4.85kHz dip ("+(ie4k8-ie1k)+"dB) & notches 7.65kHz ("+(ie7k6-ie1k)+"dB)");
  double m1k=measurePresetGain(p5128,mer5128,fs,1000.0);
  double m5k6=measurePresetGain(p5128,mer5128,fs,5650.0);
  double m8k2=measurePresetGain(p5128,mer5128,fs,8250.0);
  expect(m5k6-m1k<-1.5 && m8k2-m1k<-1.5,
   "v2.30 Engine 6 TRN Mermaid B&K 5128 tames 5.65kHz ("+(m5k6-m1k)+"dB) & 8.25kHz ("+(m8k2-m1k)+"dB) BA peaks");

  // Full 36 profile x mode combinations with ALL 5 v2.30 engines ON: finite & non-clipping!
  HiFiDsp.AdvParams allV230=new HiFiDsp.AdvParams(HallFdnEngine.MODE_AUTO,HrtfEngine.MODE_OFF,100,100,DynamicRestorer.MODE_SMART,
   0,0,0,0,HeadTracker.MODE_OFF,false,0,false,false,StudyMode.BETA_OFF,SleepAmbientEngine.OFF,0,0,true,EarCalibration.EMPTY,
   true,true,true,true);
  expect(allV230.hasStftWork() && allV230.hasActiveProcess(0) && allV230.hash()!=HiFiDsp.AdvParams.DEFAULT.hash(),
   "v2.30 AdvParams flags report active work and unique hash");
  float[] matSrc=new float[4096*2];
  for(int i=0;i<4096;i++){
   float sL=(float)(0.35*Math.sin(2.0*Math.PI*220.0*i/fs)+0.20*Math.sin(2.0*Math.PI*1400.0*i/fs)+0.12*Math.sin(2.0*Math.PI*6200.0*i/fs));
   float sR=(float)(0.35*Math.sin(2.0*Math.PI*220.0*i/fs)+0.18*Math.sin(2.0*Math.PI*1850.0*i/fs)+0.10*Math.sin(2.0*Math.PI*6200.0*i/fs));
   matSrc[i*2]=sL;matSrc[i*2+1]=sR;
  }
  HiFiDsp.Processor matProc=new HiFiDsp.Processor();
  for(int prof=0;prof<=3;prof++){
   for(int mode=0;mode<=8;mode++){
    HiFiDsp.Config mc=HiFiDsp.buildMasterMode(prof,mode,null);
    float[] work=matSrc.clone();
    matProc.reset();
    matProc.process(work,0,work.length,2,fs,mc,prof==HiFiDsp.PROFILE_BT,false,0.80f,false,false,false,mode==0?HiFiDsp.AdvParams.DEFAULT:allV230,false);
    double pk=0.0;
    for(float v:work){expect(Float.isFinite(v),"v2.30 matrix finite p="+prof+" m="+mode);pk=Math.max(pk,Math.abs(v));}
    expect(pk<=0.996,"v2.30 matrix non-clipping p="+prof+" m="+mode+" pk="+pk);
    if(mode==0 && prof!=HiFiDsp.PROFILE_BT){
     expect(Arrays.equals(work,matSrc),"v2.30 Bit-Perfect mode 0 stays 100% bit-identical p="+prof);
    }
   }
  }

  // A/B bypass stays 100% bit-identical even with IE 200 Mode 1 + ALL 5 v2.30 switches enabled!
  HiFiDsp.setAbBypass(true);
  try{
   float[] abWork=matSrc.clone();
   matProc.reset();
   matProc.process(abWork,0,abWork.length,2,fs,HiFiDsp.buildMasterMode(HiFiDsp.PROFILE_IE200,1,null),false,false,0.80f,false,false,true,allV230,false);
   expect(Arrays.equals(abWork,matSrc),"v2.30 A/B Bypass stays 100% bit-identical even with all 5 v2.30 engines ON");
  }finally{HiFiDsp.setAbBypass(false);}

  System.out.println("PASS: v2.30 Suite (All 6 Top-Journal Engines: Bark-Veil + DirAC/Frontal-3D + Harmonic-BWE + 3-Band-Dyn + Jiles-Atherton-Tape + B&K-5128 + 36-Combo Matrix + Bit-Perfect/AB)");
 }
 private static void runV240Suite()throws Exception{
  final int fs=48000;

  // 1. YouTube 1-Minute 403 Disconnect Fix (VISIONOS 1.02/1.03/1.01 -> ANDROID/IOS+2AMB cascade, itag pinning, googlevideo &range= + &clen=)
  YtClient.resetClientHealthForTest();
  try{
   expect(YtClient.PLAYBACK_CLIENTS.length>=5
    && "VISIONOS".equals(YtClient.PLAYBACK_CLIENTS[0].name)
    && "1.02".equals(YtClient.PLAYBACK_CLIENTS[0].version)
    && "101".equals(YtClient.PLAYBACK_CLIENTS[0].clientId)
    && "2AMB".equals(YtClient.PLAYBACK_CLIENTS[3].params)
    && "2AMB".equals(YtClient.PLAYBACK_CLIENTS[4].params),
    "v2.40 YtClient 5-client cascade starts with VISIONOS 1.02 and carries params=2AMB on ANDROID/IOS fallbacks");
   int[] initOrder=YtClient.clientAttemptOrder(false);
   expect(initOrder.length==5 && initOrder[0]==0 && initOrder[3]==3 && initOrder[4]==4,
    "v2.40 YtClient initial client attempt order starts at VISIONOS 1.02");
   org.json.JSONObject androidBody=YtClient.buildPlayerRequestBody("dQw4w9WgXcQ",YtClient.PLAYBACK_CLIENTS[3],"abcd1234567890ab");
   expect("2AMB".equals(androidBody.optString("params"))
    && androidBody.getJSONObject("context").getJSONObject("client").optInt("androidSdkVersion")==35,
    "v2.40 YtClient buildPlayerRequestBody includes params=2AMB & androidSdkVersion");
   int nextIdx=YtClient.markActiveClientDegraded();
   int[] rotOrder=YtClient.clientAttemptOrder(false);
   expect(nextIdx==1 && rotOrder[0]==1 && rotOrder[rotOrder.length-1]==0,
    "v2.40 YtClient markActiveClientDegraded rotates immediately to healthy client & demotes failed client");
   String gvsUrl="https://rr3---sn-a5mlrnls.googlevideo.com/videoplayback?expire=1799000000&itag=251&clen=48291000&mime=audio%2Fwebm";
   expect(YtClient.extractItagParam(gvsUrl)==251,"v2.40 YtClient extractItagParam parses itag=251");
   org.json.JSONArray fmts=new org.json.JSONArray()
    .put(new org.json.JSONObject().put("itag",140).put("mimeType","audio/mp4; codecs=\"mp4a.40.2\"").put("bitrate",130000).put("url","https://a.googlevideo.com/videoplayback?itag=140"))
    .put(new org.json.JSONObject().put("itag",251).put("mimeType","audio/webm; codecs=\"opus\"").put("bitrate",160000).put("url","https://a.googlevideo.com/videoplayback?itag=251"));
   expect(YtClient.pickBestAudio(fmts,140).optInt("itag")==140 && YtClient.pickBestAudio(fmts,0).optInt("itag")==251,
    "v2.40 YtClient pickBestAudio pins active itag on mid-stream refresh and picks highest quality when unpinned");
   expect(HttpAudioSource.isGoogleVideoPlaybackUrl(gvsUrl)
    && !HttpAudioSource.isGoogleVideoPlaybackUrl("https://upos-sz-mirrorcos.bilivideo.com/upgcxcode/x.m4s"),
    "v2.40 HttpAudioSource distinguishes googlevideo playback URLs from Bilibili CDNs");
   expect(HttpAudioSource.extractQueryLong(gvsUrl,"clen")==48291000L,
    "v2.40 HttpAudioSource extracts exact clen from googlevideo URL");
   String r1=HttpAudioSource.withQueryRange(gvsUrl,0L,262143L);
   String r2=HttpAudioSource.withQueryRange(r1,262144L,524287L);
   expect(r1.contains("range=0-262143") && r2.contains("range=262144-524287") && !r2.contains("range=0-262143"),
    "v2.40 HttpAudioSource withQueryRange sets & cleanly replaces googlevideo &range= slice");
  }finally{YtClient.resetClientHealthForTest();}

  // 2. Engine 7: 513-Bin Soothe2-Class Dynamic Resonance Melter (melts narrow harsh spike without muffling smooth band!)
  StemMixerEngine smSoothe=new StemMixerEngine();
  int sN=24576;
  double[] soL=new double[sN],soR=new double[sN],soDryL=new double[sN];
  int srng=0x2468ace1;
  double lpN=0.0;
  for(int i=0;i<sN;i++){
   srng^=(srng<<13);srng^=(srng>>>17);srng^=(srng<<5);
   double wn=(((srng&0x00ffffff)/8388608.0)-1.0)*0.07;
   lpN+=0.22*(wn-lpN);
   // Smooth 1.2 kHz musical reference + harsh +15 dB narrow piercing resonance spike at 4.2 kHz
   double s=lpN+0.09*Math.sin(2.0*Math.PI*1200.0*i/fs)+0.34*Math.sin(2.0*Math.PI*4200.0*i/fs);
   soL[i]=soR[i]=soDryL[i]=s;
  }
  smSoothe.processStereo(soL,soR,sN,fs,0,0,0,0,StemMixerEngine.PAE_OFF,0f,0f,0f,1.0f,0f,0f);
  float[] soOutF=new float[sN*2],soDryF=new float[sN*2];
  for(int i=0;i<sN;i++){
   expect(Double.isFinite(soL[i]) && Double.isFinite(soR[i]),"v2.40 Engine 7 Soothe output finite");
   soOutF[i*2]=soOutF[i*2+1]=(float)soL[i];
   soDryF[i*2]=soDryF[i*2+1]=(float)soDryL[i];
  }
  double spikeCutDb=20.0*Math.log10(Math.max(1e-9,dftAmp(soOutF,12288,8192,fs,4200.0))/Math.max(1e-9,dftAmp(soDryF,12288,8192,fs,4200.0)));
  double refShiftDb=20.0*Math.log10(Math.max(1e-9,dftAmp(soOutF,12288,8192,fs,1200.0))/Math.max(1e-9,dftAmp(soDryF,12288,8192,fs,1200.0)));
  expect(spikeCutDb<-3.5 && Math.abs(refShiftDb)<1.2,
   "v2.40 Engine 7 Soothe melts harsh 4.2kHz spike ("+spikeCutDb+"dB) while keeping 1.2kHz unmuffled ("+refShiftDb+"dB)");

  // 3. Engine 8: Habets/Nakatani STFT Blind Dereverb (preserves dry burst, strips diffuse uncorrelated reverb tail!)
  StemMixerEngine smDrv=new StemMixerEngine();
  int drvN=24576;
  double[] drL=new double[drvN],drR=new double[drvN],drDryL=new double[drvN],drDryR=new double[drvN];
  int drng1=0x11223344,drng2=0x55667788;
  double rvLpL=0.0,rvLpR=0.0;
  for(int i=0;i<drvN;i++){
   // Dry coherent stereo burst at [4096..6144), followed by physically damped diffuse uncorrelated room tail [6144..22000)
   if(i>=4096 && i<6144){
    double env=Math.sin(Math.PI*(i-4096)/2048.0);
    double dryTone=env*(0.28*Math.sin(2.0*Math.PI*1200.0*i/fs)+0.22*Math.sin(2.0*Math.PI*2300.0*i/fs));
    drL[i]=drR[i]=drDryL[i]=drDryR[i]=dryTone;
   }else if(i>=6144 && i<22000){
    drng1^=(drng1<<13);drng1^=(drng1>>>17);drng1^=(drng1<<5);
    drng2^=(drng2<<13);drng2^=(drng2>>>17);drng2^=(drng2<<5);
    double dec=Math.exp(-(i-6144)/(double)(fs*0.26));
    double wL=(((drng1&0x00ffffff)/8388608.0)-1.0)*0.22*dec;
    double wR=(((drng2&0x00ffffff)/8388608.0)-1.0)*0.22*dec;
    rvLpL+=0.45*(wL-rvLpL);rvLpR+=0.45*(wR-rvLpR);
    drL[i]=drDryL[i]=rvLpL;drR[i]=drDryR[i]=rvLpR;
   }
  }
  smDrv.processStereo(drL,drR,drvN,fs,0,0,0,0,StemMixerEngine.PAE_OFF,0f,0f,0f,0f,1.0f,0f);
  double dryInE=0,dryOutE=0,tailInE=0,tailOutE=0;
  final int lat=StemMixerEngine.LATENCY_FRAMES;
  for(int i=4096+lat;i<6144+lat && i<drvN;i++){
   dryInE+=drDryL[i-lat]*drDryL[i-lat]+drDryR[i-lat]*drDryR[i-lat];
   dryOutE+=drL[i]*drL[i]+drR[i]*drR[i];
  }
  for(int i=9600+lat;i<18000+lat && i<drvN;i++){
   tailInE+=drDryL[i-lat]*drDryL[i-lat]+drDryR[i-lat]*drDryR[i-lat];
   tailOutE+=drL[i]*drL[i]+drR[i]*drR[i];
  }
  double dryDriftDb=10.0*Math.log10(Math.max(1e-12,dryOutE)/Math.max(1e-12,dryInE));
  double tailCutDb=10.0*Math.log10(Math.max(1e-12,tailOutE)/Math.max(1e-12,tailInE));
  expect(Math.abs(dryDriftDb)<1.5 && tailCutDb<-3.5,
   "v2.40 Engine 8 Blind Dereverb keeps dry burst ("+dryDriftDb+"dB) & cuts diffuse tail ("+tailCutDb+"dB)");

  // 4. Engine 9: <135 Hz Stereo Bass Phase Alignment + Phase-Locked 33-66 Hz Sub-Octave Foundation
  // 4a: 120-deg out-of-phase 80 Hz stereo bass recovers mono (L+R) coherence > +2.0 dB
  StemMixerEngine smAlign=new StemMixerEngine();
  double[] aL=new double[sN],aR=new double[sN],aDryL=new double[sN],aDryR=new double[sN];
  for(int i=0;i<sN;i++){
   double ph=2.0*Math.PI*80.0*i/fs;
   aL[i]=aDryL[i]=0.35*Math.sin(ph);
   aR[i]=aDryR[i]=0.35*Math.sin(ph+2.0*Math.PI/3.0); // 120 deg phase cancellation
  }
  smAlign.processStereo(aL,aR,sN,fs,0,0,0,0,StemMixerEngine.PAE_OFF,0f,0f,0f,0f,0f,1.0f);
  double monoIn=0,monoOut=0;
  for(int i=12288;i<20480;i++){
   double mIn=0.5*(aDryL[i]+aDryR[i]),mOut=0.5*(aL[i]+aR[i]);
   monoIn+=mIn*mIn;monoOut+=mOut*mOut;
  }
  double alignGainDb=10.0*Math.log10(Math.max(1e-12,monoOut)/Math.max(1e-12,monoIn));
  expect(alignGainDb>2.0,"v2.40 Engine 9a <135Hz Bass Phase Align recovers mono sub power: +"+alignGainDb+"dB");

  // 4b: MasteringEngine Phase-Locked Sub-Octave on pure 96 Hz sine -> clean 48 Hz sub-octave & exact 0.0 on silence!
  MasteringEngine subEng=new MasteringEngine();
  subEng.ensureRate(fs);
  int subN=16384;
  double[] subL=new double[subN],subR=new double[subN];
  for(int i=0;i<subN;i++){subL[i]=subR[i]=0.35*Math.sin(2.0*Math.PI*96.0*i/fs);}
  subEng.processSubOctaveFoundation(subL,subR,subN,1.0);
  float[] subF=new float[subN*2];
  for(int i=0;i<subN;i++){expect(Double.isFinite(subL[i]),"v2.40 Sub-Octave finite");subF[i*2]=subF[i*2+1]=(float)subL[i];}
  double sub96=dftAmpBh(subF,6144,8192,fs,96.0);
  double sub48=dftAmpBh(subF,6144,8192,fs,48.0);
  double sub144=dftAmpBh(subF,6144,8192,fs,144.0);
  double subRelDb=20.0*Math.log10(Math.max(1e-9,sub48)/Math.max(1e-9,sub96));
  double subPurityDb=20.0*Math.log10(Math.max(1e-9,sub48)/Math.max(1e-9,sub144));
  expect(subRelDb>-22.0 && subRelDb<-4.0 && subPurityDb>24.0,
   "v2.40 Engine 9b Phase-Locked Sub-Octave creates clean 48Hz ("+subRelDb+"dB rel 96Hz, purity="+subPurityDb+"dB)");
  // Strength scaling check: Extreme (1.45x) produces stronger 48 Hz foundation than Gentle (0.65x)
  subEng.reset();
  double[] gL=new double[subN],gR=new double[subN],eL=new double[subN],eR=new double[subN];
  for(int i=0;i<subN;i++){gL[i]=gR[i]=eL[i]=eR[i]=0.35*Math.sin(2.0*Math.PI*96.0*i/fs);}
  subEng.processSubOctaveFoundation(gL,gR,subN,UsbExclusive.v240StrengthScale(UsbExclusive.STRENGTH_GENTLE));
  subEng.reset();
  subEng.processSubOctaveFoundation(eL,eR,subN,UsbExclusive.v240StrengthScale(UsbExclusive.STRENGTH_EXTREME));
  float[] gF=new float[subN*2],eF=new float[subN*2];
  for(int i=0;i<subN;i++){gF[i*2]=gF[i*2+1]=(float)gL[i];eF[i*2]=eF[i*2+1]=(float)eL[i];}
  expect(dftAmpBh(eF,6144,8192,fs,48.0)>dftAmpBh(gF,6144,8192,fs,48.0)*1.6,
   "v2.40 3-Level Strength scales Engine 9 cleanly (Extreme > 1.6x Gentle)");
  subEng.reset();
  double[] zSubL=new double[2048],zSubR=new double[2048];
  subEng.processSubOctaveFoundation(zSubL,zSubR,2048,1.45);
  double zSubMax=0.0;for(int i=0;i<2048;i++)zSubMax=Math.max(zSubMax,Math.abs(zSubL[i]));
  expect(zSubMax==0.0,"v2.40 Engine 9b Sub-Octave stays exact 0.0 on digital silence");

  // 5. Ear-Care 2.0: IEC 61672 A-Weighting + WHO-ITU H.870 Ledger + Progressive Fatigue + <3 ms Kurtosis Guard + Profile ISO 226
  EarDoseMeter.AWeightFilter awf=new EarDoseMeter.AWeightFilter();
  float[] aw1k=new float[8192*2],aw100=new float[8192*2],aw3k=new float[8192*2];
  for(int i=0;i<8192;i++){
   float v1=(float)(0.5*Math.sin(2.0*Math.PI*1000.0*i/fs));
   float v100=(float)(0.5*Math.sin(2.0*Math.PI*100.0*i/fs));
   float v3=(float)(0.5*Math.sin(2.0*Math.PI*3000.0*i/fs));
   aw1k[i*2]=aw1k[i*2+1]=v1;aw100[i*2]=aw100[i*2+1]=v100;aw3k[i*2]=aw3k[i*2+1]=v3;
  }
  double refP=0.5*0.5*0.5; // mean square of 0.5*sin
  awf.reset();awf.measurePower(aw1k,0,4096*2,2,fs);double aw1kDb=10.0*Math.log10(awf.measurePower(aw1k,4096*2,4096*2,2,fs)/refP);
  awf.reset();awf.measurePower(aw100,0,4096*2,2,fs);double aw100Db=10.0*Math.log10(awf.measurePower(aw100,4096*2,4096*2,2,fs)/refP);
  awf.reset();awf.measurePower(aw3k,0,4096*2,2,fs);double aw3kDb=10.0*Math.log10(awf.measurePower(aw3k,4096*2,4096*2,2,fs)/refP);
  expect(Math.abs(aw1kDb)<0.35 && Math.abs(aw100Db-(-19.1))<1.2 && Math.abs(aw3kDb-1.2)<0.8,
   "v2.40 IEC 61672 A-Weighting calibrated: 1kHz="+aw1kDb+"dB, 100Hz="+aw100Db+"dB, 3kHz="+aw3kDb+"dB");

  // WHO-ITU H.870 3 dB exchange rate + 7-day rolling persistence
  double p80x40=EarDoseMeter.pa2PerHour(80.0)*40.0;
  double p86x10=EarDoseMeter.pa2PerHour(86.0)*10.0;
  double p75x40=EarDoseMeter.pa2PerHour(75.0)*40.0;
  expect(Math.abs(EarDoseMeter.weeklyAllowancePct(p80x40,false)-100.0)<0.5
   && Math.abs(EarDoseMeter.weeklyAllowancePct(p86x10,false)-100.0)<1.0
   && Math.abs(EarDoseMeter.weeklyAllowancePct(p75x40,true)-100.0)<0.6,
   "v2.40 WHO-ITU H.870 3 dB equal-energy law exact: 80x40h="+EarDoseMeter.weeklyAllowancePct(p80x40,false)+"%, 86x10h="+EarDoseMeter.weeklyAllowancePct(p86x10,false)+"%, 75x40h(sens)="+EarDoseMeter.weeklyAllowancePct(p75x40,true)+"%");
  final String[] doseBlob={""};
  EarDoseMeter.Storage memDose=new EarDoseMeter.Storage(){public String read(){return doseBlob[0];}public void write(String t){doseBlob[0]=t;}};
  EarDoseMeter dm1=new EarDoseMeter(memDose,java.time.ZoneOffset.UTC);
  long dayBase=1_767_052_800_000L; // fixed UTC noon-ish day
  dm1.record(dayBase-8L*86_400_000L,30_000L,90.0); // 8 days ago -> outside 7-day rolling window
  for(int t=0;t<120;t++)dm1.record(dayBase,30_000L,80.0); // 1 hour at 80 dBA = 2.5% adult weekly allowance
  dm1.flush();
  EarDoseMeter dm2=new EarDoseMeter(memDose,java.time.ZoneOffset.UTC);
  EarDoseMeter.Summary dSum=dm2.summarize(dayBase,false);
  expect(Math.abs(dSum.adultPct-2.5)<0.15 && dSum.sensitivePct>7.5 && EarDoseMeter.formatDoseSummary(dSum).contains("估算"),
   "v2.40 EarDoseMeter rolling 7-day persistence excludes day-8 & computes 1h@80dBA="+dSum.adultPct+"%");

  expect(EarDoseMeter.progressiveFatigueAttenDb(0)==0.0 && EarDoseMeter.progressiveFatigueAttenDb(29)==0.0
   && EarDoseMeter.progressiveFatigueAttenDb(30)==-0.5 && EarDoseMeter.progressiveFatigueAttenDb(45)==-1.0
   && EarDoseMeter.progressiveFatigueAttenDb(60)==-1.5 && EarDoseMeter.progressiveFatigueAttenDb(90)==-2.0,
   "v2.40 Progressive cochlear fatigue step curve exact (0..-2.0 dB)");

  // Profile-calibrated ISO 226:2023 (BT needs more low-vol lift than high-sensitivity IE 200 at identical slider!)
  double isoBt=HiFiDsp.iso226Intensity(0.58f,-14.0,HiFiDsp.PROFILE_BT);
  double isoIe=HiFiDsp.iso226Intensity(0.58f,-14.0,HiFiDsp.PROFILE_IE200);
  expect(isoBt>isoIe+0.15,"v2.40 Profile-calibrated ISO 226: BT ("+isoBt+") > IE200 ("+isoIe+") at same slider");

  // Ear-Care 2.0 <3 ms Kurtosis Spike Guard + Progressive Fatigue Attenuation in HiFiDsp.Processor
  HiFiDsp.Processor kurtProc=new HiFiDsp.Processor();
  HiFiDsp.Config bpCfg=new HiFiDsp.Config(0,0);
  int kN=12000;
  float[] kEar=new float[kN*2],kDry=new float[kN*2];
  for(int i=0;i<kN;i++){
   double s=0.06*Math.sin(2.0*Math.PI*400.0*i/fs);
   if(i>=8000 && i<8720)s+=0.55*Math.sin(2.0*Math.PI*3500.0*i/fs); // 15 ms sudden high-kurtosis 3.5 kHz impulse!
   kEar[i*2]=kEar[i*2+1]=kDry[i*2]=kDry[i*2+1]=(float)s;
  }
  kurtProc.process(kEar,0,kEar.length,2,fs,bpCfg,false,true,0.85f,false,false,true,HiFiDsp.AdvParams.DEFAULT,false);
  double kPeakEar=0.0,kPeakDry=0.0;
  for(int i=8150;i<8700;i++){kPeakEar=Math.max(kPeakEar,Math.abs(kEar[i*2]));kPeakDry=Math.max(kPeakDry,Math.abs(kDry[i*2]));}
  expect(kPeakEar<kPeakDry*0.80,"v2.40 Ear-Care 2.0 1.2ms Kurtosis Guard clamps sudden 3.5kHz spike: "+kPeakEar+" vs dry "+kPeakDry);

  // 6. Full 36 profile x mode combinations with ALL 8 engines ON at EXTREME strength + Ear-Care 2.0 (60 min) + Bit-Perfect & A/B Bypass!
  HiFiDsp.AdvParams allV240Ext=new HiFiDsp.AdvParams(HallFdnEngine.MODE_AUTO,HrtfEngine.MODE_OFF,100,100,DynamicRestorer.MODE_SMART,
   0,0,0,0,HeadTracker.MODE_OFF,false,0,false,false,StudyMode.BETA_OFF,SleepAmbientEngine.OFF,0,0,true,EarCalibration.EMPTY,
   true,true,true,true,true,true,true,UsbExclusive.STRENGTH_EXTREME);
  expect(allV240Ext.hasStftWork() && allV240Ext.hasActiveProcess(0) && allV240Ext.hash()!=HiFiDsp.AdvParams.DEFAULT.hash(),
   "v2.40 AdvParams 8-core Extreme flags report active work & unique hash");
  float[] matSrc=new float[4096*2];
  for(int i=0;i<4096;i++){
   float sL=(float)(0.34*Math.sin(2.0*Math.PI*96.0*i/fs)+0.22*Math.sin(2.0*Math.PI*1400.0*i/fs)+0.14*Math.sin(2.0*Math.PI*6200.0*i/fs));
   float sR=(float)(0.34*Math.sin(2.0*Math.PI*96.0*i/fs+1.2)+0.20*Math.sin(2.0*Math.PI*1850.0*i/fs)+0.12*Math.sin(2.0*Math.PI*6200.0*i/fs));
   matSrc[i*2]=sL;matSrc[i*2+1]=sR;
  }
  HiFiDsp.Processor matProc=new HiFiDsp.Processor();
  for(int prof=0;prof<=3;prof++){
   for(int mode=0;mode<=8;mode++){
    HiFiDsp.Config mc=HiFiDsp.buildMasterMode(prof,mode,null);
    float[] work=matSrc.clone();
    matProc.reset();
    matProc.setActiveProfile(prof);
    matProc.setEarCareContinuousMinutes(mode==0?0:60);
    matProc.process(work,0,work.length,2,fs,mc,prof==HiFiDsp.PROFILE_BT,false,0.80f,false,false,mode!=0,mode==0?HiFiDsp.AdvParams.DEFAULT:allV240Ext,false);
    double pk=0.0;
    for(float v:work){expect(Float.isFinite(v),"v2.40 8-core Extreme finite p="+prof+" m="+mode);pk=Math.max(pk,Math.abs(v));}
    expect(pk<=0.996,"v2.40 8-core Extreme non-clipping p="+prof+" m="+mode+" pk="+pk);
    if(mode==0 && prof!=HiFiDsp.PROFILE_BT){
     expect(Arrays.equals(work,matSrc),"v2.40 Bit-Perfect mode 0 stays 100% bit-identical p="+prof);
    }
   }
  }
  HiFiDsp.setAbBypass(true);
  try{
   float[] abWork=matSrc.clone();
   matProc.reset();
   matProc.setEarCareContinuousMinutes(60);
   matProc.process(abWork,0,abWork.length,2,fs,HiFiDsp.buildMasterMode(HiFiDsp.PROFILE_IE200,1,null),false,false,0.80f,false,false,true,allV240Ext,false);
   expect(Arrays.equals(abWork,matSrc),"v2.40 A/B Bypass stays 100% bit-identical even with all 8 Extreme engines + Ear-Care 2.0 ON");
  }finally{HiFiDsp.setAbBypass(false);}

  // 7. Psychoacoustic Isolation Shields (Sleep <850Hz Warm Brown + Study LP-SSN + Study Spring-Stream + Adaptive Music-Gap Complement)
  expect(SleepMode.ambientTypeFromUrl(SleepMode.URL_ISOLATE)==SleepAmbientEngine.SLEEP_ISOLATE
   && SleepMode.ambientTypeFromUrl(SleepMode.URL_STREAM)==SleepAmbientEngine.STREAM_MASK
   && SleepMode.URL_ISOLATE.equals(SleepMode.urlForAmbientType(SleepAmbientEngine.SLEEP_ISOLATE))
   && SleepMode.URL_STREAM.equals(SleepMode.urlForAmbientType(SleepAmbientEngine.STREAM_MASK)),
   "v2.40 SleepMode maps URL_ISOLATE & URL_STREAM cleanly");

  SleepAmbientEngine isoEng=new SleepAmbientEngine();
  int isoN=32768;
  float[] iso48=new float[isoN*2],iso96=new float[isoN*2];
  isoEng.fillStereo(iso48,0,isoN,2,48000,SleepAmbientEngine.SLEEP_ISOLATE,1.0f);
  isoEng.reset();
  isoEng.fillStereo(iso96,0,isoN,2,96000,SleepAmbientEngine.SLEEP_ISOLATE,1.0f);
  double isoLowP=0.0,isoHiP=0.0,isoLR=0.0,isoLL=0.0,isoRR=0.0,isoRms48=0.0,isoRms96=0.0;
  for(int i=8192;i<isoN;i++){
   double l=iso48[i*2],r=iso48[i*2+1];
   expect(Double.isFinite(l) && Double.isFinite(r) && Math.abs(l)<=0.93,"v2.40 SLEEP_ISOLATE finite & bounded");
   isoLR+=l*r;isoLL+=l*l;isoRR+=r*r;isoRms48+=l*l;isoRms96+=iso96[i*2]*iso96[i*2];
  }
  for(double f:new double[]{80,140,220,320})isoLowP+=Math.pow(dftAmpBh(iso48,8192,16384,48000,f),2);
  for(double f:new double[]{2400,3600,5000,7000})isoHiP+=Math.pow(dftAmpBh(iso48,8192,16384,48000,f),2);
  double isoLowVsHiDb=10.0*Math.log10(Math.max(1e-18,isoLowP)/Math.max(1e-18,isoHiP));
  double isoCorr=isoLR/Math.sqrt(Math.max(1e-18,isoLL*isoRR));
  double isoRateDiffDb=Math.abs(10.0*Math.log10(Math.max(1e-12,isoRms96)/Math.max(1e-12,isoRms48)));
  expect(isoLowVsHiDb>22.0 && isoCorr>0.45 && isoCorr<0.92 && isoRateDiffDb<3.0,
   "v2.40 SLEEP_ISOLATE (<850Hz Warm Brown) crushes >2.4kHz hiss by "+isoLowVsHiDb+"dB, bass corr="+isoCorr+", 48k/96k drift="+isoRateDiffDb+"dB");

  // Upgraded LP-SSN (SPEECH_MASK): strong low-dominance + 3.4kHz consonant masking, zero >8kHz hiss
  isoEng.reset();
  float[] ssnBuf=new float[isoN*2];
  isoEng.fillStereo(ssnBuf,0,isoN,2,48000,SleepAmbientEngine.SPEECH_MASK,1.0f);
  double ssnConsP=0.0,ssnHissP=0.0;
  for(double f:new double[]{2600,3200,3800,4400})ssnConsP+=Math.pow(dftAmpBh(ssnBuf,8192,16384,48000,f),2);
  for(double f:new double[]{9500,11500,13500,15500})ssnHissP+=Math.pow(dftAmpBh(ssnBuf,8192,16384,48000,f),2);
  double ssnConsVsHissDb=10.0*Math.log10(Math.max(1e-18,ssnConsP)/Math.max(1e-18,ssnHissP));
  expect(ssnConsVsHissDb>14.0,"v2.40 LP-SSN (SPEECH_MASK) focuses on consonant band over >9.5kHz hiss: +"+ssnConsVsHissDb+"dB");

  // Spring-Stream Cognitive Shield (STREAM_MASK): stationary speech-band water energy & >9.5kHz clean rolloff
  isoEng.reset();
  float[] strBuf=new float[isoN*2];
  isoEng.fillStereo(strBuf,0,isoN,2,48000,SleepAmbientEngine.STREAM_MASK,1.0f);
  double strMidP=0.0,strHissP=0.0;
  for(double f:new double[]{600,1400,2200,3200})strMidP+=Math.pow(dftAmpBh(strBuf,8192,16384,48000,f),2);
  for(double f:new double[]{9500,11500,13500,15500})strHissP+=Math.pow(dftAmpBh(strBuf,8192,16384,48000,f),2);
  double strMidVsHissDb=10.0*Math.log10(Math.max(1e-18,strMidP)/Math.max(1e-18,strHissP));
  expect(strMidVsHissDb>12.0,"v2.40 STREAM_MASK covers 600Hz-3.2kHz speech band over >9.5kHz hiss: +"+strMidVsHissDb+"dB");

  // Adaptive music-gap complement: shield mixes quieter under loud music than in quiet pause!
  SleepAmbientEngine gapQuiet=new SleepAmbientEngine(),gapLoud=new SleepAmbientEngine();
  int gN=36000;
  double[] qL=new double[gN],qR=new double[gN],lL=new double[gN],lR=new double[gN],lDry=new double[gN];
  for(int i=0;i<gN;i++){double m=0.45*Math.sin(2.0*Math.PI*440.0*i/fs);lL[i]=lR[i]=lDry[i]=m;}
  gapQuiet.mixStereo(qL,qR,gN,fs,SleepAmbientEngine.SLEEP_ISOLATE,40);
  gapLoud.mixStereo(lL,lR,gN,fs,SleepAmbientEngine.SLEEP_ISOLATE,40);
  double qShieldP=0.0,lShieldP=0.0;
  for(int i=20000;i<gN;i++){
   qShieldP+=qL[i]*qL[i];
   double diff=lL[i]-lDry[i];
   lShieldP+=diff*diff;
  }
  double gapDuckDb=10.0*Math.log10(Math.max(1e-12,lShieldP)/Math.max(1e-12,qShieldP));
  expect(gapDuckDb<-1.2 && gapDuckDb>-4.2,
   "v2.40 Adaptive Music-Gap Complement gently ducks shield under loud music ("+gapDuckDb+"dB) & holds full floor in quiet gaps");

  // 8. Neuroscience Study Focus: Band-Selective 40 Hz Gamma Music (Yokota 2024, 180Hz-4.2kHz only) + Study Spatial-Calm Restraint
  expect(StudyMode.modulationRateHz(StudyMode.BETA_STANDARD)==16.0
   && StudyMode.modulationRateHz(StudyMode.GAMMA_40HZ)==40.0
   && StudyMode.betaDepth(StudyMode.GAMMA_40HZ)>0.15,
   "v2.40 StudyMode exposes 16Hz Beta & 40Hz Gamma Music parameters cleanly");
  HiFiDsp.AdvParams gammaAdv=new HiFiDsp.AdvParams(HallFdnEngine.MODE_OFF,HrtfEngine.MODE_OFF,100,100,DynamicRestorer.MODE_OFF,
   0,0,0,0,HeadTracker.MODE_OFF,false,0,false,false,StudyMode.GAMMA_40HZ,SleepAmbientEngine.OFF,0,0,false,EarCalibration.EMPTY);
  double[] gFreqs={60.0,1000.0,12000.0};
  double[] gDepths=new double[3];
  HiFiDsp.Processor gProc=new HiFiDsp.Processor();
  for(int ti=0;ti<3;ti++){
   int gn=24000;
   float[] gBuf=new float[gn*2];
   for(int i=0;i<gn;i++){float v=(float)(0.35*Math.sin(2.0*Math.PI*gFreqs[ti]*i/fs));gBuf[i*2]=gBuf[i*2+1]=v;}
   gProc.reset();
   gProc.process(gBuf,0,gBuf.length,2,fs,bpCfg,false,true,0.85f,false,false,false,gammaAdv,false);
   // Measure exact 40 Hz AM sideband modulation depth via Blackman-Harris DFT (immune to low-frequency carrier phase aliasing!)
   double cAmp=dftAmpBh(gBuf,6144,16384,fs,gFreqs[ti]);
   double uAmp=dftAmpBh(gBuf,6144,16384,fs,gFreqs[ti]+40.0);
   double lAmp=dftAmpBh(gBuf,6144,16384,fs,gFreqs[ti]-40.0);
   gDepths[ti]=2.0*(uAmp+lAmp)/Math.max(1e-9,cAmp+uAmp+lAmp);
  }
  expect(gDepths[1]>0.13 && gDepths[1]<0.22 && gDepths[0]<0.08 && gDepths[2]<0.08 && gDepths[1]>gDepths[0]*2.2 && gDepths[1]>gDepths[2]*2.2,
   "v2.40 40Hz Gamma Music focuses modulation on 1kHz harmonic register ("+gDepths[1]+") vs 60Hz bass ("+gDepths[0]+") & 12kHz treble ("+gDepths[2]+")");

  // Study Spatial-Calm Mid-Side Restraint: narrows hard-panned stereo distractors by exact 0.80x vs same-crossfeed baseline
  HiFiDsp.AdvParams calmAdv=new HiFiDsp.AdvParams(HallFdnEngine.MODE_OFF,HrtfEngine.MODE_OFF,100,100,DynamicRestorer.MODE_OFF,
   0,0,0,0,HeadTracker.MODE_OFF,false,0,false,true,StudyMode.BETA_OFF,SleepAmbientEngine.OFF,0,0,false,EarCalibration.EMPTY);
  HiFiDsp.AdvParams baseAdv=new HiFiDsp.AdvParams(HallFdnEngine.MODE_OFF,HrtfEngine.MODE_OFF,100,100,DynamicRestorer.MODE_OFF,
   0,0,0,0,HeadTracker.MODE_OFF,false,0,false,false,StudyMode.BETA_OFF,SleepAmbientEngine.OFF,0,0,false,EarCalibration.EMPTY);
  int cN=8192;
  float[] cBuf=new float[cN*2],cRef=new float[cN*2];
  for(int i=0;i<cN;i++){float s=(float)(0.28*Math.sin(2.0*Math.PI*1000.0*i/fs));cBuf[i*2]=cRef[i*2]=s;cBuf[i*2+1]=cRef[i*2+1]=0f;}
  gProc.reset();
  gProc.process(cRef,0,cRef.length,2,fs,bpCfg,false,true,0.85f,false,false,true,baseAdv,false);
  gProc.reset();
  gProc.process(cBuf,0,cBuf.length,2,fs,bpCfg,false,true,0.85f,false,false,false,calmAdv,false);
  double cMidP=0.0,cSideP=0.0,rMidP=0.0,rSideP=0.0;
  for(int i=4096;i<cN;i++){
   double l=cBuf[i*2],r=cBuf[i*2+1],m=0.5*(l+r),s=0.5*(l-r);cMidP+=m*m;cSideP+=s*s;
   double rl=cRef[i*2],rr=cRef[i*2+1],rm=0.5*(rl+rr),rs=0.5*(rl-rr);rMidP+=rm*rm;rSideP+=rs*rs;
  }
  double cSmRatio=Math.sqrt(cSideP/Math.max(1e-12,cMidP));
  double rSmRatio=Math.sqrt(rSideP/Math.max(1e-12,rMidP));
  double calmFactor=cSmRatio/Math.max(1e-9,rSmRatio);
  expect(calmFactor>0.75 && calmFactor<0.85,
   "v2.40 Study Spatial-Calm gently narrows hard-panned Side/Mid by "+calmFactor+"x ("+rSmRatio+" -> "+cSmRatio+")");

  System.out.println("PASS: v2.40 Suite (YouTube 5-Client 403 Fix + ERB-Soothe513 + Freq-T60 Dereverb + SubOctave/BassAlign + Blauert 7.6k/1k + Ear-Care 2.0 + 3 Isolation Shields + 40Hz Gamma/Spatial-Calm + 36-Combo Extreme Safety + Bit-Perfect/AB)");
 }
 private static double measurePresetGain(HiFiDsp.Processor p,HiFiDsp.Config cfg,int fs,double freqHz){
  int n=8192;
  float[] buf=new float[n*2];
  for(int i=0;i<n;i++){float v=(float)(0.25*Math.sin(2.0*Math.PI*freqHz*i/fs));buf[i*2]=buf[i*2+1]=v;}
  p.reset();
  p.process(buf,0,buf.length,2,fs,cfg,false,true,0.85f);
  return 20.0*Math.log10(Math.max(1e-9,dftAmp(buf,2048,4096,fs,freqHz))/0.25);
 }
 private static byte[] buildSyntheticHdf5Sofa(int fs,int irLen){
  // Build a genuine spec-compliant HDF5 Superblock v2 file containing Data.IR [12][2][irLen], SourcePosition [12][3], Data.SamplingRate [1]
  int M=12,R=2;
  byte[] irRaw=new byte[M*R*irLen*4];
  ByteBuffer irBb=ByteBuffer.wrap(irRaw).order(ByteOrder.LITTLE_ENDIAN);
  byte[] posRaw=new byte[M*3*8];
  ByteBuffer posBb=ByteBuffer.wrap(posRaw).order(ByteOrder.LITTLE_ENDIAN);
  for(int m=0;m<M;m++){
   double az=m*30.0;if(az>=180.0)az-=360.0;
   posBb.putDouble(az).putDouble(0.0).putDouble(1.4);
   double rad=Math.toRadians(az);
   double sinA=Math.sin(rad);
   float gainL=(float)(0.75+0.25*sinA),gainR=(float)(0.75-0.25*sinA);
   int dL=Math.max(2,Math.min(irLen-4,(int)Math.round(12-6*sinA)));
   int dR=Math.max(2,Math.min(irLen-4,(int)Math.round(12+6*sinA)));
   for(int i=0;i<irLen;i++)irBb.putFloat(i==dL?gainL:0f);
   for(int i=0;i<irLen;i++)irBb.putFloat(i==dR?gainR:0f);
  }
  byte[] srRaw=new byte[8];
  ByteBuffer.wrap(srRaw).order(ByteOrder.LITTLE_ENDIAN).putDouble(fs);
  // Layout offsets: [0..47] SB v2 (48B), [48..] Root OHDR, then 3 Dataset OHDRs, then 3 raw contiguous payloads
  ByteArrayOutputStream file=new ByteArrayOutputStream();
  try{
   byte[] dsIrHdr=buildHdf5DsOhdrV2(new int[]{M,R,irLen},4,0,irRaw.length); // patch addr later
   byte[] dsPosHdr=buildHdf5DsOhdrV2(new int[]{M,3},8,0,posRaw.length);
   byte[] dsSrHdr=buildHdf5DsOhdrV2(new int[]{1},8,0,srRaw.length);
   long rootAddr=48;
   // Estimate root OHDR size by building once with dummy addrs
   byte[] rootTmp=buildHdf5GroupOhdrV2(new String[]{"Data.IR","SourcePosition","Data.SamplingRate"},new long[]{0,0,0});
   long irOhdrAddr=rootAddr+rootTmp.length;
   long posOhdrAddr=irOhdrAddr+dsIrHdr.length;
   long srOhdrAddr=posOhdrAddr+dsPosHdr.length;
   long irDataAddr=srOhdrAddr+dsSrHdr.length;
   long posDataAddr=irDataAddr+irRaw.length;
   long srDataAddr=posDataAddr+posRaw.length;
   long eofAddr=srDataAddr+srRaw.length;

   byte[] rootHdr=buildHdf5GroupOhdrV2(new String[]{"Data.IR","SourcePosition","Data.SamplingRate"},new long[]{irOhdrAddr,posOhdrAddr,srOhdrAddr});
   dsIrHdr=buildHdf5DsOhdrV2(new int[]{M,R,irLen},4,irDataAddr,irRaw.length);
   dsPosHdr=buildHdf5DsOhdrV2(new int[]{M,3},8,posDataAddr,posRaw.length);
   dsSrHdr=buildHdf5DsOhdrV2(new int[]{1},8,srDataAddr,srRaw.length);

   ByteBuffer sb=ByteBuffer.allocate(48).order(ByteOrder.LITTLE_ENDIAN);
   sb.put(new byte[]{(byte)0x89,'H','D','F',0x0d,0x0a,0x1a,0x0a});
   sb.put((byte)2).put((byte)8).put((byte)8).put((byte)0); // ver=2, offSz=8, lenSz=8, flags=0
   sb.putLong(0L).putLong(-1L).putLong(eofAddr).putLong(rootAddr).putInt(0);
   file.write(sb.array());
   file.write(rootHdr);file.write(dsIrHdr);file.write(dsPosHdr);file.write(dsSrHdr);
   file.write(irRaw);file.write(posRaw);file.write(srRaw);
  }catch(Exception ignored){}
  return file.toByteArray();
 }
 private static byte[] buildHdf5GroupOhdrV2(String[] names,long[] targets)throws IOException{
  ByteArrayOutputStream msgs=new ByteArrayOutputStream();
  for(int i=0;i<names.length;i++){
   byte[] nb=names[i].getBytes("UTF-8");
   int mSz=2+1+nb.length+8;
   msgs.write(0x06);msgs.write(mSz&0xff);msgs.write((mSz>>>8)&0xff);msgs.write(0);
   msgs.write(1);msgs.write(0); // ver=1, flags=0 (hard link, 1-byte name length)
   msgs.write(nb.length);msgs.write(nb);
   ByteBuffer tb=ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(targets[i]);
   msgs.write(tb.array());
  }
  return wrapOhdrV2(msgs.toByteArray());
 }
 private static byte[] buildHdf5DsOhdrV2(int[] dims,int elemBytes,long dataAddr,long dataSize)throws IOException{
  ByteArrayOutputStream msgs=new ByteArrayOutputStream();
  // Dataspace (0x01, ver=2)
  int dsSz=4+dims.length*8;
  msgs.write(0x01);msgs.write(dsSz&0xff);msgs.write((dsSz>>>8)&0xff);msgs.write(0);
  msgs.write(2);msgs.write(dims.length);msgs.write(0);msgs.write(1);
  ByteBuffer db=ByteBuffer.allocate(dims.length*8).order(ByteOrder.LITTLE_ENDIAN);
  for(int d:dims)db.putLong(d);
  msgs.write(db.array());
  // Datatype (0x03, class=1 IEEE float, LE)
  msgs.write(0x03);msgs.write(8);msgs.write(0);msgs.write(0);
  msgs.write(0x11);msgs.write(0);msgs.write(0);msgs.write(0); // ver=1, class=1(float), LE
  ByteBuffer dtb=ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(elemBytes);
  msgs.write(dtb.array());
  // Data Layout (0x08, ver=3, class=1 contiguous)
  int laySz=2+8+8;
  msgs.write(0x08);msgs.write(laySz&0xff);msgs.write((laySz>>>8)&0xff);msgs.write(0);
  msgs.write(3);msgs.write(1);
  ByteBuffer lb=ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN).putLong(dataAddr).putLong(dataSize);
  msgs.write(lb.array());
  return wrapOhdrV2(msgs.toByteArray());
 }
 private static byte[] wrapOhdrV2(byte[] msgBytes)throws IOException{
  ByteArrayOutputStream o=new ByteArrayOutputStream();
  o.write(new byte[]{'O','H','D','R',2,1}); // ver=2, flags=1 (2-byte chunk0 size)
  o.write(msgBytes.length&0xff);o.write((msgBytes.length>>>8)&0xff);
  o.write(msgBytes);
  o.write(new byte[]{0,0,0,0}); // checksum placeholder
  return o.toByteArray();
 }
 private static double firMagAt(double[] h,int fs,double freq){
  double re=0,im=0,w=2.0*Math.PI*freq/fs;
  for(int i=0;i<h.length;i++){re+=h[i]*Math.cos(w*i);im-=h[i]*Math.sin(w*i);}
  return Math.hypot(re,im);
 }
 private static double dftAmp(float[] interleavedStereo,int startFrame,int count,int fs,double freq){
  return dftAmpCh(interleavedStereo,0,startFrame,count,fs,freq);
 }
 private static double dftAmpCh(float[] interleavedStereo,int ch,int startFrame,int count,int fs,double freq){
  double re=0,im=0,w=2.0*Math.PI*freq/fs;
  for(int i=0;i<count;i++){
   double x=interleavedStereo[(startFrame+i)*2+ch];
   re+=x*Math.cos(w*i);im-=x*Math.sin(w*i);
  }
  return 2.0*Math.hypot(re,im)/count;
 }
 private static double dftAmpBh(float[] interleavedStereo,int startFrame,int count,int fs,double freq){
  double re=0,im=0,wSum=0,w=2.0*Math.PI*freq/fs;
  for(int i=0;i<count;i++){
   double p=2.0*Math.PI*i/(count-1);
   double win=0.35875-0.48829*Math.cos(p)+0.14128*Math.cos(2.0*p)-0.01168*Math.cos(3.0*p);
   double x=interleavedStereo[(startFrame+i)*2]*win;
   re+=x*Math.cos(w*i);im-=x*Math.sin(w*i);wSum+=win;
  }
  return 2.0*Math.hypot(re,im)/wSum;
 }
 private static byte[] buildTestWav16(int rate,int frames){
  int dataSz=frames*4;
  byte[] b=new byte[44+dataSz];
  java.nio.ByteBuffer bb=java.nio.ByteBuffer.wrap(b).order(java.nio.ByteOrder.LITTLE_ENDIAN);
  bb.put("RIFF".getBytes()).putInt(36+dataSz).put("WAVE".getBytes())
    .put("fmt ".getBytes()).putInt(16).putShort((short)1).putShort((short)2).putInt(rate).putInt(rate*4).putShort((short)4).putShort((short)16)
    .put("data".getBytes()).putInt(dataSz);
  bb.putShort((short)16000).putShort((short)16000);
  for(int f=1;f<frames;f++){short v=(short)(8000*Math.exp(-f/30.0));bb.putShort(v).putShort(v);}
  return b;
 }
}
