package com.cheon.ccbuswidget.alarm

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.Icon
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import androidx.core.graphics.createBitmap
import com.cheon.ccbuswidget.R
import com.cheon.ccbuswidget.data.model.RouteKind
import com.cheon.ccbuswidget.feature.stopdetail.StopDetailActivity

/** 승하차 알람의 알림들 (진행 상황 알림 · 울리는 알림 · 채널) */
class AlarmNotifier(private val context: Context) {

    private val nm: NotificationManager? = context.getSystemService(NotificationManager::class.java)

    /** 노선 유형 대표색 */
    fun routeColor(alarm: BusAlarm): Int =
        ContextCompat.getColor(context, RouteKind.of(alarm.routeNo, alarm.routeType).colorRes)

    fun showStatus(alarm: BusAlarm, remaining: Int?, progressPos: Int) {
        runCatching { nm?.notify(STATUS_ID, status(alarm, remaining, progressPos)) }
    }

    fun status(alarm: BusAlarm, remaining: Int?, progressPos: Int): Notification {
        val subtitle = AlarmText.subtitle(alarm, remaining)
        val time = AlarmText.timeLine(alarm, remaining)
        val b = Notification.Builder(context, CHANNEL_STATUS)
            // 아이콘은 정류장 화면의 '버스 위치' 아이콘으로 통일 (작은 아이콘은 흰 버스, 큰 아이콘은 노선 색 원 + 흰 버스)
            .setSmallIcon(R.drawable.ic_alarm_bus)
            .setLargeIcon(routeIcon(alarm))
            // 진행 막대 · 상태바 칩 · Now Bar 의 강조색 = 노선 유형 대표색 (지선 · 간선 · 마을)
            .setColor(routeColor(alarm))
            .setContentTitle(AlarmText.title(alarm, remaining))
            .setContentText(subtitle)
            // 펼치면 둘째 줄에 남은 시간 (예: 하차까지 12개 정류장 / 11분 후 하차)
            .setStyle(Notification.BigTextStyle().bigText(if (time != null) "$subtitle\n$time" else subtitle))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setCategory(Notification.CATEGORY_PROGRESS)
            .setContentIntent(openAppIntent())
            .addAction(Notification.Action.Builder(null, "해제", AlarmService.cancelPendingIntent(context)).build())
        if (alarm.type == BusAlarm.Type.ALIGHT && alarm.stops.size >= 2 && remaining != null) {
            val total = AlightTracker.progressTotal(alarm)
            val done = AlightTracker.progressDone(alarm, remaining, progressPos)
            if (Build.VERSION.SDK_INT >= 36) {
                // 안드로이드 16: 진행 막대를 노선 색으로 칠하고, 막대 위(지금 위치)에 버스 아이콘을 올린다
                b.setStyle(progressStyle(alarm, total, done))
                // 이 모양에서는 본문이 한 줄이라 남은 시간을 같은 줄에 붙이고, 오른쪽 큰 아이콘은 뺀다
                b.setContentText(if (time != null) "$subtitle · $time" else subtitle)
                b.setLargeIcon(null as Icon?)
            } else {
                b.setProgress(total, done, false)
            }
        }
        if (Build.VERSION.SDK_INT >= 36) {
            // 안드로이드 16 Live Update — 상태바 칩 · 잠금화면 위쪽 · 삼성 One UI 8 Now Bar 에 뜬다.
            // 이 두 API 는 16 QPR(36.1)에서 추가돼 16 초기 기기에는 없다 → 있을 때만 부른다
            callIfExists(b, "setRequestPromotedOngoing", Boolean::class.javaPrimitiveType!!, true)
            // 상태바 칩은 남은 정류장 수만 (예: 12개) — 상태바 공간을 적게 차지하도록
            AlarmText.chip(alarm, remaining)?.let { callIfExists(b, "setShortCriticalText", String::class.java, it) }
        }
        return b.build()
    }

    /** 막대 색 = 노선 대표색, 막대 위 추적 아이콘 = 노선 색 버스 아이콘 */
    @RequiresApi(36)
    private fun progressStyle(alarm: BusAlarm, total: Int, done: Int): Notification.ProgressStyle =
        Notification.ProgressStyle()
            .setProgressSegments(listOf(Notification.ProgressStyle.Segment(total).setColor(routeColor(alarm))))
            .setProgress(done)
            .setProgressTrackerIcon(routeIcon(alarm))
            .setStyledByProgress(false)

