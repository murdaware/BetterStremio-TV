"""Plugin behavior in a real headless Chromium with a mocked TV-native bridge."""
from pathlib import Path
from playwright.sync_api import sync_playwright
import json
path=Path(__file__).parent/'assets/index.html'
with sync_playwright() as p:
 browser=p.chromium.launch(executable_path='/usr/bin/chromium',headless=True,args=['--no-sandbox'])
 page=browser.new_page(viewport={'width':1280,'height':720})
 errors=[];page.on('pageerror',lambda e:errors.append(str(e)))
 page.add_init_script("""window.calls=[];window.edits=[];window.prefs={
 'betterstremio.preferences.v2':JSON.stringify({'plugin:watch-party.plugin.js':true,'plugin:skip-intro.plugin.js':true})};
 window.WebSocket=class{constructor(url){this.url=url;this.readyState=0;setTimeout(()=>{this.readyState=1;this.onopen?.()},10)}
 send(raw){let m=JSON.parse(raw);if(m.type==='create'||m.type==='join')setTimeout(()=>this.onmessage?.({data:JSON.stringify({type:'welcome',protocol:1,room:'ABCDEFGHJKLM',token:'a'.repeat(43),id:'host',host:true,members:[{id:'host',name:'Fire TV',online:true}],messages:[],playback:{state:null,revision:0}})}),10)}
 close(){this.readyState=3}};
 window.BSNative={mode:()=> 'player',state:()=>JSON.stringify({titleKey:'series:tt0903747',episodeKey:'series:tt0903747:tt0903747:1:1',type:'series',duration:1800,time:0,paused:false,buffering:false,rate:1}),
 command:(...a)=>{calls.push(a);return true},introGet:()=>JSON.stringify({status:200,body:JSON.stringify({imdb_id:'tt0903747',is_movie:false,media_type:'tv',season:1,episode:1,intro:{start_sec:5,end_sec:65,confidence:.95}})}),close:()=>window.BSTVClose(),prefGet:k=>prefs[k]??null,prefSet:(k,v)=>prefs[k]=v,prefRemove:k=>delete prefs[k],editText:(...a)=>edits.push(a),inPlayer:()=>true};""")
 page.goto(path.resolve().as_uri())
 page.wait_for_function("!!window.BSTVActions && !!document.querySelector('[data-bs-skip-intro] button')")
 page.wait_for_function("!document.querySelector('[data-bs-skip-intro] button').parentElement.hidden")
 page.evaluate("BSTVActions()")
 assert page.locator('#bs-actions button',has_text='Watch Party').count()>=1
 page.locator('#bs-actions button',has_text='Skip Intro').click()
 assert page.evaluate('calls[0][0]')=='seek' and page.evaluate('calls[0][1]')==65
 page.evaluate('BSTVActions()')
 page.locator('#bs-actions button',has_text='Watch Party').first.click()
 relay=page.locator('#bs-wp-panel input[placeholder="https://your-relay.example"]')
 relay.focus();page.evaluate("BSTVRemote('enter')")
 assert page.evaluate('edits[0][1]')=='Relay URL'
 page.evaluate("BSTVTextResult(edits[0][0],'https://example.invalid/relay')")
 assert relay.input_value()=='https://example.invalid/relay'
 page.locator('#bs-wp-panel button',has_text='Create room').click()
 page.wait_for_function("document.querySelector('#bs-wp-panel .wp-code')?.textContent==='ABCD-EFGH-JKLM'")
 page.locator('#bs-wp-panel button',has_text='Open chat').click()
 assert page.locator('#bs-wp .wp-overlay').is_visible()
 grip=page.locator('#bs-wp .wp-drag');grip.focus()
 page.evaluate("BSTVRemote('enter');BSTVRemote('left')")
 assert page.locator('#bs-wp .wp-overlay').get_attribute('data-custom-position')=='yes'
 page.evaluate("BSTVRemote('enter');BSTVClose(true)")
 assert not page.locator('#bs-wp .wp-overlay').is_visible()
 assert not errors,errors
 print('PASS: Skip Intro command, Watch Party room, relay keyboard, chat visibility and remote movement; real browser DOM and simulated native TV API')
 browser.close()
