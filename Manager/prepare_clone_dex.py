"""Reassemble the package-ID and content-provider references in patched classes5.dex."""
import argparse,pathlib,subprocess,zipfile,tempfile
p=argparse.ArgumentParser();p.add_argument('patched_apk',type=pathlib.Path);p.add_argument('apktool',type=pathlib.Path);p.add_argument('output',type=pathlib.Path);a=p.parse_args()
with tempfile.TemporaryDirectory() as tmp:
 t=pathlib.Path(tmp);tiny=t/'tiny.apk';tree=t/'tree';out=t/'out.apk'
 with zipfile.ZipFile(a.patched_apk) as z,zipfile.ZipFile(tiny,'w') as w:
  w.writestr('classes.dex',z.read('classes5.dex'));w.writestr('AndroidManifest.xml',z.read('AndroidManifest.xml'))
 subprocess.run(['java','-jar',str(a.apktool.resolve()),'d','-r','-f',str(tiny),'-o',str(tree)],check=True)
 for f in (tree/'smali').rglob('*.smali'):
  s=f.read_text(encoding='utf8');n=s.replace('"com.stremio.one"','"com.bstremio.tv"').replace('com.stremio.one.content','com.bstremio.tv.content').replace('com.stremio.one.TransparentTrimTransformation','com.bstremio.tv.TransparentTrimTransformation')
  if n!=s:f.write_text(n,encoding='utf8')
 subprocess.run(['java','-jar',str(a.apktool.resolve()),'b',str(tree),'-o',str(out)],check=True)
 a.output.parent.mkdir(parents=True,exist_ok=True)
 with zipfile.ZipFile(out) as z:a.output.write_bytes(z.read('classes.dex'))
