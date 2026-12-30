package com.dsviewer.app.hwp

import org.junit.Assert.assertEquals
import org.junit.Test

class HSymbolsTest {
    @Test
    fun wingdingsBecomeUnicodeSymbols() {
        assertEquals('✓', HSymbols.display('\uF0FC'))
        assertEquals('❖', HSymbols.display('\uF076'))
        assertEquals('①', HSymbols.display('\uF081'))
        assertEquals('⑩', HSymbols.display('\uF08A'))
        assertEquals('❿', HSymbols.display('\uF095'))
        assertEquals('❍', HSymbols.display('\uF06D'))
        assertEquals("㊞", HSymbols.displayExtra(0xF0099))
    }

    @Test
    fun otherCharactersStay() {
        for (c in "가A1 ·☎\uE000\uF0FF") assertEquals(c, HSymbols.display(c))
    }

    @Test
    fun bulletsAreDrawnAsShapes() {
        assertEquals(HSymbols.Mark.DOT, HSymbols.mark('\u318D'))
        assertEquals(HSymbols.Mark.RING, HSymbols.mark('\uF06D'))
        assertEquals(HSymbols.Mark.RING, HSymbols.mark('❍'))
        assertEquals(null, HSymbols.mark('·'))
        assertEquals(null, HSymbols.mark('○'))
    }
}
