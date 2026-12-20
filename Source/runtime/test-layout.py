from pathlib import Path
import os
from playwright.sync_api import sync_playwright

html=(Path(__file__).resolve().parent.parent/"assets/index.html").read_text()
init=r"""
const prefs=new Map([['betterstremio.preferences.v2',JSON.stringify({'plugin:watch-party.plugin.js':true})]]);
window.BSNative={mode:()=>'player',state:()=>JSON.stringify({type:'movie',titleKey:'movie:tt1234567',episodeKey:'movie:tt1234567',duration:1800,time:10,paused:false,buffering:false,rate:1}),prefGet:k=>prefs.get(k)??null,prefSet:(k,v)=>prefs.set(k,v),prefRemove:k=>prefs.delete(k),command:()=>true,close:()=>window.BSTVClose(),editText:(...args)=>window.editArgs=args};
window.WebSocket=class{
 constructor(url){this.url=url;this.readyState=0;setTimeout(()=>{this.readyState=1;this.onopen?.()},20);}
 send(raw){const m=JSON.parse(raw);if(m.type==='create'||m.type==='join'){setTimeout(()=>this.onmessage?.({data:JSON.stringify({type:'welcome',protocol:1,room:'ABCDEFGHJKLM',token:'a'.repeat(43),id:'host',host:true,members:[{id:'host',name:'Fire TV',online:true}],messages:[],playback:{state:null,revision:0}})}),20);}}
 close(){this.readyState=3;}
};
"""
with sync_playwright() as p:
 browser=p.chromium.launch(executable_path=os.getenv('PLAYWRIGHT_CHROMIUM_EXECUTABLE'),headless=True,args=['--no-sandbox'])
 for width,height in [(720,405),(960,540),(1280,720)]:
  page=browser.new_page(viewport={"width":width,"height":height})
  errors=[];page.on('pageerror',lambda e:errors.append(str(e)))
  page.add_init_script(init)
  page.route('https://betterstremio.invalid/**',lambda route:route.fulfill(status=200,content_type='text/html',body=html))
  page.goto('https://betterstremio.invalid/')
  page.wait_for_selector('#bs-wp-launch',state='attached')
  page.evaluate('BSTVActions()');page.get_by_role('button',name='Watch Party',exact=True).last.click()
  panel=page.locator('#bs-wp-panel')
  panel.wait_for()
  assert panel.evaluate("e=>getComputedStyle(e).display")=='block'
  rect=panel.bounding_box()
  assert 0<=rect['x'] and 0<=rect['y'] and rect['x']+rect['width']<=width+1 and rect['y']+rect['height']<=height+1,(width,height,rect)
  assert panel.evaluate('e=>e.scrollWidth<=e.clientWidth+1')
  relay=panel.get_by_placeholder('https://your-relay.example')
  assert relay.bounding_box()['width']>200
  relay.focus();page.evaluate("BSTVRemote('enter')")
  assert page.evaluate('editArgs[1]')=='Relay URL'
  page.evaluate("BSTVTextResult(editArgs[0], 'https://relay.example')")
  if width==960:page.screenshot(path='/tmp/bstv-lobby.png')
  panel.get_by_role('button',name='Create room').click()
  panel.get_by_role('button',name='Open chat').wait_for()
  assert panel.is_visible()
  assert panel.get_by_text('ABCD-EFGH-JKLM').is_visible()
  if width==960:page.screenshot(path='/tmp/bstv-room.png')
  panel.get_by_role('button',name='Open chat').click()
  chat=page.locator('#bs-wp .wp-overlay')
  assert chat.is_visible() and not panel.is_visible()
  assert chat.evaluate('e=>getComputedStyle(e).backgroundColor')=='rgba(0, 0, 0, 0)'
  grip=chat.get_by_role('button',name='Move chat');grip.focus()
  page.evaluate("BSTVRemote('enter');BSTVRemote('left');BSTVRemote('enter')")
  assert page.evaluate("document.querySelector('.wp-overlay').dataset.customPosition")=='yes'
  page.evaluate('BSTVActions()')
  page.get_by_role('button',name='Watch Party chat',exact=True).click()
  assert chat.get_by_role('textbox',name='Chat message').evaluate('e=>e===document.activeElement')
  assert not errors,errors
  print(f'PASS {width}x{height}: lobby fits, room stays visible, keyboard entry, transparent chat, remote move, reopen chat')
  page.close()
 browser.close()
