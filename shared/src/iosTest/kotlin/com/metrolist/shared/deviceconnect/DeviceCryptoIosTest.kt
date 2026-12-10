// Adapted from aattilio/Metrolist PR #5317 at 439c4f7f8b35f63f79c20b1e3b005881dc6a7346.
// Copyright (C) 2026 Alessio Attilio. Licensed under GPL-3.0.

package com.metrolist.shared.deviceconnect

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class DeviceCryptoIosTest {
    @Test
    fun sha256AndHmacMatchKnownVectors() {
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            DeviceCrypto.sha256("abc".encodeToByteArray()).toHex(),
        )
        assertEquals(
            "f7bc83f430538424b13298e6aa6fb143ef4d59a14946175997479dbc2d1a3cd8",
            DeviceCrypto
                .hmacSha256(
                    "key".encodeToByteArray(),
                    "The quick brown fox jumps over the lazy dog".encodeToByteArray(),
                ).toHex(),
        )
    }

    @Test
    fun hkdfMatchesRfc5869() {
        assertEquals(
            "3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf",
            DeviceCrypto
                .hkdfSha256(
                    ikm = ByteArray(22) { 0x0b },
                    salt = ByteArray(13) { it.toByte() },
                    info = ByteArray(10) { (0xf0 + it).toByte() },
                ).toHex(),
        )
    }

    @Test
    fun jvmEcdhPublicKeyFixtureImportsOnIos() {
        val jvmPublicKey =
            "3059301306072a8648ce3d020106082a8648ce3d03010703420004870b5e1586fad915441b1da8c96859dd382be031c11a7201dea5d81ed23eb553c582f6abb3296f3318091ad8a2cb67cc01017d249dcca59b2bebe81f45843c15"
                .fixtureBytes()
        val localKey = DeviceCrypto.generateEcKeyPair()

        assertEquals(32, DeviceCrypto.deriveSharedSecret(localKey.privateKeyPkcs8, jvmPublicKey).size)
    }

    @Test
    fun jvmAesGcmFixtureDecryptsAndIosEncryptionMatches() {
        val key = "000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f".fixtureBytes()
        val iv = "202122232425262728292a2b".fixtureBytes()
        val aad = "device-connect-fixture-v2".encodeToByteArray()
        val plaintext = "jvm-encrypted-frame".encodeToByteArray()
        val jvmCiphertext =
            "202122232425262728292a2bb84ccb5d09f6797c630c36aba535928bb12489b788d2d4de6063845c2c18f630b3e614".fixtureBytes()

        assertContentEquals(plaintext, DeviceCrypto.aesGcmDecrypt(key, jvmCiphertext, aad))
        assertContentEquals(jvmCiphertext, IosAesGcm.encrypt(key, plaintext, aad, iv))

        val alteredTag = jvmCiphertext.copyOf().apply { this[lastIndex] = (this[lastIndex].toInt() xor 1).toByte() }
        assertFailsWith<IllegalStateException> { DeviceCrypto.aesGcmDecrypt(key, alteredTag, aad) }
        assertFailsWith<IllegalStateException> {
            DeviceCrypto.aesGcmDecrypt(key, jvmCiphertext, "changed-associated-data".encodeToByteArray())
        }
    }

    @Test
    fun emptyAesGcmPayloadMatchesJvmFixture() {
        val key = "000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f".fixtureBytes()
        val iv = "202122232425262728292a2b".fixtureBytes()
        val aad = "device-connect-fixture-v2".encodeToByteArray()
        val jvmCiphertext = "202122232425262728292a2b863d3a1af0a1d5724b7260725da13534".fixtureBytes()

        assertContentEquals(byteArrayOf(), DeviceCrypto.aesGcmDecrypt(key, jvmCiphertext, aad))
        assertContentEquals(jvmCiphertext, IosAesGcm.encrypt(key, byteArrayOf(), aad, iv))
    }

    @Test
    fun rejectsMalformedEcdhPeerPoint() {
        val localKey = DeviceCrypto.generateEcKeyPair()
        val malformedSpki =
            "3059301306072a8648ce3d020106082a8648ce3d030107034200".fixtureBytes() + ByteArray(65)

        assertFailsWith<IllegalStateException> {
            DeviceCrypto.deriveSharedSecret(localKey.privateKeyPkcs8, malformedSpki)
        }
    }

    @Test
    fun ecdhMatchesOpenSslKnownAnswerAndRejectsTrailingPrivateKeyData() {
        // OpenSSL pkeyutl -derive with P-256 scalars 1 and 2 produces the x coordinate of 2G.
        val privateKey =
            (
                "308187020100301306072a8648ce3d020106082a8648ce3d030107046d306b0201010420" +
                    "0000000000000000000000000000000000000000000000000000000000000001" +
                    "a144034200046b17d1f2e12c4247f8bce6e563a440f277037d812deb33a0f4a13945d898c296" +
                    "4fe342e2fe1a7f9b8ee7eb4a7c0f9e162bce33576b315ececbb6406837bf51f5"
            ).fixtureBytes()
        val peer =
            (
                "3059301306072a8648ce3d020106082a8648ce3d030107034200047cf27b188d034f7e8a52380304b51ac3" +
                    "c08969e277f21b35a60b48fc4766997807775510db8ed040293d9ac69f7430dbba7dade63ce982299e04b79d227873d1"
            ).fixtureBytes()
        assertContentEquals(
            "7cf27b188d034f7e8a52380304b51ac3c08969e277f21b35a60b48fc47669978".fixtureBytes(),
            DeviceCrypto.deriveSharedSecret(privateKey, peer),
        )
        assertFailsWith<IllegalArgumentException> { DeviceCrypto.deriveSharedSecret(privateKey + byteArrayOf(0), peer) }
    }
}

private fun ByteArray.toHex(): String = joinToString("") { it.toUByte().toString(16).padStart(2, '0') }

private fun String.fixtureBytes(): ByteArray = chunked(2).map { it.toInt(16).toByte() }.toByteArray()
