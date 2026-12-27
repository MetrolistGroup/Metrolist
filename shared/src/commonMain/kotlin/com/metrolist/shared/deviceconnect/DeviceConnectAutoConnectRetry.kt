package com.metrolist.shared.deviceconnect

/** Backs off automatic connections. A dead saved address must not delay a discovered endpoint, so each has its own delay. */
internal class DeviceConnectAutoConnectRetry {
    private data class Target(
        val deviceId: String,
        val savedAddress: Boolean,
    )

    private data class Attempt(
        val intervalMs: Long = 0,
        val notBeforeMs: Long = 0,
        val inFlight: Boolean = false,
    )

    private val attempts = mutableMapOf<Target, Attempt>()

    fun isDue(
        deviceId: String,
        savedAddress: Boolean,
        nowMs: Long,
    ): Boolean = attempts[Target(deviceId, savedAddress)]?.let { !it.inFlight && nowMs >= it.notBeforeMs } ?: true

    fun begin(
        deviceId: String,
        savedAddress: Boolean,
        nowMs: Long,
    ): Boolean {
        if (!isDue(deviceId, savedAddress, nowMs)) return false
        val target = Target(deviceId, savedAddress)
        attempts[target] = (attempts[target] ?: Attempt()).copy(inFlight = true)
        return true
    }

    fun failed(
        deviceId: String,
        savedAddress: Boolean,
        nowMs: Long,
    ): Boolean {
        val target = Target(deviceId, savedAddress)
        val previous = attempts[target] ?: Attempt()
        val interval = if (previous.intervalMs == 0L) 30_000L else (previous.intervalMs * 2).coerceAtMost(600_000L)
        attempts[target] = Attempt(interval, nowMs + interval)
        return previous.intervalMs == 0L
    }

    fun cancel(
        deviceId: String,
        savedAddress: Boolean,
    ) {
        val target = Target(deviceId, savedAddress)
        attempts[target]?.let { attempts[target] = it.copy(inFlight = false) }
    }

    fun reset(deviceId: String) {
        attempts.keys.removeAll { it.deviceId == deviceId }
    }

    fun clear() {
        attempts.clear()
    }
}
