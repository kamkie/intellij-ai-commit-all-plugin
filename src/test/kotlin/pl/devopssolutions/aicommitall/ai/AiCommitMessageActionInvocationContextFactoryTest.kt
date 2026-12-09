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

import com.intellij.air.vcs.commit.AgentCommitMessageCandidateState
import com.intellij.air.vcs.commit.AgentCommitMessageGenerationService
import com.intellij.ide.DataManager
import com.intellij.ide.actions.ActionsCollector
import com.intellij.lang.Language
import com.intellij.mock.MockDumbService
import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.ActionGroup
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionPlaces
import com.intellij.openapi.actionSystem.ActionPopupMenu
import com.intellij.openapi.actionSystem.ActionToolbar
import com.intellij.openapi.actionSystem.ActionUiKind
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.actionSystem.DataContext
import com.intellij.openapi.actionSystem.DataKey
import com.intellij.openapi.actionSystem.DataMap
import com.intellij.openapi.actionSystem.DataProvider
import com.intellij.openapi.actionSystem.DataSink
import com.intellij.openapi.actionSystem.DataSnapshotProvider
import com.intellij.openapi.actionSystem.KeyboardShortcut
import com.intellij.openapi.actionSystem.PlatformCoreDataKeys
import com.intellij.openapi.actionSystem.Presentation
import com.intellij.openapi.actionSystem.TimerListener
import com.intellij.openapi.actionSystem.UiDataProvider
import com.intellij.openapi.actionSystem.UpdateSession
import com.intellij.openapi.application.Application
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.editor.impl.DocumentImpl
import com.intellij.openapi.extensions.PluginId
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.project.DumbService
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.ActionCallback
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.Key
import com.intellij.openapi.vcs.CommitMessageI
import com.intellij.openapi.vcs.FilePath
import com.intellij.openapi.vcs.VcsDataKeys
import com.intellij.vcs.commit.CommitMessageUi
import com.intellij.vcs.commit.CommitWorkflowHandler
import com.intellij.vcs.commit.CommitWorkflowUi
import kotlinx.coroutines.Job
import org.jetbrains.concurrency.Promise
import pl.devopssolutions.aicommitall.settings.AiCommitAllSettings
import pl.devopssolutions.aicommitall.settings.CommitMessageProvider
import java.awt.event.InputEvent
import java.awt.event.MouseEvent
import java.lang.reflect.Proxy
import javax.swing.JButton
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

internal class AiCommitMessageActionInvocationContextFactoryTest {
    @Test
    fun `native presentations control preselection and shortcut promotion for the selected provider`() {
        val air = TestAction("Air")
        val copilot = TestAction("Copilot")
        val actions = mapOf(
            requireNotNull(CommitMessageProvider.Air.actionId) to air,
            requireNotNull(CommitMessageProvider.Copilot.actionId) to copilot,
        )
        val settings = AiCommitAllSettings()
        val candidates = AgentCommitMessageCandidateState()
        withDataManagerApplication(actions, settings, candidates) {
            val empty = emptyList<Any>()
            val inclusion = mapOf("getIncludedChanges" to empty, "getIncludedUnversionedFiles" to empty)
            val ui = testProxy<CommitWorkflowUi>(inclusion)
            val current = Presentation()
            val event = AnActionEvent(
                DataContext.EMPTY_CONTEXT,
                Presentation(),
                ActionPlaces.CHANGES_VIEW_TOOLBAR,
                ActionUiKind.NONE,
                null,
                0,
                ActionManager.getInstance(),
            )
            var expected: AnAction = copilot
            val nativeUpdates = object : UpdateSession {
                override fun presentation(action: AnAction): Presentation {
                    assertSame(expected, action)
                    return current
                }
            }
            event.updateSession = nativeUpdates
            val discovery = AiCommitMessageActionDiscoveryService()
            val noDirectUpdate = { error("The shortcuts must reuse the native update session or its cached result") }
            settings.updateProviderPreference(CommitMessageProvider.Copilot)
            current.isEnabledAndVisible = true
            assertTrue(discovery.availableForSelection(ui, event, true, noDirectUpdate))
            assertTrue(discovery.availableForSelection(ui, null, true, noDirectUpdate))
            event.updateSession = UpdateSession.EMPTY
            assertTrue(discovery.availableForSelection(ui, event, true, noDirectUpdate))
            event.updateSession = nativeUpdates

            current.isEnabled = false
            assertFalse(discovery.availableForSelection(ui, event, true, noDirectUpdate))
            assertFalse(discovery.availableForSelection(ui, null, true, noDirectUpdate))

            settings.updateProviderPreference(CommitMessageProvider.Air)
            expected = air
            current.isVisible = false
            assertFalse(discovery.availableForSelection(ui, event, true, noDirectUpdate))
            current.isVisible = true
            assertFalse(discovery.availableForSelection(ui, event, false, noDirectUpdate))
            assertFalse(discovery.availableForSelection(ui, event, true, noDirectUpdate))
            current.isEnabled = true
            assertFalse(discovery.availableForSelection(ui, event, true, noDirectUpdate))

            candidates.availability.value = AgentCommitMessageCandidateState.Availability.AVAILABLE
            assertTrue(discovery.availableForSelection(ui, event, true, noDirectUpdate))
            current.isEnabled = false
            assertTrue(discovery.availableForSelection(ui, event, true, noDirectUpdate))
            assertFalse(discovery.availableForSelection(ui, event, false, noDirectUpdate))

            candidates.availability.value = AgentCommitMessageCandidateState.Availability.UNKNOWN
            assertFalse(discovery.availableForSelection(ui, event, true, noDirectUpdate))
            assertFalse(discovery.availableForSelection(ui, null, true, noDirectUpdate))
        }
    }

