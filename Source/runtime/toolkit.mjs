// Serialized into the renderer. Plugins are trusted code; this is lifecycle tooling, not a sandbox.
export function createPluginToolkit({record, document:doc, window:win, storage, log, addStyle, addPatch, toastHost}) {
  const apiVersion='1.2.0';
  let active=true;
  const cleanups=new Set(), onChanges=new Map();
  const report=(...args)=>log(record.title,...args);
  function dispose(fn) {
    if(typeof fn!=='function')throw TypeError('Expected cleanup function');
    let once=true;
    const run=()=>{if(!once)return;once=false;cleanups.delete(run);try{fn();}catch(e){report('Cleanup error',e);}};
    if(active)cleanups.add(run);else run();
    return run;
  }
  function cleanup(){
    if(!active)return;active=false;
    for(const fn of [...cleanups].reverse())fn();
    onChanges.clear();
  }
  function ensure(){if(!active)throw Error('Plugin is no longer active');}
  function invoke(fn,...args){if(active)try{return fn(...args);}catch(e){report('Callback error',e);}}
  function on(target,type,listener,options){
    ensure();if(!target?.addEventListener||typeof listener!=='function')throw TypeError('Invalid event target or listener');
    const guarded=function(event){if(active)try{listener.call(this,event);}catch(e){report('Event listener error',e);}};
    target.addEventListener(type,guarded,options);return dispose(()=>target.removeEventListener(type,guarded,options));
  }
  function timeout(fn,ms=0){
    ensure();let cancel;const id=win.setTimeout(()=>{cancel();invoke(fn);},ms);cancel=dispose(()=>win.clearTimeout(id));return cancel;
  }
  function interval(fn,ms=1000){
    ensure();const id=win.setInterval(()=>invoke(fn),ms);return dispose(()=>win.clearInterval(id));
  }
  function create(tag,options={}){
    ensure();const el=doc.createElement(tag);
    if(options.text!==undefined)el.textContent=String(options.text);
    if(options.className)el.className=options.className;
    for(const [key,value] of Object.entries(options.attrs||{})){if(value!==undefined&&value!==null)el.setAttribute(key,String(value));}
    if(options.style)Object.assign(el.style,options.style);
    for(const child of options.children||[])el.append(child);
    return el;
  }
  function mount(parent,node){ensure();const host=typeof parent==='string'?doc.querySelector(parent):parent;if(!host)throw Error('Mount target not found');host.append(node);return dispose(()=>node.remove());}
  function observe(selector,callback,{root=doc, attributes=false}={}){
    ensure();if(typeof callback!=='function')throw TypeError('Expected callback');
    const matched=new Map();let queued=false,ended=false;
    const scan=()=>{
      queued=false;if(ended||!active)return;
      const found=new Set(root.querySelectorAll(selector));
      if(root.matches?.(selector))found.add(root);
      for(const [el,remove] of matched)if(!found.has(el)){matched.delete(el);remove?.();}
      for(const el of found)if(!matched.has(el)){const teardown=invoke(callback,el);matched.set(el,typeof teardown==='function'?dispose(teardown):null);}
    };
    const schedule=()=>{if(!queued){queued=true;win.queueMicrotask(scan);}};
    const observer=new win.MutationObserver(schedule);
    observer.observe(root===doc?doc.documentElement:root,{childList:true,subtree:true,attributes});
    const stop=dispose(()=>{ended=true;observer.disconnect();for(const remove of matched.values())remove?.();matched.clear();});
    try{scan();}catch(e){stop();throw e;}
    return stop;
  }
  function waitFor(selector,{root=doc,timeout:wait=10000}={}){
    ensure();const existing=root.querySelector(selector);if(existing)return Promise.resolve(existing);
    return new Promise(resolve=>{
      let stop, cancel, disposed;
      const finish=value=>{resolve(value);stop?.();cancel?.();disposed?.();};
      disposed=dispose(()=>resolve(null));
      stop=observe(selector,el=>finish(el),{root});
      cancel=timeout(()=>finish(null),Math.max(0,wait));
    });
  }
  const keyPrefix='betterstremio.plugin.v1.'+encodeURIComponent(record.id)+'.';
  const memory=new Map();
  const validKey=key=>{if(typeof key!=='string'||!/^[a-zA-Z0-9_.-]{1,100}$/.test(key))throw Error('Invalid storage key');return key;};
  function get(key,fallback=null){validKey(key);if(memory.has(key))return JSON.parse(memory.get(key));try{const raw=storage?.getItem(keyPrefix+key);if(raw!=null){const value=JSON.parse(raw);memory.set(key,raw);return value;}}catch(e){report('Storage read failed',e);}return fallback;}
  function set(key,value){ensure();validKey(key);const raw=JSON.stringify(value);if(raw===undefined||raw.length>65536)throw Error('Storage values must be JSON and at most 64 KiB');memory.set(key,raw);try{if(!storage)throw Error('Storage unavailable');storage.setItem(keyPrefix+key,raw);return true;}catch(e){report('Storage write failed',e);return false;}}
  function remove(key){ensure();validKey(key);memory.delete(key);try{storage?.removeItem(keyPrefix+key);return !!storage;}catch(e){report('Storage remove failed',e);return false;}}
  const schema=new Map();
  function validateValue(field,v){
    if(field.type==='toggle')return typeof v==='boolean';
    if(field.type==='text')return typeof v==='string'&&v.length<=(field.maxLength||1000);
    if(field.type==='number')return typeof v==='number'&&Number.isFinite(v)&&(field.min===undefined||v>=field.min)&&(field.max===undefined||v<=field.max);
    if(field.type==='select')return field.options.some(o=>o.value===v);
    return false;
  }
  function configure(fields){
    if(fields===undefined)return;if(!Array.isArray(fields)||fields.length>40)throw Error('settings must be an array of up to 40 fields');
    for(const input of fields){
      const key=validKey(input.key);if(key.length>90)throw Error('Setting key too long');if(schema.has(key))throw Error('Duplicate setting '+key);
      const f={key,label:String(input.label||key).slice(0,120),description:String(input.description||'').slice(0,300),type:input.type,defaultValue:input.defaultValue};
      if(f.type==='select'){
        if(!Array.isArray(input.options)||!input.options.length||input.options.length>50)throw Error('Select needs options: '+key);
        f.options=input.options.map(o=>{if(typeof o.value!=='string')throw Error('Select values must be strings');return {value:o.value,label:String(o.label||o.value).slice(0,120)};});
      }
      if(f.type==='number'){for(const k of ['min','max','step'])if(Number.isFinite(input[k]))f[k]=input[k];}
      if(f.type==='text'&&Number.isInteger(input.maxLength))f.maxLength=Math.max(1,Math.min(1000,input.maxLength));
      if(!validateValue(f,f.defaultValue))throw Error('Invalid default for '+key);
      schema.set(key,f);
    }
  }
  function getSetting(key){const f=schema.get(key);if(!f)throw Error('Unknown setting: '+key);const v=get('setting.'+key,f.defaultValue);return validateValue(f,v)?v:f.defaultValue;}
  function setSetting(key,value){ensure();const f=schema.get(key);if(!f||!validateValue(f,value))return false;const old=getSetting(key);set('setting.'+key,value);if(old!==value)for(const callback of onChanges.get(key)||[])invoke(callback,value,old);return true;}
  function onSetting(key,fn){ensure();if(!schema.has(key)||typeof fn!=='function')throw Error('Invalid setting or listener');const list=onChanges.get(key)||new Set();onChanges.set(key,list);list.add(fn);return dispose(()=>list.delete(fn));}
  function button(label,handler,options={}){
    const el=create('button',{text:label,attrs:{type:'button',...options.attrs},style:{background:'#7357cc',color:'#fff',border:'1px solid #a993ea',borderRadius:'8px',padding:'8px 13px',cursor:'pointer',font:'inherit',...options.style}});
    if(handler)on(el,'click',handler);return el;
  }
  function toast(message,{duration=3500,kind='info'}={}){
    ensure();const host=toastHost();
    const el=create('div',{attrs:{role:kind==='error'?'alert':'status'},style:{maxWidth:'340px',padding:'12px 16px',marginTop:'8px',borderRadius:'10px',border:'1px solid '+({success:'#6ab69c',error:'#c58693'}[kind]||'#9380cf'),background:'#252134',color:'#f5f3ff',boxShadow:'0 6px 20px #0007',font:'500 14px system-ui',pointerEvents:'auto',overflowWrap:'anywhere'}});
    el.textContent=String(message);host.append(el);
    let cancel;const close=dispose(()=>{cancel?.();el.remove();if(!host.children.length)host.remove();});
    cancel=timeout(close,Math.max(200,Math.min(30000,Number(duration)||3500)));return close;
  }
  function routeChange(callback){let last=win.location.hash;const check=()=>{const next=win.location.hash;if(next!==last){const before=last;last=next;invoke(callback,next,before);}};const a=on(win,'hashchange',check),b=on(win,'popstate',check);return dispose(()=>{a();b();});}
  // Stremio's React ControlBar receives its native engine's time (milliseconds)
  // and callbacks. Resolve current committed Fiber props without modifying React.
  // Fall back to a real HTML video only when one is present, never fake a seek.
  function playerControl(){
    if(!active||!/^#\/player(?:\/|\?|$)/.test(win.location.hash))return null;
    const root=doc.querySelector('[class^="player-container"],[class*=" player-container"]');
    if(!root)return null;
    const bar=root.querySelector('[class^="control-bar-container"],[class*=" control-bar-container"]');
    if(bar){
      const key=Object.keys(bar).find(k=>k.startsWith('__reactFiber$'));
      let fiber=key?bar[key]:null;
      if(fiber){
        let top=fiber;
        for(let n=0;top.return&&n<100;n++)top=top.return;
        if(top.stateNode?.current&&top.stateNode.current!==top){
          fiber=fiber.alternate||null;
        }
        for(let n=0;fiber&&n<25;n++,fiber=fiber.return){
          const p=fiber.memoizedProps;
          if(!p||typeof p.onSeekRequested!=='function'||!Object.hasOwn(p,'time')||!Object.hasOwn(p,'duration')||typeof p.onPauseRequested!=='function')continue;
          if(p.live===true||p.seekable===false||!Number.isFinite(p.time)||!Number.isFinite(p.duration)||p.duration<=0||p.time<0)return null;
          return {kind:'native',p,root};
        }
      }
    }
    const video=root.querySelector('video');
    if(video&&Number.isFinite(video.duration)&&video.duration>0&&Number.isFinite(video.currentTime)&&video.readyState>0)return {kind:'html',video,root};
    return null;
  }
  function playerIds(){
    // Only store the public title/episode ID. Never retain encoded stream data.
    const parts=win.location.hash.split('?')[0].split('/').map(s=>{try{return decodeURIComponent(s);}catch{return '';}});
    const type=parts[5],id=parts[6],episode=parts[7];
    const safe=x=>typeof x==='string'&&x.length>0&&x.length<=200&&/^[\w:.-]+$/.test(x);
    if(!['movie','series','anime','tv'].includes(type)||!safe(id))return {};
    const titleKey=type+':'+id;
    return {titleKey,episodeKey:safe(episode)?titleKey+':'+episode:type==='movie'?titleKey:null,type};
  }
  function playerState(){
    const c=playerControl();if(!c)return null;
    const p=c.p||{},v=c.video;
    const time=v?v.currentTime:p.time/1000,duration=v?v.duration:p.duration/1000;
    const range=p.introOutro?.intro,from=range?.from/1000,to=range?.to/1000;
    const intro=Number.isFinite(range?.from)&&Number.isFinite(range?.to)&&Number.isFinite(from)&&Number.isFinite(to)&&from>=0&&to>from&&to<duration?{from,to}:null;
    return {...playerIds(),backend:c.kind,time,duration,paused:v?v.paused:typeof p.paused==='boolean'?p.paused:null,
      buffering:v?v.readyState<3:p.buffering===true,rate:v?v.playbackRate:Number.isFinite(p.playbackSpeed)&&p.playbackSpeed>0?p.playbackSpeed:1,
      intro,outro:Number.isFinite(p.introOutro?.outro)&&p.introOutro.outro>0&&p.introOutro.outro<duration*1000?p.introOutro.outro/1000:null};
  }
  function playerSeek(seconds){
    if(!Number.isFinite(seconds))return false;
    const c=playerControl();if(!c)return false;
    try{if(c.video)c.video.currentTime=Math.max(0,Math.min(c.video.duration,seconds));else c.p.onSeekRequested(Math.round(Math.max(0,Math.min(c.p.duration/1000,seconds))*1000));return true;}
    catch(e){report('Playback seek failed',e);return false;}
  }
  function playerPause(){
    const c=playerControl();if(!c)return false;
    try{if(c.video)c.video.pause();else c.p.onPauseRequested();return true;}
    catch(e){report('Playback pause failed',e);return false;}
  }
  async function nativeCall(method,args={}){const response=await win.fetch('/__betterstremio/native',{method:'POST',headers:{'Content-Type':'application/json','X-BetterStremio-Action':'native'},body:JSON.stringify({plugin:record.id,method,args})});if(!response.ok)throw Error(await response.text());return (await response.json()).result;}
  const api=Object.freeze({
    native:Object.freeze({async connect(name){ensure();const handle=await nativeCall('ipc.connect',{name});const close=dispose(()=>{void nativeCall('ipc.close',{handle}).catch(()=>{});});ensure();return Object.freeze({write(data){ensure();return nativeCall('ipc.write',{handle,data});},read(){ensure();return nativeCall('ipc.read',{handle});},close});}}),
    version:apiVersion,plugin:Object.freeze({id:record.id,name:record.title}),
    addStyle(css){ensure();return addStyle(css);},onDispose:dispose,log:report,
    dom:Object.freeze({query:(s,root=doc)=>root.querySelector(s),queryAll:(s,root=doc)=>[...root.querySelectorAll(s)],create,mount,watch:observe,waitFor}),
    events:Object.freeze({on}),
    timers:Object.freeze({timeout,interval}),
    storage:Object.freeze({get,set,remove}),
    settings:Object.freeze({get:getSetting,set:setSetting,onChange:onSetting}),
    player:Object.freeze({state:playerState,seek:playerSeek,pause:playerPause}),
    routes:Object.freeze({current:()=>win.location.hash,onChange:routeChange}),
    ui:Object.freeze({button,toast}),
    patch:Object.freeze({before(target,method,fn){ensure();return dispose(addPatch(target,method,'before',fn,record.title));},after(target,method,fn){ensure();return dispose(addPatch(target,method,'after',fn,record.title));}})
  });
  return {api,configure,cleanup,snapshot:()=>[...schema.values()].map(f=>({...f,value:getSetting(f.key)})),setSetting};
}
