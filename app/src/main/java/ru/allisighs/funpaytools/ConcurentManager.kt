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

import android.content.Context
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.delay
import java.util.UUID
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random



/**
 * Одна "игра" / назначение публикации. По сути — это пара (название, nodeId общего чата).
 * nodeId парсится из URL вида https://funpay.com/chat/?node=XXX
 */
data class ConcurentGame(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "Общий чат",
    val nodeId: String = "flood",
    val url: String = "https://funpay.com/chat/?node=flood",
    val enabled: Boolean = true
)

/** Одно рекламное сообщение (текст). Плейсхолдеры поддерживаются (см. processTemplateVariables). */
data class ConcurentMessage(
    val id: String = UUID.randomUUID().toString(),
    val text: String = "",
    val enabled: Boolean = true,
    
    
    val targetGameIds: List<String> = emptyList()
)

/** Статистика: кольцевой буфер событий за сутки, чтобы рисовать график/счётчик. */
data class ConcurentStatEvent(
    val timestamp: Long,
    val success: Boolean,
    val nodeId: String
)

/** Главные настройки Concurent. Всё хранится как JSON в funpay_prefs. */
data class ConcurentSettings(
    val enabled: Boolean = false,

    
    val intervalSeconds: Int = 1800,

    
    val jitterPercent: Int = 15,

    
    val pauseOnBusy: Boolean = true,

    
    val pauseOnSchedule: Boolean = false,

    
    val quietHoursEnabled: Boolean = false,
    val quietFromHour: Int = 2,
    val quietToHour: Int = 7,

    
    val messageMode: String = "sequence",

    
    
    val gameMode: String = "sequence",

    
    val aiRewriteEnabled: Boolean = false,

    
    val stopAfterCount: Int = 0,

    
    val currentMessageIndex: Int = 0,
    val currentGameIndex: Int = 0,
    val postsSinceEnable: Int = 0,
    val lastPostAt: Long = 0L,
    val nextPostAt: Long = 0L,

    
    val messages: List<ConcurentMessage> = listOf(
        ConcurentMessage(text = "🔥 Лучшие цены на FunPay — пишите в ЛС!")
    ),
    val games: List<ConcurentGame> = listOf(
        ConcurentGame(name = "Общий чат", nodeId = "flood", url = "https://funpay.com/chat/?node=flood")
    ),

    
    val stats: List<ConcurentStatEvent> = emptyList()
)



object ConcurentManager {
    private const val PREFS_NAME = "funpay_prefs"
    private const val KEY = "concurent_settings_v2"
    private val gson = Gson()

    
    const val MIN_INTERVAL = 10
    const val MAX_INTERVAL = 24 * 3600

    
    const val SAFE_INTERVAL = 1800 

    fun getSettings(context: Context): ConcurentSettings {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val json = prefs.getString(KEY, null) ?: return ConcurentSettings()
        return try {
            gson.fromJson(json, ConcurentSettings::class.java) ?: ConcurentSettings()
        } catch (e: Exception) {
            LogManager.addLogDebug("⚠️ Concurent: ошибка парсинга настроек — сбрасываю. ${e.message}")
            ConcurentSettings()
        }
    }

