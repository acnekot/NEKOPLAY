"""Use the exact CRT and import libraries Zig selected, with XP GUI linker settings."""
from pathlib import Path
import os, re, struct, subprocess
pack = struct.pack
# Reuse the original application icon in the PE resource section.
def record(kind, ordinal, payload):
    header = pack('<IIHHHHIHHII',len(payload),32,65535,kind,65535,ordinal,0,0x1030,0,0,0)
    return header + payload + bytes(-len(payload) % 4)

ico = Path('../../desktop/icons/icon.ico').read_bytes()
num = struct.unpack_from('<H',ico,4)[0]
res = bytearray(record(0,0,b''))
group = bytearray(ico[:6])
for i in range(num):
    off = 6 + 16*i
    n,start = struct.unpack_from('<II',ico,off+8)
    res += record(3,i+1,ico[start:start+n])
    group += ico[off:off+12]+pack('<H',i+1)
res += record(14,1,group)
Path('build/icon.res').write_bytes(res)
line = next(x for x in Path('build/link.log').read_text().splitlines() if x.startswith('lld-link '))
# Zig 0.11 prints paths without quoting spaces.
libs = re.findall(r'(/[^\n]*?/o/[a-f0-9]{32}/[^ ]+\.(?:lib|obj))(?= |$)',line[line.index('___ImageBase')+len('___ImageBase'):])
if not libs or not all(Path(p).is_file() for p in libs):
    raise RuntimeError('Missing Zig runtime libraries. Check build/link.log and use Zig 0.11.0.')
subprocess.run([os.environ.get('ZIG','zig'),'lld-link','/machine:x86','/subsystem:windows,5.01',
    '/osversion:5.1','/entry:WinMainCRTStartup','/stack:2097152','/include:__tls_index',
    '/alternatename:__image_base__=___ImageBase','-lldmingw','/opt:ref','/opt:icf',
    '/out:build/NEKOPLAY-Lite.exe','build/main.o','build/audio.o','build/icon.res',*libs],check=True)
