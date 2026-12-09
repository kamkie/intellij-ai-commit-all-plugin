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
import kotlin.test.assertEquals
import kotlin.test.assertIs

internal class ProviderCompletionEvidenceTest {
    @Test
    fun `loss of document observation is distinct from a user edit`() {
        val result = AiGenerationCompletionObserver().awaitCompletion(
            snapshot = AiCommitMessageSnapshot("original"),
            messageReader = AiCommitMessageReader { "draft" },
            runningSignal = AiGenerationRunningSignal { AiGenerationRunningState.NotRunning },
            userEditSignal = ActiveCommitMessageUserEditSignal.Unobservable,
        )
        assertEquals(AiGenerationCompletionResult.NoCompletionSignal("draft"), result)
    }

    @Test
    fun `successful provider write can independently confirm an identical final draft`() {
        val edits = object : AiGenerationUserEditSignal {
            override fun isUserEdited() = false
            override fun hasConfirmedSuccessWrite() = true
        }
        val result = AiGenerationCompletionObserver().awaitCompletion(
            snapshot = AiCommitMessageSnapshot("same"),
            messageReader = AiCommitMessageReader { "same" },
            runningSignal = AiGenerationRunningSignal { AiGenerationRunningState.NotRunning },
            userEditSignal = edits,
        )
        val completed = assertIs<AiGenerationCompletionResult.Completed>(result)
        assertEquals(AiGenerationCompletionEvidence.ProviderWroteIdenticalMessage, completed.evidence)
    }
}
