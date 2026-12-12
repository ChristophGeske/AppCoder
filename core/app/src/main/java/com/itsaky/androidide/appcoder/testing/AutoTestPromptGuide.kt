package com.itsaky.androidide.appcoder.testing

import com.itsaky.androidide.appcoder.tools.AiToolRegistry

object AutoTestPromptGuide {

    fun renderIfEnabled(packageName: String, enabled: Boolean): String {
        if (!enabled) return ""
        val pkgPath = packageName.replace('.', '/')
        return buildString {
            appendLine("AUTOMATED SAFETY-NET UNIT TESTS (ENABLED):")
            appendLine("- Keep core app logic (state transitions, calculations, game rules, parsers) in pure Kotlin classes without Android framework dependencies.")
            appendLine("- Include one compact JUnit 4 test file at ${AiToolRegistry.DEFAULT_UNIT_TEST_DIR}/$pkgPath/AppLogicTest.kt (3–6 focused @Test methods verifying core behavior).")
            appendLine("- Use only org.junit.Test and org.junit.Assert.* (already available in testImplementation 'junit:junit:4.13.2').")
            appendLine("- AppCoder runs ${AutoTestConfig.GRADLE_UNIT_TEST_TASK} automatically: silent pass if green; only failures are reported back.")
        }
    }
}