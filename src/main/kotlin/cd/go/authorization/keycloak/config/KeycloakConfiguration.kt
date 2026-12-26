package cd.go.authorization.keycloak.config

import com.google.gson.annotations.SerializedName
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** An `<authConfig>`: the Keycloak realm to log in with and the client that represents GoCD there. */
internal data class KeycloakConfiguration(
    @SerializedName(ENDPOINT) val endpoint: String = "",
    @SerializedName(REALM) val realm: String = "",
    @SerializedName(CLIENT_ID) val clientId: String = "",
    @SerializedName(CLIENT_SECRET) val clientSecret: String = "",
) {
    // The generated toString() would leak the secret into logs.
    override fun toString() = "KeycloakConfiguration(endpoint=$endpoint, realm=$realm, clientId=$clientId)"

    companion object {
        const val ENDPOINT = "KeycloakEndpoint"
        const val REALM = "KeycloakRealm"
        const val CLIENT_ID = "ClientId"
        const val CLIENT_SECRET = "ClientSecret"

        val FIELDS = listOf(
            Field(ENDPOINT, "Keycloak endpoint", "Base URL that both GoCD and browsers can reach, such as https://auth.example.com"),
            Field(REALM, "Realm", "Name of the realm the users are in"),
            Field(CLIENT_ID, "Client ID", "The OpenID Connect client that represents GoCD"),
            Field(CLIENT_SECRET, "Client secret", "From the client's Credentials tab", secure = true),
        )

        fun of(properties: Map<String, String?>) = KeycloakConfiguration(
            endpoint = properties[ENDPOINT].orEmpty(),
            realm = properties[REALM].orEmpty(),
            clientId = properties[CLIENT_ID].orEmpty(),
            clientSecret = properties[CLIENT_SECRET].orEmpty(),
        )

        fun validate(properties: Map<String, String?>): List<ValidationError> {
            val endpoint = properties[ENDPOINT]
            val malformed = !endpoint.isNullOrBlank() && endpoint.toHttpUrlOrNull() == null

            return FIELDS.validate(properties) +
                listOfNotNull(ValidationError(ENDPOINT, "$ENDPOINT must be an http(s) URL.").takeIf { malformed })
        }
    }
}
