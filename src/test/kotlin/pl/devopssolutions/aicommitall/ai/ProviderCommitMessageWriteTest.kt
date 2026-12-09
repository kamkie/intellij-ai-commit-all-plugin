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

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

internal class ProviderCommitMessageWriteTest {
    private val copilot = "com.github.copilot.git.GitCommitGenerateAction"
    private val air = "com.intellij.air.vcs.commit.AgentCommitMessageAction"
    private val airDraft = "com.intellij.air.vcs.commit.CommitMessageDraftState"
    private val successCallback = copilot + "\$actionPerformed\$job\$1\$1"
    private val commitControl = "com.intellij.openapi.vcs.ui.CommitMessage"

    @Test
    fun `native writes must belong to the invoked action or its own Air draft`() {
        val writes = CommitMessageUserEditSignalFactory
        assertTrue(writes.isProviderWrite(copilot, frames(copilot to "actionPerformed")))
        assertTrue(writes.isProviderWrite(copilot, frames(successCallback to "invokeSuspend")))
        assertTrue(writes.isProviderWrite(air, frames(airDraft to "write")))
        assertFalse(writes.isProviderWrite(copilot, frames(airDraft to "write")))
        assertFalse(writes.isProviderWrite(air, frames(successCallback to "invokeSuspend")))
        assertFalse(writes.isProviderWrite(copilot, frames(commitControl to "setCommitMessage")))
    }

    @Test
    fun `positive Copilot evidence requires its exact success callback writing to the commit control`() {
        val writes = CommitMessageUserEditSignalFactory
        val setter = commitControl to "setCommitMessage"
        val success = successCallback to "invokeSuspend"
        assertTrue(writes.isCopilotSuccessWrite(frames(setter, success)))
        assertFalse(writes.isCopilotSuccessWrite(frames(setter, copilot to "actionPerformed")))
        assertFalse(writes.isCopilotSuccessWrite(frames(setter, successCallback to "invoke")))
        assertFalse(writes.isCopilotSuccessWrite(frames(commitControl to "getCommitMessage", success)))
        assertFalse(writes.isCopilotSuccessWrite(frames(success)))
    }

    private fun frames(vararg calls: Pair<String, String>): Array<StackTraceElement> {
        val trace = calls.map { (owner, method) -> StackTraceElement(owner, method, null, -1) }
        return trace.toTypedArray()
    }
}
