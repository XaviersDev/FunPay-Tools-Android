/*
 *
 *  * Copyright (c) 2026 XaviersDev (AlliSighs). All rights reserved.
 *  *
 *  * This code is proprietary. Modification, distribution, or use
 *  * of this file without express written permission is strictly prohibited.
 *  * Unauthorized use will be prosecuted.
 *
 */

package ru.allisighs.funpaytools

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import com.google.gson.Gson
import java.util.concurrent.TimeUnit
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.FormBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import org.json.JSONArray
import org.jsoup.Jsoup
import retrofit2.Response
import okhttp3.ResponseBody
import java.io.File

import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.gson.annotations.SerializedName
import coil.compose.AsyncImage
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.regex.Pattern
import kotlin.apply
import kotlin.compareTo

const val APP_VERSION = "1.4.6"

/** Заказы, по которым только что ушёл бонус за отзыв (общая на все экземпляры репозитория). */
private val recentBonusOrders = HashMap<String, Long>()

data class AutoRefundSettings(
    val enabled: Boolean = false,
    val maxPrice: Double = 10.0,
    val triggerStars: List<Int> = listOf(1, 2, 3),
    val sendMessage: Boolean = true,
    val messageText: String = "Мне жаль, что у Вас возникли проблемы. Обращайтесь ещё 🤝",
    val imageUri: String? = null,
    val imageFirst: Boolean = true
)

data class OrderConfirmSettings(
    val enabled: Boolean = false,
    val text: String = "Спасибо за заказ, \$username! 🤝\nБуду очень благодарен, если оставите отзыв. Это очень поможет мне! 😊",
    val imageUri: String? = null,
    val imageFirst: Boolean = true
)


data class ReadMarkSettings(
    val markAfterAutoReply: Boolean = true,
    val markAfterGreeting: Boolean = true,
    val markAfterBusyReply: Boolean = false,
    val markAfterReviewReply: Boolean = false,
    val markAfterOrderConfirm: Boolean = false,
    val markAfterAutoRefund: Boolean = false,
    val markAfterOrderReminder: Boolean = false,
    val markAfterBonusMessage: Boolean = false,
    val markAfterManualReply: Boolean = true,
    val neverMarkSystemEvents: Boolean = true
)


data class AiVarPermissions(
    
    val allowChatHistory: Boolean = true,
    val allowUsername: Boolean = true,
    val allowChatId: Boolean = false,
    val allowOrderId: Boolean = false,
    val allowLotName: Boolean = false,
    val allowMessageText: Boolean = true,
    
    val allowReviewText: Boolean = true,   
    val allowReviewStars: Boolean = true   
)

data class ChatItem(val id: String, val username: String, val lastMessage: String, val isUnread: Boolean, val avatarUrl: String, val date: String, val activeLot: String? = null,
                    /** id последнего сообщения чата (data-node-msg) и имя чата для runner (data-name, например users-1-2) */
                    val nodeMsg: Long? = null, val nodeName: String? = null)

data class MessageItem(
    val id: String,
    val author: String,
    val text: String,
    val isMe: Boolean,
    val time: String,
    val imageUrl: String? = null,
    val badge: String? = null,
    
    
    val authorId: String? = null,
    val authorAvatarUrl: String? = null
)

data class AutoResponseCommand(
    val trigger: String,
    val response: String,
    val exactMatch: Boolean,
    val imageUri: String? = null,
    val imageFirst: Boolean = true,
    
    val caseSensitive: Boolean = false,
    
    
    val callMode: Boolean = false,
    
    
    @SerializedName("callAutoReplyText") val callAutoReplyTextRaw: String? = null,
    
    
    @SerializedName("callStyle") val callStyle: String = "notification"
) {
    val callAutoReplyTextOrDefault: String
        get() = callAutoReplyTextRaw?.takeIf { it.isNotBlank() }
            ?: "Зову хозяина, он ответит в течение часа."
}

data class MessageTemplate(
    val id: String = java.util.UUID.randomUUID().toString(),
    val name: String,
    val text: String,
    val imageUri: String? = null,
    val imageFirst: Boolean = true
)

data class TemplateSettings(
    val sendImmediately: Boolean = false
)

data class ReviewReplySettings(
    val enabled: Boolean = false,
    val useAi: Boolean = false,
    val aiLength: Int = 5,
    val aiFallbackText: String = "Спасибо за отзыв! 🤝",
    val manualTemplates: Map<Int, String> = (1..5).associateWith { "Спасибо за отзыв!" },
    val disabledStars: List<Int> = emptyList(),

    val aiIncludeLotName: Boolean = true,
    val aiIncludeDate: Boolean = false,
    val aiWritingStyle: String = "",
    val aiCustomInstruction: String = ""
)

data class GreetingSettings(
    val enabled: Boolean,
    val text: String,
    val cooldownHours: Int,
    val ignoreSystemMessages: Boolean,
    val imageUri: String? = null,
    val imageFirst: Boolean = true
)

data class UpdateInfo(val hasUpdate: Boolean, val newVersion: String, val htmlUrl: String)

data class OrderDetails(
    val id: String,
    val status: String,
    val gameTitle: String,
    val shortDesc: String,
    val price: String,
    val buyerName: String,
    val buyerAvatar: String,
    val canRefund: Boolean,
    val canConfirm: Boolean,
    val hasReview: Boolean,
    val reviewRating: Int,
    val reviewText: String,
    val sellerReply: String,
    val params: Map<String, String>,
    val hasAutoDelivery: Boolean = false,
    val lotId: String? = null,
    val isBuyer: Boolean = false,
    val buyerId: String = ""
)

data class ChatInfo(
    val lookingAtLink: String?,
    val lookingAtName: String?,
    val registrationDate: String?,
    val language: String?,
    val avatarUrl: String? = null,
    val userStatus: String? = null,
    val peerUserId: String? = null
)

data class BanInfo(val reason: String)

object LogManager {
    private val _logs = MutableStateFlow<List<Pair<String, Boolean>>>(listOf(Pair("Система готова. v$APP_VERSION", false)))
    val logs = _logs.asStateFlow()

    var debugEnabled: Boolean = true

    fun addLog(msg: String) {
        val time = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
        val logMsg = "[$time] $msg"
        val currentList = _logs.value.toMutableList()

        if (currentList.size > 5000) currentList.removeAt(currentList.lastIndex)
        currentList.add(0, Pair(logMsg, false))
        _logs.value = currentList
        Log.d("FPC_LOG", msg)
    }

    fun addLogDebug(msg: String) {
        if (!debugEnabled) return
        val time = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
        val logMsg = "[$time] [DEBUG] $msg"
        val currentList = _logs.value.toMutableList()

        if (currentList.size > 5000) currentList.removeAt(currentList.lastIndex)
        currentList.add(0, Pair(logMsg, true))
        _logs.value = currentList
        Log.d("FPC_DBG", msg)
    }

    fun maskSensitive(value: String): String {
        if (value.length <= 5) return value
        return value.take(4) + "..." + value.last()
    }

    fun saveLogsToFile(context: Context): String {
        val fileName = "funpay_logs_${System.currentTimeMillis()}.txt"
        val content = _logs.value
            .filter { !it.second || debugEnabled }
            .map { it.first }
            .reversed()
            .joinToString("\n\n")
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val contentValues = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                    put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
                    put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, contentValues)
                uri?.let {
                    resolver.openOutputStream(it)?.use { stream -> stream.write(content.toByteArray()) }
                    "Файл в Загрузках: $fileName"
                } ?: "Ошибка создания"
            } else {
                val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                if (!dir.exists()) dir.mkdirs()
                val file = File(dir, fileName)
                file.writeText(content)
                "Файл: ${file.absolutePath}"
            }
        } catch (e: Exception) { "Ошибка: ${e.message}" }
    }
}

class FunPayRepository(private val context: Context, val targetAccountId: String? = null) {
    val prefs = context.getSharedPreferences("funpay_prefs", Context.MODE_PRIVATE)
    val banInfo = MutableStateFlow<BanInfo?>(null)
    private val recentCommandKeys = mutableMapOf<String, Long>()

    // На какое сообщение в чате уже ответили командой и какой data-node-msg уже смотрели.
    // Хранится между перезапусками, чтобы автоответ не уходил повторно.
    private val cmdPrefs by lazy { context.getSharedPreferences("fpt_cmd_replied", Context.MODE_PRIVATE) }
    private fun isCommandReplied(chatId: String, messageId: String): Boolean {
        val done = cmdPrefs.getString("r_$chatId", null) ?: return false
        val a = messageId.toLongOrNull(); val b = done.toLongOrNull()
        return if (a != null && b != null) a <= b else done == messageId
    }
    private fun markCommandReplied(chatId: String, messageId: String) {
        cmdPrefs.edit().putString("r_$chatId", messageId).apply()
    }
    private fun commandSeenNodeMsg(chatId: String): Long? =
        cmdPrefs.getLong("n_$chatId", -1L).takeIf { it >= 0 }
    private fun setCommandSeenNodeMsg(chatId: String, nodeMsg: Long) {
        cmdPrefs.edit().putLong("n_$chatId", nodeMsg).apply()
    }
    private var lastCommandKeyCleanup = 0L
    private val gson = Gson()
    private val userAgent = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/109.0.0.0 Safari/537.36"
    /**
     * PHPSESSID текущего аккаунта. Хранится в FpCookieStore отдельно для каждого
     * golden_key (раньше был один глобальный ключ на все аккаунты → сессии
     * перемешивались и FunPay отдавал гостевую страницу, "Unknown").
     */
    private var phpsessid: String
        get() = FpCookieStore.get(getGoldenKey(), "PHPSESSID") ?: ""
        set(value) {
            val gk = getGoldenKey()
            if (value.isBlank()) FpCookieStore.remove(gk, "PHPSESSID")
            else FpCookieStore.put(gk, "PHPSESSID", value, 0L)
        }
    private val nodeToGameMap = mutableMapOf<Int, Int>()
    private var lastCsrfFetchTime = 0L
    // csrf и user_id берём из GET /api/account/get и держим, пока FunPay не отклонит запрос
    // или не сменится golden_key. Кэш общий для всех экземпляров репозитория (сервис, экран, виджет).
    private var cachedCsrf: Pair<String, String>?
        get() = if (sharedCsrfKey.isNotEmpty() && sharedCsrfKey == FpCookieStore.keyFor(getGoldenKey())) sharedCsrf else null
        set(v) { sharedCsrf = v; sharedCsrfKey = if (v == null) "" else FpCookieStore.keyFor(getGoldenKey()) }
    // runner: тег и последний список чатов (см. getChats) лежат в companion object,
    // чтобы фоновый сервис и экран пользовались одним опросом
    private fun runnerFailed(why: String) {
        runnerFailCount = minOf(runnerFailCount + 1, 7)
        runnerFailUntil = System.currentTimeMillis() + backoffMs(runnerFailCount)
        LogManager.addLogDebug("⚠️ Runner: $why, пауза ${(runnerFailUntil - System.currentTimeMillis()) / 1000} с")
    }
    // бан или нерабочий golden_key: не долбим FunPay, перепроверяем раз в 20 минут или после смены ключа
    private var authPausedUntil: Long get() = sharedPausedUntil; set(v) { sharedPausedUntil = v }
    private var authPausedKey: String get() = sharedPausedKey; set(v) { sharedPausedKey = v }
    private var authLostCount: Int get() = sharedLostCount; set(v) { sharedLostCount = v }
    internal val knownUnreadChats = mutableSetOf<String>()

    companion object {
        val lastOutgoingMessages = mutableMapOf<String, String>()

        // общие для всех экземпляров: авторизация, пауза при бане, пауза после сбоев
        @Volatile private var chatsTag = ""
        @Volatile private var chatsHtml: String? = null
        @Volatile private var chatsUserId = ""
        @Volatile private var chatsFullAt = 0L
        @Volatile private var chatsFetchedAt = 0L
        @Volatile private var lastChatList: List<ChatItem> = emptyList()
        // лента событий: тег events из последнего полностью обработанного чтения, тег, который
        // ждёт чтения ленты, и признак, что runner отдал data: false
        @Volatile private var eventsTag = ""
        @Volatile private var eventsPending: String? = null
        @Volatile private var eventsDead = false
        @Volatile private var eventsUserId = ""
        @Volatile private var eventsFails = 0
        @Volatile private var eventsRetryAt = 0L
        @Volatile private var runnerFailCount = 0
        @Volatile private var runnerFailUntil = 0L
        private val chatsMutex = kotlinx.coroutines.sync.Mutex()
        @Volatile private var sharedCsrf: Pair<String, String>? = null
        @Volatile private var sharedCsrfKey = ""
        @Volatile private var sharedPausedUntil = 0L
        @Volatile private var sharedPausedKey = ""
        @Volatile private var sharedLostCount = 0
        @Volatile private var apiFailCount = 0
        @Volatile private var apiFailUntil = 0L
        /** Последний ответ GET /api/account/get (баланс, рейтинг, отзывы, аватар) и когда получен. */
        @Volatile var lastAccountJson: JSONObject? = null
        @Volatile var lastAccountAt = 0L
        private val authMutex = kotlinx.coroutines.sync.Mutex()

        /** Растущая пауза после сбоя: от 5 с с удвоением до 5 минут, со случайным разбросом. */
        fun backoffMs(fails: Int): Long {
            val base = minOf(5_000L shl (minOf(fails, 7) - 1).coerceAtLeast(0), 5 * 60_000L)
            return base + (Math.random() * base * 0.25).toLong()
        }

        private const val PREFS_NAME = "funpay_prefs"
        private const val KEY_ACCOUNTS_DATA = "accounts_data"
        private const val KEY_ACTIVE_ACCOUNT_ID = "active_account_id"

        
        
        
        
        private const val KEY_LAST_OUTGOING = "last_outgoing_messages_v1"
        private val outgoingGson = Gson()

        fun loadOutgoingFromPrefs(context: Context) {
            try {
                val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                val json = prefs.getString(KEY_LAST_OUTGOING, null) ?: return
                val type = object : TypeToken<Map<String, String>>() {}.type
                val loaded: Map<String, String>? = outgoingGson.fromJson(json, type)
                if (!loaded.isNullOrEmpty()) {
                    synchronized(lastOutgoingMessages) {
                        loaded.forEach { (k, v) -> lastOutgoingMessages.putIfAbsent(k, v) }
                    }
                }
            } catch (_: Exception) {}
        }

        fun persistOutgoing(context: Context) {
            try {
                val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                val snapshot: Map<String, String> = synchronized(lastOutgoingMessages) {
                    HashMap(lastOutgoingMessages)
                }
                prefs.edit().putString(KEY_LAST_OUTGOING, outgoingGson.toJson(snapshot)).apply()
            } catch (_: Exception) {}
        }
    }

    val rawChatResponses = mutableMapOf<String, String>()

    val repoClient by lazy { ApiFactory.createClient(getActiveAccount()) }
    val api by lazy { ApiFactory.create(getActiveAccount()) }

    init {
        FpCookieStore.init(context)
        FptMark.init(context)

        // Миграция: раньше PHPSESSID жил в общем ключе prefs "phpsessid" для ВСЕХ
        // аккаунтов. Его больше не используем (он и был причиной перемешивания
        // сессий). Засеваем стор только PHPSESSID самого аккаунта, если пусто.
        try {
            for (acc in getAllAccounts()) {
                if (acc.goldenKey.isNotBlank() && acc.phpSessionId.isNotBlank() &&
                    FpCookieStore.get(acc.goldenKey, "PHPSESSID") == null &&
                    FpCookieStore.all(acc.goldenKey).isEmpty()
                ) {
                    FpCookieStore.put(acc.goldenKey, "PHPSESSID", acc.phpSessionId, 0L)
                }
            }
            if (prefs.contains("phpsessid")) prefs.edit().remove("phpsessid").apply()
        } catch (_: Exception) {}

        
        
        
        loadOutgoingFromPrefs(context)
    }

    private data class ProcessedEvent(
        val chatId: String,
        val orderId: String,
        val eventType: String,
        val timestamp: Long
    )



    private val processedEventsMemory = mutableMapOf<String, MutableSet<String>>()

    private fun wasEventProcessed(chatId: String, eventId: String, eventType: String): Boolean {
        val key = "$chatId:$eventId:$eventType"


        if (processedEventsMemory.getOrPut(chatId) { mutableSetOf() }.contains(key)) {
            return true
        }


        val cacheKey = "processed_event_$key"
        val timestamp = prefs.getLong(cacheKey, 0L)

        if (timestamp > 0) {

            processedEventsMemory.getOrPut(chatId) { mutableSetOf() }.add(key)
            return true
        }

        return false
    }

    private fun markEventAsProcessed(chatId: String, eventId: String, eventType: String) {
        val key = "$chatId:$eventId:$eventType"


        processedEventsMemory.getOrPut(chatId) { mutableSetOf() }.add(key)


        val cacheKey = "processed_event_$key"
        prefs.edit().putLong(cacheKey, System.currentTimeMillis()).apply()
    }

    fun cleanupOldProcessedEvents() {
        val currentTime = System.currentTimeMillis()
        val maxAge = 7 * 24 * 60 * 60 * 1000L

        val allPrefs = prefs.all
        val keysToRemove = mutableListOf<String>()

        for ((key, value) in allPrefs) {
            if (key.startsWith("processed_event_") && value is Long) {
                if (currentTime - value > maxAge) {
                    keysToRemove.add(key)
                }
            }
        }

        if (keysToRemove.isNotEmpty()) {
            val editor = prefs.edit()
            keysToRemove.forEach { editor.remove(it) }
            editor.apply()
            LogManager.addLogDebug("🧹 Очищено ${keysToRemove.size} старых событий")
        }
    }




    fun getAccountsData(): AccountsData {

        val json = prefs.getString(KEY_ACCOUNTS_DATA, null)
        return if (json != null) {
            try {
                gson.fromJson(json, AccountsData::class.java)
            } catch (e: Exception) {
                AccountsData()
            }
        } else {

            val oldKey = prefs.getString("golden_key", null)
            if (oldKey != null && oldKey.isNotEmpty()) {
                val account = Account(
                    goldenKey = oldKey,
                    isActive = true
                )
                AccountsData(
                    accounts = listOf(account),
                    activeAccountId = account.id
                )
            } else {
                AccountsData()
            }
        }
    }

    fun saveAccountsData(accountsData: AccountsData) {

        val json = gson.toJson(accountsData)
        prefs.edit().putString(KEY_ACCOUNTS_DATA, json).apply()
    }

    fun getAllAccounts(): List<Account> {
        return getAccountsData().accounts
    }

    suspend fun updateGoldenKey(newKey: String) {
        val activeAccount = getActiveAccount()
        if (activeAccount != null) {
            val updatedAccount = activeAccount.copy(goldenKey = newKey)
            val allAccounts = getAllAccounts().toMutableList()
            val index = allAccounts.indexOfFirst { it.id == activeAccount.id }
            if (index != -1) {
                allAccounts[index] = updatedAccount
                saveAccounts(allAccounts)

                val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                prefs.edit().putString(KEY_ACTIVE_ACCOUNT_ID, updatedAccount.id).apply()
            }
        }
    }

    private fun saveAccounts(accounts: List<Account>) {
        val currentActiveId = getAccountsData().activeAccountId
        val accountsData = AccountsData(
            accounts = accounts,
            activeAccountId = currentActiveId
        )
        saveAccountsData(accountsData)
    }

