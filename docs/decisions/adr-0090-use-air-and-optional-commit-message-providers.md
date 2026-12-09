---
status: accepted
accepted_at: 2026-12-08T23:37:26+01:00
date: 2026-12-08
decision-makers: Kamil Kiewisz <kamkie@outlook.com>
consulted: Codex
informed: Repository contributors
---

# Use Air and optional commit-message providers

## Context and Problem Statement

IDEA 2026.3.1 refused to load AI Commit All 0.1.0 because its required JetBrains AI Assistant build was incompatible. The same IDEA installation already bundled Air, which offers commit-message generation in the Commit tool window. [ADR 0013](adr-0013-require-jetbrains-ai-assistant-plugin.md) makes that load failure intentional today.

## Decision Drivers

- Let a user with bundled Air generate a message, commit, and push without installing either JetBrains AI Assistant or GitHub Copilot.
- Allow users who already use AI Assistant or Copilot to choose that provider.
- Preserve the existing Git workflows, keyboard shortcuts, and supported 2026.2 installations.

## Considered Options

- Discover Air, AI Assistant, and Copilot at runtime.
- Make Air a mandatory dependency.

## Decision Outcome

Chosen option: "Discover Air, AI Assistant, and Copilot at runtime", because it supports Air-only installations and lets existing users keep their provider.

This decision supersedes ADR 0013. Copilot must work on the free IntelliJ IDEA feature set when both JetBrains providers are absent. Keep the platform, VCS, and Git dependencies required. Air (`com.intellij.air`), JetBrains AI Assistant (`com.intellij.ml.llm`), and GitHub Copilot (`com.github.copilot`) are all optional at load time.

Offer an automatic setting and an explicit provider choice. Automatic selects the first available generator in this order: Air, AI Assistant, Copilot. This retains the existing AI Assistant behavior on systems without Air. An explicit selection stays selected if the provider is disabled or removed. Never send the same change to another provider after a generation starts or fails.

Invoke the selected provider's native Commit action with the included changes and visible message field. Air's own agent selection remains under Air's control. When no generator is available, the plugin loads and the native manual Commit and Push actions and shortcuts remain usable.

### Consequences

The provider's action ID allows dispatch. Automatic Commit and Push also require reliable evidence for the outcome of that particular invocation. A canceled or failed request may leave an older message visible. Treat ambiguous completion as a stop, even when that text is nonempty. Preserve the existing user-edit safeguard and the separate outgoing-only push workflow.

### Confirmation

Exercise a real IDEA 2026.3.1 Air-only installation. Generate into the visible field, then confirm the commit in a disposable repository and push to a local bare remote. Check cancellation with a prefilled message and confirm the repository and remote refs stay at their starting commits. Repeat provider selection and failure paths with optional provider fixtures and verify loading with all three absent.

## Pros and Cons of the Options

Runtime discovery preserves the 2026.2 baseline and supports users who choose different providers. It requires testing provider availability and completion separately. A mandatory Air dependency simplifies selection but would reproduce the load failure on installations that disable or lack Air.

## More Information

[JetBrains Air commit-message workflow](https://www.jetbrains.com/help/air/air-in-ides-review-changes.html) · [Implementation plan](../../.agents/plans/archive/PLAN-commit-message-providers.md)
