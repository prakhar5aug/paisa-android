package app.paisa

import android.os.Bundle
import android.os.SystemClock
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import app.paisa.data.SampleMode
import app.paisa.ui.LockedScreen
import app.paisa.ui.PaisaApp
import app.paisa.ui.theme.PaisaTheme
import app.paisa.sms.CatchUpWorker
import app.paisa.sms.InboxScanner

class MainActivity : FragmentActivity() {

    private var unlocked by mutableStateOf(false)
    private var backgroundedAt = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CrashLog.install(this)
        SampleMode.load(this)
        // Keep balances out of the recent-apps screenshot and screen recordings (allowed for sample data, for demos).
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        enableEdgeToEdge()
        if (InboxScanner.hasPermission(this)) runCatching { CatchUpWorker.schedule(this) }.onFailure { CrashLog.record(this, it) }
        setContent {
            PaisaTheme {
                val sample = SampleMode.active
                LaunchedEffect(sample) {
                    if (sample) window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                    else window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
                }
                if (unlocked) PaisaApp() else LockedScreen(onUnlock = ::promptUnlock)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        val away = SystemClock.elapsedRealtime() - backgroundedAt
        if (backgroundedAt != 0L && away > LOCK_AFTER_MS) unlocked = false
        if (!unlocked) promptUnlock()
    }

    override fun onStop() {
        super.onStop()
        backgroundedAt = SystemClock.elapsedRealtime()
    }

    private fun promptUnlock() {
        val prompt = BiometricPrompt(
            this,
            ContextCompat.getMainExecutor(this),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    unlocked = true
                }
            },
        )
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle("Unlock Amanat")
            .setSubtitle("Use your fingerprint, face or screen lock")
            .setAllowedAuthenticators(BIOMETRIC_STRONG or DEVICE_CREDENTIAL)
            .build()
        prompt.authenticate(info)
    }

    private companion object {
        const val LOCK_AFTER_MS = 5 * 60 * 1000L
    }
}
