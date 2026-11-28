package ru.allisighs.funpaytools

import android.graphics.RectF
import android.graphics.Typeface
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.unit.sp
import androidx.core.content.res.ResourcesCompat
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.tan

/*
 * Цветные ники FunPay Tools, как в расширении 2.10.3 (nick_fx.js).
 * Анимации меняют только прозрачность и сдвиг готовых слоёв, частиц на ник немного и они
 * рисуются по формуле от времени (без списков и пересоздания). Огонь считается один раз
 * по форме букв (NickFire) и дальше только сменяет кадры. Без эффектов ник вообще не анимируется.
 */

/** Шрифт из ключа: семейство, множитель размера и межбуквенный интервал в em (как в расширении). */
private class NickFont(val res: Int, val size: Float, val ls: Float)
private fun nickFont(ft: String): NickFont? = when (ft) {
    "pixel" -> NickFont(R.font.nick_pixel, 0.78f, 0f)
    "round" -> NickFont(R.font.nick_round, 1f, 0f)
    "hand" -> NickFont(R.font.nick_hand, 1.25f, 0f)
    "gothic" -> NickFont(R.font.nick_gothic, 1.05f, 0.02f)
    "wide" -> NickFont(R.font.nick_wide, 0.92f, 0f)
    else -> null
}

/** Градиент как CSS linear-gradient(ang) с background-size scl% и сдвигом p (0, 0.5, 1). */
private class NickBrush(val colors: List<Color>, val ang: Float, val scl: Float, val p: Float) : ShaderBrush() {
    override fun createShader(size: Size): Shader {
        val wb = size.width * scl / 100f
        val ox = (size.width - wb) * p
        val a = Math.toRadians(ang.toDouble())
        val dx = sin(a).toFloat(); val dy = -cos(a).toFloat()
        val half = (abs(wb * dx) + abs(size.height * dy)) / 2f
        val c = Offset(ox + wb / 2f, size.height / 2f)
        return LinearGradientShader(
            from = Offset(c.x - dx * half, c.y - dy * half),
            to = Offset(c.x + dx * half, c.y + dy * half),
            colors = colors,
            tileMode = if (scl < 100f) TileMode.Repeated else TileMode.Clamp
        )
    }
    override fun equals(other: Any?) = other is NickBrush && other.colors == colors && other.ang == ang && other.scl == scl && other.p == p
    override fun hashCode() = colors.hashCode() * 31 + ang.hashCode() * 17 + scl.hashCode() * 7 + p.hashCode()
}

private fun jsHash(str: String): Int { var h = 0; for (ch in str) h = h * 31 + ch.code; return abs(h) }
private fun rnd(n: Double): Double { val x = sin(n * 127.1 + 311.7) * 43758.5453; return x - floor(x) }
private fun frac(x: Float) = x - floor(x)
private fun ease(u: Float) = u * u * (3 - 2 * u)

