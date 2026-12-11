package com.metrolist.shared.utils

import com.metrolist.shared.cast.CastAuthProto
import com.metrolist.shared.cast.CastAuthResponse
import com.metrolist.shared.cast.castCertificateValidity
import com.metrolist.shared.cast.castCrlTrustRoots
import com.metrolist.shared.cast.decodeCastAuthResponse
import com.metrolist.shared.cast.validateCastTlsCertificate
import com.metrolist.shared.cast.verifyCastCertificateProof
import com.metrolist.shared.cast.verifyCastCredentials
import com.metrolist.shared.cast.verifyCastDeviceAuthResponse
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PlatformCryptoTest {
    @Test
    fun md5MatchesKnownVectors() {
        assertEquals("d41d8cd98f00b204e9800998ecf8427e", md5Hex(""))
        assertEquals("900150983cd24fb0d6963f7d28e17f72", md5Hex("abc"))
        assertEquals(
            "9e107d9d372bb6826bd81d3542a419d6",
            md5Hex("The quick brown fox jumps over the lazy dog"),
        )
        assertEquals(
            "e4d909c290d0fb1ca068ffaddf22cbd0",
            md5Hex("The quick brown fox jumps over the lazy dog."),
        )
        assertEquals("66ddcd97cfdeabb2f6fb8a999b4bc76f", md5Hex("é"))
        assertEquals("ef1772b6dff9a122358552954ad0df65", md5Hex("a".repeat(55)))
        assertEquals("3b0c8ac703f828b04c6c197006d17218", md5Hex("a".repeat(56)))
        assertEquals("b06521f39153d618550606be297466d5", md5Hex("a".repeat(63)))
        assertEquals("014842d480b571495a4a0363793f7367", md5Hex("a".repeat(64)))
        assertEquals("c743a45e0d2e6a95cb859adae0248435", md5Hex("a".repeat(65)))
        assertEquals("b15af9cdabbaea0516866a33d8fd0f98", md5Hex("a".repeat(80)))
    }

    @Test
    fun castCredentialSignaturesAndRootsMatchOpenScreenKnownAnswers() {
        val certificates = listOf(Base64.decode(CAST_GEN1_LEAF), Base64.decode(CAST_GEN1_ICA))
        val response = CastAuthResponse(Base64.decode(CAST_SIG_SHA256), certificates, ByteArray(16), 1, null)
        val message = "STRING".encodeToByteArray()
        assertTrue(verifyCastCredentials(response, message, 1459468800))
        assertTrue(verifyCastCredentials(response.copy(signature = Base64.decode(CAST_SIG_SHA1), hashAlgorithm = 0), message, 1459468800))
        assertFalse(verifyCastCredentials(response, "ALTERED".encodeToByteArray(), 1459468800))
        assertFalse(
            verifyCastCredentials(
                response.copy(
                    signature =
                        response.signature.copyOf().apply {
                            this[0] =
                                (this[0].toInt() xor 1).toByte()
                        },
                ),
                message,
                1459468800,
            ),
        )
        assertFalse(verifyCastCredentials(response.copy(certificates = certificates.take(1)), message, 1459468800))
        assertFalse(verifyCastCredentials(response, message, 1459468800, roots = castCrlTrustRoots()))
        assertFalse(
            verifyCastCredentials(
                response.copy(
                    certificates =
                        listOf(certificates[0].copyOf().apply { this[lastIndex] = (this[lastIndex].toInt() xor 1).toByte() }) +
                            certificates.drop(1),
                ),
                message,
                1459468800,
            ),
        )
        assertTrue(verifyCastCredentials(response, message, 2119478400)) // OpenScreen's March 2037 long-term grace case.
        assertFalse(verifyCastCredentials(response, message, 2592777600)) // Beyond the leaf's 15-year grace window.
    }

    @Test
    fun castTlsValidityAndNonceBindingRejectDetachedCredentials() {
        val tls = Base64.decode(CAST_TLS_CERT)
        assertEquals(1488347877L to 1488520677L, castCertificateValidity(tls))
        validateCastTlsCertificate(tls, 1488347877)
        validateCastTlsCertificate(tls, 1488520677)
        assertFails { validateCastTlsCertificate(tls, 1488347876) }
        assertFails { validateCastTlsCertificate(tls, 1488520678) }
        // A device credential has a valid X.509 interval but exceeds the four-day channel lifetime.
        assertFails { validateCastTlsCertificate(Base64.decode(CAST_GEN1_LEAF), 1488347877) }
        assertFails { castCertificateValidity(tls + byteArrayOf(0)) }
        val nonce = ByteArray(16) { it.toByte() }
        val detached = Base64.decode(CAST_UNBOUND_AUTH)
        decodeCastAuthResponse(detached, nonce)
        assertFails { decodeCastAuthResponse(detached, nonce.copyOf().apply { this[0] = 99 }) }
        assertFails { decodeCastAuthResponse(detached, byteArrayOf()) }
        assertFalse(verifyCastDeviceAuthResponse(detached, nonce.copyOf().apply { this[0] = 99 }, tls, 1488347877))
        // The upstream signature is over STRING, so it must never authenticate nonce plus TLS DER.
        assertFalse(verifyCastDeviceAuthResponse(detached, nonce, tls, 1488347877))
        assertFalse(verifyCastDeviceAuthResponse(byteArrayOf(), nonce, tls, 1488347877))
    }

    @Test
    fun castRevocationMatchesReducedOpenScreenFixtures() {
        // Original testsuite1.pb records 6, 16, 20, 23 and 19, in that order.
        val cases = CastAuthProto(Base64.decode(CAST_CRL_FIXTURES)).repeatedBytes(1)
        val expected = listOf(true, false, false, false, true)
        assertEquals(expected.size, cases.size)
        val roots = listOf(Base64.decode(CAST_TEST_ROOT))
        val crlRoots = listOf(Base64.decode(CAST_CRL_TEST_ROOT))
        cases.forEachIndexed { index, bytes ->
            val fixture = CastAuthProto(bytes)
            val accepted =
                runCatching {
                    verifyCastCertificateProof(fixture.repeatedBytes(2), fixture.bytes(3), fixture.integer(5).toLong(), roots, crlRoots)
                }.isSuccess
            assertEquals(expected[index], accepted, "OpenScreen revocation fixture $index")
        }
        val valid = CastAuthProto(cases.first())
        val invalidCrl = valid.bytes(3).copyOf().apply { this[lastIndex] = (this[lastIndex].toInt() xor 1).toByte() }
        // OpenScreen's optional policy accepts absent and unverifiable CRLs.
        verifyCastCertificateProof(valid.repeatedBytes(2), null, valid.integer(5).toLong(), roots, crlRoots)
        verifyCastCertificateProof(valid.repeatedBytes(2), invalidCrl, valid.integer(5).toLong(), roots, crlRoots)
        verifyCastCertificateProof(valid.repeatedBytes(2), invalidCrl + valid.bytes(3), valid.integer(5).toLong(), roots, crlRoots)
        cases.subList(1, 4).forEach { bytes ->
            val revoked = CastAuthProto(bytes)
            // These original bundles share the same chain and verification time.
            listOf(invalidCrl, valid.bytes(3)).forEach { prefix ->
                assertFails {
                    verifyCastCertificateProof(
                        revoked.repeatedBytes(2),
                        prefix + revoked.bytes(3),
                        revoked.integer(5).toLong(),
                        roots,
                        crlRoots,
                    )
                }
            }
        }
    }
}

