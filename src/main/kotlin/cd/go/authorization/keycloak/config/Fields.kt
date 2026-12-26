package cd.go.authorization.keycloak.config

/** A property the administrator fills in. GoCD stores [secure] ones encrypted. */
internal data class Field(
    val key: String,
    val label: String,
    val help: String,
    val required: Boolean = true,
    val secure: Boolean = false,
)

internal data class ValidationError(val key: String, val message: String)

/** Reports the required properties that are blank and the properties that are not declared. */
internal fun List<Field>.validate(properties: Map<String, String?>): List<ValidationError> {
    val blank = filter { it.required && properties[it.key].isNullOrBlank() }
        .map { ValidationError(it.key, "${it.key} must not be blank.") }
    val unknown = (properties.keys - map { it.key }.toSet())
        .map { ValidationError(it, "Is an unknown property") }

    return blank + unknown
}

/** The form GoCD shows for these fields: an AngularJS template in which GoCD replaces `GOINPUTNAME`. */
internal fun List<Field>.toForm(): String = joinToString("\n") { field ->
    val error = "GOINPUTNAME[${field.key}].\$error.server"
    val type = if (field.secure) "password" else "text"
    val asterisk = if (field.required) "<span class='asterix'>*</span>" else ""

    """
    <div class="form_item_block">
        <label ng-class="{'is-invalid-label': $error}">${field.label}:$asterisk <small>${field.help}</small></label>
        <input type="$type" ng-class="{'is-invalid-input': $error}" ng-model="${field.key}" ng-required="${field.required}"/>
        <span class="form_error form-error" ng-class="{'is-visible': $error}" ng-show="$error">{{$error}}</span>
    </div>
    """.trimIndent()
}
