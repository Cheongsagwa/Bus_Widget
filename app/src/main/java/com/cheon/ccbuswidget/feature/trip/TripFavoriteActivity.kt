package com.cheon.ccbuswidget.feature.trip

import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cheon.ccbuswidget.R
import com.cheon.ccbuswidget.data.api.TagoApi
import com.cheon.ccbuswidget.data.local.WidgetStore
import com.cheon.ccbuswidget.data.model.FavoriteTrip
import com.cheon.ccbuswidget.data.model.RouteDetail
import com.cheon.ccbuswidget.data.model.RouteStop
import com.cheon.ccbuswidget.feature.stopdetail.RouteBadge
import com.cheon.ccbuswidget.ui.oneui.OneUi
import com.cheon.ccbuswidget.ui.oneui.OneUiButton
import com.cheon.ccbuswidget.ui.oneui.OneUiCard
import com.cheon.ccbuswidget.ui.oneui.OneUiDivider
import com.cheon.ccbuswidget.ui.oneui.OneUiFootnote
import com.cheon.ccbuswidget.ui.oneui.OneUiGroupLabel
import com.cheon.ccbuswidget.ui.oneui.OneUiRow
import com.cheon.ccbuswidget.ui.oneui.OneUiScreen
import com.cheon.ccbuswidget.ui.oneui.OneUiTextField
import com.cheon.ccbuswidget.ui.theme.CcBusTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/**
 * 경로 즐겨찾기 추가 — 노선 → 타는 정류장 → 내리는 정류장 순서로 골라 저장한다.
 * 저장한 경로는 즐겨찾기 탭에 나오고, 누르면 바로 하차 알람이 켜진다.
 */
class TripFavoriteActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent { CcBusTheme { TripFavoriteScreen(onDone = { finish() }) } }
    }
}

