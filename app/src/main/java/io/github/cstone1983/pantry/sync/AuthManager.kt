package io.github.cstone1983.pantry.sync

import android.content.Context
import android.content.Intent
import android.net.Uri
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import net.openid.appauth.AuthState
import net.openid.appauth.AuthorizationException
import net.openid.appauth.AuthorizationRequest
import net.openid.appauth.AuthorizationResponse
import net.openid.appauth.AuthorizationService
import net.openid.appauth.AuthorizationServiceConfiguration
import net.openid.appauth.ResponseTypeValues
import net.openid.appauth.TokenResponse

/**
 * Signing in to the household server through Authentik (the same sign-in page as the other home
 * apps). The sign-in is kept in its own preferences file, which backups leave out, so a restored
 * phone signs in again.
 */
class AuthManager(context: Context) {
  private val appContext = context.applicationContext
  private val prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
  private val lock = Mutex()
  private var state: AuthState = load()
  private var service: AuthorizationService? = null

  private val _signedIn = MutableStateFlow(state.isAuthorized)
  val signedIn: StateFlow<Boolean> = _signedIn.asStateFlow()

  private fun load(): AuthState =
    prefs.getString(KEY, null)?.let { runCatching { AuthState.jsonDeserialize(it) }.getOrNull() } ?: AuthState()

  private fun save() {
    prefs.edit().putString(KEY, state.jsonSerializeString()).apply()
    _signedIn.value = state.isAuthorized
  }

  private fun service(): AuthorizationService = service ?: AuthorizationService(appContext).also { service = it }

  /** The screen to show for signing in. Fetches the sign-in server's settings first. */
  suspend fun signInIntent(): Intent = withContext(Dispatchers.Main) {
    val config = suspendCancellableCoroutine<AuthorizationServiceConfiguration> { cont ->
      AuthorizationServiceConfiguration.fetchFromIssuer(Uri.parse(ISSUER)) { cfg, ex ->
        if (!cont.isActive) return@fetchFromIssuer
        if (cfg != null) cont.resume(cfg)
        else cont.resumeWith(Result.failure(ex ?: IllegalStateException("No sign-in settings")))
      }
    }
    val request = AuthorizationRequest.Builder(config, CLIENT_ID, ResponseTypeValues.CODE, Uri.parse(REDIRECT))
      .setScopes("openid", "profile", "offline_access")
      .build()
    service().getAuthorizationRequestIntent(request)
  }

  /** Finishes signing in with what the sign-in screen sent back. Null when it worked, else why not. */
  suspend fun finishSignIn(data: Intent?): String? = withContext(Dispatchers.Main) {
    if (data == null) return@withContext "Sign-in was closed"
    val response = AuthorizationResponse.fromIntent(data)
    val error = AuthorizationException.fromIntent(data)
    if (response == null) return@withContext error?.errorDescription ?: error?.error ?: "Sign-in was closed"
    val tokens = suspendCancellableCoroutine<Pair<TokenResponse?, AuthorizationException?>> { cont ->
      service().performTokenRequest(response.createTokenExchangeRequest()) { t, ex -> if (cont.isActive) cont.resume(t to ex) }
    }
    lock.withLock {
      state = AuthState(response, error)
      state.update(tokens.first, tokens.second)
      save()
    }
    if (state.isAuthorized) null else tokens.second?.errorDescription ?: "Sign-in didn't finish"
  }

  /** A current access token, refreshed when needed. Null when signed out or the refresh failed. */
  suspend fun accessToken(): String? = lock.withLock {
    if (!state.isAuthorized) return@withLock null
    val (token, ex) = withContext(Dispatchers.Main) {
      suspendCancellableCoroutine<Pair<String?, AuthorizationException?>> { cont ->
        state.performActionWithFreshTokens(service()) { access, _, e -> if (cont.isActive) cont.resume(access to e) }
      }
    }
    if (ex != null && ex.type == AuthorizationException.TYPE_OAUTH_TOKEN_ERROR) {
      // The server turned the refresh down (signed out elsewhere, or 30 days unused).
      state = AuthState()
    }
    save()
    when {
      ex == null -> token
      !state.isAuthorized -> null
      else -> throw java.io.IOException("Couldn't reach the sign-in server")
    }
  }

  fun signOut() {
    state = AuthState()
    save()
  }

  companion object {
    private const val PREFS = "auth"
    private const val KEY = "state"
    const val ISSUER = "https://auth.stoneyshome.com/application/o/pantry/"
    const val CLIENT_ID = "pantry-app"
    const val REDIRECT = "io.github.cstone1983.pantry:/oauth2redirect"
  }
}
