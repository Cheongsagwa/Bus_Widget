package com.cheon.ccbuswidget.data.api

import android.content.Context
import com.cheon.ccbuswidget.data.api.TagoApi.REALTIME_TTL
import com.cheon.ccbuswidget.data.api.TagoApi.cachedItems
import com.cheon.ccbuswidget.data.api.TagoApi.prefetch
import com.cheon.ccbuswidget.data.model.BusArrival
import com.cheon.ccbuswidget.data.model.BusLocation
import com.cheon.ccbuswidget.data.model.BusRoute
import com.cheon.ccbuswidget.data.model.BusStop
import com.cheon.ccbuswidget.data.model.RouteDetail
import com.cheon.ccbuswidget.data.model.RouteStop
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.async
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * 국토교통부(TAGO) 버스 관련 오픈 API 클라이언트.
 *
 *  - 버스정류소정보 : https://www.data.go.kr/data/15098534/openapi.do
 *  - 버스도착정보   : https://www.data.go.kr/data/15098530/openapi.do
 *
 * 공공데이터포털에서 위 두 서비스의 활용신청을 하고 발급받은 서비스키가 필요하다.
 *
 * ## 속도
 * TAGO 서버는 한 번 부를 때마다 수백 ms~수 초가 걸린다. 그래서
 *  - 잘 바뀌지 않는 정보(노선 목록 · 노선 경로 · 노선 정보 · 정류장 경유 노선 · 검색 결과)는
 *    메모리 + 디스크(cacheDir/tago)에 저장해 두고 다시 부르지 않는다. ([cachedItems])
 *  - 도시 전체 정류장 · 노선 목록을 한 번 받아 두고([prefetch]) 검색 · 주변 정류장은 폰 안에서 바로 찾는다.
 *  - 실시간 정보(도착 예정 · 버스 위치)만 매번 서버에 묻는다.
 */
object TagoApi {

    private const val BASE = "https://apis.data.go.kr/1613000"
    private const val STOP_SERVICE = "$BASE/BusSttnInfoInqireService"
    private const val ARRIVAL_SERVICE = "$BASE/ArvlInfoInqireService"
    private const val ROUTE_SERVICE = "$BASE/BusRouteInfoInqireService"
    private const val LOCATION_SERVICE = "$BASE/BusLcInfoInqireService"

    /** [busy] = 한도 · 붐빔처럼 잠시 뒤 다시 하면 되는 실패 */
    class ApiException(message: String, val busy: Boolean = false) : Exception(message)

    /**
     * 화면에 보여 줄 문구 — 서버 원문(영문 코드 등)은 보이지 않고 세 가지로만 나눈다.
     * 원문은 개발 빌드 logcat(TagoApi)에 남긴다.
     */
    fun userMessage(e: Throwable, fallback: String): String {
        if (com.cheon.ccbuswidget.BuildConfig.DEBUG) android.util.Log.w("TagoApi", "${e.javaClass.simpleName}: ${e.message}")
        return when {
            e is java.io.IOException -> "인터넷 연결을 확인해 주세요"
            e is ApiException && e.busy -> BUSY
            else -> fallback
        }
    }

