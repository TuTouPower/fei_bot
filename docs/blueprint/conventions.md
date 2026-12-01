# 约定

## 目录

- 源码、固件、Gradle 工程全部在 `src/`；仓库根只放文档、配置与模板资产。
- 项目脚本在 `scripts/`，不放进 `src/`。
- 文档按模板写权：需求在 `docs/specs/`，task 在 `docs/tasks/`，交接在 `docs/handoff.md`。

## Kotlin / Android

- 缩进 4 空格，不用 tab。
- 文件名 `snake_case`，类名 `PascalCase`，常量 `UPPER_SNAKE`。
- 不打日志调试；需要诊断时用 `Log` 并带固定 tag。
- 测试 App 的输入框设 `importantForAutofill="no"`，避免密码管理器遮挡自动化。

## Python

- 缩进 4 空格。
- 脚本入口用 `argparse`，错误走非零退出并打印原因。
- 库路径不用 `print` 调试，改用 `logging`。
- 路径基于 `Path(__file__).resolve().parent` 推导，不写死绝对路径。

## 文档

- 非归档 Markdown 用 `md_kx` 格式化，表用 `compact`。
- 提交前跑 `python3 .repo_template/scripts/md_format.py --changed`。
- 时间戳用 ISO 8601 带时区。

## Git

- 每个 task 一个实现 commit，创建期与状态维护分开。
- 不提交 `local.properties`、`secrets.h`、构建产物与 `.gradle/`。
- 用户没有明确要求时，不自动提交或推送。
