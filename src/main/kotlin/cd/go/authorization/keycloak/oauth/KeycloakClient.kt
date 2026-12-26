package cd.go.authorization.keycloak.oauth

import cd.go.authorization.keycloak.LOG
import cd.go.authorization.keycloak.config.KeycloakConfiguration
import cd.go.authorization.keycloak.protocol.fromJson
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Duration
import java.util.Base64

/** The OpenID Connect authorization code flow against one Keycloak realm. */
internal class KeycloakClient(private val configuration: KeycloakConfiguration) {

    /** Checks that the endpoint is reachable and serves the configured realm. */
    fun verifyConnection() {
        val discovery = fetch<JsonObject>(Request.Builder().url(realmUrl(".well-known/openid-configuration")).build())
        if (!discovery.has("authorization_endpoint")) {
            throw KeycloakException("${configuration.endpoint} did not answer like a Keycloak server.")
        }
    }

    /**
     * Builds the login URL. `state` ties the callback to the browser that started the login, and the PKCE verifier ties
     * the authorization code to it; both stay on the GoCD server until the callback arrives.
     */
    fun startAuthorization(callbackUrl: String): Authorization {
        val state = randomToken()
        val codeVerifier = randomToken()
        val url = realmUrl("protocol/openid-connect/auth").newBuilder()
            .addQueryParameter("client_id", configuration.clientId)
            .addQueryParameter("redirect_uri", callbackUrl)
            .addQueryParameter("response_type", "code")
            .addQueryParameter("scope", SCOPES)
            .addQueryParameter("state", state)
            .addQueryParameter("code_challenge", sha256(codeVerifier))
            .addQueryParameter("code_challenge_method", "S256")
            .build()

        return Authorization(
            url.toString(),
            mapOf(STATE to state, CODE_VERIFIER to codeVerifier, REDIRECT_URI to callbackUrl),
        )
    }

    /** Exchanges the code in the callback's [parameters] for a token, using the [session] of [startAuthorization]. */
    fun fetchToken(parameters: Map<String, String?>, session: Map<String, String>): Token {
        val expectedState = session[STATE]
        val state = parameters["state"]
        if (expectedState == null || state == null || !constantTimeEquals(expectedState, state)) {
            throw KeycloakException("The callback does not belong to a login started in this session (`state` mismatch).")
        }
        parameters["error"]?.let { error ->
            throw KeycloakException("Keycloak refused the login: $error ${parameters["error_description"].orEmpty()}".trim())
        }
        val code = parameters["code"]
        if (code.isNullOrBlank()) {
            throw KeycloakException("The callback has no authorization code.")
        }

        return requestToken(
            "grant_type" to "authorization_code",
            "code" to code,
            "redirect_uri" to session.getValue(REDIRECT_URI),
            "code_verifier" to session.getValue(CODE_VERIFIER),
        )
    }

    /**
     * Fetches the user the [token] belongs to. GoCD calls this again with the same token whenever it re-authenticates a
     * session, by which time the access token has usually expired, so fall back to the refresh token.
     */
    fun fetchUser(token: Token): KeycloakUser =
        try {
            fetchUser(token.accessToken)
        } catch (e: UnauthorizedException) {
            val refreshToken = token.refreshToken ?: throw e
            LOG.debug("[KeycloakClient] The access token is no longer valid, refreshing it.")
            fetchUser(requestToken("grant_type" to "refresh_token", "refresh_token" to refreshToken).accessToken)
        }

    private fun fetchUser(accessToken: String): KeycloakUser = fetch(
        Request.Builder()
            .url(realmUrl("protocol/openid-connect/userinfo"))
            .header("Authorization", "Bearer $accessToken")
            .build(),
    )

    private fun requestToken(vararg parameters: Pair<String, String>): Token {
        val form = FormBody.Builder()
            .add("client_id", configuration.clientId)
            .add("client_secret", configuration.clientSecret)
        parameters.forEach { (name, value) -> form.add(name, value) }

        val token = fetch<Token>(
            Request.Builder().url(realmUrl("protocol/openid-connect/token")).post(form.build()).build(),
        )
        if (token.accessToken.isBlank()) {
            throw KeycloakException("Keycloak did not return an access token.")
        }
        return token
    }

    private inline fun <reified T : Any> fetch(request: Request): T {
        val path = request.url.encodedPath

        return HTTP.newCall(request.newBuilder().header("Accept", "application/json").build()).execute().use { response ->
            val body = response.body.string()
            if (!response.isSuccessful) {
                val message = "Api call to `$path` failed with HTTP ${response.code}: `${body.ifBlank { response.message }.take(500)}`"
                throw if (response.code == 401) UnauthorizedException(message) else KeycloakException(message)
            }
            try {
                fromJson(body)
            } catch (e: JsonParseException) {
                throw KeycloakException("Api call to `$path` did not return the expected JSON.", e)
            }
        }
    }

    private fun realmUrl(path: String): HttpUrl {
        val endpoint = configuration.endpoint.toHttpUrlOrNull()
            ?: throw KeycloakException("`${configuration.endpoint}` is not an http(s) URL.")

        return endpoint.newBuilder()
            .addPathSegment("realms")
            .addPathSegment(configuration.realm)
            .addPathSegments(path)
            .build()
    }

    private class UnauthorizedException(message: String) : KeycloakException(message)

    private companion object {
        const val SCOPES = "openid profile email groups roles"
        const val STATE = "state"
        const val CODE_VERIFIER = "code_verifier"
        const val REDIRECT_URI = "redirect_uri"

        // Shared, because every OkHttpClient owns a connection pool and threads.
        val HTTP = OkHttpClient.Builder()
            .connectTimeout(Duration.ofSeconds(10))
            .writeTimeout(Duration.ofSeconds(10))
            .readTimeout(Duration.ofSeconds(30))
            .build()

        val RANDOM = SecureRandom()

        fun randomToken(): String = base64Url(ByteArray(32).also(RANDOM::nextBytes))

        fun sha256(value: String): String =
            base64Url(MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.US_ASCII)))

        fun base64Url(bytes: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

        fun constantTimeEquals(a: String, b: String): Boolean = MessageDigest.isEqual(a.toByteArray(), b.toByteArray())
    }
}
