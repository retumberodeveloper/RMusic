package com.onda.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Fija los parametros del modelo de separacion. El modelo uvr_mdx_voc_ft_fp32.tflite espera una entrada [1, 4, 3072, 256]
 * (n_fft 6144, hop 1024). Si alguien cambia una constante sin cambiar el modelo, la separacion saldria rota o con ruido
 * aunque todo compile; este test lo hace fallar a tiempo.
 */
class VocalModeloTest {
    private fun constante(nombre: String): Int {
        val f = Class.forName("com.onda.player.VocalStudioKt").getDeclaredField(nombre)
        f.isAccessible = true
        return f.getInt(null)
    }

    @Test fun losParametrosCoincidenConElModelo() {
        assertEquals(6144, constante("MDX_N_FFT"))
        assertEquals(3072, constante("MDX_DIM_F"))
        assertEquals(256, constante("MDX_DIM_T"))
        assertEquals(1024, constante("MDX_HOP"))
    }
    @Test fun elTensorSeAjustaALaMitadDelEspectro() {
        // el modelo omite el bin de Nyquist: dim_f debe ser exactamente n_fft / 2
        assertEquals(constante("MDX_N_FFT") / 2, constante("MDX_DIM_F"))
    }
    @Test fun elTrozoEsConsistenteConElHop() {
        assertEquals(constante("MDX_HOP") * (constante("MDX_DIM_T") - 1), MDX_CHUNK)
        assertTrue(MDX_CHUNK > 2 * MDX_TRIM)        // queda audio util tras recortar los bordes
        assertEquals(44_100, MDX_RATE)
    }
}
