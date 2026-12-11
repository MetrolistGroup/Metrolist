@file:OptIn(ExperimentalForeignApi::class)

package com.metrolist.shared.cast

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.readBytes
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.CoreCrypto.CC_SHA256
import platform.CoreCrypto.CC_SHA256_DIGEST_LENGTH
import platform.CoreFoundation.CFArrayAppendValue
import platform.CoreFoundation.CFArrayCreateMutable
import platform.CoreFoundation.CFDataCreate
import platform.CoreFoundation.CFDataGetBytePtr
import platform.CoreFoundation.CFDataGetLength
import platform.CoreFoundation.CFDataRef
import platform.CoreFoundation.CFDateCreate
import platform.CoreFoundation.CFErrorGetCode
import platform.CoreFoundation.CFErrorRefVar
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.kCFAbsoluteTimeIntervalSince1970
import platform.Security.SecCertificateCopyData
import platform.Security.SecCertificateCopyKey
import platform.Security.SecCertificateCreateWithData
import platform.Security.SecCertificateRef
import platform.Security.SecKeyIsAlgorithmSupported
import platform.Security.SecKeyVerifySignature
import platform.Security.SecPolicyCreateBasicX509
import platform.Security.SecRandomCopyBytes
import platform.Security.SecTrustCreateWithCertificates
import platform.Security.SecTrustEvaluateWithError
import platform.Security.SecTrustGetCertificateAtIndex
import platform.Security.SecTrustGetCertificateCount
import platform.Security.SecTrustRefVar
import platform.Security.SecTrustSetAnchorCertificates
import platform.Security.SecTrustSetAnchorCertificatesOnly
import platform.Security.SecTrustSetNetworkFetchAllowed
import platform.Security.SecTrustSetVerifyDate
import platform.Security.errSecCertificateExpired
import platform.Security.errSecCertificateNotValidYet
import platform.Security.errSecSuccess
import platform.Security.kSecKeyAlgorithmRSASignatureMessagePKCS1v15SHA1
import platform.Security.kSecKeyAlgorithmRSASignatureMessagePKCS1v15SHA256
import platform.Security.kSecKeyOperationTypeVerify
import platform.Security.kSecRandomDefault
import kotlin.time.Clock
import kotlin.time.TimeSource

internal actual fun authenticateCastReceiver(socket: CastSocket): CastReceiverPolicy {
    require(socket is IosCastSocket)
    val connection = socket.connection
    val started = TimeSource.Monotonic.markNow()
    connection.setDeadline(timeoutMs = 8_000)
    return try {
        val peerCertificate = checkNotNull(connection.peerCertificate()).castBytes()
        require(peerCertificate.size in 1..MAX_CAST_CERT_SIZE)
        val nonce = ByteArray(16)
        nonce.usePinned { check(SecRandomCopyBytes(kSecRandomDefault, nonce.size.toULong(), it.addressOf(0)) == errSecSuccess) }
        val challenge = encodeCastWireMessage(CastWireMessage("sender-0", "receiver-0", CAST_AUTH_NAMESPACE, "", castAuthChallenge(nonce)))
        socket.write(castFrameHeader(challenge.size, littleEndian = false) + challenge)
        val size = checkNotNull(readCastFrameSize(socket, littleEndian = false))
        require(size in 1..MAX_CAST_AUTH_SIZE)
        val payload = decodeCastAuthPayload(socket.readUpTo(size).also { require(it.size == size) })
        val policy = verifiedCastDeviceAuthResponse(payload, nonce, peerCertificate, Clock.System.now().epochSeconds)
        check(started.elapsedNow().inWholeMilliseconds < 8_000)
        policy
    } catch (error: Throwable) {
        socket.close()
        throw error
    } finally {
        connection.setDeadline(timeoutMs = 0)
    }
}

internal fun verifyCastDeviceAuthResponse(
    bytes: ByteArray,
    nonce: ByteArray,
    peerCertificate: ByteArray,
    now: Long,
): Boolean = runCatching { verifiedCastDeviceAuthResponse(bytes, nonce, peerCertificate, now) }.isSuccess

private fun verifiedCastDeviceAuthResponse(
    bytes: ByteArray,
    nonce: ByteArray,
    peerCertificate: ByteArray,
    now: Long,
): CastReceiverPolicy {
    val response = decodeCastAuthResponse(bytes, nonce)
    validateCastTlsCertificate(peerCertificate, now)
    val chain = verifiedCastCredentials(response, nonce + peerCertificate, now, castDeviceTrustRoots(), castCrlTrustRoots())
    return if (chain.any { it.audioOnly }) CastReceiverPolicy.AUDIO_ONLY else CastReceiverPolicy.UNRESTRICTED
}

internal fun validateCastTlsCertificate(
    peerCertificate: ByteArray,
    now: Long,
) {
    val (notBefore, notAfter) = castCertificateValidity(peerCertificate)
    require(notBefore <= now && now <= notAfter && notAfter - now <= 4 * 24 * 60 * 60)
}