@Composable
fun EpicNicknameText(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = TextStyle.Default,
    maxLines: Int = 1,
    overflow: TextOverflow = TextOverflow.Ellipsis
) {
    val config = EpicNicksManager.nicksMap[text]
    if (config == null) {
        Text(text = text, modifier = modifier, style = style, maxLines = maxLines, overflow = overflow)
        return
    }

    // на светлой теме слишком светлые цвета ника темнеют, иначе ник не видно
    val lightBg = DesignTokens.light
    val c1 = adaptNickColor(parseHexColor(config.c1), lightBg)
    val c2 = adaptNickColor(parseHexColor(config.c2), lightBg)
    val c3 = config.c3?.let { adaptNickColor(parseHexColor(it), lightBg) }
    val colors = listOfNotNull(c1, c2, c3)
    val an = config.an
    val glow = "glow" in an; val pulse = "pulse" in an; val wave = "wave" in an; val glitch = "glitch" in an
    val ov = config.ov
    val fire = ov == "fire"
    val spd = config.spd
    val f = (spd / 3f).coerceIn(0.35f, 3f)
    val scl = if (wave && config.scl <= 100f) 200f else config.scl

    val ctx = LocalContext.current
    val density = LocalDensity.current
    val font = nickFont(config.ft)
    val family = remember(config.ft) { font?.let { FontFamily(Font(it.res)) } }
    val baseSize: TextUnit = if (style.fontSize.isSpecified) style.fontSize else 14.sp
    val tStyle = style.copy(
        fontFamily = family ?: style.fontFamily,
        fontWeight = if (family != null) FontWeight.Normal else FontWeight.ExtraBold,
        fontSize = if (font != null) baseSize * font.size else baseSize,
        letterSpacing = if (font != null && font.ls != 0f) font.ls.em else style.letterSpacing,
        shadow = null
    )

    val animated = an.isNotEmpty() || ov != "none"
    val clock: State<Float> = if (animated) {
        rememberInfiniteTransition(label = "nick").animateFloat(
            0f, 600f, infiniteRepeatable(tween(600_000, easing = LinearEasing)), label = "t"
        )
    } else remember { mutableFloatStateOf(0f) }

    // огонь: кадры по форме букв считаются в фоне
    val fontPxDp = with(density) { tStyle.fontSize.toPx() } / density.density
    val fireKey = if (fire) listOf(text, config.ft, fontPxDp.toInt(), config.c1, config.c2, config.c3, config.ang, config.pc, lightBg).joinToString("|") else null
    var sprite by remember(fireKey) { mutableStateOf(fireKey?.let { NickFire.cached(it) }) }
    if (fireKey != null && sprite == null) {
        LaunchedEffect(fireKey) {
            val tf: Typeface = font?.let { runCatching { ResourcesCompat.getFont(ctx, it.res) }.getOrNull() }
                ?: if (android.os.Build.VERSION.SDK_INT >= 28) Typeface.create(Typeface.DEFAULT, 800, false) else Typeface.DEFAULT_BOLD
            val scale = density.density.coerceIn(1f, 2f).let { kotlin.math.ceil(it).toInt() }
            sprite = NickFire.get(fireKey) {
                NickFire.render(text, tf, fontPxDp, font?.ls ?: 0f, colors.map { it.toArgb() }.toIntArray(), config.ang,
                    config.pc?.let { parseHexColor(it).toArgb() }, scale)
            }
        }
    }
    val lit = sprite != null
    var baseline by remember { mutableFloatStateOf(0f) }

    val seed = remember(text) { jsHash(text) }
    val parts = remember(ov, seed) { overlaySpec(ov, seed) }
    val pc = config.pc?.let { adaptNickColor(parseHexColor(it), lightBg) }
    val behind = ov == "snow" || ov == "matrix" || ov == "smoke" || ov == "stars"

    Box(
        modifier
            .drawBehind { if (behind) drawOverlay(ov, parts, clock.value, f, pc, lightBg) }
            .drawWithContent {
                drawContent()
                if (!behind && ov != "none" && ov != "fire") drawOverlay(ov, parts, clock.value, f, pc, lightBg)
            },
        contentAlignment = Alignment.Center
    ) {
        // свечение: размытая копия цветом c1 под ником
        if (glow || pulse) {
            Text(
                text, maxLines = maxLines, overflow = overflow,
                style = tStyle.copy(color = c1, shadow = Shadow(c1, Offset.Zero, with(density) { 8.dp.toPx() })),
                modifier = Modifier.graphicsLayer {
                    val t = clock.value
                    alpha = if (pulse) {
                        val u = frac(t / spd); 0.95f - 0.85f * ease(if (u < 0.5f) u * 2 else (1 - u) * 2)
                    } else {
                        val u = frac(t / 4f); 0.35f + 0.6f * ease(if (u < 0.5f) u * 2 else (1 - u) * 2)
                    }
                }
            )
        }
        // сам ник (и копии для волны); при глитче он перекашивается, при пульсе тускнеет
        Box(
            Modifier
                .graphicsLayer {
                    if (pulse) { val u = frac(clock.value / spd); alpha = 1f - 0.55f * ease(if (u < 0.5f) u * 2 else (1 - u) * 2) }
                }
                .drawWithContent {
                    val sk = if (glitch) glitchSkew(frac(clock.value / (spd / 2f))) else 0f
                    val sp = sprite
                    if (sp != null) {
                        val fr = (frac(clock.value / (1.2f * f)) * NickFire.FRAMES).toInt().coerceIn(0, NickFire.FRAMES - 1)
                        val bmp = sp.frames[fr]
                        val dpx = density.density
                        val left = -sp.offX * dpx
                        val top = baseline - sp.offTop * dpx
                        drawContext.canvas.nativeCanvas.drawBitmap(bmp, null, RectF(left, top, left + sp.frameW * dpx, top + sp.frameH * dpx), firePaint)
                    }
                    if (sk != 0f) {
                        withTransform({
                            translate(size.width / 2, size.height / 2)
                            transform(Matrix().apply { values[Matrix.SkewX] = tan(Math.toRadians(sk.toDouble())).toFloat() })
                            translate(-size.width / 2, -size.height / 2)
                        }) { this@drawWithContent.drawContent() }
                    } else drawContent()
                }
        ) {
            Text(
                text, maxLines = maxLines, overflow = overflow,
                style = tStyle.copy(brush = NickBrush(colors, config.ang, scl, 0f)),
                onTextLayout = { baseline = it.firstBaseline },
                modifier = if (lit) Modifier.graphicsLayer { alpha = 0f } else Modifier
            )
            if (wave && !lit) {
                // волна: две копии со сдвинутым градиентом по очереди проявляются поверх
                Text(text, maxLines = maxLines, overflow = overflow,
                    style = tStyle.copy(brush = NickBrush(colors, config.ang, scl, 0.5f)),
                    modifier = Modifier.graphicsLayer { val q = pingPong(clock.value, spd); alpha = ease((q * 2).coerceIn(0f, 1f)) })
                Text(text, maxLines = maxLines, overflow = overflow,
                    style = tStyle.copy(brush = NickBrush(colors, config.ang, scl, 1f)),
                    modifier = Modifier.graphicsLayer { val q = pingPong(clock.value, spd); alpha = ease(((q - 0.5f) * 2).coerceIn(0f, 1f)) })
            }
        }
        if (glitch) {
            GlitchCopy(text, tStyle, maxLines, overflow, Color(0xFFFF1F5A), 0.12f, 0.45f, clock, spd, first = true)
            GlitchCopy(text, tStyle, maxLines, overflow, Color(0xFF1FE8FF), 0.58f, 0.92f, clock, spd, first = false)
        }
    }
}

