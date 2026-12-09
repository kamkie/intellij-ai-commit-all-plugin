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
package pl.devopssolutions.aicommitall.integration

import com.intellij.driver.client.Driver
import com.intellij.driver.client.Remote
import com.intellij.driver.client.service
import com.intellij.driver.sdk.DumbService
import com.intellij.driver.sdk.Project
import com.intellij.driver.sdk.getOpenProjects
import com.intellij.driver.sdk.openToolWindow
import com.intellij.driver.sdk.waitFor
import com.intellij.driver.sdk.waitForOne
import com.intellij.ide.starter.ci.CIServer
import com.intellij.ide.starter.ci.NoCIServer
import com.intellij.ide.starter.di.di
import com.intellij.ide.starter.driver.engine.BackgroundRun
import com.intellij.ide.starter.driver.engine.runIdeWithDriver
import com.intellij.ide.starter.ide.IDETestContext
import com.intellij.ide.starter.models.IdeInfo
import com.intellij.ide.starter.models.TestCase
import com.intellij.ide.starter.plugins.PluginConfigurator
import com.intellij.ide.starter.project.LocalProjectInfo
import com.intellij.ide.starter.project.NoProject
import com.intellij.ide.starter.runner.Starter
import com.intellij.ide.starter.utils.PortUtil
import com.intellij.tools.ide.starter.product.idea.ultimate.IdeaUltimate
import com.intellij.tools.ide.starter.product.pycharm.PyCharm
import com.intellij.tools.ide.starter.product.webstorm.WebStorm
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.junit.jupiter.api.fail
import org.junit.jupiter.api.io.TempDir
import org.kodein.di.DI
import org.kodein.di.bindSingleton
import pl.devopssolutions.aicommitall.integration.fakeai.FakeAiAssistantProbe
import pl.devopssolutions.aicommitall.integration.fakeai.UltimateStartupReadiness
import pl.devopssolutions.aicommitall.integration.fixtures.IntegrationGitCli
import pl.devopssolutions.aicommitall.integration.fixtures.ReleaseMatrixGitFixture
import pl.devopssolutions.aicommitall.integration.fixtures.ReleaseMatrixGitFixtureBuilder
import java.io.File
import java.lang.reflect.Proxy
import java.net.InetAddress
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

// Starter 263 added metadata to the six-argument 262 reporter after the failure details.
private fun releaseMatrixCiServer(): CIServer = Proxy.newProxyInstance(
    CIServer::class.java.classLoader,
    arrayOf(CIServer::class.java),
) { _, method, args ->
    if (method.name == "reportTestFailure") {
        val testName = args[0] as String
        val message = args[1] as String
        val details = args[2] as String
        if (!isIntellij2026Point2KnownError(System.getProperty("aicommitall.ide.version"), testName, details)) {
            fail { "$testName failed: $message\n$details" }
        }
        null
    } else {
        method.invoke(NoCIServer, *args.orEmpty())
    }
} as CIServer

class ReleaseMatrixUiHarnessTest {
    @TempDir
    lateinit var tempDirectory: Path

    init {
        di = DI {
            extend(di)
            bindSingleton<CIServer>(overrides = true) {
                releaseMatrixCiServer()
            }
        }
    }

    @Test
    fun shortStarter263ContextNamesAreDistinctAcrossIndependentFixtures() {
        val sequence = AtomicInteger()
        val folders = (0..36).map { next -> starterContextName("2026.3.1", "fixture-$next", sequence) }
        assertEquals(37, folders.distinct().size)
        assertTrue(folders.all { it.length == 2 })
        assertEquals("a-long-fixture", starterContextName("2026.2.3", "a-long-fixture", sequence))
    }

    @Test
    fun startupLifecycleOrdersReadinessOpeningSmartModeAndScenario() {
        val phases = mutableListOf<String>()
        runReleaseMatrixStartupLifecycle(
            prepareStartup = { phases += "startup-ready" },
            openFixture = {
                phases += "fixture-opened"
                "fixture"
            },
            waitForFixtureSmart = { project ->
                assertEquals("fixture", project)
                phases += "fixture-smart"
            },
            scenario = { phases += "scenario-completed" },
        )
        assertEquals(listOf("startup-ready", "fixture-opened", "fixture-smart", "scenario-completed"), phases)
    }

    @Test
    fun startupLifecycleSetupFailureNeverOpensFixture() {
        val setupFailure = IllegalStateException("startup failed")
        val phases = mutableListOf<String>()
        val actualFailure = runCatching {
            runReleaseMatrixStartupLifecycle(
                prepareStartup = {
                    phases += "startup"
                    throw setupFailure
                },
                openFixture = { phases += "fixture" },
                waitForFixtureSmart = { phases += "smart" },
                scenario = { phases += "scenario" },
            )
        }.exceptionOrNull()
        assertSame(setupFailure, actualFailure)
        assertEquals(listOf("startup"), phases)
    }

    @Test
    fun startupLifecycleStopsAfterOpeningOrSmartModeFailure() {
        listOf("fixture", "smart").forEach { failedPhase ->
            val expectedFailure = IllegalStateException("$failedPhase failed")
            val phases = mutableListOf<String>()
            val actualFailure = runCatching {
                runReleaseMatrixStartupLifecycle(
                    prepareStartup = { phases += "startup" },
                    openFixture = {
                        phases += "fixture"
                        if (failedPhase == "fixture") throw expectedFailure
                    },
                    waitForFixtureSmart = {
                        phases += "smart"
                        throw expectedFailure
                    },
                    scenario = { phases += "scenario" },
                )
            }.exceptionOrNull()
            assertSame(expectedFailure, actualFailure)
            assertEquals(if (failedPhase == "fixture") listOf("startup", "fixture") else listOf("startup", "fixture", "smart"), phases)
        }
    }

    @Test
    fun startupLifecycleRestartCleansObsoleteSessionBeforeFreshFixtureOpening() {
        val exactSessionLoss = IllegalArgumentException("exact session loss")
        val phases = mutableListOf<String>()
        runLicenseRestartOuterLifecycle(
            hasExactRestartMarker = { true },
            isExactRestartSessionLoss = { error -> error === exactSessionLoss },
            closeRestartedPreflight = { phases += "cleanup" },
        ) { freshContext ->
            runReleaseMatrixStartupLifecycle(
                prepareStartup = {
                    phases += if (freshContext) "fresh-startup" else "initial-startup"
                    if (!freshContext) throw exactSessionLoss
                },
                openFixture = { phases += "fixture" },
                waitForFixtureSmart = { phases += "smart" },
                scenario = { phases += "scenario" },
            )
        }
        assertEquals(listOf("initial-startup", "cleanup", "fresh-startup", "fixture", "smart", "scenario"), phases)
    }

    @Test
    fun startupReadinessInvalidatesInitiallySettledAndPreviousCompletedTransitions() {
        val readiness = UltimateStartupReadiness()
        readiness.captureInitialState(moduleLoaded = true)
        assertTrue(readiness.isAlreadySettled())
        assertFalse(readiness.isEnableAttemptCompleted())
        assertTrue(isReleaseMatrixProductPluginsStable("PY", true, readiness.isAlreadySettled(), false))

        readiness.transitionStarted()
        assertFalse(readiness.isAlreadySettled())
        assertFalse(readiness.isEnableAttemptCompleted())
        assertFalse(isReleaseMatrixProductPluginsStable("PY", true, readiness.isAlreadySettled(), readiness.isEnableAttemptCompleted()))

        readiness.enableAttemptCompleted()
        assertTrue(readiness.isEnableAttemptCompleted())
        assertTrue(isReleaseMatrixProductPluginsStable("PY", true, readiness.isAlreadySettled(), readiness.isEnableAttemptCompleted()))
        readiness.transitionStarted()
        assertFalse(readiness.isAlreadySettled())
        assertFalse(readiness.isEnableAttemptCompleted())
    }

    @Test
    fun startupReadinessInitialSnapshotCannotOverwriteObservedTransition() {
        val inProgress = UltimateStartupReadiness()
        inProgress.transitionStarted()
        inProgress.captureInitialState(moduleLoaded = true)
        assertFalse(inProgress.isAlreadySettled())
        assertFalse(inProgress.isEnableAttemptCompleted())

        val completed = UltimateStartupReadiness()
        completed.enableAttemptCompleted()
        completed.captureInitialState(moduleLoaded = true)
        assertFalse(completed.isAlreadySettled())
        assertTrue(completed.isEnableAttemptCompleted())
    }

    @Test
    fun startupBootstrapAllowsOnlyOnePlatformWelcomeProjectAndNeverFixture() {
        assertTrue(isReleaseMatrixBootstrapProjectSet(emptyList()))
        assertTrue(isReleaseMatrixBootstrapProjectSet(listOf("WelcomeScreen")))
        assertFalse(isReleaseMatrixBootstrapProjectSet(listOf("release-matrix-project")))
        assertFalse(isReleaseMatrixBootstrapProjectSet(listOf("WelcomeScreen", "release-matrix-project")))
        assertFalse(isReleaseMatrixBootstrapProjectSet(listOf("WelcomeScreen", "WelcomeScreen")))
        assertFalse(isReleaseMatrixBootstrapProjectSet(listOf("unrelated-project")))
    }

    @Test
    fun startupBootstrapAllowsOnlyTheOwnedEmptyIntellijProject() {
        val bootstrapName = "release-matrix-startup-bootstrap"
        assertTrue(isReleaseMatrixBootstrapProjectSet(listOf(bootstrapName), bootstrapName))
        listOf("WelcomeScreen", "release-matrix-project", "unrelated-project").forEach { projectName ->
            assertFalse(isReleaseMatrixBootstrapProjectSet(listOf(projectName), bootstrapName))
            assertFalse(isReleaseMatrixBootstrapProjectSet(listOf(bootstrapName, projectName), bootstrapName))
        }
        assertFalse(isReleaseMatrixBootstrapProjectSet(listOf(bootstrapName, bootstrapName), bootstrapName))
        assertFalse(isReleaseMatrixBootstrapProjectSet(listOf(bootstrapName)))
    }

    @Test
    fun startupReadinessWaitsForEnablementCompletion() {
        assertFalse(
            isReleaseMatrixProductPluginsStable(
                productCode = "PY",
                observerInstalled = true,
                startupStateAlreadySettled = false,
                enableAttemptCompleted = false,
            ),
            "A loaded Ultimate module must not admit a fixture while product reconfiguration is still running.",
        )
        assertTrue(
            isReleaseMatrixProductPluginsStable(
                productCode = "PY",
                observerInstalled = true,
                startupStateAlreadySettled = false,
                enableAttemptCompleted = true,
            ),
            "A completed enablement attempt must allow the normal unlicensed fallback.",
        )
        assertFalse(
            isReleaseMatrixProductPluginsStable(
                productCode = "PY",
                observerInstalled = false,
                startupStateAlreadySettled = true,
                enableAttemptCompleted = true,
            ),
        )
        listOf("IU", "WS").forEach { productCode ->
            assertTrue(
                isReleaseMatrixProductPluginsStable(productCode, false, false, false),
                "$productCode must not require the PyCharm-specific product enablement callback.",
            )
        }
    }

    @Test
    fun intellijReleaseLineMatcherAcceptsBaseAndPatchVersionsOnly() {
        assertTrue(isInReleaseLine(INTELLIJ_2026_2_RELEASE_LINE, INTELLIJ_2026_2_RELEASE_LINE))
        assertTrue(isInReleaseLine("$INTELLIJ_2026_2_RELEASE_LINE.1", INTELLIJ_2026_2_RELEASE_LINE))
        listOf("2026.1", "2026.20", "2026.3", "2025.2").forEach { nearMiss ->
            assertFalse(
                isInReleaseLine(nearMiss, INTELLIJ_2026_2_RELEASE_LINE),
                "'$nearMiss' must not match the $INTELLIJ_2026_2_RELEASE_LINE release line.",
            )
        }
    }

    @Test
    fun intellij2026Point2SchemeRaceClassifierRequiresExactNameAndFrames() {
        val capturedDetails = INTELLIJ_2026_2_SCHEME_RACE_REQUIRED_STACK_FRAMES.joinToString(separator = "\n")

        assertTrue(
            isIntellij2026Point2KnownError(
                ideVersion = "2026.2",
                testName = INTELLIJ_2026_2_SCHEME_RACE_KNOWN_ERROR,
                details = capturedDetails,
            ),
        )
        assertTrue(
            isIntellij2026Point2KnownError(
                ideVersion = "$INTELLIJ_2026_2_RELEASE_LINE.1",
                testName = INTELLIJ_2026_2_SCHEME_RACE_KNOWN_ERROR,
                details = capturedDetails,
            ),
        )
        assertFalse(
            isIntellij2026Point2KnownError(
                ideVersion = "2026.1",
                testName = INTELLIJ_2026_2_SCHEME_RACE_KNOWN_ERROR,
                details = capturedDetails,
            ),
        )
        assertFalse(
            isIntellij2026Point2KnownError(
                ideVersion = "2026.2",
                testName = "java.util.ConcurrentModificationException: arbitrary",
                details = capturedDetails,
            ),
        )
        assertFalse(
            isIntellij2026Point2KnownError(
                ideVersion = "2026.2",
                testName = INTELLIJ_2026_2_SCHEME_RACE_KNOWN_ERROR,
                details = "at example.Unrelated.concurrentMutation(Unrelated.kt:1)",
            ),
        )
        INTELLIJ_2026_2_SCHEME_RACE_REQUIRED_STACK_FRAMES.forEach { requiredFrame ->
            assertFalse(
                isIntellij2026Point2KnownError(
                    ideVersion = "2026.2",
                    testName = INTELLIJ_2026_2_SCHEME_RACE_KNOWN_ERROR,
                    details = capturedDetails.replace(requiredFrame, requiredFrame.drop(1)),
                ),
                "A near miss without '$requiredFrame' must not be classified as the known platform error.",
            )
        }
    }

