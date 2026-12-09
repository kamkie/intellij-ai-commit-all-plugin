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

import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.DataContext
import com.intellij.openapi.actionSystem.ex.ActionUtil
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.vcs.VcsDataKeys
import com.intellij.vcs.commit.CommitWorkflowHandler
import com.intellij.vcs.commit.CommitWorkflowUi
import pl.devopssolutions.aicommitall.settings.AiCommitAllSettings
import pl.devopssolutions.aicommitall.settings.CommitMessageProvider
import java.awt.event.InputEvent
import java.time.Duration

@Service(Service.Level.PROJECT)
internal class AiCommitMessageActionInvocationService @JvmOverloads constructor(
    private val project: Project,
    private val actionGeneration: AiCommitMessageActionGeneration = IntellijAiCommitMessageActionGeneration,
) {
    fun invokeCommitMessageGeneration(
        workflowHandler: CommitWorkflowHandler?,
        workflowUi: CommitWorkflowUi?,
        parentDataContext: DataContext = DataContext.EMPTY_CONTEXT,
        inputEvent: InputEvent? = null,
    ): AiCommitMessageActionInvocationResult = actionGeneration.invokeCommitMessageGeneration(
        project = project,
        workflowHandler = workflowHandler,
        workflowUi = workflowUi,
        parentDataContext = parentDataContext,
        inputEvent = inputEvent,
    )

    companion object {
        fun getInstance(project: Project): AiCommitMessageActionInvocationService = project.service()
    }
}

internal fun interface AiCommitMessageActionGeneration {
    fun invokeCommitMessageGeneration(
        project: Project,
        workflowHandler: CommitWorkflowHandler?,
        workflowUi: CommitWorkflowUi?,
        parentDataContext: DataContext,
        inputEvent: InputEvent?,
    ): AiCommitMessageActionInvocationResult
}

private object IntellijAiCommitMessageActionGeneration : AiCommitMessageActionGeneration {
    private val invoker = AiCommitMessageActionInvoker(
        actionFinder = AiCommitMessageActionDiscoveryService.getInstance(),
        actionSystemInvoker = IntellijAiActionSystemInvoker,
        dataContextFactory = IntellijAiInvocationDataContextFactory,
    )

    override fun invokeCommitMessageGeneration(
        project: Project,
        workflowHandler: CommitWorkflowHandler?,
        workflowUi: CommitWorkflowUi?,
        parentDataContext: DataContext,
        inputEvent: InputEvent?,
    ): AiCommitMessageActionInvocationResult = invoker.invokeCommitMessageGeneration(
        project = project,
        workflowHandler = workflowHandler,
        workflowUi = workflowUi,
        parentDataContext = parentDataContext,
        inputEvent = inputEvent,
    )
}

