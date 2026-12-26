package com.swordfish.lemuroid.app.utils.android

import android.app.Notification
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import timber.log.Timber

fun createSyncForegroundInfo(
    notificationId: Int,
    notification: Notification,
): ForegroundInfo {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        ForegroundInfo(notificationId, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
    } else {
        ForegroundInfo(notificationId, notification)
    }
}

/**
 * Runs [block] as a foreground worker for the whole duration. Android 7 stops a JobService after about
 * 10 minutes even while the app is on screen, so the scan cannot wait until the app goes to the background
 * before calling setForeground. The notification stays up while the work runs; the app can still show its
 * own progress.
 */
suspend fun <T> CoroutineWorker.withNotificationInBackground(
    foregroundInfo: () -> ForegroundInfo,
    block: suspend () -> T,
): T {
    // Android 12+ may refuse a foreground start from the background: the work still goes on without it.
    runCatching { setForeground(foregroundInfo()) }
        .onFailure { Timber.w(it, "Unable to start the work as a foreground service") }
    return block()
}
