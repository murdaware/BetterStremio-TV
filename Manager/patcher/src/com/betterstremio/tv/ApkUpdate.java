package com.betterstremio.tv;

import android.app.*;
import android.content.*;
import android.content.pm.*;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.widget.Toast;
import org.json.*;
import java.io.*;
import java.lang.ref.WeakReference;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.*;

public final class ApkUpdate {
    private static final String TAG="BetterStremioTV", MARKER="assets/betterstremio-tv/apk-release.json";
    private static final Handler MAIN=new Handler(Looper.getMainLooper());
    private static final ExecutorService WORK=Executors.newSingleThreadExecutor();
    private static final AtomicBoolean BUSY=new AtomicBoolean();
    private static WeakReference<Activity> activity=new WeakReference<>(null);
    private static volatile int sessionId=-1;
    private static Intent confirmation;
    private static class Release{
        String version,abi,url,digest;long size;
    }
    private static boolean live(Activity a){return a!=null&&!a.isFinishing()&&!a.isDestroyed();}
    private static void dialog(Activity a,String title,String message){if(live(a))new AlertDialog.Builder(a).setTitle(title).setMessage(message).setPositiveButton("OK",null).show();}
    private static String read(InputStream input,int limit)throws IOException{
        try(InputStream in=input;ByteArrayOutputStream out=new ByteArrayOutputStream()){
            byte[] b=new byte[4096];int n;while((n=in.read(b))!=-1){if(out.size()+n>limit)throw new IOException("Metadata too large");out.write(b,0,n);}
            return new String(out.toByteArray(),StandardCharsets.UTF_8);
        }
    }
    private static JSONObject installed(Context c)throws Exception{return new JSONObject(read(c.getAssets().open("betterstremio-tv/apk-release.json"),4096));}
    private static Release lookup(Context c)throws Exception{
        JSONObject installed=installed(c);String current=installed.getString("version"),abi=installed.getString("abi");
        if(!ApkReleasePolicy.version(current))throw new IOException("Invalid installed version");
        ApkReleasePolicy.asset(current,abi);
        JSONArray releases=new JSONArray(new String(Update.download("https://api.github.com/repos/"+Update.REPO+"/releases?per_page=30",2*1024*1024,false),StandardCharsets.UTF_8));
        Release best=null;
        for(int i=0;i<releases.length();i++){
            JSONObject r=releases.getJSONObject(i);String tag=r.optString("tag_name");
            if(r.optBoolean("draft")||r.optBoolean("prerelease")||!tag.startsWith("tv-v"))continue;
            String v=tag.substring(4);if(!ApkReleasePolicy.version(v)||ApkReleasePolicy.compare(v,current)<=0||best!=null&&ApkReleasePolicy.compare(v,best.version)<=0)continue;
            String name=ApkReleasePolicy.asset(v,abi);JSONArray assets=r.optJSONArray("assets");if(assets==null)continue;
            for(int j=0;j<assets.length();j++){
                JSONObject x=assets.getJSONObject(j);if(!name.equals(x.optString("name")))continue;
                Release next=new Release();next.version=v;next.abi=abi;next.url=x.optString("browser_download_url");next.digest=x.optString("digest");next.size=x.optLong("size",-1);
                best=next;break;
            }
        }
        if(best!=null)ApkReleasePolicy.validate(Update.REPO,best.version,best.abi,best.url,best.digest,best.size);
        return best;
    }
    public static void check(Activity a){
        if(!live(a))return;activity=new WeakReference<>(a);
        if(confirmation!=null){launchConfirmation(a);return;}
        if(sessionId>=0){dialog(a,"APK update","An installation request is already pending. Finish or cancel the system installer.");return;}
        if(!BUSY.compareAndSet(false,true)){Toast.makeText(a,"An APK update is already running",Toast.LENGTH_SHORT).show();return;}
        Context c=a.getApplicationContext();ProgressDialog p=new ProgressDialog(a);p.setTitle("BetterStremio APK");p.setMessage("Checking GitHub…");p.setCancelable(false);p.show();
        WORK.execute(()->{try{
            Release r=lookup(c);
            MAIN.post(()->{if(live(a))p.dismiss();BUSY.set(false);if(!live(a))return;
                if(r==null){dialog(a,"APK update","Your installed APK is up to date (no newer matching TV APK release).");return;}
                new AlertDialog.Builder(a).setTitle("BetterStremio TV "+r.version+" available")
                    .setMessage(r.abi+" · "+String.format(Locale.ROOT,"%.1f MiB",r.size/1048576.0)+"\n\nDownload and install the update? Android will ask you to confirm. Your existing app data is retained if the update succeeds.")
                    .setNegativeButton("Cancel",null).setPositiveButton("Download & install",(d,w)->begin(a,r)).show();
            });
        }catch(Exception e){MAIN.post(()->{if(live(a))p.dismiss();BUSY.set(false);dialog(a,"APK update","Check failed: "+e.getMessage());});}});
    }
    private static boolean permission(Activity a){
        if(Build.VERSION.SDK_INT<26)return true;
        try{if(a.getPackageManager().canRequestPackageInstalls())return true;}catch(Exception ignored){}
        new AlertDialog.Builder(a).setTitle("Allow app updates").setMessage("Enable Install unknown apps for Stremio / BetterStremio, then return to this screen and check for APK updates again.")
            .setNegativeButton("Cancel",null).setPositiveButton("Open settings",(d,w)->{
                try{a.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,Uri.parse("package:"+a.getPackageName())));}
                catch(Exception e){dialog(a,"Fire TV settings","Open Settings → My Fire TV → Developer Options → Install unknown apps and allow Stremio / BetterStremio, if available.");}
            }).show();
        return false;
    }
    private static String hex(byte[] data){StringBuilder b=new StringBuilder();for(byte x:data)b.append(String.format(Locale.ROOT,"%02x",x&255));return b.toString();}
    private static void download(Release r,File file,AtomicBoolean cancel,ProgressDialog p)throws Exception{
        URL url=new URL(r.url);
        for(int i=0;i<5;i++){
            if(!"https".equals(url.getProtocol())||!ApkReleasePolicy.assetHost(url.getHost())||url.getUserInfo()!=null||url.getPort()!=-1)throw new IOException("Untrusted APK redirect");
            HttpURLConnection c=(HttpURLConnection)url.openConnection();
            try{
                c.setInstanceFollowRedirects(false);c.setConnectTimeout(10000);c.setReadTimeout(20000);c.setRequestProperty("User-Agent","BetterStremio-TV");
                int status=c.getResponseCode();if(status>=300&&status<400){String to=c.getHeaderField("Location");if(to==null)throw new IOException("Missing redirect");url=new URL(url,to);continue;}
                if(status!=200)throw new IOException("GitHub HTTP "+status);
                long length=c.getContentLengthLong();if(length>=0&&length!=r.size)throw new IOException("APK length mismatch");
                MessageDigest digest=MessageDigest.getInstance("SHA-256");long total=0;int last=-1;
                try(InputStream in=c.getInputStream();FileOutputStream out=new FileOutputStream(file)){
                    byte[] buf=new byte[64*1024];int n;
                    while((n=in.read(buf))!=-1){
                        if(cancel.get())throw new InterruptedIOException("Cancelled");
                        total+=n;if(total>r.size||total>ApkReleasePolicy.MAX_APK)throw new IOException("APK exceeds expected size");
                        digest.update(buf,0,n);out.write(buf,0,n);int progress=(int)(total*100/r.size);
                        if(progress!=last){last=progress;MAIN.post(()->{if(p.isShowing())p.setProgress(progress);});}
                    }
                    out.getFD().sync();
                }
                if(total!=r.size||!hex(digest.digest()).equalsIgnoreCase(r.digest.substring(7)))throw new IOException("APK SHA-256 or size mismatch");
                return;
            }finally{c.disconnect();}
        }throw new IOException("Too many redirects");
    }
    // Some Android/Fire OS builds only populate archive certificates when the old
    // GET_SIGNATURES bit is present, even on API levels with SigningInfo.
    private static Set<String> signatures(PackageInfo info)throws Exception{
        Set<String> result=new HashSet<>();
        if(info==null)return result;
        Signature[] sigs=null;
        if(Build.VERSION.SDK_INT>=28){
            try{if(info.signingInfo!=null)sigs=info.signingInfo.getApkContentsSigners();}
            catch(RuntimeException ignored){/* OEM API compatibility */}
        }
        if(sigs==null||sigs.length==0)sigs=info.signatures;
        if(sigs!=null)for(Signature sig:sigs){
            if(sig==null){result.clear();return result;}
            result.add(hex(MessageDigest.getInstance("SHA-256").digest(sig.toByteArray())));
        }
        return result;
    }
    private static PackageInfo queryPackage(PackageManager pm,String pkg,File archive,int flags)throws Exception{
        return archive==null?pm.getPackageInfo(pkg,flags):pm.getPackageArchiveInfo(archive.getAbsolutePath(),flags);
    }
    private static PackageInfo packageInfo(PackageManager pm,String pkg,File archive)throws Exception{
        int flags=PackageManager.GET_SIGNATURES;
        if(Build.VERSION.SDK_INT>=28)flags|=PackageManager.GET_SIGNING_CERTIFICATES;
        PackageInfo metadata=null;
        // Combined modern + legacy, legacy alone, then metadata-only if a vendor's
        // archive parser cannot expose signing data at all.
        for(int request:new int[]{flags,PackageManager.GET_SIGNATURES,0}){
            PackageInfo info;
            try{info=queryPackage(pm,pkg,archive,request);}catch(RuntimeException ignored){continue;}
            if(info==null)continue;
            if(metadata==null)metadata=info;
            if(!signatures(info).isEmpty())return info;
        }
        return metadata;
    }
    private static long versionCode(PackageInfo p){return Build.VERSION.SDK_INT>=28?p.getLongVersionCode():p.versionCode;}
    // Return false only when the vendor API withholds signer information.
    // Android's PackageInstaller remains the authoritative signature verifier:
    // a mismatching or invalid signer cannot replace the installed package.
    static boolean verify(Context c,File file,Release r)throws Exception{
        PackageManager pm=c.getPackageManager();
        PackageInfo old=packageInfo(pm,c.getPackageName(),null),candidate=packageInfo(pm,c.getPackageName(),file);
        if(old==null||!c.getPackageName().equals(old.packageName))throw new IOException("Installed package metadata unavailable");
        if(candidate==null||!c.getPackageName().equals(candidate.packageName))throw new IOException("APK package name does not match");
        if(versionCode(candidate)<versionCode(old))throw new IOException("APK downgrade blocked");
        Set<String> existing=signatures(old),incoming=signatures(candidate);
        boolean locallyVerified=!existing.isEmpty()&&!incoming.isEmpty();
        if(locallyVerified&&!existing.equals(incoming))throw new IOException("APK signing certificate does not match the installed app");
        if(!locallyVerified)android.util.Log.w(TAG,"PackageManager did not expose all signer information; Android PackageInstaller must verify the update.");
        try(ZipFile z=new ZipFile(file)){
            ZipEntry entry=z.getEntry(MARKER);if(entry==null)throw new IOException("APK version marker is missing");
            JSONObject marker=new JSONObject(read(z.getInputStream(entry),4096));
            if(!r.version.equals(marker.getString("version"))||!r.abi.equals(marker.getString("abi"))||ApkReleasePolicy.compare(r.version,installed(c).getString("version"))<=0)throw new IOException("APK version or architecture mismatch");
            String expected=r.abi.equals("ARM64")?"arm64-v8a":"armeabi-v7a";boolean has=false;
            for(Enumeration<? extends ZipEntry> it=z.entries();it.hasMoreElements();){String n=it.nextElement().getName();if(n.startsWith("lib/")&&n.endsWith(".so")){if(!n.startsWith("lib/"+expected+"/"))throw new IOException("APK contains wrong native architecture");has=true;}}
            if(!has||!Arrays.asList(Build.SUPPORTED_ABIS).contains(expected))throw new IOException("APK architecture not supported by device");
        }
        return locallyVerified;
    }
    private static void begin(Activity a,Release r){
        if(!live(a)||!permission(a)||!BUSY.compareAndSet(false,true))return;
        Context c=a.getApplicationContext();AtomicBoolean cancel=new AtomicBoolean();ProgressDialog p=new ProgressDialog(a);
        p.setTitle("Downloading BetterStremio "+r.version);p.setMessage("Verifying and preparing installation…");p.setProgressStyle(ProgressDialog.STYLE_HORIZONTAL);p.setMax(100);p.setCancelable(false);
        p.setButton(DialogInterface.BUTTON_NEGATIVE,"Cancel",(d,w)->cancel.set(true));p.show();
        WORK.execute(()->{File f=new File(c.getCacheDir(),"betterstremio-update.apk");int id=-1;boolean committed=false;
            try{
                if(c.getCacheDir().getUsableSpace()<r.size*2+16*1024*1024)throw new IOException("Not enough free storage for APK update");
                download(r,f,cancel,p);if(cancel.get())throw new InterruptedIOException("Cancelled");
                boolean signerPrechecked=verify(c,f,r);
                if(!signerPrechecked)MAIN.post(()->{if(p.isShowing())p.setMessage("Fire OS did not expose signing information. Android will verify the APK in its installer.");});
                PackageInstaller installer=c.getPackageManager().getPackageInstaller();
                PackageInstaller.SessionParams params=new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
                params.setAppPackageName(c.getPackageName());params.setSize(r.size);
                if(Build.VERSION.SDK_INT>=31)params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED);
                id=installer.createSession(params);
                try(PackageInstaller.Session session=installer.openSession(id)){
                    try(InputStream in=new FileInputStream(f);OutputStream out=session.openWrite("base.apk",0,r.size)){
                        byte[] b=new byte[64*1024];int n;while((n=in.read(b))!=-1){if(cancel.get())throw new InterruptedIOException("Cancelled");out.write(b,0,n);}session.fsync(out);
                    }
                    if(cancel.get())throw new InterruptedIOException("Cancelled");
                    Intent callback=new Intent(c,ApkInstallReceiver.class).setAction("com.betterstremio.tv.APK_INSTALL_RESULT");
                    int flags=PendingIntent.FLAG_UPDATE_CURRENT;if(Build.VERSION.SDK_INT>=31)flags|=PendingIntent.FLAG_MUTABLE;
                    PendingIntent pending=PendingIntent.getBroadcast(c,id,callback,flags);
                    sessionId=id;session.commit(pending.getIntentSender());committed=true;
                }
                MAIN.post(()->{if(live(a))p.dismiss();Toast.makeText(c,"Confirm the update in Android's installer",Toast.LENGTH_LONG).show();});
            }catch(Exception e){
                sessionId=-1;MAIN.post(()->{if(live(a))p.dismiss();if(!cancel.get())dialog(a,"APK update","Installation could not start: "+e.getMessage());});
            }finally{
                if(id>=0&&!committed)try{c.getPackageManager().getPackageInstaller().abandonSession(id);}catch(Exception ignored){}
                f.delete();BUSY.set(false);
            }
        });
    }
    private static void launchConfirmation(Activity a){
        Intent i=confirmation;if(i==null||!live(a))return;
        try{a.startActivity(i);confirmation=null;}
        catch(Exception e){dialog(a,"APK update","Could not open the system installer. Return to BetterStremio and try Check again.");}
    }
    static void result(Context c,Intent i){
        if(i==null||!"com.betterstremio.tv.APK_INSTALL_RESULT".equals(i.getAction()))return;
        int id=i.getIntExtra(PackageInstaller.EXTRA_SESSION_ID,-1);
        if(id<0||id!=sessionId)return;
        int status=i.getIntExtra(PackageInstaller.EXTRA_STATUS,PackageInstaller.STATUS_FAILURE);
        if(status==PackageInstaller.STATUS_PENDING_USER_ACTION){
            confirmation=i.getParcelableExtra(Intent.EXTRA_INTENT);
            Activity a=activity.get();if(live(a))launchConfirmation(a);
            else Toast.makeText(c,"Return to BetterStremio settings to confirm the APK update",Toast.LENGTH_LONG).show();
        }else{
            sessionId=-1;confirmation=null;
            if(status==PackageInstaller.STATUS_SUCCESS)Toast.makeText(c,"BetterStremio installed. Reopen Stremio.",Toast.LENGTH_LONG).show();
            else{
                String msg=i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);if(msg==null)msg="Cancelled or rejected by Android.";
                Activity a=activity.get();if(live(a))dialog(a,"APK update",msg.substring(0,Math.min(msg.length(),240)));
            }
        }
    }
}
