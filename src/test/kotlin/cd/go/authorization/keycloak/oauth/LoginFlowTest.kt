package cd.go.authorization.keycloak.oauth

import cd.go.authorization.keycloak.KeycloakPlugin
import cd.go.authorization.keycloak.json
import cd.go.authorization.keycloak.send
import com.google.gson.JsonObject
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.security.MessageDigest
import java.util.Base64

/** Exercises the OAuth messages through the plugin's entry point against a stubbed Keycloak. */
class LoginFlowTest {
    private val plugin = KeycloakPlugin()
    private val keycloak = MockWebServer()

    @BeforeEach
    fun start() = keycloak.start()

    @AfterEach
    fun stop() = keycloak.close()

    @Test
    fun `sends the browser to Keycloak with state and PKCE`() {
        val (url, session) = startLogin()
        val other = startLogin().second

        assertThat(url.encodedPath).isEqualTo("/realms/gocd/protocol/openid-connect/auth")
        assertThat(url.queryParameter("client_id")).isEqualTo("client-id")
        assertThat(url.queryParameter("redirect_uri")).isEqualTo(CALLBACK)
        assertThat(url.queryParameter("response_type")).isEqualTo("code")
        assertThat(url.queryParameter("scope")).isEqualTo("openid profile email groups roles")
        assertThat(url.queryParameter("state")).isEqualTo(session["state"].asString).isNotEqualTo(other["state"].asString)
        assertThat(url.queryParameter("code_challenge_method")).isEqualTo("S256")
        assertThat(url.queryParameter("code_challenge")).isEqualTo(s256(session["code_verifier"].asString))
        assertThat(url.toString()).doesNotContain("client-secret", session["code_verifier"].asString)
    }

    @Test
    fun `supports a Keycloak served below a path`() {
        listOf("auth", "auth/").forEach {
            assertThat(startLogin(it).first.encodedPath).isEqualTo("/auth/realms/gocd/protocol/openid-connect/auth")
        }
    }

    @Test
    fun `exchanges the authorization code for a token`() {
        val session = startLogin().second
        keycloak.enqueue(TOKEN)

        val token = fetchToken(session, mapOf("code" to "the code", "state" to session["state"].asString))

        assertThat(token).isEqualTo(
            json("""{"access_token": "access", "expires_in": 60, "token_type": "Bearer", "refresh_token": "refresh"}"""),
        )
        val request = keycloak.takeRequest()
        assertThat(request.method).isEqualTo("POST")
        assertThat(request.url.encodedPath).isEqualTo("/realms/gocd/protocol/openid-connect/token")
        assertThat(request.form()).isEqualTo(
            mapOf(
                "client_id" to "client-id",
                "client_secret" to "client-secret",
                "grant_type" to "authorization_code",
                "code" to "the code",
                "redirect_uri" to CALLBACK,
                "code_verifier" to session["code_verifier"].asString,
            ),
        )
    }

    @Test
    fun `rejects callbacks whose state was not issued to this session`() {
        val session = startLogin().second

        listOf(
            session to mapOf("code" to "code", "state" to "forged"),
            session to mapOf("code" to "code"),
            JsonObject() to mapOf("code" to "code", "state" to "forged"),
        ).forEach { (storedSession, parameters) ->
            assertThatThrownBy { fetchToken(storedSession, parameters) }.hasMessageContaining("`state` mismatch")
        }
        assertThat(keycloak.requestCount).isZero()
    }

    @Test
    fun `reports the error Keycloak redirected back with`() {
        val session = startLogin().second
        val state = session["state"].asString

        assertThatThrownBy {
            fetchToken(session, mapOf("state" to state, "error" to "invalid_scope", "error_description" to "Invalid scopes: groups"))
        }.hasMessage("Keycloak refused the login: invalid_scope Invalid scopes: groups")
        assertThatThrownBy { fetchToken(session, mapOf("state" to state)) }
            .hasMessage("The callback has no authorization code.")
    }

    @Test
    fun `reports a failed token request`() {
        val session = startLogin().second
        keycloak.enqueue(MockResponse(code = 400, body = """{"error": "invalid_grant"}"""))

        assertThatThrownBy { fetchToken(session, mapOf("code" to "code", "state" to session["state"].asString)) }
            .hasMessageContaining("/realms/gocd/protocol/openid-connect/token")
            .hasMessageContaining("HTTP 400")
            .hasMessageContaining("invalid_grant")
    }

    @Test
    fun `authenticates the user and assigns roles`() {
        keycloak.enqueue(MockResponse(body = USER_INFO))

        val roles = """[
            {"name": "admin", "auth_config_id": "keycloak", "configuration": {"Groups": "gocd-admins"}},
            {"name": "viewer", "auth_config_id": "keycloak", "configuration": {"Groups": "viewers"}}
        ]"""

        assertThat(authenticate(roles = roles)).isEqualTo(
            json(
                """{
                  "user": {"username": "Alice@example.com", "display_name": "Alice Kim", "email": "alice@example.com"},
                  "roles": ["admin"]
                }""",
            ),
        )
        val request = keycloak.takeRequest()
        assertThat(request.url.encodedPath).isEqualTo("/realms/gocd/protocol/openid-connect/userinfo")
        assertThat(request.headers["Authorization"]).isEqualTo("Bearer access")
    }

