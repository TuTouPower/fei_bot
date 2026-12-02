---
pid: "p029"
slug: "template_cleanup_pyo_coverage"
status: "closed"
resolution: "resolved"
reason: "同步上游 1f786e5，补齐 .pyo 字节码分类和清理扫描回归断言。模板契约检查与清理测试 31/31 通过，同步事务已验收。"
fix_ref: "12ce489"
---
# p029 模板清理测试补 .pyo 断言

- 来源：t029 测试审阅 `t029_test_f001`（minor）
- 内容：`.repo_template/tests/test_repo_cleanup.py` 的 `test_pyd_native_extension_is_not_pycache` 只断言 `.pyc` 仍命中，未覆盖 `.pyo`。若 `classify` 的后缀表被改成只匹配 `.pyc`，现有 31 个用例仍全绿，`.pyo` 缓存分类会静默回归。建议在上游模板 `repo_template` 的同一用例补 `.venv/Lib/site-packages/pkg/mod.pyo` 并断言其进入 `collect(["pycache"])`，随下一次模板同步进入消费仓。消费仓不改 `.repo_template/tests/`。
- 处理：12ce489；resolution=resolved；reason=同步上游 1f786e5，补齐 .pyo 字节码分类和清理扫描回归断言。模板契约检查与清理测试 31/31 通过，同步事务已验收。
