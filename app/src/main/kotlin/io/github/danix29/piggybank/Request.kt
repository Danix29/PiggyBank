package io.github.danix29.piggybank

import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import androidx.core.content.IntentCompat

/** What another app, or a shortcut, asked for when opening this one. It waits until the app is unlocked. */
sealed interface Request {
    /** [uri] is null when what was shared is not a file. */
    data class ReadStatement(val uri: Uri?) : Request
    data object AddMovement : Request

    companion object {
        const val ADD_MOVEMENT = "add_movement"

        /** Anyone can send this intent, so only files offered by another app are accepted, never paths. */
        fun of(intent: Intent?): Request? = when {
            // Opened again from the recent apps: it was already answered the first time.
            intent == null || intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0 -> null
            intent.action == Intent.ACTION_SEND -> ReadStatement(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)?.takeIf(::isOffered))
            intent.action == Intent.ACTION_VIEW -> ReadStatement(intent.data?.takeIf(::isOffered))
            intent.hasExtra(ADD_MOVEMENT) -> AddMovement
            else -> null
        }

        private fun isOffered(uri: Uri) = uri.scheme == ContentResolver.SCHEME_CONTENT
    }
}
