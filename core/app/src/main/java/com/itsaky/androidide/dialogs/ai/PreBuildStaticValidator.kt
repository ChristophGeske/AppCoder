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

import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

object PreBuildStaticValidator {

    private const val MAX_SUPPORTED_SDK = 34
    private const val ANDROID_NS = "http://schemas.android.com/apk/res/android"

    data class ValidationIssue(
        val filePath: String,
        val message: String
    ) {
        override fun toString(): String = "[$filePath] $message"
    }

    data class ValidationResult(
        val issues: List<ValidationIssue>
    ) {
        val isValid: Boolean get() = issues.isEmpty()

        fun formatErrorReport(): String = buildString {
            appendLine("Pre-Build Check failed (caught before Gradle compile):")
            issues.forEach { appendLine("• $it") }
            appendLine()
            append("Fix these issues in the affected file(s) so the on-device SDK 34 build can succeed.")
        }
    }

    fun validate(projectDir: File): ValidationResult {
        val issues = mutableListOf<ValidationIssue>()
        if (!projectDir.exists() || !projectDir.isDirectory) {
            return ValidationResult(emptyList())
        }

        checkGradleSdkBounds(projectDir, issues)
        checkAndroidManifest(projectDir, issues)
        checkResourceXmlFiles(projectDir, issues)
        checkDuplicateDevBridge(projectDir, issues)

        return ValidationResult(issues)
    }

    private fun checkGradleSdkBounds(projectDir: File, issues: MutableList<ValidationIssue>) {
        val gradleFiles = listOf("app/build.gradle.kts", "app/build.gradle")
            .map { File(projectDir, it) }
            .filter { it.isFile }

        val compileSdkRegex = Regex("""\bcompileSdk(?:Version)?\s*(?:=\s*|\(\s*|\s+)(\d+)""")
        val targetSdkRegex = Regex("""\btargetSdk(?:Version)?\s*(?:=\s*|\(\s*|\s+)(\d+)""")

        for (file in gradleFiles) {
            val relPath = file.relativeTo(projectDir).path.replace(File.separatorChar, '/')
            val content = runCatching { file.readText() }.getOrNull() ?: continue

            compileSdkRegex.find(content)?.groupValues?.get(1)?.toIntOrNull()?.let { sdk ->
                if (sdk > MAX_SUPPORTED_SDK) {
                    issues.add(
                        ValidationIssue(
                            relPath,
                            "compileSdk is set to $sdk, but on-device builds only have SDK $MAX_SUPPORTED_SDK installed. Set compileSdk = $MAX_SUPPORTED_SDK."
                        )
                    )
                }
            }

            targetSdkRegex.find(content)?.groupValues?.get(1)?.toIntOrNull()?.let { sdk ->
                if (sdk > MAX_SUPPORTED_SDK) {
                    issues.add(
                        ValidationIssue(
                            relPath,
                            "targetSdk is set to $sdk, which exceeds the supported SDK $MAX_SUPPORTED_SDK. Set targetSdk = $MAX_SUPPORTED_SDK."
                        )
                    )
                }
            }
        }
    }

    private fun checkAndroidManifest(projectDir: File, issues: MutableList<ValidationIssue>) {
        val manifestFile = File(projectDir, "app/src/main/AndroidManifest.xml")
        if (!manifestFile.isFile) return
        val relPath = "app/src/main/AndroidManifest.xml"

        val doc = try {
            newSafeDocumentBuilderFactory().newDocumentBuilder().parse(manifestFile)
        } catch (e: Exception) {
            issues.add(ValidationIssue(relPath, "Malformed XML: ${e.message ?: "parse error"}"))
            return
        }

        // Android 12+ (targetSdk 34) strictly requires android:exported on any component with <intent-filter>
        val componentTags = listOf("activity", "activity-alias", "service", "receiver")
        for (tag in componentTags) {
            val nodes = doc.getElementsByTagName(tag)
            for (i in 0 until nodes.length) {
                val elem = nodes.item(i) as? Element ?: continue
                if (elem.getElementsByTagName("intent-filter").length == 0) continue

                val hasExported = elem.hasAttributeNS(ANDROID_NS, "exported") ||
                        elem.hasAttribute("android:exported")
                if (!hasExported) {
                    val name = elem.getAttributeNS(ANDROID_NS, "name")
                        .ifBlank { elem.getAttribute("android:name") }
                        .ifBlank { "(unnamed $tag)" }
                    issues.add(
                        ValidationIssue(
                            relPath,
                            "<$tag android:name=\"$name\"> declares an <intent-filter> without android:exported=\"true\" or \"false\" (required for targetSdk 34)."
                        )
                    )
                }
            }
        }
    }

