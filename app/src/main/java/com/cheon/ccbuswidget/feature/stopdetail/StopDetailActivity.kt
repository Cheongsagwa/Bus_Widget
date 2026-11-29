package com.cheon.ccbuswidget.feature.stopdetail
//Activitiy와 초기 화면 진입
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.lifecycleScope
import com.cheon.ccbuswidget.update.AppUpdater
import kotlinx.coroutines.launch
import com.cheon.ccbuswidget.R
import com.cheon.ccbuswidget.data.model.BusStop
import com.cheon.ccbuswidget.feature.settings.SettingsActivity
import com.cheon.ccbuswidget.ui.theme.CcBusTheme

/**
 * 위젯을 눌렀을 때 열리는 화면.
 *
 *  - 지도 위 검색바로 다른 정류장을 찾을 수 있고
 *  - 하단 시트에서 그 정류장에 오는 모든 버스의 도착 예정 시간을 보여주며
 *  - 노선을 누르면 그 노선의 전체 경유 정류장과 버스들의 현재 위치를 보여준다.
 */
class StopDetailActivity : ComponentActivity() {

    companion object {
        const val EXTRA_NODE_ID = "node_id"
        const val EXTRA_NODE_NAME = "node_name"
        const val EXTRA_LAT = "lat"
        const val EXTRA_LNG = "lng"

        /** 준비 신호가 오지 않아도 이 시간이 지나면 스플래시를 걷는다 */
        private const val SPLASH_TIMEOUT_MS = 4_000L

        fun intent(
            context: Context,
            nodeId: String,
            nodeName: String,
            lat: Double?,
            lng: Double?,
            appWidgetId: Int = AppWidgetManager.INVALID_APPWIDGET_ID
        ): Intent = Intent(context, StopDetailActivity::class.java).apply {
            putExtra(EXTRA_NODE_ID, nodeId)
            putExtra(EXTRA_NODE_NAME, nodeName)
            if (lat != null && lng != null) {
                putExtra(EXTRA_LAT, lat)
                putExtra(EXTRA_LNG, lng)
            }
            putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
        }
    }

