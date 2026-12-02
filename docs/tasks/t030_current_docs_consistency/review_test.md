# Task review t030（reviewer_focus: 测试）

- task：`t030_current_docs_consistency`
- spec：`docs/tasks/t030_current_docs_consistency/task.md`
- diff_anchor：`2ba9a24b326f74c3c2796527029f3b12615ace94`
- target：`git diff 2ba9a24b326f74c3c2796527029f3b12615ace94`
- round：1
- reviewed_at：2026-12-02T13:59:04+08:00

reviewed_scope: c835c438444895d4

## Findings

### t030_test_f001 - AC-002 的 SHA 校验只验对象存在，不验与分支的归属关系

- 严重度：minor
- 锚点：AC-002（handoff 给出可追溯的交出分支和固定 SHA）
- 位置：`tests/unit/test_docs_consistency.py:50-58`（`test_handoff_records_traceable_branch_and_fixed_commit`）
- 问题：`rev-parse --verify main`（第 57 行）与 `cat-file -e <sha>^{commit}`（第 58 行）各自独立成立即可通过，两者之间无任何关系断言。任意存在于仓库历史、但不在 `main` 上或不代表交接基线的 40 位 SHA 都能让用例变绿。实测当前值 `2ba9a24...` 确为 `main` 祖先（`git merge-base --is-ancestor` 返回 0），所以现状不是假绿，但回归防护缺「SHA 与分支绑定」这一环。
- 建议：追加 `git merge-base --is-ancestor <sha> <branch>` 断言，或断言 SHA 等于从 `branch` 解析出的固定锚点，使「可追溯」有可验证关系。

### t030_test_f002 - AC-001 的关键词存在性断言无法发现矛盾表述并存

- 严重度：minor
- 锚点：AC-001（README 与 handoff 能区分已验证的 core/离线构建、已交付编排与仍需验证的实机状态）
- 位置：`tests/unit/test_docs_consistency.py:61-67`、`70-80`
- 问题：README 固件段只禁止 `3.3.x`，不禁止「尚未编译」「未编译」；handoff 只禁止精确串 `固件未编译`，不禁止「尚未编译」「3.3.12 下载过慢中止」等旧表述。若旧句与新增句并存（例如 README 同时写「完成离线双分支编译」与「尚未在 N16R8 实机上编译」），4 条用例仍全绿，但文档已不再「能区分」状态。当前交付未出现该矛盾，且旧文档实测有 10 项相关断言判红，故不阻断。
- 建议：在 README 固件段与 handoff 已完成/未完成区补负向断言（`"未编译" not in ...`、`"3.3" not in ...`），或断言「离线编译已通过」与「未烧录」落在同一条 bullet 内。

### t030_test_f003 - 依赖本地 `main` 分支 ref，detached/shallow 环境会误红

- 严重度：minor
- 锚点：AC-002
- 位置：`tests/unit/test_docs_consistency.py:57`
- 问题：`git rev-parse --verify main` 只解析本地 `refs/heads/main`。在 detached HEAD 检出、`git clone --single-branch` 或只 fetch 复审分支的环境下该 ref 不存在，测试变红而 handoff 内容本身无误。本 worktree 中 `main` 存在（`c160570`），当前不受影响。
- 建议：解析失败时回退 `refs/remotes/origin/main`，或改为断言 branch 与 head_commit 的组合能在仓库引用中定位。

## 结论

- 前轮 finding 复核（Round N≥2 才写）：首轮，无。
- 改测方向复核：无。diff 只新增 `tests/unit/test_docs_consistency.py`，未修改、删除或跳过任何既有测试；不存在「迁就实现」的改测。
- 本轮新发现：3 条（均 minor，无危险模式命中）。
- 未进表的提示：
    - `src/firmware/build.sh:7` 安装提示仍为 `arduino-cli core install esp32:esp32`（未锁版本），与 README 固定的 `esp32:esp32@4.0.0` 不完全一致；AC-001 只约束 README/handoff，属范围外观察。
    - `src/firmware/hid_bridge/hid_bridge.ino:4` 头部注释改为 core 4.0.0，无测试守护；AC-001 未覆盖该文件。
    - 独立复跑 `pytest tests/unit -q` → 292 passed，与 handoff「单元测试 292 passed」一致；本机 `arduino-cli` 1.6.0 + `esp32:esp32` 4.0.0 已就绪，支撑 README/handoff 的 core 事实。
    - 真机黑盒未执行，按用户授权以离线文档测试验收；本轮两条 AC 均为文档类，离线证据可覆盖。
