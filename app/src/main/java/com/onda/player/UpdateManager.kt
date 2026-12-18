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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit

/** Lo que se le dice al usuario tras pulsar "Buscar actualizaciones". */
internal sealed class ManualCheckResult {
    data class Found(val version: String) : ManualCheckResult()
    data class UpToDate(val installed: String) : ManualCheckResult()
    data class Failed(val reason: String) : ManualCheckResult()
}

/** En que punto esta la actualizacion. La burbuja y el dialogo solo leen esto. */
internal sealed class UpdateState {
    object Idle : UpdateState()
    object Checking : UpdateState()
    data class Available(val update: AvailableUpdate) : UpdateState()
    data class Downloading(val update: AvailableUpdate, val progress: Float) : UpdateState()
    data class Ready(val update: AvailableUpdate, val file: File) : UpdateState()
    data class Installing(val update: AvailableUpdate) : UpdateState()
    data class Failed(val update: AvailableUpdate?, val message: String) : UpdateState()
}

/**
 * Coordina buscar, descargar e instalar. Vive en un ambito propio de la aplicacion, no en el del dialogo: si el usuario cierra el
 * dialogo con la descarga empezada, la descarga sigue y la burbuja muestra el progreso.
 */
internal object UpdateManager {
    var state: UpdateState by mutableStateOf(UpdateState.Idle); private set
    /** Se pide el aviso (el dialogo) solo si es true; "Descargar mas tarde" lo apaga hasta la proxima ocasion. */
    var promptVisible: Boolean by mutableStateOf(false); private set
    /** Resultado de la ultima comprobacion pedida a mano, para mostrarlo en Ajustes. null = no se ha pedido o se esta buscando. */
    var manualResult: ManualCheckResult? by mutableStateOf(null); private set

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null
    @Volatile private var cancelled = false
    /** Solo para pruebas: sustituye la direccion de GitHub por un servidor local. */
    @Volatile internal var latestUrlOverride: String? = null
    private val http: OkHttpClient by lazy {
        OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).followRedirects(true).followSslRedirects(true).build()
    }

    /** Hay algo que ofrecer o en curso: la burbuja se muestra. */
    val hasBubble: Boolean get() = state !is UpdateState.Idle && state !is UpdateState.Checking && !(state is UpdateState.Failed && (state as UpdateState.Failed).update == null)

    /**
     * Busca una version nueva. Sin [force] respeta el intervalo (una vez cada 6 h) para no agotar el limite de GitHub. No hace nada
     * si ya hay una descarga o instalacion en marcha.
     */
    fun check(context: Context, force: Boolean = false) {
        val app = context.applicationContext
        // Una comprobacion nunca pisa un estado ya en curso: ni una descarga empezada, ni una lista para instalar, ni una oferta que el
        // usuario ya vio. Solo se parte de Idle, o de un fallo cuando se pide a mano.
        when (state) {
            is UpdateState.Downloading, is UpdateState.Installing, is UpdateState.Checking, is UpdateState.Ready, is UpdateState.Available -> return
            is UpdateState.Failed -> if (!force) return
            UpdateState.Idle -> {}
        }
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        if (!shouldCheckNow(prefs.getLong(K_LAST_CHECK, 0L), now, force)) return
        state = UpdateState.Checking
        job = scope.launch {
            val installed = UpdateInstaller.installedVersionName(app)
            val result = withContext(Dispatchers.IO) { UpdateClient(http, latestUrlOverride ?: UpdateClient.LATEST_RELEASE_URL).check(installed) }
            when (result) {
                is UpdateCheck.Available -> {
                    prefs.edit().putLong(K_LAST_CHECK, now).apply()
                    val u = result.update
                    state = UpdateState.Available(u)
                    promptVisible = force || shouldShowPrompt(u, prefs.getString(K_DISMISSED_VERSION, null), prefs.getLong(K_DISMISSED_AT, 0L), now)
                    if (force) manualResult = ManualCheckResult.Found(u.version)
                }
                is UpdateCheck.UpToDate -> { prefs.edit().putLong(K_LAST_CHECK, now).apply(); state = UpdateState.Idle; if (force) manualResult = ManualCheckResult.UpToDate(installed) }
                // Un fallo de red NO cuenta como comprobacion hecha: se vuelve a intentar la proxima vez. Si el usuario lo pidio a
                // mano se le dice; si fue automatico no se molesta.
                is UpdateCheck.Failed -> { state = if (force) UpdateState.Failed(null, result.reason) else UpdateState.Idle; if (force) manualResult = ManualCheckResult.Failed(result.reason) }
            }
        }
    }

    /**
     * Busqueda pedida por el usuario: ignora el intervalo de 6 h (si no, tras una comprobacion reciente que dijo "al dia" no se
     * volveria a mirar GitHub aunque hubiera salido una version nueva) y deja el resultado en [manualResult].
     */
    fun checkNow(context: Context) {
        when (val s = state) {
            is UpdateState.Checking -> return
            // Ya hay una oferta (por ejemplo tras "Descargar mas tarde"): no hace falta volver a preguntar, solo mostrarla otra vez.
            is UpdateState.Available -> { manualResult = ManualCheckResult.Found(s.update.version); promptVisible = true; return }
            // Descargando, descargada o instalando: ya esta en marcha. Se dice cual es y se abre su aviso.
            is UpdateState.Downloading -> { manualResult = ManualCheckResult.Found(s.update.version); promptVisible = true; return }
            is UpdateState.Ready -> { manualResult = ManualCheckResult.Found(s.update.version); promptVisible = true; return }
            is UpdateState.Installing -> { manualResult = ManualCheckResult.Found(s.update.version); return }
            else -> {}
        }
        manualResult = null
        check(context, force = true)
    }

    fun clearManualResult() { manualResult = null }

    /** "Descargar mas tarde": se cierra el dialogo y la burbuja sigue ahi. No vuelve a saltar durante 24 h para esa version. */
    fun postpone(context: Context) {
        val u = (state as? UpdateState.Available)?.update ?: (state as? UpdateState.Failed)?.update
        promptVisible = false
        if (u != null) context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(K_DISMISSED_VERSION, u.version).putLong(K_DISMISSED_AT, System.currentTimeMillis()).apply()
    }

    /** Toca la burbuja: se vuelve a abrir el dialogo. */
    fun showPrompt() { if (hasBubble) promptVisible = true }
    fun dismissFailure() { if (state is UpdateState.Failed) { state = UpdateState.Idle; promptVisible = false } }

    /** Descarga el APK dentro de la app y lo verifica. Si ya esta descargado y verificado, pasa directo a [UpdateState.Ready]. */
    fun download(context: Context) {
        val app = context.applicationContext
        val u = when (val s = state) { is UpdateState.Available -> s.update; is UpdateState.Failed -> s.update ?: return; else -> return }
        cancelled = false
        val target = File(UpdateInstaller.updatesDir(app), "RMusic-${u.version}.apk")
        // Reintento tras una instalacion cancelada: si el archivo sigue ahi y su huella coincide, se reutiliza sin bajar 22 MB otra vez.
        if (target.isFile && target.length() == u.apkSizeBytes && sha256Of(target).equals(u.apkSha256, ignoreCase = true) &&
            checkInstallable(UpdateInstaller.installedIdentity(app) ?: ApkIdentity("", 0, emptySet()), UpdateInstaller.archiveIdentity(app, target)) is InstallCheck.Ok) {
            state = UpdateState.Ready(u, target); return
        }
        state = UpdateState.Downloading(u, 0f)
        job = scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    UpdateInstaller.cleanOld(app, keep = target.name)
                    UpdateClient(http).download(u, target, isCancelled = { cancelled || !scope.isActive }) { p ->
                        val cur = state
                        if (cur is UpdateState.Downloading) state = UpdateState.Downloading(u, p)
                    }
                }
                // Tras bajarlo y comprobar el SHA-256, se comprueba lo que Android exigira: mismo paquete, version mayor y misma firma.
                val check = withContext(Dispatchers.IO) { checkInstallable(UpdateInstaller.installedIdentity(app) ?: ApkIdentity("", 0, emptySet()), UpdateInstaller.archiveIdentity(app, target)) }
                state = when (check) {
                    is InstallCheck.Ok -> UpdateState.Ready(u, target)
                    is InstallCheck.Rejected -> { target.delete(); UpdateState.Failed(u, check.reason) }
                }
            } catch (e: UpdateCancelledException) {
                state = UpdateState.Available(u)
            } catch (e: Exception) {
                target.delete()
                state = UpdateState.Failed(u, (e.message ?: "No se pudo descargar.").let { if (e is UpdateDownloadException) it else "No se pudo descargar: $it" })
            }
        }
    }

    fun cancelDownload() { cancelled = true }

    private fun sha256Of(f: File): String {
        val d = java.security.MessageDigest.getInstance("SHA-256")
        f.inputStream().use { i -> val b = ByteArray(64 * 1024); while (true) { val n = i.read(b); if (n < 0) break; d.update(b, 0, n) } }
        return d.digest().joinToString("") { "%02x".format(it) }
    }

    /** Instala el APK ya descargado. Si falta el permiso de "instalar aplicaciones desconocidas" devuelve false para pedirlo. */
    fun install(context: Context): Boolean {
        val s = state as? UpdateState.Ready ?: return true
        val app = context.applicationContext
        if (!UpdateInstaller.canInstall(app)) return false
        state = UpdateState.Installing(s.update)
        val started = UpdateInstaller.install(app, s.file) { ok, message ->
            // Si el usuario cancela o falla, se vuelve a poder reintentar desde la burbuja sin bajar otra vez el archivo.
            // Si falla o el usuario cancela, el archivo (ya verificado) se conserva: se puede reintentar sin volver a descargar.
            state = if (ok) UpdateState.Idle else UpdateState.Failed(s.update, message)
        }
        if (!started) state = UpdateState.Failed(s.update, "No se pudo iniciar la instalación.")
        return true
    }

    /** Solo para pruebas: cancela lo que este en marcha y espera a que termine, para no dejar tareas escribiendo en el estado. */
    internal fun stopAllForTest() {
        cancelled = true
        val j = job; job = null
        if (j != null) kotlinx.coroutines.runBlocking { j.cancelAndJoin() }
        cancelled = false
    }

    /** Solo para pruebas de interfaz: fija el estado sin red. */
    internal fun setStateForTest(newState: UpdateState, prompt: Boolean) { state = newState; promptVisible = prompt }

    private const val PREFS = "rmusic_update"
    private const val K_LAST_CHECK = "last_check"
    private const val K_DISMISSED_VERSION = "dismissed_version"
    private const val K_DISMISSED_AT = "dismissed_at"
}
