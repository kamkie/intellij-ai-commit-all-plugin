# Support

Install the stable `v0.1.0` release from [JetBrains Marketplace](https://plugins.jetbrains.com/plugin/34800-ai-commit-all) or [GitHub Releases](https://github.com/kamkie/intellij-ai-commit-all-plugin/releases/tag/v0.1.0).
Marketplace lists the signed Stable package as [update 1187809](https://plugins.jetbrains.com/plugin/34800-ai-commit-all/versions).

For user-facing problem paths and FAQ entries, see
[Troubleshooting And FAQ](troubleshooting.md). This page owns support status,
reporting expectations, privacy guidance, and out-of-scope support cases, and
it does not repeat the troubleshooting FAQ.

## Current Support Status

- Support is best-effort.
- The latest stable release is `v0.1.0`. The [v0.2.0 candidate](validation/reports/2026-12-09-v0.2.0-candidate.md) is in preparation.
- Current IntelliJ Platform target: `2026.2`, build branch `262`.
- Current IDE scope: JetBrains IDEs with the VCS Commit tool window and
  compatible commit workflow APIs. The release verifier gate covers IntelliJ
  IDEA, PyCharm, and WebStorm `2026.2`, plus IDEA `2026.3.1` for the development version.
- PyCharm 2026.2 is published and its local verifier and UI lanes pass. Its
  required lane remains part of the full release-readiness matrix.
- Current VCS scope: Git only, including multiple Git roots.
- Version 0.1.0 requires JetBrains AI Assistant. The development version supports Air, JetBrains AI Assistant, and GitHub Copilot as optional providers, including Copilot in free IntelliJ IDEA.
- Release validation checklist execution remains required before release-readiness claims for
  final control rendering, staging-area modes, shortcut takeover, AI Assistant
  unavailable states, and full commit/push UI behavior.
  For v0.1.0 the maintainer directed use of the existing automated IDE
  harness without Computer Use testing. The report records that route,
  historical real-AI evidence, and the remaining manual coverage limits;
  `T-VAL-024` remains open.
- The release workflow supports gated Marketplace signing and publishing.
  The release workflow runs only from `main` at the requested annotated release
  tag, validates documentation, formatting, Detekt, tests, coverage, plugin
  structure, packaging, and the supported IDE verifier matrix before signing and
  publishing. The protected GitHub publication credentials are not configured;
  the first Stable upload used externally held encrypted signing credentials
  and the maintainer-directed validation route. Artifact checks, the verified
  signature, publication status, and validation gaps are recorded in the
  [v0.1.0 validation report](validation/reports/2026-10-05-v0.1.0.md).

See [README](../README.md) for the current supported scope decisions and
[Release Validation Checklist](validation/release-checklist.md) for current
manual validation expectations.

## Supported Scope

Support covers repository-local validation and plugin behavior for:

- Git repositories using the non-modal IntelliJ Commit tool window.
- Changelist-backed commit workflows and the Git staging-area commit workflow.
- Modified, added, deleted, moved or renamed, unversioned, and resolved-conflict
  paths exposed by IntelliJ VCS APIs.
- Provider commit-message generation invoked through the IntelliJ
  action system.
- The `AI`, `Commit`, and `Push` sections of the Commit tool window control.
- Default IDE commit and push shortcut takeover, plus the settings opt-out.

Support for Marketplace installation and update behavior starts after the first
Marketplace publication.

## Getting Help

Use repository issues or maintainer review channels for:

- Build, setup, or sandbox startup problems.
- Bugs in the plugin implementation.
- Supported IDE, Git, changelist, staging-area, commit, push, or AI Assistant
  integration questions.
- Release workflow, packaging, signing, or verifier failures that occur in this
  repository.
- Documentation gaps or unclear setup steps.

Before filing a workflow bug, check
[Troubleshooting And FAQ](troubleshooting.md) for common states such as missing
AI Assistant, AI timeout, disabled controls, push fallback, outgoing-only push
stops, conflicts, and background VCS operations.

Include as much of this context as applies:

- IDE product name and build number.
- Plugin version, release tag, or commit SHA.
- Operating system.
- Whether Git staging area is enabled.
- The selected provider, provider version, and whether its native Commit action works.
- Exact steps to reproduce.
- Expected and actual behavior.
- Relevant logs or screenshots with secrets removed.

For workflow bugs, also include the section used (`AI`, `Commit`, `Push`, or a
shortcut), whether the project had committable changes or outgoing commits, and
any branch or upstream state needed to understand push behavior.

Use `Help | Show Log in Explorer` from the IDE to open the active logs folder.
On Windows, IntelliJ Platform IDE logs are usually under
`%LOCALAPPDATA%\JetBrains\<Product><Version>\log`, for example
`%LOCALAPPDATA%\JetBrains\IntelliJIdea<Version>\log`.

## Out Of Scope

This project does not provide support for:

- JetBrains AI Assistant account, licensing, service availability, or model
  quality issues outside this plugin's integration behavior.
- Non-Git VCS support in the first version.
- IDE versions outside the documented supported range.
- Private forks or local changes that diverge from this repository.

## Security And Privacy

Do not post secrets, tokens, private repository contents, proprietary commit
messages, private remote URLs, or sensitive logs in public issues.

If a report involves sensitive information, open a minimal public issue that
says a private report path is needed, or use the private security-reporting
channel when one is available.

Report vulnerabilities, suspected secret exposure, or sensitive security details
through [SECURITY.md](../SECURITY.md), not through public issues.
