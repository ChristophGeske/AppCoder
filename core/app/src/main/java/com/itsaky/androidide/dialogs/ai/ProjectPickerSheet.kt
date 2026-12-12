package com.itsaky.androidide.dialogs.ai

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.itsaky.androidide.R
import java.io.File

object ProjectPickerSheet {

    fun show(
        context: Context,
        projectsBaseDir: File?,
        settings: AppCoderSettingsStore,
        activeAppName: String,
        onProjectSelected: (String) -> Unit,
        onNewAppRequested: () -> Unit,
        onImportRequested: () -> Unit = {},
        onShareProjectBundle: (String) -> Unit = {}
    ) {
        val dialog = BottomSheetDialog(context)
        val density = context.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()

        var currentSort = settings.projectSortOrder
        var currentQuery = ""

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(ContextCompat.getColor(context, R.color.appcoder_surface_container))
            setPadding(dp(20), dp(16), dp(20), dp(24))
        }

        // Header Row
        val headerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(10))
        }

        val titleView = TextView(context).apply {
            text = "All Projects"
            textSize = 18f
            setTypeface(null, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(context, R.color.appcoder_on_surface))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        headerRow.addView(titleView)

        val newAppBtn = MaterialButton(
            context,
            null,
            com.google.android.material.R.attr.borderlessButtonStyle
        ).apply {
            text = "+ New App"
            isAllCaps = false
            setTextColor(ContextCompat.getColor(context, R.color.appcoder_primary))
            setOnClickListener {
                dialog.dismiss()
                onNewAppRequested()
            }
        }
        headerRow.addView(newAppBtn)

        val importBtn = MaterialButton(
            context,
            null,
            com.google.android.material.R.attr.borderlessButtonStyle
        ).apply {
            text = "📥 Import"
            isAllCaps = false
            setTextColor(ContextCompat.getColor(context, R.color.appcoder_primary))
            setOnClickListener {
                dialog.dismiss()
                onImportRequested()
            }
        }
        headerRow.addView(importBtn)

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

        // Search Input
        val searchInput = EditText(context).apply {
            hint = "Search projects by name..."
            setHintTextColor(ContextCompat.getColor(context, R.color.appcoder_on_surface_variant))
            setTextColor(ContextCompat.getColor(context, R.color.appcoder_on_surface))
            setBackgroundColor(ContextCompat.getColor(context, R.color.appcoder_surface_container_high))
            setPadding(dp(14), dp(12), dp(14), dp(12))
            isSingleLine = true
            textSize = 14f
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }
        root.addView(searchInput)

        // Sort Row
        val sortRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
        }

        val sortLabel = TextView(context).apply {
            text = "Sort:"
            textSize = 12f
            setTextColor(ContextCompat.getColor(context, R.color.appcoder_on_surface_variant))
            setPadding(0, 0, dp(8), 0)
        }
        sortRow.addView(sortLabel)

        val sortButtons = linkedMapOf<ProjectSortOrder, MaterialButton>()
        val listContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }

        fun updateSortButtonStyles() {
            for ((order, btn) in sortButtons) {
                val active = order == currentSort
                if (active) {
                    btn.backgroundTintList = ColorStateList.valueOf(
                        ContextCompat.getColor(context, R.color.appcoder_primary_container)
                    )
                    btn.setTextColor(ContextCompat.getColor(context, R.color.appcoder_on_primary_container))
                } else {
                    btn.backgroundTintList = ColorStateList.valueOf(
                        ContextCompat.getColor(context, R.color.appcoder_secondary)
                    )
                    btn.setTextColor(ContextCompat.getColor(context, R.color.appcoder_on_surface_variant))
                }
            }
        }

        fun renderProjects() {
            listContainer.removeAllViews()
            val items = ProjectCatalog.listProjects(
                projectsBaseDir = projectsBaseDir,
                hasTempFailed = { settings.hasTempFailedVersion(it) },
                query = currentQuery,
                sortOrder = currentSort
            )

            titleView.text = "All Projects (${items.size})"

            if (items.isEmpty()) {
                val emptyText = TextView(context).apply {
                    text = if (currentQuery.isBlank()) {
                        "No projects yet. Tap '+ New App' to start building."
                    } else {
                        "No projects match \"$currentQuery\"."
                    }
                    textSize = 14f
                    setTextColor(ContextCompat.getColor(context, R.color.appcoder_on_surface_variant))
                    setPadding(dp(8), dp(24), dp(8), dp(24))
                    gravity = Gravity.CENTER
                }
                listContainer.addView(emptyText)
                return
            }

            val now = System.currentTimeMillis()
            for (item in items) {
                val isSelected = item.name.equals(activeAppName, ignoreCase = true)

                val card = MaterialCardView(context).apply {
                    radius = dp(12).toFloat()
                    cardElevation = 0f
                    strokeWidth = dp(1)
                    strokeColor = ContextCompat.getColor(
                        context,
                        if (isSelected) R.color.appcoder_primary else R.color.appcoder_outline_variant
                    )
                    setCardBackgroundColor(
                        ContextCompat.getColor(
                            context,
                            if (isSelected) R.color.appcoder_primary_container else R.color.appcoder_surface
                        )
                    )
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dp(8) }
                    isClickable = true
                    isFocusable = true
                    setOnClickListener {
                        dialog.dismiss()
                        onProjectSelected(item.name)
                    }
                }

                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(14), dp(12), dp(14), dp(12))
                }

                val topLine = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }

                val nameTv = TextView(context).apply {
                    text = if (isSelected) "✓  ${item.name}" else item.name
                    textSize = 15f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(
                        ContextCompat.getColor(
                            context,
                            if (isSelected) R.color.appcoder_on_primary_container else R.color.appcoder_on_surface
                        )
                    )
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                }
                topLine.addView(nameTv)

                val badgeText = when {
                    item.hasTempFailed -> "⚠️ Failed"
                    item.latestVersion != null -> item.latestVersion
                    else -> "Draft"
                }
                val badgeColor = when {
                    item.hasTempFailed -> R.color.appcoder_error
                    item.latestVersion != null -> R.color.appcoder_success
                    else -> R.color.appcoder_on_surface_variant
                }
                val badgeTv = TextView(context).apply {
                    text = badgeText
                    textSize = 12f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(ContextCompat.getColor(context, badgeColor))
                    setPadding(dp(8), 0, 0, 0)
                }
                topLine.addView(badgeTv)
                row.addView(topLine)

                val versionInfo = when (item.versionCount) {
                    0 -> "No verified builds"
                    1 -> "1 version"
                    else -> "${item.versionCount} versions"
                }
                val modText = ProjectCatalog.formatTimestamp(item.lastModifiedMs, now)
                val createdText = ProjectCatalog.formatTimestamp(item.createdAtMs, now)
                val metaTv = TextView(context).apply {
                    text = "$versionInfo • Modified $modText • Created $createdText"
                    textSize = 12f
                    setTextColor(ContextCompat.getColor(context, R.color.appcoder_on_surface_variant))
                    setPadding(0, dp(4), 0, 0)
                }
                row.addView(metaTv)

                val shareTxtBtn = MaterialButton(
                    context,
                    null,
                    com.google.android.material.R.attr.borderlessButtonStyle
                ).apply {
                    text = "📄 Share Code + Docs (.txt)"
                    isAllCaps = false
                    textSize = 12f
                    minHeight = dp(34)
                    minimumHeight = dp(34)
                    insetTop = 0
                    insetBottom = 0
                    setPadding(0, dp(4), dp(8), 0)
                    setTextColor(ContextCompat.getColor(context, R.color.appcoder_primary))
                    setOnClickListener {
                        dialog.dismiss()
                        onShareProjectBundle(item.name)
                    }
                }
                row.addView(shareTxtBtn)

                card.addView(row)
                listContainer.addView(card)
            }
        }

        for (order in ProjectSortOrder.entries) {
            val btn = MaterialButton(
                context,
                null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle
            ).apply {
                text = order.label
                isAllCaps = false
                textSize = 12f
                minHeight = dp(36)
                minimumHeight = dp(36)
                minWidth = 0
                minimumWidth = 0
                insetTop = 0
                insetBottom = 0
                cornerRadius = dp(10)
                setPadding(dp(12), dp(4), dp(12), dp(4))
                layoutParams = LinearLayout.LayoutParams(
                    0,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    1f
                ).apply { marginEnd = dp(6) }
                setOnClickListener {
                    currentSort = order
                    settings.projectSortOrder = order
                    updateSortButtonStyles()
                    renderProjects()
                }
            }
            sortButtons[order] = btn
            sortRow.addView(btn)
        }
        root.addView(sortRow)

        val listScroll = ScrollView(context).apply {
            isFillViewport = true
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
            addView(listContainer)
        }
        root.addView(listScroll)

        searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                currentQuery = s?.toString().orEmpty()
                renderProjects()
            }
        })

        updateSortButtonStyles()
        renderProjects()

        root.layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )
        dialog.setContentView(root)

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