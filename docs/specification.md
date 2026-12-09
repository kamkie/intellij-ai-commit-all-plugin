# Plugin Behavior Specification

Last updated: 2026-07-16

This document is the validation contract for the intended observable behavior of
the `AI Commit All` IntelliJ plugin. It states what the plugin must do and where
that behavior is validated. ADRs remain the decision authority; this
specification turns accepted decisions into stable requirements for tests,
manual sandbox checks, and future documentation.

## Purpose And Scope

- Describes user-observable IDE behavior and the compatibility policy needed to
  validate it.
- Keeps implementation classes, package structure, reflection mechanics, and
  test-only helpers out of requirement wording unless the detail is itself an
  observable compatibility contract.
- Does not replace user-facing setup, usage, troubleshooting, or support docs.
- Does not replace ADRs in `docs/decisions/`; ADRs remain the authority for
  accepted decisions and supersession history.
- Authority order when conflicts appear: ADRs > approved plans > this
  specification > user-facing docs > validation records.

## Document Conventions

- Each requirement has a stable `REQ-<AREA>-NNN` ref. Keep refs stable when
  wording changes; do not renumber existing refs.
- The keywords `MUST`, `MUST NOT`, `SHOULD`, `SHOULD NOT`, and `MAY` follow
  RFC 2119 / RFC 8174.
- `Source:` lists the originating ADR, accepted plan, task ref, or descriptor
  contract.
- `Implements:` lists the primary task ref from `TASKS_ARCHIVE.md` when one
  applies.
- `Validates:` lists scenario refs from
  [validation/scenario-register.md](validation/scenario-register.md),
  release checklist refs from
  [validation/release-checklist.md](validation/release-checklist.md),
  or descriptor validation where no scenario row owns the assertion.

## Validation References

- Scenario registry: [validation/scenario-register.md](validation/scenario-register.md).
- Release validation checklist:
  [validation/release-checklist.md](validation/release-checklist.md).
- Behavior decisions: `docs/decisions/adr-NNNN-*.md`.
- Completed implementation tasks: `TASKS_ARCHIVE.md`.

## 1. Plugin Identity And Load Contract

- REQ-ID-001: The plugin ID and base package MUST be `pl.devopssolutions.aicommitall`. Source: ADR 0022. Validates: SCN-CONTROL-AUT-001.
- REQ-ID-002: The plugin MUST require platform, VCS, and Git capabilities and load with any combination of Air, JetBrains AI Assistant, and GitHub Copilot installed or disabled. Source: ADR 0090. Validates: SCN-AI-AUT-034, SCN-AI-MAN-002.
- REQ-ID-003: When no generator is available, the IDE native manual Commit and Push actions and shortcuts MUST remain usable. Copilot MUST work on the free IntelliJ IDEA feature set without either JetBrains provider. Source: ADR 0090. Validates: SCN-AI-MAN-002, SCN-AI-*.
- REQ-ID-004: The plugin MUST set IntelliJ Platform 2026.2, build branch 262, as the minimum supported platform and MUST leave the upper build bound open. Source: ADR 0089. Validates: generated plugin descriptor, T-VAL-018 (manual).
- REQ-ID-005: The plugin MUST be licensed under Apache License 2.0 and MUST identify its vendor as `DevOps Solutions Kamil Kiewisz` with email `kontakt@devopssolutions.pl` and URL `https://devopssolutions.pl`. Source: ADR 0018, ADR 0022.
- REQ-ID-006: User-visible plugin, control, notification, and settings labels MUST use the accepted `AI Commit All` product name unless a more specific requirement defines the visible section label. Source: ADR 0005. Validates: SCN-CONTROL-AUT-001, SCN-SETTINGS-AUT-010.

## 2. Commit Tool Window Activation

- REQ-ACT-001: The three-section control MUST be hidden outside an active supported Git commit workflow in the Commit tool window. Source: ADR 0009. Validates: SCN-CONTROL-AUT-007, SCN-CONTROL-AUT-008.
- REQ-ACT-002: Git MUST be the only supported VCS for the first implementation. Non-Git VCS contexts MUST report `UnsupportedVcs` and MUST NOT start AI, commit, or push work. Source: ADR 0009. Validates: SCN-SELECT-*, SCN-WORKFLOW-*.
- REQ-ACT-003: The control MUST be available for both the changelist-backed commit workflow and the Git staging-area commit workflow. Source: ADR 0020. Validates: SCN-STAGE-MAN-001..003, T-VAL-017 (manual).
- REQ-ACT-004: When a generator is available in the current Commit context, the primary actions MUST show the three-section control and hide the standard `Commit and Push...` toolbar action. When generation is unavailable, the native action MUST remain available under its normal IDE conditions. Source: ADR 0070, ADR 0090. Validates: SCN-CONTROL-AUT-001, T-IDEA-011 (manual).
- REQ-ACT-005: The control MUST appear in the Commit tool window primary action order after the IDE commit-and-push executor. Source: plugin descriptor. Validates: SCN-CONTROL-AUT-001.
- REQ-ACT-006: When commit workflow activation or synchronization initially cannot prove a supported workflow, the plugin MUST retry within a bounded settling window before reporting `UnsupportedWorkflow`, except that a staging-state confirmation failure after its bounded window MUST report `StagingConfirmationFailed` per REQ-ERR-003. A workflow type that is definitively unsupported remains terminal and MUST stop immediately without AI, commit, or push work. Source: ADR 0084, ADR 0088. Validates: SCN-WORKFLOW-*.

