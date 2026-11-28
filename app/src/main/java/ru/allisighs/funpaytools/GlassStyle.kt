package ru.allisighs.funpaytools

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Velocity
import kotlin.math.roundToInt

/*
 * Оформление в духе "жидкого стекла" без нагрузки на видеокарту:
 * никакого живого размытия и анимаций в покое. Стекло здесь это полупрозрачная заливка
 * с лёгким градиентом и светлой кромкой сверху. Всё рисуется один раз и кэшируется
 * (drawWithCache), поэтому при прокрутке не пересчитывается.
 */

/** Цвета стекла под тему: заливка, кромка сверху и снизу. */
data class GlassColors(val top: Color, val bottom: Color, val rimTop: Color, val rimBottom: Color)

fun glassColors(theme: AppTheme): GlassColors {
    val light = ThemeManager.isLight(theme)
    val surface = ThemeManager.dialogSurface(theme)
    val accent = ThemeManager.parseColor(theme.accentColor)
    return if (light) GlassColors(
        top = Color.White.copy(alpha = 0.86f),
        bottom = lerp(Color.White, accent, 0.05f).copy(alpha = 0.74f),
        rimTop = Color.White.copy(alpha = 0.95f),
        rimBottom = Color.Black.copy(alpha = 0.07f)
    ) else GlassColors(
        top = lerp(surface, Color.White, 0.07f).copy(alpha = 0.82f),
        bottom = surface.copy(alpha = 0.70f),
        rimTop = Color.White.copy(alpha = 0.16f),
        rimBottom = Color.White.copy(alpha = 0.04f)
    )
}

/** Один общий лист под шапкой и списком чатов, чтобы между ними не было ступеньки цвета. */
fun chatSheetColor(theme: AppTheme): Color =
    ThemeManager.parseColor(theme.surfaceColor).copy(alpha = theme.containerOpacity)

/** Стеклянная подложка: градиентная заливка и тонкая кромка (светлее сверху). */
fun Modifier.glass(shape: Shape, colors: GlassColors, rim: Dp = 0.8.dp): Modifier =
    this
        .drawWithCache {
            val outline = shape.createOutline(size, layoutDirection, this)
            val fill = Brush.verticalGradient(listOf(colors.top, colors.bottom))
            onDrawBehind { drawOutlineFill(outline, fill) }
        }
        .border(rim, Brush.verticalGradient(listOf(colors.rimTop, colors.rimBottom)), shape)

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawOutlineFill(outline: Outline, brush: Brush) {
    when (outline) {
        is Outline.Rectangle -> drawRect(brush, outline.rect.topLeft, outline.rect.size)
        is Outline.Rounded -> {
            val p = Path().apply { addRoundRect(outline.roundRect) }
            drawPath(p, brush)
        }
        is Outline.Generic -> drawPath(outline.path, brush)
    }
}

/**
 * Пузырь сообщения: скруглённый прямоугольник, у последнего сообщения
 * в группе загнутый хвостик снизу (справа у своих, слева у чужих).
 * Ширина хвостика tail всегда зарезервирована сбоку, чтобы пузыри в группе стояли ровно:
 * содержимому нужен отступ tail с этой стороны.
 */
class BubbleShape(
    private val isMe: Boolean,
    private val first: Boolean,
    private val last: Boolean,
    private val big: Dp = 17.dp,
    private val small: Dp = 6.dp,
    private val tail: Dp = 6.dp
) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val r = with(density) { big.toPx() }
        val s = with(density) { small.toPx() }
        val tw = with(density) { tail.toPx() }
        val w = size.width
        val h = size.height
        // тело пузыря без полосы под хвостик
        val left = if (isMe) 0f else tw
        val right = if (isMe) w - tw else w
        val rr = minOf(r, (right - left) / 2f, h / 2f)
        val ss = minOf(s, rr)
        // углы со стороны собеседника: большие; со своей стороны в группе: маленькие
        val topNear = if (first) rr else ss        // верхний угол со стороны хвостика
        val bottomNear = if (last) 0f else ss      // нижний угол со стороны хвостика (у хвостика острый)
        val tl = if (isMe) rr else topNear
        val tr = if (isMe) topNear else rr
        val br = if (isMe) bottomNear else rr
        val bl = if (isMe) rr else bottomNear
        val body = RoundRect(
            Rect(left, 0f, right, h),
            topLeft = CornerRadius(tl), topRight = CornerRadius(tr),
            bottomRight = CornerRadius(br), bottomLeft = CornerRadius(bl)
        )
        if (!last) return Outline.Rounded(body)
        val path = Path().apply { addRoundRect(body) }
        // хвостик: плавный изгиб от боковой стороны к острому кончику внизу
        val th = minOf(with(density) { 11.dp.toPx() }, h - rr)
        val tailPath = Path().apply {
            if (isMe) {
                moveTo(right, h - th)
                cubicTo(right, h - th * 0.35f, right + tw * 0.25f, h - 1.2f, w, h)
                lineTo(right - tw, h)
                lineTo(right - tw, h - th)
                close()
            } else {
                moveTo(left, h - th)
                cubicTo(left, h - th * 0.35f, left - tw * 0.25f, h - 1.2f, 0f, h)
                lineTo(left + tw, h)
                lineTo(left + tw, h - th)
                close()
            }
        }
        val out = Path()
        out.op(path, tailPath, androidx.compose.ui.graphics.PathOperation.Union)
        return Outline.Generic(out)
    }
}

