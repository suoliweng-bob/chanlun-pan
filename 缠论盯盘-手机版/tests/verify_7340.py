# -*- coding: utf-8 -*-
"""7.34.0：同一 WiFi 自动找电脑面板（不再手抄 IP）"""
import io, os, re
P = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
S = os.path.join(P, "src/com/doubao/chanlun")
lf = io.open(os.path.join(S, "LanFind.java"), encoding="utf-8").read()
ma = io.open(os.path.join(S, "MainActivity.java"), encoding="utf-8").read()
pl = io.open(os.path.join(S, "PickLocal.java"), encoding="utf-8").read()
bs = io.open(os.path.join(P, "build.sh"), encoding="utf-8").read()
ok = fail = 0
def ck(n, c, e=""):
    global ok, fail
    if c: ok += 1
    else:
        fail += 1; print("FAIL", n, e)

# ---- 扫网段 ----
ck("端口 8899", "PORT = 8899" in lf)
ck("并发 >= 32", "THREADS = 48" in lf)
ck("连接超时 <= 400ms", "CONNECT_MS = 260" in lf)
ck("扫 1~254", "i = 1; i <= 254" in lf)
ck("网段来自本机地址", "d.ipAddress" in lf)
ck("网段也取自网关", "d.gateway" in lf)
ck("网卡兜底取私网地址", "isSiteLocalAddress" in lf)
ck("小端解析低位在前", "(ip & 0xff)" in lf and "((ip >> 8) & 0xff)" in lf)
ck("命中用 /ver 探", '"/ver"' in lf)
ck("再用 wr.json 复核", '"/wr.json"' in lf and '"\\"ver\\""' in lf.replace('\\"','\\"'))
ck("老服务无 wr.json 时探 tactics", '"/tactics.json"' in lf and '"\\"passed\\""' in lf.replace('\\"','\\"'))
ck("防重入", "busy = true" in lf and "busy = false" in lf)
ck("回调回主线程", "getMainLooper()" in lf)
ck("扫描有总预算", "budgetMs" in lf and "awaitTermination" in lf)
ck("给人看的扫描说明", "lastDbg" in lf)

# ---- 手机界面 ----
ck("设置页有「自动找」", 'mkBtn("自动找")' in ma)
ck("找到即写入地址", "WrSync.setUrl(MainActivity.this, u)" in ma or "WrSync.setUrl(MainActivity.this, u);" in ma)
ck("找到后立即拉表", "WrSync.refresh(MainActivity.this, true" in ma)
ck("没找到给排查顺序", "设备隔离" in ma and "8899 入站" in ma)
ck("hint 改成留空也能用", "留空也能用" in ma)
ck("不再要求先抄地址", "先到「说明」里填电脑面板地址" not in pl)
ck("战法表更新地址空则自动找", "LanFind.findSync(c, 9000)" in pl)
ck("只在这两处触发，不后台偷扫", ma.count("LanFind.find(") == 1 and lf.count("public static void find(") == 1)
ck("源码不硬编码某台机器 IP", "192.168.2.9" not in lf + ma + pl)

# ---- 版本 ----
ck("code >= 126", int(re.search(r'--version-code (\d+)', bs).group(1)) >= 126)
ck("version >= 7.34.0", '7.34.0' <= re.search(r'--version-name "(\d+\.\d+\.\d+)"', bs).group(1))

print(("OK %d" % ok) if fail == 0 else ("FAIL %d / ok %d" % (fail, ok)))
raise SystemExit(1 if fail else 0)
