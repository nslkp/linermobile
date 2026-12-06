package com.tryliner.mobile.core.crypto

import com.dylibso.chicory.runtime.ExportFunction
import com.dylibso.chicory.runtime.Instance
import com.dylibso.chicory.runtime.Memory
import com.dylibso.chicory.wasm.Parser
import java.io.ByteArrayInputStream
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Base64
import java.util.concurrent.atomic.AtomicLong
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

data class SignedRequestHeaders(
    val signature: String,
    val timestamp: Long,
    val nonce: String,
) {
    fun toHeaderMap(): Map<String, String> = mapOf(
        "x-liner-signature" to signature,
        "x-liner-timestamp" to timestamp.toString(),
        "x-liner-nonce" to nonce,
    )
}

/**
 * 1:1 port of `electron/crypto.ts` executing Liner's exact `signer.wasm` module via Chicory
 * (pure-JVM WebAssembly 1.0 interpreter, zero JNI required).
 *
 * Thread-safe: linear memory access inside the single WASM instance is serialized via lock.
 */
class WasmRequestSigner(
    private val wasmBytesProvider: () -> ByteArray,
    private val nowMs: () -> Long = { System.currentTimeMillis() },
) {
    private val random = SecureRandom()
    private val serverTimeOffsetMs = AtomicLong(0L)
    private val wasmLock = Any()

    @Volatile
    var devSigningSecret: String? = null

    private var instance: Instance? = null
    private var memory: Memory? = null
    private var fnAlloc: ExportFunction? = null
    private var fnDealloc: ExportFunction? = null
    private var fnResultPtr: ExportFunction? = null
    private var fnResultLen: ExportFunction? = null
    private var fnSignCover: ExportFunction? = null
    private var fnSignRequest: ExportFunction? = null
    private var fnSignRaw: ExportFunction? = null

    fun setServerTimeOffset(offsetMs: Long) {
        serverTimeOffsetMs.set(offsetMs)
    }

    fun getServerTimeOffset(): Long = serverTimeOffsetMs.get()

    fun syncServerTime(dateHeader: String): Long {
        val serverMs = parseHttpDateMs(dateHeader) ?: return serverTimeOffsetMs.get()
        val delta = serverMs - nowMs()
        serverTimeOffsetMs.set(delta)
        return delta
    }

    fun syncServerTimeMs(serverMs: Long): Long {
        if (serverMs <= 0L) return serverTimeOffsetMs.get()
        val delta = serverMs - nowMs()
        serverTimeOffsetMs.set(delta)
        return delta
    }

    fun getAdjustedTimestamp(): Long = (nowMs() + serverTimeOffsetMs.get()) / 1000L

    fun signCoverUrl(payload: String): String = synchronized(wasmLock) {
        ensureLoaded()
        val bytes = payload.toByteArray(Charsets.UTF_8)
        val ptr = allocAndWrite(bytes)
        try {
            val code = fnSignCover!!.apply(ptr.toLong(), bytes.size.toLong())[0].toInt()
            check(code == 0) { "wasm liner_sign_cover_url failed with code $code" }
            readResult()
        } finally {
            dealloc(ptr, bytes.size)
        }
    }

    fun signRawPayload(payload: ByteArray): String = synchronized(wasmLock) {
        ensureLoaded()
        val ptr = allocAndWrite(payload)
        try {
            val code = fnSignRaw!!.apply(ptr.toLong(), payload.size.toLong())[0].toInt()
            check(code == 0) { "wasm liner_sign_raw_payload failed with code $code" }
            readResult()
        } finally {
            dealloc(ptr, payload.size)
        }
    }

    fun signRequest(
        method: String,
        path: String,
        body: String? = null,
        customTimestamp: Long? = null,
    ): SignedRequestHeaders {
        val timestamp = customTimestamp ?: getAdjustedTimestamp()
        val nonce = generateNonceHex()
        val cleanMethod = method.uppercase().trim()
        val cleanPath = path.substringBefore('?').trim()
        val bodyStr = body.orEmpty()

        val secret = devSigningSecret?.trim()?.takeIf { it.isNotEmpty() }
        if (secret != null) {
            return SignedRequestHeaders(
                signature = signWithSecret(secret, cleanMethod, cleanPath, bodyStr, timestamp, nonce),
                timestamp = timestamp,
                nonce = nonce,
            )
        }

        return synchronized(wasmLock) {
            ensureLoaded()
            val methodBytes = cleanMethod.toByteArray(Charsets.UTF_8)
            val pathBytes = cleanPath.toByteArray(Charsets.UTF_8)
            val bodyBytes = bodyStr.toByteArray(Charsets.UTF_8)
            val nonceBytes = nonce.toByteArray(Charsets.UTF_8)

            val methodPtr = allocAndWrite(methodBytes)
            val pathPtr = allocAndWrite(pathBytes)
            val bodyPtr = allocAndWrite(bodyBytes)
            val noncePtr = allocAndWrite(nonceBytes)

            try {
                val code = fnSignRequest!!.apply(
                    methodPtr.toLong(),
                    methodBytes.size.toLong(),
                    pathPtr.toLong(),
                    pathBytes.size.toLong(),
                    bodyPtr.toLong(),
                    bodyBytes.size.toLong(),
                    timestamp,
                    noncePtr.toLong(),
                    nonceBytes.size.toLong(),
                )[0].toInt()
                check(code == 0) { "wasm liner_sign_request failed with code $code" }
                SignedRequestHeaders(
                    signature = readResult(),
                    timestamp = timestamp,
                    nonce = nonce,
                )
            } finally {
                dealloc(methodPtr, methodBytes.size)
                dealloc(pathPtr, pathBytes.size)
                dealloc(bodyPtr, bodyBytes.size)
                dealloc(noncePtr, nonceBytes.size)
            }
        }
    }

    private fun ensureLoaded() {
        if (instance != null) return
        val wasmBytes = wasmBytesProvider()
        val module = Parser.parse(ByteArrayInputStream(wasmBytes))
        val inst = Instance.builder(module).build()
        instance = inst
        memory = inst.memory()
        fnAlloc = inst.export("liner_alloc")
        fnDealloc = inst.export("liner_dealloc")
        fnResultPtr = inst.export("liner_get_result_ptr")
        fnResultLen = inst.export("liner_get_result_len")
        fnSignCover = inst.export("liner_sign_cover_url")
        fnSignRequest = inst.export("liner_sign_request")
        fnSignRaw = inst.export("liner_sign_raw_payload")
    }

    private fun allocAndWrite(bytes: ByteArray): Int {
        val ptr = fnAlloc!!.apply(bytes.size.toLong())[0].toInt()
        if (bytes.isNotEmpty()) {
            memory!!.write(ptr, bytes)
        }
        return ptr
    }

    private fun dealloc(ptr: Int, len: Int) {
        fnDealloc!!.apply(ptr.toLong(), len.toLong())
    }

    private fun readResult(): String {
        val ptr = fnResultPtr!!.apply()[0].toInt()
        val len = fnResultLen!!.apply()[0].toInt()
        if (ptr == 0 || len == 0) return ""
        val bytes = memory!!.readBytes(ptr, len)
        return String(bytes, Charsets.UTF_8)
    }

    private fun generateNonceHex(): String {
        val buf = ByteArray(8)
        random.nextBytes(buf)
        val sb = StringBuilder(16)
        for (b in buf) {
            sb.append(HEX_DIGITS[(b.toInt() ushr 4) and 0xF])
            sb.append(HEX_DIGITS[b.toInt() and 0xF])
        }
        return sb.toString()
    }

    companion object {
        private val HEX_DIGITS = "0123456789abcdef".toCharArray()

        fun signWithSecret(
            secret: String,
            method: String,
            path: String,
            body: String,
            timestamp: Long,
            nonce: String,
        ): String {
            val sha256 = MessageDigest.getInstance("SHA-256")
                .digest(body.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
            val canonical = "${method.uppercase().trim()}\n${path.substringBefore('?').trim()}\n$timestamp\n$nonce\n$sha256"
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(secret.toByteArray(Charsets.UTF_8), "HmacSHA256"))
            val digest = mac.doFinal(canonical.toByteArray(Charsets.UTF_8))
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest)
        }

        fun parseHttpDateMs(dateHeader: String): Long? {
            return runCatching {
                ZonedDateTime.parse(dateHeader.trim(), DateTimeFormatter.RFC_1123_DATE_TIME)
                    .toInstant()
                    .toEpochMilli()
            }.getOrNull()
        }
    }
}
