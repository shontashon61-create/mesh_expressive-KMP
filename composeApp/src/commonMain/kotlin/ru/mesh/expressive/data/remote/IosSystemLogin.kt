package ru.mesh.expressive.data.remote

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull
import ru.mesh.expressive.data.local.SessionManager

/** iOS registers this callback when the Swift presenter is installed, before composing App. */
internal var iosSystemWindow: (suspend (String) -> Result<String>)? = null

internal enum class SystemLoginStage(val title: String, val detail: String) {
    PREPARING("Готовим вход", "Проверяем доступность службы входа."),
    WAITING("Вход в системном окне", "Подтвердите вход в окне iOS. Возврат в дневник произойдёт автоматически."),
    CHECKING("Завершаем вход", "Ждём подтверждения от службы входа."),
    CANCELLED("Вход отменён", "Можно повторить вход или вернуться к выбору региона."),
    TIMED_OUT("Время ожидания истекло", "Окно входа закрыто. Начните новую попытку."),
    WINDOW_UNAVAILABLE("Не удалось открыть окно", "Вернитесь в приложение и повторите вход."),
    UNAVAILABLE("Служба входа недоступна", "Проверьте подключение к интернету и выбранный регион. Затем повторите вход."),
    INVALID_RESPONSE("Ответ не подошёл", "Не удалось подтвердить текущую попытку входа. Откройте новое окно."),
    REJECTED("Вход не подтверждён", "Проверьте учётную запись и выбранный регион. Если ошибка повторяется, попробуйте позже."),
    STORAGE("Вход не сохранён", "Проверьте, что iPhone разблокирован, и повторите вход."),
    FINISHED("Вход подтверждён", "Открываем дневник.");

    val busy get() = this == PREPARING || this == WAITING || this == CHECKING || this == FINISHED
}

internal class SystemWindowCancelled : Exception()

private fun RegionConfig.callbackAddress(): String = when {
    usesMosRuOAuth -> if (isCollege) OAuthManager.REDIRECT_URI_PO else OAuthManager.REDIRECT_URI
    isGosuslugiProvider -> GosuslugiAuthManager.REDIRECT_URI
    else -> "$deeplinkScheme://authRegionRedirect"
}

// ParsedUrl intentionally collapses repeated parameters. Never use an ambiguous login response.
private fun uniqueQuery(url: String): Map<String, String>? {
    if ('#' in url || url.any { it.isWhitespace() || it.isISOControl() }) return null
    val query = url.substringAfter('?', "")
    val names = query.split('&').map { urlDecodeUtf8(it.substringBefore('=')) }
    if (names.any { it.isEmpty() } || names.distinct().size != names.size) return null
    return ParsedUrl.parse(url).queryParams
}

private fun RegionConfig.matchesRequest(url: String, state: String, hasVerifier: Boolean): Boolean {
    val target = IosOriginPolicy.loginHost(this) ?: return false
    if (IosOriginPolicy.host(url) != target) return false
    val query = uniqueQuery(url) ?: return false
    if (query["state"] != state || state.isBlank()) return false
    val standard = usesMosRuOAuth || isGosuslugiProvider
    val redirect = if (standard) "redirect_uri" else "redirect_url"
    if (query[redirect] != callbackAddress() || ("redirect_uri" in query && "redirect_url" in query)) return false
    val endpoint = url.substringBefore('?')
    if (!standard) {
        // Regional gateways use their existing redirect_url contract, not invented PKCE fields.
        val base = authBaseUrl.trimEnd('/')
        return endpoint == "$base/v3/auth/esia/login" || endpoint == "$base/v3/auth/kauth/login"
    }
    return endpoint == (if (usesMosRuOAuth) OAuthManager.AUTH_ENDPOINT else GosuslugiAuthManager.AUTHORIZE_ENDPOINT) &&
        hasVerifier && !query["code_challenge"].isNullOrBlank() && query["code_challenge_method"] == "S256"
}

private fun RegionConfig.checkCallback(url: String, state: String): SystemLoginStage? {
    val invalid = SystemLoginStage.INVALID_RESPONSE
    if (!url.substringBefore('?').equals(callbackAddress(), ignoreCase = true)) return invalid
    val query = uniqueQuery(url) ?: return invalid
    if (query["state"] != state) return invalid
    if ("error" in query) return SystemLoginStage.REJECTED
    val code = !query["code"].isNullOrBlank()
    val delegated = !query["fat_code"].isNullOrBlank()
    if (delegated && !isGosuslugiProvider) return invalid
    return if (code xor delegated) null else invalid
}

/**
 * One structured attempt, tied to its region, generation and ASWebAuthenticationSession.
 * Neither URLs nor provider bodies are stored in UI state. There is no ambient deep-link fallback.
 */
internal suspend fun runIosSystemLogin(
    region: RegionConfig,
    session: SessionManager,
    generation: Long,
    prepare: suspend () -> Result<String>,
    exchange: suspend (String) -> Result<String>,
    show: (SystemLoginStage) -> Unit,
    present: (suspend (String) -> Result<String>)? = iosSystemWindow,
    windowTimeoutMs: Long = 5 * 60_000L
): SystemLoginStage {
    val version = session.sessionVersion
    fun current() = session.oauthAttemptGeneration == generation && session.sessionVersion == version
    fun obsolete() = if (session.storageError.value) SystemLoginStage.STORAGE else SystemLoginStage.CANCELLED
    var failure = SystemLoginStage.UNAVAILABLE
    try {
        if (!current()) return obsolete()
        if (present == null) return SystemLoginStage.WINDOW_UNAVAILABLE
        if (!IosOriginPolicy.isPreset(region)) return SystemLoginStage.UNAVAILABLE
        show(SystemLoginStage.PREPARING)
        val login = prepare().getOrThrow()
        currentCoroutineContext().ensureActive()
        if (!current()) return obsolete()
        val state = session.oauthState ?: return SystemLoginStage.STORAGE
        if (!region.matchesRequest(login, state, !session.oauthCodeVerifier.isNullOrBlank())) {
            return if (session.storageError.value) SystemLoginStage.STORAGE else SystemLoginStage.INVALID_RESPONSE
        }
        failure = SystemLoginStage.WINDOW_UNAVAILABLE
        show(SystemLoginStage.WAITING)
        val response = withTimeoutOrNull(windowTimeoutMs) { present(login) }
            ?: return SystemLoginStage.TIMED_OUT
        currentCoroutineContext().ensureActive()
        if (!current() || session.oauthState != state) return obsolete()
        val callback = response.getOrThrow()
        region.checkCallback(callback, state)?.let { return it }
        failure = SystemLoginStage.REJECTED
        show(SystemLoginStage.CHECKING)
        // The provider manager checks state again, consumes it once and commits under its own lock.
        val value = exchange(callback).getOrThrow()
        currentCoroutineContext().ensureActive()
        if (!current()) return obsolete()
        if (value.isBlank()) return SystemLoginStage.REJECTED
        if (session.authToken != value) return SystemLoginStage.STORAGE
        return SystemLoginStage.FINISHED
    } catch (_: SystemWindowCancelled) {
        return SystemLoginStage.CANCELLED
    } catch (cancelled: CancellationException) {
        currentCoroutineContext().ensureActive() // a real dismissal or superseding job stays cancelled
        return obsolete()
    } catch (_: Exception) {
        return if (session.storageError.value) SystemLoginStage.STORAGE else failure
    } finally {
        if (session.oauthAttemptGeneration == generation) {
            session.oauthState = null
            session.oauthCodeVerifier = null
        }
    }
}
