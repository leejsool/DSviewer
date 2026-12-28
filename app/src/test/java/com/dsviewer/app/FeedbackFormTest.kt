package com.dsviewer.app

import org.junit.Assert.assertEquals
import org.junit.Test

class FeedbackFormTest {
    @Test
    fun encodesFieldsAsFormBody() {
        val body = FeedbackForm.encode(listOf("entry.1" to "오류 신고", "entry.2" to "a b&c=d", "entry.3" to ""))
        assertEquals("entry.1=%EC%98%A4%EB%A5%98+%EC%8B%A0%EA%B3%A0&entry.2=a+b%26c%3Dd&entry.3=", body)
    }

    @Test
    fun submitUrlUsesFormId() {
        assertEquals("https://docs.google.com/forms/d/e/ABC/formResponse", FeedbackForm.submitUrl("ABC"))
    }

    @Test
    fun infoHasOnlyWhatUserChose() {
        val device = FeedbackForm.device("1.0.3", 9, "Samsung SM-X", "14")
        assertEquals("GCDS note 1.0.3 (9) / Samsung SM-X / Android 14", device)
        assertEquals(device, FeedbackForm.info(device, null))
        val crash = "java.lang.StackOverflowError"
        assertEquals("$device\n\n[최근 오류 기록]\n$crash", FeedbackForm.info(device, "  $crash  "))
        // 기기 정보를 껐으면 오류 기록만, 둘 다 껐으면 아무것도 보내지 않는다
        assertEquals("[최근 오류 기록]\n$crash", FeedbackForm.info(null, crash))
        assertEquals("", FeedbackForm.info(null, null))
    }

    @Test
    fun crashLogKeepsCodeLinesButNoFileNamesOrContents() {
        val frame = "\tat com.dsviewer.app.DocSaver.save$1\$invokeSuspend(DocSaver.kt:12)"
        val kept = listOf(
            "2026-12-12 10:00:00",
            "java.lang.IndexOutOfBoundsException: Index 3 out of bounds for length 3",
            frame,
            "\tat java.lang.reflect.Method.invoke(Native Method)",
            "Caused by: java.util.ConcurrentModificationException",
            "\t... 12 more",
        )
        assertEquals(kept.joinToString("\n"), FeedbackForm.hidePrivate(kept.joinToString("\n")))

        fun clean(vararg lines: String) = FeedbackForm.hidePrivate(lines.joinToString("\n"))
        assertEquals(
            "java.io.FileNotFoundException: (내용 지움)\n$frame",
            clean("java.io.FileNotFoundException: /storage/emulated/0/Download/3학년 1반 명단.pdf: open failed: ENOENT", frame),
        )
        // 감싼 오류는 안쪽 오류의 설명까지 되풀이한다
        assertEquals(
            "java.lang.RuntimeException: (내용 지움)\nCaused by: org.json.JSONException: (내용 지움)",
            clean(
                "java.lang.RuntimeException: org.json.JSONException: Value 김철수 of type java.lang.String cannot be converted",
                "Caused by: org.json.JSONException: Unterminated object at character 5 of {김철수",
                "  at school: 이영희}",
                "둘째 줄 내용: 박민수",
                "list.pdf",
            ),
        )
        // 흔한 오류도 설명은 아무 글이나 될 수 있다
        assertEquals("java.lang.NullPointerException: (내용 지움)", clean("java.lang.NullPointerException: 김철수.pdf"))
        assertEquals("java.lang.IndexOutOfBoundsException: (내용 지움)", clean("java.lang.IndexOutOfBoundsException: Index 3 out of bounds for length 3 김철수"))
        assertEquals("java.lang.NumberFormatException: (내용 지움)", clean("java.lang.NumberFormatException: For input string: \"김철수\""))
    }

    @Test
    fun clipKeepsShortAndCutsLong() {
        assertEquals("abc", FeedbackForm.clip("abc", 5))
        assertEquals("abcde…", FeedbackForm.clip("abcdefg", 5))
    }
}
