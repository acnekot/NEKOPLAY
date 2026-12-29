#!/usr/bin/env python3
"""canary.py 的测试：本机起一个假的 GitHub 接口，不联网。跑法：python3 .github/scripts/test_canary.py"""
import datetime
import hashlib
import http.server
import json
import os
import re
import sys
import tempfile
import threading
import unittest
import urllib.parse

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
sys.dont_write_bytecode = True
sys.path.insert(0, HERE)
T0 = "2026-12-26T02:00:00Z"


def now_iso():
    return datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")


class Hub:
    """假 GitHub：只做 canary.py 用到的接口"""

    def __init__(self):
        self.releases, self.assets, self.blobs, self.runs = [], {}, {}, []
        self.commits, self.changed, self.tags = {}, {}, []
        self.latest, self.next, self.fail = "v0.8.6", 100, []

    def commit(self, sha, title, hour):
        self.commits[sha] = {"sha": sha, "commit": {"message": title + "\n\n正文", "committer": {"date": f"2026-12-26T{hour:02}:00:00Z"}}}

    def names(self):
        return sorted(a["name"] for a in self.assets.values())

    def handle(self, method, path, query, body, base):
        if self.fail and self.fail[0] == method:
            self.fail.pop(0)
            return 502, {}
        if m := re.fullmatch(r"/dl/(\d+)", path):
            return 200, self.blobs[int(m[1])]
        path = path.removeprefix("/repos/o/r/")
        if path == "releases" and method == "POST":
            d = json.loads(body)
            r = {**d, "id": 1, "created_at": T0, "published_at": T0, "upload_url": base + "/repos/o/r/releases/1/assets{?name,label}"}
            self.releases.append(r)
            if d.get("make_latest") != "false" and not d["prerelease"]:
                self.latest = d["tag_name"]
            return 201, r
        if path == "releases":
            return 200, self.releases
        if path == "releases/latest":
            return 200, {"tag_name": self.latest}
        if m := re.fullmatch(r"releases/tags/(.+)", path):
            r = next((r for r in self.releases if r["tag_name"] == m[1]), None)
            return (200, r) if r else (404, {})
        if path == "releases/1" and method == "PATCH":
            d = json.loads(body)
            r = next(r for r in self.releases if r["id"] == 1)
            if d.get("make_latest") != "false":
                self.latest = r["tag_name"]
            r.update(d)
            return 200, r
        if path == "releases/1/assets" and method == "POST":
            name = query["name"][0]
            if any(a["name"] == name for a in self.assets.values()):
                return 422, {"errors": [{"code": "already_exists"}]}
            self.next += 1
            a = {"id": self.next, "name": name, "size": len(body), "state": "uploaded", "digest": "sha256:" + hashlib.sha256(body).hexdigest(),
                 "created_at": now_iso(), "browser_download_url": f"{base}/dl/{self.next}"}
            self.assets[self.next], self.blobs[self.next] = a, body
            return 201, a
        if path == "releases/1/assets":
            page = int(query["page"][0])
            return 200, list(self.assets.values())[(page - 1) * 100:page * 100]
        if m := re.fullmatch(r"releases/assets/(\d+)", path):
            if method == "DELETE":
                return (204, {}) if self.assets.pop(int(m[1]), None) else (404, {})
            a, name = self.assets[int(m[1])], json.loads(body)["name"]
            if any(x["name"] == name for x in self.assets.values()):
                return 422, {}
            a["name"] = name
            return 200, a
        if path == "actions/workflows/check.yml/runs":
            keep = lambda r: ("head_sha" not in query or r["head_sha"] == query["head_sha"][0]) and ("branch" not in query or r["head_branch"] == query["branch"][0])
            return 200, {"workflow_runs": [r for r in reversed(self.runs) if keep(r)]}
        if m := re.fullmatch(r"commits/(\w+)", path):
            return 200, self.commits[m[1]]
        if m := re.fullmatch(r"compare/([\w.-]+?)\.\.\.(\w+)", path):
            keys = list(self.commits)
            between = keys[keys.index(m[1]) + 1:keys.index(m[2]) + 1]
            return 200, {"status": "ahead" if between else "behind", "commits": [self.commits[k] for k in between],
                         "files": [{"filename": f} for k in between for f in self.changed.get(k, ["shared/src/A.kt"])]}
        if m := re.fullmatch(r"git/matching-refs/tags/(.+)", path):
            return 200, [{"ref": "refs/tags/" + t} for t in self.tags if t.startswith(m[1])]
        return 500, {"unexpected": f"{method} {path}"}


