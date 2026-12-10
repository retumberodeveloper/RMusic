package com.onda.player

import android.content.Intent
import android.net.Uri
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Lo que viaja al servicio en el Intent: debe llegar entero, y si falta algo imprescindible, se rechaza. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SeparationRequestTest {
    private val cancion = Track(42, "Mi cancion", "Mi artista", "Album", 3, 112_000, Uri.parse("content://media/external/audio/media/42"), "/x/42.mp3", 5, "Pop", 2020, 999)
    private fun intent() = Intent(RuntimeEnvironment.getApplication(), SeparationService::class.java)

    @Test fun unaCancionViajaEnteraEnElIntent() {
        val r = SeparationRequest.from(SeparationRequest.of(cancion).writeTo(intent()))!!
        assertEquals(42L, r.trackId); assertEquals("Mi cancion", r.title); assertEquals("Mi artista", r.artist)
        assertEquals("content://media/external/audio/media/42", r.uri); assertEquals(112_000L, r.durationMs)
    }
    @Test fun alReconstruirLaCancionConservaLoQueNecesitaElMotor() {
        val t = SeparationRequest.from(SeparationRequest.of(cancion).writeTo(intent()))!!.toTrack()
        assertEquals(cancion.uri, t.uri); assertEquals(cancion.title, t.title); assertEquals(cancion.durationMs, t.durationMs); assertEquals(cancion.id, t.id)
    }
    @Test fun unIntentSinUriSeRechaza() {
        assertNull(SeparationRequest.from(intent().putExtra("track_id", 1L).putExtra("title", "x")))
    }
    @Test fun unaUriEnBlancoSeRechaza() {
        assertNull(SeparationRequest.from(intent().putExtra("track_id", 1L).putExtra("uri", "   ")))
    }
    @Test fun unIntentSinIdSeRechaza() {
        assertNull(SeparationRequest.from(intent().putExtra("uri", "content://media/1")))
    }
    @Test fun unIntentVacioSeRechaza() = assertNull(SeparationRequest.from(intent()))

    @Test fun titulosConAcentosYEmojisViajanSinCambios() {
        val t = cancion.copy(title = "Canción ñandú 🎵 — remix", artist = "Ünïcode")
        val r = SeparationRequest.from(SeparationRequest.of(t).writeTo(intent()))!!
        assertEquals("Canción ñandú 🎵 — remix", r.title); assertEquals("Ünïcode", r.artist)
    }
    @Test fun elServicioEstaDeclaradoConElTipoCorrecto() {
        val app = RuntimeEnvironment.getApplication()
        val info = app.packageManager.getServiceInfo(android.content.ComponentName(app, SeparationService::class.java), 0)
        assertFalse("no debe estar expuesto a otras apps", info.exported)
        assertEquals(android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC, info.foregroundServiceType)
    }
    @Test fun laAppDeclaraElPermisoDelTipoDeServicio() {
        val app = RuntimeEnvironment.getApplication()
        val pedidos = app.packageManager.getPackageInfo(app.packageName, android.content.pm.PackageManager.GET_PERMISSIONS).requestedPermissions.orEmpty().toList()
        assertTrue("falta FOREGROUND_SERVICE_DATA_SYNC", "android.permission.FOREGROUND_SERVICE_DATA_SYNC" in pedidos)
        assertTrue("falta FOREGROUND_SERVICE", "android.permission.FOREGROUND_SERVICE" in pedidos)
        assertTrue("falta POST_NOTIFICATIONS", "android.permission.POST_NOTIFICATIONS" in pedidos)
    }
}
