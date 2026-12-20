package com.betterstremio.manager;
import java.io.*;import java.nio.charset.StandardCharsets;import java.security.*;import java.util.*;import java.util.zip.*;import org.json.*;

public final class PatchEngine {
 public static final String VANILLA="com.stremio.one", CLONE="com.bstremio.tv", MARKER="assets/betterstremio-tv/apk-release.json";
 static final long MAX_APK=300L*1024*1024; static final int MAX_ENTRY=32*1024*1024;
 public interface Progress {void say(String message);}
 static String hex(byte[] b){StringBuilder s=new StringBuilder();for(byte x:b)s.append(String.format(Locale.ROOT,"%02x",x&255));return s.toString();}
 static String sha(byte[] b)throws Exception{return hex(MessageDigest.getInstance("SHA-256").digest(b));}
 static String sha(File f)throws Exception{MessageDigest d=MessageDigest.getInstance("SHA-256");try(InputStream in=new FileInputStream(f)){byte[] b=new byte[65536];for(int n;(n=in.read(b))!=-1;)d.update(b,0,n);}return hex(d.digest());}
 static byte[] read(InputStream stream,int max)throws IOException{try(InputStream in=stream;ByteArrayOutputStream out=new ByteArrayOutputStream()){byte[] b=new byte[65536];int n;while((n=in.read(b))!=-1){if(out.size()+n>max)throw new IOException("Entry too large");out.write(b,0,n);}return out.toByteArray();}}
 static byte[] entry(ZipFile z,String name,int max)throws IOException{ZipEntry e=z.getEntry(name);if(e==null||e.isDirectory()||e.getSize()>max)throw new IOException("Missing or invalid patch entry: "+name);return read(z.getInputStream(e),max);}
 public static JSONObject index(ZipFile pack)throws Exception{JSONObject i=new JSONObject(new String(entry(pack,"index.json",65536),StandardCharsets.UTF_8));if(i.getInt("format")!=1||!CLONE.equals(i.getString("package"))||!i.getString("version").matches("[0-9]{1,6}\\.[0-9]{1,6}\\.[0-9]{1,6}"))throw new IOException("Unsupported patch pack");return i;}
 public static JSONObject variant(JSONObject i,String hash)throws Exception{JSONArray a=i.getJSONArray("variants");for(int n=0;n<a.length();n++){JSONObject v=a.getJSONObject(n);if(hash.equals(v.getString("sourceSha256")))return v;}return null;}
 public static int cmp(String a,String b){String[] x=a.split("\\."),y=b.split("\\.");if(x.length!=3||y.length!=3)throw new IllegalArgumentException("Version");for(int j=0;j<3;j++){int c=Integer.compare(Integer.parseInt(x[j]),Integer.parseInt(y[j]));if(c!=0)return c;}return 0;}
 static byte[] apply(byte[] old,InputStream stream,int expected)throws Exception{
  if(expected<0||expected>MAX_ENTRY)throw new IOException("Invalid patch size");
  try(DataInputStream in=new DataInputStream(new BufferedInputStream(new GZIPInputStream(stream)))){
   byte[] magic=new byte[5];in.readFully(magic);if(!Arrays.equals(magic,"BSDP1".getBytes(StandardCharsets.US_ASCII))||in.readInt()!=expected)throw new IOException("Invalid delta");
   byte[] out=new byte[expected];int at=0;
   for(int ops=0;ops<expected+1;ops++){
    int type=in.readUnsignedByte();
    if(type=='E'){if(at!=expected||in.read()!=-1)throw new IOException("Incomplete delta");return out;}
    if(type=='C'){int from=in.readInt(),len=in.readInt();if(from<0||len<=0||from>old.length-len||at>out.length-len)throw new IOException("Invalid delta copy");System.arraycopy(old,from,out,at,len);at+=len;}
    else if(type=='L'){int len=in.readInt();if(len<=0||at>out.length-len)throw new IOException("Invalid literal");in.readFully(out,at,len);at+=len;}
    else throw new IOException("Unknown delta operation");
   }
  }throw new IOException("Delta operation limit");
 }
 static class Count extends FilterOutputStream{long n;Count(OutputStream o){super(o);}public void write(int b)throws IOException{out.write(b);n++;}public void write(byte[]b,int o,int l)throws IOException{out.write(b,o,l);n+=l;}}
 static void align(ZipEntry e,Count c){int a=e.getName().startsWith("lib/")&&e.getName().endsWith(".so")?16384:4;long start=c.n+30+e.getName().getBytes(StandardCharsets.UTF_8).length;int pad=(int)((a-start%a)%a);if(pad>0&&pad<4)pad+=a;if(pad>0){byte[] extra=new byte[pad];extra[0]=0x35;extra[1]=(byte)0xd9;extra[2]=(byte)(pad-4);extra[3]=(byte)((pad-4)>>8);e.setExtra(extra);}}
 static void add(ZipOutputStream out,Count c,String name,byte[] data,boolean stored)throws IOException{ZipEntry e=new ZipEntry(name);e.setTime(946684800000L);if(stored){CRC32 crc=new CRC32();crc.update(data);e.setMethod(0);e.setSize(data.length);e.setCompressedSize(data.length);e.setCrc(crc.getValue());align(e,c);}out.putNextEntry(e);out.write(data);out.closeEntry();}
 static Map<String,JSONObject> mapping(JSONArray a)throws Exception{Map<String,JSONObject> m=new LinkedHashMap<>();for(int j=0;j<a.length();j++){JSONObject x=a.getJSONObject(j);String n=x.getString("name");if(n.startsWith("/")||n.contains("..")||m.put(n,x)!=null)throw new IOException("Invalid patch target");}return m;}
 public static void build(File original,File packFile,File output,Progress progress)throws Exception{
  if(original.length()<=0||original.length()>MAX_APK)throw new IOException("Unsupported APK size");
  progress.say("Checking the official APK fingerprint…");String hash=sha(original);
  try(ZipFile pack=new ZipFile(packFile);ZipFile originalZip=new ZipFile(original)){
   JSONObject v=variant(index(pack),hash);
   if(v==null)throw new IOException("This Stremio build is not supported by available patches. Vanilla Stremio has not been changed.");
   Map<String,JSONObject> edits=mapping(v.getJSONArray("entries")),extras=mapping(v.getJSONArray("extras"));
   try(Count count=new Count(new BufferedOutputStream(new FileOutputStream(output)));ZipOutputStream out=new ZipOutputStream(count)){
    out.setLevel(1);Set<String> seen=new HashSet<>();
    for(Enumeration<? extends ZipEntry> en=originalZip.entries();en.hasMoreElements();){
     ZipEntry old=en.nextElement();String n=old.getName();if(!seen.add(n))throw new IOException("Duplicate APK entry");
     if(n.matches("(?i)META-INF/[^/]+\\.(RSA|DSA|EC|SF)")||n.equalsIgnoreCase("META-INF/MANIFEST.MF"))continue;
     if(extras.containsKey(n))throw new IOException("Already patched APK");
     JSONObject e=edits.remove(n);
     if(e!=null){progress.say("Patching "+n+"…");byte[] before=entry(originalZip,n,MAX_ENTRY);
      if(!sha(before).equals(e.getString("old")))throw new IOException("Patch input mismatch: "+n);
      ZipEntry delta=pack.getEntry(e.getString("patch"));if(delta==null)throw new IOException("Missing delta");
      byte[] after=apply(before,pack.getInputStream(delta),e.getInt("size"));if(!sha(after).equals(e.getString("new")))throw new IOException("Patch output mismatch: "+n);
      add(out,count,n,after,old.getMethod()==0||n.equals("resources.arsc"));continue;
     }
     ZipEntry next=new ZipEntry(n);next.setTime(946684800000L);
     if(old.getMethod()==0){next.setMethod(0);next.setSize(old.getSize());next.setCompressedSize(old.getSize());next.setCrc(old.getCrc());align(next,count);}
     out.putNextEntry(next);try(InputStream in=originalZip.getInputStream(old)){byte[] b=new byte[65536];int z;while((z=in.read(b))!=-1)out.write(b,0,z);}out.closeEntry();
    }
    if(!edits.isEmpty())throw new IOException("Missing patch targets");
    for(JSONObject e:extras.values()){String n=e.getString("name");byte[] b=entry(pack,e.getString("asset"),MAX_ENTRY);if(b.length!=e.getInt("size")||!sha(b).equals(e.getString("new")))throw new IOException("Invalid added file");add(out,count,n,b,false);}
   }
  }catch(Exception e){output.delete();throw e;}
 }
}