/**
 * Фон переписки, узор как на обоях: мягкий градиент в цвет темы и тонкие значки
 * (геймпад, звезда, сердце, облачко сообщения...). Рисуется один раз в отдельный слой:
 * при прокрутке сообщений он не перерисовывается. Не показывается, если у пользователя свои обои.
 */
@androidx.compose.runtime.Composable
fun ChatBackdrop(theme: AppTheme, modifier: Modifier = Modifier) {
    if (theme.useWallpaper) return
    val light = ThemeManager.isLight(theme)
    val bg = ThemeManager.parseColorOpaque(theme.originalBackgroundColor.ifBlank { theme.backgroundColor })
    val accent = ThemeManager.parseColor(theme.accentColor)
    val top = lerp(bg, accent, if (light) 0.045f else 0.10f)
    val bottom = lerp(bg, accent, if (light) 0.01f else 0.02f)
    val custom = theme.patternColor?.takeIf { it.isNotBlank() }?.let { runCatching { ThemeManager.parseColorOpaque(it) }.getOrNull() }
    val ink = when {
        custom != null -> custom.copy(alpha = if (light) 0.14f else 0.10f)
        light -> lerp(accent, Color.Black, 0.2f).copy(alpha = 0.09f)
        else -> Color.White.copy(alpha = 0.05f)
    }
    val showIcons = !theme.hidePattern
    androidx.compose.foundation.layout.Box(
        modifier
            // clip обязателен: верхний ряд узора начинается выше края и иначе ложится на шапку чата
            .graphicsLayer { clip = true }
            .drawWithCache {
                val grad = Brush.verticalGradient(listOf(top, bottom))
                val tile = 200.dp.toPx()
                val u = tile / 200f
                val stroke = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.6.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round)
                val icons = doodleTile(u)
                onDrawBehind {
                    drawRect(grad)
                    if (!showIcons) return@onDrawBehind
                    var row = 0
                    var y = -tile / 2f
                    while (y < size.height + tile) {
                        var x = if (row % 2 == 0) 0f else -tile / 2f
                        while (x < size.width + tile) {
                            translate(x, y) { icons.forEach { drawPath(it, ink, style = stroke) } }
                            x += tile
                        }
                        y += tile
                        row++
                    }
                }
            }
    )
}

