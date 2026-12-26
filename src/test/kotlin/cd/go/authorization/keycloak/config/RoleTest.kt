package cd.go.authorization.keycloak.config

import cd.go.authorization.keycloak.oauth.KeycloakUser
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class RoleTest {
    private val user = KeycloakUser(email = "Alice@Example.com", groups = listOf("developers", "/ops/admins"))

    private fun rolesFor(user: KeycloakUser, groups: String? = null, users: String? = null) =
        rolesOf(user, listOf(Role("role", RoleConfiguration(groups, users))))

    @Test
    fun `assigns no roles when none are configured`() {
        assertThat(rolesOf(user, emptyList())).isEmpty()
    }

    @Test
    fun `assigns every matching role`() {
        val roles = listOf(
            Role("by-group", RoleConfiguration(groups = "developers")),
            Role("by-user", RoleConfiguration(users = "alice@example.com")),
            Role("other", RoleConfiguration(groups = "testers", users = "bob@example.com")),
        )

        assertThat(rolesOf(user, roles)).containsExactly("by-group", "by-user")
    }

    @Test
    fun `matches users regardless of case and surrounding whitespace`() {
        assertThat(rolesFor(user, users = "bob@example.com ,\n ALICE@example.com \n")).isNotEmpty()
    }

    @Test
    fun `matches complete group names only`() {
        assertThat(rolesFor(user, groups = " testers,\n/ops/admins ")).isNotEmpty()
        assertThat(rolesFor(user, groups = "admins,develop,Developers")).isEmpty()
    }

    @Test
    fun `blank entries match nobody`() {
        assertThat(rolesFor(KeycloakUser(email = "", groups = listOf("")), groups = " , ", users = ",")).isEmpty()
    }

    @Test
    fun `user without the groups claim or an email is in no group`() {
        assertThat(rolesFor(KeycloakUser(), groups = "developers", users = "alice@example.com")).isEmpty()
    }
}
