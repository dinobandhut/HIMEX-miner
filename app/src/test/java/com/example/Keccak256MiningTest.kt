package com.example

import com.example.crypto.Keccak256
import com.example.model.BuiltInChains
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigInteger

class Keccak256MiningTest {

    @Test
    fun keccak256MatchesEthereumVectors() {
        val emptyHash = Keccak256.bytesToHex(Keccak256.digest(ByteArray(0)), withPrefix = false)
        assertEquals(
            "c5d2460186f7233c927e7db2dcc703c0e500b653ca82273b7bfad8045d85a470",
            emptyHash
        )

        val abcHash = Keccak256.bytesToHex(
            Keccak256.digest("abc".toByteArray(Charsets.UTF_8)),
            withPrefix = false
        )
        assertEquals(
            "4e03657aea45a94fc7d47ba826c8d667c0d1e6e33a64a036ec44f58fa12d6c45",
            abcHash
        )
    }

    @Test
    fun unsignedTargetComparisonMatchesBigInteger() {
        val target = BigInteger("00ffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff", 16)
        val target32 = Keccak256.bigIntToTarget32(target)

        val packed = ByteArray(84)
        val challenge = Keccak256.hexToFixedBytes("0x" + "11".repeat(32), 32)
        val addr = Keccak256.hexToFixedBytes("0x1234567890123456789012345678901234567890", 20)
        System.arraycopy(challenge, 0, packed, 0, 32)
        System.arraycopy(addr, 0, packed, 32, 20)

        for (n in 0L..50L) {
            packed.fill(0, 52, 84)
            val nb = BigInteger.valueOf(n).toByteArray()
            System.arraycopy(nb, 0, packed, 84 - nb.size, nb.size)

            val digest = Keccak256.digest(packed)
            val expectedMatch = BigInteger(1, digest) <= target
            val fastMatch = Keccak256.isLessOrEqualUnsigned32(digest, target32)
            assertEquals("Mismatch at nonce=$n", expectedMatch, fastMatch)
        }
    }

    @Test
    fun himexSmartChainIsCompulsoryAndConfigured() {
        val himex = BuiltInChains.himexMainnet
        assertEquals(810161L, himex.chainId)
        assertEquals("HMX", himex.symbol)
        assertEquals("https://explorerhimex.duckdns.org/api/v1", himex.endpointUrl)
        assertTrue(himex.isCompulsoryNative)
        assertTrue(BuiltInChains.defaults.first().id == BuiltInChains.HIMEX_MAINNET_ID)
    }

    @Test
    fun evmAddressValidationWorks() {
        assertTrue(Keccak256.isValidEvmAddress("0x1234567890abcdefABCDEF123456789012345678"))
        assertFalse(Keccak256.isValidEvmAddress("0x1234"))
        assertFalse(Keccak256.isValidEvmAddress("1234567890abcdefABCDEF12345678901234567890"))
        assertFalse(Keccak256.isValidEvmAddress("0xGGGGGGGGGGGGGGGGGGGGGGGGGGGGGGGGGGGGGGGG"))
    }

    @Test
    fun realMineableChainsIncludedAlongsideHimex() {
        val symbols = BuiltInChains.defaults.map { it.symbol }
        val chainIds = BuiltInChains.defaults.map { it.chainId }
        val protocols = BuiltInChains.defaults.map { it.protocol }
        assertTrue(symbols.contains("HMX"))
        assertTrue(symbols.contains("BTC"))
        assertTrue(symbols.contains("BNB"))
        assertTrue(symbols.contains("POL"))
        assertTrue(symbols.contains("DGB"))
        assertTrue(symbols.contains("BCH"))
        assertTrue(symbols.contains("LTC"))
        assertTrue(symbols.contains("DOGE"))
        assertTrue(symbols.contains("XMR"))
        assertTrue(chainIds.contains(810161L))
        assertTrue(chainIds.contains(56L))
        assertTrue(chainIds.contains(137L))
        assertTrue(protocols.contains(com.example.model.ChainProtocol.HIMEX_POOL_V1))
        assertTrue(protocols.contains(com.example.model.ChainProtocol.STRATUM_V1_TCP))
    }

    @Test
    fun moneroPoolConfigurationAndWalletValidationWorks() {
        val xmrChains = BuiltInChains.defaults.filter { it.symbol == "XMR" }
        assertEquals(2, xmrChains.size)
        assertTrue(xmrChains.all { it.endpointUrl.contains("unmineable.com") })
        assertTrue(xmrChains.all { it.walletKind == com.example.model.WalletAddressKind.MONERO_XMR })

        val sampleMonero = "4" + "A".repeat(94)
        val xmrChain = xmrChains.first()
        assertTrue(com.example.mining.NodeMiningEngine.isWalletValidForChain(sampleMonero, xmrChain))
        assertFalse(
            com.example.mining.NodeMiningEngine.isWalletValidForChain(
                "0x1234567890abcdefABCDEF123456789012345678",
                xmrChain
            )
        )
    }

    @Test
    fun bitcoinMoneroAnd20ByteDerivationWorks() {
        assertTrue(Keccak256.isValidBitcoinAddress("bc1qxy2kgdygjrsqtzq2n0yrf2493p83kkfjhx0wlh"))
        assertTrue(Keccak256.isValidBitcoinAddress("1A1zP1eP5QGefi2DMPTfTL5SLmv7DivfNa"))
        assertFalse(Keccak256.isValidBitcoinAddress("bc1short"))

        val sampleMonero = "4" + "A".repeat(94)
        assertTrue(Keccak256.isValidMoneroAddress(sampleMonero))
        assertTrue(Keccak256.isValidWalletAddress(sampleMonero, allowAnyNonBlank = false))
        assertEquals(20, Keccak256.addressTo20Bytes(sampleMonero).size)
        assertEquals(20, Keccak256.addressTo20Bytes("0x1234567890abcdefABCDEF123456789012345678").size)
    }
}
