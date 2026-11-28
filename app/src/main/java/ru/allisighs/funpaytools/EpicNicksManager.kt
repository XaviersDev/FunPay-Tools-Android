package ru.allisighs.funpaytools

import android.util.Base64
import androidx.compose.runtime.mutableStateMapOf
import com.google.gson.Gson
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject


data class EpicNickConfig(
    val c1: String,
    val c2: String,
    val c3: String? = null,
    val ang: Float = 180f,
    val scl: Float = 100f,
    val spd: Float = 3f,
    val an: List<String> = emptyList(),
    val ov: String = "none",
    val pc: String? = null,
    /** шрифт ника: pixel, round, hand, gothic, wide или пусто */
    val ft: String = ""
) {
    companion object {
        private val HEX = Regex("^#[0-9a-fA-F]{6}$")
        val OVERLAYS = setOf("none", "fire", "snow", "sparks", "matrix", "lightning", "smoke", "stars", "orbs")
        val ANIMS = setOf("glow", "wave", "pulse", "glitch")
        val FONTS = setOf("pixel", "round", "hand", "gothic", "wide")

        /** Разбор и проверка стиля, как clean() в расширении: всё лишнее и битое отбрасывается. */
        fun parse(json: String): EpicNickConfig? = try {
            val o = JSONObject(json)
            val c1 = o.optString("c1"); val c2 = o.optString("c2")
            if (!HEX.matches(c1) || !HEX.matches(c2)) null else {
                fun num(k: String, d: Float, lo: Float, hi: Float): Float {
                    val v = o.opt(k)?.toString()?.toFloatOrNull() ?: return d
                    return if (v.isFinite()) v.coerceIn(lo, hi) else d
                }
                val anRaw = o.opt("an")
                val an = when (anRaw) {
                    is org.json.JSONArray -> (0 until anRaw.length()).map { anRaw.optString(it) }
                    is String -> listOf(anRaw)
                    else -> emptyList()
                }.filter { it in ANIMS }
                val c3 = o.optString("c3").takeIf { HEX.matches(it) }
                val pc = o.optString("pc").takeIf { HEX.matches(it) }
                val ov = o.optString("ov", "none").takeIf { it in OVERLAYS } ?: "none"
                val ft = o.optString("ft").takeIf { it in FONTS } ?: ""
                EpicNickConfig(c1, c2, c3, num("ang", 180f, 0f, 360f), num("scl", 100f, 10f, 1000f), num("spd", 3f, 0.5f, 20f), an, ov, pc, ft)
            }
        } catch (_: Exception) { null }
    }
}

object EpicNicksManager {
    val nicksMap = mutableStateMapOf<String, EpicNickConfig>()
    private var isLoaded = false

    /** Разбор ключа FPT-STYLE-... (тот же формат, что в генераторе на funpay.tools/donate). */
    fun decodeKey(key: String): EpicNickConfig? {
        val k = key.trim()
        if (!k.startsWith("FPT-STYLE-")) return null
        return try {
            val decoded = String(Base64.decode(k.removePrefix("FPT-STYLE-"), Base64.DEFAULT))
            EpicNickConfig.parse(decoded)
        } catch (e: Exception) { null }
    }

    /** Свой только что купленный или изменённый стиль виден сразу, не дожидаясь обновления списка. */
    fun setLocal(nick: String, key: String) {
        val cfg = decodeKey(key) ?: return
        android.os.Handler(android.os.Looper.getMainLooper()).post { nicksMap[nick] = cfg }
    }

    fun reload() {
        isLoaded = false
        init()
    }

    fun init() {
        if (isLoaded) return
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val client = OkHttpClient()
                
                var request = Request.Builder().url("https://funpay.tools/api/donaters/").build()
                var response = client.newCall(request).execute()

                if (!response.isSuccessful) {
                    request = Request.Builder().url("https://raw.githubusercontent.com/XaviersDev/FunPayTools-Site/main/donaters.json").build()
                    response = client.newCall(request).execute()
                }

                val jsonStr = response.body?.string() ?: return@launch
                val jsonObj = JSONObject(jsonStr)

                val gson = Gson()
                val newMap = mutableMapOf<String, EpicNickConfig>()

                jsonObj.keys().forEach { nick ->
                    val key = jsonObj.getString(nick)
                    if (key.startsWith("FPT-STYLE-")) {
                        try {
                            val base64Str = key.removePrefix("FPT-STYLE-")
                            val decoded = String(Base64.decode(base64Str, Base64.DEFAULT))
                            EpicNickConfig.parse(decoded)?.let { newMap[nick] = it }
                        } catch (e: Exception) {
                            e.printStackTrace()
                        }
                    }
                }

                
                nicksMap.clear()
                nicksMap.putAll(newMap)
                isLoaded = true
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }
}