package com.betterstremio.tv;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.*;
import android.os.*;
import android.text.InputFilter;
import android.text.InputType;
import android.view.*;
import android.view.inputmethod.InputMethodManager;
import android.widget.*;
import org.json.*;
import java.util.*;
import java.lang.reflect.*;
import java.lang.ref.WeakReference;

public final class NativeSettings {
    static final String ENABLE="betterstremio.preferences.v2";
    private static Context app;
    private static WeakReference<Activity> activity=new WeakReference<>(null);
    private static final Handler MAIN=new Handler(Looper.getMainLooper());
    public static void init(View v){
        if(v==null)return;
        app=v.getContext().getApplicationContext();
        Context c=v.getContext();
        while(c instanceof ContextWrapper && !(c instanceof Activity)){
            Context b=((ContextWrapper)c).getBaseContext();if(b==c)break;c=b;
        }
        if(c instanceof Activity)activity=new WeakReference<>((Activity)c);
        Update.check(app,false);
    }
    public static void initActivity(Activity a){app=a.getApplicationContext();activity=new WeakReference<>(a);Update.check(app,false);}
    static boolean valid(String k){return k!=null&&k.length()<256&&(ENABLE.equals(k)||"betterstremio.theme".equals(k)||k.startsWith("betterstremio.plugin.v1."));}
    static android.content.SharedPreferences prefs(){return app.getSharedPreferences("betterstremio-tv-prefs",Context.MODE_PRIVATE);}
    public static synchronized String get(String k){return app!=null&&valid(k)?prefs().getString(k,null):null;}
    public static synchronized void set(String k,String v){if(app!=null&&valid(k)&&v!=null&&v.length()<=65536)prefs().edit().putString(k,v).apply();}
    public static synchronized void remove(String k){if(app!=null&&valid(k))prefs().edit().remove(k).apply();}
    static JSONObject enabled(){try{return new JSONObject(get(ENABLE));}catch(Exception e){return new JSONObject();}}
    static Object unpack(String raw,Object fallback){try{return new JSONTokener(raw).nextValue();}catch(Exception e){return fallback;}}
    static String key(String id,String field){return "betterstremio.plugin.v1."+id.replace(":","%3A")+".setting."+field;}
    static String pack(Object v){return v instanceof String?JSONObject.quote((String)v):String.valueOf(v);}
    interface Done {void accept(String s);}
    public static void edit(Context ctx,String title,String value,int max,boolean numeric,Done save){
        Activity a=activity.get();
        if(a==null||a.isFinishing()||a.isDestroyed())return;
        EditText t=new EditText(a);
        t.setSingleLine(true);
        t.setInputType(numeric?InputType.TYPE_CLASS_NUMBER|InputType.TYPE_NUMBER_FLAG_DECIMAL:InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS|(title.toLowerCase(Locale.ROOT).contains("url")?InputType.TYPE_TEXT_VARIATION_URI:0));
        t.setFilters(new InputFilter[]{new InputFilter.LengthFilter(Math.max(1,Math.min(4096,max)))});
        t.setText(value);t.setSelection(t.length());t.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        FrameLayout box=new FrameLayout(a);int pad=(int)(24*a.getResources().getDisplayMetrics().density);
        box.setPadding(pad,pad/2,pad,pad/2);box.addView(t,new FrameLayout.LayoutParams(-1,-2));
        AlertDialog d=new AlertDialog.Builder(a).setTitle(title).setView(box).setNegativeButton("Cancel",null).setPositiveButton("Save",(di,w)->save.accept(t.getText().toString())).create();
        t.setOnEditorActionListener((v,id,event)->{
            if(id==android.view.inputmethod.EditorInfo.IME_ACTION_DONE){save.accept(t.getText().toString());d.dismiss();return true;}return false;});
        d.setOnShowListener(di->{t.requestFocus();if(d.getWindow()!=null)d.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE|WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);t.postDelayed(()->{if(d.isShowing()){t.requestFocus();((InputMethodManager)a.getSystemService(Context.INPUT_METHOD_SERVICE)).showSoftInput(t,InputMethodManager.SHOW_IMPLICIT);}},120);});
        d.show();
    }
    private static final class Row {
        final String id,field,label,type;
        final JSONObject schema;
        final Object state;
        Row(String id,String field,String label,String type,Object value,JSONObject schema){
            this.id=id;this.field=field;this.label=label;this.type=type;this.schema=schema;
            state=NativeSettings.state(value);
        }
        void change(Object value){
            if("theme".equals(type)){set("betterstremio.theme",String.valueOf(value));}
            else if("enable".equals(type)){synchronized(NativeSettings.class){JSONObject e=enabled();try{e.put(id,value);set(ENABLE,e.toString());}catch(Exception ignored){}}}
            else set(key(id,field),pack(value));
            NativeSettings.writeState(state,value);
        }
        String display(Object v){
            if("select".equals(type)||"theme".equals(type)){JSONArray options=schema.optJSONArray("options");if(options!=null)for(int i=0;i<options.length();i++){JSONObject o=options.optJSONObject(i);if(o!=null&&o.optString("value").equals(String.valueOf(v)))return o.optString("label",String.valueOf(v));}}
            String s=String.valueOf(v);return s.isEmpty()?"Not set":s;
        }
        void click(){
            Activity a=activity.get();if(a==null)return;
            if("apkupdate".equals(type)){try{a.startActivity(new android.content.Intent().setClassName("com.betterstremio.manager","com.betterstremio.manager.MainActivity"));}catch(Exception e){Toast.makeText(a,"Open BetterStremio Manager to update",Toast.LENGTH_LONG).show();}return;}
            if("update".equals(type)){Update.check(app,true);Toast.makeText(a,"Checking for updates…",Toast.LENGTH_SHORT).show();showStatus(a,0);return;}
            if("blocked".equals(type)){new AlertDialog.Builder(a).setTitle(label).setMessage(String.valueOf(NativeSettings.readState(state))).setPositiveButton("OK",null).show();return;}
            Object v=NativeSettings.readState(state);
            if(type.equals("toggle")||type.equals("enable")){change(!Boolean.TRUE.equals(v));return;}
            if("select".equals(type)||"theme".equals(type)){
                JSONArray options=schema.optJSONArray("options");if(options==null||options.length()==0)return;
                String[] labels=new String[options.length()],values=new String[options.length()];int selected=-1;
                for(int i=0;i<options.length();i++){JSONObject o=options.optJSONObject(i);if(o==null)return;values[i]=o.optString("value");labels[i]=o.optString("label",values[i]);if(values[i].equals(v))selected=i;}
                new AlertDialog.Builder(a).setTitle(label).setSingleChoiceItems(labels,selected,(d,w)->{change(values[w]);d.dismiss();}).setNegativeButton("Cancel",null).show();
            }else if("number".equals(type)){
                edit(a,label,String.valueOf(v),20,true,s->{try{double n=Double.parseDouble(s);if(!Double.isFinite(n)||n<schema.optDouble("min",-Double.MAX_VALUE)||n>schema.optDouble("max",Double.MAX_VALUE))throw new NumberFormatException();change(n);}catch(Exception e){Toast.makeText(a,"Invalid value",Toast.LENGTH_SHORT).show();}});
            }else if("text".equals(type)){
                edit(a,label,String.valueOf(v),schema.optInt("maxLength",1000),false,this::change);
            }
        }
        void render(Object c){
            Object v=NativeSettings.readState(state);
            if(type.equals("enable")||type.equals("toggle")){
                // Same native switch row as Stremio's subtitle-bold setting.
                callStatic("bs2","g",new String[]{"java.lang.String","boolean","on2","sp2","int"},
                    label,Boolean.TRUE.equals(v),fn("on2",args->{if(args.length>0&&args[0] instanceof Boolean)change(args[0]);return unit();}),c,0);
                return;
            }
            // Native labelled settings row with an actual focusable action button.
            // Only genuine text/number settings open the keyboard dialog.
            final String detail=(type.equals("update")||type.equals("apkupdate"))?"Check":
                type.equals("blocked")?"Unavailable":display(v);
            Object action=composeContent(0x5b570671,fn("co2",args->{
                callStatic("j91","c",new String[]{"im4","java.lang.Integer","ai5","java.lang.String","ja","boolean","boolean","boolean","mn2","sp2","int","int"},
                    null,null,null,detail,null,false,true,false,fn("mn2",ignored->{click();return unit();}),args[0],0,55);
                return unit();
            }),c);
            callStatic("px0","c",new String[]{"java.lang.String","co2","eu0","sp2","int","int"},
                label,null,action,c,0,2);
        }
    }
    static void showStatus(Activity a,int tries){
        MAIN.postDelayed(()->{if(a.isFinishing()||a.isDestroyed())return;String s=Update.status();if(s.equals("Checking GitHub...")&&tries<25){showStatus(a,tries+1);return;}new AlertDialog.Builder(a).setTitle("BetterStremio update").setMessage(s).setPositiveButton("OK",null).show();},1000);
    }
    private static final class Group {
        final String title;final ArrayList<Row> rows=new ArrayList<>();
        Group(String title){this.title=title;}
    }
    static ArrayList<Group> groups(){return groups(false);}
    static ArrayList<Group> groups(boolean themes){
        ArrayList<Group> result=new ArrayList<>();
        Group runtime=new Group("BetterStremio TV");
        runtime.rows.add(new Row("","update","Runtime "+Update.version(app),"update","",new JSONObject()));
        runtime.rows.add(new Row("","apkupdate","Update via Manager","apkupdate","",new JSONObject()));result.add(runtime);
        if(themes){
            Group g=new Group("Themes");result.add(g);
            JSONObject options=new JSONObject();try{JSONArray a=new JSONArray();for(String name:new String[]{"Default","AMOLED Black","Midnight Violet","Nord Frost"})a.put(new JSONObject().put("label",name).put("value",name));options.put("options",a);}catch(Exception ignored){}
            String selected=get("betterstremio.theme");g.rows.add(new Row("","theme","BetterStremio overlay theme","theme",selected==null?"Default":selected,options));return result;
        }
        try{
            JSONArray schema=Update.schema(app);
            JSONObject enabled=enabled();
            for(int i=0;i<schema.length();i++){
                JSONObject p=schema.getJSONObject(i);String id=p.getString("id"),title=p.getString("title");
                Group g=new Group(title+(p.optString("version").isEmpty()?"":" · v"+p.optString("version")));result.add(g);
                if(!p.optString("error").isEmpty()){g.rows.add(new Row(id,"blocked",title,"blocked",p.optString("error"),new JSONObject()));continue;}
                g.rows.add(new Row(id,"enabled","Enable "+title,"enable",enabled.optBoolean(id,false),new JSONObject()));
                JSONArray fields=p.getJSONArray("fields");
                for(int j=0;j<Math.min(40,fields.length());j++){
                    JSONObject f=fields.getJSONObject(j);String field=f.getString("key"),type=f.getString("type");
                    if(!field.matches("[A-Za-z0-9_.-]{1,90}")||!type.matches("text|number|toggle|select"))continue;
                    Object value=unpack(get(key(id,field)),f.get("defaultValue"));
                    if(id.equals("plugin:watch-party.plugin.js")&&field.equals("server")&&value instanceof String&&((String)value).trim().isEmpty())
                        value=f.get("defaultValue");
                    g.rows.add(new Row(id,field,f.optString("label",field),type,value,f));
                }
            }
        }catch(Exception ex){android.util.Log.e("BetterStremioTV","Settings schema",ex);}
        return result;
    }
    private interface Callback {Object apply(Object[] a)throws Throwable;}
    private static Class<?> cls(String n)throws Exception{
        if(n.equals("int"))return int.class;if(n.equals("boolean"))return boolean.class;return Class.forName(n);
    }
    private static Object unit()throws Exception{return Class.forName("ir7").getField("a").get(null);}
    private static Object fn(String name,Callback cb){
        try{Class<?> i=cls(name);return Proxy.newProxyInstance(i.getClassLoader(),new Class[]{i},(p,m,a)->{
            if(m.getName().equals("equals"))return p==a[0];
            if(m.getName().equals("hashCode"))return System.identityHashCode(p);
            if(m.getName().equals("toString"))return "BetterStremio callback";
            return cb.apply(a==null?new Object[0]:a);
        });}catch(Exception e){throw new IllegalStateException(e);}
    }
    private static Object callStatic(String c,String m,String[] types,Object... args){
        try{Class<?>[] t=new Class[types.length];for(int i=0;i<t.length;i++)t[i]=cls(types[i]);
            Method method=cls(c).getMethod(m,t);return method.invoke(null,args);
        }catch(Exception e){throw new IllegalStateException(c+"."+m,e);}
    }
    private static Object state(Object value){return callStatic("j91","J",new String[]{"java.lang.Object"},value);}
    private static Object readState(Object s){try{return s.getClass().getMethod("getValue").invoke(s);}catch(Exception e){throw new IllegalStateException(e);}}
    private static void writeState(Object s,Object v){try{s.getClass().getMethod("setValue",Object.class).invoke(s,v);}catch(Exception e){throw new IllegalStateException(e);}}
    private static Object composeLambda(int key,Object fn)throws Exception{
        return cls("eu0").getConstructor(int.class,boolean.class,cls("yn2")).newInstance(key,true,fn);
    }
    private static Object composeContent(int key,Object callback,Object composer){
        return callStatic("zr2","M",new String[]{"int","yn2","sp2"},key,callback,composer);
    }
    public static void render(Object composer){
        if(app==null){return;}
        // Native LazyColumn + one native row per plugin option; state updates in place.
        try{
            Method remember=composer.getClass().getMethod("P");Object old=remember.invoke(composer);
            if(!(old instanceof Object[])){
                old=new Object[]{state(false),groups(false),groups(true)};composer.getClass().getMethod("j0",Object.class).invoke(composer,old);
            }
            final Object[] tabs=(Object[])old;
            final boolean themes=Boolean.TRUE.equals(readState(tabs[0]));
            final ArrayList<Group> gs=(ArrayList<Group>)tabs[themes?2:1];
            Object scopeFn=fn("on2",args->{
                Object scope=args[0];int key=0x5b570600;
                Object tabItem=fn("do2",a->{
                    for(boolean target:new boolean[]{false,true}){
                        String label=(target?"Themes":"Plugins")+(target==themes?" (selected)":"");
                        callStatic("j91","c",new String[]{"im4","java.lang.Integer","ai5","java.lang.String","ja","boolean","boolean","boolean","mn2","sp2","int","int"},null,null,null,label,null,false,true,false,fn("mn2",ignored->{writeState(tabs[0],target);return unit();}),a[1],0,55);
                    }return unit();});
                callStatic("bw3","Z",new String[]{"bw3","eu0"},scope,composeLambda(0x5b570599,tabItem));
                for(Group g:gs){
                    final int sectionKey=key+++(themes?0x400:0);
                    Object item=fn("do2",a->{
                        Object content=composeContent(sectionKey+0x100,fn("co2",inner->{
                            for(Row r:g.rows)r.render(inner[0]);
                            return unit();
                        }),a[1]);
                        callStatic("l51","i",new String[]{"java.lang.String","eu0","sp2","int","int"},
                            g.title,content,a[1],0,0);
                        return unit();
                    });
                    callStatic("bw3","Z",new String[]{"bw3","eu0"},scope,composeLambda(sectionKey,item));
                }
                return unit();
            });
            callStatic("j91","f",new String[]{"on2","sp2","int"},scopeFn,composer,0);
        }catch(Throwable e){android.util.Log.e("BetterStremioTV","Native settings render",e);throw new IllegalStateException(e);}
    }
    public static void fallback(Activity a){
        try{ArrayList<Row> rows=new ArrayList<>();ArrayList<String> labels=new ArrayList<>();
            for(Group g:groups())for(Row r:g.rows){rows.add(r);labels.add(r.label+" · "+r.display(readState(r.state)));}
            new AlertDialog.Builder(a).setTitle("BetterStremio").setItems(labels.toArray(new String[0]),(d,w)->rows.get(w).click()).setNegativeButton("Close",null).show();
        }catch(Throwable e){android.util.Log.e("BetterStremioTV","Settings fallback",e);}
    }
}
