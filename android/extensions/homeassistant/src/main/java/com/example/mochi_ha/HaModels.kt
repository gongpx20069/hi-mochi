package com.example.mochi_ha

import com.example.mochi_extension.ExtensionApiValidator
import com.example.mochi_extension.ExtensionRiskLevel
import com.example.mochi_extension.ExtensionToolDefinition
import java.net.InetAddress
import java.net.Proxy
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient

internal enum class HaError {
    INVALID_INPUT, NETWORK_POLICY, AUTHORIZATION, CONNECTION, PROTOCOL, LIMIT,
    CHANGED, STORAGE, REMOTE_TOOL, TIMEOUT,
}

internal class HaException(val code: HaError) : java.io.IOException(code.name)

internal fun requireHa(condition: Boolean, error: HaError = HaError.INVALID_INPUT) {
    if (!condition) throw HaException(error)
}

@Serializable
internal data class HaTool(
    val name: String,
    val description: String,
    val schema: JsonObject,
    val readOnlyHint: Boolean = false,
) {
    // A changed remote schema must not inherit a previously granted permission.
    val fingerprint: String get() = sha256("$name\n$description\n$schema\n$readOnlyHint")
}

@Serializable
internal data class HaConnection(
    val id: String = UUID.randomUUID().toString(),
    val revision: String = UUID.randomUUID().toString(),
    val name: String,
    val endpoint: String,
    val allowLan: Boolean,
    val allowHttp: Boolean,
    val accessToken: String,
    val refreshToken: String? = null,
    val clientId: String? = null,
    val expiresAt: Long = Long.MAX_VALUE,
    val tools: List<HaTool> = emptyList(),
    val allowed: Set<String> = emptySet(),
) {
    override fun toString(): String = "HaConnection(id=$id, revision=$revision)"

    fun alias(tool: HaTool): String = "ha_${id.replace("-", "").take(16)}_${tool.fingerprint.take(20)}"

    fun redact(value: JsonObject): JsonObject {
        var text = value.toString().replace(accessToken, "[redacted]")
        refreshToken?.takeIf { it.isNotEmpty() }?.let { text = text.replace(it, "[redacted]") }
        return parseHaObject(text)
    }

    fun definitions(): List<ExtensionToolDefinition> = tools.filter { it.fingerprint in allowed }.map {
        ExtensionToolDefinition(
            alias(it),
            "Home Assistant MCP: ${it.name}. Connection: $name. ${it.description}".take(240),
            JsonObject(it.schema + ("x-ha-revision" to JsonPrimitive(revision))).toString(),
            if (it.readOnlyHint) ExtensionRiskLevel.READ else ExtensionRiskLevel.SENSITIVE,
            true,
        )
    }
}

internal fun sha256(value: String): String = MessageDigest.getInstance("SHA-256")
    .digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

internal fun validateConnections(connections: List<HaConnection>) {
    requireHa(connections.size <= 4 && connections.map { it.id }.distinct().size == connections.size, HaError.LIMIT)
    connections.forEach {
        requireHa(it.id.matches(Regex("[a-f0-9-]{36}")) && it.revision.matches(Regex("[a-f0-9-]{36}")))
        requireHa(it.name.isNotBlank() && it.name.length <= 64 && it.name.none(Char::isISOControl))
        requireHa(it.accessToken.length in 1..16_384 && it.accessToken.matches(Regex("[A-Za-z0-9._~+/-]+=*")))
        requireHa(it.refreshToken == null || it.refreshToken.length in 1..16_384 &&
            it.refreshToken.matches(Regex("[A-Za-z0-9._~+/-]+=*")))
        HaNetwork.url(it)
        requireHa(it.tools.size <= 128 && it.tools.map(HaTool::name).distinct().size == it.tools.size, HaError.LIMIT)
        requireHa(it.allowed.all { key -> it.tools.any { tool -> tool.fingerprint == key } })
    }
    val definitions = connections.flatMap(HaConnection::definitions)
    requireHa(ExtensionApiValidator.toolDefinitionsError(definitions) == null, HaError.LIMIT)
    requireHa(definitions.sumOf { it.inputSchemaJson.toByteArray().size + it.description.toByteArray().size } <= 384 * 1_024,
        HaError.LIMIT)
}

internal object HaNetwork {
    fun url(config: HaConnection): HttpUrl {
        val url = config.endpoint.toHttpUrlOrNull() ?: throw HaException(HaError.INVALID_INPUT)
        requireHa(url.username.isEmpty() && url.password.isEmpty() && url.fragment == null && url.query == null)
        requireHa(url.encodedPath.matches(Regex("/api/mcp(?:/[A-Za-z0-9_-]+)?/?")))
        requireHa(url.isHttps || config.allowHttp && config.allowLan, HaError.NETWORK_POLICY)
        return url
    }

    fun validateAddresses(addresses: List<InetAddress>, config: HaConnection) {
        requireHa(addresses.isNotEmpty(), HaError.CONNECTION)
        addresses.forEach { address ->
            requireHa(!address.isAnyLocalAddress && !address.isMulticastAddress && !address.isLinkLocalAddress,
                HaError.NETWORK_POLICY)
            val bytes = address.address.map { it.toInt() and 255 }
            if (bytes.size == 4) requireHa(bytes[0] != 0 && bytes[0] < 224, HaError.NETWORK_POLICY)
            val privateAddress = address.isLoopbackAddress || address.isSiteLocalAddress ||
                bytes.size == 4 && bytes[0] == 100 && bytes[1] in 64..127 ||
                address.address.size == 16 && (address.address[0].toInt() and 0xfe) == 0xfc
            requireHa(!privateAddress || config.allowLan, HaError.NETWORK_POLICY)
            requireHa(url(config).isHttps || privateAddress, HaError.NETWORK_POLICY)
        }
    }

    fun client(config: HaConnection): OkHttpClient {
        val endpoint = url(config)
        if (endpoint.host.contains(':') || endpoint.host.all { it.isDigit() || it == '.' }) {
            validateAddresses(listOf(InetAddress.getByName(endpoint.host)), config)
        }
        return OkHttpClient.Builder()
            .proxy(Proxy.NO_PROXY)
            .dns { hostname ->
                requireHa(hostname == endpoint.host, HaError.NETWORK_POLICY)
                Dns.SYSTEM.lookup(hostname).also { validateAddresses(it, config) }
            }
            .addInterceptor { chain ->
                val target = chain.request().url
                requireHa(target.scheme == endpoint.scheme && target.host == endpoint.host && target.port == endpoint.port,
                    HaError.NETWORK_POLICY)
                chain.proceed(chain.request())
            }
            .addNetworkInterceptor { chain ->
                val response = chain.proceed(chain.request())
                // OkHttp can follow Retry-After: 0 on 503 even with connection retries disabled.
                if (response.code == 503) {
                    response.close()
                    throw HaException(HaError.CONNECTION)
                }
                response
            }
            .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
            .connectTimeout(15, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS)
            .callTimeout(90, TimeUnit.SECONDS).build()
    }
}
