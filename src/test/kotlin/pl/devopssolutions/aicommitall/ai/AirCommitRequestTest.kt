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

import com.intellij.air.vcs.commit.AgentCommitMessageWorkflowSource
import com.intellij.openapi.actionSystem.ActionPlaces
import com.intellij.openapi.actionSystem.ActionToolbar
import com.intellij.openapi.actionSystem.ActionUiKind
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.actionSystem.DataContext
import com.intellij.openapi.actionSystem.Presentation
import com.intellij.openapi.project.Project
import com.intellij.openapi.vcs.VcsDataKeys
import com.intellij.openapi.vcs.ui.CommitMessage
import com.intellij.vcs.commit.CommitWorkflowUi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import org.objenesis.ObjenesisStd
import java.awt.event.InputEvent
import java.awt.event.MouseEvent
import java.lang.reflect.Proxy
import javax.swing.JPanel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame

internal class AirCommitRequestTest {
    // The adapter passes the visible control by identity; constructing its editor requires a running IDE.
    private val visible = ObjenesisStd().newInstance(CommitMessage::class.java)

    @Test
    fun `each native commit retains its own choice and uses the original cancellation registry`() = runBlocking {
        val native = NativeService(choiceProvider = { "interactive" })
        val first = AirCommitRequest.scopedService(native) { "luna" } as NativeService
        val second = AirCommitRequest.scopedService(native) { "haiku" } as NativeService
        assertNotSame(first, second)
        assertSame(native.generationState, first.generationState)
        assertSame(native.generationState, second.generationState)
        val choices = listOf(first.choiceProvider(), second.choiceProvider(), native.choiceProvider())
        assertEquals(listOf("luna", "haiku", "interactive"), choices)
    }

    @Test
    fun `native dispatch uses the initiating workflow and visible message exactly once`() {
        val native = NativeService(choiceProvider = { "interactive" })
        val event = event(native)
        val owner = proxy<CommitWorkflowUi>()
        val action = requireNotNull(AirCommitRequest.action(NativeAction(), event, owner))
        assertEquals(0, native.contextProvider.size)
        action.actionPerformed(event)
        val call = native.contextProvider.single()
        assertSame(owner, call.source.owner)
        assertSame(visible, call.message)
        assertEquals(ActionPlaces.CHANGES_VIEW_TOOLBAR, call.kind)
        assertNull(call.toolbar)
    }

    @Test
    fun `native service reads the pinned profile without the optional model menu`() = runBlocking {
        val settings = AirCommitProfileProviderTest.Settings()
        val route = AirCommitRoute("claude", "acp.v1.claude", "native")
        val profile = AirCommitSelection(route, "pinned-model", false).profile(null)
        settings.stateFlow.value = AirCommitProfileProviderTest.State(false, profile.toString())
        val catalog = AirCommitProfileProviderTest.Catalog(listOf(AirCommitProfileProviderTest.Route("claude")))
        val native = NativeService(
            choiceProvider = { settings },
            settingsProvider = { AirCommitProfileProviderTest.History() },
            routesProvider = { catalog },
        )
        val event = event(native)
        requireNotNull(AirCommitRequest.action(NativeAction(), event, proxy())).actionPerformed(event)
        val choice = native.contextProvider.single().choice() as AirCommitProfileProviderTest.Settings
        assertNotSame(settings, choice)
        assertEquals(profile, choice.stateFlow.value.getManualLaunchProfile())
    }

    @Test
    fun `updated Air receives the action scope and the original source state`() = runBlocking {
        val native = ScopedNativeService()
        val component = JPanel()
        val click = MouseEvent(component, MouseEvent.MOUSE_RELEASED, 0, 0, 0, 0, 1, false)
        val event = event(native, input = click)
        event.javaClass.getMethod("installCoroutineScope", CoroutineScope::class.java).invoke(event, this)
        val action = requireNotNull(AirCommitRequest.action(NativeAction(), event, proxy()))
        action.actionPerformed(event)
        assertSame(this, native.sourceStateProvider.single())
    }

    @Test
    fun `native cancellation remains the cause and never triggers a second dispatch`() {
        val native = NativeService(choiceProvider = { "interactive" }, feedbackProvider = CancellationException("stop"))
        val event = event(native)
        val action = requireNotNull(AirCommitRequest.action(NativeAction(), event, proxy()))
        assertSame(native.feedbackProvider, assertFailsWith<CancellationException> { action.actionPerformed(event) })
        assertEquals(1, native.contextProvider.size)
    }