internal class AiCommitMessageActionInvoker(
    private val actionFinder: AiCommitMessageActionFinder,
    private val actionSystemInvoker: AiActionSystemInvoker,
    private val dataContextFactory: AiInvocationDataContextFactory = IntellijAiInvocationDataContextFactory,
    private val actionDiscoveryRetry: AiCommitMessageActionDiscoveryRetry =
        AiCommitMessageActionDiscoveryRetry.DEFAULT,
) {
    constructor(
        actionFinder: AiCommitMessageActionFinder,
        actionSystemInvoker: AiActionSystemInvoker,
        dataContextFactory: AiInvocationDataContextFactory = IntellijAiInvocationDataContextFactory,
    ) : this(
        actionFinder = actionFinder,
        actionSystemInvoker = actionSystemInvoker,
        dataContextFactory = dataContextFactory,
        actionDiscoveryRetry = AiCommitMessageActionDiscoveryRetry.DEFAULT,
    )

    fun invokeCommitMessageGeneration(
        project: Project,
        workflowHandler: CommitWorkflowHandler?,
        workflowUi: CommitWorkflowUi?,
        parentDataContext: DataContext = DataContext.EMPTY_CONTEXT,
        inputEvent: InputEvent? = null,
    ): AiCommitMessageActionInvocationResult = AiCommitMessageInvocationWorkflow.create(workflowHandler, workflowUi)
        ?.let { workflow ->
            invokeCommitMessageGeneration(
                project = project,
                workflow = workflow,
                parentDataContext = parentDataContext,
                inputEvent = inputEvent,
            )
        }
        ?: AiCommitMessageActionInvocationResult.MissingWorkflow

    private fun invokeCommitMessageGeneration(
        project: Project,
        workflow: AiCommitMessageInvocationWorkflow,
        parentDataContext: DataContext,
        inputEvent: InputEvent?,
    ): AiCommitMessageActionInvocationResult {
        val dataContext = dataContextFactory.createDataContext(
            project = project,
            workflowHandler = workflow.workflowHandler,
            workflowUi = workflow.workflowUi,
            parentDataContext = parentDataContext,
        )
        val actionReference = actionDiscoveryRetry.findCommitMessageAction(project, actionFinder, dataContext)
            ?: return AiCommitMessageActionInvocationResult.MissingAction
        logger.info(
            "AI Commit All diagnostic: invoking AI commit message action, " +
                "actionId=${actionReference.actionId}, " +
                "actionClass=${actionReference.action.javaClass.name}",
        )

        return actionSystemInvoker.invoke(
            actionReference = actionReference,
            dataContext = dataContext,
            inputEvent = inputEvent,
        )
    }

    private companion object {
        val logger: Logger = Logger.getInstance(AiCommitMessageActionInvoker::class.java)
    }
}

private data class AiCommitMessageInvocationWorkflow(
    val workflowHandler: CommitWorkflowHandler,
    val workflowUi: CommitWorkflowUi,
) {
    companion object {
        fun create(
            workflowHandler: CommitWorkflowHandler?,
            workflowUi: CommitWorkflowUi?,
        ): AiCommitMessageInvocationWorkflow? = if (workflowHandler != null && workflowUi != null) {
            AiCommitMessageInvocationWorkflow(workflowHandler, workflowUi)
        } else {
            null
        }
    }
}

internal sealed interface AiCommitMessageActionInvocationResult {
    data class Invoked(
        val action: com.intellij.openapi.actionSystem.AnAction,
        val actionId: String,
        val runningSignal: AiGenerationRunningSignal,
        val snapshot: AiCommitMessageSnapshot,
        val edits: ActiveCommitMessageUserEditSignal,
    ) : AiCommitMessageActionInvocationResult

    data object NoCompletionSignal : AiCommitMessageActionInvocationResult

    data object MissingWorkflow : AiCommitMessageActionInvocationResult

    data object MissingAction : AiCommitMessageActionInvocationResult
}

internal class AiCommitMessageActionDiscoveryRetry(
    private val maxAttempts: Int,
    private val retryInterval: Duration,
    private val sleeper: AiCommitMessageActionDiscoverySleeper = ThreadAiCommitMessageActionDiscoverySleeper,
) {
    init {
        require(maxAttempts > 0) { "AI action discovery retry attempts must be positive." }
        require(!retryInterval.isNegative) { "AI action discovery retry interval must not be negative." }
    }

    fun findCommitMessageAction(
        project: Project,
        actionFinder: AiCommitMessageActionFinder,
        context: DataContext,
    ): AiCommitMessageActionReference? {
        var attemptIndex = 0
        var actionReference: AiCommitMessageActionReference? = null
        while (attemptIndex < maxAttempts && !project.isDisposed && actionReference == null) {
            actionReference = actionFinder.findCommitMessageAction(context)
            if (actionReference == null && attemptIndex < maxAttempts - 1 && !project.isDisposed) {
                sleeper.sleep(retryInterval)
            }
            attemptIndex += 1
        }

        return actionReference
    }

    companion object {
        val DEFAULT: AiCommitMessageActionDiscoveryRetry = AiCommitMessageActionDiscoveryRetry(
            maxAttempts = 3,
            retryInterval = Duration.ofMillis(50),
        )
    }
}

internal fun interface AiCommitMessageActionDiscoverySleeper {
    fun sleep(duration: Duration)
}

