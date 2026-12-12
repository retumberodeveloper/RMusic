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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.BufferedSink
import okio.source
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Errores de la nube. Cada uno dice qué debe hacer la interfaz. */
sealed class CloudError(val message: String) {
    /** Falta el Client ID web en Google Cloud: no se puede iniciar sesión todavía. */
    data object NotConfigured : CloudError("Google rechazó la app: falta configurar el Client ID y la huella SHA-1 en Google Cloud.")
    data object Cancelled : CloudError("Cancelaste el inicio de sesión.")
    data object NoAccount : CloudError("No hay ninguna cuenta de Google en este teléfono.")
    /** 401: el token caducó. El llamador debe refrescarlo y reintentar. */
    data object TokenExpired : CloudError("La sesión caducó; se renovará sola.")
    /** 507 o 403 storageQuotaExceeded. */
    data object StorageFull : CloudError("Tu Google Drive no tiene espacio libre.")
    data object Forbidden : CloudError("Drive rechazó la operación (permiso denegado).")
    data object NotFound : CloudError("El archivo ya no existe en tu Drive.")
    data class Network(val why: String) : CloudError(why)
    data class Server(val code: Int) : CloudError("Drive está ocupado (error $code). Se reintentará.")
    data class Local(val why: String) : CloudError(why)
    data class Other(val why: String) : CloudError(why)

    /** ¿Tiene sentido reintentar más tarde? */
    val retryable: Boolean get() = this is TokenExpired || this is Network || this is Server
}

class CloudException(val error: CloudError) : Exception(error.message)

/** Un archivo de la carpeta de nube. */
data class CloudFile(val id: String, val name: String, val size: Long)
data class UploadedFile(val id: String, val name: String)

/**
 * Cliente mínimo de almacenamiento en la nube (OkHttp + coroutines). Todo vive en UNA carpeta "MiApp_Musica":
 * nunca se sube nada suelto a la raíz del Drive. Las funciones devuelven Result<T> con un [CloudException].
 */
