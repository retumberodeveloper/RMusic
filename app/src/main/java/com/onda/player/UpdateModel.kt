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

import org.json.JSONArray
import org.json.JSONObject

/** Una version publicada que se puede descargar. Solo se crea si trae un APK con tamano y huella para verificarlo. */
internal data class AvailableUpdate(
    /** Version legible, sin la "v" de la etiqueta: "1.32.75". */
    val version: String,
    /** Titulo del release tal como lo publico el autor. */
    val title: String,
    /** Lo nuevo, en el texto del release. Puede venir vacio. */
    val notes: String,
    val apkUrl: String,
    val apkName: String,
    val apkSizeBytes: Long,
    /** SHA-256 en minusculas, 64 caracteres hexadecimales. */
    val apkSha256: String,
    val pageUrl: String,
)

/** Compara versiones numericas por partes ("1.32.9" < "1.32.10"). Lo que no es numero cuenta como 0. */
internal fun compareVersions(a: String, b: String): Int {
    val pa = versionParts(a); val pb = versionParts(b)
    for (i in 0 until maxOf(pa.size, pb.size)) {
        val x = pa.getOrElse(i) { 0 }; val y = pb.getOrElse(i) { 0 }
        if (x != y) return x.compareTo(y)
    }
    return 0
}

private fun versionParts(v: String): List<Int> =
    v.trim().removePrefix("v").removePrefix("V").substringBefore('-').substringBefore('+')
        .split('.').map { part -> part.takeWhile { it.isDigit() }.toIntOrNull() ?: 0 }

/** "v1.32.75" -> "1.32.75". Devuelve null si no parece una version (para no tratar cualquier etiqueta como actualizacion). */
internal fun versionFromTag(tag: String): String? {
    val clean = tag.trim().removePrefix("v").removePrefix("V")
    return if (Regex("""\d+(\.\d+){1,3}([-+][0-9A-Za-z.\-]+)?""").matches(clean)) clean else null
}

/**
 * Lee la respuesta de GitHub "releases/latest" y devuelve la actualizacion SOLO si hay que ofrecerla:
 * no es borrador ni prerelease, la version es mas nueva que [installedVersion], trae un APK con tamano y SHA-256, y el
 * enlace de descarga es HTTPS de github.com. Cualquier otra cosa devuelve null (nunca se ofrece algo que no se pueda verificar).
 */
internal fun parseLatestRelease(json: String, installedVersion: String): AvailableUpdate? {
    val o = try { JSONObject(json) } catch (e: Exception) { return null }
    if (o.optBoolean("draft", false) || o.optBoolean("prerelease", false)) return null
    val version = versionFromTag(o.optString("tag_name", "")) ?: return null
    if (compareVersions(version, installedVersion) <= 0) return null
    val assets = o.optJSONArray("assets") ?: JSONArray()
    for (i in 0 until assets.length()) {
        val a = assets.optJSONObject(i) ?: continue
        val name = a.optString("name", "")
        if (!name.endsWith(".apk", ignoreCase = true)) continue
        if (a.optString("state", "uploaded") != "uploaded") continue
        val url = a.optString("browser_download_url", "")
        val size = a.optLong("size", 0L)
        val sha = a.optString("digest", "").removePrefix("sha256:").lowercase()
        if (!isTrustedDownloadUrl(url) || size <= 0L || !Regex("[0-9a-f]{64}").matches(sha)) continue
        return AvailableUpdate(
            version = version,
            title = o.optString("name", "").ifBlank { "RMusic $version" },
            notes = cleanNotes(o.optString("body", "")),
            apkUrl = url, apkName = name, apkSizeBytes = size, apkSha256 = sha,
            pageUrl = o.optString("html_url", ""),
        )
    }
    return null
}

/** Solo se descarga de github.com por HTTPS (el enlace de un release redirige luego a su almacenamiento, que valida OkHttp). */
internal fun isTrustedDownloadUrl(url: String): Boolean {
    val u = url.trim()
    return u.startsWith("https://github.com/") && !u.contains("..")
}

/** Texto de las notas listo para mostrar: sin retornos de carro, sin lineas de mas y con un tope de longitud. */
internal fun cleanNotes(raw: String, maxChars: Int = 2_000): String {
    val text = raw.replace("\r\n", "\n").replace('\r', '\n').trim().replace(Regex("\n{3,}"), "\n\n")
    return if (text.length <= maxChars) text else text.take(maxChars).trimEnd() + "…"
}

