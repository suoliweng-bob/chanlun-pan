# -*- coding: utf-8 -*-
"""把北交所名单并进 assets/names.json（沪深 5194 只之外，北交所一只都没有）。

数据源：东财 clist（fs=m:0+t:81+s:2048），367 只，代码段 920/83/87/81。
只认「6 位纯数字」，其余字段一律不用——名字要的是准确，不是全。

用法：
    python3 pc-panel/tools/merge_bj_names.py            # 并进去
    python3 pc-panel/tools/merge_bj_names.py --dry      # 只看会加多少，不落盘

跑完记得重生成首字母表：python3 pc-panel/tools/gen_pinyin.py
"""
import json, os, sys, time, urllib.request

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
NAMES = os.path.join(ROOT, "assets", "names.json")

UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64)"
# 主域名对 pn>1 一律返回空（像被限流），push2delay（延时行情）反倒是通的，
# 两个轮着试：主域名偶尔第一页能成，延时域名经常 3/4 页能成。
HOSTS = ["https://push2delay.eastmoney.com", "https://push2.eastmoney.com"]
CLIST = ("/api/qt/clist/get"
         "?pn={pn}&pz=100&po=1&np=1&ut=bd1d9ddb04089700cf9c27f6f7426281"
         "&fltt=2&invt=2&fid=f3&fs=m:0+t:81+s:2048&fields=f12,f14")


def fetch(url, tries=10):
    last = None
    for i in range(tries):
        try:
            req = urllib.request.Request(url, headers={"User-Agent": UA,
                                                       "Referer": "https://quote.eastmoney.com/"})
            body = urllib.request.urlopen(req, timeout=25).read().decode("utf-8", "replace")
            if body.strip().startswith("{"):
                return body
            last = "空响应"
        except Exception as e:
            last = e
        time.sleep(1.5 + i * 0.4)
    raise RuntimeError("拉取失败 %s: %s" % (url, last))


def page(pn):
    """拉第 pn 页；两个域名交替，谁先给出 diff 用谁。"""
    for r in range(4):
        for h in HOSTS:
            try:
                body = fetch(h + CLIST.format(pn=pn), tries=3)
                d = (json.loads(body).get("data") or {})
                diff = d.get("diff") or []
                if diff:
                    return diff, d.get("total", 0)
            except Exception:
                pass
        time.sleep(1.0)
    return [], 0


def pull():
    got, total, pn = {}, None, 1
    while pn <= 10:
        diff, tt = page(pn)
        if total is None:
            total = tt
        if not diff:
            break
        before = len(got)
        for x in diff:
            c, n = str(x.get("f12", "")).strip(), str(x.get("f14", "")).strip()
            if len(c) == 6 and c.isdigit() and n:
                got[c] = n
        print("  第 %d 页 +%d，累计 %d / %s" % (pn, len(got) - before, len(got), total))
        if total and len(got) >= total:
            break
        if len(got) == before:      # 整页重复，别再往后翻
            break
        pn += 1
        time.sleep(1.2)
    return got, (total or 0)


# 2026-12-09：东财 clist 在本机已整片取不到（连沪深A股都返回空），
# 北交所改用新浪行情中心 node=hs_bjs（实测 page=1 正常返回 bj920000 安徽凤凰）。
# 只取 code/name 两个字段，其余一律不用。
SINA = ("https://vip.stock.finance.sina.com.cn/quotes_service/api/json_v2.php/"
        "Market_Center.getHQNodeData?page={p}&num=80&sort=symbol&asc=1&node=hs_bjs")


def pull_sina(pages=8):
    got = {}
    for p in range(1, pages + 1):
        try:
            req = urllib.request.Request(SINA.format(p=p), headers={
                "User-Agent": UA,
                "Referer": "https://vip.stock.finance.sina.com.cn/mkt/"})
            body = urllib.request.urlopen(req, timeout=20).read().decode("utf-8", "replace")
            arr = json.loads(body) or []
        except Exception as e:
            print("  新浪第 %d 页失败: %s" % (p, e))
            break
        if not arr:
            break
        before = len(got)
        for x in arr:
            c, n = str(x.get("code", "")).strip(), str(x.get("name", "")).strip()
            if len(c) == 6 and c.isdigit() and n:
                got[c] = n
        print("  新浪第 %d 页 +%d，累计 %d" % (p, len(got) - before, len(got)))
        if len(got) == before:
            break
        time.sleep(0.8)
    return got, len(got)


def main():
    dry = "--dry" in sys.argv
    with open(NAMES, encoding="utf-8") as f:
        doc = json.load(f)
    n = doc["n"]
    before = len(n)

    bj, total = pull()
    if not bj:
        print("东财返回 0，改用新浪 hs_bjs")
        bj, total = pull_sina()
    print("北交所 total=%d 取到 %d 只" % (total, len(bj)))
    seg = {}
    for c in bj:
        seg[c[:2]] = seg.get(c[:2], 0) + 1
    print("代码段分布:", sorted(seg.items()))
    for c in list(bj)[:5]:
        print("  样例", c, bj[c])

    add = {c: v for c, v in bj.items() if c not in n}
    clash = {c: (n[c], bj[c]) for c in bj if c in n and n[c] != bj[c]}
    print("新增 %d 条，同名冲突 %d 条" % (len(add), len(clash)))
    for c, (a, b) in list(clash.items())[:5]:
        print("  冲突", c, "已有", a, "东财", b)

    if dry:
        print("--dry：不落盘")
        return

    n.update(add)
    doc["v"] = doc.get("v", 1)
    with open(NAMES, "w", encoding="utf-8") as f:
        json.dump(doc, f, ensure_ascii=False, separators=(",", ":"), sort_keys=True)
    print("names.json: %d → %d 条" % (before, len(n)))
    print("下一步: python3 pc-panel/tools/gen_pinyin.py")


if __name__ == "__main__":
    main()