    @Test
    fun intellij2026Point2ClosedIndexStorageClassifierRequiresExactNamePathAndFrames() {
        fun capturedStorageErrorName(testDirectory: String, indexDirectory: String): String {
            val storagePath = tempDirectory.resolve(testDirectory).resolve(
                Path.of(
                    "system",
                    "index",
                    indexDirectory,
                    ".perFileVersion",
                    "indexed_versions",
                    "indexed_versions_i",
                ),
            )
            return INTELLIJ_2026_2_CLOSED_INDEX_STORAGE_KNOWN_ERROR_PREFIX + storagePath
        }

        val capturedShortcutDetails = listOf(
            "at com.intellij.util.io.PagedFileStorage.doGetBufferWrapper(PagedFileStorage.java:461)",
            "at com.intellij.util.indexing.impl.perFileVersion." +
                "PersistentSubIndexerVersionEnumerator\$MyEnumerator.enumerate(" +
                "PersistentSubIndexerVersionEnumerator.java:32)",
            "at com.intellij.util.indexing.impl.storage.VfsAwareMapReduceIndex.getIndexingStateForFile(" +
                "VfsAwareMapReduceIndex.java:235)",
            "at com.intellij.util.indexing.UnindexedFilesScanner\$ScanningSession.scanFiles\$lambda\$0(" +
                "UnindexedFilesScanner.kt:601)",
        ).joinToString(separator = "\n")
        val capturedStagingDetails = listOf(
            "at com.intellij.util.io.PagedFileStorage.doGetBufferWrapper(PagedFileStorage.java:461)",
            "at com.intellij.util.indexing.impl.perFileVersion." +
                "PersistentSubIndexerVersionEnumerator\$MyEnumerator.enumerate(" +
                "PersistentSubIndexerVersionEnumerator.java:32)",
            "at com.intellij.util.indexing.impl.storage.VfsAwareMapReduceIndex.getIndexingStateForFile(" +
                "VfsAwareMapReduceIndex.java:235)",
            "at com.intellij.util.indexing.UnindexedFilesScanner\$ScanningSession.scanFiles(" +
                "UnindexedFilesScanner.kt:577)",
        ).joinToString(separator = "\n")
        val capturedErrorNames = listOf(
            capturedStorageErrorName("release-matrix-ui-commit-shortcut", "stubs"),
            capturedStorageErrorName("release-matrix-ui-commit-flow-staging", "stubs"),
            capturedStorageErrorName("release-matrix-ui-empty-message-stop", "idindex"),
        )

        listOf(capturedShortcutDetails, capturedStagingDetails, capturedShortcutDetails)
            .zip(capturedErrorNames)
            .forEach { (details, errorName) ->
                assertTrue(
                    isIntellij2026Point2KnownError(
                        ideVersion = INTELLIJ_2026_2_RELEASE_LINE,
                        testName = errorName,
                        details = details,
                    ),
                )
            }

        val capturedErrorName = capturedErrorNames.first()
        assertFalse(
            isIntellij2026Point2KnownError(
                ideVersion = "$INTELLIJ_2026_2_RELEASE_LINE-unsupported",
                testName = capturedErrorName,
                details = capturedShortcutDetails,
            ),
        )
        assertFalse(
            isIntellij2026Point2KnownError(
                ideVersion = INTELLIJ_2026_2_RELEASE_LINE,
                testName = capturedErrorName.replace(
                    "com.intellij.util.io.ClosedStorageException",
                    "java.lang.IllegalStateException",
                ),
                details = capturedShortcutDetails,
            ),
        )
        assertFalse(
            isIntellij2026Point2KnownError(
                ideVersion = INTELLIJ_2026_2_RELEASE_LINE,
                testName = INTELLIJ_2026_2_CLOSED_INDEX_STORAGE_KNOWN_ERROR_PREFIX +
                    tempDirectory.resolve(Path.of("system", "index", "idindex", "IdIndex_inputs_i")),
                details = capturedShortcutDetails,
            ),
        )
        assertFalse(
            isIntellij2026Point2KnownError(
                ideVersion = INTELLIJ_2026_2_RELEASE_LINE,
                testName = "com.intellij.util.io.ClosedStorageException: storage is already closed",
                details = capturedShortcutDetails,
            ),
        )
        assertFalse(
            isIntellij2026Point2KnownError(
                ideVersion = INTELLIJ_2026_2_RELEASE_LINE,
                testName = INTELLIJ_2026_2_CLOSED_INDEX_STORAGE_KNOWN_ERROR_PREFIX + "\u0000",
                details = capturedShortcutDetails,
            ),
        )
        INTELLIJ_2026_2_CLOSED_INDEX_STORAGE_REQUIRED_STACK_FRAMES.forEach { requiredFrame ->
            assertFalse(
                isIntellij2026Point2KnownError(
                    ideVersion = INTELLIJ_2026_2_RELEASE_LINE,
                    testName = capturedErrorName,
                    details = capturedShortcutDetails.replace(requiredFrame, requiredFrame.drop(1)),
                ),
                "A near miss without '$requiredFrame' must not be classified as the known platform error.",
            )
        }
    }

    @Test
    fun intellij2026Point2LicenseRestartContractAcceptsPatchVersionsAndRequiresExactOtherFields() {
        val exactContract = arrayOf(
            "IU",
            INTELLIJ_2026_2_RELEASE_LINE,
            LICENSE_RESTART_DIALOG_TITLE,
            LICENSE_RESTART_DIALOG_BODY,
            LICENSE_RESTART_ACTION,
        )
        val matches: (Array<String>) -> Boolean = { contract ->
            FakeAiAssistantProbe.isIntellij2026Point2LicenseRestartDialog(
                productCode = contract[0],
                ideVersion = contract[1],
                title = contract[2],
                body = contract[3],
                action = contract[4],
            )
        }

        assertTrue(matches(exactContract))
        assertTrue(matches(exactContract.copyOf().apply { this[0] = "PY" }))
        assertTrue(matches(exactContract.copyOf().apply { this[1] = "$INTELLIJ_2026_2_RELEASE_LINE.1" }))
        listOf("2026.20", "2026.3", "unrelated").forEach { unrelatedVersion ->
            assertFalse(
                matches(exactContract.copyOf().apply { this[1] = unrelatedVersion }),
                "Version '$unrelatedVersion' must remain outside the $INTELLIJ_2026_2_RELEASE_LINE release line.",
            )
        }
        listOf(0, 2, 3, 4).forEach { fieldIndex ->
            val nearMiss = exactContract.copyOf()
            nearMiss[fieldIndex] = "${nearMiss[fieldIndex]} near miss"
            assertFalse(
                matches(nearMiss),
                "A near miss at contract field $fieldIndex must remain unhandled.",
            )
        }
    }

    @Test
    fun licenseRestartMarkerContractAcceptsPatchVersionsAndRequiresExactOtherFields() {
        val exactMarker = mapOf(
            "state" to LICENSE_RESTART_STARTED_STATE,
            "source" to "platform-license-dialog",
            "product" to "IU",
            "version" to INTELLIJ_2026_2_RELEASE_LINE,
            "title" to LICENSE_RESTART_DIALOG_TITLE,
            "body" to LICENSE_RESTART_DIALOG_BODY,
            "action" to LICENSE_RESTART_ACTION,
            "jmxPort" to "12345",
            "rmiPort" to "12346",
            "rpcPort" to "12347",
            "originalPid" to "12348",
            "restartPid" to "12349",
        )
        val matches: (Map<String, String>) -> Boolean = { marker ->
            marker.hasExactLicenseRestartContract(LICENSE_RESTART_STARTED_STATE, "IU")
        }

        assertTrue(matches(exactMarker))
        assertTrue(matches(exactMarker + ("version" to "$INTELLIJ_2026_2_RELEASE_LINE.1")))
        listOf("2026.20", "2026.3", "unrelated").forEach { unrelatedVersion ->
            assertFalse(
                matches(exactMarker + ("version" to unrelatedVersion)),
                "Version '$unrelatedVersion' must remain outside the $INTELLIJ_2026_2_RELEASE_LINE release line.",
            )
        }
        exactMarker.keys.minus("version").forEach { field ->
            assertFalse(
                matches(exactMarker + (field to "${exactMarker.getValue(field)} near miss")),
                "A near miss at marker field '$field' must remain unhandled.",
            )
        }
    }

    @Test
    fun licenseRestartOuterLifecycleRequiresExactMarkerFailureAndCleanFreshContext() {
        val exactSessionLoss = IllegalStateException("exact marked restart session loss")
        val wrongFailure = IllegalStateException("unrelated Driver failure")

        val activeContexts = mutableListOf<Boolean>()
        var activeScenarioRuns = 0
        var activeCleanupRuns = 0
        runLicenseRestartOuterLifecycle(
            hasExactRestartMarker = { false },
            isExactRestartSessionLoss = { error -> error === exactSessionLoss },
            closeRestartedPreflight = { activeCleanupRuns++ },
        ) { freshContext ->
            activeContexts += freshContext
            activeScenarioRuns++
        }
        assertEquals(listOf(false), activeContexts)
        assertEquals(1, activeScenarioRuns)
        assertEquals(0, activeCleanupRuns)

        val restartedContexts = mutableListOf<Boolean>()
        var restartedScenarioRuns = 0
        var restartedCleanupRuns = 0
        runLicenseRestartOuterLifecycle(
            hasExactRestartMarker = { true },
            isExactRestartSessionLoss = { error -> error === exactSessionLoss },
            closeRestartedPreflight = { restartedCleanupRuns++ },
        ) { freshContext ->
            restartedContexts += freshContext
            if (!freshContext) {
                throw exactSessionLoss
            }
            restartedScenarioRuns++
        }
        assertEquals(listOf(false, true), restartedContexts)
        assertEquals(1, restartedScenarioRuns)
        assertEquals(1, restartedCleanupRuns)

        val missingMarkerFailure = runCatching {
            runLicenseRestartOuterLifecycle(
                hasExactRestartMarker = { false },
                isExactRestartSessionLoss = { error -> error === exactSessionLoss },
                closeRestartedPreflight = {},
            ) {
                throw exactSessionLoss
            }
        }.exceptionOrNull()
        assertSame(exactSessionLoss, missingMarkerFailure)

        val wrongSessionFailure = runCatching {
            runLicenseRestartOuterLifecycle(
                hasExactRestartMarker = { true },
                isExactRestartSessionLoss = { error -> error === exactSessionLoss },
                closeRestartedPreflight = {},
            ) {
                throw wrongFailure
            }
        }.exceptionOrNull()
        assertSame(wrongFailure, wrongSessionFailure)

        val cleanupFailure = IllegalStateException("restart cleanup failed")
        val propagatedCleanupFailure = runCatching {
            runLicenseRestartOuterLifecycle(
                hasExactRestartMarker = { true },
                isExactRestartSessionLoss = { error -> error === exactSessionLoss },
                closeRestartedPreflight = { throw cleanupFailure },
            ) {
                throw exactSessionLoss
            }
        }.exceptionOrNull()
        assertSame(cleanupFailure, propagatedCleanupFailure)

        val freshContextFailure = IllegalStateException("fresh context failed")
        val propagatedFreshContextFailure = runCatching {
            runLicenseRestartOuterLifecycle(
                hasExactRestartMarker = { true },
                isExactRestartSessionLoss = { error -> error === exactSessionLoss },
                closeRestartedPreflight = {},
            ) { freshContext ->
                if (freshContext) {
                    throw freshContextFailure
                }
                throw exactSessionLoss
            }
        }.exceptionOrNull()
        assertSame(freshContextFailure, propagatedFreshContextFailure)

        var loopContexts = 0
        val propagatedRestartLoop = runCatching {
            runLicenseRestartOuterLifecycle(
                hasExactRestartMarker = { true },
                isExactRestartSessionLoss = { error -> error === exactSessionLoss },
                closeRestartedPreflight = {},
            ) {
                loopContexts++
                throw exactSessionLoss
            }
        }.exceptionOrNull()
        assertSame(exactSessionLoss, propagatedRestartLoop)
        assertEquals(2, loopContexts)

        assertTrue(
            isLicenseRestartPreflightResolved(
                productCode = "IU",
                hasRestartMarker = true,
                isLicenseActive = false,
                isUltimateEnableAttemptCompleted = false,
            ),
        )
        assertTrue(
            isLicenseRestartPreflightResolved(
                productCode = "IU",
                hasRestartMarker = false,
                isLicenseActive = true,
                isUltimateEnableAttemptCompleted = false,
            ),
        )
        assertTrue(
            isLicenseRestartPreflightResolved(
                productCode = "PY",
                hasRestartMarker = false,
                isLicenseActive = false,
                isUltimateEnableAttemptCompleted = true,
            ),
        )
        assertFalse(
            isLicenseRestartPreflightResolved(
                productCode = "IU",
                hasRestartMarker = false,
                isLicenseActive = false,
                isUltimateEnableAttemptCompleted = true,
            ),
        )
        assertFalse(
            isLicenseRestartPreflightResolved(
                productCode = "PCP",
                hasRestartMarker = false,
                isLicenseActive = false,
                isUltimateEnableAttemptCompleted = true,
            ),
        )
        assertFalse(
            isLicenseRestartPreflightResolved(
                productCode = "PY",
                hasRestartMarker = false,
                isLicenseActive = false,
                isUltimateEnableAttemptCompleted = false,
            ),
        )
    }

