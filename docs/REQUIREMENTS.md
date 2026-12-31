# RepoDeck 需求分析与路线图追加建议

> **分析基线**：仓库 `/home/ubuntu/repodeck`，当前 `HEAD` 为 `v0.5.0`（commit `c0b1889`，`app/build.gradle.kts:25-26`），涵盖 13 个 Kotlin 源码文件与 4 个单元测试文件。本文仅基于仓库静态源码与文档开展只读分析，不虚构任何未实测指标或业务数据。

---

## 一、现状评估（基于当前 `v0.5.0` 源码）

从真实 Android GitHub 用户的日常路径（找项目 → 读 README/代码 → 查通知/回 Issue → 审 PR/下 Release APK → 多账号切换）来看，RepoDeck 已经跨过了「能浏览公开仓库」的原型阶段，具备非常扎实的架构与安全底座；但在**登录门槛、收件箱闭环、PR/Issue 完整工作流、链接跳转鲁棒性、持久化缓存及低内存渲染**上仍存在明显留存断点。

### 1. 核心优势（应坚持与放大）

1. **安全与隐私边界清晰、克制且真落地**
   - 凭据使用 Android Keystore 非导出 256 位 AES/GCM 密钥加密为单一保险库，仅密文落盘（`app/src/main/java/com/congduan/repodeck/data/TokenStore.kt:14-51`、`AccountVault.kt:12-80`），`AndroidManifest.xml:4-5` 关闭了 `allowBackup` 与明文流量。
   - `GitHubApi` 固定基址构造路径，禁用重定向与写操作自动重试，限制单次响应上限 5 MiB、文本预览上限 256 KiB 并拒绝二进制/非法 UTF-8，且错误提示不回显服务端原始响应体（`GitHubApi.kt:33-38, 80-101, 299-313`，有 `GitHubApiTest.kt:1-342` 覆盖）。
2. **纯原生渲染与高亮引擎，体量极轻、零 WebView 依赖**
   - 零外部重型库实现 GFM 原生 Markdown 解析与渲染（标题、表格、任务列表、引用、链接徽章、相对路径解析，`MarkdownParser.kt:1-666`、`MarkdownView.kt:67-377`）以及覆盖 20+ 语言/特殊文件名的纯 Kotlin 词法高亮（`CodeHighlighter.kt:11-50, 72-844`、`CodeText.kt:14-105`），深浅色各有一套调色板，Release 开启混淆与资源裁剪后安装包约 1.5 MB（`app/build.gradle.kts:45-46`、`CHANGELOG.md:72`）。
3. **单一不可变状态流与跨账号会话代际隔离设计严谨**
   - `DeckViewModel` 通过 `sessionEpoch`、可取消协程任务与 `Mutex` 串行化保险库读写，确保多账号切换/登出时在途请求不会串号污染（`DeckViewModel.kt:110-296`）；Star/Unstar 与文件提交坚持服务端二次校验而非盲目乐观更新（`DeckViewModel.kt:648-667, 811-847`）。
4. **写操作与多账号已形成初步生产力闭环**
   - 相较多数轻量第三方只读客户端，RepoDeck 在 `v0.2.0`–`v0.5.0` 已支持 Issue/PR 标题/正文/开关状态编辑、评论增删改、按选定分支提交 README/UTF-8 文本改动（Tag 下强制只读）、个人资料编辑、多账号保险库切换（`DeckViewModel.kt:200-296, 671-877`、`RepoDeckApp.kt:434-614`），以及桌面/宽屏 `NavigationRail` 适配（`RepoDeckApp.kt:70-86`）。

### 2. 核心短板与留存断点（高价值差距）

1. **认证门槛过高且权限排错困难（新用户流失首要断点）**
   - 目前仅支持手动粘贴 PAT（`RepoDeckApp.kt:506-525`）。在手机浏览器上手动区分 Classic PAT 与 Fine-grained PAT、勾选 `repo`/`notifications`/`user` 权限对普通用户门槛极高；且 403 仅返回泛化的权限/限流文案（`GitHubApi.kt:83-85`），无法告知具体缺失哪个 Scope。
2. **通知收件箱无法直达讨论、PR/Issue 关键工作流断链（日活留存核心断点）**
   - `InboxSubject` 未解析 `url` / `latest_comment_url`（`Models.kt:94`），点击通知只能进入仓库 Overview（`RepoDeckApp.kt:230, 385`），且无已读/全部已读/筛选能力（`GitHubApi.kt:162-166` 写死 `all=false`）。
   - 缺少**新建 Issue**、**PR 文件 Diff/Checks/Review/合并**、**Release 附件（APK）下载**、**Issues/PRs 列表内搜索与标签/指派展示**（`Models.kt:44-56, 82-92`、`RepoDeckApp.kt:870-905`；而 `README.md:19` 宣称了 searchable Issue/PR lists，实际尚未实现）。
3. **链接跳转存在严重体验缺陷与系统入口缺失**
   - **真实缺陷**：`DetailScreen` 的 `openLink` 回退调用 `openGitHub`（`RepoDeckApp.kt:669-671`），而 `openGitHub` 严格限制 `host == "github.com"`（`RepoDeckApp.kt:176-181`），导致 README/Issue/评论中**所有非 `github.com` 的外部链接（官方文档、博客、`mailto:` 等）点击后静默无反应**。
   - `openInternalLink` 跳转到另一个仓库时会直接覆盖当前 `detail` 并清空 `detailCache`（`DeckViewModel.kt:886-910`），无法返回上一个仓库；且不支持单段路径 `github.com/{user}` 主页（`DeckViewModel.kt:890`）、锚点 `#section` 滚动，也未在 `AndroidManifest.xml:10-16` 注册 `github.com` App Links / 分享入口。
4. **缓存仅驻留内存且 2GB 机型存在长文件渲染与手势冲突隐患**
   - `listCache`/`detailCache` 仅为内存 `MutableMap`，退出详情（`closeRepo`）或杀进程即清空（`DeckViewModel.kt:125-126, 407-417`），且未实现 `ETag`/`If-None-Match` 条件请求，既浪费配额又不支持离线阅读。
   - `CodeCard` 将最多 1500 行源码一次性放入普通 `Column`（而非 `LazyColumn`）并嵌套在 `SelectionContainer` + `horizontalScroll` 内（`RepoDeckApp.kt:1177-1197`），在 2GB RAM 机型打开大文件易掉帧/内存飙升；`DetailScreen` 外层使用 `detectHorizontalDragGestures` 切 Tab（`RepoDeckApp.kt:770-782`），容易与代码块/表格横向滚动手势冲突。
5. **UI Token 碎片化、部分触控/字号不达标、缺乏本地化与 ViewModel 单测**
   - 圆角半径在 `RepoDeckApp.kt` 中出现 `6/8/10/11/12/13/15/16/17/18/20/21/24/25.dp` 十余种硬编码数值；紧凑搜索框内清除与搜索按钮显式限制为 `30.dp`（`RepoDeckApp.kt:269-274`），低于 48dp 触控底线；代码/编辑器正文部分仅 12–13sp（`RepoDeckApp.kt:1088, 1193-1197`）；删除评论无二次确认（`RepoDeckApp.kt:719, 948`）；全应用仅 `app_name` 在 `strings.xml`（`strings.xml:1-3`），无中文界面；`DeckViewModel`（962 行）直接构造依赖，暂无单元测试与真机验收记录。

