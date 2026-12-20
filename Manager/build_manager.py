"""Build the manager APK with Java 17+, Python and Android SDK 35. No official APK is included."""
import argparse,os,pathlib,subprocess,tempfile,zipfile
P=pathlib.Path
root=P(__file__).resolve().parent
a=argparse.ArgumentParser()
a.add_argument('--sdk',type=P,required=True);a.add_argument('--keystore',type=P,required=True);a.add_argument('--alias',default='betterstremio');a.add_argument('--output',type=P,default=root/'BetterStremio-TV-Manager.apk');args=a.parse_args()
if not os.environ.get('BS_KEY_PASSWORD'):raise SystemExit('Set BS_KEY_PASSWORD for the manager APK signing key.')
if args.output.exists():raise SystemExit('Choose a new output file.')
bt=args.sdk/'build-tools'/'35.0.0';android=args.sdk/'platforms'/'android-35'/'android.jar'
win=os.name=='nt'
def tool(name):return bt/(name+('.bat' if win and name in ('apksigner','d8') else '.exe' if win else ''))
def run(*v):subprocess.run([str(x) for x in v],check=True)
with tempfile.TemporaryDirectory() as d:
 t=P(d);cl=t/'classes';cl.mkdir();dex=t/'dex';dex.mkdir();jar=t/'apksig.jar'
 with zipfile.ZipFile(bt/'lib'/'apksigner.jar') as z,zipfile.ZipFile(jar,'w',zipfile.ZIP_DEFLATED) as w:
  for i in z.infolist():
   if i.filename.startswith('com/android/apksig/') and i.filename.endswith('.class'):w.writestr(i.filename,z.read(i))
 run('javac','-source','8','-target','8','-classpath',os.pathsep.join([str(android),str(jar)]),'-d',cl,*list((root/'src').rglob('*.java')))
 run(tool('d8'),'--min-api','24','--lib',android,'--output',dex,jar,*list(cl.rglob('*.class')))
 unsigned=t/'unsigned.apk';aligned=t/'aligned.apk'
 run(tool('aapt'),'package','-f','-M',root/'AndroidManifest.xml','-S',root/'res','-A',root/'assets','-I',android,'-F',unsigned)
 with zipfile.ZipFile(unsigned,'a',zipfile.ZIP_DEFLATED) as z:
  for f in dex.glob('*.dex'):z.write(f,f.name)
 run(tool('zipalign'),'-P','16','-f','4',unsigned,aligned)
 run(tool('apksigner'),'sign','--ks',args.keystore,'--ks-key-alias',args.alias,'--ks-pass','env:BS_KEY_PASSWORD','--key-pass','env:BS_KEY_PASSWORD','--out',args.output,aligned)
 run(tool('apksigner'),'verify','--verbose',args.output)
