package com.dsviewer.app.hwp

/**
 * 한글 문서의 기호 글자. 한글은 Wingdings 기호(✓ ❖ ☎ …)를 사용자 정의 영역(U+F020~F0FF)에 저장하는데,
 * 기기 글꼴에는 그 자리의 그림이 없어 네모(☒)로 나온다. 같은 모양의 유니코드 글자로 바꾼다.
 */
internal object HSymbols {
    private val WINGDINGS = mapOf(
        0x22 to '✂', 0x28 to '☎', 0x29 to '✆', 0x2A to '✉', 0x36 to '⌛', 0x37 to '⌨', 0x3F to '✍',
        0x41 to '✌', 0x45 to '☜', 0x46 to '☞', 0x47 to '☝', 0x48 to '☟', 0x4A to '☺', 0x4C to '☹',
        0x52 to '☼', 0x54 to '❄', 0x6C to '●', 0x6D to '❍', 0x6E to '■', 0x6F to '□', 0x70 to '□',
        0x71 to '□', 0x72 to '□', 0x73 to '◆', 0x74 to '◆', 0x75 to '◆', 0x76 to '❖', 0x77 to '◆',
        0x7B to '❀', 0x80 to '⓪', 0x9E to '·', 0x9F to '•', 0xA0 to '▪', 0xA1 to '○', 0xA4 to '◉',
        0xA5 to '◎', 0xA7 to '▪', 0xA8 to '□', 0xAA to '✦', 0xAB to '★', 0xB7 to '•',
        0xD8 to '➢', 0xDC to '➲', 0xDF to '←', 0xE0 to '→', 0xE1 to '↑', 0xE2 to '↓',
        0xE8 to '➔', 0xEF to '⇦', 0xF0 to '⇨', 0xF1 to '⇧', 0xF2 to '⇩',
        0xFB to '✗', 0xFC to '✓', 0xFD to '☒', 0xFE to '☑',
    ) + (0..9).associate { 0x81 + it to if (it < 9) '①' + it else '⑩' } +
        (0..9).associate { 0x8C + it to if (it < 9) '❶' + it else '❿' }

    enum class Mark { DOT, RING }

    /**
     * 글꼴마다 모양이 크게 달라 직접 그리는 글머리 기호. 아래아(ㆍ)는 한글에서 가운데 둥근 점이지만 기기 명조 글꼴에서는
     * 쉼표처럼 기운 점이고, ❍(그림자 있는 동그라미)는 기기 한글 글꼴에 없다
     */
    fun mark(c: Char): Mark? = when (display(c).code) {
        0x318D -> Mark.DOT
        0x274D -> Mark.RING
        else -> null
    }

    /** 한컴 글꼴에만 있는 보충 영역 글자 (UTF-16 두 칸). 없으면 null */
    fun displayExtra(code: Int): String? = if (code == 0xF0099) "㊞" else null

    fun display(c: Char): Char = when (c.code) {
        in 0xF020..0xF0FF -> WINGDINGS[c.code - 0xF000] ?: c
        // 가운뎃점처럼 쓰는 점: 기기 한글 글꼴에 없다
        0x2024 -> '·'
        else -> c
    }
}