### 3. 差异化定位判断（对比官方 GitHub App 与主流第三方客户端）

| 维度 | 应坚持的护城河 | 应优先补齐的高价值能力 |
|---|---|---|
| **技术路线** | 纯原生 Compose、无 WebView、无中转服务、无埋点、小体量快启动 | 虚拟化代码渲染、Room 持久化离线缓存 + ETag、App Links 直达 |
| **登录安全** | Keystore AES/GCM 本地加密保险库、显式写操作确认、不盲信乐观态 | OAuth Device Flow（零 Secret）、Token Scope 能力检测与缺失引导 |
| **核心高频场景** | 干净聚焦的阅读与轻编辑工作台（不做重度社交 Feed 噪音） | 通知直达讨论与已读管理、PR Diff/Review/合并、新建 Issue、Release APK 下载 |
| **设计语言** | Material 3、无左侧抽屉、紧凑单行搜索、去掉冗余宣传占位 | 统一 M3 Shape/Typography Token、触控 ≥48dp、正文 ≥14sp、中文与深浅色完善 |

---

## 二、结构化需求清单（共 20 条：P0 7 条 / P1 8 条 / P2 5 条）

> 工作量分级口径：**S** = 1–3 人日（单模块局部改动 + 单测）；**M** = 4–7 人日（跨数据/状态/UI 层 + 测试）；**L** = 8–15 人日（引入新架构组件或多端流程 + 完整测试与真机验证）。

---

### P0 · 必须尽快补（核心留存断点与基础质量闭环）

#### REQ-01 · OAuth Device Authorization Flow 登录与 PAT 权限自检
- **用户场景/痛点**：普通 Android 用户在手机上手动打开网页创建 PAT、区分 Classic 与 Fine-grained 权限成本过高，导致首次使用账号功能即放弃；已有 PAT 用户遇到 403 时不清楚究竟缺少哪个权限。
- **具体需求描述**：
  1. 在 Account 登录卡片新增「使用 GitHub 设备码登录（OAuth Device Flow）」主路径，保留 PAT 作为高级/细粒度登录选项。
  2. 实现 `POST https://github.com/login/device/code` 获取 `user_code`/`verification_uri`/`interval`/`expires_in`，展示一键复制设备码并跳转系统浏览器授权，后台按 `interval`（含 `slow_down` 退避）安全轮询 `POST https://github.com/login/oauth/access_token`，支持取消、超时、拒绝与多账号存入现有 `AccountVault`。**APK 内不内置 `client_secret`**。
  3. 认证响应解析 `X-OAuth-Scopes` 响应头（若有），在 Account 页以非侵入方式标注当前账号已具备能力（如只读/写仓库/通知/个人资料），当 403 发生时给出精确到缺失权限的提示与跳转链接。
- **验收口径**：
  - 使用 MockWebServer 覆盖设备码下发、`authorization_pending`、`slow_down`、`expired_token`、`access_denied`、成功入库全分支单测通过。
  - 真机走通设备码登录并将账号写入 `TokenStore` 加密保险库，切换/移除与现有 PAT 账号完全兼容。
  - 源码与构建产物中零 `client_secret` 字面量，不记录 token 或设备码日志。
- **涉及模块/文件**：`data/GitHubApi.kt`、`data/AccountVault.kt`、`data/TokenStore.kt`、`ui/DeckViewModel.kt`、`ui/RepoDeckApp.kt`、`test/.../GitHubApiTest.kt`
- **预估工作量**：**M**（依赖外部 OAuth App `client_id` 配置，见第五节）

#### REQ-02 · 修复 Markdown 外链静默失效、相对路径基准与仓库内跳转回退栈
- **用户场景/痛点**：
  1. 点击 README/Issue/评论里的非 `github.com` 链接（如官方文档、博客、`mailto:`）完全无反应（`RepoDeckApp.kt:176-181, 669-671` 仅放行 `github.com`）。
  2. 点击 README 中指向另一个仓库或 Issue 的链接后，原仓库状态被清空，按返回键直接退回首页而非回到上一个仓库（`DeckViewModel.kt:886-910`）。
  3. 点击子目录 Markdown 文件内的相对链接或 README 内部目录锚点（`#section`），路径解析错误或触发整页重载（`RepoDeckApp.kt:667` 硬编码根路径）。
- **具体需求描述**：
  1. 拆分外部跳转逻辑：对 `cleanUrl` 校验通过的 `http://`、`https://`、`mailto:` 安全链接，未命中应用内路由时使用系统 `ACTION_VIEW` 打开外部浏览器/邮件客户端（仍严格拦截 `javascript:`/`data:`/`vbscript:` 等危险协议）。
  2. 在 `DeckState` 中将 `detail: DetailState?` 升级为有界导航栈 `detailStack: List<DetailState>`（建议深度上限如 8 层防止低内存堆积），`openInternalLink` 压栈而非覆写，按返回键逐层回退并恢复对应快照。
  3. 根据当前阅读文件所在目录动态计算 `linkBase`/`imageBase`；识别同文档 `#anchor` 链接并定位/滚动到匹配标题块而非重拉仓库。
- **验收口径**：
  - 点击非 `github.com` HTTPS 链接与 `mailto:` 链接能正常拉起系统外部应用；点击危险协议无动作且不崩溃。
  - 从仓库 A README 跳到仓库 B Issue，按系统返回键回到仓库 A 原阅读位置且不重新请求网络。
  - 子目录 `docs/guide.md` 内 `./img.png`、`../README.md` 解析准确；补齐 `openInternalLink` 与栈回退单元测试。
- **涉及模块/文件**：`ui/RepoDeckApp.kt`（L176-181, L667-671）、`ui/DeckViewModel.kt`（L886-960）、`ui/markdown/MarkdownParser.kt`、`ui/markdown/MarkdownView.kt`
- **预估工作量**：**M**

#### REQ-03 · 通知收件箱深链路由与已读/筛选管理
- **用户场景/痛点**：用户收到 Issue 提及或 PR 评审请求通知后，点击 `InboxCard` 只能跳到仓库 Overview（`RepoDeckApp.kt:230, 385`），还要手动翻找具体编号；看完后也无法标记已读，导致收件箱长期堆积。
- **具体需求描述**：
  1. 扩展 `InboxSubject` 解析 `url` 与 `latest_comment_url`（`Models.kt:94`），将 API 地址映射为对应仓库下的具体 Issue/PR/Release/Commit 路由；点击通知直接打开目标讨论详情（支持回退到收件箱列表）。不支持的类型给出明确提示并允许在浏览器打开。
  2. 在 `GitHubApi` 新增单条标记已读（`PATCH /notifications/threads/{thread_id}`）、全部标记已读（`PUT /notifications`）与取消订阅线程（`PUT /notifications/threads/{thread_id}/subscription`）。
  3. 在 Inbox 顶部提供紧凑筛选 Chip（未读 / 参与 / 全部）与「全部标为已读」（带二次确认）操作；每条通知支持快捷标为已读，以服务端返回为准更新列表。
