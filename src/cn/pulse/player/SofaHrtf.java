package cn.pulse.player;
import android.content.Context;
import android.net.Uri;
import org.json.*;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.Inflater;

/**
 * Real AES69 .sofa (HDF5 v0/v2, contiguous & deflate-chunked) + JSON/WAV Personal 3D HRTF Importer.
 * Parses horizontal-plane binaural HRIR rings (Data.IR, SourcePosition, Data.SamplingRate) with zero
 * external native HDF5 bloat, normalizes diffuse-field gain, and provides ITD-aligned 360-degree
 * azimuth interpolation for head-tracked spatial audio.
 */
public final class SofaHrtf {
 private static final String SAVED_FILE="custom_hrtf.sofa";
 private static final int MAX_IR_LEN=256;

 public static final class Entry {
  public final double azDeg; // normalized [-180, +180), + = left, - = right, 0 = front
  public final float[] l,r;
  public final float delayL,delayR; // onset delay in samples for comb-free ITD-aligned interpolation
  Entry(double azDeg,float[] l,float[] r){
   this.azDeg=wrapAz(azDeg);
   this.l=l;this.r=r;
   this.delayL=estimateOnset(l);
   this.delayR=estimateOnset(r);
  }
 }

 public static final class Table {
  public final String name;
  public final int sampleRate;
  public final int irLen;
  public final Entry[] entries; // sorted ascending by azDeg in [-180, +180)
  public Table(String name,int sampleRate,int irLen,Entry[] entries){
   this.name=name==null?"Custom SOFA":name;
   this.sampleRate=sampleRate;
   this.irLen=irLen;
   this.entries=entries;
  }
  public int count(){return entries==null?0:entries.length;}

  /** Interpolates L/R HRIR pair for any 360-deg azimuth (0=front, +30=front-left, -30=front-right). */
  public void sampleAzimuth(double azDeg,float[] outL,float[] outR){
   int len=Math.min(irLen,Math.min(outL.length,outR.length));
   if(entries==null || entries.length==0){
    Arrays.fill(outL,0f);Arrays.fill(outR,0f);
    if(len>0){outL[0]=1f;outR[0]=1f;}
    return;
   }
   double az=wrapAz(azDeg);
   int n=entries.length;
   if(n==1){
    System.arraycopy(entries[0].l,0,outL,0,len);
    System.arraycopy(entries[0].r,0,outR,0,len);
    return;
   }
   int hi=0;
   while(hi<n && entries[hi].azDeg<az)hi++;
   int lo=(hi==0)?(n-1):(hi-1);
   if(hi>=n)hi=0;
   Entry e0=entries[lo],e1=entries[hi];
   double d0=e0.azDeg,d1=e1.azDeg;
   if(d1<d0)d1+=360.0;
   double target=az;
   if(target<d0)target+=360.0;
   double span=Math.max(1e-6,d1-d0);
   double t=Math.max(0.0,Math.min(1.0,(target-d0)/span));
   blendAligned(e0.l,e0.delayL,e1.l,e1.delayL,(float)t,outL,len);
   blendAligned(e0.r,e0.delayR,e1.r,e1.delayR,(float)t,outR,len);
  }
 }

 private static volatile Table activeTable;
 private static volatile int sofaVersion=0;
 private static volatile String savedName="";

 public static Table current(){return activeTable;}
 public static int version(){return sofaVersion;}
 public static boolean hasCustom(Context c){
  if(activeTable!=null)return true;
  if(c==null)return false;
  File f=new File(c.getFilesDir(),SAVED_FILE);
  return f.isFile() && f.length()>64;
 }
 public static String savedName(Context c){
  if(activeTable!=null && !activeTable.name.isEmpty())return activeTable.name;
  if(!savedName.isEmpty())return savedName;
  if(c==null)return "";
  String n=c.getSharedPreferences("playback",0).getString("customSofaName","");
  savedName=n==null?"":n;
  return savedName;
 }

 public static void preload(Context c){
  if(c==null || activeTable!=null)return;
  File f=new File(c.getFilesDir(),SAVED_FILE);
  if(!f.isFile() || f.length()<64)return;
  try(FileInputStream fis=new FileInputStream(f)){
   byte[] raw=readAll(fis,16*1024*1024);
   Table t=parseAny(raw,savedName(c));
   if(t!=null){activeTable=t;sofaVersion++;}
  }catch(Throwable ignored){}
 }

