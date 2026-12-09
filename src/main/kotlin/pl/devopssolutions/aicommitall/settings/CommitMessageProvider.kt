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
package pl.devopssolutions.aicommitall.settings

internal enum class CommitMessageProvider(val actionId: String?, private val label: String) {
    Automatic(null, "Automatic"),
    Air("Air.Vcs.GenerateCommitMessage", "Air"),
    Assistant("Vcs.LLMCommitMessageAction", "JetBrains AI Assistant"),
    Copilot("copilot.git.commit.button", "GitHub Copilot"),
    ;

    fun candidates(): List<CommitMessageProvider> = when (this) {
        Automatic -> listOf(Air, Assistant, Copilot)
        else -> listOf(this)
    }

    override fun toString(): String = label
}
