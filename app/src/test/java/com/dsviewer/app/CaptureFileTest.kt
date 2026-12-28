package com.dsviewer.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** 뷰어에 넘어온 '찍은 화면' 경로가 앱이 만든 파일인지 가리기 */
class CaptureFileTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun onlyOwnCapturesAreAccepted() {
        val docs = tmp.newFolder("cache", "docs")
        assertTrue(FileUtil.isCapture(docs, File(docs, "capture_1760000000000.png")))
        assertFalse(FileUtil.isCapture(docs, File(docs, "src_1760000000000_시험지.pdf")))
        assertFalse(FileUtil.isCapture(docs, File(tmp.root, "capture_1760000000000.png")))
        assertFalse(FileUtil.isCapture(docs, File(docs, "../capture_1.png")))
        assertFalse(FileUtil.isCapture(docs, File(docs, "capture_1.png/../../../명단.png")))
    }
}
