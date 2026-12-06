# PC 端 Git 管理补充规则

> 日期：2026-12-06 ｜ 版本：v1.0
> 关系：`docs/05-Git工作流.md` 是总则（分支、提交类型、tag 与版本账本），本文只补 **PC 端特有**的部分。
> 不冲突的地方以总则为准，冲突的地方以本文为准（因为 PC 端的目录形态不一样）。

---

## 1. 一个仓库，两条产品线

```
chanlun-pan/                 一个 git 仓库
├─ 缠论盯盘-手机版/          产品线 A：Android（现有）
├─ pc-panel/                产品线 B：Windows PC（新增）
├─ docs/                    两条线共用文档
└─ *.py 产线脚本            共用数据产线
```

**不拆仓库的理由**：PC 端的算法内核来自手机端，两者要能"同一提交内同时改"。拆成两个仓库，就会退化成"改完 A 再手动同步到 B"，正好制造我们最想避免的分叉。

**代价**：仓库变大（当前 3.9G，但入库部分约 100M），clone 变慢。可接受。

---

## 2. 入库判定：只有三类东西

判断标准只有一句话：**删了之后，能不能不花代价地拿回来？**

| 类别 | 判定 | 例子 | 处理 |
|---|---|---|---|
| **不可再生** | 删了就没了，或重建要花人工 | 源码、journal、黄金样本、ADR、预研结论、产线脚本 | **必须入库** |
| **可重建** | 一条命令能重新生成 | `.class`、`index.html`、`view.json`、`--pycache--` | 不入库 |
| **可下载** | 网上能下回来 | JRE、`dist/`、npm 包 | 不入库 |

**唯一容易判错的是 `data/`**：里面既有事实也有缓存，所以按文件拆，不按目录拆。

---

## 3. 目录边界（pc-panel）

### 3.1 入库

| 路径 | 内容 | 为什么 |
|---|---|---|
| `core/src/` | 纯计算 + IO 层源码 | 核心资产 |
| `core/stub/` | Android 桩 | 同源的一部分 |
| `core/aux/` | 辅助类 | 源码 |
| `core/*.java` | Runner / Serve / GoldenTest | 源码 |
| `core/json.jar` | 编译依赖（80KB） | 不入就编译不了 |
| `web/template.html` `app.css` `app.js` `panels.js` `chart.js` | 前端源码 | 源码 |
| `assets/*.json` | 算法资产（7.7MB，zigzag/严格版等） | **不可再生**，与手机端同源 |
| `data/journal/` | 判断记录 | **唯一事实来源，不可再生** |
| `data/panel.json` | 池与面板配置（12KB） | 配置 |
| `pool.txt` | 自选池 | 配置 |
| `shell/` | 启动器脚本 | 源码 |
| `test/golden/` | 黄金样本（输入 + 期望 + 哈希） | 契约，必须有 |
| `poc/*/report.md` | 预研结论 | 决策证据 |
| `README.txt` `build_demo.py` `sync_core.sh` | 说明与构建 | 必要 |

### 3.2 不入库

| 路径 | 内容 | 重建方式 |
|---|---|---|
| `core/out/`、`**/*.class` | 编译产物（1.2MB） | `javac` |
| `web/index.html` | 内联了数据的产物（408KB） | 注入脚本重建 |
| `web/shot-*.png` | 调试截图（约 20MB） | 重新截图 |
| `data/*`（除 journal、panel.json） | view/cand/pick/track/kline/minute/ann/hist | 重算 + 重新抓 |
| `jre/` | 精简运行时（约 45MB） | `jlink` |
| `dist/` | jpackage 产物 | `jpackage` |
| `poc/**/raw/` | 预研原始样本 | 重新跑 |

**增量效果**：32MB → 9.6MB（其中 7.7MB 是算法资产），145 个文件。

### 3.3 journal 为什么要入库

这是本规则里最反直觉的一条：日志一般是**不入库**的，但 journal 必须入。

理由：

1. **它不可再生**。删了就是删了，重算只能得到"现在的判断"，拿不回"当时的判断"。
2. **它是回测、台账、复盘的唯一数据源**。不入库，换台机器这些功能全空。
3. **它很小**。一天 8 轮 × 6KB = 50KB，一年 18MB。git 存增量，实际增长更小。
4. **它需要版本对齐**。某天判断异常，能 `git log` 到那天的代码与参数版本。

**代价**：仓库每天多几十 KB，`git status` 经常有 journal 变更。

**缓解**：journal 变更单独提交，提交信息统一为 `data: journal YYYYMMDD`，与代码提交分开，避免混在一起看。

---

## 4. 提交信息

总则的六种类型（feat/fix/refactor/data/docs/chore）不变，PC 端加前缀区分产品线：

```
pc: feat 表格 18 列与表头排序（pc-v8.4.0）
pc: fix 高 DPI 下窗口贴右越界（pc-v8.3.3）
pc: docs 接口契约 v1.0
pc: test 黄金样本基线 20261204
data: journal 20261206
```

**规则**：

- PC 端提交一律 `pc:` 开头，手机端不加前缀（保持现状，避免历史割裂）
- 纯产线脚本（`gen_*.py`、`fetch_*.py`）沿用 `data:` 前缀
- 一次提交只做一件事，正文写"为什么"和"影响哪个口径/功能 id"

---

## 5. 分支

沿用总则：`main` + `exp/<主题>`。

PC 端特有的两条：

