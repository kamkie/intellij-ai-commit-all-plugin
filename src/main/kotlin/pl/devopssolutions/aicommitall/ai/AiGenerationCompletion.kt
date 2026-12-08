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

import com.intellij.concurrency.JobScheduler
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.project.Project
import com.intellij.vcs.commit.CommitMessageUi
import pl.devopssolutions.aicommitall.settings.AiCommitAllSettings
import java.lang.reflect.Field
import java.lang.reflect.InaccessibleObjectException
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.atomic.AtomicReference

@Service(Service.Level.PROJECT)
internal class AiGenerationCompletionService {
    private val observer = AiGenerationCompletionObserver()

    fun captureInitialMessage(commitMessageUi: CommitMessageUi): AiCommitMessageSnapshot {
        val snapshot = AiCommitMessageSnapshot.capture(commitMessageUi)
        return snapshot
    }

    fun awaitCompletionAsync(
        invocation: AiCommitMessageActionInvocationResult.Invoked,
        commitMessageUi: CommitMessageUi,
        options: AiGenerationCompletionOptions = AiCommitAllSettings.getInstance().completionOptions(),
    ): CompletableFuture<AiGenerationCompletionResult> = CompletableFuture.supplyAsync(
        {
            val result = observer.awaitCompletion(
                snapshot = invocation.snapshot,
                messageReader = CommitMessageUiReader(commitMessageUi),
                runningSignal = invocation.runningSignal,
                userEditSignal = invocation.edits,
                options = options,
            )
            if (result is AiGenerationCompletionResult.Completed) {
                val guard = GeneratedMessageGuard({ commitMessageUi.text }, result.generatedMessage, invocation.edits)
                result.copy(guard = guard)
            } else {
                result
            }
        },
        JobScheduler.getScheduler(),
    ).whenComplete { result, _ ->
        if (result !is AiGenerationCompletionResult.Completed) invocation.edits.close()
    }

    companion object {
        fun getInstance(project: Project): AiGenerationCompletionService = project.service()
    }
}

