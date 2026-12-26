"""Package the two JCEF bridge binaries and pin the separately downloaded CEF runtime.

Run with Python 3.11+ and two local inputs, the upstream CEF windows64 minimal
tar.bz2 and a verified CCBlueX 2af1f761 windows_amd64 directory. No network access.
"""
from pathlib import Path
from hashlib import sha256, file_digest
from sys import argv
import json
import tarfile

RELEASE = '158.0.7-108'
TAG = '158.0.7%2Bg8900448%2Bchromium-158.0.8127.108'
CHROME = '158.0.8127.108'
DIST = 'cef_binary_158.0.7+g8900448+chromium-' + CHROME + '_windows64_minimal'
SHA = 'c489f316efc1eab60e2d3c7b5af6b6431d1216581d21dfd0e54ff6e6248e32a7'
ASSET = 862385669
BRIDGE = {
    'jcef.dll': '40eb269eb61d58152135011b47cc28daa8a3337d78929a685d2af1d099d63431',
    'jcef_helper.exe': '9c60a2f44ac4081e6351ed05d76811777ac2a9642f6c575f5030811465bad84c',
}
ROOT = Path(__file__).resolve().parents[1] / 'src/main/resources'
FILES = ROOT / 'mcef-runtime/windows_amd64'
REPO = 'anomalyco/cef-builds'


def generate(archive, bridge):
    with archive.open('rb') as stream:
        if file_digest(stream, 'sha256').hexdigest() != SHA:
            raise ValueError('Unexpected CEF archive')
        stream.seek(0)
        sample = sha256(stream.read(128 * 1024)).hexdigest()
        stream.seek(0)
        blocks = []
        while block := stream.read(8 * 1024 * 1024):
            blocks.append(sha256(block).hexdigest())

    for name, expected in BRIDGE.items():
        if sha256((bridge / name).read_bytes()).hexdigest() != expected:
            raise ValueError('Unexpected JCEF bridge ' + name)

    files = {}
    with tarfile.open(archive, 'r|bz2') as tar:
        for item in tar:
            if not item.isfile():
                continue
            path = item.name.removeprefix('./').removeprefix(DIST + '/')
            if path.startswith('Release/') and path.endswith(('.dll', '.bin', '.json', '.txt')):
                relative = path.removeprefix('Release/')
            elif path.startswith('Resources/'):
                relative = path.removeprefix('Resources/')
            elif path in ('CREDITS.html', 'LICENSE.txt'):
                relative = path
            else:
                continue
            if relative in files or relative in BRIDGE or '..' in relative or ':' in relative:
                raise ValueError('Unexpected archive entry ' + path)
            files[relative] = file_digest(tar.extractfile(item), 'sha256').hexdigest()

    if not {'v8_context_snapshot.bin', 'libcef.dll', 'chrome_elf.dll', 'd3dcompiler_47.dll',
            'icudtl.dat', 'resources.pak', 'locales/zh-CN.pak', 'locales/en-US.pak'} <= files.keys():
        raise ValueError('CEF archive layout changed')
    files.update(BRIDGE)
    manifest = json.dumps({'windows_amd64/' + k: v for k, v in files.items()},
                          sort_keys=True, separators=(',', ':')).encode()
    FILES.mkdir(exist_ok=True, parents=True)
    for name in BRIDGE:
        (FILES / (name + '.bin')).write_bytes((bridge / name).read_bytes())
    (FILES / 'manifest.json').write_bytes(manifest)
    url = 'https://github.com/' + REPO + '/releases/download/' + TAG + '/' + DIST.replace('+', '%2B') + '.tar.bz2'
    api = 'https://api.github.com/repos/' + REPO + '/releases/assets/' + str(ASSET)
    props = ROOT / 'mcef-runtime.properties'
    original = props.read_text('ascii').splitlines()
    pins = dict(line.split('=', 1) for line in original if '=' in line and not line.startswith('#'))
    revision = 'cef-' + RELEASE + '-jcef-2af1f761'
    previous = pins.get('windows_amd64.revision', pins['commit'])
    # Pin exact prior releases, including those a player might skip between upgrades.
    # Never discover obsolete directories by globbing user files.
    lines = [line for line in original if not line.startswith(('windows_amd64', 'retired.windows_amd64.'))]
    retired = {k: v for k, v in pins.items() if k.startswith('retired.windows_amd64.')}
    if previous != revision:
        record = [pins['windows_amd64'], pins['windows_amd64.manifest']]
        if 'windows_amd64.dist' in pins:
            record += ['.tar.bz2', pins['windows_amd64.dist'] + '.tar.bz2']
        else:
            record += ['.tar.gz']
        retired['retired.windows_amd64.' + previous] = ','.join(record)
    retired.pop('retired.windows_amd64.' + revision, None)
    lines += [k + '=' + v for k, v in sorted(retired.items())]
    lines += [
        'windows_amd64=' + SHA,
        'windows_amd64.revision=' + revision,
        'windows_amd64.chromium=' + CHROME,
        'windows_amd64.dist=' + DIST,
        'windows_amd64.release=https://github.com/' + REPO + '/releases/tag/' + TAG,
        'windows_amd64.mirrors=' + url + ',' + api,
        'windows_amd64.manifest=' + sha256(manifest).hexdigest(),
        'windows_amd64.size=' + str(archive.stat().st_size),
        'windows_amd64.sample=' + sample,
    ]
    lines += ['windows_amd64.chunk.' + str(i) + '=' + digest for i, digest in enumerate(blocks)]
    props.write_text('\n'.join(lines) + '\n', encoding='ascii', newline='\n')
    print('Pinned', len(files), 'files and', len(blocks), 'archive segments')


if __name__ == '__main__':
    generate(Path(argv[1]), Path(argv[2]))
