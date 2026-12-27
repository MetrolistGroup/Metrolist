package com.metrolist.shared.cast.sendspin

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Vectors come from RFC 7748, RFC 8439, draft-irtf-cfrg-cpace-21, the Sendspin spec and sendspin-mac (see docs/test-fixtures.md). */
class SendspinCryptoTest {
    private class Vector(
        val suite: SendspinSuite,
        val message1: String,
        val message2: String,
        val handshakeHash: String,
        val serverMessage: String,
        val clientMessage: String,
    )

    @Test
    fun noiseHandshakeMatchesTheReferenceLibrary() {
        val vectors =
            listOf(
                Vector(
                    suite = SendspinSuite.CHACHA_POLY,
                    message1 =
                        "79a631eede1bf9c98f12032cdeadd0e7a079398fc786b88cc846ec89af85a51a29745dec00fc92d610f74ede3b303cead9c3" +
                            "fed1271214c3f97c9f632ef2ff6db6c67e873149918adac627b1082a0d9d76fb1a554f00e3afb7a3cfeda895162a8e57cbb3" +
                            "14dae65780c9a994c2be7605be3e0ccb8923b7218c2c81e2",
                    message2 = "675dd574ed7789310b3d2e7681f3790b466c773b1521fecf36577958371ea52f56b9f11dc36c2151d58b02ffeffcbe80d41e",
                    handshakeHash = "a370b94e8723d84b91c0c0c4ca3808c36ca1aa740bd26791598e308b5cc93bcf",
                    serverMessage =
                        "9a6e88d778e190f516c6b82d596651e8488d89481520d23fba62ddf96df123aae96220b0fe4ef2f1bf9ed68de0d7c8e31e0e" +
                            "7bd75cce87c2787365c827af2d0efc6f",
                    clientMessage =
                        "815b13b98ad625d97aee37345c544fde05ab707c28c63b380eb9e38ff4dc3802b76b8bea1e27d63265e84395bbc6f4fa6ccf" +
                            "adce0e",
                ),
                Vector(
                    suite = SendspinSuite.AES_GCM,
                    message1 =
                        "79a631eede1bf9c98f12032cdeadd0e7a079398fc786b88cc846ec89af85a51a03d850b20dd9947dac6ff9ade2250c718109" +
                            "aa3468a3d808a31ec448be41a4dfbc43f58971f69a7f754d75b46b31f7eb344b57acee7cdf7abab65077ca11bf8b75d1f1d5" +
                            "4e86383d48f0936558310e6d4a9ce5570637db924f7f300b",
                    message2 = "675dd574ed7789310b3d2e7681f3790b466c773b1521fecf36577958371ea52f78af43e41a141e0eb397a5194d0233dd874e",
                    handshakeHash = "79222c51d48a776da09b34dcaf1439e95817c423b5f1312e8251066958366898",
                    serverMessage =
                        "8f92dcb2e5ee8949c484faab64059e16e5e738d3e15f9e631f2b2fff61e7c0b9bcc1432c796ddd99022a4fb2852fd72481d2" +
                            "c7db726c6885efc520721e9d66db2f8a",
                    clientMessage =
                        "9ee35d78813792a5d5cef01eb5c05e2ba4cc2685e7fab170dea172781116265a2dd1b94e626665b666c2a74e37567c0491f3" +
                            "f82ec5",
                ),
            )
        val prologue = """{"type":"client/init"}{"type":"server/init"}""".encodeToByteArray()
        val payload = """{"psk_id":"${SendspinPsk.sentinel.id}","psk_category":"sn"}""".encodeToByteArray()
        val clientKey = Curve25519.publicKey(ByteArray(32) { (it + 0x20).toByte() })
        for (vector in vectors) {
            val handshake =
                SendspinServerHandshake(
                    vector.suite,
                    prologue,
                    SendspinKeyPair(ByteArray(32) { it.toByte() }),
                    clientKey,
                    SendspinKeyPair(ByteArray(32) { (it + 0x40).toByte() }),
                )
            assertEquals(vector.message1, handshake.writeMessage1(payload).toHexString())
            val tampered = vector.message2.hexToByteArray().also { it[it.lastIndex] = (it.last().toInt() xor 1).toByte() }
            assertFailsWith<SendspinProtocolException> { handshake.readMessage2(tampered, SendspinPsk.sentinel) }
            val keys = handshake.readMessage2(vector.message2.hexToByteArray(), SendspinPsk.sentinel)
            assertEquals(vector.handshakeHash, keys.handshakeHash.toHexString())
            val hello = byteArrayOf(0) + """{"type":"server/hello","payload":{"name":"Test"}}""".encodeToByteArray()
            assertEquals(vector.serverMessage, keys.fromServer.encrypt(hello).toHexString())
            val reply = keys.fromClient.decrypt(vector.clientMessage.hexToByteArray())
            assertEquals("""{"type":"client/hello","payload":{}}""", reply.decodeToString(1))
        }
    }

    @Test
    fun clientAndServerHandshakesAgree() {
        for (suite in SendspinSuite.entries) {
            val server = SendspinKeyPair.generate()
            val client = SendspinKeyPair.generate()
            val prologue = byteArrayOf(1, 2, 3)
            val psk = SendspinPsk(ByteArray(32) { 7 }, SendspinPskCategory.LONG_TERM)
            val serverSide = SendspinServerHandshake(suite, prologue, server, client.publicKey)
            val clientSide = SendspinClientHandshake(suite, prologue, client, server.publicKey)
            assertEquals("hello", clientSide.readMessage1(serverSide.writeMessage1("hello".encodeToByteArray())).decodeToString())
            val (message, clientKeys) = clientSide.writeMessage2("{}".encodeToByteArray(), psk)
            assertFailsWith<SendspinProtocolException> { serverSide.readMessage2(message, SendspinPsk.sentinel) }
            val serverKeys = serverSide.readMessage2(message, psk)
            assertContentEquals(serverKeys.handshakeHash, clientKeys.handshakeHash)
            val first = clientKeys.fromClient.encrypt("one".encodeToByteArray())
            assertEquals("one", serverKeys.fromClient.decrypt(first).decodeToString())
            assertFailsWith<SendspinProtocolException> { serverKeys.fromClient.decrypt(first) }
        }
    }