    /**
     * 알림을 띄운다. [hasVoice] 면 소리 없는 채널로 보내 음성 안내와 기본 알림음이 겹치지 않게 한다.
     * 워치 앱이 깔려 있으면 이 알림은 워치로 넘기지 않는다 — 워치 앱이 직접 띄우고 길게 진동한다.
     */
    fun alert(alarm: BusAlarm, title: String, text: String, hasVoice: Boolean) {
        val n = Notification.Builder(context, if (hasVoice) CHANNEL_ALERT_VOICE else CHANNEL_ALERT)
            .setSmallIcon(R.drawable.ic_alarm_bus)
            .setLargeIcon(routeIcon(alarm))
            .setColor(routeColor(alarm))
            .setContentTitle(title)
            .setContentText(text)
            .setCategory(Notification.CATEGORY_ALARM)
            .setAutoCancel(true)
            .setContentIntent(openAppIntent())
            .setLocalOnly(WearSync.watchAppReachable(context))
            .build()
        runCatching { nm?.notify(ALERT_ID + alarm.routeNo.hashCode() % 1000, n) }
    }

    private var iconCache: Pair<String, Icon>? = null

    /** 노선 색 원 + 흰 테두리 + 흰 버스 (정류장 화면 · 배너의 버스 아이콘과 같은 모양, Figma 24 기준) */
    private fun routeIcon(alarm: BusAlarm): Icon {
        val key = "${alarm.routeNo}|${alarm.routeType}"
        iconCache?.takeIf { it.first == key }?.let { return it.second }
        val size = (48 * context.resources.displayMetrics.density).toInt()
        val unit = size / 24f
        val bmp = createBitmap(size, size)
        val canvas = Canvas(bmp)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = Color.WHITE
        canvas.drawCircle(size / 2f, size / 2f, size / 2f, paint)
        paint.color = routeColor(alarm)
        canvas.drawCircle(size / 2f, size / 2f, 10f * unit, paint)
        ContextCompat.getDrawable(context, R.drawable.ic_alarm_bus)?.mutate()?.let { bus ->
            bus.setTint(Color.WHITE)
            val inset = (5f * unit).toInt()
            bus.setBounds(inset, inset, size - inset, size - inset)
            bus.draw(canvas)
        }
        return Icon.createWithBitmap(bmp).also { iconCache = key to it }
    }

    /**
     * 알림을 누르면 앱 아이콘을 누른 것과 똑같이 연다.
     * 화면을 직접 지정해 열면, 앱이 이미 떠 있을 때 그 위에 새 화면이 겹쳐 뜨면서
     * 스플래시(다크 모드에서는 검은 화면)에서 넘어가지 못했다.
     */
    private fun openAppIntent(): PendingIntent {
        val launch = context.packageManager.getLaunchIntentForPackage(context.packageName)
            ?: Intent(context, StopDetailActivity::class.java)
                .setAction(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
        launch.setPackage(null)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        return PendingIntent.getActivity(
            context, 0, launch, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    /** 이 기기에 그 메서드가 있으면 부른다 */
    private fun callIfExists(b: Notification.Builder, name: String, type: Class<*>, value: Any) {
        runCatching { Notification.Builder::class.java.getMethod(name, type).invoke(b, value) }
    }

    companion object {
        const val STATUS_ID = 4100
        private const val ALERT_ID = 4200
        private const val CHANNEL_STATUS = "alarm_status"
        private const val CHANNEL_ALERT = "alarm_alert"
        /** 음성 안내가 나가는 알림 (채널 자체 소리 없음 · 진동만) */
        private const val CHANNEL_ALERT_VOICE = "alarm_alert_voice"

        fun ensureChannels(context: Context) {
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            val pattern = longArrayOf(0, 400, 200, 400)
            nm.createNotificationChannels(
                listOf(
                    NotificationChannel(CHANNEL_STATUS, "승하차 알람 진행 상황", NotificationManager.IMPORTANCE_DEFAULT)
                        .apply {
                            description = "남은 정류장 수를 계속 보여 줍니다"
                            setSound(null, null)
                            enableVibration(false)
                        },
                    NotificationChannel(CHANNEL_ALERT, "승하차 알림", NotificationManager.IMPORTANCE_HIGH)
                        .apply {
                            description = "탈 버스가 다가오거나 내릴 정류장이 가까워지면 울립니다"
                            enableVibration(true)
                            vibrationPattern = pattern
                        },
                    NotificationChannel(CHANNEL_ALERT_VOICE, "승하차 음성 안내", NotificationManager.IMPORTANCE_HIGH)
                        .apply {
                            description = "\"하차까지 두 정류장 남았습니다\" 같은 음성 안내와 함께 울립니다"
                            setSound(null, null)
                            enableVibration(true)
                            vibrationPattern = pattern
                        },
                )
            )
        }
    }
}
