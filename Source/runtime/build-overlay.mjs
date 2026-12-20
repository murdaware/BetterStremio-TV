import fs from 'node:fs';
import path from 'node:path';
import {fileURLToPath} from 'node:url';
import vm from 'node:vm';
const dir=path.dirname(fileURLToPath(import.meta.url));
let toolkit=fs.readFileSync(path.join(dir,'toolkit.mjs'),'utf8').replace('export function','function');
const a=toolkit.indexOf('  function playerControl(){'),b=toolkit.indexOf('  async function nativeCall',a);
if(a<0||b<0)throw Error('Toolkit version incompatible');
toolkit=toolkit.slice(0,a)+`  function playerState(){return win.__bstvPlayer.state();}
  function playerSeek(secs){return win.__bstvPlayer.seek(secs);}
  function playerPause(){return win.__bstvPlayer.pause();}
  function playerPlay(){return win.__bstvPlayer.play();}
`+toolkit.slice(b);
toolkit=toolkit.replace('state:playerState,seek:playerSeek,pause:playerPause','state:playerState,seek:playerSeek,pause:playerPause,play:playerPlay');
toolkit=toolkit.replace(/  async function nativeCall[^\n]+/,'  async function nativeCall(){throw Error("Desktop IPC is not available on TV");}');
const manager=fs.readFileSync(path.join(dir,'manager.mjs'),'utf8').replace(/^import[^\n]+\n/,'').replace('export function','function');
const entries=[],settings=[];
for(const name of fs.readdirSync(path.join(dir,'plugins')).filter(x=>x.endsWith('.plugin.js')).sort()){
 const source=fs.readFileSync(path.join(dir,'plugins',name),'utf8').trim().replace(/;\s*$/,'');
 const title=source.match(/@name\s+([^\r\n*]+)/)?.[1].trim()||name;
 new vm.Script('('+source+'\n)');
 const error=name==='auto-pick-source.plugin.js'?'Desktop DOM-based plugin: needs a native stream-list adapter.':'';
 const schema=vm.runInNewContext('('+source+'\n)',Object.create(null),{timeout:1000}).settings||[];
 const version=source.match(/@version\s+([^\r\n*]+)/)?.[1].trim()||"";
 settings.push({version,id:'plugin:'+name,title,error,fields:schema});
 entries.push('{'+JSON.stringify({id:'plugin:'+name,kind:'plugin',name,title,defaultEnabled:false,error}).slice(1,-1)+',factory:()=>('+source+'\n)}');
}
const code=[toolkit,manager,'const BSTV_ENTRIES=['+entries.join(',')+'];',fs.readFileSync(path.join(dir,'overlay.js'),'utf8')].join('\n');
new vm.Script(code);
const html=`<!doctype html><html><head><meta name="viewport" content="width=device-width,initial-scale=1"><meta http-equiv="Content-Security-Policy" content="default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; connect-src https: wss:; img-src data: https:; frame-src 'none'; object-src 'none'; base-uri 'none'; form-action 'none'"><style>body{margin:0;background:transparent;color:white;font:18px system-ui}button,input,select{font:inherit;color:white;background:#332c40;border:1px solid #a48de7;border-radius:8px;padding:9px}button:focus-visible,input:focus-visible,select:focus-visible{outline:4px solid #c7adff}#bs-panel{position:fixed;inset:0;overflow:auto;background:#1c1829;padding:24px;z-index:2147483647;box-sizing:border-box}html,body{width:100%;height:100%}button:focus,input:focus,select:focus{outline:4px solid #c7adff;outline-offset:2px;background:#564879}#bs-update-status{font-size:14px;max-width:230px}body.bs-native-player #bs-wp-launch{display:none!important}#bs-panel[hidden]{display:none}#bs-panel header{display:flex;align-items:center;gap:15px}#bs-panel header strong{flex:1;font-size:24px}#bs-list>section{border-top:1px solid #676070;padding:12px;display:grid;grid-template-columns:1fr auto;gap:10px}#bs-list small,#bs-list label{grid-column:1/-1}#bs-list label{display:flex;gap:12px;justify-content:space-between}#bs-list small{color:#e2c3a2}</style></head><body><div id="bs-panel" hidden><header><strong>BetterStremio TV</strong><button id="bs-update">Check for updates</button><span id="bs-update-status" aria-live="polite"></span></header><div id="bs-list"></div></div><script>${code.replace(/<\/script/gi,'<\\/script')}</script></body></html>`;
fs.mkdirSync(path.join(dir,'../assets'),{recursive:true});
fs.writeFileSync(path.join(dir,'../assets/index.html'),html);
const version=JSON.parse(fs.readFileSync(path.join(dir,'release.json'),'utf8')).version;
if(!/^\d+\.\d+\.\d+$/.test(version))throw Error('Invalid TV runtime version');
fs.writeFileSync(path.join(dir,'../BetterStremio-TV-Runtime.json'),JSON.stringify({version,bridgeProtocol:3,html,settings}));
fs.writeFileSync(path.join(dir,'../assets/settings.json'),JSON.stringify(settings));
console.log('Built TV overlay, '+entries.length+' plugin entries.');
