/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.deviceconnect

import com.metrolist.shared.model.SongItem
import com.metrolist.shared.playback.MusicQueue
import com.metrolist.shared.playback.MusicQueueSnapshot
import com.metrolist.shared.settings.Settings
import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Assume.assumeNotNull
import java.io.IOException
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TestTimeSource
import com.russhwolf.settings.Settings as MultiplatformSettings

class DeviceConnectManagerIntegrationTest {
    @Test
    fun pitchSyncSurvivesTransfer() =
        runBlocking {
            val initial = playingState().copy(speed = 1.25f, pitch = 0.8f)
            val targetPort = MemoryPlaybackPort(initial)
            val controllerPort = MemoryPlaybackPort(DcLocalPlaybackState())
            val target = manager(Settings(MapSettings()), ::anonymousIdentity, LEFT_INFO)
            val controller = manager(Settings(MapSettings()), ::anonymousIdentity, RIGHT_INFO)
            try {
                target.remote.attach(targetPort)
                controller.remote.attach(controllerPort)
                pairAndAwaitPlaybackLink(target, controller)
                controller.remote.discoverPlayback()
                withTimeout(TEST_TIMEOUT_MS.milliseconds) { controllerPort.state.first { it.pitch == 0.8f } }
                assertTrue(controller.remote.intercept(DcPlaybackCommand(DcPlaybackAction.PITCH, pitch = 1.5f)))
                withTimeout(TEST_TIMEOUT_MS.milliseconds) { controllerPort.state.first { it.pitch == 1.5f } }
                withTimeout(TEST_TIMEOUT_MS.milliseconds) { targetPort.state.first { it.pitch == 1.5f } }
                assertEquals(1.25f, targetPort.state.value.speed)
                assertTrue(target.remote.intercept(DcPlaybackCommand(DcPlaybackAction.PITCH, pitch = 0.5f)))
                withTimeout(TEST_TIMEOUT_MS.milliseconds) { controllerPort.state.first { it.pitch == 0.5f } }
                controller.remote.transferTo(RIGHT_ID)
                withTimeout(TEST_TIMEOUT_MS.milliseconds) {
                    controllerPort.audioOutputEnabled.first { it }
                    controllerPort.state.first { it.playing && it.pitch == 0.5f }
                }
                assertEquals(1.25f, controllerPort.state.value.speed)
                assertTrue(target.isConnectedTo(RIGHT_ID))
                assertTrue(controller.isConnectedTo(LEFT_ID))
            } finally {
                release(target, controller)
            }
        }

    @Test
    fun signedPhonePairsByInviteAndReceiverFollowsPlaybackWithoutApproval() =
        runBlocking {
            val account = signedIdentity("phone")
            for (receiverIdentity in listOf(anonymousIdentity(), account.copy(secret = "second-login"))) {
                val phoneSettings = Settings(MapSettings())
                val receiverSettings = Settings(MapSettings())
                val phone = manager(phoneSettings, { account }, LEFT_INFO)
                val receiver = inviteReceiver(receiverSettings, { receiverIdentity })
                val initial = playingState()
                val output = MemoryPlaybackPort(DcLocalPlaybackState())
                try {
                    receiver.enable(null)
                    phone.remote.attach(MemoryPlaybackPort(initial))
                    receiver.remote.attach(output)
                    val payload = checkNotNull(receiver.createPairingInvite())
                    val invite = checkNotNull(DeviceConnectInvite.parse(payload))
                    connect(phone, receiver, invite = invite)
                    phone.awaitConnectedAndPaired(RIGHT_ID)
                    receiver.awaitConnectedAndPaired(LEFT_ID)
                    assertNull(receiver.pairingInvite.value)
                    withTimeout(TEST_TIMEOUT_MS.milliseconds) { output.state.first { it.queue == initial.queue } }
                    assertFalse(output.audioOutputEnabled.value)
                    val grant = checkNotNull(DevicePairStore(receiverSettings).find(LEFT_ID, receiverIdentity))
                    assertEquals(account.fingerprint, grant.invitePeerFingerprint)
                    assertFalse(grant.secret.contentEquals(invite.secret))
                    for (settings in listOf(phoneSettings, receiverSettings)) {
                        assertFalse(settings.deviceConnectPairedDevices.contains(invite.secret.toBase64()))
                    }
                } finally {
                    release(phone, receiver)
                }

                val restartedPhone = manager(phoneSettings, { account.copy(secret = "renewed") }, LEFT_INFO)
                val restartedReceiver = manager(receiverSettings, { receiverIdentity }, RIGHT_INFO)
                try {
                    // Either peer can initiate a saved reconnect.
                    connect(restartedReceiver, restartedPhone, expectedPeerId = LEFT_ID)
                    restartedPhone.awaitConnectedAndPaired(RIGHT_ID)
                    restartedReceiver.awaitConnectedAndPaired(LEFT_ID)
                } finally {
                    release(restartedPhone, restartedReceiver)
                }
                val otherPhone = manager(phoneSettings, { signedIdentity("other") }, LEFT_INFO)
                val originalReceiver = manager(receiverSettings, { receiverIdentity }, RIGHT_INFO)
                try {
                    connect(otherPhone, originalReceiver).awaitClosed()
                    assertEquals(emptyList(), otherPhone.state.value.pairedDevices)
                    assertEquals(emptyList(), originalReceiver.state.value.pairingRequests)
                } finally {
                    release(otherPhone, originalReceiver)
                }
            }
        }

    @Test
    fun onlyAValidInviteProofCanConsumeTheCurrentCodeOnce() =
        runBlocking {
            val clock = TestTimeSource()
            var identity = anonymousIdentity()
            val receiver = inviteReceiver(Settings(MapSettings()), { identity }, clock)

            suspend fun scan(
                payload: String,
                account: AccountIdentitySnapshot,
                accepted: Boolean = false,
            ) {
                val phone = manager(Settings(MapSettings()), { account }, LEFT_INFO)
                try {
                    val link = connect(phone, receiver, invite = checkNotNull(DeviceConnectInvite.parse(payload)))
                    if (accepted) {
                        phone.awaitConnectedAndPaired(RIGHT_ID)
                        receiver.awaitConnectedAndPaired(LEFT_ID)
                    } else {
                        link.awaitClosed()
                        assertEquals(emptyList(), phone.state.value.pairedDevices)
                        assertEquals(emptyList(), receiver.state.value.pairingRequests)
                    }
                } finally {
                    phone.release()
                    receiver.awaitSessionClosed(LEFT_ID)
                }
            }
            val account = signedIdentity("phone")
            try {
                receiver.enable(null)
                val old = checkNotNull(receiver.createPairingInvite())
                val current = checkNotNull(receiver.createPairingInvite())
                scan(old, account)
                scan(current, anonymousIdentity())
                scan(current, account.copy(resolved = false))
                assertTrue(receiver.pairingInvite.value == current)
                receiver.cancelPairingInvite()
                scan(current, account)
                val expired = checkNotNull(receiver.createPairingInvite())
                clock += DEVICE_CONNECT_PAIRING_TIMEOUT_MILLIS.milliseconds
                scan(expired, account)
                assertNull(receiver.pairingInvite.value)
                val revoked = checkNotNull(receiver.createPairingInvite())
                identity = signedIdentity("receiver")
                receiver.refreshPairingState()
                assertNull(receiver.pairingInvite.value)
                scan(revoked, identity)
                val valid = checkNotNull(receiver.createPairingInvite())
                scan(valid, account)
                assertEquals(emptyList(), receiver.state.value.pairedDevices)
                scan(valid, identity, accepted = true)
                scan(valid, identity)
                receiver.createPairingInvite()
                receiver.disable()
                assertNull(receiver.pairingInvite.value)
            } finally {
                receiver.release()
            }
        }

    @Test
    fun racingInvitesSaveOnlyOneAuthenticatedDirectEndpoint() =
        runBlocking {
            assumeNotNull(getLocalIpV4Address())
            val first = manager(Settings(MapSettings()), { signedIdentity("first") }, LEFT_INFO)
            val second = manager(Settings(MapSettings()), { signedIdentity("second") }, IMPOSTOR_INFO)
            val receiver = manager(Settings(MapSettings()), ::anonymousIdentity, RIGHT_INFO)
            try {
                receiver.enable(null)
                first.enable(null)
                second.enable(null)
                val payload = checkNotNull(receiver.createPairingInvite())
                assertFalse(receiver.pairWithInvite(payload))
                assertTrue(first.pairWithInvite(payload))
                assertTrue(second.pairWithInvite(payload))
                val results =
                    listOf(first, second).map { phone ->
                        phone.awaitState { state ->
                            state.directConnectionFailed ||
                                (state.isConnectedTo(RIGHT_ID) && state.pairedDevices.singleOrNull()?.directEndpoint != null)
                        }
                    }
                val accepted = results.single { it.isConnectedTo(RIGHT_ID) }
                val endpoint = accepted.pairedDevices.single().directEndpoint
                assertEquals(receiver.state.value.serverPort, endpoint?.port)
                assertTrue(results.single { it.directConnectionFailed }.pairedDevices.isEmpty())
                receiver.awaitConnectedAndPaired(accepted.localDeviceId)
                assertEquals(1, receiver.state.value.pairedDevices.size)
                assertNull(receiver.pairingInvite.value)
            } finally {
                release(first, second, receiver)
            }
        }

    @Test
    fun savedAddressReconnectsAfterRestartAndNeverPairsADifferentDevice() =
        runBlocking {
            val host = getLocalIpV4Address()
            assumeNotNull(host)
            val leftSettings = Settings(MapSettings())
            val left = manager(leftSettings, ::anonymousIdentity, LEFT_INFO)
            val right = manager(Settings(MapSettings()), ::anonymousIdentity, RIGHT_INFO)
            val reopened = manager(leftSettings, ::anonymousIdentity, LEFT_INFO)
            val impostorSettings = Settings(MapSettings())
            val impostor = manager(impostorSettings, ::anonymousIdentity, IMPOSTOR_INFO)
            try {
                left.enable(null)
                right.enable(null)
                assertTrue(left.state.value.discoveryFailed)
                assertTrue(
                    left.state.value.peers
                        .isEmpty(),
                )
                val port = right.state.value.serverPort
                left.connectDirect("$host:$port")
                val leftRequest = left.awaitPairingRequest(RIGHT_ID, requiresApproval = true)
                val rightRequest = right.awaitPairingRequest(LEFT_ID, requiresApproval = true)
                assertEquals(leftRequest.sas, rightRequest.sas)
                assertTrue(leftRequest.sas.matches(SAS_PATTERN))
                assertFalse(left.isConnectedTo(RIGHT_ID))
                assertEquals(
                    RIGHT_ID,
                    left.state.value.peers
                        .single()
                        .id,
                )
                left.approvePairing(leftRequest.requestId)
                right.approvePairing(rightRequest.requestId)
                left.awaitConnectedAndPaired(RIGHT_ID)
                right.awaitConnectedAndPaired(LEFT_ID)
                assertEquals(
                    listOf(RIGHT_ID),
                    left.state.value.peers
                        .map { it.id },
                )
                assertEquals(
                    "",
                    left.state.value.peers
                        .single()
                        .serviceName,
                )
                assertFalse(left.state.value.directConnectionFailed)

                left.disable()
                left.awaitState { !it.enabled && it.peers.isEmpty() }
                right.awaitState { !it.isConnectedTo(LEFT_ID) }
                reopened.enable(null)
                reopened.awaitConnectedAndPaired(RIGHT_ID)
                right.awaitConnectedAndPaired(LEFT_ID)
                assertTrue(
                    reopened.state.value.pairingRequests
                        .isEmpty(),
                )
                assertTrue(
                    right.state.value.pairingRequests
                        .isEmpty(),
                )

                reopened.disable()
                reopened.awaitState { !it.enabled && it.peers.isEmpty() }
                right.release()
                impostorSettings.deviceConnectServerPort = port
                impostor.enable(null)
                assertEquals(port, impostor.state.value.serverPort)
                reopened.enable(null)
                reopened.awaitState { state -> state.log.any { "invalid HELLO commitment" in it.message } }
                assertTrue(
                    reopened.state.value.pairingRequests
                        .isEmpty(),
                )
                assertTrue(
                    impostor.state.value.pairingRequests
                        .isEmpty(),
                )
                assertTrue(
                    impostor.state.value.pairedDevices
                        .isEmpty(),
                )
                assertEquals(
                    listOf(RIGHT_ID),
                    reopened.state.value.pairedDevices
                        .map { it.deviceId },
                )

                reopened.forget(RIGHT_ID)
                assertTrue(
                    reopened.state.value.pairedDevices
                        .none { it.deviceId == RIGHT_ID },
                )
                assertTrue(DevicePairStore(leftSettings).pairsFor(anonymousIdentity()).none { it.peerDeviceId == RIGHT_ID })
            } finally {
                release(left, right, reopened, impostor)
            }
        }

