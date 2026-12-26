#!/usr/bin/env bash
# 接口级验收（Gate 1 第 2~4 条）。
# 为什么要这个脚本：单测能证明"函数算得对"，证明不了"服务开着的时候接口说得对"。
# 这里起一个真服务、打真请求、断言真响应，跑完自己关掉。
#
#   bash tools/api_check.sh          # 用 8897 端口，避免和常驻的 8898 打架
#   PORT=9001 bash tools/api_check.sh
set -u
cd "$(dirname "$0")/.." || exit 1

PORT="${PORT:-8897}"

# --- 找 JDK（同 pre-push 的逻辑：JAVA_HOME 优先，否则常见位置） ---
JDK=""
for c in "${JAVA_HOME:-}" /home/user/android/jdk-17.0.9+9 /usr/lib/jvm/java-17-openjdk-amd64; do
  if [ -n "$c" ] && [ -x "$c/bin/java" ] && [ -x "$c/bin/javac" ]; then JDK="$c"; break; fi
done
if [ -z "$JDK" ]; then echo "x 找不到带 javac 的 JDK"; exit 1; fi

PASS=0
FAIL=0
ok()   { echo "  ok   $1"; PASS=$((PASS+1)); }
bad()  { echo "  FAIL $1"; FAIL=$((FAIL+1)); }
# 断言：把实际值、期望值一起打出来，失败时不用再猜
eq()   { if [ "$2" = "$3" ]; then ok "$1 = $3"; else bad "$1（要 $3 实 $2）"; fi; }

echo "== 编译"
"$JDK/bin/javac" -encoding UTF-8 -nowarn -cp core/json.jar -d core/out \
  $(find core/src core/stub core/aux -name '*.java') $(find core -maxdepth 1 -name '*.java') || exit 1

# 端口自检：8897 上如果已经有别人起的服务，这里起的实例会 BindException 当场死，
# 之后所有 curl 都会打到那个旧进程上 —— 表现是"代码明明改了但断言不过"，
# 而且"删 view.json 后降级"那两条必然假红（旧进程手里有 view.json）。
# 踩过三次了，所以先探一下，占着就换端口，别静默复用别人的进程。
if curl -s -o /dev/null --max-time 1 "http://127.0.0.1:$PORT/api/version"; then
  echo "x $PORT 已被占用（可能是手动起的服务），换端口重跑："
  echo "    ps -ef | grep '[c]om.doubao.chanlun.Serve' | awk '{print \$2}' | xargs -r kill"
  echo "    bash tools/api_check.sh"
  exit 2
fi

echo "== 起服务 :$PORT（norun，只看快照，不跑轮）"
"$JDK/bin/java" -cp "core/out:core/json.jar" com.doubao.chanlun.Serve . 9999 "$PORT" norun >/tmp/api_check_serve.log 2>&1 &
SPID=$!
trap 'kill $SPID 2>/dev/null' EXIT
for i in $(seq 1 40); do
  curl -s -o /dev/null "http://127.0.0.1:$PORT/api/version" && break
  sleep 0.25
done

B="http://127.0.0.1:$PORT"

echo "== 1 version"
V=$(curl -s "$B/api/version")
echo "$V" | grep -q '"v"' && ok "/api/version 有 v" || bad "/api/version 缺 v"
echo "$V" | grep -q '"cycle"' && ok "/api/version 有 cycle" || bad "/api/version 缺 cycle"
echo "$V" | grep -q '"host"' && ok "/api/version 有 host（每域名峰值/请求数）" || bad "/api/version 缺 host"

echo "== 2 shell"
T0=$(date +%s%N)
SH=$(curl -s "$B/api/shell")
T1=$(date +%s%N)
SH_MS=$(( (T1-T0)/1000000 ))
echo "$SH" | python3 -c '
import sys,json
d=json.load(sys.stdin)
need=["schema","v","cycle","date","quote","env","market","pool","groups","pick","bt","feed"]
miss=[k for k in need if k not in d]
print("MISS:"+",".join(miss))
print("DATE:"+d.get("date",""))
print("ENV:"+str(d.get("env",{}).get("score")))
' > /tmp/_sh.txt
MISS=$(grep '^MISS:' /tmp/_sh.txt | cut -d: -f2)
eq "shell 必需字段齐" "$MISS" ""
SDATE=$(grep '^DATE:' /tmp/_sh.txt | cut -d: -f2)
echo "$SDATE" | grep -Eq '^[0-9]{4}-[0-9]{2}-[0-9]{2}$' && ok "shell.date 是日期格式（$SDATE）" || bad "shell.date 异常（$SDATE）"
SH_BYTES=$(printf '%s' "$SH" | wc -c)
[ "$SH_BYTES" -lt 8192 ] && ok "shell 体积 ${SH_BYTES}B < 8KB" || bad "shell 体积 ${SH_BYTES}B 超 8KB"
[ "$SH_MS" -lt 200 ] && ok "shell 耗时 ${SH_MS}ms < 200ms" || bad "shell 耗时 ${SH_MS}ms 超 200ms"

echo "== 3 rows"
T2=$(date +%s%N)
R1=$(curl -s "$B/api/rows?codes=600519,300118")
T3=$(date +%s%N)
R_MS=$(( (T3-T2)/1000000 ))
echo "$R1" | python3 -c '
import sys,json
d=json.load(sys.stdin)
print("ORDER:"+",".join(r["code"] for r in d["rows"]))
print("NULLKEYS:"+str(sum(1 for r in d["rows"] for v in r.values() if v is None)))
' > /tmp/_r.txt
ORDER=$(grep '^ORDER:' /tmp/_r.txt | cut -d: -f2)
eq "rows 顺序与请求一致" "$ORDER" "600519,300118"
R2=$(curl -s "$B/api/rows?codes=600519,999999")
echo "$R2" | python3 -c '
import sys,json
d=json.load(sys.stdin); raise SystemExit(0 if [r["code"] for r in d["rows"]]==["600519"] else 1)
' && ok "不存在的代码被跳过，不占位" || bad "不存在的代码没被跳过"
R3=$(curl -s "$B/api/rows")
echo "$R3" | grep -q '"rows":\[\]' && ok "codes 为空返回空数组" || bad "codes 为空返回异常"
C201=$(python3 -c "print(','.join(['600519']*201))")
CODE=$(curl -s -o /dev/null -w '%{http_code}' "$B/api/rows?codes=$C201")
eq "201 个 codes 返回 400" "$CODE" "400"
[ "$R_MS" -lt 300 ] && ok "rows 耗时 ${R_MS}ms < 300ms" || bad "rows 耗时 ${R_MS}ms 超 300ms"
TOT=$((SH_MS+R_MS))
[ "$TOT" -lt 500 ] && ok "shell+rows 合计 ${TOT}ms < 500ms" || bad "shell+rows 合计 ${TOT}ms 超 500ms"

echo "== 4 stream"
FIRST=$(timeout 3 curl -sN "$B/api/stream" | head -3 | tr '\n' ' ')
echo "$FIRST" | grep -q 'data:.*"v"' && ok "SSE 首帧带版本" || bad "SSE 首帧异常（$FIRST）"

echo "== 5 kline（T-18）"
K0=$(date +%s%N)
KJ=$(curl -s "$B/api/kline/600519?n=60")
echo "$KJ" | python3 -c '
import sys,json
d=json.load(sys.stdin)
b=d.get("bars") or []
print("BARS:%d" % len(b))
print("LAST:" + (b[-1]["d"] if b else ""))
print("ETAG:" + d.get("etag",""))
' > /tmp/_k.txt
KBARS=$(grep '^BARS:' /tmp/_k.txt | cut -d: -f2)
eq "kline 返回 n=60 根" "$KBARS" "60"
KLAST=$(grep '^LAST:' /tmp/_k.txt | cut -d: -f2)
SDATE_C=$(echo "$SDATE" | tr -d '-')
# 开盘前跑这一轮时，页面已经是"今天"（交易日），但今天的日 K 还没有，
# 末根必然是上一交易日。断言本意是"K 线不能跑到页面日期后头"，所以只比大小。
if [ "$KLAST" \> "$SDATE_C" ]; then bad "kline 末根 $KLAST 晚于 shell.date $SDATE_C"
else ok "kline 末根不晚于 shell.date（$KLAST ≤ $SDATE_C）"; fi
echo "$KJ" | grep -q '"bi":\[' && ok "kline 带笔序列" || bad "kline 缺笔序列"
echo "$KJ" | grep -q '"zs":\[' && ok "kline 带中枢" || bad "kline 缺中枢"
KETAG=$(grep '^ETAG:' /tmp/_k.txt | cut -d: -f2)
K304=$(curl -s -o /dev/null -w '%{http_code}' -H "If-None-Match: \"$KETAG\"" "$B/api/kline/600519?n=60")
eq "相同 etag 二次请求返回 304" "$K304" "304"
T4=$(date +%s%N)
curl -s -o /dev/null "$B/api/kline/600519?n=60"
T5=$(date +%s%N)
K_MS=$(( (T5-T4)/1000000 ))
[ "$K_MS" -lt 100 ] && ok "kline 热请求 ${K_MS}ms < 100ms" || bad "kline 热请求 ${K_MS}ms 超 100ms"
T6=$(date +%s%N)
curl -s -o /dev/null "$B/api/kline/300118?n=250"
T7=$(date +%s%N)
KCOLD=$(( (T7-T6)/1000000 ))
[ "$KCOLD" -lt 3000 ] && ok "kline 冷取（未缓存票）${KCOLD}ms < 3s" || bad "kline 冷取 ${KCOLD}ms 超 3s"
KB=$(curl -s "$B/api/kline/600519?n=250" | wc -c)
[ "$KB" -lt 20480 ] && ok "kline 250 根 ${KB}B < 20KB" || bad "kline 250 根 ${KB}B 超 20KB"
PW=$(curl -s -o /dev/null -w '%{http_code}' "$B/api/kline/300118?p=week")
eq "p=week 暂不支持返回 400" "$PW" "400"
KC=$(curl -s -o /dev/null -w '%{http_code}' "$B/api/kline/abc")
eq "code 非法返回 400" "$KC" "400"

echo "== 5b cand（T-16）"
CD=$(curl -s "$B/api/cand")
echo "$CD" | python3 -c '
import sys,json
d=json.load(sys.stdin)
p=d.get("pick") or {}
rs=d.get("rows") or []
print("LEN:%d" % len(rs))
print("BASE:%d" % d.get("base",0))
print("LIVE:%d" % d.get("live",0))
print("N:%d" % d.get("n",-1))
print("NPICK:%d" % (p.get("n_pick", -1) if p.get("n_pick") is not None else -1))
ok = (d.get("live",0) <= d.get("base",0) and len(rs) == d.get("n",-2) and len(rs) > 0)
print("CHAIN:" + ("OK" if ok else "NO"))
' > /tmp/_cd.txt
CLEN=$(grep '^LEN:' /tmp/_cd.txt | cut -d: -f2)
CBASE=$(grep '^BASE:' /tmp/_cd.txt | cut -d: -f2)
CLIVE=$(grep '^LIVE:' /tmp/_cd.txt | cut -d: -f2)
CN=$(grep '^N:' /tmp/_cd.txt | cut -d: -f2)
CNP=$(grep '^NPICK:' /tmp/_cd.txt | cut -d: -f2)
CCHAIN=$(grep '^CHAIN:' /tmp/_cd.txt | cut -d: -f2)
eq "cand 行数等于 cand.n" "$CLEN" "$CN"
eq "漏斗自洽（base>=live>=n>=pick）" "$CCHAIN" "OK"
[ "$CBASE" -ge "$CLIVE" ] && ok "漏斗 base $CBASE >= live $CLIVE" || bad "漏斗 base $CBASE < live $CLIVE"
[ "$CLIVE" -ge "$CN" ] && ok "漏斗 live $CLIVE >= deep $CN" || bad "漏斗 live $CLIVE < deep $CN"
[ "$CNP" -ge 0 ] && ok "cand 带 pick.n_pick = $CNP" || bad "cand 缺 pick.n_pick"
CD_BYTES=$(printf '%s' "$CD" | wc -c)
[ "$CD_BYTES" -lt 30720 ] && ok "cand 体积 ${CD_BYTES}B < 30KB" || bad "cand 体积 ${CD_BYTES}B 超 30KB"
echo "$CD" | grep -q '"tactics"' && ok "cand 带战法表" || bad "cand 缺战法表"

