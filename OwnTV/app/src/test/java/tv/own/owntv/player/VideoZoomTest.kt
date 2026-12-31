package tv.own.owntv.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Caixa cover do vídeo vertical em tela em pé (microdrama). */
class VideoZoomTest {

    @Test
    fun `vertical 9x16 em tela 20x9 cobre a altura sem faixa`() {
        val (w, h) = coverBox(aspect = 9f / 16f, containerW = 360f, containerH = 800f)
        assertEquals(800f, h, 0.01f)
        assertTrue(w >= 360f)
        assertEquals(800f * 9f / 16f, w, 0.01f)
    }

    @Test
    fun `aspecto igual ao conteiner nao corta nada`() {
        val (w, h) = coverBox(aspect = 0.5f, containerW = 360f, containerH = 720f)
        assertEquals(360f, w, 0.01f)
        assertEquals(720f, h, 0.01f)
    }

    @Test
    fun `video mais largo que o conteiner cobre a largura`() {
        val (w, h) = coverBox(aspect = 16f / 9f, containerW = 360f, containerH = 800f)
        assertEquals(800f, h, 0.01f)
        assertTrue(w > 360f)
    }
}
