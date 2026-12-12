#!/usr/bin/env bash
# 生成 GitHub Release 的英文说明（发版流程 release.yml 调用，也可本地预览）。
#
# 用法：
#   scripts/release-notes.sh <版本号> [上一个tag]
#   例：scripts/release-notes.sh 0.28.0 v0.27.1
#
# 规则（输出到 stdout，Markdown）：
#   1. CHANGELOG.md 里有 "## [版本号]" 段落 → 原样输出该段（到下一个 "## [" 为止）。
#      这是正式说明的单一来源：发版提交里写好日志，推送 tag 后自动出现在 Release 页。
#   2. 没有对应段落 → 回退：把 [上一个tag..HEAD] 的提交按 Conventional Commits 类型
#      分组，列出英文标题。保证每次发版都有内容，但不如手写的段落完整；
#      回退输出以 "Automatic release notes" 开头，方便事后补写日志再用
#      workflow_dispatch 的 release_tag 选项补填。
set -euo pipefail

version="${1:-}"
prev_tag="${2:-}"
changelog="$(cd "$(dirname "$0")/.." && pwd)/CHANGELOG.md"

if [ -z "$version" ]; then
    echo "usage: $0 <version> [previous-tag]" >&2
    exit 2
fi

# ── 1) 取 CHANGELOG.md 对应版本段 ──
section=""
if [ -f "$changelog" ]; then
    section="$(awk -v v="$version" '
        /^## \[.*\]/ {
            if (found) exit
            found = ($0 ~ "^## \\[" v "\\]")
            next
        }
        found { lines[++n] = $0 }
        END {
            # 去掉段首/段尾空行
            first = 1
            while (first <= n && lines[first] ~ /^[[:space:]]*$/) first++
            last = n
            while (last >= first && lines[last] ~ /^[[:space:]]*$/) last--
            for (i = first; i <= last; i++) print lines[i]
        }
    ' "$changelog" || true)"
fi
if [ -n "$section" ]; then
    printf '%s\n' "$section"
    exit 0
fi

# ── 2) 回退：按提交类型分组列出标题 ──
range=()
if [ -n "$prev_tag" ] && git rev-parse -q --verify "$prev_tag^{commit}" >/dev/null 2>&1; then
    range=("$prev_tag..HEAD")
fi
echo "::warning::CHANGELOG.md has no entry for $version - generating notes from commit titles" >&2

subjects() {
    git log "${range[@]}" --no-merges --format='%s' |
        grep -E '^[a-zA-Z]+(\([^)]+\))?(!)?: ' || true
}
emit() { # $1 = 分组标题，$2 = 类型正则
    local out
    out="$(subjects | grep -E "^$2" || true)"
    [ -n "$out" ] || return 0
    printf '\n### %s\n\n' "$1"
    printf '%s\n' "$out" | sed -E 's/^([a-zA-Z]+)(\([^)]*\))?(!)?: /- `\1\2`: /'
}

printf '## Automatic release notes\n\n'
printf 'No changelog entry was written for %s. These are the commits since %s.\n' \
    "$version" "${prev_tag:-the beginning}"
emit 'Features' 'feat'
emit 'Fixes' 'fix'
emit 'Performance' 'perf'
emit 'Other changes' '(build|chore|ci|docs|refactor|style|test|revert)'
