# Changelog

All notable public plugin-facing changes are documented in this file.

The format is based on Keep a Changelog. Release tags should use semantic version tags in the form `vMAJOR.MINOR.PATCH` for stable releases or `vMAJOR.MINOR.PATCH-PRERELEASE` for prereleases.

The current stable release, `v0.1.0`, is available on [GitHub](https://github.com/kamkie/intellij-ai-commit-all-plugin/releases/tag/v0.1.0) and [JetBrains Marketplace](https://plugins.jetbrains.com/plugin/34800-ai-commit-all).

This changelog records plugin source and runtime behavior changes, public plugin documentation changes, compatibility and support changes, and CI or release pipeline changes that affect the plugin artifact or publication. Internal AI-agent documentation, repository workflow notes, plans, proposals, ADR maintenance, scenario-register tracking, and test-case inventory changes are intentionally omitted unless they also change public plugin behavior or release artifacts.

## [Unreleased]

### Changed

- Generate commit messages with bundled JetBrains Air in IntelliJ IDEA 2026.3. Automatic selection falls back to JetBrains AI Assistant and then GitHub Copilot. You can also choose a provider in Settings, including Copilot in free IntelliJ IDEA.
- Air uses GPT-6 Luna at low effort in Codex by default. When Codex is unavailable, Air uses a configured harness, preferring Haiku in Claude or an advertised low-cost model. Generation preserves your global Air profile.

### Security

- Updated Gradle, its build plugins, and the libraries used to test IDE integration. The plugin distribution contains only the AI Commit All JAR.

## [v0.1.0] - 2026-10-05

### Added

- First stable release of the `AI | Commit | Push` Git workflow, using JetBrains AI Assistant to generate commit messages and the IDE's standard commit and push checks.
- Commit and push shortcut integration with a settings opt-out, plus changelist and Git staging-area support.

### Changed

- The stable GitHub ZIP and the signed JetBrains Marketplace package support IntelliJ Platform 2026.2/build 262 and compatible JetBrains IDEs with Git and AI Assistant installed.

## [v0.1.0-beta.10] - 2026-07-24

### Changed

- Raise the minimum supported IntelliJ Platform to 2026.2/build 262 and move development and CI to JDK 25, with compatible IntelliJ IDEA, PyCharm, and WebStorm 2026.2 verifier and UI gates.
- Reuse green exact-head CI during beta release preparation and reserve the full local prerelease and UI matrices for unpushed executable changes or commits without equivalent validation.

### Fixed

- Preserve the confirmed staging-area Commit UI selection through AI generation in the default Commit workflow and reapply it immediately before the IDE default commit executor, preventing a later tracker refresh from turning a staged commit into a no-op.

## [v0.1.0-beta.9] - 2026-07-10

### Fixed

- Continue staging-area workflows immediately when direct Git index confirmation proves every selected path is staged or HEAD-identical, while applying and verifying the current Commit UI inclusion model before AI invocation. This removes plugin-owned tracker refresh waits but cannot eliminate delays caused by a separately starved EDT.

## [v0.1.0-beta.8] - 2026-06-26

### Changed

- Expanded automated coverage for VCS outgoing-commit refresh, staging-area selection, push completion, control color, and workflow synchronization guard paths.

### Fixed

- Avoid intermittent first-click no-ops on the `Push` section when the toolbar component's action-time data context changes during one click.

## [v0.1.0-beta.7] - 2026-06-25

### Fixed

- Avoid waiting on a synchronous Commit UI visual refresh after Git index-confirmed staging; the workflow now updates the required staging model state, schedules the visual tracker/root refresh asynchronously, and logs each synchronization substep.

## [v0.1.0-beta.6] - 2026-06-24

### Fixed

- Continue immediately after Git index confirmation with an index-confirmed Commit UI state when the IDE staging tracker remains stale, avoiding focus-dependent hangs after background staging has already succeeded.

## [v0.1.0-beta.5] - 2026-06-22

### Changed

- Updated release validation and CI tooling for Gradle 9.6.0, Spotless 8.7.0, Detekt 2.0.0-alpha.5, actions/checkout v7, and local `act` workflow runs so prerelease gates and publication artifacts continue to run on the current toolchain.

### Fixed

- Confirm Git staging-area selections against the Git index when `GitStageTracker` stays stale after staging, so staged or HEAD-identical paths can continue while worktree-only changes still fail closed.

## [v0.1.0-beta.4] - 2026-06-12

### Changed

- `Push` no longer opens the IDE Push Commits dialog just because earlier commits have not been pushed; commit-and-push now pushes immediately when the local branch is ahead of its tracked upstream, and a remote that moved ahead surfaces as a standard push error after the commit instead of a pre-commit dialog.

### Fixed

- Retry transiently missing push metadata within the bounded settling window when the local branch is ahead of its tracked upstream, on both the commit-and-push and outgoing-only push paths, instead of falling back to the IDE Push Commits dialog or stopping immediately.
- Continue the workflow instead of stalling in staging confirmation and stopping silently when a selected file has no real content change against HEAD after staging (for example a line-ending-only difference erased by Git line-ending normalization).
- Show a warning notification naming the cause when Git staging confirmation fails after its bounded retries, instead of stopping the workflow silently as an unsupported workflow.
- Explain that AI generation finished without producing a commit message (for example AI Assistant's own generation timeout on large changes), instead of showing the misleading standard "empty commit message" error.

## [v0.1.0-beta.3] - 2026-06-04

### Fixed

- Run Release Matrix UI validation automatically for semantic version tag pushes, using the manual defaults for tag-triggered runs.
- Continue AI completion stopped-signal handling while the IDE window is inactive, so clicking `Commit` and switching windows no longer delays the workflow until focus returns.

## [v0.1.0-beta.2] - 2026-05-25

### Fixed

- Attached the built plugin distribution ZIP to GitHub Releases created from semantic version tags.
- Fixed Gradle-based GitHub Actions checkouts to fetch tags so Git-derived plugin versions work in CI after semantic release tags.
- Reduced premature AI Commit All stops by boundedly rechecking transient AI Assistant, VCS, Commit tool window, action-routing, and safe-push metadata states before reporting the existing stop or fallback reason.

## [v0.1.0-beta.1] - 2026-05-24

### Changed

- Added generated Marketplace description and change-note metadata from repository source docs, with reviewed control visuals linked from the user guide assets.
- Added an empty-Detekt-baseline guard to Gradle, CI, and release validation so suppressed static-analysis findings cannot return unnoticed.
- Added GitHub Release automation for pushed semantic version tags, with release notes generated from the matching `CHANGELOG.md` release section.
- Expanded Marketplace listing preparation with real-time progress description copy, generated workflow GIF/PNG media, and release checklist validation for Marketplace media rendering.
- Separated Marketplace plugin SemVer from local distribution ZIP naming so release tags drop the leading `v`, post-tag builds use SemVer build metadata, and ZIP filenames omit the `g` prefix before Git hashes.

## [v0.1.0-alpha.10] - 2026-05-24

### Added

- Added Detekt Kotlin static analysis with a checked-in baseline, SARIF uploads to GitHub code scanning, and report artifacts in CI.
- Published Gradle unit test summaries and test report artifacts in GitHub Actions CI.
- Added a Trivy filesystem security workflow with SARIF uploads to GitHub code scanning and report artifacts.

### Changed

- Enabled Gradle configuration cache and made coverage verification cache-compatible for faster local and CI Gradle configuration.
- Updated README validation, prerelease status, CI, and manual validation scope notes to match the current build and workflow configuration.
- Rebuilt public plugin documentation around a concise README, dedicated user guide, troubleshooting FAQ, support policy in `docs/SUPPORT.md`, and a validation-focused behavior specification.
- Reworked validation documentation into a validation index, scenario register, release checklist, and dated validation report structure.
- Expanded the manual release workflow gate to require the requested annotated release tag on `main` and run documentation validation, formatting, Detekt, tests, coverage verification, plugin packaging, and the supported IDE Plugin Verifier matrix before Marketplace signing and publication.
- Validated repository agent artifacts in CI alongside documentation validation.
- Included JetBrains Starter IDE logs and screenshots in Release Matrix UI workflow evidence artifacts.

### Fixed

- Fixed JaCoCo coverage reporting for IntelliJ plugin tests so CI uploads nonzero production coverage instead of an all-uncovered report.
- Replaced the deprecated Codecov test-results action with `codecov-action` test-result uploads and explicit JUnit XML file collection.
- Prevented outgoing-only `Push` from opening the IDE Push dialog when there are no files to commit, while allowing normal tracked-branch outgoing commits to use safe immediate push.
- Removed the deprecated IntelliJ action invocation API from standard commit and push shortcut delegation.
- Waited for IntelliJ smart mode before executing default Commit workflow calls so `Commit` and commit-producing `Push` runs do not stall during project indexing.
- Avoided re-running `git add` on already-staged deleted or renamed paths in the Git staging-area workflow, fixing stale pathspec failures before AI message generation.
- Allowed `Commit` and `Push` to continue when clearing is disabled and AI Assistant reliably completes without changing a non-empty prefilled commit message, while keeping missing completion evidence and empty results fail-closed.

## [v0.1.0-alpha.9] - 2026-05-19

### Changed

- Derive Gradle project and IntelliJ plugin descriptor versions from Git tags and short commit hashes using Palantir `gradle-git-version`.

## [v0.1.0-alpha.8] - 2026-05-19

### Added

- Added a trusted Gradle dependency submission workflow so GitHub Dependency Graph can receive Gradle dependency snapshots from main-branch and manual runs.

### Fixed

- Avoided duplicated standalone Gradle wrapper validation in GitHub Actions while keeping wrapper validation enabled through `setup-gradle`.
- Moved push-only outgoing-commit preparation and post-commit safe immediate pushes off the UI thread while keeping the IDE push fallback on the event dispatch thread.
- Refreshed outgoing-commit availability after Git repository and push completion events so the `Push` section does not stay enabled after outgoing commits are pushed.
- Kept the `Push` section animation active until safe immediate Git pushes report completion instead of stopping immediately after push start.
- Routed the IDE push shortcut, including `Ctrl+Shift+K` on the default Windows/Linux keymap, to the plugin `Push` section while shortcut takeover is enabled.
- Used the safe immediate push path for outgoing-only `Push` clicks before invoking the IDE push workflow, avoiding the Push window for protected tracked branches when no force push is needed.

## [v0.1.0-alpha.7] - 2026-05-18

### Added

- Added CI checks for Gradle wrapper validation, source formatting, Markdown linting, documentation validation, and Kotlin source license headers.
- Added Dependabot, CodeQL scanning, CODEOWNERS, security reporting guidance, and contributor issue and pull request templates.

### Changed

- Replaced the standard Commit tool window `Commit and Push...` toolbar action with the plugin's three-section control, while preserving standard IDE commit-and-push executor and shortcut delegation paths.
- Kept the `Push` section available for already-created outgoing Git commits when there are no committable changes, delegating that case to the IDE push workflow.

### Fixed

- Matched the three-section control corner radius to the IDE button arc so it aligns with neighboring Commit toolbar buttons.
- Progress animation now starts on `AI`, advances to `Commit` after AI generation, switches to `Push` only after commit checks finish, and stays active through the post-commit push handoff.

## [v0.1.0-alpha.6] - 2026-05-18

### Fixed

- Waited through initial AI Assistant startup polling so `Commit` and `Push` workflows do not stop before generation begins.
- Prevented duplicate workflow starts from rapid repeated action or shortcut invocations.
- Allowed safe immediate push on protected branches when no force push is required.
- Bound plugin shortcut actions directly to the IDE commit shortcuts so takeover is registered even when shortcut mirroring is insufficient.
- Cleared commit-message control and document data before AI generation, not only the public `CommitMessageUi` text accessor.
- Moved all-files selection and Git staging confirmation off the UI event thread while returning Commit UI updates and AI invocation to the UI thread, so staging-area mode can reach AI commit-message generation.
- Prevented the running indicator from throwing a `negative dash phase` paint exception after animation starts.
- Increased the default AI generation timeout to 30 seconds so cold AI Assistant requests can finish in the first Commit or Push attempt.

## [v0.1.0-alpha.5] - 2026-05-18

### Fixed

- Preserved Git staging-area paths when synchronizing fallback Commit tool window inclusion, so already staged files are not dropped from the plugin workflow.
- Ensured the three-section control exposes its fallback accessibility description when Swing provides a blank description.

## [v0.1.0-alpha.4] - 2026-05-18

### Fixed

- Refreshed IntelliJ toolbar actions when AI activity starts or finishes so the three-section control can enter and leave its snake running state without waiting for user activity.
- Reloaded externally changed staged files before each Git staging tracker recheck, with bounded retries before AI commit-message generation.

## [v0.1.0-alpha.3] - 2026-05-18

### Changed

- Added default-on IDE commit shortcut takeover for `AI Commit All` `Commit` and `Push` workflows, with a settings opt-out.
- Clear stale commit-message text before AI generation by default, with a settings toggle to keep existing text.
- Implemented the three-section `<AI icon> AI | Commit | Push` Commit tool window control with an AI-only preparation path, commit and push routing, cumulative hover, and violet AI snake running styling.
- Moved the three-section Commit tool window control to the right of the IDE `Commit and Push...` button.

### Fixed

- Confirm Git staging-area inclusion before AI commit-message generation starts, avoiding intermittent first-run generation with incomplete staged input.
- Ensured Commit and Push workflows reuse the shared all-files preparation and AI generation gate before executing.
- Fixed Git staging-area commit workflow support when IntelliJ changelists are disabled.
- Normalized Git staging-area path de-duplication for nested module and product paths with mixed path separators.

## [v0.1.0-alpha.2] - 2026-05-15

### Added

- Added final IntelliJ-style `AI Commit All` and `& Push` action icons.
- Added Commit tool window actions that are visible only in supported Git commit workflow contexts and disabled when no committable Git content is available.
- Added Git change selection for tracked, unversioned, resolved-conflict, multi-changelist, and multi-root commit content while excluding ignored files.
- Added JetBrains AI Assistant commit-message action discovery and invocation through the IntelliJ action system.
- Added AI generation completion gating, configurable timeout and check interval settings, running activity state, and user-edit stop handling.
- Added commit-only and commit-and-push execution through IntelliJ commit workflow executors.
- Added plugin-owned notifications only for workflow stop paths without a more precise platform-owned message.
- Added pull-request CI, Plugin Verifier CI, signing configuration, Marketplace publishing configuration, and a manually gated release workflow.

### Changed

- Updated README and support documentation to describe the implemented but unreleased workflow, source repository, release process, and current validation limits.

### Fixed

- Fixed AI generation completion handling so user edits and still-running generation state stop the workflow without committing or pushing.

## [v0.1.0-alpha.1] - 2026-05-15

### Added

- Added `CHANGELOG.md` to track notable public plugin-facing unreleased and released changes.
- Added `SUPPORT.md` to define the current support policy and issue-reporting expectations.
- Added the initial Gradle Kotlin DSL and Kotlin/JVM scaffold for the IntelliJ Platform plugin.
- Added plugin descriptor metadata and the required JetBrains AI Assistant dependency.

### Changed

- Set the plugin version to `0.1.0-alpha.1`.
