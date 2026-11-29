package com.cheon.ccbuswidget.alarm

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Build

/**
 * 승하차 음성 안내 (내비게이션 안내처럼 — 음악이 나오고 있으면 잠깐 줄였다가 되돌린다).
 * 크기 · 미디어 자동 조절 · 음향 기기 연결 시에만 은 설정 화면에서 바꾼다.
 */
object AlarmVoice {

    /** 재생기 — 서비스가 끝난 뒤에도 종료 안내가 끊기지 않도록 서비스 밖(앱 전체)에 둔다 */
    private var player: MediaPlayer? = null

    // ---- 설정 (설정 화면 '안내 음성') ----------------------------------------
    private const val PREF = "alarm_voice"
    private const val KEY_VOLUME = "volume"
    private const val KEY_DUCK = "duck_media"
    private const val KEY_DEVICE_ONLY = "device_only"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    /** 안내 음성 크기 0~1 (미디어 음량에 곱해진다) */
    fun volume(context: Context): Float = prefs(context).getFloat(KEY_VOLUME, 1f)
    fun setVolume(context: Context, v: Float) = prefs(context).edit().putFloat(KEY_VOLUME, v.coerceIn(0f, 1f)).apply()

    /** 안내하는 동안 음악 등 미디어 소리를 잠깐 줄인다 */
    fun duckMedia(context: Context): Boolean = prefs(context).getBoolean(KEY_DUCK, true)
    fun setDuckMedia(context: Context, on: Boolean) = prefs(context).edit().putBoolean(KEY_DUCK, on).apply()

    /** 이어폰 · 블루투스 같은 음향 기기가 연결돼 있을 때만 안내한다 */
    fun deviceOnly(context: Context): Boolean = prefs(context).getBoolean(KEY_DEVICE_ONLY, false)
    fun setDeviceOnly(context: Context, on: Boolean) = prefs(context).edit().putBoolean(KEY_DEVICE_ONLY, on).apply()

    /** 재생 중인 안내가 잡고 있는 오디오 포커스 — 다음 안내가 끊고 들어와도 반드시 돌려준다 */
    private var heldFocus: AudioFocusRequest? = null

    /** 안내 음성 자체의 속성 — 미디어 음량을 따른다 */
    private val voiceAttrs: AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    /**
     * 음악을 줄여 달라고 할 때 쓰는 속성.
     * 갤럭시는 '내비게이션 안내' 용도의 줄이기 요청을 무시하도록 설정돼 있을 수 있어
     * (dumpsys audio: mIgnoreDuckingByNavigation=true) 효과음 용도로 요청한다 (음성 비서 용도는 -35dB 로 너무 깊다) — HANDOFF.md
     */
    private val duckAttrs: AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()

    fun play(context: Context, resId: Int) {
        val am = context.getSystemService(AudioManager::class.java)
        val connected = am != null && playsThroughHeadphones(am)
        // '음향 기기 연결 시에만' 이 켜져 있으면 이어폰 · 블루투스로 나가지 않을 때 안내하지 않는다
        if (deviceOnly(context) && !connected) return
        // 무음 · 진동 모드에서는 이어폰(유선 · 블루투스)으로 나갈 때만 안내한다
        val silent = am != null && am.ringerMode != AudioManager.RINGER_MODE_NORMAL
        if (silent && !connected) return
        start(context, resId)
    }

    /** 설정에서 크기를 바꿨을 때 들려 주는 미리 듣기 (연결 · 무음 조건은 보지 않는다) */
    fun preview(context: Context, resId: Int) = start(context, resId)

    private fun start(context: Context, resId: Int) {
        val am = context.getSystemService(AudioManager::class.java)
        // 앞 안내를 끊고 들어올 때 — 앞 안내의 포커스부터 돌려줘야 음악이 줄어든 채로 남지 않는다
        stopCurrent(am)
        val volume = volume(context)
        val focus = if (duckMedia(context)) AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(duckAttrs).build() else null
        player = runCatching {
            MediaPlayer.create(context.applicationContext, resId, voiceAttrs, am?.generateAudioSessionId() ?: 0)
        }.getOrNull()?.apply {
            setVolume(volume, volume)
            // 미디어 자동 조절을 끄면 음악은 그대로 두고 안내만 겹쳐서 들린다
            if (focus != null && am != null) {
                am.requestAudioFocus(focus)
                heldFocus = focus
            }
            setOnCompletionListener { if (player === it) stopCurrent(am) }
            start()
        }
    }

    private fun stopCurrent(am: AudioManager?) {
        player?.release()
        player = null
        heldFocus?.let { am?.abandonAudioFocusRequest(it) }
        heldFocus = null
    }

    /**
     * 안내 음성이 실제로 이어폰 · 블루투스 이어폰/스피커로 나가는지.
     * '연결된 기기 목록'만 보면 안 된다 — PC 와 블루투스로 묶여 있으면 통화용(SCO) 기기가 늘 목록에 있지만
     * 소리는 휴대폰 스피커로 나간다. 그래서 Android 13+ 에서는 이 소리가 갈 기기를 직접 묻는다.
     */
    private fun playsThroughHeadphones(am: AudioManager): Boolean {
        val types = buildSet {
            add(AudioDeviceInfo.TYPE_WIRED_HEADSET)
            add(AudioDeviceInfo.TYPE_WIRED_HEADPHONES)
            add(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP)
            add(AudioDeviceInfo.TYPE_USB_HEADSET)
            if (Build.VERSION.SDK_INT >= 28) add(AudioDeviceInfo.TYPE_HEARING_AID)
            if (Build.VERSION.SDK_INT >= 31) {
                add(AudioDeviceInfo.TYPE_BLE_HEADSET)
                add(AudioDeviceInfo.TYPE_BLE_SPEAKER)
            }
        }
        val devices = if (Build.VERSION.SDK_INT >= 33) am.getAudioDevicesForAttributes(voiceAttrs)
        else am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).toList()  // 통화용 SCO 는 types 에서 뺐다
        return devices.any { it.type in types }
    }
}