    fun clearAllData() {
        banInfo.value = null
        phpsessid = ""
        cachedCsrf = null
        lastCsrfFetchTime = 0L
        nodeToGameMap.clear()
        FunPayRepository.lastOutgoingMessages.clear()

        processedEventsMemory.clear()


        val prefsToClear = listOf(
            "fp_prefs",
            "funpay_prefs",
            "theme_prefs",
            "accounts_data",
            "settings_prefs",
            "auto_commands",
            "message_templates",
            "greeting_settings",
            "review_reply_settings_v3",
            "auto_refund_settings",
            "order_confirm_settings",
            "template_settings",
            "fp_cookie_store_v1",
            "fp_session_meta"
        )
        FpCookieStore.wipeAll()

        prefsToClear.forEach { name ->
            try {
                context.getSharedPreferences(name, Context.MODE_PRIVATE)
                    .edit()
                    .clear()
                    .commit()
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }

        try {
            val cookieManager = android.webkit.CookieManager.getInstance()
            cookieManager.removeAllCookies(null)
            cookieManager.flush()
            android.webkit.WebStorage.getInstance().deleteAllData()
        } catch (e: Exception) {
            e.printStackTrace()
        }

        try {
            context.cacheDir.deleteRecursively()
            context.filesDir.deleteRecursively()
        } catch (e: Exception) {
            e.printStackTrace()
        }

        LogManager.addLog("🧹 Все данные приложения полностью очищены")
    }
    fun getActiveAccount(): Account? {
        val data = getAccountsData()
        if (targetAccountId != null) {
            return data.accounts.find { it.id == targetAccountId }
        }
        return data.accounts.find { it.id == data.activeAccountId }
    }

    fun setActiveAccount(accountId: String) {
        banInfo.value = null
        val data = getAccountsData()
        val updatedAccounts = data.accounts.map { account ->
            account.copy(isActive = account.id == accountId)
        }
        saveAccountsData(
            data.copy(
                accounts = updatedAccounts,
                activeAccountId = accountId
            )
        )
        cachedCsrf = null
        lastCsrfFetchTime = 0L
        resetSalesCache()
        // Сессия теперь своя у каждого golden_key в FpCookieStore — ничего не перетираем.
        val acc = getActiveAccount()
        if (acc != null && acc.phpSessionId.isNotBlank() && FpCookieStore.get(acc.goldenKey, "PHPSESSID") == null) {
            FpCookieStore.put(acc.goldenKey, "PHPSESSID", acc.phpSessionId, 0L)
        }
    }

    fun addAccountFromWebLogin(goldenKey: String, phpSessionId: String, webCookies: String? = null) {
        val data = getAccountsData()
        val cleanKey = goldenKey.trim()

        // Свежие куки браузера (PHPSESSID, golden_seal и т.д.) — в стор этого аккаунта.
        if (!webCookies.isNullOrBlank()) {
            FpCookieStore.clear(cleanKey)
            FpCookieStore.importFromCookieHeader(cleanKey, webCookies)
        } else if (phpSessionId.isNotBlank()) {
            FpCookieStore.remove(cleanKey, "PHPSESSID")
            FpCookieStore.put(cleanKey, "PHPSESSID", phpSessionId, 0L)
        }
        FpSession.markRelogin(context, cleanKey)
        cachedCsrf = null
        lastCsrfFetchTime = 0L

        // Пользователь нажал "Войти заново" для конкретного аккаунта — обновляем его,
        // а не плодим дубликат (настройки/ID аккаунта сохраняются).
        val reloginId = FpSession.takePendingRelogin(context)
        val reloginAcc = reloginId?.let { id -> data.accounts.find { it.id == id } }
        if (reloginAcc != null && data.accounts.none { it.goldenKey == cleanKey && it.id != reloginAcc.id }) {
            val updated = data.accounts.map {
                if (it.id == reloginAcc.id) it.copy(goldenKey = cleanKey, phpSessionId = phpSessionId) else it
            }
            saveAccountsData(data.copy(accounts = updated))
            setActiveAccount(reloginAcc.id)
            kotlinx.coroutines.GlobalScope.launch {
                try { loadAccountProfile(reloginAcc.id) } catch (_: Exception) {}
            }
            return
        }

        val existingAccount = data.accounts.find { it.goldenKey == cleanKey }
        if (existingAccount != null) {
            val updated = data.accounts.map {
                if (it.id == existingAccount.id && phpSessionId.isNotBlank()) it.copy(phpSessionId = phpSessionId) else it
            }
            saveAccountsData(data.copy(accounts = updated))
            setActiveAccount(existingAccount.id)
            kotlinx.coroutines.GlobalScope.launch {
                try { loadAccountProfile(existingAccount.id) } catch (_: Exception) {}
            }
            return
        }


        val newAccount = Account(
            goldenKey = cleanKey,
            phpSessionId = phpSessionId,
            isActive = data.accounts.isEmpty()
        )

        val updatedAccounts = data.accounts.map { it.copy(isActive = false) } + newAccount

        saveAccountsData(
            AccountsData(
                accounts = updatedAccounts,
                activeAccountId = if (data.accounts.isEmpty()) newAccount.id else data.activeAccountId
            )
        )


        kotlinx.coroutines.GlobalScope.launch {
            try {
                loadAccountProfile(newAccount.id)
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    /**
     * Включить/выключить лот. Раньше при active=false отправлялось deleted=1 —
     * то есть лот УДАЛЯЛСЯ (так срабатывала автодеактивация в автовыдаче).
     * Теперь — полноценное сохранение формы с выключенной галочкой "Активное".
     */
    suspend fun toggleLotState(lotId: String, active: Boolean): Boolean =
        toggleLotStatus(lotId, forceState = active).first

    suspend fun loadAccountProfile(accountId: String) {
        val data = getAccountsData()
        val account = data.accounts.find { it.id == accountId } ?: return

        try {
            // ник, id и аватар этого аккаунта из GET /api/account/get (без загрузки главной и профиля)
            val resp = api.getAccountApi(FpCookieStore.buildCookieHeader(account.goldenKey), userAgent)
            val body = resp.body()?.string() ?: return
            val acc = runCatching { JSONObject(body) }.getOrNull()?.takeIf { it.optString("status") == "SUCCESS" }?.optJSONObject("data")
            if (!resp.isSuccessful || acc == null) {
                LogManager.addLog("⚠️ Профиль ${account.username.ifBlank { account.id.take(6) }}: FunPay не принял вход (HTTP ${resp.code()})")
                return
            }
            val userId = acc.optLong("user_id", 0L).takeIf { it > 0 }?.toString() ?: return
            FpSession.knownUserIds[FpCookieStore.keyFor(account.goldenKey)] = userId
            val username = acc.optString("username").trim().ifBlank { account.username.ifBlank { "Unknown" } }
            val avatarUrl = acc.optJSONObject("avatar")?.let { it.optString("large_url").ifBlank { it.optString("small_url") } }
                ?.takeIf { it.isNotBlank() } ?: "https://funpay.com/img/layout/avatar.png"

            val updatedAccounts = data.accounts.map {
                if (it.id == accountId) {
                    it.copy(
                        username = username,
                        userId = userId,
                        avatarUrl = avatarUrl
                    )
                } else {
                    it
                }
            }
            saveAccountsData(data.copy(accounts = updatedAccounts))

        } catch (e: Exception) {
            e.printStackTrace()
            LogManager.addLog("❌ Ошибка загрузки профиля: ${e.message}")
        }
    }

    fun deleteAccount(accountId: String) {
        val data = getAccountsData()
        val updatedAccounts = data.accounts.filter { it.id != accountId }


        val newActiveId = if (data.activeAccountId == accountId) {
            updatedAccounts.firstOrNull()?.id
        } else {
            data.activeAccountId
        }

        saveAccountsData(
            AccountsData(
                accounts = updatedAccounts,
                activeAccountId = newActiveId
            )
        )
    }

    suspend fun checkForUpdates(): UpdateInfo? {
        return withContext(Dispatchers.IO) {
            try {
                val client = OkHttpClient()
                val request = Request.Builder()
                    .url("https://api.github.com/repos/XaviersDev/FunPay-Tools-Android/releases/latest")
                    .header("User-Agent", "FunPayToolsApp")
                    .build()

                val response = client.newCall(request).execute()
                val jsonStr = response.body?.string() ?: return@withContext null
                val json = JSONObject(jsonStr)


                if (!json.has("tag_name")) return@withContext null

                val tagName = json.getString("tag_name").trim().lowercase().removePrefix("v")
                val htmlUrl = json.optString("html_url", "https://github.com/XaviersDev/FunPay-Tools-Android/releases")

                val isNewer = isNewerVersion(remote = tagName, current = APP_VERSION)
                UpdateInfo(isNewer, tagName, htmlUrl)
            } catch (e: Exception) {
                null
            }
        }
    }

    private fun isNewerVersion(remote: String, current: String): Boolean {
        return try {
            val r = remote.split(".").map { it.trim().toInt() }
            val c = current.split(".").map { it.trim().toInt() }
            val maxLen = maxOf(r.size, c.size)
            for (i in 0 until maxLen) {
                val rv = r.getOrElse(i) { 0 }
                val cv = c.getOrElse(i) { 0 }
                if (rv > cv) return true
                if (rv < cv) return false
            }
            false
        } catch (e: Exception) {
            false
        }
    }

    fun saveGoldenKey(key: String) {
        if (key.isNotEmpty()) {
            addAccountFromWebLogin(key, "")
        }
    }
    fun getGoldenKey(): String? {
        return getActiveAccount()?.goldenKey
    }
    fun hasAuth(): Boolean {
        return getActiveAccount() != null
    }


    fun getPhpSessionId(): String {
        return FpCookieStore.get(getGoldenKey(), "PHPSESSID") ?: getActiveAccount()?.phpSessionId ?: ""
    }


    fun getDelayMultiplier(): Float {
        val accountsCount = getAllAccounts().size
        return if (accountsCount > 1) 2.0f else 1.0f
    }

    fun setSetting(key: String, value: Boolean) = prefs.edit().putBoolean(key, value).apply()
    fun getSetting(key: String): Boolean = prefs.getBoolean(key, false)

    
    fun getReadMarkSettings(): ReadMarkSettings {
        val json = prefs.getString("read_mark_settings", null) ?: return ReadMarkSettings()
        return try { gson.fromJson(json, ReadMarkSettings::class.java) } catch (_: Exception) { ReadMarkSettings() }
    }
    fun saveReadMarkSettings(s: ReadMarkSettings) =
        prefs.edit().putString("read_mark_settings", gson.toJson(s)).apply()

    
    fun getAiVarPermissions(): AiVarPermissions {
        val json = prefs.getString("ai_var_permissions", null) ?: return AiVarPermissions()
        return try { gson.fromJson(json, AiVarPermissions::class.java) } catch (_: Exception) { AiVarPermissions() }
    }
    fun saveAiVarPermissions(s: AiVarPermissions) =
        prefs.edit().putString("ai_var_permissions", gson.toJson(s)).apply()

    
    suspend fun markChatAsRead(nodeId: String) {
        try {
            val (csrf, _) = getCsrfAndId() ?: return
            val objects = "[{\"type\":\"chat_node\",\"id\":\"$nodeId\",\"tag\":\"\"," +
                    "\"data\":{\"node\":\"$nodeId\",\"last_message\":-1,\"content\":\"\"}}]"
            api.runnerGet(
                cookie = getCookieString(),
                userAgent = userAgent,
                objects = objects,
                request = "false",
                csrfToken = csrf
            )
            LogManager.addLogDebug("👁 Чат $nodeId → прочитан")
        } catch (e: Exception) {
            LogManager.addLogDebug("⚠️ markChatAsRead($nodeId): ${e.message}")
        }
    }

    
    suspend fun pingOnlineStatus() {
        try {
            val cookie = getCookieString()
            if (cookie.isBlank()) return
            val resp = api.getMainPage(cookie, userAgent)
            updateSession(resp)
            LogManager.addLogDebug("🟢 Онлайн-пинг OK")
        } catch (e: Exception) {
            LogManager.addLogDebug("⚠️ Онлайн-пинг: ${e.message}")
        }
    }

    fun setRaiseInterval(minutes: Int) = prefs.edit().putInt("raise_interval", minutes).apply()
    fun getRaiseInterval(): Int = prefs.getInt("raise_interval", 15)

    fun saveCommands(commands: List<AutoResponseCommand>) = prefs.edit().putString("auto_commands", gson.toJson(commands)).apply()
    fun getCommands(): List<AutoResponseCommand> {
        val json = prefs.getString("auto_commands", "[]")
        return try {
            val raw: List<AutoResponseCommand>? = gson.fromJson(json, object : TypeToken<List<AutoResponseCommand>>() {}.type)
            raw ?: emptyList()
        } catch (e: Exception) {
            LogManager.addLogDebug("⚠️ getCommands parse error: ${e.message}")
            emptyList()
        }
    }

    fun saveMessageTemplates(templates: List<MessageTemplate>) = prefs.edit().putString("message_templates", gson.toJson(templates)).apply()
    fun getMessageTemplates(): List<MessageTemplate> {
        val json = prefs.getString("message_templates", "[]")
        return try {
            gson.fromJson(json, object : TypeToken<List<MessageTemplate>>() {}.type)
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun saveTemplateSettings(settings: TemplateSettings) = prefs.edit().putString("template_settings", gson.toJson(settings)).apply()
    fun getTemplateSettings(): TemplateSettings {
        val json = prefs.getString("template_settings", null)
        return if (json != null) {
            try {
                gson.fromJson(json, TemplateSettings::class.java)
            } catch (e: Exception) {
                TemplateSettings()
            }
        } else {
            TemplateSettings()
        }
    }

    fun saveReviewReplySettings(settings: ReviewReplySettings) = prefs.edit().putString("review_reply_settings_v3", gson.toJson(settings)).apply()

    fun getReviewReplySettings(): ReviewReplySettings {
        val json = prefs.getString("review_reply_settings_v3", null) ?: return ReviewReplySettings(false)
        return gson.fromJson(json, ReviewReplySettings::class.java)
    }

    fun saveGreetingSettings(settings: GreetingSettings) =
        prefs.edit().putString("greeting_settings", gson.toJson(settings)).apply()

    fun getGreetingSettings(): GreetingSettings {
        val json = prefs.getString("greeting_settings", null)
        return if (json != null) {
            gson.fromJson(json, GreetingSettings::class.java)
        } else {
            GreetingSettings(false, "Привет, \$username! Я скоро отвечу.", 48, true)
        }
    }

    private fun getGreetedCacheKey(): String {
        val accountId = getActiveAccount()?.id ?: "default"
        return "greeted_cache_$accountId"
    }

    private fun getGreetedCache(): MutableMap<String, Long> {
        return try {
            val json = prefs.getString(getGreetedCacheKey(), "{}") ?: "{}"
            val type = object : TypeToken<MutableMap<String, Long>>() {}.type
            gson.fromJson<MutableMap<String, Long>>(json, type) ?: mutableMapOf()
        } catch (e: Exception) {
            mutableMapOf()
        }
    }

    private fun saveGreetedCache(cache: Map<String, Long>) {
        val cutoff = System.currentTimeMillis() - 30L * 24 * 60 * 60 * 1000L
        val cleaned = cache.filter { it.value > cutoff }
        prefs.edit().putString(getGreetedCacheKey(), gson.toJson(cleaned)).apply()
    }

    fun markChatGreeted(chatId: String) {
        val cache = getGreetedCache()
        cache[chatId] = System.currentTimeMillis()
        saveGreetedCache(cache)
    }



    fun saveAutoRefundSettings(settings: AutoRefundSettings) =
        prefs.edit().putString("auto_refund_settings", gson.toJson(settings)).apply()

    fun getAutoRefundSettings(): AutoRefundSettings {
        val json = prefs.getString("auto_refund_settings", null)
        return if (json != null) {
            gson.fromJson(json, AutoRefundSettings::class.java)
        } else {
            AutoRefundSettings()
        }
    }

    suspend fun checkAutoRefund(chats: List<ChatItem>) {
        val settings = getAutoRefundSettings()
        if (!settings.enabled) return

        val reviewPhrases = listOf(
            "написал отзыв к заказу", "has given feedback to the order", "написав відгук до замовлення",
            "изменил отзыв к заказу", "has edited their feedback to the order", "змінив відгук до замовлення"
        )

        for (chat in chats) {
            val lastMsgLower = chat.lastMessage.lowercase()

            val lastSelf = FunPayRepository.lastOutgoingMessages[chat.id]
            if (lastSelf != null) {
                val cleanIncoming = chat.lastMessage.replace("...", "").trim().lowercase()
                val cleanSelf = lastSelf.trim().lowercase()

                if (cleanSelf.contains(cleanIncoming) || cleanIncoming.contains(cleanSelf)) {
                    continue
                }
            }

            if (reviewPhrases.any { lastMsgLower.contains(it) }) {
                val orderIdMatch = Regex("#([a-zA-Z0-9]+)").find(chat.lastMessage)
                val orderId = orderIdMatch?.groupValues?.get(1) ?: continue


                val messageHash = "${chat.lastMessage.hashCode()}"
                if (wasEventProcessed(chat.id, messageHash, "refund_check")) {
                    continue
                }

                val isEdited = lastMsgLower.contains("изменил") || lastMsgLower.contains("edited")
                if (isEdited) {
                    LogManager.addLogDebug("🔍 Обработка измененного отзыва для #$orderId")
                } else {
                    LogManager.addLogDebug("🔍 Обработка нового отзыва для #$orderId")
                }

                LogManager.addLog("💸 Проверка авто-возврата для заказа #$orderId...")

                val orderDetails = getOrderDetails(orderId)
                if (orderDetails == null) {
                    LogManager.addLog("❌ Не удалось получить детали заказа #$orderId")
                    markEventAsProcessed(chat.id, messageHash, "refund_check")
                    continue
                }

                val refundCacheKey = "${orderId}_${orderDetails.reviewRating}"

                if (wasEventProcessed(chat.id, refundCacheKey, "refund_done")) {
                    LogManager.addLogDebug("⏭️ Возврат для #$orderId (${orderDetails.reviewRating}*) уже выполнен")
                    markEventAsProcessed(chat.id, messageHash, "refund_check")
                    continue
                }

                if (!orderDetails.canRefund) {
                    LogManager.addLog("ℹ️ Возврат уже выполнен для #$orderId или недоступен")
                    markEventAsProcessed(chat.id, refundCacheKey, "refund_done")
                    markEventAsProcessed(chat.id, messageHash, "refund_check")
                    continue
                }

                val priceVal = orderDetails.price.replace(Regex("[^0-9,.]"), "").replace(",", ".").toDoubleOrNull() ?: 0.0

                if (priceVal <= settings.maxPrice &&
                    settings.triggerStars.contains(orderDetails.reviewRating)
                ) {
                    LogManager.addLog("✅ Условия выполнены (${orderDetails.reviewRating}*, цена $priceVal). Возврат...")

                    val success = refundOrder(orderId)
                    if (success) {
                        LogManager.addLog("💸 Средства успешно возвращены (#$orderId)")
                        markEventAsProcessed(chat.id, refundCacheKey, "refund_done")

                        if (settings.sendMessage) {
                            val refundMsg = FpPlaceholders.applyCombined(
                                settings.messageText,
                                chat,
                                FpPlaceholders.OrderCtx(orderId = orderId, buyerUsername = chat.username)
                            )
                            sendWithOptionalImage(chat.id, refundMsg, settings.imageUri, settings.imageFirst)
                            if (getReadMarkSettings().markAfterAutoRefund) markChatAsRead(chat.id)
                            
                            markChatGreeted(chat.id)
                        }
                    } else {
                        LogManager.addLog("❌ Ошибка при выполнении возврата")
                    }
                } else {
                    LogManager.addLog("ℹ️ Возврат не требуется (Цена: $priceVal, Оценка: ${orderDetails.reviewRating}*)")
                    markEventAsProcessed(chat.id, refundCacheKey, "refund_done")
                }


                markEventAsProcessed(chat.id, messageHash, "refund_check")

                kotlinx.coroutines.delay(1000)
            }
        }
    }

    suspend fun checkReviewReplies(chats: List<ChatItem>) {
        val settings = getReviewReplySettings()
        // Бонус за отзыв — самостоятельная фича: работает даже если автоответ на отзывы выключен.
        val bonusEnabled = getFeedbackBonusSettings().enabled
        if (!settings.enabled && !bonusEnabled) return

        val reviewPhrases = listOf(
            "написал отзыв к заказу", "has given feedback to the order", "написав відгук до замовлення",
            "изменил отзыв к заказу", "has edited their feedback to the order", "змінив відгук до замовлення"
        )

        for (chat in chats) {
            val lastMsgLower = chat.lastMessage.lowercase()

            val lastSelf = FunPayRepository.lastOutgoingMessages[chat.id]
            if (lastSelf != null) {
                val cleanIncoming = chat.lastMessage.replace("...", "").trim().lowercase()
                val cleanSelf = lastSelf.trim().lowercase()

                if (cleanSelf.contains(cleanIncoming) || cleanIncoming.contains(cleanSelf)) {
                    continue
                }
            }

            if (reviewPhrases.any { lastMsgLower.contains(it) }) {
                val orderIdMatch = Regex("#([a-zA-Z0-9]+)").find(chat.lastMessage)
                val orderId = orderIdMatch?.groupValues?.get(1) ?: continue

                val reviewEventKey = "${chat.lastMessage.hashCode()}"

                if (wasEventProcessed(chat.id, reviewEventKey, "review_reply")) {
                    continue
                }

                LogManager.addLog("⭐ Обнаружен новый отзыв к заказу #$orderId...")

                val response = api.getOrder(orderId, getCookieString(), userAgent)
                updateSession(response)
                val html = readBodySilent(response)
                if (html.isEmpty()) {
                    LogManager.addLog("❌ Не удалось получить страницу заказа #$orderId")
                    markEventAsProcessed(chat.id, reviewEventKey, "review_reply")
                    continue
                }

                val doc = Jsoup.parse(html)

                if (isMyPurchase(orderId, chat.lastMessage, doc)) {
                    // Это МОЙ отзыв на чужой заказ: отвечать нельзя — FunPay перезапишет мой отзыв текстом автоответа
                    LogManager.addLog("⏭️ Отзыв #$orderId оставили вы (вы покупатель) — автоответ и бонус пропущены")
                    markEventAsProcessed(chat.id, reviewEventKey, "review_reply")
                    continue
                }

                val sellerReply = doc.select(".review-reply").text()

                val ratingElement = doc.select(".rating div").first()
                val stars = if (ratingElement != null) {
                    val ratingClass = ratingElement.className()
                    ratingClass.filter { it.isDigit() }.toIntOrNull() ?: 0
                } else {
                    0
                }

                if (stars == 0) {
                    LogManager.addLog("ℹ️ Отзыв без рейтинга, пропускаем")
                    markEventAsProcessed(chat.id, reviewEventKey, "review_reply")
                    continue
                }

                // Бонус шлём сразу в этот же чат — не зависит от того, получилось ли ответить на отзыв.
                if (bonusEnabled) {
                    sendFeedbackBonusIfNeeded(orderId, chat, stars, doc)
                }

                if (!settings.enabled) {
                    markEventAsProcessed(chat.id, reviewEventKey, "review_reply")
                    continue
                }

                if (settings.disabledStars.contains(stars)) {
                    LogManager.addLog("🔇 Ответ на $stars* отключен в настройках")
                    markEventAsProcessed(chat.id, reviewEventKey, "review_reply")
                    continue
                }

                val reviewText = doc.select(".review-item-text").text()

                var lotName = "Товар"
                val paramItems = doc.select(".param-item")
                for (item in paramItems) {
                    val headerObj = item.select("h5")
                    if (headerObj.isEmpty()) continue

                    val headerText = headerObj.text()
                    val headerTextLower = headerText.lowercase()

                    if (headerTextLower.contains("краткое описание") || headerTextLower.contains("short description")) {
                        val fullText = item.text()
                        if (fullText.startsWith(headerText, ignoreCase = true)) {
                            val temp = fullText.substring(headerText.length).trim()
                            if (temp.isNotEmpty()) lotName = temp
                        } else {
                            val temp = fullText.replace(headerText, "", ignoreCase = true).trim()
                            if (temp.isNotEmpty()) lotName = temp
                        }
                        break
                    }
                }
                if (lotName == "Товар") {
                    val headerName = doc.select(".order-desc div").first()?.text()
                    if (!headerName.isNullOrEmpty()) lotName = headerName
                }

                if (lotName.startsWith(":") || lotName.startsWith("-")) {
                    lotName = lotName.substring(1).trim()
                }
                if (lotName.length > 100) {
                    lotName = lotName.take(100) + "..."
                }

                LogManager.addLog("⭐ Рейтинг: $stars*, используем ${if (settings.useAi) "AI" else "шаблон"}")

                val replyText = if (settings.useAi) {
                    val aiResponse = generateAiReviewReply(
                        lotName = lotName,
                        reviewText = reviewText,
                        stars = stars,
                        sentenceCount = settings.aiLength,
                        settings = settings
                    )

                    if (aiResponse != null) {
                        LogManager.addLog("🤖 AI ответ сгенерирован")
                        aiResponse
                    } else {
                        LogManager.addLog("⚠️ AI не сработал, используем fallback")
                        settings.aiFallbackText
                    }
                } else {
                    settings.manualTemplates[stars] ?: "Спасибо за отзыв!"
                }

                val todayDate = SimpleDateFormat("dd.MM.yyyy", Locale.getDefault()).format(Date())
                val finalReplyText = replyText
                    .replace("\$username", chat.username)
                    .replace("\$order_id", orderId)
                    .replace("\$chat_name", chat.username)
                    .replace("\$lot_name", lotName)
                    .replace("\$date", todayDate)

                val formattedReply = formatReviewReply(finalReplyText)

                val success = replyToReview(orderId, formattedReply, stars)
                if (success) {
                    LogManager.addLog("✅ Ответ на отзыв #$orderId отправлен")
                    markEventAsProcessed(chat.id, reviewEventKey, "review_reply")
                    if (getReadMarkSettings().markAfterReviewReply) markChatAsRead(chat.id)
                } else {
                    LogManager.addLog("❌ Не удалось отправить ответ на отзыв")
                }

                kotlinx.coroutines.delay(1000)
            }
        }
    }

    private fun formatReviewReply(text: String): String {
        var result = text.take(1000)

        if (result.length > 999) {
            val lastPunct = maxOf(
                result.take(999).lastIndexOf('.'),
                result.take(999).lastIndexOf('!'),
                result.take(999).lastIndexOf('\n')
            )
            if (lastPunct > 0 && lastPunct < 999) {
                result = result.take(lastPunct) + "🦦"
            } else {
                result = result.take(999)
            }
        }

        val lines = result.split('\n')
        if (lines.size > 10) {
            result = lines.takeLast(10).joinToString("\n")
        }

        return result.trim()
    }

    private suspend fun generateAiReviewReply(lotName: String, reviewText: String, stars: Int, sentenceCount: Int, settings: ReviewReplySettings): String? {
        return try {
            withContext(Dispatchers.IO) {
                val systemPrompt = "You are a professional review response generator for FunPay marketplace sellers."

                val starEmoji = "⭐".repeat(stars)

                val lengthGuide = when (sentenceCount) {
                    1 -> "1 короткое предложение"
                    2 -> "2 коротких предложения"
                    in 3..4 -> "$sentenceCount предложения (средняя длина)"
                    5 -> "3-4 предложения (развёрнутый и дружелюбный ответ)"
                    in 6..7 -> "$sentenceCount предложений (подробный ответ с эмоциями)"
                    in 8..9 -> "$sentenceCount предложений (очень развёрнутый, эмоциональный ответ)"
                    else -> "$sentenceCount предложений (максимально подробный, креативный и живой ответ)"
                }

                val styleLine = if (settings.aiWritingStyle.isNotBlank())
                    "СТИЛЬ НАПИСАНИЯ: ${settings.aiWritingStyle.trim()}."
                else ""

                val lotNameLine = if (settings.aiIncludeLotName)
                    "2. ОБЯЗАТЕЛЬНО УПОМЯНИ товар \"$lotName\" или его суть в своём ответе."
                else
                    "2. НЕ упоминай конкретное название товара, пиши в общих словах."

                val dateLine = if (settings.aiIncludeDate) {
                    val today = SimpleDateFormat("dd.MM.yyyy", Locale.getDefault()).format(Date())
                    "   Можешь органично упомянуть дату покупки/отзыва: $today."
                } else ""

                val customLine = if (settings.aiCustomInstruction.isNotBlank())
                    "\n--- ДОПОЛНИТЕЛЬНЫЕ ИНСТРУКЦИИ ОТ ПРОДАВЦА ---\n${settings.aiCustomInstruction.trim()}"
                else ""

                val aiPerms = getAiVarPermissions()
                val reviewStarsLine = if (aiPerms.allowReviewStars) "с оценкой $stars из 5" else ""
                val reviewTextLine = if (aiPerms.allowReviewText && reviewText.isNotBlank()) "Текст отзыва: \"$reviewText\"" else ""

                val combinedUserPrompt = """
Ты — дружелюбный продавец на игровой бирже FunPay.
Покупатель оставил отзыв${if (reviewStarsLine.isNotEmpty()) " $reviewStarsLine" else ""} на товар "$lotName".
${if (reviewTextLine.isNotEmpty()) "$reviewTextLine\n" else ""}
                    ${if (styleLine.isNotBlank()) "\n$styleLine" else ""}
                    Твоя задача — написать тёплый, искренний ответ на этот отзыв.

                    --- ВАЖНЫЕ ПРАВИЛА ---
                    1. ДЛИНА: Твой ответ должен быть примерно $lengthGuide.
                    $lotNameLine${if (dateLine.isNotBlank()) "\n$dateLine" else ""}
                    3. ИСПОЛЬЗУЙ эмодзи уместно (😊, 👍, 🎉, ✨, 💜, 🔥) для живости.
                    4. ПОБЛАГОДАРИ покупателя за отзыв и/или покупку.
                    5. ПОДСТРАИВАЙСЯ под тон и настроение отзыва:
                    - 5 звёзд: радость, благодарность, можешь добавить что-то личное
                            - 4 звезды: благодарность, признание, что можно улучшить
                    - 3 звезды: благодарность, готовность исправить
                            - 1-2 звезды: извинения, готовность помочь
                            6. ИЗБЕГАЙ шаблонных фраз типа "Обращайтесь ещё" или "Буду рад помочь снова".
                    7. ПИШИ естественно, как живой человек, а не робот.
                    8. НЕ используй Markdown, жирный текст или курсив.
                    9. Твой ответ — это ТОЛЬКО готовый текст. Без кавычек, без заголовков, без пояснений.$customLine

                    ГОТОВЫЙ ТЕКСТ ОТВЕТА:
                    """.trimIndent()

                val messages = JSONArray()
                val sysMsg = JSONObject().put("role", "system").put("content", systemPrompt)
                val userMsg = JSONObject().put("role", "user").put("content", combinedUserPrompt)
                messages.put(sysMsg)
                messages.put(userMsg)

                val payload = JSONObject()
                payload.put("messages", messages)
                payload.put("modelName", "ChatGPT 4o")
                payload.put("currentPagePath", "/chatgpt-4o")

                val body = payload.toString().toRequestBody("application/json".toMediaTypeOrNull())

                val response = api.rewriteText(
                    auth = "Bearer fptoolsdim",
                    body = body
                )

                if (response.isSuccessful) {
                    val jsonStr = response.body()?.string()
                    if (jsonStr.isNullOrEmpty()) {
                        LogManager.addLog("❌ AI вернул пустой ответ")
                        return@withContext null
                    }
                    val json = JSONObject(jsonStr)
                    val reply = json.optString("response", "").trim().replace("\"", "")
                    if (reply.isEmpty()) {
                        LogManager.addLog("❌ AI не вернул поле 'response'")
                        return@withContext null
                    }
                    reply
                } else {
                    LogManager.addLog("❌ AI API ошибка: ${response.code()}")
                    null
                }
            }
        } catch (e: Exception) {
            LogManager.addLog("❌ AI ошибка: ${e.message}")
            null
        }
    }


    suspend fun replyToReview(orderId: String, text: String, stars: Int): Boolean {
        return try {
            withContext(Dispatchers.IO) {
                val appData = getCsrfAndId() ?: return@withContext false
                val (csrf, userId) = appData

                if (userId.isEmpty()) {
                    LogManager.addLog("❌ User ID не найден")
                    return@withContext false
                }

                val response = api.replyToReview(
                    cookie = getCookieString(),
                    userAgent = userAgent,
                    csrfToken = csrf,
                    orderId = orderId,
                    text = text,
                    rating = stars,
                    authorId = userId
                )

                updateSession(response)

                if (response.isSuccessful) {
                    val body = readBodySilent(response)
                    val json = JSONObject(body)

                    if (json.has("content")) {
                        LogManager.addLog("✅ FunPay подтвердил отправку ответа")
                        true
                    } else {
                        LogManager.addLog("⚠️ Неожиданный ответ от FunPay")
                        false
                    }
                } else {
                    val errorBody = response.errorBody()?.string() ?: ""
                    LogManager.addLog("❌ Ошибка API (${response.code()}): $errorBody")
                    false
                }
            }
        } catch (e: Exception) {
            LogManager.addLog("❌ Исключение при отправке ответа: ${e.message}")
            e.printStackTrace()
            false
        }
    }

    fun getCookieString(): String = FpCookieStore.buildCookieHeader(getGoldenKey())

    /** Куки без PHPSESSID — FunPay заведёт новую сессию по golden_key. */
    fun getCookieStringFreshSession(): String = FpCookieStore.buildCookieHeader(getGoldenKey(), includeSession = false)

    private fun readBodySilent(response: Response<ResponseBody>): String {
        return response.body()?.string() ?: response.errorBody()?.string() ?: ""
    }

    private fun isCloudflare(html: String): Boolean = html.contains("Just a moment") || html.contains("cloudflare") || html.contains("challenge-platform")

    fun updateSession(response: Response<*>) {
        // Основной сбор кук делает FpCookieCaptureInterceptor (видит и редиректы).
        // Здесь — подстраховка для ответов, пришедших не через наш клиент.
        try { FpCookieStore.handleSetCookie(getGoldenKey(), response.headers().values("Set-Cookie")) } catch (_: Exception) {}
    }

    fun updateSession(response: okhttp3.Response) {
        try { FpCookieStore.handleSetCookie(getGoldenKey(), response.headers.values("Set-Cookie")) } catch (_: Exception) {}
    }

    /**
     * Какой игре принадлежит раздел: каталог из GET /api/catalog/get (только разделы lot), раз в сутки.
     * У каждого варианта игры (регион, сервер, платформа) свой game_id. Если раздела в каталоге
     * нет, обновляем сразу, но не чаще раза в час.
     */
    private suspend fun updateGameData(force: Boolean = false) {
        val p = context.getSharedPreferences("fpt_catalog", Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val at = p.getLong("at", 0L)
        if (nodeToGameMap.isEmpty() && now - at < 24 * 3600_000L) {
            runCatching {
                val o = JSONObject(p.getString("map", "{}") ?: "{}")
                o.keys().forEach { k -> k.toIntOrNull()?.let { nodeToGameMap[it] = o.optInt(k) } }
            }
        }
        if (nodeToGameMap.isNotEmpty() && now - at < 24 * 3600_000L && !force) return
        if (force && now - p.getLong("tried_at", 0L) < 3600_000L) return
        p.edit().putLong("tried_at", now).apply()
        try {
            val resp = withContext(Dispatchers.IO) { api.getCatalogApi(getCookieString(), userAgent) }
            updateSession(resp)
            val body = readBodySilent(resp)
            if (!resp.isSuccessful) { LogManager.addLogDebug("⚠️ Каталог игр: HTTP ${resp.code()}"); return }
            val games = JSONObject(body).optJSONObject("data")?.optJSONArray("games") ?: return
            val map = mutableMapOf<Int, Int>()
            for (i in 0 until games.length()) {
                val g = games.optJSONObject(i) ?: continue
                val gid = g.optInt("game_id", 0).takeIf { it > 0 } ?: continue
                val secs = g.optJSONArray("sections") ?: continue
                for (j in 0 until secs.length()) {
                    val sec = secs.optJSONObject(j) ?: continue
                    if (sec.optString("type_id") == "lot") sec.optInt("local_id", 0).takeIf { it > 0 }?.let { map[it] = gid }
                }
            }
            if (map.size > 50) {
                nodeToGameMap.clear(); nodeToGameMap.putAll(map)
                val o = JSONObject(); map.forEach { (k, v) -> o.put(k.toString(), v) }
                p.edit().putString("map", o.toString()).putLong("at", now).apply()
                LogManager.addLogDebug("✅ Каталог игр: ${map.size} разделов")
            }
        } catch (e: Exception) {
            LogManager.addLogDebug("⚠️ Каталог игр: ${e.message}")
        }
    }

    /** Принудительная перепроверка сессии (кнопка "Проверить ещё раз"). */
    suspend fun forceRecheckSession(): Boolean {
        cachedCsrf = null
        lastCsrfFetchTime = 0L
        authPausedUntil = 0L
        FpSession.lastFreshSessionAt.remove(FpCookieStore.keyFor(getGoldenKey()))
        FpSession.dismiss()
        return getCsrfAndId() != null
    }

    /** true — страница отдана авторизованному пользователю (а не гостю). */
    fun isAuthorizedHtml(html: String): Boolean {
        if (html.isBlank()) return false
        val appData = Regex("""data-app-data="([^"]*)"""").find(html)?.groupValues?.get(1)
            ?.replace("&quot;", "\"")
        val uid = appData?.let { Regex(""""userId"\s*:\s*"?(\d+)""").find(it)?.groupValues?.get(1) }
        return uid != null && uid != "0" && html.contains("user-link-name")
    }

    private suspend fun fetchMainPage(freshSession: Boolean): Pair<retrofit2.Response<ResponseBody>, String> {
        val cookie = if (freshSession) getCookieStringFreshSession() else getCookieString()
        val response = withContext(Dispatchers.IO) { api.getMainPage(cookie, userAgent) }
        updateSession(response)
        return response to readBodySilent(response)
    }

    /**
     * golden_seal выдаётся FunPay на POST /runner/ с объектом chat_counter и живёт ~неделю.
     * Без неё /lots/offerSave и /lots/raise отвечают 428. Обновляем заранее.
     */
    suspend fun ensureGoldenSeal(userId: String, force: Boolean = false) {
        val gk = getGoldenKey() ?: return
        val key = FpCookieStore.keyFor(gk)
        val seal = FpCookieStore.getCookie(gk, "golden_seal")
        val now = System.currentTimeMillis()
        val expiringSoon = seal == null || (seal.expiresAt != 0L && seal.expiresAt - now < 24L * 3600 * 1000)
        if (!force && !expiringSoon) return
        val last = FpSession.lastSealRefreshAt[key] ?: 0L
        if (!force && now - last < 10L * 60 * 1000) return
        FpSession.lastSealRefreshAt[key] = now
        try {
            withContext(Dispatchers.IO) {
                val tag = (1..8).map { "0123456789abcdef".random() }.joinToString("")
                val objects = "[{\"type\":\"chat_counter\",\"id\":\"$userId\",\"tag\":\"$tag\",\"data\":false}]"
                val resp = api.runnerGet(
                    cookie = getCookieString(),
                    userAgent = userAgent,
                    objects = objects,
                    request = "false",
                    csrfToken = cachedCsrf?.first ?: ""
                )
                updateSession(resp)
                resp.body()?.close()
            }
            if (FpCookieStore.get(gk, "golden_seal") != null) {
                LogManager.addLogDebug("🔏 golden_seal обновлён")
            }
        } catch (e: Exception) {
            LogManager.addLogDebug("⚠️ golden_seal: ${e.message}")
        }
    }

    /** Ответ GET /api/account/get: из памяти, если ему меньше минуты, иначе свежий запрос. */
    suspend fun freshAccountJson(): JSONObject? {
        lastAccountJson?.let { if (System.currentTimeMillis() - lastAccountAt < 60_000L) return it }
        val key = getGoldenKey() ?: return null
        val keyHash = FpCookieStore.keyFor(key)
        if (isAccountPaused() || System.currentTimeMillis() < apiFailUntil) return lastAccountJson
        authMutex.withLock {
            lastAccountJson?.let { if (System.currentTimeMillis() - lastAccountAt < 60_000L) return it }
            loadAccountApi(key, keyHash)
        }
        return lastAccountJson
    }

    @Volatile private var countersTag = ""
    @Volatile private var countersData: Pair<Int, Int>? = null
    /** Активные продажи и покупки из объекта orders_counters в runner (с сохранённым тегом). */
    suspend fun ordersCounters(): Pair<Int, Int>? = withContext(Dispatchers.IO) {
        try {
            val (csrf, userId) = getCsrfAndId() ?: return@withContext countersData
            val tag = if (countersData == null) "" else countersTag
            val resp = api.runnerGet(cookie = getCookieString(), userAgent = userAgent,
                objects = "[{\"type\":\"orders_counters\",\"id\":\"$userId\",\"tag\":\"$tag\",\"data\":false}]",
                request = "false", csrfToken = csrf)
            updateSession(resp)
            if (!resp.isSuccessful) return@withContext countersData
            val arr = JSONObject(readBodySilent(resp)).optJSONArray("objects") ?: return@withContext countersData
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                if (o.optString("type") != "orders_counters") continue
                val d = o.opt("data")
                if (d is JSONObject) {
                    countersData = d.optInt("seller", 0) to d.optInt("buyer", 0)
                    countersTag = o.optString("tag")
                } else { countersTag = ""; cachedCsrf = null }
            }
            countersData
        } catch (_: Exception) { countersData }
    }

    /** Аккаунт сейчас на паузе (бан или нерабочий golden_key): любые запросы к FunPay не шлём. */
    fun isAccountPaused(): Boolean {
        val key = FpCookieStore.keyFor(getGoldenKey() ?: return false)
        return authPausedKey == key && System.currentTimeMillis() < authPausedUntil
    }

    /**
     * user_id и csrf из GET /api/account/get. Главную страницу больше не загружаем.
     * Держим, пока FunPay не отклонит запрос или не сменится golden_key; после сбоя - растущая пауза.
     */
    suspend fun getCsrfAndId(): Pair<String, String>? {
        cachedCsrf?.let { return it }
        val key = getGoldenKey() ?: return null
        val keyHash = FpCookieStore.keyFor(key)
        if (authPausedKey == keyHash && System.currentTimeMillis() < authPausedUntil) return null
        if (System.currentTimeMillis() < apiFailUntil) return null
        return authMutex.withLock {
            cachedCsrf?.let { return@withLock it }
            loadAccountApi(key, keyHash)
        }
    }

    private suspend fun loadAccountApi(key: String, keyHash: String): Pair<String, String>? {
        val fail = { why: String ->
            apiFailCount = minOf(apiFailCount + 1, 7)
            apiFailUntil = System.currentTimeMillis() + backoffMs(apiFailCount)
            LogManager.addLogDebug("⚠️ account/get: $why, повтор через ${(apiFailUntil - System.currentTimeMillis()) / 1000} с")
            null
        }
        try {
            val resp = withContext(Dispatchers.IO) { api.getAccountApi(getCookieString(), userAgent) }
            updateSession(resp)
            val finalPath = resp.raw().request.url.encodedPath
            val body = readBodySilent(resp)
            if (finalPath.contains("/account/blocked")) {
                setBanned(keyHash, null)
                return null
            }
            if (resp.code() == 401 || resp.code() == 403) {
                // разовый отказ бывает и при сбое FunPay: первый раз пауза 2 минуты, потом 20
                FpSession.markLost(context, key, getActiveAccount())
                authLostCount++
                authPausedKey = keyHash
                authPausedUntil = System.currentTimeMillis() + if (authLostCount >= 2) 20 * 60_000L else 2 * 60_000L
                LogManager.addLog("⛔ FunPay не принимает вход (HTTP ${resp.code()}). Фоновые запросы на паузе")
                return null
            }
            if (!resp.isSuccessful) return fail("HTTP ${resp.code()}")
            val json = runCatching { JSONObject(body) }.getOrNull() ?: return fail("ответ не JSON")
            if (json.optString("status") != "SUCCESS") return fail("status ${json.optString("status")}")
            val data = json.optJSONObject("data") ?: return fail("нет data")
            apiFailCount = 0; apiFailUntil = 0L
            if (data.optBoolean("banned", false)) {
                setBanned(keyHash, data.optJSONObject("ban"))
                return null
            }
            banInfo.value = null
            val userId = data.optLong("user_id", 0L).takeIf { it > 0 }?.toString() ?: return fail("нет user_id")
            val csrf = data.optJSONObject("session")?.optString("csrf_token")?.takeIf { it.isNotBlank() } ?: return fail("нет csrf")
            lastAccountJson = data
            lastAccountAt = System.currentTimeMillis()
            FpSession.markAuthorized(key)
            authLostCount = 0
            if (authPausedKey == keyHash) authPausedUntil = 0L
            FpSession.knownUserIds[keyHash] = userId
            val result = Pair(csrf, userId)
            cachedCsrf = result
            lastCsrfFetchTime = System.currentTimeMillis()
            prefs.edit().putString("cached_user_id", userId).apply()
            try {
                val nick = data.optString("username").trim()
                val acc = getActiveAccount()
                if (acc != null && nick.isNotEmpty() && (acc.username != nick || acc.userId != userId)) {
                    val accData = getAccountsData()
                    saveAccountsData(accData.copy(accounts = accData.accounts.map {
                        if (it.id == acc.id) it.copy(username = nick, userId = userId) else it
                    }))
                }
            } catch (_: Exception) {}
            ensureGoldenSeal(userId)
            return result
        } catch (e: Exception) {
            return fail(e.message ?: e.javaClass.simpleName)
        }
    }

    private fun setBanned(keyHash: String, ban: JSONObject?) {
        val until = ban?.optString("expires_at")?.takeIf { it.isNotBlank() && it != "null" }
        val comment = ban?.optString("comment")?.takeIf { it.isNotBlank() && it != "null" }
        val text = buildString {
            append("Аккаунт заблокирован администрацией FunPay.")
            if (until != null) append(" До ").append(until.replace("T", " ").removeSuffix("Z")).append(" UTC.")
            if (comment != null) append("\n\n").append(comment)
        }
        val first = banInfo.value == null
        banInfo.value = BanInfo(text)
        if (first) LogManager.addLog("⛔ Аккаунт заблокирован! Фоновые запросы остановлены, проверю снова через 20 минут.")
        cachedCsrf = null
        authPausedKey = keyHash
        authPausedUntil = System.currentTimeMillis() + 20 * 60_000L
    }

    /**
     * Удаляет картинки autoimg_*, на которые не ссылается ни одна настройка (все SharedPreferences).
     * Свежие файлы (моложе суток) не трогаем: их могли выбрать, но ещё не нажать «Сохранить».
     */
    fun cleanupUnusedAutoImages(keep: String? = null) {
        try {
            val prefsDir = File(context.applicationInfo.dataDir, "shared_prefs")
            val referenced = HashSet<String>()
            val re = Regex("autoimg_\\d+\\.[a-z]+")
            prefsDir.listFiles()?.forEach { f ->
                if (f.isFile && f.name.endsWith(".xml")) {
                    re.findAll(f.readText()).forEach { referenced += it.value }
                }
            }
            val dayAgo = System.currentTimeMillis() - 24 * 3600_000L
            context.filesDir.listFiles()?.forEach { f ->
                if (f.name.startsWith("autoimg_") && f.name != keep && f.name !in referenced && f.lastModified() < dayAgo) f.delete()
            }
        } catch (_: Exception) {}
    }

    fun copyPickedImageToStorage(uri: Uri): String? {
        return try {
            val contentResolver = context.contentResolver
            val ext = when (contentResolver.getType(uri)) {
                "image/png" -> "png"
                "image/webp" -> "webp"
                "image/gif" -> "gif"
                else -> "jpg"
            }
            val destFile = File(context.filesDir, "autoimg_${System.currentTimeMillis()}.$ext")
            contentResolver.openInputStream(uri)?.use { input ->
                destFile.outputStream().use { output -> input.copyTo(output) }
            } ?: return null

            // БАГ: раньше тут удалялись ВСЕ остальные autoimg_*. Выбрал картинку для приветствия, и
            // пропадала картинка команды, бонуса, автовозврата. Теперь чистим только то, на что
            // уже нигде нет ссылок в настройках (и не трогаем только что созданный файл).
            cleanupUnusedAutoImages(keep = destFile.name)
            val resultUri = android.net.Uri.fromFile(destFile).toString()
            LogManager.addLogDebug("✅ Картинка скопирована: $resultUri")
            resultUri
        } catch (e: Exception) {
            LogManager.addLog("❌ Ошибка копирования фото: ${e.message}")
            null
        }
    }

    suspend fun uploadImage(uri: Uri): String? {
        return try {
            val contentResolver = context.contentResolver

            val resolvedUri = when {
                uri.scheme == "file" -> {

                    val f = File(uri.path ?: "")
                    if (!f.exists()) {
                        LogManager.addLog("❌ Картинка не найдена на диске: ${uri.path}")
                        LogManager.addLog("ℹ️ Зайдите в настройки команды/автоответа и выберите картинку заново — старый файл был удалён")
                        return null
                    }
                    uri
                }
                uri.scheme == "content" -> {
                    try {
                        contentResolver.openInputStream(uri)?.close()
                        uri
                    } catch (e: SecurityException) {
                        LogManager.addLog("❌ Нет доступа к картинке: ${uri}")
                        LogManager.addLog("ℹ️ Это временный URI от галереи — он истёк. Зайдите в настройки команды/автоответа и выберите картинку заново")
                        return null
                    }
                }
                else -> {
                    LogManager.addLog("❌ Неизвестная схема URI картинки: ${uri.scheme}")
                    return null
                }
            }

            val mimeType = contentResolver.getType(resolvedUri) ?: "image/jpeg"
            val inputStream = contentResolver.openInputStream(resolvedUri)
            if (inputStream == null) {
                LogManager.addLog("❌ Не удалось открыть файл картинки: $resolvedUri")
                LogManager.addLog("ℹ️ Зайдите в настройки команды/автоответа и выберите картинку заново")
                return null
            }

            val file = File(context.cacheDir, "upload_image.jpg")
            val outputStream = FileOutputStream(file)
            inputStream.copyTo(outputStream)
            inputStream.close()
            outputStream.close()

            LogManager.addLogDebug("📤 Загружаю картинку: ${file.length()} байт, тип: $mimeType")

            val requestFile = file.asRequestBody(mimeType.toMediaTypeOrNull())
            val body = MultipartBody.Part.createFormData("file", file.name, requestFile)
            val fileIdBody = "0".toRequestBody("text/plain".toMediaTypeOrNull())

            val response = api.uploadChatImage(
                cookie = getCookieString(),
                userAgent = userAgent,
                file = body,
                fileId = fileIdBody
            )
            updateSession(response)
            val jsonStr = readBodySilent(response)

            if (jsonStr.isEmpty()) {
                LogManager.addLog("❌ Сервер не ответил на загрузку картинки (пустой ответ)")
                return null
            }

            val json = JSONObject(jsonStr)

            when {
                json.has("fileId") -> json.getString("fileId")
                json.has("url") -> json.getString("url")
                json.optBoolean("error", false) -> {
                    LogManager.addLog("❌ FunPay отклонил картинку: ${json.optString("msg", jsonStr)}")
                    null
                }
                else -> {
                    LogManager.addLog("❌ Неожиданный ответ при загрузке картинки: $jsonStr")
                    null
                }
            }
        } catch (e: Exception) {
            LogManager.addLog("❌ Ошибка загрузки картинки: ${e.javaClass.simpleName} — ${e.message}")
            null
        }
    }

    /** Загрузка готового файла (стикеры): своё имя и MIME, чтобы PNG с прозрачностью не уходил как «jpg». */
    suspend fun uploadImageFile(file: File, mimeType: String): String? = withContext(Dispatchers.IO) {
        try {
            val requestFile = file.asRequestBody(mimeType.toMediaTypeOrNull())
            val body = MultipartBody.Part.createFormData("file", file.name, requestFile)
            val fileIdBody = "0".toRequestBody("text/plain".toMediaTypeOrNull())
            val response = api.uploadChatImage(
                cookie = getCookieString(),
                userAgent = userAgent,
                file = body,
                fileId = fileIdBody
            )
            updateSession(response)
            val jsonStr = readBodySilent(response)
            if (jsonStr.isEmpty()) {
                LogManager.addLog("❌ Сервер не ответил на загрузку стикера (пустой ответ)")
                return@withContext null
            }
            val json = JSONObject(jsonStr)
            when {
                json.has("fileId") -> json.getString("fileId")
                json.has("url") -> json.getString("url")
                else -> {
                    LogManager.addLog("❌ FunPay отклонил стикер: ${json.optString("msg", jsonStr)}")
                    null
                }
            }
        } catch (e: Exception) {
            LogManager.addLog("❌ Ошибка загрузки стикера: ${e.javaClass.simpleName} — ${e.message}")
            null
        }
    }

    suspend fun downloadAndSaveImage(imageUrl: String): Boolean = withContext(Dispatchers.IO) {
        try {
            val client = OkHttpClient()
            val request = Request.Builder().url(imageUrl).build()
            val response = client.newCall(request).execute()
            val inputStream = response.body?.byteStream() ?: return@withContext false

            val fileName = "funpay_${System.currentTimeMillis()}.jpg"

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                    put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES)
                }
                val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                uri?.let {
                    context.contentResolver.openOutputStream(it)?.use { out ->
                        inputStream.copyTo(out)
                    }
                    return@withContext true
                }
            } else {
                val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES)
                if (!dir.exists()) dir.mkdirs()
                val file = File(dir, fileName)
                FileOutputStream(file).use { out ->
                    inputStream.copyTo(out)
                }
                return@withContext true
            }
            false
        } catch (e: Exception) {
            LogManager.addLog("❌ Ошибка сохранения фото: ${e.message}")
            false
        }
    }

    fun saveOrderConfirmSettings(settings: OrderConfirmSettings) =
        prefs.edit().putString("order_confirm_settings", gson.toJson(settings)).apply()

    fun getOrderConfirmSettings(): OrderConfirmSettings {
        val json = prefs.getString("order_confirm_settings", null)
        return if (json != null) {
            gson.fromJson(json, OrderConfirmSettings::class.java)
        } else {
            OrderConfirmSettings()
        }
    }

    suspend fun checkOrderConfirmations(chats: List<ChatItem>) {
        val settings = getOrderConfirmSettings()
        if (!settings.enabled) return

        val confirmPhrases = listOf(
            "подтвердил успешное выполнение заказа",
            "confirmed that order",
            "підтвердив успішне виконання замовлення"
        )

        for (chat in chats) {
            val lastMsgLower = chat.lastMessage.lowercase()
            val isConfirmEvent = confirmPhrases.any { lastMsgLower.contains(it) }

            
            
            
            
            
            if (!isConfirmEvent) {
                val lastSelf = FunPayRepository.lastOutgoingMessages[chat.id]
                if (lastSelf != null) {
                    val cleanIncoming = chat.lastMessage.replace("...", "").trim().lowercase()
                    val cleanSelf = lastSelf.trim().lowercase()
                    
                    
                    val minLen = minOf(cleanSelf.length, cleanIncoming.length)
                    if (minLen >= 15 && (cleanSelf.contains(cleanIncoming) || cleanIncoming.contains(cleanSelf))) {
                        continue
                    }
                }
            }

            
            
            
            
            
            val shortTriggers = listOf(
                Regex("""(?i)покупател[ьи]\s+[^\s]+\s+подтвердил"""),
                Regex("""(?i)buyer\s+[^\s]+\s+confirmed"""),
                Regex("""(?i)покупець\s+[^\s]+\s+підтвердив""")
            )
            val looksLikeConfirm = isConfirmEvent ||
                    (shortTriggers.any { it.containsMatchIn(chat.lastMessage) } &&
                            Regex("#[a-zA-Z0-9]+").containsMatchIn(chat.lastMessage))

            if (looksLikeConfirm) {
                val orderIdMatch = Regex("#([a-zA-Z0-9]+)").find(chat.lastMessage)
                val orderId = orderIdMatch?.groupValues?.get(1) ?: continue

                if (wasEventProcessed(chat.id, orderId, "confirm")) {
                    continue
                }

                val activeAccount = getActiveAccount()
                if (activeAccount != null) {
                    val buyerPrefix = "покупатель ${activeAccount.username.lowercase()}"
                    if (lastMsgLower.contains(buyerPrefix)) {
                        LogManager.addLogDebug("⏭️ Подтверждение заказа #$orderId — ты покупатель, пропускаем")
                        markEventAsProcessed(chat.id, orderId, "confirm")
                        continue
                    }
                }
                if (isMyPurchase(orderId, chat.lastMessage, null)) {
                    LogManager.addLogDebug("⏭️ Подтверждение заказа #$orderId — ты покупатель, пропускаем")
                    markEventAsProcessed(chat.id, orderId, "confirm")
                    continue
                }

                LogManager.addLog("✅ Обнаружено подтверждение заказа #$orderId от ${chat.username}")

                var hasReviewInChat = false
                try {
                    val history = getChatHistory(chat.id)
                    val reviewPhrases = listOf(
                        "написал отзыв к заказу #$orderId",
                        "has given feedback for order #$orderId",
                        "написав відгук до замовлення #$orderId"
                    )

                    for (msg in history.takeLast(20)) {
                        val msgLower = msg.text.lowercase()
                        if (reviewPhrases.any { msgLower.contains(it.lowercase()) }) {
                            hasReviewInChat = true
                            LogManager.addLog("📝 В истории найден отзыв к заказу #$orderId")
                            break
                        }
                    }
                } catch (e: Exception) {
                    LogManager.addLog("⚠️ Ошибка проверки истории: ${e.message}")
                }

                if (hasReviewInChat) {
                    LogManager.addLog("📝 Отзыв оставлен, проверяем автовозврат и ответ...")

                    val autoRefundSettings = getAutoRefundSettings()
                    if (autoRefundSettings.enabled) {
                        val refundCacheKey = "${orderId}_confirm_refund"
                        if (!wasEventProcessed(chat.id, refundCacheKey, "refund_done")) {
                            val orderDetails = getOrderDetails(orderId)
                            if (orderDetails != null && orderDetails.canRefund) {
                                val priceVal = orderDetails.price
                                    .replace(Regex("[^0-9,.]"), "")
                                    .replace(",", ".")
                                    .toDoubleOrNull() ?: 0.0
                                if (priceVal <= autoRefundSettings.maxPrice &&
                                    autoRefundSettings.triggerStars.contains(orderDetails.reviewRating)
                                ) {
                                    LogManager.addLog("💸 Авто-возврат при подтверждении (#$orderId, ${orderDetails.reviewRating}*, $priceVal)")
                                    val success = refundOrder(orderId)
                                    if (success) {
                                        markEventAsProcessed(chat.id, refundCacheKey, "refund_done")
                                        if (autoRefundSettings.sendMessage) {
                                            val refundMsg = FpPlaceholders.applyCombined(
                                                autoRefundSettings.messageText,
                                                chat,
                                                FpPlaceholders.OrderCtx(orderId = orderId, buyerUsername = chat.username)
                                            )
                                            sendWithOptionalImage(chat.id, refundMsg, autoRefundSettings.imageUri, autoRefundSettings.imageFirst)
                                            if (getReadMarkSettings().markAfterAutoRefund) markChatAsRead(chat.id)
                                        }
                                    }
                                } else {
                                    LogManager.addLog("ℹ️ Возврат при подтверждении не нужен (${orderDetails.reviewRating}*, $priceVal)")
                                    markEventAsProcessed(chat.id, refundCacheKey, "refund_done")
                                }
                            }
                        }
                    }

                    val (csrf, userId) = getCsrfAndId() ?: continue
                    handleReview(orderId, chat.username, csrf, userId)
                } else {
                    LogManager.addLog("💬 Отзыва нет, отправляем просьбу оставить отзыв...")

                    val finalText = FpPlaceholders.applyCombined(
                        settings.text,
                        chat,
                        FpPlaceholders.OrderCtx(
                            orderId = orderId,
                            buyerUsername = chat.username
                        )
                    )

                    sendWithOptionalImage(chat.id, finalText, settings.imageUri, settings.imageFirst)
                    if (getReadMarkSettings().markAfterOrderConfirm) markChatAsRead(chat.id)

                    
                    
                    
                    
                    
                    markChatGreeted(chat.id)
                }

                markEventAsProcessed(chat.id, orderId, "confirm")
                kotlinx.coroutines.delay(1500)
            }
        }
    }

    /**
     * Совпадает ли сообщение с командой автоответа.
     * Команды вида «!позвать», «/help» и команды с режимом вызова срабатывают только
     * в начале сообщения (иначе «скажи !позвать» тоже звонил продавцу). Обычные слова ищутся где угодно.
     */
    fun commandMatches(incoming: String, cmd: AutoResponseCommand): Boolean {
        val text = incoming.replace("\n", " ").trim()
        val trig = cmd.trigger.trim()
        if (trig.isEmpty() || text.isEmpty()) return false
        val t = if (cmd.caseSensitive) text else text.lowercase(Locale.getDefault())
        val g = if (cmd.caseSensitive) trig else trig.lowercase(Locale.getDefault())
        if (cmd.exactMatch) return t == g
        if (t == g) return true
        val startOnly = cmd.callMode || g.first() in "!/."
        return if (startOnly) {
            t.startsWith(g) && (t.length == g.length || !t[g.length].isLetterOrDigit())
        } else t.contains(g)
    }

    suspend fun sendWithOptionalImage(
        nodeId: String,
        text: String,
        imageUri: String?,
        imageFirst: Boolean
    ): Boolean {
        if (imageUri == null) {
            return if (text.isNotBlank()) sendMessage(nodeId, text) else false
        }

        lastOutgoingMessages[nodeId] = "__image__"
        persistOutgoing(context)
        val imgId = try {
            uploadImage(android.net.Uri.parse(imageUri))
        } catch (e: Exception) {
            LogManager.addLog("❌ Не удалось загрузить картинку: ${e.javaClass.simpleName} — ${e.message}")
            null
        }

        if (imgId == null && text.isBlank()) {
            LogManager.addLog("⛔ Картинка не загрузилась и текст пустой — сообщение не отправлено")
            return false
        }
        if (imgId == null) {
            LogManager.addLog("⚠️ Картинка не загрузилась — отправляю только текст")
        }

        return if (imageFirst) {
            var ok = false
            if (imgId != null) ok = sendMessage(nodeId, "", imgId)
            if (text.isNotBlank()) { kotlinx.coroutines.delay(600); ok = sendMessage(nodeId, text) || ok }
            ok
        } else {
            var ok = false
            if (text.isNotBlank()) ok = sendMessage(nodeId, text)
            if (imgId != null) { kotlinx.coroutines.delay(600); ok = sendMessage(nodeId, "", imgId) || ok }
            ok
        }
    }

    /**
     * Разбор ответа runner/ на chat_message. null — сообщение принято, иначе текст причины.
     * FunPay кладёт причину отказа в response.error («Вы пока что не можете писать в этот чат»,
     * «Слишком часто» и т.п.), а верхний error при этом false. Раньше это считалось успехом.
     */
    fun runnerSendError(body: String, httpCode: Int = 200): String? {
        val json = try { JSONObject(body) } catch (_: Exception) {
            return if (httpCode >= 400) "FunPay ответил HTTP $httpCode" else "FunPay ответил не JSON"
        }
        val respAny = json.opt("response")
        val respErr = (respAny as? JSONObject)?.optString("error")
            ?.trim()?.takeIf { it.isNotEmpty() && it != "null" && it != "false" && it != "0" }
            ?.let { if (it == "true" || it == "1") "FunPay не принял сообщение" else it }
        // вместо сообщения пришла ссылка: сессия недействительна
        val respUrl = (respAny as? JSONObject)?.optString("url")?.takeIf { it.isNotBlank() && it != "null" }
            ?.let { "FunPay просит войти заново" }
        // "error" в корне бывает и true, и числом 1 (отказ из-за csrf приходит как HTTP 400 и "error": 1)
        val topErrAny = json.opt("error")
        val topErrOn = when (topErrAny) {
            is Boolean -> topErrAny
            is Number -> topErrAny.toInt() != 0
            is String -> topErrAny.isNotBlank() && topErrAny != "0" && topErrAny != "false"
            else -> false
        }
        val topErr = if (topErrOn) json.optString("msg").ifBlank { "FunPay не принял сообщение" } else null
        val noResponse = json.has("response") && (respAny == null || respAny == JSONObject.NULL || respAny == false)
        val httpErr = if (httpCode >= 400) "FunPay ответил HTTP $httpCode" else null
        return respErr ?: respUrl ?: topErr ?: httpErr ?: if (noResponse) "FunPay не принял сообщение" else null
    }

    /** Причина последней неудачной отправки (текст от FunPay), null если всё ушло. */
    @Volatile var lastSendError: String? = null
    /** Последняя отправка могла дойти (5xx, тайм-аут, обрыв), а проверить по чату не удалось. */
    @Volatile var lastSendMaybeSent: Boolean = false
    /** Последняя неудача случилась до отправки (нет связи или входа): повтор позже безопасен. */
    @Volatile var lastSendRetryable: Boolean = false

    private enum class SendResult { OK, FAILED, CSRF, UNKNOWN }

    suspend fun sendMessage(nodeId: String, text: String, imageId: String? = null): Boolean {
        lastSendMaybeSent = false
        lastSendRetryable = false
        var r = sendMessageOnce(nodeId, text, imageId)
        if (r == SendResult.CSRF) {
            // отказ из-за csrf: запрос не выполнялся, берём свежий csrf и пробуем ещё раз
            cachedCsrf = null
            r = sendMessageOnce(nodeId, text, imageId)
        }
        if (r == SendResult.UNKNOWN) {
            // 5xx, тайм-аут или обрыв: сообщение могло уйти. Повторяем, только если его точно нет в чате.
            val arrived = if (imageId == null && text.isNotBlank()) messageArrived(nodeId, text) else null
            when (arrived) {
                true -> { lastSendError = null; return true }
                false -> {
                    r = sendMessageOnce(nodeId, text, imageId)
                    if (r == SendResult.UNKNOWN) { lastSendMaybeSent = true; return false }
                }
                null -> {
                    lastSendMaybeSent = true
                    lastSendError = "Не удалось узнать, дошло ли сообщение. Повторно не отправляю"
                    LogManager.addLog("⚠️ $nodeId: ${lastSendError}")
                    return false
                }
            }
        }
        return r == SendResult.OK
    }

    /** Есть ли наше сообщение среди последних в чате: true/false, null если проверить не удалось. */
    private suspend fun messageArrived(nodeId: String, text: String): Boolean? = withContext(Dispatchers.IO) {
        try {
            val want = FptMark.strip(text).replace(Regex("\\s+"), " ").trim().lowercase().take(120)
            if (want.isEmpty()) return@withContext null
            val resp = api.getChatHistory(
                url = "https://funpay.com/chat/history?node=$nodeId&last_message=999999999999999999",
                cookie = getCookieString(), userAgent = userAgent, xRequestedWith = "XMLHttpRequest"
            )
            if (!resp.isSuccessful) return@withContext null
            val body = readBodySilent(resp)
            val msgs = JSONObject(body).optJSONObject("chat")?.optJSONArray("messages") ?: return@withContext null
            val me = cachedCsrf?.second
            for (i in maxOf(0, msgs.length() - 15) until msgs.length()) {
                val m = msgs.optJSONObject(i) ?: continue
                if (me != null && m.optString("author") != me) continue
                val t = Jsoup.parse(m.optString("html")).text().let { FptMark.strip(it) }
                    .replace(Regex("\\s+"), " ").trim().lowercase()
                if (t.contains(want)) return@withContext true
            }
            false
        } catch (_: Exception) { null }
    }

    private suspend fun sendMessageOnce(nodeId: String, text: String, imageId: String? = null): SendResult {
        val appData = getCsrfAndId() ?: run {
            lastSendError = "Нет связи с FunPay или слетел вход в аккаунт"
            lastSendRetryable = true
            return SendResult.FAILED
        }
        val (csrf, _) = appData
        return try {
            LogManager.addLog("📤 Отправка ($nodeId): '${if(imageId != null) "IMAGE $imageId" else text}'")
            val requestJson = JSONObject()
            requestJson.put("action", "chat_message")
            val dataJson = JSONObject()
            dataJson.put("node", nodeId)
            dataJson.put("last_message", -1)

            if (imageId != null) {
                dataJson.put("image_id", imageId)
                dataJson.put("content", "")
            } else {
                dataJson.put("content", text)
            }

            requestJson.put("data", dataJson)

            val resp = api.runnerSend(
                cookie = getCookieString(), userAgent = userAgent, request = requestJson.toString(), csrfToken = csrf, objects = "[]"
            )
            updateSession(resp)
            val code = resp.code()
            val body = readBodySilent(resp)
            // 5xx: запрос мог выполниться; не JSON при 200: непонятно, ушло ли
            if (code >= 500 || (code in 200..299 && runCatching { JSONObject(body) }.isFailure)) {
                lastSendError = "FunPay ответил ${if (code >= 500) "HTTP $code" else "не JSON"}"
                LogManager.addLog("⚠️ Сообщение ($nodeId): $lastSendError, проверяю чат")
                return SendResult.UNKNOWN
            }
            if (code == 429) {
                lastSendError = "FunPay просит подождать (429)"
                lastSendRetryable = true
                return SendResult.FAILED
            }
            val errText = runnerSendError(body, code)
            lastSendError = errText
            if (errText != null) {
                LogManager.addLog("❌ Сообщение не отправлено ($nodeId): $errText")
                val csrfRefused = code == 400 || Regex("csrf|обнов|refresh|оновіть", RegexOption.IGNORE_CASE).containsMatchIn(errText)
                return if (csrfRefused) SendResult.CSRF else SendResult.FAILED
            }
            if (text.isNotEmpty()) {
                lastOutgoingMessages[nodeId] = FptMark.strip(text).trim()
                persistOutgoing(context)
            }
            SendResult.OK
        } catch (e: java.io.IOException) {
            // тайм-аут или обрыв: запрос мог дойти до FunPay
            LogManager.addLog("⚠️ Ошибка связи при отправке ($nodeId): ${e.message}")
            lastSendError = "Нет связи: ${e.message ?: "обрыв"}"
            SendResult.UNKNOWN
        } catch (e: Exception) {
            LogManager.addLog("❌ Ошибка отправки: ${e.message}")
            lastSendError = "Не удалось отправить: ${e.message ?: "ошибка"}"
            SendResult.FAILED
        }
    }


    suspend fun rewriteMessage(
        text: String,
        contextHistory: String,
        chat: ChatItem? = null,
        orderCtx: FpPlaceholders.OrderCtx? = null
    ): String? {
        return try {
            val perms = getAiVarPermissions()
            val systemPrompt = "You are a text editing model. Follow user instructions precisely."

            val contextBlock = buildString {
                if (perms.allowChatHistory && contextHistory.isNotBlank()) {
                    append("\n--- ИСТОРИЯ ПЕРЕПИСКИ ---\n")
                    append(contextHistory)
                    append("\n--- КОНЕЦ ИСТОРИИ ---\n")
                }
                if (perms.allowUsername && chat != null) append("\nИмя покупателя: ${chat.username}")
                if (perms.allowChatId && chat != null) append("\nID чата: ${chat.id}")
                if (perms.allowOrderId && orderCtx?.orderId != null) append("\nID заказа: ${orderCtx.orderId}")
                if (perms.allowLotName && orderCtx?.lotName != null) append("\nЛот: ${orderCtx.lotName}")
                if (perms.allowMessageText && chat != null) append("\nПоследнее сообщение покупателя: ${chat.lastMessage}")
            }

            val combinedUserPrompt = """
                    Ты — ИИ-ассистент, который помогает продавцу на FunPay. Твоя задача — переписать его черновик сообщения, сохранив основной смысл, но сделав его вежливым, профессиональным и четким.

                    --- ОСНОВНЫЕ ПРАВИЛА ---
                    1.  СОХРАНЯЙ СМЫСЛ: Твой ответ должен передавать ТОТ ЖЕ САМЫЙ смысл, что и черновик продавца. Не добавляй новые идеи, вопросы или предложения от себя.
                    2.  БУДЬ КРАТОК: Ответ должен быть настолько же коротким, насколько позволяет исходное сообщение. Не пиши длинные тексты, если черновик короткий.
                    3.  ДЕЙСТВУЙ ОТ ЛИЦА ПРОДАВЦА: Всегда пиши от имени продавца.
                    4.  УЧИТЫВАЙ КОНТЕКСТ: Изучи историю переписки, чтобы твой ответ был уместен.
                    5.  СТИЛЬ: Используй вежливый, но уверенный тон.
                    6.  НИКАКИХ ЛИШНИХ СЛОВ: Не добавляй стандартные фразы вроде "Здравствуйте", если их не было в исходном черновике или они неуместны.
                    7.  ТОЛЬКО ТЕКСТ: Твой итоговый ответ — это ТОЛЬКО готовый текст сообщения. Без кавычек, заголовков (типа "Вот ваш текст") или объяснений.
                    $contextBlock

                    ЧЕРНОВИК МОЕГО СООБЩЕНИЯ (от продавца): "$text"

                    ПЕРЕПИШИ МОЙ ЧЕРНОВИК, СТРОГО СЛЕДУЯ ВСЕМ ПРАВИЛАМ.
                    ГОТОВЫЙ ТЕКСТ:
                    """.trimIndent()

            val messages = JSONArray()
            val sysMsg = JSONObject().put("role", "system").put("content", systemPrompt)
            val userMsg = JSONObject().put("role", "user").put("content", combinedUserPrompt)
            messages.put(sysMsg)
            messages.put(userMsg)

            val payload = JSONObject()
            payload.put("messages", messages)
            payload.put("modelName", "ChatGPT 4o")
            payload.put("currentPagePath", "/chatgpt-4o")

            val body = payload.toString().toRequestBody("application/json".toMediaTypeOrNull())


            val response = api.rewriteText(
                auth = "Bearer fptoolsdim",
                body = body
            )

            if (response.isSuccessful) {
                val jsonStr = response.body()?.string() ?: return null
                val json = JSONObject(jsonStr)
                return json.optString("response", json.optString("result")).trim()
            } else {
                LogManager.addLog("❌ Ошибка AI: ${response.code()}")
                null
            }
        } catch (e: Exception) {
            LogManager.addLog("❌ Ошибка AI запроса: ${e.message}")
            null
        }
    }


    /** Состояние автоподнятия — отдельно для каждого аккаунта (раньше было общим). */
    fun raisePrefs(): android.content.SharedPreferences {
        val id = getActiveAccount()?.id ?: "default"
        return context.getSharedPreferences("raise_state_$id", Context.MODE_PRIVATE)
    }

    private fun isWaitMessage(msg: String?): Boolean {
        if (msg.isNullOrBlank()) return false
        return listOf("Подождите", "Please wait", "Зачекайте", "Почекайте").any { msg.contains(it, ignoreCase = true) }
    }

    /**
     * Автоподнятие. Логика как в FunPay Cardinal (Account.raise_lots):
     * для каждой игры ОДИН запрос lots/raise с game_id, node_id и всеми node_ids[].
     */
    suspend fun raiseAllLots() {
        if (!getSetting("raise_enabled")) return
        // сервис и плагины могут позвать поднятие почти одновременно: второй вызов ждёт первый
        raiseMutex.withLock { raiseAllLotsLocked() }
    }

    private val raiseMutex = kotlinx.coroutines.sync.Mutex()

    private suspend fun raiseAllLotsLocked() {

        val rp = raisePrefs()
        val smartMode = isSmartRaiseEnabled()
        val lastRun = rp.getLong("last_raise_time", 0)
        val multiplier = getDelayMultiplier()
        val baseInterval = getRaiseInterval()
        val fixedInterval = (baseInterval * multiplier).toLong() * 60 * 1000L
        val now = System.currentTimeMillis()
        // после сбоя (профиль не загрузился, сеть) ждём растущую паузу в любом режиме
        if (now < rp.getLong("raise_error_until", 0L)) return

        if (!smartMode) {
            if (now - lastRun < fixedInterval) return
        } else {
            if (now - lastRun < 20_000L) return
            val minNextAt = SmartRaise.minNextAt(rp)
            if (minNextAt != null && now < minNextAt) return
            // сроков нет совсем (нечего поднимать): профиль перечитываем не чаще раза в 30 минут
            if (minNextAt == null && lastRun > 0 && now - lastRun < 30 * 60_000L) return
            // после сетевой ошибки поднятия ждём 5 минут, а не повторяем каждые 20 секунд
            if (now < rp.getLong("raise_error_until", 0L)) return
        }
        // бан или нерабочий ключ: ничего не загружаем, даже главную
        if (isAccountPaused()) return
        rp.edit().putLong("last_raise_time", now).apply()

        try {
            val authData = getCsrfAndId() ?: return
            val userId = authData.second
            updateGameData()

            val profileResponse = api.getUserProfile(userId, getCookieString(), userAgent)
            updateSession(profileResponse)
            val html = readBodySilent(profileResponse)
            // 429/5xx: профиль не загрузился. Сроки поднятия не трогаем, повтор с растущей паузой.
            if (!profileResponse.isSuccessful || profileResponse.raw().request.url.encodedPath.contains("/account/")) {
                val fails = rp.getInt("raise_fail_count", 0) + 1
                rp.edit().putInt("raise_fail_count", fails)
                    .putLong("raise_error_until", System.currentTimeMillis() + minOf(5 * 60_000L shl minOf(fails - 1, 4), 2 * 3600_000L)).apply()
                LogManager.addLog("⚠️ Поднятие: профиль ответил HTTP ${profileResponse.code()}, повторю позже")
                return
            }
            rp.edit().putInt("raise_fail_count", 0).apply()

            if (isCloudflare(html)) {
                LogManager.addLog("⛔ CF Block (Profile)")
                return
            }

            val doc = Jsoup.parse(html)
            var chipsCount = 0
            // gameId → (nodeIds, название игры)
            val games = linkedMapOf<Int, Pair<MutableList<Int>, String>>()
            for (div in doc.select("div.offer-list-title-container")) {
                val link = div.select("h3 a").attr("href")
                if (link.isBlank()) continue
                if (link.contains("/chips/")) { chipsCount++; continue }
                val nodeId = Regex("""/lots/(\d+)""").find(link)?.groupValues?.get(1)?.toIntOrNull() ?: continue
                // игра по каталогу: у вариантов игры свои game_id (на странице у всех вариантов id первого)
                var gameId = nodeToGameMap[nodeId]
                if (gameId == null) {
                    updateGameData(force = true)
                    gameId = nodeToGameMap[nodeId]
                }
                if (gameId == null) {
                    LogManager.addLogDebug("⚠️ Поднятие: не найдена игра для раздела $nodeId")
                    continue
                }
                val title = div.select("h3 a").text().trim()
                val entry = games.getOrPut(gameId) { mutableListOf<Int>() to title }
                if (nodeId !in entry.first) entry.first.add(nodeId)
            }

            if (chipsCount > 0) LogManager.addLogDebug("ℹ️ Поднятие: валюта ($chipsCount) не поднимается, у FunPay для неё нет поднятия")
            SmartRaise.retainOnly(rp, games.keys)
            var raisedCount = 0
            var skippedCooldown = 0

            for ((gameId, entry) in games) {
                val nodeIds = entry.first
                val title = entry.second
                if (nodeIds.isEmpty()) continue
                // и в ручном режиме не стучимся в игру, у которой не истёк wait FunPay
                if (SmartRaise.isCoolingDown(rp, gameId)) {
                    skippedCooldown++
                    continue
                }

                var resp = api.raiseLotCommit(
                    cookie = getCookieString(), userAgent = userAgent,
                    gameId = gameId, nodeId = nodeIds.first(), nodeIds = nodeIds
                )
                var body = readBodySilent(resp)
                if (resp.code() == 428) {
                    LogManager.addLog("⛔ Поднятие ($title): FunPay требует golden_seal (HTTP 428). Перезайдите в аккаунт через сайт.")
                    SmartRaise.setCooldown(rp, gameId, 600L)
                    continue
                }
                // перегрузка или лимит FunPay: повторяем позже, а не каждые 20 секунд
                if (resp.code() == 403 || resp.code() == 429 || resp.code() >= 500) {
                    // без wait откладываем минимум на 5 минут при сбое сервера и на 20 при отказе
                    val w = (try { JSONObject(body).optLong("wait", 0L) } catch (_: Exception) { 0L })
                        .takeIf { it > 0 } ?: if (resp.code() >= 500) 300L else 1200L
                    SmartRaise.setCooldown(rp, gameId, w)
                    LogManager.addLog("⚠️ Поднятие ($title): FunPay ответил ${resp.code()}, повторю через ${w / 60} мин")
                    continue
                }
                var json = try { JSONObject(body) } catch (_: Exception) { null }
                if (json == null) {
                    SmartRaise.setCooldown(rp, gameId, 600L)
                    LogManager.addLog("❌ Поднятие ($title): неожиданный ответ HTTP ${resp.code()}")
                    continue
                }

                // FunPay просит выбрать разделы: берём все, что он предлагает (как в расширении)
                if (json.has("modal")) {
                    fun checkboxes(m: String) = Regex("""<input[^>]*type="checkbox"[^>]*value="(\d+)"""")
                        .findAll(m).mapNotNull { it.groupValues[1].toIntOrNull() }.toList()
                    var ids = checkboxes(json.optString("modal"))
                    if (ids.isEmpty()) {
                        val init = api.raiseLotInitial(cookie = getCookieString(), userAgent = userAgent, gameId = gameId, nodeId = nodeIds.first())
                        ids = checkboxes((try { JSONObject(readBodySilent(init)) } catch (_: Exception) { JSONObject() }).optString("modal"))
                    }
                    if (ids.isEmpty()) ids = nodeIds
                    delay(800)
                    resp = api.raiseLotCommit(
                        cookie = getCookieString(), userAgent = userAgent,
                        gameId = gameId, nodeId = ids.first(), nodeIds = ids
                    )
                    body = readBodySilent(resp)
                    json = try { JSONObject(body) } catch (_: Exception) { JSONObject() }
                }

                val j = json ?: JSONObject()
                val msg = j.optString("msg").trim()
                val waitField = j.optLong("wait", 0L)
                val isError = j.optBoolean("error", false) || j.optInt("error", 0) != 0
                val askUrl = j.optString("url").trim()
                // время из ответа: поле wait или текст "Подождите 2 часа." (без слов о времени считаем, что его нет)
                val hasTime = Regex("секунд|минут|хвилин|час|годин|second|minute|hour", RegexOption.IGNORE_CASE).containsMatchIn(msg)
                val waitSec = if (waitField > 0) waitField else if (hasTime) SmartRaise.parseWaitSeconds(msg) else 0L
                when {
                    // поднято только если нет ошибки и FunPay не отправляет на другую страницу
                    !isError && askUrl.isEmpty() -> {
                        raisedCount++
                        SmartRaise.setCooldown(rp, gameId, if (waitField > 0) waitField else 3600L)
                        LogManager.addLog("⬆️ Подняты лоты: $title")
                    }
                    askUrl.isNotEmpty() -> {
                        SmartRaise.setCooldown(rp, gameId, if (waitField > 0) waitField else 3600L)
                        LogManager.addLog("⚠️ Поднятие ($title): FunPay просит открыть страницу $askUrl")
                    }
                    isWaitMessage(msg) || waitSec > 0 -> {
                        SmartRaise.setCooldown(rp, gameId, waitSec.coerceAtLeast(60L))
                        LogManager.addLogDebug("⏳ $title: $msg")
                        skippedCooldown++
                    }
                    else -> {
                        SmartRaise.setCooldown(rp, gameId, if (waitField > 0) waitField else 1200L)
                        LogManager.addLog("❌ Поднятие ($title): ${msg.ifBlank { body.take(150) }}")
                    }
                }
                delay(1000)
            }

            if (raisedCount > 0) LogManager.addLog("🏁 Поднято категорий: $raisedCount" +
                    if (skippedCooldown > 0) " (на КД: $skippedCooldown)" else "")
        } catch (e: Exception) {
            LogManager.addLog("❌ Поднятие: ${e.message}")
            rp.edit().putLong("raise_error_until", System.currentTimeMillis() + 5 * 60_000L).apply()
        }
    }


    suspend fun getChats(): List<ChatItem> {
        return try {
            val authData = getCsrfAndId()
            if (authData == null) {
                return emptyList()
            }

            val (csrf, userId) = authData
            // после сбоя runner ждём растущую паузу (от 5 с до 5 минут) и отдаём сохранённый список
            if (System.currentTimeMillis() < runnerFailUntil) return if (chatsUserId == userId) lastChatList else emptyList()
            // сервис и экран: один опрос. Если список получили только что, второй запрос не шлём.
            chatsMutex.lock()
            try {
              if (chatsUserId == userId && System.currentTimeMillis() - chatsFetchedAt < 2500L) return lastChatList
              run {
                try {
                    // Тег из прошлого ответа: если список чатов не менялся, FunPay не присылает его
                    // заново, и мы берём сохранённый. Раз в 10 минут на всякий случай берём целиком.
                    val now0 = System.currentTimeMillis()
                    val full = chatsHtml == null || chatsUserId != userId || now0 - chatsFullAt > 10 * 60_000L
                    val tagToSend = if (full) "" else chatsTag
                    if (eventsUserId != userId) {
                        eventsUserId = userId; eventsTag = ""; eventsPending = null; eventsDead = false; eventsFails = 0; eventsRetryAt = 0L
                    }
                    // events: при старте пустой тег, дальше тег из последнего дочитанного чтения ленты
                    val eventsObj = if (eventsDead) "" else ",{\"type\":\"events\",\"id\":\"$userId\",\"tag\":\"$eventsTag\"}"
                    val objects = "[{\"type\":\"chat_bookmarks\",\"id\":\"$userId\",\"tag\":\"$tagToSend\",\"data\":false}$eventsObj]"

                    val response = withContext(Dispatchers.IO) {
                        api.runnerGet(
                            cookie = getCookieString(),
                            userAgent = userAgent,
                            objects = objects,
                            request = "false",
                            csrfToken = csrf
                        )
                    }

                    updateSession(response)
                    val jsonStr = readBodySilent(response)
                    if (response.code() == 429 || response.code() >= 500) {
                        runnerFailed("HTTP ${response.code()}")
                        return if (chatsUserId == userId) lastChatList else emptyList()
                    }

                    if (jsonStr.contains("account-blocked-box")) {
                        val doc = Jsoup.parse(jsonStr)
                        val reason = doc.select(".account-blocked-box p").joinToString("\n\n") { it.text() }
                        banInfo.value = BanInfo(reason.ifBlank { "Аккаунт заблокирован администрацией FunPay." })
                        return emptyList()
                    } else {
                        banInfo.value = null
                    }

                    if (jsonStr.isEmpty() || jsonStr == "null") {
                        runnerFailed("пустой ответ")
                        return if (chatsUserId == userId) lastChatList else emptyList()
                    }

                    val json = JSONObject(jsonStr)

                    val errAny = json.opt("error")
                    val errOn = (errAny is Boolean && errAny) || (errAny is Number && errAny.toInt() != 0)
                    if (errOn || response.code() >= 400) {
                        LogManager.addLog("❌ Runner вернул ошибку: ${json.optString("msg", "HTTP ${response.code()}")}")
                        // csrf сбрасываем только при отказе из-за csrf (HTTP 400)
                        if (response.code() == 400) cachedCsrf = null
                        runnerFailed("error")
                        return if (chatsUserId == userId) lastChatList else emptyList()
                    }

                    val objectsArray = json.optJSONArray("objects") ?: org.json.JSONArray()
                    val list = mutableListOf<ChatItem>()

                    var freshHtml: String? = null
                    var freshTag: String? = null
                    var unavailable = false
                    for (i in 0 until objectsArray.length()) {
                        val obj = objectsArray.optJSONObject(i) ?: continue
                        if (obj.optString("type") == "events" && obj.optString("id") == userId) {
                            when (obj.opt("data")) {
                                // лента недоступна в этой сессии: больше не запрашиваем, вход перепроверится
                                false -> { eventsDead = true; eventsTag = ""; eventsPending = null; cachedCsrf = null }
                                // есть новые события; пока прошлое чтение не закончено, тег не трогаем
                                true -> if (eventsPending == null) eventsPending = obj.optString("tag")
                            }
                        }
                        if (obj.optString("type") == "chat_bookmarks" && obj.optString("id") == userId) {
                            val d = obj.opt("data")
                            if (d is JSONObject) { freshHtml = d.optString("html"); freshTag = obj.optString("tag") }
                            else unavailable = true
                        }
                    }
                    if (unavailable) {
                        // список недоступен в этой сессии: сбрасываем и перепроверяем вход
                        chatsHtml = null; chatsTag = ""
                        cachedCsrf = null
                        return emptyList()
                    }
                    val htmlToUse = freshHtml ?: (if (chatsUserId == userId) chatsHtml else null) ?: return emptyList()
                    run {
                        run {
                            val html = htmlToUse
                            val doc = Jsoup.parse(html)

                            doc.select("a.contact-item").forEach { item ->
                                var photoUrl = "https://funpay.com/img/layout/avatar.png"
                                val style = item.select("div.avatar-photo").attr("style")

                                if (style.contains("url(")) {
                                    photoUrl = style.substringAfter("url(").substringBefore(")").replace("\"", "").replace("'", "")
                                    if (photoUrl.startsWith("/")) photoUrl = "https://funpay.com$photoUrl"
                                }

                                val chatId = item.attr("data-id")
                                // Метку FunPay Tools в превью не показываем и не сравниваем
                                val lastMsgText = FptMark.strip(item.select("div.contact-item-message").text())
                                var isUnread = item.hasClass("unread")


                                val lastSent = lastOutgoingMessages[chatId]
                                if (lastSent != null && lastSent != "__image__" && isOwnPreview(lastMsgText, lastSent)) {
                                    isUnread = false
                                }

                                list.add(ChatItem(
                                    id = chatId,
                                    username = item.select("div.media-user-name").text(),
                                    lastMessage = lastMsgText,
                                    isUnread = isUnread,
                                    avatarUrl = photoUrl,
                                    date = item.select("div.contact-item-time").text(),
                                    nodeMsg = item.attr("data-node-msg").toLongOrNull(),
                                    nodeName = item.attr("data-name").takeIf { it.isNotBlank() }
                                ))
                            }
                        }
                    }

                    chatsHtml = htmlToUse
                    if (freshTag != null) chatsTag = freshTag ?: ""
                    chatsUserId = userId
                    if (full && freshHtml != null) chatsFullAt = now0
                    runnerFailCount = 0; runnerFailUntil = 0L
                    lastChatList = list
                    chatsFetchedAt = System.currentTimeMillis()
                    return list

                } catch (e: Exception) {
                    runnerFailed(e.message ?: e.javaClass.simpleName)
                }
            } } finally { chatsMutex.unlock() }

            if (chatsUserId == userId) lastChatList else emptyList()

        } catch (e: Exception) {
            e.printStackTrace()
            emptyList()
        }
    }

    suspend fun getChatHistory(chatId: String): List<MessageItem> = withContext(Dispatchers.IO) {
        val authData = getCsrfAndId() ?: return@withContext emptyList()
        val (_, myUserId) = authData

        try {
            val url = "https://funpay.com/chat/?node=$chatId"
            val response = api.getChatPage(url, getCookieString(), userAgent)
            updateSession(response)
            val html = readBodySilent(response)

            if (html.isEmpty()) return@withContext emptyList()

            val doc = Jsoup.parse(html)
            val messageElements = doc.select(".chat-message-list .chat-msg-item")
            // имя чата (users-1-2) нужно, чтобы дальше получать новые сообщения через runner
            doc.selectFirst(".chat[data-name]")?.attr("data-name")?.takeIf { it.isNotBlank() }?.let {
                chatNodeNames[chatId] = it
                chatNodeTags.remove(it)
            }

            val resultList = mutableListOf<MessageItem>()
            var currentAuthor = "Unknown"
            var currentAuthorId = ""
            var currentTime = ""
            var currentAvatarUrl: String? = null

            for (itemDiv in messageElements) {
                val idStr = itemDiv.attr("id").removePrefix("message-")
                if (idStr.isEmpty()) continue

                val authorLink = itemDiv.selectFirst(".chat-msg-author-link")
                
                
                val avatarInItem = itemDiv.selectFirst(".media-left .avatar-photo img")
                if (avatarInItem != null) {
                    var src = avatarInItem.attr("src")
                    if (src.isNotEmpty()) {
                        if (src.startsWith("/")) src = "https://funpay.com$src"
                        currentAvatarUrl = src
                    }
                }

                if (authorLink != null) {
                    currentAuthor = authorLink.text().trim()
                    currentAuthorId = authorLink.attr("href").substringAfter("/users/").substringBefore("/").trim()
                } else {
                    val mediaUserName = itemDiv.selectFirst(".media-user-name")
                    if (mediaUserName != null) {
                        val textName = mediaUserName.ownText().trim()
                        if (textName.isNotEmpty()) {
                            currentAuthor = textName
                            currentAuthorId = "0"
                        }
                    }
                }

                val dateEl = itemDiv.selectFirst(".chat-msg-date")
                if (dateEl != null) {
                    currentTime = dateEl.attr("title").ifEmpty { dateEl.text() }
                }

                val textEl = itemDiv.selectFirst(".chat-msg-text")
                val text = if (textEl != null) {
                    
                    textEl.wholeText().trim('\n', '\r', ' ')
                } else {
                    ""
                }

                var imageUrl: String? = null
                val imgLink = itemDiv.selectFirst(".chat-img-link")
                if (imgLink != null) {
                    imageUrl = imgLink.attr("href")
                    if (imageUrl.startsWith("/")) imageUrl = "https://funpay.com$imageUrl"
                }

                val badge = itemDiv.selectFirst(".chat-msg-author-label")?.text()

                val isMe = (currentAuthorId == myUserId)
                // Метка FunPay Tools: запоминаем собеседника и убираем невидимые символы из текста
                if (!isMe && FptMark.has(text)) FptMark.markUser(currentAuthorId)

                if (text.isNotEmpty() || imageUrl != null) {
                    resultList.add(MessageItem(
                        id = idStr,
                        author = currentAuthor,
                        text = FptMark.strip(text),
                        isMe = isMe,
                        time = currentTime,
                        imageUrl = imageUrl,
                        badge = badge,
                        authorId = currentAuthorId.ifBlank { null },
                        authorAvatarUrl = currentAvatarUrl
                    ))
                }
            }

            return@withContext resultList
        } catch (e: Exception) {
            e.printStackTrace()
            return@withContext emptyList()
        }
    }

    private val chatNodeNames = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val chatNodeTags = java.util.concurrent.ConcurrentHashMap<String, String>()

    /**
     * Новые сообщения открытого чата через runner (объект chat_node с именем чата, тегом из прошлого
     * ответа и last_message), без загрузки всей страницы чата каждые 3 секунды.
     * Пустой список: новых нет. null: runner этот чат не отдаёт, нужно загрузить страницу.
     */
    suspend fun pollChatNode(chatId: String, last: MessageItem?): List<MessageItem>? = withContext(Dispatchers.IO) {
        val (csrf, myUserId) = getCsrfAndId() ?: return@withContext emptyList()
        val name = if (!chatId.all { it.isDigit() }) chatId else chatNodeNames[chatId] ?: return@withContext null
        val lastId = last?.id?.toLongOrNull() ?: 0L
        val tag = chatNodeTags[name] ?: ""
        try {
            val obj = JSONObject().put("type", "chat_node").put("id", name).put("tag", tag)
                .put("data", JSONObject().put("node", name).put("last_message", lastId).put("content", ""))
            val resp = api.runnerGet(cookie = getCookieString(), userAgent = userAgent,
                objects = org.json.JSONArray().put(obj).toString(), request = "false", csrfToken = csrf)
            updateSession(resp)
            if (!resp.isSuccessful) return@withContext emptyList()
            val arr = JSONObject(readBodySilent(resp)).optJSONArray("objects") ?: return@withContext emptyList()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                if (o.optString("type") != "chat_node" || o.optString("id") != name) continue
                val d = o.opt("data")
                if (d !is JSONObject) { chatNodeTags.remove(name); return@withContext null }
                chatNodeTags[name] = o.optString("tag")
                val msgs = d.optJSONArray("messages") ?: return@withContext emptyList()
                return@withContext parseHistoryFragments(msgs, myUserId, last).filter { (it.id.toLongOrNull() ?: 0L) > lastId }
            }
            emptyList()
        } catch (_: Exception) { emptyList() }
    }

    /** Разбор сообщений из JSON (history и runner): автор берётся из шапки или из прошлого сообщения. */
    private fun parseHistoryFragments(arr: org.json.JSONArray, myUserId: String, prev: MessageItem?): List<MessageItem> {
        val out = mutableListOf<MessageItem>()
        var author = prev?.author ?: "Unknown"
        var authorId = prev?.authorId ?: ""
        var time = prev?.time ?: ""
        var avatar = prev?.authorAvatarUrl
        for (i in 0 until arr.length()) {
            val m = arr.optJSONObject(i) ?: continue
            val item = Jsoup.parseBodyFragment(m.optString("html")).selectFirst(".chat-msg-item") ?: continue
            val id = item.attr("id").removePrefix("message-").ifEmpty { m.optString("id") }
            item.selectFirst(".media-left .avatar-photo img")?.attr("src")?.takeIf { it.isNotEmpty() }?.let {
                avatar = if (it.startsWith("/")) "https://funpay.com$it" else it
            }
            val link = item.selectFirst(".chat-msg-author-link")
            val rawAuthor = m.optString("author")
            if (link != null) {
                author = link.text().trim()
                authorId = link.attr("href").substringAfter("/users/").substringBefore("/").trim()
            } else if (rawAuthor.isNotEmpty() && rawAuthor != "0") {
                authorId = rawAuthor
            } else item.selectFirst(".media-user-name")?.ownText()?.trim()?.takeIf { it.isNotEmpty() }?.let {
                author = it; authorId = "0"
            }
            item.selectFirst(".chat-msg-date")?.let { time = it.attr("title").ifEmpty { it.text() } }
            val textEl = item.selectFirst(".chat-msg-text")
            val text = textEl?.let {
                val withBreaks = it.html().replace("(?i)<br[^>]*>".toRegex(), "\n").replace("(?i)</p>".toRegex(), "\n")
                org.jsoup.Jsoup.clean(withBreaks, org.jsoup.safety.Safelist.none()).trim()
            } ?: ""
            val img = item.selectFirst(".chat-img-link")?.attr("href")?.let { if (it.startsWith("/")) "https://funpay.com$it" else it }
            val isMe = authorId == myUserId
            if (!isMe && FptMark.has(text)) FptMark.markUser(authorId)
            if (text.isNotEmpty() || img != null) out.add(MessageItem(
                id = id, author = author, text = FptMark.strip(text), isMe = isMe, time = time, imageUrl = img,
                badge = item.selectFirst(".chat-msg-author-label")?.text(), authorId = authorId.ifBlank { null }, authorAvatarUrl = avatar
            ))
        }
        return out
    }

    suspend fun fetchOlderMessages(chatId: String, beforeMessageId: String): List<MessageItem> = withContext(Dispatchers.IO) {
        val authData = getCsrfAndId() ?: return@withContext emptyList()
        val (_, myUserId) = authData

        var nodeName = chatId
        if (!chatId.startsWith("users-")) {
            try {
                val url = "https://funpay.com/chat/history?node=$chatId&last_message=0"
                val resp = api.getChatHistory(url, getCookieString(), userAgent, "XMLHttpRequest")
                val jsonStr = readBodySilent(resp)
                if (jsonStr.isNotEmpty()) {
                    val json = JSONObject(jsonStr)
                    val correctName = json.optJSONObject("chat")?.optJSONObject("node")?.optString("name")
                    if (!correctName.isNullOrEmpty() && correctName.startsWith("users-")) {
                        nodeName = correctName
                    }
                }
            } catch (e: Exception) { }
        }

        try {
            val url = "https://funpay.com/chat/history?node=$nodeName&last_message=$beforeMessageId"
            val response = api.getChatHistory(url, getCookieString(), userAgent, "XMLHttpRequest")
            updateSession(response)
            val jsonStr = readBodySilent(response)

            if (jsonStr.isEmpty() || jsonStr == "null") return@withContext emptyList()

            val json = JSONObject(jsonStr)
            if (json.optBoolean("error", false)) return@withContext emptyList()

            val messagesArray = json.optJSONObject("chat")?.optJSONArray("messages") ?: return@withContext emptyList()

            val resultList = mutableListOf<MessageItem>()
            var currentAuthor = "Unknown"
            var currentAuthorId = ""
            var currentTime = ""
            var currentAvatarUrl: String? = null

            for (i in 0 until messagesArray.length()) {
                val msgObj = messagesArray.getJSONObject(i)
                val html = msgObj.optString("html")
                val rawAuthorId = msgObj.optString("author")

                val doc = Jsoup.parseBodyFragment(html)
                val itemDiv = doc.selectFirst(".chat-msg-item") ?: continue

                val idStr = itemDiv.attr("id").removePrefix("message-").ifEmpty { msgObj.optString("id") }

                val authorLink = itemDiv.selectFirst(".chat-msg-author-link")
                val avatarInItem = itemDiv.selectFirst(".media-left .avatar-photo img")
                if (avatarInItem != null) {
                    var src = avatarInItem.attr("src")
                    if (src.isNotEmpty()) {
                        if (src.startsWith("/")) src = "https://funpay.com$src"
                        currentAvatarUrl = src
                    }
                }

                if (authorLink != null) {
                    currentAuthor = authorLink.text().trim()
                    currentAuthorId = authorLink.attr("href").substringAfter("/users/").substringBefore("/").trim()
                } else if (rawAuthorId.isNotEmpty() && rawAuthorId != "0") {
                    currentAuthorId = rawAuthorId
                } else {
                    val mediaUserName = itemDiv.selectFirst(".media-user-name")
                    if (mediaUserName != null) {
                        val textName = mediaUserName.ownText().trim()
                        if (textName.isNotEmpty()) {
                            currentAuthor = textName
                            currentAuthorId = "0"
                        }
                    }
                }

                val dateEl = itemDiv.selectFirst(".chat-msg-date")
                if (dateEl != null) {
                    currentTime = dateEl.attr("title").ifEmpty { dateEl.text() }
                }

                val textEl = itemDiv.selectFirst(".chat-msg-text")
                val text = if (textEl != null) {
                    val htmlContent = textEl.html()
                    
                    val withLineBreaks = htmlContent.replace("(?i)<br[^>]*>".toRegex(), "\n").replace("(?i)</p>".toRegex(), "\n")
                    
                    org.jsoup.Jsoup.clean(withLineBreaks, org.jsoup.safety.Safelist.none()).trim()
                } else {
                    ""
                }
                var imageUrl: String? = null
                val imgLink = itemDiv.selectFirst(".chat-img-link")
                if (imgLink != null) {
                    imageUrl = imgLink.attr("href")
                    if (imageUrl.startsWith("/")) imageUrl = "https://funpay.com$imageUrl"
                }

                val badge = itemDiv.selectFirst(".chat-msg-author-label")?.text()

                val isMe = (currentAuthorId == myUserId)
                // Метка FunPay Tools: запоминаем собеседника и убираем невидимые символы из текста
                if (!isMe && FptMark.has(text)) FptMark.markUser(currentAuthorId)

                if (text.isNotEmpty() || imageUrl != null) {
                    resultList.add(MessageItem(
                        id = idStr,
                        author = currentAuthor,
                        text = FptMark.strip(text),
                        isMe = isMe,
                        time = currentTime,
                        imageUrl = imageUrl,
                        badge = badge,
                        authorId = currentAuthorId.ifBlank { null },
                        authorAvatarUrl = currentAvatarUrl
                    ))
                }
            }

            return@withContext resultList
        } catch (e: Exception) {
            e.printStackTrace()
            return@withContext emptyList()
        }
    }

    suspend fun getChatInfo(chatId: String): ChatInfo? {
        return withContext(Dispatchers.IO) {
            try {
                val url = "https://funpay.com/chat/?node=$chatId"
                val response = api.getChatPage(url, getCookieString(), userAgent)
                val html = readBodySilent(response)
                if (html.isEmpty()) return@withContext null

                val doc = Jsoup.parse(html)

                var lookingAtLink: String? = null
                var lookingAtName: String? = null
                var registrationDate: String? = null
                var language: String? = null

                val mobilePanel = doc.select(".chat-panel-mobile a").first()
                if (mobilePanel != null) {
                    lookingAtLink = mobilePanel.attr("href")
                    lookingAtName = mobilePanel.text()
                } else {
                    val paramItem = doc.select(".param-item.chat-panel[data-type='c-p-u'] div a").first()
                    if (paramItem != null) {
                        lookingAtLink = paramItem.attr("href")
                        lookingAtName = paramItem.text()
                    }
                }

                if (lookingAtLink != null && !lookingAtLink.startsWith("http")) {
                    lookingAtLink = "https://funpay.com$lookingAtLink"
                }

                val regParam = doc.select(".param-item:contains(Дата регистрации) div").first()
                if (regParam != null) {
                    registrationDate = regParam.wholeText().replace("\n", " ").trim()
                }

                val langParam = doc.select(".param-item:contains(Язык) div").first()
                if (langParam != null) {
                    language = langParam.text().trim()
                }

                val avatarUrl = doc.select(".chat-header .media-left img").firstOrNull()?.attr("src")?.let {
                    if (it.startsWith("http")) it else "https://funpay.com$it"
                }

                val userStatus = doc.select(".chat-header .media-user-status").text().trim().ifEmpty { null }

                // ID собеседника из шапки чата (нужен для метки FunPay Tools и профиля)
                val peerUserId = doc.select(".chat-header .media-user-name a").firstOrNull()?.attr("href")
                    ?.let { Regex("/users/(\\d+)").find(it)?.groupValues?.get(1) }

                ChatInfo(lookingAtLink, lookingAtName, registrationDate, language, avatarUrl, userStatus, peerUserId)
            } catch (e: Exception) {
                null
            }
        }
    }


    suspend fun getOrderDetails(orderId: String): OrderDetails? {
        return withContext(Dispatchers.IO) {
            try {
                val response = api.getOrder(orderId, getCookieString(), userAgent)
                updateSession(response)
                val html = readBodySilent(response)
                val doc = Jsoup.parse(html)

                val id = doc.select("h1.page-header").text().substringAfter("#").substringBefore(" ").trim()
                val status = doc.select(".page-header .text-success").text().ifEmpty {
                    doc.select(".page-header span").last()?.text() ?: ""
                }

                var gameTitle = ""
                var shortDesc = ""
                var price = ""
                val params = mutableMapOf<String, String>()
                var hasAutoDelivery = false

                
                
                val paidProductHeaders = listOf(
                    "Оплаченный товар", "Оплаченные товары",
                    "Оплачений товар", "Оплачені товари",
                    "Paid product", "Paid products"
                )

                doc.select(".param-item").forEach { item ->
                    val label = item.select("h5").text()
                    if (label.contains("Действия")) return@forEach

                    val value = item.select("div").last()?.text() ?: ""

                    if (label.contains("Игра")) gameTitle = value
                    if (label.contains("Краткое описание")) shortDesc = value
                    if (label.contains("Сумма")) price = item.select("span.h1").text() + " " + item.select("strong").last()?.text()

                    if (paidProductHeaders.any { label.equals(it, ignoreCase = true) || label.contains(it, ignoreCase = true) }) {
                        if (item.select("span.secret-placeholder").isNotEmpty()) {
                            hasAutoDelivery = true
                        }
                    }

                    if (label.isNotEmpty() && value.isNotEmpty()) {
                        params[label] = value
                    }
                }

                val buyerName = doc.select(".chat-float .media-user-name a").first()?.text() ?: "Unknown"
                var buyerAvatar = doc.select(".chat-float .media-left img").attr("src")
                if (buyerAvatar.startsWith("/")) buyerAvatar = "https://funpay.com$buyerAvatar"

                val canRefund = doc.select("button.btn-refund").isNotEmpty()
                val canConfirm = doc.select("button.btn-complete").isNotEmpty()


                
                
                
                
                val reviewContainer = doc.select(".review-container[data-order=$id]").first()

                val reviewTextRaw = reviewContainer
                    ?.select(".review-item-text")?.first()?.text()?.trim().orEmpty()

                
                val ratingAttr = reviewContainer?.attr("data-rating")?.toIntOrNull() ?: 0
                val ratingFromClass = reviewContainer
                    ?.select(".review-item-rating .rating div")?.first()
                    ?.className()?.filter { it.isDigit() }?.toIntOrNull() ?: 0

                val reviewRating = if (ratingAttr > 0) ratingAttr else ratingFromClass

                
                val hasReview = reviewContainer != null && reviewRating > 0

                val reviewText = if (hasReview) reviewTextRaw else ""

                var sellerReply = ""
                if (hasReview) {
                    val replyDiv = reviewContainer?.select(".review-item-answer")?.first()
                    if (replyDiv != null) {
                        replyDiv.select(".review-controls").remove()
                        sellerReply = replyDiv.text().trim()
                    }
                }

                val parsedLotId = doc.select("a[href*=/lots/offer], a[href*=/chips/offer]")
                    .firstNotNullOfOrNull { LotUrlParser.parse(it.attr("href"))?.id }

                
                var isBuyer = false
                if (canConfirm) isBuyer = true 
                if (doc.select(".order-review h5, .review-list h5").text().contains("для продавца", ignoreCase = true)) isBuyer = true
                if (doc.select(".js-balance-pay").isNotEmpty()) isBuyer = true
                if (doc.select(".param-item h5").any { it.text().contains("Продавец", ignoreCase = true) || it.text().contains("Seller", ignoreCase = true) }) isBuyer = true

                val chatPartnerHref = doc.select(".chat-float .media-user-name a").first()?.attr("href").orEmpty()
                val chatPartnerId = Regex("/users/(\\d+)").find(chatPartnerHref)?.groupValues?.get(1).orEmpty()

                OrderDetails(
                    id = id,
                    status = status,
                    gameTitle = gameTitle,
                    shortDesc = shortDesc,
                    price = price,
                    buyerName = buyerName,
                    buyerAvatar = buyerAvatar,
                    canRefund = canRefund,
                    canConfirm = canConfirm, 
                    hasReview = hasReview,
                    reviewRating = reviewRating,
                    reviewText = reviewText,
                    sellerReply = sellerReply,
                    params = params,
                    hasAutoDelivery = hasAutoDelivery,
                    lotId = parsedLotId,
                    isBuyer = isBuyer,
                    buyerId = chatPartnerId
                )
            } catch (e: Exception) {
                LogManager.addLog("❌ Ошибка загрузки заказа $orderId: ${e.message}")
                null
            }
        }
    }

    suspend fun refundOrder(orderId: String): Boolean {
        val appData = getCsrfAndId() ?: return false
        val (csrf, _) = appData
        return try {
            LogManager.addLog("💸 Возврат средств по заказу $orderId...")
            val response = api.refundOrder(
                cookie = getCookieString(),
                userAgent = userAgent,
                csrfToken = csrf,
                orderId = orderId
            )
            updateSession(response)
            response.isSuccessful
        } catch (e: Exception) {
            LogManager.addLog("❌ Ошибка возврата: ${e.message}")
            false
        }
    }



    suspend fun deleteReviewReply(orderId: String): Boolean {
        val appData = getCsrfAndId() ?: return false
        val (csrf, userId) = appData
        return try {
            LogManager.addLog("🗑️ Удаление ответа на отзыв (заказ $orderId)...")
            val response = api.deleteReviewReply(
                cookie = getCookieString(),
                userAgent = userAgent,
                csrfToken = csrf,
                orderId = orderId,
                authorId = userId
            )
            updateSession(response)
            response.isSuccessful
        } catch (e: Exception) {
            LogManager.addLog("❌ Ошибка удаления ответа: ${e.message}")
            false
        }
    }

    fun getMyUserId(): String =
        cachedCsrf?.second?.takeIf { it.isNotEmpty() }
            ?: prefs.getString("cached_user_id", "").orEmpty()

    suspend fun writeReview(orderId: String, text: String, rating: Int): Boolean =
        replyToReview(orderId, text, rating.coerceIn(1, 5))

    suspend fun deleteMyReview(orderId: String): Boolean = deleteReviewReply(orderId)

    // История продаж в памяти. salesLive, чтобы экраны видели прогресс, кто бы ни грузил.
    val salesLive = MutableStateFlow<List<SaleItem>>(emptyList())
    var cachedSales: List<SaleItem>
        get() = salesLive.value
        set(v) { salesLive.value = v }
    @Volatile var isSalesFullLoaded: Boolean = false
    // токен страницы после последнего загруженного заказа: с него сбор продолжается,
    // если прошлый раз прервался (сеть, 429, закрыли экран)
    @Volatile private var salesTailToken: String? = null
    @Volatile private var salesOwnerKey: String = ""
    private val salesMutex = kotlinx.coroutines.sync.Mutex()
    private fun resetSalesCache(owner: String = "") {
        salesLive.value = emptyList()
        isSalesFullLoaded = false
        salesTailToken = null
        salesOwnerKey = owner
    }

    /**
     * Единственный загрузчик истории продаж. Раньше её качали сразу три места (профиль,
     * AOD, экран продаж), каждое с первой страницы, и одно из них объявляло историю полной,
     * увидев страницу, которую уже скачало другое. А сбой запроса считался концом истории.
     * Теперь загрузчик один: сначала сверху добираются новые заказы, потом сбор продолжается
     * с места остановки. Полной история считается только когда FunPay не дал следующей страницы.
     * @return true, если всё прошло без ошибок
     */
    suspend fun syncSales(): Boolean = salesMutex.withLock {
        withContext(Dispatchers.IO) {
            // история продаж своя у каждого аккаунта: сменился аккаунт - собираем заново
            val owner = FpCookieStore.keyFor(getGoldenKey())
            if (salesOwnerKey != owner) resetSalesCache(owner)
            val buf = cachedSales.toMutableList()
            val known = buf.mapTo(HashSet()) { it.orderId }

            // 1. новые заказы сверху, пока не дойдём до уже известного
            if (buf.isNotEmpty()) {
                val fresh = mutableListOf<SaleItem>()
                var token: String? = null
                var pages = 0
                while (true) {
                    // при ошибке ничего не добавляем: иначе между новыми и старыми осталась бы дыра
                    val (page, next) = fetchSalesPage(token) ?: return@withContext false
                    val newOnes = page.filter { it.orderId !in known }
                    newOnes.forEach { known.add(it.orderId) }
                    fresh.addAll(newOnes)
                    if (newOnes.size < page.size || next == null || next == token || ++pages >= 50) break
                    token = next
                    delay(400)
                }
                if (fresh.isNotEmpty()) { buf.addAll(0, fresh); cachedSales = buf.toList() }
            }

            if (isSalesFullLoaded) return@withContext true

            // 2. старые заказы вниз, с места, где остановились
            var token: String? = if (buf.isEmpty()) null else salesTailToken
            while (true) {
                val (page, next) = fetchSalesPage(token) ?: return@withContext false
                val newOnes = page.filter { known.add(it.orderId) }
                if (newOnes.isNotEmpty()) { buf.addAll(newOnes); cachedSales = buf.toList() }
                if (next == null || next == token) {
                    isSalesFullLoaded = true
                    salesTailToken = null
                    return@withContext true
                }
                token = next
                salesTailToken = next
                delay(400)
            }
            @Suppress("UNREACHABLE_CODE") true
        }
    }

    /* ---------- Финансы (users/transactions): заморозка считается по ним, тут и продажи, и покупки ---------- */

    /** Операции по ID, последние сверху. Общие для экранов (профиль, AOD). */
    val cachedTransactions = java.util.concurrent.ConcurrentHashMap<String, FpTransaction>()
    @Volatile var transactionsUpdatedAt: Long = 0L
    @Volatile private var transactionsUserId: String? = null

    /** Одна страница «Финансов». null — сеть/вход не дали ответа. */
    suspend fun fetchTransactionsPage(continueToken: String?): Pair<List<FpTransaction>, String?>? = withContext(Dispatchers.IO) {
        try {
            val userId = getCsrfAndId()?.second?.takeIf { it.isNotBlank() && it != "0" } ?: return@withContext null
            if (userId != transactionsUserId) {
                // Сменили аккаунт: чужие операции не смешиваем
                cachedTransactions.clear()
                transactionsUpdatedAt = 0L
                transactionsUserId = userId
            }
            val body = FormBody.Builder()
                .add("user_id", userId)
                .add("filter", "")
                .add("continue", continueToken.orEmpty())
                .build()
            val req = Request.Builder()
                .url("https://funpay.com/users/transactions")
                .header("Cookie", getCookieString())
                .header("User-Agent", userAgent)
                .header("X-Requested-With", "XMLHttpRequest")
                .header("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
                .post(body)
                .build()
            val html = repoClient.newCall(req).execute().use { it.body?.string() } ?: return@withContext null
            if (html.isBlank()) return@withContext null
            FpFinance.parsePage(html)
        } catch (e: Exception) {
            LogManager.addLogDebug("Финансы: ошибка загрузки ${e.message}")
            null
        }
    }

    /**
     * Свежие операции: листаем, пока не дошли до уже известных завершённых операций
     * или до операций старше недели (в заморозке их уже быть не может).
     */
    suspend fun refreshRecentTransactions(maxPages: Int = 6): Boolean {
        var token: String? = null
        var page = 0
        var anyOk = false
        val weekAgo = System.currentTimeMillis() - 7L * 24 * 3600_000L
        while (page < maxPages) {
            val res = fetchTransactionsPage(token) ?: break
            anyOk = true
            val (items, next) = res
            var knownComplete = 0
            for (tx in items) {
                val old = cachedTransactions[tx.id]
                if (old != null && old.status == tx.status && tx.status != "waiting") knownComplete++
                cachedTransactions[tx.id] = tx
            }
            page++
            val oldest = items.mapNotNull { it.timestamp }.minOrNull()
            val pageHasWaiting = items.any { it.status == "waiting" }
            if (items.isEmpty() || next == null || next == token) break
            if (!pageHasWaiting && ((oldest != null && oldest < weekAgo) || knownComplete == items.size)) break
            token = next
            kotlinx.coroutines.delay(300)
        }
        if (anyOk) transactionsUpdatedAt = System.currentTimeMillis()
        return anyOk
    }

    /** Заморозка по «Финансам». null — если «Финансы» не загрузились (тогда экраны считают по продажам, как раньше). */
    suspend fun loadFrozenFunds(maxAgeMs: Long = 60_000L): FrozenFunds? {
        val activeUid = getActiveAccount()?.userId?.takeIf { it.isNotBlank() && it != "0" }
        val sameAccount = activeUid == null || activeUid == transactionsUserId
        val fresh = sameAccount && System.currentTimeMillis() - transactionsUpdatedAt < maxAgeMs
        val ok = fresh || refreshRecentTransactions()
        if (!ok && cachedTransactions.isEmpty()) return null
        return FpFinance.frozen(cachedTransactions.values)
    }

    data class OrderSummaryItem(
        val orderId: String,
        val title: String,
        val price: String,
        val partnerName: String,
        val date: String,
        val status: String
    )

    suspend fun getOrdersWithBuyer(buyerName: String, isSales: Boolean = true): List<OrderSummaryItem> =
        withContext(Dispatchers.IO) {
            try {
                val safeName = buyerName.trim()
                val encodedName = java.net.URLEncoder.encode(safeName, "UTF-8").replace("+", "%20")
                val url = if (isSales) {
                    "https://funpay.com/orders/trade?buyer=$encodedName"
                } else {
                    "https://funpay.com/purchases/"
                }
                val req = Request.Builder()
                    .url(url)
                    .header("Cookie", getCookieString())
                    .header("User-Agent", userAgent)
                    .build()
                val response = repoClient.newCall(req).execute()
                updateSession(response)
                val html = response.body?.string() ?: throw Exception("Пустой ответ от сервера")

                if (isCloudflare(html)) throw Exception("Cloudflare защита (повторите позже)")
                if (html.contains("\"isLoggedIn\":false") || html.contains("Войти</button>")) throw Exception("Необходима авторизация")

                val doc = Jsoup.parse(html)
                val result = mutableListOf<OrderSummaryItem>()
                doc.select("a.tc-item").forEach { row ->
                    val href = row.attr("href")
                    val orderId = Regex("/orders/([A-Z0-9]+)").find(href)?.groupValues?.get(1) ?: return@forEach
                    val title = row.select(".order-desc div").firstOrNull()?.text()?.trim()
                        ?.ifEmpty { row.select(".tc-desc-text").text().trim() }
                        ?: row.select(".tc-desc-text, .tc-title").text().trim()
                    val price = row.select(".tc-price").text().trim()
                    val partner = row.select(".media-user-name").text().trim()
                    val date = row.select(".tc-date-time").text().trim()
                    val status = row.select(".tc-status span, .badge").text().trim()

                    if (isSales || partner.contains(safeName, ignoreCase = true) || safeName.isEmpty()) {
                        result.add(OrderSummaryItem(orderId, title, price, partner, date, status))
                    }
                }
                result
            } catch (e: Exception) {
                LogManager.addLogDebug("getOrdersWithBuyer failed: ${e.message}")
                throw e
            }
        }

    data class SaleItem(
        val orderId: String,
        val title: String,        
        val description: String,  
        val price: String,        
        val priceValue: Double,   
        val buyerName: String,
        val buyerAvatar: String,
        val buyerProfileUrl: String,
        val date: String,
        val status: String,       
        val statusText: String,   
        val game: String,         
        val category: String      
    )

    data class SalesStats(
        val totalRevenue: Double,
        val totalOrders: Int,
        val closedOrders: Int,
        val pendingOrders: Int,
        val refundedOrders: Int,
        val uniqueBuyers: Int,
        val avgCheck: Double,
        val topBuyer: String,
        val topSale: Double,
        val popularProduct: String,
        val popularCategory: String,
        val unconfirmedRevenue: Double,
        val unconfirmedCount: Int
    )

    /** Страница продаж и токен следующей; null - FunPay не ответил нормально (это не конец истории). */
    suspend fun fetchSalesPage(continueToken: String? = null): Pair<List<SaleItem>, String?>? =
        withContext(Dispatchers.IO) {
            try {
                val reqBuilder = Request.Builder()
                    .url("https://funpay.com/orders/trade")
                    .header("Cookie", getCookieString())
                    .header("User-Agent", userAgent)

                if (continueToken != null) {
                    // как кнопка "Показать ещё" на самом FunPay, с явно пустым фильтром
                    val formBody = FormBody.Builder()
                        .add("id", "").add("buyer", "").add("state", "").add("game", "")
                        .add("continue", continueToken)
                        .build()
                    reqBuilder.post(formBody)
                    reqBuilder.header("X-Requested-With", "XMLHttpRequest")
                    reqBuilder.header("Accept", "*/*")
                } else {
                    reqBuilder.get()
                }

                // 429 и 5xx пережидаем с растущей паузой; раньше любой сбой обрывал загрузку
                var html: String? = null
                for (attempt in 0 until 5) {
                    val res = try { repoClient.newCall(reqBuilder.build()).execute() } catch (e: java.io.IOException) {
                        delay(1500L * (attempt + 1)); continue
                    }
                    val code = res.code
                    val path = res.request.url.encodedPath
                    val body = res.use { it.body?.string() }
                    if (code == 429 || code >= 500) { delay(1500L * (attempt + 1) + (0..500).random()); continue }
                    if (code != 200 || path.contains("/account/login")) {
                        LogManager.addLogDebug("fetchSalesPage: HTTP $code $path")
                        return@withContext null
                    }
                    html = body
                    break
                }
                if (html == null) return@withContext null
                val doc = Jsoup.parse(html)

                val items = mutableListOf<SaleItem>()
                doc.select("a.tc-item").forEach { row ->
                    val href = row.attr("href")
                    val orderId = Regex("/orders/([A-Z0-9]+)").find(href)?.groupValues?.get(1) ?: return@forEach

                    val descEl = row.select(".order-desc div").firstOrNull()
                    val description = descEl?.text()?.trim().orEmpty()
                    val gameAndCat = row.select(".order-desc .text-muted").text().trim()
                    val gameCatParts = gameAndCat.split(", ", limit = 2)
                    val game = gameCatParts.getOrNull(0).orEmpty().trim()
                    val category = gameCatParts.getOrNull(1).orEmpty().trim()
                    val title = if (game.isNotEmpty()) gameAndCat else description

                    val priceText = row.select(".tc-price").text().trim()
                    val priceValue = priceText.replace(Regex("[^0-9.,]"), "")
                        .replace(",", ".").toDoubleOrNull() ?: 0.0

                    val buyerName = row.select(".media-user-name").text().trim()
                    val buyerHref = row.select(".media-user-name [data-href], .avatar-photo").attr("data-href")
                    val buyerBgStyle = row.select(".avatar-photo").attr("style")
                    val buyerAvatar = Regex("url\\(([^)]+)\\)").find(buyerBgStyle)?.groupValues?.get(1)
                        ?.trim('\'', '"').orEmpty()
                        .let { if (it.startsWith("/")) "https://funpay.com$it" else it }

                    val date = row.select(".tc-date-time").text().trim()

                    val statusClass = row.attr("class")
                    val statusTextEl = row.select(".tc-status").text().trim()
                    val status = when {
                        statusClass.contains("warning") || statusTextEl.contains("Возврат") -> "refunded"
                        row.select(".tc-status.text-success").isNotEmpty() -> "closed"
                        row.select(".tc-status.text-primary").isNotEmpty() -> "paid"
                        else -> "closed"
                    }

                    items.add(SaleItem(
                        orderId = orderId,
                        title = title.ifEmpty { description.take(60) },
                        description = description,
                        price = priceText,
                        priceValue = priceValue,
                        buyerName = buyerName,
                        buyerAvatar = buyerAvatar,
                        buyerProfileUrl = buyerHref,
                        date = date,
                        status = status,
                        statusText = statusTextEl.ifEmpty { if (status == "closed") "Закрыт" else if (status == "paid") "Оплачен" else "Возврат" },
                        game = game,
                        category = category
                    ))
                }

                
                val nextToken = doc.select("input[name=continue]").attr("value")
                    .takeIf { it.isNotEmpty() }

                Pair(items, nextToken)
            } catch (e: Exception) {
                LogManager.addLogDebug("fetchSalesPage failed: ${e.message}")
                null
            }
        }

    fun computeSalesStats(sales: List<SaleItem>): SalesStats {
        val closed   = sales.filter { it.status == "closed" }
        val pending  = sales.filter { it.status == "paid" }
        val refunded = sales.filter { it.status == "refunded" }

        val totalRevenue = closed.sumOf { it.priceValue }
        val unconfirmedRevenue = pending.sumOf { it.priceValue }

        val buyerCounts = sales.filter { it.status != "refunded" }
            .groupBy { it.buyerName }
        val topBuyer = buyerCounts.maxByOrNull { it.value.size }?.key.orEmpty()

        val topSale = closed.maxOfOrNull { it.priceValue } ?: 0.0

        val productCounts = closed.groupBy { it.description.take(80) }
        val popularProduct = productCounts.maxByOrNull { it.value.size }?.key.orEmpty()

        val catCounts = closed.filter { it.game.isNotEmpty() }
            .groupBy { "${it.game}, ${it.category}" }
        val popularCategory = catCounts.maxByOrNull { it.value.size }?.key.orEmpty()

        return SalesStats(
            totalRevenue = totalRevenue,
            totalOrders = sales.size,
            closedOrders = closed.size,
            pendingOrders = pending.size,
            refundedOrders = refunded.size,
            uniqueBuyers = buyerCounts.size,
            avgCheck = if (closed.isNotEmpty()) totalRevenue / closed.size else 0.0,
            topBuyer = topBuyer,
            topSale = topSale,
            popularProduct = popularProduct,
            popularCategory = popularCategory,
            unconfirmedRevenue = unconfirmedRevenue,
            unconfirmedCount = pending.size
        )
    }

    suspend fun checkBusyModeReplies(chats: List<ChatItem>, settings: BusyModeSettings) {
        val cache = getBusyCache()
        val currentTime = System.currentTimeMillis()
        val cooldownMs = settings.cooldownMinutes * 60 * 1000L
        val enabledAt = settings.enabledAt

        
        val lastBusyInitAt = prefs.getLong("busy_init_at", 0L)

        
        
        
        if (enabledAt > 0L && lastBusyInitAt != enabledAt) {
            chats.forEach { c ->
                if (!cache.containsKey(c.id)) cache[c.id] = enabledAt
            }
            saveBusyCache(cache)
            prefs.edit().putLong("busy_init_at", enabledAt).apply()
            return
        }
        if (cache.isEmpty() && chats.isNotEmpty()) {
            chats.forEach { c -> cache[c.id] = currentTime }
            saveBusyCache(cache)
            return
        }

        
        
        
        val systemPhrases = listOf(
            
            "оплатил заказ", "paid for order", "сплатив замовлення",
            
            "подтвердил успешное", "confirmed that order", "підтвердив успішне",
            
            "написал отзыв", "has given feedback", "given feedback", "написав відгук",
            "изменил отзыв", "has edited their feedback", "edited their feedback", "змінив відгук",
            
            "вернул деньги", "refunded", "повернув гроші",
            "возврат", "refund", "повернення",
            
            "открыт повторно", "reopened", "відкрито повторно",
            
            "открыл спор", "opened dispute", "відкрив суперечку",
            "закрыл спор", "closed dispute", "закрив суперечку",
            
            "продлил срок", "extended", "продовжив термін",
            
            "статус заказа", "order status", "статус замовлення",
            "заказ отклонён", "заказ отклонен", "order rejected", "замовлення відхилено",
            "заказ закрыт", "order closed", "замовлення закрито",
            
            "the order", "by the seller", "by the buyer"
        )

        var cacheChanged = false

        for (chat in chats) {
            if (!chat.isUnread) continue

            val lastMsgLower = chat.lastMessage.lowercase(Locale.getDefault())

            
            
            
            val isNewOrder = lastMsgLower.contains("оплатил заказ") ||
                    lastMsgLower.contains("paid for order") ||
                    lastMsgLower.contains("сплатив замовлення")

            val isOtherSystem = !isNewOrder &&
                    (systemPhrases.any { lastMsgLower.contains(it) } || chat.lastMessage.startsWith("####"))
            if (isOtherSystem) continue

            
            
            
            
            val lastSelf = FunPayRepository.lastOutgoingMessages[chat.id]
            if (lastSelf != null && lastSelf != "__image__") {
                val cleanIncoming = chat.lastMessage.replace("...", "").trim().lowercase(Locale.getDefault())
                val cleanSelf = lastSelf.trim().lowercase(Locale.getDefault())
                val isEcho = when {
                    cleanIncoming.isEmpty() || cleanSelf.isEmpty() -> false
                    cleanIncoming == cleanSelf -> true
                    
                    chat.lastMessage.endsWith("...") && cleanSelf.startsWith(cleanIncoming) && cleanIncoming.length >= 5 -> true
                    
                    (cleanSelf.contains(cleanIncoming) || cleanIncoming.contains(cleanSelf)) &&
                            minOf(cleanSelf.length, cleanIncoming.length) >= 15 -> true
                    else -> false
                }
                if (isEcho) continue
            }

            
            if (isNewOrder) {
                val orderIdMatch = Regex("#([a-zA-Z0-9]+)").find(chat.lastMessage)
                val orderId = orderIdMatch?.groupValues?.get(1)
                if (orderId != null && !wasEventProcessed(chat.id, orderId, "busy_refund")) {

                    
                    
                    val orderDetails = try { getOrderDetails(orderId) } catch (_: Exception) { null }
                    val isAutoDelivery = orderDetails?.hasAutoDelivery == true

                    if (isAutoDelivery && settings.skipRefundIfAutoDelivery) {
                        
                        LogManager.addLog("✅ Заказ #$orderId с автовыдачей — возврат пропущен (занятость)")
                        if (settings.autoDeliveryMessageEnabled && settings.autoDeliveryMessage.isNotBlank()) {
                            val msg = FpPlaceholders.applyCombined(
                                settings.autoDeliveryMessage,
                                chat,
                                FpPlaceholders.OrderCtx(orderId = orderId, buyerUsername = chat.username)
                            )
                            sendWithOptionalImage(
                                chat.id,
                                msg,
                                settings.imageUri,
                                settings.imageFirst
                            )
                            cache[chat.id] = currentTime
                            cacheChanged = true
                        }
                        markEventAsProcessed(chat.id, orderId, "busy_refund")
                        continue
                    }

                    
                    if (settings.autoRefund) {
                        LogManager.addLog("🛑 Авто-отмена заказа $orderId (режим занятости)")
                        val success = refundOrder(orderId)
                        if (success && settings.autoRefundMessage && settings.message.isNotBlank()) {
                            val msg = FpPlaceholders.applyCombined(
                                settings.message,
                                chat,
                                FpPlaceholders.OrderCtx(orderId = orderId, buyerUsername = chat.username)
                            )
                            sendWithOptionalImage(chat.id, msg, settings.imageUri, settings.imageFirst)
                        }
                        markEventAsProcessed(chat.id, orderId, "busy_refund")
                        continue
                    }

                    
                    
                    markEventAsProcessed(chat.id, orderId, "busy_refund")
                    continue
                }
                
                continue
            }

            
            val lastReplyTime = cache[chat.id] ?: 0L
            if (lastReplyTime > 0L) {
                if (settings.cooldownMinutes == 0) continue
                if (currentTime - lastReplyTime < cooldownMs) continue
            }

            
            if (settings.message.isNotBlank() || settings.imageUri != null) {
                LogManager.addLog("🛑 Режим занятости: ответ для ${chat.username}")
                val formattedBusyMsg = FpPlaceholders.applyChat(settings.message, chat)
                val success = sendWithOptionalImage(chat.id, formattedBusyMsg, settings.imageUri, settings.imageFirst)
                if (success) {
                    cache[chat.id] = currentTime
                    cacheChanged = true
                    if (getReadMarkSettings().markAfterBusyReply) markChatAsRead(chat.id)
                    kotlinx.coroutines.delay(1500)
                }
            }
        }

        if (cacheChanged) saveBusyCache(cache)
    }

    private fun saveBusyCache(cache: Map<String, Long>) =
        prefs.edit().putString("busy_cache", gson.toJson(cache)).apply()

    private fun getBusyCache(): MutableMap<String, Long> {
        val json = prefs.getString("busy_cache", "{}")
        val type = object : TypeToken<MutableMap<String, Long>>() {}.type
        return try { gson.fromJson(json, type) ?: mutableMapOf() } catch (e: Exception) { mutableMapOf() }
    }

    suspend fun checkAutoResponse(cachedChats: List<ChatItem>? = null) {
        if (!getSetting("auto_response") && !getSetting("auto_review_reply")) {
            return
        }

        try {
            val chats = cachedChats ?: getChats()
            val commands = getCommands()
            val (csrf, userId) = getCsrfAndId() ?: return

            for (chat in chats) {
                val lastMessageText = chat.lastMessage.trim()
                if (lastMessageText.isEmpty()) continue

                val lowerText = lastMessageText.lowercase(Locale.getDefault())


                val lastSelf = FunPayRepository.lastOutgoingMessages[chat.id]
                val isSelfMessage = lastSelf != null && isOwnPreview(lastMessageText, lastSelf)

                if (isSelfMessage) continue


                if (getSetting("auto_review_reply") &&
                    (lowerText.contains("написал отзыв к заказу") ||
                            lowerText.contains("изменил отзыв к заказу") ||
                            lowerText.contains("has given feedback") ||
                            lowerText.contains("has edited their feedback"))) {

                    val orderIdMatch = Regex("#([a-zA-Z0-9]+)").find(lastMessageText)
                    if (orderIdMatch != null) {
                        val orderId = orderIdMatch.groupValues[1]
                        val isEdited = lowerText.contains("изменил") || lowerText.contains("edited")

                        if (!isEdited) {
                            val reviewEventKey = "${lastMessageText.hashCode()}"

                            if (wasEventProcessed(chat.id, reviewEventKey, "review")) {
                                continue
                            }

                            var isNewAfterDelete = false

                            try {
                                val history = getChatHistory(chat.id)
                                val recentMessages = history.takeLast(5)

                                val deletePhrases = listOf(
                                    "удалил отзыв к заказу", "deleted their feedback to the order", "видалив відгук до замовлення"
                                )

                                for (i in recentMessages.indices.reversed()) {
                                    val msg = recentMessages[i]
                                    val msgLower = msg.text.lowercase()

                                    if (msgLower.contains(chat.lastMessage.lowercase())) {
                                        if (i > 0) {
                                            val prevMsg = recentMessages[i - 1]
                                            val prevMsgLower = prevMsg.text.lowercase()

                                            if (deletePhrases.any { prevMsgLower.contains(it) } &&
                                                prevMsgLower.contains(orderId.lowercase())) {
                                                isNewAfterDelete = true
                                            }
                                        }
                                        break
                                    }
                                }
                            } catch (e: Exception) {

                            }

                            if (!isNewAfterDelete) {
                                markEventAsProcessed(chat.id, reviewEventKey, "review")
                                continue
                            }
                        }

                        LogManager.addLog("⭐ Обнаружен отзыв, заказ $orderId")
                        handleReview(orderId, chat.username, csrf, userId)
                        kotlinx.coroutines.delay(1500)
                    }
                }


                if (getSetting("auto_response")) {

                    val systemPhrases = listOf(
                        "оплатил заказ", "paid for order", "сплатив замовлення",
                        "подтвердил успешное", "confirmed that order", "підтвердив успішне",
                        "написал отзыв", "given feedback", "написав відгук",
                        "изменил отзыв", "edited their feedback", "змінив відгук",
                        "удалил отзыв", "deleted", "видалив відгук",
                        "вернул деньги", "refunded", "повернув гроші",
                        "ответил на отзыв", "replied to", "відповів на відгук",
                        "не забудьте", "don't forget", "теперь вы можете", "you can switch"
                    )

                    if (systemPhrases.any { lowerText.contains(it) }) {
                        continue
                    }

                    val incomingRaw = lastMessageText.replace("\n", "").trim()

                    val cmd = commands.find { commandObj -> commandMatches(incomingRaw, commandObj) }

                    // страницу чата грузим, только если в чате появилось новое сообщение (data-node-msg)
                    if (cmd != null && chat.nodeMsg != null && commandSeenNodeMsg(chat.id) == chat.nodeMsg) continue
                    if (cmd != null) {
                        val now = System.currentTimeMillis()
                        chat.nodeMsg?.let { setCommandSeenNodeMsg(chat.id, it) }




                        val messageId: String
                        try {
                            val history = getChatHistory(chat.id)
                            val lastIncoming = history.lastOrNull { !it.isMe }
                            if (lastIncoming == null) continue

                            val triggerMatches = commandMatches(lastIncoming.text, cmd)

                            if (!triggerMatches) continue
                            messageId = lastIncoming.id
                        } catch (e: Exception) {
                            continue
                        }


                        if (now - lastCommandKeyCleanup > 10 * 60 * 1000L) {
                            recentCommandKeys.entries.removeAll { now - it.value > 10 * 60 * 1000L }
                            lastCommandKeyCleanup = now
                        }
                        if (recentCommandKeys.containsKey(messageId) || isCommandReplied(chat.id, messageId)) continue

                        
                        if (cmd.callMode) {
                            LogManager.addLog("📞 Вызов продавца по команде '${cmd.trigger}' от ${chat.username}")
                            
                            
                            
                            val resolvedAvatar = chat.avatarUrl
                                .takeIf { it.isNotBlank() && !it.endsWith("/img/layout/avatar.png") }
                            try {
                                CallNotificationManager.showCallNotification(
                                    context = context,
                                    chatId = chat.id,
                                    username = chat.username,
                                    avatarUrl = resolvedAvatar,
                                    triggerPhrase = cmd.trigger,
                                    messageText = lastMessageText,
                                    style = cmd.callStyle
                                )
                            } catch (e: Exception) {
                                LogManager.addLog("⚠️ Не удалось показать вызов: ${e.message}")
                            }
                            
                            val autoReply = cmd.callAutoReplyTextOrDefault
                            if (autoReply.isNotBlank()) {
                                val formattedAutoReply = FpPlaceholders.applyChat(autoReply, chat, incomingText = lastMessageText)
                                sendWithOptionalImage(chat.id, formattedAutoReply, cmd.imageUri, cmd.imageFirst)
                                if (getReadMarkSettings().markAfterAutoReply) markChatAsRead(chat.id)
                            }
                            markCommandReplied(chat.id, messageId)
                            recentCommandKeys[messageId] = now
                            kotlinx.coroutines.delay(1500)
                            continue
                        }

                        LogManager.addLog("🎯 Команда '${cmd.trigger}' от ${chat.username}")
                        val formattedResponse = FpPlaceholders.applyChat(cmd.response, chat, incomingText = lastMessageText)
                        val success = sendWithOptionalImage(chat.id, formattedResponse, cmd.imageUri, cmd.imageFirst)

                        if (success) {
                            markCommandReplied(chat.id, messageId)
                            recentCommandKeys[messageId] = now
                            if (getReadMarkSettings().markAfterAutoReply) markChatAsRead(chat.id)
                            kotlinx.coroutines.delay(1500)
                        } else if (!lastSendRetryable) {
                            // отклонено (например, текст слишком длинный) или неизвестно, дошло ли: не повторяем
                            markCommandReplied(chat.id, messageId)
                            recentCommandKeys[messageId] = now
                            if (lastSendError != null) LogManager.addLog("⛔ Ответ на команду '${cmd.trigger}' не отправлен: $lastSendError")
                        }
                    }

                }
            }
        } catch (e: Exception) {
            LogManager.addLog("❌ Ошибка checkAutoResponse: ${e.message}")
        }
    }

    /**
     * Превью в списке чатов - наше последнее сообщение? Превью бывает обрезано без многоточия,
     * а переводы строк в нём заменены пробелами, поэтому сравниваем без пробелов-переносов и по началу.
     */
    fun isOwnPreview(preview: String, sent: String): Boolean {
        val norm = { s: String -> FptMark.strip(s).replace("...", "").replace("…", "").replace(Regex("\\s+"), " ").trim().lowercase() }
        val p = norm(preview); val s = norm(sent)
        if (p.isEmpty() || s.isEmpty()) return false
        return p == s || (p.length >= 12 && s.startsWith(p))
    }

    suspend fun checkGreetings(chats: List<ChatItem>) {
        val settings = getGreetingSettings()
        if (!settings.enabled) return

        val cache = getGreetedCache()
        val currentTime = System.currentTimeMillis()
        val cooldownMs = settings.cooldownHours * 60 * 60 * 1000L
        var cacheChanged = false



        if (cache.isEmpty() && chats.isNotEmpty()) {
            LogManager.addLog("👋 Автоприветствие: первый запуск, инициализируем кэш (${chats.size} чатов)")
            chats.forEach { cache[it.id] = currentTime }
            saveGreetedCache(cache)
            return
        }

        val systemPhrases = listOf(
            "оплатил заказ", "paid for order", "сплатив замовлення",
            "подтвердил успешное выполнение", "confirmed that order", "підтвердив успішне виконання",
            "написал отзыв", "given feedback", "написав відгук",
            "изменил отзыв", "edited their feedback", "змінив відгук",
            "вернул деньги", "refunded", "повернув гроші",
            "открыт повторно", "reopened", "відкрито повторно",
            "теперь вы можете перейти", "you can switch to", "тепер ви можете перейти"
        )

        for (chat in chats) {

            if (!chat.isUnread) continue

            val lastMsgLower = chat.lastMessage.lowercase()

            val lastSelf = FunPayRepository.lastOutgoingMessages[chat.id]
            if (lastSelf != null) {
                val cleanIncoming = chat.lastMessage.replace("...", "").trim().lowercase()
                val cleanSelf = lastSelf.trim().lowercase()
                if (cleanSelf.contains(cleanIncoming) || cleanIncoming.contains(cleanSelf)) continue
            }

            if (settings.ignoreSystemMessages) {
                if (systemPhrases.any { lastMsgLower.contains(it) }) continue
                if (chat.lastMessage.startsWith("####")) continue
            }

            val lastGreetTime = cache[chat.id] ?: 0L
            if (lastGreetTime > 0L) {
                if (settings.cooldownHours == 0) continue
                if (currentTime - lastGreetTime < cooldownMs) continue
            }




            val greetingText = FpPlaceholders.applyChat(settings.text, chat)

            val lastMsgClean = chat.lastMessage.replace("...", "").trim()
            val greetClean = greetingText.trim()
            if (lastMsgClean.equals(greetClean, ignoreCase = true) ||
                greetClean.startsWith(lastMsgClean, ignoreCase = true)) {

                continue
            }

            LogManager.addLog("👋 Приветствие для ${chat.username}")

            val success = sendWithOptionalImage(chat.id, greetingText, settings.imageUri, settings.imageFirst)

            if (success) {
                cache[chat.id] = currentTime
                cacheChanged = true
                if (getReadMarkSettings().markAfterGreeting) markChatAsRead(chat.id)
                kotlinx.coroutines.delay(1500)
            } else if (!lastSendRetryable) {
                // FunPay отклонил приветствие или неизвестно, дошло ли: на каждом проходе не повторяем
                cache[chat.id] = currentTime
                cacheChanged = true
            }
        }

        if (cacheChanged) saveGreetedCache(cache)
    }

    /**
     * Отправляет бонус за отзыв (если подходит правило и ещё не отправляли по этому заказу).
     * Вызывается и из checkReviewReplies (основной путь, чат известен точно), и из handleReview.
     */
    suspend fun sendFeedbackBonusIfNeeded(orderId: String, chat: ChatItem, stars: Int, orderDoc: org.jsoup.nodes.Document?) {
        try {
            val bonusSettings = getFeedbackBonusSettings()
            if (!bonusSettings.enabled) return
            // Если отзыв оставил я сам (я — покупатель) — бонус не нужен
            if (isMyPurchase(orderId, chat.lastMessage, orderDoc)) {
                LogManager.addLogDebug("🎁 #$orderId — вы покупатель, бонус не отправляется")
                return
            }

            val orderDetails = try { getOrderDetails(orderId) } catch (_: Exception) { null }
            val lotNameFromDoc = orderDoc?.select(".param-item")?.firstOrNull { item ->
                val h = item.select("h5").text().lowercase()
                h.contains("краткое описание") || h.contains("short description")
            }?.let { item -> item.text().removePrefix(item.select("h5").text()).trim().trimStart(':', '-').trim() }
            val lotName = orderDetails?.shortDesc ?: lotNameFromDoc ?: "Товар"

            val rule = pickFeedbackBonusRule(
                stars = stars,
                lotId = orderDetails?.lotId,
                lotName = lotName,
                lotDescription = orderDetails?.shortDesc ?: lotName
            )
            if (rule == null || (rule.text.isBlank() && rule.imageUri == null)) {
                LogManager.addLogDebug("🎁 Ни одно правило бонуса не подошло (#$orderId, $stars*)")
                return
            }
            if (rule.oncePerOrder && wasFeedbackBonusSent(orderId)) {
                LogManager.addLogDebug("🎁 Бонус для #$orderId уже отправлялся — пропуск")
                return
            }
            // Бонус могут запросить два пути сразу (новый отзыв в чате и ответ на отзыв).
            // Даже без «раз на заказ» не шлём один и тот же бонус дважды за 15 минут.
            val nowMs = System.currentTimeMillis()
            synchronized(recentBonusOrders) {
                val last = recentBonusOrders[orderId]
                if (last != null && nowMs - last < 15 * 60_000L) {
                    LogManager.addLogDebug("🎁 Бонус для #$orderId только что отправлен — пропуск дубля")
                    return
                }
                recentBonusOrders[orderId] = nowMs
            }
            val bonusText = FpPlaceholders.applyCombined(
                rule.text,
                chat,
                FpPlaceholders.OrderCtx(orderId = orderId, lotName = lotName, buyerUsername = chat.username)
            )
            LogManager.addLog("🎁 Бонус '${rule.name}' → ${chat.username} (#$orderId)")
            kotlinx.coroutines.delay(1200)
            var ok = sendWithOptionalImage(chat.id, bonusText, rule.imageUri, rule.imageFirst)
            if (!ok) {
                // FunPay иногда отвечает "слишком часто" — одна повторная попытка
                kotlinx.coroutines.delay(4000)
                ok = sendWithOptionalImage(chat.id, bonusText, rule.imageUri, rule.imageFirst)
            }
            if (ok) {
                markFeedbackBonusSent(orderId)
                LogManager.addLog("✅ Бонус за отзыв отправлен")
                if (getReadMarkSettings().markAfterBonusMessage) markChatAsRead(chat.id)
            } else {
                LogManager.addLog("❌ Не удалось отправить бонус за отзыв (#$orderId)")
                synchronized(recentBonusOrders) { recentBonusOrders.remove(orderId) }
            }
        } catch (e: Exception) {
            LogManager.addLog("⚠️ Ошибка отправки бонуса: ${e.message}")
        }
    }

    private val orderPartiesCache = java.util.concurrent.ConcurrentHashMap<String, Pair<String, String>>()

    /** Лента событий работает: runner её отдаёт и последнее чтение прошло без ошибок. */
    fun eventsFeedActive(): Boolean = !eventsDead && eventsFails == 0 && eventsUserId.isNotEmpty() &&
        prefs.getString("events_cursor_$eventsUserId", null) != null

    private fun eventsPage(after: String?): JSONObject {
        val url = if (after == null) "https://funpay.com/api/events/get"
            else "https://funpay.com/api/events/get?after=" + java.net.URLEncoder.encode(after, "UTF-8")
        val req = Request.Builder().url(url)
            .header("Cookie", getCookieString())
            .header("User-Agent", userAgent)
            .header("Accept", "application/json")
            .build()
        repoClient.newCall(req).execute().use { r ->
            if (r.code != 200) throw java.io.IOException("events HTTP ${r.code}")
            val json = JSONObject(r.body?.string().orEmpty())
            if (json.optString("status") != "SUCCESS") throw java.io.IOException("events: неуспешный ответ")
            return json.optJSONObject("data") ?: throw java.io.IOException("events: нет data")
        }
    }

    /**
     * Чтение ленты событий (GET /api/events/get), только когда runner вернул events с data: true.
     * Курсор хранится на устройстве для каждого аккаунта; сохраняется после обработки страницы.
     * Тег events из того ответа runner отправляется дальше только после того, как прочитаны все страницы.
     * При ошибке растущая пауза и повтор с последнего сохранённого курсора.
     * handle получает события заказов (order.*) одной страницы.
     */
    suspend fun processOrderEvents(handle: suspend (List<JSONObject>) -> Unit) {
        val pending = eventsPending ?: return
        if (eventsDead || System.currentTimeMillis() < eventsRetryAt || isAccountPaused()) return
        val uid = eventsUserId.ifEmpty { return }
        val key = "events_cursor_$uid"
        val known = setOf("order.paid", "order.closed", "order.refunded", "order.partially_refunded", "order.reopened")
        try {
            var cursor = prefs.getString(key, null)
            if (cursor == null) {
                // первый запуск: лента включается и отдаёт курсор на текущем конце
                cursor = withContext(Dispatchers.IO) { eventsPage(null) }.getString("next_cursor")
                prefs.edit().putString(key, cursor).apply()
            }
            for (page in 0 until 50) {
                val d = withContext(Dispatchers.IO) { eventsPage(cursor) }
                val next = d.getString("next_cursor")
                if (d.optBoolean("cursor_expired")) {
                    cursor = next
                    prefs.edit().putString(key, cursor).apply()
                    continue
                }
                val arr = d.optJSONArray("events") ?: JSONArray()
                val events = (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
                    .filter { it.optString("type") in known && it.optJSONObject("order")?.optString("order_uid").orEmpty().isNotEmpty() }
                if (events.isNotEmpty()) handle(events)
                cursor = next
                prefs.edit().putString(key, cursor).apply()
                if (!d.optBoolean("has_more")) break
                kotlinx.coroutines.delay(1500L + (0..500).random())
            }
            if (eventsUserId == uid) { eventsTag = pending; eventsPending = null }
            eventsFails = 0; eventsRetryAt = 0L
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            eventsFails = minOf(eventsFails + 1, 7)
            eventsRetryAt = System.currentTimeMillis() + backoffMs(eventsFails)
            LogManager.addLogDebug("Лента событий: ${e.message}")
        }
    }

    /**
     * События заказов как служебные сообщения в чатах ("Покупатель X оплатил заказ #…"): по ним
     * работают автовыдача, напоминания и ответы на подтверждение. Только свои продажи; данные заказа
     * из POST /api/orders/get, чат тот же, что в списке чатов (по data-name).
     */
    suspend fun orderEventChats(events: List<JSONObject>, chats: List<ChatItem>): List<ChatItem> = withContext(Dispatchers.IO) {
        val wanted = events.filter {
            it.optJSONObject("order")?.optString("role") == "seller" &&
                (it.optString("type") == "order.paid" || it.optString("type") == "order.closed")
        }
        if (wanted.isEmpty()) return@withContext emptyList()
        val out = mutableListOf<ChatItem>()
        for (chunk in wanted.map { it.getJSONObject("order").getString("order_uid") }.distinct().chunked(10)) {
            val payload = JSONObject().put("order_uids", JSONArray(chunk)).put("include", JSONArray().put("users"))
            val req = Request.Builder()
                .url("https://funpay.com/api/orders/get")
                .post(payload.toString().toRequestBody("application/json".toMediaTypeOrNull()))
                .header("Cookie", getCookieString())
                .header("User-Agent", userAgent)
                .header("Accept-Language", "ru")
                .build()
            val data = repoClient.newCall(req).execute().use { r ->
                if (r.code != 200) throw java.io.IOException("orders HTTP ${r.code}")
                JSONObject(r.body?.string().orEmpty()).optJSONObject("data") ?: JSONObject()
            }
            for (e in wanted) {
                val uid = e.getJSONObject("order").getString("order_uid")
                if (uid !in chunk) continue
                val o = data.optJSONObject(uid) ?: continue
                if (o.optString("role") != "seller") continue
                val paid = e.optString("type") == "order.paid"
                if (paid && o.optString("status") != "paid") continue
                val node = o.optJSONObject("chat")?.optString("node_name").orEmpty()
                val chat = chats.firstOrNull { it.nodeName == node } ?: continue
                val buyer = o.optJSONObject("buyer")?.optString("name").orEmpty().ifEmpty { chat.username }
                val text = if (paid) "Покупатель $buyer оплатил заказ #$uid." else "Покупатель $buyer подтвердил успешное выполнение заказа #$uid."
                out += chat.copy(lastMessage = text, isUnread = true)
            }
        }
        out
    }

    /**
     * Покупатель и продавец заказа (userId) — через JSON API FunPay, как FunPay Cardinal
     * (POST /api/orders/get). null, если не удалось.
     */
    suspend fun getOrderParties(orderId: String): Pair<String, String>? = withContext(Dispatchers.IO) {
        orderPartiesCache[orderId]?.let { return@withContext it }
        try {
            val payload = JSONObject()
                .put("order_uids", JSONArray().put(orderId))
                .put("include", JSONArray().put("users"))
            val req = Request.Builder()
                .url("https://funpay.com/api/orders/get")
                .post(payload.toString().toRequestBody("application/json".toMediaTypeOrNull()))
                .header("Cookie", getCookieString())
                .header("User-Agent", userAgent)
                .header("Accept-Language", "ru")
                .build()
            repoClient.newCall(req).execute().use { r ->
                val json = try { JSONObject(r.body?.string().orEmpty()) } catch (_: Exception) { return@withContext null }
                val data = json.optJSONObject("data")?.optJSONObject(orderId) ?: return@withContext null
                val buyer = data.optJSONObject("buyer")?.opt("user_id")?.toString().orEmpty()
                val seller = data.optJSONObject("seller")?.opt("user_id")?.toString().orEmpty()
                if (buyer.isEmpty() && seller.isEmpty()) return@withContext null
                (buyer to seller).also { orderPartiesCache[orderId] = it }
            }
        } catch (_: Exception) { null }
    }

    /**
     * Я покупатель в этом заказе? Тогда на отзыв НЕ отвечаем и бонус не шлём:
     * ответ через orders/review от покупателя ПЕРЕЗАПИСЫВАЕТ его собственный отзыв
     * (именно так у пользователей "менялся" отзыв на текст автоответа).
     */
    suspend fun isMyPurchase(orderId: String, systemText: String?, orderDoc: org.jsoup.nodes.Document?): Boolean {
        val myId = getCsrfAndId()?.second.orEmpty()
        val myName = getActiveAccount()?.username.orEmpty().trim()

        // 1) Текст оповещения FunPay: "Покупатель <ник> написал отзыв…" (так делает Cardinal)
        if (systemText != null && myName.isNotEmpty() && myName != "Unknown") {
            val t = " " + systemText.lowercase() + " "
            val n = myName.lowercase()
            if (t.contains("покупатель $n ") || t.contains("buyer $n ") || t.contains("покупець $n ")) return true
        }

        // 2) JSON API заказа
        if (myId.isNotEmpty()) {
            getOrderParties(orderId)?.let { (buyer, seller) ->
                if (buyer == myId) return true
                if (seller == myId) return false
            }
        }

        // 3) HTML заказа: автор отзыва = я
        val authorId = orderDoc?.select(".review-item-row[data-row='review']")?.attr("data-author").orEmpty()
        if (myId.isNotEmpty() && authorId == myId) return true

        // 4) HTML заказа: у покупателя на странице указан "Продавец", у продавца — "Покупатель"
        if (orderDoc != null) {
            val headers = orderDoc.select(".param-item h5").map { it.text().trim().lowercase() }
            val hasSeller = headers.any { it == "продавец" || it == "seller" || it == "продавець" }
            val hasBuyer = headers.any { it == "покупатель" || it == "buyer" || it == "покупець" }
            if (hasSeller && !hasBuyer) return true
        }
        return false
    }

    private suspend fun handleReview(orderId: String, buyerName: String, csrf: String, userId: String) {
        try {
            val settings = getReviewReplySettings()
            if (!settings.enabled) return

            val response = api.getOrder(orderId, getCookieString(), userAgent)
            updateSession(response)
            val html = readBodySilent(response)
            if (html.isEmpty()) return

            val doc = Jsoup.parse(html)

            if (isMyPurchase(orderId, null, doc)) {
                LogManager.addLogDebug("⏭️ handleReview #$orderId: вы покупатель, пропускаем")
                return
            }

            val ratingElement = doc.select(".rating div").first()
            if (ratingElement == null) {
                LogManager.addLog("⚠️ Не удалось узнать оценку ($orderId)")
                return
            }

            val ratingClass = ratingElement.className()
            val stars = ratingClass.filter { it.isDigit() }.toIntOrNull() ?: 5

            val reviewText = doc.select(".review-item-text").text()

            var lotName = "Товар"
            val paramItems = doc.select(".param-item")
            for (item in paramItems) {
                val headerObj = item.select("h5")
                if (headerObj.isEmpty()) continue

                val headerText = headerObj.text()
                val headerTextLower = headerText.lowercase()

                if (headerTextLower.contains("краткое описание") || headerTextLower.contains("short description")) {
                    val fullText = item.text()
                    if (fullText.startsWith(headerText, ignoreCase = true)) {
                        val temp = fullText.substring(headerText.length).trim()
                        if (temp.isNotEmpty()) lotName = temp
                    } else {
                        val temp = fullText.replace(headerText, "", ignoreCase = true).trim()
                        if (temp.isNotEmpty()) lotName = temp
                    }
                    break
                }
            }
            if (lotName == "Товар") {
                val headerName = doc.select(".order-desc div").first()?.text()
                if (!headerName.isNullOrEmpty()) lotName = headerName
            }

            if (lotName.startsWith(":") || lotName.startsWith("-")) {
                lotName = lotName.substring(1).trim()
            }
            if (lotName.length > 100) {
                lotName = lotName.take(100) + "..."
            }

            var finalReplyText: String? = null

            if (settings.useAi) {
                LogManager.addLog("🤖 Генерация ответа AI ($orderId)...")

                repeat(3) {
                    if (finalReplyText == null) {
                        finalReplyText = generateReviewReply(lotName, reviewText, stars, settings.aiLength, settings)
                        if (finalReplyText == null) delay(1000)
                    }
                }

                if (finalReplyText == null) {
                    LogManager.addLog("⚠️ AI не ответил, использую Fallback текст")
                    finalReplyText = settings.aiFallbackText
                }

                if (finalReplyText != null) {
                    
                    
                    
                    finalReplyText = FpPlaceholders.applyOrder(
                        finalReplyText!!,
                        FpPlaceholders.OrderCtx(
                            orderId = orderId,
                            lotName = lotName,
                            buyerUsername = buyerName
                        )
                    )
                }
            } else {
                if (settings.disabledStars.contains(stars)) {
                    LogManager.addLog("ℹ️ Ответ на $stars* отключен в настройках")
                    return
                }

                LogManager.addLog("📝 Подбор шаблона ($stars*) для $orderId...")
                val templateText = settings.manualTemplates[stars] ?: ""

                if (templateText.isBlank()) {
                    LogManager.addLog("ℹ️ Шаблон для $stars* пустой, пропускаю")
                    return
                }

                finalReplyText = FpPlaceholders.applyOrder(
                    templateText,
                    FpPlaceholders.OrderCtx(
                        orderId = orderId,
                        lotName = lotName,
                        buyerUsername = buyerName
                    )
                )
            }

            if (finalReplyText != null && finalReplyText!!.isNotEmpty()) {
                LogManager.addLog("📤 Отправка ответа: '$finalReplyText'")

                val replyResponse = api.replyToReview(
                    cookie = getCookieString(),
                    userAgent = userAgent,
                    csrfToken = csrf,
                    orderId = orderId,
                    text = finalReplyText!!,
                    rating = 5,
                    authorId = userId
                )

                val jsonStr = readBodySilent(replyResponse)
                val jsonResponse = try { JSONObject(jsonStr) } catch (e: Exception) { JSONObject() }

                val isSuccess = replyResponse.isSuccessful &&
                        !jsonResponse.optBoolean("error") &&
                        jsonResponse.optInt("error") != 1

                if (isSuccess) {
                    LogManager.addLog("✅ Ответ отправлен")

                    
                    val bonusChat = try { getChats() } catch (_: Exception) { emptyList() }
                        .firstOrNull { it.username.equals(buyerName, ignoreCase = true) || it.lastMessage.contains("#$orderId") }
                    if (bonusChat != null) sendFeedbackBonusIfNeeded(orderId, bonusChat, stars, doc)
                } else {
                    val errorMsg = jsonResponse.optString("msg").ifEmpty {
                        jsonResponse.optString("message")
                    }.ifEmpty { jsonStr }
                    LogManager.addLog("❌ Ошибка FunPay (${replyResponse.code()}): $errorMsg")
                }
            }

        } catch (e: Exception) {
            LogManager.addLog("❌ Ошибка handleReview: ${e.message}")
        }
    }

    suspend fun generateReviewReply(lotName: String, reviewText: String, stars: Int, strength: Int, settings: ReviewReplySettings = ReviewReplySettings()): String? {
        return try {
            val lengthInstruction = when {
                strength <= 2 -> "2. Ответ должен быть ОЧЕНЬ коротким (1-2 предложения)."
                strength <= 4 -> "2. Ответ должен быть кратким, но емким (2-3 предложения)."
                strength <= 7 -> "2. Ответ должен быть развёрнутым (3-4 предложения), дружелюбным и эмоциональным."
                strength <= 9 -> "2. Ответ должен быть очень подробным (4-5 предложений), выражать искреннюю радость и благодарность."
                else -> "2. Ответ должен быть максимально развёрнутым и креативным (5-6 предложений), очень живым, эмоциональным и запоминающимся."
            }

            val lotNameInstruction = if (settings.aiIncludeLotName)
                "1. ОБЯЗАТЕЛЬНО упомяни название товара \"$lotName\" или его суть."
            else
                "1. НЕ упоминай конкретное название товара, пиши в общих словах."

            val dateLine = if (settings.aiIncludeDate) {
                val today = SimpleDateFormat("dd.MM.yyyy", Locale.getDefault()).format(Date())
                "   Можешь органично упомянуть дату: $today."
            } else ""

            val styleLine = if (settings.aiWritingStyle.isNotBlank())
                "СТИЛЬ: ${settings.aiWritingStyle.trim()}."
            else ""

            val customLine = if (settings.aiCustomInstruction.isNotBlank())
                "\n--- ДОПОЛНИТЕЛЬНЫЕ ИНСТРУКЦИИ ---\n${settings.aiCustomInstruction.trim()}"
            else ""

            val systemPrompt = "You are a text editing model. Follow user instructions precisely."
            val combinedUserPrompt = """
                    Ты — вежливый и дружелюбный продавец на игровой бирже FunPay.
                    Покупатель оставил отзыв с оценкой $stars из 5 на твой товар "$lotName".
                    Текст отзыва: "$reviewText"
                    ${if (styleLine.isNotBlank()) "\n$styleLine" else ""}
                    Твоя задача — написать позитивный и благодарный ответ на этот отзыв.

                    --- ПРАВИЛА ---
                    $lotNameInstruction
                    $lengthInstruction${if (dateLine.isNotBlank()) "\n$dateLine" else ""}
                    3. Используй дружелюбный тон и уместные эмодзи (например, 😊, 👍, 🎉, ✨, 💜, 🔥).
                    4. Поблагодари покупателя за отзыв и/или покупку.
                    5. НЕ используй шаблонные фразы типа "Обращайтесь ещё" или "Буду рад помочь".
                    6. Пиши живо и естественно, как настоящий человек.
                    7. НЕ используй Markdown, жирный текст или курсив.
                    8. Твой ответ — это ТОЛЬКО готовый текст. Без кавычек, заголовков или объяснений.

                    --- ПЕРЕМЕННЫЕ, КОТОРЫЕ МОЖЕШЬ ВСТАВИТЬ В ОТВЕТ ---
                            При необходимости можешь использовать плейсхолдеры — они автоматически подставятся
                    перед отправкой покупателю. НЕ обязан их использовать, но если уместно — вплетай:
                    ${'$'}username — имя покупателя
                    ${'$'}order_id — номер заказа
                    ${'$'}lot_name — название товара
                    ${'$'}date — сегодняшняя дата (DD.MM.YYYY)
                    ${'$'}time — текущее время (HH:MM)
                    ${'$'}full_date — «25 февраля 2026 года»
                    Пример уместного использования: «Спасибо за отзыв, ${'$'}username!» вместо реального имени.
                    Пример неуместного: вставлять ${'$'}order_id в приветственную часть — там он лишний.$customLine

                    ГОТОВЫЙ ТЕКСТ ОТВЕТА:
                    """.trimIndent()

            val messages = JSONArray()
            val sysMsg = JSONObject().put("role", "system").put("content", systemPrompt)
            val userMsg = JSONObject().put("role", "user").put("content", combinedUserPrompt)
            messages.put(sysMsg)
            messages.put(userMsg)

            val payload = JSONObject()
            payload.put("messages", messages)
            payload.put("modelName", "ChatGPT 4o")
            payload.put("currentPagePath", "/chatgpt-4o")

            val body = payload.toString().toRequestBody("application/json".toMediaTypeOrNull())

            val response = api.rewriteText(
                auth = "Bearer fptoolsdim",
                body = body
            )

            if (response.isSuccessful) {
                val jsonStr = response.body()?.string() ?: return null
                val json = JSONObject(jsonStr)
                json.optString("response").trim().replace("\"", "")
            } else {
                null
            }
        } catch (e: Exception) {
            null
        }
    }




    private val dumperLastUpdateMap = mutableMapOf<String, Long>()
    private val dumperCommissionCache = mutableMapOf<String, Pair<Double, Long>>()
    private val dumperPriceCache = mutableMapOf<String, Pair<Double, Long>>()

    private val dumperLotFilterCache = mutableMapOf<String, Pair<Map<String, String>, Long>>()

    private val COMMISSION_CACHE_TTL = 5 * 60 * 1000L
    private val PRICE_CACHE_TTL      = 15 * 1000L
    private val LOT_FILTER_CACHE_TTL = 10 * 60 * 1000L

    // Единое хранилище настроек демпера — то же, что у экрана XD Dumper (dumper_settings_v2).
    fun saveDumperSettings(settings: DumperSettings) = XDDumperEngine.saveSettings(context, settings)

    fun getDumperSettings(): DumperSettings = XDDumperEngine.getSettings(context)

    suspend fun runDumperCycle() {
        XDDumperEngine.runCycle(this, context)
    }

    @Suppress("unused")
    private suspend fun runLegacyDumperCycle() {
        val settings = getDumperSettings()
        if (!settings.enabled || settings.lots.isEmpty()) return
        if (!LicenseManager.isProActive()) return

        val currentTime = System.currentTimeMillis()

        for (lotConfig in settings.lots) {
            if (!lotConfig.enabled || lotConfig.lotId.isBlank() || lotConfig.categoryId.isBlank()) continue

            val lastUpdate = dumperLastUpdateMap[lotConfig.id] ?: 0L
            if (currentTime - lastUpdate < (lotConfig.updateInterval * 1000L)) continue

            try {
                processDumperLot(lotConfig)
                dumperLastUpdateMap[lotConfig.id] = System.currentTimeMillis()
            } catch (e: Exception) {
                LogManager.addLog("❌ XD Dumper Ошибка (Лот ${lotConfig.lotId}): ${e.message}")
            }
        }
    }

    private suspend fun getCategoryCommission(nodeId: String): Double = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        dumperCommissionCache[nodeId]?.let { (coef, ts) ->
            if (now - ts < COMMISSION_CACHE_TTL) return@withContext coef
        }

        return@withContext try {
            val form = FormBody.Builder()
                .add("nodeId", nodeId)
                .add("price", "1000")
                .build()
            val req = Request.Builder()
                .url("https://funpay.com/lots/calc")
                .post(form)
                .header("Cookie", getCookieString())
                .header("X-Requested-With", "XMLHttpRequest")
                .header("User-Agent", userAgent)
                .build()

            val rawBody = repoClient.newCall(req).execute().body?.string() ?: "{}"
            val json = JSONObject(rawBody)

            if (json.optInt("error") == 1) {
                LogManager.addLog("XD Dumper: комиссия ошибка авторизации, не кэширую")
                return@withContext 1.0
            }

            val methods = json.optJSONArray("methods")
            var coef = 1.0
            if (methods != null && methods.length() > 0) {
                var minPrice = Double.MAX_VALUE
                for (i in 0 until methods.length()) {
                    val m = methods.getJSONObject(i)
                    val unit = m.optString("unit")


                    if (unit != "₽" && unit.lowercase() != "rub") continue

                    val price = m.optString("price").replace(" ", "").replace(",", ".").toDoubleOrNull()
                    if (price != null && price > 0 && price < minPrice) minPrice = price
                }
                if (minPrice != Double.MAX_VALUE) coef = minPrice / 1000.0
            }
            LogManager.addLog("XD Dumper: комиссия nodeId=$nodeId → ${"%.4f".format(coef)}")
            dumperCommissionCache[nodeId] = Pair(coef, now)
            coef
        } catch (e: Exception) {
            LogManager.addLog("XD Dumper: ошибка комиссии: ${e.message}")
            1.0
        }
    }

    private suspend fun fetchRealLotPrice(lotId: String): Double? = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        dumperPriceCache[lotId]?.let { (price, ts) ->
            if (now - ts < PRICE_CACHE_TTL) return@withContext price
        }

        return@withContext try {
            val req = Request.Builder()
                .url("https://funpay.com/lots/offer?id=$lotId")
                .header("Cookie", getCookieString())
                .header("User-Agent", userAgent)
                .build()
            val html = repoClient.newCall(req).execute().body?.string() ?: return@withContext null
            val doc = Jsoup.parse(html)

            val prices = mutableListOf<Double>()
            doc.select("select[name=method] option").forEach { opt ->
                if (opt.attr("data-cy") == "rub") {
                    val factors = opt.attr("data-factors").split(",")
                    if (factors.size >= 2) {
                        val base = factors[0].toDoubleOrNull() ?: 0.0
                        val comm = factors[1].toDoubleOrNull() ?: 0.0
                        if (base > 0 && comm > 0) prices.add(base * comm)
                    }
                }
            }

            val price = prices.minOrNull() ?: return@withContext null
            dumperPriceCache[lotId] = Pair(price, now)
            price
        } catch (e: Exception) {
            null
        }
    }

    private suspend fun getLotFilterFields(lotId: String, categoryId: String): Map<String, String> {
        val now = System.currentTimeMillis()
        dumperLotFilterCache[lotId]?.let { (fields, ts) ->
            if (now - ts < LOT_FILTER_CACHE_TTL) return fields
        }
        return try {
            val req = Request.Builder()
                .url("https://funpay.com/lots/$categoryId/")
                .header("Cookie", getCookieString())
                .header("User-Agent", userAgent)
                .build()
            val html = repoClient.newCall(req).execute().body?.string() ?: return emptyMap()
            val doc = Jsoup.parse(html)


            val myItem = doc.select("a.tc-item").firstOrNull { item ->
                val href = item.attr("href")
                
                
                
                href.contains("id=$lotId") || href.contains("offer=$lotId")
            }

            if (myItem == null) {
                LogManager.addLogDebug("XD Dumper: лот $lotId не найден на странице категории — фильтрация по f-* недоступна")
                return emptyMap()
            }


            val filterFields = myItem.attributes()
                .filter { it.key.startsWith("data-f-") }
                .associate { attr ->
                    val key = attr.key.removePrefix("data-")
                    key to attr.value.trim().lowercase()
                }
                .filter { (_, v) -> v.isNotEmpty() }

            dumperLotFilterCache[lotId] = Pair(filterFields, now)
            LogManager.addLogDebug("XD Dumper: фильтры лота $lotId: $filterFields")
            filterFields
        } catch (e: Exception) {
            LogManager.addLogDebug("XD Dumper: ошибка при загрузке фильтров лота $lotId: ${e.message}")
            emptyMap()
        }
    }

    private fun isMatchingCompetitor(item: org.jsoup.nodes.Element, lotFilterFields: Map<String, String>, matchAllMethods: Boolean = true): Boolean {
        if (lotFilterFields.isEmpty()) return true

        val itemQuantityRaw = item.attr("data-f-quantity").trim().lowercase()
        val isOtherQuantity = itemQuantityRaw == "другое количество"

        for ((key, lotValue) in lotFilterFields) {
            if (key == "f-quantity2") continue

            if (matchAllMethods && (key == "f-method" || key == "f-type" || key.contains("способ"))) continue

            val itemValue = if (key == "f-quantity" && isOtherQuantity) {
                item.attr("data-f-quantity2").trim().lowercase()
            } else {
                item.attr("data-$key").trim().lowercase()
            }

            if (itemValue.isEmpty()) continue

            val lotNum = lotValue.replace(Regex("""[^0-9.]"""), "").toDoubleOrNull()
            val itemNum = itemValue.replace(Regex("""[^0-9.]"""), "").toDoubleOrNull()

            if (lotNum != null && itemNum != null) {
                val tolerance = maxOf(lotNum * 0.01, 1.0)
                if (kotlin.math.abs(itemNum - lotNum) > tolerance) return false
                continue
            }

            if (itemValue != lotValue) return false
        }
        return true
    }

    private suspend fun processDumperLot(config: DumperLotConfig) = withContext(Dispatchers.IO) {
        val myLots = getMyLots()
        val myCurrentLot = myLots.find { it.id == config.lotId }

        if (myCurrentLot == null || !myCurrentLot.isActive) {
            LogManager.addLogDebug("XD Dumper: Лот ${config.lotId} не найден или неактивен.")
            return@withContext
        }

        val commission = getCategoryCommission(config.categoryId)


        val activeProfile = getActiveAccount() ?: return@withContext
        val keywords = config.keywords.split("|").map { it.trim().lowercase() }.filter { it.isNotEmpty() }


        val lotFilterFields = getLotFilterFields(config.lotId, config.categoryId)

        val maxAttempts = if (config.aggressiveMode) 3 else 1

        for (attempt in 1..maxAttempts) {

            val req = Request.Builder()
                .url("https://funpay.com/lots/${config.categoryId}/")
                .header("Cookie", getCookieString())
                .header("User-Agent", userAgent)
                .build()
            val html = repoClient.newCall(req).execute().body?.string() ?: return@withContext
            val doc = Jsoup.parse(html)

            val competitors = mutableListOf<Double>()
            var position = 0


            val myLotItem = doc.select("a.tc-item").firstOrNull { it.attr("href").contains("id=${config.lotId}") }
            val currentPriceWithComm = myLotItem?.select(".tc-price")?.attr("data-s")?.toDoubleOrNull()
                ?: (myCurrentLot.price ?: 0.0) * commission

            doc.select("a.tc-item").forEach { item ->
                val sellerName = item.select(".media-user-name").text().trim()
                if (sellerName == activeProfile.username) return@forEach

                if (!isMatchingCompetitor(item, lotFilterFields, config.matchAllMethods)) return@forEach


                if (keywords.isNotEmpty()) {
                    val desc = item.select(".tc-desc-text").text().trim().lowercase()

                    val descForKeyword = if (config.matchAllMethods && desc.contains(",")) {
                        desc.substringBeforeLast(",").trim()
                    } else desc
                    if (keywords.none { descForKeyword.contains(it) }) {
                        LogManager.addLogDebug("XD Dumper: лот ${item.attr("href").substringAfter("id=").substringBefore("&")} отфильтрован keywords. desc='$desc' keywords=$keywords")
                        return@forEach
                    }
                }

                val starsCount = item.select(".rating-stars i.fas").size
                if (starsCount == 0 && config.ignoreZeroRating) return@forEach
                if (starsCount < config.ratingMin) return@forEach


                position++
                if (position > config.positionMax) return@forEach

                val competitorLotId = item.attr("href").substringAfter("id=").substringBefore("&")

                val finalPrice: Double = if (config.fastPriceCheck) {
                    fetchRealLotPrice(competitorLotId) ?: 9999999.0
                } else {
                    item.select(".tc-price").attr("data-s").toDoubleOrNull() ?: 9999999.0
                }

                if (finalPrice in config.priceMin..(config.priceMax + config.priceStep)) {
                    competitors.add(finalPrice)
                }
            }

            if (competitors.isEmpty()) {
                LogManager.addLogDebug("XD Dumper: Лот ${config.lotId} — конкурентов не найдено.")
                return@withContext
            }

            val minCompetitorPrice = competitors.minOrNull() ?: return@withContext


            var targetPrice = minCompetitorPrice - config.priceStep
            if (config.priceDivider > 1.0) {
                targetPrice -= (targetPrice % config.priceDivider)
            }
            targetPrice = targetPrice.coerceIn(config.priceMin, config.priceMax)
            if (targetPrice < 1.0) targetPrice = 1.0

            when {
                targetPrice < currentPriceWithComm - 0.01 -> {

                    updateLotPrice(config.lotId, targetPrice, commission)
                    LogManager.addLog("📈 XD Dumper: Лот ${config.lotId} поднят → ${"%.2f".format(targetPrice)}₽ | Мин. конкурент: ${"%.2f".format(minCompetitorPrice)}₽ | Текущая: ${"%.2f".format(currentPriceWithComm)}₽")

                    if (config.aggressiveMode && attempt < maxAttempts) {
                        delay(2000)
                        continue
                    }
                }
                targetPrice > currentPriceWithComm + 0.01 && config.autoRaise -> {

                    val diff = targetPrice - currentPriceWithComm
                    val percent = if (currentPriceWithComm > 0) (diff / currentPriceWithComm) * 100 else 100.0

                    if (targetPrice < minCompetitorPrice && diff <= 100.0 && percent <= 10.0) {
                        updateLotPrice(config.lotId, targetPrice, commission)
                        LogManager.addLog("📈 XD Dumper: Лот ${config.lotId} поднят → ${"%.2f".format(targetPrice)}₽")
                    } else {
                        LogManager.addLogDebug("XD Dumper: Лот ${config.lotId} — разрыв цен слишком большой, держим. (diff=${"%.2f".format(diff)}₽ / ${"%.1f".format(percent)}%)")
                    }
                }
                else -> {
                    LogManager.addLogDebug("XD Dumper: Лот ${config.lotId} — цена актуальна (${"%.2f".format(currentPriceWithComm)}₽).")
                }
            }
            break
        }
    }

    private suspend fun updateLotPrice(lotId: String, targetPriceForBuyer: Double, commission: Double) {

        var priceWithoutComm = targetPriceForBuyer / commission
        if (priceWithoutComm < 1.0) priceWithoutComm = 1.0

        val fieldsData = getLotFields(lotId)
        saveLotFields(lotId, fieldsData, mapOf("price" to String.format(Locale.US, "%.2f", priceWithoutComm)))
    }

    fun getAutoTicketSettings(): AutoTicketSettings {
        val json = prefs.getString("auto_ticket_settings", null) ?: return AutoTicketSettings()
        return try { gson.fromJson(json, AutoTicketSettings::class.java) } catch (e: Exception) { AutoTicketSettings() }
    }

    fun saveAutoTicketSettings(settings: AutoTicketSettings) =
        prefs.edit().putString("auto_ticket_settings", gson.toJson(settings)).apply()

    suspend fun getUnconfirmedOrders(ageHours: Int, alreadySent: Set<String>): List<String> = withContext(Dispatchers.IO) {
        try {
            val result = mutableListOf<String>()
            val url = "https://funpay.com/orders/trade?state=paid"
            val minAgeMs = ageHours.coerceAtLeast(0) * 3_600_000L
            val now = System.currentTimeMillis()
            var html = ""
            var cont: String? = null
            var page = 0
            // Страницы списка: FunPay отдаёт ~100 заказов, остальное по токену continue (как в Cardinal)
            do {
                val builder = Request.Builder().url(url)
                    .header("Cookie", getCookieString())
                    .header("User-Agent", userAgent)
                if (cont != null) {
                    builder.header("X-Requested-With", "XMLHttpRequest")
                        .post(FormBody.Builder().add("continue", cont).build())
                }
                val pageHtml = repoClient.newCall(builder.build()).execute().body?.string()
                if (pageHtml.isNullOrEmpty()) {
                    if (page == 0) {
                        LogManager.addLog("❌ AutoTicket: пустой ответ от страницы заказов")
                        return@withContext emptyList()
                    }
                    break
                }
                if (page == 0) html = pageHtml
                LogManager.addLogDebug("AutoTicket: страница заказов ${page + 1} загружена (${pageHtml.length} байт)")
                val doc = Jsoup.parse(pageHtml)
                doc.select("a.tc-item, .orders-table a[href*='/orders/']").forEach { item ->
                    val href = item.attr("href")
                    val orderId = Regex("/orders/([A-Za-z0-9]+)").find(href)?.groupValues?.get(1)
                        ?: item.select(".tc-id, .order-id").text().replace("#", "").trim()
                    // «Заказы старше N ч»: если дату не разобрали, заказ берём (как раньше)
                    val ts = FpDates.parse(item.select(".tc-date-time").text())
                    val oldEnough = ts == null || now - ts >= minAgeMs
                    if (orderId.isNotBlank() && orderId !in alreadySent && orderId !in result && oldEnough) result.add(orderId)
                }
                val next = doc.selectFirst("input[name=continue]")?.attr("value")?.takeIf { it.isNotBlank() }
                cont = if (next == cont) null else next
                page++
            } while (cont != null && page < 10)
            val parsedAny = Jsoup.parse(html).select("a.tc-item, .orders-table a[href*='/orders/']").isNotEmpty()
            if (result.isEmpty() && !parsedAny) {
                LogManager.addLogDebug("AutoTicket: основной парсер не нашёл заказов, пробуем резервный")
                
                Regex("/orders/([A-Z0-9]{8})/").findAll(html).forEach { m ->
                    val id = m.groupValues[1]
                    if (id !in alreadySent && id !in result) result.add(id)
                }
            }
            LogManager.addLog("🎫 AutoTicket: найдено ${result.size} неподтверждённых заказов")
            result
        } catch (e: Exception) {
            LogManager.addLog("❌ AutoTicket: ошибка получения заказов: ${e.message}")
            emptyList()
        }
    }

    suspend fun sendAutoSupportTickets(): AutoTicketResult = withContext(Dispatchers.IO) {
        val settings = getAutoTicketSettings()
        val alreadySent = settings.sentOrderIds.toSet()
        val today = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())
        val ticketsToday = if (settings.todayDate == today) settings.ticketsToday else 0
        val remaining = settings.dailyLimit - ticketsToday
        if (remaining <= 0) {
            val msg = "⛔ AutoTicket: дневной лимит (${settings.dailyLimit}) исчерпан"
            LogManager.addLog(msg)
            return@withContext AutoTicketResult(0, 0, msg)
        }
        val orderIds = getUnconfirmedOrders(settings.orderAgeHours, alreadySent)
        if (orderIds.isEmpty()) {
            LogManager.addLog("ℹ️ AutoTicket: нет заказов для отправки в ТП")
            return@withContext AutoTicketResult(0, 0, null)
        }
        val support = FunPaySupport(this@FunPayRepository)
        val initOk = try { support.init() } catch (e: Exception) { false }
        if (!initOk) {
            val msg = "❌ AutoTicket: не удалось подключиться к support.funpay.com"
            LogManager.addLog(msg)
            return@withContext AutoTicketResult(0, 0, msg)
        }
        val username = getActiveAccount()?.username ?: ""
        val chunks = orderIds.chunked(settings.maxOrdersPerTicket)
        var ticketsCreated = 0
        val sentIds = mutableListOf<String>()
        var lastError: String? = null
        for ((index, chunk) in chunks.withIndex()) {
            if (ticketsCreated >= remaining) {
                LogManager.addLog("⛔ AutoTicket: достигнут дневной лимит ($remaining тикетов)")
                break
            }
            if (index > 0) delay(2500)
            val idsStr = chunk.joinToString(", ")
            val message = "Здравствуйте! Прошу подтвердить заказы, ожидающие подтверждения: $idsStr. С уважением, $username!"
            val fieldValues = mapOf(
                "ticket[fields][1]" to username,
                "ticket[fields][2]" to idsStr,
                "ticket[fields][3]" to "2",
                "ticket[fields][5]" to "201"
            )
            try {
                val ticketId = support.createTicket("1", fieldValues, message)
                LogManager.addLog("✅ AutoTicket: тикет ${ticketId ?: "(без ID)"} создан для ${chunk.size} заказов ($idsStr)")
                sentIds.addAll(chunk)
                ticketsCreated++
            } catch (e: Exception) {
                val errMsg = e.message ?: "неизвестная ошибка"
                when {
                    errMsg.contains("лимит", ignoreCase = true) ||
                            errMsg.contains("1 запрос", ignoreCase = true) ||
                            errMsg.contains("limit", ignoreCase = true) -> {
                        LogManager.addLog("⛔ AutoTicket: FunPay вернул лимит — «$errMsg»")
                        LogManager.addLog("ℹ️ AutoTicket: FunPay разрешает только 1 тикет на подтверждение заказа в день")
                        lastError = errMsg
                        break
                    }
                    errMsg.contains("авторизац", ignoreCase = true) ||
                            errMsg.contains("401") || errMsg.contains("403") -> {
                        LogManager.addLog("❌ AutoTicket: ошибка авторизации в ТП — «$errMsg»")
                        lastError = errMsg
                        break
                    }
                    else -> {
                        LogManager.addLog("❌ AutoTicket: ошибка создания тикета — «$errMsg»")
                        lastError = errMsg
                    }
                }
            }
        }
        
        saveAutoTicketSettings(settings.copy(
            sentOrderIds = (alreadySent + sentIds).toList(),
            ticketsToday = ticketsToday + ticketsCreated,
            todayDate = today,
            lastRunAt = System.currentTimeMillis()
        ))
        AutoTicketResult(ticketsCreated, sentIds.size, lastError)
    }

    suspend fun checkAutoTicketCycle() {
        val settings = getAutoTicketSettings()
        if (!settings.enabled) return
        
        val intervalMs = maxOf(settings.autoIntervalHours, 1) * 3600_000L
        if (System.currentTimeMillis() - settings.lastRunAt < intervalMs) return
        // время запуска сохраняем сразу: если заказов нет или вышел ранний return, следующая
        // проверка всё равно будет через заданный интервал, а не на каждом проходе сервиса
        saveAutoTicketSettings(settings.copy(lastRunAt = System.currentTimeMillis()))
        LogManager.addLog("🤖 AutoTicket: запуск авто-цикла")
        val result = sendAutoSupportTickets()
        if (result.ticketsCreated > 0) {
            LogManager.addLog("✅ AutoTicket авто-цикл: ${result.ticketsCreated} тикетов, ${result.ordersProcessed} заказов")
        }
    }

    fun getOrderReminderSettings(): OrderReminderSettings {
        val json = prefs.getString("order_reminder_settings", null) ?: return OrderReminderSettings()
        return try { gson.fromJson(json, OrderReminderSettings::class.java) } catch (e: Exception) { OrderReminderSettings() }
    }

    fun saveOrderReminderSettings(settings: OrderReminderSettings) =
        prefs.edit().putString("order_reminder_settings", gson.toJson(settings)).apply()

    suspend fun translateLotDescriptionRuToEn(ruText: String): String? {
        if (ruText.isBlank()) return ruText
        return try {
            FpTranslate.translateRuToEn(ruText)
        } catch (e: Exception) {
            LogManager.addLog("❌ Ошибка перевода: ${e.message}")
            null
        }
    }

    fun getPendingReminders(): List<PendingOrderReminder> {
        val json = prefs.getString("pending_order_reminders", "[]") ?: return emptyList()
        return try {
            gson.fromJson(json, object : TypeToken<List<PendingOrderReminder>>() {}.type) ?: emptyList()
        } catch (e: Exception) { emptyList() }
    }

    fun savePendingReminders(reminders: List<PendingOrderReminder>) =
        prefs.edit().putString("pending_order_reminders", gson.toJson(reminders)).apply()

    suspend fun checkOrderReminders(chats: List<ChatItem>) {
        val settings = getOrderReminderSettings()
        if (!settings.enabled) return
        val currentTime = System.currentTimeMillis()
        val newOrderPhrases = listOf("оплатил заказ", "paid for order", "сплатив замовлення")
        val pendingReminders = getPendingReminders().toMutableList()
        val existingOrderIds = pendingReminders.map { it.orderId }.toSet()
        for (chat in chats) {
            val lastMsgLower = chat.lastMessage.lowercase()
            if (!newOrderPhrases.any { lastMsgLower.contains(it) }) continue
            val orderId = Regex("#([A-Za-z0-9]+)").find(chat.lastMessage)?.groupValues?.get(1) ?: continue
            PluginEngine.dispatchEvent("onNewOrder", """{"orderId": "$orderId", "chatId": "${chat.id}", "buyerName": "${chat.username}"}""")
            if (orderId in existingOrderIds) continue
            if (wasEventProcessed(chat.id, orderId, "reminder_scheduled")) continue
            val remindAt = currentTime + settings.delayHours * 3600_000L
            pendingReminders.add(PendingOrderReminder(
                orderId = orderId, chatId = chat.id, buyerName = chat.username,
                placedAt = currentTime, remindAt = remindAt
            ))
            markEventAsProcessed(chat.id, orderId, "reminder_scheduled")
            LogManager.addLogDebug("⏰ Reminder: запланировано для #$orderId (${chat.username}) через ${settings.delayHours}ч")
        }
        savePendingReminders(pendingReminders)
        val toRemove = mutableListOf<PendingOrderReminder>()
        for (reminder in pendingReminders) {
            if (currentTime < reminder.remindAt) continue
            if (wasEventProcessed(reminder.chatId, reminder.orderId, "confirm")) {
                LogManager.addLogDebug("⏭️ Reminder: #${reminder.orderId} уже подтверждён, пропускаем")
                toRemove.add(reminder)
                continue
            }
            if (wasEventProcessed(reminder.chatId, reminder.orderId, "reminder_sent")) {
                toRemove.add(reminder)
                continue
            }
            val finalText = settings.message
                .replace("\$username", reminder.buyerName)
                .replace("\$order_id", reminder.orderId)
            LogManager.addLog("⏰ Reminder: отправляем напоминание ${reminder.buyerName} (#${reminder.orderId})")
            val success = sendMessage(reminder.chatId, finalText)
            if (success) {
                markEventAsProcessed(reminder.chatId, reminder.orderId, "reminder_sent")
                LogManager.addLog("✅ Reminder: напоминание отправлено (#${reminder.orderId})")
                if (getReadMarkSettings().markAfterOrderReminder) markChatAsRead(reminder.chatId)
                toRemove.add(reminder)
            } else {
                LogManager.addLog("❌ Reminder: не удалось отправить напоминание (#${reminder.orderId})")
            }
            delay(1200)
        }
        if (toRemove.isNotEmpty()) {
            savePendingReminders(pendingReminders.filterNot { it in toRemove })
        }
    }
}

data class UserProfile(
    val id: String,
    val username: String,
    val avatarUrl: String,
    val isOnline: Boolean,
    val totalBalance: String,
    val activeSales: Int,
    val activePurchases: Int,
    val rating: Double,
    val reviewCount: Int,
    val registeredDate: String
)

suspend fun FunPayRepository.getSelfProfile(): UserProfile? = selfProfileFromApi(yearOnly = false)

/**
 * Свой профиль из GET /api/account/get (ник, аватар, баланс, рейтинг, отзывы, дата регистрации)
 * и счётчиков заказов из runner. Главную страницу и страницу профиля больше не загружаем.
 * Ответ account/get младше минуты берём из памяти.
 */
suspend fun FunPayRepository.selfProfileFromApi(yearOnly: Boolean): UserProfile? = withContext(Dispatchers.IO) {
    try {
        val (_, userId) = getCsrfAndId() ?: return@withContext null
        val acc = freshAccountJson() ?: return@withContext null
        val currency = acc.optString("currency").takeIf { it.isNotBlank() && it != "null" } ?: "RUB"
        val amount = acc.optJSONObject("balances")?.optJSONObject(currency)?.optString("amount")?.toBigDecimalOrNull()
        val sign = mapOf("RUB" to "₽", "USD" to "$", "EUR" to "€")[currency] ?: currency
        val balanceText = amount?.let {
            val sym = java.text.DecimalFormatSymbols(Locale("ru")).apply { groupingSeparator = ' '; decimalSeparator = ',' }
            java.text.DecimalFormat("#,##0.##", sym).format(it) + " " + sign
        } ?: ""
        val avatar = acc.optJSONObject("avatar")?.let { it.optString("large_url").ifBlank { it.optString("small_url") } }
            ?.takeIf { it.isNotBlank() } ?: "https://funpay.com/img/layout/avatar.png"
        val created = acc.optString("created_at")
        val regDate = runCatching {
            val d = java.time.OffsetDateTime.parse(created).atZoneSameInstant(java.time.ZoneId.systemDefault())
            if (yearOnly) "На сайте с ${d.year} года"
            else d.format(java.time.format.DateTimeFormatter.ofPattern("d MMMM yyyy", Locale("ru")))
        }.getOrDefault(if (yearOnly) "неизвестного" else "")
        val counters = ordersCounters()
        UserProfile(
            id = userId,
            username = acc.optString("username").ifBlank { "Unknown" },
            avatarUrl = avatar,
            isOnline = true,
            totalBalance = balanceText,
            activeSales = counters?.first ?: 0,
            activePurchases = counters?.second ?: 0,
            rating = acc.optDouble("rating", 0.0).takeIf { !it.isNaN() } ?: 0.0,
            reviewCount = acc.optInt("review_count", 0),
            registeredDate = regDate
        )
    } catch (e: Exception) {
        null
    }
}

object CallNotificationManager {
    private const val CHANNEL_ID = "fp_call_channel_v1"
    private const val CHANNEL_NAME = "Вызов продавца"

    private fun ensureChannel(context: android.content.Context) {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.O) return
        val mgr = context.getSystemService(android.app.NotificationManager::class.java) ?: return
        if (mgr.getNotificationChannel(CHANNEL_ID) != null) return

        val soundUri = try {
            android.media.RingtoneManager.getDefaultUri(android.media.RingtoneManager.TYPE_RINGTONE)
        } catch (_: Exception) {
            android.media.RingtoneManager.getDefaultUri(android.media.RingtoneManager.TYPE_NOTIFICATION)
        }
        val audioAttrs = android.media.AudioAttributes.Builder()
            .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .setUsage(android.media.AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
            .build()

        val channel = android.app.NotificationChannel(
            CHANNEL_ID,
            CHANNEL_NAME,
            android.app.NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Срочные вызовы продавца через команды в чате"
            setSound(soundUri, audioAttrs)
            enableLights(true)
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 600, 300, 600, 300, 600)
            lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
        }
        mgr.createNotificationChannel(channel)
    }

    fun showCallNotification(
        context: android.content.Context,
        chatId: String,
        username: String,
        avatarUrl: String?,
        triggerPhrase: String,
        messageText: String,
        style: String = "notification"
    ) {
        ensureChannel(context)

        val notifId = ("call_$chatId").hashCode()

        
        val openIntent = android.content.Intent(context, MainActivity::class.java).apply {
            flags = android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra("chat_id", chatId)
            putExtra("chat_username", username)
            putExtra("from_call_notification", true)
        }
        val openPending = android.app.PendingIntent.getActivity(
            context, notifId, openIntent,
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_MUTABLE
        )

        
        val dismissIntent = android.content.Intent(context, CallDismissReceiver::class.java).apply {
            putExtra("call_notification_id", notifId)
        }
        val dismissPending = android.app.PendingIntent.getBroadcast(
            context, notifId + 1, dismissIntent,
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_MUTABLE
        )

        
        val isFullscreen = style == "fullscreen"
        val fullscreenIntent = android.content.Intent(context, IncomingCallActivity::class.java).apply {
            flags = android.content.Intent.FLAG_ACTIVITY_NEW_TASK or
                    android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    android.content.Intent.FLAG_ACTIVITY_NO_HISTORY
            putExtra("chat_id", chatId)
            putExtra("chat_username", username)
            putExtra("trigger_phrase", triggerPhrase)
            putExtra("message_text", messageText)
            putExtra("avatar_url", avatarUrl)
            putExtra("notification_id", notifId)
        }
        val fullscreenPending = android.app.PendingIntent.getActivity(
            context, notifId + 2, fullscreenIntent,
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_MUTABLE
        )

        val builder = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            android.app.Notification.Builder(context, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            android.app.Notification.Builder(context)
        }

        val title = "📞 Вызов от $username"
        val subtitle = "Команда «$triggerPhrase». Сообщение: $messageText"

        builder
            .setSmallIcon(R.mipmap.ic_launcher_foreground)
            .setContentTitle(title)
            .setContentText(subtitle)
            .setStyle(android.app.Notification.BigTextStyle().bigText(subtitle))
            .setContentIntent(if (isFullscreen) fullscreenPending else openPending)
            .setAutoCancel(true)
            .setOngoing(isFullscreen)
            .addAction(
                android.R.drawable.sym_action_call,
                "Ответить",
                openPending
            )
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                "Отклонить",
                dismissPending
            )

        if (isFullscreen) {
            
            builder.setFullScreenIntent(fullscreenPending, true)
        }

        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.LOLLIPOP) {
            builder.setCategory(android.app.Notification.CATEGORY_CALL)
            builder.setVisibility(android.app.Notification.VISIBILITY_PUBLIC)
        }
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.O) {
            @Suppress("DEPRECATION")
            builder.setPriority(android.app.Notification.PRIORITY_MAX)
            @Suppress("DEPRECATION")
            builder.setDefaults(android.app.Notification.DEFAULT_ALL)
        }

        try {
            context.getSystemService(android.app.NotificationManager::class.java)
                ?.notify(notifId, builder.build())
        } catch (_: Exception) {}
    }
}

class CallDismissReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(context: android.content.Context?, intent: android.content.Intent?) {
        val id = intent?.getIntExtra("call_notification_id", -1) ?: -1
        if (id == -1 || context == null) return
        try {
            context.getSystemService(android.app.NotificationManager::class.java)?.cancel(id)
        } catch (_: Exception) {}
    }
}
class IncomingCallActivity : androidx.activity.ComponentActivity() {

    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)

        
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                android.view.WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                        android.view.WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
                        android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or
                        android.view.WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD
            )
        }

        val chatId = intent.getStringExtra("chat_id") ?: ""
        val username = intent.getStringExtra("chat_username") ?: "Покупатель"
        val triggerPhrase = intent.getStringExtra("trigger_phrase") ?: ""
        val messageText = intent.getStringExtra("message_text") ?: ""
        val avatarUrl = intent.getStringExtra("avatar_url")
        val notifId = intent.getIntExtra("notification_id", -1)

        
        val ringtone: android.media.Ringtone? = try {
            val uri = android.media.RingtoneManager.getDefaultUri(android.media.RingtoneManager.TYPE_RINGTONE)
            android.media.RingtoneManager.getRingtone(applicationContext, uri)?.also { it.play() }
        } catch (_: Exception) { null }

        
        val vibrator = try {
            getSystemService(android.content.Context.VIBRATOR_SERVICE) as? android.os.Vibrator
        } catch (_: Exception) { null }
        try {
            val pattern = longArrayOf(0, 800, 800, 800, 800, 800, 800)
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                vibrator?.vibrate(android.os.VibrationEffect.createWaveform(pattern, 0))
            } else {
                @Suppress("DEPRECATION")
                vibrator?.vibrate(pattern, 0)
            }
        } catch (_: Exception) {}

        fun stopSignaling() {
            try { ringtone?.stop() } catch (_: Exception) {}
            try { vibrator?.cancel() } catch (_: Exception) {}
        }

        
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme()
            ) {
                IncomingCallScreen(
                    username = username,
                    avatarUrl = avatarUrl,
                    triggerPhrase = triggerPhrase,
                    messageText = messageText,
                    onAccept = {
                        stopSignaling()
                        try {
                            if (notifId != -1) {
                                getSystemService(android.app.NotificationManager::class.java)?.cancel(notifId)
                            }
                        } catch (_: Exception) {}
                        val openIntent = android.content.Intent(this, MainActivity::class.java).apply {
                            flags = android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP
                            putExtra("chat_id", chatId)
                            putExtra("chat_username", username)
                            putExtra("from_call_notification", true)
                        }
                        startActivity(openIntent)
                        finish()
                    },
                    onReject = {
                        stopSignaling()
                        try {
                            if (notifId != -1) {
                                getSystemService(android.app.NotificationManager::class.java)?.cancel(notifId)
                            }
                        } catch (_: Exception) {}
                        finish()
                    }
                )
            }
        }
    }
}

