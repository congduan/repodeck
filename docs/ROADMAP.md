# Product roadmap

The aim is a high-quality native GitHub client independent from the official app. Security and correctness outrank feature count. Each milestone is accepted only after a successful Android build, unit/instrumentation tests and physical Android testing.

## P0 · verified core experience
- [x] Green CI (unit tests, lint, debug APK artifact) with the APK checked via `aapt`/`apksigner`.
- [ ] Install/debug APK on phone, capture light/dark + tablet screenshots and accessibility checks. Reusable checklist: [docs/DEVICE_ACCEPTANCE.md](DEVICE_ACCEPTANCE.md) (all items unchecked until executed on real hardware).
- [ ] OAuth device authorization with a registered client ID, safe user code polling, expiry and revocation handling; no client secret in Android.
- [x] Account switching across multiple saved accounts (encrypted vault, verified switch, per-session content reset).
- [x] Room offline cache isolated by account, refresh/retry policy with GitHub rate limits.
- [x] Native Markdown rendering for README/issue/PR/release bodies (headings, lists, tables, code blocks, quotes, images, links).
- [x] Editing: issue/PR title, body and state; comments list/create/edit/delete; README and small text-file commits via the contents API.
- [x] Native code syntax highlighting for fenced Markdown blocks and repository source files (language from fence info string or file extension), with light/dark palettes.
- [x] Branch/tag selection for README, directory/file browsing and commits; tags are read-only.
- [x] Full issue/PR discussions and notification routing.

## P1 · developer workflow
- [ ] Pull request review, file-by-file diff, checks / statuses, explicit approve or merge confirmations.
- [ ] GitHub Actions workflows, job logs and artifacts, release downloads, verified permission-aware reruns.
- [ ] Issue creation, labels, milestones, assignees and cross-repo search.
- [ ] Requests for review / mentions, notification read state and deep links.
- [ ] Repository and project insights; network and offline behavior.

## P2 · advanced Android experience
- [ ] Paging 3, Room migrations, WorkManager background refresh opt-in; baseline profiles and Macrobenchmark.
- [ ] Adaptive list/detail panes, keyboard navigation, TalkBack, dynamic color option, Chinese localization, widgets and share/edit intents.
- [ ] Release signing outside Git, signed reproducible builds, F-Droid evaluation and documented permission scopes.

## Acceptance principle
No mock repository metrics, false successful writes, leaked token/private cache, or a green CI claimed without test logs. Test ordinary user journeys and failures: token expiry, 403/429, offline, empty pagination, cancelled navigation, account switch, large/binary content and ambiguous writes.


## 需求分析（三方评审建议）

> 以下清单来自对 v0.5.0 源码的只读需求分析，完整场景、验收口径、涉及模块与工作量见 [docs/REQUIREMENTS.md](REQUIREMENTS.md)。保留为候选池：每次推进从 P0 取一项，完成后再回到上面的里程碑勾选。

### P0 · 候选（优先级最高）
- [ ] **REQ-01** OAuth Device Authorization Flow 登录与 PAT 权限自检（详见 [docs/REQUIREMENTS.md](REQUIREMENTS.md)）
- [x] **REQ-02** 修复 Markdown 外链静默失效、相对路径基准与仓库内跳转回退栈（详见 [docs/REQUIREMENTS.md](REQUIREMENTS.md)）
  - 已完成 v0.5.1：外链按 http(s)/mailto 白名单交由系统应用打开（危险协议仍拦截）；仓库内跳转有界回退栈（上限 8，恢复已加载内容不重发请求）。
  - 已完成 v0.6.0：按当前文档所在目录计算 linkBase/imageBase，归一化 `./` 与 `../`；同文档 `#anchor` 链接按 GitHub 风格 slug 滚动定位标题；Code 页签的 `.md`/`.markdown` 文件按原生 Markdown 渲染。
