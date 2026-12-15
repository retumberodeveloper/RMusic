package com.onda.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UltraPlanTest {
    private val MB = 1024L * 1024

    @Test fun conPocaMemoria_noUsaMasTrabajadoresDeLosQueCaben() {
        val p = chooseUltraPlan(cores = 8, availableBytes = 900 * MB, gpuAllowed = false)   // 900-700 = 200 MB -> 1 trabajador
        assertEquals(1, p.cpuWorkers)
    }

    @Test fun sinMemoriaSuficiente_sigueHabiendoUnTrabajadorMinimo_oNinguno() {
        val p = chooseUltraPlan(cores = 8, availableBytes = 500 * MB, gpuAllowed = false)
        assertTrue(p.cpuWorkers <= 1)
        assertTrue(p.maxInFlight >= 1)
    }

    @Test fun nuncaSuperaElTopeDuro_aunqueSobreMemoriaYNucleos() {
        val p = chooseUltraPlan(cores = 16, availableBytes = 16_000 * MB, gpuAllowed = true)
        assertTrue(p.cpuWorkers + (if (p.useGpu) 1 else 0) <= MAX_WORKERS)
    }

    @Test fun dejaUnNucleoLibre() {
        val p = chooseUltraPlan(cores = 4, availableBytes = 8_000 * MB, gpuAllowed = false)
        assertEquals(3, p.cpuWorkers)
    }

    @Test fun conGpu_seAnadeUnTrabajadorDeGpuSoloSiHayMemoria() {
        assertTrue(chooseUltraPlan(8, 3_000 * MB, true).useGpu)
        assertFalse(chooseUltraPlan(8, 3_000 * MB, false).useGpu)
        assertFalse(chooseUltraPlan(8, 600 * MB, true).useGpu)
    }

    @Test fun loQueSeUsaNuncaExcedeLaMemoriaDisponibleMenosLaReserva() {
        for (mem in longArrayOf(800, 1_000, 1_500, 2_500, 4_000, 8_000)) for (cores in intArrayOf(2, 4, 6, 8, 12)) for (gpu in booleanArrayOf(true, false)) {
            val p = chooseUltraPlan(cores, mem * MB, gpu)
            val workers = p.cpuWorkers + (if (p.useGpu) 1 else 0)
            if (workers >= 1 && mem * MB - RESERVE_BYTES >= BYTES_PER_WORKER)
                assertTrue("mem=$mem cores=$cores gpu=$gpu usa $workers", workers * BYTES_PER_WORKER <= mem * MB - RESERVE_BYTES)
        }
    }

    @Test fun losHilosPorTrabajadorNoSuperanLosNucleos() {
        for (cores in intArrayOf(2, 4, 6, 8, 12)) { val p = chooseUltraPlan(cores, 8_000 * MB, true)
            assertTrue(p.cpuWorkers * p.threadsPerCpuWorker <= cores + p.cpuWorkers) }
    }

    // --- Limite por el monton de la aplicacion (el fallo real: OutOfMemoryError con 256 MB de monton y mucha RAM libre) ---

    @Test fun conMuchaRamPeroMontonDe256MB_noPideTodosLosTrabajadores() {
        // Un telefono con 6 GB libres pero con el monton de 256 MB de Android, ya con 60 MB usados por la app.
        val p = chooseUltraPlan(cores = 8, availableBytes = 6_000 * MB, gpuAllowed = false, heapFreeBytes = (256 - 60) * MB)
        val workers = p.cpuWorkers + (if (p.useGpu) 1 else 0)
        assertTrue("trabajadores=$workers", workers in 1..3)
        assertTrue("el separador pide ${workers * HEAP_BYTES_PER_WORKER / MB} MB y quedan ${(196 * MB - workers * HEAP_BYTES_PER_WORKER) / MB} MB",
            196 * MB - workers * HEAP_BYTES_PER_WORKER >= HEAP_RESERVE_BYTES)
    }

    @Test fun elMontonNuncaSeSuperaParaNingunaCombinacion() {
        for (heapMb in intArrayOf(64, 96, 128, 160, 192, 256, 384, 512, 1024)) for (cores in intArrayOf(2, 4, 8, 12)) for (gpu in booleanArrayOf(false, true)) {
            val p = chooseUltraPlan(cores, 8_000 * MB, gpu, heapFreeBytes = heapMb * MB)
            val workers = p.cpuWorkers + (if (p.useGpu) 1 else 0)
            // Siempre se arranca al menos uno (el minimo del modo normal); por encima de uno, debe caber con la reserva.
            if (workers > 1) assertTrue("heap=$heapMb cores=$cores gpu=$gpu trabajadores=$workers", workers * HEAP_BYTES_PER_WORKER + HEAP_RESERVE_BYTES <= heapMb * MB)
        }
    }

    @Test fun conPocoMonton_caeAUnSoloTrabajador() {
        val p = chooseUltraPlan(cores = 8, availableBytes = 8_000 * MB, gpuAllowed = true, heapFreeBytes = 100 * MB)
        assertTrue(p.cpuWorkers + (if (p.useGpu) 1 else 0) <= 1)
    }

    @Test fun masMontonNuncaDaMenosTrabajadores() {
        var anterior = 0
        for (heapMb in 64..1024 step 16) {
            val p = chooseUltraPlan(8, 8_000 * MB, false, heapFreeBytes = heapMb * MB)
            val w = p.cpuWorkers + (if (p.useGpu) 1 else 0)
            assertTrue("heap=$heapMb: $w < $anterior", w >= anterior); anterior = w
        }
    }

    @Test fun sinDatoDeMonton_secomportaComoAntes() {
        val antes = chooseUltraPlan(8, 3_000 * MB, false)
        val ahora = chooseUltraPlan(8, 3_000 * MB, false, heapFreeBytes = Long.MAX_VALUE)
        assertEquals(antes, ahora)
    }
}

