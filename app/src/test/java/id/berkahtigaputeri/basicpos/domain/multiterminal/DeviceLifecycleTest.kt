package id.berkahtigaputeri.basicpos.domain.multiterminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class DeviceLifecycleTest {
    private val deviceId = DeviceId("device-x-a-0001")

    private fun initial() = DeviceLifecycleState.start(
        deviceId, EventId("event-init-01"), 100L
    )

    private fun pending() = initial().transition(
        EnrollmentStatus.PENDING_APPROVAL,
        EventId("event-pend-01"),
        DeviceLifecycleActor.DEVICE,
        DeviceLifecycleReason.ENROLLMENT_REQUESTED,
        200L
    )

    private fun approved() = pending().transition(
        EnrollmentStatus.APPROVED,
        EventId("event-appr-01"),
        DeviceLifecycleActor.OWNER,
        DeviceLifecycleReason.OWNER_APPROVED,
        300L
    )

    @Test
    fun supportsOwnerControlledSuspendReactivateRevokeAndRetire() {
        val finalState = approved()
            .transition(
                EnrollmentStatus.SUSPENDED, EventId("event-susp-01"),
                DeviceLifecycleActor.OWNER, DeviceLifecycleReason.OWNER_SUSPENDED, 400L
            )
            .transition(
                EnrollmentStatus.APPROVED, EventId("event-react-01"),
                DeviceLifecycleActor.OWNER, DeviceLifecycleReason.OWNER_REACTIVATED, 500L
            )
            .transition(
                EnrollmentStatus.REVOKED, EventId("event-revok-01"),
                DeviceLifecycleActor.OWNER, DeviceLifecycleReason.OWNER_REVOKED, 600L
            )
            .transition(
                EnrollmentStatus.RETIRED, EventId("event-retire-01"),
                DeviceLifecycleActor.OWNER, DeviceLifecycleReason.OWNER_RETIRED, 700L
            )

        assertEquals(EnrollmentStatus.RETIRED, finalState.status)
        assertEquals(7, finalState.history.size)
    }

    @Test
    fun rejectsSkippedApprovalInvalidActorAndTerminalStateTransitions() {
        assertThrows(IllegalArgumentException::class.java) {
            initial().transition(
                EnrollmentStatus.APPROVED, EventId("event-appr-02"),
                DeviceLifecycleActor.OWNER, DeviceLifecycleReason.OWNER_APPROVED, 200L
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            pending().transition(
                EnrollmentStatus.APPROVED, EventId("event-appr-03"),
                DeviceLifecycleActor.DEVICE, DeviceLifecycleReason.OWNER_APPROVED, 300L
            )
        }
        val retired = approved().transition(
            EnrollmentStatus.RETIRED, EventId("event-retire-02"),
            DeviceLifecycleActor.OWNER, DeviceLifecycleReason.OWNER_RETIRED, 400L
        )
        assertThrows(IllegalArgumentException::class.java) {
            retired.transition(
                EnrollmentStatus.APPROVED, EventId("event-appr-04"),
                DeviceLifecycleActor.OWNER, DeviceLifecycleReason.OWNER_REACTIVATED, 500L
            )
        }
    }

    @Test
    fun rejectsDuplicateAuditEventAndRegressingTimestamp() {
        val state = pending()
        assertThrows(IllegalArgumentException::class.java) {
            state.transition(
                EnrollmentStatus.APPROVED, EventId("event-pend-01"),
                DeviceLifecycleActor.OWNER, DeviceLifecycleReason.OWNER_APPROVED, 300L
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            state.transition(
                EnrollmentStatus.APPROVED, EventId("event-appr-05"),
                DeviceLifecycleActor.OWNER, DeviceLifecycleReason.OWNER_APPROVED, 199L
            )
        }
    }

    @Test
    fun auditHistoryCannotBeMutatedAndRestoreValidatesTheFullChain() {
        val state = approved()
        assertThrows(UnsupportedOperationException::class.java) {
            (state.history as MutableList<DeviceLifecycleAuditEvent>).clear()
        }
        val restored = DeviceLifecycleState.restore(deviceId, state.status, state.history)
        assertEquals(state.history, restored.history)

        val corrupt = state.history.mapIndexed { index, event ->
            if (index == 1) event.copy(toStatus = EnrollmentStatus.RETIRED) else event
        }
        assertThrows(IllegalArgumentException::class.java) {
            DeviceLifecycleState.restore(deviceId, state.status, corrupt)
        }
    }
}
