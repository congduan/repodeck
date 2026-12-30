# Contributing to RepoDeck

Thanks for helping improve RepoDeck. Keep changes focused, tested and honest about what was verified.

## Development setup

- JDK 17
- Android SDK: platform 35, build-tools 35.0.0
- Gradle wrapper 8.9 (included in the repository)

```bash
./gradlew testDebugUnitTest lintDebug assembleDebug
```

The APK lands in `app/build/outputs/apk/debug/`. Point `ANDROID_HOME` at your SDK or add `sdk.dir=<path>` to `local.properties` (not committed).

## Ground rules

- No WebView, backend proxy, analytics or credential logging.
- Never commit tokens, signing keys, or private repository data.
- Keep the single immutable `StateFlow` ViewModel pattern; cancel jobs and bump session epochs when account state changes.
- Network calls must remain cancelable, bounded in size, and refuse redirects or automatic write retries.
- Remote content is rendered as native text — do not introduce HTML/JS rendering.
- No mock metrics, no optimistic success on ambiguous writes.

## Pull requests

1. Open an issue for non-trivial changes (without tokens or private data).
2. Add or update tests under `app/src/test/` for behavior changes.
3. Fill in the PR template, including the **How it was verified** section with real command output summaries (not just "tests pass").
4. Keep commits focused; follow the existing code style (`kotlin.code.style=official`, 4-space indentation, `.editorconfig`).

By contributing you agree to the [Code of Conduct](CODE_OF_CONDUCT.md) and that your contributions are licensed under Apache-2.0.
