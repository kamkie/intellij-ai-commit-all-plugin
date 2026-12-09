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
import com.intellij.openapi.project.Project
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import java.lang.reflect.Proxy
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

internal class AirCommitProfileProviderTest {
    @Test
    fun `automatic request uses the menu and leaves the original choice untouched`() = runBlocking {
        val fixture = Fixture()
        val chosen = fixture.choose().stateFlow.value
        val profile = requireNotNull(chosen.getManualLaunchProfile())
        assertEquals("codex", profile.get("agentId").asString)
        val prefs = profile.getAsJsonObject("generationPreferences")
        assertEquals("gpt-6-luna", prefs.get("modelId").asString)
        assertEquals("LOW", prefs.get("reasoningEffort").asString)
        assertTrue(fixture.settings.stateFlow.value.autoPick)
        assertNull(fixture.settings.stateFlow.value.manualProfile)
    }

    @Test
    fun `unready Codex chooses Claude without sending a generation request`() = runBlocking {
        val fixture = Fixture()
        fixture.needsSetup = true
        val chosen = fixture.choose().stateFlow.value.getManualLaunchProfile()
        val prefs = requireNotNull(chosen).getAsJsonObject("generationPreferences")
        assertEquals("claude-haiku", prefs.get("modelId").asString)
        assertEquals(listOf("claude"), fixture.queried)
    }

    @Test
    fun `explicit unavailable Air route and missing optional setup service stop before a model query`() = runBlocking {
        val fixture = Fixture()
        fixture.settings.stateFlow.value = State(false, """{"agentId":"missing"}""")
        assertFailsWith<CancellationException> { fixture.choose() }
        fixture.settings.stateFlow.value = State(false, null)
        assertFailsWith<CancellationException> { fixture.choose() }
        fixture.settings.stateFlow.value = State(true, null)
        fixture.servicesAvailable = false
        assertFailsWith<CancellationException> { fixture.choose() }
        assertTrue(fixture.queried.isEmpty())
    }

    @Test
    fun `explicit Claude route retains its manually configured model`() = runBlocking {
        val fixture = Fixture()
        val selected = AirCommitSelection(AirCommitRoute("claude", "acp.v1.claude", "native"), "claude-opus", false)
        val saved = State(false, selected.profile(null).toString())
        fixture.settings.stateFlow.value = saved
        assertEquals(saved.getManualLaunchProfile(), fixture.choose().stateFlow.value.getManualLaunchProfile())
        assertEquals(listOf("claude"), fixture.queried)
    }

    @Test
    fun `explicit harness keeps its exact profile through setup or an unavailable model menu`() = runBlocking {
        val selected = AirCommitSelection(AirCommitRoute("codex", "acp.v1.codex", "native"), "pinned-model", false)
        val saved = State(false, selected.profile(null).toString())
        for (setup in listOf(true, false)) {
            val fixture = Fixture()
            fixture.settings.stateFlow.value = saved
            fixture.needsSetup = setup
            fixture.acpSignedOut = !setup
            val chosen = fixture.choose().stateFlow.value
            assertEquals(saved.getManualLaunchProfile(), chosen.getManualLaunchProfile())
            assertTrue("claude" !in fixture.queried)
        }
    }

    @Test
    fun `explicit profile survives a failed lookup while actual cancellation still stops the request`() = runBlocking {
        val fixture = Fixture()
        val selected = AirCommitSelection(AirCommitRoute("claude", "acp.v1.claude", "native"), "pinned-model", false)
        val saved = State(false, selected.profile(null).toString())
        fixture.settings.stateFlow.value = saved
        fixture.lookupFailure = IllegalStateException("Model menu unavailable")
        assertEquals(saved.getManualLaunchProfile(), fixture.choose().stateFlow.value.getManualLaunchProfile())
        fixture.lookupFailure = CancellationException("Commit cancelled")
        assertFailsWith<CancellationException> { fixture.choose() }
        assertEquals(listOf("claude", "claude"), fixture.queried)
    }

    @Test
    fun `Air owns explicit route types the plugin cannot classify`() = runBlocking {
        val fixture = Fixture()
        fixture.routes = listOf(Route("codex"), Route("team-agent", "custom"))
        val selected = AirCommitSelection(AirCommitRoute("team-agent", "terminal.team-agent", "custom"), null, false)
        val saved = State(false, selected.profile(null).toString())
        fixture.settings.stateFlow.value = saved
        assertEquals(saved.getManualLaunchProfile(), fixture.choose().stateFlow.value.getManualLaunchProfile())
        assertTrue(fixture.queried.isEmpty())
    }

