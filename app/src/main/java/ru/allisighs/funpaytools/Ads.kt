package ru.allisighs.funpaytools

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import kotlin.random.Random
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.ValueEventListener
import com.google.firebase.database.FirebaseDatabase
import java.util.UUID

/**
 * Своя реклама вместо рекламной сети: объявление берётся из ads/ads.json в репозитории сайта
 * (через jsDelivr, запасной путь raw.githubusercontent). В объявлении картинка, заголовок, текст,
 * необязательная ссылка и длительность. Награда только если досмотреть до конца: таймер идёт,
 * пока экран рекламы открыт и приложение на переднем плане. Закрыл раньше: награды нет.
 * Если файл недоступен, показывается встроенная реклама FunPay Tools на 1:30.
 */
object Ads {
    private const val BASE = "https://cdn.jsdelivr.net/gh/XaviersDev/FunPayTools-Site@main/"
    private val URLS = listOf(
        BASE + "ads/ads.json",
        "https://raw.githubusercontent.com/XaviersDev/FunPayTools-Site/main/ads/ads.json"
    )
    private const val REFRESH_MS = 30 * 60_000L

    data class Ad(
        val id: String,
        val title: String,
        val text: String,
        val image: String?,
        val duration: Int,
        val button: String?,
        val url: String?,
        val weight: Int
    )

    val DEFAULT = Ad(
        id = "fpt-default",
        title = "FunPay Tools PRO",
        text = "Автоответы с ИИ, автовыдача 24/7, автоподнятие, демпинг цен и цветной ник, который видят все пользователи FunPay Tools.\n\nPRO работает сразу в приложении, расширении и на компьютере.",
        image = BASE + "assets/hero-android.png",
        duration = 90,
        button = "Подробнее",
        url = "https://funpay.tools/",
        weight = 1
    )

    /** Объявление, которое сейчас на экране, и кому сообщить результат. */
    class Showing(val ad: Ad, val onDone: (Boolean) -> Unit)
    val showing = mutableStateOf<Showing?>(null)

    @Volatile private var ads: List<Ad> = emptyList()
    @Volatile private var lastFetch = 0L
    private val cacheFile: File get() = File(PlatformBridge.filesDir, "ads_cache.json")

    fun init(context: Context) {
        try { if (cacheFile.exists()) ads = parse(cacheFile.readText()) } catch (_: Exception) {}
        refresh()
    }

    private fun refresh() {
        if (System.currentTimeMillis() - lastFetch < REFRESH_MS && ads.isNotEmpty()) return
        lastFetch = System.currentTimeMillis()
        appScope.launch(Dispatchers.IO) {
            for (u in URLS) {
                try {
                    val resp = ApiFactory.shared.newCall(Request.Builder().url(u).build()).execute()
                    resp.use { r ->
                        if (!r.isSuccessful) return@use
                        val body = r.body?.string() ?: return@use
                        val list = parse(body)
                        ads = list
                        try { cacheFile.writeText(body) } catch (_: Exception) {}
                        return@launch
                    }
                } catch (_: Exception) {}
            }
        }
    }

    /** Разбор ads.json. Пустой или битый список: значит, показываем встроенную рекламу. */
    fun parse(body: String): List<Ad> {
        val root = JSONObject(body)
        val arr = root.optJSONArray("ads") ?: return emptyList()
        val today = java.time.LocalDate.now()
        val out = ArrayList<Ad>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (!o.optBoolean("on", true)) continue
            // необязательные даты показа: "from" и "until" в формате 2026-12-31
            val from = o.optString("from").takeIf { it.isNotBlank() }?.let { runCatching { java.time.LocalDate.parse(it) }.getOrNull() }
            val until = o.optString("until").takeIf { it.isNotBlank() }?.let { runCatching { java.time.LocalDate.parse(it) }.getOrNull() }
            if (from != null && today.isBefore(from)) continue
            if (until != null && today.isAfter(until)) continue
            val title = o.optString("title").trim()
            val text = o.optString("text").trim()
            if (title.isEmpty() && text.isEmpty()) continue
            val img = o.optString("image").trim().takeIf { it.isNotEmpty() }?.let { if (it.startsWith("http")) it else BASE + it.removePrefix("/") }
            val url = o.optString("url").trim().takeIf { it.startsWith("http") }
            out.add(Ad(
                id = o.optString("id").ifBlank { "ad$i" },
                title = title,
                text = text,
                image = img,
                duration = o.optInt("duration", 30).coerceIn(5, 600),
                button = o.optString("button").trim().takeIf { it.isNotEmpty() && url != null },
                url = url,
                weight = o.optInt("weight", 1).coerceIn(0, 100)
            ))
        }
        return out
    }

    private fun pick(): Ad {
        val list = ads.filter { it.weight > 0 }
        if (list.isEmpty()) return DEFAULT
        var r = Random.nextInt(list.sumOf { it.weight })
        for (a in list) { r -= a.weight; if (r < 0) return a }
        return list.last()
    }

    /** onComplete(true): досмотрели до конца, можно давать награду. false: закрыли раньше. */
    fun showRewardedAd(activity: Activity, onComplete: (Boolean) -> Unit) {
        refresh()
        val ad = pick()
        PlatformBridge.runOnMain {
            showing.value = Showing(ad) { ok ->
                showing.value = null
                onComplete(ok)
            }
        }
    }
}

