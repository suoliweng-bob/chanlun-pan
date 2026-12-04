# -*- coding: utf-8 -*-
"""行为断言底座：真跑 Java 纯逻辑，把结果缓存成 dict，供各门禁断言「跑起来对不对」。

为什么要这个：原来的断言大量是 `"Data.fmt(x, 2)" in src` 这种「源码里有没有这段字」，
重构搬文件就误报、口径算错却不报。这里改成跑一次拿真值。

约定：
- 只编译不依赖 Android 的类（src 下的 Fmt/Tech + tests/suite/jvm 下的探针），
  编译失败本身就是一条断言失败——说明有人把 Android 依赖混进了纯逻辑层。
- 结果在进程内缓存，多个门禁 import 也只跑一次。
"""
import os
import subprocess
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
SRC = os.path.join(ROOT, "src", "com", "doubao", "chanlun")
JVM = os.path.join(HERE, "jvm")
JDK = "/home/user/android/jdk-17.0.9+9/bin"
OUT = "/tmp/behave_cls"

_cache = None


def run():
    """跑探针，返回 {键: 值}；编译或运行失败时返回 {'__error__': 原因}"""
    global _cache
    if _cache is not None:
        return _cache
    # 8.39.8（D-11）：Fmt/Tech 的颜色与 Palette 常量同源，编译时必须带上 Palette.java
    #   （Palette 只有 int 常量、不依赖 android，可在纯 JVM 下编译）
    files = [os.path.join(SRC, f) for f in ("Fmt.java", "Tech.java", "Palette.java")]
    files += [os.path.join(JVM, f) for f in ("Behave.java",)]
    try:
        subprocess.run(["rm", "-rf", OUT], check=True)
        subprocess.run([os.path.join(JDK, "javac"), "-encoding", "UTF-8", "-nowarn",
                        "-d", OUT] + files, check=True, capture_output=True, timeout=120)
        r = subprocess.run([os.path.join(JDK, "java"), "-cp", OUT, "com.doubao.chanlun.Behave"],
                           capture_output=True, text=True, timeout=120)
    except subprocess.CalledProcessError as e:
        _cache = {"__error__": (e.stderr or b"").decode("utf-8", "ignore")[-600:]}
        return _cache
    except Exception as e:
        _cache = {"__error__": str(e)}
        return _cache
    d = {}
    for line in r.stdout.splitlines():
        if "=" in line:
            k, v = line.split("=", 1)
            d[k.strip()] = v.strip()
    if "DONE" not in d:
        d["__error__"] = (r.stdout + r.stderr)[-600:]
    _cache = d
    return d


def get(k, default=None):
    return run().get(k, default)


if __name__ == "__main__":
    r = run()
    for k in sorted(r):
        print("%-22s %s" % (k, r[k]))
    sys.exit(0 if "__error__" not in r else 1)
