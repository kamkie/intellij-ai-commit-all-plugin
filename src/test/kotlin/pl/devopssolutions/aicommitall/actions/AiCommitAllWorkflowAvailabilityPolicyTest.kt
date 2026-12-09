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
package pl.devopssolutions.aicommitall.actions

import pl.devopssolutions.aicommitall.workflow.AiCommitAllWorkflowMode
import kotlin.test.Test
import kotlin.test.assertEquals

internal class AiCommitAllWorkflowAvailabilityPolicyTest {
    @Test
    fun `availability policy enables push only when no committable content has outgoing commits`() {
        val availability = AiCommitAllWorkflowAvailabilityPolicy.availability(
            mode = AiCommitAllWorkflowMode.Push,
            hasCommittableContent = false,
            providerAvailable = { error("Outgoing-only push must not require generation") },
            canExecuteCommit = { false },
            canExecuteCommitAndPush = { false },
            hasOutgoingCommitsToPush = { true },
        )

        assertEquals(AiCommitAllWorkflowActionAvailability.Enabled, availability)
    }

    @Test
    fun `outgoing push shortcut belongs to the plugin only while its provider is available`() {
        val cases = mapOf(
            false to AiCommitAllWorkflowActionAvailability.Disabled,
            true to AiCommitAllWorkflowActionAvailability.Enabled,
        )
        for ((providerAvailable, expected) in cases) {
            val availability = AiCommitAllWorkflowAvailabilityPolicy.availability(
                mode = AiCommitAllWorkflowMode.Push,
                hasCommittableContent = false,
                providerAvailable = { providerAvailable },
                requireProviderForShortcut = true,
                canExecuteCommit = { error("Outgoing commits need no native commit executor") },
                canExecuteCommitAndPush = { error("Outgoing commits need no native commit-and-push executor") },
                hasOutgoingCommitsToPush = { true },
            )
            assertEquals(expected, availability)
        }
    }

    @Test
    fun `availability policy keeps ai and commit disabled when only outgoing commits exist`() {
        val modes = listOf(AiCommitAllWorkflowMode.Ai, AiCommitAllWorkflowMode.Commit)

        val availabilities = modes.map { mode ->
            AiCommitAllWorkflowAvailabilityPolicy.availability(
                mode = mode,
                hasCommittableContent = false,
                canExecuteCommit = { true },
                canExecuteCommitAndPush = { true },
                hasOutgoingCommitsToPush = { true },
            )
        }

        assertEquals(
            listOf(
                AiCommitAllWorkflowActionAvailability.Disabled,
                AiCommitAllWorkflowActionAvailability.Disabled,
            ),
            availabilities,
        )
    }

    @Test
    fun `availability policy follows commit executor capability when committable content exists`() {
        val availabilityByMode = AiCommitAllWorkflowMode.entries.associateWith { mode ->
            AiCommitAllWorkflowAvailabilityPolicy.availability(
                mode = mode,
                hasCommittableContent = true,
                canExecuteCommit = { false },
                canExecuteCommitAndPush = { mode == AiCommitAllWorkflowMode.Push },
                hasOutgoingCommitsToPush = { false },
            )
        }

        assertEquals(
            mapOf(
                AiCommitAllWorkflowMode.Ai to AiCommitAllWorkflowActionAvailability.Enabled,
                AiCommitAllWorkflowMode.Commit to AiCommitAllWorkflowActionAvailability.Disabled,
                AiCommitAllWorkflowMode.Push to AiCommitAllWorkflowActionAvailability.Enabled,
            ),
            availabilityByMode,
        )
    }

    @Test
    fun `without a provider no workflow may commit local changes`() {
        for (mode in AiCommitAllWorkflowMode.entries) {
            assertEquals(
                AiCommitAllWorkflowActionAvailability.Disabled,
                AiCommitAllWorkflowAvailabilityPolicy.availability(
                    mode,
                    hasCommittableContent = true,
                    providerAvailable = { false },
                    canExecuteCommit = { true },
                    canExecuteCommitAndPush = { true },
                    hasOutgoingCommitsToPush = { true },
                ),
            )
        }
    }
}
