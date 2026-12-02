---
tid: "t012"
slug: "hid_command_integrity"
title: "HID 请求行与参数完整性"
status: "done"
branch: "t012_hid_command_integrity"
worktree: ""
review_level: "full"
review_limit: "6"
verify_limit: "5"
diff_anchor: "b4c8f7375997a224c58d6e8fd3dbef0bd86d4825"
spec_source_sha: "b4c8f7375997a224c58d6e8fd3dbef0bd86d4825"
depends_on: ""
conflicts_with: "t006"
note: "来源 p008; budget: review_limit: 5->6; 第 5 轮后新增 minor t012_test_f006，用户批准第 6 轮复审"
---

# Task 进展

front matter 只经 `task.py` 修改；reviewer 只写对应 `review_*.md`。

## 实施笔记

执行期记录关键步骤、决策、验证、阻塞和用户批准的新轮次上限。

创建期不预测实施步骤。只记有追溯价值的内容；无事项时写“无”。

- 先红：协议头不存在时 host 探针编译失败；`hid_client.MAX_REQUEST_BYTES` 缺失导致导入错误；客户端超限、ID 增长、空白保真、换行注入用例先红。
- 设计：把行累加、请求拆分与参数解析抽到 `src/firmware/hid_bridge/protocol.h` 纯逻辑层，固件与 host 端 native 探针共用同一实现。
- 固件：请求行（含请求 ID）上限 512 字节；超限整行丢弃并回复 `<id> err line too long`，不进入命令执行；数字参数必须数量正确、可解析且在范围内，`type` 取行剩余原文。
- 客户端：发送前按同一 512 字节上限拒绝，ID 位数增长计入长度；拒绝换行注入；文本尾随空格原样上行。
- 验证：194 项 Python 单测（新增固件协议 native 用例、真实 sketch 行为用例与客户端边界用例）、Python 语法、Android Debug 构建与 lint、模板契约 389 通过 / 1 跳过、两种鼠标模式固件编译。
- mutation：上限改 513、删除最少参数校验、`type` 去空白、删除客户端上限，四组均使对应用例判红。
- 测试 review 第 1 轮 FAIL：AC-001/002/003 只由 `protocol.h` 层与源码子串断言背书，未执行 `.ino` 的 `processLine`/`runCommand`。按规则撤回全部 AC。
- 修复：新增 Arduino host shim（`tests/unit/firmware_stubs/`）把真实 `hid_bridge.ino` 编译为 native，探针直接驱动字节循环与处理函数；覆盖 511/512/513 字节、不同 ID、超限无动作、`type` 空白保真、畸形参数无 HID 报告、合法 tap 的 move/press/release 顺序。
- mutation 复核：`type` 前去空白、忽略 overflow、上限改 513、删除最少参数校验，均使对应用例判红。
- 同步修复 code review minor：编译期绑定 `AbsMouse` 常量、删除解析层死默认值、超长行先过鉴权、移除未用头、`doctor_cmd` 不把可选 `arduino-cli` 列为前置。
- 第 3 轮测试 minor：HID 替身未记录键盘/Consumer 输出；已补齐并加断言，插入按键与 Consumer 调用的 mutation 判红。
- 第 4 轮测试 minor：`consumer.release` 未记录、`type` 正向用例丢弃鼠标报告；已补 `consumer_releases` 断言与 `type` 路径零报告断言，两个注入 mutation 均判红。
- 第 5 轮测试 minor：`valid_tap` 丢弃 `typed`；已补断言，`kTap` 注入 `keyboard.write` 的 mutation 判红。用户批准 review_limit 5→6 以做第 6 轮终审。
- 重新验证：194 项单测、两种鼠标模式固件编译、Android 构建与 lint、模板契约通过；重新打勾。

## Review 处置

每个结构化 finding 一行。`已修` 表示本 task 已修复；`遗留` 必须指向 `pNNN` 或 follow-up tid；`撤回` 必须写清理由。critical/important 未解决时不得 PASS。

