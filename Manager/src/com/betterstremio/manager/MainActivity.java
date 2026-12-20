package com.betterstremio.manager;
import android.app.*;import android.content.*;import android.content.pm.*;import android.graphics.Color;import android.graphics.Typeface;import android.net.Uri;import android.os.*;import android.provider.Settings;import android.view.*;import android.widget.*;import android.graphics.drawable.GradientDrawable;
import java.io.*;import java.util.zip.*;import java.util.concurrent.*;import org.json.*;

public final class MainActivity extends Activity {
 static final ExecutorService WORK=Executors.newSingleThreadExecutor();static volatile boolean busy;static MainActivity visible;static Intent pending;
 private ProgressBar progress; private static volatile int stage; private TextView vanilla,clone,status;private Button update,launch;
 private int dp(int n){return (int)(n*getResources().getDisplayMetrics().density+.5f);}
 private TextView text(String text,int size,int color){TextView t=new TextView(this);t.setText(text);t.setTextSize(size);t.setTextColor(color);return t;}
 private void say(String s){runOnUiThread(()->{if(!isFinishing()){status.setText(s); if(s.startsWith("Reading"))stage=5; else if(s.startsWith("Checking signed")||s.startsWith("Online patch"))stage=20; else if(s.startsWith("Building")||s.startsWith("Patching")||s.startsWith("Checking the official"))stage=45; else if(s.startsWith("Signing"))stage=75; else if(s.startsWith("Approve")||s.startsWith("Reopen"))stage=95; else if(s.contains("successfully")||s.contains("already up to date"))stage=100; progress.setProgress(stage); progress.setVisibility(busy||stage==100?View.VISIBLE:View.GONE);}}); }
 private Button button(String text,View.OnClickListener click){Button b=new Button(this);b.setAllCaps(false);b.setText(text);b.setTextSize(18);b.setFocusable(true);b.setOnClickListener(click);return b;}
 private void space(LinearLayout l,int h){View v=new View(this);l.addView(v,new LinearLayout.LayoutParams(1,dp(h)));}
 private void row(LinearLayout l,View v){l.addView(v,new LinearLayout.LayoutParams(-1,-2));}
 @Override public void onCreate(Bundle state){super.onCreate(state);
  ScrollView sc=new ScrollView(this);sc.setFillViewport(true);sc.setBackgroundColor(0xff161425);LinearLayout layout=new LinearLayout(this);layout.setOrientation(1);layout.setPadding(dp(36),dp(26),dp(36),dp(26));sc.addView(layout);
  TextView title=text("BetterStremio Manager",32,Color.WHITE);title.setTypeface(null,Typeface.BOLD);row(layout,title);
  row(layout,text("TV patch manager",16,0xffafa4d5));space(layout,24);
  vanilla=text("",20,Color.WHITE);row(layout,vanilla);space(layout,10);clone=text("",20,Color.WHITE);row(layout,clone);
  space(layout,24);update=button("Build / Update BetterStremio",v->begin());row(layout,update);
  launch=button("Open BetterStremio",v->open(PatchEngine.CLONE));row(layout,launch);
  row(layout,button("Open official Stremio",v->open(PatchEngine.VANILLA)));
  space(layout,16);status=text("Checking installed apps…",16,0xffd1c8ee);row(layout,status); progress=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);progress.setMax(100);progress.setProgress(stage);progress.setVisibility(busy?View.VISIBLE:View.GONE);row(layout,progress);
  space(layout,12);row(layout,text("Official Stremio is never overwritten. Both apps can be installed; use one player at a time. Keep this manager installed to preserve your device signing key.",14,0xffa9a2b9));
  setContentView(sc);update.requestFocus();
 }
 private PackageInfo installed(String packageName){try{return getPackageManager().getPackageInfo(packageName,0);}catch(Exception e){return null;}}
 private JSONObject marker(PackageInfo info){if(info==null)return null;try(ZipFile z=new ZipFile(info.applicationInfo.sourceDir)){return new JSONObject(new String(PatchEngine.entry(z,PatchEngine.MARKER,4096),java.nio.charset.StandardCharsets.UTF_8));}catch(Exception e){return null;}}
 private void refresh(){
  PackageInfo v=installed(PatchEngine.VANILLA),b=installed(PatchEngine.CLONE);JSONObject m=marker(b);
  vanilla.setText(v==null?"Official Stremio: not installed":"Official Stremio: "+v.versionName);
  clone.setText(b==null?"BetterStremio: not installed":"BetterStremio: "+b.versionName+(m!=null?" · patches "+m.optString("patchVersion"):""));
  update.setEnabled(!busy&&v!=null);launch.setEnabled(b!=null);
  if(!busy){String message=v==null?"Install official Stremio Android TV first.":b!=null&&v.versionCode!=b.versionCode?"Official Stremio has changed. Select Build / Update to check compatible patches.":"Ready. Check and apply compatible patches.";status.setText(v!=null&&b!=null&&v.versionCode!=b.versionCode?message:getPreferences(0).getString("result",message));}
 }
 @Override public void onResume(){super.onResume();visible=this;refresh();if(pending!=null){Intent i=pending;pending=null;try{startActivity(i);}catch(Exception e){say("Could not open installation confirmation. Try again.");}}}
 @Override protected void onPause(){super.onPause();if(visible==this)visible=null;}
 private void open(String pkg){Intent i=getPackageManager().getLeanbackLaunchIntentForPackage(pkg);if(i==null)i=getPackageManager().getLaunchIntentForPackage(pkg);if(i!=null)startActivity(i);else say("App not installed.");}
 private boolean permission(){if(Build.VERSION.SDK_INT<26||getPackageManager().canRequestPackageInstalls())return true;new AlertDialog.Builder(this).setTitle("Allow app installation").setMessage("Allow this manager to install unknown apps, then return and select Build / Update.")
  .setNegativeButton("Cancel",null).setPositiveButton("Settings",(d,w)->{try{startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,Uri.parse("package:"+getPackageName())));}catch(Exception e){say("Enable Install unknown apps for BetterStremio Manager in TV settings.");}}).show();return false;}
 private void begin(){
  if(busy||!permission())return;PackageInfo v=installed(PatchEngine.VANILLA);if(v==null){say("Install official Stremio first.");return;}
  if(v.applicationInfo.splitSourceDirs!=null&&v.applicationInfo.splitSourceDirs.length>0){say("Split APK installations are not supported yet. Use the official standalone TV APK.");return;}
  File source=new File(v.applicationInfo.sourceDir);boolean exists=installed(PatchEngine.CLONE)!=null;JSONObject oldMarker=marker(installed(PatchEngine.CLONE));busy=true;update.setEnabled(false);getPreferences(0).edit().remove("result").apply();say("Reading the installed official APK…");
  WORK.execute(()->{File work=new File(getCacheDir(),"build");work.mkdirs();File unsigned=new File(work,"unsigned.apk"),signed=new File(work,"signed.apk");int sessionId=-1;boolean committed=false;
   try{
    if(work.getUsableSpace()<source.length()*3+60L*1024*1024)throw new IOException("Not enough free space. Free at least 400 MB and try again.");
    String hash=PatchEngine.sha(source);File pack=PackStore.select(this,hash,this::say);JSONObject idx=PackStore.index(pack);
    if(oldMarker!=null&&hash.equals(oldMarker.optString("sourceSha256"))&&PatchEngine.cmp(oldMarker.optString("patchVersion","0.0.0"),idx.getString("version"))>=0){say("BetterStremio is already up to date.");return;}
    say("Building BetterStremio from official Stremio…");PatchEngine.build(source,pack,unsigned,this::say);
    say("Signing and verifying on this device…");DeviceSigner.sign(unsigned,signed,exists);
    PackageInfo pi=getPackageManager().getPackageArchiveInfo(signed.getAbsolutePath(),0);if(pi==null||!PatchEngine.CLONE.equals(pi.packageName))throw new IOException("Patched APK has an unexpected package ID");
    if(exists){PackageInfo old=installed(PatchEngine.CLONE);long oldV=Build.VERSION.SDK_INT>=28?old.getLongVersionCode():old.versionCode;long newV=Build.VERSION.SDK_INT>=28?pi.getLongVersionCode():pi.versionCode;if(newV<oldV)throw new IOException("Clone downgrade blocked");}
    PackageInstaller installer=getPackageManager().getPackageInstaller();PackageInstaller.SessionParams params=new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);params.setAppPackageName(PatchEngine.CLONE);params.setSize(signed.length());
    if(Build.VERSION.SDK_INT>=31)params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED);
    sessionId=installer.createSession(params);
    try(PackageInstaller.Session session=installer.openSession(sessionId)){
     try(InputStream in=new FileInputStream(signed);OutputStream out=session.openWrite("base.apk",0,signed.length())){byte[] b=new byte[65536];int n;while((n=in.read(b))!=-1)out.write(b,0,n);session.fsync(out);}
     Intent i=new Intent(this,InstallReceiver.class).setAction("com.betterstremio.manager.INSTALL");int flags=PendingIntent.FLAG_UPDATE_CURRENT;if(Build.VERSION.SDK_INT>=31)flags|=PendingIntent.FLAG_MUTABLE;
     session.commit(PendingIntent.getBroadcast(this,sessionId,i,flags).getIntentSender());committed=true;
    }say("Approve the installation in Android's installer.");
   }catch(Exception e){say("Could not build/install: "+e.getMessage());android.util.Log.e("BetterStremioManager","Build failed",e);}
   finally{if(sessionId>=0&&!committed)try{getPackageManager().getPackageInstaller().abandonSession(sessionId);}catch(Exception ignored){}unsigned.delete();signed.delete();if(!committed){busy=false;runOnUiThread(()->{update.setEnabled(installed(PatchEngine.VANILLA)!=null);if(stage!=100)progress.setVisibility(View.GONE);});}}
  });
 }
 static void result(Context c,Intent i){
  int code=i.getIntExtra(PackageInstaller.EXTRA_STATUS,PackageInstaller.STATUS_FAILURE);
  if(code==PackageInstaller.STATUS_PENDING_USER_ACTION){Intent confirm=i.getParcelableExtra(Intent.EXTRA_INTENT);if(confirm==null){busy=false;return;}MainActivity a=visible;if(a!=null){try{a.startActivity(confirm);}catch(Exception e){pending=confirm;a.say("Reopen manager to approve install.");}}else{pending=confirm;confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);try{c.startActivity(confirm);}catch(Exception ignored){}}return;}
  busy=false;pending=null;String msg=code==PackageInstaller.STATUS_SUCCESS?"BetterStremio installed successfully. Open it to enable plugins.":"Installation cancelled or rejected: "+i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
  c.getSharedPreferences("MainActivity",MODE_PRIVATE).edit().putString("result",msg).apply();MainActivity a=visible;if(a!=null){a.refresh();a.say(msg);}else Toast.makeText(c,msg,Toast.LENGTH_LONG).show();
 }
}
