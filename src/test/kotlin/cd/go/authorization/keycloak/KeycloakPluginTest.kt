package cd.go.authorization.keycloak

import com.thoughtworks.go.plugin.api.annotation.Extension
import com.thoughtworks.go.plugin.api.exceptions.UnhandledRequestTypeException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource
import java.util.Base64

class KeycloakPluginTest {
    private val plugin = KeycloakPlugin()

    @Test
    fun `can be discovered and instantiated by GoCD`() {
        assertThat(KeycloakPlugin::class.java).hasAnnotation(Extension::class.java)
        assertThat(KeycloakPlugin::class.java.getConstructor().newInstance()).isNotNull()
        assertThat(plugin.pluginIdentifier().extension).isEqualTo("authorization")
        assertThat(plugin.pluginIdentifier().supportedExtensionVersions).containsExactly("2.0")
    }

    @Test
    fun `plugin descriptor has every placeholder filled in`() {
        assertThat(javaClass.getResource("/plugin.xml")!!.readText())
            .contains("""<go-plugin id="cd.go.authorization.keycloak" version="1">""")
            .containsPattern("<version>\\d+\\.\\d+\\.\\d+</version>")
            .doesNotContain("\${")
    }

    @Test
    fun `only claims the capabilities it implements`() {
        assertThat(plugin.send("get-capabilities")).isEqualTo(
            json("""{"supported_auth_type": "web", "can_search": false, "can_authorize": true, "can_get_user_roles": false}"""),
        )
    }

    @ParameterizedTest
    @ValueSource(strings = ["search-users", "get-user-roles", "is-valid-user", "nonsense"])
    fun `rejects unsupported requests`(name: String) {
        assertThatThrownBy { plugin.send(name, "{}") }.isInstanceOf(UnhandledRequestTypeException::class.java)
    }

    @Test
    fun `returns the icon`() {
        val icon = plugin.send("get-icon").asJsonObject

        assertThat(icon["content_type"].asString).isEqualTo("image/png")
        assertThat(Base64.getDecoder().decode(icon["data"].asString))
            .isEqualTo(javaClass.getResource("/keycloak.png")!!.readBytes())
    }

    @Test
    fun `describes the auth config fields`() {
        assertThat(plugin.send("auth-config.get-metadata")).isEqualTo(
            json(
                """[
                  {"key": "KeycloakEndpoint", "metadata": {"required": true, "secure": false}},
                  {"key": "KeycloakRealm", "metadata": {"required": true, "secure": false}},
                  {"key": "ClientId", "metadata": {"required": true, "secure": false}},
                  {"key": "ClientSecret", "metadata": {"required": true, "secure": true}}
                ]""",
            ),
        )
    }

    @Test
    fun `describes the role config fields`() {
        assertThat(plugin.send("role-config.get-metadata")).isEqualTo(
            json(
                """[
                  {"key": "Groups", "metadata": {"required": false, "secure": false}},
                  {"key": "Users", "metadata": {"required": false, "secure": false}}
                ]""",
            ),
        )
    }

    @ParameterizedTest
    @CsvSource("auth-config,4", "role-config,2")
    fun `views have an input and an error message for every field`(config: String, count: Int) {
        val template = plugin.send("$config.get-view").asJsonObject["template"].asString
        val keys = plugin.send("$config.get-metadata").asJsonArray.map { it.asJsonObject["key"].asString }

        assertThat(keys).hasSize(count)
        assertThat(Regex("""ng-model="(\w+)"""").findAll(template).map { it.groupValues[1] }.toList()).isEqualTo(keys)
        assertThat(keys).allSatisfy { assertThat(template).contains("{{GOINPUTNAME[$it].\$error.server}}") }
    }

    @Test
    fun `hides the client secret while it is typed`() {
        val template = plugin.send("auth-config.get-view").asJsonObject["template"].asString

        assertThat(template).containsPattern("""<input type="password" [^>]*ng-model="ClientSecret"""")
        assertThat(template.split("type=\"password\"")).hasSize(2)
    }

    @Test
    fun `reports blank auth config fields`() {
        assertThat(plugin.send("auth-config.validate", """{"ClientId": " "}""")).isEqualTo(
            json(
                """[
                  {"key": "KeycloakEndpoint", "message": "KeycloakEndpoint must not be blank."},
                  {"key": "KeycloakRealm", "message": "KeycloakRealm must not be blank."},
                  {"key": "ClientId", "message": "ClientId must not be blank."},
                  {"key": "ClientSecret", "message": "ClientSecret must not be blank."}
                ]""",
            ),
        )
    }

    @Test
    fun `reports malformed endpoints and unknown fields`() {
        val config = """{"KeycloakEndpoint": "keycloak", "KeycloakRealm": "r", "ClientId": "c", "ClientSecret": "s", "X": "y"}"""

        assertThat(plugin.send("auth-config.validate", config)).isEqualTo(
            json(
                """[
                  {"key": "X", "message": "Is an unknown property"},
                  {"key": "KeycloakEndpoint", "message": "KeycloakEndpoint must be an http(s) URL."}
                ]""",
            ),
        )
    }

    @Test
    fun `requires a role to have groups or users`() {
        assertThat(plugin.send("role-config.validate", "{}").asJsonArray.map { it.asJsonObject["key"].asString })
            .containsExactly("Groups", "Users")
        assertThat(plugin.send("role-config.validate", """{"Groups": "admins"}""")).isEqualTo(json("[]"))
        assertThat(plugin.send("role-config.validate", """{"Users": "a@example.com"}""")).isEqualTo(json("[]"))
    }

    @ParameterizedTest
    @ValueSource(strings = ["authorization-server-url", "fetch-access-token", "authenticate-user"])
    fun `requires an auth config`(name: String) {
        listOf("{}", """{"auth_configs": []}""").forEach { body ->
            assertThatThrownBy { plugin.send(name, """${body.dropLast(1)}${if (body == "{}") "" else ","}"credentials": {}}""") }
                .hasMessageContaining("No authorization configuration found.")
        }
    }
}
