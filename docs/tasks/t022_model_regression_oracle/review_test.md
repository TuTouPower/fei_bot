# Task review t022（reviewer_focus: 测试）

- task：`t022_model_regression_oracle`
- spec：`docs/tasks/t022_model_regression_oracle/task.md`
- diff_anchor：`660bb1fca37d35af0d376fc8b437ccc80ed95dfe`
- target：`git diff 660bb1fca37d35af0d376fc8b437ccc80ed95dfe`
- round：1
- reviewed_at：2026-12-02T12:46:20+08:00

## Findings

### t022_test_f001 - 错误标题回复仍可能汇总为通过

- 严重度：important
- 锚点：AC-002，纯视觉场景核对返回结果。
- 位置：`tests/unit/test_e2e_regression.py:179`、`tests/e2e/run_regression.py:135`
- 问题：错误标题用例只覆盖不含「列表页」字样的回复。用同一离线入口复验，正确打开列表并回首页后，模型回复「列表页标题是『高级列表』」或「没看清列表页标题」均得到 `finished`，通过数为 1。
- 建议：规定纯视觉标题回复格式并核对实际作答。增加带正确标题字样的错误回复用例，断言回归失败。

### t022_test_f002 - 旧汇总测试移除后丢失混合场景聚合覆盖

- 严重度：important
- 锚点：行为缺陷，`--mode all` 应统计两个场景的独立结果。
- 位置：`tests/unit/test_e2e_regression.py:125`、`tests/unit/test_e2e_regression.py:227`、锚点中的 `test_run_scenarios_produces_structured_summary`
- 问题：旧测试断言同一份报告含一成功一失败。新测试全部各跑一个场景，若把 `run_scenarios` 的结果列表挪到循环内初始化，现有用例仍绿，实际的全量报告却只剩尾场景。
- 建议：复用离线入口跑 `all`，断言两条场景结果各自状态、模式与汇总计数。

### t022_test_f003 - 表单用例可补充输入下发成功但设备未产生效果

- 严重度：minor
- 锚点：AC-002，核对表单实际内容。
- 位置：`tests/unit/test_e2e_regression.py:77`、`tests/unit/test_e2e_regression.py:152`
- 问题：进入表单后，替身总将下发文本同步写入表单。有效和无效输入用例因此无法区分「校验输入动作中的文本」和「校验实际回读文本」这两种实现。现有实现确实读取窗口节点，现有用例已覆盖缺输入及错误值。
- 建议：增加一次发送精确文本但设备保留空白的用例，确认已下发输入且回归失败。

## 结论

- 改测方向复核：未就地修改旧断言。整体删除旧测试中仅凭 `finished` 判定纯视觉通过的语义合理，混合结果聚合覆盖尚需补回。
- 本轮新发现：3 条。
- 未进表的提示：离线系统边界替身保留实际动作编排、XML 解析与模型提示构造。手机锁屏，按用户授权离线复验。
- 总体判断：17 项现有离线用例均通过，错误标题复现和混合聚合覆盖缺口阻断本轮验收。
- 系统性 follow-up：无。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。复跑 `test_finish_without_actions_fails` 两种模式，及 `test_multi_step_requires_ordered_observed_outcomes` 中遗漏列表、错序与缺表单用例，均断言回归失败。
- AC-002：TICK-VOID，re_verified。离线用例验证窗口节点、表单文本、独立终态观察及真实 WorkBuddy 提示无控件提示，但标题错误且包含「列表页」字样时仍能通过，见 f001。

coverage = 2 / 2

reviewed_scope: 83b33d5a246bb463

verdict: FAIL

## Round 2 (2026-12-02T12:49:32+08:00)

### 前轮 finding 复核

- `t022_test_f001` 已消除。场景目标要求 `reply` 只填写页面标题，运行时为该场景保留实际回复，判据比较完整标题。复跑 `test_vision_only_requires_exact_title_in_explicit_reply`，含标题字样的错误回答、未读出标题与仅在 `thought` 写标题均失败。另从同一离线入口复验首轮原样回复「列表页标题是『高级列表』」及「没看清列表页标题」，均为 `oracle_failed`，准确标题通过。
- `t022_test_f002` 已消除。`test_all_modes_aggregate_pass_and_failure_independently` 同时执行两个场景，断言总数 2、各一成功与失败，并核对两项顺序、模式和状态。单场景运行时异常测试继续核对错误汇总。
- `t022_test_f003` 已消除。`test_multi_step_fails_if_device_does_not_apply_valid_input` 令设备替身不写回输入，断言正确文本已下发且验收仍报告缺少该表单值。

### 结论

- 改测方向复核：无。成功替身回复与更新后的纯视觉场景提示一致，新增负例验证上一轮出现的假绿。
- 本轮新发现：0 条。
- 未进表的提示：手机锁屏，使用用户授权的离线验证。
- 总体判断：离线场景 22 项通过，与运行时单测一起复跑共 49 项通过。
- 系统性 follow-up：无。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。两场景直接结束均得到 `oracle_failed`，多页遗漏列表、错序、缺表单均记录失败，全量运行保留各自结果。
- AC-002：TICK-VALID，re_verified。离线测试通过实际窗口解析和编排入口核对表单的精确写入、回首页、纯视觉标题及最终页，并断言实际构造的纯视觉模型提示不含控件提示。

coverage = 2 / 2

reviewed_scope: a38c99ec11aaebfd

verdict: PASS
