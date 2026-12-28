package com.dsviewer.app

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.dsviewer.app.hwp.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class HwpRenderTest {
    @Test(timeout = 5000)
    fun unmatchedRightDoesNotStartAnInfiniteListOfRows() {
        for (script in listOf(") RIGHT }", "x RIGHT .", "1 over 2 RIGHT )", "LEFT ( x RIGHT )")) {
            val box = EqRenderer.layout(script, 11f, Color.BLACK)
            assertTrue(box.w.isFinite() && box.w > 0)
        }
    }

    private fun marker(columnBreak: Boolean = false, saved: Boolean = false, color: Int = 1): HPara {
        val table = HTable().apply {
            width = 2000
            height = 2000
            cells.add(HCell().apply { width = 2000; height = 2000; borderFillId = color })
        }
        val lines = if (saved) listOf(LineSeg(0, 0, 2000, 1000, 1700, 0, 0, 8000, 0)) else emptyList()
        return HPara(0, 0, false, columnBreak, listOf(PItem.Obj(0, table, 0)), lines, 0)
    }

    private fun render(paras: List<HPara>, limit: Int = 0, heightHwp: Int = 6000, check: (PdfRenderer) -> Unit) {
        val section = HSection(paras)
        section.page.apply {
            width = 20000
            height = heightHwp
            left = 1000; right = 1000; top = 1000; bottom = 1000
            header = 0; footer = 0
            columns = HCtrl.Columns(2, 2000, BorderLine.NONE)
        }
        val colors = mapOf(1 to BorderFill().apply { fillColor = Color.BLACK },
            2 to BorderFill().apply { fillColor = Color.RED })
        val doc = HDoc(listOf(section), Array(Lang.COUNT) { emptyList() }, emptyMap(),
            emptyMap(), colors, emptyMap(), emptyMap(), { null })
        val dir = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        val out = File.createTempFile("hwp-layout-", ".pdf", dir)
        try {
            HRenderer(doc).render(out, limit, batchOutput = true)
            PdfRenderer(ParcelFileDescriptor.open(out, ParcelFileDescriptor.MODE_READ_ONLY)).use(check)
        } finally {
            out.delete()
        }
    }

    private fun checkColumns(pdf: PdfRenderer, page: Int, right: Int) {
        val bitmap = Bitmap.createBitmap(200, 60, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.WHITE)
        pdf.openPage(page).use { it.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY) }
        assertEquals(Color.BLACK, bitmap.getPixel(20, 20))
        assertEquals(right, bitmap.getPixel(120, 20))
        bitmap.recycle()
    }

    @Test
    fun explicitColumnBreakAndResetOfSavedLinePosition() {
        for (saved in listOf(false, true)) {
            val first = marker(saved = saved)
            val right = marker(columnBreak = !saved, saved = saved, color = 2)
            val next = marker(columnBreak = !saved, saved = saved)
            render(listOf(first, right, next), heightHwp = 12000) {
                assertEquals(2, it.pageCount)
                checkColumns(it, 0, Color.RED)
                checkColumns(it, 1, Color.WHITE)
            }
        }
    }

    @Test
    fun automaticOverflowAcrossBatchesAndThumbnailLimit() {
        val paras = List(50) { marker(color = if (it == 49) 2 else 1) }
        render(paras) {
            assertEquals(25, it.pageCount)
            checkColumns(it, 0, Color.BLACK)
            checkColumns(it, 24, Color.RED)
        }
        render(paras, limit = 1) { assertEquals(1, it.pageCount) }
    }
}
