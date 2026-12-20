const {JSDOM,VirtualConsole}=require('jsdom');
const fs=require('fs'),assert=require('assert/strict');
const wait=ms=>new Promise(r=>setTimeout(r,ms));
(async()=>{
 const errors=[],calls=[],edits=[];let checks=0; const nativePrefs=new Map();
 const vc=new VirtualConsole();vc.on('jsdomError',e=>errors.push(e.message));
 function create(mode,prefs={}){
  return new JSDOM(fs.readFileSync('assets/index.html','utf8'),{url:'https://betterstremio.invalid/',runScripts:'dangerously',pretendToBeVisual:true,virtualConsole:vc,beforeParse(w){
    w.WebSocket=class {
      constructor(url){this.url=url;this.readyState=0;w.setTimeout(()=>{this.readyState=1;this.onopen?.()},10);}
      send(raw){const m=JSON.parse(raw);if(m.type==='create'||m.type==='join')w.setTimeout(()=>this.onmessage?.({data:JSON.stringify({type:'welcome',protocol:1,room:'ABCDEFGHJKLM',token:'a'.repeat(43),id:'host',host:true,members:[{id:'host',name:'Fire TV',online:true}],messages:[],playback:{state:null,revision:0}})}),10);}
      close(){this.readyState=3;}
    };
    w.Response=Response;w.fetch=()=>Promise.reject(Error('Unexpected network call'));w.matchMedia=()=>({matches:false});
    w.HTMLElement.prototype.getClientRects=function(){return this.closest('[hidden]')?[]:[{x:0,y:0,width:100,height:30}];};
    w.HTMLElement.prototype.getBoundingClientRect=function(){return {x:0,y:0,width:100,height:30};};
    for(const [key,value] of Object.entries(prefs))w.localStorage.setItem(key,value);
    w.BSNative={mode:()=>mode,state:()=>mode==='player'?JSON.stringify({titleKey:'series:tt0903747',episodeKey:'series:tt0903747:tt0903747:1:1',type:'series',duration:1800,time:0,paused:false,buffering:false,rate:1}):'null',
      command:(...a)=>{calls.push(a);return true;},introGet:()=>JSON.stringify({status:200,body:JSON.stringify({imdb_id:'tt0903747',is_movie:false,media_type:'tv',season:1,episode:1,intro:{start_sec:5,end_sec:65,confidence:.95}})}),close:()=>w.BSTVClose(),
      update:()=>checks++,updateStatus:()=>'Test status',runtimeVersion:()=>'0.5.0',keyboard:()=>{},prefGet:k=>nativePrefs.get(k)??null,prefSet:(k,v)=>nativePrefs.set(k,v),prefRemove:k=>nativePrefs.delete(k),editText:(...args)=>edits.push(args)};
  }});
 }
 const settings=create('settings');let player;
 try{
   const w=settings.window,d=w.document;
   assert.equal(d.activeElement.id,'bs-update');
   w.BSTVRemote('enter');assert.equal(checks,1);
   w.BSTVRemote('down');
   assert.equal(d.activeElement.textContent,'Enable');w.BSTVRemote('enter');
   const rows=()=>[...d.querySelectorAll('#bs-list section')];
   const find=name=>rows().find(x=>x.querySelector('strong').textContent.includes(name));
   assert(find('Auto Pick Source').querySelector('button').disabled);
   assert.equal(find('Skip Intro').querySelector('button').textContent,'Disable');
   find('Watch Party').querySelector('button').click();
   const prefs={};for(let i=0;i<w.localStorage.length;i++){const k=w.localStorage.key(i);prefs[k]=w.localStorage.getItem(k);}
   player=create('player',prefs);const p=player.window,q=p.document;
   assert(q.getElementById('bs-panel').hidden,'No settings in player');
   await wait(1000);
   const skip=q.querySelector('[data-bs-skip-intro] button');assert(skip&&!skip.parentElement.hidden);
   p.BSTVActions();assert.equal(q.activeElement.textContent,'Watch Party');
   p.BSTVRemote('down');assert.equal(q.activeElement.textContent,'Skip Intro');p.BSTVRemote('enter');
   assert.equal(calls[0][0],'seek');assert.equal(calls[0][1],65);
   p.BSTVActions();p.BSTVRemote('enter');await wait(100);
   assert([...q.querySelectorAll('#bs-wp button')].some(x=>x.textContent==='Create room'));
   const relay=q.querySelector('#bs-wp-panel input[placeholder="https://your-relay.example"]');
   relay.focus();p.BSTVRemote('enter');assert.equal(edits.length,1);
   assert.equal(edits[0][1],'Relay URL');assert.equal(edits[0][3],300);
   p.BSTVTextResult(edits[0][0],'https://example.invalid/relay');assert.equal(relay.value,'https://example.invalid/relay');
   assert.equal(q.activeElement,relay);
   assert.equal(JSON.parse(nativePrefs.get('betterstremio.preferences.v2'))['plugin:watch-party.plugin.js'],true);
   const modal=q.getElementById('bs-wp-panel');
   assert.equal(p.getComputedStyle(modal).display,'block');
   assert.equal(p.getComputedStyle(modal).position,'absolute');
   const createBtn=[...modal.querySelectorAll('button')].find(b=>b.textContent==='Create room');createBtn.click();await wait(150);
   assert(!modal.hidden,'TV stays on room management after connecting');
   assert.equal(modal.querySelector('.wp-code').textContent,'ABCD-EFGH-JKLM');
   [...modal.querySelectorAll('button')].find(b=>b.textContent==='Open chat').click();
   const chat=q.querySelector('#bs-wp .wp-overlay');
   assert(modal.hidden&&!chat.hidden);
   assert.equal(q.activeElement.getAttribute('aria-label'),'Chat message');
   const grip=chat.querySelector('.wp-drag');grip.focus();p.BSTVRemote('enter');assert.equal(grip.dataset.tvMoving,'yes');
   p.BSTVRemote('left');assert.equal(chat.dataset.customPosition,'yes');p.BSTVRemote('enter');assert.equal(grip.dataset.tvMoving,'no');
   assert.deepEqual(errors,[]);
   const release=JSON.parse(fs.readFileSync('BetterStremio-TV-Runtime.json','utf8'));
   assert.equal(release.version,'0.5.0');assert.equal(release.bridgeProtocol,3);assert.equal(release.html,fs.readFileSync('assets/index.html','utf8'));
   assert(release.settings.find(x=>x.id==='plugin:watch-party.plugin.js').fields.some(x=>x.key==='server'));
   console.log('PASS: TV modal style, room management, transparent chat, remote movement, native keyboard round-trip, shared preferences, native key simulation moves focus, toggles Skip Intro, checks updates, persists plugin settings, opens player actions, seeks to 65s and opens Watch Party lobby; runtime asset exact HTML.');
 }finally{settings.window.close();if(player)player.window.close();}
})().catch(e=>{console.error(e);process.exitCode=1;});
