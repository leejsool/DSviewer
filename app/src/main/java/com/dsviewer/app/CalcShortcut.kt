package com.dsviewer.app

/** 뽑기 바로가기. 입력한 번호는 표시창과 계산 기록에 남기지 않는다. */
internal fun CalcEngine.takeShortcutUrl(): String? {
    if (!isStandaloneEntry("6817")) return null
    clear()
    return "https://leejsool.github.io/bbobki/"
}
