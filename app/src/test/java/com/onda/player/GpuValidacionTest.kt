package com.onda.player

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.sin

/** La GPU solo se usa si su salida se parece a la de la CPU: una GPU que falla en silencio no debe pasar. */
class GpuValidacionTest {
    private val cpu = FloatArray(5_000) { (sin(it * 0.013) * 0.05).toFloat() }

    @Test fun unaSalidaIgualPasa() = assertTrue(gpuOutputMatchesCpu(cpu.copyOf(), cpu))

    @Test fun elRuidoDeMediaPrecisionPasa() {
        val gpu = FloatArray(cpu.size) { cpu[it] * (1f + if (it % 2 == 0) 0.004f else -0.004f) }
        assertTrue(gpuOutputMatchesCpu(gpu, cpu))
    }
    @Test fun todoCerosNoPasa() = assertFalse(gpuOutputMatchesCpu(FloatArray(cpu.size), cpu))

    @Test fun conNaNNoPasa() {
        val gpu = cpu.copyOf(); gpu[100] = Float.NaN
        assertFalse(gpuOutputMatchesCpu(gpu, cpu))
    }
    @Test fun conInfinitoNoPasa() {
        val gpu = cpu.copyOf(); gpu[7] = Float.POSITIVE_INFINITY
        assertFalse(gpuOutputMatchesCpu(gpu, cpu))
    }
    @Test fun ruidoAleatorioNoPasa() {
        val r = java.util.Random(1)
        assertFalse(gpuOutputMatchesCpu(FloatArray(cpu.size) { (r.nextGaussian() * 0.05).toFloat() }, cpu))
    }
    @Test fun unaSalidaMuyAtenuadaNoPasa() {
        assertFalse(gpuOutputMatchesCpu(FloatArray(cpu.size) { cpu[it] * 0.5f }, cpu))
    }
    @Test fun tamanosDistintosNoPasan() {
        assertFalse(gpuOutputMatchesCpu(FloatArray(10), cpu))
        assertFalse(gpuOutputMatchesCpu(FloatArray(0), FloatArray(0)))
    }
    @Test fun silencioContraSilencioPasa() {
        assertTrue(gpuOutputMatchesCpu(FloatArray(100), FloatArray(100)))
    }
    @Test fun silencioEsperadoPeroLaGpuDaRuidoNoPasa() {
        assertFalse(gpuOutputMatchesCpu(FloatArray(100) { 0.1f }, FloatArray(100)))
    }
}
