package com.itsaky.androidide.dialogs.ai

import android.content.Context
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.itsaky.androidide.R
import com.itsaky.androidide.dialogs.FileEditorViewModel
import com.itsaky.androidide.dialogs.GeminiHelper

object ModelPickerSheet {

    fun formatActiveModelChipLabel(settings: AppCoderSettingsStore): String {
        return if (settings.executionMode == ExecutionMode.BROWSER_SUBSCRIPTION) {
            val p = settings.browserProvider
            if (p.isCopyOnly) "General · Copy Only ▾" else "${p.shortName} ▾"
        } else {
            val model = settings.getEffectiveApiModel(settings.selectedApiProvider)
            "API · $model ▾"
        }
    }

    fun show(
        context: Context,
        settings: AppCoderSettingsStore,
        viewModel: FileEditorViewModel,
        onSelectionChanged: () -> Unit,
        onOpenAdvancedSettings: () -> Unit
    ) {
        val dialog = BottomSheetDialog(context)
        val density = context.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(ContextCompat.getColor(context, R.color.appcoder_surface_container))
            setPadding(dp(20), dp(16), dp(20), dp(28))
        }

        // Top Header with Title + Close button
        val headerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(10))
        }

        val title = TextView(context).apply {
            text = "Choose AI Model / Mode"
            textSize = 18f
            setTypeface(null, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(context, R.color.appcoder_on_surface))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        headerRow.addView(title)

        val closeBtn = MaterialButton(
            context,
            null,
            com.google.android.material.R.attr.borderlessButtonStyle
        ).apply {
            text = "✕"
            textSize = 16f
            minWidth = dp(44)
            minimumWidth = dp(44)
            minHeight = dp(44)
            setTextColor(ContextCompat.getColor(context, R.color.appcoder_on_surface_variant))
            setOnClickListener { dialog.dismiss() }
        }
        headerRow.addView(closeBtn)
        root.addView(headerRow)

        // Section 1: Browser / Copy-Only Providers
        val browserHeader = TextView(context).apply {
            text = "CHAT / BROWSER MODE (SUBSCRIPTION OR COPY ONLY)"
            textSize = 11f
            setTypeface(null, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(context, R.color.appcoder_on_surface_variant))
            setPadding(0, dp(4), 0, dp(8))
        }
        root.addView(browserHeader)

        val isBrowser = settings.executionMode == ExecutionMode.BROWSER_SUBSCRIPTION
        for (provider in BrowserProvider.entries) {
            val isSelected = isBrowser && settings.browserProvider == provider
            val btn = MaterialButton(
                context,
                null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle
            ).apply {
                text = if (isSelected) "✓  ${provider.displayName}" else provider.displayName
                isAllCaps = false
                textAlignment = View.TEXT_ALIGNMENT_TEXT_START
                minHeight = dp(48)
                cornerRadius = dp(12)
                if (isSelected) {
                    setBackgroundColor(ContextCompat.getColor(context, R.color.appcoder_primary_container))
                    setTextColor(ContextCompat.getColor(context, R.color.appcoder_on_primary_container))
                } else {
                    setTextColor(ContextCompat.getColor(context, R.color.appcoder_on_surface))
                }
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(6) }
                setOnClickListener {
                    settings.executionMode = ExecutionMode.BROWSER_SUBSCRIPTION
                    settings.browserProvider = provider
                    dialog.dismiss()
                    onSelectionChanged()
                }
            }
            root.addView(btn)
        }

        if (isBrowser && settings.browserProvider.supportsStructuredOutputSchema) {
            val schemaBtn = MaterialButton(
                context,
                null,
                com.google.android.material.R.attr.borderlessButtonStyle
            ).apply {
                text = "📋 Copy AI Studio JSON Schema"
                isAllCaps = false
                setTextColor(ContextCompat.getColor(context, R.color.appcoder_primary))
                setOnClickListener {
                    BrowserAiBridge.copyToClipboard(
                        context,
                        "AI Studio JSON Schema",
                        BrowserAiBridge.getAiStudioStructuredOutputSchema()
                    )
                    Toast.makeText(context, "AI Studio JSON Schema copied.", Toast.LENGTH_SHORT).show()
                }
            }
            root.addView(schemaBtn)
        }

        // Section 2: Direct API Mode
        val apiHeader = TextView(context).apply {
            text = "DIRECT API MODE"
            textSize = 11f
            setTypeface(null, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(context, R.color.appcoder_on_surface_variant))
            setPadding(0, dp(14), 0, dp(8))
        }
        root.addView(apiHeader)

        val apiProvider = settings.selectedApiProvider
        val activeApiModel = settings.getEffectiveApiModel(apiProvider)
        val hasApiKey = settings.getApiKeyForProvider(apiProvider).isNotBlank()

        val cached = settings.getCachedLiveModels(apiProvider)
        val baseModels = if (cached.isNotEmpty()) {
            cached
        } else {
            GeminiHelper.getOfflineFallbackModels(apiProvider, settings.freeModelsOnly)
        }
        val filtered = if (settings.freeModelsOnly && GeminiHelper.hasFreeTier(apiProvider)) {
            baseModels.filter { GeminiHelper.isLikelyFreeModel(apiProvider, it) }.ifEmpty { baseModels }
        } else {
            baseModels
        }
        val modelChoices = linkedSetOf<String>().apply {
            if (activeApiModel.isNotBlank()) add(activeApiModel)
            addAll(filtered)
        }.toList()

        val apiSpinner = Spinner(context).apply {
            adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, modelChoices)
            setSelection(modelChoices.indexOfFirst { it.equals(activeApiModel, ignoreCase = true) }.coerceAtLeast(0))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(48)
            ).apply { bottomMargin = dp(8) }
        }
        root.addView(apiSpinner)

        val useApiBtn = MaterialButton(context).apply {
            val isApiActive = settings.executionMode == ExecutionMode.API
            text = when {
                !hasApiKey -> "Configure API Key ($apiProvider)"
                isApiActive -> "✓ Apply Selected API Model ($apiProvider)"
                else -> "Switch to API Mode ($apiProvider)"
            }
            isAllCaps = false
            minHeight = dp(48)
            cornerRadius = dp(12)
            setBackgroundColor(ContextCompat.getColor(context, R.color.appcoder_primary))
            setTextColor(ContextCompat.getColor(context, R.color.appcoder_on_primary))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
            setOnClickListener {
                val chosen = modelChoices.getOrElse(apiSpinner.selectedItemPosition) { activeApiModel }
                settings.executionMode = ExecutionMode.API
                viewModel.saveSelectedModel(chosen, isCustom = false)
                dialog.dismiss()
                onSelectionChanged()
                if (!hasApiKey) {
                    onOpenAdvancedSettings()
                }
            }
        }
        root.addView(useApiBtn)

        val advBtn = MaterialButton(
            context,
            null,
            com.google.android.material.R.attr.borderlessButtonStyle
        ).apply {
            text = "⚙ API Keys, Live Models & Batch Settings"
            isAllCaps = false
            setTextColor(ContextCompat.getColor(context, R.color.appcoder_on_surface_variant))
            setOnClickListener {
                dialog.dismiss()
                onOpenAdvancedSettings()
            }
        }
        root.addView(advBtn)

        val scroll = ScrollView(context).apply {
            isFillViewport = true
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            addView(root)
        }
        dialog.setContentView(scroll)

        // Expand immediately to fill the screen from the top (no initial drag/scroll needed)
        dialog.setOnShowListener {
            val bottomSheet = dialog.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
                ?: return@setOnShowListener
            bottomSheet.setBackgroundColor(ContextCompat.getColor(context, R.color.appcoder_surface_container))
            bottomSheet.layoutParams = bottomSheet.layoutParams.apply {
                height = ViewGroup.LayoutParams.MATCH_PARENT
            }
            val behavior = BottomSheetBehavior.from(bottomSheet)
            behavior.skipCollapsed = true
            behavior.isFitToContents = false
            behavior.expandedOffset = 0
            behavior.state = BottomSheetBehavior.STATE_EXPANDED
        }

        dialog.show()
    }
}