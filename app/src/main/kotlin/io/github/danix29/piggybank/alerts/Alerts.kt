package io.github.danix29.piggybank.alerts

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import io.github.danix29.piggybank.MainActivity
import io.github.danix29.piggybank.R
import io.github.danix29.piggybank.Settings
import io.github.danix29.piggybank.WorkHints
import io.github.danix29.piggybank.capture.NoticeListener
import io.github.danix29.piggybank.core.BudgetSettings
import io.github.danix29.piggybank.data.PiggyDatabase
import io.github.danix29.piggybank.data.SentAlertEntity
import io.github.danix29.piggybank.data.currentBalances
import io.github.danix29.piggybank.data.monthSpending
import io.github.danix29.piggybank.sync.BridgeStore
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

class Alerts(private val context: Context, private val db: PiggyDatabase, private val settings: Settings, private val hints: WorkHints? = null) {
    private val manager = context.getSystemService(NotificationManager::class.java)

    fun canNotify(): Boolean = manager.areNotificationsEnabled() &&
        (android.os.Build.VERSION.SDK_INT < 33 ||
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)

    /** Without permission nothing is marked as sent, so the alert is not lost. */
    suspend fun check(today: LocalDate = LocalDate.now()) {
        if (!canNotify()) return
        val dao = db.dao()
        val budgets = dao.budgets()
        val recurring = dao.recurring()
        val accounts = dao.accounts()
        val options = BudgetSettings.of(dao.settings().associate { it.key to it.value })
        val plans = budgets.isNotEmpty() || recurring.isNotEmpty() || options.totalMinor != null || accounts.any { it.minBalanceMinor != null }
        hints?.hasPlans = plans
        if (!plans) return
        val zone = ZoneId.systemDefault()
        val month = YearMonth.from(today)
        planAlerts(
            accounts = accounts, balances = dao.currentBalances(),
            spent = if (budgets.isEmpty() && options.totalMinor == null) emptyMap() else dao.monthSpending(month, zone),
            budgets, recurring, today, settings.preferences.value.alertDays, showAmounts = !settings.preferences.value.hideAmountsInAlerts,
            options = options, previousSpent = if (options.rollover && budgets.isNotEmpty()) dao.monthSpending(month.minusMonths(1), zone) else emptyMap(),
        ).forEach { alert ->
            val isNew = dao.addSentAlert(SentAlertEntity(alert.key, System.currentTimeMillis())) != -1L
            if (isNew) show(MONEY, alert.key, alert.title, alert.text)
        }
    }

    fun warnIfNotListening() {
        if (NoticeListener.isEnabled(context) && !NoticeListener.isAllowed(context) && canNotify()) {
            show(SYSTEM, "listener", "PiggyBank no puede leer tus avisos", "Toca para volver a dar el permiso.")
        }
    }

    suspend fun warnIfNotSynced(bridge: BridgeStore) {
        if (!bridge.isPaired || !canNotify() || System.currentTimeMillis() - bridge.lastSuccess <= TWO_DAYS) return
        if (db.dao().hasOutbox()) {
            show(SYSTEM, "sync", "PiggyBank no puede sincronizar", "Lleva más de dos días sin enviar los movimientos a tu hoja.")
        }
    }

    fun show(channel: String, tag: String, title: String, text: String, intent: Intent? = null) {
        val open = intent ?: Intent(context, MainActivity::class.java)
        val pending = PendingIntent.getActivity(
            context, tag.hashCode(), open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        manager.notify(
            tag, 1,
            Notification.Builder(context, channel)
                .setSmallIcon(R.drawable.ic_notice)
                .setContentTitle(title).setContentText(text).setStyle(Notification.BigTextStyle().bigText(text))
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setContentIntent(pending).setAutoCancel(true).build(),
        )
    }

    companion object {
        /** Needs neither the database nor the settings, because it runs every time the process starts. */
        fun createChannels(context: Context) = context.getSystemService(NotificationManager::class.java).createNotificationChannels(
            listOf(
                NotificationChannel(MONEY, "Saldo y presupuestos", NotificationManager.IMPORTANCE_HIGH),
                NotificationChannel(SYSTEM, "Funcionamiento de la app", NotificationManager.IMPORTANCE_DEFAULT),
            ),
        )

        const val MONEY = "money"
        const val SYSTEM = "system"
        private const val TWO_DAYS = 2 * 86_400_000L
    }
}