    @Test
    fun undiscoveredPeerRejectionStoresNoGrantAndReportsFailure() =
        runBlocking {
            val left = manager(Settings(MapSettings()), ::anonymousIdentity, LEFT_INFO)
            val right = manager(Settings(MapSettings()), ::anonymousIdentity, RIGHT_INFO)
            val link = MemoryLink(leftRemoteHost = "100.64.0.2", rightRemoteHost = "100.64.0.1")
            try {
                left.attachChannelForTest(link.left, isIncoming = false)
                right.attachChannelForTest(link.right, isIncoming = true)
                left.awaitPairingRequest(RIGHT_ID, requiresApproval = true)
                right.rejectPairing(right.awaitPairingRequest(LEFT_ID, requiresApproval = true).requestId)
                link.awaitClosed()
                left.awaitState { it.directConnectionFailed }
                assertTrue(
                    left.state.value.pairedDevices
                        .isEmpty(),
                )
                assertTrue(
                    right.state.value.pairedDevices
                        .isEmpty(),
                )
                assertFalse(left.isConnectedTo(RIGHT_ID))
            } finally {
                release(left, right)
            }
        }

    @Test
    fun undiscoveredPeersStillRejectDifferentAccounts() =
        runBlocking {
            val left = manager(Settings(MapSettings()), { signedIdentity("left-account") }, LEFT_INFO)
            val right = manager(Settings(MapSettings()), { signedIdentity("right-account") }, RIGHT_INFO)
            val link = MemoryLink()
            try {
                left.attachChannelForTest(link.left, isIncoming = false)
                right.attachChannelForTest(link.right, isIncoming = true)
                link.awaitClosed()
                left.awaitState { it.directConnectionFailed }
                assertTrue(
                    left.state.value.pairedDevices
                        .isEmpty(),
                )
                assertTrue(
                    right.state.value.pairedDevices
                        .isEmpty(),
                )
                assertTrue(
                    left.state.value.pairingRequests
                        .isEmpty(),
                )
            } finally {
                release(left, right)
            }
        }

    @Test
    fun discoveryCannotReplaceALiveAuthenticatedEndpoint() =
        runBlocking {
            val left = manager(Settings(MapSettings()), ::anonymousIdentity, LEFT_INFO)
            val right = manager(Settings(MapSettings()), ::anonymousIdentity, RIGHT_INFO)
            val link = MemoryLink(leftRemoteHost = "192.168.1.2", rightRemoteHost = "192.168.1.3")
            try {
                connect(left, right, link)
                left.approvePairing(left.awaitPairingRequest(RIGHT_ID, requiresApproval = true).requestId)
                right.approvePairing(right.awaitPairingRequest(LEFT_ID, requiresApproval = true).requestId)
                left.awaitConnectedAndPaired(RIGHT_ID)
                right.awaitConnectedAndPaired(LEFT_ID)
                val authenticated =
                    left.state.value.peers
                        .single { it.id == RIGHT_ID }
                left.reportDiscoveredDeviceForTest(DiscoveredDevice("spoof", RIGHT_ID, "Spoof", "192.168.1.99", 4567))
                assertEquals(
                    authenticated.host,
                    left.state.value.peers
                        .single { it.id == RIGHT_ID }
                        .host,
                )
                assertEquals(
                    authenticated.port,
                    left.state.value.peers
                        .single { it.id == RIGHT_ID }
                        .port,
                )
                link.left.close()
                left.awaitState { !it.isConnectedTo(RIGHT_ID) }
                assertEquals(
                    authenticated.host,
                    left.state.value.peers
                        .single { it.id == RIGHT_ID }
                        .host,
                )
            } finally {
                release(left, right)
            }
        }

    @Test
    fun pairingApprovalUsesElapsedTimeRatherThanDisplayedEpochDeadline() =
        runBlocking {
            val clock = TestTimeSource()
            val left = DeviceConnectManager(Settings(MapSettings()), ::anonymousIdentity, { LEFT_INFO }, pairingTimeSource = clock)
            val right = manager(Settings(MapSettings()), ::anonymousIdentity, RIGHT_INFO)
            try {
                val link = connect(left, right)
                val request = left.awaitPairingRequest(RIGHT_ID, requiresApproval = true)
                clock += DEVICE_CONNECT_PAIRING_TIMEOUT_MILLIS.milliseconds
                left.approvePairing(request.requestId)
                link.awaitClosed()
                assertFalse(left.isConnectedTo(RIGHT_ID))
                assertTrue(
                    left.state.value.pairedDevices
                        .isEmpty(),
                )
            } finally {
                release(left, right)
            }
        }

    @Test
    fun disablingDeviceConnectDisconnectsPairedPeersWithoutForgettingThem() =
        runBlocking {
            val settings = Settings(MapSettings())
            val left = manager(settings, ::anonymousIdentity, LEFT_INFO)
            val right = manager(Settings(MapSettings()), ::anonymousIdentity, RIGHT_INFO)
            try {
                val link = pairAndAwaitPlaybackLink(left, right)
                val pairs = settings.deviceConnectPairedDevices
                assertTrue(pairs.isNotBlank())

                assertFalse(settings.devtoolsUnlocked)
                settings.setDevtoolsEnabled(true)
                settings.setDevtoolsEnabled(false)
                assertTrue(left.isConnectedTo(RIGHT_ID))
                assertTrue(left.sendPlayback(RIGHT_ID, DcSyncMessage(DcSyncMessageType.ERROR, error = DcSyncError.UNAVAILABLE)))

                left.disable()
                link.awaitClosed()
                assertEquals(pairs, settings.deviceConnectPairedDevices)
                assertFalse(left.sendPlayback(RIGHT_ID, DcSyncMessage(DcSyncMessageType.ERROR, error = DcSyncError.UNAVAILABLE)))
                assertFalse(left.remote.isActive)
            } finally {
                release(left, right)
            }
        }

    @Test
    fun playbackSendReturnsWhilePeerWorkerIsBlockedAndShutdownCancelsWorker() =
        runBlocking {
            val left = manager(Settings(MapSettings()), ::anonymousIdentity, LEFT_INFO)
            val right = manager(Settings(MapSettings()), ::anonymousIdentity, RIGHT_INFO)
            val link = MemoryLink()
            val rightChannel = PlaybackSendChannel(link.right)
            val started = CompletableDeferred<Unit>()
            val gate = CompletableDeferred<Unit>()
            val returned = CompletableDeferred<Boolean>()
            try {
                left.attachChannelForTest(link.left, isIncoming = false, expectedPeerId = RIGHT_ID)
                right.attachChannelForTest(rightChannel, isIncoming = true)
                val leftRequest = left.awaitPairingRequest(RIGHT_ID, requiresApproval = true)
                val rightRequest = right.awaitPairingRequest(LEFT_ID, requiresApproval = true)
                left.approvePairing(leftRequest.requestId)
                right.approvePairing(rightRequest.requestId)
                left.awaitConnectedAndPaired(RIGHT_ID)
                right.awaitConnectedAndPaired(LEFT_ID)
                val message = DcSyncMessage(DcSyncMessageType.ERROR, error = DcSyncError.UNAVAILABLE)
                link.awaitProcessed { right.sendPlayback(LEFT_ID, message) }
                rightChannel.beforePlaybackSend = {
                    started.complete(Unit)
                    gate.await()
                }
                val sending =
                    launch(CoroutineName("cancelled-playback-caller")) {
                        returned.complete(right.sendPlayback(LEFT_ID, message))
                    }
                withTimeout(TEST_TIMEOUT_MS.milliseconds) { started.await() }
                withTimeout(TEST_TIMEOUT_MS.milliseconds) { sending.join() }
                assertTrue(returned.await())
                assertTrue(currentCoroutineContext().isActive)
                withTimeout(TEST_TIMEOUT_MS.milliseconds) { right.release() }
                link.awaitClosed()
            } finally {
                gate.complete(Unit)
                release(left, right)
            }
        }

    @Test
    fun playbackIsGatedUntilPairingAndUsesBoundedEncryptedBatchesWithoutFrameLogs() =
        runBlocking {
            var leftInfo = LEFT_INFO
            val left =
                DeviceConnectManager(
                    settings = Settings(MapSettings()),
                    identityProvider = ::anonymousIdentity,
                    localInfoProvider = { leftInfo },
                )
            val right = manager(Settings(MapSettings()), ::anonymousIdentity, RIGHT_INFO)
            val link = MemoryLink()
            try {
                connect(left, right, link)
                val leftRequest = left.awaitPairingRequest(RIGHT_ID, requiresApproval = true)
                val rightRequest = right.awaitPairingRequest(LEFT_ID, requiresApproval = true)
                val message = DcSyncMessage(DcSyncMessageType.ERROR, error = DcSyncError.INVALID_MESSAGE)
                assertFalse(left.sendPlayback(RIGHT_ID, message))
                assertFalse(right.sendPlayback(LEFT_ID, message))
                assertTrue(link.sentFrames.none { it.type == DcMessageTypes.PLAYBACK })

                left.approvePairing(leftRequest.requestId)
                right.approvePairing(rightRequest.requestId)
                left.awaitConnectedAndPaired(RIGHT_ID)
                right.awaitConnectedAndPaired(LEFT_ID)
                link.awaitProcessed { left.sendPlayback(RIGHT_ID, message) }
                val largeMessage = message.copy(queueStateId = "x".repeat(100_000))
                val firstSend = async { left.sendPlayback(RIGHT_ID, largeMessage) }
                val secondSend = async { left.sendPlayback(RIGHT_ID, largeMessage) }
                assertTrue(firstSend.await())
                assertTrue(secondSend.await())
                link.awaitProcessed { link.sentFrames.count { it.type == DcMessageTypes.PLAYBACK } >= 11 }
                leftInfo = LEFT_INFO.copy(deviceName = "After playback batches")
                left.updateDeviceName(leftInfo.deviceName)
                right.awaitState { state ->
                    state.peers.any { it.id == LEFT_ID && it.name == leftInfo.deviceName }
                }
                assertTrue(link.sentFrames.count { it.type == DcMessageTypes.PLAYBACK } >= 11)
                for (manager in listOf(left, right)) {
                    assertFalse(
                        manager.state.value.log
                            .any { it.message.contains("playback (enc") },
                    )
                }
                assertTrue(right.isConnectedTo(LEFT_ID))
                assertTrue(link.sentFrames.filter { it.type == DcMessageTypes.PLAYBACK }.all { it.encrypted && it.seq > 0L })
                assertTrue(link.sentFrameSizes.all { it <= DEVICE_CONNECT_MAX_FRAME_BYTES })
                assertFalse(
                    right.state.value.log
                        .any { it.message.contains("invalid playback assembly") },
                )

                link.left.close()
                link.awaitClosed()
                left.awaitState { !it.isConnectedTo(RIGHT_ID) }
                assertFalse(left.sendPlayback(RIGHT_ID, message))
            } finally {
                release(left, right)
            }
        }

    @Test
    fun olderPlaybackVersionPeerStaysPairedButNeverReceivesCurrentPlaybackFrames() =
        runBlocking {
            val left = manager(Settings(MapSettings()), ::anonymousIdentity, LEFT_INFO)
            val right =
                DeviceConnectManager(
                    settings = Settings(MapSettings()),
                    identityProvider = ::anonymousIdentity,
                    localInfoProvider = { RIGHT_INFO },
                    advertisedPlaybackVersion = 3,
                )
            try {
                val link = connect(left, right)
                val leftRequest = left.awaitPairingRequest(RIGHT_ID, requiresApproval = true)
                val rightRequest = right.awaitPairingRequest(LEFT_ID, requiresApproval = true)
                left.approvePairing(leftRequest.requestId)
                right.approvePairing(rightRequest.requestId)
                left.awaitConnectedAndPaired(RIGHT_ID)
                right.awaitConnectedAndPaired(LEFT_ID)
                left.awaitState { it.log.any { entry -> entry.message.contains("← device_info") } }
                right.awaitState { it.log.any { entry -> entry.message.contains("← device_info") } }
                assertFalse(left.sendPlayback(RIGHT_ID, DcSyncMessage(DcSyncMessageType.ATTACH)))
                assertFalse(right.sendPlayback(LEFT_ID, DcSyncMessage(DcSyncMessageType.ATTACH)))
                assertTrue(link.sentFrames.none { it.type == DcMessageTypes.PLAYBACK })
                assertTrue(left.isConnectedTo(RIGHT_ID))
                assertTrue(right.isConnectedTo(LEFT_ID))
            } finally {
                release(left, right)
            }
        }

