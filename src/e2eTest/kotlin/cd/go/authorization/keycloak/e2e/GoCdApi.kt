package cd.go.authorization.keycloak.e2e

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.util.Base64

/** GoCD's REST API, as the administrator from the password file. */
class GoCdApi(private val baseUrl: URI) {
    private val http = HttpClient.newHttpClient()

    /** Set once security is enabled; until then everybody is an administrator and credentials are ignored. */
    var authenticated = false

    data class Response(val status: Int, val body: JsonObject)

    fun get(path: String) = send("GET", path, null)

    fun post(path: String, body: String) = send("POST", path, body)

    fun patch(path: String, body: String) = send("PATCH", path, body)

    private fun send(method: String, path: String, body: String?): Response {
        val request = HttpRequest.newBuilder(baseUrl.resolve(path))
            .header("Accept", ACCEPT)
            .header("Content-Type", "application/json")
            .method(method, body?.let(HttpRequest.BodyPublishers::ofString) ?: HttpRequest.BodyPublishers.noBody())
        if (authenticated) {
            request.header("Authorization", "Basic " + Base64.getEncoder().encodeToString("admin:admin".toByteArray()))
        }
        val response = http.send(request.build(), HttpResponse.BodyHandlers.ofString())
        val json = runCatching { JsonParser.parseString(response.body()).asJsonObject }
            .getOrElse { error("$method $path answered ${response.statusCode()}: ${response.body()}") }

        return Response(response.statusCode(), json)
    }

    companion object {
        /** The latest version of whichever API is called. */
        const val ACCEPT = "application/vnd.go.cd+json"
    }
}
