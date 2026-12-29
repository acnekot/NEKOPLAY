#!/usr/bin/env python3
"""安卓应用内增量更新用的增量包：给旧版本各生成一份「旧安装包 → 这次的安装包」。

应用拿本机装着的安装包和增量包拼出这次发布的安装包，一个字节都不差才装（拼的代码是 jvm/…/UpdatePatch.kt）；
没有对应的增量包、拼不出来或校验不对，应用自己改下完整的包，所以这里漏一份、整个失败都不要紧。

安装包里的文件是压缩过的，直接比几乎省不了。这里把有变化的文件解开再用 bsdiff 比，并记下压缩级别，
应用拼的时候压回去。压不回一模一样的（换了打包工具时可能发生）就不解开，照样能用，只是包会大。

文件名：<安装包名>.from-<旧安装包 SHA-256 的前 12 位>.patch。应用按这个名字找。
增量包放在同一个 Release 里，也写进 SHA256SUMS。

用法（需要 bsdiff；make 还要环境变量 GH_TOKEN、GITHUB_REPOSITORY）：
  make <目录> <canary|nightly|beta>   给目录里的每个 apk 生成增量包，放回同一个目录
  diff <旧> <新> <增量包>              只做一份
  apply <旧> <增量包> <新>             拼回去

格式（整数都是小端）：
  "NKPATCH1" | 旧大小 u64 | 新大小 u64 | 旧 SHA-256 | 新 SHA-256
  三段各自的：解压后大小 u64、压缩后大小 u64、LZMA 参数 u8、字典大小 u32
  三段内容，都是裸 LZMA1：
    说明  全是变长整数：旧包里要解开的段（个数；每段：前面隔多少字节、压缩后大小、解开大小）
          新包里要压回去的段（个数；每段：前面隔多少字节、压缩级别、解开大小）
          bsdiff 的步骤（个数；每步：加差值的长度、新内容的长度、旧内容里跳多远，跳的用 zigzag）
    差值  旧内容加上它等于新内容
    新内容
"""
import bz2
import concurrent.futures
import hashlib
import io
import lzma
import os
import struct
import subprocess
import sys
import tempfile
import time
import zipfile
import zlib

MAGIC = b"NKPATCH1"
DICT = 16 << 20
WORTH = 0.7  # 省不到三成就不发，直接下完整的
LEVELS = (9, 6, 8, 7, 5, 4)
# 给哪些旧版本做：频道 → 每个频道最近几版。Canary 一天能出十几版，留着的都做
BASES = {
    "canary": {"canary": 8, "nightly": 2, "beta": 1},
    "nightly": {"nightly": 5, "canary": 3, "beta": 1},
    "beta": {"beta": 3, "nightly": 3, "canary": 3},
}


def sha256(b):
    return hashlib.sha256(b).digest()


# ---------- 解开和压回去 ----------


def deflate(raw, level):
    z = zlib.compressobj(level, zlib.DEFLATED, -15)
    return z.compress(raw) + z.flush()


def members(apk):
    """压缩过的每个文件：(开始, 结束, 压缩后的内容)，按位置排"""
    out = []
    with zipfile.ZipFile(io.BytesIO(apk)) as z:
        for i in z.infolist():
            if i.compress_type != zipfile.ZIP_DEFLATED or i.compress_size == 0:
                continue
            name, extra = struct.unpack_from("<HH", apk, i.header_offset + 26)
            at = i.header_offset + 30 + name + extra
            out.append((at, at + i.compress_size, apk[at:at + i.compress_size]))
    return sorted(out)


def unpack(apk, same, repack):
    """把和另一边不一样的文件解开 → (解开后的整包, 段)。repack：还要找出压缩级别，压不回原样的不解开"""
    out, parts, last = io.BytesIO(), [], 0
    for start, end, packed in members(apk):
        if packed in same:
            continue
        raw = zlib.decompress(packed, -15)
        level = next((n for n in LEVELS if deflate(raw, n) == packed), None) if repack else 0
        if level is None or not raw:
            print(f"::notice::有一个文件压不回原样（{len(packed)} 字节），不解开")
            continue
        out.write(apk[last:start])
        out.write(raw)
        parts.append((start - last, level if repack else end - start, len(raw)))
        last = end
    out.write(apk[last:])
    return out.getvalue(), parts


