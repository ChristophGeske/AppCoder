package com.itsaky.androidide.fragments.onboarding

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.view.View
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.ActivityCompat
import androidx.recyclerview.widget.RecyclerView
import com.github.appintro.SlidePolicy
import com.itsaky.androidide.R
import com.itsaky.androidide.activities.OnboardingActivity
import com.itsaky.androidide.adapters.onboarding.OnboardingPermissionsAdapter
import com.itsaky.androidide.buildinfo.BuildInfo
import com.itsaky.androidide.dialogs.ai.AppCoderSettingsStore
import com.itsaky.androidide.dialogs.ai.StartupPermissionStep
import com.itsaky.androidide.models.OnboardingPermissionItem
import com.itsaky.androidide.utils.flashError
import com.itsaky.androidide.utils.isAtLeastR

class PermissionsFragment : OnboardingMultiActionFragment(), SlidePolicy {

  var adapter: OnboardingPermissionsAdapter? = null

  private var lastNotificationPromptLaunchMs: Long = 0L

  private val storagePermissionRequestLauncher = registerForActivityResult(
    ActivityResultContracts.RequestMultiplePermissions()
  ) {
    onPermissionsUpdated()
  }

  private val settingsTogglePermissionRequestLauncher = registerForActivityResult(
    ActivityResultContracts.StartActivityForResult()
  ) {
    onPermissionsUpdated()
  }

  private val notificationPermissionRequestLauncher = registerForActivityResult(
    ActivityResultContracts.RequestPermission()
  ) { isGranted ->
    val elapsedMs = System.currentTimeMillis() - lastNotificationPromptLaunchMs
    context?.let { ctx ->
      AppCoderSettingsStore(ctx).markPermissionPrompted(StartupPermissionStep.NOTIFICATIONS.id)
      // If Android silently suppressed the runtime dialog (previously denied), open Notification Settings directly
      if (!isGranted && elapsedMs < SUPPRESSED_DIALOG_THRESHOLD_MS) {
        openAppNotificationSettings()
      }
    }
    onPermissionsUpdated()
  }

  private val permissions by lazy {
    getDisplayPermissions(requireContext())
  }

  companion object {
    private const val BOTTOM_BAR_CLEARANCE_DP = 136
    private const val LIST_BOTTOM_PADDING_DP = 24
    private const val SUPPRESSED_DIALOG_THRESHOLD_MS = 350L

    @JvmStatic
    fun newInstance(context: Context): PermissionsFragment {
      return PermissionsFragment().apply {
        arguments = Bundle().apply {
          putCharSequence(
            KEY_ONBOARDING_TITLE,
            context.getString(R.string.onboarding_title_permissions)
          )
          putCharSequence(
            KEY_ONBOARDING_SUBTITLE,
            "Grant the permissions below to begin. Initial setup & build-cache preparation takes ~10 minutes and continues in the background — if you enable notifications, we'll notify you as soon as AppCoder is ready."
          )
        }
      }
    }

    /** Required permissions that block setup until granted. */
    @JvmStatic
    fun getRequiredPermissions(context: Context): List<OnboardingPermissionItem> {
      val list = mutableListOf<OnboardingPermissionItem>()

      list.add(
        OnboardingPermissionItem(
          Manifest.permission_group.STORAGE,
          R.string.permission_title_storage,
          R.string.permission_desc_storage,
          isStoragePermissionGranted(context)
        )
      )

      list.add(
        OnboardingPermissionItem(
          Manifest.permission.REQUEST_INSTALL_PACKAGES,
          R.string.permission_title_install_packages,
          R.string.permission_desc_install_packages,
          canRequestPackageInstalls(context)
        )
      )

      return list
    }

    /** Full 3-item checklist shown on screen (2 required + 1 optional notifications item on Android 13+). */
    @JvmStatic
    fun getDisplayPermissions(context: Context): List<OnboardingPermissionItem> {
      val list = getRequiredPermissions(context).toMutableList()
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        list.add(
          OnboardingPermissionItem(
            Manifest.permission.POST_NOTIFICATIONS,
            R.string.permission_title_notifications,
            R.string.permission_desc_notifications,
            isNotificationPermissionGranted(context)
          )
        )
      }
      return list
    }

    @JvmStatic
    fun areAllPermissionsGranted(context: Context): Boolean =
      getRequiredPermissions(context).all { it.isGranted }