    @Test
    fun playbackSendRechecksCurrentAccountIdentity() =
        runBlocking {
            var leftIdentity = anonymousIdentity()
            val left = manager(Settings(MapSettings()), { leftIdentity }, LEFT_INFO)
            val right = manager(Settings(MapSettings()), ::anonymousIdentity, RIGHT_INFO)
            try {
                val link = connect(left, right)
                val leftRequest = left.awaitPairingRequest(RIGHT_ID, requiresApproval = true)
                val rightRequest = right.awaitPairingRequest(LEFT_ID, requiresApproval = true)
                left.approvePairing(leftRequest.requestId)
                right.approvePairing(rightRequest.requestId)
                left.awaitConnectedAndPaired(RIGHT_ID)
                right.awaitConnectedAndPaired(LEFT_ID)
                val message = DcSyncMessage(DcSyncMessageType.ERROR, error = DcSyncError.INVALID_MESSAGE)
                link.awaitProcessed { left.sendPlayback(RIGHT_ID, message) }
                leftIdentity = signedIdentity("changed-account")
                assertFalse(left.sendPlayback(RIGHT_ID, message))
                link.awaitClosed()
            } finally {
                release(left, right)
            }
        }

    @Test
    fun helloBeforeCommitmentIsRejected() =
        runBlocking {
            val settings = Settings(MapSettings())
            val manager = manager(settings, ::anonymousIdentity, RIGHT_INFO)
            val channel = ProbeChannel()
            try {
                manager.attachChannelForTest(channel, isIncoming = true)
                assertEquals(DcMessageTypes.HELLO_COMMIT, channel.nextOutgoing().type)

                val key = DeviceCrypto.generateEcKeyPair()
                channel.inject(
                    DcWire(
                        type = DcMessageTypes.HELLO,
                        payload =
                            DcJson.encodeToString(
                                HelloPayload(
                                    version = DEVICE_CONNECT_PROTOCOL_VERSION,
                                    role = DeviceConnectRole.INITIATOR.wireName,
                                    deviceId = LEFT_ID,
                                    nonce = ByteArray(DEVICE_CONNECT_HELLO_NONCE_BYTES).toBase64(),
                                    publicKey = key.publicKeyUncompressed.toBase64(),
                                ),
                            ),
                        version = DEVICE_CONNECT_PROTOCOL_VERSION,
                    ),
                )

                channel.awaitClosed()
                assertTrue(
                    manager.state.value.pairingRequests
                        .isEmpty(),
                )
                assertTrue(DevicePairStore(settings).pairsFor(anonymousIdentity()).isEmpty())
            } finally {
                release(manager)
            }
        }

    @Test
    fun tamperedHelloRevealIsRejected() =
        runBlocking {
            val settings = Settings(MapSettings())
            val manager = manager(settings, ::anonymousIdentity, RIGHT_INFO)
            val channel = ProbeChannel()
            try {
                manager.attachChannelForTest(channel, isIncoming = true)
                assertEquals(DcMessageTypes.HELLO_COMMIT, channel.nextOutgoing().type)

                val key = DeviceCrypto.generateEcKeyPair()
                val material =
                    DeviceConnectHelloMaterial(
                        role = DeviceConnectRole.INITIATOR,
                        deviceId = LEFT_ID,
                        nonce = ByteArray(DEVICE_CONNECT_HELLO_NONCE_BYTES) { 1 },
                        publicKey = key.publicKeyUncompressed,
                    )
                channel.inject(
                    DcWire(
                        type = DcMessageTypes.HELLO_COMMIT,
                        payload =
                            DcJson.encodeToString(
                                HelloCommitPayload(
                                    version = DEVICE_CONNECT_PROTOCOL_VERSION,
                                    role = material.role.wireName,
                                    deviceId = material.deviceId,
                                    commitment = deviceConnectHelloCommitment(material).toBase64(),
                                ),
                            ),
                        version = DEVICE_CONNECT_PROTOCOL_VERSION,
                    ),
                )
                assertEquals(DcMessageTypes.HELLO, channel.nextOutgoing().type)

                channel.inject(
                    DcWire(
                        type = DcMessageTypes.HELLO,
                        payload =
                            DcJson.encodeToString(
                                HelloPayload(
                                    version = DEVICE_CONNECT_PROTOCOL_VERSION,
                                    role = material.role.wireName,
                                    deviceId = material.deviceId,
                                    nonce = ByteArray(DEVICE_CONNECT_HELLO_NONCE_BYTES) { 2 }.toBase64(),
                                    publicKey = material.publicKey.toBase64(),
                                ),
                            ),
                        version = DEVICE_CONNECT_PROTOCOL_VERSION,
                    ),
                )

                channel.awaitClosed()
                assertTrue(
                    manager.state.value.pairingRequests
                        .isEmpty(),
                )
                assertTrue(DevicePairStore(settings).pairsFor(anonymousIdentity()).isEmpty())
            } finally {
                release(manager)
            }
        }

    @Test
    fun reflectedHelloCommitmentIsRejected() =
        runBlocking {
            val manager = manager(Settings(MapSettings()), ::anonymousIdentity, RIGHT_INFO)
            val channel = ProbeChannel()
            try {
                manager.attachChannelForTest(channel, isIncoming = true)
                val localCommit = channel.nextOutgoing()
                assertEquals(DcMessageTypes.HELLO_COMMIT, localCommit.type)

                channel.inject(localCommit)

                channel.awaitClosed()
                assertTrue(
                    manager.state.value.pairingRequests
                        .isEmpty(),
                )
            } finally {
                release(manager)
            }
        }

    @Test
    fun failedConnectionDropsOnlyTheAttemptedEndpoint() {
        val attempted =
            DeviceConnectManager.PeerDevice(
                id = RIGHT_ID,
                name = "Right",
                host = "192.0.2.1",
                port = 40_000,
                state = DeviceConnectManager.PeerState.CONNECTING,
                serviceName = "old-service",
            )
        assertEquals(
            null,
            peerAfterFailedDeviceConnectAttempt(
                attempted,
                attempted.host,
                attempted.port,
                attempted.serviceName,
            ),
        )

        val rediscovered = attempted.copy(serviceName = "new-service")
        assertEquals(
            rediscovered.copy(state = DeviceConnectManager.PeerState.DISCOVERED),
            peerAfterFailedDeviceConnectAttempt(
                rediscovered,
                attempted.host,
                attempted.port,
                attempted.serviceName,
            ),
        )

        val connected = attempted.copy(state = DeviceConnectManager.PeerState.CONNECTED)
        assertEquals(
            connected,
            peerAfterFailedDeviceConnectAttempt(
                connected,
                attempted.host,
                attempted.port,
                attempted.serviceName,
            ),
        )

        assertEquals(
            attempted.copy(state = DeviceConnectManager.PeerState.ERROR),
            peerAfterFailedDeviceConnectAttempt(
                attempted,
                attempted.host,
                attempted.port,
                attempted.serviceName,
                DeviceConnectManager.PeerState.ERROR,
            ),
        )
    }

    @Test
    fun delayedLossDoesNotRemoveARediscoveredOrConnectedEndpoint() {
        val old = DiscoveredDevice("old", RIGHT_ID, "", "192.0.2.1", 40_000)
        val discovered =
            DeviceConnectManager.PeerDevice(
                id = RIGHT_ID,
                name = "Right",
                host = old.host,
                port = old.port,
                state = DeviceConnectManager.PeerState.DISCOVERED,
                serviceName = old.serviceName,
            )

        assertEquals(null, peerAfterLostDeviceConnectEndpoint(discovered, old))
        assertEquals(
            discovered.copy(serviceName = "new"),
            peerAfterLostDeviceConnectEndpoint(discovered.copy(serviceName = "new"), old),
        )
        assertEquals(
            discovered.copy(port = 40_001),
            peerAfterLostDeviceConnectEndpoint(discovered.copy(port = 40_001), old),
        )
        val lostWhileConnected =
            peerAfterLostDeviceConnectEndpoint(
                discovered.copy(state = DeviceConnectManager.PeerState.CONNECTED),
                old,
            )
        assertEquals(
            discovered.copy(state = DeviceConnectManager.PeerState.CONNECTED, serviceName = ""),
            lostWhileConnected,
        )
        assertFalse(hasAvailableDeviceConnectEndpoint(requireNotNull(lostWhileConnected)))
        assertTrue(hasAvailableDeviceConnectEndpoint(discovered.copy(serviceName = "new")))

        assertEquals(
            null,
            peerAfterFailedDeviceConnectAttempt(
                discovered.copy(state = DeviceConnectManager.PeerState.CONNECTING, serviceName = ""),
                old.host,
                old.port,
                old.serviceName,
            ),
        )
    }

    @Test
    fun discoveryRestartDropsMissingPeerWithoutDisconnectingLivePeer() =
        runBlocking {
            val settings = Settings(MapSettings())
            val left =
                DeviceConnectManager(
                    settings = settings,
                    identityProvider = ::anonymousIdentity,
                    localInfoProvider = {
                        LEFT_INFO.copy(
                            deviceName = settings.deviceConnectDeviceName.ifBlank { LEFT_INFO.deviceName },
                        )
                    },
                )
            val right = manager(Settings(MapSettings()), ::anonymousIdentity, RIGHT_INFO)
            val link = MemoryLink()
            try {
                left.enable(Unit)
                connect(left, right, link)
                left.approvePairing(left.awaitPairingRequest(RIGHT_ID, requiresApproval = true).requestId)
                right.approvePairing(right.awaitPairingRequest(LEFT_ID, requiresApproval = true).requestId)
                left.awaitConnectedAndPaired(RIGHT_ID)
                right.awaitConnectedAndPaired(LEFT_ID)

                val missing =
                    DiscoveredDevice(
                        serviceName = "missing-service",
                        deviceId = "missing-device",
                        deviceName = "Missing",
                        host = "192.168.2.1",
                        port = 40_000,
                    )
                left.reportDiscoveredDeviceForTest(missing)
                left.awaitState { state -> state.peers.any { it.id == missing.deviceId } }

                left.updateDeviceName("Renamed")

                val state =
                    left.awaitState { state ->
                        state.localDeviceName == "Renamed" &&
                            state.peers.none { it.id == missing.deviceId } &&
                            state.isConnectedTo(RIGHT_ID)
                    }
                val connected = state.peers.single { it.id == RIGHT_ID }
                assertEquals(DeviceConnectManager.PeerState.CONNECTED, connected.state)
                assertTrue(connected.serviceName.isBlank())
                assertTrue(right.isConnectedTo(LEFT_ID))
                assertFalse(link.isClosed)
            } finally {
                release(left, right)
            }
        }

    @Test
    fun simultaneousDuplicateConnectionsKeepOneLiveLink() {
        runBlocking {
            val left = manager(Settings(MapSettings()), ::anonymousIdentity, LEFT_INFO)
            val right = manager(Settings(MapSettings()), ::anonymousIdentity, RIGHT_INFO)
            try {
                val original = connect(left, right)
                left.approvePairing(left.awaitPairingRequest(RIGHT_ID, requiresApproval = true).requestId)
                right.approvePairing(right.awaitPairingRequest(LEFT_ID, requiresApproval = true).requestId)
                left.awaitConnectedAndPaired(RIGHT_ID)
                right.awaitConnectedAndPaired(LEFT_ID)
                val links =
                    listOf(
                        original,
                        connect(right, left, expectedPeerId = LEFT_ID),
                        connect(left, right),
                        connect(right, left, expectedPeerId = LEFT_ID),
                    )
                withTimeout(TEST_TIMEOUT_MS.milliseconds) {
                    combine(links.map { it.closedState }) { closed -> closed.count { !it } }.first { it == 1 }
                }
                left.awaitConnectedAndPaired(RIGHT_ID)
                right.awaitConnectedAndPaired(LEFT_ID)
                left.forget(RIGHT_ID)
                links.forEach { it.awaitClosed() }
                right.awaitState { !it.isConnectedTo(LEFT_ID) }
            } finally {
                release(left, right)
            }
        }
    }

