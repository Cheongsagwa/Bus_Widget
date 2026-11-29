package com.cheon.ccbuswidget.ui.oneui
// 설정 · 계정 화면용 One UI 스타일 부품 (앱 지도 화면과 같은 색 · 버튼 · 아이콘을 쓴다)
import com.cheon.ccbuswidget.ui.Haptics
import com.cheon.ccbuswidget.ui.rememberHaptic
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.cheon.ccbuswidget.R
import com.cheon.ccbuswidget.feature.stopdetail.RoundFloatingButton
import com.cheon.ccbuswidget.ui.theme.Tokens

/** One UI 설정 화면 치수 */
internal object OneUi {
    val sidePadding = 12.dp
    val cardCorner = 26.dp
    val rowPaddingH = 20.dp
    val rowPaddingV = 15.dp
    val rowMinHeight = 60.dp
    val iconSize = 24.dp
    val iconBox = 40.dp
    val titleSpace = 170.dp
    val largeTitle = 32.sp
    val smallTitle = 20.sp
    val groupLabel = 14.sp
    val rowTitle = 17.sp
    val rowSummary = 14.sp
}

/**
 * One UI 모양의 화면 틀 — 위쪽의 큰 제목(스크롤하면 작은 제목으로 바뀜) + 떠 있는 뒤로 버튼.
 * 뒤로 버튼은 지도 화면 · 확장창의 떠 있는 버튼과 같은 자리 · 모양이다.
 */
@Composable
fun OneUiScreen(
    title: String,
    onBack: () -> Unit,
    content: @Composable ColumnScope.() -> Unit
) {
    val scroll = rememberScrollState()
    val status = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val nav = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val density = LocalDensity.current
    // 큰 제목이 거의 다 올라가면 위쪽 줄에 작은 제목이 나타난다
    val smallTitleAlpha by remember {
        derivedStateOf {
            val start = with(density) { (OneUi.titleSpace - 70.dp).toPx() }
            val end = with(density) { OneUi.titleSpace.toPx() }
            ((scroll.value - start) / (end - start)).coerceIn(0f, 1f)
        }
    }
    val surface = colorResource(R.color.oneui_background)
    Box(Modifier.fillMaxSize().background(surface)) {
        Column(
            Modifier.fillMaxSize().verticalScroll(scroll)
                .padding(top = status, bottom = nav + 24.dp)
        ) {
            // 큰 제목 (One UI: 화면 위쪽 여백을 크게 두고 제목을 아래쪽에)
            Box(
                Modifier.fillMaxWidth().height(OneUi.titleSpace)
                    .alpha(1f - smallTitleAlpha),
                contentAlignment = Alignment.BottomStart
            ) {
                Text(
                    title,
                    modifier = Modifier.padding(start = 28.dp, bottom = 24.dp),
                    fontSize = OneUi.largeTitle,
                    lineHeight = OneUi.largeTitle,
                    fontWeight = FontWeight.Bold,
                    color = colorResource(R.color.glass_on_surface)
                )
            }
            Column(
                Modifier.fillMaxWidth().padding(horizontal = OneUi.sidePadding),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                content = content
            )
        }

        // 위쪽 줄: 뒤로 버튼 + (스크롤하면) 작은 제목. 뒤로 가는 목록이 비치지 않게 배경을 깐다
        Box(
            Modifier.fillMaxWidth()
                .background(surface.copy(alpha = smallTitleAlpha))
                .padding(top = status + Tokens.Glass.topBarTop, bottom = Tokens.Glass.topBarTop)
                .height(Tokens.Glass.buttonSize)
        ) {
            RoundFloatingButton(
                iconRes = R.drawable.ic_back,
                description = "뒤로",
                modifier = Modifier.align(Alignment.CenterStart).padding(start = Tokens.Glass.buttonMargin),
                onClick = onBack
            )
            Text(
                title,
                modifier = Modifier.align(Alignment.Center).alpha(smallTitleAlpha),
                fontSize = OneUi.smallTitle,
                fontWeight = FontWeight.Bold,
                color = colorResource(R.color.glass_on_surface),
                maxLines = 1
            )
        }
    }
}

