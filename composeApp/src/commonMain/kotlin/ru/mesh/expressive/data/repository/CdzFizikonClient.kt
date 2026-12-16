package ru.mesh.expressive.data.repository

import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.forms.FormDataContent
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.Parameters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import kotlinx.datetime.Clock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import ru.mesh.expressive.data.local.CdzCookieJar
import ru.mesh.expressive.data.local.CdzSessionBootstrap
import ru.mesh.expressive.data.local.CdzTrustedOrigin
import ru.mesh.expressive.data.local.fizikonLaunchOrigin
import ru.mesh.expressive.data.local.fizikonPlayerOrigin
import ru.mesh.expressive.data.local.fizikonResultsUrl
import ru.mesh.expressive.data.local.legacyCookies
import ru.mesh.expressive.data.local.platformCookies
import ru.mesh.expressive.data.local.CookieJarStore
import ru.mesh.expressive.data.local.SessionManager
import ru.mesh.expressive.data.remote.ParsedUrl
import ru.mesh.expressive.data.remote.createPlatformHttpClient
import ru.mesh.expressive.data.remote.meshJson
import ru.mesh.expressive.data.remote.sha256
import ru.mesh.expressive.data.remote.urlDecodeUtf8
import ru.mesh.expressive.data.remote.urlEncodeUtf8
import ru.mesh.expressive.feature.cdz.CdzTask
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.math.round

/**
 * Нативный клиент для модулей «Облако знаний» (`fizikon_module`, `mes-physicon.mos.ru`).
 *
 * Проходит OAuth `fizicon-cloud`, загружает SCORM-манифест и CourseML-задания,
 * переводит их в [CdzTask] для единого кастомного UI и ИИ-помощника,
 * а ответы отправляет через TinCan API (`mobilev1/resulttc`).
 */
