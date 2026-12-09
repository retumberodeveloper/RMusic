/*
 * RMusic - reproductor de musica para Android
 * Copyright (C) 2026 Retumbero
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.onda.player

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

/** Resultado de subir una canción de la cola. */
sealed interface UploadResult {
    data object Ok : UploadResult
    data class Retry(val why: String) : UploadResult
    data class Fail(val why: String) : UploadResult
}

/** Sube la cola a MiApp_Musica en segundo plano (WorkManager): solo con red y aunque se cierre la app. */
object CloudUploader {
    private const val WORK_NAME = "rmusic_cloud_upload"

    /** Direcciones de la API; solo las pruebas las cambian (servidor simulado). */
    @Volatile var apiBase = "https://www.googleapis.com/drive/v3"
    @Volatile var uploadBase = "https://www.googleapis.com/upload/drive/v3"

    fun api(ctx: Context) = DriveApi(ctx.applicationContext, { CloudAuth.freshToken(ctx.applicationContext) }, apiBase, uploadBase)

    fun schedule(ctx: Context) {
        val req = OneTimeWorkRequestBuilder<UploadWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(ctx).enqueueUniqueWork(WORK_NAME, ExistingWorkPolicy.KEEP, req)
    }

    fun cancel(ctx: Context) { WorkManager.getInstance(ctx).cancelUniqueWork(WORK_NAME) }

    class UploadWorker(private val ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
        override suspend fun doWork(): Result {
            CloudQueue.load(ctx)
            if (!CloudAuth.signedIn) CloudAuth.init(ctx)
            if (!CloudAuth.signedIn) return Result.failure()
            var needRetry = false
            while (true) {
                val item = CloudQueue.next() ?: break
                CloudQueue.update(ctx, item.trackId) { it.copy(state = CloudItem.UPLOADING, sent = 0, error = "") }
                val res = try { upload(ctx, item) } catch (e: java.util.concurrent.CancellationException) {
                    CloudQueue.update(ctx, item.trackId) { it.copy(state = CloudItem.QUEUED) }; throw e
                } catch (e: Exception) { UploadResult.Retry(e.message ?: "error") }
                when (res) {
                    UploadResult.Ok -> CloudQueue.update(ctx, item.trackId) { it.copy(state = CloudItem.DONE, sent = it.size, error = "") }
                    is UploadResult.Fail -> CloudQueue.update(ctx, item.trackId) { it.copy(state = CloudItem.FAILED, error = res.why) }
                    is UploadResult.Retry -> {
                        needRetry = true
                        CloudQueue.update(ctx, item.trackId) { it.copy(state = CloudItem.QUEUED, error = res.why) }
                        break
                    }
                }
            }
            return if (needRetry) Result.retry() else Result.success()
        }
    }

    /** Sube una canción de la cola. Salta las que ya están en la carpeta con el mismo nombre y tamaño. */
    internal suspend fun upload(ctx: Context, item: CloudItem): UploadResult {
        val uri = Uri.parse(item.uri)
        var name: String? = null; var size = item.size
        runCatching {
            ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) { name = c.getString(0); if (!c.isNull(1)) size = c.getLong(1) }
            }
        }
        val fileName = (name ?: "${item.artist} - ${item.title}").ifBlank { "cancion-${item.trackId}" }
        if (size <= 0) return UploadResult.Fail("No se pudo leer el archivo.")

        val api = api(ctx)
        api.existsSame(fileName, size).getOrNull()?.let { if (it) return UploadResult.Ok }
        val r = api.upload(uri, fileName) { sent, _ -> CloudQueue.progress(item.trackId, sent) }
        return r.fold(
            onSuccess = { UploadResult.Ok },
            onFailure = { e ->
                val err = (e as? CloudException)?.error ?: CloudError.Other(e.message ?: "Error")
                if (err.retryable) UploadResult.Retry(err.message) else UploadResult.Fail(err.message)
            }
        )
    }
}