- [x] **REQ-03** 通知收件箱深链路由与已读/筛选管理（详见 [docs/REQUIREMENTS.md](REQUIREMENTS.md)）
  - 已完成 v0.7.0：Issue/PR/Release 通知点击直达对应详情并可返回收件箱；支持单条已读、全部已读（二次确认）、取消订阅与未读/参与/全部筛选，403 提示需 classic PAT 的 notifications 权限。
- [x] **REQ-04** Room 持久化离线缓存（按账号隔离）与 ETag 条件请求（详见 [docs/REQUIREMENTS.md](REQUIREMENTS.md)）
  - 已完成 v0.10.0（第一部分）：Room 响应缓存表 `response_cache`（`scope` 为 `guest` 或 `acct-<id>`，主键 `(scope, cache_key)`），缓存首页列表（发现/个人仓库/收藏/通知）、仓库信息、README、目录与文本文件、Issue/PR 列表与详情、评论分页、Release 列表与详情、分支与标签；GET 请求携带 `If-None-Match`/`If-Modified-Since`，304 直接复用本地正文并合并新的校验头（不消耗配额）；仅在传输失败（断网）时回退缓存并在首页显示「Showing cached content · offline」提示，HTTP 401/403/404/409/422/429/5xx 仍如实报错；403 限流带 `X-RateLimit-Reset` 恢复时间、429 带 `Retry-After` 秒数；单条上限 256 KiB、每 scope 总量上限 32 MiB 按最近访问时间淘汰最旧条目；写操作（改 Issue/PR、发/改/删评论、提交文件、收藏）按精确 key 或资源前缀失效对应缓存；登录/切换账号设置 `acct-<id>` scope、登出/移除账号清理对应 scope（最后一个账号清空全部缓存），代际守卫阻止切换前发出的在途请求回填旧 scope，未登录请求只读写 `guest` scope。本期只做网络优先 + 离线回退，未做「先渲染缓存再后台刷新」与详情页离线提示，留待后续。
- [x] **REQ-05** 2GB 内存级代码/Markdown 渲染虚拟化与 Tab 滑动手势冲突修复（详见 [docs/REQUIREMENTS.md](REQUIREMENTS.md)）
  - 已完成 v0.8.0（第一部分）：源码阅读页改为 `LazyColumn` 按行虚拟化（最多 1500 行），词法高亮移到 `Dispatchers.Default`（首帧先显示纯文本，切换文件后上一次的高亮结果被丢弃），超过 200 字符的逻辑行拆分为续行渲染，横向滚动宽度取 max(等宽字宽 × 最宽行加权字符数（ASCII 1、制表符 4、非 ASCII 2），最宽候选行的实测宽度)；仓库详情 Tab 改用 `HorizontalPager` 与标签行双向同步，删除阈值手势，代码行/围栏代码块/宽表格的横向滚动优先消费本次手势；Markdown 围栏代码块在预处理阶段保留原始文本（含块引用内的围栏），均新增 48dp 复制按钮（复制完整原文并 Toast 提示；被预览上限截断的围栏块标注 "Partial preview" 且不可复制）；新增 `CodeLinesTest`（14 例）与 `MarkdownParserTest` 围栏保留/截断用例（含块引用与嵌套块引用内围栏、尾随空白与缩进保留、HTML 注释内围栏、容器边界与换行处截断）。
  - 已完成 v0.9.0（第二部分）：长 Markdown 文档按顶层块挂接外层 `LazyColumn`（每个顶层块一个 item 懒组合，卡片圆角与边框按段无缝绘制，每段独立选择），文档内 `#anchor` 链接优先滚动到已组合标题、否则经 `LazyListState` 计算绝对下标后滚动（含块引用内标题）；离屏段随 item 回收释放图片；新增 `RepodeckApplication` 配置 Coil 内存缓存上限 10%、磁盘缓存上限 48MB；新增 `MarkdownCardTest`（17 例）。