internal class AiGenerationCompletionObserver(
    private val timeSource: AiCompletionTimeSource = SystemAiCompletionTimeSource,
    private val sleeper: AiCompletionSleeper = ThreadAiCompletionSleeper,
    private val diagnostics: AiGenerationCompletionDiagnostics = IntelliJAiGenerationCompletionDiagnostics,
) {
    fun awaitCompletion(
        snapshot: AiCommitMessageSnapshot,
        messageReader: AiCommitMessageReader,
        runningSignal: AiGenerationRunningSignal,
        userEditSignal: AiGenerationUserEditSignal = AiGenerationUserEditSignal.NotEdited,
        options: AiGenerationCompletionOptions = AiGenerationCompletionOptions.DEFAULT,
    ): AiGenerationCompletionResult {
        if (userEditSignal === ActiveCommitMessageUserEditSignal.Unobservable) {
            return AiGenerationCompletionResult.NoCompletionSignal(messageReader.readMessage())
        }
        val startedAtMillis = timeSource.nowMillis()
        val observation = AiGenerationCompletionObservation(startedAtMillis = startedAtMillis)
        var result: AiGenerationCompletionResult? = null
        diagnostics.started(options)

        while (result == null && timeSource.nowMillis() - startedAtMillis <= options.timeout.toMillis()) {
            result = observeCompletionResult(
                snapshot = snapshot,
                messageReader = messageReader,
                runningSignal = runningSignal,
                userEditSignal = userEditSignal,
                options = options,
                observation = observation,
            )

            if (result == null) {
                sleeper.sleep(options.checkInterval)
            }
        }

        val unavailableSignalResult = observation.unavailableSignalStartedAtMillis
            ?.takeIf { unavailableStartedAtMillis ->
                isUnavailableSignalSettled(unavailableStartedAtMillis, options)
            }
            ?.let {
                AiGenerationCompletionResult.NoCompletionSignal(
                    latestMessage = messageReader.readMessage(),
                )
            }

        val finalResult = result ?: unavailableSignalResult ?: AiGenerationCompletionResult.Timeout(
            timeout = options.timeout,
            latestMessage = messageReader.readMessage(),
        )
        diagnostics.finished(
            result = finalResult,
            elapsedMillis = timeSource.nowMillis() - startedAtMillis,
            observationCount = observation.observationCount,
            observedRunning = observation.observedRunning,
        )
        return finalResult
    }

    private fun observeCompletionResult(
        snapshot: AiCommitMessageSnapshot,
        messageReader: AiCommitMessageReader,
        runningSignal: AiGenerationRunningSignal,
        userEditSignal: AiGenerationUserEditSignal,
        options: AiGenerationCompletionOptions,
        observation: AiGenerationCompletionObservation,
    ): AiGenerationCompletionResult? {
        val signalState = runningSignal.state()
        observation.observationCount += 1
        if (signalState != observation.lastReportedSignalState) {
            diagnostics.signalStateChanged(
                state = signalState,
                elapsedMillis = timeSource.nowMillis() - observation.startedAtMillis,
                observationCount = observation.observationCount,
            )
            observation.lastReportedSignalState = signalState
        }
        val currentMessage = messageReader.readMessage()
        if (userEditSignal.isUserEdited()) {
            return AiGenerationCompletionResult.UserEditedMessage(
                latestMessage = currentMessage,
            )
        }

        return when (signalState) {
            AiGenerationRunningState.Running -> {
                observation.observedRunning = true
                observation.stoppedWithUnusableMessageAtMillis = null
                observation.unavailableSignalStartedAtMillis = null
                null
            }

            AiGenerationRunningState.NotRunning -> {
                observation.unavailableSignalStartedAtMillis = null
                val unchanged = currentMessage == snapshot.originalMessage
                val sameTextWrite = unchanged && userEditSignal.hasConfirmedSuccessWrite()
                if (sameTextWrite || shouldCompleteAfterStoppedSignal(
                        observedRunning = observation.observedRunning,
                        currentMessage = currentMessage,
                        snapshot = snapshot,
                        stoppedWithUnusableMessageAtMillis = observation.stoppedWithUnusableMessageAtMillis,
                        options = options,
                    )
                ) {
                    completionResult(snapshot, currentMessage, sameTextWrite)
                } else {
                    observation.stoppedWithUnusableMessageAtMillis = stoppedWithUnusableMessageAtMillisAfter(
                        observedRunning = observation.observedRunning,
                        currentMessage = currentMessage,
                        snapshot = snapshot,
                        stoppedWithUnusableMessageAtMillis = observation.stoppedWithUnusableMessageAtMillis,
                    )
                    null
                }
            }

            AiGenerationRunningState.Unavailable -> {
                val unavailableStartedAtMillis = observation.unavailableSignalStartedAtMillis
                    ?: timeSource.nowMillis()
                        .also { nowMillis -> observation.unavailableSignalStartedAtMillis = nowMillis }
                if (isUnavailableSignalSettled(unavailableStartedAtMillis, options)) {
                    AiGenerationCompletionResult.NoCompletionSignal(latestMessage = currentMessage)
                } else {
                    null
                }
            }
        }
    }

    private fun shouldCompleteAfterStoppedSignal(
        observedRunning: Boolean,
        currentMessage: String,
        snapshot: AiCommitMessageSnapshot,
        stoppedWithUnusableMessageAtMillis: Long?,
        options: AiGenerationCompletionOptions,
    ): Boolean {
        if (currentMessage.isUsableChangedMessage(snapshot)) {
            return true
        }

        return observedRunning &&
            isStableStoppedSignal(
                stoppedWithUnusableMessageAtMillis = stoppedWithUnusableMessageAtMillis,
                options = options,
            )
    }

    private fun String.isUsableChangedMessage(snapshot: AiCommitMessageSnapshot): Boolean {
        val originalMessage = snapshot.originalMessage
        return isNotBlank() && this != originalMessage
    }

    private fun isStableStoppedSignal(
        stoppedWithUnusableMessageAtMillis: Long?,
        options: AiGenerationCompletionOptions,
    ): Boolean = stoppedWithUnusableMessageAtMillis != null &&
        timeSource.nowMillis() - stoppedWithUnusableMessageAtMillis >= options.stoppedSignalGracePeriod.toMillis()

    private fun isUnavailableSignalSettled(
        unavailableSignalStartedAtMillis: Long,
        options: AiGenerationCompletionOptions,
    ): Boolean = timeSource.nowMillis() - unavailableSignalStartedAtMillis >=
        unavailableSignalSettlingBudgetMillis(options)

    private fun unavailableSignalSettlingBudgetMillis(options: AiGenerationCompletionOptions): Long = minOf(
        options.stoppedSignalGracePeriod.toMillis(),
        options.timeout.toMillis(),
    )

    private fun stoppedWithUnusableMessageAtMillisAfter(
        observedRunning: Boolean,
        currentMessage: String,
        snapshot: AiCommitMessageSnapshot,
        stoppedWithUnusableMessageAtMillis: Long?,
    ): Long? {
        if (!observedRunning || currentMessage.isUsableChangedMessage(snapshot)) {
            return null
        }

        return stoppedWithUnusableMessageAtMillis ?: timeSource.nowMillis()
    }

    private fun completionResult(
        snapshot: AiCommitMessageSnapshot,
        currentMessage: String,
        sameTextWrite: Boolean,
    ): AiGenerationCompletionResult = when {
        currentMessage.isBlank() -> AiGenerationCompletionResult.EmptyMessage

        sameTextWrite -> AiGenerationCompletionResult.Completed(
            snapshot.originalMessage,
            currentMessage,
            AiGenerationCompletionEvidence.ProviderWroteIdenticalMessage,
        )

        currentMessage == snapshot.originalMessage -> AiGenerationCompletionResult.UnchangedMessage(currentMessage)

        else -> AiGenerationCompletionResult.Completed(
            originalMessage = snapshot.originalMessage,
            generatedMessage = currentMessage,
            evidence = AiGenerationCompletionEvidence.ActionNoLongerRunningAndMessageChanged,
        )
    }

    private data class AiGenerationCompletionObservation(
        val startedAtMillis: Long,
        var observedRunning: Boolean = false,
        var stoppedWithUnusableMessageAtMillis: Long? = null,
        var unavailableSignalStartedAtMillis: Long? = null,
        var lastReportedSignalState: AiGenerationRunningState? = null,
        var observationCount: Int = 0,
    )
}

