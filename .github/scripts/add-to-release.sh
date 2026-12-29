#!/usr/bin/env bash
# 把 dist/ 里后打好的包补进已经发布的版本：签名、更新 SHA256SUMS，不动已经在里面的包。
# 用法：add-to-release.sh <标签> <目录>；需要 GH_TOKEN、GH_REPO、GPG_KEY、GPG_PASS
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
tag=$1
dist=$2

old=$(mktemp -d)
gh release download "$tag" -p SHA256SUMS -p SHA256SUMS.asc -D "$old"
"$here/sign-dist.sh" "$dist" "$old/SHA256SUMS"

# 上传断了就重来；重传只会覆盖同名文件
upload() {
  local n
  for n in 1 2 3; do
    if gh release upload "$tag" "$@" --clobber; then return 0; fi
    echo "::warning::第 $n 次上传没成功"; sleep $((n * ${RETRY_GAP:-10}))
  done
  echo "::error::上传失败：$*"; return 1
}
# 顺序：签名、安装包、校验文件。应用按安装包和 SHA256SUMS 判断有没有本机的包，这样看到的时候东西都齐了
cd "$dist"
mapfile -t files < <(find . -maxdepth 1 -type f ! -name '*.asc' ! -name SHA256SUMS -printf '%f\n' | sort)
upload "${files[@]/%/.asc}"
upload "${files[@]}"
upload SHA256SUMS SHA256SUMS.asc

# 最后对一遍：发布页上每个安装包的 SHA-256 都要和 SHA256SUMS 一致，一个不多一个不少。增量包没传上也不要紧，不对
gh api "repos/$GH_REPO/releases/tags/$tag" \
  --jq '.assets[] | select((.name | (endswith(".asc") or endswith(".patch")) | not) and .name != "SHA256SUMS") | "\(.digest | ltrimstr("sha256:"))  \(.name)"' \
  | LC_ALL=C sort -k2 | diff - <(grep -v '\.patch$' SHA256SUMS) || { echo "::error::发布页上的包和 SHA256SUMS 对不上"; exit 1; }
echo "::notice::已补进 $tag：${files[*]}"
