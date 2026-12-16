package ru.mesh.expressive.data.local

import io.ktor.http.URLProtocol
import io.ktor.http.Url
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Exact origins already used by the MESH/EOM/Fizikon protocol in the app. */
internal enum class CdzTrustedOrigin(val host: String) {
    SCHOOL("school.mos.ru"),
    LOGIN("login.mos.ru"),
    MOS_ID("id.mos.ru"),
    TEXTBOOK("uchebnik.mos.ru"),
    PHYSICON_PLAYER("mes-physicon.mos.ru"),
    PHYSICON_RESULTS("appmes.oblakoz.ru");

    companion object {
        internal fun of(url: String): CdzTrustedOrigin? {
            // Validate both the spelling of the authority and the URL parser's
            // effective origin. No userinfo, aliases, alternate ports, or downgrade.
            val address = url.trim()
            if (!address.startsWith("https://", ignoreCase = true) ||
                address.any { it == '\\' || it.isWhitespace() || it <= '\u001f' || it in '\u007f'..'\u009f' }
            ) return null
            val authority = address.substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#')
            val parsed = runCatching { Url(address) }.getOrNull() ?: return null
            if (parsed.protocol != URLProtocol.HTTPS || parsed.port != 443 ||
                parsed.user != null || parsed.password != null
            ) return null
            val origin = entries.firstOrNull { it.host.equals(parsed.host, ignoreCase = true) } ?: return null
            return origin.takeIf {
                authority.equals(origin.host, ignoreCase = true) || authority.equals("${origin.host}:443", ignoreCase = true)
            }
        }
    }
}

private val schoolCookies = setOf("aet", "auth_token")
private val loginCookies = setOf("ltpatoken2", "session-cookie")
private val textbookCookies = setOf(
    "aupd_token", "aupd_current_role", "obr_id", "student_person_id",
    "session-id-external", "session-eom-profile",
)

/**
 * The old persisted jar doesn't record cookie origins; only known credentials
 * can be seeded, at the exact origin they belong to. New cookies stay per origin.
 */
internal fun CdzTrustedOrigin.legacyCookies(jar: Map<String, String>): Map<String, String> {
    val allowed = when (this) {
        CdzTrustedOrigin.SCHOOL -> schoolCookies
        CdzTrustedOrigin.LOGIN -> loginCookies
        CdzTrustedOrigin.TEXTBOOK -> textbookCookies
        else -> emptySet()
    }
    return jar.filter { (name, value) -> name.lowercase() in allowed && value.isNotBlank() }
}

internal fun cdzBootstrapOrigin(url: String): CdzTrustedOrigin? =
    CdzTrustedOrigin.of(url)?.takeIf {
        it == CdzTrustedOrigin.SCHOOL || it == CdzTrustedOrigin.LOGIN ||
            it == CdzTrustedOrigin.MOS_ID || it == CdzTrustedOrigin.TEXTBOOK
    }

internal fun fizikonLaunchOrigin(url: String): CdzTrustedOrigin? =
    CdzTrustedOrigin.of(url)?.takeIf { it == CdzTrustedOrigin.SCHOOL || it == CdzTrustedOrigin.TEXTBOOK }

internal fun fizikonPlayerOrigin(url: String): CdzTrustedOrigin? =
    CdzTrustedOrigin.of(url)?.takeIf {
        it == CdzTrustedOrigin.PHYSICON_PLAYER || it == CdzTrustedOrigin.SCHOOL ||
            it == CdzTrustedOrigin.LOGIN || it == CdzTrustedOrigin.MOS_ID
    }

internal fun fizikonResultsUrl(url: String): String? =
    url.trim().takeIf { CdzTrustedOrigin.of(it) == CdzTrustedOrigin.PHYSICON_RESULTS && '?' !in it && '#' !in it }


/** Platform cookies are requested for one trusted origin only, not a merged region jar. */
internal suspend fun CdzTrustedOrigin.platformCookies(): Map<String, String> =
    withContext(Dispatchers.Main) {
        try {
            collectPlatformWebViewCookies(listOf("https://$host/"))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            emptyMap()
        }
    }
