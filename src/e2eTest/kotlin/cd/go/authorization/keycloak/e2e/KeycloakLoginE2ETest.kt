package cd.go.authorization.keycloak.e2e

import cd.go.authorization.keycloak.e2e.Environment.Companion.ACCESS_TOKEN_LIFESPAN
import cd.go.authorization.keycloak.e2e.Environment.Companion.GOCD_URL
import cd.go.authorization.keycloak.e2e.Environment.Companion.KEYCLOAK_URL
import cd.go.authorization.keycloak.e2e.Environment.Companion.REAUTHENTICATION_INTERVAL
import com.google.gson.JsonParser
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInfo
import org.junit.jupiter.api.TestInstance
import org.openqa.selenium.By

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class KeycloakLoginE2ETest {
    private val environment = Environment()
    private val api get() = environment.api

    @BeforeAll
    fun configureGoCd() {
        environment.start()

        val passwords = """{"id": "passwords", "plugin_id": "cd.go.authentication.passwordfile",
            "properties": [{"key": "PasswordFilePath", "value": "/passwords"}]}"""
        assertThat(api.post("admin/security/auth_configs", passwords)).matches({ it.status == 200 }, "created")
        api.authenticated = true

        listOf(
            api.post("admin/security/auth_configs", keycloakAuthConfig()),
            api.post("admin/security/roles", role("keycloak-admins", "Groups", "gocd-admins")),
            api.post("admin/security/roles", role("reviewers", "Users", "Bob@example.com, nobody@example.com")),
            api.patch(
                "admin/security/system_admins",
                """{"operations": {"users": {"add": ["admin"]}, "roles": {"add": ["keycloak-admins"]}}}""",
            ),
        ).forEach { assertThat(it).matches({ response -> response.status == 200 }, "accepted") }
    }

    @AfterAll
    fun stop() = environment.close()

    @Test
    fun `GoCD loads the plugin`() {
        val info = api.get("admin/plugin_info/$PLUGIN_ID").body

        assertThat(info["status"].asJsonObject["state"].asString).isEqualTo("active")
        assertThat(info["about"].asJsonObject["version"].asString).isEqualTo(Environment.property("pluginVersion"))
        val capabilities = info["extensions"].asJsonArray.single().asJsonObject["capabilities"].asJsonObject
        assertThat(capabilities["supported_auth_type"].asString).isEqualToIgnoringCase("web")
        assertThat(capabilities["can_authorize"].asBoolean).isTrue()
    }

    @Test
    fun `GoCD checks the connection and validates the configuration through the plugin`() {
        val path = "admin/internal/security/auth_configs/verify_connection"

        assertThat(api.post(path, keycloakAuthConfig()).body["status"].asString).isEqualTo("success")
        assertThat(api.post(path, keycloakAuthConfig(realm = "missing")).body["status"].asString).isEqualTo("failure")

        val invalid = api.post("admin/security/auth_configs", keycloakAuthConfig(id = "invalid", realm = ""))
        assertThat(invalid.status).isEqualTo(422)
        assertThat(invalid.body.toString()).contains("KeycloakRealm must not be blank.")
    }

    @Test
    fun `member of a Keycloak group logs in and gets the role of the group`(test: TestInfo) = browse(test) {
        login("alice")
        waitForText("Alice Kim")
        screenshot("logged-in")

        val user = currentUser()
        assertThat(user["login_name"].asString).isEqualTo("alice@example.com")
        assertThat(user["display_name"].asString).isEqualTo("Alice Kim")
        assertThat(user["email"].asString).isEqualTo("alice@example.com")
        assertThat(rolesOf("alice@example.com")).containsExactly("keycloak-admins")
        assertThat(callApi("admin/security/auth_configs").first).isEqualTo(200)
    }

    @Test
    fun `administrator edits the configuration in the plugin's form`(test: TestInfo) = browse(test) {
        fun input(key: String) = By.cssSelector("input[ng-model='$key']")
        fun button(id: String) = By.xpath("(//*[@data-test-id='$id'])[last()]")

        login("alice")
        open("$GOCD_URL/go/admin/security/auth_configs")
        click(button("auth-config-edit"))

        assertThat(valueOf(input("KeycloakEndpoint"))).isEqualTo(KEYCLOAK_URL)
        assertThat(valueOf(input("KeycloakRealm"))).isEqualTo("gocd")
        assertThat(valueOf(input("ClientId"))).isEqualTo("gocd")
        click(button("button-check-connection"))
        waitForText("Connection ok")
        screenshot("configuration-form")

        fill(input("KeycloakEndpoint"), "keycloak")
        click(button("button-save"))
        waitForText("KeycloakEndpoint must be an http(s) URL.")
    }

    @Test
    fun `other user logs in without administrator rights`(test: TestInfo) = browse(test) {
        login("bob")

        assertThat(currentUser()["login_name"].asString).isEqualTo("bob@example.com")
        assertThat(rolesOf("bob@example.com")).containsExactly("reviewers")
        assertThat(callApi("admin/security/auth_configs").first).isEqualTo(403)
    }

    @Test
    fun `wrong password does not get past Keycloak`(test: TestInfo) = browse(test) {
        startLogin()
        submitCredentials("alice", "wrong")
        waitForText("Invalid username or password")

        assertThat(url).startsWith(KEYCLOAK_URL)
        open("$GOCD_URL/go/pipelines")
        waitForUrl("$GOCD_URL/go/auth/login")
        assertNotLoggedIn()
    }

    @Test
    fun `callback with a forged state is rejected`(test: TestInfo) = browse(test) {
        startLogin()
        open("$GOCD_URL/go/plugin/$PLUGIN_ID/authenticate?state=forged&code=code")

        waitForUrl("$GOCD_URL/go/auth/login")
        waitForText("There was an unknown error authenticating you.")
        assertNotLoggedIn()
        assertThat(environment.pluginLog()).contains("`state` mismatch")
    }

    @Test
    fun `session outlives the access token until the user is disabled in Keycloak`(test: TestInfo) = browse(test) {
        val id = JsonParser.parseString(environment.kcadm("get", "users", "-q", "username=carol"))
            .asJsonArray.single().asJsonObject["id"].asString
        login("carol")
        // The dashboard polls GoCD, so the session may have been re-authenticated just before the token expired.
        Thread.sleep((ACCESS_TOKEN_LIFESPAN + REAUTHENTICATION_INTERVAL).plusSeconds(1).toMillis())

        assertThat(currentUser()["login_name"].asString).isEqualTo("carol@example.com")
        assertThat(environment.kcadm("get", "events", "-q", "type=REFRESH_TOKEN", "-q", "user=$id")).contains("REFRESH_TOKEN")

        environment.kcadm("update", "users/$id", "-s", "enabled=false")
        Thread.sleep(REAUTHENTICATION_INTERVAL.plusSeconds(1).toMillis())

        assertNotLoggedIn()
    }

    @Test
    fun `log does not contain credentials`(test: TestInfo) {
        browse(test) { login("alice") }

        // JWTs start with the encoding of `{"`.
        assertThat(environment.pluginLog()).contains("[Authenticate] User").doesNotContain("eyJ", "gocd-secret")
    }

    private fun browse(test: TestInfo, actions: Browser.() -> Unit) = environment.openBrowser().use { browser ->
        try {
            browser.actions()
        } catch (e: Throwable) {
            runCatching { browser.screenshot("FAILED ${test.testMethod.get().name}") }
            throw e
        }
    }

    private fun Browser.currentUser() = callApi("current_user").let { (status, body) ->
        assertThat(status).describedAs(body).isEqualTo(200)
        JsonParser.parseString(body).asJsonObject
    }

    private fun Browser.assertNotLoggedIn() = assertThat(callApi("current_user").first).isEqualTo(401)

    private fun rolesOf(username: String): List<String> =
        api.get("users/$username").body["roles"].asJsonArray.map { it.asJsonObject["name"].asString }

    private fun keycloakAuthConfig(id: String = "keycloak", realm: String = "gocd") = """{
        "id": "$id",
        "plugin_id": "$PLUGIN_ID",
        "properties": [
            {"key": "KeycloakEndpoint", "value": "$KEYCLOAK_URL"},
            {"key": "KeycloakRealm", "value": "$realm"},
            {"key": "ClientId", "value": "gocd"},
            {"key": "ClientSecret", "value": "gocd-secret"}
        ]
    }"""

    private fun role(name: String, key: String, value: String) = """{
        "name": "$name",
        "type": "plugin",
        "attributes": {"auth_config_id": "keycloak", "properties": [{"key": "$key", "value": "$value"}]}
    }"""

    private companion object {
        const val PLUGIN_ID = "cd.go.authorization.keycloak"
    }
}
