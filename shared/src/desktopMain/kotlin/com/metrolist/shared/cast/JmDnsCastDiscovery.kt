package com.metrolist.shared.cast

import com.metrolist.shared.utils.MdnsDiscoverySession
import java.net.InetAddress
import java.util.concurrent.ConcurrentHashMap
import javax.jmdns.JmDNS
import javax.jmdns.ServiceEvent
import javax.jmdns.ServiceListener

class JmDnsCastDiscovery(
    private val localAddresses: () -> List<InetAddress>,
) : MdnsCastDiscovery {
    private val lock = Any()
    private var reportError: (CastError) -> Unit = {}
    private var session: MdnsDiscoverySession<InetAddress, JmDNS>? = null
    private val foundDevices = ConcurrentHashMap.newKeySet<String>()
    private val listeners = ConcurrentHashMap<JmDNS, MutableMap<String, ServiceListener>>()

    @Volatile private var generation: Any? = null

    override fun start(
        onDeviceFound: (CastDevice) -> Unit,
        onDeviceLost: (String) -> Unit,
        onError: (CastError) -> Unit,
    ) {
        synchronized(lock) {
            if (generation != null) return
            if (runCatching { session?.close() }.isFailure) {
                onError(CastError.DISCOVERY_FAILED)
                return
            }
            reportError = onError
            val current = Any().also { generation = it }
            session =
                MdnsDiscoverySession(
                    addresses = localAddresses,
                    create = { JmDNS.create(it, "Metrolist") },
                    configure = { jmDns ->
                        register(jmDns, FCAST_TYPE, CastProtocol.FCAST, onDeviceFound, onDeviceLost, current)
                        register(jmDns, GOOGLE_CAST_TYPE, CastProtocol.GOOGLE_CAST, onDeviceFound, onDeviceLost, current)
                        register(jmDns, SONOS_TYPE, CastProtocol.SONOS, onDeviceFound, onDeviceLost, current)
                        register(jmDns, SENDSPIN_TYPE, CastProtocol.SENDSPIN, onDeviceFound, onDeviceLost, current)
                        register(jmDns, SENDSPIN_SERVER_TYPE, CastProtocol.SENDSPIN_SERVER, onDeviceFound, onDeviceLost, current)
                    },
                    beforeClose = { jmDns ->
                        listeners.remove(jmDns)?.forEach { (type, listener) -> jmDns.removeServiceListener(type, listener) }
                    },
                    onReset = {
                        listeners.clear()
                        val lost = foundDevices.toList()
                        foundDevices.clear()
                        if (generation === current) lost.forEach(onDeviceLost)
                    },
                    onError = { if (generation === current) onError(CastError.DISCOVERY_FAILED) },
                ).also { it.start() }
        }
    }

    private fun register(
        jmDns: JmDNS,
        serviceType: String,
        protocol: CastProtocol,
        onDeviceFound: (CastDevice) -> Unit,
        onDeviceLost: (String) -> Unit,
        current: Any,
    ) {
        val listener =
            object : ServiceListener {
                override fun serviceAdded(event: ServiceEvent) {
                    // JmDNS already resolves services through its built-in collector.
                }

                override fun serviceRemoved(event: ServiceEvent) {
                    if (generation === current && listeners[jmDns]?.get(serviceType) === this) {
                        val id = mdnsCastDeviceId(protocol, event.name)
                        foundDevices.remove(id)
                        onDeviceLost(id)
                    }
                }

                override fun serviceResolved(event: ServiceEvent) {
                    if (generation !== current || listeners[jmDns]?.get(serviceType) !== this) return
                    val device =
                        mdnsCastDevice(
                            protocol,
                            event.name,
                            event.info.inetAddresses.toList(),
                            event.info.port,
                            event.info.getPropertyString(protocol.mdnsNameKey()),
                            event.info.getPropertyString(protocol.mdnsLocationKey()),
                        ) ?: return
                    foundDevices.add(device.id)
                    onDeviceFound(device)
                }
            }
        listeners.getOrPut(jmDns) { ConcurrentHashMap() }[serviceType] = listener
        jmDns.addServiceListener(serviceType, listener)
    }

    override fun stop() {
        synchronized(lock) {
            generation = null
            runCatching { session?.close() }
                .onSuccess { session = null }
                .onFailure { reportError(CastError.DISCOVERY_FAILED) }
        }
    }

    private companion object {
        const val SONOS_TYPE = "_sonos._tcp.local."
        const val FCAST_TYPE = "_fcast._tcp.local."
        const val GOOGLE_CAST_TYPE = "_googlecast._tcp.local."
        const val SENDSPIN_TYPE = "_sendspin._tcp.local."
        const val SENDSPIN_SERVER_TYPE = "_sendspin-server._tcp.local."
    }
}
