import argparse, hashlib, zipfile, json
from manifest_patch import patch_manifest
from pathlib import Path
parser=argparse.ArgumentParser();parser.add_argument('original',type=Path);parser.add_argument('patched',type=Path);args=parser.parse_args()
def listing(z):return {n for n in z.namelist() if not n.startswith('META-INF/')}
def sha(b):return hashlib.sha256(b).hexdigest()
with zipfile.ZipFile(args.original) as a,zipfile.ZipFile(args.patched) as b:
 old,new=listing(a),listing(b)
 assert old<=new,'Original files were removed'
 assert new-old=={'assets/betterstremio-tv/index.html','assets/betterstremio-tv/settings.json','classes10.dex','assets/betterstremio-tv/apk-release.json'},'Unexpected new files'
 changed=[n for n in sorted(old) if sha(a.read(n))!=sha(b.read(n))]
 assert changed==['AndroidManifest.xml','classes5.dex','classes6.dex'],changed
 assert b.testzip() is None
 assert b.read('AndroidManifest.xml')==patch_manifest(a.read('AndroidManifest.xml'))
 marker=json.loads(b.read('assets/betterstremio-tv/apk-release.json'));assert marker['abi']==('ARM64' if any(n.startswith('lib/arm64-v8a/') for n in old) else 'ARM')
 print('PASS: Original libraries/resources unchanged. Only targeted DEX files and the two manifest declarations changed; runtime and APK release marker present.')
 print('SHA-256:',sha(args.patched.read_bytes()))
