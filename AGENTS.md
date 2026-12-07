# 项目开发约束

- 先读根目录 PRD.md、DEV.md，按需求 ID 和里程碑工作。按 DEV §11 逐阶段交付。当前进入 M3，分步实现 Qwen 配置与文本接入。
- 使用 Kotlin、Compose Material 3、单 Activity、单 app 模块、minSdk 26、JDK 17 和仓库内 Gradle Wrapper。用版本目录管理直接依赖，禁止动态依赖。
- 依赖、API 协议、数据库 schema 或签名配置变更须说明原因及影响。M0 不引入 Qwen、Room、学习逻辑或发布流程。
- 自动化测试使用 mock 或自包含数据，不访问真实账号。不提交真实 API Key、签名私钥、用户资料或私人截图，不将秘密注入 APK 或日志。
- 在独立分支提交 PR，通过 PR 合并到 main。用户已授权 Bug 修复在 CI 通过后直接合并并发布下一个补丁版本。同步递增 versionCode，按 DEV §9.4 推送新 tag，并确认 GitHub Release 的签名 APK 已上传。
- 其他变更按 DEV §9.2 审核后合并和发布。签名密钥由用户管理。
- 提交前运行 DEV §9.3 中的检查。在 PR 写明需求、实现、实际执行的测试和结果、环境限制证据及未验证项；未运行的检查不得标为通过。
