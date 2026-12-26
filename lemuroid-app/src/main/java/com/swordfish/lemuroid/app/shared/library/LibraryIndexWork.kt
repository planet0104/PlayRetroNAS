package com.swordfish.lemuroid.app.shared.library

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ListenableWorker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.swordfish.lemuroid.app.mobile.shared.NotificationsManager
import com.swordfish.lemuroid.app.utils.android.createSyncForegroundInfo
import com.swordfish.lemuroid.app.utils.android.withNotificationInBackground
import com.swordfish.lemuroid.lib.injection.AndroidWorkerInjection
import com.swordfish.lemuroid.lib.injection.WorkerKey
import com.swordfish.lemuroid.lib.library.LemuroidLibrary
import dagger.Binds
import dagger.android.AndroidInjector
import dagger.multibindings.IntoMap
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import timber.log.Timber

class LibraryIndexWork(context: Context, workerParams: WorkerParameters) :
    CoroutineWorker(context, workerParams) {
    @Inject
    lateinit var lemuroidLibrary: LemuroidLibrary

    override suspend fun doWork(): Result {
        AndroidWorkerInjection.inject(this)

        val notificationsManager = NotificationsManager(applicationContext)

        val foregroundInfo = {
            createSyncForegroundInfo(
                NotificationsManager.LIBRARY_INDEXING_NOTIFICATION_ID,
                notificationsManager.libraryIndexingNotification(),
            )
        }

        withNotificationInBackground(foregroundInfo) {
            val result =
                withContext(Dispatchers.IO) {
                    kotlin.runCatching {
                        lemuroidLibrary.indexLibrary { setProgress(filesProgress(it)) }
                    }
                }

            result.exceptionOrNull()?.let {
                Timber.e("Library indexing work terminated with an exception:", it)
            }
        }

        return Result.success()
    }

    companion object {
        private const val KEY_STAGE = "stage"
        private const val KEY_PROCESSED = "processed"
        private const val KEY_TOTAL = "total"

        private fun filesProgress(progress: LemuroidLibrary.IndexProgress): Data {
            return workDataOf(
                KEY_STAGE to LibraryLoadingProgress.Stage.FILES.name,
                KEY_PROCESSED to progress.processed,
                KEY_TOTAL to (progress.total ?: -1),
            )
        }

        /** Progress sent by a running indexing; before its first update the files are still being listed. */
        fun progressFromWorkData(data: Data): LibraryLoadingProgress {
            val stage =
                data.getString(KEY_STAGE)
                    ?.let { runCatching { LibraryLoadingProgress.Stage.valueOf(it) }.getOrNull() }
                    ?: LibraryLoadingProgress.Stage.FILES
            val total = data.getInt(KEY_TOTAL, -1)
            return LibraryLoadingProgress(stage, data.getInt(KEY_PROCESSED, 0), total.takeIf { it >= 0 })
        }
    }

    @dagger.Module(subcomponents = [Subcomponent::class])
    abstract class Module {
        @Binds
        @IntoMap
        @WorkerKey(LibraryIndexWork::class)
        abstract fun bindMyWorkerFactory(builder: Subcomponent.Builder): AndroidInjector.Factory<out ListenableWorker>
    }

    @dagger.Subcomponent
    interface Subcomponent : AndroidInjector<LibraryIndexWork> {
        @dagger.Subcomponent.Builder
        abstract class Builder : AndroidInjector.Builder<LibraryIndexWork>()
    }
}