 public static Table importUri(Context c,Uri uri,String displayName)throws Exception{
  if(c==null || uri==null)throw new IOException("无效的文件路径");
  byte[] raw;
  try(InputStream in=c.getContentResolver().openInputStream(uri)){
   if(in==null)throw new IOException("无法读取 HRTF 文件");
   raw=readAll(in,16*1024*1024);
  }
  String cleanName=(displayName==null || displayName.trim().isEmpty())?"个人 .sofa 头模":displayName.trim();
  Table t=parseAny(raw,cleanName);
  if(t==null || t.count()==0)throw new IOException("未识别出有效的 .sofa / HRIR 声学数据");
  File f=new File(c.getFilesDir(),SAVED_FILE);
  try(FileOutputStream fos=new FileOutputStream(f)){fos.write(raw);}
  c.getSharedPreferences("playback",0).edit().putString("customSofaName",cleanName).apply();
  savedName=cleanName;
  activeTable=t;
  sofaVersion++;
  return t;
 }

 public static void clear(Context c){
  activeTable=null;savedName="";sofaVersion++;
  if(c!=null){
   new File(c.getFilesDir(),SAVED_FILE).delete();
   c.getSharedPreferences("playback",0).edit().remove("customSofaName").apply();
  }
 }

 public static Table parseAny(byte[] raw,String name){
  if(raw==null || raw.length<32)return null;
  // 1. Standard AES69 HDF5 .sofa binary (\x89HDF\r\n\x1a\n)
  if(raw.length>=48 && (raw[0]&0xff)==0x89 && raw[1]=='H' && raw[2]=='D' && raw[3]=='F'
     && raw[4]==0x0d && raw[5]==0x0a && raw[6]==0x1a && raw[7]==0x0a){
   Table t=parseHdf5Sofa(raw,name);
   if(t!=null)return t;
  }
  // 2. Stereo WAV front-pair HRIR (RIFF....WAVE) -> auto-expand around 360 deg via symmetry
  if(raw.length>=44 && raw[0]=='R' && raw[1]=='I' && raw[2]=='F' && raw[3]=='F'
     && raw[8]=='W' && raw[9]=='A' && raw[10]=='V' && raw[11]=='E'){
   Table t=parseWavHrir(raw,name);
   if(t!=null)return t;
  }
  // 3. JSON HRIR table ({ "sampleRate": 48000, "entries": [{"az":30,"l":[...],"r":[...]}] })
  for(int i=0;i<Math.min(64,raw.length);i++){
   byte b=raw[i];
   if(b==' '||b=='\t'||b=='\r'||b=='\n')continue;
   if(b=='{')return parseJsonHrtf(new String(raw,StandardCharsets.UTF_8),name);
   break;
  }
  return null;
 }

 /* ------------------------------------------------------------------------
  * Pure-Java AES69 HDF5 .sofa Reader (Superblock v0/v1 & v2/v3, Contiguous & Deflate-Chunked)
  * ------------------------------------------------------------------------ */
 private static final class HdfDs {
  String name;
  int[] dims=new int[0];
  int elemSize=8; // 4=float32, 8=float64
  boolean isFloat=true;
  boolean bigEndian=false;
  int layoutClass=-1; // 0=compact, 1=contiguous, 2=chunked
  long dataAddr=-1,dataSize=0;
  byte[] compactData;
  int[] chunkDims;
  boolean deflate;
 }

