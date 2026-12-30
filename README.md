# RepoDeck

**A native Android workspace for GitHub.** Built with Kotlin, Jetpack Compose and Material 3. No WebView, no intermediary backend, no analytics.

> Developer preview · v0.1.0. The source implements the features below; Android build/device acceptance is not yet verified. RepoDeck is independent and not affiliated with GitHub.

[中文说明](docs/README.zh-CN.md) · [Roadmap](docs/ROADMAP.md) · [Security](SECURITY.md)

## Experience

- Discover popular repositories and search using GitHub query syntax; sort by stars, forks, or updates; paginate results.
- Browse personal repositories, starred repositories, and unread notification threads.
- Repository overview, README preview, default-branch directory browsing and small UTF-8 source files; searchable GitHub-side Issue/PR lists with open/closed filters; release history.
- Read issue, PR and release descriptions; hand off to the exact GitHub page for unsupported actions.
- Sign in with a personal access token, locally encrypted using Android Keystore AES/GCM; explicit star/unstar operations with server verification.
- Material 3 light/dark design, edge-to-edge layout, navigation bar on phones and rail on wider screens, selectable text, loading/error/empty states. No mock metrics.

## Build

Android Studio or Android SDK, JDK 17, platform 35, Gradle wrapper 8.9.

```bash
./gradlew testDebugUnitTest lintDebug assembleDebug
```

The APK is generated under `app/build/outputs/apk/debug/`. GitHub Actions runs the same tasks and publishes the debug APK and reports as build artifacts. No release/signing keys are committed.

## Authentication & privacy

Public discovery and browsing work without a token. For account features, create a limited, expiring token only in GitHub settings and enter it on the device. Repository permissions should match the private content you need; starring requires the corresponding user permission. The notifications endpoint requires a classic PAT with notification access; fine-grained PATs do not support it. See the [official GitHub permission guide](https://docs.github.com/en/rest/authentication/permissions-required-for-fine-grained-personal-access-tokens) and [notification docs](https://docs.github.com/en/rest/activity/notifications). Never submit tokens in GitHub issues or chat.

The token goes directly to GitHub REST API, is not logged and is encrypted at rest using the Android Keystore. Sign-out deletes the local credential, not the token on GitHub. Public avatar images may be loaded from GitHub's avatar CDN. All file/README previews are native text; no remote HTML or JavaScript runs. Binary files and text files over 256 KiB are not displayed inline.

## Architecture

`ui/`: Compose screens + immutable StateFlow ViewModel; lifecycle-aware collection, cancelable jobs and session boundaries.  
`data/`: REST transport with cancelable OkHttp calls, typed Kotlin serialization models, input bounds, encrypted credential storage.  
`test/`: MockWebServer checks for pagination, authorization headers, explicit write methods, redirection, rate limits, binary/invalid content rejection.

## Contributing

Open a focused issue with reproduction steps (without tokens or private data), then a PR with a test and explanation. Roadmap items are not claims of delivered functionality.

Licensed under Apache-2.0.