## 3. Three-Section Control

The control surface is `<AI icon> AI | Commit | Push`.

### 3.1 Sections And Routing

- REQ-UI-001: The control MUST expose exactly three sections in the order `AI`, `Commit`, `Push`, with their corresponding labels and the AI icon displayed for the `AI` section. Source: ADR 0015, ADR 0052. Validates: SCN-CONTROL-AUT-002..004.
- REQ-UI-002: Activating the `AI` section MUST start the `AI` workflow mode. Source: ADR 0052. Validates: SCN-CONTROL-AUT-002.
- REQ-UI-003: Activating the `Commit` section MUST start the `Commit` workflow mode. Source: ADR 0052. Validates: SCN-CONTROL-AUT-003.
- REQ-UI-004: Activating the `Push` section MUST start the `Push` workflow mode. Source: ADR 0052. Validates: SCN-CONTROL-AUT-004.
- REQ-UI-005: A fallback action invocation that cannot identify a specific section MUST default to `Commit` workflow mode. Source: PLAN-three-section-ai-commit-push-control. Validates: SCN-CONTROL-AUT-005.
- REQ-UI-006: The control MUST NOT start a workflow when no project is available. Source: ADR 0009. Validates: SCN-CONTROL-AUT-006.
- REQ-UI-018: Section activation MUST evaluate current action-time project, workflow, VCS, and push context before deciding whether to start a plugin workflow, stop fail-closed, or delegate to an IDE fallback path. Stale update-time visibility or enablement MUST NOT be the only basis for that execution decision. Source: ADR 0084. Validates: SCN-CONTROL-AUT-*, SCN-WORKFLOW-*.

### 3.2 Enabled, Disabled, And Running States

- REQ-UI-007: While no workflow is running and a supported Git workflow is present, section enablement MUST follow this matrix. When committable Git changes exist, `AI` is enabled, `Commit` is enabled only when the IDE commit operation is available, and `Push` is enabled only when the IDE commit-and-push operation is available. When no committable Git changes exist, `AI` and `Commit` are disabled but visible, while `Push` is enabled only when local outgoing commits exist and the push operation is available. Source: ADR 0047, ADR 0052. Validates: SCN-WORKFLOW-*.
- REQ-UI-008: While a plugin-owned workflow is running, every section MUST be disabled for further activation until the workflow completes. Source: PLAN-three-section-ai-commit-push-control. Validates: SCN-CONTROL-AUT-*.
- REQ-UI-009: The currently running section MUST display the running indication. The phase progression MUST follow the chosen workflow mode and MUST NOT advance past it: `Ai` mode keeps the indicator on `AI`; `Commit` mode advances `Ai` -> `Commit` and stops there; `Push` mode advances `Ai` -> `Commit` -> `Push`, where the move to `Push` happens when the push step starts after the commit completes. Source: ADR 0053. Validates: SCN-CONTROL-AUT-014.
- REQ-UI-010: `Push` MUST remain enabled when there are no committable Git changes but the project has outgoing local commits to push, subject to push availability. Source: ADR 0047. Validates: SCN-WORKFLOW-*.
- REQ-UI-011: Rapid repeated activation MUST NOT start multiple concurrent plugin workflows. A later activation while a workflow is in flight MUST leave the original workflow as the only active run. Source: PLAN-ai-generation-completion. Validates: SCN-WORKFLOW-*.

### 3.3 Visual Styling

- REQ-UI-012: The control MUST use the ADR 0053 violet AI, blue Commit, and green Push segmented styling. Source: ADR 0053. Validates: T-VAL-014 (manual).
- REQ-UI-013: Hover styling MUST be cumulative: hovering `AI` highlights only `AI`; hovering `Commit` highlights `AI` and `Commit`; hovering `Push` highlights `AI`, `Commit`, and `Push`. Source: ADR 0052. Validates: SCN-CONTROL-AUT-010..013.
- REQ-UI-014: Light and dark themes MUST both render the passive, hover, clicked, running, disabled, and divider-shade states described in ADR 0053. Source: ADR 0053. Validates: T-VAL-014 (manual).
- REQ-UI-015: Inactive section dividers MUST use the active-active, active-passive, and passive-passive shade variants from the styling reference. Source: ADR 0053. Validates: SCN-CONTROL-AUT-*.
- REQ-UI-016: The control's corner radius MUST match the IDE button arc so it aligns with neighbouring Commit toolbar buttons. Source: T-UI-003 (archived). Validates: T-VAL-014 (manual).
- REQ-UI-017: The control MUST expose accessible name and description text for assistive technology that conveys the active section and overall control purpose. Source: PLAN-three-section-ai-commit-push-control. Validates: SCN-CONTROL-AUT-*.

## 4. Change Selection

The selection is the set of files acted on by a workflow run.

