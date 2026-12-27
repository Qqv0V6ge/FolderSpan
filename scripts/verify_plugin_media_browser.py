"""Run a paired JS or Wasm distribution against a signed media sample page."""
from pathlib import Path
from tempfile import mkdtemp, TemporaryDirectory
import base64
import functools
import hashlib
import json
import http.server
import argparse
import re
import pexpect
import os
import socket
import ssl
import subprocess
import threading
import time
import urllib.request
from zipfile import ZipFile

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument('distribution', type=Path)
parser.add_argument('host', type=Path)
parser.add_argument('fixture', type=Path, help='Directory containing the signed, unencrypted .fsplugin and verification.json')
parser.add_argument('output', type=Path, help='Parent directory for a new isolated test result')
args = parser.parse_args()
distribution = args.distribution.resolve(strict=True)
host = args.host.resolve(strict=True)
fixture = args.fixture.resolve(strict=True)
if not (distribution / 'index.html').is_file():
    parser.error('The Web distribution has no index.html')
(package,) = fixture.glob('*.fsplugin')
expected = json.loads((fixture/'verification.json').read_text())['sha256']
package_bytes = package.read_bytes()
if hashlib.sha256(package_bytes).hexdigest() != expected:
    parser.error('The selected signed sample differs from verification.json')
if not package_bytes.startswith(b'PK\x03\x04'):
    parser.error('Build the test package with -Pfolderspan.pluginEncryption=none to read its manifest')
with ZipFile(package) as archive:
    manifest = json.loads(archive.read('manifest.json'))
    plugin_id = manifest['id']
    if plugin_id == 'org.folderspan.sdk-showcase':
        page_id = 'media'
    else:
        page_id = manifest['contributes']['toolboxPages'][0]['id']
samples = fixture / 'fixtures'
if not samples.is_dir():
    samples = Path(__file__).resolve().parents[1] / 'plugin/examples/sdk-showcase/fixtures/media'
args.output.mkdir(exist_ok=True, parents=True)
work = Path(mkdtemp(prefix='web-media-', dir=args.output.resolve()))
def file_hash(path):
    with path.open('rb') as stream:
        return hashlib.file_digest(stream, 'sha256').hexdigest()

inputs = {'hostSha256': file_hash(host), 'sampleSha256': expected,
          'web': {p.name: file_hash(p) for p in sorted(distribution.iterdir())
                  if p.is_file() and p.suffix in {'.html', '.js', '.mjs', '.wasm'}}}
(work / 'inputs.json').write_text(json.dumps(inputs, indent=2) + '\n')
temporary = TemporaryDirectory(prefix='runtime-', dir=work)
runtime = Path(temporary.name)
env = dict(os.environ, HOME=str(runtime/'home'), XDG_DATA_HOME=str(runtime/'xdg-data'), XDG_CONFIG_HOME=str(runtime/'xdg-config'))
for name in ('home','xdg-data','xdg-config','profile'): (runtime/name).mkdir(mode=0o700)
with socket.socket() as s:
    s.bind(('127.0.0.1',0))
    port = s.getsockname()[1]
origin = 'http://127.0.0.1:'+str(port)
host_args = ['--data-dir', str(runtime/'profile'), '--web-root', str(distribution),
             '--bind-address', '127.0.0.1', '--port', str(port)]
ANSI = r'(?:\x1b\[[0-?]*[ -/]*[@-~])*'


