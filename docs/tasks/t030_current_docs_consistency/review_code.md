# Task review t030（reviewer_focus: 代码）

- task：`t030_current_docs_consistency`
- spec：`docs/tasks/t030_current_docs_consistency/task.md`
- diff_anchor：`2ba9a24b326f74c3c2796527029f3b12615ace94`
- target：`git diff 2ba9a24b326f74c3c2796527029f3b12615ace94`
- round：1
- reviewed_at：2026-12-02T14:05:10+08:00

reviewed_scope: c835c438444895d4

## Findings

### t030_code_f001 - README 固件编译指引丢失 arduino-cli 安装入口，且唯一回退提示未锁 core 版本

- 严重度：minor
- 锚点：契约区范围「固件编译指引」；不阻断 AC-001（core 版本事实本身已在文档中体现），属指引自洽性缺口
- 位置：`README.md:122-127`，关联 `src/firmware/build.sh:5-7`
- 问题：diff 删除了旧句「需要先安装 `arduino-cli` 和 ESP32 core 3.3.x」，新 code block 首行直接是 `arduino-cli core install esp32:esp32@4.0.0`。仓库内 `grep -n arduino-cli README.md` 仅命中 `README.md:123`，干净机器按指引第一步即 `command not found`。唯一兜底提示在 `src/firmware/build.sh:6-7`：先提示 `brew install arduino-cli`，再提示 `arduino-cli core install esp32:esp32`（未锁版本），与 `README.md:123` 固定的 `esp32:esp32@4.0.0` 不一致，用户可能在未验证的更高 core 上编译固件。
- 建议：在 `README.md:122-127` code block 前补一行 `brew install arduino-cli`（或安装说明链接）；同时把 `src/firmware/build.sh:7` 的提示改为 `esp32:esp32@4.0.0`，与 README 的已验证版本对齐。

## 结论

- 前轮 finding 复核（Round N≥2 才写）：首轮，无。
- 本轮新发现：1 条（minor）。
- 未进表的提示：
    - 文件过大：`src/firmware/hid_bridge/hid_bridge.ino` 474 行已过实现源码 400 行阈值，但本 task 仅改 1 行版本注释、无净增，未命中拆分条件；`tests/unit/test_docs_consistency.py` 80 行、`README.md` 141 行、`docs/handoff.md` 34 行均未超阈值。复杂度：新增测试函数无分支嵌套，无 ≥10 提示项。
    - 范围观察 1：`src/firmware/hid_bridge/hid_bridge.ino:4` 把 core 版本注释改为 4.0.0，属源码文件改动；内容与 t003 记录一致，且本机在 `esp32:esp32@4.0.0` 下对当前 HEAD 复编译 `USE_ABS_MOUSE=1/0` 双分支均 exit 0 产出 `.bin`（1075832 / 1075960 bytes），但无测试守护、AC 不覆盖，属可接受的范围邻接改动。
    - 范围观察 2：`src/firmware/hid_bridge/README.md` 的 FQBN 示例未写 core 版本（只写依赖已安装的 ESP32 core），与根 README 固定 `esp32:esp32@4.0.0` 未完全同步；该文件不在本 diff 内，仅提示。
    - 范围观察 3：spec 背景称「README 的测试 App 链接仍指向迁移前路径」，但 `git show 2ba9a24:README.md` 第 54 行已是 `[testapp](src/testapp)`，该缺陷在实现前并不存在；实现未改链接、仅用测试锁定现状，AC-002 前半段仍成立，背景描述属陈旧。
    - 范围观察 4：实现与文档的一致性正常，未发现半实现；diff 仅 6 个文件（README、handoff、progress、task、固件注释、新测试），无范围外大改。
    - 独立复验证据：`pytest tests/unit -q` 292 passed（含新增 4 项）；`pytest .repo_template/tests -q -m contract` 389 passed / 1 skipped；`md_format.py --check` 格式一致；`py_compile` 通过；Gradle 门禁（`:app:testDebugUnitTest :testapp:testDebugUnitTest :testapp:processReleaseMainManifest assembleDebug lintDebug`）exit 0；README/handoff 本地 Markdown 链接全量解析无失效；handoff 的 `branch`/`head_commit` 组合在写入时刻成立（`2ba9a24...` 为当时 `main` head，现为 `main` 祖先，`merge-base --is-ancestor` 通过）。
    - 真机黑盒：按用户授权以离线证据验收；两条 AC 均为文档可离线验证项，无部署态断言需要补跑。
