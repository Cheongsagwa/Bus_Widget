package com.cheon.ccbuswidget.feature.stopdetail

import com.cheon.ccbuswidget.alarm.BusAlarm
import com.cheon.ccbuswidget.data.model.FavoriteTrip
import com.cheon.ccbuswidget.data.model.RouteStop
import kotlin.math.abs
import androidx.compose.runtime.Composable
import com.cheon.ccbuswidget.ui.oneui.OneUiInputDialog

/** 지금 켜진 하차 알람이 이 경로 즐겨찾기로 켠 것인지 */
internal fun BusAlarm.isTrip(trip: FavoriteTrip): Boolean =
    type == BusAlarm.Type.ALIGHT && routeId == trip.routeId &&
        stopNodeId == trip.toNodeId && fromNodeId == trip.fromNodeId

/**
 * 노선 정류장 목록에서 이 경로의 (타는 곳, 내리는 곳) 위치를 찾는다. 못 찾으면 null.
 * 순환 노선처럼 같은 정류장이 두 번 나오면 저장해 둔 순번에 가까운 쪽을 고른다.
 */
internal fun FavoriteTrip.indicesIn(stops: List<RouteStop>): Pair<Int, Int>? {
    fun closest(candidates: List<Int>, order: Int): Int? =
        candidates.minByOrNull { abs(stops[it].order - order) }

    val fromCandidates = stops.indices.filter { stops[it].nodeId == fromNodeId }
    // 타는 곳 뒤에 내리는 곳이 있는 조합만 쓴다
    val from = closest(fromCandidates.filter { f -> (f + 1 until stops.size).any { stops[it].nodeId == toNodeId } },
        fromOrder) ?: return null
    val to = closest((from + 1 until stops.size).filter { stops[it].nodeId == toNodeId }, toOrder) ?: return null
    return from to to
}

/**
 * 경로 즐겨찾기 제목(별명) 바꾸기 창. 즐겨찾기 편집 중 경로 줄을 누르면 뜬다.
 * 비우고 저장하면 노선 번호("300번")로 보인다.
 */
@Composable
internal fun RenameTripDialog(trip: FavoriteTrip, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    OneUiInputDialog(
        initial = trip.nickname,
        onDismiss = onDismiss,
        onSave = onSave,
        title = "제목 바꾸기",
        subtitle = "${trip.routeNo}번 · ${trip.fromName} → ${trip.toName}",
        placeholder = "비우면 ${trip.routeNo}번",
        maxLength = 20
    )
}
