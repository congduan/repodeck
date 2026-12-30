# Security

Never include access tokens, private repository content or personal details in public bug reports. If a token is exposed, revoke it on GitHub.

Design boundaries in 0.1: requests build URLs from fixed GitHub API base plus encoded path/query segments; HTTPS, no redirects and no automatic retries for writes; Android Keystore AES-GCM encrypted local credential; no backup, telemetry or third-party proxy. Remote content is native text, not executable HTML. Signing out deletes local credential material and clears loaded account content.

This developer preview is not a security audit. The REST API and UI must be exercised on emulator and a physical device before production release. Use a narrowly scoped disposable token for testing. Report security problems without publishing sensitive details.
