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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.IOException

/** Una canción que alguien compartió contigo. */
data class SharedSong(val id: String, val name: String, val size: Long)

/**
 * Descarga de archivos que alguien hizo públicos ("cualquiera con el enlace"). No usa sesión ni token:
 * por eso se puede usar sin iniciar sesión. Todo es solo lectura.
 */
class PublicDrive(
    private val ctx: Context,
    private val base: String = "https://drive.usercontent.google.com",
    private val client: OkHttpClient = DriveApi.defaultClient,
) {
    companion object {
        private val ID = Regex("[A-Za-z0-9_-]{20,}")
        /** Saca el id de un enlace de Drive (.../file/d/ID/..., ...?id=ID) o acepta el id suelto. null si no parece uno. */
        fun parseId(text: String): String? {
            val t = text.trim()
            Regex("/d/([A-Za-z0-9_-]{20,})").find(t)?.let { return it.groupValues[1] }
            Regex("[?&]id=([A-Za-z0-9_-]{20,})").find(t)?.let { return it.groupValues[1] }
            return if (ID.matches(t)) t else null
        }
        /** Enlace que se manda a la otra persona: abre el índice en Drive. */
        fun linkFor(indexId: String) = "https://drive.google.com/file/d/$indexId/view?usp=sharing"
    }

    private fun urlFor(id: String) = "$base/download?id=$id&export=download&confirm=t"

    private fun failFor(code: Int): CloudException = CloudException(when (code) {
        403, 404 -> CloudError.NotFound
        429 -> CloudError.Server(code)
        in 500..599 -> CloudError.Server(code)
        else -> CloudError.Other("Drive respondió $code.")
    })

    private suspend fun <T> io(block: suspend () -> T): Result<T> = withContext(Dispatchers.IO) {
        try { Result.success(block()) }
        catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (e: CloudException) { Result.failure(e) }
        catch (e: IOException) { Result.failure(CloudException(CloudError.Network("Sin conexión o conexión inestable."))) }
        catch (e: Exception) { Result.failure(CloudException(CloudError.Other(e.message ?: "Error inesperado"))) }
    }

    /** Descarga el índice compartido y devuelve las canciones que lista. */
    suspend fun readIndex(link: String): Result<List<SharedSong>> = io {
        val id = parseId(link) ?: throw CloudException(CloudError.Local("Ese enlace no parece de Google Drive."))
        client.newCall(Request.Builder().url(urlFor(id)).get().build()).execute().use { r ->
            if (!r.isSuccessful) throw failFor(r.code)
            val text = r.body!!.string()
            val o = runCatching { JSONObject(text) }.getOrNull()
            if (o == null || o.optString("app") != "RMusic") throw CloudException(CloudError.Local("Ese enlace no es de una nube compartida de RMusic."))
            val a = o.optJSONArray("songs") ?: throw CloudException(CloudError.Local("La nube compartida está vacía."))
            (0 until a.length()).map { a.getJSONObject(it).let { s -> SharedSong(s.getString("id"), s.optString("name", s.getString("id")), s.optLong("size")) } }
        }
    }

    /** Descarga una canción compartida a filesDir/nube y la deja lista para importar. Escribe en .part y renombra al terminar. */
    suspend fun download(song: SharedSong, onProgress: (done: Long, total: Long) -> Unit = { _, _ -> }): Result<File> = io {
        val dir = File(ctx.filesDir, "nube").apply { mkdirs() }
        val safe = song.name.replace(Regex("[\\\\/:*?\"<>|]"), "_").ifBlank { song.id }
        val dest = File(dir, safe); val tmp = File(dir, "$safe.part")
        try {
            client.newCall(Request.Builder().url(urlFor(song.id)).get().build()).execute().use { r ->
                if (!r.isSuccessful) throw failFor(r.code)
                // Si Drive devuelve una pagina HTML (limite de descargas o archivo no publico), no es una cancion.
                val type = r.header("Content-Type").orEmpty()
                if (type.startsWith("text/html")) throw CloudException(CloudError.Local("Drive no dejó descargar \"${song.name}\" (límite de descargas o ya no es público). Prueba más tarde."))
                val total = r.body!!.contentLength().let { if (it > 0) it else song.size }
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
}
