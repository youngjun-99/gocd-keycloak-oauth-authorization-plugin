package cd.go.authorization.keycloak.oauth

import com.google.gson.annotations.SerializedName
import java.io.IOException

/** The token endpoint's response. GoCD stores it as the user's credentials for as long as the session lasts. */
internal data class Token(
    @SerializedName("access_token") val accessToken: String = "",
    @SerializedName("expires_in") val expiresIn: Long = 0,
    @SerializedName("token_type") val tokenType: String? = null,
    @SerializedName("refresh_token") val refreshToken: String? = null,
) {
    // The generated toString() would leak the tokens into logs.
    override fun toString() = "Token(tokenType=$tokenType, expiresIn=$expiresIn)"
}

/** The claims of the userinfo endpoint that GoCD has a use for. */
internal data class KeycloakUser(
    val email: String? = null,
    val name: String? = null,
    @SerializedName("preferred_username") val preferredUsername: String? = null,
    /** Only present when a client scope maps the group memberships into userinfo. */
    val groups: List<String>? = null,
)

/** Where to send the browser, and what to remember until it comes back. */
internal data class Authorization(val url: String, val session: Map<String, String>)

internal open class KeycloakException(message: String, cause: Throwable? = null) : IOException(message, cause)
