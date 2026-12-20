"""Create a small, exact-hash patch pack from original APKs and locally patched DEX."""
from pathlib import Path
import argparse, gzip, hashlib, io, json, struct, sys, zipfile
ROOT=Path(__file__).resolve().parent
sys.path.insert(0,str(ROOT))
from manifest_patch import chunks,pool_strings,encode_pool,P,U
OLD='com.stremio.one'; NEW='com.bstremio.tv'
def sha(b):return hashlib.sha256(b).hexdigest()
def clone_manifest(b):
 parts=list(chunks(b)); strings=[s.replace(OLD,NEW) for s in pool_strings(parts[0][1])]
 label=len(strings);strings.append('BetterStremio')
 result=[encode_pool(strings)]
 for typ,c in parts[1:]:
  if typ==0x102 and strings[U('I',c,20)[0]]=='application':
   c=bytearray(c); count=U('H',c,28)[0]
   for i in range(count):
    o=36+i*20
    if strings[U('I',c,o+4)[0]]=='label':
     c[o+8:o+20]=P('IHBBI',label,8,0,3,label);break
   else:raise ValueError('No application label')
  result.append(c)
 data=b''.join(result);return P('HHI',3,8,len(data)+8)+data
def delta(old,new):
 # Compact copy/literal format. A fixed aligned block index finds moved DEX ranges.
 block=32
 table={}
 for i in range(0,len(old)-block+1,block):
  k=old[i:i+block]
  if k not in table:table[k]=i
 out=io.BytesIO();out.write(b'BSDP1'+struct.pack('>I',len(new)))
 pos=0;lit=0
 def emit_literal(a,b):
  if b>a:out.write(b'L'+struct.pack('>I',b-a)+new[a:b])
 while pos+block<=len(new):
  offset=table.get(new[pos:pos+block])
  if offset is None:pos+=1;continue
  n=block;limit=min(len(old)-offset,len(new)-pos)
  while n+256<=limit and old[offset+n:offset+n+256]==new[pos+n:pos+n+256]:n+=256
  while n<limit and old[offset+n]==new[pos+n]:n+=1
  emit_literal(lit,pos);out.write(b'C'+struct.pack('>II',offset,n));pos+=n;lit=pos
 emit_literal(lit,len(new));out.write(b'E')
 return gzip.compress(out.getvalue(),compresslevel=9,mtime=0)
def main():
 ap=argparse.ArgumentParser();ap.add_argument('--original-dir',type=Path,default=ROOT.parent/'tv-inspect');ap.add_argument('--patched-dir',type=Path,default=ROOT.parent/'tv-v05');ap.add_argument('--classes5',type=Path,default=ROOT/'work/classes5.dex');ap.add_argument('--bridge',type=Path,default=ROOT/'bridge/dex/classes.dex');ap.add_argument('--branding',type=Path,default=ROOT/'work/branding.apk');ap.add_argument('--output',type=Path,default=ROOT/'assets/BetterStremio-TV-PatchPack.zip');ap.add_argument('--native-version',default='0.5.0');ap.add_argument('--version',default='0.1.0');a=ap.parse_args()
 variants=[]; common={}
 a.output.parent.mkdir(parents=True,exist_ok=True)
 with zipfile.ZipFile(a.output,'w',zipfile.ZIP_DEFLATED,compresslevel=9) as z:
  for abi in ['ARM','ARM64']:
   orig=a.original_dir/('stremio-tv-'+abi.lower()+'.apk'); patched=a.patched_dir/('BetterStremio-TV-v'+a.native_version+'-'+abi+'.apk')
   with zipfile.ZipFile(orig) as o,zipfile.ZipFile(patched) as p:
    changed={'classes5.dex':a.classes5.read_bytes(),'classes6.dex':p.read('classes6.dex'),'AndroidManifest.xml':clone_manifest(p.read('AndroidManifest.xml'))}
    for n in ['resources.arsc','res/qG.xml']:
     raw=o.read(n);changed[n]=raw.replace(OLD.encode(),NEW.encode()).replace(OLD.encode('utf-16le'),NEW.encode('utf-16le'))
     assert changed[n]!=raw and len(changed[n])==len(raw)
    # Replace launcher artwork with original BetterStremio branding while retaining resource IDs.
    with zipfile.ZipFile(a.branding) as art:
     changed['res/wH.xml']=art.read('res/drawable/banner.xml')
     for n in ['res/BW.xml','res/0K.xml']:changed[n]=art.read('res/drawable/icon.xml')
    from PIL import Image,ImageDraw,ImageFont
    for n in ['res/aC.png','res/9w.png','res/zR.png','res/yn.png','res/8c.png','res/FS.png','res/wb.png','res/RJ.png','res/fO.png','res/o-.png','res/Gc.png']:
     with Image.open(io.BytesIO(o.read(n))) as old_image:w,h=old_image.size
     im=Image.new('RGBA',(w,h),(24,20,44,255));d=ImageDraw.Draw(im);cx,cy=w/2,h/2;unit=min(w,h)
     d.polygon([(cx-unit*.29,cy-unit*.29),(cx+unit*.30,cy),(cx-unit*.29,cy+unit*.29)],fill=(150,117,255,255))
     d.rectangle((cx+unit*.03,cy-unit*.055,cx+unit*.29,cy+unit*.055),fill='white')
     d.rectangle((cx+unit*.106,cy-unit*.135,cx+unit*.215,cy+unit*.135),fill='white')
     buf=io.BytesIO();im.save(buf,format='PNG');changed[n]=buf.getvalue()
    extra={'classes10.dex':a.bridge.read_bytes(),'assets/betterstremio-tv/index.html':p.read('assets/betterstremio-tv/index.html'),'assets/betterstremio-tv/settings.json':p.read('assets/betterstremio-tv/settings.json'),'assets/betterstremio-tv/apk-release.json':json.dumps({'version':a.native_version,'abi':abi,'patchVersion':a.version,'sourceSha256':sha(orig.read_bytes())},separators=(',',':')).encode()}
    entries=[]
    for name,data in changed.items():
     old=o.read(name);key=sha(old)+sha(data);asset=common.get(key)
     if not asset:
      asset='delta/'+str(len(common))+'.gz';payload=delta(old,data);z.writestr(asset,payload,compress_type=zipfile.ZIP_STORED);common[key]=asset
     entries.append({'name':name,'patch':asset,'old':sha(old),'new':sha(data),'size':len(data)})
    extras=[]
    for name,data in extra.items():
     key=sha(data);asset=common.get(key)
     if not asset:asset='extra/'+str(len(common));z.writestr(asset,data);common[key]=asset
     extras.append({'name':name,'asset':asset,'new':sha(data),'size':len(data)})
    variants.append({'abi':abi,'sourceSha256':sha(orig.read_bytes()),'stremioVersion':'1.10.4','entries':entries,'extras':extras})
  z.writestr('index.json',json.dumps({'format':1,'version':a.version,'package':NEW,'variants':variants},separators=(',',':')))
 print(a.output,a.output.stat().st_size)
if __name__=='__main__':main()
