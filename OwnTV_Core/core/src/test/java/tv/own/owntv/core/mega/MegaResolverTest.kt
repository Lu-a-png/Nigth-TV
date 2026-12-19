package tv.own.owntv.core.mega

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MegaResolverTest {

    @Test
    fun `parse mega url`() {
        assertEquals("87271" to "dub", MegaResolver.parse("mega://87271"))
        assertEquals("87271" to "dub", MegaResolver.parse("mega://87271?audio=dub"))
        assertEquals("87271" to "leg", MegaResolver.parse("mega://87271?audio=leg"))
        assertEquals("168" to "dub", MegaResolver.parse("mega://168?audio=outro"))
        assertNull(MegaResolver.parse("https://exemplo.com/filme.mp4"))
        assertNull(MegaResolver.parse("mega://abc"))
    }

    @Test
    fun `codigos dos embeds com amp escapado`() {
        val codigos = MegaResolver.parseCodigos("mixdrop=abc123&amp;byse=def&amp;doodstream=hide")
        assertEquals("abc123", codigos["mixdrop"])
        assertEquals("def", codigos["byse"])
        assertEquals("hide", codigos["doodstream"])
    }

    @Test
    fun `desempacota packer e acha o wurl`() {
        // Fixture no formato que o embed MixDrop serve (sem rede):
        // tokens 0/1/2 viram MDCore/wurl/URL.
        val packed = """eval(function(p,a,c,k,e,d){while(c--)if(k[c])p=p.replace(new RegExp('\\b'+c+'\\b','g'),k[c]);return p}('0.1="//cdn.exemplo.net/v2/abc.mp4?s=tok&e=1797709771";',10,2,'MDCore|wurl'.split('|')))"""
        val js = MegaResolver.desempacotar(packed)
        assertTrue(js.contains("""MDCore.wurl="//cdn.exemplo.net/v2/abc.mp4?s=tok&e=1797709771""""))
    }

    @Test
    fun `desempacotar sem packer devolve vazio`() {
        assertEquals("", MegaResolver.desempacotar("<html>sem player</html>"))
    }
}
