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
package pl.devopssolutions.aicommitall.ai

import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.Project
import com.intellij.vcs.commit.CommitWorkflowUi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import pl.devopssolutions.aicommitall.settings.CommitMessageProvider

/** Capture the native request created by this dispatch while still on the action's EDT turn. */
internal object ProviderGenerationRun {
    private val logger = Logger.getInstance(ProviderGenerationRun::class.java)
    private val unavailable = AiGenerationRunningSignal { AiGenerationRunningState.Unavailable }

    internal class Prepared(
        val afterDispatch: () -> AiGenerationRunningSignal,
        val ownsRequest: () -> Boolean,
    )

    fun prepare(
        reference: AiCommitMessageActionReference,
        event: AnActionEvent,
        owner: CommitWorkflowUi,
    ): Prepared? {
        val project = event.project ?: return null
        return try {
            when (reference.actionId) {
                CommitMessageProvider.Air.actionId -> airRun(reference.action, project, owner)

                CommitMessageProvider.Copilot.actionId -> {
                    val jobs = reference.action.field("cancelTokens") as? Map<*, *>
                    jobs?.let { captureIdleJob { jobs[project] as? Job } }
                }

                else -> assistantRun(reference.action)
            }
        } catch (failure: ReflectiveOperationException) {
            logger.info("Cannot bind ${reference.actionId} generation", failure)
            null
        }
    }

    private fun airRun(action: AnAction, project: Project, owner: CommitWorkflowUi): Prepared? {
        val serviceType = action.javaClass.classLoader.loadClass(
            "com.intellij.air.vcs.commit.AgentCommitMessageGenerationService",
        )
        val state = project.getService(serviceType)?.field("generationState")
        val activeJobs = state?.field("activeJobs") as? StateFlow<*> ?: return null
        return captureIdleJob {
            val run = (activeJobs.value as Map<*, *>)[owner]
            run?.javaClass?.getMethod("getJob")?.invoke(run) as? Job
        }
    }

    private fun assistantRun(action: AnAction): Prepared? {
        val progress = ReflectiveActionProgressRunningSignal(action)
        if (progress.state() == AiGenerationRunningState.Running) return null
        // Both normal and handled-error exits can leave streamed text and a stopped indicator.
        val signal = AiGenerationRunningSignal {
            when (progress.state()) {
                AiGenerationRunningState.Running -> AiGenerationRunningState.Running
                else -> AiGenerationRunningState.Unavailable
            }
        }
        return Prepared(afterDispatch = { signal }, ownsRequest = { true })
    }

    private fun Any.field(name: String): Any? = javaClass.getDeclaredField(name).let { field ->
        if (field.trySetAccessible()) field.get(this) else null
    }

    internal fun captureIdleJob(current: () -> Job?): Prepared? {
        if (current() != null) return null
        var bound: Job? = null
        var dispatchReturned = false
        return Prepared(afterDispatch = {
            dispatchReturned = true
            val active = current()
            val job = if (bound != null && active != null && active !== bound) null else bound ?: active
            bound = job
            if (job == null) {
                logger.info("AI Commit All diagnostic: native action returned without a generation job")
                unavailable
            } else {
                completionSignal(job, current)
            }
        }, ownsRequest = {
            val active = current()
            // Native coroutines may write inline after registration but before actionPerformed returns.
            if (!dispatchReturned && bound == null) bound = active
            active != null && active === bound
        })
    }

    private fun completionSignal(job: Job, current: () -> Job?) = AiGenerationRunningSignal {
        when {
            job.isCancelled -> AiGenerationRunningState.Unavailable
            !job.isCompleted -> AiGenerationRunningState.Running
            current()?.let { it !== job } == true -> AiGenerationRunningState.Unavailable
            else -> AiGenerationRunningState.NotRunning
        }
    }
}