    @Test
    fun fixtureBuilderCreatesReleaseMatrixGitStates() {
        assumeTrue(IntegrationGitCli.isAvailable(), "git executable is required for release-matrix UI fixtures")
        val fixture = ReleaseMatrixGitFixtureBuilder.create(tempDirectory.resolve("fixture"))

        val primaryStatus = fixture.primaryRepository.statusLines()
        val ignoredStatus = fixture.primaryRepository.statusLines("--ignored")
        val secondaryStatus = fixture.secondaryRepository.statusLines()

        assertContains(primaryStatus, " M modified.txt")
        assertContains(primaryStatus, " D delete-me.txt")
        assertContains(primaryStatus, "R  rename-source.txt -> rename-target.txt")
        assertContains(primaryStatus, "M  already-staged.txt")
        assertContains(primaryStatus, "?? unversioned.txt")
        assertFalse(
            primaryStatus.any { line -> line.contains("ignored.txt") },
            "Ignored files must stay outside the committable fixture state.",
        )
        assertContains(ignoredStatus, "!! ignored.txt")
        assertContains(secondaryStatus, " M secondary-tracked.txt")
        assertContains(secondaryStatus, "?? secondary-unversioned.txt")
        assertEquals(
            fixture.bareRemote.root.toString(),
            fixture.primaryRepository.git("remote", "get-url", "origin").stdout.trim(),
        )
        assertEquals(
            "origin/main",
            fixture.primaryRepository.git("rev-parse", "--abbrev-ref", "--symbolic-full-name", "@{u}").stdout.trim(),
        )
    }

    @Test
    @Tag(RELEASE_MATRIX_SMOKE_TAG)
    fun startsIdeWithPluginFakeAiDependencyAndGitFixture() {
        assumeTrue(IntegrationGitCli.isAvailable(), "git executable is required for release-matrix UI fixtures")
        val fixture = ReleaseMatrixGitFixtureBuilder.create(tempDirectory.resolve("ide-fixture"))

        runReleaseMatrixIdeWithFixture(
            testName = "release-matrix-ui-harness",
            fixture = fixture,
        ) {
            val project = waitForReleaseMatrixProject()
            waitForProjectSmart(project)
            assertEquals("release-matrix-project", project.getName())
            assertTrue(
                utility(RemoteFakeAiAssistantProbe::class).isCommitMessageActionRegistered(),
                "Fake Copilot plugin did not register its commit message action.",
            )
            assertEquals(
                "AI Commit All release matrix message",
                utility(RemoteFakeAiAssistantProbe::class).generatedCommitMessageThroughDataContext(project),
            )
        }
    }

    @Test
    @Tag(RELEASE_MATRIX_SMOKE_TAG)
    fun commitToolWindowShowsPluginControlAndScreenshots() {
        assumeTrue(IntegrationGitCli.isAvailable(), "git executable is required for release-matrix UI fixtures")
        val fixture = ReleaseMatrixGitFixtureBuilder.createClean(tempDirectory.resolve("clean-ide-fixture"))

        runReleaseMatrixIdeWithFixture(
            testName = "release-matrix-ui-control",
            fixture = fixture,
        ) {
            val project = waitForReleaseMatrixProject()
            waitForProjectSmart(project)
            val probe = utility(RemoteFakeAiAssistantProbe::class)

            openToolWindow(COMMIT_TOOL_WINDOW_ID)
            waitFor(
                message = "AI Commit All control is visible in the Commit tool window",
                timeout = 90.seconds,
                interval = 1.seconds,
            ) {
                probe.openCommitToolWindow(project) && probe.isIdeFrameAndAiCommitAllControlVisible(project)
            }
            waitFor(
                message = "standard Commit and Push toolbar action is absent",
                timeout = 30.seconds,
                interval = 1.seconds,
                errorMessage = { "Primary commit actions: ${probe.primaryCommitActionIds()}" },
            ) {
                !probe.primaryCommitActionsContain(IDE_COMMIT_AND_PUSH_ACTION_ID)
            }

            val control = visibleAiCommitAllControl(project)
            assertEquals(AI_COMMIT_ALL_CONTROL_ACCESSIBLE_NAME, probe.aiCommitAllControlAccessibleName(project))
            assertEquals(DISABLED_CONTROL_ACCESSIBLE_DESCRIPTION, probe.aiCommitAllControlAccessibleDescription(project))
            assertFalse(probe.isAiCommitAllControlEnabled(project), "A clean fixture should leave all sections disabled.")

            listOf("AI", "Commit", "Push").forEach { section ->
                clickAiCommitAllSection(project, section)
            }
            assertEquals(DISABLED_CONTROL_ACCESSIBLE_DESCRIPTION, probe.aiCommitAllControlAccessibleDescription(project))

            val screenshotDirectory = releaseMatrixReportDirectory()
                .resolve("screenshots")
                .resolve("commit-control")
            val screenshots = probe.writeAiCommitAllControlScreenshots(project, screenshotDirectory.toString())
            assertEquals(2, screenshots.size)
            screenshots.forEach { screenshot ->
                val screenshotPath = Path.of(screenshot)
                assertTrue(Files.isRegularFile(screenshotPath), "Missing screenshot: $screenshot")
                assertTrue(Files.size(screenshotPath) > 0, "Screenshot is empty: $screenshot")
            }
        }
    }

    @Test
    fun fixtureBuilderCreatesAllStagedReleaseMatrixGitState() {
        assumeTrue(IntegrationGitCli.isAvailable(), "git executable is required for release-matrix UI fixtures")
        val fixture = ReleaseMatrixGitFixtureBuilder.createAllStaged(tempDirectory.resolve("all-staged-fixture"))

        assertContains(fixture.primaryRepository.statusLines(), "M  modified.txt")
        assertContains(fixture.primaryRepository.statusLines(), "D  delete-me.txt")
        assertContains(fixture.primaryRepository.statusLines(), "R  rename-source.txt -> rename-target.txt")
        assertContains(fixture.primaryRepository.statusLines(), "A  unversioned.txt")
        assertContains(fixture.secondaryRepository.statusLines(), "M  secondary-tracked.txt")
        assertContains(fixture.secondaryRepository.statusLines(), "A  secondary-unversioned.txt")
        assertFalse(
            fixture.primaryRepository.statusLines("--ignored").any { line -> line.contains("ignored.txt") && !line.startsWith("!!") },
            "Ignored files must stay outside the staged fixture state.",
        )
    }

    @Test
    @Tag(RELEASE_MATRIX_SMOKE_TAG)
    fun vcsShortcutTakeoverCanBeToggledInReleaseMatrixIde() {
        assumeTrue(IntegrationGitCli.isAvailable(), "git executable is required for release-matrix UI fixtures")
        val fixture = ReleaseMatrixGitFixtureBuilder.createCommitOnly(tempDirectory.resolve("shortcut-ide-fixture"))

        runReleaseMatrixIdeWithFixture(
            testName = "release-matrix-ui-shortcuts",
            fixture = fixture,
        ) {
            val project = openReleaseMatrixCommitToolWindow()
            val probe = utility(RemoteFakeAiAssistantProbe::class)

            val commitShortcutText = probe.registeredKeyboardShortcutText(AI_COMMIT_ALL_COMMIT_SHORTCUT_ACTION_ID).orEmpty()
            val pushShortcutText = probe.registeredKeyboardShortcutText(AI_COMMIT_ALL_PUSH_SHORTCUT_ACTION_ID).orEmpty()
            assertTrue(commitShortcutText.contains("K", ignoreCase = true), "Unexpected commit shortcut: $commitShortcutText")
            assertTrue(pushShortcutText.contains("K", ignoreCase = true), "Unexpected push shortcut: $pushShortcutText")
            probe.setUseVcsShortcutsForAiCommitAll(true)
            assertTrue(probe.useVcsShortcutsForAiCommitAll())
            assertTrue(
                probe.isShortcutActionEnabled(project, AI_COMMIT_ALL_COMMIT_SHORTCUT_ACTION_ID),
                "Commit shortcut takeover should be enabled when committable content is available.",
            )

            probe.setUseVcsShortcutsForAiCommitAll(false)
            assertFalse(probe.useVcsShortcutsForAiCommitAll())
            assertFalse(
                probe.isShortcutActionEnabled(project, AI_COMMIT_ALL_COMMIT_SHORTCUT_ACTION_ID),
                "Commit shortcut takeover should be disabled when the setting is off.",
            )
            probe.setUseVcsShortcutsForAiCommitAll(true)
        }
    }

    @Test
    @Tag(RELEASE_MATRIX_SMOKE_TAG)
    fun commitShortcutCreatesLocalCommitWhenTakeoverEnabled() {
        assumeTrue(IntegrationGitCli.isAvailable(), "git executable is required for release-matrix UI fixtures")
        val fixture = ReleaseMatrixGitFixtureBuilder.createCommitOnly(tempDirectory.resolve("commit-shortcut-fixture"))
        val initialCommitCount = fixture.primaryRepository.commitCount()

        runReleaseMatrixIdeWithFixture(
            testName = "release-matrix-ui-commit-shortcut",
            fixture = fixture,
        ) {
            val project = openReleaseMatrixCommitToolWindow()
            val probe = utility(RemoteFakeAiAssistantProbe::class)
            probe.setUseVcsShortcutsForAiCommitAll(true)
            assertTrue(probe.performAction(project, AI_COMMIT_ALL_COMMIT_SHORTCUT_ACTION_ID))
            waitForPrimaryRepositoryCommit(
                fixture = fixture,
                initialCommitCount = initialCommitCount,
                expectedMessage = GENERATED_COMMIT_MESSAGE,
            )
            assertEquals(emptyList(), fixture.primaryRepository.statusLines())
            writeGitEvidence("commit-shortcut", fixture)
        }
    }

    @Test
    fun pushShortcutCommitsAndPushesToTemporaryBareRemoteWhenTakeoverEnabled() {
        assumeTrue(IntegrationGitCli.isAvailable(), "git executable is required for release-matrix UI fixtures")
        val fixture = ReleaseMatrixGitFixtureBuilder.createCommitAndPush(tempDirectory.resolve("push-shortcut-fixture"))
        val initialCommitCount = fixture.primaryRepository.commitCount()
        val initialRemoteHead = fixture.bareRemote.remoteHead()

        runReleaseMatrixIdeWithFixture(
            testName = "release-matrix-ui-push-shortcut",
            fixture = fixture,
        ) {
            val project = openReleaseMatrixCommitToolWindow()
            val probe = utility(RemoteFakeAiAssistantProbe::class)
            probe.setUseVcsShortcutsForAiCommitAll(true)
            assertTrue(probe.performAction(project, AI_COMMIT_ALL_PUSH_SHORTCUT_ACTION_ID))
            waitForPrimaryRepositoryCommit(
                fixture = fixture,
                initialCommitCount = initialCommitCount,
                expectedMessage = GENERATED_COMMIT_MESSAGE,
            )
            waitFor(
                message = "temporary bare remote receives AI Commit All shortcut push",
                timeout = 60.seconds,
                interval = 1.seconds,
                errorMessage = { "Remote HEAD stayed at ${fixture.bareRemote.remoteHead()}" },
            ) {
                fixture.bareRemote.remoteHead() != initialRemoteHead &&
                    fixture.bareRemote.remoteHead() == fixture.primaryRepository.head()
            }
            writeGitEvidence("push-shortcut", fixture)
        }
    }

    @Test
    @Tag(RELEASE_MATRIX_SMOKE_TAG)
    fun pushShortcutPushesOutgoingOnlyLocalCommitWhenTakeoverEnabled() {
        assumeTrue(IntegrationGitCli.isAvailable(), "git executable is required for release-matrix UI fixtures")
        val fixture = ReleaseMatrixGitFixtureBuilder.createOutgoingOnly(tempDirectory.resolve("outgoing-only-shortcut-fixture"))
        val initialCommitCount = fixture.primaryRepository.commitCount()
        val outgoingHead = fixture.primaryRepository.head()
        val initialRemoteHead = fixture.bareRemote.remoteHead()

        runReleaseMatrixIdeWithFixture(
            testName = "release-matrix-ui-outgoing-only-push-shortcut",
            fixture = fixture,
        ) {
            val project = openReleaseMatrixCommitToolWindow()
            val probe = utility(RemoteFakeAiAssistantProbe::class)
            probe.setUseVcsShortcutsForAiCommitAll(true)
            waitFor(
                message = "outgoing-only fixture enables push shortcut takeover",
                timeout = 60.seconds,
                interval = 1.seconds,
            ) {
                probe.hasOutgoingCommitsToPush(project) &&
                    probe.isShortcutActionEnabled(project, AI_COMMIT_ALL_PUSH_SHORTCUT_ACTION_ID)
            }
            assertTrue(probe.performAction(project, AI_COMMIT_ALL_PUSH_SHORTCUT_ACTION_ID))
            waitFor(
                message = "outgoing-only local commit reaches temporary bare remote through shortcut",
                timeout = 60.seconds,
                interval = 1.seconds,
                errorMessage = { "Remote HEAD stayed at ${fixture.bareRemote.remoteHead()}" },
            ) {
                fixture.bareRemote.remoteHead() != initialRemoteHead && fixture.bareRemote.remoteHead() == outgoingHead
            }
            assertEquals(initialCommitCount, fixture.primaryRepository.commitCount())
            assertEquals(emptyList(), fixture.primaryRepository.statusLines())
            writeGitEvidence("outgoing-only-push-shortcut", fixture)
        }
    }

