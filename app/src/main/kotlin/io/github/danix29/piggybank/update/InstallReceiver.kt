package io.github.danix29.piggybank.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.service.notification.NotificationListenerService
import io.github.danix29.piggybank.alerts.Alerts
import io.github.danix29.piggybank.capture.NoticeListener
import io.github.danix29.piggybank.piggy

class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            RESULT -> onResult(context, intent)
            Intent.ACTION_MY_PACKAGE_REPLACED -> {
                NotificationListenerService.requestRebind(NoticeListener.component(context))
                Updater.deleteDownloads(context)
            }
        }
    }

    private fun onResult(context: Context, intent: Intent) {
        if (!Updater.isCurrentSession(context, intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1))) return
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_SUCCESS -> Unit
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.piggy.updater.fail("Android pide confirmar la actualización.")
                // A background start is blocked by the system, so the notice is always left as a fallback.
                context.piggy.alerts.show(Alerts.SYSTEM, "update", "Actualización lista", "Toca para instalarla.", confirm)
                runCatching { context.startActivity(confirm) }
            }
            else -> context.piggy.updater.fail("Android no ha aceptado la instalación. Prueba con el botón.")
        }
    }

    companion object {
        const val RESULT = "io.github.danix29.piggybank.INSTALL_RESULT"
    }
}
