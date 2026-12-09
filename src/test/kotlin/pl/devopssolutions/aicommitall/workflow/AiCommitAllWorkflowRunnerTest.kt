/*
 * Copyright 2026 DevOps Solutions Kamil Kiewisz
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package pl.devopssolutions.aicommitall.workflow

import com.intellij.openapi.actionSystem.DataContext
import com.intellij.openapi.vcs.FilePath
import com.intellij.openapi.vcs.VcsDataKeys
import com.intellij.vcs.commit.CommitWorkflowHandler
import com.intellij.vcs.commit.CommitWorkflowUi
import pl.devopssolutions.aicommitall.ai.ActiveCommitMessageUserEditSignal
import pl.devopssolutions.aicommitall.ai.AiGenerationActivityPhase
import pl.devopssolutions.aicommitall.ai.AiGenerationCompletionEvidence
import pl.devopssolutions.aicommitall.ai.AiGenerationCompletionResult
import pl.devopssolutions.aicommitall.ai.GeneratedMessageChangedException
import pl.devopssolutions.aicommitall.ai.GeneratedMessageGuard
import pl.devopssolutions.aicommitall.vcs.GitChangeSelection
import pl.devopssolutions.aicommitall.vcs.GitVcsSupportStatus
import java.awt.event.InputEvent
import java.lang.reflect.Proxy
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

internal class AiCommitAllWorkflowDispatchTest : AiCommitAllWorkflowRunnerFixture() {
    @Test
    fun `changes to workflow or VCS context during preparation stop before sending changes to a provider`() {
        val unsupported = CommitWorkflowSelectionResult.UnsupportedVcs(GitVcsSupportStatus.UnsupportedNoGitVcs)
        val cases = mapOf(
            CommitWorkflowSelectionResult.MissingWorkflow to AiCommitAllWorkflowStopReason.MissingWorkflow,
            unsupported to AiCommitAllWorkflowStopReason.UnsupportedVcs,
        )
        for ((selection, reason) in cases) {
            val dependencies = CapturingWorkflowDependencies(selectionResult = selection)
            val result = runner(dependencies).start(AiCommitAllWorkflowMode.Push, testDataContext()).join()
            assertEquals(AiCommitAllWorkflowResult.Stopped(reason), result)
            assertEquals(listOf("readiness", "prepare", "stop:${reason.name}"), dependencies.events)
        }
    }

    @Test
    fun `a missing native workflow after generation reports a stop and releases the activity`() {
        val dependencies = CapturingWorkflowDependencies(pushResult = CommitWorkflowExecutionResult.MissingWorkflow)
        val result = runner(dependencies).start(AiCommitAllWorkflowMode.Push, testDataContext()).join()

        assertEquals(AiCommitAllWorkflowResult.Stopped(AiCommitAllWorkflowStopReason.MissingWorkflow), result)
        assertEquals(listOf("readiness", "prepare", "ai:Ai", "push", "stop:MissingWorkflow"), dependencies.events)
        assertEquals(1, dependencies.activityFinishCount)
    }

    @Test
    fun `the edit listener stays attached until commit or push reports a late edit`() {
        for (mode in listOf(AiCommitAllWorkflowMode.Commit, AiCommitAllWorkflowMode.Push)) {
            var closed = false
            val edits = object : ActiveCommitMessageUserEditSignal {
                override fun isUserEdited(): Boolean = false

                override fun close() {
                    closed = true
                }
            }
            val guard = GeneratedMessageGuard({ "generated" }, "generated", edits)
            val execution = CompletableFuture<Unit>()
            val dependencies = CapturingWorkflowDependencies(
                aiCompletion = CompletableFuture.completedFuture(
                    AiGenerationCompletionResult.Completed(
                        originalMessage = "",
                        generatedMessage = "generated",
                        evidence = AiGenerationCompletionEvidence.ActionNoLongerRunningAndMessageChanged,
                        guard = guard,
                    ),
                ),
                commitResult = CommitWorkflowExecutionResult.Started(execution),
                pushResult = CommitWorkflowExecutionResult.Started(execution),
            )
            val result = runner(dependencies).start(mode, testDataContext())
            assertSame(guard, dependencies.executionGuard)
            assertFalse(closed)

            val edit = GeneratedMessageChangedException()
            val failure = if (mode == AiCommitAllWorkflowMode.Commit) edit else CompletionException(edit)
            execution.completeExceptionally(failure)

            val reason = AiCommitAllWorkflowStopReason.UserEditedMessage
            assertEquals(AiCommitAllWorkflowResult.Stopped(reason), result.join())
            assertEquals(1, dependencies.events.count { it == "stop:${reason.name}" })
            assertTrue(closed)
        }
    }
}

internal class AiCommitAllWorkflowRunnerTest : AiCommitAllWorkflowRunnerFixture() {
    @Test
    fun `applies commit ui handoff before invoking AI on the same EDT turn`() {
        val dependencies = CapturingWorkflowDependencies(recordCommitUiHandoff = true)

        val result = runner(dependencies)
            .start(AiCommitAllWorkflowMode.Ai, testDataContext())
            .join()

        assertEquals(AiCommitAllWorkflowResult.Started, result)
        assertEquals(
            listOf("readiness", "prepare", "commit-ui-handoff", "ai:Ai"),
            dependencies.events,
        )
    }

    @Test
    fun `fails closed without invoking AI when commit ui handoff cannot expose staged paths`() {
        val dependencies = CapturingWorkflowDependencies(
            commitUiHandoffResult = false,
            recordCommitUiHandoff = true,
        )

        val result = runner(dependencies)
            .start(AiCommitAllWorkflowMode.Ai, testDataContext())
            .join()

        assertEquals(
            AiCommitAllWorkflowResult.Stopped(AiCommitAllWorkflowStopReason.StagingConfirmationFailed),
            result,
        )
        assertEquals(
            listOf(
                "readiness",
                "prepare",
                "commit-ui-handoff",
                "stop:StagingConfirmationFailed",
            ),
            dependencies.events,
        )
    }

    @Test
    fun `ai mode prepares the shared selection before AI generation and does not commit`() {
        val dependencies = CapturingWorkflowDependencies()

        val result = runner(dependencies)
            .start(AiCommitAllWorkflowMode.Ai, testDataContext())
            .join()

        assertEquals(AiCommitAllWorkflowResult.Started, result)
        assertEquals(listOf("readiness", "prepare", "ai:Ai"), dependencies.events)
        assertEquals(0, dependencies.commitCallCount)
        assertEquals(0, dependencies.pushCallCount)
    }

    @Test
    fun `commit mode reuses the shared preparation and commits only after AI generation completes`() {
        val completion = CompletableFuture<AiGenerationCompletionResult>()
        val dependencies = CapturingWorkflowDependencies(aiCompletion = completion)

        val result = runner(dependencies)
            .start(AiCommitAllWorkflowMode.Commit, testDataContext())

        assertFalse(result.isDone)
        assertEquals(listOf("readiness", "prepare", "ai:Ai"), dependencies.events)
        assertEquals(0, dependencies.commitCallCount)

        completion.complete(completedAiGeneration())

        assertEquals(AiCommitAllWorkflowResult.Started, result.join())
        assertEquals(listOf("readiness", "prepare", "ai:Ai", "commit"), dependencies.events)
        assertEquals(
            listOf(AiGenerationActivityPhase.Ai, AiGenerationActivityPhase.Commit),
            dependencies.activityPhases,
        )
        assertEquals(1, dependencies.commitCallCount)
        assertEquals(0, dependencies.pushCallCount)
    }

    @Test
    fun `push mode reuses the shared preparation and pushes only after AI generation completes`() {
        val completion = CompletableFuture<AiGenerationCompletionResult>()
        val dependencies = CapturingWorkflowDependencies(aiCompletion = completion)

        val result = runner(dependencies)
            .start(AiCommitAllWorkflowMode.Push, testDataContext())

        assertFalse(result.isDone)
        assertEquals(listOf("readiness", "prepare", "ai:Ai"), dependencies.events)
        assertEquals(0, dependencies.pushCallCount)

        completion.complete(completedAiGeneration())

        assertEquals(AiCommitAllWorkflowResult.Started, result.join())
        assertEquals(listOf("readiness", "prepare", "ai:Ai", "push"), dependencies.events)
        assertEquals(
            listOf(AiGenerationActivityPhase.Ai, AiGenerationActivityPhase.Commit),
            dependencies.activityPhases,
        )
        assertEquals(0, dependencies.commitCallCount)
        assertEquals(1, dependencies.pushCallCount)
        assertSame(dependencies.selection, dependencies.pushedSelection)
    }

    @Test
    fun `commit and push modes start activity on ai phase while generation is pending`() {
        listOf(AiCommitAllWorkflowMode.Commit, AiCommitAllWorkflowMode.Push).forEach { mode ->
            val completion = CompletableFuture<AiGenerationCompletionResult>()
            val dependencies = CapturingWorkflowDependencies(aiCompletion = completion)

            val result = runner(dependencies)
                .start(mode, testDataContext())

            assertFalse(result.isDone)
            assertEquals(listOf(AiGenerationActivityPhase.Ai), dependencies.activityStarts)
        }
    }

    @Test
    fun `push mode moves activity to push only after commit reports push start`() {
        val completion = CompletableFuture<AiGenerationCompletionResult>()
        val pushCompletion = CompletableFuture<Unit>()
        val dependencies = CapturingWorkflowDependencies(
            aiCompletion = completion,
            pushResult = CommitWorkflowExecutionResult.Started(pushCompletion),
        )

        val result = runner(dependencies)
            .start(AiCommitAllWorkflowMode.Push, testDataContext())

        completion.complete(completedAiGeneration())

        assertFalse(result.isDone)
        assertEquals(
            listOf(AiGenerationActivityPhase.Ai, AiGenerationActivityPhase.Commit),
            dependencies.activityPhases,
        )

        dependencies.onPushStarted?.invoke()

        assertFalse(result.isDone)
        assertEquals(
            listOf(AiGenerationActivityPhase.Ai, AiGenerationActivityPhase.Commit, AiGenerationActivityPhase.Push),
            dependencies.activityPhases,
        )

        pushCompletion.complete(Unit)

        assertEquals(AiCommitAllWorkflowResult.Started, result.join())
        assertEquals(1, dependencies.activityFinishCount)
    }

    @Test
    fun `repeated starts return active workflow until it finishes`() {
        val completion = CompletableFuture<AiGenerationCompletionResult>()
        val dependencies = CapturingWorkflowDependencies(aiCompletion = completion)
        val runner = runner(dependencies)

        val first = runner.start(AiCommitAllWorkflowMode.Commit, testDataContext())
        val second = runner.start(AiCommitAllWorkflowMode.Push, testDataContext())

        assertSame(first, second)
        assertEquals(listOf("readiness", "prepare", "ai:Ai"), dependencies.events)

        completion.complete(completedAiGeneration())

        assertEquals(AiCommitAllWorkflowResult.Started, first.join())
        assertEquals(listOf("readiness", "prepare", "ai:Ai", "commit"), dependencies.events)

        val third = runner.start(AiCommitAllWorkflowMode.Push, testDataContext())

        assertFalse(first === third)
        assertEquals(AiCommitAllWorkflowResult.Started, third.join())
        assertEquals(
            listOf("readiness", "prepare", "ai:Ai", "commit", "readiness", "prepare", "ai:Ai", "push"),
            dependencies.events,
        )
    }

    @Test
    fun `Assistant draft requires one manual commit notice only for Commit and Push`() {
        for (mode in AiCommitAllWorkflowMode.entries) {
            val dependencies = CapturingWorkflowDependencies(
                aiGenerationResult = AiCommitAllAiGenerationResult.AwaitingCompletion(
                    CompletableFuture.completedFuture(AiGenerationCompletionResult.NoCompletionSignal("draft")),
                    manualCommitRequired = true,
                ),
            )
            val result = runner(dependencies).start(mode, testDataContext()).join()
            val manualCommit = AiCommitAllWorkflowStopReason.AssistantRequiresManualCommit
            val expected = if (mode == AiCommitAllWorkflowMode.Ai) {
                AiCommitAllWorkflowResult.Started
            } else {
                AiCommitAllWorkflowResult.Stopped(manualCommit)
            }
            assertEquals(expected, result)
            assertEquals(0, dependencies.commitCallCount)
            assertEquals(
                if (mode == AiCommitAllWorkflowMode.Ai) 0 else 1,
                dependencies.events.count {
                    it == "stop:${manualCommit.name}"
                },
            )
        }
    }

    @Test
    fun `workflow maps unusable AI completion results to stop reasons without execution`() {
        val cases = listOf(
            AiGenerationCompletionResult.Timeout(Duration.ofSeconds(5), "draft") to
                AiCommitAllWorkflowStopReason.AiTimeout,
            AiGenerationCompletionResult.EmptyMessage to
                AiCommitAllWorkflowStopReason.EmptyMessage,
            AiGenerationCompletionResult.UnchangedMessage("same message") to
                AiCommitAllWorkflowStopReason.UnchangedMessage,
            AiGenerationCompletionResult.NoCompletionSignal("generated message") to
                AiCommitAllWorkflowStopReason.NoCompletionSignal,
            AiGenerationCompletionResult.UserEditedMessage("user message") to
                AiCommitAllWorkflowStopReason.UserEditedMessage,
        )

        cases.forEach { (completionResult, expectedReason) ->
            val dependencies = CapturingWorkflowDependencies(
                aiCompletion = CompletableFuture.completedFuture(completionResult),
            )

            val result = runner(dependencies)
                .start(AiCommitAllWorkflowMode.Commit, testDataContext())
                .join()

            assertEquals(AiCommitAllWorkflowResult.Stopped(expectedReason), result)
            assertEquals(
                listOf("readiness", "prepare", "ai:Ai", "stop:${expectedReason.name}"),
                dependencies.events,
            )
            assertEquals(0, dependencies.commitCallCount)
            assertEquals(0, dependencies.pushCallCount)
        }
    }

    @Test
    fun `push mode stops without pushing when AI completion future fails`() {
        val completion = CompletableFuture<AiGenerationCompletionResult>()
        completion.completeExceptionally(IllegalStateException("AI completion failed"))
        val dependencies = CapturingWorkflowDependencies(
            aiCompletion = completion,
            aiCompletions = listOf(
                completion,
                CompletableFuture.completedFuture(completedAiGeneration()),
            ),
        )
        val runner = runner(dependencies)

        val result = runner
            .start(AiCommitAllWorkflowMode.Push, testDataContext())
            .join()

        assertEquals(
            AiCommitAllWorkflowResult.Stopped(AiCommitAllWorkflowStopReason.AiCompletionFailed),
            result,
        )
        assertEquals(listOf("readiness", "prepare", "ai:Ai", "stop:AiCompletionFailed"), dependencies.events)
        assertEquals(0, dependencies.commitCallCount)
        assertEquals(0, dependencies.pushCallCount)
        assertEquals(1, dependencies.activityFinishCount)

        val restart = runner.start(AiCommitAllWorkflowMode.Ai, testDataContext())

        assertEquals(AiCommitAllWorkflowResult.Started, restart.join())
        assertEquals(2, dependencies.activityFinishCount)
    }

    @Test
    fun `workflow stops before execution when AI generation cannot start`() {
        val dependencies = CapturingWorkflowDependencies(
            aiGenerationResult = AiCommitAllAiGenerationResult.Stopped(AiCommitAllWorkflowStopReason.MissingAiAction),
        )

        val result = runner(dependencies)
            .start(AiCommitAllWorkflowMode.Push, testDataContext())
            .join()

        assertEquals(
            AiCommitAllWorkflowResult.Stopped(AiCommitAllWorkflowStopReason.MissingAiAction),
            result,
        )
        assertEquals(listOf("readiness", "prepare", "ai:Ai", "stop:MissingAiAction"), dependencies.events)
        assertEquals(0, dependencies.commitCallCount)
        assertEquals(0, dependencies.pushCallCount)
    }

    @Test
    fun `selection failure stops before AI generation or commit execution`() {
        val dependencies = CapturingWorkflowDependencies(
            selectionResult = CommitWorkflowSelectionResult.EmptySelection,
        )

        val result = runner(dependencies)
            .start(AiCommitAllWorkflowMode.Push, testDataContext())
            .join()

        assertEquals(
            AiCommitAllWorkflowResult.Stopped(AiCommitAllWorkflowStopReason.EmptySelection),
            result,
        )
        assertEquals(
            listOf("readiness", "prepare", "prepare", "prepare", "stop:EmptySelection"),
            dependencies.events,
        )
        assertEquals(0, dependencies.commitCallCount)
        assertEquals(0, dependencies.pushCallCount)
    }

    @Test
    fun `staging confirmation failure stops with staging confirmation failed reason`() {
        val dependencies = CapturingWorkflowDependencies(
            selectionResult = CommitWorkflowSelectionResult.StagingConfirmationFailed,
        )

        val result = runner(dependencies)
            .start(AiCommitAllWorkflowMode.Commit, testDataContext())
            .join()

        assertEquals(
            AiCommitAllWorkflowResult.Stopped(AiCommitAllWorkflowStopReason.StagingConfirmationFailed),
            result,
        )
        assertEquals(
            listOf("readiness", "prepare", "stop:StagingConfirmationFailed"),
            dependencies.events,
        )
        assertEquals(0, dependencies.commitCallCount)
        assertEquals(0, dependencies.pushCallCount)
    }

    @Test
    fun `unsupported workflow selection still stops with unsupported workflow reason`() {
        val dependencies = CapturingWorkflowDependencies(
            selectionResult = CommitWorkflowSelectionResult.UnsupportedWorkflow(
                "The active commit workflow does not expose compatible inclusion-state methods.",
            ),
        )

        val result = runner(dependencies)
            .start(AiCommitAllWorkflowMode.Commit, testDataContext())
            .join()

        assertEquals(
            AiCommitAllWorkflowResult.Stopped(AiCommitAllWorkflowStopReason.UnsupportedWorkflow),
            result,
        )
        assertEquals(
            listOf("readiness", "prepare", "stop:UnsupportedWorkflow"),
            dependencies.events,
        )
        assertEquals(0, dependencies.commitCallCount)
        assertEquals(0, dependencies.pushCallCount)
    }

    @Test
    fun `empty selection is retried before AI generation starts`() {
        val selection = GitChangeSelection(
            trackedChanges = emptyList(),
            unversionedFiles = listOf(testProxy<FilePath>()),
        )
        val dependencies = CapturingWorkflowDependencies(
            selection = selection,
            selectionResults = listOf(
                CommitWorkflowSelectionResult.EmptySelection,
                CommitWorkflowSelectionResult.Prepared(selection),
            ),
        )

        val result = runner(dependencies)
            .start(AiCommitAllWorkflowMode.Commit, testDataContext())
            .join()

        assertEquals(AiCommitAllWorkflowResult.Started, result)
        assertEquals(listOf("readiness", "prepare", "prepare", "ai:Ai", "commit"), dependencies.events)
        assertEquals(1, dependencies.commitCallCount)
        assertEquals(0, dependencies.pushCallCount)
    }

    @Test
    fun `push mode executes push only when there are outgoing commits and no committable selection`() {
        val dependencies = CapturingWorkflowDependencies(
            selectionResult = CommitWorkflowSelectionResult.EmptySelection,
            hasOutgoingCommitsToPush = true,
        )

        val result = runner(dependencies)
            .start(AiCommitAllWorkflowMode.Push, testDataContext())
            .join()

        assertEquals(AiCommitAllWorkflowResult.Started, result)
        assertEquals(listOf("readiness", "prepare", "prepare", "prepare", "pushOnly"), dependencies.events)
        assertEquals(
            listOf(AiGenerationActivityPhase.Ai, AiGenerationActivityPhase.Push),
            dependencies.activityPhases,
        )
        assertEquals(0, dependencies.commitCallCount)
        assertEquals(0, dependencies.pushCallCount)
        assertEquals(1, dependencies.pushOnlyCallCount)
    }

    @Test
    fun `missing workflow stops before readiness check`() {
        val dependencies = CapturingWorkflowDependencies()

        val result = runner(dependencies)
            .start(AiCommitAllWorkflowMode.Commit, DataContext.EMPTY_CONTEXT)
            .join()

        assertEquals(
            AiCommitAllWorkflowResult.Stopped(AiCommitAllWorkflowStopReason.MissingWorkflow),
            result,
        )
        assertEquals(listOf("stop:MissingWorkflow"), dependencies.events)
        assertEquals(0, dependencies.commitCallCount)
        assertEquals(0, dependencies.pushCallCount)
    }

    @Test
    fun `frozen vcs state stops before selection preparation`() {
        val dependencies = CapturingWorkflowDependencies(
            readinessResult = VcsOperationReadinessResult.Frozen,
        )

        val result = runner(dependencies)
            .start(AiCommitAllWorkflowMode.Commit, testDataContext())
            .join()

        assertEquals(
            AiCommitAllWorkflowResult.Stopped(AiCommitAllWorkflowStopReason.VcsFrozen),
            result,
        )
        assertEquals(listOf("readiness", "stop:VcsFrozen"), dependencies.events)
        assertEquals(0, dependencies.commitCallCount)
        assertEquals(0, dependencies.pushCallCount)
    }

    @Test
    fun `background vcs operation stops before selection preparation`() {
        val dependencies = CapturingWorkflowDependencies(
            readinessResult = VcsOperationReadinessResult.BackgroundOperationRunning,
        )

        val result = runner(dependencies)
            .start(AiCommitAllWorkflowMode.Push, testDataContext())
            .join()

        assertEquals(
            AiCommitAllWorkflowResult.Stopped(AiCommitAllWorkflowStopReason.VcsBackgroundOperationRunning),
            result,
        )
        assertEquals(listOf("readiness", "stop:VcsBackgroundOperationRunning"), dependencies.events)
        assertEquals(0, dependencies.commitCallCount)
        assertEquals(0, dependencies.pushCallCount)
    }

    @Test
    fun `commit mode stops when commit execution is unavailable after AI completion`() {
        val dependencies = CapturingWorkflowDependencies(
            commitResult = CommitWorkflowExecutionResult.UnsupportedExecutor,
        )

        val result = runner(dependencies)
            .start(AiCommitAllWorkflowMode.Commit, testDataContext())
            .join()

        assertEquals(
            AiCommitAllWorkflowResult.Stopped(AiCommitAllWorkflowStopReason.CommitExecutionUnavailable),
            result,
        )
        assertEquals(
            listOf("readiness", "prepare", "ai:Ai", "commit", "stop:CommitExecutionUnavailable"),
            dependencies.events,
        )
        assertEquals(1, dependencies.commitCallCount)
        assertEquals(0, dependencies.pushCallCount)
    }

    @Test
    fun `push mode stops when push execution is unavailable after AI completion`() {
        val dependencies = CapturingWorkflowDependencies(
            pushResult = CommitWorkflowExecutionResult.DisabledExecutor,
        )

        val result = runner(dependencies)
            .start(AiCommitAllWorkflowMode.Push, testDataContext())
            .join()

        assertEquals(
            AiCommitAllWorkflowResult.Stopped(AiCommitAllWorkflowStopReason.PushExecutionUnavailable),
            result,
        )
        assertEquals(
            listOf("readiness", "prepare", "ai:Ai", "push", "stop:PushExecutionUnavailable"),
            dependencies.events,
        )
        assertEquals(0, dependencies.commitCallCount)
        assertEquals(1, dependencies.pushCallCount)
    }

    @Test
    fun `workflow preparation is scheduled off the caller thread before AI generation returns to EDT`() {
        val dependencies = CapturingWorkflowDependencies()
        val scheduler = CapturingWorkflowScheduler()

        val result = AiCommitAllWorkflowRunner(dependencies, scheduler)
            .start(AiCommitAllWorkflowMode.Ai, testDataContext())

        assertFalse(result.isDone)
        assertEquals(emptyList(), dependencies.events)
        assertEquals(1, scheduler.backgroundActionCount)
        assertEquals(0, scheduler.edtActionCount)

        scheduler.runNextBackground()

        assertFalse(result.isDone)
        assertEquals(listOf("readiness", "prepare"), dependencies.events)
        assertEquals(0, scheduler.backgroundActionCount)
        assertEquals(1, scheduler.edtActionCount)

        scheduler.runNextEdt()

        assertEquals(AiCommitAllWorkflowResult.Started, result.join())
        assertEquals(listOf("readiness", "prepare", "ai:Ai"), dependencies.events)
    }

    @Test
    fun `workflow activity starts before background preparation and finishes after completion`() {
        val dependencies = CapturingWorkflowDependencies()
        val scheduler = CapturingWorkflowScheduler()

        val result = AiCommitAllWorkflowRunner(dependencies, scheduler)
            .start(AiCommitAllWorkflowMode.Commit, testDataContext())

        assertFalse(result.isDone)
        assertEquals(listOf(AiGenerationActivityPhase.Ai), dependencies.activityStarts)
        assertEquals(0, dependencies.activityFinishCount)

        scheduler.runNextBackground()

        assertFalse(result.isDone)
        assertEquals(0, dependencies.activityFinishCount)

        scheduler.runNextEdt()

        assertEquals(AiCommitAllWorkflowResult.Started, result.join())
        assertEquals(1, dependencies.activityFinishCount)
    }

    @Test
    fun `push only execution is scheduled off edt after background preparation`() {
        val dependencies = CapturingWorkflowDependencies(
            selectionResult = CommitWorkflowSelectionResult.EmptySelection,
            hasOutgoingCommitsToPush = true,
        )
        val scheduler = CapturingWorkflowScheduler()

        val result = AiCommitAllWorkflowRunner(dependencies, scheduler)
            .start(AiCommitAllWorkflowMode.Push, testDataContext())

        assertFalse(result.isDone)
        assertEquals(emptyList(), dependencies.events)
        assertEquals(1, scheduler.backgroundActionCount)
        assertEquals(0, scheduler.edtActionCount)

        scheduler.runNextBackground()

        assertFalse(result.isDone)
        assertEquals(listOf("readiness", "prepare", "prepare", "prepare"), dependencies.events)
        assertEquals(0, dependencies.pushOnlyCallCount)
        assertEquals(1, scheduler.backgroundActionCount)
        assertEquals(0, scheduler.edtActionCount)

        scheduler.runNextBackground()

        assertEquals(AiCommitAllWorkflowResult.Started, result.join())
        assertEquals(listOf("readiness", "prepare", "prepare", "prepare", "pushOnly"), dependencies.events)
        assertEquals(
            listOf(AiGenerationActivityPhase.Ai, AiGenerationActivityPhase.Push),
            dependencies.activityPhases,
        )
        assertEquals(1, dependencies.pushOnlyCallCount)
    }

    @Test
    fun `workflow activity closes and active workflow resets when preparation fails exceptionally`() {
        val failure = IllegalStateException("preparation failed")
        val dependencies = CapturingWorkflowDependencies(
            prepareFailures = listOf(failure),
        )

        assertExceptionalWorkflowClosesAndCanRestart(
            dependencies = dependencies,
            mode = AiCommitAllWorkflowMode.Commit,
            expectedFailure = failure,
        )
    }

    @Test
    fun `workflow activity closes and active workflow resets when AI invocation fails exceptionally`() {
        val failure = IllegalStateException("AI invocation failed")
        val dependencies = CapturingWorkflowDependencies(
            aiGenerationFailures = listOf(failure),
        )

        assertExceptionalWorkflowClosesAndCanRestart(
            dependencies = dependencies,
            mode = AiCommitAllWorkflowMode.Commit,
            expectedFailure = failure,
        )
    }

    @Test
    fun `workflow activity closes and active workflow resets when commit completion fails exceptionally`() {
        val failure = IllegalStateException("commit completion failed")
        val dependencies = CapturingWorkflowDependencies(
            commitResults = listOf(
                CommitWorkflowExecutionResult.Started(failedUnitFuture(failure)),
                CommitWorkflowExecutionResult.Started(),
            ),
        )

        assertExceptionalWorkflowClosesAndCanRestart(
            dependencies = dependencies,
            mode = AiCommitAllWorkflowMode.Commit,
            expectedFailure = failure,
        )
    }

    @Test
    fun `workflow activity closes and active workflow resets when commit and push completion fails exceptionally`() {
        val failure = IllegalStateException("push completion failed")
        val dependencies = CapturingWorkflowDependencies(
            pushResults = listOf(
                CommitWorkflowExecutionResult.Started(failedUnitFuture(failure)),
                CommitWorkflowExecutionResult.Started(),
            ),
        )

        assertExceptionalWorkflowClosesAndCanRestart(
            dependencies = dependencies,
            mode = AiCommitAllWorkflowMode.Push,
            expectedFailure = failure,
        )
    }

    @Test
    fun `push only unavailable result stops and closes workflow activity`() {
        val dependencies = CapturingWorkflowDependencies(
            selectionResult = CommitWorkflowSelectionResult.EmptySelection,
            hasOutgoingCommitsToPush = true,
            pushOnlyResult = CommitWorkflowExecutionResult.UnsupportedExecutor,
        )
        val runner = runner(dependencies)

        val first = runner.start(AiCommitAllWorkflowMode.Push, testDataContext())

        assertEquals(
            AiCommitAllWorkflowResult.Stopped(AiCommitAllWorkflowStopReason.PushExecutionUnavailable),
            first.join(),
        )
        assertEquals(1, dependencies.activityFinishCount)

        val second = runner.start(AiCommitAllWorkflowMode.Push, testDataContext())

        assertFalse(first === second)
        assertEquals(
            AiCommitAllWorkflowResult.Stopped(AiCommitAllWorkflowStopReason.PushExecutionUnavailable),
            second.join(),
        )
        assertEquals(2, dependencies.activityFinishCount)
        assertEquals(2, dependencies.pushOnlyCallCount)
    }

    @Test
    fun `workflow activity closes and active workflow resets when push only completion fails exceptionally`() {
        val failure = IllegalStateException("push-only completion failed")
        val dependencies = CapturingWorkflowDependencies(
            selectionResult = CommitWorkflowSelectionResult.EmptySelection,
            hasOutgoingCommitsToPush = true,
            pushOnlyResults = listOf(
                CommitWorkflowExecutionResult.Started(failedUnitFuture(failure)),
                CommitWorkflowExecutionResult.Started(),
            ),
        )

        assertExceptionalWorkflowClosesAndCanRestart(
            dependencies = dependencies,
            mode = AiCommitAllWorkflowMode.Push,
            expectedFailure = failure,
            restartMode = AiCommitAllWorkflowMode.Push,
        )
    }
}

internal abstract class AiCommitAllWorkflowRunnerFixture {
    protected class CapturingWorkflowDependencies(
        val selection: GitChangeSelection = GitChangeSelection(emptyList()),
        private val aiCompletion: CompletableFuture<AiGenerationCompletionResult> =
            CompletableFuture.completedFuture(completedAiGeneration()),
        aiCompletions: List<CompletableFuture<AiGenerationCompletionResult>> = listOf(aiCompletion),
        private val selectionResult: CommitWorkflowSelectionResult =
            CommitWorkflowSelectionResult.Prepared(selection),
        selectionResults: List<CommitWorkflowSelectionResult> = listOf(selectionResult),
        private val aiGenerationResult: AiCommitAllAiGenerationResult? = null,
        private val readinessResult: VcsOperationReadinessResult = VcsOperationReadinessResult.Ready,
        private val commitResult: CommitWorkflowExecutionResult = CommitWorkflowExecutionResult.Started(),
        private val pushResult: CommitWorkflowExecutionResult = CommitWorkflowExecutionResult.Started(),
        private val pushOnlyResult: CommitWorkflowExecutionResult = CommitWorkflowExecutionResult.Started(),
        commitResults: List<CommitWorkflowExecutionResult> = listOf(commitResult),
        pushResults: List<CommitWorkflowExecutionResult> = listOf(pushResult),
        pushOnlyResults: List<CommitWorkflowExecutionResult> = listOf(pushOnlyResult),
        private val hasOutgoingCommitsToPush: Boolean = false,
        private val commitUiHandoffResult: Boolean = true,
        private val recordCommitUiHandoff: Boolean = false,
        prepareFailures: List<RuntimeException> = emptyList(),
        aiGenerationFailures: List<RuntimeException> = emptyList(),
    ) : AiCommitAllWorkflowDependencies {
        private val selectionResultQueue = ArrayDeque(selectionResults)
        private var lastSelectionResult = selectionResult
        private val aiCompletionQueue = ArrayDeque(aiCompletions)
        private var lastAiCompletion = aiCompletion
        private val commitResultQueue = ArrayDeque(commitResults)
        private var lastCommitResult = commitResult
        private val pushResultQueue = ArrayDeque(pushResults)
        private var lastPushResult = pushResult
        private val pushOnlyResultQueue = ArrayDeque(pushOnlyResults)
        private var lastPushOnlyResult = pushOnlyResult
        private val prepareFailureQueue = ArrayDeque(prepareFailures)
        private val aiGenerationFailureQueue = ArrayDeque(aiGenerationFailures)
        val events = mutableListOf<String>()
        var commitCallCount = 0
        var pushCallCount = 0
        var pushOnlyCallCount = 0
        var executionGuard: GeneratedMessageGuard? = null
        var pushedSelection: GitChangeSelection? = null
        val activityStarts = mutableListOf<AiGenerationActivityPhase>()
        val activityPhases = mutableListOf<AiGenerationActivityPhase>()
        var activityFinishCount = 0
        var onPushStarted: (() -> Unit)? = null

        override fun startActivity(phase: AiGenerationActivityPhase): AiCommitAllWorkflowActivity {
            activityStarts += phase
            activityPhases += phase
            return object : AiCommitAllWorkflowActivity {
                override fun moveTo(phase: AiGenerationActivityPhase) {
                    activityPhases += phase
                }

                override fun close() {
                    activityFinishCount += 1
                }
            }
        }

        override fun checkReadiness(): VcsOperationReadinessResult {
            events += "readiness"
            return readinessResult
        }

        override fun prepareAllFilesSelection(
            workflowHandler: CommitWorkflowHandler,
            workflowUi: CommitWorkflowUi,
        ): CommitWorkflowSelectionResult {
            events += "prepare"
            prepareFailureQueue.removeFirstOrNull()?.let { failure -> throw failure }
            if (selectionResultQueue.isNotEmpty()) {
                lastSelectionResult = selectionResultQueue.removeFirst()
            }
            return lastSelectionResult
        }

        override fun prepareCommitUiForAi(
            workflowHandler: CommitWorkflowHandler,
            workflowUi: CommitWorkflowUi,
        ): Boolean {
            if (recordCommitUiHandoff) {
                events += "commit-ui-handoff"
            }
            return commitUiHandoffResult
        }

        override fun runAiGeneration(
            phase: AiGenerationActivityPhase,
            workflowHandler: CommitWorkflowHandler,
            workflowUi: CommitWorkflowUi,
            parentDataContext: DataContext,
            inputEvent: InputEvent?,
        ): AiCommitAllAiGenerationResult {
            events += "ai:${phase.name}"
            aiGenerationFailureQueue.removeFirstOrNull()?.let { failure -> throw failure }
            if (aiCompletionQueue.isNotEmpty()) {
                lastAiCompletion = aiCompletionQueue.removeFirst()
            }
            return aiGenerationResult ?: AiCommitAllAiGenerationResult.AwaitingCompletion(lastAiCompletion)
        }

        override fun executeCommit(
            workflowHandler: CommitWorkflowHandler,
            guard: GeneratedMessageGuard?,
        ): CommitWorkflowExecutionResult {
            events += "commit"
            executionGuard = guard
            commitCallCount++
            if (commitResultQueue.isNotEmpty()) {
                lastCommitResult = commitResultQueue.removeFirst()
            }
            return lastCommitResult
        }

        override fun executeCommitAndPush(
            workflowHandler: CommitWorkflowHandler,
            selection: GitChangeSelection,
            guard: GeneratedMessageGuard?,
            onPushStarted: () -> Unit,
        ): CommitWorkflowExecutionResult {
            events += "push"
            executionGuard = guard
            pushCallCount++
            pushedSelection = selection
            this.onPushStarted = onPushStarted
            if (pushResultQueue.isNotEmpty()) {
                lastPushResult = pushResultQueue.removeFirst()
            }
            return lastPushResult
        }

        override fun hasOutgoingCommitsToPush(): Boolean = hasOutgoingCommitsToPush

        override fun executePushOnly(
            dataContext: DataContext,
            inputEvent: InputEvent?,
        ): CommitWorkflowExecutionResult {
            events += "pushOnly"
            pushOnlyCallCount++
            if (pushOnlyResultQueue.isNotEmpty()) {
                lastPushOnlyResult = pushOnlyResultQueue.removeFirst()
            }
            return lastPushOnlyResult
        }

        override fun reportStop(reason: AiCommitAllWorkflowStopReason) {
            events += "stop:${reason.name}"
        }
    }

    protected companion object {
        fun runner(dependencies: CapturingWorkflowDependencies): AiCommitAllWorkflowRunner {
            val scheduler = ImmediateWorkflowScheduler
            return AiCommitAllWorkflowRunner(dependencies, scheduler)
        }

        fun assertExceptionalWorkflowClosesAndCanRestart(
            dependencies: CapturingWorkflowDependencies,
            mode: AiCommitAllWorkflowMode,
            expectedFailure: RuntimeException,
            restartMode: AiCommitAllWorkflowMode = mode,
        ) {
            // Exercise the same future and exception handoff that the IDE uses.
            val runner = AiCommitAllWorkflowRunner(dependencies)

            val first = runner.start(mode, testDataContext())
            val thrown = assertFailsWith<CompletionException> {
                first.join()
            }

            assertSame(expectedFailure, thrown.cause)
            assertEquals(1, dependencies.activityFinishCount)

            val second = runner.start(restartMode, testDataContext())

            assertFalse(first === second)
            assertEquals(AiCommitAllWorkflowResult.Started, second.join())
            assertEquals(2, dependencies.activityFinishCount)
            assertTrue(dependencies.activityStarts.size >= 2)
        }

        fun failedUnitFuture(failure: RuntimeException): CompletableFuture<Unit> {
            val future = CompletableFuture<Unit>()
            future.completeExceptionally(failure)
            return future
        }

        fun completedAiGeneration(): AiGenerationCompletionResult = AiGenerationCompletionResult.Completed(
            originalMessage = "",
            generatedMessage = "Generated commit message",
            evidence = AiGenerationCompletionEvidence.ActionNoLongerRunningAndMessageChanged,
        )

        fun testDataContext(
            workflowHandler: CommitWorkflowHandler = testProxy(),
            workflowUi: CommitWorkflowUi = testProxy(),
        ): DataContext {
            val data = mapOf(
                VcsDataKeys.COMMIT_WORKFLOW_HANDLER.name to workflowHandler,
                VcsDataKeys.COMMIT_WORKFLOW_UI.name to workflowUi,
            )
            return DataContext { dataId -> data[dataId] }
        }

        inline fun <reified T : Any> testProxy(): T = Proxy.newProxyInstance(
            T::class.java.classLoader,
            arrayOf(T::class.java),
        ) { proxy, method, args ->
            when (method.name) {
                "toString" -> "Test ${T::class.java.simpleName}"
                "hashCode" -> System.identityHashCode(proxy)
                "equals" -> proxy === args?.firstOrNull()
                else -> method.defaultReturnValue()
            }
        } as T

        private fun java.lang.reflect.Method.defaultReturnValue(): Any? = when (returnType) {
            java.lang.Boolean.TYPE -> false
            java.lang.Integer.TYPE -> 0
            java.lang.Long.TYPE -> 0L
            java.lang.Float.TYPE -> 0f
            java.lang.Double.TYPE -> 0.0
            java.lang.Void.TYPE -> null
            else -> null
        }

        private fun <T> completedFrom(action: () -> T): CompletableFuture<T> {
            val future = CompletableFuture<T>()
            future.completeFrom(action)
            return future
        }

        private fun <T> CompletableFuture<T>.completeFrom(action: () -> T) {
            try {
                complete(action())
            } catch (throwable: Throwable) {
                completeExceptionally(throwable)
            }
        }
    }

    private object ImmediateWorkflowScheduler : AiCommitAllWorkflowScheduler {
        override fun <T> supplyBackground(action: () -> T): CompletableFuture<T> = completedFrom(action)

        override fun <T> supplyEdt(action: () -> T): CompletableFuture<T> = completedFrom(action)
    }

    protected class CapturingWorkflowScheduler : AiCommitAllWorkflowScheduler {
        private val backgroundActions = ArrayDeque<() -> Unit>()
        private val edtActions = ArrayDeque<() -> Unit>()

        val backgroundActionCount: Int
            get() = backgroundActions.size

        val edtActionCount: Int
            get() = edtActions.size

        override fun <T> supplyBackground(action: () -> T): CompletableFuture<T> = queued(backgroundActions, action)

        override fun <T> supplyEdt(action: () -> T): CompletableFuture<T> = queued(edtActions, action)

        fun runNextBackground() {
            backgroundActions.removeFirst()()
        }

        fun runNextEdt() {
            edtActions.removeFirst()()
        }

        private fun <T> queued(
            actions: ArrayDeque<() -> Unit>,
            action: () -> T,
        ): CompletableFuture<T> {
            val future = CompletableFuture<T>()
            actions += {
                future.completeFrom(action)
            }
            return future
        }
    }
}
