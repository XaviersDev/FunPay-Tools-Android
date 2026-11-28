package ru.allisighs.funpaytools

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import java.io.File
import java.time.OffsetDateTime

/**
 * Истории: свежие посты канала FunPay Tools с его открытой веб-страницы.
 * Кружок у заголовка, по нажатию просмотр на весь экран. Обновляется раз в 30 минут, кэш на диске.
 */
object FptStories {
    private const val URL = "https://t.me/s/fptools"
    const val CHANNEL = "https://t.me/fptools"
    private const val HANDLE = "fptools"

    /** Открыть пост сразу в приложении мессенджера; если его нет, в браузере. */
    fun openPost(ctx: Context, postId: Int) {
        val app = Intent(Intent.ACTION_VIEW, Uri.parse("tg://resolve?domain=$HANDLE&post=$postId")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try { ctx.startActivity(app); return } catch (_: Exception) {}
        try { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("$CHANNEL/$postId")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {}
    }

    data class Post(val id: Int, val date: Long, val image: String?, val text: String)

    val posts = mutableStateOf<List<Post>>(emptyList())
    val avatar = mutableStateOf<String?>(null)
    /** Номер последнего просмотренного поста: всё новее него показывается цветным кольцом. */
    val seenId = mutableIntStateOf(0)

    private var started = false
    private val cacheFile: File get() = File(PlatformBridge.filesDir, "fpt_stories.json")
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("fpt_stories", Context.MODE_PRIVATE)

    fun hasUnseen(): Boolean = posts.value.any { it.id > seenId.intValue }

    fun markSeen(ctx: Context, id: Int) {
        if (id <= seenId.intValue) return
        seenId.intValue = id
        prefs(ctx).edit().putInt("seen", id).apply()
    }

    fun init(ctx: Context) {
        if (started) return
        started = true
        seenId.intValue = prefs(ctx).getInt("seen", 0)
        try { if (cacheFile.exists()) fromJson(cacheFile.readText()) } catch (_: Exception) {}
        appScope.launch(Dispatchers.IO) {
            while (true) {
                try { refresh() } catch (_: Exception) {}
                delay(30 * 60_000L)
            }
        }
    }

    private fun refresh() {
        val resp = ApiFactory.shared.newCall(
            Request.Builder().url(URL).header("User-Agent", "Mozilla/5.0 (Linux; Android 14) FunPayTools").build()
        ).execute()
        if (!resp.isSuccessful) return
        val html = resp.body?.string() ?: return
        val (ava, list) = parse(html)
        if (list.isEmpty()) return
        PlatformBridge.runOnMain {
            posts.value = list
            if (ava != null) avatar.value = ava
        }
        try { cacheFile.writeText(toJson(ava, list)) } catch (_: Exception) {}
    }

    /** Разбор веб-страницы канала: посты за последние 7 дней (не больше 10), а если их нет, три последних. */
    fun parse(html: String): Pair<String?, List<Post>> {
        val doc = Jsoup.parse(html)
        val ava = doc.selectFirst(".tgme_page_photo_image img")?.attr("src")
            ?: doc.selectFirst("meta[property=og:image]")?.attr("content")
        val urlRx = Regex("""url\('([^']+)'\)""")
        val all = doc.select(".tgme_widget_message[data-post]").mapNotNull { m ->
            val id = m.attr("data-post").substringAfterLast('/').toIntOrNull() ?: return@mapNotNull null
            val date = try { OffsetDateTime.parse(m.selectFirst("time[datetime]")?.attr("datetime")).toInstant().toEpochMilli() } catch (_: Exception) { 0L }
            val img = listOf(".tgme_widget_message_photo_wrap", ".tgme_widget_message_video_thumb", ".link_preview_image")
                .firstNotNullOfOrNull { sel -> m.selectFirst(sel)?.attr("style")?.let { urlRx.find(it)?.groupValues?.get(1) } }
                ?.let { if (it.startsWith("//")) "https:$it" else it }
            val t = m.selectFirst(".tgme_widget_message_text")
            val text = t?.let { el ->
                el.select("br").forEach { it.after("\n") }
                el.wholeText().replace(Regex("[ \\t]+\n"), "\n").replace(Regex("\n{3,}"), "\n\n").trim()
            }.orEmpty()
            if (img == null && text.isBlank()) null else Post(id, date, img, text)
        }.sortedBy { it.id }
        val weekAgo = System.currentTimeMillis() - 7 * 86_400_000L
        val fresh = all.filter { it.date >= weekAgo }.takeLast(10)
        return ava to (fresh.ifEmpty { all.takeLast(3) })
    }

    private fun toJson(ava: String?, list: List<Post>): String = JSONObject().apply {
        put("avatar", ava ?: "")
        put("posts", JSONArray().apply {
            list.forEach { p -> put(JSONObject().put("id", p.id).put("date", p.date).put("image", p.image ?: "").put("text", p.text)) }
        })
    }.toString()

    private fun fromJson(s: String) {
        val o = JSONObject(s)
        avatar.value = o.optString("avatar").ifBlank { null }
        val a = o.optJSONArray("posts") ?: return
        posts.value = (0 until a.length()).mapNotNull { i ->
            val p = a.optJSONObject(i) ?: return@mapNotNull null
            Post(p.optInt("id"), p.optLong("date"), p.optString("image").ifBlank { null }, p.optString("text"))
        }
    }
}

/**
 * Один кружок канала у заголовка. Кольцо поделено на столько частей, сколько постов в историях:
 * непросмотренные части цветные, просмотренные серые. Если постов нет, ничего не рисуется.
 */
@Composable
fun ChannelStory(theme: AppTheme, size: Dp = 36.dp, onOpen: () -> Unit) {
    val posts by FptStories.posts
    if (posts.isEmpty()) return
    val accent = ThemeManager.parseColor(theme.accentColor)
    val seen = FptStories.seenId.intValue
    val flags = posts.map { it.id > seen }
    Box(
        Modifier
            .padding(end = 10.dp)
            .size(size)
            .clip(CircleShape)
            .clickable(onClick = onOpen)
            .drawWithCache {
                val stroke = 2.dp.toPx()
                val inset = stroke / 2f
                val arcSize = Size(this.size.width - stroke, this.size.height - stroke)
                val n = flags.size
                // зазор между частями в градусах; при одной части кольцо сплошное
                val gap = if (n > 1) (if (n > 6) 9f else 15f) else 0f
                val sweep = 360f / n - gap
                val fresh = Brush.sweepGradient(listOf(accent, Color(0xFF7C5CFF), Color(0xFF4FD1C5), accent))
                val old = Color(0xFF9AA3AF).copy(alpha = 0.55f)
                onDrawBehind {
                    flags.forEachIndexed { i, unseen ->
                        val start = -90f + i * (360f / n) + gap / 2f
                        val style = Stroke(width = stroke, cap = StrokeCap.Round)
                        if (unseen) drawArc(fresh, start, sweep, false, Offset(inset, inset), arcSize, style = style)
                        else drawArc(old, start, sweep, false, Offset(inset, inset), arcSize, style = style)
                    }
                }
            }
            .padding(4.dp)
            .clip(CircleShape)
            .background(accent.copy(alpha = 0.25f))
    ) {
        AsyncImage(
            model = FptStories.avatar.value,
            contentDescription = "Истории FunPay Tools",
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize()
        )
    }
}

/** Просмотр историй на весь экран: полоски сверху, нажатие слева назад, справа вперёд, удержание ставит на паузу, свайп вниз закрывает. */
@Composable
fun StoryViewer(theme: AppTheme, startIndex: Int = -1, onClose: () -> Unit) {
    val posts = FptStories.posts.value
    if (posts.isEmpty()) { onClose(); return }
    val ctx = LocalContext.current
    val accent = ThemeManager.parseColor(theme.accentColor)
    // начинаем с первого непросмотренного
    var index by remember {
        mutableIntStateOf(if (startIndex >= 0) startIndex else posts.indexOfFirst { it.id > FptStories.seenId.intValue }.let { if (it < 0) 0 else it })
    }
    val progress = remember { Animatable(0f) }
    var paused by remember { mutableStateOf(false) }
    var dragY by remember { mutableFloatStateOf(0f) }
    val post = posts[index]

    val scope = rememberCoroutineScope()
    var shownIndex by remember { mutableIntStateOf(-1) }
    // таймер стоит, пока палец на экране или пока листают текст поста
    val textScroll = remember(index) { ScrollState(0) }
    val hold = paused || textScroll.isScrollInProgress
    LaunchedEffect(index, hold) {
        if (shownIndex != index) {
            shownIndex = index
            progress.snapTo(0f)
            FptStories.markSeen(ctx, post.id)
        }
        if (hold) return@LaunchedEffect
        val total = if (post.image == null) 9000 else 6500
        val left = ((1f - progress.value) * total).toInt().coerceAtLeast(1)
        progress.animateTo(1f, tween(left, easing = LinearEasing))
        if (index < posts.lastIndex) index++ else onClose()
    }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(
            Modifier
                .fillMaxSize()
                .offset { IntOffset(0, dragY.toInt().coerceAtLeast(0)) }
                .graphicsLayer { alpha = 1f - (dragY / 1600f).coerceIn(0f, 0.6f) }
                .background(Color.Black)
                .pointerInput(Unit) {
                    detectVerticalDragGestures(
                        onDragEnd = { if (dragY > 220f) onClose() else dragY = 0f },
                        onDragCancel = { dragY = 0f }
                    ) { _, dy -> dragY = (dragY + dy).coerceAtLeast(0f) }
                }
                .pointerInput(posts.size) {
                    detectTapGestures(
                        onPress = {
                            paused = true
                            tryAwaitRelease()
                            paused = false
                        },
                        onTap = { o ->
                            if (o.x < size.width * 0.33f) { if (index > 0) index-- else scope.launch { progress.snapTo(0f) } }
                            else if (index < posts.lastIndex) index++ else onClose()
                        }
                    )
                }
        ) {
            StoryFrame(posts, index, progress.value, accent, onClose, textScroll)
        }
    }
}

/** Содержимое одной истории (без жестов и окна), отдельно, чтобы его можно было проверить на скриншоте. */
@Composable
internal fun StoryFrame(
    posts: List<FptStories.Post>,
    index: Int,
    progress: Float,
    accent: Color,
    onClose: () -> Unit,
    textScroll: ScrollState = rememberScrollState()
) {
    val ctx = LocalContext.current
    val post = posts[index]
    Box(Modifier.fillMaxSize()) {
        if (post.image != null) {
            // размытая копия на фоне вместо чёрных полей (статичная картинка, без живого размытия)
            AsyncImage(model = post.image, contentDescription = null, contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().graphicsLayer { alpha = 0.35f })
            AsyncImage(model = post.image, contentDescription = null, contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize())
        } else {
            Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(accent, Color(0xFF1B1F3A)))))
        }

        // затемнение сверху и снизу, чтобы читались полоски и текст
        Box(Modifier.fillMaxWidth().height(140.dp).background(Brush.verticalGradient(listOf(Color.Black.copy(0.55f), Color.Transparent))))
        Box(Modifier.fillMaxWidth().fillMaxHeight(0.55f).align(Alignment.BottomCenter)
            .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(0.8f)))))

        Column(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 8.dp, vertical = 8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                posts.forEachIndexed { i, _ ->
                    val f = when { i < index -> 1f; i == index -> progress; else -> 0f }
                    Box(Modifier.weight(1f).height(2.5.dp).clip(RoundedCornerShape(2.dp)).background(Color.White.copy(alpha = 0.35f))) {
                        Box(Modifier.fillMaxHeight().fillMaxWidth(f).background(Color.White))
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                AsyncImage(model = FptStories.avatar.value, contentDescription = null, contentScale = ContentScale.Crop,
                    modifier = Modifier.size(36.dp).clip(CircleShape).background(accent))
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text("FunPay Tools", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    Text(storyAge(post.date), color = Color.White.copy(alpha = 0.75f), fontSize = 12.5.sp)
                }
                Box(Modifier.size(40.dp).clip(CircleShape).clickable(onClick = onClose), contentAlignment = Alignment.Center) {
                    Icon(Icons.Default.Close, "Закрыть", tint = Color.White)
                }
            }
        }

        Row(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding().padding(start = 16.dp, end = 6.dp, top = 14.dp, bottom = 10.dp),
            verticalAlignment = Alignment.Bottom
        ) {
            Box(Modifier.weight(1f).padding(bottom = 4.dp)) {
                if (post.text.isNotBlank()) {
                    Text(
                        post.text, color = Color.White, fontSize = 15.sp, lineHeight = 21.sp,
                        modifier = Modifier.heightIn(max = 260.dp).verticalScroll(textScroll)
                    )
                }
            }
            // едва заметная кнопка: открыть пост в канале
            Box(
                Modifier
                    .padding(start = 6.dp)
                    .size(36.dp)
                    .clip(CircleShape)
                    .clickable { FptStories.openPost(ctx, post.id) },
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.AutoMirrored.Filled.OpenInNew, "Открыть пост в канале", tint = Color.White.copy(alpha = 0.45f), modifier = Modifier.size(19.dp))
            }
        }
    }
}

private fun storyAge(date: Long): String {
    if (date <= 0) return ""
    val min = (System.currentTimeMillis() - date) / 60_000
    return when {
        min < 1 -> "только что"
        min < 60 -> "$min мин назад"
        min < 24 * 60 -> "${min / 60} ч назад"
        else -> "${min / (24 * 60)} дн. назад"
    }
}
