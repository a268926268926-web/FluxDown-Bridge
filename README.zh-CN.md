# FluxDown Bridge

[English](README.md) | [简体中文](README.zh-CN.md)

[![Android CI](https://github.com/a268926268926-web/FluxDown-Bridge/actions/workflows/android.yml/badge.svg)](https://github.com/a268926268926-web/FluxDown-Bridge/actions/workflows/android.yml)
[![Release](https://img.shields.io/github/v/release/a268926268926-web/FluxDown-Bridge)](https://github.com/a268926268926-web/FluxDown-Bridge/releases)
[![License: MIT](https://img.shields.io/badge/license-MIT-blue.svg)](LICENSE)

FluxDown Bridge 是一个小型、依赖 Root 的 Android 工具，用于把
[FluxDown 浏览器扩展](https://github.com/zerx-lab/FluxDown) 的下载请求，通过本机
HTTP 回环接口交给 **FluxDown Android 版**。

它只解决一个很具体的问题：Chromium 系浏览器在打开 `fluxdown://` 自定义协议前，
通常会再显示一次确认页。Bridge 在手机内接收扩展现有的“远程服务器”请求，再通过
Root 直接启动 FluxDown 的 `ExternalDownloadActivity`。

> 本项目是独立的回环适配器，不修改 FluxDown、浏览器扩展、Chromium 或 Android。

## 功能

- 只监听 `127.0.0.1:17800`，不绑定 Wi-Fi 或局域网。
- 使用 `SecureRandom` 生成 256 位随机访问令牌。
- 支持单条和批量投递，批量开始前统一校验参数。
- 显示服务实际启动、监听、停止和失败状态，无需轮询。
- 在首页查看最近一次请求和交接结果。**活动记录** 显示累计请求数和发送项数，最多保留 50 条进程内事件，可手动清空。
- 令牌原地更新，更新时不重启监听。
- 转发文件名、Cookie、Referer 和请求头。
- 支持 `http`、`https`、`ftp`、`magnet` 与 `ed2k`。
- 以前台服务运行；通知显示由系统设置管理，打开 App 不再自动申请通知权限。
- 首页可直接复制服务器地址和访问令牌，令牌默认隐藏。重置需确认，旧令牌立即失效。
- 使用纯正官方 **Material 3 Expressive（M3E）** 单页控制面板，支持深色模式、系统动态取色和预测性返回。
- 使用纯 Kotlin 实现，不引入 JNI 或原生 ABI 构建矩阵。
- 不修改 FluxDown 和浏览器扩展，避免增加两套更新维护成本。

## 环境要求

| 项目 | 要求 |
| --- | --- |
| Android | Android 8.0 / API 26 或更高 |
| FluxDown Android | 必须包含 `com.fluxdown.app/.ExternalDownloadActivity` |
| Root | KernelSU、Magisk 或其他可提供 `su -c` 的管理器 |
| 浏览器 | 能加载 FluxDown 扩展的 Chromium 系浏览器 |
| 构建 | JDK 21、Gradle Wrapper 9.9.3、Android SDK Platform 37.2、Build Tools 37.0.0 |

Root 只用于跳过 Chromium 的自定义协议确认页，HTTP 服务和通知逻辑本身不调用 Root。

界面使用官方 **Material 3 Expressive**（`compose-bom:2026.12.00` 提供的
`androidx.compose.material3:material3:1.5.0`）与
`androidx.compose.material:material-icons-extended:1.7.8`。`org.json:json` 为
**20260814**，Gradle Wrapper 为 **9.9.3**。

## 快速开始

1. 安装 FluxDown Android 版与 FluxDown 浏览器扩展。
2. 从 [Releases](https://github.com/a268926268926-web/FluxDown-Bridge/releases)
   安装 Bridge，或从源码构建。
3. 打开 **FluxDown Bridge**，开启首页主状态开关（从“已暂停”切到“正在监听”）。
4. 进入 **连接自检 → 运行自检**，按需允许 Root 授权。自检会核对监听、令牌、Root 和 FluxDown 入口，并尝试打开 `example.invalid` 测试链接。
5. 回到首页，在 **浏览器连接** 中分别点 **服务器地址** 和 **访问令牌** 右侧的复制图标。无需先显示令牌。
6. 在扩展的“远程服务器”设置里粘贴地址 `http://127.0.0.1:17800` 和令牌，投递模式选“仅远程 / Always”，关闭 **FluxDown 自定义协议**。
7. 打开普通 HTTP/HTTPS 下载链接。在 **最近活动 → 活动记录** 确认是否收到请求，再到 FluxDown 核对任务。

逐项回执轮询需要 FluxDown 扩展
[**v0.6.15-rc.1**](https://github.com/zerx-lab/FluxDown/releases/tag/v0.6.15-rc.1)
或更新版。它目前仍是预览版；稳定版 **v0.6.14** 不轮询 Bridge HTTP 回执。
旧版遇到 40 项以上批次时仍会收到 `202`，但只表示已受理，不会展示最终交接状态。
RC 源码支持以 `notifyOnly` 模式跟踪带回执的手动批次（不做自动回退），但 RC 扩展
的浏览器实测尚未完成。如遇超时或结果不确定，先检查 **活动记录** 和 FluxDown 任务，
再决定是否重试。

右上角 **设置** 可以管理 **开机恢复**（仅恢复关机前已开启的桥接）、**服务通知**、**电池与后台限制**，以及支持机型上的 **动态取色**。**使用帮助** 包含首次连接和排障说明。只有需要更换凭据时才用 **重置令牌**，之后要重新复制到扩展。

如果系统在后台停止了前台服务，请在电池设置中把 FluxDown Bridge 设为
**无限制**。

使用 Freezer 等后台冻结工具时，将 **FluxDown Bridge** 加入应用白名单／不冻结名单。
只选择“有通知时常驻”会使隐藏通知后的进程再次被冻结。

## 工作方式

```mermaid
flowchart LR
    A[FluxDown 浏览器扩展] -->|HTTP 127.0.0.1:17800| B[BridgeServer]
    B -->|令牌校验与请求验证| C[RootLauncher]
    C -->|su -c am start| D[FluxDown ExternalDownloadActivity]
    B -->|前台通知| E[BridgeService]
    E --> B
```

详细设计见 [架构说明](docs/ARCHITECTURE.md) 和 [协议文档](docs/PROTOCOL.md)。

## 从源码构建

```bash
git clone https://github.com/a268926268926-web/FluxDown-Bridge.git
cd FluxDown-Bridge

export JAVA_HOME=/path/to/jdk-21
export ANDROID_HOME=/path/to/android-sdk
export ANDROID_SDK_ROOT="$ANDROID_HOME"

./build.sh
```

产物位于：

```text
app/build/outputs/apk/debug/app-debug.apk
```

其他常用命令：

```bash
./gradlew :app:assembleRelease
./gradlew :app:lintDebug
```

如果所在网络访问阿里云 Maven 更快，可在 Gradle 命令后添加
`-PuseAliyunMirror=true`。默认仓库仍是 Google Maven 与 Maven Central。

官方 Release 沿用原有维护者证书，已安装用户可以覆盖升级。证书名称仍为
`Android Debug`，但密钥已经独立保存在仓库外并备份；其他机器生成的 Debug 证书
不是同一身份，不能用来覆盖官方安装包。

发布时通过 `FLUXDOWN_SIGNING_PROPERTIES` 指定仓库外的属性文件，包含
`storeFile`、`storePassword`、`keyAlias`、`keyPassword`。未配置时，本地和 CI
使用各自的 Debug 密钥，仅用于测试。

可用 `./gradlew :app:testDebugUnitTest` 运行缓冲读取、令牌热更新、空闲连接和
批量校验回归；测试不会启动真实下载或请求 Root。

## API 概览

下载接口需要请求头：

```http
X-FluxDown-Token: <App 中显示的令牌>
```

| 方法 | 路径 | 用途 | 鉴权 |
| --- | --- | --- | --- |
| `OPTIONS` | 任意 | CORS 预检 | 否 |
| `GET` | `/ping` | 服务存活与版本 | 否 |
| `GET` | `/api/v1/info` | 鉴权后的就绪检查 | 是 |
| `POST` | `/download` | 投递单个项目 | 是 |
| `POST` | `/download/batch` | 投递多个项目 | 是 |
| `POST` | `/download/status` | 按 `transactionIds` 查询批量交接回执 | 是 |

> 回执功能在 `v2.0.0` 之后加入。扩展批次投递或 40 项以上的批次在整体校验后返回 HTTP `202`，表示**已受理**，不是已发送或已下载（单项请求仍同步执行）。支持该接口的扩展可查询每项交接结果；如遇超时，请先检查 **活动记录** 与 FluxDown 任务列表，再决定是否重新投递。回执保留在本次监听的内存中，停止或重启后不可查询。
>
> 冷启动后，下一项可能额外等约 3 秒。启动成功仍可能漏项，请在 FluxDown 确认页逐条核对链接，不只看总数。只有在同一次监听中、异步批次投递期间或结束后 60 秒内，按原样重发相同的请求体才会复用回执。同步请求没有去重保护，超时或重启后不要直接重发整批。

最小请求示例：

```bash
curl http://127.0.0.1:17800/download \
  -H 'Content-Type: application/json' \
  -H 'X-FluxDown-Token: YOUR_TOKEN' \
  --data '{"url":"https://example.com/file.zip","filename":"file.zip"}'
```

完整字段和返回格式见 [协议文档](docs/PROTOCOL.md)。

## 安全模型

- 服务只绑定 IPv4 回环地址。
- 令牌保存在应用私有 `SharedPreferences` 中，并使用常量时间比较。
- 请求头上限 32 KiB，请求体上限 2 MiB。
- Socket 读取超时为 3 秒，Root 启动命令超时为 20 秒。
- Cookie 和请求头会随投递 URI 转发给 FluxDown，因为认证下载需要这些信息。
- Root 权限具有较高风险，请只安装来自可信源码或维护者的 APK。

不要通过反向代理、`adb reverse`、端口转发或局域网中继暴露该端口。接口面向同一台
Android 设备上的浏览器和 FluxDown。

安全问题请按 [SECURITY.md](SECURITY.md) 报告。

## 兼容范围与限制

- Bridge 本身支持 Android 8.0 至 Android 17（API 26 至 API 37），更高的 API
  版本尚未验证。
- 浏览器宿主有自己的最低版本。开发时使用的 Helium 155 要求 Android 10 /
  API 29 或更高。
- 依赖 FluxDown 当前的包名和 `ExternalDownloadActivity` 组件。
- 无法合并独立 `audioUrl` 音轨，因此该形式会被拒绝。
- 部分厂商系统会强制停止前台服务，需要关闭电池限制。
- 浏览器必须能访问同一设备的回环接口；桌面远程浏览器和跨网络命名空间场景不在支持范围。
- 推送到 `main` 与 Pull Request 会自动构建 Debug、Release APK，运行 JVM 全套测试和 Android lint。CI 通过也不等于真机行为已验证；结果仍受 FluxDown、Android 版本、Root 实现及厂商策略影响。

## 长期维护与支持

安全修复范围见 [SECURITY.md](SECURITY.md)：最新发布版和 `main`。项目不承诺固定响应时限。
可复现的缺陷与兼容问题请发到 [GitHub Issues](https://github.com/a268926268926-web/FluxDown-Bridge/issues)，
使用问题与长期维护讨论请到 [GitHub Discussions](https://github.com/a268926268926-web/FluxDown-Bridge/discussions)。
旧版不承诺单独回移补丁。兼容范围以文档注明的 Android 8–17 和 FluxDown 接口为准；
更高 Android 版本、厂商省电策略需重新验证。

## 捐助

本项目尚未开通已验证的 GitHub Sponsors 或其他收款渠道。不要向第三方账号、
私信或非仓库列出的链接付款。启用捐助渠道后，会先在 GitHub 仓库资料中公开。
现阶段可以通过问题报告、测试和小范围补丁协助维护。

## 常见问题

**扩展显示“未连接”**

1. 查看 Bridge 内的实际监听状态；启动失败时会显示原因。
2. 在同一台手机的浏览器打开 `http://127.0.0.1:17800/ping`。
3. 重新复制令牌并测试 `/api/v1/info`。
4. 如果接口和认证均正常，但扩展仍未连接，检查扩展自己的后台脚本；可关闭再启用该扩展。
5. 如果接口无响应，检查后台冻结工具和系统电池限制，再重启服务测试。

首页的“正在监听”仅表示监听已建立；“已发送 X 项”表示 Android
启动请求成功，不代表下载任务已创建或下载完成。最近记录只保存在当前进程内。

**服务正常，但 FluxDown 没有打开**

1. 打开 **连接自检**，查看 **Root 授权** 和 FluxDown 入口，点击 **运行自检**。
2. 确认安装包中存在 `com.fluxdown.app` 和 `.ExternalDownloadActivity`。
3. 检查 Root 管理器的授权和使用记录。
4. 确认扩展内的“自定义协议”已关闭。

**熄屏一段时间后失效**

检查系统电池限制、自动启动权限，以及后台冻结工具是否将 Bridge 排除。
不要把“隐藏通知”和系统“活动应用”里的“停止”混淆：后者会停止整个应用。

**想隐藏通知但继续接收**

打开 **设置 → 服务通知 → 打开系统通知设置**，在 Android 中核对应用通知权限和当前渠道。只想减少打扰可以改用 **静默通知**。Android 13 及以上可以从通知抽屉隐藏应用的前台服务通知；Android 系统任务管理仍可显示服务。Bridge 不会因此主动停止监听。

如果使用 Freezer 等工具，应先把 Bridge 设为不冻结：进程被冻结时，即使仍标记为
前台服务、端口仍存在，也可能不能回复请求。可见通知不是 Android 前台服务继续运行
的通用前提；应区分通知权限、进程冻结和扩展后台故障。其他 Android 版本及 ROM
应分别验证通知渠道隐藏后的行为。

如需查看不包含 URL、Cookie、令牌和请求体的请求级日志，须显式开启 DEBUG：

```bash
adb shell setprop log.tag.FluxDownBridge DEBUG
adb logcat -s FluxDownBridge:D
```

设回 `INFO` 可关闭请求级日志；服务启动和运行警告仍按原级别输出。

## 贡献

欢迎提交问题和范围明确的 Pull Request。提交前请阅读
[CONTRIBUTING.md](CONTRIBUTING.md)。报告下载接管问题时，请提供浏览器、
FluxDown 版本、Android 版本、Root 类型和已脱敏日志。

## 许可证

本项目使用 [MIT License](LICENSE)。
