package com.metrolist.shared.cast.sendspin

/** ChaCha20-Poly1305 (RFC 8439). Android has no platform implementation before API 28. */
internal object ChaChaPoly {
    private const val TAG_SIZE = 16
    private const val LIMB = 0x3FFFFFFL

    fun encrypt(
        key: ByteArray,
        nonce: ByteArray,
        associatedData: ByteArray,
        plaintext: ByteArray,
    ): ByteArray {
        val output = plaintext.copyOf(plaintext.size + TAG_SIZE)
        applyKeystream(key, nonce, output, plaintext.size)
        tag(key, nonce, associatedData, output, plaintext.size).copyInto(output, plaintext.size)
        return output
    }

    /** Null when the message fails authentication. */
    fun decrypt(
        key: ByteArray,
        nonce: ByteArray,
        associatedData: ByteArray,
        message: ByteArray,
    ): ByteArray? {
        val size = message.size - TAG_SIZE
        if (size < 0) return null
        val expected = tag(key, nonce, associatedData, message, size)
        if (!constantTimeEquals(expected, message.copyOfRange(size, message.size))) return null
        return message.copyOf(size).also { applyKeystream(key, nonce, it, size) }
    }

    private fun initialState(
        key: ByteArray,
        nonce: ByteArray,
        counter: Int,
    ) = IntArray(16).also { state ->
        state[0] = 0x61707865
        state[1] = 0x3320646e
        state[2] = 0x79622d32
        state[3] = 0x6b206574
        for (i in 0 until 8) state[4 + i] = int(key, 4 * i)
        state[12] = counter
        for (i in 0 until 3) state[13 + i] = int(nonce, 4 * i)
    }

    private fun applyKeystream(
        key: ByteArray,
        nonce: ByteArray,
        data: ByteArray,
        size: Int,
    ) {
        val state = initialState(key, nonce, 1)
        val block = IntArray(16)
        var offset = 0
        while (offset < size) {
            permute(state, block)
            for (i in 0 until minOf(64, size - offset)) {
                data[offset + i] = (data[offset + i].toInt() xor (block[i ushr 2] ushr (8 * (i and 3)))).toByte()
            }
            offset += 64
            state[12]++
        }
    }

    private fun permute(
        state: IntArray,
        output: IntArray,
    ) {
        state.copyInto(output)
        repeat(10) {
            quarterRound(output, 0, 4, 8, 12)
            quarterRound(output, 1, 5, 9, 13)
            quarterRound(output, 2, 6, 10, 14)
            quarterRound(output, 3, 7, 11, 15)
            quarterRound(output, 0, 5, 10, 15)
            quarterRound(output, 1, 6, 11, 12)
            quarterRound(output, 2, 7, 8, 13)
            quarterRound(output, 3, 4, 9, 14)
        }
        for (i in 0 until 16) output[i] += state[i]
    }

    private fun quarterRound(
        x: IntArray,
        a: Int,
        b: Int,
        c: Int,
        d: Int,
    ) {
        x[a] += x[b]
        x[d] = (x[d] xor x[a]).rotateLeft(16)
        x[c] += x[d]
        x[b] = (x[b] xor x[c]).rotateLeft(12)
        x[a] += x[b]
        x[d] = (x[d] xor x[a]).rotateLeft(8)
        x[c] += x[d]
        x[b] = (x[b] xor x[c]).rotateLeft(7)
    }

    private fun tag(
        key: ByteArray,
        nonce: ByteArray,
        associatedData: ByteArray,
        ciphertext: ByteArray,
        size: Int,
    ): ByteArray {
        val block = IntArray(16)
        permute(initialState(key, nonce, 0), block)
        val poly = Poly1305(block)
        poly.updatePadded(associatedData, associatedData.size)
        poly.updatePadded(ciphertext, size)
        val lengths = ByteArray(16)
        for (i in 0 until 4) {
            lengths[i] = (associatedData.size ushr (8 * i)).toByte()
            lengths[8 + i] = (size ushr (8 * i)).toByte()
        }
        poly.updatePadded(lengths, lengths.size)
        return poly.finish()
    }

