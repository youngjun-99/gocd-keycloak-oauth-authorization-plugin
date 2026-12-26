package cd.go.authorization.keycloak.protocol

import cd.go.authorization.keycloak.config.Field
import cd.go.authorization.keycloak.config.KeycloakConfiguration
import cd.go.authorization.keycloak.config.Role
import cd.go.authorization.keycloak.config.ValidationError
import cd.go.authorization.keycloak.oauth.KeycloakUser
import cd.go.authorization.keycloak.oauth.Token
import com.google.gson.annotations.SerializedName

/* The JSON bodies of GoCD's authorization extension 2.0: https://plugin-api.gocd.org/current/authorization/ */

internal data class AuthConfig(
    val id: String = "",
    val configuration: KeycloakConfiguration = KeycloakConfiguration(),
)

internal data class AuthorizationServerUrlRequest(
    @SerializedName("auth_configs") val authConfigs: List<AuthConfig>? = null,
    @SerializedName("authorization_server_callback_url") val callbackUrl: String? = null,
)

internal data class AuthorizationServerUrlResponse(
    @SerializedName("authorization_server_url") val url: String,
    /** GoCD keeps this in the browser's session and hands it back with the fetch-access-token request. */
    @SerializedName("auth_session") val session: Map<String, String>,
)

internal data class FetchAccessTokenRequest(
    @SerializedName("auth_configs") val authConfigs: List<AuthConfig>? = null,
    @SerializedName("auth_session") val session: Map<String, String>? = null,
)

internal data class AuthenticateUserRequest(
    @SerializedName("auth_configs") val authConfigs: List<AuthConfig>? = null,
    @SerializedName("role_configs") val roles: List<Role>? = null,
    val credentials: Token? = null,
)

internal data class AuthenticateUserResponse(val user: User, val roles: List<String>)

internal data class User(
    val username: String,
    @SerializedName("display_name") val displayName: String?,
    val email: String,
) {
    constructor(user: KeycloakUser, email: String) : this(email, user.name, email.trim().lowercase())
}

internal data class Capabilities(
    @SerializedName("supported_auth_type") val supportedAuthType: String = "web",
    @SerializedName("can_search") val canSearch: Boolean = false,
    @SerializedName("can_authorize") val canAuthorize: Boolean = true,
    @SerializedName("can_get_user_roles") val canGetUserRoles: Boolean = false,
)

internal data class Icon(@SerializedName("content_type") val contentType: String, val data: String)

internal data class View(val template: String)

internal data class FieldMetadata(val key: String, val metadata: Flags) {
    constructor(field: Field) : this(field.key, Flags(field.required, field.secure))

    data class Flags(val required: Boolean, val secure: Boolean)
}

internal data class VerifyConnectionResponse(
    val status: String,
    val message: String,
    val errors: List<ValidationError>? = null,
)
