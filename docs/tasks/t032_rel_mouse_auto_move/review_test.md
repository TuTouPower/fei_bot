# Task review t032（reviewer_focus: 测试）

- task：`t032_rel_mouse_auto_move`
- spec：`docs/tasks/t032_rel_mouse_auto_move/task.md`
- diff_anchor：`ae6e8a3fe4494763f8884de770d8b8cdf85009dd`
- target：`git diff ae6e8a3fe4494763f8884de770d8b8cdf85009dd`
- round：1
- reviewed_at：2026-12-02T22:13:00+08:00

reviewed_scope: c4240616c43826fd

## Findings

无。

## 结论

- 改测方向复核：无「迁就实现」的改测。`tests/unit/test_e2e_agent.py` 中删除的 2 条旧测试（`test_hid_gestures_relative_mode_fails_before_any_gesture`、`test_mode_compatibility_is_documented_in_readmes_and_architecture`）均源自 `t016`“拒绝 `rel` 模式”的旧规格；本 task 规格明确将其替换为支持 `status.mode=rel` 自动移动，按规范整体删除失效旧测试并新增 `test_hid_gestures_relative_mode_executes_tap_long_press_and_swipe`、`test_hid_gestures_relative_mode_cleans_up_on_error_and_rehomes_next`、`test_hid_gestures_relative_mode_executes_execute_action_input_text` 与 `test_relative_and_absolute_mode_compatibility_documented` 等测试；既有 `abs` 与未知/缺失模式回归测试原样保留且通过。
- 本轮新发现：0 条
- 未进表的提示：可选覆盖扩展——1）`tests/unit/test_hid_client.py` 当前经 `FakeFirmwareServer` 测了 `hid_client.main()` 的 `rel`/`abs` 下 `tap` 与 `{"mode": "unknown"}`，可按需补测 CLI `swipe`/`hold` 子命令及 `{}` 缺失 `mode`；2）`test_relative_pointer_hold_and_diagonal_swipe` 与 `test_hid_gestures_relative_mode_executes_tap_long_press_and_swipe` 中的 `swipe` 均从上一个手势停留的 `(500, 500)` 发起，正向路径中从不同起点坐标先移动再按住滑动与 `swipe` 终点超界钳位可再补独立用例；3）`DEFAULT_REL_GAIN` 默认值路径、`parse_screen_size` 非法参数及 `hold` 在 `release` 阶段失败的清理分支可酌情补充。
- 总体判断：测试通过 `FakeFirmwareServer`、真实 `RelativePointer`、`HidGestures` 与 `agent_runtime_action.execute_action` 触达生产逻辑，仅在硬件与时钟边界使用替身，未发现危险模式或 AC 覆盖缺失；独立运行 `pytest -q tests/unit/test_hid_client.py tests/unit/test_e2e_agent.py tests/unit/test_docs_consistency.py tests/unit/test_e2e_regression.py` 133 项全过，判定 PASS。
- 系统性 follow-up：无

### AC 复验方式

- AC-001：TICK-VALID，re_verified。已独立复跑 133 项单测全过，并查证 `tests/unit/test_hid_client.py:492-534,626-667` 与 `tests/unit/test_e2e_agent.py:913-944,996-1024` 覆盖 `RelativePointer` / CLI / `HidGestures` 在 `status.mode=rel` 下归零分块移动、`click` 点击及 `execute_action` `input_text` 聚焦点击。
- AC-002：TICK-VALID，re_verified。已独立复跑并查证 `tests/unit/test_hid_client.py:508-514,536-558` 与 `tests/unit/test_e2e_agent.py:913-944` 覆盖相对模式下 `hold`/`long_press`、对角与轴向 `swipe` 先移至起点按住再滑至终点释放及坐标钳位。
- AC-003：TICK-VALID，trust_prior。依赖魅族 20 真实蓝牙鼠标光标渲染与屏幕控件命中，离线单测无法独立复验；采信 `docs/tasks/t032_rel_mouse_auto_move/task.md` 未知契约清单及 `progress.md` 记录的魅族 20 + BLE HID 固件实测（CLI `tap`/`type`/`swipe`/`hold` 与 `AgentRuntime` 4 步打开表单输入 `Fei99` 均命中，且 `blackbox_verify` 11/11 通过）。
- AC-004：TICK-VALID，re_verified。已独立复跑并查证 `tests/unit/test_hid_client.py:560-624` 与 `tests/unit/test_e2e_agent.py:946-974` 覆盖蓝牙不可用/断连报错释放 `press`、重置坐标原点使下次重新归零，以及校准超限拒绝执行后续 `click`。
- AC-005：TICK-VALID，re_verified。已独立复跑并查证 `tests/unit/test_hid_client.py:669-715` 与 `tests/unit/test_e2e_agent.py:406-445` 覆盖 `status.mode=abs` 下既有 `tap`/`hold`/`swipe` 行为不变及未知/缺失 `mode` 拒绝启动。

coverage = 4 / 5

verdict: PASS

