# RepoDeck

**面向开发者的 Android 原生 GitHub 工作台。** Kotlin、Jetpack Compose、Material 3 —— 不是网页套壳，没有中转服务器，没有埋点。

[![Android CI](https://github.com/congduan/repodeck/actions/workflows/android.yml/badge.svg)](https://github.com/congduan/repodeck/actions/workflows/android.yml)
[![Release](https://img.shields.io/github/v/release/congduan/repodeck?include_prereleases&sort=semver)](https://github.com/congduan/repodeck/releases)
[![License](https://img.shields.io/github/license/congduan/repodeck)](LICENSE)
[![Android](https://img.shields.io/badge/Android-8.0%2B-3DDC84?logo=android&logoColor=white)](https://developer.android.com)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.0-7F52FF?logo=kotlin&logoColor=white)](https://kotlinlang.org)

<img src="docs/assets/banner.svg" alt="RepoDeck banner" width="100%">

[English](README.md) · [路线图](docs/ROADMAP.md) · [需求清单](docs/REQUIREMENTS.md) · [更新日志](CHANGELOG.md) · [参与贡献](CONTRIBUTING.md) · [安全说明](SECURITY.md)

> 0.19.0 开发预览。源码已在 CI 中完成编译、单元测试与 Lint；真机验收（截图、无障碍、真实设备 API 走查）仍记录在路线图与 [docs/DEVICE_ACCEPTANCE.md](docs/DEVICE_ACCEPTANCE.md) 中。RepoDeck 为独立项目，与 GitHub 官方无关联。

## 功能

- 发现/搜索公开仓库，支持 GitHub 搜索语法；按 Stars、更新时间、Fork 排序，列表分页。
- 登录后浏览个人仓库、收藏与通知；点击通知可直达对应 Issue、PR 或 Release 详情，支持标为已读、全部已读、取消订阅，并按未读 / 参与 / 全部筛选；收藏与取消收藏均由真实 API 确认。
- 仓库概览、README 原生 Markdown 渲染（标题、强调、列表、任务列表、表格、引用、代码块、链接与图片，含 SVG 标识与徽标）、任意分支或标签的目录与小体积 UTF-8 源文件浏览；在概览、代码、Issue、PR 与 Release 之间可左右滑动或点击切换；Issue/PR 列表与开关状态筛选；Release 历史。
- 原生代码语法高亮：Markdown 围栏代码块与仓库源文件（Kotlin、Java、Python、JavaScript/TypeScript、JSON、YAML、HTML/XML、CSS、SQL、Go、Rust、C 系、Shell 等），深浅色各一套配色；未知语言保持纯文本。源文件按行懒加载渲染、高亮在后台线程计算，源文件与围栏代码块都有复制按钮。
- 编辑能力：修改 Issue/PR 标题、正文与开关状态；读取、发表、编辑、删除自己的评论；编辑 README 或任意小体积 UTF-8 文件并直接提交到所选分支（contents API）；标签模式下只读。README 与文件编辑为全屏编辑页，提供「编辑 / 预览」切换（Markdown 按原生渲染预览，源代码按语法高亮预览），退出或通过预览内链接跳转前若有未提交修改会二次确认。
- 阅读 Issue、PR、Release 描述；未支持的操作跳转到对应 GitHub 页面。
- PR 详情补充讨论上下文：分支流向 `head → base`、状态（Merged / Open / Closed / Draft）、`+additions −deletions · N files`；Reviews 摘要卡片（评审人、状态徽章、时间与可选 Markdown 正文）；行内评审评论（`path`、最后 6 行等宽 `diff_hunk` 预览、作者/时间/正文与 Load more 分页去重）；时间线关键事件（只取第一页最多 100 条）。新增 Files changed 页签：文件列表展示状态徽章与 `+N −M` 计数，展开后以等宽字体渲染统一 diff（`+` / `-` / `@@` 高亮，最多 1500 行，超出时提示并提供 Open on GitHub），二进制或过大文件无 patch 时显示提示与 Open on GitHub；未登录用户也可查看。登录后评论卡片提供 Quote 引用回复，把正文按行加 `> ` 前缀追加到评论输入框；登录用户还可在 PR 详情页提交评审（Approve / Request changes / Comment）：Request changes 与 Comment 需填写正文，提交走 `POST /pulls/{n}/reviews`，返回的评审对象按服务端内容加入 Reviews 列表；暂不支持撤回评审、CI checks / statuses 与显式确认合并。Issue/PR 正文、Issue 评论与 PR 行内评审评论支持 GitHub 表情回应（8 种：+1、-1、laugh、hooray、confused、heart、rocket、eyes）：登录用户可点击已有芯片切换自己的回应，或通过「Add reaction」菜单选择类型；写入后以服务端重新拉取的数据为准更新数量与高亮；未登录用户只读展示已有数量。登录用户可直接回复 PR 行内评审评论：点击 Reply 在卡片内展开行内回复框，提交走 `POST /pulls/{n}/comments/{id}/replies`，服务端返回的回复带 `in_reply_to_id`、显示 Reply 标记，并支持与其他行内评论相同的回应。
- 使用多个 GitHub 账号的个人访问令牌登录，令牌集中存放在由 Android Keystore AES/GCM 加密的保险库中；可在账号页切换账号；收藏/取消收藏均以服务端结果为准。
- Material 3 深浅主题、edge-to-edge 布局、手机底栏与宽屏侧栏、文本选择、加载/出错/空状态。不编造任何指标。统一的 Material 3 形状与字号 token（正文、代码与评论 ≥14sp，次要标签 11/12sp）、触控热区 ≥48dp（含可点击的 Markdown 图片徽标）、首页列表、仓库详情 Tab 列表与 Issue/PR/Release 详情页支持下拉刷新、删除评论前弹出二次确认。
- 按账号隔离的 Room 离线缓存：首页列表、仓库信息、README、目录列表、Issue/PR、评论、Release、分支与标签在重启后仍保留；刷新时携带 `If-None-Match` / `If-Modified-Since`，服务端返回 `304` 时直接复用本地正文且不消耗 GitHub API 配额；断网时回退缓存并在首页显示「Showing cached content · offline」提示。限流提示会带 `X-RateLimit-Reset` 恢复时间或 `Retry-After` 秒数。单条上限 256 KiB、每个账号 scope 总量上限 32 MiB（按最近访问时间淘汰最旧条目）；请求始终网络优先，缓存只是断网回退，尚未做「先渲染缓存再后台刷新」，且只有首页列表显示离线提示。
- 无 WebView、无后端代理、无统计埋点、不记录令牌日志。

## 下载与构建

在 [Releases](https://github.com/congduan/repodeck/releases) 下载最新预览 APK（已压缩优化，使用项目稳定的预览密钥签名，不用于生产分发）。

环境要求：JDK 17、Android SDK platform 35 与 build-tools 35.0.0、Gradle wrapper 8.9。

```bash
./gradlew testDebugUnitTest lintDebug assembleDebug
```

APK 输出在 `app/build/outputs/apk/debug/`。GitHub Actions 每次推送运行同样任务，并上传 APK、测试报告与 Lint 报告为构建产物。仓库不提交发布/签名密钥。

## 架构

<img src="docs/assets/architecture.svg" alt="RepoDeck architecture" width="100%">

| 层 | 职责 |
|---|---|
| `ui/` | Compose 页面、单一不可变 `StateFlow` ViewModel、生命周期感知收集、可取消任务、跨账号会话代际隔离 |
| `data/` | 可取消 OkHttp 的 GitHub REST 传输层、类型化 Kotlin Serialization 模型、输入边界校验、Keystore AES-GCM 凭据存储、按 guest/账号 id 隔离并支持 ETag/Last-Modified 条件请求的 Room 响应缓存 |
| `test/` | MockWebServer 校验分页、Authorization 头、显式写方法、重定向、限流、二进制/非法内容拒绝、条件请求 `304` 复用、断网回退与按账号缓存隔离/失效；JVM ViewModel 测试覆盖登录、账号切换与回滚、登出与缓存清理、列表缓存、离线提示、应用内链接回退栈、只读标签与错误提示 |

## 认证与隐私

公开发现与浏览无需令牌。账号相关功能请在 GitHub 设置中创建限定范围、带过期时间的令牌并在设备上输入。仓库权限按需授予；收藏需要对应的用户权限。通知接口需要支持通知权限的经典 PAT，细粒度 PAT 不支持。参见 [GitHub 权限说明](https://docs.github.com/en/rest/authentication/permissions-required-for-fine-grained-personal-access-tokens) 与 [通知接口文档](https://docs.github.com/en/rest/activity/notifications)。切勿在 Issue 或聊天中提交令牌。

令牌仅直连 GitHub REST API，不写日志，只以 Android Keystore 加密的 AES/GCM 保险库形式落盘。切换账号会清空已加载的账号内容并保留各账号已保存的令牌；退出登录或移除账号会删除该账号的已保存令牌。供离线浏览的 API 响应缓存在应用私有的 Room 数据库中，按 `guest` 或 `acct-<数字 id>` 分域（绝不使用令牌或令牌哈希）；切换账号时各账号缓存相互隔离，登出或移除账号会清掉该账号的缓存，登出最后一个账号会清空全部缓存，未登录请求只读写 guest 域。公开头像可能从 GitHub 头像 CDN 加载。README、Issue、PR 与 Release 正文均为原生排版渲染，不运行远程 HTML 或 JavaScript。Markdown 引用的图片通过 HTTPS 直接从其来源地址加载；Markdown/HTML 链接仅允许 http(s) 与 mailto 协议，并交由系统浏览器或邮件客户端打开；github.com 的仓库/Issue/文件链接在应用内打开，返回键可回到上一个仓库。超过 256 KiB 的文件与二进制文件不在应用内显示。

## 状态与路线图

见 [docs/ROADMAP.md](docs/ROADMAP.md)、[docs/REQUIREMENTS.md](docs/REQUIREMENTS.md)、[docs/DEVICE_ACCEPTANCE.md](docs/DEVICE_ACCEPTANCE.md) 与 [CHANGELOG.md](CHANGELOG.md)。P0 目前剩 OAuth 设备流与真机验收；ViewModel 已改为构造注入并由 JVM 单测覆盖，真机走查清单可直接用于实机执行。编辑功能需要带写权限的令牌（经典 `repo`，或细粒度 Contents / Issues / Pull requests 读写权限）。

## 参与贡献

请先开一个聚焦的 Issue 说明复现步骤（不要带令牌或私有数据），再提交带测试与验证说明的 PR。详见 [CONTRIBUTING.md](CONTRIBUTING.md)。

Apache-2.0 许可。
