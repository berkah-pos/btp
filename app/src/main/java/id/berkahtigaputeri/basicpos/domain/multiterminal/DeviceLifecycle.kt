package id.berkahtigaputeri.basicpos.domain.multiterminal

import java.util.ArrayList
import java.util.Collections

enum class DeviceLifecycleActor {
    DEVICE,
    OWNER,
    SYSTEM
}

enum class DeviceLifecycleReason {
    INITIALIZED,
    ENROLLMENT_REQUESTED,
    OWNER_APPROVED,
    REQUEST_CANCELLED,
    OWNER_SUSPENDED,
    OWNER_REACTIVATED,
    OWNER_REVOKED,
    OWNER_RETIRED
}

data class DeviceLifecycleAuditEvent(
    val eventId: EventId,
    val deviceId: DeviceId,
    val fromStatus: EnrollmentStatus?,
    val toStatus: EnrollmentStatus,
    val actor: DeviceLifecycleActor,
    val reason: DeviceLifecycleReason,
    val occurredAtEpochMillis: Long
) {
    init {
        require(occurredAtEpochMillis > 0L) { "Waktu audit perangkat tidak valid." }
    }
}

object DeviceLifecycleTransitionPolicy {
    fun isAllowed(from: EnrollmentStatus, to: EnrollmentStatus): Boolean = when (from) {
        EnrollmentStatus.UNENROLLED ->
            to == EnrollmentStatus.PENDING_APPROVAL || to == EnrollmentStatus.RETIRED
        EnrollmentStatus.PENDING_APPROVAL ->
            to == EnrollmentStatus.APPROVED ||
                to == EnrollmentStatus.UNENROLLED ||
                to == EnrollmentStatus.REVOKED ||
                to == EnrollmentStatus.RETIRED
        EnrollmentStatus.APPROVED ->
            to == EnrollmentStatus.SUSPENDED ||
                to == EnrollmentStatus.REVOKED ||
                to == EnrollmentStatus.RETIRED
        EnrollmentStatus.SUSPENDED ->
            to == EnrollmentStatus.APPROVED ||
                to == EnrollmentStatus.REVOKED ||
                to == EnrollmentStatus.RETIRED
        EnrollmentStatus.REVOKED -> to == EnrollmentStatus.RETIRED
        EnrollmentStatus.RETIRED -> false
    }

    fun isValidAuditMetadata(
        from: EnrollmentStatus?,
        to: EnrollmentStatus,
        actor: DeviceLifecycleActor,
        reason: DeviceLifecycleReason
    ): Boolean {
        if (from == null) {
            return to == EnrollmentStatus.UNENROLLED &&
                actor == DeviceLifecycleActor.SYSTEM &&
                reason == DeviceLifecycleReason.INITIALIZED
        }
        if (!isAllowed(from, to)) return false

        return when {
            from == EnrollmentStatus.UNENROLLED && to == EnrollmentStatus.PENDING_APPROVAL ->
                actor == DeviceLifecycleActor.DEVICE &&
                    reason == DeviceLifecycleReason.ENROLLMENT_REQUESTED
            from == EnrollmentStatus.PENDING_APPROVAL && to == EnrollmentStatus.APPROVED ->
                actor == DeviceLifecycleActor.OWNER &&
                    reason == DeviceLifecycleReason.OWNER_APPROVED
            from == EnrollmentStatus.PENDING_APPROVAL && to == EnrollmentStatus.UNENROLLED ->
                actor in setOf(DeviceLifecycleActor.DEVICE, DeviceLifecycleActor.OWNER) &&
                    reason == DeviceLifecycleReason.REQUEST_CANCELLED
            from == EnrollmentStatus.APPROVED && to == EnrollmentStatus.SUSPENDED ->
                actor == DeviceLifecycleActor.OWNER &&
                    reason == DeviceLifecycleReason.OWNER_SUSPENDED
            from == EnrollmentStatus.SUSPENDED && to == EnrollmentStatus.APPROVED ->
                actor == DeviceLifecycleActor.OWNER &&
                    reason == DeviceLifecycleReason.OWNER_REACTIVATED
            to == EnrollmentStatus.REVOKED ->
                actor == DeviceLifecycleActor.OWNER &&
                    reason == DeviceLifecycleReason.OWNER_REVOKED
            to == EnrollmentStatus.RETIRED ->
                actor == DeviceLifecycleActor.OWNER &&
                    reason == DeviceLifecycleReason.OWNER_RETIRED
            else -> false
        }
    }
}

