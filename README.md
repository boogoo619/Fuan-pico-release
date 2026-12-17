# 浮案（FUAN）— PICO Spatial 版

**浮案（FUAN）** 是一款原生面向 **PICO OS 6 / PICO Space Pro** 打造的混合现实空间笔记与知识管理工具。应用完整兼容标准 Markdown（`.md`）与无限画布（`.canvas`）文件格式，可直接承接并双向同步主流本地 Markdown 知识库。

---

## 核心能力

- **共享空间多窗协同**：支持资源库侧栏、笔记正文与 AI 助手独立分窗，支持多标签与多篇笔记并排对照阅读，搭配原生毛玻璃与纸张外观。
- **无限画布与桌面 3D 沙盘**：完整读写标准 `.canvas` 无限画布，并可一键平铺至真实桌面升维为 3D 沙盘；与 2D 画布实时双向同步，支持立卡展示、自由绘制、导入本地 `.glb` / `.usdz` 模型，并支持接入个人 Tripo API 自定义生成低模 3D 模型。
- **全空间 3D 知识星图**：自动解析笔记双链（`[[...]]`）与标签脉络，步入三维深空星图沉浸漫游；支持按星座、标签、时间三态筛选，随时展开悬浮卡片对照阅读与探索关联。
- **空间双目拍照与语音 AI 助手**：支持在头显内直拍立体空间照片并在灯箱中沉浸回看；内置浮案云 AI 与自定义 API Key 双模式，支持语音对话提问、总结改写正文、AI 读图整理照片与探索星图。
- **多仓库管理与对象存储同步**：内置观星主题示例仓库与新手引导，支持阿里云 OSS、Cloudflare R2、AWS S3 及通用 S3 兼容对象存储手动双向同步。

---

## 技术栈与环境要求

- **目标平台**：PICO OS 6（`minSdk = 35`、`targetSdk = 35`、`compileSdk = 35`，`arm64-v8a`）
- **开发语言与 UI**：Kotlin `2.1.20`、Jetpack Compose、PICO Spatial SDK `6.3.4`（SpatialUI + SpatialML）
- **网络与编辑器**：OkHttp `4.12.0`、AndroidX WebKit `1.12.1`、内置本地前端编辑器包（`assets/editor/`）
- **构建工具链**：Gradle `8.13`、Android Gradle Plugin `8.13.2`、Java/Kotlin 编译目标 `11`

---

## 本地构建

在仓库根目录执行（需配置 `ANDROID_HOME` 指向 Android SDK `platform-35`）：

```bash
# 构建调试版 APK
./gradlew assembleDebug

# 构建发布版 APK（未签名，供平台签名或测试验证）
./gradlew assembleRelease
```

---

## 数据与隐私说明

- **本地优先存储**：笔记（`.md`）、画布（`.canvas`）与空间照片均以标准开放格式保存在应用私有/专属目录，不锁定专有数据库。
- **凭据安全**：用户自填的 AI API Key 与对象存储凭据通过 `AndroidKeyStore` 不可导出 AES-256-GCM 密钥加密存储，并已从系统云备份与设备迁移规则中排除。
- **云 AI 明确告知**：首次通过默认「浮案云 AI 服务」发起请求前，会向用户展示隐私说明并经确认后才会联网请求；用户可随时在「设置 → AI 服务」切换为自己的 API Key。

---

## 仓库目录结构

```text
.
├── app/
│   ├── build.gradle.kts        # 应用模块构建配置（com.fuan.notes）
│   ├── proguard-rules.pro      # 混淆保留规则
│   └── src/main/
│       ├── AndroidManifest.xml
│       ├── assets/
│       │   ├── editor/         # 离线富文本/Markdown 编辑器打包产物及开源许可
│       │   ├── sample-vault/   # 内置观星示例知识库与新手引导
│       │   └── sounds/         # 空间交互音效
│       ├── java/com/fuan/notes/
│       └── res/                # 图标（含 3D/SDF 分层资源）与字符串资源
├── gradle/                     # Gradle Wrapper 与 libs.versions.toml
├── build.gradle.kts
├── gradle.properties
├── gradlew / gradlew.bat
└── settings.gradle.kts
```