internal fun verifyCastCertificateProof(
    certificates: List<ByteArray>,
    crl: ByteArray?,
    now: Long,
    roots: List<ByteArray> = castDeviceTrustRoots(),
    crlRoots: List<ByteArray> = castCrlTrustRoots(),
): List<CastCertificate> {
    val chain = verifiedCastChain(certificates, roots, now, allowGrace = true)
    // Keep optional handling of unverifiable CRLs, but enforce every validated entry.
    crl?.let { parseCastCrls(it, crlRoots, now) }?.forEach { it.check(chain, now) }
    return chain
}

internal fun verifyCastCredentials(
    response: CastAuthResponse,
    signedData: ByteArray,
    now: Long,
    roots: List<ByteArray> = castDeviceTrustRoots(),
    crlRoots: List<ByteArray> = castCrlTrustRoots(),
): Boolean = runCatching { verifiedCastCredentials(response, signedData, now, roots, crlRoots) }.isSuccess

private fun verifiedCastCredentials(
    response: CastAuthResponse,
    signedData: ByteArray,
    now: Long,
    roots: List<ByteArray>,
    crlRoots: List<ByteArray>,
): List<CastCertificate> {
    val chain = verifyCastCertificateProof(response.certificates, response.crl, now, roots, crlRoots)
    require(response.hashAlgorithm in 0..1)
    check(verifyCastSignature(response.certificates.first(), signedData, response.signature, response.hashAlgorithm))
    return chain
}

private class CastChainFailure(
    val dateInvalid: Boolean,
) : IllegalStateException("Cast certificate chain rejected")

private fun verifiedCastChain(
    certificates: List<ByteArray>,
    roots: List<ByteArray>,
    now: Long,
    allowGrace: Boolean,
): List<CastCertificate> {
    require(certificates.size in 1..MAX_CAST_CERT_COUNT && certificates.all { it.size in 1..MAX_CAST_CERT_SIZE })
    return try {
        trustedCastChainAt(certificates, roots, now)
    } catch (error: CastChainFailure) {
        if (!allowGrace || !error.dateInvalid) throw error
        val parsed = certificates.map(::CastCertificate)
        val earliestExpiry = parsed.minOf { it.notAfter }
        val leafExpiry = parsed.first().notAfter
        require(parsed.all { it.notAfter - it.notBefore > 5L * 365 * 24 * 60 * 60 })
        require(earliestExpiry <= now && now <= leafExpiry + 15L * 365 * 24 * 60 * 60)
        trustedCastChainAt(certificates, roots, earliestExpiry - 7L * 24 * 60 * 60)
    }
}

private fun trustedCastChainAt(
    certificates: List<ByteArray>,
    roots: List<ByteArray>,
    now: Long,
): List<CastCertificate> =
    memScoped {
        val references = mutableListOf<SecCertificateRef>()
        val input = checkNotNull(CFArrayCreateMutable(null, 0, null))
        val anchors = checkNotNull(CFArrayCreateMutable(null, 0, null))
        val policy = checkNotNull(SecPolicyCreateBasicX509())
        val date = checkNotNull(CFDateCreate(null, now.toDouble() - kCFAbsoluteTimeIntervalSince1970))
        val trust = alloc<SecTrustRefVar>().apply { value = null }
        try {
            for ((bytes, array) in certificates.map { it to input } + roots.map { it to anchors }) {
                val data = bytes.cfData()
                val certificate =
                    try {
                        checkNotNull(SecCertificateCreateWithData(null, data))
                    } finally {
                        CFRelease(data)
                    }
                references += certificate
                CFArrayAppendValue(array, certificate)
            }
            check(SecTrustCreateWithCertificates(input, policy, trust.ptr) == errSecSuccess)
            val nativeTrust = checkNotNull(trust.value)
            check(SecTrustSetAnchorCertificates(nativeTrust, anchors) == errSecSuccess)
            check(SecTrustSetAnchorCertificatesOnly(nativeTrust, true) == errSecSuccess)
            check(SecTrustSetNetworkFetchAllowed(nativeTrust, false) == errSecSuccess)
            check(SecTrustSetVerifyDate(nativeTrust, date) == errSecSuccess)
            val failure = alloc<CFErrorRefVar>().apply { value = null }
            val valid = SecTrustEvaluateWithError(nativeTrust, failure.ptr)
            val code = failure.value?.let { CFErrorGetCode(it).also { _ -> CFRelease(it) } }
            if (!valid) throw CastChainFailure(code == errSecCertificateExpired.toLong() || code == errSecCertificateNotValidYet.toLong())
            val count = SecTrustGetCertificateCount(nativeTrust).toInt()
            require(count in 2..MAX_CAST_CERT_COUNT + 1)
            val chain =
                (0 until count).map { index ->
                    val certificate = checkNotNull(SecTrustGetCertificateAtIndex(nativeTrust, index.toLong()))
                    val data = checkNotNull(SecCertificateCopyData(certificate))
                    try {
                        CastCertificate(data.castBytes())
                    } finally {
                        CFRelease(data)
                    }
                }
            require(chain.first().der.contentEquals(certificates.first()))
            require(roots.any { it.contentEquals(chain.last().der) })
            require(chain.dropLast(1).all { item -> certificates.any { it.contentEquals(item.der) } })
            require(chain.first().digitalSignature)
            chain.dropLast(1).forEach { require(it.notBefore <= now && now <= it.notAfter) }
            for (index in 1 until chain.size) {
                val issuer = chain[index]
                require(issuer.isCa && issuer.certificateSign != false && issuer.caCriticalExtensionsSupported)
                issuer.pathLength?.let { limit -> require(chain.subList(1, index).count { !it.selfIssued } <= limit) }
            }
            chain
        } finally {
            trust.value?.let { CFRelease(it) }
            CFRelease(date)
            CFRelease(policy)
            CFRelease(input)
            CFRelease(anchors)
            references.forEach { CFRelease(it) }
        }
    }

