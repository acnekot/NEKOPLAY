#!/usr/bin/env python3
"""patch.py 的测试，要装 bsdiff，不联网。跑法：python3 .github/scripts/test_patch.py

  test_patch.py sample <目录>   重新生成应用单测用的样本：old.apk、new.apk、sample.patch
"""
import io
import os
import random
import sys
import tempfile
import unittest
import zipfile

HERE = os.path.dirname(os.path.abspath(__file__))
sys.dont_write_bytecode = True
sys.path.insert(0, HERE)
import canary  # noqa: E402
import patch  # noqa: E402


def code(seed, n):
    """像代码的内容：有重复、压得动，也有压不动的一截"""
    r = random.Random(seed)
    words = [bytes(r.randrange(256) for _ in range(r.randrange(3, 12))) for _ in range(400)]
    return b"".join(r.choice(words) for _ in range(n)) + bytes(r.randrange(256) for _ in range(3000))


def apk(parts):
    """parts：[(名字, 内容, 压缩级别；0 = 不压)]"""
    out = io.BytesIO()
    with zipfile.ZipFile(out, "w") as z:
        for name, data, level in parts:
            i = zipfile.ZipInfo(name, (1981, 1, 1, 1, 1, 2))
            z.writestr(i, data, zipfile.ZIP_DEFLATED if level else zipfile.ZIP_STORED, level or None)
    return out.getvalue()


def pair():
    a = code(1, 9000)
    b = a[:20000] + b"new code " * 40 + a[20000:41000] + a[41500:] + code(2, 300)
    same = ("res/icon.png", code(3, 400), 9)
    old = apk([same, ("classes.dex", a, 6), ("lib/a.so", code(4, 300), 0), ("gone.txt", b"only in the old one " * 20, 9), ("META-INF/v", b"1.0\n", 9)])
    new = apk([same, ("classes.dex", b, 6), ("lib/a.so", code(4, 300), 0), ("fresh.bin", code(5, 200), 9), ("META-INF/v", b"1.1\n", 9)])
    return old, new


class PatchTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.old, cls.new = pair()
        cls.patch = patch.diff(cls.old, cls.new)

    def test_rebuilds_the_exact_package(self):
        self.assertEqual(self.new, patch.apply(self.old, self.patch))
        self.assertLess(len(self.patch), len(self.new) / 4)

    def test_wrong_base_or_damage_is_noticed(self):
        with self.assertRaises(ValueError):
            patch.apply(self.new, self.patch)
        for at in (3, 60, 100, 200, len(self.patch) - 9):
            bad = bytearray(self.patch)
            bad[at] ^= 0x55
            with self.assertRaises(Exception, msg=at):
                patch.apply(self.old, bytes(bad))

    def test_file_that_cannot_be_recompressed_is_left_alone(self):
        """别的工具压的（这里用不同的 memLevel）压不回原样：照原样比，结果还是对的"""
        import zlib
        raw = code(1, 9000)
        z = zlib.compressobj(9, zlib.DEFLATED, -15, 1)
        odd = z.compress(raw) + z.flush()
        body = apk([("classes.dex", raw, 6)])
        at, end, packed = patch.members(body)[0]
        with zipfile.ZipFile(io.BytesIO(body)) as f:
            i = f.getinfo("classes.dex")
        self.assertNotEqual(packed, odd)
        # 换掉压缩内容，并改好两处记录的大小和目录位置
        new = body[:at] + odd + body[end:]
        size, now, move = i.compress_size.to_bytes(4, "little"), len(odd).to_bytes(4, "little"), len(odd) - len(packed)
        tail = new.index(b"PK\x01\x02")
        new = new[:18] + new[18:22].replace(size, now) + new[22:tail + 20] + now + new[tail + 24:]
        eocd = new.rindex(b"PK\x05\x06")
        new = new[:eocd + 16] + (int.from_bytes(new[eocd + 16:eocd + 20], "little") + move).to_bytes(4, "little") + new[eocd + 20:]
        self.assertEqual([odd], [m[2] for m in patch.members(new)])
        self.assertEqual([], patch.unpack(new, set(), True)[1])
        self.assertEqual(new, patch.apply(self.old, patch.diff(self.old, new)))

    def test_add_wraps_every_byte(self):
        r = random.Random(1)
        a, b = (bytes(r.randrange(256) for _ in range(500)) for _ in range(2))
        self.assertEqual(bytes((x + y) & 255 for x, y in zip(a, b)), patch.add(a, b))
        self.assertEqual(b"", patch.add(b"", b""))

    def test_make_covers_old_versions_and_survives_failures(self):
        name = "NEKOPLAY-android-arm64.apk"
        blobs = {}

        def asset(n, data, digest=None):
            blobs[n + str(len(blobs))] = data
            return {"name": n, "id": list(blobs)[-1], "digest": digest or "sha256:" + patch.sha256(data).hex()}
        other = apk([("classes.dex", code(1, 8900), 6)])
        noise = apk([("classes.dex", random.Random(9).randbytes(len(self.new)), 6)])  # 和新版毫不相干：增量包和完整的差不多大，不要
        groups = {"20261229.3": {name: asset(name, self.old), "build.json": {}}, "20261229.10": {name: asset(name, other), "build.json": {}},
                  "20261229.11": {name: asset(name, other)}}
        rel = lambda tag, at, data, digest=None: {"tag_name": tag, "prerelease": "-" in tag, "draft": False, "published_at": at, "assets": [asset(name, data, digest)]}
        rels = [rel("v0.8.7-nightly.20261228.1", "2026-12-28", noise), rel("v0.8.7-nightly.20261229.1", "2026-12-29", self.old + b"x", "sha256:0"),
                rel("v0.8.7", "2026-12-28", self.new), rel("lite-v0.8.6", "2026-12-25", self.old)]
        keep = {k: getattr(canary, k) for k in ("release", "assets", "groups", "get", "content")}
        canary.release, canary.assets, canary.get = lambda: {"id": 1}, lambda r: [], lambda p: rels
        canary.groups = lambda files: groups if not files or "id" in files[0] else keep["groups"](files)
        canary.content = lambda a: blobs[a["id"]]
        try:
            self.assertEqual(["canary.20261229.10", "canary.20261229.3", "v0.8.7-nightly.20261229.1", "v0.8.7-nightly.20261228.1", "v0.8.7"],
                             [t for t, _ in patch.bases("canary")], "新的在前；没传完的、别的标签不算")
            with tempfile.TemporaryDirectory() as t:
                dist = os.path.join(t, "dist")
                os.makedirs(dist)
                with open(os.path.join(dist, name), "wb") as f:
                    f.write(self.new)
                patch.make(dist, "canary")
                want = {name} | {f"{name}.from-{patch.sha256(o).hex()[:12]}.patch" for o in (self.old, other)}
                self.assertEqual(want, set(os.listdir(dist)), "校验值不对的、省不了多少的、内容一样的都不出")
                self.assertEqual(["dist"], os.listdir(t))
        finally:
            for k, v in keep.items():
                setattr(canary, k, v)


if __name__ == "__main__":
    if sys.argv[1:2] == ["sample"]:
        o, n = pair()
        for f, data in (("old.apk", o), ("new.apk", n), ("sample.patch", patch.diff(o, n))):
            with open(os.path.join(sys.argv[2], f), "wb") as h:
                h.write(data)
    else:
        unittest.main()
