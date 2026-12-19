package com.metrolist.shared.deviceconnect

internal class DeviceConnectAutoConnectRetry {
    private data class Attempt(
        val intervalMs: Long = 0,
        val notBeforeMs: Long = 0,
        val inFlight: Boolean = false,
        val lastFailedEndpoint: DeviceConnectEndpoint? = null,
    )

    private val attempts = mutableMapOf<String, Attempt>()

    fun isDue(
        deviceId: String,
        nowMs: Long,
    ): Boolean = attempts[deviceId]?.let { !it.inFlight && nowMs >= it.notBeforeMs } ?: true

    fun begin(
        deviceId: String,
        nowMs: Long,
    ): Boolean {
        if (!isDue(deviceId, nowMs)) return false
        attempts[deviceId] = (attempts[deviceId] ?: Attempt()).copy(inFlight = true)
        return true
    }

    fun failed(
        deviceId: String,
        nowMs: Long,
        endpoint: DeviceConnectEndpoint? = null,
    ): Boolean {
        val previous = attempts[deviceId] ?: Attempt()
        val interval = if (previous.intervalMs == 0L) 30_000L else (previous.intervalMs * 2).coerceAtMost(600_000L)
        attempts[deviceId] =
            Attempt(interval, nowMs + interval, lastFailedEndpoint = endpoint ?: previous.lastFailedEndpoint)
        return previous.intervalMs == 0L
    }

    fun shouldTrySavedEndpoint(
        deviceId: String,
        saved: DeviceConnectEndpoint,
    ): Boolean = attempts[deviceId]?.lastFailedEndpoint?.let { it != saved } ?: false

    fun cancel(deviceId: String) {
        attempts[deviceId]?.let { attempts[deviceId] = it.copy(inFlight = false) }
    }

    fun reset(deviceId: String) {
        attempts.remove(deviceId)
    }

    fun resetBackoff() {
        attempts.keys.toList().forEach { id ->
            attempts[id]?.let { attempts[id] = it.copy(intervalMs = 0, notBeforeMs = 0) }
        }
    }

    fun clear() {
        attempts.clear()
    }
}