    @Test
    fun anonymousPairingRequiresBothApprovalsReconnectsAndForgetRequiresPairingAgain() =
        runBlocking {
            val leftSettings = Settings(MapSettings())
            val rightSettings = Settings(MapSettings())
            val identity = anonymousIdentity()

            val firstLeft = manager(leftSettings, { identity }, LEFT_INFO)
            val firstRight = manager(rightSettings, { identity }, RIGHT_INFO)
            try {
                connect(firstLeft, firstRight)
                val leftRequest = firstLeft.awaitPairingRequest(RIGHT_ID, requiresApproval = true)
                val rightRequest = firstRight.awaitPairingRequest(LEFT_ID, requiresApproval = true)

                assertTrue(leftRequest.sas.matches(SAS_PATTERN))
                assertEquals(leftRequest.sas, rightRequest.sas)

                firstLeft.approvePairing(leftRequest.requestId)
                firstLeft.awaitPairingRequest(RIGHT_ID, requiresApproval = false)
                assertFalse(firstLeft.isConnectedTo(RIGHT_ID))
                assertFalse(firstRight.isConnectedTo(LEFT_ID))

                firstRight.approvePairing(rightRequest.requestId)
                firstLeft.awaitConnectedAndPaired(RIGHT_ID)
                firstRight.awaitConnectedAndPaired(LEFT_ID)
                firstLeft.awaitState { state ->
                    state.localDeviceType == DeviceConnectDeviceType.DESKTOP &&
                        state.peers.any {
                            it.id == RIGHT_ID && it.deviceType == DeviceConnectDeviceType.ANDROID_PHONE
                        } &&
                        state.pairedDevices.any {
                            it.deviceId == RIGHT_ID && it.deviceType == DeviceConnectDeviceType.ANDROID_PHONE
                        }
                }
                firstRight.awaitState { state ->
                    state.peers.any {
                        it.id == LEFT_ID && it.deviceType == DeviceConnectDeviceType.DESKTOP
                    }
                }
            } finally {
                release(firstLeft, firstRight)
            }

            val restoredLeft = manager(leftSettings, { identity }, LEFT_INFO)
            val restoredRight = manager(rightSettings, { identity }, RIGHT_INFO)
            try {
                assertEquals(
                    DeviceConnectDeviceType.ANDROID_PHONE,
                    restoredLeft.state.value.pairedDevices
                        .single { it.deviceId == RIGHT_ID }
                        .deviceType,
                )
                assertEquals(
                    DeviceConnectDeviceType.DESKTOP,
                    restoredRight.state.value.pairedDevices
                        .single { it.deviceId == LEFT_ID }
                        .deviceType,
                )
                val reconnect = connect(restoredLeft, restoredRight)
                restoredLeft.awaitConnectedAndPaired(RIGHT_ID)
                restoredRight.awaitConnectedAndPaired(LEFT_ID)
                assertTrue(
                    restoredLeft.state.value.pairingRequests
                        .isEmpty(),
                )
                assertTrue(
                    restoredRight.state.value.pairingRequests
                        .isEmpty(),
                )

                restoredLeft.forget(RIGHT_ID)
                reconnect.awaitClosed()
                restoredLeft.awaitState { state ->
                    state.pairedDevices.none { it.deviceId == RIGHT_ID } && !state.isConnectedTo(RIGHT_ID)
                }
                restoredRight.awaitState { state -> !state.isConnectedTo(LEFT_ID) }

                connect(restoredLeft, restoredRight)
                val leftRequest = restoredLeft.awaitPairingRequest(RIGHT_ID, requiresApproval = true)
                val rightRequest = restoredRight.awaitPairingRequest(LEFT_ID, requiresApproval = true)
                assertEquals(leftRequest.sas, rightRequest.sas)
            } finally {
                release(restoredLeft, restoredRight)
            }
        }

    @Test
    fun forgetWinsAgainstAnInFlightPairingApproval() =
        runBlocking {
            val identity = anonymousIdentity()
            val leftSettings = Settings(MapSettings())
            val left = manager(leftSettings, { identity }, LEFT_INFO)
            val right = manager(Settings(MapSettings()), { identity }, RIGHT_INFO)
            val link = MemoryLink(gateLeftPairApprovalAfterSend = true)
            try {
                connect(left, right, link)
                val leftRequest = left.awaitPairingRequest(RIGHT_ID, requiresApproval = true)
                val rightRequest = right.awaitPairingRequest(LEFT_ID, requiresApproval = true)

                right.approvePairing(rightRequest.requestId)
                left.awaitState { state ->
                    state.log.any { it.message.contains("peer pairing approval verified") }
                }
                left.approvePairing(leftRequest.requestId)
                link.awaitLeftPairApprovalBlocked()

                val forgetJob = async { left.forget(RIGHT_ID) }
                link.awaitClosed()
                link.releaseLeftPairApproval()
                left.awaitState { state ->
                    state.log.any { it.message.contains("pairing commit skipped because the session is closing") }
                }
                forgetJob.await()

                assertTrue(DevicePairStore(leftSettings).pairsFor(identity).isEmpty())
                assertTrue(
                    left.state.value.pairedDevices
                        .none { it.deviceId == RIGHT_ID },
                )
            } finally {
                link.releaseLeftPairApproval()
                release(left, right)
            }
        }

    @Test
    fun approvalTargetsOnlyTheCurrentPendingConnection() =
        runBlocking {
            val left = manager(Settings(MapSettings()), { anonymousIdentity() }, LEFT_INFO)
            val right = manager(Settings(MapSettings()), { anonymousIdentity() }, RIGHT_INFO)
            try {
                val firstLink = connect(left, right)
                val staleRequest = left.awaitPairingRequest(RIGHT_ID, requiresApproval = true)
                firstLink.left.close()
                firstLink.awaitClosed()
                left.awaitState { it.pairingRequests.isEmpty() }
                right.awaitState { it.pairingRequests.isEmpty() }
                left.awaitSessionClosed(RIGHT_ID)
                right.awaitSessionClosed(LEFT_ID)

                connect(left, right)
                val currentRequest = left.awaitPairingRequest(RIGHT_ID, requiresApproval = true)
                val peerRequest = right.awaitPairingRequest(LEFT_ID, requiresApproval = true)
                assertNotEquals(staleRequest.requestId, currentRequest.requestId)
                left.approvePairing(staleRequest.requestId)
                right.approvePairing(peerRequest.requestId)
                right.awaitPairingRequest(LEFT_ID, requiresApproval = false)
                assertTrue(
                    left.state.value.pairingRequests
                        .single()
                        .requiresApproval,
                )
                assertFalse(left.isConnectedTo(RIGHT_ID))
                left.approvePairing(currentRequest.requestId)
                left.awaitConnectedAndPaired(RIGHT_ID)
                right.awaitConnectedAndPaired(LEFT_ID)
            } finally {
                release(left, right)
            }
        }

    @Test
    fun anonymousRejectionStoresNoGrant() =
        runBlocking {
            val identity = anonymousIdentity()
            val leftSettings = Settings(MapSettings())
            val rightSettings = Settings(MapSettings())
            val left = manager(leftSettings, { identity }, LEFT_INFO)
            val right = manager(rightSettings, { identity }, RIGHT_INFO)
            try {
                val link = connect(left, right)
                left.awaitPairingRequest(RIGHT_ID, requiresApproval = true)
                val request = right.awaitPairingRequest(LEFT_ID, requiresApproval = true)

                right.rejectPairing(request.requestId)
                link.awaitClosed()
                left.awaitState { it.pairingRequests.isEmpty() }
                right.awaitState { it.pairingRequests.isEmpty() }

                assertTrue(DevicePairStore(leftSettings).pairsFor(identity).isEmpty())
                assertTrue(DevicePairStore(rightSettings).pairsFor(identity).isEmpty())
                assertFalse(left.isConnectedTo(RIGHT_ID))
                assertFalse(right.isConnectedTo(LEFT_ID))
            } finally {
                release(left, right)
            }
        }

    @Test
    fun reconnectRechecksGrantAfterIdentity() =
        runBlocking {
            val identity = anonymousIdentity()
            val leftSettings = Settings(MapSettings())
            val rightSettings = Settings(MapSettings())
            val firstLeft = manager(leftSettings, { identity }, LEFT_INFO)
            val firstRight = manager(rightSettings, { identity }, RIGHT_INFO)
            try {
                connect(firstLeft, firstRight)
                val leftRequest = firstLeft.awaitPairingRequest(RIGHT_ID, requiresApproval = true)
                val rightRequest = firstRight.awaitPairingRequest(LEFT_ID, requiresApproval = true)
                firstLeft.approvePairing(leftRequest.requestId)
                firstRight.approvePairing(rightRequest.requestId)
                firstLeft.awaitConnectedAndPaired(RIGHT_ID)
                firstRight.awaitConnectedAndPaired(LEFT_ID)
            } finally {
                release(firstLeft, firstRight)
            }

            val restoredLeft = manager(leftSettings, { identity }, LEFT_INFO)
            val restoredRight = manager(rightSettings, { identity }, RIGHT_INFO)
            val gatedLink = MemoryLink(gateRightPairProof = true)
            try {
                connect(restoredLeft, restoredRight, gatedLink)
                gatedLink.awaitRightPairProofBlocked()

                DevicePairStore(leftSettings).forget(RIGHT_ID, identity)
                gatedLink.releaseRightPairProof()

                gatedLink.awaitClosed()
                restoredLeft.awaitState { !it.isConnectedTo(RIGHT_ID) }
                assertTrue(DevicePairStore(leftSettings).pairsFor(identity).none { it.peerDeviceId == RIGHT_ID })
            } finally {
                gatedLink.releaseRightPairProof()
                release(restoredLeft, restoredRight)
            }
        }

    @Test
    fun independentSameAccountLoginsRequireMutualCodeApprovalThenReconnectWithPairSecrets() =
        runBlocking {
            val leftSettings = Settings(MapSettings())
            val rightSettings = Settings(MapSettings())
            val leftIdentity = AccountIdentitySnapshot("login-a", "same-account", anonymous = false, resolved = true)
            val rightIdentity = leftIdentity.copy(secret = "login-b")
            val left = manager(leftSettings, { leftIdentity }, LEFT_INFO)
            val right = manager(rightSettings, { rightIdentity }, RIGHT_INFO)
            try {
                val link = connect(left, right)
                val leftRequest = left.awaitPairingRequest(RIGHT_ID, requiresApproval = true)
                val rightRequest = right.awaitPairingRequest(LEFT_ID, requiresApproval = true)
                assertTrue(leftRequest.sas.matches(SAS_PATTERN))
                assertEquals(leftRequest.sas, rightRequest.sas)
                assertFalse(left.isConnectedTo(RIGHT_ID))
                assertFalse(right.isConnectedTo(LEFT_ID))
                assertTrue(link.sentFrames.none { it.type == DcMessageTypes.DEVICE_INFO || it.type == DcMessageTypes.PLAYBACK })
                assertTrue(DevicePairStore(leftSettings).pairsFor(leftIdentity).isEmpty())
                assertTrue(DevicePairStore(rightSettings).pairsFor(rightIdentity).isEmpty())

                right.approvePairing(rightRequest.requestId)
                assertFalse(left.isConnectedTo(RIGHT_ID))
                left.approvePairing(leftRequest.requestId)
                left.awaitConnectedAndPaired(RIGHT_ID)
                right.awaitConnectedAndPaired(LEFT_ID)
            } finally {
                release(left, right)
            }

            val restoredLeft = manager(leftSettings, { leftIdentity.copy(secret = "renewed-a") }, LEFT_INFO)
            val restoredRight = manager(rightSettings, { rightIdentity.copy(secret = "renewed-b") }, RIGHT_INFO)
            try {
                val link = connect(restoredLeft, restoredRight)
                restoredLeft.awaitConnectedAndPaired(RIGHT_ID)
                restoredRight.awaitConnectedAndPaired(LEFT_ID)
                assertTrue(
                    restoredLeft.state.value.pairingRequests
                        .isEmpty(),
                )
                assertTrue(
                    restoredRight.state.value.pairingRequests
                        .isEmpty(),
                )
                assertEquals(2, link.sentFrames.count { it.type == DcMessageTypes.PAIR_PROOF })
                assertTrue(link.sentFrames.none { it.type == DcMessageTypes.PAIR_REQUEST })
            } finally {
                release(restoredLeft, restoredRight)
            }
        }