private object ThreadAiCommitMessageActionDiscoverySleeper : AiCommitMessageActionDiscoverySleeper {
    private val delegate = DispatchAwareAiCommitMessageActionDiscoverySleeper(
        isDispatchThread = { ApplicationManager.getApplication()?.isDispatchThread == true },
        sleepMillis = { millis -> Thread.sleep(millis) },
    )

    override fun sleep(duration: Duration) {
        delegate.sleep(duration)
    }
}

internal class DispatchAwareAiCommitMessageActionDiscoverySleeper(
    private val isDispatchThread: () -> Boolean,
    private val sleepMillis: (Long) -> Unit,
) : AiCommitMessageActionDiscoverySleeper {
    override fun sleep(duration: Duration) {
        if (!duration.isZero && !isDispatchThread()) {
            sleepMillis(duration.toMillis())
        }
    }
}

internal interface AiActionSystemInvoker {
    fun invoke(
        actionReference: AiCommitMessageActionReference,
        dataContext: DataContext,
        inputEvent: InputEvent?,
    ): AiCommitMessageActionInvocationResult
}

internal fun interface AiInvocationDataContextFactory {
    fun createDataContext(
        project: Project,
        workflowHandler: CommitWorkflowHandler,
        workflowUi: CommitWorkflowUi,
        parentDataContext: DataContext,
    ): DataContext
}

private object IntellijAiInvocationDataContextFactory : AiInvocationDataContextFactory {
    override fun createDataContext(
        project: Project,
        workflowHandler: CommitWorkflowHandler,
        workflowUi: CommitWorkflowUi,
        parentDataContext: DataContext,
    ): DataContext = AiCommitMessageActionInvocationContextFactory.createDataContext(
        project = project,
        workflowHandler = workflowHandler,
        workflowUi = workflowUi,
        parentDataContext = parentDataContext,
    )
}

private object IntellijAiActionSystemInvoker : AiActionSystemInvoker {
    override fun invoke(
        actionReference: AiCommitMessageActionReference,
        dataContext: DataContext,
        inputEvent: InputEvent?,
    ): AiCommitMessageActionInvocationResult {
        val event = AiCommitMessageActionInvocationContextFactory.createDispatchEvent(
            actionReference,
            dataContext,
            inputEvent,
        ) ?: return AiCommitMessageActionInvocationResult.MissingAction
        return invoke(actionReference, event)
    }

    private fun invoke(
        actionReference: AiCommitMessageActionReference,
        event: AnActionEvent,
    ): AiCommitMessageActionInvocationResult {
        val workflowUi = requireNotNull(event.getData(VcsDataKeys.COMMIT_WORKFLOW_UI))
        val providerRun = ProviderGenerationRun.prepare(actionReference, event, workflowUi)
        val action = if (actionReference.actionId == CommitMessageProvider.Air.actionId) {
            AirCommitRequest.action(actionReference.action, event, workflowUi)
        } else {
            actionReference.action
        }
        if (providerRun == null || action == null) return AiCommitMessageActionInvocationResult.NoCompletionSignal
        val messageUi = workflowUi.commitMessageUi
        val snapshot = AiCommitMessagePreparation.prepareInitialSnapshot(
            messageUi,
            AiCommitAllSettings.getInstance().clearCommitMessageBeforeGeneration(),
            event.dataContext,
        )
        val edits = CommitMessageUserEditSignalFactory.create(
            messageUi,
            actionReference.action.javaClass,
            providerRun.ownsRequest,
        )
        var observing = false
        return try {
            val result = ActionUtil.performAction(action, event)
            if (result.isPerformed) {
                val invocation = AiCommitMessageActionInvocationResult.Invoked(
                    actionReference.action,
                    actionReference.actionId,
                    providerRun.afterDispatch(),
                    snapshot,
                    edits,
                )
                observing = true
                invocation
            } else {
                Logger.getInstance(IntellijAiActionSystemInvoker::class.java).info(
                    "AI Commit All diagnostic: native action ${actionReference.actionId} " +
                        "returned ${result.javaClass.simpleName}",
                )
                AiCommitMessageActionInvocationResult.MissingAction
            }
        } finally {
            if (!observing) edits.close()
        }
    }
}
