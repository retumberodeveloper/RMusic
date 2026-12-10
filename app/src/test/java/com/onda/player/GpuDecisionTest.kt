package com.onda.player

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.sin

/** Cuando fiarse de la GPU y cuando volver al procesador: la rama que no se puede probar con TFLite en el sandbox. */
class GpuDecisionTest {
    private val cpu = FloatArray(3_000) { (sin(it * 0.013) * 0.05).toFloat() }

    @Test fun siLaGpuNoPudoEjecutarSeSigueConElProcesador() {
        assertEquals(GpuChunkAction.FallBackToCpu, decideGpuChunk(gpuRan = false, alreadyVerified = false))
        assertEquals(GpuChunkAction.FallBackToCpu, decideGpuChunk(gpuRan = false, alreadyVerified = true))
    }
    @Test fun yaVerificadaSeUsaSinComparar() {
        assertEquals(GpuChunkAction.UseGpu, decideGpuChunk(gpuRan = true, alreadyVerified = true))
    }
    @Test fun laPrimeraVezSeComparaConLaCpu() {
        assertEquals(GpuChunkAction.CompareWithCpu, decideGpuChunk(gpuRan = true, alreadyVerified = false))
    }
    @Test fun unaGpuQueCoincideQuedaVerificada() {
        assertEquals(1, gpuVerdictAfterCompare(cpu.copyOf(), cpu))
    }
    @Test fun unaGpuQueDevuelveCerosSeDescarta() {
        assertEquals(-1, gpuVerdictAfterCompare(FloatArray(cpu.size), cpu))
    }
    @Test fun unaGpuConNaNSeDescarta() {
        val g = cpu.copyOf(); g[3] = Float.NaN
        assertEquals(-1, gpuVerdictAfterCompare(g, cpu))
    }
    @Test fun unaGpuConRuidoSeDescarta() {
        val r = java.util.Random(3)
        assertEquals(-1, gpuVerdictAfterCompare(FloatArray(cpu.size) { (r.nextGaussian() * 0.05).toFloat() }, cpu))
    }
    @Test fun elRuidoNormalDeMediaPrecisionNoLaDescarta() {
        val g = FloatArray(cpu.size) { cpu[it] * (1f + if (it % 2 == 0) 0.003f else -0.003f) }
        assertEquals(1, gpuVerdictAfterCompare(g, cpu))
    }
    @Test fun elVeredictoSoloPuedeSerUnoOMenosUno() {
        assertTrue(gpuVerdictAfterCompare(cpu.copyOf(), cpu) in listOf(1, -1))
        assertTrue(gpuVerdictAfterCompare(FloatArray(5), cpu) in listOf(1, -1))
    }
}