    @Test
    fun legacyCapabilityCannotReplaceCredentialProofWithPublicScope() =
        runBlocking {
            for (legacyInitiator in listOf(false, true)) {
                val leftIdentity = AccountIdentitySnapshot("login-a", "same-account", anonymous = false, resolved = true)
                val rightIdentity = leftIdentity.copy(secret = "login-b")
                val leftSettings = Settings(MapSettings())
                val rightSettings = Settings(MapSettings())
                val left = manager(leftSettings, { leftIdentity }, LEFT_INFO, supportsCodePairing = !legacyInitiator)
                val right = manager(rightSettings, { rightIdentity }, RIGHT_INFO, supportsCodePairing = legacyInitiator)
                try {
                    val link = connect(left, right)
                    link.awaitClosed()
                    assertFalse(left.isConnectedTo(RIGHT_ID))
                    assertFalse(right.isConnectedTo(LEFT_ID))
                    assertTrue(
                        left.state.value.pairingRequests
                            .isEmpty(),
                    )
                    assertTrue(
                        right.state.value.pairingRequests
                            .isEmpty(),
                    )
                    assertTrue(DevicePairStore(leftSettings).pairsFor(leftIdentity).isEmpty())
                    assertTrue(DevicePairStore(rightSettings).pairsFor(rightIdentity).isEmpty())
                    assertTrue(link.sentFrames.none { it.type == DcMessageTypes.PAIR_APPROVE })
                } finally {
                    release(left, right)
                }
            }
        }

    @Test
    fun savedLegacyPairReconnectsWithModernIndependentLoginsButWrongPairSecretFails() =
        runBlocking {
            val leftIdentity = AccountIdentitySnapshot("login-a", "same-account", anonymous = false, resolved = true)
            val rightIdentity = leftIdentity.copy(secret = "login-b")
            for (matchingGrant in listOf(true, false)) {
                val leftSettings = Settings(MapSettings())
                val rightSettings = Settings(MapSettings())
                val secret = ByteArray(DEVICE_CONNECT_PAIR_SECRET_BYTES) { 7 }
                DevicePairStore(leftSettings).save(RIGHT_ID, RIGHT_INFO.deviceName, RIGHT_INFO.model, leftIdentity, secret)
                DevicePairStore(rightSettings).save(
                    LEFT_ID,
                    LEFT_INFO.deviceName,
                    LEFT_INFO.model,
                    rightIdentity,
                    if (matchingGrant) secret else ByteArray(DEVICE_CONNECT_PAIR_SECRET_BYTES) { 8 },
                )
                val left = manager(leftSettings, { leftIdentity }, LEFT_INFO)
                val right = manager(rightSettings, { rightIdentity }, RIGHT_INFO)
                try {
                    val link = connect(left, right)
                    if (matchingGrant) {
                        left.awaitConnectedAndPaired(RIGHT_ID)
                        right.awaitConnectedAndPaired(LEFT_ID)
                    } else {
                        link.awaitClosed()
                        assertFalse(left.isConnectedTo(RIGHT_ID))
                        assertFalse(right.isConnectedTo(LEFT_ID))
                    }
                    assertTrue(
                        left.state.value.pairingRequests
                            .isEmpty(),
                    )
                    assertTrue(
                        right.state.value.pairingRequests
                            .isEmpty(),
                    )
                    assertTrue(link.sentFrames.none { it.type == DcMessageTypes.PAIR_REQUEST })
                } finally {
                    release(left, right)
                }
            }
        }

    @Test
    fun legacySignedPairingRejectsDifferentAccountAndReconnectsAfterSwitchingBack() =
        runBlocking {
            val originalAccount = signedIdentity("original-account")
            val otherAccount = signedIdentity("other-account")
            var leftIdentity = originalAccount
            val leftSettings = Settings(MapSettings())
            val rightSettings = Settings(MapSettings())
            val left = manager(leftSettings, { leftIdentity }, LEFT_INFO)
            val right = manager(rightSettings, { originalAccount }, RIGHT_INFO, supportsCodePairing = false)
            val song = SongItem("song", "Song", null, emptyList(), null)
            left.remote.attach(
                MemoryPlaybackPort(DcLocalPlaybackState(queue = MusicQueueSnapshot(listOf(song), listOf(song), 0))),
            )
            right.remote.attach(MemoryPlaybackPort(DcLocalPlaybackState()))
            try {
                val link = connect(left, right)
                val initiatorRequest = left.awaitPairingRequest(RIGHT_ID, requiresApproval = false)
                val receiverRequest = right.awaitPairingRequest(LEFT_ID, requiresApproval = true)
                assertTrue(initiatorRequest.sas.isEmpty())
                assertTrue(receiverRequest.sas.isEmpty())

                right.approvePairing(receiverRequest.requestId)
                left.awaitConnectedAndPaired(RIGHT_ID)
                right.awaitConnectedAndPaired(LEFT_ID)
                val probe = DcSyncMessage(DcSyncMessageType.UPDATE)
                link.awaitProcessed { left.sendPlayback(RIGHT_ID, probe) }
                link.awaitProcessed { right.sendPlayback(LEFT_ID, probe) }
                left.remote.transferTo(RIGHT_ID)
                withTimeout(TEST_TIMEOUT_MS.milliseconds) { right.remote.state.first { it.sessionId != null } }

                leftIdentity = otherAccount
                left.remote.intercept(DcPlaybackCommand(DcPlaybackAction.PAUSE))
                withTimeout(TEST_TIMEOUT_MS.milliseconds) { left.remote.state.first { it.sessionId == null } }
                left.awaitState { state ->
                    state.pairedDevices.none { it.deviceId == RIGHT_ID } && !state.isConnectedTo(RIGHT_ID)
                }
                right.awaitState { state -> !state.isConnectedTo(LEFT_ID) }

                val mismatch = connect(left, right)
                mismatch.awaitClosed()
                left.awaitState { state ->
                    state.peers.any { it.id == RIGHT_ID && it.state == DeviceConnectManager.PeerState.ACCOUNT_MISMATCH }
                }
                assertTrue(
                    left.state.value.pairingRequests
                        .isEmpty(),
                )
                assertTrue(
                    right.state.value.pairingRequests
                        .isEmpty(),
                )

                leftIdentity = originalAccount
                left.refreshPairingState()
                left.awaitState { state -> state.pairedDevices.any { it.deviceId == RIGHT_ID } }

                connect(left, right)
                left.awaitConnectedAndPaired(RIGHT_ID)
                right.awaitConnectedAndPaired(LEFT_ID)
                assertTrue(
                    left.state.value.pairingRequests
                        .isEmpty(),
                )
                assertTrue(
                    right.state.value.pairingRequests
                        .isEmpty(),
                )
            } finally {
                release(left, right)
            }
        }

