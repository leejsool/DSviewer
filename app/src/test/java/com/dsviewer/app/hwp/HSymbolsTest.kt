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
    }

    @Test
    fun otherCharactersStay() {
        for (c in "가A1 ·☎\uE000\uF0FF") assertEquals(c, HSymbols.display(c))
    }
}
