"""Check build artifacts with no third-party Python dependencies."""
from pathlib import Path
from tempfile import TemporaryDirectory
from zipfile import ZipFile
import plistlib
import re
import struct
import subprocess
import os

root = Path(__file__).resolve().parents[1]
bt = Path(os.environ['BUILD_TOOLS']) if 'BUILD_TOOLS' in os.environ else Path(os.environ['ANDROID_HOME'])/'build-tools/35.0.0'
apk = root/'android/build/NEKOPLAY-Lite.apk'
ipa = root/'ios/build/NEKOPLAY-Lite-unsigned.ipa'
exe = root/'windows/build/NEKOPLAY-Lite.exe'

def run(*args):
    return subprocess.check_output(args, text=True)
def web(z, folder):
    for p in (root/'ui').iterdir():
        if p.is_file() and not p.name.startswith('.'):
            assert z.read(folder+p.name)==p.read_bytes(), p.name
    assert z.getinfo(folder+'inter_800.ttf').file_size > 0
    assert not any(s.endswith(('.jks','.keystore','bridge.js','interact.js','mobileprovision')) for s in z.namelist())

with ZipFile(apk) as z:
    assert z.testzip() is None
    web(z,'assets/')
    assert z.read('classes.dex')[:8]==b'dex\n035\0'
    assert not any(p.endswith('.so') for p in z.namelist())
meta=run(bt/'aapt','dump','badging',apk)
assert "sdkVersion:'21'" in meta and "targetSdkVersion:'35'" in meta and "versionName='0.8.6'" in meta
assert 'android.permission.INTERNET' in meta
sig=run(bt/'apksigner','verify','--min-sdk-version','21','--verbose',apk)
for scheme in (1,2,3):
    assert re.search(f'Verified using v{scheme} scheme .*: true',sig)
print('Android API 21 / 35, universal DEX, v1 + v2 + v3, UI verified')
with ZipFile(ipa) as z, TemporaryDirectory() as tmp:
    assert z.testzip() is None
    app='Payload/NekoLite.app/'
    web(z,app+'ui/')
    info=plistlib.loads(z.read(app+'Info.plist'))
    assert info['MinimumOSVersion']=='10.0' and info['CFBundleShortVersionString']=='0.8.6' and 'audio' in info['UIBackgroundModes']
    binary=z.extract(app+info['CFBundleExecutable'],tmp)
    for arch in ('armv7','arm64'):
        dump=run('otool','-arch',arch,'-l',binary)
        assert re.search(r'LC_VERSION_MIN_IPHONEOS\s+cmdsize 16\s+version 10\.0',dump), arch
        assert 'PrivateFrameworks' not in run('otool','-arch',arch,'-L',binary)
print('iOS 10.0, armv7 + arm64, public framework dependencies and UI verified')
pe=exe.read_bytes()
offset=struct.unpack_from('<I',pe,60)[0]
assert pe[offset:offset+6]==b'PE\0\0L\x01'
opt=offset+24
assert struct.unpack_from('<H',pe,opt)[0]==0x10b
assert struct.unpack_from('<HH',pe,opt+40)==(5,1)
assert struct.unpack_from('<HH',pe,opt+48)==(5,1)
assert struct.unpack_from('<H',pe,opt+68)[0]==2
imports=run('objdump','-p',exe)
allowed={'kernel32.dll','msvcrt.dll','user32.dll','gdi32.dll','gdiplus.dll','ole32.dll','comdlg32.dll','shell32.dll','wininet.dll'}
dlls=set(re.findall(r'DLL Name: (\S+)',imports.lower(),re.I))
assert dlls==allowed,dlls
for name in ('GetTickCount64','GetFileInformationByHandleEx','AcquireSRWLockExclusive','InitializeConditionVariable','InitializeCriticalSectionEx','GetSystemTimePreciseAsFileTime'):
    assert name not in imports,name
print('Windows x86 GUI, OS and subsystem 5.1, imports screened against known incompatibilities')
