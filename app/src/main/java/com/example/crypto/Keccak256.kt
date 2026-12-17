package com.example.crypto

import java.math.BigInteger
import java.security.MessageDigest

/**
 * High-speed, zero-allocation-friendly Keccak-256 (Ethereum / Web3j Hash.sha3 compatible)
 * plus Double SHA-256 and hex utilities for mobile PoW node mining.
 */
object Keccak256 {
    private const val RATE_BYTES = 136 // (1600 - 2*256) / 8

    // Standard Keccak-f[1600] 24-round constants
    private val RC = longArrayOf(
        0x0000000000000001UL.toLong(),
        0x0000000000008082UL.toLong(),
        0x800000000000808aUL.toLong(),
        0x8000000080008000UL.toLong(),
        0x000000000000808bUL.toLong(),
        0x0000000080000001UL.toLong(),
        0x8000000080008081UL.toLong(),
        0x8000000000008009UL.toLong(),
        0x000000000000008aUL.toLong(),
        0x0000000000000088UL.toLong(),
        0x0000000080008009UL.toLong(),
        0x000000008000000aUL.toLong(),
        0x000000008000808bUL.toLong(),
        0x800000000000008bUL.toLong(),
        0x8000000000008089UL.toLong(),
        0x8000000000008003UL.toLong(),
        0x8000000000008002UL.toLong(),
        0x8000000000000080UL.toLong(),
        0x000000000000800aUL.toLong(),
        0x800000008000000aUL.toLong(),
        0x8000000080008081UL.toLong(),
        0x8000000000008080UL.toLong(),
        0x0000000080000001UL.toLong(),
        0x8000000080008008UL.toLong()
    )

    private val RHO_PI_DEST = intArrayOf(
        10, 7, 11, 17, 18, 3, 5, 16, 8, 21, 24, 4,
        15, 23, 19, 13, 12, 2, 20, 14, 22, 9, 6, 1
    )

    private val RHO_SHIFT = intArrayOf(
        1, 3, 6, 10, 15, 21, 28, 36, 45, 55, 2, 14,
        27, 41, 56, 8, 25, 43, 62, 18, 39, 61, 20, 44
    )

    fun digest(input: ByteArray): ByteArray {
        val out = ByteArray(32)
        val scratch = Scratch()
        digestInto(input, input.size, out, scratch)
        return out
    }

    /**
     * Reusable scratch state per worker thread so hot PoW loops perform zero heap allocations.
     */
    class Scratch {
        val state = LongArray(25)
        val bc = LongArray(5)
        val block = ByteArray(RATE_BYTES)
    }

    fun digestInto(input: ByteArray, length: Int, out: ByteArray, scratch: Scratch) {
        val state = scratch.state
        state.fill(0L)

        var offset = 0
        while (length - offset >= RATE_BYTES) {
            xorBlock(state, input, offset)
            keccakF1600(state, scratch.bc)
            offset += RATE_BYTES
        }

        val remaining = length - offset
        val block = scratch.block
        block.fill(0)
        if (remaining > 0) {
            System.arraycopy(input, offset, block, 0, remaining)
        }
        // Keccak-256 domain separation padding: 0x01 ... 0x80
        block[remaining] = (block[remaining].toInt() or 0x01).toByte()
        block[RATE_BYTES - 1] = (block[RATE_BYTES - 1].toInt() or 0x80).toByte()
        xorBlock(state, block, 0)
        keccakF1600(state, scratch.bc)

        // Squeeze 32 bytes (4 x 64-bit little-endian lanes)
        for (i in 0 until 4) {
            val lane = state[i]
            val base = i * 8
            out[base] = lane.toByte()
            out[base + 1] = (lane ushr 8).toByte()
            out[base + 2] = (lane ushr 16).toByte()
            out[base + 3] = (lane ushr 24).toByte()
            out[base + 4] = (lane ushr 32).toByte()
            out[base + 5] = (lane ushr 40).toByte()
            out[base + 6] = (lane ushr 48).toByte()
            out[base + 7] = (lane ushr 56).toByte()
        }
    }

    private fun xorBlock(state: LongArray, data: ByteArray, offset: Int) {
        for (i in 0 until 17) {
            val base = offset + i * 8
            val lane = (data[base].toLong() and 0xFFL) or
                ((data[base + 1].toLong() and 0xFFL) shl 8) or
                ((data[base + 2].toLong() and 0xFFL) shl 16) or
                ((data[base + 3].toLong() and 0xFFL) shl 24) or
                ((data[base + 4].toLong() and 0xFFL) shl 32) or
                ((data[base + 5].toLong() and 0xFFL) shl 40) or
                ((data[base + 6].toLong() and 0xFFL) shl 48) or
                ((data[base + 7].toLong() and 0xFFL) shl 56)
            state[i] = state[i] xor lane
        }
    }

