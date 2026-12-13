package com.itsaky.androidide.activities.editor

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LiveData
import com.google.android.material.tabs.TabLayout
import com.itsaky.androidide.dialogs.AiLogColorizer
import com.itsaky.androidide.dialogs.AiSessionLogStore
import kotlin.math.roundToInt

enum class EditorAiSplitState {
    HIDDEN,
    AI_COLLAPSED_LEFT,
    AI_EXPANDED_LEFT
}

data class EditorAiSplitViews(
    val aiSplitTabs: TabLayout,
    val btnToggleAiSplitPanel: Button,
    val aiSplitOpenFullSetupBtn: Button,
    val btnBuildAndRunLabeled: View,
    val btnStopBuildLabeled: View,
    val aiSplitStopAiBtn: View,
    val aiSplitHeader: View,
    val aiSplitContentText: TextView,
    val buildPeekOverlay: View,
    val aiSplitCloseBtn: View,
    val aiSplitCopyBtn: View,
    val aiSplitPanel: View,
    val aiSplitSetupContainer: View,
    val aiSplitTitle: TextView,
    val viewContainer: View,
    val bottomSheet: View
)

class EditorAiSplitPanelController(
    private val context: Context,
    private val lifecycleOwner: LifecycleOwner,
    private val views: EditorAiSplitViews,
    private val isBuildActiveProvider: () -> Boolean,
    private val shouldAutoBuildProvider: () -> Boolean,
    private val onRunBuildClicked: () -> Unit,
    private val onStopBuildClicked: () -> Unit,
    private val onOpenFullAiSetup: () -> Unit
) {

    var currentState: EditorAiSplitState = EditorAiSplitState.HIDDEN
        private set

    private var selectedSplitTabIndex = 2 // Default to Result

    fun setup(
        isBuildInProgressLive: LiveData<Boolean>,
        isInitializingLive: LiveData<Boolean>
    ) {
        views.aiSplitTabs.getTabAt(2)?.select()

        applyCyberpunkButtonStyle(views.btnToggleAiSplitPanel)
        applyCyberpunkButtonStyle(views.aiSplitOpenFullSetupBtn)

        isBuildInProgressLive.observe(lifecycleOwner) {
            updateBuildButtonsVisualState(isBuildActiveProvider())
        }
        isInitializingLive.observe(lifecycleOwner) {
            updateBuildButtonsVisualState(isBuildActiveProvider())
        }
        updateBuildButtonsVisualState(isBuildActiveProvider())

        views.btnToggleAiSplitPanel.setOnClickListener {
            val next = when (currentState) {
                EditorAiSplitState.HIDDEN -> EditorAiSplitState.AI_COLLAPSED_LEFT
                EditorAiSplitState.AI_COLLAPSED_LEFT, EditorAiSplitState.AI_EXPANDED_LEFT -> EditorAiSplitState.HIDDEN
            }
            setState(next)
        }

        views.btnBuildAndRunLabeled.setOnClickListener {
            updateBuildButtonsVisualState(true)
            onRunBuildClicked()
        }

        views.btnStopBuildLabeled.setOnClickListener {
            onStopBuildClicked()
            updateBuildButtonsVisualState(false)
        }

        views.aiSplitOpenFullSetupBtn.setOnClickListener { onOpenFullAiSetup() }
        views.aiSplitStopAiBtn.visibility = View.GONE

        views.aiSplitHeader.setOnClickListener {
            val next = when (currentState) {
                EditorAiSplitState.AI_COLLAPSED_LEFT -> EditorAiSplitState.AI_EXPANDED_LEFT
                EditorAiSplitState.AI_EXPANDED_LEFT -> EditorAiSplitState.AI_COLLAPSED_LEFT
                EditorAiSplitState.HIDDEN -> EditorAiSplitState.AI_COLLAPSED_LEFT
            }
            setState(next)
        }

        views.aiSplitContentText.setOnClickListener {
            if (currentState == EditorAiSplitState.AI_COLLAPSED_LEFT) {
                setState(EditorAiSplitState.AI_EXPANDED_LEFT)
            }
        }

        views.buildPeekOverlay.setOnClickListener {
            setState(EditorAiSplitState.AI_COLLAPSED_LEFT)
        }

        views.aiSplitCloseBtn.setOnClickListener {
            val next = if (currentState == EditorAiSplitState.AI_EXPANDED_LEFT) {
                EditorAiSplitState.AI_COLLAPSED_LEFT
            } else {
                EditorAiSplitState.HIDDEN
            }
            setState(next)
        }

        views.aiSplitCopyBtn.setOnClickListener {
            val txt = views.aiSplitContentText.text?.toString().orEmpty()
            if (txt.isNotBlank()) {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("AI Output", txt))
                Toast.makeText(context, "Copied to clipboard!", Toast.LENGTH_SHORT).show()
            }
        }

        views.aiSplitTabs.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab?) {
                selectedSplitTabIndex = tab?.position ?: 2
                refreshText()
            }
            override fun onTabUnselected(tab: TabLayout.Tab?) {}
            override fun onTabReselected(tab: TabLayout.Tab?) {}
        })

        AiSessionLogStore.conclusionText.observe(lifecycleOwner) { refreshText() }
        AiSessionLogStore.logText.observe(lifecycleOwner) { refreshText() }
        AiSessionLogStore.hasActiveAiSession.observe(lifecycleOwner) { hasSession ->
            if (hasSession && currentState == EditorAiSplitState.HIDDEN && shouldAutoBuildProvider()) {
                setState(EditorAiSplitState.AI_COLLAPSED_LEFT)
            }
        }
    }

    fun updateBuildButtonsVisualState(isBuildActive: Boolean) {
        views.btnBuildAndRunLabeled.isEnabled = !isBuildActive
        views.btnBuildAndRunLabeled.alpha = if (isBuildActive) 0.4f else 1.0f
        views.btnBuildAndRunLabeled.backgroundTintList = ColorStateList.valueOf(
            if (isBuildActive) Color.parseColor("#455A64") else Color.parseColor("#00C853")
        )

        views.btnStopBuildLabeled.isEnabled = isBuildActive
        views.btnStopBuildLabeled.alpha = if (isBuildActive) 1.0f else 0.4f
        views.btnStopBuildLabeled.backgroundTintList = ColorStateList.valueOf(
            if (isBuildActive) Color.parseColor("#FF1744") else Color.parseColor("#455A64")
        )
    }

    fun collapseIfExpanded() {
        if (currentState == EditorAiSplitState.AI_EXPANDED_LEFT) {
            setState(EditorAiSplitState.AI_COLLAPSED_LEFT)
        }
    }

    fun setState(newState: EditorAiSplitState) {
        currentState = newState
        val screenWidth = context.resources.displayMetrics.widthPixels.takeIf { it > 0 } ?: 1080
        val dp44 = (44 * context.resources.displayMetrics.density).roundToInt()
        val slidingViews = listOf(views.viewContainer, views.bottomSheet)

        when (newState) {
            EditorAiSplitState.HIDDEN -> {
                views.aiSplitPanel.visibility = View.GONE
                views.aiSplitTabs.visibility = View.GONE
                views.aiSplitSetupContainer.visibility = View.GONE
                views.buildPeekOverlay.visibility = View.GONE
                views.btnToggleAiSplitPanel.text = "▶ AI Menu"
                slidingViews.forEach { v ->
                    v.layoutParams = (v.layoutParams as ViewGroup.MarginLayoutParams).apply {
                        marginStart = 0
                        marginEnd = 0
                    }
                }
            }

            EditorAiSplitState.AI_COLLAPSED_LEFT -> {
                val leftWidth = (screenWidth * 0.36f).roundToInt()
                views.aiSplitPanel.visibility = View.VISIBLE
                views.aiSplitTabs.visibility = View.VISIBLE
                views.aiSplitSetupContainer.visibility = if (selectedSplitTabIndex == 0) View.VISIBLE else View.GONE
                views.aiSplitPanel.layoutParams = (views.aiSplitPanel.layoutParams as CoordinatorLayout.LayoutParams).apply {
                    width = leftWidth
                    gravity = Gravity.START
                }
                views.buildPeekOverlay.visibility = View.GONE
                views.btnToggleAiSplitPanel.text = "◀ Fold AI"
                slidingViews.forEach { v ->
                    v.layoutParams = (v.layoutParams as ViewGroup.MarginLayoutParams).apply {
                        marginStart = leftWidth
                        marginEnd = 0
                    }
                }
            }

            EditorAiSplitState.AI_EXPANDED_LEFT -> {
                val leftWidth = screenWidth - dp44
                views.aiSplitPanel.visibility = View.VISIBLE
                views.aiSplitTabs.visibility = View.VISIBLE
                views.aiSplitPanel.layoutParams = (views.aiSplitPanel.layoutParams as CoordinatorLayout.LayoutParams).apply {
                    width = leftWidth
                    gravity = Gravity.START
                }
                views.buildPeekOverlay.visibility = View.VISIBLE
                views.buildPeekOverlay.layoutParams = (views.buildPeekOverlay.layoutParams as CoordinatorLayout.LayoutParams).apply {
                    width = dp44
                    gravity = Gravity.END
                }
                views.btnToggleAiSplitPanel.text = "◀ Fold AI"
                slidingViews.forEach { v ->
                    v.layoutParams = (v.layoutParams as ViewGroup.MarginLayoutParams).apply {
                        marginStart = leftWidth
                        marginEnd = dp44
                    }
                }
            }
        }
        refreshText()
    }

    private fun refreshText() {
        val tabName = when (selectedSplitTabIndex) {
            0 -> "Setup"
            1 -> "Log"
            else -> "Result"
        }
        views.aiSplitTitle.text = if (currentState == EditorAiSplitState.AI_COLLAPSED_LEFT) {
            "$tabName ▶ (Expand)"
        } else {
            "$tabName ◀ (Shrink)"
        }

        views.aiSplitSetupContainer.visibility = if (selectedSplitTabIndex == 0) View.VISIBLE else View.GONE

        when (selectedSplitTabIndex) {
            0 -> {
                val appName = AiSessionLogStore.appName.value.orEmpty()
                val model = AiSessionLogStore.modelName.value.orEmpty()
                views.aiSplitContentText.text =
                    "Project: ${appName.ifBlank { "Current Project" }}\nModel: ${model.ifBlank { "Default" }}\n\nTap 'Open Full AI Setup' above to edit prompts or switch models."
            }
            1 -> {
                val rawLog = AiSessionLogStore.logText.value.orEmpty()
                if (rawLog.isBlank()) {
                    views.aiSplitContentText.text = "No AI log recorded in this session yet."
                } else {
                    views.aiSplitContentText.setText(AiLogColorizer.format(rawLog), TextView.BufferType.SPANNABLE)
                }
            }
            else -> {
                val conclusion = AiSessionLogStore.conclusionText.value.orEmpty()
                val appName = AiSessionLogStore.appName.value.orEmpty()
                val model = AiSessionLogStore.modelName.value.orEmpty()
                views.aiSplitContentText.text = if (conclusion.isNotBlank()) {
                    "App: $appName ($model)\n\nAI Conclusion:\n$conclusion"
                } else {
                    "No AI conclusion yet."
                }
            }
        }
    }

    private fun applyCyberpunkButtonStyle(button: Button) {
        val density = context.resources.displayMetrics.density
        val drawable = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(
                Color.parseColor("#9D4EDD"),
                Color.parseColor("#FF007F"),
                Color.parseColor("#00F0FF")
            )
        ).apply {
            cornerRadius = 12f * density
            setStroke((1.5f * density).roundToInt(), Color.parseColor("#80FFFFFF"))
        }
        button.backgroundTintList = null
        button.background = drawable
        button.setTextColor(Color.WHITE)
    }
}