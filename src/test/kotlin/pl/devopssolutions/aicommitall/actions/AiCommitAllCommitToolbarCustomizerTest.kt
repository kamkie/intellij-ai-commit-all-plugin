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

import com.intellij.openapi.actionSystem.ActionGroup
import com.intellij.openapi.actionSystem.ActionPlaces
import com.intellij.openapi.actionSystem.ActionPopupMenu
import com.intellij.openapi.actionSystem.ActionToolbar
import com.intellij.openapi.actionSystem.ActionUiKind
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.DataContext
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.actionSystem.KeyboardShortcut
import com.intellij.openapi.actionSystem.Presentation
import com.intellij.openapi.actionSystem.TimerListener
import com.intellij.openapi.extensions.PluginId
import com.intellij.openapi.util.ActionCallback
import java.awt.Component
import java.awt.event.InputEvent
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

internal class AiCommitAllCommitToolbarCustomizerTest {
    @Test
    fun `registered but unavailable provider leaves the native action visible for this project`() {
        val native = TestAction()
        val manager = TestActionManager(mapOf(IDE_COMMIT_AND_PUSH_ACTION_ID to native))
        var usable = false
        val fallback = NativeCommitAndPushFallback(native) { usable }
        fun event() = AnActionEvent(
            DataContext.EMPTY_CONTEXT,
            Presentation(),
            ActionPlaces.CHANGES_VIEW_TOOLBAR,
            ActionUiKind.NONE,
            null,
            0,
            manager,
        )
        val signedOut = event()
        fallback.update(signedOut)
        assertTrue(signedOut.presentation.isEnabledAndVisible)
        usable = true
        val signedIn = event()
        fallback.update(signedIn)
        assertFalse(signedIn.presentation.isVisible)
    }

    @Test
    fun `customizer removes standard commit and push action from primary commit toolbar group`() {
        val commitAndPushAction = TestAction()
        val pluginAction = TestAction()
        val group = DefaultActionGroup(commitAndPushAction, pluginAction)
        val actionManager = TestActionManager(
            actions = mapOf(
                PRIMARY_COMMIT_ACTIONS_GROUP_ID to group,
                IDE_COMMIT_AND_PUSH_ACTION_ID to commitAndPushAction,
                AI_COMMIT_ALL_THREE_SECTION_ACTION_ID to pluginAction,
            ),
        )

        AiCommitAllCommitToolbarCustomizer.replaceNativeAction(actionManager, group)

        val children = group.getChildren(actionManager).toList()
        assertFalse(commitAndPushAction in children)
        assertContains(children, pluginAction)
        assertSame(commitAndPushAction, actionManager.getAction(IDE_COMMIT_AND_PUSH_ACTION_ID))
    }

    @Test
    fun `customizer removes standard commit and push child by action id`() {
        val registeredCommitAndPushAction = TestAction()
        val groupedCommitAndPushAction = TestAction()
        val pluginAction = TestAction()
        val group = DefaultActionGroup(groupedCommitAndPushAction, pluginAction)
        val actionManager = TestActionManager(
            actions = mapOf(
                PRIMARY_COMMIT_ACTIONS_GROUP_ID to group,
                IDE_COMMIT_AND_PUSH_ACTION_ID to registeredCommitAndPushAction,
                AI_COMMIT_ALL_THREE_SECTION_ACTION_ID to pluginAction,
            ),
            extraIds = mapOf(groupedCommitAndPushAction to IDE_COMMIT_AND_PUSH_ACTION_ID),
        )

        AiCommitAllCommitToolbarCustomizer.replaceNativeAction(actionManager, group)

        val children = group.getChildren(actionManager).toList()
        assertFalse(groupedCommitAndPushAction in children)
        assertContains(children, pluginAction)
        assertSame(registeredCommitAndPushAction, actionManager.getAction(IDE_COMMIT_AND_PUSH_ACTION_ID))
    }

    @Test
    fun `repeated project startup wraps the native action once and unload restores its original position`() {
        val before = TestAction()
        val native = TestAction()
        val after = TestAction()
        val manager = TestActionManager(mapOf(IDE_COMMIT_AND_PUSH_ACTION_ID to native))
        val group = DefaultActionGroup(before, native, after)
        val lifetime = NativeCommitToolbarLifetime()
        val fallback = requireNotNull(AiCommitAllCommitToolbarCustomizer.replaceNativeAction(manager, group))
        lifetime.restoreOnUnload(group, fallback)

        assertNull(AiCommitAllCommitToolbarCustomizer.replaceNativeAction(manager, group))
        assertEquals(listOf(before, fallback, after), group.getChildren(manager).toList())
        lifetime.dispose()
        assertEquals(listOf(before, native, after), group.getChildren(manager).toList())
    }

    @Test
    fun `native toolbar fallback respects the native presentation without a project or a visible native action`() {
        val manager = TestActionManager(emptyMap())
        val event = AnActionEvent(
            DataContext.EMPTY_CONTEXT,
            Presentation(),
            ActionPlaces.CHANGES_VIEW_TOOLBAR,
            ActionUiKind.NONE,
            null,
            0,
            manager,
        )
        NativeCommitAndPushFallback(TestAction()).update(event)
        assertTrue(event.presentation.isEnabledAndVisible)

        val nativeHidden = object : AnAction() {
            override fun update(event: AnActionEvent) {
                event.presentation.isEnabledAndVisible = false
            }

            override fun actionPerformed(event: AnActionEvent) = Unit
        }
        NativeCommitAndPushFallback(nativeHidden) { error("A hidden native action has no replacement") }.update(event)
        assertFalse(event.presentation.isVisible)
    }

    private class TestAction : AnAction() {
        override fun actionPerformed(event: AnActionEvent) = Unit
    }

    @Suppress("OVERRIDE_DEPRECATION")
    private class TestActionManager(
        private val actions: Map<String, AnAction>,
        private val extraIds: Map<AnAction, String> = emptyMap(),
    ) : com.intellij.openapi.actionSystem.ActionManager() {
        private val ids = actions.entries.associate { (id, action) -> action to id } + extraIds

        override fun createActionPopupMenu(
            place: String,
            group: ActionGroup,
        ): ActionPopupMenu = error("Not needed for toolbar customizer tests.")

        override fun createActionToolbar(
            place: String,
            group: ActionGroup,
            horizontal: Boolean,
        ): ActionToolbar = error("Not needed for toolbar customizer tests.")

        override fun getAction(actionId: String): AnAction? = actions[actionId]

        override fun getId(action: AnAction): String? = ids[action]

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

        override fun getActionIdList(idPrefix: String): MutableList<String> = mutableListOf()

        override fun isGroup(actionId: String): Boolean = actions[actionId] is ActionGroup

        override fun getActionOrStub(actionId: String): AnAction? = actions[actionId]

        override fun addTimerListener(listener: TimerListener) = Unit

        override fun removeTimerListener(listener: TimerListener) = Unit

        override fun tryToExecute(
            action: AnAction,
            inputEvent: InputEvent?,
            contextComponent: Component?,
            place: String?,
            now: Boolean,
        ): ActionCallback = ActionCallback.DONE

        override fun getKeyboardShortcut(actionId: String): KeyboardShortcut? = null
    }
}
