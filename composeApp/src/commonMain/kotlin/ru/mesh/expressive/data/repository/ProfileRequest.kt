package ru.mesh.expressive.data.repository

import kotlinx.coroutines.flow.StateFlow
import ru.mesh.expressive.data.local.SessionManager
import ru.mesh.expressive.data.remote.RegionRegistry
import ru.mesh.expressive.data.remote.StudentCardQrDTO

/** Capture before suspending. Never keep a lock across I/O or publish to another pupil. */
internal class ProfileRequest(
    private val session: SessionManager,
    private val generation: StateFlow<Long>
) {
    private val version = session.sessionVersion
    private val profileGeneration = generation.value
    private val region = session.selectedRegionId
    private val student = session.studentId
    private val profile = session.profileId
    private val child = session.selectedChildId

    fun current(): Boolean = version == session.sessionVersion && generation.value == profileGeneration &&
        session.selectedRegionId == region && session.studentId == student &&
        session.profileId == profile && session.selectedChildId == child

    /** The synchronous part of profile changes and logout uses the same storage lock. */
    fun commit(block: () -> Unit): Boolean {
        var accepted = false
        return session.withCurrentSession(version) {
            if (current()) {
                block()
                accepted = current()
            }
        } && accepted
    }

    fun publishQr(qr: StudentCardQrDTO, publish: (StudentCardQrDTO) -> Unit): Boolean {
        if (qr.qrCode.isNullOrBlank() && qr.qrUrl.isNullOrBlank()) return false
        var saved = false
        return commit {
            session.cachedCollegeStudentCardQr = qr
            if (session.cachedCollegeStudentCardQr == qr && current()) {
                publish(qr)
                saved = true
            }
        } && saved
    }
}

internal fun allowCollegeProbe(regionId: Int, ios: Boolean) =
    !ios && regionId == RegionRegistry.REGION_MOSCOW