class CanaryTest(unittest.TestCase):
    def setUp(self):
        hub = self.hub = Hub()

        class Handler(http.server.BaseHTTPRequestHandler):
            def reply(self):
                u = urllib.parse.urlsplit(self.path)
                body = self.rfile.read(int(self.headers.get("Content-Length") or 0))
                code, out = hub.handle(self.command, u.path, urllib.parse.parse_qs(u.query), body, f"http://127.0.0.1:{self.server.server_port}")
                raw = out if isinstance(out, bytes) else json.dumps(out).encode()
                self.send_response(code)
                self.send_header("Content-Length", str(0 if code == 204 else len(raw)))
                self.end_headers()
                if code != 204:
                    self.wfile.write(raw)

            do_GET = do_POST = do_PATCH = do_DELETE = reply

            def log_message(self, *a):
                pass

        self.server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        threading.Thread(target=self.server.serve_forever, kwargs={"poll_interval": .02}, daemon=True).start()
        self.tmp = tempfile.TemporaryDirectory()
        self.out = os.path.join(self.tmp.name, "out")
        os.environ.update(GH_TOKEN="t", GITHUB_REPOSITORY="o/r", GITHUB_API_URL=f"http://127.0.0.1:{self.server.server_port}", RETRY_GAP="0",
                          GITHUB_OUTPUT=self.out)
        sys.modules.pop("canary", None)
        import canary
        self.c = canary
        self.cwd = os.getcwd()
        os.chdir(self.tmp.name)
        os.makedirs("shared/src/cc/catsuki/nekoplay")
        with open("shared/src/cc/catsuki/nekoplay/Version.kt", "w") as f:
            f.write('const val APP_VERSION = "0.8.6"\n')

    def tearDown(self):
        os.chdir(self.cwd)
        self.server.shutdown()
        self.server.server_close()
        self.tmp.cleanup()

    # ---------- 帮手 ----------

    def publish(self, sha, build_id, *more):
        os.environ["GITHUB_SHA"] = sha
        d = tempfile.mkdtemp(dir=self.tmp.name)
        for f in ("NEKOPLAY-1.8.6.msi", "NEKOPLAY-android-arm64.apk", "nekoplay_0.8.6_amd64.deb", *more):
            with open(os.path.join(d, f), "w") as h:
                h.write(sha + f)
        self.c.prefix(d, build_id)
        self.sums(d)
        self.c.upload(d, build_id)

    def sums(self, d, old=""):
        text = old + "".join(f"{self.c.sha256(os.path.join(d, f))}  {f}\n" for f in sorted(os.listdir(d)) if f.startswith("canary-"))
        for f, t in (("SHA256SUMS", text), ("SHA256SUMS.asc", "sig")):
            with open(os.path.join(d, f), "w") as h:
                h.write(t)

    def run_check(self, sha, conclusion, event="push", branch="main"):
        n = len(self.hub.runs) + 1
        self.hub.runs.append({"id": n, "head_sha": sha, "head_branch": branch, "event": event, "html_url": f"https://x/{n}",
                              "status": "completed" if conclusion else "in_progress", "conclusion": conclusion})

    def sync(self):
        self.c.sync()
        return json.loads(self.hub.blobs[next(i for i, a in self.hub.assets.items() if a["name"] == "canary.json")])["builds"]

    # ---------- 测试 ----------

    def test_release_is_invisible_to_other_channels(self):
        self.hub.commit("a1", "A", 1)
        self.publish("a1", "20261226.1")
        self.sync()
        r = self.hub.releases[0]
        self.assertEqual("canary", r["tag_name"])
        self.assertFalse(r["prerelease"], "标成预发布，老版本的 Nightly 用户就会收到")
        self.assertEqual("v0.8.6", self.hub.latest, "不能变成 Latest")
        self.hub.latest = "canary"
        with self.assertRaises(SystemExit):
            self.c.sync()

    def test_publish_first_check_later(self):
        self.hub.commit("a1", "改了 A (#1) [skip ci]", 1)
        self.run_check("a1", None)
        self.publish("a1", "20261226.1")
        b = self.sync()
        self.assertEqual(["v0.8.6-canary.20261226.1", "running", "- 改了 A (#1)", "a1"], [b[0]["tag"], b[0]["check"], b[0]["notes"], b[0]["commit"]])
        self.assertEqual(3, len(b[0]["files"]), "校验文件和 build.json 不算安装包")
        self.assertEqual(hashlib.sha256(b"a1NEKOPLAY-1.8.6.msi").hexdigest(), b[0]["files"][0]["sha256"])
        self.hub.runs[0].update(status="completed", conclusion="failure")
        self.assertEqual("fail", self.sync()[0]["check"])
        self.assertIn("测试没通过", self.hub.releases[0]["body"])
        self.hub.runs[0].update(conclusion="success")  # 重跑过了
        self.assertEqual("pass", self.sync()[0]["check"])
        self.assertEqual(1, self.hub.names().count("canary.json"))
        self.assertNotIn("canary.next.json", self.hub.names())

    def test_pr_checks_do_not_count(self):
        self.hub.commit("a1", "A", 1)
        self.run_check("a1", "success", event="pull_request")
        self.publish("a1", "20261226.1")
        self.assertEqual("none", self.sync()[0]["check"])

    def test_parallel_builds(self):
        """连着合两个 PR：同时占号不撞；先合的后传完，也还是排在后合的下面"""
        self.hub.commit("a1", "A", 1)
        self.hub.commit("b2", "B", 2)
        now = datetime.datetime(2026, 12, 25, 17, 0, tzinfo=datetime.timezone.utc)  # 北京已经是 26 日
        self.assertEqual(["20261226.1", "20261226.2"], [self.c.reserve(now), self.c.reserve(now)])
        stale = self.c.assets
        self.c.assets = lambda rel: []  # 两边同时看，都以为还没人占
        try:
            self.assertEqual("20261226.3", self.c.reserve(now))
        finally:
            self.c.assets = stale
        self.publish("b2", "20261226.1")
        self.publish("a1", "20261226.2")
        b = self.sync()
        self.assertEqual(["b2", "a1"], [x["commit"] for x in b])
        self.assertEqual(["- B", "- A"], [x["notes"] for x in b])
        self.assertEqual(["canary-20261226.3_lock"], [n for n in self.hub.names() if n.endswith("_lock")], "传完的把占号文件删掉")

    def test_build_number_matches_the_release_page(self):
        now = datetime.datetime(2026, 12, 27, 17, 0, tzinfo=datetime.timezone.utc)  # 北京已经是 28 日
        self.assertEqual("canary.20261228.1", self.c.build_number("canary", now=now))
        self.assertEqual("canary.20261228.2", self.c.build_number("canary", now=now))
        self.assertEqual("nightly.20261228.3", self.c.build_number("nightly", "v0.8.7-nightly.20261228.3", now))
        for bad in ("v0.8.7", "v0.8.7-nightly.1"):
            with self.assertRaises(SystemExit):
                self.c.build_number("nightly", bad)

        def add(tag, at, body=""):
            self.hub.releases.append({"id": 9, "tag_name": tag, "prerelease": "-" in tag, "published_at": at, "body": body})
        add("v0.8.6", "2026-12-27T15:59:59Z")  # 北京还是 27 日
        add("v0.8.6-nightly.20261228.1", "2026-12-27T16:30:00Z")
        self.assertEqual("beta.20261228.1", self.c.build_number("beta", now=now), "Canary、Nightly 和昨天发的不算")
        add("v0.8.7", "2026-12-27T16:00:00Z", "说明\n<!-- build beta.20261228.1 -->\n")
        self.assertEqual("beta.20261228.2", self.c.build_number("beta", now=now))
        # 补包时拿回同一个号
        self.assertEqual("beta.20261228.1", self.c.build_of("v0.8.7"))
        self.assertEqual("nightly.20261228.1", self.c.build_of("v0.8.6-nightly.20261228.1"))
        with self.assertRaises(SystemExit):
            self.c.build_of("v0.8.6")

    def test_reserved_number_is_not_given_away(self):
        """编号打包前就写进包里了：这一份打得再慢，当天也不能把号给别的包"""
        ago = lambda h: (datetime.datetime.now(datetime.timezone.utc) - datetime.timedelta(hours=h)).strftime("%Y-%m-%dT%H:%M:%SZ")
        self.hub.commit("a1", "A", 1)
        self.publish("a1", "20261226.1")
        for i, (name, h) in enumerate((("20261226.2_lock", 5), ("20261226.2_a.msi", 5), ("20261224.1_lock", 50))):
            self.hub.assets[i + 1] = {"id": i + 1, "name": "canary-" + name, "size": 1, "created_at": ago(h), "digest": None}
        self.sync()
        self.assertEqual(["canary-20261226.2_lock"], [n for n in self.hub.names() if n.endswith("_lock") or "26.2_" in n])
        now = datetime.datetime(2026, 12, 26, 8, 0, tzinfo=datetime.timezone.utc)
        self.assertEqual("20261226.3", self.c.reserve(now))

    def test_nightly_plan(self):
        now = datetime.datetime(2026, 12, 26, 15, 0, tzinfo=datetime.timezone.utc)

        def plan(sha):
            open(self.out, "w").close()
            self.c.nightly_plan(sha, now)
            return dict(x.split("=", 1) for x in open(self.out).read().split())
        self.hub.commit("a1", "A", 1)
        self.hub.commit("b2", "修测试", 2)
        self.hub.commit("c3", "C", 3)
        self.hub.changed["b2"] = ["desktop/src/test/kotlin/X.kt", "CHANGELOG.md", "docs/a/b.png"]
        self.assertEqual({"tag": "v0.8.6-nightly.20261226.1", "changed": "true"}, plan("a1"))
        self.hub.tags = ["v0.8.6-nightly.20261226.9", "v0.8.6-nightly.20261226.10"]
        self.hub.commits = {"v0.8.6-nightly.20261226.10": self.hub.commits["a1"], **self.hub.commits}
        for t, at in (("v0.8.6-nightly.20261226.9", "01"), ("v0.8.6-nightly.20261226.10", "02"), ("v0.8.7-beta.1", "03")):
            self.hub.releases.append({"id": 9, "tag_name": t, "prerelease": True, "published_at": f"2026-12-26T{at}:00:00Z"})
        self.hub.changed["a1"] = []
        self.assertEqual("false", plan("a1")["changed"], "同一份代码")
        self.assertEqual("false", plan("b2")["changed"], "只改了测试和文档")
        self.assertEqual({"tag": "v0.8.6-nightly.20261226.11", "changed": "true"}, plan("c3"))

    def test_old_builds_and_leftovers_are_removed(self):
        for i in range(1, 11):
            self.hub.commit(f"c{i}", f"第 {i} 个", i)
            self.publish(f"c{i}", f"20261226.{i}")
        self.hub.assets[1] = {"id": 1, "name": "canary-20261225.9_a.msi", "size": 1, "created_at": "2026-12-25T00:00:00Z", "digest": None}
        self.hub.assets[2] = {"id": 2, "name": "canary-20261226.11_a.msi", "size": 1, "created_at": now_iso(), "digest": None}
        self.assertEqual([f"20261226.{i}" for i in range(10, 2, -1)], [x["id"] for x in self.sync()])
        left = {n.split("_")[0] for n in self.hub.names() if n.startswith("canary-")}
        self.assertEqual({f"canary-20261226.{i}" for i in range(3, 12)}, left, "正在传的 .11 要留着，断掉的旧文件清掉")

    def test_patches_only_stay_with_the_latest_builds(self):
        """增量包跟着这一版写进清单，更旧的清掉；一个增量包传不上，不耽误这一版发布"""
        name = "NEKOPLAY-android-arm64.apk.from-0123456789ab.patch"
        for i in range(1, 5):
            self.hub.commit(f"c{i}", f"第 {i} 个", i)
            self.publish(f"c{i}", f"20261226.{i}", name)
        put = self.c.put

        def broken(rel, path, n, have):
            if n.endswith(".patch"):
                raise OSError("断了")
            return put(rel, path, n, have)
        self.c.put = broken
        self.hub.commit("c5", "第 5 个", 5)
        self.publish("c5", "20261226.5", name)
        self.c.put = put
        b = self.sync()
        self.assertEqual([3, 4, 3, 3, 3], [len(x["files"]) for x in b])
        self.assertEqual(["canary-20261226.4_" + name], [n for n in self.hub.names() if n.endswith(".patch")])

    def test_notes_cover_everything_since_last_build(self):
        for s, t in (("a1", "A"), ("b2", "B"), ("c3", "C")):
            self.hub.commit(s, t, 1)
        self.publish("a1", "20261226.9")
        self.publish("c3", "20261226.10")
        self.assertEqual(["- C\n- B", "- A"], [b["notes"] for b in self.sync()])

    def test_late_mac_package(self):
        self.hub.commit("a1", "A", 1)
        self.publish("a1", "20261226.1")
        self.c.sums("old", "20261226.1")
        self.assertEqual(["SHA256SUMS", "SHA256SUMS.asc"], sorted(os.listdir("old")))
        os.makedirs("mac")
        with open("mac/NEKOPLAY-1.8.6-arm64.dmg", "w") as f:
            f.write("mac")
        self.c.prefix("mac", "20261226.1")
        with open("old/SHA256SUMS") as f:
            self.sums("mac", f.read())
        self.c.upload("mac", "20261226.1")
        self.assertEqual(4, len(self.sync()[0]["files"]))

    def test_upload_survives_server_errors_and_repeats(self):
        self.hub.commit("a1", "A", 1)
        self.hub.fail = ["POST", "POST"]
        self.publish("a1", "20261226.1")
        self.assertEqual(6, len(self.hub.names()))
        self.publish("a1", "20261226.1")
        self.assertEqual(6, len(self.hub.names()), "同名的换掉，不会多出来")

    def test_manifest_in_body_is_safe(self):
        self.hub.commit("a1", "标题 --> <b>x</b>", 1)
        self.publish("a1", "20261226.1")
        b = self.sync()
        tail = self.hub.releases[0]["body"].split("<!-- canary.json ")[1]
        self.assertEqual(1, tail.count("-->"))
        self.assertEqual(b, json.loads(tail[:tail.index("-->")])["builds"])

    def test_workflows_agree(self):
        def read(f):
            with open(os.path.join(ROOT, ".github/workflows", f), encoding="utf-8") as h:
                return h.read()
        name = re.search(r"^name: (.+)$", read("check.yml"), re.M)[1]
        # workflow_run 的名字按通配规则匹配，特殊字符前面要加反斜杠
        name = re.sub(r"([*+?!\[\]])", r"\\\\\1", name)
        self.assertIn(f'workflows: ["{name}"]', read("canary-check.yml"), "check.yml 改名后，canary-check.yml 就收不到结果了")
        # 每个打包任务都要带上构建版本号，漏一个，那个平台的包就只显示「未发布」
        for f in ("build.yml", "mac-arm.yml"):
            for call in re.split(r"uses: \./\.github/workflows/(?:desktop|ios)\.yml\n", read(f))[1:]:
                self.assertRegex(call.split("\n\n")[0], r"\n      build: \$\{\{ needs\.(plan|number)\.outputs\.build \}\}", f)
        for pattern in json.loads(re.search(r"paths-ignore: (\[.+\])", read("build.yml"))[1]):
            sample = pattern.replace("**.md", "a/b.md").replace("**", "a/b.txt")
            self.assertRegex(sample, self.c.SAME_APP, pattern)
        for f in ("shared/src/A.kt", ".github/workflows/build.yml", "app/build.gradle.kts", "desktop/src/main/kotlin/A.kt", "docs.kt"):
            self.assertNotRegex(f, self.c.SAME_APP)


if __name__ == "__main__":
    unittest.main()
