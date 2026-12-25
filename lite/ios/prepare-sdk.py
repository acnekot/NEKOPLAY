"""Make a *local* device-only SDK copy for recent Apple linkers.

Use only for the pinned Theos 10.3 SDK. A normal Apple device SDK from a
compatible Xcode does not need this step. No SDK contents are redistributed.
"""
import argparse
from pathlib import Path
import re
import shutil
import subprocess
import tempfile

commit = '4e758fde09452752d94494591eba65624e4aa56e'
parser = argparse.ArgumentParser()
parser.add_argument('checkout',type=Path,help='Theos SDKs checkout with iPhoneOS10.3.sdk')
args = parser.parse_args()
checkout = args.checkout.resolve()
actual = subprocess.check_output(['git','rev-parse','HEAD'],cwd=checkout,text=True).strip()
if actual != commit:
    raise RuntimeError('Use the revision listed in lite/README.md')
root = Path(__file__).resolve().parent / 'build'
root.mkdir(exist_ok=True)
target = root / 'iPhoneOS10.3.sdk'
if target.exists():
    raise FileExistsError(target)
with tempfile.TemporaryDirectory(dir=root) as tmp:
    files = subprocess.check_output(['git','ls-files','-z','--','iPhoneOS10.3.sdk/'],cwd=checkout)
    if not files:
        raise RuntimeError('Missing iPhoneOS10.3.sdk in git index')
    subprocess.run(['git','checkout-index','--prefix='+tmp+'/', '-z','--stdin'],
                   cwd=checkout,input=files,check=True)
    sdk = Path(tmp) / target.name
    for p in sdk.rglob('*.tbd'):
        if p.is_symlink(): continue
        original = p.read_text()
        # Dual-device/simulator v2 stubs confuse newer TAPI versions.
        updated = re.sub(r'(?m)^(archs:\s+\[ [^\]\n]*?arm64), i386, x86_64( \])',r'\1\2',original)
        if p.name=='libobjc.A.tbd' and '_objc_msgSend_stret' not in updated:
            # The patch set extracted the arm64 export table. Restore the armv7
            # struct-return entry declared in usr/include/objc/message.h.
            updated = updated.replace('exports:\n','exports:\n  - archs:                [ armv7, armv7s ]\n    symbols:              [ _objc_msgSend_stret ]\n')
        if updated != original:
            p.write_text(updated)
    shutil.move(sdk,target)
print(target)
