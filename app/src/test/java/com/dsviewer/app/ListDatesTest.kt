package com.dsviewer.app

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

/** 목록의 짧은 날짜와 날짜 묶음, 짧은 폴더 길, 최근 문서를 크게 보는 칸 수 */
class ListDatesTest {
    private val zone = ZoneId.of("Asia/Seoul")
    private fun at(y: Int, m: Int, d: Int, h: Int = 12, min: Int = 0) =
        LocalDateTime.of(y, m, d, h, min).atZone(zone).toInstant().toEpochMilli()

    /** 2026년 12월 12일은 토요일 */
    private val now = at(2026, 12, 12, 11, 40)
    private fun short(t: Long, time: Boolean = true) = ListDates.short(t, now, time, zone)
    private fun group(t: Long, today: Long = now) = ListDates.group(t, today, zone)

    @Test fun shortDatesSayTodayAndYesterday() {
        assertEquals("오늘 00:00", short(at(2026, 12, 12, 0)))
        assertEquals("어제 23:59", short(at(2026, 12, 11, 23, 59)))
        assertEquals("12. 10. 08:05", short(at(2026, 12, 10, 8, 5)))
        assertEquals("2025. 12. 12. 12:00", short(at(2025, 12, 12)))
    }

    @Test fun shortDatesCanLeaveOutTheTime() {
        assertEquals("오늘", short(at(2026, 12, 12), time = false))
        assertEquals("12. 7.", short(at(2026, 12, 7), time = false))
        assertEquals("", short(0L, time = false))
    }

    @Test fun groupsFollowTheWeekFromMonday() {
        assertEquals("오늘", group(at(2026, 12, 12, 0)))
        assertEquals("오늘", group(at(2027, 1, 1)))      // 앞날로 적힌 파일
        assertEquals("어제", group(at(2026, 12, 11)))
        assertEquals("이번 주", group(at(2026, 12, 7, 0)))
        assertEquals("지난주", group(at(2026, 12, 6, 23)))
        assertEquals("지난주", group(at(2026, 11, 30, 0)))
        assertEquals("11월", group(at(2026, 11, 29)))
        assertEquals("2025년 12월", group(at(2025, 12, 31)))
        assertEquals(ListDates.UNKNOWN, group(0L))
    }

    @Test fun yesterdayWinsOnMonday() {
        val monday = at(2026, 12, 7, 9)
        assertEquals("어제", group(at(2026, 12, 6), monday))
        assertEquals("지난주", group(at(2026, 12, 5), monday))
    }

    @Test fun sectionsKeepTheOrderAndCutWhereTheTitleChanges() {
        val days = listOf(at(2026, 12, 12), at(2026, 12, 12, 1), at(2026, 12, 11), at(2026, 11, 3), at(2026, 11, 2))
        val s = ListDates.sections(days, now, zone) { it }
        assertEquals(listOf("오늘", "어제", "11월"), s.map { it.first })
        assertEquals(days, s.flatMap { it.second })
        val old = ListDates.sections(days.reversed(), now, zone) { it }
        assertEquals(listOf("11월", "어제", "오늘"), old.map { it.first })
        assertEquals(emptyList<Any>(), ListDates.sections(emptyList<Long>(), now, zone) { it })
    }

    @Test fun folderPathsDropTheMainStorageName() {
        val root = "/storage/emulated/0"
        assertEquals("Download › KakaoTalk", FolderPath.short("$root/Download/KakaoTalk", root, "내장 저장공간", main = true))
        assertEquals("내장 저장공간", FolderPath.short(root, root, "내장 저장공간", main = true))
        assertEquals("SD 카드 › 수업", FolderPath.short("/storage/1A2B/수업", "/storage/1A2B", "SD 카드", main = false))
    }

    @Test fun shelfHoldsFourOnAnUprightTablet() {
        assertEquals(4, ListSort.shelfCount(824f))
        assertEquals(6, ListSort.shelfCount(1318f))
        assertEquals(3, ListSort.shelfCount(600f))
        assertEquals(2, ListSort.shelfCount(360f))
        assertEquals(4, ListSort.shelfCount(0f))      // 아직 너비를 모른다
    }

    @Test fun listAndShelfShareOneGrid() {
        // 큰 칸 4개와 2줄 보기가 한 격자에: 4칸, 6개면 6칸, 3개면 6칸
        assertEquals(4, ListSort.sharedSpan(4, 2))
        assertEquals(6, ListSort.sharedSpan(6, 2))
        assertEquals(6, ListSort.sharedSpan(3, 2))
        assertEquals(3, ListSort.sharedSpan(3, 1))
    }
}
