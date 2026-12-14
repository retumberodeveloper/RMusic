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

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import java.io.File
import java.security.MessageDigest

/** La parte de Android: leer firmas, pedir el permiso e instalar. La decision de si se puede instalar esta en [checkInstallable]. */
internal object UpdateInstaller {
    private const val ACTION = "com.onda.player.UPDATE_INSTALL_RESULT"

    /** Version legible de la app instalada, leida del sistema (no de una constante que se pueda desfasar). */
    fun installedVersionName(context: Context): String =
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull().orEmpty().ifBlank { "0" }

    /** Carpeta propia de la app para los APK descargados (no necesita permisos de almacenamiento). */
    fun updatesDir(context: Context): File = File(context.cacheDir, "updates").apply { mkdirs() }

    /** Borra descargas anteriores: un APK de 22 MB no debe quedarse ocupando espacio. */
    fun cleanOld(context: Context, keep: String? = null) { updatesDir(context).listFiles()?.forEach { if (it.name != keep) runCatching { it.delete() } } }

    fun canInstall(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O || context.packageManager.canRequestPackageInstalls()

    /** Pantalla de Ajustes donde se concede "instalar aplicaciones desconocidas" a RMusic. */
    fun permissionIntent(context: Context): Intent =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** Lo que dice la app instalada: paquete, version y huellas de sus certificados. */
    fun installedIdentity(context: Context): ApkIdentity? = runCatching {
        identityOf(context, context.packageManager.getPackageInfo(context.packageName, signatureFlag()))
    }.getOrNull()

    /** Lo que dice el APK descargado, leido SIN instalarlo. Devuelve null si el archivo no es un APK valido. */
    fun archiveIdentity(context: Context, apk: File): ApkIdentity? = runCatching {
        val info = if (Build.VERSION.SDK_INT >= 33)
            context.packageManager.getPackageArchiveInfo(apk.absolutePath, PackageManager.PackageInfoFlags.of(signatureFlag().toLong()))
        else @Suppress("DEPRECATION") context.packageManager.getPackageArchiveInfo(apk.absolutePath, signatureFlag())
        info?.let { identityOf(context, it) }
    }.getOrNull()

    /** API 28+ usa SigningInfo; antes solo existe la lista de firmas (obsoleta pero es lo unico que hay en 26 y 27). */
    @Suppress("DEPRECATION")
    private fun signatureFlag(): Int =
        if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES

    @Suppress("DEPRECATION")
    private fun identityOf(context: Context, info: PackageInfo): ApkIdentity {
        val signatures = if (Build.VERSION.SDK_INT >= 28) {
            val s = info.signingInfo
            when {
                s == null -> emptyArray()
                s.hasMultipleSigners() -> s.apkContentsSigners
                else -> s.signingCertificateHistory
            }
        } else info.signatures
        val code = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
        return ApkIdentity(info.packageName, code, (signatures ?: emptyArray()).map { sha256Hex(it.toByteArray()) }.toSet())
    }

    private fun sha256Hex(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    /**
     * Instala [apk] encima de la app con una sesion de PackageInstaller. Android SIEMPRE pide al usuario que confirme: no se puede
     * ni se debe saltar. [onResult] recibe (exito, mensaje) cuando el sistema responde. Devuelve false si no se pudo ni empezar.
     */
    fun install(context: Context, apk: File, onResult: (Boolean, String) -> Unit): Boolean {
        val app = context.applicationContext
        val installer = app.packageManager.packageInstaller
        var sessionId = -1
        var receiver: BroadcastReceiver? = null
        return try {
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                setAppPackageName(app.packageName); setSize(apk.length())
            }
            sessionId = installer.createSession(params)
            val delivered = java.util.concurrent.atomic.AtomicBoolean(false)
            val r = object : BroadcastReceiver() {
                override fun onReceive(c: Context, intent: Intent) {
                    when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
                        PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                            // El sistema pide la confirmacion del usuario: se muestra su pantalla. El receptor sigue vivo
                            // hasta el resultado final.
                            @Suppress("DEPRECATION")
                            val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                            if (confirm != null) c.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        }
                        else -> {
                            runCatching { app.unregisterReceiver(this) }
                            if (delivered.compareAndSet(false, true))
                                onResult(status == PackageInstaller.STATUS_SUCCESS, friendlyMessage(status, intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()))
                        }
                    }
                }
            }
            receiver = r
            val filter = IntentFilter(ACTION)
            if (Build.VERSION.SDK_INT >= 33) app.registerReceiver(r, filter, Context.RECEIVER_NOT_EXPORTED) else app.registerReceiver(r, filter)
            installer.openSession(sessionId).use { session ->
                apk.inputStream().use { input -> session.openWrite("rmusic-update.apk", 0, apk.length()).use { out -> input.copyTo(out); session.fsync(out) } }
                // FLAG_MUTABLE es obligatorio: el sistema rellena el Intent con el estado y la pantalla de confirmacion.
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
                val pending = PendingIntent.getBroadcast(app, sessionId, Intent(ACTION).setPackage(app.packageName), flags)
                session.commit(pending.intentSender)
            }
            true
        } catch (e: Exception) {
            // Si algo falla antes de que el sistema responda, no se deja ni el receptor registrado ni la sesion abierta.
            receiver?.let { runCatching { app.unregisterReceiver(it) } }
            if (sessionId >= 0) runCatching { installer.abandonSession(sessionId) }
            false
        }
    }

    private fun friendlyMessage(status: Int, raw: String): String = when (status) {
        PackageInstaller.STATUS_SUCCESS -> "Actualizada."
        PackageInstaller.STATUS_FAILURE_ABORTED -> "Instalación cancelada."
        PackageInstaller.STATUS_FAILURE_CONFLICT -> "Android no permite actualizar encima: la firma no coincide con la instalada."
        PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> "Esta versión no es compatible con tu dispositivo."
        PackageInstaller.STATUS_FAILURE_STORAGE -> "No hay espacio suficiente para instalar."
        else -> raw.ifBlank { "No se pudo instalar (código $status)." }
    }
}
