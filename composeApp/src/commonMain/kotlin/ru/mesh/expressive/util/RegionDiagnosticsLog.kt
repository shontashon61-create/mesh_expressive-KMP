package ru.mesh.expressive.util

import kotlinx.datetime.Clock
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import ru.mesh.expressive.data.local.SessionManager
import ru.mesh.expressive.data.remote.RegionRegistry
import ru.mesh.expressive.data.remote.appendDiagnosticsLog
import ru.mesh.expressive.data.remote.getCurrentAppVersion
import ru.mesh.expressive.data.remote.getDeviceModelName
import ru.mesh.expressive.data.remote.getOsTypeName
import ru.mesh.expressive.data.remote.getOsVersionName

object RegionDiagnosticsLog {
    private const val MAX_ENTRIES = 120
    private val entries = ArrayDeque<String>(MAX_ENTRIES)

    fun log(tag: String, message: String) {
        val dt = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault())
        val hh = dt.hour.toString().padStart(2, '0')
        val mm = dt.minute.toString().padStart(2, '0')
        val ss = dt.second.toString().padStart(2, '0')
        val ms = (dt.nanosecond / 1_000_000).toString().padStart(3, '0')
        val line = "[$hh:$mm:$ss.$ms][$tag] $message"
        if (entries.size >= MAX_ENTRIES) {
            entries.removeFirst()
        }
        entries.addLast(line)
        appendDiagnosticsLog(line)
    }

    fun clear() {
        entries.clear()
    }

    fun dump(sessionManager: SessionManager): String {
        val region = RegionRegistry.currentRegion
        val sb = StringBuilder()
        sb.appendLine("=== MESH Expressive Diagnostics ===")
        sb.appendLine("App: ${getCurrentAppVersion()}")
        sb.appendLine("Device: ${getDeviceModelName()}, ${getOsTypeName()} ${getOsVersionName()}")
        val regionLabel = if (region.shortName.isNotBlank() && region.shortName != region.name) {
            "${region.name} (${region.shortName})"
        } else {
            region.name
        }
        sb.appendLine("Region: rgn=${region.rgn}, name=$regionLabel")
        sb.appendLine("Endpoints: school=${region.apiSchoolUrl}, base=${region.apiBaseUrl}, epgu=${region.isGosuslugiProvider}")
        sb.appendLine("Network: bypassVpn=${sessionManager.bypassVpnForNetwork}")
        sb.appendLine(
            "Session: isLoggedIn=${sessionManager.isLoggedIn}, " +
                "authTokenLen=${sessionManager.authToken?.length ?: 0}, " +
                "profileId=${sessionManager.profileId}, " +
                "studentId=${sessionManager.studentId}, " +
                "epguSessionLen=${sessionManager.epguSessionId?.length ?: 0}, " +
                "epguAccessLen=${sessionManager.epguAccessToken?.length ?: 0}, " +
                "epguUserId=${sessionManager.epguUserId ?: "null"}, " +
                "epguStudentId=${sessionManager.epguStudentId ?: "null"}"
        )
        sb.appendLine("--- Logs (${entries.size}) ---")
        if (entries.isEmpty()) {
            sb.appendLine("(no errors recorded yet)")
        } else {
            entries.forEach { sb.appendLine(it) }
        }
        val appWarnings = AppLog.entries
        sb.appendLine("--- App warnings (${appWarnings.size}) ---")
        if (appWarnings.isEmpty()) {
            sb.appendLine("(no warnings recorded yet)")
        } else {
            appWarnings.forEach { sb.appendLine(it) }
        }
        return redactFio(sb.toString(), sessionManager)
    }

    private fun redactFio(text: String, sessionManager: SessionManager): String {
        var result = text
        val profile = sessionManager.cachedProfile
        if (profile != null) {
            listOf(profile.lastName, profile.firstName, profile.middleName)
                .map { it.trim() }
                .filter { it.length >= 2 }
                .distinct()
                .forEach { part ->
                    result = result.replace(part, "[ФИО скрыто]", ignoreCase = true)
                }
        }
        result = result.replace(
            Regex("""("(?:student_)?(?:first|last|middle)_?[Nn]ame"\s*:\s*")[^"]*(")"""),
            "$1[ФИО скрыто]$2"
        )
        return result
    }
}