    @Test
    fun `refreshes an expired access token and uses the new one`() {
        keycloak.enqueue(MockResponse(code = 401))
        keycloak.enqueue(MockResponse(body = """{"access_token": "fresh", "expires_in": 60, "token_type": "Bearer"}"""))
        keycloak.enqueue(MockResponse(body = USER_INFO))

        assertThat(authenticate().asJsonObject["user"].asJsonObject["username"].asString).isEqualTo("Alice@example.com")

        keycloak.takeRequest()
        assertThat(keycloak.takeRequest().form())
            .containsEntry("grant_type", "refresh_token")
            .containsEntry("refresh_token", "refresh")
            .containsEntry("client_secret", "client-secret")
        assertThat(keycloak.takeRequest().headers["Authorization"]).isEqualTo("Bearer fresh")
    }

    @Test
    fun `fails when the session is gone from Keycloak`() {
        keycloak.enqueue(MockResponse(code = 401))
        keycloak.enqueue(MockResponse(code = 400, body = """{"error": "invalid_grant", "error_description": "Session not active"}"""))

        assertThatThrownBy { authenticate() }.hasMessageContaining("Session not active")
    }

    @Test
    fun `fails when the access token is rejected and there is no refresh token`() {
        keycloak.enqueue(MockResponse(code = 401))

        assertThatThrownBy { authenticate(credentials = """{"access_token": "access"}""") }.hasMessageContaining("HTTP 401")
    }

    @Test
    fun `refuses users without an email`() {
        keycloak.enqueue(MockResponse(body = """{"preferred_username": "alice"}"""))

        assertThatThrownBy { authenticate() }.hasMessage("Keycloak user `alice` has no e-mail address.")
    }

    @Test
    fun `verifies the connection to the realm`() {
        keycloak.enqueue(MockResponse(body = """{"authorization_endpoint": "http://keycloak/auth"}"""))

        assertThat(plugin.send("auth-config.verify-connection", configuration()))
            .isEqualTo(json("""{"status": "success", "message": "Connection ok"}"""))
        assertThat(keycloak.takeRequest().url.encodedPath).isEqualTo("/realms/gocd/.well-known/openid-configuration")
    }

    @Test
    fun `reports a failed connection`() {
        keycloak.enqueue(MockResponse(code = 404, body = """{"error": "Realm does not exist"}"""))
        keycloak.enqueue(MockResponse(body = "<html>not Keycloak</html>"))
        keycloak.enqueue(MockResponse(body = "{}"))

        repeat(3) {
            val response = plugin.send("auth-config.verify-connection", configuration()).asJsonObject
            assertThat(response["status"].asString).isEqualTo("failure")
            assertThat(response["message"].asString).startsWith("Could not connect to Keycloak: ")
        }

        val invalid = plugin.send("auth-config.verify-connection", "{}").asJsonObject
        assertThat(invalid["status"].asString).isEqualTo("validation-failed")
        assertThat(invalid["errors"].asJsonArray).hasSize(4)
        assertThat(keycloak.requestCount).isEqualTo(3)
    }

    private fun configuration(path: String = "") = """{
        "KeycloakEndpoint": "${keycloak.url("/$path")}",
        "KeycloakRealm": "gocd",
        "ClientId": "client-id",
        "ClientSecret": "client-secret"
    }"""

    private fun authConfigs(path: String = "") = """[{"id": "keycloak", "configuration": ${configuration(path)}}]"""

    private fun startLogin(path: String = ""): Pair<HttpUrl, JsonObject> {
        val body = """{"auth_configs": ${authConfigs(path)}, "authorization_server_callback_url": "$CALLBACK"}"""
        val response = plugin.send("authorization-server-url", body).asJsonObject

        return response["authorization_server_url"].asString.toHttpUrl() to response["auth_session"].asJsonObject
    }

    private fun fetchToken(session: JsonObject, parameters: Map<String, String>) =
        plugin.send("fetch-access-token", """{"auth_configs": ${authConfigs()}, "auth_session": $session}""", parameters)

    // GoCD keeps the credentials as a map of strings, so numbers come back quoted.
    private fun authenticate(
        credentials: String = """{"access_token": "access", "expires_in": "60", "refresh_token": "refresh"}""",
        roles: String = "[]",
    ) = plugin.send(
        "authenticate-user",
        """{"auth_configs": ${authConfigs()}, "role_configs": $roles, "credentials": $credentials}""",
    )

    private fun RecordedRequest.form(): Map<String, String?> {
        val url = "http://form/?${body!!.utf8()}".toHttpUrl()
        return url.queryParameterNames.associateWith(url::queryParameter)
    }

    private fun s256(verifier: String) = Base64.getUrlEncoder().withoutPadding()
        .encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()))

    private companion object {
        const val CALLBACK = "http://gocd:8153/go/plugin/cd.go.authorization.keycloak/authenticate"
        const val USER_INFO =
            """{"sub": "1", "email": "Alice@example.com", "name": "Alice Kim", "preferred_username": "alice", "groups": ["gocd-admins"]}"""
        val TOKEN = MockResponse(
            body = """{"access_token": "access", "expires_in": 60, "token_type": "Bearer", "refresh_token": "refresh", "scope": "openid"}""",
        )
    }
}
