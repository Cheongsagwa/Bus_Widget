package com.cheon.ccbuswidget.alarm

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Build

/** 승하차 음성 안내 (내비게이션 안내처럼 — 음악이 나오고 있으면 잠깐 줄였다가 되돌린다) */
object AlarmVoice {

    /** 재생기 — 서비스가 끝난 뒤에도 종료 안내가 끊기지 않도록 서비스 밖(앱 전체)에 둔다 */
    private var player: MediaPlayer? = null

    fun play(context: Context, resId: Int) {
        val am = context.getSystemService(AudioManager::class.java)
        // 무음 · 진동 모드에서는 이어폰(유선 · 블루투스)이 연결돼 있을 때만 안내한다 — 이어폰으로만 들린다
        val silent = am != null && am.ringerMode != AudioManager.RINGER_MODE_NORMAL
        if (silent && !headphonesConnected(am)) return
        player?.release()
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(attrs).build()
        player = runCatching {
            MediaPlayer.create(context.applicationContext, resId, attrs, am?.generateAudioSessionId() ?: 0)
        }.getOrNull()?.apply {
            am?.requestAudioFocus(focus)
            setOnCompletionListener {
                am?.abandonAudioFocusRequest(focus)
                it.release()
                if (player === it) player = null
            }
            start()
        }
    }

    /** 이어폰 · 헤드셋이 연결돼 있는지 (유선 · 블루투스 · USB) */
    private fun headphonesConnected(am: AudioManager): Boolean {
        val types = buildSet {
            add(AudioDeviceInfo.TYPE_WIRED_HEADSET)
            add(AudioDeviceInfo.TYPE_WIRED_HEADPHONES)
            add(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP)
            add(AudioDeviceInfo.TYPE_BLUETOOTH_SCO)
            add(AudioDeviceInfo.TYPE_USB_HEADSET)
            if (Build.VERSION.SDK_INT >= 31) {
                add(AudioDeviceInfo.TYPE_BLE_HEADSET)
                add(AudioDeviceInfo.TYPE_BLE_SPEAKER)
            }
        }
        return am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { it.type in types }
    }
}
