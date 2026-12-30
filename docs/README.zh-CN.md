# RepoDeck

面向开发者的 Android 原生 GitHub 工作台，不是网页套壳。Kotlin、Jetpack Compose、Material 3、Coroutines、StateFlow、OkHttp、Kotlin Serialization。

## 0.1.0 开发预览

- 发现/搜索公开仓库；按 Stars、更新、Fork 排序，列表分页。
- 登录后浏览个人仓库、收藏与未读通知；收藏和取消收藏由真实 API 确认。
- 仓库详情、README 原生预览、默认分支目录和 UTF-8 源文件、Issue/PR 列表及筛选、Release 列表。
- 深浅主题、手机底栏和宽屏侧栏、加载/出错/空状态、文本选择。
- 私有访问令牌经 Android Keystore AES-GCM 加密，只发给 GitHub API。无中转服务器和埋点。不要向任何人提供令牌。

部分 API 需要相应授权，通知需要支持该接口的经典 PAT。暂未实现 OAuth、离线同步、评论/审批/合并、CI Actions 控制等功能，详见路线图。

构建：JDK 17、Android SDK 35、Android Studio 或 `./gradlew testDebugUnitTest lintDebug assembleDebug`。

状态：源码开发预览，尚未完成 Android 编译与真机测试验收。不能将静态检查当作已打包 APK。
