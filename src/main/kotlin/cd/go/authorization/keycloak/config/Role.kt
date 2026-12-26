package cd.go.authorization.keycloak.config

import cd.go.authorization.keycloak.oauth.KeycloakUser
import com.google.gson.annotations.SerializedName

/** A GoCD role whose members are determined by this plugin. */
internal data class Role(
    val name: String = "",
    val configuration: RoleConfiguration = RoleConfiguration(),
)

internal data class RoleConfiguration(
    @SerializedName(GROUPS) private val groups: String? = null,
    @SerializedName(USERS) private val users: String? = null,
) {
    fun includes(user: KeycloakUser): Boolean =
        users.commaSeparated().any { it.equals(user.email, ignoreCase = true) } ||
            groups.commaSeparated().any { it in user.groups.orEmpty() }

    companion object {
        const val GROUPS = "Groups"
        const val USERS = "Users"

        val FIELDS = listOf(
            Field(GROUPS, "Keycloak groups", "Comma-separated, exactly as in the groups claim", required = false),
            Field(USERS, "Users", "Comma-separated e-mail addresses", required = false),
        )

        fun validate(properties: Map<String, String?>): List<ValidationError> {
            val empty = FIELDS.all { properties[it.key].isNullOrBlank() }
            val missing = if (empty) FIELDS.map { ValidationError(it.key, NOTHING_SPECIFIED) } else emptyList()

            return FIELDS.validate(properties) + missing
        }

        private const val NOTHING_SPECIFIED = "At least one of the fields(groups or users) should be specified."
    }
}

/** The names of the [roles] that [user] belongs to, by e-mail address or by Keycloak group. */
internal fun rolesOf(user: KeycloakUser, roles: List<Role>): List<String> =
    roles.filter { it.configuration.includes(user) }.map { it.name }

private fun String?.commaSeparated(): List<String> =
    this.orEmpty().split(',').map(String::trim).filter(String::isNotEmpty)