- REQ-SEL-001: Selection MUST include every modified, added, deleted, moved, renamed, and unversioned non-ignored Git path that the IDE exposes as committable across all changelists and all Git roots. Source: ADR 0003. Implements: T-FILES-001, T-FILES-002, T-FILES-006, T-FILES-007. Validates: SCN-SELECT-*, T-VAL-005..010 (manual).
- REQ-SEL-002: Resolved-conflict paths MUST be included when the IDE exposes them as committable. Source: ADR 0003. Implements: T-FILES-003. Validates: SCN-SELECT-*.
- REQ-SEL-003: Ignored files MUST NOT be included. Source: ADR 0003. Validates: T-VAL-011 (manual), SCN-STAGE-AUT-015.
- REQ-SEL-004: When the Git staging area workflow is active, the workflow MUST stage every eligible unstaged non-ignored path before invoking AI generation and MUST confirm that every intended path is staged so the IDE commit operation commits the intended content. Source: ADR 0020. Validates: SCN-STAGE-AUT-001..026.
- REQ-SEL-005: Already-staged paths MUST remain staged when additional unstaged paths are selected for staging, and already-staged deleted or renamed paths MUST NOT be re-added as stale pathspecs after they are staged. Source: ADR 0020. Validates: SCN-STAGE-AUT-016..017, SCN-STAGE-AUT-021..022, SCN-STAGE-AUT-025..026.
- REQ-SEL-006: Multi-root and nested-module paths MUST be grouped per Git root and MUST NOT be merged or lost across roots. Source: ADR 0009. Validates: SCN-STAGE-AUT-004..005.
- REQ-SEL-007: Equivalent path spellings that differ only by slash direction MUST be treated as the same path so the selection is not duplicated. Source: PLAN-include-all-git-files. Validates: SCN-STAGE-AUT-006.
- REQ-SEL-008: The workflow MUST NOT invoke AI generation until staging state confirms that every expected path is staged or satisfied. Direct per-path Git index confirmation after staging MUST take precedence over blocking IDE status and tracker refresh waits when every expected path is either staged or HEAD-identical. A HEAD-identical path contributes no diff and need not appear in AI input. Any unconfirmed path or Git index check failure MUST retain the bounded IDE refresh, retry, and fail-closed fallback. Before invoking AI, the same EDT turn MUST apply the confirmed tracker state and included Git roots to the Commit UI and MUST verify through the current `CommitWorkflowUi` inclusion model that every expected staged path is visible; AI MUST NOT be invoked when that verification fails. The default Commit workflow MUST retain that exact confirmed handoff through AI generation and MUST reapply and verify it immediately before invoking the IDE default commit executor so later tracker refreshes cannot clear the intended commit roots. Later visual refreshes MAY remain asynchronous and best effort, but MUST NOT be required for either handoff. Source: PLAN-confirm-staged-before-ai-generation, PLAN-fast-path-staging-confirmation, PLAN-workflow-stop-feedback-and-push-alignment, PLAN-staging-enabled-commit-ui-reliability, T-BUG-019, T-BUG-020. Validates: SCN-STAGE-AUT-007..014, SCN-STAGE-AUT-020, SCN-STAGE-AUT-027.
- REQ-SEL-009: When the IDE changelist state is frozen, the workflow MUST treat the observation as provisional until bounded settling completes before staging mutation. If the state remains frozen after settling, the workflow MUST stop before staging mutation and MUST report `VcsFrozen`. Source: ADR 0016, ADR 0084. Validates: SCN-WORKFLOW-*.
- REQ-SEL-010: When a background VCS operation is already running, the workflow MUST treat the observation as provisional until bounded settling completes before staging mutation. If the background operation remains active after settling, the workflow MUST stop before staging mutation and MUST report `VcsBackgroundOperationRunning`. Source: ADR 0016, ADR 0084. Validates: SCN-WORKFLOW-*, SCN-STAGE-MAN-018.
- REQ-SEL-011: When selection collection appears empty, the workflow MUST retry or refresh the selection within bounded settling before reporting `EmptySelection`. If the selection remains empty after settling, the workflow MUST stop and MUST report `EmptySelection`. Source: ADR 0016, ADR 0084. Validates: SCN-WORKFLOW-*, SCN-STAGE-MAN-017.

## 5. AI Section Behavior

- REQ-AI-001: The `AI` workflow MUST collect the selection per Section 4, activate the non-modal commit workflow, prepare the staging area when applicable, capture the current commit message as a snapshot, invoke AI message generation, wait for completion, and stop without committing. Source: ADR 0052. Implements: T-AI-007. Validates: SCN-AI-*, T-VAL-023 (manual).
- REQ-AI-002: AI Assistant action discovery MUST locate the dedicated commit-message generation action by preferring the stable commit-message action ID, accepting compatible VCS commit-message generation actions, and excluding reword, rewrite, and conflict-resolution actions. Source: PLAN-ai-assistant-message-generation. Implements: T-AI-001..003. Validates: SCN-AI-*.
- REQ-AI-003: The selected provider MUST receive the active project, commit workflow, and visible commit-message control needed to generate into the current commit message field. Source: ADR 0090, PLAN-ai-assistant-message-generation. Implements: T-AI-004. Validates: SCN-AI-*.
- REQ-AI-004: When the AI Assistant action cannot initially be discovered or invoked, the workflow MUST retry within a bounded invocation window for refreshable action-discovery state. If the action still cannot be discovered or invoked after settling, the workflow MUST stop and MUST report `MissingAiAction`. Source: ADR 0014, ADR 0084. Validates: SCN-AI-*, T-VAL-016 (manual).
- REQ-AI-005: When `clearCommitMessageBeforeGeneration` is enabled, the commit-message control and underlying document MUST be cleared before AI generation begins. Source: PLAN-ai-generation-completion. Validates: SCN-SETTINGS-*.
- REQ-AI-006: AI generation activity MUST start in the `Ai` phase. The phase MUST advance according to the workflow mode as defined in REQ-UI-009 so the running indicator and workflow progress stay synchronized. Source: ADR 0053. Validates: SCN-CONTROL-AUT-014.
- REQ-AI-007: AI Assistant sign-in, unavailable, and other generation messages MUST be surfaced through AI Assistant's standard UI where the IDE supports it, without being replaced by plugin-owned text. Source: ADR 0014. Implements: T-AI-006. Validates: T-VAL-016 (manual).

