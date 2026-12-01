# QHIFI 开发指南

## 环境

使用 JDK 21、Android SDK 37.2、Build Tools 37.0.0、NDK `28.2.13676358` 和 CMake 3.22.1。设置 `ANDROID_HOME` 后，从 `kmp/` 运行仓库自带的 Gradle wrapper。Windows 使用 `.\gradlew.bat`。

| 路径 | 职责 |
| --- | --- |
| `kmp/core` | 播放控制器、插件、曲库、设置、歌词解析和胆味 DSP |
| `kmp/shared` | Compose/Miuix 界面和控制器状态桥 |
| `kmp/androidApp` | Android 宿主、Media3 系统输出、USB 独占、前台服务与 APK |
| `kmp/androidApp/src/main/cpp` | 用户态 UAC 驱动，通过 usbfs 传输音频 |
| `kmp/lyrics`、`kmp/tempera` | 歌词渲染和凝彩 |
| `kmp/desktopApp`、`kmp/desktopAudio` | 桌面开发与验证 |

[插件 ABI](plugins.md) · [插件安全模型](plugin-security.md) · [胆味 DSP 设计](tube-tone-plan.md) · [桌面构建](../kmp/README.md)

## 构建与测试

```sh
cd kmp
./gradlew :core:test :androidApp:testDebugUnitTest :androidApp:assembleDebug
./gradlew :androidApp:assemblePerf
```

APK 位于 `kmp/androidApp/build/outputs/apk/`。正式版包名为 `com.kc0ver.qhifi`，debug 和 perf 分别使用 `.debug` 与 `.perf` 后缀。Android 发布目标为 `arm64-v8a`。桌面开发需要先初始化上游子模块。

```sh
git submodule update --init --recursive
cd kmp
./gradlew :desktopApp:run -Pqplayer.dataDir=/tmp/qhifi-dev
```

USB 授权、独占抢占、拔线暂停、DAC 硬件音量和后台保活需要在 Android 真机连接 DAC 验证。桌面开发宿主用于检查共享界面和核心行为。

## 发布 Android APK

Gradle 读取 `QPLAYER_KEYSTORE`、`QPLAYER_STORE_PASSWORD`、`QPLAYER_KEY_ALIAS` 和 `QPLAYER_KEY_PASSWORD`。CI 从 `QPLAYER_KEYSTORE_BASE64` 解码签名文件。发布工作流从 tag 读取版本名并分配递增的版本号，APK 命名为 `QHIFI-v<版本>-hifi.apk`。同一包名的原位升级需要沿用原签名。

更新 [.github/release-notes.md](../.github/release-notes.md) 后，仅推送本次发布的 tag。开发调试可手动触发构建工作流，perf 产物保留在工作流中。

## 合并上游

`upstream` 指向 [TIMER-err/qplayer](https://github.com/TIMER-err/qplayer)。在主分支保留真实合并基，并核对 Android 宿主、发布配置、应用 ID 和 USB JNI 接口。若其他分支有未提交的工作，可在独立 worktree 中执行。

```sh
git fetch upstream
git merge upstream/master
cd kmp
./gradlew :core:test :androidApp:testDebugUnitTest :androidApp:assembleDebug
```