// Reduced OpenScreen fixtures at 1da31f4a548b128d88695a8fe30e2db31eddcaf2.
// Copyright 2019 The Chromium Authors. BSD-3-Clause, see the bundled OpenScreen license.

private const val CAST_GEN1_LEAF =
    "MIIDrDCCApSgAwIBAgIEU8xPLDANBgkqhkiG9w0BAQUFADB9MQswCQYDVQQGEwJVUzETMBEGA1UECAwKQ2FsaWZvcm5pYTEWMBQG" +
        "A1UEBwwNTW91bnRhaW4gVmlldzETMBEGA1UECgwKR29vZ2xlIEluYzESMBAGA1UECwwJR29vZ2xlIFRWMRgwFgYDVQQDDA9FdXJl" +
        "a2EgR2VuMSBJQ0EwHhcNMTQwNzIwMjMyMjIwWhcNMzQwNzE1MjMyMjIwWjCBgTELMAkGA1UEBhMCVVMxEzARBgNVBAgTCkNhbGlm" +
        "b3JuaWExEzARBgNVBAoTCkdvb2dsZSBJbmMxFjAUBgNVBAcTDU1vdW50YWluIFZpZXcxEjAQBgNVBAsTCUdvb2dsZSBUVjEcMBoG" +
        "A1UEAxMTMlpaQkc5IEZBOEZDQTNFRjkxQTCCASIwDQYJKoZIhvcNAQEBBQADggEPADCCAQoCggEBAKV56Srec2ePlqDP6cqFPuwU" +
        "4MOs7MOcGDrvda6qy6tWC7BmsqipMA/hn77iUiBZsw3TbUQnVfmM4ZQ2RENzcrAJ68cmc+lPxmRr8x1Xu5FzZ+kcyU8glLLqdiXY" +
        "EKRboFhC7BM05O1XOLvzCls4zuZuMrGNFBW+YoBmFiXFYWBhapZC3RhhlSEZFuQWbb/MUSDzwr/CRbn4tKHMv4Fkw5HAnhLa+yXf" +
        "gCGwqOd9GejqUKsO/aajAHkM7lIHmvkthI4MVk0Koc+Ih487pgsOt18LqubZVEkbjCqpRpx1CGbErWnw2ptPvMCEC6e7mrYHcYgm" +
        "uzQ7m+eUlhthEUiTYC0CAwEAAaMvMC0wCQYDVR0TBAIwADALBgNVHQ8EBAMCB4AwEwYDVR0lBAwwCgYIKwYBBQUHAwIwDQYJKoZI" +
        "hvcNAQEFBQADggEBAGuKgGXHJXQ1M7P4uXB8wPPuT2h6g29YJ62rUvZ7BrlWTknJT0Owaw68zepLhFQ4ydIzbVV3hA2InCmP3U24" +
        "ZMxMJcA/9qNPAqPrtE1ZIQNIQh6slAdZa0qM6Us30/5fpUL6lgAfD1RIJxA4RWYZKP78SjJz1Lybx3Zbt0Jist9GtvaJGZjZrdPn" +
        "cnJKayGaIln8gzHd6MVEGZp7aIQZ2h4NDlnrwyhMFTjg1WvnmQJ63bEvjSyjMGhY0JOUaDp/UMxnExn+1+cYAW9LrosZXtRDNJTl" +
        "1zX4auAnNMHkt8uCF8Jhy80X2wU0fj85oYbRsm+jBMtRayznY1TR0WoPBAo="