/** 카드 위의 작은 묶음 이름 (One UI 의 카테고리 제목) */
@Composable
fun OneUiGroupLabel(text: String) {
    Text(
        text,
        modifier = Modifier.padding(start = 24.dp, top = 8.dp),
        fontSize = OneUi.groupLabel,
        fontWeight = FontWeight.SemiBold,
        color = colorResource(R.color.search_secondary)
    )
}

/** 모서리가 둥근 흰 카드 (확장창의 떠 있는 버튼과 같은 색) */
@Composable
fun OneUiCard(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(OneUi.cardCorner))
            .background(colorResource(R.color.oneui_card)),
        content = content
    )
}

/** 카드 안 줄 사이 구분선 (글자 시작 위치부터) */
@Composable
fun OneUiDivider(inset: Boolean = false) {
    Box(
        Modifier.fillMaxWidth()
            .padding(start = if (inset) OneUi.rowPaddingH + OneUi.iconBox + 14.dp else OneUi.rowPaddingH,
                end = OneUi.rowPaddingH)
            .height(1.dp)
            .background(colorResource(R.color.oneui_divider))
    )
}

/**
 * 카드 안 한 줄 — (아이콘) 제목 / 요약.
 * [titleColor] 로 위험한 동작(빨강) · 강조(파랑)를 나타낸다.
 */
@Composable
fun OneUiRow(
    title: String,
    summary: String? = null,
    iconRes: Int? = null,
    iconTint: Color = colorResource(R.color.glass_on_surface),
    titleColor: Color = colorResource(R.color.glass_on_surface),
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null,
    /** 누를 때 울릴 햅틱 (null = 직접 울림) */
    haptic: Haptics.Kind? = Haptics.Kind.Tap,
    trailing: (@Composable () -> Unit)? = null
) {
    val buzz = rememberHaptic()
    Row(
        Modifier.fillMaxWidth()
            .heightIn(min = OneUi.rowMinHeight)
            .then(if (onClick != null) Modifier.clickable(enabled = enabled) {
                haptic?.let(buzz)
                onClick()
            } else Modifier)
            .padding(horizontal = OneUi.rowPaddingH, vertical = OneUi.rowPaddingV)
            .alpha(if (enabled) 1f else 0.4f),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (iconRes != null) {
            Box(
                Modifier.size(OneUi.iconBox)
                    .background(colorResource(R.color.oneui_background), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(painterResource(iconRes), null, tint = iconTint, modifier = Modifier.size(OneUi.iconSize))
            }
            Spacer(Modifier.width(14.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = OneUi.rowTitle, lineHeight = 22.sp, color = titleColor)
            if (!summary.isNullOrBlank()) {
                Text(
                    summary,
                    modifier = Modifier.padding(top = 2.dp),
                    fontSize = OneUi.rowSummary,
                    lineHeight = 19.sp,
                    color = colorResource(R.color.search_secondary)
                )
            }
        }
        if (trailing != null) {
            Spacer(Modifier.width(12.dp))
            trailing()
        }
    }
}

/** 카드 안 설명 글 (도움말) */
@Composable
fun OneUiText(title: String, body: String) {
    Column(Modifier.fillMaxWidth().padding(horizontal = OneUi.rowPaddingH, vertical = 18.dp)) {
        Text(title, fontSize = OneUi.rowTitle, fontWeight = FontWeight.SemiBold,
            color = colorResource(R.color.glass_on_surface))
        Text(
            body,
            modifier = Modifier.padding(top = 8.dp),
            fontSize = OneUi.rowSummary,
            lineHeight = 21.sp,
            color = colorResource(R.color.search_secondary)
        )
    }
}

/** 카드 안 입력칸 — 위에 이름, 아래에 둥근 회색 칸 (One UI 편집 칸) */
@Composable
fun OneUiTextField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String = "",
    singleLine: Boolean = true
) {
    val onSurface = colorResource(R.color.glass_on_surface)
    Column(Modifier.fillMaxWidth().padding(horizontal = OneUi.rowPaddingH, vertical = 12.dp)) {
        Text(label, fontSize = OneUi.rowSummary, fontWeight = FontWeight.SemiBold,
            color = colorResource(R.color.search_secondary))
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = singleLine,
            maxLines = if (singleLine) 1 else 4,
            textStyle = LocalTextStyle.current.copy(fontSize = 16.sp, lineHeight = 21.sp, color = onSurface),
            cursorBrush = SolidColor(colorResource(R.color.app_accent)),
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            decorationBox = { inner ->
                Box(
                    Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(colorResource(R.color.oneui_background))
                        .padding(horizontal = 16.dp, vertical = 13.dp)
                ) {
                    if (value.isEmpty() && placeholder.isNotEmpty()) {
                        Text(placeholder, fontSize = 16.sp, color = colorResource(R.color.search_secondary),
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    inner()
                }
            }
        )
    }
}

/** 알약 모양 버튼 (One UI 의 큰 버튼). [filled] 가 아니면 카드색 바탕에 강조색 글자 */
@Composable
fun OneUiButton(
    text: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    filled: Boolean = true,
    color: Color = colorResource(R.color.app_accent),
    contentColor: Color = colorResource(R.color.app_on_accent)
) {
    val buzz = rememberHaptic()
    Box(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp)
            .height(52.dp)
            .clip(RoundedCornerShape(26.dp))
            .background(if (filled) color else colorResource(R.color.oneui_card))
            .clickable(enabled = enabled) {
                buzz(Haptics.Kind.Tap)
                onClick()
            }
            .alpha(if (enabled) 1f else 0.5f),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text,
            fontSize = 17.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (filled) contentColor else color,
            textAlign = TextAlign.Center
        )
    }
}

