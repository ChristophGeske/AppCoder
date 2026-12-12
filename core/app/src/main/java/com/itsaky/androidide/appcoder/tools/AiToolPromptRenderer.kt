package com.itsaky.androidide.appcoder.tools

object AiToolPromptRenderer {

    fun renderCapabilitiesSection(context: ToolPromptContext): String = buildString {
        appendLine("AVAILABLE PROJECT LOCATIONS (RESOURCES):")
        AiToolRegistry.PROJECT_RESOURCE_LOCATIONS.forEach { loc ->
            appendLine("- ${loc.path} — ${loc.purpose} -> ${loc.kotlinAccessHint}")
        }

        if (context.existingProjectAssets.isNotEmpty()) {
            appendLine("Assets already bundled on disk (reuse these exact IDs/paths):")
            context.existingProjectAssets.forEach { asset ->
                appendLine("  * $asset")
            }
        }

        appendLine()
        appendLine("APPCODER TOOLS (OPTIONAL — emit inside ===APPCODER_START=== ... ===APPCODER_END===):")
        AiToolRegistry.getAvailableTools().forEachIndexed { index, tool ->
            appendLine("${index + 1}. ${tool.name}: ${tool.purpose}")
            tool.whenNotToUse?.let { rule ->
                appendLine("   Rule: $rule")
            }
            appendLine("   Syntax: ${tool.exampleUsage}")
            appendLine("   Behavior: ${tool.replyPolicy.promptSummary}")
        }
    }
}