class DriveApi(
    private val ctx: Context,
    private val tokenProvider: suspend () -> String?,
    private val apiBase: String = "https://www.googleapis.com/drive/v3",
    private val uploadBase: String = "https://www.googleapis.com/upload/drive/v3",
    private val client: OkHttpClient = defaultClient,
) {
    companion object {
        const val FOLDER_NAME = "MiApp_Musica"
        /** Nombre fijo del respaldo de datos dentro de la carpeta. */
        const val BACKUP_NAME = "RMusic-respaldo.json"
        /** Indice que se publica al compartir la nube: lista de canciones con su id. */
        const val SHARE_NAME = "RMusic-compartido.json"
        const val FOLDER_MIME = "application/vnd.google-apps.folder"
        private const val PREFS = "rmusic_cloud"
        val defaultClient: OkHttpClient by lazy {
            OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(120, TimeUnit.SECONDS).writeTimeout(120, TimeUnit.SECONDS).build()
        }
        private val AUDIO_EXT = mapOf("mp3" to "audio/mpeg", "m4a" to "audio/mp4", "wav" to "audio/wav", "flac" to "audio/flac", "ogg" to "audio/ogg", "opus" to "audio/ogg", "aac" to "audio/aac")
        fun mimeFor(name: String, fallback: String?): String =
            AUDIO_EXT[name.substringAfterLast('.', "").lowercase()] ?: fallback?.takeIf { it.startsWith("audio/") } ?: "audio/mpeg"
    }

    /** Escapa una cadena para una query de Drive (comillas simples y barras). */
    private fun q(s: String) = s.replace("\\", "\\\\").replace("'", "\\'")

    // ───────────── red con errores tipados ─────────────
    private suspend fun <T> call(block: suspend (token: String) -> T): Result<T> = withContext(Dispatchers.IO) {
        val token = tokenProvider() ?: return@withContext Result.failure(CloudException(CloudError.TokenExpired))
        try { Result.success(block(token)) }
        catch (e: CancellationException) { throw e }
        catch (e: CloudException) { if (e.error is CloudError.TokenExpired) CloudAuth.invalidateToken(); Result.failure(e) }
        catch (e: IOException) { Result.failure(CloudException(CloudError.Network("Sin conexión o conexión inestable."))) }
        catch (e: Exception) { AppLog.e("Nube", "Drive falló", e); Result.failure(CloudException(CloudError.Other(e.message ?: "Error inesperado"))) }
    }

    /** Traduce una respuesta HTTP no exitosa al error tipado. */
    private fun fail(r: Response): Nothing {
        val body = runCatching { r.body?.string().orEmpty() }.getOrDefault("")
        throw CloudException(when {
            r.code == 401 -> CloudError.TokenExpired
            r.code == 507 || (r.code == 403 && (body.contains("storageQuotaExceeded") || body.contains("quotaExceeded"))) -> CloudError.StorageFull
            r.code == 403 -> CloudError.Forbidden
            r.code == 404 -> CloudError.NotFound
            r.code == 429 || r.code >= 500 -> CloudError.Server(r.code)
            else -> CloudError.Other("Drive respondió ${r.code}.")
        })
    }

    private fun req(token: String, url: String) = Request.Builder().url(url).header("Authorization", "Bearer $token")

    // ───────────── 2. carpeta dedicada ─────────────
    /** Busca la carpeta MiApp_Musica; si no existe la crea. Guarda su id en SharedPreferences. */
    suspend fun ensureFolder(): Result<String> = call { token ->
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.getString("driveFolderId", null)?.let { saved ->
            val ok = client.newCall(req(token, "$apiBase/files/$saved?fields=id,trashed").get().build()).execute().use { r ->
                if (r.code == 404) false else if (!r.isSuccessful) fail(r) else !JSONObject(r.body!!.string()).optBoolean("trashed")
            }
            if (ok) return@call saved
        }
        val url = "$apiBase/files".toHttpUrl().newBuilder()
            .addQueryParameter("q", "name = '$FOLDER_NAME' and mimeType = '$FOLDER_MIME' and trashed = false")
            .addQueryParameter("fields", "files(id)").addQueryParameter("pageSize", "1").build()
        val found = client.newCall(req(token, url.toString()).get().build()).execute().use { r ->
            if (!r.isSuccessful) fail(r)
            JSONObject(r.body!!.string()).optJSONArray("files")?.takeIf { it.length() > 0 }?.getJSONObject(0)?.getString("id")
        }
        val id = found ?: run {
            val json = JSONObject().put("name", FOLDER_NAME).put("mimeType", FOLDER_MIME).toString()
            client.newCall(req(token, "$apiBase/files?fields=id").post(json.toRequestBody("application/json; charset=UTF-8".toMediaType())).build()).execute().use { r ->
                if (!r.isSuccessful) fail(r)
                JSONObject(r.body!!.string()).getString("id")
            }
        }
        prefs.edit().putString("driveFolderId", id).apply()
        id
    }

    // ───────────── 3. subir ─────────────
    /** Sube un audio local (Uri content:// o file://) a MiApp_Musica con multipart/related. Devuelve id y nombre. */
    suspend fun upload(uri: Uri, displayName: String? = null, onProgress: (sent: Long, total: Long) -> Unit = { _, _ -> }): Result<UploadedFile> {
        val folderId = ensureFolder().getOrElse { return Result.failure(it) }
        return call { token ->
            var name = displayName; var size = -1L; var mime: String? = null
            runCatching {
                ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                    if (c.moveToFirst()) { if (name == null) name = c.getString(0); size = if (c.isNull(1)) -1L else c.getLong(1) }
                }
            }
            mime = ctx.contentResolver.getType(uri)
            val fileName = (name ?: uri.lastPathSegment ?: "cancion").ifBlank { "cancion" }
            if (size <= 0) size = runCatching { ctx.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } }.getOrNull() ?: -1L
            val fileMime = mimeFor(fileName, mime)

            val meta = JSONObject().put("name", fileName).put("parents", JSONArray().put(folderId)).toString()
            val boundary = "rmusic_" + System.nanoTime()
            val total = size
            val body = object : RequestBody() {
                override fun contentType() = "multipart/related; boundary=$boundary".toMediaType()
                override fun writeTo(sink: BufferedSink) {
                    sink.writeUtf8("--$boundary\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n$meta\r\n")
                    sink.writeUtf8("--$boundary\r\nContent-Type: $fileMime\r\n\r\n")
                    val ins = ctx.contentResolver.openInputStream(uri) ?: throw CloudException(CloudError.Local("No se pudo abrir el archivo."))
                    ins.source().use { src ->
                        var sent = 0L
                        while (true) {
                            val n = src.read(sink.buffer, 256 * 1024L)
                            if (n < 0) break
                            sent += n; sink.emitCompleteSegments(); onProgress(sent, total)
                        }
                    }
                    sink.writeUtf8("\r\n--$boundary--")
                }
            }
            val url = "$uploadBase/files?uploadType=multipart&fields=id,name"
            client.newCall(req(token, url).post(body).build()).execute().use { r ->
                if (!r.isSuccessful) fail(r)
                val o = JSONObject(r.body!!.string()); UploadedFile(o.getString("id"), o.optString("name", fileName))
            }
        }
    }

    suspend fun upload(file: File, onProgress: (Long, Long) -> Unit = { _, _ -> }): Result<UploadedFile> = upload(Uri.fromFile(file), file.name, onProgress)

    /** ¿Ya hay en la carpeta un archivo con ese nombre y tamaño? Evita subir duplicados. */
    suspend fun existsSame(name: String, size: Long): Result<Boolean> {
        val folderId = ensureFolder().getOrElse { return Result.failure(it) }
        return call { token ->
            val url = "$apiBase/files".toHttpUrl().newBuilder()
                .addQueryParameter("q", "'$folderId' in parents and name = '${q(name)}' and trashed = false")
                .addQueryParameter("fields", "files(id,size)").addQueryParameter("pageSize", "10").build()
            client.newCall(req(token, url.toString()).get().build()).execute().use { r ->
                if (!r.isSuccessful) fail(r)
                val a = JSONObject(r.body!!.string()).optJSONArray("files") ?: return@use false
                (0 until a.length()).any { a.getJSONObject(it).optString("size").toLongOrNull() == size }
            }
        }
    }

    // ───────────── 4. listar y descargar ─────────────
    /** Lista todo lo que hay en MiApp_Musica (con paginación). */
    suspend fun list(): Result<List<CloudFile>> {
        val folderId = ensureFolder().getOrElse { return Result.failure(it) }
        return call { token ->
            val out = mutableListOf<CloudFile>()
            var page: String? = null
            do {
                currentCoroutineContext().ensureActive()
                val b = "$apiBase/files".toHttpUrl().newBuilder()
                    .addQueryParameter("q", "'$folderId' in parents and trashed = false and name != '${q(BACKUP_NAME)}' and name != '${q(SHARE_NAME)}'")
                    .addQueryParameter("fields", "nextPageToken,files(id,name,size)").addQueryParameter("pageSize", "100").addQueryParameter("orderBy", "name")
                page?.let { b.addQueryParameter("pageToken", it) }
                page = client.newCall(req(token, b.build().toString()).get().build()).execute().use { r ->
                    if (!r.isSuccessful) fail(r)
                    val o = JSONObject(r.body!!.string())
                    o.optJSONArray("files")?.let { a -> for (i in 0 until a.length()) a.getJSONObject(i).let { f -> out += CloudFile(f.getString("id"), f.optString("name"), f.optString("size").toLongOrNull() ?: 0L) } }
                    o.optString("nextPageToken").ifBlank { null }
                }
            } while (page != null)
            out.toList()
        }
    }

    // ───────────── compartir toda la nube por enlace ─────────────
    /** Hace que cualquiera con el enlace pueda LEER ese archivo. Si ya lo era, Drive simplemente lo repite sin error. */
    private fun makePublic(token: String, fileId: String) {
        val body = JSONObject().put("role", "reader").put("type", "anyone").toString().toRequestBody("application/json; charset=UTF-8".toMediaType())
        client.newCall(req(token, "$apiBase/files/$fileId/permissions?fields=id").post(body).build()).execute().use { r -> if (!r.isSuccessful) fail(r) }
    }

    /**
     * Comparte TODA la nube: pone cada canción como "cualquiera con el enlace" y publica un índice
     * (RMusic-compartido.json) con la lista. Devuelve el id del índice; el enlace que se manda es el de ese archivo.
     * Se puede repetir: sobrescribe el mismo índice y no duplica permisos.
     */
    suspend fun shareAll(onProgress: (done: Int, total: Int) -> Unit = { _, _ -> }): Result<String> {
        val folderId = ensureFolder().getOrElse { return Result.failure(it) }
        val files = list().getOrElse { return Result.failure(it) }
        if (files.isEmpty()) return Result.failure(CloudException(CloudError.Local("Todavía no hay canciones en tu nube. Sube alguna primero.")))
        return call { token ->
            files.forEachIndexed { i, f -> currentCoroutineContext().ensureActive(); makePublic(token, f.id); onProgress(i + 1, files.size) }
            val arr = JSONArray(); files.forEach { arr.put(JSONObject().put("id", it.id).put("name", it.name).put("size", it.size)) }
            val json = JSONObject().put("app", "RMusic").put("version", 1).put("songs", arr).toString()
            val media = "application/json; charset=UTF-8".toMediaType()
            val existing = run {
                val url = "$apiBase/files".toHttpUrl().newBuilder()
                    .addQueryParameter("q", "'$folderId' in parents and name = '${q(SHARE_NAME)}' and trashed = false")
                    .addQueryParameter("fields", "files(id)").addQueryParameter("pageSize", "1").build()
                client.newCall(req(token, url.toString()).get().build()).execute().use { r ->
                    if (!r.isSuccessful) fail(r)
                    JSONObject(r.body!!.string()).optJSONArray("files")?.takeIf { it.length() > 0 }?.getJSONObject(0)?.getString("id")
                }
            }
            val id = if (existing != null) {
                client.newCall(req(token, "$uploadBase/files/$existing?uploadType=media&fields=id").patch(json.toRequestBody(media)).build()).execute().use { r ->
                    if (!r.isSuccessful) fail(r); existing
                }
            } else {
                val meta = JSONObject().put("name", SHARE_NAME).put("parents", JSONArray().put(folderId)).toString()
                val boundary = "rmusic_" + System.nanoTime()
                val body = ("--$boundary\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n$meta\r\n" +
                    "--$boundary\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n$json\r\n--$boundary--")
                    .toRequestBody("multipart/related; boundary=$boundary".toMediaType())
                client.newCall(req(token, "$uploadBase/files?uploadType=multipart&fields=id").post(body).build()).execute().use { r ->
                    if (!r.isSuccessful) fail(r); JSONObject(r.body!!.string()).getString("id")
                }
            }
            makePublic(token, id)
            id
        }
    }

    // ───────────── 5. respaldo de datos (listas, favoritos, ajustes...) ─────────────
    /** Busca el archivo de respaldo dentro de MiApp_Musica. Devuelve null si todavía no hay ninguno. */
    private fun findBackup(token: String, folderId: String): CloudFile? {
        val url = "$apiBase/files".toHttpUrl().newBuilder()
            .addQueryParameter("q", "'$folderId' in parents and name = '${q(BACKUP_NAME)}' and trashed = false")
            .addQueryParameter("fields", "files(id,name,size,modifiedTime)").addQueryParameter("orderBy", "modifiedTime desc").addQueryParameter("pageSize", "1").build()
        return client.newCall(req(token, url.toString()).get().build()).execute().use { r ->
            if (!r.isSuccessful) fail(r)
            JSONObject(r.body!!.string()).optJSONArray("files")?.takeIf { it.length() > 0 }?.getJSONObject(0)
                ?.let { CloudFile(it.getString("id"), it.optString("name"), it.optString("size").toLongOrNull() ?: 0L) }
        }
    }

    /**
     * Guarda el respaldo en MiApp_Musica/RMusic-respaldo.json. Si ya existe lo SOBRESCRIBE (PATCH),
     * así nunca se acumulan copias. Devuelve la fecha de modificación que informa Drive (ms desde 1970), o 0 si no la dio.
     */
    suspend fun uploadBackup(json: String): Result<Long> {
        val folderId = ensureFolder().getOrElse { return Result.failure(it) }
        return call { token ->
            currentCoroutineContext().ensureActive()
            val existing = findBackup(token, folderId)
            val media = "application/json; charset=UTF-8".toMediaType()
            val fields = "id,modifiedTime"
            val response = if (existing != null) {
                val url = "$uploadBase/files/${existing.id}?uploadType=media&fields=$fields"
                client.newCall(req(token, url).patch(json.toRequestBody(media)).build())
            } else {
                val meta = JSONObject().put("name", BACKUP_NAME).put("parents", JSONArray().put(folderId)).toString()
                val boundary = "rmusic_" + System.nanoTime()
                val body = ("--$boundary\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n$meta\r\n" +
                    "--$boundary\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n$json\r\n--$boundary--")
                    .toRequestBody("multipart/related; boundary=$boundary".toMediaType())
                client.newCall(req(token, "$uploadBase/files?uploadType=multipart&fields=$fields").post(body).build())
            }
            response.execute().use { r ->
                if (!r.isSuccessful) fail(r)
                parseTime(JSONObject(r.body!!.string()).optString("modifiedTime"))
            }
        }
    }

    /** Fecha del respaldo guardado en la nube (ms desde 1970), o null si no hay ninguno. */
    suspend fun backupInfo(): Result<Long?> {
        val folderId = ensureFolder().getOrElse { return Result.failure(it) }
        return call { token ->
            val url = "$apiBase/files".toHttpUrl().newBuilder()
                .addQueryParameter("q", "'$folderId' in parents and name = '${q(BACKUP_NAME)}' and trashed = false")
                .addQueryParameter("fields", "files(modifiedTime)").addQueryParameter("orderBy", "modifiedTime desc").addQueryParameter("pageSize", "1").build()
            client.newCall(req(token, url.toString()).get().build()).execute().use { r ->
                if (!r.isSuccessful) fail(r)
                JSONObject(r.body!!.string()).optJSONArray("files")?.takeIf { it.length() > 0 }?.getJSONObject(0)
                    ?.let { parseTime(it.optString("modifiedTime")) }
            }
        }
    }

    /** Descarga el respaldo como texto. Falla con NotFound si aún no hay ninguno en la nube. */
    suspend fun downloadBackup(): Result<String> {
        val folderId = ensureFolder().getOrElse { return Result.failure(it) }
        return call { token ->
            val file = findBackup(token, folderId) ?: throw CloudException(CloudError.NotFound)
            currentCoroutineContext().ensureActive()
            client.newCall(req(token, "$apiBase/files/${file.id}?alt=media").get().build()).execute().use { r ->
                if (!r.isSuccessful) fail(r)
                r.body!!.string()
            }
        }
    }

    private fun parseTime(iso: String): Long = runCatching {
        java.time.OffsetDateTime.parse(iso).toInstant().toEpochMilli()
    }.getOrDefault(0L)

    /** Descarga una canción de la nube a context.filesDir/nube/. Escribe en un temporal y lo renombra al terminar. */
    suspend fun download(file: CloudFile, onProgress: (done: Long, total: Long) -> Unit = { _, _ -> }): Result<File> = call { token ->
        val dir = File(ctx.filesDir, "nube").apply { mkdirs() }
        val safe = file.name.replace(Regex("[\\\\/:*?\"<>|]"), "_").ifBlank { file.id }
        val dest = File(dir, safe); val tmp = File(dir, "$safe.part")
        try {
            client.newCall(req(token, "$apiBase/files/${file.id}?alt=media").get().build()).execute().use { r ->
                if (!r.isSuccessful) fail(r)
                val total = r.body!!.contentLength().let { if (it > 0) it else file.size }
                r.body!!.byteStream().use { ins -> tmp.outputStream().use { outs ->
                    val buf = ByteArray(128 * 1024); var done = 0L
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = ins.read(buf); if (n < 0) break
                        outs.write(buf, 0, n); done += n; onProgress(done, total)
                    }
                } }
            }
            if (dest.exists()) dest.delete()
            if (!tmp.renameTo(dest)) throw CloudException(CloudError.Local("No se pudo guardar el archivo."))
            dest
        } catch (e: Exception) { tmp.delete(); throw e }
    }

    /**
     * Copia una canción ya descargada a Music/MiApp_Musica del teléfono para que aparezca en la biblioteca
     * (RMusic observa MediaStore). Devuelve el Uri nuevo. No duplica si ya se importó antes con el mismo nombre.
     */
    fun importToLibrary(source: File): Result<Uri> = try {
        val name = source.name
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            val rel = "${android.os.Environment.DIRECTORY_MUSIC}/$FOLDER_NAME"
            val coll = android.provider.MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
            val already = ctx.contentResolver.query(coll, arrayOf(android.provider.MediaStore.MediaColumns._ID),
                "${android.provider.MediaStore.MediaColumns.DISPLAY_NAME}=? AND ${android.provider.MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?",
                arrayOf(name, "$rel%"), null)?.use { c -> if (c.moveToFirst()) android.content.ContentUris.withAppendedId(coll, c.getLong(0)) else null }
            if (already != null) Result.success(already) else {
                val values = android.content.ContentValues().apply {
                    put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, name)
                    put(android.provider.MediaStore.MediaColumns.MIME_TYPE, mimeFor(name, null))
                    put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, rel)
                    put(android.provider.MediaStore.MediaColumns.IS_PENDING, 1)
                }
                val dest = ctx.contentResolver.insert(coll, values) ?: throw CloudException(CloudError.Local("Android no permitió crear el archivo en Music/$FOLDER_NAME."))
                try {
                    ctx.contentResolver.openOutputStream(dest, "w")?.use { out -> source.inputStream().use { it.copyTo(out, 128 * 1024) } }
                        ?: throw CloudException(CloudError.Local("No se pudo escribir la canción."))
                    ctx.contentResolver.update(dest, android.content.ContentValues().apply { put(android.provider.MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
                    Result.success(dest)
                } catch (t: Throwable) { ctx.contentResolver.delete(dest, null, null); throw t }
            }
        } else {
            val dir = File(ctx.getExternalFilesDir(android.os.Environment.DIRECTORY_MUSIC) ?: ctx.filesDir, FOLDER_NAME).apply { mkdirs() }
            val dest = File(dir, name)
            if (!dest.exists()) source.copyTo(dest)
            Result.success(Uri.fromFile(dest))
        }
    } catch (e: CloudException) { Result.failure(e)
    } catch (e: Exception) { AppLog.e("Nube", "importar a la biblioteca falló", e); Result.failure(CloudException(CloudError.Local(e.message ?: "No se pudo importar."))) }
}