- 总体判断：两条 AC 均有真实文档级测试支撑、旧文档可判红，测试可信；仅 3 条 minor，无阻断项。
- 系统性 follow-up：无。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`test_readme_firmware_section_separates_offline_build_from_device_work` 与 `test_handoff_distinguishes_delivered_work_from_pending_device_verification` 通过；对旧 README/handoff 逐条复算 10 项相关断言全部判红；t003 review 记录确认 4.0.0 双分支离线编译已复验，本机 core 版本一致。
- AC-002：TICK-VALID，re_verified。`test_readme_testapp_link_points_to_migrated_directory` 解析 `src/testapp` 并验证 `build.gradle.kts` 存在；`test_handoff_records_traceable_branch_and_fixed_commit` 验证 `main` 可解析、40 位 SHA 为真实 commit 对象，且 `git merge-base --is-ancestor 2ba9a24... main` 通过。

coverage = 2/2

verdict: PASS

## Round 2 (2026-12-02T14:07:59+08:00)

reviewed_scope: 0c3dcafcd403c14a

### 前轮 finding 复核

- t030_test_f001：已消除。`tests/unit/test_docs_consistency.py:64-67` 先解析分支 ref，再断言 `cat-file -e <sha>^{commit}` 与 `merge-base --is-ancestor <sha> <ref>`，SHA 不再能脱离分支历史通过。复核：当前 `2ba9a24...` 对 `refs/heads/main` 祖先关系返回 0；反例路径在仓库外未合并提交上会返回非 0。注：本仓所有分支提交当前均已是 `main` 祖先（`git rev-list --all --not main` 为 0），该断言现无区分度，但按前轮建议的绑定关系已落地。
- t030_test_f002：已消除。`tests/unit/test_docs_consistency.py:77-79` 增加 `3.3`、`未编译`、`尚未在 N16R8 实机上编译` 负向断言；`tests/unit/test_docs_consistency.py:91-92` 在 handoff 已完成+未完成区禁止 `3.3`、在未完成区禁止 `未编译`。用 anchor 版旧 README/handoff 复算，17 项相关断言中 14 项判红（含全部新增负向断言）。残留窄口：handoff「已完成」区未单独禁止 `未编译`，旧矛盾文本若只写入该区仍可能漏检；旧句实际落点是「未完成」区，已覆盖，不单独出 finding。
- t030_test_f003：已消除。`tests/unit/test_docs_consistency.py:36-40` 的 `_resolve_branch` 依次尝试 `refs/heads/<name>` 与 `refs/remotes/origin/<name>`；本仓库两者均可解析（`refs/remotes/origin/main` 存在），分支解析不再绑死本地 ref。

### 本轮 Findings

无新 finding。

危险模式扫描：无 `.skip` / `.only` / 恒真断言 / 删断言 / 条件跳过 / mock 误用 / 静默错误注释；新增断言均为加强（祖先关系、负向文本约束）。

改测方向复核：无迁就实现的改测。本轮测试文件变更只按前轮建议增加断言与分支解析回退，未放宽或删除既有断言。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`test_readme_firmware_section_separates_offline_build_from_device_work` 与 `test_handoff_distinguishes_delivered_work_from_pending_device_verification` 通过；旧 README/handoff 上 14 项相关断言判红；README 与 handoff 的 `esp32:esp32@4.0.0` 双分支离线编译、`agent_runtime.py` 已交付、未烧录实机三类状态表述与 t003 记录及本机 `arduino-cli` 1.6.0 + esp32 4.0.0 一致。
- AC-002：TICK-VALID，re_verified。`test_readme_testapp_link_points_to_migrated_directory` 解析 `[testapp](src/testapp)` 并验证目录与 `build.gradle.kts` 存在；`test_handoff_records_traceable_branch_and_fixed_commit` 验证 `main` 可解析、`2ba9a24...` 为真实 commit 且是 `refs/heads/main` 祖先；`pytest tests/unit -q` 292 passed。

coverage = 2/2

verdict: PASS
