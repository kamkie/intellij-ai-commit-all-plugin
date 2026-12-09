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

import kotlinx.coroutines.Job
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

internal class ProviderGenerationRunTest {
    @Test
    fun `a synchronous provider write binds the exact job before dispatch returns`() {
        var current: Job? = null
        val prepared = requireNotNull(ProviderGenerationRun.captureIdleJob { current })
        assertFalse(prepared.ownsRequest())
        val original = Job()
        current = original
        assertTrue(prepared.ownsRequest())
        original.complete()
        current = null
        assertEquals(AiGenerationRunningState.NotRunning, prepared.afterDispatch().state())
        assertFalse(prepared.ownsRequest())
    }

    @Test
    fun `repeated inline writes keep ownership before dispatch and can complete before native cleanup`() {
        var current: Job? = null
        val prepared = requireNotNull(ProviderGenerationRun.captureIdleJob { current })
        val job = Job()
        current = job
        assertTrue(prepared.ownsRequest())
        assertTrue(prepared.ownsRequest())
        val signal = prepared.afterDispatch()
        job.complete()
        assertEquals(AiGenerationRunningState.NotRunning, signal.state())
        current = null
        assertFalse(prepared.ownsRequest())
        assertEquals(AiGenerationRunningState.NotRunning, signal.state())
    }

    @Test
    fun `replacing the inline writer job before dispatch returns rejects the invocation`() {
        var current: Job? = null
        val prepared = requireNotNull(ProviderGenerationRun.captureIdleJob { current })
        current = Job()
        assertTrue(prepared.ownsRequest())
        current = Job()
        assertEquals(AiGenerationRunningState.Unavailable, prepared.afterDispatch().state())
        assertFalse(prepared.ownsRequest())
    }

    @Test
    fun `only a fresh job for this owner authorizes its own edits and completion`() {
        var current: Job? = null
        val prepared = requireNotNull(ProviderGenerationRun.captureIdleJob { current })
        val job = Job()
        current = job
        assertNull(ProviderGenerationRun.captureIdleJob { current })
        val observed = prepared.afterDispatch()
        assertTrue(prepared.ownsRequest())
        assertEquals(AiGenerationRunningState.Running, observed.state())
        job.complete()
        current = null
        assertFalse(prepared.ownsRequest())
        assertEquals(AiGenerationRunningState.NotRunning, observed.state())
        current = Job()
        assertEquals(AiGenerationRunningState.Unavailable, observed.state())
    }

    @Test
    fun `cancel and failure cannot promote streamed text to a completed message`() {
        for (fail in listOf(false, true)) {
            var current: Job? = null
            val prepared = requireNotNull(ProviderGenerationRun.captureIdleJob { current })
            val job = Job()
            current = job
            val observed = prepared.afterDispatch()
            if (fail) job.completeExceptionally(IllegalStateException("generation failed")) else job.cancel()
            current = null
            assertEquals(AiGenerationRunningState.Unavailable, observed.state())
        }
    }

    @Test
    fun `a popup or missing native job yields no completion proof`() {
        val prepared = requireNotNull(ProviderGenerationRun.captureIdleJob { null })
        assertEquals(AiGenerationRunningState.Unavailable, prepared.afterDispatch().state())
        assertFalse(prepared.ownsRequest())
    }
}