- **验收口径**：
  - 点击 Issue/PR/Release 类型的通知条目，直接进入对应讨论/发布详情页并加载评论。
  - 单条已读与全部已读均发送真实 HTTP 请求并按响应更新状态，失败时保留条目并提示错误（403 时说明需 Classic PAT `notifications` 权限）。
  - 补充 `GitHubApiTest` 对通知路由解析、已读/全部已读接口的 MockWebServer 测试。
- **涉及模块/文件**：`data/Models.kt`（L94-105）、`data/GitHubApi.kt`（L162-166）、`ui/DeckViewModel.kt`、`ui/RepoDeckApp.kt`（L230, L370-390）
- **预估工作量**：**M**

#### REQ-04 · Room 持久化离线缓存（按账号隔离）与 ETag 条件请求
- **用户场景/痛点**：当前会话内缓存仅存于内存，关闭仓库（`DeckViewModel.kt:409, 416`）或重启 App 后全部丢失；通勤/弱网环境无法查看已读 README/Issue，且反复切换极易触碰未登录 60 次/小时的 GitHub 限流。
- **具体需求描述**：
  1. 引入 Room 持久化层，为首页列表（Discover/Repos/Stars/Inbox）、仓库概览、README、Issue/PR 列表与评论、Release 列表建立轻量缓存表，**每条记录强制绑定 `accountScope`（`guest` 或 `accountId`）**，切换/移除/登出账号时严格按 `accountScope` 隔离或彻底清除私有仓库缓存。
  2. 在 `GitHubApi` 支持保存响应头 `ETag` 与 `Last-Modified`，刷新时携带 `If-None-Match`；收到 `304 Not Modified` 时直接复用本地缓存且不消耗 GitHub API 配额。
  3. 解析并缓存 `X-RateLimit-Remaining` / `X-RateLimit-Reset` 与 `Retry-After`，403/429 提示中展示具体恢复倒计时/时间；默认先渲染本地缓存（带「离线/已缓存」轻提示），仅在首次无缓存、超出 TTL 或用户显式下拉刷新时发网络请求。
  4. 控制缓存磁盘上限（如 LRU 清理超期与超容正文，不持久化超过 256 KiB 的大文件），适配 2GB 低存储设备。
- **验收口径**：
  - 断网状态下重启 App，仍可流畅浏览最近查看过的列表、仓库 README 与 Issue 讨论，并显示清晰的离线状态提示。
  - 账号 A 查看私有仓库后切换到账号 B 或退出登录，数据库中不再可读账号 A 的私有数据（单测 + 仪器测试验证）。
  - 对未变更资源触发刷新发送 `If-None-Match`，服务端返回 304 时 UI 正常完成刷新且不报错。
- **涉及模块/文件**：`app/build.gradle.kts`、新增 `data/cache/*`（Room Database/DAO/Entities）、`data/GitHubApi.kt`、`ui/DeckViewModel.kt`
- **预估工作量**：**L**

#### REQ-05 · 2GB 内存级代码/Markdown 渲染虚拟化与 Tab 滑动手势冲突修复
- **用户场景/痛点**：
  1. `CodeCard` 将最多 1500 行源码塞入普通 `Column` 一次性组合测量（`RepoDeckApp.kt:1177-1197`），在中低端 2GB RAM Android 设备上打开数百行源文件时出现明显掉帧或内存尖峰。
  2. `DetailScreen` 外层使用 `detectHorizontalDragGestures` 切 Tab（`RepoDeckApp.kt:770-782`），在横向滑动代码块、Markdown 表格或 Topics 时容易误触发切页或滑动生硬无跟手动画。
  3. 阅读代码或 README 围栏代码块时没有「一键复制」入口，手机端手动拖选整段命令极不顺手。
- **具体需求描述**：
  1. 重构源码文件阅读页：将 `CodeCard` 拆为直接由 `LazyColumn` 按行（或按 20–40 行分块）虚拟化渲染的列表项，移除单 `Column` 承载 1500 行的做法；词法高亮计算移至 `Dispatchers.Default` 异步执行，避免阻塞主线程首帧。
  2. 长 Markdown 文档（`MarkdownView.kt:67-102`）按顶层 `MdBlock` 粒度挂接到外层 `LazyColumn`（或分块渲染），减少大文档一次性布局开销，并明确释放不可见大图内存（配合 Coil 内存缓存上限配置）。
  3. 将仓库详情 5 个 Tab 切换迁移至 Compose 原生 `HorizontalPager`（与 `ScrollableTabRow` 双向同步），正确协调子组件 `horizontalScroll` 的嵌套滚动，仅在子容器滚至边缘后才翻页。
  4. 为 Markdown 围栏代码块与源码阅读页增加「复制」图标按钮（触控 ≥48dp，复制后轻提示已复制）。
- **验收口径**：
  - 打开 1500 行 Kotlin/JSON 文件首帧流畅无 ANR，快速上下滚动帧率稳定，且词法高亮不在主线程执行。
  - 在代码块或宽表格上左右滑动时不再误切 Tab；在普通正文区域左右滑动有跟手翻页动画。
  - 点击代码块/文件复制按钮可将完整纯文本写入系统剪贴板。
- **涉及模块/文件**：`ui/RepoDeckApp.kt`（L770-895, L1177-1204）、`ui/markdown/MarkdownView.kt`、`ui/markdown/CodeText.kt`
- **预估工作量**：**M**

#### REQ-06 · Material 3 设计系统收口、触控/字号合规、顶部减冗余与安全交互补齐
- **用户场景/痛点**：
  1. 当前搜索框保持了紧凑单行（`height(44.dp)`），但内部清除/搜索按钮尺寸写死 `30.dp`（`RepoDeckApp.kt:269-274`），手指点击极易误触，不符合 ≥48dp 触控规范。
  2. 圆角在 `RepoDeckApp.kt` 中散落十余种魔数（`8/11/12/13/15/16/17/18/20/21/24/25.dp`），卡片边界与层次不够统一；`HomeHeader` 显示 `GITHUB WORKSPACE` 副标题且下方又叠加大号 `ScreenHeading` 宣传语（`RepoDeckApp.kt:133-139, 215-225, 290-295`），挤占首屏有效列表空间。
  3. 代码正文与编辑器字号为 `bodySmall`(12sp)/`13.sp`（`RepoDeckApp.kt:1088, 1193`），手机上长时间阅读吃力。
  4. 评论列表点击 `Delete` 立即向 GitHub 发 `DELETE` 请求，无二次确认（`RepoDeckApp.kt:719, 948`）；编辑 README/文件被塞在 `max = 440.dp` 的 `AlertDialog` 里（`RepoDeckApp.kt:1065-1097`），软键盘弹出后几乎看不到代码；列表刷新只能点右上角图标，缺少下拉刷新。