internal interface AiGenerationCompletionDiagnostics {
    fun started(options: AiGenerationCompletionOptions)

    fun signalStateChanged(
        state: AiGenerationRunningState,
        elapsedMillis: Long,
        observationCount: Int,
    )

    fun finished(
        result: AiGenerationCompletionResult,
        elapsedMillis: Long,
        observationCount: Int,
        observedRunning: Boolean,
    )
}

private object IntelliJAiGenerationCompletionDiagnostics : AiGenerationCompletionDiagnostics {
    private val logger = Logger.getInstance(AiGenerationCompletionObserver::class.java)

    override fun started(options: AiGenerationCompletionOptions) {
        logger.info(
            "AI Commit All diagnostic: AI completion observation started, " +
                "timeoutMs=${options.timeout.toMillis()}, checkIntervalMs=${options.checkInterval.toMillis()}",
        )
    }

    override fun signalStateChanged(
        state: AiGenerationRunningState,
        elapsedMillis: Long,
        observationCount: Int,
    ) {
        logger.info(
            "AI Commit All diagnostic: AI completion signal state changed, " +
                "state=$state, elapsedMs=$elapsedMillis, observation=$observationCount",
        )
    }

    override fun finished(
        result: AiGenerationCompletionResult,
        elapsedMillis: Long,
        observationCount: Int,
        observedRunning: Boolean,
    ) {
        logger.info(
            "AI Commit All diagnostic: AI completion observation finished, " +
                "result=${result.javaClass.simpleName}, elapsedMs=$elapsedMillis, " +
                "observations=$observationCount, observedRunning=$observedRunning",
        )
    }
}

internal data class AiCommitMessageSnapshot(
    val originalMessage: String,
) {
    companion object {
        fun capture(
            commitMessageUi: CommitMessageUi,
        ): AiCommitMessageSnapshot = AiCommitMessageSnapshot(
            originalMessage = commitMessageUi.text,
        )
    }
}

