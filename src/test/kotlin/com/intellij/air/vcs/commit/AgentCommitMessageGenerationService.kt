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
package com.intellij.air.vcs.commit

import com.intellij.vcs.commit.CommitWorkflowUi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow

/** Test-only shape of the optional Air service queried by the reflection adapter. */
internal class AgentCommitMessageGenerationService(val generationState: GenerationState = GenerationState()) {
    class GenerationState {
        val activeJobs = MutableStateFlow<Map<CommitWorkflowUi, Run>>(emptyMap())
    }

    class Run(val job: Job)
}
