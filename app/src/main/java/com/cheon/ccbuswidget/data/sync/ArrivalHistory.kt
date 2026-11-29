package com.cheon.ccbuswidget.data.sync

import com.cheon.ccbuswidget.BuildConfig
import com.cheon.ccbuswidget.data.local.TimetableSection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * 과거 도착 기록 — 이 정류장에 이 노선 버스가 어제 · 그저께 · 3일 전 몇 시에 왔는지.
 * 동기화 서버가 즐겨찾기한 춘천 노선만 1분마다 모은다 (sync-server/src/history.js).
 * 기록이 없는 날은 빼고 돌려준다. 받지 못하면 빈 목록.
 */
object ArrivalHistory {

    private val http = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build()

    /** 지난 기록은 하루 동안 안 바뀐다 — (노선, 정류장, 받은 날짜) 로 기억해 둔다 */
    private val cache = HashMap<String, List<TimetableSection>>()

    private val titles = mapOf(1 to "어제 도착", 2 to "그저께 도착", 3 to "3일 전 도착")

    suspend fun load(routeId: String, nodeId: String): List<TimetableSection> = withContext(Dispatchers.IO) {
        if (BuildConfig.SYNC_URL.isBlank() || !routeId.startsWith("CCB") || nodeId.isBlank()) {
            return@withContext emptyList()
        }
        val key = "$routeId|$nodeId|${java.time.LocalDate.now()}"
        synchronized(cache) { cache[key] }?.let { return@withContext it }
        val url = (BuildConfig.SYNC_URL.trimEnd('/') + "/history").toHttpUrlOrNull()?.newBuilder()
            ?.addQueryParameter("route", routeId)
            ?.addQueryParameter("node", nodeId)
            ?.build() ?: return@withContext emptyList()
        runCatching {
            val body = http.newCall(Request.Builder().url(url).build()).execute().use { res ->
                if (!res.isSuccessful) error("HTTP ${res.code}")
                res.body.string()
            }
            val days = JSONObject(body).optJSONArray("days") ?: return@runCatching emptyList()
            (0 until days.length()).mapNotNull { i ->
                val d = days.optJSONObject(i) ?: return@mapNotNull null
                val times = d.optJSONArray("times") ?: return@mapNotNull null
                val list = (0 until times.length()).map { times.optString(it) }.filter { it.isNotBlank() }
                val title = titles[d.optInt("ago")] ?: return@mapNotNull null
                if (list.isEmpty()) null else TimetableSection(title, list)
            }
        }.getOrNull()?.also { synchronized(cache) { cache[key] = it } } ?: emptyList()
    }
}
