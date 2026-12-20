import {createPluginToolkit} from "./toolkit.mjs";
// Serialized into the renderer. Keep this function self-contained.
export function createModManager(entries, {storage, document, window = globalThis, toolkitFactory = createPluginToolkit, log = ()=>{}, stateKey = 'betterstremio.preferences.v2'} = {}) {
  const state = Object.create(null);
  let persistent = true;
  try {
    if (!storage) throw Error('no storage');
    const stored = JSON.parse(storage.getItem(stateKey) || '{}');
    for (const [id, value] of Object.entries(stored || {})) if (typeof value === 'boolean') state[id] = value;
  } catch { persistent = false; }
  const records = new Map(entries.map(entry => [entry.id, {...entry, enabled:false, cleanup:[], runtimeError:''}]));
  let alive = true, noticeHost=null;
  const themeStyles = new Set();
  let themeObserver = null;
  let themeTimer = null;
  function themeAllowed() {
    const route = String(window.location?.hash || '');
    return /^#\/(?!player(?:[/?#]|$))/.test(route);
  }
  function syncThemes() {
    const allowed = themeAllowed();
    for (const el of themeStyles) {
      const media = allowed ? 'all' : 'not all';
      if (el.media !== media) el.media = media;
      if (el.sheet && el.sheet.disabled === allowed) el.sheet.disabled = !allowed;
    }
  }
  function stopWatchingThemes() {
    themeObserver?.disconnect(); themeObserver = null;
    if (themeTimer !== null) window.clearInterval?.(themeTimer);
    themeTimer = null;
    window.removeEventListener?.('hashchange', syncThemes);
    window.removeEventListener?.('popstate', syncThemes);
  }
  function keepThemesLast() {
    syncThemes();
    const head = document.head;
    if (!head?.children || !themeStyles.size) return;
    const styles = [...themeStyles];
    const children = [...head.children];
    if (styles.every((el,i)=>children[children.length-styles.length+i]===el)) return;
    for (const el of styles) head.append(el);
  }
  function watchThemes() {
    if (themeTimer !== null || themeObserver) return;
    window.addEventListener?.('hashchange', syncThemes);
    window.addEventListener?.('popstate', syncThemes);
    themeTimer = window.setInterval?.(syncThemes, 100) ?? null;
    if (window.MutationObserver) {
      themeObserver = new window.MutationObserver(keepThemesLast);
      themeObserver.observe(document.head,{childList:true});
    }
  }
  const patches=new WeakMap();
  // Multiple addons can patch the same own method; removing one keeps the others.
  function addPatch(target,key,kind,hook,title){
    if(!target||typeof hook!=='function')throw TypeError('Expected a target object and hook');
    let methods=patches.get(target);if(!methods){methods=new Map();patches.set(target,methods);}
    let entry=methods.get(key);
    if(!entry){
      const descriptor=Object.getOwnPropertyDescriptor(target,key);
      if(!descriptor||typeof descriptor.value!=='function'||(!descriptor.writable&&!descriptor.configurable))throw Error('Patch target must be an own writable method');
      entry={descriptor,before:[],after:[]};
      entry.wrapper=function(...args){
        for(const patch of [...entry.before])try{const result=patch.hook(this,args);if(Array.isArray(result))args=result;}catch(e){log('Patch error:',patch.title,e);}
        let result=Reflect.apply(descriptor.value,this,args);
        for(const patch of [...entry.after])try{const replacement=patch.hook(this,args,result);if(replacement!==undefined)result=replacement;}catch(e){log('Patch error:',patch.title,e);}
        return result;
      };
      Object.defineProperty(target,key,{...descriptor,value:entry.wrapper});methods.set(key,entry);
    }else if(target[key]!==entry.wrapper)throw Error('Target was changed by another script');
    const patch={hook,title};entry[kind].push(patch);
    return ()=>{const list=entry[kind],i=list.indexOf(patch);if(i>=0)list.splice(i,1);
      if(!entry.before.length&&!entry.after.length){if(target[key]===entry.wrapper)Object.defineProperty(target,key,entry.descriptor);methods.delete(key);}
    };
  }
  function toastHost(){
    if(noticeHost?.isConnected)return noticeHost;
    noticeHost=document.createElement('div');
    noticeHost.dataset.betterstremioToasts='true';
    Object.assign(noticeHost.style,{position:'fixed',bottom:'20px',right:'20px',zIndex:'2147483002',pointerEvents:'none'});
    document.body.append(noticeHost);return noticeHost;
  }
  const persist = () => {
    try { if (!storage) throw Error('no storage'); storage.setItem(stateKey, JSON.stringify(state)); persistent = true; }
    catch { persistent = false; }
  };
  const stop = record => {
    for (const fn of record.cleanup.splice(0).reverse()) {
      try { fn(); } catch (error) { log('Cleanup error:',record.name,error); }
    }
    record.toolkit=null;
    record.enabled = false;
  };
  function start(record) {
    if (record.error || record.enabled || !alive) return false;
    const addStyle = css => {
      if (typeof css !== 'string') throw new TypeError('CSS must be a string');
      const el = document.createElement('style');
      el.dataset.betterstremio = record.id;
      el.textContent = css;
      if (record.kind === 'theme') el.media = themeAllowed() ? 'all' : 'not all';
      document.head.append(el);
      // Detect stylesheet rejection (e.g. CSP); leave no orphan.
      if ('sheet' in el && !el.sheet) { el.remove(); throw Error('Stylesheet was blocked by this web page'); }
      const remove = () => {el.remove();const i=record.cleanup.indexOf(remove);if(i>=0)record.cleanup.splice(i,1);};
      record.cleanup.push(remove);
      return remove;
    };
    try {
      record.runtimeError = '';
      if (record.kind === 'theme') {
        const remove = addStyle(record.css);
        const el = document.head.lastElementChild;
        if (el?.dataset?.betterstremio === record.id) {
          themeStyles.add(el);
          record.cleanup.push(()=>{
            themeStyles.delete(el);
            if (!themeStyles.size) stopWatchingThemes();
          });
          watchThemes();keepThemesLast();
        }
      } else {
        const plugin = record.factory();
        if (!plugin || typeof plugin.start !== 'function') throw Error('Plugin must export an object with start(api)');
        const toolkit=toolkitFactory({record,document,window,storage,log,addStyle,addPatch,toastHost});
        record.toolkit=toolkit;
        record.cleanup.push(toolkit.cleanup);
        toolkit.configure(plugin.settings);
        const api=toolkit.api;
        const disposer = plugin.start(api);
        if (typeof disposer === 'function') api.onDispose(disposer);
        else if (disposer && typeof disposer.then === 'function') {
          Promise.resolve(disposer).then(fn=>{ if(typeof fn==='function') { if(record.enabled&&alive) record.cleanup.push(fn); else fn(); }}).catch(e=>log('Async cleanup error',record.name,e));
          throw Error('Plugin start must be synchronous');
        }
      }
      record.enabled = true;
      return true;
    } catch(error) {
      record.runtimeError = String(error?.message || error).slice(0,300);
      stop(record);
      log('Addon failed:',record.name,record.runtimeError);
      return false;
    }
  }
  function setEnabled(id, enabled) {
    if (!alive || typeof enabled !== 'boolean' || !records.has(id)) return false;
    const record = records.get(id);
    if (record.error && enabled) return false;
    if (enabled) { if (!record.enabled) start(record); }
    else { stop(record); record.runtimeError = ''; }
    state[id] = record.enabled;
    persist();
    return record.enabled === enabled;
  }
  return Object.freeze({
    initialize() {
      for (const record of records.values()) {
        const desired = Object.hasOwn(state,record.id) ? state[record.id] : record.defaultEnabled;
        if (desired) start(record);
      }
    },
    setEnabled,
    syncFromStorage() {
      let desired;try{desired=JSON.parse(storage.getItem(stateKey)||'{}');}catch{return;}
      for(const r of records.values()){
        const enabled=typeof desired[r.id]==='boolean'?desired[r.id]:r.defaultEnabled;
        if(enabled&&!r.enabled&&!r.error)start(r);else if(!enabled&&r.enabled)stop(r);
        state[r.id]=r.enabled;
        if(r.enabled&&r.toolkit)for(const field of r.toolkit.snapshot()){
          try{const raw=storage.getItem('betterstremio.plugin.v1.'+encodeURIComponent(r.id)+'.setting.'+field.key);
            if(raw!==null){const v=JSON.parse(raw);if(v!==field.value)r.toolkit.setSetting(field.key,v);}
          }catch{}
        }
      }
    },
    setSetting(id,key,value) {const record=records.get(id);return !!record?.enabled&&!!record.toolkit?.setSetting(key,value);},
    snapshot(kind) {
      return [...records.values()].filter(x=>!kind||x.kind===kind).map(({id,name,title,description,kind,enabled,error,runtimeError,toolkit})=>({id,name,title,description,kind,enabled,error:error||runtimeError||'',blocked:!!error,settings:enabled&&toolkit?toolkit.snapshot():[]}));
    },
    get persistent() { return persistent; },
    dispose() { if (!alive) return;alive=false;for(const record of [...records.values()].reverse()) stop(record); }
  });
}
