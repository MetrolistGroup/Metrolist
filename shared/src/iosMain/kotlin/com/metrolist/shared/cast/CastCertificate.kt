package com.metrolist.shared.cast

import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant

internal fun castCertificateValidity(der: ByteArray): Pair<Long, Long> {
    require(der.size in 1..MAX_CAST_CERT_SIZE)
    val certificate = der.derValue(0x30).children()
    require(certificate.size == 3 && certificate[0].tag == 0x30)
    val tbs = certificate[0].children()
    val start = if (tbs.first().tag == 0xa0) 1 else 0
    val validity = tbs[start + 3].also { require(it.tag == 0x30) }.children()
    require(validity.size == 2)
    return validity[0].time() to validity[1].time()
}

// Security builds and verifies the chain. These bounded DER reads supply Cast-specific checks unavailable on iOS 15.
internal class CastCertificate(
    val der: ByteArray,
) {
    val notBefore: Long
    val notAfter: Long
    val spki: ByteArray
    val serial: ULong?
    val selfIssued: Boolean
    val digitalSignature: Boolean
    val certificateSign: Boolean?
    val isCa: Boolean
    val pathLength: Int?
    val caCriticalExtensionsSupported: Boolean
    val audioOnly: Boolean

    init {
        require(der.size in 1..MAX_CAST_CERT_SIZE)
        val certificate = der.derValue(0x30).children()
        require(certificate.size == 3 && certificate[2].tag == 3)
        val tbs = certificate[0].also { require(it.tag == 0x30) }.children()
        val start = if (tbs.first().tag == 0xa0) 1 else 0
        require(tbs.size >= start + 6)
        serial = tbs[start].also { require(it.tag == 2) }.unsignedInteger()
        require(tbs[start + 1].encoded.contentEquals(certificate[1].encoded))
        val algorithm = certificate[1].also { require(it.tag == 0x30) }.children()
        require(algorithm.size in 1..2 && algorithm[0].tag == 6)
        val rsaSignaturePrefix = byteArrayOf(42, -122, 72, -122, -9, 13, 1, 1)
        require(algorithm[0].content.size == 9 && algorithm[0].content.copyOf(8).contentEquals(rsaSignaturePrefix))
        require(algorithm[0].content.last().toInt() in listOf(5, 11, 12, 13))
        require(algorithm.size == 1 || (algorithm[1].tag == 5 && algorithm[1].content.isEmpty()))
        selfIssued = tbs[start + 2].encoded.contentEquals(tbs[start + 4].encoded)
        val validity = tbs[start + 3].also { require(it.tag == 0x30) }.children()
        require(validity.size == 2)
        notBefore = validity[0].time()
        notAfter = validity[1].time()
        require(notBefore <= notAfter)
        spki = tbs[start + 5].also { require(it.tag == 0x30) }.encoded
        val publicKey = spki.derValue(0x30).children()
        require(publicKey.size == 2)
        val keyAlgorithm = publicKey[0].also { require(it.tag == 0x30) }.children()
        require(keyAlgorithm.size in 1..2 && keyAlgorithm[0].tag == 6)
        require(keyAlgorithm[0].content.contentEquals(rsaSignaturePrefix + byteArrayOf(1)))
        require(keyAlgorithm.size == 1 || (keyAlgorithm[1].tag == 5 && keyAlgorithm[1].content.isEmpty()))
        val bits = publicKey[1].also { require(it.tag == 3) }.content
        require(bits.isNotEmpty() && bits[0] == 0.toByte())
        val rsa = bits.copyOfRange(1, bits.size).derValue(0x30).children()
        require(rsa.size == 2 && rsa.all { it.tag == 2 })
        val modulus = rsa[0].positiveInteger()
        val leadingZeroBits =
            modulus
                .first()
                .toUByte()
                .toInt()
                .countLeadingZeroBits() - 24
        val modulusBits = modulus.size * 8 - leadingZeroBits
        require(modulusBits in 2048..8192)
        require(rsa[1].unsignedInteger()?.let { it >= 3uL && it and 1uL == 1uL } == true)

        val extensions = mutableMapOf<String, Pair<Boolean, ByteArray>>()
        val extensionField = tbs.drop(start + 6).filter { it.tag == 0xa3 }
        require(extensionField.size <= 1)
        extensionField.singleOrNull()?.let { wrapper ->
            val sequence = wrapper.content.derValue(0x30)
            for (extension in sequence.children()) {
                val fields = extension.also { require(it.tag == 0x30) }.children()
                require(fields.size in 2..3 && fields[0].tag == 6)
                val oid = fields[0].content.joinToString("") { it.toUByte().toString(16).padStart(2, '0') }
                val critical = if (fields.size == 3) fields[1].boolean() else false
                val value = fields.last().also { require(it.tag == 4) }.content
                require(extensions.put(oid, critical to value) == null)
            }
        }
        val usage = extensions["551d0f"]?.second?.derValue(3)?.content
        if (usage != null) {
            require(usage.size >= 2 && usage[0].toInt() in 0..7)
            require(usage.last().toInt() and ((1 shl usage[0].toInt()) - 1) == 0)
        }
        digitalSignature = usage != null && usage[1].toInt() and 128 != 0
        certificateSign = usage?.let { it[1].toInt() and 4 != 0 }
        val constraints = extensions["551d13"]?.second?.derValue(0x30)?.children()
        require(constraints == null || constraints.size <= 2)
        isCa = constraints?.firstOrNull()?.takeIf { it.tag == 1 }?.boolean() ?: false
        val path = constraints?.lastOrNull()?.takeIf { it.tag == 2 }
        pathLength = path?.unsignedInteger()?.also { require(it <= 255uL) }?.toInt()
        require(path == null || (isCa && pathLength != null))
        caCriticalExtensionsSupported = extensions.all { (oid, entry) -> !entry.first || oid in setOf("551d0f", "551d13", "551d1e") }
        val audioPolicyOid = byteArrayOf(43, 6, 1, 4, 1, -42, 121, 2, 5, 2)
        audioOnly = extensions["551d20"]?.second?.derValue(0x30)?.children()?.any { policy ->
            val fields = policy.also { require(it.tag == 0x30) }.children()
            fields
                .first()
                .also { require(it.tag == 6) }
                .content
                .contentEquals(audioPolicyOid)
        } == true
    }
}