private val firePaint = android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG)

private fun pingPong(t: Float, period: Float): Float { val u = frac(t / period); return if (u < 0.5f) u * 2 else (1 - u) * 2 }

/** skewX как в nfx-skew: резкий рывок в первой четверти цикла, остальное время ровно. */
private fun glitchSkew(u: Float): Float = when {
    u < 0.20f -> -15f * (u / 0.20f)
    u < 0.21f -> -15f + 30f * ((u - 0.20f) / 0.01f)
    u < 0.25f -> 15f * (1 - (u - 0.21f) / 0.04f)
    else -> 0f
}

@Composable
private fun GlitchCopy(text: String, st: TextStyle, maxLines: Int, overflow: TextOverflow, color: Color, from: Float, to: Float, clock: State<Float>, spd: Float, first: Boolean) {
    Text(
        text, maxLines = maxLines, overflow = overflow,
        style = st.copy(color = color),
        modifier = Modifier
            .graphicsLayer {
                val u = frac(clock.value / (spd / 1.5f)) * 100f
                // ступенчатые кадры как nfx-g1 / nfx-g2
                val (a, dx) = if (first) when {
                    u >= 19f && u < 21f -> 0.9f to -3f
                    u >= 21f && u < 24f -> 0.9f to 2f
                    u >= 64f && u < 70f -> 0.8f to 3f
                    else -> 0f to 0f
                } else when {
                    u >= 19f && u < 22f -> 0.9f to 3f
                    u >= 22f && u < 24f -> 0.9f to -2f
                    u >= 66f && u < 70f -> 0.8f to -3f
                    else -> 0f to 0f
                }
                alpha = a
                translationX = dx * density
            }
            .drawWithContent { clipRect(top = size.height * from, bottom = size.height * to) { this@drawWithContent.drawContent() } }
    )
}

// ───────── частицы поверх и под ником ─────────

private class Part(val x: Float, val y: Float, val s: Float, val t: Float, val d: Float, val a: Float, val b: Float, val c: Float, val e: Float, val glyphs: String = "")