    private fun keccakF1600(a: LongArray, bc: LongArray) {
        for (round in 0 until 24) {
            // Theta
            for (x in 0 until 5) {
                bc[x] = a[x] xor a[x + 5] xor a[x + 10] xor a[x + 15] xor a[x + 20]
            }
            for (x in 0 until 5) {
                val t = bc[(x + 4) % 5] xor java.lang.Long.rotateLeft(bc[(x + 1) % 5], 1)
                a[x] = a[x] xor t
                a[x + 5] = a[x + 5] xor t
                a[x + 10] = a[x + 10] xor t
                a[x + 15] = a[x + 15] xor t
                a[x + 20] = a[x + 20] xor t
            }

            // Rho and Pi
            var t = a[1]
            for (i in 0 until 24) {
                val j = RHO_PI_DEST[i]
                bc[0] = a[j]
                a[j] = java.lang.Long.rotateLeft(t, RHO_SHIFT[i])
                t = bc[0]
            }

            // Chi
            for (y in 0 until 25 step 5) {
                val b0 = a[y]
                val b1 = a[y + 1]
                val b2 = a[y + 2]
                val b3 = a[y + 3]
                val b4 = a[y + 4]
                a[y] = b0 xor (b1.inv() and b2)
                a[y + 1] = b1 xor (b2.inv() and b3)
                a[y + 2] = b2 xor (b3.inv() and b4)
                a[y + 3] = b3 xor (b4.inv() and b0)
                a[y + 4] = b4 xor (b0.inv() and b1)
            }

            // Iota
            a[0] = a[0] xor RC[round]
        }
    }

    fun doubleSha256Into(input: ByteArray, length: Int, out: ByteArray, sha: MessageDigest) {
        sha.reset()
        sha.update(input, 0, length)
        val first = sha.digest()
        sha.reset()
        sha.update(first)
        val second = sha.digest()
        System.arraycopy(second, 0, out, 0, 32)
    }

    fun hexStringToByteArray(hex: String): ByteArray {
        val clean = if (hex.startsWith("0x") || hex.startsWith("0X")) hex.substring(2) else hex
        val padded = if (clean.length % 2 != 0) "0$clean" else clean
        val out = ByteArray(padded.length / 2)
        for (i in out.indices) {
            val hi = Character.digit(padded[i * 2], 16)
            val lo = Character.digit(padded[i * 2 + 1], 16)
            require(hi >= 0 && lo >= 0) { "Invalid hex character in: $hex" }
            out[i] = ((hi shl 4) or lo).toByte()
        }
        return out
    }

    fun hexToFixedBytes(hex: String, targetLen: Int): ByteArray {
        val raw = hexStringToByteArray(hex)
        if (raw.size == targetLen) return raw
        val out = ByteArray(targetLen)
        if (raw.size > targetLen) {
            System.arraycopy(raw, raw.size - targetLen, out, 0, targetLen)
        } else {
            System.arraycopy(raw, 0, out, targetLen - raw.size, raw.size)
        }
        return out
    }

    fun bytesToHex(bytes: ByteArray, withPrefix: Boolean = true): String {
        val hexChars = "0123456789abcdef"
        val sb = StringBuilder(bytes.size * 2 + if (withPrefix) 2 else 0)
        if (withPrefix) sb.append("0x")
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            sb.append(hexChars[v ushr 4])
            sb.append(hexChars[v and 0x0F])
        }
        return sb.toString()
    }

    /**
     * Converts a positive BigInteger target into an exact 32-byte big-endian unsigned threshold.
     */
    fun bigIntToTarget32(target: BigInteger): ByteArray {
        if (target <= BigInteger.ZERO) return ByteArray(32)
        val raw = target.toByteArray()
        val start = if (raw.size > 1 && raw[0].toInt() == 0) 1 else 0
        val significantLen = raw.size - start
        if (significantLen > 32) {
            return ByteArray(32) { 0xFF.toByte() }
        }
        val out = ByteArray(32)
        System.arraycopy(raw, start, out, 32 - significantLen, significantLen)
        return out
    }

    /**
     * Returns true if unsigned 256-bit big-endian [digest] <= [target32].
     */
    fun isLessOrEqualUnsigned32(digest: ByteArray, target32: ByteArray): Boolean {
        for (i in 0 until 32) {
            val d = digest[i].toInt() and 0xFF
            val t = target32[i].toInt() and 0xFF
            if (d < t) return true
            if (d > t) return false
        }
        return true
    }

    fun isValidEvmAddress(address: String): Boolean {
        if (!address.startsWith("0x") && !address.startsWith("0X")) return false
        if (address.length != 42) return false
        for (i in 2 until 42) {
            val c = address[i]
            val valid = (c in '0'..'9') || (c in 'a'..'f') || (c in 'A'..'F')
            if (!valid) return false
        }
        return true
    }

    fun isValidMoneroAddress(address: String): Boolean {
        val trimmed = address.trim()
        if (trimmed.length !in listOf(95, 106)) return false
        if (trimmed[0] != '4' && trimmed[0] != '8') return false
        return trimmed.all { it.isLetterOrDigit() }
    }

    fun isValidBitcoinAddress(address: String): Boolean {
        val trimmed = address.trim()
        if (trimmed.startsWith("bc1", ignoreCase = true) && trimmed.length in 42..62) {
            return trimmed.all { it.isLetterOrDigit() }
        }
        if ((trimmed.startsWith("1") || trimmed.startsWith("3")) && trimmed.length in 26..35) {
            return trimmed.all { it.isLetterOrDigit() }
        }
        return false
    }

    fun isValidWalletAddress(address: String, allowAnyNonBlank: Boolean = false): Boolean {
        val trimmed = address.trim()
        if (trimmed.isBlank()) return false
        if (isValidEvmAddress(trimmed) || isValidMoneroAddress(trimmed) || isValidBitcoinAddress(trimmed)) return true
        return allowAnyNonBlank && trimmed.length >= 20 && !trimmed.contains(' ')
    }

    fun addressTo20Bytes(address: String): ByteArray {
        val trimmed = address.trim()
        if (isValidEvmAddress(trimmed)) {
            return hexToFixedBytes(trimmed, 20)
        }
        val hashed = digest(trimmed.toByteArray(Charsets.UTF_8))
        return hashed.copyOfRange(0, 20)
    }
}