- [x] **REQ-06** Material 3 设计系统收口、触控/字号合规、顶部减冗余与安全交互补齐（详见 [docs/REQUIREMENTS.md](REQUIREMENTS.md)）
  - 已完成 v0.11.0（第一部分）：`Theme.kt` 新增统一 `RepoDeckShapes`（8/12/16/20/28 dp）与 `RepoDeckTypography`（正文/代码/评论/错误提示 ≥14sp，label 11/12sp）并接入 `MaterialTheme`；`RepoDeckApp.kt`、`MarkdownView.kt`、`CodeViewer.kt` 圆角魔数替换为 5 档 token（分段卡圆角与描边统一取自 `shapes.medium`）；搜索框 48dp 高、清除/提交/复制按钮恢复 48dp 热区、可点击行与卡片最小高度 48dp；首页 TopAppBar 直接显示当前 Tab 名称并移除 BrandMark 与 "GITHUB WORKSPACE" 副标题，Repos/Stars/Inbox/Account 移除 `ScreenHeading` 宣传块（仅保留详情页标题）；首页列表与仓库详情 Tab 列表接入 `PullToRefreshBox` 下拉刷新（仅用户下拉触发，不与分页/切 Tab 的 loading 混用）；删除评论增加 AlertDialog 二次确认且写入中禁用；编辑器字号 14sp；Account 版本行改用 `BuildConfig.VERSION_NAME`；新增 `ThemeTokensTest`。
  - 已完成 v0.13.0（第二部分）：README 与仓库文件编辑升级为全屏编辑页（`ui/FileEditor.kt` 的 `FileEditorScreen`，全屏 `Dialog` + `safeDrawingPadding`，软键盘弹起时编辑区仍可滚动可用），顶部提供 Edit / Preview 切换：`.md`/`.markdown` 走原生 Markdown 预览（`rememberMarkdownCardState` + `markdownCard`），其余文件用语法高亮带行号的 `CodeFileCard` 预览；返回键、系统返回与预览内链接跳转前若存在未提交修改都会弹出 “Discard changes?” 二次确认（Keep editing 留在编辑页，Discard 关闭编辑页，链接场景确认后先关编辑页再跳转）；提交按钮口径与原对话框一致（非空白且与初始内容不同、非写入中），写入中显示进度；分支提示与空预览提示提升为正文级字号（≥14sp）；编辑状态按仓库 id 重置，旧 `FileEditDialog` 已删除；新增 4 例 `FileEditTest`。
  - 已完成 v0.14.0（第三部分）：Issue/PR/Release 详情页接入下拉刷新（`refreshSelected()` 重载所选条目与评论/PR 上下文，失败写入 `writeError` 并保留已加载内容，其中 PR 刷新失败时保留已加载的 PR 上下文；刷新期间若有写入完成则跳过过期的刷新结果；独立 `selectionJob` 随导航与账号切换取消）；Markdown 内联可点击图片徽标改为至少 48dp 热区（图像仍为 28dp 高并保持宽高比），可点击错误占位同样补足 48dp 热区；新增 `markdownBadgeHeight` 纯函数及 `MarkdownBadgeTest` 与 6 例 `DeckViewModelTest` 用例。
- [x] **REQ-07** ViewModel 可测试性重构与真机验收基线落地（详见 [docs/REQUIREMENTS.md](REQUIREMENTS.md)）
  - 已完成（随下一版本发布）：`CredentialStore` 接口 + `DeckViewModel` 构造注入（`GitHubApi`、凭据存储、IO 调度器）与 `factory`，应用内链接路由解析移至纯 JVM 的 `LinkPolicy.githubRoute`（行为不变）；新增 `DeckViewModelTest` 12 个 JVM 单测（登录校验与 401、空白令牌不发请求、多账号切换失败回滚、登出顺位接管与清库、列表缓存命中与刷新失效、应用内链接跳转与回退栈、Tag 只读保护、403 限流 / 409 冲突 / 429 提示、切换账号后丢弃过期响应）及 `LinkPolicyTest` 路由解析用例；真机走查清单见 [docs/DEVICE_ACCEPTANCE.md](DEVICE_ACCEPTANCE.md)（基线已落地；实机执行未勾选，仍归 P0「Install/debug APK on phone…」项跟踪）。