    /** Every block this AEAD authenticates is a full 16 bytes, so there is no partial-block path. */
    private class Poly1305(
        private val key: IntArray,
    ) {
        private val r = LongArray(5)
        private val h = LongArray(5)

        init {
            val words = LongArray(4) { key[it].toLong() and 0xFFFFFFFFL }
            r[0] = words[0] and 0x3FFFFFF
            r[1] = ((words[0] ushr 26) or (words[1] shl 6)) and 0x3FFFF03
            r[2] = ((words[1] ushr 20) or (words[2] shl 12)) and 0x3FFC0FF
            r[3] = ((words[2] ushr 14) or (words[3] shl 18)) and 0x3F03FFF
            r[4] = (words[3] ushr 8) and 0x00FFFFF
        }

        fun updatePadded(
            data: ByteArray,
            size: Int,
        ) {
            var offset = 0
            var block = data
            while (offset < size) {
                var start = offset
                if (size - offset < 16) {
                    block = data.copyOfRange(offset, size).copyOf(16)
                    start = 0
                }
                val words = LongArray(4) { int(block, start + 4 * it).toLong() and 0xFFFFFFFFL }
                h[0] += words[0] and LIMB
                h[1] += ((words[0] ushr 26) or (words[1] shl 6)) and LIMB
                h[2] += ((words[1] ushr 20) or (words[2] shl 12)) and LIMB
                h[3] += ((words[2] ushr 14) or (words[3] shl 18)) and LIMB
                h[4] += (words[3] ushr 8) or (1L shl 24)
                multiply()
                offset += 16
            }
        }

        private fun multiply() {
            val product = LongArray(5)
            for (i in 0 until 5) {
                for (j in 0 until 5) product[(i + j) % 5] += h[i] * r[j] * if (i + j >= 5) 5 else 1
            }
            var carry = 0L
            for (i in 0 until 5) {
                val value = product[i] + carry
                h[i] = value and LIMB
                carry = value ushr 26
            }
            h[0] += carry * 5
            h[1] += h[0] ushr 26
            h[0] = h[0] and LIMB
        }

        fun finish(): ByteArray {
            repeat(2) {
                var carry = 0L
                for (i in 0 until 5) {
                    val value = h[i] + carry
                    h[i] = value and LIMB
                    carry = value ushr 26
                }
                h[0] += carry * 5
            }
            // h - p, selected without branching when it does not borrow.
            val reduced = LongArray(5)
            var carry = 5L
            for (i in 0 until 5) {
                val value = h[i] + carry
                reduced[i] = value and LIMB
                carry = value ushr 26
            }
            val mask = -(carry and 1)
            for (i in 0 until 5) h[i] = (h[i] and mask.inv()) or (reduced[i] and mask)
            val words =
                longArrayOf(
                    h[0] or (h[1] shl 26),
                    (h[1] ushr 6) or (h[2] shl 20),
                    (h[2] ushr 12) or (h[3] shl 14),
                    (h[3] ushr 18) or (h[4] shl 8),
                )
            val output = ByteArray(TAG_SIZE)
            carry = 0
            for (i in 0 until 4) {
                val value = (words[i] and 0xFFFFFFFFL) + (key[4 + i].toLong() and 0xFFFFFFFFL) + carry
                for (j in 0 until 4) output[4 * i + j] = (value ushr (8 * j)).toByte()
                carry = value ushr 32
            }
            return output
        }
    }

    private fun int(
        bytes: ByteArray,
        offset: Int,
    ): Int =
        (bytes[offset].toInt() and 0xFF) or ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 16) or ((bytes[offset + 3].toInt() and 0xFF) shl 24)
}

internal fun constantTimeEquals(
    a: ByteArray,
    b: ByteArray,
): Boolean {
    if (a.size != b.size) return false
    var difference = 0
    for (i in a.indices) difference = difference or (a[i].toInt() xor b[i].toInt())
    return difference == 0
}
