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
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotSame
import kotlin.test.assertSame

internal class AirCommitRequestTest {
    @Test
    fun `each native commit retains its own choice and uses the original cancellation registry`() = runBlocking {
        val native = NativeService(choiceProvider = { "interactive" })
        val first = AirCommitRequest.scopedService(native) { "luna" } as NativeService
        val second = AirCommitRequest.scopedService(native) { "haiku" } as NativeService
        assertNotSame(first, second)
        assertSame(native.generationState, first.generationState)
        assertSame(native.generationState, second.generationState)
        val choices = listOf(first.choiceProvider(), second.choiceProvider(), native.choiceProvider())
        assertEquals(listOf("luna", "haiku", "interactive"), choices)
    }

    class NativeService(
        val project: Any = Any(),
        val scope: Any = Any(),
        val generationState: Job = Job(),
        val routesProvider: Any = Any(),
        val settingsProvider: Any = Any(),
        val choiceProvider: suspend () -> Any,
        val contextProvider: Any = Any(),
        val feedbackProvider: Any = Any(),
        val telemetry: Any = Any(),
        val settingsPopupRequest: Any = Any(),
        val oneShotProvider: Any = Any(),
    )
}