 private static Table parseHdf5Sofa(byte[] raw,String name){
  try{
   int ver=raw[8]&0xff;
   int offSz,lenSz;
   long rootAddr;
   if(ver==0 || ver==1){
    offSz=raw[13]&0xff;lenSz=raw[14]&0xff;
    int symOff=(ver==0)?24:32; // root group symbol table entry starts at 24 (v0) or 32 (v1)
    // Symbol table entry: linkNameOff (offSz), objHeaderAddr (offSz), cacheType (4), reserved (4), scratch (16)
    rootAddr=readU(raw,symOff+offSz,offSz);
   }else if(ver==2 || ver==3){
    offSz=raw[9]&0xff;lenSz=raw[10]&0xff;
    // Superblock v2/v3: sig(8), ver(1), offSz(1), lenSz(1), flags(1), baseAddr(offSz), extAddr(offSz), eofAddr(offSz), rootAddr(offSz)
    rootAddr=readU(raw,12+3*offSz,offSz);
   }else return null;
   if(offSz!=4 && offSz!=8)return null;

   Map<String,Long> links=new HashMap<>();
   collectGroupLinks(raw,rootAddr,offSz,lenSz,links,0);
   Long irAddr=findKey(links,"Data.IR","IR");
   Long posAddr=findKey(links,"SourcePosition","Position");
   if(irAddr==null || posAddr==null)return null;
   HdfDs irDs=readDatasetMeta(raw,irAddr,offSz,lenSz,"Data.IR");
   HdfDs posDs=readDatasetMeta(raw,posAddr,offSz,lenSz,"SourcePosition");
   if(irDs==null || posDs==null || irDs.dims.length<3 || posDs.dims.length<2)return null;
   double[] irVals=readDatasetDoubles(raw,irDs,offSz,lenSz);
   double[] posVals=readDatasetDoubles(raw,posDs,offSz,lenSz);
   if(irVals==null || posVals==null)return null;

   int fs=48000;
   Long srAddr=findKey(links,"Data.SamplingRate","SamplingRate");
   if(srAddr!=null){
    HdfDs srDs=readDatasetMeta(raw,srAddr,offSz,lenSz,"Data.SamplingRate");
    if(srDs!=null){
     double[] srVals=readDatasetDoubles(raw,srDs,offSz,lenSz);
     if(srVals!=null && srVals.length>0 && srVals[0]>=8000 && srVals[0]<=384000)fs=(int)Math.round(srVals[0]);
    }
   }

   int M=irDs.dims[0],R=irDs.dims[1],N=irDs.dims[2];
   if(M<=0 || R<2 || N<8 || posDs.dims[0]<M || posDs.dims[1]<2)return null;
   if(irVals.length<M*R*N || posVals.length<M*posDs.dims[1])return null;
   int posCols=posDs.dims[1];

   // Pick minimum |elevation| horizontal ring (within 6 deg of best elevation)
   double minAbsEl=999.0;
   for(int m=0;m<M;m++){
    double el=posVals[m*posCols+1];
    if(Math.abs(el)<minAbsEl)minAbsEl=Math.abs(el);
   }
   int outN=Math.min(MAX_IR_LEN,N);
   List<Entry> list=new ArrayList<>();
   for(int m=0;m<M;m++){
    double az=posVals[m*posCols];
    double el=posVals[m*posCols+1];
    if(Math.abs(Math.abs(el)-minAbsEl)>8.0)continue;
    float[] l=new float[outN],r=new float[outN];
    int base=m*R*N;
    for(int i=0;i<outN;i++){
     l[i]=(float)irVals[base+i];
     r[i]=(float)irVals[base+N+i];
    }
    list.add(new Entry(az,l,r));
   }
   return buildNormalizedTable(name,fs,outN,list);
  }catch(Throwable ignored){
   return null;
  }
 }

 private static Long findKey(Map<String,Long> map,String... names){
  for(String n:names){
   if(map.containsKey(n))return map.get(n);
   for(Map.Entry<String,Long> e:map.entrySet()){
    if(e.getKey().equalsIgnoreCase(n))return e.getValue();
   }
  }
  return null;
 }

 private static void collectGroupLinks(byte[] raw,long objAddr,int offSz,int lenSz,Map<String,Long> out,int depth){
  if(depth>4 || objAddr<0 || objAddr>=raw.length-8)return;
  int p=(int)objAddr;
  if(raw[p]=='O' && raw[p+1]=='H' && raw[p+2]=='D' && raw[p+3]=='R'){
   // Object Header v2
   int flags=raw[p+5]&0xff;
   int off=p+6;
   if((flags&0x20)!=0)off+=16; // timestamps
   if((flags&0x10)!=0)off+=4;  // phase change
   int szBytes=1<<(flags&0x03);
   long chunk0Sz=readU(raw,off,szBytes);off+=szBytes;
   parseOhdrV2Messages(raw,off,(int)Math.min(raw.length,off+chunk0Sz),flags,offSz,lenSz,out,null);
  }else if((raw[p]&0xff)==1){
   // Object Header v1
   int msgCount=u16le(raw,p+2);
   int hdrSz=u32le(raw,p+8);
   int pos=p+16;
   int end=(int)Math.min(raw.length,pos+hdrSz);
   long symBtree=-1,symHeap=-1;
   for(int i=0;i<msgCount && pos+8<=end;i++){
    int mType=u16le(raw,pos),mSz=u16le(raw,pos+2);
    int mp=pos+8;
    if(mp+mSz>raw.length)break;
    if(mType==0x0011 && mSz>=2*offSz){ // Symbol Table message
     symBtree=readU(raw,mp,offSz);
     symHeap=readU(raw,mp+offSz,offSz);
    }else if(mType==0x0010 && mSz>=offSz+lenSz){ // Continuation
     long cAddr=readU(raw,mp,offSz),cLen=readU(raw,mp+offSz,lenSz);
     parseOhdrV1Chunk(raw,(int)cAddr,(int)Math.min(raw.length,cAddr+cLen),offSz,lenSz,out,null);
    }
    pos=mp+((mSz+7)&~7);
   }
   if(symBtree>=0 && symHeap>=0)readSymbolTableBtree(raw,symBtree,symHeap,offSz,lenSz,out);
  }
 }

