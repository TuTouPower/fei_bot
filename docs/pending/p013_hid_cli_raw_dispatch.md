---
pid: "p013"
slug: "hid_cli_raw_dispatch"
status: "closed"
resolution: "transferred"
reason: "已由 t017 修复合入 main（task done），转办闭环"
fix_ref: "t017"
---
# p013 HID CLI 的 raw 参数覆盖子命令

- 来源：codex_review_fei_bot.txt（F017）
- 现象：raw 解析后把原始命令正文当成子命令，CLI 可能静默结束或走错分支。
- 影响：无法可靠发送原始命令。若正文恰与现有子命令重名，还可能意外走该子命令的逻辑。
- 根因：argparse 子解析器 dest 与 raw 位置参数都叫 command，main 也用同一字段分派并尝试读取正文。固件 README 另将 raw 写作未注册的 --raw 选项。
- 测试缺口：CLI 单测只覆盖 press-for。补 raw 正文与子命令同名、有空格等场景，断言只按 raw 分派且发送正文一次，核对文档命令。
- 线索：`.scratch/review_fei_bot/reproduce.py` 中 F017 探针直接调用 build_parser。
- 处理：t017；resolution=transferred；reason=已由 t017 修复合入 main（task done），转办闭环
