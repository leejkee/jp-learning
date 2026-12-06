# 日语语境学习 · M0

单 Activity 的 Kotlin / Compose Material 3 Android 工程。启动后屏幕中央显示「M0 调试首页」，供验证 APK 安装和启动。临时应用名为「日语语境学习」，debug 安装包名为 `dev.example.jpcontext.debug`。需求和开发基线见 [PRD.md](PRD.md) 和 [DEV.md](DEV.md)。

## Codex Cloud 初始化

在 Linux x86_64 环境的仓库根目录运行以下命令。运行初始化即接受 Google Android SDK 许可，请先阅读 [SDK 条款](https://developer.android.com/studio/terms)。Cloud 的 setup 命令可设为 `./scripts/setup-android.sh`。

```bash
./scripts/setup-android.sh
source .android-env/env.sh
./gradlew --no-daemon :app:lintDebug :app:testDebugUnitTest :app:assembleDebug
```

脚本可重复运行，复用现有 JDK 17 和 ANDROID_HOME；缺失时将工具安装在忽略提交的 .android-env 目录。新 shell 需要重新 source。需要 bash、curl、unzip、tar、sha256sum，以及对 Google Android SDK / Maven、Maven Central、Gradle Plugin Portal、Gradle 分发站、GitHub 及其下载重定向域名的 HTTPS 访问。使用代理时需让 curl 与 JVM 均能访问这些站点并信任代理证书。

| 组件 | 选定版本 |
|---|---|
| JDK | 17；Linux x64 回退包 Temurin 17.0.14+7 |
| SDK | min 26；compile / target 35；Build Tools 35.0.0 |
| Android Command-line Tools | 12.0（11076708），脚本校验官方压缩包 SHA-256 |
| Gradle / AGP | 8.9 / 8.7.3 |
| Kotlin / Compose 编译器插件 | 2.0.21 |
| Compose BOM | 2024.12.01 |

## 安装与验证

APK 位于 `app/build/outputs/apk/debug/app-debug.apk`。也可从通过的 GitHub Actions 运行下载 `debug-apk`，解压后在 Android 8.0 及以上设备安装。debug 签名由构建工具临时生成，不同环境构建的 APK 可能无法相互覆盖安装。

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -W -n dev.example.jpcontext.debug/dev.example.jpcontext.MainActivity
./gradlew :app:connectedDebugAndroidTest
```

JVM 测试检查 debug 包名隔离；设备测试启动 Activity 并断言占位文本可见。PR 和 main 推送触发 CI，编译、Lint、JVM 报告及 debug APK 保留七天。独立的 API 35 模拟器作业执行启动测试。正式包名与发布签名在后续里程碑确认。
