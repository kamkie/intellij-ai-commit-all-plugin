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

import com.google.gson.JsonObject
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.Project
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.StateFlow
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.nio.file.Path
import kotlin.coroutines.intrinsics.suspendCoroutineUninterceptedOrReturn

/** Air 263 reads the choice from inside the native generation job, before it prepares a one-shot request. */
internal class AirCommitProfileProvider(
    private val project: Project,
    private val routesProvider: suspend () -> Any,
    private val settingsProvider: suspend () -> Any,
    private val choiceProvider: suspend () -> Any,
    private val menuFor: (Any, Project, Path) -> AirCommitMenus = { catalog, owner, path ->
        AirCommitModelMenu(catalog, owner, path)
    },
) {
    suspend fun detachedChoice(): Any {
        val settings = choiceProvider()
        val state = settings.currentAirState()
        val manual = state.fieldValue("manualProfile") as? String
        val auto = state.fieldValue("autoPick") as Boolean
        val explicit = if (auto) {
            null
        } else {
            manual?.let(::parseAirCommitProfile)
                ?: unavailable("Air's selected commit profile is unavailable")
        }
        val catalog = routesProvider()
        val routes = (
            catalog.javaClass.getMethod("availablePromptRoutes", Set::class.java)
                .invoke(catalog, emptySet<Any>()) as List<*>
            ).filterNotNull().associateBy { route ->
            AirCommitRoute(
                route.routePart("getAgentId"),
                route.routePart("getTargetId"),
                route.routePart("getInteractionSurfaceId"),
            )
        }
        val explicitRoute = if (auto) {
            null
        } else {
            routes.keys.singleOrNull { it.matches(requireNotNull(explicit)) }
                ?: unavailable("Air's selected commit harness is unavailable")
        }
        val lastAgent = settingsProvider().currentAirState().fieldValue("lastSuccessfulDefaultAgentId") as? String
        val preferred = manual?.let(::parseAirCommitProfile)?.get("agentId")?.asString ?: lastAgent
        val menu = project.basePath?.let { menuFor(catalog, project, Path.of(it)) }
        val choice = selectAirCommitProfile(routes.keys, explicitRoute, preferred) { route ->
            val native = routes.getValue(route)
            if (explicit == null) {
                menu?.models(route, native, null)
            } else {
                explicitModels { menu?.models(route, native, explicit.get("agentOptionId")?.asString) }
            }
        } ?: unavailable("No ready Air commit profile matched. Automatic Codex requires GPT-6 Luna at low effort.")
        val localState = state.javaClass.getConstructor(Boolean::class.javaPrimitiveType, String::class.java)
            .newInstance(false, choice.profile(explicit).toString())
        val profile = localState.javaClass.getMethod("getManualLaunchProfile").invoke(localState)
            ?: unavailable("Air could not decode the commit profile")
        return settings.javaClass.getConstructor().newInstance().also { detached ->
            detached.javaClass.getMethod("pickManual", profile.javaClass).invoke(detached, profile)
        }
    }

    // Air owns errors from an explicit launch. Only the optional model lookup recovers from provider exceptions.
    @Suppress("TooGenericExceptionCaught")
    private suspend fun explicitModels(lookup: suspend () -> List<AirCommitModel>?): List<AirCommitModel>? = try {
        lookup()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        Logger.getInstance(AirCommitProfileProvider::class.java)
            .info("Air could not inspect the selected harness. Preserving its explicit commit profile.", failure)
        null
    }

    private fun AirCommitRoute.matches(profile: JsonObject): Boolean = agent == profile.get("agentId")?.asString &&
        target == profile.get("launchTargetId")?.asString && surface == profile.get("interactionSurfaceId")?.asString

    private fun Any.currentAirState(): Any {
        val flow = javaClass.getMethod("getStateFlow").invoke(this) as StateFlow<*>
        return requireNotNull(flow.value)
    }

    private fun Any.routePart(getter: String): String = javaClass.methods.single {
        it.name.startsWith("$getter-")
    }.invoke(this) as String

    private fun unavailable(reason: String): Nothing = throw CancellationException(reason)
}

