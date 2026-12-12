package com.itsaky.androidide.appcoder.tools

enum class ToolReplyPolicy(val promptSummary: String) {
    /** AppCoder executes silently before Gradle; returns a message ONLY if execution fails (0 tokens on success). */
    FAIL_ONLY("Silent on success; AppCoder replies ONLY if it fails."),

    /** AppCoder pauses before Gradle, collects input from the user/device, and returns the result to the LLM. */
    INTERACTIVE("Pauses before build to collect user input and returns the result.")
}

data class ToolParameterSpec(
    val name: String,
    val description: String,
    val required: Boolean = true,
    val defaultValue: String? = null,
    val jsonType: String = "string"
)

data class AiToolSpec(
    val name: String,
    val purpose: String,
    val whenNotToUse: String? = null,
    val parameters: List<ToolParameterSpec>,
    val exampleUsage: String,
    val replyPolicy: ToolReplyPolicy
)

data class ProjectResourceLocation(
    val path: String,
    val purpose: String,
    val kotlinAccessHint: String
)

data class ToolPromptContext(
    val existingProjectAssets: List<String> = emptyList(),
    val isModifyingExistingProject: Boolean = false,
    val autoTestEnabled: Boolean = true
)

data class AiToolCall(
    val toolName: String,
    val arguments: Map<String, String>
)