    @Test
    @Tag(RELEASE_MATRIX_SMOKE_TAG)
    fun aiSectionGeneratesCommitMessageWithoutCreatingCommit() {
        assumeTrue(IntegrationGitCli.isAvailable(), "git executable is required for release-matrix UI fixtures")
        val fixture = ReleaseMatrixGitFixtureBuilder.createCommitOnly(tempDirectory.resolve("ai-only-flow-fixture"))
        val initialCommitCount = fixture.primaryRepository.commitCount()

        runReleaseMatrixIdeWithFixture(
            testName = "release-matrix-ui-ai-only-flow",
            fixture = fixture,
        ) {
            val project = openReleaseMatrixCommitToolWindow()
            activateAiCommitAllSection(project, "AI")
            waitForCommitMessage(project, GENERATED_COMMIT_MESSAGE)
            assertEquals(initialCommitCount, fixture.primaryRepository.commitCount())
            assertTrue(
                fixture.primaryRepository.statusLines().isNotEmpty(),
                "AI-only generation must not consume the pending Git changes.",
            )
            writeGitEvidence("ai-only-flow", fixture)
        }
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "AICOMMITALL_TEST_REAL_AIR", matches = "true")
    fun bundledAirGeneratesAndPushesWithoutAssistantOrCopilot() {
        assertEquals("IU", releaseMatrixIdeProductCode())
        assertEquals("2026.3.1", requiredSystemProperty("aicommitall.ide.version"))
        val fixture = ReleaseMatrixGitFixtureBuilder.createCommitAndPush(tempDirectory.resolve("bundled-air"))
        val initialHead = fixture.primaryRepository.head()
        assertEquals(initialHead, fixture.bareRemote.remoteHead())
        val neutralProbe = createReleaseMatrixProbePlugin(tempDirectory.resolve("air-probe.zip"))

        runReleaseMatrixIdeWithFixture(
            testName = "release-matrix-real-air",
            fixture = fixture,
            installFakeAiPlugin = false,
            extraDisabledPluginIds = setOf("com.intellij.ml.llm", "com.github.copilot"),
            extraPluginPaths = listOf(neutralProbe),
            airAgentSettings = Path.of(
                requireNotNull(System.getenv("AICOMMITALL_AIR_AGENT_SETTINGS")) {
                    "Set AICOMMITALL_AIR_AGENT_SETTINGS to a configured Air test profile's options/agent.xml."
                },
            ),
        ) {
            val probe = utility(RemoteReleaseMatrixProbe::class)
            assertTrue(probe.isProviderPluginLoaded("com.intellij.air"))
            assertFalse(probe.isProviderPluginLoaded("com.intellij.ml.llm"))
            assertFalse(probe.isProviderPluginLoaded("com.github.copilot"))
            assertTrue(probe.isAiCommitAllPluginEnabled())
            val project = waitForReleaseMatrixProject()
            waitForProjectSmart(project)
            openToolWindow(COMMIT_TOOL_WINDOW_ID)
            val airAgent = utility(RemoteLiveAirTestAgent::class)
            waitFor(message = "configured Air agent authenticated and ready for generation", timeout = 2.minutes) {
                airAgent.ready(project)
            }
            waitFor(message = "Air-only Commit control enabled", timeout = 60.seconds) {
                probe.openCommitToolWindow(project) && probe.isAiCommitAllControlEnabled(project)
            }
            assertTrue(probe.activateAiCommitAllSection(project, "Push"))
            waitFor(message = "bundled Air generated, committed and pushed", timeout = 120.seconds) {
                fixture.primaryRepository.head() != initialHead &&
                    fixture.bareRemote.remoteHead() == fixture.primaryRepository.head()
            }
            assertTrue(fixture.primaryRepository.git("log", "-1", "--format=%B").stdout.isNotBlank())
            writeGitEvidence("bundled-air-push", fixture)
        }
    }

    @Test
    fun pluginLoadsWithoutAnyGenerationProvider() {
        assumeTrue(IntegrationGitCli.isAvailable(), "git executable is required for release-matrix UI fixtures")
        val fixture = ReleaseMatrixGitFixtureBuilder.createClean(tempDirectory.resolve("missing-fake-ai-dependency-fixture"))
        val probePluginPath = createReleaseMatrixProbePlugin(tempDirectory.resolve("release-matrix-probe-plugin.zip"))

        runReleaseMatrixIdeWithFixture(
            testName = "release-matrix-ui-missing-fake-ai-dependency",
            fixture = fixture,
            installFakeAiPlugin = false,
            extraDisabledPluginIds = setOf("com.intellij.ml.llm", "com.intellij.air", "com.github.copilot"),
            extraPluginPaths = listOf(probePluginPath),
        ) {
            waitForReleaseMatrixProject()
            val probe = utility(RemoteReleaseMatrixProbe::class)

            assertTrue(probe.isAiCommitAllPluginEnabled())
            assertTrue(probe.isAiCommitAllThreeSectionActionRegistered())
            writeGitEvidence(
                name = "missing-fake-ai-dependency",
                fixture = fixture,
                details = mapOf("aiCommitAllPluginEnabled" to probe.isAiCommitAllPluginEnabled().toString()),
            )
        }
    }

    @Test
    @Tag(RELEASE_MATRIX_SMOKE_TAG)
    fun missingAiActionStopsWithoutCommitOrPush() {
        fakeAiStopPathLeavesGitStateUnchanged(
            testNameSuffix = "missing-ai-action",
            expectFakeInvocation = false,
        ) { probe, _ ->
            probe.unregisterFakeAiAction()
        }
    }

    @Test
    fun unavailableAiCompletionSignalStopsWithoutCommitOrPush() {
        fakeAiStopPathLeavesGitStateUnchanged(
            testNameSuffix = "unavailable-ai-signal",
            expectFakeInvocation = false,
        ) { probe, _ ->
            probe.replaceFakeAiActionWithUnavailableSignal()
        }
    }

    @Test
    fun aiTimeoutStopsWithoutCommitOrPush() {
        fakeAiStopPathLeavesGitStateUnchanged(
            testNameSuffix = "ai-timeout",
        ) { probe, _ ->
            probe.setAiCompletionOptions(timeoutMillis = 1_000, checkIntervalMillis = 100)
            probe.setFakeAiBehavior("never-finishes")
        }
    }

    @Test
    @Tag(RELEASE_MATRIX_SMOKE_TAG)
    fun emptyGeneratedMessageStopsWithoutCommitOrPush() {
        fakeAiStopPathLeavesGitStateUnchanged(
            testNameSuffix = "empty-message",
        ) { probe, _ ->
            probe.setAiCompletionOptions(timeoutMillis = 5_000, checkIntervalMillis = 100)
            probe.setFakeAiBehavior("empty")
        }
    }

    @Test
    fun unchangedPrefilledMessageStopsBeforeCommitOrPush() {
        fakeAiStopPathLeavesGitStateUnchanged(testNameSuffix = "unchanged-prefilled-message") { probe, project ->
            probe.setClearCommitMessageBeforeGeneration(false)
            assertTrue(probe.setCommitMessageText(project, EXISTING_COMMIT_MESSAGE))
            probe.setFakeAiBehavior("unchanged")
        }
    }

    @Test
    @Tag(RELEASE_MATRIX_SMOKE_TAG)
    fun userEditedMessageStopsWithoutCommitOrPush() {
        fakeAiStopPathLeavesGitStateUnchanged(
            testNameSuffix = "user-edited-message",
            workflowIdleTimeout = 5.seconds,
            configure = { probe, _ ->
                probe.setAiCompletionOptions(timeoutMillis = 30_000, checkIntervalMillis = 100)
                probe.setFakeAiBehavior("never-finishes")
            },
            afterFakeInvocation = { probe, project ->
                probe.requestCommitMessageEditorFocus(project)
                waitFor(
                    message = "the Commit message editor receives keyboard focus",
                    timeout = 5.seconds,
                    interval = 100.milliseconds,
                ) { probe.commitMessageEditorHasFocus(project) }
                probe.postUserCommitMessageEdit(project, USER_EDITED_COMMIT_MESSAGE)
                waitFor(
                    message = "the Commit message editor applies the user input",
                    timeout = 5.seconds,
                    interval = 100.milliseconds,
                    errorMessage = { "draft=${probe.commitMessageText(project)}" },
                ) { probe.commitMessageText(project) == USER_EDITED_COMMIT_MESSAGE }
            },
        )
    }

    @Test
    @Tag(RELEASE_MATRIX_SMOKE_TAG)
    fun commitSectionCreatesLocalCommitWithStagingAreaDisabled() {
        commitSectionCreatesLocalCommitThroughCommitToolWindow(stagingAreaEnabled = false)
    }

    @Test
    @Tag(RELEASE_MATRIX_SMOKE_TAG)
    fun commitSectionCreatesLocalCommitWithStagingAreaEnabled() {
        commitSectionCreatesLocalCommitThroughCommitToolWindow(stagingAreaEnabled = true)
    }

    @Test
    @Tag(RELEASE_MATRIX_SMOKE_TAG)
    fun stagingAreaAiInvocationSeesExactMultiRootCommitUiPaths() {
        assumeTrue(IntegrationGitCli.isAvailable(), "git executable is required for release-matrix UI fixtures")
        val fixture = ReleaseMatrixGitFixtureBuilder.create(
            tempDirectory.resolve("staging-ai-paths-fixture"),
        )

        runReleaseMatrixIdeWithFixture(
            testName = "release-matrix-ui-staging-ai-paths",
            fixture = fixture,
        ) {
            val probe = utility(RemoteFakeAiAssistantProbe::class)
            probe.setGitStagingAreaEnabled(true)
            val project = openReleaseMatrixCommitToolWindow()
            waitForCommitWorkflowMode(project, stagingAreaEnabled = true)
            val expectedStagingSelectionPaths = listOf(
                fixture.primaryRepository.root.resolve("modified.txt"),
                fixture.primaryRepository.root.resolve("delete-me.txt"),
                fixture.primaryRepository.root.resolve("rename-target.txt"),
                fixture.primaryRepository.root.resolve("already-staged.txt"),
                fixture.primaryRepository.root.resolve("unversioned.txt"),
                fixture.secondaryRepository.root.resolve("secondary-tracked.txt"),
                fixture.secondaryRepository.root.resolve("secondary-unversioned.txt"),
            ).map { path -> path.toString().replace('\\', '/') }.sorted()
            waitFor(
                message = "staging tracker exposes every intended fixture path",
                timeout = 60.seconds,
                interval = 100.milliseconds,
                errorMessage = { "paths=${probe.stagingAreaSelectionPaths(project)}" },
            ) {
                probe.stagingAreaSelectionPaths(project) == expectedStagingSelectionPaths
            }
            val initialInvocationCount = probe.fakeAiInvocationCount()

            activateAiCommitAllSection(project, "AI")
            waitFor(
                message = "fake AI action observes staging-area Commit UI paths",
                timeout = 60.seconds,
                interval = 100.milliseconds,
                errorMessage = { probe.firstInvocationDiagnostic(project, initialInvocationCount) },
            ) {
                probe.fakeAiInvocationCount() > initialInvocationCount
            }

            val expectedPaths = listOf(
                fixture.primaryRepository.root.resolve("modified.txt"),
                fixture.primaryRepository.root.resolve("delete-me.txt"),
                fixture.primaryRepository.root.resolve("rename-source.txt"),
                fixture.primaryRepository.root.resolve("rename-target.txt"),
                fixture.primaryRepository.root.resolve("already-staged.txt"),
                fixture.primaryRepository.root.resolve("unversioned.txt"),
                fixture.secondaryRepository.root.resolve("secondary-tracked.txt"),
                fixture.secondaryRepository.root.resolve("secondary-unversioned.txt"),
            ).map { path -> path.toString().replace('\\', '/') }.sorted()
            assertEquals(expectedPaths, probe.commitUiPathsAtFakeAiInvocation())
            waitForCommitMessage(project, GENERATED_COMMIT_MESSAGE)
            waitForWorkflowIdle(project)
        }
    }

    private fun commitSectionCreatesLocalCommitThroughCommitToolWindow(stagingAreaEnabled: Boolean) {
        assumeTrue(IntegrationGitCli.isAvailable(), "git executable is required for release-matrix UI fixtures")
        val fixture = ReleaseMatrixGitFixtureBuilder.createCommitOnly(
            tempDirectory.resolve("commit-flow-fixture-${if (stagingAreaEnabled) "staging" else "changelists"}"),
        )
        val initialCommitCount = fixture.primaryRepository.commitCount()

        runReleaseMatrixIdeWithFixture(
            testName = "release-matrix-ui-commit-flow-${if (stagingAreaEnabled) "staging" else "changelists"}",
            fixture = fixture,
        ) {
            val probe = utility(RemoteFakeAiAssistantProbe::class)
            probe.setGitStagingAreaEnabled(stagingAreaEnabled)
            assertEquals(stagingAreaEnabled, probe.isGitStagingAreaEnabled())
            val project = openReleaseMatrixCommitToolWindow()
            waitForCommitWorkflowMode(project, stagingAreaEnabled)
            activateAiCommitAllSection(project, "Commit")
            waitForPrimaryRepositoryCommit(
                fixture = fixture,
                initialCommitCount = initialCommitCount,
                expectedMessage = GENERATED_COMMIT_MESSAGE,
                timeout = if (stagingAreaEnabled) 120.seconds else 60.seconds,
            )
            assertEquals(emptyList(), fixture.primaryRepository.statusLines())
            writeGitEvidence("commit-flow-${if (stagingAreaEnabled) "staging" else "changelists"}", fixture)
        }
    }

