
package ru.allisighs.funpaytools

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.roundToInt


/**
 * Читателям этого кода, хочу сказать, почему я это сделал.
 *   25 мая злой человек полностью испортил сервер Firebase, через который парсился онлайн
 *   Там было несколько гигабайтов, из-за чего онлайн грузился с более 127к людьми и нагружало трафик людям
 * Я решил сделать фейковый, но плюс минус реалистичный счётчик онлайна, чтобы люди не чувствовали себя пусто.
 */


object FakeOnlineCounter {

    // Число меняется раз в 78 секунд (1.3 минуты) и плавно: соседние значения отличаются
    // в среднем на ~30, максимум на ~1%. Значение зависит только от времени, поэтому
    // одинаково на всех устройствах и не прыгает при перезапуске приложения.
    private const val STEP_SEC = 78L
    private const val MSK_OFFSET_SEC = 3 * 3600L // Москва, без перехода на летнее время

    // Суточная кривая: час по Москве и уровень онлайна, между точками плавный переход
    private val DAY = arrayOf(
        0.0 to 9000.0, 1.5 to 7000.0, 3.5 to 2600.0, 5.0 to 1000.0, 6.0 to 750.0,
        7.5 to 1300.0, 9.0 to 3000.0, 11.0 to 6800.0, 12.5 to 11300.0, 15.0 to 12500.0,
        18.0 to 13300.0, 20.5 to 14600.0, 22.5 to 12500.0, 24.0 to 9000.0,
    )

    private fun dayLevel(hour: Double): Double {
        for (k in 1 until DAY.size) {
            val (h0, v0) = DAY[k - 1]
            val (h1, v1) = DAY[k]
            if (hour <= h1) {
                val u = (1 - cos((hour - h0) / (h1 - h0) * PI)) / 2
                return v0 + (v1 - v0) * u
            }
        }
        return DAY.last().second
    }

    // детерминированное число 0..1 для целого n (splitmix64)
    private fun rnd(n: Long): Double {
        var z = n * -7046029254386353131L
        z = (z xor (z ushr 30)) * -4658895280553007687L
        z = (z xor (z ushr 27)) * -7723592293110705685L
        z = z xor (z ushr 31)
        return (z ushr 11).toDouble() / (1L shl 53).toDouble()
    }

    // плавный шум -1..1, меняется за время порядка periodSec
    private fun smoothNoise(t: Double, periodSec: Double, salt: Long): Double {
        val x = t / periodSec
        val i = floor(x).toLong()
        val f = x - i
        val u = f * f * (3 - 2 * f)
        val a = rnd(i * 31 + salt) * 2 - 1
        val b = rnd((i + 1) * 31 + salt) * 2 - 1
        return a + (b - a) * u
    }

    private fun valueAt(unixSec: Long): Int {
        val t = (unixSec / STEP_SEC) * STEP_SEC
        val hour = ((t + MSK_OFFSET_SEC) % 86400L) / 3600.0
        val noise = 0.04 * smoothNoise(t.toDouble(), 86400.0 * 1.3, 1) +  // день на день не похож
            0.025 * smoothNoise(t.toDouble(), 7200.0, 2) +                // волны по паре часов
            0.012 * smoothNoise(t.toDouble(), 1500.0, 3) +                // мелкие колебания
            0.002 * (rnd(t / STEP_SEC * 7 + 5) * 2 - 1)                   // чуть-чуть на каждом шаге
        return (dayLevel(hour) * (1 + noise)).roundToInt()
    }

    private val _online = MutableStateFlow(0)
    val online: StateFlow<Int> = _online.asStateFlow()

    // можно вызывать хоть каждую секунду: число сменится только с новым 78-секундным шагом
    fun tick(): Int {
        val value = valueAt(System.currentTimeMillis() / 1000L)
        _online.value = value
        return value
    }
    fun getNow(): Int = tick()
}
