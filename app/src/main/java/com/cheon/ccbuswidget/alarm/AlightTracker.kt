package com.cheon.ccbuswidget.alarm

import android.location.Location
import android.os.SystemClock
import kotlin.math.cos
import kotlin.math.sqrt

/**
 * 하차 알람: 휴대폰 위치로 노선 위 어디쯤인지 따라간다.
 * 정류장 점이 아니라 정류장 사이 '구간' 위 어디쯤인지로 따라간다.
 * (버스가 빨리 지나가면 5초 간격 위치로는 정류장 바로 옆을 한 번도 못 찍을 수 있다)
 */
class AlightTracker(private val stops: List<BusAlarm.Point>) {

    /** 지금까지 지난(도착한) 정류장 번호. 앞으로만 간다 */
    private var passedIndex = 0
    /** 알림 막대 위치 (정류장 하나 = [PROGRESS_PER_STOP]). 앞으로만 간다 */
    var progressPos = 0
        private set
    /** 내릴 정류장에 닿은 시각 (닿기 전에는 null) */
    private var arrivedAt: Long? = null

    sealed interface Step {
        /** 쓸 수 없는 위치 · 도착 뒤 아직 기다리는 중 */
        data object Ignore : Step
        /** 내릴 정류장에서 벗어났거나 충분히 기다렸다 → 끝낸다 */
        data object Done : Step
        /** 남은 정류장 수 (0 = 방금 내릴 정류장에 닿음) */
        data class Left(val stops: Int) : Step
    }

    fun track(loc: Location): Step {
        if (loc.hasAccuracy() && loc.accuracy > MAX_ACCURACY_M) return Step.Ignore
        val last = stops.lastIndex
        val target = stops[last]

        // 내릴 정류장에 이미 닿았으면: 정류장을 벗어나거나(내려서 걸어가거나 버스가 떠남) 잠시 뒤에 끝낸다
        arrivedAt?.let { at ->
            val gone = distance(loc, target) > LEAVE_M || SystemClock.elapsedRealtime() - at > ARRIVED_KEEP_MS
            return if (gone) Step.Done else Step.Ignore
        }

        // 지금 지난 정류장부터 몇 구간 앞까지만 본다 (순환 노선에서 반대편으로 튀지 않도록)
        var best: Projection? = null
        var bestSeg = -1
        for (j in passedIndex until minOf(last, passedIndex + LOOKAHEAD)) {
            val p = project(loc, stops[j], stops[j + 1])
            if (best == null || p.dist < best.dist) {
                best = p
                bestSeg = j
            }
        }
        if (best != null && best.dist <= ON_ROUTE_M) {
            // 구간 끝(다음 정류장)에 거의 닿았으면 그 정류장까지 지난 것으로 본다
            val passed = if (best.remain <= REACHED_M) bestSeg + 1 else bestSeg
            if (passed > passedIndex) passedIndex = passed
            // 알림 막대의 버스 아이콘은 정류장 사이에서도 실제 위치를 따라 움직인다 (앞으로만)
            val frac = if (best.len > 0.0) (1.0 - best.remain / best.len).coerceIn(0.0, 1.0) else 1.0
            val pos = ((bestSeg + frac) * PROGRESS_PER_STOP).toInt()
            if (pos > progressPos) progressPos = pos
        }
        progressPos = maxOf(progressPos, passedIndex * PROGRESS_PER_STOP)

        val left = last - passedIndex
        if (left <= 0) arrivedAt = SystemClock.elapsedRealtime()
        return Step.Left(left)
    }

    /** 구간까지 거리 · 투영점에서 구간 끝까지 남은 거리 · 구간 길이 (m) */
    private class Projection(val dist: Double, val remain: Double, val len: Double)

    /** 위치를 정류장 a→b 구간에 투영한다. 정류장 사이는 짧으니 평면으로 근사한다 */
    private fun project(loc: Location, a: BusAlarm.Point, b: BusAlarm.Point): Projection {
        val mPerLat = 111_320.0
        val mPerLng = 111_320.0 * cos(Math.toRadians(a.lat))
        val bx = (b.lng - a.lng) * mPerLng
        val by = (b.lat - a.lat) * mPerLat
        val px = (loc.longitude - a.lng) * mPerLng
        val py = (loc.latitude - a.lat) * mPerLat
        val len2 = bx * bx + by * by
        val t = if (len2 <= 0.0) 1.0 else ((px * bx + py * by) / len2).coerceIn(0.0, 1.0)
        val dx = px - bx * t
        val dy = py - by * t
        val len = sqrt(len2)
        return Projection(sqrt(dx * dx + dy * dy), len * (1.0 - t), len)
    }

    private fun distance(loc: Location, p: BusAlarm.Point): Float {
        val d = FloatArray(1)
        Location.distanceBetween(loc.latitude, loc.longitude, p.lat, p.lng, d)
        return d[0]
    }

    companion object {
        /** 알림 막대에서 정류장 한 칸의 눈금 수 */
        const val PROGRESS_PER_STOP = 100
        /** 내릴 정류장에 닿은 뒤 최대 이만큼 '이번정류장 하차'를 보여 준다 */
        const val ARRIVED_KEEP_MS = 3 * 60_000L
        /** 이 거리 안에 들어오면 그 정류장을 지난 것으로 본다 */
        private const val REACHED_M = 60.0
        /** 노선 구간에서 이만큼 안이면 버스 안에 있는 것으로 본다 */
        private const val ON_ROUTE_M = 80.0
        /** 내릴 정류장에 닿은 뒤 이만큼 멀어지면(내려서 걸어감 · 버스가 떠남) 알람을 끝낸다 */
        private const val LEAVE_M = 150f
        private const val MAX_ACCURACY_M = 150f
        private const val LOOKAHEAD = 6

        /** 막대 전체 눈금 수 */
        fun progressTotal(alarm: BusAlarm): Int = alarm.stops.lastIndex * PROGRESS_PER_STOP

        /** 막대에서 지나온 눈금 수 (남은 정류장 수와 실제 위치 중 더 앞선 쪽) */
        fun progressDone(alarm: BusAlarm, remaining: Int, progressPos: Int): Int =
            maxOf(progressPos, (alarm.stops.lastIndex - remaining) * PROGRESS_PER_STOP)
                .coerceIn(0, progressTotal(alarm).coerceAtLeast(0))
    }
}
