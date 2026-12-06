package id.berkahtigaputeri.basicpos.domain.multiterminal

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException

/**
 * Versioned, bounded local serialization for an enrolled store-device aggregate.
 *
 * This is a storage representation, not a LAN wire protocol. It provides deterministic
 * field ordering and strict decode validation without a third-party library. Protocol
 * framing, cryptographic canonicalization and signatures remain separate.
 */
object DeviceDomainBinaryCodec {
    private const val MAGIC = 0x42545044 // BTPD
    private const val VERSION = 1
    private const val MAX_ENCODED_BYTES = 4 * 1024 * 1024
    private const val MAX_DEVICES = 128
    private const val MAX_GRANTS = MAX_DEVICES * 5
    private const val MAX_AUDIT_EVENTS_PER_DEVICE = 10_000
    private const val MAX_TOTAL_AUDIT_EVENTS = 10_000

    fun encode(roster: StoreDeviceRoster): ByteArray {
        val record = DeviceDomainCodec.toRecord(roster)
        require(record.devices.size in 1..MAX_DEVICES) {
            "Jumlah terminal melebihi batas serialisasi."
        }
        require(record.lifecycleStates.size == record.devices.size) {
            "Jumlah lifecycle tidak cocok dengan roster."
        }
        require(record.lifecycleStates.sumOf { it.history.size } <= MAX_TOTAL_AUDIT_EVENTS) {
            "Total riwayat lifecycle melebihi batas serialisasi."
        }
        require(record.capabilityGrants.size <= MAX_GRANTS) {
            "Jumlah capability grant melebihi batas serialisasi."
        }

        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { out ->
            out.writeInt(MAGIC)
            out.writeInt(VERSION)
            out.writeUTF(record.merchantId)
            out.writeUTF(record.storeId)
            writeAuthority(out, record.authorityAssignment)

            out.writeInt(record.devices.size)
            record.devices.forEach { writeIdentity(out, it) }

            out.writeInt(record.lifecycleStates.size)
            record.lifecycleStates.forEach { state ->
                require(state.history.size <= MAX_AUDIT_EVENTS_PER_DEVICE) {
                    "Riwayat lifecycle per terminal melebihi batas serialisasi."
                }
                out.writeUTF(state.deviceId)
                out.writeUTF(state.status)
                out.writeInt(state.history.size)
                state.history.forEach { event ->
                    out.writeUTF(event.eventId)
                    out.writeUTF(event.deviceId)
                    writeNullable(out, event.fromStatus)
                    out.writeUTF(event.toStatus)
                    out.writeUTF(event.actor)
                    out.writeUTF(event.reason)
                    out.writeLong(event.occurredAtEpochMillis)
                }
            }

            out.writeInt(record.capabilityGrants.size)
            record.capabilityGrants.forEach { grant ->
                out.writeUTF(grant.grantEventId)
                out.writeUTF(grant.merchantId)
                out.writeUTF(grant.storeId)
                out.writeUTF(grant.deviceId)
                out.writeUTF(grant.capability)
                out.writeLong(grant.grantedAtEpochMillis)
                out.writeBoolean(grant.revokedAtEpochMillis != null)
                grant.revokedAtEpochMillis?.let(out::writeLong)
                writeNullable(out, grant.revocationEventId)
            }
        }
        return bytes.toByteArray().also {
            require(it.size <= MAX_ENCODED_BYTES) { "Data roster melebihi batas serialisasi." }
        }
    }

