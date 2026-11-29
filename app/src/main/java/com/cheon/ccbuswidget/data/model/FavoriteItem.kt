package com.cheon.ccbuswidget.data.model

/**
 * 즐겨찾기 한 줄. 정류장 · 노선 · 경로(정류장→정류장)를 한 목록에 섞어서 순서를 정할 수 있도록 묶는다.
 * [key] 는 "stop:<nodeId>" / "route:<routeId>" / "trip:<routeId>:<타는 곳>:<내릴 곳>"
 * — 저장되는 순서 목록과 LazyColumn key 로 같이 쓴다.
 */
sealed interface FavoriteItem {
    val key: String

    data class Stop(val stop: BusStop) : FavoriteItem {
        override val key: String get() = STOP_PREFIX + stop.nodeId
    }

    data class Route(val route: BusRoute) : FavoriteItem {
        override val key: String get() = ROUTE_PREFIX + route.routeId
    }

    data class Trip(val trip: FavoriteTrip) : FavoriteItem {
        override val key: String get() = trip.key
    }

    companion object {
        const val STOP_PREFIX = "stop:"
        const val ROUTE_PREFIX = "route:"
        const val TRIP_PREFIX = "trip:"

        /** 편집에서 끌어 옮길 수 있는 줄인지 */
        fun isItemKey(key: String): Boolean =
            key.startsWith(STOP_PREFIX) || key.startsWith(ROUTE_PREFIX) || key.startsWith(TRIP_PREFIX)
    }
}

/**
 * 자주 타는 경로 — 한 노선에서 [fromNodeId] 에 타서 [toNodeId] 에 내린다.
 * 즐겨찾기에서 누르면 바로 하차 알람을 켠다.
 * 순번([fromOrder]·[toOrder])은 순환 노선처럼 같은 정류장을 두 번 지나는 노선에서 위치를 가리는 데 쓴다.
 */
data class FavoriteTrip(
    val routeId: String,
    val routeNo: String,
    val routeType: String?,
    val fromNodeId: String,
    val fromName: String,
    val fromOrder: Int,
    val toNodeId: String,
    val toName: String,
    val toOrder: Int,
    /** 내가 붙인 별명 (예: 출근, 집으로). 비어 있으면 노선 번호로 보여 준다 */
    val nickname: String = ""
) {
    /** 즐겨찾기에 크게 보일 제목 */
    val title: String get() = nickname.ifBlank { "${routeNo}번" }

    val key: String get() = FavoriteItem.TRIP_PREFIX + listOf(routeId, fromNodeId, toNodeId).joinToString(":")

    /** "routeId|번호|유형|탈곳ID|탈곳|탈곳순번|내릴곳ID|내릴곳|내릴곳순번|별명" */
    fun encode(): String = listOf(
        routeId, routeNo, routeType.orEmpty(),
        fromNodeId, fromName.clean(), fromOrder.toString(),
        toNodeId, toName.clean(), toOrder.toString(), nickname.clean()
    ).joinToString("|")

    companion object {
        private fun String.clean() = replace("|", " ").replace("\n", " ")

        fun decode(line: String): FavoriteTrip? {
            val p = line.split("|")
            if (p.size < 9 || p[0].isBlank() || p[3].isBlank() || p[6].isBlank()) return null
            return FavoriteTrip(
                routeId = p[0], routeNo = p[1], routeType = p[2].takeIf { it.isNotBlank() },
                fromNodeId = p[3], fromName = p[4], fromOrder = p[5].toIntOrNull() ?: 0,
                toNodeId = p[6], toName = p[7], toOrder = p[8].toIntOrNull() ?: 0,
                nickname = p.getOrNull(9).orEmpty()
            )
        }

        /** 저장된 한 줄이 같은 경로인지 가릴 때 쓰는 값 (노선 · 타는 곳 · 내릴 곳) */
        fun idOf(line: String): String = decode(line)?.key ?: line
    }
}
