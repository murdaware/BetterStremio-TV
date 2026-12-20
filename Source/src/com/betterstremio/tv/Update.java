package com.betterstremio.tv;
import android.content.Context;
import android.util.AtomicFile;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.concurrent.*;
import org.json.*;

public final class Update {
    public static final String BASE="0.5.1";
    static final String REPO="murdaware/BetterStremio-TV", NAME="BetterStremio-TV-Runtime.json";
    private static final int LIMIT=2*1024*1024;
    private static volatile String status="Ready to check for updates";
    private static volatile long lastCheck;
    private static final ExecutorService WORK=Executors.newSingleThreadExecutor();
    private static boolean checking;
    public static String status(){return status;}
    private static AtomicFile cache(Context c){return new AtomicFile(new File(c.getFilesDir(),"betterstremio-tv-runtime.json"));}
    static int cmp(String a,String b) {
        if(!a.matches("[0-9]{1,6}\\.[0-9]{1,6}\\.[0-9]{1,6}")||!b.matches("[0-9]{1,6}\\.[0-9]{1,6}\\.[0-9]{1,6}"))throw new IllegalArgumentException("Invalid version");
        String[] x=a.split("\\."),y=b.split("\\.");for(int i=0;i<3;i++){int c=Integer.compare(Integer.parseInt(x[i]),Integer.parseInt(y[i]));if(c!=0)return c;}return 0;
    }
    private static byte[] read(InputStream stream,int max)throws IOException{
        try(InputStream in=stream; ByteArrayOutputStream out=new ByteArrayOutputStream()){byte[] b=new byte[8192];int n;while((n=in.read(b))!=-1){if(out.size()+n>max)throw new IOException("Too large");out.write(b,0,n);}return out.toByteArray();}
    }
    private static JSONObject parse(byte[] bytes)throws Exception{
        JSONObject o=new JSONObject(new String(bytes,StandardCharsets.UTF_8));String ver=o.getString("version");
        if(o.getInt("bridgeProtocol")!=3||cmp(ver,BASE)<0)throw new IOException("Incompatible runtime");
        String html=o.getString("html");if(html.length()<1000||html.length()>LIMIT||!html.startsWith("<!doctype html>"))throw new IOException("Invalid runtime");
        if(o.getJSONArray("settings").length()>50)throw new IOException("Invalid settings schema");
        return o;
    }
    private static JSONObject cached(Context c){try{return parse(read(cache(c).openRead(),LIMIT));}catch(Exception e){return null;}}
    public static String version(Context c){JSONObject o=cached(c);return o==null?BASE:o.optString("version",BASE);}
    public static String html(Context c)throws Exception {JSONObject o=cached(c);if(o!=null)return o.getString("html");return new String(read(c.getAssets().open("betterstremio-tv/index.html"),LIMIT),StandardCharsets.UTF_8);}
    public static JSONArray schema(Context c)throws Exception {JSONObject o=cached(c);if(o!=null)return o.getJSONArray("settings");return new JSONArray(new String(read(c.getAssets().open("betterstremio-tv/settings.json"),LIMIT),StandardCharsets.UTF_8));}
    static byte[] download(String initial,int max,boolean asset)throws Exception{
        URL url=new URL(initial);
        for(int i=0;i<5;i++){
            String host=url.getHost();boolean allowed=asset?(host.equals("github.com")||host.equals("release-assets.githubusercontent.com")||host.equals("objects.githubusercontent.com")||host.equals("github-releases.githubusercontent.com")):host.equals("api.github.com");
            if(!url.getProtocol().equals("https")||!allowed||url.getUserInfo()!=null||url.getPort()!=-1)throw new IOException("Untrusted release URL");
            HttpURLConnection c=(HttpURLConnection)url.openConnection();
            try{c.setInstanceFollowRedirects(false);c.setConnectTimeout(7000);c.setReadTimeout(12000);c.setRequestProperty("User-Agent","BetterStremio-TV");
                int status=c.getResponseCode();if(status>=300&&status<400&&asset){String location=c.getHeaderField("Location");if(location==null)throw new IOException("Invalid redirect");url=new URL(url,location);continue;}
                if(status!=200)throw new IOException("GitHub HTTP "+status);return read(c.getInputStream(),max);
            }finally{c.disconnect();}
        }throw new IOException("Too many redirects");
    }
    private static String sha(byte[] data)throws Exception{StringBuilder b=new StringBuilder();for(byte x:MessageDigest.getInstance("SHA-256").digest(data))b.append(String.format(java.util.Locale.ROOT,"%02x",x&255));return b.toString();}
    public static synchronized void check(Context context,boolean force){
        Context c=context.getApplicationContext();
        if(checking||(!force&&System.currentTimeMillis()-lastCheck<3600000))return;
        checking=true;lastCheck=System.currentTimeMillis();status="Checking GitHub...";
        WORK.execute(()->{
            try{
                String current=version(c),best=current;JSONObject asset=null;String tag=null;
                JSONArray releases=new JSONArray(new String(download("https://api.github.com/repos/"+REPO+"/releases?per_page=30",LIMIT,false),StandardCharsets.UTF_8));
                for(int i=0;i<releases.length();i++){
                    JSONObject r=releases.getJSONObject(i);String t=r.optString("tag_name");
                    if(r.optBoolean("draft")||r.optBoolean("prerelease")||!t.matches("tv-v[0-9]{1,6}\\.[0-9]{1,6}\\.[0-9]{1,6}"))continue;
                    String v=t.substring(4);if(cmp(v,best)<=0)continue;
                    JSONArray as=r.optJSONArray("assets");if(as==null)continue;
                    for(int j=0;j<as.length();j++){JSONObject a=as.getJSONObject(j);if(a.optString("name").equals(NAME)){best=v;asset=a;tag=t;break;}}
                }
                if(asset==null){status="Runtime "+current+" is up to date (no newer TV release)";return;}
                String expected="https://github.com/"+REPO+"/releases/download/"+tag+"/"+NAME;
                String digest=asset.optString("digest");int size=asset.optInt("size");
                if(!expected.equals(asset.optString("browser_download_url"))||!digest.matches("sha256:[0-9a-fA-F]{64}")||size<=0||size>LIMIT)throw new IOException("Missing verified release digest");
                byte[] body=download(expected,LIMIT,true);if(body.length!=size||!sha(body).equalsIgnoreCase(digest.substring(7)))throw new IOException("SHA-256 or size mismatch");
                JSONObject release=parse(body);if(!release.getString("version").equals(best))throw new IOException("Tag/version mismatch");
                AtomicFile f=cache(c);FileOutputStream out=f.startWrite();try{out.write(body);f.finishWrite(out);}catch(Exception e){f.failWrite(out);throw e;}
                status="Updated to "+best+" · restart Stremio to apply";
            }catch(Exception e){status="Update skipped: "+e.getMessage();}
            finally{synchronized(Update.class){checking=false;}}
        });
    }
}
