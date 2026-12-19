package com.cheon.ccbuswidget.alarm

import android.Manifest
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Location
import android.os.Build
import android.os.IBinder
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.cheon.ccbuswidget.R
import com.cheon.ccbuswidget.data.local.WidgetStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.milliseconds

/**
 * 승하차 알람을 지켜보는 포그라운드 서비스. 흐름만 잡고, 실제 일은 나눠 맡긴다.
 *
 * - 승차: [BoardingTracker] 로 버스 위치를 물어, 2정류장 · 1정류장 전에 알리고 도착하면 끝낸다.
 * - 하차: [LocationFeed] 로 받은 휴대폰 위치를 [AlightTracker] 로 따라가며 2 · 1정류장 전에 알리고,
 *   내릴 정류장에 닿으면 알리고 끝낸다.
 * - 알림은 [AlarmNotifier], 음성은 [AlarmVoice], 워치는 [WearSync], 문구는 [AlarmText].
 */
class AlarmService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val notifier by lazy { AlarmNotifier(this) }
    private var pollJob: Job? = null
    private var arrivalJob: Job? = null
    private var locationFeed: LocationFeed? = null
    private var alight: AlightTracker? = null
    private var running: BusAlarm? = null

    /** 이미 울린 알림 (같은 단계에서 여러 번 울리지 않도록) */
    private val alerted = mutableSetOf<Int>()
    /** 알림에 마지막으로 올린 남은 정류장 수 · 막대 위치 — 바뀔 때만 알림을 다시 올린다 */
    private var shownRemaining: Int? = -1
    private var shownProgress = -1

    private val progressPos get() = alight?.progressPos ?: 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        AlarmStore.init(this)
        val alarm = AlarmStore.active.value
        if (intent?.action == ACTION_CANCEL || alarm == null) {
            finish()
            return START_NOT_STICKY
        }
        AlarmNotifier.ensureChannels(this)
        val type = when {
            Build.VERSION.SDK_INT < 29 -> 0
            alarm.type == BusAlarm.Type.ALIGHT -> ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            else -> ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        }
        val started = runCatching {
            ServiceCompat.startForeground(
                this, AlarmNotifier.STATUS_ID, notifier.status(alarm, AlarmStore.remaining.value, 0), type
            )
        }.isSuccess
        if (!started) {
            // 권한이 없거나 백그라운드에서 시작할 수 없는 경우
            AlarmStore.set(this, null)
            stopSelf()
            return START_NOT_STICKY
        }
        if (running != alarm) begin(alarm)
        WearSync.checkWatchApp(this)
        return START_NOT_STICKY
    }

    private fun begin(alarm: BusAlarm) {
        stopWatching()
        running = alarm
        shownRemaining = -1
        shownProgress = -1
        alerted.clear()
        alight = null
        // 켤 때 "승하차 알림을 시작합니다" 안내 (앱을 다시 열어 이어서 지켜볼 때는 다시 나오지 않는다)
        if (AlarmStore.consumeStartSound()) AlarmVoice.play(this, R.raw.alarm_start)
        when (alarm.type) {
            BusAlarm.Type.BOARD -> pollJob = scope.launch { watchBoarding(alarm) }
            BusAlarm.Type.ALIGHT -> {
                update(alarm, alarm.stops.lastIndex.coerceAtLeast(0))
                watchAlighting(alarm)
            }
        }
    }

    // ---- 승차 ----------------------------------------------------------------

    private suspend fun watchBoarding(alarm: BusAlarm) {
        val tracker = BoardingTracker(WidgetStore.getApiKey(this), WidgetStore.getCityCode(this), alarm)
        val alertStops = BoardingTracker.ALERT_STOPS
        while (scope.isActive) {
            when (val step = tracker.check()) {
                BoardingTracker.Step.Unknown -> Unit
                BoardingTracker.Step.Arrived -> {
                    alert(alarm, "${alarm.routeNo}번 버스 도착", "${alarm.stopName} 정류장에서 타세요")
                    finish()
                    return
                }
                is BoardingTracker.Step.Left -> {
                    val left = step.stops
                    update(alarm, left)
                    if (left != null && left <= alertStops && alerted.add(alertStops)) {
                        alert(alarm, "${alarm.routeNo}번 버스가 ${left}정류장 전이에요",
                            "${alarm.stopName} 정류장에서 탈 준비를 하세요",
                            voice = if (left == 2) R.raw.alarm_board_2 else null)
                    }
                    if (left != null && left <= 1 && alerted.add(1)) {
                        alert(alarm, "${alarm.routeNo}번 버스가 곧 도착해요", "${alarm.stopName} 전 정류장에 있어요",
                            voice = R.raw.alarm_board_soon)
                    }
                }
            }
            delay(tracker.nextDelayMs().milliseconds)
        }
    }

    // ---- 하차 ----------------------------------------------------------------

    private fun watchAlighting(alarm: BusAlarm) {
        if (!hasLocationPermission(this) || alarm.stops.size < 2) {
            finish()
            return
        }
        alight = AlightTracker(alarm.stops)
        val feed = LocationFeed(this) { onLocation(alarm, it) }
        locationFeed = feed
        if (!feed.start(scope)) finish()
    }

    private fun onLocation(alarm: BusAlarm, loc: Location) {
        if (running != alarm) return
        val tracker = alight ?: return
        val left = when (val step = tracker.track(loc)) {
            AlightTracker.Step.Ignore -> return
            AlightTracker.Step.Done -> {
                finish()
                return
            }
            is AlightTracker.Step.Left -> step.stops
        }
        // 멀면 위치를 드문드문 받는다 — 2정류장 전 알림 전에 충분히 촘촘해지도록 4정류장 이하면 원래 간격
        locationFeed?.setFar(left > 4)
        update(alarm, left)
        if (left <= 0) {
            alert(alarm, "${alarm.stopName} 도착", "지금 내리세요")
            // 멈춰 서 있으면 위치가 더 안 들어올 수 있으니, 시간이 지나면 알아서 끝낸다
            arrivalJob = scope.launch {
                delay(AlightTracker.ARRIVED_KEEP_MS.milliseconds)
                if (running == alarm) finish()
            }
            return
        }
        // 한 번에 여러 정류장을 건너뛰어도 알림을 놓치지 않도록 '이하'로 본다
        if (left <= 2 && alerted.add(2) && left == 2) {
            alert(alarm, "2정류장 뒤에 내려요", "${alarm.routeNo}번 · ${alarm.stopName} 하차",
                voice = R.raw.alarm_alight_2)
        }
        if (left <= 1 && alerted.add(1)) {
            alert(alarm, "다음 정류장에서 내리세요", "${alarm.routeNo}번 · ${alarm.stopName} 하차",
                voice = R.raw.alarm_alight_1)
        }
    }

    // ---- 알림 · 워치 ------------------------------------------------------------

    private fun update(alarm: BusAlarm, remaining: Int?) {
        // 남은 정류장 수가 바뀌거나, 막대 위 버스가 눈에 띄게(정류장 사이의 1/10) 움직였을 때만 다시 올린다
        val pos = progressPos
        if (remaining == shownRemaining && pos - shownProgress < AlightTracker.PROGRESS_PER_STOP / 10) return
        shownRemaining = remaining
        shownProgress = pos
        AlarmStore.setRemaining(remaining)
        notifier.showStatus(alarm, remaining, pos)
        // 갤럭시 워치(Wear OS 앱)에도 같은 상태를 보낸다
        val total = AlightTracker.progressTotal(alarm)
        WearSync.push(
            this,
            WearSync.State(
                type = alarm.type.name,
                routeNo = alarm.routeNo,
                color = notifier.routeColor(alarm),
                title = AlarmText.title(alarm, remaining),
                subtitle = AlarmText.subtitle(alarm, remaining),
                time = AlarmText.timeLine(alarm, remaining).orEmpty(),
                chip = AlarmText.chip(alarm, remaining).orEmpty(),
                status = AlarmText.watchStatus(alarm, remaining),
                progress = if (alarm.type == BusAlarm.Type.ALIGHT && total > 0 && remaining != null)
                    AlightTracker.progressDone(alarm, remaining, pos).toFloat() / total
                else -1f
            )
        )
    }

    /** 알림을 띄우고 워치에도 보낸다. [voice] 가 있으면 알림 소리 대신 그 음성 안내를 튼다 */
    private fun alert(alarm: BusAlarm, title: String, text: String, voice: Int? = null) {
        notifier.alert(alarm, title, text, hasVoice = voice != null)
        WearSync.alert(this, title, text, notifier.routeColor(alarm))
        voice?.let { AlarmVoice.play(this, it) }
    }

    // ---- 정리 ----------------------------------------------------------------

    private fun stopWatching() {
        pollJob?.cancel()
        pollJob = null
        arrivalJob?.cancel()
        arrivalJob = null
        locationFeed?.stop()
        locationFeed = null
    }

    /** 알람을 끄고 서비스를 내린다 */
    private fun finish() {
        // "승하차 알림을 종료합니다" — 서비스가 내려가도 끝까지 나오도록 앱 전체에서 한 번 튼다
        AlarmVoice.play(this, R.raw.alarm_end)
        stopWatching()
        running = null
        AlarmStore.set(this, null)
        WearSync.push(this, null)
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        stopWatching()
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val ACTION_CANCEL = "com.cheon.ccbuswidget.alarm.CANCEL"

        /** 알람을 켠다 (이미 켜진 알람은 바뀐다) */
        fun start(context: Context, alarm: BusAlarm) {
            AlarmStore.set(context, alarm)
            AlarmStore.markStarted()
            ContextCompat.startForegroundService(context, Intent(context, AlarmService::class.java))
        }

        /** 알람을 끈다 */
        fun cancel(context: Context) {
            AlarmStore.set(context, null)
            runCatching { context.startService(cancelIntent(context)) }
        }

        /** 앱을 다시 열었을 때, 켜져 있던 알람이 있으면 이어서 지켜본다 */
        fun resume(context: Context) {
            AlarmStore.init(context)
            if (AlarmStore.active.value != null) {
                runCatching {
                    ContextCompat.startForegroundService(context, Intent(context, AlarmService::class.java))
                }.onFailure { AlarmStore.set(context, null) }
            }
        }

        fun hasLocationPermission(context: Context): Boolean =
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED

        private fun cancelIntent(context: Context) =
            Intent(context, AlarmService::class.java).setAction(ACTION_CANCEL)

        /** 알림의 '해제' 버튼 */
        internal fun cancelPendingIntent(context: Context): PendingIntent = PendingIntent.getService(
            context, 1, cancelIntent(context),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }
}
