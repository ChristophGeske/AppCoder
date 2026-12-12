package com.itsaky.androidide.appcoder.tools

import org.json.JSONArray
import org.json.JSONObject

object AiToolRegistry {

    const val TOOL_DOWNLOAD_ASSET = "download_asset"
    const val TOOL_REQUEST_USER_ASSETS = "request_user_assets"

    const val DEFAULT_DRAWABLE_DIR = "app/src/main/res/drawable"
    const val DEFAULT_RAW_DIR = "app/src/main/res/raw"
    const val DEFAULT_ASSETS_DIR = "app/src/main/assets"
    const val DEFAULT_UNIT_TEST_DIR = "app/src/test/java"

    const val PLACEHOLDER_ASSET_URL = "https://direct-free-image-url.com/asset.png"
    const val PLACEHOLDER_ASSET_PROMPT = "Short question explaining what images/files to pick"

    val TEMPLATE_PLACEHOLDER_MARKERS: List<String> = listOf(
        PLACEHOLDER_ASSET_URL,
        PLACEHOLDER_ASSET_PROMPT
    )

    /** Static project locations pushed upfront as MCP-style Resources so the LLM never wastes a round-trip asking. */
    val PROJECT_RESOURCE_LOCATIONS: List<ProjectResourceLocation> = listOf(
        ProjectResourceLocation(
            path = "$DEFAULT_DRAWABLE_DIR/",
            purpose = "Images & vector icons (.png, .jpg, .webp, vector .xml; lowercase [a-z0-9_] names only)",
            kotlinAccessHint = "R.drawable.<name>"
        ),
        ProjectResourceLocation(
            path = "$DEFAULT_RAW_DIR/",
            purpose = "Audio clips & raw media (.mp3, .ogg, .wav; lowercase [a-z0-9_] names only)",
            kotlinAccessHint = "R.raw.<name>"
        ),
        ProjectResourceLocation(
            path = "$DEFAULT_ASSETS_DIR/",
            purpose = "Arbitrary data files (JSON, fonts, levels, HTML)",
            kotlinAccessHint = "context.assets.open(\"<path>\")"
        )
    )

    val BUILTIN_TOOLS: List<AiToolSpec> = listOf(
        AiToolSpec(
            name = TOOL_REQUEST_USER_ASSETS,
            purpose = "Ask the user to pick SPECIFIC local photos/audio from their phone to bundle into the app (e.g., favorite photos swipe deck, custom logo).",
            whenNotToUse = "Do NOT use for general gallery/photo-viewer apps — request READ_MEDIA_IMAGES / READ_EXTERNAL_STORAGE and query MediaStore at runtime instead.",
            parameters = listOf(
                ToolParameterSpec("target", "Destination resource folder", required = false, defaultValue = DEFAULT_DRAWABLE_DIR),
                ToolParameterSpec("multiple", "Allow picking multiple files", required = false, defaultValue = "true", jsonType = "boolean"),
                ToolParameterSpec("includeImages", "Set true ONLY if you must inspect the images visually; false sends just R.drawable.* names", required = false, defaultValue = "false", jsonType = "boolean"),
                ToolParameterSpec("prompt", "Short explanation shown to the user", required = true)
            ),
            exampleUsage = "===TOOL: $TOOL_REQUEST_USER_ASSETS | target=$DEFAULT_DRAWABLE_DIR | multiple=true | includeImages=false | prompt=$PLACEHOLDER_ASSET_PROMPT===",
            replyPolicy = ToolReplyPolicy.INTERACTIVE
        ),
        AiToolSpec(
            name = TOOL_DOWNLOAD_ASSET,
            purpose = "Have AppCoder download a direct free online image/audio file (e.g., Wikimedia Commons / CC0 direct URL) straight into the project before compiling.",
            whenNotToUse = "Only use direct file URLs (.png, .jpg, .webp, .mp3, .ogg) — never HTML webpages or .svg files for res/drawable.",
            parameters = listOf(
                ToolParameterSpec("target", "Relative destination file path inside res/drawable, res/raw, or assets", required = true),
                ToolParameterSpec("url", "Direct https:// download URL", required = true)
            ),
            exampleUsage = "===TOOL: $TOOL_DOWNLOAD_ASSET | target=$DEFAULT_DRAWABLE_DIR/my_asset.png | url=$PLACEHOLDER_ASSET_URL===",
            replyPolicy = ToolReplyPolicy.FAIL_ONLY
        )
    )

    fun getAvailableTools(): List<AiToolSpec> = BUILTIN_TOOLS

    fun findTool(name: String): AiToolSpec? =
        BUILTIN_TOOLS.firstOrNull { it.name.equals(name.trim(), ignoreCase = true) }

    /** Builds a generic JSON Schema array property for API / AI Studio structured tool calling. */
    fun buildToolCallsJsonSchema(): JSONObject = JSONObject().apply {
        val toolNames = JSONArray().apply { BUILTIN_TOOLS.forEach { put(it.name) } }
        put("type", "array")
        put("description", "Optional AppCoder tool invocations (e.g., download_asset, request_user_assets).")
        put("items", JSONObject().apply {
            put("type", "object")
            put("properties", JSONObject().apply {
                put("tool", JSONObject().apply {
                    put("type", "string")
                    put("enum", toolNames)
                })
                put("arguments", JSONObject().apply {
                    put("type", "object")
                    put("description", "Key-value arguments matching the selected tool specification.")
                })
            })
            put("required", JSONArray().put("tool").put("arguments"))
        })
    }
}