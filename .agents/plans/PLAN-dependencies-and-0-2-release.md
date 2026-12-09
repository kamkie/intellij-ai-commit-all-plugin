# Plan: Update dependencies and prepare v0.2.0

Plan-ID: PLAN-dependencies-and-0-2-release

Status: Implemented

Workers: 1

Filename: `.agents/plans/PLAN-dependencies-and-0-2-release.md`

## Readiness

- Plan readiness: The maintainer approved the v0.2.0 candidate, tested ZIP, release notes and PR ready for review.
- Approved by: Kamil Kiewisz <kamkie@outlook.com>
- Approved at: 2026-12-09T11:22:19+01:00
- Open questions: None for the approved review handoff.
- Implementation progress: T1 and T2 are implemented. The candidate report records the local checks. [PR #79](https://github.com/kamkie/intellij-ai-commit-all-plugin/pull/79) owns exact-head CI, the downloadable candidate and review.

## Status History

- 2026-12-09T11:03:00+01:00: none -> Draft by Codex <codex@openai.com>; prepared from the five open update PRs, the default-branch dependency graph and the stable release checklist.

- 2026-12-09T11:22:19+01:00: Draft -> Approved by Kamil Kiewisz <kamkie@outlook.com>; approved v0.2.0 preparation through a review-ready PR.
- 2026-12-09T11:22:20+01:00: Approved -> In Progress by Codex <codex@openai.com>; assigned T1.

- 2026-12-09T11:48:17+01:00: In Progress -> Implemented by Codex <codex@openai.com>; both packets and the shared Starter dependency policy passed local validation.

## Goal

Deliver compatible library upgrades, an individual disposition for each Dependabot PR and alert family, and a tested unsigned candidate ZIP with draft release notes and an exact-commit readiness report. Preserve the supported 262 baseline and the 263 Air workflow.

## Task Packets

### Task Packet: T1-update-dependencies

Task id: T1-update-dependencies

Lane: implementation

Required skills: intellij-plugin-development, gh-fix-ci-security-quality.

Goal: Upgrade the wrapper to 9.9.3, the IntelliJ settings plugin to 2.20.1, git-version to 5.2.0 and Spotless to 8.12.0 after checking the actual PR diffs, wrapper integrity and compatibility. Review the other explicitly pinned libraries against current compatible releases. Keep Kotlin JVM at 2.4.21 while CodeQL rejects 2.5.0. Recheck supported CodeQL releases before deciding the disposition of #76.

Initial context budget: Read `gradle.properties`, `settings.gradle.kts`, `build.gradle.kts`, `buildSrc/build.gradle.kts` and Dependabot PRs #71, #73, #75, #76 and #77. Inspect the default-branch dependency submission and the [Kotlin check failure](https://github.com/kamkie/intellij-ai-commit-all-plugin/actions/runs/48275466408/job/148203957814).

Allowed inputs: Gradle wrapper files, dependency insight, SBOM, artifact inventories, advisories and upstream compatibility information. The earlier transitive remediation plan records the scope of existing overrides.

Write scope: Build settings, scoped dependency declarations, wrapper files, and affected build validation. Link each original update PR in the replacement and identify partial or deferred coverage.

Validation: Compare resolved records and actual plugin ZIP contents before and after the change. Verify separately the settings plugin, buildSrc, IDE Starter, test and shipped dependencies. Run unit tests, formatting, Detekt, CodeQL, coverage, plugin packaging and the four configured verifier lanes. Exercise IDEA 263 and the 262 matrix on isolated runners.

Escalation triggers:

- Report a compiler upgrade incompatible with CodeQL or the baseline IDE, a dependency owned by the IDE or Gradle itself, or a proposed update that adds a library to the plugin distribution. Record the path, selected version and compatible upstream fix when available.

Result summary:

- Review risks: Build tooling, IDE-owned dependencies and the shipped plugin can resolve different copies.
- Validation evidence: The default branch had 33 open alerts at intake (2 critical, 14 high, 16 medium, 1 low). The grouped security update reported `dependency_not_found`. Reconcile every alert against its actual owner, including duplicate paths. Advisory floors include Netty 4.2.17.Final, Jackson 2.21.7 and 3.1.7, OpenTelemetry API 1.67.0, LZ4 1.11.4, jsoup 1.23.2, Bouncy Castle 1.85 and Guava 33.7.2-jre. Verify the selected versions and the post-merge default-branch alert state. Kotlin Gradle plugin 2.4.10 in the build tool graph is distinct from the root Kotlin plugin declaration.

- Implementation evidence: `5946317` resolved the patched settings, buildSrc, plain build and both IDE Starter graphs. The unit suite had 599 passes and one skip, with 12 additional buildSrc passes. Spotless, Detekt, the empty baseline, coverage, plugin structure and packaging passed. The unsigned ZIP contained one project-owned JAR.

- Follow-up: Branch dependency submission exposed a second pair of Starter classpaths. Commit `91befb0` shares the eight version rules with both UI test source sets. An independent scan of 85 resolvable configurations located the older copies. Local checks covered the two compile and two runtime classpaths, the 262 and 263 harnesses, packaging and unit tests.

### Task Packet: T2-prepare-release

Task id: T2-prepare-release

Lane: implementation

Required skills: repository-documentation, intellij-plugin-development.

Goal: Prepare the candidate ZIP, public release notes and validation report; identify exactly which gates remain before tagging or publication.

Initial context budget: Read `.agents/references/releases.md`, `docs/validation/release-checklist.md`, `CHANGELOG.md` and `docs/SUPPORT.md`.

Allowed inputs: T1 commit and validation results, active plan and proposal indexes, `TASKS.md`, Marketplace public metadata and the v0.1.0 release report.

Write scope: Release notes, current public availability and support documentation, dated validation report, and eligible completed-work archive entries and indexes.

Dependencies: T1 validated. Prepare the reviewable materials on the branch. Verify the final release candidate against main after integration.

Validation: Inspect the built ZIP including its descriptor, optional providers and bundled libraries. Validate documentation, notes and Marketplace metadata, perform the archive sweep and record all tested IDE builds. Record current scanning, protection and environment status, any manual coverage gaps, the release commit, and a go or no-go decision with evidence. Reuse relevant exact-head CI. Reconcile the merged head, refreshed alerts and any fully superseded update PRs after integration.

Escalation triggers:

- Report outstanding critical findings with a confirmed shipping path, missing manual evidence, an unavailable signing environment, or a Marketplace prerequisite that requires the maintainer. Record the effect on candidate preparation, tagging or publication separately.

Result summary:

- Review risks: Tagged release metadata and Marketplace publication status require separate verification.
- Validation evidence: Latest GitHub release is v0.1.0. Marketplace reports stable update 1187809 approved and listed. Current support text still says approval is pending. The prior release's manual-validation exception applied only to v0.1.0. GitHub reports secret scanning and push protection enabled and no configured environments. At intake all five active plans were Implemented; recheck closure evidence before archiving.

- Implementation evidence: `6150c52` prepared the release notes, public availability and archive sweep. The [candidate report](../../docs/validation/reports/2026-12-09-v0.2.0-candidate.md) records dependency ownership, review-build versioning, reproducible checks and publication prerequisites.

## Execution Graph

```mermaid
flowchart TD
    O1["O1[code]<br/>Verify baseline and approval"]
    W1["W1[code]<br/>T1: Update and verify dependencies"]
    W2["W1[code]<br/>T2: Prepare and inspect candidate"]
    O2["O2[review]<br/>Check CI, PR and release evidence"]
    O1 --> W1 --> W2 --> O2
```

## Execution Model

One worker executes the two packets in sequence. The coordinator reviews each result and brings the combined PR through required CI and independent review. After authorized integration, verify which original PRs are fully covered before closing any and verify the release evidence against main.

## Long-Run Continuity

- Resume docs reread: `AGENTS.md`, this plan, `.agents/references/execution.md`, `.agents/references/orchestration.md`, `.agents/references/testing.md`, `.agents/references/reviews.md`, `.gitmessage` and the target packet's owner files.
- Next action: Verify the current PR head, candidate ZIP, hosted graph and review. After integration, the default-branch dependency submission owns alert closure.