private data class CastDerValue(
    val tag: Int,
    val encoded: ByteArray,
    val content: ByteArray,
) {
    fun children(): List<CastDerValue> {
        val input = CastByteReader(content)
        val result = mutableListOf<CastDerValue>()
        while (input.available() > 0) {
            require(result.size < 64)
            result += input.derValue()
        }
        return result
    }

    fun positiveInteger(): ByteArray {
        require(tag == 2 && content.isNotEmpty() && content[0].toInt() >= 0)
        require(content.size == 1 || content[0] != 0.toByte() || content[1].toInt() < 0)
        return if (content.size > 1 && content[0] == 0.toByte()) content.copyOfRange(1, content.size) else content
    }

    fun unsignedInteger(): ULong? {
        val value = positiveInteger()
        if (value.size > 8) return null
        return value.fold(0uL) { total, byte -> (total shl 8) or byte.toUByte().toULong() }
    }

    fun boolean(): Boolean {
        require(tag == 1 && content.size == 1 && content[0].toInt() in listOf(0, -1))
        return content[0] != 0.toByte()
    }

    fun time(): Long {
        require(tag == 0x17 || tag == 0x18)
        val value = content.decodeToString(throwOnInvalidSequence = true)
        require(value.length == (if (tag == 0x17) 13 else 15) && value.last() == 'Z' && value.dropLast(1).all { it in '0'..'9' })
        val yearLength = if (tag == 0x17) 2 else 4
        val year =
            value.take(yearLength).toInt().let {
                if (yearLength == 4) {
                    it
                } else if (it < 50) {
                    it + 2000
                } else {
                    it + 1900
                }
            }

        fun part(index: Int): Int = value.substring(yearLength + index * 2, yearLength + index * 2 + 2).toInt()
        val second = part(4)
        require(second <= 60)
        return LocalDateTime(year, part(0), part(1), part(2), part(3), second.coerceAtMost(59)).toInstant(TimeZone.UTC).epochSeconds
    }
}

private fun ByteArray.derValue(tag: Int): CastDerValue {
    val reader = CastByteReader(this)
    return reader.derValue().also { require(it.tag == tag && reader.available() == 0) }
}

private fun CastByteReader.derValue(): CastDerValue {
    val tag = read()
    require(tag >= 0 && tag and 31 != 31)
    val first = read()
    require(first >= 0)
    val header = mutableListOf(tag.toByte(), first.toByte())
    val length =
        if (first < 128) {
            first
        } else {
            val count = first and 127
            require(count in 1..2)
            var size = 0
            repeat(count) { index ->
                val value = read()
                require(value >= 0 && (index != 0 || value != 0))
                header += value.toByte()
                size = (size shl 8) or value
            }
            require(size >= 128 && (count == 1 || size >= 256))
            size
        }
    val value = readUpTo(length)
    return CastDerValue(tag, header.toByteArray() + value, value)
}
