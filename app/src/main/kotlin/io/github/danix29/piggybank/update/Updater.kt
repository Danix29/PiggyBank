package io.github.danix29.piggybank.update

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.SystemClock
import android.util.Log
import androidx.core.content.edit
import io.github.danix29.piggybank.BuildConfig
import io.github.danix29.piggybank.TAG
import io.github.danix29.piggybank.core.OTA_PUBLIC_KEYS
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object UpToDate : UpdateState
    data class Downloading(val versionName: String) : UpdateState
    data class Ready(val versionName: String, val versionCode: Int) : UpdateState
    data class Installing(val versionName: String) : UpdateState
    data class Failed(val message: String) : UpdateState
}

private const val CHECK_PAUSE = 6 * 3_600_000L

/** [last] is wall time, because it has to survive a restart. A clock moved back does not block the check. */
fun isCheckDue(last: Long, now: Long): Boolean = now < last || now - last >= CHECK_PAUSE

private const val OPENING = 20_000L

/**
 * Play Protect refuses installs started from the background, so they happen while the app is being opened.
 * Later on they would interrupt the user, and a version that already failed is left for the manual button.
 */
fun shouldInstallOnOpen(readyCode: Int, attemptedCode: Int, sinceOpened: Long): Boolean =
    readyCode != attemptedCode && sinceOpened in 0..OPENING

class Updater(private val context: Context, private val scope: CoroutineScope, private val beta: () -> Boolean = { false }) {
    private val mutex = Mutex()
    private val mutable = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = mutable.asStateFlow()
    private val store = context.getSharedPreferences("update", Context.MODE_PRIVATE)
    private val apk get() = File(context.cacheDir, APK)

    /** [installNow] is the manual button. */
    fun check(installNow: Boolean) {
        if (BuildConfig.DEBUG) {
            mutable.value = UpdateState.Failed("La versión de pruebas no se actualiza.")
            return
        }
        scope.launch {
            if (!mutex.tryLock()) return@launch
            try {
                // The system may have cleared the cache since the download: a package that is gone has to be fetched again.
                if (mutable.value !is UpdateState.Ready || !apk.isFile) download()
                val ready = mutable.value as? UpdateState.Ready
                if (installNow && ready != null) install(ready.versionName)
            } catch (e: Exception) {
                Log.w(TAG, "update failed: ${e.javaClass.simpleName}")
                fail(if (e is IOException) "Sin conexión con el servidor de actualizaciones." else "No se ha podido actualizar.")
            } finally {
                mutex.unlock()
            }
        }
    }

    /**
     * When the app is opened, unless there was nothing new a few hours ago.
     * A failed search or a version still to be installed never starts the pause.
     */
    fun checkOnOpen() {
        if (isCheckDue(store.getLong(LAST_CHECK, 0), System.currentTimeMillis())) check(installNow = false)
    }

    private fun startPause() = store.edit { putLong(LAST_CHECK, System.currentTimeMillis()) }

    fun installOnOpen(openedAt: Long) {
        val ready = mutable.value as? UpdateState.Ready ?: return
        if (!shouldInstallOnOpen(ready.versionCode, store.getInt(ATTEMPTED, 0), SystemClock.elapsedRealtime() - openedAt)) return
        store.edit { putInt(ATTEMPTED, ready.versionCode) }
        check(installNow = true)
    }

    fun fail(message: String) { mutable.value = UpdateState.Failed(message) }