private const val CAST_GEN1_ICA =
    "MIIDhzCCAm+gAwIBAgIBATANBgkqhkiG9w0BAQUFADB8MQswCQYDVQQGEwJVUzETMBEGA1UECAwKQ2FsaWZvcm5pYTEWMBQGA1UE" +
        "BwwNTW91bnRhaW4gVmlldzETMBEGA1UECgwKR29vZ2xlIEluYzESMBAGA1UECwwJR29vZ2xlIFRWMRcwFQYDVQQDDA5FdXJla2Eg" +
        "Um9vdCBDQTAeFw0xMjEyMTkwMDQ3MTJaFw0zMjEyMTQwMDQ3MTJaMH0xCzAJBgNVBAYTAlVTMRMwEQYDVQQIDApDYWxpZm9ybmlh" +
        "MRYwFAYDVQQHDA1Nb3VudGFpbiBWaWV3MRMwEQYDVQQKDApHb29nbGUgSW5jMRIwEAYDVQQLDAlHb29nbGUgVFYxGDAWBgNVBAMM" +
        "D0V1cmVrYSBHZW4xIElDQTCCASIwDQYJKoZIhvcNAQEBBQADggEPADCCAQoCggEBALwigL2A9johADuudl41fz3DZFxVlIY0LwWH" +
        "KM33aYwXs1CnuIL638dDLdZ+q6BvtxNygKRHFcEgmVDN7BRiCVukmM3SQbY2Tv/oLjIwSoGoQqNsmzNuyrL1U2bgJ1OGGoUepzk/" +
        "SneO+1RmZvtYVMBeOcf1UAYL4IrUzuFqVR+LFwDmaaMn5gglaTwSnY0FLNYuojHetFJQ1iBJ3nGg+a0gQBLx3SXr1ea4NvTWj3/K" +
        "Q9zXEFvmP1GKhbPz//YDLcsjT5ytGOeTBYysUpr3TOmZer5ufk0K48YcqZP6OqWRXRy9ZuvMYNyGdMrP+JIcmH1X+mFHnquAt+RI" +
        "gCqSxRsCAwEAAaMTMBEwDwYDVR0TBAgwBgEB/wIBATANBgkqhkiG9w0BAQUFAAOCAQEAi9Shsc9dzXtsSEpBH1MvGC0yRf+eq9Nz" +
        "Ph8i1+r6AeZzAw8rxiW7pe7F9UXLJBIqrcJdBfR69cKbEBZa0QpzxRY5oBDK0WiFnvueJoOOWPN3oE7l25e+LQBf9ZTbsZ1la/3w" +
        "0QRR38ySppktcfVN1SP+MxyptKvFvxq40YDvicniH5xMSDui+gIK3IQBiocC+1nup0wEfXSZh2olRK0WquxONRt8e4TJsT/hgnDl" +
        "DefZbfqVtsXkHugRm9iy86T9E/ODT/cHFCC7IqWmj9a126l0eOKTDeUjLwUX4LKXZzRND5x2Q3umIUpWBfYqfPJ/EpSCJikH8Ats" +
        "bHkUsHTVbA=="

