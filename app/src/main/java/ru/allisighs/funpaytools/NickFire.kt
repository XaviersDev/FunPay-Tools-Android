package ru.allisighs.funpaytools

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.Typeface
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Горящий ник, как в расширении (firegen): пламя считается от настоящей формы букв.
 * Один раз на ник рисуются 24 кадра (языки растут от верхних краёв букв, края рваные,
 * верх букв прогорает), дальше кадры только сменяют друг друга. В кадре никаких расчётов.
 * Считается в фоне, по одному нику за раз, готовые кадры хранятся в памяти.
 */
object NickFire {
    const val FRAMES = 24

    class Sprite(
        val frames: List<Bitmap>,
        /** размеры кадра и смещение начала текста в кадре, в dp */
        val frameW: Float, val frameH: Float,
        val offX: Float, val offTop: Float
    )

    private val cache = object : LruCache<String, Sprite>(6) {}
    @OptIn(ExperimentalCoroutinesApi::class)
    private val worker = Dispatchers.Default.limitedParallelism(1)

    fun cached(key: String): Sprite? = cache.get(key)

    suspend fun get(key: String, make: () -> Sprite?): Sprite? {
        cache.get(key)?.let { return it }
        return withContext(worker) {
            cache.get(key) ?: try { make()?.also { cache.put(key, it) } } catch (_: Throwable) { null }
        }
    }

    // ── шум, как в расширении ──
    private val PERM = IntArray(512).also { perm ->
        val p = IntArray(256) { it }
        var s = 1337L
        for (i in 255 downTo 1) {
            s = (s * 16807L) % 2147483647L
            val j = (s % (i + 1)).toInt()
            val t = p[i]; p[i] = p[j]; p[j] = t
        }
        for (i in 0 until 512) perm[i] = p[i and 255]
    }
    private val VAL = FloatArray(256) { PERM[it] / 255f }

    private fun noiseP(x: Float, y: Float, p: Int): Float {
        val xi = floor(x).toInt(); val yi = floor(y).toInt()
        val xf = x - xi; val yf = y - yi
        val u = xf * xf * (3 - 2 * xf); val v = yf * yf * (3 - 2 * yf)
        val y0 = ((yi % p) + p) % p; val y1 = (y0 + 1) % p
        val a = VAL[PERM[(xi and 255) + PERM[y0]]]; val b = VAL[PERM[((xi + 1) and 255) + PERM[y0]]]
        val c = VAL[PERM[(xi and 255) + PERM[y1]]]; val d = VAL[PERM[((xi + 1) and 255) + PERM[y1]]]
        return a + (b - a) * u + (c - a) * v + (a - b - c + d) * u * v
    }
    private fun fbmP(x: Float, y: Float, p: Int) =
        noiseP(x, y, p) * 0.62f + noiseP(x * 2 + 17, y * 2, p * 2) * 0.27f + noiseP(x * 4 + 3, y * 4, p * 4) * 0.11f

    private fun sstep(e0: Float, e1: Float, x: Float): Float {
        val t = ((x - e0) / (e1 - e0)).coerceIn(0f, 1f); return t * t * (3 - 2 * t)
    }
    private fun rgbOf(c: Int) = floatArrayOf(((c shr 16) and 255).toFloat(), ((c shr 8) and 255).toFloat(), (c and 255).toFloat())
    private fun mixc(a: FloatArray, b: FloatArray, k: Float) = floatArrayOf(a[0] + (b[0] - a[0]) * k, a[1] + (b[1] - a[1]) * k, a[2] + (b[2] - a[2]) * k)

    private class Pal(val core: FloatArray, val mid: FloatArray, val edge: FloatArray, val rim: FloatArray)
    private fun palette(pc: Int?): Pal {
        if (pc == null) return Pal(rgbOf(0xffe86a), rgbOf(0xffa114), rgbOf(0xff4d00), rgbOf(0xd42a00))
        val c = rgbOf(pc); val w = floatArrayOf(255f, 255f, 255f); val k = floatArrayOf(0f, 0f, 0f)
        return Pal(mixc(c, w, 0.7f), mixc(c, w, 0.3f), c, mixc(c, k, 0.25f))
    }

