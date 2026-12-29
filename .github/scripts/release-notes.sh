#!/usr/bin/env bash
# 某个版本的 Release 说明，打印到标准输出。用法：release-notes.sh <版本号，不带 v> <提交> [true：Apple 芯片 Mac 的包后补]
# 在这个提交的代码目录里跑（说明取自 CHANGELOG.md）
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
v=$1
sha=$2
mac_late=${3:-false}

# 带版本号的发布取对应版本的说明；nightly 取「未发布」一节，并附上这次构建的提交
if [[ "$v" == *-nightly.* ]]; then sec="未发布"; else sec="$v"; fi
notes=$(awk -v v="$sec" '$0 ~ "^## \\[" v "\\]" {on=1; next} on && /^## \[/ {exit} on' CHANGELOG.md)
printf '%s\n' "${notes:-见 CHANGELOG.md}"
# 「提交于」给应用比新旧用：发布时间可能比提交晚很多
if [[ "$v" == *-nightly.* ]]; then
  printf '\nNightly，构建自 %s（提交于 %s）。\n' "$(git log -1 --format='%h %s' "$sha")" "$(TZ=UTC git log -1 --date=format-local:%Y-%m-%dT%H:%M:%SZ --format=%cd "$sha")"
fi
printf '\n---\n\n'
if [ "$mac_late" = true ]; then printf '没看到 Apple 芯片 Mac 的包（arm64）时：它单独打包，排到机器后自动补进这一版。\n\n'; fi
if [[ "${PATCHES:-}" == true ]]; then printf '名字以 `.patch` 结尾的是安卓应用内升级用的增量包，手动安装不用下。\n\n'; fi
echo "**校验**：安装包均由 OpenPGP 钥匙 \`$(cat "$here/signing-key.txt")\` 签名（公钥：https://nekoplay.catsuki.cc/nekoplay.asc）。"
echo "下载 \`SHA256SUMS\` 与 \`SHA256SUMS.asc\` 后执行 \`gpg --verify SHA256SUMS.asc SHA256SUMS\`，再用 \`sha256sum -c SHA256SUMS --ignore-missing\` 核对安装包。"