def generate_key(binary, arguments, env=None):
    env = (env or os.environ).copy()
    env['TERM'] = 'xterm-256color'
    with pexpect.spawn(binary, arguments, env=env, encoding='utf-8', timeout=10, dimensions=(35, 200)) as child:
        def expect_text(expected):
            child.expect(ANSI.join(map(re.escape, expected)))
        step = 'menu'
        try:
            expect_text('访问控制')
            child.send('6')
            step = 'new key'
            expect_text('新增密钥')
            child.send('\r')
            step = 'key details'
            expect_text('密钥名称')
            child.send('\r')
            child.read_nonblocking(size=8192, timeout=3)
            child.send('test-routes\r')
            child.read_nonblocking(size=8192, timeout=3)
            child.send('\x13')
            step = 'review'
            expect_text('复核权限')
            child.send('\r')
            step = 'temporary key'
            child.expect_exact('fwui_')
            key_tail = child.buffer
            for _ in range(12):
                plain = re.sub(r'\x1b\[[0-?]*[ -/]*[@-~]', '', key_tail)
                tail_match = re.match(r'([0-9a-f]{16})_([0-9a-f]{1,64})(?:[^0-9a-f]+([0-9a-f]{1,64}))?', plain)
                if tail_match and len(tail_match[2] + (tail_match[3] or '')) == 64:
                    secret = 'fwui_' + tail_match[1] + '_' + tail_match[2] + (tail_match[3] or '')
                    break
                key_tail += child.read_nonblocking(size=8192, timeout=2)
            else:
                raise RuntimeError('Temporary test key did not render completely')
            child.send('\r')
            child.sendcontrol('c')
            child.expect(pexpect.EOF)
            return secret
        except (pexpect.TIMEOUT, pexpect.EOF):
            prefix_seen = 'fwui_' in (child.before or '')
            candidate_lengths = list(map(len, re.findall(r'[0-9a-f]{8,}', re.sub(r'\x1b\[[0-?]*[ -/]*[@-~]', '\\b', child.before or ''))))
            raise RuntimeError(f'Temporary test key setup did not reach {step}; prefix observed={prefix_seen}; candidate token lengths={candidate_lengths}') from None

secret = generate_key(str(host), host_args, env)

class Fixture(http.server.SimpleHTTPRequestHandler):
    def do_GET(self):
        if self.path.endswith('.m4s') and (work / 'delay-segment').exists():
            (work / 'segment-in-flight').touch()
            time.sleep(5)
        try:
            super().do_GET()
        except (BrokenPipeError, ConnectionResetError):
            pass  # The app may cancel an in-flight download.

    def end_headers(self):
        self.send_header('Access-Control-Allow-Origin',origin)
        self.send_header('Cache-Control','no-store')
        super().end_headers()
    def log_message(self, fmt, *args):
        with (work/'fixture.log').open('a') as f: print(fmt % args,file=f)

key, cert = str(runtime/'ephemeral.key'),str(runtime/'ephemeral.crt')
subprocess.run(['openssl','req','-x509','-newkey','rsa:2048','-nodes','-days','1','-subj','/CN=media.example.test',
              '-addext','subjectAltName=DNS:media.example.test','-keyout',key,'-out',cert],check=True,stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL)
pub = subprocess.check_output(['openssl','x509','-pubkey','-noout','-in',cert])
der = subprocess.check_output(['openssl','pkey','-pubin','-outform','DER'],input=pub)
pin = base64.b64encode(hashlib.sha256(der).digest()).decode()
server = http.server.ThreadingHTTPServer(('127.0.0.1',0),functools.partial(Fixture,directory=samples))
tls=ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
tls.load_cert_chain(cert,key)
server.socket=tls.wrap_socket(server.socket,server_side=True)
Path(key).unlink()
threading.Thread(target=server.serve_forever,daemon=True).start()
print(work,flush=True)
with (work/'headless.log').open('wb') as log:
    child = subprocess.Popen([str(host), *host_args], env=env, cwd=work,
                             stdin=subprocess.DEVNULL, stdout=log, stderr=subprocess.STDOUT)
    try:
        for _ in range(150):
            if child.poll() is not None: raise RuntimeError('isolated host exited')
            try:
                with urllib.request.urlopen(origin+'/api/web-ui/bootstrap',timeout=1) as response:
                    version=json.load(response)['protocolVersion']
                    break
            except OSError: time.sleep(.1)
        else:
            raise RuntimeError('The isolated host did not finish starting')
        validation=urllib.request.Request(origin+'/api/web-ui/login',data=json.dumps({'protocolVersion':version,'secret':secret.strip()}).encode(),headers={'Content-Type':'application/json','Origin':origin})
        with urllib.request.urlopen(validation,timeout=5) as response: assert json.load(response)['ok']
        print('isolated host credential validated',flush=True)
        subprocess.run(['node',str(Path(__file__).with_suffix('.cjs')),origin.replace('http:', 'https:'),str(work),str(server.server_port),pin,str(package),plugin_id,page_id],
                       input=secret.encode(),check=True,timeout=600)
    finally:
        child.terminate()
        try: child.wait(timeout=8)
        except subprocess.TimeoutExpired:
            child.kill()
            child.wait()
        server.shutdown()
        server.server_close()
        temporary.cleanup()
