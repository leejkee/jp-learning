# 日本语入门助手

![Android 8.0+](https://img.shields.io/badge/Android-8.0%2B-3DDC84?style=flat-square&logo=android&logoColor=white)
![Kotlin](https://img.shields.io/badge/Kotlin-7F52FF?style=flat-square&logo=kotlin&logoColor=white)
![Jetpack Compose](https://img.shields.io/badge/Jetpack_Compose-4285F4?style=flat-square&logo=jetpackcompose&logoColor=white)
[![APK 下载](https://img.shields.io/badge/APK-GitHub_Releases-24292F?style=flat-square&logo=github&logoColor=white)](https://github.com/leejkee/jp-learning/releases)

一款面向日语初学者的 Android 应用。从游戏对白、歌词片段或日常遇到的日文开始，积累自己的例句，在原来的语境中认识和复习假名。

## 主要功能

- **导入与分析**支持粘贴日文，查看罗马音、中英译文和词汇读法。应用先查本地资料，按需由你确认发送给 Qwen。
- **知识库与复习**支持保存、搜索和修订例句。可以在「假名」中查看字符及相关例句，在「复习」中输入高亮假名的罗马音。
- **离线学习**支持断网查看已保存的内容和复习。提前联网合成的日语音频可离线播放。

## 安装与使用

1. 在 Android 8.0 或以上的手机上，从发布页下载 `.apk` 并安装。 [GitHub Releases](https://github.com/leejkee/jp-learning/releases)
2. 打开左上角的设置，选择百炼 API 区域，核对「文本 Base URL」，填写 API Key 和支持 JSON 输出的文本模型，然后点「保存配置」。「测试连接」可验证配置，会发送固定示例「ねこ」，可能计费。 [百炼 Base URL 说明](https://help.aliyun.com/zh/model-studio/base-url)
3. 在「导入」粘贴日文（例如「雨の日は図書館で本を読みます。」）。点「分析并预览」，按需选择 Qwen 翻译或读音分析并确认发送。核对结果，勾选后点「保存所选句子」。
4. 在「知识库」查看保存的例句，在「假名」按字符查找上下文，或到「复习」练习识读。
5. 如需离线朗读，可在设置中开启「保存时准备离线音频」后保存配置。已入库的例句也可在详情页点「准备离线音频」。联网合成可能计费，音频就绪后可离线播放。

## 应用架构

```mermaid
flowchart TB
    UI["Android 界面 · Jetpack Compose"] --> VM["学习流程 · ViewModel"]
    UI --> Settings["Qwen 设置 · DataStore 和 Android Keystore"]
    VM --> Learning["学习仓库"]
    Learning --> Room[("Room · 例句和复习记录")]
    VM --> Text["Qwen 文本客户端"]
    Settings -.-> Text
    Text --> Qwen["百炼 · Qwen 文本 API"]
    VM --> Audio["离线音频任务 · WorkManager"]
    Settings -.-> Audio
    Audio --> Speech["百炼 · DashScope 语音 API"]
    Audio --> Room
    Audio --> Files[("应用私有目录 · WAV 音频")]
    UI --> Player["离线播放 · Android MediaPlayer"]
    Player --> Files
```

[产品需求](PRD.md) · [开发与发布说明](DEV.md)