/** 화면 맨 아래 작은 안내 글 */
@Composable
fun OneUiFootnote(text: String) {
    Text(
        text,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 4.dp),
        fontSize = 13.sp,
        lineHeight = 18.sp,
        color = colorResource(R.color.search_secondary)
    )
}

/** 켜고 끄는 줄 (One UI 스위치) */
@Composable
fun OneUiSwitchRow(title: String, summary: String? = null, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    val buzz = rememberHaptic()
    OneUiRow(
        title = title,
        summary = summary,
        onClick = {
            buzz(if (!checked) Haptics.Kind.On else Haptics.Kind.Off)
            onCheckedChange(!checked)
        },
        haptic = null,
        // 줄 전체가 눌리므로 스위치는 모양만 그린다
        trailing = { OneUiSwitch(checked) }
    )
}

/**
 * One UI 9 스위치 — 알약 막대 + 둥근 손잡이.
 * 켜지면 막대가 글자색(다크: 흰색 / 라이트: 검정)으로 차고 손잡이는 카드색으로 오른쪽에 붙는다.
 */
@Composable
fun OneUiSwitch(checked: Boolean, modifier: Modifier = Modifier) {
    val on = colorResource(R.color.oneui_on)
    val card = colorResource(R.color.oneui_card)
    val offTrack = colorResource(R.color.oneui_track)
    val progress by animateFloatAsState(if (checked) 1f else 0f, tween(200), label = "switch")
    Canvas(modifier.size(width = 38.dp, height = 23.dp)) {
        val r = size.height / 2
        val track = lerp(offTrack, on, progress)
        drawRoundRect(track, cornerRadius = CornerRadius(r, r))
        val thumbR = r - 2.5.dp.toPx()
        val cx = r + (size.width - 2 * r) * progress
        drawCircle(card, thumbR, Offset(cx, r))
    }
}

/** 값을 밀어서 고르는 줄 — 제목 오른쪽에 지금 값, 아래에 막대 */
@Composable
fun OneUiSliderRow(
    title: String,
    valueText: String,
    summary: String? = null,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int = 0,
    onValueChange: (Float) -> Unit
) {
    val buzz = rememberHaptic()
    // 칸이 있는 슬라이더는 한 칸 넘어갈 때마다 '톡'
    val stepOf: (Float) -> Int = { v ->
        if (steps <= 0) 0
        else kotlin.math.round((v - range.start) / (range.endInclusive - range.start) * (steps + 1)).toInt()
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = OneUi.rowPaddingH, vertical = 14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, modifier = Modifier.weight(1f), fontSize = OneUi.rowTitle,
                color = colorResource(R.color.glass_on_surface))
            Text(valueText, fontSize = OneUi.rowSummary, fontWeight = FontWeight.SemiBold,
                color = colorResource(R.color.search_secondary))
        }
        if (!summary.isNullOrBlank()) {
            Text(summary, modifier = Modifier.padding(top = 2.dp), fontSize = OneUi.rowSummary,
                lineHeight = 19.sp, color = colorResource(R.color.search_secondary))
        }
        OneUiSlider(
            value = value,
            range = range,
            steps = steps,
            modifier = Modifier.padding(top = 10.dp),
            onValueChange = { v ->
                if (steps > 0 && stepOf(v) != stepOf(value)) buzz(Haptics.Kind.Tick)
                onValueChange(v)
            }
        )
    }
}

