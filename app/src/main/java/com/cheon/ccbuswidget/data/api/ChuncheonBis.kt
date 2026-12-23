package com.cheon.ccbuswidget.data.api

import android.util.Log
import com.cheon.ccbuswidget.BuildConfig
import com.cheon.ccbuswidget.data.model.BusArrival
import com.cheon.ccbuswidget.data.model.BusRoute
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * 춘천시 BIS(ccbus.chuncheon.go.kr) 의 노선별 운행 버스 정보.
 * 정류장마다 '몇 분 뒤 도착'을 시청 BIS 가 직접 계산해 10초마다 갱신하므로 TAGO 보다 정확하다.
 * 공개 API 가 아니라 시청 홈페이지가 쓰는 주소라 언제든 바뀔 수 있다 → 실패하면 TAGO 값을 그대로 쓴다.
 */
object ChuncheonBis {

    private const val BIS_HOST = "https://ccbus.chuncheon.go.kr"
    private const val BASE = "$BIS_HOST/rest/api/v1/rbs/operation/route"
    private const val TTL_MS = 10_000L

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .build()
    }

    /** 버스 한 대가 어떤 정류장에 몇 분 뒤 · 몇 정류장 뒤에 오는지 */
    private class Predict(val stationId: String, val minutes: Int, val stopsLeft: Int)

    /** routeId(숫자) → (받은 시각, 버스별 예측 목록) */
    private val cache = HashMap<String, Pair<Long, List<List<Predict>>>>()

    /**
     * TAGO 도착 정보의 남은 시간 · 남은 정류장 수를 시청 BIS 값으로 바꾼다.
     * 노선마다 가까운 차부터 순서대로 맞춘다. BIS 를 못 받은 노선은 TAGO 값 그대로.
     */
    suspend fun refine(nodeId: String, arrivals: List<BusArrival>, fresh: Boolean): List<BusArrival> {
        val stationId = digits(nodeId) ?: return arrivals
        val byRoute = arrivals.groupBy { it.routeId }
        val refined = coroutineScope {
            byRoute.map { (routeId, list) ->
                async {
                    // 춘천 노선(CCB…)만
                    if (!routeId.startsWith("CCB")) return@async list
                    val buses = runCatching { buses(digits(routeId) ?: "", fresh) }
                        .onFailure { logFailure("buses $routeId", it) }.getOrNull()
                        ?: return@async list
                    val here = buses.mapNotNull { preds -> preds.firstOrNull { it.stationId == stationId } }
                        .sortedBy { it.minutes }
                    if (here.isEmpty()) return@async list
                    list.sortedBy { it.arrTimeSec }.mapIndexed { i, a ->
                        val p = here.getOrNull(i) ?: return@mapIndexed a
                        a.copy(arrTimeSec = p.minutes * 60, prevStationCount = p.stopsLeft)
                    }
                }
            }.awaitAll()
        }
        return refined.flatten().sortedBy { it.arrTimeSec }
    }

    /**
     * TAGO 가 막혔을 때 — 정류장을 지나는 노선들의 버스 예측만으로 도착 정보를 만든다.
     * 춘천 노선이 없거나 하나도 못 받으면 null.
     */
    suspend fun arrivals(nodeId: String, routes: List<BusRoute>, fresh: Boolean): List<BusArrival>? {
        val stationId = digits(nodeId) ?: return null
        val city = routes.filter { it.routeId.startsWith("CCB") }
        if (city.isEmpty()) return null
        val perRoute = coroutineScope {
            city.map { r ->
                async(Dispatchers.IO) {
                    runCatching { buses(digits(r.routeId) ?: "", fresh) }
                        .onFailure { logFailure("buses ${r.routeId}", it) }.getOrNull()
                        ?.mapNotNull { preds -> preds.firstOrNull { it.stationId == stationId } }
                        ?.map { p ->
                            BusArrival(
                                routeId = r.routeId,
                                routeNo = r.routeNo,
                                routeType = r.routeType,
                                arrTimeSec = p.minutes * 60,
                                prevStationCount = p.stopsLeft,
                                vehicleType = null
                            )
                        }
                }
            }.awaitAll()
        }
        if (perRoute.all { it == null }) return null
        return perRoute.filterNotNull().flatten().sortedBy { it.arrTimeSec }
    }

    private fun buses(routeId: String, fresh: Boolean): List<List<Predict>> {
        if (routeId.isEmpty()) throw IllegalArgumentException("routeId")
        val now = System.currentTimeMillis()
        if (!fresh) synchronized(cache) {
            cache[routeId]?.let { (at, list) -> if (now - at < TTL_MS) return list }
        }
        val request = Request.Builder().url("$BASE/$routeId/buses?_=$now")
            .header("Accept", "application/json").build()
        val body = client.newCall(request).execute().use { res ->
            if (!res.isSuccessful) throw IllegalStateException("HTTP ${res.code}")
            res.body.string()
        }
        val arr = JSONArray(body)
        val list = (0 until arr.length()).map { i ->
            val bus = arr.getJSONObject(i)
            val at = bus.optInt("stationOrder", -1)
            val preds = bus.optJSONArray("predictInfos") ?: JSONArray()
            (0 until preds.length()).mapNotNull { j ->
                val p = preds.getJSONObject(j)
                val min = p.optString("predictMinute").toIntOrNull() ?: return@mapNotNull null
                val order = p.optString("predictOrder").toIntOrNull() ?: return@mapNotNull null
                Predict(
                    stationId = p.optString("stationId"),
                    minutes = min,
                    stopsLeft = if (at >= 0) (order - at).coerceAtLeast(0) else -1
                )
            }
        }
        synchronized(cache) { cache[routeId] = now to list }
        return list
    }

    /** routeId(숫자) → 노선이 실제로 달리는 도로 좌표 (위도, 경도). 노선 모양은 거의 안 바뀌어 앱이 켜져 있는 동안 둔다 */
    private val pathCache = HashMap<String, List<Pair<Double, Double>>>()

    /**
     * 노선이 실제로 달리는 도로 모양 (시청 BIS 지도가 그리는 선).
     * 도로 구간(link)들을 순서대로 이어 붙인 좌표를 돌려준다. 춘천 노선이 아니거나 못 받으면 null
     * → 그때는 정류장끼리 직선으로 잇는다.
     */
    suspend fun routePath(routeId: String): List<Pair<Double, Double>>? = withContext(Dispatchers.IO) {
        if (!routeId.startsWith("CCB")) return@withContext null
        val id = digits(routeId) ?: return@withContext null
        synchronized(pathCache) { pathCache[id] }?.let { return@withContext it }
        runCatching {
            val request = Request.Builder()
                .url("${BIS_HOST}/rest/api/v1/rbs/route/link/all?entity.entityId=$id")
                .header("Accept", "application/json").build()
            val body = client.newCall(request).execute().use { res ->
                if (!res.isSuccessful) throw IllegalStateException("HTTP ${res.code}")
                res.body.string()
            }
            val features = JSONObject(body).optJSONArray("features") ?: JSONArray()
            val links = (0 until features.length()).map { features.getJSONObject(it) }
                .sortedBy { it.optJSONObject("properties")?.optInt("linkOrder", 0) ?: 0 }
            val points = ArrayList<Pair<Double, Double>>()
            links.forEach { link ->
                val geometry = link.optJSONObject("geometry") ?: return@forEach
                val coords = geometry.optJSONArray("coordinates") ?: return@forEach
                // LineString: [[lng, lat], …] / MultiLineString: [[[lng, lat], …], …]
                val lines = if (geometry.optString("type") == "LineString") listOf(coords)
                    else (0 until coords.length()).mapNotNull { coords.optJSONArray(it) }
                lines.forEach { line ->
                    for (i in 0 until line.length()) {
                        val p = line.optJSONArray(i) ?: continue
                        val lng = p.optDouble(0)
                        val lat = p.optDouble(1)
                        if (lat.isNaN() || lng.isNaN()) continue
                        // 구간끼리 맞닿는 점이 겹치면 하나만
                        if (points.lastOrNull() != lat to lng) points.add(lat to lng)
                    }
                }
            }
            points.takeIf { it.size >= 2 }
        }.onFailure { logFailure("route path $routeId", it) }.getOrNull()?.also { synchronized(pathCache) { pathCache[id] = it } }
    }

    /**
     * 시청 BIS 는 공개 API 가 아니라 주소가 바뀌면 조용히 TAGO 값으로 돌아간다 — 정확도가 떨어져도 모른다.
     * 개발 빌드에서만 실패를 남긴다: adb logcat -s ChuncheonBis
     */
    private fun logFailure(what: String, e: Throwable) {
        if (BuildConfig.DEBUG) Log.w("ChuncheonBis", "$what 실패: ${e.javaClass.simpleName} ${e.message}")
    }

    private fun digits(id: String): String? = id.filter { it.isDigit() }.takeIf { it.isNotEmpty() }
}