class CdzFizikonClient private constructor(
    private val config: PlayerConfig,
    private val httpClient: HttpClient,
    val title: String,
    val tasks: List<CdzTask>,
    private val metas: Map<Long, ItemMeta>,
) {
    val sessionId: Long get() = config.sessionId

    private val scoredResults = LinkedHashMap<Long, Pair<Boolean, Int>>()

    private data class PlayerConfig(
        val userLogin: String,
        val sessionKey: String,
        val sessionId: Long,
        val courseId: String,
        val courseTitle: String,
        val courseManifest: String,
        val contentPath: String,
        val registration: String,
        val apiUrl: String,
        val contextExtensions: JsonObject?,
    )

    private data class ManifestItem(
        val id: String,
        val subtype: String,
        val title: String,
        val points: Int,
        val dir: String,
    )

    private data class ItemMeta(
        val taskId: Long,
        val moduleId: String,
        val subtype: String,
        val maxPoints: Int,
        val validOptionIds: Set<String> = emptySet(),
        val validStrings: List<String> = emptyList(),
        val validMatchPairs: Map<String, String> = emptyMap(),
        val validOrderIds: List<String> = emptyList(),
        val validGroups: Map<String, Set<String>> = emptyMap(),
    )

    suspend fun sendAnswer(taskId: Long, answer: JsonObject) = withContext(Dispatchers.IO) {
        val meta = metas[taskId] ?: throw CdzSolveException("Задание Облака знаний не найдено.")
        val eval = evaluateAnswer(meta, answer)

        val statement = buildJsonObject {
            put("context", buildJsonObject {
                if (config.registration.isNotBlank()) put("registration", config.registration)
                if (config.contextExtensions != null) put("extensions", config.contextExtensions)
            })
            put("module", meta.moduleId)
            put("progress", 100)
            put("timestamp", isoUtcNow())
            put("actor", buildJsonObject { put("mbox", "mailto:${config.userLogin}") })
            put("verb", buildJsonObject { put("id", "http://adlnet.gov/expapi/verbs/responded") })
            put("object", buildJsonObject { put("id", "http://fizikon.ru/${config.courseId}/${meta.moduleId}/") })
            put("result", buildJsonObject {
                put("score", buildJsonObject {
                    put("raw", eval.rawScore)
                    put("max", meta.maxPoints)
                    val scaled = if (meta.maxPoints > 0) {
                        eval.rawScore.toDouble() / meta.maxPoints.toDouble()
                    } else {
                        1.0
                    }
                    put("scaled", round(scaled * 100.0) / 100.0)
                })
                put("success", eval.success)
                put("completion", true)
                put("response", eval.responseJson.toString())
                put("duration", "PT10S")
                put("category", meta.subtype)
            })
        }
        postResultTc(statement)
        scoredResults[taskId] = eval.success to eval.rawScore
    }

    suspend fun completeAttempt(): JsonObject = withContext(Dispatchers.IO) {
        val totalMax = metas.values.sumOf { it.maxPoints }.coerceAtLeast(1)
        val totalRaw = scoredResults.values.sumOf { it.second }
        val scaled = round((totalRaw.toDouble() / totalMax.toDouble()) * 100.0) / 100.0

        val statement = buildJsonObject {
            put("context", buildJsonObject {
                if (config.registration.isNotBlank()) put("registration", config.registration)
                if (config.contextExtensions != null) put("extensions", config.contextExtensions)
            })
            put("timestamp", isoUtcNow())
            put("actor", buildJsonObject { put("mbox", "mailto:${config.userLogin}") })
            put("verb", buildJsonObject { put("id", "http://adlnet.gov/expapi/verbs/completed") })
            put("object", buildJsonObject { put("id", "http://fizikon.ru/${config.courseId}") })
            put("result", buildJsonObject {
                put("duration", "PT60S")
                put("score", buildJsonObject {
                    put("raw", totalRaw)
                    put("max", totalMax)
                    put("scaled", scaled)
                })
            })
        }
        postResultTc(statement)
        buildJsonObject {
            put("raw", totalRaw)
            put("max", totalMax)
            put("scaled", scaled)
        }
    }

    private suspend fun postResultTc(statement: JsonObject) {
        val apiBase = config.apiUrl.trimEnd('/') + "/"
        val url = "${apiBase}mobilev1/resulttc"
        val envelope = buildJsonObject {
            put("method", "POST")
            put("url", "/statements")
            put("content", buildJsonArray { add(statement) })
        }
        val dataStr = envelope.toString()
        val key = sha256Hex("${config.sessionKey}$url${config.userLogin}$dataStr")
        val resp = httpClient.post(url) {
            header("Origin", "https://mes-physicon.mos.ru")
            header("Referer", "https://mes-physicon.mos.ru/")
            header("User-Agent", UA)
            setBody(
                FormDataContent(
                    Parameters.build {
                        append("uid", config.userLogin)
                        append("data", dataStr)
                        append("key", key)
                    }
                )
            )
        }
        val text = resp.bodyAsText()
        if (resp.status.value !in 200..299) {
            throw CdzSolveException("Не удалось сохранить ответ Облака знаний (HTTP ${resp.status.value}).")
        }
        val parsed = runCatching { meshJson.parseToJsonElement(text) as? JsonObject }.getOrNull()
        if (parsed?.str("result") == "Error") {
            val msg = parsed.str("errorMessage").ifBlank { "Ошибка сервера Облака знаний" }
            throw CdzSolveException(msg)
        }
    }

    private data class EvalResult(val success: Boolean, val rawScore: Int, val responseJson: JsonObject)

    private fun evaluateAnswer(meta: ItemMeta, answer: JsonObject): EvalResult {
        val type = answer.str("@answer_type")
        val isCorrect = when (type) {
            "answer/single" -> {
                val id = answer.str("id")
                id.isNotBlank() && id in meta.validOptionIds
            }
            "answer/multiple" -> {
                val arr = answer["ids"] as? JsonArray ?: JsonArray(emptyList())
                val chosen = arr.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.takeIf { s -> s.isNotBlank() } }.toSet()
                chosen.isNotEmpty() && chosen == meta.validOptionIds
            }
            "answer/string", "answer/string/multiple" -> {
                val arr = answer["string"] as? JsonArray ?: JsonArray(emptyList())
                val text = (arr.firstOrNull() as? JsonPrimitive)?.contentOrNull.orEmpty().trim()
                text.isNotBlank() && meta.validStrings.any { it.equals(text, ignoreCase = true) }
            }
            "answer/number" -> {
                val num = answer.str("number").trim().replace(',', '.')
                num.isNotBlank() && meta.validStrings.any {
                    it.trim().replace(',', '.').equals(num, ignoreCase = true)
                }
            }
            "answer/order" -> {
                val arr = answer["ids_order"] as? JsonArray ?: JsonArray(emptyList())
                val order = arr.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                order.isNotEmpty() && order == meta.validOrderIds
            }
            "answer/match" -> {
                val obj = answer["match"] as? JsonObject ?: JsonObject(emptyMap())
                val pairs = mutableMapOf<String, String>()
                for ((k, v) in obj) {
                    val arr = v as? JsonArray
                    val first = (arr?.firstOrNull() as? JsonPrimitive)?.contentOrNull
                    if (!first.isNullOrBlank()) pairs[k] = first
                }
                pairs.isNotEmpty() && pairs == meta.validMatchPairs
            }
            else -> false
        }
        val raw = if (isCorrect) meta.maxPoints else 0
        val payloadObj = buildJsonObject {
            put("answer", answer.toString())
        }
        val responseJson = buildJsonObject {
            put("state", "answered")
            put("result", if (isCorrect) "correct" else "incorrect")
            put("payload", payloadObj)
        }
        return EvalResult(isCorrect, raw, responseJson)
    }

    companion object {
        private const val UA = "Mozilla/5.0 (X11; Linux x86_64; rv:160.0) Gecko/20100101 Firefox/160.0"

        fun isFizikonUrl(url: String): Boolean {
            if (CdzTrustedOrigin.of(url) == CdzTrustedOrigin.PHYSICON_PLAYER) return true
            if (fizikonLaunchOrigin(url) == null) return false
            val derived = CdzSolveClient.derivePageUrl(url)
            if (derived != null && CdzTrustedOrigin.of(derived) == CdzTrustedOrigin.PHYSICON_PLAYER) return true
            return listOfNotNull(url, derived)
                .filter { fizikonLaunchOrigin(it) != null }
                .any { target ->
                    val lower = target.lowercase()
                    lower.contains("fizikon") || lower.contains("physicon") || lower.contains("oblakoz")
                }
        }

        suspend fun open(
            sessionManager: SessionManager,
            startUrl: String,
        ): CdzFizikonClient = withContext(Dispatchers.IO) {
            val client = createPlatformHttpClient(followRedirects = false).config {
                install(HttpTimeout) {
                    connectTimeoutMillis = 25_000L
                    requestTimeoutMillis = 45_000L
                    socketTimeoutMillis = 45_000L
                }
            }

            val jar = LinkedHashMap<String, String>()
            jar.putAll(CookieJarStore.collect(sessionManager))
            val schoolToken = sessionManager.authToken
                ?.removePrefix("Bearer ")
                ?.trim()
                ?.takeIf { it.isNotBlank() }
                ?: jar["aet"]
                ?: jar["auth_token"]
                ?: throw CdzSolveException("Нет токена МЭШ. Войдите заново.")

            val physUrl = resolvePhysiconUrl(client, jar, schoolToken, startUrl)
            val html = loadPhysiconPlayerHtml(client, schoolToken, physUrl, jar)
            val cfg = parsePlayerConfig(html)

            val manifestXml = fetchText(client, cfg.courseManifest)
                ?: throw CdzSolveException("Не удалось загрузить манифест Облака знаний.")
            val manifestItems = parseManifest(manifestXml)
            if (manifestItems.isEmpty()) {
                throw CdzSolveException("В модуле Облака знаний не найдено заданий.")
            }

            val tasks = mutableListOf<CdzTask>()
            val metas = LinkedHashMap<Long, ItemMeta>()
            val baseContent = cfg.contentPath.trimEnd('/') + "/" + cfg.courseId + "/content/"

            manifestItems.forEachIndexed { index, item ->
                val jsUrl = "$baseContent${item.dir}/${item.dir}.js"
                val rawJs = fetchText(client, jsUrl) ?: return@forEachIndexed
                val decodedXml = decodeImumkJs(rawJs) ?: return@forEachIndexed
                val taskId = item.dir.toLongOrNull() ?: (index + 1L)
                val converted = convertXmlToCdzTask(
                    xml = decodedXml,
                    taskId = taskId,
                    order = index,
                    manifestItem = item,
                    itemBaseUrl = "$baseContent${item.dir}/",
                )
                if (converted != null) {
                    tasks += converted.first
                    metas[taskId] = converted.second
                }
            }

            if (tasks.size != manifestItems.size || metas.size != tasks.size) {
                client.close()
                throw CdzSolveException("Не удалось загрузить все задания Облака знаний. Откройте в браузере.")
            }

            CdzFizikonClient(
                config = cfg,
                httpClient = client,
                title = cfg.courseTitle.ifBlank { "Облако знаний" },
                tasks = tasks,
                metas = metas,
            )
        }

        private suspend fun resolvePhysiconUrl(
            client: HttpClient,
            jar: MutableMap<String, String>,
            schoolToken: String,
            startUrl: String,
        ): String {
            val startOrigin = CdzTrustedOrigin.of(startUrl)
            if (startOrigin == CdzTrustedOrigin.PHYSICON_PLAYER) return sanitizeActivityId(startUrl)
            if (fizikonLaunchOrigin(startUrl) == null) throw unsupportedFizikonLink()
            val derived = CdzSolveClient.derivePageUrl(startUrl)
            if (derived != null && CdzTrustedOrigin.of(derived) == CdzTrustedOrigin.PHYSICON_PLAYER) {
                return sanitizeActivityId(derived)
            }

            var eomToken = jar["aupd_token"]?.takeIf { it.isNotBlank() && it != schoolToken }
            suspend fun textbookToken(): String {
                val cached = eomToken
                if (cached != null && CdzCookieJar.hasSessionCookies(jar)) return cached
                val boot = CdzSessionBootstrap.bootstrap(jar.filterValues { it != schoolToken }.toMutableMap().also {
                    // The initial authorize request can use the school credential only at the school origin.
                    it["aet"] = schoolToken
                }, client) ?: throw unsupportedFizikonLink()
                val token = boot.token?.takeIf { it.isNotBlank() && it != schoolToken }
                    ?: throw CdzSolveException("Не удалось открыть сессию «Учебника». Откройте задание в браузере.")
                jar.putAll(boot.cookies)
                jar["aupd_token"] = token
                eomToken = token
                return token
            }

            suspend fun request(url: String, origin: CdzTrustedOrigin, bearer: Boolean): io.ktor.client.statement.HttpResponse {
                if (fizikonLaunchOrigin(url) != origin) throw unsupportedFizikonLink()
                val token = if (origin == CdzTrustedOrigin.SCHOOL) schoolToken else textbookToken()
                val scopedCookies = (origin.legacyCookies(jar) + origin.platformCookies()).toMutableMap()
                if (origin == CdzTrustedOrigin.TEXTBOOK) {
                    scopedCookies.remove("aet")
                    scopedCookies.remove("auth_token")
                    scopedCookies["aupd_token"] = token
                }
                return client.get(url) {
                    if (bearer) header("Authorization", "Bearer $token") else header("Auth-Token", token)
                    if (origin == CdzTrustedOrigin.TEXTBOOK) {
                        extractEomProfileId(token).takeIf { it.isNotBlank() }?.let { header("Profile-Id", it) }
                    }
                    setScopedCookieHeader(scopedCookies)
                    header("User-Agent", UA)
                }
            }

            val launchPageUrl = if (ParsedUrl.parse(startUrl).path.let { path ->
                path.contains("/launcher/api/v1/launch") || path.contains("/launcher/api/v2/launch") ||
                    path.contains("/launcher/v1/launch")
            }) {
                startUrl
            } else {
                val cmsUrl = derived ?: startUrl
                val cmsOrigin = fizikonLaunchOrigin(cmsUrl) ?: throw unsupportedFizikonLink()
                val resp = request(cmsUrl, cmsOrigin, bearer = false)
                resp.headers["Location"]?.let { resolveUri(cmsUrl, it) }
                    ?: throw CdzSolveException("Не удалось получить ссылку запуска Облака знаний (HTTP ${resp.status.value}).")
            }

            if (CdzTrustedOrigin.of(launchPageUrl) == CdzTrustedOrigin.PHYSICON_PLAYER) {
                return sanitizeActivityId(launchPageUrl)
            }
            val launchOrigin = fizikonLaunchOrigin(launchPageUrl) ?: throw unsupportedFizikonLink()
            val path = ParsedUrl.parse(launchPageUrl).path
            val urlEndpoint = when {
                path.endsWith("/v2/launch") -> launchPageUrl.replaceFirst("$path", path.removeSuffix("/launch") + "/url")
                path.endsWith("/v1/launch") -> launchPageUrl.replaceFirst("$path", path.removeSuffix("/launch") + "/url")
                else -> launchPageUrl
            }
            // Recompute/validate each outgoing destination before creating authenticated headers.
            val resp = request(urlEndpoint, launchOrigin, bearer = true)
            val target = resp.bodyAsText().trim()
            if (resp.status.value !in 200..299) {
                throw CdzSolveException("Не удалось получить URL курса Облака знаний (HTTP ${resp.status.value}).")
            }
            if (CdzTrustedOrigin.of(target) != CdzTrustedOrigin.PHYSICON_PLAYER) throw unsupportedFizikonLink()
            return sanitizeActivityId(target)
        }

        private fun HttpRequestBuilder.setScopedCookieHeader(cookies: Map<String, String>) {
            if (cookies.isNotEmpty()) header("Cookie", CdzCookieJar.header(cookies))
        }

        private fun unsupportedFizikonLink() = CdzSolveException(
            "Нативный режим не поддерживает этот адрес Облака знаний. Откройте задание в браузере."
        )

        private suspend fun loadPhysiconPlayerHtml(
            client: HttpClient,
            schoolToken: String,
            physUrl: String,
            legacyJar: Map<String, String>,
        ): String {
            var current = physUrl
            val cookiesByOrigin = mutableMapOf<CdzTrustedOrigin, MutableMap<String, String>>()
            for (hop in 0 until 12) {
                val origin = fizikonPlayerOrigin(current) ?: throw unsupportedFizikonLink()
                val currentPath = ParsedUrl.parse(current).path
                val normalized = if (origin == CdzTrustedOrigin.SCHOOL && currentPath == "/v1/oauth/authorize") {
                    current.replaceFirst(currentPath, "/v1/oauth/sudir/authorize")
                } else current
                if (fizikonPlayerOrigin(normalized) != origin) throw unsupportedFizikonLink()
                val cookies = cookiesByOrigin[origin] ?: (origin.legacyCookies(legacyJar) + origin.platformCookies())
                    .toMutableMap().apply {
                        if (origin == CdzTrustedOrigin.SCHOOL) {
                            if ("aet" !in this) put("aet", schoolToken)
                            if ("auth_token" !in this) put("auth_token", schoolToken)
                        }
                    }.also { cookiesByOrigin[origin] = it }
                val resp = client.get(normalized) {
                    header("User-Agent", UA)
                    header("Accept", "text/html,application/xhtml+xml,*/*")
                    if (origin == CdzTrustedOrigin.SCHOOL) {
                        header("Authorization", "Bearer $schoolToken")
                    }
                    setScopedCookieHeader(cookies)
                }
                CdzCookieJar.store(resp.headers.getAll("Set-Cookie").orEmpty(), cookies)
                val code = resp.status.value
                val location = resp.headers["Location"]
                if (code in 300..399 && !location.isNullOrBlank()) {
                    current = resolveUri(normalized, location)
                    continue
                }
                if (code !in 200..299) {
                    throw CdzSolveException("Ошибка загрузки Облака знаний (HTTP $code).")
                }
                val body = resp.bodyAsText()
                val meta = CdzSessionBootstrap.metaRefreshUrl(body)
                if (!meta.isNullOrBlank()) {
                    current = resolveUri(normalized, meta)
                    continue
                }
                // Sign-in pages cannot supply a player configuration.
                if (origin != CdzTrustedOrigin.PHYSICON_PLAYER) throw unsupportedFizikonLink()
                return body
            }
            throw CdzSolveException("Слишком много редиректов при входе в Облако знаний.")
        }

        private fun parsePlayerConfig(html: String): PlayerConfig {
            val match = Regex("""var\s+data\s*=\s*(\{[\s\S]*?\});""").find(html)
                ?: throw CdzSolveException("Не найдена конфигурация плеера Облака знаний. Откройте в браузере.")
            val obj = (meshJson.parseToJsonElement(match.groupValues[1]) as? JsonObject)
                ?: throw CdzSolveException("Некорректная конфигурация плеера Облака знаний.")
            val error = obj.str("error").takeIf { it.isNotBlank() && it != "null" }
            if (error != null) throw CdzSolveException(error)
            val apiUrl = fizikonResultsUrl(obj.str("API_URL").ifBlank { "https://appmes.oblakoz.ru/api/" })
                ?: throw unsupportedFizikonLink()
            return PlayerConfig(
                userLogin = obj.str("userLogin"),
                sessionKey = obj.str("sessionKey"),
                sessionId = (obj["sessionId"] as? JsonPrimitive)?.longOrNull ?: 0L,
                courseId = obj.str("courseID"),
                courseTitle = obj.str("courseTitle"),
                courseManifest = obj.str("courseManifest"),
                contentPath = obj.str("contentPath"),
                registration = obj.str("registration"),
                apiUrl = apiUrl,
                contextExtensions = obj["contextExtensions"] as? JsonObject,
            )
        }

        private fun parseManifest(manifestJs: String): List<ManifestItem> {
            val xmlStart = manifestJs.indexOf("<?xml")
            val xmlEnd = manifestJs.lastIndexOf("</manifest>")
            if (xmlStart < 0 || xmlEnd < 0) return emptyList()
            val xml = manifestJs.substring(xmlStart, xmlEnd + "</manifest>".length)
            val root = SimpleXmlParser.parse(xml) ?: return emptyList()

            val resMap = LinkedHashMap<String, String>()
            root.findByTag("resource").forEach { el ->
                val id = el.attr("identifier")
                val href = el.attr("href")
                if (id.isNotBlank() && href.isNotBlank()) {
                    resMap[id] = href.substringBefore('/')
                }
            }

            val items = mutableListOf<ManifestItem>()
            root.findByTag("item").forEach { el ->
                val id = el.attr("identifier")
                val ref = el.attr("identifierref").ifBlank { id }
                val subtype = el.attr("subtype")
                val dir = resMap[ref] ?: return@forEach
                val points = el.attr("point").toIntOrNull()?.coerceAtLeast(1) ?: 1
                val title = el.children.firstOrNull { it.name == "title" }?.textContent()?.trim().orEmpty()
                items += ManifestItem(id, subtype, title, points, dir)
            }
            return items
        }

        internal fun decodeImumkJs(rawJs: String): String? {
            val start = rawJs.indexOf("='")
            val end = rawJs.lastIndexOf("';")
            if (start < 0 || end <= start + 2) return null
            val encoded = rawJs.substring(start + 2, end)
            if (encoded.startsWith("<?xml") || encoded.trimStart().startsWith("<")) return encoded
            val sb = StringBuilder(encoded.length)
            for (ch in encoded) {
                val code = ch.code
                val decoded = when {
                    code in 42..127 -> (code - 1).toChar()
                    code in 1039..1102 -> (code + 1).toChar()
                    else -> ch
                }
                sb.append(decoded)
            }
            return sb.toString().replace("&#x5B;", "[")
        }

        private fun convertXmlToCdzTask(
            xml: String,
            taskId: Long,
            order: Int,
            manifestItem: ManifestItem,
            itemBaseUrl: String,
        ): Pair<CdzTask, ItemMeta>? {
            val root = SimpleXmlParser.parse(xml) ?: return null
            val subtype = root.attr("subtype").ifBlank { manifestItem.subtype }

            val qList = mutableListOf<JsonObject>()
            val condNode = root.findByTag("conditions").firstOrNull()
            if (condNode != null) {
                condNode.findByTag("object").forEach { imgEl ->
                    val file = imgEl.attr("file").trim()
                    if (file.isNotBlank() && (file.endsWith(".jpg", true) || file.endsWith(".png", true) || file.endsWith(".jpeg", true) || file.endsWith(".webp", true))) {
                        qList += buildJsonObject {
                            put("type", "content/image")
                            put("url", itemBaseUrl + file)
                        }
                    }
                }
                val condText = extractReadableText(condNode)
                if (condText.isNotBlank()) {
                    qList += buildJsonObject {
                        put("type", "content/text")
                        put("text", condText)
                    }
                }
            }

            when (subtype) {
                "singlechoice", "multichoice" -> {
                    val choiceEl = root.findByTag("choice").firstOrNull() ?: return null
                    val multiple = choiceEl.attr("multiple").equals("yes", ignoreCase = true) || subtype == "multichoice"
                    val cdzType = if (multiple) "answer/multiple" else "answer/single"
                    val options = mutableListOf<JsonObject>()
                    val validIds = linkedSetOf<String>()
                    choiceEl.findByTag("variant").forEachIndexed { i, vEl ->
                        val optId = "opt_${taskId}_$i"
                        if (vEl.attr("valid").equals("true", ignoreCase = true)) {
                            validIds += optId
                        }
                        val vTextEl = vEl.findByTag("varianttext").firstOrNull()
                        val text = if (vTextEl != null) extractReadableText(vTextEl) else extractReadableText(vEl)
                        options += buildJsonObject {
                            put("id", optId)
                            put("text", text)
                            put("type", "option_type/default")
                        }
                    }
                    if (validIds.isEmpty()) return null
                    val answerObj = buildJsonObject {
                        put("@answer_type", cdzType)
                        put("options", JsonArray(options))
                    }
                    val task = CdzTask(taskId, 0, order, cdzType, JsonArray(qList), answerObj, null)
                    val meta = ItemMeta(taskId, manifestItem.dir, subtype, manifestItem.points, validOptionIds = validIds)
                    return task to meta
                }
                "stringanswer", "valueanswer" -> {
                    val tag = if (subtype == "valueanswer") "valueanswer" else "stringanswer"
                    val ansEl = root.findByTag(tag).firstOrNull() ?: return null
                    val pre = ansEl.findByTag("preunit").firstOrNull()?.let { extractReadableText(it) }.orEmpty()
                    val post = ansEl.findByTag("postunit").firstOrNull()?.let { extractReadableText(it) }.orEmpty()
                    if (pre.isNotBlank() || post.isNotBlank()) {
                        val promptLine = buildString {
                            if (pre.isNotBlank()) append(pre.trimEnd()).append(' ')
                            append("[_____]")
                            if (post.isNotBlank()) append(' ').append(post.trimStart())
                        }
                        qList += buildJsonObject {
                            put("type", "content/text")
                            put("text", promptLine)
                        }
                    }
                    val validStrings = mutableListOf<String>()
                    ansEl.findByTag("answer").forEach { aEl ->
                        if (!aEl.attr("valid").equals("false", ignoreCase = true)) {
                            aEl.findByTag("string").forEach { node ->
                                val valStr = node.textContent().trim()
                                if (valStr.isNotBlank()) validStrings += valStr
                            }
                            aEl.findByTag("value").forEach { node ->
                                val valStr = node.textContent().trim()
                                if (valStr.isNotBlank()) validStrings += valStr
                            }
                        }
                    }
                    if (validStrings.isEmpty()) return null
                    val cdzType = if (subtype == "valueanswer") "answer/number" else "answer/string"
                    val answerObj = buildJsonObject { put("@answer_type", cdzType) }
                    val task = CdzTask(taskId, 0, order, cdzType, JsonArray(qList), answerObj, null)
                    val meta = ItemMeta(taskId, manifestItem.dir, subtype, manifestItem.points, validStrings = validStrings)
                    return task to meta
                }
                // Не подменяем неизвестное задание текстовым полем без допустимых ответов.
                else -> return null
            }
        }

        private fun extractReadableText(element: SimpleXmlNode): String {
            val sb = StringBuilder()
            fun walk(node: SimpleXmlNode) {
                if (node.isText) {
                    sb.append(node.text.orEmpty().replace('\u00A0', ' '))
                    return
                }
                val name = node.name.lowercase()
                if (name == "object" || name == "caption" || name == "comment") return
                val isBlock = name == "p" || name == "br" || name == "li"
                if (isBlock && sb.isNotEmpty() && !sb.endsWith("\n")) {
                    sb.append('\n')
                }
                node.children.forEach { walk(it) }
                if (isBlock && sb.isNotEmpty() && !sb.endsWith("\n")) {
                    sb.append('\n')
                }
            }
            walk(element)
            return sb.toString()
                .replace(Regex("[ \t]+"), " ")
                .replace(Regex(" ?\n ?"), "\n")
                .replace(Regex("\n{3,}"), "\n\n")
                .trim()
        }

        private fun sanitizeActivityId(url: String): String {
            return runCatching {
                val parsed = ParsedUrl.parse(url)
                if (parsed.queryParams.isEmpty()) return url
                val params = LinkedHashMap(parsed.queryParams)
                val act = params["activityId"]
                if (act != null && act.contains('?')) {
                    params["activityId"] = act.substringBefore('?')
                }
                val rebuilt = params.entries.joinToString("&") { (k, v) ->
                    "${urlEncodeUtf8(k)}=${urlEncodeUtf8(v)}"
                }
                val scheme = parsed.scheme.ifBlank { "https" }
                "$scheme://${parsed.host}${parsed.path}?$rebuilt"
            }.getOrDefault(url)
        }

        @OptIn(ExperimentalEncodingApi::class)
        private fun extractEomProfileId(token: String): String = runCatching {
            val parts = token.split('.')
            if (parts.size < 2) return ""
            val part = parts[1]
            val padded = part + "=".repeat((4 - part.length % 4) % 4)
            val payload = Base64.UrlSafe.decode(padded).decodeToString()
            val claims = (meshJson.parseToJsonElement(payload) as? JsonObject) ?: return ""
            val prf = claims["prf"]
            if (prf is JsonArray && prf.isNotEmpty()) {
                for (el in prf) {
                    val p = el as? JsonObject ?: continue
                    if (p.str("type") == "student") return p.str("id")
                }
                return (prf.firstOrNull() as? JsonObject)?.str("id").orEmpty()
            }
            (prf as? JsonObject)?.str("id").orEmpty()
        }.getOrDefault("")

        private suspend fun fetchText(client: HttpClient, url: String): String? {
            if (url.isBlank()) return null
            return try {
                val resp = client.get(url) { header("User-Agent", UA) }
                if (resp.status.value in 200..299) resp.bodyAsText() else null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
        }

        private fun resolveUri(base: String, ref: String): String {
            if (ref.startsWith("http://", ignoreCase = true) ||
                ref.startsWith("https://", ignoreCase = true)
            ) {
                return ref
            }
            if (ref.startsWith("//")) return "https:$ref"
            val parsed = ParsedUrl.parse(base)
            val origin = "${parsed.scheme.ifBlank { "https" }}://${parsed.host}"
            return if (ref.startsWith("/")) {
                "$origin$ref"
            } else {
                val baseDir = parsed.path.substringBeforeLast('/', "")
                "$origin$baseDir/$ref"
            }
        }

        private fun sha256Hex(input: String): String {
            val bytes = sha256(input.encodeToByteArray())
            return bytes.joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
        }

        private fun isoUtcNow(): String = Clock.System.now().toString()

        private fun JsonObject.str(key: String): String {
            val value = this[key] ?: return ""
            if (value is JsonNull) return ""
            return (value as? JsonPrimitive)?.contentOrNull.orEmpty()
        }
    }
}

