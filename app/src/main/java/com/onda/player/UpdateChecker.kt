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
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Actualizaciones desde la propia app: se consulta la última versión publicada en GitHub, se descarga el APK
 * y se abre el instalador del teléfono.
 *
 * Ojo con la firma: Android solo deja instalar una actualización si el APK nuevo está firmado con la MISMA clave
 * que el instalado. Si cambia la clave (por ejemplo, cada construcción de GitHub Actions usaba su propio depurador),
 * el sistema responde "Aplicación no instalada". Por eso la construcción usa una clave fija del repositorio.
 */
object UpdateChecker {
    const val REPO = "retumberodeveloper/RMusic"
    private const val API = "https://api.github.com/repos/$REPO/releases/latest"

    /** Datos de la última versión publicada. */
    data class Release(val version: String, val apkUrl: String, val notes: String, val pageUrl: String)

    /**
     * Compara versiones tipo "1.32.78": devuelve true si [latest] es más nueva que [current].
     * Se ignoran los ceros a la izquierda y cualquier sufijo que no sea número.
     */
    fun isNewer(latest: String, current: String): Boolean {
        val a = numeros(latest)
        val b = numeros(current)
        val n = maxOf(a.size, b.size)
        for (i in 0 until n) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    private fun numeros(v: String): List<Int> =
        v.trim().removePrefix("v").split('.', '-', '+').mapNotNull { it.takeWhile { c -> c.isDigit() }.toIntOrNull() }

    /** Lee la respuesta de la API de GitHub. Devuelve null si el JSON no sirve o no trae APK. */
    fun parseRelease(json: String): Release? = runCatching {
        val o = JSONObject(json)
        val tag = o.optString("tag_name").ifBlank { o.optString("name") }
        val assets = o.optJSONArray("assets")
        var apk: String? = null
        if (assets != null) {
            for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                val name = a.optString("name")
                if (name.endsWith(".apk", true)) { apk = a.optString("browser_download_url"); break }
            }
        }
        val url = apk ?: return null
        Release(
            version = tag.removePrefix("v").trim().ifBlank { "0" },
            apkUrl = url,
            notes = o.optString("body").trim(),
            pageUrl = o.optString("html_url")
        )
    }.getOrNull()

    /** Última versión publicada, o null si no hay internet o la respuesta no sirve. */
    suspend fun latest(): Release? = withContext(Dispatchers.IO) {
        runCatching {
            val c = (URL(API).openConnection() as HttpURLConnection).apply {
                connectTimeout = 8000; readTimeout = 8000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "RMusic")
            }
            try {
                if (c.responseCode !in 200..299) return@runCatching null
                parseRelease(c.inputStream.bufferedReader().readText())
            } finally { c.disconnect() }
        }.getOrNull()
    }

    /** Descarga el APK en la carpeta de caché y avisa del avance (0..1). */
    suspend fun download(ctx: Context, url: String, onProgress: (Float) -> Unit = {}): File? = withContext(Dispatchers.IO) {
        runCatching {
            val dir = File(ctx.cacheDir, "updates").apply { mkdirs() }
            // Se borran los APK viejos para no acumular espacio.
            dir.listFiles()?.forEach { if (it.name.endsWith(".apk")) it.delete() }
            val dest = File(dir, "RMusic-update.apk")
            val c = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15000; readTimeout = 30000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "RMusic")
            }
            try {
                if (c.responseCode !in 200..299) return@runCatching null
                val total = c.contentLengthLong
                c.inputStream.use { input ->
                    dest.outputStream().use { out ->
                        val buf = ByteArray(64 * 1024)
                        var leidos = 0L
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            out.write(buf, 0, n)
                            leidos += n
                            if (total > 0) onProgress((leidos.toFloat() / total).coerceIn(0f, 1f))
                        }
                    }
                }
                if (dest.length() < 1024) null else dest
            } finally { c.disconnect() }
        }.getOrNull()
    }

    /** ¿El teléfono deja instalar apps de fuera de la tienda para esta app? */
    fun canInstall(ctx: Context): Boolean =
        if (Build.VERSION.SDK_INT >= 26) ctx.packageManager.canRequestPackageInstalls() else true

    /** Pantalla del sistema para permitir instalar apps desconocidas en RMusic. */
    fun requestInstallPermission(ctx: Context) {
        if (Build.VERSION.SDK_INT >= 26) {
            runCatching {
                ctx.startActivity(
                    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}"))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
        }
    }

    /** Abre el instalador de Android con el APK descargado. */
    fun install(ctx: Context, apk: File): Boolean = runCatching {
        val uri: Uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.updates", apk)
        val i = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        ctx.startActivity(i)
        true
    }.getOrDefault(false)
}
