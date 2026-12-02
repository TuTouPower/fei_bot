# Task review t029（reviewer_focus: 测试）

- task：`t029_template_cleanup_pyd`
- spec：`docs/tasks/t029_template_cleanup_pyd/task.md`
- diff_anchor：`82c8b73391be6d84bdcd44bd579f9ee1746a8318`
- target：`git diff 82c8b73391be6d84bdcd44bd579f9ee1746a8318`
- round：1
- reviewed_at：2026-12-02T15:31:56+08:00

reviewed_scope: 00725e8ad3636252

## Findings

### t029_test_f001 - AC-002 的 .pyo 分支没有任何回归断言

- 严重度：minor
- 锚点：AC-002「正常 .pyc/.pyo 仍分类为缓存」
- 位置：`.repo_template/tests/test_repo_cleanup.py:88`（`test_pyd_native_extension_is_not_pycache`，只建并断言 `mod.pyc`）；`.repo_template/scripts/repo_cleanup.py:124`
- 问题：行为测试只断言 `.pyc` 命中，未创建 `.pyo` 文件、也无 `.pyo` 断言；`.repo_template/tests/` 全目录 grep `.pyo` 零命中。若 `classify` 的 `name.endswith((".pyc", ".pyo"))` 被改为只匹配 `.pyc`，现有 31 个测试仍全绿，AC-002 明确的 `.pyo` 要求会静默回归。实施方用于验证 `.pyo` 的 `.scratch/t029_probe_pyo.py` 位于 gitignore 的草稿目录，不构成持久回归证据。
- 建议：在 `test_pyd_native_extension_is_not_pycache` 中补写 `.venv/Lib/site-packages/pkg/mod.pyo` 并断言其出现在 `paths`（或补 `assert rc.classify("m.pyo", False) == "pycache"`），把一次性探针转成正式测试。

## 结论

- 前轮 finding 复核（Round N≥2 才写）：不适用（Round 1）。
- 改测方向复核：无。本 diff 相对 anchor 不含测试文件改动；`.repo_template/tests/test_repo_cleanup.py` 自 anchor 起未变，pyd 用例由同步提交 `9f56cc1` 引入，不属于「迁就实现」的改测。
- 本轮新发现：1 条（minor）。
- 未进表的提示：相对 anchor 的交付只含 `task.md` / `progress.md`（`git diff --name-only` 两项），无实现与测试改动；AC 证据来自 anchor 之前的同步提交 `9f56cc1`（`.pyd` 修复 `9f56cc1^..9f56cc1` 的 `repo_cleanup.py` 改动与新增用例）。红灯证据复核成立：用 `git show 9f56cc1^:.repo_template/scripts/repo_cleanup.py` 替换后的副本（与 `.scratch/t029_red` 内文件逐字节一致）跑同一测试，结果 `1 failed, 30 passed`，失败点正是 `assert rc.classify("ext.pyd", False) is None`，旧实现该分支返回 `pycache`。另：Review 环境默认 `python -m pytest` 无 pytest，实际用 `~/.local/bin/pytest`；独立复验结果为 `31 passed`。
- 总体判断：AC 行为真实、测试触达生产 `classify`/`collect` 且带正控，未发现假绿；唯一 minor 不阻断。
- 系统性 follow-up：无。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`test_pyd_native_extension_is_not_pycache` 在真实临时目录树断言根目录 `native.pyd` 与 `.venv/Lib/site-packages/pkg/ext.pyd` 均不入 `collect(["pycache"])`，并以同目录 `mod.pyc` 命中作正控；我重跑该文件 `31 passed`，另用 `9f56cc1^` 旧脚本复现 `1 failed, 30 passed`。
- AC-002：TICK-VALID，re_verified。我独立调用 `classify` 得 `.pyd → None`、`.pyc/.pyo → pycache`，并在临时 Git 仓库 `collect(["pycache"])` 只命中 `pkg/a.pyc`、`pkg/a.pyo`；上游模板源仓 `repo_template`（`61b6c11`）与本仓 `.repo_template` 的 `repo_cleanup.py` 及测试文件逐字节一致，同一行为检查同时成立。`.pyo` 缺正式回归断言见 t029_test_f001（minor）。

coverage = 2 / 2

verdict: PASS