private const val CAST_SIG_SHA1 =
    "Ctq1QFyOU4naZ0coq2QN7Lgf1nUol1/gEVE1KnDY9k3o0C7geXU6Jb9AD23RIOOCvQWHVwEedrf017MQSmyK+T3n62LpX3OrbiL1" +
        "WU3Eo5XDvnsEWjZn7nGy6GC+qiyQNtfwQijUKZ8wqhBPKuFyZ8y1RHt/iUWfw51q8Hh3bZ8TWDUJjHGvNEsYxwfS8gNI4kB1O+sz" +
        "dI0ztEXiWVaLx05gx+zI0zIWILDHDRRLaL95rX5HXV21jLbDJ7nYJXDAjRImUeit3vjoPkfQ3xF9NFCoiYlZk4o9iK/VHug0Lphi" +
        "OcEiBvc+mP1vOkXQtzrlqjg1LOl4ceLwb2CVwGBfww=="

private const val CAST_SIG_SHA256 =
    "KHPkhPyRNRgMlbl2huwO0N49CRgS820hnooUYJxxb9KGv0Z5Sz+Pw8QeuQa5PGoldmnTx3t10uDsvlEvWpKDttNv9AzitLbbCeU+" +
        "eHLjpFJM9A0o/cGkygnq+3uQHgAsyYq3X6gypY+cNRK32otoCGqKJDcqLbHlBsal+KyusUswaJXpZoZpVX+ism/hUzq2MOETZdtv" +
        "HorqeYjPMW0/chau4rFXINQRaK20mXJUgIuyxevMfyPyrw7+71Zxbgr3CP02JC02Ii7wgcT21MCExfmbGTMYePAAWO/9R1dsZPht" +
        "pkDCUN63lA5GI3J9EHkQaw8ld5ogd0gZ1VE/7Nw7rA=="

private const val CAST_TLS_CERT =
    "MIIC2jCCAcKgAwIBAgIEBiXWrTANBgkqhkiG9w0BAQsFADAvMS0wKwYDVQQDDCQ5NzQyOWI4Yi1hZjc3LTQyMmEtMmEwMi1lYmFm" +
        "ZDkyMGMzYTgwHhcNMTcwMzAxMDU1NzU3WhcNMTcwMzAzMDU1NzU3WjAvMS0wKwYDVQQDDCQ5NzQyOWI4Yi1hZjc3LTQyMmEtMmEw" +
        "Mi1lYmFmZDkyMGMzYTgwggEiMA0GCSqGSIb3DQEBAQUAA4IBDwAwggEKAoIBAQC8jArpY8JLJnQZX5szALDea46voDfoqsybDtG2" +
        "4oKs6/4qaiuNzAUYqlz0t4gld12AbhQQ6eWZP0028rVEbuOU+3LBSFMJ881whW22uV40YP7itd/VpnjIUtZiB/bBag3wgLtus4KC" +
        "HWZkfIV7v6pl+xiNwC6SVk1QrCs5o85d5SkydgpxcalvaEu1CvVcOFARTDUBEqcvmaekTzUEGH5yAz8wJtD/ieWu6CHIO7nKsoHn" +
        "VsYGCRZfR9pUGK1LD5pI6SIeRNwAeGEu760VdTzRMhaN/MTnqUNWIc792Jtzt1QEnpwjtwcLmTWCcg/cUrtl4DQEY04uhYjUCrIF" +
        "wqR9AgMBAAEwDQYJKoZIhvcNAQELBQADggEBAAasJXIWnDmG8i4n1589gK69Popjt8S60jLDFUA43Zi9J6ZT3WYpOspQ3/OIaMG7" +
        "SkEIudfFmBBm8G/FUPFpxTdj7rnbtCbaXkP1pWaKv18p4t0K1cBRf8sH8XCZlM13z4XyrgeS0fct5vMsheiVKS+xROKNNucMgggs" +
        "2FXqohs0nTftaJxRxDr5QrC9y0+deTelOM6AVZpf/NWaO8JPOzg3zaoPljvqdLCc0/LKoJBhPiWEgqoYeKB42IXwRR3P/Dv23f47" +
        "7zy+WZ1BI00usWRXjJ9owyGXvEAUhQLhAhe+NFzk1V/KTnow+x6ZsDYYBa3yWm98ftxJQyBj2qiEK+0="

