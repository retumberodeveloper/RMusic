package com.onda.player

import android.net.Uri
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** El trabajo de separar de principio a fin, con una separacion simulada: el estado debe contar la verdad en cada paso. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SeparationRunnerTest {
    private val v = Uri.parse("content://media/v"); private val i = Uri.parse("content://media/i")
    @Before fun limpiar() = SeparationState.resetForTest()
    @org.junit.After fun dejarLimpio() = SeparationState.resetForTest()

    private class Falso(
        var internet: Boolean = true, var modelo: Boolean = true,
        val alDescargar: suspend ((Float) -> Unit) -> Unit = { it(1f) },
        val alSeparar: suspend ((Float, String) -> Unit) -> Pair<Uri, Uri>,
    ) : SeparationSteps {
        var descargado = false
        override fun hasInternet() = internet
        override fun modelInstalled() = modelo
        override suspend fun ensureModel(onProgress: (Float) -> Unit) { descargado = true; alDescargar(onProgress) }
        override suspend fun separate(onProgress: (Float, String) -> Unit) = alSeparar(onProgress)
    }
    private fun fase() = SeparationState.job!!.phase

    @Test fun separaYDejaLasDosPistasEnElEstado() = runBlocking {
        val r = runSeparation(1, "T", "A", Falso { it(0.5f, "mitad"); v to i })
        assertEquals(SeparationOutcome.Done, r)
        val d = fase() as SeparationPhase.Done
        assertEquals(v, d.vocalUri); assertEquals(i, d.instrumentalUri)
    }
    @Test fun elProgresoDeLaSeparacionVaDespuesDeLaDescarga() = runBlocking {
        val vistos = mutableListOf<Float>()
        runSeparation(1, "T", "A", Falso { cb -> cb(0f, "a"); vistos.add((fase() as SeparationPhase.Running).progress); cb(1f, "b"); vistos.add((fase() as SeparationPhase.Running).progress); v to i })
        assertEquals(MODEL_SHARE, vistos[0], 0.001f)         // la separacion empieza donde acaba la descarga
        assertEquals(1f, vistos[1], 0.001f)                  // y termina en el 100 %
    }
    @Test fun laDescargaOcupaElPrimerTramoDeLaBarra() = runBlocking {
        var enDescarga = -1f
        runSeparation(1, "T", "A", Falso(modelo = false, alDescargar = { cb -> cb(0.5f); enDescarga = (fase() as SeparationPhase.Running).progress; cb(1f) }, alSeparar = { v to i }))
        assertEquals(0.5f * MODEL_SHARE, enDescarga, 0.001f)
    }
    @Test fun sinModeloYSinInternetFallaConUnMensajeClaroYNoDescarga() = runBlocking {
        val f = Falso(internet = false, modelo = false) { v to i }
        val r = runSeparation(1, "T", "A", f)
        assertEquals(SeparationOutcome.Failed, r)
        assertTrue((fase() as SeparationPhase.Failed).message.startsWith("Sin conexión"))
        assertFalse(f.descargado)
    }
    @Test fun conModeloInstaladoNoNecesitaInternet() = runBlocking {
        val r = runSeparation(1, "T", "A", Falso(internet = false, modelo = true) { v to i })
        assertEquals(SeparationOutcome.Done, r)
    }
    @Test fun unErrorDelMotorQuedaComoFalloConSuMensaje() = runBlocking {
        val r = runSeparation(1, "T", "A", Falso { throw IllegalStateException("El modelo no coincide") })
        assertEquals(SeparationOutcome.Failed, r)
        assertEquals("El modelo no coincide", (fase() as SeparationPhase.Failed).message)
    }
    @Test fun unErrorSinMensajeDaUnTextoPorDefecto() = runBlocking {
        runSeparation(1, "T", "A", Falso { throw RuntimeException() })
        assertEquals("No se pudo separar esta canción.", (fase() as SeparationPhase.Failed).message)
    }
    @Test fun cancelarMarcaCanceladoYRelanzaLaCancelacion() {
        // Hilo propio y cerrado al terminar: no se toca Dispatchers.Default, que comparten las demas pruebas del proceso.
        val hilo = java.util.concurrent.Executors.newSingleThreadExecutor()
        try {
            runBlocking {
                val entro = CompletableDeferred<Unit>()
                var siguioTrasCancelar = false
                val tarea = launch(hilo.asCoroutineDispatcher()) {
                    runSeparation(1, "T", "A", Falso { entro.complete(Unit); awaitCancellation() })
                    siguioTrasCancelar = true          // si la cancelacion se traga, esta linea se ejecuta
                }
                entro.await(); tarea.cancelAndJoin()
                assertFalse("la cancelacion debe propagarse, no tragarse", siguioTrasCancelar)
                assertEquals("Cancelado.", (fase() as SeparationPhase.Failed).message)
            }
        } finally { hilo.shutdownNow() }
    }
    @Test fun sihayOtraEnMarchaDevuelveOcupadoSinTocarla() = runBlocking {
        SeparationState.begin(9, "Otra", "x")
        val r = runSeparation(1, "T", "A", Falso { v to i })
        assertEquals(SeparationOutcome.Busy, r)
        assertEquals(9L, SeparationState.job!!.trackId)
    }
    @Test fun elTrabajoSigueAunqueNadieMireLaPantalla() = runBlocking {
        // Nada de la pantalla participa: solo el estado. Al "volver" se lee el resultado.
        runSeparation(4, "T", "A", Falso { it(1f, "fin"); v to i })
        assertTrue(SeparationState.jobFor(4)!!.phase is SeparationPhase.Done)
    }
}