internal data class AiGenerationCompletionOptions(
    val timeout: Duration,
    val checkInterval: Duration,
    val stoppedSignalGracePeriod: Duration = DEFAULT_STOPPED_SIGNAL_GRACE_PERIOD,
) {
    init {
        require(!timeout.isNegative && !timeout.isZero) { "AI generation timeout must be positive." }
        require(!checkInterval.isNegative && !checkInterval.isZero) {
            "AI generation completion-check interval must be positive."
        }
        require(!stoppedSignalGracePeriod.isNegative) {
            "AI generation stopped-signal grace period must not be negative."
        }
    }

    companion object {
        private val DEFAULT_STOPPED_SIGNAL_GRACE_PERIOD: Duration = Duration.ofSeconds(2)
        val DEFAULT: AiGenerationCompletionOptions = AiGenerationCompletionOptions(
            timeout = Duration.ofSeconds(30),
            checkInterval = Duration.ofMillis(500),
        )
    }
}

internal sealed interface AiGenerationCompletionResult {
    data class Completed(
        val originalMessage: String,
        val generatedMessage: String,
        val evidence: AiGenerationCompletionEvidence,
        val guard: GeneratedMessageGuard? = null,
    ) : AiGenerationCompletionResult

    data class Timeout(
        val timeout: Duration,
        val latestMessage: String,
    ) : AiGenerationCompletionResult

    data object EmptyMessage : AiGenerationCompletionResult

    data class UnchangedMessage(val message: String) : AiGenerationCompletionResult

    data class NoCompletionSignal(val latestMessage: String) : AiGenerationCompletionResult

    data class UserEditedMessage(val latestMessage: String) : AiGenerationCompletionResult
}

/** Lives through deferred native executor readiness. Check on the same EDT turn as executor dispatch. */
internal class GeneratedMessageGuard(
    private val readMessage: () -> String,
    private val message: String,
    private val edits: ActiveCommitMessageUserEditSignal,
) : AutoCloseable {
    fun checkCurrent() {
        if (edits.isUserEdited() || readMessage() != message) throw GeneratedMessageChangedException()
    }

    override fun close(): Unit = edits.close()
}

internal class GeneratedMessageChangedException : IllegalStateException("Commit message changed after generation")

internal enum class AiGenerationCompletionEvidence {
    ActionNoLongerRunningAndMessageChanged,
    ProviderWroteIdenticalMessage,
}

internal fun interface AiCommitMessageReader {
    fun readMessage(): String
}

internal class CommitMessageUiReader(
    private val commitMessageUi: CommitMessageUi,
    private val textAccess: CommitMessageUiTextAccess = EdtCommitMessageUiTextAccess,
    private val diagnostics: CommitMessageUiReadDiagnostics = IntelliJCommitMessageUiReadDiagnostics,
    private val nanoTime: () -> Long = System::nanoTime,
) : AiCommitMessageReader {
    override fun readMessage(): String {
        val startedAtNanos = nanoTime()
        return textAccess.readText { commitMessageUi.text }.also {
            val elapsedMillis = Duration.ofNanos(nanoTime() - startedAtNanos).toMillis()
            if (elapsedMillis >= SLOW_COMMIT_MESSAGE_UI_READ_MILLIS) {
                diagnostics.slowRead(elapsedMillis)
            }
        }
    }
}

internal fun interface CommitMessageUiReadDiagnostics {
    fun slowRead(elapsedMillis: Long)
}

private object IntelliJCommitMessageUiReadDiagnostics : CommitMessageUiReadDiagnostics {
    private val logger = Logger.getInstance(CommitMessageUiReader::class.java)

    override fun slowRead(elapsedMillis: Long) {
        logger.info(
            "AI Commit All diagnostic: commit message UI read completed slowly, elapsedMs=$elapsedMillis",
        )
    }
}

private const val SLOW_COMMIT_MESSAGE_UI_READ_MILLIS = 1_000L

internal fun interface CommitMessageUiTextAccess {
    fun readText(readNow: () -> String): String
}

private object EdtCommitMessageUiTextAccess : CommitMessageUiTextAccess {
    override fun readText(readNow: () -> String): String = ApplicationManager.getApplication()
        ?.takeUnless { application -> application.isDispatchThread }
        ?.let { application -> readTextOnEdt(application, readNow) }
        ?: readNow()

