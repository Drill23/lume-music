"""Run after SHA-256 verification, before Pages deployment."""
from pathlib import Path
import json, plistlib, subprocess, zipfile, re
import hashlib
import struct

# jchv/go-webview2@56598839c808 embeds sdk/{x86,x64}/WebView2Loader.dll
# and loads it from memory when no external loader is available.
# Pins cover the entire upstream file, including the certificate table.
LOADERS = {
    32: (0x14c, 0x10b, 107416, '758f4003d91b3b81951d95de28e0e03f96e23922a73d7fe0abf6f607e2a89f2b'),
    64: (0x8664, 0x20b, 137640, 'c4674acf95f0800793a4a6d61132adf5dfa694c218e482d86093494c4e84100a'),
}


def matches_pe(data, bits, dll):
    machine, magic, _, _ = LOADERS[bits]
    if len(data) < 64 or data[:2] != b'MZ':
        return False
    offset = struct.unpack_from('<I', data, 60)[0]
    if offset < 64 or offset + 26 > len(data) or data[offset:offset+4] != b'PE\0\0':
        return False
    actual_machine = struct.unpack_from('<H', data, offset + 4)[0]
    flags, actual_magic = struct.unpack_from('<HH', data, offset + 22)
    return (actual_machine, actual_magic, bool(flags & 0x2000)) == (machine, magic, dll)


def verify_loader(archive, exe, bits):
    # The supported single-file distribution cannot shadow the embedded loader.
    if archive.namelist() != ['LumeMusic.exe'] or not matches_pe(exe, bits, False):
        raise ValueError(f'{archive.filename}: unexpected contents or executable architecture')
    _, _, size, digest = LOADERS[bits]
    for match in re.finditer(b'MZ', exe):
        image = memoryview(exe)[match.start():match.start()+size]
        if len(image) == size and matches_pe(image, bits, True) and hashlib.sha256(image).hexdigest() == digest:
            return
    raise ValueError(f'{archive.filename}: missing or invalid pinned {bits}-bit embedded loader')


root = Path('docs')
manifest = json.loads((root/'version.json').read_text())
downloads = root/'downloads'
index = (root/'index.html').read_text()
signers = set()
for key, filename in [('android','Android.apk'),('firestick','FireStick.apk'),('ios','iPhone.ipa'),('windows','Windows-Instalador.exe')]:
    info = manifest[key]
    name = 'Lume-Music-' + filename
    version = info['versionName']
    path = downloads/name
    assert info['url'] == f'https://github.com/Drill23/lume-music/releases/download/v{version}/{name}', key
    public_name = f'Lume-Music-iPhone-{version}.ipa' if key == 'ios' else name
    assert f'href="downloads/{public_name}"' in index, public_name
    if name.endswith('.apk'):
        meta = subprocess.check_output(['aapt','dump','badging',path],text=True).splitlines()[0]
        expected = f"package: name='com.adriano.lumemusic' versionCode='{info['build']}' versionName='{version}'"
        assert meta.startswith(expected), meta
        signing = subprocess.check_output(['apksigner','verify','--print-certs',path],text=True)
        signers.add(re.search(r'certificate SHA-256 digest: ([0-9a-f]+)',signing)[1])
    elif name.endswith('.ipa'):
        assert f'download="{public_name}" href="downloads/{public_name}"' in index
        assert 'download="Lume-Music-iPhone-7.2.1.ipa" href="estavel/7.2.1/Lume-Music-iPhone-7.2.1.ipa"' in index
        # Installed apps require the original name. Verify the public copy against that signed IPA.
        if (downloads/public_name).exists():
            assert (downloads/public_name).read_bytes() == path.read_bytes(), public_name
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
                    verify_loader(z, exe, bits)
    print(key,version,info['build'],name)
assert signers == {'03612cc7cd227d15f1141fb70b0a030fda3019a2e534378c6b29115789196eea'}
