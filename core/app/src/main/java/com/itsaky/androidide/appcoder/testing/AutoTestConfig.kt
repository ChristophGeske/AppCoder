package com.itsaky.androidide.appcoder.testing

object AutoTestConfig {
    const val DEFAULT_AUTO_TEST_ENABLED: Boolean = true
    const val MAX_API_AUTO_FIX_RETRIES: Int = 3

    const val GRADLE_UNIT_TEST_TASK: String = ":app:testDebugUnitTest"
    const val JUNIT_XML_RELATIVE_DIR: String = "app/build/test-results/testDebugUnitTest"

    const val MAX_REPORTED_FAILURES: Int = 8
    const val MAX_SINGLE_FAILURE_CHARS: Int = 600
    const val MAX_TOTAL_FAILURE_REPORT_CHARS: Int = 3_800
    const val MAX_CONSOLE_FALLBACK_LINES: Int = 35
}