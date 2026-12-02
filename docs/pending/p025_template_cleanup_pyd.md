---
pid: "p025"
slug: "template_cleanup_pyd"
status: "closed"
resolution: "resolved"
reason: "模板仓 61b6c11 已修复 .pyd 分类，随同步 9f56cc1 进入 .repo_template/scripts/repo_cleanup.py；t029 无需独立实施"
fix_ref: "9f56cc1"
---
# p025 模板清理器误将 .pyd 扩展模块归为缓存

- 来源：codex_review_fei_bot.txt（F031）
- 现象：repo_cleanup.classify 把 Windows Python 原生扩展 .pyd 分类为 pycache。
- 影响：普通扫描会进入未受保护的 .venv 或其他依赖目录，应用清单时可能误删可导入模块，破坏环境。本机只检查分类，未删除文件。
- 根因：.repo_template/scripts/repo_cleanup.py 将 .pyd 与字节码后缀 .pyc/.pyo 并列，普通扫描和 apply 共享这个结果。上游模板工具链缺陷，需在模板来源处处置。[Python Windows 扩展说明](https://docs.python.org/3.14/faq/windows.html#is-a-pyd-file-the-same-as-a-dll)
- 测试缺口：现有 cleanup 测试覆盖缓存命中与删除，缺 .pyd 保留用例。补无删除扫描测试，断言根目录和常见虚拟环境路径的 .pyd 均不进入 pycache 清单，.pyc/.pyo 正常分类。
- 线索：`.scratch/review_fei_bot/reproduce.py` 的 F031 探针直接读取分类结果。
- 处理：9f56cc1；resolution=resolved；reason=模板仓 61b6c11 已修复 .pyd 分类，随同步 9f56cc1 进入 .repo_template/scripts/repo_cleanup.py；t029 无需独立实施