- **具体需求描述**：
  1. 在 `Theme.kt` 定义统一的 Material 3 `Shapes`（如 `extraSmall=8.dp / small=12.dp / medium=16.dp / large=20.dp`）与可读 `Typography`，清理 `RepoDeckApp.kt` 与 `MarkdownView.kt` 中的分散圆角魔数。
  2. 保持紧凑单行搜索框视觉高度精炼（外框 48dp 或视觉 44dp + 内部交互目标最小 48dp 触控区），全面排查所有 `IconButton` / `TextButton` / 列表行确保触控热区 ≥48dp；正文、评论正文、错误提示与默认代码阅读/编辑字号统一 ≥14sp（次要元信息标签维持 `labelMedium` 12sp 清晰区分层级）。
  3. 精简顶部导航：移除 `HomeHeader` 的 `"GITHUB WORKSPACE"` 副标题与各 Tab 顶部大片 `ScreenHeading` 宣传描述，TopAppBar 直接显示当前页名称（如「Discover / Repos / Stars / Inbox / Account」），首屏即内容。
  4. 为删除评论增加二次确认弹窗；为首页及仓库详情各列表增加 Material 3 `PullToRefreshBox` 下拉刷新；将 `FileEditDialog` 升级为全屏编辑页（支持未保存退出二次确认与「编辑 / 预览」切换）。
- **验收口径**：
  - 全应用无 `< 48dp` 实际可点击热区（含紧凑搜索框内清除与提交按钮）；正文与代码默认字号 ≥14sp。
  - 首屏（Discover/Repos/Stars/Inbox/Account）均无大片宣传占位块，Repos/Stars/Inbox 进入后首条卡片位置明显上移。
  - 删除评论必须经确认弹窗才发起 `DELETE`；下拉列表可触发刷新；全屏编辑器在软键盘弹起时保持编辑区可用。
- **涉及模块/文件**：`ui/Theme.kt`、`ui/RepoDeckApp.kt`、`ui/markdown/MarkdownView.kt`
- **预估工作量**：**M**

#### REQ-07 · ViewModel 可测试性重构与真机验收基线落地
- **用户场景/痛点**：`DeckViewModel` 承载 962 行核心状态机、缓存、写操作与多账号逻辑，却因直接实例化 `GitHubApi()` 与 `TokenStore(application)`（`DeckViewModel.kt:111-112`）而完全没有单元测试；同时 `docs/ROADMAP.md:9` 的真机验收长期未闭环。
- **具体需求描述**：
  1. 为 `GitHubApi` 与 `TokenStore` 抽离最小接口（或支持构造函数注入 + `ViewModelProvider.Factory`），不引入重型 DI 框架以维持轻量定位。
  2. 新增 `DeckViewModelTest`，覆盖：多账号切换失败回滚、登出自动切换下一账号、会话代际丢弃过期响应、缓存命中与显式刷新失效、`openInternalLink` 各种路径与栈回退、Tag 只读保护、401/403/409/429 错误处理。
  3. 形成可复用的真机验收检查清单（低端 2GB 机型 + 常规手机 + 平板横屏、浅色/深色、TalkBack、弱网/断网、Token 过期、二进制/超限文件），补齐 `docs/ROADMAP.md:9` 验收资产。
- **验收口径**：
  - `DeckViewModelTest` 全部用例在纯 JVM `testDebugUnitTest` 下稳定通过（无 Android 真机依赖）。
  - 真机走查清单逐项有实测记录与问题闭环（不伪造结果）。
- **涉及模块/文件**：`ui/DeckViewModel.kt`、`MainActivity.kt`、新增 `test/.../ui/DeckViewModelTest.kt`、`docs/ROADMAP.md`
- **预估工作量**：**M**

---

### P1 · 下一阶段（高频开发者日常工作流）

#### REQ-08 · Pull Request 变更文件 Diff 阅读与元数据/CI Checks 状态
- **用户场景/痛点**：移动端看 PR 最常见的动作是「看改了哪些文件、代码 diff 有没有明显问题、CI 过没过」。目前 RepoDeck 里 PR 只能看描述和普通评论（`RepoDeckApp.kt:671-754`），无法完成任何实质性 PR 查验。
- **具体需求描述**：
  1. 新增 PR 详情接口：`GET /repos/{owner}/{repo}/pulls/{number}`（解析 `head`/`base` 分支、`merged`/`mergeable_state`、`additions`/`deletions`/`changed_files`、`requested_reviewers`）、`GET /repos/{owner}/{repo}/pulls/{number}/files`（分页）与 `GET /repos/{owner}/{repo}/commits/{sha}/check-runs`。
  2. 在 PR 详情内增加紧凑二级切换（讨论 / 变更文件 / Checks）：
     - 讨论页顶部展示分支流向（`head → base`）、合入状态徽章、增删统计与 Checks 汇总条；
     - 变更文件页展示文件列表（新增/修改/删除/重命名 + `+N / -M`），点击展开或进入统一 Diff 视图；扩展 `CodeHighlighter` 支持 `diff`/`patch` 的 `+` 新增行、`-` 删除行、`@@` hunk 头着色（深浅色语义色），并沿用虚拟化渲染与大 patch 截断保护。
- **验收口径**：
  - 可在应用内完整查看任意公开/有权限私有 PR 的分支信息、CI 检查项状态与逐文件 Unified Diff。
  - 超过单文件阈值或二进制变更的文件给出明确提示并可跳转 GitHub 查看，不发生 OOM。
  - 补齐 `GitHubApiTest` 与 `CodeHighlighterTest`（diff 高亮）单测。
- **涉及模块/文件**：`data/Models.kt`、`data/GitHubApi.kt`、`ui/DeckViewModel.kt`、`ui/RepoDeckApp.kt`、`ui/markdown/CodeHighlighter.kt`、`ui/markdown/CodeText.kt`
- **预估工作量**：**L**

#### REQ-09 · Pull Request Review 审批与显式确认合并
- **用户场景/痛点**：开发者通勤或值班时收到紧急 Hotfix PR，在手机上看完 Diff 与 CI 后希望能直接 Approve 或合并，无需切到移动端网页反复登录。
- **具体需求描述**：
  1. 新增 `POST /repos/{owner}/{repo}/pulls/{number}/reviews`（支持 `APPROVE`、`REQUEST_CHANGES`、`COMMENT` 三种事件与可选评审说明）和 `PUT /repos/{owner}/{repo}/pulls/{number}/merge`（支持按仓库允许策略选择 `merge` / `squash` / `rebase` 并携带 `sha` 防并发误合并）。
  2. 所有审批与合并操作必须经过**显式二次确认弹窗**（清晰展示 PR 编号、目标分支、Commit SHA 与合并方式），禁止自动重试；提交后重新拉取 PR 状态进行服务端校验。
  3. 明确区分权限不足（403/404）、合并冲突（405/409）与分支保护拒绝，给出可操作错误说明。
- **验收口径**：
  - Approve / Request Changes / Merge 均走真实 API 且携带预期 JSON 字段，失败时绝不伪造已合并/已批准状态。
  - `GitHubApiTest` 覆盖三种 Review 事件、合并请求体（含 `sha` 与 `merge_method`）及 405/409 冲突场景。
- **涉及模块/文件**：`data/GitHubApi.kt`、`data/Models.kt`、`ui/DeckViewModel.kt`、`ui/RepoDeckApp.kt`、`test/.../GitHubApiTest.kt`
- **预估工作量**：**M**

