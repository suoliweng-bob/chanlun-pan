# -*- coding: utf-8 -*-
"""黑盒测试：只看交付物（APK），不看源码。

不假设实现，只问「装到手机上会怎样」：版本对不对、权限有没有多要、类在不在、
装进去的体积合不合理、包内有没有把开发机路径或测试代码带出去。

运行：python3 tests/suite/t6_blackbox_apk.py [apk]
"""
import os
import re
import subprocess
import sys
import zipfile

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
APK = sys.argv[1] if len(sys.argv) > 1 else os.path.join(ROOT, "缠论盯盘.apk")
BUILD = open(os.path.join(ROOT, "build.sh"), encoding="utf-8").read()

P = F = 0
FAILS = []
WARN = []


def ok(name, cond, extra=""):
    global P, F
    if cond:
        P += 1
        print("PASS %s" % name)
    else:
        F += 1
        FAILS.append(name)
        print("FAIL %s %s" % (name, extra))


def warn(name, msg):
    WARN.append("%s：%s" % (name, msg))
    print("提醒 %s：%s" % (name, msg))


def axml_strings(b):
    """从二进制 AndroidManifest 里捞可读字符串（够用于版本/包名/权限断言）"""
    out = set()
    try:
        txt = b.decode("utf-16-le", "ignore")
    except Exception:
        return out
    for m in re.finditer(r"[\x20-\x7e\u4e00-\u9fa5]{3,}", txt):
        out.add(m.group(0))
    return out