private fun verifyCastSignature(
    certificate: ByteArray,
    bytes: ByteArray,
    signature: ByteArray,
    hashAlgorithm: Int,
): Boolean {
    val der = certificate.cfData()
    val cert =
        try {
            checkNotNull(SecCertificateCreateWithData(null, der))
        } finally {
            CFRelease(der)
        }
    try {
        val key = checkNotNull(SecCertificateCopyKey(cert))
        try {
            val algorithm =
                when (hashAlgorithm) {
                    0 -> kSecKeyAlgorithmRSASignatureMessagePKCS1v15SHA1
                    1 -> kSecKeyAlgorithmRSASignatureMessagePKCS1v15SHA256
                    else -> return false
                }
            if (!SecKeyIsAlgorithmSupported(key, kSecKeyOperationTypeVerify, algorithm)) return false
            val data = bytes.cfData()
            val proof = signature.cfData()
            try {
                return SecKeyVerifySignature(key, algorithm, data, proof, null)
            } finally {
                CFRelease(data)
                CFRelease(proof)
            }
        } finally {
            CFRelease(key)
        }
    } finally {
        CFRelease(cert)
    }
}

private data class CastRevokedRange(
    val issuer: ByteArray,
    val first: ULong,
    val last: ULong,
)

private class CastCrl(
    val before: ULong,
    val after: ULong,
    val hashes: List<ByteArray>,
    val ranges: List<CastRevokedRange>,
) {
    fun check(
        chain: List<CastCertificate>,
        now: Long,
    ) {
        require(now >= 0 && now.toULong() in before..after)
        chain.forEachIndexed { index, certificate ->
            val hash = certificate.spki.castSha256()
            require(hashes.none { it.contentEquals(hash) })
            if (index > 0) {
                val serial = chain[index - 1].serial
                if (serial != null) require(ranges.none { it.issuer.contentEquals(hash) && serial in it.first..it.last })
            }
        }
    }
}

private fun parseCastCrls(
    bytes: ByteArray,
    roots: List<ByteArray>,
    now: Long,
): List<CastCrl> =
    runCatching {
        val bundle = CastAuthProto(bytes).repeatedBytes(1)
        require(bundle.size <= 32)
        bundle.mapNotNull { entry ->
            runCatching {
                val crl = CastAuthProto(entry)
                val tbsBytes = crl.bytes(1)
                val tbs = CastAuthProto(tbsBytes)
                require(tbs.integer(1) == 0uL)
                val signer = crl.bytes(2)
                val chain = verifiedCastChain(listOf(signer), roots, now, allowGrace = false)
                require(verifyCastSignature(signer, tbsBytes, crl.bytes(3), 1))
                val before = tbs.integer(2)
                val declaredAfter = tbs.integer(3)
                require(before <= 253402300799uL && declaredAfter <= 253402300799uL)
                val after = minOf(declaredAfter, chain.first().notAfter.toULong())
                require(before <= after && now >= 0 && now.toULong() in before..after)
                val hashes = tbs.repeatedBytes(4)
                require(hashes.all { it.size == 32 })
                val ranges =
                    tbs.repeatedBytes(5).map { range ->
                        val fields = CastAuthProto(range)
                        val issuer = fields.bytes(1)
                        val first = fields.integer(2)
                        val last = fields.integer(3)
                        require(issuer.size == 32 && first <= last)
                        CastRevokedRange(issuer, first, last)
                    }
                CastCrl(before, after, hashes, ranges)
            }.getOrNull()
        }
    }.getOrDefault(emptyList())

private fun ByteArray.cfData(): CFDataRef =
    usePinned {
        checkNotNull(CFDataCreate(null, if (isEmpty()) null else it.addressOf(0).reinterpret(), size.toLong()))
    }

private fun CFDataRef.castBytes(): ByteArray {
    val length = CFDataGetLength(this)
    require(length in 1..MAX_CAST_CERT_SIZE.toLong())
    return checkNotNull(CFDataGetBytePtr(this)).readBytes(length.toInt())
}

private fun ByteArray.castSha256(): ByteArray {
    val hash = ByteArray(CC_SHA256_DIGEST_LENGTH)
    usePinned { input ->
        hash.usePinned { output ->
            check(CC_SHA256(input.addressOf(0), size.toUInt(), output.addressOf(0).reinterpret()) != null)
        }
    }
    return hash
}