### P1 · 候选
- [ ] **REQ-08** Pull Request 变更文件 Diff 阅读与元数据/CI Checks 状态（详见 [docs/REQUIREMENTS.md](REQUIREMENTS.md)）
  - 已完成 v0.19.0（第一部分）：PR 详情新增 Discussion / Files changed 分段切换，Files changed 分页读取 `GET /repos/{owner}/{repo}/pulls/{number}/files`（按 filename 去重并保留服务端较新条目），文件卡片显示状态徽章（Added / Removed / Modified / Renamed / Copied / Changed / Unchanged）、重命名前路径与 `+N −M` 计数；展开后以等宽字体渲染统一 diff（`+` / `-` / `@@` 高亮，横向滚动、最多 1500 行，超出时提示并可 Open on GitHub；二进制或过大文件无 patch 时显示提示与 Open on GitHub），未登录用户也可查看。新增缓存键与写操作失效、`CodeHighlighter` 的 diff 语言与 token 类型、深浅色调色板；下拉刷新在 Files 页签重载文件第 1 页且失败保留已加载文件，离开或切换 PR 时取消在途文件加载并重置状态。CI checks / statuses 仍未支持，故本项保持未勾选。
- [ ] **REQ-09** Pull Request Review 审批与显式确认合并（详见 [docs/REQUIREMENTS.md](REQUIREMENTS.md)）
  - 已完成 v0.18.0（评审提交部分）：PR 详情页提供 Review 入口与评审对话框，登录用户可提交 Approve / Request changes / Comment（后两者需正文），提交走 `POST /pulls/{n}/reviews`，服务端返回的评审对象按 id 去重追加到 Reviews 列表并提示「Review submitted」；详见 REQ-11 第六部分。文件级 Diff/Checks 与显式确认合并仍未完成，故本项保持未勾选。
