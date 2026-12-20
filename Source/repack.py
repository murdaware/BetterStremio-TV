"""Refresh 1.14.1 runtime/bridge extras without rebuilding unchanged APK deltas."""
import hashlib,json,sys,zipfile,gzip,struct,io
from PIL import Image
from pathlib import Path
base,out,version=sys.argv[1:]; root=Path(__file__).resolve().parent
with zipfile.ZipFile(base) as src:
    idx=json.loads(src.read('index.json'))
    assert tuple(map(int,version.split('.')))>tuple(map(int,idx['version'].split('.')))
    idx['version']=version
    replacements={}
    for v in idx['variants']:
        for e in v['extras']:
            name=e['name']; data=None
            if name.endswith('/apk-release.json'):
                marker=json.loads(src.read(e['asset']));marker['patchVersion']=version
                data=json.dumps(marker,separators=(',',':')).encode()
            elif v['stremioVersion']=='1.14.1':
                if name.endswith('/index.html'): data=(root/'assets/index.html').read_bytes()
                elif name.endswith('/settings.json'): data=(root/'assets/settings.json').read_bytes()
                elif name=='classes4.dex': data=(root/'dex/classes.dex').read_bytes()
            if data is not None:
                asset='updates/'+v['sourceSha256']+'/'+name.rsplit('/',1)[-1]
                replacements[asset]=data
                e.update(asset=asset,new=hashlib.sha256(data).hexdigest(),size=len(data))
    icon=Image.open(root/'assets/launcher-icon.png').convert('RGBA')
    sizes=dict(zip(['res/9w.png','res/zR.png','res/yn.png','res/8c.png','res/FS.png','res/wb.png','res/RJ.png','res/fO.png','res/o-.png','res/Gc.png'],[48,48,72,72,96,96,144,144,192,192]))
    for v in idx['variants']:
        for e in v['entries']:
            name=e['name']
            if name in ('res/BW.xml','res/0K.xml'):
                data=(root/'assets/launcher-icon.xml.bin').read_bytes()
            elif name in sizes:
                size=sizes[name];buf=io.BytesIO();icon.resize((size,size),Image.Resampling.LANCZOS).save(buf,'PNG');data=buf.getvalue()
            else: continue
            asset='branding/'+v['sourceSha256']+'/'+name.rsplit('/',1)[-1]+'.gz'
            replacements[asset]=gzip.compress(b'BSDP1'+struct.pack('>I',len(data))+b'L'+struct.pack('>I',len(data))+data+b'E',mtime=0)
            e.update(patch=asset,new=hashlib.sha256(data).hexdigest(),size=len(data))
    refs={e[k] for v in idx['variants'] for group,k in [('entries','patch'),('extras','asset')] for e in v[group]}
    with zipfile.ZipFile(out,'w',zipfile.ZIP_DEFLATED) as dst:
        for asset in sorted(refs): dst.writestr(asset,replacements[asset] if asset in replacements else src.read(asset))
        dst.writestr('index.json',json.dumps(idx,separators=(',',':')))
with zipfile.ZipFile(out) as z:
    assert z.testzip() is None
    for v in idx['variants']:
        for e in v['extras']:
            b=z.read(e['asset']);assert len(b)==e['size'] and hashlib.sha256(b).hexdigest()==e['new']
print('Built and verified',out,version)
