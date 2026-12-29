#!/usr/bin/env bash
# 给一个目录里的安装包生成 SHA256SUMS，并给每个文件和 SHA256SUMS 做 OpenPGP 分离签名（.asc）。增量包（.patch）只写进 SHA256SUMS。
# 用法：sign-dist.sh <目录> [已发布的 SHA256SUMS]
# 给了第二个参数时，先核对它的签名（同目录的 SHA256SUMS.asc），再把里面别的包的校验值原样并进新的 SHA256SUMS。
# 需要环境变量 GPG_KEY、GPG_PASS；缺钥匙时直接失败，不发未签名的包
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
fpr=${FPR:-$(cat "$here/signing-key.txt")}
dist=$1
old=${2:-}

if [ -z "${GPG_KEY:-}" ]; then echo "::error::缺少 GPG_PRIVATE_KEY，拒绝发布未签名的安装包"; exit 1; fi
GNUPGHOME=$(mktemp -d); export GNUPGHOME
trap 'gpgconf --kill gpg-agent 2>/dev/null || true; rm -rf "$GNUPGHOME"' EXIT
gpg --batch --quiet --import <<< "$GPG_KEY"
gpg --batch --list-secret-keys "$fpr" > /dev/null || { echo "::error::导入的钥匙不是 $fpr"; exit 1; }

if [ -n "$old" ]; then
  gpg --batch --verify "$old.asc" "$old" || { echo "::error::已发布的 SHA256SUMS 签名不对，不往上加"; exit 1; }
  old=$(realpath "$old")
fi

cd "$dist"
mapfile -t files < <(find . -maxdepth 1 -type f ! -name '*.asc' ! -name SHA256SUMS -printf '%f\n' | sort)
[ ${#files[@]} -gt 0 ] || { echo "::error::没有要签名的安装包"; exit 1; }
sums=$(sha256sum "${files[@]}")
if [ -n "$old" ]; then
  # 同名的以新的为准，其余的行一个不少地留下
  sums=$(awk 'NR == FNR { new[$2]; print; next } !($2 in new)' <(printf '%s\n' "$sums") "$old")
fi
LC_ALL=C sort -k2 <<< "$sums" > SHA256SUMS
cat SHA256SUMS

for f in "${files[@]}" SHA256SUMS; do
  case $f in *.patch) continue ;; esac
  gpg --batch --yes --pinentry-mode loopback --passphrase "${GPG_PASS:-}" --local-user "$fpr" --armor --detach-sign "$f"
done
gpg --batch --verify SHA256SUMS.asc SHA256SUMS
