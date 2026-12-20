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

import android.content.Intent
import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.content.SharedPreferences
import android.media.audiofx.AudioEffect
import android.media.audiofx.LoudnessEnhancer
import android.media.audiofx.Virtualizer
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.Player
import kotlin.math.ln
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val SoftwareAudioFxConfigFrequencies = listOf(31, 62, 125, 250, 500, 1_000, 2_000, 4_000, 8_000, 16_000)

/** Ecualizador y efectos aplicados al audio real (sesión de ExoPlayer). Todo se guarda. */
object Fx {
    private var virt: Virtualizer? = null
    private var loud: LoudnessEnhancer? = null
    private var replayGainMb: Int = 0
    private var prefs: SharedPreferences? = null
    private var appCtx: Context? = null
    private var audioManager: AudioManager? = null
    private var deviceCallback: AudioDeviceCallback? = null
    private var activeProfile = "speaker"
    @Volatile private var bitPerfectMode = false
    var profileName by mutableStateOf("Altavoz del teléfono"); private set
    var deviceProfilesEnabled by mutableStateOf(false); private set
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Preajustes guardados por el usuario (Room): nombre -> ganancias en mB por banda. */
    val customPresets = mutableStateMapOf<String, List<Int>>()

    @Volatile @JvmField var balanceRaw = 0f
    @Volatile @JvmField var stereoWidthRaw = 0f
    @Volatile @JvmField var reverbPresetRaw = 0
    @Volatile @JvmField var reverbIntensityRaw = 0.75f
    @Volatile @JvmField var hrtfIntensityRaw = 0f
    @Volatile @JvmField var hrtfWidthDegreesRaw = 60f
    @Volatile @JvmField var audio8dIntensityRaw = 0f
    @Volatile @JvmField var audio8dEnabledRaw = false
    /** Quitavoz en vivo, 0..1 (0 = apagado). El procesador de audio lo lee en su hilo. */
    @Volatile @JvmField var vocalRemoveRaw = 0f
    /** Limitador de picos: encendido y techo en dBFS (-6..0). El hilo de audio los lee sin bloquear. */
    @Volatile @JvmField var limiterOnRaw = true
    @Volatile @JvmField var limiterCeilingRaw = -0.3f

    var ready by mutableStateOf(false); private set
    var sessionId by mutableIntStateOf(0); private set
    var dolbyAtmosDetected by mutableStateOf(false); private set
    var hrtfAvailable by mutableStateOf(false); private set
    var hrtfEnabled by mutableStateOf(false); private set
    var hrtfIntensity by mutableIntStateOf(70); private set
    var hrtfWidthDegrees by mutableIntStateOf(60); private set
    var audio8dEnabled by mutableStateOf(false); private set
    /** Intensidad del quitavoz en vivo, 0..100 (para la interfaz). */
    var vocalRemove by mutableStateOf(0); private set
    /** Limitador de picos encendido (por defecto sí: sin él el EQ y los efectos distorsionan). */
    var limiterOn by mutableStateOf(true); private set
    /** Techo del limitador en décimas de dB (-60..0, o sea -6.0 a 0.0 dBFS). */
    var limiterCeiling by mutableIntStateOf(-3); private set
    var audio8dIntensity by mutableIntStateOf(75); private set
    private var lastHrtfPlatformState = false
    val hrtfActive: Boolean get() = hrtfAvailable &&
        ((hrtfEnabled && hrtfIntensity > 0) || (audio8dEnabled && audio8dIntensity > 0))
    var eqAvail by mutableStateOf(true); private set
    var bassAvail by mutableStateOf(true); private set
    var virtAvail by mutableStateOf(true); private set
    var revAvail by mutableStateOf(true); private set
    var loudAvail by mutableStateOf(true); private set

    var eqOn by mutableStateOf(false); private set
    var presetName by mutableStateOf("Normal"); private set
    var freqs by mutableStateOf(SoftwareAudioFxConfigFrequencies); private set
    var minL by mutableIntStateOf(-1500); private set
    var maxL by mutableIntStateOf(1500); private set
    val levels = mutableStateListOf(0, 0, 0, 0, 0, 0, 0, 0, 0, 0)
    @Volatile internal var softwareFxConfig: SoftwareAudioFxConfig = SoftwareAudioFxConfig.OFF
        private set
    private var softwareFxGeneration = 0

