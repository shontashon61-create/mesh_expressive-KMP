package ru.mesh.expressive.data.remote

import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpSend
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.plugin
import io.ktor.http.encodedPath
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.datetime.Clock
import kotlinx.serialization.json.Json
import ru.mesh.expressive.util.RegionDiagnosticsLog

val meshJson: Json = Json {
    ignoreUnknownKeys = true
    isLenient = true
    coerceInputValues = true
    encodeDefaults = true
}

expect fun createPlatformHttpClient(followRedirects: Boolean = true): HttpClient

fun createConfiguredHttpClient(followRedirects: Boolean = true): HttpClient {
    val client = createPlatformHttpClient(followRedirects).config {
        install(ContentNegotiation) {
            json(meshJson)
        }
        install(HttpTimeout) {
            connectTimeoutMillis = 30_000
            requestTimeoutMillis = 45_000
            socketTimeoutMillis = 45_000
        }
    }
    client.plugin(HttpSend).intercept { request ->
        val startedAt = Clock.System.now().toEpochMilliseconds()
        val urlSummary = "${request.method.value} ${request.url.host}${request.url.encodedPath}"
        try {
            val call = execute(request)
            val elapsed = Clock.System.now().toEpochMilliseconds() - startedAt
            RegionDiagnosticsLog.log("HTTP", "$urlSummary -> ${call.response.status.value} (${elapsed}ms)")
            call
        } catch (e: Exception) {
            val elapsed = Clock.System.now().toEpochMilliseconds() - startedAt
            RegionDiagnosticsLog.log("HTTP_ERR", "$urlSummary -> ${e::class.simpleName}: ${e.message} (${elapsed}ms)")
            throw e
        }
    }
    return client
}

expect fun appendDiagnosticsLog(line: String)

expect fun getDeviceTypeForOAuth(): String
expect fun getDeviceModelName(): String
expect fun getOsTypeName(): String
expect fun getOsVersionName(): String
internal const val APP_VERSION_NAME = "3.0.1"
expect fun getCurrentAppVersion(): String
expect fun sha256(bytes: ByteArray): ByteArray
expect fun secureRandomBytes(size: Int): ByteArray
expect suspend fun openBrowserUrl(url: String): Result<Unit>
expect fun getPlatformCacheDir(): String
expect fun writeFileBytes(path: String, bytes: ByteArray, append: Boolean = false)
expect fun deleteFileIfExists(path: String)
expect fun renameFile(fromPath: String, toPath: String): Boolean

/**
 * Поток входящих OAuth callback URL (deep link на Android/iOS или локальный HTTP callback на Desktop).
 */