### 5.1 Completion Detection

- REQ-AI-008: Completion detection MUST treat AI generation as complete only when the AI invocation has positive completion evidence and the current commit message is non-empty and either changed relative to the captured snapshot or, unchanged from an intentionally preserved non-empty draft when the selected provider supplies success-specific evidence that this same invocation wrote the final message. A stopped signal counts only when the selected provider can distinguish successful completion from cancellation and failure for this invocation. Source: ADR 0012, ADR 0081, ADR 0090. Implements: T-WAIT-001..004. Validates: SCN-AI-*.
- REQ-AI-009: Commit-message polling MUST run at the configured `completionCheckIntervalMillis` interval. Source: ADR 0012. Validates: SCN-SETTINGS-*.
- REQ-AI-010: When the user edits or clears the commit message during generation, the workflow MUST stop without committing or pushing and MUST report `UserEditedMessage`. Source: ADR 0011. Implements: T-WAIT-007. Validates: SCN-AI-*, SCN-STAGE-MAN-014.
- REQ-AI-011: When AI generation does not finish within `aiGenerationTimeoutMillis`, the workflow MUST stop without committing or pushing and MUST report `AiTimeout`. Source: ADR 0012. Implements: T-WAIT-006. Validates: SCN-AI-*, SCN-STAGE-MAN-012.
- REQ-AI-012: When AI generation completes but the resulting message is empty, the workflow MUST stop and MUST report `EmptyMessage`. The stop MUST surface the plugin-owned empty AI message warning per REQ-ERR-003 instead of the standard empty-commit-message platform text. Source: ADR 0014, ADR 0088. Validates: SCN-AI-*, SCN-STAGE-MAN-013.
- REQ-AI-013: When AI generation completes but the message has not changed from the snapshot, the workflow MUST stop and MUST report `UnchangedMessage` unless the unchanged message is a non-empty prefilled snapshot accepted under REQ-AI-008. Unchanged empty snapshots MUST remain unsuccessful. Source: ADR 0014, ADR 0081. Validates: SCN-AI-*.
- REQ-AI-014: When the plugin cannot reliably determine whether AI Assistant generation is still running or has completed, transient unreadable progress-signal reads MUST be tolerated within bounded settling during the existing `aiGenerationTimeoutMillis` window. If the plugin still cannot reliably determine generation state after settling, the workflow MUST stop and MUST report `NoCompletionSignal`. This is distinct from `AiTimeout`, which is reported when the running-state signal remains readable but the timeout window elapses. Source: ADR 0012, ADR 0084. Validates: SCN-AI-*.

- REQ-AI-015: Automatic MUST select an available generator in order of Air, AI Assistant, then Copilot. An explicit selection MUST use only the selected provider. Each generation MUST bind invocation and completion to one provider and MUST stop on cancellation, failure, user edits, or ambiguous completion before automatic commit or push. Source: ADR 0090. Validates: SCN-AI-*, SCN-WORKFLOW-*.
- REQ-AI-016: Plugin-initiated Air commit requests MUST default to a ready configured Codex with GPT-6 Luna and low reasoning effort. If Codex is unavailable before dispatch, use an available configured Air harness. Default Claude to an advertised Haiku model and other harnesses to an identifiable inexpensive model, falling back to their configured model when the tier is unknown. Explicit choices take precedence over defaults. Confine these preferences to commit generation and send the diff to at most one harness per invocation. Source: ADR 0091. Validates: SCN-AI-AUT-037, SCN-AI-AUT-038.

## 6. Commit Section Behavior

- REQ-COM-001: The `Commit` workflow MUST perform every step required by Section 5 and then commit through the active IntelliJ commit workflow. Source: ADR 0010, ADR 0052. Implements: T-COMMIT-006. Validates: SCN-WORKFLOW-*, T-VAL-012 (manual).
- REQ-COM-002: The commit step MUST run the IDE before-commit checks; it MUST NOT bypass commit confirmations, warnings, or errors. Source: ADR 0017. Implements: T-COMMIT-003, T-COMMIT-004. Validates: SCN-WORKFLOW-*, SCN-STAGE-MAN-015.
- REQ-COM-003: When the commit executor is not available for the current workflow state, the workflow MUST stop and MUST report `CommitExecutionUnavailable`. Source: ADR 0016. Validates: SCN-WORKFLOW-*.
- REQ-COM-004: Commit failure paths MUST forward the IDE-provided platform message; the plugin MUST NOT replace them with custom retry loops or custom error text. Source: ADR 0016. Implements: T-ERROR-006. Validates: SCN-WORKFLOW-*.

## 7. Push Section Behavior

- REQ-PUSH-001: The `Push` workflow MUST perform every step required by Section 6 when committable changes exist, and then push the resulting commit. When no committable changes exist but local outgoing commits exist, `Push` MUST push the outgoing commits without performing an AI generation or commit step. Source: ADR 0047, ADR 0052. Implements: T-COMMIT-007. Validates: SCN-WORKFLOW-*, T-VAL-013 (manual).

### 7.1 Safe Immediate Push

