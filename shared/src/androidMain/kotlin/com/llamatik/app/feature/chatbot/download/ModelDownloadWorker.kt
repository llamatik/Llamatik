package com.llamatik.app.feature.chatbot.download

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.llamatik.app.localization.getCurrentLocalization
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.TimeUnit

class ModelDownloadWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {
    private val localization = getCurrentLocalization()

    private val client: OkHttpClient = OkHttpClient.Builder()
        .retryOnConnectionFailure(true)
        .callTimeout(0, TimeUnit.MILLISECONDS) // no overall timeout for big files
        .build()

    override suspend fun doWork(): Result {
        val url = inputData.getString(KEY_URL) ?: return Result.failure()
        val modelId = inputData.getString(KEY_MODEL_ID) ?: return Result.failure()

        ensureChannel(applicationContext)
        setForeground(createForegroundInfo())

        val modelsDir = File(applicationContext.filesDir, "models").apply { mkdirs() }
        val urls = inputData.getStringArray(KEY_URLS)
        if (urls != null && urls.size > 1) {
            return downloadSplit(modelId, modelsDir, urls, inputData.getLongArray(KEY_SIZES) ?: LongArray(0))
        }
        val partFile = File(modelsDir, "$modelId.gguf.part")
        val finalFile = File(modelsDir, "$modelId.gguf")

        return try {
            setForeground(foreground(modelId, 0))

            downloadResumable(url, partFile) { written, total ->
                val pct = if (total > 0) ((written * 100) / total).toInt().coerceIn(0, 100) else 0
                setForeground(foreground(modelId, pct))
                setProgress(workDataOf(KEY_PROGRESS to pct))
            }

            if (finalFile.exists()) finalFile.delete()
            val renamed = partFile.renameTo(finalFile)
            if (!renamed) {
                // Fallback: copy then delete (handles cross-filesystem on some devices)
                partFile.copyTo(finalFile, overwrite = true)
                partFile.delete()
            }
            if (!finalFile.exists()) return Result.failure()

            Result.success(workDataOf(KEY_PATH to finalFile.absolutePath))
        } catch (t: Throwable) {
            if (t is OutOfMemoryError) Result.failure() else Result.retry()
        }
    }

    /**
     * A model made of several files: each goes into a folder of its own under its original name, because
     * the engine finds the other shards next to the first by name. A shard that is already complete (from an
     * earlier attempt) is not fetched again. Returns the path of the first shard.
     */
    private suspend fun downloadSplit(modelId: String, modelsDir: File, urls: Array<String>, sizes: LongArray): Result {
        val folder = File(modelsDir, modelId).apply { mkdirs() }
        val totalEstimate = sizes.sum().coerceAtLeast(1L)
        var finishedBytes = 0L
        return try {
            setForeground(foreground(modelId, 0))
            urls.forEach { url ->
                val name = url.substringBefore('?').substringBefore('#').substringAfterLast('/')
                val finalFile = File(folder, name)
                val partFile = File(folder, "$name.part")
                if (!(finalFile.exists() && finalFile.length() > 0)) {
                    downloadResumable(url, partFile) { written, _ ->
                        val pct = (((finishedBytes + written) * 100) / totalEstimate).toInt().coerceIn(0, 99)
                        setForeground(foreground(modelId, pct))
                        setProgress(workDataOf(KEY_PROGRESS to pct))
                    }
                    if (!partFile.renameTo(finalFile)) {
                        partFile.copyTo(finalFile, overwrite = true)
                        partFile.delete()
                    }
                }
                if (!finalFile.exists()) return Result.failure()
                finishedBytes += finalFile.length()
            }
            val first = File(folder, urls.first().substringBefore('?').substringBefore('#').substringAfterLast('/'))
            Result.success(workDataOf(KEY_PATH to first.absolutePath))
        } catch (t: Throwable) {
            if (t is OutOfMemoryError) Result.failure() else Result.retry()
        }
    }

    private suspend fun downloadResumable(
        url: String,
        partFile: File,
        onProgress: suspend (written: Long, total: Long) -> Unit
    ): String = withContext(Dispatchers.IO) {

        val already = if (partFile.exists()) partFile.length() else 0L

        val request = Request.Builder()
            .url(url)
            // Prevent transparent gzip which can lead to buffering / weird memory patterns
            .header("Accept-Encoding", "identity")
            .apply {
                if (already > 0) header("Range", "bytes=$already-")
            }
            .build()

        client.newCall(request).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code}")

            // If we asked for Range but server ignored it (200 instead of 206), restart clean
            if (already > 0 && resp.code == 200) {
                partFile.delete()
                return@withContext downloadResumable(url, partFile, onProgress)
            }

            val body = resp.body
            val contentLength = body.contentLength() // remaining bytes
            val total = if (contentLength > 0) already + contentLength else -1L

            RandomAccessFile(partFile, "rw").use { raf ->
                raf.seek(already)

                val buffer = ByteArray(256 * 1024) // 256KB reusable buffer
                var written = already
                var lastPct = -1

                body.byteStream().use { input ->
                    while (true) {
                        ensureActive()
                        val read = input.read(buffer)
                        if (read <= 0) break

                        raf.write(buffer, 0, read)
                        written += read

                        if (total > 0) {
                            // Reported a whole percent at a time, so the notification is not updated for every buffer.
                            val pct = ((written * 100) / total).toInt().coerceIn(0, 100)
                            if (pct != lastPct) {
                                lastPct = pct
                                onProgress(written, total)
                            }
                        }
                    }
                }
            }
        }

        partFile.absolutePath
    }

    private fun foreground(modelId: String, progress: Int): ForegroundInfo {
        val n = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(localization.downloading)
            .setContentText("$modelId • $progress%")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(100, progress, false)
            .build()

        val id = modelId.hashCode()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(id, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(id, n)
        }
    }

    private fun ensureChannel(context: Context) {
        val mgr = context.getSystemService(NotificationManager::class.java)
        mgr.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Model downloads", NotificationManager.IMPORTANCE_LOW)
        )
    }

    private fun createForegroundInfo(): ForegroundInfo {
        val notification = createNotification()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            ForegroundInfo(
                NOTIFICATION_ID,
                notification
            )
        }
    }

    private fun createNotification(): Notification {
        createNotificationChannel()

        return NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(localization.downloadingMainModels)
            .setContentText(localization.downloading)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setForegroundServiceBehavior(
                NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE
            )
            .build()
    }

    private fun createNotificationChannel() {
        val manager =
            applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        val channel = NotificationChannel(
            CHANNEL_ID,
            localization.downloadingMainModels,
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Downloads AI models for offline use"
            setShowBadge(false)
        }

        manager.createNotificationChannel(channel)
    }

    companion object {
        const val CHANNEL_ID = "model_downloads"
        const val KEY_MODEL_ID = "modelId"
        const val KEY_URL = "url"
        const val KEY_URLS = "urls"
        const val KEY_SIZES = "sizes"
        const val KEY_PROGRESS = "progress"
        const val KEY_PATH = "path"
        private const val NOTIFICATION_ID = 1001
    }
}
