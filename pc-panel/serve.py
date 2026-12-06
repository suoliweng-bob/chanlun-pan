#!/usr/bin/env python3
"""
本地盯盘服务（P1）
------------------
一条命令：起 HTTP 服务 + 每 N 秒跑一次手机端同源算法 + 页面自动刷新。

    python3 serve.py                 # 默认 127.0.0.1:8898，60 秒一轮
    python3 serve.py --interval 30   # 改成 30 秒一轮
    python3 serve.py --no-run        # 只当静态服务器，不跑算法（看旧快照）
    python3 serve.py --once          # 只跑一轮，不进循环

浏览器打开 http://127.0.0.1:8898/ 就是活的页面；双击 web/index.html 仍是离线快照。
"""
import argparse
import json
import os
import subprocess
import sys
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

import panel_lib

ROOT = os.path.dirname(os.path.abspath(__file__))
JAVA = os.environ.get("JAVA_BIN", "/home/user/android/jdk-17.0.9+9/bin/java")
CP = os.pathsep.join([os.path.join(ROOT, "core", "out"), os.path.join(ROOT, "core", "json.jar")])
ASSETS = os.environ.get(
    "ASSETS_DIR",
    os.path.join(os.path.dirname(ROOT), "缠论盯盘-手机版", "assets"),
)
DATA = os.path.join(ROOT, "data")
POOL_FILE = os.path.join(ROOT, "pool.txt")

DEFAULT_POOL = "300118:observe:0\n002129:observe:0\n600519:observe:0"

LOCK = threading.Lock()
STATE = {
    "v": 0,          # 数据版本号，前端靠它判断要不要重拉
    "cycle": 0,      # 已成功跑过几轮
    "next": 0,       # 距下一轮还有几秒
    "data": None,    # 精简后的 panel 数据
    "last_err": "",
    "last_ms": 0,
}


def read_pool():
    if os.path.exists(POOL_FILE):
        txt = open(POOL_FILE, encoding="utf-8").read().strip()
        if txt:
            return txt
    return DEFAULT_POOL


def run_once():
    """跑一次算法，成功则更新 STATE。返回是否成功。"""
    t0 = time.time()
    cmd = [JAVA, "-Dfile.encoding=UTF-8", "-cp", CP, "com.doubao.chanlun.Runner",
           DATA, ASSETS, read_pool()]
    try:
        p = subprocess.run(cmd, capture_output=True, text=True, timeout=900, cwd=ROOT)
    except Exception as e:
        with LOCK:
            STATE["last_err"] = "启动失败: " + str(e)
        print("[runner] 启动失败:", e, flush=True)
        return False

    ms = int((time.time() - t0) * 1000)
    out = (p.stdout or "").strip().splitlines()
    tail = out[-1] if out else ""
    okline = next((l for l in out if l.startswith("OK ")), None)
    if p.returncode != 0 or okline is None:
        with LOCK:
            STATE["last_err"] = (p.stderr or tail or "未知错误")[-300:]
        print("[runner] 失败 rc=%s %s" % (p.returncode, tail), flush=True)
        if p.stderr:
            print((p.stderr or "")[-800:], flush=True)
        return False

    try:
        data = json.load(open(os.path.join(ROOT, "data", "view.json"), encoding="utf-8"))
    except Exception as e:
        with LOCK:
            STATE["last_err"] = "解析 panel.json 失败: " + str(e)
        print("[runner] 解析失败:", e, flush=True)
        return False

    with LOCK:
        STATE["v"] += 1
        STATE["cycle"] += 1
        STATE["data"] = data
        STATE["last_err"] = ""
        STATE["last_ms"] = ms
    print("[runner] OK %.1fs rows=%d temp=%s" % (ms / 1000, len(data["rows"]), data.get("temp")), flush=True)
    return True


def worker(interval, stop_evt):
    while not stop_evt.is_set():
        ok = run_once()
        wait = interval if ok else min(10, interval)
        for _ in range(wait):
            if stop_evt.is_set():
                return
            with LOCK:
                STATE["next"] = max(0, STATE["next"] - 1)
            time.sleep(1)
        with LOCK:
            STATE["next"] = wait