- REQ-PUSH-002: Safe immediate push MUST be used, skipping the IDE Push Commits dialog, only when ALL of the following are verified for every affected Git repository: the current branch has a tracked upstream; the target push is unambiguous; the target is the tracked upstream; the target is not a new branch or special ref; the repository state is `NORMAL`; and no unresolved conflicts are present in the affected commit scope. Source: ADR 0047, ADR 0087. Validates: SCN-PUSH-*.
- REQ-PUSH-003: `Push` MUST NOT require local-matches-upstream verification on either the commit-and-push or outgoing-only path, allowing an already-ahead local branch to push. Source: ADR 0047, alpha.9 fix, ADR 0087. Validates: SCN-PUSH-*.
- REQ-PUSH-004: Protected branch settings that prohibit force push MUST NOT by themselves force the IDE Push dialog when the push is a normal non-force push. Source: ADR 0047. Validates: T-BUG-015 (manual).
- REQ-PUSH-005: When a refreshable unknown push-readiness state blocks verification in REQ-PUSH-002 for committable changes, the plugin MUST retry within bounded settling before choosing the fallback path. When any verification still fails after settling, or when a genuinely unsafe state is proven immediately, push MUST fall back to the IDE commit-and-push executor and Push Commits dialog, and the fallback reason MUST be one of: `NoAffectedRepositories`, `MissingAffectedRepository`, `UnsafeRepositoryState`, `UnresolvedConflict`, `MissingTrackedUpstream`, `AmbiguousTarget`, `UnsupportedPushApi`. Source: ADR 0047, ADR 0084, ADR 0087. Validates: SCN-PUSH-*.
- REQ-PUSH-006: Outgoing-only `Push` MUST NOT open the IDE Push Commits dialog when safe immediate push cannot be prepared. When a refreshable unknown push-readiness state blocks preparation, the plugin MUST retry within bounded settling before stopping; genuinely unsafe or unsupported states may stop immediately. Source: ADR 0069, ADR 0084. Validates: SCN-PUSH-*.
- REQ-PUSH-007: A plugin-owned confirmation dialog MUST NOT be added for the safe immediate push path. Source: ADR 0047. Validates: SCN-PUSH-*.
- REQ-PUSH-008: When the push executor is unavailable, the workflow MUST stop and MUST report `PushExecutionUnavailable`. Source: ADR 0016. Validates: SCN-WORKFLOW-*.
- REQ-PUSH-009: The running indicator MUST remain active until safe immediate push observes a successful per-repository completion, cancellation, failed push result, or bounded missing-event timeout; it MUST NOT stop immediately after the push request is dispatched or treat a failed completed push as successful. Source: alpha.8 fix, PLAN-maintainability-stability-audit. Validates: SCN-CONTROL-AUT-014, SCN-PUSH-AUT-016..018.

## 8. Shortcut Takeover

- REQ-SHC-001: The plugin MUST register two shortcut-target actions: a commit shortcut action whose default keystroke mirrors `CheckinProject` (`Ctrl+K` on the default Windows/Linux keymap), and a push shortcut action whose default keystroke mirrors `Vcs.Push` (`Ctrl+Shift+K` on the default Windows/Linux keymap). Source: ADR 0054. Validates: SCN-SHORTCUT-*.
- REQ-SHC-002: When `useVcsShortcutsForAiCommitAll` is enabled by default and the Commit tool window workflow is available, the IDE commit shortcut MUST execute the plugin `Commit` workflow and the IDE push shortcut MUST execute the plugin `Push` workflow. Source: ADR 0054. Validates: SCN-SHORTCUT-*, ADR-0054-1, ADR-0054-2.
- REQ-SHC-003: When `useVcsShortcutsForAiCommitAll` is disabled or no plugin workflow is available, the IDE commit and push shortcuts MUST execute the standard IDE actions (`CheckinProject` and `Vcs.Push`). Source: ADR 0054. Validates: SCN-SHORTCUT-*, ADR-0054-3, ADR-0054-4.
- REQ-SHC-004: An action promoter MUST promote the plugin shortcut actions over the mirrored IDE actions only when shortcut takeover is available. Source: ADR 0054. Validates: SCN-SHORTCUT-*.
- REQ-SHC-005: The `AI` section MUST NOT receive a standard VCS shortcut. Source: ADR 0054. Validates: SCN-SHORTCUT-*.
- REQ-SHC-006: Plugin shortcut actions MUST NOT permanently overwrite the user's keymap; opt-out MUST restore the standard IDE behavior without manual keymap edits. Source: ADR 0054. Validates: SCN-SHORTCUT-*.
- REQ-SHC-007: When a plugin workflow is already running for the project, the IDE commit and push shortcuts MUST be no-ops while takeover is enabled: they MUST NOT start a second plugin workflow and MUST NOT delegate to the standard IDE action. The plugin shortcut action MUST report itself as disabled during this state. Source: PLAN-ai-generation-completion, ADR 0054. Validates: SCN-SHORTCUT-*.
- REQ-SHC-008: Shortcut takeover routing MUST evaluate current action-time project, workflow, VCS, and push context before deciding whether to run the plugin workflow or delegate to the standard IDE action. Stale update-time visibility or enablement MUST NOT be the only basis for that shortcut execution decision. Source: ADR 0054, ADR 0084. Validates: SCN-SHORTCUT-*.

## 9. Settings

Settings are application-scoped and exposed via `Settings | Tools | AI Commit All`.

