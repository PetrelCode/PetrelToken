<p align="center">
  <img src="docs/logo.svg" width="112" alt="PetrelToken 图标">
</p>

<h1 align="center">PetrelToken</h1>

<p align="center"><sub>多平台积分台账 · 自动签到</sub></p>

<p align="center">
  <a href="https://developer.android.com"><img src="https://img.shields.io/badge/Android-8.0%2B-0F766E?style=flat-square&labelColor=0B1526" alt="Android 8.0+"></a>
  <a href="https://kotlinlang.org"><img src="https://img.shields.io/badge/Kotlin-2.0.21-9A5B00?style=flat-square&labelColor=0B1526" alt="Kotlin 2.0.21"></a>
  <a href="https://developer.android.com/jetpack/compose"><img src="https://img.shields.io/badge/Compose-Material%203-1F4E79?style=flat-square&labelColor=0B1526" alt="Jetpack Compose"></a>
  <img src="https://img.shields.io/badge/version-0.1.0-3F4E66?style=flat-square&labelColor=0B1526" alt="version 0.1.0">
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-MIT-0F766E?style=flat-square&labelColor=0B1526" alt="MIT License"></a>
</p>

> 到点自动签到，把散落在 CodeBuddy、WorkBuddy、Trae 多个账号里的积分记在同一本账上。

PetrelToken 是一款 Android 端的多平台积分台账：设好时间后，它会在后台自动签到 CodeBuddy、WorkBuddy、Trae 的全部账号，并把散落在多个账号里的余额、积分包和用量明细收拢到一台设备上。应用通过内置 WebView 完成网页登录，在 document-start 阶段注入采集脚本，读取页面接口返回的账单与用量数据，再以账号为键落到本地 Room 数据库；概览页汇总总余额、临期积分包与近期消耗，签到页支持手动或定时批量签到，数据页按 30 天或自定义区间展示模型用量与时段分布，到期提醒则尽量让积分在过期前被用掉。

全程没有后端服务器：凭据经 Android Keystore 加密后只保存在本机，账号、账单与日志都不离开设备，采集脚本对 authorization、cookie、token 等敏感请求头只保留长度与前缀，网络请求仅走 HTTPS。

> [!NOTE]
> 本项目是非官方工具，与 CodeBuddy、WorkBuddy、Trae 官方无关，请遵守各平台服务条款。

## 自动签到

> 设一个时间，到点自动签完所有账号；整批失败不记为完成，下次继续。

- **到点触发**：用 `AlarmManager` 排期，可切换「闹钟式触发」，让系统按闹钟对待，减少被省电策略延迟；重启后自动重排。
- **全部账号一次跑完**：CodeBuddy、WorkBuddy、Trae 按账号逐个签到，单个账号失败不影响其他账号，签完顺手同步余额。
- **失败不记为完成**：断网或整批失败不会落日期，下一次触发继续重试；单个账号失败会写进签到记录。
- **错过可补签**：到点没联网或设备关机，过了签到时间再打开 App 会自动补签（默认开启，可关闭）。
- **结果可回看**：每次执行写入签到记录，并推送「成功 / 已签 / 失败」汇总通知。

开启路径：底部「签到」→ 打开「自动签到」（默认关闭）→ 选择时间（默认 09:00）。签到全程走平台接口，不打开 WebView，也不依赖 WorkManager。

## 账本记什么

| 账目 | 记什么 |
| :--: | --- |
| `01` **多账号** | CodeBuddy / WorkBuddy 与 Trae 分组管理，每个账号独立凭据、独立数据，互不干扰。 |
| `02` **余额与积分包** | 同步可用积分、积分包和到期时间，临期 7 天单独告警，避免积分过期作废。 |
| `03` **自动签到** | 到点由系统闹钟自动签完全部账号；整批失败下次重试，错过可补签，也支持手动一键签到。 |
| `04` **用量分析** | 模型占比、请求数与 24 小时时段分布，支持 30 天和自定义区间，可对比上期。 |
| `05` **本地提醒** | 到期与签到提醒走系统闹钟 + 通知，重启后自动重排，不依赖 WorkManager。 |
| `06` **本地优先** | 无服务端、仅 HTTPS、关闭云备份，卸载应用即清除全部数据。 |

