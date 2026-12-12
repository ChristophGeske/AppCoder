package com.itsaky.androidide.dialogs.ai

import android.content.Context
import android.graphics.Typeface
import android.text.InputType
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.itsaky.androidide.dialogs.FileEditorViewModel
import com.itsaky.androidide.dialogs.GeminiHelper
import com.itsaky.androidide.dialogs.ProjectFileUtils

object AiAdvancedSettingsDialog {

    fun show(
        context: Context,
        settings: AppCoderSettingsStore,
        viewModel: FileEditorViewModel,
        fetchedModelList: MutableList<String>,
        onSaved: () -> Unit
    ) {
        val density = context.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()

        fun sectionHeader(title: String) = TextView(context).apply {
            text = title
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            setPadding(0, dp(14), 0, dp(6))
        }

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(12))
        }

        // 1. Provider & API Key
        root.addView(sectionHeader("API PROVIDER & KEY"))

        val cbFreeProvidersOnly = CheckBox(context).apply {
            text = "Show Free-Tier Providers Only (Google, Groq)"
            isChecked = settings.freeProvidersOnly
        }
        root.addView(cbFreeProvidersOnly)

        val providerSpinner = Spinner(context)
        root.addView(providerSpinner)

        val apiKeyInput = EditText(context).apply {
            hint = "Paste API Key for selected provider"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        root.addView(apiKeyInput)

        // 2. Live Model Picker (0-token free query + exact active/downgraded model sync)
        root.addView(sectionHeader("API MODEL (LIVE FREE QUERY — 0 TOKENS)"))

        val cbFreeModelsOnly = CheckBox(context).apply {
            text = "Filter to Free-Tier Models Only"
            isChecked = settings.freeModelsOnly
        }
        root.addView(cbFreeModelsOnly)

        val tvModelFetchStatus = TextView(context).apply {
            textSize = 12f
            setPadding(dp(4), dp(2), dp(4), dp(4))
            text = "Checking available models..."
        }
        root.addView(tvModelFetchStatus)

        val modelSpinner = Spinner(context)
        root.addView(modelSpinner)

        val btnRefreshModels = Button(context).apply {
            text = "↻ Refresh Live Models (Free)"
        }
        root.addView(btnRefreshModels)

        val cbUseCustomModel = CheckBox(context).apply {
            text = "Use Custom Model ID"
            isChecked = settings.useCustomModel
        }
        root.addView(cbUseCustomModel)

        val customModelInput = EditText(context).apply {
            hint = "e.g., gemini-4-hydrogen or custom-model-id"
            visibility = if (settings.useCustomModel) View.VISIBLE else View.GONE
        }
        root.addView(customModelInput)

        // State inside dialog
        var currentProviders: List<String> = emptyList()
        var currentModels: List<String> = emptyList()
        var selectedProvider: String = settings.selectedApiProvider
        var chosenModel: String = settings.getEffectiveApiModel(selectedProvider)
        var suppressSpinnerEvents = false

        fun populateModelSpinner(provider: String, liveModels: List<String>, sourceLabel: String) {
            val baseList = if (liveModels.isNotEmpty()) {
                liveModels
            } else {
                val cached = settings.getCachedLiveModels(provider)
                if (cached.isNotEmpty()) cached
                else GeminiHelper.getOfflineFallbackModels(provider, cbFreeModelsOnly.isChecked)
            }

            val filtered = if (cbFreeModelsOnly.isChecked && GeminiHelper.hasFreeTier(provider)) {
                baseList.filter { GeminiHelper.isLikelyFreeModel(provider, it) }.ifEmpty { baseList }
            } else {
                baseList
            }

            val finalModels = linkedSetOf<String>()
            // Always ensure the currently active/downgraded model appears in the dropdown
            // so Settings never silently hides it or jumps to index 0.
            if (chosenModel.isNotBlank() && !cbUseCustomModel.isChecked) {
                if (chosenModel !in filtered) {
                    finalModels.add(chosenModel)
                }
            }
            finalModels.addAll(filtered)
            currentModels = finalModels.toList()

            suppressSpinnerEvents = true
            modelSpinner.adapter = ArrayAdapter(
                context,
                android.R.layout.simple_spinner_dropdown_item,
                currentModels
            )
            val idx = currentModels.indexOfFirst { it.equals(chosenModel, ignoreCase = true) }.coerceAtLeast(0)
            modelSpinner.setSelection(idx, false)
            if (currentModels.isNotEmpty()) {
                chosenModel = currentModels[idx]
            }
            suppressSpinnerEvents = false

            tvModelFetchStatus.text = sourceLabel
        }

        fun fetchLiveModelsForSelectedProvider() {
            val provider = selectedProvider
            val key = apiKeyInput.text?.toString()?.trim().orEmpty()
            val cached = settings.getCachedLiveModels(provider)

            if (key.isBlank()) {
                populateModelSpinner(
                    provider = provider,
                    liveModels = emptyList(),
                    sourceLabel = if (cached.isNotEmpty()) {
                        "Using ${cached.size} cached models (enter API key to refresh live)"
                    } else {
                        "Enter an API key to query live models (showing offline fallback)"
                    }
                )
                return
            }

            tvModelFetchStatus.text = "⏳ Querying live models from $provider (free, 0 tokens)..."
            viewModel.fetchModelsFromApi(provider, key) { liveList ->
                if (provider != selectedProvider) return@fetchModelsFromApi
                if (liveList.isNotEmpty()) {
                    fetchedModelList.clear()
                    fetchedModelList.addAll(liveList)
                    settings.saveCachedLiveModels(provider, liveList)
                    populateModelSpinner(
                        provider = provider,
                        liveModels = liveList,
                        sourceLabel = "✓ Loaded ${liveList.size} live models from $provider (free API query)"
                    )
                } else {
                    populateModelSpinner(
                        provider = provider,
                        liveModels = emptyList(),
                        sourceLabel = if (cached.isNotEmpty()) {
                            "Offline / key rejected — showing ${cached.size} cached models"
                        } else {
                            "Offline / key rejected — showing hardcoded fallback models"
                        }
                    )
                }
            }
        }

        fun syncFreeModelsCheckboxForProvider(provider: String) {
            val hasFree = GeminiHelper.hasFreeTier(provider)
            cbFreeModelsOnly.isEnabled = hasFree
            cbFreeModelsOnly.text = if (hasFree) {
                "Filter to Free-Tier Models Only"
            } else {
                "Filter to Free-Tier Models Only ($provider has no free API tier — showing all models)"
            }
        }

        fun populateProviderSpinner() {
            val baseProviders = GeminiHelper.getAvailableProviders(cbFreeProvidersOnly.isChecked).toMutableList()
            if (selectedProvider !in baseProviders) {
                baseProviders.add(0, selectedProvider)
            }
            currentProviders = baseProviders

            suppressSpinnerEvents = true
            providerSpinner.adapter = ArrayAdapter(
                context,
                android.R.layout.simple_spinner_dropdown_item,
                currentProviders
            )
            val idx = currentProviders.indexOfFirst { it == selectedProvider }.coerceAtLeast(0)
            providerSpinner.setSelection(idx, false)
            selectedProvider = currentProviders[idx]
            apiKeyInput.setText(settings.getApiKeyForProvider(selectedProvider))
            customModelInput.setText(settings.getCustomModelForProvider(selectedProvider))
            chosenModel = settings.getEffectiveApiModel(selectedProvider)
            syncFreeModelsCheckboxForProvider(selectedProvider)
            suppressSpinnerEvents = false

            // Immediately show cached/fallback with exact active model, then live-refresh in background
            val cached = settings.getCachedLiveModels(selectedProvider)
            populateModelSpinner(
                provider = selectedProvider,
                liveModels = cached,
                sourceLabel = if (cached.isNotEmpty()) "Cached models loaded — refreshing live..." else "Loading live models..."
            )
            fetchLiveModelsForSelectedProvider()
        }

        providerSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (suppressSpinnerEvents) return
                val nextProvider = currentProviders.getOrNull(position) ?: return
                if (nextProvider == selectedProvider) return
                // Save key typed for previous provider before switching
                settings.setApiKeyForProvider(selectedProvider, apiKeyInput.text?.toString().orEmpty())
                selectedProvider = nextProvider
                apiKeyInput.setText(settings.getApiKeyForProvider(selectedProvider))
                customModelInput.setText(settings.getCustomModelForProvider(selectedProvider))
                chosenModel = settings.getEffectiveApiModel(selectedProvider)
                syncFreeModelsCheckboxForProvider(selectedProvider)
                fetchLiveModelsForSelectedProvider()
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        modelSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (suppressSpinnerEvents) return
                currentModels.getOrNull(position)?.let { chosenModel = it }
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        cbFreeProvidersOnly.setOnCheckedChangeListener { _, _ -> populateProviderSpinner() }
        cbFreeModelsOnly.setOnCheckedChangeListener { _, _ ->
            populateModelSpinner(
                provider = selectedProvider,
                liveModels = settings.getCachedLiveModels(selectedProvider),
                sourceLabel = tvModelFetchStatus.text.toString()
            )
        }
        cbUseCustomModel.setOnCheckedChangeListener { _, isChecked ->
            customModelInput.visibility = if (isChecked) View.VISIBLE else View.GONE
            modelSpinner.isEnabled = !isChecked
        }
        modelSpinner.isEnabled = !settings.useCustomModel
        btnRefreshModels.setOnClickListener { fetchLiveModelsForSelectedProvider() }

        // 2b. Batch Size (Speed vs. Timeout Risk)
        root.addView(sectionHeader("BATCH SIZE (API & BROWSER: ONE-SHOT VS. SAFE PACKAGES)"))

        val batchPresets = BatchSizePreset.entries
        val batchSpinner = Spinner(context).apply {
            adapter = ArrayAdapter(
                context,
                android.R.layout.simple_spinner_dropdown_item,
                batchPresets.map { it.dropdownLabel }
            )
            setSelection(batchPresets.indexOf(settings.batchSizePreset).coerceAtLeast(0))
        }
        root.addView(batchSpinner)

        fun formatBatchHelp(preset: BatchSizePreset): String {
            return if (preset.isOneShot) {
                preset.description
            } else {
                "${preset.description}\n\n" +
                        "⚠️ Multi-Batch Note: Switching AI models/providers mid-batch is more complex because a new chat does not remember Batch #1. " +
                        "If you need to switch models mid-batch in Browser Mode, tap '🔄 Switch Model / New Chat (Full Context)' in the Batch box so AppCoder bundles your full description and all already-written files into the next prompt. " +
                        "(In API Mode, switching models automatically re-reads all files on disk.)"
            }
        }

        val batchNote = TextView(context).apply {
            textSize = 12f
            setPadding(dp(4), dp(4), dp(4), dp(8))
            text = formatBatchHelp(settings.batchSizePreset)
        }
        root.addView(batchNote)

        batchSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                val chosen = batchPresets.getOrElse(position) { BatchSizePreset.ONE_SHOT }
                batchNote.text = formatBatchHelp(chosen)
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        // 3. Automation & Developer Build Controls
        root.addView(sectionHeader("AUTOMATION & DEVELOPER BUILD"))

        val cbAutoDowngrade = CheckBox(context).apply {
            text = "Prompt to Downgrade Model on Quota / Overload"
            isChecked = settings.autoDowngradeEnabled
        }
        root.addView(cbAutoDowngrade)

        val cbAutoFix = CheckBox(context).apply {
            text = "Auto-Fix Build Errors (API Mode)"
            isChecked = settings.autoFixEnabled
        }
        root.addView(cbAutoFix)

        val cbAutoTest = CheckBox(context).apply {
            text = "Auto-Test Generated Apps (Run Unit Tests Before Install)"
            isChecked = settings.autoTestGeneratedApps
        }
        root.addView(cbAutoTest)

        val tvAutoTestHint = TextView(context).apply {
            text = "Runs on-device JUnit tests as a safety net (silent pass = 0 extra tokens). Turn off to save initial output tokens."
            textSize = 11f
            setPadding(dp(28), 0, dp(4), dp(6))
        }
        root.addView(tvAutoTestHint)

        val cbDevBuild = CheckBox(context).apply {
            text = "Enable Dev Bridge (Floating AI Fix & Crash Capture)"
            isChecked = settings.devBuildEnabled
        }
        root.addView(cbDevBuild)

        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M) {
            val hasOverlay = android.provider.Settings.canDrawOverlays(context)
            val btnOverlayPerm = Button(context).apply {
                text = if (hasOverlay) {
                    "✓ Hintergrund-Install-Popup erlaubt (Über anderen Apps)"
                } else {
                    "Erlauben: Install-Popup über anderen Apps anzeigen"
                }
            }
            btnOverlayPerm.setOnClickListener {
                try {
                    val intent = android.content.Intent(
                        android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        android.net.Uri.parse("package:${context.packageName}")
                    ).apply { addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK) }
                    context.startActivity(intent)
                } catch (_: Exception) {
                    Toast.makeText(context, "Bitte in den Android-App-Einstellungen 'Über anderen Apps einblenden' aktivieren.", Toast.LENGTH_LONG).show()
                }
            }
            root.addView(btnOverlayPerm)
        }

        // 3b. Contextual Hint Popups
        root.addView(sectionHeader("HELP & HINT POPUPS"))

        val hiddenCount = settings.dismissedHintCount()
        val btnReenableHints = Button(context).apply {
            text = if (hiddenCount > 0) {
                "Re-enable All Hint Popups ($hiddenCount disabled)"
            } else {
                "Re-enable All Hint Popups (All active)"
            }
        }
        btnReenableHints.setOnClickListener {
            val restored = settings.resetAllHints()
            btnReenableHints.text = "Re-enable All Hint Popups (All active)"
            Toast.makeText(
                context,
                if (restored > 0) "Re-enabled $restored hint popup(s)." else "All hint popups are already enabled.",
                Toast.LENGTH_SHORT
            ).show()
        }
        root.addView(btnReenableHints)

        // 4. Re-run Onboarding
        val btnRerunOnboarding = Button(context).apply {
            text = "Open Setup Guide"
        }
        root.addView(btnRerunOnboarding)

        val btnWarmupGradleCache = Button(context).apply {
            text = if (settings.gradleCacheWarmedUp) {
                "⚡ Re-run Build Cache Warm-Up (Cache Ready)"
            } else {
                "⚡ Warm Up Build Cache (1-Time Speed Boost)"
            }
        }
        root.addView(btnWarmupGradleCache)

        // 5. Software Updates (GitHub Releases)
        root.addView(sectionHeader("SOFTWARE UPDATES"))

        val hasUpdate = AppCoderUpdateManager.hasCachedUpdateAvailable(context, settings)
        val latestTag = settings.cachedLatestReleaseTag
        val btnSoftwareUpdates = Button(context).apply {
            text = if (hasUpdate && latestTag.isNotBlank()) {
                "⬇ Software Updates (Updates Available: $latestTag)"
            } else {
                "🔄 Software Updates (Check & Release Notes)"
            }
        }
        root.addView(btnSoftwareUpdates)

        populateProviderSpinner()

        val scroll = ScrollView(context).apply { addView(root) }
        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle("⚙ Advanced Settings")
            .setView(scroll)
            .setPositiveButton("Save Settings") { _, _ ->
                val enteredKey = apiKeyInput.text?.toString()?.trim().orEmpty()
                val useCustom = cbUseCustomModel.isChecked
                val customId = customModelInput.text?.toString()?.trim().orEmpty()
                val finalModel = if (useCustom && customId.isNotBlank()) customId else chosenModel

                settings.freeProvidersOnly = cbFreeProvidersOnly.isChecked
                settings.freeModelsOnly = cbFreeModelsOnly.isChecked
                settings.autoDowngradeEnabled = cbAutoDowngrade.isChecked
                settings.autoFixEnabled = cbAutoFix.isChecked
                settings.autoTestGeneratedApps = cbAutoTest.isChecked
                settings.devBuildEnabled = cbDevBuild.isChecked
                ProjectFileUtils.isDevBuildEnabled = cbDevBuild.isChecked
                settings.batchSizePreset = batchPresets[
                    batchSpinner.selectedItemPosition.coerceIn(0, batchPresets.lastIndex)
                ]

                viewModel.setDowngradeEnabled(cbAutoDowngrade.isChecked)
                viewModel.saveProviderAndApiKey(selectedProvider, enteredKey)
                viewModel.saveSelectedModel(finalModel, isCustom = useCustom && customId.isNotBlank())
                onSaved()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .create()

        btnRerunOnboarding.setOnClickListener {
            dialog.dismiss()
            AiOnboardingDialog.show(context, settings, isFirstLaunch = false) { onSaved() }
        }

        btnWarmupGradleCache.setOnClickListener {
            dialog.dismiss()
            viewModel.startGradleCacheWarmup()
        }

        btnSoftwareUpdates.setOnClickListener {
            dialog.dismiss()
            AppCoderUpdateManager.showSoftwareUpdatesDialog(context, settings) {
                onSaved()
            }
        }

        dialog.show()
    }
}