### Round 1 (2026-12-02T10:20:00+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|
|t012_code_f001|minor|已修|超长行先过鉴权；能解析出 ID 时回 `<id> err line too long`，无 ID 时回无前缀错误且不断链|src/firmware/hid_bridge/hid_bridge.ino|
|t012_code_f002|minor|已修|删除解析层死默认值，默认时长与步长只在执行侧决定|src/firmware/hid_bridge/protocol.h|
|t012_code_f003|minor|已修|`static_assert` 绑定轴与相对位移常量，`movePaced` 复用步长上下限|src/firmware/hid_bridge/hid_bridge.ino|
|t012_code_f004|minor|已修|移除未使用的 `<climits>`|src/firmware/hid_bridge/protocol.h|
|t012_code_f005|minor|已修|`doctor_cmd` 只保留 `g++`，`arduino-cli` 仍是可选固件构建工具|docs/blueprint/testing.md|
|t012_test_f001|important|已修|新增 Arduino shim 与 sketch 探针，真实运行 `.ino` 字节循环和处理函数；超限、空白、畸形参数、合法 tap 均有行为断言|tests/unit/firmware_stubs/、tests/unit/firmware_sketch_probe.cpp、tests/unit/test_firmware_sketch.py|
|t012_test_f002|minor|已修|补 `\r` 注入拒绝用例|tests/unit/test_hid_client.py|

### Round 2 (2026-12-02T10:45:00+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|
|t012_test_f003|important|已修|删除全零报告过滤；超限、边界、畸形参数用例改为断言零 HID 报告，未鉴权断链只允许既有一次性安全释放；两个插入零报告的 mutation 均可判红|tests/unit/test_firmware_sketch.py|
|t012_code_f006|minor|已修|README 明确无 ID 超长行回裸 `err line too long`|src/firmware/hid_bridge/README.md|
|t012_code_f007|minor|已修|`doctor_cmd` 描述行不再把 `arduino-cli` 列为前置|docs/blueprint/testing.md|

### Round 3 (2026-12-02T11:05:00+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|
|t012_test_f004|minor|已修|HID 替身补记 `keyboard.press`/`releaseAll` 与 `consumer.press`；无输出场景断言零按键、零释放；插入按键/Consumer 的 mutation 判红|tests/unit/firmware_stubs/、tests/unit/firmware_sketch_probe.cpp、tests/unit/test_firmware_sketch.py|

### Round 4 (2026-12-02T11:20:00+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|
|t012_test_f005|minor|已修|stub 补记 `consumer.release`，探针输出并在无输出场景断言零释放；`type` 正向用例的鼠标报告不再用 `_` 丢弃；两个注入 mutation 均判红|tests/unit/firmware_stubs/、tests/unit/firmware_sketch_probe.cpp、tests/unit/test_firmware_sketch.py|

### Round 5 (2026-12-02T11:35:00+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|
|t012_test_f006|minor|已修|`valid_tap` 不再丢弃 `typed` 并断言为空；`kTap` 注入 `keyboard.write` 的 mutation 判红。用户批准将 review_limit 提到 6 以完成第 6 轮复审|tests/unit/test_firmware_sketch.py|

无 finding 时写“Round N 零 finding”。

## 收尾报告

### 验收与验证

- task：[`task.md`](task.md)
- 结果：全部满足
- 测试：194 项 Python 单测（含固件协议单元用例与真实 sketch native 用例）、Python 语法、Android Debug 构建与 lint、模板契约 389 通过 / 1 跳过、两种鼠标模式固件编译、Markdown 与 diff 检查通过。
- 黑盒：真机 `tests/e2e/test_testapp.py` 未执行（ADB 无设备）；固件协议由 host 端探针编译同一 `protocol.h` 覆盖，客户端边界由本地 TCP 替身覆盖。
- 黑盒补跑（2026-12-02，魅族 20 / Awake / commit `2dc0aa4`）：固件请求行长度与输入/数字命令边界属 ESP32 固件行为；本机无 HID 串口或桥接配置，`test_testapp.py` 无对应用例，未运行真机 HID 探针。设备基线见 t009 全量 11/11 通过；AC 由 host 端真实 `.ino` 探针覆盖。
- review：共 6 轮（用户批准 5→6）。第 1 轮测试 FAIL（AC 缺真实 `.ino` 执行证据），修复后逐轮收敛；第 6 轮代码与测试均 PASS（`ef624549583e7cdd`），零 finding，AC 全部 TICK-VALID。
- AC 判定：见 `task.md` 行内打勾

### 结果摘要

- 固件与客户端共用 512 字节请求行上限；超限、缺失/非法/越界参数显式失败且不进入 HID 执行；`type` 文本空白保真。
- 遗留：真机 USB HID 行为验证依赖设备恢复，已记录在实施笔记。

### 长期文档闭环

在 active spec 的 front matter `tasks` 清单中登记当前 tid（`task.py specs list --json`）；无长期 spec 变更时写 `- specs_index: not_applicable: 具体原因`。正式 spike 须有 report、现存 finding、采纳结论、后续 tid 或无需后续理由；finish 会检查这些引用。

- specs_index: not_applicable: 本仓无关联长期 spec；已更新固件 README、架构数据流与测试门禁说明。