 private static void parseOhdrV1Chunk(byte[] raw,int pos,int end,int offSz,int lenSz,Map<String,Long> links,HdfDs ds){
  while(pos+8<=end){
   int mType=u16le(raw,pos),mSz=u16le(raw,pos+2);
   int mp=pos+8;
   if(mSz<0 || mp+mSz>raw.length)break;
   if(links!=null && mType==0x0011 && mSz>=2*offSz){
    readSymbolTableBtree(raw,readU(raw,mp,offSz),readU(raw,mp+offSz,offSz),offSz,lenSz,links);
   }else if(ds!=null){
    applyDsMessage(raw,mType,mp,mSz,offSz,lenSz,ds);
   }
   pos=mp+((mSz+7)&~7);
  }
 }

 private static void readSymbolTableBtree(byte[] raw,long btreeAddr,long heapAddr,int offSz,int lenSz,Map<String,Long> out){
  if(btreeAddr<0 || btreeAddr>=raw.length-24 || heapAddr<0 || heapAddr>=raw.length-24)return;
  int hp=(int)heapAddr;
  if(raw[hp]!='H'||raw[hp+1]!='E'||raw[hp+2]!='A'||raw[hp+3]!='P')return;
  // Local Heap v0: sig(4), ver(1), res(3), dataSegSz(lenSz), freeListOff(lenSz), dataSegAddr(offSz)
  long heapDataAddr=readU(raw,hp+8+2*lenSz,offSz);
  walkSymBtree(raw,btreeAddr,heapDataAddr,offSz,out,0);
 }

 private static void walkSymBtree(byte[] raw,long addr,long heapDataAddr,int offSz,Map<String,Long> out,int depth){
  if(depth>8 || addr<0 || addr>=raw.length-24)return;
  int p=(int)addr;
  if(raw[p]!='T'||raw[p+1]!='R'||raw[p+2]!='E'||raw[p+3]!='E')return;
  int nodeType=raw[p+4]&0xff,level=raw[p+5]&0xff,used=u16le(raw,p+6);
  if(nodeType!=0)return;
  int pos=p+8+2*offSz; // skip left/right sibling
  for(int i=0;i<used && pos+2*offSz<=raw.length;i++){
   pos+=offSz; // key (offset in local heap)
   long child=readU(raw,pos,offSz);pos+=offSz;
   if(level>0){
    walkSymBtree(raw,child,heapDataAddr,offSz,out,depth+1);
   }else{
    readSnod(raw,child,heapDataAddr,offSz,out);
   }
  }
 }

 private static void readSnod(byte[] raw,long addr,long heapDataAddr,int offSz,Map<String,Long> out){
  if(addr<0 || addr>=raw.length-8)return;
  int p=(int)addr;
  if(raw[p]!='S'||raw[p+1]!='N'||raw[p+2]!='O'||raw[p+3]!='D')return;
  int n=u16le(raw,p+6);
  int pos=p+8;
  int entrySz=2*offSz+24;
  for(int i=0;i<n && pos+entrySz<=raw.length;i++){
   long nameOff=readU(raw,pos,offSz);
   long objAddr=readU(raw,pos+offSz,offSz);
   String nm=readCString(raw,heapDataAddr+nameOff);
   if(!nm.isEmpty() && objAddr>0 && objAddr<raw.length)out.put(nm,objAddr);
   pos+=entrySz;
  }
 }

