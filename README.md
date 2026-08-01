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