    @Test
    fun unresolvedAccountsRemainVisibleAndCanPairAfterIdentityRecovery() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val resolved = signedIdentity("same-account")
            val unresolved = AccountIdentitySnapshot("unresolved", "", anonymous = false, resolved = false)
            for ((initialLeft, initialRight) in listOf(unresolved to resolved, resolved to unresolved, unresolved to unresolved)) {
                var leftIdentity = initialLeft
                var rightIdentity = initialRight
                val leftSettings = Settings(MapSettings())
                val rightSettings = Settings(MapSettings())
                val left = manager(leftSettings, { leftIdentity }, LEFT_INFO, dispatcher = dispatcher)
                val right = manager(rightSettings, { rightIdentity }, RIGHT_INFO, dispatcher = dispatcher)
                try {
                    val link = MemoryLink(leftRemoteHost = "192.168.1.10", rightRemoteHost = "192.168.1.11")
                    val discoveryReady = CompletableDeferred<Unit>()
                    val rightChannel =
                        object : DeviceChannel by link.right {
                            override suspend fun send(text: String) {
                                discoveryReady.await()
                                link.right.send(text)
                            }
                        }
                    left.attachChannelForTest(link.left, isIncoming = false, expectedPeerId = RIGHT_ID)
                    right.attachChannelForTest(rightChannel, isIncoming = true)
                    val rightDevice = DiscoveredDevice("right-service", RIGHT_ID, "Right", "192.168.1.10", 40_000)
                    left.reportDiscoveredDeviceForTest(rightDevice)
                    right.reportDiscoveredDeviceForTest(DiscoveredDevice("left-service", LEFT_ID, "Left", "192.168.1.11", 40_001))
                    discoveryReady.complete(Unit)
                    link.awaitClosed()
                    left.awaitSessionClosed(RIGHT_ID)
                    right.awaitSessionClosed(LEFT_ID)
                    assertEquals(
                        DeviceConnectManager.PeerState.ACCOUNT_UNRESOLVED,
                        right.state.value.peers
                            .single { it.id == LEFT_ID }
                            .state,
                        right.state.value.log
                            .toString(),
                    )
                    left.reportDiscoveredDeviceForTest(rightDevice)
                    assertEquals(
                        DeviceConnectManager.PeerState.ACCOUNT_UNRESOLVED,
                        left.state.value.peers
                            .single { it.id == RIGHT_ID }
                            .state,
                    )
                    assertTrue(
                        left.state.value.pairingRequests
                            .isEmpty(),
                    )
                    assertTrue(
                        right.state.value.pairingRequests
                            .isEmpty(),
                    )
                    assertTrue(DevicePairStore(leftSettings).pairsFor(resolved).isEmpty())
                    assertTrue(DevicePairStore(rightSettings).pairsFor(resolved).isEmpty())

                    leftIdentity = resolved
                    rightIdentity = resolved
                    left.refreshPairingState()
                    right.refreshPairingState()
                    pairAndAwaitPlaybackLink(left, right)
                } finally {
                    try {
                        left.release()
                    } finally {
                        right.release()
                    }
                }
            }
        }

    @Test
    fun newPairingRejectsDifferentAndMixedAccountStates() =
        runBlocking {
            val cases =
                listOf(
                    signedIdentity("left-account") to signedIdentity("right-account"),
                    AccountIdentitySnapshot(
                        secret = "same-credential",
                        fingerprint = "account-a",
                        anonymous = false,
                        resolved = true,
                    ) to
                        AccountIdentitySnapshot(
                            secret = "same-credential",
                            fingerprint = "account-b",
                            anonymous = false,
                            resolved = true,
                        ),
                    signedIdentity("left-account") to anonymousIdentity(),
                    AccountIdentitySnapshot("unresolved", "", anonymous = false, resolved = false) to
                        signedIdentity("right-account"),
                    AccountIdentitySnapshot("unresolved-a", "", anonymous = false, resolved = false) to
                        AccountIdentitySnapshot("unresolved-b", "", anonymous = false, resolved = false),
                )
            for ((leftIdentity, rightIdentity) in cases) {
                val leftSettings = Settings(MapSettings())
                val rightSettings = Settings(MapSettings())
                val left = manager(leftSettings, { leftIdentity }, LEFT_INFO)
                val right = manager(rightSettings, { rightIdentity }, RIGHT_INFO)
                try {
                    connect(left, right).awaitClosed()
                    val expected =
                        if (!leftIdentity.resolved || !rightIdentity.resolved) {
                            DeviceConnectManager.PeerState.ACCOUNT_UNRESOLVED
                        } else {
                            DeviceConnectManager.PeerState.ACCOUNT_MISMATCH
                        }
                    left.awaitState { state -> state.peers.any { it.id == RIGHT_ID && it.state == expected } }
                    assertTrue(DevicePairStore(leftSettings).pairsFor(leftIdentity).isEmpty())
                    assertTrue(DevicePairStore(rightSettings).pairsFor(rightIdentity).isEmpty())
                    assertTrue(
                        left.state.value.pairingRequests
                            .isEmpty(),
                    )
                    assertTrue(
                        right.state.value.pairingRequests
                            .isEmpty(),
                    )
                } finally {
                    release(left, right)
                }
            }
        }

    @Test
    fun oneSidedStorageFailureRollsBackTheOtherGrant() =
        runBlocking {
            val identity = anonymousIdentity()
            val leftSettings = Settings(MapSettings())
            val rightSettings = Settings(FailingPairSettings())
            val left = manager(leftSettings, { identity }, LEFT_INFO)
            val right = manager(rightSettings, { identity }, RIGHT_INFO)
            try {
                val link = connect(left, right)
                val leftRequest = left.awaitPairingRequest(RIGHT_ID, requiresApproval = true)
                val rightRequest = right.awaitPairingRequest(LEFT_ID, requiresApproval = true)

                left.approvePairing(leftRequest.requestId)
                left.awaitPairingRequest(RIGHT_ID, requiresApproval = false)
                right.approvePairing(rightRequest.requestId)

                link.awaitClosed()
                left.awaitState { state ->
                    state.log.any { it.message.contains("unconfirmed local pairing grant was rolled back") }
                }

                assertTrue(DevicePairStore(leftSettings).pairsFor(identity).isEmpty())
                assertTrue(DevicePairStore(rightSettings).pairsFor(identity).isEmpty())
                assertFalse(left.isConnectedTo(RIGHT_ID))
                assertFalse(right.isConnectedTo(LEFT_ID))
            } finally {
                release(left, right)
            }
        }

    @Test
    fun transferMovesPlaybackToTargetAndControllerCommandsRouteThere() =
        runBlocking<Unit> {
            val initial = playingState()
            val leftPort = MemoryPlaybackPort(initial)
            val rightPort = MemoryPlaybackPort(DcLocalPlaybackState())
            val left = manager(Settings(MapSettings()), ::anonymousIdentity, LEFT_INFO)
            val right = manager(Settings(MapSettings()), ::anonymousIdentity, RIGHT_INFO)
            try {
                left.remote.attach(leftPort)
                right.remote.attach(rightPort)
                pairAndAwaitPlaybackLink(left, right)

                left.remote.transferTo(RIGHT_ID)
                withTimeout(TEST_TIMEOUT_MS.milliseconds) {
                    rightPort.state.first { it.queue == initial.queue && it.playing }
                    right.remote.state.first { it.targetId == RIGHT_ID && it.controllerIds == setOf(LEFT_ID) }
                    left.remote.state.first { it.targetId == RIGHT_ID }
                }
                assertEquals(right.remote.state.value.sessionId, left.remote.state.value.sessionId)
                assertTrue(left.remote.isFollowing)
                assertFalse(right.remote.isFollowing)
                assertFalse(leftPort.audioOutputEnabled.value)
                assertTrue(rightPort.audioOutputEnabled.value)
                assertEquals(initial.queue, leftPort.state.value.queue)

                assertTrue(
                    left.remote.intercept(DcPlaybackCommand(DcPlaybackAction.SEEK, positionMs = 9_876), expectedQueue = initial.queue),
                )
                withTimeout(TEST_TIMEOUT_MS.milliseconds) { rightPort.state.first { it.positionMs in 9_876L..20_000L } }
                assertTrue(left.remote.intercept(DcPlaybackCommand(DcPlaybackAction.PAUSE)))
                withTimeout(TEST_TIMEOUT_MS.milliseconds) {
                    rightPort.state.first { !it.playing }
                    leftPort.state.first { !it.playing }
                }
            } finally {
                release(left, right)
            }
        }

    @Test
    fun controllersFollowTheTargetPastSongsItCannotLoadUntilTheSkipLimit() =
        runTest {
            val first = playingState()
            val song = first.queue.displayedItems.single()

            // The same unavailable song twice in a row must not count as one failure.
            val songs = listOf(song) + List(5) { song.copy(id = "unavailable${it / 2}") } + song.copy(id = "last")
            val port = MemoryPlaybackPort(first.copy(queue = MusicQueueSnapshot(songs, songs, 0)))
            var skips = true
            val playback =
                object : DeviceConnectPlaybackPort by port {
                    override suspend fun apply(
                        snapshot: DcPlaybackSnapshot,
                        positionMs: Long,
                        shouldCommit: () -> Boolean,
                    ) {
                        val queue = snapshot.playback.queue
                        if (queue.displayedItems[queue.currentIndex].id.startsWith("unavailable")) throw IOException("load failed")
                        port.apply(snapshot, positionMs, shouldCommit)
                    }

                    override suspend fun skipsFailedTrack(error: Throwable) = skips
                }
            val sent = mutableListOf<DcSyncMessage>()
            val target =
                DeviceConnectRemote(backgroundScope, localDeviceId = { LEFT_ID }, send = { _, message -> sent.add(message) })

            suspend fun select(index: Int): DcSyncMessage {
                target.intercept(DcPlaybackCommand(DcPlaybackAction.SELECT, index = index))
                testScheduler.runCurrent()
                return sent.last { it.type == DcSyncMessageType.UPDATE }
            }
            try {
                target.attach(playback)
                target.onPeerConnected(RIGHT_ID)
                target.onMessage(RIGHT_ID, DcSyncMessage(DcSyncMessageType.ATTACH))
                testScheduler.runCurrent()

                val afterSkips = select(3)
                assertEquals(6, afterSkips.index)
                assertTrue(afterSkips.playing)
                assertNull(afterSkips.playbackError)

                val afterLimit = select(1)
                assertEquals(4, afterLimit.index)
                assertFalse(afterLimit.playing)
                assertEquals(DcSyncError.UNAVAILABLE, afterLimit.playbackError)

                skips = false
                val withoutSkipping = select(5)
                assertEquals(5, withoutSkipping.index)
                assertEquals(DcSyncError.UNAVAILABLE, withoutSkipping.playbackError)
            } finally {
                target.close()
            }
        }

    @Test
    fun targetQueueEditsReportExplicitSelectionsWhileNaturalAdvancesKeepTheRevision() =
        runTest {
            val first = playingState()
            val song = first.queue.displayedItems.single()
            val songs = listOf(song, song.copy(id = "second"))
            val initialSongs = songs + song.copy(id = "third") + songs.last()
            val port = MemoryPlaybackPort(first.copy(queue = MusicQueueSnapshot(initialSongs, initialSongs, 0)))
            val extension = CompletableDeferred<Unit>()
            val playback =
                object : DeviceConnectPlaybackPort by port {
                    override val canExtendFiniteQueue = true

                    override suspend fun extendQueue(
                        shouldCommit: () -> Boolean,
                        acceptCandidate: (DcLocalPlaybackState) -> Boolean,
                    ): DcLocalPlaybackState? {
                        extension.await()
                        val next = port.state.value.copy(queue = MusicQueueSnapshot(songs, songs, 0))
                        if (!acceptCandidate(next) || !shouldCommit()) return null
                        port.state.value = next
                        return next
                    }
                }
            val sent = mutableListOf<DcSyncMessage>()
            val target =
                DeviceConnectRemote(
                    backgroundScope,
                    localDeviceId = { LEFT_ID },
                    send = { _, message ->
                        sent += message
                        true
                    },
                )
            try {
                target.attach(playback)
                target.onPeerConnected(RIGHT_ID)
                target.onMessage(RIGHT_ID, DcSyncMessage(DcSyncMessageType.ATTACH))
                testScheduler.runCurrent()

                target.playbackEnded()
                testScheduler.runCurrent()
                val advance = sent.last { it.type == DcSyncMessageType.UPDATE }
                assertEquals(1, advance.index)
                assertEquals(0L, advance.selectionRevision)

                // Select the second copy while Android still shows the first, then remove an earlier item.
                val local = MusicQueue().apply { setQueue(initialSongs, 1) }
                val before = local.state.value.entries
                assertTrue(
                    target
                        .intercept(
                            DcPlaybackCommand(DcPlaybackAction.SELECT, index = 3, positionMs = 42_000L),
                            expectedQueue = local.snapshot(),
                        ),
                )
                local.removeAt(setOf(2))
                port.state.value = first.copy(queue = local.snapshot())
                target.localQueueEdited(before, local.snapshot(), selectionPositionMs = null)
                testScheduler.runCurrent()
                assertEquals(2, port.state.value.queue.currentIndex)
                assertEquals(42_000L, port.state.value.positionMs)

                // Pause is queued but has not applied when a media-session edit removes the playing entry.
                assertTrue(target.intercept(DcPlaybackCommand(DcPlaybackAction.PAUSE)))
                val remaining = MusicQueue().apply { setQueue(songs) }
                val selected = first.copy(queue = remaining.snapshot(), positionMs = 60_000L)
                port.state.value = selected
                target.localQueueEdited(local.state.value.entries, selected.queue, selected.positionMs)
                // Removing another entry before replay must keep the selection and its position.
                val beforeRemoval = remaining.state.value.entries
                remaining.removeAt(setOf(1))
                port.state.value = first.copy(queue = remaining.snapshot(), positionMs = selected.positionMs)
                target.localQueueEdited(beforeRemoval, remaining.snapshot(), selectionPositionMs = null)
                testScheduler.runCurrent()
                val edit = sent.last { it.type == DcSyncMessageType.STATE }
                val edited = requireNotNull(edit.snapshot)
                assertEquals(first.queue.displayedItems, edited.playback.queue.displayedItems)
                assertFalse(edited.playback.playing)
                assertEquals(60_000L, edited.playback.positionMs)
                assertEquals(60_000L, port.state.value.positionMs)
                assertTrue(edit.selectionRevision > advance.revision)
                assertTrue(edit.selectionRevision < edited.revision)

                // A seek for the previous episode must not move the newly selected one.
                target.onMessage(
                    RIGHT_ID,
                    DcSyncMessage(
                        DcSyncMessageType.COMMAND,
                        sessionId = edited.sessionId,
                        queueRevision = edited.queueRevision,
                        command = DcPlaybackCommand(DcPlaybackAction.SEEK, positionMs = 0L, expectedTrackRevision = advance.trackRevision),
                    ),
                )
                testScheduler.runCurrent()
                assertEquals(DcSyncError.STALE_QUEUE, sent.last { it.type == DcSyncMessageType.ERROR }.error)
                assertEquals(60_000L, port.state.value.positionMs)

                assertTrue(target.intercept(DcPlaybackCommand(DcPlaybackAction.NEXT)))
                testScheduler.runCurrent()
                val pending = sent.last { it.type == DcSyncMessageType.UPDATE }
                assertTrue(pending.selectionRevision > edited.revision)
                assertEquals(edited.queueRevision, pending.queueRevision)

                extension.complete(Unit)
                testScheduler.runCurrent()
                val completed = sent.last { it.type == DcSyncMessageType.UPDATE }
                assertEquals(1, completed.index)
                assertTrue(completed.queueRevision > pending.queueRevision)
                assertEquals(pending.selectionRevision, completed.selectionRevision)
            } finally {
                target.close()
            }
        }

    @Test
    fun delayedTransferBackCannotEndANewerSessionWithTheSameTarget() =
        runTest {
            val initial = playingState()
            val port = MemoryPlaybackPort(initial)
            val sent = mutableListOf<DcSyncMessage>()
            val remote =
                DeviceConnectRemote(
                    backgroundScope,
                    localDeviceId = { LEFT_ID },
                    send = { _, message ->
                        sent += message
                        true
                    },
                )
            try {
                remote.attach(port)
                remote.onPeerConnected(RIGHT_ID)
                remote.transferTo(RIGHT_ID)
                testScheduler.runCurrent()
                val oldTransfer = sent.single { it.type == DcSyncMessageType.TRANSFER }

                remote.transferTo(RIGHT_ID)
                testScheduler.runCurrent()
                val currentTransfer = sent.last { it.type == DcSyncMessageType.TRANSFER }
                assertNotEquals(oldTransfer.sessionId, currentTransfer.sessionId)

                val staleTransfers =
                    listOf(
                        oldTransfer,
                        oldTransfer.copy(snapshot = currentTransfer.snapshot),
                        currentTransfer.copy(snapshot = oldTransfer.snapshot),
                    )
                for (stale in staleTransfers) {
                    remote.onMessage(RIGHT_ID, stale)
                    testScheduler.runCurrent()
                    assertEquals(currentTransfer.sessionId, remote.state.value.sessionId)
                    assertTrue(remote.isFollowing)
                    assertFalse(port.audioOutputEnabled.value)
                }

                remote.onMessage(RIGHT_ID, currentTransfer)
                testScheduler.runCurrent()
                assertFalse(remote.isActive)
                assertTrue(port.audioOutputEnabled.value)
                assertTrue(port.state.value.playing)
                assertEquals(initial.queue, port.state.value.queue)
            } finally {
                remote.close()
            }
        }

    @Test
    fun devicesThatStopFollowingEachOtherResumeSyncing() =
        runTest {
            val port = MemoryPlaybackPort(playingState())
            val sent = mutableListOf<DcSyncMessage>()
            val remote =
                DeviceConnectRemote(
                    backgroundScope,
                    localDeviceId = { LEFT_ID },
                    send = { _, message ->
                        sent += message
                        true
                    },
                )

            fun offer(sessionId: String) =
                DcSyncMessage(
                    DcSyncMessageType.STATE,
                    sessionId = sessionId,
                    snapshot = DcPlaybackSnapshot(sessionId, 1L, 1L, 1L, playingState(), 0L, "queue-$sessionId"),
                )
            try {
                remote.attach(port)
                remote.onPeerConnected(RIGHT_ID)

                // A device that plays its own audio must tell the sender that it does not follow.
                remote.onMessage(RIGHT_ID, offer("declined"))
                testScheduler.runCurrent()
                assertFalse(remote.isActive)
                val decline = sent.single { it.type == DcSyncMessageType.RELEASE }
                assertEquals("declined", decline.sessionId)
                assertFalse(decline.pause)

                // Released versions never decline, so a paused target has to ask the controllers it lists.
                remote.onMessage(RIGHT_ID, DcSyncMessage(DcSyncMessageType.ATTACH, auto = true))
                testScheduler.runCurrent()
                assertTrue(remote.isActive)
                assertFalse(remote.isFollowing)
                assertTrue(remote.intercept(DcPlaybackCommand(DcPlaybackAction.PAUSE)))
                testScheduler.runCurrent()
                sent.clear()
                remote.discoverPlayback()
                testScheduler.runCurrent()
                assertTrue(sent.single { it.type == DcSyncMessageType.ATTACH }.auto)
                remote.onMessage(RIGHT_ID, offer("followed"))
                testScheduler.runCurrent()
                assertTrue(remote.isFollowing)
                assertEquals("followed", remote.state.value.sessionId)

                // A rejected transfer blocks following only while its connection lasts.
                remote.onMessage(RIGHT_ID, DcSyncMessage(DcSyncMessageType.RELEASE, sessionId = "followed"))
                remote.transferTo(RIGHT_ID)
                testScheduler.runCurrent()
                remote.onMessage(RIGHT_ID, DcSyncMessage(DcSyncMessageType.ERROR, error = DcSyncError.UNAVAILABLE))
                remote.onMessage(RIGHT_ID, offer("late"))
                testScheduler.runCurrent()
                assertFalse(remote.isActive)
                remote.onPeerDisconnected(RIGHT_ID, intentional = false)
                remote.onPeerConnected(RIGHT_ID)
                remote.onMessage(RIGHT_ID, offer("reconnected"))
                testScheduler.runCurrent()
                assertTrue(remote.isFollowing)
            } finally {
                remote.close()
            }
        }

    @Test
    fun pullingBackReturnsPlaybackToThisDeviceAndEndsTheSession() =
        runBlocking<Unit> {
            val initial = playingState()
            val leftPort = MemoryPlaybackPort(initial)
            val rightPort = MemoryPlaybackPort(DcLocalPlaybackState())
            val left = manager(Settings(MapSettings()), ::anonymousIdentity, LEFT_INFO)
            val right = manager(Settings(MapSettings()), ::anonymousIdentity, RIGHT_INFO)
            try {
                left.remote.attach(leftPort)
                right.remote.attach(rightPort)
                pairAndAwaitPlaybackLink(left, right)
                left.remote.transferTo(RIGHT_ID)
                withTimeout(TEST_TIMEOUT_MS.milliseconds) { left.remote.state.first { it.targetId == RIGHT_ID && it.sessionId != null } }
                withTimeout(TEST_TIMEOUT_MS.milliseconds) { rightPort.state.first { it.playing } }

                left.remote.transferTo(LEFT_ID)
                withTimeout(TEST_TIMEOUT_MS.milliseconds) {
                    left.remote.state.first { it.sessionId == null }
                    right.remote.state.first { it.sessionId == null }
                    rightPort.state.first { !it.playing }
                    leftPort.audioOutputEnabled.first { it }
                    leftPort.state.first { it.playing && it.queue == initial.queue }
                }
                assertEquals(initial.queue, leftPort.state.value.queue)
                assertFalse(left.remote.isFollowing)
            } finally {
                release(left, right)
            }
        }

    @Test
    fun losingTheTargetRestoresLocalOutputWhileTheTargetKeepsPlaying() =
        runBlocking<Unit> {
            val leftPort = MemoryPlaybackPort(playingState())
            val rightPort = MemoryPlaybackPort(DcLocalPlaybackState())
            val left = manager(Settings(MapSettings()), ::anonymousIdentity, LEFT_INFO)
            val right = manager(Settings(MapSettings()), ::anonymousIdentity, RIGHT_INFO)
            try {
                left.remote.attach(leftPort)
                right.remote.attach(rightPort)
                val link = pairAndAwaitPlaybackLink(left, right)
                left.remote.transferTo(RIGHT_ID)
                withTimeout(TEST_TIMEOUT_MS.milliseconds) {
                    left.remote.state.first { it.targetId == RIGHT_ID && it.sessionId != null }
                    rightPort.state.first { it.playing }
                }

                link.left.close()
                link.awaitClosed()
                withTimeout(TEST_TIMEOUT_MS.milliseconds) {
                    left.remote.state.first { it.sessionId == null }
                    right.remote.state.first { it.sessionId == null }
                }
                assertTrue(leftPort.audioOutputEnabled.value)
                assertFalse(leftPort.state.value.playing)
                assertTrue(rightPort.state.value.playing)
                assertTrue(
                    left.state.value.pairedDevices
                        .any { it.deviceId == RIGHT_ID },
                )
            } finally {
                release(left, right)
            }
        }

    @Test
    fun idleDeviceMirrorsAPlayingPeerWithoutAManualPick() =
        runBlocking<Unit> {
            val initial = playingState()
            val leftPort = MemoryPlaybackPort(initial)
            val rightPort = MemoryPlaybackPort(DcLocalPlaybackState())
            val left = manager(Settings(MapSettings()), ::anonymousIdentity, LEFT_INFO)
            val right = manager(Settings(MapSettings()), ::anonymousIdentity, RIGHT_INFO)
            try {
                left.remote.attach(leftPort)
                right.remote.attach(rightPort)
                pairAndAwaitPlaybackLink(left, right)

                right.remote.discoverPlayback()
                withTimeout(TEST_TIMEOUT_MS.milliseconds) {
                    left.remote.state.first { it.targetId == LEFT_ID && it.controllerIds == setOf(RIGHT_ID) }
                    right.remote.state.first { it.targetId == LEFT_ID && it.sessionId != null }
                    rightPort.state.first { it.queue == initial.queue }
                }
                assertFalse(rightPort.audioOutputEnabled.value)
                assertTrue(leftPort.audioOutputEnabled.value)
            } finally {
                release(left, right)
            }
        }

    @Test
    fun mirrorStaysMutedAndFollowsTheTargetsRealPosition() =
        runBlocking<Unit> {
            val initial = playingState()
            val leftPort = MemoryPlaybackPort(initial)
            val rightPort = MemoryPlaybackPort(DcLocalPlaybackState())
            val left = manager(Settings(MapSettings()), ::anonymousIdentity, LEFT_INFO)
            val right = manager(Settings(MapSettings()), ::anonymousIdentity, RIGHT_INFO)
            try {
                left.remote.attach(leftPort)
                right.remote.attach(rightPort)
                pairAndAwaitPlaybackLink(left, right)
                right.remote.discoverPlayback()
                withTimeout(TEST_TIMEOUT_MS.milliseconds) { rightPort.state.first { it.queue == initial.queue } }

                rightPort.audioOutputEnabled.value = true
                leftPort.state.value = leftPort.state.value.copy(positionMs = 200_000L)
                withTimeout(TEST_TIMEOUT_MS.milliseconds) {
                    rightPort.audioOutputEnabled.first { !it }
                    rightPort.state.first { it.positionMs >= 190_000L }
                }
            } finally {
                release(left, right)
            }
        }

    @Test
    fun controllerDoesNotAttemptMediaLoads() =
        runBlocking<Unit> {
            val initial = playingState()
            val leftPort = MemoryPlaybackPort(initial)
            val rightPort = MemoryPlaybackPort(DcLocalPlaybackState()).apply { failApplies = 1 }
            val left = manager(Settings(MapSettings()), ::anonymousIdentity, LEFT_INFO)
            val right = manager(Settings(MapSettings()), ::anonymousIdentity, RIGHT_INFO)
            try {
                left.remote.attach(leftPort)
                right.remote.attach(rightPort)
                pairAndAwaitPlaybackLink(left, right)

                right.remote.discoverPlayback()
                withTimeout(TEST_TIMEOUT_MS.milliseconds) {
                    rightPort.state.first { it.queue == initial.queue }
                }
                assertEquals(1, rightPort.failApplies)
            } finally {
                release(left, right)
            }
        }

    @Test
    fun localFileQueuesCannotBeTransferred() =
        runBlocking<Unit> {
            val localSong = SongItem("local_1", "Local", null, emptyList(), null, duration = 300)
            val leftPort =
                MemoryPlaybackPort(
                    DcLocalPlaybackState(
                        queue = MusicQueueSnapshot(listOf(localSong), listOf(localSong), 0, originalIndices = listOf(0)),
                        playing = true,
                    ),
                )
            val rightPort = MemoryPlaybackPort(DcLocalPlaybackState())
            val left = manager(Settings(MapSettings()), ::anonymousIdentity, LEFT_INFO)
            val right = manager(Settings(MapSettings()), ::anonymousIdentity, RIGHT_INFO)
            try {
                left.remote.attach(leftPort)
                right.remote.attach(rightPort)
                pairAndAwaitPlaybackLink(left, right)

                left.remote.transferTo(RIGHT_ID)
                withTimeout(TEST_TIMEOUT_MS.milliseconds) { left.remote.state.first { it.error == DcSyncError.UNSHAREABLE_QUEUE } }
                assertFalse(left.remote.isActive)
                assertTrue(leftPort.audioOutputEnabled.value)
                assertTrue(
                    rightPort.state.value.queue.displayedItems
                        .isEmpty(),
                )
            } finally {
                release(left, right)
            }
        }

    @Test
    fun discoveredPairedDeviceAutoConnectsButUnpairedNeverDoes() =
        runBlocking<Unit> {
            val settings = Settings(MapSettings())
            val identity = anonymousIdentity()
            val firstLeft = manager(settings, { identity }, LEFT_INFO)
            val firstRight = manager(Settings(MapSettings()), { identity }, RIGHT_INFO)
            try {
                connect(firstLeft, firstRight)
                firstLeft.approvePairing(firstLeft.awaitPairingRequest(RIGHT_ID, requiresApproval = true).requestId)
                firstRight.approvePairing(firstRight.awaitPairingRequest(LEFT_ID, requiresApproval = true).requestId)
                firstLeft.awaitConnectedAndPaired(RIGHT_ID)
                firstRight.awaitConnectedAndPaired(LEFT_ID)
            } finally {
                release(firstLeft, firstRight)
            }

            val restored = manager(settings, { identity }, LEFT_INFO)
            try {
                restored.enable(Unit)
                restored.awaitState { state -> state.pairedDevices.any { it.deviceId == RIGHT_ID } }

                val paired = DiscoveredDevice("right-service", RIGHT_ID, "Right", "192.168.1.10", 40_000)
                assertTrue(restored.reportDiscoveredDeviceForTest(paired))

                val unpaired = DiscoveredDevice("other-service", "other-device", "Other", "192.168.1.11", 40_001)
                assertFalse(restored.reportDiscoveredDeviceForTest(unpaired))
            } finally {
                release(restored)
            }
        }

    @Test
    fun identityResolutionWithoutRemoteSessionDoesNotPauseLocalPlayback() =
        runBlocking<Unit> {
            var currentIdentity = AccountIdentitySnapshot("unresolved", "", anonymous = false, resolved = false)
            val port = MemoryPlaybackPort(playingState())
            val local = manager(Settings(MapSettings()), { currentIdentity }, LEFT_INFO)
            try {
                local.remote.attach(port)
                local.enable(Unit)
                assertTrue(port.state.value.playing)

                currentIdentity = signedIdentity("recovered-user")
                local.refreshPairingState()

                assertTrue(port.state.value.playing)
            } finally {
                release(local)
            }
        }
}