def main():
    ok("APK 文件存在", os.path.exists(APK), APK)
    if not os.path.exists(APK):
        return 1
    size = os.path.getsize(APK)
    ok("体积在合理区间（200KB~5MB）", 200 * 1024 < size < 5 * 1024 * 1024, "%d B" % size)

    z = zipfile.ZipFile(APK)
    names = z.namelist()
    ok("只有一个 classes.dex（未分包，避免 64K 方法数问题）",
       [n for n in names if n.endswith(".dex")] == ["classes.dex"], [n for n in names if n.endswith(".dex")])
    ok("含 AndroidManifest.xml", "AndroidManifest.xml" in names)
    ok("含资源表 resources.arsc", "resources.arsc" in names)
    ok("含签名文件", any(n.startswith("META-INF/") and n.endswith((".RSA", ".EC", ".DSA")) for n in names))

    dex = z.read("classes.dex")
    ok("dex 体积正常（<3MB）", len(dex) < 3 * 1024 * 1024, len(dex))

    # ---- 版本 ----
    ver_name = re.search(r'--version-name "([0-9.]+)"', BUILD)
    ver_code = re.search(r"--version-code (\d+)", BUILD)
    ok("build.sh 写死版本名", bool(ver_name), "")
    ok("build.sh 写死版本号", bool(ver_code), "")
    man = axml_strings(z.read("AndroidManifest.xml"))
    ok("包内版本名与 build.sh 一致", ver_name and ver_name.group(1) in man, ver_name.group(1) if ver_name else "")
    ok("包名为 com.doubao.chanlun", "com.doubao.chanlun" in man)
    ok("minSdk 26（Android 8.0 起）", re.search(r"--min-sdk-version (\d+)", BUILD).group(1) == "26")
    ok("targetSdk 33", re.search(r"--target-sdk-version (\d+)", BUILD).group(1) == "33")

    # ---- 权限 ----
    perms = sorted(s for s in man if s.startswith("android.permission."))
    ok("只申请联网与网络状态（不做定位/通讯录/相机/存储）",
       set(perms).issubset({"android.permission.INTERNET",
                            "android.permission.ACCESS_NETWORK_STATE",
                            "android.permission.WAKE_LOCK",
                            "android.permission.RECEIVE_BOOT_COMPLETED",
                            "android.permission.POST_NOTIFICATIONS",
                            "android.permission.REQUEST_INSTALL_PACKAGES"}), perms)
    ok("没有 READ/WRITE_EXTERNAL_STORAGE（越权风险）",
       not any("EXTERNAL_STORAGE" in p for p in perms), perms)
    ok("没有 READ_CONTACTS/LOCATION/CAMERA", not any(
        k in p for p in perms for k in ("CONTACTS", "LOCATION", "CAMERA", "SMS", "CALL")))

    # ---- 类与资源 ----
    cls = set(re.findall(rb"Lcom/doubao/chanlun/([A-Za-z0-9_$]+);", dex))
    cls = {c.decode() for c in cls}
    need = ["Data", "ModelPick", "WrSync", "StMainActivity",
            "StTrackActivity", "StDetailActivity", "StCompareActivity",
            "Router", "RefreshService", "Palette", "StateTac", "TacTable", "ScanLogActivity"]
    missing = [c for c in need if c not in cls
               and not any(x.startswith(c + "$") for x in cls)]
    ok("核心类全部在包内（%d 个）" % len(need), not missing, missing)
    ok("类数量在合理区间（>150）", len(cls) > 150, len(cls))
    ok("选票对比页已注册进包内 Manifest", any("StCompareActivity" in s for s in man))
    ok("扫描台账页已注册进包内 Manifest", any("ScanLogActivity" in s for s in man))

    ok("没有把测试类打进包", not any("Test" in c for c in cls),
       [c for c in cls if "Test" in c][:3])
    ok("没有调试类（Debug/Stub/Mock）",
       not any(k in c for c in cls for k in ("Debug", "Stub", "Mock")))

    # ---- 开发残留 ----
    txt = dex.decode("utf-8", "ignore")
    ok("包内无开发机绝对路径（/home/user）", "/home/user" not in txt)
    ok("包内无源码目录泄漏（src/com/doubao）", "src/com/doubao" not in txt)
    ok("包内无 TODO/FIXME 残留", "TODO" not in txt and "FIXME" not in txt)
    ok("包内无明文 keystore 口令", "chanlun123" not in txt)
    ok("第二批效率功能文案与本地快照键已打包",
       all(s in txt for s in ("两轮扫描变化", "scan_compare_json", "不等于风险剔除")))
    ok("第三批变更提示与追踪筛选文案已打包",
       all(s in txt for s in ("变更 ", "非当日", "后未更新", "中枢上移", "新转破",
                              "全部态", "全部战法", "顶部四项与每日组")))
    ok("扫描台账键名与口径文案已打包",
       all(s in txt for s in ("scan_log_", "scan_hit_", "扫描台账", "一天一条", "台账第 ",
                              "失败轮单独标出")))
    ok("观察区自动入区与每日块口径已打包",
       all(s in txt for s in ("ScanFeed", " · 合格池 ", " · 大盘 ", " · 超额 ", "|auto")))

    # ---- 安装兼容与签名校验 ----
    zipalign = "/home/user/android/sdk/android-13/zipalign"
    if os.path.exists(zipalign):
        za = subprocess.run([zipalign, "-c", "-p", "4", APK], capture_output=True, text=True)
        ok("APK 通过签名后 4 字节 ZIP 对齐检查", za.returncode == 0, za.stdout[-200:] + za.stderr[-200:])
    else:
        warn("ZIP 对齐校验", "zipalign 不可用，跳过")
    apksigner = "/home/user/android/sdk/android-13/apksigner"
    if os.path.exists(apksigner):
        r = subprocess.run([apksigner, "verify", "--print-certs", APK],
                           capture_output=True, text=True)
        ok("签名校验通过", r.returncode == 0, r.stdout[-200:] + r.stderr[-200:])
        ok("签名证书 SHA-1 与既有发布证书一致",
           "6968f6083bc1994fe62d452ff9ba06753816309b" in (r.stdout + r.stderr),
           "证书变了，老版本将无法覆盖安装")
        compat = subprocess.run([apksigner, "verify", "--verbose", "--min-sdk-version", "23", APK],
                                capture_output=True, text=True)
        compat_out = compat.stdout + compat.stderr
        ok("v1/v2/v3 签名均可验证（含安装器兼容回退）",
           compat.returncode == 0 and all(s in compat_out for s in (
               "Verified using v1 scheme (JAR signing): true",
               "Verified using v2 scheme (APK Signature Scheme v2): true",
               "Verified using v3 scheme (APK Signature Scheme v3): true")), compat_out[-400:])
    else:
        warn("签名校验", "apksigner 不可用，跳过")

    # ---- 体积构成（黑盒观察） ----
    comp = {}
    for n in names:
        comp[n.split("/")[0] if "/" in n else "根"] = comp.get(n.split("/")[0] if "/" in n else "根", 0) + z.getinfo(n).file_size
    top = sorted(comp.items(), key=lambda kv: -kv[1])[:3]
    print("  体积构成：%s" % ", ".join("%s %dKB" % (k, v // 1024) for k, v in top))

    print()
    print("黑盒测试（APK）：PASS %d / FAIL %d / 提醒 %d" % (P, F, len(WARN)))
    if F:
        for s in FAILS:
            print("  未过：%s" % s)
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