/** Immutable aggregate. Transitions append audit events and return a new aggregate. */
class DeviceLifecycleState private constructor(
    val deviceId: DeviceId,
    val status: EnrollmentStatus,
    history: Collection<DeviceLifecycleAuditEvent>
) {
    val history: List<DeviceLifecycleAuditEvent> =
        Collections.unmodifiableList(ArrayList(history))

    fun transition(
        target: EnrollmentStatus,
        eventId: EventId,
        actor: DeviceLifecycleActor,
        reason: DeviceLifecycleReason,
        occurredAtEpochMillis: Long
    ): DeviceLifecycleState {
        require(
            DeviceLifecycleTransitionPolicy.isAllowed(status, target) &&
                DeviceLifecycleTransitionPolicy.isValidAuditMetadata(status, target, actor, reason)
        ) { "Transisi status perangkat tidak diizinkan: " + status + " -> " + target + "." }
        require(history.none { it.eventId == eventId }) { "Event ID audit perangkat duplikat." }
        require(occurredAtEpochMillis > 0L) { "Waktu audit perangkat tidak valid." }
        require(occurredAtEpochMillis >= history.last().occurredAtEpochMillis) {
            "Waktu audit tidak boleh mundur."
        }

        val event = DeviceLifecycleAuditEvent(
            eventId, deviceId, status, target, actor, reason, occurredAtEpochMillis
        )
        return DeviceLifecycleState(deviceId, target, history + event)
    }

    companion object {
        fun start(
            deviceId: DeviceId,
            eventId: EventId,
            occurredAtEpochMillis: Long
        ): DeviceLifecycleState {
            val initialEvent = DeviceLifecycleAuditEvent(
                eventId = eventId,
                deviceId = deviceId,
                fromStatus = null,
                toStatus = EnrollmentStatus.UNENROLLED,
                actor = DeviceLifecycleActor.SYSTEM,
                reason = DeviceLifecycleReason.INITIALIZED,
                occurredAtEpochMillis = occurredAtEpochMillis
            )
            return DeviceLifecycleState(deviceId, EnrollmentStatus.UNENROLLED, listOf(initialEvent))
        }

        /** Rehydrate only after validating the full, append-only event chain. */
        fun restore(
            deviceId: DeviceId,
            currentStatus: EnrollmentStatus,
            history: Collection<DeviceLifecycleAuditEvent>
        ): DeviceLifecycleState {
            require(history.isNotEmpty()) { "Riwayat lifecycle perangkat wajib tersedia." }
            val snapshot = history.toList()
            val eventIds = HashSet<EventId>()
            var expectedFrom: EnrollmentStatus? = null
            var previousTimestamp = 0L

            snapshot.forEachIndexed { index, event ->
                require(event.deviceId == deviceId) { "Riwayat lifecycle milik perangkat lain." }
                require(eventIds.add(event.eventId)) { "Event ID audit perangkat duplikat." }
                require(event.fromStatus == expectedFrom) { "Urutan status lifecycle rusak." }
                require(event.occurredAtEpochMillis >= previousTimestamp) {
                    "Waktu audit tidak boleh mundur."
                }
                require(
                    DeviceLifecycleTransitionPolicy.isValidAuditMetadata(
                        event.fromStatus, event.toStatus, event.actor, event.reason
                    )
                ) { "Riwayat lifecycle memuat transisi atau metadata audit tidak valid." }
                if (index > 0) require(event.fromStatus != null) {
                    "Status awal hanya boleh muncul sekali."
                }
                expectedFrom = event.toStatus
                previousTimestamp = event.occurredAtEpochMillis
            }
            require(expectedFrom == currentStatus) {
                "Status lifecycle tidak cocok dengan audit terakhir."
            }
            return DeviceLifecycleState(deviceId, currentStatus, snapshot)
        }
    }
}
