package ru.mesh.expressive.data.repository

import kotlinx.datetime.Clock
import kotlinx.datetime.Instant
import ru.mesh.expressive.data.remote.StudentCardQrDTO

// Convert relative lifetimes once, on receipt, before serializing to the cache.
internal fun StudentCardQrDTO.withExpiryAtReceipt(now: Instant = Clock.System.now()): StudentCardQrDTO {
    if (expiresAt?.let { runCatching { Instant.parse(it) }.isSuccess } == true) return this
    val ttl = ttlSeconds?.takeIf { it > 0 } ?: return this
    return copy(expiresAt = Instant.fromEpochSeconds(now.epochSeconds + ttl).toString())
}

internal fun StudentCardQrDTO?.remainingSeconds(now: Instant = Clock.System.now()): Int {
    // Older cached TTL-only entries have no trustworthy starting point.
    val raw = this?.expiresAt ?: return 0
    val deadline = runCatching { Instant.parse(raw) }.getOrNull() ?: return 0
    return (deadline.epochSeconds - now.epochSeconds).coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
}

internal fun MoskvenokSnapshot.remainingMillis(nowMs: Long = Clock.System.now().toEpochMilliseconds()): Long {
    if (validTimeMs <= 0L || receivedAtMs <= 0L || nowMs < receivedAtMs) return 0L
    return (validTimeMs - (nowMs - receivedAtMs)).coerceAtLeast(0L)
}