| 场景 | 做法 |
|---|---|
| 界面推倒重做（本次） | `exp/pc-ui-v4`，M1 验收通过后合并 |
| 内核拆分纯层（POC-04） | `exp/pure-split`，**必须黄金样本通过才合并** |

**为什么拆分单开分支**：它是唯一可能动到判定结果的操作，必须能一键回退。

---

## 6. tag 与发版

手机端 `v11.x.y` 与 PC 端并存，PC 用独立前缀：

```
v11.16.0         手机 11.16.0
pc-v8.3.2        PC 8.3.2
```

tag message 必须带两样：

```
pc-v8.4.0

产物：dist/缠论盯盘/缠论盯盘.exe
sha256: 3f8a...c21d
journal 格式版本：1
接口 schema：1
```

**为什么带 journal schema 和接口 schema**：将来回滚到旧版本，要能判断"这个版本还认不认新的 journal 格式"。

---

## 7. 钩子（防误提交）

原则：**commit 要快（<1 秒），重活放 push**。

### pre-commit（轻量，静态检查）

```bash
#!/bin/sh
# tools/git-hooks/pre-commit
# 只在改到 pc-panel 源码时生效
CHANGED=$(git diff --cached --name-only | grep -E '^pc-panel/(core|web)/' || true)
[ -z "$CHANGED" ] && exit 0

# 1. 纯净层断言
if grep -rq "import android" pc-panel/core/src/pure/ 2>/dev/null; then
  echo "[pre-commit] ✗ 纯净层混入 android 依赖："
  grep -rn "import android" pc-panel/core/src/pure/ | head -5
  exit 1
fi

# 2. 黄金样本未被偷偷改动（只查哈希文件是否被删改而 expect.json 没动）
if [ -f pc-panel/test/golden/20261204/expect.sha256 ]; then
  if git diff --cached --name-only | grep -q "expect.sha256"; then
    echo "[pre-commit] ⚠ 你正在修改黄金样本基线"
    echo "  必须同时修改 expect.json 并在提交信息说明「判定为何变化」"
  fi
fi

# 3. 前端不许引外链（离线可用）
if git diff --cached --name-only | grep -qE '^pc-panel/web/.*\.(html|css|js)$'; then
  if git diff --cached -- pc-panel/web/ | grep -E '^\+.*(src|href)="https?://' ; then
    echo "[pre-commit] ✗ 前端引入了外链资源，破坏离线可用"
    exit 1
  fi
fi

exit 0
```

### pre-push（重活，跑黄金样本）

```bash
#!/bin/sh
# tools/git-hooks/pre-push
# 编译 + 黄金样本，慢了可以手动 SKIP_GOLDEN=1 跳过（但发版不许跳）
[ "$SKIP_GOLDEN" = "1" ] && exit 0
[ -d pc-panel/test/golden ] || exit 0

cd pc-panel || exit 1
javac -encoding UTF-8 -nowarn -cp core/json.jar -d core/out \
  $(find core/src core/stub core/aux -name '*.java') core/Runner.java core/Serve.java 2>/dev/null || {
  echo "[pre-push] ✗ 编译失败"; exit 1; }

java -cp "core/out:core/json.jar" com.doubao.chanlun.GoldenTest test/golden/20261204 || {
  echo "[pre-push] ✗ 黄金样本不一致，判定已漂移"
  echo "  要么修代码，要么更新 expect.sha256 并说明原因"
  exit 1; }
```

### 启用

```bash
git config core.hooksPath tools/git-hooks
chmod +x tools/git-hooks/*
```

**注意**：`core.hooksPath` 是仓库级配置，不影响其他仓库。团队成员各自执行一次。

---

## 8. 与 CDN / 发版的关系

```
代码提交 → main
    ↓
打 tag pc-vX.Y.Z（含 exe sha256）
    ↓
上传 exe 到 CDN，得到短链
    ↓
发版说明 docs/运维/发版说明-vX.Y.Z.md 记录短链 + 哈希 + journal schema
    ↓
提交发版说明（单独一次 docs 提交）
```

**仓库里不放 exe**（`dist/` 已忽略），放的是"怎么造出这个 exe"和"它长什么样（哈希）"。

---

## 9. 备份

现有两个远端：

| 远端 | 地址 | 用途 |
|---|---|---|
| `origin` | `github.com:suoliweng-bob/chanlun-pan.git` | 主远端 |
| `backup` | `/home/user/git/chanlun.git` | 本地裸库兜底 |

**推送策略**：每次发版推 `origin`，每天至少推一次 `backup`。

**为什么保留 backup**：GitHub 连接不稳（历史上 `github.com:443` 被重置过），本地裸库是最后一道保险。

---

## 10. 首批提交计划

按"一个提交一件事"拆：

```
1. chore: .gitignore 补 PC 端规则
2. pc: feat 内核与服务的 PC 移植（core/ + assets/）
3. pc: feat 前端页面与启动器（web/ + shell/ + README）
4. pc: docs 需求/方案/预研/契约四层文档（docs/需求 + docs/开发）
5. pc: docs 方案存档（docs/方案 7 份历史方案）
```

先提交 1，再 2~4，最后 5。每步 `git status` 确认范围。

---

## 11. 自检

- [ ] `git status` 里看不到 `.class` / `index.html` / `shot-*.png`
- [ ] `data/journal/` 能正常入库
- [ ] `core/json.jar` 能入库（jar 总规则是忽略的）
- [ ] `pc-panel` 入库体积 < 15MB
- [ ] pre-commit 在纯净层混入 android 时能拦住
- [ ] `git config core.hooksPath` 已设置