    private fun readTextOnEdt(
        application: com.intellij.openapi.application.Application,
        readNow: () -> String,
    ): String {
        val result = AtomicReference<String>()
        application.invokeAndWait {
            result.set(readNow())
        }
        return result.get()
    }
}

internal fun interface AiGenerationRunningSignal {
    fun state(): AiGenerationRunningState
}

internal enum class AiGenerationRunningState {
    Running,
    NotRunning,
    Unavailable,
}

internal fun interface AiGenerationUserEditSignal {
    fun isUserEdited(): Boolean
    fun hasConfirmedSuccessWrite(): Boolean = false

    companion object {
        val NotEdited: AiGenerationUserEditSignal = AiGenerationUserEditSignal { false }
    }
}

internal class ReflectiveActionProgressRunningSignal(
    private val action: AnAction,
    private val diagnostics: AiCompletionCompatibilityDiagnostics = IntelliJAiCompletionCompatibilityDiagnostics,
) : AiGenerationRunningSignal {
    override fun state(): AiGenerationRunningState {
        val actionClass = action.javaClass
        return when (val fieldLookup = actionClass.findField(PROGRESS_INDICATOR_FIELD)) {
            is ProgressIndicatorFieldLookup.Found -> fieldLookup.field.state(actionClass)

            is ProgressIndicatorFieldLookup.Failed -> unavailable(
                sourceClass = actionClass,
                reason = "field lookup failed",
                exception = fieldLookup.exception,
            )

            ProgressIndicatorFieldLookup.Missing -> unavailable(
                sourceClass = actionClass,
                reason = "field missing",
            )
        }
    }

    private fun Field.state(actionClass: Class<*>): AiGenerationRunningState = when (val fieldValue = readValue()) {
        is ProgressIndicatorFieldValue.Read -> fieldValue.value.state(actionClass)

        is ProgressIndicatorFieldValue.Failed -> unavailable(
            sourceClass = actionClass,
            reason = "field read failed",
            exception = fieldValue.exception,
        )
    }

    private fun Any?.state(actionClass: Class<*>): AiGenerationRunningState = when (this) {
        null -> AiGenerationRunningState.NotRunning

        is ProgressIndicator -> state(actionClass)

        else -> {
            diagnostics.report(
                diagnostic(
                    sourceClass = actionClass,
                    reason = "field value has incompatible type",
                ),
            )
            AiGenerationRunningState.Unavailable
        }
    }

    private fun ProgressIndicator.state(actionClass: Class<*>): AiGenerationRunningState = try {
        if (isRunning) {
            AiGenerationRunningState.Running
        } else {
            AiGenerationRunningState.NotRunning
        }
    } catch (exception: IllegalStateException) {
        unavailable(
            sourceClass = actionClass,
            memberName = PROGRESS_INDICATOR_RUNNING_MEMBER,
            reason = "progress indicator state read failed",
            exception = exception,
        )
    } catch (exception: UnsupportedOperationException) {
        unavailable(
            sourceClass = actionClass,
            memberName = PROGRESS_INDICATOR_RUNNING_MEMBER,
            reason = "progress indicator state read failed",
            exception = exception,
        )
    }

    private fun unavailable(
        sourceClass: Class<*>,
        memberName: String = PROGRESS_INDICATOR_FIELD,
        reason: String,
        exception: Throwable? = null,
    ): AiGenerationRunningState {
        diagnostics.report(
            diagnostic(
                sourceClass = sourceClass,
                memberName = memberName,
                reason = reason,
                exception = exception,
            ),
        )
        return AiGenerationRunningState.Unavailable
    }

    private fun diagnostic(
        sourceClass: Class<*>,
        memberName: String = PROGRESS_INDICATOR_FIELD,
        reason: String,
        exception: Throwable? = null,
    ): AiCompletionCompatibilityDiagnostic = AiCompletionCompatibilityDiagnostic(
        sourceClassName = sourceClass.name,
        methodName = STATE_METHOD,
        memberName = memberName,
        reason = reason,
        exceptionClassName = exception?.javaClass?.name,
        causeClassName = exception?.cause?.javaClass?.name,
    )

    private fun Class<*>.findField(name: String): ProgressIndicatorFieldLookup {
        var currentClass: Class<*>? = this
        while (currentClass != null) {
            when (val lookup = currentClass.findDeclaredField(name)) {
                is ProgressIndicatorFieldLookup.Found,
                is ProgressIndicatorFieldLookup.Failed,
                -> return lookup

                ProgressIndicatorFieldLookup.Missing -> currentClass = currentClass.superclass
            }
        }
        return ProgressIndicatorFieldLookup.Missing
    }

    private fun Class<*>.findDeclaredField(name: String): ProgressIndicatorFieldLookup = try {
        val field = declaredFields.firstOrNull { candidate -> candidate.name == name }
        if (field == null) {
            ProgressIndicatorFieldLookup.Missing
        } else {
            field.isAccessible = true
            ProgressIndicatorFieldLookup.Found(field)
        }
    } catch (exception: SecurityException) {
        ProgressIndicatorFieldLookup.Failed(exception)
    } catch (exception: InaccessibleObjectException) {
        ProgressIndicatorFieldLookup.Failed(exception)
    }

    private fun Field.readValue(): ProgressIndicatorFieldValue = try {
        ProgressIndicatorFieldValue.Read(get(action))
    } catch (exception: IllegalAccessException) {
        ProgressIndicatorFieldValue.Failed(exception)
    } catch (exception: IllegalArgumentException) {
        ProgressIndicatorFieldValue.Failed(exception)
    } catch (exception: SecurityException) {
        ProgressIndicatorFieldValue.Failed(exception)
    } catch (exception: InaccessibleObjectException) {
        ProgressIndicatorFieldValue.Failed(exception)
    }

    private companion object {
        private const val STATE_METHOD = "state"
        private const val PROGRESS_INDICATOR_FIELD = "progressIndicator"
        private const val PROGRESS_INDICATOR_RUNNING_MEMBER = "ProgressIndicator.isRunning"
    }

    private sealed interface ProgressIndicatorFieldLookup {
        data class Found(val field: Field) : ProgressIndicatorFieldLookup
        data class Failed(val exception: Throwable) : ProgressIndicatorFieldLookup
        object Missing : ProgressIndicatorFieldLookup
    }

    private sealed interface ProgressIndicatorFieldValue {
        data class Read(val value: Any?) : ProgressIndicatorFieldValue
        data class Failed(val exception: Throwable) : ProgressIndicatorFieldValue
    }
}

