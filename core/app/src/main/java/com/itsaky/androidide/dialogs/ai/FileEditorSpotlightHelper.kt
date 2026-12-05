package com.itsaky.androidide.dialogs.ai

import android.content.Context
import android.view.View
import android.widget.Button
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.google.android.material.card.MaterialCardView
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.itsaky.androidide.R

enum class SpotlightStep {
    PROJECT_HUB,
    WRITE_PROMPT,
    PASTE_OUTPUT,
    FIX_ERROR
}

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
    private val browserPasteCard: MaterialCardView,
    private val pastedResponseLayout: TextInputLayout,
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

        phaseHeaderBar.visibility = if (step == SpotlightStep.PROJECT_HUB) View.GONE else View.VISIBLE

        when (step) {
            SpotlightStep.PROJECT_HUB -> Unit
            SpotlightStep.WRITE_PROMPT -> {
                btnPhaseBack.text = "← Back"
                tvPhaseTitle.text = "Describe App"
            }
            SpotlightStep.PASTE_OUTPUT -> {
                btnPhaseBack.text = "← Back"
                tvPhaseTitle.text = "Paste AI Code"
            }
            SpotlightStep.FIX_ERROR -> {
                btnPhaseBack.text = "← Back"
                tvPhaseTitle.text = "Build / Runtime Error"
            }
        }

        if (autoScroll) {
            scrollController.selectSection(FileEditorScrollController.SECTION_SETUP)
        }
        onPhaseChanged(step)
    }

    /**
     * Highlights the Paste card with a red border and unmistakable copy when AppCoder
     * is waiting for the user to paste an AI-generated Error Fix.
     */
    fun applyPasteErrorFixHighlight(isAwaitingErrorFix: Boolean) {
        val density = context.resources.displayMetrics.density
        if (isAwaitingErrorFix) {
            browserPasteCard.strokeColor = ContextCompat.getColor(context, R.color.appcoder_error)
            browserPasteCard.strokeWidth = (2 * density).toInt()
            tvPasteStepTitle.text = "Paste AI Error Fix Code Here"
            tvPasteStepTitle.setTextColor(ContextCompat.getColor(context, R.color.appcoder_error))
            pastedResponseLayout.hint = "Paste newly generated fix code here (replaces previous code)"
            if (currentStep == SpotlightStep.PASTE_OUTPUT) {
                tvPhaseTitle.text = "Paste Error Fix"
            }
        } else {
            browserPasteCard.strokeColor = ContextCompat.getColor(context, R.color.appcoder_outline_variant)
            browserPasteCard.strokeWidth = (1 * density).toInt()
            tvPasteStepTitle.text = "Paste AI Code or Error Fix"
            tvPasteStepTitle.setTextColor(ContextCompat.getColor(context, R.color.appcoder_on_surface))
            pastedResponseLayout.hint = "Paste ===APPCODER_START=== ... output here"
            if (currentStep == SpotlightStep.PASTE_OUTPUT) {
                tvPhaseTitle.text = "Paste AI Code"
            }
        }
    }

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