def pack(data, parts):
    out, at = io.BytesIO(), 0
    for gap, level, raw in parts:
        out.write(data[at:at + gap])
        at += gap
        out.write(deflate(data[at:at + raw], level))
        at += raw
    out.write(data[at:])
    return out.getvalue()


# ---------- 增量包 ----------


def num(n):
    out = bytearray()
    while n > 0x7f:
        out.append(n & 0x7f | 0x80)
        n >>= 7
    out.append(n)
    return bytes(out)


def nums(b):
    v = s = 0
    for x in b:
        v |= (x & 0x7f) << s
        s += 7
        if x < 0x80:
            yield v
            v = s = 0


def lzma1(props, size):
    return [{"id": lzma.FILTER_LZMA1, "preset": 9 | lzma.PRESET_EXTREME, "lc": props % 9, "lp": props // 9 % 5, "pb": props // 45,
             "dict_size": min(DICT, max(4096, size))}]


def steps(old, new, folder):
    """bsdiff → (步骤, 差值, 新内容)"""
    a, b, c = (os.path.join(folder, n) for n in ("old", "new", "diff"))
    for path, data in ((a, old), (b, new)):
        with open(path, "wb") as f:
            f.write(data)
    subprocess.run(["bsdiff", a, b, c], check=True)
    with open(c, "rb") as f:
        d = f.read()
    n, m = struct.unpack_from("<QQ", d, 8)
    ctrl = bz2.decompress(d[32:32 + n])
    signed = [(v & (1 << 63) - 1) * (-1 if v >> 63 else 1) for v, in struct.iter_unpack("<Q", ctrl)]
    tail = d[32 + n + m:]
    return list(zip(*[iter(signed)] * 3)), bz2.decompress(d[32 + n:32 + n + m]), bz2.decompress(tail) if tail else b""


def diff(old, new):
    was, now = members(old), members(new)
    a, unpacked = unpack(old, {m[2] for m in now}, False)
    b, repack = unpack(new, {m[2] for m in was}, True)
    with tempfile.TemporaryDirectory() as t:
        ctrl, delta, extra = steps(a, b, t)
    meta = b"".join(num(len(part)) + b"".join(num(n) for row in part for n in row) for part in (unpacked, repack))
    meta += num(len(ctrl)) + b"".join(num(x) + num(y) + num(z * 2 if z >= 0 else -z * 2 - 1) for x, y, z in ctrl)
    head, body = MAGIC + struct.pack("<QQ", len(old), len(new)) + sha256(old) + sha256(new), b""
    # LZMA 参数是拿真实的包试出来的，换别的只差百分之一二
    for raw, props in ((meta, 3), (delta, 3), (extra, 93)):
        z = lzma.compress(raw, lzma.FORMAT_RAW, filters=lzma1(props, len(raw)))
        head += struct.pack("<QQBI", len(raw), len(z), props, min(DICT, max(4096, len(raw))))
        body += z
    out = head + body
    if apply(old, out) != new:
        raise ValueError("拼回来的和原来的不一样")
    return out


def apply(old, patch):
    size, total = struct.unpack_from("<QQ", patch, 8)
    if patch[:8] != MAGIC or size != len(old) or patch[24:56] != sha256(old):
        raise ValueError("增量包和旧安装包对不上")
    at, parts = 88 + 3 * 21, []
    for i in range(3):
        raw, n, props, _ = struct.unpack_from("<QQBI", patch, 88 + i * 21)
        parts.append(lzma.decompress(patch[at:at + n], lzma.FORMAT_RAW, filters=lzma1(props, raw)))
        at += n
    v, delta, extra = nums(parts[0]), parts[1], parts[2]

    def rows():
        return [(next(v), next(v), next(v)) for _ in range(next(v))]
    a, last = io.BytesIO(), 0
    for gap, n, raw in rows():
        a.write(old[last:last + gap])
        a.write(zlib.decompress(old[last + gap:last + gap + n], -15))
        last += gap + n
    a.write(old[last:])
    a, repack, b = a.getvalue(), rows(), io.BytesIO()
    pos = d = e = 0
    for x, y, z in rows():
        if pos < 0 or pos + x > len(a):
            raise ValueError("差值用到了旧内容外面")
        b.write(add(a[pos:pos + x], delta[d:d + x]))
        b.write(extra[e:e + y])
        d, e, pos = d + x, e + y, pos + x + (z >> 1 ^ -(z & 1))
    new = pack(b.getvalue(), repack)
    if len(new) != total or sha256(new) != patch[56:88]:
        raise ValueError("拼出来的校验值不对")
    return new