@Composable
private fun TripFavoriteScreen(onDone: () -> Unit) {
    val context = LocalContext.current
    val apiKey = remember { WidgetStore.getApiKey(context) }
    val cityCode = remember { WidgetStore.getCityCode(context) }

    var query by remember { mutableStateOf("") }
    var routes by remember { mutableStateOf<List<RouteDetail>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var route by remember { mutableStateOf<RouteDetail?>(null) }
    var stops by remember { mutableStateOf<List<RouteStop>>(emptyList()) }
    var stopsError by remember { mutableStateOf<String?>(null) }
    var fromIndex by remember { mutableStateOf<Int?>(null) }
    var toIndex by remember { mutableStateOf<Int?>(null) }
    var stopFilter by remember { mutableStateOf("") }
    var nickname by remember { mutableStateOf("") }

    fun toast(text: String) = Toast.makeText(context, text, Toast.LENGTH_SHORT).show()

    // 한 단계씩 되돌아간다 (내릴 곳 → 탈 곳 → 노선 → 화면 닫기)
    fun back() {
        when {
            toIndex != null -> toIndex = null
            fromIndex != null -> { fromIndex = null; stopFilter = "" }
            route != null -> { route = null; stops = emptyList(); stopFilter = "" }
            else -> onDone()
        }
    }
    BackHandler { back() }

    // 노선 번호를 치면 잠깐 기다렸다가 찾는다
    LaunchedEffect(query) {
        val q = query.trim()
        if (q.isEmpty()) { routes = emptyList(); return@LaunchedEffect }
        delay(250)
        searching = true
        routes = safely { TagoApi.searchRoutes(apiKey, cityCode, q) }.orEmpty()
        searching = false
    }

    LaunchedEffect(route?.routeId) {
        val r = route ?: return@LaunchedEffect
        stopsError = null
        val found = safely { TagoApi.routeStops(apiKey, cityCode, r.routeId) }
        stops = found.orEmpty()
        if (found == null) stopsError = "정류장 목록을 불러오지 못했어요"
        else if (found.isEmpty()) stopsError = "이 노선의 정류장 정보가 없어요"
    }

    OneUiScreen(title = "경로 즐겨찾기", onBack = { back() }) {
        val r = route
        if (r == null) {
            // ---- 1. 노선 고르기
            OneUiGroupLabel("1. 탈 노선")
            OneUiCard {
                OneUiTextField("노선 번호", query, { query = it }, placeholder = "예: 300, 7, 서면5")
            }
            if (routes.isNotEmpty()) {
                OneUiCard {
                    routes.forEachIndexed { i, rd ->
                        if (i > 0) OneUiDivider()
                        RouteRow(rd) { route = rd }
                    }
                }
            } else if (query.isNotBlank() && !searching) {
                OneUiFootnote("찾는 노선이 없어요.")
            }
            OneUiFootnote("자주 타는 노선과 타는 곳·내리는 곳을 저장해 두면, 즐겨찾기에서 한 번 눌러 바로 하차 알람을 켤 수 있어요.")
            return@OneUiScreen
        }

        OneUiGroupLabel("노선")
        OneUiCard {
            RouteRow(r) {
                // 노선을 누르면 노선 고르기부터 다시
                route = null; stops = emptyList(); fromIndex = null; toIndex = null; stopFilter = ""
            }
        }

        val from = fromIndex
        val to = toIndex
        if (stopsError != null) {
            OneUiFootnote(stopsError!!)
            return@OneUiScreen
        }
        if (stops.isEmpty()) {
            OneUiFootnote("정류장 목록을 불러오는 중…")
            return@OneUiScreen
        }

        if (from == null || to == null) {
            if (from != null) {
                OneUiGroupLabel("타는 곳")
                OneUiCard {
                    OneUiRow(stops[from].nodeName, stopSummary(stops[from]), onClick = { fromIndex = null; stopFilter = "" })
                }
            }
            OneUiGroupLabel(if (from == null) "2. 타는 정류장" else "3. 내리는 정류장")
            OneUiCard {
                OneUiTextField("정류장 이름", stopFilter, { stopFilter = it }, placeholder = "이름이나 번호로 찾기")
            }
            // 내리는 곳은 타는 곳 다음 정류장부터
            val start = if (from == null) 0 else from + 1
            val f = stopFilter.trim()
            val candidates = (start until stops.size).filter { i ->
                // 종점(마지막)에서는 탈 수 없다
                (from != null || i < stops.size - 1) &&
                    (f.isEmpty() || stops[i].nodeName.contains(f) || stops[i].nodeNo.orEmpty().contains(f))
            }
            if (candidates.isEmpty()) {
                OneUiFootnote("맞는 정류장이 없어요.")
            } else {
                OneUiCard {
                    candidates.forEachIndexed { n, i ->
                        if (n > 0) OneUiDivider()
                        OneUiRow(stops[i].nodeName, stopSummary(stops[i]), onClick = {
                            if (from == null) fromIndex = i else toIndex = i
                            stopFilter = ""
                        })
                    }
                }
            }
            return@OneUiScreen
        }

        // ---- 4. 확인 · 저장
        OneUiGroupLabel("경로")
        OneUiCard {
            OneUiRow("타는 곳 · ${stops[from].nodeName}", stopSummary(stops[from]),
                onClick = { toIndex = null; fromIndex = null })
            OneUiDivider()
            OneUiRow("내리는 곳 · ${stops[to].nodeName}", stopSummary(stops[to]), onClick = { toIndex = null })
        }
        OneUiFootnote("${to - from}정류장 이동")
        OneUiGroupLabel("4. 제목")
        OneUiCard {
            OneUiTextField("즐겨찾기에 보일 제목", nickname, { nickname = it.take(20) },
                placeholder = "예: 출근, 집으로 (비우면 ${r.routeNo}번)")
        }
        Spacer(Modifier.padding(top = 4.dp))
        OneUiButton("즐겨찾기에 추가", onClick = {
            val trip = FavoriteTrip(
                routeId = r.routeId, routeNo = r.routeNo, routeType = r.routeType,
                fromNodeId = stops[from].nodeId, fromName = stops[from].nodeName, fromOrder = stops[from].order,
                toNodeId = stops[to].nodeId, toName = stops[to].nodeName, toOrder = stops[to].order,
                nickname = nickname.trim()
            )
            if (WidgetStore.addFavoriteTrip(context, trip)) {
                toast("'${trip.title}' 경로를 저장했어요")
                onDone()
            } else {
                toast("이미 저장된 경로예요")
            }
        })
    }
}

@Composable
private fun RouteRow(route: RouteDetail, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick)
            .heightIn(min = OneUi.rowMinHeight)
            .padding(horizontal = OneUi.rowPaddingH, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RouteBadge(route.routeNo, route.routeType, size = 42.dp, textSize = 15.sp)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("${route.routeNo}번", fontSize = OneUi.rowTitle, fontWeight = FontWeight.SemiBold,
                color = colorResource(R.color.glass_on_surface))
            val ends = listOfNotNull(route.startNode, route.endNode).joinToString(" → ")
            if (ends.isNotBlank()) {
                Text(ends, fontSize = OneUi.rowSummary, color = colorResource(R.color.search_secondary),
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

private fun stopSummary(s: RouteStop): String =
    listOfNotNull(s.nodeNo?.let { "정류장 $it" }, "${s.order}번째").joinToString(" · ")

private suspend fun <T> safely(block: suspend () -> T): T? = try {
    block()
} catch (c: CancellationException) {
    throw c
} catch (_: Exception) {
    null
}