/** Cuando conviene volver a preguntar a GitHub: el limite anonimo es de 60 peticiones por hora y por IP. */
internal fun shouldCheckNow(lastCheckMs: Long, nowMs: Long, force: Boolean, minIntervalMs: Long = UPDATE_CHECK_INTERVAL_MS): Boolean =
    force || lastCheckMs <= 0L || nowMs < lastCheckMs || nowMs - lastCheckMs >= minIntervalMs

internal const val UPDATE_CHECK_INTERVAL_MS = 6L * 60 * 60 * 1000

/** Texto de la fila "Buscar actualizaciones" de Ajustes segun lo que paso. */
internal fun manualCheckText(checking: Boolean, result: ManualCheckResult?, installed: String): String = when {
    checking -> "Buscando…"
    result is ManualCheckResult.Found -> "Hay una versión nueva: ${result.version}"
    result is ManualCheckResult.UpToDate -> "Estás al día (versión ${result.installed.ifBlank { installed }})"
    result is ManualCheckResult.Failed -> "No se pudo comprobar: ${result.reason}"
    else -> "Versión instalada: $installed. Toca para comprobar si hay otra en GitHub."
}

/** Cuando volver a mostrar el aviso a quien eligio "Descargar mas tarde": no se repite el dialogo en cada apertura. */
internal fun shouldShowPrompt(update: AvailableUpdate, dismissedVersion: String?, dismissedAtMs: Long, nowMs: Long): Boolean {
    if (dismissedVersion != update.version) return true            // una version nueva siempre se avisa
    return nowMs < dismissedAtMs || nowMs - dismissedAtMs >= UPDATE_REMIND_AFTER_MS
}

internal const val UPDATE_REMIND_AFTER_MS = 24L * 60 * 60 * 1000

/** Resultado de preguntar a GitHub. Separa "no hay nada nuevo" de "no se pudo comprobar" para no confundir al usuario. */
internal sealed class UpdateCheck {
    data class Available(val update: AvailableUpdate) : UpdateCheck()
    object UpToDate : UpdateCheck()
    /** No se pudo saber (sin red, limite de GitHub, respuesta rara). [reason] es un texto para mostrar. */
    data class Failed(val reason: String) : UpdateCheck()
}