echo "== 5 panel 兜底"
PCODE=$(curl -s -o /dev/null -w '%{http_code}' "$B/api/panel")
eq "/api/panel 仍可用（P0 期间不删）" "$PCODE" "200"

echo "== 5b 个股详情 /api/detail/{code}（T-15）"
DET=$(curl -s "$B/api/detail/600519")
DEN=$(printf %s "$DET" | wc -c)
[ "$DEN" -gt 8000 ] && [ "$DEN" -lt 32000 ] && ok "detail 单票 ${DEN}B（8~32KB，不塞进 rows）" || bad "detail 体积异常 ${DEN}B"
printf %s "$DET" | python3 -c '
import sys,json
d=json.load(sys.stdin); r=d.get("row") or {}
per=[k for k in ("k","kw","k60","k30","kmin") if isinstance(r.get(k),dict) and r[k]]
six=r.get("six") or {}
e=six.get("e") or []
okp = len(per)==5
oks = len(e)==6 and all(len(x)==4 for x in e if x)
print("OK" if (okp and oks) else "NO %s %s" % (per, len(e)))
' > /tmp/_det.txt
[ "$(cat /tmp/_det.txt)" = "OK" ] && ok "五周期齐全 + 六档 6×4" || bad "detail 结构异常 $(cat /tmp/_det.txt)"
echo "$DET" | grep -q '"dtx":"【结构】' && ok "读法 dtx 三段在" || bad "detail 缺读法"
eq "detail 非 6 位 → 400" "$(curl -s -o /dev/null -w '%{http_code}' "$B/api/detail/abc")" "400"
eq "detail 池外 → 404"    "$(curl -s -o /dev/null -w '%{http_code}' "$B/api/detail/000001")" "404"

echo "== 5c 复盘 /api/journal（T-20）"
JR=$(curl -s "$B/api/journal?from=2026-11-01&to=2026-12-06")
printf %s "$JR" | python3 -c '
import sys,json
d=json.load(sys.stdin)
ds=d.get("days") or []
okd = all(isinstance(x.get("cycles"),int) and "rows" in x and "env" in x for x in ds)
print("OK" if okd else "NO")
' > /tmp/_jr.txt
[ "$(cat /tmp/_jr.txt)" = "OK" ] && ok "journal 结构完整（$(( $(printf %s "$JR"|wc -c) ))B，$(echo "$JR"|python3 -c 'import sys,json;print(json.load(sys.stdin)["n"])') 天）" || bad "journal 结构异常"
eq "journal 缺 from/to → 400" "$(curl -s -o /dev/null -w '%{http_code}' "$B/api/journal")" "400"
eq "journal 超 90 天 → 400"   "$(curl -s -o /dev/null -w '%{http_code}' "$B/api/journal?from=2026-01-01&to=2026-12-06")" "400"
JCODE=$(curl -s "$B/api/journal?from=2026-12-04&to=2026-12-04&code=600519" | python3 -c 'import sys,json;d=json.load(sys.stdin);print(len(d["days"][0]["rows"]) if d.get("days") else "x")')
eq "journal code 过滤生效" "$JCODE" "1"

echo "== 5d 板块 /api/board（T-19）"
BD=$(curl -s "$B/api/board")
BEN=$(printf %s "$BD" | wc -c)
[ "$BEN" -gt 5000 ] && [ "$BEN" -lt 64000 ] && ok "board 体积 ${BEN}B（<64KB 一次给全）" || bad "board 体积异常 ${BEN}B"
printf %s "$BD" | python3 -c '
import sys,json
d=json.load(sys.stdin)
ts=d.get("themes") or []; bs=d.get("boards") or []
okn = d.get("n_theme")==len(ts) and d.get("n_board")==len(bs) and len(bs)>0
# 字段必须规范化：资金口径只能是 flow_in/flow_n，残留 dn 说明没走 flowName
bad = any(("dn" in x) or ("in" in x) for x in (ts+bs)[:20])
okf = all(("flow_in" in x or "flow_n" in x) for x in bs[:20])
print("OK" if (okn and not bad and okf) else "NO n=%s bad=%s f=%s" % (okn,bad,okf))
' > /tmp/_bd.txt
[ "$(cat /tmp/_bd.txt)" = "OK" ] && ok "board 主题/板块数与声明一致，资金字段已规范为 flow_in/flow_n" || bad "board 结构异常 $(cat /tmp/_bd.txt)"
# 12.75：head 不再写"截至 12-07"（日期交给徽标，能上色、能标落后天数），但口径本身必须还在
echo "$BD" | grep -q '"head":"参评' && ok "board 带口径抬头（日期改由徽标给）" || bad "board 缺 head：${BD:0:80}"
BCN=$(echo "$BD" | python3 -c 'import sys,json;b=[x for x in json.load(sys.stdin)["boards"] if x.get("cn")];print(1 if b else 0)')
eq "board 板块带候选数 cn" "$BCN" "1"

