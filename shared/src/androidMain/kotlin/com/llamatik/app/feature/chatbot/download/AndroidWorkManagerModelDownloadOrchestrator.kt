package com.llamatik.app.feature.chatbot.download

import android.content.Context
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.llamatik.app.feature.chatbot.model.LlamaModel
import com.llamatik.app.feature.chatbot.model.allFiles
import com.llamatik.app.feature.chatbot.model.isSplit
import com.llamatik.app.localization.getCurrentLocalization
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class AndroidWorkManagerModelDownloadOrchestrator(
    private val context: Context
) : ModelDownloadOrchestrator {

    override fun download(model: LlamaModel): Flow<DownloadEvent> {
        val modelId = safeId(model)

        val req = OneTimeWorkRequestBuilder<ModelDownloadWorker>()
            .addTag(tagFor(modelId))
            .setInputData(
                if (model.isSplit) {
                    // All the files, in order, with their sizes: the worker keeps them together in a folder.
                    workDataOf(
                        ModelDownloadWorker.KEY_MODEL_ID to modelId,
                        ModelDownloadWorker.KEY_URL to model.url,
                        ModelDownloadWorker.KEY_URLS to model.allFiles.map { it.url }.toTypedArray(),
                        ModelDownloadWorker.KEY_SIZES to model.allFiles.map { it.sizeMb * 1_000_000L }.toLongArray(),
                    )
                } else {
                    workDataOf(
                        ModelDownloadWorker.KEY_MODEL_ID to modelId,
                        ModelDownloadWorker.KEY_URL to model.url
                    )
                }
            )
            .build()

        WorkManager.getInstance(context).enqueueUniqueWork(
            uniqueNameFor(modelId),
            ExistingWorkPolicy.KEEP,
            req
        )

        return WorkManager.getInstance(context)
            .getWorkInfosForUniqueWorkFlow(uniqueNameFor(modelId))
            .map { infos ->
                val info = infos.firstOrNull() ?: return@map DownloadEvent.Progress(0)
                val p = info.progress.getInt(ModelDownloadWorker.KEY_PROGRESS, 0)

                when (info.state) {
                    WorkInfo.State.SUCCEEDED -> {
                        val path = info.outputData.getString(ModelDownloadWorker.KEY_PATH)
                        if (path.isNullOrBlank()) DownloadEvent.Failed(getCurrentLocalization().downloadMissingOutputPath)
                        else DownloadEvent.Completed(path)
                    }
                    WorkInfo.State.FAILED, WorkInfo.State.CANCELLED -> {
                        DownloadEvent.Failed(getCurrentLocalization().downloadFailedGeneric)
                    }
                    else -> DownloadEvent.Progress(p)
                }
            }
    }

    override fun cancel(model: LlamaModel) {
        val modelId = safeId(model)
        WorkManager.getInstance(context)
            .cancelUniqueWork(uniqueNameFor(modelId))
    }

    private fun uniqueNameFor(modelId: String) = "download_work_$modelId"
    private fun tagFor(modelId: String) = "download_$modelId"

    private fun safeId(model: LlamaModel): String =
        model.name.replace(Regex("[^A-Za-z0-9_\\-]"), "_")
}