    @Test
    fun `Copilot action binding observes only the native job for the invoking project`() {
        val project = testProxy<Project>()
        val other = testProxy<Project>()
        val owner = testProxy<CommitWorkflowUi>()
        val action = TestCopilotAction()
        val reference = AiCommitMessageActionReference(action, requireNotNull(CommitMessageProvider.Copilot.actionId))
        val manager = TestActionManager()
        fun event(context: DataContext) = AnActionEvent(
            context,
            Presentation(),
            ActionPlaces.CHANGES_VIEW_TOOLBAR,
            ActionUiKind.NONE,
            null,
            0,
            manager,
        )

        assertNull(ProviderGenerationRun.prepare(reference, event(DataContext.EMPTY_CONTEXT), owner))
        val projectEvent = event(testDataContext(CommonDataKeys.PROJECT to project))
        action.cancelTokens[other] = Job()
        val ready = requireNotNull(ProviderGenerationRun.prepare(reference, projectEvent, owner))
        val job = Job()
        action.cancelTokens[project] = job
        assertNull(ProviderGenerationRun.prepare(reference, projectEvent, owner))
        val observed = ready.afterDispatch()
        assertTrue(ready.ownsRequest())
        assertEquals(AiGenerationRunningState.Running, observed.state())
        job.cancel()
        action.cancelTokens.remove(project)
        assertFalse(ready.ownsRequest())
        assertEquals(AiGenerationRunningState.Unavailable, observed.state())
        assertTrue(requireNotNull(action.cancelTokens[other]).isActive)
        action.cancelTokens.remove(other)?.cancel()
    }

    @Test
    fun `Air binds the job for the invoking commit UI when another UI is already generating`() {
        val service = AgentCommitMessageGenerationService()
        val project = testProxy<Project>(services = mapOf(AgentCommitMessageGenerationService::class.java to service))
        val owner = testProxy<CommitWorkflowUi>()
        val other = testProxy<CommitWorkflowUi>()
        val reference = AiCommitMessageActionReference(
            TestAction("Air"),
            requireNotNull(CommitMessageProvider.Air.actionId),
        )
        val event = providerEvent(project)
        val active = service.generationState.activeJobs
        val foreignJob = Job()
        val job = Job()
        try {
            active.value = mapOf(other to AgentCommitMessageGenerationService.Run(foreignJob))
            assertNull(ProviderGenerationRun.prepare(reference, event, other))
            val prepared = requireNotNull(ProviderGenerationRun.prepare(reference, event, owner))
            assertFalse(prepared.ownsRequest())

            active.value += owner to AgentCommitMessageGenerationService.Run(job)
            val signal = prepared.afterDispatch()
            assertTrue(prepared.ownsRequest())
            assertEquals(AiGenerationRunningState.Running, signal.state())
            job.complete()
            active.value -= owner
            assertFalse(prepared.ownsRequest())
            assertEquals(AiGenerationRunningState.NotRunning, signal.state())
            assertTrue(foreignJob.isActive)
        } finally {
            job.cancel()
            foreignJob.cancel()
        }
    }

