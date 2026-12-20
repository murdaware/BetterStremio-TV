(() => {
  const native=window.BSNative;
  if(!native)return;
  const mode=typeof native.mode==='function'?native.mode():'settings';
  document.body.classList.add(mode==='player'?'bs-native-player':'bs-native-settings');
  let player=null;
  window.__bstvPlayer={state:()=>player,seek:secs=>command('seek',secs),pause:()=>command('pause'),play:()=>command('play')};
  function command(action,seconds=0){return Boolean(player&&Number.isFinite(seconds)&&native.command(action,seconds,player.episodeKey));}
  if(!Object.hasOwn)Object.hasOwn=(obj,key)=>Object.prototype.hasOwnProperty.call(obj,key);
  if(!window.queueMicrotask)window.queueMicrotask=fn=>Promise.resolve().then(fn);
  const net=window.fetch.bind(window);
  window.fetch=async function(input,opts={}){
    const raw=typeof input==='string'?input:input.url;
    const u=new URL(raw,location.href);
    if(['api.introdb.app','api.theintrodb.org','introhater.com'].includes(u.hostname)&&u.protocol==='https:'&&(opts.method||'GET')==='GET'){
      if(opts.signal&&opts.signal.aborted)throw new DOMException('Aborted','AbortError');
      const response=JSON.parse(native.introGet(u.href));
      if(opts.signal&&opts.signal.aborted)throw new DOMException('Aborted','AbortError');
      return new Response(response.body||null,{status:response.status,headers:{'Content-Type':'application/json'}});
    }
    return net(input,opts);
  };
  function refresh(){
    try{player=JSON.parse(native.state());}catch{player=null;}
    const inPlayer=typeof native.inPlayer==='function'?native.inPlayer():true;
    const route=mode==='settings'?'#/settings/betterstremio':player?'#/player/tv/native/'+encodeURIComponent(player.type)+'/'+encodeURIComponent(player.titleKey)+'/'+encodeURIComponent(player.episodeKey):inPlayer?'#/player/tv':'#/home';
    if(location.hash!==route)location.hash=route;
  }
  refresh();setInterval(refresh,250);
  // Native settings and player plugins share the same preferences. Import old
  // WebView values on first read, but never overwrite a native change.
  const storage=typeof native.prefGet==='function'?{
    getItem(k){
      const current=native.prefGet(k),legacy=localStorage.getItem(k);
      if(k==='betterstremio.preferences.v2'&&legacy!==null){
        try{const merged=JSON.stringify({...JSON.parse(legacy),...JSON.parse(current||'{}')});if(current!==merged)native.prefSet(k,merged);return merged;}catch{}
      }
      if(current!==null&&current!==undefined)return current;
      if(legacy!==null)native.prefSet(k,legacy);
      return legacy;
    },
    setItem(k,v){native.prefSet(k,v);localStorage.setItem(k,v);},
    removeItem(k){native.prefRemove(k);localStorage.removeItem(k);}
  }:localStorage;
  const palettes={"AMOLED Black":["#000000","#151515","#eeeeee"],"Midnight Violet":["#171027","#382657","#c7adff"],"Nord Frost":["#202b38","#35495e","#a9d9ef"]};
  const themeStyle=document.createElement('style');document.head.append(themeStyle);
  function syncTheme(){const p=palettes[storage.getItem('betterstremio.theme')];themeStyle.textContent=p?`#bs-panel,#bs-actions,#bs-wp-panel{background:${p[0]}!important} #bs-panel button,#bs-actions button,#bs-wp-panel button{background:${p[1]}!important;border-color:${p[2]}!important} #bs-panel button:focus,#bs-actions button:focus,#bs-wp-panel button:focus{outline-color:${p[2]}!important}`:'';}
  syncTheme();setInterval(syncTheme,1000);
  const manager=createModManager(BSTV_ENTRIES,{storage,document,window,log:(...x)=>console.log('[BetterStremio TV]',...x)});
  manager.initialize();
  window.BSTVSyncPrefs=()=>manager.syncFromStorage();
  const panel=document.getElementById('bs-panel'),list=document.getElementById('bs-list');
  function render(){
    const old=[...list.querySelectorAll('button,input,select')].indexOf(document.activeElement);
    list.replaceChildren();
    for(const p of manager.snapshot()){
      const row=document.createElement('section');
      const title=document.createElement('strong');title.textContent=p.title;row.append(title);
      const b=document.createElement('button');b.textContent=p.blocked?'Needs TV port':p.enabled?'Disable':'Enable';b.disabled=p.blocked;
      b.onclick=()=>{manager.setEnabled(p.id,!p.enabled);render();};row.append(b);
      if(p.error){const err=document.createElement('small');err.textContent=p.error;row.append(err);}
      for(const f of p.settings){
        const label=document.createElement('label');label.textContent=f.label||f.key;let field;
        if(f.type==='select'){field=document.createElement('select');for(const o of f.options||[]){const op=document.createElement('option');op.textContent=o.label;op.value=o.value;field.append(op);}field.value=f.value;}
        else{field=document.createElement('input');field.type=f.type==='toggle'?'checkbox':f.type==='number'?'number':'text';if(f.type==='toggle')field.checked=Boolean(f.value);else field.value=f.value??'';if(f.min!==undefined)field.min=f.min;if(f.max!==undefined)field.max=f.max;if(f.step!==undefined)field.step=f.step;}
        field.onchange=()=>manager.setSetting(p.id,f.key,f.type==='toggle'?field.checked:f.type==='number'?Number(field.value):field.value);label.append(field);row.append(label);
      }
      list.append(row);
    }
    if(old>=0){const controls=list.querySelectorAll('button,input,select');focus(controls[Math.min(old,controls.length-1)]);}

  }
  const status=document.getElementById('bs-update-status'),update=document.getElementById('bs-update');
  function updateStatus(){if(typeof native.updateStatus==='function')status.textContent='Runtime '+native.runtimeVersion()+' · '+native.updateStatus();}
  update.onclick=()=>{if(typeof native.update==='function'){native.update();updateStatus();}};
  if(mode==='settings'){updateStatus();setInterval(updateStatus,1000);}
  function focus(el){if(!el)return;el.focus();if(el.scrollIntoView)el.scrollIntoView({block:'nearest',inline:'nearest'});}
  window.BSTVOpen=()=>{if(mode!=='settings')return;panel.hidden=false;render();focus(update);};
  const actions=document.createElement('div');actions.id='bs-actions';actions.hidden=true;
  actions.style.cssText='position:fixed;right:5%;bottom:15%;z-index:2147483600;background:#241d35ed;padding:18px;border-radius:14px;display:flex;flex-direction:column;gap:12px;min-width:250px';
  actions.innerHTML='<strong>BetterStremio</strong>';document.body.append(actions);
  const css=document.createElement('style');css.textContent='#bs-actions[hidden]{display:none!important}';document.head.append(css);
  function action(label,fn){const button=document.createElement('button');button.textContent=label;button.onclick=fn;actions.append(button);return button;}
  function closeWatch(){const launch=document.querySelector('#bs-wp-launch');if(launch?.getAttribute('aria-expanded')==='true')launch.click();}
  window.BSTVActions=()=>{
    if(mode!=='player')return;
    closeWatch();actions.replaceChildren();const heading=document.createElement('strong');heading.textContent='BetterStremio';actions.append(heading);
    const watch=document.querySelector('#bs-wp-launch');const skip=document.querySelector('[data-bs-skip-intro] button');
    if(watch){
      action('Watch Party',()=>{actions.hidden=true;watch.click();setTimeout(()=>focus(visibleControls().find(x=>x.closest('#bs-wp-panel')&&!x.classList.contains('wp-close'))||visibleControls()[0]),50);});
      action('Watch Party chat',()=>window.BSTVChatShortcut(false));
    }
    if(skip&&!skip.parentElement.hidden)action('Skip Intro',()=>{skip.click();native.close();});
    if(!watch&&(!skip||skip.parentElement.hidden)){const msg=document.createElement('small');msg.textContent='Enable plugins in Stremio Settings → BetterStremio.';actions.append(msg);}
    action('Back to video',()=>native.close());actions.hidden=false;focus(actions.querySelector('button'));
  };
  window.BSTVChatShortcut=(keyboard=true)=>{
    actions.hidden=true;closeWatch();
    if(typeof window.BSTVWatchChat!=='function'){
      native.hint?.('Enable Watch Party in BetterStremio settings');native.close();return;
    }
    const composing=window.BSTVWatchChat();
    native.chatOpened?.();
    if(composing&&keyboard)window.BSTVRemote('enter');
    else if(!composing)setTimeout(()=>focus(visibleControls().find(x=>x.closest('#bs-wp-panel')&&!x.classList.contains('wp-close'))||visibleControls()[0]),50);
  };
  window.BSTVClose=(hideChat=false)=>{actions.hidden=true;closeWatch();if(hideChat)window.BSTVWatchHideChat?.();const grip=document.querySelector('#bs-wp .wp-drag');if(grip)grip.dataset.tvMoving='no';};
  function visibleControls(){
    let root=mode==='settings'?panel:!actions.hidden?actions:document.querySelector('#bs-wp-panel:not([hidden])')||document.querySelector('#bs-wp .wp-overlay:not([hidden])')||document.body;
    return [...root.querySelectorAll('button,input,select,textarea,[tabindex="0"]')].filter(x=>!x.disabled&&x.tabIndex>=0&&!x.closest('[hidden],[aria-hidden="true"]')&&x.getClientRects().length>0&&getComputedStyle(x).display!=='none'&&getComputedStyle(x).visibility!=='hidden');
  }
  let requestId=0,pendingText=null;
  window.BSTVTextResult=(id,value)=>{
    if(!pendingText||pendingText.id!==id)return;
    const el=pendingText.el;pendingText=null;
    if(!el.isConnected)return;
    el.value=value;el.dispatchEvent(new Event('input',{bubbles:true}));el.dispatchEvent(new Event('change',{bubbles:true}));focus(el);
  };
  window.BSTVRemote=key=>{
    const controls=visibleControls();if(!controls.length)return;
    const current=document.activeElement;let i=controls.indexOf(current);
    if(i<0){focus(controls[0]);return;}
    if(current.classList.contains('wp-drag')){
      if(key==='enter'){
        const moving=current.dataset.tvMoving!=='yes';current.dataset.tvMoving=moving?'yes':'no';
        current.setAttribute('aria-label',moving?'Moving chat: use arrows, press select to finish':'Move chat');return;
      }
      if(current.dataset.tvMoving==='yes'){
        current.dispatchEvent(new KeyboardEvent('keydown',{key:{up:'ArrowUp',down:'ArrowDown',left:'ArrowLeft',right:'ArrowRight'}[key],bubbles:true,cancelable:true}));return;
      }
    }
    if(key==='enter'){
      if(current.tagName==='SELECT'){const j=current.selectedIndex;current.selectedIndex=(j+1)%current.options.length;current.dispatchEvent(new Event('change',{bubbles:true}));}
      else if(current.tagName==='INPUT'&&['text','number','password','email','search','url'].includes(current.type)||current.tagName==='TEXTAREA'){focus(current);
        if(typeof native.editText==='function'){
          const id=String(++requestId);pendingText={id,el:current};
          native.editText(id,current.getAttribute('aria-label')||current.closest('label')?.textContent||current.placeholder||'Enter text',current.value,current.maxLength>0?current.maxLength:1000,current.type==='number');
        }else if(typeof native.keyboard==='function')native.keyboard();}
      else current.click();return;
    }
    if(current.tagName==='SELECT'&&(key==='left'||key==='right')){current.selectedIndex=(current.selectedIndex+current.options.length+(key==='right'?1:-1))%current.options.length;current.dispatchEvent(new Event('change',{bubbles:true}));return;}
    if(key==='left'||key==='right'){
      const r=current.getBoundingClientRect(),cx=r.x+r.width/2,cy=r.y+r.height/2;let target=null,best=Infinity;
      for(const el of controls){if(el===current)continue;const b=el.getBoundingClientRect(),dx=b.x+b.width/2-cx,dy=b.y+b.height/2-cy;const d=key==='left'?-dx:dx;if(d>0&&Math.abs(dy)<Math.max(r.height,b.height)*.7&&d+Math.abs(dy)*4<best){target=el;best=d+Math.abs(dy)*4;}}
      if(target){focus(target);return;}
    }
    const step=key==='up'||key==='left'?-1:1;focus(controls[Math.max(0,Math.min(controls.length-1,i+step))]);
  };
  document.addEventListener('keydown',e=>{
    const key={ArrowUp:'up',ArrowDown:'down',ArrowLeft:'left',ArrowRight:'right',Enter:'enter'}[e.key];
    if(key){e.preventDefault();window.BSTVRemote(key);}
  });
  if(mode==='settings')window.BSTVOpen();
  native.ready?.();
})();