#### REQ-10 · 新建 Issue 与标签/指派/里程碑展示及仓库内搜索筛选
- **用户场景/痛点**：目前能编辑和评论已有 Issue，却无法新建 Issue；列表卡片缺少标签（Labels）、评论数、指派人等关键分拣信息（`Models.kt:44-56`），且 `README.md:19` 提到的 Issue/PR 列表搜索实际上缺失。
- **具体需求描述**：
  1. 扩展 `WorkItem` 解析 `labels`（含名称与十六进制颜色）、`assignees`、`milestone`、`comments`（评论数）、`created_at`、`state_reason`，在 `WorkCard` 与详情页清晰呈现。
  2. 在 Issues Tab 为已登录用户提供「新建 Issue」入口（全屏编辑页，支持标题、Markdown 正文与实时预览、可选标签/指派人/里程碑），调用 `POST /repos/{owner}/{repo}/issues`，创建成功后直接进入新 Issue 详情并刷新列表缓存。
  3. 在 Issues / PRs Tab 顶部增加**紧凑单行搜索框**（复用统一搜索框组件，后端使用 `/search/issues?q=repo:{owner}/{name}+is:{issue|pr}+...`）以及按标签、状态筛选。
- **验收口径**：
  - 已登录有写权限账号可成功创建 Issue 并立即在应用内看到服务端返回的编号与详情；只读或未登录状态给出清晰引导。
  - Issues/PRs 列表支持按关键词与 open/closed/all 及标签组合过滤，结果与 GitHub 网页一致。
  - 标签颜色在深浅色主题下均保证文本对比度可读。
- **涉及模块/文件**：`data/Models.kt`、`data/GitHubApi.kt`、`ui/DeckViewModel.kt`、`ui/RepoDeckApp.kt`
- **预估工作量**：**M**

#### REQ-11 · Issue/PR 完整讨论体验（Reactions、引用回复、PR 行内评审评论与时间线）
- **用户场景/痛点**：真实 GitHub 讨论中大量关键信息在 PR 行内代码评审评论（Review Comments）、状态变更事件（谁在何时合并/关闭/关联了哪个 PR）以及表情回应（+1/🚀）里；目前只拉取 `/issues/{n}/comments`（`GitHubApi.kt:264`），信息残缺严重。
- **具体需求描述**：
  1. 支持展示与切换 Issue/PR 主体及评论的 Reactions（`+1/-1/laugh/hooray/confused/heart/rocket/eyes`，调用 GitHub Reactions REST API）。
  2. 在评论卡片增加「引用回复」按钮，点击自动以 `> ...` 格式带入评论框。
  3. 对 PR 接入 Review 摘要（`/pulls/{n}/reviews`）与行内代码评审评论（`/pulls/{n}/comments`，附带 `path` 与 `diff_hunk` 上下文预览），以及按时间排序的关键事件节点（Merged/Closed/Reopened/Renamed）。
- **验收口径**：
  - PR 讨论页可看到代码行内评审意见及其对应的代码片段上下文，不再出现「评论凭空消失」的错觉。
  - 点击 Reaction 图标后经服务端返回更新计数与高亮态；引用回复正确插入格式化引用块。
- **涉及模块/文件**：`data/Models.kt`、`data/GitHubApi.kt`、`ui/DeckViewModel.kt`、`ui/RepoDeckApp.kt`
- **预估工作量**：**L**

#### REQ-12 · Release 附件（APK 等）展示与系统下载器安全下载
- **用户场景/痛点**：Android 开发者和极客用户逛 GitHub Releases 的最高频诉求之一就是直接下载发布的 `.apk`、压缩包或校验文件（包括更新 RepoDeck 自身预览版）。目前 `Release` 模型连 `assets` 字段都未解析（`Models.kt:82-92`）。
- **具体需求描述**：
  1. 扩展 `Release` 模型解析 `assets`（`id`、`name`、`size`、`download_count`、`content_type`、`browser_download_url`、`url`）。
  2. 在 Release 详情页的 Markdown 说明下方展示「Assets」列表，标注文件名、格式化体积与下载次数。
  3. 点击公开仓库附件时，校验 URL 协议为 HTTPS 后移交 Android 系统 `DownloadManager`（或外部浏览器）执行下载，并清晰显示来源仓库与文件名；私有仓库附件不直接暴露未授权明文链接，明确提示权限或跳转浏览器处理，避免泄露 Token 至重定向目标域名（坚守 `GitHubApi` 不向第三方域名透传 Authorization 的安全红线）。
- **验收口径**：
  - 打开包含多个 Assets 的 Release 详情，完整列出附件名称、大小与下载数。
  - 点击公开 Release 的 `.apk` 可通过系统下载管理器正常下载且状态栏可见进度；私有仓库不会发生 Token 跨域名泄漏。
- **涉及模块/文件**：`data/Models.kt`（L82-92）、`ui/RepoDeckApp.kt`（L685-705, L884-905）、`test/.../GitHubApiTest.kt`
- **预估工作量**：**S**

#### REQ-13 · 全局搜索扩展（Issue/PR/用户）、原生用户主页与个人列表筛选
- **用户场景/痛点**：
  1. Discover 仅能搜仓库（`GitHubApi.kt:118`），想搜某个报错对应的 Issue 或搜某位开源作者时无能为力。
  2. 点击仓库作者、评论作者或 `github.com/{username}` 链接无法在应用内查看对方主页及仓库列表（`DeckViewModel.kt:890` 直接放弃处理）。
  3. `Repos` 与 `Stars` 列表无过滤/排序功能（`RepoDeckApp.kt:215-248`），仓库或 Star 上百后查找极慢。
- **具体需求描述**：
  1. 在 Discover 紧凑单行搜索框下方提供轻量范围切换 Chip（仓库 / Issues & PRs / 用户），分别对接 `/search/repositories`、`/search/issues`、`/search/users`。
  2. 新增原生 `UserProfile` 详情视图（用户信息、统计、公开仓库、Starred、组织列表），支持从仓库卡片/评论头像/`openInternalLink`（单段非保留路径 `github.com/{login}`）进入并纳入导航回退栈。
  3. 在 `Repos` 与 `Stars` 页顶部提供紧凑单行过滤框（支持已加载项即时本地过滤 + 排序/归属类型筛选如 All / Owner / Member）。
- **验收口径**：
  - 可在 Discover 切换搜索仓库、跨仓库 Issue/PR 与 GitHub 用户，点击结果均在应用内打开对应详情。
  - 点击评论作者或 `https://github.com/octocat` 链接在应用内打开原生用户主页，返回键回到原页面。
  - Repos/Stars 支持快速按名称过滤和排序切换，且切 Tab 保留过滤态不重复发请求。
- **涉及模块/文件**：`data/GitHubApi.kt`、`data/Models.kt`、`ui/DeckViewModel.kt`、`ui/RepoDeckApp.kt`
- **预估工作量**：**M**