def add(a, b):
    """逐字节相加（溢出丢掉）。当成大整数一次算完，比一个个字节算快得多"""
    n, low = len(a), int.from_bytes(b"\x7f" * len(a), "little")
    x, y = int.from_bytes(a, "little"), int.from_bytes(b, "little")
    return ((x & low) + (y & low) ^ (x ^ y) & ~low & (1 << 8 * n) - 1).to_bytes(n, "little")


# ---------- 发布时 ----------


def bases(kind):
    """→ [(版本, {去掉前缀的文件名: 文件})]，新的在前"""
    import canary
    want, out = BASES[kind], []
    rel = canary.release()
    if rel:
        old = canary.groups(canary.assets(rel))
        ids = sorted((i for i in old if "build.json" in old[i]), key=canary.order, reverse=True)
        out += [("canary." + i, old[i]) for i in ids[:want["canary"]]]
    rels = sorted((r for r in canary.get("releases?per_page=60") if r["tag_name"].startswith("v") and not r["draft"]),
                  key=lambda r: r["published_at"], reverse=True)
    for ch, keep in (("nightly", lambda r: "-nightly." in r["tag_name"]), ("beta", lambda r: not r["prerelease"])):
        out += [(r["tag_name"], {a["name"]: a for a in r["assets"]}) for r in [r for r in rels if keep(r)][:want[ch]]]
    return out


def one(name, new, tag, asset, folder, tmp):
    """做一份放进目录；出错只提示"""
    import canary
    try:
        t0 = time.time()
        old = canary.content(asset)
        if "sha256:" + sha256(old).hex() != asset.get("digest"):
            raise ValueError("下回来的旧安装包校验值不对")
        if old == new:
            return
        p = diff(old, new)
        rate = len(p) / len(new)
        print(f"{name} ← {tag}：{len(p) / 1e6:.2f} MB，完整的 {rate:.0%}，用时 {time.time() - t0:.0f} 秒", flush=True)
        if rate > WORTH:
            return
        out = f"{name}.from-{sha256(old).hex()[:12]}.patch"
        # 写完整了再放进去：中途被停掉时，要发布的目录里不会有半个
        with open(os.path.join(tmp, out), "wb") as f:
            f.write(p)
        os.replace(os.path.join(tmp, out), os.path.join(folder, out))
    except Exception as e:
        print(f"::warning::{name} ← {tag} 的增量包没做成：{e}", flush=True)


def make(folder, kind):
    import canary
    if canary.groups([{"name": n} for n in os.listdir(folder)]):
        raise SystemExit("要在加 Canary 前缀之前做")
    old = bases(kind)
    # 费时间的是 bsdiff 和压缩，都不占 Python 的锁，用线程就行
    beside = os.path.dirname(os.path.abspath(folder))
    with tempfile.TemporaryDirectory(dir=beside) as tmp, concurrent.futures.ThreadPoolExecutor(os.cpu_count()) as pool:
        for name in sorted(n for n in os.listdir(folder) if n.endswith(".apk")):
            with open(os.path.join(folder, name), "rb") as f:
                new = f.read()
            for tag, files in old:
                if name in files:
                    pool.submit(one, name, new, tag, files[name], folder, tmp)


def main(args):
    if args[:1] == ["make"]:
        make(*args[1:])
    elif args[:1] in (["diff"], ["apply"]):
        a, b = (open(p, "rb").read() for p in args[1:3])
        with open(args[3], "wb") as f:
            f.write(diff(a, b) if args[0] == "diff" else apply(a, b))
    else:
        raise SystemExit(__doc__)


if __name__ == "__main__":
    sys.dont_write_bytecode = True
    main(sys.argv[1:])
