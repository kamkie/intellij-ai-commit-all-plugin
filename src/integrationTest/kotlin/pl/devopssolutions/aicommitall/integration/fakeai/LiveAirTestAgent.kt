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
package pl.devopssolutions.aicommitall.integration.fakeai

import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.Project
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import java.nio.file.Path
import kotlin.coroutines.Continuation
import kotlin.coroutines.intrinsics.suspendCoroutineUninterceptedOrReturn

/** Probe the same setup gate as Air's one-shot generator in the opt-in IDEA 263 test. */
object LiveAirTestAgent {
    @JvmStatic
    fun ready(project: Project): Boolean {
        val action = ActionManager.getInstance().getAction("Air.Vcs.GenerateCommitMessage") ?: return false
        val loader = action.javaClass.classLoader
        val app = ApplicationManager.getApplication()
        val settings = app.getService(loader.loadClass("com.intellij.air.settings.AgentCommitMessageAgentSettings"))
        val state = (settings.javaClass.getMethod("getStateFlow").invoke(settings) as StateFlow<*>).value ?: return false
        val routeType = loader.loadClass("com.intellij.air.shared.session.AgentLaunchRoute")
        val routes = if (state.javaClass.getField("autoPick").getBoolean(state)) {
            val catalogType = loader.loadClass("com.intellij.air.backend.session.runtime.service.AgentBackendCatalogSnapshots")
            val catalog = app.getService(catalogType)
            val advertised = catalogType.getMethod("availablePromptRoutes", Set::class.java).invoke(catalog, emptySet<Any>()) as List<*>
            advertised.filterNotNull().filter { route ->
                route.routeField("getInteractionSurfaceId") == "native" && route.routeField("getTargetId").startsWith("acp.v1.")
            }
        } else {
            val profile = state.javaClass.getMethod("getManualLaunchProfile").invoke(state) ?: return false
            listOf(
                routeType.constructors.single { it.parameterCount == 4 }.newInstance(
                    profile.routeField("getAgentId"),
                    profile.routeField("getLaunchTargetId"),
                    profile.routeField("getInteractionSurfaceId"),
                    null,
                ),
            )
        }
        val api = loader.loadClass("com.intellij.air.backend.session.api.AgentOneShotAgentSetupService")
        val service = app.getService(api)
        val probe = api.getMethod("needsSetup", routeType, Path::class.java, Continuation::class.java)
        val directory = Path.of(requireNotNull(project.basePath))
        return runBlocking {
            routes.any { route ->
                !suspendCoroutineUninterceptedOrReturn<Boolean> { completion ->
                    probe.invoke(service, route, directory, completion)
                }
            }
        }
    }

    // Kotlin's inline route IDs generate mangled JVM getter names.
    private fun Any.routeField(name: String): String = requireNotNull(
        javaClass.methods.single { it.name.substringBefore('-') == name }.invoke(this) as? String,
    ) { "Select a specific agent, launch target and interaction surface in the Air test profile." }
}