    @JvmStatic
    fun isStoragePermissionGranted(context: Context): Boolean {
      if (isAtLeastR()) {
        return Environment.isExternalStorageManager()
      }

      return checkSelfPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE) &&
              checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE)
    }

    @JvmStatic
    fun canRequestPackageInstalls(context: Context): Boolean {
      return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        context.packageManager.canRequestPackageInstalls()
      } else true
    }

    @JvmStatic
    fun isNotificationPermissionGranted(context: Context): Boolean {
      return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
      } else true
    }

    @JvmStatic
    fun isPermissionGranted(context: Context, permission: String): Boolean {
      return when (permission) {
        Manifest.permission_group.STORAGE -> isStoragePermissionGranted(context)
        Manifest.permission.REQUEST_INSTALL_PACKAGES -> canRequestPackageInstalls(context)
        Manifest.permission.POST_NOTIFICATIONS -> isNotificationPermissionGranted(context)
        else -> checkSelfPermission(context, permission)
      }
    }

    @JvmStatic
    fun checkSelfPermission(context: Context, permission: String): Boolean {
      return ActivityCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
    }
  }

  override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
    super.onViewCreated(view, savedInstanceState)
    val density = resources.displayMetrics.density
    val baseClearancePx = (BOTTOM_BAR_CLEARANCE_DP * density).toInt()
    val listBottomPadPx = (LIST_BOTTOM_PADDING_DP * density).toInt()

    // Push the checklist well above AppIntro2's bottom bar + system navigation bar
    androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(view) { v, insets ->
      val navBarBottom = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars()).bottom
      v.setPadding(
        v.paddingLeft,
        v.paddingTop,
        v.paddingRight,
        maxOf(v.paddingBottom, baseClearancePx + navBarBottom)
      )
      insets
    }
    view.setPadding(
      view.paddingLeft,
      view.paddingTop,
      view.paddingRight,
      maxOf(view.paddingBottom, baseClearancePx)
    )

    recyclerView?.apply {
      clipToPadding = false
      if (paddingBottom < listBottomPadPx) {
        setPadding(paddingLeft, paddingTop, paddingRight, listBottomPadPx)
      }
    }
  }

  override fun createAdapter(): RecyclerView.Adapter<*> {
    return OnboardingPermissionsAdapter(
      permissions,
      this::requestPermission
    ).also { this.adapter = it }
  }

  override fun onResume() {
    super.onResume()
    refreshPermissionsUi()
  }

  fun refreshPermissionsUi() {
    val ctx = context ?: return
    if (!isAdded) return
    permissions.forEach { it.isGranted = isPermissionGranted(ctx, it.permission) }
    recyclerView?.adapter = createAdapter()
  }

  private fun onPermissionsUpdated() {
    refreshPermissionsUi()
    (activity as? OnboardingActivity)?.onPermissionsChecklistUpdated()
  }

  private fun requestPermission(permission: String) {
    when (permission) {
      Manifest.permission_group.STORAGE -> requestStoragePermission()
      Manifest.permission.REQUEST_INSTALL_PACKAGES -> requestSettingsTogglePermission(
        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES
      )
      Manifest.permission.POST_NOTIFICATIONS -> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
          lastNotificationPromptLaunchMs = System.currentTimeMillis()
          notificationPermissionRequestLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
      }
    }
  }

  private fun requestStoragePermission() {
    if (isAtLeastR()) {
      requestSettingsTogglePermission(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION)
      return
    }

    storagePermissionRequestLauncher.launch(
      arrayOf(
        Manifest.permission.READ_EXTERNAL_STORAGE,
        Manifest.permission.WRITE_EXTERNAL_STORAGE
      )
    )
  }

  private fun requestSettingsTogglePermission(action: String) {
    val pkgName = context?.packageName ?: BuildInfo.PACKAGE_NAME
    val pkgUri = Uri.fromParts("package", pkgName, null)
    val primary = Intent(action).apply { data = pkgUri }
    val launched = runCatching {
      settingsTogglePermissionRequestLauncher.launch(primary)
      true
    }.getOrDefault(false)

    if (!launched) {
      val fallback = if (action == Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION && isAtLeastR()) {
        Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
      } else {
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkgUri)
      }
      runCatching { settingsTogglePermissionRequestLauncher.launch(fallback) }
    }
  }

  private fun openAppNotificationSettings() {
    val pkgName = context?.packageName ?: BuildInfo.PACKAGE_NAME
    val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
      putExtra(Settings.EXTRA_APP_PACKAGE, pkgName)
    }
    val launched = runCatching {
      settingsTogglePermissionRequestLauncher.launch(intent)
      true
    }.getOrDefault(false)

    if (!launched) {
      val fallback = Intent(
        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
        Uri.fromParts("package", pkgName, null)
      )
      runCatching { settingsTogglePermissionRequestLauncher.launch(fallback) }
    }
  }

  override val isPolicyRespected: Boolean
    get() = true

  override fun onUserIllegallyRequestedNextPage() {
    // No-op: warning is shown only when the user explicitly taps the Done checkmark.
  }
}