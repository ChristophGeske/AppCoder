package com.itsaky.androidide.appcoder.testing

import com.itsaky.androidide.dialogs.ai.AppCoderSettingsStore
import com.itsaky.androidide.dialogs.ai.ExecutionMode
import com.itsaky.androidide.dialogs.ai.InMemorySharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class AutoTestPolicyAndParserTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun sampleFailureReport() = AutoTestRunReport(
        totalTests = 3,
        failedTests = listOf(
            FailedTestCase("com.example.AppLogicTest", "clearsFullRow", "expected:<100> but was:<0>", "AssertionError at line 24")
        )
    )

    @Test
    fun policy_enforcesTokenControlAcrossBrowserApiManualAndApiAutoFixLimits() {
        val passingReport = AutoTestRunReport(totalTests = 4, failedTests = emptyList())
        val failingReport = sampleFailureReport()

        // 1. Passing tests -> silent ProceedToInstall (0 tokens)
        assertEquals(
            AutoTestDecision.ProceedToInstall,
            AutoTestPolicy.decide(
                AutoTestEvaluationContext(
                    autoTestEnabled = true,
                    executionMode = ExecutionMode.API,
                    apiAutoFixEnabled = true,
                    currentApiRetryCount = 0,
                    report = passingReport
                )
            )
        )

        // 2. Auto-Test disabled -> ProceedToInstall
        assertEquals(
            AutoTestDecision.ProceedToInstall,
            AutoTestPolicy.decide(
                AutoTestEvaluationContext(
                    autoTestEnabled = false,
                    executionMode = ExecutionMode.API,
                    apiAutoFixEnabled = true,
                    currentApiRetryCount = 0,
                    report = failingReport
                )
            )
        )

        // 3. Browser Mode -> always asks user before sending anything
        assertTrue(
            AutoTestPolicy.decide(
                AutoTestEvaluationContext(
                    autoTestEnabled = true,
                    executionMode = ExecutionMode.BROWSER_SUBSCRIPTION,
                    apiAutoFixEnabled = true,
                    currentApiRetryCount = 0,
                    report = failingReport
                )
            ) is AutoTestDecision.ShowBrowserFixPrompt
        )

        // 4. API Mode + Auto-Fix OFF -> confirmation popup to protect tokens
        assertTrue(
            AutoTestPolicy.decide(
                AutoTestEvaluationContext(
                    autoTestEnabled = true,
                    executionMode = ExecutionMode.API,
                    apiAutoFixEnabled = false,
                    currentApiRetryCount = 0,
                    report = failingReport
                )
            ) is AutoTestDecision.AskApiTokenConfirmation
        )

        // 5. API Mode + Auto-Fix ON -> auto-retries up to 3 times, then stops
        val attempt3 = AutoTestPolicy.decide(
            AutoTestEvaluationContext(
                autoTestEnabled = true,
                executionMode = ExecutionMode.API,
                apiAutoFixEnabled = true,
                currentApiRetryCount = 2,
                report = failingReport
            )
        )
        assertEquals(AutoTestDecision.AutoSendApiFix(failingReport, nextAttemptNumber = 3, maxAttempts = 3), attempt3)

        val attempt4Blocked = AutoTestPolicy.decide(
            AutoTestEvaluationContext(
                autoTestEnabled = true,
                executionMode = ExecutionMode.API,
                apiAutoFixEnabled = true,
                currentApiRetryCount = 3,
                report = failingReport
            )
        )
        assertEquals(AutoTestDecision.ApiRetryLimitReached(failingReport, maxAttempts = 3), attempt4Blocked)
    }

    @Test
    fun outputParser_readsJUnitXmlAndFormatsCompactFailureReport() {
        val projectDir = tempFolder.newFolder("TetrisApp")
        val xmlDir = File(projectDir, AutoTestConfig.JUNIT_XML_RELATIVE_DIR).apply { mkdirs() }
        File(xmlDir, "TEST-com.example.AppLogicTest.xml").writeText(
            """
            <?xml version="1.0" encoding="UTF-8"?>
            <testsuite name="com.example.AppLogicTest" tests="2" failures="1" errors="0">
              <testcase name="rotatesPiece" classname="com.example.AppLogicTest" time="0.01"/>
              <testcase name="scoresLineClear" classname="com.example.AppLogicTest" time="0.02">
                <failure message="expected:&lt;100&gt; but was:&lt;0&gt;">java.lang.AssertionError: expected:&lt;100&gt; but was:&lt;0&gt;
                at com.example.AppLogicTest.scoresLineClear(AppLogicTest.kt:19)</failure>
              </testcase>
            </testsuite>
            """.trimIndent()
        )

        val report = AutoTestOutputParser.parseProjectTestResults(projectDir, taskSucceeded = false)
        assertFalse(report.passed)
        assertEquals(2, report.totalTests)
        assertEquals(1, report.failedCount)

        val formatted = AutoTestOutputParser.formatFailuresForLlm(report)
        assertTrue(formatted.contains("AppLogicTest.scoresLineClear"))
        assertTrue(formatted.contains("expected:<100> but was:<0>"))
        assertTrue(formatted.length <= AutoTestConfig.MAX_TOTAL_FAILURE_REPORT_CHARS + 32)
    }

    @Test
    fun settingsStore_defaultsAutoTestGeneratedAppsToTrueAndPersistsToggle() {
        val store = AppCoderSettingsStore(InMemorySharedPreferences())
        assertTrue(store.autoTestGeneratedApps)
        store.autoTestGeneratedApps = false
        assertFalse(store.autoTestGeneratedApps)
    }

    @Test
    fun coordinator_detectsWhetherProjectContainsUnitTests() {
        val project = tempFolder.newFolder("EmptyProject")
        assertFalse(AutoTestFlowCoordinator.hasUnitTestsToRun(project))

        val testFile = File(project, "app/src/test/java/com/example/AppLogicTest.kt").apply {
            parentFile?.mkdirs()
            writeText("class AppLogicTest")
        }
        assertTrue(testFile.exists())
        assertTrue(AutoTestFlowCoordinator.hasUnitTestsToRun(project))
    }


}