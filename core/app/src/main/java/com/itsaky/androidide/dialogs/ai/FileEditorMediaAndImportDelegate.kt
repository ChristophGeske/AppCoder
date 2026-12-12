package com.itsaky.androidide.dialogs.ai

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.speech.RecognizerIntent
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.itsaky.androidide.appcoder.bundle.ImportedBundleResult

class FileEditorMediaAndImportDelegate(
    private val activity: AppCompatActivity,
    private val onVoiceRecognized: (String) -> Unit,
    private val onImportUriSelected: (uri: Uri, isFolderTree: Boolean, onDone: (ImportedBundleResult) -> Unit) -> Unit,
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
        val options = arrayOf(
            "📄 Import App Bundle (.txt file)\nUnpacks source code + APPCODER_DOCS.md shared from another phone",
            "📁 Import Project Folder (Folder Picker)\nCopies an existing Android project folder into AppCoder"
        )
        MaterialAlertDialogBuilder(activity)
            .setTitle("📥 Import App into AppCoder")
            .setItems(options) { _, which ->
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
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }
}