 private static void parseOhdrV2Messages(byte[] raw,int pos,int end,int ohFlags,int offSz,int lenSz,Map<String,Long> links,HdfDs ds){
  boolean hasOrder=(ohFlags&0x04)!=0;
  while(pos+4<=end){
   int mType=raw[pos]&0xff,mSz=u16le(raw,pos+1);
   int mp=pos+4+(hasOrder?2:0);
   if(mp+mSz>end || mp+mSz>raw.length)break;
   if(mType==0x0010 && mSz>=offSz+lenSz){ // Continuation chunk (OCHK)
    long cAddr=readU(raw,mp,offSz),cLen=readU(raw,mp+offSz,lenSz);
    if(cAddr>=0 && cAddr+4<raw.length && raw[(int)cAddr]=='O' && raw[(int)cAddr+1]=='C' && raw[(int)cAddr+2]=='H' && raw[(int)cAddr+3]=='K'){
     parseOhdrV2Messages(raw,(int)cAddr+4,(int)Math.min(raw.length,cAddr+cLen-4),ohFlags,offSz,lenSz,links,ds);
    }
   }else if(links!=null && mType==0x0006 && mSz>=4){ // Link message (compact group)
    int lf=raw[mp+1]&0xff;
    int lp=mp+2;
    int linkType=((lf&0x08)!=0)?(raw[lp++]&0xff):0; // 0 = hard link
    if((lf&0x04)!=0)lp+=8; // creation order
    if((lf&0x10)!=0)lp+=1; // charset
    int nameLenSz=1<<(lf&0x03);
    int nameLen=(int)readU(raw,lp,nameLenSz);lp+=nameLenSz;
    if(linkType==0 && lp+nameLen+offSz<=mp+mSz){
     String nm=new String(raw,lp,nameLen,StandardCharsets.UTF_8);
     long target=readU(raw,lp+nameLen,offSz);
     links.put(nm,target);
    }
   }else if(ds!=null){
    applyDsMessage(raw,mType,mp,mSz,offSz,lenSz,ds);
   }
   pos=mp+mSz;
  }
 }

 private static HdfDs readDatasetMeta(byte[] raw,long addr,int offSz,int lenSz,String name){
  if(addr<0 || addr>=raw.length-12)return null;
  HdfDs ds=new HdfDs();ds.name=name;
  int p=(int)addr;
  if(raw[p]=='O' && raw[p+1]=='H' && raw[p+2]=='D' && raw[p+3]=='R'){
   int flags=raw[p+5]&0xff;int off=p+6;
   if((flags&0x20)!=0)off+=16;if((flags&0x10)!=0)off+=4;
   int szBytes=1<<(flags&0x03);
   long chunk0Sz=readU(raw,off,szBytes);off+=szBytes;
   parseOhdrV2Messages(raw,off,(int)Math.min(raw.length,off+chunk0Sz),flags,offSz,lenSz,null,ds);
  }else if((raw[p]&0xff)==1){
   int msgCount=u16le(raw,p+2),hdrSz=u32le(raw,p+8);
   int pos=p+16,end=(int)Math.min(raw.length,pos+hdrSz);
   for(int i=0;i<msgCount && pos+8<=end;i++){
    int mType=u16le(raw,pos),mSz=u16le(raw,pos+2),mp=pos+8;
    if(mp+mSz>raw.length)break;
    if(mType==0x0010 && mSz>=offSz+lenSz){
     long cAddr=readU(raw,mp,offSz),cLen=readU(raw,mp+offSz,lenSz);
     parseOhdrV1Chunk(raw,(int)cAddr,(int)Math.min(raw.length,cAddr+cLen),offSz,lenSz,null,ds);
    }else applyDsMessage(raw,mType,mp,mSz,offSz,lenSz,ds);
    pos=mp+((mSz+7)&~7);
   }
  }
  return ds.layoutClass>=0?ds:null;
 }