- [ ] **REQ-10** 新建 Issue 与标签/指派/里程碑展示及仓库内搜索筛选（详见 [docs/REQUIREMENTS.md](REQUIREMENTS.md)）
- [x] **REQ-11** Issue/PR 完整讨论体验（Reactions、引用回复、PR 行内评审评论与时间线）（详见 [docs/REQUIREMENTS.md](REQUIREMENTS.md)）
  - 已完成 v0.12.0（第一部分）：PR 详情顶部显示 `head → base` 分支流向、状态（Merged / Open / Closed / Draft）与 `+additions −deletions · N files`；新增 Reviews 摘要卡片（评审人、状态徽章 Approved / Changes requested / Commented / Dismissed / Pending、时间与可选 Markdown 正文）、行内代码评审评论（`path`、最多显示最后 6 行的等宽 `diff_hunk` 片段、作者/时间/正文与 Load more 分页去重）、时间线关键事件（merged / closed / reopened / renamed / labeled / unlabeled / assigned，只取第一页 100 条，其余事件跳过）以及登录态评论 Quote 引用回复（按行加 `> ` 前缀追加到评论输入框，不自动提交）。四路讨论请求并发加载且单路失败不阻断其余数据，新缓存键与写操作失效已接入。当时剩余部分（已在后续版本补齐）：Reactions（表情回应）、PR 行内评审评论的回复与发起/提交评审。
  - 已完成 v0.15.0（第三部分）：Issue/PR 正文与 Issue 评论支持 GitHub 表情回应（8 种：+1、-1、laugh、hooray、confused、heart、rocket、eyes）。正文与评论卡片展示服务端 `reactions` 汇总的 emoji + 数量；登录用户可点击已有芯片切换自己的回应，或通过「Add reaction」菜单选择类型，写入走 GitHub Reactions REST API，写入后重新拉取服务端数据（正文用 `workItem`，评论用未缓存的单条评论 GET）作为权威计数与高亮，失败时保留原状态并提示错误；未登录用户只读展示数量。定位本人回应时分页读取回应列表（最多 10 页 × 100），回应列表本身不缓存；若 10 页后仍有下一页且未找到本人匹配回应，则直接报错而不猜测，避免误写。PR 列表载荷不含 reactions 汇总，打开 PR 时额外读取 issue 载荷（`GET /issues/{number}`）补齐正文回应汇总，并以防过期写入守卫避免覆盖更新的操作。写入会失效对应 Issue/PR 的 workItem 与列表前缀或仓库评论分页缓存。高亮状态在本次选中内首次切换时获知并保留，直到刷新或离开当前选中（刷新/切换后重置），即「本会话内切换的回应在刷新前保持高亮」。当时剩余部分（已在后续版本补齐）：PR 行内评审评论（review comments）上的 Reactions、发起/提交评审。
  - 已完成 v0.16.0（第四部分）：PR 行内评审评论支持 GitHub 表情回应（沿用 8 种类型）。评论卡片复用 `ReactionBar` 展示服务端 `reactions` 汇总，登录用户可点击芯片切换或通过「Add reaction」菜单选择，未登录用户只读展示已有数量。定位本人回应的分页枚举抽取为共享 helper（最多 10 页 × 100，截断且未找到匹配时沿用同一报错），写入走 `GET/POST /pulls/comments/{commentId}/reactions` 与 `DELETE /pulls/comments/{commentId}/reactions/{reactionId}`，列表与单条重取均不缓存；写入后以未缓存的 `GET /pulls/comments/{commentId}` 重新拉取汇总更新卡片与高亮。写入失效当前账号 scope 下该仓库的 pull review comments 分页缓存前缀（按仓库而非 PR 编号，因为回应端点只带评论 id）。下拉刷新期间若有回应写入完成，不再整表丢弃刷新结果，而是按评论 id 记录写入确认的 `ReactionSummary` 覆盖（附带 writeGeneration）：写入本身先推进代次以取代写入开始前已在途的拉取，确认代次则在确认 GET 成功并通过 detailGeneration/选中校验后才推进（与状态更新之间无挂起点），因此确认 GET 挂起期间启动的刷新捕获的是更早代次、不会丢弃覆盖；刷新或分页加载保留最新拉取的评论列表与分页标记，仅对确认代次晚于本次拉取开始代次的评论应用覆盖，并在后续拉取时清理已被取代的覆盖；拉取失败时仍沿用现有列表。`back()` 离开当前选中与 `showWork()` 切换选中时取消进行中的写入任务，评审评论回应完成更新会校验写入开始时的 detailGeneration，避免返回后重新打开同一 PR 时旧确认覆盖新上下文；新增回归测试覆盖确认 GET 挂起期间启动下拉刷新仍保留已确认汇总的时序，以及返回后重开同一 PR 时延迟确认不污染新上下文的时序（测试同步等待确认处理器应答与已取消写入任务结束，不用固定 sleep）。当时剩余部分（已在 v0.18.0 补齐）：发起/提交评审。
  - 已完成 v0.17.0（第五部分）：PR 行内评审评论支持回复。登录用户可在行内评审评论卡片的 Quote 旁点击 Reply，在卡片内展开行内回复框（`OutlinedTextField` + Cancel / Reply，热区 ≥48dp），同一时刻仅一个卡片展开，切换 PR / 返回 / 切换账号时清空草稿与展开态。提交走 `POST /repos/{owner}/{repo}/pulls/{number}/comments/{commentId}/replies`（请求体 `{"body": "..."}`），成功后把服务端返回的评论对象按 id 去重追加到当前 PR 的评审评论列表并提示 "Reply posted"，写入前校验 PR 编号、评论 id 与非空正文；从回复卡片再次回复时，POST 目标在调用时解析为该讨论线程的顶层评论 id（`in_reply_to_id`），避免向回复再回复被服务端拒绝；只失效当前账号 scope 下该仓库的 pull review comments 分页缓存，不触碰 timeline 缓存。回复本身是带 `in_reply_to_id` 的 `PullReviewComment`，卡片头部日期旁显示小 `Reply` 标记，其余渲染与回应沿用现有逻辑；未登录用户不显示 Reply 入口。下拉刷新与评论分页加载采用带写入代次的回复覆盖（`reviewReplyOverrides`）对账，与回应覆盖一致：确认代次晚于本次拉取开始的回复会替换同 id 条目或按 id 升序补入，旧代次覆盖被清理，因此在途刷新不会覆盖已成功发布的回复。新增测试覆盖顶层 id 解析、刷新期间发布回复仍保留确认回复，以及服务端返回已存在 id 时以服务端内容去重替换。当时剩余部分（已在 v0.18.0 补齐）：发起/提交评审。
  - 已完成 v0.18.0（第六部分，收尾）：PR 详情页支持提交评审（Approve / Request changes / Comment）。登录用户看到至少 48dp 的 Review 按钮（即使该 PR 尚无评审），打开 `ReviewDialog` 选择动作并填写多行 Markdown 正文（默认 Comment；Request changes 与 Comment 必须非空，Approve 正文可选）；提交走 `POST /repos/{owner}/{repo}/pulls/{number}/reviews`，请求体始终含 `event`，正文非空白时才带 `body`；网络前校验 PR 编号 > 0、事件白名单与正文 ≤ 65,536 字符。成功后以服务端返回的 `PullReview` 按 id 去重追加（已存在同 id 时以服务端内容替换）并提示「Review submitted」，成功后清空草稿并关闭对话框，失败时保留草稿供重试；写入仅失效当前账号 scope 下该 PR 的评审分页缓存。`DetailState` 新增 `reviewSubmitOverrides` 与 `reviewPostedSeq`，PR 上下文加载与评审「Load more」分页以带写入代次的覆盖对账（与行内评审评论回复一致），在途刷新不会擦除刚提交成功的评审，后续刷新清理被取代的覆盖；评审完成更新校验 `detailGeneration` 与当前选中 PR。未登录用户不显示 Review 入口；弹窗内显示必填/超长提示与写入错误。新增 `GitHubApiTest` 5 例与 `DeckViewModelTest` 10 例（含首次评审加载失败晚于提交成功仍保留确认评审、重新加载评审时采用服务端新正文并清理过期覆盖的回归用例）。REQ-11 全部完成；撤回评审与显式确认合并（含文件级 Diff/Checks）归 REQ-08/REQ-09 跟踪。