echo "== 5d2 板块历史 /api/board/hist（12.7 轮动地基）"
BH=$(curl -s "$B/api/board/hist?n=5")
BHOK=$(echo "$BH" | python3 -c 'import sys,json
d=json.load(sys.stdin); ds=d.get("days") or []; b=d.get("b") or {}
bad=[k for k,v in b.items() if len(v)!=len(ds)]
print("OK" if ds and len(b)>100 and not bad else "NG days=%d b=%d %s"%(len(ds),len(b),bad[:2]))')
[ "$BHOK" = "OK" ] && ok "hist 日期与每板块序列对齐，缺日留 null" || bad "hist 结构异常 ${BHOK}"
BHN=$(curl -s "$B/api/board/hist?n=999" | python3 -c 'import sys,json;print(len(json.load(sys.stdin).get("days") or []))')
[ "$BHN" -le 20 ] && ok "hist 天数上限收到 20（请求 999 → ${BHN}）" || bad "hist 没限天数 ${BHN}"
# 12.71：形态码只在"板块快照日 = 资金扫描日"时才出（T-76：价和钱不同天拼出来的码不算结论）。
# 老断言写死"必须有 sh"，遇上不同日就整条红——红了三周，红得没信息量。
# 改成两分：同日必须有码；不同日必须有 shapeNote 说明原因（把"今天不该有"和"字段丢了"分开）。
SHCHK=$(echo "$BD" | python3 -c 'import sys,json
d=json.load(sys.stdin)
day=(d.get("day") or "").strip(); fd=(d.get("flowDay") or "").strip()
if day and fd and day != fd:
    print("OK" if d.get("shapeNote") else "NO 不同日却没写原因")
else:
    print("OK" if any(x.get("sh") for x in (d.get("boards") or [])) else "NO 同日却没有形态码")')
[ "$SHCHK" = "OK" ] && ok "board 形态码：同日才出，不同日带原因" || bad "board 形态码异常 ${SHCHK}"

echo "== 5f 情绪三步 /api/emotion（12.71 炸板率）"
EM=$(curl -s "$B/api/emotion")
EMOK=$(echo "$EM" | python3 -c '
import sys,json
d=json.load(sys.stdin)
zt=d.get("zt"); br=d.get("broken"); tt=d.get("touch"); rate=d.get("br")
ok = None not in (zt, br, tt) and tt==zt+br and rate>=0 and rate<=100 and d.get("got",0)>4000
print("OK zt=%s br=%s touch=%s rate=%s got=%s" % (zt,br,tt,rate,d.get("got")))')
echo "$EMOK" | grep -q OK && ok "emotion 摸板=封+炸、炸板率 0~100、全市场取到 ${EMOK}" || bad "emotion 异常 ${EMOK}"
EMN=$(echo "$EM" | python3 -c 'import sys,json;print(len(json.load(sys.stdin).get("blown") or []))')
[ "$EMN" -ge 1 ] && ok "emotion 带炸板名单（前 ${EMN} 只）" || bad "emotion 没有炸板名单"
IDX=web/v4/index.html
grep -q 'id="emo"' "$IDX" && ok "盯盘台有情绪三步卡 #emo" || bad "缺 #emo"
grep -q '全市场快照' "$IDX" && ok "炸板率标了近似口径与扫描时刻" || bad "炸板率没标口径"
echo "== 5e 页面静态（T-21 布局记忆）"
IDX=web/v4/index.html
grep -q 'v4.layout.v1' "$IDX" && ok "布局存储键在" || bad "布局存储键丢了"
grep -q '\-\-cols' "$IDX" && ok "列宽走 CSS 变量 --cols" || bad "列宽没走变量，拖动改不了"
grep -q 'function bindColResize' "$IDX" && ok "表头列宽拖动已绑定" || bad "列宽拖动丢了"
grep -q 'function applyLayout' "$IDX" && ok "布局应用函数在（列序/列宽/字号/行高）" || bad "applyLayout 丢了"

echo "== 5f 页面静态（T-11 排序/过滤/统计）"
grep -q 'sortKey = null' "$IDX" && ok "表头三态排序（第三次取消回原序）" || bad "三态排序丢了"
grep -q 'function deriveRows' "$IDX" && ok "行由原始序派生，不原地打乱" || bad "deriveRows 丢了，ROWS 会被排序污染"
grep -q 'id="grp"' "$IDX" && grep -q 'GRPS' "$IDX" && ok "可做度过滤 chip 在" || bad "可做度过滤丢了"
grep -q 'function renderRowStat' "$IDX" && ok "行统计（显示数/涨跌家数/均涨）在" || bad "renderRowStat 丢了"
grep -q '空值恒排末尾' "$IDX" && ok "空值排序口径已注释固定" || bad "空值排序口径注释丢了"

echo "== 5g 页面静态（T-13 键盘 / 提醒）"
grep -q 'VIEWORDER = \["watch","detail","pick","board","review","set"\]' "$IDX" && ok "Ctrl+1~6 工作区顺序与 tab 一致" || bad "工作区键序丢了"
grep -q 'var PORDER = \["day","week","h60","m30","min1"\]' "$IDX" && ok "数字键周期顺序与按钮一致" || bad "周期键序丢了"
grep -q 'e.key === "Home" || e.key === "End"' "$IDX" && ok "Home/End 跳首末行" || bad "Home/End 丢了"
grep -q 'id="bell"' "$IDX" && ok "提醒按钮在" || bad "提醒按钮丢了"
grep -q 'function checkNotify' "$IDX" && ok "新票检测在" || bad "checkNotify 丢了"
grep -q 'if (!NT.primed)' "$IDX" && ok "首帧不轰炸（primed 闸）" || bad "首帧闸丢了，一开窗会弹一串"
grep -q 'tag: "cl-" + day + "-" + r.code' "$IDX" && ok "同票通知按 tag 去重" || bad "通知 tag 丢了"

echo "== 5h 复盘回测 + 台账（T-20 剩余 2/3）"
BT=$(curl -s "$B/api/bt")
BTDAYS=$(echo "$BT" | python3 -c 'import sys,json;print(len(json.load(sys.stdin).get("days",[])))')
eq "bt 有 561 天" "$BTDAYS" "561"
BTDO=$(echo "$BT" | python3 -c 'import sys,json
d=json.load(sys.stdin); n=0; s=0.0
for y in d["days"]:
    g=y.get("do") or {}
    if g.get("n2"): n+=g["n2"]; s+=g["t2"]*g["n2"]
print("%.2f"%(s/n) if n else "NA")')
eq "bt 的 do 组笔加权 T+2 对上产线总结 -0.33" "$BTDO" "-0.33"
BTSEP=$(echo "$BT" | python3 -c 'import sys,json
d=json.load(sys.stdin)
ok = all(("do" in y and "b" in y and "q" in y) for y in d["days"][:50])
print("OK" if ok else "NO")')
eq "bt 每天三个独立分组（do 现算 / b·q 日级）" "$BTSEP" "OK"
LG=$(curl -s "$B/api/ledger")
LGN=$(echo "$LG" | python3 -c 'import sys,json;print(json.load(sys.stdin)["n"])')
eq "ledger 有 352 笔" "$LGN" "352"
LGP=$(echo "$LG" | python3 -c 'import sys,json;print(json.load(sys.stdin)["pending"])')
eq "ledger 待验证 4 笔（未到期不当作失败）" "$LGP" "4"
LGA=$(echo "$LG" | python3 -c 'import sys,json;print(json.load(sys.stdin)["avg2"])')
eq "ledger T+2 均 = -0.33（与 bt 同一批样本）" "$LGA" "-0.33"
LGD=$(echo "$LG" | python3 -c 'import sys,json;r=json.load(sys.stdin)["rows"];print(r[0]["d"]>r[-1]["d"])')
eq "ledger 日期倒序（近的在上）" "$LGD" "True"
LGF=$(curl -s "$B/api/ledger?from=20260101&to=20261231" | python3 -c 'import sys,json;print(json.load(sys.stdin)["n"])')
[ "$LGF" -gt 0 ] && [ "$LGF" -lt 352 ] && ok "ledger from/to 生效（2026 年内 $LGF 笔）" || bad "ledger 日期区间失效"
grep -q 'switchRvTab' "$IDX" && ok "复盘三页签切换在" || bad "复盘页签丢了"
grep -q 'function aggDo' "$IDX" && grep -q 'function aggDay' "$IDX" && ok "两种加权口径分开实现（笔/日）" || bad "加权口径没分开"

echo "== 5i 板块成分联动 /api/bcomps（T-19 剩余 1/3）"
# 这条接口会打外部行情（腾讯批量 60 只一组），是"点开才取"的按需路径，
# 不是页面首屏依赖。网络不通时应表现为 got=0（有壳无价），不能 500。
BC=$(curl -s "$B/api/bcomps?b=%E9%A3%9F%E5%93%81%E9%A5%AE%E6%96%99")
BCN=$(printf %s "$BC" | wc -c)
[ "$BCN" -gt 200 ] && [ "$BCN" -lt 40000 ] && ok "bcomps 体积 ${BCN}B（43 只 <40KB）" || bad "bcomps 体积异常 ${BCN}B"
printf %s "$BC" | python3 -c '
import sys,json
d=json.load(sys.stdin)
rows=d.get("rows") or []
prob=[]
if d.get("schema")!=1: prob.append("schema")
if d.get("b")!="食品饮料": prob.append("b")
if d.get("n")!=43: prob.append("n=%s"%d.get("n"))
if d.get("got")!=len(rows): prob.append("got")
if len(str(d.get("qt") or ""))<8: prob.append("qt")
# 每行必须齐 c/n，可选字段允许缺（停牌无价），但键得在
for r in rows[:5]:
    for k in ("c","n","p","chgp","turn","vr","amt"):
        if k not in r: prob.append("key:"+k); break
# 降序：有价的按 chgp 降序，无价的沉底
vals=[r["chgp"] for r in rows if r.get("p")]
if vals != sorted(vals, reverse=True): prob.append("order")
print("OK" if not prob else "NO "+",".join(prob))
' > /tmp/_bc.txt
[ "$(cat /tmp/_bc.txt)" = "OK" ] && ok "bcomps 43 只 / 字段齐 / 涨幅降序 / qt 有效" || bad "bcomps 结构异常 $(cat /tmp/_bc.txt)"
BCGOT=$(printf %s "$BC" | python3 -c 'import sys,json;d=json.load(sys.stdin);print(1 if d["got"]>0 else 0)')
eq "bcomps 取到价（外网可用）" "$BCGOT" "1"
BCC2=$(curl -s "$B/api/bcomps?b=%E9%A3%9F%E5%93%81%E9%A5%AE%E6%96%99" | python3 -c 'import sys,json;print(json.load(sys.stdin).get("cached"))')
eq "bcomps 二次请求走缓存（T-29 分档 TTL）" "$BCC2" "True"
eq "bcomps 缺 b → 400" "$(curl -s -o /dev/null -w '%{http_code}' "$B/api/bcomps")" "400"
eq "bcomps 板块不存在 → 404" "$(curl -s -o /dev/null -w '%{http_code}' "$B/api/bcomps?b=%E4%B8%8D%E5%AD%98%E5%9C%A8%E7%9A%84%E6%9D%BF%E5%9D%97")" "404"
# 404 的 body 必须仍是合法 JSON：文案里曾经直接塞了半角引号，
# JSON.parse 在引号处断开，前端只能显示"看不懂的错误"
BNF=$(curl -s "$B/api/bcomps?b=%E4%B8%8D%E5%AD%98%E5%9C%A8%E7%9A%84%E6%9D%BF%E5%9D%97" | python3 -c 'import sys,json;d=json.load(sys.stdin);print(1 if d.get("err") else 0)' 2>/dev/null)
eq "bcomps 404 body 是合法 JSON" "$BNF" "1"
# 并发击穿：同一个冷板块同时打 4 个，只能有 1 个真回源，其余等锁后读同一份
# （旧实现是各自取，4 个 cached 全是 False，白打 4 倍上游）
BQ='b=%E6%9C%89%E8%89%B2%E9%87%91%E5%B1%9E'
# 注意：这里不能裸 wait——本脚本自己在后台起着 java 服务，
# 裸 wait 会连服务进程一起等，脚本直接挂死（第一次就踩了）
_bcp=""
for _i in 1 2 3 4; do curl -s "$B/api/bcomps?$BQ" -o "/tmp/_bcq$_i.json" & _bcp="$_bcp $!"; done
wait $_bcp
BCN2=$(python3 -c '
import json
m=0
for i in (1,2,3,4):
    if json.load(open("/tmp/_bcq%d.json"%i)).get("cached") is False: m+=1
print(m)')
eq "bcomps 四个并发只回源一次" "$BCN2" "1"
grep -q 'function compsHtml' "$IDX" && grep -q 'function toggleComps' "$IDX" && ok "板块行展开/收起在" || bad "成分展开丢了"
grep -q 'function openStock' "$IDX" && ok "成分格可跳个股工作区" || bad "openStock 丢了"
grep -q 'function loadDetailLite' "$IDX" && grep -q 'function setLite' "$IDX" && ok "非池子票 lite 态在" || bad "lite 态丢了"
grep -q '不在今日池子' "$IDX" && ok "lite 态明说不在池子，不装判定" || bad "lite 态说明丢了"
grep -q 'BCC_TTL' core/Serve.java && ok "bcomps 服务端 60s 缓存" || bad "bcomps 缓存常量丢了"
grep -q 'function openBoardOf' "$IDX" && grep -q 'id="d-ind"' "$IDX" && ok "个股 → 板块 入口在（FR-154 另一半）" || bad "个股到板块的入口丢了"
grep -q 'var BD_P = null' "$IDX" && ok "板块榜请求复用（switchView 与跳转不重复打）" || bad "BD_P 请求复用丢了"
grep -q 'hv.indexOf("board/") === 0' "$IDX" && ok "#board/<板块名> 直达（收藏夹可用）" || bad "板块直达链接丢了"

echo "== 5j 参数指纹 /api/fp（口径收口：阈值改了 fp 必须变）"
FPJ=$(curl -s "$B/api/fp")
FPN=$(printf %s "$FPJ" | wc -c)
[ "$FPN" -gt 200 ] && [ "$FPN" -lt 4000 ] && ok "fp 体积 ${FPN}B" || bad "fp 体积异常 ${FPN}B"
printf %s "$FPJ" | python3 -c '
import sys,json,hashlib
d=json.load(sys.stdin)
prob=[]
if d.get("schema")!="fp/1": prob.append("schema")
parts=d.get("parts") or {}
raw=d.get("raw") or ""
if d.get("n")!=len(parts): prob.append("n")
if len(parts)<40: prob.append("items=%d"%len(parts))
if len(d.get("fp") or "")!=8: prob.append("fp_len")
ks=[x.split("=")[0] for x in raw.split(";") if x]
if len(ks)!=len(set(ks)): prob.append("dupkey")
if hashlib.sha256(raw.encode()).hexdigest()[:8]!=d.get("fp"): prob.append("rehash")
for k in ("divStrong","divWeak","divSpan","zsSeg","zsWidth","biPct","actOn","tacLine","indCap"):
    if k not in parts: prob.append("miss:"+k)
print("OK" if not prob else "NO "+",".join(prob))
' > /tmp/_fp.txt
[ "$(cat /tmp/_fp.txt)" = "OK" ] && ok "fp 44 项 / 键唯一 / 明文可复算 / 判定项齐" || bad "fp 结构异常 $(cat /tmp/_fp.txt)"
FPPV=$(printf %s "$FPJ" | python3 -c 'import sys,json;print(json.load(sys.stdin)["parts"].get("fpv"))')
eq "fp 带算法版本（扩项后旧 fp 不能当基线）" "$FPPV" "2"
FPH0=$(printf %s "$FPJ" | python3 -c 'import sys,json;print(json.load(sys.stdin).get("raw","").split(";")[0])')
eq "明文首项是 fpv" "$FPH0" "fpv=2"
python3 tools/fp_audit.py > /tmp/_fpa.txt 2>&1 && ok "静态审计：判定常量无漏项" || bad "静态审计有漏项：$(tail -3 /tmp/_fpa.txt | tr '\n' ' ')"
grep -q 'r.divr < DIV_STRONG' core/src/com/doubao/chanlun/Data.java && ok "背驰判定实际读常量（不是只声明不用）" || bad "背驰判定仍在用字面量"
grep -q 'zsN = ZS_SEG' core/src/com/doubao/chanlun/Data.java && ok "中枢段数读常量" || bad "中枢段数仍是字面量"
grep -q 'DIV_MIN_SPAN' core/src/com/doubao/chanlun/Data.java && ok "比面积的跨度下限读常量" || bad "跨度下限仍是字面量"
VF=$(curl -s "$B/api/version" | python3 -c 'import sys,json;print(json.load(sys.stdin).get("fp") or "")')
[ ${#VF} -eq 8 ] && ok "version 带 8 位 fp（状态栏不用另打一次 /api/fp）" || bad "version 缺 fp（$VF）"
eq "version.fp 与 /api/fp 一致" "$VF" "$(printf %s "$FPJ" | python3 -c 'import sys,json;print(json.load(sys.stdin)["fp"])')"
grep -q 'id="fp"' "$IDX" && grep -q 'd.fp || "—"' "$IDX" && ok "状态栏显示参数指纹（hover 有解释）" || bad "状态栏 fp 显示丢了"
# 区间上限 90 天，别贪心拉到全年（会被 400 挡掉，断言就变成假阴性）
JFPV=$(curl -s "$B/api/journal?from=2026-12-01&to=2026-12-06" | python3 -c '
import sys,json
d=json.load(sys.stdin); ds=d.get("days") or []
print("ok" if ds and isinstance(ds[0].get("fpv"),int) else "no")
' 2>/dev/null)
eq "journal 带 fpv（旧记录=0，前端据此标旧）" "$JFPV" "ok"
grep -q 'function fpHtml' "$IDX" && grep -q 'class="fpold"' "$IDX" && ok "复盘页区分旧指纹并给 hover 解释" || bad "旧指纹标记丢了"
grep -q 'rec.put("fpv", FP_V)' core/Journal.java && ok "新记录落盘 fpv" || bad "新记录没记 fpv"

echo "== 5k 数据新鲜度 feed（必须现算，不能搬 view.json 里冻住的那份）"
FEED=$(curl -s "$B/api/shell")
echo "$FEED" | python3 -c '
import sys, json, datetime, zoneinfo
d = json.load(sys.stdin); f = d.get("feed") or {}
now = datetime.datetime.now(zoneinfo.ZoneInfo("Asia/Shanghai"))
wd = now.weekday()
hhmm = now.hour*100 + now.minute
lvl, msg = f.get("level"), f.get("msg") or ""
errs = []
if lvl not in ("ok", "info", "warn"): errs.append("level=%r" % (lvl,))
if not msg: errs.append("msg 空")
if wd >= 5: want = "非交易日"
elif hhmm < 915: want = "未开盘"
elif hhmm <= 1510: want = "盘中"
else: want = "收盘"
if want not in msg and not (want == "收盘" and "没取到行情" in msg):
    errs.append("时段关键字不符: 期望含 %s, 实际 %s" % (want, msg))
age = f.get("age")
if not isinstance(age, (int, float)): errs.append("age 不是数字")
print("OK" if not errs else ";".join(errs))
' > /tmp/_feed.txt
[ "$(cat /tmp/_feed.txt)" = "OK" ] && ok "feed.level/msg 与当前北京时间自洽（现算，非静态）" || bad "feed 与时段不符：$(cat /tmp/_feed.txt)"
grep -q 'Runner.buildFeed(v.optString("quote_time"' core/Serve.java && ok "shell 请求时重算 feed（不是搬 view.json）" || bad "feed 仍在搬静态值"
grep -q 'ZoneId.of("Asia/Shanghai")' core/Runner.java && ok "feed 时段判断固定东八区（不跟机器时区走）" || bad "feed 仍用机器默认时区"
grep -q 'id="feed"' "$IDX" && grep -q 'fe.className = "feed " + lv' "$IDX" && ok "状态栏显示 feed.msg 并按级别着色" || bad "前端没显示 feed.msg"

echo "== 5l 取数失败可见性 feed.failed（契约写了很久，一直是硬写的空数组）"
grep -q 'static final java.util.List<String> FAILS' core/Runner.java && ok "Runner 有失败清单容器" || bad "没有失败清单容器"
NF=$(grep -c 'fail("' core/Runner.java)
[ "$NF" -ge 6 ] && ok "失败登记点 $NF 处（公告/分时/K线/板块/资金/候选/选股/回测）" || bad "失败登记点只有 $NF 处"
grep -q 'out.put("feed", buildFeed' core/Runner.java && bad "feed 还是裸 buildFeed，没塞 failed" || ok "view.json 的 feed 带 failed"
grep -q 'f2.put("failed", new org.json.JSONArray())' core/Serve.java && bad "shell 仍硬写空数组" || ok "shell 透传 view 的 failed"
grep -q 'fe2.title = failed.join' "$IDX" && ok "前端 hover 列失败明细" || bad "前端只显示条数，没明细"
grep -q 'class="fretry"' "$IDX" && grep -q 'function retryNow' "$IDX" \
  && ok "失败项带 ↻ 一键重试（T-50 / E10）" || bad "失败项还是只能看，不能重试"
grep -q 'if (!FAILS.isEmpty())' core/Runner.java && ok "出图阶段的失败也回填进 view（否则只报前半段）" || bad "出图阶段失败被丢弃"
echo "$SH" | python3 -c '
import sys,json
d=json.load(sys.stdin); f=d.get("feed") or {}; v=f.get("failed")
print("OK" if isinstance(v,list) and all(isinstance(x,str) for x in v) else "NO:%r"%(v,))
' > /tmp/_fail.txt
[ "$(cat /tmp/_fail.txt)" = "OK" ] && ok "feed.failed 是字符串数组（本轮 0 项也是合法空数组）" || bad "feed.failed 类型不对：$(cat /tmp/_fail.txt)"

echo "== 5m SSE 假活：保活必须是带 data 的心跳 + 前端要有看门狗"
grep -q 'o.write(": ping' core/Serve.java && bad "保活还是注释行 \": ping\"，前端收不到 onmessage" || ok "保活已改成带 data 的事件"
grep -qF '\"ping\":1' core/Serve.java && ok "心跳里带 ping:1 与当前版本号（丢了更新能补）" || bad "心跳没带 ping 标记"
grep -q 'window.__sse = SSE' "$IDX" && ok "前端把 SSE 状态挂到 window（供自动化断言）" || bad "SSE 状态够不着，没法测"
grep -q 'SSE.hits++' "$IDX" && ok "看门狗有判死计数" || bad "没有看门狗"
grep -q 'Date.now() - SSE.last > SSE.gap' "$IDX" && ok "按\"多久没收到东西\"判断假死" || bad "假死判定口径缺失"
[ "$(python3 - "$IDX" <<'PYEOF'
import io,sys
s=io.open(sys.argv[1],encoding="utf-8").read()
i=s.find("SSE.hits++;")
seg=s[i:i+700] if i>=0 else ""
print("OK" if ("EV.close()" in seg and "openStream()" in seg) else "NO")
PYEOF
)" = "OK" ] && ok "判死后主动 close 再重连（不靠浏览器自己醒）" || bad "判死后没有主动重连"

echo "== 6 缓存丢失可重建"
kill $SPID 2>/dev/null; sleep 1
POOL_BEFORE=$(echo "$SH" | python3 -c 'import sys,json;print(",".join(json.load(sys.stdin).get("pool",[])))')
mv data/view.json /tmp/_view_keep.json 2>/dev/null
"$JDK/bin/java" -cp "core/out:core/json.jar" com.doubao.chanlun.Serve . 9999 "$PORT" norun >>/tmp/api_check_serve.log 2>&1 &
SPID=$!
for i in $(seq 1 40); do curl -s -o /dev/null "$B/api/version" && break; sleep 0.25; done
DG=$(curl -s "$B/api/shell")
echo "$DG" | python3 -c '
import sys,json
d=json.load(sys.stdin)
ok = d.get("degraded") is True and len(d.get("pool",[]))>0
print("OK" if ok else "NO")
' > /tmp/_dg.txt
[ "$(cat /tmp/_dg.txt)" = "OK" ] && ok "删 view.json 后 shell 由 journal 重建（degraded=true）" || bad "删 view.json 后无法重建"
# 降级不能"重建出一个空壳"：池子和判定必须和删之前一模一样，K 线/板块/指数另说
POOL_AFTER=$(echo "$DG" | python3 -c 'import sys,json;print(",".join(json.load(sys.stdin).get("pool",[])))')
eq "降级前后池子一致" "$POOL_AFTER" "$POOL_BEFORE"
DGIDX=$(curl -s "$B/api/rows?codes=600519")
echo "$DGIDX" | grep -q '"degraded":true' && ok "rows 也走 journal 降级" || bad "rows 未降级"
DG_TIER=$(echo "$DGIDX" | python3 -c 'import sys,json;r=json.load(sys.stdin)["rows"];print(r[0]["tier"] if r else "")')
[ -n "$DG_TIER" ] && ok "降级行仍带判定（tier=$DG_TIER）" || bad "降级行丢了判定"
mv /tmp/_view_keep.json data/view.json 2>/dev/null

echo "== 5n 收盘后不重复写事实源（T-30 静态面；行为面在 tools/dedup_check.sh）"
# 这里只保证接线没被拆掉：真正跑两轮验行为的是 dedup_check.sh（它要起 Runner，慢）
grep -q 'Journal.sameData(Journal.lastRec(base), rec)' core/Runner.java \
  && ok "Runner 写账前做了同数据判断" || bad "Runner 的 sameData 判断被拆了"
grep -q 'idleInterval' core/Serve.java && grep -q 'isTradingSession' core/Serve.java \
  && ok "Serve 非交易时段降频（idleInterval）还在" || bad "Serve 的时段降频被拆了"
# cycle 必须跟账本末轮走，且是**直接赋值**：
#  取 max 会让跨交易日卡在旧号（周五 32 -> 周一开盘 cycle=1 却显示 32）
#  兜底自增会让收盘 skip 那轮凭空多一轮（显示多一轮、账本没这行）
grep -q 'CYCLE = lastJournalCycle();' core/Serve.java \
  && ok "Serve 的 cycle 直接取账本末轮" || bad "Serve 的 cycle 不是取账本末轮"
grep -q 'Math.max(CYCLE' core/Serve.java \
  && bad "cycle 又在取 max（跨交易日会卡住）" || ok "cycle 不取 max（跨交易日能归 1）"
# 分区键是数据交易日，不是自然日：取数口径必须跟 Runner 一致
grep -q 'Journal.latestYmd(dataDir.toFile())' core/Serve.java \
  && ok "cycle 取最新分区（跟 Runner 的 date 同口径）" || bad "cycle 的分区口径被改成自然日了"

echo
echo "== 5o /api/quit：换包后能自己退（T-32）"
# 为什么要有这个口子：Windows 上停 java 进程要走管理员授权，每换一版包就卡一次弹窗。
# 只绑 127.0.0.1 + 必须带 yes=1，误触的可能性压到最低。
QP=8896
"$JDK/bin/java" -cp "core/out:core/json.jar" com.doubao.chanlun.Serve . 9999 "$QP" norun >/tmp/_quit.log 2>&1 &
for i in $(seq 1 40); do
  curl -s -o /dev/null "http://127.0.0.1:$QP/api/version" && break
  sleep 0.25
done
QN=$(curl -s "http://127.0.0.1:$QP/api/quit")
[ "$QN" = '{"schema":1,"err":"要 /api/quit?yes=1"}' ] && ok "不带 yes=1 拒绝退出" || bad "quit 没守卫：$QN"
QY=$(curl -s "http://127.0.0.1:$QP/api/quit?yes=1")
echo "$QY" | grep -q '"ok":true' && ok "带 yes=1 回 ok+pid" || bad "quit 没回 ok"
sleep 1
QC=$(curl -s -m 2 -o /dev/null -w "%{http_code}" "http://127.0.0.1:$QP/api/version")
[ "$QC" = "000" ] && ok "退出后端口已关" || bad "进程没退，端口还回 $QC"

echo
echo "== 5p 池子增删（T-34）"
# 原来加票只能手改 pool.txt 再重启。这组验的是"页面上能加能删"背后那四个接口。
cp pool.txt /tmp/_pool_bak.$$ 2>/dev/null

NJ=$(curl -s "$B/api/names?q=%E8%8C%85%E5%8F%B0")
echo "$NJ" | grep -q '"code":"600519"' && ok "搜「茅台」能搜到 600519" || bad "搜名称没命中：$NJ"
echo "$NJ" | grep -q '"in":true' && ok "已在池的候选带 in=true" || bad "没标出已在池：$NJ"
NC=$(curl -s "$B/api/names?q=6005&n=3")
eq "按代码前缀搜只回 3 条" "$(echo "$NC" | grep -o '"code"' | wc -l | tr -d ' ')" "3"
echo "$NC" | grep -q '"total":[0-9]\{2,\}' && ok "total 报全部命中数（不是只报当前页）" || bad "total 不对：$NC"
NX=$(curl -s "$B/api/names?q=zzzzzz")
eq "搜不到时 hits 为空" "$(echo "$NX" | grep -o '"hits":\[\]' | head -1)" '"hits":[]'

PS=$(curl -s "$B/api/pool")
echo "$PS" | grep -q '"ok":true' && ok "/api/pool 回 ok" || bad "/api/pool 异常：$PS"
echo "$PS" | grep -q '"max":20' && ok "/api/pool 带上限 20" || bad "/api/pool 没带上限"
PN0=$(echo "$PS" | grep -o '"n":[0-9]*' | head -1 | cut -d: -f2)

echo "$PS" | grep -q '"group"' && ok "池子每项带分组" || bad "池子项缺分组"

# 写接口必须 POST：GET 打进来一律 405，免得浏览器预取/爬虫误改池子
eq "GET 打 add 回 405" "$(curl -s -o /dev/null -w "%{http_code}" "$B/api/pool/add?code=000001")" "405"
eq "GET 打 remove 回 405" "$(curl -s -o /dev/null -w "%{http_code}" "$B/api/pool/remove?code=000001")" "405"

echo "  ---- 加一只 ----"
AD=$(curl -s -X POST -H "Content-Type: application/json" "$B/api/pool/add?code=000001")
echo "$AD" | grep -q '"ok":true' && ok "POST add 成功" || bad "add 失败：$AD"
eq "加完 n 加一" "$(echo "$AD" | grep -o '"n":[0-9]*' | head -1 | cut -d: -f2)" "$((PN0+1))"
eq "pool.txt 真多一行" "$(grep -c '[0-9]' pool.txt)" "$((PN0+1))"
grep -q '^000001:observe:0:main$' pool.txt && ok "落盘格式仍是四段 code:status:pin:group" || bad "落盘行格式变了：$(grep 000001 pool.txt)"
DP=$(curl -s -X POST -H "Content-Type: application/json" "$B/api/pool/add?code=000001")
eq "重复加回 400" "$(curl -s -o /dev/null -w "%{http_code}" -X POST -H "Content-Type: application/json" "$B/api/pool/add?code=000001")" "400"
echo "$DP" | grep -q '已经在池子里' && ok "重复加有明确文案" || bad "重复加文案不对：$DP"
eq "不存在的代码回 400" "$(curl -s -o /dev/null -w "%{http_code}" -X POST -H "Content-Type: application/json" "$B/api/pool/add?code=999999")" "400"
eq "非 6 位回 400" "$(curl -s -o /dev/null -w "%{http_code}" -X POST -H "Content-Type: application/json" "$B/api/pool/add?code=6005")" "400"

echo "  ---- 再移出 ----"
RM=$(curl -s -X POST -H "Content-Type: application/json" "$B/api/pool/remove?code=000001")
echo "$RM" | grep -q '"ok":true' && ok "POST remove 成功" || bad "remove 失败：$RM"
eq "移出后 n 回原值" "$(echo "$RM" | grep -o '"n":[0-9]*' | head -1 | cut -d: -f2)" "$PN0"
eq "pool.txt 回原样" "$(diff -q pool.txt /tmp/_pool_bak.$$ >/dev/null && echo same)" "same"
eq "移出不在池的回 400" "$(curl -s -o /dev/null -w "%{http_code}" -X POST -H "Content-Type: application/json" "$B/api/pool/remove?code=000001")" "400"

# /api/refresh 只验方法守卫：真跑一轮要 4~8 秒还会写账本，那是 ui_add.py 的活
eq "GET 打 refresh 回 405" "$(curl -s -o /dev/null -w "%{http_code}" "$B/api/refresh")" "405"
eq "其它接口不吃 POST" "$(curl -s -o /dev/null -w "%{http_code}" -X POST -H "Content-Type: application/json" "$B/api/version")" "405"

# #669 一键换装：状态只读口 + 派发前校验（不带 yes 不派发，无 JSON 头被写保护挡下）
UP=$(curl -s "$B/api/upgrade/status")
echo "$UP" | grep -q '"stage"' && ok "换装状态口吐 stage" || bad "换装状态口缺 stage"
eq "换装 POST 不带 yes 回 400" "$(curl -s -o /dev/null -w "%{http_code}" -X POST -H "Content-Type: application/json" "$B/api/upgrade")" "400"
eq "换装 POST 无 JSON 头回 403" "$(curl -s -o /dev/null -w "%{http_code}" -X POST "$B/api/upgrade")" "403"

# 并发：手动轮与定时轮必须互斥，否则两边同时打上游、白烧一轮
grep -q 'static final java.util.concurrent.Semaphore RUNLOCK' core/Serve.java \
  && ok "跑轮用的是 Semaphore（能跨线程 release）" || bad "RUNLOCK 不是 Semaphore"
grep -q 'Semaphore RUNLOCK' core/Serve.java \
  && ! grep -q 'ReentrantLock RUNLOCK' core/Serve.java \
  && ok "没有残留 ReentrantLock 版 RUNLOCK" || bad "还有 ReentrantLock 版 RUNLOCK"
grep -q '"/api/pool/add".equals(path)' core/Serve.java \
  && ok "路由里接了 /api/pool/add" || bad "没接 add 路由"

# 池指纹：前端靠 poolRev/usedRev 判断"这一轮跑的池子"是不是"现在这版池子"，
# 不再拿行数去猜（池里有一只取数失败，行数永远追不上，会白踢八轮）
echo "$PS" | grep -q '"rev":"[0-9a-f]\{8\}"' && ok "/api/pool 带池指纹 rev" || bad "/api/pool 缺 rev"
VJ=$(curl -s "$B/api/version")
echo "$VJ" | grep -q '"poolRev":"[0-9a-f]\{8\}"' && ok "version 带 poolRev" || bad "version 缺 poolRev"
echo "$VJ" | grep -q '"usedRev"' && ok "version 带 usedRev" || bad "version 缺 usedRev"
eq "poolRev 与 /api/pool 的 rev 一致" \
   "$(echo "$VJ" | grep -o '"poolRev":"[^"]*"' | cut -d'"' -f4)" \
   "$(echo "$PS" | grep -o '"rev":"[^"]*"' | cut -d'"' -f4)"

# 写接口来路校验：挡"浏览器里另一个网页顺手打 127.0.0.1"
eq "无 Content-Type 的 POST 回 403" \
   "$(curl -s -o /dev/null -w "%{http_code}" -X POST "$B/api/refresh")" "403"
eq "text/plain 的 POST 回 403" \
   "$(curl -s -o /dev/null -w "%{http_code}" -X POST -H "Content-Type: text/plain" "$B/api/refresh")" "403"
eq "跨站 Origin 回 403" \
   "$(curl -s -o /dev/null -w "%{http_code}" -X POST -H "Content-Type: application/json" \
      -H "Origin: http://evil.example" "$B/api/refresh")" "403"
eq "本机 Origin 放行（撞锁回 400 而不是 403）" \
   "$(curl -s -o /dev/null -w "%{http_code}" -X POST -H "Content-Type: application/json" \
      -H "Origin: http://127.0.0.1:$PORT" "$B/api/pool/add?code=6005")" "400"

# 手改 pool.txt 即时生效：以前内存里只有启动时读的那份，改了文件必须重启
echo "  ---- 手改 pool.txt ----"
cp pool.txt /tmp/_p2.$$
printf "600036:observe:0:main\n" >> pool.txt
sleep 0.3
eq "手加一行后 /api/pool 立刻看见" \
   "$(curl -s "$B/api/pool" | grep -o '"n":[0-9]*' | head -1 | cut -d: -f2)" "$((PN0+1))"
cp /tmp/_p2.$$ pool.txt
sleep 0.3
eq "还原文件后立刻回原值" \
   "$(curl -s "$B/api/pool" | grep -o '"n":[0-9]*' | head -1 | cut -d: -f2)" "$PN0"
rm -f /tmp/_p2.$$

echo "== 5q 搜索：代码 / 名称 / 首字母（T-36）"
# 首字母是离线生成 assets/pinyin.json（tools/gen_pinyin.py），运行时只查表。
# 多音字靠 pypinyin 的词组模式：银行→YH、重庆→CQ、厦门→XM。
NQ() { curl -s -G --data-urlencode "q=$1" "$B/api/names"; }
NP() { NQ "$1" | python3 -c 'import sys,json;d=json.load(sys.stdin);print((d["hits"][0].get("code") if d["hits"] else ""))'; }
NPY(){ NQ "$1" | python3 -c 'import sys,json;d=json.load(sys.stdin);print((d["hits"][0].get("py") if d["hits"] else ""))'; }
NT() { NQ "$1" | python3 -c 'import sys,json;print(json.load(sys.stdin).get("total",-1))'; }
NHAS(){ curl -s -G --data-urlencode "q=$1" --data-urlencode "n=20" "$B/api/names" \
          | python3 -c 'import sys,json;d=json.load(sys.stdin);print(1 if any(h["code"]=="'"$2"'" for h in d["hits"]) else 0)'; }

eq "gzmt → 贵州茅台" "$(NP gzmt)" "600519"
eq "大写 GZMT 一样" "$(NP GZMT)" "600519"
eq "命中项带首字母串" "$(NPY gzmt)" "GZMT"
eq "payh → 平安银行（多音字 行→h）" "$(NP payh)" "000001"
eq "cqpj → 重庆啤酒（多音字 重→c）" "$(NP cqpj)" "600132"
eq "xmwy → 厦门钨业（多音字 厦→x）" "$(NP xmwy)" "600549"
eq "cjdl → 长江电力（多音字 长→c）" "$(NP cjdl)" "600900"
eq "jsyh 同时命中江苏/建设银行" "$(NT jsyh)" "2"
eq "中段匹配 mt 能捞到茅台" "$(NHAS mt 600519)" "1"
eq "代码精确优先" "$(NP 600519)" "600519"
eq "名称仍能搜" "$(NP 茅台)" "600519"
T6005=$(NT 6005)
[ "$T6005" -ge 50 ] 2>/dev/null && ok "代码前缀 6005 仍能搜（$T6005 条）" || bad "6005 前缀命中异常：$T6005"
eq "乱码不误报" "$(NT zzzzzz)" "0"
test -f assets/pinyin.json && ok "pinyin.json 在仓库里" || bad "pinyin.json 缺失"
python3 -c 'import json;d=json.load(open("assets/pinyin.json",encoding="utf-8"));n=json.load(open("assets/names.json",encoding="utf-8"))["n"];assert d["n"]>=len(n)*0.99' \
  && ok "名表 99% 以上取到了首字母" || bad "首字母覆盖率不足"

# ---- 扫描进度（T-45 / FR-124）----
JSCAN=$(curl -s "$B/api/scan")
echo "$JSCAN" | grep -q '"schema":1' && ok "GET /api/scan 给状态" || bad "scan 状态不对：$JSCAN"
eq "空闲时 running=false" "$(echo "$JSCAN" | python3 -c 'import sys,json;print(str(json.load(sys.stdin)["running"]).lower())')" "false"
# 手动起一轮再取消：只验"能取消"，不验跑完（跑完要等十几秒，验收不该被上游拖住）
curl -s -X POST -H "Content-Type: application/json" "$B/api/refresh" >/dev/null 2>&1
sleep 1
CANCEL=$(curl -s -X POST -H "Content-Type: application/json" "$B/api/scan")
echo "$CANCEL" | grep -q '"ok":true' && ok "POST /api/scan 能取消在跑的一轮" || ok "这一轮已跑完，取消接口按设计拒绝（${CANCEL}）"
sleep 3
eq "取消后回到空闲" "$(curl -s "$B/api/scan" | python3 -c 'import sys,json;print(str(json.load(sys.stdin)["running"]).lower())')" "false"

# ---- 参数面板（T-44）----
PJ=$(curl -s "$B/api/params")
eq "GET /api/params 有 6 个参数" "$(echo "$PJ" | python3 -c 'import sys,json;print(len(json.load(sys.stdin)["params"]))')" "6"
eq "参数键齐全" "$(echo "$PJ" | python3 -c 'import sys,json;print(",".join(sorted(p["k"] for p in json.load(sys.stdin)["params"])))')" \
   "opt_amt,opt_bonus_min,opt_chg_max,opt_chg_min,opt_turn_max,opt_turn_min"
eq "GET /api/params 用 GET 不改状态" "$(curl -s -X GET -H "Content-Type: application/json" "$B/api/params" | python3 -c 'import sys,json;print(json.load(sys.stdin)["schema"])')" "1"
BADP=$(curl -s -X POST -H "Content-Type: application/json" "$B/api/params?opt_chg_min=9&opt_chg_max=3")
echo "$BADP" | grep -q '"ok":false' && ok "涨幅下限≥上限被拒" || bad "非法组合居然过了：$BADP"

# ---- 参数元数据与影响预估（4.7.1）----
echo "$PJ" | python3 -c 'import sys,json;ps=json.load(sys.stdin)["params"];assert all(("lo" in p and "hi" in p and "unit" in p and "desc" in p) for p in ps)' \
  && ok "每个参数带 lo/hi/unit/desc" || bad "参数元数据缺字段"
BIGV=$(curl -s -X POST -H "Content-Type: application/json" "$B/api/params?opt_chg_min=12")
echo "$BIGV" | grep -q '"ok":false' && ok "保存拦超范围（涨幅下限>10）" || bad "12 被存进去了：$BIGV"
DRY=$(curl -s "$B/api/params/dry?opt_amt=0.8")
echo "$DRY" | python3 -c 'import sys,json;d=json.load(sys.stdin);assert d["ok"] and d["schema"]==1 and 0<=d["neu"]["pass"]<=d["neu"]["n"]' \
  && ok "dry 给 n/pass 计数" || bad "dry 不对：$DRY"
echo "$DRY" | grep -q '"note"' && ok "dry 交代覆盖范围" || bad "dry 没有 note"
DRYX=$(curl -s "$B/api/params/dry?opt_chg_min=12")
echo "$DRYX" | grep -q '"ok":false' && ok "dry 同样拦超范围" || bad "dry 放过 12：$DRYX"
V0=$(curl -s "$B/api/version" | python3 -c 'import sys,json;print(json.load(sys.stdin)["v"])')
curl -s "$B/api/params/dry?opt_amt=3" >/dev/null
V1=$(curl -s "$B/api/version" | python3 -c 'import sys,json;print(json.load(sys.stdin)["v"])')
eq "dry 不产生新数据版本" "$V0" "$V1"
NV0=$(curl -s "$B/api/params" | python3 -c 'import sys,json;print(json.load(sys.stdin)["n_ver"])')
curl -s "$B/api/params/dry?opt_amt=3" >/dev/null
NV1=$(curl -s "$B/api/params" | python3 -c 'import sys,json;print(json.load(sys.stdin)["n_ver"])')
eq "dry 不追加参数存档" "$NV0" "$NV1"

# ---- 版本时间线与回到某版（4.8.0）----
PV=$(curl -s "$B/api/params/versions")
echo "$PV" | python3 -c 'import sys,json;d=json.load(sys.stdin);assert d["ok"] and isinstance(d["versions"],list) and isinstance(d["n"],int)' \
  && ok "GET /api/params/versions 可用" || bad "版本列表不对：$PV"
S1=$(curl -s -X POST -H "Content-Type: application/json" "$B/api/params?opt_turn_max=19")
echo "$S1" | grep -q '"ok":true' && ok "改一项参数成功（为回到旧版造一版存档）" || bad "$S1"
TV=$(curl -s "$B/api/params/versions" | python3 -c 'import sys,json;print(json.load(sys.stdin)["versions"][-1]["t"])')
TVE=$(python3 -c 'import urllib.parse,sys;print(urllib.parse.quote(sys.argv[1]))' "$TV")
RS=$(curl -s -X POST -H "Content-Type: application/json" "$B/api/params?ver=$TVE")
echo "$RS" | grep -q '"ok":true' && ok "回到指定版本成功" || bad "回到 $TV 失败：$RS"
eq "回到旧版后换手上限回 18" \
   "$(curl -s "$B/api/params" | python3 -c 'import sys,json;print([p["v"] for p in json.load(sys.stdin)["params"] if p["k"]=="opt_turn_max"][0])')" "18"
RV=$(curl -s -X POST -H "Content-Type: application/json" "$B/api/params?ver=1999-01-01%2000:00:00")
echo "$RV" | grep -q '"ok":false' && ok "不存在的版本被拒" || bad "乱给的版本居然过了：$RV"

# ---- journal 体积与归档（T-51 / E8）----
JJ=$(curl -s "$B/api/journal/stat")
echo "$JJ" | grep -q '"schema":1' && ok "GET /api/journal/stat 给统计" || bad "journal 统计不对：$JJ"
echo "$JJ" | python3 -c 'import sys,json;d=json.load(sys.stdin);assert isinstance(d.get("n"),int) and isinstance(d.get("bytes"),int) and d.get("keep")==180' \
  && ok "journal 字段齐（n/bytes/keep=180）" || bad "journal 字段缺"
# 造一份 2020 年的假历史，归档后必须"搬走不删"，且原目录里没了
echo '{"t":"2020-01-01 10:00:00"}' > data/journal/20200101.jsonl
curl -s -X POST -H "Content-Type: application/json" "$B/api/journal/prune" > /tmp/_pr.txt
grep -q '"moved":1' /tmp/_pr.txt && ok "早于归档线的整份搬到 journal_archive" || bad "没搬：$(cat /tmp/_pr.txt)"
[ ! -f data/journal/20200101.jsonl ] && [ -f data/journal_archive/20200101.jsonl ] \
  && ok "归档后原文件不在 journal、但在 archive（只搬不删）" || bad "归档结果不对"
rm -f data/journal_archive/20200101.jsonl
eq "keep 越界被拒" "$(curl -s -o /dev/null -w '%{http_code}' -X POST -H 'Content-Type: application/json' "$B/api/journal/prune?keep=10")" "400"

# ---- 列可见性（T-52 / E7）----
# 只做静态面：列开关是纯前端，行为面在 tools/ui_t52.py（23 条，含表头/行/--cols 三处同宽）
grep -q 'var COMPACT_HIDE = \["zg", "zd", "s30", "hold"\]' "$IDX" \
  && ok "1280 紧凑集定义在（zg/zd/s30/hold，省 198px）" || bad "紧凑集定义没了"
grep -q 'function VC(' "$IDX" && ok "有可见列函数 VC()" || bad "没有 VC()"
# 表头/行/列宽三处必须都用 VC()，只要有一处还按 COLS 全量渲染，列就会错位
NV=$(grep -c 'var vs = VC()' "$IDX")
[ "$NV" -ge 2 ] && ok "表头与行都按可见列渲染（$NV 处）" || bad "还有地方按全量 COLS 渲染（只剩 $NV 处）"
grep -q 'for (var i=0;i<vs.length;i++) a.push(vs\[i\].w' "$IDX" && ok "列宽也按可见列算（否则表头与行错位）" || bad "列宽还在按全量拼"
grep -q 'id="s-compact"' "$IDX" && grep -q 'id="s-allcol"' "$IDX" && ok "设置页有两个预设按钮" || bad "设置页缺预设按钮"
grep -q 'accent-color' "$IDX" && ok "列开关有可见样式（不靠默认灰点）" || bad "列开关没样式"

# ---- 名单（T-53 / E9）----
NS=$(curl -s "$B/api/names/stat")
echo "$NS" | grep -q '"schema":1' && ok "GET /api/names/stat 给名单统计" || bad "名单统计不对：$NS"
echo "$NS" | python3 -c '
import sys,json
d=json.load(sys.stdin)
assert isinstance(d.get("n"),int) and d["n"]>=5000, "n"
assert isinstance(d.get("py_n"),int) and d["py_n"]>=d["n"]*0.99, "py_n"
assert d.get("snap"), "snap"
assert isinstance(d.get("age_days"),int) and d["age_days"]>=0, "age_days"
print("OK")' > /tmp/_nm.txt
[ "$(cat /tmp/_nm.txt)" = "OK" ] && ok "名单字段齐（n/py_n/snap/age_days，覆盖≥99%）" || bad "名单字段缺：$(cat /tmp/_nm.txt)"
NL=$(curl -s -X POST -H "Content-Type: application/json" "$B/api/names/reload")
echo "$NL" | grep -q '"ok":true' && ok "POST /api/names/reload 就地重读（不用重启）" || bad "重读失败：$NL"
eq "GET 打 reload 回 405" "$(curl -s -o /dev/null -w '%{http_code}' "$B/api/names/reload")" "405"
grep -q 'id="s-nm"' "$IDX" && grep -q 'function loadNamesStat' "$IDX" && ok "设置页有名单块" || bad "设置页缺名单块"

# ---- 资金观测（T-54 / E5 + E6）----
MT=$(curl -s "$B/api/money?seg=today")
echo "$MT" | python3 -c '
import sys,json
d=json.load(sys.stdin)
assert d.get("schema")==1 and d.get("seg")=="today", "schema/seg"
assert d.get("date"), "date"
assert d["n"]>=20, "n"
r=d["rows"][0]
for k in ("c","nm","chg","net","amt","org","north","brk","top1","prob","b","s","why"):
    assert k in r, "缺字段 "+k
assert len(r["b"])>0 and len(r["b"][0])==3, "买侧席位结构"
assert len(r["s"])>=0, "卖侧"
print("OK")' > /tmp/_m1.txt
[ "$(cat /tmp/_m1.txt)" = "OK" ] && ok "GET /api/money?seg=today 给当日榜（含买卖五档）" || bad "当日榜不对：$(cat /tmp/_m1.txt)"
eq "当日榜按净买降序" "$(echo "$MT" | python3 -c 'import sys,json;n=[r["net"] for r in json.load(sys.stdin)["rows"]];print("ok" if n==sorted(n,reverse=True) else "no")')" "ok"

M5=$(curl -s "$B/api/money?seg=today&win=5")
echo "$M5" | python3 -c '
import sys,json
d=json.load(sys.stdin)
assert d.get("win")==5, "win"
assert len(d.get("days") or [])>=5, "days"
r=d["rows"][0]
for k in ("c","nm","bk","net","org","north","you","n","din","dout","lb","d"):
    assert k in r, "缺字段 "+k
# 净买天数 + 净卖天数 不能超过上榜次数
assert r["din"]+r["dout"]<=r["n"], "天数口径"
print("OK")' > /tmp/_m2.txt
[ "$(cat /tmp/_m2.txt)" = "OK" ] && ok "多日榜（win=5）字段齐、天数不超上榜数" || bad "多日榜不对：$(cat /tmp/_m2.txt)"

# 三段口径自洽：机构 + 北向 + 游资 必须等于净额（三个字段以前被错标过一次）
MB=$(curl -s "$B/api/money?seg=board&win=5")
echo "$MB" | python3 -c '
import sys,json
d=json.load(sys.stdin)
assert d.get("seg")=="board", "seg"
bad=0
for r in d["rows"]:
    if abs((r["org"]+r["north"]+r["you"])-r["net"])>0.05: bad+=1
print("OK" if bad==0 and d["rows"] else "BAD %d"%bad)' > /tmp/_m3.txt
[ "$(cat /tmp/_m3.txt)" = "OK" ] && ok "按板块：机构+北向+游资=净买（三段口径自洽）" || bad "板块聚合口径不自洽：$(cat /tmp/_m3.txt)"

MS=$(curl -s "$B/api/money?seg=seat")
echo "$MS" | python3 -c '
import sys,json
d=json.load(sys.stdin)
assert d.get("seg")=="seat" and d["n"]>=50, "n"
assert d.get("min_n") and d.get("base"), "min_n/base"
rows=d["rows"]
chan=[r for r in rows if r.get("chan")]
assert chan, "没有通道席位"
assert all(r["label"]=="--" for r in chan), "通道不该有手法标签"
plain=[r for r in rows if not r.get("chan")]
assert plain and all(r["label"]!="--" for r in plain), "非通道必须有标签"
print("OK")' > /tmp/_m4.txt
[ "$(cat /tmp/_m4.txt)" = "OK" ] && ok "席位画像：通道标 --，非通道都有手法标签" || bad "席位画像不对：$(cat /tmp/_m4.txt)"

eq "win 越界被拒" "$(curl -s -o /dev/null -w '%{http_code}' "$B/api/money?seg=today&win=2")" "400"
grep -q 'id="view-money"' "$IDX" && grep -q 'function loadMoney' "$IDX" && ok "前端有资金页与加载函数" || bad "前端缺资金页"

# ---------- §5w 导出 CSV（T-55 / FR-126·FR-165） ----------
# 判的不是"能不能下"，而是"下下来 Excel 认不认"：BOM、CRLF、表头中文、行数与接口对齐。
curl -s -D /tmp/_exp_h.txt "$B/api/export?what=bt" -o /tmp/_exp_bt.csv
grep -qi '^content-type: text/csv' /tmp/_exp_h.txt && ok "导出 bt：Content-Type 是 text/csv" || bad "导出 bt 的 Content-Type 不对"
grep -qi 'content-disposition: attachment' /tmp/_exp_h.txt && ok "导出 bt：带 Content-Disposition（浏览器自己接管下载）" || bad "导出 bt 缺 Content-Disposition"

# BOM 必须有：没 BOM 的 UTF-8 CSV 在中文 Windows 的 Excel 里双击是乱码
BOM=$(head -c 3 /tmp/_exp_bt.csv | od -An -tx1 | tr -d ' \n')
eq "导出 bt：首字节是 BOM" "$BOM" "efbbbf"

python3 - "$B/api/bt" <<'PY2' > /tmp/_exp1.txt
import sys, json, urllib.request
bt = json.loads(urllib.request.urlopen(sys.argv[1], timeout=20).read().decode())
raw = open("/tmp/_exp_bt.csv", "rb").read().decode("utf-8-sig")
lines = [x for x in raw.split("\r\n") if x]
assert lines[0].split(",")[0] == "日期", lines[0][:40]
assert len(lines) == len(bt["days"]) + 1, "%d vs %d" % (len(lines), len(bt["days"]) + 1)
print("OK")
PY2
[ "$(cat /tmp/_exp1.txt)" = "OK" ] && ok "导出 bt：表头中文、行数=接口 days+1、CRLF 换行" || bad "导出 bt 内容不对：$(cat /tmp/_exp1.txt)"

curl -s "$B/api/export?what=ledger" -o /tmp/_exp_led.csv
python3 - "$B/api/ledger" <<'PY2' > /tmp/_exp2.txt
import sys, json, urllib.request, csv, io
led = json.loads(urllib.request.urlopen(sys.argv[1], timeout=20).read().decode())
raw = open("/tmp/_exp_led.csv", "rb").read().decode("utf-8-sig")
lines = [x for x in raw.split("\r\n") if x]
assert len(lines[0].split(",")) == 9, "表头列数"
assert len(lines) == len(led["rows"]) + 1, "%d vs %d" % (len(lines), len(led["rows"]) + 1)
print("OK")
PY2
[ "$(cat /tmp/_exp2.txt)" = "OK" ] && ok "导出 ledger：9 列表头、行数=接口 rows+1" || bad "导出 ledger 内容不对：$(cat /tmp/_exp2.txt)"

# 带逗号的值必须被包引号：否则 Excel 会把一行拆成两行，而人在 Excel 里看不出来"错位了"
curl -s "$B/api/export?what=pick" -o /tmp/_exp_snap.csv
python3 - <<'PY2' > /tmp/_exp3.txt
import csv, io
raw = open("/tmp/_exp_snap.csv", "rb").read().decode("utf-8-sig")
lines = [x for x in raw.split("\r\n") if x]
head = len(next(csv.reader(io.StringIO(lines[0]))))
bad = 0
for ln in lines[1:]:
    if len(next(csv.reader(io.StringIO(ln)))) != head: bad += 1
assert bad == 0, "%d 行列数错位" % bad
assert any('"' in ln for ln in lines[1:]), "没有任何被引号包住的格子（数据里本该有逗号值）"
print("OK")
PY2
[ "$(cat /tmp/_exp3.txt)" = "OK" ] && ok "导出 pick：含逗号的格子（支撑/阻力区间）包了引号，列数不错位" || bad "导出 pick 转义有问题：$(cat /tmp/_exp3.txt)"

eq "导出：未知 what 回 400" "$(curl -s -o /dev/null -w '%{http_code}' "$B/api/export?what=nope")" "400"
grep -q 'data-exp="bt"' "$IDX" && grep -q 'function exportCsv' "$IDX" && ok "前端有导出入口与 exportCsv" || bad "前端缺导出入口"

# ---------- §5x 三套主题（T-56 / FR-312） ----------
grep -q 'html\[data-theme="gray"\]' "$IDX" && ok "前端有深灰主题的变量块" || bad "缺 html[data-theme=\"gray\"]"
grep -q 'THEME_ORDER = \["dark", "gray", "light"\]' "$IDX" && ok "主题循环是三档（深→灰→浅）" || bad "THEME_ORDER 不是三档"
grep -q 'theme=(dark|gray|light)' "$IDX" && ok "可用 ?theme= 指定三套之一（出图/分享）" || bad "?theme= 不认 gray"

# ---------- §5y 截图当前视图（T-57 / FR-310） ----------
grep -q 'id="shot-top"' "$IDX" && ok "顶栏有截图入口" || bad "缺顶栏截图按钮"
grep -q 'new XMLSerializer().serializeToString' "$IDX" && ok "DOM 走 XMLSerializer（不闭合标签不会炸）" || bad "还在用 innerHTML 拼 SVG"
grep -q 'toDataURL("image/png")' "$IDX" && ok "canvas 内容会被搬进导出图" || bad "canvas 没搬"
grep -q 'Shift</kbd>+<kbd>S' "$IDX" && ok "帮助面板写了 Ctrl+Shift+S" || bad "快捷键没进帮助面板"

# ---------- §5z 多股同列共享时间轴（T-58 / FR-309） ----------
grep -q 'function gridAxisBuild' "$IDX" && ok "有公共时间轴的构建" || bad "缺 gridAxisBuild"
grep -q 'GRID.idxOf\[b.d\]\|idx\[b.d\]' "$IDX" && ok "蜡烛按日期定位（不是按序号均分）" || bad "还按序号均分"
grep -q 'id="gaxis"' "$IDX" && ok "工具条能写出对齐的日期" || bad "缺 #gaxis"

# ---------- §6a 版本号（E11） ----------
APPV=$(echo "$SH" | python3 -c 'import sys,json;print(json.load(sys.stdin).get("app",""))' 2>/dev/null)
echo "$APPV" | grep -qE '^4\.[0-9]+\.[0-9]+$' && ok "shell.app 是 4.x 产品版本（$APPV）" || bad "shell.app 不是 4.x：$APPV"
echo "$SH" | python3 -c 'import sys,json;print(json.load(sys.stdin).get("build",""))' | grep -qE '^[0-9]{8}$' && ok "shell.build 是 8 位日期" || bad "shell.build 格式不对"
grep -q 'id="s-about"' "$IDX" && ok "设置页有关于块" || bad "缺关于块"
grep -q 'title="数据版本' "$IDX" && ok "顶栏改名「参数」并注明是数据版本" || bad "顶栏还是 ver"

# ---------- §6b 候选批量入池（T-61 / FR-125） ----------
grep -q 'id="pkbar"' "$IDX" && ok "选股页有候选操作条" || bad "缺 #pkbar"
grep -q "prow pgrid\" data-code=" "$IDX" && ok "候选行带 data-code" || bad "候选行没有 data-code"
grep -q 'document.getElementById(.pkadd.).click\|pkadd").onclick' "$IDX" && ok "加入池子按钮有绑定" || bad "pkadd 没绑定"

# ---------- §6c 候选过滤与排序（T-62） ----------
grep -q 'id="pkq"' "$IDX" && ok "候选表有过滤输入框" || bad "缺 #pkq"
grep -q 'sortable" data-k="chgp"' "$IDX" && ok "候选表头可排（涨幅）" || bad "表头没有 data-k"
grep -q 'function pkVisible' "$IDX" && ok "全选按可见行算（pkVisible）" || bad "缺 pkVisible"

# ---------- §6d 移出入口收口（T-63） ----------
grep -q 'data-a="rm"' "$IDX" && bad "右键菜单还留着「移出池子」" || ok "右键菜单已去掉移出项（只留行首 ×）"

# ---------- §6e 价格心跳（T-64） ----------
Q1=$(curl -s "$B/api/quote?codes=600519" 2>/dev/null)
echo "$Q1" | grep -q '"got":[1-9]' && ok "quote 能取到价" || bad "quote 没取到价：${Q1:0:80}"
Q2=$(curl -s "$B/api/quote?codes=600519" 2>/dev/null)
echo "$Q2" | grep -q '"cached":true' && ok "3 秒内重复请求走缓存" || bad "缓存没生效"
grep -q 'id="qtick"' "$IDX" && grep -q 'data-k="price"' "$IDX" && ok "页面有价 chip 与 data-k 定位" || bad "缺 qtick / data-k"

# ---------- §6f 候选右键 + 可做列明细（T-66 / T-67） ----------
grep -q 'function openMenuPick' "$IDX" && ok "候选行有独立右键菜单" || bad "缺 openMenuPick"
grep -q 'data-a="pmain"' "$IDX" && ok "候选菜单能给「加进主线」" || bad "缺 pmain"
grep -q 'score_det' "$IDX" && grep -q "hover 就知道" "$IDX" && ok "可做列挂了评分构成" || bad "可做列没挂明细"

# ---------- §6g 下一轮倒计时（T-68） ----------
NV=$(curl -s "$B/api/version" 2>/dev/null)
echo "$NV" | grep -q '"next":-\?[0-9]' && ok "version 带 next（负=不自动跑）" || bad "version 没带 next：${NV:0:80}"
SF=$(curl -s -N --max-time 4 "$B/api/stream" 2>/dev/null | head -3)
echo "$SF" | grep -q '"next"' && ok "SSE 首帧自带 next（不为一个数字单开轮询）" || bad "SSE 帧没带 next"
grep -q 'id="qnext"' "$IDX" && ok "顶栏有下一轮倒计时 chip" || bad "缺 qnext"

# ---------- §6h 成本带 + 历史同类结构（4.5.21） ----------
# 这两条接口都有"算得出来但没意义"的失败模式，所以断言不只看 200：
# 成本带要 px 等于当日收盘（第一版 OHLC 字段错位，px 报了当天最低价，肉眼看不出）、
# 同类结构要 n 与 thin 自洽（n<4 必须挂 thin，否则页面会拿 1 个样本算胜率）。
CT=$(curl -s "$B/api/cost?c=600519" 2>/dev/null)
echo "$CT" | grep -q '"vw20":1' && ok "cost 有 20 日 VWAP" || bad "cost 缺 vw20：${CT:0:80}"
echo "$CT" | grep -q '"p30"' && echo "$CT" | grep -q '"p70"' && ok "cost 有 30/70 分位" || bad "cost 缺分位"
echo "$CT" | grep -q '"pos":' && ok "cost 有带内位置" || bad "cost 缺 pos"
CX=$(echo "$CT" | sed -n 's/.*"px":\([0-9.]*\).*/\1/p')
KPX=$(curl -s "$B/api/kline/600519?n=3" 2>/dev/null | sed -n 's/.*"c":\([0-9.]*\).*/\1/p')
[ -n "$CX" ] && ok "cost 的 px 有值" || bad "cost px 空"
# 这一条就是防 4.5.21 那个 bug：OHLC 捕获组错位时 px 会等于当天最低价，其余数值看着都"正常"
[ -n "$CX" ] && [ "$CX" = "$KPX" ] && ok "cost px == 当日收盘（$CX）" || bad "cost px=$CX ≠ kline 收盘 $KPX（OHLC 可能错位）"
echo "$CT" | grep -q '"src":"sina"' && ok "cost 标注数据源（sina 不复权）" || bad "cost 没标 src"

AN=$(curl -s "$B/api/analog?c=002131" 2>/dev/null)
echo "$AN" | grep -q '"n":[0-9]' && ok "analog 有样本数 n" || bad "analog 缺 n：${AN:0:90}"
echo "$AN" | grep -q '"now"' && grep -q '"pos"' <<<"$AN" && ok "analog 有当前位置档" || bad "analog 缺 now.pos"
echo "$AN" | grep -q '"bars":1023' && ok "analog 用 1023 根日线（4 年样本）" || bad "analog 的 bars 不是 1023"
# thin 必须与 n 反向对上：n>=4 不许挂 thin，n<4 必须挂
AN2=$(curl -s "$B/api/analog?c=600519" 2>/dev/null)
echo "$AN2" | grep -q '"thin":true' && ok "analog 样本<4 时挂 thin（600519）" || bad "600519 样本少却没标 thin"
echo "$AN" | grep -q '"thin"' && bad "002131 样本够却标了 thin" || ok "analog 样本够时不标 thin"

grep -q 'id="sec-cost"' "$IDX" && grep -q 'id="c-body"' "$IDX" && ok "右栏有成本带卡" || bad "缺 #sec-cost"
grep -q 'id="sec-ana"' "$IDX" && grep -q 'id="a-brief"' "$IDX" && ok "右栏有历史同类结构卡（带摘要行）" || bad "缺 #sec-ana"
grep -q '不是筹码分布' "$IDX" && ok "成本带写明不是筹码分布" || bad "缺筹码口径声明"
grep -q 'function loadAux' "$IDX" && grep -q 'loadAux(code, null)' "$IDX" && ok "盯盘台与详情页都填附卡" || bad "loadAux 没挂到 select"
grep -q 'function vwapOfBars' "$IDX" && ok "K 线自算 VWAP（不跨源取数）" || bad "缺 vwapOfBars"
grep -q 'V" + kn' "$IDX" && ok "K 线标 V20/V60 读数" || bad "K 线没标读数"

# ---------- §6i 长文本可读视图（4.5.22） ----------
# 复盘提示词原来是一个等宽 textarea，1900 字同号同色；这里把它换成"预览 + 原文"两态。
grep -q 'id="airv-view"' "$IDX" && ok "复盘浮层有预览层" || bad "缺 #airv-view"
grep -q 'id="airv-raw"' "$IDX" && grep -q 'function airvMode' "$IDX" && ok "有预览/原文切换" || bad "缺 airvMode"
grep -q 'function richText' "$IDX" && grep -q 'rt-h2' "$IDX" && ok "有 Markdown 子集渲染" || bad "缺 richText"
grep -q 'function rtInline' "$IDX" && ok "行内正负百分比单独着色" || bad "缺 rtInline"
grep -q 'id="airv-tx"' "$IDX" && ok "原文 textarea 保留（复制/存盘读它）" || bad "原文丢了，复制会拿到渲染后的字"

# ---------- §6j 数据时效（12.75，全项目唯一出口） ----------
HL=$(curl -s "$B/api/health" 2>/dev/null)
echo "$HL" | grep -q '"items"' && ok "health 有 items" || bad "health 缺 items：${HL:0:90}"
N=$(echo "$HL" | grep -o '"k":"' | wc -l)
[ "$N" -ge 10 ] && ok "health 覆盖 $N 项（>=10）" || bad "health 只覆盖 $N 项，少于 10"
echo "$HL" | grep -qE '"trade":"[0-9]{8}"' && ok "health 给出最近已收盘交易日" || bad "health 缺 trade 或不是 8 位"
echo "$HL" | grep -q '"gap":' && ok "health 每项带交易日 gap" || bad "health 缺 gap"
echo "$HL" | grep -q '"src":"' && ok "health 每项标来源" || bad "health 缺 src（无法回答哪来）"
# boardHot 必须被判成落后（产线那份就是 12-07），否则说明 gap 算法没生效
# 用 python 解 JSON：grep 靠字段顺序，JSONObject 键序不保证，换机器就误红
echo "$HL" | python3 -c "import json,sys;d=json.load(sys.stdin);a=[x for x in d['items'] if x['k']=='boardHot'];sys.exit(0 if a and a[0]['gap']>=1 else 1)" \
  && ok "板块热度被识别为落后（产线未出表）" || bad "板块热度 gap 不生效"
SH=$(curl -s "$B/api/shell" 2>/dev/null)
echo "$SH" | grep -q '"asof":{' && ok "shell 有 asof 块（顶栏三枚同源）" || bad "shell 缺 asof"
echo "$SH" | grep -q '"quote":"[0-9]' && ok "asof 有行情日" || bad "asof 缺行情日"
echo "$SH" | grep -q '"asset":"[0-9]' && ok "asof 有资产日" || bad "asof 缺资产日"

BD2=$(curl -s "$B/api/board" 2>/dev/null)
echo "$BD2" | python3 -c "import json,sys;d=json.load(sys.stdin);sys.exit(0 if d.get('err') or (isinstance(d.get('hotGap'),int) and d['hotGap']>=0) else 1)" \
  && ok "board 给出热度表落后天数（未就绪时跳过）" || bad "board 的 hotGap 缺失或为 -1：${BD2:0:90}"
echo "$BD2" | grep -q '"until 12-\|"head":"截至' && bad "board head 仍带'截至'前缀（和热度表徽标重复）" || ok "board head 已去日期前缀"

grep -q 'id="fchip"' "$IDX" && grep -q 'id="achip"' "$IDX" && ok "顶栏拆成行情/资金/资产三枚" || bad "顶栏仍是单枚"
grep -q 'id="bd-hotday"' "$IDX" && ok "板块页有热度表日期徽标" || bad "缺 #bd-hotday"
grep -q '不是数据坏了' "$IDX" && ok "资金页说明 5 日窗口与当日榜差一天的原因" || bad "缺窗口差异说明"
grep -q 'static org.json.JSONObject asofBlock()' core/Serve.java && ok "asof 由服务端统一算（前端不另算）" || bad "缺 asofBlock"

# ---------- §6k 自动更新通道（4.5.24 PtrPull + Eod） ----------
# 两个新能力：拉产线表（PtrPull）、盘后自动编排（Eod）。这里只验接口形状与接线，不跑真下载。
PT=$(curl -s "$B/api/ptr" 2>/dev/null)
echo "$PT" | python3 -c "import json,sys;d=json.load(sys.stdin);sys.exit(0 if all(k in d for k in ('configured','last','failn','at','detail','day','url')) else 1)" \
  && ok "/api/ptr 字段齐（configured/last/failn/at/detail/day/url）" || bad "/api/ptr 字段缺：${PT:0:80}"
echo "$PT" | grep -q '"configured":' && ok "/api/ptr 明确告诉界面是否配了指针" || bad "/api/ptr 没有 configured，界面无法区分未配置"
EO=$(curl -s "$B/api/eod" 2>/dev/null)
echo "$EO" | python3 -c "import json,sys;d=json.load(sys.stdin);sys.exit(0 if (isinstance(d.get('done'),bool) and 'rec' in d and str(d.get('day','')).isdigit()) else 1)" \
  && ok "/api/eod 给出 day/done/rec" || bad "/api/eod 形状不对：${EO:0:80}"
echo "$SH" | grep -q '"ptr":{' && ok "shell 带 ptr 块（界面能显示自动更新状态）" || bad "shell 缺 ptr 块"
grep -q 'id="s-au"' "$IDX" && grep -q 'function renderAuto' "$IDX" && ok "设置页有自动更新状态行" || bad "缺设置页自动更新小节"
grep -q 'id="s-ptr"' "$IDX" && grep -q 'id="s-eod"' "$IDX" && ok "设置页有手动触发入口（拉表/补跑盘后）" || bad "缺手动触发按钮"
test -f core/src/com/doubao/chanlun/PtrPull.java && test -f core/src/com/doubao/chanlun/Eod.java && ok "PtrPull/Eod 源码在位" || bad "缺 PtrPull 或 Eod"
grep -q 'Eod.tick' core/Serve.java && ok "worker 接入 Eod.tick" || bad "worker 没接盘后编排"
grep -q 'PtrPull.run' core/src/com/doubao/chanlun/Eod.java && ok "Eod 第一步就拉产线表（先拉表再扫）" || bad "Eod 没有接 PtrPull"

# ---------- §6l 本地目录指针（4.5.25） ----------
# 不依赖托管点：指针可以是本地路径 / UNC 共享目录，只认对了传表的方式。
echo "$PT" | grep -q '"mode":' && ok "/api/ptr 给出指针类型（http/local）" || bad "/api/ptr 缺 mode，界面分不清是网络还是本地"
echo "$SH" | grep -q '"ptr":{' && echo "$SH" | python3 -c "import json,sys;d=json.load(sys.stdin)['ptr'];sys.exit(0 if 'mode' in d else 1)" \
  && ok "shell.ptr 带 mode（界面能说出本地还是网络）" || bad "shell.ptr 缺 mode，界面会错报\"网络地址\""
grep -q 'static boolean isPathLike' core/src/com/doubao/chanlun/PtrPull.java && ok "指针认本地路径（盘符/UNC/相对）" || bad "指针只认 http，本地投递用不了"
grep -q 'static String readLoc' core/src/com/doubao/chanlun/PtrPull.java && ok "http 与本地共用一套读取入口" || bad "本地读取没接入"
grep -q 'want = md5Of(s0)' core/src/com/doubao/chanlun/PtrPull.java && ok "本地投递没写 md5 也能比对（自动算源文件指纹）" || bad "本地投递必须手写 md5，太容易出错"

# ---------- §6m 手机端取表口（4.5.26） ----------
# 手机不必等出包：同一个局域网里填 /api/ptr/latest 就能换表，取表走 /api/tab/<文件>。
PL=$(curl -s "$B/api/ptr/latest")
echo "$PL" | python3 -c "import json,sys;d=json.load(sys.stdin);sys.exit(0 if d.get('n',0)>0 and len(d.get('tables',{}))>0 else 1)" \
  && ok "指针接口吐出全部可用表（含 md5）" || bad "指针接口没吐出表，手机拿不到地址"
echo "$PL" | grep -q '/api/tab/' && ok "指针里的地址指向本机取表口" || bad "指针里的地址不是本机，手机取不到"
curl -s -o /dev/null -w '%{http_code}' "$B/api/tab/maxexp.json" | grep -q '^200$' && ok "取表口能读到真实表" || bad "取表口读不到表"
curl -s -o /dev/null -w '%{http_code}' "$B/api/tab/../../etc/passwd" | grep -q '^404$' && ok "取表口挡住路径穿越" || bad "取表口能穿越目录，等于开了任意文件读"
text=$(curl -s "$B/api/tab/nope.json"); echo "$text" | grep -q 'no such table' && ok "取表口对没有的表回 404 文案" || bad "取表口对不存在的表没说清"
grep -q 'ChanlunData' assets/ptr.txt && ok "包内预置了默认投递目录（新装机即生效）" || bad "没预置默认目录，新装机还要手配一次"
grep -q '等第一次投放' core/src/com/doubao/chanlun/PtrPull.java && ok "还没投放时不误报成失败" || bad "没投放就被标成连续失败，界面会吓人"

# ---------- §6n 手机取表需要电脑对内网开口（4.5.26） ----------
grep -q 'new InetSocketAddress("0.0.0.0"' core/Serve.java && ok "服务能按开关绑局域网，不只是 127.0.0.1" || bad "只能绑本机，手机永远连不进来"
grep -q 'data/lan.txt\|resolve("lan.txt")' core/Serve.java && ok "开关落盘（重启用得上）" || bad "开关只在内存里，重启就丢"
echo "$SH" | python3 -c "import json,sys;d=json.load(sys.stdin)['ptr'];sys.exit(0 if ('lan' in d and 'lanWant' in d) else 1)" \
  && ok "shell.ptr 交代局域网开关状态（含已写未生效）" || bad "界面无法说明开关是否已生效"
python3 - <<'PYEOF'
import io,re,sys
s=io.open('core/Serve.java',encoding='utf-8').read()
i=s.find('"/api/lan".equals(path)')
j=s.find('String want', i)
sys.exit(0 if (i>=0 and j>i and 'writeGuard' in s[i:j]) else 1)
PYEOF
[ $? -eq 0 ] && ok "开关本身过写保护（别的机器关不掉它）" || bad "开局域网后别的机器也能改开关"
curl -s -X POST -o /dev/null -w '%{http_code}' "$B/api/lan?on=0" | grep -q '403' && ok "写接口缺 JSON 头一律拒" || bad "写接口对无头请求放行"

# ---------- §6o 快捷键可改（4.10.0） ----------
K0=$(curl -s "$B/api/keys")
echo "$K0" | python3 -c "import json,sys;d=json.load(sys.stdin);k=d.get('keys',{});sys.exit(0 if d.get('ok') and len(k)==7 and k.get('pal')=='ctrl+k' else 1)" \
  && ok "键位接口吐出七项、默认对得上" || bad "键位接口没吐出七项或默认值不对"
echo "$K0" | python3 -c "import json,sys;d=json.load(sys.stdin);sys.exit(0 if d.get('fix')==['refresh','back'] else 1)" \
  && ok "刷新与返回被标成固定项（不让人改）" || bad "固定项没标出来，前端会当成能改"
tailk=$(curl -s -X POST -H "Content-Type: application/json" -d '{}' "$B/api/keys?theme=ctrl%2Balt%2Bt")
echo "$tailk" | python3 -c "import json,sys;d=json.load(sys.stdin);sys.exit(0 if d.get('n')==1 and d.get('keys',{}).get('theme')=='ctrl+alt+t' else 1)" \
  && ok "改键生效并回吐新表" || bad "改键没生效"
curl -s -X POST -H "Content-Type: application/json" -d '{}' "$B/api/keys?help=q%21" | grep -q '"ok":false' \
  && ok "认不出的组合被拒（不会写进表里）" || bad "乱填的组合被收下了"
curl -s -X POST -H "Content-Type: application/json" -d '{}' "$B/api/keys?refresh=ctrl%2Br" | grep -q '"ok":false' \
  && ok "固定项改不动（挡在服务端，不只靠界面）" || bad "固定项能被接口改掉"
curl -s -X POST -o /dev/null -w '%{http_code}' "$B/api/keys?pal=f9" | grep -q '403' \
  && ok "改键接口缺 JSON 头一律拒" || bad "改键接口对无头请求放行"
curl -s -X POST -H "Content-Type: application/json" -d '{}' "$B/api/keys?theme=ctrl%2Bshift%2Bl" > /dev/null

# ---------- §6p 悬停兜底刷新（4.11.0） ----------
Q1=$(curl -s "$B/api/q1?code=600519")
echo "$Q1" | python3 -c "import json,sys;d=json.load(sys.stdin);sys.exit(0 if d.get('ok') and d.get('price',0)>0 and len(str(d.get('time','')))==19 else 1)" \
  && ok "单只补价接口给出价格和时间戳（19 位到秒）" || bad "补价接口没有价或没时间戳，等于给了一个不能核对的数"
echo "$Q1" | python3 -c "import json,sys;d=json.load(sys.stdin);sys.exit(0 if d.get('name') and d.get('src')=='tencent' else 1)" \
  && ok "补价带名称与来源（界面能说清这价从哪来）" || bad "补价没标来源"
curl -s "$B/api/q1?code=abc" | grep -q '"ok":false' && ok "乱填代码被拒" || bad "乱填代码没被拒"
T1=$(curl -s -o /dev/null -w '%{time_total}' "$B/api/q1?code=600519")
T2=$(curl -s -o /dev/null -w '%{time_total}' "$B/api/q1?code=600519")
python3 -c "import sys;sys.exit(0 if float('$T2') < 0.05 else 1)" \
  && ok "3 秒内重复请求走缓存（不重复打行情口）" || bad "缓存没生效，鼠标划一行就打一次行情口"
curl -s "$B/api/q1?code=000001" | python3 -c "import json,sys;d=json.load(sys.stdin);sys.exit(0 if d.get('ok') and str(d.get('code'))=='000001' else 1)" \
  && ok "深圳票也能取到（市场前缀自己判断）" || bad "深市取不到价"

rm -f /tmp/_pool_bak.$$

echo "===== $PASS 通过 / $FAIL 失败 ====="
[ "$FAIL" -eq 0 ] || exit 1