## Round 2 (2026-12-02T22:25:14+08:00)

- task：`t032_rel_mouse_auto_move`
- spec：`docs/tasks/t032_rel_mouse_auto_move/task.md`
- diff_anchor：`ae6e8a3fe4494763f8884de770d8b8cdf85009dd`
- target：`git diff ae6e8a3fe4494763f8884de770d8b8cdf85009dd`
- round：2
- reviewed_at：2026-12-02T22:25:14+08:00

reviewed_scope: 69dd3dbeec9ed680

### Findings

无。

### 结论

- 前轮 finding 复核：Round 1 测试评审为 0 条 finding；本轮核查 Round 1 之后随代码修复新增的 3 处测试覆盖（`tests/unit/test_hid_client.py:625-638` 亚步长残差超自定义容差拒绝 `click`、`tests/unit/test_hid_client.py:641-660` `hold` 发送 `press` 失败不误发 `release` 并重置原点、`tests/unit/test_hid_client.py:754-774` CLI 收到非字典 JSON `[]` 拒绝未知模式），均真实触达 `scripts/hid_client.py` 生产逻辑，无假绿或弱化断言。
- 改测方向复核：无「迁就实现」的改测。`tests/unit/test_e2e_agent.py` 整体删除的 2 条 `t016` 旧测试（`test_hid_gestures_relative_mode_fails_before_any_gesture`、`test_mode_compatibility_is_documented_in_readmes_and_architecture`）对应被本 task 取代的旧规格，已在同文件以 4 条覆盖 `rel` 模式与新文档契约的新测试替代；`abs` 与未知/缺失 `mode` 回归测试及 Round 1 新增测试均未就地篡改预期。
- 本轮新发现：0 条
- 未进表的提示：可选覆盖扩展——1）`tests/unit/test_hid_client.py:641-660` 以 `pointer._cursor_counts is None` 辅证原点重置，可按需像 `test_relative_pointer_error_releases_held_button_and_invalidates_origin` 一样追加后续 `tap` 验证实际重新 `home`，并可补充 `swipe` 在 `press` 阶段失败及 `hold`/`swipe` 在 `release` 阶段失败的分支；2）CLI `swipe`/`hold` 子命令、`{}` 缺失 `mode`、`DEFAULT_REL_GAIN` 默认值路径及 `parse_screen_size` 非法输入可酌情补充。
- 总体判断：相对 `ae6e8a3fe4494763f8884de770d8b8cdf85009dd` 的测试改动均通过真实生产逻辑（`FakeFirmwareServer` + `hid_client.main()`、`RelativePointer`、`HidGestures`、`agent_runtime_action.execute_action`）验证，仅在硬件与时钟边界使用替身，未发现危险模式或 AC 覆盖缺失；独立运行 `pytest -q --basetemp .scratch/t032_r2_test_review tests/unit/test_hid_client.py tests/unit/test_e2e_agent.py tests/unit/test_docs_consistency.py tests/unit/test_e2e_regression.py` 134 项全过，判定 PASS。
- 系统性 follow-up：无

#### AC 复验方式

- AC-001：TICK-VALID，re_verified。已独立复跑 134 项单测全过，并查证 `tests/unit/test_hid_client.py:492-533,663-703` 与 `tests/unit/test_e2e_agent.py:913-943,996-1024` 覆盖 `RelativePointer`、CLI `tap` 与 `HidGestures`/`execute_action` 在 `status.mode=rel` 下归零分块移动、点击及 `input_text` 前置聚焦点击。
- AC-002：TICK-VALID，re_verified。已独立复跑并查证 `tests/unit/test_hid_client.py:508-514,536-557` 与 `tests/unit/test_e2e_agent.py:923-943` 覆盖相对模式下 `hold`/`long_press` 与 `swipe` 先移至起点按住、滑至终点释放及归一化坐标钳位。
- AC-003：TICK-VALID，trust_prior。依赖魅族 20 真实蓝牙鼠标光标渲染、系统指针加速映射及屏幕控件命中效果，离线无法独立复验；采信 `docs/tasks/t032_rel_mouse_auto_move/task.md` 未知契约清单及 `progress.md` 记录的魅族 20 + 独立供电 ESP32-S3 BLE HID 真机实测结果。
- AC-004：TICK-VALID，re_verified。已独立复跑并查证 `tests/unit/test_hid_client.py:560-660` 与 `tests/unit/test_e2e_agent.py:946-973` 覆盖蓝牙不可用/断连报错释放按住并重置原点（含 `press` 阶段失败不误发 `release`）及校准超限（含亚步长残差超自定义容差）拒绝执行 `click`。
- AC-005：TICK-VALID，re_verified。已独立复跑并查证 `tests/unit/test_hid_client.py:706-774` 与 `tests/unit/test_e2e_agent.py:406-445` 覆盖 `status.mode=abs` 下既有 `tap`/`hold`/`swipe` 行为不变及未知、缺失或非字典 `status` 拒绝启动。

coverage = 4 / 5

verdict: PASS