private class SimpleXmlNode(
    val name: String = "",
    val attrs: Map<String, String> = emptyMap(),
    val children: MutableList<SimpleXmlNode> = mutableListOf(),
    val text: String? = null,
) {
    val isText: Boolean get() = text != null

    fun attr(key: String): String = attrs[key].orEmpty()

    fun textContent(): String {
        if (isText) return text.orEmpty()
        val sb = StringBuilder()
        children.forEach { sb.append(it.textContent()) }
        return sb.toString()
    }

    fun findByTag(tagName: String): List<SimpleXmlNode> {
        val out = mutableListOf<SimpleXmlNode>()
        fun walk(node: SimpleXmlNode) {
            if (!node.isText && node.name == tagName) {
                out += node
            }
            node.children.forEach { walk(it) }
        }
        walk(this)
        return out
    }
}

private object SimpleXmlParser {
    fun parse(xml: String): SimpleXmlNode? {
        val stack = ArrayDeque<SimpleXmlNode>()
        var root: SimpleXmlNode? = null
        var i = 0
        val len = xml.length
        while (i < len) {
            val lt = xml.indexOf('<', i)
            if (lt < 0) {
                val tail = decodeEntities(xml.substring(i))
                if (tail.isNotEmpty()) stack.lastOrNull()?.children?.add(SimpleXmlNode(text = tail))
                break
            }
            if (lt > i) {
                val txt = decodeEntities(xml.substring(i, lt))
                if (txt.isNotEmpty()) stack.lastOrNull()?.children?.add(SimpleXmlNode(text = txt))
            }
            if (xml.startsWith("<!--", lt)) {
                val end = xml.indexOf("-->", lt + 4)
                i = if (end < 0) len else end + 3
                continue
            }
            if (xml.startsWith("<![CDATA[", lt)) {
                val end = xml.indexOf("]]>", lt + 9)
                val cdata = if (end < 0) xml.substring(lt + 9) else xml.substring(lt + 9, end)
                if (cdata.isNotEmpty()) stack.lastOrNull()?.children?.add(SimpleXmlNode(text = cdata))
                i = if (end < 0) len else end + 3
                continue
            }
            if (xml.startsWith("<?", lt) || xml.startsWith("<!", lt)) {
                val end = xml.indexOf('>', lt)
                i = if (end < 0) len else end + 1
                continue
            }
            val gt = findTagEnd(xml, lt + 1)
            if (gt < 0) break
            val inside = xml.substring(lt + 1, gt).trim()
            i = gt + 1
            if (inside.isEmpty()) continue
            if (inside.startsWith("/")) {
                val closeName = inside.substring(1).trim().substringAfter(':')
                while (stack.isNotEmpty()) {
                    val top = stack.removeLast()
                    if (top.name == closeName || top.name.substringAfter(':') == closeName) break
                }
                continue
            }
            val selfClosing = inside.endsWith("/")
            val body = if (selfClosing) inside.dropLast(1).trim() else inside
            val tagName = body.takeWhile { !it.isWhitespace() }.substringAfter(':')
            val attrs = parseAttrs(body.dropWhile { !it.isWhitespace() })
            val node = SimpleXmlNode(name = tagName, attrs = attrs)
            if (stack.isNotEmpty()) {
                stack.last().children.add(node)
            } else if (root == null) {
                root = node
            }
            if (!selfClosing) {
                stack.addLast(node)
            }
        }
        return root
    }