private const val CAST_UNBOUND_AUTH =
    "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"

private const val CAST_CRL_FIXTURES =
    "CpUaCihWYWxpZCBjZXJ0LCB2YWxpZCBwYXRoLCB2YWxpZCBlbXB0eSBDUkwuEvMHMIID7zCCAtegAwIBAgIBHjANBgkqhkiG9w0B" +
        "AQsFADCBgDELMAkGA1UEBhMCVVMxEzARBgNVBAgMCkNhbGlmb3JuaWExFjAUBgNVBAcMDU1vdW50YWluIFZpZXcxEzARBgNVBAoM" +
        "Ckdvb2dsZSBJbmMxDTALBgNVBAsMBENhc3QxIDAeBgNVBAMMF0Nhc3QgVGVzdCBVbnRydXN0ZWQgSUNBMB4XDTE1MDEyMjAwMDIz" +
        "NVoXDTM1MDExNzAwMDIzNVowgYMxCzAJBgNVBAYTAlVTMRMwEQYDVQQIDApDYWxpZm9ybmlhMRYwFAYDVQQHDA1Nb3VudGFpbiBW" +
        "aWV3MRMwEQYDVQQKDApHb29nbGUgSW5jMQ0wCwYDVQQLDARDYXN0MSMwIQYDVQQDDBpDYXN0IFRlc3QgVW50cnVzdGVkIERldmlj" +
        "ZTCCASIwDQYJKoZIhvcNAQEBBQADggEPADCCAQoCggEBALtoy5SayotBQIq3UG3kydHVx4H2xkR+zLPevHdol4j1zkDM9Y/S0UQ7" +
        "pYtU0wUCs9wE7rEXMSxtv7wjpvJVfcHzlH5l8rVf/MOR+5Hy0E+IMxpW+d7y04+pWB4f4g6ZrDtsMpOJN2jDeuYoEo7POqIQZNX4" +
        "azGZPYhWBByTfl7jnO2m4zwTVrwMOTL/TT4qbrluTWE1Leis7b1+6GYhfIwpF7G30jYLu6GokXMydnXMh22ouVN4C5oIAQwJszSs" +
        "Qhzs0rtQCZy3Y0GqZalHDIi99+SUxj5Haa2ImZuOb9QkGVkKIql9vvkm0XVoB+B/iuZy+dRcs2YhqF4sURd2hqsCAwEAAaNvMG0w" +
        "CQYDVR0TBAIwADAdBgNVHQ4EFgQUdEsIk16ewBl7uQ4Xg4cQuJe0ReswHwYDVR0jBBgwFoAUa37lyrLN5fFxFIbi5S1mqFmoVIgw" +
        "CwYDVR0PBAQDAgeAMBMGA1UdJQQMMAoGCCsGAQUFBwMCMA0GCSqGSIb3DQEBCwUAA4IBAQBseoL4Guzo7UU/EtTVjyyEG5kq0+Vs" +
        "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" +
        "yXAxdB166TPT/M7TR3sAljg9lP2rf6NelIe7wDc52+3CvTXlHtx7zXh9ggcgASjhvJC7BQrbGgpMVmFsaWQgY2VydCwgdmFsaWQg" +
        "cGF0aCwgdmFsaWQgQ1JMIHRoYXQgcmV2b2tlcyB0aGUgZGV2aWNlIGNlcnQgYnkgU1BLSSBoYXNoLhLzBzCCA+8wggLXoAMCAQIC" +
        "AR4wDQYJKoZIhvcNAQELBQAwgYAxCzAJBgNVBAYTAlVTMRMwEQYDVQQIDApDYWxpZm9ybmlhMRYwFAYDVQQHDA1Nb3VudGFpbiBW" +
        "aWV3MRMwEQYDVQQKDApHb29nbGUgSW5jMQ0wCwYDVQQLDARDYXN0MSAwHgYDVQQDDBdDYXN0IFRlc3QgVW50cnVzdGVkIElDQTAe" +
        "Fw0xNTAxMjIwMDAyMzVaFw0zNTAxMTcwMDAyMzVaMIGDMQswCQYDVQQGEwJVUzETMBEGA1UECAwKQ2FsaWZvcm5pYTEWMBQGA1UE" +
        "BwwNTW91bnRhaW4gVmlldzETMBEGA1UECgwKR29vZ2xlIEluYzENMAsGA1UECwwEQ2FzdDEjMCEGA1UEAwwaQ2FzdCBUZXN0IFVu" +
        "dHJ1c3RlZCBEZXZpY2UwggEiMA0GCSqGSIb3DQEBAQUAA4IBDwAwggEKAoIBAQC7aMuUmsqLQUCKt1Bt5MnR1ceB9sZEfsyz3rx3" +
        "aJeI9c5AzPWP0tFEO6WLVNMFArPcBO6xFzEsbb+8I6byVX3B85R+ZfK1X/zDkfuR8tBPiDMaVvne8tOPqVgeH+IOmaw7bDKTiTdo" +
        "w3rmKBKOzzqiEGTV+GsxmT2IVgQck35e45ztpuM8E1a8DDky/00+Km65bk1hNS3orO29fuhmIXyMKRext9I2C7uhqJFzMnZ1zIdt" +
        "qLlTeAuaCAEMCbM0rEIc7NK7UAmct2NBqmWpRwyIvffklMY+R2mtiJmbjm/UJBlZCiKpfb75JtF1aAfgf4rmcvnUXLNmIaheLFEX" +
        "doarAgMBAAGjbzBtMAkGA1UdEwQCMAAwHQYDVR0OBBYEFHRLCJNensAZe7kOF4OHELiXtEXrMB8GA1UdIwQYMBaAFGt+5cqyzeXx" +
        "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" +
        "C2vuAVd1FLKyuRLaGggs+ti87S2f2nrPM5OervyMEa5up4JLMfR/W2zwmUAwUMIe1fV9bjOEJahp5sfGOlw8jg1v5PFrWd6yawfx" +
        "Fsne8cwI6NQl54+4Sbb2BF5RJC9fVtWiU4Py9xdpTMVxJn5L4hFvPAWoj8Tym2k9g/ez87X859xp5EW8ChJrt/wd84RHftyzh6GJ" +
        "nxsrio+ftRiToJ8nv4lJBCAEKOG8kLsFCtEaCjxWYWxpZCBDUkwgd2l0aCBhIHNlcmlhbCBudW1iZXIgcmFuZ2UgdGhhdCBlbmRz" +
        "IHdpdGggdGhlIElDQS4S8wcwggPvMIIC16ADAgECAgEeMA0GCSqGSIb3DQEBCwUAMIGAMQswCQYDVQQGEwJVUzETMBEGA1UECAwK" +
        "Q2FsaWZvcm5pYTEWMBQGA1UEBwwNTW91bnRhaW4gVmlldzETMBEGA1UECgwKR29vZ2xlIEluYzENMAsGA1UECwwEQ2FzdDEgMB4G" +
        "A1UEAwwXQ2FzdCBUZXN0IFVudHJ1c3RlZCBJQ0EwHhcNMTUwMTIyMDAwMjM1WhcNMzUwMTE3MDAwMjM1WjCBgzELMAkGA1UEBhMC" +
        "VVMxEzARBgNVBAgMCkNhbGlmb3JuaWExFjAUBgNVBAcMDU1vdW50YWluIFZpZXcxEzARBgNVBAoMCkdvb2dsZSBJbmMxDTALBgNV" +
        "BAsMBENhc3QxIzAhBgNVBAMMGkNhc3QgVGVzdCBVbnRydXN0ZWQgRGV2aWNlMIIBIjANBgkqhkiG9w0BAQEFAAOCAQ8AMIIBCgKC" +
        "AQEAu2jLlJrKi0FAirdQbeTJ0dXHgfbGRH7Ms968d2iXiPXOQMz1j9LRRDuli1TTBQKz3ATusRcxLG2/vCOm8lV9wfOUfmXytV/8" +
        "w5H7kfLQT4gzGlb53vLTj6lYHh/iDpmsO2wyk4k3aMN65igSjs86ohBk1fhrMZk9iFYEHJN+XuOc7abjPBNWvAw5Mv9NPipuuW5N" +
        "YTUt6KztvX7oZiF8jCkXsbfSNgu7oaiRczJ2dcyHbai5U3gLmggBDAmzNKxCHOzSu1AJnLdjQaplqUcMiL335JTGPkdprYiZm45v" +
        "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" +
        "QXCF4LbYp6Shuh0HtPr/glaqzxqAAh/aazdptf//GJRNcSwoP4lyfVEFbeXJwyElMrtGGs2oPhWpR4evxsycZxy1QRZ4KzbMxyJ+" +
        "pOypW4H7reo0PvkFFoXIRzvNwo7vfnvJqPB5/Z52eCiKEZJ27mpmc+n9MLebcuTAegHyX0WCG1L5362SLg93GNrSpJ1xIErIKaji" +
        "Sn49E0A0b1rzYRBfW7a2pqOyBQ+IFvmfojtuhNisTS7Q9g3vl97+G7QTiOHnN9PajbnuhB4oIzwlu2deQSBWqIZHIvV0bP0/Rfey" +
        "LbTE9WMGwLz8Vck19xYGPoV/q4et7scFOl8RjM+1Gz7BKGQiRgLD9KX0/SW0SrtlpMbSJ1EgBCjhvJC7BQrsGgpOVmFsaWQgQ1JM" +
        "IHdpdGggYSBzZXJpYWwgbnVtYmVyIHJhbmdlIHRoYXQgY292ZXJzIGFsbCA2NC1iaXQgdW5zaWduZWQgaW50ZWdlcnMuEvMHMIID" +
        "7zCCAtegAwIBAgIBHjANBgkqhkiG9w0BAQsFADCBgDELMAkGA1UEBhMCVVMxEzARBgNVBAgMCkNhbGlmb3JuaWExFjAUBgNVBAcM" +
        "DU1vdW50YWluIFZpZXcxEzARBgNVBAoMCkdvb2dsZSBJbmMxDTALBgNVBAsMBENhc3QxIDAeBgNVBAMMF0Nhc3QgVGVzdCBVbnRy" +
        "dXN0ZWQgSUNBMB4XDTE1MDEyMjAwMDIzNVoXDTM1MDExNzAwMDIzNVowgYMxCzAJBgNVBAYTAlVTMRMwEQYDVQQIDApDYWxpZm9y" +
        "bmlhMRYwFAYDVQQHDA1Nb3VudGFpbiBWaWV3MRMwEQYDVQQKDApHb29nbGUgSW5jMQ0wCwYDVQQLDARDYXN0MSMwIQYDVQQDDBpD" +
        "YXN0IFRlc3QgVW50cnVzdGVkIERldmljZTCCASIwDQYJKoZIhvcNAQEBBQADggEPADCCAQoCggEBALtoy5SayotBQIq3UG3kydHV" +
        "x4H2xkR+zLPevHdol4j1zkDM9Y/S0UQ7pYtU0wUCs9wE7rEXMSxtv7wjpvJVfcHzlH5l8rVf/MOR+5Hy0E+IMxpW+d7y04+pWB4f" +
        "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" +
        "uwU="