    @Test
    fun `Assistant never treats a stopped progress indicator as confirmation of a successful generation`() {
        val action = TestAssistantAction()
        val reference = AiCommitMessageActionReference(action, requireNotNull(CommitMessageProvider.Assistant.actionId))
        val event = providerEvent(testProxy<Project>())
        val owner = testProxy<CommitWorkflowUi>()
        val prepared = requireNotNull(ProviderGenerationRun.prepare(reference, event, owner))
        val signal = prepared.afterDispatch()
        assertTrue(prepared.ownsRequest())
        assertEquals(AiGenerationRunningState.Unavailable, signal.state())

        action.progressIndicator = testProxy<ProgressIndicator>(mapOf("isRunning" to true))
        assertEquals(AiGenerationRunningState.Running, signal.state())
        assertNull(ProviderGenerationRun.prepare(reference, event, owner))
        action.progressIndicator = null
        assertEquals(AiGenerationRunningState.Unavailable, signal.state())
    }

    @Test
    fun `a missing optional provider service or incompatible Copilot token map fails closed`() {
        val event = providerEvent(testProxy<Project>())
        val owner = testProxy<CommitWorkflowUi>()
        val incompatibleCopilot = object : AnAction() {
            @Suppress("unused")
            val cancelTokens = emptyList<Job>()
            override fun actionPerformed(event: AnActionEvent) = Unit
        }
        val missing = TestAction("Unbound")
        val references = listOf(
            AiCommitMessageActionReference(missing, requireNotNull(CommitMessageProvider.Air.actionId)),
            AiCommitMessageActionReference(missing, requireNotNull(CommitMessageProvider.Copilot.actionId)),
            AiCommitMessageActionReference(incompatibleCopilot, requireNotNull(CommitMessageProvider.Copilot.actionId)),
        )
        for (reference in references) assertNull(ProviderGenerationRun.prepare(reference, event, owner))
    }

    @Test
    fun `shortcut reads the native presentation on the dispatch thread and caches it for background updates`() {
        val copilot = TestCopilotAction()
        val settings = AiCommitAllSettings().apply { updateProviderPreference(CommitMessageProvider.Copilot) }
        val actions = mapOf(requireNotNull(CommitMessageProvider.Copilot.actionId) to copilot)
        var onDispatchThread = false
        withDataManagerApplication(actions, settings, isDispatchThread = { onDispatchThread }) {
            val discovery = AiCommitMessageActionDiscoveryService()
            val ui = testWorkflowUi(TestCommitMessageTextAccessor())
            val context = testDataContext(CommonDataKeys.PROJECT to testSmartProject())
            fun usable() = discovery.availableForSelection(ui, null, true) {
                check(onDispatchThread) { "A background shortcut cannot refresh the native presentation" }
                context
            }

            assertFalse(usable())
            onDispatchThread = true
            assertTrue(usable())
            onDispatchThread = false
            assertTrue(usable())
            copilot.templatePresentation.isVisible = false
            onDispatchThread = true
            assertFalse(usable())
            onDispatchThread = false
            assertFalse(usable())
        }
    }

    @Test
    fun `discovery refuses Air when its registered action outlives its candidate service`() {
        val air = TestAction("Air")
        val settings = AiCommitAllSettings().apply { updateProviderPreference(CommitMessageProvider.Air) }
        withDataManagerApplication(mapOf(requireNotNull(CommitMessageProvider.Air.actionId) to air), settings) {
            val context = testDataContext(CommonDataKeys.PROJECT to testSmartProject())
            assertNull(AiCommitMessageActionDiscoveryService().findCommitMessageAction(context))
        }
    }

