#!/usr/bin/env python3
"""Canary（先发后测）的发布和测试结果回写。

所有 Canary 都放在同一个 Release「canary」里，不给每一版单独建 Release，原因是老版本的应用：
- Nightly 频道把任何「预发布」都当成 nightly，所以这个 Release 不能标成预发布；
- Beta 频道问 releases/latest，所以每次改它都带 make_latest=false；
- 发布订阅里标签不像版本号的条目会被丢掉，「canary」就不像版本号。
这样 Beta 和 Nightly 的用户，不管装的是哪个老版本，都看不到这里的包。新版本读里面的 canary.json。

文件名：canary-<编号>_<原来的文件名>，编号是 <北京日期>.<当天第几个>。
canary-<编号>_build.json 最后才传，没有它的编号当作没传完，不对外列出。
canary.json 和 Release 说明都由 sync 按「Release 里有哪些文件 + 测试跑成什么样」重新算，漏跑一次下次会补上。

用法（需要环境变量 GH_TOKEN、GITHUB_REPOSITORY）：
  build-number <频道> [标签]  打包前定下这一份的构建版本号并打印出来，如 canary.20261228.3：
                          canary 占一个编号（连着合几个 PR 时会同时打几份，先占号才不会撞），nightly 用标签里的，beta 是当天第几个带版本号的发布
  build-of <标签>          已经发布的这一版的构建版本号（给它补包时用）
  prefix <目录> <编号>     给目录里的安装包加上前缀
  upload <目录> <编号>     上传；第一次上传这个编号时附上 build.json（需要 GITHUB_SHA）
  sums <目录> <编号>       取回这一版已发布的 SHA256SUMS 和签名
  sync                    重写 canary.json 和说明，清掉旧包
  nightly-plan <提交>      这个提交要不要发 nightly、版本号是什么（写进 GITHUB_OUTPUT）
"""
import datetime
import hashlib
import json
import os
import re
import pathlib
import sys
import tempfile
import time
import urllib.error
import urllib.parse
import urllib.request

REPO = os.environ.get("GITHUB_REPOSITORY", "")
API = os.environ.get("GITHUB_API_URL", "https://api.github.com") + "/repos/" + REPO
RETRY_GAP = float(os.environ.get("RETRY_GAP", "5"))
TAG = "canary"
TITLE = "Canary（先发后测）"
KEEP = 8  # 留最近几版
KEEP_PATCHES = 2  # 只有最近几版留着增量包：应用总是升到最新的，再往前的用不上
ORPHAN_SECONDS = 2 * 3600  # 没传完的文件放多久才清：别把正在传的删了
LOCK_SECONDS = 48 * 3600  # 占号文件留久一点：编号打包前就写进包里了，当天内不能再给别的包
CHECK_WORKFLOW = "check.yml"
MAX_NOTES = 20
# 只动了这些文件时应用没有变化，不用发 nightly；和 build.yml 推 main 的 paths-ignore 一致
SAME_APP = re.compile(r"^(docs/.*|(.*/)?[^/]*\.md|\.github/ISSUE_TEMPLATE/.*|LICENSE|desktop/src/test/.*)$")
NAME = re.compile(r"^canary-(\d{8}\.\d+)_(.+)$")
CHECK_TEXT = {"pass": "测试通过", "fail": "测试没通过", "running": "正在测试", "none": "还没测试"}


class ApiError(Exception):
    def __init__(self, code, url, body):
        super().__init__(f"HTTP {code} {url} {body[:300]}")
        self.code = code


