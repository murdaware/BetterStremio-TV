import test from 'node:test';
import assert from 'node:assert/strict';
import vm from 'node:vm';
import fs from 'node:fs';
const source=fs.readFileSync(new URL('../runtime/plugins/watch-party.plugin.js',import.meta.url),'utf8');
const TITLE='series:tt0903747', EPISODE=TITLE+':tt0903747:1:1';
const room='ABCDEFGH2345';
const remoteState=(overrides={})=>({title:TITLE,episode:EPISODE,position:100,duration:3500,paused:false,buffering:false,rate:1,...overrides});
const localState=(overrides={})=>({titleKey:TITLE,episodeKey:EPISODE,time:4,duration:3500,paused:true,buffering:false,rate:1,backend:'html',...overrides});

class Element {
  constructor(tag){this.tagName=tag.toUpperCase();this.children=[];this.style={};this.dataset={};this.attrs={};this.events={};this.textContent='';}
  append(...children){for(let c of children){if(typeof c==='string')c=new Element('#text');c.remove();c.parentNode=this;this.children.push(c);}}
  get parentElement(){return this.parentNode;}
  get id(){return this.getAttribute('id');}
  insertBefore(c,b){c.remove();const i=this.children.indexOf(b);if(i<0)throw Error('Reference not a child');c.parentNode=this;this.children.splice(i,0,c);}
  querySelectorAll(s){return this.all().slice(1).filter(n=>s.includes('button')&&(n.tagName==='BUTTON'||n.getAttribute('role')==='button'||n.className?.includes('button-container')));}
  querySelector(s){return this.querySelectorAll(s)[0]||null;}
  remove(){if(this.parentNode){const i=this.parentNode.children.indexOf(this);if(i>=0)this.parentNode.children.splice(i,1);this.parentNode=null;}}
  replaceChildren(...c){for(const child of [...this.children])child.remove();this.append(...c);}
  get lastElementChild(){return this.children.at(-1);}
  setAttribute(k,v){this.attrs[k]=String(v);}
  getAttribute(k){return this.attrs[k]??null;}
  addEventListener(k,fn){this.events[k]=fn;}
  removeEventListener(k){delete this.events[k];}
  fire(k,key){this.events[k]?.({...(typeof key==='object'?key:{key}),stopPropagation(){},preventDefault(){}});}
  focus(){this.fire('focus');}
  blur(){}
  getBoundingClientRect(){const width=310,height=this.dataset.collapsed==='yes'?28:210,left=parseFloat(this.style.left)||952,bottom=720-(parseFloat(this.style.bottom)||90);return {width,height,left,bottom,top:bottom-height,right:left+width};}
  click(){if(!this.disabled)this.fire('click');}
  all(){return [this,...this.children.flatMap(c=>c.all())];}
}