    var toneBass by mutableIntStateOf(0); private set      // dB, -10..10
    var toneTreble by mutableIntStateOf(0); private set    // dB, -10..10
    var bassStr by mutableIntStateOf(0); private set       // 0..1000
    var virtStr by mutableIntStateOf(0); private set       // 0..1000
    var revIdx by mutableIntStateOf(0); private set
    var reverbIntensity by mutableIntStateOf(75); private set // 0..100, intensidad real del DSP
    var loudGain by mutableIntStateOf(0); private set      // mB, 0..1500
    var balance by mutableFloatStateOf(0f); private set    // -1..1
    var stereoWidth by mutableIntStateOf(0); private set  // 0..100, expansión M/S real

    val revNames = listOf("Desactivada", "Sala pequeña", "Sala mediana", "Sala grande", "Auditorio", "Plato")

    val presetNames = listOf("Normal", "Rock", "Pop", "Jazz", "Clásica", "Electrónica", "Hip-Hop", "Bass", "Vocal", "Personalizado")

    // Curvas en dB sobre 10 bandas de referencia: 31, 62, 125, 250, 500, 1k, 2k, 4k, 8k, 16k Hz
    private val curves = mapOf(
        "Normal" to floatArrayOf(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f),
        "Rock" to floatArrayOf(5f, 4f, 3f, 1f, -1f, -1f, 1f, 3f, 4f, 5f),
        "Pop" to floatArrayOf(-1f, 2f, 4f, 5f, 3f, 0f, -1f, -1f, -2f, -2f),
        "Jazz" to floatArrayOf(4f, 3f, 1f, 2f, -2f, -2f, 0f, 1f, 3f, 4f),
        "Clásica" to floatArrayOf(5f, 4f, 3f, 2f, -1f, -1f, 0f, 2f, 3f, 4f),
        "Electrónica" to floatArrayOf(5f, 4f, 1f, 0f, -2f, 2f, 1f, 1f, 4f, 5f),
        "Hip-Hop" to floatArrayOf(5f, 4f, 1f, 3f, -1f, -1f, 1f, -1f, 2f, 3f),
        "Bass" to floatArrayOf(7f, 6f, 5f, 3f, 1f, 0f, 0f, 0f, 0f, 0f),
        "Vocal" to floatArrayOf(-2f, -3f, -3f, 1f, 3f, 3f, 3f, 2f, 0f, -1f),
    )

    private fun sample(c: FloatArray, f: Int): Float {
        val idx = (ln(f.coerceAtLeast(20) / 31.25) / ln(2.0)).toFloat().coerceIn(0f, 9f)
        val i = idx.toInt().coerceAtMost(8)
        val fr = idx - i
        return c[i] * (1 - fr) + c[i + 1] * fr
    }

