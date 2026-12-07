package app.paisa.ui

import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import app.paisa.data.GoogleAccess
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import kotlinx.coroutines.launch

/**
 * Returns a function that gets a Google access token for the user's sheet, showing Google's consent
 * screen when needed. [onGranted] runs on the main thread with the token.
 */
@Composable
fun rememberGoogleSignIn(onGranted: (GoogleAccess.Auth.Granted) -> Unit, onError: (String) -> Unit): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val granted by rememberUpdatedState(onGranted)
    val error by rememberUpdatedState(onError)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { res ->
        val g = if (res.resultCode == Activity.RESULT_OK) GoogleAccess.fromIntent(context, res.data) else null
        if (g != null) granted(g) else error("Google sign-in was cancelled.")
    }
    return {
        scope.launch {
            runCatching { GoogleAccess.authorize(context) }.fold(
                { auth ->
                    when (auth) {
                        is GoogleAccess.Auth.Granted -> granted(auth)
                        is GoogleAccess.Auth.NeedsConsent -> launcher.launch(IntentSenderRequest.Builder(auth.intent).build())
                    }
                },
                { error(signInMessage(it)) },
            )
        }
    }
}

internal fun signInMessage(t: Throwable): String {
    val code = (t as? ApiException)?.statusCode
    return when (code) {
        CommonStatusCodes.DEVELOPER_ERROR -> "This copy of Amanat isn't registered with Google yet, so sign-in can't work. (Google Cloud setup: Android client with this app's package name and signing key.)"
        CommonStatusCodes.NETWORK_ERROR -> "No internet connection. Try again when you're online."
        CommonStatusCodes.SIGN_IN_REQUIRED -> "Add a Google account to this phone first (Settings, Passwords & accounts)."
        else -> "Google sign-in failed: ${t.message ?: t.javaClass.simpleName}"
    }
}