    private fun findTagEnd(xml: String, start: Int): Int {
        var quote: Char? = null
        for (idx in start until xml.length) {
            val ch = xml[idx]
            if (quote != null) {
                if (ch == quote) quote = null
            } else if (ch == '"' || ch == '\'') {
                quote = ch
            } else if (ch == '>') {
                return idx
            }
        }
        return -1
    }

    private fun parseAttrs(raw: String): Map<String, String> {
        if (raw.isBlank()) return emptyMap()
        val attrs = LinkedHashMap<String, String>()
        var idx = 0
        val len = raw.length
        while (idx < len) {
            while (idx < len && raw[idx].isWhitespace()) idx++
            if (idx >= len) break
            val nameStart = idx
            while (idx < len && raw[idx] != '=' && !raw[idx].isWhitespace()) idx++
            val name = raw.substring(nameStart, idx).trim()
            while (idx < len && raw[idx].isWhitespace()) idx++
            if (idx >= len || raw[idx] != '=') continue
            idx++
            while (idx < len && raw[idx].isWhitespace()) idx++
            if (idx >= len) break
            val value = if (raw[idx] == '"' || raw[idx] == '\'') {
                val q = raw[idx++]
                val vStart = idx
                val vEnd = raw.indexOf(q, idx).let { if (it < 0) len else it }
                idx = if (vEnd < len) vEnd + 1 else len
                raw.substring(vStart, vEnd)
            } else {
                val vStart = idx
                while (idx < len && !raw[idx].isWhitespace()) idx++
                raw.substring(vStart, idx)
            }
            if (name.isNotEmpty()) attrs[name] = decodeEntities(value)
        }
        return attrs
    }

    private fun decodeEntities(text: String): String {
        if (!text.contains('&')) return text
        return text
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace("&#39;", "'")
            .replace("&#x27;", "'")
            .replace("&nbsp;", "\u00A0")
    }
}