@androidx.compose.runtime.Composable
private fun IncomingCallScreen(
    username: String,
    avatarUrl: String?,
    triggerPhrase: String,
    messageText: String,
    onAccept: () -> Unit,
    onReject: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        Color(0xFF1A1A2E),
                        Color(0xFF16213E),
                        Color(0xFF0F1419)
                    )
                )
            )
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 24.dp, vertical = 48.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(modifier = Modifier.height(32.dp))

            Text(
                "Вызов продавца",
                color = Color.White.copy(alpha = 0.7f),
                fontSize = 15.sp
            )

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                "Команда «$triggerPhrase»",
                color = Color.White.copy(alpha = 0.55f),
                fontSize = 13.sp
            )

            Spacer(modifier = Modifier.height(32.dp))

            
            Box(
                modifier = Modifier
                    .size(160.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.1f)),
                contentAlignment = Alignment.Center
            ) {
                if (!avatarUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = avatarUrl,
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop
                    )
                } else {
                    Text(
                        username.take(2).uppercase(),
                        color = Color.White,
                        fontSize = 48.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Spacer(modifier = Modifier.height(24.dp))

            Text(
                username,
                color = Color.White,
                fontSize = 32.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(12.dp))

            if (messageText.isNotBlank()) {
                Text(
                    "«${messageText.take(120)}${if (messageText.length > 120) "…" else ""}»",
                    color = Color.White.copy(alpha = 0.75f),
                    fontSize = 15.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 12.dp)
                )
            }

            
            Spacer(modifier = Modifier.weight(1f))

            
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    IconButton(
                        onClick = onReject,
                        modifier = Modifier
                            .size(72.dp)
                            .background(Color(0xFFFF3B30), CircleShape)
                    ) {
                        Icon(
                            imageVector = Icons.Default.CallEnd,
                            contentDescription = "Сбросить",
                            tint = Color.White,
                            modifier = Modifier.size(32.dp)
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        "Сбросить",
                        color = Color.White.copy(alpha = 0.8f),
                        fontSize = 13.sp
                    )
                }

                
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    IconButton(
                        onClick = onAccept,
                        modifier = Modifier
                            .size(72.dp)
                            .background(Color(0xFF34C759), CircleShape)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Call,
                            contentDescription = "Ответить",
                            tint = Color.White,
                            modifier = Modifier.size(32.dp)
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        "Ответить",
                        color = Color.White.copy(alpha = 0.8f),
                        fontSize = 13.sp
                    )
                }
            }

            
            
            Spacer(modifier = Modifier.height(48.dp))
        }
    }
}