internal fun interface AirCommitMenus {
    suspend fun models(route: AirCommitRoute, native: Any, agentOption: String?): List<AirCommitModel>?
}

/** Use the same route-specific settings lookup as Air's model menu. No diff is supplied to setup or catalog calls. */
internal class AirCommitModelMenu(
    catalog: Any,
    private val project: Project,
    private val directory: Path,
    private val type: (String) -> Class<*> = catalog.javaClass.classLoader::loadClass,
    private val service: (Class<*>) -> Any? = { ApplicationManager.getApplication().getService(it) },
) : AirCommitMenus {
    // The updated Air build moves session services out of the backend package.
    private val sessionPackage = catalog.javaClass.packageName.substringBefore(".runtime.service")
    override suspend fun models(route: AirCommitRoute, native: Any, agentOption: String?): List<AirCommitModel>? {
        val facts = service(type("$sessionPackage.runtime.service.AgentSessionRuntimeFacts"))
        if (facts == null || !isReady(route, native, facts)) return null
        val lookup = facts.javaClass.methods.single {
            it.name.startsWith("lookupGenerationSettings-") && it.parameterCount == LOOKUP_ARGUMENTS
        }
        val source = type("com.intellij.air.shared.session.AgentPromptGenerationSettingsSourceId")
            .getField("Companion").get(null)
        val own = source.javaClass.methods.single { it.name.startsWith("getOWN_CONFIGURATION-") }.invoke(source)
        val result = lookup.callSuspending(facts, project, native, directory, own, agentOption)
        return when (result?.javaClass?.simpleName) {
            "Hit" -> advertisedModels(requireNotNull(result.fieldValue("snapshot")))
            "Miss" -> if (route.surface == "terminal") emptyList() else null
            else -> null
        }
    }

    private suspend fun isReady(route: AirCommitRoute, native: Any, facts: Any): Boolean = when {
        route.surface == "native" && route.target.startsWith("acp.v1.") -> {
            val setup = service(type("$sessionPackage.api.AgentOneShotAgentSetupService"))
            val probe = setup?.javaClass?.methods?.single { it.name == "needsSetup" }
            setup != null && probe?.callSuspending(setup, native, directory) == false
        }

        route.surface == "terminal" -> {
            val supports = type("$sessionPackage.launch.AgentPromptLaunchSupports")
            val find = supports.getMethod("find", native.javaClass)
            val provider = find.invoke(supports.getField("INSTANCE").get(null), native)
            val available = facts.javaClass.methods.single { it.name.startsWith("cliAvailability-") }
            type("$sessionPackage.api.AgentTerminalOneShotPromptProvider").isInstance(provider) &&
                available.callSuspending(facts, route.agent) == true
        }

        else -> false
    }

    private fun advertisedModels(snapshot: Any): List<AirCommitModel>? {
        val models = snapshot.fieldValue("models") as List<*>
        // ACP can return this partial snapshot when its agent still requires sign-in.
        if (models.isEmpty() && snapshot.fieldValue("modelChoicesAuthoritative") != true) return null
        val efforts = (snapshot.fieldValue("reportedReasoningEfforts") as? Set<*>).orEmpty()
        return models.filterNotNull().map { model ->
            val supported = (model.fieldValue("supportedReasoningEfforts") as? Set<*>).orEmpty()
            AirCommitModel(
                model.fieldValue("id") as String,
                model.fieldValue("displayName") as String,
                supported.ifEmpty { efforts }.any { (it as? Enum<*>)?.name == "LOW" },
            )
        }
    }
}

private const val LOOKUP_ARGUMENTS = 6

private fun Any.fieldValue(name: String): Any? = javaClass.getField(name).get(this)

private suspend fun Method.callSuspending(
    receiver: Any,
    vararg arguments: Any?,
): Any? = suspendCoroutineUninterceptedOrReturn { continuation ->
    try {
        invoke(receiver, *arguments, continuation)
    } catch (failure: InvocationTargetException) {
        throw failure.targetException
    }
}