object OAuthRedirectBus {
    // Keep callbacks that arrive before the ViewModel starts collecting.
    private val pendingRedirects = Channel<String>(capacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val redirects: Flow<String> = pendingRedirects.receiveAsFlow()

    fun emit(redirectUrl: String) {
        if (redirectUrl.isNotBlank()) pendingRedirects.trySend(redirectUrl)
    }
}

/**
 * Запуск локального HTTP callback-сервера для OAuth на Desktop/Linux.
 * На мобильных платформах (Android/iOS) возвращает null, т.к. используется системный deep link.
 */
expect fun startDesktopOAuthCallbackServer(
    onCallbackReceived: (String) -> Unit
): DesktopOAuthServerHandle?

interface DesktopOAuthServerHandle {
    val port: Int
    val callbackUrl: String
    fun stop()
}

private var activeDesktopOAuthServer: DesktopOAuthServerHandle? = null

fun ensureDesktopOAuthServer(onCallbackReceived: (String) -> Unit = {}): DesktopOAuthServerHandle? {
    activeDesktopOAuthServer?.let { return it }
    val handle = startDesktopOAuthCallbackServer(onCallbackReceived)
    activeDesktopOAuthServer = handle
    return handle
}

fun stopDesktopOAuthServer() {
    activeDesktopOAuthServer?.stop()
    activeDesktopOAuthServer = null
}

/**
 * Чисто Kotlin UTF-8 URL-кодирование (RFC 3986 unreserved + опционально + для пробела).
 */
fun urlEncodeUtf8(value: String): String {
    val bytes = value.encodeToByteArray()
    val sb = StringBuilder(bytes.size * 2)
    for (b in bytes) {
        val c = b.toInt() and 0xFF
        val isUnreserved = (c in 'a'.code..'z'.code) ||
            (c in 'A'.code..'Z'.code) ||
            (c in '0'.code..'9'.code) ||
            c == '-'.code || c == '_'.code || c == '.'.code || c == '~'.code
        if (isUnreserved) {
            sb.append(c.toChar())
        } else {
            sb.append('%')
            val hex = "0123456789ABCDEF"
            sb.append(hex[(c ushr 4) and 0x0F])
            sb.append(hex[c and 0x0F])
        }
    }
    return sb.toString()
}

fun urlDecodeUtf8(value: String): String {
    val out = ArrayList<Byte>(value.length)
    var i = 0
    while (i < value.length) {
        val ch = value[i]
        when {
            ch == '+' -> {
                out.add(' '.code.toByte())
                i++
            }
            ch == '%' && i + 2 < value.length -> {
                val hi = value[i + 1].digitToIntOrNull(16)
                val lo = value[i + 2].digitToIntOrNull(16)
                if (hi != null && lo != null) {
                    out.add(((hi shl 4) or lo).toByte())
                    i += 3
                } else {
                    out.add(ch.code.toByte())
                    i++
                }
            }
            else -> {
                val encoded = ch.toString().encodeToByteArray()
                for (b in encoded) out.add(b)
                i++
            }
        }
    }
    return out.toByteArray().decodeToString()
}

/**
 * Лёгкий кроссплатформенный парсер URL без зависимости от android.net.Uri / java.net.URI.
 */
data class ParsedUrl(
    val raw: String,
    val scheme: String,
    val host: String,
    val path: String,
    val queryParams: Map<String, String>
) {
    fun getQueryParameter(name: String): String? = queryParams[name]

    companion object {
        fun parse(url: String): ParsedUrl {
            val trimmed = url.trim()
            val schemeEnd = trimmed.indexOf("://")
            val scheme = if (schemeEnd > 0) trimmed.substring(0, schemeEnd).lowercase() else ""
            val afterScheme = if (schemeEnd > 0) trimmed.substring(schemeEnd + 3) else trimmed

            val fragmentIdx = afterScheme.indexOf('#')
            val withoutFragment = if (fragmentIdx >= 0) afterScheme.substring(0, fragmentIdx) else afterScheme

            val queryIdx = withoutFragment.indexOf('?')
            val authorityAndPath = if (queryIdx >= 0) withoutFragment.substring(0, queryIdx) else withoutFragment
            val queryStr = if (queryIdx >= 0) withoutFragment.substring(queryIdx + 1) else ""

            val slashIdx = authorityAndPath.indexOf('/')
            val host = if (slashIdx >= 0) authorityAndPath.substring(0, slashIdx) else authorityAndPath
            val path = if (slashIdx >= 0) authorityAndPath.substring(slashIdx) else ""

            val params = LinkedHashMap<String, String>()
            if (queryStr.isNotEmpty()) {
                for (pair in queryStr.split('&')) {
                    if (pair.isEmpty()) continue
                    val eqIdx = pair.indexOf('=')
                    if (eqIdx > 0) {
                        val k = urlDecodeUtf8(pair.substring(0, eqIdx))
                        val v = urlDecodeUtf8(pair.substring(eqIdx + 1))
                        params[k] = v
                    } else {
                        params[urlDecodeUtf8(pair)] = ""
                    }
                }
            }
            return ParsedUrl(
                raw = trimmed,
                scheme = scheme,
                host = host,
                path = path,
                queryParams = params
            )
        }
    }
}
