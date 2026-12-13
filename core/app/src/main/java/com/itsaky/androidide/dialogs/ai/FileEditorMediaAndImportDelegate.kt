package com.itsaky.androidide.dialogs.ai

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.speech.RecognizerIntent
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.itsaky.androidide.R
import com.itsaky.androidide.appcoder.bundle.GitHubRepoInfo
import com.itsaky.androidide.appcoder.bundle.GitHubSearchDialog
import com.itsaky.androidide.appcoder.bundle.ImportedBundleResult

class FileEditorMediaAndImportDelegate(
    private val activity: AppCompatActivity,
    private val settings: AppCoderSettingsStore,
    private val onVoiceRecognized: (String) -> Unit,
    private val onImportUriSelected: (uri: Uri, isFolderTree: Boolean, onDone: (ImportedBundleResult) -> Unit) -> Unit,
    private val onGitHubRepoSelected: (repo: GitHubRepoInfo, onDone: (ImportedBundleResult) -> Unit) -> Unit,
    private val onImportedProjectReady: (ImportedBundleResult) -> Unit
) {
    private var pendingAssetPickCallback: ((List<Uri>) -> Unit)? = null

    private val voiceInputLauncher = activity.registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val spoken = result.data
                ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                ?.firstOrNull()
                ?.trim()
                .orEmpty()
            if (spoken.isNotBlank()) onVoiceRecognized(spoken)
        }
    }

    private val pickMultipleAssetsLauncher = activity.registerForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        val cb = pendingAssetPickCallback
        pendingAssetPickCallback = null
        cb?.invoke(uris ?: emptyList())
    }

    private val pickSingleAssetLauncher = activity.registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        val cb = pendingAssetPickCallback
        pendingAssetPickCallback = null
        cb?.invoke(if (uri != null) listOf(uri) else emptyList())
    }

    private val importTxtBundleLauncher = activity.registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            onImportUriSelected(uri, false, onImportedProjectReady)
        }
    }

    private val importFolderTreeLauncher = activity.registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) {
            onImportUriSelected(treeUri, true, onImportedProjectReady)
        }
    }

    fun launchVoiceDictation() {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Describe your app or changes...")
        }
        try {
            voiceInputLauncher.launch(intent)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(activity, "No speech recognition service found on this device.", Toast.LENGTH_LONG).show()
        }
    }

    fun launchAssetPicker(request: UserAssetRequest, onPicked: (List<Uri>) -> Unit) {
        pendingAssetPickCallback = onPicked
        val mimeTypes = when {
            request.targetDir.contains("raw", ignoreCase = true) -> arrayOf("audio/*", "image/*", "*/*")
            request.targetDir.contains("drawable", ignoreCase = true) -> arrayOf("image/*", "audio/*")
            else -> arrayOf("image/*", "audio/*", "*/*")
        }
        try {
            if (request.allowMultiple) {
                pickMultipleAssetsLauncher.launch(mimeTypes)
            } else {
                pickSingleAssetLauncher.launch(mimeTypes)
            }
        } catch (_: Exception) {
            pendingAssetPickCallback = null
            Toast.makeText(activity, "Could not open file/gallery picker.", Toast.LENGTH_LONG).show()
        }
    }

    fun showImportChooserDialog() {
        if (settings.hideImportGuideDialog) {
            showCompactImportPicker()
        } else {
            showDetailedImportGuideDialog()
        }
    }

    private fun showDetailedImportGuideDialog() {
        val density = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()

        val container = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(4))
        }

        val items = listOf(
            "📄 AppCoder Code + Docs Bundle (.txt)" to
                    "Opens a shared .txt bundle from another user, including full source code and APPCODER_DOCS.md.",
            "📁 Local Project Folder (Folder Picker)" to
                    "Copies an existing Android/Gradle project folder from your phone into AppCoder so you can edit or build it.",
            "🐙 Search & Import from GitHub" to
                    "Search public GitHub repositories by keyword or paste a github.com/owner/repo link to download and customize it."
        )

        for ((heading, desc) in items) {
            val titleTv = TextView(activity).apply {
                text = heading
                textSize = 14f
                setTypeface(null, Typeface.BOLD)
                setTextColor(ContextCompat.getColor(activity, R.color.appcoder_on_surface))
                setPadding(0, dp(6), 0, dp(2))
            }
            val descTv = TextView(activity).apply {
                text = desc
                textSize = 12f
                setTextColor(ContextCompat.getColor(activity, R.color.appcoder_on_surface_variant))
                setPadding(0, 0, 0, dp(6))
            }
            container.addView(titleTv)
            container.addView(descTv)
        }

        val dontShowAgainCheckbox = CheckBox(activity).apply {
            text = "Don't show this explanation again"
            textSize = 13f
            setTextColor(ContextCompat.getColor(activity, R.color.appcoder_on_surface))
            setPadding(0, dp(8), 0, dp(4))
        }
        container.addView(dontShowAgainCheckbox)

        val actionLabels = arrayOf(
            "📄 Import .txt Bundle",
            "📁 Import Folder",
            "🐙 Search GitHub"
        )

        MaterialAlertDialogBuilder(activity)
            .setTitle("📥 What You Can Import")
            .setView(container)
            .setItems(actionLabels) { _, which ->
                if (dontShowAgainCheckbox.isChecked) {
                    settings.hideImportGuideDialog = true
                }
                dispatchImportOption(which)
            }
            .setNegativeButton(android.R.string.cancel) { _, _ ->
                if (dontShowAgainCheckbox.isChecked) {
                    settings.hideImportGuideDialog = true
                }
            }
            .show()
    }

    private fun showCompactImportPicker() {
        val options = arrayOf(
            "📄 Import .txt Bundle",
            "📁 Import Project Folder",
            "🐙 Search & Import from GitHub"
        )
        MaterialAlertDialogBuilder(activity)
            .setTitle("📥 Import Project")
            .setItems(options) { _, which ->
                dispatchImportOption(which)
            }
            .setNeutralButton("Show Guide") { _, _ ->
                settings.hideImportGuideDialog = false
                showDetailedImportGuideDialog()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun dispatchImportOption(which: Int) {
        when (which) {
            0 -> runCatching {
                importTxtBundleLauncher.launch(arrayOf("text/plain", "*/*"))
            }.onFailure {
                Toast.makeText(activity, "Could not open .txt file picker.", Toast.LENGTH_LONG).show()
            }
            1 -> runCatching {
                importFolderTreeLauncher.launch(null)
            }.onFailure {
                Toast.makeText(activity, "Could not open folder picker.", Toast.LENGTH_LONG).show()
            }
            2 -> {
                GitHubSearchDialog.show(
                    context = activity,
                    scope = activity.lifecycleScope,
                    onRepoSelected = { repo ->
                        onGitHubRepoSelected(repo, onImportedProjectReady)
                    }
                )
            }
        }
    }
}