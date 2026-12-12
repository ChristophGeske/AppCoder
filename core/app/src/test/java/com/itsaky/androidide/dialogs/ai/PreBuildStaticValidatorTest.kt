/*
 *  This file is part of AndroidIDE.
 *
 *  AndroidIDE is free software: you can redistribute it and/or modify
 *  it under the terms of the GNU General Public License as published by
 *  the Free Software Foundation, either version 3 of the License, or
 *  (at your option) any later version.
 *
 *  AndroidIDE is distributed in the hope that it will be useful,
 *  but WITHOUT ANY WARRANTY; without even the implied warranty of
 *  MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 *  GNU General Public License for more details.
 *
 *  You should have received a copy of the GNU General Public License
 *   along with AndroidIDE.  If not, see <https://www.gnu.org/licenses/>.
 */

package com.itsaky.androidide.dialogs.ai

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class PreBuildStaticValidatorTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun createValidProject(): File {
        val dir = tempFolder.newFolder("ValidApp")
        File(dir, "app/build.gradle.kts").apply {
            parentFile?.mkdirs()
            writeText(
                """
                android {
                    compileSdk = 34
                    defaultConfig {
                        minSdk = 21
                        targetSdk = 34
                    }
                }
                """.trimIndent()
            )
        }
        File(dir, "app/src/main/AndroidManifest.xml").apply {
            parentFile?.mkdirs()
            writeText(
                """
                <manifest xmlns:android="http://schemas.android.com/apk/res/android">
                    <application android:label="ValidApp">
                        <activity android:name=".MainActivity" android:exported="true">
                            <intent-filter>
                                <action android:name="android.intent.action.MAIN" />
                            </intent-filter>
                        </activity>
                    </application>
                </manifest>
                """.trimIndent()
            )
        }
        File(dir, "app/src/main/res/layout/activity_main.xml").apply {
            parentFile?.mkdirs()
            writeText("""<LinearLayout xmlns:android="http://schemas.android.com/apk/res/android" />""")
        }
        return dir
    }

    @Test
    fun validate_passesOnCleanSdk34Project() {
        val result = PreBuildStaticValidator.validate(createValidProject())
        assertTrue(result.isValid)
    }

    @Test
    fun validate_flagsCompileSdkAndTargetSdkAbove34() {
        val dir = createValidProject()
        File(dir, "app/build.gradle.kts").writeText("android { compileSdk = 35\n defaultConfig { targetSdk = 35 } }")

        val result = PreBuildStaticValidator.validate(dir)
        assertFalse(result.isValid)
        assertTrue(result.issues.any { it.message.contains("compileSdk is set to 35") })
        assertTrue(result.issues.any { it.message.contains("targetSdk is set to 35") })
    }

    @Test
    fun validate_flagsMissingAndroidExportedOnIntentFilter() {
        val dir = createValidProject()
        File(dir, "app/src/main/AndroidManifest.xml").writeText(
            """
            <manifest xmlns:android="http://schemas.android.com/apk/res/android">
                <application>
                    <activity android:name=".MainActivity">
                        <intent-filter>
                            <action android:name="android.intent.action.MAIN" />
                        </intent-filter>
                    </activity>
                </application>
            </manifest>
            """.trimIndent()
        )

        val result = PreBuildStaticValidator.validate(dir)
        assertFalse(result.isValid)
        assertTrue(result.issues.any { it.message.contains("android:exported") })
    }

    @Test
    fun validate_flagsMalformedLayoutXmlAndDuplicateDevBridge() {
        val dir = createValidProject()
        File(dir, "app/src/main/res/layout/activity_main.xml").writeText("<LinearLayout><TextView></LinearLayout>")
        File(dir, "app/src/main/java/com/a/AppCoderDevBridge.kt").apply { parentFile?.mkdirs(); writeText("object A") }
        File(dir, "app/src/main/java/com/b/AppCoderDevBridge.kt").apply { parentFile?.mkdirs(); writeText("object B") }

        val result = PreBuildStaticValidator.validate(dir)
        assertFalse(result.isValid)
        assertTrue(result.issues.any { it.filePath.endsWith("activity_main.xml") && it.message.contains("Malformed XML") })
        assertTrue(result.issues.any { it.message.contains("Duplicate AppCoderDevBridge.kt") })
    }
}