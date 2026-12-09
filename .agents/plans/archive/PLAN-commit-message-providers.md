# Plan: Air and optional commit-message providers

Plan-ID: PLAN-commit-message-providers

Status: Closed

Close-Reason: Archived

Workers: 1

Filename: `.agents/plans/archive/PLAN-commit-message-providers.md`

## Readiness

- Plan readiness: Closed. PR #78 merged the provider implementation into main at `95c660d`. Release validation continues under the v0.2.0 candidate plan.
- Approved by: Kamil Kiewisz <kamkie@outlook.com>
- Approved at: 2026-12-08T23:37:26+01:00
- Open questions: None. Copilot must work on the free IDEA feature set without either JetBrains AI provider.
- Implementation progress: Complete. PR #78 merged the provider implementation into main at `95c660d`. Release validation continues under the v0.2.0 candidate plan.

## Status History

- 2026-12-08T23:27:20+01:00: none -> Draft by Codex <codex@openai.com>; prepared the companion plan for ADR 0090.

- 2026-12-08T23:37:26+01:00: Draft -> Approved by Kamil Kiewisz <kamkie@outlook.com>; explicitly accepted ADR 0090 and approved the plan.
- 2026-12-08T23:37:26+01:00: Approved -> In Progress by Codex <codex@openai.com>; dispatched implementation and started validation preparation.
- 2026-12-09T01:15:15+01:00: In Progress -> Implemented by Codex <codex@openai.com>; the packaged plugin passed live Air Push and cancellation in IDEA 2026.3.1. PR #78 tracks review and current-head checks.
- 2026-12-09T11:39:22+01:00: Implemented -> Closed by Codex <codex@openai.com>; PR #78 merged the provider implementation into main at `95c660d`. Release validation continues under the v0.2.0 candidate plan.

## Goal

Use bundled Air for the AI, Commit, and Push controls in IDEA 2026.3.1, with AI Assistant and Copilot independently optional. Continue supporting the existing 2026.2 baseline.

## Execution Graph

```mermaid
flowchart TD
    O1["O1[code]<br/>Approve scope and reconcile evidence"]
    W1["W1[code]<br/>T1: Integrate and verify providers"]
    O1 --> W1
```

## Task Packets

### Task Packet: T1-integrate-commit-message-providers

Task id: T1-integrate-commit-message-providers

Lane: implementation

Required skills: intellij-plugin-development, kotlin-plugin-style, plugin-test-tdd, repository-documentation.

Goal: Deliver the provider behavior and validation in ADR 0090 as a single coherent change.

Initial context budget: Start with ADR 0090, `docs/specification.md` requirements REQ-ID-002/003 and REQ-AI-*, the plugin descriptor, action discovery, invocation context, and completion observer. Expand to settings, shortcut promotion, and the IDE harness when wiring the normal entry points.

Allowed inputs: The above files, existing workflow coordinator and tests, project validation and review guides, packaged provider action registrations, and targeted IDE logs.

Forbidden inputs: Unrelated archived plans and Dependabot tooling changes.

Write scope: Provider metadata and Gradle wiring, Kotlin implementation and tests, IDE fixtures and compatibility checks, affected specification, decision records, support and user documentation, changelog, and this plan.

Dependencies: Acceptance of ADR 0090, then explicit plan approval.

Implementation:

1. Update requirements and remove the mandatory AI Assistant load dependency. Check the packaged descriptor and Gradle sandbox configuration independently. Preserve existing settings on upgrade and add the provider preference with Automatic as its default.
2. Resolve a provider once per workflow. Check action availability in the actual Commit context. Use the verified IDs `Air.Vcs.GenerateCommitMessage`, `Vcs.LLMCommitMessageAction`, and `copilot.git.commit.button`. Bind dispatch and completion to the same invocation. Detect user edits, cancellation, failure, and missing or stale signals before any automatic commit. Inspect each provider's success and failure behavior before selecting its completion signal.
3. Exercise the normal toolbar and shortcut paths in both changelist and Git staging modes. With no provider, allow native manual actions and shortcut handling. Preserve outgoing-only push semantics with no generation step.
4. Update installation, provider selection, troubleshooting, and supported-version evidence. Keep the 2026.2 matrix and add targeted 2026.3.1 validation for IDEA and bundled Air.

Validation:

- Test Air only, AI Assistant only, Copilot only, all available, none available, and a saved provider subsequently disabled. Verify routing, cancellation with prefilled text, concurrent user edits, timeout, provider failure, and success before automatic commit or push.
- Run targeted tests, full unit tests, formatting and static analysis, plugin packaging and descriptor checks, existing verifier and UI gates, and IDEA 2026.3.1 verification. Run the actual Air-only workflow in a disposable Git repository against a local bare remote with Assistant and Copilot absent or disabled. Record separate evidence for real provider generation and fixture coverage.
- Review the diff against the provider and Git workflow requirements. Validate docs and plan artifacts. Commit the verified change, open a draft PR, complete current-head CI and required review, and mark ready after findings are resolved.

Escalation triggers:

- Check provider evidence when a missing action or indistinguishable success and cancellation requires focused provider evidence. A login or subscription prompt in a real provider run should be recorded with the exact validation still outstanding.

Stop conditions: An ambiguous generation outcome stops the workflow before committing. Escalate an unresolvable provider contract before claiming an automatic flow works.

Expected output: Implementation commit, provider-specific test and verifier results, real Air workflow evidence, and a review-ready PR.

Result summary:

- Validation evidence: In a disposable IDEA 2026.3.1 project with only bundled Air enabled, the generated subject was `Document one-decimal rounding for trail distances before saving`. The plugin advanced the local and bare remote branches from `3249a68` to `4f28bd3`. Canceling a second generation after Air streamed text left both branches at `4f28bd3`. The test ran through IDE APIs on a private display with an authenticated Codex agent.
- A second real generation with the clean CI package from PR head `7dbf132` advanced both refs to `3ce27ec`. Air generated `Document that each trail entry preserves its measured elevation`.
- GitHub Plugin Verifier reported compatibility with IU-263.8311.190, including two experimental API usages, on the initial implementation. The 2026.2 IDEA, PyCharm, and WebStorm lanes also passed on that implementation.
- The full hosted IDEA 2026.3.1 fixture suite reported 36 passing scenarios and one skipped opt-in real-provider scenario at `0fe9384`. The model-selection plan records later live Push and streaming cancellation checks in an Automatic profile. The Copilot-only scenario uses a fixture and does not require either JetBrains AI plugin.
- Review risks: Canceled or stale results and shortcut takeover.

## Execution Model

One implementation worker owns the change and its tests. The orchestrator checks the final diff, test results, and remaining gaps before handoff.

## Long-Run Continuity

- Resume docs reread: `AGENTS.md`, this plan's readiness, packet and result summary, ADR 0090, `.agents/references/execution.md`, `.agents/references/orchestration.md`, `.agents/references/testing.md`, `.agents/references/reviews.md`, and `.gitmessage` before committing.
- Next action: None for this archived plan.