/** Значки одной плитки узора 200x200 (u: пикселей в единице). */
private fun doodleTile(u: Float): List<Path> {
    fun p(block: Path.() -> Unit) = Path().apply(block)
    fun Path.circle(cx: Float, cy: Float, r: Float) = addOval(Rect(cx - r, cy - r, cx + r, cy + r).scaled(u))
    val list = ArrayList<Path>()
    // геймпад
    list += p {
        addRoundRect(RoundRect(Rect(14f * u, 22f * u, 50f * u, 44f * u), CornerRadius(10f * u)))
        moveTo(23f * u, 33f * u); lineTo(31f * u, 33f * u); moveTo(27f * u, 29f * u); lineTo(27f * u, 37f * u)
        circle(39f, 31f, 1.6f); circle(43f, 35f, 1.6f)
    }
    // звезда
    list += p {
        val cx = 118f; val cy = 30f; val r1 = 11f; val r2 = 4.6f
        for (i in 0 until 10) {
            val a = Math.toRadians((i * 36 - 90).toDouble())
            val r = if (i % 2 == 0) r1 else r2
            val x = (cx + r * kotlin.math.cos(a)).toFloat() * u
            val y = (cy + r * kotlin.math.sin(a)).toFloat() * u
            if (i == 0) moveTo(x, y) else lineTo(x, y)
        }
        close()
    }
    // сердце
    list += p {
        moveTo(176f * u, 78f * u)
        cubicTo(160f * u, 66f * u, 166f * u, 52f * u, 176f * u, 60f * u)
        cubicTo(186f * u, 52f * u, 192f * u, 66f * u, 176f * u, 78f * u)
        close()
    }
    // облачко сообщения
    list += p {
        addRoundRect(RoundRect(Rect(62f * u, 92f * u, 98f * u, 116f * u), CornerRadius(9f * u)))
        moveTo(70f * u, 116f * u); lineTo(66f * u, 124f * u); lineTo(78f * u, 116f * u)
    }
    // ромб (кристалл)
    list += p {
        moveTo(150f * u, 112f * u); lineTo(160f * u, 124f * u); lineTo(150f * u, 140f * u); lineTo(140f * u, 124f * u); close()
        moveTo(140f * u, 124f * u); lineTo(160f * u, 124f * u)
    }
    // монетка
    list += p { circle(26f, 150f, 10f); circle(26f, 150f, 5.5f) }
    // плюс и точки
    list += p { moveTo(100f * u, 170f * u); lineTo(100f * u, 182f * u); moveTo(94f * u, 176f * u); lineTo(106f * u, 176f * u) }
    list += p { circle(190f, 186f, 2f); circle(70f, 60f, 1.8f); circle(130f, 74f, 1.6f) }
    // молния
    list += p {
        moveTo(176f * u, 136f * u); lineTo(168f * u, 152f * u); lineTo(176f * u, 152f * u); lineTo(170f * u, 168f * u)
    }
    return list
}

private fun Rect.scaled(u: Float) = Rect(left * u, top * u, right * u, bottom * u)

/**
 * Нижняя панель вкладок: плавающая стеклянная "пилюля" над содержимым,
 * у выбранной вкладки своя подсвеченная капсула. Без размытия, поэтому не грузит отрисовку.
 * badgeFor: число на значке вкладки (0: без числа).
 */
@Composable
fun GlassTabBar(
    items: List<Pair<Int, ImageVector>>,
    selected: Int,
    theme: AppTheme,
    badgeFor: (Int) -> Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val accent = ThemeManager.parseColor(theme.accentColor)
    val idle = ThemeManager.parseColor(theme.textSecondaryColor)
    val g = remember(theme) { glassColors(theme).let { it.copy(top = it.top.copy(alpha = 0.93f), bottom = it.bottom.copy(alpha = 0.9f)) } }
    val pill = RoundedCornerShape(50)
    Row(
        modifier
            .navigationBarsPadding()
            .padding(horizontal = 14.dp, vertical = 8.dp)
            .fillMaxWidth()
            .height(62.dp)
            .glass(pill, g)
            .padding(5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        items.forEach { (index, icon) ->
            val sel = index == selected
            val bg by animateColorAsState(
                if (sel) accent.copy(alpha = if (ThemeManager.isLight(theme)) 0.13f else 0.22f) else Color.Transparent, label = "tabbg")
            val tint by animateColorAsState(if (sel) accent else idle, label = "tabtint")
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(pill)
                    .background(bg, pill)
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onSelect(index) },
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, null, tint = tint, modifier = Modifier.size(24.dp))
                val n = badgeFor(index)
                if (n > 0) {
                    Text(
                        if (n > 99) "99+" else n.toString(),
                        color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .offset(x = 12.dp, y = 3.dp)
                            .background(accent, pill)
                            .padding(horizontal = 5.dp, vertical = 1.dp)
                    )
                }
            }
        }
    }
}

/**
 * Шапка над списком, которая уезжает вверх, когда список листают вниз, и возвращается,
 * когда список дотянули до самого верха. Сдвиг ограничен высотой шапки, поэтому ничего не копится.
 *
 * Заодно connection съедает остаток прокрутки у края списка: растяжение (overscroll) не включается
 * и не залипает, список не "тормозит" после попыток тянуть дальше края и строки нажимаются сразу.
 */
class CollapsingHeader {
    var offset by mutableFloatStateOf(0f)
        private set
    internal var height = 0
    /** false: шапка стоит на месте (например, в общем чате), остаток прокрутки всё равно гасится */
    var enabled = true
    /** Кнопка "новый чат": прячется, когда листают вниз, и появляется при прокрутке вверх */
    var fabShown by mutableStateOf(true)

    fun reset() { offset = 0f; fabShown = true }