private const val CAST_TEST_ROOT =
    "MIID5TCCAs2gAwIBAgIBHDANBgkqhkiG9w0BAQsFADCBhDELMAkGA1UEBhMCVVMxEzARBgNVBAgMCkNhbGlmb3JuaWExFjAUBgNV" +
        "BAcMDU1vdW50YWluIFZpZXcxEzARBgNVBAoMCkdvb2dsZSBJbmMxDTALBgNVBAsMBENhc3QxJDAiBgNVBAMMG0Nhc3QgVGVzdCBV" +
        "bnRydXN0ZWQgUm9vdCBDQTAeFw0xNTAxMjEyMzQxMjZaFw0zNTAxMTYyMzQxMjZaMIGEMQswCQYDVQQGEwJVUzETMBEGA1UECAwK" +
        "Q2FsaWZvcm5pYTEWMBQGA1UEBwwNTW91bnRhaW4gVmlldzETMBEGA1UECgwKR29vZ2xlIEluYzENMAsGA1UECwwEQ2FzdDEkMCIG" +
        "A1UEAwwbQ2FzdCBUZXN0IFVudHJ1c3RlZCBSb290IENBMIIBIjANBgkqhkiG9w0BAQEFAAOCAQ8AMIIBCgKCAQEAweRMLuCsXNrh" +
        "t+D+9Rkqa+u1jZzd9tlfhGT4qUsHVXhz9xQ4OJQTcNmHI9SRwpPRP4atp/Y56XjAuD4yQOyDTKJHlnWv/B01GwDamqVszRsECua9" +
        "qeRdZ3F9YMjhWSfD8YeFabHo5DmShNvflnG4W6nvs97UpsZMy0sC2YTRRxpF2F2frglpORxK0fCaiFlURI5YllgkDNWavHuBLCxV" +
        "UqwGN31SiVgZzf71VRdX48JHw75hWZ+G/FEgEROtYtE7tFWDXj0m0MgNNi5rhq9szF2Zj5MYR9/5Kc1rxl0/ARW1Bg30zkohqjZP" +
        "RaDKsZR4Sbc6ySMBWIcQhU9uupBA7wIDAQABo2AwXjAPBgNVHRMECDAGAQH/AgECMB0GA1UdDgQWBBTMxM6O1HMiTQ+8jPv1VfFh" +
        "pTiQyTAfBgNVHSMEGDAWgBTMxM6O1HMiTQ+8jPv1VfFhpTiQyTALBgNVHQ8EBAMCAQYwDQYJKoZIhvcNAQELBQADggEBAKm8OAmk" +
        "K1Ysre0y+5pxYo0SPf8tmoRwmglaCymof2+Rk52TzEyj2J11gSfEFsSOJZelzj4zKhpvA2i5NQ7umdXgltlZe6e5jYZ9XVR9uUis" +
        "/lfdUJTHa/Qp9OuaqmO7kWRStFZ94nM7ZZ4OwIwsRPMStRxOQYA/ohfG8lPmSJRdrrl8ck9/d0M3+NwFjawLfWF9ffxZbwRSNbDc" +
        "6q3O/hU2Ci55Drehk2E0mkcNwWu2rtKbAfNr/1vU+QNegRrnkCjo5X12FcJzRqPCvUFR/lfvWG6xlILqwPGab/gxAMPOIk8oW6Hi" +
        "F7Ucutjec+yiPcwS/vWuyfqnTuMLTiQYp/A="

