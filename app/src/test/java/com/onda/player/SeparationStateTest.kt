package com.onda.player

import android.net.Uri
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** El estado que sobrevive a salir de la pantalla: solo un trabajo, y ningun mensaje tardio lo estropea. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SeparationStateTest {
    private val v = Uri.parse("content://media/v"); private val i = Uri.parse("content://media/i")
    @Before fun limpiar() = SeparationState.resetForTest()
    @org.junit.After fun dejarLimpio() = SeparationState.resetForTest()

    @Test fun alPrincipioNoHayNada() {
        assertNull(SeparationState.job); assertFalse(SeparationState.isRunning)
    }
    @Test fun alEmpezarQuedaEnMarchaAlCeroPorCiento() {
        assertTrue(SeparationState.begin(7, "Tema", "Artista"))
        val p = SeparationState.job!!.phase as SeparationPhase.Running
        assertEquals(0f, p.progress, 0f)
        assertTrue(SeparationState.isRunning)
    }
    @Test fun noSePuedenSepararDosAlaVez() {
        assertTrue(SeparationState.begin(1, "A", "x"))
        assertFalse(SeparationState.begin(2, "B", "y"))
        assertEquals(1L, SeparationState.job!!.trackId)         // el primero sigue intacto
    }
    @Test fun elProgresoSeActualizaYSeAcotaEntreCeroYUno() {
        SeparationState.begin(1, "A", "x")
        SeparationState.progress(0.42f, "Separando…")
        assertEquals(0.42f, (SeparationState.job!!.phase as SeparationPhase.Running).progress, 0f)
        SeparationState.progress(7f, "x"); assertEquals(1f, (SeparationState.job!!.phase as SeparationPhase.Running).progress, 0f)
        SeparationState.progress(-3f, "x"); assertEquals(0f, (SeparationState.job!!.phase as SeparationPhase.Running).progress, 0f)
    }
    @Test fun elMensajeSeConserva() {
        SeparationState.begin(1, "A", "x"); SeparationState.progress(0.5f, "Separando con GPU… 50%")
        assertEquals("Separando con GPU… 50%", (SeparationState.job!!.phase as SeparationPhase.Running).message)
    }
    @Test fun alVolverALaHojaSeVeElTrabajoDeEsaCancion() {
        SeparationState.begin(5, "A", "x"); SeparationState.progress(0.6f, "m")
        assertNotNull(SeparationState.jobFor(5))
        assertNull(SeparationState.jobFor(99))                   // otra cancion: no se mezcla
    }
    @Test fun terminarGuardaLasDosPistas() {
        SeparationState.begin(1, "A", "x"); SeparationState.finish(v, i)
        val d = SeparationState.job!!.phase as SeparationPhase.Done
        assertEquals(v, d.vocalUri); assertEquals(i, d.instrumentalUri)
        assertFalse(SeparationState.isRunning)
    }
    @Test fun unProgresoTardioNoResucitaUnTrabajoTerminado() {
        SeparationState.begin(1, "A", "x"); SeparationState.finish(v, i)
        SeparationState.progress(0.3f, "tarde")
        assertTrue(SeparationState.job!!.phase is SeparationPhase.Done)
    }
    @Test fun unProgresoTardioNoPisaUnaCancelacion() {
        SeparationState.begin(1, "A", "x"); SeparationState.fail("Cancelado.")
        SeparationState.progress(0.9f, "tarde")
        assertEquals("Cancelado.", (SeparationState.job!!.phase as SeparationPhase.Failed).message)
    }
    @Test fun sinTrabajoLosCambiosNoHacenNada() {
        SeparationState.progress(0.5f, "x"); SeparationState.finish(v, i); SeparationState.fail("x")
        assertNull(SeparationState.job)
    }
    @Test fun tras_un_error_se_puede_empezar_otra() {
        SeparationState.begin(1, "A", "x"); SeparationState.fail("Sin conexion")
        assertTrue(SeparationState.begin(2, "B", "y"))
        assertEquals(2L, SeparationState.job!!.trackId)
    }
    @Test fun tras_terminar_se_puede_empezar_otra() {
        SeparationState.begin(1, "A", "x"); SeparationState.finish(v, i)
        assertTrue(SeparationState.begin(2, "B", "y"))
    }
    @Test fun clearQuitaElTrabajo() {
        SeparationState.begin(1, "A", "x"); SeparationState.clear()
        assertNull(SeparationState.job); assertFalse(SeparationState.isRunning)
    }
}