def request(method, url, body=None, data=None, headers=None, auth=True):
    """data 是 (文件路径, 类型)：上传时每次重试都重新打开"""
    if not url.startswith("http"):
        url = API + "/" + url
    for n in range(1, 5):
        h = {"Accept": "application/vnd.github+json", "User-Agent": "nekoplay-canary", **(headers or {})}
        if auth:
            h["Authorization"] = "Bearer " + os.environ["GH_TOKEN"]
        payload, file = None, None
        if body is not None:
            payload = json.dumps(body).encode()
            h["Content-Type"] = "application/json"
        if data is not None:
            file = open(data[0], "rb")
            payload = file
            h["Content-Type"] = data[1]
            h["Content-Length"] = str(os.path.getsize(data[0]))
        try:
            with urllib.request.urlopen(urllib.request.Request(url, payload, h, method=method), timeout=300) as r:
                return r.read()
        except urllib.error.HTTPError as e:
            text = e.read().decode(errors="replace")
            if e.code < 500 and e.code != 429 or n == 4:
                raise ApiError(e.code, url, text) from None
            print(f"::warning::第 {n} 次没成功：HTTP {e.code} {url}", file=sys.stderr)
        except (urllib.error.URLError, OSError) as e:
            if n == 4:
                raise
            print(f"::warning::第 {n} 次没成功：{e} {url}", file=sys.stderr)
        finally:
            if file:
                file.close()
        time.sleep(RETRY_GAP * n)


def get(path):
    return json.loads(request("GET", path))


def epoch(iso):
    return int(datetime.datetime.fromisoformat(iso.replace("Z", "+00:00")).timestamp())


def order(build_id):
    """20261226.10 排在 20261226.9 后面"""
    day, n = build_id.split(".")
    return int(day), int(n)


# ---------- Release 和里面的文件 ----------


def release():
    try:
        return get("releases/tags/" + TAG)
    except ApiError as e:
        if e.code == 404:
            return None
        raise


def create():
    # 标签指到 main 就行：每一版的提交写在 build.json 里，这个标签不跟着动
    return json.loads(request("POST", "releases", {
        "tag_name": TAG, "target_commitish": "main", "name": TITLE, "body": "第一版正在上传。",
        "draft": False, "prerelease": False, "make_latest": "false",
    }))


def assets(rel):
    """Release 自带的 assets 列表可能不全，单独翻页取"""
    out, page = [], 1
    while True:
        part = get(f"releases/{rel['id']}/assets?per_page=100&page={page}")
        out += [a for a in part if a.get("state", "uploaded") == "uploaded"]
        if len(part) < 100:
            return out
        page += 1


def content(asset):
    return request("GET", asset["browser_download_url"], headers={"Accept": "*/*"}, auth=False)


def drop(asset):
    try:
        request("DELETE", f"releases/assets/{asset['id']}")
    except ApiError as e:
        if e.code != 404:
            raise


def asset_url(rel, name):
    return rel["upload_url"].split("{")[0] + "?name=" + urllib.parse.quote(name)


def put(rel, path, name, have):
    """上传一个文件；同名的先删掉。上传断在半路会留下同名的残件，所以每次重试前都重新看一遍"""
    for a in have:
        if a["name"] == name:
            drop(a)
    url = asset_url(rel, name)
    try:
        a = json.loads(request("POST", url, data=(path, "application/octet-stream")))
    except ApiError as e:
        if e.code != 422:
            raise
        for a in get(f"releases/{rel['id']}/assets?per_page=100&page=1") + get(f"releases/{rel['id']}/assets?per_page=100&page=2"):
            if a["name"] == name:
                drop(a)
        a = json.loads(request("POST", url, data=(path, "application/octet-stream")))
    want = "sha256:" + sha256(path)
    if a.get("digest") and a["digest"] != want:
        raise SystemExit(f"::error::{name} 传上去的内容不对：{a['digest']}，应该是 {want}")
    print("已上传", name)
    return a