    val connection = object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
            if (available.y < -2f) fabShown = false else if (available.y > 2f) fabShown = true
            if (!enabled || available.y >= 0f || height == 0) return Offset.Zero
            val new = (offset + available.y).coerceIn(-height.toFloat(), 0f)
            val used = new - offset
            offset = new
            return Offset(0f, used)
        }

        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
            if (enabled && available.y > 0f && height > 0) {
                offset = (offset + available.y).coerceIn(-height.toFloat(), 0f)
            }
            return available
        }

        override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity = available
    }
}

@Composable
fun rememberCollapsingHeader(): CollapsingHeader = remember { CollapsingHeader() }

/** Шапка сжимается на величину offset и плавно гаснет. Читает offset только при раскладке, без перерисовки всего экрана. */
fun Modifier.collapsingHeader(state: CollapsingHeader): Modifier = this
    .clipToBounds()
    .layout { measurable, constraints ->
        val p = measurable.measure(constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity))
        state.height = p.height
        val off = state.offset.roundToInt().coerceIn(-p.height, 0)
        layout(p.width, p.height + off) {
            p.placeWithLayer(0, off) {
                alpha = if (p.height == 0) 1f else (1f + off * 1.5f / p.height).coerceIn(0f, 1f)
            }
        }
    }

/** Круглая стеклянная кнопка в цвете акцента. Прячется уменьшением и сдвигом вниз. */
@Composable
fun GlassFab(
    visible: Boolean,
    theme: AppTheme,
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val accent = ThemeManager.parseColor(theme.accentColor)
    val shown = animateFloatAsState(if (visible) 1f else 0f, tween(180), label = "fab")
    Box(
        modifier
            .graphicsLayer {
                val v = shown.value
                alpha = v
                scaleX = 0.6f + 0.4f * v
                scaleY = 0.6f + 0.4f * v
                translationY = (1f - v) * 24.dp.toPx()
            }
            .size(50.dp)
            .clip(CircleShape)
            .drawWithCache {
                val fill = Brush.verticalGradient(listOf(lerp(accent, Color.White, 0.18f).copy(alpha = 0.94f), accent.copy(alpha = 0.88f)))
                onDrawBehind { drawCircle(fill) }
            }
            .border(0.8.dp, Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.55f), Color.White.copy(alpha = 0.06f))), CircleShape)
            .clickable(enabled = visible, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription, tint = Color.White, modifier = Modifier.size(22.dp))
    }
}

/** Цвета плашек под значками настроек: у каждой функции свой, подбирается по значку и не меняется. */
private val tileColors = listOf(
    Color(0xFF3E88F7), Color(0xFFF5A623), Color(0xFF34C759), Color(0xFFFF453A),
    Color(0xFFAF52DE), Color(0xFF32ADE6), Color(0xFFFF2D55), Color(0xFFFF9500), Color(0xFF30B0A0)
)

fun settingTileColor(icon: ImageVector): Color = tileColors[(icon.name.hashCode() and 0x7fffffff) % tileColors.size]

/** Цветная скруглённая плашка с белым значком, как в списках настроек. Включено или нет, видно по переключателю. */
@Composable
fun SettingIconTile(icon: ImageVector, on: Boolean = true, size: Dp = 32.dp) {
    val c = settingTileColor(icon)
    Box(
        Modifier
            .size(size)
            .clip(RoundedCornerShape(size * 0.28f))
            .drawWithCache {
                val fill = Brush.verticalGradient(listOf(lerp(c, Color.White, 0.12f), c))
                onDrawBehind { drawRect(fill) }
            },
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, null, tint = Color.White, modifier = Modifier.size(size * 0.62f))
    }
}

/** Место строки в общей карточке раздела: скругляются только верх первой и низ последней. */
enum class GroupPos { FIRST, MIDDLE, LAST, SINGLE }

/** true внутри панели функции: кнопки "Настроить" видны и у выключенной функции. */
val LocalInSettingSheet = androidx.compose.runtime.staticCompositionLocalOf { false }

/** true внутри карточки раздела: строки тогда не рисуют свой фон и скругления. */
val LocalSettingGroup = androidx.compose.runtime.staticCompositionLocalOf { false }

/**
 * Строка раздела настроек. Строки одного раздела стоят вплотную и вместе выглядят одной карточкой,
 * между разделами отступ.
 */
