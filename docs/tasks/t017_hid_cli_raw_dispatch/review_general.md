# Task review t017（reviewer_focus: 通用）

- task：`t017_hid_cli_raw_dispatch`
- spec：`docs/tasks/t017_hid_cli_raw_dispatch/task.md`
- diff_anchor：`265b67452580fd97416710e1afa96c52558043db`
- target：`git diff 265b67452580fd97416710e1afa96c52558043db`
- round：1
- reviewed_at：2026-12-02T11:26:00+08:00

reviewed_scope: c9f30968d598c2d0

## Findings

|id|严重度|位置|摘要|
|---|---|---|---|
|t017_gen_f001|minor|`tests/unit/test_hid_client.py:364-373`|README 示例用例硬编码 argv，未从 README 抽取示例；示例被改成不可解析形式仍绿|

### t017_gen_f001 - README raw 示例用例未绑定文档实际示例文本

- 严重度：minor
- 锚点：AC-002（固件 README 的 raw 示例可由实际 CLI 解析）的测试保真度不足，非当前行为缺陷
- 位置：`tests/unit/test_hid_client.py:368-373`，对照 `src/firmware/hid_bridge/README.md:106`
- 问题：用例只断言 README 含通用片段 `python3 scripts/hid_client.py raw "..."`，随后用**硬编码** argv `["raw", "hold 500 500 650"]` 调用 `build_parser()`，没有从 README 读取或解析具体示例行。仓库外副本实测 mutation：把 README 示例从 `raw "hold 500 500 650"` 改为未加引号的 `raw hold 500 500 650`（真实 shell 下 argparse 会报 `unrecognized arguments`），`pytest tests/unit/test_hid_client.py -q` 仍 23 passed。当前 README 示例本身正确，故不构成 AC 违反，仅说明该用例无法守护 AC-002 的"示例可解析"属性。
- 建议：从 README 中正则抽取示例行（如 `raw ` 后的引号参数），剥离 `python3 scripts/hid_client.py` 前缀后直接喂给 `build_parser().parse_args()`；或断言完整示例字符串并解析抽取结果，使示例文本变更即触达断言。

## 结论

- 前轮 finding 复核（Round N≥2 才写）：本轮为首轮，无前轮。
- 本轮新发现：1 条（minor）
- 未进表的提示：raw 正文以 `-` 开头（如 `raw "-1 2"`）会被 argparse 当作选项而报错；固件命令均以字母开头，属范围外观察，不判 finding。改动面为 5 文件 +94/−16，规模正常。
- 总体判断：修复真实且最小化——`raw.add_argument("raw_text")` 不再覆盖子解析器 `dest=command`，分派按 `args.command == "raw"` 发送 `args.raw_text` 一次，回退该改动使 4 项新用例外全红，仅剩 1 条 minor 文档测试保真度问题，可 PASS。
- 系统性 follow-up：无

### AC 复验方式

- AC-001：TICK-VALID，re_verified。仓库外副本把位置参数改回 `command` 并发送 `args.command` 后 3 项 CLI 用例全红；带空格（`tap 500 500`）、与子命令同名（`status`）、内部空白保真（`type  two  spaces `）都断言 `received_lines == ["hello cli-tok", "1 <原文>"]`，重复发送 mutation 亦使 3 项用例全红，证明按原文仅发送一次且不经其它分支。
- AC-002：TICK-VALID，re_verified。`README.md:106` 示例 `python3 scripts/hid_client.py raw "hold 500 500 650"` 以该 argv 实测 `build_parser().parse_args(["raw", "hold 500 500 650"])` 解析成功（`command=raw`、`raw_text=hold 500 500 650`）；用例保真度不足另见 f001，不影响示例当前可用。

coverage = 2/2

verdict: PASS

## Round 2 (2026-12-02T11:23:00+08:00)

- round：2
- reviewed_at：2026-12-02T11:23:00+08:00
- diff_anchor：`265b67452580fd97416710e1afa96c52558043db`
- target：`git diff 265b67452580fd97416710e1afa96c52558043db`（工作区全量，含未跟踪文件核查）

reviewed_scope: cb94d59c5de385ae

### 前轮 finding 复核

- `t017_gen_f001`：已消除。`tests/unit/test_hid_client.py:365-378` 现用正则 `python3 scripts/hid_client\.py raw "([^"]+)"` 从 `src/firmware/hid_bridge/README.md` 抽取具体正文，过滤掉通用占位 `...` 后取首个带空格正文，交给真实 `hid_client.build_parser().parse_args(["raw", body])` 解析，并断言 `args.command == "raw"` 与 `args.raw_text == body`。仓库外副本 mutation 复验：把 README 示例改为未加引号的 `raw hold 500 500 650` → 1 failed；删除该具体示例仅留 `raw "..."` → 1 failed；原硬编码 argv 的假绿路径已不存在。上次建议的「从 README 抽取示例喂 parser」已落地。

### Findings

本轮新发现：0 条。零 finding，diff 未见新缺陷。

### 结论

- 前轮 finding 复核（Round N≥2 才写）：`t017_gen_f001` 已消除（证据见上，README 示例去引号或删除均判红）。
- 本轮新发现：0 条
- 未进表的提示：
    - `tests/unit/test_hid_client.py:373` 的 `" " in body` 过滤要求示例正文含空格；当前 README `hold 500 500 650` 满足。若未来把唯一示例改成合法单 token 正文（如 `raw "reset"`），用例会假红，需同步放宽过滤，属测试结构约束，非当前缺陷。
    - raw 正文以 `-` 开头（如 `raw "-1 2"`）仍会被 argparse 当选项报错，固件命令均以字母开头，属范围外观察，与上轮一致。
    - 改动面 5 文件 +102/−18，规模正常。
- 总体判断：f001 修复真实闭环，AC-001/002 由真实 CLI 路径与 README 实文双双覆盖；249 项单测通过，其它子命令无回归，PASS。
- 系统性 follow-up：无

### AC 复验方式

- AC-001：TICK-VALID，re_verified。仓库外副本上把 raw 位置参数改回 `command` 并发送 `args.command`（复现原 bug）→ 4 failed；仅重复发送一次改为发送两次 → 3 failed；带空格（`tap 500 500`）、与子命令同名（`status`）、内部空白保真（`type  two  spaces `）三项均断言 `server.received_lines == ["hello cli-tok", "1 <原文>"]`，经真实 `hid_client.main()` + 本地 TCP 替身验证按原文仅发一次且不走其它分支。
- AC-002：TICK-VALID，re_verified。用例从 `README.md:106` 正则抽取 `hold 500 500 650` 交给真实 parser 解析成功；仓库外副本把该示例去引号或整体删除均使用例判红，示例与测试已绑定。

coverage = 2/2

verdict: PASS