    @Test
    fun `native dispatch rejects an action disabled between availability update and execution`() {
        val copilot = object : AnAction() {
            @Suppress("unused")
            val cancelTokens = emptyMap<Project, Job>()

            override fun update(event: AnActionEvent) {
                event.presentation.isEnabled = true
            }

            override fun actionPerformed(event: AnActionEvent) = error("The disabled action must not run")
        }
        // IntelliJ checks the new invocation event's presentation again before entering actionPerformed.
        copilot.templatePresentation.isEnabled = false
        val settings = AiCommitAllSettings().apply {
            updateProviderPreference(CommitMessageProvider.Copilot)
            updateClearCommitMessageBeforeGeneration(false)
        }
        withDataManagerApplication(mapOf(requireNotNull(CommitMessageProvider.Copilot.actionId) to copilot), settings) {
            val project = testSmartProject()
            val ui = testWorkflowUi(TestCommitMessageTextAccessor())
            val result = AiCommitMessageActionInvocationService(project).invokeCommitMessageGeneration(
                workflowHandler = testProxy<CommitWorkflowHandler>(),
                workflowUi = ui,
                parentDataContext = DataContext.EMPTY_CONTEXT,
                inputEvent = null,
            )
            assertEquals(AiCommitMessageActionInvocationResult.MissingAction, result)
        }
    }

    private fun testSmartProject(): Project {
        val services = mutableMapOf<Class<*>, Any>()
        val project = testProxy<Project>(services = services)
        services[DumbService::class.java] = MockDumbService(project)
        return project
    }

    private fun providerEvent(project: Project) = AnActionEvent(
        testDataContext(CommonDataKeys.PROJECT to project),
        Presentation(),
        ActionPlaces.CHANGES_VIEW_TOOLBAR,
        ActionUiKind.NONE,
        null,
        0,
        TestActionManager(),
    )

    private class TestAssistantAction : AnAction() {
        var progressIndicator: ProgressIndicator? = null
        override fun actionPerformed(event: AnActionEvent) = Unit
    }

    private class TestCopilotAction : AnAction() {
        val cancelTokens = mutableMapOf<Project, Job>()
        override fun actionPerformed(event: AnActionEvent) = Unit
    }

    @Test
    fun `background shortcut promotion uses the availability of the matching UI and saved preference`() {
        val availability = ProviderAvailabilityByWorkflow()
        val ui = testWorkflowUi(TestCommitMessageTextAccessor())
        val other = testWorkflowUi(TestCommitMessageTextAccessor())
        val provider = CommitMessageProvider.Copilot
        val noUpdate = { error("EDT action updated during background shortcut promotion") }
        assertEquals(true, availability.resolve(ui, provider, true) { true })
        assertEquals(true, availability.resolve(ui, provider, false, noUpdate))
        assertEquals(false, availability.resolve(other, provider, false, noUpdate))
        assertEquals(false, availability.resolve(ui, CommitMessageProvider.Air, false, noUpdate))
        assertEquals(false, availability.resolve(ui, provider, true) { false })
        assertEquals(false, availability.resolve(ui, provider, false, noUpdate))
    }

    @Test
    fun `unchecked Air generation requires native availability and leaves the real inclusion untouched`() {
        val empty = emptyList<Any>()
        val inclusion = mapOf("getIncludedChanges" to empty, "getIncludedUnversionedFiles" to empty)
        val ui = testProxy<CommitWorkflowUi>(inclusion)
        assertTrue(AirCommitSelectionAvailability.canGenerate(false, ui) { "AVAILABLE" })
        assertFalse(AirCommitSelectionAvailability.canGenerate(false, ui) { "UNKNOWN" })
        assertFalse(AirCommitSelectionAvailability.canGenerate(false, ui) { null })
        for (setup in listOf("NO_AGENT", "MANUAL_AGENT_UNAVAILABLE")) {
            assertFalse(AirCommitSelectionAvailability.canGenerate(false, ui) { setup })
        }
        assertEquals(empty, ui.getIncludedChanges())

        val selectedChanges = testProxy<CommitWorkflowUi>(inclusion + ("getIncludedChanges" to listOf(Any())))
        assertFalse(
            AirCommitSelectionAvailability.canGenerate(false, selectedChanges) {
                error("A disabled action with an already included change must remain unavailable")
            },
        )

        val selected = inclusion + ("getIncludedUnversionedFiles" to listOf(testProxy<FilePath>()))
        val checkedUi = testProxy<CommitWorkflowUi>(selected)
        assertFalse(
            AirCommitSelectionAvailability.canGenerate(false, checkedUi) {
                error("Air already evaluated the actual checked selection")
            },
        )
    }