## 数据怎么进来

```mermaid
%%{init: {"theme":"base","themeVariables":{"primaryColor":"#12203A","primaryTextColor":"#F7F2E7","primaryBorderColor":"#F0A32B","lineColor":"#3DD6C4","fontFamily":"ui-monospace,SFMono-Regular,Consolas,monospace"}}}%%
flowchart LR
    A[WebView 登录] --> B[document-start 注入采集脚本 · 脱敏]
    B --> C[JS Bridge 回传]
    C --> D[解析并落入 Room]
    D --> E[概览 / 签到 / 数据]
```

## 技术栈

| 层 | 选型 |
| --- | --- |
| 语言 / UI | Kotlin 2.0.21 · Jetpack Compose · Material 3 |
| 构建 | AGP 8.7.3 · Gradle Kotlin DSL · KSP |
| 兼容 | minSdk 26（Android 8.0）/ targetSdk 35 |
| 本地存储 | Room 2.6.1 + KSP · SharedPreferences |
| 网络 | OkHttp 4.12.0 · org.json |
| 数据采集 | AndroidX WebKit 1.12.1 · document-start 注入 + JS Bridge |
| 异步 | Coroutines / Flow · ViewModel |

## 快速开始

需要 JDK 17 与 Android SDK 35。

```bash
git clone <your-repo-url>
cd PetrelToken

# macOS / Linux
./gradlew assembleDebug

# Windows
gradlew.bat assembleDebug
```

产物位于 `app/build/outputs/apk/debug/app-debug.apk`。

`local.properties` 不入库，Android Studio 会自动生成；命令行构建时需自行创建：

```properties
sdk.dir=/path/to/Android/Sdk
```

## 项目结构

```
app/src/main/java/com/petrel/token/
├── data/        Room 实体、DAO、数据库、平台定义与应用设置
├── net/         各平台客户端、响应解析、签到接口与凭据存储
├── reminder/    闹钟、通知与开机重排
├── sync/        余额 / 积分包 / 用量明细同步引擎
├── ui/          Compose 页面、设计系统与 ViewModel
├── CaptureStore.kt   WebView 采集结果暂存
├── HookScript.kt     注入页面的采集脚本
└── MainActivity.kt   应用入口与导航
```

## 隐私与安全

> [!IMPORTANT]
> 没有后端服务器。凭据经 Android Keystore 加密后只存本机，账单与日志不出设备，网络仅 HTTPS。

- **敏感头脱敏**：`authorization`、`cookie`、`token`、`sign` 等请求头只记录长度与前缀，不把凭据带出 WebView。
- **不可备份**：`allowBackup=false`，数据不会进入系统云备份；删除账号会一并删除对应凭据与台账。
- **明文禁用**：`usesCleartextTraffic=false`，所有请求只走加密连接。

## 已知限制

> [!WARNING]
> 目前只在免费版账号上做过验证；订阅版账号暂无可用样本，尚未验证，余额、积分包或用量字段可能存在差异。

- 仅支持 CodeBuddy / WorkBuddy 与 Trae 两类平台，其余平台暂未适配。
- 依赖网页端接口，平台改版可能导致同步或签到失败，需要随接口调整解析逻辑。
- 当前为 `0.1.0` 预览版本，功能与数据库结构仍可能变动。

## 许可证

本项目基于 [MIT License](LICENSE) 开源，Copyright (c) 2026 PetrelCode。

---

<div align="center">
  <sub>PetrelCode · 2026 · MIT License</sub>
</div>
