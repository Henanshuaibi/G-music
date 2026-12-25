package cn.pulse.player;
/** Fourier analysis of decoded PCM before any device volume is applied. */
public final class PcmSignal {
 public static final int SIZE=1024;
 private static final double[] HANN=new double[SIZE];
 private static final int[] BIT_REV=new int[SIZE];
 private static final double[] COS=new double[SIZE/2];
 private static final double[] SIN=new double[SIZE/2];
 static {
  int bits=Integer.numberOfTrailingZeros(SIZE);
  for(int i=0;i<SIZE;i++){
   HANN[i]=0.5-0.5*Math.cos(2.0*Math.PI*i/(SIZE-1));
   BIT_REV[i]=Integer.reverse(i)>>>(32-bits);
  }
  for(int i=0;i<SIZE/2;i++){
   double a=-2.0*Math.PI*i/SIZE;
   COS[i]=Math.cos(a);
   SIN[i]=Math.sin(a);
  }
 }
 public final byte[] wave=new byte[SIZE],fft=new byte[SIZE];
 public PcmSignal(float[] samples){
  double[] re=new double[SIZE],im=new double[SIZE];
  for(int i=0;i<SIZE;i++){
   float value=Math.max(-1f,Math.min(1f,samples[i]));
   wave[i]=(byte)Math.max(0,Math.min(255,128+Math.round(value*127f)));
   re[BIT_REV[i]]=value*HANN[i];
  }
  for(int len=2;len<=SIZE;len<<=1){
   int half=len>>1,step=SIZE/len;
   for(int i=0;i<SIZE;i+=len){
    for(int k=0;k<half;k++){
     int tw=k*step;
     double c=COS[tw],s=SIN[tw];
     int a=i+k,b=a+half;
     double rr=re[b]*c-im[b]*s,ii=re[b]*s+im[b]*c;
     re[b]=re[a]-rr;im[b]=im[a]-ii;re[a]+=rr;im[a]+=ii;
    }
   }
  }
  for(int k=1;k<SIZE/2;k++){fft[2*k]=quantize(re[k]*508/SIZE);fft[2*k+1]=quantize(im[k]*508/SIZE);}
 }
 private static byte quantize(double x){return (byte)Math.max(-127,Math.min(127,Math.round(x)));}
}