    @Test
    fun `creates AI action event with toolbar place input event and isolated presentation`() {
        withDataManagerApplication {
            val action = TestAction("Generate Commit Message")
            val inputEvent = testInputEvent()

            val context = AiCommitMessageActionInvocationContextFactory.createDataContext(
                testProxy(),
                testProxy(),
                testWorkflowUi(TestCommitMessageTextAccessor()),
            )
            val event = requireNotNull(
                AiCommitMessageActionInvocationContextFactory.createDispatchEvent(
                    AiCommitMessageActionReference(action, "Vcs.LLMCommitMessageAction"),
                    context,
                    inputEvent,
                ),
            )

            assertSame(context, event.dataContext)
            assertEquals(ActionPlaces.CHANGES_VIEW_TOOLBAR, event.place)
            assertSame(inputEvent, event.inputEvent)
            assertFalse(action.templatePresentation === event.presentation)

            event.presentation.text = "Mutated Presentation"
            assertEquals("Generate Commit Message", action.templatePresentation.text)
        }
    }

    @Test
    fun `rebinds a detached toolbar to the current commit control after selection preparation`() {
        withDataManagerApplication {
            val project = testProxy<Project>()
            val handler = testProxy<CommitWorkflowHandler>()
            val document = DocumentImpl("draft")
            val control = TestCommitMessageControl(document)
            val ui = testWorkflowUi(control)
            val toolbar = TestToolbar()
            val click = testInputEvent(toolbar)
            val parent = testDataContext(PlatformCoreDataKeys.CONTEXT_COMPONENT to toolbar)
            val context = AiCommitMessageActionInvocationContextFactory.createDataContext(project, handler, ui, parent)
            toolbar.attached = false

            val event = requireNotNull(
                AiCommitMessageActionInvocationContextFactory.createDispatchEvent(
                    AiCommitMessageActionReference(TestAction("Generate"), "copilot.git.commit.button"),
                    context,
                    click,
                ),
            )

            assertSame(control, event.getData(PlatformCoreDataKeys.CONTEXT_COMPONENT))
            assertNull(event.inputEvent)
            assertSame(project, event.project)
            assertSame(ui, event.getData(VcsDataKeys.COMMIT_WORKFLOW_UI))
            assertSame(handler, event.getData(VcsDataKeys.COMMIT_WORKFLOW_HANDLER))
            assertSame(control, event.getData(VcsDataKeys.COMMIT_MESSAGE_CONTROL))
            assertSame(document, event.getData(VcsDataKeys.COMMIT_MESSAGE_DOCUMENT))
        }
    }

    @Test
    fun `stops before dispatch when the toolbar and commit UI are no longer showing`() {
        withDataManagerApplication {
            val parent = testDataContext(PlatformCoreDataKeys.CONTEXT_COMPONENT to JButton())
            val context = AiCommitMessageActionInvocationContextFactory.createDataContext(
                testProxy(),
                testProxy(),
                testWorkflowUi(TestCommitMessageTextAccessor()),
                parent,
            )

            val event = AiCommitMessageActionInvocationContextFactory.createDispatchEvent(
                AiCommitMessageActionReference(TestAction("Generate"), "copilot.git.commit.button"),
                context,
                null,
            )

            assertNull(event)
        }
    }

    @Test
    fun `adds commit workflow data to the AI action data context`() {
        val project = testProxy<Project>()
        val workflowHandler = testProxy<CommitWorkflowHandler>()
        val commitMessageUi = TestCommitMessageControl()
        val workflowUi = testWorkflowUi(commitMessageUi)
        val commitMessageDocument = DocumentImpl("initial commit message")
        val parentDataContext = testDataContext(VcsDataKeys.COMMIT_MESSAGE_DOCUMENT to commitMessageDocument)

        val data = AiCommitMessageActionInvocationContextFactory.collectData(
            project = project,
            workflowHandler = workflowHandler,
            workflowUi = workflowUi,
            parentDataContext = parentDataContext,
        )

        assertSame(project, data.project)
        assertSame(workflowHandler, data.workflowHandler)
        assertSame(workflowUi, data.workflowUi)
        assertSame(commitMessageUi, data.commitMessageControl)
        assertSame(commitMessageDocument, data.commitMessageDocument)
    }

