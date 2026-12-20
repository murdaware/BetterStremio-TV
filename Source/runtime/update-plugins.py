"""Update existing plugins from their own leading metadata comments."""
import pathlib, re, subprocess, tempfile, urllib.request, urllib.parse, os

ROOT = pathlib.Path(__file__).resolve().parent / 'plugins'

def metadata(source, key):
    header = re.match(r'\s*/\*([\s\S]*?)\*/', source)
    if not header:
        return None
    values = re.findall(r'^\s*\*?\s*@' + re.escape(key) + r'[ \t]+([^\r\n]+)', header[1], re.M)
    if len(values) > 1:
        raise ValueError('Duplicate @' + key)
    return values[0].strip() if values else None

def version(source):
    value = metadata(source, 'version') or ''
    if not re.fullmatch(r'\d+\.\d+\.\d+', value):
        raise ValueError('Expected @version X.Y.Z')
    return tuple(map(int, value.split('.')))

def raw_url(url):
    p = urllib.parse.urlsplit(url)
    if p.scheme != 'https' or p.query or p.fragment or p.username or p.password or p.port:
        raise ValueError('Expected a direct HTTPS GitHub file URL')
    parts = p.path.strip('/').split('/')
    if p.netloc == 'github.com' and len(parts) >= 5 and parts[2] == 'blob':
        parts.pop(2)
    elif p.netloc != 'raw.githubusercontent.com' or len(parts) < 4:
        raise ValueError('Expected GitHub blob or raw file URL')
    if any(not re.fullmatch(r'[\w.-]+', x) or x in ('.', '..') for x in parts) or not parts[-1].endswith('.plugin.js'):
        raise ValueError('Invalid GitHub plugin path')
    return 'https://raw.githubusercontent.com/' + '/'.join(parts)

class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *args, **kwargs):
        raise ValueError('Unexpected redirect from plugin URL')

def download(url):
    opener = urllib.request.build_opener(NoRedirect())
    with opener.open(urllib.request.Request(url, headers={'User-Agent':'BetterStremio-Builder'}), timeout=30) as response:
        data = response.read(2_000_001)
    if len(data) > 2_000_000:
        raise ValueError('Plugin exceeds size limit')
    return data.decode('utf-8-sig')

def scan():
    updates = []
    for dest in sorted(ROOT.glob('*.plugin.js')):
        local = dest.read_text(encoding='utf-8-sig')
        url = metadata(local, 'updateURL')
        if not url:
            print(f'{dest.name}: local only'); continue
        if (metadata(local, 'autoUpdate') or '').lower() == 'false':
            print(f'{dest.name}: updates disabled'); continue
        canonical = raw_url(url)
        incoming = download(canonical)
        old, new = version(local), version(incoming)
        if new <= old:
            print(f'{dest.name}: up to date'); continue
        remote_url = metadata(incoming, 'updateURL')
        if remote_url and raw_url(remote_url) != canonical:
            raise ValueError(f'{dest.name}: remote update URL changed; approve locally first')
        if not remote_url:
            incoming = '/*\n * @updateURL ' + url + '\n' + incoming.lstrip()[2:]
        with tempfile.TemporaryDirectory() as tmp:
            check = pathlib.Path(tmp) / 'check.js'
            check.write_text('('+incoming.strip().rstrip(';')+'\n)', encoding='utf-8')
            subprocess.run(['node','--check',str(check)],check=True)
        updates.append((dest, incoming, new))
    for dest, source, new in updates:
        temp = dest.with_suffix('.next')
        temp.write_text(source, encoding='utf-8')
        os.replace(temp, dest)
        print(f'{dest.name}: updated to {".".join(map(str,new))}')
    print('Plugin update scan complete.')

if __name__ == '__main__':
    scan()
