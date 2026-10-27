package com.cheon.ccbuswidget.ui

import android.content.Context
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

/**
 * 앱 전체 햅틱(진동 피드백).
 *
 * 갤럭시처럼 정밀 진동 모터가 있는 폰은 '짧고 또렷한' 기본 진동 조각(primitive)으로 울려
 * 묵직하게 '털컥' 하지 않고 '톡' 하고 끝나게 한다. 없는 폰은 시스템 기본 클릭 진동으로 대신한다.
 * 시스템 설정의 '터치 진동'을 끈 사람에게는 울리지 않는다 (터치용 진동으로 보냄).
 * 앱 설정의 '진동 피드백'으로 끌 수도 있다.
 */
object Haptics {

    enum class Kind {
        /** 버튼 · 줄 누르기 */
        Tap,
        /** 탭 바꾸기 · 칩 고르기 · 슬라이더 한 칸 */
        Tick,
        /** 켜기 (스위치 켬 · 즐겨찾기 추가) */
        On,
        /** 끄기 (스위치 끔 · 즐겨찾기 해제) */
        Off,
        /** 중요한 것을 켰을 때 (알람 켬) — 톡톡 두 번 */
        Confirm,
        /** 중요한 것을 껐을 때 (알람 끔) — 낮고 둥근 한 번 */
        Cancel,
        /** 시트가 펼쳐지거나 접혀 자리를 잡았을 때 */
        Snap
    }

    private const val PREFS = "haptics"
    private const val KEY_ENABLED = "enabled"

    fun isEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, true)

    fun setEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ENABLED, enabled).apply()
        cachedEnabled = enabled
    }

    @Volatile private var cachedEnabled: Boolean? = null
    @Volatile private var vibrator: Vibrator? = null
    @Volatile private var primitives: Boolean? = null

    fun perform(context: Context, kind: Kind) {
        val enabled = cachedEnabled ?: isEnabled(context).also { cachedEnabled = it }
        if (!enabled) return
        val v = vibrator ?: vibratorOf(context.applicationContext)?.also { vibrator = it } ?: return
        if (!v.hasVibrator()) return
        val effect = effectFor(v, kind) ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= 33) {
                v.vibrate(effect, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_TOUCH))
            } else {
                @Suppress("DEPRECATION")
                v.vibrate(
                    effect,
                    android.media.AudioAttributes.Builder()
                        .setUsage(android.media.AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                        .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
            }
        }
    }

    private fun effectFor(v: Vibrator, kind: Kind): VibrationEffect? {
        if (Build.VERSION.SDK_INT >= 30 && hasPrimitives(v)) {
            val c = VibrationEffect.startComposition()
            when (kind) {
                Kind.Tap -> c.addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, 1f)
                Kind.Tick -> c.addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, 0.7f)
                Kind.On -> c.addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, 1f)
                    .addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, 0.8f, 30)
                Kind.Off -> c.addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, 0.8f)
                Kind.Confirm -> c.addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, 1f)
                    .addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, 1f, 80)
                Kind.Cancel -> c.addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, 1f)
                    .addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, 0.7f, 60)
                Kind.Snap -> c.addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, 0.75f)
            }
            return c.compose()
        }
        if (Build.VERSION.SDK_INT >= 29) {
            return VibrationEffect.createPredefined(
                when (kind) {
                    Kind.Tap, Kind.On, Kind.Off, Kind.Snap -> VibrationEffect.EFFECT_CLICK
                    Kind.Tick -> VibrationEffect.EFFECT_TICK
                    Kind.Confirm -> VibrationEffect.EFFECT_DOUBLE_CLICK
                    Kind.Cancel -> VibrationEffect.EFFECT_HEAVY_CLICK
                }
            )
        }
        // 안드로이드 9 이하: 아주 짧게만
        return VibrationEffect.createOneShot(
            when (kind) {
                Kind.Confirm, Kind.Cancel -> 35L
                Kind.Tick -> 15L
                else -> 25L
            },
            VibrationEffect.DEFAULT_AMPLITUDE
        )
    }

    private fun hasPrimitives(v: Vibrator): Boolean {
        primitives?.let { return it }
        val ok = Build.VERSION.SDK_INT >= 30 && v.areAllPrimitivesSupported(
            VibrationEffect.Composition.PRIMITIVE_CLICK,
            VibrationEffect.Composition.PRIMITIVE_TICK
        )
        primitives = ok
        return ok
    }

    private fun vibratorOf(context: Context): Vibrator? =
        if (Build.VERSION.SDK_INT >= 31) {
            context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Vibrator::class.java)
        }
}

/** 컴포즈 화면에서 쓰는 햅틱 — `val haptic = rememberHaptic(); haptic(Haptics.Kind.Tap)` */
@Composable
fun rememberHaptic(): (Haptics.Kind) -> Unit {
    val context = LocalContext.current
    return remember(context) { { kind: Haptics.Kind -> Haptics.perform(context, kind) } }
}