    @Test
    fun `a provisioned ACP route with a sign-in-only empty menu yields to a ready terminal route`() = runBlocking {
        val fixture = Fixture()
        fixture.routes = listOf(Route("codex"), Route("claude"), Route("claude", "terminal"))
        fixture.needsSetup = true
        fixture.acpSignedOut = true
        val profile = requireNotNull(fixture.choose().stateFlow.value.getManualLaunchProfile())
        assertEquals("terminal", profile.get("interactionSurfaceId").asString)
        assertEquals("claude-haiku", profile.getAsJsonObject("generationPreferences").get("modelId").asString)
    }

    class State(@JvmField val autoPick: Boolean, @JvmField val manualProfile: String?) {
        fun getManualLaunchProfile(): JsonObject? {
            val parsed = manualProfile?.let(::parseAirCommitProfile) ?: return null
            val effort = parsed.getAsJsonObject("generationPreferences")?.get("reasoningEffort")?.asString
            return parsed.takeUnless { effort == "FUTURE" }
        }
    }

    class Settings {
        val stateFlow = MutableStateFlow(State(true, null))

        fun pickManual(profile: JsonObject) {
            stateFlow.value = State(false, profile.toString())
        }
    }

    class History(@JvmField val lastSuccessfulDefaultAgentId: String? = "claude") {
        val stateFlow = MutableStateFlow(this)
    }

    class Route(
        val agent: String,
        val surface: String = "native",
        private val target: String? = null,
        val hasOneShot: Boolean = true,
    ) {
        fun `getAgentId-inline`() = agent

        fun `getTargetId-inline`() = target ?: if (surface == "native") "acp.v1.$agent" else "terminal.$agent"

        fun `getInteractionSurfaceId-inline`() = surface
    }

    class Catalog(private val routes: List<Route>) {
        fun availablePromptRoutes(ignored: Set<String>): List<Route> = routes.filterNot { it.agent in ignored }
    }

    object Supports {
        fun find(route: Route): Any? = route.takeIf { it.surface == "terminal" && it.hasOneShot }
    }

    class Source private constructor() {
        companion object {
            private const val OWN: String = "own"
            fun `getOWN_CONFIGURATION-inline`() = OWN
        }
    }

    object Setup
    object Miss
    object LaunchBlocked
    class Hit(@JvmField val snapshot: Snapshot)
    class Snapshot(
        id: String?,
        @JvmField val modelChoicesAuthoritative: Boolean = id != null,
        supported: Set<Effort>? = emptySet(),
    ) {
        @JvmField val models = id?.let { listOf(Model(it, supported)) }.orEmpty()

        @JvmField val reportedReasoningEfforts = if (id == "gpt-6-luna") setOf(Effort.LOW) else null
    }

    enum class Effort { LOW, HIGH }

    class Model(@JvmField val id: String, @JvmField val supportedReasoningEfforts: Set<Effort>?) {
        @JvmField val displayName = id
    }

    class Fixture {
        val settings = Settings()
        val queried = mutableListOf<String>()
        var needsSetup = false
        var servicesAvailable = true
        val history = History(null)
        var directory: String? = "."
        var optionalResult: ((Route, String?) -> Any?)? = null
        var setupServiceAvailable = true
        var acpSignedOut = false
        var lookupFailure: Exception? = null
        var routes = listOf(Route("claude"), Route("codex"))
        private val project = Proxy.newProxyInstance(
            Project::class.java.classLoader,
            arrayOf(Project::class.java),
        ) { _, method, _ -> if (method.name == "getBasePath") directory else null } as Project

        suspend fun choose(): Settings {
            val provider = AirCommitProfileProvider(
                project,
                { Catalog(routes) },
                { history },
                { settings },
            ) { catalog, owner, path ->
                AirCommitModelMenu(catalog, owner, path, ::type) {
                    if (servicesAvailable && (it != Setup::class.java || setupServiceAvailable)) this else null
                }
            }
            return provider.detachedChoice() as Settings
        }

        suspend fun needsSetup(route: Route, directory: Path): Boolean {
            check(directory.toString() == ".")
            return route.agent == "codex" && needsSetup
        }

        suspend fun `lookupGenerationSettings-inline`(
            owner: Project,
            route: Route,
            directory: Path,
            source: String,
            option: String?,
        ): Any? {
            check(owner === project && directory.toString() == "." && source == "own")
            queried.add(route.agent)
            lookupFailure?.let { throw it }
            optionalResult?.let { return it(route, option) }
            val model = when {
                route.surface == "native" && acpSignedOut -> null
                route.agent == "codex" -> "gpt-6-luna"
                else -> "claude-haiku"
            }
            return Hit(Snapshot(model))
        }

        suspend fun `cliAvailability-inline`(agent: String): Boolean = agent == "claude"

        private fun type(name: String): Class<*> = when {
            name.endsWith("AgentPromptLaunchSupports") -> Supports::class.java
            name.endsWith("AgentTerminalOneShotPromptProvider") -> Route::class.java
            name.endsWith("AgentOneShotAgentSetupService") -> Setup::class.java
            name.endsWith("SourceId") -> Source::class.java
            else -> Fixture::class.java
        }
    }
}
