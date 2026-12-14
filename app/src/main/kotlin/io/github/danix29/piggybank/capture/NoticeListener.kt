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
        runCatching { activeNotifications }.getOrNull().orEmpty().filter(::isWanted).sortedBy { it.postTime }.forEach(::capture)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (isWanted(sbn)) capture(sbn)
    }

    /** Runs for every notification of the phone, so it only looks at fields that are already unpacked. */
    private fun isWanted(sbn: StatusBarNotification): Boolean {
        val known = sbn.packageName in PACKAGES
        // Most notifications are somebody else's: a set lookup decides, and the settings are not even touched.
        if (!known && !isSimulated(sbn)) return false
        if (sbn.notification.flags and (Notification.FLAG_GROUP_SUMMARY or Notification.FLAG_ONGOING_EVENT) != 0) return false
        val source = Source.fromPackage(sbn.packageName) ?: return known.not()
        return source in piggy.settings.preferences.value.sources
    }

    private fun isSimulated(sbn: StatusBarNotification) = BuildConfig.DEBUG && sbn.packageName == SHELL

    private fun capture(sbn: StatusBarNotification) {
        val raw = read(sbn) ?: return
        if (raw.source !in piggy.settings.preferences.value.sources) return
        piggy.scope.launch(inOrder) { piggy.ledger.ingest(raw) }
    }

    private fun read(sbn: StatusBarNotification): RawNotice? {
        val known = Source.fromPackage(sbn.packageName)
        val extras = sbn.notification.extras
        var title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val source = known ?: Source.entries.find { title.startsWith("${it.name}|") } ?: return null
        if (known == null) title = title.substringAfter('|')
        val text = listOfNotNull(
            extras.getCharSequence(Notification.EXTRA_BIG_TEXT), extras.getCharSequence(Notification.EXTRA_TEXT),
        ).map { it.toString().trim() }.maxByOrNull { it.length }.orEmpty()
        if (title.isBlank() && text.isBlank()) return null

        val origin = sbn.notification.`when`.takeIf { it > 0 && abs(it - sbn.postTime) < DAY } ?: sbn.postTime
        return RawNotice(source, sbn.key, title.take(MAX_TITLE), text.take(MAX_TEXT), origin)
    }

    companion object {
        private const val SHELL = "com.android.shell"
        private val PACKAGES: Set<String> = Source.entries.mapTo(HashSet()) { it.packageName }

        /** The master switch: while it is off Android does not even start the reader. */
        fun isEnabled(context: Context): Boolean =
            context.packageManager.getComponentEnabledSetting(component(context)) != android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED

        fun setEnabled(context: Context, on: Boolean) {
            context.packageManager.setComponentEnabledSetting(
                component(context),
                if (on) android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED else android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                android.content.pm.PackageManager.DONT_KILL_APP,
            )
            if (on) requestRebind(component(context))
        }
        private const val DAY = 86_400_000L
        private const val MAX_TITLE = 300
        private const val MAX_TEXT = 1_000

        fun component(context: Context) = ComponentName(context, NoticeListener::class.java)

        fun isAllowed(context: Context): Boolean = context.getSystemService(NotificationManager::class.java)
            .isNotificationListenerAccessGranted(component(context))
    }
}
