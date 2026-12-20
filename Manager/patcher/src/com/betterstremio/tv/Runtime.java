package com.betterstremio.tv;

import android.content.Context;
import android.content.ContextWrapper;
import android.app.Activity;
import android.os.Bundle;
import android.os.SystemClock;
import android.graphics.Color;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.*;
import android.webkit.*;
import android.widget.*;
import org.json.*;
import java.io.*;
import java.lang.ref.WeakReference;
import java.lang.reflect.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.*;

public final class Runtime {
    private static final String TAG="BetterStremioTV";
    private static final Handler MAIN=new Handler(Looper.getMainLooper());
    private static volatile WeakReference<Object> manager=new WeakReference<>(null);
    public static void track(Object m){manager=new WeakReference<>(m);}
    public static void release(Object m){if(manager.get()==m)manager=new WeakReference<>(null);}
    private static Object call(Object o,String method) throws Exception {
        if(o==null)return null;
        Method m=o.getClass().getMethod(method);m.setAccessible(true);return m.invoke(o);
    }
    private static Object field(Object o,String name)throws Exception{
        Field f=o.getClass().getDeclaredField(name);f.setAccessible(true);return f.get(o);
    }
    private static Object state(Object o)throws Exception{return call(call(o,"getState"),"getValue");}
    private static double num(Object v){return v instanceof Number?((Number)v).doubleValue():Double.NaN;}
    private static boolean validId(String v){return v!=null&&v.matches("[A-Za-z0-9_.:-]{1,200}");}
    private static JSONObject snapshot(){
        try {
            Object m=manager.get(), p=call(m,"getPlayer");
            if(p==null)return null;
            Object playback=state(m), metadata=state(field(m,"playerViewModel"));
            Object meta=call(metadata,"getMetaItem"),video=call(metadata,"getCurrentVideo");
            String id=(String)call(meta,"getId"),type=(String)call(meta,"getType");
            if(!validId(id)||type==null||!type.matches("movie|series|anime|tv"))return null;
            String vid="movie".equals(type)?null:(String)call(video,"getId");
            if(!"movie".equals(type)&&!validId(vid))return null;
            double duration=num(call(p,"getDuration"))/1000d,time=num(call(p,"getTime"))/1000d;
            if(!Double.isFinite(duration)||duration<=0||!Double.isFinite(time)||time<0)return null;
            JSONObject j=new JSONObject();
            j.put("titleKey",type+":"+id);j.put("episodeKey","movie".equals(type)?type+":"+id:type+":"+id+":"+vid);
            j.put("type",type);j.put("backend","native-tv");j.put("duration",duration);j.put("time",Math.min(time,duration));
            j.put("paused",call(playback,"getPaused"));j.put("buffering",call(playback,"getBuffering"));
            double rate=num(call(p,"getPlaybackRate"));j.put("rate",Double.isFinite(rate)&&rate>0?rate:1);
            Object intro=call(metadata,"getIntroSkipSegment"),outro=call(metadata,"getOutroSkipSegment");
            if(intro!=null){double from=num(call(intro,"getFrom"))/1000,to=num(call(intro,"getTo"))/1000;if(from>=0&&to>from&&to<duration)j.put("intro",new JSONObject().put("from",from).put("to",to));}
            if(outro!=null){double from=num(call(outro,"getFrom"))/1000;if(from>0&&from<duration)j.put("outro",from);}
            return j;
        }catch(Throwable e){return null;}
    }
    private static String read(InputStream in,int limit)throws IOException{
        try(InputStream stream=in;ByteArrayOutputStream out=new ByteArrayOutputStream()){
            byte[] b=new byte[8192];int n;while((n=stream.read(b))!=-1){if(out.size()+n>limit)throw new IOException("Response too large");out.write(b,0,n);}return new String(out.toByteArray(),StandardCharsets.UTF_8);
        }
    }
    private static WeakReference<Bridge> playerBridge=new WeakReference<>(null);
    private static WeakReference<Activity> owner=new WeakReference<>(null);
    private static WeakReference<View> playerView=new WeakReference<>(null);
    private static volatile boolean playerVisible;
    private static final MenuGesture gesture=new MenuGesture();
    private static boolean replaying;
    private static final Runnable gestureTimer=()->{
        Activity a=owner.get();
        if(a==null||a.isDestroyed()||!a.hasWindowFocus()){gesture.reset();return;}
        perform(a,gesture.timer(SystemClock.uptimeMillis()));
    };
    static Activity activity(Context c){
        while(c instanceof ContextWrapper && !(c instanceof Activity)){Context next=((ContextWrapper)c).getBaseContext();if(next==c)break;c=next;}
        return c instanceof Activity?(Activity)c:null;
    }
    private static Object nav(Activity a)throws Exception{
        int id=Class.forName("com.stremio.tv.R$id").getField("nav_host_fragment").getInt(null);
        return Class.forName("androidx.navigation.ActivityKt").getMethod("findNavController",Activity.class,int.class).invoke(null,a,id);
    }
    private static int destination(String name)throws Exception{return Class.forName("com.stremio.tv.R$id").getField(name).getInt(null);}
    private static boolean playing(Activity a){
        try{return ((Number)call(call(nav(a),"getCurrentDestination"),"getId")).intValue()==destination("player");}
        catch(Exception e){return playerVisible;}
    }
    private static void settings(Activity a){
        try{
            Bridge b=playerBridge.get();if(b!=null)b.closeNow();
            Object n=nav(a);int id=destination("settings");Bundle args=new Bundle();args.putString("tab","betterstremio");
            Object current=call(n,"getCurrentDestination");
            if(current!=null&&((Number)call(current,"getId")).intValue()==id){
                Object entry=call(n,"getCurrentBackStackEntry");Object bundle=call(entry,"getArguments");
                if(bundle instanceof Bundle && "betterstremio".equals(((Bundle)bundle).getString("tab")))return;
            }
            Class<?> options=Class.forName("androidx.navigation.NavOptions");
            n.getClass().getMethod("navigate",int.class,Bundle.class,options).invoke(n,id,args,null);
        }catch(Throwable e){Log.e(TAG,"Settings shortcut",e);Toast.makeText(a,"Open Settings → BetterStremio",Toast.LENGTH_SHORT).show();}
    }
    private static void perform(Activity a,int action){
        if(action==MenuGesture.NONE)return;
        if(action==MenuGesture.SINGLE){
            long now=SystemClock.uptimeMillis();replaying=true;
            try{a.dispatchKeyEvent(new KeyEvent(now,now,KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_MENU,0));a.dispatchKeyEvent(new KeyEvent(now,now,KeyEvent.ACTION_UP,KeyEvent.KEYCODE_MENU,0));}finally{replaying=false;}
        }else if(action==MenuGesture.HOLD){
            if(playing(a)){Bridge b=ensure(a);if(b!=null)b.openActions();}else settings(a);
        }else if(action==MenuGesture.DOUBLE){Bridge b=ensure(a);if(b!=null)b.toggleChat();}
    }
    public static boolean dispatch(Activity a,KeyEvent event){
        if(replaying)return false;
        try{
            if(owner.get()!=a){gesture.reset();MAIN.removeCallbacks(gestureTimer);owner=new WeakReference<>(a);}
            if(event.getKeyCode()==KeyEvent.KEYCODE_MENU){
                if(event.isCanceled()){gesture.reset();MAIN.removeCallbacks(gestureTimer);return true;}
                long now=SystemClock.uptimeMillis();
                if(event.getAction()==KeyEvent.ACTION_DOWN&&event.getRepeatCount()==0){
                    MAIN.removeCallbacks(gestureTimer);perform(a,gesture.down(now));MAIN.postDelayed(gestureTimer,MenuGesture.HOLD_MS);
                }else if(event.getAction()==KeyEvent.ACTION_UP){
                    MAIN.removeCallbacks(gestureTimer);perform(a,gesture.up(now));MAIN.postDelayed(gestureTimer,MenuGesture.DOUBLE_MS);
                }
                return true;
            }
            Bridge b=playerBridge.get();return b!=null&&b.web.remote(event);
        }catch(Throwable e){Log.e(TAG,"Remote shortcut",e);return false;}
    }
    public static void destroy(Activity a){
        if(owner.get()!=a)return;
        gesture.reset();MAIN.removeCallbacks(gestureTimer);
        Bridge b=playerBridge.get();if(b!=null){b.active=false;MAIN.removeCallbacks(b.tick);if(b.web.getParent() instanceof ViewGroup)((ViewGroup)b.web.getParent()).removeView(b.web);}
        playerBridge=new WeakReference<>(null);owner=new WeakReference<>(null);playerView=new WeakReference<>(null);playerVisible=false;
    }
    private static Bridge ensure(Activity a){
        try{
            Bridge existing=playerBridge.get();if(existing!=null&&existing.active&&existing.web.getContext()==a)return existing;
            ViewGroup content=a.findViewById(android.R.id.content);if(content==null)return null;
            owner=new WeakReference<>(a);NativeSettings.init(content);
            RemoteView web=makeWeb(a,false);Bridge b=web.bridge;b.original=content;
            web.setFocusable(false);web.setFocusableInTouchMode(false);web.setElevation(1000f);
            content.addView(web,new ViewGroup.LayoutParams(-1,-1));
            playerBridge=new WeakReference<>(b);return b;
        }catch(Throwable e){Log.e(TAG,"Global overlay initialization",e);return null;}
    }
    public static void openActions(){MAIN.post(()->{Activity a=owner.get();if(a!=null){Bridge b=ensure(a);if(b!=null)b.openActions();}});}
    private static RemoteView makeWeb(Context ctx,boolean settings)throws Exception{
        RemoteView web=new RemoteView(ctx);
        web.setBackgroundColor(settings?0xff1c1829:Color.TRANSPARENT);
        web.getSettings().setJavaScriptEnabled(true);web.getSettings().setDomStorageEnabled(true);
        web.getSettings().setAllowFileAccess(false);web.getSettings().setAllowContentAccess(false);
        web.getSettings().setJavaScriptCanOpenWindowsAutomatically(false);web.getSettings().setSupportMultipleWindows(false);
        web.getSettings().setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        Bridge bridge=new Bridge(web,settings);web.bridge=bridge;
        web.addJavascriptInterface(bridge,"BSNative");
        web.setWebViewClient(new WebViewClient(){
            @Override public boolean shouldOverrideUrlLoading(WebView w,WebResourceRequest r){return true;}
            @Override public boolean shouldOverrideUrlLoading(WebView w,String url){return true;}
            @Override public void onPageFinished(WebView w,String url){if(settings&&bridge.active){web.requestFocus();web.evaluateJavascript("window.BSTVOpen&&window.BSTVOpen()",null);}}
        });
        web.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener(){
            public void onViewAttachedToWindow(View v){bridge.active=true;if(!settings)bridge.tick.run();}
            public void onViewDetachedFromWindow(View v){bridge.active=false;MAIN.removeCallbacks(bridge.tick);web.removeJavascriptInterface("BSNative");web.destroy();}
        });
        web.loadDataWithBaseURL("https://betterstremio.invalid/",Update.html(ctx),"text/html","UTF-8",null);
        return web;
    }
    public static View attach(View original){
        if(original==null)return null;
        original.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener(){
            public void onViewAttachedToWindow(View v){
                playerView=new WeakReference<>(v);playerVisible=true;
                Activity a=activity(v.getContext());if(a!=null)v.post(()->{if(v.isAttachedToWindow()){Bridge b=ensure(a);if(b!=null)b.syncPrefs();}});
            }
            public void onViewDetachedFromWindow(View v){
                if(playerView.get()!=v)return;playerVisible=false;playerView=new WeakReference<>(null);
                Bridge b=playerBridge.get();if(b!=null){b.data="null";b.closeNow();}
            }
        });
        return original;
    }
    private static final class RemoteView extends WebView{
        Bridge bridge;
        RemoteView(Context ctx){super(ctx);}
        @Override public boolean dispatchTouchEvent(android.view.MotionEvent e){return bridge!=null&&bridge.interactive&&super.dispatchTouchEvent(e);}
        boolean remote(KeyEvent e){
            if(bridge==null||!bridge.active||(!bridge.settings&&!bridge.interactive))return false;
            int code=e.getKeyCode();String key;
            switch(code){case KeyEvent.KEYCODE_DPAD_UP:key="up";break;case KeyEvent.KEYCODE_DPAD_DOWN:key="down";break;case KeyEvent.KEYCODE_DPAD_LEFT:key="left";break;case KeyEvent.KEYCODE_DPAD_RIGHT:key="right";break;case KeyEvent.KEYCODE_DPAD_CENTER:case KeyEvent.KEYCODE_ENTER:key="enter";break;case KeyEvent.KEYCODE_BACK:if(!bridge.settings){if(e.getAction()==KeyEvent.ACTION_UP)bridge.close();return true;}return false;default:return false;}
            if(e.getAction()==KeyEvent.ACTION_DOWN)evaluateJavascript("window.BSTVRemote&&window.BSTVRemote('"+key+"')",null);
            return true;
        }
        @Override public boolean dispatchKeyEvent(KeyEvent e){return remote(e)||super.dispatchKeyEvent(e);}
    }
    public static final class Bridge{
        private final RemoteView web;
        private volatile String data="null";
        volatile boolean active=true,interactive=false;
        boolean ready=false,chatMode=false;String pending=null;
        final boolean settings;View original,previousFocus;
        Bridge(RemoteView web,boolean settings){this.web=web;this.settings=settings;}
        final Runnable tick=new Runnable(){public void run(){if(!active)return;JSONObject j=playerVisible?snapshot():null;data=j==null?"null":j.toString();MAIN.postDelayed(this,250);}};
        @JavascriptInterface public String prefGet(String key){return NativeSettings.get(key);}
        @JavascriptInterface public void prefSet(String key,String value){NativeSettings.set(key,value);}
        @JavascriptInterface public void prefRemove(String key){NativeSettings.remove(key);}
        @JavascriptInterface public void editText(String request,String label,String value,int max,boolean numeric){
            if(!active||!interactive||request==null||!request.matches("[0-9]{1,12}")||label==null||value==null||value.length()>4096)return;
            MAIN.post(()->{if(active&&interactive)NativeSettings.edit(web.getContext(),label.substring(0,Math.min(120,label.length())),value,max,numeric,result->{
                if(active&&interactive)web.evaluateJavascript("window.BSTVTextResult&&window.BSTVTextResult("+JSONObject.quote(request)+","+JSONObject.quote(result)+")",null);
            });});
        }
        @JavascriptInterface public boolean inPlayer(){return playerVisible;}
        @JavascriptInterface public void ready(){MAIN.post(()->{if(!active)return;ready=true;if(pending!=null){String js=pending;pending=null;eval(js);}});}
        @JavascriptInterface public void chatOpened(){MAIN.post(()->{if(interactive)chatMode=true;});}
        @JavascriptInterface public void hint(String msg){if(msg==null||msg.length()>160)return;MAIN.post(()->{if(active)Toast.makeText(web.getContext(),msg,Toast.LENGTH_SHORT).show();});}
        void eval(String js){if(ready)web.evaluateJavascript(js,null);else pending=js;}
        void syncPrefs(){if(ready)web.evaluateJavascript("window.BSTVSyncPrefs&&window.BSTVSyncPrefs()",null);}
        @JavascriptInterface public String mode(){return settings?"settings":"player";}
        @JavascriptInterface public String state(){return active&&!settings?data:"null";}
        @JavascriptInterface public String runtimeVersion(){return Update.version(web.getContext());}
        @JavascriptInterface public String updateStatus(){return Update.status();}
        @JavascriptInterface public void update(){if(active&&settings)Update.check(web.getContext(),true);}
        @JavascriptInterface public void keyboard(){MAIN.post(()->{if(active){web.requestFocus();((android.view.inputmethod.InputMethodManager)web.getContext().getSystemService(Context.INPUT_METHOD_SERVICE)).showSoftInput(web,android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);}});}
        void focusOverlay(){
            if(!interactive)previousFocus=original==null?null:original.findFocus();
            interactive=true;web.setFocusable(true);web.setFocusableInTouchMode(true);web.requestFocus();
            web.postDelayed(()->{if(interactive)web.requestFocus();},100);
        }
        void openActions(){
            if(!active||settings)return;
            if(interactive&&!chatMode){closeNow();return;}
            chatMode=false;focusOverlay();eval("window.BSTVSyncPrefs&&window.BSTVSyncPrefs();window.BSTVActions&&window.BSTVActions()");
        }
        void toggleChat(){
            if(!active||settings)return;
            if(interactive&&chatMode){closeNow();return;}
            chatMode=true;focusOverlay();eval("window.BSTVSyncPrefs&&window.BSTVSyncPrefs();window.BSTVChatShortcut&&window.BSTVChatShortcut()");
        }
        void closeNow(){
            if(!active||settings)return;
            boolean hide=chatMode;interactive=false;chatMode=false;pending=null;
            if(ready)web.evaluateJavascript("window.BSTVClose&&window.BSTVClose("+hide+")",null);
            web.clearFocus();web.setFocusableInTouchMode(false);web.setFocusable(false);
            if(previousFocus!=null&&previousFocus.isAttachedToWindow())previousFocus.requestFocus();
            previousFocus=null;
        }
        @JavascriptInterface public void close(){MAIN.post(this::closeNow);}
        @JavascriptInterface public boolean command(String action,double seconds,String identity){
            if(!active||!action.matches("seek|play|pause")||!Double.isFinite(seconds))return false;
            try{
                FutureTask<Boolean> task=new FutureTask<>(()->{
                    if(!active||!playerVisible)return false;JSONObject current=snapshot();if(current==null||!current.optString("episodeKey").equals(identity))return false;
                    Object m=manager.get(),p=call(m,"getPlayer");if(p==null)return false;
                    if(action.equals("seek")){Method method=p.getClass().getMethod("setTime",long.class);method.setAccessible(true);method.invoke(p,Math.round(Math.max(0,Math.min(seconds,current.getDouble("duration")))*1000));}
                    else call(p,action);
                    return true;
                });MAIN.post(task);try{return task.get(800,TimeUnit.MILLISECONDS);}catch(Exception e){task.cancel(false);return false;}
            }catch(Throwable e){return false;}
        }
        // Restricted public metadata GET: never proxy arbitrary URLs, credentials, local network or redirects.
        @JavascriptInterface public String introGet(String raw){
            HttpURLConnection c=null;
            try{
                if(!active||raw.length()>1024)throw new IOException("Unavailable");
                URI u=URI.create(raw);String h=u.getHost(),p=u.getPath();
                if(!"https".equals(u.getScheme())||u.getPort()!=-1||u.getUserInfo()!=null||u.getFragment()!=null||
                  !(("api.introdb.app".equals(h)&&"/segments".equals(p))||("api.theintrodb.org".equals(h)&&p.startsWith("/v4/media/"))||("introhater.com".equals(h)&&p.startsWith("/api/v1/segments"))))throw new IOException("Unsupported metadata URL");
                c=(HttpURLConnection)u.toURL().openConnection();c.setInstanceFollowRedirects(false);c.setConnectTimeout(6000);c.setReadTimeout(6000);c.setRequestProperty("Accept","application/json");
                int status=c.getResponseCode();String body=status>=200&&status<300?read(c.getInputStream(),262144):"";
                return new JSONObject().put("status",status).put("body",body).toString();
            }catch(Throwable e){return "{\"status\":503,\"body\":\"\"}";}finally{if(c!=null)c.disconnect();}
        }
    }
}