class Handler(BaseHTTPRequestHandler):
    server_version = "ChanlunPanel/0.1"

    def log_message(self, fmt, *args):
        pass  # 静音，只打自己的日志

    def _send(self, code, body, ctype="application/json; charset=utf-8"):
        if isinstance(body, str):
            body = body.encode("utf-8")
        self.send_response(code)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self):
        path = self.path.split("?")[0]

        if path == "/favicon.ico":
            self.send_response(204); self.end_headers(); return

        if path == "/api/version":
            with LOCK:
                v, cycle, nxt, err = STATE["v"], STATE["cycle"], STATE["next"], STATE["last_err"]
            return self._send(200, json.dumps({"v": v, "cycle": cycle, "next": nxt, "err": err}))

        if path == "/api/panel":
            with LOCK:
                data = STATE["data"]
            if data is None:
                return self._send(503, json.dumps({"rows": [], "idx": [], "market": {}, "err": "还没跑完第一轮"}))
            return self._send(200, json.dumps(data, ensure_ascii=False, separators=(",", ":")))

        # 页面直接用 Runner 直出的 index.html（数据 + 历史快照都在里面），
        # 前端在 http 下会再拉 /api/panel 覆盖，两条路径共用同一份视图，不会漂移
        if path in ("/", "/app.html"):
            fp0 = os.path.join(ROOT, "web", "index.html")
            if not os.path.isfile(fp0):
                return self._send(503, "还没生成 index.html，先跑一轮", "text/plain; charset=utf-8")
            return self._send(200, open(fp0, encoding="utf-8").read(), "text/html; charset=utf-8")

        # 其余按静态文件从 web/ 取
        rel = path.lstrip("/") or "index.html"
        fp = os.path.normpath(os.path.join(ROOT, "web", rel))
        if not fp.startswith(os.path.join(ROOT, "web")) or not os.path.isfile(fp):
            return self._send(404, "not found", "text/plain; charset=utf-8")
        ctype = {
            ".html": "text/html; charset=utf-8",
            ".css": "text/css; charset=utf-8",
            ".js": "application/javascript; charset=utf-8",
            ".json": "application/json; charset=utf-8",
            ".png": "image/png",
        }.get(os.path.splitext(fp)[1], "application/octet-stream")
        with open(fp, "rb") as f:
            return self._send(200, f.read(), ctype)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--port", type=int, default=8898)
    ap.add_argument("--interval", type=int, default=60, help="每轮间隔秒数")
    ap.add_argument("--no-run", action="store_true", help="不跑算法，只服务")
    ap.add_argument("--once", action="store_true", help="只跑一轮后退出")
    a = ap.parse_args()

    if not os.path.isdir(ASSETS):
        print("assets 目录不存在:", ASSETS, flush=True)
        print("用 ASSETS_DIR=... 指定手机端 assets 路径", flush=True)
        return 2

    if a.once:
        return 0 if run_once() else 1

    stop_evt = threading.Event()
    if not a.no_run:
        with LOCK:
            STATE["next"] = a.interval
        threading.Thread(target=worker, args=(a.interval, stop_evt), daemon=True).start()
    else:
        # 至少把盘上已有的 panel.json 读进来，先有东西看
        try:
            with LOCK:
                STATE["data"] = panel_lib.pack()
                STATE["v"] = 1
                STATE["next"] = -1   # -1 = 不自动跑
        except Exception:
            pass

    srv = ThreadingHTTPServer(("127.0.0.1", a.port), Handler)
    print("服务已起：http://127.0.0.1:%d/  （每 %s 秒一轮，Ctrl+C 退出）"
          % (a.port, a.interval if not a.no_run else "不"), flush=True)
    try:
        srv.serve_forever()
    except KeyboardInterrupt:
        print("\n收到退出", flush=True)
    finally:
        stop_evt.set()
        srv.server_close()
    return 0


if __name__ == "__main__":
    sys.exit(main())
