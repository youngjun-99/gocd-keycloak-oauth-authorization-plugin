package cd.go.authorization.keycloak.protocol

import com.google.gson.Gson
import com.google.gson.JsonParseException
import com.google.gson.reflect.TypeToken

/*
 * Classes read from JSON must give every constructor parameter a default value: Kotlin then generates the no-arg
 * constructor Gson needs. Without it Gson bypasses the constructor and leaves non-null properties null.
 */
@PublishedApi
internal val GSON = Gson()

internal fun Any.toJson(): String = GSON.toJson(this)

internal inline fun <reified T : Any> fromJson(json: String?): T =
    GSON.fromJson(json, object : TypeToken<T>() {}) ?: throw JsonParseException("Expected JSON but the body was empty")
