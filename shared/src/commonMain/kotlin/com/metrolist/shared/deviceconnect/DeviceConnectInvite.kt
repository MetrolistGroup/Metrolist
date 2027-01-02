package com.metrolist.shared.deviceconnect

// Only the QR carries the secret. Never serialize the invite into a protocol frame or a saved grant.
internal class DeviceConnectInvite private constructor(
    val deviceId: String,
    val port: Int,
    val hosts: List<String>,
    val secret: ByteArray,
) {
    fun encode(): String = "$PREFIX$deviceId:$port:${secret.toBase64()}:${hosts.joinToString(",")}"

    fun matches(
        receiverId: String,
        scanner: IdentityPayload,
        receiver: IdentityPayload,
    ): Boolean =
        deviceId == receiverId && !scanner.hasPair && !scanner.anonymous && scanner.fingerprint.isNotBlank() &&
            if (receiver.anonymous) receiver.fingerprint.isEmpty() else receiver.fingerprint == scanner.fingerprint

    companion object {
        private const val PREFIX = "metrolist-connect:1:"
        private const val MAX_HOSTS = 6

        fun create(
            deviceId: String,
            port: Int,
            addresses: Set<String>,
        ): DeviceConnectInvite? {
            val hosts = addresses.filter(::isInviteHost).sortedBy { ':' in it }.take(MAX_HOSTS)
            if (hosts.isEmpty() || !isValidDeviceId(deviceId) || port !in 1..65535) return null
            return DeviceConnectInvite(deviceId, port, hosts, DeviceCrypto.secureRandomBytes(DEVICE_CONNECT_PAIR_SECRET_BYTES))
        }

        fun parse(payload: String): DeviceConnectInvite? {
            if (payload.length > 512 || !payload.startsWith(PREFIX)) return null
            val parts = payload.removePrefix(PREFIX).split(':', limit = 4)
            if (parts.size != 4 || !isValidDeviceId(parts[0])) return null
            val port = parts[1].toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
            val secret = runCatching { parts[2].fromBase64() }.getOrNull() ?: return null
            if (secret.size != DEVICE_CONNECT_PAIR_SECRET_BYTES) return null
            val hosts = parts[3].split(',')
            if (hosts.size !in 1..MAX_HOSTS || !hosts.all(::isInviteHost)) return null
            return DeviceConnectInvite(parts[0], port, hosts, secret).takeIf { it.encode() == payload }
        }

        private fun isInviteHost(host: String): Boolean =
            host.all { it in "0123456789.abcdefABCDEF:" } && isDeviceConnectLanHost(host) &&
                (':' !in host || host.startsWith("fc", ignoreCase = true) || host.startsWith("fd", ignoreCase = true))
    }
}