    @Test
    @Tag(RELEASE_MATRIX_SMOKE_TAG)
    fun pushSectionCommitsAndPushesToTemporaryBareRemote() {
        assumeTrue(IntegrationGitCli.isAvailable(), "git executable is required for release-matrix UI fixtures")
        val fixture = ReleaseMatrixGitFixtureBuilder.createCommitAndPush(tempDirectory.resolve("push-flow-fixture"))
        val initialCommitCount = fixture.primaryRepository.commitCount()
        val initialRemoteHead = fixture.bareRemote.remoteHead()

        runReleaseMatrixIdeWithFixture(
            testName = "release-matrix-ui-push-flow",
            fixture = fixture,
        ) {
            val project = openReleaseMatrixCommitToolWindow()
            activateAiCommitAllSection(project, "Push")
            waitForPrimaryRepositoryCommit(
                fixture = fixture,
                initialCommitCount = initialCommitCount,
                expectedMessage = GENERATED_COMMIT_MESSAGE,
            )
            waitFor(
                message = "temporary bare remote receives AI Commit All push",
                timeout = 60.seconds,
                interval = 1.seconds,
                errorMessage = { "Remote HEAD stayed at ${fixture.bareRemote.remoteHead()}" },
            ) {
                fixture.bareRemote.remoteHead() != initialRemoteHead &&
                    fixture.bareRemote.remoteHead() == fixture.primaryRepository.head()
            }
            writeGitEvidence("push-flow", fixture)
        }
    }

    @Test
    fun pushSectionPushesOutgoingOnlyLocalCommitToTemporaryBareRemote() {
        assumeTrue(IntegrationGitCli.isAvailable(), "git executable is required for release-matrix UI fixtures")
        val fixture = ReleaseMatrixGitFixtureBuilder.createOutgoingOnly(tempDirectory.resolve("outgoing-only-fixture"))
        val outgoingHead = fixture.primaryRepository.head()
        val initialRemoteHead = fixture.bareRemote.remoteHead()

        runReleaseMatrixIdeWithFixture(
            testName = "release-matrix-ui-outgoing-only-push",
            fixture = fixture,
        ) {
            val project = openReleaseMatrixCommitToolWindow()
            val probe = utility(RemoteFakeAiAssistantProbe::class)
            waitFor(
                message = "outgoing-only fixture enables push workflow",
                timeout = 60.seconds,
                interval = 1.seconds,
            ) {
                probe.hasOutgoingCommitsToPush(project) && probe.isAiCommitAllControlEnabled(project)
            }
            activateAiCommitAllSection(project, "Push")
            waitFor(
                message = "outgoing-only local commit reaches temporary bare remote",
                timeout = 60.seconds,
                interval = 1.seconds,
                errorMessage = { "Remote HEAD stayed at ${fixture.bareRemote.remoteHead()}" },
            ) {
                fixture.bareRemote.remoteHead() != initialRemoteHead && fixture.bareRemote.remoteHead() == outgoingHead
            }
            assertEquals(emptyList(), fixture.primaryRepository.statusLines())
            writeGitEvidence("outgoing-only-push", fixture)
        }
    }

    private fun fakeAiStopPathLeavesGitStateUnchanged(
        testNameSuffix: String,
        expectFakeInvocation: Boolean = true,
        workflowIdleTimeout: Duration = 60.seconds,
        afterFakeInvocation: (RemoteFakeAiAssistantProbe, Project) -> Unit = { _, _ -> },
        configure: (RemoteFakeAiAssistantProbe, Project) -> Unit,
    ) {
        assumeTrue(IntegrationGitCli.isAvailable(), "git executable is required for release-matrix UI fixtures")
        val fixture = ReleaseMatrixGitFixtureBuilder.createCommitAndPush(
            tempDirectory.resolve("$testNameSuffix-fixture"),
        )
        val initialState = GitStateSnapshot.capture(fixture)

        runReleaseMatrixIdeWithFixture(
            testName = "release-matrix-ui-$testNameSuffix-stop",
            fixture = fixture,
        ) {
            val project = openReleaseMatrixCommitToolWindow()
            val probe = utility(RemoteFakeAiAssistantProbe::class)
            configure(probe, project)
            val initialInvocationCount = probe.fakeAiInvocationCount()
            activateAiCommitAllSection(project, "Push")
            if (expectFakeInvocation) {
                waitFor(
                    message = "fake AI action is invoked for $testNameSuffix",
                    timeout = 30.seconds,
                    interval = 100.milliseconds,
                    errorMessage = { probe.firstInvocationDiagnostic(project, initialInvocationCount) },
                ) {
                    probe.fakeAiInvocationCount() > initialInvocationCount
                }
                afterFakeInvocation(probe, project)
            }
            waitForWorkflowIdle(project, timeout = workflowIdleTimeout)
            initialState.assertUnchanged(fixture)
            writeGitEvidence(
                name = "$testNameSuffix-stop",
                fixture = fixture,
                details = initialState.evidence("initial"),
            )
        }
    }

    private fun Driver.openReleaseMatrixCommitToolWindow(): Project {
        val project = waitForReleaseMatrixProject()
        waitForProjectSmart(project)
        val probe = utility(RemoteFakeAiAssistantProbe::class)
        openToolWindow(COMMIT_TOOL_WINDOW_ID)
        assertTrue(probe.openCommitToolWindow(project))
        waitFor(
            message = "IDE window and AI Commit All control are visible before clicking",
            timeout = 60.seconds,
            interval = 1.seconds,
        ) {
            probe.openCommitToolWindow(project) && probe.isIdeFrameAndAiCommitAllControlVisible(project)
        }
        waitFor(
            message = "AI Commit All control is enabled before workflow activation",
            timeout = 60.seconds,
            interval = 1.seconds,
            errorMessage = {
                "controlEnabled=${probe.isAiCommitAllControlEnabled(project)}, " +
                    "hasCommittableContent=${probe.hasCommittableContent(project)}, " +
                    "hasOutgoingCommits=${probe.hasOutgoingCommitsToPush(project)}, " +
                    "description=${probe.aiCommitAllControlAccessibleDescription(project)}"
            },
        ) {
            probe.isAiCommitAllControlEnabled(project)
        }
        return project
    }

    private fun RemoteFakeAiAssistantProbe.firstInvocationDiagnostic(project: Project, initial: Int): String = "initialInvocations=$initial, invocations=${fakeAiInvocationCount()}, " +
        "registered=${isCommitMessageActionRegistered()}, pathsAtInvocation=${commitUiPathsAtFakeAiInvocation()}, " +
        "controlEnabled=${isAiCommitAllControlEnabled(project)}, " +
        "description=${aiCommitAllControlAccessibleDescription(project)}, " +
        "handler=${commitWorkflowHandlerClassName(project)}, hasCommittableContent=${hasCommittableContent(project)}"

    private fun Driver.visibleAiCommitAllControl(project: Project) {
        val probe = utility(RemoteFakeAiAssistantProbe::class)
        waitFor(
            message = "IDE window and AI Commit All control are visible before in-process input dispatch",
            timeout = 30.seconds,
            interval = 1.seconds,
        ) {
            probe.openCommitToolWindow(project) && probe.isIdeFrameAndAiCommitAllControlVisible(project)
        }
    }

    private fun Driver.clickAiCommitAllSection(
        project: Project,
        section: String,
    ) {
        val probe = utility(RemoteFakeAiAssistantProbe::class)
        visibleAiCommitAllControl(project)
        assertTrue(
            probe.clickAiCommitAllSection(project, section),
            "AI Commit All $section section was not visible for in-process click dispatch.",
        )
    }

    private fun Driver.activateAiCommitAllSection(
        project: Project,
        section: String,
    ) {
        val probe = utility(RemoteFakeAiAssistantProbe::class)
        visibleAiCommitAllControl(project)
        assertTrue(
            probe.activateAiCommitAllSection(project, section),
            "AI Commit All $section section was not available for in-process action activation.",
        )
    }

    private fun Driver.waitForWorkflowIdle(
        project: Project,
        timeout: Duration = 60.seconds,
    ) {
        val probe = utility(RemoteFakeAiAssistantProbe::class)
        waitFor(
            message = "AI Commit All workflow returns to idle",
            timeout = timeout,
            interval = 1.seconds,
            errorMessage = { "description=${probe.aiCommitAllControlAccessibleDescription(project)}" },
        ) {
            !probe.aiCommitAllControlAccessibleDescription(project).orEmpty().contains("running")
        }
    }

    private fun Driver.waitForGitSelectionPaths(
        project: Project,
        expectedPaths: Set<Path>,
    ) {
        val expected = expectedPaths
            .map { path -> path.toAbsolutePath().normalize().toString().replace('\\', '/') }
            .toSet()
        val probe = utility(RemoteFakeAiAssistantProbe::class)
        waitFor(
            message = "release matrix Git selection contains the complete fixture",
            timeout = 60.seconds,
            interval = 1.seconds,
            errorMessage = { "expected=$expected, actual=${probe.gitSelectionPaths(project)}" },
        ) {
            probe.gitSelectionPaths(project).toSet().containsAll(expected)
        }
    }

    private fun Driver.waitForCommitWorkflowMode(
        project: Project,
        stagingAreaEnabled: Boolean,
    ) {
        val probe = utility(RemoteFakeAiAssistantProbe::class)
        waitFor(
            message = "Commit workflow mode matches stagingAreaEnabled=$stagingAreaEnabled",
            timeout = 30.seconds,
            interval = 1.seconds,
            errorMessage = { "handler=${probe.commitWorkflowHandlerClassName(project)}" },
        ) {
            val handlerClass = probe.commitWorkflowHandlerClassName(project) ?: return@waitFor false
            handlerClass.isNotBlank() && (handlerClass.contains("GitStageCommitWorkflowHandler") == stagingAreaEnabled)
        }
    }

    private fun Driver.waitForCommitMessage(
        project: Project,
        expectedMessage: String,
    ) {
        val probe = utility(RemoteFakeAiAssistantProbe::class)
        waitFor(
            message = "Commit message becomes '$expectedMessage'",
            timeout = 60.seconds,
            interval = 1.seconds,
            errorMessage = { "message=${probe.commitMessageText(project)}" },
        ) {
            probe.commitMessageText(project) == expectedMessage
        }
    }

    private fun waitForPrimaryRepositoryCommit(
        fixture: ReleaseMatrixGitFixture,
        initialCommitCount: Int,
        expectedMessage: String,
        timeout: Duration = 60.seconds,
    ) {
        waitFor(
            message = "AI Commit All creates local commit '$expectedMessage'",
            timeout = timeout,
            interval = 1.seconds,
            errorMessage = { "Latest commit: ${fixture.primaryRepository.latestCommitSubject()}" },
        ) {
            fixture.primaryRepository.commitCount() > initialCommitCount &&
                fixture.primaryRepository.latestCommitSubject() == expectedMessage
        }
    }

    private fun writeGitEvidence(
        name: String,
        fixture: ReleaseMatrixGitFixture,
        details: Map<String, String> = emptyMap(),
    ): Path {
        val evidenceDirectory = releaseMatrixReportDirectory().resolve("git-evidence")
        Files.createDirectories(evidenceDirectory)
        val evidenceFile = evidenceDirectory.resolve("$name.txt")
        val lines = buildList {
            add("name=$name")
            add("project=${fixture.projectDirectory}")
            add("primary.root=${fixture.primaryRepository.root}")
            add("primary.commitCount=${fixture.primaryRepository.commitCount()}")
            add("primary.head=${fixture.primaryRepository.head()}")
            add("primary.latestSubject=${fixture.primaryRepository.latestCommitSubject()}")
            add("primary.status=${fixture.primaryRepository.statusLines().joinToString(separator = "|")}")
            add("remote.root=${fixture.bareRemote.root}")
            add("remote.main=${fixture.bareRemote.remoteHead()}")
            details.toSortedMap().forEach { (key, value) -> add("$key=$value") }
        }
        Files.write(evidenceFile, lines)
        return evidenceFile
    }

    private fun releaseMatrixReportDirectory(): Path = Path.of(
        "build",
        "reports",
        "releaseMatrixUiTest",
        releaseMatrixIdeProductCode(),
    ).toAbsolutePath()

