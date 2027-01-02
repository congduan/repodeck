# Changelog

All notable changes to this project are documented here. The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/) and the project uses [Semantic Versioning](https://semver.org/).

## [0.19.0] - 2027-01-03

### Added
- Pull request "Files changed" tab (REQ-08 part one). The PR detail screen has a Discussion / Files changed section switcher; Files changed reads paginated `GET /repos/{owner}/{repo}/pulls/{number}/files` (deduplicating pages by filename and keeping the newer server entry), renders a card per file with a status badge (Added / Removed / Modified / Renamed / Copied / Changed / Unchanged), rename source (`previous_filename → filename`) and `+N −M` counts, and expands to a horizontally scrollable, virtualized unified diff with `+` / `-` / `@@` highlighting capped at 1500 lines (long lines wrap into bounded continuation rows, and truncation shows a notice plus Open on GitHub). Binary or too-large files without a `patch` show a hint and Open on GitHub; signed-out users can view files as well.

### Changed
- `Models.kt` adds `PullFile`. `CacheKeys` adds `pullFiles` and `pullFilesPrefix`. `GitHubApi` adds cached `pullFiles(repo, number, token, page)` and invalidates that pull request's cached file pages in the current scope after `updateWork`.
- `CodeHighlighter` adds `ADDED`, `REMOVED` and `HUNK` token kinds, maps `diff` / `patch` (and `.diff` / `.patch` file names) to a new unified diff tokenizer, and `CodePalette` adds light/dark colors for the three kinds.
- `DeckViewModel` adds `PullSection`, selection-scoped pull file state and a cancelable `pullFilesPageJob`. Selecting Files loads page 1 once; pagination appends without duplicates; failures record `pullFilesError` while keeping loaded files; pull-to-refresh reloads page 1 in the Files section without clearing files on failure; leaving or switching pulls cancels in-flight file loads and resets the new fields.
- `RepoDeckApp` adds the section bar and Files changed list; in Files mode discussion-only blocks are hidden while the PR title, section bar, Open on GitHub and write notices remain visible. New `PullFiles.kt` holds the section bar, file card, diff viewer and loading card.

### Tests
- `GitHubApiTest` gains 3 cases: paginated files endpoint path/query/Authorization header and `PullFile` parsing (including `previous_filename`, `blob_url` and null `patch`), cached second call reused via 304 revalidation, and `updateWork` invalidating the pull files prefix only in its own scope for that pull request.
- `CodeHighlighterTest` gains 3 cases: unified diff tokenization covering added/removed/hunk/header lines, full-line spans, multi-line offsets and `tokensByLine` alignment, hunk content lines starting with `---` / `+++` staying inside the hunk (regression for header detection), CRLF input with hunk header-state reset between files, plus `.patch` / `.diff` file-name detection. `CodeLinesTest` gains 1 case asserting a 10,000-character diff line is split into bounded continuation rows with its highlight spans preserved.
- `DeckViewModelTest` gains 7 cases: selecting Files loads page 1 once across section switches, pagination appends without duplicates while keeping the newer server entry, failure sets `pullFilesError` and keeps loaded files, switching pulls resets files and ignores a late previous response, `back()` cancels an in-flight files load and clears state, signed-out users can load files, and pull-to-refresh reloads page 1 while a failed refresh keeps loaded files.

### Docs
- README (English and Chinese), `docs/ROADMAP.md` (REQ-08 part one note, item stays open for checks/statuses) and the project website describe the PR Files changed tab and its diff viewer, and note that CI checks/statuses and explicit merge confirmations are not supported yet.

## [0.18.0] - 2027-01-02

### Added
- Pull request review submission (REQ-11 part six, final part). Signed-in users see a Review button (at least 48 dp) on the pull request detail screen, including for pull requests with no reviews yet, and open a dialog offering Approve, Request changes or Comment with a multiline Markdown body (Comment is the default). Comment and Request changes require a non-blank body; Approve accepts an optional body. Submission posts to `POST /repos/{owner}/{repo}/pulls/{number}/reviews` with a JSON `{"event": ..., "body": ...}` payload where `body` is omitted when blank. The server-returned `PullReview` is appended to the review list (or replaces an existing entry with the same id using the server content) and the "Review submitted" notice is shown. The dialog closes and clears its draft only after a confirmed success; a failed submission keeps the draft for retry. Signed-out users do not see the Review action.
- SVG images in Markdown content and avatars (vendor logos, badges) now render through the shared image loader's SVG decoder (`coil-svg` dependency and a `SvgDecoder` component in the application image loader).
- Markdown images wrapped in multi-line HTML anchors (for example sponsor `<picture>` logos) now stay a single linked image instead of leaking literal `[...](...)` markup, and images mixed into a paragraph render inline instead of only as `[alt]` text.

### Changed
- `Models.kt` adds `REVIEW_EVENTS` (APPROVE, REQUEST_CHANGES, COMMENT) and `validReviewEvent`. `GitHubApi` adds `submitPullReview`, validating the pull request number, event whitelist, required body for Request changes / Comment and a 65,536-character body limit before any network call; after success it invalidates only the current account scope's cached review pages for that pull request.
- `DeckViewModel` adds `submitReview(number, event, body)` with input guards, a `detailGeneration` and selected pull request guard, and `writeGeneration` handling. `DetailState` adds `reviewSubmitOverrides` and `reviewPostedSeq`, reset with the other selection-scoped state. Pull context loads and review "Load more" pagination reconcile confirmed reviews with generation-confirmed overrides, so an in-flight refresh or page load started before a successful submission cannot erase the confirmed review while later refreshes prune superseded overrides.
- `RepoDeckApp` adds the Review button and the `ReviewDialog` (selectable radio-style action rows, multiline body field, required-body and over-length hints, busy/error feedback inside the dialog, Cancel and Submit with Submit disabled while busy, over the 65,536-character limit or while a required body is blank; Cancel disabled while a write is in flight).

### Tests
- `GitHubApiTest` gains 5 cases: submit POST path, method, JSON body, Authorization header and `PullReview` parsing; blank-body Approve omits the `body` key; invalid event, non-positive pull request number, blank body for Comment / Request changes and over-long body rejected with no request; cache invalidation limited to the current scope and that pull request's review pages (other scopes, other pull requests, review comments, timeline and work item untouched); and a Request changes submission with a body of exactly 65,536 characters succeeds with leading whitespace preserved in the payload.
- `MarkdownParserTest` gains 1 case: a multi-line HTML anchor wrapping a `<picture>` logo and caption keeps the image and link together without leaking Markdown markup.
- `DeckViewModelTest` gains 10 cases: successful Approve posts once, appends the server review without duplicates and shows "Review submitted" with a positive sequence; signed-out submit makes no request; invalid inputs (blank required body, invalid event, non-positive number, over-long body) make no request; API failure sets `writeError`, resets `writeBusy` and leaves reviews unchanged; a delayed response after Back and selecting another pull request does not pollute the new selection; a refresh started before submission keeps the confirmed review via override; a server review with an existing id replaces the stored entry with the server content; a failed initial review load arriving after a successful submission keeps the confirmed review; and a refresh after a successful submission prunes the superseded override while keeping the server-returned review; plus a direct review reload after submission that adopts the newer server body and clears the stale override.

### Docs
- README (English and Chinese), `SUPPORT.md`, `docs/ROADMAP.md` (REQ-11 part six and checked off; P0 full issue/PR discussions checked; REQ-09 notes the review submission part and stays open for file diffs, checks and explicit merge confirmation) and the project website describe pull request review submission and the remaining limitations (dismissing reviews and explicit merge confirmations are not supported).

## [0.17.0] - 2027-01-02

### Added
- Replying to pull request inline review comments (REQ-11 part five). Signed-in users see a Reply action next to Quote on each review comment card; tapping it expands an inline reply box (`OutlinedTextField` with Cancel / Reply, at least 48 dp touch targets) inside that card, and only one card can be expanded at a time. Replies are submitted through `POST /repos/{owner}/{repo}/pulls/{number}/comments/{commentId}/replies` with a `{"body": "..."}` payload; the server-returned reply is deduplicated and appended to the pull request's review comments, with a "Reply posted" notice. Signed-out users do not see the Reply action.
- Replies are `PullReviewComment` objects carrying `in_reply_to_id`; their cards show a small Reply label next to the date and reuse the existing author, path, `diff_hunk`, Markdown body and reaction rendering (reaction toggles use the existing review-comment reactions endpoint).

### Changed
- `Models.kt` adds `in_reply_to_id` (`inReplyToId`) to `PullReviewComment`. `GitHubApi` adds `replyToPullReviewComment`, validating the pull request number, comment id and non-blank body before any network call, and after success invalidating only the current account scope's cached pull review comment pages for that repository (the endpoint creates no issue timeline event, so the timeline cache is untouched). `DeckViewModel` adds `replyToReviewComment(number, commentId, body)` with blank and invalid target guards, the existing signed-in write path, `writeGeneration++`, and a `detailGeneration` plus selected pull request guard so late results cannot affect another selection. When the tapped card is itself a reply, the POST target resolves at call time to the thread's top-level comment id (`inReplyToId`), because the replies endpoint rejects replies to replies; the server-returned reply is still appended or replaced by its own id.
- Pull-to-refresh and review-comment pagination reconcile replies with generation-confirmed overrides (`reviewReplyOverrides`), mirroring reaction overrides: `replyToReviewComment` advances `writeGeneration` and records the confirmed reply with that generation after the POST succeeds, and both fetch paths re-apply overrides newer than the fetch start (replacing matching ids and appending missing overrides sorted by id) while pruning older ones, so an in-flight refresh or load cannot erase a successfully posted reply. Reply overrides are applied before reaction overrides, so reactions confirmed on a reply are not reverted by an in-flight refresh.
- Reply draft and expanded state are keyed by the repository and the selected work item and cleared on navigation, returning to the list and account switches. The draft is retained while the reply is being submitted and cleared only after the server confirms success, so a failed submission keeps the text for retrying as-is.
- `ReviewCommentCard` renders the Reply action in the same row as Quote (when signed in), the inline reply composer with Cancel / Reply, and the Reply marker for replies.

### Tests
- `GitHubApiTest` gains 3 cases: successful reply POST path, method, JSON body, Authorization header and `in_reply_to_id` parsing; blank body, non-positive comment id and non-positive pull request number rejected with no request; cache invalidation limited to the current scope's pull review comment pages for that repository (other scopes, other repositories and timeline untouched).
- `DeckViewModelTest` gains 9 cases: successful reply sends one POST, appends the server reply without duplicates and shows "Reply posted"; blank body and invalid targets make no request; signed-out reply makes no request; API failure sets `writeError`, resets `writeBusy` and leaves review comments unchanged; a delayed reply after Back and selecting another pull request does not pollute the new selection (synchronized on the gated response and cancelled write job completion, no fixed sleeps, latch released in `finally`); replying from a reply card targets the thread's top-level comment id; a stale pull-to-refresh comments response arriving after a reply keeps the confirmed reply with its notice; a server reply whose id already exists replaces the existing entry with the server content; and a refresh in flight while a reply is posted and reacted to keeps the appended reply with its confirmed reaction summary. The shared `awaitUntil` polling helper's default timeout is raised from 5 s to 15 s so slow CI runners do not trip the timeout on latch-synchronized tests.

### Docs
- README (English and Chinese), `SUPPORT.md`, `docs/ROADMAP.md` (REQ-11 v0.17.0 part five, remaining item narrowed to starting or submitting a review, still unchecked) and the project website describe replying to PR inline review comments; starting or submitting a review remains unsupported.

## [0.16.0] - 2027-01-02

### Added
- Emoji reactions on pull request inline review comments (REQ-11 part four). Review comment cards show the server `reactions` summary chips (emoji + count) for the 8 supported types (+1, -1, laugh, hooray, confused, heart, rocket, eyes) in canonical order. Signed-in users can tap a chip to toggle their own reaction or open the "Add reaction" menu; signed-out users see read-only counts when present.
- Review comment reaction writes use the pull request review comment reactions REST API (`GET`/`POST` `/pulls/comments/{commentId}/reactions` and `DELETE` `/pulls/comments/{commentId}/reactions/{reactionId}`), then re-fetch the comment (`GET /pulls/comments/{commentId}`) so counts and highlights come from the server, never optimistic guesses. Reaction lists and single-comment re-fetches are not cached.

### Changed
- `Models.kt` adds an optional `reactions` summary to `PullReviewComment`. `GitHubApi` adds `pullReviewComment`, `pullReviewCommentReactions`, `addPullReviewCommentReaction` and `removePullReviewCommentReaction`, validating reaction content and reaction ids before any network call. `CacheKeys` adds `pullReviewCommentsRepoPrefix`, used to invalidate a repository's cached pull review comment pages in the current account scope on writes (the reaction endpoints address a review comment id only, not the pull request number).
- The viewer-reaction enumeration in `DeckViewModel` is extracted into the shared `findViewerReactions` helper (10 pages of 100; truncated lists without a matching own reaction fail with the same error). `DetailState` adds `reviewCommentReactionsMine` and `reviewCommentReactionOverrides`, reset with `commentReactionsMine` on selection, tab, ref, account and snapshot changes and when pull context is cleared. `toggleReviewCommentReaction(commentId, content)` mirrors `toggleReaction` for review comments, including guards, busy handling and the "Reaction updated" notice.
- `ReviewCommentCard` renders the shared `ReactionBar` after the comment body and before the Quote row, keeping the 48 dp chip touch targets, selected-state semantics and add-reaction menu behavior unchanged.
- Pull-to-refresh reconciles review comments per comment instead of discarding the refreshed list. `reviewCommentReactionOverrides` maps a review comment id to the server-confirmed `ReactionSummary?` and the `writeGeneration` at confirmation; `toggleReviewCommentReaction` records that entry on confirmation. The mutation still advances `writeGeneration` to supersede fetches started before the mutation, and the confirmation generation is advanced only after the confirmation GET succeeds and the `detailGeneration`/selection validation passes (immediately before the state update, with no suspension in between), so a refresh started while the confirmation GET is pending captures an older generation and keeps the override. Fresh pull context loads/refreshes and review-comment page appends keep the freshly fetched items and page/next flags, apply an override only when its confirmation generation is newer than the generation captured when that fetch started, and prune superseded overrides (confirmation generation no newer than the fetch start). If the review comment fetch fails, the existing list behavior is unchanged.
- `back()` (leaving a selected work) and `showWork()` cancel an in-flight `writeJob` and clear `writeBusy`, and the review-comment reaction completion update is rejected when the `detailGeneration` captured at write start changed, so a reaction write started in one selection cannot apply a stale confirmation or notice after Back and reopening the same pull request.

### Tests
- `GitHubApiTest` gains 4 cases: paged pull review comment reaction lists and uncached single-comment re-fetch parsing `reactions`; add/remove reaction endpoints, bodies and auth header; invalid content and non-positive reaction ids rejected with no request; and cache invalidation of a repository's pull review comment pages only in the current account scope.
- `DeckViewModelTest` gains 10 cases: adding a heart reaction on review comment 2 applies the refetched summary and shows "Reaction updated"; removing an existing own reaction uses the DELETE endpoint with no POST; signed-out toggle makes no request; invalid content is ignored with no request; a truncated reaction list is rejected with an error after 10 GET pages and no POST; selection changes (`showWork` / `selectDetailTab`) clear `reviewCommentReactionsMine`; a pull-to-refresh started before a review-comment reaction write does not overwrite the refetched summary; a delayed refresh for a PR with two comments keeps the refreshed untouched comment and pagination flags while applying the confirmed heart summary on comment 2; a refresh started while the reaction confirmation GET is pending keeps the confirmed heart summary and override after the stale refresh response arrives (`refreshStartingDuringReactionConfirmationKeepsConfirmedSummary`); and a gated reaction confirmation after `back()` then `showWork()` on the same PR leaves the reloaded context, highlights, notice and error untouched, synchronizing on the confirmation handler answering and on the cancelled write job completing (the `writeJobFinished()` test hook) instead of fixed sleeps.

### Docs
- README (English and Chinese), `SUPPORT.md`, `docs/ROADMAP.md` (REQ-11 v0.16.0 part four, left unchecked for the remaining items) and the project website describe reactions on PR inline review comments, signed-out read-only counts and the remaining limitations: starting or submitting a review and replying to PR review comments are not supported yet.

## [0.15.0] - 2027-01-02

### Added
- Emoji reactions on issue/PR bodies and issue comments (REQ-11 part three): reaction chips show the server `reactions` summary (emoji + count) in canonical order for the 8 supported types (+1, -1, laugh, hooray, confused, heart, rocket, eyes). Signed-in users can tap a chip to toggle their own reaction or open the "Add reaction" menu to pick any supported type; signed-out users see read-only counts when present.
- Reaction writes go through the GitHub Reactions REST API and the displayed counts and highlight come from an authoritative server re-fetch after the write (`workItem` for an issue/PR body, the uncached comment GET for an issue comment), never from optimistic guesses. Failures surface in `writeError` and leave the displayed state unchanged.
- Reaction lists are paged up to 10 pages of 100 to locate the viewer's own reaction for the target; reaction lists themselves are not cached. When the list is still truncated after 10 pages and the viewer's matching reaction was not found, the toggle fails with an error instead of guessing. Writes invalidate the affected cached work item and work-list prefix (issue/PR body) or repository comment pages (comment). Pull request list payloads carry no reactions summary, so opening a pull request also reads the issue payload (`GET /issues/{number}`) to fill the body's reactions summary, guarded against overwriting a newer write.
- Highlight state is learned per target on first toggle in the current selection and kept until the selection is refreshed or navigated away from; it reflects reactions toggled in this session until refreshed.

### Changed
- `Models.kt` adds `ReactionSummary`, `Reaction`, the `reactions` summary on `WorkItem` and `WorkComment`, the `REACTION_CONTENTS` whitelist and `validReactionContent` validation. `GitHubApi` adds `issueReactions`, `commentReactions`, `addIssueReaction`, `removeIssueReaction`, `addCommentReaction`, `removeCommentReaction` and `comment`, validating reaction content and reaction ids before any network call.
- `DetailState` adds `workReactionsMine` and `commentReactionsMine`; `DeckViewModel.toggleReaction(number, commentId, content)` guards invalid content, signed-out state, missing detail and busy writes, uses the shared write path, and resets highlight state on selection, tab, ref, account and refresh changes. `applyWorkUpdate` and selection refresh now carry the refreshed reactions summary into matching list entries.
- New pure helpers in `ui/Reactions.kt` map reaction content to emoji/name/count, build visible chips and toggle the viewer's set.

### Tests
- New JVM suite `ReactionsTest` (4 cases): `countFor` for all 8 fields and unknown content, `visibleReactions` canonical ordering/zero skipping/null summary, emoji and names for all 8 types plus unknown, and `toggleMine` add/remove/idempotence.
- `GitHubApiTest` gains 6 cases: paged issue/comment reaction list paths, query parameters, auth header, parsing and Link pagination; add/remove issue and comment reaction endpoints and bodies; invalid content and non-positive ids rejected with no request; cache invalidation for issue/PR body and comment reaction writes scoped to the current account.
- `DeckViewModelTest` gains 7 cases: adding a heart reaction on an issue body and applying the refetched summary; removing an existing own reaction; toggling a comment reaction and applying the refetched comment; signed-out toggle making no request; invalid content ignored with no request; truncated reaction enumeration rejected with an error and no write; and opening a pull request loading its body reactions summary from the issue endpoint.

### Docs
- README (English and Chinese), `SUPPORT.md`, `docs/ROADMAP.md` (REQ-11 v0.15.0 part three, left unchecked for the remaining items) and the project website describe issue/PR body and comment reactions, the 8 supported types, signed-out read-only counts and the remaining limitations: reactions on PR review comments and starting/submitting a review are not supported yet.

## [0.14.0] - 2027-01-02

### Added
- Pull-to-refresh on Issue, pull request and Release detail screens. `DeckViewModel.refreshSelected()` reloads the selected work item (preserving its pull request marker and updating the matching list entry), comments page 1 and, for pull requests, the pull request context; for a Release it reloads the selected release and updates the matching list entry. The indicator stays active until every loader finishes and failures are reported in `writeError` while loaded content stays visible: a failed PR refresh keeps already-loaded pull request context (info, reviews, review comments and timeline) instead of clearing it, and refresh results are skipped if a write completed while the refresh was in flight so stale responses cannot overwrite successful writes. A dedicated `selectionJob` is cancelled on navigation, tab changes, account switches and sign-out. A comment posted while a refresh is in flight is merged by ID so the comment list never shows duplicate entries.
- Minimum 48 dp touch area for clickable inline Markdown image badges: linked badges render inside a centered 48 dp wrapper with the image kept at 28 dp and its aspect ratio, and clickable error placeholders are at least 48 dp tall and wide. Unlinked badges and regular images keep their existing rendering.

### Changed
- Inline badge detection in `MarkdownView.kt` is extracted into the pure helper `markdownBadgeHeight(width, height)` with `MARKDOWN_BADGE_HEIGHT_DP` and `MARKDOWN_BADGE_MIN_TOUCH_DP` constants.
- `DetailState` adds `selectionRefreshing`; selection state resets on back, tab/state changes, `showWork`, `showRelease` and detail snapshots.

### Tests
- `DeckViewModelTest` gains 7 JVM cases: pull request selection refresh reloads work, comments and all pull context endpoints with the auth header; ordinary issues never request pull endpoints; release refresh updates the selected release; a failed refresh records `writeError`, clears the refreshing flag and keeps previously loaded content; a partial pull request refresh failure keeps the previously loaded pull context; a completed write during an in-flight refresh is not overwritten by stale refresh results; and a comment posted while a refresh is in flight is merged by ID without duplicate entries.
- New JVM suite `MarkdownBadgeTest` (3 cases): badge helper dimensions for wide-short images, non-badge square/tall/zero inputs, and badge height versus the 48 dp minimum touch target.

### Docs
- README (English and Chinese), `docs/ROADMAP.md` (REQ-06 marked complete) and the project website describe detail-screen pull-to-refresh and the 48 dp image-badge touch target.

## [0.13.0] - 2027-01-02

### Added
- Full-screen README and file editor replacing the fixed-height edit dialog: the edit page fills the screen (usable while the software keyboard is up) and provides an Edit / Preview toggle. Preview renders Markdown natively for `.md` / `.markdown` files and shows source files in the syntax-highlighted, line-numbered code card.
- Unsaved-change confirmation: leaving the editor (Back arrow, system back, or a link clicked in the preview) asks "Discard changes?" before dropping uncommitted edits; "Keep editing" stays in the editor. Confirming a preview link clears the editor and navigates to the link target.
- The editor top bar shows the file title and one Commit action, enabled only when the content is non-blank and differs from the loaded file, with a progress indicator while the commit is in flight.

### Changed
- Commit and preview rules are pure helpers (`filePreviewKind`, `hasUnsavedFileChanges`, `canCommitFile`) in `FileEditor.kt`; the old `FileEditDialog` is removed.
- Editor hint text (commit branch hint and the empty-preview message) uses body typography (at least 14 sp) instead of compact labels.
- Editor state is keyed by repository, and a preview link closes the editor before navigating, so the editor cannot reopen over another repository's file.

### Tests
- New JVM suite `FileEditTest` (4 cases): preview kind for Markdown vs code paths (case-insensitive, `.mdx` excluded), unsaved-change detection including whitespace-only edits, and commit enablement (busy, unchanged, blank content, empty commit message, empty initial content).

### Docs
- README (English and Chinese), `docs/ROADMAP.md` (REQ-06 part two, left unchecked for the remaining items) and the project website describe the full-screen editor, Edit / Preview toggle and discard confirmation.
- This release is REQ-06 part two only; pull-to-refresh on issue/PR/release detail screens and the minimum touch area of inline clickable image badges in Markdown remain open in the roadmap.

## [0.12.0] - 2027-01-01

### Added
- Pull request detail now shows a discussion context (read-only): a metadata header with the `head → base` branch flow, status (Merged / Open / Closed / Draft) and `+additions −deletions · N files`; review summary cards with reviewer, state badge (Approved / Changes requested / Commented / Dismissed / Pending), date and optional Markdown body; inline review comments with `path`, a monospace `diff_hunk` snippet limited to the last 6 lines, author/date/body and "Load more" pagination (append with de-duplication); and a key-event timeline (merged, closed, reopened, renamed, labeled, unlabeled, assigned; other events skipped) loaded from the first page of 100 events.
- Quote reply on comment cards (signed-in only): the "Quote" button prefixes each line of the comment body with `> ` (blank lines as `>`), preserves the original indentation and trailing whitespace, appends it after any existing draft separated by a blank line and leaves a trailing blank line; it never submits automatically.

### Changed
- `GitHubApi` adds cached `pull`, `pullReviews`, `pullReviewComments` and `timeline` endpoints with new `CacheKeys` entries. Cache invalidation now also clears a pull request's metadata, reviews, review comments and timeline when the work item is updated, the pull request's timeline prefix when a comment is created, and the repository timeline prefix when a comment is edited or deleted.
- `DetailState` carries the pull request metadata, reviews, inline review comments (with pagination state), timeline, loading flag and first error. The four context requests load concurrently, a failure in one (HTTP error or network) is recorded without blocking the others, and dedicated pull-context and pagination jobs are cancelled alongside comment loads on navigation, tab/repository changes, sign-out and account switches with session epoch and repository/pull-request identity checks.

### Tests
- New JVM suite `PullDiscussionTest` (9 cases) covering `quoteComment` (empty body, multi-line, existing draft, preserved indentation and trailing whitespace, repeated quotes without extra blank lines), `timelineSummary` (key events, skipped events, missing fields and dates), `reviewStateLabel` and `pullRequestStatusLabel`.
- `GitHubApiTest` gains 7 cases for the pull, reviews, review comment and timeline endpoints (paths, pagination parameters, payload parsing, caching) plus cache invalidation on work updates and comment create/edit/delete.
- `CacheKeysTest` covers the new pull/review/timeline keys, their prefix isolation and component escaping.
- `DeckViewModelTest` gains 9 cases: concurrent context loading into state, partial failure isolation, ordinary issues never requesting pull endpoints, clearing context on back and account switch, review-comment pagination de-duplication, review pagination de-duplication, reloading context after a write, overlapping review and review-comment pagination with independent loading channels, and restoring a failed PR context error across the back stack and reloading it.

### Docs
- README (English and Chinese), `SUPPORT.md` known limitations, `docs/ROADMAP.md` (REQ-11 marked as v0.12.0 part one, left unchecked) and the project website describe the read-only PR discussion context and quote reply, and state the remaining boundaries: Reactions are not supported yet, the timeline only loads the first 100 events, and starting or submitting a review is not supported.

## [0.11.0] - 2027-01-01

### Added
- Unified Material 3 design tokens in `ui/Theme.kt`: `RepoDeckShapes` (8/12/16/20/28 dp corners) and `RepoDeckTypography` wired into `MaterialTheme`, with body, code, comment and error text at 14 sp or larger and compact 11/12 sp label tiers.
- Pull-to-refresh on the home lists and on repository detail tab lists using Material 3 `PullToRefreshBox`, wired to `refresh` / `refreshDetail`. The indicator only appears for a pull the user started: it is not triggered by load-more pagination or by switching tabs, and repeated pulls are ignored while a refresh is already running.
- Delete confirmation dialog for comments: deleting now requires confirming "Delete comment?" before the GitHub delete request is sent.
- `buildConfig = true`, and the Account footer now reads the app version from `BuildConfig.VERSION_NAME`.

### Changed
- Replaced scattered corner radii in `RepoDeckApp.kt`, `MarkdownView.kt` and `CodeViewer.kt` with the five Material 3 shape tokens; Markdown card segments derive their radius from `MaterialTheme.shapes.medium` so the background and the border stroke always match.
- Touch targets: the search field is 48 dp tall with full-size clear/submit `IconButton`s, code copy buttons use the default 48 dp `IconButton` touch target, and clickable rows/cards enforce at least 48 dp height.
- Home top bar shows the current tab name (Discover / Repos / Stars / Inbox / Account) and drops the brand mark and "GITHUB WORKSPACE" subtitle; Repos, Stars, Inbox and Account no longer render promotional `ScreenHeading` blocks. `ScreenHeading` remains only for issue/PR/release detail titles in a compact `headlineSmall` / `bodyMedium` style.
- File editor text size is 14 sp (monospace retained).

### Fixed
- Comment deletion is no longer an immediate irreversible action; the Delete button is disabled while a write is in progress.

### Tests
- New JVM suite `ThemeTokensTest` asserting the five shape corner sizes and the typography scale (body/label minimums, label hierarchy, headlineSmall, bodyMedium line height).

### Docs
- README (English and Chinese), `SUPPORT.md`, `docs/ROADMAP.md` and the project website describe the unified shape/type tokens, 48 dp touch targets, pull-to-refresh and comment delete confirmation.
- This release is REQ-06 part one only; the full-screen file editor, edit/preview toggle, unsaved-exit confirmation, pull-to-refresh on issue/PR/release detail screens and the minimum touch area of inline clickable image badges in Markdown are not included and remain open in the roadmap.

## [0.10.0] - 2027-01-01

### Added
- Account-scoped offline cache backed by a Room database (`repodeck-cache.db`): home lists (Discover, Repositories, Stars, Inbox), repository metadata, README, directory listings and small UTF-8 files, issue/PR lists and details, comment pages, release lists and details, branches and tags are stored between launches. Each row is keyed by the `guest` scope or `acct-<numeric id>` — never by a token or token hash.
- Conditional requests: cached resources are revalidated with `If-None-Match` / `If-Modified-Since`; a `304 Not Modified` reuses the stored body without spending GitHub API quota and merges any updated `ETag`, `Last-Modified` or `Link` pagination metadata into the stored entry.
- Offline fallback: when a request fails in transport, the cached response is returned instead of an error and the home list shows a "Showing cached content · offline" notice (also when the cached list is empty). HTTP errors (`401`, `403`, `404`, `409`, `422`, `429`, `5xx`) still surface as errors and never fall back to stale data. Launching offline keeps the saved account identity so cached screens stay readable; a later `401` still surfaces.
- Cache writes are bounded: entries over 256 KiB are not stored, each scope is capped at 32 MiB with oldest-accessed entries evicted first, and eviction plus replacement run in one Room transaction.
- Rate-limit messages now include the recovery time when GitHub provides it: `403` with `X-RateLimit-Remaining: 0` appends `Resets at HH:mm` from `X-RateLimit-Reset`, and `429` reports the `Retry-After` seconds.

### Changed
- Write actions invalidate the affected cache entries in the current scope only: editing an issue/PR drops its detail and list pages, creating/editing/deleting a comment drops comment pages, committing a file drops contents and README entries, starring drops search / personal-repo / starred list pages and the exact repository key, and notification read/subscribe actions drop inbox pages.
- Switching accounts selects the new account's cache scope so each account's cached responses stay separate; signing out or removing an account clears that account's scope before its token is deleted (a purge failure aborts with a message and leaves the account retryable), signing out of the last account clears the whole cache, and a generation guard prevents requests issued before a scope change from writing into the old scope.
- A new `fromCache` flag on `Page` flows into the home list state, and the offline notice is carried with the in-memory list snapshot when switching destinations.

### Fixed
- HTTP `304` responses are treated as successful revalidation rather than errors, and the cached validators are refreshed from the response headers.
- A `404` for a repository README removes any previously cached README so a deleted README cannot reappear offline, and a fresh response too large to cache removes the stale entry it replaces instead of keeping it indefinitely.
- Requests without a token never read or write an account cache scope, and authenticated requests never read or write the guest scope.
- Each cache write carries a unique revision, and late cleanup (a `404`, an oversized body, a scope change during a write) deletes only the revision it read or wrote, so it can never remove a newer entry for the same resource — even one with the same body but refreshed validators.
- Cancellation during cache reads, writes or invalidations propagates to the caller instead of being swallowed; cleanup that must finish runs even after cancellation.

### Tests
- New JVM suites `CacheKeysTest` (4 cases: distinct keys per resource, prefix isolation across repositories, exact-removal rule for `repo|owner/name`, escaped components for `|` and `%`) and `CacheBudgetTest` (5 cases: entry bounds, no eviction when under cap, single and full eviction, already-over-cap usage).
- `GitHubApiTest` gains 25 cases: `304` revalidation reuse with ETag refresh, 304 without ETag keeping the stored validator, 304 `Link` pagination merge (next cleared when the header drops the next relation, kept when the header is absent), fresh body/ETag replacement, offline fallback with `fromCache`, HTTP errors never falling back, per-scope isolation, authenticated requests bypassing the guest cache, unauthenticated requests bypassing an account cache, oversized responses not cached, evicting stale entries and throwing instead of falling back to cache, missing README not cached and README 404 invalidation (account and guest scopes), work/star cache invalidation, scope change during a request and while a cache put is suspended, late cleanup keeping a newer entry (different body and same body with a newer revision), cancellation propagating from a cache write, and rate-limit reset / `Retry-After` messages.
- `DeckViewModelTest` gains 11 cases: switched account does not reuse the previous account's ETag, sign-out of the last account clears the whole cache, sign-out with a promoted account clears the departing account's scope, scope purge and full-cache purge failures abort without deleting the token, removing a saved account clears only its scope and reports a purge failure without deleting its token, offline fallback with and without cached items, cache revalidation of a prefetched entry showing no offline notice, and the offline notice surviving a destination switch.

### Docs
- README (English and Chinese), `SUPPORT.md` known limitations, `docs/ROADMAP.md` (P0 item and REQ-04 checked off with the scope of this first part) and the project website now describe the offline cache, its limits (network-first fallback, home-list-only offline notice, 256 KiB / 32 MiB caps) and the remaining P0 work (OAuth device flow, on-device acceptance).


## [0.9.0] - 2027-01-01

### Added
- Compact copy icons (32 dp button, 17 dp glyph) on the source file viewer and on Markdown fenced code blocks: copies the full source text / the full fenced block to the clipboard and confirms with a toast; fenced blocks keep their original text through Markdown preprocessing, and a block cut by the document preview limit is labelled "Partial preview" and cannot be copied.
- Notification inbox deep links: tapping an Issue, pull request or Release notification opens the matching discussion or release detail in the app and back returns to the inbox; unsupported notification types show a notice with an optional GitHub browser link.
- Inbox read and subscription management: mark a thread read, mark all notifications read (with confirmation) and unsubscribe from a thread, plus Unread / Participating / All filters. Changing notifications requires a classic PAT with the `notifications` scope; a 403 explains the token requirement.
- In-app link navigation keeps a bounded history (up to 8 entries): following a link to another repository or issue and pressing back returns to the previous repository with its loaded content, and only then closes the repository.
- Same-document `#anchor` links in Markdown now scroll to the matching heading inside the reading card; heading slugs follow GitHub rules and duplicate headings receive `-1`, `-2` suffixes.
- Markdown files opened from the Code tab (`.md`, `.markdown`) render as native Markdown instead of plain source text, while the Edit file action keeps editing the raw document.
- Relative links and images resolve against the directory of the document being read (`README.md`, nested README paths and Markdown files), normalizing `./` and `../` segments and preserving query strings and fragments.

### Changed
- Long Markdown documents (README, issue/PR/release bodies and Markdown files in the Code tab) now render lazily on the host `LazyColumn`, one item per top-level block instead of composing every block inside a single card item; the card keeps its rounded surface and 1 dp border across segments, each block has its own selection container, and `#anchor` links scroll to headings that are not yet composed by resolving the card's absolute item index from the visible lazy items. Images inside Markdown blocks are released together with their segment when it scrolls off screen, and a new `RepodeckApplication` caps the Coil memory cache at 10% of available memory and the disk cache at 48 MB.
- Repository detail tabs now use a swipeable pager kept in sync with the tab row (tap, swipe or programmatic selection). The custom drag-threshold switcher is gone, so horizontal scrolling inside code lines, fenced code blocks or wide tables consumes the gesture before the pager turns the page.
- The source file viewer renders lines lazily in a `LazyColumn` instead of composing up to 1500 rows at once, shows plain text on the first frame while syntax highlighting runs on `Dispatchers.Default` and results computed for a previous file are discarded when the file changes; logical lines longer than 200 characters are split into continuation rows, so a minified single-line file is laid out in bounded chunks instead of one text run; the shared horizontal scroll width is `max(monospace advance × weighted character count of the widest row, measured width of the widest candidate rows)` (ASCII 1, tab 4, non-ASCII 2).
- `DeckViewModel` now receives its GitHub API, credential store and IO dispatcher through the constructor (wired by a `ViewModelProvider.Factory` in `MainActivity`), and in-app github.com link routing moved to the pure-JVM `LinkPolicy.githubRoute` parser. No user-visible behavior change.

### Fixed
- Links in README, issue, pull request and comment bodies that are not `github.com` addresses (official docs, external sites, `mailto:`) now open in the system browser or mail client instead of doing nothing; `javascript:`, `data:`, `vbscript:`, `file:`, `content:`, `intent:` and `tel:` links are still rejected, and `github.com` addresses that have no in-app route fall back to the browser.

### Tests
- New JVM suite `MarkdownCardTest` (17 cases): lazy card segment counts and rounded-edge distribution for 0/1/2/3 blocks with and without truncation, segment slot-height absorption of the host list gap (including segments shorter than the gap), `headingIndexForAnchor` exact / percent-encoded / case-insensitive / missing / duplicate `-1` suffix lookups, `findHeadingAnchor` resolving headings nested inside quotes, and `markdownCardStartIndex` resolution for visible first and later segments, missing cards and unrelated content types.
- New JVM suite `CodeLinesTest` (14 cases): line count and truncation metadata of `highlightCodeLines`, keyword/comment span styles, plain fallback for unknown languages and empty input, `plainCodeLines` text parity without spans, CRLF/lone-CR/trailing-newline and non-positive line-limit edge cases, continuation-row chunking with span rebasing and surrogate-pair safety, weighted width units, and palette construction. `MarkdownParserTest` gains cases for a fence cut by the preview limit (`truncated` flag) versus fences closed before the cut, raw fenced text (HTML tags, comments, reference definitions, trailing spaces and tabs) preserved while prose HTML is still stripped, blockquote and nested blockquote fences keeping their interior whitespace and indentation, a quoted fence ending at the container boundary leaving the following fence verbatim, multiline HTML comments hiding fence-like lines, and a quoted fence cut at a newline boundary marked partial.
- New JVM suite `DeckViewModelTest` (12 cases): blank-token rejection without network, sign-in success and 401 message, multi-account switch success with content reset and failure rollback to the previous account, sign-out promotion of the next saved account and vault wipe for the last one, list cache restore without refetch plus refresh invalidation, in-app link navigation and back-stack restore, tag read-only guard (no write requests), 403 rate-limit / 409 conflict / 429 messages, and stale list responses dropped after an account switch. Plus `LinkPolicyTest` cases for the github.com route parser (scheme-relative input, percent-encoded host, numeric-port check, segment-split-before-decode) and the bounded back stack.

### Docs
- Add a reusable on-device acceptance checklist (`docs/DEVICE_ACCEPTANCE.md`: device matrix, light/dark, tablet, accessibility, weak/offline network, token expiry, binary/oversized files, multi-account privacy); every item stays unchecked until it is observed on real hardware.
- Add third-party requirements analysis (`docs/REQUIREMENTS.md`, 20 REQ items in P0/P1/P2) and wire the candidate list into `docs/ROADMAP.md`.

## [0.5.0] - 2026-12-31

### Added
- Multiple accounts: sign in to several GitHub accounts, switch between them from the Account screen, and remove an account without touching the others.
- Sessions are persisted in one AES/GCM-encrypted vault keyed by Android Keystore; existing single-token installations migrate on next launch.
- Switching accounts cancels in-flight requests, clears cached account content and verifies the new token before it becomes active; a failed switch restores the previous account.

### Changed
- Signing out deletes only the active account's saved token and switches to the next saved account, or clears all local credential material when it was the last one.

## [0.4.2] - 2026-12-31

### Changed
- Compact single-line repository search field (44 dp) with clear button.

## [0.4.1] - 2026-12-31

### Added
- Swipe left/right on repository detail to move between Overview, Code, Issues, PRs and Releases.
- Edit GitHub profile (name, bio, company, location, website) from the Account screen; requires a classic token with the `user` scope.
- GitHub repository, issue/PR and file links open inside the app; external links still open the browser.
- In-memory session cache for home lists and repository detail tabs: switching tabs or pages restores the previous data without re-fetching; explicit refresh invalidates it.

### Fixed
- Markdown: relative images and links now resolve against the repository ref (and linked badges render), while relative links without a base render their label instead of raw markup.
- Write feedback stays scoped to the selected ref.

### Changed
- Removed the large Discover hero placeholder block; the search field now sits at the top of the screen.

## [0.4.0] - 2026-12-31

### Added
- Branch and tag selection in repository details: browse the README, directories and files at any branch or tag, and commit edits to the selected branch.
- Read-only guard while viewing a tag, with a paged picker (100 per request) that marks the default branch.

### Changed
- README, file and contents requests now carry the selected ref; edits commit to the selected branch instead of always the default branch.

## [0.3.0] - 2026-12-31

### Added
- Native code syntax highlighting in Markdown fenced code blocks and in the repository file viewer, using the fence info string or the file extension to pick the language.
- Light and dark token palettes for keywords, strings, numbers, comments, annotations, markup tags and attributes, keys, literals and function names.
- Language support for Kotlin, Java, Python, JavaScript, TypeScript, JSON, YAML, HTML/XML/SVG, CSS/SCSS, SQL, Go, Rust, C/C++, C#, Swift, Dart, PHP, Ruby, Lua, Groovy/Gradle, Shell, Dockerfile and config formats; unknown languages render as plain monospace text.
- Unit tests for tokenizer coverage, malformed input, token invariants, per-line splitting and file-name language detection.

## [0.2.0] - 2026-12-31

### Added
- Editing issue/PR title, description and open/closed state with the real PATCH endpoints.
- Comment threads: read comments anonymously, post a comment, edit or delete your own comments.
- File and README editing: commit UTF-8 text to the default branch through the contents API, with explicit sha and commit message.

### Changed
- Request layer supports JSON bodies for POST/PUT/PATCH and reports 409/422 conflicts clearly.
- Sign-in and README document the write scopes editing requires.

### Known limitations
- No branch selection yet: commits go to the repository default branch.
- No image/binary editing or new-file creation.

## [0.1.2] - 2026-12-31

### Fixed
- Use a stable project preview signing key for release APKs instead of the ephemeral Android debug key, so future updates install in place.
- CI restores the signing key from repository secrets; the key itself is never committed.

### Note
- Builds signed with the earlier ephemeral debug key must be uninstalled once before installing 0.1.2 or later.

## [0.1.1] - 2026-12-31

### Added
- Native Markdown renderer for READMEs, issue/PR bodies and release notes: headings with dividers, emphasis, strikethrough, inline code, fenced code blocks with language labels, ordered/unordered/nested/task lists, blockquotes, GFM tables with alignment, horizontal rules, HTTPS images (badge-aware sizing, tappable when linked) and clickable links (http/https/mailto only).
- Markdown parser unit tests covering inline formatting, code blocks, lists, tables, quotes, image badges, HTML/front-matter handling, reference links, unsafe scheme rejection and truncation.

### Changed
- Release builds enable minification and resource shrinking with the debug signing key, producing a ~1.5 MB preview APK.
- Markdown preview safety: HTML tags/comments are stripped, scripts/unsafe schemes are never linked, images load directly over HTTPS.

## [0.1.0] - 2026-12-31

Developer preview — first public source drop.

### Added
- Discover and search public repositories with GitHub query syntax, sorting (stars, forks, updates) and pagination.
- Personal repositories, starred repositories and unread notification threads for signed-in users.
- Repository overview: README preview, default-branch directory browsing, small UTF-8 source files, Issue/PR lists with open/closed filters, release history, and "open on GitHub" hand-off.
- Personal access token sign-in stored with Android Keystore AES/GCM; explicit star/unstar verified against the server.
- Material 3 light/dark theme, edge-to-edge layout, bottom navigation on phones and navigation rail on wide screens, selectable text, loading/error/empty states.
- MockWebServer unit tests covering pagination, authorization headers, explicit write methods, redirect refusal, rate-limit reporting and binary/invalid content rejection.
- Android CI workflow (unit tests, lint, debug APK artifact) and tag-driven release workflow.

### Known limitations
- No OAuth device flow yet; sign-in uses a manually created personal access token.
- No offline cache, account switching, Markdown rendering or syntax highlighting.
- Issue/PR discussions are read-only; write actions open the GitHub page.
- On-device acceptance (screenshots, accessibility checks, real-device API journeys) is still pending.
