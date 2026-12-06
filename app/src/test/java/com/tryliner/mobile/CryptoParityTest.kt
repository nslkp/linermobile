package com.tryliner.mobile

import com.tryliner.mobile.core.crypto.*
import com.tryliner.mobile.core.model.EdgeChallengeOp
import com.tryliner.mobile.core.model.EdgeChallengePayload
import com.tryliner.mobile.core.model.PowChallenge
import kotlinx.coroutines.test.runTest
import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.params.Argon2Parameters
import org.junit.Assert.*
import org.junit.Test
import java.security.MessageDigest
import java.time.Instant
import java.util.Base64

class CryptoParityTest {

    private fun loadTestWasm(): ByteArray {
        val stream = javaClass.classLoader?.getResourceAsStream("signer.wasm")
            ?: error("signer.wasm missing from test resources")
        return stream.use { it.readBytes() }
    }

    @Test
    fun wasmSigner_signsRequestsCoversAndRawPayloads() {
        val signer = WasmRequestSigner(wasmBytesProvider = ::loadTestWasm)

        val headers = signer.signRequest(
            method = "get",
            path = "/v1/me?foo=bar",
            body = null,
            customTimestamp = 1_700_000_000L,
        )
        assertTrue("Signature should be non-empty", headers.signature.isNotBlank())
        assertEquals(1_700_000_000L, headers.timestamp)
        assertEquals(16, headers.nonce.length)
        assertTrue(headers.nonce.all { it in '0'..'9' || it in 'a'..'f' })

        val map = headers.toHeaderMap()
        assertEquals(headers.signature, map["x-liner-signature"])
        assertEquals("1700000000", map["x-liner-timestamp"])
        assertEquals(headers.nonce, map["x-liner-nonce"])

        // Cover URL signing is deterministic for the same payload
        val coverSig1 = signer.signCoverUrl("eyJ1IjoiaHR0cHM6Ly9pMS5zbmRjZG4uY29tL2FydC5qcGciLCJzIjoxMDI0fQ")
        val coverSig2 = signer.signCoverUrl("eyJ1IjoiaHR0cHM6Ly9pMS5zbmRjZG4uY29tL2FydC5qcGciLCJzIjoxMDI0fQ")
        assertTrue(coverSig1.isNotBlank())
        assertEquals(coverSig1, coverSig2)

        // Raw payload signing is deterministic
        val rawSig1 = signer.signRawPayload("liner-raw-test".toByteArray())
        val rawSig2 = signer.signRawPayload("liner-raw-test".toByteArray())
        assertTrue(rawSig1.isNotBlank())
        assertEquals(rawSig1, rawSig2)
    }

    @Test
    fun devSecretSigner_matchesCanonicalHmacSpecAndServerTimeSync() {
        var fakeClockMs = 1_700_000_000_000L
        val signer = WasmRequestSigner(
            wasmBytesProvider = { ByteArray(0) },
            nowMs = { fakeClockMs },
        )
        signer.devSigningSecret = "test-secret-123"

        val h1 = signer.signRequest("POST", "/v1/me/history?debug=1", """{"a":1}""", customTimestamp = 1_700_000_123L)
        val expected = WasmRequestSigner.signWithSecret(
            secret = "test-secret-123",
            method = "POST",
            path = "/v1/me/history",
            body = """{"a":1}""",
            timestamp = 1_700_000_123L,
            nonce = h1.nonce,
        )
        assertEquals(expected, h1.signature)

        // HTTP Date sync shifts timestamp cleanly
        val delta = signer.syncServerTime("Wed, 15 Nov 2023 00:00:00 GMT")
        val parsedMs = WasmRequestSigner.parseHttpDateMs("Wed, 15 Nov 2023 00:00:00 GMT")!!
        assertEquals(parsedMs - fakeClockMs, delta)
        assertEquals(parsedMs / 1000L, signer.getAdjustedTimestamp())
    }

    @Test
    fun coverSigner_signsAllowedSoundCloudHostsAndSkipsOthers() {
        val signer = WasmRequestSigner(wasmBytesProvider = ::loadTestWasm)
        val coverSigner = CoverSigner(signer)

        assertNull(coverSigner.prepareFallback(null))
        assertNull(coverSigner.prepareFallback(""))
        assertNull(coverSigner.prepareFallback("http://i1.sndcdn.com/artworks-0001-t500x500.jpg"))
        assertNull(coverSigner.prepareFallback("https://example.com/cover.jpg"))

        val scUrl = "https://i1.sndcdn.com/artworks-0001-t500x500.jpg"
        val fallback = coverSigner.prepareFallback(scUrl)
        assertNotNull(fallback)
        assertTrue(fallback!!.startsWith("https://covers.tryliner.fun/c/"))
        assertTrue(fallback.endsWith("?size=1024"))
        assertTrue("Token should contain payload.signature", fallback.substringAfter("/c/").substringBefore("?").contains('.'))
        // Second call hits cache identically
        assertEquals(fallback, coverSigner.prepareFallback(scUrl))
    }