#### REQ-14 · 代码浏览进阶（Commit 历史、仓库内快速找文件、图片预览与新建文件）
- **用户场景/痛点**：查看仓库代码时，用户经常想看「最近几次提交改了什么」「快速定位某个深层目录的文件」「直接看仓库里的架构图/截图（当前二进制一刀切只能跳浏览器）」以及「在分支上新建一个文件」。
- **具体需求描述**：
  1. **Commit 历史**：在 Code Tab 分支选择器旁提供「Commits」入口，调用 `GET /repos/{owner}/{repo}/commits?sha={ref}` 分页展示提交记录（标题、作者、短 SHA、时间），点击调用 `GET /repos/{owner}/{repo}/commits/{sha}` 复用 REQ-08 的 Diff 视图查看改动。
  2. **快速找文件**：基于 `GET /repos/{owner}/{repo}/git/trees/{ref}?recursive=1`（截断或超大树时友好提示）提供紧凑单行路径模糊搜索，一键直达目标文件。
  3. **图片文件原生预览**：在 Code Tab 点击常见图片格式（`.png/.jpg/.jpeg/.webp/.gif`，限制合理大小）时，利用已引入的 Coil 组件直接原生预览（支持缩放），公开仓库使用 `download_url`，私有仓库遵循不泄露凭据原则处理。
  4. **新建 UTF-8 文本文件**：在非 Tag 分支的目录页提供「新建文件」入口，输入相对路径、内容与 Commit Message 后调用 Contents API `PUT`（不传 `sha`）创建并刷新目录。
- **验收口径**：
  - 可浏览任意分支的 Commit 列表与单次提交 Diff；可在中等仓库内按文件名模糊跳转；图片文件能在应用内正常显示；可在自己有写权限的分支创建新文本文件并经服务端校验显示。
- **涉及模块/文件**：`data/GitHubApi.kt`、`data/Models.kt`、`ui/DeckViewModel.kt`、`ui/RepoDeckApp.kt`
- **预估工作量**：**L**

#### REQ-15 · Android App Links / 系统分享直达与完整简体中文本地化
- **用户场景/痛点**：
  1. 用户在微信、Telegram、邮件或浏览器点到一个 GitHub 链接时，系统无法呼出 RepoDeck，违背「链接优先应用内跳转」的顺滑体验（`AndroidManifest.xml:10-16` 仅有 LAUNCHER Intent）。
  2. 仓库文档与官网面向中英双语用户，但 App 内 100+ 处文案全部硬编码英文，仅 `app_name` 在 `strings.xml:1-3`。
- **具体需求描述**：
  1. 在 `AndroidManifest.xml` 为 `MainActivity` 增加 `ACTION_VIEW`（匹配 `https://github.com/...`）与 `ACTION_SEND`（纯文本内提取 `github.com` URL）的 Intent Filter，在 `MainActivity`（含 `onNewIntent` / `singleTop`）将链接转交 `DeckViewModel.openInternalLink`；对暂不支持的 GitHub 路径提供一键转交浏览器按钮，避免死循环。
  2. 抽离 `RepoDeckApp.kt`、`MarkdownView.kt`、`DeckViewModel.kt`、`GitHubApi.kt` 中的所有用户可见文案至 `res/values/strings.xml`（使用标准 `stringResource` / 错误码映射，避免把业务文案硬编码在数据层），并补齐高质量 `res/values-zh-rCN/strings.xml`。
- **验收口径**：
  - 通过 `adb shell am start -a android.intent.action.VIEW -d "https://github.com/congduan/repodeck/issues/1"` 可冷启动或热唤醒直达对应 Issue 页；系统语言切为简体中文后，全应用（导航、空态、错误态、弹窗、按钮）无残留未翻译英文界面文案。
- **涉及模块/文件**：`app/src/main/AndroidManifest.xml`、`MainActivity.kt`、`res/values/strings.xml`、新增 `res/values-zh-rCN/strings.xml`、`ui/RepoDeckApp.kt`、`ui/DeckViewModel.kt`、`data/GitHubApi.kt`
- **预估工作量**：**M**

---

### P2 · 远期规划（进阶 Android 体验与可持续分发）

#### REQ-16 · GitHub Actions 工作流状态、Job 日志阅读与受控重跑
- **用户场景/痛点**：推送代码或合并 PR 后，开发者希望在手机上随时确认 CI 构建是否通过、失败在哪一步、必要时一键重跑失败的 Job。
- **具体需求描述**：
  1. 在仓库详情增加 Actions 入口（或在 Releases/更多中按需加载，避免详情顶栏 Tab 过挤），对接 `GET /repos/{owner}/{repo}/actions/runs` 与 `GET /repos/{owner}/{repo}/actions/runs/{run_id}/jobs`。
  2. 展示步骤耗时与结论；支持查看纯文本步骤日志（严格大小上限保护 + 虚拟化只读视图，处理重定向下载日志时绝不把 GitHub Token 带往 Azure/CDN 临时签名 URL）。
  3. 对具备 `actions:write` / `workflow` 权限的账号提供「重跑失败 Jobs」（`POST .../rerun-failed-jobs`），需二次确认。
- **验收口径**：
  - 可分页浏览 Workflow Runs 与 Jobs 状态；查看日志不发生 Token 向重定向域泄漏（MockWebServer 验证）；重跑操作具备确认弹窗与权限错误提示。
- **涉及模块/文件**：`data/GitHubApi.kt`、`data/Models.kt`、`ui/DeckViewModel.kt`、`ui/RepoDeckApp.kt`
- **预估工作量**：**L**

#### REQ-17 · 外观主题设置、Material You 动态取色与阅读排版偏好
- **用户场景/痛点**：当前主题只能被动跟随系统深浅色（`Theme.kt:29`），且 `styles.xml:3` 硬编码了 `windowLightStatusBar=true`；部分开发者希望强制深色护眼、开启 Android 12+ 动态取色，或调节代码阅读字号与自动换行。
- **具体需求描述**：
  1. 在 Account 页下沉「外观与阅读设置」分组（本地 DataStore/SharedPreferences 存储，不含凭据）：主题模式（跟随系统 / 浅色 / 深色）、Material You 动态取色开关（API 31+ 默认可切）、代码字号（14sp / 15sp / 16sp）及代码自动换行开关。
  2. 修复 `MainActivity.kt:13` 与 `styles.xml:2-7`，按当前实际深浅色动态调用 `enableEdgeToEdge(statusBarStyle = ..., navigationBarStyle = ...)`，彻底消除暗色模式下状态栏图标发黑不可见问题。
- **验收口径**：
  - 切换浅色/深色/动态取色即时生效且状态栏、导航栏图标对比度在浅暗两套主题下均正常；重启 App 偏好保留。
- **涉及模块/文件**：`ui/Theme.kt`、`MainActivity.kt`、`res/values/styles.xml`、`ui/RepoDeckApp.kt`
- **预估工作量**：**S**

#### REQ-18 · 平板/折叠屏自适应双栏（List-Detail）与键盘/TalkBack 无障碍完善
- **用户场景/痛点**：当前 `>= 720.dp` 宽屏仅把底栏换成了 `NavigationRail`，主体仍是居中单栏（`RepoDeckApp.kt:70-108`），在平板或折叠屏展开态下浪费大量横向空间；部分自定义可点击行与图标缺少完整无障碍语义。
- **具体需求描述**：
  1. 在宽屏（如 `>= 840.dp`）下采用 Material 3 自适应 List-Detail 双栏布局：左侧保留仓库/通知/Issue 列表，右侧实时展示选中详情，保持单 `StateFlow` 状态一致。
  2. 补齐全部无障碍语义：图标按钮 `contentDescription`、列表状态播报（选中/未读/已 Star）、合并卡片语义节点避免 TalkBack 逐字琐碎朗读；支持外接键盘焦点环与常用快捷键（`/` 聚焦搜索、`Esc` 返回、`R` 刷新）。
