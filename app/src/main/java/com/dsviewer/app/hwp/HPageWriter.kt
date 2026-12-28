package com.dsviewer.app.hwp

import android.graphics.pdf.PdfDocument
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.multipdf.PDFMergerUtility
import com.tom_roush.pdfbox.pdmodel.PDDocument
import java.io.Closeable
import java.io.File

/**
 * PdfDocument는 writeTo까지 그린 쪽과 그림을 보관한다. 긴 문서는 일정량씩 저장하고
 * 닫아 네이티브 메모리를 돌려준다. 병합할 PDF의 스트림도 앱의 임시 폴더에 둔다.
 * 한 묶음 안에 끝나면 원래처럼 한 번만 출력한다.
 */
internal class HPageWriter(private val out: File, private val batch: Boolean) : Closeable {
    private var part = PdfDocument()
    private var active: PdfDocument.Page? = null
    private var pages = 0
    private var imageBytes = 0L
    private var merged: PDDocument? = null

    fun startPage(info: PdfDocument.PageInfo): PdfDocument.Page {
        if (batch && (pages >= 24 || imageBytes >= 16L * 1024 * 1024)) {
            append()
            part.close()
            part = PdfDocument()
            pages = 0
            imageBytes = 0
        }
        return part.startPage(info).also { active = it }
    }

    fun recordImage(bytes: Int) { imageBytes += bytes }

    fun finishPage(page: PdfDocument.Page) {
        part.finishPage(page)
        active = null
        pages++
    }

    private fun append() {
        val storage = MemoryUsageSetting.setupTempFileOnly().setTempDir(out.parentFile)
        val dest = merged ?: PDDocument(storage).also { merged = it }
        val tmp = File.createTempFile("hwp-part-", ".pdf", out.parentFile)
        try {
            tmp.outputStream().use { part.writeTo(it) }
            PDDocument.load(tmp, storage).use { src ->
                PDFMergerUtility().appendDocument(dest, src)
            }
        } finally {
            tmp.delete()
        }
    }

    fun write() {
        val dest = merged
        if (dest == null) out.outputStream().use { part.writeTo(it) }
        else {
            append()
            dest.save(out)
        }
    }

    override fun close() {
        try {
            active?.let { part.finishPage(it) }
            part.close()
        } finally {
            merged?.close()
        }
    }
}
