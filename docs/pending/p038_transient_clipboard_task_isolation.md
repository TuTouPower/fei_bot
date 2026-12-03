---
pid: "p038"
slug: "transient_clipboard_task_isolation"
status: "closed"
resolution: "resolved"
reason: "在 AndroidManifest.xml 为 TransientClipboardActivity 声明独立空 taskAffinity、singleInstance 与 noHistory，并在 AndroidClipboardWriter 与关闭路径禁用切换动画；Android 全量单测/构建/Lint 门禁全绿，魅族 20 真机保留 AgentSettingsActivity 后台栈并开启微信输入法时实测 exec:paste 500 181 Alice 你好 保持前台不漂移且精准粘贴 Alice 你好"
fix_ref: "main"
---
# p038 TransientClipboardActivity 未隔离任务栈导致粘贴拉起主界面

- 现象：魅族 20 真机执行剪贴板 + 鼠标长按粘贴（`MOUSE_PASTE_MENU`）时，若 `com.aifei.agent` 后台任务栈中已打开过 `MainActivity` 或 `AgentSettingsActivity`，拉起 `TransientClipboardActivity` 会把 `AI 飞取屏` 自身任务栈拉回前台覆盖目标 App，关闭后停留在 `AI 飞取屏` 页面，导致目标 App 粘贴落空或误贴到自身页面。
- 影响：端侧免键盘输入第 2 级剪贴板粘贴路由（WebView、自定义输入框等不支持 `ACTION_SET_TEXT` 的全部场景）；已扫 `AndroidManifest.xml` 无其他瞬态透明 Activity。
- 根因：`src/app/src/main/AndroidManifest.xml` 中 `TransientClipboardActivity` 仅声明 `excludeFromRecents="true"`，未声明独立 `android:taskAffinity=""`、`android:launchMode="singleInstance"` 与 `android:noHistory="true"`；`AndroidClipboardWriter` 以 `FLAG_ACTIVITY_NEW_TASK` 启动时复用宿主包默认任务栈。已扫全仓无同类瞬态 Activity。
- 测试缺口：`AndroidTextSinksTest` 仅直接驱动 `Robolectric.buildActivity(TransientClipboardActivity)` 校验剪贴板写入与超时清理，未断言清单任务栈隔离属性及 `AndroidClipboardWriter` 启动 Intent 标志。
- 线索：2026-12-03 魅族 20 真机 `exec:paste 500 181 Alice 你好` 复现（前台从 `com.aifei.testapp` 切回 `com.aifei.agent/.ui.AgentSettingsActivity` 与 `MainActivity`）。
- 处理：main；resolution=resolved；reason=在 AndroidManifest.xml 为 TransientClipboardActivity 声明独立空 taskAffinity、singleInstance 与 noHistory，并在 AndroidClipboardWriter 与关闭路径禁用切换动画；Android 全量单测/构建/Lint 门禁全绿，魅族 20 真机保留 AgentSettingsActivity 后台栈并开启微信输入法时实测 exec:paste 500 181 Alice 你好 保持前台不漂移且精准粘贴 Alice 你好