| Key                                  | Type    | Default | Constraint       | Effect                                                                                 |
|--------------------------------------|---------|---------|------------------|----------------------------------------------------------------------------------------|
| `provider` | Enum | Automatic | Air, AI Assistant, Copilot, or Automatic | Selects the commit-message generator for subsequent workflows. |
| `aiGenerationTimeoutMillis`          | Long    | `30000` | MUST be positive | Maximum wait time for AI generation before the workflow stops with `AiTimeout`.        |
| `completionCheckIntervalMillis`      | Long    | `500`   | MUST be positive | Polling interval for AI completion detection.                                          |
| `clearCommitMessageBeforeGeneration` | Boolean | `true`  | n/a              | When `true`, the commit message control and document are cleared before AI invocation. When `false`, keep the draft as input. Identical output qualifies only with proof that the successful invocation wrote the message (REQ-AI-008). |
| `useVcsShortcutsForAiCommitAll`      | Boolean | `true`  | n/a              | When `true`, the IDE commit and push shortcuts run the plugin workflows.               |

- REQ-SET-001: Both timing values MUST be validated as positive on apply. Non-positive values MUST be rejected or normalized to defaults; the plugin MUST NOT persist non-positive values. Source: ADR 0012, ADR 0068. Validates: SCN-SETTINGS-*.
- REQ-SET-002: Settings MUST persist across IDE restarts. Source: ADR 0054. Validates: SCN-SETTINGS-*.
- REQ-SET-003: A change to `useVcsShortcutsForAiCommitAll` MUST take effect for subsequent shortcut activations without requiring an IDE restart. Source: ADR 0054. Validates: SCN-SHORTCUT-*.
- REQ-SET-004: Default values MUST match the table above. Source: ADR 0012, ADR 0054, ADR 0068, PLAN-ai-generation-completion. Validates: SCN-SETTINGS-*.

## 10. Notifications And Stop Behavior

- REQ-ERR-001: A plugin-owned notification group named `AI Commit All` MUST exist with balloon display behavior and log-by-default behavior. Source: ADR 0014, ADR 0016, plugin descriptor. Validates: plugin descriptor.
- REQ-ERR-002: For workflow stop reasons covered by standard IntelliJ platform messages, the plugin MUST surface the standard platform text rather than custom text. Currently this applies to `EmptySelection` (`error.no.changes.to.commit`). `EmptyMessage` is no longer covered by a standard platform text; it reports the plugin-owned empty AI message warning per REQ-ERR-003. Source: ADR 0016, ADR 0088. Implements: T-ERROR-001, T-ERROR-005. Validates: SCN-WORKFLOW-*.
- REQ-ERR-003: For workflow stop reasons not covered by a standard platform message, the plugin MAY surface a plugin-owned warning notification through the `AI Commit All` group. The plugin-owned notification bodies are the AI timeout text: `The selected provider did not finish generating a commit message before the configured timeout.`, the staging-confirmation failure text reported for `StagingConfirmationFailed`: `Staging could not be confirmed for the selected changes. Refresh the Commit tool window or repeat the action; the staging area state may be stale.`, and the empty AI message text reported for `EmptyMessage`: `The selected provider finished without producing a commit message. Repeat the action; very large changes are a known trigger for AI generation giving up.` When AI Assistant cannot verify the result of a Commit or Push request, the `AssistantRequiresManualCommit` warning MUST direct the user to review the draft and commit manually. Source: ADR 0014, ADR 0088. Implements: T-ERROR-004, T-ERROR-007. Validates: SCN-WORKFLOW-*, SCN-STAGE-AUT-*, SCN-AI-*.
- REQ-ERR-004: Workflow stop reasons `MissingWorkflow`, `UnsupportedVcs`, `UnsupportedWorkflow`, `MissingAiAction`, `AiCompletionFailed`, `UnchangedMessage`, `NoCompletionSignal`, `UserEditedMessage`, `CommitExecutionUnavailable`, `PushExecutionUnavailable`, `VcsFrozen`, and `VcsBackgroundOperationRunning` MUST NOT trigger plugin-owned notifications; their user-visible effect MUST be limited to existing IDE-owned UI or to no notification when the IDE has none for that state. A staging-state confirmation failure stops with `StagingConfirmationFailed` (governed by REQ-ERR-003), so `UnsupportedWorkflow` remains silent and covers only genuinely unsupported workflow types. Source: ADR 0016, ADR 0088. Validates: SCN-WORKFLOW-*.
- REQ-ERR-005: When a stop occurs, the workflow MUST NOT commit, push, or modify the working copy beyond changes already made before the stop. Source: ADR 0011, ADR 0014. Validates: SCN-WORKFLOW-*, SCN-STAGE-MAN-011..018.
- REQ-ERR-006: Refreshable transient states MUST be treated as provisional until their bounded settling budget expires. Bounded settling MUST use existing safe IDE, VCS, and AI Assistant paths, MUST NOT add user-facing prompts or custom confirmations, MUST NOT wait indefinitely, and MUST NOT bypass standard commit, push, or AI Assistant safeguards. If the transient state clears inside the budget, the workflow MUST continue through the existing safe path; if it does not clear, the workflow MUST report the existing final stop reason or fallback reason. Source: ADR 0084. Validates: SCN-WORKFLOW-*, SCN-AI-*, SCN-PUSH-*.

### 10.1 Workflow Stop Reasons

The complete set of workflow stop reasons is fixed. Implementations MUST report
exactly one of these values per stopped run, and MUST NOT add new values without
updating this specification.

