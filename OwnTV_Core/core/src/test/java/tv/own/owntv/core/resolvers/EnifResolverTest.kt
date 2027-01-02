package tv.own.owntv.core.resolvers

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Enif: parse do esquema e barreira de duração (sem rede). */
class EnifResolverTest {

    @Test
    fun parseEnifComDuracao() {
        val p = EnifResolver.parse("enif://a6_OCnL4_NA?dur=1302")
        assertEquals("a6_OCnL4_NA", p?.id)
        assertEquals(1302L, p?.durEsperada)
    }

    @Test
    fun parseRascunhoAntigo() {
        val p = EnifResolver.parse("fantomas://youtube/kxE8PrNDmQU")
        assertEquals("kxE8PrNDmQU", p?.id)
        assertNull(p?.durEsperada)
    }

    @Test
    fun dailymotionNaoEDaqui() {
        assertNull(EnifResolver.parse("fantomas://dailymotion/x123abc"))
        assertNull(EnifResolver.parse("enif://"))
        assertNull(EnifResolver.parse("https://example.com/watch?v=a6_OCnL4_NA"))
    }

    @Test
    fun compilacaoBarraEpisodioNormalPassa() {
        // Amostra real: compilacao 78:40 no lugar de episodio ~22 min.
        assertTrue(EnifResolver.duracaoDivergente(4720, 1320))
        // Abertura cortada / creditos: dentro da margem.
        assertFalse(EnifResolver.duracaoDivergente(1302, 1320))
        assertFalse(EnifResolver.duracaoDivergente(3006, 3000))
        // Curto demais tambem diverge (trailer no lugar do episodio).
        assertTrue(EnifResolver.duracaoDivergente(180, 1320))
    }
}
