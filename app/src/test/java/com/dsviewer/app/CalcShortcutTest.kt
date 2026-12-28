package com.dsviewer.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CalcShortcutTest {
    private fun CalcEngine.enterCode() {
        "6817".forEach { digit(it.digitToInt()) }
    }

    @Test fun shortcutClearsOnlyTheEntryAndRunsOnce() {
        val c = CalcEngine()
        c.digit(2)
        c.binary(CalcOp.ADD)
        c.digit(3)
        c.equals()
        c.memoryStore()
        c.enterCode()
        assertEquals("https://leejsool.github.io/bbobki/", c.takeShortcutUrl())
        assertEquals("0", c.display)
        assertEquals(1, c.history.size)
        assertEquals(listOf(5.0), c.memory)
        assertNull(c.takeShortcutUrl())
    }

    @Test fun ordinaryCalculationsAndRecalledValuesDoNotLaunch() {
        val c = CalcEngine()
        c.digit(0)
        c.binary(CalcOp.ADD)
        c.enterCode()
        assertNull(c.takeShortcutUrl())
        c.equals()
        assertEquals("6,817", c.display)
        assertNull(c.takeShortcutUrl())
        c.load(6817.0)
        assertNull(c.takeShortcutUrl())
        c.enterCode()
        c.dot()
        c.digit(0)
        assertNull(c.takeShortcutUrl())
    }
}
