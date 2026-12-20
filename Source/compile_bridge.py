"""Compile native bridge before repacking; never fall back to stale DEX."""
import os
import subprocess
import sys
import tempfile
import zipfile
from pathlib import Path

root = Path(__file__).resolve().parent
javac, d8, android = sys.argv[1:]
sources = sorted((root / 'src').rglob('*.java'))
if not sources:
    raise SystemExit('No native Java sources found')
with tempfile.TemporaryDirectory(prefix='bstv-native-') as tmp:
    work = Path(tmp)
    classes = work / 'classes'
    classes.mkdir()
    subprocess.run([javac, '-encoding', 'UTF-8', '-source', '8', '-target', '8', '-classpath', android, '-d', str(classes), *map(str, sources)], check=True)
    jar = work / 'bridge.jar'
    with zipfile.ZipFile(jar, 'w') as z:
        for file in classes.rglob('*.class'):
            z.write(file, file.relative_to(classes).as_posix())
    out = work / 'dex'
    out.mkdir()
    subprocess.run([d8, '--release', '--min-api', '24', '--lib', android, '--output', str(out), str(jar)], check=True)
    files = list(out.glob('*.dex'))
    if len(files) != 1 or files[0].name != 'classes.dex':
        raise SystemExit('Expected exactly one bridge DEX')
    data = files[0].read_bytes()
    if not data.startswith(b'dex\n') or b'Lcom/betterstremio/tv/NativeSettings;' not in data:
        raise SystemExit('Invalid bridge DEX')
    target = root / 'dex' / 'classes.dex'
    target.parent.mkdir(exist_ok=True)
    pending = target.with_suffix('.next')
    pending.write_bytes(data)
    os.replace(pending, target)
    print('Compiled and replaced native bridge:', target)