 private static void applyDsMessage(byte[] raw,int mType,int mp,int mSz,int offSz,int lenSz,HdfDs ds){
  if(mType==0x0001 && mSz>=4){ // Dataspace
   int ver=raw[mp]&0xff,rank=raw[mp+1]&0xff;
   int off=(ver==1)?(mp+8):(mp+4);
   if(rank==0){ds.dims=new int[]{1};}
   else if(rank<=6 && off+rank*lenSz<=mp+mSz){
    ds.dims=new int[rank];
    for(int d=0;d<rank;d++)ds.dims[d]=(int)readU(raw,off+d*lenSz,lenSz);
   }
  }else if(mType==0x0003 && mSz>=8){ // Datatype
   int cls=raw[mp]&0x0f;
   int bf1=raw[mp+1]&0xff;
   ds.isFloat=(cls==1);
   ds.bigEndian=(bf1&1)!=0;
   ds.elemSize=u32le(raw,mp+4);
  }else if(mType==0x000b && mSz>=4){ // Filter pipeline (detect deflate = filter id 1)
   int ver=raw[mp]&0xff,nF=raw[mp+1]&0xff;
   int fp=mp+(ver==1?8:2);
   for(int i=0;i<nF && fp+4<=mp+mSz;i++){
    int fid=u16le(raw,fp);
    if(fid==1)ds.deflate=true;
    int nameLen=(ver==1 || fid>=256)?u16le(raw,fp+2):0;
    int pOff=(ver==1 || fid>=256)?(fp+8+((nameLen+7)&~7)):(fp+6);
    int nVals=(ver==1 || fid>=256)?u16le(raw,fp+6):u16le(raw,fp+4);
    fp=pOff+nVals*4;
    if(ver==1)fp=(fp+7)&~7;
   }
  }else if(mType==0x0008 && mSz>=4){ // Data Layout
   int ver=raw[mp]&0xff;
   if(ver==3 || ver==4){
    ds.layoutClass=raw[mp+1]&0xff;
    if(ds.layoutClass==0 && mSz>=4){ // compact
     int sz=u16le(raw,mp+2);
     if(mp+4+sz<=raw.length){ds.compactData=Arrays.copyOfRange(raw,mp+4,mp+4+sz);}
    }else if(ds.layoutClass==1 && mSz>=2+offSz+lenSz){ // contiguous
     ds.dataAddr=readU(raw,mp+2,offSz);
     ds.dataSize=readU(raw,mp+2+offSz,lenSz);
    }else if(ds.layoutClass==2 && ver==3 && mSz>=3+offSz+4){ // chunked v3 (B-tree v1)
     int nd=raw[mp+2]&0xff;
     ds.dataAddr=readU(raw,mp+3,offSz);
     int dp=mp+3+offSz;
     if(nd>=1 && nd<=6 && dp+nd*4<=mp+mSz){
      ds.chunkDims=new int[nd];
      for(int d=0;d<nd;d++)ds.chunkDims[d]=u32le(raw,dp+d*4);
     }
    }
   }
  }
 }

 private static double[] readDatasetDoubles(byte[] raw,HdfDs ds,int offSz,int lenSz){
  if(!ds.isFloat || (ds.elemSize!=4 && ds.elemSize!=8))return null;
  int total=1;
  for(int d:ds.dims)total*=Math.max(1,d);
  if(total<=0 || total>4_000_000)return null;
  if(ds.layoutClass==0 && ds.compactData!=null){
   return decodeFloatArray(ds.compactData,0,total,ds.elemSize,ds.bigEndian);
  }
  if(ds.layoutClass==1 && ds.dataAddr>=0 && ds.dataAddr+(long)total*ds.elemSize<=raw.length){
   return decodeFloatArray(raw,(int)ds.dataAddr,total,ds.elemSize,ds.bigEndian);
  }
  if(ds.layoutClass==2 && ds.chunkDims!=null && ds.dataAddr>=0){
   double[] out=new double[total];
   readChunkedBtree(raw,ds.dataAddr,ds,offSz,out,0);
   return out;
  }
  return null;
 }

 private static void readChunkedBtree(byte[] raw,long addr,HdfDs ds,int offSz,double[] out,int depth){
  if(depth>8 || addr<0 || addr>=raw.length-24)return;
  int p=(int)addr;
  if(raw[p]!='T'||raw[p+1]!='R'||raw[p+2]!='E'||raw[p+3]!='E')return;
  int nodeType=raw[p+4]&0xff,level=raw[p+5]&0xff,used=u16le(raw,p+6);
  if(nodeType!=1)return;
  int rank=ds.dims.length;
  int keySz=8+(rank+1)*8; // chunkBytes(4) + filterMask(4) + (rank+1)*uint64 coords
  int pos=p+8+2*offSz;
  for(int i=0;i<used && pos+keySz+offSz<=raw.length;i++){
   int cBytes=u32le(raw,pos);
   int[] coords=new int[rank];
   for(int d=0;d<rank;d++)coords[d]=(int)readU(raw,pos+8+d*8,8);
   long child=readU(raw,pos+keySz,offSz);
   pos+=keySz+offSz;
   if(level>0){
    readChunkedBtree(raw,child,ds,offSz,out,depth+1);
   }else if(child>=0 && child+cBytes<=raw.length){
    byte[] chunk=ds.deflate?inflateBytes(raw,(int)child,cBytes):Arrays.copyOfRange(raw,(int)child,(int)child+cBytes);
    if(chunk!=null)copyChunkInto(chunk,coords,ds,out);
   }
  }
 }