    private val INVALID_WEB_SVG_TAGS = setOf(
        "svg", "circle", "rect", "ellipse", "polygon", "polyline", "line", "defs", "lineargradient", "radialgradient"
    )

    private fun checkResourceXmlFiles(projectDir: File, issues: MutableList<ValidationIssue>) {
        val resDir = File(projectDir, "app/src/main/res")
        if (!resDir.isDirectory) return

        val builder = newSafeDocumentBuilderFactory().newDocumentBuilder()
        val targetDirs = resDir.listFiles { f ->
            f.isDirectory && (
                    f.name.startsWith("layout") ||
                            f.name.startsWith("values") ||
                            f.name.startsWith("drawable") ||
                            f.name.startsWith("mipmap")
                    )
        } ?: return

        for (dir in targetDirs) {
            val xmlFiles = dir.listFiles { f -> f.isFile && f.extension.equals("xml", ignoreCase = true) } ?: continue
            for (xml in xmlFiles) {
                val relPath = xml.relativeTo(projectDir).path.replace(File.separatorChar, '/')
                val doc = try {
                    builder.parse(xml)
                } catch (e: Exception) {
                    issues.add(ValidationIssue(relPath, "Malformed XML: ${e.message ?: "parse error"}"))
                    continue
                }
                if (dir.name.startsWith("drawable") || dir.name.startsWith("mipmap")) {
                    checkVectorAndAdaptiveIconXml(doc, relPath, issues)
                }
            }
        }
    }

    private fun checkVectorAndAdaptiveIconXml(
        doc: org.w3c.dom.Document,
        relPath: String,
        issues: MutableList<ValidationIssue>
    ) {
        val root = doc.documentElement ?: return
        val rootTag = root.tagName.lowercase()

        if (rootTag == "svg") {
            issues.add(
                ValidationIssue(
                    relPath,
                    "Found web <svg> tag instead of Android <vector>. Convert this icon to an Android <vector xmlns:android=\"http://schemas.android.com/apk/res/android\" android:width=\"108dp\" android:height=\"108dp\" android:viewportWidth=\"108\" android:viewportHeight=\"108\"> using <path android:pathData=\"...\"/>."
                )
            )
            return
        }

        if (rootTag == "vector") {
            val requiredAttrs = listOf("width", "height", "viewportWidth", "viewportHeight")
            for (attr in requiredAttrs) {
                val present = root.hasAttributeNS(ANDROID_NS, attr) || root.hasAttribute("android:$attr")
                if (!present) {
                    issues.add(
                        ValidationIssue(
                            relPath,
                            "Android <vector> is missing required attribute android:$attr."
                        )
                    )
                }
            }

            val allNodes = doc.getElementsByTagName("*")
            val foundInvalidTags = linkedSetOf<String>()
            for (i in 0 until allNodes.length) {
                val el = allNodes.item(i) as? Element ?: continue
                val tag = el.tagName.lowercase()
                if (tag in INVALID_WEB_SVG_TAGS) {
                    foundInvalidTags.add("<${el.tagName}>")
                }
            }
            if (foundInvalidTags.isNotEmpty()) {
                issues.add(
                    ValidationIssue(
                        relPath,
                        "Unsupported web SVG tag(s) inside Android <vector>: ${foundInvalidTags.joinToString(", ")}. Replace them with <path android:pathData=\"...\" android:fillColor=\"#RRGGBB\"/>."
                    )
                )
            }
        } else if (rootTag == "adaptive-icon") {
            val hasBg = doc.getElementsByTagName("background").length > 0
            val hasFg = doc.getElementsByTagName("foreground").length > 0
            if (!hasBg || !hasFg) {
                issues.add(
                    ValidationIssue(
                        relPath,
                        "<adaptive-icon> must declare both <background> and <foreground> elements."
                    )
                )
            }
        }
    }

    private fun checkDuplicateDevBridge(projectDir: File, issues: MutableList<ValidationIssue>) {
        val javaDir = File(projectDir, "app/src/main/java")
        if (!javaDir.isDirectory) return
        val bridges = javaDir.walkTopDown()
            .filter { it.isFile && it.name == "AppCoderDevBridge.kt" }
            .toList()
        if (bridges.size > 1) {
            val paths = bridges.joinToString(", ") { it.relativeTo(projectDir).path.replace(File.separatorChar, '/') }
            issues.add(
                ValidationIssue(
                    "app/src/main/java",
                    "Duplicate AppCoderDevBridge.kt detected ($paths). Delete the duplicate file(s) so AppCoder manages Dev Bridge cleanly."
                )
            )
        }
    }

    private fun newSafeDocumentBuilderFactory(): DocumentBuilderFactory {
        return DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
        }
    }
}