import gzip,hashlib,io,json,struct,sys,zipfile,pathlib,copy,re
P=pathlib.Path
def sha(b):return hashlib.sha256(b).hexdigest()
def apply(old,patch,size):
 f=io.BytesIO(gzip.decompress(patch));assert f.read(5)==b'BSDP1';assert struct.unpack('>I',f.read(4))[0]==size
 result=bytearray()
 while (op:=f.read(1))!=b'E':
  assert op in (b'C',b'L')
  if op==b'C':
   i,n=struct.unpack('>II',f.read(8));assert i+n<=len(old);result+=old[i:i+n]
  else:
   n=struct.unpack('>I',f.read(4))[0];b=f.read(n);assert len(b)==n;result+=b
  assert len(result)<=size
 assert len(result)==size and not f.read();return result
if __name__=='__main__':
 pack=P(sys.argv[1]); sources={sha(P(x).read_bytes()):P(x) for x in sys.argv[2:]}
 with zipfile.ZipFile(pack) as z:
  assert z.testzip() is None;idx=json.loads(z.read('index.json'));assert idx['format']==1
  for v in idx['variants']:
   src=sources[v['sourceSha256']];out=pack.parent/('verified-'+v['stremioVersion']+'-'+v['abi']+'.apk')
   with zipfile.ZipFile(src) as original,zipfile.ZipFile(out,'w') as patched:
    ed={e['name']:e for e in v['entries']}
    for i in original.infolist():
     n=i.filename
     if re.match(r'^META-INF/[^/]+\.(RSA|DSA|EC|SF)$',n,re.I) or n.upper()=='META-INF/MANIFEST.MF':continue
     b=original.read(i)
     if n in ed:
      e=ed.pop(n);assert sha(b)==e['old'];b=apply(b,z.read(e['patch']),e['size']);assert sha(b)==e['new']
     patched.writestr(copy.copy(i),b)
    assert not ed
    for e in v['extras']:
     b=z.read(e['asset']);assert sha(b)==e['new'] and len(b)==e['size'];patched.writestr(e['name'],b,zipfile.ZIP_DEFLATED)
   with zipfile.ZipFile(src) as original,zipfile.ZipFile(out) as patched:
    assert patched.testzip() is None
    for n in original.namelist():
     if n.startswith('lib/'):assert original.read(n)==patched.read(n)
    m=json.loads(patched.read('assets/betterstremio-tv/apk-release.json'))
    assert m['patchVersion']==idx['version'] and m['sourceSha256']==v['sourceSha256']
    assert patched.read('AndroidManifest.xml')!=original.read('AndroidManifest.xml')
   print('PASS',v['stremioVersion'],v['abi'], 'exact hash, all deltas, all extras, integrity, unchanged native libraries')
