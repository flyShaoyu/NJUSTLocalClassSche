package com.classsche.mobile

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.app.job.JobParameters
import android.app.job.JobService
import android.os.Handler
import android.os.Looper

class HeadlessScoreSyncReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent?) {
    HeadlessScoreSyncScheduler.handleAlarm(context.applicationContext, intent?.action)
  }
}

// A slow SSO chain plus the score and exam queries can outlive a broadcast.
class HeadlessScoreSyncJobService : JobService() {
  private val main = Handler(Looper.getMainLooper())
  private var active: JobParameters? = null

  override fun onStartJob(params: JobParameters): Boolean {
    active = params
    HeadlessScoreSyncManager.runSync(applicationContext, reason = "ALARM") {
      // A disabled or duplicate sync may complete inline, before onStartJob returns.
      main.post {
        if (active === params) {
          active = null
          jobFinished(params, false)
        }
      }
    }
    return true
  }

  override fun onStopJob(params: JobParameters): Boolean {
    active = null
    // The next alarm is already scheduled. Never replay an in-flight login.
    return false
  }
}
