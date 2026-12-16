package ru.mesh.expressive.data.repository

import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.http.URLBuilder
import io.ktor.http.encodedPath
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import ru.mesh.expressive.data.local.CdzCookieJar
import ru.mesh.expressive.data.local.CdzSessionBootstrap
import ru.mesh.expressive.data.local.CookieJarStore
import ru.mesh.expressive.data.local.SessionManager
import ru.mesh.expressive.data.remote.ApiResponse
import ru.mesh.expressive.data.remote.CdzReadApi
import ru.mesh.expressive.data.remote.CdzRefreshPayload
import ru.mesh.expressive.data.remote.ParsedUrl
import ru.mesh.expressive.data.remote.RegionRegistry
import ru.mesh.expressive.data.remote.createPlatformHttpClient
import ru.mesh.expressive.data.remote.meshJson
import ru.mesh.expressive.data.remote.urlDecodeUtf8
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

class CdzSolveException(
    message: String,
    val launchLinkRejected: Boolean = false,
) : Exception(message)

/**
 * Клиент нативного решения ЦДЗ (`uchebnik.mos.ru`) на Ktor 3.
 *
 * Сеть не логируется, токены и cookie не попадают в журнал.
 */
class CdzSolveClient private constructor(
    private val sessionManager: SessionManager,
    val pageUrl: String,
) {

    companion object {
        const val BASE = "https://uchebnik.mos.ru"
        private const val UA =
            "Mozilla/5.0 (X11; Linux x86_64; rv:160.0) Gecko/20100101 Firefox/160.0"

        private val CHALLENGE = Regex("""(?:/webtests)?(?:/exam)?/challenge/([0-9]+)""")
        /** Достаёт UUID/страницу ЦДЗ из launcher-ссылки `activity_url`. */
        fun derivePageUrl(startUrl: String): String? {
            val query = startUrl.substringBefore('#').substringAfter('?', "")
            val fields = query.split('&').filter { it.isNotBlank() }
            val key: (String) -> String = { urlDecodeUtf8(it.substringBefore('=')) }
            val rawActivity = fields.firstOrNull { key(it) == "activity_url" } ?: return null
            val activity = urlDecodeUtf8(rawActivity.substringAfter('=', ""))
            if (!activity.startsWith("http://") && !activity.startsWith("https://")) return null
            val rest = fields.filterNot { key(it) == "activity_url" }.joinToString("&")
            if (rest.isEmpty()) return activity
            val page = activity.substringBefore('#')
            val fragment = activity.removePrefix(page)
            val separator = when {
                page.endsWith('?') || page.endsWith('&') -> ""
                '?' in page -> "&"
                else -> "?"
            }
            return "$page$separator$rest$fragment"
        }

        private fun trustedChallengeId(page: String): String? {
            // The native client is explicitly tied to this service. A launcher
            // may carry an encoded URL, but no redirect can expand this scope.
            if (!page.startsWith("https://", ignoreCase = true)) return null
            val url = runCatching { URLBuilder(page).build() }.getOrNull() ?: return null
            if (url.protocol.name != "https" || url.host != "uchebnik.mos.ru" ||
                url.port != 443 || url.user != null || url.password != null) return null
            return CHALLENGE.matchEntire(url.encodedPath.trimEnd('/'))?.groupValues?.get(1)
        }

        fun challengeOf(url: String): String? = trustedChallengeId(url)

        internal fun nativeChallengePage(startUrl: String): String? {
            val trimmed = startUrl.trim()
            val page = derivePageUrl(trimmed) ?: trimmed
            return page.takeIf { trustedChallengeId(it) != null }
        }

        suspend fun create(
            sessionManager: SessionManager,
            startUrl: String,
        ): CdzSolveClient {
            val pageUrl = nativeChallengePage(startUrl)
                ?: throw CdzSolveException("В ссылке запуска нет задания ЦДЗ.")
            return CdzSolveClient(sessionManager, pageUrl)
        }
    }

    private val httpClient: HttpClient by lazy {
        createPlatformHttpClient(followRedirects = false).config {
            install(HttpTimeout) {
                connectTimeoutMillis = 20_000L
                requestTimeoutMillis = 30_000L
                socketTimeoutMillis = 30_000L
            }
        }
    }

    private val api: CdzReadApi by lazy {
        CdzReadApi(httpClient, BASE)
    }

    private val jar = LinkedHashMap<String, String>()
    private var auth: SessionAuth? = null

    private data class SessionAuth(
        val token: String,
        val userId: String,
        val profileId: String,
        val profileJson: String
    )

    private data class RefreshResult(val token: String?, val profileId: String?)

    suspend fun ensureSession(): Boolean = withContext(Dispatchers.IO) {
        if (auth != null) return@withContext true
        if (jar.isEmpty()) {
            jar.putAll(CookieJarStore.collect(sessionManager))
        }
        if (jar.isEmpty()) {
            throw CdzSolveException("Нет cookie-сессии МЭШ. Войдите заново через QR или cookie.")
        }
        auth = establishSession(pageUrl) ?: auth
        if (auth == null) {
            throw CdzSolveException("Не удалось обновить сессию uchebnik.mos.ru.")
        }
        persistCookies()
        true
    }

    /**
     * Принудительный refresh перед отправкой ответа/завершением.
     */
    suspend fun refreshSession(): Boolean = withContext(Dispatchers.IO) {
        if (jar.isEmpty()) {
            jar.putAll(CookieJarStore.collect(sessionManager))
        }
        if (jar.isEmpty()) return@withContext false
        auth = establishSession(pageUrl) ?: auth
        persistCookies()
        auth != null
    }

    private fun persistCookies() {
        if (jar.isNotEmpty()) {
            sessionManager.authCookies = meshJson.encodeToString(jar)
        }
    }

    private suspend fun establishSession(referer: String): SessionAuth? {
        var eomToken: String? = null
        var profileIdOverride: String? = null

        var sessionRefreshed = false
        if (CdzCookieJar.hasSessionCookies(jar)) {
            val refreshed = refreshOnce(referer)
            if (refreshed != null && !refreshed.token.isNullOrBlank()) {
                eomToken = refreshed.token
                if (!refreshed.profileId.isNullOrBlank()) profileIdOverride = refreshed.profileId
                sessionRefreshed = true
            }
        }

        if (!sessionRefreshed) {
            jar.remove("Session-Id-External")
            jar.remove("Session-Eom-Profile")
            val boot = CdzSessionBootstrap.bootstrap(cookies = jar, client = httpClient)
            if (boot != null) {
                jar.putAll(boot.cookies)
                if (!boot.token.isNullOrBlank()) eomToken = boot.token
                val refreshed = refreshOnce(referer)
                if (refreshed != null) {
                    if (!refreshed.token.isNullOrBlank()) eomToken = refreshed.token
                    if (!refreshed.profileId.isNullOrBlank()) profileIdOverride = refreshed.profileId
                }
            }
        }

        val token: String? = eomToken
            ?: jar["aupd_token"]?.takeIf { it.isNotBlank() }
            ?: sessionManager.authToken
                ?.removePrefix("Bearer ")
                ?.trim()
                ?.takeIf { it.isNotBlank() }

        persistCookies()
        val accessToken = token?.takeIf { it.isNotBlank() } ?: return null
        val claims = claimsOf(accessToken)
        val userId = claims.string("usr")
            .ifBlank { claims.string("sub") }
            .ifBlank { jar["obr_id"].orEmpty() }
            .ifBlank { sessionManager.personId.takeIf { it > 0L }?.toString().orEmpty() }
            .ifBlank { sessionManager.studentId.takeIf { it > 0L }?.toString().orEmpty() }
            .ifBlank { sessionManager.profileId.takeIf { it.isNotBlank() }.orEmpty() }
        val profiles = profilesOf(claims)
        val preferredId = profileIdOverride?.takeIf { it.isNotBlank() }
        val profile = if (preferredId != null) {
            profiles.firstOrNull { it.string("id") == preferredId }
                ?: profiles.firstOrNull { it.string("type") == "student" }
                ?: profiles.firstOrNull()
        } else {
            profiles.firstOrNull { it.string("type") == "student" }
                ?: profiles.firstOrNull()
        }
        val claimProfileId = preferredId ?: profile?.string("id").orEmpty()
        val profileId = claimProfileId.ifBlank {
            sessionManager.studentId.takeIf { it > 0L }?.toString()
                ?: sessionManager.profileId
        }
        val profileJson = if (profile != null && profile.string("id").isNotBlank()) {
            profile.toString()
        } else {
            buildJsonObject {
                put("id", profileId)
                put("type", "student")
            }.toString()
        }
        return SessionAuth(
            token = accessToken,
            userId = userId,
            profileId = profileId,
            profileJson = profileJson
        )
    }

    private suspend fun refreshOnce(referer: String): RefreshResult? {
        val refreshHeaders = buildMap {
            put("User-Agent", UA)
            put("Accept", "application/json;charset=UTF-8")
            put("Content-Type", "application/json")
            put("X-Mes-Subsystem", "testw")
            put("Origin", BASE)
            put("Referer", referer)
            val sharingKey = param("sharing_key")
            if (sharingKey.isNotBlank()) put("Sharing-key", sharingKey)
            if (jar.isNotEmpty()) put("Cookie", CdzCookieJar.header(jar))
        }
        val response = api.refresh(
            headers = refreshHeaders,
            body = "null"
        )
        val setCookies = response.headers.entries
            .firstOrNull { it.key.equals("Set-Cookie", ignoreCase = true) }
            ?.value.orEmpty()
        CdzCookieJar.store(setCookies, jar)
        if (!response.isSuccessful) {
            return null
        }
        val raw = response.body().orEmpty()
        val payload = parseRefreshPayload(raw)
        val token = payload?.accessTokenEom?.takeIf { it.isNotBlank() }
        return RefreshResult(token, payload?.profileId)
    }

    /** Cookie нативной CDZ-сессии для скачивания видео и файлов. */
    fun cookieHeader(): String = CdzCookieJar.header(jar)

    private fun headers(
        referer: String,
        contentType: String? = "application/json",
    ): Map<String, String> {
        val current = auth ?: throw CdzSolveException("Сессия не установлена.")
        return buildMap {
            put("User-Agent", UA)
            put("Accept", "application/json;charset=UTF-8")
            if (contentType != null) put("Content-Type", contentType)
            if (current.userId.isNotBlank()) put("User-Id", current.userId)
            if (current.profileId.isNotBlank()) put("Profile-Id", current.profileId)
            put("Profile", current.profileJson)
            put("Authorization", "Bearer ${current.token}")
            put("X-Mes-Subsystem", "testw")
            put("Origin", BASE)
            put("Referer", referer)
            val sharingKey = param("sharing_key")
            if (sharingKey.isNotBlank()) put("Sharing-key", sharingKey)
            if (jar.isNotEmpty()) put("Cookie", CdzCookieJar.header(jar))
        }
    }

    private fun param(name: String): String {
        val query = pageUrl.substringBefore('#').substringAfter('?', "")
        val raw = query.split('&')
            .firstOrNull { it.substringBefore('=') == name }
            ?.substringAfter('=', "")
            .orEmpty()
        if (raw.isEmpty()) return ""
        return runCatching { urlDecodeUtf8(raw) }.getOrDefault(raw)
    }

    /** HTTP 500 не гарантирует, что запись не состоялась: повторяем только чтение. */
    private suspend fun <T> withSessionRetry(
        readOnly: Boolean = false,
        call: suspend () -> ApiResponse<T>
    ): ApiResponse<T> {
        ensureSession()
        var response = call()
        if (shouldRetryCdzRequest(response.code(), readOnly)) {
            auth = null
            jar.remove("Session-Id-External")
            jar.remove("Session-Eom-Profile")
            ensureSession()
            response = call()
        }
        persistCookies()
        return response
    }

    suspend fun challengeInfo(challenge: String): JsonObject =
        withContext(Dispatchers.IO) {
            val response = withSessionRetry(readOnly = true) {
                api.challengeInfo(challenge, headers(pageUrl))
            }
            response.requireCdzObject("Не удалось загрузить информацию о ЦДЗ")
        }

    suspend fun startAttempt(challenge: String): JsonObject =
        withContext(Dispatchers.IO) {
            val rawActor = param("actor")
            val rawActivityId = param("activityId")
            val regParam = param("registration")
            val contextParam = param("context")
            val hasAnyLrsParam = rawActor.isNotBlank() || rawActivityId.isNotBlank() ||
                regParam.isNotBlank() || contextParam.isNotBlank()

            val lrsBody: String? = if (hasAnyLrsParam) {
                val personId = sessionManager.personId.takeIf { it > 0L }
                    ?: sessionManager.studentId.takeIf { it > 0L }
                    ?: sessionManager.profileId.toLongOrNull()?.takeIf { it > 0L }
                    ?: jar["obr_id"]?.toLongOrNull()
                    ?: auth?.userId?.toLongOrNull()
                    ?: 0L
                val regionCode = RegionRegistry.currentRegion.rgn.takeIf { it > 0 } ?: 77
                val actorFromUrl = cdzActorFromDecodedParam(rawActor)
                val actorStr = actorFromUrl ?: buildJsonObject {
                    put("objectType", "Agent")
                    put("account", buildJsonObject { put("name", "$regionCode:$personId") })
                }.toString()
                val activityIdParam = rawActivityId.ifBlank { "$BASE/exam/challenge/$challenge" }
                val isCorrupted = challenge.isBlank() || actorStr.isBlank() ||
                    regParam.isBlank() || activityIdParam.isBlank() || contextParam.isBlank()
                buildJsonObject {
                    put("actorParam", actorStr)
                    put("registrationParam", regParam)
                    put("activityIdParam", activityIdParam)
                    put(
                        "resultOverviewUrl",
                        "$BASE/webtests/exam/challenge/$challenge/attempt/{attemptId}"
                    )
                    put(
                        "resultManagementUrl",
                        "$BASE/webtests/exam/challenge/$challenge/context/{assignmentContextId}/attempt/{attemptId}"
                    )
                    put("context", contextParam)
                    put("contextCorrupted", isCorrupted)
                }.toString()
            } else {
                null
            }

            // A 422 is a refusal, not an invitation to strip the assignment context
            // and try the same mutation again. Only the user can request another start.
            val response = withSessionRetry {
                api.startAttempt(
                    challenge = challenge,
                    headers = headers(pageUrl, contentType = if (lrsBody != null) "application/json" else null),
                    body = lrsBody,
                )
            }
            response.requireStartedCdzAttempt()
        }

    /** Один ответ уходит на сервер только явным действием «Сохранить». */
    suspend fun sendAnswer(taskId: Long, attemptId: Long, answer: JsonObject) =
        withContext(Dispatchers.IO) {
            refreshSession()
            val payload = buildJsonObject {
                put("challenge_task_id", taskId)
                put("challenge_attempt_id", attemptId)
                put("answer", answer)
            }.toString()
            val response = withSessionRetry {
                api.sendAnswer(
                    headers = headers(pageUrl, contentType = null),
                    requestJson = payload
                )
            }
            if (!response.isSuccessful) {
                val errDetail = response.errorBodyString()
                    ?.take(180)?.takeIf { it.isNotBlank() }
                throw CdzSolveException(
                    "Не удалось сохранить ответ (HTTP ${response.code()})." +
                        (errDetail?.let { " $it" } ?: "")
                )
            }
        }

    suspend fun completeAttempt(challenge: String) = withContext(Dispatchers.IO) {
        refreshSession()
        val body = buildJsonObject {
            put("challenge_id", challenge.toLongOrNull() ?: 0L)
        }.toString()
        val response = withSessionRetry {
            api.completeAttempt(
                challenge = challenge,
                headers = headers(pageUrl),
                body = body
            )
        }
        if (!response.isSuccessful) {
            throw CdzSolveException("Не удалось завершить попытку (HTTP ${response.code()}).")
        }
    }

    suspend fun attemptResult(challenge: String, attemptId: Long): JsonObject =
        withContext(Dispatchers.IO) {
            val response = withSessionRetry(readOnly = true) {
                api.resultRaw(challenge, attemptId, headers(pageUrl))
            }
            if (!response.isSuccessful) {
                throw CdzSolveException("Не удалось получить результат (HTTP ${response.code()}).")
            }
            response.requireCdzObject("Не удалось получить результат")
        }

    /**
     * Метаданные материала CMS (нужны для прямых ссылок на видео).
     *
     * Это read-only GET; ошибка не фатальна — при сбое используем исходный URL.
     */
    suspend fun materialMetadata(materialId: String): JsonObject? =
        withContext(Dispatchers.IO) {
            if (materialId.isBlank()) return@withContext null
            val response = runCatching {
                withSessionRetry(readOnly = true) {
                    api.material(materialId, headers("$BASE/material/$materialId"))
                }
            }.getOrNull() ?: return@withContext null
            if (!response.isSuccessful) {
                return@withContext null
            }
            runCatching {
                meshJson.parseToJsonElement(response.body().orEmpty()) as? JsonObject
            }.getOrNull()
        }

    /** История попыток: assignments/my -> context/{id}/result. */
    suspend fun attemptHistory(challenge: String): JsonObject =
        withContext(Dispatchers.IO) {
            val mine = withSessionRetry(readOnly = true) {
                api.assignmentsMy(challenge, headers(pageUrl))
            }
            if (!mine.isSuccessful) {
                val code = mine.code()
                if (code == 404 || code == 500) {
                    val info = challengeInfo(challenge)
                    val lastId = (info["last_attempt_id"] as? JsonPrimitive)
                        ?.let { it.longOrNull ?: it.contentOrNull?.toLongOrNull() } ?: 0L
                    val count = (info["number_of_attempt"] as? JsonPrimitive)
                        ?.let { it.intOrNull ?: it.contentOrNull?.toIntOrNull() }
                    val fallbackAttempts = mutableListOf<JsonObject>()
                    if (lastId > 0L) {
                        val res = runCatching { attemptResult(challenge, lastId) }.getOrNull()
                        if (res != null) {
                            fallbackAttempts += buildJsonObject {
                                put("attempt_id", lastId)
                                res["complete_attempt"]?.let { put("complete_attempt", it) }
                                res["result"]?.let { put("result", it) }
                                res["percent"]?.let { put("percent", it) }
                            }
                        }
                    }
                    if (fallbackAttempts.isNotEmpty() || (count == 0 && lastId <= 0L)) {
                        return@withContext buildJsonObject {
                            put("attempts", JsonArray(fallbackAttempts))
                        }
                    }
                }
                throw CdzSolveException("Не удалось получить историю (HTTP $code).")
            }
            val mineJson = mine.requireCdzObject("Не удалось загрузить историю")
            val contextId = ((mineJson["assignment"] as? JsonObject)
                ?.get("assignment_context_id") as? JsonPrimitive)
                ?.let { it.longOrNull ?: it.contentOrNull?.toLongOrNull() } ?: 0L
            val attempts = mutableListOf<kotlinx.serialization.json.JsonElement>()
            if (contextId > 0L) {
                val history = withSessionRetry(readOnly = true) {
                    api.assignmentContextResult(contextId, headers(pageUrl))
                }
                val historyJson = history.requireCdzObject("Не удалось загрузить историю")
                (historyJson["user_results"] as? JsonArray)?.forEach { group ->
                    val obj = group as? JsonObject ?: return@forEach
                    val list = obj["attempts"] as? JsonArray ?: return@forEach
                    attempts.addAll(list)
                }
            }
            buildJsonObject {
                mineJson.forEach { (k, v) -> put(k, v) }
                put("attempts", JsonArray(attempts))
            }
        }

    private fun parseRefreshPayload(raw: String): CdzRefreshPayload? {
        val text = raw.trim()
        if (text.isBlank()) return null
        if (looksLikeJwt(text)) return CdzRefreshPayload(accessTokenEom = text)
        return runCatching {
            val element = meshJson.parseToJsonElement(text)
            when {
                element is JsonPrimitive && element.isString -> {
                    val value = element.content.trim()
                    if (looksLikeJwt(value)) CdzRefreshPayload(accessTokenEom = value) else null
                }
                element is JsonObject -> meshJson.decodeFromJsonElement(CdzRefreshPayload.serializer(), element)
                else -> null
            }
        }.getOrNull()
    }

    @OptIn(ExperimentalEncodingApi::class)
    private fun claimsOf(token: String): JsonObject {
        val part = token.substringAfter('.', "").substringBefore('.')
        if (part.isBlank()) return JsonObject(emptyMap())
        val padded = part + "=".repeat((4 - part.length % 4) % 4)
        return runCatching {
            val json = Base64.UrlSafe.decode(padded).decodeToString()
            meshJson.parseToJsonElement(json) as? JsonObject ?: JsonObject(emptyMap())
        }.getOrDefault(JsonObject(emptyMap()))
    }

    private fun profilesOf(claims: JsonObject): List<JsonObject> {
        val profiles = claims["prf"] as? JsonArray ?: return emptyList()
        return profiles.mapNotNull { it as? JsonObject }
    }

    private fun JsonObject.string(key: String): String {
        val value = this[key] ?: return ""
        if (value is JsonNull) return ""
        return (value as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
    }

    private fun looksLikeJwt(value: String): Boolean =
        value.count { it == '.' } == 2 && value.length > 40
}

internal fun shouldRetryCdzRequest(status: Int, readOnly: Boolean): Boolean =
    status == 401 || status == 403 || (readOnly && status == 500)

internal fun ApiResponse<String>.requireCdzObject(message: String): JsonObject {
    if (!isSuccessful) throw CdzSolveException("$message (HTTP ${code()}).")
    return runCatching { meshJson.parseToJsonElement(body().orEmpty()) as? JsonObject }.getOrNull()
        ?: throw CdzSolveException("$message: сервер вернул некорректный ответ.")
}

/** param() already decodes once. Decoding JSON a second time corrupts literal '+' and '%xx'. */
internal fun cdzActorFromDecodedParam(value: String): String? {
    val actor = value.trim()
    return if (actor.startsWith("{")) actor
    else urlDecodeUtf8(actor).trim().takeIf { it.startsWith("{") }
}

internal fun ApiResponse<String>.requireStartedCdzAttempt(): JsonObject {
    if (!isSuccessful) {
        val status = code()
        if (status == 422) {
            // Only inspect the reason to classify the refusal. Do not copy the backend
            // response, URLs or registration data into the UI, including malformed JSON.
            val raw = errorBodyString().orEmpty().trim()
            val reason = if (raw.startsWith("{")) {
                val obj = runCatching { meshJson.parseToJsonElement(raw) as? JsonObject }.getOrNull()
                (obj?.get("message") as? JsonPrimitive)?.contentOrNull.orEmpty()
            } else raw
            val rejectedLink = reason.contains("ссылк", ignoreCase = true) ||
                Regex("""\blink\b""", RegexOption.IGNORE_CASE).containsMatchIn(reason)
            throw CdzSolveException(
                if (rejectedLink) "МЭШ отклонила ссылку на ЦДЗ (HTTP 422). Обновите задание в дневнике и проверьте срок выполнения."
                else "МЭШ не разрешила начать попытку (HTTP 422). Проверьте срок задания и историю попыток.",
                launchLinkRejected = rejectedLink,
            )
        }
        val suffix = if (status in 100..599) " (HTTP $status)" else ""
        throw CdzSolveException("Не удалось подтвердить начало попытки$suffix. Перед повтором проверьте историю попыток.")
    }
    val attempt = requireCdzObject("Не удалось прочитать данные попытки")
    if (((attempt["challenge_attempt_id"] as? JsonPrimitive)?.longOrNull ?: 0L) <= 0L) {
        throw CdzSolveException("Сервер не вернул номер попытки. Проверьте историю перед повторным запуском.")
    }
    return attempt
}

private val cdzLaunchPath = Regex("""^/(?:webtests/)?exam/challenge/([0-9]+)/?$""")

/** The requested homework may include several tests. A result link or another challenge
 * must never replace the launch selected by the student, even if a query mentions it. */
internal fun renewedCdzLaunch(current: String, candidate: String?): String? {
    val fresh = candidate?.trim()?.takeIf { it.isNotBlank() } ?: return null
    fun page(url: String) = ParsedUrl.parse(CdzSolveClient.derivePageUrl(url) ?: url)
    val previous = page(current)
    val next = page(fresh)
    val challenge = cdzLaunchPath.matchEntire(previous.path)?.groupValues?.get(1) ?: return null
    if (cdzLaunchPath.matchEntire(next.path)?.groupValues?.get(1) != challenge) return null
    if (next.scheme != "https" || next.host.lowercase() !in setOf("uchebnik.mos.ru", "uchebnik.mos.ru:443")) return null
    if (next.queryParams.isEmpty() || next.queryParams == previous.queryParams) return null
    return fresh
}
