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
import androidx.compose.runtime.*;
import androidx.compose.runtime.internal.ComposableLambdaKt;
import androidx.compose.foundation.lazy.LazyListScope;
import com.stremio.tv.views.settings.composables.*;
import com.stremio.tv.views.settings.composables.rows.*;
import kotlin.Unit;
import kotlin.jvm.functions.*;
import org.json.*;
import java.util.*;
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
    static boolean valid(String k){return k!=null&&k.length()<256&&(ENABLE.equals(k)||k.startsWith("betterstremio.plugin.v1."));}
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
        final MutableState state;
        Row(String id,String field,String label,String type,Object value,JSONObject schema){
            this.id=id;this.field=field;this.label=label;this.type=type;this.schema=schema;
            state=SnapshotStateKt.mutableStateOf$default(value,null,2,null);
        }
        void change(Object value){
            if("enable".equals(type)){synchronized(NativeSettings.class){JSONObject e=enabled();try{e.put(id,value);set(ENABLE,e.toString());}catch(Exception ignored){}}}
            else set(key(id,field),pack(value));
            state.setValue(value);
        }
        String display(Object v){
            if("select".equals(type)){JSONArray options=schema.optJSONArray("options");if(options!=null)for(int i=0;i<options.length();i++){JSONObject o=options.optJSONObject(i);if(o!=null&&o.optString("value").equals(String.valueOf(v)))return o.optString("label",String.valueOf(v));}}
            String s=String.valueOf(v);return s.isEmpty()?"Not set":s;
        }
        void click(){
            Activity a=activity.get();if(a==null)return;
            if("apkupdate".equals(type)){try{a.startActivity(new android.content.Intent().setClassName("com.betterstremio.manager","com.betterstremio.manager.MainActivity"));}catch(Exception e){Toast.makeText(a,"Open BetterStremio Manager to update",Toast.LENGTH_LONG).show();}return;}
            if("update".equals(type)){Update.check(app,true);Toast.makeText(a,"Checking for updates…",Toast.LENGTH_SHORT).show();showStatus(a,0);return;}
            if("blocked".equals(type)){new AlertDialog.Builder(a).setTitle(label).setMessage(String.valueOf(state.getValue())).setPositiveButton("OK",null).show();return;}
            Object v=state.getValue();
            if("select".equals(type)){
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
        void render(Composer c){
            c.startReplaceGroup(0x5b570300+field.hashCode());
            Object v=state.getValue();
            if(type.equals("enable")||type.equals("toggle"))SwitchRowKt.SwitchRow(label,Boolean.TRUE.equals(v),(Function1)x->{change(x);return Unit.INSTANCE;},c,0);
            else ButtonRowKt.ButtonRow(label,(type.equals("update")||type.equals("apkupdate"))?"Check":type.equals("blocked")?"Unavailable":display(v),null,(Function0)()->{click();return Unit.INSTANCE;},c,0,4);
            c.endReplaceGroup();
        }
    }
    static void showStatus(Activity a,int tries){
        MAIN.postDelayed(()->{if(a.isFinishing()||a.isDestroyed())return;String s=Update.status();if(s.equals("Checking GitHub...")&&tries<25){showStatus(a,tries+1);return;}new AlertDialog.Builder(a).setTitle("BetterStremio update").setMessage(s).setPositiveButton("OK",null).show();},1000);
    }
    private static final class Group {
        final String title;final ArrayList<Row> rows=new ArrayList<>();
        Group(String title){this.title=title;}
        void render(Composer c){
            Function2 content=(cc,flags)->{for(Row r:rows)r.render((Composer)cc);return Unit.INSTANCE;};
            SectionKt.Section(title,ComposableLambdaKt.rememberComposableLambda(0x5b570400+title.hashCode(),true,content,c,0x36),c,0,0);
        }
    }
    static ArrayList<Group> groups(){
        ArrayList<Group> result=new ArrayList<>();
        Group runtime=new Group("BetterStremio TV");
        runtime.rows.add(new Row("","update","Runtime "+Update.version(app),"update","",new JSONObject()));
        runtime.rows.add(new Row("","apkupdate","Update via Manager","apkupdate","",new JSONObject()));result.add(runtime);
        try{
            JSONArray schema=Update.schema(app);
            JSONObject enabled=enabled();
            for(int i=0;i<schema.length();i++){
                JSONObject p=schema.getJSONObject(i);String id=p.getString("id"),title=p.getString("title");
                Group g=new Group(title);result.add(g);
                if(!p.optString("error").isEmpty()){g.rows.add(new Row(id,"blocked",title,"blocked",p.optString("error"),new JSONObject()));continue;}
                g.rows.add(new Row(id,"enabled","Enable "+title,"enable",enabled.optBoolean(id,false),new JSONObject()));
                JSONArray fields=p.getJSONArray("fields");
                for(int j=0;j<Math.min(40,fields.length());j++){
                    JSONObject f=fields.getJSONObject(j);String field=f.getString("key"),type=f.getString("type");
                    if(!field.matches("[A-Za-z0-9_.-]{1,90}")||!type.matches("text|number|toggle|select"))continue;
                    Object value=unpack(get(key(id,field)),f.get("defaultValue"));
                    g.rows.add(new Row(id,field,f.optString("label",field),type,value,f));
                }
            }
        }catch(Exception ex){android.util.Log.e("BetterStremioTV","Settings schema",ex);}
        return result;
    }
    public static void render(Composer c){
        c.startReplaceGroup(0x5b570500);
        Object old=c.rememberedValue();
        if(old==Composer.Companion.getEmpty()||!(old instanceof ArrayList)){old=groups();c.updateRememberedValue(old);}
        final ArrayList<Group> gs=(ArrayList<Group>)old;
        SectionListKt.SectionList((Function1)scope->{
            for(Group g:gs){
                Function3 item=(itemScope,cc,flags)->{g.render((Composer)cc);return Unit.INSTANCE;};
                LazyListScope.item$default((LazyListScope)scope,g.title,null,ComposableLambdaKt.composableLambdaInstance(0x5b570600+g.title.hashCode(),true,item),2,null);
            }return Unit.INSTANCE;
        },c,0);
        c.endReplaceGroup();
    }
}
