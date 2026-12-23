package com.metrolist.shared.cast

import com.metrolist.shared.youtube.playback.PlaybackResource
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.ByteArrayInputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.charset.Charset
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

abstract class DlnaXmlContract {
    @Test
    fun utf8NamespacedDescriptorRetainsEscapedNonAsciiName() = verifyDescriptor(Charsets.UTF_8)

    @Test
    fun utf16NamespacedDescriptorRetainsEscapedNonAsciiName() = verifyDescriptor(Charsets.UTF_16)

    @Test
    fun utf16LittleEndianDescriptorWithoutBomRetainsName() = verifyDescriptor(Charsets.UTF_16LE)

    @Test
    fun utf16BigEndianDescriptorWithoutBomRetainsName() = verifyDescriptor(Charsets.UTF_16BE)

    @Test
    fun unqualifiedDescriptorRemainsSupported() = verifyDescriptor(Charsets.UTF_8, namespaced = false)

    @Test
    fun sonosDescriptorUsesNonAsciiRoomName() = verifyDescriptor(Charsets.UTF_8, sonos = true)

    @Test
    fun sonosMdnsUsesOnlyTheResolvedSpeakersDescription() {
        val addresses = listOf(InetAddress.getByName("fe80::1"), InetAddress.getByName("192.168.1.20"))

        fun resolve(location: String?) = mdnsCastDevice(CastProtocol.SONOS, "Living Room", addresses, 1443, null, location)

        val location = "http://192.168.1.20:1400/xml/device_description.xml"
        assertEquals(location, resolve(null)?.endpoint)
        assertEquals("$location?version=1", resolve("$location?version=1")?.endpoint)
        assertNull(resolve("http://192.168.1.21:1400/xml/device_description.xml"))
        assertNull(resolve("http://user@192.168.1.20:1400/xml/device_description.xml"))
    }

    @Test
    fun sonosGroupUsesDiscoveredCoordinatorWhenTopologyOmitsItsLocation() =
        runBlocking {
            Receiver(sonos = true).use { receiver ->
                val soundbar =
                    CastDevice("dlna:uuid:RINCON_ARC", "Living Room", CastProtocol.SONOS, "127.0.0.1", receiver.port, receiver.location)
                val surround = soundbar.copy(id = "dlna:uuid:RINCON_REAR", name = "Rear")
                receiver.zoneGroupState =
                    """
                    <ZoneGroups>
                      <ZoneGroup Coordinator="RINCON_ARC">
                        <ZoneGroupMember UUID="RINCON_ARC" ZoneName="Living Room">
                          <Satellite UUID="RINCON_REAR" ZoneName="Rear" Invisible="1"/>
                        </ZoneGroupMember>
                        <ZoneGroupMember UUID="RINCON_TWO" ZoneName="Kitchen"/>
                      </ZoneGroup>
                    </ZoneGroups>
                    """.trimIndent()
                assertEquals(listOf(soundbar.copy(name = "Living Room + Kitchen")), sonosGroupDevices(listOf(soundbar, surround)))
            }
        }

    @Test
    fun sonosSpeakersOfEveryHouseholdAreListed() =
        withSonosReceivers { kitchen, office ->
            kitchen.zoneGroupState = zoneGroups(listOf(kitchen))
            office.zoneGroupState = zoneGroups(listOf(office))
            val speakers = listOf(kitchen.device, office.device)
            val unreachable = office.device.copy(id = "dlna:uuid:RINCON_OFF", name = "Attic", endpoint = "http://127.0.0.1:1/")
            assertEquals(speakers + unreachable, sonosGroupDevices(speakers + unreachable))
        }

    @Test
    fun sonosGroupVolumeIsSetAndReadForTheWholeGroup() =
        withSonosReceivers { kitchen, office ->
            kitchen.zoneGroupState = zoneGroups(listOf(office, kitchen))
            office.zoneGroupState = kitchen.zoneGroupState
            withSession(kitchen) { session ->
                session.load(kitchen.mediaUrl, media(), 0L, true, 0.9f, 1L)
                // Only the coordinator accepts transport and group volume commands.
                assertFalse("SetAVTransportURI" in kitchen.actions)
                assertTrue("SetAVTransportURI" in office.actions)
                assertEquals(office.device.copy(name = "Office + Kitchen"), session.state.value.movedTo)
                assertEquals(0.4f, session.state.value.volume)
                session.setVolume(0.5f)
                assertEquals(50, office.groupVolume)
                assertEquals(0.5f, session.state.value.volume)
                // The volume of a single speaker would change the balance between the rooms.
                assertFalse("SetVolume" in office.actions + kitchen.actions)
            }
        }

