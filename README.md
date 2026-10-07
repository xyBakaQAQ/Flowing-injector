# Flowing

Minecraft 1.21.8 (NeoForge) 热注入客户端。

## 环境要求

- Visual Studio 2022

> 构建时会用 vswhere 自动寻找 VS2022 安装位置；首次构建会自动把 vswhere 下载到 `tools/`。

## 构建

```bash
./gradlew build           # 构建热注入 jar → build/native/flowing-agent.jar
./gradlew buildNative     # 构建 dll → build/native/
```

`buildNative` 会先执行 `checkNativeEnv` 检测编译环境（结果缓存在 `build/native/env.properties`，环境变化时删除该文件重新检测）。

开发环境可用 `runClient` 启动 NeoForge，再执行热注入。

## 使用

启动 NeoForge 游戏实例后：

```bash
cd build/native
flowing-injector.exe flowing.dll
```

注入器会自动扫描 Minecraft 进程，也可手动指定：`flowing-injector.exe <pid|进程名> flowing.dll`。诊断日志在游戏工作目录的 `flowing-agent.log`。

## 工具包结构

`src/main/java/com/xybakaqaq/flowing/utils` 按职责划分，新增工具放入对应子包：

| 子包 | 职责 |
| --- | --- |
| `combat` | 战斗目标筛选、目标状态与 JumpReset 状态 |
| `movement` | 移动输入、延后动作队列与 Speed 碰撞预测 |
| `input` | 物理按键读取 |
| `inventory` | 物品分类与比较、整套护甲评估、背包选择计划与工具选择 |
| `render` | 绘制工具与 HUD 拖拽状态 |
| `scaffold` | 搭桥几何、路径预测、放置搜索与专用旋转状态 |
| `rotations` | 通用旋转计算、管理与运行时回调 |
| `system` | 文件日志与系统窗口标题读取 |
