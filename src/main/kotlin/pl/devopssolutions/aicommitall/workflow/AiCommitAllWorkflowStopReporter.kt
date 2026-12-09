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
package pl.devopssolutions.aicommitall.workflow

import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.openapi.vcs.VcsBundle
import pl.devopssolutions.aicommitall.notifications.AiCommitAllNotificationService
import pl.devopssolutions.aicommitall.settings.AiCommitAllSettings

@Service(Service.Level.PROJECT)
internal class AiCommitAllWorkflowStopReporter(private val project: Project) {
    private val reporter = WorkflowStopReporter(IntellijWorkflowStopNotifier(project))

    fun report(reason: AiCommitAllWorkflowStopReason) {
        reporter.report(reason)
    }

    companion object {
        fun getInstance(project: Project): AiCommitAllWorkflowStopReporter = project.service()
    }
}

internal class WorkflowStopReporter(
    private val notifier: WorkflowStopNotifier,
) {
    fun report(reason: AiCommitAllWorkflowStopReason) {
        when (reason) {
            AiCommitAllWorkflowStopReason.AssistantRequiresManualCommit ->
                notifier.warning(
                    title = AiCommitAllSettings.DISPLAY_NAME,
                    content = "AI Assistant cannot confirm completion. " +
                        "Review the message in the Commit window and commit manually.",
                )

            AiCommitAllWorkflowStopReason.EmptySelection ->
                notifier.warning(
                    title = VcsBundle.message("commit.dialog.no.changes.detected.title"),
                    content = VcsBundle.message("error.no.changes.to.commit"),
                )

            AiCommitAllWorkflowStopReason.AiTimeout ->
                notifier.warning(
                    title = AiCommitAllSettings.DISPLAY_NAME,
                    content = AI_TIMEOUT_NOTIFICATION_CONTENT,
                )

            AiCommitAllWorkflowStopReason.StagingConfirmationFailed ->
                notifier.warning(
                    title = AiCommitAllSettings.DISPLAY_NAME,
                    content = STAGING_CONFIRMATION_FAILED_NOTIFICATION_CONTENT,
                )

            AiCommitAllWorkflowStopReason.EmptyMessage ->
                notifier.warning(
                    title = AiCommitAllSettings.DISPLAY_NAME,
                    content = EMPTY_AI_MESSAGE_NOTIFICATION_CONTENT,
                )

            else -> Unit
        }
    }

    companion object {
        const val AI_TIMEOUT_NOTIFICATION_CONTENT: String =
            "The selected provider did not finish generating a commit message before the configured timeout."
        const val STAGING_CONFIRMATION_FAILED_NOTIFICATION_CONTENT: String =
            "Staging could not be confirmed for the selected changes. " +
                "Refresh the Commit tool window or repeat the action; the staging area state may be stale."
        const val EMPTY_AI_MESSAGE_NOTIFICATION_CONTENT: String =
            "The selected provider finished without producing a commit message. " +
                "Repeat the action; very large changes are a known trigger for AI generation giving up."
    }
}

internal fun interface WorkflowStopNotifier {
    fun warning(
        title: String,
        content: String,
    )
}

private class IntellijWorkflowStopNotifier(private val project: Project) : WorkflowStopNotifier {
    override fun warning(
        title: String,
        content: String,
    ) {
        AiCommitAllNotificationService.getInstance(project)
            .notifyWarning(title = title, content = content)
    }
}
