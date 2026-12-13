package com.itsaky.androidide.terminal

import android.content.Intent
import android.util.Log
import com.itsaky.androidide.activities.TerminalActivity
import com.termux.app.terminal.TermuxTerminalSessionActivityClient
import com.termux.terminal.TerminalSession
import com.termux.terminal.TerminalSessionClient

class IdeTerminalSessionClient(
  activity: TerminalActivity
) : TermuxTerminalSessionActivityClient(activity) {

  override fun onSessionFinished(finishedSession: TerminalSession) {
    val termuxSession = mActivity?.termuxService?.getTermuxSessionForTerminalSession(
      finishedSession
    )
    val isOnboardingIdesetup =
      (termuxSession is IdesetupSession) ||
              (mActivity?.intent?.getBooleanExtra(TerminalActivity.EXTRA_ONBOARDING_RUN_IDESETUP, false) == true)

    if (isOnboardingIdesetup && mActivity != null) {
      Log.i("IdeTerminalSessionClient", "Onboarding idesetup finished (exit=${finishedSession.exitStatus}). Notifying SetupForegroundService.")
      mActivity.setResult(finishedSession.exitStatus)

      val broadcast = Intent("com.itsaky.androidide.action.SETUP_BG_IDESETUP_DONE").apply {
        setPackage(mActivity.packageName)
        putExtra("extra_exit_status", finishedSession.exitStatus)
      }
      mActivity.applicationContext.sendBroadcast(broadcast)

      super.onSessionFinished(finishedSession)
      if (!mActivity.isFinishing) {
        mActivity.finish()
      }
      return
    }

    super.onSessionFinished(finishedSession)
  }
}