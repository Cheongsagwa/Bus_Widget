package com.cheon.ccbuswidget.alarm

/** 배너와 알림에 같이 쓰는 문구 */
object AlarmText {
    /** 정류장 하나에 걸리는 시간(분) 어림값 — 하차알람 설정 화면과 같은 값 */
    private const val MINUTES_PER_STOP = 1.5

    fun title(alarm: BusAlarm, remaining: Int?): String = when (alarm.type) {
        BusAlarm.Type.BOARD ->
            when (remaining) {
                null -> "${alarm.routeNo} 승차 대기중"
                0 -> "${alarm.routeNo} 도착"
                1 -> "${alarm.routeNo} 곧 도착 (전 정류장)"
                else -> "${alarm.routeNo} ${remaining}정류장 전"
            }
        // 하차: 지금 가고 있는 정류장이 제목 (예: 강원대학병원으로 이동 중)
        BusAlarm.Type.ALIGHT ->
            if (remaining == 0) "${alarm.stopName} 도착"
            else nextStopName(alarm, remaining)?.let { withRo(it) + " 이동 중" } ?: "${alarm.routeNo} 탑승중"
    }

    fun subtitle(alarm: BusAlarm, remaining: Int?): String = when (alarm.type) {
        BusAlarm.Type.BOARD -> "${alarm.stopName} 승차"
        BusAlarm.Type.ALIGHT -> when (remaining) {
            null -> "${alarm.stopName} 하차"
            0 -> "지금 내리세요"
            1 -> "다음 정류장 하차"
            else -> "하차까지 ${remaining}개 정류장"
        }
    }

    /** 알림 둘째 줄 — 남은 시간 (예: 11분 후 하차). 하차 알람만 */
    fun timeLine(alarm: BusAlarm, remaining: Int?): String? {
        if (alarm.type != BusAlarm.Type.ALIGHT || remaining == null || remaining <= 0) return null
        val min = kotlin.math.round(remaining * MINUTES_PER_STOP).toInt().coerceAtLeast(1)
        return "${min}분 후 하차"
    }

    /** 상태바 칩에 들어갈 짧은 글 (공간을 적게 차지하도록 숫자 위주) */
    fun chip(alarm: BusAlarm, remaining: Int?): String? = when {
        remaining == null -> null
        alarm.type == BusAlarm.Type.ALIGHT -> if (remaining <= 0) "도착" else "${remaining}개"
        else -> if (remaining <= 0) "도착" else "${remaining}전"
    }

    /** 워치 화면 한 줄 상태 (예: 3정류장 전 · 5정류장 남음) */
    fun watchStatus(alarm: BusAlarm, remaining: Int?): String = when {
        remaining == null -> ""
        alarm.type == BusAlarm.Type.BOARD ->
            if (remaining <= 0) "도착" else if (remaining == 1) "곧 도착" else "${remaining}정류장 전"
        else -> if (remaining <= 0) "하차" else "${remaining}정류장 남음"
    }

    /** 지금 향하고 있는 정류장 (지난 정류장의 다음) */
    private fun nextStopName(alarm: BusAlarm, remaining: Int?): String? {
        val stops = alarm.stops
        if (stops.size < 2) return null
        val last = stops.lastIndex
        val passed = last - (remaining ?: last)
        return stops[(passed + 1).coerceIn(1, last)].name
    }

    /** 받침에 맞춰 '로' / '으로' 를 붙인다 (강원대학병원으로 · 춘천역으로 · 명동입구로) */
    private fun withRo(name: String): String {
        val c = name.trimEnd().lastOrNull { it.isLetterOrDigit() } ?: return name + "로"
        val eu = when (c) {
            in '가'..'힣' -> {
                val jong = (c - '가') % 28
                jong != 0 && jong != 8 // 받침 없음 · ㄹ받침은 '로'
            }
            '0', '3', '6' -> true // 영 · 삼 · 육
            else -> false
        }
        return name + if (eu) "으로" else "로"
    }
}
