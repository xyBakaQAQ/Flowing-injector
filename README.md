# Flowing

Minecraft 1.21.8 (NeoForge) 热注入客户端。

## 环境要求

- Visual Studio 2022

> 构建时会用 vswhere 自动寻找 VS2022 安装位置；首次构建会自动把 vswhere 下载到 `tools/`。

## 构建

```bash
./gradlew build           # 构建 jar → build/libs/
./gradlew buildNative     # 构建 dll → build/native/
```

`buildNative` 会先执行 `checkNativeEnv` 检测编译环境（结果缓存在 `build/native/env.properties`，环境变化时删除该文件重新检测）。

## 使用

启动 NeoForge 游戏实例后：

```bash
cd build/native
flowing-injector.exe flowing.dll
```

注入器会自动扫描 Minecraft 进程，也可手动指定：`flowing-injector.exe <pid|进程名> flowing.dll`。诊断日志在游戏工作目录的 `flowing-agent.log`。

## Scaffold

在 ClickGUI 的 Player 分类开启 Scaffold，快捷栏或副手准备石头、木板等完整方块即可自动搭桥。默认开启静默转向、Silent 移动修复、自动选方块、边缘潜行和禁用冲刺。关闭后会恢复模块切换前的槽位；期间手动切换过槽位时保留你的选择。

设置分为 Placement、Rotation、Safety 三组。KeepY 保持开启时的搭桥高度，DelayTicks 控制两次放置之间额外等待的 tick 数；关闭 Rotations 后隐藏 MovementFix，需要自行瞄准支撑面。模块仅使用快捷栏和副手的完整、不会下落的方块。

转向固定使用 Normal：提前平滑转向，默认水平、垂直转速均为 30°/tick，TicksUntilReset 默认为 5 tick，目标消失后会保留转向再平滑回正。可调整转速、保留时间和回正阈值；关闭 Rotations 后隐藏全部转向设置。旧配置中的 RotationTiming 会被忽略。
