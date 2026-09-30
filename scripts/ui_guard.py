#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""UI 防劣化闸门：拦截 git diff 中新增的裸 textSize 与非令牌间距字面量。

用法：
    python scripts/ui_guard.py            # 检查工作区相对 HEAD 的改动（默认）
    python scripts/ui_guard.py HEAD~1     # 检查最近一次提交的改动

规则：
- android:textSize 只允许六档字阶 + 有意保留的展示数字：11/12/14/16/18/22/28/48/64sp，
  其余必须走 TextAppearance.WebTV.* 或加白名单后评审。
- android:margin*/android:padding* 只允许 4/8/12/16/20/24/32dp（令牌 spacing_*）或 0dp，
  其余必须引用 @dimen/spacing_*。
命中即退出码 1，并打印全部违规行。
"""
import re
import subprocess
import sys

TEXT_OK = {"11", "12", "14", "16", "18", "22", "28", "48", "64"}
SPACING_OK = {"0", "4", "8", "12", "16", "20", "24", "32"}
TEXT_RE = re.compile(r'android:textSize="(\d+(?:\.\d+)?)sp')
SPACING_RE = re.compile(r'android:((?:layout_)?(?:margin|padding)\w*)="(\d+(?:\.\d+)?)dp')


def changed_layouts(base):
    out = subprocess.run(
        ["git", "diff", "--name-only", "--diff-filter=ACM", base],
        capture_output=True, text=True, encoding="utf-8", errors="replace",
    ).stdout
    return [
        line.strip() for line in out.splitlines()
        if line.strip().endswith(".xml") and "/layout" in line.replace("\\", "/")
    ]


def added_lines(base, path):
    out = subprocess.run(
        ["git", "diff", "--unified=0", base, "--", path],
        capture_output=True, text=True, encoding="utf-8", errors="replace",
    ).stdout
    for line in out.splitlines():
        if line.startswith("+") and not line.startswith("+++"):
            yield line[1:]


def main():
    base = sys.argv[1] if len(sys.argv) > 1 else "HEAD"
    violations = []
    for path in changed_layouts(base):
        for line in added_lines(base, path):
            m = TEXT_RE.search(line)
            if m and m.group(1).rstrip(".0") not in TEXT_OK:
                violations.append(f"{path}: {line.strip()}")
                continue
            for m in SPACING_RE.finditer(line):
                if m.group(2).rstrip(".0") not in SPACING_OK:
                    violations.append(f"{path}: {line.strip()}")
                    break
    if violations:
        print("UI 闸门拦截：以下新增行使用非令牌字号/间距，请改用 TextAppearance.WebTV.* 与 @dimen/spacing_*：")
        for item in violations:
            print("  " + item)
        sys.exit(1)
    print(f"ui_guard: OK（对比基线 {base}）")


if __name__ == "__main__":
    main()
