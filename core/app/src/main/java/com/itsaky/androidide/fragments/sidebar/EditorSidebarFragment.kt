/*
 *  This file is part of AndroidIDE.
 *
 *  AndroidIDE is free software: you can redistribute it and/or modify
 *  it under the terms of the GNU General Public License as published by
 *  the Free Software Foundation, either version 3 of the License, or
 *  (at your option) any later version.
 *
 *  AndroidIDE is distributed in the hope that it will be useful,
 *  but WITHOUT ANY WARRANTY; without even the implied warranty of
 *  MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 *  GNU General Public License for more details.
 *
 *  You should have received a copy of the GNU General Public License
 *   along with AndroidIDE.  If not, see <https://www.gnu.org/licenses/>.
 */

package com.itsaky.androidide.fragments.sidebar

import android.os.Bundle
import android.util.Log
import android.view.View
import android.view.ViewGroup.MarginLayoutParams
import androidx.core.graphics.Insets
import androidx.core.view.marginBottom
import androidx.core.view.marginTop
import androidx.core.view.updateLayoutParams
import androidx.core.view.updateMarginsRelative
import androidx.core.view.updatePadding
import com.itsaky.androidide.databinding.FragmentEditorSidebarBinding
import com.itsaky.androidide.fragments.FragmentWithBinding
import com.itsaky.androidide.utils.EditorSidebarActions

/**
 * Fragment for showing the default items in the editor activity's sidebar.
 *
 * @author Akash Yadav
 */
class EditorSidebarFragment : FragmentWithBinding<FragmentEditorSidebarBinding>(
  FragmentEditorSidebarBinding::inflate
) {

  internal fun onApplyWindowInsets(insets: Insets) {
    _binding?.apply {
      title.updateLayoutParams<MarginLayoutParams> {
        updateMarginsRelative(
          top = title.marginTop + insets.top,
        )
      }
      fragmentContainer.updateLayoutParams<MarginLayoutParams> {
        updateMarginsRelative(
          bottom = fragmentContainer.marginBottom + insets.bottom,
        )
      }
      navigation.updatePadding(
        top = navigation.paddingTop + insets.top,
        bottom = navigation.paddingBottom + insets.bottom,
        left = navigation.paddingLeft + insets.left,
      )
    }
  }

  override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
    super.onViewCreated(view, savedInstanceState)
    EditorSidebarActions.setup(this)

    val activity = requireActivity() as? com.itsaky.androidide.activities.editor.EditorHandlerActivity
    if (activity != null) {
      try {
        // Find the NavigationRailView or NavigationView inside the sidebar layout
        val navView = view.findViewById<View>(com.itsaky.androidide.R.id.navigation)
          ?: view.findViewById<com.google.android.material.navigationrail.NavigationRailView>(com.itsaky.androidide.R.id.navigation)

        if (navView is com.google.android.material.navigationrail.NavigationRailView) {
          navView.setOnItemSelectedListener { item ->
            // If the item title or ID relates to AI, open FileEditorActivity instead of navigating
            if (item.title?.toString()?.contains("AI", ignoreCase = true) == true ||
              item.title?.toString()?.contains("Generator", ignoreCase = true) == true) {

              val projectManager = com.itsaky.androidide.projects.internal.ProjectManagerImpl.getInstance()
              val currentProjectFile = try {
                projectManager.projectDir.takeIf { it.exists() }
              } catch (_: Throwable) {
                null
              }
              val baseAppName = currentProjectFile?.name?.substringBeforeLast("_v") ?: ""
              val projectsBaseDirPath = currentProjectFile?.parentFile?.absolutePath
                ?: com.itsaky.androidide.utils.Environment.PROJECTS_DIR.absolutePath

              val intent = com.itsaky.androidide.dialogs.FileEditorActivity.newIntent(activity, projectsBaseDirPath).apply {
                if (baseAppName.isNotBlank()) {
                  putExtra(com.itsaky.androidide.dialogs.FileEditorActivity.EXTRA_PREFILL_APP_NAME, baseAppName)
                }
              }
              activity.startActivity(intent)
              return@setOnItemSelectedListener true
            }
            false
          }
        }
      } catch (t: Throwable) {
        Log.e("EditorSidebarFragment", "Failed to hook AI menu listener", t)
      }
    }
  }

  /**
   * Get the (nullable) binding object for this fragment.
   */
  internal fun getBinding() = _binding
}