    @Test
    fun edgeChallengeSolver_invertsAllOpsAndRounds() {
        val plaintext = "edge_key_super_secret_v2_9f8e7d"
        val seedHex = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
        val rounds = 4
        val ops = listOf(
            EdgeChallengeOp(op = "xor", mask = listOf(0x5A, 0xC3, 0x19)),
            EdgeChallengeOp(op = "add", delta = 37),
            EdgeChallengeOp(op = "rotl", bits = 3),
            EdgeChallengeOp(op = "rev"),
            EdgeChallengeOp(op = "swap", i = 1, j = 7),
        )

        // Apply forward ops to plaintext
        val buf = plaintext.toByteArray(Charsets.UTF_8).map { it.toInt() and 0xFF }.toIntArray()
        for (step in ops) {
            when (step.op) {
                "xor" -> {
                    val m = step.mask!!
                    for (i in buf.indices) buf[i] = (buf[i] xor m[i % m.size]) and 0xFF
                }
                "add" -> {
                    val d = step.delta!!
                    for (i in buf.indices) buf[i] = (buf[i] + d) and 0xFF
                }
                "rotl" -> {
                    val b = step.bits!! and 7
                    for (i in buf.indices) {
                        val v = buf[i]
                        buf[i] = ((v shl b) or (v ushr (8 - b))) and 0xFF
                    }
                }
                "rev" -> buf.reverse()
                "swap" -> {
                    val tmp = buf[step.i!!]
                    buf[step.i] = buf[step.j!!]
                    buf[step.j] = tmp
                }
            }
        }

        // Apply SHA-256 rounds XOR
        val digest = MessageDigest.getInstance("SHA-256")
        var state = ByteArray(seedHex.length / 2) { i -> seedHex.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
        repeat(rounds) { state = digest.digest(state) }
        val encodedBytes = ByteArray(buf.size) { i -> (buf[i] xor (state[i % state.size].toInt() and 0xFF)).toByte() }

        val challenge = EdgeChallengePayload(
            seed = seedHex,
            rounds = rounds,
            ops = ops,
            payload = Base64.getEncoder().encodeToString(encodedBytes),
        )

        assertEquals(plaintext, EdgeChallengeSolver.solve(challenge))
    }

    @Test
    fun proofOfWorkSolver_leadingZeroBitsAndArgon2idSolve() = runTest {
        assertEquals(0, ProofOfWorkSolver.leadingZeroBits(ByteArray(0)))
        assertEquals(0, ProofOfWorkSolver.leadingZeroBits(byteArrayOf(0x80.toByte())))
        assertEquals(7, ProofOfWorkSolver.leadingZeroBits(byteArrayOf(0x01)))
        assertEquals(12, ProofOfWorkSolver.leadingZeroBits(byteArrayOf(0x00, 0x0F)))
        assertEquals(16, ProofOfWorkSolver.leadingZeroBits(byteArrayOf(0x00, 0x00)))

        val saltBytes = "liner-test-salt!".toByteArray()
        val saltB64Url = Base64.getUrlEncoder().withoutPadding().encodeToString(saltBytes)
        assertArrayEquals(saltBytes, ProofOfWorkSolver.fromBase64Url(saltB64Url))

        val challenge = PowChallenge(
            mode = "required",
            algorithm = ProofOfWorkSolver.SUPPORTED_ALGORITHM,
            token = "tok_unit_test",
            salt = saltB64Url,
            difficulty = 3,
            memoryKiB = 64,
            iterations = 1,
            parallelism = 1,
            hashLength = 16,
            expiresAt = Instant.now().plusSeconds(120).toString(),
        )
        val solution = ProofOfWorkSolver.solve(challenge)
        assertEquals("tok_unit_test", solution.token)

        // Independently verify the Argon2id hash has >= 3 leading zero bits
        val out = ByteArray(16)
        val gen = Argon2BytesGenerator()
        gen.init(
            Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
                .withVersion(Argon2Parameters.ARGON2_VERSION_13)
                .withSalt(saltBytes)
                .withIterations(1)
                .withMemoryAsKB(64)
                .withParallelism(1)
                .build(),
        )
        gen.generateBytes("${solution.token}:${solution.nonce}".toByteArray(), out)
        assertTrue(ProofOfWorkSolver.leadingZeroBits(out) >= 3)
    }
}