    private fun runReleaseMatrixIdeWithFixture(
        testName: String,
        fixture: ReleaseMatrixGitFixture,
        installFakeAiPlugin: Boolean = true,
        extraDisabledPluginIds: Set<String> = emptySet(),
        extraPluginPaths: List<Path> = emptyList(),
        airAgentSettings: Path? = null,
        block: Driver.() -> Unit,
    ) {
        val ideProductCode = releaseMatrixIdeProductCode()
        val ideVersion = requiredSystemProperty("aicommitall.ide.version")
        val pluginPath = Path.of(requiredSystemProperty("path.to.build.plugin"))
        val fakeAiPluginPath = Path.of(requiredSystemProperty("aicommitall.fake.ai.plugin.path"))
        val handlesLicenseRestart = ideProductCode in LICENSE_RESTART_PRODUCT_CODES &&
            isInReleaseLine(ideVersion, INTELLIJ_2026_2_RELEASE_LINE)
        val exercisesSyntheticLicenseRestart = handlesLicenseRestart &&
            System.getenv("AICOMMITALL_EXERCISE_LICENSE_RESTART") == "true"
        val bootstrapProjectDirectory = if (ideProductCode == "IU") {
            Files.createDirectory(tempDirectory.resolve("release-matrix-startup-bootstrap")).also { directory ->
                Files.list(directory).use { children -> check(children.findAny().isEmpty) }
            }
        } else {
            null
        }
        val bootstrapProjectName = bootstrapProjectDirectory?.fileName?.toString() ?: "WelcomeScreen"
        val licenseRestartMarker = tempDirectory
            .resolve("$testName-license-restart.txt")
            .toAbsolutePath()
        Files.deleteIfExists(licenseRestartMarker)
        Files.deleteIfExists(licenseRestartShutdownRequestPath(licenseRestartMarker))
        var restartedPreflightRun: BackgroundRun? = null
        // Both sides of a license restart must reopen the same Starter system directory.
        val contextName = starterContextName(ideVersion, testName, releaseMatrixContextSequence)
        println("AI Commit All release-matrix Starter context: test=$testName, starterContext=$contextName")

        runLicenseRestartOuterLifecycle(
            hasExactRestartMarker = {
                readLicenseRestartMarker(licenseRestartMarker)
                    ?.hasExactLicenseRestartContract(LICENSE_RESTART_STARTED_STATE, ideProductCode) == true
            },
            isExactRestartSessionLoss = Throwable::isExactLicenseRestartSessionLoss,
            closeRestartedPreflight = {
                closeRestartedLicensePreflight(licenseRestartMarker, ideProductCode)
                val preflightRun = requireNotNull(restartedPreflightRun) {
                    "The exact $ideProductCode 2026.2 license restart has no retained Starter run."
                }
                if (preflightRun.driver.isConnected) {
                    preflightRun.driver.close()
                }
                waitFor(
                    message = "the original Starter process handle is closed",
                    timeout = 60.seconds,
                    interval = 100.milliseconds,
                ) {
                    !preflightRun.process.isAlive
                }
                restartedPreflightRun = null
            },
        ) { freshContext ->
            val context = Starter.newContext(
                testName = contextName,
                testCase = TestCase(
                    ideProductProvider(ideProductCode),
                    bootstrapProjectDirectory?.let { directory -> LocalProjectInfo(directory) } ?: NoProject,
                ).withVersion(ideVersion),
                preserveSystemDir = freshContext,
            ).apply {
                attachCoverageAgentIfRequested()
                addProjectToTrustedLocations(projectPath = fixture.projectDirectory, addParentDir = false)
                bootstrapProjectDirectory?.let { directory ->
                    addProjectToTrustedLocations(projectPath = directory, addParentDir = false)
                }
                if (handlesLicenseRestart) {
                    applyVMOptionsPatch {
                        addSystemProperty(LICENSE_RESTART_MARKER_PROPERTY, licenseRestartMarker.toString())
                        if (exercisesSyntheticLicenseRestart && !freshContext) {
                            addSystemProperty(SYNTHETIC_LICENSE_RESTART_PROOF_PROPERTY, "true")
                        } else {
                            clearSystemProperty(SYNTHETIC_LICENSE_RESTART_PROOF_PROPERTY)
                        }
                    }
                }
                val pluginConfigurator = PluginConfigurator(this)
                airAgentSettings?.let { settings ->
                    val options = Files.createDirectories(pluginConfigurator.disabledPluginsPath.parent.resolve("options"))
                    Files.copy(settings, options.resolve("agent.xml"), REPLACE_EXISTING)
                }
                if (!freshContext) {
                    Files.deleteIfExists(pluginConfigurator.disabledPluginsPath)
                }
                pluginConfigurator
                    .disablePlugins(
                        RELEASE_MATRIX_DISABLED_PLUGIN_IDS + extraDisabledPluginIds +
                            if (installFakeAiPlugin) setOf("com.intellij.air", "com.intellij.ml.llm") else emptySet(),
                    )
                    .apply {
                        extraPluginPaths.forEach { pluginPath -> installPluginFromPath(pluginPath) }
                        if (installFakeAiPlugin) {
                            installPluginFromPath(fakeAiPluginPath)
                        }
                        installPluginFromPath(pluginPath)
                    }
            }

            val prepareStartup: Driver.() -> Unit = {
                if (bootstrapProjectDirectory != null) {
                    waitFor(
                        message = "the owned empty IU bootstrap is the sole startup project",
                        timeout = 120.seconds,
                        interval = 1.seconds,
                        errorMessage = { "openProjects=${getOpenProjects().map { project -> project.getName() }}" },
                    ) {
                        getOpenProjects().map { project -> project.getName() } == listOf(bootstrapProjectName)
                    }
                }
                val initialProjectNames = getOpenProjects().map { project -> project.getName() }
                check(isReleaseMatrixBootstrapProjectSet(initialProjectNames, bootstrapProjectName)) {
                    "Unexpected projects during startup preparation: $initialProjectNames"
                }
                if (bootstrapProjectDirectory != null) {
                    check(initialProjectNames == listOf(bootstrapProjectName)) {
                        "The empty IU bootstrap must be the sole startup project: $initialProjectNames"
                    }
                }
                var probe = releaseMatrixStartupProbe(installFakeAiPlugin)
                if (handlesLicenseRestart && !freshContext) {
                    waitFor(
                        message = "the $ideProductCode 2026.2 license preflight resolves",
                        timeout = 120.seconds,
                        interval = 1.seconds,
                        errorMessage = {
                            "marker=${readLicenseRestartMarker(licenseRestartMarker)}, " +
                                "driverConnected=$isConnected, " +
                                "activeLicense=${runCatching { probe.isIdeLicenseActive() }.getOrNull()}, " +
                                "ultimateEnableAttemptCompleted=" +
                                "${runCatching { probe.isUltimateEnableAttemptCompleted() }.getOrNull()}, " +
                                "probe=${runCatching { probe.licenseRestartHandlingDiagnostic() }.getOrNull()}"
                        },
                    ) {
                        val hasRestartMarker = Files.isRegularFile(licenseRestartMarker)
                        val isLicenseActive = !hasRestartMarker && probe.isIdeLicenseActive()
                        val isUltimateEnableAttemptCompleted = !hasRestartMarker &&
                            !isLicenseActive &&
                            ideProductCode == "PY" &&
                            probe.isUltimateEnableAttemptCompleted()
                        isLicenseRestartPreflightResolved(
                            productCode = ideProductCode,
                            hasRestartMarker = hasRestartMarker,
                            isLicenseActive = isLicenseActive,
                            isUltimateEnableAttemptCompleted = isUltimateEnableAttemptCompleted,
                        )
                    }
                    if (Files.isRegularFile(licenseRestartMarker)) {
                        waitFor(
                            message = "the original Driver disconnects for the license restart",
                            timeout = 60.seconds,
                            interval = 1.seconds,
                        ) {
                            !isConnected
                        }
                        waitFor(
                            message = "the original Driver transport reconnects after the license restart",
                            timeout = 60.seconds,
                            interval = 1.seconds,
                            errorMessage = {
                                "marker=${readLicenseRestartMarker(licenseRestartMarker)}, " +
                                    "driverConnected=$isConnected"
                            },
                        ) {
                            isConnected
                        }
                        waitFor(
                            message = "the restarted IDE publishes the exact lifecycle marker",
                            timeout = 60.seconds,
                            interval = 100.milliseconds,
                            errorMessage = {
                                "marker=${readLicenseRestartMarker(licenseRestartMarker)}"
                            },
                        ) {
                            readLicenseRestartMarker(licenseRestartMarker)
                                ?.hasExactLicenseRestartContract(
                                    LICENSE_RESTART_STARTED_STATE,
                                    ideProductCode,
                                ) == true
                        }
                        probe = releaseMatrixStartupProbe(installFakeAiPlugin)
                        probe.licenseRestartHandlingDiagnostic()
                        error(
                            "Starter unexpectedly retained a usable remote session after the exact " +
                                "$ideProductCode 2026.2 license restart.",
                        )
                    }
                }

                waitFor(
                    message = "release matrix plugin actions are stable after product-plugin enablement",
                    timeout = 120.seconds,
                    interval = 1.seconds,
                    errorMessage = {
                        "licenseRestartMarker=${readLicenseRestartMarker(licenseRestartMarker)}, " +
                            "probe=${runCatching { probe.licenseRestartHandlingDiagnostic() }.getOrNull()}"
                    },
                ) {
                    val productPluginsStable = isReleaseMatrixProductPluginsStable(
                        productCode = ideProductCode,
                        observerInstalled = probe.isUltimateEnableAttemptObserverInstalled(),
                        startupStateAlreadySettled = probe.isUltimateStartupStateAlreadySettled(),
                        enableAttemptCompleted = probe.isUltimateEnableAttemptCompleted(),
                    )
                    productPluginsStable && (
                        !installFakeAiPlugin ||
                            (
                                probe.isAiCommitAllPluginEnabled() &&
                                    probe.isAiCommitAllThreeSectionActionRegistered() &&
                                    utility(RemoteFakeAiAssistantProbe::class).isCommitMessageActionRegistered()
                                )
                        )
                }
                check(
                    readLicenseRestartMarker(licenseRestartMarker)?.get("state") != LICENSE_RESTART_LOOP_STATE,
                ) {
                    "A second exact $ideProductCode 2026.2 license restart was requested in the fresh context: " +
                        readLicenseRestartMarker(licenseRestartMarker)
                }
                if (installFakeAiPlugin) {
                    utility(RemoteFakeAiAssistantProbe::class).resetReleaseMatrixSettings()
                }
            }
            val runScenario: Driver.() -> Unit = {
                runReleaseMatrixStartupLifecycle(
                    prepareStartup = { prepareStartup() },
                    openFixture = {
                        val bootstrapProjects = getOpenProjects()
                        val bootstrapProjectNames = bootstrapProjects.map { project -> project.getName() }
                        check(isReleaseMatrixBootstrapProjectSet(bootstrapProjectNames, bootstrapProjectName)) {
                            "Unexpected projects before fixture opening: $bootstrapProjectNames"
                        }
                        bootstrapProjects.forEach { project -> waitForBootstrapReady(project, installFakeAiPlugin) }
                        reportReleaseMatrixPhase(testName, freshContext, "startup-ready", bootstrapProjectNames)
                        requireNotNull(
                            releaseMatrixStartupProbe(installFakeAiPlugin)
                                .openFixtureInSameWindow(fixture.projectDirectory.toString(), bootstrapProjects.singleOrNull()),
                        ) {
                            "The release-matrix fixture did not open after startup readiness."
                        }.also {
                            reportReleaseMatrixPhase(testName, freshContext, "fixture-opened")
                        }
                    },
                    waitForFixtureSmart = { project ->
                        waitForProjectSmart(project)
                        val scenarioProjects = getOpenProjects().map { openProject -> openProject.getName() }
                        check(scenarioProjects == listOf("release-matrix-project")) {
                            "The fixture must be the sole scenario project: $scenarioProjects"
                        }
                    },
                    scenario = {
                        println(
                            "AI Commit All release-matrix lifecycle: test=$testName, " +
                                "context=${if (freshContext) "fresh" else "initial"}, scenario=started",
                        )
                        var blockCompleted = false
                        try {
                            block()
                            blockCompleted = true
                        } finally {
                            if (installFakeAiPlugin && blockCompleted) {
                                waitForOpenProjectSmart()
                            }
                        }
                        reportReleaseMatrixPhase(testName, freshContext, "scenario-completed")
                    },
                )
            }
            val backgroundRun = context.runIdeWithDriver()
            if (handlesLicenseRestart && !freshContext) {
                try {
                    backgroundRun.driver.withContext {
                        runScenario()
                    }
                    backgroundRun.closeIdeAndWait()
                } catch (error: Throwable) {
                    val exactRestartFailure =
                        readLicenseRestartMarker(licenseRestartMarker)
                            ?.hasExactLicenseRestartContract(
                                LICENSE_RESTART_STARTED_STATE,
                                ideProductCode,
                            ) == true &&
                            error.isExactLicenseRestartSessionLoss()
                    if (exactRestartFailure) {
                        restartedPreflightRun = backgroundRun
                    } else {
                        backgroundRun.closeIdeAndWait()
                    }
                    throw error
                }
            } else {
                try {
                    backgroundRun.useDriverAndCloseIde {
                        runScenario()
                    }
                } finally {
                    if (ideVersion == "2026.3.1" && !backgroundRun.process.isAlive) {
                        // Each isolated fixture can leave over a GiB of indexes. Starter keeps its logs separately.
                        context.wipeSystemDir()
                    }
                }
            }
        }
    }

    private fun closeRestartedLicensePreflight(
        markerPath: Path,
        ideProductCode: String,
    ) {
        val marker = requireNotNull(readLicenseRestartMarker(markerPath)) {
            "The exact 2026.2 license restart marker disappeared before cleanup: $markerPath"
        }
        check(marker.hasExactLicenseRestartContract(LICENSE_RESTART_STARTED_STATE, ideProductCode)) {
            "Refusing to clean up a non-exact license restart marker: $marker"
        }
        writeLicenseRestartMarker(
            markerPath,
            marker + ("state" to LICENSE_RESTART_SHUTDOWN_REQUESTED_STATE),
        )
        Files.createFile(licenseRestartShutdownRequestPath(markerPath))
        waitFor(
            message = "the restarted IDE accepts supported application shutdown",
            timeout = 60.seconds,
            interval = 100.milliseconds,
            errorMessage = { "marker=${readLicenseRestartMarker(markerPath)}" },
        ) {
            readLicenseRestartMarker(markerPath)
                ?.hasExactLicenseRestartContract(
                    LICENSE_RESTART_SHUTDOWN_ACCEPTED_STATE,
                    ideProductCode,
                ) == true
        }

        val acceptedMarker = requireNotNull(readLicenseRestartMarker(markerPath))
        val restartPid = requireNotNull(acceptedMarker["restartPid"]?.toLongOrNull()) {
            "The accepted license restart marker has no restart PID: $acceptedMarker"
        }
        waitFor(
            message = "the restarted IDE process exits",
            timeout = 2.minutes,
            interval = 100.milliseconds,
            errorMessage = {
                "restartPid=$restartPid, alive=${ProcessHandle.of(restartPid).map(ProcessHandle::isAlive).orElse(false)}"
            },
        ) {
            ProcessHandle.of(restartPid).map { process -> !process.isAlive }.orElse(true)
        }

        val ports = listOf("jmxPort", "rmiPort", "rpcPort").associateWith { key ->
            requireNotNull(acceptedMarker[key]?.toIntOrNull()) {
                "The accepted license restart marker has no $key: $acceptedMarker"
            }
        }
        waitFor(
            message = "the restarted IDE releases Driver ports",
            timeout = 60.seconds,
            interval = 100.milliseconds,
            errorMessage = {
                "occupiedPorts=" + ports.filterValues { port ->
                    !PortUtil.isPortAvailable(InetAddress.getLoopbackAddress(), port)
                }
            },
        ) {
            ports.values.all { port ->
                PortUtil.isPortAvailable(InetAddress.getLoopbackAddress(), port)
            }
        }
        println(
            "AI Commit All release-matrix lifecycle: restartPid=$restartPid, " +
                "shutdown=accepted, process=exited, ports=released",
        )
    }