    fun decode(bytes: ByteArray): StoreDeviceRoster {
        require(bytes.size in 9..MAX_ENCODED_BYTES) { "Ukuran record domain tidak valid." }
        try {
            DataInputStream(ByteArrayInputStream(bytes)).use { input ->
                require(input.readInt() == MAGIC) { "Magic record domain tidak valid." }
                require(input.readInt() == VERSION) { "Versi record domain tidak didukung." }

                val merchantId = input.readUTF()
                val storeId = input.readUTF()
                val assignment = readAuthority(input)

                val deviceCount = readCount(input, 1, MAX_DEVICES, "device")
                val devices = List(deviceCount) { readIdentity(input) }

                val lifecycleCount = readCount(input, 1, MAX_DEVICES, "lifecycle")
                var totalAuditEvents = 0
                val lifecycleStates = List(lifecycleCount) {
                    val deviceId = input.readUTF()
                    val status = input.readUTF()
                    val eventCount = readCount(
                        input, 1, MAX_AUDIT_EVENTS_PER_DEVICE, "audit event"
                    )
                    totalAuditEvents += eventCount
                    require(totalAuditEvents <= MAX_TOTAL_AUDIT_EVENTS) {
                        "Total riwayat lifecycle melebihi batas serialisasi."
                    }
                    val events = List(eventCount) {
                        DeviceLifecycleAuditEventRecord(
                            eventId = input.readUTF(),
                            deviceId = input.readUTF(),
                            fromStatus = readNullable(input),
                            toStatus = input.readUTF(),
                            actor = input.readUTF(),
                            reason = input.readUTF(),
                            occurredAtEpochMillis = input.readLong()
                        )
                    }
                    DeviceLifecycleStateRecord(
                        deviceId = deviceId,
                        status = status,
                        history = events
                    )
                }

                val grantCount = readCount(input, 0, MAX_GRANTS, "capability grant")
                val grants = List(grantCount) {
                    val eventId = input.readUTF()
                    val grantMerchantId = input.readUTF()
                    val grantStoreId = input.readUTF()
                    val grantDeviceId = input.readUTF()
                    val capability = input.readUTF()
                    val grantedAt = input.readLong()
                    val revoked = if (input.readBoolean()) input.readLong() else null
                    val revocationEventId = readNullable(input)
                    DeviceCapabilityGrantRecord(
                        grantEventId = eventId,
                        merchantId = grantMerchantId,
                        storeId = grantStoreId,
                        deviceId = grantDeviceId,
                        capability = capability,
                        grantedAtEpochMillis = grantedAt,
                        revokedAtEpochMillis = revoked,
                        revocationEventId = revocationEventId
                    )
                }

                require(input.available() == 0) { "Record domain memiliki data tambahan." }
                return DeviceDomainCodec.fromRecord(
                    StoreDeviceRosterRecord(
                        schemaVersion = VERSION,
                        merchantId = merchantId,
                        storeId = storeId,
                        authorityAssignment = assignment,
                        devices = devices,
                        lifecycleStates = lifecycleStates,
                        capabilityGrants = grants
                    )
                )
            }
        } catch (error: IOException) {
            throw IllegalArgumentException("Record domain rusak atau terpotong.", error)
        }
    }

    private fun writeAuthority(out: DataOutputStream, value: StoreAuthorityAssignmentRecord) {
        out.writeUTF(value.merchantId)
        out.writeUTF(value.storeId)
        out.writeUTF(value.authorityDeviceId)
        out.writeLong(value.authorityEpoch)
    }

    private fun readAuthority(input: DataInputStream) = StoreAuthorityAssignmentRecord(
        merchantId = input.readUTF(),
        storeId = input.readUTF(),
        authorityDeviceId = input.readUTF(),
        authorityEpoch = input.readLong()
    )

    private fun writeIdentity(out: DataOutputStream, value: TerminalIdentityRecord) {
        out.writeUTF(value.merchantId)
        out.writeUTF(value.storeId)
        out.writeUTF(value.deviceId)
        out.writeUTF(value.installationId)
        out.writeUTF(value.displayLabel)
        out.writeUTF(value.role)
        out.writeUTF(value.enrollmentStatus)
        writeNullable(out, value.certificateId)
    }

    private fun readIdentity(input: DataInputStream) = TerminalIdentityRecord(
        merchantId = input.readUTF(),
        storeId = input.readUTF(),
        deviceId = input.readUTF(),
        installationId = input.readUTF(),
        displayLabel = input.readUTF(),
        role = input.readUTF(),
        enrollmentStatus = input.readUTF(),
        certificateId = readNullable(input)
    )

    private fun writeNullable(out: DataOutputStream, value: String?) {
        out.writeBoolean(value != null)
        value?.let(out::writeUTF)
    }

    private fun readNullable(input: DataInputStream): String? =
        if (input.readBoolean()) input.readUTF() else null

    private fun readCount(
        input: DataInputStream,
        minimum: Int,
        maximum: Int,
        label: String
    ): Int {
        val count = input.readInt()
        require(count in minimum..maximum) { "Jumlah " + label + " di luar batas." }
        return count
    }
}
