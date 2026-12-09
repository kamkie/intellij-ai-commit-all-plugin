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

import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.Presentation
import pl.devopssolutions.aicommitall.settings.CommitMessageProvider
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

internal class AiCommitMessageActionDiscoveryServiceTest {
    private val providers = CommitMessageProvider.Automatic.candidates()

    @Test
    fun `automatic skips an enabled Air setup action and an explicit Air preference stays selected`() {
        val airOnly = discovery(listOf(CommitMessageProvider.Air))
        val discovery = discovery(listOf(CommitMessageProvider.Air, CommitMessageProvider.Copilot))
        for (candidate in listOf("AVAILABLE", "NO_AGENT", "MANUAL_AGENT_UNAVAILABLE", "UNKNOWN", null)) {
            val available: (AiCommitMessageActionReference) -> Boolean = { reference ->
                reference.canGenerate(Presentation(), null) { candidate }
            }
            val ready = candidate == "AVAILABLE"
            val expected = if (ready) CommitMessageProvider.Air else CommitMessageProvider.Copilot
            assertEquals(expected.actionId, discovery.find(CommitMessageProvider.Automatic, available)?.actionId)
            assertEquals(
                CommitMessageProvider.Air.actionId.takeIf { ready },
                airOnly.find(CommitMessageProvider.Automatic, available)?.actionId,
            )
            val explicit = discovery.find(CommitMessageProvider.Air, available)
            assertEquals(CommitMessageProvider.Air.actionId.takeIf { ready }, explicit?.actionId)
        }
    }

    @Test
    fun `automatic uses each standalone provider and prefers Air when all are installed`() {
        for (installed in providers.map(::listOf) + listOf(providers)) {
            val discovery = discovery(installed)
            assertEquals(installed.first().actionId, discovery.find(CommitMessageProvider.Automatic)?.actionId)
        }
    }

    @Test
    fun `automatic tries the next available action in this commit context`() {
        val discovery = discovery(providers)
        assertEquals(
            CommitMessageProvider.Assistant.actionId,
            discovery.find(CommitMessageProvider.Automatic) {
                it.actionId != CommitMessageProvider.Air.actionId
            }?.actionId,
        )
    }

    @Test
    fun `an explicit provider stays selected if disabled or removed`() {
        val discovery = discovery(listOf(CommitMessageProvider.Copilot))
        assertNull(discovery.find(CommitMessageProvider.Air))
        assertNull(discovery.find(CommitMessageProvider.Copilot) { false })
        assertNull(discovery(emptyList()).find(CommitMessageProvider.Automatic))
    }

    @Test
    fun `only compatible Assistant aliases are eligible for an explicit Assistant preference`() {
        val actions = listOf("Reword commit message", "Resolve conflict", "Write commit message").map { label ->
            object : AnAction(label) {
                override fun actionPerformed(event: AnActionEvent) = Unit
            }
        }
        val aliases = mapOf(
            "Vcs.LLMRewordCommitMessage" to actions[0],
            "Vcs.Conflict" to actions[1],
            "Vcs.Legacy" to actions[2],
        )
        val discovery = AiCommitMessageActionDiscovery(aliases::get) { aliases.keys.asSequence() }
        assertEquals("Vcs.Legacy", discovery.find(CommitMessageProvider.Assistant)?.actionId)
        assertNull(discovery.find(CommitMessageProvider.Copilot))
    }

    @Test
    fun `Assistant aliases require matching generation semantics and an available native action`() {
        val actions = mapOf(
            "Vcs.NotLLM" to "Browse commits",
            "Vcs.History" to "Commit message history",
            "Vcs.CommitMessage" to "View commit",
            "Vcs.Legacy" to "Suggest commit message",
            "Vcs.LLM.CommitMessage" to "AI",
        ).mapValues { (_, text) ->
            object : AnAction(text) {
                override fun actionPerformed(event: AnActionEvent) = Unit
            }
        }
        val aliases = sequenceOf("Vcs.Unregistered") + actions.keys.asSequence()
        val discovery = AiCommitMessageActionDiscovery(actions::get) { aliases }
        val checked = mutableListOf<String>()
        val selected = discovery.find(CommitMessageProvider.Assistant) { reference ->
            checked += reference.actionId
            reference.actionId != "Vcs.Legacy"
        }
        assertEquals(listOf("Vcs.Legacy", "Vcs.LLM.CommitMessage"), checked)
        assertEquals("Vcs.LLM.CommitMessage", selected?.actionId)
        assertEquals(false, selected?.canGenerate(null, null) { error("A missing presentation cannot generate") })
    }

    private fun discovery(installed: List<CommitMessageProvider>): AiCommitMessageActionDiscovery {
        val actions = installed.associate { provider ->
            provider.actionId to object : AnAction(provider.toString()) {
                override fun actionPerformed(event: AnActionEvent) = Unit
            }
        }
        return AiCommitMessageActionDiscovery(actions::get)
    }
}
