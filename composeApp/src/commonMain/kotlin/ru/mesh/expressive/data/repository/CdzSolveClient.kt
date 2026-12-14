package ru.mesh.expressive.data.repository

import ru.mesh.expressive.data.remote.IosOriginPolicy
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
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
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import ru.mesh.expressive.data.local.CdzCookieJar
import ru.mesh.expressive.data.local.CdzSessionBootstrap
import ru.mesh.expressive.data.local.CookieJarStore
import ru.mesh.expressive.data.local.SessionManager
import ru.mesh.expressive.data.remote.ApiResponse
import ru.mesh.expressive.data.remote.CdzReadApi
import ru.mesh.expressive.data.remote.CdzRefreshPayload
import ru.mesh.expressive.data.remote.RegionRegistry
import ru.mesh.expressive.data.remote.createPlatformHttpClient
import ru.mesh.expressive.data.remote.meshJson
import ru.mesh.expressive.data.remote.urlDecodeUtf8
import ru.mesh.expressive.data.remote.urlEncodeUtf8
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

class CdzSolveException(message: String) : Exception(message)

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

        private val CHALLENGE = Regex("/exam/challenge/([0-9]+)")

        /** Достаёт UUID/страницу ЦДЗ из launcher-ссылки `activity_url`. */
        fun derivePageUrl(startUrl: String): String? {
            val query = startUrl.substringAfter('?', "")
            val params = LinkedHashMap<String, String>()
            query.split('&').forEach { pair ->
                if (pair.isBlank()) return@forEach
                val key = runCatching { urlDecodeUtf8(pair.substringBefore('=')) }.getOrNull()
                val value = runCatching { urlDecodeUtf8(pair.substringAfter('=', "")) }.getOrNull()
                if (!key.isNullOrBlank() && value != null) params[key] = value
            }
            val activity = params.remove("activity_url")?.takeIf {
                it.startsWith("http://") || it.startsWith("https://")
            } ?: return null
            val rest = params.entries.joinToString("&") { (key, value) ->
                "${urlEncodeUtf8(key)}=${urlEncodeUtf8(value)}"
            }
            return activity + if (rest.isBlank()) "" else "?$rest"
        }

        fun challengeOf(url: String): String? =
            CHALLENGE.find(url)?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() }

        suspend fun create(
            sessionManager: SessionManager,
            startUrl: String,
        ): CdzSolveClient {
            val pageUrl = derivePageUrl(startUrl)
                ?: startUrl.takeIf { challengeOf(it) != null }
                ?: throw CdzSolveException("В ссылке запуска нет задания ЦДЗ.")
            if (challengeOf(pageUrl) == null) {
                throw CdzSolveException("В ссылке запуска нет задания ЦДЗ.")
            }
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

    private val version = sessionManager.sessionVersion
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
            throw CdzSolveException("Нет активной сессии МЭШ. Войдите заново.")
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
            if (!sessionManager.withCurrentSession(version) {
                sessionManager.authCookies = meshJson.encodeToString(jar)
            }) throw kotlinx.coroutines.CancellationException("Сессия изменилась")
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
            if (IosOriginPolicy.enforced) {
                // A failed material-session refresh must not send its cookies back to school.
                jar.clear()
                jar.putAll(CookieJarStore.collect(sessionManager))
            }
            val boot = CdzSessionBootstrap.bootstrap(cookies = jar, client = httpClient)
            if (IosOriginPolicy.enforced && boot == null) {
                jar.clear()
                return null
            }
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

        if (IosOriginPolicy.enforced && eomToken.isNullOrBlank() && jar["aupd_token"].isNullOrBlank()) {
            return null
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
        val query = pageUrl.substringAfter('?', "")
        val raw = query.split('&')
            .firstOrNull { it.substringBefore('=') == name }
            ?.substringAfter('=', "")
            .orEmpty()
        if (raw.isEmpty()) return ""
        return runCatching { urlDecodeUtf8(raw) }.getOrDefault(raw)
    }

    /** Повторяет запрос один раз после переустановки сессии при 401/403/500. */
    private suspend fun <T> withSessionRetry(
        call: suspend () -> ApiResponse<T>
    ): ApiResponse<T> {
        ensureSession()
        var response = call()
        if (response.code() == 401 || response.code() == 403 || response.code() == 500) {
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
            val response = withSessionRetry {
                api.challengeInfo(challenge, headers(pageUrl))
            }
            val text = if (response.isSuccessful) {
                response.body().orEmpty()
            } else {
                response.errorBodyString().orEmpty()
            }
            runCatching { meshJson.parseToJsonElement(text) as? JsonObject }
                .getOrNull() ?: JsonObject(emptyMap())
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
                val actorFromUrl = runCatching {
                    urlDecodeUtf8(rawActor)
                }.getOrNull()?.trim()?.takeIf { it.startsWith("{") }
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

            var response = withSessionRetry {
                if (lrsBody != null) {
                    api.startAttempt(
                        challenge = challenge,
                        headers = headers(pageUrl, contentType = "application/json"),
                        body = lrsBody
                    )
                } else {
                    api.startAttempt(
                        challenge = challenge,
                        headers = headers(pageUrl, contentType = null),
                        body = null
                    )
                }
            }
            if (!response.isSuccessful && lrsBody != null && (response.code() == 422 || response.code() == 500)) {
                response = withSessionRetry {
                    api.startAttempt(
                        challenge = challenge,
                        headers = headers(pageUrl, contentType = null),
                        body = null
                    )
                }
            }
            if (!response.isSuccessful && (response.code() == 422 || response.code() == 500)) {
                response = withSessionRetry {
                    api.startAttempt(
                        challenge = challenge,
                        headers = headers(pageUrl, contentType = "application/json"),
                        body = "{}"
                    )
                }
            }
            if (!response.isSuccessful) {
                val errDetail = response.errorBodyString()
                    ?.take(180)?.takeIf { it.isNotBlank() }
                throw CdzSolveException(
                    "Не удалось начать попытку (HTTP ${response.code()})." +
                        (errDetail?.let { " $it" } ?: "")
                )
            }
            (meshJson.parseToJsonElement(response.body().orEmpty()) as? JsonObject)
                ?: JsonObject(emptyMap())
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
            val response = withSessionRetry {
                api.resultRaw(challenge, attemptId, headers(pageUrl))
            }
            if (!response.isSuccessful) {
                throw CdzSolveException("Не удалось получить результат (HTTP ${response.code()}).")
            }
            (meshJson.parseToJsonElement(response.body().orEmpty()) as? JsonObject)
                ?: JsonObject(emptyMap())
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
                withSessionRetry {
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
            val mine = withSessionRetry {
                api.assignmentsMy(challenge, headers(pageUrl))
            }
            if (!mine.isSuccessful) {
                val code = mine.code()
                if (code == 404 || code == 500) {
                    val info = runCatching { challengeInfo(challenge) }.getOrNull()
                    val lastId = (info?.get("last_attempt_id") as? JsonPrimitive)
                        ?.let { it.longOrNull ?: it.contentOrNull?.toLongOrNull() } ?: 0L
                    val count = (info?.get("number_of_attempt") as? JsonPrimitive)
                        ?.let { it.intOrNull ?: it.contentOrNull?.toIntOrNull() } ?: 0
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
                    if (fallbackAttempts.isNotEmpty() || count == 0) {
                        return@withContext buildJsonObject {
                            put("attempts", JsonArray(fallbackAttempts))
                        }
                    }
                }
                throw CdzSolveException("Не удалось получить историю (HTTP $code).")
            }
            val mineJson = runCatching {
                meshJson.parseToJsonElement(mine.body().orEmpty()) as? JsonObject
            }.getOrNull() ?: JsonObject(emptyMap())
            val contextId = ((mineJson["assignment"] as? JsonObject)
                ?.get("assignment_context_id") as? JsonPrimitive)
                ?.let { it.longOrNull ?: it.contentOrNull?.toLongOrNull() } ?: 0L
            val attempts = mutableListOf<kotlinx.serialization.json.JsonElement>()
            if (contextId > 0L) {
                val history = withSessionRetry {
                    api.assignmentContextResult(contextId, headers(pageUrl))
                }
                if (history.isSuccessful) {
                    val historyJson = runCatching {
                        meshJson.parseToJsonElement(history.body().orEmpty()) as? JsonObject
                    }.getOrNull()
                    (historyJson?.get("user_results") as? JsonArray)?.forEach { group ->
                        val obj = group as? JsonObject ?: return@forEach
                        val list = obj["attempts"] as? JsonArray ?: return@forEach
                        attempts.addAll(list)
                    }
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