function harness({backend='html',storage={},tv=false}={}){
  let time=1000, state=localState({backend}), interval, disposed=false, seeks=[], pauses=0, plays=0;
  const sockets=[], cleanups=[], routeCallbacks=[], settingCallbacks={}, settings={server:'',name:'Guest'};
  const body=new Element('body');body.classList={contains:c=>tv&&c==='bs-native-player'};
  const win=new Element('window');win.innerWidth=1280;win.innerHeight=720;
  const doc=new Element('document');doc.body=body;doc.createElementNS=(ns,tag)=>new Element(tag);doc.createTextNode=t=>{const e=new Element('#text');e.textContent=t;return e;};
  const location={hash:'#/player/secret/secret/secret/series/tt0903747/tt0903747:1:1'};
  const video={play:async()=>{plays++;state.paused=false;}};
  const nativeProps={duration:3500000,paused:true,onSeekRequested(){},onPauseRequested(){},onPlayRequested(){plays++;state.paused=false;}};
  const stale={memoizedProps:{...nativeProps,onPlayRequested(){throw Error('stale React fiber');}}};
  const topA={},topB={},rootState={current:topB};topA.stateNode=topB.stateNode=rootState;
  stale.return=topA;stale.alternate={memoizedProps:nativeProps,return:topB};
  let bar, actionRow;
  const playerRoot=new Element('div');body.append(playerRoot);
  function rebuildBar(){
    bar?.remove();
    bar=new Element('div');bar.className='control-bar-container-test';bar['__reactFiber$fixture']=stale;
    actionRow=new Element('div');actionRow.className='right-buttons-container-test';bar.append(actionRow);
    for(const title of ['Picture in picture','Playback speed','Cast']){
      const control=new Element('button');control.setAttribute('title',title);actionRow.append(control);
    }
    playerRoot.append(bar);
  }
  rebuildBar();
  playerRoot.querySelector=s=>s==='video'?video:bar;
  class WS {
    constructor(url){this.url=url;this.readyState=0;this.sent=[];sockets.push(this);}
    open(){this.readyState=1;this.onopen?.();}
    send(data){this.sent.push(JSON.parse(data));}
    receive(data){this.onmessage?.({data:JSON.stringify(data)});}
    close(){this.readyState=3;this.onclose?.({code:1000});}
    drop(){this.readyState=3;this.onclose?.({code:1006});}
  }
  const api={
    player:{state:()=>state,seek:t=>{seeks.push(t);state.time=t;return true;},pause:()=>{pauses++;state.paused=true;return true;}},
    routes:{current:()=>location.hash,onChange:fn=>routeCallbacks.push(fn)},
    dom:{create(tag,o={}){const e=new Element(tag);e.className=o.className||'';e.textContent=o.text??'';for(const[k,v]of Object.entries(o.attrs||{}))e.setAttribute(k,v);return e;},
      mount(parent,n){parent.append(n);cleanups.push(()=>n.remove());},query(){return playerRoot;}},
    events:{on(n,k,fn){n.addEventListener(k,fn);cleanups.push(()=>n.removeEventListener(k));}},
    timers:{interval(fn){interval=fn;}},
    addStyle(){},onDispose(fn){cleanups.push(fn);},
    settings:{get:k=>settings[k],set(k,v){settings[k]=v;settingCallbacks[k]?.(v);},onChange(k,fn){settingCallbacks[k]=fn;}},
    storage:{get:(k,fallback)=>storage[k]??fallback,set:(k,v)=>{storage[k]=v;}},
    ui:{toast(){}}
  };
  const plugin=vm.runInNewContext('('+source+'\n)',{document:doc,location,window:win,URL,performance:{now:()=>time},WebSocket:WS,navigator:{clipboard:{writeText:async()=>{}}}});
  plugin.start(api);
  const byText=t=>body.all().find(n=>n.tagName==='BUTTON'&&n.textContent===t);
  const field=p=>body.all().find(n=>n.getAttribute('placeholder')===p);
  const findClass=c=>body.all().find(n=>n.className?.split(' ').includes(c));
  function start(host=false){
    (findClass('wp-native')||findClass('wp-launch')).click();field('https://your-relay.example').value='https://relay.example';field('Display name').value='Test';
    if(host)byText('Create room').click();
    else {field('XXXX-XXXX-XXXX').value=room;byText('Join room').click();}
    const ws=sockets.at(-1);ws.open();
    ws.receive({type:'welcome',protocol:1,room,id:'me',token:'x'.repeat(43),host,members:[{id:'me',name:'Test',online:true,host}],messages:[],
      playback:{type:'state',revision:1,state:host?null:remoteState(),hostOnline:true,ageMs:0}});
    return ws;
  }
  return {body,doc,win,storage,settings,byText,field,findClass,start,sockets,nativeProps,get actionRow(){return actionRow;},rebuildBar,
    get state(){return state;},set state(v){state=v;nativeProps.paused=v?.paused;},
    get seeks(){return seeks;},get pauses(){return pauses;},get plays(){return plays;},
    advance(ms){time+=ms;if(!disposed)interval();},navigate(hash){location.hash=hash;for(const f of routeCallbacks)f();},
    dispose(){disposed=true;for(const f of cleanups.reverse())f();}};
}
const flush=()=>new Promise(resolve=>setImmediate(resolve));
const packet=(revision,overrides)=>({type:'state',revision,state:remoteState(overrides),ageMs:0,hostOnline:true});

test('guest seeks, resumes HTML video, pauses for host and avoids the wrong episode',async()=>{
  const h=harness(),ws=h.start();
  assert.equal(ws.url,'wss://relay.example/ws');
  assert.equal(ws.sent[0].type,'join');
  assert.equal(ws.sent[0].room,room);
  h.advance(700);
  assert.ok(h.seeks[0]>=100.6&&h.seeks[0]<101);
  h.advance(700);await flush();
  assert.equal(h.plays,1);
  ws.receive(packet(2,{paused:true,position:234}));
  h.advance(2100);
  assert.equal(h.state.paused,true);
  assert.equal(h.seeks.at(-1),234);
  const seekCount=h.seeks.length,playCount=h.plays;
  h.state=localState({episodeKey:TITLE+':tt0903747:1:2'});
  ws.receive(packet(3,{paused:false,position:400}));h.advance(3000);await flush();
  assert.equal(h.seeks.length,seekCount);assert.equal(h.plays,playCount);
  assert.match(h.findClass('wp-status').textContent,/same movie or episode/);
  h.state=localState({duration:5000});
  h.advance(500);assert.match(h.findClass('wp-status').textContent,/Different video duration/);
  h.dispose();assert.equal(h.body.all().some(n=>n.id==='bs-wp'||n.id==='bs-wp-launch'),false);assert.equal(ws.sent.at(-1).type,'leave');
});

