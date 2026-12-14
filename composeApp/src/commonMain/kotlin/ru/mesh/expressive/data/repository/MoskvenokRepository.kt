package ru.mesh.expressive.data.repository

import ru.mesh.expressive.data.remote.IosOriginPolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import ru.mesh.expressive.data.local.CookieJarStore
import ru.mesh.expressive.data.local.SessionManager
import ru.mesh.expressive.data.remote.MeshNetworkClient
import ru.mesh.expressive.data.remote.MoskvenokApi
import ru.mesh.expressive.data.remote.MoskvenokDocumentResponse
import ru.mesh.expressive.data.remote.MoskvenokObjectsResponse
import ru.mesh.expressive.data.remote.MoskvenokSessionRefreshRequest
import ru.mesh.expressive.data.remote.MoskvenokSettings
import ru.mesh.expressive.data.remote.meshJson
import kotlin.concurrent.Volatile
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

data class MoskvenokSnapshot(
    val enabled: Boolean = false,
    val processing: Boolean = false,
    val docName: String = "Москвёнок",
    val fields: List<Pair<String, String>> = emptyList(),
    val barcodePayload: String? = null,
    val validTimeMs: Long = 0L
)

data class MoskvenokUiState(
    val snapshot: MoskvenokSnapshot = MoskvenokSnapshot(),
    val isLoading: Boolean = false,
    val isEnabling: Boolean = false,
    val isRefreshingQr: Boolean = false,
    val error: String? = null
)

class MoskvenokException(
    message: String,
    val requiresRelogin: Boolean = false
) : Exception(message)

