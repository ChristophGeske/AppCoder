package com.itsaky.androidide.appcoder.testing

import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

data class FailedTestCase(
    val className: String,
    val testName: String,
    val message: String,
    val stackSummary: String
)

data class AutoTestRunReport(
    val totalTests: Int,
    val failedTests: List<FailedTestCase>,
    val compileOrRunnerError: String? = null
) {
    val failedCount: Int
        get() = failedTests.size

    val passed: Boolean
        get() = failedTests.isEmpty() && compileOrRunnerError.isNullOrBlank()

    fun shortHeadline(): String = when {
        passed && totalTests > 0 -> "All $totalTests automated test(s) passed."
        passed -> "No failing tests found."
        !compileOrRunnerError.isNullOrBlank() && failedTests.isEmpty() ->
            "Automated test compilation/runner failed."
        else -> "$failedCount of ${totalTests.coerceAtLeast(failedCount)} automated test(s) failed."
    }
}

object AutoTestOutputParser {

    fun parseProjectTestResults(
        projectDir: File,
        gradleConsoleOutput: String = "",
        taskSucceeded: Boolean = true
    ): AutoTestRunReport {
        val xmlDir = File(projectDir, AutoTestConfig.JUNIT_XML_RELATIVE_DIR)
        val xmlFiles = xmlDir.listFiles { file ->
            file.isFile && file.name.startsWith("TEST-") && file.name.endsWith(".xml")
        }?.sortedBy { it.name }.orEmpty()

        var totalTests = 0
        val failures = mutableListOf<FailedTestCase>()

        for (xmlFile in xmlFiles) {
            parseSingleJUnitXml(xmlFile)?.let { (count, fileFailures) ->
                totalTests += count
                failures.addAll(fileFailures)
            }
        }

        val fallbackError = if (!taskSucceeded && failures.isEmpty()) {
            extractConsoleErrorSummary(gradleConsoleOutput)
        } else {
            null
        }

        return AutoTestRunReport(
            totalTests = totalTests,
            failedTests = failures,
            compileOrRunnerError = fallbackError
        )
    }

    fun formatFailuresForLlm(report: AutoTestRunReport): String {
        if (report.passed) return ""

        val sb = StringBuilder()
        sb.appendLine("=== AUTOMATED UNIT TEST FAILURES (${report.shortHeadline()}) ===")

        if (!report.compileOrRunnerError.isNullOrBlank()) {
            sb.appendLine(report.compileOrRunnerError.trim())
            sb.appendLine()
        }

        val cappedFailures = report.failedTests.take(AutoTestConfig.MAX_REPORTED_FAILURES)
        for ((index, failure) in cappedFailures.withIndex()) {
            val simpleClass = failure.className.substringAfterLast('.')
            sb.appendLine("${index + 1}. $simpleClass.${failure.testName}")
            if (failure.message.isNotBlank()) {
                sb.appendLine("   Message: ${failure.message.take(AutoTestConfig.MAX_SINGLE_FAILURE_CHARS)}")
            }
            if (failure.stackSummary.isNotBlank()) {
                sb.appendLine("   Details: ${failure.stackSummary.take(AutoTestConfig.MAX_SINGLE_FAILURE_CHARS)}")
            }
        }

        val omitted = report.failedTests.size - cappedFailures.size
        if (omitted > 0) {
            sb.appendLine("... and $omitted more failing test(s) omitted to save tokens.")
        }

        sb.appendLine("=== END TEST FAILURES ===")
        sb.append("Fix the bug(s) in the app logic (or faulty test assertion if the test itself was wrong) so :app:testDebugUnitTest passes.")

        val full = sb.toString()
        return if (full.length > AutoTestConfig.MAX_TOTAL_FAILURE_REPORT_CHARS) {
            full.take(AutoTestConfig.MAX_TOTAL_FAILURE_REPORT_CHARS) + "\n... (truncated)"
        } else {
            full
        }
    }

    private fun parseSingleJUnitXml(xmlFile: File): Pair<Int, List<FailedTestCase>>? {
        return runCatching {
            val factory = DocumentBuilderFactory.newInstance().apply {
                isExpandEntityReferences = false
            }
            val doc = factory.newDocumentBuilder().parse(xmlFile)
            val suite = doc.documentElement
            val declaredTotal = suite.getAttribute("tests").toIntOrNull() ?: 0

            val caseNodes = doc.getElementsByTagName("testcase")
            val failures = mutableListOf<FailedTestCase>()

            for (i in 0 until caseNodes.length) {
                val elem = caseNodes.item(i) as? Element ?: continue
                val failureEl = (elem.getElementsByTagName("failure").item(0) as? Element)
                    ?: (elem.getElementsByTagName("error").item(0) as? Element)
                    ?: continue

                val className = elem.getAttribute("classname").ifBlank { "UnknownTest" }
                val testName = elem.getAttribute("name").ifBlank { "unknownMethod" }
                val message = failureEl.getAttribute("message").trim()
                val bodyLines = failureEl.textContent.orEmpty()
                    .lines()
                    .map { it.trim() }
                    .filter { it.isNotBlank() }
                    .take(6)
                    .joinToString("\n   ")

                failures.add(
                    FailedTestCase(
                        className = className,
                        testName = testName,
                        message = message,
                        stackSummary = bodyLines
                    )
                )
            }

            maxOf(declaredTotal, caseNodes.length) to failures
        }.getOrNull()
    }

    private fun extractConsoleErrorSummary(consoleOutput: String): String {
        val lines = consoleOutput.lines().map { it.trimEnd() }.filter { it.isNotBlank() }
        val relevant = lines.filter { line ->
            line.startsWith("e:") ||
                    line.contains("FAILED", ignoreCase = true) ||
                    line.contains("Exception", ignoreCase = true) ||
                    line.contains("AssertionError", ignoreCase = true) ||
                    line.contains("Unresolved reference", ignoreCase = true) ||
                    line.contains("Execution failed for task", ignoreCase = true)
        }
        val selected = if (relevant.isNotEmpty()) {
            relevant.takeLast(AutoTestConfig.MAX_CONSOLE_FALLBACK_LINES)
        } else {
            lines.takeLast(AutoTestConfig.MAX_CONSOLE_FALLBACK_LINES)
        }
        return selected.joinToString("\n").ifBlank {
            "Gradle task ${AutoTestConfig.GRADLE_UNIT_TEST_TASK} failed without JUnit XML output."
        }
    }
}