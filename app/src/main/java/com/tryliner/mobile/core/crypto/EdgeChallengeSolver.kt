package com.tryliner.mobile.core.crypto

import com.tryliner.mobile.core.model.EdgeChallengeOp
import com.tryliner.mobile.core.model.EdgeChallengePayload
import java.security.MessageDigest
import java.util.Base64

/**
 * Exact 1:1 port of `src/shared/api/edgeChallengeSolver.ts`.
 */
object EdgeChallengeSolver {
    fun solve(challenge: EdgeChallengePayload): String {
        val digest = MessageDigest.getInstance("SHA-256")
        var state = hexToBytes(challenge.seed)
        repeat(challenge.rounds) {
            state = digest.digest(state)
        }

        val rawBytes = Base64.getDecoder().decode(challenge.payload)
        val buf = IntArray(rawBytes.size) { i ->
            ((rawBytes[i].toInt() and 0xFF) xor (state[i % state.size].toInt() and 0xFF)) and 0xFF
        }

        for (k in challenge.ops.lastIndex downTo 0) {
            invertOp(buf, challenge.ops[k])
        }

        val out = ByteArray(buf.size) { buf[it].toByte() }
        return String(out, Charsets.UTF_8)
    }

    private fun invertOp(buf: IntArray, step: EdgeChallengeOp) {
        when (step.op) {
            "xor" -> {
                val mask = step.mask ?: return
                if (mask.isEmpty()) return
                for (i in buf.indices) {
                    buf[i] = (buf[i] xor mask[i % mask.size]) and 0xFF
                }
            }
            "add" -> {
                val delta = step.delta ?: return
                for (i in buf.indices) {
                    buf[i] = (buf[i] - delta + 256) and 0xFF
                }
            }
            "rotl" -> {
                val bits = (step.bits ?: return) and 7
                for (i in buf.indices) {
                    val v = buf[i]
                    buf[i] = ((v ushr bits) or (v shl (8 - bits))) and 0xFF
                }
            }
            "rev" -> {
                var lo = 0
                var hi = buf.lastIndex
                while (lo < hi) {
                    val tmp = buf[lo]
                    buf[lo] = buf[hi]
                    buf[hi] = tmp
                    lo++
                    hi--
                }
            }
            "swap" -> {
                val i = step.i ?: return
                val j = step.j ?: return
                if (i in buf.indices && j in buf.indices) {
                    val tmp = buf[i]
                    buf[i] = buf[j]
                    buf[j] = tmp
                }
            }
        }
    }

    private fun hexToBytes(hex: String): ByteArray {
        val len = hex.length / 2
        return ByteArray(len) { i ->
            hex.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
    }
}
