#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
打 Windows 绿色版包：chanlun-pc-<日期>.zip

    python3 tools/make_zip.py            # 出到 pc-panel/../dist/
    python3 tools/make_zip.py --out /tmp

包内根目录叫 pc-panel，解压到 C:\\Users\\<你>\\Doubao\\ 就能用（不要解压到中文路径带空格的深层目录，
虽然能跑，但快捷方式里的路径出问题时不好查）。

**不含 jre**：42MB 的 JRE 走 获取JRE.bat 现下，包里塞一份会让每次发版都多 40MB。
**不含旧版前端**：web\\index.html 是 v2 的 820 宽卡片流，已经废弃，不往新用户手里发。
**不含截图**：web\\v4\\v4-*.png 是给开发看的验收图，打包时跳过 —— 那是几 MB 的纯噪声。

保留 data\\view.json 是故意的：第一次双击就有图看，不用先等一轮取数。
"""
import argparse
import datetime
import os
import subprocess
import sys
import zipfile

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))   # pc-panel
NAME = "pc-panel"


def refresh_ledger():
    """打包前用最新产线台账 track.json 重压 PC 内置台账表 track_bt.json。

    台账源早期读 track_full.json（11-29 全量合并的冻结副本），那份之后不再回灌，
    会让 PC 台账停在 20261127；gen_bt.py 默认源已切到 track.json（每日 track.py 重算、
    连续到最近交易日）。这里在每次出包前重压一次，避免台账表冻结在旧副本。
    源表缺失或压表失败时保留现有 track_bt.json，只告警，不阻断打包。
    """
    gen = os.path.join(ROOT, "tools", "gen_bt.py")
    if not os.path.exists(gen):
        print("  台账刷新跳过：缺 tools/gen_bt.py")
        return
    try:
        p = subprocess.run([sys.executable, gen], cwd=ROOT, capture_output=True,
                           text=True, timeout=120)
        if p.returncode == 0:
            print("  台账表已重压：assets/track_bt.json")
        else:
            tail = (p.stderr or p.stdout or "").strip()[-200:]
            print("  警告：台账重压失败 rc=%s，保留现有表；%s" % (p.returncode, tail))
    except Exception as e:
        print("  警告：台账重压异常 %s，保留现有表" % e)

SKIP_DIRS = {"__pycache__", ".git", "jre", "legacy", "test", "poc"}
SKIP_EXT = {".pyc", ".bak", ".log", ".err", ".class~"}
SKIP_FILES = {"CandTest.java", "PickTest.java", "serve.log", "serve.err", "open.log",
              # 早期 Python 原型，现在是纯 Java，带出去只会让人以为还得装 Python
              "serve.py", "panel_lib.py", "build_demo.py", "sync_core.sh",
              # pool.txt 是"用户手调的名单"：打包机上那份是样本池，
              # 覆盖安装会把它代入真机，把用户攒的池子冲掉（12-08 已踩过一次）
              "pool.txt"}


def skip(rel, name):
    parts = rel.split(os.sep)
    # assets/pkg/ 是本机分发包归档目录（#665 自托管下载口），不打进新包，避免包套包
    if parts and parts[0] == "assets" and len(parts) > 1 and parts[1] == "pkg":
        return "分发包归档目录"
    if any(p in SKIP_DIRS for p in parts):
        return "目录 %s" % name
    if name in SKIP_FILES:
        return "文件 %s" % name
    if ".bak" in name:
        return "备份 .bak"
    ext = os.path.splitext(name)[1].lower()
    if ext in SKIP_EXT:
        return "后缀 %s" % ext
    # 旧版前端与旧截图：只留 web/v4 下的东西
    if parts and parts[0] == "web":
        if len(parts) == 1:
            return None          # 目录本身
        if parts[1] in ("v4",):
            if name.startswith("v4-") and ext == ".png":
                return "验收截图"
            return None
        return "旧版前端"
    return None


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--out", default=os.path.join(os.path.dirname(ROOT), "dist"))
    ap.add_argument("--date", default=datetime.date.today().strftime("%Y%m%d"))
    a = ap.parse_args()

    os.makedirs(a.out, exist_ok=True)
    out = os.path.join(a.out, "chanlun-pc-%s.zip" % a.date)
    refresh_ledger()
    n_file = n_skip = 0
    with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED, compresslevel=9) as z:
        for base, dirs, files in os.walk(ROOT):
            rel_base = os.path.relpath(base, ROOT)
            if rel_base == ".":
                rel_base = ""
            dirs[:] = [d for d in dirs if not skip(os.path.join(rel_base, d), d)]
            for f in files:
                rel = os.path.join(rel_base, f) if rel_base else f
                if skip(rel, f):
                    n_skip += 1
                    continue
                z.write(os.path.join(base, f), os.path.join(NAME, rel))
                n_file += 1

    size = os.path.getsize(out)
    print("打包完成 %s" % out)
    print("  %d 个文件，跳过 %d 个，%.1f MB" % (n_file, n_skip, size / 1024.0 / 1024.0))
    print("  解压后双击 shell\\启动.vbs")
    return 0


if __name__ == "__main__":
    sys.exit(main())
