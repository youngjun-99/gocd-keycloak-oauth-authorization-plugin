package cd.go.authorization.keycloak

import com.google.gson.JsonElement
import com.google.gson.JsonParser
import com.thoughtworks.go.plugin.api.request.DefaultGoPluginApiRequest

/** Sends the plugin a message the way GoCD does, and returns the parsed response body. */
internal fun KeycloakPlugin.send(
    name: String,
    body: String? = null,
    parameters: Map<String, String> = emptyMap(),
): JsonElement {
    val request = DefaultGoPluginApiRequest("authorization", "2.0", "go.cd.authorization.$name")
    body?.let(request::setRequestBody)
    request.setRequestParams(parameters)
    val response = handle(request)
    check(response.responseCode() == 200)

    return json(response.responseBody())
}

internal fun json(text: String): JsonElement = JsonParser.parseString(text)