    @Test
    fun sonosCommandsFollowTheTrackToTheNewCoordinator() =
        withSonosReceivers { kitchen, office ->
            kitchen.zoneGroupState = zoneGroups(listOf(kitchen, office))
            withSession(kitchen) { session ->
                session.load(kitchen.mediaUrl, media(), 0L, true, 0.9f, 1L)
                kitchen.zoneGroupState = zoneGroups(listOf(kitchen), listOf(office))
                kitchen.failures["Pause"] = 500
                office.trackUri = kitchen.mediaUrl
                session.pause()
                assertEquals("Pause", office.actions.last())
            }
        }

    @Test
    fun sonosSessionEndsWithoutStoppingWhatReplacedItsTrack() =
        withSonosReceivers { kitchen, _ ->
            kitchen.zoneGroupState = zoneGroups(listOf(kitchen))
            kitchen.trackUri = kitchen.mediaUrl
            withSession(kitchen) { session ->
                session.load(kitchen.mediaUrl, media(), 0L, true, 0.9f, 1L)
                withTimeout(10_000L) {
                    session.state.first { it.positionMs == 42_000L }
                    kitchen.trackUri = "x-sonos-htastream:RINCON_KITCHEN:spdif"
                    val ended = session.state.first { !it.connected }
                    assertEquals(CastError.RECEIVER_TAKEN_OVER, ended.failure)
                }
                assertFalse("Stop" in kitchen.actions)
            }
        }

    @Test
    fun sonosSessionEndsWhenItsTrackWasReplacedBeforeTheFirstPoll() =
        withSonosReceivers { kitchen, _ ->
            kitchen.zoneGroupState = zoneGroups(listOf(kitchen))
            kitchen.trackUri = "x-rincon-mp3radio://radio.example/stream"
            withSession(kitchen) { session ->
                session.load(kitchen.mediaUrl, media(), 0L, true, 0.9f, 1L)
                val ended = withTimeout(15_000L) { session.state.first { !it.connected } }
                assertEquals(CastError.RECEIVER_TAKEN_OVER, ended.failure)
            }
        }

    @Test
    fun sonosWithUpnpTurnedOffDuringPlaybackReportsTheReason() =
        withSonosReceivers { kitchen, _ ->
            kitchen.zoneGroupState = zoneGroups(listOf(kitchen))
            withSession(kitchen) { session ->
                session.load(kitchen.mediaUrl, media(), 0L, true, 0.9f, 1L)
                kitchen.failures["GetPositionInfo"] = 403
                val ended = withTimeout(15_000L) { session.state.first { !it.connected } }
                assertEquals(CastError.SONOS_UPNP_DISABLED, ended.failure)
            }
        }

    @Test
    fun sonosWithUpnpTurnedOffReportsTheReason() =
        withSonosReceivers { kitchen, _ ->
            kitchen.failures["GetZoneGroupState"] = 403
            withSession(kitchen) { session ->
                val error = assertFailsWith<SonosUpnpDisabledException> { session.load(kitchen.mediaUrl, media(), 0L, true, 0.9f, 1L) }
                assertEquals(CastError.SONOS_UPNP_DISABLED, error.castErrorOr(CastError.CONNECTION_FAILED))
            }
        }

    private fun withSonosReceivers(block: suspend (Receiver, Receiver) -> Unit) =
        runBlocking {
            Receiver(sonos = true, id = "RINCON_KITCHEN", room = "Kitchen").use { kitchen ->
                Receiver(sonos = true, id = "RINCON_OFFICE", room = "Office").use { office -> block(kitchen, office) }
            }
        }