    /**
     * text: ник; fontPx: размер шрифта в dp; colors: цвета ключа (ARGB); ang: угол градиента как в CSS;
     * pc: цвет частиц ключа (цвет пламени) или null; scale: во сколько раз считать подробнее dp (1..2).
     */
    fun render(text: String, typeface: Typeface, fontPx: Float, letterSpacingEm: Float, colors: IntArray, ang: Float, pc: Int?, scale: Int): Sprite? {
        val t0 = text.trim(); if (t0.isEmpty()) return null
        val S = scale.coerceIn(1, 2)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.typeface = typeface; textSize = fontPx * S; letterSpacing = letterSpacingEm
        }
        val bounds = Rect(); paint.getTextBounds(t0, 0, t0.length, bounds)
        val asc = ceil(-bounds.top.toFloat()).toInt().coerceAtLeast(1)
        val desc = ceil(bounds.bottom.toFloat()).toInt().coerceAtLeast(0)
        val flameCss = max(18f, fontPx * 1.15f)
        val padTop = (flameCss * 1.35f * S).roundToInt()
        val padX = (max(6f, fontPx * 0.35f) * S).roundToInt()
        val padBot = (fontPx * 0.25f * S).roundToInt()
        val tw = ceil(paint.measureText(t0)).toInt()
        fun up(v: Int) = ((v + S - 1) / S) * S
        val W = up(tw + padX * 2); val H = up(padTop + asc + desc + padBot)
        if (W <= 0 || H <= 0 || W.toLong() * H > 900_000L) return null
        val baseY = padTop + asc

        // буквы цветами ключа
        val letBmp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        run {
            val rad = ((ang - 90f) * PI / 180f).toFloat()
            val cx = W / 2f; val cy = baseY - asc / 2f; val len = tw / 2f
            val pos = FloatArray(colors.size) { i -> if (colors.size == 1) 0f else i / (colors.size - 1f) }
            paint.shader = LinearGradient(cx - cos(rad) * len, cy - sin(rad) * len, cx + cos(rad) * len, cy + sin(rad) * len, colors, pos, Shader.TileMode.CLAMP)
            Canvas(letBmp).drawText(t0, padX.toFloat(), baseY.toFloat(), paint)
            paint.shader = null
        }
        val letters = IntArray(W * H); letBmp.getPixels(letters, 0, W, 0, 0, W, H); letBmp.recycle()
        val N = W * H
        val mask = FloatArray(N) { ((letters[it] ushr 24) and 255) / 255f }

        val colTop = FloatArray(W) { 1e9f }; val depth = FloatArray(N)
        for (x in 0 until W) {
            for (y in 0 until H) if (mask[y * W + x] > 0.5f) { colTop[x] = y.toFloat(); break }
            var k = 1e9f
            for (y in 0 until H) { val i = y * W + x; k = if (mask[i] > 0.5f) (if (k >= 1e9f) 0f else k + 1) else 1e9f; depth[i] = k }
        }
        val topS = FloatArray(W); val gapK = FloatArray(W)
        val R = (fontPx * S * 0.2f).roundToInt()
        for (x in 0 until W) {
            var m = 1e9f; var mk = 0
            for (k in -R..R) { val xx = x + k; if (xx < 0 || xx >= W) continue; val v = colTop[xx] + abs(k) * 1.2f; if (v < m) { m = v; mk = abs(k) } }
            topS[x] = m; gapK[x] = mk / (fontPx * S * 0.3f)
        }

        val pal = palette(pc)
        val flameH = flameCss * S
        val fx = 1f / (max(7.5f, fontPx * 0.44f) * S)
        val P = 4; val K = 2.6f
        val TAU = (PI * 2).toFloat()
        val sd = 0f
        val topCol = arrayOfNulls<FloatArray>(W)
        for (x in 0 until W) {
            var xx = x; var best = Int.MAX_VALUE
            for (k in -R..R) { val q = x + k; if (q in 0 until W && colTop[q] < 1e9f && abs(k) < best) { best = abs(k); xx = q } }
            var col: FloatArray? = null
            if (colTop[xx] < 1e9f) {
                var yy = colTop[xx].toInt()
                val lim = min(H, (colTop[xx] + fontPx * S).toInt())
                while (yy < lim) { val c = letters[yy * W + xx]; if (((c ushr 24) and 255) > 200) { col = rgbOf(c); break }; yy++ }
            }
            topCol[x] = col ?: (if (x > 0) topCol[x - 1] else null) ?: pal.mid.copyOf()
        }
        fun hashc(c: Float): Float { val v = sin(c * 91.7 + sd * 13) * 43758.5; return (v - floor(v)).toFloat() }

