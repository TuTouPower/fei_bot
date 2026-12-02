# Task review t029（reviewer_focus: 代码）

- task：`t029_template_cleanup_pyd`
- spec：`docs/tasks/t029_template_cleanup_pyd/task.md`
- diff_anchor：`82c8b73391be6d84bdcd44bd579f9ee1746a8318`
- target：`git diff 82c8b73391be6d84bdcd44bd579f9ee1746a8318`
- round：1
- reviewed_at：2026-12-02T15:31:44+08:00

reviewed_scope: 00725e8ad3636252

## Findings

（无）

逐维扫描记录（均为已扫、未命中，非 finding）：

- 规格合规（实现层）：AC-001/AC-002 的实现位置 `.repo_template/scripts/repo_cleanup.py:114-132` 的 `classify` 文件分支仅保留 `(".pyc", ".pyo")` 命中 `pycache`，`.pyd` 落入 `return None`；`collect`（`repo_cleanup.py:414-417`）仅委托 `scan_repository`，无旁路分类。范围外行为：未发现。非范围「修改消费仓模板副本绕过同步 / 执行实际删除」未被触碰。
- 正确性：目录分支与文件分支分离，`is_dir=True` 的 `.pyd` 目录同样不命中；`.pyc/.pyo` 在 `__pycache__` 目录内外的分类均未受影响（`repo_cleanup.py:116-125`）。
- 安全：变更方向是缩小删除集合，无新增外部输入路径、无注入/路径遍历面变化。
- 契约·Breaking：`classify(name, is_dir) -> str | None` 签名与返回域未变，无配置键/CLI 变更。
- 性能·资源：无新增循环或 IO；未引入 N+1、同步阻塞。
- 架构·可维护性：注释 `.repo_template/scripts/repo_cleanup.py:123` 说明了「`.pyd` 等价 DLL，删除会破坏可导入模块」的原因，与实现一致；无死代码、无未用导入新增。
- 健壮性·可观测：该分支无异常路径，无吞错。
- 文档·规格一致性：脚本模块 docstring 与 `repo-cleanup` skill 描述按类别（pycache 等）表述，未枚举后缀，无过期说明。

## 结论

- 前轮 finding 复核：不适用（Round 1）。
- 本轮新发现：0 条。
- 未进表的提示：
    - 文件过大（降级提示）：`.repo_template/scripts/repo_cleanup.py` 584 行，超「手写脚本 400 行 → minor」阈值；本 task 在该文件净增 1 行（一行 `if` 拆成注释 + `if`），改动量不构成拆分理由，按降级规则只在此列出。同目录测试 `.repo_template/tests/test_repo_cleanup.py` 582 行，未达测试 600 行阈值，不计。
    - 圈复杂度（提示）：`scan_repository`（`repo_cleanup.py:281-411`）近似 CC≈52、131 行，`apply_delete` CC≈17，均高于 10；本 task 未改动这两个函数，按规则不进 finding。`classify` CC≈9，未超阈值。
    - 范围外观察：相对 diff_anchor 的交付内容只有 `docs/tasks/t029_template_cleanup_pyd/task.md`（AC 打勾）与 `progress.md`（验证记录、front matter 升为 active/full），实现增量来自 anchor 之前的同步提交 `9f56cc1`（`repo_cleanup.py` 一行后缀表变更 + 16 行行为测试）。该路径已在 spec 上下文区「未知契约清单」核批（上游 `61b6c11` → 同步 `502513b`），故不作偏离处理；但代码层结论建立在对该既有实现的全量复验上，而非本 task 提交的 diff 上。
    - 范围外观察（测试轴）：`test_pyd_native_extension_is_not_pycache`（`.repo_template/tests/test_repo_cleanup.py:88-101`）断言了 `.pyd` 不命中与 `.pyc` 仍命中，未断言 `.pyo`；AC-002 的 `.pyo` 半句在实现层成立（`repo_cleanup.py:124`），测试归口 test reviewer，本报告不计 finding。
- 总体判断：`.pyd` 不再进入 pycache 分类，普通目录与 `.venv/Lib/site-packages` 均未命中，`.pyc/.pyo` 保持缓存分类；独立复跑 31 passed，变异回退实验（把 `.pyd` 加回后缀表）稳定复现 1 failed，测试非恒真；无未解决 critical / important，PASS。
- 系统性 follow-up：无。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。独立探针 `classify("lib.pyd", False) is None`、`classify("foo.pyd", True) is None`，并在临时仓 `collect(["pycache"])` 中确认根目录 `pkg/a.pyd` 与 `.venv/Lib/site-packages/x/n.pyd` 均不在命中，命中集合仅 `['.venv/Lib/site-packages/x/n.pyo', 'pkg/a.pyc', 'pkg/a.pyo']`；`pytest .repo_template/tests/test_repo_cleanup.py -q` → 31 passed。
- AC-002：TICK-VALID，re_verified。同一探针确认 `.pyc/.pyo` 返回 `pycache` 且进入 `collect` 命中；模板产物与消费仓版本为同一份字节（模板源 `502513b` 的 `repo_cleanup.py` 与 `test_repo_cleanup.py` 与 `.repo_template/` 副本 diff 为空），故同一行为检查覆盖两侧。

coverage = 2 / 2

verdict: PASS
