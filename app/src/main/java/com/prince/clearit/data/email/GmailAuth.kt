package com.prince.clearit.data.email

import android.content.Context
import android.content.Intent
import android.content.IntentSender
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Task
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * Google sign-in for Gmail through Play services' Authorization API. Clearit never sees a password or a refresh
 * token: Play services holds the grant and hands out short-lived access tokens, which we keep in memory only.
 *
 * Scope is gmail.modify (read headers, move to Trash). We deliberately do NOT ask for the full mail.google.com
 * scope that permanent deletion would need, so Clearit cannot permanently delete mail even by mistake.
 */
@Singleton
class GmailAuth @Inject constructor(@ApplicationContext private val context: Context) {

    sealed interface Result {
        data class Token(val value: String) : Result
        data class Consent(val intentSender: IntentSender) : Result
        data object Failed : Result
    }

    private val request = AuthorizationRequest.builder()
        .setRequestedScopes(listOf(Scope(GMAIL_MODIFY)))
        .build()

    /** Returns a token without any UI when the user already agreed; [Result.Consent] the first time. */
    suspend fun authorize(): Result = try {
        Identity.getAuthorizationClient(context).authorize(request).await().toResult()
    } catch (e: CancellationException) { throw e } catch (_: Exception) { Result.Failed }

    /** Reads the outcome of the consent screen launched from [Result.Consent]. */
    fun fromIntent(data: Intent?): Result = try {
        if (data == null) Result.Failed
        else Identity.getAuthorizationClient(context).getAuthorizationResultFromIntent(data).toResult()
    } catch (_: Exception) { Result.Failed }

    private fun AuthorizationResult.toResult(): Result {
        if (hasResolution()) {
            val sender = pendingIntent?.intentSender ?: return Result.Failed
            return Result.Consent(sender)
        }
        val token = accessToken ?: return Result.Failed
        return Result.Token(token)
    }

    private suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { c ->
        addOnSuccessListener { c.resume(it) }
        addOnFailureListener { c.resumeWithException(it) }
        addOnCanceledListener { c.cancel() }
    }

    companion object {
        const val GMAIL_MODIFY = "https://www.googleapis.com/auth/gmail.modify"
    }
}