/**
 * One UI 9 슬라이더 — 두꺼운 알약 막대, 지나온 쪽은 글자색으로 채우고
 * 손잡이는 글자색 테두리 + 카드색 속. 눌러서 바로 옮기거나 끌어서 고른다.
 */
@Composable
fun OneUiSlider(
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    steps: Int = 0
) {
    val on = colorResource(R.color.oneui_on)
    val card = colorResource(R.color.oneui_card)
    val inactive = colorResource(R.color.oneui_track)
    val span = range.endInclusive - range.start
    val fraction = if (span == 0f) 0f else ((value - range.start) / span).coerceIn(0f, 1f)
    val change by rememberUpdatedState(onValueChange)
    val density = LocalDensity.current
    val thumbR = with(density) { 10.dp.toPx() }

    fun valueAt(x: Float, width: Float): Float {
        val f = ((x - thumbR) / (width - 2 * thumbR)).coerceIn(0f, 1f)
        val snapped = if (steps > 0) kotlin.math.round(f * (steps + 1)) / (steps + 1) else f
        return range.start + snapped * span
    }

    Canvas(
        modifier.fillMaxWidth().height(32.dp)
            .pointerInput(range, steps) {
                detectTapGestures { change(valueAt(it.x, size.width.toFloat())) }
            }
            .pointerInput(range, steps) {
                detectHorizontalDragGestures(
                    onDragStart = { change(valueAt(it.x, size.width.toFloat())) }
                ) { c, _ ->
                    c.consume()
                    change(valueAt(c.position.x, size.width.toFloat()))
                }
            }
    ) {
        val cy = size.height / 2
        val trackH = 14.dp.toPx()
        val corner = CornerRadius(trackH / 2, trackH / 2)
        val cx = thumbR + (size.width - 2 * thumbR) * fraction
        // 막대 전체 → 지나온 쪽
        drawRoundRect(inactive, Offset(0f, cy - trackH / 2), Size(size.width, trackH), corner)
        drawRoundRect(on, Offset(0f, cy - trackH / 2), Size(cx + trackH / 2, trackH), corner)
        // 칸 표시 (작은 점)
        if (steps > 0) {
            val dot = 1.6.dp.toPx()
            for (i in 0..steps + 1) {
                val x = thumbR + (size.width - 2 * thumbR) * i / (steps + 1)
                if (kotlin.math.abs(x - cx) < thumbR) continue
                drawCircle(if (x < cx) card.copy(alpha = 0.5f) else on.copy(alpha = 0.35f), dot, Offset(x, cy))
            }
        }
        // 손잡이: 글자색 테두리 + 카드색 속
        drawCircle(on, thumbR, Offset(cx, cy))
        drawCircle(card, thumbR - 2.5.dp.toPx(), Offset(cx, cy))
    }
}

/** 고를 수 있는 알약 (노선 번호 고르기 등). 고르면 [selectedColor] 로 채운다 */
@Composable
fun OneUiChip(text: String, selected: Boolean, selectedColor: Color, onClick: () -> Unit) {
    val buzz = rememberHaptic()
    Box(
        Modifier.clip(RoundedCornerShape(20.dp))
            .background(if (selected) selectedColor else colorResource(R.color.oneui_background))
            .clickable {
                buzz(Haptics.Kind.Tick)
                onClick()
            }
            .padding(horizontal = 16.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (selected) Color.White else colorResource(R.color.glass_on_surface),
            maxLines = 1
        )
    }
}

/**
 * One UI 9 입력 팝업 — 화면 아래(키보드 바로 위)에 뜨는 둥근 카드.
 * 밑줄 입력칸 + 오른쪽 아래 글자 수 + "취소 | 저장" 글자 버튼.
 * 값이 처음과 같으면 저장 버튼이 흐려진다.
 */