- [ ] **REQ-12** Release 附件（APK 等）展示与系统下载器安全下载（详见 [docs/REQUIREMENTS.md](REQUIREMENTS.md)）
- [ ] **REQ-13** 全局搜索扩展（Issue/PR/用户）、原生用户主页与个人列表筛选（详见 [docs/REQUIREMENTS.md](REQUIREMENTS.md)）
- [ ] **REQ-14** 代码浏览进阶（Commit 历史、仓库内快速找文件、图片预览与新建文件）（详见 [docs/REQUIREMENTS.md](REQUIREMENTS.md)）
- [ ] **REQ-15** Android App Links / 系统分享直达与完整简体中文本地化（详见 [docs/REQUIREMENTS.md](REQUIREMENTS.md)）

### P2 · 候选
- [ ] **REQ-16** GitHub Actions 工作流状态、Job 日志阅读与受控重跑（详见 [docs/REQUIREMENTS.md](REQUIREMENTS.md)）
- [ ] **REQ-17** 外观主题设置、Material You 动态取色与阅读排版偏好（详见 [docs/REQUIREMENTS.md](REQUIREMENTS.md)）
- [ ] **REQ-18** 平板/折叠屏自适应双栏（List-Detail）与键盘/TalkBack 无障碍完善（详见 [docs/REQUIREMENTS.md](REQUIREMENTS.md)）
- [ ] **REQ-19** 可选省电后台通知轮询（WorkManager）与轻量桌面小组件（详见 [docs/REQUIREMENTS.md](REQUIREMENTS.md)）
- [ ] **REQ-20** 可复现正式签名构建、F-Droid 评估与工程卫生治理（详见 [docs/REQUIREMENTS.md](REQUIREMENTS.md)）