    private fun download() {
        mutable.value = UpdateState.Checking
        val info = infoUrl()?.let { url -> request(url) { it.readLimited(MAX_INFO).decodeToString() } }
        val release = info?.let { parseRelease(it, BuildConfig.VERSION_CODE) }
        if (release == null) {
            mutable.value = UpdateState.UpToDate
            startPause()
            return
        }
        // Before downloading anything: the signature says which package is allowed to arrive.
        if (!release.isSignedFor(BuildConfig.APPLICATION_ID, OTA_PUBLIC_KEYS)) {
            fail("La actualización no está firmada. No se ha descargado.")
            return
        }
        mutable.value = UpdateState.Downloading(release.versionName)
        val part = File(context.cacheDir, "$APK.part")
        try {
            request(release.apkUrl) { input -> part.outputStream().use { input.copyLimited(it, MAX_APK) } } ?: throw IOException("missing package")
            if (!part.renameTo(apk)) throw IOException("cannot store the package")
        } finally {
            // Only there when something failed: a finished one has already been renamed.
            part.delete()
        }
        if (!isTrusted(release)) {
            apk.delete()
            fail("La descarga no ha superado la comprobación de seguridad.")
            return
        }
        // Already refused once: without the pause it would be downloaded again on every opening.
        if (release.versionCode == store.getInt(ATTEMPTED, 0)) startPause()
        mutable.value = UpdateState.Ready(release.versionName, release.versionCode)
    }

    /** The test channel looks at the newest release, whatever its kind. The normal one only at the latest. */
    private fun infoUrl(): String? {
        if (!beta()) return RELEASE_INFO_URL
        val tag = request(RELEASE_LIST_URL) { it.readLimited(MAX_LIST).decodeToString() }?.let(::newestTag) ?: return RELEASE_INFO_URL
        return "$REPOSITORY/releases/download/$tag/piggybank.json"
    }

    /** Returns null on 404 (no release published yet). */
    private fun <T> request(url: String, read: (InputStream) -> T): T? {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 15_000
        connection.readTimeout = 30_000
        connection.useCaches = false
        try {
            val code = connection.responseCode
            // Redirects are followed by the system, so where the answer really comes from is checked at the end.
            if (!isTrustedUpdateHost(connection.url.host)) throw IOException("untrusted host")
            return when (code) {
                HttpURLConnection.HTTP_OK -> connection.inputStream.use(read)
                HttpURLConnection.HTTP_NOT_FOUND -> null
                else -> throw IOException("status $code")
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun isTrusted(release: ReleaseInfo): Boolean {
        if (apk.inputStream().use(::sha256) != release.sha256) return false
        val flags = PackageManager.GET_SIGNING_CERTIFICATES
        val packages = context.packageManager
        val downloaded = packages.getPackageArchiveInfo(apk.path, flags) ?: return false
        val installed = packages.getPackageInfo(context.packageName, flags)
        fun signers(info: android.content.pm.PackageInfo) = info.signingInfo?.apkContentsSigners?.toSet().orEmpty()
        return downloaded.packageName == context.packageName &&
            downloaded.longVersionCode == release.versionCode.toLong() &&
            signers(downloaded).isNotEmpty() && signers(downloaded) == signers(installed)
    }

    private fun install(versionName: String) {
        mutable.value = UpdateState.Installing(versionName)
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(apk.length())
            setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        // Written before the commit, because the answer may reach a process started again.
        store.edit(commit = true) { putInt(SESSION, id) }
        installer.openSession(id).use { session ->
            try {
                session.openWrite("piggybank", 0, apk.length()).use { out ->
                    apk.inputStream().use { it.copyTo(out) }
                    session.fsync(out)
                }
            } catch (e: Exception) {
                session.abandon()
                throw e
            }
            val result = PendingIntent.getBroadcast(
                context, id, Intent(context, InstallReceiver::class.java).setAction(InstallReceiver.RESULT),
                PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            session.commit(result.intentSender)
        }
    }

    companion object {
        private const val APK = "update.apk"
        private const val MAX_INFO = 64L * 1024
        private const val MAX_LIST = 256L * 1024
        private const val MAX_APK = 50L * 1024 * 1024
        private const val SESSION = "session"

        /** Only the answer to our own last installation is trusted. */
        fun isCurrentSession(context: Context, id: Int): Boolean =
            id != -1 && id == context.getSharedPreferences("update", Context.MODE_PRIVATE).getInt(SESSION, -1)

        fun deleteDownloads(context: Context) {
            context.cacheDir.listFiles { file -> file.name.startsWith(APK) }?.forEach { it.delete() }
        }

        private const val ATTEMPTED = "attempted"
        private const val LAST_CHECK = "lastCheck"
    }
}
