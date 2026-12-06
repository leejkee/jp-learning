# 日语语境学习 · M2

单 Activity 的 Kotlin / Compose Material 3 Android 工程。M2 可以使用固定分析样例在本地走完文本预览、保存、假名学习和复习。临时应用名为「日语语境学习」，debug 安装包名为 `dev.example.jpcontext.debug`。需求和开发基线见 [PRD.md](PRD.md) 和 [DEV.md](DEV.md)。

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

JVM 测试覆盖假名、抽样、复习与固定样例；API 35 模拟器运行 Room 和 Compose 端到端测试。PR 和 main 推送触发 CI，编译、Lint、JVM 报告及 debug APK 保留七天。正式包名与发布签名在后续里程碑确认。


## 手机体验

1. 在「导入」选择「カノン / カメラ」，点击「分析并预览」。也可以复制这两条日文，用应用内「粘贴日文」按钮导入。同一句每次独立粘贴并确认才会增加一条记录。
2. 看完中英译文，按需要取消勾选某句或修订译文，再点「保存所选句子」。知识库可按原文或译文搜索，也可查看详情、修订译文和删除。
3. 打开「假名」，切换「片假名」，点「カ」。例句默认只显示原文。可以展开罗马音、选择中文或英文、查看详情或手动刷新。只有一条匹配时，刷新会保留当前显示。
4. 打开「复习」并开始。输入高亮假名的罗马音，也可主动揭晓。提交后显示答案及译文，结束后查看结果。

## 用 Qwen 验收新句子

1. 打开左上角设置，选择与百炼 API Key 一致的区域，输入支持 JSON 输出的模型名称和密钥。可先点「测试连接」，再点「保存配置」。测试仅发送固定文本「ねこ」，可能计费。
2. 粘贴未收录的日文，例如「雨の日は図書館で本を読みます。」。点「分析并预览」先查本地，再在该句下点「用 Qwen 分析句子读音」，核对原文并点「确认发送」。仅需翻译时可选「用 Qwen 翻译」。
3. 核对整句假名、罗马音、中英译文和逐词读法，勾选并保存。进入知识库后可离线查看。请求失败可手动重试或检查配置；每次重试可能再次计费。

在预览、知识库详情和假名例句中点「朗读整句」，使用 Android 系统日语离线音色。缺少音色时请安装日语离线语音包。SentenceSpeech 接口可扩展为具有独立音色与风格配置的模型提供方。

文本 Base URL 可直接从百炼工作空间复制。北京示例为 `https://{WorkspaceId}.cn-beijing.maas.aliyuncs.com/compatible-mode/v1`，请替换工作空间 ID。旧配置沿用已选区域。文本模型需支持对话和 JSON 输出。qwen3-tts-flash 输出音频，使用独立的 DashScope 语音接口。[百炼 Base URL 总览](https://help.aliyun.com/zh/model-studio/base-url) · [Qwen-TTS HTTP API](https://help.aliyun.com/zh/model-studio/qwen-tts-api)