    @Test
    fun chaChaPolyMatchesRfc8439() {
        val key = ByteArray(32) { (0x80 + it).toByte() }
        val nonce = "070000004041424344454647".hexToByteArray()
        val data = "50515253c0c1c2c3c4c5c6c7".hexToByteArray()
        val plaintext =
            (
                "Ladies and Gentlemen of the class of '99: If I could offer you only one tip for the future, " +
                    "sunscreen would be it."
            ).encodeToByteArray()
        val sealed = ChaChaPoly.encrypt(key, nonce, data, plaintext)
        assertEquals("d31a8d34648e60db7b86afbc53ef7ec2", sealed.copyOf(16).toHexString())
        assertEquals("1ae10b594f09e26a7e902ecbd0600691", sealed.copyOfRange(sealed.size - 16, sealed.size).toHexString())
        assertContentEquals(plaintext, ChaChaPoly.decrypt(key, nonce, data, sealed))
        assertNull(ChaChaPoly.decrypt(key, nonce, ByteArray(0), sealed))
    }

    @Test
    fun x25519MatchesRfc7748AndRejectsLowOrderPoints() {
        val scalar = "a546e36bf0527c9d3b16154b82465edd62144c0ac1fc5a18506a2244ba449ac4".hexToByteArray()
        val point = "e6db6867583030db3594c1a424b15f7c726624ec26b3353b10a903a6d0ab1c4c".hexToByteArray()
        assertEquals(
            "c3da55379de9c6908e94ea4df28d084f32eccf03491c71f754b4075577a28552",
            Curve25519.sharedSecret(scalar, point)?.toHexString(),
        )
        for (lowOrder in listOf(
            "0000000000000000000000000000000000000000000000000000000000000000",
            "0100000000000000000000000000000000000000000000000000000000000000",
            "e0eb7a7c3b41b8ae1656e3faf19fc46ada098deb9c32b1fd866205165f49b800",
            "ecffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff7f",
            "eeffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff7f",
        )) {
            assertNull(Curve25519.sharedSecret(scalar, lowOrder.hexToByteArray()))
        }
    }

    @Test
    fun cpaceMatchesTheDraftVectors() {
        val sid = "7e4b4791d6a8ef019b936c79fb7f2c57".hexToByteArray()
        val channel = "0b415f696e69746961746f720b425f726573706f6e646572".hexToByteArray()
        val generator = SendspinCPace.generator("Password".encodeToByteArray(), sid, channel)
        assertEquals("d04bf6d41f6a289632a2e929fa29bebd51092512a7829fdde7d314b62f05a73f", generator.toHexString())

        fun side(
            isServer: Boolean,
            scalar: String,
        ) = SendspinCPace(isServer, sid, generator, scalar.hexToByteArray(), "ADa".encodeToByteArray(), "ADb".encodeToByteArray())
        val server = side(true, "21b4f4bd9e64ed355c3eb676a28ebedaf6d8f17bdc365995b319097153044080")
        val client = side(false, "848b0779ff415f0af4ea14df9dd1d3c29ac41d836c7808896c4eba19c51ac40a")
        assertEquals("1d13c89278cdadd826f6d8d7f887701430f8380ddc17611cdd6dc989ce0c9f32", server.share.toHexString())
        assertEquals("248cccf6d5cdc3646f0ad593f9e6cef4e69d4945f8372e623512ecea32185623", client.share.toHexString())
        server.derive(client.share)
        client.derive(server.share)
        val sessionKey =
            "6e19b875f7a561d6b3ca3dbb9ef42ac55de3e717881018204b8922b4d5e53bb2" +
                "aa82c300bea7b65d2b671da71922ddf6472301b79bc270adfa8bf413285f2263"
        assertEquals(sessionKey, server.sessionKey.toHexString())
        assertEquals(sessionKey, client.sessionKey.toHexString())
        assertTrue(client.verifyPeer(server.ownTag()))
        assertTrue(server.verifyPeer(client.ownTag()))
        assertFalse(client.verifyPeer(client.ownTag()))
    }

    @Test
    fun pairingTokenAndSentinelMatchTheSpec() {
        val key = ByteArray(32) { it.toByte() }
        val psk = ByteArray(32) { (0xE0 + it).toByte() }
        val token = "SP:0AAAQEAYEAUDAOCAJBIFQYDIOB4IBCEQTCQKRMFYYDENBWHA5DYP6BYPC4PSOLZXH5DU6V97M5XXO74HR6LZ7J5PW674PT6X37T6757Y"
        assertEquals(token, SendspinPairingToken.encode(key, psk))
        val decoded = SendspinPairingToken.decode(" ${token.removePrefix("SP:").lowercase()}\n")
        assertContentEquals(key, decoded?.first)
        assertContentEquals(psk, decoded?.second)
        assertNull(SendspinPairingToken.decode(token.dropLast(8)))
        assertEquals("GFsV9tLaSQm9HcFWpKsgYQOr7wFTvNUtkmFwuVz3zoo", SendspinPsk.sentinel.id)
    }
}