    private fun IDETestContext.attachCoverageAgentIfRequested() {
        val agentJar = System.getProperty("aicommitall.coverage.agent.jar")
            ?.takeIf { value -> value.isNotBlank() } ?: return
        val execFile = System.getProperty("aicommitall.coverage.exec.file")
            ?.takeIf { value -> value.isNotBlank() } ?: return
        val classDumpDir = System.getProperty("aicommitall.coverage.class.dump.dir")
            ?.takeIf { value -> value.isNotBlank() }
            ?.let(Path::of)
            ?: error("JaCoCo class dump directory is required when release-matrix UI coverage is enabled.")
        if (!Files.isRegularFile(Path.of(agentJar))) {
            return
        }
        Path.of(execFile).parent?.let { parent -> Files.createDirectories(parent) }
        Files.createDirectories(classDumpDir)
        applyVMOptionsPatch {
            addLine(
                line = "-javaagent:$agentJar=destfile=$execFile,append=true,output=file," +
                    "includes=pl.devopssolutions.aicommitall.*," +
                    "excludes=pl.devopssolutions.aicommitall.integration.*," +
                    "inclnolocationclasses=true," +
                    "classdumpdir=$classDumpDir",
                filterPrefix = "-javaagent:$agentJar",
            )
        }
    }

    private fun createReleaseMatrixProbePlugin(outputFile: Path): Path {
        val classesRoot = Path.of(FakeAiAssistantProbe::class.java.protectionDomain.codeSource.location.toURI())
        val packageRoot = classesRoot.resolve("pl/devopssolutions/aicommitall/integration/fakeai")
        require(Files.isDirectory(packageRoot)) {
            "Fake AI probe classes directory was not found: $packageRoot"
        }

        val jarFile = outputFile.parent.resolve("release-matrix-probe-plugin.jar")
        ZipOutputStream(Files.newOutputStream(jarFile)).use { jar ->
            jar.putTextEntry("META-INF/plugin.xml", RELEASE_MATRIX_PROBE_PLUGIN_XML)
            Files.walk(packageRoot).use { paths ->
                paths
                    .filter(Files::isRegularFile)
                    .forEach { classFile ->
                        val entryName = "pl/devopssolutions/aicommitall/integration/fakeai/" +
                            packageRoot.relativize(classFile).toString().replace(File.separatorChar, '/')
                        jar.putFileEntry(entryName, classFile)
                    }
            }
        }

        ZipOutputStream(Files.newOutputStream(outputFile)).use { zip ->
            zip.putFileEntry(
                "release-matrix-probe-plugin/lib/release-matrix-probe-plugin.jar",
                jarFile,
            )
        }
        return outputFile
    }

    private fun ZipOutputStream.putTextEntry(
        name: String,
        text: String,
    ) {
        putNextEntry(ZipEntry(name))
        write(text.toByteArray(StandardCharsets.UTF_8))
        closeEntry()
    }

    private fun ZipOutputStream.putFileEntry(
        name: String,
        source: Path,
    ) {
        putNextEntry(ZipEntry(name))
        Files.newInputStream(source).use { input -> input.copyTo(this) }
        closeEntry()
    }

    private fun Driver.waitForReleaseMatrixProject(): Project = waitForOne(
        message = "release matrix project opens",
        timeout = 60.seconds,
        interval = 1.seconds,
        getter = { getOpenProjects() },
        checker = { project -> project.getName() == "release-matrix-project" },
    )

    private fun Driver.waitForOpenProjectSmart() {
        getOpenProjects()
            .firstOrNull { project -> project.getName() == "release-matrix-project" }
            ?.let { project -> waitForProjectSmart(project) }
    }

    private fun Driver.waitForProjectSmart(project: Project) {
        val dumbService = service<DumbService>(project)
        waitFor(
            message = "release matrix project indexing is idle",
            timeout = 120.seconds,
            interval = 1.seconds,
        ) {
            !dumbService.isDumb()
        }
    }

    private fun Driver.waitForBootstrapReady(project: Project, installFakeAiPlugin: Boolean) {
        val dumbService = service<DumbService>(project)
        val probe = releaseMatrixStartupProbe(installFakeAiPlugin)
        waitFor(
            message = "bootstrap indexing and Python auto-import registration are settled",
            timeout = 120.seconds,
            interval = 1.seconds,
            errorMessage = {
                "project=${project.getName()}, projectSmart=${!dumbService.isDumb()}, " +
                    "autoImportRegistrationSettled=" +
                    "${probe.isPythonAutoImportRegistrationSettled(project)}"
            },
        ) {
            probe.isPythonAutoImportRegistrationSettled(project) && !dumbService.isDumb()
        }
    }

    private fun Driver.releaseMatrixStartupProbe(installFakeAiPlugin: Boolean): ReleaseMatrixStartupProbe = if (installFakeAiPlugin) {
        utility(RemoteFakeAiAssistantProbe::class)
    } else {
        utility(RemoteReleaseMatrixProbe::class)
    }

    private fun reportReleaseMatrixPhase(
        testName: String,
        freshContext: Boolean,
        phase: String,
        bootstrapProjectNames: List<String> = emptyList(),
    ) {
        println(
            "AI Commit All release-matrix lifecycle: test=$testName, " +
                "context=${if (freshContext) "fresh" else "initial"}, phase=$phase, " +
                "bootstrapProjects=$bootstrapProjectNames",
        )
    }

    private fun releaseMatrixIdeProductCode(): String = requiredSystemProperty("aicommitall.ide.product")

    private fun ideProductProvider(productCode: String): IdeInfo = when (productCode) {
        "IU" -> IdeInfo.IdeaUltimate
        "PY" -> IdeInfo.PyCharm
        "WS" -> IdeInfo.WebStorm
        else -> error("Unsupported release-matrix IDE product: $productCode")
    }

    private fun requiredSystemProperty(name: String): String {
        val value = System.getProperty(name)?.takeIf { propertyValue -> propertyValue.isNotBlank() }
        return requireNotNull(value) {
            "Missing required system property: $name"
        }
    }
}

@Remote("pl.devopssolutions.aicommitall.integration.fakeai.FakeAiAssistantProbe", plugin = "com.github.copilot")
private interface RemoteFakeAiAssistantProbe : ReleaseMatrixStartupProbe {
    fun isCommitMessageActionRegistered(): Boolean
    fun primaryCommitActionsContain(actionId: String): Boolean
    fun primaryCommitActionIds(): List<String>
    fun openCommitToolWindow(project: Project): Boolean
    fun activateCommitToolWindow(project: Project): Boolean
    fun isAiCommitAllControlShowing(project: Project): Boolean
    fun isIdeFrameAndAiCommitAllControlVisible(project: Project): Boolean
    fun clickAiCommitAllSection(project: Project, section: String): Boolean
    fun activateAiCommitAllSection(project: Project, section: String): Boolean
    fun aiCommitAllControlAccessibleName(project: Project): String?
    fun aiCommitAllControlAccessibleDescription(project: Project): String?
    fun isAiCommitAllControlEnabled(project: Project): Boolean
    fun writeAiCommitAllControlScreenshots(
        project: Project,
        outputDirectory: String,
    ): List<String>

    fun generatedCommitMessageThroughDataContext(project: Project): String
    fun registeredKeyboardShortcutText(actionId: String): String?
    fun setUseVcsShortcutsForAiCommitAll(enabled: Boolean)
    fun useVcsShortcutsForAiCommitAll(): Boolean
    fun isShortcutActionEnabled(
        project: Project,
        actionId: String,
    ): Boolean

    fun hasOutgoingCommitsToPush(project: Project): Boolean
    fun hasCommittableContent(project: Project): Boolean
    fun stagingAreaSelectionPaths(project: Project): List<String>
    fun gitSelectionPaths(project: Project): List<String>
    fun setGitStagingAreaEnabled(enabled: Boolean)
    fun isGitStagingAreaEnabled(): Boolean
    fun commitWorkflowHandlerClassName(project: Project): String?
    fun commitMessageText(project: Project): String?
    fun performAction(project: Project, actionId: String): Boolean
    fun resetReleaseMatrixSettings()
    fun setAiCompletionOptions(timeoutMillis: Long, checkIntervalMillis: Long)
    fun setClearCommitMessageBeforeGeneration(enabled: Boolean)
    fun setFakeAiBehavior(behaviorName: String)
    fun fakeAiInvocationCount(): Int
    fun commitUiPathsAtFakeAiInvocation(): List<String>
    fun unregisterFakeAiAction()
    fun replaceFakeAiActionWithUnavailableSignal()
    fun setCommitMessageText(project: Project, message: String): Boolean
    fun requestCommitMessageEditorFocus(project: Project)
    fun commitMessageEditorHasFocus(project: Project): Boolean
    fun postUserCommitMessageEdit(project: Project, message: String)
}

@Remote("pl.devopssolutions.aicommitall.integration.fakeai.FakeAiAssistantProbe", plugin = RELEASE_MATRIX_PROBE_PLUGIN_ID)
private interface RemoteReleaseMatrixProbe : ReleaseMatrixStartupProbe {
    fun isProviderPluginLoaded(id: String): Boolean
    fun openCommitToolWindow(project: Project): Boolean
    fun isAiCommitAllControlEnabled(project: Project): Boolean
    fun activateAiCommitAllSection(project: Project, section: String): Boolean
}

@Remote("pl.devopssolutions.aicommitall.integration.fakeai.LiveAirTestAgent", plugin = RELEASE_MATRIX_PROBE_PLUGIN_ID)
private interface RemoteLiveAirTestAgent {
    fun ready(project: Project): Boolean
}

private interface ReleaseMatrixStartupProbe {
    fun openFixtureInSameWindow(path: String, projectToClose: Project?): Project?
    fun isPythonAutoImportRegistrationSettled(project: Project): Boolean
    fun isAiCommitAllPluginEnabled(): Boolean
    fun isAiCommitAllThreeSectionActionRegistered(): Boolean
    fun licenseRestartHandlingDiagnostic(): String
    fun isIdeLicenseActive(): Boolean
    fun isUltimateEnableAttemptObserverInstalled(): Boolean
    fun isUltimateModuleLoaded(): Boolean
    fun isUltimateStartupStateAlreadySettled(): Boolean
    fun isUltimateEnableAttemptCompleted(): Boolean
}

private data class GitStateSnapshot(
    private val commitCount: Int,
    private val head: String,
    private val statusLines: List<String>,
    private val remoteHead: String,
) {
    fun assertUnchanged(fixture: ReleaseMatrixGitFixture) {
        assertEquals(commitCount, fixture.primaryRepository.commitCount())
        assertEquals(head, fixture.primaryRepository.head())
        assertEquals(statusLines, fixture.primaryRepository.statusLines())
        assertEquals(remoteHead, fixture.bareRemote.remoteHead())
    }

    fun evidence(prefix: String): Map<String, String> = mapOf(
        "$prefix.primary.commitCount" to commitCount.toString(),
        "$prefix.primary.head" to head,
        "$prefix.primary.status" to statusLines.joinToString(separator = "|"),
        "$prefix.remote.main" to remoteHead,
    )

    companion object {
        fun capture(fixture: ReleaseMatrixGitFixture): GitStateSnapshot = GitStateSnapshot(
            commitCount = fixture.primaryRepository.commitCount(),
            head = fixture.primaryRepository.head(),
            statusLines = fixture.primaryRepository.statusLines(),
            remoteHead = fixture.bareRemote.remoteHead(),
        )
    }
}

private val RELEASE_MATRIX_DISABLED_PLUGIN_IDS = setOf(
    "Docker",
    "com.intellij.kubernetes",
    "org.jetbrains.plugins.docker.gateway",
)
private val releaseMatrixContextSequence = AtomicInteger()

private fun starterContextName(ideVersion: String, testName: String, sequence: AtomicInteger): String {
    if (ideVersion != "2026.3.1") return testName
    // Starter 263 appends class and method names. Keep the fixture prefix within the socket path budget.
    val name = sequence.getAndIncrement().toString(Character.MAX_RADIX).padStart(2, '0')
    check(name.length == 2) { "Exhausted two-character Starter fixture directories for $testName" }
    return name
}

private const val LICENSE_RESTART_MARKER_PROPERTY = "aicommitall.license.restart.marker"
private const val SYNTHETIC_LICENSE_RESTART_PROOF_PROPERTY = "aicommitall.license.restart.synthetic.proof"
private const val LICENSE_RESTART_DIALOG_TITLE = "Confirm Restart"
private const val LICENSE_RESTART_DIALOG_BODY =
    "Application restart is necessary to disable features requiring license. " +
        "Click 'Restart' to continue using the product without these features."
