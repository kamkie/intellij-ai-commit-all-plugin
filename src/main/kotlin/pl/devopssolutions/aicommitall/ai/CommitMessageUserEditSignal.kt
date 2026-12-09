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

import com.intellij.ide.IdeEventQueue
import com.intellij.openapi.editor.Document
import com.intellij.openapi.editor.event.DocumentEvent
import com.intellij.openapi.editor.event.DocumentListener
import com.intellij.openapi.util.Disposer
import com.intellij.vcs.commit.CommitMessageUi
import java.awt.AWTEvent
import java.awt.Component
import java.awt.event.ActionEvent
import java.awt.event.InputMethodEvent
import java.awt.event.KeyEvent
import java.util.concurrent.atomic.AtomicBoolean
import javax.swing.SwingUtilities

internal object CommitMessageUserEditSignalFactory {
    fun create(
        commitMessageUi: CommitMessageUi,
        providerAction: Class<*>? = null,
        ownsRequest: () -> Boolean = { true },
    ): ActiveCommitMessageUserEditSignal {
        val document = CommitMessageUiAccessors.editorDocument(commitMessageUi)
        val component = CommitMessageUiAccessors.editorComponent(commitMessageUi)
        if (document == null || component == null) {
            return if (providerAction == null) {
                ActiveCommitMessageUserEditSignal.NotEdited
            } else {
                ActiveCommitMessageUserEditSignal.Unobservable
            }
        }
        val editorInput = AwtCommitMessageUserEditDetector(component)
        val detector = if (providerAction == null) {
            editorInput
        } else {
            CommitMessageUserEditDetector {
                editorInput.isUserEditEventInProgress() || !isProviderWrite(providerAction.name) || !ownsRequest()
            }
        }
        return DocumentCommitMessageUserEditSignal(document, detector) {
            providerAction?.name == COPILOT_ACTION_CLASS && isCopilotSuccessWrite(Thread.currentThread().stackTrace)
        }
    }

    internal fun isCopilotSuccessWrite(frames: Array<StackTraceElement>): Boolean {
        val inSuccess = frames.any { it.className == COPILOT_SUCCESS_CALLBACK && it.methodName == "invokeSuspend" }
        val setsDraft = frames.any { it.className == COMMIT_MESSAGE_CLASS && it.methodName == "setCommitMessage" }
        return inSuccess && setsDraft
    }

    private const val COMMIT_MESSAGE_CLASS = "com.intellij.openapi.vcs.ui.CommitMessage"
    private const val COPILOT_ACTION_CLASS = "com.github.copilot.git.GitCommitGenerateAction"
    private const val COPILOT_SUCCESS_CALLBACK = COPILOT_ACTION_CLASS + "\$actionPerformed\$job\$1\$1"

    internal fun isProviderWrite(
        actionClassName: String,
        frames: Array<StackTraceElement> = Thread.currentThread().stackTrace,
    ): Boolean = frames.any { frame ->
        val actionWrite = frame.className == actionClassName || frame.className.startsWith(actionClassName + "$")
        // Air writes through its draft object. Copilot writes in its action coroutine.
        val airDraftWrite = actionClassName.startsWith("com.intellij.air.vcs.commit.") &&
            frame.className.startsWith("com.intellij.air.vcs.commit.CommitMessageDraftState")
        actionWrite || airDraftWrite
    }
}

internal interface ActiveCommitMessageUserEditSignal :
    AiGenerationUserEditSignal,
    AutoCloseable {
    override fun close()

    companion object {
        val Unobservable = object : ActiveCommitMessageUserEditSignal {
            override fun isUserEdited(): Boolean = false
            override fun close() = Unit
        }

        val NotEdited: ActiveCommitMessageUserEditSignal =
            object : ActiveCommitMessageUserEditSignal {
                override fun isUserEdited(): Boolean = false

                override fun close() = Unit
            }
    }
}

internal class DocumentCommitMessageUserEditSignal(
    private val document: Document,
    private val detector: CommitMessageUserEditDetector,
    private val confirmsSuccessWrite: () -> Boolean = { false },
) : ActiveCommitMessageUserEditSignal {
    private val successWrite = AtomicBoolean(false)
    private val edited = AtomicBoolean(false)
    private val disposable = Disposer.newDisposable("AI Commit All commit message user edit signal")
    private val closed = AtomicBoolean(false)

    private val listener = object : DocumentListener {
        override fun documentChanged(event: DocumentEvent) {
            if (detector.isUserEditEventInProgress()) {
                edited.set(true)
            } else {
                successWrite.set(confirmsSuccessWrite())
            }
        }
    }

    init {
        document.addDocumentListener(listener, disposable)
    }

    override fun isUserEdited(): Boolean = edited.get()
    override fun hasConfirmedSuccessWrite(): Boolean = successWrite.get()

    override fun close() {
        if (closed.compareAndSet(false, true)) {
            Disposer.dispose(disposable)
        }
    }
}

internal fun interface CommitMessageUserEditDetector {
    fun isUserEditEventInProgress(): Boolean
}

internal class AwtCommitMessageUserEditDetector(
    private val editorComponent: Component,
    private val currentEventProvider: () -> AWTEvent? = { IdeEventQueue.getInstance().trueCurrentEvent },
) : CommitMessageUserEditDetector {
    override fun isUserEditEventInProgress(): Boolean {
        val sourceComponent = currentEventProvider()
            ?.takeIf { event -> event.canEditText() }
            ?.source as? Component
        return sourceComponent != null && isEditorEventSource(sourceComponent)
    }

    private fun isEditorEventSource(sourceComponent: Component): Boolean = sourceComponent === editorComponent ||
        SwingUtilities.isDescendingFrom(sourceComponent, editorComponent)

    private fun AWTEvent.canEditText(): Boolean = this is KeyEvent ||
        this is InputMethodEvent ||
        this is ActionEvent
}
