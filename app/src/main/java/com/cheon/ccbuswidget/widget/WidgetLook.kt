package com.cheon.ccbuswidget.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 위젯 배경 투명도와 글자색 — 삼성 캘린더 위젯과 같은 규칙.
 *
 * 투명도는 4단계 (0 → 99%, 1 → 70%, 2 → 35%, 3 → 0%), 배경 알파 = round((1 - 투명도) × 255).
 * 알파 1~254 면 One UI 홈이 뒤 배경화면을 블러해 주고, 255(투명도 0%)면 블러 없는 불투명 판이 된다.
 *
 * 글자색: 가장 투명한 단계(투명도 × 255 > 229.5)에서만 배경화면 밝기를 따른다
 * (One UI 홈이 위젯 옵션에 넣어 주는 semIsWallpaperLight). 그 외에는 배경 색조를 따른다.
 */
object WidgetLook {

    val TRANSPARENCY = floatArrayOf(0.99f, 0.70f, 0.35f, 0f)
    const val LEVELS = 4

    private const val WALLPAPER_LIGHT_KEY = "semIsWallpaperLight"

    fun transparencyPercent(level: Int): Int = (TRANSPARENCY[clamp(level)] * 100).roundToInt()

    /** 배경 알파 0~255 */
    fun backgroundAlpha(level: Int): Int = ((1f - TRANSPARENCY[clamp(level)]) * 255).roundToInt()

    /** 이 단계에서는 글자색이 배경화면 밝기를 따르는지 */
    fun followsWallpaper(level: Int): Boolean = TRANSPARENCY[clamp(level)] * 255 > 229.5f

    /**
     * 흰 글자를 쓸지.
     * [darkTint]: 배경 색조가 어두운지 · [wallpaperLight]: 런처가 알려준 배경화면 밝기 (모르면 null)
     */
    fun lightText(level: Int, darkTint: Boolean, wallpaperLight: Boolean?): Boolean =
        if (followsWallpaper(level) && wallpaperLight != null) !wallpaperLight else darkTint

    /** One UI 홈이 알려준 배경화면 밝기. 다른 런처라 키가 없으면 null */
    fun wallpaperLight(context: Context, appWidgetId: Int): Boolean? = runCatching {
        val o = AppWidgetManager.getInstance(context).getAppWidgetOptions(appWidgetId)
        if (o.containsKey(WALLPAPER_LIGHT_KEY)) o.getBoolean(WALLPAPER_LIGHT_KEY) else null
    }.getOrNull()

    /** 예전에 저장한 불투명도(0~100%)를 가장 가까운 단계로 */
    fun levelFromOpacityPercent(opacity: Int): Int {
        val t = 1f - opacity.coerceIn(0, 100) / 100f
        return TRANSPARENCY.indices.minBy { abs(TRANSPARENCY[it] - t) }
    }

    private fun clamp(level: Int) = level.coerceIn(0, LEVELS - 1)
}
