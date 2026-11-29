package com.cheon.ccbuswidget.feature.settings

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.cheon.ccbuswidget.R
import com.cheon.ccbuswidget.data.model.Cities
import com.cheon.ccbuswidget.data.model.City
import com.cheon.ccbuswidget.ui.Haptics
import com.cheon.ccbuswidget.ui.rememberHaptic

/**
 * 지역 고르기 — One UI 9 모양의 아래쪽 카드.
 * 1단계: 도(특별시·광역시·제주 포함) 목록 → 2단계: 그 도의 시·군 목록. 고르면 바로 [onPick].
 * 처음 열 때는 지금 지역의 도가 선택된 채로 시·군 목록부터 보여 준다.
 */
@Composable
internal fun RegionPickerDialog(currentCode: String, onDismiss: () -> Unit, onPick: (City) -> Unit) {
    val current = Cities.byCode(currentCode)
    // null = 도 목록, 아니면 그 도의 시·군 목록
    var province by remember { mutableStateOf(current?.province) }
    val on = colorResource(R.color.glass_on_surface)
    val nav = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val maxListHeight = (LocalConfiguration.current.screenHeightDp * 0.6f).dp
    val buzz = rememberHaptic()

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        // 시·군 목록에서 뒤로가기 = 도 목록으로
        BackHandler(enabled = province != null) { province = null }
        Box(
            Modifier.fillMaxSize()
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null,
                    onClick = onDismiss)
                .padding(start = 10.dp, end = 10.dp, bottom = maxOf(nav, 10.dp) + 8.dp),
            contentAlignment = Alignment.BottomCenter
        ) {
            Column(
                Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(32.dp))
                    .background(colorResource(R.color.oneui_card))
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
                    .padding(top = 20.dp, bottom = 14.dp)
            ) {
                // 제목 줄 — 시·군 단계에서는 왼쪽 뒤로 버튼
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 14.dp).height(44.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (province != null) {
                        Box(
                            Modifier.size(40.dp).clip(CircleShape).clickable {
                                buzz(Haptics.Kind.Tap); province = null
                            },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(painterResource(R.drawable.ic_back), "도 목록", tint = on, modifier = Modifier.size(22.dp))
                        }
                        Spacer(Modifier.width(4.dp))
                    } else {
                        Spacer(Modifier.width(14.dp))
                    }
                    Text(province ?: "지역 선택", fontSize = 19.sp, fontWeight = FontWeight.Bold, color = on)
                }
                Spacer(Modifier.height(6.dp))

                AnimatedContent(
                    targetState = province,
                    transitionSpec = {
                        val forward = targetState != null
                        (slideInHorizontally(tween(220)) { w -> if (forward) w / 4 else -w / 4 } + fadeIn(tween(220)))
                            .togetherWith(slideOutHorizontally(tween(180)) { w -> if (forward) -w / 4 else w / 4 } + fadeOut(tween(180)))
                    },
                    label = "region"
                ) { prov ->
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max = maxListHeight)) {
                        if (prov == null) {
                            items(Cities.provinces) { p ->
                                PickerRow(text = p, selected = p == current?.province, chevron = true) {
                                    buzz(Haptics.Kind.Tap); province = p
                                }
                            }
                        } else {
                            items(Cities.inProvince(prov), key = { it.code }) { c ->
                                PickerRow(text = c.name, selected = c.code == current?.code, chevron = false) {
                                    buzz(Haptics.Kind.Tap); onPick(c)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PickerRow(text: String, selected: Boolean, chevron: Boolean, onClick: () -> Unit) {
    val on = colorResource(R.color.glass_on_surface)
    val secondary = colorResource(R.color.search_secondary)
    val mark = colorResource(R.color.oneui_on)
    Row(
        Modifier.fillMaxWidth()
            .padding(horizontal = 10.dp)
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .heightIn(min = 52.dp)
            .padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text, modifier = Modifier.weight(1f), fontSize = 17.sp, color = on,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
        )
        when {
            chevron -> Canvas(Modifier.size(14.dp)) {
                val p = Path().apply {
                    moveTo(size.width * 0.35f, size.height * 0.15f)
                    lineTo(size.width * 0.7f, size.height * 0.5f)
                    lineTo(size.width * 0.35f, size.height * 0.85f)
                }
                drawPath(p, secondary, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
            selected -> Canvas(Modifier.size(20.dp)) {
                val p = Path().apply {
                    moveTo(size.width * 0.18f, size.height * 0.52f)
                    lineTo(size.width * 0.42f, size.height * 0.74f)
                    lineTo(size.width * 0.84f, size.height * 0.28f)
                }
                drawPath(p, mark, style = Stroke(2.4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
        }
    }
}
