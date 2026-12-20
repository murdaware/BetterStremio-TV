"""Reconstruct exact supported APK variants from local original APKs."""
import copy, json, re, sys, zipfile, subprocess, shutil, urllib.request, os
from pathlib import Path
from verify_pack_114 import apply, sha

pack, inputs, output = map(Path, sys.argv[1:])
with zipfile.ZipFile(pack) as z:
    idx = json.loads(z.read('index.json'))
    variants = {v['sourceSha256']: v for v in idx['variants']}
    sources = {}
    for p in inputs.glob('*.apk'):
        digest = sha(p.read_bytes())
        if digest not in variants:
            print('Ignoring unsupported APK:', p.name)
        else:
            sources[digest] = p
    # Try the pinned official CDN candidate, then connected Android devices.
    inputs.mkdir(parents=True, exist_ok=True)
    for h, v in variants.items():
        if h in sources or v['stremioVersion'] != '1.14.1':
            continue
        dest = inputs / ('stremio-' + v['stremioVersion'] + '-' + v['abi'] + '.apk')
        tmp = dest.with_suffix('.download')
        url = os.environ.get('BSTV_BASE_APK_URL') or 'https://dl.strem.io/android/v1.14.1-androidTV/com.stremio.one-1.14.1-102448577-armeabi-v7a.apk'
        def accept():
            if tmp.exists() and sha(tmp.read_bytes()) == h:
                tmp.replace(dest)
                sources[h] = dest
                print('Verified and cached:', dest, flush=True)
                return True
            tmp.unlink(missing_ok=True)
            return False
        try:
            print('Downloading original APK:', url, flush=True)
            with urllib.request.urlopen(url, timeout=45) as response, tmp.open('wb') as f:
                shutil.copyfileobj(response, f)
            accept()
        except Exception as exc:
            print('Download failed:', exc, flush=True)
        finally:
            tmp.unlink(missing_ok=True)
        if h not in sources and shutil.which('adb'):
            try:
                devices = subprocess.check_output(['adb','devices'], text=True, timeout=30)
                for line in devices.splitlines()[1:]:
                    fields = line.split()
                    if len(fields) != 2 or fields[1] != 'device': continue
                    cmd = ['adb','-s',fields[0]]
                    paths = subprocess.check_output(cmd+['shell','pm','path','com.stremio.one'], text=True, timeout=30)
                    for path in paths.splitlines():
                        if not path.startswith('package:'): continue
                        subprocess.run(cmd+['pull',path[8:].strip(),str(tmp)],check=True,timeout=180)
                        if accept(): break
                    if h in sources: break
            except (OSError, subprocess.SubprocessError) as exc:
                print('ADB extraction failed:', exc, flush=True)
            finally:
                tmp.unlink(missing_ok=True)
        if h not in sources:
            raise SystemExit('Could not acquire exact original APK. Connect a TV with stock Stremio 1.14.1 ARM via ADB or set BSTV_BASE_APK_URL to a verified download. Expected SHA256: '+h)
    for h, v in variants.items():
        if h not in sources:
            print('Skipping optional APK:', v['stremioVersion'], v['abi']); continue
        out = output / f"BetterStremio-TV-{idx['version']}-Stremio-{v['stremioVersion']}-{v['abi']}.unsigned.apk"
        with zipfile.ZipFile(sources[h]) as original, zipfile.ZipFile(out,'w') as patched:
            edits = {e['name']:e for e in v['entries']}
            for i in original.infolist():
                n=i.filename
                if re.match(r'^META-INF/[^/]+\.(RSA|DSA|EC|SF)$',n,re.I) or n.upper()=='META-INF/MANIFEST.MF': continue
                b=original.read(i)
                if n in edits:
                    e=edits.pop(n); assert sha(b)==e['old']; b=apply(b,z.read(e['patch']),e['size']); assert sha(b)==e['new']
                info=copy.copy(i); info.extra=b''
                patched.writestr(info,b)
            assert not edits
            for e in v['extras']:
                b=z.read(e['asset']); assert len(b)==e['size'] and sha(b)==e['new']; assert e['name'] not in original.namelist()
                patched.writestr(e['name'],b,zipfile.ZIP_DEFLATED)
        with zipfile.ZipFile(out) as patched:
            assert patched.testzip() is None
            marker=json.loads(patched.read('assets/betterstremio-tv/apk-release.json'))
            assert marker['patchVersion']==idx['version'] and marker['sourceSha256']==h
        print('Reconstructed',out.name)
