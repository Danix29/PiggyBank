package io.github.danix29.piggybank.update

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.SystemClock
import android.util.Log
import io.github.danix29.piggybank.BuildConfig
import io.github.danix29.piggybank.TAG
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
    data class Ready(val versionName: String) : UpdateState
    data object Installing : UpdateState
    data class Failed(val message: String) : UpdateState
}

private const val CHECK_PAUSE = 60_000L

/** The short pause covers the fingerprint prompt and quick jumps between apps. */
fun isCheckDue(last: Long?, now: Long): Boolean = last == null || now - last >= CHECK_PAUSE

class Updater(private val context: Context, private val scope: CoroutineScope) {
    private val mutex = Mutex()
    private var lastCheck: Long? = null
    private val mutable = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = mutable.asStateFlow()
    private val apk get() = File(context.cacheDir, "update.apk")

    /** [installNow] is the manual button; otherwise the update waits until the app is left. */
    fun check(installNow: Boolean) {
        if (BuildConfig.DEBUG) {
            mutable.value = UpdateState.Failed("La versión de pruebas no se actualiza.")
            return
        }
        scope.launch {
            if (!mutex.tryLock()) return@launch
            try {
                if (mutable.value !is UpdateState.Ready) download()
                if (installNow && mutable.value is UpdateState.Ready) install()
            } catch (e: Exception) {
                Log.w(TAG, "update failed: ${e.javaClass.simpleName}")
                fail(if (e is IOException) "Sin conexión con el servidor de actualizaciones." else "No se ha podido actualizar.")
            } finally {
                mutex.unlock()
            }
        }
    }

    /** Every time the app is opened, except when it has just been looked up. */
    fun checkOnOpen() {
        val now = SystemClock.elapsedRealtime()
        if (!isCheckDue(lastCheck, now)) return
        lastCheck = now
        check(installNow = false)
    }

    fun installIfReady() {
        if (mutable.value is UpdateState.Ready) check(installNow = true)
    }

    fun fail(message: String) { mutable.value = UpdateState.Failed(message) }

    private fun download() {
        mutable.value = UpdateState.Checking
        val info = request(RELEASE_INFO_URL) { it.readBytes().decodeToString() }
        val release = info?.let { parseRelease(it, BuildConfig.VERSION_CODE) }
        if (release == null) {
            mutable.value = UpdateState.UpToDate
            return
        }
        mutable.value = UpdateState.Downloading(release.versionName)
        request(release.apkUrl) { input -> apk.outputStream().use { input.copyTo(it) } }
            ?: throw IOException("missing package")
        if (!isTrusted(release)) {
            apk.delete()
            fail("La descarga no ha superado la comprobación de seguridad.")
            return
        }
        mutable.value = UpdateState.Ready(release.versionName)
    }

    /** Returns null on 404 (no release published yet). */
    private fun <T> request(url: String, read: (InputStream) -> T): T? {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 15_000
        connection.readTimeout = 30_000
        connection.useCaches = false
        try {
            return when (val code = connection.responseCode) {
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

    private fun install() {
        mutable.value = UpdateState.Installing
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(apk.length())
            setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            session.openWrite("piggybank", 0, apk.length()).use { out ->
                apk.inputStream().use { it.copyTo(out) }
                session.fsync(out)
            }
            val result = PendingIntent.getBroadcast(
                context, id, Intent(context, InstallReceiver::class.java).setAction(InstallReceiver.RESULT),
                PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            session.commit(result.intentSender)
        }
    }

}
