package pt.cpcompanion.wear

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters

class WearRefreshWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        (applicationContext as WearApplication).repository.refreshAfterTimeout()
        return Result.success()
    }
}