    fun init(ctx: Context) {
        if (prefs != null) return
        val p = ctx.applicationContext.getSharedPreferences("onda_fx", 0)
        prefs = p
        appCtx = ctx.applicationContext
        audioManager = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        hrtfAvailable = HrtfMeasuredData.load(ctx.applicationContext)
        deviceProfilesEnabled = p.getBoolean("device_profiles", false)
        if (deviceCallback == null) {
            val callback = object : AudioDeviceCallback() {
                override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) { refreshDeviceProfile() }
                override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) { refreshDeviceProfile() }
            }
            deviceCallback = callback
            try { audioManager?.registerAudioDeviceCallback(callback, Handler(Looper.getMainLooper())) } catch (_: Exception) { }
        }
        io.launch {
            val list = OndaDb.get(ctx.applicationContext).dao().eqPresets()
            withContext(Dispatchers.Main) {
                customPresets.clear()
                list.forEach { e -> customPresets[e.name] = e.levels.split(",").mapNotNull { it.toIntOrNull() } }
            }
        }
        eqOn = p.getBoolean("eqOn", false)
        bassStr = p.getInt("bass", 0); virtStr = p.getInt("virt", 0)
        revIdx = p.getInt("rev", 0).coerceIn(0, revNames.lastIndex)
        reverbIntensity = p.getInt("reverb_intensity", 75).coerceIn(0, 100); reverbIntensityRaw = reverbIntensity / 100f
        loudGain = p.getInt("loud", 0)
        toneBass = p.getInt("toneB", 0); toneTreble = p.getInt("toneT", 0)
        balance = p.getFloat("bal", 0f); balanceRaw = balance
        stereoWidth = p.getInt("stereo_width", 0).coerceIn(0, 100); stereoWidthRaw = stereoWidth / 100f
        reverbPresetRaw = revIdx
        hrtfEnabled = p.getBoolean("hrtf_enabled", false) && hrtfAvailable
        hrtfIntensity = p.getInt("hrtf_intensity", 70).coerceIn(0, 100)
        hrtfWidthDegrees = p.getInt("hrtf_width", 60).coerceIn(30, 120)
        hrtfIntensityRaw = if (hrtfEnabled) hrtfIntensity / 100f else 0f
        hrtfWidthDegreesRaw = hrtfWidthDegrees.toFloat()
        audio8dEnabled = p.getBoolean("audio8d_enabled", false)
        vocalRemove = p.getInt("vocal_remove", 0).coerceIn(0, 100); vocalRemoveRaw = vocalRemove / 100f
        limiterOn = p.getBoolean("limiter_on", true)
        limiterCeiling = p.getInt("limiter_ceiling", -3).coerceIn(-60, 0)
        limiterOnRaw = limiterOn
        limiterCeilingRaw = limiterCeiling / 10f
        audio8dIntensity = p.getInt("audio8d_intensity", 75).coerceIn(0, 100)
        sync8dRuntime()
        lastHrtfPlatformState = hrtfActive
        presetName = p.getString("preset", "Normal") ?: "Normal"
        p.getString("lv", null)?.split(",")?.mapNotNull { it.toIntOrNull() }
            ?.takeIf { it.isNotEmpty() }?.let { saved ->
                levels.clear(); levels.addAll(normalizeEqBandLevels(saved, minL, maxL))
            }
        ensureTenBands()
        activeProfile = detectProfile()
        profileName = profileLabel(activeProfile)
        if (deviceProfilesEnabled) loadProfile(activeProfile) else saveProfile(activeProfile)
        apply()
    }

    /** Vuelve a leer la configuración después de restaurar una copia de seguridad. */
    fun reload(ctx: Context) {
        prefs = null
        init(ctx.applicationContext)
    }

    private fun save() {
        prefs?.edit()
            ?.putBoolean("eqOn", eqOn)?.putInt("bass", bassStr)?.putInt("virt", virtStr)
            ?.putInt("rev", revIdx)?.putInt("reverb_intensity", reverbIntensity)?.putInt("loud", loudGain)?.putInt("toneB", toneBass)
            ?.putInt("toneT", toneTreble)?.putFloat("bal", balance)?.putInt("stereo_width", stereoWidth)?.putString("preset", presetName)
            ?.putString("lv", levels.joinToString(","))
            ?.putBoolean("hrtf_enabled", hrtfEnabled)?.putInt("hrtf_intensity", hrtfIntensity)
            ?.putInt("hrtf_width", hrtfWidthDegrees)
            ?.putBoolean("audio8d_enabled", audio8dEnabled)?.putInt("audio8d_intensity", audio8dIntensity)
            ?.putInt("vocal_remove", vocalRemove)
            ?.putBoolean("limiter_on", limiterOn)
            ?.putInt("limiter_ceiling", limiterCeiling)
            ?.apply()
        if (deviceProfilesEnabled) saveProfile(activeProfile)
    }

    private fun detectDolbyEffect() {
        dolbyAtmosDetected = runCatching {
            AudioEffect.queryEffects()?.any { descriptor ->
                val identity = "${descriptor.name} ${descriptor.implementor}"
                identity.contains("dolby", ignoreCase = true) || identity.contains("dax", ignoreCase = true)
            } == true
        }.getOrDefault(false)
    }

    /** Abre el panel OEM de efectos para esta sesión. Solo el fabricante puede exponer Dolby Atmos real. */
    fun deviceEffectControlIntent(): Intent? {
        val activeSession = sessionId
        if (activeSession <= 0) return null
        return Intent(AudioEffect.ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL)
            .putExtra(AudioEffect.EXTRA_AUDIO_SESSION, activeSession)
            .putExtra(AudioEffect.EXTRA_CONTENT_TYPE, AudioEffect.CONTENT_TYPE_MUSIC)
    }

    fun setBitPerfectMode(enabled: Boolean) {
        if (bitPerfectMode == enabled) return
        bitPerfectMode = enabled
        apply()
    }

    fun attach(session: Int) {
        release()
        sessionId = session
        detectDolbyEffect()
        // El ecualizador y Bass Boost son DSP de RMusic dentro del AudioProcessor.
        // Solo se conserva el virtualizador opcional y el LoudnessEnhancer del sistema.
        eqAvail = true
        bassAvail = true
        if (session > 0) {
            try { virt = Virtualizer(0, session); virtAvail = true } catch (_: Exception) { virt = null; virtAvail = false }
            try { loud = LoudnessEnhancer(session); loudAvail = true } catch (_: Exception) { loud = null; loudAvail = false }
        } else {
            virt = null; loud = null
            virtAvail = false; loudAvail = false
        }
        revAvail = true
        ready = session > 0
        publishSoftwareFx()
        apply()
        if (!deviceProfilesEnabled) return
        val next = detectProfile()
        if (next == activeProfile) return
        saveProfile(activeProfile)
        activeProfile = next
        profileName = profileLabel(next)
        loadProfile(next)
    }

    fun release() {
        try { virt?.release() } catch (_: Exception) { }
        try { loud?.release() } catch (_: Exception) { }
        virt = null; loud = null
        ready = false
        sessionId = 0
        dolbyAtmosDetected = false
        publishSoftwareFx()
    }

    /** Mantiene UI, preferencias y procesador sincronizados con diez bandas exactas. */
    private fun ensureTenBands() {
        if (levels.size == EQ_BAND_COUNT) return
        val normalized = normalizeEqBandLevels(levels.toList(), minL, maxL)
        levels.clear()
        levels.addAll(normalized)
    }

    private fun fillFromCurve(name: String) {
        ensureTenBands()
        val c = curves[name] ?: return
        for (i in levels.indices) levels[i] = (sample(c, freqs.getOrElse(i) { 1000 }) * 100).toInt().coerceIn(minL, maxL)
    }

    private fun effective(i: Int): Int {
        val n = levels.size
        val pos = if (n <= 1) 0f else i / (n - 1f)
        val lowW = (1f - 2f * pos).coerceAtLeast(0f)
        val highW = (2f * pos - 1f).coerceAtLeast(0f)
        val base = levels.getOrElse(i) { 0 }
        return (base + toneBass * 100 * lowW + toneTreble * 100 * highW).toInt().coerceIn(minL, maxL)
    }

    fun setReplayGainDb(db: Float) {
        replayGainMb = (db * 100f).toInt().coerceIn(-3000, 1200)
        apply()
    }

    fun refreshReplayGain() = apply()

    @JvmName("apply_setDeviceProfilesEnabled")
    fun setDeviceProfilesEnabled(enabled: Boolean) {
        if (deviceProfilesEnabled == enabled) return
        if (deviceProfilesEnabled) saveProfile(activeProfile)
        deviceProfilesEnabled = enabled
        prefs?.edit()?.putBoolean("device_profiles", enabled)?.apply()
        if (enabled) {
            activeProfile = detectProfile()
            loadProfile(activeProfile)
        } else {
            // La configuración que se está oyendo pasa a ser la configuración general.
            save()
        }
    }

    private fun refreshDeviceProfile() {
        if (!deviceProfilesEnabled) return
        val next = detectProfile()
        if (next == activeProfile) return
        saveProfile(activeProfile)
        activeProfile = next
        profileName = profileLabel(next)
        loadProfile(next)
    }

    private fun detectProfile(): String {
        val devices = try { audioManager?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)?.toList().orEmpty() } catch (_: Exception) { emptyList() }
        val bluetooth = devices.any { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP } ||
            (Build.VERSION.SDK_INT >= 31 && devices.any {
                it.type == AudioDeviceInfo.TYPE_BLE_HEADSET || it.type == AudioDeviceInfo.TYPE_BLE_SPEAKER
            })
        val hdmi = devices.any { it.type == AudioDeviceInfo.TYPE_HDMI } ||
            (devices.any { it.type == AudioDeviceInfo.TYPE_HDMI_ARC }) ||
            (Build.VERSION.SDK_INT >= 31 && devices.any { it.type == AudioDeviceInfo.TYPE_HDMI_EARC })
        return when {
            bluetooth -> "bluetooth"
            devices.any { it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES || it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET } -> "wired"
            devices.any { it.type == AudioDeviceInfo.TYPE_USB_HEADSET || it.type == AudioDeviceInfo.TYPE_USB_DEVICE } -> "usb"
            hdmi -> "hdmi"
            else -> "speaker"
        }
    }

    private fun profileLabel(key: String): String = when (key) {
        "bluetooth" -> "Bluetooth"
        "wired" -> "Auriculares con cable"
        "usb" -> "USB Audio"
        "hdmi" -> "HDMI"
        else -> "Altavoz del teléfono"
    }

    private fun saveProfile(key: String) {
        val p = prefs ?: return
        p.edit()
            .putBoolean("profile_${key}_eqOn", eqOn)
            .putString("profile_${key}_preset", presetName)
            .putString("profile_${key}_levels", levels.joinToString(","))
            .putInt("profile_${key}_bass", bassStr)
            .putInt("profile_${key}_virt", virtStr)
            .putInt("profile_${key}_rev", revIdx)
            .putInt("profile_${key}_reverb_intensity", reverbIntensity)
            .putInt("profile_${key}_loud", loudGain)
            .putInt("profile_${key}_toneB", toneBass)
            .putInt("profile_${key}_toneT", toneTreble)
            .putFloat("profile_${key}_bal", balance)
            .putInt("profile_${key}_stereo_width", stereoWidth)
            .putBoolean("profile_${key}_hrtf_enabled", hrtfEnabled)
            .putInt("profile_${key}_hrtf_intensity", hrtfIntensity)
            .putInt("profile_${key}_hrtf_width", hrtfWidthDegrees)
            .putBoolean("profile_${key}_audio8d_enabled", audio8dEnabled)
            .putInt("profile_${key}_audio8d_intensity", audio8dIntensity)
            .apply()
    }

    private fun loadProfile(key: String) {
        val p = prefs ?: return
        if (!p.contains("profile_${key}_levels")) {
            profileName = profileLabel(key)
            saveProfile(key)
            return
        }
        eqOn = p.getBoolean("profile_${key}_eqOn", false)
        presetName = p.getString("profile_${key}_preset", "Normal") ?: "Normal"
        // Perfiles antiguos podían guardar una cantidad distinta de bandas (p. ej. 5).
        // El DSP y la UI actual trabajan SIEMPRE con diez bandas; restaurar una lista
        // corta hacía que publishSoftwareFx() indexara fuera de rango al abrir/usar EQ.
        p.getString("profile_${key}_levels", null)
            ?.split(",")
            ?.mapNotNull { it.toIntOrNull() }
            ?.let { saved ->
                levels.clear()
                levels.addAll(normalizeEqBandLevels(saved, minL, maxL))
            }
        ensureTenBands()
        bassStr = p.getInt("profile_${key}_bass", 0)
        virtStr = p.getInt("profile_${key}_virt", 0)
        revIdx = p.getInt("profile_${key}_rev", 0).coerceIn(0, revNames.lastIndex)
        reverbIntensity = p.getInt("profile_${key}_reverb_intensity", 75).coerceIn(0, 100)
        loudGain = p.getInt("profile_${key}_loud", 0)
        toneBass = p.getInt("profile_${key}_toneB", 0)
        toneTreble = p.getInt("profile_${key}_toneT", 0)
        balance = p.getFloat("profile_${key}_bal", 0f)
        balanceRaw = balance
        stereoWidth = p.getInt("profile_${key}_stereo_width", 0).coerceIn(0, 100)
        stereoWidthRaw = stereoWidth / 100f
        hrtfEnabled = p.getBoolean("profile_${key}_hrtf_enabled", false) && hrtfAvailable
        hrtfIntensity = p.getInt("profile_${key}_hrtf_intensity", 70).coerceIn(0, 100)
        hrtfWidthDegrees = p.getInt("profile_${key}_hrtf_width", 60).coerceIn(30, 120)
        hrtfIntensityRaw = if (hrtfEnabled) hrtfIntensity / 100f else 0f
        hrtfWidthDegreesRaw = hrtfWidthDegrees.toFloat()
        audio8dEnabled = p.getBoolean("profile_${key}_audio8d_enabled", false)
        audio8dIntensity = p.getInt("profile_${key}_audio8d_intensity", 75).coerceIn(0, 100)
        sync8dRuntime()
        reverbPresetRaw = revIdx
        profileName = profileLabel(key)
        apply()
        save()
    }

    private fun publishSoftwareFx() {
        ensureTenBands()
        val enabled = eqOn || toneBass != 0 || toneTreble != 0
        val gains = FloatArray(EQ_BAND_COUNT) { i -> if (enabled) effective(i) / 100f else 0f }
        val bassDb = (bassStr / 1000f) * 9f
        softwareFxGeneration++
        softwareFxConfig = SoftwareAudioFxConfig(softwareFxGeneration, enabled, gains, bassDb)
    }

    private fun apply() {
        publishSoftwareFx()
        // Evita encadenar el virtualizador OEM con el HRTF medido: dos spatializers
        // seguidos suelen colorear la fase y producir una imagen sonora inestable.
        try { virt?.let { v -> v.setEnabled(!bitPerfectMode && virtStr > 0 && !hrtfActive); if (virtStr > 0) v.setStrength(virtStr.toShort()) } } catch (x: Exception) { }
        reverbPresetRaw = revIdx
        reverbIntensityRaw = reverbIntensity / 100f
        stereoWidthRaw = stereoWidth / 100f
        syncHrtfRuntime()
        try {
            loud?.let { l ->
                val replay = if (!bitPerfectMode && AppSettings.replayGainEnabled) replayGainMb else 0
                val total = if (bitPerfectMode) 0 else (loudGain + replay).coerceIn(-9000, 1500)
                l.setTargetGain(total)
                l.setEnabled(!bitPerfectMode && total != 0)
            }
        } catch (x: Exception) { }
    }

    @JvmName("applyEqOnFx")

    fun setEqOn(v: Boolean) { eqOn = v; apply(); save() }

    fun setLevel(i: Int, mb: Int) {
        ensureTenBands()
        if (i !in 0 until EQ_BAND_COUNT) return
        levels[i] = mb.coerceIn(minL, maxL)
        presetName = "Personalizado"; eqOn = true
        apply(); save()
    }

    fun setPreset(name: String) {
        ensureTenBands()
        presetName = name
        val custom = customPresets[name]
        if (custom != null) {
            for (i in levels.indices) levels[i] = custom.getOrElse(i) { 0 }.coerceIn(minL, maxL)
            eqOn = true
        } else if (name != "Personalizado") { fillFromCurve(name); eqOn = true }
        apply(); save()
    }

    /** Guarda las ganancias actuales como preajuste propio (persistente). */
    fun saveCustomPreset(name: String) {
        val n = name.trim()
        if (n.isEmpty() || n in presetNames) return
        val lv = levels.toList()
        customPresets[n] = lv
        presetName = n
        val ctx = appCtx ?: return
        io.launch { OndaDb.get(ctx).dao().saveEq(EqPresetEntity(n, lv.joinToString(","))) }
        save()
    }

    fun deleteCustomPreset(name: String) {
        if (customPresets.remove(name) == null) return
        if (presetName == name) presetName = "Personalizado"
        val ctx = appCtx ?: return
        io.launch { OndaDb.get(ctx).dao().deleteEq(name) }
        save()
    }

    fun resetEq() {
        presetName = "Normal"; fillFromCurve("Normal")
        toneBass = 0; toneTreble = 0
        apply(); save()
    }

    fun setBass(v: Int) { bassStr = v.coerceIn(0, 1000); apply(); save() }
    fun setVirt(v: Int) { virtStr = v; apply(); save() }
    fun setReverb(i: Int) { revIdx = i.coerceIn(0, revNames.lastIndex); reverbPresetRaw = revIdx; apply(); save() }
    @JvmName("applyReverbIntensity")
    fun setReverbIntensity(v: Int) { reverbIntensity = v.coerceIn(0, 100); reverbIntensityRaw = reverbIntensity / 100f; save() }
    @JvmName("applyVocalRemove")
    fun setVocalRemove(v: Int) {
        vocalRemove = v.coerceIn(0, 100); vocalRemoveRaw = vocalRemove / 100f
        if (vocalRemove > 0) lastVocalRemove = vocalRemove
        save()
    }
    /** Ultima intensidad no nula del quitavoz: el boton del reproductor vuelve a ella al encenderlo. */
    private var lastVocalRemove = 85
    val vocalRemoveOn: Boolean get() = vocalRemove > 0
    /** Enciende (a la ultima intensidad usada) o apaga el quitavoz; el valor elegido en el deslizador no se pierde. */
    fun toggleVocalRemove() = setVocalRemove(if (vocalRemove > 0) 0 else lastVocalRemove)
    @JvmName("applyLimiterOn")
    fun setLimiterOn(on: Boolean) { limiterOn = on; limiterOnRaw = on; save() }

    /** Techo en décimas de dB (-60..0). */
    @JvmName("applyLimiterCeiling")
    fun setLimiterCeiling(tenths: Int) {
        limiterCeiling = tenths.coerceIn(-60, 0)
        limiterCeilingRaw = limiterCeiling / 10f
        save()
    }

    @JvmName("applyStereoWidth")
    fun setStereoWidth(v: Int) { stereoWidth = v.coerceIn(0, 100); stereoWidthRaw = stereoWidth / 100f; save() }
    @JvmName("applyHrtfEnabled")
    fun setHrtfEnabled(enabled: Boolean) {
        hrtfEnabled = enabled && hrtfAvailable
        syncHrtfRuntime()
        save()
    }
    @JvmName("applyHrtfIntensity")
    fun setHrtfIntensity(value: Int) {
        hrtfIntensity = value.coerceIn(0, 100)
        syncHrtfRuntime()
        save()
    }
    @JvmName("applyHrtfWidthDegrees")
    fun setHrtfWidthDegrees(value: Int) {
        hrtfWidthDegrees = value.coerceIn(30, 120)
        hrtfWidthDegreesRaw = hrtfWidthDegrees.toFloat()
        save()
    }


    @JvmName("applyAudio8dEnabled")
    fun setAudio8dEnabled(enabled: Boolean) { audio8dEnabled = enabled && hrtfAvailable; syncHrtfRuntime(); save() }
    @JvmName("applyAudio8dIntensity")
    fun setAudio8dIntensity(value: Int) { audio8dIntensity = value.coerceIn(0, 100); syncHrtfRuntime(); save() }
    private fun sync8dRuntime() {
        audio8dEnabledRaw = audio8dEnabled && audio8dIntensity > 0 && hrtfAvailable
        audio8dIntensityRaw = if (audio8dEnabledRaw) audio8dIntensity / 100f else 0f
    }

    private fun syncHrtfRuntime() {
        hrtfIntensityRaw = if (hrtfAvailable && hrtfEnabled) hrtfIntensity / 100f else 0f
        hrtfWidthDegreesRaw = hrtfWidthDegrees.toFloat()
        sync8dRuntime()
        val active = hrtfActive
        try { virt?.setEnabled(virtStr > 0 && !active) } catch (_: Exception) { }
        if (active != lastHrtfPlatformState) {
            lastHrtfPlatformState = active
            PlaybackService.setHrtfContentSpatialized(active)
        }
    }
    fun setLoud(v: Int) { loudGain = v; apply(); save() }
    @JvmName("applyToneBass")
    fun setToneBass(v: Int) { toneBass = v; apply(); save() }
    @JvmName("applyToneTreble")
    fun setToneTreble(v: Int) { toneTreble = v; apply(); save() }
    @JvmName("applyBalance")
    fun setBalance(v: Float) { balance = v; balanceRaw = v; save() }

    fun resetAll() {
        resetEq()
        eqOn = false; bassStr = 0; virtStr = 0; revIdx = 0; loudGain = 0
        balance = 0f; balanceRaw = 0f; stereoWidth = 0; stereoWidthRaw = 0f; reverbPresetRaw = 0
        reverbIntensity = 75; reverbIntensityRaw = 0.75f
        hrtfEnabled = false; hrtfIntensity = 70; hrtfWidthDegrees = 60
        hrtfIntensityRaw = 0f; hrtfWidthDegreesRaw = 60f; lastHrtfPlatformState = false
        audio8dEnabled = false; audio8dIntensity = 75; sync8dRuntime()
        vocalRemove = 0; vocalRemoveRaw = 0f
        PlaybackService.setHrtfContentSpatialized(false)
        apply(); save()
    }
}

