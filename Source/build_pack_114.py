"""Build a cumulative manager-format patch pack for the exact inspected Stremio 1.14.1 ARM APK."""
from pathlib import Path
import argparse, json, zipfile, io, hashlib, gzip, struct, re, copy
from make_pack import delta,clone_manifest,sha,OLD,NEW
from PIL import Image,ImageDraw
P=Path
ap=argparse.ArgumentParser()
ap.add_argument('--original',type=P,required=True)
ap.add_argument('--rebuilt',type=P,required=True)
ap.add_argument('--base-pack',type=P,required=True)
ap.add_argument('--branding',type=P,required=True)
ap.add_argument('--bridge',type=P,default=P(__file__).parent/'dex/classes.dex')
ap.add_argument('--assets',type=P,default=P(__file__).parent/'assets')
ap.add_argument('--output',type=P,required=True)
ap.add_argument('--version',default='0.2.1')
a=ap.parse_args()
assert re.fullmatch(r'\d+\.\d+\.\d+',a.version)
assert sha(a.original.read_bytes())=='9abcba7a203cbd0297060e73cd3933182ec3bd741fe42104475a992b75e557e0','Wrong exact APK'
assert a.output.resolve()!=a.base_pack.resolve()
with zipfile.ZipFile(a.base_pack) as base, zipfile.ZipFile(a.original) as o,zipfile.ZipFile(a.rebuilt) as p, zipfile.ZipFile(a.output,'w',zipfile.ZIP_DEFLATED,compresslevel=9) as z:
    index=json.loads(base.read('index.json'))
    assert index['format']==1 and index['package']==NEW
    assert tuple(map(int,a.version.split('.')))>tuple(map(int,index['version'].split('.')))
    idx=index.copy();idx['version']=a.version
    # Keep older exact variants usable and bump their marker patch version.
    for entry in base.infolist():
        if entry.filename!='index.json': z.writestr(copy.copy(entry),base.read(entry.filename))
    for variant in idx['variants']:
        for extra in variant['extras']:
            if extra['name']=='assets/betterstremio-tv/apk-release.json':
                m=json.loads(base.read(extra['asset']));m['patchVersion']=a.version
                b=json.dumps(m,separators=(',',':')).encode()
                n='legacy-marker/'+variant['sourceSha256']+'.json';z.writestr(n,b)
                extra.update(asset=n,new=sha(b),size=len(b))
    changes={n:p.read(n) for n in ('classes.dex','classes3.dex')}
    changes['AndroidManifest.xml']=clone_manifest(o.read('AndroidManifest.xml'))
    for n in ['resources.arsc','res/qG.xml']:
        old=o.read(n);new=old.replace(OLD.encode(),NEW.encode()).replace(OLD.encode('utf-16le'),NEW.encode('utf-16le'))
        assert old!=new and len(old)==len(new),n;changes[n]=new
    with zipfile.ZipFile(a.branding) as art:
        changes['res/wH.xml']=art.read('res/drawable/banner.xml')
        for n in ['res/BW.xml','res/0K.xml']:changes[n]=art.read('res/drawable/icon.xml')
    for n in ['res/aC.png','res/9w.png','res/zR.png','res/yn.png','res/8c.png','res/FS.png','res/wb.png','res/RJ.png','res/fO.png','res/o-.png','res/Gc.png']:
        with Image.open(io.BytesIO(o.read(n))) as i:w,h=i.size
        im=Image.new('RGBA',(w,h),(24,20,44,255));d=ImageDraw.Draw(im);cx,cy=w/2,h/2;u=min(w,h)
        d.polygon([(cx-u*.29,cy-u*.29),(cx+u*.30,cy),(cx-u*.29,cy+u*.29)],fill=(150,117,255,255))
        d.rectangle((cx+u*.03,cy-u*.055,cx+u*.29,cy+u*.055),fill='white')
        d.rectangle((cx+u*.106,cy-u*.135,cx+u*.215,cy+u*.135),fill='white')
        b=io.BytesIO();im.save(b,'PNG');changes[n]=b.getvalue()
    src_hash=sha(a.original.read_bytes())
    variant={'abi':'ARM','sourceSha256':src_hash,'stremioVersion':'1.14.1','entries':[],'extras':[]}
    for i,(n,b) in enumerate(changes.items()):
        old=o.read(n);asset=f'v114/delta/{i}.gz';z.writestr(asset,delta(old,b),compress_type=zipfile.ZIP_STORED)
        variant['entries'].append(dict(name=n,patch=asset,old=sha(old),new=sha(b),size=len(b)))
    marker=json.dumps({'version':'0.5.1','abi':'ARM','patchVersion':a.version,'sourceSha256':src_hash},separators=(',',':')).encode()
    extras={'classes4.dex':a.bridge.read_bytes(),'assets/betterstremio-tv/index.html':(a.assets/'index.html').read_bytes(),'assets/betterstremio-tv/settings.json':(a.assets/'settings.json').read_bytes(),'assets/betterstremio-tv/apk-release.json':marker}
    for i,(n,b) in enumerate(extras.items()):
        assert n not in o.namelist();asset=f'v114/extra/{i}';z.writestr(asset,b)
        variant['extras'].append(dict(name=n,asset=asset,new=sha(b),size=len(b)))
    idx['variants'].append(variant)
    z.writestr('index.json',json.dumps(idx,separators=(',',':')))
print('Built',a.output,a.output.stat().st_size)
