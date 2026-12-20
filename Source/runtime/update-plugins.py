import json, re, pathlib, subprocess, tempfile, urllib.request, os

root = pathlib.Path(__file__).resolve().parent
config = json.loads((root / 'plugin-repos.json').read_text(encoding='utf-8'))['plugins']

def version(source):
    m = re.search(r'@version\s+(\d+\.\d+\.\d+)\b', source)
    if not m: raise ValueError('Missing numeric @version')
    return tuple(map(int, m.group(1).split('.')))

for name, spec in config.items():
    if not re.fullmatch(r'[\w.-]+\.plugin\.js', name): raise ValueError('Invalid plugin filename: ' + name)
    if not spec.get('repo') or spec.get('autoUpdate') is False: continue
    repo = spec['repo'].removeprefix('https://github.com/').rstrip('/').removesuffix('.git')
    if not re.fullmatch(r'[\w.-]+/[\w.-]+', repo): raise ValueError('Invalid GitHub repo')
    dest = root / 'plugins' / name
    remote_path = spec.get('path', name)
    if not re.fullmatch(r'[\w./-]+', remote_path) or '..' in remote_path.split('/'): raise ValueError('Invalid remote path')
    ref = spec.get('ref')
    endpoint = f'https://api.github.com/repos/{repo}'
    def get(url):
        with urllib.request.urlopen(urllib.request.Request(url, headers={'User-Agent':'BetterStremio-Builder'}), timeout=30) as response:
            data = response.read(2_000_001)
            if len(data)>2_000_000: raise ValueError('Response too large')
            return data
    if not ref: ref = json.loads(get(endpoint))['default_branch']
    if not re.fullmatch(r'[\w./-]+', ref): raise ValueError('Invalid ref')
    source = get(f'https://raw.githubusercontent.com/{repo}/{ref}/{remote_path}').decode('utf-8-sig')
    incoming = version(source)
    if dest.exists() and incoming <= version(dest.read_text(encoding='utf-8-sig')):
        print(f'{name}: up to date (local version retained)'); continue
    with tempfile.TemporaryDirectory() as tmp:
        check = pathlib.Path(tmp) / 'check.js'
        check.write_text('('+source.strip().rstrip(';')+'\n)', encoding='utf-8')
        subprocess.run(['node','--check',str(check)],check=True)
    dest.parent.mkdir(exist_ok=True)
    temp = dest.with_suffix('.next')
    temp.write_text(source,encoding='utf-8')
    os.replace(temp,dest)
    print(f'{name}: updated to {".".join(map(str,incoming))}')
print('Plugin update scan complete.')