private fun manager(
    settings: Settings,
    identityProvider: () -> AccountIdentitySnapshot,
    info: DeviceInfoPayload,
    supportsCodePairing: Boolean = true,
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
): DeviceConnectManager =
    DeviceConnectManager(
        settings = settings,
        identityProvider = identityProvider,
        localInfoProvider = { info },
        supportsCodePairing = supportsCodePairing,
        dispatcher = dispatcher,
    )

private fun inviteReceiver(
    settings: Settings,
    identity: () -> AccountIdentitySnapshot,
    clock: TestTimeSource = TestTimeSource(),
) = DeviceConnectManager(
    settings,
    identity,
    { RIGHT_INFO },
    localAddressProvider = { setOf("192.168.10.3") },
    pairingTimeSource = clock,
)

private suspend fun connect(
    left: DeviceConnectManager,
    right: DeviceConnectManager,
    link: MemoryLink = MemoryLink(),
    expectedPeerId: String = RIGHT_ID,
    invite: DeviceConnectInvite? = null,
): MemoryLink =
    link.also {
        left.attachChannelForTest(link.left, isIncoming = false, expectedPeerId = expectedPeerId, scannedInvite = invite)
        right.attachChannelForTest(link.right, isIncoming = true)
    }

private fun playingState(): DcLocalPlaybackState {
    val song = SongItem("song", "Song", null, emptyList(), null, duration = 300)
    return DcLocalPlaybackState(
        queue = MusicQueueSnapshot(listOf(song), listOf(song), 0, originalIndices = listOf(0)),
        playing = true,
        positionMs = 1_000L,
        durationMs = 300_000L,
        ready = true,
    )
}