        // поле пламени в точке: сила f, высота над буквой d и столбец для цвета основания
        val fF = FloatArray(1); val fD = FloatArray(1); val fX = IntArray(1)
        fun field(x: Int, y: Int, t: Float): Boolean {
            if (topS[x] >= 1e9f) return false
            if (y > colTop[x] + 1 && colTop[x] < 1e9f && mask[y * W + x] < 0.5f) return false
            val above0 = topS[x] - y
            val v = y / flameH * K + t * P
            val sway = (fbmP(x * fx * 0.55f + 31, v * 0.5f, P / 2) - 0.5f) * flameH * 0.5f * min(1f, max(0f, above0) / flameH * 1.3f)
            val xx = min(W - 1.001f, max(0f, x + sway))
            val x0 = floor(xx).toInt(); val x1 = min(W - 1, x0 + 1); val fr2 = xx - x0; val xs = if (fr2 < 0.5f) x0 else x1
            val tA = topS[x0]; val tB = topS[x1]
            if (tA >= 1e9f && tB >= 1e9f) return false
            val topV = if (tA >= 1e9f) tB else if (tB >= 1e9f) tA else tA + (tB - tA) * fr2
            val gapV = gapK[x0] + (gapK[x1] - gapK[x0]) * fr2
            val d = topV - y
            if (d < -1.5f || d > flameH * 1.6f) return false
            val u = xx * fx + 0.18f * sin(TAU * (t + hashc(floor(xx * fx) * 1.3f)))
            val cell = floor(u); val local = u - cell - 0.5f
            val h1 = hashc(cell); val h2 = hashc(cell + 77.1f)
            val hcol = 0.55f + 0.45f * h1 + 0.2f * sin(TAU * (t + h2)) + 0.1f * sin(TAU * (2 * t + h1))
            val rel = max(0f, d) / (flameH * max(0.2f, hcol))
            var f = 1 - rel - gapV * 2
            f -= abs(local) * 2 * min(1f, rel * 1.15f).pow(0.9f) * 0.9f
            f -= (fbmP(x * fx * 2.2f + 7, v, P) - 0.5f) * 0.6f * min(1f, 0.35f + rel)
            fF[0] = f; fD[0] = d; fX[0] = xs
            return true
        }

        // угольки
        class Ember(val x: Int, val y0: Float, val ph: Float, val sp: Int, val w: Float, val r: Float)
        val embers = ArrayList<Ember>()
        run {
            var minTop = 1e9f; for (x in 0 until W) if (colTop[x] < minTop) minTop = colTop[x]
            val cols = (0 until W).filter { colTop[it] < minTop + fontPx * S * 0.3f }
            val count = max(4, (tw / (fontPx * S * 0.9f)).roundToInt())
            if (cols.isNotEmpty()) for (e in 0 until count) {
                val x = cols[(hashc(e * 5.3f + 1) * cols.size).toInt().coerceIn(0, cols.size - 1)]
                embers.add(Ember(x, colTop[x] - flameH * 0.2f, hashc(e * 2.7f + 9), 1 + (hashc(e + 4.4f) * 2).toInt(), S * (1 + hashc(e + 8f) * 3), S * (0.7f + hashc(e + 3f) * 0.8f)))
            }
        }