| Stop Reason                     | Trigger                                                                        | Finality                                                                       |
|---------------------------------|--------------------------------------------------------------------------------|--------------------------------------------------------------------------------|
| `MissingWorkflow`               | Commit tool window workflow handler or UI was not present.                    | Immediately terminal after current action-time context is checked.             |
| `VcsFrozen`                     | IDE changelist state is frozen at selection time.                             | Final after bounded settling if the changelist state remains frozen.           |
| `VcsBackgroundOperationRunning` | A background VCS operation is in progress.                                     | Final after bounded settling if the background operation remains active.       |
| `EmptySelection`                | After selection collection, no eligible files and no outgoing commits exist.   | Final after bounded selection refresh still finds no eligible files or outgoing commits. |
| `UnsupportedVcs`                | The project's active VCS is not Git.                                           | Immediately terminal.                                                          |
| `UnsupportedWorkflow`           | The active commit workflow type cannot be driven by the plugin.                | Final after bounded activation or synchronization settling when support is uncertain; immediately terminal when the workflow type is definitively unsupported. |
| `StagingConfirmationFailed`     | Git staging-state confirmation failed after the bounded staging-confirmation window. | Final after bounded staging-confirmation settling.                       |
| `MissingAiAction`               | AI Assistant commit-message action could not be located or invoked.            | Final after bounded AI action discovery or invocation retry.                   |
| `AiCompletionFailed`            | AI generation reported a failure condition during completion detection.        | Immediately terminal when AI Assistant reports failure.                        |
| `AiTimeout`                     | AI generation did not complete within `aiGenerationTimeoutMillis`.             | Terminal when the configured timeout elapses.                                  |
| `EmptyMessage`                  | AI generation produced an empty commit message.                                | Immediately terminal after completed AI generation is evaluated.               |
| `UnchangedMessage`              | AI generation produced a message identical to the captured snapshot and the unchanged prefilled-message acceptance path did not apply. | Immediately terminal after completed AI generation is evaluated. |
| `AssistantRequiresManualCommit` | AI Assistant produced no verifiable completion for Commit or Push. | Stop before invoking Git and direct the user to the visible draft. |
| `NoCompletionSignal`            | AI generation running-state could not be determined reliably.                  | Final after bounded progress-signal settling within the AI generation timeout window. |
| `UserEditedMessage`             | The user edited or cleared the message during AI generation.                   | Immediately terminal.                                                          |
| `CommitExecutionUnavailable`    | IDE commit executor is unavailable for the current workflow state.             | Immediately terminal.                                                          |
| `PushExecutionUnavailable`      | IDE push executor is unavailable for the current workflow state.               | Immediately terminal when executor unavailability is proven; final after bounded settling only for refreshable push-readiness uncertainty that stops instead of falling back. |

## 11. IDE Action Registration Compatibility

- REQ-INT-001: The plugin MUST register the three-section control in the Commit tool window primary action group after the IDE commit-and-push executor. Source: plugin descriptor. Validates: SCN-CONTROL-AUT-001.
- REQ-INT-002: The plugin MUST register shortcut actions for the Commit and Push workflows, mirror `CheckinProject` and `Vcs.Push` via `use-shortcut-of`, and bind the default `$default` shortcuts to `control K` and `control shift K`. Source: ADR 0054. Validates: SCN-SHORTCUT-*.
- REQ-INT-003: The plugin MUST evaluate the availability of the standard `Commit and Push...` toolbar action for each project's Commit context. Availability in another project MUST NOT suppress the current project's native action. Source: ADR 0070, ADR 0090. Validates: T-IDEA-011 (manual).

## 12. Compatibility Surface

- REQ-COMPAT-001: Plugin Verifier and release-matrix validation MUST require IntelliJ IDEA, PyCharm, and WebStorm 2026.2. If a required product is unavailable, its dependency-resolution failure MUST remain visible and MUST block release readiness; the lane MUST NOT be skipped or treated as passed. Source: ADR 0008, ADR 0089, PLAN-intellij-2026-2-sdk-upgrade. Validates: T-VAL-002 (automated).
- REQ-COMPAT-002: When a supported IDE compatibility boundary cannot prove the requested inclusion state, the plugin MUST fail closed instead of treating the path as safely included. Source: PLAN-include-all-git-files. Validates: SCN-SELECT-*.
- REQ-COMPAT-003: Background work such as push preparation, outgoing-commit checks, and staging confirmation MUST run off the UI event thread; only commit-UI updates and AI Assistant invocation MUST run on the event dispatch thread. Source: alpha.6/alpha.8 fixes. Validates: SCN-WORKFLOW-*.
- REQ-COMPAT-004: Build, test, packaging, and release validation MUST use JDK 25 and Java and Kotlin target 25 for the IntelliJ Platform 2026.2 baseline. Source: ADR 0089, PLAN-intellij-2026-2-sdk-upgrade. Validates: plugin project configuration and CI contract tests (automated).

## 13. Requirement Traceability

Each behavior ADR, accepted plan, or descriptor contract that owns observable
behavior has at least one requirement here. New behavior MUST extend this
document by adding or updating a `REQ-` row before, or together with, the
behavior change.

### 13.1 ADR Sources