test('native resume invokes current committed fiber, not the stale one',async()=>{
  const h=harness({backend:'native'});h.start();
  h.advance(700);h.advance(700);await flush();
  assert.equal(h.plays,1);assert.equal(h.state.paused,false);
  h.dispose();
});

test('host sends public IDs and playback state but never sends private route or stream',()=>{
  const h=harness();h.state=localState({paused:false,time:25,streamUrl:'https://secret.invalid'});
  const ws=h.start(true);
  const msg=ws.sent.find(m=>m.type==='state');
  assert.equal(msg.state.position,25);assert.equal(msg.state.episode,EPISODE);
  assert.equal(JSON.stringify(ws.sent).includes('secret'),false);
  h.state.paused=true;h.advance(350);
  assert.equal(ws.sent.filter(m=>m.type==='state').at(-1).state.paused,true);
  h.state=null;h.advance(350);
  assert.equal(ws.sent.filter(m=>m.type==='state').at(-1).state,null);
  h.dispose();
});

test('lost connection resumes same room with token; follow off prevents seek',async()=>{
  const h=harness(),ws=h.start();
  const check=h.body.all().find(n=>n.getAttribute('type')==='checkbox');
  check.checked=false;check.fire('change');
  ws.drop();h.advance(1200);
  const second=h.sockets.at(-1);assert.notEqual(second,ws);second.open();
  assert.equal(second.sent[0].type,'resume');assert.equal(second.sent[0].room,room);
  assert.equal(second.sent[0].token,'x'.repeat(43));
  second.receive({type:'welcome',protocol:1,room,id:'me',token:'x'.repeat(43),host:false,members:[],messages:[],
    playback:packet(2,{position:300})});
  h.advance(3000);await flush();
  assert.equal(h.seeks.length,0);assert.equal(h.plays,0);
  h.dispose();
});

test('native launcher integrates with action row and remounts when React replaces controls',()=>{
  const h=harness();
  const launch=h.findClass('wp-native');
  assert.equal(launch.parentNode,h.actionRow);
  assert.equal(h.actionRow.children.at(-1),launch);
  assert.equal(launch.getAttribute('aria-label'),'Watch Party');
  launch.click();assert.equal(h.findClass('wp-panel').hidden,false);
  h.rebuildBar();h.advance(350);
  assert.equal(launch.parentNode,h.actionRow);
  assert.equal(h.body.all().filter(n=>n.id==='bs-wp-launch').length,1);
  h.navigate('#/discover');
  assert.equal(launch.className,'wp-launch');
  assert.equal(launch.parentNode.id,'bs-wp');
  h.navigate('#/player/test');
  assert.equal(launch.parentNode,h.actionRow);
  h.dispose();assert.equal(h.body.all().some(n=>n.id==='bs-wp-launch'),false);
});

test('playback chat is independent of settings panel; can hide it and return to lobby chat',()=>{
  const h=harness(),ws=h.start(true);
  let chat=h.findClass('wp-overlay');
  assert.equal(chat.parentNode.id,'bs-wp');
  assert.equal(chat.hidden,false);
  assert.equal(h.findClass('wp-panel').hidden,true);
  ws.receive({type:'chat',id:'msg1',from:'other',name:'Other',text:'Hello!'});
  assert.equal(h.findClass('wp-message').children[0].textContent,'Other: ');
  assert.ok(h.findClass('wp-message').children[0].style.color);
  h.field('Message…').value='Test message';h.field('Message…').fire('keydown','Enter');
  assert.deepEqual(ws.sent.at(-1),{type:'chat',text:'Test message'});
  h.findClass('wp-native').click();
  h.byText('Hide chat').click();assert.equal(chat.hidden,true);
  h.byText('Show chat').click();assert.equal(chat.hidden,false);
  h.navigate('#/discover');
  assert.equal(chat.className,'wp-chat-section');assert.notEqual(chat.parentNode.id,'bs-wp');
  h.navigate('#/player/test');assert.equal(chat.parentNode.id,'bs-wp');
  h.byText('End party').click();assert.equal(chat.hidden,true);
  h.dispose();
});

