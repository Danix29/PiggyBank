package io.github.danix29.piggybank

import android.content.Intent
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_STRONG
import android.hardware.biometrics.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import android.hardware.biometrics.BiometricPrompt
import android.widget.Toast
import android.app.Activity.ScreenCaptureCallback
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.danix29.piggybank.alerts.DailyCheckWorker
import io.github.danix29.piggybank.ui.LocalConfirm
import io.github.danix29.piggybank.ui.LockScreen
import io.github.danix29.piggybank.ui.PiggyTheme
import io.github.danix29.piggybank.ui.Root
import io.github.danix29.piggybank.ui.UiState
import io.github.danix29.piggybank.ui.UpdatingScreen
import io.github.danix29.piggybank.ui.isDark
import io.github.danix29.piggybank.ui.observeUi
import io.github.danix29.piggybank.update.UpdateState
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Even without a wait to relock, a screen kept forever is memory the phone could have back. */
private const val MIN_RELEASE = 10_000L
private const val ANSWERED = "answered"
private const val AUTHENTICATORS = BIOMETRIC_STRONG or DEVICE_CREDENTIAL

class MainActivity : ComponentActivity() {
    private val captureWarning by lazy {
        ScreenCaptureCallback { Toast.makeText(this, "Has capturado información sensible: cuidado con quién la compartes.", Toast.LENGTH_LONG).show() }
    }
    private var unlocked by mutableStateOf(false)
    private var request by mutableStateOf<Request?>(null)
    private var leftAt = 0L
    private var openedAt by mutableLongStateOf(0L)
    private var prompting = false
    private var prompt: CancellationSignal? = null
    private val handler = Handler(Looper.getMainLooper())
    private val release = Runnable { finish() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState?.getBoolean(ANSWERED) != true) request = Request.of(intent)
        piggy.scope.launch { DailyCheckWorker.schedule(applicationContext) }
        piggy.scope.launch { piggy.ledger.repairConcepts() }
        piggy.scope.launch { piggy.ledger.pairRefunds() }
        // Before the first frame, so the list of recent apps never gets a picture of the content.
        hideFromRecents(piggy.settings.preferences.value.lock)
        setContent {
            val preferences by piggy.settings.preferences.collectAsStateWithLifecycle()
            val dark = preferences.theme.isDark()
            LaunchedEffect(dark) {
                val style = if (dark) SystemBarStyle.dark(0) else SystemBarStyle.light(0, 0)
                enableEdgeToEdge(style, style)
            }
            LaunchedEffect(preferences.lock) { hideFromRecents(preferences.lock) }
            val locked = preferences.lock && !unlocked
            val update by piggy.updater.state.collectAsStateWithLifecycle()
            LaunchedEffect(update, locked, openedAt) {
                // The fingerprint prompt has to be gone before Android closes the app.
                if (!locked) piggy.updater.installOnOpen(openedAt)
            }
            PiggyTheme(dark) {
                val installing = update as? UpdateState.Installing
                if (installing != null) {
                    UpdatingScreen(installing.versionName)
                } else if (locked) {
                    LockScreen(onUnlock = ::unlock)
                } else {
                    val flow = remember { observeUi(piggy.database.dao(), piggy.settings.preferences.map { it.sources }) }
                    val state by flow.collectAsStateWithLifecycle(initialValue = UiState())
                    CompositionLocalProvider(LocalConfirm provides ::confirm) {
                        Root(state, preferences, request, onAnswered = { request = null })
                    }
                }
            }
        }
    }

    /**
     * With the lock on, the list of recent apps shows no content. Screenshots stay possible; only Android 12,
     * which cannot tell the two apart, blocks both.
     */
    private fun hideFromRecents(hide: Boolean) {
        if (Build.VERSION.SDK_INT >= 33) return setRecentsScreenshotEnabled(!hide)
        val secure = WindowManager.LayoutParams.FLAG_SECURE
        if (hide) window.addFlags(secure) else window.clearFlags(secure)
    }

    /** The app was already open. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        Request.of(intent)?.let { request = it }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(ANSWERED, request == null)
    }

    override fun onStart() {
        super.onStart()
        if (Build.VERSION.SDK_INT >= 34) registerScreenCaptureCallback(mainExecutor, captureWarning)
        handler.removeCallbacks(release)
        openedAt = SystemClock.elapsedRealtime()
        // Here and not in onCreate: an app kept in memory is reopened without being created again.
        piggy.updater.checkOnOpen()
        if (leftAt > 0 && SystemClock.elapsedRealtime() - leftAt > lockMillis()) unlocked = false
        if (piggy.settings.preferences.value.lock && !unlocked) unlock()
    }

    override fun onStop() {
        super.onStop()
        if (Build.VERSION.SDK_INT >= 34) unregisterScreenCaptureCallback(captureWarning)
        if (isChangingConfigurations) return
        leftAt = SystemClock.elapsedRealtime()
        prompt?.cancel()
        prompt = null
        prompting = false
        // It would come back locked and empty anyway, and a kept screen is most of the memory of a process that never ends.
        if (piggy.settings.preferences.value.lock && lockMillis() != Long.MAX_VALUE) handler.postDelayed(release, lockMillis().coerceAtLeast(MIN_RELEASE))
    }

    override fun onDestroy() {
        handler.removeCallbacks(release)
        super.onDestroy()
    }

    private fun lockMillis(): Long = piggy.settings.preferences.value.lockAfterSec.let { if (it == Preferences.NEVER) Long.MAX_VALUE else it * 1_000L }

    /** One more fingerprint for what cannot be undone. A cancelled prompt just does nothing. */
    private fun confirm(title: String, onSuccess: () -> Unit) {
        val available = getSystemService(BiometricManager::class.java).canAuthenticate(AUTHENTICATORS)
        if (available != BiometricManager.BIOMETRIC_SUCCESS) return onSuccess()
        BiometricPrompt.Builder(this).setTitle(title).setAllowedAuthenticators(AUTHENTICATORS).build().authenticate(
            CancellationSignal(), mainExecutor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = onSuccess()
            },
        )
    }

    private fun unlock() {
        if (prompting) return
        val available = getSystemService(BiometricManager::class.java).canAuthenticate(AUTHENTICATORS)
        if (available != BiometricManager.BIOMETRIC_SUCCESS) {
            // Without any screen lock on the phone there is nothing to ask for.
            unlocked = true
            return
        }
        prompting = true
        val signal = CancellationSignal().also { prompt = it }
        BiometricPrompt.Builder(this).setTitle("Abrir PiggyBank").setAllowedAuthenticators(AUTHENTICATORS).build()
            .authenticate(
                signal, mainExecutor,
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                        prompting = false
                        unlocked = true
                    }

                    override fun onAuthenticationError(code: Int, message: CharSequence) {
                        // The answer of a cancelled prompt may arrive when the next one is already open.
                        if (prompt === signal) prompting = false
                    }
                },
            )
    }
}
