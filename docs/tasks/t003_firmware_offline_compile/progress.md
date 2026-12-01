---
tid: "t003"
slug: "firmware_offline_compile"
title: "打通 ESP32 固件离线双分支编译与协议边界单测"
status: "done"
branch: "t003_firmware_offline_compile"
worktree: ""
review_level: "single"
review_limit: "5"
verify_limit: "5"
diff_anchor: "57f3c36fbc16da360346497e6709ea0a3611be73"
spec_source_sha: "57f3c36fbc16da360346497e6709ea0a3611be73"
depends_on: ""
conflicts_with: ""
note: ""
---

# Task 进展

front matter 只经 `task.py` 修改；reviewer 只写对应 `review_*.md`。

## 实施笔记

执行期记录关键步骤、决策、验证、阻塞和用户批准的新轮次上限。

创建期不预测实施步骤。只记有追溯价值的内容；无事项时写“无”。

- `UNVERIFIED-SPIKE` 验证：通过 Homebrew 安装 `arduino-cli` 1.6.0，并使用本地代理 `http://127.0.0.1:7890` 成功安装 `esp32:esp32@4.0.0` core。
- 编译修复：
    1. `esp32:esp32@4.0.0` core 下 `esp32s3` 的 `PartitionScheme=default_16MB` 已不可用，将 `src/firmware/build.sh` 与 `src/firmware/hid_bridge/README.md` 的 16M 分区方案更新为 `PartitionScheme=app3M_fat9M_16MB`。
    2. `src/firmware/hid_bridge/hid_bridge.ino` 在 `USE_ABS_MOUSE=1` 分支未引入 `USBHIDMouse.h`，导致 `MOUSE_LEFT` 未声明；将 `#include <USBHIDMouse.h>` 移至条件编译前，并清理重复引入。
- 验证：使用临时 `secrets.h` 分别执行 `USE_ABS_MOUSE=1 ./src/firmware/build.sh` 与 `USE_ABS_MOUSE=0 ./src/firmware/build.sh`，均退出码 0 并产出 `.bin`，验证后已删除临时 `secrets.h` 与 `build/` 产物。
- 单元测试：在 `tests/unit/test_hid_client.py` 保留原有 6 条测试并新增 7 条离线协议一致性与边界单测（覆盖 `hello` 鉴权成功/失败、请求编号与异步 `status`/`warn` 干扰过滤、`tap`/`swipe`/`hold`/`type`/`key`/`reset`/`back`/`home`/`status`/`press-for` 报文格式、错误回复与断线处理、`bridge_config` 校验）。
- 门禁：`pytest tests/unit -q`（23 passed）、`python3 -m py_compile`、`pytest .repo_template/tests -q -m contract`（389 passed, 1 skipped）均通过；`docs/blueprint/testing.md` 已补充固件可选构建说明。
- 黑盒不适用原因：无 ESP32-S3 实体硬件与 Android USB 连线，且不涉及 Android 真机回归（`tests/e2e/test_testapp.py`），以双分支离线编译与协议边界单测作为替代验收。

## Review 处置

每个结构化 finding 一行。`已修` 表示本 task 已修复；`遗留` 必须指向 `pNNN` 或 follow-up tid；`撤回` 必须写清理由。critical/important 未解决时不得 PASS。

### Round 1 (2026-12-02T02:59:44+08:00)

Round 1 零 finding（`reviewed_scope: 9f26df9fbcf25823`，`coverage: 3 / 3`）。

## 收尾报告

### 验收与验证

- task：[`task.md`](task.md)
- 结果：全部满足
- 测试：`USE_ABS_MOUSE=1 ./src/firmware/build.sh`（exit 0，1088480 bytes）与 `USE_ABS_MOUSE=0 ./src/firmware/build.sh`（exit 0，1088008 bytes）；`python3 -m py_compile scripts/*.py tests/e2e/*.py tests/unit/*.py` 通过；`pytest tests/unit -q`（23 passed）；`pytest .repo_template/tests -q -m contract`（389 passed, 1 skipped）
- 黑盒：不适用（无 ESP32-S3 实体硬件与真机连接，按 `task.md` 有意不测与可测试性声明，以双分支离线编译和本地 TCP loopback 协议单测替代验收）
- review：PASS（single 级 Round 1 零 finding，`reviewed_scope: 9f26df9fbcf25823`，AC-001/002/003 全部 `TICK-VALID`）

### 结果摘要

- 完成 ESP32-S3 固件 `USE_ABS_MOUSE=1/0` 双分支离线编译修复与验证，并补充 `tests/unit/test_hid_client.py` 协议一致性与边界单测（23 passed）。

### 长期文档闭环

- specs_index: not_applicable: 本 task 无关联 active spec（`task.md` 关联 spec 为无，`task.py specs list --json` 返回 `[]`）。
