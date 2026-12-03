package app.paisa.data

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Google sign-in for the user's own sheet. Asks only for `drive.file` (the app can see and change only
 * files it created, nothing else in Drive) and the email address, to show who is signed in.
 */
object GoogleAccess {

    private val SCOPES = listOf(
        Scope("https://www.googleapis.com/auth/drive.file"),
        Scope("email"),
    )

    sealed interface Auth {
        data class Granted(val token: String, val email: String?) : Auth
        /** Google needs to show its consent screen: launch this, then call [fromIntent] with the result. */
        data class NeedsConsent(val intent: PendingIntent) : Auth
    }

    suspend fun authorize(context: Context): Auth = suspendCancellableCoroutine { cont ->
        val request = AuthorizationRequest.builder().setRequestedScopes(SCOPES).build()
        Identity.getAuthorizationClient(context).authorize(request)
            .addOnSuccessListener { r -> cont.resume(toAuth(r)) }
            .addOnFailureListener { cont.resumeWithException(it) }
    }

    fun fromIntent(context: Context, data: Intent?): Auth.Granted? = runCatching {
        val r = Identity.getAuthorizationClient(context).getAuthorizationResultFromIntent(data)
        r.accessToken?.let { Auth.Granted(it, email(r)) }
    }.getOrNull()

    private fun toAuth(r: AuthorizationResult): Auth {
        val pending = r.pendingIntent
        val token = r.accessToken
        return if (r.hasResolution() && pending != null) Auth.NeedsConsent(pending)
        else if (token != null) Auth.Granted(token, email(r))
        else throw IllegalStateException("Google gave no access token")
    }

    private fun email(r: AuthorizationResult): String? = runCatching { r.toGoogleSignInAccount()?.email }.getOrNull()

    /** Forgets this phone's Google link (the sheet itself stays in the user's Drive). */
    fun signOut(context: Context) {
        val plan = PlanStore.real(context)
        listOf(PlanStore.SHEET_ID, PlanStore.SHEET_URL, PlanStore.GOOGLE_EMAIL, PlanStore.SHARED_WITH).forEach { plan.clearSetting(it) }
    }
}
