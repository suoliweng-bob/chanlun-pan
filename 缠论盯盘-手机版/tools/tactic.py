# -*- coding: utf-8 -*-
"""主口径战法表生成器 —— 8.43.1 起退役，只做兼容转发。

为什么退役：8.43.0 之前主口径走本文件、严格笔走 gen_tac_bi.py，两份脚本各写一套
同样的分组/质量门/输出，改一处忘一处就会漂。实际已经漂过两次：
  · 容量线 1200（本文件）vs 1200（gen_tac_bi）→ 8.43.0 只改了本文件成 200，
    严格笔一直沿用 1200，涨市 b4 在严格笔表里依然缺席；
  · 格均表 grid 只加在本文件，tactics_strict.json 长期没有 grid，
    严格笔的证据线（PickLocal.grid）返回 null，行为退回 8.43.0 之前的总闸。
现在两套口径都由 gen_tac_bi.py 以参数区分（zigzag / strict），本文件保留入口，
任何老调用点（pick.py、patch_7470_tactic.py、verify_7470.py、文档）指向这里都不报错，
行为等价于 `python3 gen_tac_bi.py zigzag`，不许在本文件里再写一份生成逻辑。
"""
import os
import sys
import runpy

T = os.path.dirname(os.path.abspath(__file__))
sys.argv = [sys.argv[0], 'zigzag']
runpy.run_path(os.path.join(T, 'gen_tac_bi.py'), run_name='__main__')