    @Test
    fun `workflow data overrides stale parent data while preserving unrelated parent keys`() {
        withDataManagerApplication {
            val currentProject = testProxy<Project>()
            val currentWorkflowHandler = testProxy<CommitWorkflowHandler>()
            val currentWorkflowUi = testWorkflowUi(TestCommitMessageTextAccessor())
            val staleProject = testProxy<Project>()
            val staleWorkflowHandler = testProxy<CommitWorkflowHandler>()
            val staleWorkflowUi = testWorkflowUi(TestCommitMessageTextAccessor())
            val customKey = DataKey.create<String>("aicommitall.test.parent")
            val parentDataContext = testDataContext(
                CommonDataKeys.PROJECT to staleProject,
                VcsDataKeys.COMMIT_WORKFLOW_HANDLER to staleWorkflowHandler,
                VcsDataKeys.COMMIT_WORKFLOW_UI to staleWorkflowUi,
                customKey to "parent value",
            )

            val dataContext = AiCommitMessageActionInvocationContextFactory.createDataContext(
                project = currentProject,
                workflowHandler = currentWorkflowHandler,
                workflowUi = currentWorkflowUi,
                parentDataContext = parentDataContext,
            )

            assertSame(currentProject, dataContext.getData(CommonDataKeys.PROJECT))
            assertSame(currentWorkflowHandler, dataContext.getData(VcsDataKeys.COMMIT_WORKFLOW_HANDLER))
            assertSame(currentWorkflowUi, dataContext.getData(VcsDataKeys.COMMIT_WORKFLOW_UI))
            assertEquals("parent value", dataContext.getData(customKey))
        }
    }

    @Test
    fun `preserves parent commit message control when workflow UI has only the public text accessor`() {
        val parentCommitMessageControl = TestCommitMessageControl()
        val parentDataContext = testDataContext(VcsDataKeys.COMMIT_MESSAGE_CONTROL to parentCommitMessageControl)

        val data = AiCommitMessageActionInvocationContextFactory.collectData(
            project = testProxy(),
            workflowHandler = testProxy(),
            workflowUi = testWorkflowUi(TestCommitMessageTextAccessor()),
            parentDataContext = parentDataContext,
        )

        assertSame(parentCommitMessageControl, data.commitMessageControl)
    }

    @Test
    fun `omits optional commit message keys when workflow UI and parent context cannot provide them`() {
        withDataManagerApplication {
            val dataContext = AiCommitMessageActionInvocationContextFactory.createDataContext(
                project = testProxy(),
                workflowHandler = testProxy(),
                workflowUi = testWorkflowUi(TestCommitMessageTextAccessor()),
            )

            assertNull(dataContext.getData(VcsDataKeys.COMMIT_MESSAGE_CONTROL))
            assertNull(dataContext.getData(VcsDataKeys.COMMIT_MESSAGE_DOCUMENT))
        }
    }

    @Test
    fun `uses commit message UI editor document when available`() {
        val commitMessageDocument = DocumentImpl("generated message")

        val data = AiCommitMessageActionInvocationContextFactory.collectData(
            project = testProxy(),
            workflowHandler = testProxy(),
            workflowUi = testWorkflowUi(TestCommitMessageControl(commitMessageDocument)),
        )

        assertSame(commitMessageDocument, data.commitMessageDocument)
    }

    private class TestAction(text: String) : AnAction(text) {
        override fun actionPerformed(event: AnActionEvent) = Unit
    }

    private class TestToolbar : JButton() {
        var attached = true
        override fun isShowing(): Boolean = attached
    }

    private class TestCommitMessageControl :
        javax.swing.JPanel,
        CommitMessageUi,
        CommitMessageI {
        constructor() : super()

        override fun isShowing(): Boolean = true

        constructor(document: DocumentImpl) : super() {
            testEditorField = TestEditorField(document)
        }

        private var text = ""
        private var testEditorField: TestEditorField? = null

        override fun getText(): String = text

        override fun setText(text: String?) {
            this.text = text.orEmpty()
        }

        override fun setCommitMessage(commitMessage: String) {
            text = commitMessage
        }

        override fun focus() = Unit

        override fun startLoading() = Unit

        override fun stopLoading() = Unit

        fun getEditorField(): TestEditorField? = testEditorField
    }

    private class TestEditorField(private val document: DocumentImpl) {
        fun getDocument(): DocumentImpl = document
    }

    private class TestCommitMessageTextAccessor : CommitMessageUi {
        private var text = ""

        override fun getText(): String = text

        override fun setText(text: String?) {
            this.text = text.orEmpty()
        }

        override fun focus() = Unit

        override fun startLoading() = Unit

        override fun stopLoading() = Unit
    }

    private fun testWorkflowUi(commitMessageUi: CommitMessageUi): CommitWorkflowUi = testProxy(
        answers = mapOf(
            "getCommitMessageUi" to commitMessageUi,
        ),
    )