- 总体判断：两条 AC 的实现与文档事实均有独立证据支撑，仅 1 条 minor 安装指引缺口，无 blocking。
- 系统性 follow-up：无。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`README.md:123`/`README.md:137` 与 `docs/handoff.md:17`/`docs/handoff.md:21` 区分「`esp32:esp32@4.0.0` 下双分支离线编译通过」与「未烧录 N16R8 实机、USB 枚举/绝对 HID/断链释放待验」；handoff 已完成项含 `scripts/agent_runtime.py`（t001 已 done），未完成项保留实机待验状态；本机以 4.0.0 复编译当前 HEAD 两分支均 exit 0。
- AC-002：TICK-VALID，re_verified。`README.md:54` 链接 `src/testapp` 指向真实目录且含 `build.gradle.kts`（README/handoff 本地链接全量自检无失效）；`docs/handoff.md:8-9` 给出 `main` 与 40 位固定 SHA `2ba9a24...`，`git cat-file -e` 与 `git merge-base --is-ancestor ... main` 均通过，且该 SHA 为 handoff 写入时刻的 `main` head。

coverage = 2/2

verdict: PASS

## Round 2 (2026-12-02T14:08:03+08:00)

reviewed_scope: 0c3dcafcd403c14a

### 前轮 finding 复核

- t030_code_f001：已消除。`README.md:123-124` 现给出 `brew install arduino-cli` 与锁定的 `esp32:esp32@4.0.0`；`src/firmware/build.sh:6-7` 的兜底提示同步锁定 `esp32:esp32@4.0.0`，与 README 一致。diff 为实改，非自述。

### 本轮新发现

0 条。复扫规格合规、正确性、安全、契约、性能、架构、健壮性/可观测、文档一致性，未发现新缺陷；f001 修复未引入新问题。

### 未进表的提示

- 文件大小：`src/firmware/hid_bridge/hid_bridge.ino` 474 行（超 400）但本 task 仅改 1 行注释、无净增；`tests/unit/test_docs_consistency.py` 94 行（\<600）、`README.md` 142 行、`docs/handoff.md` 34 行，均不触发拆分。
- 复杂度：新增 `_resolve_branch` 仅一个 for 循环加条件，无 ≥10 函数。
- 范围观察：测试加强（`tests/unit/test_docs_consistency.py:36-41`、`:67`、`:76-78`）顺带覆盖三条 test 轴 minor（SHA 与分支祖先关系、旧表述负向断言、detached 检出兼容），属并行 test reviewer 范围；本轴只确认其未改变被测对象（仍读真实 README/handoff 与 git 引用，无 mock）。
- 独立复验：`pytest tests/unit -q` 292 passed；`md_format.py --check` 格式一致；`py_compile` 通过；README/handoff 本地 Markdown 链接全量解析无失效；`README.md:138` 与 `docs/handoff.md:17`/`docs/handoff.md:21` 的 4.0.0 双分支离线编译事实仍成立（固件源码本轮仅 build.sh 提示文案变化，与 Round 1 已验证的双分支编译一致）。
- 真机黑盒：按用户授权继续以离线证据验收；两条 AC 均可离线复验。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`README.md:123-124`/`README.md:138` 与 `docs/handoff.md:17`/`docs/handoff.md:21` 区分「4.0.0 双分支离线编译通过」与「未烧录 N16R8 实机、USB 枚举/绝对 HID/断链释放待验」；安装入口与 core 版本提示已一致；handoff 已完成项含 `scripts/agent_runtime.py`（t001 done），未完成项保留真机待验状态。
- AC-002：TICK-VALID，re_verified。`README.md:54` 链接 `src/testapp` 有效且含 `build.gradle.kts`（README/handoff 本地链接全量无失效）；`docs/handoff.md:8-9` 的 `main` + 40 位 SHA 可解析，`cat-file -e` 与 `merge-base --is-ancestor 2ba9a24... refs/heads/main` 通过（本轮测试亦断言该祖先关系）。

coverage = 2/2

verdict: PASS
