package com.cheon.ccbuswidget.alarm

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Looper
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * 하차 알람용 위치 받기.
 * fused(안드로이드 12+) · GPS · 네트워크를 같이 구독하고, 구독이 기기(절전 · 백그라운드 제한)에 따라
 * 멈출 때를 대비해 일정 간격으로 '지금 위치'도 직접 받아 온다.
 */
class LocationFeed(private val context: Context, private val onLocation: (Location) -> Unit) {

    private val lm: LocationManager? = context.getSystemService(LocationManager::class.java)
    private var listener: LocationListener? = null
    private var pollJob: Job? = null
    private var providers: List<String> = emptyList()
    /** 마지막으로 위치가 들어온 시각 — 구독이 잘 오고 있으면 직접 받아 오기를 건너뛴다 */
    @Volatile private var lastAt = 0L
    /** 내릴 정류장이 멀면 간격을 늘린다 (배터리) */
    @Volatile private var far = false

    /** 시작. 위치 서비스를 못 쓰면 false */
    @SuppressLint("MissingPermission")
    fun start(scope: CoroutineScope): Boolean {
        val lm = lm ?: return false
        // 람다로 만들면 안드로이드 10 이하에서 onStatusChanged 등이 없어 죽는다 — 모두 구현한다
        val l = object : LocationListener {
            override fun onLocationChanged(location: Location) = deliver(location)
            @Deprecated("API 29 이하 호환")
            @Suppress("OVERRIDE_DEPRECATION")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
            override fun onProviderEnabled(provider: String) = Unit
            override fun onProviderDisabled(provider: String) = Unit
        }
        listener = l
        providers = buildList {
            if (Build.VERSION.SDK_INT >= 31) add(LocationManager.FUSED_PROVIDER)
            add(LocationManager.GPS_PROVIDER)
            add(LocationManager.NETWORK_PROVIDER)
        }.filter { runCatching { lm.isProviderEnabled(it) }.getOrDefault(false) }
        subscribe(lm, l)
        pollJob = scope.launch {
            while (true) {
                val poll = if (far) FAR_POLL_MS else POLL_MS
                // 구독으로 위치가 잘 들어오고 있으면 따로 받지 않는다 (안전장치일 뿐)
                if (System.currentTimeMillis() - lastAt >= poll) {
                    for (provider in providers) {
                        val loc = currentLocation(lm, provider)
                        if (loc != null) {
                            deliver(loc)
                            break
                        }
                    }
                }
                delay(poll.milliseconds)
            }
        }
        return true
    }

    /** 내릴 정류장까지 멀면 true — 위치 간격을 늘린다. 바뀔 때만 다시 구독한다 */
    fun setFar(value: Boolean) {
        if (far == value) return
        far = value
        val lm = lm ?: return
        val l = listener ?: return
        runCatching { lm.removeUpdates(l) }
        subscribe(lm, l)
    }

    @SuppressLint("MissingPermission")
    private fun subscribe(lm: LocationManager, l: LocationListener) {
        val interval = if (far) FAR_INTERVAL_MS else INTERVAL_MS
        for (provider in providers) {
            runCatching {
                lm.requestLocationUpdates(provider, interval, MIN_DISTANCE_M, l, Looper.getMainLooper())
            }
        }
    }

    private fun deliver(location: Location) {
        lastAt = System.currentTimeMillis()
        onLocation(location)
    }

    fun stop() {
        pollJob?.cancel()
        pollJob = null
        listener?.let { l -> lm?.let { runCatching { it.removeUpdates(l) } } }
        listener = null
    }

    /** 한 번 위치를 받아 온다 (최대 8초) */
    @SuppressLint("MissingPermission")
    private suspend fun currentLocation(lm: LocationManager, provider: String): Location? =
        withTimeoutOrNull(8.seconds) {
            suspendCancellableCoroutine { cont ->
                val signal = CancellationSignal()
                cont.invokeOnCancellation { signal.cancel() }
                runCatching {
                    LocationManagerCompat.getCurrentLocation(
                        lm, provider, signal, ContextCompat.getMainExecutor(context)
                    ) { loc -> if (cont.isActive) cont.resumeWith(Result.success(loc)) }
                }.onFailure { if (cont.isActive) cont.resumeWith(Result.success(null)) }
            }
        }

    companion object {
        /** 이만큼 움직였을 때만 위치를 받는다 (정류장 사이 간격보다 충분히 작게) */
        private const val MIN_DISTANCE_M = 15f
        private const val INTERVAL_MS = 5_000L
        /** 위치를 직접 받아 오는 간격 (구독이 멈췄을 때의 안전장치) */
        private const val POLL_MS = 10_000L
        /** 내릴 정류장까지 멀 때 (5정류장 넘게 남음) */
        private const val FAR_INTERVAL_MS = 20_000L
        private const val FAR_POLL_MS = 30_000L
    }
}
