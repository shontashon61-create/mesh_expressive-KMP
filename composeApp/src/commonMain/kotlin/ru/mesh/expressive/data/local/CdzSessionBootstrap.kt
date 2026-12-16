package ru.mesh.expressive.data.local

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import ru.mesh.expressive.data.remote.ParsedUrl
import ru.mesh.expressive.data.remote.meshJson
import ru.mesh.expressive.data.remote.urlEncodeUtf8
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/**
 * Первичная SSO-сессия `uchebnik.mos.ru` по cookie МЭШ.
 *
 * Это протокольный OAuth/cookie-обмен: редиректы отключены, Location,
 * meta-refresh и Set-Cookie разбираются вручную. Никаких попыток ЦДЗ здесь
 * не создаётся — только авторизация для read-only просмотра результата.
 */
object CdzSessionBootstrap {

    private const val SCHOOL = "https://school.mos.ru"
    private const val BASE = "https://uchebnik.mos.ru"
    private const val UA =
        "Mozilla/5.0 (X11; Linux x86_64; rv:160.0) Gecko/20100101 Firefox/160.0"
    private const val HTML_ACCEPT =
        "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8"
    private const val SCOPE =
        "email phone profile oic_given_name oic_family_name oic_middle_name oic_birthdate"
    private const val ROLE = "student"
    private const val RGN = "77"

    private val META_REFRESH_1 = Regex(
        "<meta[^>]+http-equiv\\s*=\\s*[\"']?refresh[\"']?[^>]*content\\s*=\\s*[\"']([^\"']+)[\"']",
        RegexOption.IGNORE_CASE
    )
    private val META_REFRESH_2 = Regex(
        "<meta[^>]+content\\s*=\\s*[\"']([^\"']+)[\"'][^>]*http-equiv\\s*=\\s*[\"']?refresh[\"']?",
        RegexOption.IGNORE_CASE
    )
    private val META_URL = Regex("url\\s*=\\s*(.+)$", RegexOption.IGNORE_CASE)

    internal data class Result(val token: String?, val cookies: Map<String, String>)

    internal fun authorizeUrl(state: String): String {
        val redirect = "$BASE/authenticate?" + query(
            "backurl" to "/exam/",
            "role" to ROLE,
            "rgn" to RGN
        )
        return "$SCHOOL/v1/oauth/sudir/authorize?" + query(
            "client_id" to "library",
            "scope" to SCOPE,
            "response_type" to "code",
            "response_mode" to "query",
            "redirect_uri" to redirect,
            "state" to state
        )
    }

    internal fun callbackUrl(state: String, code: String): String =
        "$BASE/acl/api/session/callback?" + query(
            "state" to state,
            "code" to code,
            "rgn" to RGN,
            "aupd_current_role" to ROLE
        )

    internal fun metaRefreshUrl(html: String): String? {
        val head = META_REFRESH_1.find(html)?.groupValues?.getOrNull(1)
            ?: META_REFRESH_2.find(html)?.groupValues?.getOrNull(1)
            ?: return null
        val url = META_URL.find(head)?.groupValues?.getOrNull(1)?.trim() ?: return null
        return unescapeAmp(url)
    }

    internal fun isUchebnikAuth(url: String): Boolean {
        val parsed = ParsedUrl.parse(url)
        return cdzBootstrapOrigin(url) == CdzTrustedOrigin.TEXTBOOK &&
            parsed.path.trimEnd('/') == "/authenticate"
    }

    internal fun codeAndState(url: String): Pair<String, String>? {
        val parsed = ParsedUrl.parse(url)
        val code = parsed.queryParams["code"].orEmpty()
        val state = parsed.queryParams["state"].orEmpty()
        return if (code.isBlank() || state.isBlank()) null else code to state
    }

