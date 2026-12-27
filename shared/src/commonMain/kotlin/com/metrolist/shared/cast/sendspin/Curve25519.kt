package com.metrolist.shared.cast.sendspin

/**
 * X25519 (RFC 7748) and the Elligator2 map CPace needs. Android has no X25519 before API 33, and no platform exposes the
 * map. Field elements are 16 limbs of 16 bits, and no branch depends on a secret.
 */
internal object Curve25519 {
    const val KEY_SIZE = 32
    private const val LIMBS = 16

    private val one = LongArray(LIMBS).also { it[0] = 1 }
    private val a24 = LongArray(LIMBS).also { it[0] = 121665 }
    private val curveA = LongArray(LIMBS).also { it[0] = 486662 }
    private val basePoint = ByteArray(KEY_SIZE).also { it[0] = 9 }

    fun publicKey(privateKey: ByteArray): ByteArray = multiply(privateKey, basePoint)

    /** Null for a low-order point, whose result would be all zero. */
    fun sharedSecret(
        privateKey: ByteArray,
        publicKey: ByteArray,
    ): ByteArray? = multiply(privateKey, publicKey).takeIf { result -> result.fold(0) { bits, byte -> bits or byte.toInt() } != 0 }

    private fun multiply(
        scalar: ByteArray,
        point: ByteArray,
    ): ByteArray {
        require(scalar.size == KEY_SIZE && point.size == KEY_SIZE)
        val z = scalar.copyOf()
        z[0] = (z[0].toInt() and 248).toByte()
        z[31] = ((z[31].toInt() and 127) or 64).toByte()
        val x = unpack(point)
        var a = one.copyOf()
        var b = x.copyOf()
        var c = LongArray(LIMBS)
        var d = one.copyOf()
        for (i in 254 downTo 0) {
            val bit = (z[i ushr 3].toInt() ushr (i and 7)) and 1
            swap(a, b, bit)
            swap(c, d, bit)
            val sum = add(a, c)
            val difference = subtract(a, c)
            val otherSum = add(b, d)
            val otherDifference = subtract(b, d)
            val sumSquared = multiply(sum, sum)
            val differenceSquared = multiply(difference, difference)
            val left = multiply(otherSum, difference)
            val right = multiply(otherDifference, sum)
            val e = subtract(sumSquared, differenceSquared)
            val plus = add(left, right)
            val minus = subtract(left, right)
            a = multiply(sumSquared, differenceSquared)
            c = multiply(e, add(multiply(e, a24), sumSquared))
            b = multiply(plus, plus)
            d = multiply(multiply(minus, minus), x)
            swap(a, b, bit)
            swap(c, d, bit)
        }
        return pack(multiply(a, invert(c)))
    }

    /** RFC 9380 map_to_curve_elligator2 with Z = 2 and B = 1, on the first 32 bytes of a hash. */
    fun mapToCurve(hash: ByteArray): ByteArray {
        val r = unpack(hash)
        val square = multiply(r, r)
        val v = subtract(LongArray(LIMBS), multiply(curveA, invert(add(one, add(square, square)))))
        val vSquared = multiply(v, v)
        val curve = add(add(multiply(vSquared, v), multiply(curveA, vSquared)), v)
        // The Legendre symbol: 1, 0 or -1.
        val epsilon = power(curve, lowByte = 0xF6, highByte = 0x3F)
        val half = invert(LongArray(LIMBS).also { it[0] = 2 })
        return pack(subtract(multiply(epsilon, v), multiply(multiply(subtract(one, epsilon), curveA), half)))
    }

    private fun invert(value: LongArray): LongArray = power(value, lowByte = 0xEB, highByte = 0x7F)

    /** Raises to an exponent whose 30 middle bytes are all 0xFF, which covers both p - 2 and (p - 1) / 2. */
    private fun power(
        value: LongArray,
        lowByte: Int,
        highByte: Int,
    ): LongArray {
        var result = one.copyOf()
        for (bit in 254 downTo 0) {
            result = multiply(result, result)
            val byte =
                when (bit ushr 3) {
                    0 -> lowByte
                    31 -> highByte
                    else -> 0xFF
                }
            if ((byte ushr (bit and 7)) and 1 == 1) result = multiply(result, value)
        }
        return result
    }

    private fun add(
        a: LongArray,
        b: LongArray,
    ) = LongArray(LIMBS) { a[it] + b[it] }

    private fun subtract(
        a: LongArray,
        b: LongArray,
    ) = LongArray(LIMBS) { a[it] - b[it] }

    private fun multiply(
        a: LongArray,
        b: LongArray,
    ): LongArray {
        val product = LongArray(2 * LIMBS - 1)
        for (i in 0 until LIMBS) for (j in 0 until LIMBS) product[i + j] += a[i] * b[j]
        val result = LongArray(LIMBS) { product[it] + if (it < LIMBS - 1) 38 * product[it + LIMBS] else 0 }
        carry(result)
        carry(result)
        return result
    }

    private fun carry(value: LongArray) {
        for (i in 0 until LIMBS) {
            val carry = value[i] shr 16
            value[i] -= carry shl 16
            if (i < LIMBS - 1) value[i + 1] += carry else value[0] += 38 * carry
        }
    }

    private fun swap(
        a: LongArray,
        b: LongArray,
        bit: Int,
    ) {
        val mask = -bit.toLong()
        for (i in 0 until LIMBS) {
            val difference = mask and (a[i] xor b[i])
            a[i] = a[i] xor difference
            b[i] = b[i] xor difference
        }
    }

    private fun unpack(bytes: ByteArray): LongArray =
        LongArray(LIMBS) { (bytes[2 * it].toLong() and 0xFF) or ((bytes[2 * it + 1].toLong() and 0xFF) shl 8) }
            .also { it[LIMBS - 1] = it[LIMBS - 1] and 0x7FFF }

    private fun pack(value: LongArray): ByteArray {
        val reduced = value.copyOf()
        repeat(3) { carry(reduced) }
        repeat(2) {
            val candidate = LongArray(LIMBS)
            candidate[0] = reduced[0] - 0xFFED
            for (i in 1 until LIMBS) {
                val limit = if (i == LIMBS - 1) 0x7FFF else 0xFFFF
                candidate[i] = reduced[i] - limit - ((candidate[i - 1] shr 16) and 1)
                candidate[i - 1] = candidate[i - 1] and 0xFFFF
            }
            val borrow = ((candidate[LIMBS - 1] shr 16) and 1).toInt()
            candidate[LIMBS - 1] = candidate[LIMBS - 1] and 0xFFFF
            swap(reduced, candidate, 1 - borrow)
        }
        return ByteArray(KEY_SIZE) { (reduced[it / 2] shr (8 * (it and 1))).toByte() }
    }
}
