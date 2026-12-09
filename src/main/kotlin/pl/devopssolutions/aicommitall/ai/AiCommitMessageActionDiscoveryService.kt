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
import com.intellij.openapi.actionSystem.Presentation
import com.intellij.openapi.actionSystem.UpdateSession
import com.intellij.openapi.actionSystem.ex.ActionManagerEx
import com.intellij.openapi.actionSystem.ex.ActionUtil
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.extensions.PluginId
import com.intellij.vcs.commit.CommitWorkflowUi
import kotlinx.coroutines.flow.StateFlow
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
        hasChanges: Boolean,
        actualContext: () -> DataContext,
    ): Boolean {
        val selected = preference
        val session = event?.updateSession?.takeUnless { it === UpdateSession.EMPTY }
        val canUpdate = session != null || ApplicationManager.getApplication().isDispatchThread
        return availability.resolve(ui, selected, canUpdate) {
            discovery.find(selected) { reference ->
                val action = reference.action
                val presentation = session?.presentation(action) ?: updatedPresentation(action, actualContext())
                reference.canGenerate(presentation, ui.takeIf { hasChanges }, ::airCandidateAvailability)
            } != null
        }
    }

    override fun findCommitMessageAction(
        context: DataContext,
    ): AiCommitMessageActionReference? = discovery.find(preference) { reference ->
        reference.canGenerate(updatedPresentation(reference.action, context), null, ::airCandidateAvailability)
    }

    private fun updatedPresentation(action: AnAction, context: DataContext): Presentation? {
        val event = AnActionEvent.createEvent(
            action,
            context,
            action.templatePresentation.clone(),
            ActionPlaces.CHANGES_VIEW_TOOLBAR,
            ActionUiKind.NONE,
            null,
        )
        return event.presentation.takeIf { ActionUtil.updateAction(action, event).isPerformed }
    }

    private fun airCandidateAvailability(action: AnAction): String? = try {
        val candidateType = action.javaClass.classLoader.loadClass(
            "com.intellij.air.vcs.commit.AgentCommitMessageCandidateState",
        )
        val service = ApplicationManager.getApplication().getService(candidateType)
        val state = service?.let { candidateType.getMethod("getAvailability").invoke(it) } as? StateFlow<*>
        (state?.value as? Enum<*>)?.name
    } catch (_: ReflectiveOperationException) {
        null
    }

    companion object {
        fun getInstance(): AiCommitMessageActionDiscoveryService = service()
    }
}

/** Air can enable its action solely to open its agent chooser. Only an available agent can generate a draft. */
internal object AirCommitSelectionAvailability {
    fun canGenerate(enabled: Boolean, upcomingSelection: CommitWorkflowUi?, candidate: () -> String?): Boolean {
        val hasSelection = enabled || upcomingSelection?.let { ui ->
            ui.getIncludedChanges().isEmpty() && ui.getIncludedUnversionedFiles().isEmpty()
        } == true
        return hasSelection && candidate() == "AVAILABLE"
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
        available: (AiCommitMessageActionReference) -> Boolean = { true },
    ): AiCommitMessageActionReference? = preference.candidates().firstNotNullOfOrNull { candidate ->
        val id = requireNotNull(candidate.actionId)
        val exact = lookup(id)
        when {
            exact != null -> AiCommitMessageActionReference(exact, id).takeIf(available)
            candidate == CommitMessageProvider.Assistant -> findAssistantAlias(available)
            else -> null
        }
    }

    private fun findAssistantAlias(
        available: (AiCommitMessageActionReference) -> Boolean,
    ): AiCommitMessageActionReference? = assistantAliases().firstNotNullOfOrNull { id ->
        val action = lookup(id)
        if (action != null && isCommitMessageAlias(id, action)) {
            AiCommitMessageActionReference(action, id).takeIf(available)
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

internal data class AiCommitMessageActionReference(val action: AnAction, val actionId: String) {
    fun canGenerate(
        presentation: Presentation?,
        upcomingSelection: CommitWorkflowUi?,
        airCandidate: (AnAction) -> String?,
    ): Boolean {
        if (presentation?.isVisible != true) return false
        val enabled = presentation.isEnabled
        return if (actionId == CommitMessageProvider.Air.actionId) {
            AirCommitSelectionAvailability.canGenerate(enabled, upcomingSelection) { airCandidate(action) }
        } else {
            enabled
        }
    }
}