private fun overlaySpec(ov: String, seed: Int): List<Part> {
    fun parts(n: Int, fn: (Int, (Int) -> Float) -> Part) = List(n) { i -> fn(i) { k -> rnd((seed + i * 13 + k).toDouble()).toFloat() } }
    return when (ov) {
        "snow" -> parts(12) { _, r -> Part(r(1) * 100, 0f, if (r(2) < 0.35f) 6 + r(6) * 3 else 2 + r(6) * 2, 2.2f + r(3) * 1.8f, -r(4) * 4, (r(5) - 0.5f) * 16, 0f, 0f, 0f) }
        "sparks" -> parts(16) { _, r ->
            val dir = if (r(5) < 0.5f) -1 else 1
            Part(4 + r(1) * 92, 20 + r(6) * 45, if (r(2) < 0.25f) 2.6f else 1.4f + r(2) * 0.8f, 0.8f + r(3) * 0.7f, -r(4) * 1.6f,
                dir * (5 + r(7) * 12), -8 - r(8) * 12, dir * (10 + r(7) * 22), 4 + r(9) * 10)
        }
        "matrix" -> parts(7) { i, r ->
            val g = buildString { for (k in 0 until 7) append((0x30A0 + floor(rnd((seed + i + k * 7).toDouble()) * 96).toInt()).toChar()) }
            Part(3 + i * 14 + r(1) * 5, 0f, 9f, 1.6f + r(3) * 1.4f, -r(4) * 3, 0f, 0f, 0f, 0f, g)
        }
        "lightning" -> parts(3) { i, r -> Part(10 + i * 32 + r(1) * 14, 0f, 0.8f + r(2) * 0.5f, 1.8f + r(3) * 1.4f, -r(4) * 4, (r(5) - 0.5f) * 30, 0f, 0f, 0f) }
        "smoke" -> parts(7) { _, r -> Part(5 + r(1) * 90, 50f, 10 + r(2) * 10, 2.6f + r(3) * 1.8f, -r(4) * 4, (r(5) - 0.5f) * 20, 0f, 0f, 0f) }
        "stars" -> parts(9) { _, r -> Part(r(1) * 100, r(6) * 100, 5 + r(2) * 7, 1.4f + r(3) * 1.6f, -r(4) * 3, 0f, 0f, 0f, 0f) }
        "orbs" -> parts(7) { _, r -> Part(4 + r(1) * 92, 0f, 5 + r(2) * 7, 2 + r(3) * 1.6f, -r(4) * 3.5f, 8 + r(5) * 10, 0f, 0f, 0f) }
        else -> emptyList()
    }
}

private val starPath by lazy {
    Path().apply {
        moveTo(12f, 0f); cubicTo(12.9f, 7.6f, 16.4f, 11.1f, 24f, 12f); cubicTo(16.4f, 12.9f, 12.9f, 16.4f, 12f, 24f)
        cubicTo(11.1f, 16.4f, 7.6f, 12.9f, 0f, 12f); cubicTo(7.6f, 11.1f, 11.1f, 7.6f, 12f, 0f); close()
    }
}
private val boltOuter by lazy { Path().apply { moveTo(17f, 0f); lineTo(8f, 30f); lineTo(16f, 32f); lineTo(5f, 80f); lineTo(25f, 26f); lineTo(16f, 24f); lineTo(24f, 0f); close() } }
private val boltCore by lazy { Path().apply { moveTo(17f, 3f); lineTo(10f, 30f); lineTo(17f, 32f); lineTo(8f, 74f); lineTo(23f, 27f); lineTo(15f, 25f); lineTo(22f, 3f); close() } }
private val glyphPaint by lazy { android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD) } }

private fun mixWhite(c: Color, k: Float) = lerp(c, Color.White, k)