| ADR      | Requirement Refs                                                                                                     |
|----------|----------------------------------------------------------------------------------------------------------------------|
| ADR 0003 | REQ-SEL-001, REQ-SEL-002, REQ-SEL-003                                                                                |
| ADR 0005 | REQ-ID-006                                                                                                           |
| ADR 0008 | REQ-COMPAT-001                                                                                                       |
| ADR 0009 | REQ-ACT-001, REQ-ACT-002, REQ-SEL-006, REQ-UI-006                                                                    |
| ADR 0010 | REQ-COM-001                                                                                                          |
| ADR 0011 | REQ-AI-010, REQ-ERR-005                                                                                              |
| ADR 0012 | REQ-AI-008, REQ-AI-009, REQ-AI-011, REQ-AI-014, REQ-SET-001, REQ-SET-004                                             |
| ADR 0014 | REQ-AI-004, REQ-AI-007, REQ-AI-012, REQ-AI-013, REQ-ERR-001, REQ-ERR-003                                             |
| ADR 0015 | REQ-UI-001                                                                                                           |
| ADR 0016 | REQ-SEL-009, REQ-SEL-010, REQ-SEL-011, REQ-COM-003, REQ-COM-004, REQ-PUSH-008, REQ-ERR-001, REQ-ERR-002, REQ-ERR-004 |
| ADR 0017 | REQ-COM-002                                                                                                          |
| ADR 0018 | REQ-ID-005                                                                                                           |
| ADR 0020 | REQ-ACT-003, REQ-SEL-004, REQ-SEL-005                                                                                |
| ADR 0022 | REQ-ID-001, REQ-ID-005                                                                                               |
| ADR 0047 | REQ-UI-007, REQ-UI-010, REQ-PUSH-001..REQ-PUSH-007                                                                   |
| ADR 0052 | REQ-UI-001..REQ-UI-004, REQ-UI-013, REQ-AI-001, REQ-COM-001, REQ-PUSH-001                                            |
| ADR 0053 | REQ-UI-009, REQ-UI-012, REQ-UI-014, REQ-UI-015, REQ-AI-006                                                           |
| ADR 0054 | REQ-SHC-001..REQ-SHC-007, REQ-SET-002, REQ-SET-003, REQ-SET-004, REQ-INT-002                                         |
| ADR 0068 | REQ-SET-001, REQ-SET-004                                                                                             |
| ADR 0069 | REQ-PUSH-006                                                                                                         |
| ADR 0070 | REQ-ACT-004, REQ-INT-003                                                                                             |
| ADR 0081 | REQ-AI-008, REQ-AI-013                                                                                               |
| ADR 0084 | REQ-ACT-006, REQ-UI-018, REQ-SEL-009..REQ-SEL-011, REQ-AI-004, REQ-AI-014, REQ-PUSH-005, REQ-PUSH-006, REQ-SHC-008, REQ-ERR-006 |
| ADR 0087 | REQ-PUSH-002, REQ-PUSH-003, REQ-PUSH-005                                                                             |
| ADR 0088 | REQ-ACT-006, REQ-AI-012, REQ-ERR-002, REQ-ERR-003, REQ-ERR-004                                                       |
| ADR 0089 | REQ-ID-004, REQ-COMPAT-001, REQ-COMPAT-004                                                                           |
| ADR 0090 | REQ-ID-002, REQ-ID-003, REQ-ACT-004, REQ-AI-003, REQ-AI-015, REQ-INT-003 |
| ADR 0091 | REQ-AI-016 |

### 13.2 Non-ADR Sources

| Source                                      | Requirement Refs                                                |
|---------------------------------------------|-----------------------------------------------------------------|
| PLAN-ai-assistant-message-generation        | REQ-AI-002, REQ-AI-003                                          |
| PLAN-ai-generation-completion               | REQ-UI-011, REQ-AI-005, REQ-SHC-007, REQ-SET-004                |
| PLAN-confirm-staged-before-ai-generation    | REQ-SEL-008                                                     |
| PLAN-fast-path-staging-confirmation         | REQ-SEL-008                                                     |
| PLAN-include-all-git-files                  | REQ-SEL-007, REQ-COMPAT-002                                     |
| PLAN-intellij-2026-2-sdk-upgrade            | REQ-COMPAT-001, REQ-COMPAT-004                                  |
| PLAN-maintainability-stability-audit        | REQ-PUSH-009                                                    |
| PLAN-staging-enabled-commit-ui-reliability  | REQ-SEL-008                                                     |
| PLAN-three-section-ai-commit-push-control   | REQ-UI-005, REQ-UI-008, REQ-UI-017                              |
| PLAN-workflow-stop-feedback-and-push-alignment | REQ-SEL-008                                                  |
| T-BUG-019                                   | REQ-SEL-008                                                     |
| T-BUG-020                                   | REQ-SEL-008                                                     |
| T-UI-003 (archived)                         | REQ-UI-016                                                      |
| alpha.6/alpha.8 fixes                       | REQ-PUSH-009, REQ-COMPAT-003                                    |
| alpha.9 fix                                 | REQ-PUSH-003                                                    |
| plugin descriptor                           | REQ-ACT-005, REQ-ERR-001, REQ-INT-001                           |

## 14. Editing Rules

- Add new requirements with the next free `REQ-<AREA>-NNN` ref in the relevant
  section. Do not reuse retired refs.
- When behavior changes, update the requirement wording in place and add the
  new `Source:` ADR or accepted plan reference rather than removing still-valid
  older sources.
- When a requirement is retired, keep the ref, mark its text with `RETIRED:`,
  and record the retiring ADR or plan.
- Update `Validates:` lines when scenario refs are added in
  [validation/scenario-register.md](validation/scenario-register.md).
- Keep Section 13 in sync when adding requirements or source artifacts.