test('idle composer fades; mouse interaction restores it; drafts never disappear',()=>{
  const h=harness();h.start(true);
  const composer=h.findClass('wp-chat-row'),input=h.field('Message…');
  assert.equal(composer.dataset.idle,'no');
  h.advance(5100);assert.equal(composer.dataset.idle,'yes');assert.equal(input.tabIndex,-1);
  h.findClass('wp-overlay').fire('pointermove');assert.equal(composer.dataset.idle,'no');assert.equal(input.tabIndex,0);
  input.value='draft';input.fire('input');h.advance(5500);assert.equal(composer.dataset.idle,'no');
  input.value='';input.fire('input');h.advance(5100);assert.equal(composer.dataset.idle,'yes');
  h.findClass('wp-compose').click();assert.equal(composer.dataset.idle,'no');
  h.dispose();
});
test('collapse hides chat content but leaves controls and restores history; lobby unaffected',()=>{
  const h=harness(),ws=h.start(true);
  const collapse=h.findClass('wp-collapse'),log=h.findClass('wp-chat'),composer=h.findClass('wp-chat-row');
  collapse.click();assert.equal(log.hidden,true);assert.equal(composer.hidden,true);assert.equal(collapse.getAttribute('aria-expanded'),'false');
  ws.receive({type:'chat',id:'new',from:'other',name:'Other',text:'Saved'});
  assert.equal(h.findClass('wp-message').children[1].textContent,'Saved');assert.equal(collapse.dataset.unread,'yes');
  collapse.click();assert.equal(log.hidden,false);assert.equal(composer.hidden,false);assert.equal(collapse.getAttribute('aria-expanded'),'true');assert.equal(collapse.dataset.unread,'no');
  collapse.click();h.navigate('#/discover');assert.equal(log.hidden,false);assert.equal(composer.hidden,false);
  h.navigate('#/player/test');assert.equal(log.hidden,true);h.findClass('wp-compose').click();assert.equal(log.hidden,false);
  h.dispose();
});
test('drag, keyboard movement, resize clamping and saved position',()=>{
  const h=harness();h.start(true);
  const chat=h.findClass('wp-overlay'),handle=h.findClass('wp-drag');
  handle.fire('pointerdown',{button:0,pointerId:7,clientX:1000,clientY:500});
  h.doc.fire('pointermove',{pointerId:7,clientX:400,clientY:300});
  assert.equal(chat.style.left,'352px');assert.equal(chat.style.bottom,'290px');
  h.doc.fire('pointerup',{pointerId:7});
  assert.ok(h.storage.chatPosition.x>0&&h.storage.chatPosition.y>0);
  handle.fire('keydown','ArrowLeft');assert.equal(chat.style.left,'336px');
  handle.fire('pointerdown',{button:0,pointerId:8,clientX:400,clientY:300});
  h.doc.fire('pointermove',{pointerId:8,clientX:-5000,clientY:-5000});h.doc.fire('pointerup',{pointerId:8});
  assert.equal(chat.style.left,'8px');assert.equal(chat.style.bottom,'502px');
  h.win.innerHeight=400;h.win.fire('resize');assert.equal(chat.style.bottom,'182px');
  h.navigate('#/discover');assert.equal(chat.style.left,'');
  h.navigate('#/player/test');assert.equal(chat.dataset.customPosition,'yes');
  const saved={...h.storage};h.dispose();
  const h2=harness({storage:saved});h2.start(true);
  assert.equal(h2.findClass('wp-overlay').style.left,'8px');
  h2.dispose();
});

test('TV shortcut opens chat from home, keeps the same room across navigation and hides without leaving',()=>{
  const h=harness({tv:true});
  h.state=null;h.navigate('#/home');
  assert.equal(h.win.BSTVWatchChat(),false);assert.equal(h.findClass('wp-panel').hidden,false);
  h.field('https://your-relay.example').value='https://relay.example';
  h.byText('Create room').click();
  const ws=h.sockets[0];ws.open();
  ws.receive({type:'welcome',protocol:1,room,id:'me',token:'x'.repeat(43),host:true,members:[{id:'me',name:'Test',online:true,host:true}],messages:[],playback:{state:null,revision:1,hostOnline:true}});
  assert.equal(h.win.BSTVWatchChat(),true);assert.equal(h.findClass('wp-panel').hidden,true);
  assert.equal(h.findClass('wp-overlay').hidden,false);h.win.BSTVWatchHideChat();assert.equal(h.findClass('wp-overlay').hidden,true);
  h.navigate('#/player/tv');h.state=localState();h.advance(350);
  h.win.BSTVWatchChat();h.field('Message…').value='From player';h.field('Message…').fire('keydown','Enter');
  assert.deepEqual(ws.sent.at(-1),{type:'chat',text:'From player'});
  h.state=null;h.navigate('#/home');h.advance(350);
  h.win.BSTVWatchChat();h.field('Message…').value='From home';h.field('Message…').fire('keydown','Enter');
  assert.deepEqual(ws.sent.at(-1),{type:'chat',text:'From home'});
  assert.equal(h.sockets.length,1);assert.equal(ws.sent.some(x=>x.type==='leave'),false);
  h.win.BSTVWatchHideChat();assert.equal(h.findClass('wp-overlay').hidden,true);
  h.dispose();assert.equal(h.win.BSTVWatchChat,undefined);
});
