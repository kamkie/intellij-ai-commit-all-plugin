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

import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionPlaces
import com.intellij.openapi.actionSystem.ActionUiKind
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.DataContext
import com.intellij.openapi.actionSystem.UpdateSession
import com.intellij.openapi.actionSystem.ex.ActionManagerEx
import com.intellij.openapi.actionSystem.ex.ActionUtil
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.extensions.PluginId
import com.intellij.vcs.commit.CommitWorkflowUi
import pl.devopssolutions.aicommitall.settings.AiCommitAllSettings
import pl.devopssolutions.aicommitall.settings.CommitMessageProvider
import java.util.Collections
import java.util.WeakHashMap

@Service(Service.Level.APP)
internal class AiCommitMessageActionDiscoveryService : AiCommitMessageActionFinder {
    private val discovery = AiCommitMessageActionDiscovery(
        lookup = { id -> ActionManager.getInstance().getAction(id) },
        assistantAliases = {
            ActionManagerEx.getInstanceEx().getPluginActions(PluginId.getId("com.intellij.ml.llm"))
                .asSequence().filter { it.startsWith("Vcs.") }
        },
    )

    private val preference: CommitMessageProvider
        get() = AiCommitAllSettings.getInstance().providerPreference()

    private val availability = ProviderAvailabilityByWorkflow()

    fun availableForSelection(
        ui: CommitWorkflowUi,
        event: AnActionEvent?,
        actualContext: () -> DataContext,
        previewAirSelection: () -> DataContext,
    ): Boolean {
        val selected = preference
        val session = event?.updateSession?.takeUnless { it === UpdateSession.EMPTY }
        val canUpdate = session != null || ApplicationManager.getApplication().isDispatchThread
        return availability.resolve(ui, selected, canUpdate) {
            discovery.find(selected) { action ->
                val enabled = session?.presentation(action)?.isEnabledAndVisible
                    ?: isAvailable(action, actualContext())
                when {
                    enabled -> true

                    ActionManager.getInstance().getId(action) != CommitMessageProvider.Air.actionId -> false

                    session == null -> isAvailable(action, previewAirSelection())

                    else -> session.compute(action, "Air all-files selection", action.actionUpdateThread) {
                        isAvailable(action, previewAirSelection())
                    }
                }
            } != null
        }
    }

    override fun findCommitMessageAction(
        context: DataContext,
    ): AiCommitMessageActionReference? = discovery.find(preference) { action -> isAvailable(action, context) }

    private fun isAvailable(action: AnAction, context: DataContext): Boolean {
        val event = AnActionEvent.createEvent(
            action,
            context,
            action.templatePresentation.clone(),
            ActionPlaces.CHANGES_VIEW_TOOLBAR,
            ActionUiKind.NONE,
            null,
        )
        return ActionUtil.updateAction(action, event).isPerformed && event.presentation.isEnabledAndVisible
    }

    companion object {
        fun getInstance(): AiCommitMessageActionDiscoveryService = service()
    }
}

/** Shortcut promotion can run under a background read action, where an EDT provider cannot be updated. */
internal class ProviderAvailabilityByWorkflow {
    private val results = Collections.synchronizedMap(
        WeakHashMap<CommitWorkflowUi, Pair<CommitMessageProvider, Boolean>>(),
    )

    fun resolve(
        ui: CommitWorkflowUi,
        preference: CommitMessageProvider,
        canUpdate: Boolean,
        update: () -> Boolean,
    ): Boolean = if (canUpdate) {
        update().also { results[ui] = preference to it }
    } else {
        results[ui] == (preference to true)
    }
}

internal fun interface AiCommitMessageActionFinder {
    fun findCommitMessageAction(context: DataContext): AiCommitMessageActionReference?
}

internal class AiCommitMessageActionDiscovery(
    private val lookup: (String) -> AnAction?,
    private val assistantAliases: () -> Sequence<String> = { emptySequence() },
) {
    fun find(
        preference: CommitMessageProvider,
        available: (AnAction) -> Boolean = { true },
    ): AiCommitMessageActionReference? = preference.candidates().firstNotNullOfOrNull { candidate ->
        val id = requireNotNull(candidate.actionId)
        val exact = lookup(id)
        when {
            exact != null -> exact.takeIf(available)?.let { AiCommitMessageActionReference(it, id) }
            candidate == CommitMessageProvider.Assistant -> findAssistantAlias(available)
            else -> null
        }
    }

    private fun findAssistantAlias(
        available: (AnAction) -> Boolean,
    ): AiCommitMessageActionReference? = assistantAliases().firstNotNullOfOrNull { id ->
        val action = lookup(id)
        if (action != null && isCommitMessageAlias(id, action) && available(action)) {
            AiCommitMessageActionReference(action, id)
        } else {
            null
        }
    }

    private fun isCommitMessageAlias(id: String, action: AnAction): Boolean {
        val text = "${action.templatePresentation.text} ${action.templatePresentation.description}".lowercase()
        val terms = "$id $text".lowercase()
        val excluded = listOf("reword", "rewrite", "conflict", "explain").any(terms::contains)
        val verbs = listOf("generate", "write", "create", "suggest")
        val generates = ("commitmessage" in id.lowercase() && "llm" in id.lowercase()) ||
            ("commit" in text && "message" in text && verbs.any(text::contains))
        return !excluded && generates
    }
}

internal data class AiCommitMessageActionReference(val action: AnAction, val actionId: String)
