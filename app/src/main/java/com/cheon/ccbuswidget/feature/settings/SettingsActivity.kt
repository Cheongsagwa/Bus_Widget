package com.cheon.ccbuswidget.feature.settings

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.cheon.ccbuswidget.R
import com.cheon.ccbuswidget.update.AppUpdater
import com.cheon.ccbuswidget.alarm.AlarmVoice
import com.cheon.ccbuswidget.data.local.WidgetStore
import com.cheon.ccbuswidget.data.model.Cities
import com.cheon.ccbuswidget.feature.account.AccountActivity
import com.cheon.ccbuswidget.ui.oneui.OneUiCard
import com.cheon.ccbuswidget.ui.oneui.OneUiDivider
import com.cheon.ccbuswidget.ui.oneui.OneUiGroupLabel
import com.cheon.ccbuswidget.ui.oneui.OneUiRow
import com.cheon.ccbuswidget.ui.oneui.OneUiScreen
import com.cheon.ccbuswidget.ui.oneui.OneUiSwitchRow
import com.cheon.ccbuswidget.ui.oneui.OneUiVolumeSliderRow
import com.cheon.ccbuswidget.ui.Haptics
import com.cheon.ccbuswidget.ui.theme.CcBusTheme
import com.cheon.ccbuswidget.widget.BusWidgetProvider
import kotlinx.coroutines.delay

/** 설정 — One UI 모양 (큰 제목 · 둥근 카드 묶음) */
class SettingsActivity : ComponentActivity() {
    companion object {
        /** 업데이트 알림에서 열 때 — 바로 설치를 시작한다 */
        const val EXTRA_UPDATE = "start_update"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val startUpdate = savedInstanceState == null && intent.getBooleanExtra(EXTRA_UPDATE, false)
        setContent {
            CcBusTheme { SettingsScreen(startUpdate = startUpdate, onBack = { finish() }) }
        }
    }
}

@Composable
private fun SettingsScreen(startUpdate: Boolean, onBack: () -> Unit) {
    val context = LocalContext.current

    var cityCode by remember { mutableStateOf(WidgetStore.getCityCode(context)) }
    var pickingRegion by remember { mutableStateOf(false) }
    var voiceVolume by remember { mutableFloatStateOf(AlarmVoice.volume(context)) }
    var duckMedia by remember { mutableStateOf(AlarmVoice.duckMedia(context)) }
    var deviceOnly by remember { mutableStateOf(AlarmVoice.deviceOnly(context)) }
    // 크기를 바꾸고 손을 떼면(0.4초 동안 그대로면) 그 크기로 한 번 들려 준다
    var previewTick by remember { mutableIntStateOf(0) }
    LaunchedEffect(previewTick) {
        if (previewTick == 0) return@LaunchedEffect
        delay(400)
        AlarmVoice.preview(context, R.raw.alarm_start)
    }
    var haptics by remember { mutableStateOf(Haptics.isEnabled(context)) }

    fun toast(text: String) = Toast.makeText(context, text, Toast.LENGTH_SHORT).show()

    if (pickingRegion) {
        RegionPickerDialog(
            currentCode = cityCode,
            onDismiss = { pickingRegion = false },
            onPick = { city ->
                pickingRegion = false
                if (city.code != cityCode) {
                    cityCode = city.code
                    WidgetStore.setCityCode(context, city.code)
                    BusWidgetProvider.requestRefresh(context, restart = true)
                    toast(Cities.label(city.code) + "(으)로 바꿨습니다")
                }
            }
        )
    }

    OneUiScreen(title = "설정", onBack = onBack) {
        OneUiGroupLabel("계정")
        OneUiCard {
            OneUiRow(
                title = "계정 설정",
                summary = "네이버로 로그인해 즐겨찾기를 보관합니다",
                iconRes = R.drawable.ic_nav_account,
                onClick = { context.startActivity(Intent(context, AccountActivity::class.java)) }
            )
        }

        OneUiGroupLabel("지역")
        OneUiCard {
            OneUiRow(
                title = "지역 설정",
                summary = Cities.label(cityCode),
                iconRes = R.drawable.ic_nav_map_outline,
                onClick = { pickingRegion = true }
            )
        }

        OneUiGroupLabel("안내 음성")
        OneUiCard {
            OneUiVolumeSliderRow(
                title = "안내 음성 크기",
                value = voiceVolume,
                onValueChange = {
                    voiceVolume = it
                    AlarmVoice.setVolume(context, it)
                    previewTick++
                }
            )
            OneUiDivider()
            OneUiSwitchRow(
                title = "안내 시 미디어 자동 조절",
                checked = duckMedia,
                onCheckedChange = { AlarmVoice.setDuckMedia(context, it); duckMedia = it }
            )
            OneUiDivider()
            OneUiSwitchRow(
                title = "음향 기기 연결 시에만 제공",
                checked = deviceOnly,
                onCheckedChange = { AlarmVoice.setDeviceOnly(context, it); deviceOnly = it }
            )
        }

        OneUiGroupLabel("사용")
        OneUiCard {
            OneUiSwitchRow(
                title = "진동 피드백",
                summary = "버튼을 누르거나 창을 펼칠 때 짧게 진동합니다",
                checked = haptics,
                onCheckedChange = {
                    Haptics.setEnabled(context, it)
                    haptics = it
                    // 켰을 때는 꺼져 있던 상태라 스위치가 울리지 않았으니, 켜졌다는 걸 한 번 느끼게 한다
                    if (it) Haptics.perform(context, Haptics.Kind.On)
                }
            )
        }

        OneUiGroupLabel("위젯")
        OneUiCard {
            OneUiRow(
                title = "모든 위젯 새로고침",
                summary = "홈 화면의 위젯 도착 정보를 지금 다시 불러옵니다",
                iconRes = R.drawable.ic_refresh,
                onClick = {
                    BusWidgetProvider.requestRefresh(context)
                    toast("위젯을 새로고침했습니다")
                }
            )
        }

        OneUiGroupLabel("앱 정보")
        OneUiCard { UpdateRow(startUpdate) }
    }
}
