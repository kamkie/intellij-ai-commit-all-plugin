---
status: accepted
accepted_at: 2026-12-09T00:45:57+01:00
date: 2026-12-09
decision-makers: Kamil Kiewisz <kamkie@outlook.com>
consulted: Codex
informed: Repository contributors
---

# Default to inexpensive models for commit messages

## Context and Problem Statement

A real Air-only test in IDEA 2026.3.1 reached the configured Codex agent. Without commit-specific model preferences, its session used GPT-6.2 Astra at high effort for a one-line Git message. [ADR 0090](adr-0090-use-air-and-optional-commit-message-providers.md) delegates harness selection to Air. The maintainer wants an inexpensive default for commit messages in the shipped plugin and its tests.

## Decision Drivers

- Prefer an available, configured Codex harness using GPT-6 Luna at low reasoning effort.
- Support users who have another harness configured and want a similarly inexpensive model.
- Preserve explicit settings and keep commit generation independent of interactive coding sessions.

## Considered Options

- Let every commit inherit the harness's normal coding model.
- Select an inexpensive advertised model for commit generation.

## Decision Outcome

Chosen option: "Select an inexpensive advertised model for commit generation", because a short Git message does not need the default interactive coding model.

This decision refines the Air harness-selection clause of ADR 0090. Its optional provider dependencies, provider order and Git safeguards continue to apply.

Under automatic harness selection, prefer a configured and ready Codex. If it is unavailable before sending the diff, use a ready harness already configured in Air, preferring the user's configured choice when several are available. An explicit choice takes precedence over a default. For Codex use GPT-6 Luna (`gpt-6-luna`) with low reasoning effort. For Claude choose a supported Haiku model. For other harnesses select an advertised low-cost tier, for example Gemini Flash when offered. When cost or tier cannot be established, retain the configured model. Resolve actual model identifiers and supported controls from the harness. Apply the same defaults to direct and Air-launched commit-message tests.

Apply these defaults to commit generation only. Air 263's native action reads its commit profile asynchronously. A temporary application-wide profile change would leak across projects. The implementation must preserve user choices and concurrent requests. If the available API cannot isolate a preference, surface the limitation before enabling that path. Stop after a failed or canceled request without sending the diff to a second agent.

### Consequences

The test must inspect the request received by the harness. A model name saved in the IDE proves only the requested preference.

### Confirmation

Exercise a real Air-to-Codex generation in IDEA 2026.3.1 on an isolated display. Verify both the generated commit and the model and effort reported by the agent. Cover unavailable Codex with configured Claude/Haiku, another advertised inexpensive tier, an unknown tier, explicit preferences, cancellation, and no configured harness. Link results in PR #78.

## Pros and Cons of the Options

Inheriting the coding model needs no additional integration but can use high reasoning effort for every message. Explicit commit defaults require checking native model availability and isolating the request across projects.

## More Information

[Implementation plan](../../.agents/plans/archive/PLAN-low-cost-commit-models.md)