/** Экран рекламы поверх приложения. Ставится один раз в корень интерфейса. */
@Composable
fun AdHost(theme: AppTheme) {
    val cur = Ads.showing.value ?: return
    AdScreen(cur.ad, theme) { ok -> cur.onDone(ok) }
}

@Composable
fun AdScreen(ad: Ads.Ad, theme: AppTheme, onDone: (Boolean) -> Unit) {
    val ctx = LocalContext.current
    val accent = ThemeManager.parseColor(theme.accentColor)
    val text1 = ThemeManager.parseColor(theme.textPrimaryColor)
    val text2 = ThemeManager.parseColor(theme.textSecondaryColor)
    val bg = ThemeManager.parseColorOpaque(theme.originalBackgroundColor.ifBlank { theme.backgroundColor })
    var left by remember(ad.id) { mutableIntStateOf(ad.duration) }
    var askClose by remember { mutableStateOf(false) }
    // таймер идёт только пока приложение на экране: свернул и ждёшь, награда не набегает
    @Suppress("DEPRECATION")
    val lifecycle = androidx.compose.ui.platform.LocalLifecycleOwner.current.lifecycle
    var resumed by remember { mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) }
    DisposableEffect(lifecycle) {
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME) resumed = true
            if (e == Lifecycle.Event.ON_PAUSE) resumed = false
        }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs) }
    }
    LaunchedEffect(ad.id, resumed) {
        while (resumed && left > 0) { delay(1000); left-- }
    }
    val done = left <= 0

    if (askClose) {
        AlertDialog(
            onDismissRequest = { askClose = false },
            containerColor = ThemeManager.dialogSurface(theme),
            title = { Text("Закрыть рекламу?", color = text1) },
            text = { Text("До награды осталось ${fmtTime(left)}. Если закрыть сейчас, награды не будет.", color = text2) },
            confirmButton = { TextButton(onClick = { askClose = false; onDone(false) }) { Text("Закрыть", color = text2) } },
            dismissButton = { TextButton(onClick = { askClose = false }) { Text("Досмотреть", color = accent) } }
        )
    }

    Dialog(
        onDismissRequest = { if (done) onDone(true) else askClose = true },
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false)
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .background(bg)
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Реклама", color = text2.copy(alpha = 0.7f), fontSize = 12.sp, modifier = Modifier.weight(1f))
                Text(
                    if (done) "Готово" else fmtTime(left),
                    color = if (done) accent else text1,
                    fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(text2.copy(alpha = 0.10f))
                        .padding(horizontal = 12.dp, vertical = 5.dp)
                )
                Spacer(Modifier.width(6.dp))
                Box(
                    Modifier.size(36.dp).clip(CircleShape).clickable { if (done) onDone(true) else askClose = true },
                    contentAlignment = Alignment.Center
                ) { Icon(Icons.Default.Close, "Закрыть", tint = text2) }
            }
            Spacer(Modifier.height(8.dp))
            LinearProgressIndicator(
                progress = { 1f - left.toFloat() / ad.duration.coerceAtLeast(1) },
                modifier = Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)),
                color = accent,
                trackColor = text2.copy(alpha = 0.12f)
            )

            Column(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                if (ad.image != null) {
                    AsyncImage(
                        model = ad.image, contentDescription = null, contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxWidth().heightIn(max = 300.dp).clip(RoundedCornerShape(18.dp))
                    )
                    Spacer(Modifier.height(18.dp))
                }
                if (ad.title.isNotEmpty()) {
                    Text(ad.title, color = text1, fontSize = 22.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(10.dp))
                }
                if (ad.text.isNotEmpty()) {
                    Text(ad.text, color = text2, fontSize = 15.sp, lineHeight = 21.sp, textAlign = TextAlign.Center)
                }
                if (ad.url != null && ad.button != null) {
                    Spacer(Modifier.height(18.dp))
                    OutlinedButton(onClick = {
                        try { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(ad.url))) } catch (_: Exception) {}
                    }) { Text(ad.button, color = accent) }
                }
            }

            Button(
                onClick = { onDone(true) },
                enabled = done,
                modifier = Modifier.fillMaxWidth().height(48.dp),
                shape = RoundedCornerShape(theme.borderRadius.dp),
                colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color.White)
            ) {
                Text(if (done) "Получить награду" else "Награда через ${fmtTime(left)}", fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

private fun fmtTime(sec: Int): String = "%d:%02d".format(sec.coerceAtLeast(0) / 60, sec.coerceAtLeast(0) % 60)


object Stats {
    private val db = FirebaseDatabase.getInstance()
    private val statsRef = db.getReference("stats")
    private var deviceId: String = ""
    private var presenceListener: ValueEventListener? = null

    fun init(context: Context) {
        val prefs = context.getSharedPreferences("stats", Context.MODE_PRIVATE)
        deviceId = prefs.getString("id", null) ?: run {
            val id = UUID.randomUUID().toString()
            prefs.edit().putString("id", id).apply()
            id
        }
    }
}