    @OptIn(ExperimentalUuidApi::class)
    internal suspend fun bootstrap(
        cookies: MutableMap<String, String>,
        client: HttpClient
    ): Result? = withContext(Dispatchers.IO) {
        if (cookies.isEmpty()) return@withContext null
        val state = Uuid.random().toString().replace("-", "")
        val scoped = mutableMapOf<CdzTrustedOrigin, MutableMap<String, String>>()
        suspend fun cookiesFor(origin: CdzTrustedOrigin): MutableMap<String, String> {
            scoped[origin]?.let { return it }
            val legacy = origin.legacyCookies(cookies).toMutableMap()
            if (origin == CdzTrustedOrigin.TEXTBOOK) {
                val schoolToken = cookies["aet"] ?: cookies["auth_token"]
                if (legacy["aupd_token"] == schoolToken) legacy.remove("aupd_token")
            }
            legacy.putAll(origin.platformCookies())
            scoped[origin] = legacy
            return legacy
        }

        var current = authorizeUrl(state)
        var code: String? = null
        var callbackState: String? = null

        for (hop in 0 until 8) {
            val origin = cdzBootstrapOrigin(current) ?: return@withContext null
            val response = get(client, current, cookiesFor(origin), origin, HTML_ACCEPT) ?: return@withContext null
            if (response.status !in 200..399) return@withContext null
            val next = response.location ?: metaRefreshUrl(response.body) ?: return@withContext null
            val resolved = resolveUrl(current, next)
            if (isUchebnikAuth(resolved)) {
                val pair = codeAndState(resolved) ?: return@withContext null
                code = pair.first
                callbackState = pair.second
                break
            }
            current = resolved
        }

        val freshCode = code ?: return@withContext null
        val freshState = callbackState ?: return@withContext null
        if (freshState != state) return@withContext null

        val textbookCookies = cookiesFor(CdzTrustedOrigin.TEXTBOOK)
        val callback = get(
            client,
            callbackUrl(freshState, freshCode),
            textbookCookies,
            CdzTrustedOrigin.TEXTBOOK,
            "application/json, text/plain, */*"
        ) ?: return@withContext null
        if (callback.status !in 200..299) return@withContext null

        val body = callback.body.trim()
        val token = body.takeIf { looksLikeJwt(it) }
            ?: runCatching {
                val obj = meshJson.parseToJsonElement(body) as? JsonObject
                (obj?.get("accessTokenEom") as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
            }.getOrNull()

        if (token.isNullOrBlank() && !CdzCookieJar.hasSessionCookies(textbookCookies)) {
            return@withContext null
        }
        // Only the known durable credentials go back into the old flat store.
        // Cookies like CSRF nonces from a redirect cannot migrate into other origins.
        val persisted = cookies.toMutableMap()
        scoped.forEach { (origin, jar) -> persisted.putAll(origin.legacyCookies(jar)) }
        Result(token, persisted)
    }

    private class HttpResponse(
        val status: Int,
        val location: String?,
        val body: String
    )

    private suspend fun get(
        client: HttpClient,
        url: String,
        cookies: MutableMap<String, String>,
        origin: CdzTrustedOrigin,
        accept: String
    ): HttpResponse? {
        if (cdzBootstrapOrigin(url) != origin) return null
        return try {
            val bearer = cookies["aet"]?.takeIf { it.isNotBlank() }
                ?: cookies["auth_token"]?.takeIf { it.isNotBlank() }
            val resp = client.get(url) {
                header("User-Agent", UA)
                header("Accept", accept)
                header("Accept-Language", "ru-RU,ru;q=0.9")
                header("Referer", "$BASE/exam/")
                if (origin == CdzTrustedOrigin.SCHOOL && !bearer.isNullOrBlank()) {
                    header("Authorization", "Bearer $bearer")
                }
                if (cookies.isNotEmpty()) {
                    header("Cookie", CdzCookieJar.header(cookies))
                }
            }
            val setCookies = resp.headers.getAll("Set-Cookie").orEmpty()
            CdzCookieJar.store(setCookies, cookies)
            HttpResponse(
                status = resp.status.value,
                location = resp.headers["Location"],
                body = resp.bodyAsText()
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }

    private fun resolveUrl(base: String, location: String): String {
        if (location.startsWith("http://", ignoreCase = true) ||
            location.startsWith("https://", ignoreCase = true)
        ) {
            return location
        }
        if (location.startsWith("//")) return "https:$location"
        val parsed = ParsedUrl.parse(base)
        val origin = "${parsed.scheme.ifBlank { "https" }}://${parsed.host}"
        return if (location.startsWith("/")) {
            "$origin$location"
        } else {
            val baseDir = parsed.path.substringBeforeLast('/', "")
            "$origin$baseDir/$location"
        }
    }

    private fun query(vararg values: Pair<String, String>): String =
        values.joinToString("&") { (key, value) -> "$key=${urlEncodeUtf8(value)}" }

    private fun unescapeAmp(value: String): String =
        value.replace("&amp;", "&").replace("&#38;", "&")

    private fun looksLikeJwt(value: String): Boolean =
        value.count { it == '.' } == 2 && value.length > 40
}