 private static void copyChunkInto(byte[] chunk,int[] coords,HdfDs ds,double[] out){
  int rank=ds.dims.length;
  int cTot=1;for(int d=0;d<rank;d++)cTot*=ds.chunkDims[d];
  if(chunk.length<cTot*ds.elemSize)return;
  double[] vals=decodeFloatArray(chunk,0,cTot,ds.elemSize,ds.bigEndian);
  if(rank==1){
   for(int i=0;i<ds.chunkDims[0];i++){
    int gi=coords[0]+i;if(gi<ds.dims[0])out[gi]=vals[i];
   }
  }else if(rank==2){
   int c0=ds.chunkDims[0],c1=ds.chunkDims[1],d1=ds.dims[1];
   for(int i=0;i<c0;i++){
    int gi=coords[0]+i;if(gi>=ds.dims[0])continue;
    for(int j=0;j<c1;j++){
     int gj=coords[1]+j;if(gj<d1)out[gi*d1+gj]=vals[i*c1+j];
    }
   }
  }else if(rank==3){
   int c0=ds.chunkDims[0],c1=ds.chunkDims[1],c2=ds.chunkDims[2];
   int d1=ds.dims[1],d2=ds.dims[2];
   for(int i=0;i<c0;i++){
    int gi=coords[0]+i;if(gi>=ds.dims[0])continue;
    for(int j=0;j<c1;j++){
     int gj=coords[1]+j;if(gj>=d1)continue;
     for(int k=0;k<c2;k++){
      int gk=coords[2]+k;if(gk<d2)out[(gi*d1+gj)*d2+gk]=vals[(i*c1+j)*c2+k];
     }
    }
   }
  }
 }

 private static byte[] inflateBytes(byte[] raw,int off,int len){
  Inflater inf=new Inflater();
  try{
   inf.setInput(raw,off,len);
   ByteArrayOutputStream bos=new ByteArrayOutputStream(len*2);
   byte[] tmp=new byte[4096];
   while(!inf.finished()){
    int n=inf.inflate(tmp);
    if(n>0)bos.write(tmp,0,n);
    else if(inf.needsInput() || inf.needsDictionary())break;
   }
   return bos.toByteArray();
  }catch(Exception e){return null;}finally{inf.end();}
 }

 private static double[] decodeFloatArray(byte[] buf,int off,int count,int elemSize,boolean be){
  ByteBuffer bb=ByteBuffer.wrap(buf,off,count*elemSize).order(be?ByteOrder.BIG_ENDIAN:ByteOrder.LITTLE_ENDIAN);
  double[] out=new double[count];
  if(elemSize==4){for(int i=0;i<count;i++)out[i]=bb.getFloat();}
  else{for(int i=0;i<count;i++)out[i]=bb.getDouble();}
  return out;
 }

 /* ------------------------------------------------------------------------
  * JSON & Stereo WAV HRIR Importers
  * ------------------------------------------------------------------------ */
 private static Table parseJsonHrtf(String text,String name){
  try{
   JSONObject root=new JSONObject(text);
   int fs=root.optInt("sampleRate",48000);
   JSONArray arr=root.optJSONArray("entries");
   if(arr==null || arr.length()==0)return null;
   List<Entry> list=new ArrayList<>();
   int maxN=0;
   for(int i=0;i<arr.length();i++){
    JSONObject o=arr.getJSONObject(i);
    double az=o.getDouble("az");
    JSONArray jl=o.getJSONArray("l"),jr=o.getJSONArray("r");
    int len=Math.min(MAX_IR_LEN,Math.min(jl.length(),jr.length()));
    if(len<4)continue;
    float[] l=new float[len],r=new float[len];
    for(int k=0;k<len;k++){l[k]=(float)jl.getDouble(k);r[k]=(float)jr.getDouble(k);}
    maxN=Math.max(maxN,len);
    list.add(new Entry(az,l,r));
   }
   if(list.isEmpty())return null;
   return buildNormalizedTable(name,fs,maxN,list);
  }catch(Throwable ignored){return null;}
 }