        val out = ArrayList<Bitmap>(FRAMES)
        val px = IntArray(N); val alpha = FloatArray(N)
        val emberPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.rgb(pal.core[0].roundToInt(), pal.core[1].roundToInt(), pal.core[2].roundToInt())
        }
        for (fr in 0 until FRAMES) {
            val t = fr.toFloat() / FRAMES
            for (y in 0 until H) for (x in 0 until W) {
                val i = y * W + x
                var r = 0f; var g = 0f; var b = 0f; var a = 0f
                val m = mask[i]
                if (m > 0f) {
                    val lc = letters[i]
                    val lr = ((lc shr 16) and 255).toFloat(); val lg = ((lc shr 8) and 255).toFloat(); val lb = (lc and 255).toFloat()
                    val burn = sstep(0.45f, 0f, depth[i] / (fontPx * S * 0.3f) + (fbmP(x * fx * 2 + 3, y / flameH * K * 1.6f + t * P * 2, P * 2) - 0.5f) * 0.7f)
                    val fc = mixc(pal.edge, pal.mid, sstep(0.3f, 0.9f, burn))
                    val k = burn * 0.45f
                    r = lr + (fc[0] - lr) * k; g = lg + (fc[1] - lg) * k; b = lb + (fc[2] - lb) * k; a = m
                }
                if (m < 1f && field(x, y, t)) {
                    val f = fF[0]; val d = fD[0]
                    if (d < flameH * 0.3f && f < 0.42f) {
                        // у основания тонкие тёмные краешки не рисуем
                    } else if (f > 0.12f) {
                        var c = when {
                            f > 0.78f -> mixc(pal.mid, pal.core, sstep(0.78f, 0.86f, f))
                            f > 0.48f -> mixc(pal.edge, pal.mid, sstep(0.48f, 0.56f, f))
                            else -> mixc(pal.rim, pal.edge, sstep(0.15f, 0.25f, f))
                        }
                        val bb = sstep(flameH * 0.22f, 0f, d) * 0.85f
                        if (bb > 0f) c = mixc(c, topCol[fX[0]]!!, bb)
                        val fa = sstep(0.12f, 0.16f, f)
                        val ta = fa * (1 - m)
                        val na = min(1f, a + ta)
                        if (a + ta > 0f) { r = (r * a + c[0] * ta) / (a + ta); g = (g * a + c[1] * ta) / (a + ta); b = (b * a + c[2] * ta) / (a + ta) }
                        a = na
                    }
                }
                alpha[i] = max(a, m)
                px[i] = (((a * 255).roundToInt().coerceIn(0, 255)) shl 24) or (r.roundToInt().coerceIn(0, 255) shl 16) or (g.roundToInt().coerceIn(0, 255) shl 8) or b.roundToInt().coerceIn(0, 255)
            }
            // тонкая тёмная обводка по краю пламени: ник читается на любом фоне
            for (y in 1 until H - 1) for (x in 1 until W - 1) {
                val i = y * W + x; if (alpha[i] < 0.5f) continue
                if (y >= min(colTop[x], topS[x]) - 3 * S) continue
                val e = minOf(alpha[i - 1], alpha[i + 1], alpha[i - W], alpha[i + W])
                if (e < 0.5f) {
                    val c = px[i]; val k = 0.28f * (1 - e)
                    val cr = ((c shr 16) and 255).toFloat(); val cg = ((c shr 8) and 255).toFloat(); val cb = (c and 255).toFloat()
                    val nr = cr + (pal.rim[0] * 0.7f - cr) * k; val ng = cg + (pal.rim[1] * 0.7f - cg) * k; val nb = cb + (pal.rim[2] * 0.7f - cb) * k
                    px[i] = (c and 0xff000000.toInt()) or (nr.roundToInt().coerceIn(0, 255) shl 16) or (ng.roundToInt().coerceIn(0, 255) shl 8) or nb.roundToInt().coerceIn(0, 255)
                }
            }
            // в Bitmap цвет хранится с прозрачностью отдельно (unpremultiplied через setPixels)
            val bmp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
            bmp.setPixels(px, 0, W, 0, 0, W, H)
            val cv = Canvas(bmp)
            for (em in embers) {
                val ph = (t * em.sp + em.ph) % 1f
                val ex = em.x + sin(TAU * (ph * 1.3f + em.ph)) * em.w
                val ey = em.y0 - ph * flameH * 1.5f
                val al = sin(PI.toFloat() * ph) * 0.95f
                if (al <= 0.02f) continue
                emberPaint.alpha = (al * 255).roundToInt().coerceIn(0, 255)
                cv.drawCircle(ex, ey, em.r * (1 - ph * 0.5f), emberPaint)
            }
            out.add(bmp)
        }
        return Sprite(out, W.toFloat() / S, H.toFloat() / S, padX.toFloat() / S, (padTop + asc).toFloat() / S)
    }
}
