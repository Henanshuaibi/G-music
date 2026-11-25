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
  expect(soFile.isFile() && UsbDacDriver.loadLibraryFile(soFile.getAbsolutePath()) && UsbDacDriver.isNativeReady(),"load libgmusic_uac.so in ART");
  expect(UsbDacDriver.nativeGetSpeed(-1)==0,"JNI nativeGetSpeed(-1) invocation");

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
  proc.reset();proc.process(hot,0,hot.length,2,48000,new HiFiDsp.Config(3,2));
  for(float sample:hot)expect(Math.abs(sample)<=1.0f && !Float.isNaN(sample),"soft ceiling prevents clipping");

  System.out.println("PASS: 64-bit HiFiDsp (IE 200 & TRN Mermaid PEQ, M/S stage, Ceiling), UAC 1.0/2.0 anti-stall JNI, and 96kHz/24-bit device decode");
 }
}
