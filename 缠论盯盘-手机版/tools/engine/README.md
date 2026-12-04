# engine · 两套口径的算法层骨架

## 为什么单独一层

现在结构档、五分加分、可做线判定都写在 `pick.py` 里，两套口径共用一个函数体、靠参数分支区分。
事实已经证明这样不够：同一只票、同一天，两套口径的结构档有 26% 判定相反，共用函数体意味着
任何一次改动都要同时证明"另一套没被改坏"，验证成本每天翻倍。

所以把算法层按「接口 + 两实现」拆开：

```
score.py   ScoreEngine  →  ZzScore（6% 阈值） / StScore（严格笔）
gate.py    Gate         →  AbsoluteGate（绝对阈值） / PercentileGate（当日分位）
minute.py  MinuteEngine →  分钟级笔与中枢（留位，未实现）
```

`pick.py` 负责取数、过滤、排序、写文件；判定一律调 engine。这样换算法只动 engine，
调参只动 `profile/*.json`，两边互不牵连。

## 迁移顺序（不许一次全搬）

1. **先搬不变量**：把两套实现里完全相同的部分抽成公共函数（如量比、涨幅、主力占比的取值），
   保证 `ZzScore` 与 `StScore` 只在自己独有的逻辑上分叉。
2. **再搬结构档**：从 `pick.py` 的 `last_state` 逐行搬进 `struct_grade()`，不重写、不"顺手优化"。
3. **后搬加分项**：五分加分一段一段搬，每段搬完跑一次对照。
4. **最后接 pick.py**：`pick.py` 改成调 engine，删掉原来的重复实现（留一次备份）。

## 验收方法（每次搬完都要跑）

同一份候选明细，改动前后各跑一遍，逐票比对：

```bash
python3 pick.py --bi strict --asof 20261127 --out /tmp/new.json
python3 - <<'EOF'
import json
a=json.load(open('/tmp/new.json')); b=json.load(open('/tmp/old.json'))
# 名单、结构档、加分档、净期望四项必须逐只一致
EOF
```

只要有一项不一致，就是搬错了，不允许"差异不大"通过。

## 当前状态

- `score.py`：接口定义 + 两套实现的空壳（`NotImplementedError`），未接入 pick.py
- `gate.py`：绝对阈值已可用；分位阈值已实现但未启用（要当日候选分布，先落盘再开）
- `minute.py`：占位，只有函数签名

回放正在跑期间不要改 `pick.py` 和建表脚本，改动会让样本与代码版本对不上。

## 当前进度（2026-11-29 16:45）

| 模块 | 状态 | 说明 |
|---|---|---|
| `score.py` 纯函数 | ✅ 已搬 | `zhongshu / fail_dist / structure_grade / atr20 / stop_line / bonus_parts / compress`，`python3 engine/score.py` 七组定点单测全过 |
| `gate.py` | ✅ 可用 | `act_on` 绝对/分位两种模式，自检 0~99 取 80 分位 → 79.0；**尚未接进 pick.py**（可做线仍走 pick.py 内联判定） |
| `minute.py` | ⬜ 留位 | 分钟数据源未定，`ready()` 恒 False |
| 接进 `pick.py` | ✅ 已接线 | 8.18.2：`last_state / ATR / 止损 / 五项加分 / 压缩` 全部改调 engine；14 天 × 两套口径 = 28 组对照，候选 5.6 万条逐行一致 |

接线验收标准（缺一项都不算过）：
1. 同一天两套口径各跑一次，`picks` 的 code 顺序、`t1`、`braw`、`net` 四项逐只相同；
2. `skip` / `watch` 的只数相同；
3. `pick.json` 的 `n_cand` 相同（说明前置过滤没被顺手改掉）。

验收结论（2026-11-29 16:43，561 天回放跑完后执行）：三条全过。
- `_cand2_<bi>.jsonl` 逐行 diff 一致 —— 覆盖当日全部候选（约 3900~4400 只/天），不只是名单 12 只，所以结构档与五项加分是逐票等价的；
- `pick.json` 除 `ts` 生成时间戳外，`pick / watch / dip / skip / n_cand` 完全一致；
- 唯一次要差异已消除：`atr20` 原来用 `np.mean`，纯 `sum/len` 会差 1 ulp，输出 3 位小数时偶发 ±0.001 噪声 → 改为优先 `np.mean`，无 numpy 时回落。