@OptIn(ExperimentalUuidApi::class)
class MoskvenokRepository(
    private val sessionManager: SessionManager
) {
    private val api by lazy {
        MoskvenokApi.service(MeshNetworkClient.noRedirectHttpClient)
    }

    /**
     * Сессия, для которой уже выполнен POST /settings/refresh.
     *
     * Официальное приложение делает этот запрос при каждом старте. Повторять
     * его на каждый polling-запрос не нужно, но после смены сессии — обязательно.
     */
    @Volatile
    private var activatedSession: String? = null

    private val deviceId: String by lazy {
        sessionManager.epguDeviceId?.trim()?.takeIf { it.isNotEmpty() }?.uppercase()
            ?: Uuid.random().toString().also { sessionManager.epguDeviceId = it }.uppercase()
    }

    private data class ApiResult<T>(val code: Int, val body: T?)

    suspend fun load(forceRefresh: Boolean = false): MoskvenokSnapshot = withContext(Dispatchers.IO) {
        withSessionRetry { session ->
            val objectsResult = fetchObjectsUntilReady(session, forceRefresh)
            if (objectsResult.isProcessing()) {
                return@withSessionRetry MoskvenokSnapshot(processing = true)
            }

            val objects = objectsResult.body
                ?: throw MoskvenokException("Сервер не вернул список сервисов.")
            if (!MoskvenokApi.isEnabled(objects)) {
                return@withSessionRetry MoskvenokSnapshot(enabled = false)
            }

            val docId = MoskvenokApi.meshDocId(
                response = objects,
                studentUuid = sessionManager.cachedProfile?.contingentGuid
            ) ?: return@withSessionRetry MoskvenokSnapshot(enabled = true)

            val documentResult = fetchDocumentUntilReady(session, docId, forceRefresh)
            val document = documentResult.body
            if (documentResult.isProcessing()) {
                return@withSessionRetry MoskvenokSnapshot(enabled = true, processing = true)
            }
            if (document == null) {
                throw MoskvenokException("Сервер не вернул документ «Москвёнок».")
            }
            snapshotFrom(document)
        }
    }

    suspend fun enable(): MoskvenokSnapshot = withContext(Dispatchers.IO) {
        withSessionRetry { session ->
            val current = fetchSettings(session)
            if (!MoskvenokApi.canMergeSettings(current)) {
                throw MoskvenokException(
                    "Сервер вернул пустые настройки сервисов. " +
                        "Включение отменено, чтобы не отключить остальные сервисы."
                )
            }
            val merged = MoskvenokApi.withDocEnabled(current)
            saveSettings(session, merged)
        }

        for (index in 0 until ENABLE_POLL_ATTEMPTS) {
            if (index > 0) delay(ENABLE_POLL_DELAY_MS)
            val snapshot = load(forceRefresh = index == 0)
            if (snapshot.enabled || snapshot.processing) return@withContext snapshot
        }
        val last = load(forceRefresh = true)
        if (last.enabled) last else MoskvenokSnapshot(enabled = true, processing = true)
    }

    private fun snapshotFrom(document: MoskvenokDocumentResponse): MoskvenokSnapshot =
        MoskvenokSnapshot(
            enabled = true,
            docName = document.docName?.trim().orEmpty().ifBlank { "Москвёнок" },
            fields = MoskvenokApi.currentFields(document),
            barcodePayload = MoskvenokApi.barcodePayload(document),
            validTimeMs = MoskvenokApi.validTimeMs(document)
        )

    /**
     * Повторяет запрос, пока сервер отвечает HTTP 202 / `refresh > 0`.
     *
     * В официальном приложении `refresh` — это пауза в секундах перед следующей
     * попыткой, а не число попыток. Ждём до [MAX_PROCESSING_WAIT_MS], после чего
     * отдаём `processing = true`: UI покажет экран обработки с ручным обновлением.
     */
    private suspend fun fetchObjectsUntilReady(
        session: String,
        forceRefresh: Boolean
    ): ApiResult<MoskvenokObjectsResponse> {
        var result = fetchObjects(session, forceRefresh)
        var waited = 0L
        while (result.isProcessing() && waited < MAX_PROCESSING_WAIT_MS) {
            val pause = pauseFor(result.body?.refresh, waited)
            delay(pause)
            waited += pause
            result = fetchObjects(session, forceRefresh = false)
        }
        return result
    }

    private suspend fun fetchDocumentUntilReady(
        session: String,
        docId: String,
        forceRefresh: Boolean
    ): ApiResult<MoskvenokDocumentResponse> {
        var result = fetchDocument(session, docId, forceRefresh)
        var waited = 0L
        var emptyAttempts = 0
        while (waited < MAX_PROCESSING_WAIT_MS) {
            val processing = result.isProcessing()
            if (!processing && MoskvenokApi.barcodePayload(result.body) != null) break
            if (!processing) {
                emptyAttempts++
                if (emptyAttempts > EMPTY_DOCUMENT_POLL_ATTEMPTS) break
            }
            val pause = pauseFor(result.body?.refresh, waited)
            delay(pause)
            waited += pause
            result = fetchDocument(session, docId, forceRefresh = false)
        }
        return result
    }

    private fun pauseFor(refresh: Int?, waitedMs: Long): Long =
        MoskvenokApi.refreshDelayMs(refresh)
            .coerceAtMost(MAX_PROCESSING_WAIT_MS - waitedMs)
            .coerceAtLeast(1L)

    private suspend fun <T> withSessionRetry(block: suspend (String) -> T): T {
        val version = sessionManager.sessionVersion
        val firstSession = ensureSession()
        return try {
            ensureSessionActivated(firstSession)
            block(firstSession)
        } catch (error: MoskvenokException) {
            if (!error.requiresRelogin) throw error
            if (!sessionManager.withCurrentSession(version) {
                sessionManager.mosIdSession = null
            }) throw kotlinx.coroutines.CancellationException("Сессия изменилась")
            activatedSession = null
            val newSession = ensureSession(forceNew = true)
            ensureSessionActivated(newSession)
            block(newSession)
        }
    }

    /**
     * Повторяет шаг первого входа официального My ID: POST /settings/refresh.
     *
     * Для нового устройства сервер до этого запроса отвечает на /objects
     * HTTP 202 с `refresh`, поэтому «Москвёнок» бесконечно показывает обработку.
     * После refresh документы становятся доступны без установки My ID.
     */
    private suspend fun ensureSessionActivated(session: String) {
        if (activatedSession == session) return
        val response = api.refreshSession(
            MoskvenokApi.headers(session, deviceId),
            MoskvenokSessionRefreshRequest()
        )
        ensureAuthorized(response.code())
        if (response.code() !in 200..399) {
            throw MoskvenokException(
                "Не удалось подготовить сервисы id.mos.ru (HTTP ${response.code()})."
            )
        }
        activatedSession = session
    }

    private suspend fun ensureSession(forceNew: Boolean = false): String {
        val version = sessionManager.sessionVersion
        if (!forceNew) {
            sessionManager.mosIdSession
                ?.takeIf { it.isNotBlank() }
                ?.let { return it }
        }

        // A still-valid id.mos.ru session above needs no new QR login.
        if (IosOriginPolicy.enforced) {
            throw MoskvenokException("Новая сессия «Москвёнка» требует прямого QR-входа. На iOS он временно недоступен.")
        }
        val jar = CookieJarStore.collect(sessionManager)
        if (jar.isEmpty()) {
            throw MoskvenokException(
                "Нет cookie-сессии МЭШ. Войдите через QR или вставьте cookie.",
                requiresRelogin = true
            )
        }

        val result = MoskvenokApi.obtainSession(
            jar = jar,
            device = deviceId,
            client = MeshNetworkClient.noRedirectHttpClient
        ) ?: throw MoskvenokException(
            "Не удалось получить сессию id.mos.ru. Войдите заново.",
            requiresRelogin = true
        )

        if (!sessionManager.withCurrentSession(version) {
            sessionManager.mosIdSession = result.sessionId
            if (result.cookies.isNotEmpty()) {
                sessionManager.authCookies = meshJson.encodeToString(result.cookies)
            }
        }) throw kotlinx.coroutines.CancellationException("Сессия изменилась")
        return result.sessionId
    }

    private suspend fun fetchObjects(session: String, forceRefresh: Boolean): ApiResult<MoskvenokObjectsResponse> {
        val response = api.objects(MoskvenokApi.headers(session, deviceId, forceRefresh))
        ensureAuthorized(response.code())
        if (!response.isSuccessful) {
            throw MoskvenokException("Не удалось загрузить сервисы (HTTP ${response.code()}).")
        }
        return ApiResult(response.code(), response.body())
    }

    private suspend fun fetchDocument(
        session: String,
        docId: String,
        forceRefresh: Boolean
    ): ApiResult<MoskvenokDocumentResponse> {
        val response = api.document(
            url = MoskvenokApi.documentUrl(docId),
            headers = MoskvenokApi.headers(session, deviceId, forceRefresh)
        )
        ensureAuthorized(response.code())
        if (!response.isSuccessful) {
            throw MoskvenokException("Не удалось загрузить документ (HTTP ${response.code()}).")
        }
        return ApiResult(response.code(), response.body())
    }

    private suspend fun fetchSettings(session: String): MoskvenokSettings {
        val response = api.settings(MoskvenokApi.headers(session, deviceId))
        ensureAuthorized(response.code())
        if (!response.isSuccessful) {
            throw MoskvenokException("Не удалось получить настройки сервисов (HTTP ${response.code()}).")
        }
        return response.body()
            ?: throw MoskvenokException("Сервер не вернул настройки сервисов.")
    }

    private suspend fun saveSettings(session: String, settings: MoskvenokSettings) {
        val response = api.saveSettings(MoskvenokApi.headers(session, deviceId), settings)
        ensureAuthorized(response.code())
        if (response.code() !in 200..399) {
            throw MoskvenokException("Не удалось сохранить настройки сервисов (HTTP ${response.code()}).")
        }
    }

    private fun ensureAuthorized(code: Int) {
        if (code == 401 || code == 403) {
            throw MoskvenokException("Сессия id.mos.ru истекла.", requiresRelogin = true)
        }
    }

    private fun ApiResult<*>.isProcessing(): Boolean =
        code == 202 || MoskvenokApi.isProcessing(body as? MoskvenokObjectsResponse) ||
            MoskvenokApi.isProcessing(body as? MoskvenokDocumentResponse)

    private companion object {
        /**
         * Сколько максимум ждём, пока сервер закончит обработку документов.
         * После этого отдаём processing = true и даём пользователю обновить вручную.
         */
        const val MAX_PROCESSING_WAIT_MS = 90_000L
        const val EMPTY_DOCUMENT_POLL_ATTEMPTS = 4
        const val ENABLE_POLL_ATTEMPTS = 5
        const val ENABLE_POLL_DELAY_MS = 3_000L
    }
}