data class PaymentMethod(
    val id: String,          
    val title: String,       
    val priceStr: String,    
    val priceValue: Double,  
    val unit: String         
)

data class LotPreview(
    val offerId: String,
    val title: String,
    val shortDesc: String,
    val priceText: String,
    val priceGuard: String,
    val csrfToken: String,
    val type: String,
    val sellerId: String,
    val sellerName: String,
    val sellerAvatar: String,
    val params: List<Pair<String, String>>,
    val paymentMethods: List<PaymentMethod>,
    val isAvailable: Boolean,
    val unavailableReason: String? = null,
    val balanceRub: Double = 0.0,
    val balanceUsd: Double = 0.0
)

data class DraftOrder(
    val csrfToken: String,
    val type: String,
    val method: String,
    val gate: String,
    val offerId: String,
    val priceGuard: String,
    val amount: String,
    val player: String,
    val deductedFromBalance: String,
    val leftToPay: String,
    val title: String
)

sealed class OrderNewResult {
    data class Redirect(val orderUrl: String, val orderId: String) : OrderNewResult()
    data class Error(val message: String) : OrderNewResult()
}

suspend fun FunPayRepository.fetchLotPreview(offerId: String): LotPreview? =
    withContext(Dispatchers.IO) {
        try {
            val ua = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/109.0.0.0 Safari/537.36"
            val resp = api.getLotPage(offerId, getCookieString(), ua)
            val html = resp.body()?.string().orEmpty()
            if (html.isBlank()) return@withContext null

            val doc = Jsoup.parse(html)
            val form = doc.select("form[action\$=orders/new]").first()

            val csrf = form?.select("input[name=csrf_token]")?.attr("value").orEmpty()
            val pg = form?.select("input[name=price_guard]")?.attr("value").orEmpty()
            val type = form?.select("input[name=type]")?.attr("value").orEmpty().ifEmpty { "lot" }

            val title = doc.select(".page-header h1").first()?.text()?.trim().orEmpty()
            val shortDesc = doc.select(".param-list .param-item")
                .firstOrNull { it.select("h5").text().contains("Краткое описание") }
                ?.select("div")?.last()?.text()?.trim().orEmpty()

            val priceText = doc.select(".payment-value").firstOrNull()?.text()?.trim().orEmpty()

            val params = doc.select(".param-list .param-item").mapNotNull { item ->
                val k = item.select("h5").first()?.text()?.trim() ?: return@mapNotNull null
                val v = item.select("div.text-bold, > div:not(h5)").first()?.text()?.trim()
                    ?: return@mapNotNull null

                val lowerK = k.lowercase()
                if (lowerK.contains("с вашего баланса") ||
                    lowerK.contains("останется оплатить") ||
                    lowerK.contains("с баланса спишется") ||
                    lowerK.contains("deducted from your balance") ||
                    lowerK.contains("left to pay")
                ) {
                    return@mapNotNull null
                }

                if (k.isEmpty() || v.isEmpty() || v == k) null else k to v
            }

            val selectEl = form?.select("select[name=method]")?.first()
            val balanceRub = selectEl?.attr("data-balance-rub")?.toDoubleOrNull() ?: 0.0
            val balanceUsd = selectEl?.attr("data-balance-usd")?.toDoubleOrNull() ?: 0.0

            val methods = form?.select("select[name=method] option")
                ?.mapNotNull { opt ->
                    val mid = opt.attr("value")
                    if (mid.isEmpty() || mid == "0") return@mapNotNull null

                    val mUnit = opt.attr("data-unit")
                    val factorsStr = opt.attr("data-factors")
                    val factors = factorsStr.split(",")
                    val basePrice  = factors.getOrNull(0)?.toDoubleOrNull() ?: 0.0
                    val multiplier = factors.getOrNull(1)?.toDoubleOrNull() ?: 1.0
                    val mPriceValue = if (basePrice > 0.0) basePrice * multiplier else 0.0

                    val contentHtml = opt.attr("data-content")
                    val cDoc = if (contentHtml.isNotEmpty()) Jsoup.parseBodyFragment(contentHtml) else null
                    val mTitle = cDoc?.select(".payment-title")?.text()?.trim() ?: opt.text().trim()
                    val mPriceStr = cDoc?.select(".payment-value")?.text()?.trim()
                        ?: if (mPriceValue > 0.0) String.format(java.util.Locale.US, "%.2f %s", mPriceValue, mUnit) else ""

                    if (mPriceValue <= 0.0) return@mapNotNull null

                    PaymentMethod(
                        id = mid,
                        title = mTitle.ifEmpty { "Метод #$mid" },
                        priceStr = mPriceStr.ifEmpty { String.format(java.util.Locale.US, "%.2f %s", mPriceValue, mUnit) },
                        priceValue = mPriceValue,
                        unit = mUnit
                    )
                }.orEmpty()

            val chatHeader = doc.select(".chat .media-user-name a, .param-item-chat .media-user-name a, .offer-chat .media-user-name a").first()
            var sellerName = chatHeader?.text()?.trim().orEmpty()
            var sellerHref = chatHeader?.attr("href").orEmpty()

            if (sellerName.isEmpty()) {
                val altBlock = doc.select(".offer-seller .media-user-name a, .seller-block .media-user-name a, .page-content-col .media-user-name a, aside .media-user-name a").first()
                sellerName = altBlock?.text()?.trim().orEmpty()
                sellerHref = altBlock?.attr("href").orEmpty()
            }

            val sellerId = Regex("/users/(\\d+)").find(sellerHref)?.groupValues?.getOrNull(1).orEmpty()

            var sellerAvatar = doc.select(".chat .media-left img, .offer-chat .media-left img").attr("src")
            if (sellerAvatar.isEmpty()) {
                sellerAvatar = doc.select(".offer-seller .media-left img, .seller-block img, aside .media-left img").attr("src")
            }
            if (sellerAvatar.startsWith("/")) sellerAvatar = "https://funpay.com$sellerAvatar"
            if (sellerAvatar.isBlank()) sellerAvatar = "https://funpay.com/img/layout/avatar.png"

            val isAvailable = form != null && pg.isNotEmpty() && csrf.isNotEmpty() && methods.isNotEmpty()
            val unavailable = when {
                form == null -> "Форма покупки недоступна (возможно, продавец в оффлайне)"
                methods.isEmpty() -> "Нет доступных способов оплаты"
                else -> null
            }

            LotPreview(
                offerId = offerId, title = title.ifEmpty { "Лот #$offerId" }, shortDesc = shortDesc,
                priceText = priceText, priceGuard = pg, csrfToken = csrf, type = type,
                sellerId = sellerId, sellerName = sellerName, sellerAvatar = sellerAvatar,
                params = params, paymentMethods = methods, isAvailable = isAvailable,
                unavailableReason = unavailable, balanceRub = balanceRub, balanceUsd = balanceUsd
            )
        } catch (e: Exception) {
            LogManager.addLogDebug("fetchLotPreview failed: ${e.message}")
            null
        }
    }