private suspend fun pairAndAwaitPlaybackLink(
    left: DeviceConnectManager,
    right: DeviceConnectManager,
): MemoryLink {
    val link = connect(left, right)
    left.approvePairing(left.awaitPairingRequest(RIGHT_ID, requiresApproval = true).requestId)
    right.approvePairing(right.awaitPairingRequest(LEFT_ID, requiresApproval = true).requestId)
    left.awaitConnectedAndPaired(RIGHT_ID)
    right.awaitConnectedAndPaired(LEFT_ID)
    val probe = DcSyncMessage(DcSyncMessageType.UPDATE)
    link.awaitProcessed { left.sendPlayback(RIGHT_ID, probe) }
    link.awaitProcessed { right.sendPlayback(LEFT_ID, probe) }
    return link
}

private suspend fun DeviceConnectManager.awaitPairingRequest(
    peerId: String,
    requiresApproval: Boolean,
): DeviceConnectManager.PairingRequest =
    awaitState { state ->
        state.pairingRequests.any { it.deviceId == peerId && it.requiresApproval == requiresApproval }
    }.pairingRequests.single { it.deviceId == peerId }

private suspend fun DeviceConnectManager.awaitConnectedAndPaired(peerId: String) {
    awaitState { state ->
        state.isConnectedTo(peerId) &&
            state.pairedDevices.any { it.deviceId == peerId } &&
            state.pairingRequests.none { it.deviceId == peerId }
    }
}

private suspend fun DeviceConnectManager.awaitState(
    predicate: suspend (DeviceConnectManager.State) -> Boolean,
): DeviceConnectManager.State = withTimeout(TEST_TIMEOUT_MS.milliseconds) { state.first(predicate) }

private suspend fun DeviceConnectManager.awaitSessionClosed(peerId: String) {
    withTimeout(TEST_TIMEOUT_MS.milliseconds) { awaitSessionClosedForTest(peerId) }
}

private fun DeviceConnectManager.isConnectedTo(peerId: String): Boolean = state.value.isConnectedTo(peerId)

private fun DeviceConnectManager.State.isConnectedTo(peerId: String): Boolean =
    peers.any { it.id == peerId && it.state == DeviceConnectManager.PeerState.CONNECTED }

private suspend fun release(vararg managers: DeviceConnectManager) {
    managers.forEach { manager -> val _ = runCatching { manager.release() } }
}

private fun anonymousIdentity() =
    AccountIdentitySnapshot(
        secret = "",
        fingerprint = "",
        anonymous = true,
        resolved = true,
    )

private fun signedIdentity(secret: String) =
    AccountIdentitySnapshot(
        secret = secret,
        fingerprint = AccountIdentity.accountFingerprint(secret),
        anonymous = false,
        resolved = true,
    )

private class MemoryLink(
    gateRightPairProof: Boolean = false,
    gateLeftPairApprovalAfterSend: Boolean = false,
    leftRemoteHost: String = "memory-right",
    rightRemoteHost: String = "memory-left",
) {
    val sentFrames = ConcurrentLinkedQueue<DcWire>()
    private val processedFrames = MutableStateFlow(0L)
    val closedState = MutableStateFlow(false)
    val sentFrameSizes = ConcurrentLinkedQueue<Int>()
    private val leftInbox = Channel<String>(Channel.UNLIMITED)
    private val rightInbox = Channel<String>(Channel.UNLIMITED)
    private val closed = CompletableDeferred<Unit>()
    private val rightPairProofBlocked = CompletableDeferred<Unit>()
    private val rightPairProofRelease = CompletableDeferred<Unit>()
    private val leftPairApprovalBlocked = CompletableDeferred<Unit>()
    private val leftPairApprovalRelease = CompletableDeferred<Unit>()
    val isClosed: Boolean get() = closed.isCompleted

    val left: DeviceChannel =
        Endpoint(
            leftInbox,
            rightInbox,
            leftRemoteHost,
            gatePairProof = false,
            gatePairApprovalAfterSend = gateLeftPairApprovalAfterSend,
        )
    val right: DeviceChannel =
        Endpoint(
            rightInbox,
            leftInbox,
            rightRemoteHost,
            gatePairProof = gateRightPairProof,
            gatePairApprovalAfterSend = false,
        )

    suspend fun awaitClosed() {
        withTimeout(TEST_TIMEOUT_MS.milliseconds) { closed.await() }
    }

    suspend fun awaitProcessed(predicate: suspend () -> Boolean) {
        withTimeout(TEST_TIMEOUT_MS.milliseconds) { processedFrames.first { predicate() } }
    }

    suspend fun awaitRightPairProofBlocked() {
        withTimeout(TEST_TIMEOUT_MS.milliseconds) { rightPairProofBlocked.await() }
    }

    fun releaseRightPairProof() {
        rightPairProofRelease.complete(Unit)
    }

    suspend fun awaitLeftPairApprovalBlocked() {
        withTimeout(TEST_TIMEOUT_MS.milliseconds) { leftPairApprovalBlocked.await() }
    }

    fun releaseLeftPairApproval() {
        leftPairApprovalRelease.complete(Unit)
    }

    private fun closeLink() {
        if (!closed.complete(Unit)) return
        closedState.value = true
        leftInbox.close()
        rightInbox.close()
    }

    private inner class Endpoint(
        inbox: Channel<String>,
        private val outbox: Channel<String>,
        override val remoteHost: String,
        private val gatePairProof: Boolean,
        private val gatePairApprovalAfterSend: Boolean,
    ) : DeviceChannel {
        override val incoming: Flow<String> =
            flow {
                for (message in inbox) {
                    emit(message)
                    processedFrames.update { it + 1 }
                }
            }

        override suspend fun send(text: String) {
            sentFrames.add(DcJson.decodeFromString<DcWire>(text))
            sentFrameSizes.add(text.encodeToByteArray().size)
            if (gatePairProof && DcJson.decodeFromString<DcWire>(text).type == DcMessageTypes.PAIR_PROOF) {
                rightPairProofBlocked.complete(Unit)
                rightPairProofRelease.await()
            }
            if (
                gatePairApprovalAfterSend &&
                DcJson.decodeFromString<DcWire>(text).type == DcMessageTypes.PAIR_APPROVE
            ) {
                outbox.send(text)
                leftPairApprovalBlocked.complete(Unit)
                leftPairApprovalRelease.await()
                return
            }
            outbox.send(text)
        }

        override suspend fun close() = closeLink()
    }
}

private class PlaybackSendChannel(
    private val delegate: DeviceChannel,
) : DeviceChannel by delegate {
    @Volatile var beforePlaybackSend: suspend () -> Unit = {}

    override suspend fun send(text: String) {
        if (DcJson.decodeFromString<DcWire>(text).type == DcMessageTypes.PLAYBACK) beforePlaybackSend()
        delegate.send(text)
    }
}

private class MemoryPlaybackPort(
    initial: DcLocalPlaybackState,
) : DeviceConnectPlaybackPort {
    val state = MutableStateFlow(initial)
    val audioOutputEnabled = MutableStateFlow(true)
    var failApplies = 0

    override suspend fun snapshot(): DcLocalPlaybackState = state.value

    override suspend fun apply(
        snapshot: DcPlaybackSnapshot,
        positionMs: Long,
        shouldCommit: () -> Boolean,
    ) {
        if (failApplies > 0) {
            failApplies--
            throw IOException("load failed")
        }
        if (shouldCommit()) state.value = snapshot.playback.copy(positionMs = positionMs)
    }

    private var controlling = false

    override suspend fun setControllerPlayback(
        playback: DcLocalPlaybackState?,
        provisional: Boolean,
    ) {
        if (playback != null || controlling) state.value = playback ?: state.value.copy(playing = false)
        controlling = playback != null
    }

    override suspend fun setPlaying(playing: Boolean) {
        state.value = state.value.copy(playing = playing)
    }

    override suspend fun seekTo(positionMs: Long) {
        state.value = state.value.copy(positionMs = positionMs)
    }

    override suspend fun setSpeed(speed: Float) {
        state.value = state.value.copy(speed = speed)
    }

    override suspend fun setVolume(volume: Float) {
        state.value = state.value.copy(volume = volume)
    }

    override suspend fun setAudioOutputEnabled(enabled: Boolean) {
        audioOutputEnabled.value = enabled
    }
}

private class ProbeChannel : DeviceChannel {
    private val inbox = Channel<String>(Channel.UNLIMITED)
    private val outbox = Channel<String>(Channel.UNLIMITED)
    private val closed = CompletableDeferred<Unit>()

    override val remoteHost: String = "probe"
    override val incoming: Flow<String> = inbox.receiveAsFlow()

    override suspend fun send(text: String) {
        outbox.send(text)
    }

    override suspend fun close() {
        if (!closed.complete(Unit)) return
        inbox.close()
        outbox.close()
    }

    suspend fun nextOutgoing(): DcWire = withTimeout(TEST_TIMEOUT_MS.milliseconds) { DcJson.decodeFromString(outbox.receive()) }

    suspend fun inject(wire: DcWire) {
        inbox.send(DcJson.encodeToString(wire))
    }

    suspend fun awaitClosed() {
        withTimeout(TEST_TIMEOUT_MS.milliseconds) { closed.await() }
    }
}

private class FailingPairSettings(
    private val delegate: MultiplatformSettings = MapSettings(),
) : MultiplatformSettings by delegate {
    override fun putString(
        key: String,
        value: String,
    ) {
        check(key != PAIR_STORE_KEY) { "pair write failed" }
        delegate.putString(key, value)
    }
}

private class ObservingPairSettings(
    private val delegate: MultiplatformSettings = MapSettings(),
) : MultiplatformSettings by delegate {
    @Volatile var onPairWrite: ((String) -> Unit)? = null

    override fun putString(
        key: String,
        value: String,
    ) {
        if (key == PAIR_STORE_KEY) onPairWrite?.invoke(value)
        delegate.putString(key, value)
    }
}

private const val LEFT_ID = "left-device"
private const val RIGHT_ID = "right-device"
private const val PAIR_STORE_KEY = "deviceConnectPairedDevices"
private const val TEST_TIMEOUT_MS = 5_000L
private val SAS_PATTERN = Regex("\\d{6}")
private val LEFT_INFO =
    DeviceInfoPayload(LEFT_ID, "Left", "Test", deviceType = DeviceConnectDeviceType.DESKTOP.wireName)
private val IMPOSTOR_INFO = DeviceInfoPayload("impostor-device", "Impostor", "Test")
private val RIGHT_INFO =
    DeviceInfoPayload(RIGHT_ID, "Right", "Test", deviceType = DeviceConnectDeviceType.ANDROID_PHONE.wireName)