    /**
     * 매니페스트의 configChanges="uiMode" 로 라이트/다크 전환 때 Activity 가 다시 만들어지지 않는다.
     * 시스템 바 배경(3버튼 내비게이션의 스크림 등)만 새 테마에 맞춰 다시 잡는다.
     * 상태바 아이콘 색은 MapScreen 의 LaunchedEffect(darkTheme) 가 이어서 맞춘다.
     */
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        setUpSystemBars()
        // 회전 직후 시스템이 내비게이션 바를 다시 붙이면서 대비 스크림을 되살리는 기기가 있다 (삼성 태블릿).
        // 바가 다시 붙은 다음 한 번 더 끈다.
        window.decorView.post { clearNavigationBarScrim() }
    }

    /**
     * 상태바 · 내비게이션 바 뒤까지 화면을 채우고, 바 배경은 완전히 투명하게 둔다.
     * 내비게이션 바 스타일을 auto 로 두면 대비 보장(반투명 스크림)이 켜지므로 dark(투명) 으로 고정한다.
     * 아이콘 색은 바로 뒤 [applySystemBarIconColors] 가 모드에 맞춰 다시 정한다.
     */
    private fun setUpSystemBars() {
        enableEdgeToEdge(
            navigationBarStyle = androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        clearNavigationBarScrim()
        applySystemBarIconColors()
    }

    /**
     * enableEdgeToEdge 는 내비게이션 바 대비 보장(반투명 스크림)을 켜 둔다.
     * 태블릿 제스처 바 영역이 어둡게 덮여 보여서 끈다. 아이콘 색은 [applySystemBarIconColors] 가 맞춘다.
     */
    private fun clearNavigationBarScrim() {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }
    }

    /**
     * 상태바 · 내비게이션 바 아이콘 색을 지금 모드에 맞춘다 (라이트: 검정 / 다크: 흰색).
     * 스플래시가 걷힐 때 시스템이 바 아이콘 색을 되돌려 놓기 때문에, 걷힌 직후에도 한 번 더 부른다.
     * (예전에는 라이트 모드에서 앱을 켜면 상태바 아이콘이 흰색으로 남았다)
     */
    private fun applySystemBarIconColors() {
        val night = (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        androidx.core.view.WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !night
            isAppearanceLightNavigationBars = !night
        }
    }

    private var ready = false
    /** 앱이 직접 그리는 스플래시 화면 (배경 + 로고). 지도가 준비되면 페이드로 걷는다 */
    private var logoCover: View? = null

    /**
     * 스플래시는 두 겹이다.
     *  1) 시스템 스플래시 — 앱이 첫 화면을 그릴 때까지만. 첫 화면이 나오면 바로 걷는다.
     *  2) 앱 스플래시([logoCover]) — 시스템 것과 똑같은 배경 · 로고를 같은 자리에 그려 두고, 지도가 준비되면 페이드.
     * 위젯에서 열면 One UI 홈이 위젯 → 앱 전환 애니메이션 때문에 '로고 없는 시스템 스플래시'를 요청한다.
     * 이건 런처(보내는 쪽)의 실행 옵션이라 앱 테마 · PendingIntent 옵션으로는 못 바꾼다(HANDOFF.md).
     * 그래서 로고는 앱이 직접 그린다 — 어디서 열든 같은 화면이 된다.
     */
    private fun addLogoCover() {
        val content = findViewById<ViewGroup>(android.R.id.content)
        // 시스템 스플래시 아이콘과 같은 크기 (아이콘 배경 없음 = 288dp 칸, 로고 파일이 그 안의 여백을 갖고 있다)
        val size = (288 * resources.displayMetrics.density).toInt()
        logoCover = FrameLayout(this).apply {
            setBackgroundColor(getColor(R.color.splash_background))
            isClickable = true  // 걷히기 전 터치가 지도로 새지 않게
            addView(ImageView(context).apply { setImageResource(R.drawable.splash_logo) },
                FrameLayout.LayoutParams(size, size, Gravity.CENTER))
        }.also { content.addView(it, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT) }
    }

    private fun hideLogoCoverIfReady() {
        val cover = logoCover ?: return
        if (!ready || isDestroyed) return
        logoCover = null
        cover.animate()
            .alpha(0f)
            .setDuration(320L)
            .setInterpolator(android.view.animation.DecelerateInterpolator())
            .withEndAction { (cover.parent as? ViewGroup)?.removeView(cover) }
            .start()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // ---- 스플래시 (res/values/themes.xml 의 Theme.CcBusWidget.Starting)
        // 지도 SDK 가 뜨는 동안 앱 로고 화면을 보여 주고, 지도가 실제로 그려지면 페이드로 넘어간다.
        // 다크 모드에서 흰 화면이 한 번 번쩍이던 것도 이걸로 가려진다.
        val splash = installSplashScreen()
        super.onCreate(savedInstanceState)
        // 첫 화면이 그려지면 시스템 스플래시는 바로 걷는다 — 그 밑에 똑같은 앱 스플래시([logoCover])가 있다.
        // (KeepOnScreenCondition 은 Activity 그리기까지 막아 지도 준비와 서로 기다리게 되므로 쓰지 않는다)
        splash.setOnExitAnimationListener { provider ->
            provider.remove()
            applySystemBarIconColors()
        }

        // 준비 신호가 어떤 이유로든(지도 SDK 이상 · 예상 못 한 흐름) 오지 않아도
        // 스플래시에 갇히지 않도록 마지막 안전장치. 보통은 그 전에 onReady 로 걷힌다.
        window.decorView.postDelayed({
            ready = true
            hideLogoCoverIfReady()
        }, SPLASH_TIMEOUT_MS)

        // 상태바 · 내비게이션 바 뒤까지 화면을 채운다 (아래에서 인셋만큼 여백을 준다)
        setUpSystemBars()

        // 새 버전 확인 (6시간에 한 번, 있으면 알림)
        if (savedInstanceState == null) {
            lifecycleScope.launch { AppUpdater.checkOnLaunch(applicationContext) }
        }

        // 런처에서는 지도부터. 위젯이 명시적으로 보낸 정류장만 바로 연다.
        val nodeId = intent.getStringExtra(EXTRA_NODE_ID).orEmpty()
        val nodeName = intent.getStringExtra(EXTRA_NODE_NAME).orEmpty()
        val lat = intent.takeIf { it.hasExtra(EXTRA_LAT) }?.getDoubleExtra(EXTRA_LAT, 0.0)
        val lng = intent.takeIf { it.hasExtra(EXTRA_LNG) }?.getDoubleExtra(EXTRA_LNG, 0.0)
        val widgetId = intent.getIntExtra(
            AppWidgetManager.EXTRA_APPWIDGET_ID,
            AppWidgetManager.INVALID_APPWIDGET_ID
        )

        setContent {
            CcBusTheme {
                MapScreen(
                    initialStop = BusStop(nodeId, nodeName, gpsLat = lat, gpsLng = lng),
                    appWidgetId = widgetId,
                    onOpenSettings = {
                        startActivity(Intent(this, SettingsActivity::class.java))
                    },
                    onReady = {
                        ready = true
                        hideLogoCoverIfReady()
                    }
                )
            }
        }
        // 처음 실행할 때만 — 화면 회전 · 다크 모드 전환으로 다시 만들어질 때는 시스템 스플래시도 없으니 덮지 않는다
        if (savedInstanceState == null) addLogoCover()
    }
}
