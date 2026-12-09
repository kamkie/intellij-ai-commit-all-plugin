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

import com.intellij.openapi.actionSystem.ActionToolbar
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.vcs.VcsDataKeys
import com.intellij.openapi.vcs.ui.CommitMessage
import com.intellij.vcs.commit.CommitWorkflowUi
import java.lang.reflect.InvocationTargetException

/** Air's stock action has no per-event choice. Bind its native commit service to an invocation-local choice. */
internal object AirCommitRequest {
    private const val COMMIT = "com.intellij.air.vcs.commit."

    private const val BUNDLED_GENERATE_ARGUMENTS = 4

    fun action(native: AnAction, event: AnActionEvent, owner: CommitWorkflowUi): AnAction? {
        val project = event.project
        val message = event.getData(VcsDataKeys.COMMIT_MESSAGE_CONTROL) as? CommitMessage
        if (project == null || message == null) return null
        val loader = native.javaClass.classLoader
        return try {
            val type = loader.loadClass("${COMMIT}AgentCommitMessageGenerationService")
            val service = project.getService(type) ?: throw NoSuchElementException(type.name)
            val provider = AirCommitProfileProvider(
                project,
                service.supplier("routesProvider"),
                service.supplier("settingsProvider"),
                service.supplier("choiceProvider"),
            )
            val scoped = scopedService(service, provider::detachedChoice)
            val source = loader.loadClass("${COMMIT}AgentCommitMessageWorkflowSource")
                .getConstructor(CommitWorkflowUi::class.java).newInstance(owner)
            val kindMethod = native.javaClass.declaredMethods.single {
                it.name == "commitUiKind" && it.parameterCount == 2
            }
            kindMethod.isAccessible = true
            val kind = kindMethod.invoke(native, event, source)
            val generate = scoped.javaClass.methods.single {
                it.name == "generateOrCancel" && it.parameterCount in BUNDLED_GENERATE_ARGUMENTS..5
            }
            object : DumbAwareAction() {
                override fun actionPerformed(e: AnActionEvent) {
                    val toolbar = e.inputEvent?.component?.let(ActionToolbar::findToolbarBy)
                    val arguments = arrayOf(source, message, toolbar, kind)
                    try {
                        if (generate.parameterCount == BUNDLED_GENERATE_ARGUMENTS) {
                            generate.invoke(scoped, *arguments)
                        } else {
                            val scope = e.javaClass.getMethod("getCoroutineScope").invoke(e)
                            generate.invoke(scoped, *arguments, scope)
                        }
                    } catch (failure: InvocationTargetException) {
                        throw failure.targetException
                    }
                }
            }
        } catch (failure: ReflectiveOperationException) {
            unavailable(failure)
        } catch (failure: NoSuchElementException) {
            unavailable(failure)
        }
    }

    private fun unavailable(failure: Exception): AnAction? {
        Logger.getInstance(AirCommitRequest::class.java)
            .warn("Air does not expose a compatible per-request commit profile", failure)
        return null
    }

    @Suppress("UNCHECKED_CAST")
    private fun Any.supplier(name: String): suspend () -> Any = member(name) as suspend () -> Any

    // Both 263 service layouts share these constructor collaborators. Only the newer build adds sourceStateProvider.
    internal fun scopedService(service: Any, choice: suspend () -> Any): Any {
        val parts = listOf(
            "project", "scope", "generationState", "routesProvider", "settingsProvider", "choiceProvider",
            "contextProvider", "feedbackProvider", "telemetry", "settingsPopupRequest", "oneShotProvider",
        )
        val constructor = service.javaClass.constructors.single {
            !it.isSynthetic && it.parameterCount in parts.size..(parts.size + 1)
        }
        val fields = if (constructor.parameterCount == parts.size) parts else parts + "sourceStateProvider"
        val arguments = fields.map { if (it == "choiceProvider") choice else service.member(it) }
        return constructor.newInstance(*arguments.toTypedArray())
    }

    private fun Any.member(name: String): Any? = javaClass.getDeclaredField(name).let {
        if (!it.trySetAccessible()) throw IllegalAccessException(name)
        it.get(this)
    }
}