- **验收口径**：
  - 平板模拟器/真机横屏下列表与详情同步显示且旋转屏幕不丢状态；TalkBack 完整走查 Discover → 仓库详情 → 评论发布无焦点陷阱与无标签按钮。
- **涉及模块/文件**：`ui/RepoDeckApp.kt`、`ui/markdown/MarkdownView.kt`
- **预估工作量**：**L**

#### REQ-19 · 可选省电后台通知轮询（WorkManager）与轻量桌面小组件
- **用户场景/痛点**：既然没有自建中转推送服务器（保护隐私定位），如果用户想要轻量的新通知提醒，只能依赖本机直连 GitHub 的低频省电检查。
- **具体需求描述**：
  1. 默认**完全关闭**后台同步；用户显式开启并授予通知权限（Android 13+ `POST_NOTIFICATIONS`）后，通过 `WorkManager` 按用户可选间隔（如 30 分钟 / 1 小时 / 仅 Wi-Fi / 遵循 GitHub `X-Poll-Interval` 头）在后台使用 `If-Modified-Since`/`ETag` 检查当前活跃账号未读通知并弹出系统通知，点击直达对应讨论。
  2. 提供 1–2 个极简 Glance 桌面小组件（未读通知计数快捷入口 / 最近 Star 或常用仓库直达）。
- **验收口径**：
  - 未开启时零后台唤醒、零额外网络流量；开启后遵循 `X-Poll-Interval` 与网络/省电约束，登出账号立即取消所有挂起任务并清理通知。
- **涉及模块/文件**：`app/build.gradle.kts`、`AndroidManifest.xml`、新增 `data/sync/*`、`ui/widget/*`
- **预估工作量**：**L**

#### REQ-20 · 可复现正式签名构建、F-Droid 评估与工程卫生治理
- **用户场景/痛点**：目前仅发布预览密钥签名的 APK，且存在多处细节滞后（`GitHubApi.kt:59` 仍发送 `User-Agent: RepoDeck-Android/0.1`；`SUPPORT.md:12` 仍写着「无 Markdown 渲染与 Issue 写操作」；`website/index.html:214` 路线描述滞后于 `v0.5.0`）。
- **具体需求描述**：
  1. 建立脱离 Git 的正式发布签名方案与可复现构建验证，整理完整开源依赖清单并评估提交 F-Droid（纯开源、无闭源 GMS/Firebase、无埋点天然契合 F-Droid 标准）。
  2. `User-Agent` 动态绑定 `BuildConfig.VERSION_NAME`（如 `RepoDeck-Android/0.5.0`）；在 CI 中增加基础文档/版本一致性检查与 Baseline Profile 生成准备，持续维持低安装包体积与冷启动速度。
- **验收口径**：
  - 请求头 `User-Agent` 与 `versionName` 一致；发布流程有明确可复现构建说明与权限范围文档；F-Droid 元数据清单检查无闭源阻塞项。
- **涉及模块/文件**：`app/build.gradle.kts`、`data/GitHubApi.kt`（L59）、`SUPPORT.md`、`website/index.html`、`.github/workflows/*`
- **预估工作量**：**S**

---

## 三、明确拒绝 / 不该做的反需求（保护产品定位与用户偏好）

| 编号 | 明确拒绝项 | 拒绝理由与定位边界 |
|---|---|---|
| **ANTI-01** | **禁止引入 WebView 套壳渲染（包括登录、README、Diff、评论）** | 破坏 RepoDeck「纯原生、零远程 HTML/JS 执行、2GB 低内存可控、~1.5MB 轻体量」的根本护城河。不支持的极长尾操作（如仓库危险设置、账单、组织 SSO 管理）继续显式交由系统浏览器处理，而非塞一个内置 WebView。 |
| **ANTI-02** | **禁止自建任何后端代理、中转 OAuth 服务或推送中继服务器** | 保持「设备直连 `api.github.com` / `github.com`、令牌绝不离开用户设备」的强隐私承诺。OAuth 只采用无需 `client_secret` 的 Device Flow，通知提醒只采用本地可选直连轮询（WorkManager），绝不经由第三方服务端转发凭据或私有仓库内容。 |
| **ANTI-03** | **禁止集成任何统计埋点、崩溃上报 SDK 或广告/归因库** | 保持零遥测、零第三方闭源 SDK 依赖（既保护隐私，也是轻量化与 F-Droid 准入前提）。排错依靠本地可读错误提示、可导出脱敏诊断信息（不含 Token/私有内容）与开源社区 Issue 反馈。 |
| **ANTI-04** | **禁止使用左侧抽屉导航（NavigationDrawer）或顶部大片宣传/Hero 占位区** | 明确违背已确认的交互规范与高频单手效率：手机端坚持底部 `NavigationBar`（5 个核心一级入口足够清晰），宽屏坚持 `NavigationRail`；去掉冗余副标题（如 `GITHUB WORKSPACE`）与宣传语卡片，保证首屏最大信息密度。 |
| **ANTI-05** | **禁止做成重度代码 IDE 或重度社交信息流（Home Feed 推荐/热榜灌水/LSP/Git 本地克隆）** | 移动端核心场景是「发现、阅读、分拣、评审、快速修补」。不内置本地 JGit 克隆/合并冲突解决器/LSP 补全，也不引入类微博的动态推荐流或虚构指标面板，防止 App 膨胀失焦、拖垮 2GB 设备性能。 |

---

## 四、UI / 交互与信息架构具体建议（Material 3 + 2GB 性能约束）

### 1. 信息架构与导航收敛
- **一级导航保持 5 Tab（无左侧抽屉）**：`Discover` / `Repos` / `Stars` / `Inbox` / `Account` 结构清晰合理，手机端底部 `NavigationBar`、宽屏（`>= 720.dp`）左侧 `NavigationRail`（`RepoDeckApp.kt:70-100`）。
- **顶部栏减负**：
  - 移除 `HomeHeader` 中固定占位且无信息增量的 `"GITHUB WORKSPACE"` 副标题（`RepoDeckApp.kt:136`）以及 `Repos`/`Stars`/`Inbox`/`Account` 列表首项占高较大的 `ScreenHeading`（`RepoDeckApp.kt:215-225, 290-295`）。
  - TopAppBar 直接呈现当前页标题（在 `Discover` 页可考虑保留品牌图标 +「Discover」），右侧保留头像（或账号切换入口）与刷新按钮（配合下拉刷新作为辅助）。
- **搜索框保持紧凑单行且触控达标**：
  - 维持 `v0.4.2` 确立的单行紧凑风格（`RepoDeckApp.kt:251-275`），将整行视觉高度微调至 `46–48.dp`（或外框 `44.dp` 配合 `minimumInteractiveComponentSize()` 外扩触控区），将清除与搜索按钮的有效点击热区从 `30.dp` 提升至 `>= 48.dp`；并复用该紧凑单行搜索组件到 Issues/PRs 与 Repos/Stars 的筛选中。
- **详情页二级导航与手势协调**：
  - 保持 `Overview / Code / Issues / PRs / Releases` 5 个核心 Tab（未来 Actions 可放在 Overview 快捷状态入口或更多，避免 Tab 过多导致手机端频繁横滑）。
  - 用 `HorizontalPager` 替换手写 `detectHorizontalDragGestures`（`RepoDeckApp.kt:770-782`），彻底解决与代码/表格横向滚动的冲突。