def sha256(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def groups(files):
    """编号 → {去掉前缀的文件名: 文件}"""
    out = {}
    for a in files:
        m = NAME.match(a["name"])
        if m:
            out.setdefault(m[1], {})[m[2]] = a
    return out


# ---------- 发一版 ----------


def beijing_day(now=None):
    return (now or datetime.datetime.now(datetime.timezone.utc)).astimezone(datetime.timezone(datetime.timedelta(hours=8))).strftime("%Y%m%d")


def reserve(now=None):
    """GitHub 不许同一个 Release 里有两个同名文件，谁先传上 lock 谁占到这个号"""
    rel = release() or create()
    day = beijing_day(now)
    n = max((order(i)[1] for i in groups(assets(rel)) if i.startswith(day + ".")), default=0)
    with tempfile.NamedTemporaryFile("w", suffix=".lock") as f:
        f.write(os.environ.get("GITHUB_RUN_ID", "local"))
        f.flush()
        while True:
            n += 1
            try:
                request("POST", asset_url(rel, f"canary-{day}.{n}_lock"), data=(f.name, "text/plain"))
                return f"{day}.{n}"
            except ApiError as e:
                if e.code != 422:
                    raise


def build_number(kind, tag="", now=None):
    """写进包里的构建版本号：<频道>.<北京日期>.<当天第几个>，Canary 和 Nightly 的跟发布页上的编号一样"""
    if kind == "canary":
        return "canary." + reserve(now)
    if kind == "nightly":
        m = re.search(r"-nightly\.(\d{8}\.\d+)$", tag)
        if not m:
            raise SystemExit(f"::error::Nightly 的标签要写成 v版本号-nightly.日期.序号：{tag}")
        return "nightly." + m[1]
    if kind != "beta":
        raise SystemExit("::error::不认识的频道：" + kind)
    # 带版本号的标签里没有日期，按当天已经发过几个来数
    day = beijing_day(now)
    today = [r for r in get("releases?per_page=100") if r["tag_name"] != TAG and "-nightly." not in r["tag_name"]
             and r.get("published_at") and beijing_day(datetime.datetime.fromisoformat(r["published_at"].replace("Z", "+00:00"))) == day]
    return f"beta.{day}.{len(today) + 1}"


def build_of(tag):
    """Nightly 从标签看；带版本号的发布从说明末尾的 <!-- build … --> 看（build.yml 发布时写的）"""
    if "-nightly." in tag:
        return build_number("nightly", tag)
    m = re.search(r"<!-- build (beta\.\d{8}\.\d+) -->", get("releases/tags/" + tag).get("body") or "")
    if not m:
        raise SystemExit(f"::error::{tag} 的说明里没有构建版本号（<!-- build beta.日期.序号 -->），补的包会和已发布的对不上")
    return m[1]


def prefix(folder, build_id):
    for f in sorted(os.listdir(folder)):
        if not NAME.match(f):
            os.rename(os.path.join(folder, f), os.path.join(folder, f"canary-{build_id}_{f}"))


def title_of(commit):
    return re.sub(r"\s*\[(skip ci|ci skip)\]", "", commit["commit"]["message"].splitlines()[0]).strip()


def build_info(build_id):
    commit = get("commits/" + os.environ["GITHUB_SHA"])
    text = pathlib.Path("shared/src/cc/catsuki/nekoplay/Version.kt").read_text(encoding="utf-8")
    return {
        "id": build_id, "version": re.search(r'APP_VERSION = "([^"]+)"', text)[1], "commit": commit["sha"],
        "time": epoch(commit["commit"]["committer"]["date"]), "title": title_of(commit),
    }


def upload(folder, build_id):
    rel = release() or create()
    have = assets(rel)
    names = sorted(f for f in os.listdir(folder) if NAME.match(f))
    if not names:
        raise SystemExit("::error::没有要发的安装包")
    for f in names:
        try:
            put(rel, os.path.join(folder, f), f, have)
        except Exception as e:
            if not f.endswith(".patch"):
                raise
            print(f"::warning::增量包 {f} 没传上，应用会下完整的包：{e}")
    # 单个安装包的 .asc 不传（一版会多出十来个文件），SHA256SUMS 有签名，里面有每个包的校验值
    for f in ("SHA256SUMS", "SHA256SUMS.asc"):
        put(rel, os.path.join(folder, f), f"canary-{build_id}_{f}", have)
    marker = f"canary-{build_id}_build.json"
    if any(a["name"] == marker for a in have):
        return
    path = os.path.join(folder, "build.json")
    with open(path, "w", encoding="utf-8") as f:
        json.dump(build_info(build_id), f, ensure_ascii=False)
    put(rel, path, marker, have)
    for a in have:
        if a["name"] == f"canary-{build_id}_lock":
            drop(a)


def sums(folder, build_id):
    os.makedirs(folder, exist_ok=True)
    group = groups(assets(release()))[build_id]
    for name in ("SHA256SUMS", "SHA256SUMS.asc"):
        pathlib.Path(folder, name).write_bytes(content(group[name]))


# ---------- 测试结果 ----------


def check_of(sha):
    """→ (pass / fail / running / none, 检查页面)。同一个提交跑过几次时，过了一次就算过"""
    rs = get(f"actions/workflows/{CHECK_WORKFLOW}/runs?head_sha={sha}&per_page=30")["workflow_runs"]
    # PR 的检查跑的是合并后的代码，和打包的提交不是同一份，不算
    rs = sorted((r for r in rs if r["event"] in ("push", "workflow_dispatch")), key=lambda r: r["id"], reverse=True)
    for r in rs:
        if r["conclusion"] == "success":
            return "pass", r["html_url"]
    for r in rs:
        if r["status"] != "completed":
            return "running", r["html_url"]
    for r in rs:
        if r["conclusion"] in ("failure", "timed_out", "startup_failure"):
            return "fail", r["html_url"]
    return "none", None  # 没跑，或者被取消了


def fill_notes(builds):
    """每一版比上一版多了哪些提交。builds 新的在前；包是同时打的，发布时还不知道上一版是谁，所以放在这里算"""
    commits = []
    if len(builds) > 1:
        try:
            commits = get(f"compare/{builds[-1]['commit']}...{builds[0]['commit']}")["commits"]
        except ApiError as e:
            print(f"::warning::比不出各版的差别，只写各自的标题：{e}", file=sys.stderr)
    at = {c["sha"]: i for i, c in enumerate(commits)}
    start = 0
    for b in reversed(builds):
        end = at.get(b["commit"])
        new = [title_of(c) for c in commits[start:end + 1]] if end is not None else [b["title"]]
        b["notes"] = "\n".join("- " + t for t in reversed(new[-MAX_NOTES:]))
        start = end + 1 if end is not None else start


# ---------- canary.json 和说明 ----------


def body_of(builds):
    lines = ["代码合进主线后马上打包放到这里，不等测试；测试随后跑，结果补在每一版下面。可能有没发现的问题，想要测过的包请用 Nightly 或 Beta。", "",
             "应用里：设置 → 软件更新 → 选「Canary」。手动下载时，文件名开头的编号就是下面的版本编号。", ""]
    for b in builds:
        check = CHECK_TEXT[b["check"]]
        lines += [f"### {b['tag']}", "", f"{'[' + check + '](' + b['checkUrl'] + ')' if b['checkUrl'] else check}，构建自 {b['commit']}", "", b["notes"], ""]
    key = pathlib.Path(__file__).with_name("signing-key.txt").read_text().strip()
    lines += ["---", "", f"**校验**：每一版的 `SHA256SUMS` 由 OpenPGP 钥匙 `{key}` 签名（公钥：https://nekoplay.catsuki.cc/nekoplay.asc），里面有这一版每个安装包的 SHA-256。", ""]
    return "\n".join(lines)


def embed(manifest):
    """应用连不上 github.com 时改走接口，从说明末尾的注释里读同一份 canary.json；< > 转义，注释不会被提前结束"""
    return "<!-- canary.json " + json.dumps(manifest, ensure_ascii=False).replace("<", "\\u003c").replace(">", "\\u003e") + " -->"


def sync():
    rel = release()
    if rel is None:
        print("还没有发过 Canary")
        return
    files = assets(rel)
    found = groups(files)
    # 按提交先后排：同时打的几份，编号大的不一定是后合的
    infos = sorted((json.loads(content(g["build.json"])) for g in found.values() if "build.json" in g), key=lambda b: (b["time"], order(b["id"])), reverse=True)
    ready = [b["id"] for b in infos]
    stale = [found[i].pop(n) for i in ready[KEEP_PATCHES:KEEP] for n in list(found[i]) if n.endswith(".patch")]
    builds = []
    for b in infos[:KEEP]:
        i = b["id"]
        check, url = check_of(b["commit"])
        builds.append({
            "tag": f"v{b['version']}-canary.{i}", **b, "check": check, "checkUrl": url,
            "files": [{"name": a["name"], "size": a["size"], "sha256": a["digest"].removeprefix("sha256:")}
                      for n, a in sorted(found[i].items()) if n not in ("build.json", "lock") and not n.startswith("SHA256SUMS") and a.get("digest")],
        })
    fill_notes(builds)
    manifest = {"format": 1, "builds": builds}
    # 先传到临时名字，再删旧的改名：应用读不到 canary.json 的空当只有一瞬间
    os.makedirs("canary-out", exist_ok=True)
    path = os.path.join("canary-out", "canary.json")
    with open(path, "w", encoding="utf-8") as f:
        json.dump(manifest, f, ensure_ascii=False, indent=1)
    fresh = put(rel, path, "canary.next.json", files)
    for a in files:
        if a["name"] == "canary.json":
            drop(a)
    request("PATCH", f"releases/assets/{fresh['id']}", {"name": "canary.json"})
    request("PATCH", f"releases/{rel['id']}", {
        "name": TITLE, "body": body_of(builds) + "\n" + embed(manifest), "prerelease": False, "make_latest": "false",
    })
    # 清单换好了再删旧包
    now = time.time()
    for a in stale:
        drop(a)
    for i, g in found.items():
        if i in ready[:KEEP]:
            continue
        gone = list(g.values())
        if i not in ready:
            files = [a for n, a in g.items() if n != "lock"]
            if any(now - epoch(a["created_at"]) <= ORPHAN_SECONDS for a in files):
                continue  # 正在传
            gone = files + [a for n, a in g.items() if n == "lock" and now - epoch(a["created_at"]) > LOCK_SECONDS]
        if gone:
            print("清掉", i)
        for a in gone:
            drop(a)
    latest = get("releases/latest")["tag_name"]
    if latest == TAG:
        raise SystemExit("::error::GitHub 把 Canary 当成了 Latest，Beta 用户会收到它。请把上一个带版本号的发布设为 Latest")
    for b in builds:
        print(b["tag"], CHECK_TEXT[b["check"]])


# ---------- nightly ----------


def nightly_plan(sha, now=None):
    """上一个 nightly 之后应用有没有变；要发的话版本号是 v<Version.kt>-nightly.<北京日期>.<当天第几个>"""
    text = pathlib.Path("shared/src/cc/catsuki/nekoplay/Version.kt").read_text(encoding="utf-8")
    head = f"v{re.search(r'APP_VERSION = .([0-9.]+)', text)[1]}-nightly.{beijing_day(now)}."
    used = [int(r["ref"].rsplit(".", 1)[1]) for r in get("git/matching-refs/tags/" + head)]
    out = {"tag": head + str(max(used, default=0) + 1), "changed": "true"}
    old = [r for r in get("releases?per_page=100") if r["prerelease"] and "-nightly." in r["tag_name"]]
    if old:
        last = max(old, key=lambda r: r["published_at"])["tag_name"]
        c = get(f"compare/{last}...{sha}")
        files = [f["filename"] for f in c.get("files", [])]
        # 接口最多给 300 个文件，给满了就当有改动
        if c["status"] in ("identical", "behind") or len(files) < 300 and all(SAME_APP.match(f) for f in files):
            out["changed"] = "false"
            print(f"::notice::{last} 之后应用没有改动，今晚不发 nightly")
    text = "".join(f"{k}={v}\n" for k, v in out.items())
    print(text)
    if os.environ.get("GITHUB_OUTPUT"):
        with open(os.environ["GITHUB_OUTPUT"], "a") as f:
            f.write(text)


def main(args):
    cmd, rest = args[0], args[1:]
    if cmd == "build-number":
        print(build_number(*rest))
    elif cmd == "build-of":
        print(build_of(*rest))
    elif cmd == "prefix":
        prefix(*rest)
    elif cmd == "upload":
        upload(*rest)
    elif cmd == "sums":
        sums(*rest)
    elif cmd == "sync":
        sync()
    elif cmd == "nightly-plan":
        nightly_plan(*rest)
    else:
        raise SystemExit("不认识的命令：" + cmd)


if __name__ == "__main__":
    main(sys.argv[1:])
