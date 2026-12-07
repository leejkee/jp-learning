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

JVM 测试覆盖假名、抽样、复习与固定样例。API 35 模拟器运行 Room 和 Compose 端到端测试。PR 和 main 推送触发 CI，检查 debug 与 release 变体，并将报告和 debug APK 保留七天。


## 手机体验

1. 在「导入」选择「カノン / カメラ」，点击「分析并预览」。也可以复制这两条日文，用应用内「粘贴日文」按钮导入。同一句每次独立粘贴并确认才会增加一条记录。
2. 看完中英译文，按需要取消勾选某句或修订译文，再点「保存所选句子」。知识库可按原文或译文搜索，也可查看详情、修订译文和删除。
3. 打开「假名」，切换「片假名」，点「カ」。例句默认只显示原文。可以展开罗马音、选择中文或英文、查看详情或手动刷新。只有一条匹配时，刷新会保留当前显示。
4. 打开「复习」并开始。输入高亮假名的罗马音，也可主动揭晓。提交后显示答案及译文，结束后查看结果。

## 用 Qwen 验收新句子

1. 打开左上角设置，选择与百炼 API Key 一致的区域，输入支持 JSON 输出的模型名称和密钥。可先点「测试连接」，再点「保存配置」。测试仅发送固定文本「ねこ」，可能计费。
2. 粘贴未收录的日文，例如「雨の日は図書館で本を読みます。」。点「分析并预览」先查本地，再在该句下点「用 Qwen 分析句子读音」，核对原文并点「确认发送」。仅需翻译时可选「用 Qwen 翻译」。
3. 核对整句假名、罗马音、中英译文和逐词读法，勾选并保存。进入知识库后可离线查看。请求失败可手动重试或检查配置；每次重试可能再次计费。

## 准备和播放离线音频

1. 在 Qwen 设置中打开「保存时准备离线音频」，填写语音模型及音色。默认候选为 `qwen3-tts-flash` 和 `Cherry`，使用所选 API 区域及已保存的百炼密钥。启用后，每次保存都会在联网时补齐缺少的音频，可能产生费用。
2. 新句保存后，在知识库详情查看音频状态。旧记录可点「准备离线音频」，更换模型或音色后可点「按当前设置准备音频」。合成失败可以逐项重试。
3. 音频就绪后可断网播放、暂停、重播及调速。例句和复习揭晓页也可播放已下载的整句。假名学习页会复用已准备的独立假名音频，促音及长音等需结合例句。

文本模型继续负责翻译、分词和注音。语音合成通过独立的 DashScope HTTP 接口完成，下载后校验 PCM WAV 并保存到应用私有目录。Room v2 通过新增资源索引及读音关联表保留旧学习数据，数据库保存相对路径、时长和校验值。WorkManager 负责持久化联网任务。已保存的有效音频会长期保留并按合成请求复用。

当前阶段按导入内容补充假名音频。预置假名包需要先确认音源及分发许可。汉字独立朗读以已有明确注音的单汉字词项为限。整句用原文合成，特殊读音及默认音色仍需用真实日语样本试听。

文本 Base URL 可直接从百炼工作空间复制。北京示例为 `https://{WorkspaceId}.cn-beijing.maas.aliyuncs.com/compatible-mode/v1`，请替换工作空间 ID。旧配置沿用已选区域。文本模型需支持对话和 JSON 输出。qwen3-tts-flash 输出音频，使用独立的 DashScope 语音接口。[百炼 Base URL 总览](https://help.aliyun.com/zh/model-studio/base-url) · [Qwen-TTS HTTP API](https://help.aliyun.com/zh/model-studio/qwen-tts-api)

## 正式发布

正式包名为 `dev.example.jpcontext`。首次发布前，仓库维护者在 GitHub 的 Settings → Environments 中创建 `release`，将部署标签限制为 `v*`，并按仓库的审批安排配置审核人。

| 类型 | 名称 | 内容 |
|---|---|---|
| Environment secret | `ANDROID_KEYSTORE_B64` | 长期签名 keystore 的 Base64 |
| Environment secret | `ANDROID_KEYSTORE_PASSWORD` | keystore 密码 |
| Environment secret | `ANDROID_KEY_ALIAS` | 签名密钥别名 |
| Environment secret | `ANDROID_KEY_PASSWORD` | 签名密钥密码 |
| Environment variable | `ANDROID_SIGNING_CERT_SHA256` | 签名证书的 SHA-256 指纹，可带冒号 |

发布前确认 `app/build.gradle.kts` 的 `versionName` 与标签一致，`versionCode` 大于以前的版本。审核并合并发布工作流后，在可信的 `main` 提交上创建推送注解标签，例如 `v0.1.0`。配置了部署审核时，在 Actions 批准对应的 `release` 部署。流程成功后到 GitHub Release 下载签名 APK 和 `SHA256SUMS.txt`。预发布版本使用 `v0.1.0-rc.1` 一类标签。
