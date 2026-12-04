# Git 工作流

单人项目，不搞复杂分支。**主干一条线 + 发版打 tag**，其余全靠提交信息与版本账本对上。

---

## 一、分支模型

| 分支 | 用途 | 生命周期 |
|---|---|---|
| `main` | 唯一长期分支，永远可构建 | 永久 |
| `exp/<主题>` | 高风险实验（拆大文件、换数据源） | 合完即删 |

规则：
- 日常直接在 `main` 上小步提交，一次提交只做一件事。
- 只有「可能把 main 搞崩」的改动才开 `exp/`；合并前必须先 `SKIP_CDN=1 bash build.sh` 绿。
- 禁止在 `main` 上 force push。

---

## 二、提交信息

```
<类型>: <一句话说清改了什么>（<版本号>）

<为什么改 / 影响哪个口径 / 关联功能 id>
```

类型只有五种：

| 类型 | 用于 |
|---|---|
| `feat` | 新功能、新页面 |
| `fix` | 修 bug、修口径 |
| `refactor` | 拆文件、抽方法，行为不变 |
| `data` | assets / 名单 / 参数数据更新 |
| `docs` / `chore` | 文档、构建脚本、仓库配置 |

示例：

```
fix: 昨同刻量改用 1 分钟 K 按时刻对齐（11.5.4）

5 分钟粒度在非整 5 分时刻偏低 13%，且昨日只有 238 根会越界。
改为累加昨日所有「结束时刻 ≤ 现在」的 1 分钟根。关联 F-201。
```

---

## 三、tag 与版本的关系

三者必须一一对应，任何一个对不上都算账错：

```
build.sh  versionCode 1156 / versionName 11.5.6
版本日志   {"ver":"11.5.6","code":1156,...}
git tag    v11.5.6  →  message 里带 APK sha256
```

打 tag 的命令（发版最后一步）：

```bash
git tag -a v11.5.7 -m "11.5.7 / 1157：<一句话>；APK sha256 <哈希>"
git show v11.5.7 --stat | head -20
```

查某一版改了什么：`git show v11.5.6` + `python3 tools/verlog.py query F-201`。

---

## 四、钩子（本地闸门）

`.git/hooks/pre-commit` 建议内容（已在本次建库时安装）：

```bash
#!/bin/sh
cd 缠论盯盘-手机版 || exit 1
python3 tools/verlog.py check || {
  echo "❌ 版本账本不一致：先走 verlog end，再提交"
  exit 1
}
# 拒收误入库的大文件与私钥
git diff --cached --name-only | grep -E '\.(apk|jks|keystore|npy|npz)$' && {
  echo "❌ 产物/私钥不许入库"; exit 1; }
exit 0
```

`check` 是秒级的，不会拖慢提交；完整构建留在手动发版时跑。

---

## 五、首次建库做了什么（本次）

1. 在项目根 `git init -b main`（仓库根 = 项目根，因为 `verlog.py` 的 `PROJ` 指向这里，版本账本必须与代码同库）。
2. 写 `.gitignore`：3.6G → 25M。
   - 排除：236 个 APK（530M）、`tools/cache` 845M、`ml_rank` 162M、`v2_fwd` 51M、`*.npy/*.npz/*.jsonl`、根目录 `_` 前缀抓包、`.tmp-tool-results`、签名私钥。
   - 保留：`tools/*.py`（含 `_` 前缀研究脚本）、`assets/` 交付数据 25 个、版本账本、impact/why 证据。
3. 首次提交 855 个文件 / 25M，打 tag `v11.5.6` 作为基线。
4. 新建 `docs/` 六篇文档（本目录）。

---

## 六、日常动作速查

```bash
git status -s                 # 看改了什么（中文路径已配 quotepath=false）
git diff --stat               # 改了哪些文件的量
git log --oneline -10         # 最近十次
git show v11.5.5 --stat       # 上一版改了什么
git checkout v11.5.5 -- 缠论盯盘-手机版/src/com/doubao/chanlun/Data.java   # 单文件回退
git stash / git stash pop     # 临时搁置
```

**不要做的事**：`git add .` 前不看 `status`（容易把临时文件带进来）、`reset --hard`（会抹掉版本账本）、把 `.jks` 提交上去。
