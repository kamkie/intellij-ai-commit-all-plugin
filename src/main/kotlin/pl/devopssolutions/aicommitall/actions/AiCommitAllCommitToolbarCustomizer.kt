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
package pl.devopssolutions.aicommitall.actions

import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.AnActionWrapper
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.openapi.startup.ProjectActivity
import pl.devopssolutions.aicommitall.workflow.AiCommitAllWorkflowMode

internal class AiCommitAllCommitToolbarStartupActivity : ProjectActivity {
    override suspend fun execute(project: Project) {
        AiCommitAllCommitToolbarCustomizer.updateStandardCommitAndPushAction()
    }
}

internal object AiCommitAllCommitToolbarCustomizer {
    fun updateStandardCommitAndPushAction() {
        val manager = defaultActionManager() ?: return
        val group = manager.getAction(PRIMARY_COMMIT_ACTIONS_GROUP_ID) as? DefaultActionGroup ?: return
        replaceNativeAction(manager, group)?.let { service<NativeCommitToolbarLifetime>().restoreOnUnload(group, it) }
    }

    internal fun replaceNativeAction(manager: ActionManager, group: DefaultActionGroup): NativeCommitAndPushFallback? {
        val registered = manager.getAction(IDE_COMMIT_AND_PUSH_ACTION_ID)
        val original = group.getChildren(manager).firstOrNull {
            val matches = it === registered || manager.getId(it) == IDE_COMMIT_AND_PUSH_ACTION_ID
            it !is NativeCommitAndPushFallback && matches
        } ?: return null
        val fallback = NativeCommitAndPushFallback(original)
        return fallback.takeIf { group.replaceAction(original, fallback) }
    }

    private fun defaultActionManager(): ActionManager? {
        if (ApplicationManager.getApplication() == null) {
            return null
        }
        return ActionManager.getInstance()
    }
}

/** Keep the native action's presentation and execution in projects where generation is unavailable. */
internal class NativeCommitAndPushFallback(
    original: AnAction,
    private val providerAvailable: (AnActionEvent) -> Boolean = { event ->
        event.project?.let { project ->
            val availability = ProjectAiCommitAllWorkflowAvailabilityProvider()
            availability.availabilityInUpdate(project, AiCommitAllWorkflowMode.Ai, event).enabled
        } == true
    },
) : AnActionWrapper(original) {
    override fun update(event: AnActionEvent) {
        super.update(event)
        if (event.presentation.isVisible && providerAvailable(event)) event.presentation.isEnabledAndVisible = false
    }
}

@Service(Service.Level.APP)
internal class NativeCommitToolbarLifetime : Disposable {
    private var group: DefaultActionGroup? = null
    private var fallback: NativeCommitAndPushFallback? = null

    fun restoreOnUnload(group: DefaultActionGroup, fallback: NativeCommitAndPushFallback) {
        this.group = group
        this.fallback = fallback
    }

    override fun dispose() {
        fallback?.let { group?.replaceAction(it, it.delegate) }
    }
}

internal const val PRIMARY_COMMIT_ACTIONS_GROUP_ID: String = "Vcs.Commit.PrimaryCommitActions"
