package com.clhs.score.shared.text

private val canonicalUuid = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")

/** True for the lowercase form `java.util.UUID.toString()` produces. */
fun isCanonicalUuid(text: String): Boolean = canonicalUuid.matches(text)

/** Name-based (version 3, MD5) UUID, identical to `java.util.UUID.nameUUIDFromBytes(bytes).toString()`. */
fun nameUuidFromBytes(bytes: ByteArray): String {
    val hash = md5(bytes)
    hash[6] = ((hash[6].toInt() and 0x0f) or 0x30).toByte()
    hash[8] = ((hash[8].toInt() and 0x3f) or 0x80).toByte()
    val hex = hash.joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
    return "${hex.substring(0, 8)}-${hex.substring(8, 12)}-${hex.substring(12, 16)}-${hex.substring(16, 20)}-${hex.substring(20)}"
}

private val md5Shifts = intArrayOf(
    7, 12, 17, 22, 7, 12, 17, 22, 7, 12, 17, 22, 7, 12, 17, 22,
    5, 9, 14, 20, 5, 9, 14, 20, 5, 9, 14, 20, 5, 9, 14, 20,
    4, 11, 16, 23, 4, 11, 16, 23, 4, 11, 16, 23, 4, 11, 16, 23,
    6, 10, 15, 21, 6, 10, 15, 21, 6, 10, 15, 21, 6, 10, 15, 21,
)

private val md5Constants = IntArray(64) { i ->
    (kotlin.math.abs(kotlin.math.sin((i + 1).toDouble())) * 4294967296.0).toLong().toInt()
}

private fun md5(message: ByteArray): ByteArray {
    val bitLength = message.size.toLong() * 8
    val paddedSize = ((message.size + 8) / 64 + 1) * 64
    val padded = message.copyOf(paddedSize)
    padded[message.size] = 0x80.toByte()
    for (i in 0 until 8) padded[paddedSize - 8 + i] = (bitLength ushr (8 * i)).toByte()
    var a0 = 0x67452301
    var b0 = 0xefcdab89.toInt()
    var c0 = 0x98badcfe.toInt()
    var d0 = 0x10325476
    val words = IntArray(16)
    for (chunk in 0 until paddedSize step 64) {
        for (i in 0 until 16) {
            val o = chunk + i * 4
            words[i] = (padded[o].toInt() and 0xff) or ((padded[o + 1].toInt() and 0xff) shl 8) or
                ((padded[o + 2].toInt() and 0xff) shl 16) or ((padded[o + 3].toInt() and 0xff) shl 24)
        }
        var a = a0; var b = b0; var c = c0; var d = d0
        for (i in 0 until 64) {
            val (f, g) = when (i / 16) {
                0 -> ((b and c) or (b.inv() and d)) to i
                1 -> ((d and b) or (d.inv() and c)) to (5 * i + 1) % 16
                2 -> (b xor c xor d) to (3 * i + 5) % 16
                else -> (c xor (b or d.inv())) to (7 * i) % 16
            }
            val rotated = (a + f + md5Constants[i] + words[g]).rotateLeft(md5Shifts[i])
            a = d; d = c; c = b; b += rotated
        }
        a0 += a; b0 += b; c0 += c; d0 += d
    }
    return ByteArray(16) { i ->
        val word = when (i / 4) { 0 -> a0; 1 -> b0; 2 -> c0; else -> d0 }
        (word ushr (8 * (i % 4))).toByte()
    }
}