    fun saveSettings(context: Context, settings: ConcurentSettings) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY, gson.toJson(settings)).apply()
    }

    /** Сбрасываем прогресс (индексы, счётчики) — обычно при включении. */
    fun resetProgress(context: Context) {
        val s = getSettings(context)
        saveSettings(context, s.copy(
            currentMessageIndex = 0,
            currentGameIndex = 0,
            postsSinceEnable = 0,
            lastPostAt = 0L,
            nextPostAt = System.currentTimeMillis() + s.intervalSeconds * 1000L
        ))
    }

    /** Пора ли публиковать прямо сейчас? */
    fun shouldPostNow(context: Context, settings: ConcurentSettings): Boolean {
        if (!settings.enabled) return false
        if (settings.messages.none { it.enabled && it.text.isNotBlank() }) return false
        if (settings.games.none { it.enabled && it.nodeId.isNotBlank() }) return false

        
        if (settings.stopAfterCount > 0 && settings.postsSinceEnable >= settings.stopAfterCount) {
            return false
        }

        
        if (settings.quietHoursEnabled && isInQuietHours(settings)) {
            return false
        }

        
        if (settings.pauseOnBusy) {
            try {
                val busy = ChatFolderManager.getBusyMode(context)
                if (busy.enabled) return false
            } catch (_: Exception) {}
        }
        if (settings.pauseOnSchedule) {
            try {
                val slot = ChatFolderManager.getActiveScheduleSlot(context)
                if (slot != null) return false
            } catch (_: Exception) {}
        }

        
        val now = System.currentTimeMillis()
        if (settings.lastPostAt == 0L) return true 
        return now >= settings.nextPostAt
    }

    private fun isInQuietHours(s: ConcurentSettings): Boolean {
        val cal = java.util.Calendar.getInstance()
        val hour = cal.get(java.util.Calendar.HOUR_OF_DAY)
        val from = s.quietFromHour.coerceIn(0, 23)
        val to = s.quietToHour.coerceIn(0, 23)
        return if (from == to) false
        else if (from < to) hour in from until to
        else hour >= from || hour < to 
    }

    /** Считаем время следующей публикации с учётом джиттера. */
    fun scheduleNextPost(settings: ConcurentSettings): Long {
        val base = settings.intervalSeconds.coerceAtLeast(MIN_INTERVAL) * 1000L
        val jitter = settings.jitterPercent.coerceIn(0, 50)
        val offset = if (jitter == 0) 0L else {
            val delta = base * jitter / 100
            Random.nextLong(-delta, delta + 1)
        }
        return System.currentTimeMillis() + max(MIN_INTERVAL * 1000L, base + offset)
    }

    /**
     * Выбираем следующее сообщение и игру согласно режимам ротации.
     * Возвращает (game, message, newMsgIndex, newGameIndex).
     *
     * Новая логика: если у сообщения задан targetGameIds — текущая игра должна быть в этом списке,
     * иначе пропускаем сообщение и берём следующее. Если ни одно подходящее не найдено —
     * берём следующую игру и повторяем.
     */
    fun pickNext(settings: ConcurentSettings): NextPick? {
        val activeMessages = settings.messages.filter { it.enabled && it.text.isNotBlank() }
        val activeGames = settings.games.filter { it.enabled && it.nodeId.isNotBlank() }
        if (activeMessages.isEmpty() || activeGames.isEmpty()) return null

        var msgIdx = settings.currentMessageIndex.coerceAtLeast(0) % activeMessages.size
        var gameIdx = settings.currentGameIndex.coerceAtLeast(0) % activeGames.size

        
        fun messageFitsGame(msg: ConcurentMessage, game: ConcurentGame): Boolean {
            return msg.targetGameIds.isEmpty() || msg.targetGameIds.contains(game.id)
        }

        
        if (settings.messageMode == "random" || settings.gameMode == "random") {
            val shuffledGames = activeGames.shuffled()
            for (game in shuffledGames) {
                val candidates = activeMessages.filter { messageFitsGame(it, game) }
                if (candidates.isNotEmpty()) {
                    val message = if (settings.messageMode == "random") candidates.random()
                    else activeMessages[msgIdx].takeIf { messageFitsGame(it, game) } ?: candidates.first()
                    val actualMsgIdx = activeMessages.indexOf(message)
                    val actualGameIdx = activeGames.indexOf(game)
                    val nextMsgIdx = (actualMsgIdx + 1) % activeMessages.size
                    val nextGameIdx = when (settings.gameMode) {
                        "each_post" -> (actualGameIdx + 1) % activeGames.size
                        "sequence" -> if (nextMsgIdx == 0) (actualGameIdx + 1) % activeGames.size else actualGameIdx
                        else -> actualGameIdx
                    }
                    return NextPick(game, message, nextMsgIdx, nextGameIdx)
                }
            }
            return null
        }

        
        
        
        repeat(activeGames.size) { gameAttempt ->
            repeat(activeMessages.size) { msgAttempt ->
                val message = activeMessages[msgIdx]
                val game = activeGames[gameIdx]
                if (messageFitsGame(message, game)) {
                    val nextMsgIdx = (msgIdx + 1) % activeMessages.size
                    val nextGameIdx = when (settings.gameMode) {
                        "each_post" -> (gameIdx + 1) % activeGames.size
                        "sequence" -> if (nextMsgIdx == 0) (gameIdx + 1) % activeGames.size else gameIdx
                        else -> gameIdx
                    }
                    return NextPick(game, message, nextMsgIdx, nextGameIdx)
                }
                msgIdx = (msgIdx + 1) % activeMessages.size
            }
            
            gameIdx = (gameIdx + 1) % activeGames.size
            msgIdx = 0
        }
        return null
    }

    data class NextPick(
        val game: ConcurentGame,
        val message: ConcurentMessage,
        val newMessageIndex: Int,
        val newGameIndex: Int
    )

    /**
     * Главный шаг движка. Вызывается из FunPayService.startWorkLoop() на каждой итерации.
     * Сам решит, пора ли слать, и отправит через repository.sendMessage.
     */
    /**
     * Будет ли публикация: включено, есть доступ, есть что публиковать, и либо срок ещё не пришёл,
     * либо публиковать можно прямо сейчас (не тихие часы, не лимит, не режим занятости).
     */
    fun canPost(context: Context, s: ConcurentSettings): Boolean {
        if (!s.enabled) return false
        LicenseManager.ensureInit(context)
        if (!LicenseManager.hasAccess(PremiumFeature.CONCURENT)) return false
        if (pickNext(s) == null) return false
        return s.nextPostAt > System.currentTimeMillis() || shouldPostNow(context, s)
    }

    suspend fun tick(context: Context, repository: FunPayRepository) {
        val s = getSettings(context)
        if (!s.enabled) return
        // PRO или открыто рекламой; когда 5 минут после рекламы прошли, публикации останавливаются
        LicenseManager.ensureInit(context)
        if (!LicenseManager.hasAccess(PremiumFeature.CONCURENT)) {
            // доступ кончился: выключаем, чтобы переключатель и настройка совпадали и цикл не опрашивал зря
            saveSettings(context, s.copy(enabled = false))
            LogManager.addLog("🎯 Concurent выключен: закончился доступ")
            return
        }
        if (repository.isAccountPaused()) return
        if (!shouldPostNow(context, s)) return

        val pick = pickNext(s) ?: run {
            LogManager.addLogDebug("🎯 Concurent: нет активных сообщений/игр")
            return
        }

        
        val textToSend = if (s.aiRewriteEnabled) {
            try {
                val rewritten = repository.rewriteMessage(
                    text = pick.message.text,
                    contextHistory = "Это рекламное объявление в общем чате FunPay. Перефразируй текст, сохранив смысл и вставки типа \$username. Не добавляй ничего от себя, только перепиши. Длина — не больше оригинала."
                )
                if (!rewritten.isNullOrBlank()) rewritten else pick.message.text
            } catch (e: Exception) {
                LogManager.addLogDebug("⚠️ Concurent AI rewrite: ${e.message}")
                pick.message.text
            }
        } else pick.message.text

        
        val finalText = try {
            processTemplateVariables(textToSend, username = "")
        } catch (_: Exception) { textToSend }

        LogManager.addLog("🎯 Concurent: отправка в «${pick.game.name}» (node=${pick.game.nodeId})")
        val ok = try {
            repository.sendMessage(pick.game.nodeId, finalText)
        } catch (e: Exception) {
            LogManager.addLog("❌ Concurent: ошибка отправки — ${e.message}")
            false
        }

        val now = System.currentTimeMillis()
        val newEvent = ConcurentStatEvent(now, ok, pick.game.nodeId)
        val fresh = getSettings(context) 
        val updated = fresh.copy(
            currentMessageIndex = pick.newMessageIndex,
            currentGameIndex = pick.newGameIndex,
            postsSinceEnable = fresh.postsSinceEnable + 1,
            lastPostAt = now,
            nextPostAt = scheduleNextPost(fresh),
            stats = (fresh.stats + newEvent).takeLast(200)
        )
        saveSettings(context, updated)

        if (ok) {
            LogManager.addLog("✅ Concurent: опубликовано (#${updated.postsSinceEnable})")
        }

        
        delay(300)
    }

    /** Быстрая статистика за последние 24ч. */
    fun getDayStats(s: ConcurentSettings): Pair<Int, Int> {
        val dayAgo = System.currentTimeMillis() - 24 * 3600 * 1000L
        val recent = s.stats.filter { it.timestamp >= dayAgo }
        val ok = recent.count { it.success }
        val fail = recent.count { !it.success }
        return ok to fail
    }

    /**
     * Утилита: достать nodeId из:
     *  - "flood"                                   → "flood"
     *  - "https://funpay.com/chat/?node=game-81"   → "game-81"
     *  - "https://funpay.com/lots/1544/"           → "game-1544"  (для lots-страниц)
     *  - "https://funpay.com/chips/210/"           → null         (chip'ы обычно не имеют общего чата)
     */
    fun parseNodeId(input: String): String? {
        val trimmed = input.trim()
        if (trimmed.isBlank()) return null
        
        if (!trimmed.contains("/") && !trimmed.contains("?")) return trimmed
        
        Regex("node=([^&\\s]+)").find(trimmed)?.let {
            return it.groupValues[1].takeIf { v -> v.isNotBlank() }
        }
        
        Regex("/lots/(\\d+)/?").find(trimmed)?.let {
            return "game-${it.groupValues[1]}"
        }
        return null
    }

    /** Утилита: собрать URL из nodeId. */
    fun buildUrl(nodeId: String): String = "https://funpay.com/chat/?node=${nodeId.trim()}"

    /**
     * Импорт настроек из chrome extension (если пользователь руками экспортнул JSON).
     * Принимает строку JSON в формате concurentSettings из оригинального расширения.
     */
    fun importFromExtensionJson(context: Context, json: String): Boolean {
        return try {
            val obj = gson.fromJson<Map<String, Any?>>(json, object : TypeToken<Map<String, Any?>>() {}.type)
                ?: return false
            val intervalMinutes = (obj["interval"] as? Double) ?: 30.0
            val msgsRaw = obj["messages"] as? List<*> ?: emptyList<Any?>()
            val gamesRaw = obj["games"] as? List<*> ?: emptyList<Any?>()

            val msgs = msgsRaw.filterIsInstance<String>().filter { it.isNotBlank() }
                .map { ConcurentMessage(text = it) }
            val games = gamesRaw.mapNotNull { raw ->
                (raw as? Map<*, *>)?.let { g ->
                    val name = g["name"] as? String ?: return@let null
                    val url = g["url"] as? String ?: return@let null
                    val node = parseNodeId(url) ?: return@let null
                    ConcurentGame(name = name, nodeId = node, url = url)
                }
            }

            val current = getSettings(context)
            saveSettings(context, current.copy(
                intervalSeconds = (intervalMinutes * 60).toInt().coerceAtLeast(MIN_INTERVAL),
                messages = if (msgs.isNotEmpty()) msgs else current.messages,
                games = if (games.isNotEmpty()) games else current.games
            ))
            true
        } catch (e: Exception) {
            LogManager.addLogDebug("⚠️ Concurent import error: ${e.message}")
            false
        }
    }

    fun exportToExtensionJson(context: Context): String {
        val s = getSettings(context)
        val map = mapOf(
            "interval" to (s.intervalSeconds / 60.0),
            "messages" to s.messages.filter { it.enabled }.map { it.text },
            "games" to s.games.filter { it.enabled }.map {
                mapOf("name" to it.name, "url" to it.url)
            },
            "enabled" to s.enabled,
            "currentIndex" to s.currentMessageIndex,
            "currentGameIndex" to s.currentGameIndex
        )
        return gson.toJson(map)
    }
}