suspend fun FunPayRepository.checkoutDraftOrder(
    lot: LotPreview,
    methodId: String,
    amount: Int,
    sum: Double
): Result<DraftOrder> = withContext(Dispatchers.IO) {
    try {
        val ua = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/109.0.0.0 Safari/537.36"
        val sumStr = String.format(Locale.US, "%.2f", sum)

        
        val formAjax = FormBody.Builder()
            .add("csrf_token", lot.csrfToken)
            .add("type", lot.type)
            .add("preview", "1")
            .add("offer_id", lot.offerId)
            .add("price_guard", lot.priceGuard)
            .add("username", "")
            .add("method", methodId)
            .add("amount", amount.toString())
            .add("sum", sumStr)
            .build()

        val reqAjax = Request.Builder()
            .url("https://funpay.com/orders/new")
            .post(formAjax)
            .header("Cookie", getCookieString())
            .header("User-Agent", ua)
            .header("X-Requested-With", "XMLHttpRequest") 
            .build()

        val respAjax = repoClient.newCall(reqAjax).execute()
        val rawAjax = respAjax.body?.string().orEmpty()

        val json = try { JSONObject(rawAjax) } catch (e: Exception) { JSONObject() }
        if (json.optBoolean("error", false)) {
            val errorMsg = json.optString("msg", "Ошибка валидации цены FunPay")
            return@withContext Result.failure(Exception(errorMsg))
        }

        
        val formFull = FormBody.Builder()
            .add("csrf_token", lot.csrfToken)
            .add("type", lot.type)
            .add("preview", "1")
            .add("offer_id", lot.offerId)
            .add("price_guard", lot.priceGuard)
            .add("username", "")
            .add("method", methodId)
            .add("amount", amount.toString())
            .add("sum", sumStr)
            .build()

        val reqFull = Request.Builder()
            .url("https://funpay.com/orders/new")
            .post(formFull)
            .header("Cookie", getCookieString())
            .header("User-Agent", ua)
            .header("Referer", "https://funpay.com/lots/offer?id=${lot.offerId}")
            .build()

        val respFull = repoClient.newCall(reqFull).execute()
        updateSession(respFull)
        val html = respFull.body?.string().orEmpty()

        val doc = Jsoup.parse(html)
        val paymentForm = doc.select("form.js-form-payment").first()

        if (paymentForm == null) {
            val errorAlert = doc.select(".alert-danger, .error-message, .help-block").text()
            return@withContext Result.failure(Exception(errorAlert.ifBlank { "Не удалось загрузить страницу подтверждения." }))
        }

        val csrf = paymentForm.select("input[name=csrf_token]").attr("value")
        val type = paymentForm.select("input[name=type]").attr("value")
        val method = paymentForm.select("input[name=method]").attr("value")
        val gate = paymentForm.select("input[name=gate]").attr("value")
        val offer = paymentForm.select("input[name=offer_id]").attr("value")
        val pg = paymentForm.select("input[name=price_guard]").attr("value")
        val amt = paymentForm.select("input[name=amount]").attr("value")
        val player = paymentForm.select("input[name=player]").attr("value")

        val deducted = doc.select(".js-balance-pay").first()?.text() ?: "0.00"
        val leftToPay = doc.select(".js-payment-sum").first()?.text() ?: "0.00"
        val unit = doc.select(".js-balance-unit").first()?.text() ?: "₽"

        Result.success(DraftOrder(
            csrfToken = csrf, type = type, method = method, gate = gate,
            offerId = offer, priceGuard = pg, amount = amt, player = player,
            deductedFromBalance = "$deducted $unit", leftToPay = "$leftToPay $unit",
            title = doc.select(".page-header").text().trim()
        ))
    } catch (e: Exception) {
        Result.failure(e)
    }
}

