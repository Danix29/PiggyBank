package io.github.danix29.piggybank.capture

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.TileService
import io.github.danix29.piggybank.MainActivity
import io.github.danix29.piggybank.Request

/** Tile of the quick settings that opens "add expense". It does nothing until the user taps it, and nothing in the background. */
class AddExpenseTile : TileService() {
    override fun onClick() {
        val intent = Intent(this, MainActivity::class.java).putExtra(Request.ADD_MOVEMENT, true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }
}