class UltraSupportTest {
    private val GB = 1024L * 1024 * 1024
    private fun ok(r: UltraSupport) = r is UltraSupport.Supported
    private fun why(r: UltraSupport) = (r as UltraSupport.Unsupported).reason

    @Test fun gamaBaja_noEsCompatible_yDiceElMotivo() {
        // 2 GB, 4 nucleos, marcado como poca RAM: el caso tipico de gama de entrada.
        val r = checkUltraSupport(2 * GB, 4, true, 128)
        assertFalse(ok(r)); assertTrue(why(r).contains("poca memoria"))
    }

    @Test fun unTelefonoDe3GbNominales_conRamReportadaAlgoMenor_cuentaComoCompatibleSiTieneNucleos() {
        // Android suele reportar ~2,7-2,9 GB en un telefono de "3 GB".
        assertTrue(ok(checkUltraSupport((2.8 * GB).toLong(), 8, false, 256)))
    }

    @Test fun gamaMediaAltaYAlta_sonCompatibles() {
        assertTrue(ok(checkUltraSupport(4 * GB, 8, false, 256)))
        assertTrue(ok(checkUltraSupport(8 * GB, 8, false, 512)))
        assertTrue(ok(checkUltraSupport(12 * GB, 8, false, 512)))
    }

    @Test fun cadaCriterioPorSiSolo_descarta() {
        assertFalse(ok(checkUltraSupport(2 * GB, 8, false, 256)))      // poca RAM
        assertFalse(ok(checkUltraSupport(6 * GB, 4, false, 256)))      // pocos nucleos
        assertFalse(ok(checkUltraSupport(6 * GB, 8, false, 128)))      // poca memoria por app
        assertFalse(ok(checkUltraSupport(6 * GB, 8, true, 256)))       // marca de Android
    }

    @Test fun elMotivoCitaElDatoConcreto() {
        assertTrue(why(checkUltraSupport((1.5 * GB).toLong(), 8, false, 256)).contains("1,5") || why(checkUltraSupport((1.5 * GB).toLong(), 8, false, 256)).contains("1.5"))
        assertTrue(why(checkUltraSupport(6 * GB, 4, false, 256)).contains("4 núcleos"))
    }

    @Test fun losLimitesExactos() {
        assertTrue(ok(checkUltraSupport(ULTRA_MIN_RAM_BYTES, ULTRA_MIN_CORES, false, ULTRA_MIN_MEMORY_CLASS_MB)))
        assertFalse(ok(checkUltraSupport(ULTRA_MIN_RAM_BYTES - 1, ULTRA_MIN_CORES, false, ULTRA_MIN_MEMORY_CLASS_MB)))
        assertFalse(ok(checkUltraSupport(ULTRA_MIN_RAM_BYTES, ULTRA_MIN_CORES - 1, false, ULTRA_MIN_MEMORY_CLASS_MB)))
        assertFalse(ok(checkUltraSupport(ULTRA_MIN_RAM_BYTES, ULTRA_MIN_CORES, false, ULTRA_MIN_MEMORY_CLASS_MB - 1)))
    }
}
