package com.ciftwidget.cizim

import android.content.Context
import androidx.work.Worker
import androidx.work.WorkerParameters

class WidgetSyncWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : Worker(appContext, workerParams) {

    override fun doWork(): Result {
        DrawingWidgetProvider.refreshAllWidgets(applicationContext)
        return Result.success()
    }
}