/** Temporizador de apagado con pausa por tiempo o al terminar la pista, y fundido opcional. */
object SleepTimer {
    var player: Player? = null
    var endAt by mutableLongStateOf(0L); private set
    var modeLabel by mutableStateOf(""); private set
    var fadeOutSeconds by mutableIntStateOf(0); private set
    @Volatile var audioGain: Float = 1f; private set
    private val handler = Handler(Looper.getMainLooper())
    private var fadeOutMs = 0L

    private val tick = object : Runnable {
        override fun run() {
            val deadline = endAt
            if (deadline <= 0L) return
            val remaining = (deadline - System.currentTimeMillis()).coerceAtLeast(0L)
            if (remaining == 0L) {
                audioGain = 1f
                player?.pause()
                clearState()
                return
            }
            if (fadeOutMs > 0L && remaining <= fadeOutMs) {
                audioGain = (remaining.toFloat() / fadeOutMs.toFloat()).coerceIn(0f, 1f)
                handler.postDelayed(this, 250L)
            } else {
                audioGain = 1f
                val untilNextStage = if (fadeOutMs > 0L) remaining - fadeOutMs else remaining
                handler.postDelayed(this, minOf(1_000L, untilNextStage.coerceAtLeast(250L)))
            }
        }
    }

    fun start(minutes: Int, fadeSeconds: Int = 0) {
        val safeMinutes = minutes.coerceIn(1, 24 * 60)
        schedule(safeMinutes * 60_000L, "Temporizador", fadeSeconds)
    }

