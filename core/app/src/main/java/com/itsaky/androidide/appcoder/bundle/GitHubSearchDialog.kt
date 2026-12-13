package com.itsaky.androidide.appcoder.bundle

import android.content.Context
import android.graphics.Typeface
import android.view.Gravity
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.itsaky.androidide.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

object GitHubSearchDialog {

    fun show(
        context: Context,
        scope: CoroutineScope,
        onRepoSelected: (GitHubRepoInfo) -> Unit
    ) {
        val density = context.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()

        var searchJob: Job? = null

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(14), dp(18), dp(10))
        }

        val subtitle = TextView(context).apply {
            text = "Search public GitHub repositories by keyword (e.g. \"android kotlin calculator\") or paste a github.com/owner/repo URL."
            textSize = 12f
            setTextColor(ContextCompat.getColor(context, R.color.appcoder_on_surface_variant))
            setPadding(0, 0, 0, dp(10))
        }
        root.addView(subtitle)

        val searchRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val queryInput = EditText(context).apply {
            hint = "Keyword or owner/repo..."
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            textSize = 14f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        searchRow.addView(queryInput)

        val searchBtn = MaterialButton(context).apply {
            text = "Search"
            isAllCaps = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(8) }
        }
        searchRow.addView(searchBtn)
        root.addView(searchRow)

        val progress = ProgressBar(context).apply {
            visibility = android.view.View.GONE
            setPadding(0, dp(8), 0, dp(4))
        }
        root.addView(progress)

        val statusTv = TextView(context).apply {
            textSize = 12f
            setTextColor(ContextCompat.getColor(context, R.color.appcoder_on_surface_variant))
            setPadding(0, dp(4), 0, dp(6))
        }
        root.addView(statusTv)

        val resultsContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }

        val scrollView = ScrollView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(300)
            )
            addView(resultsContainer)
        }
        root.addView(scrollView)

        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle("🐙 Search & Import from GitHub")
            .setView(root)
            .setNegativeButton(android.R.string.cancel, null)
            .create()

        fun runSearch() {
            val q = queryInput.text?.toString()?.trim().orEmpty()
            if (q.isBlank()) {
                statusTv.text = "Enter a search term or GitHub repository URL."
                return
            }
            searchJob?.cancel()
            resultsContainer.removeAllViews()
            progress.visibility = android.view.View.VISIBLE
            statusTv.text = "Searching GitHub..."

            searchJob = scope.launch(Dispatchers.IO) {
                try {
                    val repos = GitHubProjectImporter.searchRepositories(q)
                    withContext(Dispatchers.Main) {
                        progress.visibility = android.view.View.GONE
                        if (repos.isEmpty()) {
                            statusTv.text = "No repositories found for \"$q\"."
                            return@withContext
                        }
                        statusTv.text = "Tap a repository to download and import it into AppCoder:"
                        for (repo in repos) {
                            val card = MaterialCardView(context).apply {
                                radius = dp(10).toFloat()
                                cardElevation = 0f
                                strokeWidth = dp(1)
                                strokeColor = ContextCompat.getColor(context, R.color.appcoder_outline_variant)
                                layoutParams = LinearLayout.LayoutParams(
                                    LinearLayout.LayoutParams.MATCH_PARENT,
                                    LinearLayout.LayoutParams.WRAP_CONTENT
                                ).apply { bottomMargin = dp(8) }
                                isClickable = true
                                isFocusable = true
                                setOnClickListener {
                                    dialog.dismiss()
                                    onRepoSelected(repo)
                                }
                            }

                            val itemBox = LinearLayout(context).apply {
                                orientation = LinearLayout.VERTICAL
                                setPadding(dp(12), dp(10), dp(12), dp(10))
                            }

                            val titleLine = TextView(context).apply {
                                val langTag = if (repo.language.isNotBlank()) " • ${repo.language}" else ""
                                text = "${repo.fullName}  (★ ${repo.stars}$langTag)"
                                textSize = 13f
                                setTypeface(null, Typeface.BOLD)
                                setTextColor(ContextCompat.getColor(context, R.color.appcoder_on_surface))
                            }
                            itemBox.addView(titleLine)

                            if (repo.description.isNotBlank()) {
                                val descLine = TextView(context).apply {
                                    text = repo.description
                                    textSize = 12f
                                    maxLines = 2
                                    setTextColor(ContextCompat.getColor(context, R.color.appcoder_on_surface_variant))
                                    setPadding(0, dp(3), 0, 0)
                                }
                                itemBox.addView(descLine)
                            }

                            card.addView(itemBox)
                            resultsContainer.addView(card)
                        }
                    }
                } catch (e: Exception) {
                    withContext(Dispatchers.Main) {
                        progress.visibility = android.view.View.GONE
                        statusTv.text = "Search error: ${e.message}"
                    }
                }
            }
        }

        searchBtn.setOnClickListener { runSearch() }
        queryInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                runSearch()
                true
            } else false
        }

        dialog.setOnDismissListener { searchJob?.cancel() }
        dialog.show()
    }
}