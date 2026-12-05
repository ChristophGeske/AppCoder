package com.itsaky.androidide.dialogs.ai

import android.content.Context
import android.view.View
import android.widget.Button
import android.widget.TextView
import com.google.android.material.textfield.TextInputEditText

enum class SpotlightStep {
    PROJECT_HUB,
    WRITE_PROMPT,
    PASTE_OUTPUT,
    FIX_ERROR
}

/**
 * Manages the 4 focused workflow submenus (Project Hub -> Describe -> Paste -> Fix Error)
 * so only controls relevant to the current pipeline phase are shown.
 */
class FileEditorSpotlightHelper(
    private val context: Context,
    private val scrollController: FileEditorScrollController,
    private val phaseHeaderBar: View,
    private val btnPhaseBack: Button,
    private val tvPhaseTitle: TextView,
    private val phaseProjectHub: View,
    private val phaseDescribe: View,
    private val phasePaste: View,
    private val phaseFixError: View,
    private val tvPasteStepTitle: TextView,
    private val etErrorOutput: TextInputEditText,
    private val onPhaseChanged: (SpotlightStep) -> Unit = {}
) {
    var currentStep: SpotlightStep = SpotlightStep.PROJECT_HUB
        private set

    fun apply(step: SpotlightStep, autoScroll: Boolean = true) {
        currentStep = step

        phaseProjectHub.visibility = if (step == SpotlightStep.PROJECT_HUB) View.VISIBLE else View.GONE
        phaseDescribe.visibility = if (step == SpotlightStep.WRITE_PROMPT) View.VISIBLE else View.GONE
        phasePaste.visibility = if (step == SpotlightStep.PASTE_OUTPUT) View.VISIBLE else View.GONE
        phaseFixError.visibility = if (step == SpotlightStep.FIX_ERROR) View.VISIBLE else View.GONE

        // Phase header (Back + Model Picker) shows in active work phases; Project Hub has its own clean header with Settings
        phaseHeaderBar.visibility = if (step == SpotlightStep.PROJECT_HUB) View.GONE else View.VISIBLE

        when (step) {
            SpotlightStep.PROJECT_HUB -> Unit
            SpotlightStep.WRITE_PROMPT -> {
                btnPhaseBack.text = "← Project"
                tvPhaseTitle.text = "Describe App"
            }
            SpotlightStep.PASTE_OUTPUT -> {
                btnPhaseBack.text = "← Prompt"
                tvPhaseTitle.text = "Paste AI Code"
                tvPasteStepTitle.text = "Paste AI Code or Error Fix"
            }
            SpotlightStep.FIX_ERROR -> {
                btnPhaseBack.text = "← Project"
                tvPhaseTitle.text = "Fix Error"
            }
        }

        if (autoScroll) {
            scrollController.selectSection(FileEditorScrollController.SECTION_SETUP)
        }
        onPhaseChanged(step)
    }

    /**
     * Navigates one phase back. Returns true if handled internally, false if already at Project Hub.
     */
    fun navigateBack(): Boolean {
        return when (currentStep) {
            SpotlightStep.PROJECT_HUB -> false
            SpotlightStep.WRITE_PROMPT -> {
                apply(SpotlightStep.PROJECT_HUB, autoScroll = true)
                true
            }
            SpotlightStep.PASTE_OUTPUT -> {
                val hasError = etErrorOutput.text?.toString()?.isNotBlank() == true
                apply(if (hasError) SpotlightStep.FIX_ERROR else SpotlightStep.WRITE_PROMPT, autoScroll = true)
                true
            }
            SpotlightStep.FIX_ERROR -> {
                apply(SpotlightStep.PROJECT_HUB, autoScroll = true)
                true
            }
        }
    }
}