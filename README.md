# RepoDeck

**A native Android workspace for GitHub.** Built with Kotlin, Jetpack Compose and Material 3 — no WebView, no intermediary backend, no analytics.

[![Android CI](https://github.com/congduan/repodeck/actions/workflows/android.yml/badge.svg)](https://github.com/congduan/repodeck/actions/workflows/android.yml)
[![Release](https://img.shields.io/github/v/release/congduan/repodeck?include_prereleases&sort=semver)](https://github.com/congduan/repodeck/releases)
[![License](https://img.shields.io/github/license/congduan/repodeck)](LICENSE)
[![Android](https://img.shields.io/badge/Android-8.0%2B-3DDC84?logo=android&logoColor=white)](https://developer.android.com)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.0-7F52FF?logo=kotlin&logoColor=white)](https://kotlinlang.org)

<img src="docs/assets/banner.svg" alt="RepoDeck banner" width="100%">

[中文说明](README.zh-CN.md) · [Roadmap](docs/ROADMAP.md) · [Requirements](docs/REQUIREMENTS.md) · [Changelog](CHANGELOG.md) · [Contributing](CONTRIBUTING.md) · [Security](SECURITY.md)

> Developer preview · v0.19.0. Source is compiled, unit-tested and linted in CI; on-device acceptance (screenshots, accessibility, real-device API journeys) is still tracked in the roadmap and in [docs/DEVICE_ACCEPTANCE.md](docs/DEVICE_ACCEPTANCE.md). RepoDeck is independent and not affiliated with GitHub.

## Experience

- Discover popular repositories and search with GitHub query syntax; sort by stars, forks or updates; paginate results.
- Browse personal repositories, starred repositories and notification threads after signing in; tap a notification to jump straight to its Issue, pull request or Release detail, mark threads read, mark all read, unsubscribe, and filter by Unread / Participating / All.
- Repository overview with native Markdown rendering — headings, emphasis, lists, task lists, tables, blockquotes, code blocks, links and images (including SVG logos and badges) — plus directory browsing and small UTF-8 source files at any branch or tag; swipe or tap between Overview, Code, Issues, PRs and Releases; searchable Issue/PR lists with open/closed filters; release history.
- Native syntax highlighting for fenced code blocks and source files (Kotlin, Java, Python, JavaScript/TypeScript, JSON, YAML, HTML/XML, CSS, SQL, Go, Rust, C-family, Shell and more) with light and dark palettes; unknown languages stay plain text. Source files render line by line in a lazy list with highlighting computed off the main thread, and both source files and fenced code blocks have a copy button.
- Editing: change issue/PR title, body and open/closed state; read, post, edit and delete your own comments; edit the README or any small UTF-8 file and commit directly to the selected branch (contents API); tags are read-only. README and file edits open in a full-screen editor with an Edit / Preview toggle (rendered Markdown, or syntax-highlighted code for source files) and a confirmation before discarding uncommitted changes, including when a preview link would navigate away.
- Read issue, PR and release descriptions; hand off to the exact GitHub page for unsupported actions.
- Pull request detail adds a discussion context: branch flow `head → base`, status (Merged / Open / Closed / Draft), `+additions −deletions · N files`, review summary cards with state badges and optional Markdown bodies, inline review comments with a last-six-line monospace `diff_hunk` preview and "Load more" pagination, and a key-event timeline from the first page (up to 100 events). A Files changed tab lists changed files with status badges and `+N −M` counts; expanding a file renders its unified diff with `+` / `-` / `@@` highlighting (up to 1500 lines, then a preview limit notice with Open on GitHub), and binary or too-large files without a patch show a hint and Open on GitHub. Signed-in users can quote a comment into the comment box as a `> ` block and submit a review — Approve, Request changes or Comment — from a dialog on the PR detail screen: Comment and Request changes require a body, submission posts to `/pulls/{n}/reviews`, and the server-returned review is added to the review list; dismissing reviews, CI checks/statuses and explicit merge confirmations are not supported yet. Issue/PR bodies, issue comments and PR inline review comments support GitHub emoji reactions (8 types: +1, -1, laugh, hooray, confused, heart, rocket, eyes): signed-in users can toggle their reaction on a chip or pick a type from "Add reaction", counts and highlights come from a server re-fetch after each write, and signed-out users see read-only counts when present. Signed-in users can reply directly to PR inline review comments: a Reply action opens an inline composer on that card, submission posts to `/pulls/{n}/comments/{id}/replies`, and the server-returned reply carries `in_reply_to_id`, shows a Reply marker and supports reactions like any other inline comment.
- Sign in with one or more GitHub accounts using personal access tokens stored in an Android Keystore AES/GCM-encrypted vault; switch accounts from the Account screen; explicit star/unstar operations verified against the server.
- Material 3 light/dark design, edge-to-edge layout, navigation bar on phones and rail on wider screens, selectable text, loading/error/empty states. No mock metrics. Unified Material 3 shape and typography tokens (body, code and comment text at least 14 sp with compact 11/12 sp labels), touch targets of at least 48 dp (including clickable Markdown image badges), pull-to-refresh on the home lists, repository detail tabs and issue/pull request/release detail screens, and a confirmation dialog before deleting a comment.
- Account-scoped offline cache in a Room database: home lists, repositories, READMEs, directory listings, issues/PRs, comments, releases, branches and tags are kept between launches, revalidated with `If-None-Match` / `If-Modified-Since` (a `304` reuses the stored body without spending GitHub API quota), and served from cache with a "Showing cached content · offline" notice when the network is unavailable. Rate-limit messages include the `X-RateLimit-Reset` time or `Retry-After` seconds. Each entry is capped at 256 KiB and each account scope at 32 MiB (oldest access evicted first); responses are fetched from the network first, so cached screens are a fallback rather than a stale-while-revalidate view, and only the home lists show the offline notice.
- No WebView, no backend proxy, no telemetry, no credential logging.

## Download & build

Grab the latest preview APK from [Releases](https://github.com/congduan/repodeck/releases) (minified, signed with a stable project preview key; not for production distribution).

Requirements: JDK 17, Android SDK platform 35 + build-tools 35.0.0, Gradle wrapper 8.9.

```bash
./gradlew testDebugUnitTest lintDebug assembleDebug
```

The APK is written to `app/build/outputs/apk/debug/`. GitHub Actions runs the same tasks on every push and publishes the debug APK, test report and lint report as build artifacts. No release/signing keys are committed.

## Architecture

<img src="docs/assets/architecture.svg" alt="RepoDeck architecture" width="100%">

| Layer | Responsibility |
|---|---|
| `ui/` | Compose screens, one immutable `StateFlow` ViewModel, lifecycle-aware collection, cancelable jobs, session epochs across account boundaries |
| `data/` | GitHub REST transport with cancelable OkHttp calls, typed Kotlin serialization models, input bounds, Keystore AES-GCM credential storage, Room response cache scoped to guest or account ids with ETag/Last-Modified conditional requests |
| `test/` | MockWebServer checks for pagination, authorization headers, explicit write methods, redirection, rate limits, binary/invalid content rejection, conditional-request `304` reuse, offline fallback and per-account cache isolation/invalidation; JVM ViewModel tests for sign-in, account switching and rollback, sign-out and cache purge, list cache, offline notice, in-app link back stack, read-only tags and error messaging |

## Authentication & privacy

Public discovery and browsing work without a token. For account features, create a limited, expiring token in GitHub settings and enter it on the device. Repository permissions should match the private content you need; starring requires the corresponding user permission. The notifications endpoint requires a classic PAT with notification access — fine-grained PATs do not support it. See the [official GitHub permission guide](https://docs.github.com/en/rest/authentication/permissions-required-for-fine-grained-personal-access-tokens) and [notification docs](https://docs.github.com/en/rest/activity/notifications). Never submit tokens in GitHub issues or chat.

Tokens go directly to the GitHub REST API, are never logged, and are stored only as an AES/GCM-encrypted vault keyed by the Android Keystore. Switching accounts clears loaded account content while keeping each saved token; signing out or removing an account deletes that account's saved token. API responses cached for offline use live in the app-private Room database keyed by `guest` or `acct-<numeric id>` (never by token or token hash); switching accounts keeps each account's cache separate, signing out or removing an account deletes its cached responses, signing out of the last account clears the whole cache, and unauthenticated requests only read and write the guest scope. Public avatar images may be loaded from GitHub's avatar CDN. README, issue, PR and release bodies are rendered natively as formatted text; no remote HTML or JavaScript runs. Images referenced by Markdown are loaded over HTTPS directly from their source URLs, and Markdown/HTML links only honour http(s) and mailto schemes and open in the system browser or mail client; relative links and images resolve against the repository ref, and github.com repository/issue/file links open in-app with back navigation to the previous repository. Binary files and text files over 256 KiB are not displayed inline.

## Status & roadmap

See [docs/ROADMAP.md](docs/ROADMAP.md), [docs/REQUIREMENTS.md](docs/REQUIREMENTS.md), [docs/DEVICE_ACCEPTANCE.md](docs/DEVICE_ACCEPTANCE.md) and [CHANGELOG.md](CHANGELOG.md). P0 now covers OAuth device flow and physical-device acceptance; the ViewModel is constructor-injected and covered by JVM unit tests, and the device checklist is ready for real-hardware runs. Editing requires a token with write scope (classic `repo`, or fine-grained Contents / Issues / Pull requests read-and-write).

## Contributing

Open a focused issue with reproduction steps (without tokens or private data), then a PR with a test and a verification note. See [CONTRIBUTING.md](CONTRIBUTING.md).

Licensed under Apache-2.0.
