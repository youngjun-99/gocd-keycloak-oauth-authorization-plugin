package cd.go.authorization.keycloak.protocol

import cd.go.authorization.keycloak.LOG
import cd.go.authorization.keycloak.config.KeycloakConfiguration
import cd.go.authorization.keycloak.config.RoleConfiguration
import cd.go.authorization.keycloak.config.rolesOf
import cd.go.authorization.keycloak.config.toForm
import cd.go.authorization.keycloak.oauth.KeycloakClient
import cd.go.authorization.keycloak.oauth.KeycloakException
import com.thoughtworks.go.plugin.api.request.GoPluginApiRequest
import java.io.IOException
import java.util.Base64

/** Answers the messages GoCD sends to an authorization plugin. */
internal class RequestHandler(
    private val clientFor: (KeycloakConfiguration) -> KeycloakClient = ::KeycloakClient,
) {
    /** The JSON response body, or `null` when the plugin does not support the request. */
    fun handle(request: GoPluginApiRequest): String? {
        val body = request.requestBody()

        return when (request.requestName().removePrefix("go.cd.authorization.")) {
            "get-icon" -> icon().toJson()
            "get-capabilities" -> Capabilities().toJson()

            "auth-config.get-metadata" -> KeycloakConfiguration.FIELDS.map(::FieldMetadata).toJson()
            "auth-config.get-view" -> View(KeycloakConfiguration.FIELDS.toForm()).toJson()
            "auth-config.validate" -> KeycloakConfiguration.validate(fromJson(body)).toJson()
            "auth-config.verify-connection" -> verifyConnection(fromJson(body)).toJson()

            "role-config.get-metadata" -> RoleConfiguration.FIELDS.map(::FieldMetadata).toJson()
            "role-config.get-view" -> View(RoleConfiguration.FIELDS.toForm()).toJson()
            "role-config.validate" -> RoleConfiguration.validate(fromJson(body)).toJson()

            "authorization-server-url" -> authorizationServerUrl(fromJson(body)).toJson()
            "fetch-access-token" -> {
                val fetch = fromJson<FetchAccessTokenRequest>(body)
                clientFor(fetch.authConfigs.first("Get Access Token"))
                    .fetchToken(request.requestParameters().orEmpty(), fetch.session.orEmpty())
                    .toJson()
            }
            "authenticate-user" -> authenticateUser(fromJson(body)).toJson()

            else -> null
        }
    }

    private fun authorizationServerUrl(request: AuthorizationServerUrlRequest): AuthorizationServerUrlResponse {
        val configuration = request.authConfigs.first("Authorization Server Url")
        val callbackUrl = requireNotNull(request.callbackUrl) { "GoCD did not send a callback URL." }
        val authorization = clientFor(configuration).startAuthorization(callbackUrl)

        return AuthorizationServerUrlResponse(authorization.url, authorization.session)
    }

    private fun authenticateUser(request: AuthenticateUserRequest): AuthenticateUserResponse {
        val configuration = request.authConfigs.first("Authenticate")
        val token = request.credentials ?: throw KeycloakException("GoCD did not send any credentials.")
        val user = clientFor(configuration).fetchUser(token)
        // The e-mail address is the GoCD username, so there is nobody to log in without one.
        val email = user.email?.takeIf(String::isNotBlank)
            ?: throw KeycloakException("Keycloak user `${user.preferredUsername}` has no e-mail address.")
        val roles = rolesOf(user, request.roles.orEmpty())
        LOG.debug("[Authenticate] User `$email` is assigned the roles $roles.")

        return AuthenticateUserResponse(User(user, email), roles)
    }

    private fun verifyConnection(properties: Map<String, String?>): VerifyConnectionResponse {
        val errors = KeycloakConfiguration.validate(properties)
        if (errors.isNotEmpty()) {
            return VerifyConnectionResponse("validation-failed", "Validation failed for the given Auth Config", errors)
        }

        return try {
            clientFor(KeycloakConfiguration.of(properties)).verifyConnection()
            VerifyConnectionResponse("success", "Connection ok")
        } catch (e: IOException) {
            LOG.warn("[Verify Connection] ${e.message}", e)
            VerifyConnectionResponse("failure", "Could not connect to Keycloak: ${e.message}")
        }
    }

    private fun icon(): Icon {
        val png = checkNotNull(javaClass.getResourceAsStream("/keycloak.png")).use { it.readBytes() }
        return Icon("image/png", Base64.getEncoder().encodeToString(png))
    }

    private fun List<AuthConfig>?.first(action: String): KeycloakConfiguration =
        this?.firstOrNull()?.configuration ?: throw KeycloakException("[$action] No authorization configuration found.")
}