/** Рисует частицы эффекта ov вокруг ника. Всё считается от времени, без хранения состояния. */
private fun DrawScope.drawOverlay(ov: String, parts: List<Part>, time: Float, f: Float, pc: Color?, light: Boolean) {
    if (parts.isEmpty()) return
    val px = density
    // коробка частиц шире ника, как .nfx-ov в расширении
    val (topDp, botDp) = when (ov) { "snow" -> 14f to 6f; "matrix" -> 12f to 12f; "stars" -> 10f to 8f; else -> 16f to 10f }
    val bl = -6 * px; val bt = -topDp * px
    val bw = size.width + 12 * px; val bh = size.height + (topDp + botDp) * px
    fun phase(p: Part): Float = frac((time - p.d * f) / (p.t * f))
    fun fadeMask(y: Float, a: Float, b: Float): Float { val r = (y - bt) / bh; return when { r < a -> (r / a).coerceIn(0f, 1f); r > b -> ((1 - r) / (1 - b)).coerceIn(0f, 1f); else -> 1f } }
    when (ov) {
        "snow" -> {
            val col = adaptNickColor(pc ?: Color.White, light)
            clipRect(bl, bt, bl + bw, bt + bh) {
                for (p in parts) {
                    val u = phase(p)
                    val s = p.s * px
                    val cx = bl + bw * p.x / 100f + s / 2 + p.a * px * u
                    val cy = bt + (-6 + 50 * u) * px + s / 2
                    val al = fadeMask(cy, 0.22f, 0.70f)
                    if (al <= 0.01f) continue
                    rotate(160f * u, Offset(cx, cy)) {
                        val k = s / 24f
                        val st = Stroke(width = 2 * k, cap = StrokeCap.Round)
                        fun ln(x1: Float, y1: Float, x2: Float, y2: Float) = drawLine(col.copy(alpha = al), Offset(cx + (x1 - 12) * k, cy + (y1 - 12) * k), Offset(cx + (x2 - 12) * k, cy + (y2 - 12) * k), st.width, StrokeCap.Round)
                        ln(12f, 2f, 12f, 22f); ln(3.3f, 7f, 20.7f, 17f); ln(3.3f, 17f, 20.7f, 7f)
                    }
                }
            }
        }
        "sparks" -> {
            val c = pc ?: Color(0xFFFFB22E); val c2 = if (pc != null) mixWhite(pc, 0.75f) else Color(0xFFFFF6CF)
            for (p in parts) {
                val u = phase(p)
                val (tx, ty, sc, al) = if (u < 0.45f) {
                    val k = u / 0.45f; val e = 1 - (1 - k) * (1 - k)
                    listOf(p.a * e, p.b * e, 1.2f - 0.2f * e, (u / 0.06f).coerceAtMost(1f))
                } else {
                    val k = (u - 0.45f) / 0.55f; val e = k * k
                    listOf(p.a + (p.c - p.a) * e, p.b + (p.e - p.b) * e, 1f - 0.7f * e, 1f - k)
                }
                if (al <= 0.01f) continue
                val cx = bl + bw * p.x / 100f + tx * px; val cy = bt + bh * p.y / 100f + ty * px
                val r = p.s * px / 2 * sc
                drawCircle(c.copy(alpha = 0.45f * al), r + 2.5f * px, Offset(cx, cy))
                drawCircle(c2.copy(alpha = al), r, Offset(cx, cy))
            }
        }
        "matrix" -> {
            val c = pc ?: Color(0xFF00FF6A)
            val gp = glyphPaint
            gp.textSize = 9 * px
            clipRect(bl, bt, bl + bw, bt + bh) {
                for (p in parts) {
                    val u = phase(p)
                    val x = bl + bw * p.x / 100f
                    val y0 = bt + (-70 + 120 * u) * px
                    p.glyphs.forEachIndexed { k, ch ->
                        val y = y0 + (k + 1) * 9 * px
                        val al = 0.85f * fadeMask(y, 0.25f, 0.75f)
                        if (al > 0.01f) {
                            gp.color = c.copy(alpha = al).toArgb()
                            drawContext.canvas.nativeCanvas.drawText(ch.toString(), x, y, gp)
                        }
                    }
                }
            }
        }
        "lightning" -> {
            val c = pc ?: Color(0xFF9FF6FF); val core = if (pc != null) mixWhite(pc, 0.7f) else Color.White
            // общая вспышка
            val fu = frac(time / (3.1f * f)) * 100f
            val fl = when { fu >= 9f && fu < 11f -> 0.35f; fu >= 11f && fu < 13f -> 0.2f; else -> 0f }
            if (fl > 0f) drawRoundRect(Brush.radialGradient(listOf(c.copy(alpha = fl), Color.Transparent), Offset(size.width / 2, size.height / 2), size.width / 1.6f),
                Offset(bl, bt + 6 * px), Size(bw, bh - 12 * px), androidx.compose.ui.geometry.CornerRadius(8 * px))
            for (p in parts) {
                val u = phase(p) * 100f
                val al = when { u >= 8f && u < 10f -> 1f; u >= 10f && u < 11f -> 0.2f; u >= 11f && u < 13f -> 1f; u >= 53f && u < 54.5f -> 0.9f; u >= 54.5f && u < 56f -> 0.3f; else -> 0f }
                if (al <= 0f) continue
                val w = 12 * p.s * px; val h = 32 * p.s * px
                val x = bl + bw * p.x / 100f; val y = bt - 6 * px
                rotate(p.a, Offset(x + w / 2, y + h / 2)) {
                    translate(x, y) {
                        scale(w / 30f, h / 80f, Offset.Zero) {
                            drawPath(boltOuter, c.copy(alpha = 0.35f * al))
                            drawPath(boltCore, core.copy(alpha = al))
                        }
                    }
                }
            }
        }
        "smoke" -> {
            val c = pc?.copy(alpha = 0.5f) ?: Color(0x73AAAAB9)
            for (p in parts) {
                val u = phase(p)
                val e = 1 - (1 - u) * (1 - u)
                val al = if (u < 0.25f) u / 0.25f else 1 - (u - 0.25f) / 0.75f
                val sc = 0.4f + 1.5f * e
                val cx = bl + bw * p.x / 100f + p.a * px * e
                val cy = bt + bh * 0.5f + (4 - 28 * e) * px
                val r = p.s * px / 2 * sc
                if (al > 0.01f && r > 0f) drawCircle(Brush.radialGradient(listOf(c.copy(alpha = c.alpha * al), Color.Transparent), Offset(cx, cy), r), r, Offset(cx, cy))
            }
        }
        "stars" -> {
            val col = adaptNickColor(pc ?: Color.White, light)
            for (p in parts) {
                val u = phase(p)
                val (sc, rot, al) = when {
                    u < 0.45f -> { val k = ease(u / 0.45f); Triple(0.1f + 0.9f * k, 45f * k, k) }
                    u < 0.60f -> { val k = ease((u - 0.45f) / 0.15f); Triple(1f - 0.2f * k, 45f + 15f * k, 1f - 0.2f * k) }
                    else -> { val k = ease((u - 0.60f) / 0.40f); Triple(0.8f - 0.7f * k, 60f - 60f * k, 0.8f - 0.8f * k) }
                }
                if (al <= 0.01f) continue
                val s = p.s * px
                val cx = bl + bw * p.x / 100f; val cy = bt + bh * p.y / 100f
                rotate(rot, Offset(cx, cy)) {
                    translate(cx - s * sc / 2, cy - s * sc / 2) {
                        scale(s * sc / 24f, s * sc / 24f, Offset.Zero) { drawPath(starPath, col.copy(alpha = al)) }
                    }
                }
            }
        }
        "orbs" -> {
            val c = pc ?: Color(0xFFD896FF); val c2 = if (pc != null) mixWhite(pc, 0.7f) else Color(0xFFFBEAFF)
            for (p in parts) {
                val u = phase(p)
                val (tx, ty, sc) = if (u < 0.5f) { val k = ease(u / 0.5f); Triple(p.a * k, 6 - 18 * k, 0.5f + 0.5f * k) }
                else { val k = ease((u - 0.5f) / 0.5f); Triple(p.a - 2 * p.a * k, -12 - 16 * k, 1f - 0.4f * k) }
                val al = when { u < 0.2f -> 0.95f * u / 0.2f; u < 0.8f -> 0.95f - 0.25f * (u - 0.2f) / 0.6f; else -> 0.7f * (1 - (u - 0.8f) / 0.2f) }
                if (al <= 0.01f) continue
                val s = p.s * px * sc
                val cx = bl + bw * p.x / 100f + tx * px; val cy = bt + bh - s / 2 + ty * px
                drawCircle(Brush.radialGradient(
                    0f to c2.copy(alpha = al), 0.45f to c.copy(alpha = al), 0.72f to Color.Transparent,
                    center = Offset(cx - s * 0.15f, cy - s * 0.15f), radius = s * 0.75f
                ), s / 2, Offset(cx, cy))
            }
        }
    }
}

fun getParticleColor(customHex: String?, defaultColor: Color, alpha: Float): Color {
    val a = alpha.coerceIn(0f, 1f)
    if (!customHex.isNullOrBlank()) {
        return adaptNickColor(parseHexColor(customHex), DesignTokens.light).copy(alpha = a)
    }
    return adaptNickColor(defaultColor, DesignTokens.light).copy(alpha = a)
}

/** Светлый цвет ника на светлом фоне → тёмно-серый; средне-светлый → затемняем. */
fun adaptNickColor(c: Color, lightBackground: Boolean): Color {
    if (!lightBackground) return c
    val l = c.luminance()
    return when {
        l > 0.80f -> Color(0xFF2E3440)
        l > 0.55f -> lerp(c, Color.Black, 0.45f)
        else -> c
    }
}

fun parseHexColor(hexString: String): Color {
    return try {
        Color(android.graphics.Color.parseColor(hexString))
    } catch (e: Exception) {
        Color.White
    }
}