@Composable
fun SettingGroupRow(theme: AppTheme, pos: GroupPos, content: @Composable () -> Unit) {
    val r = (theme.borderRadius.coerceIn(10, 20)).dp
    val shape = when (pos) {
        GroupPos.FIRST -> RoundedCornerShape(topStart = r, topEnd = r)
        GroupPos.MIDDLE -> RoundedCornerShape(0.dp)
        GroupPos.LAST -> RoundedCornerShape(bottomStart = r, bottomEnd = r)
        GroupPos.SINGLE -> RoundedCornerShape(r)
    }
    val last = pos == GroupPos.LAST || pos == GroupPos.SINGLE
    Box(Modifier.fillMaxWidth().padding(bottom = if (last) 14.dp else 0.dp)) {
        Box(
            Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(ThemeManager.parseColor(theme.surfaceColor).copy(alpha = theme.containerOpacity))
                .padding(top = if (pos == GroupPos.FIRST || pos == GroupPos.SINGLE) 4.dp else 0.dp, bottom = if (last) 4.dp else 0.dp)
        ) {
            androidx.compose.runtime.CompositionLocalProvider(LocalSettingGroup provides true) { content() }
        }
    }
}

/** Фон отдельной карточки настройки; внутри карточки раздела фона нет (его рисует сам раздел). */
fun Modifier.settingCardBg(theme: AppTheme): Modifier = composed {
    if (LocalSettingGroup.current) Modifier
    else Modifier.clip(RoundedCornerShape(theme.borderRadius.dp)).background(ThemeManager.parseColor(theme.surfaceColor).copy(alpha = theme.containerOpacity))
}

/**
 * Короткая строка функции в списке: плашка со значком, название, пояснение и переключатель-индикатор
 * (или стрелка, если переключателя нет). Нажатие по строке или по переключателю открывает панель снизу,
 * где лежат настоящий переключатель и все настройки функции (content).
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun SettingSheetItem(
    theme: AppTheme,
    title: String,
    desc: String,
    icon: ImageVector,
    checked: Boolean?,
    onOpen: (() -> Unit)? = null,
    content: @Composable () -> Unit
) {
    var open by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    val accent = ThemeManager.parseColor(theme.accentColor)
    val text1 = ThemeManager.parseColor(theme.textPrimaryColor)
    val text2 = ThemeManager.parseColor(theme.textSecondaryColor)
    val openIt: () -> Unit = { if (onOpen != null) onOpen() else open = true }
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = openIt)
            .heightIn(min = 60.dp)
            .padding(start = 16.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        SettingIconTile(icon)
        androidx.compose.foundation.layout.Spacer(Modifier.size(16.dp))
        androidx.compose.foundation.layout.Column(Modifier.weight(1f)) {
            Text(title, fontSize = 16.sp, color = text1, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            if (desc.isNotBlank()) Text(desc, fontSize = 13.sp, lineHeight = 17.sp, color = text2, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        }
        if (checked != null) {
            androidx.compose.material3.Switch(
                checked = checked,
                onCheckedChange = { openIt() },
                modifier = Modifier.graphicsLayer { scaleX = 0.82f; scaleY = 0.82f },
                colors = tinySwitchColors(theme)
            )
        } else {
            Icon(androidx.compose.material.icons.Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = text2.copy(alpha = 0.6f), modifier = Modifier.padding(end = 6.dp).size(22.dp))
        }
    }
    if (open) {
        androidx.compose.material3.ModalBottomSheet(
            onDismissRequest = { open = false },
            sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true),
            // фон панели как у страницы, чтобы карточка функции на нём читалась
            containerColor = ThemeManager.parseColorOpaque(theme.originalBackgroundColor.ifBlank { theme.backgroundColor })
        ) {
            androidx.compose.foundation.layout.Column(
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(start = 16.dp, end = 16.dp, bottom = 24.dp)
                    .navigationBarsPadding()
            ) {
                // в панели всё настоящее: переключатель, кнопки настройки, подсказки
                androidx.compose.runtime.CompositionLocalProvider(LocalSettingGroup provides false, LocalInSettingSheet provides true) { content() }
            }
        }
    }
}

/** Переключатель в духе списков настроек: белый кружок, дорожка в цвет акцента, у выключенного серая. */
@Composable
fun tinySwitchColors(theme: AppTheme) = androidx.compose.material3.SwitchDefaults.colors(
    checkedThumbColor = Color.White,
    checkedTrackColor = ThemeManager.parseColor(theme.accentColor),
    uncheckedBorderColor = Color.Transparent,
    uncheckedThumbColor = Color.White,
    uncheckedTrackColor = ThemeManager.parseColor(theme.textSecondaryColor).copy(alpha = 0.35f)
)

