package com.cheon.ccbuswidget.feature.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.cheon.ccbuswidget.BuildConfig
import com.cheon.ccbuswidget.R
import com.cheon.ccbuswidget.ui.oneui.OneUiRow
import com.cheon.ccbuswidget.update.AppUpdater
import kotlinx.coroutines.launch

private sealed interface UpdateState {
    data object Checking : UpdateState
    data object Latest : UpdateState
    data class Available(val release: AppUpdater.Release) : UpdateState
    data class Downloading(val release: AppUpdater.Release, val percent: Int) : UpdateState
    data object Failed : UpdateState
}

/**
 * 설정 > 앱 정보 > 업데이트. 화면을 열면 확인하고, 새 버전이면 눌러서 받아 설치.
 * [autoStart]: 업데이트 알림에서 열었을 때 — 확인되면 바로 설치를 시작한다.
 */
@Composable
internal fun UpdateRow(autoStart: Boolean) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf<UpdateState>(UpdateState.Checking) }
    var checkTick by remember { mutableIntStateOf(0) }
    // '출처를 알 수 없는 앱' 허용하러 갔다가 돌아오면 이어서 설치
    var waitingPermission by remember { mutableStateOf<AppUpdater.Release?>(null) }

    fun install(release: AppUpdater.Release) {
        if (!AppUpdater.canInstall(context)) {
            waitingPermission = release
            AppUpdater.openInstallPermission(context)
            return
        }
        scope.launch {
            state = UpdateState.Downloading(release, 0)
            runCatching {
                AppUpdater.downloadAndInstall(context, release) { p ->
                    state = UpdateState.Downloading(release, (p * 100).toInt())
                }
            }.onFailure { state = UpdateState.Failed }
            // 설치 확인 창에서 취소했을 때 다시 누를 수 있게
                .onSuccess { state = UpdateState.Available(release) }
        }
    }

    LaunchedEffect(checkTick) {
        state = UpdateState.Checking
        state = runCatching { AppUpdater.check() }.fold(
            onSuccess = { r -> r?.let { UpdateState.Available(it) } ?: UpdateState.Latest },
            onFailure = { UpdateState.Failed }
        )
        val s = state
        if (autoStart && checkTick == 0 && s is UpdateState.Available) install(s.release)
    }

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME) {
                val r = waitingPermission
                if (r != null && AppUpdater.canInstall(context)) {
                    waitingPermission = null
                    install(r)
                }
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    val s = state
    OneUiRow(
        title = "업데이트",
        summary = when (s) {
            UpdateState.Checking -> "확인 중…"
            UpdateState.Latest -> "${BuildConfig.VERSION_NAME} · 최신 버전"
            is UpdateState.Available -> "새 버전 ${s.release.version} 설치"
            is UpdateState.Downloading -> "받는 중 ${s.percent}%"
            UpdateState.Failed -> "확인하지 못했습니다 · 눌러서 다시 시도"
        },
        iconRes = R.drawable.ic_refresh,
        enabled = s !is UpdateState.Checking && s !is UpdateState.Downloading,
        onClick = {
            when (s) {
                is UpdateState.Available -> install(s.release)
                else -> checkTick++
            }
        }
    )
}