    /** Programa la pausa al final de la canción actual. Devuelve false si no hay duración válida. */
    fun startAtCurrentTrackEnd(fadeSeconds: Int = 0): Boolean {
        val activePlayer = player ?: return false
        val duration = activePlayer.duration
        if (duration <= 0L || duration == androidx.media3.common.C.TIME_UNSET) return false
        val speed = activePlayer.playbackParameters.speed.coerceAtLeast(0.25f)
        val remaining = ((duration - activePlayer.currentPosition).coerceAtLeast(0L) / speed).toLong()
        if (remaining < 1_000L) return false
        schedule(remaining, "Al terminar la canción actual", fadeSeconds)
        return true
    }

    private fun schedule(durationMs: Long, label: String, fadeSeconds: Int) {
        cancel()
        audioGain = 1f
        fadeOutSeconds = fadeSeconds.coerceIn(0, 60)
        fadeOutMs = minOf(durationMs, fadeOutSeconds * 1_000L)
        modeLabel = label
        endAt = System.currentTimeMillis() + durationMs.coerceAtLeast(1_000L)
        handler.removeCallbacks(tick)
        handler.post(tick)
    }

    fun cancel() {
        handler.removeCallbacks(tick)
        audioGain = 1f
        clearState()
    }

    private fun clearState() {
        audioGain = 1f
        endAt = 0L
        modeLabel = ""
        fadeOutSeconds = 0
        fadeOutMs = 0L
    }
}