 private static Table parseWavHrir(byte[] raw,String name){
  Convolver.Impulse imp=Convolver.parseWavOrIrs(raw,48000);
  if(imp==null || imp.ll==null || imp.rr==null)return null;
  int len=Math.min(MAX_IR_LEN,imp.length);
  float[] l30=new float[len],r30=new float[len];
  for(int i=0;i<len;i++){l30[i]=(float)imp.ll[i];r30[i]=(float)imp.rr[i];}
  // Mirror +30 deg front-left HRIR to -30 deg front-right & synthesize center 0 deg
  float[] cL=new float[len];
  for(int i=0;i<len;i++)cL[i]=0.5f*(l30[i]+r30[i]);
  List<Entry> list=new ArrayList<>();
  list.add(new Entry(-30.0,r30.clone(),l30.clone()));
  list.add(new Entry(0.0,cL,cL.clone()));
  list.add(new Entry(30.0,l30,r30));
  return buildNormalizedTable(name,48000,len,list);
 }

 private static Table buildNormalizedTable(String name,int fs,int irLen,List<Entry> list){
  if(list.isEmpty())return null;
  Collections.sort(list,(a,b)->Double.compare(a.azDeg,b.azDeg));
  // Normalize overall energy across entries so loading any .sofa never clips or drops volume!
  double sumE=0;
  for(Entry e:list){
   double el=0,er=0;
   for(float v:e.l)el+=v*v;
   for(float v:e.r)er+=v*v;
   sumE+=0.5*(el+er);
  }
  double rms=Math.sqrt(Math.max(1e-9,sumE/list.size()));
  float scale=(float)(0.88/Math.max(1e-4,rms));
  Entry[] out=new Entry[list.size()];
  for(int i=0;i<list.size();i++){
   Entry src=list.get(i);
   float[] nl=new float[irLen],nr=new float[irLen];
   for(int k=0;k<Math.min(irLen,src.l.length);k++)nl[k]=src.l[k]*scale;
   for(int k=0;k<Math.min(irLen,src.r.length);k++)nr[k]=src.r[k]*scale;
   out[i]=new Entry(src.azDeg,nl,nr);
  }
  return new Table(name,fs,irLen,out);
 }

 public static double wrapAz(double deg){
  double a=deg%360.0;
  if(a>=180.0)a-=360.0;
  if(a<-180.0)a+=360.0;
  return a;
 }

 private static float estimateOnset(float[] ir){
  float pk=0f;
  for(float v:ir){float a=Math.abs(v);if(a>pk)pk=a;}
  if(pk<1e-6f)return 0f;
  float thr=pk*0.22f;
  for(int i=0;i<ir.length;i++){
   if(Math.abs(ir[i])>=thr)return i;
  }
  return 0f;
 }

 private static void blendAligned(float[] a,float da,float[] b,float db,float t,float[] out,int len){
  float targetD=da*(1f-t)+db*t;
  float shiftA=targetD-da,shiftB=targetD-db;
  float w0=1f-t,w1=t;
  for(int i=0;i<len;i++){
   out[i]=sampleLinear(a,i-shiftA)*w0+sampleLinear(b,i-shiftB)*w1;
  }
 }
 private static float sampleLinear(float[] x,float pos){
  if(pos<=0f)return (pos>-1f)?x[0]*(1f+pos):0f;
  int i0=(int)pos;
  if(i0>=x.length-1)return (i0==x.length-1)?x[i0]*(1f-(pos-i0)):0f;
  float f=pos-i0;
  return x[i0]*(1f-f)+x[i0+1]*f;
 }

 private static int u16le(byte[] b,int p){return (b[p]&0xff)|((b[p+1]&0xff)<<8);}
 private static int u32le(byte[] b,int p){return (b[p]&0xff)|((b[p+1]&0xff)<<8)|((b[p+2]&0xff)<<16)|((b[p+3]&0xff)<<24);}
 private static long readU(byte[] b,int p,int n){
  long v=0;
  for(int i=0;i<n && p+i<b.length;i++)v|=((long)(b[p+i]&0xff))<<(i*8);
  return v;
 }
 private static String readCString(byte[] b,long off){
  if(off<0 || off>=b.length)return "";
  int start=(int)off,end=start;
  while(end<b.length && b[end]!=0 && end-start<256)end++;
  return new String(b,start,end-start,StandardCharsets.UTF_8);
 }
 private static byte[] readAll(InputStream in,int maxBytes)throws IOException{
  ByteArrayOutputStream bos=new ByteArrayOutputStream();
  byte[] buf=new byte[8192];int n;
  while((n=in.read(buf))>0){
   bos.write(buf,0,n);
   if(bos.size()>maxBytes)throw new IOException("SOFA/HRTF 文件过大（上限 16 MB）");
  }
  return bos.toByteArray();
 }
}
