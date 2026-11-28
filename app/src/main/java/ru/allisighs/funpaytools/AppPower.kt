package ru.allisighs.funpaytools

import android.app.PendingIntent
import android.app.job.JobScheduler
import android.content.Context
import android.content.Intent
import androidx.work.WorkManager

/**
 * Полное выключение FunPay Tools (кнопка в "Управлении").
 * Раньше останавливался только основной сервис, а сторож WatchdogDaemon, задачи WorkManager и JobScheduler,
 * будильники перезапуска и динамическая аватарка продолжали жить в фоне. Здесь всё это гасится разом,
 * а каждый, кто умеет поднимать сервис, сначала спрашивает isOff(). Виджеты на рабочем столе работают и в выключенном режиме.
 */
object AppPower {
    private const val PREFS = "funpay_prefs"
    private const val KEY = "app_fully_disabled"
    private const val ZOMBIE_JOB_ID = 999

    fun isOff(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY, false)

    /** Остановить всё фоновое. Флаг выключения ставит вызывающий код до вызова. */
    fun shutdownBackground(context: Context) {
        val app = context.applicationContext
        try { app.stopService(Intent(app, FunPayService::class.java)) } catch (_: Exception) {}
        try { app.stopService(Intent(app, WatchdogDaemon::class.java)) } catch (_: Exception) {}
        try {
            val wm = WorkManager.getInstance(app)
            wm.cancelUniqueWork("FunPayWatchdog")
            wm.cancelUniqueWork("UrgentWatchdog")
        } catch (_: Exception) {}
        try { (app.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler)?.cancel(ZOMBIE_JOB_ID) } catch (_: Exception) {}
        // будильники "воскрешения" сервиса (requestCode 1 и 2 в FunPayService.scheduleRestart)
        for (code in intArrayOf(1, 2)) {
            try {
                val pi = PendingIntent.getBroadcast(
                    app, code,
                    Intent(app, PhoenixReceiver::class.java).apply { action = "ru.allisighs.funpaytools.RESTART_SERVICE" },
                    PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
                )
                if (pi != null) {
                    (app.getSystemService(Context.ALARM_SERVICE) as? android.app.AlarmManager)?.cancel(pi)
                    pi.cancel()
                }
            } catch (_: Exception) {}
        }
        DynamicAvatarManager.stop()
    }

    /** После включения обратно: вернуть сторожей и динамическую аватарку (сам сервис запускает вызывающий код). */
    fun restoreBackground(context: Context, repository: FunPayRepository) {
        val app = context.applicationContext
        try { WatchdogWorker.start(app) } catch (_: Exception) {}
        try { DynamicAvatarManager.startOrUpdate(app, repository) } catch (_: Exception) {}
    }
}
