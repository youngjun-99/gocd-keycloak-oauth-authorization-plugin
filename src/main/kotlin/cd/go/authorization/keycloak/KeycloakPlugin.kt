package cd.go.authorization.keycloak

import cd.go.authorization.keycloak.protocol.RequestHandler
import com.thoughtworks.go.plugin.api.GoApplicationAccessor
import com.thoughtworks.go.plugin.api.GoPlugin
import com.thoughtworks.go.plugin.api.GoPluginIdentifier
import com.thoughtworks.go.plugin.api.annotation.Extension
import com.thoughtworks.go.plugin.api.exceptions.UnhandledRequestTypeException
import com.thoughtworks.go.plugin.api.logging.Logger
import com.thoughtworks.go.plugin.api.request.GoPluginApiRequest
import com.thoughtworks.go.plugin.api.response.DefaultGoPluginApiResponse
import com.thoughtworks.go.plugin.api.response.GoPluginApiResponse

internal val LOG: Logger = Logger.getLoggerFor(KeycloakPlugin::class.java)

/** Entry point: GoCD instantiates this class and sends it `go.cd.authorization.*` messages. */
@Extension
class KeycloakPlugin : GoPlugin {
    private val handler = RequestHandler()

    override fun initializeGoApplicationAccessor(accessor: GoApplicationAccessor?) = Unit

    override fun pluginIdentifier() = GoPluginIdentifier("authorization", listOf("2.0"))

    override fun handle(request: GoPluginApiRequest): GoPluginApiResponse {
        val body = try {
            handler.handle(request)
        } catch (e: Exception) {
            LOG.error("Error while executing request ${request.requestName()}", e)
            throw e
        } ?: throw UnhandledRequestTypeException(request.requestName())

        return DefaultGoPluginApiResponse.success(body)
    }
}