private const val CAST_CRL_TEST_ROOT =
    "MIID7jCCAtagAwIBAgICAJEwDQYJKoZIhvcNAQELBQAwgYgxCzAJBgNVBAYTAlVTMRMwEQYDVQQIDApDYWxpZm9ybmlhMRYwFAYD" +
        "VQQHDA1Nb3VudGFpbiBWaWV3MRMwEQYDVQQKDApHb29nbGUgSW5jMQ0wCwYDVQQLDARDYXN0MSgwJgYDVQQDDB9DYXN0IENSTCBU" +
        "ZXN0IFVudHJ1c3RlZCBSb290IENBMB4XDTE2MDUyNTIxMDAwNloXDTM2MDUyMDIxMDAwNlowgYgxCzAJBgNVBAYTAlVTMRMwEQYD" +
        "VQQIDApDYWxpZm9ybmlhMRYwFAYDVQQHDA1Nb3VudGFpbiBWaWV3MRMwEQYDVQQKDApHb29nbGUgSW5jMQ0wCwYDVQQLDARDYXN0" +
        "MSgwJgYDVQQDDB9DYXN0IENSTCBUZXN0IFVudHJ1c3RlZCBSb290IENBMIIBIjANBgkqhkiG9w0BAQEFAAOCAQ8AMIIBCgKCAQEA" +
        "tcG+1DQs19+ZIalLVsMueCENqKmgTC1iy0/FoKdHHJ0q62HR1MwkI+URDxiBKlZBMG+EBAm6D+zXL8bExJEtym12VLKyWlnBPRfy" +
        "f4AiuTnFwHR0nXC5x2DjhJWgSattj8y5OsndT1A3nrDAbyKMqYJWJo/hs+a0ub5Ng+D01C8Qm3/JT3dvoAI0Gs6+4w4lA7rbsbz6" +
        "7AHCwPT1Vbl778CKUv71B88t+jf+TFTyh+ky7gRs1vr8UZQh5UPLiQIHs1vcCRjMVZyJPv8ybJOH9xhzfG/KV0G90lsSYHWnRMN4" +
        "NZgSth48JXITLJ36dIERKMxVk0ZCF1pG7lcXJoNMGwIDAQABo2AwXjAPBgNVHRMECDAGAQH/AgEBMB0GA1UdDgQWBBRWR6MSptu3" +
        "8/HkaGLLAUX9KwJzaDAfBgNVHSMEGDAWgBRWR6MSptu38/HkaGLLAUX9KwJzaDALBgNVHQ8EBAMCAgQwDQYJKoZIhvcNAQELBQAD" +
        "ggEBACLOVjHN4Ky0r3CKCmBNqBaBEc+2z4mHhuyOcrO8AbQpsYhIZc18j6BvBbhgKGAbjWHr5aXAtRGNTXNzOoKpOf5aVChpHOye" +
        "txw9AtEzHILMFA3Jx6t9wIkx/wIXitA35dwDNNUHpw+M7D5HXanpEm0MjYknc5xMiJdmn092W6/mQN6Dsd41Lq6ekdqjN6WJKlep" +
        "mEDy5Y6tRE32wFXIcdylgUo7Fzz9QHcMJmXa7NqXGaAWmRHQKw0sWDCadhhP0DwkS5ZRfoLOoWz6+1o8wh08J/LqFyxeq5FF0zXQ" +
        "3KdB4OM+I9tjqPz7djdZ+LIx5W3P+heE2RYvl5CMg/Jvgu0="
