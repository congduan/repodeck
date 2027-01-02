# Support

RepoDeck is a developer preview maintained on a best-effort basis.

- **Bugs / feature requests:** open an issue using the templates. Include device model, Android version, app version and reproduction steps — never include access tokens, private repository contents or personal data.
- **Security reports:** use [private vulnerability reporting](https://github.com/congduan/repodeck/security/advisories/new) instead of a public issue. See [SECURITY.md](SECURITY.md).
- **Questions:** open a discussion or a focused issue.

## Known limitations

- Sign-in requires a manually created personal access token; OAuth device flow is not available yet.
- Notifications require a classic PAT with notification access; fine-grained tokens do not support the notifications endpoint.
- Offline support is a network-first fallback: responses come from the network when it is reachable, and the Room cache is only served when a request fails in transport. Cached screens currently show a "Showing cached content · offline" notice on the home lists only; repository, issue and README detail screens reuse cached responses silently. Home lists, the repository detail tabs (README, code, issue/PR and release lists) and issue, pull request and release detail screens can be refreshed with pull-to-refresh.
- Cached entries are capped at 256 KiB each and 32 MiB per account scope, so very large lists or files are not cached for offline use.
- Binary files and files over 256 KiB are not shown inline.
- Issue/PR bodies, issue comments and PR inline review comments support GitHub emoji reactions (8 supported types; signed-in toggle and add-reaction menu, signed-out read-only counts, server re-fetch after writes). Toggling an item whose reaction list exceeds 1,000 entries and cannot be fully enumerated is rejected with an error rather than guessed. Signed-in users can reply to PR inline review comments (inline composer on the comment card; the server-returned reply carries `in_reply_to_id`, shows a Reply marker and supports reactions). Signed-in users can also submit a pull request review (Approve / Request changes / Comment; a body is required for Request changes and Comment and the server-returned review is added to the review list). Dismissing reviews and explicit merge confirmations are not supported, and the timeline only loads the first page (up to 100 events).
- On-device acceptance (screenshots, TalkBack, tablet layouts) has not been executed on physical hardware yet; see [docs/DEVICE_ACCEPTANCE.md](docs/DEVICE_ACCEPTANCE.md).
- Preview builds are signed with a stable project preview key and are not for production distribution.