private const val LICENSE_RESTART_ACTION = "Restart"
private const val LICENSE_RESTART_STARTED_STATE = "restart-started"
private const val LICENSE_RESTART_SHUTDOWN_REQUESTED_STATE = "shutdown-requested"
private const val LICENSE_RESTART_SHUTDOWN_ACCEPTED_STATE = "shutdown-accepted"
private const val LICENSE_RESTART_LOOP_STATE = "restart-loop"
private const val EXACT_LICENSE_RESTART_SESSION_LOSS_MESSAGE =
    "Argument for @NotNull parameter 'session' of com/intellij/driver/impl/Invoker.getRemoteCallResult " +
        "must not be null"
private val LICENSE_RESTART_SOURCES = setOf(
    "platform-license-dialog",
    "synthetic-lifecycle-proof",
)
private val LICENSE_RESTART_PRODUCT_CODES = setOf("IU", "PY")
private val LICENSE_RESTART_MARKER_KEYS = listOf(
    "state",
    "source",
    "product",
    "version",
    "title",
    "body",
    "action",
    "jmxPort",
    "rmiPort",
    "rpcPort",
    "originalPid",
    "restartPid",
)
private const val AI_COMMIT_ALL_CONTROL_ACCESSIBLE_NAME = "AI Commit All"
private const val AI_COMMIT_ALL_CONTROL_CLASS_NAME =
    "pl.devopssolutions.aicommitall.actions.AiCommitAllThreeSectionControl"
private const val COMMIT_TOOL_WINDOW_ID = "Commit"
private const val DISABLED_CONTROL_ACCESSIBLE_DESCRIPTION =
    "AI, Commit, and Push sections; no sections are enabled"
private const val IDE_COMMIT_AND_PUSH_ACTION_ID = "Git.Commit.And.Push.Executor"
private const val AI_COMMIT_ALL_COMMIT_SHORTCUT_ACTION_ID = "pl.devopssolutions.aicommitall.actions.CommitShortcut"
private const val AI_COMMIT_ALL_PUSH_SHORTCUT_ACTION_ID = "pl.devopssolutions.aicommitall.actions.PushShortcut"
private const val GENERATED_COMMIT_MESSAGE = "AI Commit All release matrix message"
private const val EXISTING_COMMIT_MESSAGE = "Existing release matrix message"
private const val USER_EDITED_COMMIT_MESSAGE = "U"
private const val RELEASE_MATRIX_SMOKE_TAG = "releaseMatrixSmoke"
private const val RELEASE_MATRIX_PROBE_PLUGIN_ID = "pl.devopssolutions.aicommitall.integration.probe"
private const val INTELLIJ_2026_2_RELEASE_LINE = "2026.2"
private const val INTELLIJ_2026_2_ISLANDS_THEME_KNOWN_ERROR =
    "java.lang.Throwable: Theme Islands Dark refers to unknown color scheme Islands Dark"
private const val INTELLIJ_2026_2_DTRACE_PROFILER_KNOWN_ERROR_PREFIX =
    "java.lang.Throwable: Can't write state 'displayName = JVM DTrace based profiler"
private const val INTELLIJ_DTRACE_PROFILER_KNOWN_ERROR_STACK_FRAME =
    "com.intellij.profiler.api.configurations.ProfilerRunConfigurationsManager.writeConfigurationSafely"
private const val INTELLIJ_2026_2_SCHEME_RACE_KNOWN_ERROR =
    "java.util.ConcurrentModificationException: null"
private val INTELLIJ_2026_2_SCHEME_RACE_REQUIRED_STACK_FRAMES = listOf(
    "java.util.ArrayList\$Itr.checkForComodification",
    "com.intellij.configurationStore.schemeManager.SchemeManagerImpl.findSchemeByName",
    "com.intellij.openapi.editor.colors.impl.EditorColorsManagerImpl.getSchemeForCurrentUITheme",
    "com.intellij.openapi.vcs.FileStatusImpl.getColor",
)
private const val INTELLIJ_2026_2_CLOSED_INDEX_STORAGE_KNOWN_ERROR_PREFIX =
    "com.intellij.util.io.ClosedStorageException: storage is already closed; path "
private val INTELLIJ_2026_2_CLOSED_INDEX_STORAGE_KNOWN_ERROR_PATH_SUFFIXES = listOf(
    Path.of("system", "index", "stubs", ".perFileVersion", "indexed_versions", "indexed_versions_i"),
    Path.of("system", "index", "idindex", ".perFileVersion", "indexed_versions", "indexed_versions_i"),
)
private val INTELLIJ_2026_2_CLOSED_INDEX_STORAGE_REQUIRED_STACK_FRAMES = listOf(
    "com.intellij.util.io.PagedFileStorage.doGetBufferWrapper",
    "com.intellij.util.indexing.impl.perFileVersion.PersistentSubIndexerVersionEnumerator\$MyEnumerator.enumerate",
    "com.intellij.util.indexing.impl.storage.VfsAwareMapReduceIndex.getIndexingStateForFile",
    "com.intellij.util.indexing.UnindexedFilesScanner\$ScanningSession.scanFiles",
)
private const val INTELLIJ_WORKSPACE_CACHE_ACCESS_DENIED_PREFIX = "java.nio.file.AccessDeniedException: "
private const val INTELLIJ_WORKSPACE_CACHE_SOURCE_PATH = "\\project-model-cache\\cache"
private const val INTELLIJ_WORKSPACE_CACHE_MOVE_SEPARATOR = ".tmp -> "
private const val INTELLIJ_WORKSPACE_CACHE_TARGET_PATH = "\\project-model-cache\\cache.data"
private const val INTELLIJ_WORKSPACE_CACHE_SAVE_STACK_FRAME =
    "com.intellij.workspaceModel.ide.impl.WorkspaceModelCacheSerializer.saveCacheToFile"

private fun isIntellij2026Point2KnownError(
    ideVersion: String?,
    testName: String,
    details: String,
): Boolean = isInReleaseLine(ideVersion, INTELLIJ_2026_2_RELEASE_LINE) &&
    (
        testName == INTELLIJ_2026_2_ISLANDS_THEME_KNOWN_ERROR ||
            (
                testName.startsWith(INTELLIJ_2026_2_DTRACE_PROFILER_KNOWN_ERROR_PREFIX) &&
                    details.contains(INTELLIJ_DTRACE_PROFILER_KNOWN_ERROR_STACK_FRAME)
                ) ||
            isIntellij2026Point2SchemeRaceError(testName, details) ||
            isIntellij2026Point2ClosedIndexStorageError(testName, details) ||
            isIntellij2026Point2WorkspaceCacheAccessDeniedError(testName, details)
        )

private fun isInReleaseLine(version: String?, releaseLine: String): Boolean = version == releaseLine || version?.startsWith("$releaseLine.") == true

private fun isIntellij2026Point2SchemeRaceError(
    testName: String,
    details: String,
): Boolean = testName == INTELLIJ_2026_2_SCHEME_RACE_KNOWN_ERROR &&
    INTELLIJ_2026_2_SCHEME_RACE_REQUIRED_STACK_FRAMES.all { requiredFrame ->
        details.contains(requiredFrame)
    }

private fun isIntellij2026Point2ClosedIndexStorageError(
    testName: String,
    details: String,
): Boolean {
    if (!testName.startsWith(INTELLIJ_2026_2_CLOSED_INDEX_STORAGE_KNOWN_ERROR_PREFIX)) {
        return false
    }
    val storagePath = try {
        Path.of(testName.removePrefix(INTELLIJ_2026_2_CLOSED_INDEX_STORAGE_KNOWN_ERROR_PREFIX))
    } catch (_: InvalidPathException) {
        return false
    }
    return INTELLIJ_2026_2_CLOSED_INDEX_STORAGE_KNOWN_ERROR_PATH_SUFFIXES.any(storagePath::endsWith) &&
        INTELLIJ_2026_2_CLOSED_INDEX_STORAGE_REQUIRED_STACK_FRAMES.all { requiredFrame ->
            details.contains(requiredFrame)
        }
}

private fun isIntellij2026Point2WorkspaceCacheAccessDeniedError(
    testName: String,
    details: String,
): Boolean = System.getProperty("os.name").startsWith("Windows", ignoreCase = true) &&
    testName.startsWith(INTELLIJ_WORKSPACE_CACHE_ACCESS_DENIED_PREFIX) &&
    testName.contains(INTELLIJ_WORKSPACE_CACHE_SOURCE_PATH) &&
    testName.contains(INTELLIJ_WORKSPACE_CACHE_MOVE_SEPARATOR) &&
    testName.endsWith(INTELLIJ_WORKSPACE_CACHE_TARGET_PATH) &&
    details.contains(INTELLIJ_WORKSPACE_CACHE_SAVE_STACK_FRAME)

private fun runLicenseRestartOuterLifecycle(
    hasExactRestartMarker: () -> Boolean,
    isExactRestartSessionLoss: (Throwable) -> Boolean,
    closeRestartedPreflight: () -> Unit,
    runContext: (freshContext: Boolean) -> Unit,
) {
    try {
        runContext(false)
        return
    } catch (error: Throwable) {
        if (!hasExactRestartMarker() || !isExactRestartSessionLoss(error)) {
            throw error
        }
    }

    closeRestartedPreflight()
    runContext(true)
}

private fun isLicenseRestartPreflightResolved(
    productCode: String,
    hasRestartMarker: Boolean,
    isLicenseActive: Boolean,
    isUltimateEnableAttemptCompleted: Boolean,
): Boolean = hasRestartMarker ||
    isLicenseActive ||
    (productCode == "PY" && isUltimateEnableAttemptCompleted)

private fun isReleaseMatrixProductPluginsStable(
    productCode: String,
    observerInstalled: Boolean,
    startupStateAlreadySettled: Boolean,
    enableAttemptCompleted: Boolean,
): Boolean = productCode != "PY" || (observerInstalled && (startupStateAlreadySettled || enableAttemptCompleted))

private fun isReleaseMatrixBootstrapProjectSet(projectNames: List<String>, bootstrapProjectName: String = "WelcomeScreen"): Boolean = projectNames.size <= 1 && projectNames.all { projectName -> projectName == bootstrapProjectName }

private fun <T> runReleaseMatrixStartupLifecycle(
    prepareStartup: () -> Unit,
    openFixture: () -> T,
    waitForFixtureSmart: (T) -> Unit,
    scenario: () -> Unit,
) {
    prepareStartup()
    val project = openFixture()
    waitForFixtureSmart(project)
    scenario()
}

private fun Throwable.isExactLicenseRestartSessionLoss(): Boolean = javaClass.name == "com.intellij.ide.starter.driver.engine.DriverWithContextError" &&
    cause?.javaClass?.name == "com.intellij.driver.client.impl.DriverCallException" &&
    cause?.cause?.javaClass == IllegalArgumentException::class.java &&
    cause?.cause?.message == EXACT_LICENSE_RESTART_SESSION_LOSS_MESSAGE

private fun readLicenseRestartMarker(markerPath: Path): Map<String, String>? {
    if (!Files.isRegularFile(markerPath)) {
        return null
    }
    return Files.readAllLines(markerPath)
        .mapNotNull { line ->
            val separator = line.indexOf('=')
            if (separator <= 0) null else line.substring(0, separator) to line.substring(separator + 1)
        }
        .toMap()
}

private fun writeLicenseRestartMarker(
    markerPath: Path,
    marker: Map<String, String>,
) {
    val nextMarkerPath = markerPath.resolveSibling("${markerPath.fileName}.next")
    Files.write(
        nextMarkerPath,
        LICENSE_RESTART_MARKER_KEYS.mapNotNull { key ->
            marker[key]?.let { value -> "$key=$value" }
        },
    )
    Files.move(nextMarkerPath, markerPath, ATOMIC_MOVE, REPLACE_EXISTING)
}

private fun licenseRestartShutdownRequestPath(markerPath: Path): Path = markerPath.resolveSibling("${markerPath.fileName}.shutdown-requested")

private fun Map<String, String>.hasExactLicenseRestartContract(
    state: String,
    productCode: String,
): Boolean = this["state"] == state &&
    this["source"] in LICENSE_RESTART_SOURCES &&
    productCode in LICENSE_RESTART_PRODUCT_CODES &&
    this["product"] == productCode &&
    isInReleaseLine(this["version"], INTELLIJ_2026_2_RELEASE_LINE) &&
    this["title"] == LICENSE_RESTART_DIALOG_TITLE &&
    this["body"] == LICENSE_RESTART_DIALOG_BODY &&
    this["action"] == LICENSE_RESTART_ACTION &&
    this["jmxPort"]?.toIntOrNull() in 1..65535 &&
    this["rmiPort"]?.toIntOrNull() in 1..65535 &&
    this["rpcPort"]?.toIntOrNull() in 1..65535 &&
    this["originalPid"]?.toLongOrNull()?.let { pid -> pid > 0 } == true &&
    this["restartPid"]?.toLongOrNull()?.let { pid -> pid > 0 } == true

private val RELEASE_MATRIX_PROBE_PLUGIN_XML = """
    <idea-plugin>
        <id>$RELEASE_MATRIX_PROBE_PLUGIN_ID</id>
        <name>AI Commit All Release Matrix Probe</name>
        <version>0.0.1-test</version>
        <depends>com.intellij.modules.platform</depends>
        <depends>com.intellij.modules.vcs</depends>
        <depends>Git4Idea</depends>
        <applicationListeners>
            <listener class="pl.devopssolutions.aicommitall.integration.fakeai.FakeAiAssistantAppLifecycleListener"
                      topic="com.intellij.ide.AppLifecycleListener" />
        </applicationListeners>
    </idea-plugin>
""".trimIndent()
