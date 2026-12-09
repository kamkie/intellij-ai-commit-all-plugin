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

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

internal class AirCommitSelectionTest {
    private val codex = AirCommitRoute("codex", "acp.codex", "native")
    private val claude = AirCommitRoute("claude", "acp.claude", "native")
    private val other = AirCommitRoute("other", "acp.other", "native")
    private val luna = AirCommitModel("gpt-6-luna", "GPT-6 Luna", true)
    private val haiku = AirCommitModel("claude-haiku-4-5", "Claude Haiku 4.5", false)

    @Test
    fun `ready Codex uses the advertised Luna and low effort`() = runBlocking {
        val queried = mutableListOf<AirCommitRoute>()
        val result = selectAirCommitProfile(listOf(claude, codex), null, claude.agent) {
            queried.add(it)
            listOf(luna)
        }
        assertEquals(listOf(codex), queried)
        assertEquals(AirCommitSelection(codex, luna.id, true), result)
    }

    @Test
    fun `unconfigured Codex falls back to the preferred ready harness before dispatch`() = runBlocking {
        val result = selectAirCommitProfile(listOf(other, codex, claude), null, claude.agent) {
            if (it == claude) listOf(haiku) else null
        }
        assertEquals(AirCommitSelection(claude, haiku.id, false), result)
    }

    @Test
    fun `an automatic Codex without the advertised Luna low pair leaves the diff for a ready fallback`() = runBlocking {
        val result = selectAirCommitProfile(listOf(codex, claude), null, null) {
            if (it == codex) listOf(luna.copy(lowEffort = false)) else listOf(haiku)
        }
        assertEquals(AirCommitSelection(claude, haiku.id, false), result)
    }

    @Test
    fun `automatic lone Codex sends nothing when its menu cannot confirm Luna at low effort`() = runBlocking {
        val expensive = AirCommitModel("gpt-6-astra", "GPT-6 Astra", true)
        val menus = listOf(null, emptyList(), listOf(expensive), listOf(luna.copy(lowEffort = false)))
        for (menu in menus) {
            assertNull(selectAirCommitProfile(listOf(codex), null, null) { menu })
        }
    }

    @Test
    fun `unreadable Codex menu leaves the diff for another configured harness`() = runBlocking {
        val result = selectAirCommitProfile(listOf(codex, other), null, null) {
            if (it == codex) null else listOf(AirCommitModel("vendor/default", "Vendor Custom", false))
        }
        assertEquals(AirCommitSelection(other, null, false), result)
    }

    @Test
    fun `explicit model and effort are preserved without modifying the stored profile`() {
        val pinnedModel = parseAirCommitProfile("""{"generationPreferences":{"modelId":"another"}}""")
        assertEquals(pinnedModel, AirCommitSelection(codex, luna.id, true).profile(pinnedModel))
        val explicit = """{"generationPreferences":{"modelId":"another","reasoningEffort":"HIGH"}}"""
        val profile = parseAirCommitProfile(explicit)
        val selected = AirCommitSelection(codex, luna.id, true).profile(profile)
        assertEquals(profile, selected)
        val routeOnly = parseAirCommitProfile("""{"generationPreferences":{"reasoningEffort":"MEDIUM"}}""")
        val inherited = AirCommitSelection(codex, luna.id, true).profile(routeOnly)
            .getAsJsonObject("generationPreferences")
        assertEquals("MEDIUM", inherited.get("reasoningEffort").asString)
        assertEquals(luna.id, inherited.get("modelId").asString)
        assertNull(routeOnly.getAsJsonObject("generationPreferences").get("modelId"))
    }

    @Test
    fun `another harness uses its advertised Flash model or keeps its configured model`() = runBlocking {
        val flash = AirCommitModel("vendor/gemini-3-flash", "Gemini Flash", false)
        val unrelated = AirCommitModel("vendor/flashlight", "Flashlight", false)
        suspend fun select(models: List<AirCommitModel>) = selectAirCommitProfile(listOf(other), null, null) { models }
        assertEquals(AirCommitSelection(other, flash.id, false), select(listOf(unrelated, flash)))
        assertEquals(AirCommitSelection(other, null, false), select(listOf(unrelated)))
    }

    @Test
    fun `an explicit route never falls back and automatic selection stops without a ready harness`() = runBlocking {
        assertNull(selectAirCommitProfile(listOf(codex), claude, null) { listOf(luna) })
        assertNull(selectAirCommitProfile(listOf(codex, claude), null, null) { null })
        assertEquals(
            AirCommitSelection(claude, haiku.id, false),
            selectAirCommitProfile(listOf(codex, claude), claude, null) { listOf(haiku) },
        )
    }
}