internal fun interface AiCompletionCompatibilityDiagnostics {
    fun report(diagnostic: AiCompletionCompatibilityDiagnostic)
}

internal data class AiCompletionCompatibilityDiagnostic(
    val sourceClassName: String,
    val methodName: String,
    val memberName: String,
    val reason: String,
    val exceptionClassName: String? = null,
    val causeClassName: String? = null,
)

private object IntelliJAiCompletionCompatibilityDiagnostics : AiCompletionCompatibilityDiagnostics {
    private val logger = Logger.getInstance(ReflectiveActionProgressRunningSignal::class.java)

    override fun report(diagnostic: AiCompletionCompatibilityDiagnostic) {
        logger.warn(diagnostic.toLogMessage())
    }

    private fun AiCompletionCompatibilityDiagnostic.toLogMessage(): String = buildString {
        append("AI completion compatibility diagnostic: ")
        append("class=").append(sourceClassName)
        append(", method=").append(methodName)
        append(", member=").append(memberName)
        append(", reason=").append(reason)
        exceptionClassName?.let { exceptionClass ->
            append(", exception=").append(exceptionClass)
        }
        causeClassName?.let { causeClass ->
            append(", cause=").append(causeClass)
        }
    }
}

internal interface AiCompletionTimeSource {
    fun nowMillis(): Long
}

private object SystemAiCompletionTimeSource : AiCompletionTimeSource {
    override fun nowMillis(): Long = System.currentTimeMillis()
}

internal interface AiCompletionSleeper {
    fun sleep(duration: Duration)
}

private object ThreadAiCompletionSleeper : AiCompletionSleeper {
    override fun sleep(duration: Duration) {
        Thread.sleep(duration.toMillis())
    }
}
