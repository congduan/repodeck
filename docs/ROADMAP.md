# Product roadmap

The aim is a high-quality native GitHub client independent from the official app. Security and correctness outrank feature count. Each milestone is accepted only after a successful Android build, unit/instrumentation tests and physical Android testing.

## P0 · verified core experience
- [x] Green CI (unit tests, lint, debug APK artifact) with the APK checked via `aapt`/`apksigner`.
- [ ] Install/debug APK on phone, capture light/dark + tablet screenshots and accessibility checks.
- [ ] OAuth device authorization with a registered client ID, safe user code polling, expiry and revocation handling; no client secret in Android.
- [x] Account switching across multiple saved accounts (encrypted vault, verified switch, per-session content reset).
- [ ] Room offline cache isolated by account, refresh/retry policy with GitHub rate limits.
- [x] Native Markdown rendering for README/issue/PR/release bodies (headings, lists, tables, code blocks, quotes, images, links).
- [x] Editing: issue/PR title, body and state; comments list/create/edit/delete; README and small text-file commits via the contents API.
- [x] Native code syntax highlighting for fenced Markdown blocks and repository source files (language from fence info string or file extension), with light/dark palettes.
- [x] Branch/tag selection for README, directory/file browsing and commits; tags are read-only.
- [ ] Full issue/PR discussions and notification routing.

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
