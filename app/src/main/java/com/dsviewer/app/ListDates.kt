package com.dsviewer.app

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters
import java.util.Locale

/**
 * 문서 목록의 날짜: 줄 오른쪽에 쓰는 짧은 날짜와, 최근 파일을 묶는 작은 제목(오늘 · 어제 · 이번 주 …).
 * 화면·Android 클래스를 모르는 순수 계산이라 JVM 단위 시험으로 확인한다.
 */
internal object ListDates {

    /** 날짜를 알 수 없는 문서(수정한 날짜를 알려 주지 않는 곳의 파일)의 제목 */
    const val UNKNOWN = "날짜 모름"

    /** 오늘·어제는 글자로, 올해는 '12. 7.', 그 전은 '2025. 12. 7.'. [withTime]이면 뒤에 시각 */
    fun short(time: Long, now: Long, withTime: Boolean, zone: ZoneId = ZoneId.systemDefault()): String {
        if (time <= 0L) return ""
        val at = Instant.ofEpochMilli(time).atZone(zone)
        val day = at.toLocalDate()
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val date = when {
            day == today -> "오늘"
            day == today.minusDays(1) -> "어제"
            day.year == today.year -> "${day.monthValue}. ${day.dayOfMonth}."
            else -> "${day.year}. ${day.monthValue}. ${day.dayOfMonth}."
        }
        return if (withTime) String.format(Locale.ROOT, "%s %02d:%02d", date, at.hour, at.minute) else date
    }

    /** 이 날짜가 들어갈 묶음의 제목. 한 주는 월요일부터 (앞날로 잘못 적힌 파일은 오늘로 친다) */
    fun group(time: Long, now: Long, zone: ZoneId = ZoneId.systemDefault()): String {
        if (time <= 0L) return UNKNOWN
        val day: LocalDate = Instant.ofEpochMilli(time).atZone(zone).toLocalDate()
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        return when {
            !day.isBefore(today) -> "오늘"
            day == today.minusDays(1) -> "어제"
            !day.isBefore(monday) -> "이번 주"
            !day.isBefore(monday.minusWeeks(1)) -> "지난주"
            day.year == today.year -> "${day.monthValue}월"
            else -> "${day.year}년 ${day.monthValue}월"
        }
    }

    /**
     * 날짜 차례로 늘어선 [rows]를 묶음 제목과 함께 나눈다. 제목이 바뀌는 자리마다 끊으므로 오래된 것부터 늘어서 있어도 된다
     */
    fun <T> sections(rows: List<T>, now: Long, zone: ZoneId = ZoneId.systemDefault(), time: (T) -> Long): List<Pair<String, List<T>>> {
        val out = ArrayList<Pair<String, MutableList<T>>>()
        for (r in rows) {
            val g = group(time(r), now, zone)
            if (out.lastOrNull()?.first != g) out += g to ArrayList()
            out.last().second += r
        }
        return out
    }
}

/** 문서가 든 폴더를 짧게: 기본 저장소 이름은 빼고 'Download › 수업 자료'. 저장소 맨 위에 있으면 저장소 이름만 */
internal object FolderPath {
    /** [path]가 저장소 [root] 아래에 있을 때. [main]이면 기본 저장소(이름을 뺀다), 아니면 SD 카드처럼 이름을 앞에 붙인다 */
    fun short(path: String, root: String, rootName: String, main: Boolean): String {
        val parts = path.removePrefix(root).split('/').filter { it.isNotEmpty() }
        return when {
            parts.isEmpty() -> rootName
            main -> parts.joinToString(" › ")
            else -> (listOf(rootName) + parts).joinToString(" › ")
        }
    }
}
