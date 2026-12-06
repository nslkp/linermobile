package com.tryliner.mobile.core.crypto

import com.tryliner.mobile.core.model.PowChallenge
import com.tryliner.mobile.core.model.PowSolution
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.params.Argon2Parameters
import java.time.Instant
import java.util.Base64
import kotlin.coroutines.coroutineContext

class PowTimeoutException : Exception("The sign-in check took too long, try again.")

/**
 * Exact 1:1 port of `src/shared/api/proofOfWork.ts` using BouncyCastle Argon2id.
 */
object ProofOfWorkSolver {
    const val SUPPORTED_ALGORITHM = "argon2id-v1"
    private const val MAX_EXTRA_BITS = 6
    private const val FALLBACK_BUDGET_MS = 55_000L
    private const val SAFETY_MARGIN_MS = 3_000L

    fun leadingZeroBits(bytes: ByteArray): Int {
        var bits = 0
        for (b in bytes) {
            val unsigned = b.toInt() and 0xFF
            if (unsigned == 0) {
                bits += 8
                continue
            }
            return bits + Integer.numberOfLeadingZeros(unsigned) - 24
        }
        return bits
    }

    fun fromBase64Url(value: String): ByteArray {
        val standard = value.replace('-', '+').replace('_', '/')
        val pad = (4 - (standard.length % 4)) % 4
        return Base64.getDecoder().decode(standard + "=".repeat(pad))
    }

    private fun solveDeadline(expiresAt: String, startedAt: Long): Long {
        val parsed = runCatching { Instant.parse(expiresAt).toEpochMilli() }.getOrNull()
        val remaining = if (parsed != null) parsed - startedAt else -1L
        val budget = if (remaining in 1L..(10L * 60_000L)) remaining else FALLBACK_BUDGET_MS
        return startedAt + maxOf(1_000L, budget - SAFETY_MARGIN_MS)
    }

    suspend fun solve(
        challenge: PowChallenge,
        nowMs: () -> Long = { System.currentTimeMillis() },
    ): PowSolution = withContext(Dispatchers.Default) {
        val salt = fromBase64Url(challenge.salt)
        val deadline = solveDeadline(challenge.expiresAt, nowMs())
        val exponent = minOf(challenge.difficulty + MAX_EXTRA_BITS, 30)
        val maxTries = 1L shl exponent
        val output = ByteArray(challenge.hashLength.coerceAtLeast(16))

        val params = Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
            .withVersion(Argon2Parameters.ARGON2_VERSION_13)
            .withSalt(salt)
            .withIterations(challenge.iterations.coerceAtLeast(1))
            .withMemoryAsKB(challenge.memoryKiB.coerceAtLeast(8))
            .withParallelism(challenge.parallelism.coerceAtLeast(1))
            .build()

        val generator = Argon2BytesGenerator()
        generator.init(params)

        for (nonce in 0L until maxTries) {
            coroutineContext.ensureActive()
            if (nowMs() >= deadline) break
            val password = "${challenge.token}:$nonce".toByteArray(Charsets.UTF_8)
            generator.generateBytes(password, output)
            if (leadingZeroBits(output) >= challenge.difficulty) {
                return@withContext PowSolution(
                    token = challenge.token,
                    nonce = nonce.toString(),
                )
            }
        }
        throw PowTimeoutException()
    }
}
