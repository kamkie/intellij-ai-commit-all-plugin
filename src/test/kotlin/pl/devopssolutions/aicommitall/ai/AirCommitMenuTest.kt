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

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import pl.devopssolutions.aicommitall.ai.AirCommitProfileProviderTest.Effort
import pl.devopssolutions.aicommitall.ai.AirCommitProfileProviderTest.Fixture
import pl.devopssolutions.aicommitall.ai.AirCommitProfileProviderTest.Hit
import pl.devopssolutions.aicommitall.ai.AirCommitProfileProviderTest.LaunchBlocked
import pl.devopssolutions.aicommitall.ai.AirCommitProfileProviderTest.Miss
import pl.devopssolutions.aicommitall.ai.AirCommitProfileProviderTest.Route
import pl.devopssolutions.aicommitall.ai.AirCommitProfileProviderTest.Snapshot
import pl.devopssolutions.aicommitall.ai.AirCommitProfileProviderTest.State
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

internal class AirCommitMenuTest {
    @Test
    fun `missing and blocked native menus defer to the configured terminal model`() = runBlocking {
        for (blocked in listOf(Miss, LaunchBlocked, null)) {
            val fixture = Fixture()
            fixture.routes = listOf(Route("team-agent"), Route("claude", "terminal"))
            fixture.optionalResult = { route, _ -> if (route.surface == "native") blocked else Miss }
            val profile = requireNotNull(fixture.choose().stateFlow.value.getManualLaunchProfile())
            assertEquals("terminal", profile.get("interactionSurfaceId").asString)
            assertNull(profile.get("generationPreferences"))
            assertEquals(listOf("team-agent", "claude"), fixture.queried)
        }
    }

    @Test
    fun `model-specific effort controls override general effort reported by the harness`() = runBlocking {
        for ((supported, expected) in listOf(setOf(Effort.HIGH) to "claude", null to "codex")) {
            val fixture = Fixture()
            fixture.optionalResult = { route, _ ->
                if (route.agent == "codex") {
                    Hit(Snapshot("gpt-6-luna", supported = supported))
                } else {
                    Hit(Snapshot(null, true))
                }
            }
            val selected = requireNotNull(fixture.choose().stateFlow.value.getManualLaunchProfile())
            assertEquals(expected, selected.get("agentId").asString)
        }
    }

    @Test
    fun `unknown route families and missing setup services are skipped before model lookup`() = runBlocking {
        val fixture = Fixture()
        fixture.routes = listOf(
            Route("codex", target = "cloud"),
            Route("unknown", "terminal"),
            Route("unregistered", "terminal", hasOneShot = false),
            Route("claude"),
        )
        fixture.setupServiceAvailable = false
        assertFailsWith<CancellationException> { fixture.choose() }
        assertTrue(fixture.queried.isEmpty())
    }

    @Test
    fun `directory and agent option stay scoped to the explicit route`() = runBlocking {
        val fixture = Fixture()
        val route = AirCommitRoute("claude", "acp.v1.claude", "native")
        val profile = AirCommitSelection(route, "pinned", false).profile(null)
        profile.addProperty("agentOptionId", "team")
        fixture.settings.stateFlow.value = State(false, profile.toString())
        val options = mutableListOf<String?>()
        fixture.optionalResult = { _, option ->
            options.add(option)
            Miss
        }
        assertEquals(profile, fixture.choose().stateFlow.value.getManualLaunchProfile())
        assertEquals("team", options.single())
        fixture.directory = null
        assertEquals(profile, fixture.choose().stateFlow.value.getManualLaunchProfile())
        fixture.settings.stateFlow.value = State(true, null)
        assertFailsWith<CancellationException> { fixture.choose() }
        assertEquals("team", options.single())
    }

    @Test
    fun `unreadable and incomplete stored profiles never disclose changes to the default route`() = runBlocking {
        val fixture = Fixture()
        val profiles = listOf(
            "{}",
            """{"agentId":"claude"}""",
            """{"agentId":"claude","launchTargetId":"acp.v1.claude"}""",
        )
        for (encoded in profiles) {
            fixture.settings.stateFlow.value = State(false, encoded)
            assertFailsWith<CancellationException> { fixture.choose() }
        }
        assertTrue(fixture.queried.isEmpty())
        val pinned = AirCommitSelection(AirCommitRoute("claude", "acp.v1.claude", "native"), "claude-opus", false)
        val profile = pinned.profile(null)
        profile.getAsJsonObject("generationPreferences").addProperty("reasoningEffort", "FUTURE")
        fixture.settings.stateFlow.value = State(false, profile.toString())
        assertFailsWith<CancellationException> { fixture.choose() }
        assertEquals(listOf("claude"), fixture.queried)
    }

    @Test
    fun `stale pinned routes do not match a different target or interaction surface on the same agent`() = runBlocking {
        val fixture = Fixture()
        val wrongTarget = AirCommitRoute("claude", "cloud", "native")
        val wrongSurface = AirCommitRoute("claude", "acp.v1.claude", "web")
        for (route in listOf(wrongTarget, wrongSurface)) {
            val encoded = AirCommitSelection(route, null, false).profile(null).toString()
            fixture.settings.stateFlow.value = State(false, encoded)
            assertFailsWith<CancellationException> { fixture.choose() }
        }
        assertTrue(fixture.queried.isEmpty())
    }
}