suspend fun FunPayRepository.payDraftOrder(draft: DraftOrder): Result<OrderNewResult> = withContext(Dispatchers.IO) {
    try {
        val ua = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/109.0.0.0 Safari/537.36"
        val form = FormBody.Builder()
            .add("csrf_token", draft.csrfToken)
            .add("type", draft.type)
            .add("method", draft.method)
            .add("gate", draft.gate)
            .add("offer_id", draft.offerId)
            .add("price_guard", draft.priceGuard)
            .add("amount", draft.amount)
            .add("player", draft.player)
            .build()

        val req = Request.Builder()
            .url("https://funpay.com/orders/new")
            .post(form)
            .header("Cookie", getCookieString())
            .header("User-Agent", ua)
            .header("X-Requested-With", "XMLHttpRequest")
            .build()

        val resp = repoClient.newCall(req).execute()
        updateSession(resp)
        val raw = resp.body?.string().orEmpty()

        val json = try { JSONObject(raw) } catch (e: Exception) { return@withContext Result.failure(Exception("Неверный ответ сервера: $raw")) }

        if (json.optBoolean("error", false)) {
            return@withContext Result.failure(Exception(json.optString("msg", "Ошибка оплаты")))
        }

        
        val formHtml = json.optString("form", "")
        if (formHtml.isNotBlank()) {
            val actionMatch = Regex("action=\"([^\"]+)\"").find(formHtml)
            if (actionMatch != null) {
                val actionUrl = actionMatch.groupValues[1]
                val oidMatch = Regex("/orders/([A-Za-z0-9]+)").find(actionUrl)
                val oid = oidMatch?.groupValues?.getOrNull(1).orEmpty()
                return@withContext Result.success(OrderNewResult.Redirect(actionUrl, oid))
            }
        }

        
        val url = json.optString("url", "")
        if (url.isNotBlank()) {
            val oid = Regex("/orders/([A-Za-z0-9]+)").find(url)?.groupValues?.getOrNull(1).orEmpty()
            return@withContext Result.success(OrderNewResult.Redirect(url, oid))
        }

        Result.failure(Exception("FunPay не вернул ссылку. Ответ: $raw"))
    } catch (e: Exception) {
        Result.failure(e)
    }
}

suspend fun FunPayRepository.confirmOrder(orderId: String): Boolean = withContext(Dispatchers.IO) {
    try {
        val appData = getCsrfAndId() ?: return@withContext false
        val form = FormBody.Builder()
            .add("csrf_token", appData.first)
            .add("id", orderId)
            .build()

        val req = Request.Builder()
            .url("https://funpay.com/orders/complete")
            .post(form)
            .header("Cookie", getCookieString())
            .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/109.0.0.0 Safari/537.36")
            .header("X-Requested-With", "XMLHttpRequest")
            .build()

        val response = repoClient.newCall(req).execute()
        updateSession(response)
        response.isSuccessful
    } catch (e: Exception) {
        false
    }
}