/** Cliente de actualizaciones. La direccion y el cliente HTTP entran por parametro para poder probarlo con un servidor local. */
internal class UpdateClient(
    private val http: okhttp3.OkHttpClient,
    private val latestReleaseUrl: String = LATEST_RELEASE_URL,
) {
    /** Pregunta a GitHub por la ultima version publicada y la compara con [installedVersion]. Bloquea: llamar fuera del hilo principal. */
    fun check(installedVersion: String): UpdateCheck {
        val request = okhttp3.Request.Builder().url(latestReleaseUrl)
            .header("Accept", "application/vnd.github+json").header("User-Agent", "RMusic-Updater").build()
        return try {
            http.newCall(request).execute().use { r ->
                when {
                    r.code == 404 -> UpdateCheck.UpToDate                    // todavia no hay ningun release publicado
                    r.code == 403 || r.code == 429 -> UpdateCheck.Failed("GitHub limitó las consultas por ahora. Inténtalo más tarde.")
                    !r.isSuccessful -> UpdateCheck.Failed("GitHub respondió ${r.code}.")
                    else -> {
                        val body = r.body?.string().orEmpty()
                        val update = parseLatestRelease(body, installedVersion)
                        if (update != null) UpdateCheck.Available(update)
                        else if (looksLikeRelease(body)) UpdateCheck.UpToDate
                        else UpdateCheck.Failed("La respuesta de GitHub no se entendió.")
                    }
                }
            }
        } catch (e: java.io.IOException) {
            UpdateCheck.Failed("Sin conexión con GitHub.")
        }
    }

    private fun looksLikeRelease(body: String): Boolean = try { JSONObject(body).has("tag_name") } catch (e: Exception) { false }

    /**
     * Descarga el APK a [target] (por un archivo temporal) y lo verifica: tamano y SHA-256 deben coincidir con lo publicado.
     * Si algo no cuadra se borra todo y se lanza [UpdateDownloadException]. [onProgress] va de 0 a 1.
     * [isCancelled] se consulta a cada bloque: al cancelar se borra lo descargado.
     */
    fun download(update: AvailableUpdate, target: java.io.File, isCancelled: () -> Boolean = { false }, onProgress: (Float) -> Unit = {}) {
        require(isTrustedDownloadUrl(update.apkUrl)) { "Enlace de descarga no permitido." }
        target.parentFile?.mkdirs()
        val temp = java.io.File(target.parentFile, target.name + ".part")
        temp.delete()
        val request = okhttp3.Request.Builder().url(update.apkUrl).header("User-Agent", "RMusic-Updater").build()
        try {
            http.newCall(request).execute().use { r ->
                if (!r.isSuccessful) throw UpdateDownloadException("El servidor respondió ${r.code}.")
                val body = r.body ?: throw UpdateDownloadException("La descarga llegó vacía.")
                val digest = java.security.MessageDigest.getInstance("SHA-256")
                var written = 0L
                body.byteStream().use { input ->
                    java.io.FileOutputStream(temp).use { out ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            if (isCancelled()) throw UpdateCancelledException()
                            val n = input.read(buffer); if (n < 0) break
                            if (n == 0) continue
                            out.write(buffer, 0, n); digest.update(buffer, 0, n); written += n
                            if (written > update.apkSizeBytes) throw UpdateDownloadException("El archivo es más grande de lo publicado.")
                            onProgress((written.toFloat() / update.apkSizeBytes).coerceIn(0f, 1f))
                        }
                    }
                }
                if (written != update.apkSizeBytes) throw UpdateDownloadException("La descarga quedó incompleta ($written de ${update.apkSizeBytes} bytes).")
                val actual = digest.digest().joinToString("") { "%02x".format(it) }
                if (!actual.equals(update.apkSha256, ignoreCase = true)) throw UpdateDownloadException("El archivo no coincide con el publicado (SHA-256 distinto). Se descartó.")
            }
            if (target.exists()) target.delete()
            if (!temp.renameTo(target)) throw UpdateDownloadException("No se pudo guardar el archivo descargado.")
            onProgress(1f)
        } catch (t: Throwable) {
            temp.delete(); target.delete()
            if (t is java.io.IOException && t !is UpdateDownloadException && t !is UpdateCancelledException) throw UpdateDownloadException("Se cortó la descarga: ${t.message ?: "error de red"}")
            throw t
        }
    }

    companion object {
        const val LATEST_RELEASE_URL = "https://api.github.com/repos/retumberodeveloper/RMusic/releases/latest"
    }
}

internal class UpdateDownloadException(message: String) : java.io.IOException(message)
internal class UpdateCancelledException : java.io.IOException("Descarga cancelada.")

/** Que se sabe de un APK (el descargado o el instalado) para decidir si se puede instalar encima. */
internal data class ApkIdentity(val packageName: String, val versionCode: Long, val certSha256: Set<String>)

/** Resultado de comprobar un APK descargado contra la app instalada. */
internal sealed class InstallCheck {
    object Ok : InstallCheck()
    data class Rejected(val reason: String) : InstallCheck()
}

/**
 * Regla para decidir si un APK descargado se puede instalar encima de la app actual. Es lo que Android exige de verdad, y se
 * comprueba ANTES de pedirle al usuario que confirme, para no llevarle a un error del sistema:
 *  - mismo paquete,
 *  - versionCode mayor (Android rechaza bajar de version),
 *  - al menos una firma en comun con la instalada (si no, Android lo rechaza y habria que desinstalar perdiendo los datos).
 * Si no se pudieron leer las firmas de alguno, se rechaza: nunca se asume que coinciden.
 */
internal fun checkInstallable(installed: ApkIdentity, downloaded: ApkIdentity?): InstallCheck = when {
    downloaded == null -> InstallCheck.Rejected("No se pudo leer el archivo descargado.")
    downloaded.packageName != installed.packageName -> InstallCheck.Rejected("El archivo es de otra aplicación.")
    downloaded.versionCode <= installed.versionCode -> InstallCheck.Rejected("El archivo no es más nuevo que la versión instalada.")
    installed.certSha256.isEmpty() || downloaded.certSha256.isEmpty() -> InstallCheck.Rejected("No se pudo comprobar la firma del archivo.")
    installed.certSha256.intersect(downloaded.certSha256).isEmpty() ->
        InstallCheck.Rejected("Está firmado con otra clave y Android no permite actualizar encima. No se instaló.")
    else -> InstallCheck.Ok
}
