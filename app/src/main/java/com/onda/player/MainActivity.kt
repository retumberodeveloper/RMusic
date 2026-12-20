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

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color as AColor
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat

class MainActivity : ComponentActivity() {
    private val vm: PlayerVM by viewModels()

    private val audioPerm =
        if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO
        else Manifest.permission.READ_EXTERNAL_STORAGE

    private val pickTree = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            try {
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            } catch (e: SecurityException) { }
            vm.addExternalFolder(uri)
        }
    }

    /** Diálogo oficial del sistema para aprobar el borrado de canciones. */
    private val deleteLauncher = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        vm.onDeleteResult(r.resultCode == RESULT_OK)
    }

    private var granted by mutableStateOf(false)
    private var blocked by mutableStateOf(false)

    private val request = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        granted = hasAudio()
        blocked = !granted && !shouldShowRequestPermissionRationale(audioPerm)
        if (granted) vm.loadLibrary()
    }

    private fun hasAudio() =
        ContextCompat.checkSelfPermission(this, audioPerm) == PackageManager.PERMISSION_GRANTED

    private fun ask() {
        if (hasAudio()) {
            granted = true
            vm.loadLibrary()
            return
        }
        val list = mutableListOf(audioPerm)
        if (Build.VERSION.SDK_INT >= 33) list.add(Manifest.permission.POST_NOTIFICATIONS)
        request.launch(list.toTypedArray())
    }

    private fun openSettings() {
        startActivity(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))
        )
    }

    private fun updateMotion() {
        AppSettings.systemMotion =
            Settings.Global.getFloat(contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) != 0f
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppSettings.init(this)
        Idioma.cargar()
        AppLog.init(this)
        CloudAuth.init(this)
        CloudQueue.load(this)
        Covers.measureScreen(this)
        Fx.init(this)
        LyricStyles.init(this)
        updateMotion()
        RefreshRate.detect(this)
        RefreshRate.apply(this, AppSettings.refreshHz)
        Perf.start(this)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(AColor.TRANSPARENT),
        )
        granted = hasAudio()
        setContent {
            val root = androidx.compose.ui.platform.LocalView.current
            SideEffect {
                RefreshRate.bind(this@MainActivity, root)
                if (AppSettings.keepScreenOn) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
            val dark = when (AppSettings.theme) { 1 -> true; 2 -> false; else -> isSystemInDarkTheme() }
            SideEffect {
                enableEdgeToEdge(
                    statusBarStyle = if (dark) SystemBarStyle.dark(AColor.TRANSPARENT) else SystemBarStyle.light(AColor.TRANSPARENT, AColor.TRANSPARENT),
                    navigationBarStyle = if (dark) SystemBarStyle.dark(AColor.TRANSPARENT) else SystemBarStyle.light(AColor.TRANSPARENT, AColor.TRANSPARENT),
                )
            }
            // Cuando el VM pide permiso de borrado, se lanza el diálogo del sistema una sola vez.
            val req = vm.deleteRequest
            LaunchedEffect(req) {
                if (req != null) {
                    try { deleteLauncher.launch(androidx.activity.result.IntentSenderRequest.Builder(req).build()) }
                    catch (e: Exception) { vm.onDeleteResult(false) }
                }
            }
            val hzPref = AppSettings.refreshHz
            LaunchedEffect(hzPref) { RefreshRate.apply(this@MainActivity, hzPref); RefreshRate.applyPolicy(); RefreshRate.setMotion(false) }
            OndaTheme(dark) {
                val seenPrefs = remember { getSharedPreferences("onda_ui", 0) }
                // Si el permiso ya está concedido (o ya pasó por la bienvenida), no se vuelve a mostrar.
                var welcome by remember { mutableStateOf(!granted && !seenPrefs.getBoolean("welcome_done", false)) }
                Box(Modifier.fillMaxSize()) {
                    MainScreen(vm, granted, blocked, onAsk = ::ask, onPermSettings = ::openSettings, onExit = { vm.stopAll(); finishAffinity() }, onAddFolder = { pickTree.launch(null) })
                    AnimatedVisibility(welcome, exit = fadeOut() + scaleOut(targetScale = 1.05f)) {
                        Welcome(granted) {
                            seenPrefs.edit().putBoolean("welcome_done", true).apply()
                            ask()
                            welcome = false
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
    }

    override fun onPause() {
        // En segundo plano no se mide nada ni se mantiene la CPU alta.
        Perf.unwatch()
        super.onPause()
    }

    override fun onStart() {
        super.onStart()
        AppForeground.set(true)
    }

    override fun onStop() {
        vm.saveSession()
        // En segundo plano solo suena la música: se cortan miniaturas, mediciones y espectro.
        AppForeground.set(false)
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        updateMotion()
        Perf.watchFrames(RefreshRate.current(this))
        RefreshRate.detect(this)
        RefreshRate.apply(this, AppSettings.refreshHz)
        granted = hasAudio()
        // Al volver a la app no se relee todo siempre: solo si aún no se cargó o pasó un buen rato (MediaStore avisa si hay cambios).
        if (granted) vm.reloadIfStale()
    }
}