    @Test
    fun `missing workflow field or absent or incompatible Air service does not produce a dispatch`() {
        val owner = proxy<CommitWorkflowUi>()
        val native = NativeAction()
        assertNull(AirCommitRequest.action(native, event(Any(), message = null), owner))
        assertNull(AirCommitRequest.action(native, event(null), owner))
        assertNull(AirCommitRequest.action(native, event(Any()), owner))
        assertNull(AirCommitRequest.action(native, event(null, false), owner))
    }

    private fun event(
        service: Any?,
        withProject: Boolean = true,
        message: CommitMessage? = visible,
        input: InputEvent? = null,
    ): AnActionEvent {
        val project = proxy<Project> { name ->
            when (name) {
                "getService" -> service
                "getBasePath" -> "."
                else -> null
            }
        }
        val context = DataContext { key ->
            when (key) {
                CommonDataKeys.PROJECT.name -> project.takeIf { withProject }
                VcsDataKeys.COMMIT_MESSAGE_CONTROL.name -> message
                else -> null
            }
        }
        return AnActionEvent(
            context,
            Presentation(),
            ActionPlaces.CHANGES_VIEW_TOOLBAR,
            ActionUiKind.NONE,
            input,
            0,
            AiCommitMessageActionInvocationContextFactoryTest.TestActionManager(),
        )
    }

    private inline fun <reified T : Any> proxy(noinline answer: (String) -> Any? = { null }): T {
        val contract = T::class.java
        return Proxy.newProxyInstance(contract.classLoader, arrayOf(contract)) { _, method, _ ->
            answer(method.name)
        } as T
    }

    class NativeAction : AnAction() {
        override fun actionPerformed(e: AnActionEvent): Unit = error("Global Air action was dispatched")

        @Suppress("unused")
        private fun commitUiKind(event: AnActionEvent, source: AgentCommitMessageWorkflowSource): String {
            requireNotNull(source.owner)
            return commitUiKind(event)
        }

        private fun commitUiKind(event: AnActionEvent): String = event.place
    }

    data class Dispatch(
        val source: AgentCommitMessageWorkflowSource,
        val message: CommitMessage,
        val toolbar: ActionToolbar?,
        val kind: String,
        val choice: suspend () -> Any,
    )

    class ScopedNativeService(
        val project: Any = Any(),
        val scope: Any = Any(),
        val generationState: Job = Job(),
        val routesProvider: suspend () -> Any = { Unit },
        val settingsProvider: suspend () -> Any = { Unit },
        val choiceProvider: suspend () -> Any = { Unit },
        val contextProvider: Any = Any(),
        val feedbackProvider: Any = Any(),
        val telemetry: Any = Any(),
        val settingsPopupRequest: Any = Any(),
        val oneShotProvider: Any = Any(),
        val sourceStateProvider: MutableList<CoroutineScope> = mutableListOf(),
    ) {
        fun generateOrCancel(
            source: AgentCommitMessageWorkflowSource,
            message: CommitMessage,
            toolbar: ActionToolbar?,
            kind: String,
            actionScope: CoroutineScope,
        ) {
            check(kind == ActionPlaces.CHANGES_VIEW_TOOLBAR && toolbar == null)
            requireNotNull(source.owner)
            requireNotNull(message)
            sourceStateProvider.add(actionScope)
        }
    }

    class NativeService(
        val project: Any = Any(),
        val scope: Any = Any(),
        val generationState: Job = Job(),
        val routesProvider: suspend () -> Any = { Unit },
        val settingsProvider: suspend () -> Any = { Unit },
        val choiceProvider: suspend () -> Any,
        val contextProvider: MutableList<Dispatch> = mutableListOf(),
        val feedbackProvider: Exception? = null,
        val telemetry: Any = Any(),
        val settingsPopupRequest: Any = Any(),
        val oneShotProvider: Any = Any(),
    ) {
        fun generateOrCancel(
            source: AgentCommitMessageWorkflowSource,
            message: CommitMessage,
            toolbar: ActionToolbar?,
            kind: String,
        ) {
            generateOrCancel(Dispatch(source, message, toolbar, kind, choiceProvider))
        }

        // The adapter must select the native owner/message overload when another API shape is present.
        fun generateOrCancel(call: Dispatch) {
            contextProvider.add(call)
            feedbackProvider?.let { throw it }
        }
    }
}