@Composable
fun OneUiInputDialog(
    initial: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
    title: String? = null,
    subtitle: String? = null,
    placeholder: String = "텍스트 입력",
    maxLength: Int = 30
) {
    val on = colorResource(R.color.glass_on_surface)
    val secondary = colorResource(R.color.search_secondary)
    var field by remember { mutableStateOf(TextFieldValue(initial, TextRange(initial.length))) }
    val focus = remember { FocusRequester() }
    val changed = field.text.trim() != initial.trim()
    val nav = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        // 바깥(빈 곳)을 누르면 닫힌다
        Box(
            Modifier.fillMaxSize()
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null,
                    onClick = onDismiss)
                .imePadding()
                .padding(start = 10.dp, end = 10.dp, bottom = maxOf(nav, 10.dp) + 8.dp),
            contentAlignment = Alignment.BottomCenter
        ) {
            Column(
                Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(32.dp))
                    .background(colorResource(R.color.oneui_card))
                    // 카드 안을 누를 때는 닫히지 않게
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
                    .padding(top = 28.dp, bottom = 10.dp)
            ) {
                if (title != null) {
                    Text(title, modifier = Modifier.padding(horizontal = 28.dp),
                        fontSize = 19.sp, fontWeight = FontWeight.Bold, color = on)
                }
                if (subtitle != null) {
                    Text(subtitle, modifier = Modifier.padding(start = 28.dp, end = 28.dp, top = 4.dp),
                        fontSize = 14.sp, color = secondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                BasicTextField(
                    value = field,
                    onValueChange = { if (it.text.length <= maxLength) field = it },
                    singleLine = true,
                    textStyle = LocalTextStyle.current.copy(fontSize = 17.sp, lineHeight = 22.sp, color = on),
                    cursorBrush = SolidColor(colorResource(R.color.app_accent)),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { if (changed) onSave(field.text.trim()) }),
                    modifier = Modifier.fillMaxWidth()
                        .padding(start = 28.dp, end = 28.dp,
                            top = if (title != null || subtitle != null) 20.dp else 0.dp)
                        .focusRequester(focus),
                    decorationBox = { inner ->
                        Column {
                            Box(Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
                                if (field.text.isEmpty()) {
                                    Text(placeholder, fontSize = 17.sp, color = secondary,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                inner()
                            }
                            Box(Modifier.fillMaxWidth().height(2.dp).background(colorResource(R.color.oneui_on)))
                        }
                    }
                )
                Text(
                    "${field.text.length}/$maxLength",
                    modifier = Modifier.fillMaxWidth().padding(start = 28.dp, end = 28.dp, top = 10.dp),
                    fontSize = 13.sp, color = secondary, textAlign = TextAlign.End
                )
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    DialogTextButton("취소", Modifier.weight(1f), enabled = true, onClick = onDismiss)
                    Box(Modifier.width(1.dp).height(20.dp).background(colorResource(R.color.oneui_divider)))
                    DialogTextButton("저장", Modifier.weight(1f), enabled = changed) { onSave(field.text.trim()) }
                }
            }
        }
    }
    LaunchedEffect(Unit) { focus.requestFocus() }
}

@Composable
private fun DialogTextButton(text: String, modifier: Modifier, enabled: Boolean, onClick: () -> Unit) {
    Box(
        modifier.height(52.dp).clip(RoundedCornerShape(26.dp)).clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
            color = colorResource(R.color.glass_on_surface).copy(alpha = if (enabled) 1f else 0.35f))
    }
}

/** 음량처럼 고르는 줄 — 제목 아래에 (작은 스피커) 슬라이더 (큰 스피커) */
@Composable
fun OneUiVolumeSliderRow(
    title: String,
    value: Float,
    onValueChange: (Float) -> Unit,
    enabled: Boolean = true
) {
    val tint = colorResource(R.color.search_secondary)
    Column(
        Modifier.fillMaxWidth()
            .padding(horizontal = OneUi.rowPaddingH, vertical = 14.dp)
            .alpha(if (enabled) 1f else 0.4f)
    ) {
        Text(title, fontSize = OneUi.rowTitle, color = colorResource(R.color.glass_on_surface))
        Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(R.drawable.ic_volume_low), null, tint = tint, modifier = Modifier.size(22.dp))
            OneUiSlider(
                value = value,
                range = 0f..1f,
                modifier = Modifier.weight(1f).padding(horizontal = 12.dp),
                onValueChange = { if (enabled) onValueChange(it) }
            )
            Icon(painterResource(R.drawable.ic_volume_high), null, tint = tint, modifier = Modifier.size(22.dp))
        }
    }
}
