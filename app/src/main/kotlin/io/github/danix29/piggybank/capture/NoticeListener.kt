package io.github.danix29.piggybank.capture

import android.app.Notification
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import io.github.danix29.piggybank.BuildConfig
import io.github.danix29.piggybank.core.Source
import io.github.danix29.piggybank.data.RawNotice
import io.github.danix29.piggybank.piggy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlin.math.abs

/** Reads only the enabled bank and wallet apps. Anything else is dropped before looking at its content. */
class NoticeListener : NotificationListenerService() {
    private val inOrder = Dispatchers.IO.limitedParallelism(1)

    override fun onListenerConnected() {
        runCatching { activeNotifications }.getOrNull().orEmpty().sortedBy { it.postTime }.forEach(::capture)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) = capture(sbn)

    private fun capture(sbn: StatusBarNotification) {
        val raw = read(sbn) ?: return
        if (raw.source !in piggy.settings.preferences.value.sources) return
        piggy.scope.launch(inOrder) { piggy.ledger.ingest(raw) }
    }

    private fun read(sbn: StatusBarNotification): RawNotice? {
        val simulated = BuildConfig.DEBUG && sbn.packageName == SHELL
        val known = Source.fromPackage(sbn.packageName)
        if (known == null && !simulated) return null

        val extras = sbn.notification.extras
        var title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val source = known ?: Source.entries.find { title.startsWith("${it.name}|") } ?: return null
        if (simulated) title = title.substringAfter('|')
        val text = listOfNotNull(
            extras.getCharSequence(Notification.EXTRA_BIG_TEXT), extras.getCharSequence(Notification.EXTRA_TEXT),
        ).map { it.toString().trim() }.maxByOrNull { it.length }.orEmpty()
        if (title.isBlank() && text.isBlank()) return null

        val origin = sbn.notification.`when`.takeIf { it > 0 && abs(it - sbn.postTime) < DAY } ?: sbn.postTime
        return RawNotice(source, sbn.key, title, text, origin)
    }

    companion object {
        private const val SHELL = "com.android.shell"
        private const val DAY = 86_400_000L

        fun component(context: Context) = ComponentName(context, NoticeListener::class.java)

        fun isAllowed(context: Context): Boolean = context.getSystemService(NotificationManager::class.java)
            .isNotificationListenerAccessGranted(component(context))
    }
}
