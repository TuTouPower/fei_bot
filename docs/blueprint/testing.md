# 测试

本项目是 Android + Python 工具链项目，门禁覆盖 Gradle 构建与 lint、Python 脚本语法、模板契约测试，以及真机能力回归。章节名 `verification_policy` / `verification_notes` / `doctor_cmd` / `test_cmd` / `blackbox_verify` 是机械锚点，不得改名；每个门禁章节只允许一个 bash 代码块。

## verification_policy

project_configured

## verification_notes

固件协议改动另需本地 `secrets.h` 并用 `./src/firmware/build.sh` 编译两种鼠标模式（需 `arduino-cli`），该步不进日常 `test_cmd`。验证范围：Android 模块（`:app` 与 `:testapp`）的 Debug 构建与 lint；`scripts/` 下 Python 脚本的可编译性；HID 固件协议头的 host 端 native 测试（`g++`）；模板自带的 contract 测试；解锁状态下魅族 20 的 `tests/e2e/test_testapp.py` 真机能力回归。黑盒验证需要真机与 ADB 授权，不作为普通日常门禁；未接真机时用 `test_cmd` 的静态与构建检查作为验收。

## doctor_cmd

环境前置检查：JDK 17、Android SDK、Python 3.14.7、pytest 与 `g++` 可用。

```bash
test -n "$JAVA_HOME" && test -x "$JAVA_HOME/bin/javac"
test -n "$ANDROID_HOME" && test -d "$ANDROID_HOME/platforms"
python3 -c 'import sys; sys.exit(0 if sys.version_info >= (3, 14, 7) else "需要 Python 3.14.7+")'
pytest .repo_template/tests --collect-only -q -m contract
command -v md_kx
command -v g++
```

## test_cmd

日常门禁：Python 语法、Gradle 构建与 lint、模板契约测试。

```bash
python3 -m py_compile scripts/*.py tests/e2e/*.py
pytest tests/unit -q
JAVA_HOME="/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home" ANDROID_HOME="/opt/homebrew/share/android-commandlinetools" ./src/gradlew -p src assembleDebug lintDebug --console=plain
pytest .repo_template/tests -q -m contract
```

## blackbox_verify

真机能力回归：需要魅族 20 解锁并通过 ADB 连接，逐项验证测试 App 的 11 类能力。

`test_testapp.py --only <名称片段>` 按用例名称筛选。无匹配时在连接 ADB 前报告错误并以退出码 2 结束。有匹配时汇总选中、执行、通过和失败数量。用例启动失败也计入已执行及失败，有失败时退出码为 1，全部通过时为 0。

```bash
adb get-state
python3 tests/e2e/test_testapp.py
```

## Schema / codegen 验证

无 schema、migration 或 codegen。

## 门禁类别清单

|类别|本项目覆盖|
|---|---|
|单元测试|`pytest tests/unit -q` 覆盖坐标换算、鉴权与动作解析；`pytest .repo_template/tests -q -m contract` 覆盖模板契约|
|静态检查|`./src/gradlew -p src lintDebug` 与 `python3 -m py_compile`|
|构建|`./src/gradlew -p src assembleDebug`|
|固件构建（可选）|需本机 `arduino-cli`、`esp32:esp32` core 与临时 `secrets.h`：`USE_ABS_MOUSE=1 ./src/firmware/build.sh`、`USE_ABS_MOUSE=0 ./src/firmware/build.sh`|
|真机回归|`python3 tests/e2e/test_testapp.py`（11 类能力）与 `python3 tests/e2e/run_regression.py --mode all`（多步长任务/纯视觉，需解锁设备）|
