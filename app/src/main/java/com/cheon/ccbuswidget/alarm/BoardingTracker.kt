package com.cheon.ccbuswidget.alarm

import com.cheon.ccbuswidget.data.api.TagoApi

/**
 * 승차 알람: 탈 버스가 타는 정류장까지 몇 정류장 남았는지 센다.
 * 남은 정류장 수는 도착예정정보의 '몇 번째 전' 값이 아니라 실제 버스 위치로 센다.
 * (도착예정정보의 값은 버스 위치보다 늦게 바뀌어 1정류장씩 어긋날 때가 많았다)
 */
class BoardingTracker(private val apiKey: String, private val city: String, private val alarm: BusAlarm) {

    /** 이 노선에서 타는 정류장의 순번들 (순환 노선이면 여러 개일 수 있다) */
    private var boardOrders: List<Int>? = null

    /** 지난번에 본 남은 정류장 수 (버스가 지나갔는지 가리는 데 쓴다) */
    var prev: Int? = null
        private set

    sealed interface Step {
        /** 이번 조회 실패(잠깐 끊김 등) → 판단하지 않고 다음에 다시 본다 */
        data object Unknown : Step
        /** 버스가 정류장에 닿았다 */
        data object Arrived : Step
        /** 남은 정류장 수 (null = 오는 버스 없음) */
        data class Left(val stops: Int?) : Step
    }

    suspend fun check(): Step {
        val found = stopsLeftByLocation() ?: return Step.Unknown
        val left = found.getOrNull()
        val p = prev
        // 버스 위치가 이 정류장이 되었거나(0),
        // 1정류장 안까지 왔던 버스가 목록에서 사라졌거나 다음 차(더 먼 차)로 바뀌었다
        if (left == 0 || (p != null && p <= 1 && (left == null || left > p))) return Step.Arrived
        prev = left ?: prev
        return Step.Left(left)
    }

    /** 가까워질수록 자주, 멀면 천천히 묻는다 (배터리 · 데이터 절약) */
    fun nextDelayMs(): Long {
        val near = prev
        return when {
            near == null || near > NEAR_STOPS -> POLL_FAR_MS
            near <= ALERT_STOPS -> POLL_CLOSE_MS
            else -> POLL_MS
        }
    }

    /**
     * 버스 위치(노선 위 몇 번째 정류장에 있는지)로 남은 정류장 수를 센다.
     * 0 = 버스가 이 정류장에 있음, 1 = 바로 전 정류장, … / 오는 버스가 없으면 성공(null).
     * 조회 실패면 null. 노선 경로를 못 받으면 도착예정정보 값으로 대신한다.
     */
    private suspend fun stopsLeftByLocation(): Result<Int?>? {
        val orders = boardOrders ?: runCatching { TagoApi.routeStops(apiKey, city, alarm.routeId) }.getOrNull()
            ?.filter { it.nodeId == alarm.stopNodeId }?.map { it.order }
            ?.also { if (it.isNotEmpty()) boardOrders = it }
        if (orders.isNullOrEmpty()) {
            val arrivals = runCatching { TagoApi.arrivals(apiKey, city, alarm.stopNodeId) }.getOrNull() ?: return null
            return Result.success(
                arrivals.filter { it.routeId == alarm.routeId || it.routeNo == alarm.routeNo }
                    .minOfOrNull { it.prevStationCount.coerceAtLeast(0) }
            )
        }
        val buses = runCatching { TagoApi.busLocations(apiKey, city, alarm.routeId) }.getOrNull() ?: return null
        val left = buses.filter { it.order >= 0 }
            .flatMap { bus -> orders.map { it - bus.order } }
            .filter { it >= 0 }
            .minOrNull()
        return Result.success(left)
    }

    companion object {
        /** 버스가 이만큼 정류장 전에 오면 알린다 */
        const val ALERT_STOPS = 2
        private const val POLL_MS = 30_000L
        /** 버스가 [NEAR_STOPS] 정류장보다 멀면 이 간격으로 묻는다 */
        private const val POLL_FAR_MS = 60_000L
        /** 버스가 2정류장 안으로 들어오면 이 간격으로 묻는다 (도착을 놓치지 않도록) */
        private const val POLL_CLOSE_MS = 15_000L
        private const val NEAR_STOPS = 6
    }
}