    private suspend fun withSession(
        receiver: Receiver,
        block: suspend (DlnaSession) -> Unit,
    ) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val session = DlnaSession(scope, receiver.location)
        try {
            block(session)
        } finally {
            session.close()
            scope.cancel()
        }
    }

    private fun zoneGroups(vararg groups: List<Receiver>): String =
        groups.joinToString("", "<ZoneGroups>", "</ZoneGroups>") { group ->
            group.joinToString("", "<ZoneGroup Coordinator=\"${group.first().id}\">", "</ZoneGroup>") {
                "<ZoneGroupMember UUID=\"${it.id}\" ZoneName=\"${it.room}\" Location=\"${it.location}\"/>"
            }
        }

    private fun media(durationMs: Long = 180_000L) =
        CastMedia(
            "Canção & música",
            null,
            PlaybackResource(
                "song",
                "https://r1.googlevideo.com/videoplayback",
                emptyMap(),
                null,
                null,
                contentLengthBytes = 1024L,
                mimeType = "audio/mp4",
            ),
            durationMs,
        )

    @Test
    fun utf8SoapResponsesAllowSeekAndAutoplay() = verifyLoad(Charsets.UTF_8)

    @Test
    fun utf16SoapResponsesAllowSeekAndAutoplay() = verifyLoad(Charsets.UTF_16)

    @Test
    fun knownDurationIsSentInDidlLite() = verifyLoad(Charsets.UTF_8, durationMs = 180_000L)

    @Test
    fun unknownDurationOmitsDidlLiteDurationAttribute() = verifyLoad(Charsets.UTF_8, durationMs = 0L)

    @Test
    fun utf8InternalDoctypeIsRejected() = verifyDoctypeRejected(Charsets.UTF_8, external = false)

    @Test
    fun utf16InternalDoctypeIsRejected() = verifyDoctypeRejected(Charsets.UTF_16, external = false)

    @Test
    fun utf8ExternalDoctypeIsRejectedWithoutFetchingIt() = verifyDoctypeRejected(Charsets.UTF_8, external = true)

    @Test
    fun utf16ExternalDoctypeIsRejectedWithoutFetchingIt() = verifyDoctypeRejected(Charsets.UTF_16, external = true)

    @Test
    fun utf16ExternalGeneralEntityInNameIsRejectedWithoutFetchingIt() = verifyExternalEntityRejected(parameterEntity = false)

    @Test
    fun utf16ExternalParameterEntityIsRejectedWithoutFetchingIt() = verifyExternalEntityRejected(parameterEntity = true)

    @Test
    fun malformedDescriptorIsRejected() =
        runBlocking {
            Receiver().use { receiver ->
                receiver.descriptorBytes = "<root><device></root>".toByteArray()
                assertFails { fetchDlnaDescriptor(receiver.location) }
                assertEquals(0, receiver.externalRequests.get())
            }
        }

    @Test
    fun descriptorCannotInjectHeadersOrSendControlRequestsToAnotherHost() =
        runBlocking {
            Receiver().use { receiver ->
                for ((original, hostile) in listOf(
                    AV_TRANSPORT to "$AV_TRANSPORT&#13;&#10;X-Injected: 1",
                    "<controlURL>/transport<" to "<controlURL>http://localhost:${receiver.port}/transport<",
                )) {
                    receiver.descriptorBytes = descriptorBody().replace(original, hostile).toByteArray()
                    assertFails { fetchDlnaDescriptor(receiver.location) }
                }
            }
        }

    private fun verifyDescriptor(
        charset: Charset,
        namespaced: Boolean = true,
        sonos: Boolean = false,
    ) = runBlocking {
        Receiver(charset, namespaced, sonos).use { receiver ->
            // The selected real platform parser accepts this fixture without the production configuration.
            val raw =
                DocumentBuilderFactory
                    .newInstance()
                    .apply { isNamespaceAware = true }
                    .newDocumentBuilder()
                    .parse(ByteArrayInputStream(receiver.descriptorBytes))
            assertEquals("Sala & música", raw.getElementsByTagName("friendlyName").item(0).textContent)

            val descriptor = fetchDlnaDescriptor(receiver.location)
            assertEquals("uuid:550e8400-e29b-41d4-a716-446655440000", descriptor.id)
            assertEquals(if (sonos) "Quarto São Paulo" else "Sala & música", descriptor.name)
            assertEquals(sonos, descriptor.isSonos)
            assertEquals(AV_TRANSPORT, descriptor.avTransportType)
            assertEquals("${receiver.baseUrl}/transport", descriptor.avTransportUrl)
            assertEquals(RENDERING_CONTROL, descriptor.renderingControlType)
            assertEquals("${receiver.baseUrl}/volume", descriptor.renderingControlUrl)
        }
    }

    private fun verifyLoad(
        charset: Charset,
        durationMs: Long = 180_000L,
    ) = runBlocking {
        Receiver(charset, trackDuration = if (durationMs > 0L) "00:03:00" else "00:00:00").use { receiver ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val session = DlnaSession(scope, receiver.location)
            try {
                session.load("${receiver.baseUrl}/audio?a=1&b=2", media(durationMs), 42_000L, true, 0.9f, 7L)
                assertEquals(listOf("SetAVTransportURI", "Seek", "Play", "GetVolume"), receiver.actions.take(4))
                assertTrue(
                    receiver.requests
                        .single { it.first == "Seek" }
                        .second
                        .contains("<Target>00:00:42</Target>"),
                )
                val state = session.state.value
                assertTrue(state.connected)
                assertTrue(state.isPlaying)
                assertEquals(42_000L, state.positionMs)
                assertEquals(durationMs, state.durationMs)
                val didl = receiver.requests.single { it.first == "SetAVTransportURI" }.second
                if (durationMs > 0L) {
                    assertTrue(didl.contains("duration=&quot;00:03:00&quot;"))
                } else {
                    assertFalse(didl.contains("duration"))
                }
                assertEquals(0.25f, state.volume)
                assertEquals(7L, state.mediaGeneration)
            } finally {
                session.close()
                scope.cancel()
            }
        }
    }

    private fun verifyDoctypeRejected(
        charset: Charset,
        external: Boolean,
    ) = runBlocking {
        Receiver(charset).use { receiver ->
            val declaration =
                if (external) {
                    "<!DOCTYPE root SYSTEM \"${receiver.baseUrl}/external.dtd\">"
                } else {
                    "<!DOCTYPE root [<!ENTITY room \"Sala\">]>"
                }
            receiver.descriptorBytes =
                (xmlDeclaration(charset) + declaration + descriptorBody()).toByteArray(charset)
            assertFails { fetchDlnaDescriptor(receiver.location) }
            assertEquals(0, receiver.externalRequests.get())
        }
    }

    private fun verifyExternalEntityRejected(parameterEntity: Boolean) =
        runBlocking {
            Receiver(Charsets.UTF_16).use { receiver ->
                val declaration =
                    if (parameterEntity) {
                        "<!DOCTYPE root [<!ENTITY % definitions SYSTEM \"${receiver.baseUrl}/external.dtd\">%definitions;]>"
                    } else {
                        receiver.externalBody = "Injected room"
                        "<!DOCTYPE root [<!ENTITY room SYSTEM \"${receiver.baseUrl}/external.dtd\">]>"
                    }
                val body =
                    if (parameterEntity) {
                        descriptorBody()
                    } else {
                        descriptorBody().replace("Sala &amp; música", "&room;")
                    }
                receiver.descriptorBytes = (xmlDeclaration(Charsets.UTF_16) + declaration + body).toByteArray(Charsets.UTF_16)
                assertFails { fetchDlnaDescriptor(receiver.location) }
                assertEquals(0, receiver.externalRequests.get())
            }
        }

    private class Receiver(
        private val charset: Charset = Charsets.UTF_8,
        namespaced: Boolean = true,
        sonos: Boolean = false,
        private val trackDuration: String = "00:03:00",
        val id: String = "550e8400-e29b-41d4-a716-446655440000",
        val room: String = "Quarto São Paulo",
    ) : AutoCloseable {
        private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val port = server.address.port
        val baseUrl = "http://127.0.0.1:$port"
        val location = "$baseUrl/descriptor"
        val actions = CopyOnWriteArrayList<String>()
        val requests = CopyOnWriteArrayList<Pair<String, String>>()
        val externalRequests = AtomicInteger()
        val mediaUrl = "$baseUrl/audio"
        val device get() = CastDevice("dlna:uuid:$id", room, CastProtocol.SONOS, "127.0.0.1", port, location)

        /** HTTP status to fail an action with. */
        val failures = ConcurrentHashMap<String, Int>()

        @Volatile
        var trackUri = ""

        @Volatile
        var groupVolume = 40

        @Volatile
        var zoneGroupState = ""

        @Volatile
        var externalBody = "<!ELEMENT root ANY>"

        @Volatile
        var descriptorBytes = (xmlDeclaration(charset) + descriptorBody(namespaced, sonos, id, room)).toByteArray(charset)

        init {
            server.createContext("/") { exchange ->
                val action =
                    exchange.requestHeaders
                        .getFirst("SOAPACTION")
                        ?.substringAfter('#')
                        ?.trim('"')
                val request = exchange.requestBody.use { it.readBytes().toString(Charsets.UTF_8) }
                val response =
                    when {
                        exchange.requestURI.path == "/external.dtd" -> {
                            externalRequests.incrementAndGet()
                            externalBody.toByteArray()
                        }

                        action == null -> {
                            descriptorBytes
                        }

                        else -> {
                            actions += action
                            requests += action to request
                            if (action == "SetGroupVolume") {
                                groupVolume = request.substringAfter("<DesiredVolume>").substringBefore("<").toInt()
                            }
                            val fields =
                                when (action) {
                                    "GetZoneGroupState" -> {
                                        "<ZoneGroupState><![CDATA[$zoneGroupState]]></ZoneGroupState>"
                                    }

                                    "GetVolume" -> {
                                        "<CurrentVolume>25</CurrentVolume>"
                                    }

                                    "GetGroupVolume" -> {
                                        "<CurrentVolume>$groupVolume</CurrentVolume>"
                                    }

                                    "GetPositionInfo" -> {
                                        "<TrackURI>$trackUri</TrackURI>" +
                                            "<RelTime>00:00:42</RelTime><TrackDuration>$trackDuration</TrackDuration>"
                                    }

                                    "GetTransportInfo" -> {
                                        "<CurrentTransportState>PLAYING</CurrentTransportState>"
                                    }

                                    else -> {
                                        ""
                                    }
                                }
                            val service =
                                when (action) {
                                    "GetZoneGroupState" -> "urn:schemas-upnp-org:service:ZoneGroupTopology:1"
                                    "GetVolume" -> RENDERING_CONTROL
                                    else -> AV_TRANSPORT
                                }
                            (
                                xmlDeclaration(charset) +
                                    "<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" " +
                                    "s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\"><s:Body>" +
                                    "<u:${action}Response xmlns:u=\"$service\">$fields</u:${action}Response>" +
                                    "</s:Body></s:Envelope>"
                            ).toByteArray(charset)
                        }
                    }
                exchange.responseHeaders.add("Content-Type", "text/xml; charset=${charset.name()}")
                exchange.sendResponseHeaders(action?.let(failures::get) ?: 200, response.size.toLong())
                exchange.responseBody.use { it.write(response) }
                exchange.close()
            }
            server.start()
        }

        override fun close() = server.stop(0)
    }

    private companion object {
        const val AV_TRANSPORT = "urn:schemas-upnp-org:service:AVTransport:1"
        const val RENDERING_CONTROL = "urn:schemas-upnp-org:service:RenderingControl:1"

        const val GROUP_VOLUME_SERVICE =
            "<service><serviceType>urn:schemas-upnp-org:service:GroupRenderingControl:1</serviceType>" +
                "<controlURL>/groupvolume</controlURL></service>"

        fun xmlDeclaration(charset: Charset) = "<?xml version=\"1.0\" encoding=\"${charset.name()}\"?>"

        fun descriptorBody(
            namespaced: Boolean = true,
            sonos: Boolean = false,
            id: String = "550e8400-e29b-41d4-a716-446655440000",
            room: String = "Quarto São Paulo",
        ): String =
            """<root${if (namespaced) " xmlns=\"urn:schemas-upnp-org:device-1-0\"" else ""}>
                <specVersion><major>1</major><minor>0</minor></specVersion><device>
                <deviceType>urn:schemas-upnp-org:device:MediaRenderer:1</deviceType>
                <friendlyName>Sala &amp; música</friendlyName>
                <manufacturer>${if (sonos) "Sonos, Inc." else "DLNA Receiver"}</manufacturer>
                <modelName>XML regression receiver</modelName><UDN>uuid:$id</UDN>
                <roomName>$room</roomName>
                <serviceList><service><serviceType>$AV_TRANSPORT</serviceType>
                <serviceId>urn:upnp-org:serviceId:AVTransport</serviceId><SCPDURL>/avtransport.xml</SCPDURL>
                <controlURL>/transport</controlURL><eventSubURL>/transport/events</eventSubURL></service>
                <service><serviceType>$RENDERING_CONTROL</serviceType>
                <serviceId>urn:upnp-org:serviceId:RenderingControl</serviceId><SCPDURL>/renderingcontrol.xml</SCPDURL>
                <controlURL>/volume</controlURL><eventSubURL>/volume/events</eventSubURL></service>
                <service><serviceType>urn:schemas-upnp-org:service:ConnectionManager:1</serviceType>
                <serviceId>urn:upnp-org:serviceId:ConnectionManager</serviceId><SCPDURL>/connectionmanager.xml</SCPDURL>
                <controlURL>/connection</controlURL><eventSubURL>/connection/events</eventSubURL></service>
                ${if (sonos) GROUP_VOLUME_SERVICE else ""}</serviceList>
                </device></root>"""
    }
}