    private inline fun <reified T : Any> testProxy(
        answers: Map<String, Any?> = emptyMap(),
        services: Map<Class<*>, Any> = emptyMap(),
    ): T = Proxy.newProxyInstance(
        T::class.java.classLoader,
        arrayOf(T::class.java),
    ) { proxy, method, arguments ->
        when (method.name) {
            "getService" -> services[arguments?.firstOrNull()]
            "toString" -> "Test ${T::class.java.simpleName}"
            "hashCode" -> System.identityHashCode(proxy)
            "equals" -> proxy === arguments?.firstOrNull()
            else -> answers[method.name] ?: method.defaultReturnValue()
        }
    } as T

    private fun testDataContext(vararg values: Pair<DataKey<*>, Any>): DataContext {
        val data = values.associate { (key, value) -> key.name to value }
        return DataContext { dataId -> data[dataId] }
    }

    private fun testInputEvent(source: JButton = TestToolbar()): MouseEvent = MouseEvent(
        source,
        MouseEvent.MOUSE_CLICKED,
        0L,
        0,
        1,
        1,
        1,
        false,
    )

    private fun withDataManagerApplication(
        actions: Map<String, AnAction> = emptyMap(),
        settings: AiCommitAllSettings = AiCommitAllSettings(),
        candidates: AgentCommitMessageCandidateState? = null,
        isDispatchThread: () -> Boolean = { false },
        block: () -> Unit,
    ) {
        if (actions.isEmpty() && ApplicationManager.getApplication() != null) {
            block()
            return
        }

        val disposable = Disposer.newDisposable("Test application")
        ApplicationManager.setApplication(
            testApplication(
                dataManager = TestDataManager(),
                actionManager = TestActionManager(actions),
                settings = settings,
                candidates = candidates,
                isDispatchThread = isDispatchThread,
            ),
            disposable,
        )
        try {
            block()
        } finally {
            Disposer.dispose(disposable)
        }
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    private class TestDataManager : DataManager() {
        override fun getDataContext(): DataContext = DataContext.EMPTY_CONTEXT

        override fun getDataContextFromFocusAsync(): Promise<DataContext> {
            error("Focus data context is not needed for invocation context tests.")
        }

        override fun getDataContext(component: java.awt.Component): DataContext = DataContext { id ->
            component.takeIf { PlatformCoreDataKeys.CONTEXT_COMPONENT.name == id }
        }

        override fun getDataContext(
            component: java.awt.Component,
            x: Int,
            y: Int,
        ): DataContext = DataContext.EMPTY_CONTEXT

        override fun getCustomizedData(
            dataId: String,
            dataContext: DataContext,
            dataProvider: DataProvider,
        ): Any? = dataProvider.getData(dataId) ?: runCatching { dataContext.getData(dataId) }.getOrNull()

        override fun customizeDataContext(
            dataContext: DataContext,
            dataSource: Any,
        ): DataContext {
            if (dataSource is DataSnapshotProvider) {
                val data = mutableMapOf<String, Any?>()
                dataSource.dataSnapshot(MapDataSink(data))
                return DataContext { dataId ->
                    if (data.containsKey(dataId)) {
                        data[dataId]
                    } else {
                        runCatching { dataContext.getData(dataId) }.getOrNull()
                    }
                }
            }

            val dataProvider = dataSource as DataProvider
            return DataContext { dataId -> getCustomizedData(dataId, dataContext, dataProvider) }
        }

        override fun <T : Any> saveInDataContext(
            dataContext: DataContext?,
            key: Key<T>,
            data: T?,
        ) = Unit

        override fun <T : Any> loadFromDataContext(
            dataContext: DataContext,
            key: Key<T>,
        ): T? = null
    }

    private class MapDataSink(
        private val values: MutableMap<String, Any?>,
    ) : DataSink {
        override fun <T : Any> set(
            key: DataKey<T>,
            data: T?,
        ) {
            values[key.name] = data
        }

        override fun <T : Any> setNull(key: DataKey<T>) {
            values[key.name] = null
        }

        override fun <T : Any> lazy(
            key: DataKey<T>,
            data: () -> T?,
        ) {
            values[key.name] = data()
        }

        override fun <T : Any> lazyValue(
            key: DataKey<T>,
            data: (DataMap) -> T?,
        ) = Unit

        override fun <T : Any> lazyNull(key: DataKey<T>) {
            values[key.name] = null
        }

        override fun uiDataSnapshot(provider: UiDataProvider) = Unit

        override fun dataSnapshot(provider: DataSnapshotProvider) {
            provider.dataSnapshot(this)
        }

        override fun uiDataSnapshot(provider: DataProvider) = Unit
    }

    @Suppress("OVERRIDE_DEPRECATION")
    internal class TestActionManager(private val actions: Map<String, AnAction> = emptyMap()) : ActionManager() {
        override fun createActionPopupMenu(
            place: String,
            group: ActionGroup,
        ): ActionPopupMenu = error("Action popup menus are not needed for invocation context tests.")

        override fun createActionToolbar(
            place: String,
            group: ActionGroup,
            horizontal: Boolean,
        ): ActionToolbar = error("Action toolbars are not needed for invocation context tests.")

        override fun getAction(actionId: String): AnAction? = actions[actionId]

        override fun getId(action: AnAction): String? = actions.entries.firstOrNull { it.value === action }?.key

        override fun registerAction(
            actionId: String,
            action: AnAction,
        ) = Unit

        override fun registerAction(
            actionId: String,
            action: AnAction,
            pluginId: PluginId?,
        ) = Unit

        override fun unregisterAction(actionId: String) = Unit

        override fun replaceAction(
            actionId: String,
            newAction: AnAction,
        ) = Unit

        override fun getActionIds(idPrefix: String): Array<String> = emptyArray()

        override fun getActionIdList(idPrefix: String): List<String> = emptyList()

        override fun isGroup(actionId: String): Boolean = false

        override fun getActionOrStub(actionId: String): AnAction? = null

        override fun addTimerListener(listener: TimerListener) = Unit

        override fun removeTimerListener(listener: TimerListener) = Unit

        override fun tryToExecute(
            action: AnAction,
            inputEvent: java.awt.event.InputEvent?,
            contextComponent: java.awt.Component?,
            place: String?,
            now: Boolean,
        ): ActionCallback = ActionCallback.DONE

        override fun getKeyboardShortcut(actionId: String): KeyboardShortcut? = null
    }

    @Suppress("OVERRIDE_DEPRECATION")
    private object TestActionsCollector : ActionsCollector() {
        override fun record(actionId: String?, input: InputEvent?, context: Class<*>) = Unit
        override fun record(project: Project?, action: AnAction?, event: AnActionEvent?, language: Language?) = Unit
        override fun onActionConfiguredByActionId(action: AnAction, actionId: String) = Unit
        override fun recordUpdate(action: AnAction, event: AnActionEvent, duration: Long) = Unit
    }

    private fun testApplication(
        dataManager: DataManager,
        actionManager: ActionManager,
        settings: AiCommitAllSettings,
        candidates: AgentCommitMessageCandidateState?,
        isDispatchThread: () -> Boolean,
    ): Application {
        val services = mapOf(
            AgentCommitMessageCandidateState::class.java to candidates,
            AiCommitMessageActionDiscoveryService::class.java to AiCommitMessageActionDiscoveryService(),
            ActionsCollector::class.java to TestActionsCollector,
            AiCommitAllSettings::class.java to settings,
            DataManager::class.java to dataManager,
            ActionManager::class.java to actionManager,
        )
        return Proxy.newProxyInstance(
            Application::class.java.classLoader,
            arrayOf(Application::class.java),
        ) { proxy, method, arguments ->
            when (method.name) {
                "getService", "getServiceIfCreated" -> services[arguments?.firstOrNull()]
                "isDispatchThread" -> isDispatchThread()
                "isUnitTestMode", "isHeadlessEnvironment" -> true
                "toString" -> "Test Application"
                "hashCode" -> System.identityHashCode(proxy)
                "equals" -> proxy === arguments?.firstOrNull()
                else -> method.defaultReturnValue()
            }
        } as Application
    }

    private fun java.lang.reflect.Method.defaultReturnValue(): Any? = when (returnType) {
        java.lang.Boolean.TYPE -> false
        java.lang.Integer.TYPE -> 0
        java.lang.Long.TYPE -> 0L
        java.lang.Float.TYPE -> 0f
        java.lang.Double.TYPE -> 0.0
        java.lang.Void.TYPE -> null
        else -> null
    }
}
