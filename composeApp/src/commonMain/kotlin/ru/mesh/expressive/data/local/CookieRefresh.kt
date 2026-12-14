package ru.mesh.expressive.data.local

import ru.mesh.expressive.data.remote.IosOriginPolicy
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import ru.mesh.expressive.data.remote.MeshNetworkClient
import ru.mesh.expressive.data.remote.ParsedUrl
import ru.mesh.expressive.data.remote.meshJson
import ru.mesh.expressive.util.DiagnosticEvent
import ru.mesh.expressive.util.RegionDiagnosticsLog

/**
 * Exchanges a saved QR/cookie jar for a fresh `aupd_token` without another QR scan.
 */
object CookieRefresh {
    private const val SCHOOL = "https://school.mos.ru"
    private const val UA =
        "Mozilla/5.0 (X11; Linux x86_64; rv:159.0) Gecko/20100101 Firefox/159.0"
    private const val HTML_ACCEPT =
        "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8"

    private val DEFAULT_COOKIES = listOf(
        "auth_flag" to "main",
        "subsystem_id" to "2",
        "aupd_current_role" to "2:2"
    )

    private const val CALLBACK_MARK = "/v3/auth/sudir/callback?code="
    private val OAUTH_URL = Regex("https://login\\.mos\\.ru/sps/oauth/ae[^\"'<>\\s]*")

    data class Result(val token: String, val jar: Map<String, String>)

    internal fun cookieHeader(jar: Map<String, String>): String {
        val all = LinkedHashMap(jar)
        DEFAULT_COOKIES.forEach { (key, value) -> if (!all.containsKey(key)) all[key] = value }
        return all.entries.joinToString("; ") { "${it.key}=${it.value}" }
    }

    internal fun oauthUrlFromHtml(html: String): String? =
        OAUTH_URL.find(html)?.value?.replace("&amp;", "&")

    internal fun isCallbackUrl(url: String): Boolean = url.contains(CALLBACK_MARK)

    fun parseJar(raw: String?): Map<String, String> {
        val text = raw?.trim().orEmpty()
        if (text.isBlank()) return emptyMap()
        if (text.startsWith("[")) {
            return runCatching {
                val array = meshJson.parseToJsonElement(text) as? JsonArray ?: return emptyMap()
                buildMap {
                    for (el in array) {
                        val item = el as? JsonObject ?: continue
                        val name = item["name"]?.takeIf { it !is JsonNull }?.jsonPrimitive?.content?.trim().orEmpty()
                        val value = item["value"]?.takeIf { it !is JsonNull }?.jsonPrimitive?.content?.trim().orEmpty()
                        if (name.isNotEmpty() && value.isNotEmpty()) put(name, value)
                    }
                }
            }.getOrDefault(emptyMap())
        }
        if (text.startsWith("{")) {
            return runCatching {
                val obj = meshJson.parseToJsonElement(text) as? JsonObject ?: return emptyMap()
                buildMap {
                    for ((key, v) in obj) {
                        val value = (v as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content?.trim().orEmpty()
                        if (key.isNotBlank() && value.isNotEmpty()) put(key, value)
                    }
                }
            }.getOrDefault(emptyMap())
        }
        return text.split(';').mapNotNull { part ->
            val idx = part.indexOf('=')
            if (idx <= 0) return@mapNotNull null
            val name = part.substring(0, idx).trim()
            val value = part.substring(idx + 1).trim()
            if (name.isNotEmpty() && value.isNotEmpty()) name to value else null
        }.toMap()
    }

    fun jarToJson(jar: Map<String, String>): String {
        val obj = buildJsonObject {
            jar.forEach { (key, value) -> put(key, JsonPrimitive(value)) }
        }
        return obj.toString()
    }

    suspend fun refresh(
        jar: Map<String, String>,
        client: HttpClient = MeshNetworkClient.noRedirectHttpClient
    ): Result? {
        // An unscoped legacy jar cannot be forwarded through an iOS sign-in redirect.
        // Leave the normal provider refresh and the existing re-authentication dialog in control.
        if (IosOriginPolicy.enforced || jar.isEmpty()) return null
        return try {
            val cookies = LinkedHashMap(jar)
            val old = cookies["aupd_token"]
            if (old.isNullOrBlank()) return null
            RegionDiagnosticsLog.log(DiagnosticEvent.COOKIE_REFRESH_BEGIN)

            var response = get(client, "$SCHOOL/v3/auth/sudir/login", "$SCHOOL/", cookies) ?: return null
            val oauth = response.location?.let { resolve(response.url, it) }
                ?: oauthUrlFromHtml(response.body)
                ?: run {
                    RegionDiagnosticsLog.log(DiagnosticEvent.COOKIE_NO_ENTRY)
                    return null
                }

            response = get(client, oauth, "$SCHOOL/", cookies) ?: return null
            val callback = response.location?.let { resolve(response.url, it) } ?: return null
            if (!isCallbackUrl(callback)) {
                RegionDiagnosticsLog.log(DiagnosticEvent.COOKIE_NO_CALLBACK)
                return null
            }

            get(client, callback, oauth, cookies)
            val fresh = cookies["aupd_token"]?.takeIf { it.isNotBlank() && it != old } ?: run {
                RegionDiagnosticsLog.log(DiagnosticEvent.COOKIE_UNCHANGED)
                return null
            }
            RegionDiagnosticsLog.log(DiagnosticEvent.COOKIE_RENEWED)
            Result(fresh, cookies)
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            RegionDiagnosticsLog.log(DiagnosticEvent.COOKIE_REFRESH_FAILED)
            null
        }
    }

    private class Http(val url: String, val location: String?, val body: String)

    private suspend fun get(
        client: HttpClient,
        url: String,
        referer: String,
        cookies: MutableMap<String, String>
    ): Http? = runCatching {
        val resp = client.get(url) {
            header("User-Agent", UA)
            header("Accept", HTML_ACCEPT)
            header("Referer", referer)
            header("Cookie", cookieHeader(cookies))
        }
        val setCookies = resp.headers.getAll("Set-Cookie").orEmpty()
        for (raw in setCookies) {
            val pair = raw.substringBefore(';').trim()
            val idx = pair.indexOf('=')
            if (idx <= 0) continue
            val name = pair.substring(0, idx).trim()
            val value = pair.substring(idx + 1).trim()
            if (name.isNotEmpty() && value.isNotEmpty()) cookies[name] = value
        }
        val location = resp.headers["Location"]
        val body = runCatching { resp.bodyAsText() }.getOrDefault("")
        Http(url, location, body)
    }.getOrNull()

    private fun resolve(base: String, location: String): String {
        if (location.startsWith("http://", ignoreCase = true) || location.startsWith("https://", ignoreCase = true)) {
            return location
        }
        val parsed = ParsedUrl.parse(base)
        val origin = "${parsed.scheme.ifBlank { "https" }}://${parsed.host}"
        return if (location.startsWith("/")) {
            "$origin$location"
        } else {
            val baseDir = parsed.path.substringBeforeLast('/', "")
            "$origin$baseDir/$location"
        }
    }
}
