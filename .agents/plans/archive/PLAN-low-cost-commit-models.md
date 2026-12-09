# Plan: Inexpensive models for commit generation

Plan-ID: PLAN-low-cost-commit-models

Status: Closed

Close-Reason: Archived

Workers: 1

Filename: `.agents/plans/archive/PLAN-low-cost-commit-models.md`

## Readiness

- Plan readiness: Closed. PR #78 merged the model selection changes into main at `95c660d`. Its native Air evidence is preserved below. The v0.2.0 candidate plan owns release validation.
- Approved by: Kamil Kiewisz <kamkie@outlook.com>
- Approved at: 2026-12-09T00:45:57+01:00
- Open questions: None. Air accepts a detached commit profile and uses its original cancellation registry.
- Implementation progress: Complete. PR #78 merged the model selection changes into main at `95c660d`. Its native Air evidence is preserved below. The v0.2.0 candidate plan owns release validation.

## Status History

- 2026-12-09T00:42:15+01:00: none -> Draft by Codex <codex@openai.com>; prepared the companion plan for the expanded scope of PR #78.

- 2026-12-09T00:45:57+01:00: Draft -> Approved by Kamil Kiewisz <kamkie@outlook.com>; explicitly accepted ADR 0091 and approved implementation in PR #78.
- 2026-12-09T00:45:57+01:00: Approved -> In Progress by Codex <codex@openai.com>; dispatched the implementation packet.
- 2026-12-09T01:15:15+01:00: In Progress -> Implemented by Codex <codex@openai.com>; the packaged plugin passed live Air Push and cancellation in IDEA 2026.3.1. PR #78 tracks review and current-head checks.
- 2026-12-09T11:39:22+01:00: Implemented -> Closed by Codex <codex@openai.com>; PR #78 merged the model selection changes into main at `95c660d`. Its native Air evidence is preserved below. The v0.2.0 candidate plan owns release validation.

## Goal

Default commit generation to GPT-6 Luna at low effort in configured Codex, Haiku in Claude, or a corresponding inexpensive model in another configured harness.

## Execution Graph

```mermaid
flowchart TD
    O1["O1[code]<br/>Confirm preferences and native contract"]
    W1["W1[code]<br/>T1: Select and validate low-cost commit models"]
    O1 --> W1
```

## Task Packets

### Task Packet: T1-default-low-cost-commit-models

Task id: T1-default-low-cost-commit-models

Lane: implementation

Required skills: intellij-plugin-development, kotlin-plugin-style, plugin-test-tdd, repository-documentation.

Goal: Deliver the approved defaults through the Air commit workflow and make the result verifiable.

Initial context budget: Start with docs/specification.md and ADRs 0090 and 0091, provider discovery, Air invocation binding, native settings and the real-Air integration test.

Allowed inputs: The accepted provider plan and specification, the bundled Air model/harness contracts, local disposable IDEA traces, and provider-specific tests.

Forbidden inputs: User-wide agent config changes, credentials, unrelated dependency upgrades.

Write scope: Commit-specific provider selection and invocation, test fixtures, requirements, support documentation, and PR validation evidence.

Dependencies: Acceptance of ADR 0091 and approval of this plan.

Implementation:

1. Select an available configured harness before disclosing the diff. Respect explicit preferences. Resolve a supported low-cost model per harness and low reasoning effort on Codex.
2. Apply the choices using an isolated native commit request or a safe commit-only default. Preserve generation ownership, manual actions and cancellation.
3. Add provider menu and fallback regression tests, verify effective model and effort in an actual 2026.3.1 Air run, and document platform limits.

Validation: Run unit tests, formatting, static analysis, packaging, Plugin Verifier and the IDE harness. Use a disposable repository and separate display for real generation, commit, push and cancellation. Complete CI, review and finding disposition on PR #78.

Escalation triggers:

- Report a native API that cannot isolate one commit request from another project.
- Check the advertised model menu if a configured harness does not offer the requested model or effort.

Stop conditions: Do not start implementation before approval or substitute an unverified model for an explicitly selected one.

Expected output: Tested behavior, native runtime evidence and PR #78 ready for human review.

Result summary:

- Validation evidence: On IDEA 2026.3.1 (263.8311.190) with only bundled Air enabled, the clean archive from `8b63cec` started with Automatic and no saved commit preferences. ACP reported `gpt-6-luna`, low effort and a successful turn. The plugin generated “Document elapsed trail time units” and advanced both local and bare refs from `8f74477` to `43e6506`. The Automatic profile stayed unchanged. A direct, ephemeral Codex invocation also returned a commit subject at Luna/Low.
- Canceling another real Air turn after it streamed “Document descent” preserved the modified README and left both refs at `43e6506`. The trace reported a single canceled turn.
- With Codex unavailable and the installed Claude ACP adapter requiring sign-in, a real Push stopped before sending a diff. The ACP channels had zero new events and both Git refs were unchanged. Tests cover a ready Claude/Haiku, another advertised inexpensive tier, preserving a configured model, explicit choices, and independent concurrent requests. Positive Claude generation requires an account authenticated in Air.
- Review risks: Unintended settings changes, expensive fallback selection, and resending a diff after failure.

## Execution Model

One implementation worker owns the changes. The coordinator verifies model selection and PR readiness.

## Long-Run Continuity

- Resume docs reread: `AGENTS.md`, ADRs 0090 and 0091, this plan, its companion provider plan, the current PR head, `.agents/references/execution.md`, `.agents/references/orchestration.md`, `.agents/references/testing.md`, `.agents/references/reviews.md` and `.gitmessage`.
- Next action: None for this archived plan.