### 2. Material 3 Token 与视觉一致性规范
- **统一圆角与描边体系**（落地在 `Theme.kt`）：
  - 当前 `RepoDeckApp.kt` 中出现 `6/8/10/11/12/13/15/16/17/18/20/21/24/25.dp` 等 14 种不同圆角。建议收敛为标准 4 档：
    - `extraSmall = 8.dp`（标签 BadgeTag、小图片）
    - `small = 12.dp`（紧凑搜索框、代码块、列表行、RefRow）
    - `medium = 16.dp`（RepoCard、InboxCard、WorkCard、CommentCard、MarkdownCard、ErrorPanel）
    - `large = 20.dp`（概览主卡、Account 主卡、弹窗容器）
- **字号与可读性底线（正文 ≥14sp，触控 ≥48dp）**：
  - 列表摘要、Markdown 段落、评论正文、错误说明统一使用 `bodyMedium`（`14.sp`，行高 `20–22.sp`），不再用 `bodySmall`（`12.sp`）渲染错误提示或重要正文。
  - 代码阅读器（`CodeCard`、`MarkdownView` 代码块）与代码编辑器（`FileEditDialog`）默认字号由 `12–13.sp` 提升至 `14.sp`（等宽字体，行高 `20.sp`），兼顾单屏展示列数与手机可读性。
  - 所有卡片内操作行（如 `ContentRow`、`RefRow`、`AccountsCard` 行、`CommentCard` 编辑/删除按钮）显式保证 `heightIn(min = 48.dp)` 或标准 `48.dp` 触控区。
- **状态反馈与防误操作**：
  - 写操作（删除评论、全部标为已读、合并 PR、登出）统一使用二次确认；轻量成功反馈（如「已复制」「已提交」）可改用 `SnackbarHost` 替代页面顶部易随滚动消失的静态 `Text(writeNotice)`。

### 3. 面向 2GB RAM 设备的性能约束建议
1. **严禁大 `Column` 一次性承载全文件**：`CodeCard`（`RepoDeckApp.kt:1177-1197`）必须改为 `LazyColumn` 按行/按块虚拟化，并把 `CodeHighlighter.tokenize` / `tokensByLine` 移出重组主线程（在 `produceState` + `Dispatchers.Default` 计算）。
2. **Markdown 分块惰性渲染 + 图片内存封顶**：`MarkdownCard`（`MarkdownView.kt:67-102`）按块作为外层 `LazyColumn` item 渲染；为全局 Coil `ImageLoader` 配置保守的内存缓存比例（例如占可用堆 15% 左右）与 `allowRgb565(true)`，防止 README 含大量高清大图/GIF 时触发 OOM。
3. **导航栈与内存缓存有界化**：引入 `detailStack` 时限定栈深度（如 8 层），对内存 `detailCache`/`listCache` 引入 LRU 容量上限，避免长时间连续浏览多仓库导致旧文件文本常驻堆内存。
4. **保持低依赖增量**：引入 Room 时仅启用核心 `room-runtime`/`room-ktx` + KSP，不引入重型反射或全量 DI 框架，持续监控 Release APK 体积与冷启动耗时。

---

## 五、风险与外部依赖

| 风险/依赖项 | 具体影响 | 缓解与决策建议 |
|---|---|---|
| **OAuth App `client_id` 需项目所有者注册拍板**（REQ-01） | Device Flow 虽无需 `client_secret`，但必须在 GitHub 注册公开的 OAuth App / GitHub App 获取 `client_id` 并开启 Device Flow 开关；需决定是注册传统 OAuth App（支持 classic scopes 含 `notifications`/`user`）还是 GitHub App（权限更细但不支持 `/notifications`）。 | **建议项目所有者先拍板注册 OAuth App**（保留 Device Flow 所需 `client_id` 通过 `BuildConfig` 注入，允许社区自构建替换）；同时明确保留 PAT 登录作为高级回退。 |
| **GitHub Classic PAT vs Fine-grained PAT 能力分裂**（REQ-01/03/09/10） | GitHub 官方限制：`/notifications`（收件箱）与 `PATCH /user`（资料编辑）仅 Classic PAT 可用，Fine-grained PAT 不支持（`README.md:54` 已注明）；而写仓库/Issue/PR/Workflow 又涉及不同细粒度权限组合。 | 通过解析响应头 `X-OAuth-Scopes` 识别 Classic 令牌权限，针对 Fine-grained 令牌按接口 403/404 精准提示具体所需权限名，避免用户盲猜。 |
| **GitHub REST API 限流与二级限流**（REQ-04/13/19） | 未登录仅 60 次/小时，登录为 5,000 次/小时，Search API 单独更严格（未登录 10 次/分、登录 30 次/分）；快速切页或高频搜索极易触发 403/429。 | P0 尽早落地 Room 持久化缓存 + `ETag`/`304`（不计配额）；展示 `X-RateLimit-Reset` 恢复时间；对搜索输入框做防抖/仅显式提交；后台轮询严格遵守 `X-Poll-Interval`。 |
| **重定向安全边界与附件/日志下载的矛盾**（REQ-12/14/16） | `GitHubApi` 禁用重定向是为了防止 `Authorization` 头泄漏给第三方域名（`GitHubApi.kt:34-36`、`GitHubApiTest.kt:95-104`），但 Release 私有附件与 Actions 日志下载接口本身会返回 302 指向临时签名 CDN URL。 | 坚持主 API 客户端绝不自动跟随重定向；针对明确需要 302 下载的接口，手动读取 `Location` 后用**不带 `Authorization` 头的独立无凭据请求**（或系统 `DownloadManager`）访问白名单 HTTPS 目标，并写 MockWebServer 单测验证不泄漏凭据。 |
| **Android Keystore 在少数 OEM 机型上的偶发异常**（现有底座） | 少数旧系统或厂商 ROM 在系统升级/锁屏变更后可能出现 `KeyStoreException` 导致密文解密失败（当前 `TokenStore.kt:36, 57` 会触发 `clearAll()` 清空整个多账号保险库）。 | 保持密文损坏时安全清理底线，但建议区分临时可恢复故障与永久密钥失效，在 UI 清晰告知用户重新登录，避免静默清空造成困惑。 |
| **API 版本头与模型兼容性**（`GitHubApi.kt:58`） | 当前请求头写死 `X-GitHub-Api-Version: 2026-03-10`，未来新增接口（PR Reviews/Checks/Actions/Reactions）时需确保 JSON 解析持续开启 `ignoreUnknownKeys = true` 与 `coerceInputValues = true`（`GitHubApi.kt:40`）并做空值防御。 | 所有新增数据模型字段提供合理默认值，并配对真实响应脱敏样本的 MockWebServer 单测。 |
| **测试债与真机验收缺口**（REQ-07） | 当前仅数据层与 Markdown/高亮有单测，UI 与 `DeckViewModel` 缺乏自动化测试，且尚未完成物理设备验收（`docs/ROADMAP.md:9`），后续并行加入 Room/OAuth/PR Diff 易引入回归。 | 在展开 P1 大功能前先完成 REQ-07（`DeckViewModel` 注入重构 + 核心单测 + 首批真机走查）。 |
