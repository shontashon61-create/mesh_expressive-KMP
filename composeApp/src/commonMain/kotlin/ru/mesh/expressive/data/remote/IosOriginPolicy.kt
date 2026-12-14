package ru.mesh.expressive.data.remote

import io.ktor.client.plugins.api.SendingRequest
import io.ktor.client.plugins.api.createClientPlugin
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.http.HttpMethod
import io.ktor.util.AttributeKey

/** Only a preset may supply a school origin. Search terms, saved custom settings and redirects cannot. */
internal object IosOriginPolicy {
    val enforced: Boolean get() = getOsTypeName() == "ios"

    // Intentionally narrower than a general URL parser. All supported services use HTTPS :443.
    private val dnsLabel = Regex("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?")
    fun host(url: String): String? {
        if (!url.startsWith("https://", ignoreCase = true) ||
            url.any { it.isWhitespace() || it.isISOControl() || it == '\\' }
        ) return null
        val authority = url.substring(8).substringBefore('/').substringBefore('?').substringBefore('#')
        if (authority.any { it.code > 127 }) return null
        val host = authority.removeSuffix(":443").lowercase()
        if (host.length !in 3..253) return null
        val labels = host.split('.')
        if (labels.size < 2 || labels.last().none { it in 'a'..'z' }) return null
        return host.takeIf { labels.all(dnsLabel::matches) }
    }

    fun isAiBase(url: String): Boolean =
        host(url) != null && '?' !in url && '#' !in url

    fun isPreset(region: RegionConfig): Boolean = region in RegionRegistry.PRESET_REGIONS

    fun loginHost(region: RegionConfig): String? = when {
        !isPreset(region) -> null
        region.usesMosRuOAuth -> "login.mos.ru"
        else -> host(region.authBaseUrl)
    }

    fun webHosts(region: RegionConfig): Set<String> {
        if (!isPreset(region)) return emptySet()
        return buildSet {
            add(region.apiHost)
            add(region.portalHost)
            if (region.isGosuslugiProvider) {
                host(region.authBaseUrl)?.let(::add)
            } else {
                add("uchebnik.mos.ru")
                add("mes-physicon.mos.ru")
            }
        }
    }

    fun permitsService(region: RegionConfig, destination: String): Boolean {
        if (destination in webHosts(region) || destination == loginHost(region)) return true
        if (!isPreset(region) || region.isGosuslugiProvider) return false
        return destination == "appmes.oblakoz.ru" ||
            (region.supportsMoscowExclusiveFeatures && destination == "id.mos.ru")
    }

    fun checkTarget(url: String, expected: String?): String {
        val actual = host(url)
        require(actual != null && actual == expected) { "Адрес запроса не подтверждён" }
        return actual
    }
}

private val initialHost = AttributeKey<String>("iOS initial HTTPS host")
private val aiHost = AttributeKey<String>("iOS AI provider HTTPS host")

internal fun HttpRequestBuilder.bindAiOrigin(baseUrl: String) {
    if (IosOriginPolicy.enforced) {
        attributes.put(aiHost, requireNotNull(IosOriginPolicy.host(baseUrl)) { "Укажите адрес ИИ с HTTPS" })
    }
}

// Ktor calls onRequest once but SendingRequest on every hop, including implicit redirects.
internal val IosOriginGuard = createClientPlugin("IosOriginGuard") {
    onRequest { request, _ ->
        val host = requireNotNull(IosOriginPolicy.host(request.url.buildString())) {
            "Для подключения нужен проверенный адрес HTTPS"
        }
        request.attributes.put(initialHost, host)
    }
    on(SendingRequest) { request, _ ->
        val host = IosOriginPolicy.checkTarget(
            request.url.buildString(), request.attributes.getOrNull(initialHost)
        )
        val provider = request.attributes.getOrNull(aiHost)
        val allowed = when {
            provider != null -> provider == host
            else -> IosOriginPolicy.permitsService(RegionRegistry.currentRegion, host) || request.isPublicGet()
        }
        require(allowed) { "Сервер не подтверждён. Выберите регион из списка." }
    }
}

// Allow public metadata/static resources, never arbitrary headers, authenticated requests or uploads.
private fun HttpRequestBuilder.isPublicGet(): Boolean =
    method == HttpMethod.Get && url.parameters.isEmpty() && headers.names().all {
        it.lowercase() in setOf("accept", "accept-language", "accept-charset", "user-agent")
    }
