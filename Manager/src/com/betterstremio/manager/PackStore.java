package com.betterstremio.manager;
import android.content.Context;import java.io.*;import java.net.*;import java.security.*;import java.security.cert.*;import java.nio.charset.StandardCharsets;import java.util.zip.*;import org.json.*;

final class PackStore{
 static final String REPO="murdaware/BetterStremio-TV", NAME="BetterStremio-TV-PatchPack.zip";static final int MAX=50*1024*1024;
 static void copy(InputStream src,File dest,int max)throws IOException{try(InputStream in=src;FileOutputStream out=new FileOutputStream(dest)){byte[] b=new byte[65536];int n,total=0;while((n=in.read(b))!=-1){total+=n;if(total>max)throw new IOException("Patch pack too large");out.write(b,0,n);}out.getFD().sync();}}
 static void verify(Context c,File pack,File sig)throws Exception{
  PublicKey key;try(InputStream in=c.getAssets().open("patch-publisher.der")){key=CertificateFactory.getInstance("X.509").generateCertificate(in).getPublicKey();}
  Signature v=Signature.getInstance("SHA256withRSA");v.initVerify(key);try(InputStream in=new FileInputStream(pack)){byte[] b=new byte[65536];int n;while((n=in.read(b))!=-1)v.update(b,0,n);}
  byte[] signature=PatchEngine.read(new FileInputStream(sig),4096);if(!v.verify(signature))throw new IOException("Patch publisher signature is invalid");
 }
 static JSONObject index(File f)throws Exception{try(ZipFile z=new ZipFile(f)){return PatchEngine.index(z);}}
 static boolean host(String h,boolean asset){return asset?("github.com".equals(h)||"release-assets.githubusercontent.com".equals(h)||"objects.githubusercontent.com".equals(h)||"github-releases.githubusercontent.com".equals(h)):"api.github.com".equals(h);}
 static byte[] request(String url,boolean asset,int max,File target)throws Exception{
  URL u=new URL(url);
  for(int j=0;j<5;j++){
   if(!"https".equals(u.getProtocol())||!host(u.getHost(),asset)||u.getUserInfo()!=null||u.getPort()!=-1)throw new IOException("Untrusted patch URL");
   HttpURLConnection con=(HttpURLConnection)u.openConnection();try{
    con.setInstanceFollowRedirects(false);con.setConnectTimeout(7000);con.setReadTimeout(12000);con.setRequestProperty("User-Agent","BetterStremio-TV-Manager");
    int code=con.getResponseCode();if(asset&&code>=300&&code<400){String location=con.getHeaderField("Location");if(location==null)throw new IOException("No redirect");u=new URL(u,location);continue;}
    if(code!=200)throw new IOException("GitHub HTTP "+code);
    if(target==null)return PatchEngine.read(con.getInputStream(),max);copy(con.getInputStream(),target,max);return null;
   }finally{con.disconnect();}
  }throw new IOException("Too many redirects");
 }
 static File select(Context c,String sourceHash,PatchEngine.Progress p)throws Exception{
  File dir=new File(c.getFilesDir(),"packs");if(!dir.exists()&&!dir.mkdirs())throw new IOException("Cannot create patch folder");
  File bundled=new File(dir,"builtin.zip"),bs=new File(dir,"builtin.sig");copy(c.getAssets().open(NAME),bundled,MAX);copy(c.getAssets().open(NAME+".sig"),bs,4096);verify(c,bundled,bs);
  File current=bundled;JSONObject idx=index(bundled);
  File cached=new File(dir,"remote.zip"),cs=new File(dir,"remote.sig");
  try{if(cached.isFile()&&cs.isFile()){verify(c,cached,cs);JSONObject ci=index(cached);if(PatchEngine.variant(ci,sourceHash)!=null&&(PatchEngine.variant(idx,sourceHash)==null||PatchEngine.cmp(ci.getString("version"),idx.getString("version"))>0)){current=cached;idx=ci;}}}catch(Exception ignored){}
  File tmp=new File(dir,"download.zip"),ts=new File(dir,"download.sig");
  try{
   p.say("Checking signed patches on GitHub…");JSONArray releases=new JSONArray(new String(request("https://api.github.com/repos/"+REPO+"/releases?per_page=30",false,2*1024*1024,null),StandardCharsets.UTF_8));
   String best=idx.getString("version"),tag=null;JSONObject zip=null,sig=null;
   for(int k=0;k<releases.length();k++){JSONObject r=releases.getJSONObject(k);String t=r.optString("tag_name");if(r.optBoolean("draft")||r.optBoolean("prerelease")||!t.matches("tv-patch-v[0-9]{1,6}\\.[0-9]{1,6}\\.[0-9]{1,6}"))continue;String version=t.substring(10);if(PatchEngine.cmp(version,best)<=0)continue;
    JSONObject a=null,b=null;JSONArray as=r.optJSONArray("assets");if(as==null)continue;
    for(int n=0;n<as.length();n++){JSONObject x=as.getJSONObject(n);if(NAME.equals(x.optString("name")))a=x;if((NAME+".sig").equals(x.optString("name")))b=x;}
    if(a!=null&&b!=null){best=version;tag=t;zip=a;sig=b;}
   }
   if(tag!=null){String prefix="https://github.com/"+REPO+"/releases/download/"+tag+"/";
    if(!zip.optString("browser_download_url").equals(prefix+NAME)||!sig.optString("browser_download_url").equals(prefix+NAME+".sig"))throw new IOException("Unexpected patch release URL");
    request(prefix+NAME,true,MAX,tmp);request(prefix+NAME+".sig",true,4096,ts);verify(c,tmp,ts);JSONObject ni=index(tmp);
    if(!best.equals(ni.getString("version")))throw new IOException("Patch version mismatch");
    if(PatchEngine.variant(ni,sourceHash)!=null){if(!tmp.renameTo(cached)||!ts.renameTo(cs))throw new IOException("Cannot save patch pack");current=cached;}
   }
  }catch(Exception e){p.say("Online patch unavailable; checking bundled or cached patches…");}
  finally{tmp.delete();ts.delete();}
  if(current.equals(cached)){try{verify(c,cached,cs);}catch(Exception e){current=bundled;}}
  if(PatchEngine.variant(index(current),sourceHash)==null)throw new IOException("Unsupported installed Stremio build. Wait for a compatible signed patch pack.");
  return current;
 }
}