    private const val BUSY = "버스 정보 서버가 붐벼요. 잠시 뒤 다시 시도해 주세요."

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            // 쉬는 연결을 오래 붙잡아 두지 않는다 — 서버가 열린 연결 수를 '세션'으로 센다
            .connectionPool(okhttp3.ConnectionPool(MAX_PARALLEL, 20, TimeUnit.SECONDS))
            .build()
    }

    /**
     * TAGO 서버는 자기 연결 30개가 차면 5초쯤 기다리다 '가용한 세션이 존재하지 않습니다. (30/30)'(코드 99)을 준다.
     * 우리 키만의 한도가 아니라 우리가 안 불러도 난다 → 앱에서 없앨 수는 없고, 보태지 않도록 동시 요청만 묶는다.
     * 막혔을 때의 대비는 [arrivals](시청 BIS) · [cachedItems](지난 저장분).
     */
    private const val MAX_PARALLEL = 4
    private val gate = java.util.concurrent.Semaphore(MAX_PARALLEL, true)

    private const val MINUTE = 60_000L
    private const val DAY = 24 * 60 * MINUTE
    /** 노선 · 정류장처럼 거의 안 바뀌는 정보 */
    private const val STATIC_TTL = 7 * DAY
    /** 검색어별 결과 */
    private const val SEARCH_TTL = DAY

    @Volatile private var cacheDir: File? = null
    private val background = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** 디스크 캐시 위치를 잡는다. 앱이 켜질 때 한 번 부르면 된다 (안 불러도 메모리 캐시는 동작). */
    fun init(context: Context) {
        if (cacheDir == null) cacheDir = File(context.applicationContext.cacheDir, "tago").apply { mkdirs() }
    }

    /**
     * 도시 전체 정류장 · 노선 목록을 미리 받아 둔다 (백그라운드, 이미 있으면 아무것도 안 함).
     * 받아 두면 검색 · 주변 정류장 찾기가 서버를 거치지 않고 즉시 끝난다.
     */
    fun prefetch(serviceKey: String, cityCode: String) {
        if (serviceKey.isBlank()) return
        ensureStopIndex(serviceKey, cityCode)
        background.launch { runCatching { allRoutes(serviceKey, cityCode) } }
    }

    // ---------------------------------------------------------------- 공개 API

    /**
     * 정류소 이름으로 검색 (예: "명동", "춘천역").
     * 도시 전체 정류장 목록이 받아져 있으면 폰 안에서 바로 찾고, 아직이면 서버에 묻는다.
     */
    suspend fun searchStops(
        serviceKey: String,
        cityCode: String,
        keyword: String
    ): List<BusStop> = withContext(Dispatchers.IO) {
        stopIndexFor(cityCode)?.let { return@withContext filterStops(it, keyword) }
        ensureStopIndex(serviceKey, cityCode)

        val url = urlBuilder("$STOP_SERVICE/getSttnNoList", serviceKey)
            .addQueryParameter("cityCode", cityCode)
            .addQueryParameter("nodeNm", keyword)
            .addQueryParameter("numOfRows", "100")
            .addQueryParameter("pageNo", "1")
            .build()

        cachedItems(url, SEARCH_TTL).mapNotNull(::parseStop).distinctBy { it.nodeId }
    }

    /**
     * GPS 좌표 주변(반경 500m) 정류소.
     * 도시 전체 정류장 목록이 있으면 폰 안에서 거리로 골라 즉시 돌려준다.
     */
    suspend fun nearbyStops(
        serviceKey: String,
        lat: Double,
        lng: Double
    ): List<BusStop> = withContext(Dispatchers.IO) {
        stopIndex?.second?.let { all ->
            // 위도 · 경도 차이로 반경 밖 정류장을 먼저 걸러 내고(덧셈 · 비교뿐), 남은 것만 정확한 거리를 잰다
            val dLat = 500.0 / 111_320.0
            val dLng = dLat / Math.cos(Math.toRadians(lat)).coerceAtLeast(0.01)
            return@withContext all
                .mapNotNull { s ->
                    val la = s.gpsLat ?: return@mapNotNull null
                    val ln = s.gpsLng ?: return@mapNotNull null
                    if (Math.abs(la - lat) > dLat || Math.abs(ln - lng) > dLng) return@mapNotNull null
                    s to distanceMeters(lat, lng, la, ln)
                }
                .filter { it.second <= 500.0 }
                .sortedBy { it.second }
                .take(50)
                .map { it.first }
        }
        val url = urlBuilder("$STOP_SERVICE/getCrdntPrxmtSttnList", serviceKey)
            .addQueryParameter("gpsLati", lat.toString())
            .addQueryParameter("gpsLong", lng.toString())
            .addQueryParameter("numOfRows", "50")
            .addQueryParameter("pageNo", "1")
            .build()

        items(get(url)).mapNotNull(::parseStop).distinctBy { it.nodeId }
    }

    /** 해당 정류소를 경유하는 전체 노선 목록 */
    suspend fun routesOfStop(
        serviceKey: String,
        cityCode: String,
        nodeId: String
    ): List<BusRoute> = withContext(Dispatchers.IO) {
        val url = urlBuilder("$STOP_SERVICE/getSttnThrghRouteList", serviceKey)
            .addQueryParameter("cityCode", cityCode)
            .addQueryParameter("nodeid", nodeId)
            .addQueryParameter("nodeId", nodeId)
            .addQueryParameter("numOfRows", "200")
            .addQueryParameter("pageNo", "1")
            .build()

        // 정류장을 지나는 노선은 거의 안 바뀐다 → 7일 캐시
        cachedItems(url, STATIC_TTL).mapNotNull { o ->
            val no = o.optString("routeno").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            BusRoute(
                routeId = o.optString("routeid"),
                routeNo = no,
                routeType = o.optString("routetp").takeIf { it.isNotBlank() },
                startNode = o.optString("startnodenm").takeIf { it.isNotBlank() },
                endNode = o.optString("endnodenm").takeIf { it.isNotBlank() }
            )
        }.distinctBy { it.routeNo }
            .sortedWith(compareBy({ it.routeNo.toIntOrNull() ?: Int.MAX_VALUE }, { it.routeNo }))
    }

    /** 정류소의 현재 도착 예정 정보 전체 */
    suspend fun arrivals(
        serviceKey: String,
        cityCode: String,
        nodeId: String,
        /** true 면 잠깐 저장해 둔 결과를 쓰지 않고 서버에서 새로 받는다 (새로고침 버튼) */
        fresh: Boolean = false
    ): List<BusArrival> = withContext(Dispatchers.IO) {
        // 기다림을 끊을 수 있게 따로 돌린다 (늦게 온 답은 메모리에 남아 다음 요청이 쓴다)
        val tago = background.async { runCatching { tagoArrivals(serviceKey, cityCode, nodeId, fresh, retry = false) } }
        // 춘천 노선은 시청 BIS 의 정류장별 도착 예정(10초마다 갱신)으로 더 정확하게 바꾼다
        withTimeoutOrNull(TAGO_WAIT_MS) { tago.await() }?.getOrNull()
            ?.let { return@withContext ChuncheonBis.refine(nodeId, it, fresh) }

        // TAGO 가 막혔거나 느림 → 시청 BIS 만으로 만든다
        val routes = runCatching { routesOfStop(serviceKey, cityCode, nodeId) }.getOrDefault(emptyList())
        ChuncheonBis.arrivals(nodeId, routes, fresh)?.let { return@withContext it }

        val list = tago.await().getOrElse { tagoArrivals(serviceKey, cityCode, nodeId, fresh, retry = true) }
        ChuncheonBis.refine(nodeId, list, fresh)
    }

    /** TAGO 답을 이만큼 기다려 보고 시청 BIS 로 넘어간다 (보통 1초 안팎, 막히면 5초 뒤 오류) */
    private const val TAGO_WAIT_MS = 2_500L

    private fun tagoArrivals(
        serviceKey: String, cityCode: String, nodeId: String, fresh: Boolean, retry: Boolean
    ): List<BusArrival> {
        val url = urlBuilder("$ARRIVAL_SERVICE/getSttnAcctoArvlPrearngeInfoList", serviceKey)
            .addQueryParameter("cityCode", cityCode)
            .addQueryParameter("nodeId", nodeId)
            .addQueryParameter("nodeid", nodeId)
            .addQueryParameter("numOfRows", "100")
            .addQueryParameter("pageNo", "1")
            .build()

        return realtimeItems(url, fresh, retry).mapNotNull { o ->
            val no = o.optString("routeno").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            BusArrival(
                routeId = o.optString("routeid"),
                routeNo = no,
                routeType = o.optString("routetp").takeIf { it.isNotBlank() },
                arrTimeSec = o.optInt("arrtime", -1),
                prevStationCount = o.optInt("arrprevstationcnt", -1),
                vehicleType = o.optString("vehicletp").takeIf { it.isNotBlank() }
            )
        }.filter { it.arrTimeSec >= 0 }
            .sortedBy { it.arrTimeSec }
    }

    /** 노선이 지나는 정류소 전체 목록 (순번 순) */
    suspend fun routeStops(
        serviceKey: String,
        cityCode: String,
        routeId: String
    ): List<RouteStop> = withContext(Dispatchers.IO) {
        val url = urlBuilder("$ROUTE_SERVICE/getRouteAcctoThrghSttnList", serviceKey)
            .addQueryParameter("cityCode", cityCode)
            .addQueryParameter("routeId", routeId)
            .addQueryParameter("numOfRows", "500")
            .addQueryParameter("pageNo", "1")
            .build()

        // 노선 경로(경유 정류장)는 거의 안 바뀐다 → 7일 캐시
        cachedItems(url, STATIC_TTL).mapNotNull { o ->
            val id = o.optString("nodeid").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            RouteStop(
                nodeId = id,
                nodeName = o.optString("nodenm"),
                nodeNo = o.optString("nodeno").takeIf { it.isNotBlank() && it != "null" },
                order = o.optInt("nodeord", 0),
                lat = o.optDouble("gpslati").takeIf { !it.isNaN() },
                lng = o.optDouble("gpslong").takeIf { !it.isNaN() },
                upDown = o.optString("updowncd").takeIf { it.isNotBlank() }
            )
        }.sortedBy { it.order }
    }

    /** 노선 기본 정보 (기점/종점, 첫차/막차, 배차간격) */
    suspend fun routeDetail(
        serviceKey: String,
        cityCode: String,
        routeId: String
    ): RouteDetail? = withContext(Dispatchers.IO) {
        val url = urlBuilder("$ROUTE_SERVICE/getRouteInfoIem", serviceKey)
            .addQueryParameter("cityCode", cityCode)
            .addQueryParameter("routeId", routeId)
            .build()

        cachedItems(url, STATIC_TTL).firstOrNull()?.let { o ->
            RouteDetail(
                routeId = o.optString("routeid").ifBlank { routeId },
                routeNo = o.optString("routeno"),
                routeType = o.optString("routetp").takeIf { it.isNotBlank() },
                startNode = o.optString("startnodenm").takeIf { it.isNotBlank() },
                endNode = o.optString("endnodenm").takeIf { it.isNotBlank() },
                firstBus = hhmm(o.optString("startvehicletime")),
                lastBus = hhmm(o.optString("endvehicletime")),
                intervalMin = o.optString("intervaltime").takeIf { it.isNotBlank() && it != "null" }
            )
        }
    }

    /**
     * 노선 번호로 검색 (검색 화면에서 쓴다).
     * 도시 전체 노선 목록(한 번 받아 7일 보관)에서 폰 안에서 바로 찾는다.
     * 목록을 못 받으면 예전처럼 서버에 번호로 묻는다. 번호를 비우면 전체 노선.
     */
    suspend fun searchRoutes(
        serviceKey: String,
        cityCode: String,
        routeNo: String
    ): List<RouteDetail> = withContext(Dispatchers.IO) {
        val all = runCatching { allRoutes(serviceKey, cityCode) }.getOrNull()
        if (!all.isNullOrEmpty()) return@withContext filterRoutes(all, routeNo)

        val url = urlBuilder("$ROUTE_SERVICE/getRouteNoList", serviceKey)
            .addQueryParameter("cityCode", cityCode)
            .apply { if (routeNo.isNotBlank()) addQueryParameter("routeNo", routeNo) }
            .addQueryParameter("numOfRows", "200")
            .addQueryParameter("pageNo", "1")
            .build()
        cachedItems(url, SEARCH_TTL).mapNotNull(::parseRouteDetail).distinctBy { it.routeId }
    }

    /** 노선을 달리는 버스들의 현재 위치 */
    suspend fun busLocations(
        serviceKey: String,
        cityCode: String,
        routeId: String,
        /** true 면 잠깐 저장해 둔 결과를 쓰지 않고 서버에서 새로 받는다 (새로고침 버튼) */
        fresh: Boolean = false
    ): List<BusLocation> = withContext(Dispatchers.IO) {
        val url = urlBuilder("$LOCATION_SERVICE/getRouteAcctoBusLcList", serviceKey)
            .addQueryParameter("cityCode", cityCode)
            .addQueryParameter("routeId", routeId)
            .addQueryParameter("numOfRows", "100")
            .addQueryParameter("pageNo", "1")
            .build()

        realtimeItems(url, fresh).map { o ->
            BusLocation(
                vehicleNo = o.optString("vehicleno"),
                nodeId = o.optString("nodeid").takeIf { it.isNotBlank() },
                nodeName = o.optString("nodenm").takeIf { it.isNotBlank() },
                order = o.optInt("nodeord", -1),
                lat = o.optDouble("gpslati").takeIf { !it.isNaN() },
                lng = o.optDouble("gpslong").takeIf { !it.isNaN() }
            )
        }
    }

    // ---------------------------------------------------------------- 도시 전체 목록 (로컬 검색용)

    /** 도시코드 → 그 도시의 전체 정류장 */
    @Volatile private var stopIndex: Pair<String, List<BusStop>>? = null
    private var stopIndexJob: Job? = null
    private var stopIndexFailedAt = 0L
    @Volatile private var routeIndex: Pair<String, List<RouteDetail>>? = null

    private fun stopIndexFor(cityCode: String): List<BusStop>? =
        stopIndex?.takeIf { it.first == cityCode }?.second

    /** 전체 정류장 목록이 없으면 백그라운드로 받기 시작한다. 실패하면 10분 뒤에 다시 시도. */
    private fun ensureStopIndex(serviceKey: String, cityCode: String) {
        synchronized(this) {
            if (stopIndexFor(cityCode) != null) return
            if (stopIndexJob?.isActive == true) return
            if (System.currentTimeMillis() - stopIndexFailedAt < 10 * MINUTE) return
            stopIndexJob = background.launch {
                val all = runCatching { loadAllStops(serviceKey, cityCode) }.getOrNull()
                if (all.isNullOrEmpty()) stopIndexFailedAt = System.currentTimeMillis()
                else stopIndex = cityCode to all
            }
        }
    }

    /** 이름 없이 정류장 목록을 부르면 도시 전체가 온다 (1000개씩, 춘천은 2~3쪽) */
    private fun loadAllStops(serviceKey: String, cityCode: String): List<BusStop> {
        val all = mutableListOf<BusStop>()
        for (page in 1..10) {
            val url = urlBuilder("$STOP_SERVICE/getSttnNoList", serviceKey)
                .addQueryParameter("cityCode", cityCode)
                .addQueryParameter("numOfRows", "1000")
                .addQueryParameter("pageNo", page.toString())
                .build()
            val batch = cachedItems(url, STATIC_TTL).mapNotNull(::parseStop)
            all += batch
            if (batch.size < 1000) break
        }
        return all.distinctBy { it.nodeId }
    }

    /** 도시 전체 노선 (한 번 받아 메모리 + 디스크 7일) */
    private fun allRoutes(serviceKey: String, cityCode: String): List<RouteDetail> {
        routeIndex?.takeIf { it.first == cityCode }?.let { return it.second }
        val url = urlBuilder("$ROUTE_SERVICE/getRouteNoList", serviceKey)
            .addQueryParameter("cityCode", cityCode)
            .addQueryParameter("numOfRows", "1000")
            .addQueryParameter("pageNo", "1")
            .build()
        val all = cachedItems(url, STATIC_TTL).mapNotNull(::parseRouteDetail).distinctBy { it.routeId }
        if (all.isNotEmpty()) routeIndex = cityCode to all
        return all
    }

    private fun normalize(text: String) = text.replace(" ", "").lowercase()

    @Volatile private var nameCache: Pair<List<BusStop>, List<String>>? = null

    /** [all] 의 정류장 이름을 검색용으로 정리한 목록 (같은 목록이면 다시 만들지 않는다) */
    private fun normalizedNames(all: List<BusStop>): List<String> {
        nameCache?.takeIf { it.first === all }?.let { return it.second }
        return all.map { normalize(it.nodeName) }.also { nameCache = all to it }
    }

    /** 서버 검색과 같은 '포함' 검색. 이름이 검색어와 같은 것 → 검색어로 시작하는 것 → 나머지 순 */
    private fun filterStops(all: List<BusStop>, keyword: String): List<BusStop> {
        val q = normalize(keyword)
        if (q.isEmpty()) return emptyList()
        // 정류장 이름 정리(공백 제거 · 소문자)는 목록당 한 번만 해 두고 글자를 칠 때마다 다시 쓴다
        val names = normalizedNames(all)
        return all.indices.asSequence()
            .map { all[it] to names[it] }
            .filter { (_, name) -> name.contains(q) }
            .sortedWith(compareBy<Pair<BusStop, String>>({ (_, name) ->
                when {
                    name == q -> 0
                    name.startsWith(q) -> 1
                    else -> 2
                }
            }, { (stop, _) -> stop.nodeName }))
            .map { it.first }
            .take(100)
            .toList()
    }

    /** 번호 '포함' 검색. 같은 번호 → 그 번호로 시작 → 나머지, 같은 순위 안에서는 번호 순 */
    private fun filterRoutes(all: List<RouteDetail>, routeNo: String): List<RouteDetail> {
        val q = normalize(routeNo)
        val hits = if (q.isEmpty()) all else all.filter { normalize(it.routeNo).contains(q) }
        return hits.sortedWith(compareBy<RouteDetail>({
            val no = normalize(it.routeNo)
            when {
                q.isEmpty() -> 0
                no == q -> 0
                no.startsWith(q) -> 1
                else -> 2
            }
        }, { it.routeNo.takeWhile { c -> c.isDigit() }.toIntOrNull() ?: Int.MAX_VALUE }, { it.routeNo }))
    }

    private fun distanceMeters(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
        val r = 6_371_000.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLng = Math.toRadians(lng2 - lng1)
        val a = Math.sin(dLat / 2).let { it * it } +
            Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) *
            Math.sin(dLng / 2).let { it * it }
        return 2 * r * Math.asin(Math.sqrt(a))
    }

    private fun parseStop(o: JSONObject): BusStop? {
        val id = o.optString("nodeid").takeIf { it.isNotBlank() } ?: return null
        return BusStop(
            nodeId = id,
            nodeName = o.optString("nodenm"),
            nodeNo = o.optString("nodeno").takeIf { it.isNotBlank() && it != "null" },
            gpsLat = o.optDouble("gpslati").takeIf { !it.isNaN() },
            gpsLng = o.optDouble("gpslong").takeIf { !it.isNaN() }
        )
    }

    private fun parseRouteDetail(o: JSONObject): RouteDetail? {
        val id = o.optString("routeid").takeIf { it.isNotBlank() } ?: return null
        return RouteDetail(
            routeId = id,
            routeNo = o.optString("routeno"),
            routeType = o.optString("routetp").takeIf { it.isNotBlank() },
            startNode = o.optString("startnodenm").takeIf { it.isNotBlank() },
            endNode = o.optString("endnodenm").takeIf { it.isNotBlank() },
            firstBus = hhmm(o.optString("startvehicletime")),
            lastBus = hhmm(o.optString("endvehicletime")),
            intervalMin = o.optString("intervaltime").takeIf { it.isNotBlank() && it != "null" }
        )
    }

    // ---------------------------------------------------------------- 응답 캐시

    /**
     * 메모리 캐시. 키 = 서비스키를 뺀 주소 (키를 바꿔도 같은 데이터는 그대로 쓴다).
     * 이미 해석한 목록을 담아 두어 다시 쓸 때 JSON 을 또 해석하지 않는다.
     * 도시 전체 정류장처럼 큰 응답은 따로 목록(stopIndex)으로 들고 있으므로 여기엔 넣지 않는다.
     */
    private val memoryCache = object : LinkedHashMap<String, Pair<Long, List<JSONObject>>>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<Long, List<JSONObject>>>?) =
            size > 200
    }
    private const val MEMORY_CACHE_MAX_CHARS = 64 * 1024

    /**
     * [ttlMs] 안에 받아 둔 응답이 있으면 서버를 부르지 않고 그걸 쓴다 (메모리 → 디스크 → 서버 순).
     * 응답은 한 번만 해석한다. 오류 응답은 저장하지 않는다(해석 단계에서 예외).
     */
    private fun cachedItems(url: HttpUrl, ttlMs: Long): List<JSONObject> {
        val key = url.newBuilder().removeAllQueryParameters("serviceKey").build().toString()
        val now = System.currentTimeMillis()
        synchronized(memoryCache) {
            memoryCache[key]?.let { (savedAt, list) -> if (now - savedAt < ttlMs) return list }
        }
        val file = cacheDir?.let { File(it, sha1(key)) }
        val fromDisk = file?.takeIf { it.exists() && now - it.lastModified() < ttlMs }
            ?.let { f -> runCatching { f.readText() }.getOrNull()?.takeIf { it.isNotBlank() }?.let { f.lastModified() to it } }
        val (savedAt, body, list) = if (fromDisk != null) {
            Triple(fromDisk.first, fromDisk.second, items(fromDisk.second))
        } else try {
            val fetched = get(url)
            Triple(now, fetched, items(fetched))
        } catch (e: Exception) {
            // 새로 못 받으면 기간이 지난 저장분이라도 쓴다 (노선 · 정류장은 거의 안 바뀐다)
            val old = file?.let { f -> runCatching { items(f.readText()) }.getOrNull() }
            if (old.isNullOrEmpty()) throw e
            return old
        }
        if (fromDisk == null) file?.let { runCatching { it.writeText(body) } }
        if (body.length <= MEMORY_CACHE_MAX_CHARS) synchronized(memoryCache) { memoryCache[key] = savedAt to list }
        return list
    }

    /** 실시간 정보(도착 예정 · 버스 위치)를 이만큼은 같이 쓴다 */
    private const val REALTIME_TTL = 10_000L

    /**
     * 실시간 응답은 디스크에 두지 않고 메모리에만 [REALTIME_TTL] 동안 둔다.
     * 위젯 · 앱 화면 · 승하차 알람이 같은 정류장을 거의 동시에 물을 때 서버를 한 번만 부른다.
     */
    private fun realtimeItems(url: HttpUrl, fresh: Boolean = false, retry: Boolean = true): List<JSONObject> {
        val key = url.newBuilder().removeAllQueryParameters("serviceKey").build().toString()
        val now = System.currentTimeMillis()
        if (!fresh) synchronized(memoryCache) {
            memoryCache[key]?.let { (savedAt, list) -> if (now - savedAt < REALTIME_TTL) return list }
        }
        val list = items(get(url, retry))
        synchronized(memoryCache) { memoryCache[key] = now to list }
        return list
    }

    private fun sha1(text: String): String =
        MessageDigest.getInstance("SHA-1").digest(text.toByteArray())
            .joinToString("") { "%02x".format(it) }

    // ---------------------------------------------------------------- 내부 구현

    /** "0609" / "06:09" / "0609 " 등을 "06:09" 로 */
    private fun hhmm(raw: String?): String? {
        val digits = raw?.filter { it.isDigit() } ?: return null
        return when {
            digits.length >= 4 -> "${digits.substring(0, 2)}:${digits.substring(2, 4)}"
            else -> null
        }
    }

    private fun urlBuilder(endpoint: String, serviceKey: String): HttpUrl.Builder {
        val builder = endpoint.toHttpUrlOrThrow().newBuilder()
        // 포털에서 주는 키는 "Encoding"(%가 포함) / "Decoding" 두 가지가 있다.
        // 이미 인코딩된 키를 다시 인코딩하면 인증에 실패하므로 구분해서 넣는다.
        if (serviceKey.contains('%')) {
            builder.addEncodedQueryParameter("serviceKey", serviceKey)
        } else {
            builder.addQueryParameter("serviceKey", serviceKey)
        }
        builder.addQueryParameter("_type", "json")
        return builder
    }

    private fun String.toHttpUrlOrThrow(): HttpUrl =
        this.toHttpUrlOrNull() ?: throw ApiException("잘못된 주소: $this")

    /**
     * 동기화 서버가 있으면 TAGO 를 서버를 거쳐 부른다 (sync-server/src/tago.js).
     * 서버가 같은 요청을 묶고 잠깐 기억해서, 모든 사용자가 나눠 쓰는 키의 동시 연결(최대 30)을 덜 잡는다.
     * 서버에 닿지 못하면 TAGO 를 직접 부른다.
     */
    private val proxyBase: HttpUrl? by lazy {
        com.cheon.ccbuswidget.BuildConfig.SYNC_URL.trim().trimEnd('/').takeIf { it.isNotBlank() }
            ?.let { "$it/tago/".toHttpUrlOrNull() }
    }

    private fun viaProxy(url: HttpUrl): HttpUrl? {
        val base = proxyBase ?: return null
        val segs = url.pathSegments // [1613000, 서비스, 오퍼레이션]
        if (url.host != "apis.data.go.kr" || segs.size != 3) return null
        val b = base.newBuilder().addPathSegment(segs[1]).addPathSegment(segs[2])
        for (i in 0 until url.querySize) {
            val name = url.queryParameterName(i)
            if (name != "serviceKey") b.addQueryParameter(name, url.queryParameterValue(i))
        }
        return b.build()
    }

    private val SESSION_FULL = Regex("\"resultMsg\"\\s*:\\s*\"[^\"]*세션")

    /** [retry]: 서버 연결이 꽉 찼을 때 한 번 더 물을지 (한 번에 5초쯤 걸린다) */
    private fun get(url: HttpUrl, retry: Boolean = true): String {
        viaProxy(url)?.let { proxied ->
            try {
                return fetch(proxied, retry)
            } catch (e: java.io.IOException) {
                // 서버에 닿지 못함 → 직접
            } catch (e: ProxyDown) {
                // 서버 자체 오류 → 직접
            }
        }
        return fetch(url, retry)
    }

    /** 중계 서버가 TAGO 답이 아닌 자기 오류를 냈을 때 */
    private class ProxyDown : Exception()

    private fun fetch(url: HttpUrl, retry: Boolean): String {
        val proxied = url.host != "apis.data.go.kr"
        val request = Request.Builder().url(url).header("Accept", "application/json").build()
        repeat(2) { attempt ->
            val body = withGate {
                client.newCall(request).execute().use { res ->
                    val text = res.body.string()
                    if (!res.isSuccessful) {
                        if (proxied && (res.code >= 500 || res.code == 404)) throw ProxyDown()
                        throw ApiException("서버 오류 (HTTP ${res.code})", busy = res.code == 429 || res.code >= 500)
                    }
                    text
                }
            }
            if (!SESSION_FULL.containsMatchIn(body)) return body
            if (!retry) throw ApiException(BUSY, busy = true)
            if (attempt == 0) Thread.sleep(500)
        }
        throw ApiException(BUSY, busy = true)
    }

    private inline fun <T> withGate(block: () -> T): T {
        gate.acquire()
        try { return block() } finally { gate.release() }
    }

    /** response.body.items.item 을 JSONObject 리스트로 변환 */
    private fun items(raw: String): List<JSONObject> {
        val text = raw.trim()
        if (text.isEmpty()) return emptyList()

        // 인증 실패 등은 JSON 요청이어도 XML 로 돌아오는 경우가 있다.
        if (text.startsWith("<")) {
            val msg = parseXmlError(text)
            throw ApiException(msg, busy = text.contains("LIMITED_NUMBER_OF_SERVICE_REQUESTS"))
        }

        val root = try {
            JSONObject(text)
        } catch (e: Exception) {
            throw ApiException("응답을 해석할 수 없습니다. 서비스키와 활용신청 상태를 확인해 주세요.").apply { initCause(e) }
        }

        val response = root.optJSONObject("response") ?: throw ApiException("알 수 없는 응답 형식")
        val header = response.optJSONObject("header")
        val code = header?.optString("resultCode")
        if (code != null && code.isNotBlank() && code != "00" && code != "0") {
            val msg = header.optString("resultMsg").ifBlank { "API 오류 ($code)" }
            // 22: 호출 한도 · '세션': TAGO 서버 연결이 꽉 참
            throw ApiException(msg, busy = code == "22" || msg.contains("세션"))
        }

        val bodyObj = response.opt("body")
        if (bodyObj !is JSONObject) return emptyList()

        val itemsAny = bodyObj.opt("items")
        if (itemsAny !is JSONObject) return emptyList()   // 결과 없으면 "" 로 온다

        return when (val item = itemsAny.opt("item")) {
            is JSONArray -> (0 until item.length()).mapNotNull { item.optJSONObject(it) }
            is JSONObject -> listOf(item)
            else -> emptyList()
        }
    }

    private fun parseXmlError(xml: String): String {
        val msg = Regex("<returnAuthMsg>(.*?)</returnAuthMsg>").find(xml)?.groupValues?.get(1)
            ?: Regex("<errMsg>(.*?)</errMsg>").find(xml)?.groupValues?.get(1)
            ?: Regex("<resultMsg>(.*?)</resultMsg>").find(xml)?.groupValues?.get(1)
        return when {
            msg == null -> "API 호출에 실패했습니다."
            msg.contains("SERVICE_KEY_IS_NOT_REGISTERED") ->
                "등록되지 않은 서비스키입니다. 공공데이터포털에서 해당 API 활용신청이 승인됐는지 확인해 주세요."
            msg.contains("LIMITED_NUMBER_OF_SERVICE_REQUESTS") ->
                "일일 호출 한도를 초과했습니다."
            else -> msg
        }
    }
}

