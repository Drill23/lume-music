"""Run after SHA-256 verification, before Pages deployment."""
from pathlib import Path
import json, plistlib, subprocess, zipfile, re
root = Path('docs')
manifest = json.loads((root/'version.json').read_text())
downloads = root/'downloads'
signers = set()
for key, filename in [('android','Android.apk'),('firestick','FireStick.apk'),('ios','iPhone.ipa'),('windows','Windows-Instalador.exe')]:
    info = manifest[key]
    name = 'Lume-Music-' + filename
    version = info['versionName']
    path = downloads/name
    assert info['url'] == f'https://github.com/Drill23/lume-music/releases/download/v{version}/{name}', key
    assert f'href="downloads/{name}"' in (root/'index.html').read_text(), name
    if name.endswith('.apk'):
        meta = subprocess.check_output(['aapt','dump','badging',path],text=True).splitlines()[0]
        expected = f"package: name='com.adriano.lumemusic' versionCode='{info['build']}' versionName='{version}'"
        assert meta.startswith(expected), meta
        signing = subprocess.check_output(['apksigner','verify','--print-certs',path],text=True)
        signers.add(re.search(r'certificate SHA-256 digest: ([0-9a-f]+)',signing)[1])
    elif name.endswith('.ipa'):
        with zipfile.ZipFile(path) as ipa:
            for target in ['','PlugIns/LumeWidget.appex/']:
                data = plistlib.loads(ipa.read('Payload/LumeMusic.app/'+target+'Info.plist'))
                assert (data['CFBundleShortVersionString'],int(data['CFBundleVersion'])) == (version,info['build'])
    else:
        assert path.read_bytes()[:2] == b'MZ'
        for bits in (32,64):
            for flavor in ('Legacy','Portatil'):
                with zipfile.ZipFile(downloads/f'Lume-Music-Windows-{bits}bit-{flavor}.zip') as z:
                    exe = z.read('LumeMusic.exe')
                    assert exe[:2] == b'MZ' and version.encode('utf-16le') in exe
                    assert z.read('WebView2Loader.dll')[:2] == b'MZ'
    print(key,version,info['build'],name)
assert signers == {'03612cc7cd227d15f1141fb70b0a030fda3019a2e534378c6b29115789196eea'}
